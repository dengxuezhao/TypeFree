package com.typefree.ime.bubble

import com.typefree.ime.data.VoiceIntentMode
import kotlin.math.hypot
import kotlin.math.roundToInt

data class AbsoluteDragPosition(
    val windowX: Int,
    val windowY: Int,
    val centerXPx: Float,
    val centerYPx: Float
)

/**
 * Pure, framework-free interaction and geometry policy for the Android Floating Voice Capsule.
 * Kept isolated from Android WindowManager/Compose so all gesture thresholds, edge tucking,
 * keyboard avoidance, and dismiss hit-testing can be deterministically unit-tested.
 */
object BubbleInteractionPolicy {

    const val HOLD_TO_TALK_THRESHOLD_MS: Long = 280L
    const val HOLD_CANCEL_DISTANCE_DP: Float = 56f
    const val IDLE_HALF_DOCK_DELAY_MS: Long = 4_000L
    const val FEEDBACK_SUCCESS_DURATION_MS: Long = 3_200L
    const val FEEDBACK_ERROR_DURATION_MS: Long = 4_200L
    const val UNDO_WINDOW_MS: Long = 15_000L
    const val HALF_DOCK_OFFSET_DP: Float = 24f
    const val HALF_DOCK_ALPHA: Float = 0.48f

    /**
     * Computes absolute overlay window coordinates directly from screen-absolute pointer motion
     * (`MotionEvent.rawX/rawY`). Avoiding window-relative delta accumulation eliminates the
     * async WindowManager feedback loop that causes overlay orbs to oscillate or fly across screen.
     */
    fun computeAbsoluteDragPosition(
        startOrbLeftPx: Int,
        startOrbTopPx: Int,
        downRawX: Float,
        downRawY: Float,
        currentRawX: Float,
        currentRawY: Float,
        orbWidthPx: Int,
        orbHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        isRightAnchored: Boolean
    ): AbsoluteDragPosition {
        val maxLeft = (screenWidthPx - orbWidthPx).coerceAtLeast(0)
        val minTop = (screenHeightPx * 0.04f).roundToInt()
        val maxTop = (screenHeightPx - orbHeightPx).coerceAtLeast(minTop)
        val targetLeft = (startOrbLeftPx + (currentRawX - downRawX).roundToInt()).coerceIn(0, maxLeft)
        val targetTop = (startOrbTopPx + (currentRawY - downRawY).roundToInt()).coerceIn(minTop, maxTop)
        val windowX = if (isRightAnchored) maxLeft - targetLeft else targetLeft
        return AbsoluteDragPosition(
            windowX = windowX,
            windowY = targetTop,
            centerXPx = targetLeft + orbWidthPx / 2f,
            centerYPx = targetTop + orbHeightPx / 2f
        )
    }

    /**
     * Cycles to the next configured translation target language when the user taps an already-selected
     * `译·xx` pill inside the floating capsule.
     */
    fun nextTranslateTarget(currentTarget: String, availableTargets: List<String>): String {
        val cleaned = availableTargets.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isEmpty()) return currentTarget.ifBlank { "English (US)" }
        val idx = cleaned.indexOfFirst { it.equals(currentTarget.trim(), ignoreCase = true) }
        return if (idx < 0) cleaned.first() else cleaned[(idx + 1) % cleaned.size]
    }

    /**
     * Computes a safe Y coordinate for the floating orb so it never sits underneath an open
     * third-party IME keyboard, while preserving the user's preferred Y ratio once the IME closes.
     */
    fun computeKeyboardAvoidanceY(
        preferredY: Int,
        orbHeightPx: Int,
        screenHeightPx: Int,
        imeTopPx: Int,
        clearancePx: Int
    ): Int {
        if (screenHeightPx <= 0) return preferredY.coerceAtLeast(0)
        val minY = (screenHeightPx * 0.06f).toInt()
        val maxY = (screenHeightPx * 0.86f).toInt().coerceAtLeast(minY)
        val baseY = preferredY.coerceIn(minY, maxY)
        if (imeTopPx <= 0 || imeTopPx >= screenHeightPx) {
            return baseY
        }
        val safeAboveIme = (imeTopPx - orbHeightPx - clearancePx).coerceAtLeast(minY)
        return minOf(baseY, safeAboveIme)
    }

    /**
     * During Hold-to-Talk, sliding inward (away from the docked screen edge) OR upward beyond
     * [cancelThresholdPx] arms cancellation.
     */
    fun isHoldCancelArmed(
        totalDxPx: Float,
        totalDyPx: Float,
        dockLeft: Boolean,
        cancelThresholdPx: Float
    ): Boolean {
        val threshold = cancelThresholdPx.coerceAtLeast(1f)
        val inwardPx = if (dockLeft) totalDxPx else -totalDxPx
        val upwardPx = -totalDyPx
        return inwardPx >= threshold || upwardPx >= threshold
    }

    /**
     * Returns whether the orb center lies within the bottom-center temporary dismiss target.
     */
    fun isInBottomDismissZone(
        orbCenterXPx: Float,
        orbCenterYPx: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        dismissRadiusPx: Float,
        bottomMarginPx: Float
    ): Boolean {
        if (screenWidthPx <= 0 || screenHeightPx <= 0) return false
        val targetX = screenWidthPx * 0.5f
        val targetY = (screenHeightPx - bottomMarginPx).coerceAtLeast(0f)
        val dist = hypot((orbCenterXPx - targetX).toDouble(), (orbCenterYPx - targetY).toDouble())
        return dist <= dismissRadiusPx.toDouble()
    }

    /**
     * Resolves the effective [VoiceIntentMode] for a bubble dictation session.
     * An explicit session override (`TRANSLATE`, `HELP_ME_WRITE`, `DICTATE`) takes precedence;
     * otherwise selected text auto-switches to `SPEAK_TO_EDIT`.
     */
    fun resolveEffectiveBubbleIntent(
        overrideIntent: VoiceIntentMode?,
        selectedText: String
    ): VoiceIntentMode {
        val hasSelection = selectedText.isNotBlank()
        return when (overrideIntent) {
            VoiceIntentMode.TRANSLATE -> VoiceIntentMode.TRANSLATE
            VoiceIntentMode.HELP_ME_WRITE -> VoiceIntentMode.HELP_ME_WRITE
            VoiceIntentMode.DICTATE -> VoiceIntentMode.DICTATE
            VoiceIntentMode.SPEAK_TO_EDIT -> if (hasSelection) VoiceIntentMode.SPEAK_TO_EDIT else VoiceIntentMode.DICTATE
            else -> if (hasSelection) VoiceIntentMode.SPEAK_TO_EDIT else VoiceIntentMode.DICTATE
        }
    }

    fun shortModeLabel(intent: VoiceIntentMode, translateTarget: String = ""): String {
        return when (intent) {
            VoiceIntentMode.DICTATE -> "口述"
            VoiceIntentMode.SPEAK_TO_EDIT -> "改写"
            VoiceIntentMode.HELP_ME_WRITE -> "帮写"
            VoiceIntentMode.TRANSLATE -> {
                val clean = translateTarget.trim()
                val shortTarget = when {
                    clean.contains("English", ignoreCase = true) || clean.contains("英") -> "英"
                    clean.contains("日") || clean.contains("Japan", ignoreCase = true) -> "日"
                    clean.contains("韩") || clean.contains("韓") || clean.contains("Korea", ignoreCase = true) -> "韩"
                    clean.contains("中文") || clean.contains("Chinese", ignoreCase = true) -> "中"
                    clean.contains("法") || clean.contains("French", ignoreCase = true) -> "法"
                    clean.contains("德") || clean.contains("German", ignoreCase = true) -> "德"
                    clean.contains("西") || clean.contains("Español", ignoreCase = true) || clean.contains("Spanish", ignoreCase = true) -> "西"
                    else -> ""
                }
                if (shortTarget.isNotEmpty()) "译·$shortTarget" else "快译"
            }
        }
    }

    /**
     * Computes the horizontal tuck offset in dp inside the fixed 64dp orb window so half-docking
     * never requires resizing or repositioning the Android overlay WindowManager layout.
     */
    fun computeHalfDockOffsetDp(dockLeft: Boolean, halfDocked: Boolean): Float {
        if (!halfDocked) return 0f
        return if (dockLeft) -HALF_DOCK_OFFSET_DP else HALF_DOCK_OFFSET_DP
    }

    /**
     * Decides whether the auxiliary subtitle + mode strip above the active capsule should flip
     * below the capsule to avoid clipping under the system status bar.
     */
    fun shouldPlaceAuxBelowCapsule(orbTopYPx: Int, auxHeightPx: Int, statusBarGuardPx: Int): Boolean {
        return orbTopYPx < (auxHeightPx + statusBarGuardPx)
    }

    /**
     * Pure undo text restoration helper: restores [previousFullText] if [currentText] matches the
     * exact post-insert state, or strips trailing [insertedText] as a safe fallback.
     */
    fun computeUndoRestoredText(
        currentText: String,
        insertedText: String,
        previousFullText: String?,
        insertStart: Int,
        insertEnd: Int
    ): String? {
        if (insertedText.isEmpty()) return null
        if (previousFullText != null) {
            val safeStart = insertStart.coerceIn(0, previousFullText.length)
            val safeEnd = insertEnd.coerceIn(safeStart, previousFullText.length)
            val expectedAfterInsert = buildString {
                append(previousFullText.substring(0, safeStart))
                append(insertedText)
                append(previousFullText.substring(safeEnd))
            }
            if (currentText == expectedAfterInsert) {
                return previousFullText
            }
        }
        if (currentText.endsWith(insertedText)) {
            return currentText.dropLast(insertedText.length)
        }
        return null
    }
}
