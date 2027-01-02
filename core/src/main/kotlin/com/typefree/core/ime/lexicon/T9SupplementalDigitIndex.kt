package com.typefree.core.ime.lexicon

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Locale
import java.util.zip.CRC32

/**
 * Arbitrary-length exact T9 digit supplemental lexicon index (`t9_ext_supplement.t9idx`) and
 * guarded Rank 4/5 candidate merger for 9-key Pinyin (`t9`).
 *
 * Pure Kotlin JVM 17 implementation:
 * - Indexes multi-character (`>= 2` code points, `>= 4` T9 digits, up to `512` digits with zero
 *   64-bit truncation on >20-digit proper nouns/idioms/clauses) reliably Pinyin-annotated entries from
 *   extended dictionaries (such as `cn_dicts/ext.dict.yaml` and optional domain dictionaries)
 *   that are not already high-ranked in the 153k core `t9_core_base` lexicon.
 * - Compiles into a compact length-bucketed BCD-nibble binary file (`t9_ext_supplement.t9idx`)
 *   searchable via `MappedByteBuffer` or `ByteBuffer` with zero per-step heap allocations during
 *   binary search (`p95 < 0.05 ms` / `50 us`).
 * - Supports left-rail locked-syllable prefix filtering (e.g. locked `"ni'"` + unlocked `"426"`
 *   or mixed `"ni'426"` or full `"64426"` with `lockedSyllables = listOf("ni")`).
 * - Embeds a zero-heap mmapped `T9CoreCodeGuard` (`keyed` `(word, currentDigits)` Code+Surface
 *   Guard) protecting core lexicon & user dictionary matches (full-code, all-initial-abbrev
 *   including `zh/ch/sh` 2-digit initials, last-syllable-abbrev, and direct `cn_en_t9` codes)
 *   in slots `#4` and `#5` while never displacing Top-3 (`indices 0..2`) on normal matches.
 */
class T9SupplementalDigitIndex private constructor(
    private val buffer: ByteBuffer,
    val sourceSignature: String,
    val totalEntries: Int,
    val uniqueDigitKeys: Int,
    val maxDigitLength: Int,
    private val syllablePool: Array<String>,
    private val syllableDigitsPool: Array<String>,
    private val syllableIsZhChShPool: BooleanArray,
    private val syllableIdByText: Map<String, Int>,
    private val bucketKeyCounts: IntArray,
    private val bucketKeysOffsets: IntArray,
    private val keysSectionStart: Int,
    private val postingsSectionStart: Int,
    private val postingsSectionEnd: Int,
    val coreCodeGuard: T9CoreCodeGuard
) {

    data class SupplementalEntry(
        val word: String,
        val normalizedPinyin: String,
        val weight: Int,
        val digitLength: Int
    )

    data class SupplementalCandidateTag(
        val isSupplementalExact: Boolean = true,
        val canonicalPinyin: String,
        val consumedDigitLen: Int,
        val weight: Int = 0
    )

    data class MergedCandidateItem<T>(
        val candidate: T,
        val isSupplementalExact: Boolean,
        val canonicalPinyin: String? = null,
        val consumedDigitLen: Int = 0,
        val weight: Int = 0
    )

    data class T9MergeResult<T>(
        val items: List<MergedCandidateItem<T>>,
        val candidates: List<T>,
        val injectedCount: Int
    )

    fun interface T9ProtectedCodeChecker {
        fun isProtected(word: String, activeDigits: String): Boolean
    }

    internal data class LockedTokenConstraint(
        val token: String,
        val digits: String,
        val exactSyllableId: Int,
        val isExactFullSyllable: Boolean
    )

    internal data class ParsedT9Query(
        val fullDigits: String,
        val constraints: List<LockedTokenConstraint>
    )

    /**
     * Looks up exact T9 digit matches for [digitsOrRawCode] (supporting either pure digits like
     * `"64426"` / `"24..80 digits"`, or mixed locked-syllable T9 raw codes like `"ni'426"` /
     * `"ni'hao'62"`), optionally filtered by [lockedSyllables] prefix(es).
     *
     * When [unlockedDigitsOnly] is `true`, [digitsOrRawCode] is treated purely as the trailing
     * unlocked digits after [lockedSyllables], so the queried full digit key is
     * `lockedDigits + digitsOrRawCode`.
     */
    fun lookupExact(
        digitsOrRawCode: String,
        lockedSyllables: List<String> = emptyList(),
        limit: Int = DEFAULT_LOOKUP_LIMIT,
        unlockedDigitsOnly: Boolean = false
    ): List<SupplementalEntry> {
        if (limit <= 0 || totalEntries == 0) return emptyList()
        val parsed = parseT9Query(
            rawInput = digitsOrRawCode,
            explicitLockedSyllables = lockedSyllables,
            unlockedDigitsOnly = unlockedDigitsOnly
        ) ?: return emptyList()
        return executeExactLookup(parsed, limit)
    }

    /**
     * Unambiguous convenience lookup when the caller separately holds left-rail [lockedSyllables]
     * (e.g. `listOf("ni'")`) and trailing [unlockedDigits] (e.g. `"426"`), matching full digit key
     * `lockedDigits + unlockedDigits` and verifying `normalizedPinyin` starts with [lockedSyllables].
     */
    fun lookupLocked(
        lockedSyllables: List<String>,
        unlockedDigits: String,
        limit: Int = DEFAULT_LOOKUP_LIMIT
    ): List<SupplementalEntry> {
        return lookupExact(
            digitsOrRawCode = unlockedDigits,
            lockedSyllables = lockedSyllables,
            limit = limit,
            unlockedDigitsOnly = true
        )
    }

    private fun executeExactLookup(parsed: ParsedT9Query, limit: Int): List<SupplementalEntry> {
        val fullDigits = parsed.fullDigits
        val len = fullDigits.length
        if (len < MIN_INDEXED_DIGITS || len > maxDigitLength || len >= bucketKeyCounts.size) return emptyList()
        val keyCount = bucketKeyCounts[len]
        if (keyCount <= 0) return emptyList()

        val keysBase = bucketKeysOffsets[len]
        val packedKeyBytes = (len + 1) ushr 1
        val recordStride = packedKeyBytes + 4
        val bucketBytes = keyCount.toLong() * recordStride.toLong()
        if (keysBase < keysSectionStart ||
            keysBase.toLong() + bucketBytes > postingsSectionStart.toLong() ||
            postingsSectionStart > postingsSectionEnd ||
            postingsSectionEnd > buffer.limit()
        ) {
            return emptyList()
        }
        val buf = buffer

        return try {
            var low = 0
            var high = keyCount - 1
            var postingOffset = -1

            while (low <= high) {
                val mid = (low + high) ushr 1
                val recPosLong = keysBase.toLong() + mid.toLong() * recordStride.toLong()
                if (recPosLong < keysSectionStart.toLong() ||
                    recPosLong + recordStride.toLong() > postingsSectionStart.toLong()
                ) {
                    return emptyList()
                }
                val recPos = recPosLong.toInt()
                val cmp = comparePackedKeyWithDigits(buf, recPos, fullDigits, len)
                if (cmp == INVALID_BCD_COMPARE_SENTINEL) {
                    return emptyList()
                }
                when {
                    cmp < 0 -> low = mid + 1
                    cmp > 0 -> high = mid - 1
                    else -> {
                        postingOffset = buf.getInt(recPos + packedKeyBytes)
                        break
                    }
                }
            }

            if (postingOffset < postingsSectionStart || postingOffset >= postingsSectionEnd) {
                return emptyList()
            }
            decodePostingList(
                buf = buf,
                startOffset = postingOffset,
                endLimit = postingsSectionEnd,
                digitLength = len,
                constraints = parsed.constraints,
                limit = limit
            )
        } catch (_: IOException) {
            emptyList()
        } catch (_: IndexOutOfBoundsException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun decodePostingList(
        buf: ByteBuffer,
        startOffset: Int,
        endLimit: Int,
        digitLength: Int,
        constraints: List<LockedTokenConstraint>,
        limit: Int
    ): List<SupplementalEntry> {
        if (startOffset < postingsSectionStart || startOffset >= endLimit || endLimit > buf.limit()) {
            return emptyList()
        }
        var pos = startOffset
        val entryCount = readVarIntBounded(buf, pos, endLimit) { pos = it }
        if (entryCount <= 0) return emptyList()

        // Fast fail if a full locked syllable never even appears in this index's syllable pool.
        for (i in constraints.indices) {
            val c = constraints[i]
            if (c.isExactFullSyllable && c.exactSyllableId < 0) {
                return emptyList()
            }
        }

        val results = ArrayList<SupplementalEntry>(minOf(entryCount, limit))
        var seenSingleWord: String? = null
        var seenWords: HashSet<String>? = null
        var sylScratch = IntArray(16)

        for (eIdx in 0 until entryCount) {
            val weight = readVarIntBounded(buf, pos, endLimit) { pos = it }
            if (weight < 0) return emptyList()
            val wordByteLen = readVarIntBounded(buf, pos, endLimit) { pos = it }
            if (wordByteLen <= 0 || pos.toLong() + wordByteLen.toLong() > endLimit.toLong()) {
                return emptyList()
            }
            val wordByteStart = pos
            pos += wordByteLen

            val sylCount = readVarIntBounded(buf, pos, endLimit) { pos = it }
            if (sylCount <= 0 || sylCount > MAX_INDEXED_DIGITS) {
                return emptyList()
            }
            if (sylCount > sylScratch.size) {
                sylScratch = IntArray(maxOf(sylCount, sylScratch.size * 2))
            }
            for (s in 0 until sylCount) {
                val sid = readVarIntBounded(buf, pos, endLimit) { pos = it }
                if (sid < 0 || sid >= syllablePool.size) {
                    return emptyList()
                }
                sylScratch[s] = sid
            }

            if (constraints.isNotEmpty() && !matchesLockedConstraints(sylScratch, sylCount, constraints)) {
                continue
            }

            val word = decodeUtf8Bounded(buf, wordByteStart, wordByteLen, endLimit)
            val isDuplicate = when {
                seenWords != null -> !seenWords.add(word)
                seenSingleWord == null -> {
                    seenSingleWord = word
                    false
                }
                seenSingleWord == word -> true
                else -> {
                    val set = HashSet<String>(8)
                    set.add(seenSingleWord)
                    set.add(word)
                    seenWords = set
                    false
                }
            }
            if (isDuplicate) continue

            val pinyin = buildNormalizedPinyinString(sylScratch, sylCount)
            results.add(
                SupplementalEntry(
                    word = word,
                    normalizedPinyin = pinyin,
                    weight = weight,
                    digitLength = digitLength
                )
            )
            if (results.size >= limit) break
        }
        return results
    }

    private fun matchesLockedConstraints(
        sylIds: IntArray,
        sylCount: Int,
        constraints: List<LockedTokenConstraint>
    ): Boolean {
        if (sylCount < constraints.size) return false
        for (i in constraints.indices) {
            val c = constraints[i]
            val sid = sylIds[i]
            if (sid < 0 || sid >= syllablePool.size) return false
            if (c.isExactFullSyllable) {
                if (sid != c.exactSyllableId) return false
            } else {
                if (!syllablePool[sid].startsWith(c.token)) return false
            }
        }
        return true
    }

    private fun buildNormalizedPinyinString(sylIds: IntArray, sylCount: Int): String {
        if (sylCount <= 0) return ""
        if (sylCount == 1) return syllablePool[sylIds[0]]
        val sb = StringBuilder(sylCount * 4)
        for (i in 0 until sylCount) {
            if (i > 0) sb.append(' ')
            sb.append(syllablePool[sylIds[i]])
        }
        return sb.toString()
    }

    private fun parseT9Query(
        rawInput: String,
        explicitLockedSyllables: List<String>,
        unlockedDigitsOnly: Boolean
    ): ParsedT9Query? {
        if (rawInput.isEmpty() && explicitLockedSyllables.isEmpty()) return null
        for (i in rawInput.indices) {
            val ch = rawInput[i]
            val ok = ch in '2'..'9' || ch in 'a'..'z' || ch in 'A'..'Z' || ch == '\'' || ch == ' ' || ch == 'ü' || ch == 'Ü'
            if (!ok) return null
        }

        val parsedInlineLocked = ArrayList<String>(4)
        val trailingDigits = StringBuilder(rawInput.length)
        var seenDigit = false

        var cursor = 0
        while (cursor < rawInput.length) {
            val ch = rawInput[cursor]
            if (ch == '\'' || ch == ' ') {
                cursor++
                continue
            }
            if (ch in '2'..'9') {
                seenDigit = true
                trailingDigits.append(ch)
                cursor++
            } else {
                // Letter run: must appear strictly before any unlocked digit segment.
                if (seenDigit) return null
                val start = cursor
                while (cursor < rawInput.length) {
                    val c = rawInput[cursor]
                    if (c in 'a'..'z' || c in 'A'..'Z' || c == 'ü' || c == 'Ü') {
                        cursor++
                    } else {
                        break
                    }
                }
                parsedInlineLocked.add(rawInput.substring(start, cursor))
            }
        }

        val rawLockedTokens = if (explicitLockedSyllables.isNotEmpty() && parsedInlineLocked.isEmpty()) {
            splitLockedSyllableInputs(explicitLockedSyllables) ?: return null
        } else if (parsedInlineLocked.isNotEmpty() && explicitLockedSyllables.isEmpty()) {
            parsedInlineLocked
        } else if (parsedInlineLocked.isNotEmpty() && explicitLockedSyllables.isNotEmpty()) {
            val explicitSplit = splitLockedSyllableInputs(explicitLockedSyllables) ?: return null
            if (normalizeTokenList(parsedInlineLocked) == normalizeTokenList(explicitSplit)) {
                parsedInlineLocked
            } else {
                return null
            }
        } else {
            emptyList()
        }

        val constraints = ArrayList<LockedTokenConstraint>(rawLockedTokens.size)
        val lockedDigitsBuilder = StringBuilder(rawLockedTokens.size * 4)
        for (rawTok in rawLockedTokens) {
            val constraint = buildLockedConstraint(rawTok) ?: return null
            constraints.add(constraint)
            lockedDigitsBuilder.append(constraint.digits)
        }

        val lockedDigits = lockedDigitsBuilder.toString()
        val rawDigitsStr = trailingDigits.toString()
        val fullDigits = when {
            parsedInlineLocked.isNotEmpty() || unlockedDigitsOnly -> lockedDigits + rawDigitsStr
            lockedDigits.isEmpty() -> rawDigitsStr
            else -> {
                if (!rawDigitsStr.startsWith(lockedDigits)) return null
                rawDigitsStr
            }
        }

        if (fullDigits.length < MIN_INDEXED_DIGITS || fullDigits.length > MAX_INDEXED_DIGITS) {
            return null
        }
        return ParsedT9Query(fullDigits = fullDigits, constraints = constraints)
    }

    private fun buildLockedConstraint(rawToken: String): LockedTokenConstraint? {
        val normFull = normalizePinyinSyllable(rawToken)
        if (normFull != null) {
            val digits = syllableToDigitsFast(normFull)
            if (digits.isEmpty()) return null
            val sid = syllableIdByText[normFull] ?: -1
            return LockedTokenConstraint(
                token = normFull,
                digits = digits,
                exactSyllableId = sid,
                isExactFullSyllable = true
            )
        }
        val clean = rawToken.trim().lowercase(Locale.ROOT)
        if (clean in VALID_CONSONANT_INITIALS) {
            val digits = syllableToDigitsFast(clean)
            if (digits.isEmpty()) return null
            return LockedTokenConstraint(
                token = clean,
                digits = digits,
                exactSyllableId = -1,
                isExactFullSyllable = false
            )
        }
        return null
    }

    /**
     * Guarded Rank 4/5 candidate merger adopting the keyed `(word, currentDigits)` Code+Surface Guard.
     *
     * Rules enforced:
     * 1. Activates only when `totalDigits >= 4` and there is zero unconsumed trailing garbage.
     * 2. Never displaces Top-3 (`indices 0..2`) on normal matches. Displacing `#1..#2` is allowed
     *    ONLY when Rime returned 0 full-span candidates (empty or short partial prefixes only) AND
     *    this supplemental index has an exact full-span multi-character match.
     * 3. For slots `#4` and `#5` (`indices 3..4`, or appending when Rime returned `< 5` candidates):
     *    protects every existing Rime candidate whose `(word, fullDigits)` is a valid full-code,
     *    all-initial-abbrev, last-syllable-abbrev, or direct `cn_en_t9` match in [protectedCodeChecker]
     *    (defaulting to [coreCodeGuard]), guaranteeing 0 loss on protected core candidates in
     *    `indices 0..4`.
     * 4. Inserts up to `1..2` ([maxInjected]) deduplicated exact-span supplemental phrases into
     *    unprotected `#4/#5` slots, pushing displaced items down to `#6+` rather than deleting them,
     *    and tagging each injected item with `(isSupplementalExact = true, canonicalPinyin, consumedDigitLen)`.
     */
    fun <T> mergeSupplementalCandidates(
        rimeCandidates: List<T>,
        activeCode: String,
        lockedSyllables: List<String> = emptyList(),
        unlockedDigitsOnly: Boolean = false,
        hasUnconsumedTrailingGarbage: Boolean = false,
        protectedCodeChecker: T9ProtectedCodeChecker? = coreCodeGuard,
        maxInjected: Int = DEFAULT_MAX_INJECTED,
        overrideHits: List<SupplementalEntry>? = null,
        frozenPrefixText: String = "",
        activeTailCode: String? = null,
        textExtractor: (T) -> String,
        commentExtractor: (T) -> String = { "" },
        rimeCandidateFullSpanPredicate: ((T) -> Boolean)? = null,
        supplementalCandidateFactory: (word: String, tag: SupplementalCandidateTag) -> T
    ): T9MergeResult<T> {
        if (hasUnconsumedTrailingGarbage || maxInjected <= 0 || (overrideHits == null && totalEntries == 0)) {
            return unchangedMergeResult(rimeCandidates)
        }
        val parsed = parseT9Query(
            rawInput = activeCode,
            explicitLockedSyllables = lockedSyllables,
            unlockedDigitsOnly = unlockedDigitsOnly
        ) ?: return unchangedMergeResult(rimeCandidates)

        val supplementalHits = overrideHits ?: executeExactLookup(parsed, limit = maxOf(8, maxInjected * 4))
        if (supplementalHits.isEmpty()) {
            return unchangedMergeResult(rimeCandidates)
        }

        val effectiveChecker = buildCompositeProtectedChecker(
            baseChecker = protectedCodeChecker,
            frozenPrefixText = frozenPrefixText,
            activeTailCode = activeTailCode
        )

        return mergePrecomputedSupplementalCandidates(
            rimeCandidates = rimeCandidates,
            fullDigits = parsed.fullDigits,
            supplementalHits = supplementalHits,
            hasUnconsumedTrailingGarbage = false,
            protectedCodeChecker = effectiveChecker,
            maxInjected = maxInjected,
            textExtractor = textExtractor,
            commentExtractor = commentExtractor,
            rimeCandidateFullSpanPredicate = rimeCandidateFullSpanPredicate,
            supplementalCandidateFactory = supplementalCandidateFactory
        )
    }

    /**
     * Guarded Rank 4/5 post-freeze merger for reconstructed full-composition `.t9idx` hits (`P1-03`).
     * Evaluates the exact same `T9CoreCodeGuard` Rank 4/5 protection invariants (`masks 0..3`) against
     * both full reconstructed `(word, fullLogicalCode)` pairs and `(tailWord, activeTailCode)` pairs
     * when a sliding frozen prefix [frozenPrefixText] is present, eliminating blind index-3 displacement.
     */
    fun <T> mergePrecomputedSupplementalHits(
        rimeCandidates: List<T>,
        fullLogicalCode: String,
        supplementalHits: List<SupplementalEntry>,
        lockedSyllables: List<String> = emptyList(),
        unlockedDigitsOnly: Boolean = false,
        hasUnconsumedTrailingGarbage: Boolean = false,
        protectedCodeChecker: T9ProtectedCodeChecker? = coreCodeGuard,
        maxInjected: Int = DEFAULT_MAX_INJECTED,
        frozenPrefixText: String = "",
        activeTailCode: String? = null,
        textExtractor: (T) -> String,
        commentExtractor: (T) -> String = { "" },
        rimeCandidateFullSpanPredicate: ((T) -> Boolean)? = null,
        supplementalCandidateFactory: (word: String, tag: SupplementalCandidateTag) -> T
    ): T9MergeResult<T> {
        return mergeSupplementalCandidates(
            rimeCandidates = rimeCandidates,
            activeCode = fullLogicalCode,
            lockedSyllables = lockedSyllables,
            unlockedDigitsOnly = unlockedDigitsOnly,
            hasUnconsumedTrailingGarbage = hasUnconsumedTrailingGarbage,
            protectedCodeChecker = protectedCodeChecker,
            maxInjected = maxInjected,
            overrideHits = supplementalHits,
            frozenPrefixText = frozenPrefixText,
            activeTailCode = activeTailCode,
            textExtractor = textExtractor,
            commentExtractor = commentExtractor,
            rimeCandidateFullSpanPredicate = rimeCandidateFullSpanPredicate,
            supplementalCandidateFactory = supplementalCandidateFactory
        )
    }

    /**
     * Convenience overload for plain `List<String>` candidate lists in tests & lightweight callers.
     */
    fun mergeSupplementalStringCandidates(
        rimeCandidates: List<String>,
        activeCode: String,
        lockedSyllables: List<String> = emptyList(),
        unlockedDigitsOnly: Boolean = false,
        hasUnconsumedTrailingGarbage: Boolean = false,
        protectedCodeChecker: T9ProtectedCodeChecker? = coreCodeGuard,
        maxInjected: Int = DEFAULT_MAX_INJECTED,
        overrideHits: List<SupplementalEntry>? = null,
        frozenPrefixText: String = "",
        activeTailCode: String? = null,
        rimeCandidateFullSpanPredicate: ((String) -> Boolean)? = null
    ): T9MergeResult<String> {
        return mergeSupplementalCandidates(
            rimeCandidates = rimeCandidates,
            activeCode = activeCode,
            lockedSyllables = lockedSyllables,
            unlockedDigitsOnly = unlockedDigitsOnly,
            hasUnconsumedTrailingGarbage = hasUnconsumedTrailingGarbage,
            protectedCodeChecker = protectedCodeChecker,
            maxInjected = maxInjected,
            overrideHits = overrideHits,
            frozenPrefixText = frozenPrefixText,
            activeTailCode = activeTailCode,
            textExtractor = { it },
            rimeCandidateFullSpanPredicate = rimeCandidateFullSpanPredicate,
            supplementalCandidateFactory = { word, _ -> word }
        )
    }

    private fun buildCompositeProtectedChecker(
        baseChecker: T9ProtectedCodeChecker?,
        frozenPrefixText: String,
        activeTailCode: String?
    ): T9ProtectedCodeChecker? {
        if (baseChecker == null) return null
        if (frozenPrefixText.isEmpty() || activeTailCode.isNullOrEmpty()) return baseChecker
        val tailDigits = parseT9Query(
            rawInput = activeTailCode,
            explicitLockedSyllables = emptyList(),
            unlockedDigitsOnly = false
        )?.fullDigits ?: return baseChecker
        return T9ProtectedCodeChecker { word, fullDigits ->
            if (baseChecker.isProtected(word, fullDigits)) {
                true
            } else if (word.length > frozenPrefixText.length && word.startsWith(frozenPrefixText)) {
                val tailWord = word.substring(frozenPrefixText.length)
                baseChecker.isProtected(tailWord, tailDigits)
            } else {
                false
            }
        }
    }

    /**
     * Keyed `(word, activeDigits)` Code+Surface Guard backed either by the memory-mapped Section 3
     * of a `.t9idx` file (`0` heap overhead for the 153k core word table) or an in-memory map.
     */
    class T9CoreCodeGuard internal constructor(
        private val mmappedBuffer: ByteBuffer?,
        private val coreWordCount: Int,
        private val coreOffsetsBase: Int,
        private val corePayloadBase: Int,
        private val corePayloadLimit: Int,
        private val syllableDigitsPool: Array<String>,
        private val syllableIsZhChShPool: BooleanArray,
        private val directExactCodePairs: Set<String>,
        private val inMemoryReadingsByWord: Map<String, List<Array<String>>>?
    ) : T9ProtectedCodeChecker {

        override fun isProtected(word: String, activeDigits: String): Boolean {
            if (word.isEmpty() || activeDigits.length !in MIN_INDEXED_DIGITS..MAX_INDEXED_DIGITS) return false
            for (i in activeDigits.indices) {
                if (activeDigits[i] !in '2'..'9') return false
            }
            if (directExactCodePairs.isNotEmpty() && "$word\t$activeDigits" in directExactCodePairs) {
                return true
            }

            val inMem = inMemoryReadingsByWord
            if (inMem != null) {
                val readings = inMem[word] ?: return false
                for (syls in readings) {
                    if (matchesSyllablesToT9Digits(syls, activeDigits)) return true
                }
                return false
            }

            val buf = mmappedBuffer ?: return false
            if (coreWordCount <= 0) return false
            if (coreOffsetsBase < 0 ||
                coreOffsetsBase.toLong() + coreWordCount.toLong() * 4L > corePayloadBase.toLong() ||
                corePayloadBase > corePayloadLimit ||
                corePayloadLimit > buf.limit()
            ) {
                return false
            }

            return try {
                val targetBytes = word.toByteArray(StandardCharsets.UTF_8)
                var low = 0
                var high = coreWordCount - 1
                var matchedEntryPos = -1

                while (low <= high) {
                    val mid = (low + high) ushr 1
                    val offPosLong = coreOffsetsBase.toLong() + mid.toLong() * 4L
                    if (offPosLong + 4L > corePayloadBase.toLong()) return false
                    val entryPos = buf.getInt(offPosLong.toInt())
                    if (entryPos < corePayloadBase || entryPos >= corePayloadLimit) return false
                    var pos = entryPos
                    val wordLen = readVarIntBounded(buf, pos, corePayloadLimit) { pos = it }
                    if (wordLen <= 0 || pos.toLong() + wordLen.toLong() > corePayloadLimit.toLong()) return false
                    val cmp = compareUtf8Bytes(buf, pos, wordLen, targetBytes)
                    when {
                        cmp < 0 -> low = mid + 1
                        cmp > 0 -> high = mid - 1
                        else -> {
                            matchedEntryPos = pos + wordLen
                            break
                        }
                    }
                }

                if (matchedEntryPos < corePayloadBase || matchedEntryPos >= corePayloadLimit) return false
                var pos = matchedEntryPos
                val readingCount = readVarIntBounded(buf, pos, corePayloadLimit) { pos = it }
                if (readingCount <= 0) return false
                var sylIdsScratch = IntArray(8)
                for (r in 0 until readingCount) {
                    val sylCount = readVarIntBounded(buf, pos, corePayloadLimit) { pos = it }
                    if (sylCount <= 0 || sylCount > MAX_INDEXED_DIGITS) return false
                    if (sylCount > sylIdsScratch.size) {
                        sylIdsScratch = IntArray(maxOf(sylCount, sylIdsScratch.size * 2))
                    }
                    for (s in 0 until sylCount) {
                        val sid = readVarIntBounded(buf, pos, corePayloadLimit) { pos = it }
                        if (sid < 0 || sid >= syllableDigitsPool.size) return false
                        sylIdsScratch[s] = sid
                    }
                    if (matchesPoolSyllableIdsToT9Digits(
                            sylIds = sylIdsScratch,
                            sylCount = sylCount,
                            syllableDigitsPool = syllableDigitsPool,
                            syllableIsZhChShPool = syllableIsZhChShPool,
                            targetDigits = activeDigits
                        )
                    ) {
                        return true
                    }
                }
                false
            } catch (_: IOException) {
                false
            } catch (_: IndexOutOfBoundsException) {
                false
            }
        }

        companion object {
            fun empty(): T9CoreCodeGuard = T9CoreCodeGuard(
                mmappedBuffer = null,
                coreWordCount = 0,
                coreOffsetsBase = 0,
                corePayloadBase = 0,
                corePayloadLimit = 0,
                syllableDigitsPool = emptyArray(),
                syllableIsZhChShPool = BooleanArray(0),
                directExactCodePairs = emptySet(),
                inMemoryReadingsByWord = emptyMap()
            )

            /**
             * Builds an in-memory [T9CoreCodeGuard] from `(word, pinyinOrDigits)` pairs.
             * Entries whose second element is pure `2..9` digits (e.g. `WiFi -> 9434`) are stored
             * as direct exact T9 codes; Pinyin entries support full-code, all-initial-abbrev, and
             * last-syllable-abbrev protection.
             */
            fun fromEntries(entries: Iterable<Pair<String, String>>): T9CoreCodeGuard {
                val readingsMap = HashMap<String, MutableList<Array<String>>>()
                val directSet = HashSet<String>()
                for ((rawWord, rawCode) in entries) {
                    val word = rawWord.trim()
                    val code = rawCode.trim()
                    if (word.isEmpty() || code.isEmpty()) continue
                    if (code.length >= MIN_INDEXED_DIGITS && code.all { it in '2'..'9' }) {
                        directSet.add("$word\t$code")
                        continue
                    }
                    val syls = normalizePinyinPhrase(code) ?: continue
                    if (syls.isEmpty()) continue
                    val arr = syls.toTypedArray()
                    val list = readingsMap.getOrPut(word) { ArrayList(2) }
                    if (list.none { it.contentEquals(arr) }) {
                        list.add(arr)
                    }
                }
                return T9CoreCodeGuard(
                    mmappedBuffer = null,
                    coreWordCount = 0,
                    coreOffsetsBase = 0,
                    corePayloadBase = 0,
                    corePayloadLimit = 0,
                    syllableDigitsPool = emptyArray(),
                    syllableIsZhChShPool = BooleanArray(0),
                    directExactCodePairs = directSet,
                    inMemoryReadingsByWord = readingsMap
                )
            }

            fun fromDictFiles(
                pinyinDictFiles: List<File>,
                directCodeFiles: List<File> = emptyList()
            ): T9CoreCodeGuard {
                val readingsMap = HashMap<String, MutableList<Array<String>>>()
                val directSet = HashSet<String>()
                for (file in pinyinDictFiles) {
                    if (!file.isFile || file.length() == 0L) continue
                    streamRimeDictLines(file) { word, code, _ ->
                        if (word.codePointCount(0, word.length) < MIN_INDEXED_CHARS) return@streamRimeDictLines
                        val syls = normalizePinyinPhrase(code) ?: return@streamRimeDictLines
                        val arr = syls.toTypedArray()
                        val list = readingsMap.getOrPut(word) { ArrayList(2) }
                        if (list.none { it.contentEquals(arr) }) {
                            list.add(arr)
                        }
                    }
                }
                for (file in directCodeFiles) {
                    if (!file.isFile || file.length() == 0L) continue
                    streamDirectT9TableLines(file) { word, digits ->
                        if (digits.length >= MIN_INDEXED_DIGITS) {
                            directSet.add("$word\t$digits")
                        }
                    }
                }
                return T9CoreCodeGuard(
                    mmappedBuffer = null,
                    coreWordCount = 0,
                    coreOffsetsBase = 0,
                    corePayloadBase = 0,
                    corePayloadLimit = 0,
                    syllableDigitsPool = emptyArray(),
                    syllableIsZhChShPool = BooleanArray(0),
                    directExactCodePairs = directSet,
                    inMemoryReadingsByWord = readingsMap
                )
            }
        }
    }

    companion object {
        const val DEFAULT_INDEX_FILENAME = "t9_ext_supplement.t9idx"
        const val FORMAT_VERSION = 2
        const val MIN_INDEXED_CHARS = 2
        const val MIN_INDEXED_DIGITS = 4
        const val MAX_INDEXED_DIGITS = 512
        const val DEFAULT_LOOKUP_LIMIT = 8
        const val DEFAULT_MAX_INJECTED = 2
        const val DEFAULT_MAX_ENTRIES_PER_DIGIT_KEY = 32
        const val DEFAULT_CORE_HIGH_RANK_BUCKET_CUTOFF = 4
        const val DEFAULT_CORE_HIGH_RANK_READING_CUTOFF = 2

        private const val TRAILER_BYTES = 8 // [crc32 (4 bytes big-endian)][TRAILER_MAGIC (4 bytes)]
        private const val MIN_VALID_INDEX_BYTES = 50
        private const val INVALID_BCD_COMPARE_SENTINEL = Int.MIN_VALUE

        private val HEADER_MAGIC = byteArrayOf(
            0x54, 0x46, 0x53, 0x55, 0x50, 0x54, 0x39, 0x01 // "TFSUPT9\x01"
        )
        const val TRAILER_MAGIC: Int = 0x45543932 // "ET92"

        private val VALID_CONSONANT_INITIALS: Set<String> = setOf(
            "b", "p", "m", "f",
            "d", "t", "n", "l",
            "g", "k", "h",
            "j", "q", "x",
            "r", "z", "c", "s",
            "y", "w",
            "zh", "ch", "sh"
        )

        /**
         * Complete canonical Mandarin Pinyin syllable inventory (normalized so `ü -> v`,
         * `([jqxy])v -> $1u`, and `([nl])ue -> $1ve`, plus dialectal/interjection syllables
         * `biang`, `cei`, `hm`, `hng`, `m`, `n`, `ng` appearing in `rime-ice`).
         */
        val VALID_PINYIN_SYLLABLES: Set<String> = setOf(
            "a", "ai", "an", "ang", "ao",
            "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biang", "biao", "bie", "bin", "bing", "bo", "bu",
            "ca", "cai", "can", "cang", "cao", "ce", "cei", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou", "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo",
            "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo",
            "e", "ei", "en", "eng", "er",
            "fa", "fan", "fang", "fei", "fen", "feng", "fiao", "fo", "fou", "fu",
            "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
            "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng", "hm", "hng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
            "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong", "jiu", "ju", "juan", "jue", "jun",
            "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
            "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long", "lou", "lu", "luan", "lun", "luo", "lv", "lve",
            "m", "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
            "n", "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ng", "ni", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nun", "nuo", "nv", "nve",
            "o", "ou",
            "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
            "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong", "qiu", "qu", "quan", "que", "qun",
            "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "rua", "ruan", "rui", "run", "ruo",
            "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou", "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo",
            "ta", "tai", "tan", "tang", "tao", "te", "tei", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
            "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
            "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun",
            "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun",
            "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhei", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo"
        )

        fun charToT9Digit(ch: Char): Char = when (ch.lowercaseChar()) {
            'a', 'b', 'c' -> '2'
            'd', 'e', 'f' -> '3'
            'g', 'h', 'i' -> '4'
            'j', 'k', 'l' -> '5'
            'm', 'n', 'o' -> '6'
            'p', 'q', 'r', 's' -> '7'
            't', 'u', 'v', 'ü' -> '8'
            'w', 'x', 'y', 'z' -> '9'
            else -> '\u0000'
        }

        fun pinyinToT9Digits(pinyin: String): String? {
            val syls = normalizePinyinPhrase(pinyin) ?: return null
            val sb = StringBuilder(pinyin.length)
            for (syl in syls) {
                for (i in syl.indices) {
                    val d = charToT9Digit(syl[i])
                    if (d == '\u0000') return null
                    sb.append(d)
                }
            }
            return sb.toString().takeIf { it.isNotEmpty() }
        }

        /**
         * Normalizes a single Mandarin Pinyin syllable to canonical lowercase ASCII form
         * (`ü -> v`, `([jqxy])v -> $1u`, `([nl])ue -> $1ve`) and verifies membership in
         * [VALID_PINYIN_SYLLABLES]. Notice `lu` vs `lv` and `nu` vs `nv` remain strictly distinct.
         */
        fun normalizePinyinSyllable(raw: String): String? {
            val trimmed = raw.trim().trim('\'')
            if (trimmed.isEmpty() || trimmed.length > 8) return null
            val sb = StringBuilder(trimmed.length)
            for (i in trimmed.indices) {
                val c = trimmed[i]
                when {
                    c in 'a'..'z' -> sb.append(c)
                    c in 'A'..'Z' -> sb.append(c.lowercaseChar())
                    c == 'ü' || c == 'Ü' -> sb.append('v')
                    else -> return null
                }
            }
            if (sb.length >= 2 && sb[1] == 'v') {
                val c0 = sb[0]
                if (c0 == 'j' || c0 == 'q' || c0 == 'x' || c0 == 'y') {
                    sb.setCharAt(1, 'u')
                }
            } else if (sb.length == 3 && (sb[0] == 'n' || sb[0] == 'l') && sb[1] == 'u' && sb[2] == 'e') {
                sb.setCharAt(1, 'v')
            }
            val candidate = sb.toString()
            return if (candidate in VALID_PINYIN_SYLLABLES) candidate else null
        }

        fun normalizePinyinPhrase(rawPinyin: String): List<String>? {
            if (rawPinyin.isEmpty()) return null
            val out = ArrayList<String>(6)
            var i = 0
            val n = rawPinyin.length
            while (i < n) {
                val ch = rawPinyin[i]
                if (ch == ' ' || ch == '\'' || ch == '\t') {
                    i++
                    continue
                }
                val start = i
                while (i < n) {
                    val c = rawPinyin[i]
                    if (c == ' ' || c == '\'' || c == '\t') break
                    i++
                }
                val norm = normalizePinyinSyllable(rawPinyin.substring(start, i)) ?: return null
                out.add(norm)
            }
            return if (out.isEmpty()) null else out
        }

        fun computeSourceSignature(
            extendedDictFiles: List<File>,
            coreBaseDictFiles: List<File> = emptyList(),
            userCoreDictFiles: List<File> = emptyList(),
            directCodeFiles: List<File> = emptyList()
        ): String {
            val crcScratch = ByteArray(64 * 1024)
            return buildString(256) {
                append("v=").append(FORMAT_VERSION)
                append("|ext=")
                appendFileStampList(this, extendedDictFiles, crcScratch)
                append("|core=")
                appendFileStampList(this, coreBaseDictFiles, crcScratch)
                append("|user=")
                appendFileStampList(this, userCoreDictFiles, crcScratch)
                append("|direct=")
                appendFileStampList(this, directCodeFiles, crcScratch)
            }
        }

        private fun appendFileStampList(sb: StringBuilder, files: List<File>, crcScratch: ByteArray) {
            for (i in files.indices) {
                if (i > 0) sb.append(',')
                val f = files[i]
                sb.append(f.name).append(':')
                if (f.isFile) {
                    val len = f.length()
                    val mtime = f.lastModified()
                    val crcHex = streamFileCrc32Hex(f, crcScratch)
                    sb.append(len).append('@').append(mtime).append('#').append(crcHex)
                } else {
                    sb.append('-')
                }
            }
        }

        private fun streamFileCrc32Hex(file: File, scratch: ByteArray): String {
            return try {
                val crc = CRC32()
                FileInputStream(file).use { fis ->
                    while (true) {
                        val n = fis.read(scratch)
                        if (n < 0) break
                        if (n > 0) crc.update(scratch, 0, n)
                    }
                }
                crc.value.toString(16).padStart(8, '0')
            } catch (_: IOException) {
                "ioerr"
            }
        }

        /**
         * Reads only the binary header of [file] to extract its embedded `sourceSignature`
         * without mapping or reading the body. Returns `null` if missing or malformed.
         */
        fun peekSourceSignature(file: File): String? {
            if (!file.isFile || file.length() < MIN_VALID_INDEX_BYTES.toLong()) return null
            return runCatching {
                DataInputStream(BufferedInputStream(FileInputStream(file), 512)).use { input ->
                    val magic = ByteArray(HEADER_MAGIC.size)
                    input.readFully(magic)
                    if (!magic.contentEquals(HEADER_MAGIC)) return@use null
                    val version = input.readInt()
                    if (version != FORMAT_VERSION) return@use null
                    // Skip totalEntries(4), uniqueDigitKeys(4), maxDigitLen(uint16=2), coreWordCount(4), directCodeCount(4) = 18 bytes
                    var skipped = 0
                    while (skipped < 18) {
                        val n = input.skipBytes(18 - skipped)
                        if (n <= 0) return@use null
                        skipped += n
                    }
                    val sigLen = input.readUnsignedShort()
                    if (sigLen > 16_384) return@use null
                    val sigBytes = ByteArray(sigLen)
                    input.readFully(sigBytes)
                    String(sigBytes, StandardCharsets.UTF_8)
                }
            }.getOrNull()
        }

        private fun isWindowsHost(): Boolean {
            return System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)
        }

        fun open(
            file: File,
            preferMmap: Boolean = !isWindowsHost()
        ): T9SupplementalDigitIndex {
            return if (preferMmap) openMmap(file) else openBytes(file)
        }

        fun openOrNull(
            file: File,
            preferMmap: Boolean = !isWindowsHost()
        ): T9SupplementalDigitIndex? {
            if (!file.isFile || file.length() < MIN_VALID_INDEX_BYTES.toLong()) return null
            return runCatching { open(file, preferMmap = preferMmap) }.getOrNull()
        }

        fun openIfSignatureMatches(
            file: File,
            expectedSignature: String,
            preferMmap: Boolean = !isWindowsHost()
        ): T9SupplementalDigitIndex? {
            val actualSig = peekSourceSignature(file) ?: return null
            if (actualSig != expectedSignature) return null
            return openOrNull(file, preferMmap = preferMmap)?.takeIf { it.sourceSignature == expectedSignature }
        }

        fun openMmap(file: File): T9SupplementalDigitIndex {
            if (!file.isFile) {
                throw IOException("T9 supplemental index file does not exist: ${file.path}")
            }
            val mapped = FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                val size = channel.size()
                if (size < MIN_VALID_INDEX_BYTES.toLong() || size > Int.MAX_VALUE.toLong()) {
                    throw IOException("Invalid T9 supplemental index file size: $size")
                }
                channel.map(FileChannel.MapMode.READ_ONLY, 0L, size)
            }
            return fromByteBuffer(mapped)
        }

        fun openBytes(file: File): T9SupplementalDigitIndex {
            if (!file.isFile) {
                throw IOException("T9 supplemental index file does not exist: ${file.path}")
            }
            return fromByteArray(Files.readAllBytes(file.toPath()))
        }

        fun fromByteArray(bytes: ByteArray): T9SupplementalDigitIndex {
            return fromByteBuffer(ByteBuffer.wrap(bytes))
        }

        private fun computePayloadCrc32(buf: ByteBuffer, payloadLimit: Int): Int {
            val crc = CRC32()
            val view = buf.duplicate()
            view.position(0)
            view.limit(payloadLimit)
            val scratch = ByteArray(minOf(64 * 1024, payloadLimit.coerceAtLeast(1)))
            while (view.hasRemaining()) {
                val chunk = minOf(view.remaining(), scratch.size)
                view.get(scratch, 0, chunk)
                crc.update(scratch, 0, chunk)
            }
            return crc.value.toInt()
        }

        private fun validatePackedBcdRecordOrThrow(
            buf: ByteBuffer,
            recPos: Int,
            digitLen: Int,
            packedKeyBytes: Int
        ) {
            var j = 0
            for (bIdx in 0 until packedKeyBytes) {
                val v = buf.get(recPos + bIdx).toInt() and 0xFF
                val hi = v ushr 4
                val lo = v and 0x0F
                if (hi !in 2..9) {
                    throw IOException("Corrupt BCD high nibble ($hi) in T9 supplemental index")
                }
                if (j + 1 < digitLen) {
                    if (lo !in 2..9) {
                        throw IOException("Corrupt BCD low nibble ($lo) in T9 supplemental index")
                    }
                } else if (lo != 0) {
                    throw IOException("Non-zero trailing BCD pad nibble ($lo) on odd digit length $digitLen")
                }
                j += 2
            }
        }

        private fun comparePackedRecordsInBuffer(
            buf: ByteBuffer,
            recPosA: Int,
            recPosB: Int,
            packedKeyBytes: Int
        ): Int {
            for (i in 0 until packedKeyBytes) {
                val a = buf.get(recPosA + i).toInt() and 0xFF
                val b = buf.get(recPosB + i).toInt() and 0xFF
                if (a != b) return a - b
            }
            return 0
        }

        fun fromByteBuffer(rawBuffer: ByteBuffer): T9SupplementalDigitIndex {
            val buf = rawBuffer.asReadOnlyBuffer().order(ByteOrder.BIG_ENDIAN)
            val limit = buf.limit()
            if (limit < MIN_VALID_INDEX_BYTES) {
                throw IOException("T9 supplemental index buffer truncated ($limit bytes)")
            }

            for (i in HEADER_MAGIC.indices) {
                if (buf.get(i) != HEADER_MAGIC[i]) {
                    throw IOException("Invalid T9 supplemental index magic header")
                }
            }

            var pos = HEADER_MAGIC.size
            val version = buf.getInt(pos); pos += 4
            if (version != FORMAT_VERSION) {
                throw IOException("Unsupported T9 supplemental index version: $version")
            }

            val payloadLimit = limit - TRAILER_BYTES
            val trailerMagic = buf.getInt(payloadLimit + 4)
            if (trailerMagic != TRAILER_MAGIC) {
                throw IOException("Invalid T9 supplemental index trailer magic")
            }
            val expectedCrc32 = buf.getInt(payloadLimit)
            val actualCrc32 = computePayloadCrc32(buf, payloadLimit)
            if (actualCrc32 != expectedCrc32) {
                throw IOException("Corrupt T9 supplemental index payload CRC32 mismatch")
            }

            val totalEntries = buf.getInt(pos); pos += 4
            val uniqueDigitKeys = buf.getInt(pos); pos += 4
            val maxDigitLen = buf.getShort(pos).toInt() and 0xFFFF; pos += 2
            val coreWordCount = buf.getInt(pos); pos += 4
            val directCodeCount = buf.getInt(pos); pos += 4
            if (totalEntries < 0 ||
                uniqueDigitKeys < 0 ||
                uniqueDigitKeys > totalEntries ||
                (uniqueDigitKeys == 0 && totalEntries != 0) ||
                maxDigitLen !in 0..MAX_INDEXED_DIGITS ||
                (maxDigitLen in 1 until MIN_INDEXED_DIGITS) ||
                coreWordCount < 0 ||
                directCodeCount < 0
            ) {
                throw IOException("Corrupt T9 supplemental index header counts")
            }

            val sigLen = buf.getShort(pos).toInt() and 0xFFFF; pos += 2
            if (sigLen > 16_384 || pos.toLong() + sigLen.toLong() + 4L > payloadLimit.toLong()) {
                throw IOException("Corrupt T9 supplemental index signature bounds")
            }
            val sourceSignature = decodeUtf8Bounded(buf, pos, sigLen, payloadLimit)
            pos += sigLen

            val syllableCount = buf.getInt(pos); pos += 4
            if (syllableCount !in 0..4096) {
                throw IOException("Invalid T9 supplemental index syllable pool size: $syllableCount")
            }
            val syllablePool = Array(syllableCount) { "" }
            val syllableDigitsPool = Array(syllableCount) { "" }
            val syllableIsZhChSh = BooleanArray(syllableCount)
            val syllableIdByText = HashMap<String, Int>(syllableCount * 2)
            for (i in 0 until syllableCount) {
                if (pos >= payloadLimit) {
                    throw IOException("Truncated syllable pool in T9 supplemental index")
                }
                val sLen = buf.get(pos).toInt() and 0xFF; pos += 1
                if (sLen !in 1..16 || pos.toLong() + sLen.toLong() > payloadLimit.toLong()) {
                    throw IOException("Corrupt syllable pool entry in T9 supplemental index")
                }
                val syl = decodeUtf8Bounded(buf, pos, sLen, payloadLimit)
                pos += sLen
                val sylDigits = syllableToDigitsFast(syl)
                if (sylDigits.isEmpty() || sylDigits.length != syl.length) {
                    throw IOException("Invalid syllable '$syl' in T9 supplemental index pool")
                }
                syllablePool[i] = syl
                syllableDigitsPool[i] = sylDigits
                syllableIsZhChSh[i] = syl.length >= 2 && syl[1] == 'h' &&
                    (syl[0] == 'z' || syl[0] == 'c' || syl[0] == 's')
                if (syllableIdByText.put(syl, i) != null) {
                    throw IOException("Duplicate syllable '$syl' in T9 supplemental index pool")
                }
            }

            if (pos.toLong() + 2L > payloadLimit.toLong()) {
                throw IOException("Truncated bucket directory count in T9 supplemental index")
            }
            val activeBucketCount = buf.getShort(pos).toInt() and 0xFFFF; pos += 2
            val bucketCapacity = maxDigitLen + 1
            if (activeBucketCount > bucketCapacity ||
                pos.toLong() + activeBucketCount.toLong() * 10L + 4L > payloadLimit.toLong()
            ) {
                throw IOException("Corrupt length-bucket directory in T9 supplemental index")
            }

            val bucketKeyCounts = IntArray(bucketCapacity)
            val bucketKeysOffsets = IntArray(bucketCapacity)
            val activeBucketLens = IntArray(activeBucketCount)
            var prevDigitLen = MIN_INDEXED_DIGITS - 1
            var sumKeyCounts = 0L
            for (b in 0 until activeBucketCount) {
                val digitLen = buf.getShort(pos).toInt() and 0xFFFF; pos += 2
                val keyCount = buf.getInt(pos); pos += 4
                val keysOffset = buf.getInt(pos); pos += 4
                if (digitLen <= prevDigitLen || digitLen > maxDigitLen || keyCount <= 0 || keysOffset < 0) {
                    throw IOException("Non-monotonic or invalid bucket directory entry (len=$digitLen, count=$keyCount)")
                }
                prevDigitLen = digitLen
                activeBucketLens[b] = digitLen
                bucketKeyCounts[digitLen] = keyCount
                bucketKeysOffsets[digitLen] = keysOffset
                sumKeyCounts += keyCount.toLong()
            }
            if (sumKeyCounts != uniqueDigitKeys.toLong()) {
                throw IOException("Bucket directory key count sum ($sumKeyCounts) != uniqueDigitKeys ($uniqueDigitKeys)")
            }
            if (activeBucketCount > 0 && activeBucketLens[activeBucketCount - 1] != maxDigitLen) {
                throw IOException("Max active bucket length (${activeBucketLens[activeBucketCount - 1]}) != maxDigitLen ($maxDigitLen)")
            }
            if (activeBucketCount == 0 && maxDigitLen != 0) {
                throw IOException("Empty bucket directory must have maxDigitLen == 0 (got $maxDigitLen)")
            }

            val coreSectionPos = buf.getInt(pos); pos += 4
            val keysSectionStart = pos
            if (coreSectionPos < keysSectionStart || coreSectionPos > payloadLimit) {
                throw IOException("Corrupt core guard section offset in T9 supplemental index")
            }

            // Validate monotonic non-overlapping bucket key ranges with Long math.
            var runningKeysPos = keysSectionStart.toLong()
            for (b in 0 until activeBucketCount) {
                val len = activeBucketLens[b]
                val count = bucketKeyCounts[len]
                val offset = bucketKeysOffsets[len]
                if (offset.toLong() != runningKeysPos) {
                    throw IOException("Corrupt bucket keys offset for len=$len (expected $runningKeysPos, got $offset)")
                }
                val packedKeyBytes = (len + 1) ushr 1
                val stride = packedKeyBytes.toLong() + 4L
                val nextKeysPos = runningKeysPos + count.toLong() * stride
                if (nextKeysPos > coreSectionPos.toLong()) {
                    throw IOException("Bucket keys range overflows core section for len=$len")
                }
                runningKeysPos = nextKeysPos
            }
            val postingsSectionStart = runningKeysPos.toInt()
            val postingsSectionEnd = coreSectionPos

            // Validate every BCD key record, strict sort order, and monotonic contiguous posting lists.
            var expectedPostingPos = postingsSectionStart
            var verifiedEntries = 0L
            for (b in 0 until activeBucketCount) {
                val len = activeBucketLens[b]
                val count = bucketKeyCounts[len]
                val keysBase = bucketKeysOffsets[len]
                val packedKeyBytes = (len + 1) ushr 1
                val stride = packedKeyBytes + 4
                for (k in 0 until count) {
                    val recPos = (keysBase.toLong() + k.toLong() * stride.toLong()).toInt()
                    validatePackedBcdRecordOrThrow(buf, recPos, len, packedKeyBytes)
                    if (k > 0) {
                        val prevRecPos = recPos - stride
                        if (comparePackedRecordsInBuffer(buf, prevRecPos, recPos, packedKeyBytes) >= 0) {
                            throw IOException("Unsorted or duplicate BCD key in bucket len=$len")
                        }
                    }
                    val postingOffset = buf.getInt(recPos + packedKeyBytes)
                    if (postingOffset != expectedPostingPos ||
                        postingOffset < postingsSectionStart ||
                        postingOffset >= postingsSectionEnd
                    ) {
                        throw IOException("Corrupt posting offset $postingOffset (expected $expectedPostingPos)")
                    }
                    var pPos = postingOffset
                    val entryCount = readVarIntBounded(buf, pPos, postingsSectionEnd) { pPos = it }
                    if (entryCount <= 0) {
                        throw IOException("Invalid posting entryCount=$entryCount at offset $postingOffset")
                    }
                    verifiedEntries += entryCount.toLong()
                    for (e in 0 until entryCount) {
                        val weight = readVarIntBounded(buf, pPos, postingsSectionEnd) { pPos = it }
                        val wordByteLen = readVarIntBounded(buf, pPos, postingsSectionEnd) { pPos = it }
                        if (weight < 0 || wordByteLen <= 0 || pPos.toLong() + wordByteLen.toLong() > postingsSectionEnd.toLong()) {
                            throw IOException("Corrupt posting word record in T9 supplemental index")
                        }
                        pPos += wordByteLen
                        val sylCount = readVarIntBounded(buf, pPos, postingsSectionEnd) { pPos = it }
                        if (sylCount !in 1..MAX_INDEXED_DIGITS) {
                            throw IOException("Corrupt posting syllable count ($sylCount) in T9 supplemental index")
                        }
                        for (s in 0 until sylCount) {
                            val sid = readVarIntBounded(buf, pPos, postingsSectionEnd) { pPos = it }
                            if (sid < 0 || sid >= syllableCount) {
                                throw IOException("Out-of-range syllable ID ($sid) in T9 supplemental index posting")
                            }
                        }
                    }
                    expectedPostingPos = pPos
                }
            }
            if (expectedPostingPos != postingsSectionEnd || verifiedEntries != totalEntries.toLong()) {
                throw IOException("Postings section boundary/count mismatch in T9 supplemental index")
            }

            // Validate Section 3: direct codes + monotonic core word offsets & payload bounds.
            var cPos = coreSectionPos
            val directPairs = if (directCodeCount > 0) {
                val set = HashSet<String>(minOf(directCodeCount * 2, 1 shl 20))
                for (i in 0 until directCodeCount) {
                    val pairLen = readVarIntBounded(buf, cPos, payloadLimit) { cPos = it }
                    if (pairLen <= 0 || cPos.toLong() + pairLen.toLong() > payloadLimit.toLong()) {
                        throw IOException("Corrupt direct T9 code table in T9 supplemental index")
                    }
                    set.add(decodeUtf8Bounded(buf, cPos, pairLen, payloadLimit))
                    cPos += pairLen
                }
                set
            } else {
                emptySet()
            }

            val coreOffsetsBase = cPos
            val corePayloadBaseLong = coreOffsetsBase.toLong() + coreWordCount.toLong() * 4L
            if (corePayloadBaseLong > payloadLimit.toLong()) {
                throw IOException("Corrupt core word offset table in T9 supplemental index")
            }
            val corePayloadBase = corePayloadBaseLong.toInt()
            var expectedCorePos = corePayloadBase
            for (i in 0 until coreWordCount) {
                val entryOffset = buf.getInt(coreOffsetsBase + i * 4)
                if (entryOffset != expectedCorePos || entryOffset < corePayloadBase || entryOffset >= payloadLimit) {
                    throw IOException("Corrupt core word entry offset $entryOffset (expected $expectedCorePos)")
                }
                var wPos = entryOffset
                val wLen = readVarIntBounded(buf, wPos, payloadLimit) { wPos = it }
                if (wLen <= 0 || wPos.toLong() + wLen.toLong() > payloadLimit.toLong()) {
                    throw IOException("Corrupt core word UTF-8 length in T9 supplemental index")
                }
                wPos += wLen
                val readingCount = readVarIntBounded(buf, wPos, payloadLimit) { wPos = it }
                if (readingCount <= 0) {
                    throw IOException("Corrupt core word reading count in T9 supplemental index")
                }
                for (r in 0 until readingCount) {
                    val sylCount = readVarIntBounded(buf, wPos, payloadLimit) { wPos = it }
                    if (sylCount !in 1..MAX_INDEXED_DIGITS) {
                        throw IOException("Corrupt core word syllable count in T9 supplemental index")
                    }
                    for (s in 0 until sylCount) {
                        val sid = readVarIntBounded(buf, wPos, payloadLimit) { wPos = it }
                        if (sid < 0 || sid >= syllableCount) {
                            throw IOException("Out-of-range core word syllable ID ($sid) in T9 supplemental index")
                        }
                    }
                }
                expectedCorePos = wPos
            }
            if (expectedCorePos != payloadLimit) {
                throw IOException("Core payload trailing bytes mismatch in T9 supplemental index")
            }

            val coreGuard = T9CoreCodeGuard(
                mmappedBuffer = buf,
                coreWordCount = coreWordCount,
                coreOffsetsBase = coreOffsetsBase,
                corePayloadBase = corePayloadBase,
                corePayloadLimit = payloadLimit,
                syllableDigitsPool = syllableDigitsPool,
                syllableIsZhChShPool = syllableIsZhChSh,
                directExactCodePairs = directPairs,
                inMemoryReadingsByWord = null
            )

            return T9SupplementalDigitIndex(
                buffer = buf,
                sourceSignature = sourceSignature,
                totalEntries = totalEntries,
                uniqueDigitKeys = uniqueDigitKeys,
                maxDigitLength = maxDigitLen,
                syllablePool = syllablePool,
                syllableDigitsPool = syllableDigitsPool,
                syllableIsZhChShPool = syllableIsZhChSh,
                syllableIdByText = syllableIdByText,
                bucketKeyCounts = bucketKeyCounts,
                bucketKeysOffsets = bucketKeysOffsets,
                keysSectionStart = keysSectionStart,
                postingsSectionStart = postingsSectionStart,
                postingsSectionEnd = postingsSectionEnd,
                coreCodeGuard = coreGuard
            )
        }

        /**
         * Atomically compiles [extendedDictFiles] (excluding high-ranked entries from
         * [coreBaseDictFiles] and user custom phrases in [userCoreDictFiles], while embedding
         * the full core + user + direct `cn_en_t9` protection table) into [targetFile] via a
         * temporary sibling file rename.
         */
        fun buildToFile(
            targetFile: File,
            extendedDictFiles: List<File>,
            coreBaseDictFiles: List<File> = emptyList(),
            userCoreDictFiles: List<File> = emptyList(),
            directCodeFiles: List<File> = emptyList(),
            sourceSignature: String = computeSourceSignature(
                extendedDictFiles = extendedDictFiles,
                coreBaseDictFiles = coreBaseDictFiles,
                userCoreDictFiles = userCoreDictFiles,
                directCodeFiles = directCodeFiles
            ),
            maxEntriesPerDigitKey: Int = DEFAULT_MAX_ENTRIES_PER_DIGIT_KEY,
            coreHighRankBucketCutoff: Int = DEFAULT_CORE_HIGH_RANK_BUCKET_CUTOFF,
            coreHighRankReadingCutoff: Int = DEFAULT_CORE_HIGH_RANK_READING_CUTOFF
        ): File {
            val parent = targetFile.parentFile
            parent?.mkdirs()
            val tmpFile = File(parent, "${targetFile.name}.${System.nanoTime()}.tmp")
            try {
                val bytes = buildToBytes(
                    extendedDictFiles = extendedDictFiles,
                    coreBaseDictFiles = coreBaseDictFiles,
                    userCoreDictFiles = userCoreDictFiles,
                    directCodeFiles = directCodeFiles,
                    sourceSignature = sourceSignature,
                    maxEntriesPerDigitKey = maxEntriesPerDigitKey,
                    coreHighRankBucketCutoff = coreHighRankBucketCutoff,
                    coreHighRankReadingCutoff = coreHighRankReadingCutoff
                )
                BufferedOutputStream(FileOutputStream(tmpFile), 64 * 1024).use { out ->
                    out.write(bytes)
                    out.flush()
                }
                replaceFileAtomically(tmpFile, targetFile)
                return targetFile
            } catch (t: Throwable) {
                runCatching { tmpFile.delete() }
                throw t
            }
        }

        fun buildToBytes(
            extendedDictFiles: List<File>,
            coreBaseDictFiles: List<File> = emptyList(),
            userCoreDictFiles: List<File> = emptyList(),
            directCodeFiles: List<File> = emptyList(),
            sourceSignature: String = computeSourceSignature(
                extendedDictFiles = extendedDictFiles,
                coreBaseDictFiles = coreBaseDictFiles,
                userCoreDictFiles = userCoreDictFiles,
                directCodeFiles = directCodeFiles
            ),
            maxEntriesPerDigitKey: Int = DEFAULT_MAX_ENTRIES_PER_DIGIT_KEY,
            coreHighRankBucketCutoff: Int = DEFAULT_CORE_HIGH_RANK_BUCKET_CUTOFF,
            coreHighRankReadingCutoff: Int = DEFAULT_CORE_HIGH_RANK_READING_CUTOFF
        ): ByteArray {
            val collector = IndexBuildCollector(
                maxEntriesPerDigitKey = maxEntriesPerDigitKey,
                coreHighRankBucketCutoff = coreHighRankBucketCutoff,
                coreHighRankReadingCutoff = coreHighRankReadingCutoff
            )
            for (file in coreBaseDictFiles) {
                if (file.isFile && file.length() > 0L) {
                    streamRimeDictLines(file) { word, code, weight ->
                        collector.addCoreEntry(word, code, weight, alwaysExcludeFromSupplement = false)
                    }
                }
            }
            for (file in userCoreDictFiles) {
                if (file.isFile && file.length() > 0L) {
                    streamRimeDictLines(file) { word, code, weight ->
                        collector.addCoreEntry(word, code, weight, alwaysExcludeFromSupplement = true)
                    }
                }
            }
            for (file in directCodeFiles) {
                if (file.isFile && file.length() > 0L) {
                    streamDirectT9TableLines(file) { word, digits ->
                        collector.addDirectCoreCode(word, digits)
                    }
                }
            }
            collector.finalizeCoreHighRankSet()
            for (file in extendedDictFiles) {
                if (file.isFile && file.length() > 0L) {
                    streamRimeDictLines(file) { word, code, weight ->
                        collector.addExtendedEntry(word, code, weight)
                    }
                }
            }
            return collector.serialize(sourceSignature)
        }

        /**
         * Builds an in-memory binary image directly from raw dictionary entry tuples
         * `(word, pinyin, weight)` for fast deterministic unit testing without temporary files.
         */
        fun buildFromEntriesToBytes(
            extendedEntries: Iterable<Triple<String, String, Int>>,
            coreBaseEntries: Iterable<Triple<String, String, Int>> = emptyList(),
            userCoreEntries: Iterable<Triple<String, String, Int>> = emptyList(),
            directCoreCodes: Iterable<Pair<String, String>> = emptyList(),
            sourceSignature: String = "in-memory",
            maxEntriesPerDigitKey: Int = DEFAULT_MAX_ENTRIES_PER_DIGIT_KEY,
            coreHighRankBucketCutoff: Int = DEFAULT_CORE_HIGH_RANK_BUCKET_CUTOFF,
            coreHighRankReadingCutoff: Int = DEFAULT_CORE_HIGH_RANK_READING_CUTOFF
        ): ByteArray {
            val collector = IndexBuildCollector(
                maxEntriesPerDigitKey = maxEntriesPerDigitKey,
                coreHighRankBucketCutoff = coreHighRankBucketCutoff,
                coreHighRankReadingCutoff = coreHighRankReadingCutoff
            )
            for ((w, c, wt) in coreBaseEntries) {
                collector.addCoreEntry(w, c, wt, alwaysExcludeFromSupplement = false)
            }
            for ((w, c, wt) in userCoreEntries) {
                collector.addCoreEntry(w, c, wt, alwaysExcludeFromSupplement = true)
            }
            for ((w, d) in directCoreCodes) {
                collector.addDirectCoreCode(w, d)
            }
            collector.finalizeCoreHighRankSet()
            for ((w, c, wt) in extendedEntries) {
                collector.addExtendedEntry(w, c, wt)
            }
            return collector.serialize(sourceSignature)
        }

        /**
         * Pure static guarded Rank 4/5 merger that operates on pre-fetched [supplementalHits],
         * usable both via [T9SupplementalDigitIndex.mergeSupplementalCandidates] and directly in tests.
         */
        fun <T> mergePrecomputedSupplementalCandidates(
            rimeCandidates: List<T>,
            fullDigits: String,
            supplementalHits: List<SupplementalEntry>,
            hasUnconsumedTrailingGarbage: Boolean = false,
            protectedCodeChecker: T9ProtectedCodeChecker? = null,
            maxInjected: Int = DEFAULT_MAX_INJECTED,
            textExtractor: (T) -> String,
            commentExtractor: (T) -> String = { "" },
            rimeCandidateFullSpanPredicate: ((T) -> Boolean)? = null,
            supplementalCandidateFactory: (word: String, tag: SupplementalCandidateTag) -> T
        ): T9MergeResult<T> {
            val normalizedDigits = normalizeRawCodeToPureT9Digits(fullDigits)
            if (hasUnconsumedTrailingGarbage ||
                maxInjected <= 0 ||
                normalizedDigits == null ||
                normalizedDigits.length !in MIN_INDEXED_DIGITS..MAX_INDEXED_DIGITS ||
                supplementalHits.isEmpty()
            ) {
                return unchangedMergeResult(rimeCandidates)
            }
            val cleanFullDigits = normalizedDigits

            // Collect surface words already in Top-5 (indices 0..4) so we never inject duplicates.
            val top5ExistingWords = HashSet<String>(8)
            val top5Bound = minOf(5, rimeCandidates.size)
            for (i in 0 until top5Bound) {
                top5ExistingWords.add(textExtractor(rimeCandidates[i]))
            }

            val dedupSupplemental = ArrayList<SupplementalEntry>(minOf(supplementalHits.size, maxInjected))
            val seenSuppWords = HashSet<String>(8)
            for (entry in supplementalHits) {
                if (entry.word.isEmpty() || entry.word in top5ExistingWords) continue
                if (seenSuppWords.add(entry.word)) {
                    dedupSupplemental.add(entry)
                }
            }
            if (dedupSupplemental.isEmpty()) {
                return unchangedMergeResult(rimeCandidates)
            }

            val hasAnyFullSpanRime = rimeCandidates.any { cand ->
                isFullSpanRimeCandidate(
                    cand = cand,
                    fullDigits = cleanFullDigits,
                    protectedCodeChecker = protectedCodeChecker,
                    textExtractor = textExtractor,
                    commentExtractor = commentExtractor,
                    explicitPredicate = rimeCandidateFullSpanPredicate
                )
            }

            val baseWrapped = rimeCandidates.map { MergedCandidateItem(it, isSupplementalExact = false) }
            val digitLen = cleanFullDigits.length

            // Exceptional rescue path: Rime returned 0 full-span candidates (empty or short partial
            // prefixes only) AND supplemental index has exact full-span multi-character matches.
            if (!hasAnyFullSpanRime) {
                val toInject = dedupSupplemental.take(maxInjected.coerceIn(1, 2))
                val injectedWords = HashSet<String>(toInject.size * 2)
                val outItems = ArrayList<MergedCandidateItem<T>>(baseWrapped.size + toInject.size)
                for (entry in toInject) {
                    injectedWords.add(entry.word)
                    val tag = SupplementalCandidateTag(
                        isSupplementalExact = true,
                        canonicalPinyin = entry.normalizedPinyin,
                        consumedDigitLen = digitLen,
                        weight = entry.weight
                    )
                    outItems.add(
                        MergedCandidateItem(
                            candidate = supplementalCandidateFactory(entry.word, tag),
                            isSupplementalExact = true,
                            canonicalPinyin = entry.normalizedPinyin,
                            consumedDigitLen = digitLen,
                            weight = entry.weight
                        )
                    )
                }
                for (orig in baseWrapped) {
                    if (textExtractor(orig.candidate) !in injectedWords) {
                        outItems.add(orig)
                    }
                }
                return T9MergeResult(
                    items = outItems,
                    candidates = outItems.map { it.candidate },
                    injectedCount = toInject.size
                )
            }

            // Normal guarded path: NEVER displace Top-3 (indices 0..2).
            // Only slots #4 and #5 (indices 3..4, or appending if rimeCandidates.size < 5) are eligible,
            // and ANY candidate at #4/#5 protected by protectedCodeChecker stays in Top-5 (0 loss).
            val cappedMax = maxInjected.coerceIn(1, 2)
            if (baseWrapped.size <= 3) {
                val openInTop5 = (5 - baseWrapped.size).coerceAtMost(cappedMax)
                val toInject = dedupSupplemental.take(openInTop5)
                if (toInject.isEmpty()) return unchangedMergeResult(rimeCandidates)
                val outItems = ArrayList<MergedCandidateItem<T>>(baseWrapped.size + toInject.size)
                outItems.addAll(baseWrapped)
                for (entry in toInject) {
                    outItems.add(createMergedSupplementalItem(entry, digitLen, supplementalCandidateFactory))
                }
                return T9MergeResult(
                    items = outItems,
                    candidates = outItems.map { it.candidate },
                    injectedCount = toInject.size
                )
            }

            if (baseWrapped.size == 4) {
                val cand3 = baseWrapped[3]
                val p3 = protectedCodeChecker?.isProtected(textExtractor(cand3.candidate), cleanFullDigits) == true
                return if (p3) {
                    // #4 is protected -> keep #4 at index 3, append at most 1 supplemental item into open #5 (index 4).
                    val entry = dedupSupplemental.first()
                    val outItems = ArrayList<MergedCandidateItem<T>>(5)
                    outItems.add(baseWrapped[0])
                    outItems.add(baseWrapped[1])
                    outItems.add(baseWrapped[2])
                    outItems.add(cand3)
                    outItems.add(createMergedSupplementalItem(entry, digitLen, supplementalCandidateFactory))
                    T9MergeResult(
                        items = outItems,
                        candidates = outItems.map { it.candidate },
                        injectedCount = 1
                    )
                } else {
                    // #4 is unprotected and #5 is open -> insert up to 2 supplemental items at #4..#5, push old #4 down.
                    val toInject = dedupSupplemental.take(cappedMax)
                    val outItems = ArrayList<MergedCandidateItem<T>>(4 + toInject.size)
                    outItems.add(baseWrapped[0])
                    outItems.add(baseWrapped[1])
                    outItems.add(baseWrapped[2])
                    for (entry in toInject) {
                        outItems.add(createMergedSupplementalItem(entry, digitLen, supplementalCandidateFactory))
                    }
                    outItems.add(cand3)
                    T9MergeResult(
                        items = outItems,
                        candidates = outItems.map { it.candidate },
                        injectedCount = toInject.size
                    )
                }
            }

            // baseWrapped.size >= 5
            val cand3 = baseWrapped[3]
            val cand4 = baseWrapped[4]
            val p3 = protectedCodeChecker?.isProtected(textExtractor(cand3.candidate), cleanFullDigits) == true
            val p4 = protectedCodeChecker?.isProtected(textExtractor(cand4.candidate), cleanFullDigits) == true

            if (p3 && p4) {
                // Both #4 and #5 are protected core/user candidates -> 0 unprotected slots in Top-5.
                return unchangedMergeResult(rimeCandidates)
            }

            val openSlots = if (p3 || p4) 1 else 2
            val toInject = dedupSupplemental.take(minOf(cappedMax, openSlots))
            if (toInject.isEmpty()) {
                return unchangedMergeResult(rimeCandidates)
            }
            val injectedWords = HashSet<String>(toInject.size * 2)
            for (e in toInject) injectedWords.add(e.word)

            val outItems = ArrayList<MergedCandidateItem<T>>(baseWrapped.size + toInject.size)
            outItems.add(baseWrapped[0])
            outItems.add(baseWrapped[1])
            outItems.add(baseWrapped[2])

            val displaced = ArrayList<MergedCandidateItem<T>>(2)
            when {
                p3 && !p4 -> {
                    outItems.add(cand3)
                    outItems.add(createMergedSupplementalItem(toInject[0], digitLen, supplementalCandidateFactory))
                    displaced.add(cand4)
                }
                !p3 && p4 -> {
                    // Preserve protected cand4 inside Top-5 ahead of injected supplemental item so
                    // zero protected core candidates in indices 0..4 ever drop out of Top-5.
                    outItems.add(cand4)
                    outItems.add(createMergedSupplementalItem(toInject[0], digitLen, supplementalCandidateFactory))
                    displaced.add(cand3)
                }
                else -> {
                    for (entry in toInject) {
                        outItems.add(createMergedSupplementalItem(entry, digitLen, supplementalCandidateFactory))
                    }
                    displaced.add(cand3)
                    displaced.add(cand4)
                }
            }

            for (disp in displaced) {
                if (textExtractor(disp.candidate) !in injectedWords) {
                    outItems.add(disp)
                }
            }
            for (idx in 5 until baseWrapped.size) {
                val tailItem = baseWrapped[idx]
                if (textExtractor(tailItem.candidate) !in injectedWords) {
                    outItems.add(tailItem)
                }
            }

            return T9MergeResult(
                items = outItems,
                candidates = outItems.map { it.candidate },
                injectedCount = toInject.size
            )
        }

        private fun <T> createMergedSupplementalItem(
            entry: SupplementalEntry,
            digitLen: Int,
            factory: (word: String, tag: SupplementalCandidateTag) -> T
        ): MergedCandidateItem<T> {
            val tag = SupplementalCandidateTag(
                isSupplementalExact = true,
                canonicalPinyin = entry.normalizedPinyin,
                consumedDigitLen = digitLen,
                weight = entry.weight
            )
            return MergedCandidateItem(
                candidate = factory(entry.word, tag),
                isSupplementalExact = true,
                canonicalPinyin = entry.normalizedPinyin,
                consumedDigitLen = digitLen,
                weight = entry.weight
            )
        }

        private fun <T> unchangedMergeResult(rimeCandidates: List<T>): T9MergeResult<T> {
            val wrapped = rimeCandidates.map { MergedCandidateItem(it, isSupplementalExact = false) }
            return T9MergeResult(
                items = wrapped,
                candidates = rimeCandidates,
                injectedCount = 0
            )
        }

        private fun <T> isFullSpanRimeCandidate(
            cand: T,
            fullDigits: String,
            protectedCodeChecker: T9ProtectedCodeChecker?,
            textExtractor: (T) -> String,
            commentExtractor: (T) -> String,
            explicitPredicate: ((T) -> Boolean)?
        ): Boolean {
            if (explicitPredicate != null) {
                return explicitPredicate(cand)
            }
            val text = textExtractor(cand).trim()
            if (text.isEmpty()) return false
            if (protectedCodeChecker?.isProtected(text, fullDigits) == true) {
                return true
            }
            val comment = commentExtractor(cand).trim()
            if (comment.isNotEmpty()) {
                val commentSyllables = normalizePinyinPhrase(comment)
                if (commentSyllables != null) {
                    return matchesAnyT9PrefixOrFullSpan(commentSyllables.toTypedArray(), fullDigits)
                }
            }
            // Conservative upper-bound fallback when candidate carries no spelling-hint comment:
            // each CJK ideograph can span at most 6 T9 digits (e.g. "zhuang"/"chuang"/"shuang"),
            // while each ASCII letter/digit spans 1 digit. Short partial prefixes (such as 1-char
            // "阿" on an 11-digit input, or 2-char "阿贝" on a 14-digit input) have maxPossible < fullDigits.length.
            val maxPossibleDigits = estimateMaxPossibleT9DigitSpan(text)
            return maxPossibleDigits >= fullDigits.length
        }

        private fun estimateMaxPossibleT9DigitSpan(text: String): Int {
            var maxDigits = 0
            var offset = 0
            while (offset < text.length) {
                val cp = text.codePointAt(offset)
                when {
                    isCjkHan(cp) -> maxDigits += 6
                    cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code || cp in '0'.code..'9'.code -> maxDigits += 1
                    isMiddleDot(cp) -> {}
                    else -> maxDigits += 1
                }
                offset += Character.charCount(cp)
            }
            return maxDigits
        }

        /**
         * Checks whether a Rime candidate's `comment` syllables consume the entire [targetDigits]
         * span, allowing each syllable to match either its full digits or a valid initial/prefix
         * abbreviation in Rime's T9 speller algebra.
         */
        private fun matchesAnyT9PrefixOrFullSpan(
            syllables: Array<String>,
            targetDigits: String
        ): Boolean {
            if (syllables.isEmpty()) return false
            val sylDigits = Array(syllables.size) { syllableToDigitsFast(syllables[it]) }

            fun dfs(sylIdx: Int, digitPos: Int): Boolean {
                val remSyls = syllables.size - sylIdx
                val remDigits = targetDigits.length - digitPos
                if (remSyls == 0) return remDigits == 0
                if (remDigits < remSyls || remDigits > remSyls * 6) return false

                val d = sylDigits[sylIdx]
                if (d.isEmpty()) return false
                // Try full syllable match first (most common path).
                if (remDigits >= d.length && targetDigits.regionMatches(digitPos, d, 0, d.length)) {
                    if (dfs(sylIdx + 1, digitPos + d.length)) return true
                }
                // Try 2-digit zh/ch/sh initial abbreviation or last-syllable partial prefix.
                val syl = syllables[sylIdx]
                val isZhChSh = syl.length >= 2 && syl[1] == 'h' && (syl[0] == 'z' || syl[0] == 'c' || syl[0] == 's')
                if (isZhChSh && d.length > 2 && remDigits >= 2 && targetDigits.regionMatches(digitPos, d, 0, 2)) {
                    if (dfs(sylIdx + 1, digitPos + 2)) return true
                }
                // Try 1-digit initial abbreviation.
                if (targetDigits[digitPos] == d[0]) {
                    if (dfs(sylIdx + 1, digitPos + 1)) return true
                }
                // On the final syllable, also allow arbitrary proper prefix abbreviation.
                if (sylIdx == syllables.size - 1 && remDigits in 1 until d.length &&
                    targetDigits.regionMatches(digitPos, d, 0, remDigits)
                ) {
                    return true
                }
                return false
            }

            return dfs(0, 0)
        }

        /**
         * Strict core-guard matcher: returns `true` iff [syllables] matches [targetDigits] as:
         * 1. Exact full-code (`d_0 + d_1 + ... + d_{k-1}`),
         * 2. All-initial-abbrev (`init_0 + ... + init_{k-1}`, where each `init_i` is 1-digit initial
         *    or 2-digit `zh/ch/sh` initial), or
         * 3. Last-syllable-abbrev (`k >= 2`, `d_0 + ... + d_{k-2} + properPrefix(d_{k-1})`).
         */
        internal fun matchesSyllablesToT9Digits(
            syllables: Array<String>,
            targetDigits: String
        ): Boolean {
            val k = syllables.size
            if (k == 0) return false
            val digitsArr = Array(k) { syllableToDigitsFast(syllables[it]) }
            val zhChShArr = BooleanArray(k) { idx ->
                val s = syllables[idx]
                s.length >= 2 && s[1] == 'h' && (s[0] == 'z' || s[0] == 'c' || s[0] == 's')
            }
            val ids = IntArray(k) { it }
            return matchesPoolSyllableIdsToT9Digits(
                sylIds = ids,
                sylCount = k,
                syllableDigitsPool = digitsArr,
                syllableIsZhChShPool = zhChShArr,
                targetDigits = targetDigits
            )
        }

        private fun matchesPoolSyllableIdsToT9Digits(
            sylIds: IntArray,
            sylCount: Int,
            syllableDigitsPool: Array<String>,
            syllableIsZhChShPool: BooleanArray,
            targetDigits: String
        ): Boolean {
            if (sylCount <= 0) return false
            val targetLen = targetDigits.length

            // 1. Check full-code & 3. Check last-syllable-abbrev in a single linear pass!
            var prefixPos = 0
            var allPrefixFullMatched = true
            for (i in 0 until sylCount - 1) {
                val d = syllableDigitsPool[sylIds[i]]
                if (prefixPos + d.length > targetLen || !targetDigits.regionMatches(prefixPos, d, 0, d.length)) {
                    allPrefixFullMatched = false
                    break
                }
                prefixPos += d.length
            }
            if (allPrefixFullMatched) {
                val lastDigits = syllableDigitsPool[sylIds[sylCount - 1]]
                val remLen = targetLen - prefixPos
                if (remLen == lastDigits.length &&
                    targetDigits.regionMatches(prefixPos, lastDigits, 0, lastDigits.length)
                ) {
                    return true // Exact full-code match!
                }
                if (sylCount >= 2 && remLen in 1 until lastDigits.length &&
                    targetDigits.regionMatches(prefixPos, lastDigits, 0, remLen)
                ) {
                    return true // Exact last-syllable-abbrev match!
                }
            }

            // 2. Check all-initial-abbrev (1-digit initial or 2-digit zh/ch/sh initial per syllable).
            if (targetLen in sylCount..(sylCount * 2)) {
                fun matchInitials(idx: Int, pos: Int): Boolean {
                    val remSyl = sylCount - idx
                    val remDig = targetLen - pos
                    if (remSyl == 0) return remDig == 0
                    if (remDig < remSyl || remDig > remSyl * 2) return false
                    val sid = sylIds[idx]
                    val d = syllableDigitsPool[sid]
                    if (d.isEmpty() || targetDigits[pos] != d[0]) return false
                    if (matchInitials(idx + 1, pos + 1)) return true
                    if (syllableIsZhChShPool[sid] && d.length >= 2 && remDig >= 2 && targetDigits[pos + 1] == d[1]) {
                        if (matchInitials(idx + 1, pos + 2)) return true
                    }
                    return false
                }
                if (matchInitials(0, 0)) return true
            }

            return false
        }

        private fun normalizeRawCodeToPureT9Digits(rawOrDigits: String): String? {
            if (rawOrDigits.isEmpty()) return null
            var pureDigits = true
            for (i in rawOrDigits.indices) {
                if (rawOrDigits[i] !in '2'..'9') {
                    pureDigits = false
                    break
                }
            }
            if (pureDigits) return rawOrDigits
            val sb = StringBuilder(rawOrDigits.length)
            var seenDigit = false
            var i = 0
            while (i < rawOrDigits.length) {
                val ch = rawOrDigits[i]
                if (ch == '\'' || ch == ' ') {
                    i++
                    continue
                }
                if (ch in '2'..'9') {
                    seenDigit = true
                    sb.append(ch)
                    i++
                } else if (ch in 'a'..'z' || ch in 'A'..'Z' || ch == 'ü' || ch == 'Ü') {
                    if (seenDigit) return null
                    val start = i
                    while (i < rawOrDigits.length) {
                        val c = rawOrDigits[i]
                        if (c in 'a'..'z' || c in 'A'..'Z' || c == 'ü' || c == 'Ü') i++ else break
                    }
                    val token = rawOrDigits.substring(start, i)
                    val norm = normalizePinyinSyllable(token)
                        ?: token.lowercase(Locale.ROOT).takeIf { it in VALID_CONSONANT_INITIALS }
                        ?: return null
                    val d = syllableToDigitsFast(norm)
                    if (d.isEmpty()) return null
                    sb.append(d)
                } else {
                    return null
                }
            }
            return sb.toString().takeIf { it.isNotEmpty() }
        }

        private fun comparePackedKeyWithDigits(
            buf: ByteBuffer,
            recPos: Int,
            digits: String,
            digitLen: Int
        ): Int {
            val packedBytes = (digitLen + 1) ushr 1
            if (recPos < 0 || recPos.toLong() + packedBytes.toLong() > buf.limit().toLong()) {
                return INVALID_BCD_COMPARE_SENTINEL
            }
            var diff = 0
            var j = 0
            var byteOffset = 0
            while (j < digitLen) {
                val hasSecondDigit = (j + 1) < digitLen
                val keyByte = buf.get(recPos + byteOffset).toInt() and 0xFF
                val keyHi = keyByte ushr 4
                val keyLo = keyByte and 0x0F
                if (keyHi !in 2..9) return INVALID_BCD_COMPARE_SENTINEL
                if (hasSecondDigit) {
                    if (keyLo !in 2..9) return INVALID_BCD_COMPARE_SENTINEL
                } else if (keyLo != 0) {
                    return INVALID_BCD_COMPARE_SENTINEL
                }
                if (diff == 0) {
                    val hi = digits[j].code - 48
                    val lo = if (hasSecondDigit) digits[j + 1].code - 48 else 0
                    val queryByte = (hi shl 4) or lo
                    if (keyByte != queryByte) {
                        diff = keyByte - queryByte
                    }
                }
                j += 2
                byteOffset++
            }
            return diff
        }

        private fun packDigitsToBcd(digits: String): ByteArray {
            val len = digits.length
            val out = ByteArray((len + 1) ushr 1)
            var j = 0
            var b = 0
            while (j < len) {
                val hi = digits[j].code - 48
                val lo = if (j + 1 < len) digits[j + 1].code - 48 else 0
                out[b++] = ((hi shl 4) or lo).toByte()
                j += 2
            }
            return out
        }

        private fun compareUtf8Bytes(
            buf: ByteBuffer,
            bufOffset: Int,
            bufLen: Int,
            target: ByteArray
        ): Int {
            val minLen = minOf(bufLen, target.size)
            for (i in 0 until minLen) {
                val a = buf.get(bufOffset + i).toInt() and 0xFF
                val b = target[i].toInt() and 0xFF
                if (a != b) return a - b
            }
            return bufLen - target.size
        }

        private fun compareUnsignedByteArrays(a: ByteArray, b: ByteArray): Int {
            val minLen = minOf(a.size, b.size)
            for (i in 0 until minLen) {
                val av = a[i].toInt() and 0xFF
                val bv = b[i].toInt() and 0xFF
                if (av != bv) return av - bv
            }
            return a.size - b.size
        }

        private fun decodeUtf8Bounded(buf: ByteBuffer, start: Int, len: Int, limitBound: Int): String {
            if (len == 0) return ""
            if (start < 0 || len < 0 || start.toLong() + len.toLong() > limitBound.toLong() || limitBound > buf.limit()) {
                throw IOException("Out-of-bounds UTF-8 slice in T9 supplemental index")
            }
            val bytes = ByteArray(len)
            for (i in 0 until len) {
                bytes[i] = buf.get(start + i)
            }
            return String(bytes, StandardCharsets.UTF_8)
        }

        private inline fun readVarIntBounded(
            buf: ByteBuffer,
            startPos: Int,
            limitBound: Int,
            updatePos: (Int) -> Unit
        ): Int {
            val effectiveLimit = minOf(limitBound, buf.limit())
            var pos = startPos
            var result = 0
            var shift = 0
            while (true) {
                if (pos < 0 || pos >= effectiveLimit) {
                    throw IOException("Truncated varint in T9 supplemental index")
                }
                val b = buf.get(pos++).toInt() and 0xFF
                if (shift == 28 && (b and 0xF0) != 0) {
                    throw IOException("Overflowing 32-bit varint in T9 supplemental index")
                }
                result = result or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) {
                    if (result < 0) {
                        throw IOException("Negative varint in T9 supplemental index")
                    }
                    updatePos(pos)
                    return result
                }
                shift += 7
                if (shift >= 35) {
                    throw IOException("Malformed varint in T9 supplemental index")
                }
            }
        }

        private fun writeVarInt(out: ByteArrayOutputStream, value: Int) {
            var v = value
            while ((v and 0x7F.inv()) != 0) {
                out.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            out.write(v)
        }

        private fun syllableToDigitsFast(syllable: String): String {
            val sb = StringBuilder(syllable.length)
            for (i in syllable.indices) {
                val d = charToT9Digit(syllable[i])
                if (d == '\u0000') return ""
                sb.append(d)
            }
            return sb.toString()
        }

        private fun splitLockedSyllableInputs(inputs: List<String>): List<String>? {
            val out = ArrayList<String>(inputs.size)
            for (raw in inputs) {
                var i = 0
                while (i < raw.length) {
                    val ch = raw[i]
                    if (ch == '\'' || ch == ' ') {
                        i++
                        continue
                    }
                    val start = i
                    while (i < raw.length) {
                        val c = raw[i]
                        if (c == '\'' || c == ' ') break
                        if (!(c in 'a'..'z' || c in 'A'..'Z' || c == 'ü' || c == 'Ü')) return null
                        i++
                    }
                    out.add(raw.substring(start, i))
                }
            }
            return out
        }

        private fun normalizeTokenList(tokens: List<String>): List<String> {
            return tokens.map { normalizePinyinSyllable(it) ?: it.trim().lowercase(Locale.ROOT) }
        }

        private inline fun streamRimeDictLines(
            file: File,
            onEntry: (word: String, code: String, weight: Int) -> Unit
        ) {
            BufferedReader(
                InputStreamReader(BufferedInputStream(FileInputStream(file), 64 * 1024), StandardCharsets.UTF_8),
                64 * 1024
            ).use { reader ->
                streamRimeDictReader(reader, onEntry)
            }
        }

        internal inline fun streamRimeDictStream(
            input: InputStream,
            onEntry: (word: String, code: String, weight: Int) -> Unit
        ) {
            val reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8), 32 * 1024)
            streamRimeDictReader(reader, onEntry)
        }

        private inline fun streamRimeDictReader(
            reader: BufferedReader,
            onEntry: (word: String, code: String, weight: Int) -> Unit
        ) {
            var sawBodyOrHeader = false
            var inHeader = false
            while (true) {
                val rawLine = reader.readLine() ?: break
                val line = rawLine.removePrefix("\uFEFF")
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                if (!sawBodyOrHeader && trimmed == "---") {
                    sawBodyOrHeader = true
                    inHeader = true
                    continue
                }
                if (inHeader) {
                    if (trimmed == "...") {
                        inHeader = false
                    }
                    continue
                }
                sawBodyOrHeader = true
                val tab1 = line.indexOf('\t')
                if (tab1 <= 0) continue
                val word = line.substring(0, tab1).trim()
                if (word.isEmpty()) continue
                val tab2 = line.indexOf('\t', tab1 + 1)
                val code: String
                val weight: Int
                if (tab2 < 0) {
                    code = line.substring(tab1 + 1).trim()
                    if (code.isEmpty() || code[0] in '0'..'9') continue
                    weight = 100
                } else {
                    code = line.substring(tab1 + 1, tab2).trim()
                    if (code.isEmpty() || code[0] in '0'..'9') continue
                    val rest = line.substring(tab2 + 1)
                    val tab3 = rest.indexOf('\t')
                    val wtStr = (if (tab3 >= 0) rest.substring(0, tab3) else rest).trim()
                    weight = (wtStr.toIntOrNull() ?: 100).coerceAtLeast(1)
                }
                onEntry(word, code, weight)
            }
        }

        private inline fun streamDirectT9TableLines(
            file: File,
            onDirectEntry: (word: String, digits: String) -> Unit
        ) {
            BufferedReader(
                InputStreamReader(BufferedInputStream(FileInputStream(file), 16 * 1024), StandardCharsets.UTF_8),
                16 * 1024
            ).use { reader ->
                while (true) {
                    val raw = reader.readLine() ?: break
                    val line = raw.removePrefix("\uFEFF")
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                    val tab1 = line.indexOf('\t')
                    if (tab1 <= 0) continue
                    val word = line.substring(0, tab1).trim()
                    if (word.isEmpty()) continue
                    val tab2 = line.indexOf('\t', tab1 + 1)
                    val digits = (if (tab2 > tab1) line.substring(tab1 + 1, tab2) else line.substring(tab1 + 1)).trim()
                    if (digits.isNotEmpty() && digits.all { it in '2'..'9' }) {
                        onDirectEntry(word, digits)
                    }
                }
            }
        }

        internal fun isReliableMultiCharPinyinEntry(
            word: String,
            syllables: List<String>
        ): Boolean {
            if (word in RimeOtaDictSanitizer.DROP_NOISE_WORDS) return false
            val cpCount = word.codePointCount(0, word.length)
            if (cpCount < MIN_INDEXED_CHARS) return false

            var cjkCount = 0
            var middleDotCount = 0
            var firstCp = -1
            var allSame = true
            var offset = 0
            while (offset < word.length) {
                val cp = word.codePointAt(offset)
                if (firstCp < 0) {
                    firstCp = cp
                } else if (cp != firstCp) {
                    allSame = false
                }
                if (isCjkHan(cp)) {
                    cjkCount++
                } else if (isMiddleDot(cp)) {
                    middleDotCount++
                }
                offset += Character.charCount(cp)
            }
            // Reject 3+ identical repeated characters (e.g. "啊啊啊啊啊啊").
            if (cpCount >= 3 && allSame) return false
            if (cjkCount < 2) return false

            return if (cjkCount + middleDotCount == cpCount) {
                syllables.size == cjkCount
            } else {
                syllables.size in cjkCount..cpCount
            }
        }

        private fun isCjkHan(cp: Int): Boolean {
            return (cp in 0x4E00..0x9FFF) ||
                (cp in 0x3400..0x4DBF) ||
                (cp in 0x20000..0x2CEAF)
        }

        private fun isMiddleDot(cp: Int): Boolean {
            return cp == 0x00B7 || cp == 0x30FB || cp == 0x2022 || cp == 0x2027
        }

        private fun replaceFileAtomically(src: File, dst: File) {
            dst.parentFile?.mkdirs()
            try {
                Files.move(
                    src.toPath(),
                    dst.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    src.toPath(),
                    dst.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        }
    }

    private class IndexBuildCollector(
        private val maxEntriesPerDigitKey: Int,
        private val coreHighRankBucketCutoff: Int,
        private val coreHighRankReadingCutoff: Int
    ) {
        private class RawIndexedItem(
            val word: String,
            val syllables: Array<String>,
            val normalizedPinyin: String,
            val digits: String,
            var weight: Int
        )

        private val syllableFreq = HashMap<String, Int>(512)
        private val coreReadingsByWord = HashMap<String, MutableList<Array<String>>>(163_840)
        private val coreBucketItems = HashMap<String, MutableList<RawIndexedItem>>(131_072)
        private val excludedCoreWordAndPinyin = HashSet<String>(163_840)
        private val directCorePairs = ArrayList<String>(600)
        private val directCorePairSet = HashSet<String>(1024)

        // Keyed by digitKey -> MutableMap<"$word\t$normalizedPinyin", RawIndexedItem>
        private val extBuckets = HashMap<String, LinkedHashMap<String, RawIndexedItem>>(327_680)

        private fun recordSyllables(syllables: List<String>): Array<String> {
            val arr = Array(syllables.size) { i ->
                val s = syllables[i]
                syllableFreq[s] = (syllableFreq[s] ?: 0) + 1
                s
            }
            return arr
        }

        private fun syllablesToDigits(syllables: Array<String>): String {
            val sb = StringBuilder(syllables.size * 4)
            for (s in syllables) {
                for (i in s.indices) {
                    val d = charToT9Digit(s[i])
                    if (d == '\u0000') return ""
                    sb.append(d)
                }
            }
            return sb.toString()
        }

        fun addCoreEntry(
            rawWord: String,
            rawCode: String,
            weight: Int,
            alwaysExcludeFromSupplement: Boolean
        ) {
            val word = rawWord.trim()
            val sylList = normalizePinyinPhrase(rawCode) ?: return
            if (!isReliableMultiCharPinyinEntry(word, sylList)) return
            val sylArr = recordSyllables(sylList)
            val digits = syllablesToDigits(sylArr)
            if (digits.length !in MIN_INDEXED_DIGITS..MAX_INDEXED_DIGITS) return

            val readings = coreReadingsByWord.getOrPut(word) { ArrayList(2) }
            if (readings.none { it.contentEquals(sylArr) }) {
                readings.add(sylArr)
            }

            val normPinyin = sylArr.joinToString(" ")
            val wpKey = "$word\t$normPinyin"
            if (alwaysExcludeFromSupplement) {
                excludedCoreWordAndPinyin.add(wpKey)
            } else {
                val list = coreBucketItems.getOrPut(digits) { ArrayList(2) }
                list.add(
                    RawIndexedItem(
                        word = word,
                        syllables = sylArr,
                        normalizedPinyin = normPinyin,
                        digits = digits,
                        weight = weight.coerceAtLeast(1)
                    )
                )
            }
        }

        fun addDirectCoreCode(rawWord: String, rawDigits: String) {
            val word = rawWord.trim()
            val digits = rawDigits.trim()
            if (word.isEmpty() || digits.length < MIN_INDEXED_DIGITS || !digits.all { it in '2'..'9' }) return
            val pair = "$word\t$digits"
            if (directCorePairSet.add(pair)) {
                directCorePairs.add(pair)
            }
        }

        fun finalizeCoreHighRankSet() {
            if (coreBucketItems.isEmpty()) return
            for ((_, items) in coreBucketItems) {
                if (items.size > 1) {
                    items.sortWith(compareByDescending<RawIndexedItem> { it.weight }.thenBy { it.word })
                }
                val perReadingRank = HashMap<String, Int>(items.size * 2)
                for (idx in items.indices) {
                    val item = items[idx]
                    val bucketRank = idx + 1
                    val rRank = (perReadingRank[item.normalizedPinyin] ?: 0) + 1
                    perReadingRank[item.normalizedPinyin] = rRank
                    if (bucketRank <= coreHighRankBucketCutoff && rRank <= coreHighRankReadingCutoff) {
                        excludedCoreWordAndPinyin.add("${item.word}\t${item.normalizedPinyin}")
                    }
                }
            }
            coreBucketItems.clear()
        }

        fun addExtendedEntry(rawWord: String, rawCode: String, weight: Int) {
            val word = rawWord.trim()
            val sylList = normalizePinyinPhrase(rawCode) ?: return
            if (!isReliableMultiCharPinyinEntry(word, sylList)) return
            val normPinyin = sylList.joinToString(" ")
            val wpKey = "$word\t$normPinyin"
            if (wpKey in excludedCoreWordAndPinyin) return

            val sylArr = recordSyllables(sylList)
            val digits = syllablesToDigits(sylArr)
            if (digits.length !in MIN_INDEXED_DIGITS..MAX_INDEXED_DIGITS) return

            val cleanWt = weight.coerceAtLeast(1)
            val map = extBuckets.getOrPut(digits) { LinkedHashMap(2) }
            val existing = map[wpKey]
            if (existing == null) {
                map[wpKey] = RawIndexedItem(
                    word = word,
                    syllables = sylArr,
                    normalizedPinyin = normPinyin,
                    digits = digits,
                    weight = cleanWt
                )
            } else if (cleanWt > existing.weight) {
                existing.weight = cleanWt
            }
        }

        fun serialize(sourceSignature: String): ByteArray {
            // 1. Sort syllable pool descending by frequency so top 128 syllables use 1-byte varints.
            val sortedSyllables = syllableFreq.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key }
            val sylIdMap = HashMap<String, Int>(sortedSyllables.size * 2)
            for (i in sortedSyllables.indices) {
                sylIdMap[sortedSyllables[i]] = i
            }

            // 2. Partition supplemental digit keys by exact digit length.
            var maxDigitLen = 0
            for (digits in extBuckets.keys) {
                if (digits.length > maxDigitLen) maxDigitLen = digits.length
            }

            class CompiledBucketKey(
                val packedKey: ByteArray,
                val items: List<RawIndexedItem>,
                var postingOffset: Int = 0
            )

            val keysByLen = Array(maxDigitLen + 1) { ArrayList<CompiledBucketKey>() }
            var totalSupplementalEntries = 0
            var totalUniqueKeys = 0

            for ((digits, itemMap) in extBuckets) {
                val sortedItems = itemMap.values
                    .sortedWith(compareByDescending<RawIndexedItem> { it.weight }.thenBy { it.word }.thenBy { it.normalizedPinyin })
                    .let { if (it.size > maxEntriesPerDigitKey) it.subList(0, maxEntriesPerDigitKey) else it }
                if (sortedItems.isEmpty()) continue
                keysByLen[digits.length].add(
                    CompiledBucketKey(
                        packedKey = packDigitsToBcd(digits),
                        items = sortedItems
                    )
                )
                totalUniqueKeys++
                totalSupplementalEntries += sortedItems.size
            }

            for (len in 0..maxDigitLen) {
                val list = keysByLen[len]
                if (list.size > 1) {
                    list.sortWith { a, b -> compareUnsignedByteArrays(a.packedKey, b.packedKey) }
                }
            }

            // 3. Serialize postings into a temporary buffer to compute exact offsets.
            val postingsBuf = ByteArrayOutputStream(maxOf(1024, totalSupplementalEntries * 20))
            for (len in 0..maxDigitLen) {
                for (compiledKey in keysByLen[len]) {
                    compiledKey.postingOffset = postingsBuf.size()
                    writeVarInt(postingsBuf, compiledKey.items.size)
                    for (item in compiledKey.items) {
                        writeVarInt(postingsBuf, item.weight)
                        val wordBytes = item.word.toByteArray(StandardCharsets.UTF_8)
                        writeVarInt(postingsBuf, wordBytes.size)
                        postingsBuf.write(wordBytes)
                        writeVarInt(postingsBuf, item.syllables.size)
                        for (syl in item.syllables) {
                            writeVarInt(postingsBuf, sylIdMap.getValue(syl))
                        }
                    }
                }
            }
            val postingsBytes = postingsBuf.toByteArray()

            // 4. Prepare Section 3: Core Guard sorted UTF-8 word table & direct code pairs.
            class CompiledCoreWord(
                val wordBytes: ByteArray,
                val readings: List<Array<String>>,
                var relOffset: Int = 0
            )
            val sortedCoreWords = ArrayList<CompiledCoreWord>(coreReadingsByWord.size)
            for ((word, readings) in coreReadingsByWord) {
                sortedCoreWords.add(
                    CompiledCoreWord(
                        wordBytes = word.toByteArray(StandardCharsets.UTF_8),
                        readings = readings
                    )
                )
            }
            sortedCoreWords.sortWith { a, b -> compareUnsignedByteArrays(a.wordBytes, b.wordBytes) }

            val corePayloadBuf = ByteArrayOutputStream(maxOf(256, sortedCoreWords.size * 14))
            for (cw in sortedCoreWords) {
                cw.relOffset = corePayloadBuf.size()
                writeVarInt(corePayloadBuf, cw.wordBytes.size)
                corePayloadBuf.write(cw.wordBytes)
                writeVarInt(corePayloadBuf, cw.readings.size)
                for (r in cw.readings) {
                    writeVarInt(corePayloadBuf, r.size)
                    for (syl in r) {
                        writeVarInt(corePayloadBuf, sylIdMap.getValue(syl))
                    }
                }
            }
            val corePayloadBytes = corePayloadBuf.toByteArray()

            val directCodesBuf = ByteArrayOutputStream(maxOf(64, directCorePairs.size * 16))
            directCorePairs.sort()
            for (pair in directCorePairs) {
                val pBytes = pair.toByteArray(StandardCharsets.UTF_8)
                writeVarInt(directCodesBuf, pBytes.size)
                directCodesBuf.write(pBytes)
            }
            val directCodesBytes = directCodesBuf.toByteArray()

            // 5. Compute exact section absolute offsets in the final file.
            val sigBytes = sourceSignature.toByteArray(StandardCharsets.UTF_8)
            require(sigBytes.size <= 16_384) { "sourceSignature too long (${sigBytes.size} bytes)" }

            val sylPoolBuf = ByteArrayOutputStream(sortedSyllables.size * 5 + 16)
            for (syl in sortedSyllables) {
                val b = syl.toByteArray(StandardCharsets.UTF_8)
                sylPoolBuf.write(b.size)
                sylPoolBuf.write(b)
            }
            val sylPoolBytes = sylPoolBuf.toByteArray()

            // Fixed header: 8 magic + 4 version + 4 totalEntries + 4 uniqueKeys + 2 maxDigitLen(uint16)
            // + 4 coreWords + 4 directCodes + 2 sigLen + sigBytes + 4 sylCount + sylPoolBytes
            // + 2 activeBucketCount(uint16) + activeBucketCount*(2 digitLength(uint16) + 4 count + 4 offset) + 4 coreSectionPos
            val activeLens = ArrayList<Int>(maxDigitLen + 1)
            for (len in 0..maxDigitLen) {
                if (keysByLen[len].isNotEmpty()) {
                    activeLens.add(len)
                }
            }
            val headerAndDirSize = HEADER_MAGIC.size + 22 + 2 + sigBytes.size + 4 + sylPoolBytes.size +
                2 + activeLens.size * 10 + 4

            val bucketKeysOffsets = IntArray(maxDigitLen + 1)
            var runningKeysPos = headerAndDirSize
            for (len in activeLens) {
                val list = keysByLen[len]
                bucketKeysOffsets[len] = runningKeysPos
                val stride = ((len + 1) ushr 1) + 4
                runningKeysPos += list.size * stride
            }
            val postingsBaseOffset = runningKeysPos
            val coreSectionOffset = postingsBaseOffset + postingsBytes.size
            val coreWordPayloadBaseOffset = coreSectionOffset + directCodesBytes.size + sortedCoreWords.size * 4
            val payloadSize = coreWordPayloadBaseOffset + corePayloadBytes.size
            val totalFileSize = payloadSize + TRAILER_BYTES

            // 6. Write payload, compute full-payload CRC32, and append [crc32 (4B BE)][TRAILER_MAGIC (4B BE)].
            val finalOut = ByteArrayOutputStream(totalFileSize)
            val dos = DataOutputStream(finalOut)
            dos.write(HEADER_MAGIC)
            dos.writeInt(FORMAT_VERSION)
            dos.writeInt(totalSupplementalEntries)
            dos.writeInt(totalUniqueKeys)
            dos.writeShort(maxDigitLen)
            dos.writeInt(sortedCoreWords.size)
            dos.writeInt(directCorePairs.size)
            dos.writeShort(sigBytes.size)
            dos.write(sigBytes)
            dos.writeInt(sortedSyllables.size)
            dos.write(sylPoolBytes)

            dos.writeShort(activeLens.size)
            for (len in activeLens) {
                dos.writeShort(len)
                dos.writeInt(keysByLen[len].size)
                dos.writeInt(bucketKeysOffsets[len])
            }
            dos.writeInt(coreSectionOffset)

            for (len in activeLens) {
                for (ck in keysByLen[len]) {
                    dos.write(ck.packedKey)
                    dos.writeInt(postingsBaseOffset + ck.postingOffset)
                }
            }
            dos.write(postingsBytes)
            dos.write(directCodesBytes)
            for (cw in sortedCoreWords) {
                dos.writeInt(coreWordPayloadBaseOffset + cw.relOffset)
            }
            dos.write(corePayloadBytes)
            dos.flush()

            val payloadBytes = finalOut.toByteArray()
            check(payloadBytes.size == payloadSize) {
                "Serialized T9 supplemental payload size mismatch (${payloadBytes.size} != $payloadSize)"
            }
            val crc = CRC32()
            crc.update(payloadBytes, 0, payloadBytes.size)
            dos.writeInt(crc.value.toInt())
            dos.writeInt(TRAILER_MAGIC)
            dos.flush()

            return finalOut.toByteArray()
        }
    }
}
