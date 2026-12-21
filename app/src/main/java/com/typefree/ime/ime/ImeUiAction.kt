package com.typefree.ime.ime

import com.typefree.ime.data.CandidateFontScale
import com.typefree.ime.data.DoublePinyinLayout
import com.typefree.ime.data.ExpressionTab
import com.typefree.ime.data.InputScheme
import com.typefree.ime.data.KeyboardHeightMode
import com.typefree.ime.data.ToneStyle
import com.typefree.ime.data.VoiceIntentMode

/**
 * Unidirectional UI action bus for TypeFree keyboard panels.
 * Replaces scattered lambda parameters across [KeyboardScreen] and sub-panels.
 */
sealed interface ImeUiAction {
    // Top-level navigation & overlays
    data class SelectTab(val tab: KeyboardTabMode) : ImeUiAction
    data object ToggleToolPanel : ImeUiAction
    data object ToggleToolPanelHeight : ImeUiAction
    data object OpenHelpMeWrite : ImeUiAction
    data object CloseSubPanel : ImeUiAction
    data object DismissSpeakToEdit : ImeUiAction
    data object OpenClipboard : ImeUiAction
    data object CloseClipboard : ImeUiAction
    data class OpenExpressionPanel(val tab: ExpressionTab = ExpressionTab.EMOJI) : ImeUiAction
    data object CloseExpressionPanel : ImeUiAction
    data class SelectExpressionTab(val tab: ExpressionTab) : ImeUiAction
    data class CommitExpressionEmoji(val glyph: String, val baseGlyph: String? = null) : ImeUiAction
    data object ToggleStylePicker : ImeUiAction
    data object OpenStylePickerFromToolPanel : ImeUiAction
    data object TogglePunctuationStrip : ImeUiAction
    data class OpenHostApp(val tabIndex: Int, val subTabIndex: Int? = null) : ImeUiAction

    // Voice recording & Arc Translate
    data object StartVoiceRecording : ImeUiAction
    data object StopVoiceRecording : ImeUiAction
    data object HoldStartInPlaceVoice : ImeUiAction
    data object HoldReleaseInPlaceVoice : ImeUiAction
    data class MicPressDown(val mode: VoiceIntentMode) : ImeUiAction
    data object MicPressUp : ImeUiAction
    data object FinishHandsFree : ImeUiAction
    data object CancelVoiceRecording : ImeUiAction
    data object RetryLastAudio : ImeUiAction
    data object DismissError : ImeUiAction
    data class EnterArcTranslate(val startedFromHandsFree: Boolean) : ImeUiAction
    data class UpdateArcTranslate(val selectedLanguage: String, val cancelHovered: Boolean) : ImeUiAction
    data object ReleaseArcTranslate : ImeUiAction
    data class SelectTranslateLanguage(val language: String) : ImeUiAction

    // Help Me Write & Speak to Edit
    data class SelectQuickEditChip(val chip: QuickEditChip) : ImeUiAction
    data class SelectHelpWritePreset(val preset: HelpWritePromptPreset) : ImeUiAction
    data class RunHelpWriteDraftTransform(val preset: HelpWritePromptPreset) : ImeUiAction
    data object DirectGenerateHelpWrite : ImeUiAction
    data class EnterAiInlineInput(val target: AiInlineInputTarget) : ImeUiAction
    data class ExitAiInlineInput(val clearBuffer: Boolean = false) : ImeUiAction
    data object ClearAiInlineInputBuffer : ImeUiAction
    data object SubmitAiInlineInput : ImeUiAction

    // v3.5.0 Ask AI Card panel actions
    data object OpenAskAiCard : ImeUiAction
    data object ReturnFromAskAiToQwerty : ImeUiAction
    data object RetryAskAiCard : ImeUiAction
    data object DismissAskAiAndClearEditor : ImeUiAction
    data object CopyAskAiAnswer : ImeUiAction
    data object CommitAskAiAnswerToEditor : ImeUiAction

    // Style & Preferences
    data object SelectAutoStyle : ImeUiAction
    data class SelectManualStyle(val style: ToneStyle) : ImeUiAction
    data object ToggleWhisperMode : ImeUiAction
    data object ToggleManualIncognito : ImeUiAction
    data object ToggleAiCompletion : ImeUiAction
    data object ToggleLiveWrite : ImeUiAction
    data object CycleInputScheme : ImeUiAction
    data object ToggleToolPanelScheme : ImeUiAction
    data object ToggleToolPanelDoublePinyinSub : ImeUiAction
    data class SelectInputScheme(val scheme: InputScheme) : ImeUiAction
    data class SelectDoublePinyinLayout(val layout: DoublePinyinLayout) : ImeUiAction
    data class SelectKeyboardHeightLevel(val level: Int) : ImeUiAction
    data class SelectKeyboardHeightMode(val mode: KeyboardHeightMode) : ImeUiAction
    data class SelectKeyboardLiftLevel(val liftLevel: Int) : ImeUiAction
    data class SelectKeyboardBottomLiftDp(val bottomLiftDp: Int) : ImeUiAction
    data class SelectKeyboardSideMarginDp(val sideMarginDp: Int) : ImeUiAction
    data class SelectCandidateFontScale(val scale: CandidateFontScale) : ImeUiAction
    data object ResetKeyboardAdjustments : ImeUiAction
    data object EnterInlineKeyboardResize : ImeUiAction
    data object OpenTopBarAdjust : ImeUiAction
    data class UpdateInlineResizePreview(
        val heightScale: Float,
        val bottomLiftDp: Int,
        val sideMarginDp: Int
    ) : ImeUiAction
    data object ResetInlineKeyboardResizePreview : ImeUiAction
    data object CancelInlineKeyboardResize : ImeUiAction
    data object ConfirmInlineKeyboardResize : ImeUiAction

    // Typing & Editor actions
    data object TriggerUndo : ImeUiAction
    data object ClearInputBox : ImeUiAction
    data class PinCandidate(val word: String) : ImeUiAction
    data class UnpinCandidate(val word: String) : ImeUiAction
    data class BlockCandidate(val word: String) : ImeUiAction
    data object ToggleSingleCharMode : ImeUiAction
    data class TriggerKeyGesture(val binding: KeyGestureBinding) : ImeUiAction
    data object SwipeUpPeriodSlash : ImeUiAction
    data class StepOrqDate(val deltaDays: Int) : ImeUiAction
    data object TogglePhraseRecording : ImeUiAction
    data object AcceptPhraseSuggestion : ImeUiAction
    data object DismissPhraseSuggestion : ImeUiAction
    data class SelectPassiveMath(val result: String) : ImeUiAction
    data class SelectEnglishSuggestion(val word: String) : ImeUiAction
    data class CommitText(val text: String) : ImeUiAction
    data class CommitCommonPhrase(val template: String) : ImeUiAction
    data class CommitQwertyChar(val char: String) : ImeUiAction
    data class CommaOrPeriodKey(val isComma: Boolean) : ImeUiAction
    data object ToggleFlypyLanguageMode : ImeUiAction
    data class SelectFlypyCandidate(val index: Int) : ImeUiAction
    data class SelectT9Syllable(val syllable: String) : ImeUiAction
    data object TapT9Key1Punctuation : ImeUiAction
    data class SelectT9QuickPunctuation(val symbol: String) : ImeUiAction
    data object DismissT9QuickPunctuation : ImeUiAction
    data object DismissInlineAutofill : ImeUiAction
    data class UpdateNumberLayerState(val isNumberLayer: Boolean, val isNineGrid: Boolean) : ImeUiAction
    data class SelectPreferredNineGrid(val preferNineGrid: Boolean) : ImeUiAction
    data class SelectTopBarNineGrid(val wantNineGrid: Boolean) : ImeUiAction
    data object ClearFlypyComposing : ImeUiAction
    data object FlushFlypyComposing : ImeUiAction
    data object ToggleFlypyCandidateSheet : ImeUiAction
    data object RequestMoreCandidates : ImeUiAction
    data class SelectPredictionCandidate(val index: Int) : ImeUiAction
    data class SelectComposingEmoji(val glyph: String) : ImeUiAction
    data class SelectPostCommitEmoji(val glyph: String) : ImeUiAction
    data class SelectAiCompletion(val text: String) : ImeUiAction
    data object DismissPredictions : ImeUiAction
    data class RunEditorShortcut(val action: EditorShortcutAction) : ImeUiAction
    data class InsertPairedSymbol(val left: String, val right: String) : ImeUiAction
    data class CommitSecondarySymbol(val symbol: String) : ImeUiAction
    data class MoveCursorByChars(val delta: Int) : ImeUiAction
    data object InsertSpace : ImeUiAction
    data object Backspace : ImeUiAction
    data class BackspaceRepeat(val repeatTick: Int) : ImeUiAction
    data object EnterOrNewline : ImeUiAction
    data object HideKeyboard : ImeUiAction
    data object SwitchKeyboard : ImeUiAction
    data object ShowImePicker : ImeUiAction

    // Clipboard actions
    data class PasteClipboardText(val text: String) : ImeUiAction
    data object DismissFreshClipboardBanner : ImeUiAction
    data class TogglePinClipboardItem(val id: String) : ImeUiAction
    data class MovePinnedClipboardItem(val id: String, val delta: Int) : ImeUiAction
    data object ToggleClipboardHidePinned : ImeUiAction
    data class UpdateClipboardBottomSymbols(val symbols: List<String>) : ImeUiAction
    data class DeleteClipboardItem(val id: String) : ImeUiAction
    data object ClearUnpinnedClipboard : ImeUiAction
    data object SaveSelectionToClipboard : ImeUiAction
    data object EnableClipboard : ImeUiAction
    data object OpenClipboardSettings : ImeUiAction
    data class OpenPhraseEditorInApp(val phraseId: String? = null) : ImeUiAction
    data class MoveCommonPhrase(val id: String, val delta: Int) : ImeUiAction
    data class DeleteCommonPhrase(val id: String) : ImeUiAction

    // Full-panel Text Edit & TopBar customization actions
    data class ToggleTopBarTool(val toolId: String) : ImeUiAction
    data object ToggleTopBarAiTextLabels : ImeUiAction
    data object ResetTopBarCustomization : ImeUiAction
    data object ToggleToolPanelTextEdit : ImeUiAction
    data class ExecuteTextEdit(val command: TextEditPanelCommand) : ImeUiAction
}

enum class TextEditPanelCommand {
    MOVE_LEFT,
    MOVE_RIGHT,
    MOVE_UP,
    MOVE_DOWN,
    TOGGLE_SELECT_LOCK,
    SELECT_ALL,
    CUT,
    COPY,
    PASTE,
    LINE_START,
    LINE_END,
    UNDO,
    BACKSPACE,
    CLEAR_ALL
}
