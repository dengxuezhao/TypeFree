package com.typefree.ime.ime

import android.content.res.Configuration
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.typefree.ime.data.AppSettings
import com.typefree.ime.i18n.AppLang
import com.typefree.ime.i18n.AppStrings
import com.typefree.ime.i18n.LocalAppLanguage
import com.typefree.ime.i18n.tr
import com.typefree.ime.ui.theme.LocalTypeFreeKeyboardPalette
import com.typefree.ime.ui.theme.TypeFreeEmerald
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure, deterministic drag math and detent-haptic helpers for WeChat-style Stage-1
 * top/bottom/left/right inline keyboard drag resize.
 */
internal object InlineResizeMath {

    enum class ActiveDragHandle {
        NONE,
        TOP_HEIGHT,
        BOTTOM_LIFT,
        LEFT_MARGIN,
        RIGHT_MARGIN
    }

    /**
     * Computes continuous `heightScale` (`0.85f .. 1.25f`, step `0.01f`) from vertical drag
     * displacement [totalDeltaYPx] in stationary stage coordinates (negative = drag up = taller).
     */
    fun computeDraggedHeightScale(
        startScale: Float,
        totalDeltaYPx: Float,
        density: Float,
        effectiveBaseKeyAreaDp: Float,
        maxScaleAllowed: Float = KeyboardMetrics.MAX_HEIGHT_SCALE
    ): Float {
        if (density <= 0f || effectiveBaseKeyAreaDp <= 1f) {
            return KeyboardMetrics.clampHeightScale(startScale)
        }
        val deltaDp = -totalDeltaYPx / density
        val rawScale = startScale + (deltaDp / effectiveBaseKeyAreaDp)
        val cappedMax = maxScaleAllowed.coerceIn(KeyboardMetrics.MIN_HEIGHT_SCALE, KeyboardMetrics.MAX_HEIGHT_SCALE)
        return KeyboardMetrics.clampHeightScale(rawScale).coerceAtMost(cappedMax)
    }

    /**
     * Computes continuous portrait `bottomLiftDp` (`0 .. 64`) from vertical drag displacement
     * [totalDeltaYPx] in stationary stage coordinates (negative = drag up = increase lift).
     */
    fun computeDraggedBottomLiftDp(
        startLiftDp: Int,
        totalDeltaYPx: Float,
        density: Float,
        maxLiftAllowedDp: Int = KeyboardMetrics.MAX_BOTTOM_LIFT_DP
    ): Int {
        if (density <= 0f) {
            return startLiftDp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)
        }
        val deltaDp = (-totalDeltaYPx / density).roundToInt()
        val cappedMax = maxLiftAllowedDp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)
        return (startLiftDp + deltaDp).coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, cappedMax)
    }

    /**
     * Computes continuous portrait `sideMarginDp` (`0 .. 36`) from horizontal drag displacement
     * [totalDeltaXPx]. Left handle: positive deltaX (inward) increases margin. Right handle:
     * negative deltaX (inward) increases margin. Both sides always share the same value.
     */
    fun computeDraggedSideMarginDp(
        startMarginDp: Int,
        totalDeltaXPx: Float,
        density: Float,
        fromLeftHandle: Boolean,
        maxMarginAllowedDp: Int = KeyboardMetrics.MAX_SIDE_MARGIN_DP
    ): Int {
        if (density <= 0f) {
            return startMarginDp.coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, KeyboardMetrics.MAX_SIDE_MARGIN_DP)
        }
        val signedDeltaPx = if (fromLeftHandle) totalDeltaXPx else -totalDeltaXPx
        val deltaDp = (signedDeltaPx / density).roundToInt()
        val cappedMax = maxMarginAllowedDp.coerceIn(
            KeyboardMetrics.MIN_SIDE_MARGIN_DP,
            KeyboardMetrics.MAX_SIDE_MARGIN_DP
        )
        return (startMarginDp + deltaDp).coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, cappedMax)
    }

    fun pickActiveDragHandle(
        downX: Float,
        downY: Float,
        stageWidthPx: Float,
        keyboardTopYPx: Float,
        liftBoundaryYPx: Float,
        sideMarginPx: Float,
        hitHalfPx: Float
    ): ActiveDragHandle? {
        val leftEdgeXPx = sideMarginPx.coerceIn(0f, stageWidthPx)
        val rightEdgeXPx = (stageWidthPx - sideMarginPx).coerceIn(0f, stageWidthPx)
        val distTop = abs(downY - keyboardTopYPx)
        val distBottom = abs(downY - liftBoundaryYPx)
        val distLeft = abs(downX - leftEdgeXPx)
        val distRight = abs(downX - rightEdgeXPx)
        val inKeyBodyY = downY >= keyboardTopYPx && downY <= liftBoundaryYPx

        var best: ActiveDragHandle? = null
        var bestDist = Float.POSITIVE_INFINITY
        fun consider(handle: ActiveDragHandle, dist: Float, eligible: Boolean) {
            if (eligible && dist <= hitHalfPx && dist < bestDist) {
                best = handle
                bestDist = dist
            }
        }
        consider(ActiveDragHandle.TOP_HEIGHT, distTop, eligible = true)
        consider(ActiveDragHandle.BOTTOM_LIFT, distBottom, eligible = true)
        consider(ActiveDragHandle.LEFT_MARGIN, distLeft, eligible = inKeyBodyY)
        consider(ActiveDragHandle.RIGHT_MARGIN, distRight, eligible = inKeyBodyY)
        if (best != null) return best
        return if (downY >= keyboardTopYPx) ActiveDragHandle.NONE else null
    }

    /**
     * Returns `true` when dragging crosses or lands on a default detent (`1.08f` / `36dp`) or
     * reaches either bound (`0.85f` / `1.25f` / `0dp` / `64dp`).
     */
    fun shouldTriggerDetentHaptic(
        prevScale: Float,
        nextScale: Float,
        prevLiftDp: Int,
        nextLiftDp: Int,
        prevMarginDp: Int = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP,
        nextMarginDp: Int = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
    ): Boolean {
        val prevS = KeyboardMetrics.clampHeightScale(prevScale)
        val nextS = KeyboardMetrics.clampHeightScale(nextScale)
        if (abs(nextS - prevS) >= 0.005f) {
            val hitDefaultScale = abs(nextS - KeyboardMetrics.DEFAULT_HEIGHT_SCALE) < 0.005f ||
                (prevS < KeyboardMetrics.DEFAULT_HEIGHT_SCALE && nextS > KeyboardMetrics.DEFAULT_HEIGHT_SCALE) ||
                (prevS > KeyboardMetrics.DEFAULT_HEIGHT_SCALE && nextS < KeyboardMetrics.DEFAULT_HEIGHT_SCALE)
            val hitScaleExtreme = abs(nextS - KeyboardMetrics.MIN_HEIGHT_SCALE) < 0.005f ||
                abs(nextS - KeyboardMetrics.MAX_HEIGHT_SCALE) < 0.005f
            if (hitDefaultScale || hitScaleExtreme) return true
        }
        if (nextLiftDp != prevLiftDp) {
            val hitDefaultLift = nextLiftDp == KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP ||
                (prevLiftDp < KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP && nextLiftDp > KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP) ||
                (prevLiftDp > KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP && nextLiftDp < KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP)
            val hitLiftExtreme = nextLiftDp == KeyboardMetrics.MIN_BOTTOM_LIFT_DP ||
                nextLiftDp == KeyboardMetrics.MAX_BOTTOM_LIFT_DP
            if (hitDefaultLift || hitLiftExtreme) return true
        }
        if (nextMarginDp != prevMarginDp) {
            val hitDefaultMargin = nextMarginDp == KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
            val hitMarginExtreme = nextMarginDp == KeyboardMetrics.MIN_SIDE_MARGIN_DP ||
                nextMarginDp == KeyboardMetrics.MAX_SIDE_MARGIN_DP
            if (hitDefaultMargin || hitMarginExtreme) return true
        }
        return false
    }

    fun formatLiveReadout(
        heightScale: Float,
        bottomLiftDp: Int,
        lang: AppLang,
        sideMarginDp: Int = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
    ): String {
        val pct = KeyboardMetrics.formatHeightScalePercent(heightScale)
        val lift = bottomLiftDp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)
        val margin = sideMarginDp.coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, KeyboardMetrics.MAX_SIDE_MARGIN_DP)
        return AppStrings.pick(
            lang,
            "键区 $pct · 垫高 ${lift}dp · 边距 ${margin}dp",
            "Keys $pct · Lift ${lift}dp · Inset ${margin}dp",
            "鍵區 $pct · 墊高 ${lift}dp · 邊距 ${margin}dp"
        )
    }
}

/**
 * WeChat-style Stage-1 in-place top/bottom/left/right continuous drag-resize overlay.
 *
 * Mounted inside the stationary fixed-height stage (`inlineResizeStageHeightDp`) directly over
 * the bottom-aligned live keyboard so pointer deltas stay in stationary stage coordinates
 * (0px IME window relayout, 0 coordinate oscillation, 0 per-frame disk writes).
 */
@Composable
internal fun KeyboardInlineResizeOverlay(
    stageHeightDp: Int,
    keyboardFrameHeight: Dp,
    liftHeight: Dp,
    fixedChromeDp: Int,
    effectiveBaseKeyAreaDp: Float,
    previewHeightScale: Float,
    previewBottomLiftDp: Int,
    previewSideMarginDp: Int,
    sideMargin: Dp = 0.dp,
    onUpdatePreview: (heightScale: Float, bottomLiftDp: Int, sideMarginDp: Int) -> Unit,
    onResetPreview: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val appLang = LocalAppLanguage.current
    val density = LocalDensity.current
    val hostView = LocalView.current

    val latestScale by rememberUpdatedState(previewHeightScale)
    val latestLiftDp by rememberUpdatedState(previewBottomLiftDp)
    val latestMarginDp by rememberUpdatedState(previewSideMarginDp)
    val latestBaseKeyAreaDp by rememberUpdatedState(effectiveBaseKeyAreaDp)
    val latestOnUpdatePreview by rememberUpdatedState(onUpdatePreview)

    val stageHeightPx = with(density) { stageHeightDp.dp.toPx() }
    val keyboardFrameHeightPx = with(density) { keyboardFrameHeight.toPx() }
    val liftHeightPx = with(density) { liftHeight.toPx() }
    val handleHitHalfPx = with(density) { 32.dp.toPx() }
    val readoutHeightDp = 24.dp
    val readoutHeightPx = with(density) { readoutHeightDp.toPx() }
    val readoutGapAboveHandlePx = with(density) { 8.dp.toPx() }

    val keyboardTopYPx = (stageHeightPx - keyboardFrameHeightPx).coerceAtLeast(0f)
    val liftBoundaryYPx = (stageHeightPx - liftHeightPx).coerceIn(keyboardTopYPx, stageHeightPx)
    val latestKeyboardTopYPx by rememberUpdatedState(keyboardTopYPx)
    val latestLiftBoundaryYPx by rememberUpdatedState(liftBoundaryYPx)
    val sideMarginPx = with(density) { sideMargin.toPx() }
    val latestSideMarginPx by rememberUpdatedState(sideMarginPx)

    val maxAvailableFrameDp = (stageHeightDp - 44).coerceAtLeast(fixedChromeDp + 120)
    val latestMaxScaleAllowed by rememberUpdatedState(
        run {
            val maxKeyAreaDp = (maxAvailableFrameDp - fixedChromeDp - previewBottomLiftDp).coerceAtLeast(100)
            if (effectiveBaseKeyAreaDp > 1f) {
                (maxKeyAreaDp.toFloat() / effectiveBaseKeyAreaDp)
                    .coerceIn(KeyboardMetrics.MIN_HEIGHT_SCALE, KeyboardMetrics.MAX_HEIGHT_SCALE)
            } else {
                KeyboardMetrics.MAX_HEIGHT_SCALE
            }
        }
    )
    val latestMaxLiftAllowedDp by rememberUpdatedState(
        run {
            val currentKeyAreaDp = (effectiveBaseKeyAreaDp * previewHeightScale).roundToInt()
            (maxAvailableFrameDp - fixedChromeDp - currentKeyAreaDp)
                .coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)
        }
    )

    var activeHandle by remember { mutableStateOf(InlineResizeMath.ActiveDragHandle.NONE) }

    val isDefaultPreview = abs(
        KeyboardMetrics.clampHeightScale(previewHeightScale) - KeyboardMetrics.DEFAULT_HEIGHT_SCALE
    ) < 0.005f &&
        previewBottomLiftDp == KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP &&
        previewSideMarginDp == KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP

    val scrimColor = Color.Black.copy(alpha = if (palette.isDark) 0.44f else 0.34f)
    val liftTintColor = TypeFreeEmerald.copy(alpha = if (palette.isDark) 0.18f else 0.14f)
    val outlineColor = TypeFreeEmerald.copy(alpha = 0.92f)
    val handlePillHeightDp = 22.dp
    val handlePillHeightPx = with(density) { handlePillHeightDp.toPx() }
    val sideHandleWidthDp = 22.dp
    val sideHandleWidthPx = with(density) { sideHandleWidthDp.toPx() }
    val sideHandleHeightDp = 58.dp
    val sideHandleHeightPx = with(density) { sideHandleHeightDp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downX = down.position.x
                    val downY = down.position.y
                    val topY = latestKeyboardTopYPx
                    val bottomY = latestLiftBoundaryYPx

                    val picked = InlineResizeMath.pickActiveDragHandle(
                        downX = downX,
                        downY = downY,
                        stageWidthPx = size.width.toFloat(),
                        keyboardTopYPx = topY,
                        liftBoundaryYPx = bottomY,
                        sideMarginPx = latestSideMarginPx,
                        hitHalfPx = handleHitHalfPx
                    ) ?: return@awaitEachGesture

                    down.consume()
                    activeHandle = picked

                    if (picked == InlineResizeMath.ActiveDragHandle.NONE) {
                        // Consume stray touches over keyboard body so underlying keys never type.
                        while (true) {
                            val ev = awaitPointerEvent()
                            val chg = ev.changes.firstOrNull { it.id == down.id } ?: break
                            chg.consume()
                            if (!chg.pressed) break
                        }
                        return@awaitEachGesture
                    }

                    val startX = downX
                    val startY = downY
                    val startScale = latestScale
                    val startLiftDp = latestLiftDp
                    val startMarginDp = latestMarginDp
                    var prevScale = startScale
                    var prevLiftDp = startLiftDp
                    var prevMarginDp = startMarginDp

                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val chg = ev.changes.firstOrNull { it.id == down.id } ?: break
                            chg.consume()
                            if (!chg.pressed) break

                            val totalDeltaXPx = chg.position.x - startX
                            val totalDeltaYPx = chg.position.y - startY
                            val nextScale: Float
                            val nextLiftDp: Int
                            val nextMarginDp: Int
                            when (picked) {
                                InlineResizeMath.ActiveDragHandle.TOP_HEIGHT -> {
                                    nextScale = InlineResizeMath.computeDraggedHeightScale(
                                        startScale = startScale,
                                        totalDeltaYPx = totalDeltaYPx,
                                        density = density.density,
                                        effectiveBaseKeyAreaDp = latestBaseKeyAreaDp,
                                        maxScaleAllowed = latestMaxScaleAllowed
                                    )
                                    nextLiftDp = startLiftDp
                                    nextMarginDp = startMarginDp
                                }
                                InlineResizeMath.ActiveDragHandle.BOTTOM_LIFT -> {
                                    nextScale = startScale
                                    nextLiftDp = InlineResizeMath.computeDraggedBottomLiftDp(
                                        startLiftDp = startLiftDp,
                                        totalDeltaYPx = totalDeltaYPx,
                                        density = density.density,
                                        maxLiftAllowedDp = latestMaxLiftAllowedDp
                                    )
                                    nextMarginDp = startMarginDp
                                }
                                InlineResizeMath.ActiveDragHandle.LEFT_MARGIN,
                                InlineResizeMath.ActiveDragHandle.RIGHT_MARGIN -> {
                                    nextScale = startScale
                                    nextLiftDp = startLiftDp
                                    nextMarginDp = InlineResizeMath.computeDraggedSideMarginDp(
                                        startMarginDp = startMarginDp,
                                        totalDeltaXPx = totalDeltaXPx,
                                        density = density.density,
                                        fromLeftHandle = picked == InlineResizeMath.ActiveDragHandle.LEFT_MARGIN
                                    )
                                }
                                else -> {
                                    nextScale = startScale
                                    nextLiftDp = startLiftDp
                                    nextMarginDp = startMarginDp
                                }
                            }

                            if (abs(nextScale - prevScale) >= 0.005f ||
                                nextLiftDp != prevLiftDp ||
                                nextMarginDp != prevMarginDp
                            ) {
                                if (
                                    InlineResizeMath.shouldTriggerDetentHaptic(
                                        prevScale,
                                        nextScale,
                                        prevLiftDp,
                                        nextLiftDp,
                                        prevMarginDp,
                                        nextMarginDp
                                    )
                                ) {
                                    hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                prevScale = nextScale
                                prevLiftDp = nextLiftDp
                                prevMarginDp = nextMarginDp
                                latestOnUpdatePreview(nextScale, nextLiftDp, nextMarginDp)
                            }
                        }
                    } finally {
                        activeHandle = InlineResizeMath.ActiveDragHandle.NONE
                    }
                }
            }
    ) {
        // 1. Live keyboard body scrim + highlighted outline (divider + topBar + keyArea)
        val keyBodyHeightDp = (keyboardFrameHeight - liftHeight).coerceAtLeast(0.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = sideMargin)
                .offset { IntOffset(0, keyboardTopYPx.roundToInt()) }
                .height(keyBodyHeightDp)
                .background(scrimColor)
                .border(1.5.dp, outlineColor, RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
        )

        // 2. Bottom lift cushion visual highlight strip
        if (liftHeight > 0.dp) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, liftBoundaryYPx.roundToInt()) }
                    .height(liftHeight)
                    .background(liftTintColor)
                    .border(1.dp, TypeFreeEmerald.copy(alpha = 0.50f)),
                contentAlignment = Alignment.Center
            ) {
                if (liftHeight >= 20.dp) {
                    Text(
                        text = tr(
                            "底部垫高 ${previewBottomLiftDp}dp",
                            "Bottom Lift ${previewBottomLiftDp}dp",
                            "底部墊高 ${previewBottomLiftDp}dp"
                        ),
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // 3. Top center three-bar drag handle (`≡`) straddling the top edge of the keyboard
        val topHandleYPx = (keyboardTopYPx - handlePillHeightPx * 0.5f)
            .coerceIn(0f, (stageHeightPx - handlePillHeightPx).coerceAtLeast(0f))

        // 4. Live numeric readout capsule floating cleanly above the top drag handle (`8.dp` gap)
        val readoutTopYPx = (topHandleYPx - readoutGapAboveHandlePx - readoutHeightPx)
            .coerceAtLeast(with(density) { 4.dp.toPx() })
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, readoutTopYPx.roundToInt()) }
                .height(readoutHeightDp)
                .shadow(4.dp, RoundedCornerShape(999.dp))
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xEE181A1F))
                .border(0.8.dp, TypeFreeEmerald.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = InlineResizeMath.formatLiveReadout(
                    previewHeightScale,
                    previewBottomLiftDp,
                    appLang,
                    previewSideMarginDp
                ),
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }

        InlineResizeGripHandle(
            isActive = activeHandle == InlineResizeMath.ActiveDragHandle.TOP_HEIGHT,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, topHandleYPx.roundToInt()) }
        )

        // 5. Bottom center three-bar drag handle (`≡`) at the seam between bottom key row & lift cushion
        val bottomHandleYPx = (liftBoundaryYPx - handlePillHeightPx * 0.5f)
            .coerceIn(keyboardTopYPx + handlePillHeightPx, (stageHeightPx - handlePillHeightPx).coerceAtLeast(0f))
        InlineResizeGripHandle(
            isActive = activeHandle == InlineResizeMath.ActiveDragHandle.BOTTOM_LIFT,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, bottomHandleYPx.roundToInt()) }
        )

        val sideHandleYPx = (
            keyboardTopYPx + (liftBoundaryYPx - keyboardTopYPx) * 0.5f - sideHandleHeightPx * 0.5f
        ).coerceIn(keyboardTopYPx, (liftBoundaryYPx - sideHandleHeightPx).coerceAtLeast(keyboardTopYPx))
        val leftHandleXPx = (sideMarginPx - sideHandleWidthPx * 0.5f).coerceAtLeast(0f)
        val rightHandleInsetPx = (sideMarginPx - sideHandleWidthPx * 0.5f).coerceAtLeast(0f)
        InlineResizeSideGripHandle(
            isActive = activeHandle == InlineResizeMath.ActiveDragHandle.LEFT_MARGIN,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(leftHandleXPx.roundToInt(), sideHandleYPx.roundToInt()) }
        )
        InlineResizeSideGripHandle(
            isActive = activeHandle == InlineResizeMath.ActiveDragHandle.RIGHT_MARGIN,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(-rightHandleInsetPx.roundToInt(), sideHandleYPx.roundToInt()) }
        )

        // 6. Centered three action pills (`重置` / `取消` / `确定`) mounted above drag layer
        val bodyCenterYPx = keyboardTopYPx + (liftBoundaryYPx - keyboardTopYPx) * 0.5f
        val buttonRowHalfHeightPx = with(density) { 20.dp.toPx() }
        val buttonRowTopYPx = (bodyCenterYPx - buttonRowHalfHeightPx)
            .coerceIn(keyboardTopYPx + handlePillHeightPx, (liftBoundaryYPx - buttonRowHalfHeightPx * 2f).coerceAtLeast(keyboardTopYPx))

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, buttonRowTopYPx.roundToInt()) }
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InlineResizeActionPill(
                label = tr("重置", "Reset", "重設"),
                enabled = !isDefaultPreview,
                isPrimary = false,
                onClick = {
                    hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onResetPreview()
                }
            )
            InlineResizeActionPill(
                label = tr("取消", "Cancel", "取消"),
                enabled = true,
                isPrimary = false,
                onClick = onCancel
            )
            InlineResizeActionPill(
                label = tr("确定", "Done", "確定"),
                enabled = true,
                isPrimary = true,
                onClick = onConfirm
            )
        }
    }
}

@Composable
private fun InlineResizeGripHandle(
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = if (isActive) TypeFreeEmerald else Color(0xF21F242B)
    val border = if (isActive) Color.White.copy(alpha = 0.85f) else TypeFreeEmerald
    val barColor = Color.White

    Box(
        modifier = modifier
            .size(width = 58.dp, height = 22.dp)
            .shadow(if (isActive) 6.dp else 3.dp, RoundedCornerShape(999.dp))
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.2.dp, border, RoundedCornerShape(999.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(2.5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .width(20.dp)
                        .height(1.8.dp)
                        .clip(CircleShape)
                        .background(barColor)
                )
            }
        }
    }
}

@Composable
private fun InlineResizeSideGripHandle(
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = if (isActive) TypeFreeEmerald else Color(0xF21F242B)
    val border = if (isActive) Color.White.copy(alpha = 0.85f) else TypeFreeEmerald
    val barColor = Color.White

    Box(
        modifier = modifier
            .size(width = 22.dp, height = 58.dp)
            .shadow(if (isActive) 6.dp else 3.dp, RoundedCornerShape(999.dp))
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.2.dp, border, RoundedCornerShape(999.dp)),
        contentAlignment = Alignment.Center
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .width(1.8.dp)
                        .height(20.dp)
                        .clip(CircleShape)
                        .background(barColor)
                )
            }
        }
    }
}

@Composable
private fun InlineResizeActionPill(
    label: String,
    enabled: Boolean,
    isPrimary: Boolean,
    onClick: () -> Unit
) {
    val bg = when {
        isPrimary -> TypeFreeEmerald
        enabled -> Color(0xEC1E232A)
        else -> Color(0xA61E232A)
    }
    val fg = when {
        isPrimary -> Color.White
        enabled -> Color.White
        else -> Color.White.copy(alpha = 0.45f)
    }
    val borderColor = if (isPrimary) Color.White.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.24f)

    Box(
        modifier = Modifier
            .height(38.dp)
            .shadow(4.dp, RoundedCornerShape(999.dp))
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(0.9.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.5.sp,
            fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/**
 * Wraps the root [KeyboardScreen] content in either the normal dynamic container or the
 * stationary fixed-height inline-resize stage (`inlineResizeStageHeightDp` + bottom nav inset).
 * Keeps [KeyboardScreen.kt] compact within the 650-line architecture contract.
 */
@Composable
internal fun KeyboardInlineResizeStageHost(
    uiState: ImeUiState,
    settings: AppSettings,
    metrics: KeyboardMetrics,
    systemBottomInsetDp: Dp,
    onAction: (ImeUiAction) -> Unit,
    content: @Composable (inlineResizeActive: Boolean) -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val inlineResizeStageActive = uiState.isInlineResizeActive && uiState.inlineResizeStageHeightDp > 0
    val configuration = LocalConfiguration.current
    val effectiveBaseKeyAreaDp = remember(
        settings.qwertyShowNumberRow,
        configuration.screenWidthDp,
        configuration.screenHeightDp,
        configuration.orientation
    ) {
        KeyboardMetrics.effectiveBaseKeyAreaDp(
            showNumberRow = settings.qwertyShowNumberRow,
            screenWidthDp = configuration.screenWidthDp,
            isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
            screenHeightDp = configuration.screenHeightDp
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (inlineResizeStageActive) Modifier.height(uiState.inlineResizeStageHeightDp.dp) else Modifier),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content(inlineResizeStageActive)
            }
            if (inlineResizeStageActive) {
                KeyboardInlineResizeOverlay(
                    stageHeightDp = uiState.inlineResizeStageHeightDp,
                    keyboardFrameHeight = metrics.frameHeight,
                    liftHeight = metrics.liftHeight,
                    fixedChromeDp = metrics.fixedChromeDp,
                    effectiveBaseKeyAreaDp = effectiveBaseKeyAreaDp,
                    previewHeightScale = uiState.inlineResizePreviewHeightScale,
                    previewBottomLiftDp = uiState.inlineResizePreviewBottomLiftDp,
                    previewSideMarginDp = uiState.inlineResizePreviewSideMarginDp,
                    sideMargin = metrics.sideMargin,
                    onUpdatePreview = { nextScale, nextLiftDp, nextMarginDp ->
                        onAction(
                            ImeUiAction.UpdateInlineResizePreview(nextScale, nextLiftDp, nextMarginDp)
                        )
                    },
                    onResetPreview = { onAction(ImeUiAction.ResetInlineKeyboardResizePreview) },
                    onCancel = { onAction(ImeUiAction.CancelInlineKeyboardResize) },
                    onConfirm = { onAction(ImeUiAction.ConfirmInlineKeyboardResize) },
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(20f)
                )
            }
        }
        if (inlineResizeStageActive && systemBottomInsetDp > 0.dp) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(systemBottomInsetDp)
                    .background(palette.keyboardCanvas)
            )
        }
    }
}
