package com.typefree.ime.ime

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.typefree.ime.data.AppSettings
import com.typefree.ime.data.CandidateFontScale
import com.typefree.ime.data.ExpressionTab
import com.typefree.ime.data.InputScheme
import com.typefree.ime.data.KeyboardHeightMode
import com.typefree.ime.data.ToneStyle
import com.typefree.ime.i18n.AppLang
import com.typefree.ime.i18n.AppStrings
import com.typefree.ime.i18n.LocalAppLanguage
import com.typefree.ime.i18n.tr
import com.typefree.ime.ui.components.TypeFreeIcons
import com.typefree.ime.ui.components.rememberLocalModelRegistrySnapshot
import com.typefree.ime.ui.components.resolveCompletionBackendCompactLabel
import com.typefree.ime.ui.theme.LocalTypeFreeKeyboardPalette
import kotlin.math.abs

/**
 * 4x2 Quick Tool Panel rendered inside the key area while keeping the 34.dp Top Bar stationary.
 *
 * Top Strip: 无痕模式 · 轻声耳语模式 · AI 帮写直达 (or Inline Height Adjust Strip when expanded)
 * Row 1: 剪贴板 · 键盘高度 · 输入方案 · 文风
 * Row 2: AI 补全 · 实时写入 · 词库 · 设置
 */
@Composable
fun KeyboardToolPanel(
    uiState: ImeUiState,
    settings: AppSettings,
    activeStyle: ToneStyle,
    clipboardCount: Int,
    onOpenClipboard: () -> Unit,
    onToggleHeightExpanded: () -> Unit,
    onSelectHeightLevel: (Int) -> Unit,
    onSelectHeightMode: (KeyboardHeightMode) -> Unit = {},
    onSelectLiftLevel: (Int) -> Unit = {},
    onCycleInputScheme: () -> Unit,
    onOpenStylePicker: () -> Unit,
    onToggleAiCompletion: () -> Unit,
    onToggleLiveWrite: () -> Unit,
    onToggleWhisperMode: () -> Unit = {},
    onOpenHelpMeWrite: () -> Unit = {},
    onToggleManualIncognito: () -> Unit = {},
    onToggleSingleCharMode: () -> Unit = {},
    onOpenExpressionPanel: () -> Unit = {},
    onOpenSymbolPanel: (() -> Unit)? = null,
    onOpenDictionary: () -> Unit,
    onOpenSettings: () -> Unit,
    showLanguageTogglePill: Boolean = false,
    onToggleLanguageMode: () -> Unit = {},
    isPhraseRecording: Boolean = false,
    onTogglePhraseRecording: () -> Unit = {},
    onAction: (ImeUiAction) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val metrics = LocalKeyboardMetrics.current
    val palette = LocalTypeFreeKeyboardPalette.current
    val appLang = LocalAppLanguage.current
    val s = metrics.elementScale

    if (uiState.isToolPanelTextEditExpanded) {
        ToolPanelFullTextEditSubView(
            uiState = uiState,
            onAction = onAction,
            modifier = modifier
        )
        return
    }

    if (uiState.isToolPanelHeightExpanded) {
        ToolPanelFullAdjustSubView(
            activeHeightLevel = settings.keyboardHeightLevel,
            activeHeightScale = settings.resolvedHeightScale(),
            activeBottomLiftDp = settings.resolvedBottomLiftDp(),
            activeSideMarginDp = settings.resolvedSideMarginDp(),
            activeFontScale = settings.candidateFontScale,
            onSelectHeightLevel = onSelectHeightLevel,
            onSelectBottomLiftDp = { dp -> onAction(ImeUiAction.SelectKeyboardBottomLiftDp(dp)) },
            onSelectSideMarginDp = { dp -> onAction(ImeUiAction.SelectKeyboardSideMarginDp(dp)) },
            onSelectFontScale = { scale -> onAction(ImeUiAction.SelectCandidateFontScale(scale)) },
            onEnterInlineResize = { onAction(ImeUiAction.EnterInlineKeyboardResize) },
            onResetAll = { onAction(ImeUiAction.ResetKeyboardAdjustments) },
            modifier = modifier
        )
        return
    }

    val dm = remember { runCatching { com.typefree.ime.TypeFreeApp.instance.rimeDataManager }.getOrNull() }
    val hasCustomSchema = remember(uiState.activeInputScheme, uiState.isToolPanelOpen) {
        dm?.hasCustomSchemaImported() == true
    }
    val customSchemaName = remember(uiState.activeInputScheme, uiState.isToolPanelOpen) {
        dm?.readCustomSchemaName()
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy((5f * s).dp)
    ) {
        AnimatedVisibility(
            visible = uiState.isToolPanelSchemeExpanded,
            enter = fadeIn(tween(120)) + expandVertically(tween(140)),
            exit = fadeOut(tween(100)) + shrinkVertically(tween(120))
        ) {
            ToolPanelSchemeQuickStrip(
                activeScheme = uiState.activeInputScheme,
                activeDoublePinyinLayout = settings.doublePinyinLayout,
                isDoublePinyinSubOpen = uiState.isToolPanelDoublePinyinSubOpen,
                hasCustomSchema = hasCustomSchema,
                customSchemaName = customSchemaName,
                onSelectScheme = { scheme -> onAction(ImeUiAction.SelectInputScheme(scheme)) },
                onSelectDoublePinyinLayout = { layout -> onAction(ImeUiAction.SelectDoublePinyinLayout(layout)) },
                onToggleDoublePinyinSub = { onAction(ImeUiAction.ToggleToolPanelDoublePinyinSub) }
            )
        }

        if (!uiState.isToolPanelSchemeExpanded) {
            val isManualIncognito = settings.manualIncognitoMode
            val isEffectiveIncognito = uiState.isIncognitoMode || isManualIncognito
            val whisperEnabled = settings.whisperModeEnabled
            val activeAccent = palette.panelAccent

            val topStripScroll = rememberScrollState()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .horizontalScroll(topStripScroll),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // 0. Full-Panel Text Editor Pill (`TypeFreeIcons.TextCursorEdit`)
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.capsuleTrackBg)
                        .border(1.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                        .clickable { onAction(ImeUiAction.ToggleToolPanelTextEdit) }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.TextCursorEdit,
                        contentDescription = null,
                        tint = palette.keyTextPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = tr("文本编辑", "Text Edit", "文字編輯"),
                        color = palette.keyTextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                // 1. Incognito Mode Pill (`TypeFreeIcons.IncognitoMask`)
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (isEffectiveIncognito) {
                                palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.16f else 0.12f)
                            } else {
                                palette.capsuleTrackBg
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = if (isEffectiveIncognito) {
                                palette.panelAccentSolid.copy(alpha = 0.65f)
                            } else {
                                palette.keyBorder
                            },
                            shape = RoundedCornerShape(9.dp)
                        )
                        .clickable(onClick = onToggleManualIncognito)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.IncognitoMask,
                        contentDescription = null,
                        tint = if (isEffectiveIncognito) activeAccent else palette.keyTextMuted,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = when {
                            isManualIncognito -> tr("无痕已开启", "Incognito On", "無痕已開啟")
                            uiState.isIncognitoMode -> tr("输入框自动无痕", "Auto Incognito", "輸入框自動無痕")
                            else -> tr("无痕模式", "Incognito", "無痕模式")
                        },
                        color = if (isEffectiveIncognito) activeAccent else palette.keyTextMuted,
                        fontSize = 10.5.sp,
                        fontWeight = if (isEffectiveIncognito) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // 1b. Split Emoji & Symbol Panel Discovery Pills
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.capsuleTrackBg)
                        .border(1.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                        .clickable(onClick = onOpenExpressionPanel)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.5.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.EmojiSmile,
                        contentDescription = null,
                        tint = palette.keyTextPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = tr("表情", "Emoji", "表情"),
                        color = palette.keyTextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.capsuleTrackBg)
                        .border(1.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                        .clickable {
                            if (onOpenSymbolPanel != null) {
                                onOpenSymbolPanel()
                            } else {
                                onAction(ImeUiAction.OpenExpressionPanel(ExpressionTab.SYMBOL))
                            }
                        }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.5.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.SymbolsMark,
                        contentDescription = null,
                        tint = palette.keyTextPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = tr("符号", "Symbols", "符號"),
                        color = palette.keyTextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                // 2. Whisper Mode Toggle Pill (`TypeFreeIcons.WhisperWave`)
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (whisperEnabled) {
                                palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.16f else 0.12f)
                            } else {
                                palette.capsuleTrackBg
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = if (whisperEnabled) {
                                palette.panelAccentSolid.copy(alpha = 0.65f)
                            } else {
                                palette.keyBorder
                            },
                            shape = RoundedCornerShape(9.dp)
                        )
                        .clickable(onClick = onToggleWhisperMode)
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.WhisperWave,
                        contentDescription = null,
                        tint = if (whisperEnabled) activeAccent else palette.keyTextMuted,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (whisperEnabled) tr("轻声开", "Whisper On", "輕聲開") else tr("轻声模式", "Whisper", "輕聲模式"),
                        color = if (whisperEnabled) activeAccent else palette.keyTextMuted,
                        fontSize = 10.5.sp,
                        fontWeight = if (whisperEnabled) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }

                // 3. Direct AI Help-Me-Write Pill (`TypeFreeIcons.EditPen`)
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.capsuleTrackBg)
                        .border(1.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                        .clickable(onClick = onOpenHelpMeWrite)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.5.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.EditPen,
                        contentDescription = null,
                        tint = palette.keyTextPrimary,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = tr("帮写", "Help Write", "幫寫"),
                        color = palette.keyTextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                // 3b. Hide Keyboard fallback pill when the top-bar hide button is disabled
                if (!settings.topBarShowHideKeyboard) {
                    Row(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.capsuleTrackBg)
                            .border(1.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                            .clickable { onAction(ImeUiAction.HideKeyboard) }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.5.dp)
                    ) {
                        Icon(
                            imageVector = TypeFreeIcons.KeyboardHide,
                            contentDescription = null,
                            tint = palette.keyTextPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = tr("收起键盘", "Hide", "收起鍵盤"),
                            color = palette.keyTextPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                // 4. Codetable Single-Char Mode Toggle Pill (`单字`)
                if (uiState.codetableEnhancerActive) {
                    val singleCharEnabled = uiState.singleCharModeEnabled
                    Row(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (singleCharEnabled) {
                                    palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.16f else 0.12f)
                                } else {
                                    palette.capsuleTrackBg
                                }
                            )
                            .border(
                                width = 1.dp,
                                color = if (singleCharEnabled) {
                                    palette.panelAccentSolid.copy(alpha = 0.65f)
                                } else {
                                    palette.keyBorder
                                },
                                shape = RoundedCornerShape(9.dp)
                            )
                            .clickable(onClick = onToggleSingleCharMode)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = tr("单字", "1-Char", "單字"),
                            color = if (singleCharEnabled) activeAccent else palette.keyTextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = if (singleCharEnabled) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }

                    // 6. Codetable Phrase Recording Toggle Pill (`造词`)
                    Row(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (isPhraseRecording) {
                                    palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.18f else 0.14f)
                                } else {
                                    palette.capsuleTrackBg
                                }
                            )
                            .border(
                                width = 1.dp,
                                color = if (isPhraseRecording) {
                                    palette.panelAccentSolid.copy(alpha = 0.72f)
                                } else {
                                    palette.keyBorder
                                },
                                shape = RoundedCornerShape(9.dp)
                            )
                            .clickable(onClick = onTogglePhraseRecording)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isPhraseRecording) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(palette.panelAccentSolid)
                            )
                        }
                        Text(
                            text = if (isPhraseRecording) tr("造词中", "Recording…", "造詞中") else tr("造词", "Add Phrase", "造詞"),
                            color = if (isPhraseRecording) activeAccent else palette.keyTextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = if (isPhraseRecording) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }

                // 7. Compact Language Toggle Pill (`中/英`), e.g. when 5-key bottom row hides 🌐
                if (showLanguageTogglePill) {
                    Row(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.capsuleTrackBg)
                            .border(1.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                            .clickable(onClick = onToggleLanguageMode)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = tr("中/英", "CN/EN", "中/英"),
                            color = palette.keyTextPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Row 1: 剪贴板 · 键盘高度 · 输入方案 · 文风
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            ToolPanelTile(
                icon = TypeFreeIcons.Clipboard,
                title = tr("剪贴板", "Clipboard", "剪貼簿"),
                subtitle = if (clipboardCount > 0) {
                    tr("$clipboardCount 条记录", "$clipboardCount items", "$clipboardCount 筆紀錄")
                } else {
                    tr("常用语", "Snippets", "常用語")
                },
                badgeDot = uiState.freshClipboardBannerItem != null,
                onClick = onOpenClipboard,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )

            val resolvedLiftDp = settings.resolvedBottomLiftDp()
            val resolvedSideMarginDp = settings.resolvedSideMarginDp()
            val continuousHeightScale = settings.keyboardHeightScale.takeIf { it.isFinite() && it > 0f }
            val isAdjustCustomized = !ToolPanelAdjustHelper.isAllDefault(
                heightLevel = settings.keyboardHeightLevel,
                bottomLiftDp = resolvedLiftDp,
                fontScale = settings.candidateFontScale,
                heightScale = continuousHeightScale,
                sideMarginDp = resolvedSideMarginDp
            )
            ToolPanelTile(
                icon = TypeFreeIcons.Tune,
                title = tr("键盘调节", "Adjust", "鍵盤調節"),
                subtitle = ToolPanelAdjustHelper.formatCompactSubtitle(
                    heightLevel = settings.keyboardHeightLevel,
                    bottomLiftDp = resolvedLiftDp,
                    fontScale = settings.candidateFontScale,
                    lang = appLang,
                    heightScale = continuousHeightScale,
                    sideMarginDp = resolvedSideMarginDp
                ),
                isToggleEnabled = !uiState.isToolPanelHeightExpanded && isAdjustCustomized,
                isExpandedActive = uiState.isToolPanelHeightExpanded,
                onClick = onToggleHeightExpanded,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )

            ToolPanelTile(
                icon = TypeFreeIcons.KeyboardGrid,
                title = tr("输入方案", "Scheme", "輸入方案"),
                subtitle = if (!uiState.isFlypyChineseMode) {
                    tr("英文键盘", "English", "英文鍵盤")
                } else if (appLang == AppLang.EN) {
                    if (uiState.activeInputScheme == InputScheme.RIME_CUSTOM && !customSchemaName.isNullOrBlank()) {
                        customSchemaName
                    } else {
                        AppStrings.inputSchemeLabel(uiState.activeInputScheme, appLang, settings.doublePinyinLayout)
                    }
                } else {
                    shortInputSchemeLabel(uiState.activeInputScheme, settings.doublePinyinLayout, customSchemaName)
                },
                isExpandedActive = uiState.isToolPanelSchemeExpanded,
                onClick = { onAction(ImeUiAction.ToggleToolPanelScheme) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )

            ToolPanelTile(
                icon = TypeFreeIcons.Sparkles,
                title = tr("文风", "Tone", "文風"),
                subtitle = AppStrings.toneStyleName(activeStyle, appLang),
                onClick = onOpenStylePicker,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }

        // Row 2: AI 补全 · 实时写入 · 词库 · 设置
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            val localRegistrySnapshot = rememberLocalModelRegistrySnapshot()
            ToolPanelTile(
                icon = TypeFreeIcons.VoicePen,
                title = tr("AI 补全", "AI Complete", "AI 補全"),
                subtitle = resolveCompletionBackendCompactLabel(settings, localRegistrySnapshot),
                isToggleEnabled = settings.aiCompletionEnabled,
                onClick = onToggleAiCompletion,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )

            ToolPanelTile(
                icon = TypeFreeIcons.VoiceWaveform,
                title = tr("实时写入", "Live Write", "即時寫入"),
                subtitle = if (settings.liveWriteToEditor) tr("已开启", "On", "已開啟") else tr("已关闭", "Off", "已關閉"),
                isToggleEnabled = settings.liveWriteToEditor,
                onClick = onToggleLiveWrite,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )

            ToolPanelTile(
                icon = TypeFreeIcons.Book,
                title = tr("词库", "Dictionary", "詞庫"),
                subtitle = tr("词典与方案", "Words & Rime", "詞典與方案"),
                onClick = onOpenDictionary,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )

            ToolPanelTile(
                icon = TypeFreeIcons.Tune,
                title = tr("设置", "Settings", "設定"),
                subtitle = tr("偏好与模型", "AI & Prefs", "偏好與模型"),
                onClick = onOpenSettings,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
    }
}

internal object ToolPanelAdjustHelper {
    val LIFT_PRESET_DPS: List<Int> = listOf(0, 12, 24, 36, 48, 56)
    val SIDE_MARGIN_PRESET_DPS: List<Int> = listOf(0, 4, 8, 12, 16, 24, 36)

    fun isAllDefault(
        heightLevel: Int,
        bottomLiftDp: Int,
        fontScale: CandidateFontScale,
        heightScale: Float? = null,
        sideMarginDp: Int = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
    ): Boolean {
        val isHeightDefault = if (heightScale != null && heightScale.isFinite() && heightScale > 0f) {
            abs(KeyboardMetrics.clampHeightScale(heightScale) - KeyboardMetrics.DEFAULT_HEIGHT_SCALE) < 0.005f
        } else {
            heightLevel.coerceIn(KeyboardMetrics.MIN_LEVEL, KeyboardMetrics.MAX_LEVEL) == KeyboardMetrics.DEFAULT_LEVEL
        }
        return isHeightDefault &&
            bottomLiftDp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP) == KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP &&
            fontScale == CandidateFontScale.STANDARD &&
            sideMarginDp.coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, KeyboardMetrics.MAX_SIDE_MARGIN_DP) == KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
    }

    fun nearestLiftPresetDp(actualDp: Int): Int =
        LIFT_PRESET_DPS.minByOrNull { abs(it - actualDp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)) } ?: 0

    fun nearestSideMarginPresetDp(actualDp: Int): Int =
        SIDE_MARGIN_PRESET_DPS.minByOrNull {
            abs(it - actualDp.coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, KeyboardMetrics.MAX_SIDE_MARGIN_DP))
        } ?: KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP

    fun heightShortLabel(level: Int, lang: AppLang): String = when (level.coerceIn(-2, 2)) {
        -2 -> AppStrings.pick(lang, "紧凑", "Compact", "緊湊")
        -1 -> AppStrings.pick(lang, "偏低", "Low", "偏低")
        0 -> AppStrings.pick(lang, "标准", "Std", "標準")
        1 -> AppStrings.pick(lang, "偏高", "Tall", "偏高")
        2 -> AppStrings.pick(lang, "舒适", "Comfort", "舒適")
        else -> AppStrings.pick(lang, "标准", "Std", "標準")
    }

    /**
     * Delta-only compact subtitle for the 4-col tool tile. Overflow may ellipsize.
     * When continuous [heightScale] is provided and differs from the default `108%`, displays
     * the exact integer percentage (e.g. `103%`). Combination fallback joins only the items that changed.
     */
    fun formatCompactSubtitle(
        heightLevel: Int,
        bottomLiftDp: Int,
        fontScale: CandidateFontScale,
        lang: AppLang,
        heightScale: Float? = null,
        sideMarginDp: Int = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
    ): String {
        val lvl = heightLevel.coerceIn(KeyboardMetrics.MIN_LEVEL, KeyboardMetrics.MAX_LEVEL)
        val lift = bottomLiftDp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)
        val margin = sideMarginDp.coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, KeyboardMetrics.MAX_SIDE_MARGIN_DP)
        val hasContinuousScale = heightScale != null && heightScale.isFinite() && heightScale > 0f
        val clampedScale = if (hasContinuousScale) KeyboardMetrics.clampHeightScale(heightScale!!) else null
        val hChanged = if (clampedScale != null) {
            abs(clampedScale - KeyboardMetrics.DEFAULT_HEIGHT_SCALE) >= 0.005f
        } else {
            lvl != KeyboardMetrics.DEFAULT_LEVEL
        }
        val lChanged = lift != KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP
        val fChanged = fontScale != CandidateFontScale.STANDARD
        val mChanged = margin != KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
        val changedCount = (if (hChanged) 1 else 0) + (if (lChanged) 1 else 0) + (if (fChanged) 1 else 0) + (if (mChanged) 1 else 0)

        if (changedCount == 0) {
            return AppStrings.pick(lang, "默认", "Default", "預設")
        }
        val hLabel = if (clampedScale != null) {
            KeyboardMetrics.formatHeightScalePercent(clampedScale)
        } else {
            heightShortLabel(lvl, lang)
        }
        val marginLabel = AppStrings.pick(lang, "边距 ${margin}dp", "Inset ${margin}dp", "邊距 ${margin}dp")
        if (changedCount == 1) {
            return when {
                hChanged -> hLabel
                lChanged -> if (lift == 0) {
                    AppStrings.pick(lang, "无垫高", "No Lift", "無墊高")
                } else {
                    AppStrings.pick(lang, "垫高 ${lift}dp", "Lift +${lift}", "墊高 ${lift}dp")
                }
                mChanged -> marginLabel
                fontScale == CandidateFontScale.LARGE -> AppStrings.pick(lang, "大字号", "Large", "大字號")
                else -> AppStrings.pick(lang, "超大号", "X-Large", "超大號")
            }
        }
        val liftShort = if (lift == 0) "0dp" else "+$lift"
        val marginShort = "$margin"
        val fMid = when (fontScale) {
            CandidateFontScale.LARGE -> AppStrings.pick(lang, "大字", "LG", "大字")
            CandidateFontScale.EXTRA_LARGE -> AppStrings.pick(lang, "超大", "XL", "超大")
            CandidateFontScale.STANDARD -> ""
        }
        if (changedCount == 2) {
            return when {
                hChanged && lChanged -> "$hLabel $liftShort"
                hChanged && fChanged -> "$hLabel · $fMid"
                hChanged && mChanged -> "$hLabel $marginShort"
                lChanged && fChanged -> "$liftShort · $fMid"
                lChanged && mChanged -> "$liftShort · $marginShort"
                else -> "$marginShort · $fMid"
            }
        }
        val fTiny = if (fontScale == CandidateFontScale.EXTRA_LARGE) {
            AppStrings.pick(lang, "超", "XL", "超")
        } else if (fChanged) {
            AppStrings.pick(lang, "大", "LG", "大")
        } else {
            ""
        }
        return when (changedCount) {
            3 -> when {
                hChanged && lChanged && fChanged -> "$hLabel $liftShort $fTiny"
                hChanged && lChanged && mChanged -> "$hLabel $liftShort $marginShort"
                hChanged && fChanged && mChanged -> "$hLabel $marginShort $fTiny"
                else -> "$liftShort $marginShort $fTiny"
            }
            else -> buildList {
                if (hChanged) add(hLabel)
                if (lChanged) add(liftShort)
                if (mChanged) add(if (isEmpty()) marginShort else "·$marginShort")
                if (fChanged && fTiny.isNotBlank()) add(fTiny)
            }.joinToString(" ")
        }
    }
}

@Composable
private fun ToolPanelFullAdjustSubView(
    activeHeightLevel: Int,
    activeHeightScale: Float,
    activeBottomLiftDp: Int,
    activeSideMarginDp: Int,
    activeFontScale: CandidateFontScale,
    onSelectHeightLevel: (Int) -> Unit,
    onSelectBottomLiftDp: (Int) -> Unit,
    onSelectSideMarginDp: (Int) -> Unit,
    onSelectFontScale: (CandidateFontScale) -> Unit,
    onEnterInlineResize: () -> Unit,
    onResetAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val appLang = LocalAppLanguage.current
    val metrics = LocalKeyboardMetrics.current
    val clampedLvl = activeHeightLevel.coerceIn(KeyboardMetrics.MIN_LEVEL, KeyboardMetrics.MAX_LEVEL)
    val clampedScale = KeyboardMetrics.clampHeightScale(activeHeightScale)
    val clampedLift = activeBottomLiftDp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)
    val clampedSideMargin = activeSideMarginDp.coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, KeyboardMetrics.MAX_SIDE_MARGIN_DP)
    val highlightedLift = ToolPanelAdjustHelper.nearestLiftPresetDp(clampedLift)
    val highlightedSideMargin = ToolPanelAdjustHelper.nearestSideMarginPresetDp(clampedSideMargin)
    val isAllDefault = ToolPanelAdjustHelper.isAllDefault(
        heightLevel = clampedLvl,
        bottomLiftDp = clampedLift,
        fontScale = activeFontScale,
        heightScale = clampedScale,
        sideMarginDp = clampedSideMargin
    )
    val isCompactLandscape = metrics.isLandscape && metrics.scale < 0.80f

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(if (isCompactLandscape) 8.dp else 5.dp)
    ) {
        // Primary portrait entry: in-place top/bottom continuous drag resize
        if (!isCompactLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.22f else 0.12f))
                    .border(1.dp, palette.panelAccentSolid.copy(alpha = 0.72f), RoundedCornerShape(9.dp))
                    .clickable(onClick = onEnterInlineResize)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.Tune,
                        contentDescription = null,
                        tint = palette.panelAccent,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = tr("原位拖动调节", "Drag to Resize", "原位拖曳調節"),
                        color = palette.panelAccent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Text(
                    text = "${KeyboardMetrics.formatHeightScalePercent(clampedScale)} · ${clampedLift}dp · ${clampedSideMargin}dp ›",
                    color = palette.keyTextMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }

        // Row 1: Keyboard Height
        AdjustSectionRow(label = tr("键盘高度", "Height", "鍵盤高度")) {
            KeyboardMetrics.ALL_LEVELS.forEach { lvl ->
                val selected = abs(clampedScale - KeyboardMetrics.scaleForLevel(lvl)) < 0.005f
                AdjustSegmentPill(
                    text = ToolPanelAdjustHelper.heightShortLabel(lvl, appLang),
                    selected = selected,
                    onClick = { onSelectHeightLevel(lvl) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 2: Bottom Cushion Lift
        AdjustSectionRow(label = tr("底部垫高", "Bottom Lift", "底部墊高")) {
            ToolPanelAdjustHelper.LIFT_PRESET_DPS.forEach { dpVal ->
                val selected = highlightedLift == dpVal
                AdjustSegmentPill(
                    text = if (dpVal == 0) tr("无", "0", "無") else "${dpVal}dp",
                    selected = selected,
                    onClick = { onSelectBottomLiftDp(dpVal) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 3: Left / Right Side Margin
        AdjustSectionRow(label = tr("左右边距", "Side Margin", "左右邊距")) {
            ToolPanelAdjustHelper.SIDE_MARGIN_PRESET_DPS.forEach { dpVal ->
                val selected = highlightedSideMargin == dpVal
                AdjustSegmentPill(
                    text = if (dpVal == 0) tr("无", "0", "無") else "${dpVal}dp",
                    selected = selected,
                    onClick = { onSelectSideMarginDp(dpVal) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 4: Candidate Font Size + Reset
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AdjustSectionRow(
                label = tr("候选字号", "Font Size", "候選字號"),
                modifier = Modifier.weight(1f)
            ) {
                CandidateFontScale.entries.forEach { scale ->
                    val label = when (scale) {
                        CandidateFontScale.STANDARD -> tr("标准", "Std", "標準")
                        CandidateFontScale.LARGE -> tr("偏大", "Large", "偏大")
                        CandidateFontScale.EXTRA_LARGE -> tr("超大", "X-Large", "超大")
                    }
                    AdjustSegmentPill(
                        text = label,
                        selected = activeFontScale == scale,
                        onClick = { onSelectFontScale(scale) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.keyCapBg)
                    .border(0.8.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                    .clickable(enabled = !isAllDefault, onClick = onResetAll)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tr("恢复默认", "Reset", "恢復預設"),
                    color = if (isAllDefault) palette.keyTextMuted.copy(alpha = 0.45f) else palette.keyTextPrimary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

@Composable
private fun AdjustSectionRow(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            color = palette.keyTextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(palette.capsuleTrackBg)
                .border(0.8.dp, palette.keyBorder, RoundedCornerShape(9.dp))
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

@Composable
private fun AdjustSegmentPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) palette.primaryMicSolid else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) palette.onPrimaryMic else palette.keyTextPrimary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@Composable
private fun ToolPanelTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isToggleEnabled: Boolean = false,
    isExpandedActive: Boolean = false,
    badgeDot: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val metrics = LocalKeyboardMetrics.current
    val s = metrics.elementScale

    val bgColor = when {
        isToggleEnabled -> palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.16f else 0.12f)
        isExpandedActive -> palette.capsuleSelectedBg
        else -> palette.keyCapBg
    }
    val borderColor = when {
        isToggleEnabled -> palette.panelAccentSolid.copy(alpha = 0.78f)
        isExpandedActive -> palette.keyTextPrimary.copy(alpha = 0.42f)
        else -> palette.keyBorder
    }
    val borderWidth = if (isToggleEnabled || isExpandedActive) 1.25.dp else 1.dp
    val iconTint = when {
        isToggleEnabled -> palette.panelAccent
        else -> palette.keyTextPrimary
    }
    val subtitleColor = when {
        isToggleEnabled -> palette.panelAccent
        else -> palette.keyTextMuted
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(borderWidth, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = (5f * s).dp),
        contentAlignment = Alignment.Center
    ) {
        if (badgeDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(palette.panelAccentSolid)
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = iconTint,
                modifier = Modifier.size((18f * s).dp)
            )
            Spacer(modifier = Modifier.height((3f * s).dp))
            Text(
                text = title,
                color = palette.keyTextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = subtitleColor,
                fontSize = 10.5.sp,
                fontWeight = if (isToggleEnabled) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

object ToolPanelSchemeHelper {
    fun visiblePrimarySchemes(
        hasCustomSchema: Boolean,
        includeBuiltinFlypyTable: Boolean = com.typefree.ime.BuildConfig.USE_PRIVATE_DICT,
        currentScheme: InputScheme? = null
    ): List<InputScheme> = buildList {
        add(InputScheme.RIME_PINYIN)
        add(InputScheme.RIME_T9_PINYIN)
        add(InputScheme.RIME_DOUBLE_PINYIN_FLYPY)
        if (includeBuiltinFlypyTable || currentScheme == InputScheme.FLYPY_TABLE) {
            add(InputScheme.FLYPY_TABLE)
        }
        if (hasCustomSchema || currentScheme == InputScheme.RIME_CUSTOM) {
            add(InputScheme.RIME_CUSTOM)
        }
    }
}

@Composable
private fun ToolPanelSchemeQuickStrip(
    activeScheme: InputScheme,
    activeDoublePinyinLayout: com.typefree.ime.data.DoublePinyinLayout,
    isDoublePinyinSubOpen: Boolean,
    hasCustomSchema: Boolean,
    customSchemaName: String?,
    onSelectScheme: (InputScheme) -> Unit,
    onSelectDoublePinyinLayout: (com.typefree.ime.data.DoublePinyinLayout) -> Unit,
    onToggleDoublePinyinSub: () -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val appLang = LocalAppLanguage.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.capsuleTrackBg)
            .border(1.dp, palette.keyBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 3.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.5.dp)
    ) {
        if (!isDoublePinyinSubOpen) {
            val schemes = ToolPanelSchemeHelper.visiblePrimarySchemes(
                hasCustomSchema = hasCustomSchema,
                includeBuiltinFlypyTable = com.typefree.ime.BuildConfig.USE_PRIVATE_DICT,
                currentScheme = activeScheme
            )
            schemes.forEach { scheme ->
                val selected = activeScheme == scheme
                val dpShort = AppStrings.doublePinyinLayoutShortLabel(activeDoublePinyinLayout, appLang)
                val label = when (scheme) {
                    InputScheme.RIME_PINYIN -> tr("全拼", "Pinyin", "全拼")
                    InputScheme.RIME_T9_PINYIN -> tr("九键", "9-Key", "九鍵")
                    InputScheme.RIME_DOUBLE_PINYIN_FLYPY -> tr("${dpShort}双拼 ▾", "$dpShort ▾", "${dpShort}雙拼 ▾")
                    InputScheme.FLYPY_TABLE -> tr("小鹤音形", "Flypy", "小鶴音形")
                    InputScheme.RIME_CUSTOM -> customSchemaName?.trim()?.takeIf { it.isNotEmpty() }
                        ?: tr("自定义", "Custom", "自訂")
                }
                Box(
                    modifier = Modifier
                        .weight(if (scheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY) 1.28f else 1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) palette.primaryMicSolid else Color.Transparent)
                        .clickable { onSelectScheme(scheme) }
                        .padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (selected) palette.onPrimaryMic else palette.keyTextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(7.dp))
                    .background(palette.keyCapBg)
                    .border(1.dp, palette.keyBorder, RoundedCornerShape(7.dp))
                    .clickable(onClick = onToggleDoublePinyinSub)
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "←",
                    color = palette.keyTextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }

            com.typefree.ime.data.DoublePinyinLayout.entries.forEach { layout ->
                val selected = activeScheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY && activeDoublePinyinLayout == layout
                val shortName = AppStrings.doublePinyinLayoutShortLabel(layout, appLang)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) palette.panelAccentSolid else Color.Transparent)
                        .clickable { onSelectDoublePinyinLayout(layout) }
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = shortName,
                        color = if (selected) Color.White else palette.keyTextPrimary,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }
}

fun shortInputSchemeLabel(
    scheme: InputScheme,
    doublePinyinLayout: com.typefree.ime.data.DoublePinyinLayout = com.typefree.ime.data.DoublePinyinLayout.FLYPY,
    customSchemaName: String? = null
): String = when (scheme) {
    InputScheme.RIME_PINYIN -> "雾凇全拼"
    InputScheme.RIME_T9_PINYIN -> "九键拼音"
    InputScheme.RIME_DOUBLE_PINYIN_FLYPY -> doublePinyinLayout.labelZhCn
    InputScheme.FLYPY_TABLE -> "小鹤音形"
    InputScheme.RIME_CUSTOM -> customSchemaName?.trim()?.takeIf { it.isNotEmpty() } ?: "自定义方案"
}

fun nextCycledInputScheme(
    current: InputScheme,
    hasCustomSchema: Boolean = false,
    includeBuiltinFlypyTable: Boolean = com.typefree.ime.BuildConfig.USE_PRIVATE_DICT
): InputScheme {
    val list = ToolPanelSchemeHelper.visiblePrimarySchemes(
        hasCustomSchema = hasCustomSchema,
        includeBuiltinFlypyTable = includeBuiltinFlypyTable,
        currentScheme = null
    )
    if (list.isEmpty()) return InputScheme.RIME_PINYIN
    val idx = list.indexOf(current)
    return if (idx < 0) list.first() else list[(idx + 1) % list.size]
}

/**
 * Plan B Full-Panel Text Editor:
 * - Top Row (`42.dp`): 4 equal-width sleek rounded pills (`全选`, `剪切`, `复制`, `粘贴`) with selection-aware emerald accent.
 * - Lower 3-Zone Deck (`weight(1f)`):
 *   - Left (`0.25f`): `行首` / `行尾`
 *   - Center (`0.50f`): Sculpted trackpad D-pad with 4 directional repeat zones + continuous touch slide + circular `选择` hub (`64.dp`)
 *   - Right (`0.25f`): `撤回` / `退格` (repeat + swipe-up clear all)
 */
@Composable
private fun ToolPanelFullTextEditSubView(
    uiState: ImeUiState,
    onAction: (ImeUiAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val activeAccent = palette.panelAccent
    val hasSelection = uiState.textEditSelectedCharCount > 0
    val isSelecting = uiState.isTextEditSelectionMode

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Top Quick Clipboard & Selection Action Bar (42.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextEditTopActionPill(
                icon = TypeFreeIcons.SelectAll,
                label = tr("全选", "All", "全選"),
                highlighted = false,
                muted = false,
                activeAccent = activeAccent,
                onClick = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.SELECT_ALL)) },
                modifier = Modifier.weight(1f)
            )
            TextEditTopActionPill(
                icon = TypeFreeIcons.Cut,
                label = tr("剪切", "Cut", "剪下"),
                highlighted = hasSelection,
                muted = !hasSelection,
                activeAccent = activeAccent,
                onClick = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.CUT)) },
                modifier = Modifier.weight(1f)
            )
            TextEditTopActionPill(
                icon = TypeFreeIcons.Copy,
                label = tr("复制", "Copy", "複製"),
                highlighted = hasSelection,
                muted = !hasSelection,
                activeAccent = activeAccent,
                onClick = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.COPY)) },
                modifier = Modifier.weight(1f)
            )
            TextEditTopActionPill(
                icon = TypeFreeIcons.Paste,
                label = tr("粘贴", "Paste", "貼上"),
                highlighted = false,
                muted = false,
                activeAccent = activeAccent,
                onClick = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.PASTE)) },
                modifier = Modifier.weight(1f)
            )
        }

        // 2. Lower Spacious 3-Zone Deck
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Column (0.25f): Line Start / Line End
            Column(
                modifier = Modifier
                    .weight(0.25f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextEditSideKey(
                    icon = TypeFreeIcons.LineStart,
                    label = tr("行首", "Start", "行首"),
                    onClick = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.LINE_START)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
                TextEditSideKey(
                    icon = TypeFreeIcons.LineEnd,
                    label = tr("行尾", "End", "行尾"),
                    onClick = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.LINE_END)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }

            // Center Sculpted Trackpad D-Pad (0.50f)
            TextEditTrackpadDpad(
                isSelecting = isSelecting,
                activeAccent = activeAccent,
                onCommand = { cmd -> onAction(ImeUiAction.ExecuteTextEdit(cmd)) },
                modifier = Modifier
                    .weight(0.50f)
                    .fillMaxHeight()
            )

            // Right Column (0.25f): Undo / Backspace (repeat + swipe-up Clear All)
            Column(
                modifier = Modifier
                    .weight(0.25f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextEditSideKey(
                    icon = TypeFreeIcons.Undo,
                    label = tr("撤回", "Undo", "撤回"),
                    onClick = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.UNDO)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
                TextEditBackspaceSideKey(
                    onBackspace = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.BACKSPACE)) },
                    onClearAll = { onAction(ImeUiAction.ExecuteTextEdit(TextEditPanelCommand.CLEAR_ALL)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TextEditTopActionPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    muted: Boolean,
    activeAccent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(14.dp)

    val bgColor = when {
        isPressed && highlighted -> palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.32f else 0.22f)
        isPressed -> palette.capsuleSelectedBg
        highlighted -> palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.22f else 0.14f)
        else -> palette.keyCapBg
    }
    val borderColor = when {
        highlighted -> palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.72f else 0.62f)
        else -> palette.keyBorder
    }
    val contentTint = when {
        highlighted -> activeAccent
        muted -> palette.keyTextMuted
        else -> palette.keyTextPrimary
    }

    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .background(bgColor)
            .border(if (highlighted) 1.1.dp else 0.8.dp, borderColor, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentTint,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            color = contentTint,
            fontSize = 12.sp,
            fontWeight = if (highlighted) FontWeight.Bold else if (muted) FontWeight.Medium else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@Composable
private fun TextEditSideKey(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(if (isPressed) palette.capsuleSelectedBg else palette.keyCapSecondaryBg)
            .border(0.8.dp, palette.keyBorder, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = palette.keyTextPrimary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            color = palette.keyTextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@Composable
private fun TextEditBackspaceSideKey(
    onBackspace: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnBackspace by rememberUpdatedState(onBackspace)
    val currentOnClearAll by rememberUpdatedState(onClearAll)
    var isPressed by remember { mutableStateOf(false) }
    var isSwipeUpArmed by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val swipeUpThresholdPx = remember(density) { with(density) { 26.dp.toPx() } }

    Column(
        modifier = modifier
            .clip(shape)
            .background(
                when {
                    isSwipeUpArmed -> palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.24f else 0.14f)
                    isPressed -> palette.capsuleSelectedBg
                    else -> palette.keyCapSecondaryBg
                }
            )
            .border(
                width = if (isSwipeUpArmed) 1.1.dp else 0.8.dp,
                color = if (isSwipeUpArmed) palette.panelAccentSolid.copy(alpha = 0.72f) else palette.keyBorder,
                shape = shape
            )
            .pointerInput(swipeUpThresholdPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startY = down.position.y
                    isPressed = true
                    isSwipeUpArmed = false
                    var initialFired = false
                    var swipeUpTriggered = false
                    var releasedCleanly = false

                    val repeatJob: Job = scope.launch {
                        delay(55L)
                        if (!swipeUpTriggered) {
                            initialFired = true
                            currentOnBackspace()
                        }
                        delay(265L)
                        while (isActive && !swipeUpTriggered) {
                            currentOnBackspace()
                            delay(75L)
                        }
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            val dy = change.position.y - startY
                            if (!swipeUpTriggered && dy <= -swipeUpThresholdPx) {
                                swipeUpTriggered = true
                                isSwipeUpArmed = true
                                repeatJob.cancel()
                                change.consume()
                                currentOnClearAll()
                            } else if (change.pressed) {
                                change.consume()
                            }
                            if (!change.pressed) {
                                releasedCleanly = true
                                change.consume()
                                break
                            }
                        }
                    } finally {
                        repeatJob.cancel()
                        isPressed = false
                        isSwipeUpArmed = false
                    }

                    if (releasedCleanly && !initialFired && !swipeUpTriggered) {
                        currentOnBackspace()
                    }
                }
            }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        Icon(
            imageVector = TypeFreeIcons.Backspace,
            contentDescription = tr("退格", "Delete", "退格"),
            tint = palette.keyTextPrimary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = tr("退格", "Delete", "退格"),
            color = palette.keyTextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
        Text(
            text = tr("↑ 清空", "↑ Clear", "↑ 清空"),
            color = palette.keyTextMuted.copy(alpha = 0.72f),
            fontSize = 9.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

@Composable
private fun TextEditTrackpadDpad(
    isSelecting: Boolean,
    activeAccent: Color,
    onCommand: (TextEditPanelCommand) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnCommand by rememberUpdatedState(onCommand)

    var pressedDirection by remember { mutableStateOf<TextEditPanelCommand?>(null) }

    val shape = RoundedCornerShape(22.dp)
    val dragActivatePx = remember(density) { with(density) { 12.dp.toPx() } }
    val stepHorizontalPx = remember(density) { with(density) { 18.dp.toPx() } }
    val stepVerticalPx = remember(density) { with(density) { 24.dp.toPx() } }
    val hubRadiusPx = remember(density) { with(density) { 32.dp.toPx() } }

    val gradientBrush = remember(palette.keyCapBg, palette.keyCapSecondaryBg, palette.isDark) {
        Brush.verticalGradient(
            colors = listOf(
                palette.keyCapBg,
                if (palette.isDark) palette.keyCapSecondaryBg.copy(alpha = 0.92f)
                else palette.keyCapSecondaryBg.copy(alpha = 0.70f)
            )
        )
    }
    val crosshairColor = if (isSelecting) {
        palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.30f else 0.24f)
    } else {
        palette.keyBorder.copy(alpha = if (palette.isDark) 0.55f else 0.75f)
    }
    val dpadBorderColor = if (isSelecting) {
        palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.62f else 0.52f)
    } else {
        palette.keyBorder
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(gradientBrush)
            .border(if (isSelecting) 1.2.dp else 0.9.dp, dpadBorderColor, shape)
            .drawBehind {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val diagInner = hubRadiusPx + 8.dp.toPx()
                val diagOuter = minOf(cx, cy) - 10.dp.toPx()
                val strokePx = 0.9.dp.toPx()
                val diagScale = 0.70710677f

                // Delicate subtle 45-degree quadrant compass dividers around the center hub
                if (diagOuter > diagInner + 4.dp.toPx()) {
                    val innerD = diagInner * diagScale
                    val outerD = diagOuter * diagScale
                    drawLine(
                        color = crosshairColor,
                        start = Offset(cx - innerD, cy - innerD),
                        end = Offset(cx - outerD, cy - outerD),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = crosshairColor,
                        start = Offset(cx + innerD, cy - innerD),
                        end = Offset(cx + outerD, cy - outerD),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = crosshairColor,
                        start = Offset(cx - innerD, cy + innerD),
                        end = Offset(cx - outerD, cy + outerD),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = crosshairColor,
                        start = Offset(cx + innerD, cy + innerD),
                        end = Offset(cx + outerD, cy + outerD),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round
                    )
                }

                // Subtle micro cardinal ticks right outside the center hub ring
                val tickStart = hubRadiusPx + 4.dp.toPx()
                val tickEnd = hubRadiusPx + 9.dp.toPx()
                drawLine(crosshairColor, Offset(cx, cy - tickStart), Offset(cx, cy - tickEnd), strokePx, StrokeCap.Round)
                drawLine(crosshairColor, Offset(cx, cy + tickStart), Offset(cx, cy + tickEnd), strokePx, StrokeCap.Round)
                drawLine(crosshairColor, Offset(cx - tickStart, cy), Offset(cx - tickEnd, cy), strokePx, StrokeCap.Round)
                drawLine(crosshairColor, Offset(cx + tickStart, cy), Offset(cx + tickEnd, cy), strokePx, StrokeCap.Round)
            }
            .pointerInput(dragActivatePx, stepHorizontalPx, stepVerticalPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val dx0 = down.position.x - cx
                    val dy0 = down.position.y - cy
                    if (dx0 * dx0 + dy0 * dy0 <= hubRadiusPx * hubRadiusPx) {
                        return@awaitEachGesture
                    }
                    down.consume()

                    val initialDir = if (abs(dx0) >= abs(dy0)) {
                        if (dx0 < 0f) TextEditPanelCommand.MOVE_LEFT else TextEditPanelCommand.MOVE_RIGHT
                    } else {
                        if (dy0 < 0f) TextEditPanelCommand.MOVE_UP else TextEditPanelCommand.MOVE_DOWN
                    }
                    pressedDirection = initialDir

                    var initialFired = false
                    var dragActive = false
                    var releasedCleanly = false
                    var lastPos = down.position
                    var accumX = 0f
                    var accumY = 0f

                    val repeatJob: Job = scope.launch {
                        delay(55L)
                        if (!dragActive) {
                            initialFired = true
                            currentOnCommand(initialDir)
                        }
                        delay(265L)
                        while (isActive && !dragActive) {
                            currentOnCommand(initialDir)
                            delay(75L)
                        }
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            if (!change.pressed) {
                                releasedCleanly = true
                                change.consume()
                                break
                            }

                            val delta = change.position - lastPos
                            lastPos = change.position

                            if (!dragActive) {
                                val totalDelta = change.position - down.position
                                if (abs(totalDelta.x) >= dragActivatePx || abs(totalDelta.y) >= dragActivatePx) {
                                    dragActive = true
                                    repeatJob.cancel()
                                    accumX = totalDelta.x
                                    accumY = totalDelta.y
                                }
                            } else {
                                accumX += delta.x
                                accumY += delta.y
                            }

                            if (dragActive) {
                                change.consume()
                                while (accumX >= stepHorizontalPx) {
                                    accumX -= stepHorizontalPx
                                    accumY *= 0.35f
                                    pressedDirection = TextEditPanelCommand.MOVE_RIGHT
                                    currentOnCommand(TextEditPanelCommand.MOVE_RIGHT)
                                }
                                while (accumX <= -stepHorizontalPx) {
                                    accumX += stepHorizontalPx
                                    accumY *= 0.35f
                                    pressedDirection = TextEditPanelCommand.MOVE_LEFT
                                    currentOnCommand(TextEditPanelCommand.MOVE_LEFT)
                                }
                                while (accumY >= stepVerticalPx) {
                                    accumY -= stepVerticalPx
                                    accumX *= 0.35f
                                    pressedDirection = TextEditPanelCommand.MOVE_DOWN
                                    currentOnCommand(TextEditPanelCommand.MOVE_DOWN)
                                }
                                while (accumY <= -stepVerticalPx) {
                                    accumY += stepVerticalPx
                                    accumX *= 0.35f
                                    pressedDirection = TextEditPanelCommand.MOVE_UP
                                    currentOnCommand(TextEditPanelCommand.MOVE_UP)
                                }
                            }
                        }
                    } finally {
                        repeatJob.cancel()
                        pressedDirection = null
                    }

                    if (releasedCleanly && !initialFired && !dragActive) {
                        currentOnCommand(initialDir)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // 4 Directional Chevron Indicators
        DpadDirectionChevron(
            icon = TypeFreeIcons.ChevronUp,
            contentDesc = tr("上移", "Up", "上移"),
            isActive = pressedDirection == TextEditPanelCommand.MOVE_UP,
            isSelecting = isSelecting,
            activeAccent = activeAccent,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
        )
        DpadDirectionChevron(
            icon = TypeFreeIcons.ChevronDown,
            contentDesc = tr("下移", "Down", "下移"),
            isActive = pressedDirection == TextEditPanelCommand.MOVE_DOWN,
            isSelecting = isSelecting,
            activeAccent = activeAccent,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
        )
        DpadDirectionChevron(
            icon = TypeFreeIcons.ChevronLeft,
            contentDesc = tr("左移", "Left", "左移"),
            isActive = pressedDirection == TextEditPanelCommand.MOVE_LEFT,
            isSelecting = isSelecting,
            activeAccent = activeAccent,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 8.dp)
        )
        DpadDirectionChevron(
            icon = TypeFreeIcons.ChevronRight,
            contentDesc = tr("右移", "Right", "右移"),
            isActive = pressedDirection == TextEditPanelCommand.MOVE_RIGHT,
            isSelecting = isSelecting,
            activeAccent = activeAccent,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 8.dp)
        )

        // Elevated Circular Center Select Hub (64.dp)
        val hubInteraction = remember { MutableInteractionSource() }
        val hubPressed by hubInteraction.collectIsPressedAsState()
        val hubBg by animateColorAsState(
            targetValue = when {
                isSelecting -> palette.panelAccentSolid
                hubPressed -> palette.capsuleSelectedBg
                else -> palette.cardElevatedBg
            },
            animationSpec = tween(durationMillis = 150),
            label = "textEditSelectHubBg"
        )
        val hubBorder = if (isSelecting) {
            palette.panelAccentSolid.copy(alpha = 0.85f)
        } else {
            palette.keyBorder
        }
        val hubFg = if (isSelecting) Color.White else palette.keyTextPrimary

        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(hubBg)
                .border(if (isSelecting) 1.5.dp else 1.dp, hubBorder, CircleShape)
                .clickable(
                    interactionSource = hubInteraction,
                    indication = null
                ) {
                    currentOnCommand(TextEditPanelCommand.TOGGLE_SELECT_LOCK)
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = TypeFreeIcons.TextSelect,
                    contentDescription = if (isSelecting) tr("选择中", "Selecting", "選擇中") else tr("选择", "Select", "選擇"),
                    tint = hubFg,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (isSelecting) tr("选择中", "Selecting", "選擇中") else tr("选择", "Select", "選擇"),
                    color = hubFg,
                    fontSize = if (LocalAppLanguage.current == AppLang.EN && isSelecting) 9.5.sp else 10.5.sp,
                    fontWeight = if (isSelecting) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

@Composable
private fun DpadDirectionChevron(
    icon: ImageVector,
    contentDesc: String,
    isActive: Boolean,
    isSelecting: Boolean,
    activeAccent: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val highlightBg = when {
        isActive && isSelecting -> palette.panelAccentSolid.copy(alpha = if (palette.isDark) 0.28f else 0.18f)
        isActive -> palette.capsuleSelectedBg
        else -> Color.Transparent
    }
    val tint = when {
        isActive -> activeAccent
        isSelecting -> activeAccent
        else -> palette.keyTextPrimary.copy(alpha = 0.84f)
    }

    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(highlightBg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDesc,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
    }
}
