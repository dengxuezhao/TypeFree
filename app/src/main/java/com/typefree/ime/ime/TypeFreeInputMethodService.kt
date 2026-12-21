package com.typefree.ime.ime

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.ime.TypeFreeApp
import com.typefree.ime.audio.WavAudioRecorder
import com.typefree.ime.data.AppRepository
import com.typefree.ime.data.CandidateFontScale
import com.typefree.ime.data.DoublePinyinLayout
import com.typefree.ime.data.ExpressionTab
import com.typefree.ime.i18n.AppStrings
import com.typefree.ime.data.HistoryRetention
import com.typefree.ime.data.InputScheme
import com.typefree.ime.data.KeyboardHeightMode
import com.typefree.ime.data.ThemePreference
import com.typefree.ime.data.ToneStyle
import com.typefree.ime.data.VoiceIntentMode
import com.typefree.ime.data.stats.SchemeStatsKeys
import com.typefree.ime.diagnostics.ImeDiagnosticLogger
import com.typefree.core.ime.coordinator.DirectCommandType
import com.typefree.core.ime.enhancer.UserEnglishLexiconStore
import com.typefree.ime.commit.AiInlineBufferBatchConnection
import com.typefree.ime.commit.AndroidCommitExecutor
import com.typefree.ime.commit.EditorBatchConnection
import com.typefree.ime.commit.RealInputConnectionAdapter
import com.typefree.ime.ime.autofill.InlineAutofillController
import com.typefree.ime.ime.engine.CodetableEnhancedInputEngine
import com.typefree.ime.ime.engine.RimeDeploymentState
import com.typefree.ime.network.AiPipelineEngine
import com.typefree.ime.ui.AppDestinations
import com.typefree.ime.ui.theme.LocalTypeFreeKeyboardPalette
import com.typefree.ime.ui.theme.TypeFreeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class TypeFreeInputMethodService : ComposeInputMethodService(), ImeHostCallbacks {

    override val repository: AppRepository
        get() = TypeFreeApp.instance.repository

    override val aiEngine: AiPipelineEngine
        get() = TypeFreeApp.instance.aiEngine

    private lateinit var audioRecorder: WavAudioRecorder
    private lateinit var keyFeedbackController: KeyFeedbackController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override val scope: CoroutineScope
        get() = serviceScope

    private var autoLearnToastJob: Job? = null
    private var quickToastJob: Job? = null
    private var freshClipBannerJob: Job? = null
    private var clipboardSyncJob: Job? = null

    private var clipboardManager: ClipboardManager? = null
    @Volatile
    private var lastObservedSystemClip: String? = null
    private val primaryClipListener = ClipboardManager.OnPrimaryClipChangedListener {
        syncSystemClipboardIfNeeded(allowFreshBanner = true)
    }

    private val undoStack = ArrayDeque<UndoSnapshot>()
    private var androidCommitExecutor: AndroidCommitExecutor? = null
    private val aiInlineBatchConnection: AiInlineBufferBatchConnection by lazy {
        AiInlineBufferBatchConnection(
            stateFlow = _imeState,
            onReadClipboard = ::readSystemClipboardText,
            onWriteClipboard = ::copyTextToClipboard
        )
    }

    private fun resolveActiveBatchConnection(): EditorBatchConnection? {
        if (_imeState.value.isAiInlineInputActive) {
            return aiInlineBatchConnection
        }
        return currentInputConnection()?.let(::RealInputConnectionAdapter)
    }
    private var userEnglishLexiconStore: UserEnglishLexiconStore? = null
    private var currentEditorFieldId: Int = 0
    private var lastEditorTextSyncMs: Long = 0L

    // Auto-Learned Dictionary (`Auto-added`) tracking state
    private var lastDictatedFullText: String? = null
    private var lastDictatedAtMs: Long = 0L
    private var hasManualEditSinceDictation: Boolean = false

    private val _imeState = MutableStateFlow(ImeUiState())
    override val stateFlow: MutableStateFlow<ImeUiState>
        get() = _imeState
    val imeState = _imeState.asStateFlow()

    val inlineAutofillController = InlineAutofillController()
    val typingController = TypingController(host = this)
    private val textEditPanelController = TextEditPanelController()
    private var textEditOpenedDirectlyFromTopBar: Boolean = false
    val voiceController = VoiceController(
        host = this,
        audioRecorderProvider = { audioRecorder },
        onExternalCommitToEngine = { text -> typingController.recordExternalCommit(text) },
        onResetComposing = { typingController.resetComposing() }
    )

    override fun onCreate() {
        super.onCreate()
        audioRecorder = WavAudioRecorder(this)
        keyFeedbackController = KeyFeedbackController(this) { repository.settings.value }
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        runCatching {
            clipboardManager?.addPrimaryClipChangedListener(primaryClipListener)
        }
        syncSystemClipboardIfNeeded(allowFreshBanner = false)
        val initialSettings = repository.settings.value
        val initialMode = ImeLogic.resolveInitialKeyboardMode(
            settings = initialSettings,
            isPasswordField = false
        )
        _imeState.update {
            it.copy(
                tabMode = initialMode.tabMode,
                isFlypyChineseMode = initialMode.isFlypyChineseMode,
                activeInputScheme = initialSettings.inputScheme,
                activeHeightLevel = initialSettings.keyboardHeightLevel,
                activeHeightMode = initialSettings.keyboardHeightMode,
                activeLiftLevel = initialSettings.keyboardLiftLevel,
                activeBottomLiftDp = initialSettings.resolvedBottomLiftDp(),
                activeCandidateFontScale = initialSettings.candidateFontScale
            )
        }
        serviceScope.launch {
            inlineAutofillController.state.collect { autofillState ->
                _imeState.update { it.copy(inlineAutofillState = autofillState) }
            }
        }
        TypeFreeApp.instance.ensureFlypyDictionaryLoaded()
        typingController.rimeInputEngine = TypeFreeApp.instance.rimeInputEngine
        typingController.enhancedSchemePredicate = { scheme ->
            TypeFreeApp.instance.rimeDataManager.isSchemeHandledByEnhancedEngine(scheme)
        }
        typingController.onUndoRequested = { performUndo() }
        typingController.onSubmitAiInlineInput = { voiceController.submitAiInlineInput() }
        typingController.onHideKeyboardRequested = { hideKeyboardSelf() }
        typingController.reverseLookupMapProvider = {
            TypeFreeApp.instance.rimeDataManager.activeReverseLookupMap
        }
        typingController.onSaveUserPhrase = { word, code ->
            saveUserPhraseAsync(word, code)
        }
        typingController.isRimeReady = TypeFreeApp.instance.rimeDataManager.isReady
        ensureUserEnglishLexiconStore()
        bindCodetableEnhancedEngineIfAvailable()
        TypeFreeApp.instance.ensureRimeDeployed()
        serviceScope.launch {
            TypeFreeApp.instance.flypyDictionary.collect { dict ->
                if (dict.isLoaded) {
                    typingController.updateFlypyDictionary(dict)
                }
            }
        }
        serviceScope.launch(Dispatchers.IO) {
            runCatching {
                typingController.staticPredictor.loadFromContextIfAvailable(applicationContext)
            }
            runCatching {
                typingController.emojiSuggestionEngine.loadFromContextIfAvailable(applicationContext)
            }
        }
        serviceScope.launch {
            TypeFreeApp.instance.rimeDataManager.deploymentState.collect { deployState ->
                val dm = TypeFreeApp.instance.rimeDataManager
                val ready = deployState is RimeDeploymentState.Ready
                val operational = ready || dm.isReady
                typingController.isRimeReady = operational
                if (ready) {
                    val curSettings = repository.settings.value
                    val activeScheme = curSettings.inputScheme
                    if (dm.isSchemeHandledByEnhancedEngine(activeScheme)) {
                        dm.activateEnhancedSchemeSync(activeScheme)
                    }
                    ensureUserEnglishLexiconStore()
        bindCodetableEnhancedEngineIfAvailable()
                    if (!dm.isSchemeHandledByEnhancedEngine(activeScheme)) {
                        TypeFreeApp.instance.rimeInputEngine.setInputScheme(activeScheme, curSettings.doublePinyinLayout)
                    }
                    typingController.setFixedCandidateOrder(curSettings.fixedCandidateOrder)
                    typingController.setIncognitoMode(_imeState.value.isIncognitoMode)
                    serviceScope.launch(Dispatchers.IO) {
                        runCatching {
                            typingController.staticPredictor.reloadFromRimeSharedDir(dm.sharedDir)
                        }
                    }
                } else if (deployState is RimeDeploymentState.Error && operational) {
                    val curSettings = repository.settings.value
                    val activeScheme = curSettings.inputScheme
                    if (!dm.isSchemeHandledByEnhancedEngine(activeScheme)) {
                        TypeFreeApp.instance.rimeInputEngine.setInputScheme(activeScheme, curSettings.doublePinyinLayout)
                    }
                }
                _imeState.update { prev ->
                    prev.copy(
                        isRimeDeploying = prev.activeInputScheme.usesRime && !operational,
                        codetableEnhancerActive = typingController.activeEngine is CodetableEnhancedInputEngine,
                        singleCharModeEnabled = typingController.codetableEnhancedEngine?.singleCharModeEnabled ?: false,
                        pinnedWordsForCurrentCode = typingController.codetableEnhancedEngine?.currentPinnedWordsForBuffer().orEmpty()
                    )
                }
                ImeDiagnosticLogger.updateRuntimeState(
                    mapOf(
                        "rimeDeployState" to deployState::class.java.simpleName,
                        "rimeReady" to operational.toString(),
                        "rimeSchema" to dm.rimeBridge.activeSchemaId.ifBlank { "none" },
                        "rimeWords" to dm.rimeBridge.wordCount.toString()
                    )
                )
                if (ready && typingController.isComposing) {
                    typingController.syncEngineStateToUi()
                }
            }
        }
        serviceScope.launch {
            var lastVersion = TypeFreeApp.instance.rimeDataManager.metadataVersion.value
            TypeFreeApp.instance.rimeDataManager.metadataVersion.collect { version ->
                if (version != lastVersion) {
                    lastVersion = version
                    val dm = TypeFreeApp.instance.rimeDataManager
                    ensureUserEnglishLexiconStore()
                    bindCodetableEnhancedEngineIfAvailable()
                    typingController.codetableEnhancedEngine?.let { eng ->
                        eng.reloadUserDictWordsCache()
                        eng.reloadShadowRules()
                        eng.reloadContextTriggers()
                        applyCodetableV362Settings(eng, repository.settings.value)
                    }
                    syncCodetableUiFlags()
                    serviceScope.launch(Dispatchers.IO) {
                        runCatching {
                            userEnglishLexiconStore?.reloadFromDisk()
                            typingController.staticPredictor.reloadFromRimeSharedDir(dm.sharedDir)
                        }
                    }
                }
            }
        }
        serviceScope.launch {
            var lastFlypySetting: Boolean? = null
            var lastScheme = initialSettings.inputScheme
            var lastDoublePinyinLayout = initialSettings.doublePinyinLayout
            repository.settings.collect { currentSettings ->
                val dm = TypeFreeApp.instance.rimeDataManager
                val schemeChanged = lastScheme != currentSettings.inputScheme
                val dpLayoutChanged = lastDoublePinyinLayout != currentSettings.doublePinyinLayout
                if (dpLayoutChanged && currentSettings.inputScheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY) {
                    serviceScope.launch(Dispatchers.IO) {
                        runCatching {
                            TypeFreeApp.instance.rimeInputEngine.setInputScheme(
                                currentSettings.inputScheme,
                                currentSettings.doublePinyinLayout
                            )
                        }
                    }
                } else {
                    TypeFreeApp.instance.rimeInputEngine.setInputScheme(
                        currentSettings.inputScheme,
                        currentSettings.doublePinyinLayout
                    )
                }
                if (dm.isReady && dm.isSchemeHandledByEnhancedEngine(currentSettings.inputScheme)) {
                    val expectedSchemaId = if (currentSettings.inputScheme == InputScheme.FLYPY_TABLE) {
                        "flypy"
                    } else {
                        dm.resolveCustomSchemaId()
                    }
                    val needsActivation = schemeChanged ||
                        typingController.codetableEnhancedEngine == null ||
                        dm.rimeBridge.activeSchemaId != expectedSchemaId ||
                        typingController.codetableEnhancedEngine?.activeProfile?.schemaId != expectedSchemaId
                    if (needsActivation) {
                        dm.activateEnhancedSchemeSync(currentSettings.inputScheme)
                        bindCodetableEnhancedEngineIfAvailable()
                    }
                }
                typingController.updateSnippets(currentSettings.snippets)
                typingController.setFixedCandidateOrder(currentSettings.fixedCandidateOrder)
                typingController.personalEnglishAutoLearnEnabled = currentSettings.personalEnglishAutoLearnEnabled
                TypeFreeApp.instance.rimeInputEngine.personalEnglishAutoLearnEnabled = currentSettings.personalEnglishAutoLearnEnabled
                TypeFreeApp.instance.rimeInputEngine.inlineSnippetCandidatesEnabled = currentSettings.inlineSnippetCandidatesEnabled
                typingController.codetableEnhancedEngine?.let { eng ->
                    applyCodetableV362Settings(eng, currentSettings)
                }
                if (schemeChanged || dpLayoutChanged) {
                    lastScheme = currentSettings.inputScheme
                    lastDoublePinyinLayout = currentSettings.doublePinyinLayout
                    typingController.resetComposing()
                }
                val nextIncognito = ImeLogic.isIncognitoImeOptions(
                    imeOptions = _imeState.value.currentImeOptions,
                    inputType = _imeState.value.currentInputType,
                    manualIncognitoMode = currentSettings.manualIncognitoMode
                )
                typingController.setIncognitoMode(nextIncognito)
                _imeState.update {
                    it.copy(
                        activeInputScheme = currentSettings.inputScheme,
                        codetableEnhancerActive = typingController.activeEngine is CodetableEnhancedInputEngine,
                        singleCharModeEnabled = typingController.codetableEnhancedEngine?.singleCharModeEnabled ?: false,
                        pinnedWordsForCurrentCode = typingController.codetableEnhancedEngine?.currentPinnedWordsForBuffer().orEmpty(),
                        isRimeDeploying = currentSettings.inputScheme.usesRime && !typingController.isRimeReady,
                        activeHeightLevel = currentSettings.keyboardHeightLevel,
                        activeHeightMode = currentSettings.keyboardHeightMode,
                        activeLiftLevel = currentSettings.keyboardLiftLevel,
                        activeBottomLiftDp = currentSettings.resolvedBottomLiftDp(),
                        activeCandidateFontScale = currentSettings.candidateFontScale,
                        isIncognitoMode = nextIncognito
                    )
                }
                val prevSetting = lastFlypySetting
                lastFlypySetting = currentSettings.flypyEnabled
                if (prevSetting != null && prevSetting != currentSettings.flypyEnabled && !currentSettings.rememberLastKeyboardMode) {
                    typingController.resetComposing()
                    val isPwd = ImeLogic.isPasswordEditorInputType(_imeState.value.currentInputType)
                    val nextChinese = currentSettings.flypyEnabled && !isPwd
                    _imeState.update {
                        it.copy(
                            isFlypyChineseMode = nextChinese,
                            flypyComposingCode = "",
                            preeditDisplay = "",
                            flypyCandidates = emptyList(),
                            isFlypyCandidateSheetExpanded = false
                        )
                    }
                }
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val incomingPkg = attribute?.packageName.orEmpty()
        val incomingFieldId = attribute?.fieldId ?: 0
        val incomingInputType = attribute?.inputType ?: 0
        val incomingImeOptions = attribute?.imeOptions ?: 0
        currentEditorFieldId = incomingFieldId
        scheduleExternalLexiconMtimeCheck(repository.settings.value)
        ImeDiagnosticLogger.record(
            category = "IME_LIFECYCLE",
            event = "onStartInput",
            detail = "pkg=$incomingPkg type=0x${incomingInputType.toString(16)} opt=0x${incomingImeOptions.toString(16)} restarting=$restarting"
        )
        if (!restarting) {
            lastDictatedFullText = null
            lastDictatedAtMs = 0L
            hasManualEditSinceDictation = false
            inlineAutofillController.onStartInputSession(
                sdkInt = Build.VERSION.SDK_INT,
                inputType = attribute?.inputType ?: 0
            )
            typingController.resetComposing()
            undoStack.clear()
        }
        syncEditorMetadata(attribute, restarting)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        currentEditorFieldId = info?.fieldId ?: 0
        repository.setImeWindowVisible(true)
        val latestSettings = repository.settings.value
        val latestHeightLevel = latestSettings.keyboardHeightLevel
        val latestHeightMode = latestSettings.keyboardHeightMode
        val latestLiftLevel = latestSettings.keyboardLiftLevel
        val latestBottomLiftDp = latestSettings.resolvedBottomLiftDp()
        val latestCandFontScale = latestSettings.candidateFontScale
        if (!restarting) {
            // Do NOT reset inlineAutofillController here: onCreateInlineSuggestionsRequest /
            // onInlineSuggestionsResponse often execute between onStartInput and onStartInputView.
            typingController.resetComposing()
            textEditPanelController.reset()
            textEditOpenedDirectlyFromTopBar = false
            _imeState.update {
                it.copy(
                    isClipboardOpen = false,
                    isExpressionPanelOpen = false,
                    isToolPanelOpen = false,
                    isToolPanelHeightExpanded = false,
                    isToolPanelSchemeExpanded = false,
                    isToolPanelDoublePinyinSubOpen = false,
                    isToolPanelTextEditExpanded = false,
                    isTextEditSelectionMode = false,
                    voiceSubPanel = VoiceSubPanel.NONE,
                    isPunctuationStripOpen = false,
                    isStylePickerExpanded = false,
                    isT9QuickPunctuationOpen = false,
                    activeT9CycleSymbol = null,
                    flypyComposingCode = "",
                    preeditDisplay = "",
                    isInlinePreeditActiveInHost = false,
                    flypyCandidates = emptyList(),
                    isOrqDateActive = false,
                    orqDateOffsetDays = 0,
                    passiveMathResult = null,
                    passiveMathExpression = null,
                    passiveMathEndsWithEquals = false,
                    l2PhraseSuggestionWord = null,
                    l2PhraseSuggestionCode = null,
                    englishSuggestions = emptyList(),
                    englishSuggestionReplaceLength = 0,
                    isFlypyCandidateSheetExpanded = false,
                    predictionCandidates = emptyList(),
                    aiCompletionSuggestion = null,
                    isNumberLayerActive = false,
                    isNineGridNumberPadActive = false,
                    externalNineGridOverride = null,
                    activeHeightLevel = latestHeightLevel,
                    activeHeightMode = latestHeightMode,
                    activeLiftLevel = latestLiftLevel,
                    activeBottomLiftDp = latestBottomLiftDp,
                    activeCandidateFontScale = latestCandFontScale
                )
            }
        } else {
            _imeState.update {
                it.copy(
                    activeHeightLevel = latestHeightLevel,
                    activeHeightMode = latestHeightMode,
                    activeLiftLevel = latestLiftLevel,
                    activeBottomLiftDp = latestBottomLiftDp,
                    activeCandidateFontScale = latestCandFontScale
                )
            }
        }
        syncEditorMetadata(info, restarting)
        ImeDiagnosticLogger.record(
            category = "IME_LIFECYCLE",
            event = "onStartInputView",
            detail = "pkg=${_imeState.value.targetPackage} restarting=$restarting incog=${_imeState.value.isIncognitoMode} pwd=${ImeLogic.isPasswordEditorInputType(_imeState.value.currentInputType)}"
        )
        runCatching {
            val dm = TypeFreeApp.instance.rimeDataManager
            val s = repository.settings.value
            ImeDiagnosticLogger.updateRuntimeState(
                mapOf(
                    "imeChineseMode" to _imeState.value.isFlypyChineseMode.toString(),
                    "activeThemeId" to s.themePreference.name,
                    "rimeDeployState" to (dm.deploymentState.value::class.java.simpleName ?: "Unknown"),
                    "rimeReady" to dm.isReady.toString(),
                    "rimeSchema" to dm.rimeBridge.activeSchemaId.ifBlank { "none" },
                    "rimeWords" to dm.rimeBridge.wordCount.toString()
                )
            )
        }
        typingController.codetableEnhancedEngine?.let { eng ->
            eng.reloadShadowRules()
            eng.reloadContextTriggers()
            eng.reloadUserDictWordsCache()
            if (typingController.activeEngine === eng) {
                eng.ensureRimeSessionAligned(forceReapplyIsolation = true)
            }
        }
        runCatching {
            val dm = TypeFreeApp.instance.rimeDataManager
            val s = repository.settings.value
            if (dm.isReady && dm.isSchemeHandledByEnhancedEngine(s.inputScheme)) {
                val expectedSchema = dm.resolveTargetSchemaId(s.inputScheme, s.doublePinyinLayout)
                if (dm.rimeBridge.activeSchemaId != expectedSchema || dm.activeSchemaProfile.schemaId != expectedSchema) {
                    serviceScope.launch(Dispatchers.IO) {
                        runCatching {
                            if (dm.activateEnhancedSchemeSync(s.inputScheme)) {
                                dm.notifyExternalUserDataSynced()
                            }
                        }
                    }
                }
            }
        }
        syncCodetableUiFlags()
        syncSystemClipboardIfNeeded(allowFreshBanner = true)
        syncCurrentEditorText()
        voiceController.warmVoiceConnectionsInBackground()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        repository.setImeWindowVisible(true)
        ImeDiagnosticLogger.record(
            category = "IME_LIFECYCLE",
            event = "onWindowShown",
            detail = "pkg=${_imeState.value.targetPackage}"
        )
        syncSystemClipboardIfNeeded(allowFreshBanner = true)
        voiceController.warmVoiceConnectionsInBackground()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        val wasInlineResize = _imeState.value.isInlineResizeActive
        ImeDiagnosticLogger.record(
            category = "IME_LIFECYCLE",
            event = "onFinishInputView",
            detail = "pkg=${_imeState.value.targetPackage} finishing=$finishingInput"
        )
        if (finishingInput) {
            inlineAutofillController.onFinishInputSession()
        }
        typingController.dismissT9QuickPunctuation()
        tryAutoLearnFromRecentEdit()
        repository.setImeWindowVisible(false)
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        _imeState.update {
            it.copy(
                isT9QuickPunctuationOpen = false,
                activeT9CycleSymbol = null,
                isNumberLayerActive = false,
                isNineGridNumberPadActive = false,
                externalNineGridOverride = null,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false,
                isInlineResizeActive = false,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0
            )
        }
        if (wasInlineResize) {
            requestRefreshImeInsets()
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && _imeState.value.isInlineResizeActive) {
            cancelInlineKeyboardResize()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onFinishInput() {
        inlineAutofillController.onFinishInputSession()
        typingController.dismissT9QuickPunctuation()
        super.onFinishInput()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val settingsSnap = repository.settings.value
        val cfg = resources.configuration
        val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        val metrics = KeyboardMetrics.fromSettings(
            settings = settingsSnap,
            isLandscape = isLandscape,
            screenWidthDp = cfg.screenWidthDp,
            systemFontScale = cfg.fontScale,
            screenHeightDp = cfg.screenHeightDp
        )
        val dm = resources.displayMetrics
        val rawInputType = currentInputEditorInfo?.inputType ?: _imeState.value.currentInputType
        val effectiveInputType = if (rawInputType != android.text.InputType.TYPE_NULL) {
            rawInputType
        } else {
            android.text.InputType.TYPE_CLASS_TEXT
        }
        val isDark = when (settingsSnap.themePreference) {
            ThemePreference.DARK -> true
            ThemePreference.LIGHT -> false
            ThemePreference.SYSTEM ->
                (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        inlineAutofillController.ensureRequestSession(
            sdkInt = Build.VERSION.SDK_INT,
            inputType = effectiveInputType
        )
        val req = inlineAutofillController.createInlineSuggestionsRequest(
            inputType = effectiveInputType,
            metrics = metrics,
            density = dm.density,
            screenWidthPx = dm.widthPixels,
            isDarkTheme = isDark
        )
        ImeDiagnosticLogger.record(
            category = "AUTOFILL",
            event = "onCreateInlineSuggestionsRequest",
            detail = "rawType=0x${rawInputType.toString(16)} dark=$isDark ok=${req != null}"
        )
        return req
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val settingsSnap = repository.settings.value
        val cfg = resources.configuration
        val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        val metrics = KeyboardMetrics.fromSettings(
            settings = settingsSnap,
            isLandscape = isLandscape,
            screenWidthDp = cfg.screenWidthDp,
            systemFontScale = cfg.fontScale,
            screenHeightDp = cfg.screenHeightDp
        )
        val dm = resources.displayMetrics
        return inlineAutofillController.onInlineSuggestionsResponse(
            response = response,
            context = this,
            metrics = metrics,
            density = dm.density
        )
    }

    override fun onDecorSystemBottomInsetGeometryChanged(geometry: ImeBottomInsetGeometry) {
        val safeEffPx = geometry.effectiveBottomInsetPx.coerceAtLeast(0)
        val safeReservedPx = geometry.reservedBelowInputPx.coerceAtLeast(0)
        val prev = _imeState.value
        val stateChanged = prev.systemBottomInsetPx != safeEffPx ||
            prev.reservedSystemBottomInsetPx != safeReservedPx
        if (stateChanged) {
            _imeState.update {
                it.copy(
                    systemBottomInsetPx = safeEffPx,
                    reservedSystemBottomInsetPx = safeReservedPx
                )
            }
            ImeDiagnosticLogger.record(
                category = "IME_INSETS",
                event = "system_bottom_inset",
                detail = geometry.toDiagnosticDetail()
            )
            requestRefreshImeInsets()
        }
    }

    override fun onComputeInsets(outInsets: Insets?) {
        super.onComputeInsets(outInsets)
        if (outInsets == null) return
        val decorView = window?.window?.decorView
        val decorHeight = decorView?.height ?: 0
        val decorWidth = decorView?.width ?: resources.displayMetrics.widthPixels
        val stateSnap = _imeState.value
        if (stateSnap.isInlineResizeActive && stateSnap.inlineResizeStageHeightDp > 0 && decorHeight > 0) {
            val density = resources.displayMetrics.density
            val baseTop = outInsets.contentTopInsets.coerceIn(0, decorHeight)
            val stagePx = kotlin.math.round(stateSnap.inlineResizeStageHeightDp * density).toInt()
            val entryFramePx = kotlin.math.round(stateSnap.inlineResizeEntryFrameHeightDp * density).toInt()
            val adjustedTop = KeyboardMetrics.computeInlineResizeContentTopInset(
                baseContentTopInsets = baseTop,
                stageHeightPx = stagePx,
                entryFrameHeightPx = entryFramePx,
                decorHeight = decorHeight
            )
            outInsets.contentTopInsets = adjustedTop
            outInsets.visibleTopInsets = adjustedTop
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.set(0, baseTop, decorWidth.coerceAtLeast(1), decorHeight)
            ImeDiagnosticLogger.updateRuntimeStateEntry("imeContentTopPx", adjustedTop.toString())
            return
        }
        val floatingOverhangPx = (KeyboardMetrics.FLOATING_PREEDIT_OVERHANG_DP * resources.displayMetrics.density).toInt()
        if (floatingOverhangPx > 0 && decorHeight > floatingOverhangPx) {
            val adjustedTop = KeyboardMetrics.computeFloatingOverhangContentTopInset(
                baseContentTopInsets = outInsets.contentTopInsets,
                floatingOverhangPx = floatingOverhangPx,
                decorHeight = decorHeight
            )
            outInsets.contentTopInsets = adjustedTop
            outInsets.visibleTopInsets = adjustedTop
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT
            outInsets.touchableRegion.setEmpty()
            ImeDiagnosticLogger.updateRuntimeStateEntry("imeContentTopPx", adjustedTop.toString())
        }
    }

    private fun requestRefreshImeInsets() {
        runCatching { updateFullscreenMode() }
        runCatching { updateInputViewShown() }
        runCatching {
            window?.window?.decorView?.let { decor ->
                decor.requestApplyInsets()
                decor.requestLayout()
                decor.invalidate()
                decor.post {
                    runCatching {
                        decor.requestApplyInsets()
                        decor.requestLayout()
                        decor.invalidate()
                    }
                }
            }
        }
    }

    private fun syncEditorMetadata(info: EditorInfo?, restarting: Boolean) {
        currentEditorFieldId = info?.fieldId ?: 0
        val pkg = info?.packageName.orEmpty()
        val appName = repository.resolveAppName(pkg)
        val inputType = info?.inputType ?: 0
        val imeOptions = info?.imeOptions ?: 0
        val selected = readSelectedTextSafely()
        val hasMicPerm = ::audioRecorder.isInitialized && audioRecorder.hasRecordPermission()
        val hasCachedWav = hasRetryWavFile()
        val settingsSnapshot = repository.settings.value
        val isPasswordField = ImeLogic.isPasswordEditorInputType(inputType)
        val isAsciiPreferredField = ImeLogic.isAsciiPreferredEditor(inputType, imeOptions)
        val isIncognito = ImeLogic.isIncognitoImeOptions(
            imeOptions = imeOptions,
            inputType = inputType,
            manualIncognitoMode = settingsSnapshot.manualIncognitoMode
        )
        typingController.setIncognitoMode(isIncognito)

        if (!restarting) {
            textEditPanelController.reset()
        }
        var shouldEnsureFlypyDict = false
        _imeState.update { prev ->
            val sessionMode = ImeLogic.resolveSessionKeyboardMode(
                previousTabMode = prev.tabMode,
                previousFlypyChineseMode = prev.isFlypyChineseMode,
                settings = settingsSnapshot,
                isPasswordField = isAsciiPreferredField,
                restarting = restarting
            )
            if (sessionMode.tabMode == KeyboardTabMode.QWERTY && !typingController.isDictionaryLoaded) {
                shouldEnsureFlypyDict = true
            }
            val currentPhase = prev.voicePhase
            val clearedPhase = if (
                currentPhase is VoicePhase.Error &&
                currentPhase.needsMicPermission &&
                hasMicPerm
            ) {
                VoicePhase.Idle
            } else {
                currentPhase
            }
            val nextIgnore = if (!restarting || selected.isBlank()) {
                false
            } else {
                prev.ignoreSelectionForThisTurn
            }
            prev.copy(
                voicePhase = clearedPhase,
                tabMode = sessionMode.tabMode,
                inputSessionToken = if (!restarting) prev.inputSessionToken + 1 else prev.inputSessionToken,
                targetPackage = pkg,
                targetAppName = appName,
                currentInputType = inputType,
                currentImeOptions = imeOptions,
                isIncognitoMode = isIncognito,
                activeInputScheme = settingsSnapshot.inputScheme,
                rawSelectedText = selected,
                textEditSelectedCharCount = selected.length,
                isTextEditSelectionMode = if (!restarting) false else prev.isTextEditSelectionMode,
                ignoreSelectionForThisTurn = nextIgnore,
                hasCachedAudioForRetry = hasCachedWav,
                isFlypyChineseMode = sessionMode.isFlypyChineseMode,
                flypyComposingCode = if (!restarting) "" else prev.flypyComposingCode,
                preeditDisplay = if (!restarting) "" else prev.preeditDisplay,
                isInlinePreeditActiveInHost = if (!restarting) false else prev.isInlinePreeditActiveInHost,
                flypyCandidates = if (!restarting) emptyList() else prev.flypyCandidates,
                isFlypyCandidateSheetExpanded = if (!restarting) false else prev.isFlypyCandidateSheetExpanded,
                undoSnapshot = if (!restarting) null else prev.undoSnapshot
            )
        }
        if (shouldEnsureFlypyDict) {
            TypeFreeApp.instance.ensureFlypyDictionaryLoaded()
        }
        if (!restarting) {
            typingController.englishSmartTyper.resetSession()
        }
        typingController.refreshEnglishAutoCapState()
        voiceController.onEditorTargetChanged(pkg, info?.fieldId ?: 0, restarting)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd
        )
        val selected = if (newSelStart != newSelEnd && newSelStart >= 0 && newSelEnd >= 0) {
            readSelectedTextSafely()
        } else {
            ""
        }
        val selectedCharCount = if (newSelStart >= 0 && newSelEnd >= 0) {
            kotlin.math.abs(newSelEnd - newSelStart)
        } else {
            selected.length
        }
        textEditPanelController.onExternalSelectionChanged(newSelStart, newSelEnd)
        _imeState.update { prev ->
            if (prev.isAiInlineInputActive && selected.isBlank() && prev.rawSelectedText.isNotBlank()) {
                prev
            } else {
                prev.copy(
                    rawSelectedText = selected,
                    textEditSelectedCharCount = selectedCharCount,
                    ignoreSelectionForThisTurn = if (selected.isBlank()) {
                        false
                    } else {
                        prev.ignoreSelectionForThisTurn
                    }
                )
            }
        }
        val isFlypyComposing = _imeState.value.isFlypyComposing
        val isSystemComposing = candidatesStart >= 0 && candidatesEnd > candidatesStart
        val isComposingNow = isFlypyComposing || isSystemComposing
        if (!isComposingNow) {
            typingController.refreshEnglishAutoCapState()
        }
        androidCommitExecutor?.notifyExternalCursorChange(newSelStart, newSelEnd)
        val looksClearedByHostSend = newSelStart == 0 &&
            newSelEnd == 0 &&
            candidatesStart == -1 &&
            candidatesEnd == -1
        val nowMs = System.currentTimeMillis()
        val shouldSyncEditorText = when {
            isComposingNow -> false
            looksClearedByHostSend -> true
            else -> (nowMs - lastEditorTextSyncMs) >= 180L
        }
        if (shouldSyncEditorText) {
            syncCurrentEditorText()
        }
        voiceController.onSelectionUpdated(
            oldSelStart = oldSelStart,
            oldSelEnd = oldSelEnd,
            newSelStart = newSelStart,
            newSelEnd = newSelEnd,
            candidatesStart = candidatesStart,
            candidatesEnd = candidatesEnd
        )
    }

    override fun onWindowHidden() {
        ImeDiagnosticLogger.record(
            category = "IME_LIFECYCLE",
            event = "onWindowHidden",
            detail = "pkg=${_imeState.value.targetPackage}"
        )
        tryAutoLearnFromRecentEdit()
        repository.dailyStatsStore.flushAsync()
        repository.setImeWindowVisible(false)
        com.typefree.ime.bubble.TypeFreeAccessibilityService.activeInstance?.scheduleFocusedInputRefresh(
            allowMultiWindowScan = true,
            delayMs = 80L
        )
        super.onWindowHidden()
        inlineAutofillController.onFinishInputSession()
        voiceController.stopRecordingOnTabSwitchOrWindowHidden()
        typingController.resetComposing()
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        val hiddenBaseMode = ImeLogic.resolveInitialKeyboardMode(
            settings = repository.settings.value,
            isPasswordField = false
        )
        _imeState.update { prev ->
            prev.copy(
                tabMode = hiddenBaseMode.tabMode,
                isFlypyChineseMode = hiddenBaseMode.isFlypyChineseMode,
                inputSessionToken = prev.inputSessionToken + 1,
                voicePhase = if (prev.voicePhase is VoicePhase.Recording) VoicePhase.Idle else prev.voicePhase,
                voiceSubPanel = VoiceSubPanel.NONE,
                isArcTranslateActive = false,
                arcStartedFromHandsFree = false,
                isArcCancelHovered = false,
                isStylePickerExpanded = false,
                isPunctuationStripOpen = false,
                isHistoryDrawerOpen = false,
                isClipboardOpen = false,
                isExpressionPanelOpen = false,
                isToolPanelOpen = false,
                isToolPanelHeightExpanded = false,
                isToolPanelSchemeExpanded = false,
                isToolPanelDoublePinyinSubOpen = false,
                isInlineResizeActive = false,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0,
                flypyComposingCode = "",
                preeditDisplay = "",
                flypyCandidates = emptyList(),
                isOrqDateActive = false,
                orqDateOffsetDays = 0,
                passiveMathResult = null,
                passiveMathExpression = null,
                passiveMathEndsWithEquals = false,
                isPhraseRecording = false,
                recordedPhraseBuffer = "",
                recordedPhraseCode = null,
                l2PhraseSuggestionWord = null,
                l2PhraseSuggestionCode = null,
                englishSuggestions = emptyList(),
                englishSuggestionReplaceLength = 0,
                isFlypyCandidateSheetExpanded = false,
                predictionCandidates = emptyList(),
                aiCompletionSuggestion = null,
                isNumberLayerActive = false,
                isNineGridNumberPadActive = false,
                externalNineGridOverride = null,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false,
                textEditSelectedCharCount = 0
            )
        }
    }

    override fun onDestroy() {
        repository.dailyStatsStore.flushAsync()
        repository.setImeWindowVisible(false)
        voiceController.onDestroy()
        autoLearnToastJob?.cancel()
        quickToastJob?.cancel()
        freshClipBannerJob?.cancel()
        runCatching {
            clipboardManager?.removePrimaryClipChangedListener(primaryClipListener)
        }
        if (::audioRecorder.isInitialized) {
            serviceScope.launch {
                audioRecorder.cancelRecording()
            }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    @Composable
    override fun KeyboardContent() {
        val settings by repository.settings.collectAsState()
        val uiState by imeState.collectAsState()
        val clipboardItems by repository.clipboardItems.collectAsState()
        val amplitudes by audioRecorder.amplitudes.collectAsState()
        val elapsedMs by audioRecorder.elapsedMs.collectAsState()
        val didPauseMedia by audioRecorder.didPauseExternalMedia.collectAsState()
        val configuration = LocalConfiguration.current
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val resolvedBottomLiftDp = settings.resolvedBottomLiftDp()
        val resolvedSideMarginDp = settings.resolvedSideMarginDp()
        val screenWidthDp = configuration.screenWidthDp
        val screenHeightDp = configuration.screenHeightDp
        val systemFontScale = configuration.fontScale
        val keyboardMetrics = remember(
            settings.keyboardHeightLevel,
            settings.keyboardHeightScale,
            resolvedBottomLiftDp,
            resolvedSideMarginDp,
            settings.qwertyShowNumberRow,
            settings.candidateFontScale,
            isLandscape,
            screenWidthDp,
            screenHeightDp,
            systemFontScale,
            uiState.isInlineResizeActive,
            uiState.inlineResizePreviewHeightScale,
            uiState.inlineResizePreviewBottomLiftDp,
            uiState.inlineResizePreviewSideMarginDp
        ) {
            if (uiState.isInlineResizeActive) {
                KeyboardMetrics.resolve(
                    level = KeyboardMetrics.nearestLevelForScale(uiState.inlineResizePreviewHeightScale),
                    bottomLiftDp = uiState.inlineResizePreviewBottomLiftDp,
                    isLandscape = isLandscape,
                    showNumberRow = settings.qwertyShowNumberRow,
                    candidateFontScale = settings.candidateFontScale,
                    screenWidthDp = screenWidthDp,
                    systemFontScale = systemFontScale,
                    screenHeightDp = screenHeightDp,
                    heightScaleOverride = uiState.inlineResizePreviewHeightScale,
                    sideMarginDp = uiState.inlineResizePreviewSideMarginDp
                )
            } else {
                KeyboardMetrics.fromSettings(
                    settings = settings,
                    isLandscape = isLandscape,
                    screenWidthDp = screenWidthDp,
                    systemFontScale = systemFontScale,
                    screenHeightDp = screenHeightDp
                )
            }
        }

        val (activeStyle, isAutoMatched) = remember(
            settings,
            uiState.targetPackage,
            uiState.currentInputType
        ) {
            repository.resolveActiveStyle(uiState.targetPackage, uiState.currentInputType)
        }

        val baseDensity = LocalDensity.current
        val lockedImeDensity = remember(baseDensity.density) {
            Density(density = baseDensity.density, fontScale = 1.0f)
        }

        TypeFreeTheme(
            themePreference = settings.themePreference,
            appLanguage = settings.appLanguage
        ) {
            val palette = LocalTypeFreeKeyboardPalette.current
            val navBarColorArgb = palette.keyboardCanvas.toArgb()
            val navBarLightIcons = !palette.isDark
            SideEffect {
                syncSoftInputNavigationBarAppearance(
                    backgroundColorArgb = navBarColorArgb,
                    isLightBackground = navBarLightIcons,
                    hideBackdropForPeek = false
                )
            }
            CompositionLocalProvider(
                LocalDensity provides lockedImeDensity,
                LocalKeyboardMetrics provides keyboardMetrics,
                LocalKeyFeedbackTrigger provides keyFeedbackController.composeTrigger
            ) {
                KeyboardScreen(
                    uiState = uiState,
                    settings = settings,
                    activeStyle = activeStyle,
                    isAutoMatched = isAutoMatched,
                    amplitudeProvider = { audioRecorder.amplitudes.value.lastOrNull() ?: 0f },
                    amplitudes = amplitudes,
                    elapsedMs = elapsedMs,
                    didPauseMedia = didPauseMedia,
                    clipboardItems = clipboardItems,
                    onAction = ::handleImeUiAction
                )
            }
        }
    }

    private fun handleImeUiAction(action: ImeUiAction) {
        when (action) {
            is ImeUiAction.SelectTab -> {
                if (_imeState.value.isAiInlineInputActive && action.tab == KeyboardTabMode.VOICE) {
                    if (_imeState.value.isFlypyComposing) typingController.resetComposing()
                    voiceController.exitAiInlineInput(clearBuffer = false)
                } else {
                    selectTabMode(action.tab)
                }
            }
            ImeUiAction.ToggleToolPanel -> toggleToolPanel()
            ImeUiAction.ToggleToolPanelHeight -> toggleToolPanelHeight()
            ImeUiAction.OpenHelpMeWrite -> voiceController.openOrRestoreVoicePenPanel()
            ImeUiAction.CloseSubPanel -> voiceController.closeVoiceSubPanel()
            ImeUiAction.DismissSpeakToEdit -> voiceController.dismissSpeakToEditForTurn()
            ImeUiAction.OpenClipboard -> openClipboardPanel()
            ImeUiAction.CloseClipboard -> closeClipboardPanel()
            is ImeUiAction.OpenExpressionPanel -> openExpressionPanel(action.tab)
            ImeUiAction.CloseExpressionPanel -> closeExpressionPanel()
            is ImeUiAction.SelectExpressionTab -> selectExpressionTab(action.tab)
            is ImeUiAction.CommitExpressionEmoji -> commitExpressionEmoji(action.glyph, action.baseGlyph)
            ImeUiAction.ToggleStylePicker -> toggleStylePicker()
            ImeUiAction.OpenStylePickerFromToolPanel -> openStylePickerFromToolPanel()
            ImeUiAction.TogglePunctuationStrip -> voiceController.togglePunctuationStrip()
            is ImeUiAction.OpenHostApp -> openHostApp(action.tabIndex, action.subTabIndex)

            ImeUiAction.StartVoiceRecording -> voiceController.handleMicPressDown(VoiceIntentMode.DICTATE)
            ImeUiAction.StopVoiceRecording -> voiceController.handleMicPressUp()
            ImeUiAction.HoldStartInPlaceVoice -> startInPlaceVoiceDictation()
            ImeUiAction.HoldReleaseInPlaceVoice -> voiceController.handleMicPressUp()
            is ImeUiAction.MicPressDown -> voiceController.handleMicPressDown(action.mode)
            ImeUiAction.MicPressUp -> voiceController.handleMicPressUp()
            ImeUiAction.FinishHandsFree -> voiceController.finishHandsFreeRecording()
            ImeUiAction.CancelVoiceRecording -> voiceController.cancelRecordingOrProcessing()
            ImeUiAction.RetryLastAudio -> voiceController.retryLastAudio()
            ImeUiAction.DismissError -> voiceController.dismissErrorBanner()
            is ImeUiAction.EnterArcTranslate -> voiceController.enterArcTranslateMode(action.startedFromHandsFree)
            is ImeUiAction.UpdateArcTranslate ->
                voiceController.updateArcTranslateSelection(action.selectedLanguage, action.cancelHovered)
            ImeUiAction.ReleaseArcTranslate -> voiceController.releaseArcTranslate()
            is ImeUiAction.SelectTranslateLanguage -> voiceController.selectTranslateLanguage(action.language)

            is ImeUiAction.SelectQuickEditChip -> voiceController.runQuickEditChip(action.chip)
            is ImeUiAction.SelectHelpWritePreset -> voiceController.toggleHelpWritePreset(action.preset)
            is ImeUiAction.RunHelpWriteDraftTransform -> voiceController.runHelpWriteDraftTransform(action.preset)
            ImeUiAction.OpenAskAiCard -> voiceController.openAskAiCardPanel()
            ImeUiAction.ReturnFromAskAiToQwerty -> voiceController.returnFromAskAiToQwerty()
            ImeUiAction.RetryAskAiCard -> voiceController.retryAskAiCard()
            ImeUiAction.DismissAskAiAndClearEditor -> voiceController.dismissAskAiAndClearEditor()
            ImeUiAction.CopyAskAiAnswer -> voiceController.copyAskAiAnswer()
            ImeUiAction.CommitAskAiAnswerToEditor -> voiceController.commitAskAiAnswerToEditor()
            ImeUiAction.DirectGenerateHelpWrite -> voiceController.runSelectedHelpWritePresetDirect()
            is ImeUiAction.EnterAiInlineInput -> {
                if (_imeState.value.isFlypyComposing) {
                    typingController.resetComposing()
                }
                voiceController.enterAiInlineInput(action.target)
            }
            is ImeUiAction.ExitAiInlineInput -> {
                if (_imeState.value.isFlypyComposing) {
                    typingController.resetComposing()
                }
                voiceController.exitAiInlineInput(action.clearBuffer)
            }
            ImeUiAction.ClearAiInlineInputBuffer -> {
                if (_imeState.value.isFlypyComposing) {
                    typingController.resetComposing()
                }
                voiceController.clearAiInlineInputBuffer()
            }
            ImeUiAction.SubmitAiInlineInput -> {
                if (_imeState.value.isFlypyComposing) {
                    typingController.flushFlypyComposing()
                }
                voiceController.submitAiInlineInput()
            }

            ImeUiAction.SelectAutoStyle -> selectAutoStyle()
            is ImeUiAction.SelectManualStyle -> selectManualStyle(action.style)
            ImeUiAction.ToggleWhisperMode -> voiceController.toggleWhisperMode()
            ImeUiAction.ToggleManualIncognito -> toggleManualIncognito()
            ImeUiAction.ToggleAiCompletion -> toggleAiCompletion()
            ImeUiAction.ToggleLiveWrite -> toggleLiveWrite()
            ImeUiAction.CycleInputScheme -> cycleInputScheme()
            ImeUiAction.ToggleToolPanelScheme -> toggleToolPanelScheme()
            ImeUiAction.ToggleToolPanelDoublePinyinSub -> toggleToolPanelDoublePinyinSub()
            is ImeUiAction.SelectInputScheme -> selectInputSchemeFromToolPanel(action.scheme)
            is ImeUiAction.SelectDoublePinyinLayout -> selectDoublePinyinLayoutFromToolPanel(action.layout)
            is ImeUiAction.SelectKeyboardHeightLevel -> selectKeyboardHeightLevel(action.level)
            is ImeUiAction.SelectKeyboardHeightMode -> selectKeyboardHeightMode(action.mode)
            is ImeUiAction.SelectKeyboardLiftLevel -> selectKeyboardLiftLevel(action.liftLevel)
            is ImeUiAction.SelectKeyboardBottomLiftDp -> selectKeyboardBottomLiftDp(action.bottomLiftDp)
            is ImeUiAction.SelectKeyboardSideMarginDp -> selectKeyboardSideMarginDp(action.sideMarginDp)
            is ImeUiAction.SelectCandidateFontScale -> selectCandidateFontScale(action.scale)
            ImeUiAction.ResetKeyboardAdjustments -> resetKeyboardAdjustments()
            ImeUiAction.EnterInlineKeyboardResize -> enterInlineKeyboardResize()
            ImeUiAction.OpenTopBarAdjust -> openTopBarAdjust()
            is ImeUiAction.UpdateInlineResizePreview -> updateInlineResizePreview(
                action.heightScale,
                action.bottomLiftDp,
                action.sideMarginDp
            )
            ImeUiAction.ResetInlineKeyboardResizePreview -> resetInlineResizePreview()
            ImeUiAction.CancelInlineKeyboardResize -> cancelInlineKeyboardResize()
            ImeUiAction.ConfirmInlineKeyboardResize -> confirmInlineKeyboardResize()

            ImeUiAction.TriggerUndo -> performUndo()
            ImeUiAction.ClearInputBox -> clearCurrentInputBox()
            is ImeUiAction.PinCandidate -> pinCandidateFromBar(action.word)
            is ImeUiAction.UnpinCandidate -> unpinCandidateFromBar(action.word)
            is ImeUiAction.BlockCandidate -> blockCandidateFromBar(action.word)
            ImeUiAction.ToggleSingleCharMode -> toggleSingleCharMode()
            is ImeUiAction.TriggerKeyGesture -> typingController.handleKeyGesture(action.binding)
            ImeUiAction.SwipeUpPeriodSlash -> typingController.triggerSwipeUpPeriodSlash()
            is ImeUiAction.StepOrqDate -> typingController.stepOrqDate(action.deltaDays)
            ImeUiAction.TogglePhraseRecording -> typingController.togglePhraseRecording()
            ImeUiAction.AcceptPhraseSuggestion -> typingController.acceptPhraseSuggestion()
            ImeUiAction.DismissPhraseSuggestion -> typingController.dismissPhraseSuggestion()
            is ImeUiAction.SelectPassiveMath -> typingController.selectPassiveMath(action.result)
            is ImeUiAction.SelectEnglishSuggestion -> typingController.selectEnglishSuggestion(action.word)
            is ImeUiAction.CommitText -> commitDirectText(action.text, recordUndo = true, markManualEdit = true)
            is ImeUiAction.CommitCommonPhrase -> commitExpandedCommonPhrase(action.template)
            is ImeUiAction.CommitQwertyChar -> typingController.commitQwertyChar(action.char)
            is ImeUiAction.CommaOrPeriodKey -> typingController.handleCommaOrPeriodKey(action.isComma)
            ImeUiAction.ToggleFlypyLanguageMode -> typingController.toggleFlypyLanguageMode()
            is ImeUiAction.SelectFlypyCandidate -> typingController.selectFlypyCandidate(action.index)
            is ImeUiAction.SelectT9Syllable -> typingController.selectT9Syllable(action.syllable)
            ImeUiAction.TapT9Key1Punctuation -> typingController.handleT9Key1IdleTap()
            is ImeUiAction.SelectT9QuickPunctuation -> typingController.selectT9QuickPunctuation(action.symbol)
            ImeUiAction.DismissT9QuickPunctuation -> typingController.dismissT9QuickPunctuation(playFeedback = true)
            ImeUiAction.DismissInlineAutofill -> {
                performKeyFeedback(strong = false)
                inlineAutofillController.dismissCurrentSuggestions()
            }
            is ImeUiAction.UpdateNumberLayerState -> {
                _imeState.update {
                    it.copy(
                        isNumberLayerActive = action.isNumberLayer,
                        isNineGridNumberPadActive = action.isNineGrid,
                        externalNineGridOverride = null
                    )
                }
            }
            is ImeUiAction.SelectPreferredNineGrid -> {
                repository.updateSettings { it.copy(preferredQwertyNineGridNumberPad = action.preferNineGrid) }
            }
            is ImeUiAction.SelectTopBarNineGrid -> {
                performKeyFeedback(strong = false)
                val isT9ChineseActive = _imeState.value.activeInputScheme == InputScheme.RIME_T9_PINYIN &&
                    _imeState.value.isFlypyChineseMode
                if (!isT9ChineseActive) {
                    repository.updateSettings { it.copy(preferredQwertyNineGridNumberPad = action.wantNineGrid) }
                }
                _imeState.update {
                    it.copy(
                        isNineGridNumberPadActive = action.wantNineGrid,
                        externalNineGridOverride = action.wantNineGrid
                    )
                }
            }
            ImeUiAction.ClearFlypyComposing -> typingController.clearFlypyComposing()
            ImeUiAction.FlushFlypyComposing -> typingController.flushFlypyComposing()
            ImeUiAction.ToggleFlypyCandidateSheet -> typingController.toggleFlypyCandidateSheet()
            ImeUiAction.RequestMoreCandidates -> typingController.requestMoreCandidates()
            is ImeUiAction.SelectPredictionCandidate -> selectPredictionCandidate(action.index)
            is ImeUiAction.SelectComposingEmoji -> typingController.selectComposingEmoji(action.glyph)
            is ImeUiAction.SelectPostCommitEmoji -> typingController.selectPostCommitEmoji(action.glyph)
            is ImeUiAction.SelectAiCompletion -> selectAiCompletion(action.text)
            ImeUiAction.DismissPredictions -> dismissPredictions()
            is ImeUiAction.RunEditorShortcut -> typingController.handleEditorShortcutAction(action.action)
            is ImeUiAction.InsertPairedSymbol -> typingController.commitPairedSymbol(action.left, action.right)
            is ImeUiAction.CommitSecondarySymbol -> typingController.commitSecondarySymbol(action.symbol)
            is ImeUiAction.MoveCursorByChars -> typingController.moveCursorByChars(action.delta)
            ImeUiAction.InsertSpace -> typingController.insertSpace()
            ImeUiAction.Backspace -> typingController.deleteBackward()
            is ImeUiAction.BackspaceRepeat -> typingController.deleteBackward(repeatTick = action.repeatTick)
            ImeUiAction.EnterOrNewline -> performEnterOrNewline()
            ImeUiAction.HideKeyboard -> hideKeyboardSelf()
            ImeUiAction.SwitchKeyboard -> switchKeyboard()
            ImeUiAction.ShowImePicker -> showImePicker()

            is ImeUiAction.PasteClipboardText -> pasteFromClipboard(action.text)
            ImeUiAction.DismissFreshClipboardBanner -> dismissFreshClipboardBanner()
            is ImeUiAction.TogglePinClipboardItem -> togglePinClipboardEntry(action.id)
            is ImeUiAction.MovePinnedClipboardItem -> {
                performKeyFeedback(strong = false)
                repository.movePinnedClipboardItem(action.id, action.delta)
            }
            ImeUiAction.ToggleClipboardHidePinned -> {
                performKeyFeedback(strong = false)
                repository.updateSettings { it.copy(clipboardHidePinnedInAll = !it.clipboardHidePinnedInAll) }
            }
            is ImeUiAction.UpdateClipboardBottomSymbols -> {
                performKeyFeedback(strong = false)
                val sanitized = com.typefree.ime.data.ClipboardBottomSymbols.sanitizeList(action.symbols)
                val stored = if (sanitized == com.typefree.ime.data.ClipboardBottomSymbols.DEFAULT_SYMBOLS) null else sanitized
                repository.updateSettings { it.copy(clipboardBottomSymbols = stored) }
            }
            is ImeUiAction.DeleteClipboardItem -> deleteClipboardEntry(action.id)
            ImeUiAction.ClearUnpinnedClipboard -> clearUnpinnedClipboardEntries()
            ImeUiAction.SaveSelectionToClipboard -> saveCurrentSelectionToClipboard()
            ImeUiAction.EnableClipboard -> enableClipboardFromKeyboard()
            ImeUiAction.OpenClipboardSettings -> openClipboardPreferencesInHostApp()
            is ImeUiAction.OpenPhraseEditorInApp -> openClipboardPreferencesInHostApp(action.phraseId)
            is ImeUiAction.MoveCommonPhrase -> {
                performKeyFeedback(strong = false)
                repository.moveCommonPhrase(action.id, action.delta)
            }
            is ImeUiAction.DeleteCommonPhrase -> {
                performKeyFeedback(strong = false)
                repository.deleteCommonPhrase(action.id)
            }
            is ImeUiAction.ToggleTopBarTool -> {
                performKeyFeedback(strong = false)
                repository.updateSettings { it.withToggledTopBarTool(action.toolId) }
            }
            ImeUiAction.ToggleTopBarAiTextLabels -> {
                performKeyFeedback(strong = false)
                repository.updateSettings { it.copy(topBarShowAiTextLabels = !it.topBarShowAiTextLabels) }
            }
            ImeUiAction.ResetTopBarCustomization -> {
                performKeyFeedback(strong = false)
                repository.updateSettings { it.withResetTopBarCustomization() }
            }
            ImeUiAction.ToggleToolPanelTextEdit -> toggleToolPanelTextEdit()
            is ImeUiAction.ExecuteTextEdit -> executeTextEditCommand(action.command)
        }
    }

    // -------------------------------------------------------------------------
    // Mode Switching & Top-Level Navigation
    // -------------------------------------------------------------------------

    private fun selectTabMode(mode: KeyboardTabMode) {
        val prevMode = _imeState.value.tabMode
        if (
            prevMode == mode &&
            !_imeState.value.isClipboardOpen &&
            !_imeState.value.isExpressionPanelOpen &&
            !_imeState.value.isToolPanelOpen
        ) return

        performKeyFeedback(strong = false)
        if (mode == KeyboardTabMode.QWERTY && !typingController.isDictionaryLoaded) {
            TypeFreeApp.instance.ensureFlypyDictionaryLoaded()
        }

        if (prevMode == KeyboardTabMode.QWERTY && mode != KeyboardTabMode.QWERTY) {
            typingController.resetComposing()
            tryAutoLearnFromRecentEdit()
        } else {
            typingController.onPanelSwitched()
        }

        voiceController.stopRecordingOnTabSwitchOrWindowHidden()
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false

        if (!ImeLogic.isPasswordEditorInputType(_imeState.value.currentInputType)) {
            repository.updateSettings { it.copy(lastKeyboardTab = mode.name) }
        }

        _imeState.update { prev ->
            prev.copy(
                tabMode = mode,
                voicePhase = if (prev.voicePhase is VoicePhase.Recording) VoicePhase.Idle else prev.voicePhase,
                voiceSubPanel = VoiceSubPanel.NONE,
                isArcTranslateActive = false,
                arcStartedFromHandsFree = false,
                isArcCancelHovered = false,
                isPunctuationStripOpen = false,
                isStylePickerExpanded = false,
                isClipboardOpen = false,
                isExpressionPanelOpen = false,
                isToolPanelOpen = false,
                isToolPanelHeightExpanded = false,
                isInlineResizeActive = false,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0,
                flypyComposingCode = "",
                preeditDisplay = "",
                flypyCandidates = emptyList(),
                isFlypyCandidateSheetExpanded = false,
                isNumberLayerActive = false,
                isNineGridNumberPadActive = false,
                externalNineGridOverride = null,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false
            )
        }
    }

    fun retryLastAudio() {
        voiceController.retryLastAudio()
    }

    private fun startInPlaceVoiceDictation() {
        typingController.dismissT9QuickPunctuation()
        if (typingController.isComposing) {
            typingController.flushFlypyComposing()
        }
        typingController.predictionCoordinator.dismissPredictions(resetChain = false)
        voiceController.handleMicPressDown(VoiceIntentMode.DICTATE)
    }

    fun performEnterOrNewline() {
        typingController.performEnterOrNewline(
            onRunEqualEqualAskAi = voiceController::runEqualEqualAskAi
        )
    }

    // -------------------------------------------------------------------------
    // Commit, Undo, Auto-Learned Dictionary (`Auto-added`), Style Selector
    // -------------------------------------------------------------------------

    override fun showQuickActionToast(message: String) {
        quickToastJob?.cancel()
        _imeState.update { it.copy(quickActionToast = message) }
        quickToastJob = serviceScope.launch {
            delay(1600L)
            _imeState.update { curr ->
                if (curr.quickActionToast == message) {
                    curr.copy(quickActionToast = null)
                } else {
                    curr
                }
            }
        }
    }

    override fun pushUndoSnapshot(snapshot: UndoSnapshot?) {
        if (snapshot == null) return
        undoStack.addFirst(snapshot)
        while (undoStack.size > 12) {
            undoStack.removeLast()
        }
    }

    override fun peekTopUndoSnapshot(): UndoSnapshot? = undoStack.firstOrNull()

    override fun replaceTopUndoInsertedLength(prevInsertedLength: Int, newInsertedLength: Int) {
        val top = undoStack.firstOrNull() ?: return
        if (top.insertedTextLength == prevInsertedLength) {
            undoStack.removeFirst()
            val updated = top.copy(insertedTextLength = newInsertedLength)
            undoStack.addFirst(updated)
            _imeState.update { it.copy(undoSnapshot = updated) }
        }
    }

    override fun commitDirectText(
        text: String,
        recordUndo: Boolean,
        markManualEdit: Boolean,
        playFeedback: Boolean
    ) {
        if (commitToAiInlineBufferIfActive(text = text, cursorLeftOffset = 0, playFeedback = playFeedback)) {
            return
        }
        if (playFeedback) {
            performKeyFeedback(strong = false)
        }
        val ic = currentInputConnection ?: return
        val existingSelection = readSelectedTextSafely()
        ic.beginBatchEdit()
        ic.commitText(text, 1)
        ic.endBatchEdit()

        if (text.isNotBlank()) {
            typingController.recordExternalCommit(text)
        }

        if (markManualEdit) {
            recordManualEditTouch()
            recordKeyboardCommitStatsIfEligible(text)
        }

        if (recordUndo) {
            val undo = ImeLogic.createUndoSnapshot(
                committedText = text,
                replacedSelection = existingSelection
            )
            pushUndoSnapshot(undo)
            _imeState.update {
                it.copy(
                    undoSnapshot = undoStack.firstOrNull(),
                    rawSelectedText = "",
                    ignoreSelectionForThisTurn = false
                )
            }
        }
        syncCurrentEditorText()
    }

    override fun commitTextWithCursorOffset(
        text: String,
        cursorLeftOffset: Int,
        recordUndo: Boolean,
        markManualEdit: Boolean,
        playFeedback: Boolean
    ) {
        val clampedLeft = cursorLeftOffset.coerceIn(0, text.length)
        if (commitToAiInlineBufferIfActive(text = text, cursorLeftOffset = clampedLeft, playFeedback = playFeedback)) {
            return
        }
        if (clampedLeft <= 0) {
            commitDirectText(text, recordUndo, markManualEdit, playFeedback)
            return
        }
        if (playFeedback) {
            performKeyFeedback(strong = false)
        }
        val ic = currentInputConnection ?: return
        val existingSelection = readSelectedTextSafely()
        val leftLen = text.length - clampedLeft
        val rightPart = text.substring(leftLen)
        val cursorBefore = runCatching {
            ic.getExtractedText(ExtractedTextRequest(), 0)?.selectionStart?.takeIf { it >= 0 }
        }.getOrNull()
        ic.beginBatchEdit()
        ic.commitText(text, 1)
        val cursorAfter = runCatching {
            ic.getExtractedText(ExtractedTextRequest(), 0)?.selectionStart?.takeIf { it >= 0 }
        }.getOrNull()
        val targetCursor: Int? = when {
            cursorBefore != null && cursorAfter != null &&
                cursorAfter != cursorBefore && cursorAfter >= rightPart.length ->
                cursorAfter - rightPart.length
            cursorBefore != null ->
                cursorBefore + leftLen
            cursorAfter != null && cursorAfter >= text.length ->
                cursorAfter - rightPart.length
            else -> null
        }
        if (targetCursor != null && targetCursor >= 0) {
            runCatching { ic.setSelection(targetCursor, targetCursor) }
        } else {
            val steps = rightPart.codePointCount(0, rightPart.length).coerceAtLeast(1)
            repeat(steps) {
                runCatching {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT))
                }
            }
        }
        ic.endBatchEdit()

        if (text.isNotBlank()) {
            typingController.recordExternalCommit(text)
        }
        if (markManualEdit) {
            recordManualEditTouch()
            recordKeyboardCommitStatsIfEligible(text)
        }
        if (recordUndo) {
            val undo = ImeLogic.createUndoSnapshot(
                committedText = text,
                replacedSelection = existingSelection
            )
            pushUndoSnapshot(undo)
            _imeState.update {
                it.copy(
                    undoSnapshot = undoStack.firstOrNull(),
                    rawSelectedText = "",
                    ignoreSelectionForThisTurn = false
                )
            }
        }
        syncCurrentEditorText()
    }

    override fun executeDirectCommand(commandType: DirectCommandType) {
        when (commandType) {
            DirectCommandType.OPEN_HELP_ME_WRITE -> openHelpMeWriteFromCommand()
            DirectCommandType.OPEN_ASK_AI -> voiceController.openAskAiCardPanel()
            DirectCommandType.OPEN_QUICK_ADD_WORD -> {
                if (typingController.activeEngine is CodetableEnhancedInputEngine) {
                    typingController.togglePhraseRecording()
                } else {
                    com.typefree.ime.ui.screens.ClipboardAndPhrasesNavigator.openInHostApp(
                        context = this,
                        editPhraseId = com.typefree.ime.ui.screens.ClipboardAndPhrasesNavigator.EDIT_ID_NEW,
                        fromBackgroundService = true
                    )
                }
            }
            DirectCommandType.TOGGLE_SIMPLIFICATION -> {
                val dm = TypeFreeApp.instance.rimeDataManager
                val next = !dm.rimeBridge.getOption("simplification")
                dm.rimeBridge.setOption("simplification", next)
                showQuickActionToast(if (next) "繁體中文模式" else "简体中文模式")
            }
            DirectCommandType.TOGGLE_SINGLE_CHAR_MODE -> toggleSingleCharMode()
            DirectCommandType.TOGGLE_FULL_CODE_DICT -> {
                val dm = TypeFreeApp.instance.rimeDataManager
                val next = typingController.codetableEnhancedEngine
                    ?.subDictToggleManager
                    ?.toggleFullCodeDict(dm.activeSchemaProfile.schemaId) ?: false
                showQuickActionToast(if (next) "✓ 全码字词库已开启" else "✓ 全码字词库已关闭")
            }
            DirectCommandType.TOGGLE_ASCII_PUNCT -> {
                val dm = TypeFreeApp.instance.rimeDataManager
                val next = !dm.rimeBridge.getOption("ascii_punct")
                dm.rimeBridge.setOption("ascii_punct", next)
                showQuickActionToast(if (next) "英文标点 (.)" else "中文标点 (。)")
            }
            DirectCommandType.TRIGGER_DUAL_LOOKUP -> {
                typingController.codetableEnhancedEngine?.triggerDualLookup()
            }
        }
    }

    override fun executeCommitAction(action: CommitAction) {
        when (action) {
            is CommitAction.OpenUrl -> com.typefree.ime.ime.engine.AndroidDirectCommandUrlLauncher.openSafeUrl(
                context = this,
                rawUrl = action.url,
                onCopyFallback = ::copyTextToClipboard,
                onToast = ::showQuickActionToast
            )
            is CommitAction.Command -> executeDirectCommand(action.commandType)
            is CommitAction.EditorAction,
            is CommitAction.EditorSequence -> {
                val exec = androidCommitExecutor ?: AndroidCommitExecutor(
                    connectionProvider = ::resolveActiveBatchConnection,
                    onCopyClipboard = { code, toast ->
                        copyTextToClipboard(code)
                        showQuickActionToast(toast)
                    },
                    onDirectCommand = { cmd -> executeDirectCommand(cmd) },
                    onOpenUrl = { url ->
                        com.typefree.ime.ime.engine.AndroidDirectCommandUrlLauncher.openSafeUrl(
                            context = this,
                            rawUrl = url,
                            onCopyFallback = ::copyTextToClipboard,
                            onToast = ::showQuickActionToast
                        )
                    }
                )
                exec.execute(
                    action = action,
                    profile = TypeFreeApp.instance.rimeDataManager.activeSchemaProfile,
                    feedToAutoLearn = false
                )
            }
            is CommitAction.PairedText -> commitTextWithCursorOffset(
                text = action.left + action.right,
                cursorLeftOffset = action.right.length,
                recordUndo = true,
                markManualEdit = false,
                playFeedback = false
            )
            is CommitAction.PlainText -> if (action.text.isNotEmpty()) {
                commitDirectText(
                    text = action.text,
                    recordUndo = true,
                    markManualEdit = false,
                    playFeedback = false
                )
            }
            else -> {}
        }
    }

    private fun commitExpandedCommonPhrase(template: String) {
        if (template.isEmpty()) return
        if (com.typefree.ime.data.SnippetMatcher.isDesktopOnlySnippetContent(template)) return
        if (_imeState.value.isFlypyComposing) {
            typingController.resetComposing()
        }
        freshClipBannerJob?.cancel()
        _imeState.update { it.copy(freshClipboardBannerItem = null) }
        val curr = _imeState.value
        val isPrivate = repository.settings.value.manualIncognitoMode ||
            curr.isIncognitoMode ||
            ImeLogic.isPasswordEditorInputType(curr.currentInputType)
        val clip = if (isPrivate) "" else readSystemClipboardText()
        val expanded = com.typefree.ime.data.SnippetMatcher.expandPhraseTemplate(
            template = template,
            clipboardText = clip,
            incognito = isPrivate
        )
        if (expanded.text.isEmpty()) return
        val leftOffset = if (expanded.hasCursorMarker) expanded.rightPart.length else 0
        commitTextWithCursorOffset(
            text = expanded.text,
            cursorLeftOffset = leftOffset,
            recordUndo = true,
            markManualEdit = true,
            playFeedback = true
        )
        val lang = AppStrings.resolveLang(repository.settings.value.appLanguage)
        showQuickActionToast(AppStrings.pick(lang, "✓ 已插入常用语", "✓ Inserted phrase", "✓ 已插入常用語"))
    }

    override fun currentEditorFieldId(): Int = currentEditorFieldId

    private fun recordKeyboardCommitStatsIfEligible(text: String) {
        if (text.isBlank()) return
        val stateSnap = _imeState.value
        val settingsSnap = repository.settings.value
        if (!settingsSnap.inputStatsEnabled ||
            settingsSnap.manualIncognitoMode ||
            stateSnap.isIncognitoMode ||
            ImeLogic.isPasswordEditorInputType(stateSnap.currentInputType)
        ) {
            return
        }
        repository.dailyStatsStore.recordKeyboardCommit(
            charCount = text.length,
            schemeKey = SchemeStatsKeys.fromInputScheme(
                scheme = settingsSnap.inputScheme,
                isChineseMode = stateSnap.isFlypyChineseMode
            ),
            appName = stateSnap.targetAppName
        )
    }

    override fun onDictationCommittedForAutoLearn(fullBufferAfterCommit: String) {
        if (_imeState.value.isIncognitoMode) return
        lastDictatedFullText = fullBufferAfterCommit
        lastDictatedAtMs = System.currentTimeMillis()
        hasManualEditSinceDictation = false
    }

    override fun clearAutoLearnBaseline() {
        lastDictatedFullText = null
        hasManualEditSinceDictation = false
    }

    override fun recordManualEditTouch() {
        val baseline = lastDictatedFullText ?: return
        if (baseline.isBlank()) return
        if (System.currentTimeMillis() - lastDictatedAtMs <= ImeLogic.AUTO_LEARN_WINDOW_MS) {
            hasManualEditSinceDictation = true
        } else {
            lastDictatedFullText = null
            hasManualEditSinceDictation = false
        }
    }

    override fun tryAutoLearnFromRecentEdit() {
        if (_imeState.value.isIncognitoMode || !typingController.activeAllowsAutoLearn) {
            clearAutoLearnBaseline()
            return
        }
        val before = lastDictatedFullText ?: return
        val now = System.currentTimeMillis()
        if (now - lastDictatedAtMs > ImeLogic.AUTO_LEARN_WINDOW_MS) {
            lastDictatedFullText = null
            hasManualEditSinceDictation = false
            return
        }
        if (!hasManualEditSinceDictation) return

        val after = readFullEditorTextSafely()
        if (after.isBlank() || after == before) return

        val learnedEntry = repository.learnCorrectionFromDiff(
            beforeText = before,
            afterText = after
        )
        if (learnedEntry != null) {
            lastDictatedFullText = after
            hasManualEditSinceDictation = false
            showAutoLearnedToast(learnedEntry.term)
        }
    }

    private fun showAutoLearnedToast(term: String) {
        autoLearnToastJob?.cancel()
        _imeState.update {
            it.copy(autoLearnedToastTerm = term)
        }
        autoLearnToastJob = serviceScope.launch {
            delay(3200L)
            _imeState.update { curr ->
                if (curr.autoLearnedToastTerm == term) {
                    curr.copy(autoLearnedToastTerm = null)
                } else {
                    curr
                }
            }
        }
    }

    fun performUndo() {
        if (_imeState.value.isFlypyComposing && typingController.clearComposing()) {
            performKeyFeedback(strong = false)
            showQuickActionToast("已清码")
            return
        }

        val snapshot = undoStack.removeFirstOrNull() ?: _imeState.value.undoSnapshot
        if (snapshot == null) {
            performKeyFeedback(strong = false)
            if (_imeState.value.tabMode == KeyboardTabMode.VOICE) {
                _imeState.update {
                    it.copy(voicePhase = VoicePhase.SuccessToast(preview = "暂无可撤回内容", latencyMs = 0L))
                }
                voiceController.scheduleToastReset()
            } else {
                showQuickActionToast("暂无可撤回内容")
            }
            return
        }
        val ic = currentInputConnection ?: return
        performKeyFeedback(strong = true)

        clearAutoLearnBaseline()

        val wasEditorEmptyBeforeRestore = snapshot.isClearAllSnapshot &&
            runCatching { ic.getTextBeforeCursor(8, 0).isNullOrEmpty() && ic.getTextAfterCursor(8, 0).isNullOrEmpty() }
                .getOrDefault(false)
        ic.beginBatchEdit()
        val currentlySelected = readSelectedTextSafely()
        if (currentlySelected.isNotEmpty() && currentlySelected.length == snapshot.insertedTextLength) {
            ic.commitText(snapshot.replacedOriginalText, 1)
        } else {
            if (snapshot.insertedTextLength > 0) {
                ic.deleteSurroundingText(snapshot.insertedTextLength, 0)
            }
            if (snapshot.replacedOriginalText.isNotEmpty()) {
                ic.commitText(snapshot.replacedOriginalText, 1)
            }
            if (wasEditorEmptyBeforeRestore && snapshot.restoredSelectionEnd != null) {
                val targetSel = snapshot.restoredSelectionEnd.coerceIn(0, snapshot.replacedOriginalText.length)
                ic.setSelection(targetSel, targetSel)
            }
        }
        ic.endBatchEdit()
        syncCurrentEditorText()

        val voiceToastText = if (snapshot.isClearAllSnapshot) "已恢复清空内容" else "已撤销上次输入"
        val qwertyToastText = if (snapshot.isClearAllSnapshot) "↶ 已恢复清空内容" else "↶ 已撤回上屏"
        _imeState.update {
            it.copy(
                undoSnapshot = undoStack.firstOrNull(),
                voicePhase = if (it.tabMode == KeyboardTabMode.VOICE) {
                    VoicePhase.SuccessToast(preview = voiceToastText, latencyMs = 0L)
                } else {
                    it.voicePhase
                }
            )
        }
        if (_imeState.value.tabMode == KeyboardTabMode.VOICE) {
            voiceController.scheduleToastReset()
        } else {
            showQuickActionToast(qwertyToastText)
        }
    }

    fun clearCurrentInputBox() {
        if (_imeState.value.isFlypyComposing) {
            typingController.clearComposing()
        }
        if (_imeState.value.isAiInlineInputActive) {
            performKeyFeedback(strong = true)
            _imeState.update { it.copy(aiInlineInputBuffer = "", aiInlineInputCursor = 0) }
            return
        }
        val ic = currentInputConnection ?: return
        val extracted = runCatching {
            ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        }.getOrNull()
        val extractedText = extracted?.text?.toString()
        val beforeText = if (extractedText == null) {
            runCatching { ic.getTextBeforeCursor(8000, 0)?.toString().orEmpty() }.getOrDefault("")
        } else {
            ""
        }
        val afterText = if (extractedText == null) {
            runCatching { ic.getTextAfterCursor(8000, 0)?.toString().orEmpty() }.getOrDefault("")
        } else {
            ""
        }
        val fullText = extractedText ?: (beforeText + afterText)
        if (fullText.isEmpty()) {
            performKeyFeedback(strong = false)
            showQuickActionToast("输入框已为空")
            return
        }

        performKeyFeedback(strong = true)
        clearAutoLearnBaseline()
        val originalCursor = (extracted?.selectionEnd?.takeIf { it >= 0 } ?: beforeText.length)
            .coerceIn(0, fullText.length)
        val snapshot = UndoSnapshot(
            insertedTextLength = 0,
            replacedOriginalText = fullText,
            isClearAllSnapshot = true,
            restoredSelectionEnd = originalCursor
        )
        undoStack.addFirst(snapshot)
        while (undoStack.size > 10) {
            undoStack.removeLast()
        }

        ic.beginBatchEdit()
        if (extractedText != null) {
            ic.setSelection(0, extractedText.length)
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(beforeText.length, afterText.length)
        }
        ic.endBatchEdit()
        syncCurrentEditorText()

        _imeState.update { it.copy(undoSnapshot = undoStack.firstOrNull()) }
        showQuickActionToast("已清空输入框（下滑回退键可恢复）")
    }

    private fun toggleStylePicker() {
        performKeyFeedback(strong = false)
        _imeState.update {
            it.copy(
                isStylePickerExpanded = !it.isStylePickerExpanded,
                isPunctuationStripOpen = false,
                isHistoryDrawerOpen = false
            )
        }
    }

    private fun selectAutoStyle() {
        performKeyFeedback(strong = false)
        repository.updateSettings {
            it.copy(selectedManualStyleId = "auto", appAwareToneEnabled = true)
        }
        _imeState.update { it.copy(isStylePickerExpanded = false) }
    }

    private fun selectManualStyle(style: ToneStyle) {
        performKeyFeedback(strong = false)
        repository.updateSettings {
            it.copy(selectedManualStyleId = style.id)
        }
        _imeState.update { it.copy(isStylePickerExpanded = false) }
    }

    // -------------------------------------------------------------------------
    // Auxiliary Keyboard Actions (Hide, Switch IME, Select All, Open Host App)
    // -------------------------------------------------------------------------

    fun hideKeyboardSelf() {
        performKeyFeedback(strong = false)
        if (_imeState.value.isToolPanelOpen) {
            _imeState.update { it.copy(isToolPanelOpen = false) }
        }
        tryAutoLearnFromRecentEdit()
        try {
            requestHideSelf(0)
        } catch (_: Exception) {
        }
    }

    fun switchKeyboard() {
        performKeyFeedback(strong = false)
        tryAutoLearnFromRecentEdit()
        val switched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                switchToPreviousInputMethod()
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
        if (!switched) {
            showImePicker()
        }
    }

    fun showImePicker() {
        performKeyFeedback(strong = false)
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        } catch (_: Exception) {
        }
    }

    fun selectAllText() {
        performKeyFeedback(strong = false)
        try {
            currentInputConnection?.performContextMenuAction(android.R.id.selectAll)
        } catch (_: Exception) {
        }
    }

    fun insertSpace() {
        typingController.insertSpace()
    }

    fun deleteBackward() {
        typingController.deleteBackward()
    }

    fun openHostApp(tabIndex: Int = AppDestinations.TAB_HOME, subTabIndex: Int? = null) {
        performKeyFeedback(strong = false)
        tryAutoLearnFromRecentEdit()
        try {
            val intent = Intent().apply {
                setClassName(packageName, "com.typefree.ime.MainActivity")
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra(AppDestinations.EXTRA_OPEN_TAB, tabIndex)
                if (subTabIndex != null) {
                    putExtra(AppDestinations.EXTRA_SETTINGS_SUBTAB, subTabIndex)
                }
            }
            startActivity(intent)
            requestHideSelf(0)
        } catch (_: Exception) {
        }
    }

    // -------------------------------------------------------------------------
    // Built-in IME Clipboard Manager & Smart Quick-Paste Actions
    // -------------------------------------------------------------------------

    override fun syncSystemClipboardIfNeeded(allowFreshBanner: Boolean) {
        val stateSnapshot = _imeState.value
        if (stateSnapshot.isIncognitoMode) return
        val currentSettings = repository.settings.value
        if (!currentSettings.clipboardEnabled) return

        val cm = clipboardManager
            ?: (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager).also {
                clipboardManager = it
            }
            ?: return
        val showFreshBanner = allowFreshBanner && currentSettings.clipboardQuickPasteSuggestion

        clipboardSyncJob?.cancel()
        clipboardSyncJob = serviceScope.launch(Dispatchers.IO) {
            val clip = runCatching { cm.primaryClip }.getOrNull() ?: return@launch
            if (clip.itemCount <= 0) return@launch

            // Respect Android 13+ EXTRA_IS_SENSITIVE so password-manager secrets are not persisted
            val isSensitive = runCatching {
                clip.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) ?: false
            }.getOrDefault(false)
            if (isSensitive) return@launch

            val rawText = runCatching {
                clip.getItemAt(0)?.coerceToText(this@TypeFreeInputMethodService)?.toString().orEmpty()
            }.getOrDefault("")
            val normalized = rawText.trim()
            if (normalized.isEmpty()) return@launch

            if (normalized == lastObservedSystemClip) return@launch
            lastObservedSystemClip = normalized

            val savedEntry = repository.recordClipboardText(rawText) ?: return@launch
            if (showFreshBanner && !_imeState.value.isClipboardOpen) {
                withContext(Dispatchers.Main) {
                    if (_imeState.value.isClipboardOpen) return@withContext
                    freshClipBannerJob?.cancel()
                    _imeState.update { it.copy(freshClipboardBannerItem = savedEntry) }
                    freshClipBannerJob = serviceScope.launch {
                        delay(45_000L)
                        _imeState.update { curr ->
                            if (curr.freshClipboardBannerItem?.id == savedEntry.id) {
                                curr.copy(freshClipboardBannerItem = null)
                            } else {
                                curr
                            }
                        }
                    }
                }
            }
        }
    }

    private fun openClipboardPanel() {
        performKeyFeedback(strong = false)
        if (_imeState.value.isFlypyComposing) {
            typingController.resetComposing()
        } else {
            typingController.onPanelSwitched()
        }
        voiceController.stopRecordingOnTabSwitchOrWindowHidden()
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        freshClipBannerJob?.cancel()
        _imeState.update { prev ->
            prev.copy(
                isClipboardOpen = true,
                isExpressionPanelOpen = false,
                isToolPanelOpen = false,
                isToolPanelHeightExpanded = false,
                isInlineResizeActive = false,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false,
                freshClipboardBannerItem = null,
                voicePhase = if (prev.voicePhase is VoicePhase.Recording) VoicePhase.Idle else prev.voicePhase,
                isStylePickerExpanded = false,
                isPunctuationStripOpen = false
            )
        }
        // Sync system clipboard asynchronously off the UI thread so the panel renders on the very next frame.
        syncSystemClipboardIfNeeded(allowFreshBanner = false)
    }

    private fun closeClipboardPanel() {
        performKeyFeedback(strong = false)
        _imeState.update { it.copy(isClipboardOpen = false) }
    }

    private fun openExpressionPanel(tab: ExpressionTab) {
        performKeyFeedback(strong = false)
        typingController.dismissT9QuickPunctuation()
        if (_imeState.value.isFlypyComposing) {
            typingController.flushFlypyComposing()
        } else {
            typingController.onPanelSwitched()
        }
        voiceController.stopRecordingOnTabSwitchOrWindowHidden()
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        _imeState.update { prev ->
            prev.copy(
                isExpressionPanelOpen = true,
                activeExpressionTab = tab,
                isClipboardOpen = false,
                isToolPanelOpen = false,
                isToolPanelHeightExpanded = false,
                isInlineResizeActive = false,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false,
                voicePhase = if (prev.voicePhase is VoicePhase.Recording) VoicePhase.Idle else prev.voicePhase,
                isStylePickerExpanded = false,
                isPunctuationStripOpen = false
            )
        }
    }

    private fun closeExpressionPanel() {
        performKeyFeedback(strong = false)
        _imeState.update { it.copy(isExpressionPanelOpen = false) }
    }

    private fun selectExpressionTab(tab: ExpressionTab) {
        _imeState.update { it.copy(activeExpressionTab = tab) }
    }

    private fun commitExpressionEmoji(glyph: String, baseGlyph: String?) {
        if (glyph.isEmpty()) return
        commitDirectText(
            text = glyph,
            recordUndo = true,
            markManualEdit = true,
            playFeedback = true
        )
        val curr = _imeState.value
        val isPrivate = repository.settings.value.manualIncognitoMode ||
            curr.isIncognitoMode ||
            ImeLogic.isPasswordEditorInputType(curr.currentInputType)
        if (!isPrivate) {
            repository.recordRecentEmoji(glyph = glyph, baseGlyph = baseGlyph)
        }
    }

    private fun dismissFreshClipboardBanner() {
        performKeyFeedback(strong = false)
        freshClipBannerJob?.cancel()
        _imeState.update { it.copy(freshClipboardBannerItem = null) }
    }

    private fun pasteFromClipboard(text: String) {
        if (text.isEmpty()) return
        if (_imeState.value.isFlypyComposing) {
            typingController.resetComposing()
        }
        freshClipBannerJob?.cancel()
        _imeState.update { it.copy(freshClipboardBannerItem = null) }
        commitDirectText(
            text = text,
            recordUndo = true,
            markManualEdit = true,
            playFeedback = true
        )
        showQuickActionToast("✓ 已粘贴")
    }

    private fun togglePinClipboardEntry(id: String) {
        performKeyFeedback(strong = false)
        val target = repository.clipboardItems.value.firstOrNull { it.id == id }
        if (target != null) {
            val added = repository.toggleCommonPhraseFromClipboard(target.text)
            val lang = AppStrings.resolveLang(repository.settings.value.appLanguage)
            showQuickActionToast(
                if (added) AppStrings.pick(lang, "📌 已存入常用语", "📌 Saved to Phrases", "📌 已存入常用語")
                else AppStrings.pick(lang, "已移出常用语", "Removed from Phrases", "已移出常用語")
            )
        } else {
            repository.togglePinClipboardItem(id)
        }
    }

    private fun deleteClipboardEntry(id: String) {
        performKeyFeedback(strong = false)
        repository.deleteClipboardItem(id)
        if (_imeState.value.freshClipboardBannerItem?.id == id) {
            freshClipBannerJob?.cancel()
            _imeState.update { it.copy(freshClipboardBannerItem = null) }
        }
    }

    private fun clearUnpinnedClipboardEntries() {
        performKeyFeedback(strong = true)
        repository.clearUnpinnedClipboardItems()
        _imeState.update { curr ->
            if (curr.freshClipboardBannerItem?.isPinned == true) {
                curr
            } else {
                curr.copy(freshClipboardBannerItem = null)
            }
        }
        showQuickActionToast("✓ 已清空未置顶记录")
    }

    private fun saveCurrentSelectionToClipboard() {
        val selected = readSelectedTextSafely().ifBlank { _imeState.value.rawSelectedText }
        if (selected.isBlank()) return
        performKeyFeedback(strong = true)
        lastObservedSystemClip = selected.trim()
        repository.saveTextAsCommonPhrase(selected)
        val lang = AppStrings.resolveLang(repository.settings.value.appLanguage)
        showQuickActionToast(AppStrings.pick(lang, "📌 已存为常用语", "📌 Saved to Phrases", "📌 已存為常用語"))
    }

    private fun enableClipboardFromKeyboard() {
        performKeyFeedback(strong = false)
        repository.updateSettings { it.copy(clipboardEnabled = true) }
        lastObservedSystemClip = null
        syncSystemClipboardIfNeeded(allowFreshBanner = false)
    }

    private fun openClipboardPreferencesInHostApp(editPhraseId: String? = null) {
        performKeyFeedback(strong = false)
        tryAutoLearnFromRecentEdit()
        com.typefree.ime.ui.screens.ClipboardAndPhrasesNavigator.openInHostApp(
            context = this,
            editPhraseId = editPhraseId,
            fromBackgroundService = true
        )
        requestHideSelf(0)
    }

    // -------------------------------------------------------------------------
    // Tool Panel (4x2 Grid) & Prediction / AI Completion Slot Actions
    // -------------------------------------------------------------------------

    private fun toggleToolPanel() {
        performKeyFeedback(strong = false)
        val willOpen = !_imeState.value.isToolPanelOpen
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        if (willOpen) {
            if (_imeState.value.isFlypyComposing) {
                typingController.resetComposing()
            } else {
                typingController.onPanelSwitched()
            }
            voiceController.stopRecordingOnTabSwitchOrWindowHidden()
        }
        _imeState.update { prev ->
            prev.copy(
                isToolPanelOpen = willOpen,
                isToolPanelHeightExpanded = false,
                isInlineResizeActive = false,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0,
                isToolPanelSchemeExpanded = false,
                isToolPanelDoublePinyinSubOpen = false,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false,
                isClipboardOpen = false,
                isExpressionPanelOpen = false,
                voicePhase = if (willOpen && prev.voicePhase is VoicePhase.Recording) VoicePhase.Idle else prev.voicePhase,
                isStylePickerExpanded = false,
                isPunctuationStripOpen = false
            )
        }
    }

    private fun toggleToolPanelHeight() {
        performKeyFeedback(strong = false)
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        _imeState.update {
            val next = !it.isToolPanelHeightExpanded
            it.copy(
                isToolPanelHeightExpanded = next,
                isToolPanelSchemeExpanded = false,
                isToolPanelDoublePinyinSubOpen = false,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false
            )
        }
    }

    private fun toggleToolPanelScheme() {
        performKeyFeedback(strong = false)
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        _imeState.update {
            val next = !it.isToolPanelSchemeExpanded
            it.copy(
                isToolPanelSchemeExpanded = next,
                isToolPanelDoublePinyinSubOpen = false,
                isToolPanelHeightExpanded = false,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false
            )
        }
    }

    private fun toggleToolPanelDoublePinyinSub() {
        performKeyFeedback(strong = false)
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        _imeState.update {
            it.copy(
                isToolPanelSchemeExpanded = true,
                isToolPanelDoublePinyinSubOpen = !it.isToolPanelDoublePinyinSubOpen,
                isToolPanelHeightExpanded = false,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false
            )
        }
    }

    private fun toggleToolPanelTextEdit() {
        performKeyFeedback(strong = false)
        val curr = _imeState.value
        val currentlyOpen = curr.isToolPanelOpen && curr.isToolPanelTextEditExpanded
        if (currentlyOpen) {
            val closeEntirePanel = textEditOpenedDirectlyFromTopBar
            textEditPanelController.reset()
            textEditOpenedDirectlyFromTopBar = false
            _imeState.update {
                it.copy(
                    isToolPanelOpen = !closeEntirePanel,
                    isToolPanelTextEditExpanded = false,
                    isTextEditSelectionMode = false
                )
            }
            return
        }

        textEditOpenedDirectlyFromTopBar = !curr.isToolPanelOpen
        if (curr.isFlypyComposing) {
            typingController.flushFlypyComposing()
        } else {
            typingController.onPanelSwitched()
        }
        voiceController.stopRecordingOnTabSwitchOrWindowHidden()
        textEditPanelController.reset()
        val initialSelectedCount = textEditPanelController.currentSelectedCharCount(currentInputConnection)
        _imeState.update { prev ->
            prev.copy(
                isToolPanelOpen = true,
                isToolPanelHeightExpanded = false,
                isInlineResizeActive = false,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0,
                isToolPanelSchemeExpanded = false,
                isToolPanelDoublePinyinSubOpen = false,
                isToolPanelTextEditExpanded = true,
                isTextEditSelectionMode = false,
                textEditSelectedCharCount = initialSelectedCount,
                isClipboardOpen = false,
                isExpressionPanelOpen = false,
                voicePhase = if (prev.voicePhase is VoicePhase.Recording) VoicePhase.Idle else prev.voicePhase,
                isStylePickerExpanded = false,
                isPunctuationStripOpen = false
            )
        }
    }

    private fun executeTextEditCommand(command: TextEditPanelCommand) {
        if (_imeState.value.isFlypyComposing) {
            typingController.flushFlypyComposing()
        }
        when (command) {
            TextEditPanelCommand.MOVE_LEFT,
            TextEditPanelCommand.MOVE_RIGHT,
            TextEditPanelCommand.MOVE_UP,
            TextEditPanelCommand.MOVE_DOWN,
            TextEditPanelCommand.BACKSPACE -> performTieredHaptic(HapticTier.CURSOR_TICK)
            TextEditPanelCommand.CLEAR_ALL,
            TextEditPanelCommand.CUT,
            TextEditPanelCommand.SELECT_ALL -> performTieredHaptic(HapticTier.GESTURE_CONFIRM)
            else -> performKeyFeedback(strong = false)
        }
        val lang = AppStrings.resolveLang(repository.settings.value.appLanguage)
        val result = textEditPanelController.execute(
            command = command,
            ic = currentInputConnection,
            lang = lang,
            readClipboardText = ::readSystemClipboardText,
            onCommitFallbackPaste = { clipText ->
                commitDirectText(
                    text = clipText,
                    recordUndo = true,
                    markManualEdit = true,
                    playFeedback = false
                )
            },
            onNativePasteSucceeded = {
                recordManualEditTouch()
                syncCurrentEditorText()
            },
            onCutOrDelete = {
                recordManualEditTouch()
                syncCurrentEditorText()
            },
            onClipboardMutated = {
                syncSystemClipboardIfNeeded(allowFreshBanner = false)
            },
            onFallbackUndo = {
                if (undoStack.isNotEmpty() || _imeState.value.undoSnapshot != null) {
                    performUndo()
                    true
                } else {
                    false
                }
            },
            onClearAll = {
                clearCurrentInputBox()
            }
        )
        _imeState.update {
            it.copy(
                isTextEditSelectionMode = result.isSelectionMode,
                textEditSelectedCharCount = result.selectedCharCount
            )
        }
        result.toastMessage?.takeIf { it.isNotBlank() }?.let(::showQuickActionToast)
    }

    private fun selectKeyboardHeightLevel(level: Int) {
        val clamped = level.coerceIn(KeyboardMetrics.MIN_LEVEL, KeyboardMetrics.MAX_LEVEL)
        performKeyFeedback(strong = false)
        repository.updateSettings { it.copy(keyboardHeightLevel = clamped, keyboardHeightScale = -1f) }
        _imeState.update { it.copy(activeHeightLevel = clamped) }
        requestRefreshImeInsets()
    }

    private fun selectKeyboardHeightMode(mode: KeyboardHeightMode) {
        performKeyFeedback(strong = false)
        repository.updateSettings { it.copy(keyboardHeightMode = mode) }
        _imeState.update { it.copy(activeHeightMode = mode) }
        requestRefreshImeInsets()
    }

    private fun selectKeyboardLiftLevel(liftLevel: Int) {
        val clamped = liftLevel.coerceIn(KeyboardMetrics.MIN_LIFT_LEVEL, KeyboardMetrics.MAX_LIFT_LEVEL)
        val liftDp = KeyboardMetrics.liftDpForLevel(clamped)
        selectKeyboardBottomLiftDp(liftDp)
    }

    private fun selectKeyboardBottomLiftDp(bottomLiftDp: Int) {
        val clampedDp = bottomLiftDp.coerceIn(
            KeyboardMetrics.MIN_BOTTOM_LIFT_DP,
            KeyboardMetrics.MAX_BOTTOM_LIFT_DP
        )
        val nearestLevel = (clampedDp / 8).coerceIn(
            KeyboardMetrics.MIN_LIFT_LEVEL,
            KeyboardMetrics.MAX_LIFT_LEVEL
        )
        performKeyFeedback(strong = false)
        repository.updateSettings {
            it.copy(
                keyboardLiftLevel = nearestLevel,
                keyboardBottomLiftDp = clampedDp
            )
        }
        _imeState.update {
            it.copy(
                activeLiftLevel = nearestLevel,
                activeBottomLiftDp = clampedDp
            )
        }
        requestRefreshImeInsets()
    }

    private fun selectKeyboardSideMarginDp(sideMarginDp: Int) {
        val clampedDp = sideMarginDp.coerceIn(
            KeyboardMetrics.MIN_SIDE_MARGIN_DP,
            KeyboardMetrics.MAX_SIDE_MARGIN_DP
        )
        performKeyFeedback(strong = false)
        repository.updateSettings { it.copy(keyboardSideMarginDp = clampedDp) }
        requestRefreshImeInsets()
    }

    private fun selectCandidateFontScale(scale: CandidateFontScale) {
        performKeyFeedback(strong = false)
        repository.updateSettings { it.copy(candidateFontScale = scale) }
        _imeState.update { it.copy(activeCandidateFontScale = scale) }
        requestRefreshImeInsets()
    }

    private fun resetKeyboardAdjustments() {
        performKeyFeedback(strong = true)
        repository.updateSettings {
            it.copy(
                keyboardHeightLevel = KeyboardMetrics.DEFAULT_LEVEL,
                keyboardHeightScale = -1f,
                keyboardLiftLevel = KeyboardMetrics.DEFAULT_LIFT_LEVEL,
                keyboardBottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                keyboardSideMarginDp = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP,
                candidateFontScale = CandidateFontScale.STANDARD
            )
        }
        _imeState.update {
            it.copy(
                activeHeightLevel = KeyboardMetrics.DEFAULT_LEVEL,
                activeLiftLevel = KeyboardMetrics.DEFAULT_LIFT_LEVEL,
                activeBottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                activeCandidateFontScale = CandidateFontScale.STANDARD
            )
        }
        requestRefreshImeInsets()
    }

    private fun isCompactLandscapeViewportNow(): Boolean {
        val cfg = resources.configuration
        return KeyboardMetrics.isCompactLandscapeViewport(
            isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE,
            screenHeightDp = cfg.screenHeightDp
        )
    }

    private fun openTopBarAdjust() {
        if (_imeState.value.isInlineResizeActive) {
            cancelInlineKeyboardResize()
            return
        }
        if (isCompactLandscapeViewportNow()) {
            performKeyFeedback(strong = false)
            _imeState.update {
                val reopenAdjust = !it.isToolPanelOpen || !it.isToolPanelHeightExpanded
                it.copy(
                    isToolPanelOpen = reopenAdjust,
                    isToolPanelHeightExpanded = reopenAdjust,
                    isToolPanelSchemeExpanded = false,
                    isToolPanelDoublePinyinSubOpen = false,
                    isToolPanelTextEditExpanded = false,
                    isTextEditSelectionMode = false,
                    isClipboardOpen = false,
                    isExpressionPanelOpen = false
                )
            }
            return
        }
        enterInlineKeyboardResize()
    }

    private fun enterInlineKeyboardResize() {
        val cfg = resources.configuration
        val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        val screenWidthDp = cfg.screenWidthDp
        val screenHeightDp = cfg.screenHeightDp
        val systemFontScale = cfg.fontScale
        if (KeyboardMetrics.isCompactLandscapeViewport(isLandscape, screenHeightDp)) {
            // Compact landscape keeps the classic adjust sub-panel and never enters drag overlay
            toggleToolPanelHeight()
            return
        }
        val settingsSnap = repository.settings.value
        val currentScale = settingsSnap.resolvedHeightScale()
        val currentLiftDp = settingsSnap.resolvedBottomLiftDp()
        val currentSideMarginDp = settingsSnap.resolvedSideMarginDp()
        val entryMetrics = KeyboardMetrics.fromSettings(
            settings = settingsSnap,
            isLandscape = isLandscape,
            screenWidthDp = screenWidthDp,
            systemFontScale = systemFontScale,
            screenHeightDp = screenHeightDp
        )
        val stageHeightDp = KeyboardMetrics.maxInlineResizeStageHeightDp(
            isLandscape = isLandscape,
            showNumberRow = settingsSnap.qwertyShowNumberRow,
            candidateFontScale = settingsSnap.candidateFontScale,
            screenWidthDp = screenWidthDp,
            systemFontScale = systemFontScale,
            screenHeightDp = screenHeightDp
        ).coerceAtLeast(kotlin.math.round(entryMetrics.frameHeight.value).toInt())

        performKeyFeedback(strong = false)
        textEditPanelController.reset()
        textEditOpenedDirectlyFromTopBar = false
        typingController.resetComposing()
        _imeState.update {
            it.copy(
                tabMode = KeyboardTabMode.QWERTY,
                voiceSubPanel = VoiceSubPanel.NONE,
                isToolPanelOpen = false,
                isToolPanelHeightExpanded = false,
                isToolPanelSchemeExpanded = false,
                isToolPanelDoublePinyinSubOpen = false,
                isToolPanelTextEditExpanded = false,
                isTextEditSelectionMode = false,
                isClipboardOpen = false,
                isExpressionPanelOpen = false,
                isStylePickerExpanded = false,
                isPunctuationStripOpen = false,
                isFlypyCandidateSheetExpanded = false,
                isInlineResizeActive = true,
                inlineResizePreviewHeightScale = currentScale,
                inlineResizePreviewBottomLiftDp = currentLiftDp,
                inlineResizePreviewSideMarginDp = currentSideMarginDp,
                inlineResizeStageHeightDp = stageHeightDp,
                inlineResizeEntryFrameHeightDp = kotlin.math.round(entryMetrics.frameHeight.value).toInt()
            )
        }
        requestRefreshImeInsets()
    }

    private fun updateInlineResizePreview(heightScale: Float, bottomLiftDp: Int, sideMarginDp: Int) {
        if (!_imeState.value.isInlineResizeActive) return
        val clampedScale = KeyboardMetrics.clampHeightScale(heightScale)
        val clampedLift = bottomLiftDp.coerceIn(
            KeyboardMetrics.MIN_BOTTOM_LIFT_DP,
            KeyboardMetrics.MAX_BOTTOM_LIFT_DP
        )
        val clampedMargin = sideMarginDp.coerceIn(
            KeyboardMetrics.MIN_SIDE_MARGIN_DP,
            KeyboardMetrics.MAX_SIDE_MARGIN_DP
        )
        _imeState.update { prev ->
            if (!prev.isInlineResizeActive) prev
            else if (
                kotlin.math.abs(prev.inlineResizePreviewHeightScale - clampedScale) < 0.0005f &&
                prev.inlineResizePreviewBottomLiftDp == clampedLift &&
                prev.inlineResizePreviewSideMarginDp == clampedMargin
            ) {
                prev
            } else {
                prev.copy(
                    inlineResizePreviewHeightScale = clampedScale,
                    inlineResizePreviewBottomLiftDp = clampedLift,
                    inlineResizePreviewSideMarginDp = clampedMargin
                )
            }
        }
    }

    private fun resetInlineResizePreview() {
        if (!_imeState.value.isInlineResizeActive) return
        _imeState.update {
            if (!it.isInlineResizeActive) it
            else it.copy(
                inlineResizePreviewHeightScale = KeyboardMetrics.DEFAULT_HEIGHT_SCALE,
                inlineResizePreviewBottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                inlineResizePreviewSideMarginDp = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
            )
        }
    }

    private fun cancelInlineKeyboardResize() {
        if (!_imeState.value.isInlineResizeActive) return
        performKeyFeedback(strong = false)
        val settingsSnap = repository.settings.value
        _imeState.update {
            it.copy(
                isInlineResizeActive = false,
                inlineResizePreviewHeightScale = settingsSnap.resolvedHeightScale(),
                inlineResizePreviewBottomLiftDp = settingsSnap.resolvedBottomLiftDp(),
                inlineResizePreviewSideMarginDp = settingsSnap.resolvedSideMarginDp(),
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0
            )
        }
        requestRefreshImeInsets()
    }

    private fun confirmInlineKeyboardResize() {
        val snap = _imeState.value
        if (!snap.isInlineResizeActive) return
        val finalScale = KeyboardMetrics.clampHeightScale(snap.inlineResizePreviewHeightScale)
        val finalLift = snap.inlineResizePreviewBottomLiftDp.coerceIn(
            KeyboardMetrics.MIN_BOTTOM_LIFT_DP,
            KeyboardMetrics.MAX_BOTTOM_LIFT_DP
        )
        val finalSideMargin = snap.inlineResizePreviewSideMarginDp.coerceIn(
            KeyboardMetrics.MIN_SIDE_MARGIN_DP,
            KeyboardMetrics.MAX_SIDE_MARGIN_DP
        )
        val nearestLevel = KeyboardMetrics.nearestLevelForScale(finalScale)
        val nearestLiftLevel = (finalLift / 8).coerceIn(
            KeyboardMetrics.MIN_LIFT_LEVEL,
            KeyboardMetrics.MAX_LIFT_LEVEL
        )
        performKeyFeedback(strong = true)
        repository.updateSettings {
            it.copy(
                keyboardHeightScale = finalScale,
                keyboardHeightLevel = nearestLevel,
                keyboardLiftLevel = nearestLiftLevel,
                keyboardBottomLiftDp = finalLift,
                keyboardSideMarginDp = finalSideMargin
            )
        }
        _imeState.update {
            it.copy(
                activeHeightLevel = nearestLevel,
                activeLiftLevel = nearestLiftLevel,
                activeBottomLiftDp = finalLift,
                isInlineResizeActive = false,
                inlineResizePreviewHeightScale = finalScale,
                inlineResizePreviewBottomLiftDp = finalLift,
                inlineResizePreviewSideMarginDp = finalSideMargin,
                inlineResizeStageHeightDp = 0,
                inlineResizeEntryFrameHeightDp = 0
            )
        }
        requestRefreshImeInsets()
    }

    private fun cycleInputScheme() {
        performKeyFeedback(strong = false)
        val settingsSnap = repository.settings.value
        val current = settingsSnap.inputScheme
        val dm = TypeFreeApp.instance.rimeDataManager
        val hasCustom = dm.hasCustomSchemaImported()
        val next = nextCycledInputScheme(
            current = current,
            hasCustomSchema = hasCustom,
            includeBuiltinFlypyTable = com.typefree.ime.BuildConfig.USE_PRIVATE_DICT
        )
        applySchemeSelectionFromIme(next, settingsSnap.doublePinyinLayout)
    }

    private fun selectInputSchemeFromToolPanel(scheme: InputScheme) {
        performKeyFeedback(strong = false)
        val settingsSnap = repository.settings.value
        if (scheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY &&
            settingsSnap.inputScheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY &&
            _imeState.value.isFlypyChineseMode
        ) {
            _imeState.update {
                it.copy(
                    isToolPanelSchemeExpanded = true,
                    isToolPanelDoublePinyinSubOpen = !it.isToolPanelDoublePinyinSubOpen
                )
            }
            return
        }
        applySchemeSelectionFromIme(scheme, settingsSnap.doublePinyinLayout)
    }

    private fun selectDoublePinyinLayoutFromToolPanel(layout: DoublePinyinLayout) {
        performKeyFeedback(strong = false)
        applySchemeSelectionFromIme(InputScheme.RIME_DOUBLE_PINYIN_FLYPY, layout)
    }

    private fun applySchemeSelectionFromIme(scheme: InputScheme, dpLayout: DoublePinyinLayout) {
        typingController.resetComposing()
        repository.updateSettings {
            it.copy(
                inputScheme = scheme,
                doublePinyinLayout = dpLayout,
                lastQwertyIsChinese = true
            )
        }
        _imeState.update {
            it.copy(
                activeInputScheme = scheme,
                isFlypyChineseMode = true,
                isToolPanelDoublePinyinSubOpen = false
            )
        }
        val dm = TypeFreeApp.instance.rimeDataManager
        val lang = AppStrings.resolveLang(repository.settings.value.appLanguage)
        val label = if (scheme == InputScheme.RIME_CUSTOM) {
            dm.readCustomSchemaName()?.takeIf { it.isNotBlank() }
                ?: AppStrings.inputSchemeLabel(scheme, lang, dpLayout)
        } else {
            shortInputSchemeLabel(scheme, dpLayout, dm.readCustomSchemaName())
        }
        showQuickActionToast(AppStrings.pick(lang, "输入方案：$label", "Scheme: $label", "輸入方案：$label"))
    }

    private fun toggleManualIncognito() {
        performKeyFeedback(strong = true)
        val nextManual = !repository.settings.value.manualIncognitoMode
        repository.updateSettings { it.copy(manualIncognitoMode = nextManual) }
        val curr = _imeState.value
        val effectiveIncognito = ImeLogic.isIncognitoImeOptions(
            imeOptions = curr.currentImeOptions,
            inputType = curr.currentInputType,
            manualIncognitoMode = nextManual
        )
        typingController.setIncognitoMode(effectiveIncognito)
        _imeState.update {
            it.copy(
                isIncognitoMode = effectiveIncognito,
                aiCompletionSuggestion = if (effectiveIncognito) null else it.aiCompletionSuggestion
            )
        }
        showQuickActionToast(
            if (nextManual) "🕵️ 已开启手动无痕模式（暂停历史与词频学习）" else "✓ 已关闭手动无痕模式"
        )
    }

    private fun openStylePickerFromToolPanel() {
        performKeyFeedback(strong = false)
        _imeState.update {
            it.copy(
                isToolPanelOpen = false,
                isToolPanelHeightExpanded = false,
                isStylePickerExpanded = true,
                isPunctuationStripOpen = false,
                isHistoryDrawerOpen = false
            )
        }
    }

    private fun toggleAiCompletion() {
        performKeyFeedback(strong = false)
        val next = !repository.settings.value.aiCompletionEnabled
        repository.updateSettings { it.copy(aiCompletionEnabled = next) }
        if (!next) {
            _imeState.update { it.copy(aiCompletionSuggestion = null) }
        }
        showQuickActionToast(if (next) "✦ AI 整句补全已开启" else "AI 整句补全已关闭")
    }

    private fun toggleLiveWrite() {
        performKeyFeedback(strong = false)
        val next = !repository.settings.value.liveWriteToEditor
        repository.updateSettings { it.copy(liveWriteToEditor = next) }
        showQuickActionToast(if (next) "✓ 实时写入输入框已开启" else "实时写入输入框已关闭")
    }

    private fun selectPredictionCandidate(index: Int) {
        typingController.selectPredictionCandidate(index)
    }

    private fun selectAiCompletion(@Suppress("UNUSED_PARAMETER") text: String) {
        typingController.selectAiCompletion()
    }

    private fun dismissPredictions() {
        typingController.dismissPredictions()
    }

    override fun currentInputConnection(): InputConnection? = super.getCurrentInputConnection()

    override fun readSystemClipboardText(): String {
        return runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(this)
                ?.toString()
                .orEmpty()
        }.getOrDefault("")
    }

    override fun copyTextToClipboard(text: String) {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(android.content.ClipData.newPlainText("TypeFree AskAI", text))
        }
    }

    override fun openHelpMeWriteFromCommand() {
        voiceController.openOrRestoreVoicePenPanel()
    }

    private fun applyCodetableV362Settings(
        eng: CodetableEnhancedInputEngine,
        settings: com.typefree.ime.data.AppSettings
    ) {
        eng.setXiaoheDirectCommandsEnabled(settings.xiaoheDirectCommandsEnabled)
        eng.setXiaoheReverseSplitEnabled(settings.xiaoheReverseSplitEnabled)
        eng.setXiaoheNaturalContinuationEnabled(settings.xiaoheNaturalContinuationEnabled)
        eng.setXiaoheNaturalContinuationLimit(settings.xiaoheNaturalContinuationLimit)
        eng.setPhraseSuggestionL2Enabled(settings.codetableTwoTierAutoPhraseEnabled)
        eng.setLeadingUppercaseTempEnglishEnabled(settings.leadingUppercaseTempEnglishEnabled)
        eng.setInlineSnippetCandidatesEnabled(settings.inlineSnippetCandidatesEnabled)
        eng.personalEnglishAutoLearnEnabled = settings.personalEnglishAutoLearnEnabled
    }

    private fun saveUserPhraseAsync(word: String, code: String) {
        val cleanWord = word.trim()
        val cleanCode = code.trim().lowercase()
        if (cleanWord.isEmpty()) return
        val isCmdLike = cleanWord.startsWith("\$cmd(", ignoreCase = true) ||
            cleanWord.startsWith("\$ddcmd(", ignoreCase = true) ||
            cleanWord.contains('\t')
        if (cleanCode.isEmpty() && !isCmdLike) return
        serviceScope.launch(Dispatchers.IO) {
            val dm = TypeFreeApp.instance.rimeDataManager
            val schemaId = dm.activeSchemaProfile.schemaId.ifBlank { "flypy" }
            val result = runCatching {
                val cmdParsed = dm.tryUpsertDirectCommandFromPhraseInput(cleanWord, cleanCode, schemaId)
                when (cmdParsed) {
                    is com.typefree.core.ime.enhancer.DdcmdParseResult.Accepted -> {
                        "✓ 已解析为直通模板：${cmdParsed.command.label} · ${cmdParsed.command.code}"
                    }
                    is com.typefree.core.ime.enhancer.DdcmdParseResult.Rejected -> {
                        throw IllegalArgumentException(cmdParsed.reason)
                    }
                    null -> {
                        dm.getUserPhraseEditor(schemaId).addPhrase(cleanWord, cleanCode, isTopPinned = false)
                        val sharedUserFile = File(dm.sharedDir, "${schemaId}_user.txt")
                        if (sharedUserFile.isFile) {
                            runCatching {
                                dm.userDir.mkdirs()
                                sharedUserFile.copyTo(File(dm.userDir, "${schemaId}_user.txt"), overwrite = true)
                            }
                        }
                        dm.reloadActiveEnhancedSchemaSync(schemaId)
                        "✓ 已存入个人词：$cleanWord · $cleanCode"
                    }
                }
            }
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    typingController.codetableEnhancedEngine?.reloadUserDictWordsCache(schemaId)
                    showQuickActionToast(result.getOrThrow())
                } else {
                    showQuickActionToast("保存个人词失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                }
            }
        }
    }

    private var lastExternalMtimePollAtMs: Long = 0L
    private var lastObservedProviderWriteMs: Long = 0L

    private fun scheduleExternalLexiconMtimeCheck(settings: com.typefree.ime.data.AppSettings) {
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val providerWriteMs = com.typefree.ime.storage.TypeFreeLexiconDocumentsProvider.lastExternalWriteTimestampMs()
        val providerAdvanced = providerWriteMs > lastObservedProviderWriteMs
        if (!providerAdvanced && (nowMs - lastExternalMtimePollAtMs) < 1_800L) {
            return
        }
        lastExternalMtimePollAtMs = nowMs
        lastObservedProviderWriteMs = providerWriteMs
        serviceScope.launch(Dispatchers.IO) {
            runCatching {
                TypeFreeApp.instance.rimeDataManager.checkAndReloadExternalLexiconChangesSync(
                    currentScheme = settings.inputScheme,
                    doublePinyinLayout = settings.doublePinyinLayout
                )
            }
        }
    }

    private fun ensureUserEnglishLexiconStore(): UserEnglishLexiconStore {
        userEnglishLexiconStore?.let { return it }
        val dm = TypeFreeApp.instance.rimeDataManager
        val created = UserEnglishLexiconStore(
            sharedDir = dm.sharedDir
        )
        userEnglishLexiconStore = created
        typingController.userEnglishLexiconStore = created
        TypeFreeApp.instance.rimeInputEngine.userEnglishLexiconStore = created
        return created
    }

    private fun bindCodetableEnhancedEngineIfAvailable() {
        val enStore = ensureUserEnglishLexiconStore()
        val dm = TypeFreeApp.instance.rimeDataManager
        if (!dm.hasXiaoheSchemaInstalled() && !dm.hasCustomSchemaImported()) return

        val latestSettings = repository.settings.value
        val existing = typingController.codetableEnhancedEngine
        if (existing != null) {
            existing.refreshFromMetadata(
                profile = dm.activeSchemaProfile,
                symbolTrie = dm.activeSymbolTrie,
                briefIndex = dm.activeBriefIndex,
                reverseLookupMap = dm.activeReverseLookupMap,
                liveContinuationWordFrequencyLookup = dm.activeLiveWordFrequencyLookup
            )
            applyCodetableV362Settings(existing, latestSettings)
            existing.updateSnippets(latestSettings.snippets)
            syncCodetableUiFlags()
            return
        }

        val executor = AndroidCommitExecutor(
            connectionProvider = ::resolveActiveBatchConnection,
            onCopyClipboard = { code, toast ->
                copyTextToClipboard(code)
                showQuickActionToast(toast)
            },
            onDirectCommand = { cmd ->
                when (cmd) {
                    DirectCommandType.OPEN_HELP_ME_WRITE ->
                        openHelpMeWriteFromCommand()
                    DirectCommandType.OPEN_ASK_AI ->
                        voiceController.openAskAiCardPanel()
                    DirectCommandType.TOGGLE_FULL_CODE_DICT -> {
                        val next = typingController.codetableEnhancedEngine
                            ?.subDictToggleManager
                            ?.toggleFullCodeDict(dm.activeSchemaProfile.schemaId) ?: false
                        showQuickActionToast(if (next) "✓ 全码字词库已开启 (oqm)" else "✓ 全码字词库已关闭 (oqm)")
                    }
                    DirectCommandType.TOGGLE_ASCII_PUNCT -> {
                        val next = !dm.rimeBridge.getOption("ascii_punct")
                        dm.rimeBridge.setOption("ascii_punct", next)
                        showQuickActionToast(if (next) "英文标点 (.)" else "中文标点 (。)")
                    }
                    DirectCommandType.TOGGLE_SIMPLIFICATION -> {
                        val next = !dm.rimeBridge.getOption("simplification")
                        dm.rimeBridge.setOption("simplification", next)
                        showQuickActionToast(if (next) "繁體中文模式" else "简体中文模式")
                    }
                    DirectCommandType.TOGGLE_SINGLE_CHAR_MODE -> {
                        val enabled = typingController.codetableEnhancedEngine?.singleCharModeEnabled ?: false
                        _imeState.update { it.copy(singleCharModeEnabled = enabled) }
                        showQuickActionToast(if (enabled) "✓ 单字模式已开启 (odz)" else "✓ 单字模式已关闭 (odz)")
                    }
                    DirectCommandType.OPEN_QUICK_ADD_WORD -> {
                        typingController.togglePhraseRecording()
                    }
                    DirectCommandType.TRIGGER_DUAL_LOOKUP -> {
                        typingController.codetableEnhancedEngine?.triggerDualLookup()
                    }
                }
            },
            onOpenUrl = { url ->
                com.typefree.ime.ime.engine.AndroidDirectCommandUrlLauncher.openSafeUrl(
                    context = this,
                    rawUrl = url,
                    onCopyFallback = ::copyTextToClipboard,
                    onToast = ::showQuickActionToast
                )
            },
            onAutoLearnEligibleCommit = {
                if (!_imeState.value.isAiInlineInputActive) {
                    recordManualEditTouch()
                }
            },
            onTextCommitted = { committedText, allowAutoLearn ->
                onEnhancedEngineCommitted(committedText, allowAutoLearn)
            },
            onUndoExecuted = {
                onEnhancedEngineUndo()
            }
        )
        androidCommitExecutor = executor
        val created = CodetableEnhancedInputEngine(
            rimeClient = dm.rimeBridge,
            initialProfile = dm.activeSchemaProfile,
            symbolTrie = dm.activeSymbolTrie,
            briefIndex = dm.activeBriefIndex,
            reverseLookupMap = dm.activeReverseLookupMap,
            schemaDir = dm.sharedDir,
            userDir = dm.userDir,
            clipboardReader = { readSystemClipboardText() },
            commitExecutor = executor,
            onToast = { msg -> showQuickActionToast(msg) },
            onOpenHelpMeWrite = { openHelpMeWriteFromCommand() },
            onOpenAskAi = { voiceController.openAskAiCardPanel() },
            onOpenQuickAddWord = { typingController.togglePhraseRecording() },
            userDirectCommandRegistryOverride = TypeFreeApp.instance.userDirectCommandRegistry,
            onAsyncReloadSchema = { schemaId ->
                serviceScope.launch(Dispatchers.IO) {
                    dm.rimeBridge.deploy(schemaId)
                    withContext(Dispatchers.Main) {
                        typingController.codetableEnhancedEngine?.let { eng ->
                            if (typingController.activeEngine === eng) {
                                eng.coordinator.updateProfile(eng.activeProfile)
                                val s = repository.settings.value
                                applyCodetableV362Settings(eng, s)
                                eng.setIncognitoMode(_imeState.value.isIncognitoMode)
                                eng.setFixedCandidateOrder(s.fixedCandidateOrder)
                            }
                        }
                    }
                }
            },
            isActiveEnginePredicate = {
                typingController.activeEngine === typingController.codetableEnhancedEngine
            },
            isIncognitoPredicate = {
                _imeState.value.isIncognitoMode ||
                    ImeLogic.isPasswordEditorInputType(_imeState.value.currentInputType)
            },
            onSingleCharModeChanged = { enabled ->
                _imeState.update { it.copy(singleCharModeEnabled = enabled) }
            },
            onPhraseSuggestion = { suggestion ->
                typingController.onL2PhraseSuggestion(suggestion)
            },
            onUiStateSynced = { _, singleCharEnabled, pinnedWords ->
                _imeState.update {
                    it.copy(
                        codetableEnhancerActive = typingController.activeEngine is CodetableEnhancedInputEngine,
                        singleCharModeEnabled = singleCharEnabled,
                        pinnedWordsForCurrentCode = pinnedWords
                    )
                }
            },
            naturalContinuationLimit = latestSettings.xiaoheNaturalContinuationLimit,
            liveContinuationWordFrequencyLookup = dm.activeLiveWordFrequencyLookup,
            silentAutoPromotePhrases = true,
            userEnglishLexiconStore = enStore
        )
        applyCodetableV362Settings(created, latestSettings)
        created.updateSnippets(latestSettings.snippets)
        typingController.codetableEnhancedEngine = created
        syncCodetableUiFlags()
    }

    private fun syncCodetableUiFlags() {
        val eng = typingController.codetableEnhancedEngine
        _imeState.update {
            it.copy(
                codetableEnhancerActive = typingController.activeEngine is CodetableEnhancedInputEngine,
                singleCharModeEnabled = eng?.singleCharModeEnabled ?: false,
                pinnedWordsForCurrentCode = eng?.currentPinnedWordsForBuffer().orEmpty()
            )
        }
    }

    private fun pinCandidateFromBar(word: String) {
        val eng = typingController.codetableEnhancedEngine ?: return
        performKeyFeedback(strong = false)
        eng.pinCandidate(word)
        typingController.syncEngineStateToUi()
        syncCodetableUiFlags()
        showQuickActionToast("📌 已置顶首选「$word」")
    }

    private fun unpinCandidateFromBar(word: String) {
        val eng = typingController.codetableEnhancedEngine ?: return
        performKeyFeedback(strong = false)
        eng.unpinCandidate(word)
        typingController.syncEngineStateToUi()
        syncCodetableUiFlags()
        showQuickActionToast("已取消置顶「$word」")
    }

    private fun blockCandidateFromBar(word: String) {
        val clean = word.trim()
        if (clean.isEmpty()) return
        val removedPersonalEn = userEnglishLexiconStore?.removeAndTombstoneWord(clean) == true
        val eng = typingController.codetableEnhancedEngine
        if (eng != null) {
            performKeyFeedback(strong = true)
            eng.blockCandidate(clean)
            typingController.syncEngineStateToUi()
            syncCodetableUiFlags()
            showQuickActionToast("已屏蔽「$clean」")
            return
        }
        if (removedPersonalEn) {
            performKeyFeedback(strong = true)
            TypeFreeApp.instance.rimeInputEngine.syncState()
            typingController.syncEngineStateToUi()
            showQuickActionToast("已删除个人词「$clean」")
        }
    }

    private fun toggleSingleCharMode() {
        val eng = typingController.codetableEnhancedEngine ?: return
        performKeyFeedback(strong = false)
        val next = eng.toggleSingleCharMode()
        typingController.syncEngineStateToUi()
        syncCodetableUiFlags()
        showQuickActionToast(if (next) "✓ 单字模式已开启" else "✓ 单字模式已关闭")
    }

    private fun onEnhancedEngineCommitted(committedText: String, @Suppress("UNUSED_PARAMETER") allowAutoLearn: Boolean) {
        if (_imeState.value.isAiInlineInputActive) {
            return
        }
        if (committedText.isNotEmpty()) {
            typingController.recordExternalCommit(committedText)
            recordKeyboardCommitStatsIfEligible(committedText)
            val undo = ImeLogic.createUndoSnapshot(
                committedText = committedText,
                replacedSelection = ""
            )
            pushUndoSnapshot(undo)
            _imeState.update {
                it.copy(
                    undoSnapshot = undoStack.firstOrNull(),
                    rawSelectedText = "",
                    ignoreSelectionForThisTurn = false
                )
            }
        }
        syncCurrentEditorText()
        if (committedText.isNotEmpty()) {
            typingController.onExternalCommittedTextForV362(committedText)
            typingController.predictionCoordinator.onWordCommitted(
                committedText = committedText,
                isComposing = typingController.isComposing
            )
        }
    }

    private fun onEnhancedEngineUndo() {
        if (_imeState.value.isAiInlineInputActive) {
            return
        }
        undoStack.removeFirstOrNull()
        _imeState.update { it.copy(undoSnapshot = undoStack.firstOrNull()) }
        syncCurrentEditorText()
    }

    private fun syncCurrentEditorText() {
        lastEditorTextSyncMs = System.currentTimeMillis()
        val stateSnap = _imeState.value
        if (ImeLogic.isPasswordEditorInputType(stateSnap.currentInputType)) {
            if (stateSnap.currentEditorText.isNotEmpty()) {
                _imeState.update { it.copy(currentEditorText = "") }
            }
            return
        }
        val ic = currentInputConnection ?: return
        val text = try {
            val before = ic.getTextBeforeCursor(1000, 0)?.toString().orEmpty()
            val sel = ic.getSelectedText(0)?.toString().orEmpty()
            val after = ic.getTextAfterCursor(1000, 0)?.toString().orEmpty()
            (before + sel + after).trim()
        } catch (_: Exception) {
            ""
        }
        if (text != stateSnap.currentEditorText) {
            _imeState.update { it.copy(currentEditorText = text) }
        }
    }

    override fun readSelectedTextSafely(): String {
        return try {
            currentInputConnection?.getSelectedText(0)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    override fun readSurroundingBeforeCursor(maxChars: Int): String {
        val st = _imeState.value
        if (st.isAiInlineInputActive) {
            return AiInlineInputEditor.textBeforeCursor(st.aiInlineInputBuffer, st.aiInlineInputCursor, maxChars)
        }
        return try {
            currentInputConnection?.getTextBeforeCursor(maxChars, 0)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    override fun readFullEditorTextSafely(): String {
        val ic = currentInputConnection ?: return ""
        return try {
            val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
            if (!extracted.isNullOrEmpty()) {
                extracted
            } else {
                val before = ic.getTextBeforeCursor(2000, 0)?.toString().orEmpty()
                val selected = ic.getSelectedText(0)?.toString().orEmpty()
                val after = ic.getTextAfterCursor(2000, 0)?.toString().orEmpty()
                before + selected + after
            }
        } catch (_: Exception) {
            ""
        }
    }

    override fun archiveWavForHistory(wavFile: File, retention: HistoryRetention): File {
        return WavAudioRecorder.archiveWavForHistory(
            baseDir = filesDir,
            wavFile = wavFile,
            retention = retention
        )
    }

    override fun getLastRecordingWavFile(): File = WavAudioRecorder.getLastRecordingFile(this)

    override fun hasRetryWavFile(): Boolean {
        return try {
            val f = WavAudioRecorder.getLastRecordingFile(this)
            f.exists() && f.length() > 44L
        } catch (_: Exception) {
            false
        }
    }

    override fun performKeyFeedback(strong: Boolean) {
        if (!::keyFeedbackController.isInitialized) return
        keyFeedbackController.performLegacyUpOrProgrammaticFeedback(
            strong = strong,
            playSound = true,
            view = window?.window?.decorView
        )
    }

    override fun performHaptic(strong: Boolean) {
        if (!::keyFeedbackController.isInitialized) return
        val tier = if (strong) HapticTier.MIC_STRONG else HapticTier.ALPHA_KEY
        keyFeedbackController.performTieredHaptic(
            tier = tier,
            view = window?.window?.decorView
        )
    }

    override fun performTieredHaptic(tier: HapticTier) {
        if (!::keyFeedbackController.isInitialized) return
        keyFeedbackController.performTieredHaptic(
            tier = tier,
            view = window?.window?.decorView
        )
    }
}
