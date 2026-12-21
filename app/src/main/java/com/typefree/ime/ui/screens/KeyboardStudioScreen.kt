package com.typefree.ime.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.typefree.core.ime.enhancer.DdcmdCompatibilityParser
import com.typefree.core.ime.enhancer.DdcmdParseResult
import com.typefree.core.ime.enhancer.DirectCommandEngine
import com.typefree.core.ime.enhancer.PinyinTypoCorrectionCatalog
import com.typefree.core.ime.enhancer.ShadowDictManager
import com.typefree.core.ime.enhancer.UserDbPrunePreview
import com.typefree.core.ime.enhancer.UserDbPruneScanner
import com.typefree.core.ime.importer.CustomUserPhraseFileEditor
import com.typefree.core.ime.importer.SubDictToggleManager
import com.typefree.core.ime.profile.SchemaArchetype
import com.typefree.core.ime.profile.SchemaProfile
import com.typefree.ime.BuildConfig
import com.typefree.ime.TypeFreeApp
import com.typefree.ime.data.AppRepository
import com.typefree.ime.data.AppSettings
import com.typefree.ime.data.CandidateFontScale
import com.typefree.ime.data.InputScheme
import com.typefree.ime.data.KeyboardHeightMode
import com.typefree.ime.data.SnippetEntry
import com.typefree.ime.data.SnippetMatcher
import com.typefree.ime.data.SpaceLongPressAction
import com.typefree.ime.data.stats.StatsTimeRange
import com.typefree.ime.i18n.AppLang
import com.typefree.ime.i18n.AppStrings
import com.typefree.ime.i18n.LocalAppLanguage
import com.typefree.ime.i18n.tr
import com.typefree.ime.ime.KeyboardMetrics
import com.typefree.ime.ime.engine.GrammarModelPreset
import com.typefree.ime.ime.engine.PresetSchemaCatalog
import com.typefree.ime.ime.engine.RimeDataManager
import com.typefree.ime.ime.engine.RimeDeploymentState
import com.typefree.ime.ime.flypy.FlypyDictionary
import com.typefree.ime.ui.AppDestinations
import com.typefree.ime.ui.components.AlignedOptionTile
import com.typefree.ime.ui.components.AlignedSelectionGrid
import com.typefree.ime.ui.components.ContinuousRoundedCornerShape
import com.typefree.ime.ui.components.MochiGroupedCard
import com.typefree.ime.ui.components.SmoothDisclosure
import com.typefree.ime.ui.components.SpringSegmentedControl
import com.typefree.ime.ui.components.TypeFreeIcons
import com.typefree.ime.ui.components.TypeFreeSwitch
import com.typefree.ime.ui.search.LocalSettingsSearchController
import com.typefree.ime.ui.search.SettingAnchorId
import com.typefree.ime.ui.search.SettingsExpandSectionIds
import com.typefree.ime.ui.search.SettingsSearchIconButton
import com.typefree.ime.ui.search.settingSearchAnchor
import com.typefree.ime.ui.theme.TypeFreeAmber
import com.typefree.ime.ui.theme.TypeFreeEmerald
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SchemeIsolationKind {
    XIAOHE_YINXING,
    CUSTOM_CODETABLE,
    PINYIN_OR_DOUBLE_PINYIN
}

fun resolveSchemeIsolationKind(
    inputScheme: InputScheme,
    archetype: SchemaArchetype,
    hasCustomSchema: Boolean = false
): SchemeIsolationKind {
    return when (inputScheme) {
        InputScheme.FLYPY_TABLE -> SchemeIsolationKind.XIAOHE_YINXING
        InputScheme.RIME_CUSTOM -> {
            if (archetype == SchemaArchetype.SENTENCE_PINYIN && !hasCustomSchema) {
                SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN
            } else if (archetype == SchemaArchetype.SENTENCE_PINYIN) {
                SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN
            } else {
                SchemeIsolationKind.CUSTOM_CODETABLE
            }
        }
        InputScheme.RIME_PINYIN,
        InputScheme.RIME_T9_PINYIN,
        InputScheme.RIME_DOUBLE_PINYIN_FLYPY -> SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN
    }
}

private fun formatCustomSchemaChipLabel(
    schemaId: String,
    rawDisplayName: String,
    lang: AppLang
): String {
    return when (schemaId) {
        "flypy" -> AppStrings.pick(
            lang,
            rawDisplayName.ifBlank { "小鹤音形" },
            "Flypy (小鹤音形)",
            "小鶴音形"
        )
        "wubi86" -> AppStrings.pick(
            lang,
            rawDisplayName.ifBlank { "五笔 86" },
            "Wubi 86",
            "五筆 86"
        )
        "tiger" -> AppStrings.pick(
            lang,
            rawDisplayName.ifBlank { "虎码官方单字" },
            "Tiger Code",
            "虎碼官方單字"
        )
        "tigress" -> AppStrings.pick(
            lang,
            rawDisplayName.ifBlank { "虎码官方字词" },
            "Tiger Phrases",
            "虎碼官方字詞"
        )
        "xkjd6" -> AppStrings.pick(
            lang,
            rawDisplayName.ifBlank { "星空键道 6" },
            "XKJD 6",
            "星空鍵道 6"
        )
        else -> rawDisplayName
    }
}

private fun formatCustomSchemaBadgeLabel(
    schemaId: String,
    rawName: String?,
    lang: AppLang
): String {
    val clean = rawName?.trim().orEmpty()
    return when {
        schemaId == "flypy" || clean.contains("小鹤音形") ->
            AppStrings.pick(lang, "小鹤音形", "Flypy · 小鹤音形", "小鶴音形")
        schemaId == "wubi86" || clean == "五笔 86" ->
            AppStrings.pick(lang, clean.ifBlank { "五笔 86" }, "Wubi 86", "五筆 86")
        schemaId == "tiger" || clean.contains("虎码官方单字") ->
            AppStrings.pick(lang, clean.ifBlank { "虎码官方单字" }, "Tiger Code", "虎碼官方單字")
        schemaId == "tigress" || clean.contains("虎码官方字词") ->
            AppStrings.pick(lang, clean.ifBlank { "虎码官方字词" }, "Tiger Phrases", "虎碼官方字詞")
        schemaId == "xkjd6" || clean.contains("星空键道") ->
            AppStrings.pick(lang, clean.ifBlank { "星空键道 6" }, "XKJD 6", "星空鍵道 6")
        clean.isNotBlank() -> clean
        else -> AppStrings.pick(lang, "自定义方案", "Custom Rime", "自訂方案")
    }
}

internal object KeyboardStudioV391Helper {
    val BOTTOM_LIFT_STEP_OPTIONS_DP: List<Int> = listOf(0, 12, 24, 36, 48, 56)
    val SIDE_MARGIN_STEP_OPTIONS_DP: List<Int> = listOf(0, 4, 8, 12, 16, 24, 36)

    fun applyKeyHeightLevel(current: AppSettings, level: Int): AppSettings {
        val clampedLevel = level.coerceIn(KeyboardMetrics.MIN_LEVEL, KeyboardMetrics.MAX_LEVEL)
        val preservedLiftDp = current.resolvedBottomLiftDp()
        val syncedLegacyLiftLevel = (preservedLiftDp / 8).coerceIn(
            KeyboardMetrics.MIN_LIFT_LEVEL,
            KeyboardMetrics.MAX_LIFT_LEVEL
        )
        return current.copy(
            keyboardHeightLevel = clampedLevel,
            keyboardHeightScale = -1f,
            keyboardHeightMode = if (clampedLevel == KeyboardMetrics.DEFAULT_LEVEL) {
                KeyboardHeightMode.LIFT
            } else {
                KeyboardHeightMode.STRETCH
            },
            keyboardBottomLiftDp = preservedLiftDp,
            keyboardLiftLevel = syncedLegacyLiftLevel
        )
    }

    fun applySideMarginDp(current: AppSettings, sideMarginDp: Int): AppSettings {
        val clampedDp = sideMarginDp.coerceIn(
            KeyboardMetrics.MIN_SIDE_MARGIN_DP,
            KeyboardMetrics.MAX_SIDE_MARGIN_DP
        )
        return current.copy(keyboardSideMarginDp = clampedDp)
    }

    fun applyBottomLiftDp(current: AppSettings, bottomLiftDp: Int): AppSettings {
        val clampedDp = bottomLiftDp.coerceIn(
            KeyboardMetrics.MIN_BOTTOM_LIFT_DP,
            KeyboardMetrics.MAX_BOTTOM_LIFT_DP
        )
        val syncedLegacyLiftLevel = (clampedDp / 8).coerceIn(
            KeyboardMetrics.MIN_LIFT_LEVEL,
            KeyboardMetrics.MAX_LIFT_LEVEL
        )
        return current.copy(
            keyboardBottomLiftDp = clampedDp,
            keyboardLiftLevel = syncedLegacyLiftLevel,
            keyboardHeightMode = if (current.keyboardHeightLevel == KeyboardMetrics.DEFAULT_LEVEL) {
                KeyboardHeightMode.LIFT
            } else {
                KeyboardHeightMode.STRETCH
            }
        )
    }

    fun resetKeyboardSizeAdjustments(current: AppSettings): AppSettings {
        return current.copy(
            keyboardHeightLevel = KeyboardMetrics.DEFAULT_LEVEL,
            keyboardHeightScale = -1f,
            keyboardHeightMode = KeyboardHeightMode.LIFT,
            keyboardLiftLevel = KeyboardMetrics.DEFAULT_LIFT_LEVEL,
            keyboardBottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
            keyboardSideMarginDp = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
        )
    }

    fun isKeyboardSizeCustomized(settings: AppSettings): Boolean {
        return kotlin.math.abs(settings.resolvedHeightScale() - KeyboardMetrics.DEFAULT_HEIGHT_SCALE) > 0.005f ||
            settings.resolvedBottomLiftDp() != KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP ||
            settings.resolvedSideMarginDp() != KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
    }

    fun keyHeightOptionLabel(level: Int, lang: AppLang): String {
        return when (level.coerceIn(KeyboardMetrics.MIN_LEVEL, KeyboardMetrics.MAX_LEVEL)) {
            -2 -> AppStrings.pick(lang, "紧凑 88%", "Compact 88%", "緊湊 88%")
            -1 -> AppStrings.pick(lang, "偏低 94%", "Low 94%", "偏低 94%")
            0 -> AppStrings.pick(lang, "标准 100%", "Standard 100%", "標準 100%")
            1 -> AppStrings.pick(lang, "偏高 108%", "Tall 108%", "偏高 108%")
            2 -> AppStrings.pick(lang, "舒适 114%", "Comfort 114%", "舒適 114%")
            else -> AppStrings.pick(lang, "标准 100%", "Standard 100%", "標準 100%")
        }
    }

    fun bottomLiftOptionLabel(dp: Int): String =
        "${dp.coerceIn(KeyboardMetrics.MIN_BOTTOM_LIFT_DP, KeyboardMetrics.MAX_BOTTOM_LIFT_DP)}dp"

    fun sideMarginOptionLabel(dp: Int): String =
        "${dp.coerceIn(KeyboardMetrics.MIN_SIDE_MARGIN_DP, KeyboardMetrics.MAX_SIDE_MARGIN_DP)}dp"

    fun candidateFontScaleOptionLabel(scale: CandidateFontScale, lang: AppLang): String {
        return when (scale) {
            CandidateFontScale.STANDARD -> AppStrings.pick(lang, "标准 (15sp)", "Standard (15sp)", "標準 (15sp)")
            CandidateFontScale.LARGE -> AppStrings.pick(lang, "偏大 (17sp)", "Large (17sp)", "偏大 (17sp)")
            CandidateFontScale.EXTRA_LARGE -> AppStrings.pick(lang, "超大 (19.5sp)", "Extra Large (19.5sp)", "超大 (19.5sp)")
        }
    }

    fun spaceLongPressOptionLabel(action: SpaceLongPressAction, lang: AppLang): String {
        return when (action) {
            SpaceLongPressAction.VOICE_HOLD -> AppStrings.pick(
                lang,
                "按住说话（松手上屏）",
                "Hold to Speak",
                "按住說話（放開上屏）"
            )
            SpaceLongPressAction.TOGGLE_LANGUAGE -> AppStrings.pick(
                lang,
                "切换中英文",
                "Switch Language",
                "切換中英文"
            )
        }
    }

    fun fiveKeyBottomRowSubtitle(spaceLongPressAction: SpaceLongPressAction, lang: AppLang): String {
        return when (spaceLongPressAction) {
            SpaceLongPressAction.VOICE_HOLD -> AppStrings.pick(
                lang,
                "开启后隐藏独立「中/EN」键，底排变为「123 · ，次选 · 空格 · 。三选 · 回车」；可通过上滑空格键 ↑ 切换中英文",
                "Hides the standalone '中/EN' key ('123 · , 2nd · Space · . 3rd · Enter'); swipe up ↑ on Space to switch Chinese/English",
                "開啟後隱藏獨立「中/EN」鍵，底排變為「123 · ，次選 · 空白鍵 · 。三選 · 換行」；可透過上滑空白鍵 ↑ 切換中英文"
            )
            SpaceLongPressAction.TOGGLE_LANGUAGE -> AppStrings.pick(
                lang,
                "开启后隐藏独立「中/EN」键，底排变为「123 · ，次选 · 空格 · 。三选 · 回车」；可通过上滑空格键 ↑ 或长按空格键切换中英文",
                "Hides the standalone '中/EN' key ('123 · , 2nd · Space · . 3rd · Enter'); swipe up ↑ on Space or hold Space to switch Chinese/English",
                "開啟後隱藏獨立「中/EN」鍵，底排變為「123 · ，次選 · 空白鍵 · 。三選 · 換行」；可透過上滑空白鍵 ↑ 或長按空白鍵切換中英文"
            )
        }
    }

    fun formatLiveHeightSummary(metrics: KeyboardMetrics, lang: AppLang): String {
        val totalDp = metrics.frameHeight.value.toInt()
        val chromeDp = metrics.fixedChromeDp
        val keyAreaDp = metrics.keyAreaHeight.value.toInt()
        val liftDp = metrics.liftHeight.value.toInt()
        return AppStrings.pick(
            lang,
            "实时总高度 ${totalDp}dp（顶栏 ${chromeDp}dp + 按键区 ${keyAreaDp}dp + 底部垫高 ${liftDp}dp）",
            "Total Height ${totalDp}dp (Top Bar ${chromeDp}dp + Keys ${keyAreaDp}dp + Bottom Lift ${liftDp}dp)",
            "即時總高度 ${totalDp}dp（頂欄 ${chromeDp}dp + 按鍵區 ${keyAreaDp}dp + 底部墊高 ${liftDp}dp）"
        )
    }
}

@Composable
fun KeyboardStudioScreen(
    repository: AppRepository,
    initialSubTab: Int = AppDestinations.SUBTAB_KB_SCHEME,
    onSubTabChanged: ((Int) -> Unit)? = null
) {
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    val settings by repository.settings.collectAsState()
    val rimeDataManager = remember { TypeFreeApp.instance.rimeDataManager }
    val rimeDeployState by rimeDataManager.deploymentState.collectAsState()
    val metadataVersion by rimeDataManager.metadataVersion.collectAsState()

    val hasCustomImported = remember(rimeDeployState, metadataVersion) {
        rimeDataManager.hasCustomSchemaImported()
    }
    val installedCustomSchemas = remember(rimeDeployState, metadataVersion) {
        rimeDataManager.listInstalledCustomSchemas()
    }
    val activeCustomSchemaId = remember(rimeDeployState, metadataVersion) {
        rimeDataManager.resolveCustomSchemaId()
    }
    val customSchemaName = remember(rimeDeployState, metadataVersion) {
        rimeDataManager.readCustomSchemaName()
    }
    val activeProfile = remember(rimeDeployState, settings.inputScheme, metadataVersion) {
        rimeDataManager.activeSchemaProfile
    }

    val effectiveArchetype = remember(settings.inputScheme, activeProfile, hasCustomImported) {
        when (settings.inputScheme) {
            InputScheme.FLYPY_TABLE -> SchemaArchetype.FIXED_YINXING
            InputScheme.RIME_PINYIN,
            InputScheme.RIME_T9_PINYIN,
            InputScheme.RIME_DOUBLE_PINYIN_FLYPY -> SchemaArchetype.SENTENCE_PINYIN
            InputScheme.RIME_CUSTOM -> {
                if (activeProfile.schemaId != "rime_ice" &&
                    activeProfile.schemaId != "t9" &&
                    activeProfile.schemaId !in com.typefree.ime.data.DoublePinyinLayout.ALL_SCHEMA_IDS
                ) {
                    activeProfile.archetype
                } else if (hasCustomImported) {
                    SchemaArchetype.FIXED_SHAPECODE
                } else {
                    SchemaArchetype.FIXED_SHAPECODE
                }
            }
        }
    }

    val isolationKind = remember(settings.inputScheme, effectiveArchetype, hasCustomImported) {
        resolveSchemeIsolationKind(
            inputScheme = settings.inputScheme,
            archetype = effectiveArchetype,
            hasCustomSchema = hasCustomImported
        )
    }

    var activeSubTab by rememberSaveable {
        mutableIntStateOf(
            initialSubTab.coerceIn(AppDestinations.SUBTAB_KB_SCHEME, AppDestinations.SUBTAB_KB_DICT)
        )
    }
    var gestureInitialModeTab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(initialSubTab) {
        val coerced = initialSubTab.coerceIn(AppDestinations.SUBTAB_KB_SCHEME, AppDestinations.SUBTAB_KB_DICT)
        if (activeSubTab != coerced) activeSubTab = coerced
    }
    LaunchedEffect(Unit) {
        rimeDataManager.syncDeploymentStateIfOperational()
        if (!rimeDataManager.isReady) {
            TypeFreeApp.instance.ensureRimeDeployed()
        }
    }

    fun selectSubTab(idx: Int) {
        val coerced = idx.coerceIn(AppDestinations.SUBTAB_KB_SCHEME, AppDestinations.SUBTAB_KB_DICT)
        if (coerced != AppDestinations.SUBTAB_KB_GESTURE) {
            gestureInitialModeTab = 0
        }
        activeSubTab = coerced
        onSubTabChanged?.invoke(coerced)
    }

    val schemeDisplayBadge = remember(
        settings.inputScheme,
        settings.doublePinyinLayout,
        customSchemaName,
        activeProfile,
        activeCustomSchemaId,
        appLang,
        settings.lastQwertyIsChinese,
        settings.flypyEnabled,
        activeSubTab
    ) {
        val activeChineseLabel = when (settings.inputScheme) {
            InputScheme.RIME_CUSTOM -> formatCustomSchemaBadgeLabel(
                schemaId = activeCustomSchemaId,
                rawName = customSchemaName?.takeIf { it.isNotBlank() }
                    ?: activeProfile.displayName.takeIf { it.isNotBlank() },
                lang = appLang
            )
            else -> AppStrings.inputSchemeLabel(settings.inputScheme, appLang, settings.doublePinyinLayout)
        }
        if (!settings.lastQwertyIsChinese) {
            if (activeSubTab == AppDestinations.SUBTAB_KB_DICT) {
                "$activeChineseLabel · ${AppStrings.pick(appLang, "英文态", "EN", "英文態")}"
            } else {
                AppStrings.pick(appLang, "英文键盘", "English QWERTY", "英文鍵盤")
            }
        } else {
            activeChineseLabel
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Pinned Header + 3-Segment Switcher
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = tr("键盘", "Keyboard", "鍵盤"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold
                )
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        modifier = Modifier.weight(1f, fill = false),
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                    ) {
                        Text(
                            text = schemeDisplayBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    SettingsSearchIconButton()
                }
            }

            SpringSegmentedControl(
                options = listOf(
                    tr("方案", "Schemes", "方案"),
                    tr("按键", "Keys", "按鍵"),
                    tr("词库", "Dicts", "詞庫")
                ),
                selectedIndex = activeSubTab,
                onSelect = { idx ->
                    gestureInitialModeTab = 0
                    selectSubTab(idx)
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (activeSubTab) {
                AppDestinations.SUBTAB_KB_SCHEME -> {
                    KeyboardSchemeAndLayoutPane(
                        repository = repository,
                        settings = settings,
                        isolationKind = isolationKind,
                        hasCustomImported = hasCustomImported,
                        customSchemaName = customSchemaName,
                        installedCustomSchemas = installedCustomSchemas,
                        activeCustomSchemaId = activeCustomSchemaId,
                        activeProfile = activeProfile,
                        onToggleEnglishQwerty = {
                            repository.updateSettings { it.copy(lastQwertyIsChinese = !it.lastQwertyIsChinese) }
                        },
                        onSwitchScheme = { nextScheme ->
                            repository.updateSettings {
                                it.copy(
                                    inputScheme = nextScheme,
                                    lastQwertyIsChinese = true
                                )
                            }
                            scope.launch(Dispatchers.IO) {
                                runCatching {
                                    if (rimeDataManager.isSchemeHandledByEnhancedEngine(nextScheme)) {
                                        rimeDataManager.activateEnhancedSchemeSync(nextScheme)
                                    }
                                    TypeFreeApp.instance.rimeInputEngine.setInputScheme(nextScheme, settings.doublePinyinLayout)
                                }
                            }
                        },
                        onSelectCustomSchema = { targetSchemaId ->
                            scope.launch(Dispatchers.IO) {
                                runCatching {
                                    rimeDataManager.selectCustomSchemaSync(targetSchemaId)
                                    TypeFreeApp.instance.rimeInputEngine.setInputScheme(InputScheme.RIME_CUSTOM)
                                }
                            }
                            repository.updateSettings {
                                it.copy(
                                    inputScheme = InputScheme.RIME_CUSTOM,
                                    lastQwertyIsChinese = true
                                )
                            }
                        },
                        onGoToDictTab = { selectSubTab(AppDestinations.SUBTAB_KB_DICT) }
                    )
                }

                AppDestinations.SUBTAB_KB_GESTURE -> {
                    KeyboardGestureAndSnippetsPane(
                        repository = repository,
                        settings = settings,
                        activeSchemaId = activeProfile.schemaId.ifBlank { "flypy" },
                        initialModeTab = gestureInitialModeTab
                    )
                }

                AppDestinations.SUBTAB_KB_DICT -> {
                    KeyboardDictionaryPane(
                        repository = repository,
                        settings = settings,
                        isolationKind = isolationKind,
                        activeProfile = activeProfile,
                        rimeDeployState = rimeDeployState,
                        onGoToQuickSymbols = {
                            gestureInitialModeTab = 2
                            selectSubTab(AppDestinations.SUBTAB_KB_GESTURE)
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyboardSchemeAndLayoutPane(
    repository: AppRepository,
    settings: AppSettings,
    isolationKind: SchemeIsolationKind,
    hasCustomImported: Boolean,
    customSchemaName: String?,
    installedCustomSchemas: List<RimeDataManager.InstalledCustomSchema>,
    activeCustomSchemaId: String,
    activeProfile: SchemaProfile,
    onToggleEnglishQwerty: () -> Unit,
    onSwitchScheme: (InputScheme) -> Unit,
    onSelectCustomSchema: (String) -> Unit,
    onGoToDictTab: () -> Unit
) {
    val appLang = LocalAppLanguage.current
    val dpScope = rememberCoroutineScope()
    var showCheatSheetDialog by remember { mutableStateOf(false) }
    var showDoublePinyinSheet by remember { mutableStateOf(false) }
    var showCodetableSchemaSheet by remember { mutableStateOf(false) }
    var showPinyinTypoRulesSheet by remember { mutableStateOf(false) }
    val isEnglishQwertyActive = !settings.lastQwertyIsChinese

    // 模糊音与全拼纠错共享防抖状态
    var draftFuzzyCfg by remember { mutableStateOf(settings.fuzzyPinyinConfig) }
    var lastPersistedFuzzyCfg by remember { mutableStateOf(settings.fuzzyPinyinConfig) }
    var lastDeployedFuzzyCfg by remember { mutableStateOf(settings.fuzzyPinyinConfig) }
    var draftTypoCorrection by remember { mutableStateOf(settings.pinyinTypoCorrectionEnabled) }
    var lastPersistedTypoCorrection by remember { mutableStateOf(settings.pinyinTypoCorrectionEnabled) }
    var lastDeployedTypoCorrection by remember { mutableStateOf(settings.pinyinTypoCorrectionEnabled) }
    val settingsTypoDisabledRuleIds = settings.safePinyinTypoDisabledRuleIds()
    var draftTypoDisabledRuleIds by remember { mutableStateOf(settingsTypoDisabledRuleIds) }
    var lastPersistedTypoDisabledRuleIds by remember { mutableStateOf(settingsTypoDisabledRuleIds) }
    var lastDeployedTypoDisabledRuleIds by remember { mutableStateOf(settingsTypoDisabledRuleIds) }
    val fuzzyCfg = draftFuzzyCfg

    LaunchedEffect(
        settings.fuzzyPinyinConfig,
        settings.pinyinTypoCorrectionEnabled,
        settingsTypoDisabledRuleIds
    ) {
        if (settings.fuzzyPinyinConfig != lastPersistedFuzzyCfg) {
            draftFuzzyCfg = settings.fuzzyPinyinConfig
            lastPersistedFuzzyCfg = settings.fuzzyPinyinConfig
        }
        if (settings.pinyinTypoCorrectionEnabled != lastPersistedTypoCorrection) {
            draftTypoCorrection = settings.pinyinTypoCorrectionEnabled
            lastPersistedTypoCorrection = settings.pinyinTypoCorrectionEnabled
        }
        if (settingsTypoDisabledRuleIds != lastPersistedTypoDisabledRuleIds) {
            draftTypoDisabledRuleIds = settingsTypoDisabledRuleIds
            lastPersistedTypoDisabledRuleIds = settingsTypoDisabledRuleIds
        }
    }

    LaunchedEffect(draftFuzzyCfg, draftTypoCorrection, draftTypoDisabledRuleIds) {
        if (draftFuzzyCfg != lastPersistedFuzzyCfg ||
            draftTypoCorrection != lastPersistedTypoCorrection ||
            draftTypoDisabledRuleIds != lastPersistedTypoDisabledRuleIds
        ) {
            kotlinx.coroutines.delay(250L)
            val toSave = draftFuzzyCfg
            val toSaveTypo = draftTypoCorrection
            val toSaveDisabled = PinyinTypoCorrectionCatalog.normalizeRuleIds(draftTypoDisabledRuleIds)
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                repository.updateSettings {
                    it.copy(
                        fuzzyPinyinConfig = toSave,
                        pinyinTypoCorrectionEnabled = toSaveTypo,
                        pinyinTypoDisabledRuleIds = toSaveDisabled.takeIf { ids -> ids.isNotEmpty() }
                    )
                }
            }
            lastPersistedFuzzyCfg = toSave
            lastPersistedTypoCorrection = toSaveTypo
            lastPersistedTypoDisabledRuleIds = toSaveDisabled
        }
        if (draftFuzzyCfg != lastDeployedFuzzyCfg ||
            draftTypoCorrection != lastDeployedTypoCorrection ||
            draftTypoDisabledRuleIds != lastDeployedTypoDisabledRuleIds
        ) {
            kotlinx.coroutines.delay(1500L)
            val toDeploy = draftFuzzyCfg
            val toDeployTypo = draftTypoCorrection
            val toDeployDisabled = PinyinTypoCorrectionCatalog.normalizeRuleIds(draftTypoDisabledRuleIds)
            lastDeployedFuzzyCfg = toDeploy
            lastDeployedTypoCorrection = toDeployTypo
            lastDeployedTypoDisabledRuleIds = toDeployDisabled
            TypeFreeApp.instance.scheduleFuzzyPinyinRebuild(toDeploy, toDeployTypo, toDeployDisabled)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val finalCfg = draftFuzzyCfg
            val finalTypo = draftTypoCorrection
            val finalDisabled = PinyinTypoCorrectionCatalog.normalizeRuleIds(draftTypoDisabledRuleIds)
            if (finalCfg != lastPersistedFuzzyCfg ||
                finalTypo != lastPersistedTypoCorrection ||
                finalDisabled != lastPersistedTypoDisabledRuleIds
            ) {
                repository.updateSettings {
                    it.copy(
                        fuzzyPinyinConfig = finalCfg,
                        pinyinTypoCorrectionEnabled = finalTypo,
                        pinyinTypoDisabledRuleIds = finalDisabled.takeIf { ids -> ids.isNotEmpty() }
                    )
                }
            }
            if (finalCfg != lastDeployedFuzzyCfg ||
                finalTypo != lastDeployedTypoCorrection ||
                finalDisabled != lastDeployedTypoDisabledRuleIds
            ) {
                TypeFreeApp.instance.scheduleFuzzyPinyinRebuild(finalCfg, finalTypo, finalDisabled)
            }
        }
    }

    fun applyNextFuzzyConfig(nextCfg: com.typefree.ime.data.FuzzyPinyinConfig) {
        draftFuzzyCfg = nextCfg
    }

    val hideBuiltinFlypyTable = !BuildConfig.USE_PRIVATE_DICT &&
        (installedCustomSchemas.any { it.schemaId == "flypy" } || settings.inputScheme != InputScheme.FLYPY_TABLE)
    val dpShort = AppStrings.doublePinyinLayoutShortLabel(settings.doublePinyinLayout, appLang)
    val isPinyinSelected = !isEnglishQwertyActive && settings.inputScheme == InputScheme.RIME_PINYIN
    val isT9Selected = !isEnglishQwertyActive && settings.inputScheme == InputScheme.RIME_T9_PINYIN
    val isDoublePinyinSelected = !isEnglishQwertyActive && settings.inputScheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY
    val isCodetableSelected = !isEnglishQwertyActive &&
        (settings.inputScheme == InputScheme.FLYPY_TABLE || settings.inputScheme == InputScheme.RIME_CUSTOM)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 卡片 1：打字方案（2×2 单选网格 + 纯英文切换胶囊 + 手势速查）
        MochiGroupedCard(
            modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_INPUT_SCHEME, cornerRadius = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = tr("打字方案", "Typing Scheme", "打字方案"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onToggleEnglishQwerty),
                        shape = RoundedCornerShape(50),
                        color = if (isEnglishQwertyActive) {
                            TypeFreeEmerald
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isEnglishQwertyActive) {
                                TypeFreeEmerald
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.32f)
                            }
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tr("纯英文", "EN Only", "純英文"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isEnglishQwertyActive) FontWeight.Bold else FontWeight.Medium,
                                color = if (isEnglishQwertyActive) {
                                    Color.White
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable { showCheatSheetDialog = true },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.32f)
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tr("手势速查", "Cheat Sheet", "手勢速查"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // 2×2 核心中文方案单选网格
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SchemeGridOptionTile(
                        title = tr("全拼输入", "Full Pinyin", "全拼輸入"),
                        subtitle = tr("26 键雾凇整句", "26-key Rime-Ice", "26 鍵霧凇整句"),
                        selected = isPinyinSelected,
                        onClick = { onSwitchScheme(InputScheme.RIME_PINYIN) },
                        modifier = Modifier.weight(1f)
                    )
                    SchemeGridOptionTile(
                        title = tr("九键拼音", "9-Key T9", "九鍵拼音"),
                        subtitle = tr("单手 T9 滑窗整句", "One-hand T9", "單手 T9 滑窗整句"),
                        selected = isT9Selected,
                        onClick = { onSwitchScheme(InputScheme.RIME_T9_PINYIN) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SchemeGridOptionTile(
                        title = tr("双拼输入", "Shuangpin", "雙拼輸入"),
                        subtitle = if (isDoublePinyinSelected) {
                            tr("当前：$dpShort · 6 种键位", "Active: $dpShort · 6 layouts", "目前：$dpShort · 6 種鍵位")
                        } else {
                            tr("6 种主流双拼键位", "6 Shuangpin layouts", "6 種主流雙拼鍵位")
                        },
                        selected = isDoublePinyinSelected,
                        onClick = { onSwitchScheme(InputScheme.RIME_DOUBLE_PINYIN_FLYPY) },
                        modifier = Modifier.weight(1f)
                    )
                    SchemeGridOptionTile(
                        title = tr("形码 · 音形", "Shape · Flypy", "形碼 · 音形"),
                        subtitle = tr("小鹤音形与开源码表", "Flypy & open tables", "小鶴音形與開源碼表"),
                        selected = isCodetableSelected,
                        onClick = {
                            val preferredCustomId = installedCustomSchemas
                                .firstOrNull { it.schemaId == activeCustomSchemaId }
                                ?.schemaId
                                ?: installedCustomSchemas.firstOrNull()?.schemaId
                            when {
                                settings.inputScheme == InputScheme.FLYPY_TABLE && !hideBuiltinFlypyTable ->
                                    onSwitchScheme(InputScheme.FLYPY_TABLE)
                                preferredCustomId != null ->
                                    onSelectCustomSchema(preferredCustomId)
                                !hideBuiltinFlypyTable ->
                                    onSwitchScheme(InputScheme.FLYPY_TABLE)
                                else ->
                                    onSwitchScheme(InputScheme.RIME_CUSTOM)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (isEnglishQwertyActive) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ContinuousRoundedCornerShape(12.dp),
                    color = TypeFreeEmerald.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, TypeFreeEmerald.copy(alpha = 0.32f))
                ) {
                    Text(
                        text = tr(
                            "当前处于纯英文输入模式 · 点击上方任意中文方案可切回中文",
                            "Pure English mode active · Tap any Chinese scheme above to switch back",
                            "目前處於純英文輸入模式 · 點擊上方任意中文方案可切回中文"
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            } else if (isDoublePinyinSelected) {
                val activeDpLabel = AppStrings.doublePinyinLayoutLabel(settings.doublePinyinLayout, appLang).let { base ->
                    if (settings.doublePinyinLayout.usesSemicolonKey) "$base (;)" else base
                }
                SubSchemeSummaryRow(
                    eyebrow = tr("当前双拼键位方案", "Shuangpin Layout", "目前雙拼鍵位方案"),
                    activeTitle = activeDpLabel,
                    subtitle = if (settings.doublePinyinLayout.usesSemicolonKey) {
                        tr("自动补 L 右侧「;」键（27 键）", "Auto ';' key on Row 2 (27-key)", "自動補 L 右側「;」鍵（27 鍵）")
                    } else {
                        tr("标准 26 键 · 共用雾凇词库", "Standard 26-key · Shared lexicon", "標準 26 鍵 · 共用霧凇詞庫")
                    },
                    subtitleHighlight = settings.doublePinyinLayout.usesSemicolonKey,
                    actionLabel = tr("切换 ›", "Switch ›", "切換 ›"),
                    onClick = { showDoublePinyinSheet = true }
                )
            } else if (isCodetableSelected) {
                if (hideBuiltinFlypyTable && installedCustomSchemas.isEmpty() && !hasCustomImported) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = ContinuousRoundedCornerShape(12.dp),
                        color = TypeFreeAmber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, TypeFreeAmber.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = tr(
                                    "尚未安装五笔 / 虎码等码表方案包",
                                    "No Wubi / Tiger / custom Rime schema installed",
                                    "尚未安裝五筆 / 虎碼等碼表方案包"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onGoToDictTab,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(tr("去词库安装 ›", "Install ›", "去詞庫安裝 ›"), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    val activeCodetableLabel = when {
                        settings.inputScheme == InputScheme.FLYPY_TABLE && !hideBuiltinFlypyTable ->
                            tr("小鹤音形", "Flypy 4-Code", "小鶴音形")
                        else -> {
                            val activeItem = installedCustomSchemas.firstOrNull {
                                (settings.inputScheme == InputScheme.RIME_CUSTOM &&
                                    activeCustomSchemaId == it.schemaId) ||
                                    (it.schemaId == "flypy" && settings.inputScheme == InputScheme.FLYPY_TABLE)
                            }
                            if (activeItem != null) {
                                formatCustomSchemaChipLabel(
                                    schemaId = activeItem.schemaId,
                                    rawDisplayName = activeItem.displayName,
                                    lang = appLang
                                )
                            } else {
                                formatCustomSchemaBadgeLabel(
                                    schemaId = activeCustomSchemaId,
                                    rawName = customSchemaName,
                                    lang = appLang
                                )
                            }
                        }
                    }
                    val totalCodetableCount = (if (!hideBuiltinFlypyTable) 1 else 0) + installedCustomSchemas.size
                    SubSchemeSummaryRow(
                        eyebrow = tr("当前形码 / 音形方案", "Shape / Flypy Schema", "目前形碼 / 音形方案"),
                        activeTitle = activeCodetableLabel,
                        subtitle = tr(
                            "共 $totalCodetableCount 个可用方案 · 点击切换或前往词库扩展",
                            "$totalCodetableCount schema(s) available · Tap to switch or install more",
                            "共 $totalCodetableCount 個可用方案 · 點擊切換或前往詞庫擴充"
                        ),
                        subtitleHighlight = false,
                        actionLabel = tr("切换 ›", "Switch ›", "切換 ›"),
                        onClick = { showCodetableSchemaSheet = true }
                    )
                }
            }
        }

        val cardLang = LocalAppLanguage.current
        val searchController = LocalSettingsSearchController.current
        var advancedTuningExpanded by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(searchController?.expandRequestToken) {
            if (searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_ADVANCED_TUNING) == true) {
                advancedTuningExpanded = true
            }
        }

        val currentKeyHeightLevel = settings.keyboardHeightLevel.coerceIn(
            KeyboardMetrics.MIN_LEVEL,
            KeyboardMetrics.MAX_LEVEL
        )
        val effectiveBottomLiftDp = settings.resolvedBottomLiftDp()
        val effectiveSideMarginDp = settings.resolvedSideMarginDp()
        val livePortraitMetrics = remember(settings) {
            KeyboardMetrics.fromSettings(settings, isLandscape = false)
        }
        val isKeyboardSizeCustomized = KeyboardStudioV391Helper.isKeyboardSizeCustomized(settings)

        // 卡片 2：尺寸与候选字号
        MochiGroupedCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = tr("尺寸与候选字号", "Size & Candidate Font", "尺寸與候選字號"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (isKeyboardSizeCustomized) {
                    TextButton(
                        onClick = {
                            repository.updateSettings { curr ->
                                KeyboardStudioV391Helper.resetKeyboardSizeAdjustments(curr)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(tr("恢复默认", "Reset", "恢復預設"), fontSize = 12.sp)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingSearchAnchor(SettingAnchorId.KB_CANDIDATE_FONT, cornerRadius = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr("候选栏字号", "Candidate Bar Font", "候選欄字號"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = TypeFreeEmerald.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = KeyboardStudioV391Helper.candidateFontScaleOptionLabel(settings.candidateFontScale, cardLang),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TypeFreeEmerald,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = tr(
                        "顶栏与候选词高度联动，切面板无跳变",
                        "Top bar scales smoothly with candidate font size",
                        "頂欄與候選詞高度聯動，切面板無跳變"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val fontScaleOptions = CandidateFontScale.entries
                SpringSegmentedControl(
                    options = fontScaleOptions.map { scale ->
                        KeyboardStudioV391Helper.candidateFontScaleOptionLabel(scale, cardLang)
                    },
                    selectedIndex = fontScaleOptions.indexOf(settings.candidateFontScale).coerceAtLeast(0),
                    onSelect = { idx ->
                        val picked = fontScaleOptions.getOrElse(idx) { CandidateFontScale.STANDARD }
                        repository.updateSettings { it.copy(candidateFontScale = picked) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    compact = true
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingSearchAnchor(SettingAnchorId.KB_HEIGHT_SCALE, cornerRadius = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val heightLevels = KeyboardMetrics.ALL_LEVELS
                val heightIndex = heightLevels.indexOf(currentKeyHeightLevel).coerceAtLeast(0)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr("按键高度缩放", "Key Height Scale", "按鍵高度縮放"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = TypeFreeEmerald.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = KeyboardStudioV391Helper.keyHeightOptionLabel(currentKeyHeightLevel, cardLang),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TypeFreeEmerald,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = tr(
                        "独立缩放按键纵向比例，可与垫高叠加",
                        "Scale vertical key height (88%–114%) independently",
                        "獨立縮放按鍵縱向比例，可與墊高疊加"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = heightIndex.toFloat(),
                    onValueChange = { raw ->
                        val idx = raw.roundToInt().coerceIn(0, heightLevels.lastIndex)
                        val targetLevel = heightLevels[idx]
                        if (targetLevel != currentKeyHeightLevel) {
                            repository.updateSettings { curr ->
                                KeyboardStudioV391Helper.applyKeyHeightLevel(curr, targetLevel)
                            }
                        }
                    },
                    valueRange = 0f..heightLevels.lastIndex.toFloat(),
                    steps = (heightLevels.size - 2).coerceAtLeast(0),
                    colors = SliderDefaults.colors(
                        thumbColor = TypeFreeEmerald,
                        activeTrackColor = TypeFreeEmerald,
                        activeTickColor = Color.White.copy(alpha = 0.7f),
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = KeyboardStudioV391Helper.keyHeightOptionLabel(heightLevels.first(), cardLang),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = KeyboardStudioV391Helper.keyHeightOptionLabel(KeyboardMetrics.DEFAULT_LEVEL, cardLang),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = KeyboardStudioV391Helper.keyHeightOptionLabel(heightLevels.last(), cardLang),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingSearchAnchor(SettingAnchorId.KB_BOTTOM_LIFT, cornerRadius = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val liftSteps = KeyboardStudioV391Helper.BOTTOM_LIFT_STEP_OPTIONS_DP
                val liftIndex = liftSteps.indexOf(effectiveBottomLiftDp).let { exactIdx ->
                    if (exactIdx >= 0) exactIdx
                    else liftSteps.indices.minByOrNull { abs(liftSteps[it] - effectiveBottomLiftDp) } ?: 0
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr("底部防低头垫高", "Bottom Cushion Lift", "底部防低頭墊高"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = TypeFreeEmerald.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = KeyboardStudioV391Helper.bottomLiftOptionLabel(effectiveBottomLiftDp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TypeFreeEmerald,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = tr(
                        "竖屏底部留白托起按键，横屏自动归零",
                        "Add 0–56dp portrait lift; auto-zeroes in landscape",
                        "直向底部留白托起按鍵，橫向自動歸零"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = liftIndex.toFloat(),
                    onValueChange = { raw ->
                        val idx = raw.roundToInt().coerceIn(0, liftSteps.lastIndex)
                        val targetDp = liftSteps[idx]
                        if (targetDp != effectiveBottomLiftDp) {
                            repository.updateSettings { curr ->
                                KeyboardStudioV391Helper.applyBottomLiftDp(curr, targetDp)
                            }
                        }
                    },
                    valueRange = 0f..liftSteps.lastIndex.toFloat(),
                    steps = (liftSteps.size - 2).coerceAtLeast(0),
                    colors = SliderDefaults.colors(
                        thumbColor = TypeFreeEmerald,
                        activeTrackColor = TypeFreeEmerald,
                        activeTickColor = Color.White.copy(alpha = 0.7f),
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = KeyboardStudioV391Helper.bottomLiftOptionLabel(liftSteps.first()),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = tr("默认 36dp", "Default 36dp", "預設 36dp"),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = KeyboardStudioV391Helper.bottomLiftOptionLabel(liftSteps.last()),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingSearchAnchor(SettingAnchorId.KB_SIDE_MARGIN, cornerRadius = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val marginSteps = KeyboardStudioV391Helper.SIDE_MARGIN_STEP_OPTIONS_DP
                val marginIndex = marginSteps.indexOf(effectiveSideMarginDp).let { exactIdx ->
                    if (exactIdx >= 0) exactIdx
                    else marginSteps.indices.minByOrNull { abs(marginSteps[it] - effectiveSideMarginDp) } ?: 0
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr("左右边距", "Side Margin", "左右邊距"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = TypeFreeEmerald.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = KeyboardStudioV391Helper.sideMarginOptionLabel(effectiveSideMarginDp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TypeFreeEmerald,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = tr(
                        "左右留白内收按键，所有面板同步生效",
                        "Inset keys from the left and right edges across all panels",
                        "左右留白內收按鍵，所有面板同步生效"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = marginIndex.toFloat(),
                    onValueChange = { raw ->
                        val idx = raw.roundToInt().coerceIn(0, marginSteps.lastIndex)
                        val targetDp = marginSteps[idx]
                        if (targetDp != effectiveSideMarginDp) {
                            repository.updateSettings { curr ->
                                KeyboardStudioV391Helper.applySideMarginDp(curr, targetDp)
                            }
                        }
                    },
                    valueRange = 0f..marginSteps.lastIndex.toFloat(),
                    steps = (marginSteps.size - 2).coerceAtLeast(0),
                    colors = SliderDefaults.colors(
                        thumbColor = TypeFreeEmerald,
                        activeTrackColor = TypeFreeEmerald,
                        activeTickColor = Color.White.copy(alpha = 0.7f),
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = KeyboardStudioV391Helper.sideMarginOptionLabel(marginSteps.first()),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = tr("默认 0dp", "Default 0dp", "預設 0dp"),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = KeyboardStudioV391Helper.sideMarginOptionLabel(marginSteps.last()),
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = ContinuousRoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val miniScale = 0.16f
                    val miniChromeH = (livePortraitMetrics.fixedChromeDp * miniScale).coerceAtLeast(6f).dp
                    val miniKeysH = (livePortraitMetrics.keyAreaHeight.value * miniScale).coerceAtLeast(24f).dp
                    val miniLiftH = (livePortraitMetrics.liftHeight.value * miniScale).dp
                    val miniSidePad = (livePortraitMetrics.sideMargin.value * miniScale).dp
                    Column(
                        modifier = Modifier
                            .width(46.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 2.dp + miniSidePad, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(1.5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(miniChromeH)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(miniKeysH)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.62f))
                        )
                        if (livePortraitMetrics.liftHeight > 0.dp) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(miniLiftH.coerceAtLeast(3.dp))
                                    .clip(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp))
                                    .background(TypeFreeEmerald.copy(alpha = 0.35f))
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = KeyboardStudioV391Helper.formatLiveHeightSummary(livePortraitMetrics, cardLang),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = tr(
                                "语音、全键与工具面板共享此高度",
                                "Voice, QWERTY & tool panels share this height",
                                "語音、全鍵與工具面板共享此高度"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 卡片 3：常用习惯（模糊音 + 长按空格 + 中/英键位置 + 默认开启中文）
        MochiGroupedCard {
            Text(
                text = tr("常用习惯", "Typing Habits", "常用習慣"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (!isEnglishQwertyActive && isolationKind == SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN) {
                var showFuzzyMatrix by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(searchController?.expandRequestToken) {
                    if (searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_FUZZY_MATRIX) == true) {
                        showFuzzyMatrix = true
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .settingSearchAnchor(SettingAnchorId.KB_FUZZY_PINYIN, cornerRadius = 12.dp)
                ) {
                    PreferenceSwitchRow(
                        title = tr("模糊音", "Fuzzy Pinyin", "模糊音"),
                        subtitle = if (fuzzyCfg.enabled) {
                            tr(
                                "已开启 ${fuzzyCfg.activePairCount} 组平翘舌与前后鼻音规则",
                                "${fuzzyCfg.activePairCount} fuzzy Pinyin pair(s) active",
                                "已開啟 ${fuzzyCfg.activePairCount} 組平翹舌與前後鼻音規則"
                            )
                        } else {
                            tr(
                                "支持 z/zh、an/ang、n/l 等 11 组声韵母",
                                "Configurable z/zh, an/ang, n/l & 11 syllable pairs",
                                "支援 z/zh、an/ang、n/l 等 11 組聲韻母"
                            )
                        },
                        checked = fuzzyCfg.enabled,
                        onCheckedChange = { enabled ->
                            applyNextFuzzyConfig(fuzzyCfg.copy(enabled = enabled))
                        }
                    )

                    SmoothDisclosure(expanded = fuzzyCfg.enabled) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(ContinuousRoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                    .clickable { showFuzzyMatrix = !showFuzzyMatrix }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = tr("声韵母模糊规则细项", "Fuzzy Syllable Pairs", "聲韻母模糊規則細項"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = tr(
                                        "已开启 ${fuzzyCfg.activePairCount} 组 ${if (showFuzzyMatrix) "▴" else "▸"}",
                                        "${fuzzyCfg.activePairCount} active ${if (showFuzzyMatrix) "▴" else "▸"}",
                                        "已開啟 ${fuzzyCfg.activePairCount} 組 ${if (showFuzzyMatrix) "▴" else "▸"}"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TypeFreeEmerald
                                )
                            }

                            SmoothDisclosure(expanded = showFuzzyMatrix) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp)
                                        .clip(ContinuousRoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val allRetroChecked = fuzzyCfg.zhZ && fuzzyCfg.chC && fuzzyCfg.shS
                                    val allNasalChecked = fuzzyCfg.anAng && fuzzyCfg.enEng && fuzzyCfg.inIng && fuzzyCfg.ianIang && fuzzyCfg.uanUang
                                    AlignedSelectionGrid(
                                        items = listOf(
                                            Triple(
                                                tr("一键平翘舌", "All Retroflex", "一鍵平翹舌"),
                                                allRetroChecked
                                            ) {
                                                val target = !allRetroChecked
                                                applyNextFuzzyConfig(fuzzyCfg.copy(zhZ = target, chC = target, shS = target))
                                            },
                                            Triple(
                                                tr("一键前后鼻音", "All Nasal Finals", "一鍵前後鼻音"),
                                                allNasalChecked
                                            ) {
                                                val target = !allNasalChecked
                                                applyNextFuzzyConfig(
                                                    fuzzyCfg.copy(
                                                        anAng = target,
                                                        enEng = target,
                                                        inIng = target,
                                                        ianIang = target,
                                                        uanUang = target
                                                    )
                                                )
                                            }
                                        ),
                                        columns = 2,
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 6.dp
                                    ) { (presetLabel, presetChecked, onTogglePreset), itemModifier ->
                                        AlignedOptionTile(
                                            label = presetLabel,
                                            selected = presetChecked,
                                            onClick = onTogglePreset,
                                            modifier = itemModifier,
                                            minHeight = 36.dp
                                        )
                                    }

                                    Text(
                                        text = tr("声母模糊", "Initials", "聲母模糊"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val initialPairs = listOf(
                                        Triple("z ⇄ zh", fuzzyCfg.zhZ) { v: Boolean -> fuzzyCfg.copy(zhZ = v) },
                                        Triple("c ⇄ ch", fuzzyCfg.chC) { v: Boolean -> fuzzyCfg.copy(chC = v) },
                                        Triple("s ⇄ sh", fuzzyCfg.shS) { v: Boolean -> fuzzyCfg.copy(shS = v) },
                                        Triple("n ⇄ l", fuzzyCfg.nL) { v: Boolean -> fuzzyCfg.copy(nL = v) },
                                        Triple("f ⇄ h", fuzzyCfg.fH) { v: Boolean -> fuzzyCfg.copy(fH = v) },
                                        Triple("r ⇄ l", fuzzyCfg.rL) { v: Boolean -> fuzzyCfg.copy(rL = v) }
                                    )
                                    AlignedSelectionGrid(
                                        items = initialPairs,
                                        columns = 3,
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 6.dp
                                    ) { (label, checked, updater), itemModifier ->
                                        AlignedOptionTile(
                                            label = label,
                                            selected = checked,
                                            onClick = { applyNextFuzzyConfig(updater(!checked)) },
                                            modifier = itemModifier,
                                            minHeight = 36.dp
                                        )
                                    }

                                    Text(
                                        text = tr("韵母模糊", "Finals", "韻母模糊"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val finalPairs = listOf(
                                        Triple("an ⇄ ang", fuzzyCfg.anAng) { v: Boolean -> fuzzyCfg.copy(anAng = v) },
                                        Triple("en ⇄ eng", fuzzyCfg.enEng) { v: Boolean -> fuzzyCfg.copy(enEng = v) },
                                        Triple("in ⇄ ing", fuzzyCfg.inIng) { v: Boolean -> fuzzyCfg.copy(inIng = v) },
                                        Triple("ian ⇄ iang", fuzzyCfg.ianIang) { v: Boolean -> fuzzyCfg.copy(ianIang = v) },
                                        Triple("uan ⇄ uang", fuzzyCfg.uanUang) { v: Boolean -> fuzzyCfg.copy(uanUang = v) }
                                    )
                                    AlignedSelectionGrid(
                                        items = finalPairs,
                                        columns = 3,
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 6.dp
                                    ) { (label, checked, updater), itemModifier ->
                                        AlignedOptionTile(
                                            label = label,
                                            selected = checked,
                                            onClick = { applyNextFuzzyConfig(updater(!checked)) },
                                            modifier = itemModifier,
                                            minHeight = 36.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingSearchAnchor(SettingAnchorId.KB_SPACE_LONG_PRESS, cornerRadius = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${tr("长按空格键动作", "Spacebar Long-Press", "長按空白鍵動作")} · ${KeyboardStudioV391Helper.spaceLongPressOptionLabel(settings.spaceLongPressAction, cardLang)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = tr(
                        "上滑空格或空闲点 Shift 随时切中英",
                        "Swipe up Space or tap Shift anytime for CN/EN",
                        "上滑空白鍵或空閒點 Shift 隨時切中英"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val spaceLongPressOptions = listOf(
                    SpaceLongPressAction.VOICE_HOLD,
                    SpaceLongPressAction.TOGGLE_LANGUAGE
                )
                SpringSegmentedControl(
                    options = spaceLongPressOptions.map { action ->
                        KeyboardStudioV391Helper.spaceLongPressOptionLabel(action, cardLang)
                    },
                    selectedIndex = spaceLongPressOptions.indexOf(settings.spaceLongPressAction).coerceAtLeast(0),
                    onSelect = { idx ->
                        val picked = spaceLongPressOptions.getOrElse(idx) { SpaceLongPressAction.VOICE_HOLD }
                        repository.updateSettings { it.copy(spaceLongPressAction = picked) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    compact = true
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingSearchAnchor(SettingAnchorId.KB_LANGUAGE_KEY_ALIGNMENT, cornerRadius = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isLeftAligned = settings.languageKeyAlignment == com.typefree.ime.ime.LanguageKeyAlignment.LEFT_ALIGNED
                Text(
                    text = tr("中 / 英切换键位置", "CN / EN Toggle Key Position", "中 / 英切換鍵位置"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = tr(
                        "统一 9 键与 26 键底排的物理同位",
                        "Keep CN/EN key in the same bottom-row slot",
                        "統一 9 鍵與 26 鍵底排的實體同位"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val langKeyOptions = listOf(
                    com.typefree.ime.ime.LanguageKeyAlignment.LEFT_ALIGNED to tr(
                        "左二格 · 默认",
                        "Slot 2 Left · Default",
                        "左二格 · 預設"
                    ),
                    com.typefree.ime.ime.LanguageKeyAlignment.RIGHT_ALIGNED to tr(
                        "右侧 · 紧邻回车",
                        "Right · Next to Enter",
                        "右側 · 緊鄰換行"
                    )
                )
                SpringSegmentedControl(
                    options = langKeyOptions.map { it.second },
                    selectedIndex = langKeyOptions.indexOfFirst { it.first == settings.languageKeyAlignment }.coerceAtLeast(0),
                    onSelect = { idx ->
                        val picked = langKeyOptions.getOrElse(idx) { langKeyOptions.first() }.first
                        repository.updateSettings { it.copy(languageKeyAlignment = picked) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    compact = true
                )
                if (!isLeftAligned && settings.codetableFiveKeyBottomRow) {
                    Text(
                        text = tr(
                            "提示：四码 5 键底排隐藏独立中/英键，可上滑空格切换",
                            "Note: 5-Key Bottom Row hides CN/EN key; swipe up Space",
                            "提示：四碼 5 鍵底排隱藏獨立中/英鍵，可上滑空白鍵切換"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("打字面板默认开启中文", "Default QWERTY to Chinese", "打字面板預設開啟中文"),
                subtitle = tr(
                    "未记忆上次模式时，默认进入中文输入态",
                    "Start QWERTY in Chinese when mode memory is off",
                    "未記憶上次模式時，預設進入中文輸入態"
                ),
                checked = settings.flypyEnabled,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(flypyEnabled = enabled) }
                },
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DEFAULT_CHINESE)
            )
        }

        // 卡片 4：底部默认折叠「高级调优」（收纳子词库分库、固定排第一的词 / 屏蔽词、多码/生僻字分层、低频布局与英文辅助）
        SummaryCollapsibleCard(
            title = tr("高级调优", "Advanced Tuning", "進階調校"),
            leadingBadge = null,
            summary = tr("子词库、置顶/屏蔽词与熟手项", "Sub-dicts, pin/block & expert options", "子詞庫、置頂/封鎖詞與熟手項"),
            expanded = advancedTuningExpanded,
            onToggle = { advancedTuningExpanded = !advancedTuningExpanded }
        ) {
            // 1. 分类子词库、生僻字分层与固定排第一的词 / 屏蔽词入口
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ContinuousRoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                    .clickable { onGoToDictTab() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = tr(
                            "分类子词库、生僻字分层与置顶/屏蔽词",
                            "Sub-Dicts, Rare-Char Layers & Pin/Block",
                            "分類子詞庫、生僻字分層與置頂/封鎖詞"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = tr(
                            "管理分库、生僻字分层与固定排第一的词 / 屏蔽词",
                            "Manage sub-dicts, rare layers & Pin-to-1st / Block",
                            "管理分庫、生僻字分層與固定排第一的詞 / 封鎖詞"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = tr("去管理 ›", "Manage ›", "去管理 ›"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            // 2. 当前方案的专业调优开关
            when (isolationKind) {
                SchemeIsolationKind.XIAOHE_YINXING -> {
                    PreferenceSwitchRow(
                        title = tr(
                            "四码 5 键底排（宽次选 ,）",
                            "5-Key Bottom Row (Wide ',' 2nd Choice)",
                            "四碼 5 鍵底排（寬次選 ,）"
                        ),
                        subtitle = KeyboardStudioV391Helper.fiveKeyBottomRowSubtitle(
                            spaceLongPressAction = settings.spaceLongPressAction,
                            lang = appLang
                        ),
                        checked = settings.codetableFiveKeyBottomRow,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(codetableFiveKeyBottomRow = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_FIVE_KEY_BOTTOM_ROW)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "长按句号进入 ' 临时双拼",
                            "Hold Period for Temporary Shuangpin (')",
                            "長按句號進入 ' 臨時雙拼"
                        ),
                        subtitle = tr(
                            "空闲长按句号临时小鹤双拼，上屏自动还原",
                            "Hold period when idle for one-turn Shuangpin",
                            "空閒長按句號臨時小鶴雙拼，上屏自動還原"
                        ),
                        checked = settings.flypyPeriodHoldTempShuangpin,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(flypyPeriodHoldTempShuangpin = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_PERIOD_HOLD_TEMP_SHUANGPIN)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "候选态「, / .」选次选 / 三选",
                            "Select 2nd / 3rd Candidate with ',' / '.'",
                            "候選態「, / .」選次選 / 三選"
                        ),
                        subtitle = tr(
                            "重码时逗号选次选、句号选三选",
                            "',' commits 2nd and '.' commits 3rd on collisions",
                            "重碼時逗號選次選、句號選三選"
                        ),
                        checked = settings.flypyCommaPeriodQuickSelect,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(flypyCommaPeriodQuickSelect = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_COMMA_PERIOD_QUICK_SELECT)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "/ 快捷菜单与小鹤 o* 指令",
                            "/ Quick Menu & Flypy 'o*' Commands",
                            "/ 快捷選單與小鶴 o* 指令"
                        ),
                        subtitle = tr(
                            "支持 /rq、/ai 及小鹤 orq、ofi 等快捷指令",
                            "Enable /rq, /ai & Flypy orq, ofi quick commands",
                            "支援 /rq、/ai 及小鶴 orq、ofi 等快捷指令"
                        ),
                        checked = settings.xiaoheDirectCommandsEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(xiaoheDirectCommandsEnabled = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_XIAOHE_DIRECT_COMMANDS)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "空码二简逆切分",
                            "Empty-Code 2-Brief Fallback Split",
                            "空碼二簡逆切分"
                        ),
                        subtitle = tr(
                            "4 码空码自动按 2+(1~2) 切分加速连打",
                            "Split unmatched 4-code as 2+(1~2) brief words",
                            "4 碼空碼自動按 2+(1~2) 切分加速連打"
                        ),
                        checked = settings.xiaoheReverseSplitEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(xiaoheReverseSplitEnabled = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_XIAOHE_EMPTY_CODE_RULES)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    val currentNatLimit = settings.xiaoheNaturalContinuationLimit
                        .coerceIn(1, com.typefree.ime.data.MAX_NATURAL_CONTINUATION_LIMIT)
                    PreferenceSwitchRow(
                        title = tr(
                            "空码多条原序顺延",
                            "Empty-Code Prefix Continuation",
                            "空碼多條原序順延"
                        ),
                        subtitle = tr(
                            "空码时顺延展示最多 ${currentNatLimit} 条长编码词",
                            "Show up to $currentNatLimit prefix-matched words on empty codes",
                            "空碼時順延顯示最多 ${currentNatLimit} 條長編碼詞"
                        ),
                        checked = settings.xiaoheNaturalContinuationEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(xiaoheNaturalContinuationEnabled = enabled) }
                        }
                    )
                    if (settings.xiaoheNaturalContinuationEnabled) {
                        AlignedSelectionGrid(
                            items = com.typefree.ime.data.NATURAL_CONTINUATION_LIMIT_OPTIONS,
                            columns = 3,
                            horizontalSpacing = 6.dp,
                            verticalSpacing = 6.dp
                        ) { count, itemModifier ->
                            val selected = currentNatLimit == count
                            val label = if (count == com.typefree.ime.data.DEFAULT_NATURAL_CONTINUATION_LIMIT) {
                                tr("${count} 条 · 默认", "$count · Default", "${count} 條 · 預設")
                            } else {
                                tr("${count} 条", "$count items", "${count} 條")
                            }
                            AlignedOptionTile(
                                label = label,
                                selected = selected,
                                onClick = {
                                    repository.updateSettings {
                                        it.copy(xiaoheNaturalContinuationLimit = count)
                                    }
                                },
                                modifier = itemModifier,
                                minHeight = 36.dp
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "双层自动造词",
                            "2-Tier Auto Phrase Coining",
                            "雙層自動造詞"
                        ),
                        subtitle = tr(
                            "首次拆打新词进入临时候选，累计使用满 3 次自动收录至个人词库",
                            "Stage new phrases locally on 1st composition; auto-save after 3 uses",
                            "首次拆打新詞進入臨時候選，累計使用滿 3 次自動收錄至個人詞庫"
                        ),
                        checked = settings.codetableTwoTierAutoPhraseEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(codetableTwoTierAutoPhraseEnabled = enabled) }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "形码 Shift 大写临时英文",
                            "Shift+Uppercase Temporary English",
                            "形碼 Shift 大寫臨時英文"
                        ),
                        subtitle = tr(
                            "空闲按 Shift+字母直接进入单次英文输入与补全（上屏保持中文）",
                            "Start single-shot English input & completion with Shift+Letter",
                            "空閒按 Shift+字母直接進入單次英文輸入與補全（上屏保持中文）"
                        ),
                        checked = settings.leadingUppercaseTempEnglishEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(leadingUppercaseTempEnglishEnabled = enabled) }
                        }
                    )
                }

                SchemeIsolationKind.CUSTOM_CODETABLE -> {
                    PreferenceSwitchRow(
                        title = tr(
                            "四码 5 键底排（宽次选 ,）",
                            "5-Key Bottom Row (Wide ',' 2nd Choice)",
                            "四碼 5 鍵底排（寬次選 ,）"
                        ),
                        subtitle = KeyboardStudioV391Helper.fiveKeyBottomRowSubtitle(
                            spaceLongPressAction = settings.spaceLongPressAction,
                            lang = appLang
                        ),
                        checked = settings.codetableFiveKeyBottomRow,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(codetableFiveKeyBottomRow = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_FIVE_KEY_BOTTOM_ROW)
                    )

                    if (activeProfile.schemaId == "flypy") {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        PreferenceSwitchRow(
                            title = tr(
                                "长按句号进入 ' 临时双拼",
                                "Hold Period for Temporary Shuangpin (')",
                                "長按句號進入 ' 臨時雙拼"
                            ),
                            subtitle = tr(
                                "空闲长按句号临时小鹤双拼，上屏自动还原",
                                "Hold period when idle for one-turn Shuangpin",
                                "空閒長按句號臨時小鶴雙拼，上屏自動還原"
                            ),
                            checked = settings.flypyPeriodHoldTempShuangpin,
                            onCheckedChange = { enabled ->
                                repository.updateSettings { it.copy(flypyPeriodHoldTempShuangpin = enabled) }
                            },
                            modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_PERIOD_HOLD_TEMP_SHUANGPIN)
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "候选态「, / .」选次选 / 三选",
                            "Select 2nd / 3rd Candidate with ',' / '.'",
                            "候選態「, / .」選次選 / 三選"
                        ),
                        subtitle = tr(
                            "重码时逗号选次选、句号选三选",
                            "',' commits 2nd and '.' commits 3rd on collisions",
                            "重碼時逗號選次選、句號選三選"
                        ),
                        checked = settings.flypyCommaPeriodQuickSelect,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(flypyCommaPeriodQuickSelect = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_COMMA_PERIOD_QUICK_SELECT)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "锁死码表原序",
                            "Lock Original Codetable Order",
                            "鎖死碼表原序"
                        ),
                        subtitle = tr(
                            "关闭动态调频，保持定长候选顺序不变",
                            "Disable frequency tuning to protect muscle memory",
                            "關閉動態調頻，保持定長候選順序不變"
                        ),
                        checked = settings.fixedCandidateOrder ?: true,
                        onCheckedChange = { fixed ->
                            repository.updateSettings { it.copy(fixedCandidateOrder = fixed) }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    val customNatLimit = settings.xiaoheNaturalContinuationLimit
                        .coerceIn(1, com.typefree.ime.data.MAX_NATURAL_CONTINUATION_LIMIT)
                    PreferenceSwitchRow(
                        title = tr(
                            "空码多条原序顺延",
                            "Empty-Code Prefix Continuation",
                            "空碼多條原序順延"
                        ),
                        subtitle = tr(
                            "空码时顺延展示最多 ${customNatLimit} 条长编码词",
                            "Show up to $customNatLimit prefix-matched words on empty codes",
                            "空碼時順延顯示最多 ${customNatLimit} 條長編碼詞"
                        ),
                        checked = settings.xiaoheNaturalContinuationEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(xiaoheNaturalContinuationEnabled = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_XIAOHE_EMPTY_CODE_RULES)
                    )
                    if (settings.xiaoheNaturalContinuationEnabled) {
                        AlignedSelectionGrid(
                            items = com.typefree.ime.data.NATURAL_CONTINUATION_LIMIT_OPTIONS,
                            columns = 3,
                            horizontalSpacing = 6.dp,
                            verticalSpacing = 6.dp
                        ) { count, itemModifier ->
                            val selected = customNatLimit == count
                            val label = if (count == com.typefree.ime.data.DEFAULT_NATURAL_CONTINUATION_LIMIT) {
                                tr("${count} 条 · 默认", "$count · Default", "${count} 條 · 預設")
                            } else {
                                tr("${count} 条", "$count items", "${count} 條")
                            }
                            AlignedOptionTile(
                                label = label,
                                selected = selected,
                                onClick = {
                                    repository.updateSettings {
                                        it.copy(xiaoheNaturalContinuationLimit = count)
                                    }
                                },
                                modifier = itemModifier,
                                minHeight = 36.dp
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "双层自动造词",
                            "2-Tier Auto Phrase Coining",
                            "雙層自動造詞"
                        ),
                        subtitle = tr(
                            "首次拆打新词进入临时候选，累计使用满 3 次自动收录至个人词库",
                            "Stage new phrases locally on 1st composition; auto-save after 3 uses",
                            "首次拆打新詞進入臨時候選，累計使用滿 3 次自動收錄至個人詞庫"
                        ),
                        checked = settings.codetableTwoTierAutoPhraseEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(codetableTwoTierAutoPhraseEnabled = enabled) }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "形码 Shift 大写临时英文",
                            "Shift+Uppercase Temporary English",
                            "形碼 Shift 大寫臨時英文"
                        ),
                        subtitle = tr(
                            "空闲按 Shift+字母直接进入单次英文输入与补全（上屏保持中文）",
                            "Start single-shot English input & completion with Shift+Letter",
                            "空閒按 Shift+字母直接進入單次英文輸入與補全（上屏保持中文）"
                        ),
                        checked = settings.leadingUppercaseTempEnglishEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(leadingUppercaseTempEnglishEnabled = enabled) }
                        }
                    )
                }

                SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN -> {
                    PreferenceSwitchRow(
                        title = tr(
                            "智能词频动态调频",
                            "Dynamic Word Frequency Learning",
                            "智慧詞頻動態調頻"
                        ),
                        subtitle = tr(
                            "按日常选词习惯自动提升常用词句权重",
                            "Boost frequently selected words automatically",
                            "按日常選詞習慣自動提升常用詞句權重"
                        ),
                        checked = !(settings.fixedCandidateOrder ?: false),
                        onCheckedChange = { dynamicFreq ->
                            repository.updateSettings { it.copy(fixedCandidateOrder = !dynamicFreq) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DYNAMIC_FREQUENCY)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    PreferenceSwitchRow(
                        title = tr(
                            "智能下一词联想预测",
                            "Smart Next-Word Prediction",
                            "智慧下一詞聯想預測"
                        ),
                        subtitle = tr(
                            "上屏后在候选条推荐高概率后续搭配",
                            "Suggest likely follow-up words after committing",
                            "上屏後在候選條推薦高機率後續搭配"
                        ),
                        checked = settings.predictionEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(predictionEnabled = enabled) }
                        },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_PREDICTION)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    val totalTypoRules = PinyinTypoCorrectionCatalog.ALL_RULES.size
                    val typoDisabledSet = draftTypoDisabledRuleIds.toSet()
                    val enabledTypoRules = (totalTypoRules - typoDisabledSet.size).coerceIn(0, totalTypoRules)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .settingSearchAnchor(SettingAnchorId.KB_PINYIN_TYPO_CORRECTION, cornerRadius = 12.dp)
                    ) {
                        PreferenceSwitchRow(
                            title = tr(
                                "全拼高频音节纠错",
                                "Full-Pinyin Syllable Typo Correction",
                                "全拼高頻音節糾錯"
                            ),
                            subtitle = tr(
                                "容错 ng→gn、ao→oa 等 26 键全拼高频误拼",
                                "Tolerates common 26-key full-Pinyin slips",
                                "容錯 ng→gn、ao→oa 等 26 鍵全拼高頻誤拼"
                            ),
                            checked = draftTypoCorrection,
                            onCheckedChange = { enabled ->
                                draftTypoCorrection = enabled
                            }
                        )

                        SmoothDisclosure(expanded = draftTypoCorrection) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(ContinuousRoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                        .clickable { showPinyinTypoRulesSheet = true }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = tr(
                                                "自定义音节纠偏规则",
                                                "Customize Typo-Correction Rules",
                                                "自訂音節糾偏規則"
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = tr(
                                                "已启用 $enabledTypoRules / $totalTypoRules 项 · 支持按单条勾选开关",
                                                "$enabledTypoRules / $totalTypoRules active · Toggle individual rules",
                                                "已啟用 $enabledTypoRules / $totalTypoRules 項 · 支援按單條勾選開關"
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = tr("选择规则 ›", "Rules ›", "選擇規則 ›"),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TypeFreeEmerald,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            // 3. 更多键面与交互细节（键帽顶部角标已唯一归口至「按键」子页）
            PreferenceSwitchRow(
                title = tr("顶部独立数字行 (1–0)", "Dedicated Top Number Row (1–0)", "頂部獨立數字列 (1–0)"),
                subtitle = tr(
                    "在 26 键与九键顶部常驻独立 1–0 数字行",
                    "Show a dedicated 1–0 number row above keys",
                    "在 26 鍵與九鍵頂部常駐獨立 1–0 數字列"
                ),
                checked = settings.qwertyShowNumberRow,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(qwertyShowNumberRow = enabled) }
                },
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_NUMBER_ROW)
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr(
                    "数字框自动弹九宫格数字盘",
                    "Auto-Open 9-Grid Number Pad",
                    "數字框自動彈九宮格數字盤"
                ),
                subtitle = tr(
                    "电话、金额框自动切九宫数字盘（跳过密码框）",
                    "Auto-open 3×4 number pad on numeric fields",
                    "電話、金額框自動切九宮數字盤（跳過密碼框）"
                ),
                checked = settings.autoPopNineGridOnNumericField,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(autoPopNineGridOnNumericField = enabled) }
                },
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_AUTO_NINE_GRID_NUMERIC)
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("上滑回退键清空输入框", "Swipe Up Backspace to Clear", "上滑退格鍵清空輸入框"),
                subtitle = tr(
                    "上滑回退一键清空输入，下滑回退可撤销恢复",
                    "Swipe up Backspace to clear; swipe down to undo",
                    "上滑退格一鍵清空輸入，下滑退格可復原"
                ),
                checked = settings.backspaceSwipeUpClearEnabled,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(backspaceSwipeUpClearEnabled = enabled) }
                },
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_BACKSPACE_SWIPE_CLEAR)
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("按键按下气泡放大预览", "Key-Press Magnifier Popup", "按鍵按下氣泡放大預覽"),
                subtitle = tr(
                    "按下字母或符号键时上方浮现放大气泡",
                    "Show tactile callout bubble above pressed keys",
                    "按下字母或符號鍵時上方浮現放大氣泡"
                ),
                checked = settings.qwertyKeyPopupPreview,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(qwertyKeyPopupPreview = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("始终显示键帽字符", "Always Show Keycap Legends", "始終顯示鍵帽字元"),
                subtitle = tr(
                    "无障碍兜底：使用无刻或盲打定位点皮肤时仍强制显示键面字母",
                    "Accessibility override: keep primary letters visible even on blank or homing-dots themes",
                    "無障礙兜底：使用無刻或盲打定位點皮膚時仍強制顯示鍵面字母"
                ),
                checked = settings.forceShowKeyLegends,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(forceShowKeyLegends = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr(
                    "输入框内嵌编码（隐藏悬浮编码条）",
                    "Inline Preedit in Input Box",
                    "輸入框內嵌編碼（隱藏懸浮編碼條）"
                ),
                subtitle = tr(
                    "打字编码直接嵌入输入框并隐藏键盘上方编码条；不兼容应用自动回退",
                    "Embed composing code inside the text box and hide the floating capsule; auto-falls back in incompatible apps",
                    "打字編碼直接嵌入輸入框並隱藏鍵盤上方編碼條；不相容應用自動回退"
                ),
                checked = settings.inlinePreeditEnabled,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(inlinePreeditEnabled = enabled) }
                },
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_INLINE_PREEDIT)
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr(
                    "顶栏最右侧显示「收起键盘」按钮",
                    "Show Hide-Keyboard Button on Top Bar",
                    "頂欄最右側顯示「收起鍵盤」按鈕"
                ),
                subtitle = tr(
                    "在顶栏语音键右侧常驻一键收起键盘图标，避免全面屏侧滑误触发页面返回",
                    "Keep a 1-tap dismiss button to the right of Voice on the top bar",
                    "在頂欄語音鍵右側常駐一鍵收起鍵盤圖示，避免全螢幕側滑誤觸返回"
                ),
                checked = settings.topBarShowHideKeyboard,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(topBarShowHideKeyboard = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr(
                    "顶栏常驻显示 AI 按钮文字标签",
                    "Always Show AI Button Text Labels",
                    "頂欄常駐顯示 AI 按鈕文字標籤"
                ),
                subtitle = tr(
                    "关闭时帮写仅显示无边框清爽大图标，输入或选中文字时自动展开「问AI / 改写」短胶囊",
                    "When off, Write shows a clean borderless icon and dynamically expands 'Ask AI / Edit' on context",
                    "關閉時幫寫僅顯示無邊框清爽大圖示，輸入或選中文字時自動展開「問AI / 改寫」短膠囊"
                ),
                checked = settings.topBarShowAiTextLabels,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(topBarShowAiTextLabels = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            // 4. 英文辅助与算式
            PreferenceSwitchRow(
                title = tr("英文句首与 I 自动大写", "English Smart Auto-Cap", "英文句首與 I 自動大寫"),
                subtitle = tr(
                    "句首、换行及句末后自动大写（跳过密码网址）",
                    "Auto-capitalize sentence starts & 'I' (skips URLs)",
                    "句首、換行及句末後自動大寫（跳過密碼網址）"
                ),
                checked = settings.englishAutoCap,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(englishAutoCap = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("英文缩写与高频拼写纠错", "English Typo Autocorrect", "英文縮寫與高頻拼寫糾錯"),
                subtitle = tr(
                    "空格自动修正 im→I'm 等，紧按退格立即还原",
                    "Auto-fix im→I'm & typos on Space; Backspace undoes",
                    "空白鍵自動修正 im→I'm 等，緊按退格立即還原"
                ),
                checked = settings.englishAutoCorrect,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(englishAutoCorrect = enabled) }
                },
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_ENGLISH_ASSIST)
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("英文模式词库联想", "English Word Suggestions", "英文模式詞庫聯想"),
                subtitle = tr(
                    "英文态输入 2 字母以上自动联想补全单词",
                    "Show instant English word completions as you type",
                    "英文態輸入 2 字母以上自動聯想補全單字"
                ),
                checked = settings.englishModeWordSuggestionEnabled,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(englishModeWordSuggestionEnabled = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("个人英文生词自动记忆", "Personal English Auto-Learn", "個人英文生詞自動記憶"),
                subtitle = tr(
                    "自动记住手打过的驼峰与专有英文词（如 WorkBuddy），在拼音与临时英文中补全",
                    "Silently learn repeated mixed-case & custom English words for Pinyin & temp-English recall",
                    "自動記住手打過的駝峰與專有英文詞（如 WorkBuddy），在拼音與臨時英文中補全"
                ),
                checked = settings.personalEnglishAutoLearnEnabled,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(personalEnglishAutoLearnEnabled = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("常用语免 / 内联展开", "Inline Common Phrases (No '/')", "常用語免 / 內聯展開"),
                subtitle = tr(
                    "直接输入短码即出常用语候选，大于 4 码短码自动豁免四码顶屏",
                    "Trigger common phrases without leading '/'; >4-char codes bypass 4-code auto-commit",
                    "直接輸入短碼即出常用語候選，大於 4 碼短碼自動豁免四碼頂屏"
                ),
                checked = settings.inlineSnippetCandidatesEnabled,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(inlineSnippetCandidatesEnabled = enabled) }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            PreferenceSwitchRow(
                title = tr("输入框算式自动提示", "Inline Math Calculator", "輸入框算式自動提示"),
                subtitle = tr(
                    "输入 125*8= 等算式时预测栏直出计算结果",
                    "Show instant results for inline math like 125*8=",
                    "輸入 125*8= 等算式時預測欄直出計算結果"
                ),
                checked = settings.passiveCalculatorEnabled,
                onCheckedChange = { enabled ->
                    repository.updateSettings { it.copy(passiveCalculatorEnabled = enabled) }
                },
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_PASSIVE_CALCULATOR)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
    }

    if (showCheatSheetDialog) {
        val customDisplay = formatCustomSchemaChipLabel(
            schemaId = activeProfile.schemaId,
            rawDisplayName = customSchemaName ?: activeProfile.displayName,
            lang = appLang
        )
        val pinyinLabel = AppStrings.inputSchemeLabel(
            settings.inputScheme,
            appLang,
            settings.doublePinyinLayout
        )
        val (dialogTitle, tips) = when (isolationKind) {
            SchemeIsolationKind.XIAOHE_YINXING -> tr(
                "小鹤音形手势速查",
                "Flypy Gesture Cheat Sheet",
                "小鶴音形手勢速查"
            ) to listOf(
                tr(
                    "编码与顶字：四码唯一自动上屏；第 5 码顶首选上屏；Shift 有码时清码",
                    "4-Code Auto-Commit: Unique 4-code commits automatically; 5th key pushes 1st choice; Shift clears code",
                    "編碼與頂字：四碼唯一自動上屏；第 5 碼頂首選上屏；Shift 有碼時清碼"
                ),
                tr(
                    "o* 快捷指令：orq 日期星期、ouj 时间、ofi 反查、oqm 全码字、odz 单字",
                    "o* Quick Commands: orq (date), ouj (time), ofi (reverse lookup), oqm (full-code), odz (single char)",
                    "o* 快捷指令：orq 日期星期、ouj 時間、ofi 反查、oqm 全碼字、odz 單字"
                ),
                tr(
                    "通配反查：长按 Z 输入 ` 反查（如 ji` 知音查形、`bo 知形查音）",
                    "Wildcard Lookup: Hold Z to type ` (e.g. ji` to look up shape by sound, `bo for sound by shape)",
                    "萬用字元反查：長按 Z 輸入 ` 反查（如 ji` 知音查形、`bo 知形查音）"
                ),
                tr(
                    "短语与快符：空闲态上滑句号（.）出 / 触发编码短语；空闲态上滑或长按逗号输入分号 ;（长按 L 输入冒号 ：）",
                    "Snippets & Symbols: Swipe up on '.' when idle for '/' snippets; swipe/hold ',' for ';' (hold L for ':')",
                    "短語與快符：空閒態上滑句號（.）出 / 觸發編碼短語；空閒態上滑或長按逗號輸入分號 ;"
                ),
                tr(
                    "中英切换：长按空格或点击顶栏中/英切换；上滑字母键快速输出对应符号",
                    "EN/中文 Toggle: Hold Space or tap EN/中 on top bar; swipe up on letter keys for quick symbols",
                    "中英切換：長按空白鍵或點擊頂欄中/英切換；上滑字母鍵快速輸出對應符號"
                ),
                tr(
                    "编辑操作：长按 A/X/C/V 全选/剪切/复制/粘贴；上滑 I 撤回，上滑 F 重复",
                    "Editing Shortcuts: Hold A/X/C/V for Select All/Cut/Copy/Paste; swipe up I to Undo, F to Redo",
                    "編輯操作：長按 A/X/C/V 全選/剪下/複製/貼上；上滑 I 復原，上滑 F 重複"
                )
            )
            SchemeIsolationKind.CUSTOM_CODETABLE -> tr(
                "$customDisplay 手势速查",
                "$customDisplay Cheat Sheet",
                "$customDisplay 手勢速查"
            ) to listOf(
                tr(
                    "定长与顶字：按当前码表方案规则上屏或第 5 码顶字上屏；Shift 有码时清码",
                    "Auto-Commit & Push: Follows active codetable rules or 5th-key push commit; Shift clears active code",
                    "定長與頂字：按目前碼表方案規則上屏或第 5 碼頂字上屏；Shift 有碼時清碼"
                ),
                tr(
                    "重码选词：候选态点击底排 , / . 快速选第 2 / 第 3 候选",
                    "2nd / 3rd Candidate: Tap ',' or '.' on bottom row while candidates are open",
                    "重碼選詞：候選態點擊底排 , / . 快速選第 2 / 第 3 候選"
                ),
                tr(
                    "编码短语：空闲态上滑句号（.）出 / 触发自定义编码短语（如 /sd）",
                    "Slash Snippets: Swipe up on '.' when idle to trigger '/code' snippets (e.g. /sd)",
                    "編碼短語：空閒態上滑句號（.）出 / 觸發自訂編碼短語（如 /sd）"
                ),
                tr(
                    "中英切换：长按空格或点击顶栏中/英按钮随时切换",
                    "EN/中文 Toggle: Hold Space or tap the top-bar EN/中 pill anytime",
                    "中英切換：長按空白鍵或點擊頂欄中/英按鈕隨時切換"
                ),
                tr(
                    "26 键上滑 / 长按：上滑出快符，长按 Q–P 出数字 1–0，A/X/C/V 编辑操作",
                    "Swipe & Long-Press: Swipe up for symbols, hold Q–P for 1–0, hold A/X/C/V for Select All/Cut/Copy/Paste",
                    "26 鍵上滑 / 長按：上滑出快符，長按 Q–P 出數字 1–0，A/X/C/V 編輯操作"
                )
            )
            SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN -> tr(
                "$pinyinLabel 手势速查",
                "$pinyinLabel Cheat Sheet",
                "$pinyinLabel 手勢速查"
            ) to listOf(
                tr(
                    "整句连打：连续输入拼音或小鹤双拼，空格上屏首选，数字或点选候选词",
                    "Sentence Typing: Type full phrases in Pinyin or Shuangpin; Space commits 1st candidate",
                    "整句連打：連續輸入拼音或小鶴雙拼，空白鍵上屏首選，數字或點選候選詞"
                ),
                tr(
                    "空格滑移选词与中英：长按空格切中/英，左右滑动空格移动光标",
                    "Spacebar Trackpad: Hold Space to toggle EN/中; slide left/right on Space to move cursor",
                    "空白鍵滑移與中英：長按空白鍵切中/英，左右滑動空白鍵移動游標"
                ),
                tr(
                    "编码短语：空闲态上滑句号（.）出 / 触发自定义编码短语（如 /sd、/yx）",
                    "Slash Snippets: Swipe up on '.' when idle to expand '/code' snippets (e.g. /sd, /yx)",
                    "編碼短語：空閒態上滑句號（.）出 / 觸發自訂編碼短語（如 /sd、/yx）"
                ),
                tr(
                    "26 键上滑 / 长按：上滑字母键出快捷符号，长按 Q–P 出数字 1–0",
                    "Swipe & Long-Press: Swipe up on letters for symbols; hold Q–P for numbers 1–0",
                    "26 鍵上滑 / 長按：上滑字母鍵出快捷符號，長按 Q–P 出數字 1–0"
                ),
                tr(
                    "编辑与撤回：长按 A/X/C/V 全选/剪切/复制/粘贴；上滑 I 撤回上屏",
                    "Edit & Undo: Hold A/X/C/V for Select All/Cut/Copy/Paste; swipe up on I to undo commit",
                    "編輯與復原：長按 A/X/C/V 全選/剪下/複製/貼上；上滑 I 復原上屏"
                )
            )
        }
        AlertDialog(
            onDismissRequest = { showCheatSheetDialog = false },
            title = { Text(dialogTitle) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    tips.forEach { tip ->
                        Text(
                            text = "• $tip",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCheatSheetDialog = false }) {
                    Text(tr("知道了", "Got it", "知道了"))
                }
            }
        )
    }

    if (showDoublePinyinSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showDoublePinyinSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("双拼键位方案", "Shuangpin Layout", "雙拼鍵位方案"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = tr(
                            "6 种主流键位共用雾凇词库，点选后立即生效",
                            "All 6 layouts share the Rime-Ice lexicon and apply immediately",
                            "6 種主流鍵位共用霧凇詞庫，點選後立即生效"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ContinuousRoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val layouts = com.typefree.ime.data.DoublePinyinLayout.entries
                        layouts.forEachIndexed { index, layout ->
                            val selectedDp = settings.doublePinyinLayout == layout
                            val baseLabel = AppStrings.doublePinyinLayoutLabel(layout, appLang)
                            val rowTitle = if (layout.usesSemicolonKey) "$baseLabel (;)" else baseLabel
                            val rowSubtitle = if (layout.usesSemicolonKey) {
                                tr("自动补 L 右侧「;」键（27 键）", "Auto ';' key on Row 2 (27-key)", "自動補 L 右側「;」鍵（27 鍵）")
                            } else {
                                tr("标准 26 键 · 共用雾凇词库", "Standard 26-key · Shared lexicon", "標準 26 鍵 · 共用霧凇詞庫")
                            }
                            SubSchemeSheetRadioRow(
                                title = rowTitle,
                                subtitle = rowSubtitle,
                                subtitleHighlight = layout.usesSemicolonKey,
                                selected = selectedDp,
                                onClick = {
                                    repository.updateSettings {
                                        it.copy(
                                            inputScheme = InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                                            doublePinyinLayout = layout,
                                            lastQwertyIsChinese = true
                                        )
                                    }
                                    dpScope.launch(Dispatchers.IO) {
                                        runCatching {
                                            TypeFreeApp.instance.rimeInputEngine.setInputScheme(
                                                InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                                                layout
                                            )
                                        }
                                    }
                                    showDoublePinyinSheet = false
                                }
                            )
                            if (index < layouts.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showCodetableSchemaSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCodetableSchemaSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("选择形码 / 音形方案", "Select Shape / Flypy Schema", "選擇形碼 / 音形方案"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = tr(
                            "点选即切换输入方案，支持内置小鹤与已安装的开源 Rime 码表",
                            "Tap to switch between built-in Flypy and installed open Rime schemas",
                            "點選即切換輸入方案，支援內建小鶴與已安裝的開源 Rime 碼表"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ContinuousRoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        var renderedAny = false
                        if (!hideBuiltinFlypyTable) {
                            renderedAny = true
                            SubSchemeSheetRadioRow(
                                title = tr("小鹤音形", "Flypy 4-Code", "小鶴音形"),
                                subtitle = tr("内置四码音形引擎", "Built-in 4-code Flypy engine", "內建四碼音形引擎"),
                                subtitleHighlight = false,
                                selected = settings.inputScheme == InputScheme.FLYPY_TABLE,
                                onClick = {
                                    onSwitchScheme(InputScheme.FLYPY_TABLE)
                                    showCodetableSchemaSheet = false
                                }
                            )
                        }
                        installedCustomSchemas.forEachIndexed { index, customItem ->
                            if (renderedAny || index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                                )
                            }
                            renderedAny = true
                            val selected = (settings.inputScheme == InputScheme.RIME_CUSTOM &&
                                activeCustomSchemaId == customItem.schemaId) ||
                                (customItem.schemaId == "flypy" && settings.inputScheme == InputScheme.FLYPY_TABLE)
                            val rowTitle = formatCustomSchemaChipLabel(
                                schemaId = customItem.schemaId,
                                rawDisplayName = customItem.displayName,
                                lang = appLang
                            )
                            SubSchemeSheetRadioRow(
                                title = rowTitle,
                                subtitle = customItem.schemaId,
                                subtitleHighlight = false,
                                selected = selected,
                                onClick = {
                                    onSelectCustomSchema(customItem.schemaId)
                                    showCodetableSchemaSheet = false
                                }
                            )
                        }
                    }
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ContinuousRoundedCornerShape(14.dp))
                        .clickable {
                            showCodetableSchemaSheet = false
                            onGoToDictTab()
                        },
                    shape = ContinuousRoundedCornerShape(14.dp),
                    color = TypeFreeEmerald.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, TypeFreeEmerald.copy(alpha = 0.30f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = tr("前往词库安装更多方案", "Install more schemas in Dictionaries", "前往詞庫安裝更多方案"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TypeFreeEmerald
                        )
                        Text(
                            text = tr("去词库安装 ›", "More in Dicts ›", "去詞庫安裝 ›"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = TypeFreeEmerald,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showPinyinTypoRulesSheet) {
        PinyinTypoRulesSheet(
            disabledRuleIds = draftTypoDisabledRuleIds,
            onUpdateDisabledRuleIds = { nextDisabled ->
                draftTypoDisabledRuleIds = PinyinTypoCorrectionCatalog.normalizeRuleIds(nextDisabled)
            },
            onDismiss = { showPinyinTypoRulesSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PinyinTypoRulesSheet(
    disabledRuleIds: List<String>,
    onUpdateDisabledRuleIds: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val normalizedDisabled = remember(disabledRuleIds) {
        PinyinTypoCorrectionCatalog.normalizeRuleIds(disabledRuleIds)
    }
    val disabledSet = remember(normalizedDisabled) { normalizedDisabled.toHashSet() }
    val totalCount = PinyinTypoCorrectionCatalog.ALL_RULES.size
    val enabledCount = (totalCount - disabledSet.size).coerceIn(0, totalCount)
    val safeExtraRules = PinyinTypoCorrectionCatalog.SAFE_EXTRA_RULES
    val classicRules = PinyinTypoCorrectionCatalog.CLASSIC_RULES
    val safeEnabled = safeExtraRules.count { it.id !in disabledSet }
    val classicEnabled = classicRules.count { it.id !in disabledSet }
    val hasDisabled = disabledSet.isNotEmpty()

    fun toggleRule(ruleId: String) {
        val next = if (ruleId in disabledSet) {
            normalizedDisabled.filterNot { it == ruleId }
        } else {
            normalizedDisabled + ruleId
        }
        onUpdateDisabledRuleIds(PinyinTypoCorrectionCatalog.normalizeRuleIds(next))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 10.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = tr(
                        "全拼安全音节纠偏 ($enabledCount/$totalCount)",
                        "Full-Pinyin Typo Rules ($enabledCount/$totalCount)",
                        "全拼安全音節糾偏 ($enabledCount/$totalCount)"
                    ),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    onClick = {
                        onUpdateDisabledRuleIds(
                            if (hasDisabled) emptyList() else PinyinTypoCorrectionCatalog.ALL_RULE_IDS
                        )
                    },
                    shape = CircleShape,
                    color = if (hasDisabled) {
                        TypeFreeEmerald.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (hasDisabled) {
                            TypeFreeEmerald.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
                        }
                    )
                ) {
                    Text(
                        text = if (hasDisabled) {
                            tr("恢复全开", "Enable All", "恢復全開")
                        } else {
                            tr("全部取消", "Disable All", "全部取消")
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (hasDisabled) {
                            TypeFreeEmerald
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = tr("关闭", "Close", "關閉"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = tr(
                    "仅作用于 26 键全拼（雾凇），勾选即启用，取消勾选即单独禁用；变更自动同步至其他设备",
                    "Applies to 26-key Full-Pinyin (Rime-Ice) only. Toggle individual rules; synced across devices.",
                    "僅作用於 26 鍵全拼（霧凇），勾選即啟用，取消勾選即單獨停用；變更自動同步至其他裝置"
                ),
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = tr(
                        "高频零冲突扩展 ($safeEnabled/${safeExtraRules.size})",
                        "High-Frequency Safe Extra ($safeEnabled/${safeExtraRules.size})",
                        "高頻零衝突擴充 ($safeEnabled/${safeExtraRules.size})"
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                AlignedSelectionGrid(
                    items = safeExtraRules,
                    columns = 2,
                    horizontalSpacing = 8.dp,
                    verticalSpacing = 8.dp
                ) { rule, itemModifier ->
                    AlignedOptionTile(
                        label = rule.label,
                        subtitle = rule.example,
                        selected = rule.id !in disabledSet,
                        onClick = { toggleRule(rule.id) },
                        modifier = itemModifier,
                        minHeight = 52.dp
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = tr(
                        "经典音节换位 ($classicEnabled/${classicRules.size})",
                        "Classic Syllable Transpositions ($classicEnabled/${classicRules.size})",
                        "經典音節換位 ($classicEnabled/${classicRules.size})"
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                AlignedSelectionGrid(
                    items = classicRules,
                    columns = 2,
                    horizontalSpacing = 8.dp,
                    verticalSpacing = 8.dp
                ) { rule, itemModifier ->
                    AlignedOptionTile(
                        label = rule.label,
                        subtitle = rule.example,
                        selected = rule.id !in disabledSet,
                        onClick = { toggleRule(rule.id) },
                        modifier = itemModifier,
                        minHeight = 52.dp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun SubSchemeSummaryRow(
    eyebrow: String,
    activeTitle: String,
    subtitle: String,
    subtitleHighlight: Boolean,
    actionLabel: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = ContinuousRoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = eyebrow,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(TypeFreeEmerald)
                    )
                    Text(
                        text = activeTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (subtitleHighlight) TypeFreeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = TypeFreeEmerald,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun SubSchemeSheetRadioRow(
    title: String,
    subtitle: String,
    subtitleHighlight: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) TypeFreeEmerald.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) TypeFreeEmerald else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (subtitleHighlight) TypeFreeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(if (selected) TypeFreeEmerald else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (selected) TypeFreeEmerald else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun SchemeGridOptionTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(ContinuousRoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = ContinuousRoundedCornerShape(14.dp),
        color = if (selected) {
            TypeFreeEmerald.copy(alpha = 0.11f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                TypeFreeEmerald
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(TypeFreeEmerald)
                    )
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun KeyboardGestureAndSnippetsPane(
    repository: AppRepository,
    settings: AppSettings,
    activeSchemaId: String,
    initialModeTab: Int = 0
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 区块 1：26 键 / 9 键按键与手势、; 快符可视化编辑器
        KeyGestureCustomizerCard(
            repository = repository,
            settings = settings,
            initialModeTab = initialModeTab,
            schemaId = activeSchemaId
        )

        // 区块 2：常用语与 / 快捷码
        LocalizedSlashSnippetsManagementSection(
            repository = repository,
            snippets = settings.snippets
        )

        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
private fun LocalizedSlashSnippetsManagementSection(
    @Suppress("UNUSED_PARAMETER") repository: AppRepository,
    snippets: List<SnippetEntry>
) {
    val context = LocalContext.current
    val enabledCount = snippets.count { it.enabled }
    val codedCount = snippets.count { SnippetMatcher.normalizeFlypyCode(it.flypyCode).isNotEmpty() }

    MochiGroupedCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ContinuousRoundedCornerShape(10.dp))
                .clickable { ClipboardAndPhrasesNavigator.openInHostApp(context) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = tr(
                        "常用语与 / 快捷码 ($enabledCount/${snippets.size})",
                        "Common Phrases & / Codes ($enabledCount/${snippets.size})",
                        "常用語與 / 快捷碼 ($enabledCount/${snippets.size})"
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = tr(
                        "已绑码 $codedCount 条 · 支持 26 键与九键 / 引导",
                        "$codedCount coded · Works on 26-key & 9-key /",
                        "已綁碼 $codedCount 條 · 支援 26 鍵與九鍵 / 引導"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = tr("前往管理 ›", "Manage ›", "前往管理 ›"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun KeyboardDictionaryPane(
    repository: AppRepository,
    settings: AppSettings,
    isolationKind: SchemeIsolationKind,
    activeProfile: SchemaProfile,
    rimeDeployState: RimeDeploymentState,
    onGoToQuickSymbols: () -> Unit = {}
) {
    val context = LocalContext.current
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    val rimeDataManager = remember { TypeFreeApp.instance.rimeDataManager }
    val metadataVersion by rimeDataManager.metadataVersion.collectAsState()
    val flypyDict by TypeFreeApp.instance.flypyDictionary.collectAsState()
    val statsRev by repository.dailyStatsRevision.collectAsState()
    val allSnapshot = remember(settings, statsRev) {
        repository.computeInsightsSnapshot(StatsTimeRange.ALL)
    }

    val schemaIdForCount = activeProfile.schemaId.ifBlank { "flypy" }
    var customUserPhraseCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(isolationKind, schemaIdForCount, rimeDeployState, metadataVersion) {
        customUserPhraseCount = if (isolationKind == SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN) {
            0
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val editor = rimeDataManager.getUserPhraseEditor(schemaIdForCount)
                    editor.listPhrases(isTopPinned = true).size + editor.listPhrases(isTopPinned = false).size
                }.getOrDefault(0)
            }
        }
    }

    val personalPredictionCount = allSnapshot.personalBigramCount + allSnapshot.personalTrigramCount
    val isCustomActive = remember(flypyDict) { FlypyDictionary.isCustomDictionaryActive(context) }
    val xiaoheSchemaInstalled = remember(rimeDeployState, metadataVersion) {
        rimeDataManager.hasXiaoheSchemaInstalled()
    }
    val isDeployingRime = rimeDeployState is RimeDeploymentState.Deploying
    val readyRimeState = rimeDeployState as? RimeDeploymentState.Ready
    val deployTaskId = (rimeDeployState as? RimeDeploymentState.Deploying)?.taskId
        ?: (rimeDeployState as? RimeDeploymentState.Error)?.taskId
    val isGrammarTask = deployTaskId?.startsWith("gram:") == true
    val isSchemaTask = deployTaskId?.startsWith("schema:") == true

    var lastReadyState by remember {
        mutableStateOf(rimeDeployState as? RimeDeploymentState.Ready)
    }
    LaunchedEffect(rimeDeployState) {
        if (rimeDeployState is RimeDeploymentState.Ready) {
            lastReadyState = rimeDeployState
        }
    }

    val hasFullIce = readyRimeState?.hasFullRimeIce ?: lastReadyState?.hasFullRimeIce ?: rimeDataManager.hasFullRimeIceDictionary()
    val hasExtIce = readyRimeState?.hasExtRimeIce ?: lastReadyState?.hasExtRimeIce ?: rimeDataManager.hasExtRimeIceDictionary()
    val hasTencentIce = readyRimeState?.hasTencentRimeIce ?: lastReadyState?.hasTencentRimeIce ?: rimeDataManager.hasTencentRimeIceDictionary()
    val hasBigCharset41448 = readyRimeState?.hasBigCharset41448 ?: lastReadyState?.hasBigCharset41448 ?: rimeDataManager.hasBigCharset41448Dictionary()
    val activeGrammarId = readyRimeState?.activeGrammarModelId ?: if (deployTaskId == "gram:remove") {
        lastReadyState?.activeGrammarModelId ?: rimeDataManager.installedGrammarModelId()
    } else {
        rimeDataManager.installedGrammarModelId()
    }

    val effectiveLexiconState: RimeDeploymentState = when {
        (rimeDeployState is RimeDeploymentState.Deploying || rimeDeployState is RimeDeploymentState.Error) &&
            (isGrammarTask || isSchemaTask) -> {
            lastReadyState ?: if (rimeDataManager.isReady) {
                RimeDeploymentState.Ready(
                    wordCount = rimeDataManager.rimeBridge.wordCount,
                    hasFullRimeIce = hasFullIce,
                    activeSchemaId = rimeDataManager.rimeBridge.activeSchemaId,
                    hasExtRimeIce = hasExtIce,
                    hasTencentRimeIce = hasTencentIce,
                    activeGrammarModelId = activeGrammarId,
                    hasBigCharset41448 = hasBigCharset41448
                )
            } else {
                RimeDeploymentState.Idle
            }
        }
        else -> rimeDeployState
    }
    val isLexiconCardDeploying = effectiveLexiconState is RimeDeploymentState.Deploying
    val isLexiconCardError = effectiveLexiconState is RimeDeploymentState.Error

    var showRimeImportDialog by remember { mutableStateOf(false) }
    var showRestoreConfirmDialog by remember { mutableStateOf(false) }
    var mountedPinyinDicts by remember { mutableStateOf<List<RimeDataManager.PinyinUserDictDescriptor>>(emptyList()) }
    var pinyinDictPreviewSpec by remember { mutableStateOf<CustomDictPreviewSpec?>(null) }

    val mountedPinyinEntryCount = remember(mountedPinyinDicts) {
        mountedPinyinDicts.sumOf { it.entryCount }
    }
    val customDictCount = allSnapshot.totalDictCount + if (isolationKind == SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN) {
        mountedPinyinEntryCount
    } else {
        customUserPhraseCount
    }

    fun refreshMountedPinyinDicts() {
        scope.launch {
            mountedPinyinDicts = withContext(Dispatchers.IO) {
                runCatching { rimeDataManager.listPinyinUserDictDescriptors() }.getOrDefault(emptyList())
            }
        }
    }

    LaunchedEffect(rimeDeployState, metadataVersion) {
        refreshMountedPinyinDicts()
    }

    val pinyinUserDictPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val fileName = runCatching {
                        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                        }
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "custom_pinyin.dict.yaml"

                    val (stem, deployed) = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            rimeDataManager.importPinyinUserDict(
                                fileName,
                                stream,
                                settings.inputScheme,
                                settings.doublePinyinLayout
                            )
                        } ?: throw IllegalArgumentException(
                            AppStrings.pick(appLang, "无法读取所选词库文件", "Cannot read selected file", "無法讀取所選詞庫檔案")
                        )
                    }
                    refreshMountedPinyinDicts()
                    val count = (deployed as? RimeDeploymentState.Ready)?.wordCount ?: 0
                    Toast.makeText(
                        context,
                        AppStrings.pick(
                            appLang,
                            "✓ 已挂载自定义拼音词库「$stem」（全拼/双拼/九键通用，共 $count 词条）",
                            "✓ Mounted custom Pinyin dict \"$stem\" ($count total entries)",
                            "✓ 已掛載自訂拼音詞庫「$stem」（全拼/雙拼/九鍵通用，共 $count 詞條）"
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        AppStrings.pick(
                            appLang,
                            "导入拼音词库失败: ${e.message ?: "格式错误"}",
                            "Failed to import Pinyin dict: ${e.message ?: "Invalid format"}",
                            "匯入拼音詞庫失敗: ${e.message ?: "格式錯誤"}"
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val rimeZipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val importResult = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            rimeDataManager.importEnhancedSchemaPackage(stream)
                        } ?: throw IllegalArgumentException(
                            AppStrings.pick(appLang, "无法读取所选 ZIP 文件", "Cannot read selected ZIP file", "無法讀取所選 ZIP 檔案")
                        )
                    }
                    TypeFreeApp.instance.rimeInputEngine.setInputScheme(InputScheme.RIME_CUSTOM)
                    repository.updateSettings {
                        it.copy(
                            inputScheme = InputScheme.RIME_CUSTOM,
                            lastQwertyIsChinese = true
                        )
                    }
                    val label = importResult.displayName.ifBlank {
                        AppStrings.pick(appLang, "自定义 Rime 方案", "Custom Rime Schema", "自訂 Rime 方案")
                    }
                    Toast.makeText(
                        context,
                        AppStrings.pick(appLang, "✓ 已导入并部署「$label」", "✓ Imported & deployed \"$label\"", "✓ 已匯入並部署「$label」"),
                        Toast.LENGTH_LONG
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        AppStrings.pick(
                            appLang,
                            "导入 Rime 方案包失败: ${e.message ?: "格式错误"}",
                            "Failed to import Rime package: ${e.message ?: "Invalid format"}",
                            "匯入 Rime 方案包失敗: ${e.message ?: "格式錯誤"}"
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 卡片 1：紧凑合并卡（Rime 引擎就绪态 + 端侧输入资产三栏）
        MochiGroupedCard {
            val statusText = when (val st = effectiveLexiconState) {
                is RimeDeploymentState.Idle -> tr("Rime 引擎待部署", "Rime Engine: Idle", "Rime 引擎待部署")
                is RimeDeploymentState.Deploying -> if (appLang == AppLang.EN) "Deploying Rime lexicon…" else st.message
                is RimeDeploymentState.Ready -> {
                    val parts = buildList {
                        if (isolationKind == SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN) {
                            add(
                                when {
                                    st.hasFullRimeIce && st.hasExtRimeIce ->
                                        tr("完整雾凇", "Full Rime-Ice", "完整霧凇")
                                    st.hasFullRimeIce ->
                                        tr("雾凇基础", "Rime-Ice Base", "霧凇基礎")
                                    else ->
                                        tr("内置精简", "Built-in Compact", "內建精簡")
                                }
                            )
                            if (st.hasTencentRimeIce) add(tr("腾讯", "Tencent", "騰訊"))
                            if (st.hasBigCharset41448) add("41448")
                            if (!st.activeGrammarModelId.isNullOrBlank()) {
                                val gPreset = RimeDataManager.GRAMMAR_MODEL_PRESETS
                                    .firstOrNull { it.id == st.activeGrammarModelId }
                                val gName = if (gPreset != null) {
                                    localizedGrammarPresetName(gPreset, appLang)
                                } else {
                                    st.activeGrammarModelId
                                }
                                add("${tr("语法", "Grammar", "語法")}:$gName")
                            }
                        } else if (isolationKind == SchemeIsolationKind.XIAOHE_YINXING) {
                            add(tr("小鹤音形", "Flypy", "小鶴音形"))
                        } else {
                            add(
                                formatCustomSchemaChipLabel(
                                    schemaId = activeProfile.schemaId,
                                    rawDisplayName = activeProfile.displayName,
                                    lang = appLang
                                )
                            )
                        }
                    }
                    tr(
                        "Rime 就绪 · ${parts.joinToString(" · ")}",
                        "Rime Ready · ${parts.joinToString(" · ")}",
                        "Rime 就緒 · ${parts.joinToString(" · ")}"
                    )
                }
                is RimeDeploymentState.Error -> tr("Rime 异常：${st.message}", "Rime Error: ${st.message}", "Rime 異常：${st.message}")
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isLexiconCardDeploying) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp)
                    } else {
                        val dotColor = when {
                            isLexiconCardError -> MaterialTheme.colorScheme.error
                            effectiveLexiconState is RimeDeploymentState.Ready -> TypeFreeEmerald
                            else -> TypeFreeAmber
                        }
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isLexiconCardError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (effectiveLexiconState is RimeDeploymentState.Deploying) {
                    LinearProgressIndicator(
                        progress = { effectiveLexiconState.progress.coerceIn(0.02f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KeyboardAssetMetricTile(
                    label = tr("自定词条", "Custom Dict", "自訂詞條"),
                    value = SetupStatsHelper.formatCharCount(customDictCount, appLang),
                    unit = tr("条", "items", "條"),
                    modifier = Modifier.weight(1f)
                )
                KeyboardAssetMetricTile(
                    label = tr("私人联想", "L2 Phrases", "私人聯想"),
                    value = SetupStatsHelper.formatCharCount(personalPredictionCount, appLang),
                    unit = tr("条", "items", "條"),
                    modifier = Modifier.weight(1f)
                )
                KeyboardAssetMetricTile(
                    label = tr("短语省字", "Saved Chars", "短語省字"),
                    value = SetupStatsHelper.formatCharCount(allSnapshot.snippetSavedChars, appLang),
                    unit = tr("字", "chars", "字"),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (isolationKind != SchemeIsolationKind.PINYIN_OR_DOUBLE_PINYIN) {
            MochiGroupedCard(
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_CODETABLE_IMPORT, cornerRadius = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = TypeFreeIcons.KeyboardGrid,
                            contentDescription = null,
                            tint = TypeFreeEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = tr("码表词库与方案包", "Codetable & Schema Pack", "碼表詞庫與方案包"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = TypeFreeEmerald.copy(alpha = 0.14f)
                    ) {
                        val badgeLabel = if (isolationKind == SchemeIsolationKind.XIAOHE_YINXING) {
                            if (xiaoheSchemaInstalled) {
                                tr(
                                    "小鹤音形 (Rime 方案)",
                                    "Flypy (Rime Schema)",
                                    "小鶴音形 (Rime 方案)"
                                )
                            } else {
                                tr(
                                    "小鹤音形 (${flypyDict.codeCount} 编码)",
                                    "Flypy (${flypyDict.codeCount} codes)",
                                    "小鶴音形 (${flypyDict.codeCount} 編碼)"
                                )
                            }
                        } else {
                            val localizedName = formatCustomSchemaChipLabel(
                                schemaId = activeProfile.schemaId,
                                rawDisplayName = activeProfile.displayName,
                                lang = appLang
                            )
                            "$localizedName (${activeProfile.schemaId})"
                        }
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = TypeFreeEmerald,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            rimeZipPickerLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                        },
                        enabled = !isDeployingRime,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = tr("导入 Rime 方案包 (.zip)", "Import Rime (.zip)", "匯入 Rime 方案包 (.zip)"),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { showRimeImportDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = tr("导入 TSV 码表", "Import TSV Table", "匯入 TSV 碼表"),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (isCustomActive) {
                    TextButton(
                        onClick = { showRestoreConfirmDialog = true },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = tr("恢复内置默认开源词库", "Restore Built-in Open Dict", "恢復內建預設開源詞庫"),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            LocalizedCodetableAdvancedManagementCard(
                repository = repository,
                activeProfile = activeProfile,
                rimeDeployState = rimeDeployState,
                defaultExpanded = false,
                onGoToQuickSymbols = onGoToQuickSymbols
            )
        } else {
            // 卡片 2：雾凇拼音词库（标准分组列表行，消除按钮墙）
            MochiGroupedCard(
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_RIME_ICE, cornerRadius = 20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("雾凇拼音词库", "Rime-Ice Pinyin Lexicon", "霧凇拼音詞庫"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = tr(
                            "内置 8,200+ 联想与中英混输，按需追加扩展",
                            "Built-in CN/EN & collocations; add packs on demand",
                            "內建 8,200+ 聯想與中英混輸，按需追加擴充"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                // 行 1：完整雾凇扩展词库
                DictionaryPackageRow(
                    title = tr("完整雾凇扩展词库", "Full Rime-Ice Lexicon", "完整霧凇擴充詞庫"),
                    sizeBadge = "~16 MB",
                    installedBadge = if (hasFullIce && hasExtIce) tr("已装", "Installed", "已裝") else null,
                    subtitle = tr("基础、扩充与中英混输常用词", "Base, extended & mixed CN/EN words", "基礎、擴充與中英混輸常用詞"),
                    actionLabel = if (hasFullIce && hasExtIce) tr("更新", "Update", "更新") else tr("下载", "Download", "下載"),
                    isPrimaryAction = !(hasFullIce && hasExtIce),
                    enabled = !isDeployingRime,
                    onClick = {
                        scope.launch {
                            try {
                                val ready = rimeDataManager.downloadFullRimeIceDictionary()
                                val count = (ready as? RimeDeploymentState.Ready)?.wordCount ?: 0
                                Toast.makeText(
                                    context,
                                    AppStrings.pick(
                                        appLang,
                                        "✓ 完整雾凇扩展词库已部署 ($count 词条)",
                                        "✓ Full Rime-Ice lexicon deployed ($count entries)",
                                        "✓ 完整霧凇擴充詞庫已部署 ($count 詞條)"
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    AppStrings.pick(
                                        appLang,
                                        "雾凇词库下载失败: ${e.message ?: "请检查网络"}",
                                        "Rime-Ice download failed: ${e.message ?: "Check network"}",
                                        "霧凇詞庫下載失敗: ${e.message ?: "請檢查網路"}"
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                // 行 2：腾讯词向量扩展库
                DictionaryPackageRow(
                    title = tr("腾讯词向量扩展库", "Tencent Colloquial Corpus", "騰訊詞向量擴充庫"),
                    sizeBadge = "~17 MB",
                    installedBadge = if (hasTencentIce) tr("已装", "Installed", "已裝") else null,
                    subtitle = tr("补齐海量口语与流行词汇", "Adds colloquial & trending phrases", "補齊海量口語與流行詞彙"),
                    actionLabel = if (hasTencentIce) tr("卸载", "Remove", "解除安裝") else tr("下载", "Download", "下載"),
                    isPrimaryAction = !hasTencentIce,
                    enabled = !isDeployingRime,
                    onClick = {
                        scope.launch {
                            try {
                                if (hasTencentIce) {
                                    rimeDataManager.removeTencentRimeIceDictionary()
                                    Toast.makeText(
                                        context,
                                        AppStrings.pick(appLang, "已卸载腾讯词向量扩展库", "Removed Tencent corpus extension", "已解除安裝騰訊詞向量擴充庫"),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    val ready = rimeDataManager.downloadTencentRimeIceDictionary()
                                    val count = (ready as? RimeDeploymentState.Ready)?.wordCount ?: 0
                                    Toast.makeText(
                                        context,
                                        AppStrings.pick(appLang, "✓ 腾讯词向量扩展库已部署 ($count 词条)", "✓ Tencent corpus deployed ($count entries)", "✓ 騰訊詞向量擴充庫已部署 ($count 詞條)"),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    AppStrings.pick(appLang, "腾讯词库操作失败: ${e.message ?: "请检查网络"}", "Tencent corpus failed: ${e.message ?: "Check network"}", "騰訊詞庫操作失敗: ${e.message ?: "請檢查網路"}"),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                // 行 3：41448 通用大字集
                DictionaryPackageRow(
                    title = tr("41448 通用大字集", "41448 Big Charset", "41448 通用大字集"),
                    sizeBadge = "~0.4 MB",
                    installedBadge = if (hasBigCharset41448) tr("已启用", "Active", "已啟用") else null,
                    subtitle = tr("覆盖 4.6 万生僻姓氏与古籍汉字", "46k rare surnames & archaic CJK chars", "覆蓋 4.6 萬生僻姓氏與古籍漢字"),
                    actionLabel = if (hasBigCharset41448) tr("卸载", "Remove", "解除安裝") else tr("下载", "Download", "下載"),
                    isPrimaryAction = !hasBigCharset41448,
                    enabled = !isDeployingRime,
                    onClick = {
                        scope.launch {
                            try {
                                if (hasBigCharset41448) {
                                    rimeDataManager.removeBigCharset41448Dictionary()
                                    Toast.makeText(
                                        context,
                                        AppStrings.pick(
                                            appLang,
                                            "已卸载 41448 通用大字集，已恢复精简字表",
                                            "Removed 41448 Big Charset; restored compact character table",
                                            "已解除安裝 41448 通用大字集，已恢復精簡字表"
                                        ),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    val ready = rimeDataManager.downloadBigCharset41448Dictionary()
                                    val count = (ready as? RimeDeploymentState.Ready)?.wordCount ?: 0
                                    Toast.makeText(
                                        context,
                                        AppStrings.pick(
                                            appLang,
                                            "✓ 41448 通用大字集已启用 ($count 词条)",
                                            "✓ 41448 Big Charset enabled ($count entries)",
                                            "✓ 41448 通用大字集已啟用 ($count 詞條)"
                                        ),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    AppStrings.pick(
                                        appLang,
                                        "41448 大字集操作失败: ${e.message ?: "请检查网络"}",
                                        "41448 Big Charset failed: ${e.message ?: "Check network"}",
                                        "41448 大字集操作失敗: ${e.message ?: "請檢查網路"}"
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                // 行 4：自定义拼音词库（无 emoji + 已挂载芯片 + 样本助手）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .settingSearchAnchor(SettingAnchorId.KB_DICT_CUSTOM_PINYIN, cornerRadius = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DictionaryPackageRow(
                        title = tr("自定义拼音词库", "Custom Pinyin Dicts", "自訂拼音詞庫"),
                        sizeBadge = if (mountedPinyinDicts.isNotEmpty()) {
                            tr("${mountedPinyinDicts.size} 份", "${mountedPinyinDicts.size} files", "${mountedPinyinDicts.size} 份")
                        } else null,
                        installedBadge = null,
                        subtitle = tr("导入 .dict.yaml / .tsv / .txt，全方案通用", "Import .dict.yaml / .tsv / .txt for Pinyin", "匯入 .dict.yaml / .tsv / .txt，全方案通用"),
                        actionLabel = tr("导入", "Import", "匯入"),
                        isPrimaryAction = false,
                        enabled = !isDeployingRime,
                        onClick = { pinyinUserDictPickerLauncher.launch(arrayOf("*/*")) }
                    )

                    if (mountedPinyinDicts.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            mountedPinyinDicts.forEach { dictDesc ->
                                val openPreview = {
                                    pinyinDictPreviewSpec = CustomDictPreviewSpec(
                                        title = dictDesc.stem,
                                        relativePath = dictDesc.relativePath,
                                        isPinyin = true,
                                        canDelete = true,
                                        loadPage = { query, limit ->
                                            rimeDataManager.previewPinyinUserDict(dictDesc.stem, query, limit)
                                        },
                                        onDelete = {
                                            rimeDataManager.removePinyinUserDict(
                                                dictDesc.stem,
                                                settings.inputScheme,
                                                settings.doublePinyinLayout
                                            )
                                            refreshMountedPinyinDicts()
                                            Toast.makeText(
                                                context,
                                                AppStrings.pick(
                                                    appLang,
                                                    "已移除拼音词库「${dictDesc.stem}」",
                                                    "Removed custom Pinyin dict \"${dictDesc.stem}\"",
                                                    "已移除拼音詞庫「${dictDesc.stem}」"
                                                ),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        onUpdateEntry = { entry, newWord, newCode, newWeight ->
                                            val ok = rimeDataManager.updateCustomDictEntrySync(
                                                isPinyin = true,
                                                schemaId = "rime_ice",
                                                dictIdOrStem = dictDesc.stem,
                                                lineIndex = entry.lineIndex,
                                                expectedWord = entry.word,
                                                newWord = newWord,
                                                newCode = newCode,
                                                newWeight = newWeight,
                                                currentScheme = settings.inputScheme,
                                                doublePinyinLayout = settings.doublePinyinLayout
                                            )
                                            if (ok) refreshMountedPinyinDicts()
                                            ok
                                        },
                                        onRemoveEntry = { entry ->
                                            val ok = rimeDataManager.removeCustomDictEntrySync(
                                                isPinyin = true,
                                                schemaId = "rime_ice",
                                                dictIdOrStem = dictDesc.stem,
                                                lineIndex = entry.lineIndex,
                                                expectedWord = entry.word,
                                                currentScheme = settings.inputScheme,
                                                doublePinyinLayout = settings.doublePinyinLayout
                                            )
                                            if (ok) refreshMountedPinyinDicts()
                                            ok
                                        },
                                        onReadSource = {
                                            rimeDataManager.readCustomDictEditableSourceSync(isPinyin = true, dictIdOrStem = dictDesc.stem)
                                        },
                                        onSaveSource = { rawText ->
                                            val res = rimeDataManager.saveCustomDictEditableSourceSync(
                                                isPinyin = true,
                                                schemaId = "rime_ice",
                                                dictIdOrStem = dictDesc.stem,
                                                rawText = rawText,
                                                currentScheme = settings.inputScheme,
                                                doublePinyinLayout = settings.doublePinyinLayout
                                            )
                                            if (res.first) refreshMountedPinyinDicts()
                                            res
                                        }
                                    )
                                }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(ContinuousRoundedCornerShape(10.dp))
                                        .clickable(enabled = !isDeployingRime) { openPreview() },
                                    shape = ContinuousRoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = dictDesc.stem,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                                ) {
                                                    Text(
                                                        text = tr(
                                                            "${dictDesc.entryCount} 词",
                                                            "${dictDesc.entryCount} words",
                                                            "${dictDesc.entryCount} 詞"
                                                        ),
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = dictDesc.relativePath,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            TextButton(
                                                onClick = { openPreview() },
                                                enabled = !isDeployingRime,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text(tr("查看", "View", "查看"), fontSize = 12.sp)
                                            }
                                            TextButton(
                                                onClick = {
                                                    scope.launch {
                                                        runCatching {
                                                            rimeDataManager.removePinyinUserDict(
                                                                dictDesc.stem,
                                                                settings.inputScheme,
                                                                settings.doublePinyinLayout
                                                            )
                                                        }.onSuccess {
                                                            refreshMountedPinyinDicts()
                                                            Toast.makeText(
                                                                context,
                                                                AppStrings.pick(
                                                                    appLang,
                                                                    "已移除拼音词库「${dictDesc.stem}」",
                                                                    "Removed custom Pinyin dict \"${dictDesc.stem}\"",
                                                                    "已移除拼音詞庫「${dictDesc.stem}」"
                                                                ),
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }.onFailure {
                                                            Toast.makeText(
                                                                context,
                                                                AppStrings.pick(
                                                                    appLang,
                                                                    "移除失败: ${it.message}",
                                                                    "Remove failed: ${it.message}",
                                                                    "移除失敗: ${it.message}"
                                                                ),
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                },
                                                enabled = !isDeployingRime,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = tr("移除", "Remove", "移除"),
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    PinyinCustomDictSampleHelper(context = context)
                }

                pinyinDictPreviewSpec?.let { spec ->
                    CustomDictEntriesPreviewDialog(
                        spec = spec,
                        onDismiss = { pinyinDictPreviewSpec = null }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                // 行 5：词频库瘦身（纯手动预览式清理，100% 保留自造生词与高频词）
                var showUserDbPruneDialog by remember { mutableStateOf(false) }
                var isScanningUserDbPrune by remember { mutableStateOf(false) }
                var isExecutingUserDbPrune by remember { mutableStateOf(false) }
                var userDbPrunePreview by remember { mutableStateOf<UserDbPrunePreview?>(null) }
                var userDbPruneError by remember { mutableStateOf<String?>(null) }


                DictionaryPackageRow(
                    title = tr("词频库瘦身", "Prune Pinyin UserDB", "詞頻庫瘦身"),
                    sizeBadge = null,
                    installedBadge = null,
                    subtitle = tr("清理陈旧单次词频，自造生词全保留", "Clean stale single hits; keeps custom words", "清理陳舊單次詞頻，自造生詞全保留"),
                    actionLabel = tr("扫描预览", "Scan", "掃描預覽"),
                    isPrimaryAction = false,
                    enabled = !isDeployingRime && !isExecutingUserDbPrune,
                    modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_USERDB_PRUNE, cornerRadius = 12.dp),
                    onClick = {
                        showUserDbPruneDialog = true
                        isScanningUserDbPrune = true
                        userDbPrunePreview = null
                        userDbPruneError = null
                        scope.launch {
                            val res = previewLocalUserDbPrune(rimeDataManager)
                            isScanningUserDbPrune = false
                            res.fold(
                                onSuccess = { preview -> userDbPrunePreview = preview },
                                onFailure = { err -> userDbPruneError = err.message ?: "扫描失败" }
                            )
                        }
                    }
                )

                if (showUserDbPruneDialog) {
                    AlertDialog(
                        onDismissRequest = { if (!isExecutingUserDbPrune) showUserDbPruneDialog = false },
                        title = {
                            Text(tr("词频库瘦身", "Prune Pinyin UserDB", "詞頻庫瘦身"))
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                when {
                                    isScanningUserDbPrune -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            Text(
                                                text = tr(
                                                    "正在扫描拼音词频库（自造生词与高频词均豁免保留）…",
                                                    "Scanning Pinyin UserDB (unique & frequent words are preserved)…",
                                                    "正在掃描拼音詞頻庫（自造生詞與高頻詞均豁免保留）…"
                                                ),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                    !userDbPruneError.isNullOrBlank() -> {
                                        Text(
                                            text = userDbPruneError.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    userDbPrunePreview != null -> {
                                        val preview = userDbPrunePreview!!
                                        if (preview.removableCount <= 0) {
                                            Text(
                                                text = tr(
                                                    "当前拼音词频库很干净（有效词条 ${preview.totalActiveEntries} 条，已豁免保护独有生词 ${preview.preservedUniqueWordsCount} 个），暂无可清理的陈旧内置词单次调频记录。",
                                                    "Your Pinyin UserDB is already clean (${preview.totalActiveEntries} active entries; ${preview.preservedUniqueWordsCount} unique words protected). Nothing to prune.",
                                                    "目前拼音詞頻庫很乾淨（有效詞條 ${preview.totalActiveEntries} 條，已豁免保護獨有生詞 ${preview.preservedUniqueWordsCount} 個），暫無可清理的陳舊內建詞單次調頻記錄。"
                                                ),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        } else {
                                            val savedLabel = formatUserDbBytes(preview.estimatedSavedBytes)
                                            Text(
                                                text = tr(
                                                    "发现可清理的陈旧内置词单次调频记录 ${preview.removableCount} 条（预计缩减 $savedLabel），你的所有自造生词（${preview.preservedUniqueWordsCount} 个独有候选）与高频词均完整保留。",
                                                    "Found ${preview.removableCount} stale single-commit built-in entries (~$savedLabel reclaimable). All unique words (${preview.preservedUniqueWordsCount}) and frequent words will be preserved.",
                                                    "發現可清理的陳舊內建詞單次調頻記錄 ${preview.removableCount} 條（預計縮減 $savedLabel），你的所有自造生詞（${preview.preservedUniqueWordsCount} 個獨有候選）與高頻詞均完整保留。"
                                                ),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            if (preview.sampleRemovableWords.isNotEmpty()) {
                                                Text(
                                                    text = tr(
                                                        "示例词条：${preview.sampleRemovableWords.take(12).joinToString("、")}",
                                                        "Examples: ${preview.sampleRemovableWords.take(12).joinToString(", ")}",
                                                        "範例詞條：${preview.sampleRemovableWords.take(12).joinToString("、")}"
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = tr(
                                                    "点击「确认瘦身」后，会先自动保存一份本地保护快照，再重建干净词频库。",
                                                    "A local safety snapshot will be saved automatically before rebuilding your UserDB.",
                                                    "點擊「確認瘦身」後，會先自動儲存一份本機保護快照，再重建乾淨詞頻庫。"
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            val canPrune = !isScanningUserDbPrune &&
                                !isExecutingUserDbPrune &&
                                (userDbPrunePreview?.removableCount ?: 0) > 0
                            if (canPrune) {
                                Button(
                                    onClick = {
                                        isExecutingUserDbPrune = true
                                        scope.launch {
                                            val res = executeLocalUserDbPrune(rimeDataManager)
                                            isExecutingUserDbPrune = false
                                            res.fold(
                                                onSuccess = { execRes ->
                                                    showUserDbPruneDialog = false
                                                    val savedText = formatUserDbBytes(execRes.savedBytes)
                                                    Toast.makeText(
                                                        context,
                                                        AppStrings.pick(
                                                            appLang,
                                                            "✓ 已瘦身 ${execRes.removedCount} 条陈旧记录（缩减 $savedText，已留存瘦身前快照）",
                                                            "✓ Pruned ${execRes.removedCount} stale entries ($savedText saved; pre-prune backup saved)",
                                                            "✓ 已瘦身 ${execRes.removedCount} 條陳舊記錄（縮減 $savedText，已留存瘦身前快照）"
                                                        ),
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                },
                                                onFailure = { err ->
                                                    userDbPruneError = err.message ?: "词频瘦身失败"
                                                }
                                            )
                                        }
                                    }
                                ) {
                                    Text(tr("确认瘦身", "Prune Now", "確認瘦身"))
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(
                                enabled = !isExecutingUserDbPrune,
                                onClick = { showUserDbPruneDialog = false }
                            ) {
                                Text(tr("关闭", "Close", "關閉"))
                            }
                        }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                // 行 6：紧凑底部操作胶囊（导入 Rime 方案包 + 恢复默认）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            rimeZipPickerLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                        },
                        enabled = !isDeployingRime,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = tr("导入 Rime 方案包 (.zip)", "Import Rime (.zip)", "匯入 Rime 方案包 (.zip)"),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    rimeDataManager.restoreDefaultRimeData(
                                        settings.inputScheme,
                                        settings.doublePinyinLayout
                                    )
                                }
                                    .onSuccess {
                                        refreshMountedPinyinDicts()
                                        Toast.makeText(
                                            context,
                                            AppStrings.pick(appLang, "已恢复默认雾凇词库", "Restored default Rime-Ice lexicon", "已恢復預設霧凇詞庫"),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    .onFailure {
                                        Toast.makeText(
                                            context,
                                            AppStrings.pick(appLang, "恢复失败: ${it.message}", "Restore failed: ${it.message}", "恢復失敗: ${it.message}"),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                            }
                        },
                        enabled = !isDeployingRime,
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(tr("恢复默认", "Reset", "恢復預設"), fontSize = 12.sp)
                    }
                }
            }

            // 卡片 3：整句上下文语法模型（BSD-3-Clause librime-octagram，隔离进度条）
            MochiGroupedCard(
                modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_GRAMMAR_MODEL, cornerRadius = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr("整句上下文语法模型", "Sentence Grammar Model", "整句上下文語法模型"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = tr(
                                "按需下载开源语法模型，离线提升长句准确率",
                                "Optional community model for offline sentence accuracy",
                                "按需下載開源語法模型，離線提升長句準確率"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!activeGrammarId.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = TypeFreeEmerald.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = tr("已启用", "Active", "已啟用"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = TypeFreeEmerald,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                val grammarDeploying = (rimeDeployState as? RimeDeploymentState.Deploying)?.takeIf { isGrammarTask }
                val grammarError = (rimeDeployState as? RimeDeploymentState.Error)?.takeIf { isGrammarTask }
                if (grammarError != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = ContinuousRoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = tr(
                                grammarError.message,
                                "Grammar model error: ${grammarError.message}",
                                grammarError.message
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                var matchedGrammarProgressRow = false
                RimeDataManager.GRAMMAR_MODEL_PRESETS.forEachIndexed { idx, preset ->
                    if (idx > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    }
                    val isInstalled = activeGrammarId == preset.id
                    val isDownloadingThis = grammarDeploying != null && deployTaskId == "gram:${preset.id}"
                    val isRemovingThis = grammarDeploying != null && deployTaskId == "gram:remove" && isInstalled
                    val isThisPresetBusy = isDownloadingThis || isRemovingThis
                    if (isThisPresetBusy) {
                        matchedGrammarProgressRow = true
                    }
                    val localizedName = localizedGrammarPresetName(preset, appLang)
                    val localizedSub = localizedGrammarPresetSubtitle(preset, appLang)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = localizedName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant
                                    ) {
                                        Text(
                                            text = preset.sizeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                    if (isInstalled) {
                                        LocalizedCodetableBadgePill(
                                            text = tr("已启用", "Active", "已啟用"),
                                            highlight = true
                                        )
                                    }
                                }
                                Text(
                                    text = localizedSub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    lineHeight = 16.sp
                                )
                            }
                            if (isInstalled) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            runCatching { rimeDataManager.removeGrammarModel() }
                                                .onSuccess {
                                                    Toast.makeText(
                                                        context,
                                                        AppStrings.pick(appLang, "已停用并删除语法模型", "Removed grammar model", "已停用並刪除語法模型"),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                                .onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        AppStrings.pick(appLang, "停用失败: ${it.message}", "Failed: ${it.message}", "停用失敗: ${it.message}"),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                        }
                                    },
                                    enabled = !isDeployingRime,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.heightIn(min = 34.dp),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    if (isRemovingThis) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.8.dp
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(tr("卸载中…", "Removing…", "解除中…"), fontSize = 12.sp)
                                    } else {
                                        Text(tr("卸载", "Remove", "解除安裝"), fontSize = 12.sp)
                                    }
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                rimeDataManager.downloadGrammarModel(preset)
                                                Toast.makeText(
                                                    context,
                                                    AppStrings.pick(appLang, "✓ 已启用「$localizedName」", "✓ Enabled \"$localizedName\"", "✓ 已啟用「$localizedName」"),
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            } catch (e: Exception) {
                                                Toast.makeText(
                                                    context,
                                                    AppStrings.pick(appLang, "语法模型下载失败: ${e.message ?: "请检查网络"}", "Download failed: ${e.message ?: "Check network"}", "語法模型下載失敗: ${e.message ?: "請檢查網路"}"),
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    },
                                    enabled = !isDeployingRime,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.heightIn(min = 34.dp),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    if (grammarDeploying != null && isDownloadingThis) {
                                        val pct = (grammarDeploying.progress.coerceIn(0f, 1f) * 100).toInt()
                                        val label = if (grammarDeploying.progress >= 0.85f) {
                                            tr("启用中…", "Enabling…", "啟用中…")
                                        } else {
                                            "$pct%"
                                        }
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.8.dp
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    } else {
                                        Text(tr("安装", "Install", "安裝"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        if (grammarDeploying != null && isThisPresetBusy) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                LinearProgressIndicator(
                                    progress = { grammarDeploying.progress.coerceIn(0.02f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val pct = (grammarDeploying.progress.coerceIn(0f, 1f) * 100).toInt()
                                Text(
                                    text = if (appLang == AppLang.EN) {
                                        when {
                                            isRemovingThis -> "Removing grammar model and reloading…"
                                            grammarDeploying.progress >= 0.85f -> "Enabling $localizedName…"
                                            else -> "Downloading $localizedName ($pct%)…"
                                        }
                                    } else {
                                        grammarDeploying.message
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                if (grammarDeploying != null && !matchedGrammarProgressRow) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = ContinuousRoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Text(
                                    text = if (appLang == AppLang.EN) "Updating grammar model…" else grammarDeploying.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            LinearProgressIndicator(
                                progress = { grammarDeploying.progress.coerceIn(0.02f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // 卡片 4：内置与集市开源方案一键安装（默认收起）
            LocalizedBuiltInPresetSchemasCard(
                repository = repository,
                rimeDeployState = rimeDeployState,
                defaultExpanded = false
            )
        }

        // 底部工具卡（从顶部降噪下沉）：AI 词库格式转换工具
        MochiGroupedCard(
            modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_AI_CONVERTER, cornerRadius = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = tr("AI 词库格式转换工具", "AI Dict Format Converter", "AI 詞庫格式轉換工具"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tr(
                            "把搜狗 .scel / Excel 转为 TypeFree 词库",
                            "Convert .scel / Excel word lists for TypeFree",
                            "把搜狗 .scel / Excel 轉為 TypeFree 詞庫"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
                FilledTonalButton(
                    onClick = {
                        com.typefree.ime.theme.ThemeAiSkillPromptBuilder.copyDictPromptToClipboard(context, appLang)
                    },
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 34.dp)
                ) {
                    Text(
                        text = tr("复制指令", "Copy Prompt", "複製指令"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
    }

    if (showRimeImportDialog) {
        LocalizedRimeDictionaryImportDialog(onDismiss = { showRimeImportDialog = false })
    }

    if (showRestoreConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmDialog = false },
            title = { Text(tr("恢复内置开源词库", "Restore Built-in Dictionary", "恢復內建開源詞庫")) },
            text = {
                Text(
                    tr(
                        "确定要清除当前自定义私有码表并恢复默认内置开源词库吗？",
                        "Clear the custom TSV codetable and restore the default built-in open dictionary?",
                        "確定要清除目前自訂私有碼表並恢復預設內建開源詞庫嗎？"
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    FlypyDictionary.restoreDefaultDictionary(context)
                                    TypeFreeApp.instance.reloadFlypyDictionary()
                                }
                                Toast.makeText(
                                    context,
                                    AppStrings.pick(appLang, "已恢复内置默认开源词库", "Restored built-in open dictionary", "已恢復內建預設開源詞庫"),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    AppStrings.pick(appLang, "恢复失败: ${e.message}", "Restore failed: ${e.message}", "恢復失敗: ${e.message}"),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            showRestoreConfirmDialog = false
                        }
                    }
                ) { Text(tr("确认恢复", "Restore", "確認恢復")) }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirmDialog = false }) {
                    Text(tr("取消", "Cancel", "取消"))
                }
            }
        )
    }
}

@Composable
private fun DictionaryPackageRow(
    title: String,
    sizeBadge: String?,
    installedBadge: String?,
    subtitle: String,
    actionLabel: String,
    isPrimaryAction: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!sizeBadge.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = sizeBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
                if (!installedBadge.isNullOrBlank()) {
                    LocalizedCodetableBadgePill(
                        text = installedBadge,
                        highlight = true
                    )
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isPrimaryAction) {
            FilledTonalButton(
                onClick = onClick,
                enabled = enabled,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 34.dp)
            ) {
                Text(
                    text = actionLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            OutlinedButton(
                onClick = onClick,
                enabled = enabled,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 34.dp)
            ) {
                Text(
                    text = actionLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

private fun localizedGrammarPresetName(preset: GrammarModelPreset, lang: AppLang): String {
    return when (preset.id) {
        "zh-hans-t-essay-bgc-compact" -> AppStrings.pick(lang, "八股文 · 轻量", "Essay Compact", "八股文 · 輕量")
        "zh-hans-t-essay-bgw-compact" -> AppStrings.pick(lang, "八股文 · 标准", "Essay Standard", "八股文 · 標準")
        "wanxiang-lts-zh-hans" -> AppStrings.pick(lang, "万象 LTS · 旗舰", "Wanxiang LTS Flagship", "萬象 LTS · 旗艦")
        else -> preset.displayName
    }
}

private fun localizedGrammarPresetSubtitle(preset: GrammarModelPreset, lang: AppLang): String {
    return when (preset.id) {
        "zh-hans-t-essay-bgc-compact" -> AppStrings.pick(
            lang,
            "轻量低内存，快速体验长句纠偏",
            "Lightweight & low RAM for fast sentence accuracy",
            "輕量低記憶體，快速體驗長句糾偏"
        )
        "zh-hans-t-essay-bgw-compact" -> AppStrings.pick(
            lang,
            "覆盖更广，日常全拼与双拼均衡推荐",
            "Balanced daily accuracy for Pinyin & Shuangpin",
            "覆蓋更廣，日常全拼與雙拼均衡推薦"
        )
        "wanxiang-lts-zh-hans" -> AppStrings.pick(
            lang,
            "现代语料旗舰精度，建议 Wi-Fi 下载",
            "Flagship sentence accuracy (Wi-Fi recommended)",
            "現代語料旗艦精度，建議 Wi-Fi 下載"
        )
        else -> preset.subtitle
    }
}

private fun localizedPresetInfo(
    preset: PresetSchemaCatalog.PresetSchemaInfo,
    lang: AppLang
): Triple<String, String, String> {
    return when (preset.id) {
        "xkjd6" -> Triple(
            AppStrings.pick(lang, preset.displayName, "XKJD 6 (KeyTao)", "星空鍵道 6"),
            AppStrings.pick(lang, preset.archetypeLabel, "Push-Commit (PUSH_TOPUP)", "頂功碼表 (PUSH_TOPUP_CODE)"),
            AppStrings.pick(
                lang,
                preset.description,
                "Open-source sound-shape push-commit scheme (xkinput/KeyTao) with native librime-lua top-up processor.",
                "開源音形頂功方案（xkinput/KeyTao），聲韻雙拼 + a/e/i/o/u/v 頂功筆畫分離，內建原生頂屏。"
            )
        )
        "wubi86" -> Triple(
            AppStrings.pick(lang, preset.displayName, "Wubi 86", "五筆 86"),
            AppStrings.pick(lang, preset.archetypeLabel, "4-Code Shape (FIXED_SHAPECODE)", "純形定長 (FIXED_SHAPECODE)"),
            AppStrings.pick(
                lang,
                preset.description,
                "Classic 86 Wubi shape-code table (rime/rime-wubi) with strict 4-code length and 5th-key auto-commit.",
                "經典 86 版五筆字型碼表（rime/rime-wubi），四碼定長空碼不亂切分，第 5 碼自動頂首選上屏。"
            )
        )
        "tigress" -> Triple(
            AppStrings.pick(lang, preset.displayName, "Tiger Code (Words & Phrases)", "虎碼官方字詞"),
            AppStrings.pick(lang, preset.archetypeLabel, "4-Code Shape (FIXED_SHAPECODE)", "純形定長 (FIXED_SHAPECODE)"),
            AppStrings.pick(
                lang,
                preset.description,
                "Official Tiger Code phrase edition (117k chars + 130k words), unique 4-code auto-commit & 5th-key push.",
                "虎碼官方字詞版（11.7 萬單字 + 13 萬全碼詞 + 3 千簡詞），四碼唯一自動上屏、五碼頂。"
            )
        )
        "tiger" -> Triple(
            AppStrings.pick(lang, preset.displayName, "Tiger Code (Single-Char)", "虎碼官方單字"),
            AppStrings.pick(lang, preset.archetypeLabel, "4-Code Shape (FIXED_SHAPECODE)", "純形定長 (FIXED_SHAPECODE)"),
            AppStrings.pick(
                lang,
                preset.description,
                "Official Tiger Code single-character edition (117k chars, zero phrase collisions), ideal for char-by-char masters.",
                "虎碼官方單字全集版（11.7 萬單字，零詞組干擾），四碼唯一自動上屏、五碼頂，適合單字流。"
            )
        )
        else -> Triple(preset.displayName, preset.archetypeLabel, preset.description)
    }
}

@Composable
private fun LocalizedCodetableAdvancedManagementCard(
    repository: AppRepository,
    activeProfile: SchemaProfile,
    rimeDeployState: RimeDeploymentState,
    defaultExpanded: Boolean = false,
    onGoToQuickSymbols: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appLang = LocalAppLanguage.current
    val rimeDataManager = remember { TypeFreeApp.instance.rimeDataManager }
    val metadataVersion by rimeDataManager.metadataVersion.collectAsState()
    val schemaId = activeProfile.schemaId.ifBlank { "flypy" }
    val isDeploying = rimeDeployState is RimeDeploymentState.Deploying

    val searchController = LocalSettingsSearchController.current
    var cardExpanded by rememberSaveable(defaultExpanded) { mutableStateOf(defaultExpanded) }
    var feedbackMessage by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var presetsExpanded by rememberSaveable { mutableStateOf(false) }
    var phrasesExpanded by rememberSaveable { mutableStateOf(false) }
    var subDictsExpanded by rememberSaveable { mutableStateOf(false) }
    var shadowExpanded by rememberSaveable { mutableStateOf(false) }
    var contextTriggersExpanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(searchController?.expandRequestToken) {
        when {
            searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_CODETABLE_PRESETS) == true -> {
                cardExpanded = true
                presetsExpanded = true
            }
            searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_CODETABLE_USER_PHRASES) == true -> {
                cardExpanded = true
                phrasesExpanded = true
            }
            searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_CODETABLE_SUBDICTS) == true -> {
                cardExpanded = true
                subDictsExpanded = true
            }
            searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_CODETABLE_SHADOW) == true -> {
                cardExpanded = true
                shadowExpanded = true
            }
            searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_CODETABLE_CONTEXT_TRIGGERS) == true -> {
                cardExpanded = true
                contextTriggersExpanded = true
            }
        }
    }

    val profileLabel = formatCustomSchemaChipLabel(
        schemaId = schemaId,
        rawDisplayName = activeProfile.displayName,
        lang = appLang
    )

    MochiGroupedCard(
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ContinuousRoundedCornerShape(10.dp))
                    .clickable { cardExpanded = !cardExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = tr("高阶词库与规则", "Codetable & Rules", "高階詞庫與規則"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            LocalizedCodetableBadgePill(
                                text = profileLabel,
                                highlight = true
                            )
                        }
                        Text(
                            text = tr(
                                "开源方案、自造词、分库、置顶/屏蔽词、暗词库与快符表",
                                "Preset schemas, user phrases, sub-dicts, pin/block, triggers & quick symbols",
                                "開源方案、自造詞、分庫、置頂/封鎖詞、暗詞庫與快符表"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    imageVector = if (cardExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = tr("展开或收起", "Toggle", "展開或收起"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            feedbackMessage?.let { (isSuccess, text) ->
                Box(modifier = Modifier.padding(top = 12.dp)) {
                    LocalizedFeedbackBanner(
                        isSuccess = isSuccess,
                        text = text,
                        onDismiss = { feedbackMessage = null }
                    )
                }
            }

            SmoothDisclosure(expanded = cardExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                    LocalizedExpandableSubsection(
                        title = tr("内置开源码表方案一键安装", "Built-in Open Schemas", "內建開源碼表方案一鍵安裝"),
                        badge = tr(
                            "${PresetSchemaCatalog.BUILT_IN_PRESETS.size} 套",
                            "${PresetSchemaCatalog.BUILT_IN_PRESETS.size} packs",
                            "${PresetSchemaCatalog.BUILT_IN_PRESETS.size} 套"
                        ),
                        expanded = presetsExpanded,
                        onToggle = { presetsExpanded = !presetsExpanded },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_PRESET_SCHEMAS, cornerRadius = 14.dp)
                    ) {
                        LocalizedPresetSchemaInstallSection(
                            context = context,
                            rimeDataManager = rimeDataManager,
                            repository = repository,
                            isBusy = isDeploying,
                            onFeedback = { ok, msg -> feedbackMessage = ok to msg }
                        )
                    }

                    LocalizedExpandableSubsection(
                        title = tr("自造词与置顶词管理 (_top / _user)", "Pinned & User Phrases (_top / _user)", "自造詞與置頂詞管理 (_top / _user)"),
                        badge = schemaId,
                        expanded = phrasesExpanded,
                        onToggle = { phrasesExpanded = !phrasesExpanded },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_USER_PHRASES, cornerRadius = 14.dp)
                    ) {
                        LocalizedUserPhraseEditorSection(
                            context = context,
                            rimeDataManager = rimeDataManager,
                            schemaId = schemaId,
                            deployState = rimeDeployState,
                            metadataVersion = metadataVersion,
                            isBusy = isDeploying,
                            onFeedback = { ok, msg -> feedbackMessage = ok to msg }
                        )
                    }

                    LocalizedExpandableSubsection(
                        title = tr("分类子词库与扩展词库 (ext/)", "Sub-Dictionaries & Extensions (ext/)", "分類子詞庫與擴充詞庫 (ext/)"),
                        badge = "Layer +1",
                        expanded = subDictsExpanded,
                        onToggle = { subDictsExpanded = !subDictsExpanded },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_SUBDICTS, cornerRadius = 14.dp)
                    ) {
                        LocalizedSubDictManagerSection(
                            context = context,
                            rimeDataManager = rimeDataManager,
                            schemaId = schemaId,
                            deployState = rimeDeployState,
                            metadataVersion = metadataVersion,
                            isBusy = isDeploying,
                            onFeedback = { ok, msg -> feedbackMessage = ok to msg }
                        )
                    }

                    LocalizedExpandableSubsection(
                        title = tr("固定排第一的词 / 屏蔽词", "Pinned First & Blocked Words", "固定排第一的詞 / 封鎖詞"),
                        badge = tr("固定/屏蔽", "Pin/Block", "固定/封鎖"),
                        expanded = shadowExpanded,
                        onToggle = { shadowExpanded = !shadowExpanded },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_PIN_BLOCK, cornerRadius = 14.dp)
                    ) {
                        LocalizedShadowRulesSection(
                            context = context,
                            rimeDataManager = rimeDataManager,
                            schemaId = schemaId,
                            deployState = rimeDeployState,
                            metadataVersion = metadataVersion,
                            onFeedback = { ok, msg -> feedbackMessage = ok to msg }
                        )
                    }

                    LocalizedExpandableSubsection(
                        title = tr("暗词库与双检规则 (兼容小胖语法)", "Context Triggers & Dual-Lookup (PangIME)", "暗詞庫與雙檢規則 (相容小胖語法)"),
                        badge = tr("双检/ocul", "Dual-Lookup", "雙檢/ocul"),
                        expanded = contextTriggersExpanded,
                        onToggle = { contextTriggersExpanded = !contextTriggersExpanded },
                        modifier = Modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_CONTEXT_TRIGGERS, cornerRadius = 14.dp)
                    ) {
                        ContextTriggerRulesSection(
                            context = context,
                            rimeDataManager = rimeDataManager,
                            schemaId = schemaId,
                            deployState = rimeDeployState,
                            metadataVersion = metadataVersion,
                            isBusy = isDeploying,
                            onFeedback = { ok, msg -> feedbackMessage = ok to msg }
                        )
                    }

                    val quickSymbolCount = remember(schemaId, rimeDeployState, metadataVersion) {
                        rimeDataManager.activeSymbolTrie.size
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = onGoToQuickSymbols)
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = tr(
                                    "分号快符表 · $quickSymbolCount 项",
                                    "; Quick Symbols · $quickSymbolCount items",
                                    "分號快符表 · $quickSymbolCount 項"
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .padding(end = 8.dp)
                            )
                            Text(
                                text = tr(
                                    "前往「按键」可视化编辑 ›",
                                    "Edit in Keys ›",
                                    "前往「按鍵」視覺化編輯 ›"
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = TypeFreeEmerald,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalizedBuiltInPresetSchemasCard(
    repository: AppRepository,
    rimeDeployState: RimeDeploymentState,
    defaultExpanded: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val rimeDataManager = remember { TypeFreeApp.instance.rimeDataManager }
    val isDeploying = rimeDeployState is RimeDeploymentState.Deploying

    val searchController = LocalSettingsSearchController.current
    var cardExpanded by rememberSaveable(defaultExpanded) { mutableStateOf(defaultExpanded) }
    LaunchedEffect(searchController?.expandRequestToken) {
        if (searchController?.isExpandRequestActive(SettingsExpandSectionIds.KB_CODETABLE_PRESETS) == true) {
            cardExpanded = true
        }
    }
    var feedbackMessage by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    MochiGroupedCard(
        modifier = modifier.settingSearchAnchor(SettingAnchorId.KB_DICT_PRESET_SCHEMAS, cornerRadius = 20.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ContinuousRoundedCornerShape(10.dp))
                    .clickable { cardExpanded = !cardExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = TypeFreeIcons.KeyboardGrid,
                        contentDescription = null,
                        tint = TypeFreeEmerald,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = tr("内置开源码表方案一键安装", "Built-in Open Codetables", "內建開源碼表方案一鍵安裝"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            LocalizedCodetableBadgePill(
                                text = tr(
                                    "${PresetSchemaCatalog.BUILT_IN_PRESETS.size} 套",
                                    "${PresetSchemaCatalog.BUILT_IN_PRESETS.size} packs",
                                    "${PresetSchemaCatalog.BUILT_IN_PRESETS.size} 套"
                                ),
                                highlight = true
                            )
                        }
                        Text(
                            text = tr(
                                "五笔 86 / 虎码 / 键道 6 / 仓颉 / 朙月等一键安装",
                                "One-tap install for Wubi 86, Tiger, XKJD 6, Cangjie & more",
                                "五筆 86 / 虎碼 / 鍵道 6 / 倉頡 / 朙月等一鍵安裝"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    imageVector = if (cardExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = tr("展开或收起", "Toggle", "展開或收起"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            feedbackMessage?.let { (isSuccess, text) ->
                Box(modifier = Modifier.padding(top = 12.dp)) {
                    LocalizedFeedbackBanner(
                        isSuccess = isSuccess,
                        text = text,
                        onDismiss = { feedbackMessage = null }
                    )
                }
            }

            SmoothDisclosure(expanded = cardExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    LocalizedPresetSchemaInstallSection(
                        context = context,
                        rimeDataManager = rimeDataManager,
                        repository = repository,
                        isBusy = isDeploying,
                        onFeedback = { ok, msg -> feedbackMessage = ok to msg }
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalizedFeedbackBanner(
    isSuccess: Boolean,
    text: String,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = if (isSuccess) {
            TypeFreeEmerald.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        },
        border = BorderStroke(
            0.8.dp,
            if (isSuccess) TypeFreeEmerald.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = if (isSuccess) TypeFreeEmerald else MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(22.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = tr("关闭提示", "Dismiss", "關閉提示"),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun LocalizedExpandableSubsection(
    title: String,
    badge: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggle)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LocalizedCodetableBadgePill(text = badge, highlight = false)
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = tr("展开或收起", "Toggle", "展開或收起"),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SmoothDisclosure(expanded = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalizedPresetSchemaInstallSection(
    context: Context,
    rimeDataManager: RimeDataManager,
    repository: AppRepository,
    isBusy: Boolean,
    onFeedback: (Boolean, String) -> Unit
) {
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    val metadataVersion by rimeDataManager.metadataVersion.collectAsState()
    val installedIds = remember(metadataVersion) {
        rimeDataManager.listInstalledCustomSchemas().map { it.schemaId }.toSet()
    }
    var installingId by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PresetSchemaCatalog.BUILT_IN_PRESETS.forEach { preset ->
            val isInstallingThis = installingId == preset.id
            val isInstalled = preset.id in installedIds
            val (localizedTitle, localizedArchetype, localizedDesc) = localizedPresetInfo(preset, appLang)
            val localizedLicense = if (preset.license.contains("官方码表")) {
                AppStrings.pick(appLang, preset.license, "Official Table (2026.08)", "官方碼表 (2026.08.15)")
            } else {
                preset.license
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = localizedTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                if (isInstalled) {
                                    LocalizedCodetableBadgePill(
                                        text = tr("已安装", "Installed", "已安裝"),
                                        highlight = true
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                LocalizedCodetableBadgePill(text = localizedLicense, highlight = false)
                                LocalizedCodetableBadgePill(text = localizedArchetype, highlight = true)
                            }
                        }

                        FilledTonalButton(
                            onClick = {
                                installingId = preset.id
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            rimeDataManager.installPresetSchema(context, preset.assetPath)
                                        }
                                        TypeFreeApp.instance.rimeInputEngine.setInputScheme(InputScheme.RIME_CUSTOM)
                                        repository.updateSettings {
                                            it.copy(
                                                inputScheme = InputScheme.RIME_CUSTOM,
                                                lastQwertyIsChinese = true
                                            )
                                        }
                                        val okMsg = AppStrings.pick(
                                            appLang,
                                            "✓ 已安装并切换至「$localizedTitle」",
                                            "✓ Installed & activated \"$localizedTitle\"",
                                            "✓ 已安裝並切換至「$localizedTitle」"
                                        )
                                        onFeedback(true, okMsg)
                                        Toast.makeText(context, okMsg, Toast.LENGTH_LONG).show()
                                    } catch (e: Exception) {
                                        val errMsg = AppStrings.pick(
                                            appLang,
                                            "安装「$localizedTitle」失败: ${e.message ?: "未知错误"}",
                                            "Failed to install \"$localizedTitle\": ${e.message ?: "Unknown error"}",
                                            "安裝「$localizedTitle」失敗: ${e.message ?: "未知錯誤"}"
                                        )
                                        onFeedback(false, errMsg)
                                        Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                                    } finally {
                                        installingId = null
                                    }
                                }
                            },
                            enabled = !isBusy && installingId == null,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            if (isInstallingThis) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(tr("安装中", "Installing", "安裝中"), style = MaterialTheme.typography.labelMedium)
                            } else {
                                Text(
                                    text = if (isInstalled) {
                                        tr("重新安装", "Reinstall", "重新安裝")
                                    } else {
                                        tr("一键安装", "Install", "一鍵安裝")
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Text(
                        text = localizedDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 17.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalizedUserPhraseEditorSection(
    context: Context,
    rimeDataManager: RimeDataManager,
    schemaId: String,
    deployState: RimeDeploymentState,
    metadataVersion: Long,
    isBusy: Boolean,
    onFeedback: (Boolean, String) -> Unit
) {
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    var managePersonalEn by rememberSaveable { mutableStateOf(false) }
    val targetSchemaId = if (managePersonalEn) "en_personal" else schemaId
    // selectedTab: 0 = 置顶词 (_top.txt), 1 = 自造词/英文词 (_user.txt), 2 = 待转正临时词 (.temp_phrases.tsv / .staging.tsv)
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val isTempTab = selectedTab == 2
    val isTopPinned = if (managePersonalEn || isTempTab) false else (selectedTab == 0)

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var displayLimit by remember(targetSchemaId, selectedTab, searchQuery) { mutableIntStateOf(100) }
    var showAddPhraseDialog by remember { mutableStateOf(false) }
    var editingPhraseEntry by remember { mutableStateOf<CustomUserPhraseFileEditor.UserPhraseEntry?>(null) }
    var showBatchTsvDialog by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<CustomUserPhraseFileEditor.UserPhraseEntry>>(emptyList()) }
    var tempEntries by remember {
        mutableStateOf<List<com.typefree.core.ime.enhancer.PersistentCodetablePhraseLearner.TempPhraseSnapshot>>(emptyList())
    }
    var isReloading by remember { mutableStateOf(false) }
    val isXiaoheSchema = targetSchemaId == "flypy"
    var fallbackReverseMap by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }

    val effectiveReverseMap = remember(isXiaoheSchema, rimeDataManager.activeReverseLookupMap, fallbackReverseMap, metadataVersion) {
        if (!isXiaoheSchema) {
            emptyMap()
        } else {
            rimeDataManager.activeReverseLookupMap.ifEmpty { fallbackReverseMap }
        }
    }

    LaunchedEffect(schemaId, metadataVersion) {
        if (isXiaoheSchema && rimeDataManager.activeReverseLookupMap.isEmpty() && fallbackReverseMap.isEmpty()) {
            fallbackReverseMap = withContext(Dispatchers.IO) {
                runCatching {
                    context.assets.open("flypy_dz.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
                        DirectCommandEngine.loadReverseLookupFromDictLines(lines)
                    }
                }.getOrDefault(emptyMap())
            }
        }
    }

    fun reloadList() {
        scope.launch {
            val (loadedActive, loadedTemp) = withContext(Dispatchers.IO) {
                val active = runCatching {
                    rimeDataManager.getUserPhraseEditor(targetSchemaId).listPhrases(isTopPinned)
                }.getOrDefault(emptyList())
                val temp = runCatching {
                    rimeDataManager.listTempStagingPhrasesSync(targetSchemaId)
                }.getOrDefault(emptyList())
                active to temp
            }
            entries = loadedActive
            tempEntries = loadedTemp
        }
    }

    LaunchedEffect(targetSchemaId, isTopPinned, isTempTab, deployState, metadataVersion) {
        reloadList()
    }

    val normalizedQuery = remember(searchQuery) { searchQuery.trim().lowercase() }
    val filteredEntries = remember(entries, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            entries
        } else {
            entries.filter {
                it.word.lowercase().contains(normalizedQuery) || it.code.lowercase().contains(normalizedQuery)
            }
        }
    }
    val filteredTempEntries = remember(tempEntries, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            tempEntries
        } else {
            tempEntries.filter {
                it.word.lowercase().contains(normalizedQuery) || it.code.lowercase().contains(normalizedQuery)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LocalizedCodetableSegmentTab(
                    title = tr("当前方案 ($schemaId)", "Active ($schemaId)", "目前方案 ($schemaId)"),
                    selected = !managePersonalEn,
                    onClick = {
                        managePersonalEn = false
                        if (selectedTab !in 0..2) selectedTab = 0
                    },
                    modifier = Modifier.weight(1f)
                )
                LocalizedCodetableSegmentTab(
                    title = tr("个人英文 (en_personal)", "Personal English", "個人英文 (en_personal)"),
                    selected = managePersonalEn,
                    onClick = {
                        managePersonalEn = true
                        if (selectedTab == 0) selectedTab = 1
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!managePersonalEn) {
                    LocalizedCodetableSegmentTab(
                        title = tr("置顶词", "Pinned", "置頂詞"),
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.weight(1f)
                    )
                    LocalizedCodetableSegmentTab(
                        title = tr("自造词", "User", "自造詞"),
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f)
                    )
                    LocalizedCodetableSegmentTab(
                        title = tr("待转正 (${tempEntries.size})", "Staging (${tempEntries.size})", "待轉正 (${tempEntries.size})"),
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    LocalizedCodetableSegmentTab(
                        title = tr("已生效英文词", "Active Words", "已生效英文詞"),
                        selected = selectedTab != 2,
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f)
                    )
                    LocalizedCodetableSegmentTab(
                        title = tr("待转正 (${tempEntries.size})", "Staging (${tempEntries.size})", "待轉正 (${tempEntries.size})"),
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    editingPhraseEntry = null
                    showAddPhraseDialog = true
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = when {
                        managePersonalEn -> tr("添加英文词", "Add English Word", "新增英文詞")
                        isTopPinned -> tr("添加置顶词条", "Add Pinned Phrase", "新增置頂詞條")
                        else -> tr("添加自造词条", "Add User Phrase", "新增自造詞條")
                    },
                    fontWeight = FontWeight.Bold
                )
            }

            OutlinedButton(
                onClick = { showBatchTsvDialog = true },
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = tr("批量 TSV", "Batch TSV", "批次 TSV"),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = tr("清空搜索", "Clear", "清空搜尋"),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            },
            placeholder = {
                Text(
                    text = tr("搜索词条或编码…", "Search phrase or code…", "搜尋詞條或編碼…"),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        )

        if (isTempTab) {
            if (filteredTempEntries.isEmpty()) {
                Text(
                    text = if (normalizedQuery.isEmpty()) {
                        tr(
                            "暂无待转正临时词（开启双层自动造词或英文记忆后，未满转正次数的词条会显示在此处）",
                            "No staging phrases yet",
                            "尚無待轉正臨時詞（開啟雙層自動造詞或英文記憶後，未滿轉正次數的詞條會顯示在此處）"
                        )
                    } else {
                        tr("没有匹配的待转正词条", "No matching staging phrases", "沒有符合的待轉正詞條")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                val visibleTemp = filteredTempEntries.take(displayLimit)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleTemp.forEach { item ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    LocalizedCodetableBadgePill(
                                        text = "${item.count}/${item.targetCount}",
                                        highlight = false,
                                        monospace = true
                                    )
                                    LocalizedCodetableBadgePill(text = item.code, highlight = true, monospace = true)
                                    Text(
                                        text = item.word,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                val ok = withContext(Dispatchers.IO) {
                                                    rimeDataManager.promoteTempStagingPhraseSync(
                                                        schemaId = targetSchemaId,
                                                        word = item.word,
                                                        code = item.code,
                                                        isTopPinned = false
                                                    )
                                                }
                                                if (ok) {
                                                    reloadList()
                                                    onFeedback(
                                                        true,
                                                        AppStrings.pick(
                                                            appLang,
                                                            "✓ 已提前转正「${item.word}」并立即生效",
                                                            "✓ Promoted \"${item.word}\" · Active now",
                                                            "✓ 已提前轉正「${item.word}」並立即生效"
                                                        )
                                                    )
                                                }
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(tr("转正", "Promote", "轉正"), style = MaterialTheme.typography.labelMedium)
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                val removed = withContext(Dispatchers.IO) {
                                                    rimeDataManager.removeTempStagingPhraseSync(
                                                        schemaId = targetSchemaId,
                                                        word = item.word,
                                                        code = item.code
                                                    )
                                                }
                                                if (removed) {
                                                    reloadList()
                                                    onFeedback(
                                                        true,
                                                        AppStrings.pick(
                                                            appLang,
                                                            "✓ 已移除临时词「${item.word}」",
                                                            "✓ Dismissed \"${item.word}\"",
                                                            "✓ 已移除臨時詞「${item.word}」"
                                                        )
                                                    )
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = tr("删除临时词", "Delete", "刪除臨時詞"),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (filteredTempEntries.size > visibleTemp.size) {
                        val remaining = filteredTempEntries.size - visibleTemp.size
                        TextButton(
                            onClick = { displayLimit += 100 },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(tr("显示更多（剩余 $remaining 条）", "Show More ($remaining left)", "顯示更多（剩餘 $remaining 條）"))
                        }
                    }
                }
            }
        } else if (filteredEntries.isEmpty()) {
            Text(
                text = if (normalizedQuery.isNotEmpty()) {
                    tr("没有匹配的词条", "No matching phrases", "沒有符合的詞條")
                } else if (isTopPinned) {
                    tr("暂无置顶词记录", "No pinned phrases yet", "尚無置頂詞記錄")
                } else {
                    tr("暂无自造词记录", "No user phrases yet", "尚無自造詞記錄")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        } else {
            val visibleActive = filteredEntries.take(displayLimit)
            Text(
                text = tr(
                    "当前列表共 ${filteredEntries.size} 条（增删改与置顶切换均自动即时热生效）",
                    "${filteredEntries.size} entries (edits hot-reload automatically)",
                    "目前清單共 ${filteredEntries.size} 條（增刪改與置頂切換均自動即時熱生效）"
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                visibleActive.forEach { item ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LocalizedCodetableBadgePill(text = item.code, highlight = true, monospace = true)
                                Text(
                                    text = item.word,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (!managePersonalEn) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                val toggledResult = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        rimeDataManager.updatePersonalPhraseSync(
                                                            schemaId = targetSchemaId,
                                                            oldWord = item.word,
                                                            oldCode = item.code,
                                                            oldIsTopPinned = item.isTopPinned,
                                                            newWord = item.word,
                                                            newCode = item.code,
                                                            newIsTopPinned = !item.isTopPinned,
                                                            fallbackReverseMap = effectiveReverseMap
                                                        )
                                                    }
                                                }
                                                toggledResult.onSuccess {
                                                    reloadList()
                                                    onFeedback(
                                                        true,
                                                        if (!item.isTopPinned) {
                                                            AppStrings.pick(appLang, "✓ 已将「${item.word}」设为置顶词并生效", "✓ Pinned \"${item.word}\"", "✓ 已將「${item.word}」設為置頂詞並生效")
                                                        } else {
                                                            AppStrings.pick(appLang, "✓ 已将「${item.word}」转为普通自造词并生效", "✓ Unpinned \"${item.word}\"", "✓ 已將「${item.word}」轉為普通自造詞並生效")
                                                        }
                                                    )
                                                }.onFailure { err ->
                                                    onFeedback(false, err.message ?: "切换置顶失败")
                                                }
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = if (item.isTopPinned) tr("取消置顶", "Unpin", "取消置頂") else tr("置顶", "Pin", "置頂"),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingPhraseEntry = item
                                        showAddPhraseDialog = true
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = tr("编辑词条", "Edit", "編輯詞條"),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            val removed = withContext(Dispatchers.IO) {
                                                rimeDataManager.removePersonalPhraseSync(
                                                    schemaId = targetSchemaId,
                                                    word = item.word,
                                                    code = item.code,
                                                    isTopPinned = item.isTopPinned
                                                )
                                            }
                                            if (removed) {
                                                reloadList()
                                                onFeedback(
                                                    true,
                                                    AppStrings.pick(
                                                        appLang,
                                                        "✓ 已删除「${item.word}」并立即生效",
                                                        "✓ Removed \"${item.word}\" · Active now",
                                                        "✓ 已刪除「${item.word}」並立即生效"
                                                    )
                                                )
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = tr("删除词条", "Delete", "刪除詞條"),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                if (filteredEntries.size > visibleActive.size) {
                    val remaining = filteredEntries.size - visibleActive.size
                    TextButton(
                        onClick = { displayLimit += 100 },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(tr("显示更多词条（剩余 $remaining 条）", "Show More ($remaining left)", "顯示更多詞條（剩餘 $remaining 條）"))
                    }
                }
            }
        }

        OutlinedButton(
            onClick = {
                isReloading = true
                scope.launch {
                    try {
                        val resultState = withContext(Dispatchers.IO) {
                            rimeDataManager.reloadActiveEnhancedSchema(schemaId)
                        }
                        if (resultState is RimeDeploymentState.Error) {
                            onFeedback(
                                false,
                                AppStrings.pick(appLang, "重新部署失败: ${resultState.message}", "Redeploy failed: ${resultState.message}", "重新部署失敗: ${resultState.message}")
                            )
                        } else {
                            onFeedback(
                                true,
                                AppStrings.pick(appLang, "✓ 已重新部署「$schemaId」", "✓ Redeployed \"$schemaId\"", "✓ 已重新部署「$schemaId」")
                            )
                            Toast.makeText(
                                context,
                                AppStrings.pick(appLang, "✓ 词库已重新部署生效", "✓ Lexicon redeployed", "✓ 詞庫已重新部署生效"),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } catch (e: Exception) {
                        onFeedback(
                            false,
                            AppStrings.pick(appLang, "重新部署失败: ${e.message ?: "未知错误"}", "Redeploy failed: ${e.message ?: "Error"}", "重新部署失敗: ${e.message ?: "未知錯誤"}")
                        )
                    } finally {
                        isReloading = false
                    }
                }
            },
            enabled = !isBusy && !isReloading,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp)
        ) {
            if (isReloading) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("正在部署...", "Deploying...", "正在部署..."))
            } else {
                Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("手动完整重部署词库", "Full Redeploy Lexicon", "手動完整重部署詞庫"), fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showAddPhraseDialog) {
        val editing = editingPhraseEntry
        LocalizedAddUserPhraseDialog(
            schemaId = targetSchemaId,
            initialIsTopPinned = editing?.isTopPinned ?: isTopPinned,
            editingEntry = editing,
            codeDeriver = { raw ->
                rimeDataManager.derivePhraseCodeForSchema(targetSchemaId, raw, effectiveReverseMap)
            },
            onDismiss = {
                showAddPhraseDialog = false
                editingPhraseEntry = null
            },
            onConfirmAdd = { cleanWord, cleanCode, targetTopPinned ->
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching {
                            if (editing != null) {
                                val resolved = rimeDataManager.updatePersonalPhraseSync(
                                    schemaId = targetSchemaId,
                                    oldWord = editing.word,
                                    oldCode = editing.code,
                                    oldIsTopPinned = editing.isTopPinned,
                                    newWord = cleanWord,
                                    newCode = cleanCode,
                                    newIsTopPinned = if (managePersonalEn) false else targetTopPinned,
                                    fallbackReverseMap = effectiveReverseMap
                                )
                                AppStrings.pick(
                                    appLang,
                                    "✓ 已修改为「$cleanWord ($resolved)」并立即生效",
                                    "✓ Updated \"$cleanWord ($resolved)\" · Active now",
                                    "✓ 已修改為「$cleanWord ($resolved)」並立即生效"
                                )
                            } else {
                                val cmdParsed = if (managePersonalEn) {
                                    null
                                } else {
                                    rimeDataManager.tryUpsertDirectCommandFromPhraseInput(
                                        rawWord = cleanWord,
                                        rawCode = cleanCode,
                                        schemaId = targetSchemaId
                                    )
                                }
                                when (cmdParsed) {
                                    is DdcmdParseResult.Accepted -> {
                                        val cmd = cmdParsed.command
                                        AppStrings.pick(
                                            appLang,
                                            "✓ 已自动识别为直通模板「${cmd.label}」(${cmd.code})，立即生效（支持换行与首部空格）",
                                            "✓ Saved as direct template \"${cmd.label}\" (${cmd.code}) · Ready immediately",
                                            "✓ 已自動識別為直通模板「${cmd.label}」(${cmd.code})，立即生效（支援換行與首部空格）"
                                        )
                                    }
                                    is DdcmdParseResult.Rejected -> {
                                        throw IllegalArgumentException(cmdParsed.reason)
                                    }
                                    null -> {
                                        val effectiveTop = if (managePersonalEn) false else targetTopPinned
                                        val resolved = rimeDataManager.addPersonalPhraseSync(
                                            schemaId = targetSchemaId,
                                            word = cleanWord,
                                            code = cleanCode,
                                            isTopPinned = effectiveTop,
                                            fallbackReverseMap = effectiveReverseMap
                                        )
                                        AppStrings.pick(
                                            appLang,
                                            "✓ 已写入「$cleanWord ($resolved)」并立即生效",
                                            "✓ Saved \"$cleanWord ($resolved)\" · Active now",
                                            "✓ 已寫入「$cleanWord ($resolved)」並立即生效"
                                        )
                                    }
                                }
                            }
                        }
                    }
                    val err = outcome.exceptionOrNull()
                    if (err != null) {
                        onFeedback(
                            false,
                            AppStrings.pick(appLang, "保存失败: ${err.message ?: "输入不合法"}", "Failed to save: ${err.message ?: "Invalid input"}", "儲存失敗: ${err.message ?: "輸入不合法"}")
                        )
                    } else {
                        selectedTab = if (managePersonalEn) 1 else if (targetTopPinned) 0 else 1
                        showAddPhraseDialog = false
                        editingPhraseEntry = null
                        reloadList()
                        onFeedback(true, outcome.getOrThrow())
                    }
                }
            }
        )
    }

    if (showBatchTsvDialog) {
        LocalizedBatchPhraseTsvDialog(
            context = context,
            rimeDataManager = rimeDataManager,
            schemaId = targetSchemaId,
            effectiveReverseMap = effectiveReverseMap,
            onDismiss = { showBatchTsvDialog = false },
            onImported = { summaryMsg ->
                reloadList()
                onFeedback(true, summaryMsg)
            }
        )
    }
}

@Composable
private fun LocalizedAddUserPhraseDialog(
    schemaId: String,
    initialIsTopPinned: Boolean,
    editingEntry: CustomUserPhraseFileEditor.UserPhraseEntry? = null,
    codeDeriver: (String) -> String?,
    onDismiss: () -> Unit,
    onConfirmAdd: (word: String, code: String, isTopPinned: Boolean) -> Unit
) {
    var wordInput by rememberSaveable(editingEntry?.word) { mutableStateOf(editingEntry?.word.orEmpty()) }
    var codeInput by rememberSaveable(editingEntry?.code) { mutableStateOf(editingEntry?.code.orEmpty()) }
    var codeManuallyEdited by rememberSaveable(editingEntry?.code) { mutableStateOf(editingEntry != null) }
    var targetTopPinned by rememberSaveable(editingEntry?.isTopPinned, initialIsTopPinned) {
        mutableStateOf(editingEntry?.isTopPinned ?: initialIsTopPinned)
    }

    val isPersonalEn = schemaId == "en_personal"
    val isXiaoheSchema = schemaId == "flypy"
    val isCmdExprInput = remember(wordInput) {
        val trimmed = wordInput.trim()
        editingEntry == null && !isPersonalEn && (
            DdcmdCompatibilityParser.isCmdExpression(trimmed) ||
                (trimmed.contains('\t') && trimmed.split('\t').any { DdcmdCompatibilityParser.isCmdExpression(it) })
            )
    }
    val derivedCode = remember(schemaId, wordInput, isCmdExprInput) {
        if (!isCmdExprInput) codeDeriver(wordInput) else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (editingEntry != null) {
                    tr("编辑个人词条 ($schemaId)", "Edit Phrase ($schemaId)", "編輯個人詞條 ($schemaId)")
                } else {
                    tr("添加个人词条 ($schemaId)", "Add Phrase ($schemaId)", "新增個人詞條 ($schemaId)")
                }
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!isPersonalEn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LocalizedCodetableSegmentTab(
                            title = tr("置顶词 (_top.txt)", "Pinned (_top)", "置頂詞 (_top.txt)"),
                            selected = targetTopPinned,
                            onClick = { targetTopPinned = true },
                            modifier = Modifier.weight(1f)
                        )
                        LocalizedCodetableSegmentTab(
                            title = tr("自造词 (_user.txt)", "User (_user)", "自造詞 (_user.txt)"),
                            selected = !targetTopPinned,
                            onClick = { targetTopPinned = false },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                OutlinedTextField(
                    value = wordInput,
                    onValueChange = { next ->
                        val tabParts = if (!isPersonalEn && next.contains('\t')) {
                            next.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
                        } else {
                            emptyList()
                        }
                        if (tabParts.size >= 2 && DdcmdCompatibilityParser.isCmdExpression(tabParts[0])) {
                            wordInput = tabParts[0]
                            codeInput = tabParts[1]
                            codeManuallyEdited = true
                        } else if (tabParts.size >= 2 && DdcmdCompatibilityParser.isCmdExpression(tabParts[1])) {
                            wordInput = tabParts[1]
                            codeInput = tabParts[0]
                            codeManuallyEdited = true
                        } else {
                            wordInput = next
                            if (!codeManuallyEdited && (isPersonalEn || !DdcmdCompatibilityParser.isCmdExpression(next))) {
                                val auto = codeDeriver(next)
                                if (auto != null) {
                                    codeInput = auto
                                } else if (next.trim().length < 2) {
                                    codeInput = ""
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = !isCmdExprInput,
                    maxLines = if (isCmdExprInput) 4 else 1,
                    shape = RoundedCornerShape(10.dp),
                    label = { Text(tr("词条 *", "Word / Phrase *", "詞條 *")) },
                    placeholder = {
                        Text(
                            if (isXiaoheSchema) {
                                tr("输入 2~4+ 汉字，如：双拼输入", "2–4+ Chinese chars, e.g. 双拼输入", "輸入 2~4+ 漢字，如：雙拼輸入")
                            } else {
                                tr("输入要添加的词条", "Enter word or phrase", "輸入要新增的詞條")
                            }
                        )
                    }
                )

                if (!isPersonalEn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = {
                                codeInput = it
                                codeManuallyEdited = true
                            },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            label = { Text(tr("编码 *", "Code *", "編碼 *")) },
                            placeholder = {
                                Text(
                                    if (isXiaoheSchema) {
                                        tr("如：uupb", "e.g. uupb", "如：uupb")
                                    } else {
                                        tr("输入当前方案对应的编码", "Enter code for this schema", "輸入目前方案對應的編碼")
                                    }
                                )
                            }
                        )
                        if (derivedCode != null) {
                            FilledTonalButton(
                                onClick = {
                                    codeInput = derivedCode
                                    codeManuallyEdited = false
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp)
                            ) {
                                Text(
                                    text = tr("自动算码", "Auto Code", "自動算碼"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                if (isCmdExprInput) {
                    Text(
                        text = tr(
                            "检测到 \$cmd / \$ddcmd 直通模板：保存后将自动写入直通命令并立即生效，支持 \\r\\n 换行与首部空格",
                            "Detected \$cmd / \$ddcmd template: saves directly as an active direct command (supports \\r\\n newlines & leading spaces)",
                            "偵測到 \$cmd / \$ddcmd 直通模板：儲存後將自動寫入直通命令並立即生效，支援 \\r\\n 換行與首部空格"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = TypeFreeEmerald,
                        fontWeight = FontWeight.SemiBold
                    )
                } else if (isXiaoheSchema) {
                    if (derivedCode != null) {
                        Text(
                            text = tr("按单字反查表推算小鹤 4 码：$derivedCode", "Derived Flypy 4-code: $derivedCode", "按單字反查表推算小鶴 4 碼：$derivedCode"),
                            style = MaterialTheme.typography.labelSmall,
                            color = TypeFreeEmerald,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (wordInput.trim().isNotEmpty()) {
                        Text(
                            text = tr(
                                "输入 2~4+ 个纯汉字可自动推导小鹤 4 码，也可手动填写自定义编码",
                                "Enter 2+ Chinese chars to auto-derive Flypy 4-code, or type any custom code",
                                "輸入 2~4+ 個純漢字可自動推導小鶴 4 碼，也可手動填寫自訂編碼"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = wordInput.isNotBlank() && (isPersonalEn || codeInput.isNotBlank() || derivedCode != null),
                onClick = {
                    val finalCode = if (isPersonalEn) {
                        wordInput.trim().lowercase()
                    } else {
                        codeInput.trim().ifEmpty { derivedCode.orEmpty() }
                    }
                    onConfirmAdd(wordInput.trim(), finalCode, targetTopPinned)
                }
            ) {
                Text(
                    if (editingEntry != null) {
                        tr("保存修改", "Save Changes", "儲存修改")
                    } else {
                        tr("写入词库", "Save Phrase", "寫入詞庫")
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("取消", "Cancel", "取消"))
            }
        }
    )
}

@Composable
private fun LocalizedBatchPhraseTsvDialog(
    context: Context,
    rimeDataManager: RimeDataManager,
    schemaId: String,
    effectiveReverseMap: Map<String, List<String>>,
    onDismiss: () -> Unit,
    onImported: (String) -> Unit
) {
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    val isPersonalEn = schemaId == "en_personal"
    var tsvBuffer by remember { mutableStateOf("") }
    var defaultTopPinned by rememberSaveable { mutableStateOf(false) }
    var isWorking by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    fun loadExport() {
        scope.launch {
            isWorking = true
            val exported = withContext(Dispatchers.IO) {
                runCatching { rimeDataManager.exportPersonalPhrasesTsvSync(schemaId) }.getOrDefault("")
            }
            tsvBuffer = exported
            isError = false
            statusMessage = if (exported.isBlank()) {
                AppStrings.pick(appLang, "当前词库为空，可直接在下方粘贴多行词条导入", "Lexicon is empty — paste multi-line entries below", "目前詞庫為空，可直接在下方貼上多行詞條匯入")
            } else {
                val count = exported.lineSequence().count { it.isNotBlank() && !it.trim().startsWith("#") }
                AppStrings.pick(appLang, "已加载当前词库共 $count 条记录", "Loaded $count entries", "已載入目前詞庫共 $count 條記錄")
            }
            isWorking = false
        }
    }

    LaunchedEffect(schemaId) {
        loadExport()
    }

    AlertDialog(
        onDismissRequest = { if (!isWorking) onDismiss() },
        title = {
            Text(tr("批量粘贴 / 导出 TSV ($schemaId)", "Batch TSV ($schemaId)", "批次貼上 / 匯出 TSV ($schemaId)"))
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (isPersonalEn) {
                        tr("每行一个 3~24 位纯英文单词，支持一键复制备份或粘贴批量导入。", "One 3–24 letter English word per line.", "每行一個 3~24 位純英文單詞，支援一鍵複製備份或貼上批次匯入。")
                    } else {
                        tr("支持「词条\t编码」「编码\t汉字词条」「词条 编码」或仅粘贴词条自动推码；支持 # [置顶词] / # [自造词] 分组。", "Supports 'word\\tcode', 'code\\tword', 'word code', or bare phrases with auto-derived codes.", "支援「詞條\t編碼」「編碼\t漢字詞條」「詞條 編碼」或僅貼上詞條自動推碼。")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!isPersonalEn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LocalizedCodetableSegmentTab(
                            title = tr("默认入自造词", "Default: User", "預設入自造詞"),
                            selected = !defaultTopPinned,
                            onClick = { defaultTopPinned = false },
                            modifier = Modifier.weight(1f)
                        )
                        LocalizedCodetableSegmentTab(
                            title = tr("默认入置顶词", "Default: Pinned", "預設入置頂詞"),
                            selected = defaultTopPinned,
                            onClick = { defaultTopPinned = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { loadExport() },
                        enabled = !isWorking,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(tr("读取词库", "Load TSV", "讀取詞庫"), style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("TypeFree Lexicon TSV", tsvBuffer))
                            isError = false
                            statusMessage = AppStrings.pick(appLang, "✓ 已复制到剪贴板", "✓ Copied to clipboard", "✓ 已複製到剪貼簿")
                        },
                        enabled = tsvBuffer.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(tr("复制全部", "Copy All", "複製全部"), style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = {
                            tsvBuffer = ""
                            statusMessage = null
                        },
                        enabled = tsvBuffer.isNotEmpty()
                    ) {
                        Text(tr("清空", "Clear", "清空"), style = MaterialTheme.typography.labelMedium)
                    }
                }

                OutlinedTextField(
                    value = tsvBuffer,
                    onValueChange = { tsvBuffer = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 240.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    placeholder = {
                        Text(
                            text = if (isPersonalEn) "WorkBuddy\nTypeFree" else "双拼输入\tuupb\n反重力\tfzli",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                )

                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isError) MaterialTheme.colorScheme.error else TypeFreeEmerald,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isWorking && tsvBuffer.isNotBlank(),
                onClick = {
                    scope.launch {
                        isWorking = true
                        val outcome = withContext(Dispatchers.IO) {
                            runCatching {
                                rimeDataManager.importPersonalPhrasesTsvSync(
                                    schemaId = schemaId,
                                    rawText = tsvBuffer,
                                    defaultIsTopPinned = defaultTopPinned,
                                    fallbackReverseMap = effectiveReverseMap
                                )
                            }
                        }
                        isWorking = false
                        outcome.onSuccess { res ->
                            val msg = AppStrings.pick(
                                appLang,
                                "✓ 批量导入完成：新增 ${res.totalAdded} 条，跳过重复 ${res.skippedDuplicateCount} 条" +
                                    if (res.invalidLineCount > 0) "，忽略无效行 ${res.invalidLineCount} 条" else "",
                                "✓ Imported ${res.totalAdded} entries (${res.skippedDuplicateCount} duplicates skipped)",
                                "✓ 批次匯入完成：新增 ${res.totalAdded} 條，跳過重複 ${res.skippedDuplicateCount} 條"
                            )
                            isError = false
                            statusMessage = msg
                            onImported(msg)
                        }.onFailure { err ->
                            isError = true
                            statusMessage = err.message ?: "导入失败"
                        }
                    }
                }
            ) {
                Text(tr("执行导入", "Import", "執行匯入"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isWorking) {
                Text(tr("关闭", "Close", "關閉"))
            }
        }
    )
}

@Composable
private fun LocalizedSubDictManagerSection(
    context: Context,
    rimeDataManager: RimeDataManager,
    schemaId: String,
    deployState: RimeDeploymentState,
    metadataVersion: Long,
    isBusy: Boolean,
    onFeedback: (Boolean, String) -> Unit
) {
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    var subDicts by remember { mutableStateOf<List<SubDictToggleManager.SubDictDescriptor>>(emptyList()) }
    var isImportingExt by remember { mutableStateOf(false) }
    var isReloading by remember { mutableStateOf(false) }
    var previewSpec by remember { mutableStateOf<CustomDictPreviewSpec?>(null) }

    fun refreshSubDicts() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    rimeDataManager.getSubDictToggleManager().listAvailableSubDicts(schemaId)
                }.getOrDefault(emptyList())
            }
            subDicts = loaded
        }
    }

    LaunchedEffect(schemaId, deployState, metadataVersion) {
        refreshSubDicts()
    }

    val extDictPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isImportingExt = true
            scope.launch {
                try {
                    val fileName = resolveStudioDocName(context, uri) ?: "custom_ext.tsv"
                    val descriptor = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            rimeDataManager.importExtSubDictionary(fileName, stream, schemaId)
                        } ?: throw IllegalArgumentException(
                            AppStrings.pick(appLang, "无法读取所选词库文件", "Cannot read selected file", "無法讀取所選詞庫檔案")
                        )
                    }
                    refreshSubDicts()
                    val okMsg = AppStrings.pick(
                        appLang,
                        "✓ 已导入并生效扩展词库「${descriptor.displayName}」（共 ${descriptor.entryCount} 词，点击词库可查看词条）",
                        "✓ Imported & activated \"${descriptor.displayName}\" (${descriptor.entryCount} words)",
                        "✓ 已匯入並生效擴充詞庫「${descriptor.displayName}」（共 ${descriptor.entryCount} 詞）"
                    )
                    onFeedback(true, okMsg)
                    Toast.makeText(context, okMsg, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    onFeedback(
                        false,
                        AppStrings.pick(
                            appLang,
                            "导入扩展词库失败: ${e.message ?: "格式错误"}",
                            "Failed to import ext dict: ${e.message ?: "Invalid format"}",
                            "匯入擴充詞庫失敗: ${e.message ?: "格式錯誤"}"
                        )
                    )
                } finally {
                    isImportingExt = false
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (subDicts.isEmpty()) {
            Text(
                text = tr(
                    "未发现可用子词库或 ext/ 扩展词库，可点击下方导入 .dict.yaml / .tsv / .txt 词库。",
                    "No sub-dictionaries or ext/ files yet. Import a .dict.yaml / .tsv / .txt lexicon below.",
                    "未發現可用子詞庫或 ext/ 擴充詞庫，可點擊下方匯入 .dict.yaml / .tsv / .txt 詞庫。"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            subDicts.forEach { desc ->
                val openPreview = {
                    val isEditableExt = !desc.isBuiltIn
                    previewSpec = CustomDictPreviewSpec(
                        title = desc.displayName,
                        relativePath = desc.relativePath,
                        isPinyin = false,
                        canDelete = isEditableExt,
                        loadPage = { query, limit ->
                            rimeDataManager.getSubDictToggleManager().previewSubDict(desc.name, query, limit)
                        },
                        onDelete = if (isEditableExt) {
                            {
                                rimeDataManager.removeExtSubDictionary(desc.name, schemaId)
                                refreshSubDicts()
                                val msg = AppStrings.pick(
                                    appLang,
                                    "已移除扩展词库「${desc.displayName}」",
                                    "Removed ext dict \"${desc.displayName}\"",
                                    "已移除擴充詞庫「${desc.displayName}」"
                                )
                                onFeedback(true, msg)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            null
                        },
                        onUpdateEntry = if (isEditableExt) {
                            { entry, newWord, newCode, newWeight ->
                                val ok = rimeDataManager.updateCustomDictEntrySync(
                                    isPinyin = false,
                                    schemaId = schemaId,
                                    dictIdOrStem = desc.name,
                                    lineIndex = entry.lineIndex,
                                    expectedWord = entry.word,
                                    newWord = newWord,
                                    newCode = newCode,
                                    newWeight = newWeight
                                )
                                if (ok) refreshSubDicts()
                                ok
                            }
                        } else null,
                        onRemoveEntry = if (isEditableExt) {
                            { entry ->
                                val ok = rimeDataManager.removeCustomDictEntrySync(
                                    isPinyin = false,
                                    schemaId = schemaId,
                                    dictIdOrStem = desc.name,
                                    lineIndex = entry.lineIndex,
                                    expectedWord = entry.word
                                )
                                if (ok) refreshSubDicts()
                                ok
                            }
                        } else null,
                        onReadSource = if (isEditableExt) {
                            { rimeDataManager.readCustomDictEditableSourceSync(isPinyin = false, dictIdOrStem = desc.name) }
                        } else null,
                        onSaveSource = if (isEditableExt) {
                            { rawText ->
                                val res = rimeDataManager.saveCustomDictEditableSourceSync(
                                    isPinyin = false,
                                    schemaId = schemaId,
                                    dictIdOrStem = desc.name,
                                    rawText = rawText
                                )
                                if (res.first) refreshSubDicts()
                                res
                            }
                        } else null
                    )
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { openPreview() },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = desc.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                LocalizedCodetableBadgePill(
                                    text = if (desc.isBuiltIn) tr("内置", "Built-in", "內建") else tr("扩展", "Ext", "擴充"),
                                    highlight = !desc.isBuiltIn
                                )
                                if (desc.entryCount > 0) {
                                    LocalizedCodetableBadgePill(
                                        text = tr("${desc.entryCount} 词", "${desc.entryCount} words", "${desc.entryCount} 詞"),
                                        highlight = false
                                    )
                                }
                            }
                            Text(
                                text = tr(
                                    "${desc.relativePath} · 点击查看词条",
                                    "${desc.relativePath} · Tap to view entries",
                                    "${desc.relativePath} · 點擊查看詞條"
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TypeFreeSwitch(
                            checked = desc.enabled,
                            onCheckedChange = { checked ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        rimeDataManager.getSubDictToggleManager()
                                            .setSubDictEnabled(schemaId, desc.name, checked)
                                        rimeDataManager.reloadActiveEnhancedSchema(schemaId)
                                    }
                                    refreshSubDicts()
                                    onFeedback(
                                        true,
                                        AppStrings.pick(
                                            appLang,
                                            "✓ ${desc.displayName} 已${if (checked) "启用" else "停用"}并生效",
                                            "✓ ${desc.displayName} ${if (checked) "enabled" else "disabled"}",
                                            "✓ ${desc.displayName} 已${if (checked) "啟用" else "停用"}並生效"
                                        )
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }

        previewSpec?.let { spec ->
            CustomDictEntriesPreviewDialog(
                spec = spec,
                onDismiss = { previewSpec = null }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    extDictPicker.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                },
                enabled = !isBusy && !isImportingExt,
                modifier = Modifier.weight(1.3f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (isImportingExt) {
                        tr("导入中...", "Importing...", "匯入中...")
                    } else {
                        tr("导入扩展词库 (.dict.yaml / .tsv / .txt)", "Import Ext (.dict.yaml / .tsv / .txt)", "匯入擴充詞庫 (.dict.yaml / .tsv / .txt)")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = {
                    isReloading = true
                    scope.launch {
                        try {
                            val resultState = withContext(Dispatchers.IO) {
                                rimeDataManager.reloadActiveEnhancedSchema(schemaId)
                            }
                            if (resultState is RimeDeploymentState.Error) {
                                onFeedback(
                                    false,
                                    AppStrings.pick(appLang, "重新部署失败: ${resultState.message}", "Redeploy failed: ${resultState.message}", "重新部署失敗: ${resultState.message}")
                                )
                            } else {
                                onFeedback(
                                    true,
                                    AppStrings.pick(appLang, "✓ 子词库配置已重新部署生效", "✓ Sub-dictionaries redeployed", "✓ 子詞庫設定已重新部署生效")
                                )
                            }
                        } catch (e: Exception) {
                            onFeedback(
                                false,
                                AppStrings.pick(appLang, "重新部署失败: ${e.message ?: "未知错误"}", "Redeploy failed: ${e.message ?: "Error"}", "重新部署失敗: ${e.message ?: "未知錯誤"}")
                            )
                        } finally {
                            isReloading = false
                        }
                    }
                },
                enabled = !isBusy && !isReloading,
                modifier = Modifier.weight(0.7f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (isReloading) tr("部署中...", "Deploying...", "部署中...") else tr("重新部署", "Redeploy", "重新部署"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun LocalizedShadowRulesSection(
    context: Context,
    rimeDataManager: RimeDataManager,
    schemaId: String,
    deployState: RimeDeploymentState,
    metadataVersion: Long,
    onFeedback: (Boolean, String) -> Unit
) {
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf(ShadowDictManager.ShadowRuleState()) }

    fun refreshRules() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    rimeDataManager.getShadowDictManager(schemaId).loadRules()
                }.getOrDefault(ShadowDictManager.ShadowRuleState())
            }
            rules = loaded
        }
    }

    LaunchedEffect(schemaId, deployState, metadataVersion) {
        refreshRules()
    }

    fun applyShadowMutation(feedbackText: String, mutation: (ShadowDictManager) -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) {
                mutation(rimeDataManager.getShadowDictManager(schemaId))
                if (rimeDataManager.isReady) {
                    runCatching { rimeDataManager.reloadActiveEnhancedSchema(schemaId) }
                }
            }
            refreshRules()
            onFeedback(true, feedbackText)
        }
    }

    val pinnedTotal = rules.pinnedByCode.values.sumOf { it.size }
    val blockedTotal = rules.blockedWords.size

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = tr(
                    "置顶 $pinnedTotal 条 · 屏蔽 $blockedTotal 词",
                    "$pinnedTotal pinned · $blockedTotal blocked",
                    "置頂 $pinnedTotal 條 · 封鎖 $blockedTotal 詞"
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = { refreshRules() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(tr("刷新", "Refresh", "重新整理"), style = MaterialTheme.typography.labelMedium)
                }
                if (rules.pinnedByCode.isNotEmpty() || rules.blockedWords.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            val clearMsg = AppStrings.pick(appLang, "✓ 已清空全部置顶与屏蔽规则", "✓ Cleared all pin & block rules", "✓ 已清空全部置頂與封鎖規則")
                            applyShadowMutation(clearMsg) { it.clearAll() }
                            Toast.makeText(context, clearMsg, Toast.LENGTH_SHORT).show()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(tr("清空全部", "Clear All", "清空全部"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (rules.pinnedByCode.isEmpty() && rules.blockedWords.isEmpty()) {
            Text(
                text = tr(
                    "暂无置顶或屏蔽规则。打字时长按候选词即可快速置顶首选或屏蔽词条。",
                    "No pin or block rules yet. Long-press any candidate on the keyboard to pin it to 1st or block it.",
                    "尚無置頂或封鎖規則。打字時長按候選詞即可快速置頂首選或封鎖詞條。"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            rules.pinnedByCode.forEach { (code, words) ->
                words.forEach { word ->
                    LocalizedShadowRuleRow(
                        tag = code,
                        tagHighlight = true,
                        word = word,
                        actionLabel = tr("取消置顶", "Unpin", "取消置頂"),
                        onAction = {
                            applyShadowMutation(
                                AppStrings.pick(appLang, "已取消置顶「$word ($code)」", "Unpinned \"$word ($code)\"", "已取消置頂「$word ($code)」")
                            ) {
                                it.unpinWord(code, word)
                            }
                        }
                    )
                }
            }
            rules.blockedWords.forEach { word ->
                LocalizedShadowRuleRow(
                    tag = tr("已屏蔽", "Blocked", "已封鎖"),
                    tagHighlight = false,
                    word = word,
                    actionLabel = tr("取消屏蔽", "Unblock", "取消封鎖"),
                    onAction = {
                        applyShadowMutation(
                            AppStrings.pick(appLang, "已取消屏蔽「$word」", "Unblocked \"$word\"", "已取消封鎖「$word」")
                        ) {
                            it.unblockWord(word)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun LocalizedShadowRuleRow(
    tag: String,
    tagHighlight: Boolean,
    word: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LocalizedCodetableBadgePill(text = tag, highlight = tagHighlight, monospace = tagHighlight)
                Text(
                    text = word,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (tagHighlight) MaterialTheme.colorScheme.primary else TypeFreeAmber
                )
            }
        }

        CodetableExtDictSampleHelper(context = androidx.compose.ui.platform.LocalContext.current)
    }
}

@Composable
private fun LocalizedCodetableSegmentTab(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun LocalizedCodetableBadgePill(
    text: String,
    highlight: Boolean,
    monospace: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (highlight) {
            TypeFreeEmerald.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    ) {
        Text(
            text = text,
            style = if (monospace) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.labelSmall
            },
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) TypeFreeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun LocalizedRimeDictionaryImportDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val appLang = LocalAppLanguage.current
    val coroutineScope = rememberCoroutineScope()

    var mainDictUri by remember { mutableStateOf<Uri?>(null) }
    var mainDictFileName by remember { mutableStateOf("") }
    var dzDictUri by remember { mutableStateOf<Uri?>(null) }
    var dzDictFileName by remember { mutableStateOf("") }

    var isPasteExpanded by remember { mutableStateOf(false) }
    var rawTsvText by rememberSaveable { mutableStateOf("") }

    var isImporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val fileMimeTypes = remember {
        arrayOf("text/*", "application/octet-stream", "*/*")
    }

    val mainDictLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            mainDictUri = uri
            mainDictFileName = resolveStudioDocName(context, uri) ?: uri.lastPathSegment ?: "dict.tsv"
            errorMessage = null
        }
    }

    val dzDictLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            dzDictUri = uri
            dzDictFileName = resolveStudioDocName(context, uri) ?: uri.lastPathSegment ?: "dz.tsv"
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isImporting) onDismiss()
        },
        title = {
            Text(
                text = tr("导入自定义 TSV 码表", "Import Custom TSV Codetable", "匯入自訂 TSV 碼表"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = tr(
                        "通过系统安全文件选择器选取手机中的 TSV/TXT 码表文件，纯本地写入应用私有空间。",
                        "Pick a TSV/TXT codetable file from your device. Stored strictly offline in app-private storage.",
                        "透過系統安全檔案選擇器選取手機中的 TSV/TXT 碼表檔案，純本機寫入應用私有空間。"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tr("主词库文件 (必需)", "Main Codetable File (Required)", "主詞庫檔案 (必需)"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = tr(
                                "格式: 编码\\t候选词1\\t候选词2...",
                                "Format: code\\tword1\\tword2...",
                                "格式: 編碼\\t候選詞1\\t候選詞2..."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (mainDictUri != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(TypeFreeEmerald.copy(alpha = 0.12f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = mainDictFileName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TypeFreeEmerald,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        mainDictUri = null
                                        mainDictFileName = ""
                                    },
                                    enabled = !isImporting,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = tr("清除", "Clear", "清除"),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = { mainDictLauncher.launch(fileMimeTypes) },
                                enabled = !isImporting,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(vertical = 8.dp)
                            ) {
                                Text(tr("选择主词库文件 (.tsv/.txt)", "Select Main TSV/TXT File", "選擇主詞庫檔案 (.tsv/.txt)"))
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tr("单字四码反查表 (可选)", "4-Code Reverse Lookup Table (Optional)", "單字四碼反查表 (可選)"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = tr(
                                "格式: 4码编码\\t单字（用于 ` 通配符反查）",
                                "Format: 4code\\tchar (used for '`' wildcard lookup)",
                                "格式: 4碼編碼\\t單字（用於 ` 萬用字元反查）"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (dzDictUri != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(TypeFreeEmerald.copy(alpha = 0.12f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = dzDictFileName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TypeFreeEmerald,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        dzDictUri = null
                                        dzDictFileName = ""
                                    },
                                    enabled = !isImporting,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = tr("清除", "Clear", "清除"),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = { dzDictLauncher.launch(fileMimeTypes) },
                                enabled = !isImporting,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(vertical = 8.dp)
                            ) {
                                Text(tr("选择反查表文件 (可选)", "Select Reverse Table (Optional)", "選擇反查表檔案 (可選)"))
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isPasteExpanded = !isPasteExpanded }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isPasteExpanded) {
                                tr("▼ 收起文本粘贴区", "▼ Hide Direct TSV Paste", "▼ 收起文字貼上區")
                            } else {
                                tr("▶ 展开文本直接粘贴区 (限小片段)", "▶ Paste Small TSV Snippet Directly", "▶ 展開文字直接貼上區 (限小片段)")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    SmoothDisclosure(expanded = isPasteExpanded) {
                        OutlinedTextField(
                            value = rawTsvText,
                            onValueChange = {
                                rawTsvText = it
                                if (it.isNotBlank()) mainDictUri = null
                            },
                            label = { Text(tr("粘贴主词库小片段 (TSV)", "Paste TSV Snippet", "貼上主詞庫小片段 (TSV)")) },
                            placeholder = { Text("uijm\\t时间\\t实践\\nxhyx\\t小鹤音形") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .height(90.dp),
                            maxLines = 4,
                            enabled = !isImporting
                        )
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (isImporting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = tr("正在导入并构建内存索引…", "Importing & indexing in memory…", "正在匯入並建立記憶體索引…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = {
            val canSubmit = (mainDictUri != null || rawTsvText.isNotBlank()) && !isImporting
            Button(
                onClick = {
                    isImporting = true
                    errorMessage = null
                    coroutineScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val dictIn = when {
                                    mainDictUri != null -> {
                                        context.contentResolver.openInputStream(mainDictUri!!)
                                            ?: throw IllegalStateException(
                                                AppStrings.pick(appLang, "无法读取选中的主词库文件", "Cannot read selected main file", "無法讀取選取的主詞庫檔案")
                                            )
                                    }
                                    rawTsvText.isNotBlank() -> ByteArrayInputStream(rawTsvText.toByteArray(Charsets.UTF_8))
                                    else -> throw IllegalStateException(
                                        AppStrings.pick(appLang, "请选择主词库文件或输入文本", "Please select a TSV file or paste text", "請選擇主詞庫檔案或輸入文字")
                                    )
                                }
                                val dzIn = dzDictUri?.let { context.contentResolver.openInputStream(it) }
                                dictIn.use { dStream ->
                                    if (dzIn != null) {
                                        dzIn.use { zStream ->
                                            FlypyDictionary.importCustomDictionary(context, dStream, zStream)
                                        }
                                    } else {
                                        FlypyDictionary.importCustomDictionary(context, dStream, null)
                                    }
                                }
                                TypeFreeApp.instance.reloadFlypyDictionary()
                            }
                            Toast.makeText(
                                context,
                                AppStrings.pick(appLang, "✓ 已导入自定义 TSV 码表", "✓ Imported custom TSV codetable", "✓ 已匯入自訂 TSV 碼表"),
                                Toast.LENGTH_LONG
                            ).show()
                            isImporting = false
                            onDismiss()
                        } catch (e: Exception) {
                            isImporting = false
                            errorMessage = e.message ?: AppStrings.pick(appLang, "导入失败", "Import failed", "匯入失敗")
                        }
                    }
                },
                enabled = canSubmit
            ) {
                Text(tr("开始导入", "Import", "開始匯入"))
            }
        },
        dismissButton = {
            TextButton(
                onClick = { if (!isImporting) onDismiss() },
                enabled = !isImporting
            ) {
                Text(tr("取消", "Cancel", "取消"))
            }
        }
    )
}

private fun resolveStudioDocName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx != -1 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun KeyboardAssetMetricTile(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = 1.dp)
                )
            }
        }
    }
}

private data class LocalUserDbPruneExecResult(
    val removedCount: Int,
    val savedBytes: Long
)

private fun formatUserDbBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
    }
}

private fun collectBuiltInPinyinDictFiles(sharedDir: File): List<File> {
    val cnDicts = File(sharedDir, "cn_dicts")
    if (!cnDicts.isDirectory) return emptyList()
    return cnDicts.listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".dict.yaml", ignoreCase = true) && !it.name.startsWith("user_") }
}

private fun collectSyncedUserDbTxtFiles(userDir: File): List<File> {
    val syncRoot = File(userDir, "sync")
    if (!syncRoot.isDirectory) return emptyList()
    return syncRoot.walkTopDown()
        .filter { it.isFile && it.name.endsWith(".userdb.txt", ignoreCase = true) }
        .toList()
}

private suspend fun previewLocalUserDbPrune(
    rimeDataManager: RimeDataManager
): Result<UserDbPrunePreview> = withContext(Dispatchers.IO) {
    runCatching {
        rimeDataManager.syncUserDataLocked()
        val userFiles = collectSyncedUserDbTxtFiles(rimeDataManager.userDir)
        val builtInFiles = collectBuiltInPinyinDictFiles(rimeDataManager.sharedDir)
        UserDbPruneScanner.scanFiles(
            userDbFiles = userFiles,
            builtInDictFiles = builtInFiles
        )
    }
}

private suspend fun executeLocalUserDbPrune(
    rimeDataManager: RimeDataManager
): Result<LocalUserDbPruneExecResult> = withContext(Dispatchers.IO) {
    runCatching {
        rimeDataManager.syncUserDataLocked()
        val userFiles = collectSyncedUserDbTxtFiles(rimeDataManager.userDir)
        val builtInFiles = collectBuiltInPinyinDictFiles(rimeDataManager.sharedDir)
        val preview = UserDbPruneScanner.scanFiles(
            userDbFiles = userFiles,
            builtInDictFiles = builtInFiles
        )
        if (preview.removableCount <= 0 || preview.matchedBuiltInWords.isEmpty()) {
            return@runCatching LocalUserDbPruneExecResult(removedCount = 0, savedBytes = 0L)
        }
        val backupDir = File(rimeDataManager.userDir, "userdb_prune_backup").apply { mkdirs() }
        var totalRemoved = 0
        var totalSavedBytes = 0L
        for (file in userFiles) {
            val rawText = file.readText(StandardCharsets.UTF_8)
            val backupFile = File(backupDir, "${file.parentFile?.name.orEmpty()}_${file.name}.bak")
            backupFile.writeText(rawText, StandardCharsets.UTF_8)
            val pruned = UserDbPruneScanner.pruneUserDbText(
                rawText = rawText,
                removableWords = preview.matchedBuiltInWords
            )
            if (pruned.removedCount > 0) {
                file.writeText(pruned.prunedText, StandardCharsets.UTF_8)
                totalRemoved += pruned.removedCount
                totalSavedBytes += pruned.savedBytes
            }
        }
        if (totalRemoved > 0) {
            rimeDataManager.syncExternalUserDbFromPeerSync(clearExistingUserDb = true)
        }
        LocalUserDbPruneExecResult(removedCount = totalRemoved, savedBytes = totalSavedBytes)
    }
}
