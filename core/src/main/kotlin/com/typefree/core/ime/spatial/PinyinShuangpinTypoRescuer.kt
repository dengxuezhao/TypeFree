package com.typefree.core.ime.spatial

import com.typefree.core.ime.predict.CoreLexiconPrefixIndex
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.ln

/**
 * Input scheme selector for [PinyinShuangpinTypoRescuer], covering 26-key Full Pinyin and all 6 built-in
 * Double Pinyin layouts (`FLYPY`, `NATURAL`/`ZIRANMA`, `MSPY`, `SOGOU`, `ABC`, `ZIGUANG`).
 */
enum class TypoRescueScheme(
    val rimeSchemaId: String,
    val isDoublePinyin: Boolean,
    val usesSemicolonKey: Boolean
) {
    FULL_PINYIN("rime_ice", isDoublePinyin = false, usesSemicolonKey = false),
    DOUBLE_PINYIN_FLYPY("double_pinyin_flypy", isDoublePinyin = true, usesSemicolonKey = false),
    DOUBLE_PINYIN_NATURAL("double_pinyin", isDoublePinyin = true, usesSemicolonKey = false),
    DOUBLE_PINYIN_MSPY("double_pinyin_mspy", isDoublePinyin = true, usesSemicolonKey = true),
    DOUBLE_PINYIN_SOGOU("double_pinyin_sogou", isDoublePinyin = true, usesSemicolonKey = true),
    DOUBLE_PINYIN_ABC("double_pinyin_abc", isDoublePinyin = true, usesSemicolonKey = false),
    DOUBLE_PINYIN_ZIGUANG("double_pinyin_ziguang", isDoublePinyin = true, usesSemicolonKey = true);

    companion object {
        val ZIRANMA: TypoRescueScheme get() = DOUBLE_PINYIN_NATURAL

        fun fromRimeSchemaId(schemaId: String?): TypoRescueScheme? {
            if (schemaId.isNullOrBlank()) return null
            return when (schemaId.trim().lowercase()) {
                "rime_ice", "pinyin", "Luna_pinyin", "luna_pinyin" -> FULL_PINYIN
                "double_pinyin_flypy", "flypy_shuangpin" -> DOUBLE_PINYIN_FLYPY
                "double_pinyin", "ziranma", "double_pinyin_zrm", "natural" -> DOUBLE_PINYIN_NATURAL
                "double_pinyin_mspy", "mspy" -> DOUBLE_PINYIN_MSPY
                "double_pinyin_sogou", "sogou" -> DOUBLE_PINYIN_SOGOU
                "double_pinyin_abc", "abc" -> DOUBLE_PINYIN_ABC
                "double_pinyin_ziguang", "ziguang" -> DOUBLE_PINYIN_ZIGUANG
                else -> null
            }
        }
    }
}

/**
 * Rescued candidate produced by [PinyinShuangpinTypoRescuer].
 *
 * @property word Exact dictionary word / character to commit.
 * @property canonicalPinyin Space-separated canonical Pinyin reading from the lexicon.
 * @property matchedCode Exact scheme-encoded code that matched [word] in the lexicon.
 * @property weight Raw lexicon frequency weight of [word].
 * @property targetRank Preferred 0-based slot in the candidate bar (`0` for `#1`, `1` for `#2`).
 * @property editKind Diagnostic tag (`"spatial"`, `"neighbor_sub"`, or `"swap"`).
 */
data class TypoRescuedCandidate(
    val word: String,
    val canonicalPinyin: String,
    val matchedCode: String,
    val weight: Int,
    val targetRank: Int,
    val editKind: String
)

/**
 * Result of merging [TypoRescuedCandidate]s into an engine's literal candidate list.
 *
 * @property candidates Merged candidate list with duplicates removed.
 * @property originIndices For each position in [candidates], holds its 0-based index in the original
 *   literal candidate list, or `-1` when that slot is an injected typo-rescued candidate that must commit
 *   cleanly without recording the mistyped raw code into `UserDB`.
 * @property rescuedByFinalIndex Map from 0-based final index in [candidates] to its [TypoRescuedCandidate].
 */
data class MergedTypoCandidates<T>(
    val candidates: List<T>,
    val originIndices: IntArray,
    val rescuedByFinalIndex: Map<Int, TypoRescuedCandidate>
)

/**
 * Exact deterministic speller-algebra encoder for all 6 built-in Double Pinyin schemas, mirroring
 * `double_pinyin_{flypy,,mspy,sogou,abc,ziguang}.schema.yaml` line-for-line over canonical Mandarin syllables.
 */
object DoublePinyinSchemeEncoder {

    private sealed interface AlgebraStep {
        data class Erase(val regex: Regex) : AlgebraStep
        data class Derive(val regex: Regex, val replacement: String) : AlgebraStep
        data class Xform(val regex: Regex, val replacement: String) : AlgebraStep
        data class Xlit(val map: Map<Char, Char>) : AlgebraStep
    }

    private fun erase(pattern: String) = AlgebraStep.Erase(Regex(pattern))
    private fun derive(pattern: String, rep: String) = AlgebraStep.Derive(Regex(pattern), rep)
    private fun xform(pattern: String, rep: String) = AlgebraStep.Xform(Regex(pattern), rep)
    private fun xlit(src: String, dst: String): AlgebraStep.Xlit {
        require(src.length == dst.length) { "xlit length mismatch: ${src.length} != ${dst.length}" }
        val m = HashMap<Char, Char>(src.length * 2)
        for (i in src.indices) m[src[i]] = dst[i]
        return AlgebraStep.Xlit(m)
    }

    private val FLYPY_ALGEBRA: List<AlgebraStep> = listOf(
        erase("^xx$"),
        derive("^([jqxy])u$", "$1v"),
        derive("^([aoe])([ioun])$", "$1$1$2"),
        xform("^([aoe])(ng)?$", "$1$1$2"),
        xform("iu$", "Ⓠ"),
        xform("(.)ei$", "$1Ⓦ"),
        xform("uan$", "Ⓡ"),
        xform("[uv]e$", "Ⓣ"),
        xform("un$", "Ⓨ"),
        xform("^sh", "Ⓤ"),
        xform("^ch", "Ⓘ"),
        xform("^zh", "Ⓥ"),
        xform("uo$", "Ⓞ"),
        xform("ie$", "Ⓟ"),
        xform("(.)i?ong$", "$1Ⓢ"),
        xform("ing$|uai$", "Ⓚ"),
        xform("(.)ai$", "$1Ⓓ"),
        xform("(.)en$", "$1Ⓕ"),
        xform("(.)eng$", "$1Ⓖ"),
        xform("[iu]ang$", "Ⓛ"),
        xform("(.)ang$", "$1Ⓗ"),
        xform("ian$", "Ⓜ"),
        xform("(.)an$", "$1Ⓙ"),
        xform("(.)ou$", "$1Ⓩ"),
        xform("[iu]a$", "Ⓧ"),
        xform("iao$", "Ⓝ"),
        xform("(.)ao$", "$1Ⓒ"),
        xform("ui$", "Ⓥ"),
        xform("in$", "Ⓑ"),
        xlit("ⓆⓌⓇⓉⓎⓊⒾⓄⓅⓈⒹⒻⒼⒽⒿⓀⓁⓏⓍⒸⓋⒷⓃⓂ", "qwrtyuiopsdfghjklzxcvbnm")
    )

    private val NATURAL_ALGEBRA: List<AlgebraStep> = listOf(
        erase("^xx$"),
        derive("^([jqxy])u$", "$1v"),
        derive("^([aoe])([ioun])$", "$1$1$2"),
        xform("^([aoe])(ng)?$", "$1$1$2"),
        xform("iu$", "Ⓠ"),
        xform("[iu]a$", "Ⓦ"),
        xform("[uv]an$", "Ⓡ"),
        xform("[uv]e$", "Ⓣ"),
        xform("ing$|uai$", "Ⓨ"),
        xform("^sh", "Ⓤ"),
        xform("^ch", "Ⓘ"),
        xform("^zh", "Ⓥ"),
        xform("uo$", "Ⓞ"),
        xform("[uv]n$", "Ⓟ"),
        xform("(.)i?ong$", "$1Ⓢ"),
        xform("[iu]ang$", "Ⓓ"),
        xform("(.)en$", "$1Ⓕ"),
        xform("(.)eng$", "$1Ⓖ"),
        xform("(.)ang$", "$1Ⓗ"),
        xform("ian$", "Ⓜ"),
        xform("(.)an$", "$1Ⓙ"),
        xform("iao$", "Ⓒ"),
        xform("(.)ao$", "$1Ⓚ"),
        xform("(.)ai$", "$1Ⓛ"),
        xform("(.)ei$", "$1Ⓩ"),
        xform("ie$", "Ⓧ"),
        xform("ui$", "Ⓥ"),
        xform("(.)ou$", "$1Ⓑ"),
        xform("in$", "Ⓝ"),
        xlit("ⓆⓌⓇⓉⓎⓊⒾⓄⓅⓈⒹⒻⒼⒽⓂⒿⒸⓀⓁⓏⓍⓋⒷⓃ", "qwrtyuiopsdfghmjcklzxvbn")
    )

    private val MSPY_ALGEBRA: List<AlgebraStep> = listOf(
        erase("^xx$"),
        derive("^([jqxy])u$", "$1v"),
        derive("^([aoe].*)$", "o$1"),
        xform("^([ae])(.*)$", "$1$1$2"),
        xform("iu$", "Ⓠ"),
        xform("[iu]a$", "Ⓦ"),
        xform("er$|[uv]an$", "Ⓡ"),
        xform("[uv]e$", "Ⓣ"),
        xform("v$|uai$", "Ⓨ"),
        xform("^sh", "Ⓤ"),
        xform("^ch", "Ⓘ"),
        xform("^zh", "Ⓥ"),
        xform("uo$", "Ⓞ"),
        xform("[uv]n$", "Ⓟ"),
        xform("(.)i?ong$", "$1Ⓢ"),
        xform("[iu]ang$", "Ⓓ"),
        xform("(.)en$", "$1Ⓕ"),
        xform("(.)eng$", "$1Ⓖ"),
        xform("(.)ang$", "$1Ⓗ"),
        xform("ian$", "Ⓜ"),
        xform("(.)an$", "$1Ⓙ"),
        xform("iao$", "Ⓒ"),
        xform("(.)ao$", "$1Ⓚ"),
        xform("(.)ai$", "$1Ⓛ"),
        xform("(.)ei$", "$1Ⓩ"),
        xform("ie$", "Ⓧ"),
        xform("ui$", "Ⓥ"),
        derive("Ⓣ$", "Ⓥ"),
        xform("(.)ou$", "$1Ⓑ"),
        xform("in$", "Ⓝ"),
        xform("ing$", ";"),
        xlit("ⓆⓌⓇⓉⓎⓊⒾⓄⓅⓈⒹⒻⒼⒽⓂⒿⒸⓀⓁⓏⓍⓋⒷⓃ", "qwrtyuiopsdfghmjcklzxvbn")
    )

    private val SOGOU_ALGEBRA: List<AlgebraStep> = listOf(
        erase("^xx$"),
        derive("^([jqxy])u$", "$1v"),
        derive("^([aoe].*)$", "o$1"),
        xform("^([ae])(.*)$", "$1$1$2"),
        xform("iu$", "Ⓠ"),
        xform("[iu]a$", "Ⓦ"),
        xform("er$|[uv]an$", "Ⓡ"),
        xform("[uv]e$", "Ⓣ"),
        xform("v$|uai$", "Ⓨ"),
        xform("^sh", "Ⓤ"),
        xform("^ch", "Ⓘ"),
        xform("^zh", "Ⓥ"),
        xform("uo$", "Ⓞ"),
        xform("[uv]n$", "Ⓟ"),
        xform("(.)i?ong$", "$1Ⓢ"),
        xform("[iu]ang$", "Ⓓ"),
        xform("(.)en$", "$1Ⓕ"),
        xform("(.)eng$", "$1Ⓖ"),
        xform("(.)ang$", "$1Ⓗ"),
        xform("ian$", "Ⓜ"),
        xform("(.)an$", "$1Ⓙ"),
        xform("iao$", "Ⓒ"),
        xform("(.)ao$", "$1Ⓚ"),
        xform("(.)ai$", "$1Ⓛ"),
        xform("(.)ei$", "$1Ⓩ"),
        xform("ie$", "Ⓧ"),
        xform("ui$", "Ⓥ"),
        xform("(.)ou$", "$1Ⓑ"),
        xform("in$", "Ⓝ"),
        xform("ing$", ";"),
        xlit("ⓆⓌⓇⓉⓎⓊⒾⓄⓅⓈⒹⒻⒼⒽⓂⒿⒸⓀⓁⓏⓍⓋⒷⓃ", "qwrtyuiopsdfghmjcklzxvbn")
    )

    private val ABC_ALGEBRA: List<AlgebraStep> = listOf(
        erase("^xx$"),
        xform("^zh", "Ⓐ"),
        xform("^ch", "Ⓔ"),
        xform("^sh", "Ⓥ"),
        xform("^([aoe].*)$", "Ⓞ$1"),
        xform("ei$", "Ⓠ"),
        xform("ian$", "Ⓦ"),
        xform("er$|iu$", "Ⓡ"),
        xform("[iu]ang$", "Ⓣ"),
        xform("ing$", "Ⓨ"),
        xform("uo$", "Ⓞ"),
        xform("uan$", "Ⓟ"),
        xform("(.)i?ong$", "$1Ⓢ"),
        xform("[iu]a$", "Ⓓ"),
        xform("en$", "Ⓕ"),
        xform("eng$", "Ⓖ"),
        xform("ang$", "Ⓗ"),
        xform("an$", "Ⓙ"),
        xform("iao$", "Ⓩ"),
        xform("ao$", "Ⓚ"),
        xform("in$|uai$", "Ⓒ"),
        xform("ai$", "Ⓛ"),
        xform("ie$", "Ⓧ"),
        xform("ou$", "Ⓑ"),
        xform("un$", "Ⓝ"),
        xform("[uv]e$|ui$", "Ⓜ"),
        xlit("ⓆⓌⒺⓇⓉⓎⓄⓅⒶⓈⒹⒻⒼⒽⒿⓀⓁⓏⓍⒸⓋⒷⓃⓂ", "qwertyopasdfghjklzxcvbnm")
    )

    private val ZIGUANG_ALGEBRA: List<AlgebraStep> = listOf(
        erase("^xx$"),
        derive("^([jqxy])u$", "$1v"),
        xform("^([aoe].*)$", "Ⓞ$1"),
        xform("en$", "Ⓦ"),
        xform("eng$", "Ⓣ"),
        xform("in$|uai$", "Ⓨ"),
        xform("^zh", "Ⓤ"),
        xform("^sh", "Ⓘ"),
        xform("uo$", "Ⓞ"),
        xform("ai$", "Ⓟ"),
        xform("^ch", "Ⓐ"),
        xform("[iu]ang$", "Ⓖ"),
        xform("ang$", "Ⓢ"),
        xform("ie$", "Ⓓ"),
        xform("ian$", "Ⓕ"),
        xform("(.)i?ong$", "$1Ⓗ"),
        xform("er$|iu$", "Ⓙ"),
        xform("ei$", "Ⓚ"),
        xform("uan$", "Ⓛ"),
        xform("ing$", ";"),
        xform("ou$", "Ⓩ"),
        xform("[iu]a$", "Ⓧ"),
        xform("iao$", "Ⓑ"),
        xform("ue$|ui$|ve$", "Ⓝ"),
        xform("un$", "Ⓜ"),
        xform("ao$", "Ⓠ"),
        xform("an$", "Ⓡ"),
        xlit("ⓌⓉⓎⓊⒾⓄⓅⒶⒼⓈⒹⒻⒽⒿⓀⓁⓏⓍⒷⓃⓂⓆⓇ", "wtyuiopagsdfhjklzxbnmqr")
    )

    private fun stepsFor(scheme: TypoRescueScheme): List<AlgebraStep> = when (scheme) {
        TypoRescueScheme.DOUBLE_PINYIN_FLYPY -> FLYPY_ALGEBRA
        TypoRescueScheme.DOUBLE_PINYIN_NATURAL -> NATURAL_ALGEBRA
        TypoRescueScheme.DOUBLE_PINYIN_MSPY -> MSPY_ALGEBRA
        TypoRescueScheme.DOUBLE_PINYIN_SOGOU -> SOGOU_ALGEBRA
        TypoRescueScheme.DOUBLE_PINYIN_ABC -> ABC_ALGEBRA
        TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG -> ZIGUANG_ALGEBRA
        TypoRescueScheme.FULL_PINYIN -> emptyList()
    }

    fun encodeSyllable(scheme: TypoRescueScheme, rawSyllable: String): List<String> {
        val clean = normalizeSyllable(rawSyllable)
        if (clean.isEmpty()) return emptyList()
        if (!scheme.isDoublePinyin) return listOf(clean)

        var forms = ArrayList<String>(4)
        forms.add(clean)
        for (step in stepsFor(scheme)) {
            val next = ArrayList<String>(forms.size + 2)
            when (step) {
                is AlgebraStep.Erase -> {
                    for (f in forms) {
                        if (!step.regex.containsMatchIn(f)) next.add(f)
                    }
                }
                is AlgebraStep.Derive -> {
                    for (f in forms) {
                        if (f !in next) next.add(f)
                        if (step.regex.containsMatchIn(f)) {
                            val derived = step.regex.replace(f, step.replacement)
                            if (derived !in next) next.add(derived)
                        }
                    }
                }
                is AlgebraStep.Xform -> {
                    for (f in forms) {
                        val transformed = step.regex.replace(f, step.replacement)
                        if (transformed !in next) next.add(transformed)
                    }
                }
                is AlgebraStep.Xlit -> {
                    for (f in forms) {
                        val sb = StringBuilder(f.length)
                        for (c in f) sb.append(step.map[c] ?: c)
                        val mapped = sb.toString()
                        if (mapped !in next) next.add(mapped)
                    }
                }
            }
            forms = next
        }
        return forms.filter { it.length == 2 && isShuangpinKeyChar(it[0], scheme.usesSemicolonKey) && isShuangpinKeyChar(it[1], scheme.usesSemicolonKey) }
    }

    internal fun normalizeSyllable(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch in 'a'..'z' -> sb.append(ch)
                ch in 'A'..'Z' -> sb.append(ch.lowercaseChar())
                ch == 'ü' || ch == 'Ü' -> sb.append('v')
            }
        }
        return sb.toString()
    }

    internal fun isShuangpinKeyChar(ch: Char, allowSemicolon: Boolean): Boolean =
        (ch in 'a'..'z') || (allowSemicolon && ch == ';')

    internal fun shuangpinCharSlot(ch: Char): Int = when {
        ch in 'a'..'z' -> ch - 'a'
        ch == ';' -> 26
        else -> -1
    }
}

/**
 * Compact, file-stamp-cached phrase and single-character lookup index built from Rime
 * `cn_dicts/8105.dict.yaml` and `cn_dicts/base.dict.yaml`.
 *
 * Parses the canonical Mandarin lexicon once into packed UTF-8 / primitive arrays (eliminating
 * hundreds of thousands of per-entry `String` objects) and maintains an LRU cache (`maxEntries = 2`)
 * of compact zero-String open-addressed per-scheme hash tables (`P1-08`, `P1-23`).
 */
class PinyinShuangpinLexiconIndex private constructor(
    private val wordBytes: ByteArray,
    private val wordOffsets: IntArray,
    private val weights: IntArray,
    private val entrySyllableOffsets: IntArray,
    private val entrySyllableIds: ShortArray,
    private val canonicalSyllables: Array<String>
) {
    val entryCount: Int
        get() = weights.size

    val isEmpty: Boolean
        get() = weights.isEmpty()

    private val canonicalSyllableSet: Set<String> = HashSet<String>(canonicalSyllables.size * 2).apply {
        for (s in canonicalSyllables) {
            if (s !in NON_FULL_SYLLABLE_INTERJECTIONS) {
                add(s)
                if (s.endsWith("ve") && s.length >= 3) {
                    add(s.dropLast(2) + "ue")
                }
            }
        }
    }

    private data class FastSchemeMru(
        val firstScheme: TypoRescueScheme?,
        val firstBundle: SchemeLookupBundle?,
        val secondScheme: TypoRescueScheme?,
        val secondBundle: SchemeLookupBundle?
    )

    @Volatile
    private var fastSchemeMru = FastSchemeMru(null, null, null, null)
    private val schemeCacheLock = Any()
    private val schemeLruCache =
        object : LinkedHashMap<TypoRescueScheme, SchemeLookupBundle>(4, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<TypoRescueScheme, SchemeLookupBundle>?
            ): Boolean = size > MAX_CACHED_SCHEMES
        }
    private val inFlightSchemes = HashMap<TypoRescueScheme, CompletableFuture<SchemeLookupBundle>>(4)

    internal val cachedSchemeCount: Int
        get() = synchronized(schemeCacheLock) { schemeLruCache.size }

    internal fun cachedSchemesInLruOrder(): List<TypoRescueScheme> =
        synchronized(schemeCacheLock) { schemeLruCache.keys.toList() }

    private fun refreshFastSchemeMruLocked() {
        var firstS: TypoRescueScheme? = null
        var firstB: SchemeLookupBundle? = null
        var secondS: TypoRescueScheme? = null
        var secondB: SchemeLookupBundle? = null
        // Access-ordered LinkedHashMap iterates from eldest (LRU) to newest (MRU).
        for ((sch, bundle) in schemeLruCache.entries) {
            secondS = firstS
            secondB = firstB
            firstS = sch
            firstB = bundle
        }
        fastSchemeMru = FastSchemeMru(firstS, firstB, secondS, secondB)
    }

    /**
     * Zero-String open-addressed ASCII code table packing all distinct keys into a single flat
     * [keyBytes] buffer and storing `(byteOffset shl 5) or codeLen` inside [slotMeta].
     */
    internal class FlatCodeTable(
        initialCapacityPow2: Int,
        initialKeyBytesCap: Int = initialCapacityPow2 * 4
    ) {
        private var mask: Int = initialCapacityPow2 - 1
        private var slotMeta: IntArray = IntArray(initialCapacityPow2) { -1 }
        private var top1: IntArray = IntArray(initialCapacityPow2) { -1 }
        private var keyBytes: ByteArray = ByteArray(initialKeyBytesCap.coerceAtLeast(64))
        private var keyBytesLen: Int = 0
        var distinctCodes: Int = 0
            private set

        fun insertAscii(
            asciiBuf: ByteArray,
            len: Int,
            entryIdx: Int,
            lexicon: PinyinShuangpinLexiconIndex
        ) {
            if (len !in 1..MAX_STORED_CODE_LEN) return
            if ((distinctCodes + 1) > ((slotMeta.size * 5) ushr 3)) {
                rehash(slotMeta.size shl 1)
            }
            var slot = hashAsciiBytes(asciiBuf, 0, len) and mask
            while (true) {
                val meta = slotMeta[slot]
                if (meta == -1) {
                    val byteOff = appendKeyBytes(asciiBuf, len)
                    slotMeta[slot] = (byteOff shl 5) or len
                    top1[slot] = entryIdx
                    distinctCodes++
                    return
                }
                if ((meta and 0x1F) == len && equalsKeyBytes(meta ushr 5, asciiBuf, len)) {
                    val c1 = top1[slot]
                    val wNew = lexicon.weightAt(entryIdx)
                    if (c1 < 0 || wNew > lexicon.weightAt(c1)) {
                        top1[slot] = entryIdx
                    }
                    return
                }
                slot = (slot + 1) and mask
            }
        }

        fun trimToSize() {
            if (keyBytesLen < keyBytes.size) {
                keyBytes = keyBytes.copyOf(keyBytesLen)
            }
        }

        fun lookupTop1(code: String): Int = lookupTop1Range(code, 0, code.length)

        fun lookupTop1Range(code: String, start: Int, end: Int): Int {
            val len = end - start
            if (distinctCodes == 0 || len !in 1..MAX_STORED_CODE_LEN) return -1
            var slot = hashAsciiString(code, start, len) and mask
            while (true) {
                val meta = slotMeta[slot]
                if (meta == -1) return -1
                if ((meta and 0x1F) == len && equalsKeyString(meta ushr 5, code, start, len)) {
                    return top1[slot]
                }
                slot = (slot + 1) and mask
            }
        }

        fun lookupTop1Chars(chars: CharArray, len: Int): Int {
            if (distinctCodes == 0 || len !in 1..MAX_STORED_CODE_LEN) return -1
            var slot = hashAsciiChars(chars, len) and mask
            while (true) {
                val meta = slotMeta[slot]
                if (meta == -1) return -1
                if ((meta and 0x1F) == len && equalsKeyChars(meta ushr 5, chars, len)) {
                    return top1[slot]
                }
                slot = (slot + 1) and mask
            }
        }

        fun contains(code: String): Boolean = lookupTop1(code) >= 0

        fun containsRange(code: String, start: Int, end: Int): Boolean =
            lookupTop1Range(code, start, end) >= 0

        private fun appendKeyBytes(src: ByteArray, len: Int): Int {
            val off = keyBytesLen
            if (off + len > keyBytes.size) {
                val nextCap = (keyBytes.size + (keyBytes.size ushr 1) + 64).coerceAtLeast(off + len)
                keyBytes = keyBytes.copyOf(nextCap)
            }
            System.arraycopy(src, 0, keyBytes, off, len)
            keyBytesLen = off + len
            return off
        }

        private fun equalsKeyBytes(keyOff: Int, other: ByteArray, len: Int): Boolean {
            val kb = keyBytes
            for (i in 0 until len) {
                if (kb[keyOff + i] != other[i]) return false
            }
            return true
        }

        private fun equalsKeyString(keyOff: Int, s: String, start: Int, len: Int): Boolean {
            val kb = keyBytes
            for (i in 0 until len) {
                if ((kb[keyOff + i].toInt() and 0xFF) != s[start + i].code) return false
            }
            return true
        }

        private fun equalsKeyChars(keyOff: Int, chars: CharArray, len: Int): Boolean {
            val kb = keyBytes
            for (i in 0 until len) {
                if ((kb[keyOff + i].toInt() and 0xFF) != chars[i].code) return false
            }
            return true
        }

        private fun rehash(newCapPow2: Int) {
            val oldMeta = slotMeta
            val oldTop1 = top1
            val newMask = newCapPow2 - 1
            val newMeta = IntArray(newCapPow2) { -1 }
            val newTop1 = IntArray(newCapPow2) { -1 }
            val kb = keyBytes
            for (i in oldMeta.indices) {
                val m = oldMeta[i]
                if (m == -1) continue
                val off = m ushr 5
                val len = m and 0x1F
                var slot = hashAsciiBytes(kb, off, len) and newMask
                while (newMeta[slot] != -1) {
                    slot = (slot + 1) and newMask
                }
                newMeta[slot] = m
                newTop1[slot] = oldTop1[i]
            }
            slotMeta = newMeta
            top1 = newTop1
            mask = newMask
        }

        companion object {
            const val MAX_STORED_CODE_LEN = 24

            private fun smearHash(h: Int): Int {
                val x = h xor (h ushr 16)
                return x * -0x7ee3623b
            }

            private fun hashAsciiBytes(buf: ByteArray, start: Int, len: Int): Int {
                var h = 0
                for (i in 0 until len) {
                    h = h * 31 + (buf[start + i].toInt() and 0xFF)
                }
                return smearHash(h)
            }

            private fun hashAsciiString(s: String, start: Int, len: Int): Int {
                var h = 0
                for (i in 0 until len) {
                    h = h * 31 + (s[start + i].code and 0xFF)
                }
                return smearHash(h)
            }

            private fun hashAsciiChars(chars: CharArray, len: Int): Int {
                var h = 0
                for (i in 0 until len) {
                    h = h * 31 + (chars[i].code and 0xFF)
                }
                return smearHash(h)
            }

            fun nextPow2ForCount(expectedDistinct: Int): Int {
                val target = ((expectedDistinct.toLong() * 8L) / 5L + 16L).coerceAtLeast(16L)
                var cap = 16
                while (cap.toLong() < target) cap = cap shl 1
                return cap
            }
        }
    }

    internal class SchemeLookupBundle(
        val phraseTable: FlatCodeTable,
        val singleCharTable: FlatCodeTable,
        val validShuangpinPairs: BooleanArray
    ) {
        fun isValidPair(c0: Char, c1: Char): Boolean {
            val s0 = DoublePinyinSchemeEncoder.shuangpinCharSlot(c0)
            val s1 = DoublePinyinSchemeEncoder.shuangpinCharSlot(c1)
            if (s0 < 0 || s1 < 0) return false
            return validShuangpinPairs[s0 * 27 + s1]
        }
    }

    internal fun wordAt(entryIdx: Int): String {
        val start = wordOffsets[entryIdx]
        val end = wordOffsets[entryIdx + 1]
        return if (end <= start) "" else String(wordBytes, start, end - start, StandardCharsets.UTF_8)
    }

    internal fun pinyinAt(entryIdx: Int): String {
        val start = entrySyllableOffsets[entryIdx]
        val end = entrySyllableOffsets[entryIdx + 1]
        val count = end - start
        if (count <= 0) return ""
        if (count == 1) return canonicalSyllables[entrySyllableIds[start].toInt()]
        val sb = StringBuilder(count * 5)
        for (p in start until end) {
            if (p > start) sb.append(' ')
            sb.append(canonicalSyllables[entrySyllableIds[p].toInt()])
        }
        return sb.toString()
    }

    internal fun weightAt(entryIdx: Int): Int = weights[entryIdx]

    internal fun syllableCountAt(entryIdx: Int): Int =
        entrySyllableOffsets[entryIdx + 1] - entrySyllableOffsets[entryIdx]

    private val singleCharReadingsMap: Map<Char, List<String>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val byChar = HashMap<Char, MutableList<Pair<String, Int>>>(4096)
        for (i in 0 until entryCount) {
            if (syllableCountAt(i) != 1) continue
            val wStart = wordOffsets[i]
            val wLen = wordOffsets[i + 1] - wStart
            if (wLen !in 1..3) continue
            val w = String(wordBytes, wStart, wLen, StandardCharsets.UTF_8)
            if (w.length == 1) {
                val py = pinyinAt(i)
                if (py.isNotEmpty()) {
                    byChar.getOrPut(w[0]) { ArrayList(2) }.add(py to weights[i])
                }
            }
        }
        val out = HashMap<Char, List<String>>(byChar.size * 2)
        for ((ch, list) in byChar) {
            list.sortByDescending { it.second }
            val distinct = ArrayList<String>(list.size)
            for ((py, _) in list) {
                if (py !in distinct) distinct.add(py)
            }
            out[ch] = distinct
        }
        out
    }

    /** Returns canonical Pinyin readings for a single Hanzi character ordered by lexicon frequency. */
    fun readingsForChar(ch: Char): List<String> = singleCharReadingsMap[ch].orEmpty()

    fun isCanonicalFullSyllable(syl: String): Boolean = syl in canonicalSyllableSet

    /**
     * Minimal number of canonical full Mandarin syllables partitioning [rawCode], or `null` when
     * [rawCode] contains broken / incomplete non-syllable consonant clusters (e.g. `nihso`, `womrn`, `xiamzai`).
     */
    fun minFullSyllableCount(rawCode: String): Int? {
        val n = rawCode.length
        if (n == 0) return 0
        val inf = 999
        val dp = IntArray(n + 1) { inf }
        dp[0] = 0
        for (i in 0 until n) {
            val cur = dp[i]
            if (cur == inf) continue
            val maxLen = minOf(6, n - i)
            for (len in 1..maxLen) {
                if (rawCode.substring(i, i + len) in canonicalSyllableSet) {
                    val next = cur + 1
                    if (next < dp[i + len]) {
                        dp[i + len] = next
                    }
                }
            }
        }
        return dp[n].takeIf { it < inf }
    }

    internal fun bundleFor(scheme: TypoRescueScheme): SchemeLookupBundle =
        bundleForOrNull(scheme, allowBlockingLoad = true)!!

    internal fun bundleForOrNull(
        scheme: TypoRescueScheme,
        allowBlockingLoad: Boolean
    ): SchemeLookupBundle? {
        val snap = fastSchemeMru
        if (snap.firstScheme === scheme && snap.firstBundle != null) {
            return snap.firstBundle
        }
        var futureToAwait: CompletableFuture<SchemeLookupBundle>? = null
        var futureToBuild: CompletableFuture<SchemeLookupBundle>? = null
        synchronized(schemeCacheLock) {
            schemeLruCache[scheme]?.let { hit ->
                refreshFastSchemeMruLocked()
                return hit
            }
            val existingFuture = inFlightSchemes[scheme]
            if (!allowBlockingLoad) {
                if (existingFuture == null) {
                    val created = CompletableFuture<SchemeLookupBundle>()
                    inFlightSchemes[scheme] = created
                    submitPrewarmTask {
                        buildAndPublishSchemeBundle(scheme, created)
                    }
                }
                return null
            }
            if (existingFuture != null && !isPrewarmWorkerThread()) {
                futureToAwait = existingFuture
            } else if (existingFuture != null) {
                futureToBuild = existingFuture
            } else {
                val created = CompletableFuture<SchemeLookupBundle>()
                inFlightSchemes[scheme] = created
                futureToBuild = created
            }
        }
        if (futureToBuild != null) {
            return buildAndPublishSchemeBundle(scheme, futureToBuild!!)
        }
        return futureToAwait!!.get()
    }

    private fun buildAndPublishSchemeBundle(
        scheme: TypoRescueScheme,
        future: CompletableFuture<SchemeLookupBundle>
    ): SchemeLookupBundle {
        if (future.isDone) {
            runCatching { future.getNow(null) }.getOrNull()?.let { return it }
        }
        return try {
            val built = buildSchemeBundle(scheme)
            synchronized(schemeCacheLock) {
                schemeLruCache[scheme] = built
                inFlightSchemes.remove(scheme, future)
                refreshFastSchemeMruLocked()
            }
            future.complete(built)
            built
        } catch (t: Throwable) {
            synchronized(schemeCacheLock) {
                inFlightSchemes.remove(scheme, future)
            }
            future.completeExceptionally(t)
            throw t
        }
    }

    private fun buildSchemeBundle(scheme: TypoRescueScheme): SchemeLookupBundle {
        if (isEmpty) {
            return SchemeLookupBundle(
                phraseTable = FlatCodeTable(16, 64),
                singleCharTable = FlatCodeTable(16, 64),
                validShuangpinPairs = BooleanArray(27 * 27)
            )
        }
        val sylByteCodes = Array(canonicalSyllables.size) { id ->
            val syl = canonicalSyllables[id]
            val forms = if (scheme.isDoublePinyin) {
                DoublePinyinSchemeEncoder.encodeSyllable(scheme, syl)
            } else if (syl.endsWith("ve") && syl.length >= 3) {
                listOf(syl, syl.dropLast(2) + "ue")
            } else {
                listOf(syl)
            }
            Array(forms.size) { fIdx ->
                val f = forms[fIdx]
                ByteArray(f.length) { cIdx -> f[cIdx].code.toByte() }
            }
        }

        val validPairs = BooleanArray(27 * 27)
        if (scheme.isDoublePinyin) {
            for (id in canonicalSyllables.indices) {
                if (canonicalSyllables[id] in NON_FULL_SYLLABLE_INTERJECTIONS) continue
                for (codeBytes in sylByteCodes[id]) {
                    if (codeBytes.size == 2) {
                        val s0 = DoublePinyinSchemeEncoder.shuangpinCharSlot((codeBytes[0].toInt() and 0xFF).toChar())
                        val s1 = DoublePinyinSchemeEncoder.shuangpinCharSlot((codeBytes[1].toInt() and 0xFF).toChar())
                        if (s0 >= 0 && s1 >= 0) validPairs[s0 * 27 + s1] = true
                    }
                }
            }
        }

        val maxQueryableLen = if (scheme.isDoublePinyin) 12 else 16
        var eligiblePhrases = 0
        for (i in 0 until entryCount) {
            val sc = entrySyllableOffsets[i + 1] - entrySyllableOffsets[i]
            if (sc >= 2 && (!scheme.isDoublePinyin || sc * 2 <= maxQueryableLen)) {
                eligiblePhrases++
            }
        }

        // Size initial capacity tightly around distinct phrase codes (~75% of eligible entries)
        // with automatic load-factor rehash fallback and post-build byte buffer trimming.
        val estDistinctPhrases = ((eligiblePhrases * 3) / 4).coerceAtLeast(16)
        val phraseCap = FlatCodeTable.nextPow2ForCount(estDistinctPhrases)
        val avgCodeLen = if (scheme.isDoublePinyin) 5 else 8
        val phraseTable = FlatCodeTable(phraseCap, estDistinctPhrases * avgCodeLen)
        val singleTable = FlatCodeTable(1024, 2048)

        val asciiScratch = ByteArray(FlatCodeTable.MAX_STORED_CODE_LEN)
        val variantCur = Array(MAX_VARIANT_EXPANSIONS_PER_PHRASE) { ByteArray(FlatCodeTable.MAX_STORED_CODE_LEN) }
        val variantCurLens = IntArray(MAX_VARIANT_EXPANSIONS_PER_PHRASE)
        val variantNext = Array(MAX_VARIANT_EXPANSIONS_PER_PHRASE) { ByteArray(FlatCodeTable.MAX_STORED_CODE_LEN) }
        val variantNextLens = IntArray(MAX_VARIANT_EXPANSIONS_PER_PHRASE)

        for (entryIdx in 0 until entryCount) {
            val start = entrySyllableOffsets[entryIdx]
            val end = entrySyllableOffsets[entryIdx + 1]
            val count = end - start
            if (count <= 0) continue
            if (count == 1) {
                val codes = sylByteCodes[entrySyllableIds[start].toInt()]
                for (cBytes in codes) {
                    if (cBytes.size <= maxQueryableLen) {
                        singleTable.insertAscii(cBytes, cBytes.size, entryIdx, this)
                    }
                }
                continue
            }

            if (scheme.isDoublePinyin && count * 2 > maxQueryableLen) continue

            // Fast path: 99%+ of phrases have 1 code per syllable -> zero heap allocation!
            var multiVariant = false
            var zeroCode = false
            var singleVariantTotalLen = 0
            for (p in start until end) {
                val cs = sylByteCodes[entrySyllableIds[p].toInt()]
                if (cs.isEmpty()) {
                    zeroCode = true
                    break
                }
                if (cs.size > 1) multiVariant = true
                singleVariantTotalLen += cs[0].size
            }
            if (zeroCode) continue

            if (!multiVariant) {
                if (singleVariantTotalLen in 1..maxQueryableLen) {
                    var pos = 0
                    for (p in start until end) {
                        val c0 = sylByteCodes[entrySyllableIds[p].toInt()][0]
                        System.arraycopy(c0, 0, asciiScratch, pos, c0.size)
                        pos += c0.size
                    }
                    phraseTable.insertAscii(asciiScratch, pos, entryIdx, this)
                }
            } else {
                var curSize = 1
                variantCurLens[0] = 0
                for (p in start until end) {
                    val cs = sylByteCodes[entrySyllableIds[p].toInt()]
                    var nextSize = 0
                    for (vIdx in 0 until curSize) {
                        val prefLen = variantCurLens[vIdx]
                        val prefBuf = variantCur[vIdx]
                        for (cBytes in cs) {
                            val newLen = prefLen + cBytes.size
                            if (newLen <= maxQueryableLen && nextSize < MAX_VARIANT_EXPANSIONS_PER_PHRASE) {
                                val dst = variantNext[nextSize]
                                if (prefLen > 0) System.arraycopy(prefBuf, 0, dst, 0, prefLen)
                                System.arraycopy(cBytes, 0, dst, prefLen, cBytes.size)
                                variantNextLens[nextSize] = newLen
                                nextSize++
                            }
                        }
                    }
                    for (nIdx in 0 until nextSize) {
                        val l = variantNextLens[nIdx]
                        System.arraycopy(variantNext[nIdx], 0, variantCur[nIdx], 0, l)
                        variantCurLens[nIdx] = l
                    }
                    curSize = nextSize
                    if (curSize == 0) break
                }
                for (vIdx in 0 until curSize) {
                    phraseTable.insertAscii(variantCur[vIdx], variantCurLens[vIdx], entryIdx, this)
                }
            }
        }
        phraseTable.trimToSize()
        singleTable.trimToSize()
        return SchemeLookupBundle(
            phraseTable = phraseTable,
            singleCharTable = singleTable,
            validShuangpinPairs = validPairs
        )
    }

    companion object {
        private val NON_FULL_SYLLABLE_INTERJECTIONS = setOf("m", "n", "ng", "hm", "hng", "xx")
        private const val MAX_PHRASE_SYLLABLES = 8
        private const val MAX_VARIANT_EXPANSIONS_PER_PHRASE = 8
        private const val DEFAULT_IMPLICIT_WEIGHT = 1
        private const val MAX_CACHED_INDICES = 2
        const val MAX_CACHED_SCHEMES = 2

        private val EMPTY = PinyinShuangpinLexiconIndex(
            wordBytes = ByteArray(0),
            wordOffsets = intArrayOf(0),
            weights = IntArray(0),
            entrySyllableOffsets = intArrayOf(0),
            entrySyllableIds = ShortArray(0),
            canonicalSyllables = emptyArray()
        )

        @Volatile
        private var prewarmWorkerThread: Thread? = null

        internal val prewarmExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "tf-typo-rescue-prewarm").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
                prewarmWorkerThread = this
            }
        }

        internal fun isPrewarmWorkerThread(): Boolean =
            Thread.currentThread() === prewarmWorkerThread

        internal fun submitPrewarmTask(task: () -> Unit) {
            prewarmExecutor.execute {
                runCatching { task() }
            }
        }

        init {
            submitPrewarmTask {}
        }

        private val cacheLock = Any()
        private val indexCache =
            object : LinkedHashMap<List<CoreLexiconPrefixIndex.DictFileStamp>, PinyinShuangpinLexiconIndex>(4, 0.75f, true) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<List<CoreLexiconPrefixIndex.DictFileStamp>, PinyinShuangpinLexiconIndex>?
                ): Boolean = size > MAX_CACHED_INDICES
            }
        private val inFlightIndexLoads =
            HashMap<List<CoreLexiconPrefixIndex.DictFileStamp>, CompletableFuture<PinyinShuangpinLexiconIndex>>(4)

        fun empty(): PinyinShuangpinLexiconIndex = EMPTY

        internal fun clearCachesForTest() {
            synchronized(cacheLock) {
                indexCache.clear()
                inFlightIndexLoads.clear()
            }
        }

        @JvmOverloads
        fun loadFromRimeSharedDir(
            sharedDir: File,
            allowBlockingLoad: Boolean = true
        ): PinyinShuangpinLexiconIndex {
            if (!allowBlockingLoad) {
                val cacheEmpty = synchronized(cacheLock) { indexCache.isEmpty() }
                if (cacheEmpty) {
                    submitPrewarmTask {
                        loadFromRimeSharedDir(sharedDir, allowBlockingLoad = true)
                    }
                    return EMPTY
                }
            }
            val cnDicts = File(sharedDir, "cn_dicts")
            if (!cnDicts.isDirectory) return EMPTY
            // When Full OTA overwrote `base.dict.yaml` with 557k `upstream_base`, prefer the isolated 153k
            // curated modern lexicon (`t9_core_base.dict.yaml`) so rare archaic words (e.g. `店貌 465`, `均田 1930`)
            // neither bloat JVM heap by ~34 MB nor shadow high-frequency typo rescues (`电脑`, `今天`).
            val isolatedCoreBase = File(cnDicts, "t9_core_base.dict.yaml")
                .takeIf { it.isFile && it.length() in 1_000_000L..8_500_000L }
            val baseFile = isolatedCoreBase ?: File(cnDicts, "base.dict.yaml")
            val charFile = File(cnDicts, "8105.dict.yaml")
            val files = listOf(charFile, baseFile).filter { it.isFile && it.length() > 0L }
            if (files.isEmpty()) return EMPTY

            val stamps = files.map { CoreLexiconPrefixIndex.DictFileStamp.capture(it) }
            var futureToAwait: CompletableFuture<PinyinShuangpinLexiconIndex>? = null
            var futureToBuild: CompletableFuture<PinyinShuangpinLexiconIndex>? = null
            synchronized(cacheLock) {
                indexCache[stamps]?.let { return it }
                val existingFuture = inFlightIndexLoads[stamps]
                if (!allowBlockingLoad) {
                    if (existingFuture == null) {
                        val created = CompletableFuture<PinyinShuangpinLexiconIndex>()
                        inFlightIndexLoads[stamps] = created
                        submitPrewarmTask {
                            buildAndCacheLexicon(files, stamps, created)
                        }
                    }
                    return EMPTY
                }
                if (existingFuture != null && !isPrewarmWorkerThread()) {
                    futureToAwait = existingFuture
                } else if (existingFuture != null) {
                    futureToBuild = existingFuture
                } else {
                    val created = CompletableFuture<PinyinShuangpinLexiconIndex>()
                    inFlightIndexLoads[stamps] = created
                    futureToBuild = created
                }
            }
            if (futureToBuild != null) {
                return buildAndCacheLexicon(files, stamps, futureToBuild!!)
            }
            return futureToAwait!!.get()
        }

        fun peekLoadedOrTriggerAsync(
            sharedDir: File,
            scheme: TypoRescueScheme? = null
        ): PinyinShuangpinLexiconIndex {
            val loaded = loadFromRimeSharedDir(sharedDir, allowBlockingLoad = false)
            if (!loaded.isEmpty && scheme != null) {
                loaded.bundleForOrNull(scheme, allowBlockingLoad = false)
            }
            return loaded
        }

        private fun buildAndCacheLexicon(
            files: List<File>,
            stamps: List<CoreLexiconPrefixIndex.DictFileStamp>,
            future: CompletableFuture<PinyinShuangpinLexiconIndex>
        ): PinyinShuangpinLexiconIndex {
            if (future.isDone) {
                runCatching { future.getNow(null) }.getOrNull()?.let { return it }
            }
            return try {
                val builder = Builder()
                for (file in files) {
                    runCatching {
                        FileInputStream(file).use { builder.consumeDictStream(it) }
                    }
                }
                val loaded = builder.build()
                synchronized(cacheLock) {
                    if (!loaded.isEmpty) {
                        indexCache[stamps] = loaded
                    }
                    inFlightIndexLoads.remove(stamps, future)
                }
                future.complete(loaded)
                loaded
            } catch (t: Throwable) {
                synchronized(cacheLock) {
                    inFlightIndexLoads.remove(stamps, future)
                }
                future.completeExceptionally(t)
                throw t
            }
        }

        fun loadFromStreams(
            baseDictStream: InputStream,
            charDictStream: InputStream? = null
        ): PinyinShuangpinLexiconIndex {
            val builder = Builder()
            if (charDictStream != null) {
                builder.consumeDictStream(charDictStream)
            }
            builder.consumeDictStream(baseDictStream)
            return builder.build()
        }

        private class Builder {
            private var entryCount = 0
            private var wordBytesBuf = ByteArray(1_350_000)
            private var wordBytesLen = 0
            private var wordOffsetsBuf = IntArray(164_001)
            private var weightsBuf = IntArray(164_000)
            private var offsetsBuf = IntArray(164_001)
            private var sylIdsBuf = ShortArray(365_000)
            private var sylIdsLen = 0

            private val syllableToId = HashMap<String, Short>(512)
            private val idToSyllable = ArrayList<String>(512)
            private val tempSylIds = ShortArray(MAX_PHRASE_SYLLABLES)

            fun consumeDictStream(inputStream: InputStream) {
                BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8), 32_768).use { reader ->
                    var inHeader = false
                    var line = reader.readLine()
                    while (line != null) {
                        val trimmed = line.trim()
                        if (trimmed == "---") {
                            inHeader = true
                        } else if (inHeader) {
                            if (trimmed == "...") inHeader = false
                        } else if (trimmed.isNotEmpty() && trimmed[0] != '#') {
                            parseAndAddLine(trimmed)
                        }
                        line = reader.readLine()
                    }
                }
            }

            private fun parseAndAddLine(line: String) {
                val tab1 = line.indexOf('\t')
                if (tab1 <= 0) return
                var wStart = 0
                var wEnd = tab1
                while (wStart < wEnd && line[wStart] <= ' ') wStart++
                while (wEnd > wStart && line[wEnd - 1] <= ' ') wEnd--
                if (wStart >= wEnd) return

                val tab2 = line.indexOf('\t', tab1 + 1)
                val pyEnd = if (tab2 >= 0) tab2 else line.length
                if (pyEnd <= tab1 + 1) return

                var sylCount = 0
                var cursor = tab1 + 1
                while (cursor < pyEnd) {
                    while (cursor < pyEnd && line[cursor] == ' ') cursor++
                    if (cursor >= pyEnd) break
                    var tokEnd = cursor
                    while (tokEnd < pyEnd && line[tokEnd] != ' ') tokEnd++
                    if (sylCount >= MAX_PHRASE_SYLLABLES) return
                    val normSyl = normalizeTokenSlice(line, cursor, tokEnd)
                    if (normSyl.isEmpty() || normSyl in NON_FULL_SYLLABLE_INTERJECTIONS) return
                    val id = syllableToId[normSyl] ?: run {
                        val nextId = idToSyllable.size.toShort()
                        idToSyllable.add(normSyl)
                        syllableToId[normSyl] = nextId
                        nextId
                    }
                    tempSylIds[sylCount++] = id
                    cursor = tokEnd
                }
                if (sylCount == 0) return

                val weight = if (tab2 >= 0 && tab2 + 1 < line.length) {
                    val tab3 = line.indexOf('\t', tab2 + 1)
                    val wtEnd = if (tab3 >= 0) tab3 else line.length
                    parsePositiveIntSlice(line, tab2 + 1, wtEnd) ?: DEFAULT_IMPLICIT_WEIGHT
                } else {
                    DEFAULT_IMPLICIT_WEIGHT
                }

                val entryIdx = entryCount
                if (entryIdx >= weightsBuf.size) {
                    val nextCap = weightsBuf.size + (weightsBuf.size shr 1) + 16
                    weightsBuf = weightsBuf.copyOf(nextCap)
                    wordOffsetsBuf = wordOffsetsBuf.copyOf(nextCap + 1)
                    offsetsBuf = offsetsBuf.copyOf(nextCap + 1)
                }

                wordOffsetsBuf[entryIdx] = wordBytesLen
                appendUtf8Slice(line, wStart, wEnd)
                wordOffsetsBuf[entryIdx + 1] = wordBytesLen

                weightsBuf[entryIdx] = weight
                offsetsBuf[entryIdx] = sylIdsLen

                if (sylIdsLen + sylCount > sylIdsBuf.size) {
                    sylIdsBuf = sylIdsBuf.copyOf((sylIdsBuf.size + (sylIdsBuf.size shr 1) + 32).coerceAtLeast(sylIdsLen + sylCount))
                }
                for (k in 0 until sylCount) {
                    sylIdsBuf[sylIdsLen++] = tempSylIds[k]
                }
                offsetsBuf[entryIdx + 1] = sylIdsLen
                entryCount = entryIdx + 1
            }

            private fun appendUtf8Slice(s: String, start: Int, end: Int) {
                val maxNeeded = (end - start) * 3
                if (wordBytesLen + maxNeeded > wordBytesBuf.size) {
                    val nextCap = (wordBytesBuf.size + (wordBytesBuf.size ushr 1) + 1024).coerceAtLeast(wordBytesLen + maxNeeded)
                    wordBytesBuf = wordBytesBuf.copyOf(nextCap)
                }
                var outPos = wordBytesLen
                var i = start
                while (i < end) {
                    val c = s[i]
                    val code = c.code
                    when {
                        code < 0x80 -> {
                            wordBytesBuf[outPos++] = code.toByte()
                            i++
                        }
                        code < 0x800 -> {
                            wordBytesBuf[outPos++] = (0xC0 or (code ushr 6)).toByte()
                            wordBytesBuf[outPos++] = (0x80 or (code and 0x3F)).toByte()
                            i++
                        }
                        c.isHighSurrogate() && i + 1 < end && s[i + 1].isLowSurrogate() -> {
                            val cp = Character.toCodePoint(c, s[i + 1])
                            wordBytesBuf[outPos++] = (0xF0 or (cp ushr 18)).toByte()
                            wordBytesBuf[outPos++] = (0x80 or ((cp ushr 12) and 0x3F)).toByte()
                            wordBytesBuf[outPos++] = (0x80 or ((cp ushr 6) and 0x3F)).toByte()
                            wordBytesBuf[outPos++] = (0x80 or (cp and 0x3F)).toByte()
                            i += 2
                        }
                        else -> {
                            wordBytesBuf[outPos++] = (0xE0 or (code ushr 12)).toByte()
                            wordBytesBuf[outPos++] = (0x80 or ((code ushr 6) and 0x3F)).toByte()
                            wordBytesBuf[outPos++] = (0x80 or (code and 0x3F)).toByte()
                            i++
                        }
                    }
                }
                wordBytesLen = outPos
            }

            private fun normalizeTokenSlice(s: String, start: Int, end: Int): String {
                var needsCopy = false
                for (i in start until end) {
                    val c = s[i]
                    if (c in 'a'..'z') continue
                    if (c in 'A'..'Z' || c == 'ü' || c == 'Ü') {
                        needsCopy = true
                    } else {
                        return ""
                    }
                }
                if (!needsCopy) return s.substring(start, end)
                val sb = StringBuilder(end - start)
                for (i in start until end) {
                    val c = s[i]
                    when {
                        c in 'a'..'z' -> sb.append(c)
                        c in 'A'..'Z' -> sb.append(c.lowercaseChar())
                        c == 'ü' || c == 'Ü' -> sb.append('v')
                    }
                }
                return sb.toString()
            }

            private fun parsePositiveIntSlice(s: String, start: Int, end: Int): Int? {
                var i = start
                while (i < end && s[i] == ' ') i++
                var e = end
                while (e > i && s[e - 1] == ' ') e--
                if (i >= e) return null
                var acc = 0L
                for (p in i until e) {
                    val c = s[p]
                    if (c == '.') break
                    if (c !in '0'..'9') return null
                    acc = acc * 10L + (c - '0')
                    if (acc > Int.MAX_VALUE) return Int.MAX_VALUE
                }
                return acc.toInt().coerceAtLeast(1)
            }

            fun build(): PinyinShuangpinLexiconIndex {
                val count = entryCount
                if (count == 0) return EMPTY
                return PinyinShuangpinLexiconIndex(
                    wordBytes = wordBytesBuf.copyOf(wordBytesLen),
                    wordOffsets = wordOffsetsBuf.copyOf(count + 1),
                    weights = weightsBuf.copyOf(count),
                    entrySyllableOffsets = offsetsBuf.copyOf(count + 1),
                    entrySyllableIds = sylIdsBuf.copyOf(sylIdsLen),
                    canonicalSyllables = idToSyllable.toTypedArray()
                )
            }
        }
    }
}

/**
 * Phonotactic & Lexicon-Gated Two-Layer Typo Rescuer for 26-key Full Pinyin and 6-scheme Double Pinyin.
 *
 * Calibrated against empirical Gboard spatial & dead-center thresholds (`CLEAN_GUARD_80` 80/80 anti-hijack):
 * - **Short inputs (`2-key` Shuangpin single chars & `1..3-char` Full Pinyin)**:
 *   Never altered on dead-center touches (`spatialAlts` empty); only border touches surface higher-likelihood
 *   spatial neighbor candidates at `#1` / `#2` while keeping literal candidates directly alongside.
 * - **Exact valid whole-word protection**:
 *   Whenever the literal typed string already matches a full-span dictionary word (`jiaojue -> 叫绝`,
 *   `dianna -> 点那`, `beijin -> 被禁`, `dianhu -> 电弧`, `nihv -> 你会`, `uitu -> 试图`, `ujhd -> 山海`,
 *   and all 80 `CLEAN_GUARD_80`), dead-center touches keep the literal exact word at Top-1 untouched.
 *   When border `spatialAlts` are present on a valid whole word, promotes the spatial neighbor word to `#1`
 *   only when vastly higher frequency (`uhhd->ujhd @ 55%` -> `#1 上海`), or `#2` when both are common words
 *   (`nihc->nihv @ 55%` -> `#1 你会 / #2 你好`).
 * - **Broken / Non-Whole-Word Rescue (works even at `100%` dead-center)**:
 *   - Double Pinyin (`>= 4` even-length keys, all 6 layouts): rescues whenever any 2-key pair is phonotactically
 *     invalid for that layout (`bejk`, `uhjd`, `inhc`, `tfgsving`, `frgsving`) OR `>= 6` keys fail to form a
 *     full-span word or strong multi-word clause (`uuruga`, `rfgsvkng`, `uruufa`, `uurfua`).
 *   - Full Pinyin (`>= 5` letters, multi-syllable): rescues whenever the literal string does not match an exact
 *     full-span word or multi-word dict split (`nihso`, `womrn`, `xiamzai`, `shutufa`, `juntian`, `mriyou`,
 *     `wrnti`, `dianmao`, `shoiji`, `zhodao`, `mieyou`), gated by syllable-validity & word-frequency thresholds
 *     so valid 2-syllable compositions (`shuangpi -> 双皮`, `quanpi -> 全皮`, `xinzai -> 新在`) remain unhijacked.
 */
object PinyinShuangpinTypoRescuer {

    private const val SPATIAL_LOG_PENALTY_SLOPE = 1.80
    private const val WHOLE_WORD_BORDER_TOP1_LOG_ADVANTAGE = 2.10
    private const val WHOLE_WORD_BORDER_TOP2_MIN_LOG_SCORE = -1.25
    private const val WHOLE_WORD_BORDER_MIN_WEIGHT = 40_000
    private const val SHORT_BORDER_TOP2_MIN_LOG_SCORE = -0.85
    private const val ULTRA_LOW_LITERAL_TOP1_PENETRATION_FLOOR = 1_550
    private const val LOW_LITERAL_SECONDARY_RESCUE_MAX_WEIGHT = 2_500
    private const val DEAD_CENTER_TOP1_PENETRATION_MIN_RATIO = 300L
    private const val DEAD_CENTER_TOP2_PENETRATION_MIN_RATIO = 250L

    // Standard 2D staggered QWERTY adjacency table (covers both mobile & desktop staggered rows, plus `;`)
    private val QWERTY_NEIGHBORS: Map<Char, CharArray>
    private val QWERTY_SAME_ROW_NEIGHBORS: Map<Char, Set<Char>>

    init {
        val coords = LinkedHashMap<Char, Pair<Int, Float>>(32)
        "qwertyuiop".forEachIndexed { idx, ch -> coords[ch] = 0 to (idx + 0.5f) }
        "asdfghjkl".forEachIndexed { idx, ch -> coords[ch] = 1 to (idx + 1.0f) }
        coords[';'] = 1 to 9.5f
        "zxcvbnm".forEachIndexed { idx, ch -> coords[ch] = 2 to (idx + 2.0f) }

        val nbMap = HashMap<Char, CharArray>(32)
        val sameRowMap = HashMap<Char, Set<Char>>(32)
        for ((c1, p1) in coords) {
            val list = ArrayList<Char>(8)
            val sameRow = HashSet<Char>(4)
            for ((c2, p2) in coords) {
                if (c1 == c2) continue
                if (kotlin.math.abs(p1.first - p2.first) <= 1 && kotlin.math.abs(p1.second - p2.second) <= 1.05f) {
                    list.add(c2)
                    if (p1.first == p2.first) sameRow.add(c2)
                }
            }
            nbMap[c1] = list.toCharArray()
            sameRowMap[c1] = sameRow
        }
        QWERTY_NEIGHBORS = nbMap
        QWERTY_SAME_ROW_NEIGHBORS = sameRowMap
    }

    fun qwertyNeighborsOf(ch: Char, allowSemicolon: Boolean = false): List<Char> {
        val arr = QWERTY_NEIGHBORS[ch.lowercaseChar()] ?: return emptyList()
        return if (allowSemicolon) arr.toList() else arr.filter { it != ';' }
    }

    /**
     * Asynchronously prewarms both [PinyinShuangpinLexiconIndex] and the requested [scheme]'s
     * lookup table on a single background daemon thread (`P1-08`), eliminating the 87–299 ms
     * cold initialization stall on the first typed key.
     */
    @JvmOverloads
    fun prewarmAsync(
        rimeSharedDir: File?,
        scheme: TypoRescueScheme = TypoRescueScheme.FULL_PINYIN
    ) {
        if (rimeSharedDir == null) return
        PinyinShuangpinLexiconIndex.submitPrewarmTask {
            val lex = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeSharedDir, allowBlockingLoad = true)
            if (!lex.isEmpty) {
                lex.bundleForOrNull(scheme, allowBlockingLoad = true)
            }
        }
    }

    fun prewarmSchemeAsync(
        lexicon: PinyinShuangpinLexiconIndex,
        scheme: TypoRescueScheme
    ) {
        if (lexicon.isEmpty) return
        lexicon.bundleForOrNull(scheme, allowBlockingLoad = false)
    }

    /**
     * Waits for any queued background prewarm tasks on the single-thread daemon executor to finish.
     */
    fun awaitPrewarmIdle(timeoutMs: Long = 10_000L): Boolean {
        if (PinyinShuangpinLexiconIndex.isPrewarmWorkerThread()) return true
        return runCatching {
            val barrier = CompletableFuture<Unit>()
            PinyinShuangpinLexiconIndex.prewarmExecutor.execute { barrier.complete(Unit) }
            barrier.get(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
            true
        }.getOrDefault(false)
    }

    @JvmOverloads
    fun rescue(
        rawCode: String,
        scheme: TypoRescueScheme,
        lexicon: PinyinShuangpinLexiconIndex,
        spatialAltsPerChar: List<List<SpatialKeyAlternative>> = emptyList(),
        allowBlockingLoad: Boolean = true,
        physicalAdjacency: PhysicalKeyAdjacency? = null
    ): List<TypoRescuedCandidate> {
        if (rawCode.isEmpty() || lexicon.isEmpty) return emptyList()
        // Explicit syllable separators (`'`) indicate manual segmentation; skip automatic whole-word rescue.
        if (rawCode.indexOf('\'') >= 0) return emptyList()

        return if (scheme.isDoublePinyin) {
            rescueDoublePinyin(rawCode, scheme, lexicon, spatialAltsPerChar, allowBlockingLoad, physicalAdjacency)
        } else {
            rescueFullPinyin(rawCode, lexicon, spatialAltsPerChar, allowBlockingLoad, physicalAdjacency)
        }
    }

    /**
     * Merges [rescued] candidates into [literalCandidates] at their target slots (`#1` / `#2`) with
     * surface-text deduplication and exact origin index tracking.
     */
    fun <T> mergeWithLiteralCandidates(
        literalCandidates: List<T>,
        rescued: List<TypoRescuedCandidate>,
        textExtractor: (T) -> String,
        rescuedCandidateFactory: (TypoRescuedCandidate) -> T
    ): MergedTypoCandidates<T> {
        if (rescued.isEmpty()) {
            return MergedTypoCandidates(
                candidates = literalCandidates,
                originIndices = IntArray(literalCandidates.size) { it },
                rescuedByFinalIndex = emptyMap()
            )
        }

        // Filter out any rescued item that is already present at or above its targetRank in literalCandidates.
        val actionable = rescued.filter { rc ->
            val existingIdx = literalCandidates.indexOfFirst { textExtractor(it) == rc.word }
            existingIdx < 0 || existingIdx > rc.targetRank
        }
        if (actionable.isEmpty()) {
            return MergedTypoCandidates(
                candidates = literalCandidates,
                originIndices = IntArray(literalCandidates.size) { it },
                rescuedByFinalIndex = emptyMap()
            )
        }

        val promotedWords = actionable.mapTo(HashSet(actionable.size * 2)) { it.word }
        val survivingLiterals = ArrayList<Pair<T, Int>>(literalCandidates.size)
        for (i in literalCandidates.indices) {
            val item = literalCandidates[i]
            if (textExtractor(item) !in promotedWords) {
                survivingLiterals.add(item to i)
            }
        }

        val outItems = ArrayList<T>(survivingLiterals.size + actionable.size)
        val outOrigins = ArrayList<Int>(survivingLiterals.size + actionable.size)
        val outRescued = LinkedHashMap<Int, TypoRescuedCandidate>(actionable.size * 2)

        for ((lit, origIdx) in survivingLiterals) {
            outItems.add(lit)
            outOrigins.add(origIdx)
        }

        val sortedActionable = actionable.sortedWith(
            compareBy<TypoRescuedCandidate> { it.targetRank }.thenByDescending { it.weight }
        )
        val insertedWords = HashSet<String>(sortedActionable.size * 2)
        for (rc in sortedActionable) {
            if (!insertedWords.add(rc.word)) continue
            val insertAt = rc.targetRank.coerceIn(0, outItems.size)
            outItems.add(insertAt, rescuedCandidateFactory(rc))
            outOrigins.add(insertAt, -1)
        }

        val byWord = sortedActionable.associateBy { it.word }
        for (finalIdx in outItems.indices) {
            if (outOrigins[finalIdx] == -1) {
                val w = textExtractor(outItems[finalIdx])
                byWord[w]?.let { outRescued[finalIdx] = it }
            }
        }

        return MergedTypoCandidates(
            candidates = outItems,
            originIndices = outOrigins.toIntArray(),
            rescuedByFinalIndex = outRescued
        )
    }

    // -------------------------------------------------------------------------
    // Double Pinyin (All 6 Layouts)
    // -------------------------------------------------------------------------

    private fun rescueDoublePinyin(
        rawCode: String,
        scheme: TypoRescueScheme,
        lexicon: PinyinShuangpinLexiconIndex,
        spatialAltsPerChar: List<List<SpatialKeyAlternative>>,
        allowBlockingLoad: Boolean,
        physicalAdjacency: PhysicalKeyAdjacency? = null
    ): List<TypoRescuedCandidate> {
        val len = rawCode.length
        if (len < 2 || len > 12 || len % 2 != 0) return emptyList()
        for (ch in rawCode) {
            if (!DoublePinyinSchemeEncoder.isShuangpinKeyChar(ch, scheme.usesSemicolonKey)) {
                return emptyList()
            }
        }

        val bundle = lexicon.bundleForOrNull(scheme, allowBlockingLoad) ?: return emptyList()
        val hasSpatial = hasNonEmptySpatialAlts(spatialAltsPerChar, len)

        // 1. 2-key Shuangpin single characters: NEVER touch dead-center; border spatial assist only!
        if (len == 2) {
            if (!hasSpatial) return emptyList()
            return rescueShortBorderSpatial(
                rawCode = rawCode,
                table = bundle.singleCharTable,
                lexicon = lexicon,
                spatialAltsPerChar = spatialAltsPerChar,
                allowSemicolon = scheme.usesSemicolonKey
            )
        }

        // 2. Exact Valid Whole-Word Protection (`len >= 4`), with soft penetration for 6+ key ultra-low archaic entries:
        val exactEntry = bundle.phraseTable.lookupTop1(rawCode)
        var exactDpLiteralWord = ""
        var exactDpLiteralWeight = 0
        if (exactEntry >= 0) {
            exactDpLiteralWord = lexicon.wordAt(exactEntry)
            exactDpLiteralWeight = lexicon.weightAt(exactEntry)
            if (hasSpatial) {
                val borderRescued = rescueWholeWordBorderSpatial(
                    rawCode = rawCode,
                    literalWord = exactDpLiteralWord,
                    literalWeight = exactDpLiteralWeight,
                    phraseTable = bundle.phraseTable,
                    lexicon = lexicon,
                    spatialAltsPerChar = spatialAltsPerChar,
                    allowSemicolon = scheme.usesSemicolonKey
                )
                if (borderRescued.isNotEmpty()) return borderRescued
            }
            if (len < 6 || exactDpLiteralWeight >= ULTRA_LOW_LITERAL_TOP1_PENETRATION_FLOOR) {
                return emptyList()
            }
        }

        // 3. Broken / Non-Whole-Word Shuangpin (`len >= 4` even):
        val pairCount = len / 2
        val pairValid = BooleanArray(pairCount)
        var hasInvalidPair = false
        for (p in 0 until pairCount) {
            val valid = bundle.isValidPair(rawCode[p * 2], rawCode[p * 2 + 1])
            pairValid[p] = valid
            if (!valid) hasInvalidPair = true
        }

        // Border spatial probe first when spatialAlts exist (even on valid-syllable non-dict 4-key pairs like `nich`)
        if (hasSpatial) {
            val spatialHits = collectBorderSpatialPhraseVariants(
                rawCode = rawCode,
                phraseTable = bundle.phraseTable,
                lexicon = lexicon,
                spatialAltsPerChar = spatialAltsPerChar,
                allowSemicolon = scheme.usesSemicolonKey
            )
            if (spatialHits.isNotEmpty()) {
                val top = spatialHits.first()
                val compStrength = if (hasInvalidPair) 0 else estimateDoublePinyinCompositeStrength(rawCode, bundle, lexicon)
                val logAdv = ln(top.second.toDouble().coerceAtLeast(1.0) / compStrength.coerceAtLeast(8_000).toDouble()) -
                    SPATIAL_LOG_PENALTY_SLOPE * top.third
                val rank = if (hasInvalidPair || compStrength == 0 || logAdv >= 0.45) 0 else 1
                val entryIdx = top.first
                return listOf(
                    TypoRescuedCandidate(
                        word = lexicon.wordAt(entryIdx),
                        canonicalPinyin = lexicon.pinyinAt(entryIdx),
                        matchedCode = top.fourth,
                        weight = lexicon.weightAt(entryIdx),
                        targetRank = rank,
                        editKind = "spatial"
                    )
                )
            }
        }

        // Hard 4-key dead-center guard: NEVER alter valid 2-syllable Shuangpin pairs (e.g. `nich->你藏`, `huhd->湖海`, `bwkj->被砍`)!
        if (len == 4 && !hasInvalidPair) {
            return emptyList()
        }

        // Multi-word clause protection for `len >= 6` when all pairs are valid (e.g. `womfzz -> 我们走`, `nividc -> 你知道`)
        val compStrength = if (hasInvalidPair) 0 else estimateDoublePinyinCompositeStrength(rawCode, bundle, lexicon)
        if (!hasInvalidPair && compStrength >= 500_000) {
            return emptyList()
        }

        var bestScore = 0.0
        var bestEntry = -1
        var bestCode = ""
        var bestKind = ""
        val minWeight = if (hasInvalidPair) 5_000 else 30_000

        // 3a. 1-position 2D QWERTY neighbor substitution (restricting to invalid pair positions when hasInvalidPair)
        val useLiveAdj = physicalAdjacency != null && !physicalAdjacency.isEmpty
        val chars = rawCode.toCharArray()
        for (i in 0 until len) {
            val pairIdx = i / 2
            if (hasInvalidPair && pairValid[pairIdx]) continue
            val orig = chars[i]
            val nbs = if (useLiveAdj) {
                physicalAdjacency!!.neighborsOf(orig) ?: continue
            } else {
                QWERTY_NEIGHBORS[orig] ?: continue
            }
            val sameRowSet = if (useLiveAdj) {
                physicalAdjacency!!.sameRowNeighborsOf(orig)
            } else {
                QWERTY_SAME_ROW_NEIGHBORS[orig].orEmpty()
            }
            for (nb in nbs) {
                if (!DoublePinyinSchemeEncoder.isShuangpinKeyChar(nb, scheme.usesSemicolonKey)) continue
                chars[i] = nb
                val hitIdx = bundle.phraseTable.lookupTop1Chars(chars, len)
                if (hitIdx >= 0) {
                    val wt = lexicon.weightAt(hitIdx)
                    if (wt >= minWeight) {
                        val mult = if (nb in sameRowSet) 1.22 else 1.0
                        val score = wt * mult
                        if (score > bestScore) {
                            bestScore = score
                            bestEntry = hitIdx
                            bestCode = String(chars)
                            bestKind = "neighbor_sub"
                        }
                    }
                }
            }
            chars[i] = orig
        }

        // 3b. Adjacent 2-key swap:
        // - `len == 4` (hasInvalidPair): intra-pair `0<->1` or `2<->3` on invalid pair (`inhc -> nihc`)
        // - `len >= 6`: intra-pair on invalid pair when `hasInvalidPair` (`frgsving -> rfgsving`), or any
        //   adjacent `i <-> i+1` when all pairs were valid but fragmented (`uruufa -> uurufa`, `uurfua -> uurufa`)
        val swapRange = if (hasInvalidPair) {
            (0 until pairCount).filter { !pairValid[it] }.map { it * 2 }
        } else {
            (0 until len - 1).toList()
        }
        for (i in swapRange) {
            val c0 = chars[i]
            val c1 = chars[i + 1]
            if (c0 == c1) continue
            chars[i] = c1
            chars[i + 1] = c0
            val hitIdx = bundle.phraseTable.lookupTop1Chars(chars, len)
            if (hitIdx >= 0) {
                val wt = lexicon.weightAt(hitIdx)
                if (wt >= minWeight) {
                    val mult = if (i % 2 == 0) 1.18 else 1.08
                    val score = wt * mult
                    if (score > bestScore) {
                        bestScore = score
                        bestEntry = hitIdx
                        bestCode = String(chars)
                        bestKind = "swap"
                    }
                }
            }
            chars[i] = c0
            chars[i + 1] = c1
        }

        if (bestEntry < 0) return emptyList()
        val rescuedWord = lexicon.wordAt(bestEntry)
        val rescuedWt = lexicon.weightAt(bestEntry)
        if (exactEntry >= 0) {
            if (rescuedWord == exactDpLiteralWord ||
                rescuedWt.toLong() < exactDpLiteralWeight.coerceAtLeast(1).toLong() * DEAD_CENTER_TOP1_PENETRATION_MIN_RATIO
            ) {
                return emptyList()
            }
        }
        if (!hasInvalidPair && compStrength > 0 && rescuedWt < compStrength / 2) {
            return emptyList()
        }
        val targetRank = if (hasInvalidPair || compStrength == 0 || rescuedWt >= (compStrength * 3) / 2) 0 else 1
        return listOf(
            TypoRescuedCandidate(
                word = rescuedWord,
                canonicalPinyin = lexicon.pinyinAt(bestEntry),
                matchedCode = bestCode,
                weight = rescuedWt,
                targetRank = targetRank,
                editKind = bestKind
            )
        )
    }

    private fun estimateDoublePinyinCompositeStrength(
        code: String,
        bundle: PinyinShuangpinLexiconIndex.SchemeLookupBundle,
        lexicon: PinyinShuangpinLexiconIndex
    ): Int {
        val phrase = bundle.phraseTable
        val single = bundle.singleCharTable
        fun pWt(sub: String): Int = phrase.lookupTop1(sub).let { if (it >= 0) lexicon.weightAt(it) else 0 }
        fun cWt(sub: String): Int = single.lookupTop1(sub).let { if (it >= 0) lexicon.weightAt(it) else 0 }

        return when (code.length) {
            6 -> maxOf(
                minOf(pWt(code.substring(0, 4)), cWt(code.substring(4, 6))),
                minOf(cWt(code.substring(0, 2)), pWt(code.substring(2, 6)))
            )
            8 -> maxOf(
                minOf(pWt(code.substring(0, 4)), pWt(code.substring(4, 8))),
                minOf(pWt(code.substring(0, 6)), cWt(code.substring(6, 8))),
                minOf(cWt(code.substring(0, 2)), pWt(code.substring(2, 8)))
            )
            10 -> maxOf(
                minOf(pWt(code.substring(0, 4)), pWt(code.substring(4, 10))),
                minOf(pWt(code.substring(0, 6)), pWt(code.substring(6, 10)))
            )
            12 -> maxOf(
                minOf(pWt(code.substring(0, 6)), pWt(code.substring(6, 12))),
                minOf(pWt(code.substring(0, 4)), pWt(code.substring(4, 8)), pWt(code.substring(8, 12)))
            )
            else -> 0
        }
    }

    // -------------------------------------------------------------------------
    // Full Pinyin (`rime_ice`)
    // -------------------------------------------------------------------------

    private fun rescueFullPinyin(
        rawCode: String,
        lexicon: PinyinShuangpinLexiconIndex,
        spatialAltsPerChar: List<List<SpatialKeyAlternative>>,
        allowBlockingLoad: Boolean,
        physicalAdjacency: PhysicalKeyAdjacency? = null
    ): List<TypoRescuedCandidate> {
        val len = rawCode.length
        if (len < 1 || len > 16) return emptyList()
        for (ch in rawCode) {
            if (ch !in 'a'..'z') return emptyList()
        }

        val bundle = lexicon.bundleForOrNull(TypoRescueScheme.FULL_PINYIN, allowBlockingLoad) ?: return emptyList()
        val hasSpatial = hasNonEmptySpatialAlts(spatialAltsPerChar, len)

        // 1. Short 1..3-char Full Pinyin: NEVER touch dead-center; border spatial assist only!
        if (len <= 3) {
            if (!hasSpatial) return emptyList()
            return rescueShortBorderSpatial(
                rawCode = rawCode,
                table = bundle.singleCharTable,
                lexicon = lexicon,
                spatialAltsPerChar = spatialAltsPerChar,
                allowSemicolon = false
            )
        }

        // 2. Exact single-syllable guard (`guan`, `kuai`, `xiao`, `shuang`, `liang`, `xiang`, `guang`, etc.)
        if (len <= 6 && lexicon.isCanonicalFullSyllable(rawCode)) {
            val singleEntry = bundle.singleCharTable.lookupTop1(rawCode)
            if (!hasSpatial || singleEntry < 0) return emptyList()
            return rescueShortBorderSpatial(
                rawCode = rawCode,
                table = bundle.singleCharTable,
                lexicon = lexicon,
                spatialAltsPerChar = spatialAltsPerChar,
                allowSemicolon = false
            )
        }

        // 3. Exact Valid Whole-Word Protection (`jiaojue`, `dianna`, `beijin`, `dianhu`, all 80 `CLEAN_GUARD_80`),
        //    with frequency-ratio soft penetration when a raw 557k dictionary contains ultra-low archaic entries
        //    (`店貌 465` vs `电脑 962,942`, `均田 1930` vs `今天 6,508,336`) that would otherwise one-vote-veto rescue:
        val exactPhraseEntry = bundle.phraseTable.lookupTop1(rawCode)
        if (exactPhraseEntry >= 0) {
            val literalWord = lexicon.wordAt(exactPhraseEntry)
            val literalWeight = lexicon.weightAt(exactPhraseEntry)
            if (hasSpatial) {
                val borderHits = rescueWholeWordBorderSpatial(
                    rawCode = rawCode,
                    literalWord = literalWord,
                    literalWeight = literalWeight,
                    phraseTable = bundle.phraseTable,
                    lexicon = lexicon,
                    spatialAltsPerChar = spatialAltsPerChar,
                    allowSemicolon = false
                )
                if (borderHits.isNotEmpty()) return borderHits
            }
            if (len < 5 || literalWeight >= LOW_LITERAL_SECONDARY_RESCUE_MAX_WEIGHT) {
                return emptyList()
            }
            val fullSylCountForLiteral = lexicon.minFullSyllableCount(rawCode)
            val penetrated = findBestFullPinyinNeighborOrSwapRescue(
                rawCode = rawCode,
                bundle = bundle,
                lexicon = lexicon,
                fullSylCount = fullSylCountForLiteral,
                spatialAltsPerChar = spatialAltsPerChar,
                physicalAdjacency = physicalAdjacency
            ) ?: return emptyList()
            if (penetrated.word == literalWord) return emptyList()
            val baseLit = literalWeight.coerceAtLeast(1).toLong()
            return when {
                literalWeight < ULTRA_LOW_LITERAL_TOP1_PENETRATION_FLOOR &&
                    penetrated.weight.toLong() >= baseLit * DEAD_CENTER_TOP1_PENETRATION_MIN_RATIO ->
                    listOf(penetrated.copy(targetRank = 0))
                penetrated.weight.toLong() >= baseLit * DEAD_CENTER_TOP2_PENETRATION_MIN_RATIO ->
                    listOf(penetrated.copy(targetRank = 1))
                else -> emptyList()
            }
        }

        // 4. 4-letter non-dict Full Pinyin (`len == 4`): dead-center stays untouched; border spatial can rescue
        if (len < 5) {
            if (!hasSpatial) return emptyList()
            val spatialHits = collectBorderSpatialPhraseVariants(
                rawCode = rawCode,
                phraseTable = bundle.phraseTable,
                lexicon = lexicon,
                spatialAltsPerChar = spatialAltsPerChar,
                allowSemicolon = false
            )
            val top = spatialHits.firstOrNull() ?: return emptyList()
            if (top.second < 25_000) return emptyList()
            val entryIdx = top.first
            return listOf(
                TypoRescuedCandidate(
                    word = lexicon.wordAt(entryIdx),
                    canonicalPinyin = lexicon.pinyinAt(entryIdx),
                    matchedCode = top.fourth,
                    weight = lexicon.weightAt(entryIdx),
                    targetRank = 0,
                    editKind = "spatial"
                )
            )
        }

        // 5. Multi-word dictionary split guard (e.g. 2-char dict word + 2-char dict word = clean 4-char clause)
        for (cut in 2..(len - 2)) {
            if (bundle.phraseTable.containsRange(rawCode, 0, cut) &&
                bundle.phraseTable.containsRange(rawCode, cut, len)
            ) {
                return emptyList()
            }
        }

        val fullSylCount = lexicon.minFullSyllableCount(rawCode)
        if (fullSylCount != null && fullSylCount >= 3) {
            val compStrength = estimateFullPinyinCompositeStrength(rawCode, bundle, lexicon)
            if (compStrength >= 500_000) return emptyList()
        }

        // 5a. Prioritize border spatial alternatives if present
        if (hasSpatial) {
            val spatialHits = collectBorderSpatialPhraseVariants(
                rawCode = rawCode,
                phraseTable = bundle.phraseTable,
                lexicon = lexicon,
                spatialAltsPerChar = spatialAltsPerChar,
                allowSemicolon = false
            )
            if (spatialHits.isNotEmpty()) {
                val top = spatialHits.first()
                val minSpatialWt = if (fullSylCount == 2) 60_000 else 15_000
                if (top.second >= minSpatialWt) {
                    val entryIdx = top.first
                    return listOf(
                        TypoRescuedCandidate(
                            word = lexicon.wordAt(entryIdx),
                            canonicalPinyin = lexicon.pinyinAt(entryIdx),
                            matchedCode = top.fourth,
                            weight = lexicon.weightAt(entryIdx),
                            targetRank = 0,
                            editKind = "spatial"
                        )
                    )
                }
            }
        }

        // 5b. Dead-center / general 1-edit 2D QWERTY neighbor substitution + vowel pair swap (`ei<->ie`, `ai<->ia`)
        val hit = findBestFullPinyinNeighborOrSwapRescue(
            rawCode = rawCode,
            bundle = bundle,
            lexicon = lexicon,
            fullSylCount = fullSylCount,
            spatialAltsPerChar = spatialAltsPerChar,
            physicalAdjacency = physicalAdjacency
        ) ?: return emptyList()
        return listOf(hit)
    }

    private fun findBestFullPinyinNeighborOrSwapRescue(
        rawCode: String,
        bundle: PinyinShuangpinLexiconIndex.SchemeLookupBundle,
        lexicon: PinyinShuangpinLexiconIndex,
        fullSylCount: Int?,
        spatialAltsPerChar: List<List<SpatialKeyAlternative>>,
        physicalAdjacency: PhysicalKeyAdjacency?
    ): TypoRescuedCandidate? {
        val len = rawCode.length
        val useLiveAdj = physicalAdjacency != null && !physicalAdjacency.isEmpty
        var bestScore = 0.0
        var bestEntry = -1
        var bestCode = ""
        var bestKind = ""

        val chars = rawCode.toCharArray()
        for (i in 0 until len) {
            val orig = chars[i]
            val nbs = if (useLiveAdj) {
                physicalAdjacency!!.neighborsOf(orig) ?: continue
            } else {
                QWERTY_NEIGHBORS[orig] ?: continue
            }
            val sameRowSet = if (useLiveAdj) {
                physicalAdjacency!!.sameRowNeighborsOf(orig)
            } else {
                QWERTY_SAME_ROW_NEIGHBORS[orig].orEmpty()
            }
            val posAlts = spatialAltsPerChar.getOrNull(i).orEmpty()
            for (nb in nbs) {
                if (nb == ';') continue
                chars[i] = nb
                val hitIdx = bundle.phraseTable.lookupTop1Chars(chars, len)
                if (hitIdx >= 0) {
                    val wt = lexicon.weightAt(hitIdx)
                    val sameRow = nb in sameRowSet
                    val hasPosAlt = posAlts.any { it.altChar == nb }
                    val minWt = when {
                        hasPosAlt -> 30_000
                        fullSylCount == null -> if (sameRow) 25_000 else 45_000
                        fullSylCount == 2 -> if (sameRow) 750_000 else 1_500_000
                        else -> if (sameRow) 35_000 else 80_000
                    }
                    if (wt >= minWt) {
                        val mult = when {
                            hasPosAlt -> 1.60
                            sameRow -> 1.25
                            else -> 1.0
                        }
                        val score = wt * mult
                        if (score > bestScore) {
                            bestScore = score
                            bestEntry = hitIdx
                            bestCode = String(chars)
                            bestKind = if (hasPosAlt) "spatial" else "neighbor_sub"
                        }
                    }
                }
            }
            chars[i] = orig
        }

        for ((pat, rep) in FULL_PINYIN_VOWEL_SWAPS) {
            var idx = rawCode.indexOf(pat)
            while (idx >= 0) {
                val candCode = rawCode.substring(0, idx) + rep + rawCode.substring(idx + 2)
                val hitIdx = bundle.phraseTable.lookupTop1(candCode)
                if (hitIdx >= 0) {
                    val wt = lexicon.weightAt(hitIdx)
                    val minWt = when (fullSylCount) {
                        null -> 30_000
                        2 -> 750_000
                        else -> 35_000
                    }
                    if (wt >= minWt) {
                        val score = wt * 1.25
                        if (score > bestScore) {
                            bestScore = score
                            bestEntry = hitIdx
                            bestCode = candCode
                            bestKind = "swap"
                        }
                    }
                }
                idx = rawCode.indexOf(pat, idx + 1)
            }
        }

        if (bestEntry < 0) return null
        return TypoRescuedCandidate(
            word = lexicon.wordAt(bestEntry),
            canonicalPinyin = lexicon.pinyinAt(bestEntry),
            matchedCode = bestCode,
            weight = lexicon.weightAt(bestEntry),
            targetRank = 0,
            editKind = bestKind
        )
    }

    private fun estimateFullPinyinCompositeStrength(
        code: String,
        bundle: PinyinShuangpinLexiconIndex.SchemeLookupBundle,
        lexicon: PinyinShuangpinLexiconIndex
    ): Int {
        val phrase = bundle.phraseTable
        val single = bundle.singleCharTable
        var best = 0
        for (cut in 1 until code.length) {
            val left = code.substring(0, cut)
            val right = code.substring(cut)
            if (left.length <= 6 && lexicon.isCanonicalFullSyllable(left)) {
                val pIdx = phrase.lookupTop1(right)
                val cIdx = single.lookupTop1(left)
                if (pIdx >= 0 && cIdx >= 0) {
                    best = maxOf(best, minOf(lexicon.weightAt(pIdx), lexicon.weightAt(cIdx)))
                }
            }
            if (right.length <= 6 && lexicon.isCanonicalFullSyllable(right)) {
                val pIdx = phrase.lookupTop1(left)
                val cIdx = single.lookupTop1(right)
                if (pIdx >= 0 && cIdx >= 0) {
                    best = maxOf(best, minOf(lexicon.weightAt(pIdx), lexicon.weightAt(cIdx)))
                }
            }
        }
        return best
    }

    // -------------------------------------------------------------------------
    // Shared Border Spatial Helpers
    // -------------------------------------------------------------------------

    private fun hasNonEmptySpatialAlts(
        spatialAltsPerChar: List<List<SpatialKeyAlternative>>,
        len: Int
    ): Boolean {
        if (spatialAltsPerChar.isEmpty()) return false
        val limit = minOf(len, spatialAltsPerChar.size)
        for (i in 0 until limit) {
            if (spatialAltsPerChar[i].isNotEmpty()) return true
        }
        return false
    }

    private fun rescueShortBorderSpatial(
        rawCode: String,
        table: PinyinShuangpinLexiconIndex.FlatCodeTable,
        lexicon: PinyinShuangpinLexiconIndex,
        spatialAltsPerChar: List<List<SpatialKeyAlternative>>,
        allowSemicolon: Boolean
    ): List<TypoRescuedCandidate> {
        val literalIdx = table.lookupTop1(rawCode)
        val literalWord = if (literalIdx >= 0) lexicon.wordAt(literalIdx) else ""
        val literalWt = if (literalIdx >= 0) lexicon.weightAt(literalIdx) else 0
        val logLiteral = if (literalWt > 0) ln(literalWt.toDouble()) else 0.0

        val variants = collectBorderSpatialPhraseVariants(
            rawCode = rawCode,
            phraseTable = table,
            lexicon = lexicon,
            spatialAltsPerChar = spatialAltsPerChar,
            allowSemicolon = allowSemicolon
        )
        for ((entryIdx, wt, sumPenalty, candCode) in variants) {
            val word = lexicon.wordAt(entryIdx)
            if (word == literalWord) continue
            if (literalWt <= 0) {
                return listOf(
                    TypoRescuedCandidate(
                        word = word,
                        canonicalPinyin = lexicon.pinyinAt(entryIdx),
                        matchedCode = candCode,
                        weight = wt,
                        targetRank = 0,
                        editKind = "spatial"
                    )
                )
            }
            val logAdv = ln(wt.toDouble()) - logLiteral - SPATIAL_LOG_PENALTY_SLOPE * sumPenalty
            if (logAdv > 0.0) {
                return listOf(
                    TypoRescuedCandidate(
                        word = word,
                        canonicalPinyin = lexicon.pinyinAt(entryIdx),
                        matchedCode = candCode,
                        weight = wt,
                        targetRank = 0,
                        editKind = "spatial"
                    )
                )
            }
            if (logAdv >= SHORT_BORDER_TOP2_MIN_LOG_SCORE) {
                return listOf(
                    TypoRescuedCandidate(
                        word = word,
                        canonicalPinyin = lexicon.pinyinAt(entryIdx),
                        matchedCode = candCode,
                        weight = wt,
                        targetRank = 1,
                        editKind = "spatial"
                    )
                )
            }
        }
        return emptyList()
    }

    private fun rescueWholeWordBorderSpatial(
        rawCode: String,
        literalWord: String,
        literalWeight: Int,
        phraseTable: PinyinShuangpinLexiconIndex.FlatCodeTable,
        lexicon: PinyinShuangpinLexiconIndex,
        spatialAltsPerChar: List<List<SpatialKeyAlternative>>,
        allowSemicolon: Boolean
    ): List<TypoRescuedCandidate> {
        val logLiteral = ln(literalWeight.coerceAtLeast(1).toDouble())
        val variants = collectBorderSpatialPhraseVariants(
            rawCode = rawCode,
            phraseTable = phraseTable,
            lexicon = lexicon,
            spatialAltsPerChar = spatialAltsPerChar,
            allowSemicolon = allowSemicolon
        )
        for ((entryIdx, wt, sumPenalty, candCode) in variants) {
            val word = lexicon.wordAt(entryIdx)
            if (word == literalWord || wt < WHOLE_WORD_BORDER_MIN_WEIGHT) continue
            val logAdv = ln(wt.toDouble()) - logLiteral - SPATIAL_LOG_PENALTY_SLOPE * sumPenalty
            when {
                logAdv >= WHOLE_WORD_BORDER_TOP1_LOG_ADVANTAGE -> {
                    return listOf(
                        TypoRescuedCandidate(
                            word = word,
                            canonicalPinyin = lexicon.pinyinAt(entryIdx),
                            matchedCode = candCode,
                            weight = wt,
                            targetRank = 0,
                            editKind = "spatial"
                        )
                    )
                }
                logAdv >= WHOLE_WORD_BORDER_TOP2_MIN_LOG_SCORE -> {
                    return listOf(
                        TypoRescuedCandidate(
                            word = word,
                            canonicalPinyin = lexicon.pinyinAt(entryIdx),
                            matchedCode = candCode,
                            weight = wt,
                            targetRank = 1,
                            editKind = "spatial"
                        )
                    )
                }
            }
        }
        return emptyList()
    }

    /**
     * Evaluates 1-position (and up to 2-position across active border touches) spatial alternatives,
     * returning `(entryIdx, weight, totalLogPenalty, matchedCode)` sorted by descending posterior score.
     */
    private fun collectBorderSpatialPhraseVariants(
        rawCode: String,
        phraseTable: PinyinShuangpinLexiconIndex.FlatCodeTable,
        lexicon: PinyinShuangpinLexiconIndex,
        spatialAltsPerChar: List<List<SpatialKeyAlternative>>,
        allowSemicolon: Boolean
    ): List<Quadruple> {
        val len = rawCode.length
        val borderPositions = ArrayList<Int>(4)
        for (i in 0 until minOf(len, spatialAltsPerChar.size)) {
            if (spatialAltsPerChar[i].isNotEmpty()) borderPositions.add(i)
        }
        if (borderPositions.isEmpty()) return emptyList()

        val hits = ArrayList<Quadruple>(8)
        val chars = rawCode.toCharArray()

        // 1-edit border variants
        for (pos in borderPositions) {
            val orig = chars[pos]
            for (alt in spatialAltsPerChar[pos]) {
                val c = alt.altChar.lowercaseChar()
                if (c == orig || !DoublePinyinSchemeEncoder.isShuangpinKeyChar(c, allowSemicolon)) continue
                chars[pos] = c
                val candCode = String(chars)
                val entryIdx = phraseTable.lookupTop1(candCode)
                if (entryIdx >= 0) {
                    val wt = lexicon.weightAt(entryIdx)
                    val pen = alt.logPenalty.coerceAtLeast(0f)
                    hits.add(Quadruple(entryIdx, wt, pen.toDouble(), candCode))
                }
            }
            chars[pos] = orig
        }

        // 2-edit border variants when 2+ keys had genuine boundary touches (e.g. `uuru -> uitu @ 55%`)
        if (borderPositions.size >= 2) {
            val maxPosPairs = minOf(borderPositions.size, 4)
            for (a in 0 until maxPosPairs) {
                val posA = borderPositions[a]
                val origA = chars[posA]
                val altA = spatialAltsPerChar[posA].first()
                val cA = altA.altChar.lowercaseChar()
                if (cA == origA || !DoublePinyinSchemeEncoder.isShuangpinKeyChar(cA, allowSemicolon)) continue
                chars[posA] = cA
                for (b in (a + 1) until maxPosPairs) {
                    val posB = borderPositions[b]
                    val origB = chars[posB]
                    val altB = spatialAltsPerChar[posB].first()
                    val cB = altB.altChar.lowercaseChar()
                    if (cB != origB && DoublePinyinSchemeEncoder.isShuangpinKeyChar(cB, allowSemicolon)) {
                        chars[posB] = cB
                        val candCode = String(chars)
                        val entryIdx = phraseTable.lookupTop1(candCode)
                        if (entryIdx >= 0) {
                            val wt = lexicon.weightAt(entryIdx)
                            val pen = (altA.logPenalty.coerceAtLeast(0f) + altB.logPenalty.coerceAtLeast(0f)).toDouble()
                            hits.add(Quadruple(entryIdx, wt, pen, candCode))
                        }
                        chars[posB] = origB
                    }
                }
                chars[posA] = origA
            }
        }

        if (hits.size > 1) {
            hits.sortByDescending { ln(it.second.coerceAtLeast(1).toDouble()) - SPATIAL_LOG_PENALTY_SLOPE * it.third }
        }
        return hits
    }

    private data class Quadruple(
        val first: Int,
        val second: Int,
        val third: Double,
        val fourth: String
    )

    private val FULL_PINYIN_VOWEL_SWAPS = arrayOf(
        "ei" to "ie",
        "ie" to "ei",
        "ai" to "ia",
        "ia" to "ai"
    )
}
