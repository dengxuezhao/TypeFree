package com.typefree.ime.ime

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import android.view.HapticFeedbackConstants
import com.typefree.ime.data.ClipboardBottomSymbols
import com.typefree.ime.data.ClipboardEntry
import com.typefree.ime.data.SnippetEntry
import com.typefree.ime.data.SnippetMatcher
import com.typefree.ime.ui.screens.ClipboardAndPhrasesNavigator
import com.typefree.ime.i18n.LocalAppLanguage
import com.typefree.ime.i18n.tr
import com.typefree.ime.ime.clipboard.ClipboardBigBangTokenizer
import com.typefree.ime.ime.clipboard.ClipboardFilterTab
import com.typefree.ime.ime.clipboard.ClipboardSmartExtractor
import com.typefree.ime.ui.components.TypeFreeIcons
import com.typefree.ime.ui.theme.LocalTypeFreeKeyboardPalette
import com.typefree.ime.ui.theme.TypeFreeAmber
import com.typefree.ime.ui.theme.TypeFreeEmerald
import com.typefree.ime.ui.theme.TypeFreeRose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Built-in IME Clipboard & Pinned Snippets Manager (`v3.0.0 Smart Clipboard 2.0`).
 *
 * Features:
 * 1. Multi-Entity Extraction Chips (`ClipboardSmartExtractor.extractAll`): Cainiao/Fengchao pickup codes
 *    (`3-2-1048`, `425666`), tracking numbers (`SF...`, `JD...`), OTP codes, URLs, phones, emails, and addresses.
 * 2. Local "BigBang (💥 拆词)" Word Splitter (`ClipboardBigBangTokenizer`): splits any clipboard card into
 *    clickable word/entity chips for fine-grained multi-word assembly and one-tap paste.
 */
@Composable
fun ClipboardKeyboardPanel(
    items: List<ClipboardEntry>,
    clipboardEnabled: Boolean,
    selectedEditorText: String,
    onPasteText: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onClearUnpinned: () -> Unit,
    onSaveSelectionToClipboard: () -> Unit,
    onEnableClipboard: () -> Unit,
    onOpenClipboardSettings: () -> Unit,
    onClose: () -> Unit,
    onHideKeyboard: () -> Unit,
    onInsertSpace: () -> Unit,
    onBackspace: () -> Unit,
    isVisible: Boolean = true,
    hidePinnedInAll: Boolean = false,
    bottomSymbols: List<String> = ClipboardBottomSymbols.DEFAULT_SYMBOLS,
    commonPhrases: List<SnippetEntry> = emptyList(),
    onAction: (ImeUiAction) -> Unit = {}
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val appLang = LocalAppLanguage.current
    var activeTab by remember { mutableStateOf(ClipboardFilterTab.ALL) }
    var confirmClearArmed by remember { mutableStateOf(false) }
    var bigBangEntry by remember { mutableStateOf<ClipboardEntry?>(null) }
    var isCustomizingSymbols by remember { mutableStateOf(false) }

    LaunchedEffect(isVisible) {
        if (!isVisible) {
            confirmClearArmed = false
            bigBangEntry = null
            isCustomizingSymbols = false
            activeTab = ClipboardFilterTab.ALL
        }
    }
    val effectiveSymbols = remember(bottomSymbols) {
        ClipboardBottomSymbols.sanitizeList(bottomSymbols)
    }

    val activePhrases = remember(commonPhrases) {
        commonPhrases.filter { it.enabled && it.content.isNotBlank() }
    }
    val savedPhraseTexts = remember(commonPhrases) {
        commonPhrases.map { it.content.trim() }.filter { it.isNotEmpty() }.toSet()
    }
    val pinnedCount = activePhrases.size
    val unpinnedCount = remember(items) { items.count { !it.isPinned } }
    val cachedSmartCount = remember(items, appLang) {
        ClipboardSmartExtractor.peekCachedSmartCount(items, appLang)
    }
    var asyncSmartCount by remember(items, appLang) {
        mutableStateOf(cachedSmartCount ?: ClipboardSmartExtractor.peekPartialCachedSmartCount(items, appLang))
    }
    LaunchedEffect(items, appLang, cachedSmartCount) {
        if (cachedSmartCount == null && items.isNotEmpty()) {
            val computed = withContext(Dispatchers.Default) {
                ClipboardSmartExtractor.countSmartItems(items, appLang)
            }
            asyncSmartCount = computed
        }
    }
    val smartCount = cachedSmartCount ?: asyncSmartCount

    val filteredItems = remember(items, activeTab, hidePinnedInAll, savedPhraseTexts, appLang) {
        if (activeTab == ClipboardFilterTab.PINNED) {
            emptyList()
        } else {
            val marked = if (savedPhraseTexts.isEmpty()) {
                items
            } else {
                items.map { item ->
                    if (item.isPinned || item.text.trim() !in savedPhraseTexts) item
                    else item.copy(isPinned = true)
                }
            }
            when (activeTab) {
                ClipboardFilterTab.ALL -> if (hidePinnedInAll) marked.filterNot { it.isPinned } else marked
                ClipboardFilterTab.PINNED -> emptyList()
                ClipboardFilterTab.SMART -> ClipboardSmartExtractor.filterItems(marked, ClipboardFilterTab.SMART, false, appLang)
            }
        }
    }

    LaunchedEffect(confirmClearArmed) {
        if (confirmClearArmed) {
            delay(3000L)
            confirmClearArmed = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 1. Top 34.dp Header: Scrollable Left Tabs + Contextual Actions + Fixed Right Settings & Return
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            val activeBigBang = bigBangEntry
            if (isCustomizingSymbols) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.keyCapBg)
                            .border(1.dp, palette.keyBorder, RoundedCornerShape(14.dp))
                            .clickable { isCustomizingSymbols = false }
                            .padding(horizontal = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tr("← 返回", "← Back", "← 返回"),
                            color = palette.keyTextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = tr("定制底部符号 (${effectiveSymbols.size})", "Customize Symbols (${effectiveSymbols.size})", "定製底部符號 (${effectiveSymbols.size})"),
                        color = palette.keyTextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (activeBigBang != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.keyCapBg)
                            .border(1.dp, palette.keyBorder, RoundedCornerShape(14.dp))
                            .clickable { bigBangEntry = null }
                            .padding(horizontal = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tr("← 列表", "← List", "← 列表"),
                            color = palette.keyTextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    Icon(
                        imageVector = TypeFreeIcons.SplitWord,
                        contentDescription = null,
                        tint = TypeFreeEmerald,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = tr("大爆炸拆词 · 点选词块自由组合粘贴", "Word Split · Tap tokens to combine & paste", "大爆炸拆詞 · 點選詞塊自由組合貼上"),
                        color = palette.keyTextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                // Constrained, horizontally-scrollable left cluster so fixed right buttons (Settings + Return)
                // are never pushed off-screen on compact displays or across tabs.
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Segmented Filter Track (`全部` | `常用` | `提取`)
                    Row(
                        modifier = Modifier
                            .height(31.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.capsuleTrackBg)
                            .border(1.dp, palette.keyBorder, RoundedCornerShape(16.dp))
                            .padding(2.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(1.5.dp)
                    ) {
                        ClipboardFilterPill(
                            label = if (items.isNotEmpty()) tr("全部 ${items.size}", "All ${items.size}", "全部 ${items.size}") else tr("全部", "All", "全部"),
                            selected = activeTab == ClipboardFilterTab.ALL,
                            onClick = { activeTab = ClipboardFilterTab.ALL }
                        )
                        ClipboardFilterPill(
                            label = if (pinnedCount > 0) tr("常用 $pinnedCount", "Pinned $pinnedCount", "常用 $pinnedCount") else tr("常用", "Pinned", "常用"),
                            leadingIcon = TypeFreeIcons.Pin,
                            selected = activeTab == ClipboardFilterTab.PINNED,
                            onClick = { activeTab = ClipboardFilterTab.PINNED }
                        )
                        ClipboardFilterPill(
                            label = if (smartCount > 0) tr("提取 $smartCount", "Smart $smartCount", "擷取 $smartCount") else tr("提取", "Smart", "擷取"),
                            leadingIcon = TypeFreeIcons.CopilotStar,
                            selected = activeTab == ClipboardFilterTab.SMART,
                            onClick = { activeTab = ClipboardFilterTab.SMART }
                        )
                    }

                    if (activeTab == ClipboardFilterTab.PINNED) {
                        Box(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(TypeFreeEmerald.copy(alpha = 0.16f))
                                .border(1.dp, TypeFreeEmerald.copy(alpha = 0.52f), RoundedCornerShape(14.dp))
                                .clickable {
                                    onAction(ImeUiAction.OpenPhraseEditorInApp(ClipboardAndPhrasesNavigator.EDIT_ID_NEW))
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tr("+ 新建", "+ New", "+ 新增"),
                                color = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    } else if (!clipboardEnabled) {
                        Box(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(TypeFreeEmerald.copy(alpha = 0.16f))
                                .border(1.dp, TypeFreeEmerald.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                .clickable(onClick = onEnableClipboard)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tr("开启记录", "Enable", "開啟紀錄"),
                                color = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    if (selectedEditorText.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(TypeFreeEmerald.copy(alpha = 0.15f))
                                .border(1.dp, TypeFreeEmerald.copy(alpha = 0.48f), RoundedCornerShape(14.dp))
                                .clickable(onClick = onSaveSelectionToClipboard)
                                .padding(horizontal = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tr("+ 存选区", "+ Save", "+ 存選區"),
                                color = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    if (clipboardEnabled && activeTab == ClipboardFilterTab.ALL && pinnedCount > 0) {
                        val activeTint = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                        Box(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (hidePinnedInAll) TypeFreeEmerald.copy(alpha = 0.16f) else palette.keyCapBg
                                )
                                .border(
                                    1.dp,
                                    if (hidePinnedInAll) TypeFreeEmerald.copy(alpha = 0.55f) else palette.keyBorder,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable { onAction(ImeUiAction.ToggleClipboardHidePinned) }
                                .padding(horizontal = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (hidePinnedInAll) tr("已隐置顶", "Pinned Hidden", "已隱置頂") else tr("隐置顶", "Hide Pinned", "隱置頂"),
                                color = if (hidePinnedInAll) activeTint else palette.keyTextMuted,
                                fontSize = 10.sp,
                                fontWeight = if (hidePinnedInAll) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }

                    if (clipboardEnabled && activeTab != ClipboardFilterTab.PINNED && unpinnedCount > 0) {
                        val clearBg by animateColorAsState(
                            targetValue = if (confirmClearArmed) {
                                TypeFreeRose.copy(alpha = 0.16f)
                            } else {
                                palette.keyCapBg
                            },
                            animationSpec = tween(140),
                            label = "clearBg"
                        )
                        val clearBorder = if (confirmClearArmed) {
                            TypeFreeRose.copy(alpha = 0.6f)
                        } else {
                            palette.keyBorder
                        }
                        Row(
                            modifier = Modifier
                                .height(28.dp)
                                .widthIn(min = 28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(clearBg)
                                .border(1.dp, clearBorder, RoundedCornerShape(14.dp))
                                .clickable {
                                    if (confirmClearArmed) {
                                        confirmClearArmed = false
                                        onClearUnpinned()
                                    } else {
                                        confirmClearArmed = true
                                    }
                                }
                                .padding(horizontal = if (confirmClearArmed) 7.dp else 0.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)
                        ) {
                            Icon(
                                imageVector = TypeFreeIcons.Trash,
                                contentDescription = tr("清空未置顶", "Clear Unpinned", "清空未置頂"),
                                tint = if (confirmClearArmed) TypeFreeRose else palette.keyTextMuted,
                                modifier = Modifier.size(12.5.dp)
                            )
                            if (confirmClearArmed) {
                                Text(
                                    text = tr("确认?", "Sure?", "確認?"),
                                    color = TypeFreeRose,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Fixed Right Action Cluster (Settings + Unified Return Button — always anchored & visible)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Manage Snippets / Settings Icon Button
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(palette.keyCapBg)
                        .border(1.dp, palette.keyBorder, CircleShape)
                        .clickable(onClick = onOpenClipboardSettings),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.Tune,
                        contentDescription = "剪贴板与常用语设置",
                        tint = palette.keyTextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                }

                // Unified Right-Side Return Button (`↩`)
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(palette.capsuleSelectedBg)
                        .border(1.dp, palette.keyBorder, CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.ReturnEnter,
                        contentDescription = "返回键盘",
                        tint = palette.keyTextPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        // 2. Center Body: Symbol Customizer OR BigBang Word Splitter OR 2-Column Bento Grid OR Empty/Disabled State
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val activeBigBang = bigBangEntry
            when {
                isCustomizingSymbols -> {
                    ClipboardSymbolCustomizerSubPanel(
                        symbols = effectiveSymbols,
                        onUpdateSymbols = { updated ->
                            onAction(ImeUiAction.UpdateClipboardBottomSymbols(updated))
                        },
                        onDone = { isCustomizingSymbols = false }
                    )
                }

                activeBigBang != null -> {
                    ClipboardBigBangSubPanel(
                        entry = activeBigBang,
                        onPasteSelected = { selectedText ->
                            onPasteText(selectedText)
                            bigBangEntry = null
                        },
                        onBack = { bigBangEntry = null }
                    )
                }

                activeTab == ClipboardFilterTab.PINNED -> {
                    if (activePhrases.isEmpty()) {
                        ClipboardEmptyOrDisabledCard(
                            title = tr("暂无常用语", "No Common Phrases", "暫無常用語"),
                            subtitle = tr(
                                "点击任意剪贴板卡片的图钉即可存入常用语，或点「+ 新建」添加邮箱、地址、`/xx` 快捷码与语音口令",
                                "Tap the pin icon on any clip to save here, or tap '+ New' to add phrases, `/xx` codes & voice triggers",
                                "點擊任意剪貼簿卡片的圖釘即可存入常用語，或點「+ 新增」設定信箱、地址、`/xx` 快捷碼與語音口令"
                            ),
                            primaryActionLabel = if (selectedEditorText.isNotBlank()) {
                                tr("📌 将当前选中文字存为常用语", "📌 Save Selection as Phrase", "📌 將目前選取文字存為常用語")
                            } else {
                                tr("+ 新建常用语", "+ New Phrase", "+ 新增常用語")
                            },
                            onPrimaryAction = if (selectedEditorText.isNotBlank()) {
                                onSaveSelectionToClipboard
                            } else {
                                { onAction(ImeUiAction.OpenPhraseEditorInApp(ClipboardAndPhrasesNavigator.EDIT_ID_NEW)) }
                            }
                        )
                    } else {
                        val nowMs = remember(activePhrases, isVisible) { System.currentTimeMillis() }
                        val canReorder = activePhrases.size > 1
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            itemsIndexed(
                                items = activePhrases,
                                key = { _, p -> "phrase_${p.id}" }
                            ) { idx, phrase ->
                                val normCode = remember(phrase.flypyCode) {
                                    SnippetMatcher.normalizeFlypyCode(phrase.flypyCode)
                                }
                                val titleClean = phrase.title.trim().takeIf { it.isNotEmpty() && it != phrase.content.trim() }
                                val phraseMetaBadge = remember(normCode, titleClean) {
                                    when {
                                        normCode.isNotEmpty() && titleClean != null -> "$normCode · ${titleClean.take(5)}"
                                        normCode.isNotEmpty() -> normCode
                                        titleClean != null -> "📌 ${titleClean.take(7)}"
                                        else -> "📌 常用"
                                    }
                                }
                                val syntheticClip = remember(phrase.id, phrase.content) {
                                    ClipboardEntry(
                                        id = phrase.id,
                                        text = phrase.content,
                                        timestamp = nowMs,
                                        isPinned = true
                                    )
                                }
                                ClipboardItemCard(
                                    entry = syntheticClip,
                                    nowMs = nowMs,
                                    onPasteFull = { onPasteText(phrase.content) },
                                    onPasteExtracted = { token -> onPasteText(token) },
                                    onOpenBigBang = { bigBangEntry = syntheticClip },
                                    onTogglePin = null,
                                    onEditPhrase = { onAction(ImeUiAction.OpenPhraseEditorInApp(phrase.id)) },
                                    phraseBadgeLabel = phraseMetaBadge,
                                    onDelete = { onAction(ImeUiAction.DeleteCommonPhrase(phrase.id)) },
                                    onMoveEarlier = if (canReorder && idx > 0) {
                                        { onAction(ImeUiAction.MoveCommonPhrase(phrase.id, -1)) }
                                    } else null,
                                    onMoveLater = if (canReorder && idx < activePhrases.lastIndex) {
                                        { onAction(ImeUiAction.MoveCommonPhrase(phrase.id, 1)) }
                                    } else null
                                )
                            }
                        }
                    }
                }

                !clipboardEnabled -> {
                    ClipboardEmptyOrDisabledCard(
                        title = tr("剪贴板历史记录已暂停", "Clipboard History Paused", "剪貼簿歷史紀錄已暫停"),
                        subtitle = tr(
                            "开启后自动收纳复制的文本、短信验证码与链接，100% 仅保存在本机沙盒",
                            "Automatically saves copied text, OTPs, and links locally in your private sandbox",
                            "開啟後自動收納複製的文字、驗證碼與連結，100% 僅儲存在本機沙盒"
                        ),
                        primaryActionLabel = tr("开启剪贴板记录", "Enable Clipboard", "開啟剪貼簿紀錄"),
                        onPrimaryAction = onEnableClipboard
                    )
                }

                filteredItems.isEmpty() -> {
                    val (emptyTitle, emptySub) = when (activeTab) {
                        ClipboardFilterTab.ALL -> {
                            tr("剪贴板暂无记录", "Clipboard is Empty", "剪貼簿暫無紀錄") to tr(
                                "复制任意文字、验证码或网址会自动出现在这里；也可点右上角设置添加置顶常用语",
                                "Copied text, codes, and URLs will appear here automatically, or tap Settings to add snippets",
                                "複製任意文字、驗證碼或網址會自動出現在這裡；也可點右上角設定新增置頂常用語"
                            )
                        }
                        ClipboardFilterTab.PINNED -> {
                            tr("暂无置顶常用语", "No Pinned Snippets", "暫無置頂常用語") to tr(
                                "点击任意卡片右上角图钉即可固定（清空时永不丢失），或点设置添加地址/邮箱/常用回复",
                                "Tap the pin icon on any clip to keep it permanently, or add snippets in Settings",
                                "點擊任意卡片右上角圖釘即可固定（清空時永不遺失），或點設定新增地址/信箱/常用回覆"
                            )
                        }
                        ClipboardFilterTab.SMART -> {
                            tr("暂无智能提取内容", "No Smart Extractions", "暫無智慧擷取內容") to tr(
                                "复制含验证码、快递取件码、运单号、网址或手机号的消息时，将自动提取一键填入胶囊",
                                "Verification codes, pickup codes, tracking numbers, URLs, and phone numbers are extracted automatically",
                                "複製含驗證碼、取件碼、快遞單號、網址或手機號的訊息時，將自動擷取一鍵填入膠囊"
                            )
                        }
                    }
                    ClipboardEmptyOrDisabledCard(
                        title = emptyTitle,
                        subtitle = emptySub,
                        primaryActionLabel = if (selectedEditorText.isNotBlank()) {
                            tr("📌 将当前选中文字存为常用语", "📌 Pin Current Selection", "📌 將目前選取文字存為常用語")
                        } else {
                            tr("+ 添加常用短语", "+ Add Snippet", "+ 新增常用短語")
                        },
                        onPrimaryAction = if (selectedEditorText.isNotBlank()) {
                            onSaveSelectionToClipboard
                        } else {
                            onOpenClipboardSettings
                        }
                    )
                }

                else -> {
                    val nowMs = remember(filteredItems, isVisible) { System.currentTimeMillis() }
                    val canReorderPinned = activeTab == ClipboardFilterTab.PINNED && filteredItems.size > 1
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        itemsIndexed(
                            items = filteredItems,
                            key = { _, item -> item.id }
                        ) { idx, entry ->
                            ClipboardItemCard(
                                entry = entry,
                                nowMs = nowMs,
                                onPasteFull = { onPasteText(entry.text) },
                                onPasteExtracted = { token -> onPasteText(token) },
                                onOpenBigBang = { bigBangEntry = entry },
                                onTogglePin = { onTogglePin(entry.id) },
                                onDelete = { onDeleteItem(entry.id) },
                                onMoveEarlier = if (canReorderPinned && idx > 0) {
                                    { onAction(ImeUiAction.MovePinnedClipboardItem(entry.id, -1)) }
                                } else null,
                                onMoveLater = if (canReorderPinned && idx < filteredItems.lastIndex) {
                                    { onAction(ImeUiAction.MovePinnedClipboardItem(entry.id, 1)) }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        // 3. Bottom Quick Punctuation & Utility Bar (30.dp): Scrollable + Slide-Selectable Symbols | Customize | Space | Repeating Backspace
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .zIndex(5f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (bigBangEntry != null) {
                Text(
                    text = tr("点选词块组合 · 点「粘贴已选」上屏", "Tap tokens to combine · Tap Paste Selected", "點選詞塊組合 · 點「貼上已選」上屏"),
                    color = palette.keyTextMuted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                ClipboardScrollableSlideSymbolStrip(
                    symbols = effectiveSymbols,
                    onCommitSymbol = onPasteText,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )

                val customizeTint = if (isCustomizingSymbols) {
                    if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                } else {
                    palette.keyTextMuted
                }
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isCustomizingSymbols) TypeFreeEmerald.copy(alpha = 0.18f) else palette.keyCapSecondaryBg
                        )
                        .border(
                            0.8.dp,
                            if (isCustomizingSymbols) TypeFreeEmerald.copy(alpha = 0.6f) else palette.keyBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable {
                            bigBangEntry = null
                            isCustomizingSymbols = !isCustomizingSymbols
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.Tune,
                        contentDescription = tr("自定义底部符号", "Customize Symbols", "自訂底部符號"),
                        tint = customizeTint,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .width(52.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.keyCapBg)
                    .border(0.8.dp, palette.keyBorder, RoundedCornerShape(8.dp))
                    .clickable(onClick = onInsertSpace),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tr("空格", "Space", "空白鍵"),
                    color = palette.keyTextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            ClipboardRepeatingBackspaceKey(
                onBackspace = onBackspace
            )
        }
    }
}

private class SymbolStripLayoutCache {
    var stripLeftInWindowPx: Float = 0f
    var stripWidthPx: Int = 0
    val cellCenterInWindowPx: HashMap<Int, Float> = HashMap(24)
}

@Composable
private fun ClipboardScrollableSlideSymbolStrip(
    symbols: List<String>,
    onCommitSymbol: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val density = LocalDensity.current
    val hostView = LocalView.current
    val scrollState = rememberScrollState()
    val latestSymbols by rememberUpdatedState(symbols)
    val latestCommit by rememberUpdatedState(onCommitSymbol)

    // Non-snapshot layout cache so onGloballyPositioned during frame 1 never triggers
    // a redundant frame-2 recomposition/relayout across all symbol cells.
    val layoutCache = remember { SymbolStripLayoutCache() }
    var slideSelectedIndex by remember { mutableStateOf<Int?>(null) }
    var slidePreviewCenterXPx by remember { mutableFloatStateOf(0f) }

    fun resolveNearestSymbolIndex(fingerWindowXPx: Float): Int {
        val count = latestSymbols.size
        if (count <= 0) return -1
        var bestIdx = 0
        var bestDist = Float.MAX_VALUE
        for (i in 0 until count) {
            val cx = layoutCache.cellCenterInWindowPx[i] ?: continue
            val dist = abs(fingerWindowXPx - cx)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
            }
        }
        return bestIdx
    }

    val edgeZonePx = with(density) { 22.dp.toPx() }
    val edgeStepPx = with(density) { 8.dp.toPx() }
    val previewWidthPx = with(density) { 40.dp.roundToPx() }
    val previewOffsetY = with(density) { (-38).dp.roundToPx() }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                layoutCache.stripLeftInWindowPx = coords.positionInWindow().x
                layoutCache.stripWidthPx = coords.size.width
            }
            .pointerInput(symbols) {
                val slop = viewConfiguration.touchSlop
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val startPos = down.position
                        var movedBeforeHold = false
                        var releasedBeforeHold = false

                        val holdOutcome = withTimeoutOrNull(170L) {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val chg = ev.changes.firstOrNull { it.id == down.id }
                                if (chg == null || !chg.pressed) {
                                    releasedBeforeHold = true
                                    break
                                }
                                if (abs(chg.position.x - startPos.x) > slop || abs(chg.position.y - startPos.y) > slop) {
                                    movedBeforeHold = true
                                    break
                                }
                            }
                        }

                        // Quick tap or quick horizontal flick: let normal clickable / horizontalScroll handle it
                        if (holdOutcome != null || releasedBeforeHold || movedBeforeHold || latestSymbols.isEmpty()) {
                            return@awaitEachGesture
                        }

                        // Hold >= 170ms -> Enter Slide-Select scrub mode!
                        var fingerLocalX = startPos.x
                        var activeIdx = resolveNearestSymbolIndex(layoutCache.stripLeftInWindowPx + fingerLocalX)
                        if (activeIdx < 0) return@awaitEachGesture
                        slideSelectedIndex = activeIdx
                        slidePreviewCenterXPx = (layoutCache.cellCenterInWindowPx[activeIdx] ?: (layoutCache.stripLeftInWindowPx + fingerLocalX)) - layoutCache.stripLeftInWindowPx
                        runCatching { hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

                        val autoScrollJob = launch {
                            while (isActive) {
                                val w = layoutCache.stripWidthPx
                                if (w > 0) {
                                    val delta = when {
                                        fingerLocalX < edgeZonePx && scrollState.value > 0 -> -edgeStepPx
                                        fingerLocalX > w - edgeZonePx && scrollState.value < scrollState.maxValue -> edgeStepPx
                                        else -> 0f
                                    }
                                    if (delta != 0f) {
                                        scrollState.scrollBy(delta)
                                        val nextIdx = resolveNearestSymbolIndex(layoutCache.stripLeftInWindowPx + fingerLocalX)
                                        if (nextIdx >= 0 && nextIdx != activeIdx) {
                                            activeIdx = nextIdx
                                            slideSelectedIndex = nextIdx
                                            runCatching { hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                                        }
                                        slidePreviewCenterXPx = (layoutCache.cellCenterInWindowPx[activeIdx] ?: (layoutCache.stripLeftInWindowPx + fingerLocalX)) - layoutCache.stripLeftInWindowPx
                                    }
                                }
                                delay(24L)
                            }
                        }

                        var cancelled = false
                        try {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val chg = ev.changes.firstOrNull { it.id == down.id } ?: break
                                chg.consume()
                                if (!chg.pressed) {
                                    break
                                }
                                fingerLocalX = chg.position.x
                                if (abs(chg.position.y - startPos.y) > with(density) { 64.dp.toPx() }) {
                                    cancelled = true
                                } else {
                                    cancelled = false
                                    val nextIdx = resolveNearestSymbolIndex(layoutCache.stripLeftInWindowPx + fingerLocalX)
                                    if (nextIdx >= 0 && nextIdx != activeIdx) {
                                        activeIdx = nextIdx
                                        slideSelectedIndex = nextIdx
                                        runCatching { hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                                    }
                                    slidePreviewCenterXPx = (layoutCache.cellCenterInWindowPx[activeIdx] ?: (layoutCache.stripLeftInWindowPx + fingerLocalX)) - layoutCache.stripLeftInWindowPx
                                }
                            }
                        } finally {
                            autoScrollJob.cancel()
                            val finalIdx = slideSelectedIndex
                            slideSelectedIndex = null
                            if (!cancelled && finalIdx != null && finalIdx in latestSymbols.indices) {
                                latestCommit(latestSymbols[finalIdx])
                            }
                        }
                    }
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(scrollState),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            symbols.forEachIndexed { idx, sym ->
                val isSlideActive = slideSelectedIndex == idx
                val label = ClipboardBottomSymbols.displayLabel(sym)
                Box(
                    modifier = Modifier
                        .widthIn(min = 32.dp)
                        .fillMaxHeight()
                        .onGloballyPositioned { coords ->
                            layoutCache.cellCenterInWindowPx[idx] = coords.positionInWindow().x + coords.size.width / 2f
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSlideActive) TypeFreeEmerald else palette.keyCapBg)
                        .border(
                            0.8.dp,
                            if (isSlideActive) TypeFreeEmerald else palette.keyBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { onCommitSymbol(sym) }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (isSlideActive) Color.White else palette.keyTextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }

        val activeSlideIdx = slideSelectedIndex
        if (activeSlideIdx != null && activeSlideIdx in symbols.indices) {
            val previewLabel = ClipboardBottomSymbols.displayLabel(symbols[activeSlideIdx])
            val clampedLeftPx = (slidePreviewCenterXPx.roundToInt() - previewWidthPx / 2)
                .coerceIn(0, (layoutCache.stripWidthPx - previewWidthPx).coerceAtLeast(0))
            Box(
                modifier = Modifier
                    .offset { IntOffset(clampedLeftPx, previewOffsetY) }
                    .widthIn(min = 40.dp)
                    .height(34.dp)
                    .shadow(4.dp, RoundedCornerShape(10.dp))
                    .clip(RoundedCornerShape(10.dp))
                    .background(TypeFreeEmerald)
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = previewLabel,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipboardSymbolCustomizerSubPanel(
    symbols: List<String>,
    onUpdateSymbols: (List<String>) -> Unit,
    onDone: () -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    var selectedIdx by remember(symbols.size) {
        mutableStateOf<Int?>(null)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.keyCapBg)
            .border(1.dp, palette.keyBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = tr("当前符号（点击选中可前移/后移/删除，底部栏支持左右滑动与长按滑选）", "Active symbols (tap to reorder/remove; bottom bar supports scroll & hold-slide)", "目前符號（點擊選取可前移/後移/刪除，底欄支援滑動與長按滑選）"),
                color = palette.keyTextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                symbols.forEachIndexed { idx, sym ->
                    val isSel = selectedIdx == idx
                    val label = ClipboardBottomSymbols.displayLabel(sym)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSel) TypeFreeEmerald else palette.cardElevatedBg)
                            .border(1.dp, if (isSel) TypeFreeEmerald else palette.keyBorder, RoundedCornerShape(8.dp))
                            .clickable { selectedIdx = if (isSel) null else idx }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (isSel) Color.White else palette.keyTextPrimary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            val curSel = selectedIdx
            if (curSel != null && curSel in symbols.indices) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.cardElevatedBg)
                            .border(1.dp, palette.keyBorder, RoundedCornerShape(8.dp))
                            .clickable(enabled = curSel > 0) {
                                val next = symbols.toMutableList()
                                val item = next.removeAt(curSel)
                                next.add(curSel - 1, item)
                                selectedIdx = curSel - 1
                                onUpdateSymbols(next)
                            }
                            .padding(horizontal = 8.dp, vertical = 3.5.dp)
                    ) {
                        Text(
                            text = tr("← 前移", "← Earlier", "← 前移"),
                            color = if (curSel > 0) palette.keyTextPrimary else palette.keyTextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.cardElevatedBg)
                            .border(1.dp, palette.keyBorder, RoundedCornerShape(8.dp))
                            .clickable(enabled = curSel < symbols.lastIndex) {
                                val next = symbols.toMutableList()
                                val item = next.removeAt(curSel)
                                next.add(curSel + 1, item)
                                selectedIdx = curSel + 1
                                onUpdateSymbols(next)
                            }
                            .padding(horizontal = 8.dp, vertical = 3.5.dp)
                    ) {
                        Text(
                            text = tr("后移 →", "Later →", "後移 →"),
                            color = if (curSel < symbols.lastIndex) palette.keyTextPrimary else palette.keyTextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (symbols.size > 1) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(TypeFreeRose.copy(alpha = 0.15f))
                                .border(1.dp, TypeFreeRose.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .clickable {
                                    val next = symbols.filterIndexed { i, _ -> i != curSel }
                                    selectedIdx = null
                                    onUpdateSymbols(next)
                                }
                                .padding(horizontal = 8.dp, vertical = 3.5.dp)
                        ) {
                            Text(
                                text = tr("✕ 移除", "✕ Remove", "✕ 移除"),
                                color = TypeFreeRose,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Text(
                text = tr("点选下方常用符号快速增删（更多任意字符可在剪贴板设置中输入）", "Tap candidate symbols below to toggle (custom strings editable in Settings)", "點選下方常用符號快速增刪（更多自訂字元可在剪貼簿設定中輸入）"),
                color = palette.keyTextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                val emeraldText = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                ClipboardBottomSymbols.PRESET_PALETTE.forEach { candidate ->
                    val active = candidate in symbols
                    val label = if (candidate == "\n") tr("↵ 换行", "↵ Enter", "↵ 換行") else ClipboardBottomSymbols.displayLabel(candidate)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) TypeFreeEmerald.copy(alpha = 0.16f) else palette.cardElevatedBg)
                            .border(
                                1.dp,
                                if (active) TypeFreeEmerald.copy(alpha = 0.55f) else palette.keyBorder,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                if (active) {
                                    if (symbols.size > 1) {
                                        selectedIdx = null
                                        onUpdateSymbols(symbols.filterNot { it == candidate })
                                    }
                                } else if (symbols.size < ClipboardBottomSymbols.MAX_SYMBOLS) {
                                    onUpdateSymbols(symbols + candidate)
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (active) emeraldText else palette.keyTextPrimary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.cardElevatedBg)
                    .border(1.dp, palette.keyBorder, RoundedCornerShape(8.dp))
                    .clickable {
                        selectedIdx = null
                        onUpdateSymbols(ClipboardBottomSymbols.DEFAULT_SYMBOLS)
                    }
                    .padding(horizontal = 9.dp, vertical = 4.5.dp)
            ) {
                Text(
                    text = tr("恢复默认", "Reset Default", "恢復預設"),
                    color = palette.keyTextMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(TypeFreeEmerald)
                    .clickable(onClick = onDone)
                    .padding(horizontal = 14.dp, vertical = 5.dp)
            ) {
                Text(
                    text = tr("✓ 完成", "✓ Done", "✓ 完成"),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

internal fun resolveBigBangTokenAtPoint(
    x: Float,
    y: Float,
    tokenBounds: Map<Int, Rect>,
    gapSlopPx: Float
): Int? {
    if (tokenBounds.isEmpty()) return null
    val slop = gapSlopPx.coerceAtLeast(0f)

    // 1. Direct or slop-inflated rect hit (exact interior hit has distSq == 0f)
    var bestInflatedIndex: Int? = null
    var bestInflatedDistSq = Float.MAX_VALUE
    var bestCenterDistSq = Float.MAX_VALUE
    for ((index, rect) in tokenBounds) {
        val dx = when {
            x < rect.left -> rect.left - x
            x > rect.right -> x - rect.right
            else -> 0f
        }
        val dy = when {
            y < rect.top -> rect.top - y
            y > rect.bottom -> y - rect.bottom
            else -> 0f
        }
        if (dx <= slop && dy <= slop) {
            val distSq = dx * dx + dy * dy
            val cx = (rect.left + rect.right) * 0.5f
            val cy = (rect.top + rect.bottom) * 0.5f
            val centerDistSq = (x - cx) * (x - cx) + (y - cy) * (y - cy)
            if (distSq < bestInflatedDistSq || (distSq == bestInflatedDistSq && centerDistSq < bestCenterDistSq)) {
                bestInflatedDistSq = distSq
                bestCenterDistSq = centerDistSq
                bestInflatedIndex = index
            }
        }
    }
    if (bestInflatedIndex != null) return bestInflatedIndex

    // 2. Same-row horizontal gap snap (prevents drops while scrubbing across 5dp chip spacing)
    var rowMinLeft = Float.MAX_VALUE
    var rowMaxRight = -Float.MAX_VALUE
    var bestRowIndex: Int? = null
    var bestRowDx = Float.MAX_VALUE
    var bestRowDy = Float.MAX_VALUE
    for ((index, rect) in tokenBounds) {
        if (y in (rect.top - slop)..(rect.bottom + slop)) {
            if (rect.left < rowMinLeft) rowMinLeft = rect.left
            if (rect.right > rowMaxRight) rowMaxRight = rect.right
            val dx = when {
                x < rect.left -> rect.left - x
                x > rect.right -> x - rect.right
                else -> 0f
            }
            val dy = abs(y - (rect.top + rect.bottom) * 0.5f)
            if (dx < bestRowDx || (dx == bestRowDx && dy < bestRowDy)) {
                bestRowDx = dx
                bestRowDy = dy
                bestRowIndex = index
            }
        }
    }
    if (bestRowIndex != null && x in (rowMinLeft - slop)..(rowMaxRight + slop)) {
        return bestRowIndex
    }
    return null
}

internal fun applyBigBangDragRangeSelection(
    baseline: Set<Int>,
    anchorIndex: Int,
    currentIndex: Int,
    selectMode: Boolean
): Set<Int> {
    val start = minOf(anchorIndex, currentIndex)
    val end = maxOf(anchorIndex, currentIndex)
    val updated = baseline.toMutableSet()
    if (selectMode) {
        for (idx in start..end) {
            updated.add(idx)
        }
    } else {
        for (idx in start..end) {
            updated.remove(idx)
        }
    }
    return updated
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipboardBigBangSubPanel(
    entry: ClipboardEntry,
    onPasteSelected: (String) -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val tokens = remember(entry.text) {
        ClipboardBigBangTokenizer.tokenize(entry.text)
    }
    var selectedIndices by remember(entry.id) {
        // Pre-select entity tokens if any, otherwise empty so user can tap freely
        val entityIdx = tokens.filter { it.isEntity }.map { it.index }.toSet()
        mutableStateOf(entityIdx)
    }
    val latestSelectedIndices by rememberUpdatedState(selectedIndices)
    val tokenBounds = remember(entry.id, tokens) { LinkedHashMap<Int, Rect>() }
    val gapSlopPx = with(density) { 4.dp.toPx() }
    val assembledPreview = remember(tokens, selectedIndices) {
        ClipboardBigBangTokenizer.joinSelectedTokens(tokens, selectedIndices)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.keyCapBg)
            .border(1.dp, palette.keyBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Scrollable FlowRow of clickable & drag-selectable word/entity tokens
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(entry.id, tokens, gapSlopPx) {
                        val slop = viewConfiguration.touchSlop
                        val holdDragThresholdPx = (slop * 0.35f).coerceIn(2f, (slop * 0.6f).coerceAtLeast(2f))
                        val holdDurationMs = 260L
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial
                            )
                            val anchorIndex = resolveBigBangTokenAtPoint(
                                x = down.position.x,
                                y = down.position.y,
                                tokenBounds = tokenBounds,
                                gapSlopPx = gapSlopPx
                            ) ?: return@awaitEachGesture

                            val startPos = down.position
                            var latestPos = startPos
                            var dragStarted = false
                            var abortedToScroll = false
                            var releasedEarly = false

                            // Phase 1: Horizontal drag enters range-select immediately; vertical drag yields to verticalScroll
                            val earlyOutcome = withTimeoutOrNull(holdDurationMs) {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val chg = ev.changes.firstOrNull { it.id == down.id }
                                    if (chg == null || !chg.pressed) {
                                        releasedEarly = true
                                        return@withTimeoutOrNull Unit
                                    }
                                    latestPos = chg.position
                                    val absDx = abs(latestPos.x - startPos.x)
                                    val absDy = abs(latestPos.y - startPos.y)
                                    if (absDx > slop && absDx > absDy * 1.1f) {
                                        dragStarted = true
                                        chg.consume()
                                        return@withTimeoutOrNull Unit
                                    }
                                    if (absDy > slop) {
                                        abortedToScroll = true
                                        return@withTimeoutOrNull Unit
                                    }
                                }
                            }

                            if (releasedEarly || abortedToScroll) {
                                return@awaitEachGesture
                            }

                            // Phase 2: Held >= 260ms stably (drift <= slop/2) -> any directional move enters cross-row range-select
                            if (!dragStarted && earlyOutcome == null) {
                                val holdDriftX = abs(latestPos.x - startPos.x)
                                val holdDriftY = abs(latestPos.y - startPos.y)
                                if (holdDriftX > slop * 0.5f || holdDriftY > slop * 0.5f) {
                                    // User was already drifting (e.g. slow vertical scroll) -> yield to verticalScroll
                                    return@awaitEachGesture
                                }
                                val holdAnchorPos = latestPos
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val chg = ev.changes.firstOrNull { it.id == down.id }
                                    if (chg == null || !chg.pressed) {
                                        // Slow tap without moving: let Box.clickable toggle the single token
                                        return@awaitEachGesture
                                    }
                                    latestPos = chg.position
                                    val movedFromHold =
                                        abs(latestPos.x - holdAnchorPos.x) > holdDragThresholdPx ||
                                            abs(latestPos.y - holdAnchorPos.y) > holdDragThresholdPx
                                    val movedFromStart =
                                        abs(latestPos.x - startPos.x) > holdDragThresholdPx ||
                                            abs(latestPos.y - startPos.y) > holdDragThresholdPx
                                    if (movedFromHold || movedFromStart) {
                                        dragStarted = true
                                        chg.consume()
                                        break
                                    }
                                }
                            }

                            if (!dragStarted) return@awaitEachGesture

                            // Phase 3: Active drag range select / erase with live retraction
                            val baseline = latestSelectedIndices
                            val selectMode = !baseline.contains(anchorIndex)
                            var lastHitIndex = resolveBigBangTokenAtPoint(
                                x = latestPos.x,
                                y = latestPos.y,
                                tokenBounds = tokenBounds,
                                gapSlopPx = gapSlopPx
                            ) ?: anchorIndex
                            selectedIndices = applyBigBangDragRangeSelection(
                                baseline = baseline,
                                anchorIndex = anchorIndex,
                                currentIndex = lastHitIndex,
                                selectMode = selectMode
                            )
                            runCatching {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }

                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val chg = ev.changes.firstOrNull { it.id == down.id } ?: break
                                chg.consume()
                                if (!chg.pressed) {
                                    break
                                }
                                val hitIndex = resolveBigBangTokenAtPoint(
                                    x = chg.position.x,
                                    y = chg.position.y,
                                    tokenBounds = tokenBounds,
                                    gapSlopPx = gapSlopPx
                                )
                                if (hitIndex != null && hitIndex != lastHitIndex) {
                                    lastHitIndex = hitIndex
                                    selectedIndices = applyBigBangDragRangeSelection(
                                        baseline = baseline,
                                        anchorIndex = anchorIndex,
                                        currentIndex = hitIndex,
                                        selectMode = selectMode
                                    )
                                    runCatching {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                tokens.forEach { token ->
                    val isSelected = selectedIndices.contains(token.index)
                    val chipBg = when {
                        isSelected -> TypeFreeEmerald
                        token.isEntity -> TypeFreeEmerald.copy(alpha = 0.12f)
                        token.isPunctuation -> palette.keyboardCanvas.copy(alpha = 0.6f)
                        else -> palette.cardElevatedBg
                    }
                    val chipBorder = when {
                        isSelected -> TypeFreeEmerald
                        token.isEntity -> TypeFreeEmerald.copy(alpha = 0.45f)
                        else -> palette.keyBorder
                    }
                    val chipTextColor = when {
                        isSelected -> Color.White
                        token.isEntity -> if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                        token.isPunctuation -> palette.keyTextMuted
                        else -> palette.keyTextPrimary
                    }
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                tokenBounds[token.index] = coords.boundsInParent()
                            }
                            .clip(RoundedCornerShape(8.dp))
                            .background(chipBg)
                            .border(1.dp, chipBorder, RoundedCornerShape(8.dp))
                            .clickable {
                                selectedIndices = if (isSelected) {
                                    selectedIndices - token.index
                                } else {
                                    selectedIndices + token.index
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = token.text,
                            color = chipTextColor,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected || token.isEntity) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        // Bottom Action Strip: Quick Select Controls + Paste Selected
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.cardElevatedBg)
                        .border(1.dp, palette.keyBorder, RoundedCornerShape(8.dp))
                        .clickable {
                            selectedIndices = tokens.map { it.index }.toSet()
                        }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tr("全选", "All", "全選"),
                        color = palette.keyTextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.cardElevatedBg)
                        .border(1.dp, palette.keyBorder, RoundedCornerShape(8.dp))
                        .clickable {
                            selectedIndices = tokens.filter { !it.isPunctuation }.map { it.index }.toSet()
                        }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tr("去标点", "No Punct", "去標點"),
                        color = palette.keyTextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.cardElevatedBg)
                        .border(1.dp, palette.keyBorder, RoundedCornerShape(8.dp))
                        .clickable { selectedIndices = emptySet() }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tr("清空", "Clear", "清空"),
                        color = palette.keyTextMuted,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (assembledPreview.isNotBlank()) TypeFreeEmerald else palette.cardElevatedBg
                        )
                        .clickable(enabled = assembledPreview.isNotBlank()) {
                            onPasteSelected(assembledPreview)
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (assembledPreview.isNotBlank()) {
                            tr("✓ 粘贴已选 (${selectedIndices.size})", "✓ Paste (${selectedIndices.size})", "✓ 貼上已選 (${selectedIndices.size})")
                        } else {
                            tr("点选或滑动连选词块", "Tap or drag tokens", "點選或滑動連選詞塊")
                        },
                        color = if (assembledPreview.isNotBlank()) Color.White else palette.keyTextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ClipboardFilterPill(
    label: String,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(13.dp))
            .background(if (selected) palette.capsuleSelectedBg else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (selected) palette.keyTextPrimary else palette.keyTextMuted,
                modifier = Modifier.size(10.dp)
            )
        }
        Text(
            text = label,
            color = if (selected) palette.keyTextPrimary else palette.keyTextMuted,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun ClipboardItemCard(
    entry: ClipboardEntry,
    nowMs: Long,
    onPasteFull: () -> Unit,
    onPasteExtracted: (String) -> Unit,
    onOpenBigBang: () -> Unit,
    onTogglePin: (() -> Unit)?,
    onDelete: () -> Unit,
    onMoveEarlier: (() -> Unit)? = null,
    onMoveLater: (() -> Unit)? = null,
    onEditPhrase: (() -> Unit)? = null,
    phraseBadgeLabel: String? = null
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val appLang = LocalAppLanguage.current

    val allExtractions = remember(entry.text, appLang) {
        ClipboardSmartExtractor.extractAll(entry.text, appLang)
    }
    val smartChips = remember(entry.text, allExtractions) {
        if (allExtractions.isEmpty()) emptyList()
        else {
            val trimmedText = entry.text.trim()
            allExtractions.filter { it.extractedValue != trimmedText }
        }
    }
    val primarySmart = allExtractions.firstOrNull()
    val showSeparateSmartChip = smartChips.isNotEmpty()
    val displayTime = remember(entry.timestamp, nowMs, appLang) {
        ClipboardSmartExtractor.formatRelativeTime(entry.timestamp, nowMs, appLang)
    }
    val normalizedBody = remember(entry.text) {
        ClipboardSmartExtractor.formatCardBodyPreview(entry.text)
    }

    val cardBorderColor = when {
        entry.isPinned -> TypeFreeAmber.copy(alpha = if (palette.isDark) 0.55f else 0.65f)
        else -> palette.keyBorder
    }
    val cardBgColor = when {
        entry.isPinned && palette.isDark -> Color(0xFF282621)
        entry.isPinned && !palette.isDark -> Color(0xFFFFFCF5)
        else -> palette.keyCapBg
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cardBgColor)
            .border(1.dp, cardBorderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onPasteFull)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Card Meta & Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (phraseBadgeLabel != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(TypeFreeEmerald.copy(alpha = 0.15f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = phraseBadgeLabel,
                            color = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    if (!entry.isPinned && primarySmart != null && !showSeparateSmartChip) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(TypeFreeEmerald.copy(alpha = 0.15f))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = primarySmart.kind.localizedBadgePrefix(appLang),
                                color = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        text = displayTime,
                        color = palette.keyTextMuted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val isReorderCard = onMoveEarlier != null || onMoveLater != null
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (onMoveEarlier != null) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(palette.cardElevatedBg)
                            .clickable(onClick = onMoveEarlier),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "◀", color = palette.keyTextMuted, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (onMoveLater != null) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(palette.cardElevatedBg)
                            .clickable(onClick = onMoveLater),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "▶", color = palette.keyTextMuted, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // BigBang Word Splitter Trigger (compact icon-only when reorder arrows are shown)
                if (isReorderCard) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(palette.cardElevatedBg)
                            .clickable(onClick = onOpenBigBang),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TypeFreeIcons.SplitWord,
                            contentDescription = "拆词",
                            tint = palette.keyTextMuted,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.cardElevatedBg)
                            .clickable(onClick = onOpenBigBang)
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = TypeFreeIcons.SplitWord,
                            contentDescription = tr("拆词", "Split", "拆詞"),
                            tint = palette.keyTextMuted,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = tr("拆词", "Split", "拆詞"),
                            color = palette.keyTextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                if (onEditPhrase != null) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(palette.cardElevatedBg)
                            .clickable(onClick = onEditPhrase),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "✎",
                            color = palette.keyTextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (onTogglePin != null) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                if (entry.isPinned) TypeFreeAmber.copy(alpha = 0.18f) else Color.Transparent
                            )
                            .clickable(onClick = onTogglePin),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TypeFreeIcons.Pin,
                            contentDescription = if (entry.isPinned) "移出常用语" else "存入常用语",
                            tint = if (entry.isPinned) TypeFreeAmber else palette.keyTextMuted,
                            modifier = Modifier.size(12.5.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDelete),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.Close,
                        contentDescription = "删除此条",
                        tint = palette.keyTextMuted.copy(alpha = 0.8f),
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }

        // Card Text Preview
        Text(
            text = normalizedBody,
            color = palette.keyTextPrimary,
            fontSize = 12.5.sp,
            lineHeight = 16.5.sp,
            fontWeight = FontWeight.Normal,
            maxLines = if (showSeparateSmartChip) 2 else 3,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )

        // Multi-Entity Smart Extraction Chips (Pickup Code / Tracking / OTP / URL / Phone / Address)
        if (showSeparateSmartChip) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                smartChips.forEach { smart ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(TypeFreeEmerald.copy(alpha = 0.14f))
                            .border(1.dp, TypeFreeEmerald.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .clickable { onPasteExtracted(smart.extractedValue) }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = smart.chipLabel,
                            color = if (palette.isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardEmptyOrDisabledCard(
    title: String,
    subtitle: String,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.keyCapBg)
            .border(1.dp, palette.keyBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = TypeFreeIcons.Clipboard,
            contentDescription = null,
            tint = palette.keyTextMuted,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = title,
            color = palette.keyTextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = subtitle,
            color = palette.keyTextMuted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .height(30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(palette.primaryMicSolid)
                .clickable(onClick = onPrimaryAction)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = primaryActionLabel,
                color = palette.onPrimaryMic,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ClipboardRepeatingBackspaceKey(
    onBackspace: () -> Unit
) {
    val palette = LocalTypeFreeKeyboardPalette.current
    val currentOnBackspace by rememberUpdatedState(onBackspace)
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .width(46.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(9.dp))
            .background(if (pressed) palette.capsuleSelectedBg else palette.keyCapSecondaryBg)
            .border(1.dp, palette.keyBorder, RoundedCornerShape(9.dp))
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        currentOnBackspace()
                        val repeatJob = launch {
                            delay(380L)
                            while (isActive) {
                                currentOnBackspace()
                                delay(55L)
                            }
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                            }
                        } finally {
                            repeatJob.cancel()
                            pressed = false
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = TypeFreeIcons.Backspace,
            contentDescription = "退格删除",
            tint = palette.keyTextPrimary,
            modifier = Modifier.size(16.dp)
        )
    }
}
