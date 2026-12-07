package com.typefree.ime.ime

import android.text.InputType
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typefree.ime.i18n.tr
import com.typefree.ime.ui.components.TypeFreeIcons
import com.typefree.ime.ui.theme.LocalTypeFreeKeyboardPalette
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Alignment preference keeping the `[中/英]` language toggle key at the exact same bottom-row
 * physical slot across both 9-key (T9 Chinese) and 26-key (QWERTY Chinese/English) keyboards.
 */
enum class LanguageKeyAlignment {
    LEFT_ALIGNED,  // 默认：9键与26键的中/英键统一固定在底栏左二格（紧邻左一 123 右侧）
    RIGHT_ALIGNED  // 可选：9键与26键的中/英键统一固定在底栏右侧（紧邻发送键左侧）
}

/**
 * Three-state layer model for 26-key QWERTY (`MAIN` letters, `SYMBOL_HORIZONTAL` classic 10-col
 * numbers/symbols with `#+=` paging, and `NUMBER_NINE_GRID` large 3×4 telephone-style number pad).
 */
enum class QwertyKeyboardLayer {
    MAIN,
    SYMBOL_HORIZONTAL,
    NUMBER_NINE_GRID
}

/**
 * Pure decision function determining whether an input box should automatically open into
 * [SharedNineGridNumberPad] when a session starts:
 * - Enabled only when [autoPopEnabled] is `true` and [inputType] is not [InputType.TYPE_NULL].
 * - Password / PIN editors (including [InputType.TYPE_NUMBER_VARIATION_PASSWORD] and misconfigured
 *   number+text-password bitmasks) unconditionally return `false`.
 * - Returns `true` for [InputType.TYPE_CLASS_NUMBER] (integer, signed, decimal),
 *   [InputType.TYPE_CLASS_PHONE], and [InputType.TYPE_CLASS_DATETIME].
 */
fun shouldAutoPopNineGridNumberPad(
    inputType: Int,
    autoPopEnabled: Boolean = true
): Boolean {
    if (!autoPopEnabled || inputType == InputType.TYPE_NULL) return false
    if (ImeLogic.isPasswordEditorInputType(inputType)) return false
    val inputClass = inputType and InputType.TYPE_MASK_CLASS
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    if (inputClass == InputType.TYPE_CLASS_NUMBER && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )
    ) {
        return false
    }
    return inputClass == InputType.TYPE_CLASS_NUMBER ||
        inputClass == InputType.TYPE_CLASS_PHONE ||
        inputClass == InputType.TYPE_CLASS_DATETIME
}

/**
 * Pure ergonomics policy helpers for Scheme A (`左一恒定进退 + 左二旁键切九宫并记忆偏好`).
 */
object NineGridErgonomicsPolicy {
    val NINE_GRID_SIDE_SYMBOLS: List<String> = listOf(
        "+", "-", "×", "÷", ":", "¥", "@", "%", "#", "=", "(", ")", "/", "~"
    )

    val NINE_GRID_DIGIT_ROWS: List<List<String>> = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9")
    )

    fun resolveInitialQwertyLayer(autoPopNineGridNumberPad: Boolean): QwertyKeyboardLayer {
        return if (autoPopNineGridNumberPad) {
            QwertyKeyboardLayer.NUMBER_NINE_GRID
        } else {
            QwertyKeyboardLayer.MAIN
        }
    }

    fun resolveLayerOnTapBottomLeft123(
        currentLayer: QwertyKeyboardLayer,
        preferredNineGridNumberPad: Boolean
    ): QwertyKeyboardLayer {
        return when (currentLayer) {
            QwertyKeyboardLayer.MAIN -> {
                if (preferredNineGridNumberPad) {
                    QwertyKeyboardLayer.NUMBER_NINE_GRID
                } else {
                    QwertyKeyboardLayer.SYMBOL_HORIZONTAL
                }
            }
            QwertyKeyboardLayer.SYMBOL_HORIZONTAL,
            QwertyKeyboardLayer.NUMBER_NINE_GRID -> QwertyKeyboardLayer.MAIN
        }
    }
}

private val NINE_GRID_CELL_PAD = 1.8.dp
private val NINE_GRID_KEY_CORNER = 7.5.dp
private val NINE_GRID_KEY_RIM = 1.25.dp

/**
 * Shared flagship 3×4 telephone-style Nine-Grid Number Pad reused across both 26-Key QWERTY
 * (`NUMBER_NINE_GRID`) and 9-Key T9 (`T9KeyboardLayer.NUMBER`).
 *
 * Layout anatomy (matches T9 column weights `0.92f : 3.15f : 0.95f` for 0px visual jump):
 * - Left column (`0.92f`): `weight(3f)` scrollable arithmetic & format symbol strip
 *   (`+ - × ÷ : ¥ @ % # = ( ) / ~`) + `weight(1f)` bottom-left `返回` (`"ABC"` in EN) key.
 * - Center column (`3.15f`): Rows 1–3 large `1..9` keys; Row 4 `[ . ]` (golden decimal under `7`)
 *   + `[ 0 ]` + `[ 空格 ]` (tap to insert space, horizontal slide to move cursor when provided).
 * - Right column (`0.95f`): Row 1 repeating Backspace (with swipe-up undo/clear), Row 2 `横排`
 *   (`"123#"` in EN) when [onSwitchToHorizontalSymbols] is provided (else `@`), Rows 3–4
 *   double-height primary Enter / Action key.
 */
@Composable
fun SharedNineGridNumberPad(
    enterActionInfo: EnterActionInfo,
    onCommitDigitOrSymbol: (String) -> Unit,
    onInsertSpace: () -> Unit,
    onBackspace: () -> Unit,
    onSwipeUpBackspaceUndo: () -> Unit,
    onEnterOrNewline: () -> Unit,
    onReturnToMain: () -> Unit,
    onMoveCursorByStep: ((Int) -> Unit)? = null,
    onSwitchToHorizontalSymbols: (() -> Unit)? = null,
    onSwipeDownBackspaceUndo: () -> Unit = onSwipeUpBackspaceUndo,
    swipeUpBackspaceBadge: String? = null,
    swipeDownBackspaceBadge: String? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val metrics = LocalKeyboardMetrics.current
    val railFontSize = (15.5f * metrics.keyFontScale).sp

    Row(modifier = modifier.fillMaxSize()) {
        // Left Column (0.92f): Scrollable 3D math/format symbol keycaps (3f) + Slot-1 Return/ABC (1f)
        Column(
            modifier = Modifier
                .weight(0.92f)
                .fillMaxHeight()
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(3f)
                    .fillMaxWidth()
            ) {
                val itemCellHeight = maxHeight / 4f
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    itemsIndexed(
                        items = NineGridErgonomicsPolicy.NINE_GRID_SIDE_SYMBOLS,
                        key = { idx, sym -> "ng_sym_${idx}_$sym" }
                    ) { idx, sym ->
                        T93dRailKeycapItem(
                            label = sym,
                            keyId = "ng_rail_$idx",
                            fontSize = railFontSize,
                            isHighlighted = false,
                            applyOpticalSymbolCenter = true,
                            onClick = { onCommitDigitOrSymbol(sym) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(itemCellHeight)
                        )
                    }
                }
            }

            NineGridTactileKey(
                label = tr("返回", "ABC", "返回"),
                containerColor = palette.keyCapSecondaryBg,
                pressedColor = palette.capsuleSelectedBg,
                contentColor = palette.keyTextPrimary,
                fontSizeSp = 14.2f,
                fontWeight = FontWeight.SemiBold,
                hapticTier = HapticTier.FUNCTION_KEY,
                soundType = KeySoundType.STANDARD,
                consumeUpAck = false,
                onClick = onReturnToMain,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }

        // Center Column (3.15f): 1..9 digits + [. | 0 | 空格]
        Column(
            modifier = Modifier
                .weight(3.15f)
                .fillMaxHeight()
        ) {
            NineGridErgonomicsPolicy.NINE_GRID_DIGIT_ROWS.forEach { digits ->
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    digits.forEach { digit ->
                        NineGridTactileKey(
                            label = digit,
                            containerColor = palette.keyCapBg,
                            pressedColor = palette.capsuleSelectedBg,
                            contentColor = palette.keyTextPrimary,
                            fontSizeSp = 21f,
                            fontWeight = FontWeight.Medium,
                            hapticTier = HapticTier.ALPHA_KEY,
                            soundType = KeySoundType.STANDARD,
                            consumeUpAck = true,
                            onClick = { onCommitDigitOrSymbol(digit) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                NineGridTactileKey(
                    label = ".",
                    containerColor = palette.keyCapBg,
                    pressedColor = palette.capsuleSelectedBg,
                    contentColor = palette.keyTextPrimary,
                    fontSizeSp = 21f,
                    fontWeight = FontWeight.SemiBold,
                    hapticTier = HapticTier.ALPHA_KEY,
                    soundType = KeySoundType.STANDARD,
                    consumeUpAck = true,
                    onClick = { onCommitDigitOrSymbol(".") },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                NineGridTactileKey(
                    label = "0",
                    containerColor = palette.keyCapBg,
                    pressedColor = palette.capsuleSelectedBg,
                    contentColor = palette.keyTextPrimary,
                    fontSizeSp = 21f,
                    fontWeight = FontWeight.Medium,
                    hapticTier = HapticTier.ALPHA_KEY,
                    soundType = KeySoundType.STANDARD,
                    consumeUpAck = true,
                    onClick = { onCommitDigitOrSymbol("0") },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                NineGridSpaceKey(
                    onInsertSpace = onInsertSpace,
                    onMoveCursorByStep = onMoveCursorByStep,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }

        // Right Column (0.95f): Backspace + 横排/123# (or @) + Double-height Enter/Action
        Column(
            modifier = Modifier
                .weight(0.95f)
                .fillMaxHeight()
        ) {
            NineGridBackspaceKey(
                onBackspace = onBackspace,
                onSwipeUpUndo = onSwipeUpBackspaceUndo,
                onSwipeDownUndo = onSwipeDownBackspaceUndo,
                swipeUpBadge = swipeUpBackspaceBadge,
                swipeDownBadge = swipeDownBackspaceBadge,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            if (onSwitchToHorizontalSymbols != null) {
                NineGridTactileKey(
                    label = tr("横排", "123#", "橫排"),
                    containerColor = palette.keyCapSecondaryBg,
                    pressedColor = palette.capsuleSelectedBg,
                    contentColor = palette.keyTextPrimary,
                    fontSizeSp = 13.8f,
                    fontWeight = FontWeight.SemiBold,
                    hapticTier = HapticTier.FUNCTION_KEY,
                    soundType = KeySoundType.STANDARD,
                    consumeUpAck = false,
                    onClick = onSwitchToHorizontalSymbols,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                NineGridTactileKey(
                    label = "@",
                    containerColor = palette.keyCapSecondaryBg,
                    pressedColor = palette.capsuleSelectedBg,
                    contentColor = palette.keyTextPrimary,
                    fontSizeSp = 16f,
                    fontWeight = FontWeight.Medium,
                    hapticTier = HapticTier.ALPHA_KEY,
                    soundType = KeySoundType.STANDARD,
                    consumeUpAck = true,
                    onClick = { onCommitDigitOrSymbol("@") },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }

            val enterFontSize = if (enterActionInfo.label.length >= 4) 12.5f else 14.2f
            NineGridTactileKey(
                label = enterActionInfo.label,
                containerColor = palette.primaryMicSolid,
                pressedColor = palette.primaryMicSolid.copy(alpha = 0.86f),
                contentColor = palette.onPrimaryMic,
                borderColor = Color.Transparent,
                fontSizeSp = enterFontSize,
                fontWeight = FontWeight.Bold,
                hapticTier = HapticTier.FUNCTION_KEY,
                soundType = KeySoundType.RETURN,
                consumeUpAck = true,
                onClick = onEnterOrNewline,
                modifier = Modifier
                    .weight(2f)
                    .fillMaxWidth()
            )
        }
    }
}

@Composable
private fun NineGridTactileKey(
    label: String,
    containerColor: Color,
    pressedColor: Color,
    contentColor: Color,
    fontSizeSp: Float,
    fontWeight: FontWeight = FontWeight.Medium,
    borderColor: Color? = null,
    hapticTier: HapticTier = HapticTier.FUNCTION_KEY,
    soundType: KeySoundType = KeySoundType.STANDARD,
    consumeUpAck: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val metrics = LocalKeyboardMetrics.current
    val density = LocalDensity.current
    val keyFeedback = LocalKeyFeedbackTrigger.current
    val hostView = LocalView.current
    val latestConsumeAck by rememberUpdatedState(consumeUpAck)
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val pressTranslatePx = with(density) { 1.dp.toPx() }
    val resolvedBorder = borderColor ?: palette.keyBorder.copy(alpha = 0.7f)

    LaunchedEffect(interaction) {
        interaction.interactions.collect { ev ->
            if (ev is PressInteraction.Press) {
                keyFeedback.onTouchFeedback(hapticTier, hostView, soundType, latestConsumeAck)
            }
        }
    }

    Box(
        modifier = modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(NINE_GRID_CELL_PAD)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = if (isPressed) pressTranslatePx else 0f
                }
                .clip(RoundedCornerShape(NINE_GRID_KEY_CORNER))
                .background(if (isPressed) Color.Transparent else palette.keyShadow)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = if (isPressed) 0.dp else NINE_GRID_KEY_RIM)
                    .clip(RoundedCornerShape(NINE_GRID_KEY_CORNER))
                    .background(if (isPressed) pressedColor else containerColor)
                    .then(
                        if (resolvedBorder != Color.Transparent) {
                            Modifier.border(0.6.dp, resolvedBorder, RoundedCornerShape(NINE_GRID_KEY_CORNER))
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = (fontSizeSp * metrics.keyFontScale).sp,
                    fontWeight = fontWeight,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun NineGridSpaceKey(
    onInsertSpace: () -> Unit,
    onMoveCursorByStep: ((Int) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val metrics = LocalKeyboardMetrics.current
    val density = LocalDensity.current
    val keyFeedback = LocalKeyFeedbackTrigger.current
    val hostView = LocalView.current
    val slideActivatePx = with(density) { ImeLogic.SPACE_CURSOR_SLIDE_ACTIVATE_DP.dp.toPx() }
    val stepPx = with(density) { ImeLogic.SPACE_CURSOR_SLIDE_STEP_DP.dp.toPx() }
    val touchSlopPx = with(density) { 28.dp.toPx() }
    val pressTranslatePx = with(density) { 1.dp.toPx() }

    val latestTap by rememberUpdatedState(onInsertSpace)
    val latestMove by rememberUpdatedState(onMoveCursorByStep)
    var pressed by remember { mutableStateOf(false) }
    var isSliding by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        pressed = true
                        isSliding = false
                        keyFeedback.onTouchFeedback(HapticTier.FUNCTION_KEY, hostView, KeySoundType.SPACEBAR, true)
                        val startPos = down.position
                        var lastX = startPos.x
                        var accumDx = 0f
                        var didSlide = false
                        var cancelled = false

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                val pos = change.position
                                val moveHandler = latestMove
                                if (moveHandler != null) {
                                    val totalDx = pos.x - startPos.x
                                    val deltaX = pos.x - lastX
                                    lastX = pos.x
                                    if (!didSlide && abs(totalDx) >= slideActivatePx) {
                                        didSlide = true
                                        isSliding = true
                                        accumDx = totalDx
                                    } else if (didSlide) {
                                        accumDx += deltaX
                                    }
                                    if (didSlide) {
                                        val (steps, rem) = ImeLogic.computeSpaceCursorSlideSteps(accumDx, stepPx)
                                        if (steps != 0) {
                                            accumDx = rem
                                            keyFeedback.onTouchFeedback(
                                                HapticTier.CURSOR_TICK,
                                                hostView,
                                                KeySoundType.NONE,
                                                false
                                            )
                                            moveHandler(steps)
                                        }
                                    }
                                }
                                if (
                                    !didSlide &&
                                    (pos.x < -touchSlopPx ||
                                        pos.x > size.width + touchSlopPx ||
                                        pos.y < -touchSlopPx ||
                                        pos.y > size.height + touchSlopPx)
                                ) {
                                    cancelled = true
                                    pressed = false
                                }
                                change.consume()
                            }
                        } finally {
                            pressed = false
                            isSliding = false
                        }

                        if (!didSlide && !cancelled) {
                            latestTap()
                        }
                    }
                }
            }
            .padding(NINE_GRID_CELL_PAD)
    ) {
        val displayLabel = if (isSliding) {
            tr("‹ 滑动 ›", "‹ Slide ›", "‹ 滑動 ›")
        } else {
            tr("空格", "Space", "空白")
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = if (pressed) pressTranslatePx else 0f
                }
                .clip(RoundedCornerShape(NINE_GRID_KEY_CORNER))
                .background(if (pressed) Color.Transparent else palette.keyShadow)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = if (pressed) 0.dp else NINE_GRID_KEY_RIM)
                    .clip(RoundedCornerShape(NINE_GRID_KEY_CORNER))
                    .background(if (pressed) palette.capsuleSelectedBg else palette.keyCapSecondaryBg)
                    .border(0.6.dp, palette.keyBorder.copy(alpha = 0.7f), RoundedCornerShape(NINE_GRID_KEY_CORNER)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = displayLabel,
                    fontSize = ((if (isSliding) 12.2f else 14.2f) * metrics.keyFontScale).sp,
                    fontWeight = if (isSliding) FontWeight.SemiBold else FontWeight.Medium,
                    color = palette.keyTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

@Composable
private fun NineGridBackspaceKey(
    onBackspace: () -> Unit,
    onSwipeUpUndo: () -> Unit,
    onSwipeDownUndo: () -> Unit = onSwipeUpUndo,
    swipeUpBadge: String? = null,
    swipeDownBadge: String? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val density = LocalDensity.current
    val keyFeedback = LocalKeyFeedbackTrigger.current
    val hostView = LocalView.current
    val swipeThresholdPx = with(density) { 18.dp.toPx() }
    val pressTranslatePx = with(density) { 1.dp.toPx() }
    val latestBackspace by rememberUpdatedState(onBackspace)
    val latestSwipeUp by rememberUpdatedState(onSwipeUpUndo)
    val latestSwipeDown by rememberUpdatedState(onSwipeDownUndo)
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        pressed = true
                        keyFeedback.onTouchFeedback(HapticTier.FUNCTION_KEY, hostView, KeySoundType.DELETE, true)
                        var swipedVertical = BackspaceVerticalSwipe.NONE
                        var didRepeat = false
                        val repeatJob = launch {
                            delay(350L)
                            while (isActive && swipedVertical == BackspaceVerticalSwipe.NONE) {
                                didRepeat = true
                                keyFeedback.onTouchFeedback(HapticTier.CURSOR_TICK, hostView, KeySoundType.DELETE, true)
                                latestBackspace()
                                delay(50L)
                            }
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (!didRepeat && swipedVertical == BackspaceVerticalSwipe.NONE) {
                                    val classified = ImeLogic.classifyBackspaceVerticalSwipe(
                                        dxPx = dx,
                                        dyPx = dy,
                                        thresholdPx = swipeThresholdPx
                                    )
                                    if (classified != BackspaceVerticalSwipe.NONE) {
                                        swipedVertical = classified
                                        repeatJob.cancel()
                                        keyFeedback.onTouchFeedback(
                                            HapticTier.GESTURE_CONFIRM,
                                            hostView,
                                            KeySoundType.NONE,
                                            false
                                        )
                                    }
                                }
                                change.consume()
                            }
                        } finally {
                            repeatJob.cancel()
                            pressed = false
                        }
                        when (swipedVertical) {
                            BackspaceVerticalSwipe.SWIPE_UP -> latestSwipeUp()
                            BackspaceVerticalSwipe.SWIPE_DOWN -> latestSwipeDown()
                            BackspaceVerticalSwipe.NONE -> if (!didRepeat) latestBackspace()
                        }
                    }
                }
            }
            .padding(NINE_GRID_CELL_PAD)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = if (pressed) pressTranslatePx else 0f
                }
                .clip(RoundedCornerShape(NINE_GRID_KEY_CORNER))
                .background(if (pressed) Color.Transparent else palette.keyShadow)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = if (pressed) 0.dp else NINE_GRID_KEY_RIM)
                    .clip(RoundedCornerShape(NINE_GRID_KEY_CORNER))
                    .background(if (pressed) palette.capsuleSelectedBg else palette.keyCapSecondaryBg)
                    .border(0.6.dp, palette.keyBorder.copy(alpha = 0.7f), RoundedCornerShape(NINE_GRID_KEY_CORNER))
            ) {
                if (!swipeUpBadge.isNullOrEmpty()) {
                    Text(
                        text = swipeUpBadge,
                        color = palette.keyTextMuted.copy(alpha = 0.58f),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 2.dp, end = 3.5.dp)
                    )
                }
                if (!swipeDownBadge.isNullOrEmpty()) {
                    Text(
                        text = swipeDownBadge,
                        color = palette.keyTextMuted.copy(alpha = 0.58f),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = 2.dp, end = 3.5.dp)
                    )
                }
                Icon(
                    imageVector = TypeFreeIcons.Backspace,
                    contentDescription = "删除",
                    tint = palette.keyTextPrimary,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(19.dp)
                )
            }
        }
    }
}
