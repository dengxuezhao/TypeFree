package com.typefree.ime.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typefree.ime.MainActivity
import com.typefree.ime.data.AppRepository
import com.typefree.ime.data.ClipboardBottomSymbols
import com.typefree.ime.data.ClipboardEntry
import com.typefree.ime.data.DefaultPresets
import com.typefree.ime.data.HistoryRetention
import com.typefree.ime.data.SnippetEntry
import com.typefree.ime.data.SnippetMatcher
import com.typefree.ime.i18n.AppStrings
import com.typefree.ime.i18n.LocalAppLanguage
import com.typefree.ime.i18n.tr
import com.typefree.ime.ime.clipboard.ClipboardSmartExtractor
import com.typefree.ime.ime.clipboard.SmartClipKind
import com.typefree.ime.ime.engine.T9PinyinHelper
import com.typefree.ime.ui.AppDestinations
import com.typefree.ime.ui.components.TypeFreeIcons
import com.typefree.ime.ui.theme.TypeFreeAmber
import com.typefree.ime.ui.theme.TypeFreeEmerald
import com.typefree.ime.ui.theme.TypeFreeRose

private enum class ClipHistoryCategoryFilter {
    ALL,
    CODES,
    LINKS,
    CONTACTS
}

object ClipboardAndPhrasesNavigator {
    const val EDIT_ID_NEW = "__new__"

    fun openInHostApp(
        context: Context,
        editPhraseId: String? = null,
        fromBackgroundService: Boolean = false
    ) {
        runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                if (fromBackgroundService) {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                } else {
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                putExtra(AppDestinations.EXTRA_OPEN_TAB, AppDestinations.TAB_GENERAL)
                putExtra(AppDestinations.EXTRA_OPEN_CLIPBOARD_MANAGER, true)
                if (!editPhraseId.isNullOrBlank()) {
                    putExtra(AppDestinations.EXTRA_EDIT_PHRASE_ID, editPhraseId)
                }
            }
            context.startActivity(intent)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClipboardAndPhrasesScreen(
    repository: AppRepository,
    initialEditPhraseId: String? = null,
    onConsumeEditPhraseId: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val appLang = LocalAppLanguage.current
    val settings by repository.settings.collectAsState()
    val clipboardItems by repository.clipboardItems.collectAsState()
    val phrases = settings.snippets

    var activeSubTab by rememberSaveable { mutableIntStateOf(0) } // 0: 常用语, 1: 剪贴板历史, 2: 规则与清理
    var phraseQuery by rememberSaveable { mutableStateOf("") }
    var clipQuery by rememberSaveable { mutableStateOf("") }
    var clipCategory by rememberSaveable { mutableStateOf(ClipHistoryCategoryFilter.ALL) }

    var showPhraseEditor by remember { mutableStateOf(false) }
    var editingPhrase by remember { mutableStateOf<SnippetEntry?>(null) }

    var batchSelectMode by remember { mutableStateOf(false) }
    var selectedClipIds by remember { mutableStateOf(setOf<String>()) }

    LaunchedEffect(initialEditPhraseId) {
        val target = initialEditPhraseId?.trim().orEmpty()
        if (target.isNotEmpty()) {
            activeSubTab = 0
            editingPhrase = if (target == ClipboardAndPhrasesNavigator.EDIT_ID_NEW) {
                null
            } else {
                phrases.firstOrNull { it.id == target }
            }
            showPhraseEditor = true
            onConsumeEditPhraseId()
        }
    }

    val savedPhraseSet = remember(phrases) {
        phrases.map { it.content.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    val filteredPhrases = remember(phrases, phraseQuery) {
        val q = phraseQuery.trim()
        if (q.isEmpty()) {
            phrases
        } else {
            phrases.filter { p ->
                p.content.contains(q, ignoreCase = true) ||
                    p.title.contains(q, ignoreCase = true) ||
                    p.flypyCode.contains(q, ignoreCase = true) ||
                    p.voiceTriggers.contains(q, ignoreCase = true)
            }
        }
    }

    val filteredClips = remember(clipboardItems, clipQuery, clipCategory, appLang) {
        val q = clipQuery.trim()
        clipboardItems.filter { item ->
            val matchesQuery = q.isEmpty() || item.text.contains(q, ignoreCase = true)
            if (!matchesQuery) return@filter false
            when (clipCategory) {
                ClipHistoryCategoryFilter.ALL -> true
                ClipHistoryCategoryFilter.CODES -> {
                    val ex = ClipboardSmartExtractor.extractAll(item.text, appLang)
                    ex.any {
                        it.kind == SmartClipKind.OTP_CODE ||
                            it.kind == SmartClipKind.PICKUP_CODE ||
                            it.kind == SmartClipKind.TRACKING_NUMBER
                    }
                }
                ClipHistoryCategoryFilter.LINKS -> {
                    ClipboardSmartExtractor.extractAll(item.text, appLang)
                        .any { it.kind == SmartClipKind.URL }
                }
                ClipHistoryCategoryFilter.CONTACTS -> {
                    val ex = ClipboardSmartExtractor.extractAll(item.text, appLang)
                    ex.any {
                        it.kind == SmartClipKind.PHONE ||
                            it.kind == SmartClipKind.EMAIL ||
                            it.kind == SmartClipKind.ADDRESS
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Top Header Bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 1.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = tr("返回", "Back", "返回")
                            )
                        }
                        Text(
                            text = tr("剪贴板与常用语", "Clipboard & Common Phrases", "剪貼簿與常用語"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (activeSubTab == 0) {
                        Button(
                            onClick = {
                                editingPhrase = null
                                showPhraseEditor = true
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = TypeFreeEmerald)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(tr("新建常用语", "New Phrase", "新增常用語"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else if (activeSubTab == 1 && clipboardItems.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                batchSelectMode = !batchSelectMode
                                selectedClipIds = emptySet()
                            }
                        ) {
                            Text(
                                text = if (batchSelectMode) tr("完成", "Done", "完成") else tr("批量管理", "Select", "批次管理"),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // 3-Segment Tab Bar
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val tabs = listOf(
                            tr("常用语 (${phrases.size})", "Phrases (${phrases.size})", "常用語 (${phrases.size})"),
                            tr("历史 (${clipboardItems.size})", "History (${clipboardItems.size})", "歷史 (${clipboardItems.size})"),
                            tr("规则与清理", "Rules", "規則與清理")
                        )
                        tabs.forEachIndexed { idx, label ->
                            val selected = activeSubTab == idx
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable {
                                        activeSubTab = idx
                                        if (idx != 1) {
                                            batchSelectMode = false
                                            selectedClipIds = emptySet()
                                        }
                                    },
                                shape = RoundedCornerShape(9.dp),
                                color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                shadowElevation = if (selected) 1.dp else 0.dp
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        when (activeSubTab) {
            0 -> CommonPhrasesSubPage(
                phrases = filteredPhrases,
                totalCount = phrases.size,
                canReorder = phraseQuery.isBlank() && phrases.size > 1,
                searchQuery = phraseQuery,
                onSearchChange = { phraseQuery = it },
                onCreateNew = {
                    editingPhrase = null
                    showPhraseEditor = true
                },
                onLoadPresets = {
                    val existingContents = phrases.map { it.content.trim() }.toSet()
                    val defaults = DefaultPresets.defaultSnippets()
                        .filter { it.content.trim() !in existingContents }
                        .map { it.copy(enabled = true) }
                    if (defaults.isNotEmpty()) {
                        repository.updateSettings { curr -> curr.copy(snippets = curr.snippets + defaults) }
                    }
                    Toast.makeText(
                        context,
                        AppStrings.pick(appLang, "已载入示例常用语", "Sample phrases loaded", "已載入範例常用語"),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onToggleEnabled = { id, enabled ->
                    repository.updateSettings { curr ->
                        curr.copy(snippets = curr.snippets.map { if (it.id == id) it.copy(enabled = enabled) else it })
                    }
                },
                onMove = { id, delta -> repository.moveCommonPhrase(id, delta) },
                onEdit = { entry ->
                    editingPhrase = entry
                    showPhraseEditor = true
                },
                onDelete = { entry ->
                    repository.deleteCommonPhrase(entry.id)
                    Toast.makeText(
                        context,
                        AppStrings.pick(appLang, "已删除常用语", "Deleted phrase", "已刪除常用語"),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onCopy = { text ->
                    copyTextToSystemClipboard(context, text)
                    Toast.makeText(
                        context,
                        AppStrings.pick(appLang, "已复制到剪贴板", "Copied to clipboard", "已複製到剪貼簿"),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )

            1 -> ClipboardHistorySubPage(
                items = filteredClips,
                totalCount = clipboardItems.size,
                savedPhraseSet = savedPhraseSet,
                searchQuery = clipQuery,
                onSearchChange = { clipQuery = it },
                category = clipCategory,
                onCategoryChange = { clipCategory = it },
                batchSelectMode = batchSelectMode,
                selectedIds = selectedClipIds,
                onToggleSelectId = { id ->
                    selectedClipIds = if (id in selectedClipIds) selectedClipIds - id else selectedClipIds + id
                },
                onSelectAllVisible = {
                    selectedClipIds = if (selectedClipIds.size == filteredClips.size) {
                        emptySet()
                    } else {
                        filteredClips.map { it.id }.toSet()
                    }
                },
                onDeleteSelected = {
                    val count = selectedClipIds.size
                    if (count > 0) {
                        repository.deleteClipboardItems(selectedClipIds)
                        selectedClipIds = emptySet()
                        batchSelectMode = false
                        Toast.makeText(
                            context,
                            AppStrings.pick(appLang, "已删除 $count 条记录", "Deleted $count items", "已刪除 $count 筆紀錄"),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onClearAllHistory = {
                    repository.clearUnpinnedClipboardItems()
                    val remaining = repository.clipboardItems.value.map { it.id }.toSet()
                    if (remaining.isNotEmpty()) {
                        repository.deleteClipboardItems(remaining)
                    }
                    Toast.makeText(
                        context,
                        AppStrings.pick(appLang, "已清空临时剪贴板历史（常用语不受影响）", "Cleared clipboard history", "已清空臨時剪貼簿歷史"),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onToggleSaveAsPhrase = { text ->
                    val added = repository.toggleCommonPhraseFromClipboard(text)
                    Toast.makeText(
                        context,
                        if (added) {
                            AppStrings.pick(appLang, "📌 已存入常用语", "📌 Saved to Common Phrases", "📌 已存入常用語")
                        } else {
                            AppStrings.pick(appLang, "已从常用语移除", "Removed from Common Phrases", "已從常用語移除")
                        },
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onCopy = { text ->
                    copyTextToSystemClipboard(context, text)
                    Toast.makeText(
                        context,
                        AppStrings.pick(appLang, "已复制", "Copied", "已複製"),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onDeleteSingle = { id ->
                    repository.deleteClipboardItem(id)
                }
            )

            else -> ClipboardRulesSubPage(repository = repository)
        }
    }

    if (showPhraseEditor) {
        SharedSnippetEditorDialog(
            initialSnippet = editingPhrase,
            onDismiss = { showPhraseEditor = false },
            onSave = { saved ->
                repository.upsertCommonPhrase(saved)
                showPhraseEditor = false
                Toast.makeText(
                    context,
                    if (editingPhrase == null) {
                        AppStrings.pick(appLang, "✓ 已保存常用语", "✓ Phrase saved", "✓ 已儲存常用語")
                    } else {
                        AppStrings.pick(appLang, "✓ 已更新常用语", "✓ Phrase updated", "✓ 已更新常用語")
                    },
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommonPhrasesSubPage(
    phrases: List<SnippetEntry>,
    totalCount: Int,
    canReorder: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onCreateNew: () -> Unit,
    onLoadPresets: () -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onMove: (String, Int) -> Unit,
    onEdit: (SnippetEntry) -> Unit,
    onDelete: (SnippetEntry) -> Unit,
    onCopy: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "phrases_intro_and_search") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = tr(
                        "键盘剪贴板「常用」可直接点选粘贴；选填 `/xx` 快捷码后支持 26 键与九键（左侧 `/` + 数字键折算字母）展开；选填语音口令支持按住麦克风零延迟上屏。",
                        "Tap to paste in keyboard Common tab; optional `/xx` codes work on both 26-key and 9-key (`/` + T9 digits); optional voice triggers expand instantly.",
                        "鍵盤剪貼簿「常用」可直接點選貼上；選填 `/xx` 快捷碼後支援 26 鍵與九鍵（左側 `/` + 數字鍵折算字母）展開；選填語音口令支援零延遲上屏。"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp
                )

                if (totalCount > 2 || searchQuery.isNotBlank()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        placeholder = {
                            Text(
                                tr("搜索常用语正文、备注、/快捷码或语音口令…", "Search phrase text, /code, or voice trigger…", "搜尋常用語內文、/快捷碼或語音口令…"),
                                fontSize = 13.sp
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { onSearchChange("") }) {
                                    Icon(Icons.Default.Close, contentDescription = tr("清除", "Clear", "清除"), modifier = Modifier.size(18.dp))
                                }
                            }
                        } else null
                    )
                }
            }
        }

        if (phrases.isEmpty()) {
            item(key = "phrases_empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (searchQuery.isBlank()) {
                                tr("暂无常用语", "No Common Phrases Yet", "暫無常用語")
                            } else {
                                tr("未找到匹配「$searchQuery」的常用语", "No phrases matching \"$searchQuery\"", "找不到符合「$searchQuery」的常用語")
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (searchQuery.isBlank()) {
                            Text(
                                text = tr(
                                    "可将常用邮箱、收货地址、发票抬头或高频回复保存在这里，支持点选粘贴、`/xx` 缩写与语音口令。",
                                    "Save your email, shipping address, billing info, or frequent replies for 1-tap paste, `/xx` codes, or voice triggers.",
                                    "可將常用信箱、收件地址、發票抬頭或高頻回覆儲存在這裡，支援點選貼上、`/xx` 縮寫與語音口令。"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onCreateNew,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = TypeFreeEmerald)
                                ) {
                                    Text(tr("+ 新建常用语", "+ New Phrase", "+ 新增常用語"), fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = onLoadPresets,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(tr("载入示例", "Load Samples", "載入範例"))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            itemsIndexed(phrases, key = { _, item -> "phrase_${item.id}" }) { idx, phrase ->
                val normCode = remember(phrase.flypyCode) { SnippetMatcher.normalizeFlypyCode(phrase.flypyCode) }
                val t9Digits = remember(normCode) {
                    if (normCode.startsWith("/") && normCode.length > 1) {
                        val d = T9PinyinHelper.syllableToDigits(normCode.removePrefix("/"))
                        if (d.isNotEmpty()) "/$d" else ""
                    } else ""
                }
                val triggers = remember(phrase.voiceTriggers) { SnippetMatcher.parseTriggerList(phrase.voiceTriggers) }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onEdit(phrase) },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        1.dp,
                        if (phrase.enabled) MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            FlowRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (phrase.title.isNotBlank() && phrase.title.trim() != phrase.content.trim()) {
                                    Text(
                                        text = phrase.title.trim(),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (normCode.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = TypeFreeEmerald.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = if (t9Digits.isNotEmpty()) "$normCode · 九键 $t9Digits" else normCode,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = TypeFreeEmerald,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (triggers.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    ) {
                                        Text(
                                            text = "🎙 ${triggers.first()}" + if (triggers.size > 1) " +${triggers.size - 1}" else "",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (normCode.isEmpty() && triggers.isEmpty() && phrase.title.isBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = TypeFreeAmber.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = tr("📌 面板点选", "📌 Tap-to-Paste", "📌 面板點選"),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TypeFreeAmber,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }

                            Switch(
                                checked = phrase.enabled,
                                onCheckedChange = { onToggleEnabled(phrase.id, it) }
                            )
                        }

                        Text(
                            text = phrase.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (phrase.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (canReorder) {
                                    TextButton(
                                        enabled = idx > 0,
                                        onClick = { onMove(phrase.id, -1) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("↑ 上移", fontSize = 12.sp)
                                    }
                                    TextButton(
                                        enabled = idx < phrases.lastIndex,
                                        onClick = { onMove(phrase.id, 1) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("↓ 下移", fontSize = 12.sp)
                                    }
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(
                                    onClick = { onCopy(phrase.content) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(tr("复制", "Copy", "複製"), fontSize = 12.sp)
                                }
                                TextButton(
                                    onClick = { onEdit(phrase) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(tr("编辑", "Edit", "編輯"), fontSize = 12.sp)
                                }
                                TextButton(
                                    onClick = { onDelete(phrase) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(tr("删除", "Delete", "刪除"), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipboardHistorySubPage(
    items: List<ClipboardEntry>,
    totalCount: Int,
    savedPhraseSet: Set<String>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    category: ClipHistoryCategoryFilter,
    onCategoryChange: (ClipHistoryCategoryFilter) -> Unit,
    batchSelectMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelectId: (String) -> Unit,
    onSelectAllVisible: () -> Unit,
    onDeleteSelected: () -> Unit,
    onClearAllHistory: () -> Unit,
    onToggleSaveAsPhrase: (String) -> Unit,
    onCopy: (String) -> Unit,
    onDeleteSingle: (String) -> Unit
) {
    val appLang = LocalAppLanguage.current
    val nowMs = remember(items) { System.currentTimeMillis() }
    var confirmClearAll by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (batchSelectMode && items.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onSelectAllVisible) {
                        Text(
                            if (selectedIds.size == items.size) tr("取消全选", "Deselect All", "取消全選")
                            else tr("全选当前 (${items.size})", "Select All (${items.size})", "全選目前 (${items.size})")
                        )
                    }
                    Button(
                        enabled = selectedIds.isNotEmpty(),
                        onClick = onDeleteSelected,
                        colors = ButtonDefaults.buttonColors(containerColor = TypeFreeRose),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(tr("删除已选 (${selectedIds.size})", "Delete (${selectedIds.size})", "刪除已選 (${selectedIds.size})"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "clip_search_and_filters") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (totalCount > 0 || searchQuery.isNotBlank()) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            placeholder = {
                                Text(tr("搜索全部复制记录…", "Search clipboard history…", "搜尋全部複製紀錄…"), fontSize = 13.sp)
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            trailingIcon = if (searchQuery.isNotEmpty()) {
                                {
                                    IconButton(onClick = { onSearchChange("") }) {
                                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                }
                            } else null
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val filters = listOf(
                            ClipHistoryCategoryFilter.ALL to tr("全部", "All", "全部"),
                            ClipHistoryCategoryFilter.CODES to tr("验证码/单号", "Codes", "驗證碼/單號"),
                            ClipHistoryCategoryFilter.LINKS to tr("链接", "Links", "連結"),
                            ClipHistoryCategoryFilter.CONTACTS to tr("号码/邮箱/地址", "Contacts", "號碼/信箱/地址")
                        )
                        filters.forEach { (cat, label) ->
                            val sel = category == cat
                            FilterChip(
                                selected = sel,
                                onClick = { onCategoryChange(cat) },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TypeFreeEmerald,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }

                        if (totalCount > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            TextButton(
                                onClick = {
                                    if (confirmClearAll) {
                                        confirmClearAll = false
                                        onClearAllHistory()
                                    } else {
                                        confirmClearAll = true
                                    }
                                }
                            ) {
                                Text(
                                    text = if (confirmClearAll) tr("再点一次确认清空", "Tap again to confirm", "再點一次確認清空")
                                    else tr("清空历史 ($totalCount)", "Clear ($totalCount)", "清空歷史 ($totalCount)"),
                                    color = TypeFreeRose,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            if (items.isEmpty()) {
                item(key = "clip_history_empty") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (totalCount == 0) tr("暂无剪贴板历史记录", "No Clipboard History", "暫無剪貼簿歷史紀錄")
                                else tr("没有符合筛选条件的记录", "No Matching Clips", "沒有符合篩選條件的紀錄"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = tr(
                                    "日常复制的文本会自动暂存在本机（自动跳过密码管理器敏感内容），点「存常用」可永久收入常用语库。",
                                    "Copied text is stored locally (skipping password manager items). Tap \"Save Phrase\" to keep items permanently.",
                                    "日常複製的文字會自動暫存在本機（自動跳過密碼管理器敏感內容），點「存常用」可永久收入常用語庫。"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(items, key = { "clip_${it.id}" }) { entry ->
                    val isSaved = entry.text.trim() in savedPhraseSet
                    val extractions = remember(entry.text, appLang) {
                        ClipboardSmartExtractor.extractAll(entry.text, appLang)
                    }
                    val relTime = remember(entry.timestamp, nowMs, appLang) {
                        ClipboardSmartExtractor.formatRelativeTime(entry.timestamp, nowMs, appLang)
                    }
                    val isChecked = entry.id in selectedIds

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (batchSelectMode) onToggleSelectId(entry.id) else onCopy(entry.text)
                            },
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(
                            1.dp,
                            if (isSaved) TypeFreeAmber.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.42f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (batchSelectMode) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { onToggleSelectId(entry.id) }
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = relTime,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (!batchSelectMode) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            TextButton(
                                                onClick = { onToggleSaveAsPhrase(entry.text) },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Icon(
                                                    imageVector = TypeFreeIcons.Pin,
                                                    contentDescription = null,
                                                    tint = if (isSaved) TypeFreeAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(modifier = Modifier.width(3.dp))
                                                Text(
                                                    text = if (isSaved) tr("已存常用", "Saved", "已存常用")
                                                    else tr("存常用", "Save Phrase", "存常用"),
                                                    fontSize = 12.sp,
                                                    color = if (isSaved) TypeFreeAmber else MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            TextButton(
                                                onClick = { onCopy(entry.text) },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text(tr("复制", "Copy", "複製"), fontSize = 12.sp)
                                            }
                                            IconButton(
                                                onClick = { onDeleteSingle(entry.id) },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = tr("删除", "Delete", "刪除"),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                Text(
                                    text = entry.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )

                                if (extractions.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        extractions.forEach { ex ->
                                            Surface(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable { onCopy(ex.extractedValue) },
                                                shape = RoundedCornerShape(8.dp),
                                                color = TypeFreeEmerald.copy(alpha = 0.12f),
                                                border = BorderStroke(0.8.dp, TypeFreeEmerald.copy(alpha = 0.4f))
                                            ) {
                                                Text(
                                                    text = ex.chipLabel,
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = TypeFreeEmerald,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipboardRulesSubPage(
    repository: AppRepository
) {
    val appLang = LocalAppLanguage.current
    val settings by repository.settings.collectAsState()
    val resolvedBottomSyms = remember(settings.clipboardBottomSymbols) {
        settings.resolvedClipboardBottomSymbols()
    }
    var bottomSymsDraft by remember(resolvedBottomSyms) {
        mutableStateOf(ClipboardBottomSymbols.toEditableText(resolvedBottomSyms))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "rules_switches") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PreferenceSwitchRow(
                        title = tr("自动记录剪贴板历史", "Save Clipboard History", "自動記錄剪貼簿歷史"),
                        subtitle = tr(
                            "自动收纳最近 200 条复制文本，自动过滤密码框与密码管理器敏感内容",
                            "Store up to 200 recent clips locally while skipping password fields & password managers",
                            "自動收納最近 200 筆複製文字，自動過濾密碼框與密碼管理器敏感內容"
                        ),
                        checked = settings.clipboardEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(clipboardEnabled = enabled) }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = tr("临时剪贴板保留期限", "Clipboard History Retention", "臨時剪貼簿保留期限"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = tr(
                                "仅自动清理未存入「常用语」的临时复制记录，常用语永久保留",
                                "Only expires temporary copied items; Common Phrases are kept permanently",
                                "僅自動清理未存入「常用語」的臨時複製紀錄，常用語永久保留"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HistoryRetention.entries.forEach { option ->
                                val selected = settings.clipboardRetention == option
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        repository.updateSettings { it.copy(clipboardRetention = option) }
                                    },
                                    label = {
                                        Text(
                                            text = AppStrings.historyRetentionLabel(option, appLang),
                                            fontSize = 12.sp
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = TypeFreeEmerald,
                                        selectedLabelColor = Color.White
                                    )
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                    PreferenceSwitchRow(
                        title = tr("顶栏刚复制内容一键粘贴提示", "Top-Bar Smart Paste Chip", "頂欄剛複製內容一鍵貼上提示"),
                        subtitle = tr(
                            "复制短信验证码、取件码、链接或文本后在键盘顶栏浮现快捷胶囊",
                            "Surface newly copied OTP codes, pickup codes, links, or text in the keyboard top bar",
                            "複製驗證碼、取件碼、連結或文字後在鍵盤頂欄浮現快捷膠囊"
                        ),
                        checked = settings.clipboardQuickPasteSuggestion,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(clipboardQuickPasteSuggestion = enabled) }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                    PreferenceSwitchRow(
                        title = tr("在键盘「全部」列表中隐藏已存常用语", "Hide Saved Phrases in 'All' Tab", "在鍵盤「全部」清單中隱藏已存常用語"),
                        subtitle = tr(
                            "开启后已收入「常用」标签的文本不再重复出现在键盘「全部」历史里",
                            "Avoid showing items already in Common Phrases inside the temporary All list",
                            "開啟後已收入「常用」分頁的文字不再重複出現在鍵盤「全部」歷史裡"
                        ),
                        checked = settings.clipboardHidePinnedInAll,
                        onCheckedChange = { hide ->
                            repository.updateSettings { it.copy(clipboardHidePinnedInAll = hide) }
                        }
                    )
                }
            }
        }

        item(key = "rules_bottom_symbols") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = tr("剪贴板底部快捷符号", "Clipboard Bottom Quick Symbols", "剪貼簿底部快捷符號"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        TextButton(
                            onClick = {
                                bottomSymsDraft = ClipboardBottomSymbols.toEditableText(ClipboardBottomSymbols.DEFAULT_SYMBOLS)
                                repository.updateSettings { it.copy(clipboardBottomSymbols = null) }
                            }
                        ) {
                            Text(tr("恢复默认", "Reset", "恢復預設"), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(
                        text = tr(
                            "以空格分隔多个符号（输入 \\n 代表换行），剪贴板底栏支持左右滑动与长按滑选",
                            "Separate symbols with spaces (use \\n for newline); supports horizontal scroll & hold-slide",
                            "以空格分隔多個符號（輸入 \\n 代表換行），剪貼簿底欄支援滑動與長按滑選"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = bottomSymsDraft,
                            onValueChange = { bottomSymsDraft = it },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            textStyle = MaterialTheme.typography.bodySmall
                        )
                        OutlinedButton(
                            onClick = {
                                val parsed = ClipboardBottomSymbols.fromEditableText(bottomSymsDraft)
                                val stored = if (parsed == ClipboardBottomSymbols.DEFAULT_SYMBOLS) null else parsed
                                bottomSymsDraft = ClipboardBottomSymbols.toEditableText(parsed)
                                repository.updateSettings { it.copy(clipboardBottomSymbols = stored) }
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(tr("保存", "Save", "儲存"))
                        }
                    }
                }
            }
        }
    }
}

private fun copyTextToSystemClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    runCatching {
        cm.setPrimaryClip(ClipData.newPlainText("TypeFree", text))
    }
}
