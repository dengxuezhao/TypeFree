package com.typefree.ime.ui.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.typefree.ime.data.InputScheme
import com.typefree.ime.i18n.AppLang
import com.typefree.ime.i18n.AppStrings
import com.typefree.ime.i18n.tr
import com.typefree.ime.ui.theme.TypeFreeEmerald
import kotlinx.coroutines.delay

/**
 * Strongly-typed anchor identifiers mounted on real settings cards/rows across the Android UI.
 */
enum class SettingAnchorId {
    // Home (2)
    HOME_FLOATING_BUBBLE,
    HOME_INSIGHTS_OVERVIEW,

    // Keyboard -> Schemes (23)
    KB_INPUT_SCHEME,
    KB_CANDIDATE_FONT,
    KB_HEIGHT_SCALE,
    KB_BOTTOM_LIFT,
    KB_SIDE_MARGIN,
    KB_FUZZY_PINYIN,
    KB_SPACE_LONG_PRESS,
    KB_LANGUAGE_KEY_ALIGNMENT,
    KB_DEFAULT_CHINESE,
    KB_DYNAMIC_FREQUENCY,
    KB_PREDICTION,
    KB_PINYIN_TYPO_CORRECTION,
    KB_FIVE_KEY_BOTTOM_ROW,
    KB_PERIOD_HOLD_TEMP_SHUANGPIN,
    KB_COMMA_PERIOD_QUICK_SELECT,
    KB_XIAOHE_DIRECT_COMMANDS,
    KB_XIAOHE_EMPTY_CODE_RULES,
    KB_NUMBER_ROW,
    KB_AUTO_NINE_GRID_NUMERIC,
    KB_BACKSPACE_SWIPE_CLEAR,
    KB_INLINE_PREEDIT,
    KB_ENGLISH_ASSIST,
    KB_PASSIVE_CALCULATOR,

    // Keyboard -> Keys & Gestures (4)
    KB_KEYCAP_BADGE_MODE,
    KB_GESTURE_26KEY,
    KB_GESTURE_T9,
    KB_QUICK_SYMBOLS,

    // Keyboard -> Dictionaries (11)
    KB_DICT_RIME_ICE,
    KB_DICT_CUSTOM_PINYIN,
    KB_DICT_USERDB_PRUNE,
    KB_DICT_GRAMMAR_MODEL,
    KB_DICT_PRESET_SCHEMAS,
    KB_DICT_CODETABLE_IMPORT,
    KB_DICT_USER_PHRASES,
    KB_DICT_SUBDICTS,
    KB_DICT_PIN_BLOCK,
    KB_DICT_CONTEXT_TRIGGERS,
    KB_DICT_AI_CONVERTER,

    // Voice & AI -> Voice & Hotwords (5)
    VOICE_LIVE_WRITE,
    VOICE_PAUSE_MEDIA,
    VOICE_WHISPER_MODE,
    VOICE_SURROUNDING_CONTEXT,
    VOICE_HOTWORDS,

    // Voice & AI -> AI Assist (3)
    AI_ASK_PILL,
    AI_SENTENCE_COMPLETION,
    AI_TONE_STYLES,

    // Voice & AI -> Models & API + Offline Models (4)
    API_MODEL_ROUTING,
    API_GATEWAY_PARAMS,
    OFFLINE_ROUTING_MODE,
    OFFLINE_LOCAL_MODELS,

    // General & Clipboard (7)
    CLIPBOARD_COMMON_PHRASES,
    CLIPBOARD_HISTORY_RULES,
    GENERAL_APPEARANCE,
    GENERAL_HAPTICS_AND_SOUND,
    GENERAL_APP_LANGUAGE,
    GENERAL_INCOGNITO_MODE,
    GENERAL_ABOUT_DIAGNOSTICS
}

/**
 * Declares which typing scheme family a setting takes effect in.
 */
enum class SettingSchemeScope {
    ALL,
    PINYIN_ONLY,
    CODETABLE_ONLY;

    fun isMatchedBy(inputScheme: InputScheme): Boolean = when (this) {
        ALL -> true
        PINYIN_ONLY -> inputScheme == InputScheme.RIME_PINYIN ||
            inputScheme == InputScheme.RIME_T9_PINYIN ||
            inputScheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY
        CODETABLE_ONLY -> inputScheme == InputScheme.FLYPY_TABLE ||
            inputScheme == InputScheme.RIME_CUSTOM
    }

    fun mismatchBadgeLabel(lang: AppLang): String? = when (this) {
        ALL -> null
        PINYIN_ONLY -> AppStrings.pick(lang, "仅拼音方案生效", "Pinyin schemes only", "僅拼音方案生效")
        CODETABLE_ONLY -> AppStrings.pick(lang, "仅码表方案生效", "Codetable schemes only", "僅碼表方案生效")
    }
}

enum class SettingsSearchOverlay {
    CLIPBOARD,
    OFFLINE_MODELS,
    INSIGHTS
}

/**
 * Collapsible section & inner sub-tab identifiers observed by destination screens on search jump.
 */
object SettingsExpandSectionIds {
    const val KB_FUZZY_MATRIX = "kb_fuzzy_matrix"
    const val KB_ADVANCED_TUNING = "kb_advanced_tuning"

    const val KB_GESTURE_26 = "kb_gesture_26"
    const val KB_GESTURE_T9 = "kb_gesture_t9"
    const val KB_GESTURE_QUICK_SYMBOLS = "kb_gesture_quick_symbols"

    const val KB_CODETABLE_PRESETS = "kb_codetable_presets"
    const val KB_CODETABLE_USER_PHRASES = "kb_codetable_user_phrases"
    const val KB_CODETABLE_SUBDICTS = "kb_codetable_subdicts"
    const val KB_CODETABLE_SHADOW = "kb_codetable_shadow"
    const val KB_CODETABLE_CONTEXT_TRIGGERS = "kb_codetable_context_triggers"

    const val VOICE_HOTWORDS = "voice_hotwords"
    const val API_ADVANCED_DRAWER = "api_advanced_drawer"

    const val GENERAL_HAPTIC_TUNING = "general_haptic_tuning"
    const val GENERAL_LANGUAGE = "general_language"
    const val GENERAL_STATS_PRIVACY = "general_stats_privacy"
    const val GENERAL_DIAGNOSTICS = "general_diagnostics"

    const val CLIPBOARD_TAB_PHRASES = "clipboard_tab_phrases"
    const val CLIPBOARD_TAB_RULES = "clipboard_tab_rules"
}

data class SettingsSearchTarget(
    val tab: Int,
    val keyboardSubTab: Int? = null,
    val voiceAiSubTab: Int? = null,
    val openOverlay: SettingsSearchOverlay? = null,
    val expandSectionId: String? = null,
    val anchorId: SettingAnchorId
)

@Stable
class SettingsSearchController(
    private val onRouteTarget: (SettingsSearchTarget) -> Unit
) {
    var isSheetOpen by mutableStateOf(false)
        private set

    var pendingAnchorId by mutableStateOf<SettingAnchorId?>(null)
        private set

    var activeHighlightAnchorId by mutableStateOf<SettingAnchorId?>(null)
        private set

    var activeExpandSectionId by mutableStateOf<String?>(null)
        private set

    var expandRequestToken by mutableIntStateOf(0)
        private set

    var navigationToken by mutableIntStateOf(0)
        private set

    var highlightToken by mutableIntStateOf(0)
        private set

    private var lastNavigateEpochMs by mutableLongStateOf(0L)

    var recentQueries by mutableStateOf<List<String>>(emptyList())
        private set

    fun open() {
        isSheetOpen = true
    }

    fun close() {
        isSheetOpen = false
    }

    fun recordQuery(rawQuery: String) {
        val clean = rawQuery.trim()
        if (clean.isEmpty()) return
        val deduped = recentQueries.filterNot { it.equals(clean, ignoreCase = true) }
        recentQueries = (listOf(clean) + deduped).take(MAX_RECENT_QUERIES)
    }

    fun removeRecentQuery(query: String) {
        recentQueries = recentQueries.filterNot { it.equals(query, ignoreCase = true) }
    }

    fun clearRecentQueries() {
        recentQueries = emptyList()
    }

    fun navigateTo(entry: SettingsSearchEntry, searchQueryToRemember: String = "") {
        if (searchQueryToRemember.isNotBlank()) {
            recordQuery(searchQueryToRemember)
        }
        isSheetOpen = false
        val target = entry.target
        lastNavigateEpochMs = System.currentTimeMillis()
        activeExpandSectionId = target.expandSectionId
        if (target.expandSectionId != null) {
            expandRequestToken += 1
        }
        pendingAnchorId = target.anchorId
        activeHighlightAnchorId = null
        navigationToken += 1
        onRouteTarget(target)
    }

    /**
     * Returns true when a recent search navigation requested expanding one of [sectionIds].
     * Automatically expires stale requests so switching tabs later never re-expands manually closed cards.
     */
    fun isExpandRequestActive(vararg sectionIds: String): Boolean {
        val current = activeExpandSectionId ?: return false
        if (sectionIds.none { it == current }) return false
        return (System.currentTimeMillis() - lastNavigateEpochMs) <= EXPAND_REQUEST_TTL_MS
    }

    fun consumeAnchorScroll(anchorId: SettingAnchorId) {
        if (pendingAnchorId == anchorId) {
            pendingAnchorId = null
        }
        activeHighlightAnchorId = anchorId
        highlightToken += 1
    }

    fun clearHighlightIfTokenMatches(anchorId: SettingAnchorId, token: Int) {
        if (activeHighlightAnchorId == anchorId && highlightToken == token) {
            activeHighlightAnchorId = null
        }
    }

    companion object {
        private const val MAX_RECENT_QUERIES = 6
        private const val EXPAND_REQUEST_TTL_MS = 3_000L
    }
}

val LocalSettingsSearchController = staticCompositionLocalOf<SettingsSearchController?> { null }

@Composable
fun rememberSettingsSearchController(
    onRouteTarget: (SettingsSearchTarget) -> Unit
): SettingsSearchController {
    val latestRoute = androidx.compose.runtime.rememberUpdatedState(onRouteTarget)
    return remember {
        SettingsSearchController(onRouteTarget = { target -> latestRoute.value(target) })
    }
}

/**
 * Lightweight 36.dp circular search button placed on the right side of the 4 main tab headers.
 * Automatically hides when [LocalSettingsSearchController] is absent so standalone previews & tests stay unaffected.
 */
@Composable
fun SettingsSearchIconButton(
    modifier: Modifier = Modifier
) {
    val controller = LocalSettingsSearchController.current ?: return
    Surface(
        onClick = { controller.open() },
        modifier = modifier.size(36.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.36f))
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = tr("搜索设置", "Search Settings", "搜尋設定"),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Mounts a Compose-native [BringIntoViewRequester] scroll anchor and a ~1.4s emerald breathing pulse
 * border when targeted by [SettingsSearchController]. Safe no-op when no controller is provided.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.settingSearchAnchor(
    anchorId: SettingAnchorId,
    cornerRadius: Dp = 14.dp
): Modifier = composed {
    val controller = LocalSettingsSearchController.current ?: return@composed this
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val pulseProgress = remember { Animatable(0f) }

    LaunchedEffect(controller.navigationToken, controller.pendingAnchorId) {
        if (controller.pendingAnchorId == anchorId) {
            val hadExpand = controller.activeExpandSectionId != null
            withFrameNanos { }
            delay(if (hadExpand) 170L else 70L)
            runCatching { bringIntoViewRequester.bringIntoView() }
            if (hadExpand) {
                delay(220L)
                runCatching { bringIntoViewRequester.bringIntoView() }
            }
            controller.consumeAnchorScroll(anchorId)
        }
    }

    LaunchedEffect(controller.highlightToken, controller.activeHighlightAnchorId) {
        if (controller.activeHighlightAnchorId == anchorId) {
            val myToken = controller.highlightToken
            pulseProgress.snapTo(0f)
            pulseProgress.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 1400
                    0f at 0 using FastOutSlowInEasing
                    1f at 240 using FastOutSlowInEasing
                    0.32f at 600 using FastOutSlowInEasing
                    0.92f at 920 using FastOutSlowInEasing
                    0f at 1400 using FastOutSlowInEasing
                }
            )
            controller.clearHighlightIfTokenMatches(anchorId, myToken)
        } else if (pulseProgress.value > 0f) {
            pulseProgress.snapTo(0f)
        }
    }

    val highlightAlpha = pulseProgress.value
    this
        .bringIntoViewRequester(bringIntoViewRequester)
        .drawWithContent {
            drawContent()
            if (highlightAlpha > 0.01f) {
                val radiusPx = cornerRadius.toPx()
                val strokePx = 2.dp.toPx()
                val inset = strokePx / 2f
                drawRoundRect(
                    color = TypeFreeEmerald.copy(alpha = 0.11f * highlightAlpha),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
                drawRoundRect(
                    color = TypeFreeEmerald.copy(alpha = 0.88f * highlightAlpha),
                    topLeft = Offset(inset, inset),
                    size = Size(
                        width = (size.width - strokePx).coerceAtLeast(0f),
                        height = (size.height - strokePx).coerceAtLeast(0f)
                    ),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = strokePx)
                )
            }
        }
}
