package com.typefree.ime.ui.search

import com.typefree.ime.data.AppSettings
import com.typefree.ime.data.HapticPreset
import com.typefree.ime.data.InputScheme
import com.typefree.ime.i18n.AppLang
import com.typefree.ime.i18n.AppStrings
import com.typefree.ime.ime.HapticFeedbackPlanner
import com.typefree.ime.ui.AppDestinations

data class SettingsInlineToggle(
    val read: (AppSettings) -> Boolean,
    val write: (AppSettings, Boolean) -> AppSettings
)

data class SettingsSearchEntry(
    val id: String,
    val titleZh: String,
    val titleEn: String,
    val titleTw: String,
    val subtitleZh: String,
    val subtitleEn: String,
    val subtitleTw: String,
    val breadcrumbZh: String,
    val breadcrumbEn: String,
    val breadcrumbTw: String,
    val keywords: List<String>,
    val target: SettingsSearchTarget,
    val schemeScope: SettingSchemeScope = SettingSchemeScope.ALL,
    val inlineToggle: SettingsInlineToggle? = null,
    val requiresLanSynergy: Boolean = false,
    val requiresAccessibility: Boolean = false
) {
    fun titleFor(lang: AppLang): String = AppStrings.pick(lang, titleZh, titleEn, titleTw)
    fun subtitleFor(lang: AppLang): String = AppStrings.pick(lang, subtitleZh, subtitleEn, subtitleTw)
    fun breadcrumbFor(lang: AppLang): String = AppStrings.pick(lang, breadcrumbZh, breadcrumbEn, breadcrumbTw)
}

data class SettingsQuickAccessChip(
    val anchorId: SettingAnchorId,
    val labelZh: String,
    val labelEn: String,
    val labelTw: String
) {
    fun labelFor(lang: AppLang): String = AppStrings.pick(lang, labelZh, labelEn, labelTw)
}

data class SettingsSearchMatch(
    val entry: SettingsSearchEntry,
    val score: Int
)

object SettingsSearchCatalog {

    val entries: List<SettingsSearchEntry> = listOf(
        // =====================================================================
        // Home (2)
        // =====================================================================
        SettingsSearchEntry(
            id = "home_floating_bubble",
            titleZh = "跨应用悬浮语音球",
            titleEn = "Floating Voice Bubble",
            titleTw = "跨應用懸浮語音球",
            subtitleZh = "不切键盘，在任意应用点按悬浮球直接语音输入",
            subtitleEn = "Dictate in any app via an on-screen bubble without switching keyboards",
            subtitleTw = "不切鍵盤，在任意應用點按懸浮球直接語音輸入",
            breadcrumbZh = "首页 › 悬浮语音",
            breadcrumbEn = "Home › Floating Voice",
            breadcrumbTw = "首頁 › 懸浮語音",
            keywords = listOf(
                "悬浮球", "悬浮窗", "语音球", "声波球", "跨应用", "无障碍",
                "xfq", "xfc", "yyq", "sbq", "bubble", "floating", "overlay", "accessibility"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_HOME,
                anchorId = SettingAnchorId.HOME_FLOATING_BUBBLE
            ),
            requiresAccessibility = true
        ),
        SettingsSearchEntry(
            id = "home_insights_overview",
            titleZh = "表达统计手账与 7 天输入概览",
            titleEn = "Input Insights & 7-Day Overview",
            titleTw = "表達統計手帳與 7 天輸入概覽",
            subtitleZh = "查看键盘/语音字数热力图、WPM 速率、Token 消耗与里程碑",
            subtitleEn = "View typing & voice heatmap, speed multiplier, token usage, and milestones",
            subtitleTw = "查看鍵盤/語音字數熱力圖、速率、Token 消耗與里程碑",
            breadcrumbZh = "首页 › 统计手账",
            breadcrumbEn = "Home › Insights",
            breadcrumbTw = "首頁 › 統計手帳",
            keywords = listOf(
                "统计", "手账", "统计手账", "输入概览", "热力图", "token", "字数", "里程碑",
                "tj", "sz", "tjsz", "rlt", "insights", "stats", "heatmap", "wpm"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_HOME,
                openOverlay = SettingsSearchOverlay.INSIGHTS,
                anchorId = SettingAnchorId.HOME_INSIGHTS_OVERVIEW
            )
        ),

        // =====================================================================
        // Keyboard -> Schemes (22)
        // =====================================================================
        SettingsSearchEntry(
            id = "kb_input_scheme",
            titleZh = "打字方案（全拼 / 九键 / 双拼 / 形码）",
            titleEn = "Typing Scheme (Pinyin / T9 / Shuangpin / Shape)",
            titleTw = "打字方案（全拼 / 九鍵 / 雙拼 / 形碼）",
            subtitleZh = "切换全拼、九键 T9、6 种主流双拼键位、小鹤音形或自定义 Rime 码表",
            subtitleEn = "Switch between Full Pinyin, 9-Key T9, 6 Shuangpin layouts, Flypy, or custom Rime",
            subtitleTw = "切換全拼、九鍵 T9、6 種主流雙拼鍵位、小鶴音形或自訂 Rime 碼表",
            breadcrumbZh = "键盘 › 方案",
            breadcrumbEn = "Keyboard › Schemes",
            breadcrumbTw = "鍵盤 › 方案",
            keywords = listOf(
                "打字方案", "输入方案", "全拼", "九键", "9键", "九宫格", "t9", "双拼",
                "小鹤双拼", "自然码", "微软双拼", "搜狗双拼", "紫光双拼", "智能abc",
                "小鹤音形", "形码", "纯英文", "手势速查",
                "fa", "dzfa", "qp", "jj", "sp", "xhsp", "zrm", "xhyx",
                "scheme", "pinyin", "shuangpin", "flypy", "english"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_INPUT_SCHEME
            )
        ),
        SettingsSearchEntry(
            id = "kb_candidate_font",
            titleZh = "候选栏字号",
            titleEn = "Candidate Bar Font Size",
            titleTw = "候選欄字號",
            subtitleZh = "切换标准 / 偏大 / 超大候选词字号，顶栏高度自动平滑联动",
            subtitleEn = "Switch Standard / Large / Extra Large candidate text size",
            subtitleTw = "切換標準 / 偏大 / 超大候選詞字號，頂欄高度自動平滑聯動",
            breadcrumbZh = "键盘 › 方案 › 尺寸与候选字号",
            breadcrumbEn = "Keyboard › Schemes › Size",
            breadcrumbTw = "鍵盤 › 方案 › 尺寸與候選字號",
            keywords = listOf(
                "候选栏字号", "候选字号", "字体大小", "大字", "候选词大小",
                "hxzh", "zh", "zt", "font", "candidate", "size"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_CANDIDATE_FONT
            )
        ),
        SettingsSearchEntry(
            id = "kb_height_scale",
            titleZh = "按键高度缩放",
            titleEn = "Key Height Scale",
            titleTw = "按鍵高度縮放",
            subtitleZh = "88%–114% 独立调节按键纵向高度，可与底部垫高叠加",
            subtitleEn = "Scale vertical key height from 88% to 114% independently",
            subtitleTw = "88%–114% 獨立調節按鍵縱向高度，可與底部墊高疊加",
            breadcrumbZh = "键盘 › 方案 › 尺寸与候选字号",
            breadcrumbEn = "Keyboard › Schemes › Size",
            breadcrumbTw = "鍵盤 › 方案 › 尺寸與候選字號",
            keywords = listOf(
                "按键高度", "键盘高度", "高度缩放", "键盘大小", "拉伸", "紧凑", "舒适",
                "jbgd", "ajgd", "gd", "height", "scale", "stretch"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_HEIGHT_SCALE
            )
        ),
        SettingsSearchEntry(
            id = "kb_bottom_lift",
            titleZh = "底部防低头垫高",
            titleEn = "Bottom Cushion Lift",
            titleTw = "底部防低頭墊高",
            subtitleZh = "0–56dp 竖屏底部留白托起键盘，横屏自动归零",
            subtitleEn = "Add 0–56dp portrait bottom cushion; auto-zeroes in landscape",
            subtitleTw = "0–56dp 直向底部留白托起鍵盤，橫向自動歸零",
            breadcrumbZh = "键盘 › 方案 › 尺寸与候选字号",
            breadcrumbEn = "Keyboard › Schemes › Size",
            breadcrumbTw = "鍵盤 › 方案 › 尺寸與候選字號",
            keywords = listOf(
                "底部垫高", "防低头", "垫高", "留白", "下巴", "底部留白",
                "dbdg", "dg", "fdt", "lift", "cushion", "bottom"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_BOTTOM_LIFT
            )
        ),
        SettingsSearchEntry(
            id = "kb_side_margin",
            titleZh = "左右边距",
            titleEn = "Side Margin",
            titleTw = "左右邊距",
            subtitleZh = "0–36dp 左右留白内收按键，所有面板同步生效",
            subtitleEn = "Inset keys 0–36dp from the left and right edges across all panels",
            subtitleTw = "0–36dp 左右留白內收按鍵，所有面板同步生效",
            breadcrumbZh = "键盘 › 方案 › 尺寸与候选字号",
            breadcrumbEn = "Keyboard › Schemes › Size",
            breadcrumbTw = "鍵盤 › 方案 › 尺寸與候選字號",
            keywords = listOf(
                "左右边距", "边距", "左右留白", "侧边距", "内收",
                "zybj", "bj", "margin", "inset", "side"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_SIDE_MARGIN
            )
        ),
        SettingsSearchEntry(
            id = "kb_fuzzy_pinyin",
            titleZh = "模糊音（平翘舌 / 前后鼻音）",
            titleEn = "Fuzzy Pinyin (Retroflex & Nasals)",
            titleTw = "模糊音（平翹舌 / 前後鼻音）",
            subtitleZh = "支持 z/zh、c/ch、s/sh、n/l、f/h、an/ang 等 11 组声韵母规则",
            subtitleEn = "Configure 11 initial/final pairs like z/zh, n/l, f/h, and an/ang",
            subtitleTw = "支援 z/zh、c/ch、s/sh、n/l、f/h、an/ang 等 11 組聲韻母規則",
            breadcrumbZh = "键盘 › 方案 › 常用习惯",
            breadcrumbEn = "Keyboard › Schemes › Habits",
            breadcrumbTw = "鍵盤 › 方案 › 常用習慣",
            keywords = listOf(
                "模糊音", "平翘舌", "前后鼻音", "声母模糊", "韵母模糊",
                "zh", "ch", "sh", "nl", "fh", "rl", "ang", "eng", "ing",
                "mhy", "pqs", "qhby", "fuzzy", "pinyin"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_FUZZY_MATRIX,
                anchorId = SettingAnchorId.KB_FUZZY_PINYIN
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY,
            inlineToggle = SettingsInlineToggle(
                read = { it.fuzzyPinyinConfig.enabled },
                write = { s, v -> s.copy(fuzzyPinyinConfig = s.fuzzyPinyinConfig.copy(enabled = v)) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_space_long_press",
            titleZh = "长按空格键动作",
            titleEn = "Spacebar Long-Press Action",
            titleTw = "長按空白鍵動作",
            subtitleZh = "选择按住说话（松手上屏）或长按空格切换中英文",
            subtitleEn = "Choose Hold-to-Speak dictation or Chinese/English language switch",
            subtitleTw = "選擇按住說話（放開上屏）或長按空白鍵切換中英文",
            breadcrumbZh = "键盘 › 方案 › 常用习惯",
            breadcrumbEn = "Keyboard › Schemes › Habits",
            breadcrumbTw = "鍵盤 › 方案 › 常用習慣",
            keywords = listOf(
                "长按空格", "空格长按", "按住说话", "空格语音", "切换中英文",
                "cakg", "kgca", "kg", "azsh", "spacebar", "long press", "voice hold"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_SPACE_LONG_PRESS
            )
        ),
        SettingsSearchEntry(
            id = "kb_language_key_alignment",
            titleZh = "中 / 英切换键位置",
            titleEn = "CN / EN Toggle Key Position",
            titleTw = "中 / 英切換鍵位置",
            subtitleZh = "统一 9 键与 26 键底排物理同位（左二格或右侧紧邻回车）",
            subtitleEn = "Keep CN/EN key aligned on Slot 2 Left or Right next to Enter",
            subtitleTw = "統一 9 鍵與 26 鍵底排實體同位（左二格或右側緊鄰換行）",
            breadcrumbZh = "键盘 › 方案 › 常用习惯",
            breadcrumbEn = "Keyboard › Schemes › Habits",
            breadcrumbTw = "鍵盤 › 方案 › 常用習慣",
            keywords = listOf(
                "中英键", "中英切换键", "切换键位置", "左二格", "紧邻回车", "物理同位",
                "zyj", "zyqhj", "qhj", "language key", "alignment"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_LANGUAGE_KEY_ALIGNMENT
            )
        ),
        SettingsSearchEntry(
            id = "kb_default_chinese",
            titleZh = "打字面板默认开启中文",
            titleEn = "Default QWERTY to Chinese",
            titleTw = "打字面板預設開啟中文",
            subtitleZh = "未记忆上次键盘模式时，默认进入中文输入状态",
            subtitleEn = "Start QWERTY keyboard in Chinese when mode memory is disabled",
            subtitleTw = "未記憶上次鍵盤模式時，預設進入中文輸入狀態",
            breadcrumbZh = "键盘 › 方案 › 常用习惯",
            breadcrumbEn = "Keyboard › Schemes › Habits",
            breadcrumbTw = "鍵盤 › 方案 › 常用習慣",
            keywords = listOf(
                "默认中文", "中文态", "默认英文", "初始语言",
                "mrzw", "zwt", "default chinese", "qwerty"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                anchorId = SettingAnchorId.KB_DEFAULT_CHINESE
            )
        ),
        SettingsSearchEntry(
            id = "kb_dynamic_frequency",
            titleZh = "智能词频动态调频",
            titleEn = "Dynamic Word Frequency Learning",
            titleTw = "智慧詞頻動態調頻",
            subtitleZh = "按日常选词习惯自动提升常用词句候选权重",
            subtitleEn = "Boost frequently chosen words and phrases automatically",
            subtitleTw = "按日常選詞習慣自動提升常用詞句候選權重",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "词频", "动态调频", "调频", "固定词序", "锁死原序", "候选排序",
                "cp", "dttp", "dtpf", "frequency", "dynamic", "order"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_DYNAMIC_FREQUENCY
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_prediction",
            titleZh = "智能下一词联想预测",
            titleEn = "Smart Next-Word Prediction",
            titleTw = "智慧下一詞聯想預測",
            subtitleZh = "上屏后在候选条推荐高概率后续搭配词句",
            subtitleEn = "Suggest high-probability follow-up words on the candidate strip",
            subtitleTw = "上屏後在候選條推薦高機率後續搭配詞句",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "联想", "预测", "下一词", "词句联想", "自动联想",
                "lx", "yc", "lxyc", "xyc", "prediction", "next word"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_PREDICTION
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY,
            inlineToggle = SettingsInlineToggle(
                read = { it.predictionEnabled },
                write = { s, v -> s.copy(predictionEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_pinyin_typo_correction",
            titleZh = "全拼高频音节纠错（28 项规则）",
            titleEn = "Full-Pinyin Syllable Typo Correction (28 Rules)",
            titleTw = "全拼高頻音節糾錯（28 項規則）",
            subtitleZh = "容错 ng→gn、ao→oa 等 26 键全拼高频误拼，支持按条勾选",
            subtitleEn = "Tolerates common 26-key slips like gn/ng and oa/ao with per-rule toggles",
            subtitleTw = "容錯 ng→gn、ao→oa 等 26 鍵全拼高頻誤拼，支援按條勾選",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "纠错", "全拼纠错", "音节纠错", "28项", "28项纠错", "纠偏", "误拼", "容错", "gn", "oa",
                "jc", "qpjc", "yjjc", "typo", "correction", "syllable"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_PINYIN_TYPO_CORRECTION
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY,
            inlineToggle = SettingsInlineToggle(
                read = { it.pinyinTypoCorrectionEnabled },
                write = { s, v -> s.copy(pinyinTypoCorrectionEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_five_key_bottom_row",
            titleZh = "四码 5 键底排（宽次选 ,）",
            titleEn = "5-Key Bottom Row (Wide ',' 2nd Choice)",
            titleTw = "四碼 5 鍵底排（寬次選 ,）",
            subtitleZh = "隐藏独立中/英键，底排变为「123 · , 次选 · 空格 · . 三选 · 回车」",
            subtitleEn = "Hides standalone CN/EN key for wider comma/period secondary selectors",
            subtitleTw = "隱藏獨立中/英鍵，底排變為「123 · , 次選 · 空白鍵 · . 三選 · 換行」",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "5键底排", "五键底排", "宽次选", "底排", "隐藏中英键", "四码底排",
                "wjdp", "dp", "kcx", "five key", "bottom row"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_FIVE_KEY_BOTTOM_ROW
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY,
            inlineToggle = SettingsInlineToggle(
                read = { it.codetableFiveKeyBottomRow },
                write = { s, v -> s.copy(codetableFiveKeyBottomRow = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_period_hold_temp_shuangpin",
            titleZh = "长按句号进入 ' 临时双拼",
            titleEn = "Hold Period for Temporary Shuangpin (')",
            titleTw = "長按句號進入 ' 臨時雙拼",
            subtitleZh = "空闲长按句号临时进入小鹤双拼，上屏后自动还原音形",
            subtitleEn = "Hold period when idle for one-turn Flypy Shuangpin fallback",
            subtitleTw = "空閒長按句號臨時進入小鶴雙拼，上屏後自動還原音形",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "临时双拼", "长按句号", "反查双拼", "临时拼音",
                "lssp", "cajh", "temp shuangpin", "period hold"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_PERIOD_HOLD_TEMP_SHUANGPIN
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_comma_period_quick_select",
            titleZh = "候选态「, / .」选次选 / 三选",
            titleEn = "Select 2nd / 3rd Candidate with ',' / '.'",
            titleTw = "候選態「, / .」選次選 / 三選",
            subtitleZh = "重码时逗号快速上屏次选、句号快速上屏三选",
            subtitleEn = "Use comma for 2nd candidate and period for 3rd during code collisions",
            subtitleTw = "重碼時逗號快速上屏次選、句號快速上屏三選",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "逗号次选", "句号三选", "次选", "三选", "重码选词", "逗号句号",
                "dhcx", "jhsx", "cx", "sx", "comma", "period", "quick select"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_COMMA_PERIOD_QUICK_SELECT
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY,
            inlineToggle = SettingsInlineToggle(
                read = { it.flypyCommaPeriodQuickSelect },
                write = { s, v -> s.copy(flypyCommaPeriodQuickSelect = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_xiaohe_direct_commands",
            titleZh = "/ 快捷菜单与小鹤 o* 指令",
            titleEn = "/ Quick Menu & Flypy 'o*' Commands",
            titleTw = "/ 快捷選單與小鶴 o* 指令",
            subtitleZh = "支持 /rq、/ai 及小鹤 orq、ouj、ofi 等快捷指令直出",
            subtitleEn = "Enable /rq, /ai, and Flypy orq, ouj, ofi quick commands",
            subtitleTw = "支援 /rq、/ai 及小鶴 orq、ouj、ofi 等快捷指令直出",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "/", "斜杠", "快捷菜单", "小鹤指令", "o*", "orq", "ouj", "ofi", "日期指令",
                "kjcd", "kjzl", "xhzl", "commands", "slash"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_XIAOHE_DIRECT_COMMANDS
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY,
            inlineToggle = SettingsInlineToggle(
                read = { it.xiaoheDirectCommandsEnabled },
                write = { s, v -> s.copy(xiaoheDirectCommandsEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_xiaohe_empty_code_rules",
            titleZh = "空码二简逆切分与原序顺延",
            titleEn = "Empty-Code Split & Prefix Continuation",
            titleTw = "空碼二簡逆切分與原序順延",
            subtitleZh = "4 码空码自动按 2+(1~2) 切分连打，或顺延展示长编码候选词",
            subtitleEn = "Split unmatched 4-codes or continue showing longer prefix-matched words",
            subtitleTw = "4 碼空碼自動按 2+(1~2) 切分連打，或順延顯示長編碼候選詞",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "空码", "二简", "逆切分", "原序顺延", "顺延", "长编码", "常用词记忆",
                "km", "ej", "nqf", "yxsy", "empty code", "reverse split", "continuation"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_XIAOHE_EMPTY_CODE_RULES
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_number_row",
            titleZh = "顶部独立数字行 (1–0)",
            titleEn = "Dedicated Top Number Row (1–0)",
            titleTw = "頂部獨立數字列 (1–0)",
            subtitleZh = "在 26 键与九键顶部常驻独立 1–0 数字行",
            subtitleEn = "Show a persistent 1–0 number row above the letter keys",
            subtitleTw = "在 26 鍵與九鍵頂部常駐獨立 1–0 數字列",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "数字行", "独立数字行", "顶部数字", "1-0", "数字排",
                "szh", "dlszh", "number row", "digits"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_NUMBER_ROW
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.qwertyShowNumberRow },
                write = { s, v -> s.copy(qwertyShowNumberRow = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_auto_nine_grid_numeric",
            titleZh = "数字框自动弹九宫格数字盘",
            titleEn = "Auto-Open 9-Grid Number Pad",
            titleTw = "數字框自動彈九宮格數字盤",
            subtitleZh = "电话、金额框自动切九宫格数字盘（自动跳过密码框）",
            subtitleEn = "Automatically open the 3×4 number pad on phone and numeric fields",
            subtitleTw = "電話、金額框自動切九宮格數字盤（自動跳過密碼框）",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "数字盘", "九宫格数字", "数字键盘", "电话框", "金额框",
                "szp", "szjp", "jgg", "numeric", "number pad"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_AUTO_NINE_GRID_NUMERIC
            )
        ),
        SettingsSearchEntry(
            id = "kb_backspace_swipe_clear",
            titleZh = "上滑回退键清空输入框",
            titleEn = "Swipe Up Backspace to Clear",
            titleTw = "上滑退格鍵清空輸入框",
            subtitleZh = "上滑删除键一键清空输入，紧接下滑回退可撤销恢复",
            subtitleEn = "Swipe up on Backspace to clear text; swipe down to undo",
            subtitleTw = "上滑退格鍵一鍵清空輸入，緊接下滑退格可復原",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "上滑回退", "清空输入框", "退格清空", "删除清空", "撤销恢复",
                "shht", "qk", "qksrk", "tgqk", "backspace", "clear"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_BACKSPACE_SWIPE_CLEAR
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.backspaceSwipeUpClearEnabled },
                write = { s, v -> s.copy(backspaceSwipeUpClearEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_inline_preedit",
            titleZh = "输入框内嵌编码（隐藏悬浮编码条）",
            titleEn = "Inline Preedit in Input Box",
            titleTw = "輸入框內嵌編碼（隱藏懸浮編碼條）",
            subtitleZh = "打字编码直接嵌入输入框并隐藏键盘上方悬浮编码条，不兼容应用自动回退",
            subtitleEn = "Embed composing code directly in the input box and hide the floating capsule",
            subtitleTw = "打字編碼直接嵌入輸入框並隱藏鍵盤上方懸浮編碼條，不相容應用自動回退",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "内嵌编码", "嵌入式编码", "输入框内嵌", "悬浮编码条", "编码上屏", "气泡预览",
                "nkbm", "nqbm", "bm", "preedit", "inline", "composing"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_INLINE_PREEDIT
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.inlinePreeditEnabled },
                write = { s, v -> s.copy(inlinePreeditEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_english_assist",
            titleZh = "英文自动大写、拼写纠错与词库联想",
            titleEn = "English Auto-Cap, Autocorrect & Suggestions",
            titleTw = "英文自動大寫、拼寫糾錯與詞庫聯想",
            subtitleZh = "控制英文句首大写、im→I'm 拼写纠错与英文单词自动联想",
            subtitleEn = "Configure sentence auto-cap, typo autocorrect (im→I'm), and word suggestions",
            subtitleTw = "控制英文句首大寫、im→I'm 拼寫糾錯與英文單字自動聯想",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "英文纠错", "英文大写", "句首大写", "英文联想", "单词补全", "拼写纠错",
                "ywjc", "ywdx", "ywlx", "english", "autocap", "autocorrect"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_ENGLISH_ASSIST
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.englishAutoCorrect },
                write = { s, v -> s.copy(englishAutoCorrect = v) }
            )
        ),
        SettingsSearchEntry(
            id = "kb_passive_calculator",
            titleZh = "输入框算式自动提示（计算器）",
            titleEn = "Inline Math Calculator",
            titleTw = "輸入框算式自動提示（計算機）",
            subtitleZh = "输入 125*8= 等算式时在候选预测栏直接提示计算结果",
            subtitleEn = "Show instant math results in the suggestion strip when typing formulas",
            subtitleTw = "輸入 125*8= 等算式時在候選預測欄直接提示計算結果",
            breadcrumbZh = "键盘 › 方案 › 高级调优",
            breadcrumbEn = "Keyboard › Schemes › Advanced",
            breadcrumbTw = "鍵盤 › 方案 › 進階調校",
            keywords = listOf(
                "计算器", "算式", "自动计算", "口算", "乘法", "加法",
                "jsq", "ss", "calculator", "math", "formula"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_SCHEME,
                expandSectionId = SettingsExpandSectionIds.KB_ADVANCED_TUNING,
                anchorId = SettingAnchorId.KB_PASSIVE_CALCULATOR
            )
        ),

        // =====================================================================
        // Keyboard -> Keys & Gestures (4)
        // =====================================================================
        SettingsSearchEntry(
            id = "kb_keycap_badge_mode",
            titleZh = "键帽顶部角标显示",
            titleEn = "Keycap Top Badges",
            titleTw = "鍵帽頂部角標顯示",
            subtitleZh = "切换上滑角标、长按角标或隐藏角标（纯字母居中）",
            subtitleEn = "Show swipe-up badges, long-press badges, or clean centered letters",
            subtitleTw = "切換上滑角標、長按角標或隱藏角標（純字母置中）",
            breadcrumbZh = "键盘 › 按键",
            breadcrumbEn = "Keyboard › Keys",
            breadcrumbTw = "鍵盤 › 按鍵",
            keywords = listOf(
                "角标", "键帽角标", "上滑角标", "长按角标", "隐藏角标",
                "jb", "jmjb", "badge", "keycap", "legend"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_GESTURE,
                expandSectionId = SettingsExpandSectionIds.KB_GESTURE_26,
                anchorId = SettingAnchorId.KB_KEYCAP_BADGE_MODE
            )
        ),
        SettingsSearchEntry(
            id = "kb_gesture_26key",
            titleZh = "26 键手势与空格旁符号定制",
            titleEn = "26-Key Gestures & Bottom-Row Symbols",
            titleTw = "26 鍵手勢與空白鍵旁符號自訂",
            subtitleZh = "可视化定制 26 键上滑、下滑、长按动作及空格左右逗号/句号",
            subtitleEn = "Customize swipe-up, swipe-down, long-press, and space-adjacent keys",
            subtitleTw = "視覺化自訂 26 鍵上滑、下滑、長按動作及空白鍵左右逗號/句號",
            breadcrumbZh = "键盘 › 按键 › 26 键",
            breadcrumbEn = "Keyboard › Keys › 26-Key",
            breadcrumbTw = "鍵盤 › 按鍵 › 26 鍵",
            keywords = listOf(
                "手势", "26键手势", "上滑", "下滑", "长按", "改键", "自定义按键", "空格旁符号", "编辑快捷键",
                "sj", "ss", "sh", "xh", "ca", "gj", "gesture", "qwerty", "swipe"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_GESTURE,
                expandSectionId = SettingsExpandSectionIds.KB_GESTURE_26,
                anchorId = SettingAnchorId.KB_GESTURE_26KEY
            )
        ),
        SettingsSearchEntry(
            id = "kb_gesture_t9",
            titleZh = "9 键（九宫格）手势定制",
            titleEn = "9-Key (T9) Gesture Customizer",
            titleTw = "9 鍵（九宮格）手勢自訂",
            subtitleZh = "独立定制九键数字格与空格键的上滑、下滑、长按滑选动作",
            subtitleEn = "Customize swipe-up, swipe-down, and long-press actions on T9 keys",
            subtitleTw = "獨立自訂九鍵數字格與空白鍵的上滑、下滑、長按滑選動作",
            breadcrumbZh = "键盘 › 按键 › 9 键",
            breadcrumbEn = "Keyboard › Keys › 9-Key",
            breadcrumbTw = "鍵盤 › 按鍵 › 9 鍵",
            keywords = listOf(
                "九键手势", "9键手势", "t9手势", "九宫格手势", "滑选条",
                "左侧符号", "左边符号", "符号排序", "九键符号", "九宫格符号",
                "jjsj", "t9", "9key", "gesture"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_GESTURE,
                expandSectionId = SettingsExpandSectionIds.KB_GESTURE_T9,
                anchorId = SettingAnchorId.KB_GESTURE_T9
            )
        ),
        SettingsSearchEntry(
            id = "kb_quick_symbols",
            titleZh = "分号 ; 快符表编辑器",
            titleEn = "Semicolon ';' Quick Symbols",
            titleTw = "分號 ; 快符表編輯器",
            subtitleZh = "编辑分号引导的单码与多码快捷符号（如 ;q、;f 等一键上屏）",
            subtitleEn = "Edit semicolon-triggered single and multi-code quick symbol mappings",
            subtitleTw = "編輯分號引導的單碼與多碼快捷符號（如 ;q、;f 等一鍵上屏）",
            breadcrumbZh = "键盘 › 按键 › ; 快符",
            breadcrumbEn = "Keyboard › Keys › ; Symbols",
            breadcrumbTw = "鍵盤 › 按鍵 › ; 快符",
            keywords = listOf(
                ";", "；", "分号", "快符", "分号快符", "快符表", "符号映射",
                "kf", "fhkf", "kfb", "semicolon", "quick symbols", "symbols"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_GESTURE,
                expandSectionId = SettingsExpandSectionIds.KB_GESTURE_QUICK_SYMBOLS,
                anchorId = SettingAnchorId.KB_QUICK_SYMBOLS
            )
        ),

        // =====================================================================
        // Keyboard -> Dictionaries (11)
        // =====================================================================
        SettingsSearchEntry(
            id = "kb_dict_rime_ice",
            titleZh = "雾凇拼音词库、腾讯扩展与 41448 大字集",
            titleEn = "Rime-Ice, Tencent & 41448 Big Charset",
            titleTw = "霧凇拼音詞庫、騰訊擴充與 41448 大字集",
            subtitleZh = "按需下载完整雾凇词库、腾讯口语词向量与 4.6 万生僻姓氏大字集",
            subtitleEn = "Download Full Rime-Ice lexicon, Tencent colloquial pack, and 41448 rare CJK set",
            subtitleTw = "按需下載完整霧凇詞庫、騰訊口語詞向量與 4.6 萬生僻姓氏大字集",
            breadcrumbZh = "键盘 › 词库",
            breadcrumbEn = "Keyboard › Dicts",
            breadcrumbTw = "鍵盤 › 詞庫",
            keywords = listOf(
                "雾凇", "雾凇词库", "拼音词库", "腾讯词库", "腾讯词向量", "41448", "大字集", "生僻字",
                "ws", "wsck", "tx", "dzj", "spz", "rime-ice", "tencent", "charset", "lexicon"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                anchorId = SettingAnchorId.KB_DICT_RIME_ICE
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_custom_pinyin",
            titleZh = "导入自定义拼音词库",
            titleEn = "Import Custom Pinyin Dictionary",
            titleTw = "匯入自訂拼音詞庫",
            subtitleZh = "导入 .dict.yaml / .tsv / .txt 词库文件，全拼/双拼/九键通用",
            subtitleEn = "Mount custom .dict.yaml, .tsv, or .txt dictionaries across Pinyin schemes",
            subtitleTw = "匯入 .dict.yaml / .tsv / .txt 詞庫檔案，全拼/雙拼/九鍵通用",
            breadcrumbZh = "键盘 › 词库 › 雾凇拼音词库",
            breadcrumbEn = "Keyboard › Dicts › Rime-Ice",
            breadcrumbTw = "鍵盤 › 詞庫 › 霧凇拼音詞庫",
            keywords = listOf(
                "自定义词库", "导入词库", "挂载词库", "dict.yaml", "yaml", "tsv", "txt",
                "drck", "zdyck", "custom dict", "import"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                anchorId = SettingAnchorId.KB_DICT_CUSTOM_PINYIN
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_userdb_prune",
            titleZh = "拼音词频库瘦身",
            titleEn = "Prune Pinyin UserDB",
            titleTw = "拼音詞頻庫瘦身",
            subtitleZh = "扫描预览并清理陈旧单次词频记录，完整保留自造生词与高频词",
            subtitleEn = "Preview and clean stale single-hit frequency entries while keeping custom words",
            subtitleTw = "掃描預覽並清理陳舊單次詞頻紀錄，完整保留自造生詞與高頻詞",
            breadcrumbZh = "键盘 › 词库 › 雾凇拼音词库",
            breadcrumbEn = "Keyboard › Dicts › Rime-Ice",
            breadcrumbTw = "鍵盤 › 詞庫 › 霧凇拼音詞庫",
            keywords = listOf(
                "词频库瘦身", "词库瘦身", "清理词频", "userdb", "瘦身",
                "cpss", "ckss", "prune", "userdb"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                anchorId = SettingAnchorId.KB_DICT_USERDB_PRUNE
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_grammar_model",
            titleZh = "整句上下文语法模型（万象 / 八股文）",
            titleEn = "Sentence Grammar Model (Wanxiang / Octagram)",
            titleTw = "整句上下文語法模型（萬象 / 八股文）",
            subtitleZh = "下载开源万象 / 八股文语法模型，离线大幅提升长句拼音准确率",
            subtitleEn = "Install optional open-source grammar model for offline sentence accuracy",
            subtitleTw = "下載開源萬象 / 八股文語法模型，離線大幅提升長句拼音準確率",
            breadcrumbZh = "键盘 › 词库",
            breadcrumbEn = "Keyboard › Dicts",
            breadcrumbTw = "鍵盤 › 詞庫",
            keywords = listOf(
                "语法模型", "万象", "万象模型", "八股文", "长句", "上下文语法", "octagram",
                "wx", "yfmx", "bgw", "grammar", "wanxiang", "language model"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                anchorId = SettingAnchorId.KB_DICT_GRAMMAR_MODEL
            ),
            schemeScope = SettingSchemeScope.PINYIN_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_preset_schemas",
            titleZh = "内置与集市开源方案一键安装",
            titleEn = "Built-in & Bazaar Open Schemas",
            titleTw = "內建與集市開源方案一鍵安裝",
            subtitleZh = "一键安装五笔 86、虎码、逸码、仓颉五代、速成、朙月拼音等方案",
            subtitleEn = "One-tap install Wubi 86, Tiger, Yi Code, Cangjie 5, Luna Pinyin & more",
            subtitleTw = "一鍵安裝五筆 86、虎碼、逸碼、倉頡五代、速成、朙月拼音等方案",
            breadcrumbZh = "键盘 › 词库 › 开源方案",
            breadcrumbEn = "Keyboard › Dicts › Open Schemas",
            breadcrumbTw = "鍵盤 › 詞庫 › 開源方案",
            keywords = listOf(
                "开源方案", "方案安装", "五笔", "五笔86", "虎码", "逸码", "星空键道", "仓颉", "速成", "朙月", "地球拼音",
                "wb", "hm", "ym", "cj", "kyfa", "wubi", "tiger", "cangjie", "preset", "schema"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                expandSectionId = SettingsExpandSectionIds.KB_CODETABLE_PRESETS,
                anchorId = SettingAnchorId.KB_DICT_PRESET_SCHEMAS
            )
        ),
        SettingsSearchEntry(
            id = "kb_dict_codetable_import",
            titleZh = "码表词库与 Rime 方案包导入 (.zip / .tsv)",
            titleEn = "Import Codetable & Rime Schema (.zip / .tsv)",
            titleTw = "碼表詞庫與 Rime 方案包匯入 (.zip / .tsv)",
            subtitleZh = "导入自定义 Rime .zip 方案包、TSV 码表或恢复默认开源词库",
            subtitleEn = "Import custom Rime .zip schema packs or TSV codetable dictionaries",
            subtitleTw = "匯入自訂 Rime .zip 方案包、TSV 碼表或恢復預設開源詞庫",
            breadcrumbZh = "键盘 › 词库",
            breadcrumbEn = "Keyboard › Dicts",
            breadcrumbTw = "鍵盤 › 詞庫",
            keywords = listOf(
                "导入码表", "码表", "方案包", "rime包", "zip", "tsv", "小鹤词库",
                "mb", "drmb", "fab", "codetable", "zip", "import"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                anchorId = SettingAnchorId.KB_DICT_CODETABLE_IMPORT
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_user_phrases",
            titleZh = "自造词与常用置顶词",
            titleEn = "User & Pinned Phrases",
            titleTw = "自造詞與常用置頂詞",
            subtitleZh = "手动增删改查码表用户词与常用置顶词条",
            subtitleEn = "Add, edit, or delete custom user phrases and pinned codetable entries",
            subtitleTw = "手動增刪改查碼表使用者詞與常用置頂詞條",
            breadcrumbZh = "键盘 › 词库 › 高阶词库与规则",
            breadcrumbEn = "Keyboard › Dicts › Codetable Rules",
            breadcrumbTw = "鍵盤 › 詞庫 › 高階詞庫與規則",
            keywords = listOf(
                "自造词", "造词", "加词", "用户词", "置顶词",
                "zzc", "zc", "user phrases", "custom words"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                expandSectionId = SettingsExpandSectionIds.KB_CODETABLE_USER_PHRASES,
                anchorId = SettingAnchorId.KB_DICT_USER_PHRASES
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_subdicts",
            titleZh = "分类子词库与生僻字分层",
            titleEn = "Sub-Dictionaries & Rare-Char Layers",
            titleTw = "分類子詞庫與生僻字分層",
            subtitleZh = "按需开关分库、自定义挂载子词库与生僻字分层控制",
            subtitleEn = "Toggle categorized sub-dictionaries and rare character layers",
            subtitleTw = "按需開關分庫、自訂掛載子詞庫與生僻字分層控制",
            breadcrumbZh = "键盘 › 词库 › 高阶词库与规则",
            breadcrumbEn = "Keyboard › Dicts › Codetable Rules",
            breadcrumbTw = "鍵盤 › 詞庫 › 高階詞庫與規則",
            keywords = listOf(
                "子词库", "分库", "生僻字分层", "词库分层",
                "zck", "fk", "subdict", "sub-dictionary", "layers"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                expandSectionId = SettingsExpandSectionIds.KB_CODETABLE_SUBDICTS,
                anchorId = SettingAnchorId.KB_DICT_SUBDICTS
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_pin_block",
            titleZh = "固定排第一的词 / 屏蔽词",
            titleEn = "Pin to 1st / Block Words",
            titleTw = "固定排第一的詞 / 封鎖詞",
            subtitleZh = "强制将指定候选固定排首选，或从候选列表彻底屏蔽干扰词",
            subtitleEn = "Pin specific words to the #1 slot or hide unwanted candidates",
            subtitleTw = "強制將指定候選固定排首選，或從候選清單徹底封鎖干擾詞",
            breadcrumbZh = "键盘 › 词库 › 高阶词库与规则",
            breadcrumbEn = "Keyboard › Dicts › Codetable Rules",
            breadcrumbTw = "鍵盤 › 詞庫 › 高階詞庫與規則",
            keywords = listOf(
                "排第一", "固定首选", "置顶词", "屏蔽词", "删词", "隐藏词",
                "pbc", "pb", "sc", "pin", "block"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                expandSectionId = SettingsExpandSectionIds.KB_CODETABLE_SHADOW,
                anchorId = SettingAnchorId.KB_DICT_PIN_BLOCK
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_context_triggers",
            titleZh = "暗词库与双检规则（兼容小胖语法）",
            titleEn = "Context Triggers & Dual-Lookup (PangIME)",
            titleTw = "暗詞庫與雙檢規則（相容小胖語法）",
            subtitleZh = "配置双检联打与 ocul 上下文触发暗词库规则",
            subtitleEn = "Configure dual-lookup rules and ocul context-triggered dictionaries",
            subtitleTw = "設定雙檢連打與 ocul 上下文觸發暗詞庫規則",
            breadcrumbZh = "键盘 › 词库 › 高阶词库与规则",
            breadcrumbEn = "Keyboard › Dicts › Codetable Rules",
            breadcrumbTw = "鍵盤 › 詞庫 › 高階詞庫與規則",
            keywords = listOf(
                "暗词库", "双检", "双检规则", "小胖", "ocul", "上下文触发",
                "ack", "sj", "sjgz", "dual lookup", "context trigger", "pangime"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                expandSectionId = SettingsExpandSectionIds.KB_CODETABLE_CONTEXT_TRIGGERS,
                anchorId = SettingAnchorId.KB_DICT_CONTEXT_TRIGGERS
            ),
            schemeScope = SettingSchemeScope.CODETABLE_ONLY
        ),
        SettingsSearchEntry(
            id = "kb_dict_ai_converter",
            titleZh = "AI 词库格式转换工具（搜狗 .scel / Excel）",
            titleEn = "AI Dict Format Converter (.scel / Excel)",
            titleTw = "AI 詞庫格式轉換工具（搜狗 .scel / Excel）",
            subtitleZh = "复制提示词将搜狗细胞词库或 Excel 词表一键转换为 TypeFree 词库",
            subtitleEn = "Copy AI prompt to convert Sogou .scel or Excel word lists for TypeFree",
            subtitleTw = "複製提示詞將搜狗細胞詞庫或 Excel 詞表一鍵轉換為 TypeFree 詞庫",
            breadcrumbZh = "键盘 › 词库",
            breadcrumbEn = "Keyboard › Dicts",
            breadcrumbTw = "鍵盤 › 詞庫",
            keywords = listOf(
                "搜狗词库", "细胞词库", "scel", "excel", "词库转换", "格式转换",
                "sgck", "ckzh", "converter", "sogou"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_KEYBOARD,
                keyboardSubTab = AppDestinations.SUBTAB_KB_DICT,
                anchorId = SettingAnchorId.KB_DICT_AI_CONVERTER
            )
        ),

        // =====================================================================
        // Voice & AI -> Voice & Hotwords (5)
        // =====================================================================
        SettingsSearchEntry(
            id = "voice_live_write",
            titleZh = "实时写入输入框（边说边上屏）",
            titleEn = "Live Streaming into Text Box",
            titleTw = "即時寫入輸入框（邊說邊上屏）",
            subtitleZh = "口述时文字实时流入目标输入框，不兼容应用自动回退整段上屏",
            subtitleEn = "Stream recognized words live into the editor with safe fallback",
            subtitleTw = "口述時文字即時流入目標輸入框，不相容應用自動回退整段上屏",
            breadcrumbZh = "语音与 AI › 语音与热词",
            breadcrumbEn = "Voice & AI › Voice & Hotwords",
            breadcrumbTw = "語音與 AI › 語音與熱詞",
            keywords = listOf(
                "实时写入", "边说边上屏", "流式上屏", "实时上屏", "实时语音",
                "ssxr", "bsbsp", "lssp", "live write", "streaming"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_MAIN,
                anchorId = SettingAnchorId.VOICE_LIVE_WRITE
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.liveWriteToEditor },
                write = { s, v -> s.copy(liveWriteToEditor = v) }
            )
        ),
        SettingsSearchEntry(
            id = "voice_pause_media",
            titleZh = "录音时自动暂停外放媒体",
            titleEn = "Pause Media While Recording",
            titleTw = "錄音時自動暫停外放媒體",
            subtitleZh = "按住说话自动暂停音乐与视频，松手后自动恢复播放",
            subtitleEn = "Pause background music/video while dictating and resume on release",
            subtitleTw = "按住說話自動暫停音樂與影片，放開後自動恢復播放",
            breadcrumbZh = "语音与 AI › 语音与热词",
            breadcrumbEn = "Voice & AI › Voice & Hotwords",
            breadcrumbTw = "語音與 AI › 語音與熱詞",
            keywords = listOf(
                "暂停媒体", "暂停音乐", "暂停视频", "外放", "录音暂停",
                "ztmt", "ztyy", "pause media", "music"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_MAIN,
                anchorId = SettingAnchorId.VOICE_PAUSE_MEDIA
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.pauseMediaWhileRecording },
                write = { s, v -> s.copy(pauseMediaWhileRecording = v) }
            )
        ),
        SettingsSearchEntry(
            id = "voice_whisper_mode",
            titleZh = "轻声高灵敏收音（耳语模式）",
            titleEn = "Whisper High-Sensitivity Mode",
            titleTw = "輕聲高靈敏收音（耳語模式）",
            subtitleZh = "办公室或夜晚轻声口述时自动提升麦克风收音增益",
            subtitleEn = "Boost mic gain for quiet speaking in offices or at night",
            subtitleTw = "辦公室或夜晚輕聲口述時自動提升麥克風收音增益",
            breadcrumbZh = "语音与 AI › 语音与热词",
            breadcrumbEn = "Voice & AI › Voice & Hotwords",
            breadcrumbTw = "語音與 AI › 語音與熱詞",
            keywords = listOf(
                "轻声", "耳语", "耳语模式", "高灵敏", "小声说话", "麦克风增益",
                "qs", "ey", "glm", "whisper", "sensitivity", "mic"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_MAIN,
                anchorId = SettingAnchorId.VOICE_WHISPER_MODE
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.whisperModeEnabled },
                write = { s, v -> s.copy(whisperModeEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "voice_surrounding_context",
            titleZh = "光标上文语境感知",
            titleEn = "Surrounding Cursor Context",
            titleTw = "游標上文語境感知",
            subtitleZh = "参考光标前文，让语音润色的标点衔接、人称代词与术语更自然",
            subtitleEn = "Read preceding text before the cursor for smoother punctuation and flow",
            subtitleTw = "參考游標前文，讓語音潤飾的標點銜接、人稱代名詞與術語更自然",
            breadcrumbZh = "语音与 AI › 语音与热词",
            breadcrumbEn = "Voice & AI › Voice & Hotwords",
            breadcrumbTw = "語音與 AI › 語音與熱詞",
            keywords = listOf(
                "语境", "语境感知", "光标上文", "上文感知", "上下文",
                "yj", "yjgz", "gbsw", "sw", "context", "surrounding", "cursor"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_MAIN,
                anchorId = SettingAnchorId.VOICE_SURROUNDING_CONTEXT
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.useSurroundingContext },
                write = { s, v -> s.copy(useSurroundingContext = v) }
            )
        ),
        SettingsSearchEntry(
            id = "voice_hotwords",
            titleZh = "语音专属热词与自动改错学习",
            titleEn = "Voice Hotwords & Auto-Learn",
            titleTw = "語音專屬熱詞與自動改錯學習",
            subtitleZh = "管理专有名词热词及打字改错自动提炼开关",
            subtitleEn = "Manage proper-noun hotwords and automatic typo learning",
            subtitleTw = "管理專有名詞熱詞及打字改錯自動提煉開關",
            breadcrumbZh = "语音与 AI › 语音与热词 › 语音专属热词",
            breadcrumbEn = "Voice & AI › Voice › Hotwords",
            breadcrumbTw = "語音與 AI › 語音 › 語音專屬熱詞",
            keywords = listOf(
                "热词", "语音热词", "个人词典", "专有名词", "自动学习", "打字改错", "同音纠错",
                "rc", "yyrc", "zdxx", "dzgc", "hotwords", "dictionary", "auto learn"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_MAIN,
                expandSectionId = SettingsExpandSectionIds.VOICE_HOTWORDS,
                anchorId = SettingAnchorId.VOICE_HOTWORDS
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.autoLearnDictionary },
                write = { s, v -> s.copy(autoLearnDictionary = v) }
            )
        ),

        // =====================================================================
        // Voice & AI -> AI Assist (3)
        // =====================================================================
        SettingsSearchEntry(
            id = "ai_ask_pill",
            titleZh = "顶栏「问 AI」胶囊",
            titleEn = "Top-Bar \"Ask AI\" Pill",
            titleTw = "頂欄「問 AI」膠囊",
            subtitleZh = "输入满 2 字自动浮现入口，在键盘内直接问答并一键上屏",
            subtitleEn = "Surface an Ask AI pill in the keyboard top bar after typing 2+ chars",
            subtitleTw = "輸入滿 2 字自動浮現入口，在鍵盤內直接問答並一鍵上屏",
            breadcrumbZh = "语音与 AI › AI 助手",
            breadcrumbEn = "Voice & AI › AI Assist",
            breadcrumbTw = "語音與 AI › AI 助手",
            keywords = listOf(
                "问ai", "==", "随手ai", "顶栏ai", "问答胶囊",
                "wai", "ssai", "ask ai", "pill"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_AI_STYLE,
                anchorId = SettingAnchorId.AI_ASK_PILL
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.equalEqualAskAiEnabled },
                write = { s, v -> s.copy(equalEqualAskAiEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "ai_sentence_completion",
            titleZh = "AI 整句补全",
            titleEn = "AI Sentence Completion",
            titleTw = "AI 整句補全",
            subtitleZh = "打字停顿后自动续写建议，密码框与无痕模式绝不触发",
            subtitleEn = "Suggest inline continuations on pause (blocked in passwords & Incognito)",
            subtitleTw = "打字停頓後自動續寫建議，密碼框與無痕模式絕不觸發",
            breadcrumbZh = "语音与 AI › AI 助手",
            breadcrumbEn = "Voice & AI › AI Assist",
            breadcrumbTw = "語音與 AI › AI 助手",
            keywords = listOf(
                "整句补全", "ai补全", "自动续写", "续写", "停顿补全",
                "bq", "zjbq", "xx", "completion", "autocomplete"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_AI_STYLE,
                anchorId = SettingAnchorId.AI_SENTENCE_COMPLETION
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.aiCompletionEnabled },
                write = { s, v -> s.copy(aiCompletionEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "ai_tone_styles",
            titleZh = "润色语气风格、应用自动匹配与快译语言",
            titleEn = "Tone Styles, App Rules & Quick Translate",
            titleTw = "潤飾語氣風格、應用自動比對與快譯語言",
            subtitleZh = "为微信 / QQ / 飞书 / 邮件分别匹配语气风格，管理弧形快译目标语言",
            subtitleEn = "Match tones per app (WhatsApp, Slack, Gmail) and manage quick-translate languages",
            subtitleTw = "為微信 / QQ / 飛書 / 信箱分別比對語氣風格，管理弧形快譯目標語言",
            breadcrumbZh = "语音与 AI › AI 助手",
            breadcrumbEn = "Voice & AI › AI Assist",
            breadcrumbTw = "語音與 AI › AI 助手",
            keywords = listOf(
                "语气", "风格", "语气风格", "润色风格", "应用匹配", "应用规则", "翻译", "快译", "目标语言",
                "qq", "微信", "飞书", "钉钉", "小红书", "邮件",
                "yq", "fg", "yqfg", "fy", "ky", "tone", "style", "app rules", "translate"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_AI_STYLE,
                anchorId = SettingAnchorId.AI_TONE_STYLES
            )
        ),

        // =====================================================================
        // Voice & AI -> Models & API + Offline Models (4)
        // =====================================================================
        SettingsSearchEntry(
            id = "api_model_routing",
            titleZh = "模型路由与云端 API 服务商密钥",
            titleEn = "AI Pipeline Routing & Cloud API Keys",
            titleTw = "模型路由與雲端 API 服務商金鑰",
            subtitleZh = "单 Key 配置 Gemini Live、DeepSeek、豆包、百炼、硅基流动、Groq 或 Ollama",
            subtitleEn = "Configure Gemini Live, DeepSeek, Doubao, Bailian, Groq, OpenAI, or Ollama",
            subtitleTw = "單 Key 設定 Gemini Live、DeepSeek、豆包、百煉、矽基流動、Groq 或 Ollama",
            breadcrumbZh = "语音与 AI › 模型与 API",
            breadcrumbEn = "Voice & AI › Models & API",
            breadcrumbTw = "語音與 AI › 模型與 API",
            keywords = listOf(
                "api", "key", "密钥", "模型", "模型路由", "服务商", "双阶段", "多模态",
                "gemini", "deepseek", "豆包", "火山", "百炼", "阿里云", "硅基流动", "groq", "openai", "ollama", "智谱",
                "my", "mx", "mxlu", "stt", "llm", "provider", "multimodal"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_API,
                anchorId = SettingAnchorId.API_MODEL_ROUTING
            )
        ),
        SettingsSearchEntry(
            id = "api_gateway_params",
            titleZh = "网关参数（反代 / 思考模式 / 温度）与连通性实测",
            titleEn = "Gateway Params (Proxy / Thinking) & Live Tester",
            titleTw = "閘道參數（反向代理 / 思考模式 / 溫度）與連通性實測",
            subtitleZh = "自定义 Base URL 反代地址、关闭思考模式提速、端到端延迟测速",
            subtitleEn = "Set custom proxy Base URLs, thinking mode, temperature, and run live latency tests",
            subtitleTw = "自訂 Base URL 反向代理位址、關閉思考模式提速、端到端延遲測速",
            breadcrumbZh = "语音与 AI › 模型与 API › 网关参数与实测",
            breadcrumbEn = "Voice & AI › Models & API › Gateway",
            breadcrumbTw = "語音與 AI › 模型與 API › 閘道參數與實測",
            keywords = listOf(
                "反代", "中转", "网关", "baseurl", "思考模式", "温度", "连通性", "测速", "延迟", "实测",
                "fd", "wg", "skms", "wd", "cs", "proxy", "gateway", "thinking", "temperature", "tester"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_API,
                expandSectionId = SettingsExpandSectionIds.API_ADVANCED_DRAWER,
                anchorId = SettingAnchorId.API_GATEWAY_PARAMS
            )
        ),
        SettingsSearchEntry(
            id = "offline_routing_mode",
            titleZh = "本机离线模式与纯离线锁（零出网）",
            titleEn = "Offline Routing Mode & Offline Lock",
            titleTw = "本機離線模式與純離線鎖（零連網）",
            subtitleZh = "切换关闭、端云混合推荐模式或严格禁网的纯离线锁",
            subtitleEn = "Switch between Off, Hybrid on-device first, or strict zero-egress Offline Lock",
            subtitleTw = "切換關閉、端雲混合推薦模式或嚴格禁網的純離線鎖",
            breadcrumbZh = "语音与 AI › 模型与 API › 离线模型",
            breadcrumbEn = "Voice & AI › Models › Offline Models",
            breadcrumbTw = "語音與 AI › 模型與 API › 離線模型",
            keywords = listOf(
                "离线", "离线模式", "纯离线锁", "零出网", "断网", "混合模式", "本机离线",
                "lx", "lxms", "clx", "clxs", "offline", "hybrid", "lock", "local"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_API,
                openOverlay = SettingsSearchOverlay.OFFLINE_MODELS,
                anchorId = SettingAnchorId.OFFLINE_ROUTING_MODE
            )
        ),
        SettingsSearchEntry(
            id = "offline_local_models",
            titleZh = "离线语音听写（ASR）与端侧文本大脑（SLM）",
            titleEn = "On-Device ASR & Local Text Brain (SLM)",
            titleTw = "離線語音聽寫（ASR）與端側文字大腦（SLM）",
            subtitleZh = "下载管理 sherpa-onnx 离线听音模型、Qwen3.5 端侧润色模型与权重存储",
            subtitleEn = "Download sherpa-onnx speech models, Qwen3.5 local SLM weights, and manage storage",
            subtitleTw = "下載管理 sherpa-onnx 離線聽音模型、Qwen3.5 端側潤飾模型與權重儲存",
            breadcrumbZh = "语音与 AI › 模型与 API › 离线模型",
            breadcrumbEn = "Voice & AI › Models › Offline Models",
            breadcrumbTw = "語音與 AI › 模型與 API › 離線模型",
            keywords = listOf(
                "离线模型", "本地模型", "离线听写", "离线润色", "端侧模型", "sherpa", "sensevoice", "qwen", "gguf", "slm", "asr",
                "lxmx", "bdmx", "dcmx", "offline models", "local ai"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_VOICE_AI,
                voiceAiSubTab = AppDestinations.SUBTAB_VOICE_API,
                openOverlay = SettingsSearchOverlay.OFFLINE_MODELS,
                anchorId = SettingAnchorId.OFFLINE_LOCAL_MODELS
            )
        ),

        // =====================================================================
        // General & Clipboard (7)
        // =====================================================================
        SettingsSearchEntry(
            id = "clipboard_common_phrases",
            titleZh = "常用语与自定义直通车",
            titleEn = "Common Phrases & Direct Commands",
            titleTw = "常用語與自訂直通車",
            subtitleZh = "新增、批量导入常用语与 \$cmd 直通车，支持全方案 / 快捷码、网页直达与动态变量",
            subtitleEn = "Manage phrases & \$cmd direct commands with global /codes, URL shortcuts & variables",
            subtitleTw = "新增、批次匯入常用語與 \$cmd 直通車，支援全方案 / 快捷碼、網頁直達與動態變數",
            breadcrumbZh = "通用 › 剪贴板与常用语 › 常用语与直通车",
            breadcrumbEn = "General › Clipboard & Phrases",
            breadcrumbTw = "一般 › 剪貼簿與常用語 › 常用語與直通車",
            keywords = listOf(
                "常用语", "短语", "快捷短语", "快捷码", "/", "模板", "邮箱", "收货地址", "动态变量",
                "直通车", "自定义直通车", "\$cmd", "\$ddcmd", "ddcmd", "网页直达", "编辑动作",
                "ztc", "cyy", "dy", "kjm", "phrases", "snippets", "templates", "direct", "command"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_GENERAL,
                openOverlay = SettingsSearchOverlay.CLIPBOARD,
                expandSectionId = SettingsExpandSectionIds.CLIPBOARD_TAB_PHRASES,
                anchorId = SettingAnchorId.CLIPBOARD_COMMON_PHRASES
            )
        ),
        SettingsSearchEntry(
            id = "clipboard_history_rules",
            titleZh = "剪贴板历史开关、保留期限与底栏符号",
            titleEn = "Clipboard History, Retention & Quick Symbols",
            titleTw = "剪貼簿歷史開關、保留期限與底欄符號",
            subtitleZh = "开关自动记录、设置保留时长、验证码一键粘贴胶囊与底部快捷符号",
            subtitleEn = "Toggle clipboard capture, retention period, OTP smart paste, and bottom symbols",
            subtitleTw = "開關自動記錄、設定保留時長、驗證碼一鍵貼上膠囊與底部快捷符號",
            breadcrumbZh = "通用 › 剪贴板与常用语 › 规则与清理",
            breadcrumbEn = "General › Clipboard › Rules",
            breadcrumbTw = "一般 › 剪貼簿與常用語 › 規則與清理",
            keywords = listOf(
                "剪贴板", "剪贴板历史", "自动记录", "保留期限", "验证码", "一键粘贴", "底部符号", "剪贴板符号",
                "jtb", "jtbls", "zt", "yzm", "clipboard", "retention", "paste"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_GENERAL,
                openOverlay = SettingsSearchOverlay.CLIPBOARD,
                expandSectionId = SettingsExpandSectionIds.CLIPBOARD_TAB_RULES,
                anchorId = SettingAnchorId.CLIPBOARD_HISTORY_RULES
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.clipboardEnabled },
                write = { s, v -> s.copy(clipboardEnabled = v) }
            )
        ),
        SettingsSearchEntry(
            id = "general_appearance",
            titleZh = "App 界面深浅色与记忆上次键盘模式",
            titleEn = "App Appearance & Remember Keyboard Mode",
            titleTw = "App 介面深淺色與記憶上次鍵盤模式",
            subtitleZh = "切换浅色、深色或跟随系统；控制切应用时是否记忆上次面板状态",
            subtitleEn = "Switch Light/Dark/Auto app theme and toggle last-panel memory across apps",
            subtitleTw = "切換淺色、深色或跟隨系統；控制切應用時是否記憶上次面板狀態",
            breadcrumbZh = "通用 › 界面、手感与语言",
            breadcrumbEn = "General › Interface & Feel",
            breadcrumbTw = "一般 › 介面、手感與語言",
            keywords = listOf(
                "深色模式", "浅色模式", "暗黑", "夜间", "深浅色", "外观", "记忆模式", "上次模式",
                "ss", "ah", "jyms", "dark", "light", "appearance", "remember"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_GENERAL,
                anchorId = SettingAnchorId.GENERAL_APPEARANCE
            )
        ),
        SettingsSearchEntry(
            id = "general_haptics_and_sound",
            titleZh = "触觉振动反馈、震感档位与按键提示音",
            titleEn = "Haptic Feedback, Intensity & Key Sounds",
            titleTw = "觸覺震動回饋、震感檔位與按鍵提示音",
            subtitleZh = "开关按键振动，展开精细调节线性马达强度、档位与按键音效音量",
            subtitleEn = "Toggle key haptics and fine-tune motor profile, strength, and sound volume",
            subtitleTw = "開關按鍵震動，展開精細調節線性馬達強度、檔位與按鍵音效音量",
            breadcrumbZh = "通用 › 界面、手感与语言",
            breadcrumbEn = "General › Interface & Feel",
            breadcrumbTw = "一般 › 介面、手感與語言",
            keywords = listOf(
                "震动", "振动", "触觉", "马达", "震感", "提示音", "按键音", "音效", "音量", "静音", "手感",
                "zd", "zg", "cj", "yx", "ajy", "tsy", "haptic", "vibration", "sound", "volume"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_GENERAL,
                expandSectionId = SettingsExpandSectionIds.GENERAL_HAPTIC_TUNING,
                anchorId = SettingAnchorId.GENERAL_HAPTICS_AND_SOUND
            ),
            inlineToggle = SettingsInlineToggle(
                read = { HapticFeedbackPlanner.resolveEffectivePreset(it) != HapticPreset.OFF },
                write = { s, enabled ->
                    s.copy(
                        hapticFeedback = enabled,
                        hapticPreset = when {
                            !enabled -> HapticPreset.OFF
                            s.hapticPreset == HapticPreset.OFF -> HapticPreset.SYSTEM
                            else -> s.hapticPreset
                        }
                    )
                }
            )
        ),
        SettingsSearchEntry(
            id = "general_app_language",
            titleZh = "界面语言（简体中文 / English / 繁體中文）",
            titleEn = "App Language (EN / 简体 / 繁體)",
            titleTw = "介面語言（簡體中文 / English / 繁體中文）",
            subtitleZh = "实时切换应用界面、键盘提示与 AI 系统提示语言",
            subtitleEn = "Switch app, keyboard, and AI prompt language live",
            subtitleTw = "即時切換應用介面、鍵盤提示與 AI 系統提示語言",
            breadcrumbZh = "通用 › 界面、手感与语言",
            breadcrumbEn = "General › Interface & Feel",
            breadcrumbTw = "一般 › 介面、手感與語言",
            keywords = listOf(
                "语言", "界面语言", "多语言", "英文", "繁体", "简体", "切换语言",
                "yy", "jmyy", "dyy", "language", "locale", "english", "chinese"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_GENERAL,
                expandSectionId = SettingsExpandSectionIds.GENERAL_LANGUAGE,
                anchorId = SettingAnchorId.GENERAL_APP_LANGUAGE
            )
        ),
        SettingsSearchEntry(
            id = "general_incognito_mode",
            titleZh = "手动无痕模式与隐私统计保护",
            titleEn = "Manual Incognito Mode & Privacy Stats",
            titleTw = "手動無痕模式與隱私統計保護",
            subtitleZh = "开启后强制阻断个人词库学习、剪贴板、历史记录与纯数字统计",
            subtitleEn = "Pause personal learning, clipboard history, voice logs, and numeric counters",
            subtitleTw = "開啟後強制阻斷個人詞庫學習、剪貼簿、歷史紀錄與純數字統計",
            breadcrumbZh = "通用 › 隐私、更新与关于",
            breadcrumbEn = "General › Privacy & About",
            breadcrumbTw = "一般 › 隱私、更新與關於",
            keywords = listOf(
                "无痕", "无痕模式", "隐身", "隐私", "不记录", "隐私保护", "纯数字统计", "重置统计",
                "wh", "whms", "ys", "incognito", "privacy", "private"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_GENERAL,
                expandSectionId = SettingsExpandSectionIds.GENERAL_STATS_PRIVACY,
                anchorId = SettingAnchorId.GENERAL_INCOGNITO_MODE
            ),
            inlineToggle = SettingsInlineToggle(
                read = { it.manualIncognitoMode },
                write = { s, v -> s.copy(manualIncognitoMode = v) }
            )
        ),
        SettingsSearchEntry(
            id = "general_about_diagnostics",
            titleZh = "版本更新与排障诊断日志",
            titleEn = "Updates & Diagnostic Logs",
            titleTw = "版本更新與排障診斷日誌",
            subtitleZh = "检查更新、复制或分享零正文运行诊断快照、重看首次引导",
            subtitleEn = "Check updates, copy/share zero-PII diagnostic snapshots, and replay onboarding",
            subtitleTw = "檢查更新、複製或分享零正文執行診斷快照、重看首次引導",
            breadcrumbZh = "通用 › 隐私、更新与关于 › 版本与排障",
            breadcrumbEn = "General › About & Diagnostics",
            breadcrumbTw = "一般 › 隱私、更新與關於 › 版本與排障",
            keywords = listOf(
                "日志", "诊断", "诊断快照", "排障", "崩溃", "检查更新", "更新", "版本", "关于", "反馈", "引导", "隐私政策",
                "rz", "zd", "pz", "gx", "bb", "gy", "logs", "diagnostics", "crash", "update", "about", "feedback"
            ),
            target = SettingsSearchTarget(
                tab = AppDestinations.TAB_GENERAL,
                expandSectionId = SettingsExpandSectionIds.GENERAL_DIAGNOSTICS,
                anchorId = SettingAnchorId.GENERAL_ABOUT_DIAGNOSTICS
            )
        )
    )

    val quickAccessChips: List<SettingsQuickAccessChip> = listOf(
        SettingsQuickAccessChip(
            anchorId = SettingAnchorId.KB_INLINE_PREEDIT,
            labelZh = "内嵌编码",
            labelEn = "Inline Preedit",
            labelTw = "內嵌編碼"
        ),
        SettingsQuickAccessChip(
            anchorId = SettingAnchorId.KB_FUZZY_PINYIN,
            labelZh = "模糊音",
            labelEn = "Fuzzy Pinyin",
            labelTw = "模糊音"
        ),
        SettingsQuickAccessChip(
            anchorId = SettingAnchorId.KB_PINYIN_TYPO_CORRECTION,
            labelZh = "28 项纠错",
            labelEn = "Typo Rules",
            labelTw = "28 項糾錯"
        ),
        SettingsQuickAccessChip(
            anchorId = SettingAnchorId.KB_QUICK_SYMBOLS,
            labelZh = "分号快符",
            labelEn = "; Symbols",
            labelTw = "分號快符"
        ),
        SettingsQuickAccessChip(
            anchorId = SettingAnchorId.OFFLINE_ROUTING_MODE,
            labelZh = "离线模式",
            labelEn = "Offline Mode",
            labelTw = "離線模式"
        ),
        SettingsQuickAccessChip(
            anchorId = SettingAnchorId.GENERAL_HAPTICS_AND_SOUND,
            labelZh = "震感与音效",
            labelEn = "Haptics & Sound",
            labelTw = "震感與音效"
        ),
        SettingsQuickAccessChip(
            anchorId = SettingAnchorId.CLIPBOARD_COMMON_PHRASES,
            labelZh = "剪贴板与常用语",
            labelEn = "Clipboard & Phrases",
            labelTw = "剪貼簿與常用語"
        )
    )

    private val entriesByAnchor: Map<SettingAnchorId, SettingsSearchEntry> =
        entries.associateBy { it.target.anchorId }

    fun findByAnchor(anchorId: SettingAnchorId): SettingsSearchEntry? = entriesByAnchor[anchorId]

    fun visibleQuickAccessChips(
        includeLanSynergy: Boolean = true,
        includeAccessibility: Boolean = true
    ): List<SettingsQuickAccessChip> = quickAccessChips.filter { chip ->
        val entry = entriesByAnchor[chip.anchorId] ?: return@filter false
        (includeLanSynergy || !entry.requiresLanSynergy) &&
            (includeAccessibility || !entry.requiresAccessibility)
    }

    internal fun normalizeQuery(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            val mapped = when (ch) {
                '；' -> ';'
                '／' -> '/'
                '，' -> ','
                '。' -> '.'
                '：' -> ':'
                '　' -> ' '
                else -> ch.lowercaseChar()
            }
            sb.append(mapped)
        }
        return sb.toString().replace(WHITESPACE_REGEX, " ").trim()
    }

    fun search(
        rawQuery: String,
        activeScheme: InputScheme = InputScheme.RIME_PINYIN,
        includeLanSynergy: Boolean = true,
        includeAccessibility: Boolean = true
    ): List<SettingsSearchMatch> {
        val normalized = normalizeQuery(rawQuery)
        if (normalized.isEmpty()) return emptyList()
        val tokens = normalized.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        val matches = ArrayList<SettingsSearchMatch>()
        entries.forEachIndexed { index, entry ->
            if (!includeLanSynergy && entry.requiresLanSynergy) return@forEachIndexed
            if (!includeAccessibility && entry.requiresAccessibility) return@forEachIndexed

            val score = scoreEntry(entry, normalized, tokens, activeScheme)
            if (score > 0) {
                // Keep slight deterministic preference for catalog order when scores tie
                matches.add(SettingsSearchMatch(entry = entry, score = score * 1000 - index))
            }
        }
        return matches.sortedByDescending { it.score }
    }

    private fun scoreEntry(
        entry: SettingsSearchEntry,
        fullQuery: String,
        tokens: List<String>,
        activeScheme: InputScheme
    ): Int {
        val titles = listOf(
            normalizeQuery(entry.titleZh),
            normalizeQuery(entry.titleEn),
            normalizeQuery(entry.titleTw)
        )
        val subtitles = listOf(
            normalizeQuery(entry.subtitleZh),
            normalizeQuery(entry.subtitleEn),
            normalizeQuery(entry.subtitleTw)
        )
        val breadcrumbs = listOf(
            normalizeQuery(entry.breadcrumbZh),
            normalizeQuery(entry.breadcrumbEn),
            normalizeQuery(entry.breadcrumbTw)
        )
        val keywords = entry.keywords.map { normalizeQuery(it) }.filter { it.isNotEmpty() }

        var totalScore = 0
        for (token in tokens) {
            val tokenScore = scoreSingleToken(token, titles, subtitles, breadcrumbs, keywords)
            if (tokenScore <= 0) return 0
            totalScore += tokenScore
        }

        // Bonus if the whole multi-word phrase appears contiguously in title or keywords
        if (tokens.size > 1) {
            if (titles.any { it.contains(fullQuery) } || keywords.any { it == fullQuery }) {
                totalScore += 45
            }
        }

        if (entry.schemeScope.isMatchedBy(activeScheme)) {
            totalScore += 4
        }
        return totalScore
    }

    private fun scoreSingleToken(
        token: String,
        titles: List<String>,
        subtitles: List<String>,
        breadcrumbs: List<String>,
        keywords: List<String>
    ): Int {
        if (titles.any { it == token } || keywords.any { it == token }) {
            return 120
        }
        if (titles.any { it.startsWith(token) }) {
            return 90
        }
        if (titles.any { it.contains(token) }) {
            return 72
        }
        if (keywords.any { it.startsWith(token) }) {
            return 58
        }
        if (keywords.any { it.contains(token) }) {
            return 44
        }
        if (subtitles.any { it.contains(token) }) {
            return 28
        }
        if (breadcrumbs.any { it.contains(token) }) {
            return 18
        }
        if (token.length >= 2) {
            val isAsciiOnly = token.all { it.code < 128 }
            if (!isAsciiOnly && titles.any { isSubsequence(token, it) }) {
                return 14
            }
        }
        return 0
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        var ni = 0
        for (ch in haystack) {
            if (ch == needle[ni]) {
                ni += 1
                if (ni == needle.length) return true
            }
        }
        return false
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
