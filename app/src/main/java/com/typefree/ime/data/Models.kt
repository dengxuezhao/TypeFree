package com.typefree.ime.data

import com.typefree.core.offline.OfflineMode
import com.typefree.core.offline.OfflineModelConfigData
import com.typefree.core.offline.PendingOfflineRestore
import java.util.UUID

enum class PipelineMode {
    DUAL_STAGE,         // STT 语音转文字 + LLM 文本润色
    MULTIMODAL_DIRECT   // 多模态大模型音频一步直出（如 Gemini / GPT-4o Audio）
}

enum class MultimodalProtocol {
    GEMINI_NATIVE,      // Google Gemini generateContent (inline_data audio/wav)
    OPENAI_AUDIO_CHAT   // OpenAI /v1/chat/completions (input_audio base64 wav)
}

enum class SttProtocol(val label: String, val shortBadge: String) {
    OPENAI_HTTP("OpenAI 兼容 HTTP 整包", "HTTP"),
    ALIYUN_DASHSCOPE_WS("阿里云百炼 WebSocket 实时流式", "百炼流式"),
    VOLCENGINE_SAUC_WS("火山豆包 WebSocket 实时流式", "豆包流式"),
    GEMINI_LIVE_WS("Google Gemini Live 智能流式", "Gemini 流式")
}

enum class ThemePreference(val label: String) {
    LIGHT("浅色单色 (TypeFree 经典)"),
    DARK("深色曜石"),
    SYSTEM("跟随系统")
}

enum class VoiceIntentMode(val label: String) {
    DICTATE("口述净写"),
    HELP_ME_WRITE("帮我写"),
    SPEAK_TO_EDIT("语音编辑"),
    TRANSLATE("实时快译")
}

enum class HistoryRetention(val label: String, val maxAgeMs: Long?) {
    FOREVER("永久保留", null),
    DAYS_30("保留 30 天", 30L * 24L * 3600L * 1000L),
    DAYS_7("保留 7 天", 7L * 24L * 3600L * 1000L),
    HOURS_24("保留 24 小时", 24L * 3600L * 1000L),
    NEVER("从不保留", 0L)
}

enum class DictionarySource(val label: String) {
    MANUAL("手动添加"),
    AUTO_LEARNED("自动学习")
}

enum class KeycapBadgeMode(val label: String) {
    SWIPE_UP("上滑角标"),
    LONG_PRESS("长按角标"),
    NONE("隐藏角标")
}

enum class ModelCapabilitySlot(val label: String) {
    STT("STT 语音识别"),
    LLM("LLM 语义润色"),
    MULTIMODAL("多模态音频直出")
}

enum class ThinkingMode(val label: String, val description: String) {
    DISABLED("关闭思考 (极速)", "显式下发非思考指令，砍掉隐藏 CoT 推理空转，语音上屏最快"),
    AUTO("模型默认", "不额外注入思考开关字段，遵循服务端与模型原生默认行为"),
    ENABLED("开启思考", "显式启用深度推理，适合长文「帮我写」但首字延迟会增加")
}

/**
 * Keyboard height adjustment mode.
 * - [STRETCH]: scales the key area vertically (keys get taller/shorter).
 * - [LIFT]: keeps keys at standard size and raises the whole keyboard with a blank bottom cushion.
 */
enum class KeyboardHeightMode(val label: String) {
    STRETCH("拉伸"),
    LIFT("垫高")
}

/**
 * Candidate bar font & strip height scale for v3.9.1+.
 * Default [STANDARD] preserves exact v3.9.0 34.dp top bar / 29.dp chip / 14.5sp metrics.
 */
enum class CandidateFontScale(val level: Int) {
    STANDARD(0),
    LARGE(1),
    EXTRA_LARGE(2)
}

/**
 * One-handed compact docking mode for v3.9.1+.
 * Default [OFF] keeps full-width layout unchanged.
 */
enum class OneHandedMode {
    OFF,
    LEFT,
    RIGHT
}

/**
 * Long-press gesture action on the primary spacebar for v3.9.1+.
 * Defaults to [VOICE_HOLD] (`方案 A`: hold spacebar >= 240ms to dictate in-place, release to commit).
 */
enum class SpaceLongPressAction {
    VOICE_HOLD,
    TOGGLE_LANGUAGE
}

/**
 * Tactile vibration preset for keyboard feedback:
 * - [OFF]: Disables all keyboard haptics.
 * - [SYSTEM]: Delegates to OS native `View.performHapticFeedback(KEYBOARD_PRESS/TAP)` for OEM linear-motor curves.
 * - [SOFT] / [CRISP] / [STRONG] / [CUSTOM]: Uses Android 11+ active-braked `PRIMITIVE_LOW_TICK / CLICK / TICK`
 *   with continuous scale (`10..100`) and short crisp fallback pulses (`4..12ms`) on legacy hardware.
 */
enum class HapticPreset(val defaultStrength: Int) {
    OFF(0),
    SYSTEM(38),
    SOFT(25),
    CRISP(45),
    STRONG(75),
    CUSTOM(45)
}

/**
 * Unified Expression & Extended Symbol panel tabs.
 */
enum class ExpressionTab {
    EMOJI,
    KAOMOJI,
    SYMBOL
}

enum class InputScheme(
    val label: String,
    val shortBadge: String,
    val usesRime: Boolean,
    val defaultFixedOrder: Boolean,
    val rimeSchemaId: String = ""
) {
    RIME_PINYIN(
        label = "全拼（雾凇拼音）",
        shortBadge = "拼",
        usesRime = true,
        defaultFixedOrder = false,
        rimeSchemaId = "rime_ice"
    ),
    RIME_T9_PINYIN(
        label = "九键拼音（雾凇 T9）",
        shortBadge = "九",
        usesRime = true,
        defaultFixedOrder = false,
        rimeSchemaId = "t9"
    ),
    RIME_DOUBLE_PINYIN_FLYPY(
        label = "小鹤双拼（整句）",
        shortBadge = "拼",
        usesRime = true,
        defaultFixedOrder = false,
        rimeSchemaId = "double_pinyin_flypy"
    ),
    FLYPY_TABLE(
        label = "小鹤音形（四码）",
        shortBadge = "鹤",
        usesRime = false,
        defaultFixedOrder = true,
        rimeSchemaId = ""
    ),
    RIME_CUSTOM(
        label = "自定义 Rime 方案",
        shortBadge = "拼",
        usesRime = true,
        defaultFixedOrder = false,
        rimeSchemaId = "custom"
    );

    /**
     * Emoji suggestions in composing candidate strip and post-commit prediction bar are enabled
     * exclusively for built-in Pinyin (`全拼`, `九键拼音`) and Double Pinyin (`双拼`) schemes.
     * Shape-based codetable (`小鹤音形`) and custom Rime schemas stay strictly unaffected.
     */
    val supportsEmojiSuggestions: Boolean
        get() = this == RIME_PINYIN ||
            this == RIME_T9_PINYIN ||
            this == RIME_DOUBLE_PINYIN_FLYPY
}

/**
 * Built-in `rime-ice` Double Pinyin (`双拼`) layout variants sharing the `rime_ice` lexicon.
 */
enum class DoublePinyinLayout(
    val rimeSchemaId: String,
    val labelZhCn: String,
    val shortZhCn: String,
    val labelEn: String,
    val shortEn: String,
    val labelZhTw: String,
    val shortZhTw: String,
    val usesSemicolonKey: Boolean,
    val cnEnDictAsset: String
) {
    FLYPY(
        rimeSchemaId = "double_pinyin_flypy",
        labelZhCn = "小鹤双拼",
        shortZhCn = "小鹤",
        labelEn = "Flypy",
        shortEn = "Flypy",
        labelZhTw = "小鶴雙拼",
        shortZhTw = "小鶴",
        usesSemicolonKey = false,
        cnEnDictAsset = "en_dicts/cn_en_flypy.txt"
    ),
    NATURAL(
        rimeSchemaId = "double_pinyin",
        labelZhCn = "自然码",
        shortZhCn = "自然码",
        labelEn = "Ziranma",
        shortEn = "ZRM",
        labelZhTw = "自然碼",
        shortZhTw = "自然碼",
        usesSemicolonKey = false,
        cnEnDictAsset = "en_dicts/cn_en_double_pinyin.txt"
    ),
    MSPY(
        rimeSchemaId = "double_pinyin_mspy",
        labelZhCn = "微软双拼",
        shortZhCn = "微软",
        labelEn = "Microsoft",
        shortEn = "MSPY",
        labelZhTw = "微軟雙拼",
        shortZhTw = "微軟",
        usesSemicolonKey = true,
        cnEnDictAsset = "en_dicts/cn_en_mspy.txt"
    ),
    SOGOU(
        rimeSchemaId = "double_pinyin_sogou",
        labelZhCn = "搜狗双拼",
        shortZhCn = "搜狗",
        labelEn = "Sogou",
        shortEn = "Sogou",
        labelZhTw = "搜狗雙拼",
        shortZhTw = "搜狗",
        usesSemicolonKey = true,
        cnEnDictAsset = "en_dicts/cn_en_sogou.txt"
    ),
    ABC(
        rimeSchemaId = "double_pinyin_abc",
        labelZhCn = "智能ABC",
        shortZhCn = "ABC",
        labelEn = "Smart ABC",
        shortEn = "ABC",
        labelZhTw = "智慧ABC",
        shortZhTw = "ABC",
        usesSemicolonKey = false,
        cnEnDictAsset = "en_dicts/cn_en_abc.txt"
    ),
    ZIGUANG(
        rimeSchemaId = "double_pinyin_ziguang",
        labelZhCn = "紫光双拼",
        shortZhCn = "紫光",
        labelEn = "Ziguang",
        shortEn = "ZG",
        labelZhTw = "紫光雙拼",
        shortZhTw = "紫光",
        usesSemicolonKey = true,
        cnEnDictAsset = "en_dicts/cn_en_ziguang.txt"
    ),
    FLYPY_DUAL_KEY(
        rimeSchemaId = "double_pinyin_flypy_14key",
        labelZhCn = "小鹤双键（14 键）",
        shortZhCn = "小鹤双键",
        labelEn = "Flypy 14-Key",
        shortEn = "Flypy 14",
        labelZhTw = "小鶴雙鍵（14 鍵）",
        shortZhTw = "小鶴雙鍵",
        usesSemicolonKey = false,
        cnEnDictAsset = "en_dicts/cn_en_flypy.txt"
    );

    /** Chinese mode merges adjacent letter pairs into 14 wide keys (`QW ER TY …`); English stays 26-key. */
    val usesDualKeyGrid: Boolean get() = this == FLYPY_DUAL_KEY

    val schemaFileName: String get() = "$rimeSchemaId.schema.yaml"

    companion object {
        val ALL_SCHEMA_IDS: Set<String> = entries.mapTo(LinkedHashSet()) { it.rimeSchemaId }
        val ALL_SCHEMA_FILES: List<String> = entries.map { it.schemaFileName }
        val ALL_CN_EN_ASSETS: List<String> = entries.map { it.cnEnDictAsset }

        fun fromSchemaId(schemaId: String?): DoublePinyinLayout? =
            entries.firstOrNull { it.rimeSchemaId == schemaId }
    }
}

data class DiscoveredModelItem(
    val id: String,
    val displayName: String = "",
    val ownedBy: String = "",
    val isRecommended: Boolean = false,
    val badge: String = ""
)

data class ModelProbeResult(
    val modelId: String,
    val latencyMs: Long? = null,
    val errorSummary: String? = null
) {
    val isSuccess: Boolean get() = latencyMs != null && errorSummary == null
}

data class SttConfig(
    val presetId: String = "siliconflow",
    val protocol: SttProtocol = SttProtocol.OPENAI_HTTP,
    val baseUrl: String = "https://api.siliconflow.cn/v1",
    val apiKey: String = "",
    val appId: String = "",
    val resourceId: String = "volc.seedasr.sauc.duration",
    val model: String = "FunAudioLLM/SenseVoiceSmall",
    val language: String = "" // "" = 自动识别, "zh", "en", "ja"
)

data class LlmConfig(
    val enabled: Boolean = true,
    val presetId: String = "deepseek",
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val model: String = "deepseek-chat",
    val temperature: Float = 0.2f,
    val thinkingMode: ThinkingMode = ThinkingMode.DISABLED
)

data class MultimodalConfig(
    val presetId: String = "gemini",
    val protocol: MultimodalProtocol = MultimodalProtocol.GEMINI_NATIVE,
    val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    val apiKey: String = "",
    val model: String = "gemini-3.5-flash-lite",
    val temperature: Float = 0.2f,
    val thinkingMode: ThinkingMode = ThinkingMode.DISABLED
)

data class ProviderCredential(
    val providerId: String,
    val apiKey: String = "",
    val sttApiKey: String = "",
    val appId: String = "",
    val customBaseUrl: String = ""
)

data class SnippetEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val voiceTriggers: String = "", // 逗号分隔的语音触发口令（如：发我的邮箱,插入邮箱）
    val flypyCode: String = "", // 键盘短语快捷码（如：/yx）
    val content: String,
    val enabled: Boolean = true,
    val allowAiSlot: Boolean? = true // 允许作为零明文个人资料槽位供 AI 帮写/改写/键盘联想本机回填（高危凭据无论开关一律硬隔离）
) {
    val isAiSlotAllowed: Boolean
        get() = allowAiSlot != false

    fun toRawPersonalSnippetInput(): com.typefree.core.context.RawPersonalSnippetInput =
        com.typefree.core.context.RawPersonalSnippetInput(
            id = id,
            title = title,
            voiceTriggers = voiceTriggers,
            shortcutCode = flypyCode,
            content = content,
            enabled = enabled,
            allowAiSlot = isAiSlotAllowed
        )
}

data class ReplyAttitudePreset(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val instruction: String
)

data class ApiPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val baseUrl: String,
    val defaultModel: String,
    val protocol: MultimodalProtocol? = null,
    val sttProtocol: SttProtocol? = null,
    val defaultResourceId: String = ""
)

object ApiPresets {
    val sttPresets = listOf(
        ApiPreset(
            id = "gemini_live_ws",
            name = "Google Gemini Live 智能流式",
            subtitle = "实测松手 ~0.5s 直出，原生去口癖+合并改口+热词偏置",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            defaultModel = "gemini-3.5-transcribe-live",
            sttProtocol = SttProtocol.GEMINI_LIVE_WS
        ),
        ApiPreset(
            id = "siliconflow",
            name = "硅基流动 SenseVoice",
            subtitle = "国内直连免费极速，中英混输与流式兜底首选",
            baseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "FunAudioLLM/SenseVoiceSmall",
            sttProtocol = SttProtocol.OPENAI_HTTP
        ),
        ApiPreset(
            id = "deepseek_asr",
            name = "DeepSeek 官方语音识别",
            subtitle = "与 DeepSeek 文本共用单 Key，自动检测中/粤/英/日/韩",
            baseUrl = "https://api.deepseek.com/v1/tools/asr",
            defaultModel = "deepseek-asr",
            sttProtocol = SttProtocol.OPENAI_HTTP
        ),
        ApiPreset(
            id = "aliyun_asr_ws",
            name = "阿里云百炼实时流式",
            subtitle = "单 sk-Key 边说边识别，松手百毫秒直出",
            baseUrl = "wss://dashscope.aliyuncs.com/api-ws/v1/inference",
            defaultModel = "paraformer-realtime-v2",
            sttProtocol = SttProtocol.ALIYUN_DASHSCOPE_WS
        ),
        ApiPreset(
            id = "volcengine_sauc_ws",
            name = "火山豆包流式 SeedASR 2.0",
            subtitle = "豆包输入法同源，口音/吞音/中英混输旗舰",
            baseUrl = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async",
            defaultModel = "bigmodel",
            sttProtocol = SttProtocol.VOLCENGINE_SAUC_WS,
            defaultResourceId = "volc.seedasr.sauc.duration"
        ),
        ApiPreset(
            id = "groq",
            name = "Groq Whisper Turbo",
            subtitle = "海外延迟极低 (<0.3s)",
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "whisper-large-v3-turbo",
            sttProtocol = SttProtocol.OPENAI_HTTP
        ),
        ApiPreset(
            id = "openai",
            name = "OpenAI Whisper",
            subtitle = "官方标准语音转写接口",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini-transcribe",
            sttProtocol = SttProtocol.OPENAI_HTTP
        ),
        ApiPreset(
            id = "custom_stt",
            name = "自定义 OpenAI 兼容",
            subtitle = "OneAPI / NewAPI / 本地 whisper.cpp 等",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "whisper-1",
            sttProtocol = SttProtocol.OPENAI_HTTP
        )
    )

    val llmPresets = listOf(
        ApiPreset(
            id = "gemini_llm",
            name = "Google Gemini 极速文本",
            subtitle = "与 Gemini Live 共用单 Key，帮我写/翻译/改写极速响应",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            defaultModel = "gemini-3.5-flash-lite"
        ),
        ApiPreset(
            id = "doubao",
            name = "火山方舟豆包",
            subtitle = "Seed-2.1-Lite / Flash 极速润色，自动关思考超低延迟",
            baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            defaultModel = "doubao-seed-2-1-lite-260915"
        ),
        ApiPreset(
            id = "aliyun_bailian",
            name = "阿里云百炼 (可与流式 STT 共用 Key)",
            subtitle = "Qwen-Turbo / Qwen3-8B 国内直连极速",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-turbo-latest"
        ),
        ApiPreset(
            id = "siliconflow_llm",
            name = "硅基流动 (可与 STT 共用 Key)",
            subtitle = "Qwen3-8B / Qwen2.5-7B 免费高速推理",
            baseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "Qwen/Qwen2.5-7B-Instruct"
        ),
        ApiPreset(
            id = "deepseek",
            name = "DeepSeek (可与官方 ASR 共用单 Key)",
            subtitle = "单 Key 跑通语音识别 + 中文去口癖润色 + AI 帮写",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat"
        ),
        ApiPreset(
            id = "groq_llm",
            name = "Groq Llama 3.3",
            subtitle = "百毫秒级超快润色输出",
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "llama-3.3-70b-versatile"
        ),
        ApiPreset(
            id = "zhipu",
            name = "智谱 GLM",
            subtitle = "GLM-4-Flash 免费/高速润色",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4-flash"
        ),
        ApiPreset(
            id = "openai_llm",
            name = "OpenAI / 兼容中转",
            subtitle = "GPT-4o-mini 或任意兼容接口",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini"
        ),
        ApiPreset(
            id = "ollama",
            name = "局域网 Ollama",
            subtitle = "本地自托管免云端 API 费用",
            baseUrl = "http://192.168.1.100:11434/v1",
            defaultModel = "qwen2.5:7b"
        )
    )

    val multimodalPresets = listOf(
        ApiPreset(
            id = "gemini",
            name = "Google Gemini",
            subtitle = ".m4a 硬件压缩直传，一步完成识别+排版",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            defaultModel = "gemini-3.5-flash-lite",
            protocol = MultimodalProtocol.GEMINI_NATIVE
        ),
        ApiPreset(
            id = "newapi_gemini",
            name = "NewAPI / Gemini 反代",
            subtitle = "支持自建网关 /v1beta 透传与 GCP Vertex 渠道",
            baseUrl = "https://your-gateway.example.com/v1beta",
            defaultModel = "gemini-3.5-flash-lite",
            protocol = MultimodalProtocol.GEMINI_NATIVE
        ),
        ApiPreset(
            id = "openai_audio",
            name = "OpenAI GPT-4o Audio",
            subtitle = "OpenAI input_audio 多模态直传",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini-audio-preview",
            protocol = MultimodalProtocol.OPENAI_AUDIO_CHAT
        ),
        ApiPreset(
            id = "openrouter_audio",
            name = "OpenRouter / 兼容多模态",
            subtitle = "支持 input_audio 的聚合网关或 Qwen-Omni",
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "google/gemini-2.5-flash",
            protocol = MultimodalProtocol.OPENAI_AUDIO_CHAT
        )
    )
}

data class ToneStyle(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val emoji: String,
    val summary: String,
    val promptInstruction: String,
    val isBuiltIn: Boolean = false
)

data class AppToneRule(
    val id: String = UUID.randomUUID().toString(),
    val packageName: String,
    val appName: String,
    val styleId: String,
    val enabled: Boolean = true
)

data class DictionaryEntry(
    val id: String = UUID.randomUUID().toString(),
    val term: String,
    val wrongVariants: String = "", // 逗号分隔的常见同音误识别词（可选）
    val note: String = "",
    val enabled: Boolean = true,
    val source: DictionarySource = DictionarySource.MANUAL,
    val createdAt: Long = System.currentTimeMillis()
)

data class VoiceTraceStage(
    val key: String = "",
    val toneStep: Int = 0,
    val labelZh: String = "",
    val labelEn: String = "",
    val labelTw: String = "",
    val durationMs: Long = 0L,
    val detailZh: String = "",
    val detailEn: String = "",
    val detailTw: String = ""
)

data class VoiceLatencyTrace(
    val micInitMs: Long = 0L,
    val wsSetupZh: String = "",
    val wsSetupEn: String = "",
    val wsSetupTw: String = "",
    val recordingDurationMs: Long = 0L,
    val firstPartialMs: Long = 0L,
    val streamHintZh: String = "",
    val streamHintEn: String = "",
    val streamHintTw: String = "",
    val postReleaseTotalMs: Long = 0L,
    val summaryBadgeZh: String = "",
    val summaryBadgeEn: String = "",
    val summaryBadgeTw: String = "",
    val isSlowWarning: Boolean = false,
    val stages: List<VoiceTraceStage> = emptyList(),
    val lexiconDiagnostic: String? = null
) {
    fun formatClipboardDiagnostic(
        clockTime: String,
        hostApp: String,
        routeSummary: String,
        rawTranscript: String = "",
        polishedText: String = "",
        includeRawText: Boolean = false
    ): String {
        val stagePart = stages.joinToString(" + ") { "${it.key}:${it.durationMs}ms" }
        return buildString {
            appendLine("[TypeFree Voice Trace] $clockTime · Host=${hostApp.ifBlank { "App" }} · Route=$routeSummary")
            appendLine(
                "Pre-Release : mic_init=${micInitMs}ms" +
                    (if (wsSetupEn.isNotBlank()) " ($wsSetupEn)" else "") +
                    " | rec=${recordingDurationMs}ms" +
                    (if (streamHintEn.isNotBlank()) " ($streamHintEn)" else "")
            )
            append("Post-Release: E2E=${postReleaseTotalMs}ms = $stagePart")
            if (rawTranscript.isNotBlank() || polishedText.isNotBlank()) {
                appendLine()
                if (includeRawText) {
                    appendLine("Raw-ASR     : ${rawTranscript.replace('\n', ' ')}")
                    append("Final-Text  : ${polishedText.replace('\n', ' ')}")
                } else {
                    append("Text-Stats  : Raw-Len: ${rawTranscript.length} chars | Final-Len: ${polishedText.length} chars (redacted)")
                }
            }
            if (!lexiconDiagnostic.isNullOrBlank()) {
                appendLine()
                appendLine("[Lexicon & Recall Trace]")
                if (includeRawText) {
                    append(lexiconDiagnostic.trim())
                } else {
                    append(redactLexiconDiagnostic(lexiconDiagnostic))
                }
            }
        }
    }

    companion object {
        private val BRACKET_SAMPLE_REGEX = Regex("\\[[^\\]]*]")
        private val QUOTED_TERM_REGEX = Regex("「[^」]*」")
        private val LITERAL_TERM_LIST_REGEX = Regex("字面已命中\\s*(\\d+)\\s*词\\([^)]*\\)")

        internal fun redactLexiconDiagnostic(raw: String): String {
            return raw.trim()
                .lineSequence()
                .map { line ->
                    var safe = LITERAL_TERM_LIST_REGEX.replace(line, "字面已命中 $1 词([redacted])")
                    safe = QUOTED_TERM_REGEX.replace(safe, "[redacted]")
                    if (safe.contains("Stage 1")) {
                        safe = BRACKET_SAMPLE_REGEX.replace(safe, "[redacted]")
                    }
                    safe
                }
                .joinToString("\n")
        }
    }
}

data class HistoryRecord(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val targetAppName: String = "",
    val targetPackage: String = "",
    val styleName: String = "",
    val isSpeakToEdit: Boolean = false,
    val intentMode: VoiceIntentMode = if (isSpeakToEdit) VoiceIntentMode.SPEAK_TO_EDIT else VoiceIntentMode.DICTATE,
    val translateTargetLanguage: String = "",
    val originalSelectedText: String = "",
    val rawTranscript: String = "",
    val polishedText: String = "",
    val durationMs: Long = 0L,
    val latencyMs: Long = 0L,
    val modeLabel: String = "",
    val audioFilePath: String = "",
    val executionSource: String = "",
    val voiceTrace: VoiceLatencyTrace? = null
)

data class ClipboardEntry(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val pinOrder: Int = 0,
    val kind: String = "TEXT",
    val imagePath: String? = null,
    val imageSha256: String? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val imageByteSize: Long = 0L
)

object TopBarToolIds {
    const val CLIPBOARD = "clipboard"
    const val EMOJI = "emoji"
    const val SYMBOLS = "symbols"
    const val INCOGNITO = "incognito"
    const val WHISPER = "whisper"
    const val SCHEME = "scheme"
    const val ADJUST = "adjust"
    const val TEXT_EDIT = "text_edit"
    const val WRITE = "write"
    const val HIDE_KEYBOARD = "hide_keyboard"

    const val DEFAULT_LEFT_CSV = "default"
    const val NONE_LEFT_CSV = "none"
    const val MAX_LEFT_SLOTS = 2

    val ALLOWED_LEFT_IDS: Set<String> = setOf(
        CLIPBOARD, EMOJI, SYMBOLS, TEXT_EDIT, INCOGNITO, WHISPER, SCHEME, ADJUST
    )
}

object ClipboardBottomSymbols {
    const val MAX_SYMBOLS = 36
    const val MAX_TOKEN_LENGTH = 8

    val DEFAULT_SYMBOLS: List<String> = listOf(
        "，", "。", "：", "/", "@", "-", "_", ":", ",", ".", "？", "！", "、", "\"", "'", "=", "&", "#"
    )

    val PRESET_PALETTE: List<String> = listOf(
        "，", "。", "：", "；", "？", "！", "、", "·", "～",
        ":", ",", ".", ";", "?", "!", "/", "\\", "|",
        "@", "#", "&", "=", "-", "_", "+", "*", "%",
        "\"", "'", "(", ")", "（", "）", "【", "】", "[", "]",
        "《", "》", "<", ">", "~", "$", "¥", "->", "\n"
    )

    fun sanitizeList(raw: List<*>?): List<String> {
        val cleaned = raw
            ?.mapNotNull { item ->
                val str = (item as? String) ?: return@mapNotNull null
                when {
                    str == "\\n" || str == "↵" || str == "\n" -> "\n"
                    else -> str.trim { it == ' ' || it == '\r' || it == '\t' }
                }
            }
            ?.filter { it.isNotEmpty() }
            ?.map { if (it.length > MAX_TOKEN_LENGTH) it.take(MAX_TOKEN_LENGTH) else it }
            ?.distinct()
            ?.take(MAX_SYMBOLS)
            .orEmpty()
        return cleaned.ifEmpty { DEFAULT_SYMBOLS }
    }

    fun displayLabel(symbol: String): String = when (symbol) {
        "\n" -> "↵"
        " " -> "␣"
        else -> symbol
    }

    fun toEditableText(symbols: List<String>): String =
        symbols.joinToString(" ") { if (it == "\n") "\\n" else it }

    fun fromEditableText(input: String): List<String> {
        val parts = input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return sanitizeList(parts)
    }
}

data class UsageStatsSummary(
    val totalDictations: Int,
    val totalCharacters: Int,
    val averageWpm: Int,
    val savedMinutes: Int,
    val overallPersonalizationPercent: Int,
    val categoryProgress: Map<String, Float>
)

const val DEFAULT_NATURAL_CONTINUATION_LIMIT = 3
const val MAX_NATURAL_CONTINUATION_LIMIT = 8
val NATURAL_CONTINUATION_LIMIT_OPTIONS = listOf(1, 2, 3, 5, 8)

data class OfflineModelConfig(
    val mode: OfflineMode = OfflineMode.OFF,
    val asrSlotOn: Boolean = true,
    val slmSlotOn: Boolean = true,
    val selectedAsrModelId: String? = null,
    val selectedSlmModelId: String? = null,
    val gpuAccelerationEnabled: Boolean = true,
    val schemaVersion: Int = 1
) {
    fun toCoreData(): OfflineModelConfigData = OfflineModelConfigData(
        mode = mode,
        asrSlotOn = asrSlotOn,
        slmSlotOn = slmSlotOn,
        selectedAsrModelId = selectedAsrModelId,
        selectedSlmModelId = selectedSlmModelId,
        gpuAccelerationEnabled = gpuAccelerationEnabled,
        schemaVersion = schemaVersion
    )
}

data class FuzzyPinyinConfig(
    val enabled: Boolean = false,
    val zhZ: Boolean = true,
    val chC: Boolean = true,
    val shS: Boolean = true,
    val nL: Boolean = false,
    val fH: Boolean = false,
    val rL: Boolean = false,
    val anAng: Boolean = true,
    val enEng: Boolean = true,
    val inIng: Boolean = true,
    val ianIang: Boolean = false,
    val uanUang: Boolean = false,
    val dismissedPairs: Set<String> = emptySet()
) {
    val hasActiveRule: Boolean
        get() = enabled && (
            zhZ || chC || shS || nL || fH || rL ||
                anAng || enEng || inIng || ianIang || uanUang
            )

    val activePairCount: Int
        get() = if (!enabled) {
            0
        } else {
            listOf(zhZ, chC, shS, nL, fH, rL, anAng, enEng, inIng, ianIang, uanUang).count { it }
        }

    @Suppress("UNCHECKED_CAST")
    fun safeDismissedPairs(): Set<String> = (dismissedPairs as Set<String>?).orEmpty()

    fun normalized(): FuzzyPinyinConfig = copy(dismissedPairs = safeDismissedPairs())

    /**
     * Compares only the effective Rime `speller/algebra` rules (ignoring [dismissedPairs] and
     * inactive flag permutations when [hasActiveRule] is false on both sides).
     */
    fun hasSameEngineRules(other: FuzzyPinyinConfig): Boolean {
        if (!this.hasActiveRule && !other.hasActiveRule) return true
        return this.hasActiveRule == other.hasActiveRule &&
            zhZ == other.zhZ &&
            chC == other.chC &&
            shS == other.shS &&
            nL == other.nL &&
            fH == other.fH &&
            rL == other.rL &&
            anAng == other.anAng &&
            enEng == other.enEng &&
            inIng == other.inIng &&
            ianIang == other.ianIang &&
            uanUang == other.uanUang
    }

    fun isPairEnabled(pairId: String): Boolean {
        if (!enabled) return false
        return when (pairId) {
            "zh_z" -> zhZ
            "ch_c" -> chC
            "sh_s" -> shS
            "n_l" -> nL
            "f_h" -> fH
            "r_l" -> rL
            "an_ang" -> anAng
            "en_eng" -> enEng
            "in_ing" -> inIng
            "ian_iang" -> ianIang
            "uan_uang" -> uanUang
            else -> false
        }
    }

    fun withPairEnabled(pairId: String): FuzzyPinyinConfig {
        val base = if (enabled) {
            normalized()
        } else {
            FuzzyPinyinConfig(
                enabled = true,
                zhZ = false,
                chC = false,
                shS = false,
                nL = false,
                fH = false,
                rL = false,
                anAng = false,
                enEng = false,
                inIng = false,
                ianIang = false,
                uanUang = false,
                dismissedPairs = safeDismissedPairs()
            )
        }
        return when (pairId) {
            "zh_z" -> base.copy(enabled = true, zhZ = true)
            "ch_c" -> base.copy(enabled = true, chC = true)
            "sh_s" -> base.copy(enabled = true, shS = true)
            "n_l" -> base.copy(enabled = true, nL = true)
            "f_h" -> base.copy(enabled = true, fH = true)
            "r_l" -> base.copy(enabled = true, rL = true)
            "an_ang" -> base.copy(enabled = true, anAng = true)
            "en_eng" -> base.copy(enabled = true, enEng = true)
            "in_ing" -> base.copy(enabled = true, inIng = true)
            "ian_iang" -> base.copy(enabled = true, ianIang = true)
            "uan_uang" -> base.copy(enabled = true, uanUang = true)
            else -> normalized()
        }
    }

    fun withPairDismissed(pairId: String): FuzzyPinyinConfig {
        if (pairId.isBlank()) return normalized()
        return copy(dismissedPairs = safeDismissedPairs() + pairId)
    }
}

object T9LeftRailSymbols {
    const val MAX_SYMBOLS = 24
    const val MAX_TOKEN_LENGTH = 6

    val DEFAULT_T9_SYMBOLS: List<String> = listOf(
        "，", "。", "@", "/", "？", "！", "、", "：", "；", "……", "“”", "（）", "—"
    )

    val DEFAULT_NINE_GRID_SYMBOLS: List<String> = listOf(
        "+", "-", "×", "÷", ":", "¥", "@", "%", "#", "=", "(", ")", "/", "~"
    )

    val T9_PRESET_PALETTE: List<String> = listOf(
        "，", "。", "@", "/", "？", "！", "、", "：", "；", "……", "“”", "（）", "—",
        "《》", "【】", "「」", "‘’", "~", "·", "#", "%", "&", "+", "-", "=", "*",
        "$", "¥", ",", ".", "?", "!", ":", ";", "\"\"", "()", "[]"
    )

    val NINE_GRID_PRESET_PALETTE: List<String> = listOf(
        "+", "-", "×", "÷", ":", "¥", "@", "%", "#", "=", "(", ")", "/", "~",
        ".", ",", "*", "$", "€", "_", "—", "±", "<", ">", "[]", "（）", "()"
    )

    fun sanitizeList(raw: List<*>?, fallback: List<String> = DEFAULT_T9_SYMBOLS): List<String> {
        val cleaned = raw
            ?.mapNotNull { item ->
                val str = (item as? String) ?: return@mapNotNull null
                str.trim { it == ' ' || it == '\r' || it == '\n' || it == '\t' }
            }
            ?.filter { it.isNotEmpty() }
            ?.map { if (it.length > MAX_TOKEN_LENGTH) it.take(MAX_TOKEN_LENGTH) else it }
            ?.distinct()
            ?.take(MAX_SYMBOLS)
            .orEmpty()
        return cleaned.ifEmpty { fallback }
    }

    fun resolvePairedParts(symbol: String): Pair<String, String>? = when (symbol) {
        "“”" -> "“" to "”"
        "‘’" -> "‘" to "’"
        "（）" -> "（" to "）"
        "()" -> "(" to ")"
        "《》" -> "《" to "》"
        "【】" -> "【" to "】"
        "[]" -> "[" to "]"
        "{}" -> "{" to "}"
        "「」" -> "「" to "」"
        "『』" -> "『" to "』"
        "\"\"" -> "\"" to "\""
        "''" -> "'" to "'"
        "<>" -> "<" to ">"
        else -> null
    }
}
data class AppSettings(
    val pipelineMode: PipelineMode = PipelineMode.DUAL_STAGE,
    val sttConfig: SttConfig = SttConfig(),
    val llmConfig: LlmConfig = LlmConfig(),
    val multimodalConfig: MultimodalConfig = MultimodalConfig(),
    val offlineConfig: OfflineModelConfig = OfflineModelConfig(),
    val pendingOfflineRestore: PendingOfflineRestore? = null,
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val appLanguage: String = "system", // "system" | "en" | "zh-CN" | "zh-TW"
    val appAwareToneEnabled: Boolean = true,
    val selectedManualStyleId: String = "auto", // "auto" 表示开启应用感知自动匹配，否则固定某风格
    val hapticFeedback: Boolean = true,
    val hapticPreset: HapticPreset = HapticPreset.SYSTEM,
    val hapticStrength: Int = 38,
    val interactionSounds: Boolean = true,
    val keySoundVolume: Int = 50,
    val recentEmojis: List<String> = emptyList(),
    val emojiSkinTonePrefs: Map<String, String> = emptyMap(),
    val useSurroundingContext: Boolean = true,
    val autoLearnDictionary: Boolean = true,
    val flypyEnabled: Boolean = true,
    val flypyCommaPeriodQuickSelect: Boolean = false,
    val rememberLastKeyboardMode: Boolean = true,
    val lastKeyboardTab: String = "VOICE",
    val lastQwertyIsChinese: Boolean = true,
    val qwertyShowNumberRow: Boolean = false,
    val qwertyKeyPopupPreview: Boolean = true,
    /** Accessibility override: always render primary keycap legends even when a blank / homing-dots skin is active. */
    val forceShowKeyLegends: Boolean = false,
    val backspaceSwipeUpClearEnabled: Boolean = false,
    val clipboardEnabled: Boolean = true,
    val clipboardQuickPasteSuggestion: Boolean = true,
    val pauseMediaWhileRecording: Boolean = true,
    val whisperModeEnabled: Boolean = false,
    val equalEqualAskAiEnabled: Boolean = true,
    val keyboardHeightLevel: Int = 1, // -2..+2，默认 1 = 偏高 108%（对齐 KeyboardMetrics.DEFAULT_LEVEL）
    val keyboardHeightScale: Float = -1f, // 连续键区高度比例 0.85f..1.25f；< 0f 时自动回退 KeyboardMetrics.scaleForLevel(keyboardHeightLevel)
    val keyboardHeightMode: KeyboardHeightMode = KeyboardHeightMode.LIFT, // 统一底部垫高体系（0/8/16/24/32dp）
    val keyboardLiftLevel: Int = 0, // 垫高档位 0..4 → 0 / 8 / 16 / 24 / 32dp（仅兼容旧版迁移）
    val keyboardBottomLiftDp: Int = 36, // 底部垫高 0..64dp，默认 36dp（对齐 KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP）；< 0 表示未显式设置，自动从 keyboardHeightMode + keyboardLiftLevel 迁移至 0..64dp
    val candidateFontScale: CandidateFontScale = CandidateFontScale.STANDARD,
    val oneHandedMode: OneHandedMode = OneHandedMode.OFF,
    val t9LeftHandedMirror: Boolean = false,
    val languageKeyAlignment: com.typefree.ime.ime.LanguageKeyAlignment = com.typefree.ime.ime.LanguageKeyAlignment.LEFT_ALIGNED,
    val preferredQwertyNineGridNumberPad: Boolean = false,
    val autoPopNineGridOnNumericField: Boolean = true,
    val spaceLongPressAction: SpaceLongPressAction = SpaceLongPressAction.VOICE_HOLD,
    val liveWriteToEditor: Boolean = true, // 实时写入输入框（v3.0 默认开启）
    val inputScheme: InputScheme = if (com.typefree.ime.BuildConfig.USE_PRIVATE_DICT) InputScheme.FLYPY_TABLE else InputScheme.RIME_PINYIN, // 音形专享版或老用户升级默认 FLYPY_TABLE；标准版新装默认 RIME_PINYIN (真实 librime 1.17.0)
    val doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY, // 双拼子方案（默认小鹤双拼）
    val fuzzyPinyinConfig: FuzzyPinyinConfig = FuzzyPinyinConfig(), // 拼音/九键/6种双拼模糊音配置
    val pinyinTypoCorrectionEnabled: Boolean = true, // 26键全拼高频安全音节纠错开关（仅作用于 rime_ice）
    val pinyinTypoDisabledRuleIds: List<String>? = null, // 用户单独取消勾选的全拼纠偏规则 ID（空/null = 全部 28 条生效）
    val fixedCandidateOrder: Boolean? = null, // null = 按方案自动
    val englishPrefixVetoEnabled: Boolean = false,
    val codetableAutoEncodeEnabled: Boolean = false,
    val codetableFiveKeyBottomRow: Boolean = false,
    val xiaoheDirectCommandsEnabled: Boolean = true,
    val xiaoheReverseSplitEnabled: Boolean = true,
    val xiaoheNaturalContinuationEnabled: Boolean = true,
    val xiaoheNaturalContinuationLimit: Int = DEFAULT_NATURAL_CONTINUATION_LIMIT,
    val passiveCalculatorEnabled: Boolean = true,
    val englishModeWordSuggestionEnabled: Boolean = true,
    val englishAutoCap: Boolean = true,
    val englishAutoCorrect: Boolean = true,
    val phraseSuggestionL2Enabled: Boolean = true,
    val codetableTwoTierAutoPhraseEnabled: Boolean = false,
    val personalEnglishAutoLearnEnabled: Boolean = false,
    val leadingUppercaseTempEnglishEnabled: Boolean = true,
    val inlineSnippetCandidatesEnabled: Boolean = false,
    val customKeyGesturesJson: String = "",
    val customT9KeyGesturesJson: String = "",
    val keycapBadgeMode: KeycapBadgeMode = KeycapBadgeMode.SWIPE_UP,
    val predictionEnabled: Boolean = true,
    val aiCompletionEnabled: Boolean = false,
    val manualIncognitoMode: Boolean = false, // 手动无痕模式开关（开启后强制阻断个人词库/预测/剪贴板/历史音频）
    val inputStatsEnabled: Boolean = true, // 端侧纯数字表达统计开关（仅按日累计纯数字，0正文；无痕/密码框自动跳过）
    val onboardingCompleted: Boolean = false, // 首次安装 4 步引导完成标记（老版本升级自动置 true）
    val replyAttitudePresets: List<ReplyAttitudePreset> = DefaultPresets.defaultReplyAttitudes(),
    val providerVault: Map<String, ProviderCredential> = emptyMap(),
    val snippets: List<SnippetEntry> = DefaultPresets.defaultSnippets(),
    val historyRetention: HistoryRetention = HistoryRetention.FOREVER,
    val clipboardRetention: HistoryRetention = HistoryRetention.FOREVER,
    val bubbleEnabled: Boolean = false,
    val bubbleDockLeft: Boolean = false,
    val bubbleYRatio: Float = 0.48f,
    val translationTargets: List<String> = DefaultPresets.defaultTranslationTargets(),
    val activeTranslateTarget: String = "English (US)",
    val styles: List<ToneStyle> = DefaultPresets.defaultStyles(),
    val appRules: List<AppToneRule> = DefaultPresets.defaultAppRules(),
    val dictionary: List<DictionaryEntry> = DefaultPresets.defaultDictionary(),
    val clipboardHidePinnedInAll: Boolean = false,
    val flypyPeriodHoldTempShuangpin: Boolean = false,
    val traditionalModeOverride: String = "",
    val topBarLeftToolsCsv: String = TopBarToolIds.DEFAULT_LEFT_CSV,
    val topBarShowWritePill: Boolean = true,
    val topBarShowHideKeyboard: Boolean = true,
    val topBarShowAiTextLabels: Boolean = false,
    val clipboardBottomSymbols: List<String>? = null,
    val t9LeftRailSymbols: List<String>? = null,
    val nineGridLeftRailSymbols: List<String>? = null,
    /** Embed active typing preedit directly in host input box via `setComposingText` and hide keyboard floating capsule (auto-falls back on incompatible hosts). */
    val inlinePreeditEnabled: Boolean = false,
    /** Optional custom tap symbols for space-left (comma) and space-right (period) keys; blank = default `，/,` and `。/.`. */
    val qwertySpaceLeftCnSymbol: String = "",
    val qwertySpaceLeftEnSymbol: String = "",
    val qwertySpaceRightCnSymbol: String = "",
    val qwertySpaceRightEnSymbol: String = "",
    val aiActionPresets: List<com.typefree.core.ai.AiActionPreset> = com.typefree.core.ai.AiActionPresetCatalog.defaultPresets(),
    val microTypography: com.typefree.core.ai.MicroTypographyConfig = com.typefree.core.ai.MicroTypographyConfig()
) {
    @Suppress("USELESS_CAST")
    fun safeAiActionPresets(): List<com.typefree.core.ai.AiActionPreset> =
        com.typefree.core.ai.AiActionPresetCatalog.sanitizeList(
            ((aiActionPresets as Any?) as? List<*>)?.mapNotNull { it as? com.typefree.core.ai.AiActionPreset }
        )

    fun resolvedAiActionPresets(
        scope: com.typefree.core.ai.AiPresetScope,
        includeTranslationSlots: Boolean = (scope == com.typefree.core.ai.AiPresetScope.REWRITE || scope == com.typefree.core.ai.AiPresetScope.HELP_WRITE)
    ): List<com.typefree.core.ai.AiActionPreset> =
        com.typefree.core.ai.AiActionPresetCatalog.resolveEnabledPresets(
            presets = safeAiActionPresets(),
            scope = scope,
            translationTargets = translationTargets.ifEmpty { DefaultPresets.defaultTranslationTargets() },
            includeTranslationSlots = includeTranslationSlots
        )

    @Suppress("SENSELESS_COMPARISON")
    fun safeMicroTypography(): com.typefree.core.ai.MicroTypographyConfig =
        microTypography ?: com.typefree.core.ai.MicroTypographyConfig()
    @Suppress("SENSELESS_COMPARISON")
    fun resolvedSpaceLeftSymbol(isChinese: Boolean): String {
        val custom = (if (isChinese) qwertySpaceLeftCnSymbol else qwertySpaceLeftEnSymbol).orEmpty().trim().take(4)
        if (custom.isNotEmpty()) return custom
        return if (isChinese) "，" else ","
    }

    @Suppress("SENSELESS_COMPARISON")
    fun resolvedSpaceRightSymbol(isChinese: Boolean): String {
        val custom = (if (isChinese) qwertySpaceRightCnSymbol else qwertySpaceRightEnSymbol).orEmpty().trim().take(4)
        if (custom.isNotEmpty()) return custom
        return if (isChinese) "。" else "."
    }

    @Suppress("SENSELESS_COMPARISON")
    fun hasCustomSpaceAdjacentSymbols(): Boolean =
        !qwertySpaceLeftCnSymbol.isNullOrBlank() ||
            !qwertySpaceLeftEnSymbol.isNullOrBlank() ||
            !qwertySpaceRightCnSymbol.isNullOrBlank() ||
            !qwertySpaceRightEnSymbol.isNullOrBlank()
    @Suppress("USELESS_CAST")
    fun resolvedClipboardBottomSymbols(): List<String> =
        ClipboardBottomSymbols.sanitizeList((clipboardBottomSymbols as Any?) as? List<*>)
    @Suppress("USELESS_CAST")
    fun resolvedT9LeftRailSymbols(): List<String> =
        T9LeftRailSymbols.sanitizeList((t9LeftRailSymbols as Any?) as? List<*>, T9LeftRailSymbols.DEFAULT_T9_SYMBOLS)
    @Suppress("USELESS_CAST")
    fun resolvedNineGridLeftRailSymbols(): List<String> =
        T9LeftRailSymbols.sanitizeList((nineGridLeftRailSymbols as Any?) as? List<*>, T9LeftRailSymbols.DEFAULT_NINE_GRID_SYMBOLS)
    fun hasCustomT9LeftRailSymbols(): Boolean =
        t9LeftRailSymbols != null && resolvedT9LeftRailSymbols() != T9LeftRailSymbols.DEFAULT_T9_SYMBOLS
    fun hasCustomNineGridLeftRailSymbols(): Boolean =
        nineGridLeftRailSymbols != null && resolvedNineGridLeftRailSymbols() != T9LeftRailSymbols.DEFAULT_NINE_GRID_SYMBOLS

    @Suppress("USELESS_CAST")
    fun safePinyinTypoDisabledRuleIds(): List<String> =
        com.typefree.core.ime.enhancer.PinyinTypoCorrectionCatalog.normalizeRuleIds(
            ((pinyinTypoDisabledRuleIds as Any?) as? List<*>)
                ?.mapNotNull { it as? String }
                .orEmpty()
        )

    /**
     * Resolves stationary left-cluster tool IDs on the 34dp TopBar (up to [TopBarToolIds.MAX_LEFT_SLOTS]).
     * Defaults to `[clipboard]` so out-of-the-box layout matches classic TypeFree while allowing optional customization.
     */
    @Suppress("SENSELESS_COMPARISON")
    fun resolvedTopBarLeftTools(): List<String> {
        val raw = (topBarLeftToolsCsv ?: TopBarToolIds.DEFAULT_LEFT_CSV).trim()
        if (raw.isEmpty() || raw == TopBarToolIds.DEFAULT_LEFT_CSV) {
            return listOf(TopBarToolIds.CLIPBOARD)
        }
        if (raw == TopBarToolIds.NONE_LEFT_CSV) {
            return emptyList()
        }
        return raw.split(',')
            .map { it.trim() }
            .filter { it in TopBarToolIds.ALLOWED_LEFT_IDS }
            .distinct()
            .take(TopBarToolIds.MAX_LEFT_SLOTS)
    }

    fun isTopBarToolPinned(toolId: String): Boolean {
        return when (toolId) {
            TopBarToolIds.WRITE -> topBarShowWritePill
            TopBarToolIds.HIDE_KEYBOARD -> topBarShowHideKeyboard
            else -> toolId in resolvedTopBarLeftTools()
        }
    }

    fun withToggledTopBarTool(toolId: String): AppSettings {
        return when (toolId) {
            TopBarToolIds.WRITE -> copy(topBarShowWritePill = !topBarShowWritePill)
            TopBarToolIds.HIDE_KEYBOARD -> copy(topBarShowHideKeyboard = !topBarShowHideKeyboard)
            in TopBarToolIds.ALLOWED_LEFT_IDS -> {
                val curr = resolvedTopBarLeftTools()
                val next = if (toolId in curr) {
                    curr.filterNot { it == toolId }
                } else if (curr.size < TopBarToolIds.MAX_LEFT_SLOTS) {
                    curr + toolId
                } else {
                    curr
                }
                val encoded = when {
                    next == listOf(TopBarToolIds.CLIPBOARD) -> TopBarToolIds.DEFAULT_LEFT_CSV
                    next.isEmpty() -> TopBarToolIds.NONE_LEFT_CSV
                    else -> next.joinToString(",")
                }
                copy(topBarLeftToolsCsv = encoded)
            }
            else -> this
        }
    }

    fun withResetTopBarCustomization(): AppSettings = copy(
        topBarLeftToolsCsv = TopBarToolIds.DEFAULT_LEFT_CSV,
        topBarShowWritePill = true,
        topBarShowHideKeyboard = true,
        topBarShowAiTextLabels = false
    )
    /**
     * Resolves effective continuous portrait key-area height scale (`0.85f..1.25f`).
     * When [keyboardHeightScale] `< 0f` (or non-positive / non-finite), falls back cleanly to
     * [com.typefree.ime.ime.KeyboardMetrics.scaleForLevel] for full legacy compatibility.
     */
    fun resolvedHeightScale(): Float {
        return if (keyboardHeightScale.isFinite() && keyboardHeightScale > 0f) {
            com.typefree.ime.ime.KeyboardMetrics.clampHeightScale(keyboardHeightScale)
        } else {
            com.typefree.ime.ime.KeyboardMetrics.scaleForLevel(keyboardHeightLevel)
        }
    }

    /**
     * Resolves effective portrait bottom cushion (`0..64` dp).
     * When [keyboardBottomLiftDp] `< 0`, smoothly migrates from legacy [keyboardHeightMode] + [keyboardLiftLevel].
     */
    fun resolvedBottomLiftDp(): Int {
        val maxLift = com.typefree.ime.ime.KeyboardMetrics.MAX_BOTTOM_LIFT_DP
        return if (keyboardBottomLiftDp >= 0) {
            keyboardBottomLiftDp.coerceIn(0, maxLift)
        } else {
            val legacyDp = if (keyboardHeightMode == KeyboardHeightMode.LIFT) {
                keyboardLiftLevel.coerceIn(0, 4) * 8
            } else {
                0
            }
            legacyDp.coerceIn(0, maxLift)
        }
    }
}

object DefaultPresets {
    fun defaultTranslationTargets(): List<String> = listOf(
        "English (US)",
        "日本語",
        "简体中文",
        "Español",
        "Français",
        "한국어"
    )

    val allSupportedLanguages: List<String> = listOf(
        "English (US)",
        "English (UK)",
        "简体中文",
        "繁體中文",
        "日本語",
        "한국어",
        "Español",
        "Français",
        "Deutsch",
        "Português",
        "Русский",
        "Italiano",
        "العربية",
        "ไทย",
        "Tiếng Việt",
        "Bahasa Indonesia"
    )

    fun defaultStyles(): List<ToneStyle> = listOf(
        ToneStyle(
            id = "smart_default",
            name = "通用灵动",
            emoji = "✨",
            summary = "去口癖、识别口误自我纠正、智能标点与分点排版",
            promptInstruction = "保持说话人原本的语气与核心意图。清理所有无意义口头禅，自动修正中途改口的内容，补全自然准确的标点符号；若口述了多个并列事项（如第一、第二），自动整理为清晰易读的序号列表。",
            isBuiltIn = true
        ),
        ToneStyle(
            id = "casual_chat",
            name = "社交聊天",
            emoji = "💬",
            summary = "适合微信/QQ/小红书，自然松弛、口语亲切不过度书面化",
            promptInstruction = "当前处于即时社交聊天场景（如微信/QQ）。请保持自然、亲切、轻松的日常交流感，不要改写成生硬的公文体；去除啰嗦重复与口误，长句可适当按聊天习惯自然断句，句末不必每句都生硬加句号（保留问号、感叹号或自然停顿）。",
            isBuiltIn = true
        ),
        ToneStyle(
            id = "work_collab",
            name = "职场干练",
            emoji = "💼",
            summary = "适合飞书/钉钉/企微，重点清晰、专业得体、高效沟通",
            promptInstruction = "当前处于职场办公协作场景（如飞书/钉钉/企业微信）。请将口语整理得干练、清晰、专业且礼貌得体，突出结论与行动项；若包含多项任务或问题，自动使用简洁的数字序号分点呈现。",
            isBuiltIn = true
        ),
        ToneStyle(
            id = "formal_doc",
            name = "正式邮件",
            emoji = "📝",
            summary = "适合邮箱/文档/Notion，书面语严谨、结构规范",
            promptInstruction = "当前处于正式邮件或文档写作场景。请将口语转换为规范、得体、逻辑严密的书面语，修正口语化病句，使用完整规范的标点符号与段落结构。",
            isBuiltIn = true
        ),
        ToneStyle(
            id = "code_prompt",
            name = "编程与 Prompt",
            emoji = "💻",
            summary = "保留代码/API 技术术语大小写，整理为结构化开发表达",
            promptInstruction = "当前处于编程开发或向 AI Agent 下达指令的场景。请准确还原中英文技术术语的标准拼写与大小写（例如 API、JSON、TypeScript、React、Git、Kotlin、Prompt 等），在中英文之间保留规范空格，并将口述需求整理为逻辑清晰、无歧义的技术指令。",
            isBuiltIn = true
        ),
        ToneStyle(
            id = "translate_en",
            name = "直出地道英文",
            emoji = "🌐",
            summary = "说中文或中英夹杂，直接润色输出地道母语级英文",
            promptInstruction = "无论说话人使用中文、英文还是中英混杂表达，请识别其最终真实意图（自动剔除中途改口和口癖），直接输出自然、地道、符合母语习惯的英文文本，不要附带中文原文或解释。",
            isBuiltIn = true
        )
    )

    fun defaultAppRules(): List<AppToneRule> = listOf(
        // 社交聊天
        AppToneRule(packageName = "com.tencent.mm", appName = "微信", styleId = "casual_chat"),
        AppToneRule(packageName = "com.tencent.mobileqq", appName = "QQ", styleId = "casual_chat"),
        AppToneRule(packageName = "com.xingin.xhs", appName = "小红书", styleId = "casual_chat"),
        AppToneRule(packageName = "org.telegram.messenger", appName = "Telegram", styleId = "casual_chat"),
        AppToneRule(packageName = "com.whatsapp", appName = "WhatsApp", styleId = "casual_chat"),
        // 职场干练
        AppToneRule(packageName = "com.ss.android.lark", appName = "飞书", styleId = "work_collab"),
        AppToneRule(packageName = "com.larksuite.suite", appName = "Lark", styleId = "work_collab"),
        AppToneRule(packageName = "com.alibaba.android.rimet", appName = "钉钉", styleId = "work_collab"),
        AppToneRule(packageName = "com.tencent.wework", appName = "企业微信", styleId = "work_collab"),
        AppToneRule(packageName = "com.Slack", appName = "Slack", styleId = "work_collab"),
        // 正式邮件与文档
        AppToneRule(packageName = "com.google.android.gm", appName = "Gmail", styleId = "formal_doc"),
        AppToneRule(packageName = "com.microsoft.office.outlook", appName = "Outlook", styleId = "formal_doc"),
        AppToneRule(packageName = "com.tencent.androidqqmail", appName = "QQ 邮箱", styleId = "formal_doc"),
        AppToneRule(packageName = "com.netease.mobimail", appName = "网易邮箱", styleId = "formal_doc"),
        AppToneRule(packageName = "notion.id", appName = "Notion", styleId = "formal_doc"),
        AppToneRule(packageName = "cn.wps.moffice_eng", appName = "WPS Office", styleId = "formal_doc"),
        // 编程与 AI
        AppToneRule(packageName = "com.termux", appName = "Termux 终端", styleId = "code_prompt"),
        AppToneRule(packageName = "com.github.android", appName = "GitHub", styleId = "code_prompt"),
        AppToneRule(packageName = "com.openai.chatgpt", appName = "ChatGPT", styleId = "code_prompt"),
        AppToneRule(packageName = "com.anthropic.claude", appName = "Claude", styleId = "code_prompt")
    )

    fun defaultDictionary(): List<DictionaryEntry> = listOf(
        DictionaryEntry(
            term = "TypeFree",
            wrongVariants = "太普利斯, type less",
            note = "AI 语音输入产品名",
            source = DictionarySource.MANUAL
        ),
        DictionaryEntry(
            term = "DeepSeek",
            wrongVariants = "迪普西克, deep seek",
            note = "大模型名称",
            source = DictionarySource.MANUAL
        ),
        DictionaryEntry(
            term = "Claude Code",
            wrongVariants = "克劳德扣, claude code",
            note = "AI 编程工具",
            source = DictionarySource.MANUAL
        )
    )

    fun defaultSnippets(): List<SnippetEntry> = listOf(
        SnippetEntry(
            id = "builtin_reply_ack",
            title = "职场礼貌收到",
            voiceTriggers = "回复收到稍后处理,礼貌收到模板",
            flypyCode = "/sd",
            content = "收到，我先核对一下细节，稍后给您准确答复。",
            enabled = true
        ),
        SnippetEntry(
            id = "builtin_email_tpl",
            title = "常用邮箱 (示例)",
            voiceTriggers = "插入我的邮箱,发我的邮箱",
            flypyCode = "/yx",
            content = "your.name@example.com",
            enabled = false
        ),
        SnippetEntry(
            id = "builtin_addr_tpl",
            title = "收货地址 (示例)",
            voiceTriggers = "插入我的收货地址,发我的地址",
            flypyCode = "/dz",
            content = "请在此修改为您的常用收货地址与联系电话",
            enabled = false
        )
    )

    fun defaultReplyAttitudes(): List<ReplyAttitudePreset> = listOf(
        ReplyAttitudePreset(
            id = "reply_ok",
            label = "👌 行 / 好的",
            instruction = "结合聊天画面或<chat_context>中对方的最新话语，用自然简短、平辈日常的语气痛快答应（如“好”、“行，没问题”、“可以的”），不客套、不卑微"
        ),
        ReplyAttitudePreset(
            id = "reply_decline",
            label = "🙅 算了 / 婉拒",
            instruction = "结合聊天画面或<chat_context>中对方的最新话语，用自然得体、不卑不亢的语气直接拒绝或推掉，简短干脆，不要编造冗长借口或过度道歉"
        ),
        ReplyAttitudePreset(
            id = "reply_ask",
            label = "🤔 啥情况 / 追问",
            instruction = "结合聊天画面或<chat_context>中对方的最新消息或图片内容，用自然直接的日常口吻追问核心情况、具体细节或目前进展，简短接地气"
        ),
        ReplyAttitudePreset(
            id = "reply_humor",
            label = "😂 接梗 / 调侃",
            instruction = "结合聊天画面或<chat_context>中的群聊氛围，用轻松幽默、朋友闲聊的语气顺着对方的话接梗、调侃或有趣地附和一句，自然好玩、绝不说教"
        ),
        ReplyAttitudePreset(
            id = "reply_firm",
            label = "⚡ 硬气回怼 / 催办",
            instruction = "针对聊天画面或<chat_context>中对方的推诿、敷衍、不合理要求或维权场景（如催物业管家、催客服、群内据理力争），用态度鲜明、逻辑硬朗、不惯着的语气有理有据地回击或要求给出明确解决时间"
        ),
        ReplyAttitudePreset(
            id = "reply_pro",
            label = "💼 正式得体",
            instruction = "结合聊天画面或<chat_context>中对方的最新话语，用平等、专业、干脆利落的工作沟通语气回复重点与结论，不卑微、不废话"
        )
    )
}
