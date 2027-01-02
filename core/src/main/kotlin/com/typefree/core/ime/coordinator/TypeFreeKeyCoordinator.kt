package com.typefree.core.ime.coordinator

import com.typefree.core.ime.enhancer.BriefPrefixIndex
import com.typefree.core.ime.enhancer.ChineseLunarCalendar
import com.typefree.core.ime.enhancer.ContextTriggerCandidateMatch
import com.typefree.core.ime.enhancer.ContextTriggerDictManager
import com.typefree.core.ime.enhancer.DirectCommandEngine
import com.typefree.core.ime.enhancer.NaturalContinuation
import com.typefree.core.ime.enhancer.QuoteGuideMode
import com.typefree.core.ime.enhancer.QuoteGuideStepResult
import com.typefree.core.ime.enhancer.ReverseSplitEngine
import com.typefree.core.ime.enhancer.ShadowDictManager
import com.typefree.core.ime.enhancer.SnippetTemplateExpander
import com.typefree.core.ime.enhancer.SplitResult
import com.typefree.core.ime.enhancer.UserEnglishLexiconStore
import com.typefree.core.ime.enhancer.Utf8Safety
import com.typefree.core.ime.enhancer.VModeAndStrokeHelper
import com.typefree.core.ime.overlay.OverlayStepResult
import com.typefree.core.ime.overlay.OverlaySymbolController
import com.typefree.core.ime.overlay.SemicolonGuidePolicy
import com.typefree.core.ime.profile.SchemaArchetype
import com.typefree.core.ime.profile.SchemaProfile
import com.typefree.core.spi.SystemClockProvider
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class RimeDecodeFrame(
    val rawInput: String = "",
    val preedit: String = "",
    val candidates: List<Pair<String, String>> = emptyList(), // (text, comment)
    val autoCommittedText: String? = null,
    val hasMore: Boolean = false,
    val cursorPos: Int = preedit.length
)

/**
 * Platform-neutral adapter over `:rime` (`RimeSessionClient`) so `:core` remains 100% pure Kotlin JVM_17.
 */
interface RimeCoreSessionPort {
    fun sendChar(ch: Char): RimeDecodeFrame
    fun sendBackspace(): RimeDecodeFrame
    fun selectCandidate(index: Int): Pair<String?, RimeDecodeFrame>
    fun commitCurrentComposition(): String?
    fun clearComposition()
    fun currentFrame(maxCandidates: Int = 24): RimeDecodeFrame
    fun setOption(option: String, value: Boolean)
    fun getOption(option: String): Boolean
    fun moveCursor(left: Boolean): RimeDecodeFrame = currentFrame()
    fun sendEditKey(keysym: Int, mask: Int = 0): RimeDecodeFrame = currentFrame()
    fun probeBatchCandidates(codes: List<String>, maxCount: Int = 2): List<List<String>> = emptyList()
}

enum class CoordinatorModeBadge(val label: String) {
    NONE(""),
    OVERLAY_SYMBOL("符"),
    REVERSE_LOOKUP("反查"),
    DIRECT_COMMAND("直通"),
    SINGLE_CHAR("单"),
    SLASH_SNIPPET("短语"),
    QUOTE_GUIDE("引导"),
    DUAL_LOOKUP("双检")
}

data class CoordinatorUiSnapshot(
    val isComposing: Boolean = false,
    val rawCode: String = "",
    val preedit: String = "",
    val badge: CoordinatorModeBadge = CoordinatorModeBadge.NONE,
    val candidates: List<EnhancedCandidate> = emptyList(),
    val isReverseSplitActive: Boolean = false,
    val hasMoreCandidates: Boolean = false,
    val isOrqDateActive: Boolean = false,
    val orqDateOffsetDays: Int = 0,
    val caretPos: Int = preedit.length
)

sealed interface CoordinatorKeyOutcome {
    data class Consumed(
        val ui: CoordinatorUiSnapshot
    ) : CoordinatorKeyOutcome

    data class Commit(
        val action: CommitAction,
        val ui: CoordinatorUiSnapshot,
        val feedToAutoLearn: Boolean
    ) : CoordinatorKeyOutcome

    data object PassThrough : CoordinatorKeyOutcome
}

/**
 * Unified keystroke arbitrator in `:core` (`Overlay -> SlashSnippet -> Idle Guide -> Composing
 * Semicolon/Punct -> DirectCommand -> librime Decode/PushTopup -> Empty-Code ReverseSplit ->
 * Commit & Auto-Learn Isolation`).
 */
class TypeFreeKeyCoordinator(
    var profile: SchemaProfile,
    private val rimePort: RimeCoreSessionPort,
    val overlayController: OverlaySymbolController = OverlaySymbolController(),
    var reverseSplitEngine: ReverseSplitEngine? = null,
    val directCommandEngine: DirectCommandEngine = DirectCommandEngine(),
    applyInitialIsolationOptions: Boolean = true,
    private val shadowDictManager: ShadowDictManager? = null,
    naturalContinuationEnabled: Boolean = true,
    naturalContinuationLimit: Int = BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS,
    private var liveContinuationWordFrequencyLookup: ((String) -> Int)? = null,
    val quoteGuideMode: QuoteGuideMode = QuoteGuideMode(
        QuoteGuideMode.buildFullCodeMapFromReverseLookup(directCommandEngine.snapshotReverseLookupMap())
    ),
    quoteGuideEnabled: Boolean = true,
    var contextTriggerManager: ContextTriggerDictManager? = null
) {
    private data class CandidateSlot(
        val candidate: EnhancedCandidate,
        val rimeIndex: Int? = null,
        val isDirectCommand: Boolean = false,
        val isContextTrigger: Boolean = false
    )

    var singleCharMode: Boolean = false
        private set

    var codeFriendlyPunctEnabled: Boolean = false
        private set

    var inlineSnippetCandidatesEnabled: Boolean = false
        private set

    var quoteGuideEnabled: Boolean = quoteGuideEnabled
        private set

    var smartAsciiPunctAfterEnglishEnabled: Boolean = true
        private set

    var lastCommitWasAsciiIdentifier: Boolean = false
        private set

    fun setSmartAsciiPunctAfterEnglishEnabled(enabled: Boolean) {
        smartAsciiPunctAfterEnglishEnabled = enabled
        if (!enabled) {
            lastCommitWasAsciiIdentifier = false
        }
    }

    fun clearAsciiIdentifierState() {
        lastCommitWasAsciiIdentifier = false
    }

    fun onFocusChanged() {
        lastCommitWasAsciiIdentifier = false
        clearContextHistory()
    }

    fun shouldEmitHalfWidthPunctAfterAscii(
        ch: Char,
        asciiPunct: Boolean = rimePort.getOption("ascii_punct")
    ): Boolean {
        return !asciiPunct &&
            smartAsciiPunctAfterEnglishEnabled &&
            lastCommitWasAsciiIdentifier &&
            ch in SMART_ASCII_AFTER_ENGLISH_PUNCTS
    }

    val isQuoteGuideActive: Boolean
        get() = quoteGuideMode.isActive

    val isInSlashSnippetMode: Boolean
        get() = isSlashSnippetMode

    var leadingUppercaseTempEnglishEnabled: Boolean = true

    fun setQuoteGuideEnabled(enabled: Boolean) {
        quoteGuideEnabled = enabled
        if (!enabled && quoteGuideMode.isActive) {
            quoteGuideMode.reset()
        }
    }

    fun updateQuoteGuideFullCodeMap(fullCodeMap: Map<String, List<String>>) {
        quoteGuideMode.updateFullCodeMap(fullCodeMap)
    }

    fun refreshQuoteGuideFromReverseLookup(extraTwoBriefMap: Map<String, List<String>> = emptyMap()) {
        quoteGuideMode.updateFullCodeMap(
            QuoteGuideMode.buildFullCodeMapFromReverseLookup(
                reverseLookupMap = directCommandEngine.snapshotReverseLookupMap(),
                extraCodeToWords = extraTwoBriefMap
            )
        )
    }

    fun shouldEnterQuoteGuideOnIdleApostrophe(): Boolean {
        return quoteGuideEnabled && QuoteGuideMode.supportsSchema(profile)
    }

    /**
     * Idle `;` opens the fast-symbol guide on `;`-final double pinyin layouts (Microsoft / Sogou / Ziguang)
     * too; mid-composition `;` keeps flowing to librime as a final. Hosts may switch this off per user setting.
     */
    var semicolonGuideOnFinalKeySchemes: Boolean = true

    /**
     * Explicit entry (mobile key gesture / toolbar) into the `'` 5-in-1 [QuoteGuideMode], independent of
     * the idle `'` key toggle. Never disturbs an active composition: returns [CoordinatorKeyOutcome.PassThrough]
     * while composing so hosts can fall back safely; an idle post-commit suggestion menu is dismissed.
     */
    @JvmOverloads
    fun enterQuoteGuideExplicit(nowMillis: Long = SystemClockProvider.nowMs()): CoordinatorKeyOutcome {
        if (quoteGuideMode.isActive) return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        if (rawBuffer.isNotEmpty() ||
            overlayController.isActive ||
            isSlashSnippetMode ||
            activeExplicitDualLookupCandidates.isNotEmpty()
        ) {
            return CoordinatorKeyOutcome.PassThrough
        }
        activePostCommitCandidates = emptyList()
        if (!quoteGuideMode.hasFullCodeMap() && directCommandEngine.hasReverseLookupLoaded()) {
            refreshQuoteGuideFromReverseLookup()
        }
        quoteGuideMode.enter()
        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
    }

    fun isQuoteGuideNumericOrMath(nextChar: Char? = null): Boolean {
        if (!quoteGuideMode.isActive) return false
        return quoteGuideMode.isNumericOrMathBuffer() ||
            (nextChar != null && quoteGuideMode.wouldBeNumericOrMathAfterChar(nextChar))
    }

    private var snippetClipboardReader: () -> String = { "" }
    private var snippetIncognitoProvider: () -> Boolean = { false }
    private var allowPrefixReplacementProvider: () -> Boolean = { true }

    var recentCommittedContext: String = ""
        private set

    private var lastInternalContextUpdateAtMs: Long = Long.MIN_VALUE

    private var activePostCommitCandidates: List<EnhancedCandidate> = emptyList()
    private var activeExplicitDualLookupCandidates: List<EnhancedCandidate> = emptyList()

    val isPostCommitTriggerMenuActive: Boolean
        get() = activePostCommitCandidates.isNotEmpty()

    val isExplicitDualLookupActive: Boolean
        get() = activeExplicitDualLookupCandidates.isNotEmpty()

    fun setAllowPrefixReplacementProvider(provider: () -> Boolean) {
        allowPrefixReplacementProvider = provider
    }

    fun clearContextHistory() {
        recentCommittedContext = ""
        lastInternalContextUpdateAtMs = Long.MIN_VALUE
        activePostCommitCandidates = emptyList()
        activeExplicitDualLookupCandidates = emptyList()
    }

    fun invalidateInternalContextTimestamp() {
        lastInternalContextUpdateAtMs = Long.MIN_VALUE
    }

    /**
     * Synchronizes live surrounding text before the caret (`cursorBeforeText` from TSF / IMK / Android
     * `InputConnection`) when idle so context-trigger & dual-lookup (`ocul` / `/ul`) rules match both
     * freshly typed text and existing editor text after focus switches or mouse clicks.
     *
     * Guards against asynchronous Chromium / Electron / QQ shadow-buffer lag within 1.2s of an
     * internal IME commit/replace so rapid chained typing (`lpln` -> Space -> `ocul`) always sees
     * the exact newly committed text.
     */
    @JvmOverloads
    fun syncExternalCursorContext(
        cursorBeforeText: String?,
        nowMillis: Long = SystemClockProvider.nowMs()
    ) {
        if (isComposing || cursorBeforeText.isNullOrEmpty()) return
        val sanitized = stripZeroWidthSentinels(cursorBeforeText)
        if (sanitized.isEmpty()) return
        if (recentCommittedContext.isNotEmpty() &&
            lastInternalContextUpdateAtMs != Long.MIN_VALUE &&
            (nowMillis - lastInternalContextUpdateAtMs) in 0L until 1_200L
        ) {
            return
        }
        recentCommittedContext = if (sanitized.length > MAX_RECENT_CONTEXT_CHARS) {
            sanitized.substring(sanitized.length - MAX_RECENT_CONTEXT_CHARS)
        } else {
            sanitized
        }
    }

    @JvmOverloads
    fun onIdleBackspace(
        codeUnits: Int = 1,
        nowMillis: Long = SystemClockProvider.nowMs()
    ) {
        if (!isComposing) {
            deleteRecentContextTail(codeUnits)
            lastInternalContextUpdateAtMs = nowMillis
        }
    }

    @JvmOverloads
    fun onIdleTextPassthrough(
        text: String,
        nowMillis: Long = SystemClockProvider.nowMs()
    ) {
        if (!isComposing && text.isNotEmpty()) {
            appendRecentContext(text)
            lastInternalContextUpdateAtMs = nowMillis
        }
    }

    private fun isDedicatedDualLookupBuffer(code: String): Boolean =
        code == ContextTriggerDictManager.DEFAULT_DUAL_LOOKUP_CODE &&
            contextTriggerManager?.hasRulesForCode(code) == true

    private fun stripZeroWidthSentinels(raw: String): String {
        if (raw.indexOf('\u200B') < 0 && raw.indexOf('\uFEFF') < 0 && raw.indexOf('\u2060') < 0) {
            return raw
        }
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch != '\u200B' && ch != '\uFEFF' && ch != '\u2060') {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    var naturalContinuationEnabled: Boolean = naturalContinuationEnabled
        private set

    var naturalContinuationLimit: Int = naturalContinuationLimit.coerceIn(1, BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS)
        private set

    var orqDateOffsetDays: Int = 0
        set(value) {
            field = value.coerceIn(-MAX_ORQ_OFFSET_DAYS, MAX_ORQ_OFFSET_DAYS)
        }

    var lastCommittedPreview: String = ""
        private set

    private var doubleQuoteOpen: Boolean = false
    private var singleQuoteOpen: Boolean = false

    private var rawBuffer: String = ""
    val currentRawCode: String get() = rawBuffer
    private var activeSplit: SplitResult? = null
    private var activeDirectCandidates: List<EnhancedCandidate> = emptyList()
    private var syntheticRimeCandidatesOverride: List<Pair<String, String>>? = null
    private var rimeClearedByCoordinator: Boolean = false
    private val liveContinuationCache = HashMap<String, List<NaturalContinuation>>(64)
    private var liveSingleCharBaseline: List<List<String>>? = null
    private var isSlashSnippetMode: Boolean = false
    private var slashBuffer: String = ""
    private var slashSnippetEntries: List<SlashSnippetEntry> = emptyList()
    private var rawOrderedSlashSnippets: List<SlashSnippetEntry> = emptyList()
    private var slashSnippetCodePrefixes: Set<String> = emptySet()
    private var slashSnippetStrictPrefixes: Set<String> = emptySet()
    private var extraUserWordsByCode: Map<String, List<String>> = emptyMap()
    private var extraUserWordPrefixes: Set<String> = emptySet()
    private var extraUserWordStrictPrefixes: Set<String> = emptySet()
    private var tempUserWordsByCode: Map<String, List<String>> = emptyMap()
    private var tempUserWordPrefixes: Set<String> = emptySet()
    var userEnglishLexiconStore: UserEnglishLexiconStore? = null
        private set
    private var shadowRuleState: ShadowDictManager.ShadowRuleState =
        shadowDictManager?.loadRules() ?: ShadowDictManager.ShadowRuleState()

    init {
        directCommandEngine.boundSchemaIdProvider = { profile.schemaId }
        directCommandEngine.boundSingleCharModeProvider = { singleCharMode }
        directCommandEngine.boundAllowAlphaDirectProvider = { profile.supportsAlphaDirectCommands }
        directCommandEngine.boundLastCommittedTextProvider = { lastCommittedPreview }
        directCommandEngine.boundIncognitoStateProvider = { runCatching { snippetIncognitoProvider() }.getOrDefault(false) }
        directCommandEngine.boundSupportsWildcardProvider = {
            profile.archetype == SchemaArchetype.FIXED_YINXING ||
                profile.archetype == SchemaArchetype.FIXED_SHAPECODE
        }
        if (applyInitialIsolationOptions) {
            applyProfileIsolationOptions()
        }
    }

    fun updateProfile(newProfile: SchemaProfile) {
        profile = newProfile
        liveContinuationCache.clear()
        liveSingleCharBaseline = null
        reloadShadowRules()
        reset()
        applyProfileIsolationOptions()
    }

    fun setSingleCharModeEnabled(enabled: Boolean) {
        singleCharMode = enabled
    }

    fun setCodeFriendlyPunctEnabled(enabled: Boolean) {
        codeFriendlyPunctEnabled = enabled
    }

    fun setInlineSnippetCandidatesEnabled(enabled: Boolean) {
        inlineSnippetCandidatesEnabled = enabled
    }

    fun setSnippetContextProviders(
        clipboardReader: () -> String,
        incognitoProvider: () -> Boolean
    ) {
        snippetClipboardReader = clipboardReader
        snippetIncognitoProvider = incognitoProvider
    }

    fun setNaturalContinuationEnabled(enabled: Boolean) {
        naturalContinuationEnabled = enabled
    }

    fun setNaturalContinuationLimit(limit: Int) {
        naturalContinuationLimit = limit.coerceIn(1, BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS)
    }

    fun setLiveContinuationWordFrequencyLookup(lookup: ((String) -> Int)?) {
        if (liveContinuationWordFrequencyLookup !== lookup) {
            liveContinuationWordFrequencyLookup = lookup
            liveContinuationCache.clear()
        }
    }

    fun updateProfileOverrides(
        directCommandsEnabled: Boolean? = null,
        reverseSplitEnabled: Boolean? = null,
        autoEncodePhrasesEnabled: Boolean? = null
    ) {
        profile = profile.copy(
            directCommandsEnabled = directCommandsEnabled ?: profile.directCommandsEnabled,
            reverseSplitEnabled = reverseSplitEnabled ?: profile.reverseSplitEnabled,
            autoEncodePhrasesEnabled = autoEncodePhrasesEnabled ?: profile.autoEncodePhrasesEnabled
        )
    }

    fun resetQuoteState() {
        doubleQuoteOpen = false
        singleQuoteOpen = false
    }

    fun updateExtraUserWordsByCode(wordsByCode: Map<String, List<String>>) {
        extraUserWordsByCode = wordsByCode
        if (wordsByCode.isEmpty()) {
            extraUserWordPrefixes = emptySet()
            extraUserWordStrictPrefixes = emptySet()
            return
        }
        val prefixes = HashSet<String>(wordsByCode.size * 2)
        val strictPrefixes = HashSet<String>(wordsByCode.size * 2)
        for ((code, words) in wordsByCode) {
            if (code.isNotEmpty() && words.isNotEmpty()) {
                for (len in 1..code.length) {
                    val sub = code.substring(0, len)
                    prefixes.add(sub)
                    if (len < code.length) {
                        strictPrefixes.add(sub)
                    }
                }
            }
        }
        extraUserWordPrefixes = prefixes
        extraUserWordStrictPrefixes = strictPrefixes
    }

    fun setUserEnglishLexiconStore(store: UserEnglishLexiconStore?) {
        userEnglishLexiconStore = store
        quoteGuideMode.userEnglishLexiconStore = store
    }

    fun updateTempUserWordsByCode(wordsByCode: Map<String, List<String>>) {
        tempUserWordsByCode = wordsByCode
        if (wordsByCode.isEmpty()) {
            tempUserWordPrefixes = emptySet()
            return
        }
        val prefixes = HashSet<String>(wordsByCode.size * 2)
        for ((code, words) in wordsByCode) {
            if (code.isNotEmpty() && words.isNotEmpty()) {
                for (len in 1..code.length) {
                    prefixes.add(code.substring(0, len))
                }
            }
        }
        tempUserWordPrefixes = prefixes
    }

    private fun hasKotlinCodePrefix(codePrefix: String): Boolean {
        if (codePrefix.isEmpty()) return false
        if (codePrefix in extraUserWordPrefixes) return true
        if (codePrefix in tempUserWordPrefixes) return true
        if (inlineSnippetCandidatesEnabled && codePrefix in slashSnippetCodePrefixes) return true
        if (contextTriggerManager?.hasRulesWithCodePrefix(codePrefix) == true) return true
        if (directCommandEngine.hasUserAlphaDirectPrefix(codePrefix, enabled = profile.directCommandsEnabled)) {
            return true
        }
        for (pinnedCode in shadowRuleState.pinnedByCode.keys) {
            if (pinnedCode.startsWith(codePrefix)) return true
        }
        return false
    }

    private fun hasStrictLongerKotlinCodePrefix(codePrefix: String): Boolean {
        if (codePrefix.isEmpty()) return false
        if (codePrefix in extraUserWordStrictPrefixes) return true
        if (inlineSnippetCandidatesEnabled && codePrefix in slashSnippetStrictPrefixes) return true
        for (pinnedCode in shadowRuleState.pinnedByCode.keys) {
            if (pinnedCode.length > codePrefix.length && pinnedCode.startsWith(codePrefix)) return true
        }
        return false
    }

    private fun hasExactInlineSnippet(code: String): Boolean {
        return inlineSnippetCandidatesEnabled &&
            code.isNotEmpty() &&
            slashSnippetEntries.any { it.code == code }
    }

    fun updateSlashSnippets(entries: List<SlashSnippetEntry>) {
        val ordered = ArrayList<SlashSnippetEntry>(entries.size)
        val coded = ArrayList<SlashSnippetEntry>()
        val uncoded = ArrayList<SlashSnippetEntry>()
        val prefixes = HashSet<String>(entries.size * 2)
        val strictPrefixes = HashSet<String>(entries.size * 2)
        for (entry in entries) {
            if (entry.content.isBlank()) continue
            val cleanCode = entry.code.trim().trimStart('/', ';', '；').lowercase(Locale.ROOT)
            val normalized = SlashSnippetEntry(
                code = cleanCode,
                title = entry.title.trim(),
                content = entry.content,
                allowAiSlot = entry.allowAiSlot
            )
            ordered.add(normalized)
            if (cleanCode.isNotEmpty()) {
                coded.add(normalized)
                for (len in 1..cleanCode.length) {
                    val sub = cleanCode.substring(0, len)
                    prefixes.add(sub)
                    if (len < cleanCode.length) {
                        strictPrefixes.add(sub)
                    }
                }
            } else {
                uncoded.add(normalized)
            }
        }
        rawOrderedSlashSnippets = ordered
        slashSnippetEntries = coded + uncoded
        slashSnippetCodePrefixes = prefixes
        slashSnippetStrictPrefixes = strictPrefixes
    }

    private fun isDateOffsetModeActive(): Boolean {
        return (isSlashSnippetMode && slashBuffer == "rq") ||
            (rawBuffer == "orq" && activeDirectCandidates.isNotEmpty() && profile.directCommandsEnabled && profile.supportsAlphaDirectCommands)
    }

    @JvmOverloads
    fun adjustOrqDateOffset(
        deltaDays: Int,
        nowMillis: Long = SystemClockProvider.nowMs()
    ): CoordinatorUiSnapshot {
        if (isSlashSnippetMode && slashBuffer == "rq") {
            orqDateOffsetDays = (orqDateOffsetDays + deltaDays).coerceIn(-MAX_ORQ_OFFSET_DAYS, MAX_ORQ_OFFSET_DAYS)
            return snapshotUi(nowMillis)
        }
        if (rawBuffer != "orq" || !profile.directCommandsEnabled || !profile.supportsAlphaDirectCommands) {
            return snapshotUi(nowMillis)
        }
        orqDateOffsetDays = (orqDateOffsetDays + deltaDays).coerceIn(-MAX_ORQ_OFFSET_DAYS, MAX_ORQ_OFFSET_DAYS)
        activeDirectCandidates = evaluateAlphaDirectWithSnippets(
            code = "orq",
            nowMillis = nowMillis,
            dateOffsetDays = orqDateOffsetDays
        )
        return snapshotUi(nowMillis)
    }

    fun reloadShadowRules() {
        shadowRuleState = shadowDictManager?.loadRules() ?: ShadowDictManager.ShadowRuleState()
    }

    fun currentPinnedWordsForBuffer(): List<String> {
        if (rawBuffer.isEmpty()) return emptyList()
        return shadowRuleState.pinnedByCode[rawBuffer].orEmpty()
    }

    @JvmOverloads
    fun recordCommittedPreview(
        text: String,
        updateAsciiIdentifier: Boolean = true,
        appendToContext: Boolean = true
    ) {
        if (text.isNotEmpty()) {
            lastCommittedPreview = text
            lastCommitWasAsciiIdentifier = if (updateAsciiIdentifier) {
                val tail = text.last()
                tail in 'a'..'z' || tail in 'A'..'Z'
            } else {
                false
            }
            if (appendToContext) {
                appendRecentContext(text)
            }
        }
    }

    private fun appendRecentContext(text: String) {
        if (text.isEmpty()) return
        val combined = recentCommittedContext + text
        recentCommittedContext = if (combined.length > MAX_RECENT_CONTEXT_CHARS) {
            combined.substring(combined.length - MAX_RECENT_CONTEXT_CHARS)
        } else {
            combined
        }
    }

    private fun deleteRecentContextTail(codeUnits: Int) {
        if (codeUnits <= 0 || recentCommittedContext.isEmpty()) return
        val keep = (recentCommittedContext.length - codeUnits).coerceAtLeast(0)
        recentCommittedContext = recentCommittedContext.substring(0, keep)
    }

    private fun recordCommittedAction(
        action: CommitAction,
        fallbackText: String = "",
        nowMillis: Long = SystemClockProvider.nowMs(),
        updateAsciiIdentifier: Boolean = true,
        evaluatePostCommitTriggers: Boolean = true
    ) {
        fun applyStep(step: CommitAction) {
            when (step) {
                is CommitAction.PlainText -> {
                    if (step.text.isNotEmpty()) {
                        recordCommittedPreview(step.text, updateAsciiIdentifier = updateAsciiIdentifier, appendToContext = true)
                    }
                }
                is CommitAction.PairedText -> {
                    val combined = step.left + step.right
                    if (combined.isNotEmpty()) {
                        recordCommittedPreview(combined, updateAsciiIdentifier = false, appendToContext = true)
                    }
                }
                is CommitAction.ReplacePrefix -> {
                    deleteRecentContextTail(step.deleteCodeUnits)
                    applyStep(step.replacement)
                    if (step.logicalFullText.isNotEmpty()) {
                        lastCommittedPreview = step.logicalFullText
                        lastCommitWasAsciiIdentifier = if (updateAsciiIdentifier) {
                            val tail = step.logicalFullText.last()
                            tail in 'a'..'z' || tail in 'A'..'Z'
                        } else {
                            false
                        }
                    }
                }
                CommitAction.UndoLastCommit -> {
                    deleteRecentContextTail(lastCommittedPreview.length)
                }
                CommitAction.RepeatLastCommit -> {
                    if (lastCommittedPreview.isNotEmpty()) {
                        appendRecentContext(lastCommittedPreview)
                    }
                }
                is CommitAction.Composite -> {
                    for (sub in step.steps) {
                        applyStep(sub)
                    }
                }
                else -> {
                    if (fallbackText.isNotEmpty() && isTextRecordableAction(step)) {
                        recordCommittedPreview(fallbackText, updateAsciiIdentifier = updateAsciiIdentifier, appendToContext = true)
                    }
                }
            }
        }
        applyStep(action)
        lastInternalContextUpdateAtMs = nowMillis
        if (evaluatePostCommitTriggers) {
            refreshPostCommitTriggerMenu(nowMillis)
        } else {
            activePostCommitCandidates = emptyList()
        }
    }

    private fun refreshPostCommitTriggerMenu(nowMillis: Long) {
        val mgr = contextTriggerManager
        if (mgr == null || !mgr.hasEmptyCodeRules() || recentCommittedContext.isEmpty()) {
            activePostCommitCandidates = emptyList()
            return
        }
        val matches = matchContextTriggers("", nowMillis)
        activePostCommitCandidates = matches.map { it.candidate }
    }

    private fun matchContextTriggers(
        triggerCode: String,
        nowMillis: Long
    ): List<ContextTriggerCandidateMatch> {
        val mgr = contextTriggerManager ?: return emptyList()
        if (recentCommittedContext.isEmpty()) return emptyList()
        if (triggerCode.isEmpty() && !mgr.hasEmptyCodeRules()) return emptyList()
        if (triggerCode.isNotEmpty() && !mgr.hasRulesForCode(triggerCode)) return emptyList()
        val clip = runCatching { snippetClipboardReader() }.getOrDefault("")
        val incognito = runCatching { snippetIncognitoProvider() }.getOrDefault(false)
        val allowReplace = runCatching { allowPrefixReplacementProvider() }.getOrDefault(true)
        val blocked = shadowRuleState.blockedWords
        return mgr.matchCandidates(
            recentContext = recentCommittedContext,
            triggerCode = triggerCode,
            allowPrefixReplacement = allowReplace,
            nowMillis = nowMillis,
            clipboardText = clip,
            incognito = incognito,
            zoneId = directCommandEngine.zoneId
        ).filter { hit ->
            hit.candidate.commitText !in blocked
        }
    }

    @JvmOverloads
    fun hasMatchingDualLookup(
        targetCode: String = ContextTriggerDictManager.DEFAULT_DUAL_LOOKUP_CODE,
        nowMillis: Long = SystemClockProvider.nowMs()
    ): Boolean {
        val effectiveCode = targetCode.trim().lowercase(Locale.ROOT).ifEmpty {
            ContextTriggerDictManager.DEFAULT_DUAL_LOOKUP_CODE
        }
        return matchContextTriggers(effectiveCode, nowMillis).isNotEmpty()
    }

    /**
     * Triggers PangIME-compatible dual-lookup (`双检`) against [recentCommittedContext] using
     * [targetCode] (defaults to `"ocul"`):
     * - 0 matches -> clean no-op `Consumed`,
     * - 1 unique match -> immediate one-step `Commit` (supporting cyclic solvent switching),
     * - 2+ matches -> opens explicit dual-lookup candidate menu.
     */
    @JvmOverloads
    fun triggerDualLookup(
        targetCode: String = ContextTriggerDictManager.DEFAULT_DUAL_LOOKUP_CODE,
        nowMillis: Long = SystemClockProvider.nowMs()
    ): CoordinatorKeyOutcome {
        reset()
        val effectiveCode = targetCode.trim().lowercase(Locale.ROOT).ifEmpty {
            ContextTriggerDictManager.DEFAULT_DUAL_LOOKUP_CODE
        }
        val matches = matchContextTriggers(effectiveCode, nowMillis)
        if (matches.isEmpty()) {
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if (matches.size == 1) {
            val only = matches[0].candidate
            recordCommittedAction(
                action = only.action,
                fallbackText = only.commitText,
                nowMillis = nowMillis,
                updateAsciiIdentifier = false,
                evaluatePostCommitTriggers = true
            )
            return CoordinatorKeyOutcome.Commit(
                action = only.action,
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
        activeExplicitDualLookupCandidates = matches.map { it.candidate }
        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
    }

    private fun applyProfileIsolationOptions() {
        if (profile.lockNaturalOrder) {
            rimePort.setOption("enable_user_dict", false)
            rimePort.setOption("fixed_candidate_order", true)
            rimePort.setOption("_incognito", true)
        } else {
            rimePort.setOption("enable_user_dict", true)
            rimePort.setOption("fixed_candidate_order", false)
        }
    }

    val isComposing: Boolean
        get() = overlayController.isActive ||
            isSlashSnippetMode ||
            quoteGuideMode.isActive ||
            activeExplicitDualLookupCandidates.isNotEmpty() ||
            activePostCommitCandidates.isNotEmpty() ||
            rawBuffer.isNotEmpty()

    fun reset() {
        overlayController.reset()
        quoteGuideMode.reset()
        rawBuffer = ""
        activeSplit = null
        activeDirectCandidates = emptyList()
        activePostCommitCandidates = emptyList()
        activeExplicitDualLookupCandidates = emptyList()
        syntheticRimeCandidatesOverride = null
        rimeClearedByCoordinator = false
        isSlashSnippetMode = false
        slashBuffer = ""
        orqDateOffsetDays = 0
        rimePort.clearComposition()
    }

    fun onCharKey(ch: Char, nowMillis: Long = SystemClockProvider.nowMs()): CoordinatorKeyOutcome {
        val asciiPunct = rimePort.getOption("ascii_punct")

        // Stage 1: Active OverlaySymbolController priority interception
        if (overlayController.isActive) {
            return handleOverlayStep(
                overlayController.onChar(ch, asciiPunct = asciiPunct, lastCommittedPreview = lastCommittedPreview),
                nowMillis = nowMillis
            )
        }

        // Stage 1b: Active SlashSnippet (`/...`) mode
        if (isSlashSnippetMode) {
            return handleSlashSnippetChar(ch, asciiPunct, nowMillis)
        }

        // Stage 1c: Active Duoduo QuoteGuideMode (`'...`) on fixed-length codetables
        if (quoteGuideMode.isActive) {
            if ((ch == ';' || ch == '；') && quoteGuideMode.buffer.isNotEmpty() && profile.semicolonSelectsSecond) {
                val cands = quoteGuideMode.currentCandidates()
                if (cands.size >= 2) {
                    return selectCandidate(1, nowMillis)
                }
                if (cands.size == 1) {
                    return selectCandidate(0, nowMillis)
                }
            }
            return handleQuoteGuideStep(quoteGuideMode.onChar(ch, asciiPunct = asciiPunct), nowMillis)
        }

        // Stage 1d: Explicit Dual-Lookup menu (`activeExplicitDualLookupCandidates`) or
        // Post-commit auto Dual-Lookup menu (`activePostCommitCandidates`, e.g. `阿莫西林#[胶囊|片]##1#1`)
        if (activeExplicitDualLookupCandidates.isNotEmpty()) {
            if ((ch == ';' || ch == '；') && !profile.isCodeAlphabetChar(';')) {
                val cands = activeExplicitDualLookupCandidates
                if (profile.semicolonSelectsSecond && cands.size >= 2) {
                    return selectCandidate(1, nowMillis)
                }
                if (cands.size == 1) {
                    return selectCandidate(0, nowMillis)
                }
            }
            activeExplicitDualLookupCandidates = emptyList()
        } else if (activePostCommitCandidates.isNotEmpty()) {
            if ((ch == ';' || ch == '；') && !profile.isCodeAlphabetChar(';')) {
                val cands = activePostCommitCandidates
                if (profile.semicolonSelectsSecond && cands.size >= 2) {
                    return selectCandidate(1, nowMillis)
                }
            }
            // Non-blocking dismiss: any normal keystroke (including `;` when only 1 post-commit suggestion
            // is shown so `;i` Undo works immediately!) dismisses the post-commit menu without eating the key.
            activePostCommitCandidates = emptyList()
        }

        // Stage 2: Idle non-code-element guide keys (`;` overlay, `/` snippet guide, or idle `'` quote / QuoteGuideMode)
        if (rawBuffer.isEmpty()) {
            if (shouldEmitHalfWidthPunctAfterAscii(ch, asciiPunct)) {
                val half = ch.toString()
                recordCommittedPreview(half)
                return CoordinatorKeyOutcome.Commit(
                    action = CommitAction.PlainText(half, fromRimeNative = false),
                    ui = snapshotUi(nowMillis),
                    feedToAutoLearn = false
                )
            }
            if (isIdleOverlayGuideTrigger(ch)) {
                overlayController.enter()
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            }
            if (ch == '/' && !profile.isCodeAlphabetChar('/')) {
                isSlashSnippetMode = true
                slashBuffer = ""
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            }
            if (leadingUppercaseTempEnglishEnabled &&
                profile.archetype != SchemaArchetype.SENTENCE_PINYIN &&
                ch in 'A'..'Z' &&
                !profile.isCodeAlphabetChar(ch) &&
                !isSentencePinyinSpecialChar(ch)
            ) {
                quoteGuideMode.enterWithMixedBuffer(ch.toString())
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            }
            if (ch == '\'') {
                if (shouldEnterQuoteGuideOnIdleApostrophe()) {
                    if (!quoteGuideMode.hasFullCodeMap() && directCommandEngine.hasReverseLookupLoaded()) {
                        refreshQuoteGuideFromReverseLookup()
                    }
                    quoteGuideMode.enter()
                    return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
                }
                val punct = mapPunctuation('\'', asciiPunct)
                recordCommittedPreview(punct)
                return CoordinatorKeyOutcome.Commit(
                    action = CommitAction.PlainText(punct),
                    ui = snapshotUi(nowMillis),
                    feedToAutoLearn = false
                )
            }
        }

        // Stage 3: Composing state semicolon secondary select & non-alphabet punctuation top-up
        if (rawBuffer.isNotEmpty() && (ch == ';' || ch == '；') && !profile.isCodeAlphabetChar(';')) {
            val currentCands = snapshotUi(nowMillis).candidates
            if (profile.semicolonSelectsSecond && currentCands.size >= 2) {
                return selectCandidate(1, nowMillis)
            }
            if (currentCands.size == 1) {
                return selectCandidate(0, nowMillis)
            }
        }

        // Mid-composition uppercase letter (`iPhone`, `zCode`) transitions seamlessly into temporary mixed English
        if (leadingUppercaseTempEnglishEnabled &&
            rawBuffer.isNotEmpty() &&
            rawBuffer.all { it in 'a'..'z' } &&
            ch in 'A'..'Z' &&
            !profile.isCodeAlphabetChar(ch) &&
            !isSentencePinyinSpecialChar(ch)
        ) {
            val seed = rawBuffer + ch
            rimePort.clearComposition()
            rawBuffer = ""
            activeSplit = null
            activeDirectCandidates = emptyList()
            syntheticRimeCandidatesOverride = null
            rimeClearedByCoordinator = false
            orqDateOffsetDays = 0
            quoteGuideMode.enterWithMixedBuffer(seed)
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }

        // Non-alphabet punctuation while composing -> push-commit #1 + converted punctuation
        val isCodetableBacktick = ch == '`' && supportsCodetableBacktickWildcard()
        if (!profile.isCodeAlphabetChar(ch) && !isCodetableBacktick && !isSentencePinyinSpecialChar(ch)) {
            if (rawBuffer.isEmpty()) {
                val punct = mapPunctuation(ch, asciiPunct)
                recordCommittedPreview(punct)
                return CoordinatorKeyOutcome.Commit(
                    action = CommitAction.PlainText(punct),
                    ui = snapshotUi(nowMillis),
                    feedToAutoLearn = false
                )
            }
            val frame = if (activeSplit == null && rawBuffer.isNotEmpty()) {
                val overrideCands = syntheticRimeCandidatesOverride
                if (overrideCands != null) {
                    RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer, candidates = overrideCands)
                } else if (rimeClearedByCoordinator) {
                    RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
                } else {
                    rimePort.currentFrame(24)
                }
            } else {
                RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
            }
            val slots = buildCandidateSlots(frame, nowMillis)
            val topSlot = slots.firstOrNull()
            val confirmedPrefix = extractConfirmedPinyinPrefix(frame.preedit)
            val punct = mapPunctuation(ch, asciiPunct)
            val outAction = if (topSlot != null &&
                !profile.lockNaturalOrder &&
                topSlot.rimeIndex != null &&
                !topSlot.isDirectCommand &&
                !topSlot.isContextTrigger &&
                activeSplit == null &&
                !rimeClearedByCoordinator &&
                syntheticRimeCandidatesOverride == null
            ) {
                val committed = if (topSlot.rimeIndex == 0) {
                    rimePort.commitCurrentComposition() ?: (confirmedPrefix + topSlot.candidate.commitText)
                } else {
                    val (selCommit, _) = rimePort.selectCandidate(topSlot.rimeIndex)
                    selCommit ?: rimePort.commitCurrentComposition() ?: (confirmedPrefix + topSlot.candidate.commitText)
                }
                CommitAction.Composite(
                    listOf(
                        CommitAction.PlainText(committed, fromRimeNative = true),
                        CommitAction.PlainText(punct)
                    )
                )
            } else if (topSlot != null) {
                val topAct = if (confirmedPrefix.isNotEmpty() && topSlot.candidate.action is CommitAction.PlainText) {
                    CommitAction.PlainText(
                        confirmedPrefix + (topSlot.candidate.action as CommitAction.PlainText).text,
                        fromRimeNative = false
                    )
                } else {
                    topSlot.candidate.action
                }
                CommitAction.Composite(listOf(topAct, CommitAction.PlainText(punct)))
            } else {
                CommitAction.PlainText(punct)
            }
            reset()
            recordCommittedAction(
                action = outAction,
                fallbackText = punct,
                nowMillis = nowMillis,
                updateAsciiIdentifier = false,
                evaluatePostCommitTriggers = false
            )
            return CoordinatorKeyOutcome.Commit(
                action = outAction,
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = profile.allowAutoLearn
            )
        }

        // Fixed-length 5th-key push-commit (`fifthKeyTopCommit == true`, bypassed for PUSH_TOPUP_CODE like Keytao 6
        // and for imported multi-char user phrases / context triggers whose code exceeds `maxCodeLength`, e.g. `qhkds`, `zsyaqms`)
        if (profile.fifthKeyTopCommit &&
            profile.maxCodeLength > 0 &&
            rawBuffer.length >= profile.maxCodeLength &&
            !isExtendedGuardBuffer(rawBuffer) &&
            !hasKotlinCodePrefix(rawBuffer + ch) &&
            !rawBuffer.contains('`')
        ) {
            val topCand = snapshotUi(nowMillis).candidates.firstOrNull()
            reset()
            if (topCand != null) {
                // Record committed context BEFORE evaluating the 5th character so context-trigger rules
                // immediately see the pushed word from the very first character of the next code!
                recordCommittedAction(
                    action = topCand.action,
                    fallbackText = topCand.commitText,
                    nowMillis = nowMillis,
                    evaluatePostCommitTriggers = false
                )
            }
            val follow = onCharKey(ch, nowMillis)
            if (topCand == null) return follow
            return when (follow) {
                is CoordinatorKeyOutcome.Commit -> CoordinatorKeyOutcome.Commit(
                    action = CommitAction.Composite(listOf(topCand.action, follow.action)),
                    ui = follow.ui,
                    feedToAutoLearn = profile.allowAutoLearn
                )
                is CoordinatorKeyOutcome.Consumed -> CoordinatorKeyOutcome.Commit(
                    action = topCand.action,
                    ui = follow.ui,
                    feedToAutoLearn = profile.allowAutoLearn
                )
                CoordinatorKeyOutcome.PassThrough -> CoordinatorKeyOutcome.Commit(
                    action = topCand.action,
                    ui = snapshotUi(nowMillis),
                    feedToAutoLearn = profile.allowAutoLearn
                )
            }
        }

        if (rawBuffer == "orq") {
            orqDateOffsetDays = 0
        }

        // Stage 4a: Fixed-length codetable wildcard reverse lookup (`FIXED_YINXING` / `FIXED_SHAPECODE`, e.g. `ji\``, `oq\``, `\`bo`)
        val nextCandidateCode = rawBuffer + ch
        if (supportsCodetableBacktickWildcard() && nextCandidateCode.contains('`')) {
            return evaluateXiaoheWildcardBuffer(nextCandidateCode, nowMillis)
        }

        // Stage 4a-2: Rich `v` (full pinyin) / `V` (double pinyin) numeric / RMB / date / active math mode
        if (isPinyinSentenceFeatureSchema() &&
            VModeAndStrokeHelper.isVModeNumericOrExprPrefix(nextCandidateCode, isDoublePinyin = isDoublePinyinSchema())
        ) {
            rawBuffer = nextCandidateCode
            activeSplit = null
            activeDirectCandidates = emptyList()
            syntheticRimeCandidatesOverride = emptyList()
            rimePort.clearComposition()
            rimeClearedByCoordinator = true
            val syntheticFrame = RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, syntheticFrame))
        }

        // Stage 5: Always feed regular code chars to librime non-destructively (no Stage 4b clearComposition!)
        // Direct commands merge alongside librime candidates in buildCandidateSlots() so continuing to type
        // never breaks composition or drops keystrokes.
        val wasClearedInRime = rimeClearedByCoordinator || syntheticRimeCandidatesOverride != null
        if (wasClearedInRime) {
            rimePort.clearComposition()
            for (c in rawBuffer) {
                rimePort.sendChar(c)
            }
        }
        rimeClearedByCoordinator = false
        syntheticRimeCandidatesOverride = null

        val prevRawBuffer = rawBuffer
        val intendedNext = prevRawBuffer + ch
        val contextMatchesForIntended = matchContextTriggers(intendedNext, nowMillis)
        val hasKotlinLayeredWords = contextMatchesForIntended.isNotEmpty() ||
            hasKotlinCodePrefix(intendedNext) ||
            shadowRuleState.pinnedByCode[intendedNext].orEmpty().any {
                it !in shadowRuleState.blockedWords && (!singleCharMode || Utf8Safety.isSingleCharacter(it))
            } || lookupValidExtraUserWords(intendedNext).isNotEmpty()

        val frame = rimePort.sendChar(ch)
        val rimeCommittedWholeCode = frame.rawInput.isEmpty() && !frame.autoCommittedText.isNullOrEmpty()

        val shouldPreserve4CharReverseSplit = frame.autoCommittedText.isNullOrEmpty() &&
            frame.rawInput != intendedNext &&
            prevRawBuffer.length == 3 &&
            intendedNext.length == 4 &&
            profile.reverseSplitEnabled &&
            !isExtendedGuardBuffer(intendedNext) &&
            reverseSplitEngine?.tryReverseSplit(
                code = intendedNext,
                rimeHasCandidates = false,
                profile = profile,
                singleCharMode = singleCharMode,
                directCmdMatched = false
            ) != null

        val workingFrame = if (hasKotlinLayeredWords && frame.rawInput != intendedNext) {
            rimePort.clearComposition()
            rimeClearedByCoordinator = true
            val syntheticCands = if (rimeCommittedWholeCode) {
                listOf(frame.autoCommittedText!! to "")
            } else {
                emptyList()
            }
            syntheticRimeCandidatesOverride = syntheticCands
            RimeDecodeFrame(
                rawInput = intendedNext,
                preedit = intendedNext,
                candidates = syntheticCands
            )
        } else if (shouldPreserve4CharReverseSplit) {
            rimePort.clearComposition()
            rimeClearedByCoordinator = true
            syntheticRimeCandidatesOverride = emptyList()
            RimeDecodeFrame(
                rawInput = intendedNext,
                preedit = intendedNext,
                candidates = emptyList()
            )
        } else if (!frame.autoCommittedText.isNullOrEmpty()) {
            val committed = frame.autoCommittedText
            val directHitForIntended = if (!intendedNext.contains('`')) {
                evaluateAlphaDirectWithSnippets(
                    code = intendedNext,
                    nowMillis = nowMillis,
                    dateOffsetDays = if (intendedNext == "orq") orqDateOffsetDays else 0
                )
            } else {
                emptyList()
            }
            if (directHitForIntended.isNotEmpty() || contextMatchesForIntended.isNotEmpty()) {
                rimePort.clearComposition()
                rimeClearedByCoordinator = true
                val syntheticCands = listOf(committed to "")
                syntheticRimeCandidatesOverride = syntheticCands
                RimeDecodeFrame(
                    rawInput = intendedNext,
                    preedit = intendedNext,
                    candidates = syntheticCands
                )
            } else if (!singleCharMode || Utf8Safety.isSingleCharacter(committed)) {
                rawBuffer = frame.rawInput
                if (rawBuffer != "orq") orqDateOffsetDays = 0
                activeSplit = null
                activeDirectCandidates = if (rawBuffer.isNotEmpty()) {
                    evaluateAlphaDirectWithSnippets(
                        code = rawBuffer,
                        nowMillis = nowMillis,
                        dateOffsetDays = if (rawBuffer == "orq") orqDateOffsetDays else 0
                    )
                } else {
                    emptyList()
                }
                val commitAction = CommitAction.PlainText(committed, fromRimeNative = true)
                recordCommittedAction(
                    action = commitAction,
                    fallbackText = committed,
                    nowMillis = nowMillis,
                    evaluatePostCommitTriggers = rawBuffer.isEmpty()
                )
                return CoordinatorKeyOutcome.Commit(
                    action = commitAction,
                    ui = snapshotUi(nowMillis, frame),
                    feedToAutoLearn = profile.allowAutoLearn
                )
            } else {
                // Single-char mode intercepted multi-char autoCommittedText: mark Rime cleared and preserve rawBuffer
                rimePort.clearComposition()
                rimeClearedByCoordinator = true
                syntheticRimeCandidatesOverride = emptyList()
                RimeDecodeFrame(
                    rawInput = intendedNext,
                    preedit = intendedNext,
                    candidates = emptyList()
                )
            }
        } else {
            frame
        }

        rawBuffer = workingFrame.rawInput.ifEmpty { intendedNext }
        if (rawBuffer != "orq") {
            orqDateOffsetDays = 0
        }

        // Stage 4b (Fallback): DirectCommandEngine + Common Phrase override check (catches `orq`/`ouj`!)
        activeDirectCandidates = evaluateAlphaDirectWithSnippets(
            code = rawBuffer,
            nowMillis = nowMillis,
            dateOffsetDays = if (rawBuffer == "orq") orqDateOffsetDays else 0
        )
        if (activeDirectCandidates.isNotEmpty()) {
            activeSplit = null
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, workingFrame))
        }

        val hasExactRimeMatch = workingFrame.candidates.any { (_, comment) -> !isCompletionComment(comment) }
        val rimeFilteredCandidates = filterRimeCandidates(workingFrame.candidates)
        val validNats = findValidNaturalContinuations(rawBuffer, hasExactRimeMatch)

        // Stage 6: Empty-code 2+(1~2) ReverseSplitEngine fallback (with 6 strict gates & >4-code ok*/os* guard)
        // Never split dedicated dual-lookup code `ocul` into garbage `-双` when dual-lookup rules are loaded!
        val extraUserWords = lookupValidExtraUserWords(rawBuffer)
        val tempUserWords = lookupValidTempUserWords(rawBuffer)
        val activeContextMatches = matchContextTriggers(rawBuffer, nowMillis)
        val isUnmatchedDualLookupCode = isDedicatedDualLookupBuffer(rawBuffer)
        activeSplit = if (validNats.isNotEmpty() ||
            extraUserWords.isNotEmpty() ||
            tempUserWords.isNotEmpty() ||
            hasExactInlineSnippet(rawBuffer) ||
            activeContextMatches.isNotEmpty() ||
            isUnmatchedDualLookupCode
        ) {
            null
        } else {
            reverseSplitEngine?.tryReverseSplit(
                code = rawBuffer,
                rimeHasCandidates = rimeFilteredCandidates.isNotEmpty(),
                profile = profile,
                singleCharMode = singleCharMode,
                directCmdMatched = activeDirectCandidates.isNotEmpty()
            )
        }

        // Auto-commit unique full-length code (4-code exact, 4-code unique context-trigger / `ocul`, or 4-code unique reverse-split)
        if (profile.autoCommitUniqueFull &&
            profile.maxCodeLength > 0 &&
            rawBuffer.length == profile.maxCodeLength &&
            !isExtendedGuardBuffer(rawBuffer) &&
            !hasStrictLongerKotlinCodePrefix(rawBuffer) &&
            !rawBuffer.contains('`') &&
            activeDirectCandidates.isEmpty()
        ) {
            val split = activeSplit
            if (split != null) {
                val splitSlots = buildSplitCandidateSlots(split)
                if (splitSlots.size == 1) {
                    val uniqueText = splitSlots[0].candidate.commitText
                    val splitAct = CommitAction.PlainText(uniqueText, fromRimeNative = false)
                    reset()
                    recordCommittedAction(splitAct, uniqueText, nowMillis)
                    return CoordinatorKeyOutcome.Commit(
                        action = splitAct,
                        ui = snapshotUi(nowMillis),
                        feedToAutoLearn = false // Reverse split NEVER pollutes user_dict or Auto-Learn v2.0
                    )
                }
            } else if (validNats.isEmpty()) {
                val slots = buildRegularCandidateSlots(workingFrame, nowMillis)
                val hasExactOrUserSource =
                    hasExactRimeMatch ||
                        extraUserWords.isNotEmpty() ||
                        currentPinnedWordsForBuffer().isNotEmpty() ||
                        activeContextMatches.isNotEmpty()
                if (slots.size == 1 && hasExactOrUserSource) {
                    val uniqueSlot = slots[0]
                    val uniqueCand = uniqueSlot.candidate
                    reset()
                    recordCommittedAction(
                        action = uniqueCand.action,
                        fallbackText = uniqueCand.commitText,
                        nowMillis = nowMillis,
                        updateAsciiIdentifier = !uniqueSlot.isContextTrigger
                    )
                    return CoordinatorKeyOutcome.Commit(
                        action = uniqueCand.action,
                        ui = snapshotUi(nowMillis),
                        feedToAutoLearn = if (uniqueSlot.isContextTrigger) false else profile.allowAutoLearn
                    )
                }
            }
        }

        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, workingFrame))
    }

    private fun handleSlashSnippetChar(
        ch: Char,
        asciiPunct: Boolean,
        nowMillis: Long
    ): CoordinatorKeyOutcome {
        if (ch == '/' && slashBuffer.isEmpty()) {
            reset()
            recordCommittedPreview("/")
            return CoordinatorKeyOutcome.Commit(
                action = CommitAction.PlainText("/", fromRimeNative = false),
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
        if (slashBuffer == "rq" && (ch == '-' || ch == '=')) {
            val delta = if (ch == '-') -1 else 1
            return CoordinatorKeyOutcome.Consumed(adjustOrqDateOffset(delta, nowMillis))
        }
        if (ch in 'a'..'z' || ch in 'A'..'Z') {
            if (slashBuffer == "rq") {
                orqDateOffsetDays = 0
            }
            slashBuffer += ch.lowercaseChar()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if ((ch == ';' || ch == '；') && slashBuffer.isNotEmpty()) {
            val cands = buildSlashSnippetCandidates(slashBuffer, nowMillis)
            if (profile.semicolonSelectsSecond && cands.size >= 2) {
                return selectCandidate(1, nowMillis)
            }
            if (cands.size == 1) {
                return selectCandidate(0, nowMillis)
            }
        }
        val punct = mapPunctuation(ch, asciiPunct)
        if (slashBuffer.isEmpty()) {
            val out = "/$punct"
            reset()
            recordCommittedPreview(out)
            return CoordinatorKeyOutcome.Commit(
                action = CommitAction.PlainText(out, fromRimeNative = false),
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
        val topCand = buildSlashSnippetCandidates(slashBuffer, nowMillis).firstOrNull()
        reset()
        return if (topCand != null) {
            recordCommittedPreview(topCand.commitText)
            CoordinatorKeyOutcome.Commit(
                action = CommitAction.Composite(listOf(topCand.action, CommitAction.PlainText(punct))),
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        } else {
            recordCommittedPreview(punct)
            CoordinatorKeyOutcome.Commit(
                action = CommitAction.PlainText(punct),
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
    }

    fun onSpace(nowMillis: Long = SystemClockProvider.nowMs()): CoordinatorKeyOutcome {
        if (overlayController.isActive) {
            return handleOverlayStep(
                overlayController.onSpace(lastCommittedPreview, asciiPunct = rimePort.getOption("ascii_punct")),
                nowMillis
            )
        }
        if (isSlashSnippetMode) {
            if (slashBuffer.isEmpty()) {
                reset()
                recordCommittedPreview("/")
                return CoordinatorKeyOutcome.Commit(
                    action = CommitAction.PlainText("/", fromRimeNative = false),
                    ui = snapshotUi(nowMillis),
                    feedToAutoLearn = false
                )
            }
            val cands = buildSlashSnippetCandidates(slashBuffer, nowMillis)
            if (cands.isEmpty()) {
                reset()
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            }
            return selectCandidate(0, nowMillis)
        }
        if (quoteGuideMode.isActive) {
            return handleQuoteGuideStep(quoteGuideMode.onSpace(rimePort.getOption("ascii_punct")), nowMillis)
        }
        if (activeExplicitDualLookupCandidates.isNotEmpty() || activePostCommitCandidates.isNotEmpty()) {
            return selectCandidate(0, nowMillis)
        }
        if (rawBuffer.isEmpty()) return CoordinatorKeyOutcome.PassThrough
        val cands = snapshotUi(nowMillis).candidates
        if (cands.isEmpty()) {
            reset()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        return selectCandidate(0, nowMillis)
    }

    fun onEnter(nowMillis: Long = SystemClockProvider.nowMs()): CoordinatorKeyOutcome {
        if (overlayController.isActive) {
            overlayController.reset()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if (isSlashSnippetMode) {
            val raw = if (slashBuffer.isEmpty()) "/" else "/$slashBuffer"
            reset()
            recordCommittedPreview(raw)
            return CoordinatorKeyOutcome.Commit(
                action = CommitAction.PlainText(raw, fromRimeNative = false),
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
        if (quoteGuideMode.isActive) {
            return handleQuoteGuideStep(quoteGuideMode.onEnter(rimePort.getOption("ascii_punct")), nowMillis)
        }
        if (activeExplicitDualLookupCandidates.isNotEmpty()) {
            reset()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if (activePostCommitCandidates.isNotEmpty()) {
            activePostCommitCandidates = emptyList()
            clearAsciiIdentifierState()
            invalidateInternalContextTimestamp()
            return CoordinatorKeyOutcome.PassThrough
        }
        if (rawBuffer.isEmpty()) {
            clearAsciiIdentifierState()
            return CoordinatorKeyOutcome.PassThrough
        }
        val raw = rawBuffer
        reset()
        recordCommittedPreview(raw)
        return CoordinatorKeyOutcome.Commit(
            action = CommitAction.PlainText(raw, fromRimeNative = false),
            ui = snapshotUi(nowMillis),
            feedToAutoLearn = false
        )
    }

    fun onBackspace(nowMillis: Long = SystemClockProvider.nowMs()): CoordinatorKeyOutcome {
        if (overlayController.isActive) {
            overlayController.onBackspace()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if (isSlashSnippetMode) {
            if (slashBuffer == "rq") {
                orqDateOffsetDays = 0
            }
            if (slashBuffer.isNotEmpty()) {
                slashBuffer = slashBuffer.dropLast(1)
            } else {
                reset()
            }
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if (quoteGuideMode.isActive) {
            return handleQuoteGuideStep(quoteGuideMode.onBackspace(), nowMillis)
        }
        if (activeExplicitDualLookupCandidates.isNotEmpty()) {
            reset()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if (activePostCommitCandidates.isNotEmpty()) {
            activePostCommitCandidates = emptyList()
            clearAsciiIdentifierState()
            deleteRecentContextTail(1)
            lastInternalContextUpdateAtMs = nowMillis
            return CoordinatorKeyOutcome.PassThrough
        }
        if (rawBuffer.isEmpty()) {
            clearAsciiIdentifierState()
            return CoordinatorKeyOutcome.PassThrough
        }
        if (supportsCodetableBacktickWildcard() && rawBuffer.contains('`')) {
            val nextBuf = rawBuffer.dropLast(1)
            if (nextBuf.isEmpty()) {
                reset()
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            }
            if (nextBuf.contains('`')) {
                return evaluateXiaoheWildcardBuffer(nextBuf, nowMillis)
            }
            rawBuffer = nextBuf
            activeDirectCandidates = emptyList()
            syntheticRimeCandidatesOverride = null
            rimeClearedByCoordinator = false
            val replayed = replayBufferIntoRime(nextBuf)
            return finishBackspaceWithFrame(replayed, nowMillis)
        }
        if (rawBuffer == "orq") {
            orqDateOffsetDays = 0
        }
        val frame = if (syntheticRimeCandidatesOverride != null || rimeClearedByCoordinator) {
            syntheticRimeCandidatesOverride = null
            rimeClearedByCoordinator = false
            val nextBuf = rawBuffer.dropLast(1)
            if (nextBuf.isEmpty()) {
                reset()
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            }
            rawBuffer = nextBuf
            activeDirectCandidates = emptyList()
            if (isPinyinSentenceFeatureSchema() &&
                VModeAndStrokeHelper.isVModeNumericOrExprPrefix(nextBuf, isDoublePinyin = isDoublePinyinSchema())
            ) {
                rimeClearedByCoordinator = true
                syntheticRimeCandidatesOverride = emptyList()
                val syntheticFrame = RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, syntheticFrame))
            }
            replayBufferIntoRime(nextBuf)
        } else {
            val backFrame = rimePort.sendBackspace()
            rawBuffer = backFrame.rawInput
            backFrame
        }
        if (rawBuffer.isEmpty()) {
            reset()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        return finishBackspaceWithFrame(frame, nowMillis)
    }

    private fun replayBufferIntoRime(buf: String): RimeDecodeFrame {
        rimePort.clearComposition()
        var replayed = RimeDecodeFrame(rawInput = buf, preedit = buf)
        for (c in buf) {
            replayed = rimePort.sendChar(c)
        }
        return replayed
    }

    private fun evaluateXiaoheWildcardBuffer(
        code: String,
        nowMillis: Long
    ): CoordinatorKeyOutcome {
        rawBuffer = code
        activeSplit = null
        orqDateOffsetDays = 0

        // Tier 1: Exact wildcard reverse-lookup from loaded 4-code single-char dictionary (`\`bo`, `ji\``, `j\`bo`)
        if (directCommandEngine.hasReverseLookupLoaded()) {
            val reverseMatches = directCommandEngine.evaluateWildcardReverseLookup(code)
            if (reverseMatches.isNotEmpty()) {
                activeDirectCandidates = reverseMatches
                rimePort.clearComposition()
                rimeClearedByCoordinator = true
                syntheticRimeCandidatesOverride = null
                val syntheticFrame = RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, syntheticFrame))
            }
        }

        // Tier 2: Native Rime wildcard / reverse_lookup_translator if schema natively handles backtick
        activeDirectCandidates = emptyList()
        syntheticRimeCandidatesOverride = null
        val rimeFrame = replayBufferIntoRime(code)
        if (rimeFrame.candidates.isNotEmpty() && rimeFrame.rawInput == code) {
            rimeClearedByCoordinator = false
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, rimeFrame))
        }

        // Tier 3: Prefix completion fallback when reverseLookupMap is absent (e.g. stripped precompiled flypy.table.bin)
        if (code.endsWith('`')) {
            val prefix = code.dropLastWhile { it == '`' }
            if (prefix.length in 1..3 && prefix.all { it in 'a'..'z' }) {
                rimePort.clearComposition()
                var prefixFrame = RimeDecodeFrame(rawInput = prefix, preedit = prefix)
                for (c in prefix) {
                    prefixFrame = rimePort.sendChar(c)
                }
                val seen = HashSet<String>()
                val derived = ArrayList<EnhancedCandidate>()
                for ((text, comment) in prefixFrame.candidates) {
                    if (Utf8Safety.isSingleCharacter(text) && seen.add(text)) {
                        val suffix = comment.trim().removePrefix("~").trim()
                        val fullHint = if (suffix.isNotEmpty() && suffix.all { it in 'a'..'z' }) {
                            "$prefix$suffix"
                        } else {
                            comment.trim().removePrefix("〔").removeSuffix("〕")
                        }
                        derived.add(
                            EnhancedCandidate(
                                displayText = text,
                                commitText = text,
                                codeHint = fullHint,
                                action = CommitAction.PlainText(text, fromRimeNative = false)
                            )
                        )
                    }
                }
                if (derived.isNotEmpty()) {
                    rimePort.clearComposition()
                    rimeClearedByCoordinator = true
                    syntheticRimeCandidatesOverride = null
                    activeDirectCandidates = derived
                    val syntheticFrame = RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
                    return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, syntheticFrame))
                }
            }
        }

        rimePort.clearComposition()
        rimeClearedByCoordinator = true
        val syntheticFrame = RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, syntheticFrame))
    }

    fun onMoveCursor(
        left: Boolean,
        nowMillis: Long = SystemClockProvider.nowMs()
    ): CoordinatorKeyOutcome {
        if (isDateOffsetModeActive()) {
            return CoordinatorKeyOutcome.Consumed(adjustOrqDateOffset(if (left) -1 else 1, nowMillis))
        }
        if (canDelegateRimePreeditEdit()) {
            val frame = rimePort.moveCursor(left)
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, frame))
        }
        if (!isComposing) {
            clearAsciiIdentifierState()
            return CoordinatorKeyOutcome.PassThrough
        }
        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
    }

    /**
     * Handles `Home` (`0xFF50`), `End` (`0xFF57`), and forward `Delete` (`0xFFFF`) inside an
     * active Rime composition so desktop users can edit long pinyin sentences without retyping.
     */
    fun onEditNavigationKey(
        keysym: Int,
        mask: Int = 0,
        nowMillis: Long = SystemClockProvider.nowMs()
    ): CoordinatorKeyOutcome {
        if (!isComposing) {
            clearAsciiIdentifierState()
            return CoordinatorKeyOutcome.PassThrough
        }
        if (isSlashSnippetMode) {
            if (keysym == XK_DELETE) {
                if (slashBuffer == "rq") {
                    orqDateOffsetDays = 0
                }
                if (slashBuffer.isNotEmpty()) {
                    slashBuffer = slashBuffer.dropLast(1)
                } else {
                    reset()
                }
            }
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        if (canDelegateRimePreeditEdit()) {
            val frame = rimePort.sendEditKey(keysym, mask)
            rawBuffer = frame.rawInput
            if (rawBuffer.isEmpty()) {
                reset()
                return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            }
            return finishBackspaceWithFrame(frame, nowMillis)
        }
        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
    }

    /**
     * Deletes from the current preedit caret to the end of the composition (`Ctrl + K`).
     */
    fun onDeleteToEnd(nowMillis: Long = SystemClockProvider.nowMs()): CoordinatorKeyOutcome {
        if (!isComposing) return CoordinatorKeyOutcome.PassThrough
        if (!canDelegateRimePreeditEdit()) {
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        var frame = rimePort.currentFrame()
        val maxSteps = frame.rawInput.length.coerceIn(1, 64)
        for (step in 0 until maxSteps) {
            val prevRaw = frame.rawInput
            val prevCaret = frame.cursorPos
            val next = rimePort.sendEditKey(XK_DELETE, 0)
            frame = next
            if (next.rawInput.isEmpty() || (next.rawInput == prevRaw && next.cursorPos == prevCaret)) {
                break
            }
        }
        rawBuffer = frame.rawInput
        if (rawBuffer.isEmpty()) {
            reset()
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        return finishBackspaceWithFrame(frame, nowMillis)
    }

    /**
     * Jumps the preedit caret left or right by one syllable boundary (`Ctrl/Alt + Left/Right`).
     */
    fun onJumpSyllable(
        left: Boolean,
        nowMillis: Long = SystemClockProvider.nowMs()
    ): CoordinatorKeyOutcome {
        if (!isComposing) return CoordinatorKeyOutcome.PassThrough
        if (!canDelegateRimePreeditEdit()) {
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
        }
        val before = rimePort.currentFrame()
        val nativeKey = if (left) XK_LEFT else XK_RIGHT
        val nativeAttempt = rimePort.sendEditKey(nativeKey, RIME_SHIFT_MASK)
        if (nativeAttempt.cursorPos != before.cursorPos) {
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, nativeAttempt))
        }
        // Fallback: step character-by-character until crossing a syllable delimiter (` ` or `'`)
        var frame = before
        val maxSteps = frame.preedit.length.coerceIn(1, 32)
        var moved = false
        for (i in 0 until maxSteps) {
            val prevPos = frame.cursorPos
            val next = rimePort.moveCursor(left)
            if (next.cursorPos == prevPos) break
            frame = next
            moved = true
            val p = frame.preedit
            val pos = frame.cursorPos.coerceIn(0, p.length)
            if (left) {
                if (pos == 0 || (pos > 0 && (p[pos - 1] == ' ' || p[pos - 1] == '\''))) break
            } else {
                if (pos >= p.length || (pos < p.length && (p[pos] == ' ' || p[pos] == '\''))) break
            }
        }
        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, if (moved) frame else before))
    }

    /**
     * Replaces the current composition with [newRawCode] (used by `[` / `]` word-to-char picking
     * to preserve unconsumed trailing syllables in a long pinyin sentence).
     */
    fun replaceRawBufferWithReplay(
        newRawCode: String,
        nowMillis: Long = SystemClockProvider.nowMs()
    ): CoordinatorUiSnapshot {
        reset()
        val clean = newRawCode.trim()
        if (clean.isEmpty()) {
            return snapshotUi(nowMillis)
        }
        rawBuffer = clean
        val replayed = replayBufferIntoRime(clean)
        rawBuffer = replayed.rawInput.ifEmpty { clean }
        return snapshotUi(nowMillis, replayed)
    }

    private fun canDelegateRimePreeditEdit(): Boolean {
        return rawBuffer.isNotEmpty() &&
            !overlayController.isActive &&
            !isSlashSnippetMode &&
            activeSplit == null &&
            activeDirectCandidates.isEmpty() &&
            !rimeClearedByCoordinator &&
            syntheticRimeCandidatesOverride == null
    }

    private fun finishBackspaceWithFrame(frame: RimeDecodeFrame, nowMillis: Long): CoordinatorKeyOutcome {
        activeDirectCandidates = evaluateAlphaDirectWithSnippets(
            code = rawBuffer,
            nowMillis = nowMillis,
            dateOffsetDays = if (rawBuffer == "orq") orqDateOffsetDays else 0
        )
        if (activeDirectCandidates.isNotEmpty()) {
            activeSplit = null
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, frame))
        }
        val hasExactRimeMatch = frame.candidates.any { (_, comment) -> !isCompletionComment(comment) }
        val validNats = findValidNaturalContinuations(rawBuffer, hasExactRimeMatch)
        val filtered = filterRimeCandidates(frame.candidates)
        val contextMatchesAfterBs = matchContextTriggers(rawBuffer, nowMillis)
        activeSplit = if (validNats.isNotEmpty() ||
            lookupValidExtraUserWords(rawBuffer).isNotEmpty() ||
            lookupValidTempUserWords(rawBuffer).isNotEmpty() ||
            hasExactInlineSnippet(rawBuffer) ||
            contextMatchesAfterBs.isNotEmpty() ||
            isDedicatedDualLookupBuffer(rawBuffer)
        ) {
            null
        } else {
            reverseSplitEngine?.tryReverseSplit(
                code = rawBuffer,
                rimeHasCandidates = filtered.isNotEmpty(),
                profile = profile,
                singleCharMode = singleCharMode,
                directCmdMatched = activeDirectCandidates.isNotEmpty()
            )
        }
        return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, frame))
    }

    fun onEscape(): CoordinatorKeyOutcome {
        if (!isComposing) return CoordinatorKeyOutcome.PassThrough
        reset()
        return CoordinatorKeyOutcome.Consumed(snapshotUi())
    }

    fun selectCandidate(
        index: Int,
        nowMillis: Long = SystemClockProvider.nowMs(),
        minFrameCandidates: Int = 24
    ): CoordinatorKeyOutcome {
        if (overlayController.isActive) {
            return handleOverlayStep(
                overlayController.onSelectCandidate(
                    index,
                    lastCommittedPreview,
                    asciiPunct = rimePort.getOption("ascii_punct")
                ),
                nowMillis
            )
        }
        if (isSlashSnippetMode) {
            val cands = buildSlashSnippetCandidates(slashBuffer, nowMillis)
            val picked = cands.getOrNull(index) ?: return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            if (picked.action is CommitAction.Command) {
                if (picked.action.commandType == DirectCommandType.TRIGGER_DUAL_LOOKUP) {
                    return triggerDualLookup(picked.action.payload, nowMillis)
                }
                if (picked.action.commandType == DirectCommandType.TOGGLE_SINGLE_CHAR_MODE) {
                    singleCharMode = !singleCharMode
                }
            }
            reset()
            recordCommittedAction(
                action = picked.action,
                fallbackText = picked.commitText,
                nowMillis = nowMillis,
                updateAsciiIdentifier = false
            )
            return CoordinatorKeyOutcome.Commit(
                action = picked.action,
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
        if (quoteGuideMode.isActive) {
            return handleQuoteGuideStep(quoteGuideMode.onSelectCandidate(index), nowMillis)
        }
        if (activeExplicitDualLookupCandidates.isNotEmpty()) {
            val picked = activeExplicitDualLookupCandidates.getOrNull(index)
                ?: return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            reset()
            recordCommittedAction(
                action = picked.action,
                fallbackText = picked.commitText,
                nowMillis = nowMillis,
                updateAsciiIdentifier = false
            )
            return CoordinatorKeyOutcome.Commit(
                action = picked.action,
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
        if (activePostCommitCandidates.isNotEmpty()) {
            val picked = activePostCommitCandidates.getOrNull(index)
                ?: return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            reset()
            recordCommittedAction(
                action = picked.action,
                fallbackText = picked.commitText,
                nowMillis = nowMillis,
                updateAsciiIdentifier = false,
                evaluatePostCommitTriggers = false
            )
            return CoordinatorKeyOutcome.Commit(
                action = picked.action,
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }
        val frame = if (activeSplit == null && rawBuffer.isNotEmpty()) {
            val overrideCands = syntheticRimeCandidatesOverride
            if (overrideCands != null) {
                RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer, candidates = overrideCands)
            } else if (rimeClearedByCoordinator) {
                RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
            } else {
                rimePort.currentFrame(maxOf(index + 16, 24, minFrameCandidates))
            }
        } else {
            RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
        }
        val slots = buildCandidateSlots(frame, nowMillis)
        val ui = snapshotUi(nowMillis, frame)
        val slot = slots.getOrNull(index) ?: return CoordinatorKeyOutcome.Consumed(ui)
        val picked = slot.candidate

        if (picked.action is CommitAction.Command) {
            if (picked.action.commandType == DirectCommandType.TRIGGER_DUAL_LOOKUP) {
                return triggerDualLookup(picked.action.payload, nowMillis)
            }
            if (picked.action.commandType == DirectCommandType.TOGGLE_SINGLE_CHAR_MODE) {
                singleCharMode = !singleCharMode
            }
        }

        // Virtual split, context-trigger, or direct command candidate: commit directly & reset Rime composition (0 userdb write!)
        if (slot.isDirectCommand || slot.isContextTrigger || activeSplit != null) {
            reset()
            recordCommittedAction(
                action = picked.action,
                fallbackText = picked.commitText,
                nowMillis = nowMillis,
                updateAsciiIdentifier = false
            )
            return CoordinatorKeyOutcome.Commit(
                action = picked.action,
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = false
            )
        }

        // Native Rime or virtual/hoisted codetable candidate
        if (profile.lockNaturalOrder || slot.rimeIndex == null) {
            // Bypass `rimeSelectCandidate` learning path when natural order is locked or candidate is virtual!
            val confirmedPrefix = extractConfirmedPinyinPrefix(frame.preedit)
            val resolvedAction = if (confirmedPrefix.isNotEmpty() && picked.action is CommitAction.PlainText) {
                CommitAction.PlainText(
                    confirmedPrefix + picked.action.text,
                    fromRimeNative = false
                )
            } else {
                picked.action
            }
            val resolvedFallback = if (confirmedPrefix.isNotEmpty() && picked.action is CommitAction.PlainText) {
                confirmedPrefix + picked.commitText
            } else {
                picked.commitText
            }
            reset()
            recordCommittedAction(
                action = resolvedAction,
                fallbackText = resolvedFallback,
                nowMillis = nowMillis
            )
            return CoordinatorKeyOutcome.Commit(
                action = resolvedAction,
                ui = snapshotUi(nowMillis),
                feedToAutoLearn = profile.allowAutoLearn
            )
        }

        val (committed, afterFrame) = rimePort.selectCandidate(slot.rimeIndex)
        if (committed == null && afterFrame.rawInput.isNotEmpty()) {
            rawBuffer = afterFrame.rawInput
            return CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis, afterFrame))
        }
        val outText = committed ?: picked.commitText
        val nativeAct = CommitAction.PlainText(outText, fromRimeNative = true)
        reset()
        recordCommittedAction(action = nativeAct, fallbackText = outText, nowMillis = nowMillis)
        return CoordinatorKeyOutcome.Commit(
            action = nativeAct,
            ui = snapshotUi(nowMillis),
            feedToAutoLearn = profile.allowAutoLearn
        )
    }

    fun snapshotUi(
        nowMillis: Long = SystemClockProvider.nowMs(),
        cachedFrame: RimeDecodeFrame? = null,
        maxCandidates: Int = 24
    ): CoordinatorUiSnapshot {
        if (overlayController.isActive) {
            return CoordinatorUiSnapshot(
                isComposing = true,
                rawCode = overlayController.preeditWithGuide,
                preedit = overlayController.preeditWithGuide,
                badge = CoordinatorModeBadge.OVERLAY_SYMBOL,
                candidates = overlayController.currentCandidates(
                    lastCommittedPreview,
                    asciiPunct = rimePort.getOption("ascii_punct")
                )
            )
        }
        if (isSlashSnippetMode) {
            val slashCode = "/$slashBuffer"
            val isSlashRq = slashBuffer == "rq"
            return CoordinatorUiSnapshot(
                isComposing = true,
                rawCode = slashCode,
                preedit = slashCode,
                badge = if (slashBuffer == "fi") CoordinatorModeBadge.REVERSE_LOOKUP else CoordinatorModeBadge.SLASH_SNIPPET,
                candidates = buildSlashSnippetCandidates(slashBuffer, nowMillis),
                isOrqDateActive = isSlashRq,
                orqDateOffsetDays = if (isSlashRq) orqDateOffsetDays else 0
            )
        }
        if (quoteGuideMode.isActive) {
            return CoordinatorUiSnapshot(
                isComposing = true,
                rawCode = quoteGuideMode.preeditWithGuide,
                preedit = quoteGuideMode.preeditWithGuide,
                badge = CoordinatorModeBadge.QUOTE_GUIDE,
                candidates = quoteGuideMode.currentCandidates()
            )
        }
        if (activeExplicitDualLookupCandidates.isNotEmpty()) {
            return CoordinatorUiSnapshot(
                isComposing = true,
                rawCode = "双检",
                preedit = "双检",
                badge = CoordinatorModeBadge.DUAL_LOOKUP,
                candidates = activeExplicitDualLookupCandidates
            )
        }
        if (rawBuffer.isEmpty()) {
            if (activePostCommitCandidates.isNotEmpty()) {
                return CoordinatorUiSnapshot(
                    isComposing = true,
                    rawCode = "",
                    preedit = "",
                    badge = CoordinatorModeBadge.DUAL_LOOKUP,
                    candidates = activePostCommitCandidates
                )
            }
            return CoordinatorUiSnapshot()
        }

        val split = activeSplit
        if (split != null) {
            val splitSlots = buildSplitCandidateSlots(split)
            return CoordinatorUiSnapshot(
                isComposing = true,
                rawCode = rawBuffer,
                preedit = split.preedit,
                badge = if (singleCharMode) CoordinatorModeBadge.SINGLE_CHAR else CoordinatorModeBadge.NONE,
                candidates = splitSlots.map { it.candidate },
                isReverseSplitActive = true
            )
        }

        val frame = cachedFrame ?: syntheticRimeCandidatesOverride?.let { overrideCands ->
            RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer, candidates = overrideCands)
        } ?: if (rimeClearedByCoordinator) {
            RimeDecodeFrame(rawInput = rawBuffer, preedit = rawBuffer)
        } else {
            rimePort.currentFrame(maxCandidates)
        }
        val slots = buildCandidateSlots(frame, nowMillis)
        val hasExactRimeMatch = frame.candidates.any { (_, comment) -> !isCompletionComment(comment) }
        val rimePageReachedCompletions = frame.candidates.any { (_, comment) -> isCompletionComment(comment) }
        val completionsExhaustedOrSuppressed = rimePageReachedCompletions && (
            shouldSuppressFixedLengthCompletions(hasExactRimeMatch) ||
                (naturalContinuationEnabled && !hasExactRimeMatch && slots.size >= naturalContinuationLimit)
            )
        val isOrqActive = rawBuffer == "orq" && activeDirectCandidates.isNotEmpty()
        val badge = when {
            rawBuffer == "ofi" || rawBuffer.contains('`') -> CoordinatorModeBadge.REVERSE_LOOKUP
            isPinyinSentenceFeatureSchema() && rawBuffer.startsWith("uU") -> CoordinatorModeBadge.REVERSE_LOOKUP
            isFullPinyinSymbolSchema() && LOWER_V_SYMBOL_REGEX.matches(rawBuffer) -> CoordinatorModeBadge.OVERLAY_SYMBOL
            isDoublePinyinSchema() && CAPS_V_SYMBOL_REGEX.matches(rawBuffer) -> CoordinatorModeBadge.OVERLAY_SYMBOL
            slots.any { it.isContextTrigger } && rawBuffer == ContextTriggerDictManager.DEFAULT_DUAL_LOOKUP_CODE -> CoordinatorModeBadge.DUAL_LOOKUP
            activeDirectCandidates.isNotEmpty() -> CoordinatorModeBadge.DIRECT_COMMAND
            singleCharMode -> CoordinatorModeBadge.SINGLE_CHAR
            else -> CoordinatorModeBadge.NONE
        }
        val effectivePreedit = frame.preedit.ifEmpty { rawBuffer }
        val effectiveCaretPos = if (frame.preedit.isNotEmpty()) {
            frame.cursorPos.coerceIn(0, effectivePreedit.length)
        } else {
            effectivePreedit.length
        }
        return CoordinatorUiSnapshot(
            isComposing = true,
            rawCode = rawBuffer,
            preedit = effectivePreedit,
            badge = badge,
            candidates = slots.map { it.candidate },
            hasMoreCandidates = frame.hasMore && !completionsExhaustedOrSuppressed,
            isOrqDateActive = isOrqActive,
            orqDateOffsetDays = if (isOrqActive) orqDateOffsetDays else 0,
            caretPos = effectiveCaretPos
        )
    }

    private fun isTextRecordableAction(action: CommitAction): Boolean {
        return action is CommitAction.PlainText ||
            action is CommitAction.PairedText ||
            action is CommitAction.RepeatLastCommit
    }

    private fun buildSlashSnippetCandidates(query: String, nowMillis: Long): List<EnhancedCandidate> {
        val exactSnippets = ArrayList<SlashSnippetEntry>()
        val prefixSnippets = ArrayList<SlashSnippetEntry>()
        if (query.isEmpty()) {
            exactSnippets.addAll(slashSnippetEntries)
        } else {
            for (entry in slashSnippetEntries) {
                if (entry.code.isEmpty()) continue
                if (entry.code == query) {
                    exactSnippets.add(entry)
                } else if (entry.code.startsWith(query)) {
                    prefixSnippets.add(entry)
                }
            }
        }
        val clip = runCatching { snippetClipboardReader() }.getOrDefault("")
        val incognito = runCatching { snippetIncognitoProvider() }.getOrDefault(false)
        val slashDateOffset = if (query == "rq") orqDateOffsetDays else 0
        fun expandSnippetEntry(entry: SlashSnippetEntry, isExactMatch: Boolean): EnhancedCandidate {
            val effectiveOffset = if (isExactMatch && (entry.code == "rq" || entry.code == "orq")) slashDateOffset else 0
            val expanded = SnippetTemplateExpander.expand(
                template = entry.content,
                nowMillis = nowMillis,
                clipboardText = clip,
                incognito = incognito,
                zoneId = directCommandEngine.zoneId,
                lastCommittedText = lastCommittedPreview,
                dateOffsetDays = effectiveOffset
            )
            val singleLine = expanded.text.replace(Regex("\\s+"), " ").trim()
            val isLiveDateTime = isExactMatch &&
                entry.code in LIVE_DATE_TIME_DIRECT_CODES &&
                SnippetTemplateExpander.hasDynamicDateTimePlaceholder(entry.content)
            val previewTitle = if (isLiveDateTime && singleLine.isNotEmpty()) {
                if (singleLine.length > 28) singleLine.take(28) + "…" else singleLine
            } else {
                entry.title.ifBlank {
                    if (singleLine.length > 28) singleLine.take(28) + "…" else singleLine
                }
            }
            val codeHint = if (isLiveDateTime) {
                entry.title.ifBlank { if (entry.code.isNotEmpty()) "/${entry.code}" else "常用" }
            } else {
                if (entry.code.isNotEmpty()) "/${entry.code}" else "常用"
            }
            return EnhancedCandidate(
                displayText = previewTitle,
                commitText = expanded.text,
                codeHint = codeHint,
                action = expanded.toCommitAction()
            )
        }

        val exactSnippetCands = exactSnippets.map { expandSnippetEntry(it, isExactMatch = true) }
        val prefixSnippetCands = prefixSnippets.map { expandSnippetEntry(it, isExactMatch = false) }
        val userCmdCands = directCommandEngine.evaluateSlashUserCommands(
            query = query,
            nowMillis = nowMillis,
            includePrefix = true,
            dateOffsetDays = slashDateOffset
        )

        if (query.isEmpty()) {
            val discoveryMenu = directCommandEngine.buildSlashDiscoveryMenu(
                nowMillis = nowMillis,
                dateOffsetDays = slashDateOffset
            )
            val out = ArrayList<EnhancedCandidate>(
                discoveryMenu.size + exactSnippetCands.size + userCmdCands.size
            )
            val seenTextCommits = HashSet<String>(discoveryMenu.size + exactSnippetCands.size + 4)
            for (cand in discoveryMenu) {
                out.add(cand)
                if (cand.commitText.isNotEmpty() && isTextRecordableAction(cand.action)) {
                    seenTextCommits.add(cand.commitText)
                }
            }
            for (cand in exactSnippetCands) {
                if (cand.commitText.isEmpty() || !isTextRecordableAction(cand.action) || seenTextCommits.add(cand.commitText)) {
                    out.add(cand)
                }
            }
            for (cand in userCmdCands) {
                if (cand.commitText.isEmpty() || !isTextRecordableAction(cand.action) || seenTextCommits.add(cand.commitText)) {
                    out.add(cand)
                }
            }
            return out
        }

        val hasUserMatches = exactSnippetCands.isNotEmpty() || prefixSnippetCands.isNotEmpty() || userCmdCands.isNotEmpty()
        val builtinSlashCands = directCommandEngine.evaluateSlashGlobalBuiltin(
            query = query,
            nowMillis = nowMillis,
            dateOffsetDays = slashDateOffset,
            includePrefixHints = !hasUserMatches
        )

        val out = ArrayList<EnhancedCandidate>(
            exactSnippetCands.size + userCmdCands.size + builtinSlashCands.size + prefixSnippetCands.size
        )
        val seenCommits = HashSet<String>(exactSnippetCands.size + userCmdCands.size + 4)
        for (cand in exactSnippetCands) {
            out.add(cand)
            if (cand.commitText.isNotEmpty()) seenCommits.add(cand.commitText)
        }
        for (cand in userCmdCands) {
            if (cand.commitText.isEmpty() || seenCommits.add(cand.commitText)) {
                out.add(cand)
            }
        }
        for (cand in builtinSlashCands) {
            if (cand.commitText.isEmpty() || seenCommits.add(cand.commitText)) {
                out.add(cand)
            }
        }
        out.addAll(prefixSnippetCands)
        return out
    }

    /**
     * Evaluates alpha direct commands (e.g. `orq`, `ouj`) and prepends any cross-platform Common Phrase
     * (`slashSnippetEntries`) whose short code matches `code` (e.g. `/orq` or `/ouj`) at position #1,
     * passing `dateOffsetDays` so desktop `-`/`=` and Android `[-1天]`/`[+1天]` step custom templates seamlessly.
     */
    private fun evaluateAlphaDirectWithSnippets(
        code: String,
        nowMillis: Long,
        dateOffsetDays: Int
    ): List<EnhancedCandidate> {
        val directCands = directCommandEngine.evaluate(
            code = code,
            nowMillis = nowMillis,
            enabled = profile.directCommandsEnabled,
            dateOffsetDays = dateOffsetDays
        )
        if (directCands.isEmpty() || slashSnippetEntries.isEmpty()) {
            return directCands
        }
        val clean = code.lowercase(Locale.ROOT)
        val matchingSnippets = slashSnippetEntries.filter { it.code == clean }
        if (matchingSnippets.isEmpty()) {
            return directCands
        }
        val clip = runCatching { snippetClipboardReader() }.getOrDefault("")
        val incognito = runCatching { snippetIncognitoProvider() }.getOrDefault(false)
        val out = ArrayList<EnhancedCandidate>(matchingSnippets.size + directCands.size)
        val seenCommits = HashSet<String>(matchingSnippets.size + 4)
        for (entry in matchingSnippets) {
            val expanded = SnippetTemplateExpander.expand(
                template = entry.content,
                nowMillis = nowMillis,
                clipboardText = clip,
                incognito = incognito,
                zoneId = directCommandEngine.zoneId,
                lastCommittedText = lastCommittedPreview,
                dateOffsetDays = if (clean == "orq") dateOffsetDays else 0
            )
            val singleLine = expanded.text.replace(Regex("\\s+"), " ").trim()
            val isLiveDateTime = clean in LIVE_DATE_TIME_DIRECT_CODES &&
                SnippetTemplateExpander.hasDynamicDateTimePlaceholder(entry.content)
            val preview = if (isLiveDateTime && singleLine.isNotEmpty()) {
                if (singleLine.length > 28) singleLine.take(28) + "…" else singleLine
            } else {
                entry.title.ifBlank {
                    if (singleLine.length > 28) singleLine.take(28) + "…" else singleLine
                }
            }
            val hint = if (isLiveDateTime) {
                entry.title.ifBlank { "自定义" }
            } else {
                "常用语"
            }
            val cand = EnhancedCandidate(
                displayText = preview,
                commitText = expanded.text,
                codeHint = hint,
                action = expanded.toCommitAction()
            )
            if (cand.commitText.isEmpty() || seenCommits.add(cand.commitText)) {
                out.add(cand)
            }
        }
        for (cand in directCands) {
            if (cand.commitText.isEmpty() || seenCommits.add(cand.commitText)) {
                out.add(cand)
            }
        }
        return out
    }

    private fun handleQuoteGuideStep(step: QuoteGuideStepResult, nowMillis: Long): CoordinatorKeyOutcome {
        return when (step) {
            QuoteGuideStepResult.Stay -> CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            QuoteGuideStepResult.ExitCancelled -> CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            is QuoteGuideStepResult.CommitAndExit -> {
                val act = step.action
                if (act is CommitAction.PlainText && act.text.isNotEmpty()) {
                    recordCommittedPreview(act.text)
                } else if (act is CommitAction.PairedText) {
                    recordCommittedPreview(act.left + act.right)
                }
                CoordinatorKeyOutcome.Commit(
                    action = act,
                    ui = snapshotUi(nowMillis),
                    feedToAutoLearn = false
                )
            }
        }
    }

    private fun handleOverlayStep(step: OverlayStepResult, nowMillis: Long): CoordinatorKeyOutcome {
        return when (step) {
            OverlayStepResult.StayInOverlay -> CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            OverlayStepResult.CancelledAndExit -> CoordinatorKeyOutcome.Consumed(snapshotUi(nowMillis))
            is OverlayStepResult.CommitAndExit -> {
                val act = step.action
                if (act is CommitAction.Command && act.commandType == DirectCommandType.TRIGGER_DUAL_LOOKUP) {
                    return triggerDualLookup(act.payload, nowMillis)
                }
                val replay = step.replayCharToMainSchema
                recordCommittedAction(
                    action = act,
                    nowMillis = nowMillis,
                    evaluatePostCommitTriggers = replay == null
                )
                if (replay == null) {
                    CoordinatorKeyOutcome.Commit(
                        action = act,
                        ui = snapshotUi(nowMillis),
                        feedToAutoLearn = false
                    )
                } else {
                    val follow = onCharKey(replay, nowMillis)
                    when (follow) {
                        is CoordinatorKeyOutcome.Commit -> CoordinatorKeyOutcome.Commit(
                            action = CommitAction.Composite(listOf(step.action, follow.action)),
                            ui = follow.ui,
                            feedToAutoLearn = follow.feedToAutoLearn
                        )
                        is CoordinatorKeyOutcome.Consumed -> CoordinatorKeyOutcome.Commit(
                            action = step.action,
                            ui = follow.ui,
                            feedToAutoLearn = false
                        )
                        CoordinatorKeyOutcome.PassThrough -> CoordinatorKeyOutcome.Commit(
                            action = step.action,
                            ui = snapshotUi(nowMillis),
                            feedToAutoLearn = false
                        )
                    }
                }
            }
        }
    }

    fun extractConfirmedPinyinPrefix(preedit: String): String {
        if (profile.archetype != SchemaArchetype.SENTENCE_PINYIN || preedit.isEmpty()) return ""
        val sb = StringBuilder()
        var i = 0
        while (i < preedit.length) {
            val cp = preedit.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (cp <= 0x7F) {
                if (!Character.isWhitespace(cp)) break
            } else {
                sb.append(preedit, i, i + charCount)
            }
            i += charCount
        }
        return sb.toString()
    }

    private fun buildCandidateSlots(frame: RimeDecodeFrame, nowMillis: Long): List<CandidateSlot> {
        val split = activeSplit
        if (split != null) {
            return buildSplitCandidateSlots(split)
        }
        val hasPartialPinyinPrefix = extractConfirmedPinyinPrefix(frame.preedit).isNotEmpty()
        val directSlots = activeDirectCandidates.map { CandidateSlot(it, rimeIndex = null, isDirectCommand = true) }
        val regularSlots = buildRegularCandidateSlots(frame, nowMillis)
        val semanticSlots = if (hasPartialPinyinPrefix) {
            emptyList()
        } else {
            buildSemanticSnippetCandidateSlots(
                regularSlots = regularSlots,
                directSlots = directSlots,
                nowMillis = nowMillis
            )
        }
        val injectedAfterTop1 = if (directSlots.isEmpty() && semanticSlots.isEmpty()) {
            emptyList()
        } else {
            directSlots + semanticSlots
        }
        if (injectedAfterTop1.isEmpty()) return regularSlots
        val firstExactIdx = regularSlots.indexOfFirst { !isCompletionComment(it.candidate.codeHint) }
        return if (firstExactIdx >= 0) {
            // Non-destructive merge: preserve exact word at slot #1, place direct commands & semantic snippets at slot #2+
            val merged = ArrayList<CandidateSlot>(regularSlots.size + injectedAfterTop1.size)
            merged.add(regularSlots[firstExactIdx])
            merged.addAll(injectedAfterTop1)
            for (i in regularSlots.indices) {
                if (i != firstExactIdx) merged.add(regularSlots[i])
            }
            merged
        } else {
            // No exact codetable word: direct commands lead at slot #1 (semanticSlots is always empty when firstExactIdx < 0)
            injectedAfterTop1 + regularSlots
        }
    }

    private fun buildSemanticSnippetCandidateSlots(
        regularSlots: List<CandidateSlot>,
        directSlots: List<CandidateSlot>,
        nowMillis: Long
    ): List<CandidateSlot> {
        // Only surface natural-language semantic snippet candidates on phonetic/sentence schemas.
        // Shape-code, yinxing, and push-topup schemas rely on deterministic 4-code unique auto-commit
        // and fixed 2nd/3rd heavy-code slots (explicit `/` shortcuts remain available).
        if (profile.archetype != SchemaArchetype.SENTENCE_PINYIN) {
            return emptyList()
        }
        val sourceEntries = rawOrderedSlashSnippets.ifEmpty { slashSnippetEntries }
        if (singleCharMode || sourceEntries.isEmpty() || regularSlots.isEmpty()) {
            return emptyList()
        }
        if (runCatching { snippetIncognitoProvider() }.getOrDefault(false)) {
            return emptyList()
        }
        val topExactWords = regularSlots.asSequence()
            .filter { !isCompletionComment(it.candidate.codeHint) }
            .take(2)
            .map { it.candidate.commitText }
            .toList()
        if (topExactWords.isEmpty()) return emptyList()

        val rawInputs = sourceEntries.mapIndexed { idx, entry ->
            com.typefree.core.context.RawPersonalSnippetInput(
                id = "slash_$idx",
                title = entry.title,
                shortcutCode = entry.code,
                content = entry.content,
                enabled = true,
                allowAiSlot = entry.allowAiSlot
            )
        }
        val matches = com.typefree.core.context.PersonalContextBus.matchSemanticCandidatesForTopWords(
            topCandidateWords = topExactWords,
            snippets = rawInputs,
            incognito = false,
            nowMillis = nowMillis,
            lastCommittedText = lastCommittedPreview,
            maxResults = 2
        )
        if (matches.isEmpty()) return emptyList()

        val existingTexts = HashSet<String>(regularSlots.size + directSlots.size)
        regularSlots.forEach { existingTexts.add(it.candidate.commitText) }
        directSlots.forEach { existingTexts.add(it.candidate.commitText) }

        val out = ArrayList<CandidateSlot>(matches.size)
        for (m in matches) {
            if (!existingTexts.add(m.expandedText)) continue
            val action = if (m.cursorLeftOffset > 0 && m.cursorLeftOffset <= m.expandedText.length) {
                val splitIdx = m.expandedText.length - m.cursorLeftOffset
                CommitAction.PairedText(
                    left = m.expandedText.substring(0, splitIdx),
                    right = m.expandedText.substring(splitIdx)
                )
            } else {
                CommitAction.PlainText(m.expandedText, fromRimeNative = false)
            }
            val display = if (m.expandedText.contains('\n')) m.displayTitle else m.expandedText
            out.add(
                CandidateSlot(
                    candidate = EnhancedCandidate(
                        displayText = display,
                        commitText = m.expandedText,
                        codeHint = "📋${m.displayTitle}",
                        action = action
                    ),
                    rimeIndex = null,
                    isDirectCommand = true
                )
            )
        }
        return out
    }

    private fun buildSplitCandidateSlots(split: SplitResult): List<CandidateSlot> {
        val blocked = shadowRuleState.blockedWords
        val base = split.candidates
            .filter { it.commitText !in blocked }
            .map { vc ->
                CandidateSlot(
                    candidate = EnhancedCandidate(
                        displayText = vc.displayText,
                        commitText = vc.commitText,
                        action = CommitAction.PlainText(vc.commitText, fromRimeNative = false)
                    ),
                    rimeIndex = null
                )
            }
        return applyShadowPinning(base)
    }

    private fun buildRegularCandidateSlots(frame: RimeDecodeFrame, nowMillis: Long): List<CandidateSlot> {
        val blocked = shadowRuleState.blockedWords
        val suppressPartialRimeForDualLookup = isDedicatedDualLookupBuffer(rawBuffer)
        val rawRime = if (suppressPartialRimeForDualLookup) emptyList() else frame.candidates
        val hasExactRimeMatch = rawRime.any { (_, comment) -> !isCompletionComment(comment) }
        val validNats = if (suppressPartialRimeForDualLookup) emptyList() else findValidNaturalContinuations(rawBuffer, hasExactRimeMatch)

        val slots = ArrayList<CandidateSlot>(rawRime.size + validNats.size)
        val seenWords = HashSet<String>(rawRime.size + validNats.size)

        for (nat in validNats) {
            if (!seenWords.add(nat.word)) continue
            slots.add(
                CandidateSlot(
                    candidate = EnhancedCandidate(
                        displayText = nat.word,
                        commitText = nat.word,
                        codeHint = "~${nat.suffixCode}",
                        action = CommitAction.PlainText(nat.word, fromRimeNative = false)
                    ),
                    rimeIndex = null
                )
            )
        }

        val isSyntheticRimeFrame = syntheticRimeCandidatesOverride != null
        val suppressFixedLengthCompletions = shouldSuppressFixedLengthCompletions(hasExactRimeMatch)
        val capRimeCompletions = naturalContinuationEnabled && !hasExactRimeMatch
        var continuationCount = validNats.size
        rawRime.forEachIndexed { origIdx, (txt, comment) ->
            if (txt in blocked) return@forEachIndexed
            if (singleCharMode && !Utf8Safety.isSingleCharacter(txt)) return@forEachIndexed
            val isComp = isCompletionComment(comment)
            if (suppressFixedLengthCompletions && isComp) {
                return@forEachIndexed
            }
            if (capRimeCompletions && isComp && continuationCount >= naturalContinuationLimit) {
                return@forEachIndexed
            }
            if (!seenWords.add(txt)) return@forEachIndexed
            if (capRimeCompletions && isComp) {
                continuationCount++
            }
            slots.add(
                CandidateSlot(
                    candidate = EnhancedCandidate(
                        displayText = txt,
                        commitText = txt,
                        codeHint = comment,
                        action = CommitAction.PlainText(txt, fromRimeNative = !isSyntheticRimeFrame)
                    ),
                    rimeIndex = if (isSyntheticRimeFrame) null else origIdx
                )
            )
        }

        val hasPartialPinyinPrefix = extractConfirmedPinyinPrefix(frame.preedit).isNotEmpty()
        if (hasPartialPinyinPrefix) {
            return slots
        }

        val extraSlots = ArrayList<CandidateSlot>()
        for (userWord in lookupValidExtraUserWords(rawBuffer)) {
            if (!seenWords.add(userWord)) continue
            extraSlots.add(
                CandidateSlot(
                    candidate = EnhancedCandidate(
                        displayText = userWord,
                        commitText = userWord,
                        codeHint = "",
                        action = CommitAction.PlainText(userWord, fromRimeNative = false)
                    ),
                    rimeIndex = null
                )
            )
        }
        if (extraSlots.isNotEmpty()) {
            if (profile.archetype == SchemaArchetype.SENTENCE_PINYIN) {
                var exactMultiCharPrefix = 0
                for (slot in slots) {
                    val txt = slot.candidate.commitText
                    val isComp = isCompletionComment(slot.candidate.codeHint)
                    if (!isComp && !Utf8Safety.isSingleCharacter(txt)) {
                        exactMultiCharPrefix++
                    } else {
                        break
                    }
                }
                val insertAt = minOf(exactMultiCharPrefix, 2).coerceAtMost(slots.size)
                slots.addAll(insertAt, extraSlots)
            } else {
                slots.addAll(extraSlots)
            }
        }

        // Tail temporary auto-coined phrases (`<schemaId>.temp_phrases.tsv`):
        // Always appended after main & permanent user candidates so 1/2-briefs and top slots are locked.
        for (tempWord in lookupValidTempUserWords(rawBuffer)) {
            if (!seenWords.add(tempWord)) continue
            slots.add(
                CandidateSlot(
                    candidate = EnhancedCandidate(
                        displayText = tempWord,
                        commitText = tempWord,
                        codeHint = "",
                        action = CommitAction.PlainText(tempWord, fromRimeNative = false)
                    ),
                    rimeIndex = null
                )
            )
        }

        // Pinyin / Double-Pinyin ONLY (`SENTENCE_PINYIN`): recall personal learned English vocabulary
        // (e.g. `WorkBuddy`, `TypeFree`, `ZCode`) on >= 3 lowercase letters without touching 4-code shape schemas!
        if (profile.archetype == SchemaArchetype.SENTENCE_PINYIN &&
            rawBuffer.length >= 3 &&
            rawBuffer.all { it in 'a'..'z' } &&
            !runCatching { snippetIncognitoProvider() }.getOrDefault(false)
        ) {
            val personalEn = userEnglishLexiconStore?.suggestWords(
                prefix = rawBuffer,
                limit = 3,
                minPrefixLen = 3
            ).orEmpty()
            if (personalEn.isNotEmpty()) {
                val existingLower = slots.mapTo(HashSet(slots.size * 2)) {
                    it.candidate.commitText.lowercase(Locale.ROOT)
                }
                val enSlots = ArrayList<CandidateSlot>(personalEn.size)
                for (word in personalEn) {
                    // Replace a pure-lowercase Rime melt_eng duplicate if user learned a richer CamelCase form (`TypeFree`)
                    if (word.any { it in 'A'..'Z' }) {
                        val lowerDupIdx = slots.indexOfFirst {
                            it.candidate.commitText != word &&
                                it.candidate.commitText.equals(word, ignoreCase = true)
                        }
                        if (lowerDupIdx >= 0) {
                            slots.removeAt(lowerDupIdx)
                            existingLower.remove(word.lowercase(Locale.ROOT))
                        }
                    }
                    if (!existingLower.add(word.lowercase(Locale.ROOT)) || !seenWords.add(word)) continue
                    enSlots.add(
                        CandidateSlot(
                            candidate = EnhancedCandidate(
                                displayText = word,
                                commitText = word,
                                codeHint = "",
                                action = CommitAction.PlainText(word, fromRimeNative = false)
                            ),
                            rimeIndex = null
                        )
                    )
                }
                if (enSlots.isNotEmpty()) {
                    val insertAt = minOf(1, slots.size)
                    slots.addAll(insertAt, enSlots)
                }
            }
        }

        val dynamicPinyinSlots = buildSentencePinyinDynamicSlots(rawBuffer, nowMillis, blocked, seenWords)
        if (dynamicPinyinSlots.isNotEmpty()) {
            val insertAt = minOf(1, slots.size)
            slots.addAll(insertAt, dynamicPinyinSlots)
        }

        if (inlineSnippetCandidatesEnabled && rawBuffer.length >= 2 && slashSnippetEntries.isNotEmpty()) {
            val clip = runCatching { snippetClipboardReader() }.getOrDefault("")
            val incognito = runCatching { snippetIncognitoProvider() }.getOrDefault(false)
            val inlineSnippets = ArrayList<CandidateSlot>(2)
            for (entry in slashSnippetEntries) {
                if (entry.code.isNotEmpty() && entry.code == rawBuffer) {
                    val expanded = SnippetTemplateExpander.expand(
                        template = entry.content,
                        nowMillis = nowMillis,
                        clipboardText = clip,
                        incognito = incognito,
                        lastCommittedText = lastCommittedPreview
                    )
                    if (expanded.text.isNotEmpty() && expanded.text !in blocked && seenWords.add(expanded.text)) {
                        val preview = entry.title.ifBlank {
                            val singleLine = expanded.text.replace(Regex("\\s+"), " ").trim()
                            if (singleLine.length > 24) singleLine.take(24) + "…" else singleLine
                        }
                        inlineSnippets.add(
                            CandidateSlot(
                                candidate = EnhancedCandidate(
                                    displayText = preview,
                                    commitText = expanded.text,
                                    codeHint = "短语",
                                    action = expanded.toCommitAction()
                                ),
                                rimeIndex = null
                            )
                        )
                    }
                }
            }
            if (inlineSnippets.isNotEmpty()) {
                val insertAt = minOf(1, slots.size)
                slots.addAll(insertAt, inlineSnippets)
            }
        }

        val pinnedSlots = applyShadowPinning(slots)
        return applyContextTriggerOverrides(pinnedSlots, nowMillis)
    }

    private fun applyContextTriggerOverrides(
        base: List<CandidateSlot>,
        nowMillis: Long
    ): List<CandidateSlot> {
        val contextMatches = matchContextTriggers(rawBuffer, nowMillis)
        if (contextMatches.isEmpty()) return base

        val mutable = ArrayList<CandidateSlot>(base.size + contextMatches.size)
        mutable.addAll(base)

        var sameRankOffset = 0
        var lastRank = -1
        for (hit in contextMatches) {
            val cand = hit.candidate
            // Deduplicate existing identical plain-text slot when hoisting an append-mode (`#0`) word like `监测`
            if (!hit.replacePrefix && cand.displayText == cand.commitText) {
                val dupIdx = mutable.indexOfFirst { !it.isContextTrigger && it.candidate.commitText == cand.commitText }
                if (dupIdx >= 0) {
                    mutable.removeAt(dupIdx)
                }
            }
            if (hit.rank == lastRank) {
                sameRankOffset++
            } else {
                lastRank = hit.rank
                sameRankOffset = 0
            }
            val targetIdx = ((hit.rank - 1) + sameRankOffset).coerceIn(0, mutable.size)
            mutable.add(
                targetIdx,
                CandidateSlot(
                    candidate = cand,
                    rimeIndex = null,
                    isDirectCommand = false,
                    isContextTrigger = true
                )
            )
        }
        return mutable
    }

    private fun isPinyinSentenceFeatureSchema(): Boolean =
        profile.archetype == SchemaArchetype.SENTENCE_PINYIN && profile.schemaId != "t9"

    private fun isDoublePinyinSchema(): Boolean =
        profile.archetype == SchemaArchetype.SENTENCE_PINYIN && profile.schemaId.startsWith("double_pinyin")

    private fun isFullPinyinSymbolSchema(): Boolean =
        isPinyinSentenceFeatureSchema() && !isDoublePinyinSchema()

    private fun isSentencePinyinSpecialChar(ch: Char): Boolean {
        if (!isPinyinSentenceFeatureSchema()) return false
        if (ch == '\'' &&
            rawBuffer.isNotEmpty() &&
            rawBuffer.last().isLetter() &&
            !rawBuffer.startsWith("uU") &&
            !rawBuffer.startsWith("v") &&
            !rawBuffer.startsWith("V")
        ) {
            return true
        }
        if ((rawBuffer == "u" && ch == 'U') || (rawBuffer.startsWith("uU") && ch in 'a'..'z')) {
            return true
        }
        if (VModeAndStrokeHelper.isVModeAllowedChar(rawBuffer, ch, isDoublePinyin = isDoublePinyinSchema())) {
            return true
        }
        if (isFullPinyinSymbolSchema()) {
            if (rawBuffer == "v" && (ch in '0'..'9' || ch in 'A'..'Z')) return true
            if (rawBuffer == "v1" && ch == '0') return true
            if (LOWER_V_ALPHA_REGEX.matches(rawBuffer) && (ch in 'a'..'z' || ch in 'A'..'Z')) return true
        }
        if (isDoublePinyinSchema()) {
            if (rawBuffer.isEmpty() && ch == 'V') return true
            if (rawBuffer == "V" && (ch in '0'..'9' || ch in 'a'..'z' || ch in 'A'..'Z')) return true
            if (rawBuffer == "V1" && ch == '0') return true
            if (CAPS_V_ALPHA_REGEX.matches(rawBuffer) && (ch in 'a'..'z' || ch in 'A'..'Z')) return true
        }
        return false
    }

    private fun buildSentencePinyinDynamicSlots(
        code: String,
        nowMillis: Long,
        blockedWords: Set<String>,
        seenWords: MutableSet<String>
    ): List<CandidateSlot> {
        if (!isPinyinSentenceFeatureSchema()) return emptyList()
        if (code != "rq" && code != "date" && code != "sj" && code != "time" &&
            code != "xq" && code != "week" && code != "nl" && code != "lunar"
        ) {
            return emptyList()
        }
        val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), ZoneId.systemDefault())
        val candidates: List<Pair<String, String>> = when (code) {
            "rq", "date" -> listOf(
                zdt.format(PINYIN_ISO_DATE_FMT) to "日期",
                zdt.format(PINYIN_CN_DATE_FMT) to "日期",
                ChineseLunarCalendar.formatGanZhiLunar(zdt.toLocalDate()) to "农历"
            )
            "nl", "lunar" -> listOf(
                ChineseLunarCalendar.formatGanZhiLunar(zdt.toLocalDate()) to "农历"
            )
            "sj", "time" -> listOf(
                zdt.format(PINYIN_HM_FMT) to "时间",
                zdt.format(PINYIN_HMS_FMT) to "时间",
                (nowMillis / 1000L).toString() to "时间戳"
            )
            "xq", "week" -> {
                val wdChar = when (zdt.dayOfWeek.value) {
                    1 -> "一"
                    2 -> "二"
                    3 -> "三"
                    4 -> "四"
                    5 -> "五"
                    6 -> "六"
                    else -> "日"
                }
                listOf(
                    "星期$wdChar" to "星期",
                    "周$wdChar" to "星期"
                )
            }
            else -> emptyList()
        }
        if (candidates.isEmpty()) return emptyList()
        val out = ArrayList<CandidateSlot>(candidates.size)
        for ((text, hint) in candidates) {
            if (text in blockedWords || !seenWords.add(text)) continue
            out.add(
                CandidateSlot(
                    candidate = EnhancedCandidate(
                        displayText = text,
                        commitText = text,
                        codeHint = hint,
                        action = CommitAction.PlainText(text, fromRimeNative = false)
                    ),
                    rimeIndex = null
                )
            )
        }
        return out
    }

    private fun lookupValidExtraUserWords(code: String): List<String> {
        if (code.isEmpty()) return emptyList()
        val blocked = shadowRuleState.blockedWords
        val direct = extraUserWordsByCode[code].orEmpty()
        val normalized = if ('\'' in code || ' ' in code) {
            extraUserWordsByCode[code.replace("'", "").replace(" ", "")].orEmpty()
        } else {
            emptyList()
        }
        return (direct + normalized).distinct().filter { w ->
            w !in blocked && (!singleCharMode || Utf8Safety.isSingleCharacter(w))
        }
    }

    private fun lookupValidTempUserWords(code: String): List<String> {
        if (code.isEmpty()) return emptyList()
        val blocked = shadowRuleState.blockedWords
        val direct = tempUserWordsByCode[code].orEmpty()
        return direct.distinct().filter { w ->
            w !in blocked && (!singleCharMode || Utf8Safety.isSingleCharacter(w))
        }
    }

    private fun applyShadowPinning(base: List<CandidateSlot>): List<CandidateSlot> {
        val blocked = shadowRuleState.blockedWords
        val pinned = shadowRuleState.pinnedByCode[rawBuffer]
            .orEmpty()
            .filter { it !in blocked && (!singleCharMode || Utf8Safety.isSingleCharacter(it)) }
        if (pinned.isEmpty()) return base

        val pinnedSet = pinned.toHashSet()
        val existingByWord = LinkedHashMap<String, CandidateSlot>(base.size)
        val remaining = ArrayList<CandidateSlot>(base.size)
        for (slot in base) {
            val w = slot.candidate.commitText
            if (w in pinnedSet && !existingByWord.containsKey(w)) {
                existingByWord[w] = slot
            } else {
                remaining.add(slot)
            }
        }

        val result = ArrayList<CandidateSlot>(pinned.size + remaining.size)
        for (w in pinned) {
            val promoted = existingByWord[w]
            if (promoted != null) {
                result.add(promoted)
            } else {
                result.add(
                    CandidateSlot(
                        candidate = EnhancedCandidate(
                            displayText = w,
                            commitText = w,
                            codeHint = "置顶",
                            action = CommitAction.PlainText(w, fromRimeNative = false)
                        ),
                        rimeIndex = null
                    )
                )
            }
        }
        result.addAll(remaining)
        return result
    }

    private fun findValidNaturalContinuations(
        buffer: String,
        hasExactRimeMatch: Boolean
    ): List<NaturalContinuation> {
        if (!naturalContinuationEnabled || hasExactRimeMatch) return emptyList()
        if (!isExtendedGuardBuffer(buffer) && buffer.length !in 2..7) return emptyList()
        val staticList = reverseSplitEngine?.index?.lookupNaturalContinuations(
            prefix = buffer,
            limit = BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS
        ).orEmpty()
        val rawList = if (staticList.isNotEmpty()) {
            staticList
        } else {
            probeLiveSingleStepContinuations(buffer)
        }
        if (rawList.isEmpty()) return emptyList()
        val limit = naturalContinuationLimit
        val filtered = ArrayList<NaturalContinuation>(minOf(limit, rawList.size))
        for (nat in rawList) {
            if (nat.word in shadowRuleState.blockedWords) continue
            if (singleCharMode && !Utf8Safety.isSingleCharacter(nat.word)) continue
            filtered.add(nat)
            if (filtered.size >= limit) break
        }
        return filtered
    }

    /**
     * Lazy 26-slot on-demand probing for precompiled binary tables (e.g. official Xiaohe `.table.bin`,
     * Wubi 86, Keytao 6) when a `(maxCodeLength - 1)` prefix is empty: probes `buffer + 'a'..'z'`
     * via the isolated Rime probe session (`< 0.5ms`, zero decompilation) and caches per prefix.
     *
     * When [liveContinuationWordFrequencyLookup] is provided (precompiled binary tables without
     * plain-text `.dict.yaml` line order), ranks the 26-slot candidates stably by descending
     * open-source word frequency (keeping original `'a'..'z'` order for ties / unknown words).
     * Plain-text `.dict.yaml` imports hit [BriefPrefixIndex.lookupNaturalContinuations] above
     * and never enter this path.
     */
    private fun probeLiveSingleStepContinuations(buffer: String): List<NaturalContinuation> {
        if (profile.maxCodeLength < 3) return emptyList()
        if (buffer.length != profile.maxCodeLength - 1) return emptyList()
        if (isExtendedGuardBuffer(buffer) || !buffer.all { it in 'a'..'z' }) return emptyList()
        liveContinuationCache[buffer]?.let { return it }

        val singleBaseline = liveSingleCharBaseline ?: run {
            val singleCodes = ArrayList<String>(26)
            for (ch in 'a'..'z') singleCodes.add(ch.toString())
            rimePort.probeBatchCandidates(singleCodes, maxCount = 2).also {
                if (it.size == 26) liveSingleCharBaseline = it
            }
        }

        val probeCodes = ArrayList<String>(26)
        for (ch in 'a'..'z') {
            probeCodes.add("$buffer$ch")
        }
        val probedSlots = rimePort.probeBatchCandidates(probeCodes, maxCount = 2)
        if (probedSlots.isEmpty()) return emptyList()

        val freqLookup = liveContinuationWordFrequencyLookup
        val scanAllSlots = freqLookup != null
        val found = ArrayList<NaturalContinuation>(if (scanAllSlots) 32 else BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS)
        val seenWords = HashSet<String>(if (scanAllSlots) 32 else BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS)
        for (i in 0 until minOf(26, probedSlots.size)) {
            val suffixChar = ('a' + i)
            val fullCode = probeCodes[i]
            val slotCandidates = probedSlots[i]
            if (slotCandidates.isEmpty()) continue
            // Guard against Rime `auto_clear: max_length` restarting composition on the single suffix char
            val baselineForChar = singleBaseline.getOrNull(i).orEmpty()
            if (baselineForChar.isNotEmpty() && slotCandidates == baselineForChar) continue
            for (word in slotCandidates) {
                if (word.isEmpty() || word.contains('$') || word.contains('{')) continue
                if (word.equals(fullCode, ignoreCase = true) || word.equals(buffer, ignoreCase = true)) continue
                if (!seenWords.add(word)) continue
                found.add(
                    NaturalContinuation(
                        word = word,
                        suffixCode = suffixChar.toString(),
                        fullCode = fullCode
                    )
                )
                if (!scanAllSlots && found.size >= BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS) break
            }
            if (!scanAllSlots && found.size >= BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS) break
        }
        val ranked = if (freqLookup != null && found.size > 1) {
            found.sortedByDescending { freqLookup(it.word) }.take(BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS)
        } else {
            found.take(BriefPrefixIndex.MAX_NATURAL_CONTINUATIONS)
        }
        if (liveContinuationCache.size >= 256) {
            liveContinuationCache.clear()
        }
        liveContinuationCache[buffer] = ranked
        return ranked
    }

    private fun shouldSuppressFixedLengthCompletions(hasExactRimeMatch: Boolean): Boolean {
        val isFixedLengthCodetable = profile.archetype == SchemaArchetype.FIXED_SHAPECODE ||
            profile.archetype == SchemaArchetype.FIXED_YINXING
        if (!isFixedLengthCodetable) return false
        val isExtendedPrefix = profile.archetype == SchemaArchetype.FIXED_YINXING &&
            isExtendedGuardBuffer(rawBuffer)
        if (isExtendedPrefix) return false
        return !naturalContinuationEnabled || hasExactRimeMatch || rawBuffer.length < 2
    }

    private fun isCompletionComment(comment: String): Boolean {
        val c = comment.trim()
        return c.startsWith("~") ||
            c.startsWith("〔~") ||
            c.startsWith("[~") ||
            c.startsWith("(~") ||
            c.startsWith("（~")
    }

    private fun filterRimeCandidates(rawList: List<Pair<String, String>>): List<Pair<String, String>> {
        if (!singleCharMode) return rawList
        return rawList.filter { (text, _) -> Utf8Safety.isSingleCharacter(text) }
    }

    private fun supportsCodetableBacktickWildcard(): Boolean {
        if (profile.archetype == SchemaArchetype.SENTENCE_PINYIN) return false
        val isFixedCodetable = profile.archetype == SchemaArchetype.FIXED_YINXING ||
            profile.archetype == SchemaArchetype.FIXED_SHAPECODE
        return isFixedCodetable && (directCommandEngine.hasReverseLookupLoaded() || profile.schemaId == "flypy")
    }

    /**
     * Whether [ch] opens the `;` fast-symbol overlay right now (empty composition only). Delegates to the
     * shared [SemicolonGuidePolicy] so Android / macOS / Windows hosts gate idle `;` identically, including
     * Microsoft / Sogou / Ziguang double pinyin where `;` is a mid-word final.
     */
    fun isIdleOverlayGuideTrigger(ch: Char): Boolean =
        SemicolonGuidePolicy.shouldEnterGuide(
            profile = profile,
            ch = ch,
            isIdle = rawBuffer.isEmpty() && !overlayController.isActive && !isSlashSnippetMode && !quoteGuideMode.isActive,
            allowSemicolonFinalSchemes = semicolonGuideOnFinalKeySchemes
        )

    private fun isExtendedGuardBuffer(code: String): Boolean {
        if (code.length < 2) return false
        val p2 = code.substring(0, 2)
        if (code.length == 4) {
            val idx = reverseSplitEngine?.index
            if (idx != null) return idx.hasGt4Prefix(code)
        }
        return p2 in profile.gt4GuardPrefixes
    }

    fun isDesktopChineseMappedPunctuation(
        ch: Char,
        asciiPunct: Boolean = rimePort.getOption("ascii_punct")
    ): Boolean = Companion.isDesktopChineseMappedPunctuation(ch, asciiPunct, isComposing, codeFriendlyPunctEnabled)

    private fun mapPunctuation(ch: Char, asciiPunct: Boolean): String {
        if (asciiPunct) return ch.toString()
        if (codeFriendlyPunctEnabled && isCodeFriendlyAsciiPunct(ch)) {
            return ch.toString()
        }
        return when (ch) {
            ',' -> "，"
            '.' -> "。"
            '?' -> "？"
            '!' -> "！"
            ':' -> "："
            ';' -> "；"
            '<' -> "《"
            '>' -> "》"
            '(' -> "（"
            ')' -> "）"
            '[' -> "【"
            ']' -> "】"
            '\\' -> "、"
            '^' -> "……"
            '_' -> "——"
            '$' -> "¥"
            '~' -> "～"
            '|' -> "·"
            '"' -> {
                val out = if (!doubleQuoteOpen) "“" else "”"
                doubleQuoteOpen = !doubleQuoteOpen
                out
            }
            '\'' -> {
                val out = if (!singleQuoteOpen) "‘" else "’"
                singleQuoteOpen = !singleQuoteOpen
                out
            }
            else -> ch.toString()
        }
    }

    companion object {
        val SMART_ASCII_AFTER_ENGLISH_PUNCTS: Set<Char> = setOf('.', '/', '_', ':', '@')
        private val LIVE_DATE_TIME_DIRECT_CODES: Set<String> = setOf("orq", "rq", "ouj", "sj", "nl")
        private const val MAX_ORQ_OFFSET_DAYS = 3650
        private const val MAX_RECENT_CONTEXT_CHARS = 256
        private const val XK_LEFT = 0xFF51
        private const val XK_RIGHT = 0xFF53
        private const val XK_DELETE = 0xFFFF
        private const val RIME_SHIFT_MASK = 1 shl 0
        private val LOWER_V_ALPHA_REGEX = Regex("^v[A-Za-z]+$")
        private val CAPS_V_ALPHA_REGEX = Regex("^V[A-Za-z]+$")
        private val LOWER_V_SYMBOL_REGEX = Regex("^v([0-9]|10|[A-Za-z]+)$")
        private val CAPS_V_SYMBOL_REGEX = Regex("^V([0-9]|10|[A-Za-z]+)?$")
        private val PINYIN_ISO_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
        private val PINYIN_CN_DATE_FMT = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
        private val PINYIN_HM_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
        private val PINYIN_HMS_FMT = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

        @JvmStatic
        fun isCodeFriendlyAsciiPunct(ch: Char): Boolean {
            return ch == '`' || ch == '\\' || ch == '|' || ch == '^' || ch == '_' || ch == '$' || ch == '~'
        }

        @JvmStatic
        @JvmOverloads
        fun isDesktopChineseMappedPunctuation(
            ch: Char,
            asciiPunct: Boolean,
            isComposing: Boolean,
            codeFriendlyPunct: Boolean = false
        ): Boolean {
            if (asciiPunct) return false
            if (codeFriendlyPunct && isCodeFriendlyAsciiPunct(ch)) return false
            return when (ch) {
                ',', '.', '?', '!', ':', ';',
                '<', '>', '(', ')', '[', ']',
                '\\', '^', '_', '$', '~', '|',
                '"' -> true
                '\'' -> !isComposing
                else -> false
            }
        }
    }
}
