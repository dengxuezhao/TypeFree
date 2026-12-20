package com.typefree.ime.bubble

import com.typefree.ime.network.VoiceLatencyTraceAssembler

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.typefree.ime.R
import com.typefree.ime.TypeFreeApp
import com.typefree.ime.audio.WavAudioRecorder
import com.typefree.ime.data.DefaultPresets
import com.typefree.ime.data.HistoryRecord
import com.typefree.ime.data.PipelineMode
import com.typefree.ime.data.VoiceIntentMode
import com.typefree.ime.data.stats.TokenFeatureKeys
import com.typefree.ime.diagnostics.ImeDiagnosticLogger
import com.typefree.ime.ime.ImeLogic
import com.typefree.ime.network.AiPipelineEngine
import com.typefree.ime.network.PipelineStage
import com.typefree.ime.network.asr.StreamingAsrSession
import com.typefree.ime.ui.components.TypeFreeIcons
import com.typefree.ime.ui.theme.TypeFreeEmerald
import com.typefree.ime.ui.theme.TypeFreeRose
import com.typefree.ime.ui.theme.TypeFreeTheme
import com.typefree.ime.ui.theme.resolveDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class BubbleFeedbackAction {
    NONE,
    UNDO,
    RETRY_INSERT,
    RETRY_AUDIO
}

private data class PendingBubbleRetryAudio(
    val wavFile: File,
    val durationMs: Long,
    val intentMode: VoiceIntentMode,
    val selectedText: String,
    val surroundingContext: String,
    val targetPackage: String,
    val targetAppName: String,
    val inputType: Int,
    val isSensitivePassword: Boolean,
    val lockedFingerprint: InputTargetFingerprint?,
    val lockedKind: BubbleTargetKind,
    val stopIoMs: Long
)

sealed interface BubblePhase {
    data object Idle : BubblePhase
    data object Recording : BubblePhase
    data class Processing(val label: String) : BubblePhase
    data class Feedback(
        val message: String,
        val isError: Boolean = false,
        val action: BubbleFeedbackAction = BubbleFeedbackAction.NONE
    ) : BubblePhase
}

class TypeFreeBubbleService :
    Service(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val repository get() = TypeFreeApp.instance.repository
    private val aiEngine get() = TypeFreeApp.instance.aiEngine

    private lateinit var windowManager: WindowManager
    private lateinit var audioRecorder: WavAudioRecorder
    private var orbOverlayView: ComposeView? = null
    private var capsuleOverlayView: ComposeView? = null
    private var dismissOverlayView: ComposeView? = null
    private lateinit var orbWindowParams: WindowManager.LayoutParams
    private lateinit var capsuleWindowParams: WindowManager.LayoutParams
    private lateinit var dismissWindowParams: WindowManager.LayoutParams

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pipelineJob: Job? = null
    private var activeStreamingSession: StreamingAsrSession? = null
    private var streamingPartialJob: Job? = null
    private var feedbackResetJob: Job? = null
    private var idleHalfDockJob: Job? = null
    private var holdTimerJob: Job? = null
    private var yAvoidanceAnimator: ValueAnimator? = null
    private var lastAvoidanceTargetY: Int = Int.MIN_VALUE
    private var edgeSnapAnimator: ValueAnimator? = null
    private var restoreReceiverRegistered: Boolean = false

    private val restoreBubbleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_RESTORE_BUBBLE) {
                restoreTemporarilyHiddenBubble()
            }
        }
    }

    @Volatile
    private var lockedRecordingFingerprint: InputTargetFingerprint? = null
    @Volatile
    private var lockedRecordingTargetKind: BubbleTargetKind = BubbleTargetKind.NONE
    @Volatile
    private var activeVoiceSessionSid: String = ""
    @Volatile
    private var lastRetryOutputText: String? = null
    @Volatile
    private var lastPendingRetryAudio: PendingBubbleRetryAudio? = null

    private val _phase = MutableStateFlow<BubblePhase>(BubblePhase.Idle)
    val phase = _phase.asStateFlow()
    private val _dockedLeft = MutableStateFlow(false)
    private val _capsuleSurfaceVisible = MutableStateFlow(false)
    private val _orbHandoffHidden = MutableStateFlow(false)
    private val _pillExpanded = MutableStateFlow(false)

    // Enhanced Scheme B states
    private val _halfDocked = MutableStateFlow(false)
    private val _isDraggingOrb = MutableStateFlow(false)
    private val _inDismissZone = MutableStateFlow(false)
    private val _holdGestureActive = MutableStateFlow(false)
    private val _holdCancelArmed = MutableStateFlow(false)
    private val _livePartialText = MutableStateFlow("")
    private val _sessionIntentOverride = MutableStateFlow<VoiceIntentMode?>(null)
    private val _auxBelowCapsule = MutableStateFlow(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        audioRecorder = WavAudioRecorder(this)
        ensureNotificationChannel()
        registerRestoreBroadcastReceiver()

        if (!TypeFreeBubbleController.hasOverlayPermission(this)) {
            stopSelf()
            return
        }

        attachOverlayWindow()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        serviceScope.launch {
            runCatching {
                val snap = repository.settings.value
                aiEngine.prewarmLiveStreamingIfNeeded(snap)
                aiEngine.prewarmEndpoints(snap)
            }
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        TypeFreeBubbleController.setBubbleServiceRunning(true)
        scheduleIdleHalfDock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!TypeFreeBubbleController.hasOverlayPermission(this) || !repository.settings.value.bubbleEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESTORE_BUBBLE) {
            restoreTemporarilyHiddenBubble()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        TypeFreeBubbleController.setBubbleServiceRunning(false)
        unregisterRestoreBroadcastReceiver()
        cancelHiddenRestoreNotification()
        runCatching { repository.dailyStatsStore.flushAsync() }
        yAvoidanceAnimator?.cancel()
        yAvoidanceAnimator = null
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = null
        holdTimerJob?.cancel()
        holdTimerJob = null
        streamingPartialJob?.cancel()
        streamingPartialJob = null
        activeStreamingSession?.cancel()
        activeStreamingSession = null
        pipelineJob?.cancel()
        feedbackResetJob?.cancel()
        idleHalfDockJob?.cancel()
        if (::audioRecorder.isInitialized) {
            audioRecorder.cancelOnServiceDestroy(serviceScope)
        }
        detachOverlayWindow()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        repositionOverlayForConfigurationChange()
    }

    private fun currentOverlayBoundsPx(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ::windowManager.isInitialized) {
            val bounds = runCatching { windowManager.currentWindowMetrics.bounds }.getOrNull()
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val metrics = resources.displayMetrics
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun repositionOverlayForConfigurationChange() {
        val orb = orbOverlayView ?: return
        if (!::orbWindowParams.isInitialized) return
        val density = resources.displayMetrics.density
        val (_, screenHeight) = currentOverlayBoundsPx()
        if (screenHeight <= 0) return
        val orbSizePx = (ORB_WINDOW_DP * density).roundToInt()
        val settings = repository.settings.value
        val dockLeft = settings.bubbleDockLeft
        _dockedLeft.value = dockLeft
        val targetGravity = Gravity.TOP or if (dockLeft) Gravity.START else Gravity.END
        val targetY = BubbleInteractionPolicy.computeKeyboardAvoidanceY(
            preferredY = (screenHeight * settings.bubbleYRatio).roundToInt(),
            orbHeightPx = orbSizePx,
            screenHeightPx = screenHeight,
            imeTopPx = TypeFreeBubbleController.focusedInput.value.imeTopPx,
            clearancePx = (IME_CLEARANCE_DP * density).roundToInt()
        )
        edgeSnapAnimator?.cancel()
        yAvoidanceAnimator?.cancel()
        orbWindowParams.gravity = targetGravity
        orbWindowParams.x = 0
        orbWindowParams.y = targetY
        runCatching { windowManager.updateViewLayout(orb, orbWindowParams) }
        syncCapsuleWindowPositionFromOrb(0, targetY, targetGravity)
    }

    private fun attachOverlayWindow() {
        if (orbOverlayView != null || capsuleOverlayView != null) return
        val density = resources.displayMetrics.density
        val (_, screenHeight) = currentOverlayBoundsPx()
        val settings = repository.settings.value
        val orbSizePx = (ORB_WINDOW_DP * density).roundToInt()
        val capsuleWidthPx = (CAPSULE_WINDOW_WIDTH_DP * density).roundToInt()
        val capsuleHeightPx = (CAPSULE_WINDOW_HEIGHT_DP * density).roundToInt()
        val capsuleEdgeMarginPx = (ORB_AWAKE_EDGE_MARGIN_DP * density).roundToInt()
        val dismissWidthPx = (DISMISS_WINDOW_WIDTH_DP * density).roundToInt()
        val dismissHeightPx = (DISMISS_WINDOW_HEIGHT_DP * density).roundToInt()
        val dismissBottomMarginPx = (DISMISS_BOTTOM_MARGIN_DP * density).roundToInt()

        val initialY = BubbleInteractionPolicy.computeKeyboardAvoidanceY(
            preferredY = (screenHeight * settings.bubbleYRatio).roundToInt(),
            orbHeightPx = orbSizePx,
            screenHeightPx = screenHeight,
            imeTopPx = TypeFreeBubbleController.focusedInput.value.imeTopPx,
            clearancePx = (IME_CLEARANCE_DP * density).roundToInt()
        )

        _dockedLeft.value = settings.bubbleDockLeft
        val initialGravity = Gravity.TOP or if (settings.bubbleDockLeft) Gravity.START else Gravity.END

        // Window 1: Fixed 64dp × 64dp Idle Orb Surface flush to screen edge (x = 0) so awake margin (8dp)
        // and half-docked ear tuck (±24dp) animate purely inside Compose with ZERO WindowManager relayouts.
        orbWindowParams = WindowManager.LayoutParams(
            orbSizePx,
            orbSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = initialGravity
            x = 0
            y = initialY
            windowAnimations = 0
        }

        // Window 2: Fixed 256dp × 140dp Active Capsule Surface (never resizes -> zero MIUI drift;
        // View.GONE while Idle so underlying apps receive 100% pass-through touches).
        val auxHeightPx = (AUX_STACK_HEIGHT_DP * density).roundToInt()
        val auxBelow = BubbleInteractionPolicy.shouldPlaceAuxBelowCapsule(
            orbTopYPx = initialY,
            auxHeightPx = auxHeightPx,
            statusBarGuardPx = (STATUS_BAR_GUARD_DP * density).roundToInt()
        )
        _auxBelowCapsule.value = auxBelow
        capsuleWindowParams = WindowManager.LayoutParams(
            capsuleWidthPx,
            capsuleHeightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = initialGravity
            x = capsuleEdgeMarginPx
            y = if (auxBelow) initialY else (initialY - auxHeightPx).coerceAtLeast(0)
            windowAnimations = 0
        }

        // Window 3: Bottom-center temporary dismiss target (only visible while dragging orb; 100% pass-through)
        dismissWindowParams = WindowManager.LayoutParams(
            dismissWidthPx,
            dismissHeightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dismissBottomMarginPx
            windowAnimations = 0
        }

        // Coordinator 1: Make-Before-Break VSync handoff between fixed Orb surface and fixed Capsule surface.
        // Preserves Orb touch stream uninterrupted during Hold-to-Talk!
        serviceScope.launch {
            phase.collect { p ->
                if (p !is BubblePhase.Idle) {
                    idleHalfDockJob?.cancel()
                    _halfDocked.value = false
                    syncCapsuleWindowPositionFromOrb(
                        orbX = orbWindowParams.x,
                        orbY = orbWindowParams.y,
                        gravity = orbWindowParams.gravity,
                        forceUpdateLayout = true
                    )
                    updateCapsuleTouchability(touchable = !_holdGestureActive.value)
                    _capsuleSurfaceVisible.value = true
                    awaitChoreographerFrame()
                    awaitChoreographerFrame()
                    _orbHandoffHidden.value = true
                    _pillExpanded.value = true
                } else {
                    _pillExpanded.value = false
                    _livePartialText.value = ""
                    _sessionIntentOverride.value = null
                    delay(175L)
                    if (_phase.value is BubblePhase.Idle) {
                        _orbHandoffHidden.value = false
                        awaitChoreographerFrame()
                        awaitChoreographerFrame()
                        if (_phase.value is BubblePhase.Idle) {
                            _capsuleSurfaceVisible.value = false
                            updateCapsuleTouchability(touchable = true)
                            scheduleIdleHalfDock()
                        }
                    }
                }
            }
        }

        // Coordinator 2: Toggle capsule touchability cleanly when Hold-to-Talk starts/ends
        serviceScope.launch {
            _holdGestureActive.collect { holding ->
                updateCapsuleTouchability(touchable = !holding)
            }
        }

        // Coordinator 3: Third-party keyboard auto-avoidance (lifts orb above Gboard/WeChat/Sogou IME without overwriting saved bubbleYRatio)
        serviceScope.launch {
            TypeFreeBubbleController.focusedInput
                .map { it.imeTopPx }
                .distinctUntilChanged()
                .collect { imeTopPx ->
                    if (!_isDraggingOrb.value) {
                        applyPreferredYWithImeAvoidance(imeTopPx)
                    }
                }
        }

        // Coordinator 4: Sync hidden-restore notification whenever temporarilyHidden flips externally (e.g. Home screen restore)
        serviceScope.launch {
            TypeFreeBubbleController.temporarilyHidden.collect { hidden ->
                if (!hidden) {
                    cancelHiddenRestoreNotification()
                    wakeOrbFromHalfDock()
                }
            }
        }

        val orbView = ComposeView(this).apply {
            id = android.R.id.button1
            setViewTreeLifecycleOwner(this@TypeFreeBubbleService)
            setViewTreeViewModelStoreOwner(this@TypeFreeBubbleService)
            setViewTreeSavedStateRegistryOwner(this@TypeFreeBubbleService)
            setContent {
                val currSettings by repository.settings.collectAsState()
                val imeVisible by repository.isImeWindowVisible.collectAsState()
                val focusedSnap by TypeFreeBubbleController.focusedInput.collectAsState()
                val a11yConnected by TypeFreeBubbleController.isAccessibilityConnected.collectAsState()
                val forcePreview by TypeFreeBubbleController.forcePreviewVisible.collectAsState()
                val hostInForeground by TypeFreeBubbleController.isHostAppInForeground.collectAsState()
                val tempHidden by TypeFreeBubbleController.temporarilyHidden.collectAsState()
                val currPhase by phase.collectAsState()
                val handoffHidden by _orbHandoffHidden.collectAsState()
                val holdActive by _holdGestureActive.collectAsState()
                val isDockedLeft by _dockedLeft.collectAsState()
                val isHalfDocked by _halfDocked.collectAsState()
                val isDragging by _isDraggingOrb.collectAsState()

                val baseAllowed = !tempHidden &&
                    !imeVisible &&
                    !focusedSnap.isSensitivePassword &&
                    (currPhase != BubblePhase.Idle ||
                        forcePreview ||
                        (!hostInForeground && !a11yConnected) ||
                        (!hostInForeground && focusedSnap.hasBubbleTarget))

                // CRITICAL: Keep orbOverlayView VISIBLE (with alpha=0f visually) during Hold-to-Talk so Android
                // never sends ACTION_CANCEL to the active finger pointer stream!
                val showOrbWindow = baseAllowed && (!handoffHidden || holdActive)
                val visuallyHiddenForHold = handoffHidden && holdActive
                val effectiveHalfDocked = isHalfDocked &&
                    !isDragging &&
                    !forcePreview &&
                    currPhase is BubblePhase.Idle &&
                    focusedSnap.selectedText.isBlank()

                LaunchedEffect(showOrbWindow) {
                    this@apply.visibility = if (showOrbWindow) View.VISIBLE else View.GONE
                }

                if (showOrbWindow) {
                    TypeFreeTheme(
                        themePreference = currSettings.themePreference,
                        appLanguage = currSettings.appLanguage
                    ) {
                        val isDark = resolveDarkTheme(currSettings.themePreference)
                        BubbleIdleOrbWidget(
                            isDark = isDark,
                            dockLeft = isDockedLeft,
                            halfDocked = effectiveHalfDocked,
                            visuallyHiddenForHold = visuallyHiddenForHold,
                            hasSelectedText = focusedSnap.selectedText.isNotBlank()
                        )
                    }
                }
            }
        }
        attachOrbTouchController(orbView)

        val capView = ComposeView(this).apply {
            id = android.R.id.button2
            visibility = View.GONE
            setViewTreeLifecycleOwner(this@TypeFreeBubbleService)
            setViewTreeViewModelStoreOwner(this@TypeFreeBubbleService)
            setViewTreeSavedStateRegistryOwner(this@TypeFreeBubbleService)
            setContent {
                val currSettings by repository.settings.collectAsState()
                val imeVisible by repository.isImeWindowVisible.collectAsState()
                val focusedSnap by TypeFreeBubbleController.focusedInput.collectAsState()
                val tempHidden by TypeFreeBubbleController.temporarilyHidden.collectAsState()
                val currPhase by phase.collectAsState()
                val isDockedLeft by _dockedLeft.collectAsState()
                val capVisible by _capsuleSurfaceVisible.collectAsState()
                val pillExpanded by _pillExpanded.collectAsState()
                val holdActive by _holdGestureActive.collectAsState()
                val holdCancelArmed by _holdCancelArmed.collectAsState()
                val livePartial by _livePartialText.collectAsState()
                val intentOverride by _sessionIntentOverride.collectAsState()
                val auxBelow by _auxBelowCapsule.collectAsState()
                val amplitudes by audioRecorder.amplitudes.collectAsState()
                val elapsedMs by audioRecorder.elapsedMs.collectAsState()

                val showCap = capVisible && !tempHidden && !imeVisible && !focusedSnap.isSensitivePassword

                LaunchedEffect(showCap) {
                    this@apply.visibility = if (showCap) View.VISIBLE else View.GONE
                }

                if (showCap) {
                    val hasSelection = focusedSnap.selectedText.isNotBlank()
                    val effectiveIntent = BubbleInteractionPolicy.resolveEffectiveBubbleIntent(
                        overrideIntent = intentOverride,
                        selectedText = focusedSnap.selectedText
                    )
                    TypeFreeTheme(
                        themePreference = currSettings.themePreference,
                        appLanguage = currSettings.appLanguage
                    ) {
                        val isDark = resolveDarkTheme(currSettings.themePreference)
                        BubbleActiveCapsuleWidget(
                            isDark = isDark,
                            dockLeft = isDockedLeft,
                            auxBelowCapsule = auxBelow,
                            pillExpanded = pillExpanded,
                            phase = currPhase,
                            holdGestureActive = holdActive,
                            holdCancelArmed = holdCancelArmed,
                            livePartialText = livePartial,
                            effectiveIntent = effectiveIntent,
                            hasSelectedText = hasSelection,
                            translateTarget = currSettings.activeTranslateTarget,
                            amplitudes = amplitudes,
                            elapsedMs = elapsedMs,
                            onSelectIntent = { chosen ->
                                vibrate(strong = false)
                                if (chosen == VoiceIntentMode.TRANSLATE && effectiveIntent == VoiceIntentMode.TRANSLATE) {
                                    val targets = currSettings.translationTargets.ifEmpty {
                                        DefaultPresets.defaultTranslationTargets()
                                    }
                                    val nextTarget = BubbleInteractionPolicy.nextTranslateTarget(
                                        currentTarget = currSettings.activeTranslateTarget,
                                        availableTargets = targets
                                    )
                                    repository.updateSettings { it.copy(activeTranslateTarget = nextTarget) }
                                } else {
                                    _sessionIntentOverride.value = chosen
                                }
                            },
                            onTapPrimary = ::handleBubbleTap,
                            onCancel = ::cancelBubbleAction,
                            onFeedbackAction = ::handleFeedbackAction
                        )
                    }
                }
            }
        }

        val dismissView = ComposeView(this).apply {
            id = android.R.id.button3
            visibility = View.GONE
            setViewTreeLifecycleOwner(this@TypeFreeBubbleService)
            setViewTreeViewModelStoreOwner(this@TypeFreeBubbleService)
            setViewTreeSavedStateRegistryOwner(this@TypeFreeBubbleService)
            setContent {
                val dragging by _isDraggingOrb.collectAsState()
                val armed by _inDismissZone.collectAsState()

                LaunchedEffect(dragging) {
                    this@apply.visibility = if (dragging) View.VISIBLE else View.GONE
                }

                if (dragging) {
                    BubbleBottomDismissTarget(armed = armed)
                }
            }
        }

        try {
            windowManager.addView(orbView, orbWindowParams)
            orbOverlayView = orbView
            windowManager.addView(capView, capsuleWindowParams)
            capsuleOverlayView = capView
            windowManager.addView(dismissView, dismissWindowParams)
            dismissOverlayView = dismissView
        } catch (_: Exception) {
            detachOverlayWindow()
            stopSelf()
        }
    }

    private fun updateCapsuleTouchability(touchable: Boolean) {
        val cap = capsuleOverlayView ?: return
        val desiredFlags = if (touchable) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        if (capsuleWindowParams.flags != desiredFlags) {
            capsuleWindowParams.flags = desiredFlags
            runCatching { windowManager.updateViewLayout(cap, capsuleWindowParams) }
        }
    }

    private fun syncCapsuleWindowPositionFromOrb(
        orbX: Int,
        orbY: Int,
        gravity: Int,
        forceUpdateLayout: Boolean = false
    ) {
        val density = resources.displayMetrics.density
        val auxHeightPx = (AUX_STACK_HEIGHT_DP * density).roundToInt()
        val auxBelow = BubbleInteractionPolicy.shouldPlaceAuxBelowCapsule(
            orbTopYPx = orbY,
            auxHeightPx = auxHeightPx,
            statusBarGuardPx = (STATUS_BAR_GUARD_DP * density).roundToInt()
        )
        _auxBelowCapsule.value = auxBelow
        val capsuleEdgeMarginPx = (ORB_AWAKE_EDGE_MARGIN_DP * density).roundToInt()
        capsuleWindowParams.gravity = gravity
        capsuleWindowParams.x = orbX + capsuleEdgeMarginPx
        capsuleWindowParams.y = if (auxBelow) orbY else (orbY - auxHeightPx).coerceAtLeast(0)
        capsuleOverlayView?.let { cap ->
            if (forceUpdateLayout || cap.visibility == View.VISIBLE) {
                runCatching { windowManager.updateViewLayout(cap, capsuleWindowParams) }
            }
        }
    }

    private fun applyPreferredYWithImeAvoidance(imeTopPx: Int) {
        val orb = orbOverlayView ?: return
        val density = resources.displayMetrics.density
        val (_, screenHeight) = currentOverlayBoundsPx()
        val orbSizePx = (ORB_WINDOW_DP * density).roundToInt()
        val preferredY = (screenHeight * repository.settings.value.bubbleYRatio).roundToInt()
        val targetY = BubbleInteractionPolicy.computeKeyboardAvoidanceY(
            preferredY = preferredY,
            orbHeightPx = orbSizePx,
            screenHeightPx = screenHeight,
            imeTopPx = imeTopPx,
            clearancePx = (IME_CLEARANCE_DP * density).roundToInt()
        )
        val currentY = orbWindowParams.y
        if (currentY == targetY) {
            lastAvoidanceTargetY = targetY
            return
        }
        if (yAvoidanceAnimator?.isRunning == true && abs(targetY - lastAvoidanceTargetY) < 12) {
            return
        }
        lastAvoidanceTargetY = targetY
        yAvoidanceAnimator?.cancel()
        if (orb.visibility != View.VISIBLE || abs(targetY - currentY) < 6) {
            orbWindowParams.y = targetY
            runCatching { windowManager.updateViewLayout(orb, orbWindowParams) }
            syncCapsuleWindowPositionFromOrb(orbWindowParams.x, targetY, orbWindowParams.gravity)
            return
        }
        val anim = ValueAnimator.ofInt(currentY, targetY).apply {
            duration = 220L
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { va ->
                val yVal = va.animatedValue as Int
                if (orbOverlayView == null || _isDraggingOrb.value) {
                    va.cancel()
                    return@addUpdateListener
                }
                if (orbWindowParams.y != yVal) {
                    orbWindowParams.y = yVal
                    runCatching { windowManager.updateViewLayout(orb, orbWindowParams) }
                    syncCapsuleWindowPositionFromOrb(orbWindowParams.x, yVal, orbWindowParams.gravity)
                }
            }
        }
        yAvoidanceAnimator = anim
        anim.start()
    }

    private fun attachOrbTouchController(orbView: View) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var holdStartRawX = 0f
        var holdStartRawY = 0f
        var startOrbLeftPx = 0
        var startOrbTopPx = 0
        var startRightAnchored = true
        var isDragging = false
        var isHolding = false

        orbView.setOnTouchListener { _, ev ->
            val density = resources.displayMetrics.density
            val cancelThresholdPx = BubbleInteractionPolicy.HOLD_CANCEL_DISTANCE_DP * density
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    yAvoidanceAnimator?.cancel()
                    edgeSnapAnimator?.cancel()
                    wakeOrbFromHalfDock()
                    activePointerId = ev.getPointerId(0)
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    lastRawX = downRawX
                    lastRawY = downRawY
                    val (screenWidth, _) = currentOverlayBoundsPx()
                    val orbW = (ORB_WINDOW_DP * density).roundToInt()
                    startRightAnchored = (orbWindowParams.gravity and Gravity.END) == Gravity.END
                    startOrbLeftPx = if (startRightAnchored) {
                        (screenWidth - orbW - orbWindowParams.x).coerceAtLeast(0)
                    } else {
                        orbWindowParams.x
                    }
                    startOrbTopPx = orbWindowParams.y
                    isDragging = false
                    isHolding = false

                    holdTimerJob?.cancel()
                    holdTimerJob = serviceScope.launch {
                        delay(BubbleInteractionPolicy.HOLD_TO_TALK_THRESHOLD_MS)
                        if (!isDragging && activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            isHolding = true
                            holdStartRawX = lastRawX
                            holdStartRawY = lastRawY
                            handleHoldToTalkStart()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID) return@setOnTouchListener false
                    val rawX = ev.rawX
                    val rawY = ev.rawY
                    lastRawX = rawX
                    lastRawY = rawY

                    if (!isDragging && !isHolding) {
                        val moveDist = hypot((rawX - downRawX).toDouble(), (rawY - downRawY).toDouble())
                        if (moveDist > touchSlop) {
                            holdTimerJob?.cancel()
                            isDragging = true
                            handleOrbDragStart()
                            moveWindowToAbsoluteDrag(
                                startOrbLeftPx = startOrbLeftPx,
                                startOrbTopPx = startOrbTopPx,
                                downRawX = downRawX,
                                downRawY = downRawY,
                                currentRawX = rawX,
                                currentRawY = rawY,
                                isRightAnchored = startRightAnchored
                            )
                        }
                    } else if (isDragging) {
                        moveWindowToAbsoluteDrag(
                            startOrbLeftPx = startOrbLeftPx,
                            startOrbTopPx = startOrbTopPx,
                            downRawX = downRawX,
                            downRawY = downRawY,
                            currentRawX = rawX,
                            currentRawY = rawY,
                            isRightAnchored = startRightAnchored
                        )
                    } else if (isHolding) {
                        val totalDx = rawX - holdStartRawX
                        val totalDy = rawY - holdStartRawY
                        val armed = BubbleInteractionPolicy.isHoldCancelArmed(
                            totalDxPx = totalDx,
                            totalDyPx = totalDy,
                            dockLeft = _dockedLeft.value,
                            cancelThresholdPx = cancelThresholdPx
                        )
                        handleHoldCancelArmedChanged(armed)
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID) return@setOnTouchListener false
                    holdTimerJob?.cancel()
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    val cancelled = ev.actionMasked == MotionEvent.ACTION_CANCEL
                    when {
                        isDragging -> {
                            isDragging = false
                            handleOrbDragEnd()
                        }
                        isHolding -> {
                            val armed = _holdCancelArmed.value
                            isHolding = false
                            handleHoldToTalkEnd(cancel = armed || cancelled)
                        }
                        !cancelled -> {
                            handleBubbleTap()
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun wakeOrbFromHalfDock() {
        _halfDocked.value = false
        scheduleIdleHalfDock()
    }

    private fun scheduleIdleHalfDock() {
        idleHalfDockJob?.cancel()
        if (_phase.value !is BubblePhase.Idle || _isDraggingOrb.value) return
        idleHalfDockJob = serviceScope.launch {
            delay(BubbleInteractionPolicy.IDLE_HALF_DOCK_DELAY_MS)
            if (_phase.value is BubblePhase.Idle &&
                !_isDraggingOrb.value &&
                !TypeFreeBubbleController.forcePreviewVisible.value &&
                TypeFreeBubbleController.focusedInput.value.selectedText.isBlank()
            ) {
                _halfDocked.value = true
            }
        }
    }

    private suspend fun awaitChoreographerFrame() {
        suspendCancellableCoroutine<Unit> { cont ->
            val callback = Choreographer.FrameCallback {
                if (cont.isActive) cont.resume(Unit)
            }
            Choreographer.getInstance().postFrameCallback(callback)
            cont.invokeOnCancellation {
                Choreographer.getInstance().removeFrameCallback(callback)
            }
        }
    }

    private fun detachOverlayWindow() {
        orbOverlayView?.let { v ->
            orbOverlayView = null
            runCatching { windowManager.removeView(v) }
        }
        capsuleOverlayView?.let { v ->
            capsuleOverlayView = null
            runCatching { windowManager.removeView(v) }
        }
        dismissOverlayView?.let { v ->
            dismissOverlayView = null
            runCatching { windowManager.removeView(v) }
        }
    }

    private fun handleOrbDragStart() {
        yAvoidanceAnimator?.cancel()
        edgeSnapAnimator?.cancel()
        idleHalfDockJob?.cancel()
        _halfDocked.value = false
        _isDraggingOrb.value = true
        _inDismissZone.value = false
    }

    private fun moveWindowToAbsoluteDrag(
        startOrbLeftPx: Int,
        startOrbTopPx: Int,
        downRawX: Float,
        downRawY: Float,
        currentRawX: Float,
        currentRawY: Float,
        isRightAnchored: Boolean
    ) {
        val orb = orbOverlayView ?: return
        val density = resources.displayMetrics.density
        val (screenWidth, screenHeight) = currentOverlayBoundsPx()
        val orbW = (ORB_WINDOW_DP * density).roundToInt()
        val pos = BubbleInteractionPolicy.computeAbsoluteDragPosition(
            startOrbLeftPx = startOrbLeftPx,
            startOrbTopPx = startOrbTopPx,
            downRawX = downRawX,
            downRawY = downRawY,
            currentRawX = currentRawX,
            currentRawY = currentRawY,
            orbWidthPx = orbW,
            orbHeightPx = orbW,
            screenWidthPx = screenWidth,
            screenHeightPx = screenHeight,
            isRightAnchored = isRightAnchored
        )
        if (orbWindowParams.x != pos.windowX || orbWindowParams.y != pos.windowY) {
            orbWindowParams.x = pos.windowX
            orbWindowParams.y = pos.windowY
            runCatching { windowManager.updateViewLayout(orb, orbWindowParams) }
            syncCapsuleWindowPositionFromOrb(pos.windowX, pos.windowY, orbWindowParams.gravity)
        }

        val nowInDismiss = BubbleInteractionPolicy.isInBottomDismissZone(
            orbCenterXPx = pos.centerXPx,
            orbCenterYPx = pos.centerYPx,
            screenWidthPx = screenWidth,
            screenHeightPx = screenHeight,
            dismissRadiusPx = DISMISS_HIT_RADIUS_DP * density,
            bottomMarginPx = (DISMISS_BOTTOM_MARGIN_DP + DISMISS_WINDOW_HEIGHT_DP / 2f) * density
        )
        if (nowInDismiss != _inDismissZone.value) {
            _inDismissZone.value = nowInDismiss
            if (nowInDismiss) {
                vibrate(strong = false)
            }
        }
    }

    private fun handleOrbDragEnd() {
        val shouldDismiss = _inDismissZone.value
        _isDraggingOrb.value = false
        _inDismissZone.value = false
        if (shouldDismiss) {
            temporarilyHideBubble()
        } else {
            snapWindowToEdge(persistYRatio = true, animate = true)
            scheduleIdleHalfDock()
        }
    }

    private fun temporarilyHideBubble() {
        vibrate(strong = true)
        snapWindowToEdge(persistYRatio = false, animate = false)
        TypeFreeBubbleController.setTemporarilyHidden(true)
        val posted = postHiddenRestoreNotification()
        if (!posted) {
            runCatching {
                Toast.makeText(
                    this,
                    "悬浮胶囊已临时隐藏，回 TypeFree 首页可恢复（开启通知权限后可从通知栏恢复）",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun restoreTemporarilyHiddenBubble() {
        cancelHiddenRestoreNotification()
        TypeFreeBubbleController.setTemporarilyHidden(false)
        wakeOrbFromHalfDock()
        vibrate(strong = false)
    }

    private fun snapWindowToEdge(persistYRatio: Boolean = true, animate: Boolean = true) {
        val orb = orbOverlayView ?: return
        val density = resources.displayMetrics.density
        val (screenWidth, screenHeight) = currentOverlayBoundsPx()
        val orbW = (ORB_WINDOW_DP * density).roundToInt()
        val maxLeft = (screenWidth - orbW).coerceAtLeast(0)
        val isRightAnchored = (orbWindowParams.gravity and Gravity.END) == Gravity.END

        val currentLeft = if (isRightAnchored) {
            (maxLeft - orbWindowParams.x).coerceIn(0, maxLeft)
        } else {
            orbWindowParams.x.coerceIn(0, maxLeft)
        }
        val centerX = currentLeft + orbW / 2
        val dockLeft = centerX < screenWidth / 2
        _dockedLeft.value = dockLeft
        val newGravity = Gravity.TOP or if (dockLeft) Gravity.START else Gravity.END
        val clampedY = orbWindowParams.y.coerceIn(
            (screenHeight * 0.06f).roundToInt(),
            (screenHeight * 0.86f).roundToInt()
        )
        val targetLeft = if (dockLeft) 0 else maxLeft

        if (persistYRatio) {
            val yRatio = (clampedY.toFloat() / screenHeight.coerceAtLeast(1)).coerceIn(0.08f, 0.86f)
            repository.updateSettings {
                it.copy(bubbleDockLeft = dockLeft, bubbleYRatio = yRatio)
            }
        }

        edgeSnapAnimator?.cancel()
        val startY = orbWindowParams.y
        if (!animate || (currentLeft == targetLeft && startY == clampedY)) {
            orbWindowParams.gravity = newGravity
            orbWindowParams.x = 0
            orbWindowParams.y = clampedY
            runCatching { windowManager.updateViewLayout(orb, orbWindowParams) }
            syncCapsuleWindowPositionFromOrb(0, clampedY, newGravity)
            return
        }

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 190L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                if (orbOverlayView == null || _isDraggingOrb.value) {
                    va.cancel()
                    return@addUpdateListener
                }
                val curL = (currentLeft + (targetLeft - currentLeft) * f).roundToInt()
                val curY = (startY + (clampedY - startY) * f).roundToInt()
                orbWindowParams.x = if (isRightAnchored) (maxLeft - curL).coerceIn(0, maxLeft) else curL.coerceIn(0, maxLeft)
                orbWindowParams.y = curY
                runCatching { windowManager.updateViewLayout(orb, orbWindowParams) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (orbOverlayView == null || _isDraggingOrb.value) return
                    orbWindowParams.gravity = newGravity
                    orbWindowParams.x = 0
                    orbWindowParams.y = clampedY
                    runCatching { windowManager.updateViewLayout(orb, orbWindowParams) }
                    syncCapsuleWindowPositionFromOrb(0, clampedY, newGravity)
                }
            })
        }
        edgeSnapAnimator = anim
        anim.start()
    }

    private fun handleHoldToTalkStart() {
        if (_phase.value !is BubblePhase.Idle && _phase.value !is BubblePhase.Feedback) return
        _holdGestureActive.value = true
        _holdCancelArmed.value = false
        startBubbleRecording()
    }

    private fun handleHoldCancelArmedChanged(armed: Boolean) {
        if (_holdCancelArmed.value != armed) {
            _holdCancelArmed.value = armed
            if (armed) {
                vibrate(strong = false)
            }
        }
    }

    private fun handleHoldToTalkEnd(cancel: Boolean) {
        val wasHolding = _holdGestureActive.value
        _holdGestureActive.value = false
        _holdCancelArmed.value = false
        if (!wasHolding) return
        if (_phase.value is BubblePhase.Recording) {
            if (cancel) {
                cancelBubbleAction()
            } else {
                finishBubbleRecordingAndInject()
            }
        }
    }

    private fun handleBubbleTap() {
        wakeOrbFromHalfDock()
        when (_phase.value) {
            is BubblePhase.Idle, is BubblePhase.Feedback -> startBubbleRecording()
            is BubblePhase.Recording -> finishBubbleRecordingAndInject()
            is BubblePhase.Processing -> Unit
        }
    }

    private fun handleFeedbackAction(action: BubbleFeedbackAction) {
        when (action) {
            BubbleFeedbackAction.UNDO -> {
                feedbackResetJob?.cancel()
                serviceScope.launch {
                    val undone = TypeFreeAccessibilityService.activeInstance?.undoLastBubbleInsertionAsync() == true
                    vibrate(strong = false)
                    showTemporaryFeedback(
                        message = if (undone) "已撤回上屏" else "原输入框已变化",
                        isError = !undone,
                        action = BubbleFeedbackAction.NONE,
                        durationMs = 1_400L
                    )
                }
            }
            BubbleFeedbackAction.RETRY_INSERT -> {
                val text = lastRetryOutputText?.takeIf { it.isNotBlank() } ?: return
                feedbackResetJob?.cancel()
                serviceScope.launch {
                    val outcome = TypeFreeAccessibilityService.activeInstance?.insertPolishedTextAsync(
                        polishedText = text,
                        expectedFingerprint = null,
                        expectedTargetKind = null
                    ) ?: BubbleInsertOutcome.COPIED_FALLBACK
                    vibrate(strong = false)
                    if (outcome == BubbleInsertOutcome.INSERTED) {
                        showTemporaryFeedback("✓ 已补插上屏", isError = false, action = BubbleFeedbackAction.UNDO)
                    } else {
                        copyToClipboard(text)
                        showTemporaryFeedback("未找到输入框 · 已复制", isError = true, action = BubbleFeedbackAction.RETRY_INSERT)
                    }
                }
            }
            BubbleFeedbackAction.RETRY_AUDIO -> {
                retryLastAudioProcessing()
            }
            BubbleFeedbackAction.NONE -> Unit
        }
    }

    private fun retryLastAudioProcessing() {
        val pending = lastPendingRetryAudio ?: return
        if (!pending.wavFile.isFile || pending.wavFile.length() <= 44L) {
            showTemporaryFeedback("音频已失效，请重说", isError = true)
            return
        }
        vibrate(strong = false)
        feedbackResetJob?.cancel()
        pipelineJob?.cancel()
        val sessionSid = ImeDiagnosticLogger.nextShortSessionId()
        pipelineJob = serviceScope.launch {
            runBubbleAudioProcessingPipeline(
                pending = pending,
                sessionSid = sessionSid,
                preTranscribed = null,
                tailWaitMs = 0L,
                hadStreamingSession = false,
                releaseStartNano = System.nanoTime()
            )
        }
    }

    private fun startBubbleRecording() {
        feedbackResetJob?.cancel()
        idleHalfDockJob?.cancel()
        _halfDocked.value = false
        _livePartialText.value = ""
        _sessionIntentOverride.value = null

        if (!audioRecorder.hasRecordPermission()) {
            _holdGestureActive.value = false
            _holdCancelArmed.value = false
            vibrate(strong = true)
            showTemporaryFeedback("请先授予麦克风权限", isError = true)
            return
        }

        // Lock target fingerprint from the latest background-scanned snapshot so a mid-recording
        // page/chat switch can never inject text into the wrong chat window.
        val snapAtRecordStart = TypeFreeBubbleController.focusedInput.value
        lockedRecordingFingerprint = snapAtRecordStart.targetFingerprint
        lockedRecordingTargetKind = snapAtRecordStart.targetKind
        TypeFreeAccessibilityService.activeInstance?.scheduleFocusedInputRefresh(
            allowMultiWindowScan = true,
            delayMs = 0L
        )
        promoteToMicrophoneForeground()

        streamingPartialJob?.cancel()
        streamingPartialJob = null
        activeStreamingSession?.cancel()
        activeStreamingSession = null

        val sessionSid = ImeDiagnosticLogger.nextShortSessionId()
        activeVoiceSessionSid = sessionSid
        val settingsSnap = repository.settings.value
        val streamSession = aiEngine.openLiveStreamingSession(settingsSnap)

        val res = audioRecorder.startRecording(
            scope = serviceScope,
            onStreamChunk = if (streamSession != null) {
                { pcmChunk -> streamSession.sendPcmFrame(pcmChunk) }
            } else {
                null
            },
            pauseMediaPlayback = settingsSnap.pauseMediaWhileRecording,
            whisperMode = settingsSnap.whisperModeEnabled,
            onAudioFocusLost = {
                serviceScope.launch {
                    _holdGestureActive.value = false
                    _holdCancelArmed.value = false
                    finishBubbleRecordingAndInject()
                }
            }
        )
        res.fold(
            onSuccess = {
                activeStreamingSession = streamSession
                if (streamSession != null) {
                    streamingPartialJob = serviceScope.launch {
                        streamSession.partialText.collect { partial ->
                            if (_phase.value is BubblePhase.Recording) {
                                _livePartialText.value = partial.trim()
                            }
                        }
                    }
                }
                serviceScope.launch {
                    aiEngine.prewarmEndpoints(
                        settings = settingsSnap,
                        isSecureField = snapAtRecordStart.isSensitivePassword
                    )
                }
                vibrate(strong = true)
                _phase.value = BubblePhase.Recording
            },
            onFailure = { err ->
                streamSession?.cancel()
                _holdGestureActive.value = false
                _holdCancelArmed.value = false
                demoteFromForeground()
                activeVoiceSessionSid = ""
                ImeDiagnosticLogger.record(
                    category = "BUBBLE",
                    event = "start_fail",
                    detail = "sid=$sessionSid code=${ImeDiagnosticLogger.classifyVoiceErrorCode(err, "E:MIC_START")}"
                )
                vibrate(strong = true)
                showTemporaryFeedback(err.message ?: "无法开始录音", isError = true)
            }
        )
    }

    private fun finishBubbleRecordingAndInject() {
        if (_phase.value !is BubblePhase.Recording) return
        val releaseStartNano = System.nanoTime()
        val sessionSid = activeVoiceSessionSid.ifBlank { ImeDiagnosticLogger.nextShortSessionId() }
        activeVoiceSessionSid = ""
        val chosenIntentOverride = _sessionIntentOverride.value
        streamingPartialJob?.cancel()
        streamingPartialJob = null
        val liveSession = activeStreamingSession
        activeStreamingSession = null
        vibrate(strong = true)
        pipelineJob?.cancel()
        pipelineJob = serviceScope.launch {
            val stopIoStartNano = System.nanoTime()
            val stopRes = audioRecorder.stopRecording()
            val stopIoMs = ((System.nanoTime() - stopIoStartNano) / 1_000_000L).coerceAtLeast(1L)
            demoteFromForeground()
            stopRes.fold(
                onSuccess = { recorded ->
                    val settings = repository.settings.value
                    var preTranscribed: String? = null
                    var tailWaitMs = 0L

                    if (liveSession != null) {
                        _phase.value = BubblePhase.Processing("收尾中…")
                        val tailStart = System.currentTimeMillis()
                        val streamRes = liveSession.finishAndAwaitFinal()
                        tailWaitMs = (System.currentTimeMillis() - tailStart).coerceAtLeast(0L)

                        val streamErr = streamRes.exceptionOrNull()
                        if (streamErr is IllegalStateException) {
                            ImeDiagnosticLogger.record(
                                category = "BUBBLE",
                                event = "cfg_err",
                                detail = "sid=$sessionSid code=${ImeDiagnosticLogger.classifyVoiceErrorCode(streamErr, "E:NO_KEY")}"
                            )
                            vibrate(strong = true)
                            showTemporaryFeedback((streamErr.message ?: "API 未配置").take(18), isError = true)
                            return@launch
                        }
                        if (streamErr != null) {
                            ImeDiagnosticLogger.record(
                                category = "ASR_FALLBACK",
                                event = "bubble_stream_to_wav",
                                detail = "sid=$sessionSid proto=${settings.sttConfig.protocol.name} code=${ImeDiagnosticLogger.classifyVoiceErrorCode(streamErr, "E:WS_FALLBACK")}"
                            )
                        }
                        val candidate = streamRes.getOrNull()?.trim().orEmpty()
                        if (candidate.isNotEmpty() && !AiPipelineEngine.isHallucinatedSilence(candidate)) {
                            preTranscribed = candidate
                            _livePartialText.value = candidate
                        }
                    }

                    if (preTranscribed == null && !recorded.hasValidSpeech) {
                        liveSession?.cancel()
                        ImeDiagnosticLogger.record(
                            category = "BUBBLE",
                            event = "silent",
                            detail = "sid=$sessionSid durMs=${recorded.durationMs.coerceAtMost(99_999L)} code=E:VAD_SILENT"
                        )
                        vibrate(strong = true)
                        showTemporaryFeedback("未检测到说话声", isError = true)
                        return@launch
                    }

                    val lockedFingerprint = lockedRecordingFingerprint
                    val lockedKind = lockedRecordingTargetKind
                    val liveSnap = TypeFreeAccessibilityService.activeInstance?.refreshFocusedInputStateAsync()
                        ?: TypeFreeBubbleController.focusedInput.value
                    val pkg = liveSnap.packageName
                    val appName = repository.resolveAppName(pkg)
                    val selectedText = if (liveSnap.targetKind == BubbleTargetKind.FOCUSED) liveSnap.selectedText else ""
                    val surroundingContext = if (liveSnap.targetKind == BubbleTargetKind.FOCUSED) liveSnap.surroundingBeforeCursor else ""
                    val intentMode = BubbleInteractionPolicy.resolveEffectiveBubbleIntent(
                        overrideIntent = chosenIntentOverride,
                        selectedText = selectedText
                    )
                    val pendingAudio = PendingBubbleRetryAudio(
                        wavFile = recorded.wavFile,
                        durationMs = recorded.durationMs,
                        intentMode = intentMode,
                        selectedText = selectedText,
                        surroundingContext = surroundingContext,
                        targetPackage = pkg,
                        targetAppName = appName,
                        inputType = liveSnap.inputType,
                        isSensitivePassword = liveSnap.isSensitivePassword,
                        lockedFingerprint = lockedFingerprint,
                        lockedKind = lockedKind,
                        stopIoMs = stopIoMs
                    )
                    lastPendingRetryAudio = pendingAudio
                    runBubbleAudioProcessingPipeline(
                        pending = pendingAudio,
                        sessionSid = sessionSid,
                        preTranscribed = preTranscribed,
                        tailWaitMs = tailWaitMs,
                        hadStreamingSession = liveSession != null,
                        releaseStartNano = releaseStartNano
                    )
                },
                onFailure = { err ->
                    liveSession?.cancel()
                    ImeDiagnosticLogger.record(
                        category = "BUBBLE",
                        event = "rec_fail",
                        detail = "sid=$sessionSid code=${ImeDiagnosticLogger.classifyVoiceErrorCode(err, "E:AUDIO_SHORT")}"
                    )
                    _livePartialText.value = ""
                    showTemporaryFeedback((err.message ?: "录音太短").take(16), isError = true)
                }
            )
        }
    }

    private suspend fun runBubbleAudioProcessingPipeline(
        pending: PendingBubbleRetryAudio,
        sessionSid: String,
        preTranscribed: String?,
        tailWaitMs: Long,
        hadStreamingSession: Boolean,
        releaseStartNano: Long
    ) {
        val settings = repository.settings.value
        val (activeStyle, _) = repository.resolveActiveStyle(pending.targetPackage, pending.inputType)
        val intentMode = pending.intentMode
        val processingStageLabel = when {
            settings.pipelineMode == PipelineMode.MULTIMODAL_DIRECT -> when (intentMode) {
                VoiceIntentMode.TRANSLATE -> "直译中…"
                VoiceIntentMode.HELP_ME_WRITE -> "帮写中…"
                VoiceIntentMode.SPEAK_TO_EDIT -> "改写中…"
                else -> "直出中…"
            }
            preTranscribed != null -> when (intentMode) {
                VoiceIntentMode.TRANSLATE -> "翻译中…"
                VoiceIntentMode.HELP_ME_WRITE -> "帮写中…"
                VoiceIntentMode.SPEAK_TO_EDIT -> "改写中…"
                else -> "润色中…"
            }
            else -> "识别中…"
        }
        _phase.value = BubblePhase.Processing(processingStageLabel)

        val result = aiEngine.processVoiceAudio(
            wavFile = pending.wavFile,
            settings = settings,
            activeStyle = activeStyle,
            targetAppName = pending.targetAppName,
            selectedText = pending.selectedText,
            surroundingBeforeCursor = pending.surroundingContext,
            intentMode = intentMode,
            translateTargetLanguage = settings.activeTranslateTarget,
            preTranscribedText = preTranscribed,
            sttTailWaitMs = tailWaitMs,
            onStageChanged = { stage ->
                _phase.value = BubblePhase.Processing(
                    when (stage) {
                        PipelineStage.TRANSCRIBING_STT -> "识别中…"
                        PipelineStage.POLISHING_LLM -> when (intentMode) {
                            VoiceIntentMode.TRANSLATE -> "翻译中…"
                            VoiceIntentMode.HELP_ME_WRITE -> "帮写中…"
                            VoiceIntentMode.SPEAK_TO_EDIT -> "改写中…"
                            else -> "润色中…"
                        }
                        PipelineStage.MULTIMODAL_PROCESSING -> "生成中…"
                    }
                )
            }
        )

        result.fold(
            onSuccess = { exec ->
                val finalOut = exec.finalOutput
                lastRetryOutputText = finalOut
                val commitStartNano = System.nanoTime()
                val a11y = TypeFreeAccessibilityService.activeInstance
                val insertOutcome = a11y?.insertPolishedTextAsync(
                    polishedText = finalOut,
                    expectedFingerprint = pending.lockedFingerprint,
                    expectedTargetKind = pending.lockedKind
                ) ?: BubbleInsertOutcome.COPIED_FALLBACK
                val inserted = insertOutcome == BubbleInsertOutcome.INSERTED
                if (!inserted) {
                    copyToClipboard(finalOut)
                }
                val commitDoneNano = System.nanoTime()
                val commitMs = ((commitDoneNano - commitStartNano) / 1_000_000L).coerceAtLeast(1L)
                val postReleaseE2eMs = ((commitDoneNano - releaseStartNano) / 1_000_000L).coerceAtLeast(1L)
                val isIncognito = settings.manualIncognitoMode ||
                    pending.isSensitivePassword ||
                    ImeLogic.isIncognitoImeOptions(
                        imeOptions = 0,
                        inputType = pending.inputType,
                        manualIncognitoMode = settings.manualIncognitoMode
                    )
                if (isIncognito) {
                    runCatching { pending.wavFile.delete() }
                    lastPendingRetryAudio = null
                } else {
                    val resolvedHostName = if (pending.targetAppName == "未知应用") "悬浮胶囊" else pending.targetAppName
                    val voiceTrace = VoiceLatencyTraceAssembler.assemble(
                        micInitMs = 0L,
                        recordingDurationMs = pending.durationMs,
                        firstPartialMs = 0L,
                        hadStreamingSession = hadStreamingSession,
                        stopIoMs = pending.stopIoMs,
                        commitMs = commitMs,
                        measuredPostReleaseMs = postReleaseE2eMs,
                        exec = exec,
                        hostAppName = resolvedHostName
                    )
                    if (settings.inputStatsEnabled) {
                        repository.dailyStatsStore.recordTokenUsage(
                            usage = exec.tokenUsage,
                            modelName = exec.modelName,
                            featureKey = TokenFeatureKeys.fromVoiceIntent(
                                intent = intentMode,
                                isMultimodalAudio = settings.pipelineMode == PipelineMode.MULTIMODAL_DIRECT
                            ),
                            enabled = true,
                            incognito = false
                        )
                    }
                    val archivedWav = WavAudioRecorder.archiveWavForHistory(
                        baseDir = filesDir,
                        wavFile = pending.wavFile,
                        retention = settings.historyRetention
                    )
                    repository.addHistory(
                        HistoryRecord(
                            targetAppName = resolvedHostName,
                            targetPackage = pending.targetPackage,
                            styleName = activeStyle.name,
                            isSpeakToEdit = intentMode == VoiceIntentMode.SPEAK_TO_EDIT,
                            intentMode = intentMode,
                            originalSelectedText = pending.selectedText,
                            rawTranscript = exec.rawTranscript,
                            polishedText = finalOut,
                            durationMs = pending.durationMs,
                            latencyMs = voiceTrace.postReleaseTotalMs,
                            modeLabel = "胶囊 · ${exec.modeSummary}",
                            audioFilePath = archivedWav.absolutePath,
                            executionSource = exec.executionSource.name,
                            voiceTrace = voiceTrace
                        )
                    )
                }
                vibrate(strong = false)
                runCatching {
                    aiEngine.prewarmLiveStreamingIfNeeded(
                        settings = settings,
                        isSecureField = pending.isSensitivePassword
                    )
                }
                ImeDiagnosticLogger.record(
                    category = "BUBBLE",
                    event = "done",
                    detail = "sid=$sessionSid intent=${intentMode.name} insert=${insertOutcome.name} durMs=${pending.durationMs.coerceAtMost(99_999L)} rawLen=${exec.rawTranscript.length} outLen=${finalOut.length}"
                )
                _livePartialText.value = ""
                when (insertOutcome) {
                    BubbleInsertOutcome.INSERTED -> showTemporaryFeedback(
                        message = "✓ 已上屏",
                        isError = false,
                        action = BubbleFeedbackAction.UNDO
                    )
                    BubbleInsertOutcome.TARGET_MISMATCH_COPIED -> showTemporaryFeedback(
                        message = "已切页 · 已复制",
                        isError = false,
                        action = BubbleFeedbackAction.RETRY_INSERT
                    )
                    BubbleInsertOutcome.COPIED_FALLBACK -> showTemporaryFeedback(
                        message = "✓ 已复制剪贴板",
                        isError = false,
                        action = BubbleFeedbackAction.RETRY_INSERT
                    )
                }
            },
            onFailure = { err ->
                if (err is CancellationException) return@fold
                ImeDiagnosticLogger.record(
                    category = "BUBBLE",
                    event = "fail",
                    detail = "sid=$sessionSid intent=${intentMode.name} durMs=${pending.durationMs.coerceAtMost(99_999L)} code=${ImeDiagnosticLogger.classifyVoiceErrorCode(err, "E:PIPELINE")}"
                )
                vibrate(strong = true)
                _livePartialText.value = ""
                val canRetryAudio = pending.wavFile.isFile && pending.wavFile.length() > 44L
                showTemporaryFeedback(
                    message = (err.message ?: "处理失败").take(12),
                    isError = true,
                    action = if (canRetryAudio) BubbleFeedbackAction.RETRY_AUDIO else BubbleFeedbackAction.NONE,
                    durationMs = BubbleInteractionPolicy.FEEDBACK_ERROR_DURATION_MS
                )
            }
        )
    }

    private fun cancelBubbleAction() {
        vibrate(strong = false)
        val sid = activeVoiceSessionSid
        activeVoiceSessionSid = ""
        if (sid.isNotBlank()) {
            ImeDiagnosticLogger.record(
                category = "BUBBLE",
                event = "cancel",
                detail = "sid=$sid"
            )
        }
        streamingPartialJob?.cancel()
        streamingPartialJob = null
        activeStreamingSession?.cancel()
        activeStreamingSession = null
        pipelineJob?.cancel()
        feedbackResetJob?.cancel()
        _holdGestureActive.value = false
        _holdCancelArmed.value = false
        _livePartialText.value = ""
        _sessionIntentOverride.value = null
        serviceScope.launch { audioRecorder.cancelRecording() }
        demoteFromForeground()
        _phase.value = BubblePhase.Idle
    }

    private fun showTemporaryFeedback(
        message: String,
        isError: Boolean,
        action: BubbleFeedbackAction = BubbleFeedbackAction.NONE,
        durationMs: Long = if (isError) {
            BubbleInteractionPolicy.FEEDBACK_ERROR_DURATION_MS
        } else {
            BubbleInteractionPolicy.FEEDBACK_SUCCESS_DURATION_MS
        }
    ) {
        feedbackResetJob?.cancel()
        _phase.value = BubblePhase.Feedback(message, isError, action)
        feedbackResetJob = serviceScope.launch {
            delay(durationMs)
            if (_phase.value is BubblePhase.Feedback) {
                _phase.value = BubblePhase.Idle
            }
        }
    }

    private fun promoteToMicrophoneForeground() {
        try {
            val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("TypeFree 悬浮语音胶囊")
                .setContentText("正在聆听语音输入…")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
        }
    }

    private fun demoteFromForeground() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
    }

    private fun registerRestoreBroadcastReceiver() {
        if (restoreReceiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                this,
                restoreBubbleReceiver,
                IntentFilter(ACTION_RESTORE_BUBBLE),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            restoreReceiverRegistered = true
        }
    }

    private fun unregisterRestoreBroadcastReceiver() {
        if (!restoreReceiverRegistered) return
        restoreReceiverRegistered = false
        runCatching { unregisterReceiver(restoreBubbleReceiver) }
    }

    private fun postHiddenRestoreNotification(): Boolean {
        return try {
            if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                return false
            }
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
            val restoreIntent = Intent(ACTION_RESTORE_BUBBLE).apply {
                setPackage(packageName)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                this,
                NOTIFICATION_ID_HIDDEN,
                restoreIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID_RESTORE)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("TypeFree 悬浮语音胶囊已临时隐藏")
                .setContentText("点击此处立即恢复屏幕悬浮声波球")
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setSilent(true)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .addAction(0, "立即恢复", pendingIntent)
                .build()
            mgr.notify(NOTIFICATION_ID_HIDDEN, notification)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun cancelHiddenRestoreNotification() {
        try {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            mgr.cancel(NOTIFICATION_ID_HIDDEN)
        } catch (_: Exception) {
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val micChannel = NotificationChannel(
                CHANNEL_ID,
                "TypeFree 语音录音服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保障悬浮胶囊在跨应用时稳定录音"
                setShowBadge(false)
            }
            val restoreChannel = NotificationChannel(
                CHANNEL_ID_RESTORE,
                "TypeFree 悬浮胶囊恢复入口",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "临时隐藏悬浮语音胶囊后，提供通知栏一键恢复入口"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(micChannel)
            mgr.createNotificationChannel(restoreChannel)
        }
    }

    private fun copyToClipboard(text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("TypeFree", text))
        } catch (_: Exception) {
        }
    }

    private fun vibrate(strong: Boolean) {
        if (!repository.settings.value.hapticFeedback) return
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(
                VibrationEffect.createOneShot(
                    if (strong) 22L else 10L,
                    if (strong) 170 else 90
                )
            )
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ACTION_RESTORE_BUBBLE = "com.typefree.ime.action.RESTORE_FLOATING_BUBBLE"
        private const val CHANNEL_ID = "typefree_bubble_mic"
        private const val CHANNEL_ID_RESTORE = "typefree_bubble_restore"
        private const val NOTIFICATION_ID = 2100
        private const val NOTIFICATION_ID_HIDDEN = 2101

        private const val ORB_WINDOW_DP = 64
        private const val ORB_AWAKE_EDGE_MARGIN_DP = 4
        private const val CAPSULE_WINDOW_WIDTH_DP = 256
        private const val CAPSULE_WINDOW_HEIGHT_DP = 140
        private const val AUX_STACK_HEIGHT_DP = 76
        private const val STATUS_BAR_GUARD_DP = 28
        private const val IME_CLEARANCE_DP = 12
        private const val DISMISS_WINDOW_WIDTH_DP = 220
        private const val DISMISS_WINDOW_HEIGHT_DP = 84
        private const val DISMISS_BOTTOM_MARGIN_DP = 34
        private const val DISMISS_HIT_RADIUS_DP = 76f
    }
}

@Composable
private fun BubbleIdleOrbWidget(
    isDark: Boolean,
    dockLeft: Boolean,
    halfDocked: Boolean,
    visuallyHiddenForHold: Boolean,
    hasSelectedText: Boolean
) {
    val primaryFill = if (isDark) Color(0xFFF4F4F6) else Color(0xFF141417)
    val contentFg = if (isDark) Color(0xFF141417) else Color(0xFFFFFFFF)
    val haloRing = if (isDark) Color(0x38FFFFFF) else Color(0x22000000)

    val targetOffsetDp = BubbleInteractionPolicy.computeHalfDockOffsetDp(dockLeft, halfDocked)
    val animatedOffsetX by animateDpAsState(
        targetValue = targetOffsetDp.dp,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "OrbHalfDockOffset"
    )
    val animatedAlpha by animateFloatAsState(
        targetValue = when {
            visuallyHiddenForHold -> 0f
            halfDocked -> BubbleInteractionPolicy.HALF_DOCK_ALPHA
            else -> 1f
        },
        animationSpec = tween(durationMillis = if (visuallyHiddenForHold) 40 else 220),
        label = "OrbAlpha"
    )

    val edgeAlignment = if (dockLeft) Alignment.CenterStart else Alignment.CenterEnd

    Box(
        modifier = Modifier.size(64.dp),
        contentAlignment = edgeAlignment
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .size(56.dp)
                .graphicsLayer {
                    translationX = animatedOffsetX.toPx()
                    alpha = animatedAlpha
                }
                .clip(CircleShape)
                .background(haloRing)
                .padding(4.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .shadow(6.dp, CircleShape)
                    .clip(CircleShape)
                    .background(primaryFill),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TypeFreeIcons.VoiceWaveform,
                    contentDescription = "TypeFree 悬浮语音",
                    tint = contentFg,
                    modifier = Modifier.size(24.dp)
                )
            }
            if (hasSelectedText) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(2.dp)
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(TypeFreeEmerald)
                        .border(1.5.dp, Color.White, CircleShape)
                )
            }
        }
    }
}

@Composable
private fun BubbleActiveCapsuleWidget(
    isDark: Boolean,
    dockLeft: Boolean,
    auxBelowCapsule: Boolean,
    pillExpanded: Boolean,
    phase: BubblePhase,
    holdGestureActive: Boolean,
    holdCancelArmed: Boolean,
    livePartialText: String,
    effectiveIntent: VoiceIntentMode,
    hasSelectedText: Boolean,
    translateTarget: String,
    amplitudes: List<Float>,
    elapsedMs: Long,
    onSelectIntent: (VoiceIntentMode) -> Unit,
    onTapPrimary: () -> Unit,
    onCancel: () -> Unit,
    onFeedbackAction: (BubbleFeedbackAction) -> Unit
) {
    val primaryFill = if (isDark) Color(0xFFF4F4F6) else Color(0xFF141417)
    val contentFg = if (isDark) Color(0xFF141417) else Color(0xFFFFFFFF)
    val haloRing = if (isDark) Color(0x38FFFFFF) else Color(0x22000000)
    val auxBg = if (isDark) Color(0xEB222328) else Color(0xEB18191D)

    val isActive = phase !is BubblePhase.Idle
    var lastActivePhase by remember { mutableStateOf<BubblePhase>(BubblePhase.Recording) }
    if (isActive) {
        lastActivePhase = phase
    }

    val expandProgress by animateFloatAsState(
        targetValue = if (pillExpanded) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (pillExpanded) 185 else 155,
            easing = FastOutSlowInEasing
        ),
        label = "BubbleCapsuleProgress"
    )

    val displayActivePhase = if (isActive) phase else lastActivePhase
    val expandedPillWidth = when (displayActivePhase) {
        is BubblePhase.Recording -> if (holdGestureActive) 216.dp else 212.dp
        is BubblePhase.Processing -> 182.dp
        is BubblePhase.Feedback -> when {
            displayActivePhase.action != BubbleFeedbackAction.NONE -> 212.dp
            displayActivePhase.message.length > 8 -> 228.dp
            else -> 172.dp
        }
        else -> 212.dp
    }
    val currentPillWidth = 48.dp + (expandedPillWidth - 48.dp) * expandProgress
    val outerPad = (4f * (1f - expandProgress)).dp

    val isDangerBg = (displayActivePhase is BubblePhase.Recording && holdGestureActive && holdCancelArmed) ||
        (displayActivePhase is BubblePhase.Feedback && displayActivePhase.isError && expandProgress > 0.25f)
    val pillBg = if (isDangerBg) TypeFreeRose else primaryFill
    val activeFg = if (isDangerBg) Color.White else contentFg

    val dockAlignment = if (dockLeft) Alignment.CenterStart else Alignment.CenterEnd
    val horizontalAlign = if (dockLeft) Alignment.Start else Alignment.End
    val orbAlpha = (1f - expandProgress * 2.4f).coerceIn(0f, 1f)
    val detailAlpha = ((expandProgress - 0.35f) / 0.65f).coerceIn(0f, 1f)

    val showAuxContent = pillExpanded &&
        detailAlpha > 0.5f &&
        (displayActivePhase is BubblePhase.Recording || (displayActivePhase is BubblePhase.Processing && livePartialText.isNotBlank()))

    val auxSlot: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(76.dp),
            contentAlignment = if (auxBelowCapsule) {
                if (dockLeft) Alignment.TopStart else Alignment.TopEnd
            } else {
                if (dockLeft) Alignment.BottomStart else Alignment.BottomEnd
            }
        ) {
            AnimatedVisibility(
                visible = showAuxContent,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(110))
            ) {
                Column(
                    modifier = Modifier.padding(
                        top = if (auxBelowCapsule) 4.dp else 0.dp,
                        bottom = if (auxBelowCapsule) 0.dp else 4.dp
                    ),
                    horizontalAlignment = horizontalAlign,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (livePartialText.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 240.dp)
                                .shadow(4.dp, RoundedCornerShape(12.dp))
                                .clip(RoundedCornerShape(12.dp))
                                .background(auxBg)
                                .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = livePartialText,
                                color = Color.White,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (displayActivePhase is BubblePhase.Recording && !holdGestureActive) {
                        val modeOptions = buildList {
                            if (hasSelectedText) {
                                add(VoiceIntentMode.SPEAK_TO_EDIT)
                            }
                            add(VoiceIntentMode.DICTATE)
                            add(VoiceIntentMode.TRANSLATE)
                            add(VoiceIntentMode.HELP_ME_WRITE)
                        }.take(3)

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            modeOptions.forEach { mode ->
                                val selected = effectiveIntent == mode
                                Box(
                                    modifier = Modifier
                                        .height(25.dp)
                                        .shadow(3.dp, RoundedCornerShape(13.dp))
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(if (selected) TypeFreeEmerald else auxBg)
                                        .border(
                                            width = 0.8.dp,
                                            color = if (selected) Color.White.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(13.dp)
                                        )
                                        .clickable { onSelectIntent(mode) }
                                        .padding(horizontal = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = BubbleInteractionPolicy.shortModeLabel(mode, translateTarget),
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    } else if (displayActivePhase is BubblePhase.Recording && holdGestureActive && livePartialText.isBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(auxBg.copy(alpha = 0.86f))
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            val modeTag = BubbleInteractionPolicy.shortModeLabel(effectiveIntent, translateTarget)
                            val slideDir = if (dockLeft) "右滑或上滑取消" else "左滑或上滑取消"
                            Text(
                                text = "$modeTag · 松手发送 · $slideDir",
                                color = Color.White.copy(alpha = 0.92f),
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }

    val mainCapsuleSlot: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            contentAlignment = dockAlignment
        ) {
            Box(
                modifier = Modifier
                    .height(48.dp + outerPad * 2)
                    .width(currentPillWidth + outerPad * 2)
                    .clip(RoundedCornerShape(50))
                    .background(haloRing.copy(alpha = haloRing.alpha * (1f - expandProgress)))
                    .padding(outerPad),
                contentAlignment = dockAlignment
            ) {
                Box(
                    modifier = Modifier
                        .width(currentPillWidth)
                        .height(48.dp)
                        .shadow(6.dp, RoundedCornerShape(24.dp))
                        .clip(RoundedCornerShape(24.dp))
                        .background(pillBg),
                    contentAlignment = Alignment.Center
                ) {
                    if (orbAlpha > 0.01f) {
                        Box(
                            modifier = Modifier
                                .align(dockAlignment)
                                .size(48.dp)
                                .graphicsLayer { alpha = orbAlpha },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = TypeFreeIcons.VoiceWaveform,
                                contentDescription = "TypeFree 悬浮语音",
                                tint = contentFg,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    if (detailAlpha > 0.01f) {
                        Box(
                            modifier = Modifier
                                .requiredWidth(expandedPillWidth)
                                .height(48.dp)
                                .graphicsLayer { alpha = detailAlpha },
                            contentAlignment = Alignment.Center
                        ) {
                            when (displayActivePhase) {
                                is BubblePhase.Recording -> {
                                    if (holdGestureActive && holdCancelArmed) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = TypeFreeIcons.Close,
                                                contentDescription = "松手取消",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "松手取消本次语音",
                                                color = Color.White,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    } else if (holdGestureActive) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(TypeFreeEmerald)
                                            )
                                            RecordingWaveformBars(amplitudes = amplitudes, color = activeFg)
                                            Text(
                                                text = ImeLogic.formatElapsedTimer(elapsedMs),
                                                color = activeFg,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                style = TextStyle(fontFeatureSettings = "tnum"),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            Text(
                                                text = "松手发",
                                                color = activeFg.copy(alpha = 0.72f),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            // Primary Finish & Insert tap target (>150dp wide, clearly separated from Cancel)
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .clickable { onTapPrimary() }
                                                    .padding(start = 13.dp, end = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(TypeFreeEmerald)
                                                )
                                                RecordingWaveformBars(amplitudes = amplitudes, color = activeFg)
                                                Text(
                                                    text = ImeLogic.formatElapsedTimer(elapsedMs),
                                                    color = activeFg,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                                Text(
                                                    text = "完成",
                                                    color = TypeFreeEmerald,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .width(1.dp)
                                                    .height(22.dp)
                                                    .background(activeFg.copy(alpha = 0.16f))
                                            )

                                            // Dedicated 46dp × 48dp Cancel touch zone (prevents accidental send!)
                                            Box(
                                                modifier = Modifier
                                                    .width(46.dp)
                                                    .height(48.dp)
                                                    .clickable { onCancel() },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(30.dp)
                                                        .clip(CircleShape)
                                                        .background(activeFg.copy(alpha = 0.14f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = TypeFreeIcons.Close,
                                                        contentDescription = "取消录音",
                                                        tint = activeFg,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                is BubblePhase.Processing -> {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(start = 14.dp, end = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(15.dp),
                                                strokeWidth = 2.dp,
                                                color = activeFg
                                            )
                                            Text(
                                                text = displayActivePhase.label,
                                                color = activeFg,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }

                                        Box(
                                            modifier = Modifier
                                                .width(1.dp)
                                                .height(20.dp)
                                                .background(activeFg.copy(alpha = 0.16f))
                                        )

                                        Box(
                                            modifier = Modifier
                                                .width(42.dp)
                                                .height(48.dp)
                                                .clickable { onCancel() },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = TypeFreeIcons.Close,
                                                contentDescription = "取消处理",
                                                tint = activeFg.copy(alpha = 0.85f),
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }

                                is BubblePhase.Feedback -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clickable { onTapPrimary() }
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = displayActivePhase.message,
                                            color = activeFg,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (displayActivePhase.action != BubbleFeedbackAction.NONE) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            val actionLabel = when (displayActivePhase.action) {
                                                BubbleFeedbackAction.UNDO -> "撤回"
                                                BubbleFeedbackAction.RETRY_INSERT -> "补插"
                                                BubbleFeedbackAction.RETRY_AUDIO -> "重试"
                                                BubbleFeedbackAction.NONE -> ""
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .height(28.dp)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(activeFg.copy(alpha = 0.16f))
                                                    .clickable { onFeedbackAction(displayActivePhase.action) }
                                                    .padding(horizontal = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                if (displayActivePhase.action == BubbleFeedbackAction.UNDO) {
                                                    Icon(
                                                        imageVector = TypeFreeIcons.Undo,
                                                        contentDescription = "撤回",
                                                        tint = activeFg,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                }
                                                Text(
                                                    text = actionLabel,
                                                    color = activeFg,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                }

                                is BubblePhase.Idle -> Unit
                            }
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .width(256.dp)
            .height(140.dp),
        horizontalAlignment = horizontalAlign
    ) {
        if (auxBelowCapsule) {
            mainCapsuleSlot()
            auxSlot()
        } else {
            auxSlot()
            mainCapsuleSlot()
        }
    }
}

@Composable
private fun RecordingWaveformBars(
    amplitudes: List<Float>,
    color: Color
) {
    val sample = amplitudes.takeLast(5).let {
        if (it.size < 5) List(5 - it.size) { 0.25f } + it else it
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.5.dp)
    ) {
        sample.forEachIndexed { idx, amp ->
            val baseFactor = if (idx == 2) 1.0f else if (idx == 1 || idx == 3) 0.75f else 0.5f
            val barH = (6f + (amp.coerceIn(0.08f, 1f) * 16f * baseFactor)).dp
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(barH)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
private fun BubbleBottomDismissTarget(armed: Boolean) {
    val scale by animateFloatAsState(
        targetValue = if (armed) 1.07f else 1f,
        animationSpec = tween(140),
        label = "DismissTargetScale"
    )
    val bg = if (armed) TypeFreeRose else Color(0xD916181D)
    Box(
        modifier = Modifier
            .width(220.dp)
            .height(84.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(8.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
                .background(bg)
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = if (armed) 0.45f else 0.18f),
                    shape = RoundedCornerShape(24.dp)
                )
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(
                imageVector = TypeFreeIcons.Close,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = if (armed) "松手临时隐藏胶囊" else "拖至此处临时隐藏",
                color = Color.White,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
