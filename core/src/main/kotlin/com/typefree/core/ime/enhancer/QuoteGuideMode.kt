package com.typefree.core.ime.enhancer

import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.core.ime.coordinator.EnhancedCandidate
import com.typefree.core.ime.profile.SchemaArchetype
import com.typefree.core.ime.profile.SchemaProfile
import java.util.Locale

sealed interface QuoteGuideStepResult {
    data object Stay : QuoteGuideStepResult
    data object ExitCancelled : QuoteGuideStepResult
    data class CommitAndExit(val action: CommitAction) : QuoteGuideStepResult
}

/**
 * Universal 5-in-1 apostrophe (`'`) guide mode across all schemas (full/double pinyin & fixed-length codetables).
 *
 * Trigger condition: Chinese mode + empty composition buffer (`rawBuffer.isEmpty()`) + `quoteGuideEnabled == true`.
 * Mid-composition `'` (e.g. `xi'an` syllable delimiter in pinyin or 3rd-candidate select) is unaffected.
 *
 * 5 internal routes:
 * 1. Double-tap `''`: directly commit paired Chinese single quotes `‘’` (centered) or ASCII `'` and exit.
 * 2. Leading digit / `=` / `(`: evaluate via [VModeAndStrokeHelper.evaluateVMode] (`v$buf`, including `YYYY.M`, dates, RMB uppercase, math).
 * 3. `1..4` lowercase ASCII letters (codetable schemas with full-code map): look up in-memory `fullCodeToCharsMap` for one-shot full-code / secondary brief passthrough (e.g. `'bulw` -> `瓿`), automatically resetting on commit.
 * 4. English raw text & [EnglishWordTrie] completions (penetrated Hanzi first when present; raw text first when uppercase / symbol / length > 4 / pinyin).
 * 5. Press `'` again or `Enter` inside mode: force-commit raw English buffer and exit back to Chinese mode.
 */
class QuoteGuideMode(
    private var fullCodeToCharsMap: Map<String, List<String>> = emptyMap(),
    private val englishWordTrie: EnglishWordTrie = DEFAULT_TRIE,
    var userEnglishLexiconStore: UserEnglishLexiconStore? = null
) {
    var isActive: Boolean = false
        private set

    var isMixedEnglishMode: Boolean = false
        private set

    var buffer: String = ""
        private set

    val preeditWithGuide: String
        get() = when {
            !isActive -> ""
            isMixedEnglishMode -> buffer
            else -> "'$buffer"
        }

    fun updateFullCodeMap(newMap: Map<String, List<String>>) {
        fullCodeToCharsMap = newMap
    }

    fun hasFullCodeMap(): Boolean = fullCodeToCharsMap.isNotEmpty()

    fun enter() {
        isActive = true
        isMixedEnglishMode = false
        buffer = ""
    }

    fun enterWithMixedBuffer(initialBuffer: String) {
        isActive = true
        isMixedEnglishMode = true
        buffer = initialBuffer.take(MAX_BUFFER_LENGTH)
    }

    fun reset() {
        isActive = false
        isMixedEnglishMode = false
        buffer = ""
    }

    fun isNumericOrMathBuffer(candidateBuffer: String = buffer): Boolean {
        if (candidateBuffer.isEmpty()) return false
        val first = candidateBuffer[0]
        return first in '0'..'9' || first == '=' || first == '('
    }

    fun wouldBeNumericOrMathAfterChar(ch: Char): Boolean {
        if (!isActive) return false
        return if (buffer.isEmpty()) {
            ch in '0'..'9' || ch == '=' || ch == '('
        } else {
            isNumericOrMathBuffer(buffer)
        }
    }

    fun onChar(ch: Char, asciiPunct: Boolean): QuoteGuideStepResult {
        if (!isActive) return QuoteGuideStepResult.ExitCancelled

        // Route 1: Double-tap `''` -> commit quotes & exit
        if (ch == '\'' && buffer.isEmpty()) {
            reset()
            val action = if (asciiPunct) {
                CommitAction.PlainText("'", fromRimeNative = false)
            } else {
                CommitAction.PairedText(left = "‘", right = "’")
            }
            return QuoteGuideStepResult.CommitAndExit(action)
        }

        // Route 5: Second `'` while buffer non-empty -> force-commit raw buffer & exit
        if (ch == '\'' && buffer.isNotEmpty()) {
            val raw = buffer
            reset()
            return QuoteGuideStepResult.CommitAndExit(CommitAction.PlainText(raw, fromRimeNative = false))
        }

        if (buffer.length < MAX_BUFFER_LENGTH && ch.code in 0x21..0x7E) {
            buffer += ch
        }
        return QuoteGuideStepResult.Stay
    }

    /**
     * Candidate index selected by digit [ch] (`1`..`9`), shared by desktop and mobile hosts: digits only
     * select inside pure-letter buffers (`'github` + `2`) when that candidate exists; numeric / math / date
     * buffers (`'1234.56`, `'(125+37)*8`) and out-of-range digits return `null` so the digit is appended.
     */
    fun digitSelectionIndex(ch: Char): Int? {
        if (!isActive || ch !in '1'..'9' || buffer.isEmpty()) return null
        if (buffer.any { it !in 'a'..'z' && it !in 'A'..'Z' }) return null
        val idx = ch - '1'
        return if (idx < currentCandidates().size) idx else null
    }

    fun onBackspace(): QuoteGuideStepResult {
        if (!isActive) return QuoteGuideStepResult.ExitCancelled
        if (isMixedEnglishMode && buffer.length <= 1) {
            reset()
            return QuoteGuideStepResult.ExitCancelled
        }
        return if (buffer.isNotEmpty()) {
            buffer = buffer.dropLast(1)
            QuoteGuideStepResult.Stay
        } else {
            reset()
            QuoteGuideStepResult.ExitCancelled
        }
    }

    fun onSpace(asciiPunct: Boolean): QuoteGuideStepResult {
        if (!isActive) return QuoteGuideStepResult.ExitCancelled
        if (buffer.isEmpty()) {
            reset()
            val out = if (asciiPunct) "'" else "‘"
            return QuoteGuideStepResult.CommitAndExit(CommitAction.PlainText(out, fromRimeNative = false))
        }
        val first = currentCandidates().firstOrNull()
        val action = first?.action ?: CommitAction.PlainText(buffer, fromRimeNative = false)
        reset()
        return QuoteGuideStepResult.CommitAndExit(action)
    }

    fun onEnter(asciiPunct: Boolean): QuoteGuideStepResult {
        if (!isActive) return QuoteGuideStepResult.ExitCancelled
        val raw = if (buffer.isNotEmpty()) buffer else if (asciiPunct) "'" else "'"
        reset()
        return QuoteGuideStepResult.CommitAndExit(CommitAction.PlainText(raw, fromRimeNative = false))
    }

    fun onSelectCandidate(index: Int): QuoteGuideStepResult {
        if (!isActive) return QuoteGuideStepResult.ExitCancelled
        val picked = currentCandidates().getOrNull(index) ?: return QuoteGuideStepResult.Stay
        reset()
        return QuoteGuideStepResult.CommitAndExit(picked.action)
    }

    fun currentCandidates(): List<EnhancedCandidate> {
        if (!isActive) return emptyList()
        if (buffer.isEmpty()) return emptyList()

        // Route 2: Leading digit / `=` / `(` -> delegate to VModeAndStrokeHelper
        if (isNumericOrMathBuffer(buffer)) {
            val evaluated = VModeAndStrokeHelper.evaluateVMode("v$buffer", isDoublePinyin = false).orEmpty()
            if (evaluated.isNotEmpty()) {
                return evaluated.map { (text, hint) ->
                    EnhancedCandidate(
                        displayText = text,
                        commitText = text,
                        codeHint = hint,
                        action = CommitAction.PlainText(text, fromRimeNative = false)
                    )
                }
            }
            return listOf(
                EnhancedCandidate(
                    displayText = buffer,
                    commitText = buffer,
                    codeHint = "原串",
                    action = CommitAction.PlainText(buffer, fromRimeNative = false)
                )
            )
        }

        val out = ArrayList<EnhancedCandidate>(10)
        val seen = HashSet<String>(12)

        val isLowerAlpha1To4 = buffer.length in 1..4 && buffer.all { it in 'a'..'z' }
        val isPureAsciiAlpha = buffer.all { it in 'a'..'z' || it in 'A'..'Z' }

        // Route 3: 1..4 pure lowercase letters -> full-code / secondary brief Hanzi passthrough first
        if (isLowerAlpha1To4) {
            val penetrated = fullCodeToCharsMap[buffer].orEmpty()
            for (word in penetrated) {
                if (word.isNotEmpty() && seen.add(word)) {
                    out.add(
                        EnhancedCandidate(
                            displayText = word,
                            commitText = word,
                            codeHint = "全码",
                            action = CommitAction.PlainText(word, fromRimeNative = false)
                        )
                    )
                }
            }
        }

        // Route 4: Raw English string + personal learned English words (CamelCase-preserved) + EnglishWordTrie completions
        val seenLower = HashSet<String>(16)
        for (existing in seen) {
            seenLower.add(existing.lowercase(Locale.ROOT))
        }
        val personalMatches = if (isPureAsciiAlpha && buffer.length >= 2) {
            userEnglishLexiconStore?.suggestWords(buffer, limit = 6, minPrefixLen = 2).orEmpty()
        } else {
            emptyList()
        }

        if (seen.add(buffer)) {
            out.add(
                EnhancedCandidate(
                    displayText = buffer,
                    commitText = buffer,
                    codeHint = "英文",
                    action = CommitAction.PlainText(buffer, fromRimeNative = false)
                )
            )
            // Allow a differently-cased learned brand word (e.g. `zcode` -> `ZCode`, `workbuddy` -> `WorkBuddy`)
            // to still appear right after the raw lowercase buffer!
        }

        if (isPureAsciiAlpha && buffer.length >= 2) {
            for (learned in personalMatches) {
                if (seen.add(learned)) {
                    seenLower.add(learned.lowercase(Locale.ROOT))
                    out.add(
                        EnhancedCandidate(
                            displayText = learned,
                            commitText = learned,
                            codeHint = "个人",
                            action = CommitAction.PlainText(learned, fromRimeNative = false)
                        )
                    )
                    if (out.size >= MAX_CANDIDATES) return out
                }
            }

            val isAllUpper = buffer.length >= 2 && buffer.all { it in 'A'..'Z' }
            val isCapitalized = !isAllUpper && buffer[0] in 'A'..'Z'
            val suggestions = englishWordTrie.suggestWords(buffer.lowercase(Locale.ROOT), limit = 8)
            for (word in suggestions) {
                if (!seenLower.add(word.lowercase(Locale.ROOT))) continue
                val cased = when {
                    isAllUpper -> word.uppercase(Locale.ROOT)
                    isCapitalized -> word.replaceFirstChar { it.uppercaseChar() }
                    else -> word
                }
                if (seen.add(cased)) {
                    out.add(
                        EnhancedCandidate(
                            displayText = cased,
                            commitText = cased,
                            codeHint = "补全",
                            action = CommitAction.PlainText(cased, fromRimeNative = false)
                        )
                    )
                    if (out.size >= MAX_CANDIDATES) break
                }
            }
        }

        return out
    }

    companion object {
        private const val MAX_BUFFER_LENGTH = 48
        private const val MAX_CANDIDATES = 12

        private val DEFAULT_TRIE: EnglishWordTrie by lazy { EnglishWordTrie.defaultBuiltIn() }

        @Suppress("UNUSED_PARAMETER")
        fun supportsSchema(profile: SchemaProfile): Boolean = true

        /**
         * Builds an inverted `code -> List<word>` map from a `char -> List<code>` reverse lookup table
         * plus optional secondary brief entries (e.g. `flypy_ej` or `flypy_full`).
         */
        fun buildFullCodeMapFromReverseLookup(
            reverseLookupMap: Map<String, List<String>>,
            extraCodeToWords: Map<String, List<String>> = emptyMap()
        ): Map<String, List<String>> {
            if (reverseLookupMap.isEmpty() && extraCodeToWords.isEmpty()) return emptyMap()
            val inverted = LinkedHashMap<String, MutableList<String>>(maxOf(reverseLookupMap.size, extraCodeToWords.size))
            for ((charText, codes) in reverseLookupMap) {
                if (charText.isEmpty()) continue
                for (rawCode in codes) {
                    val code = rawCode.trim().lowercase(Locale.ROOT)
                    if (code.length in 1..4 && code.all { it in 'a'..'z' }) {
                        val bucket = inverted.getOrPut(code) { ArrayList(2) }
                        if (charText !in bucket) bucket.add(charText)
                    }
                }
            }
            for ((rawCode, words) in extraCodeToWords) {
                val code = rawCode.trim().lowercase(Locale.ROOT)
                if (code.length !in 1..4 || !code.all { it in 'a'..'z' }) continue
                val bucket = inverted.getOrPut(code) { ArrayList(2) }
                for (w in words) {
                    if (w.isNotEmpty() && w !in bucket) bucket.add(w)
                }
            }
            return inverted
        }
    }
}
