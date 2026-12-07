package com.typefree.ime.data

import com.typefree.ime.network.AiPipelineEngine
import com.typefree.ime.ui.screens.resolveModelDiscoveryEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderVaultInheritanceAndPipelineTest {

    private val engine = AiPipelineEngine()

    @Test
    fun updateProviderCredential_autoInitializesUnconfiguredLlmAndStt_acrossAllProviders() {
        // 1. SiliconFlow saved on fresh AppSettings -> auto-syncs both STT and LLM
        val withSiliconFlow = UnifiedProviderCatalog.updateProviderCredential(
            AppSettings(),
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_SILICONFLOW,
                apiKey = "sk-sf-init-001"
            )
        )
        assertEquals("siliconflow_llm", withSiliconFlow.llmConfig.presetId)
        assertEquals("https://api.siliconflow.cn/v1", withSiliconFlow.llmConfig.baseUrl)
        assertEquals("sk-sf-init-001", withSiliconFlow.llmConfig.apiKey)
        assertEquals("Qwen/Qwen2.5-7B-Instruct", withSiliconFlow.llmConfig.model)
        assertEquals("siliconflow", withSiliconFlow.sttConfig.presetId)
        assertEquals("sk-sf-init-001", withSiliconFlow.sttConfig.apiKey)

        // 2. Adding a second provider (Aliyun) later must NOT overwrite already-configured SiliconFlow slots
        val thenAliyun = UnifiedProviderCatalog.updateProviderCredential(
            withSiliconFlow,
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_ALIYUN,
                apiKey = "sk-ali-second-002"
            )
        )
        assertEquals("siliconflow_llm", thenAliyun.llmConfig.presetId)
        assertEquals("sk-sf-init-001", thenAliyun.llmConfig.apiKey)
        assertEquals("siliconflow", thenAliyun.sttConfig.presetId)
        assertEquals("sk-sf-init-001", thenAliyun.sttConfig.apiKey)
        assertEquals("sk-ali-second-002", thenAliyun.providerVault[UnifiedProviderCatalog.ID_ALIYUN]?.apiKey)

        // 3. Aliyun saved on fresh AppSettings -> auto-syncs Aliyun Bailian LLM + DashScope WS STT
        val withAliyun = UnifiedProviderCatalog.updateProviderCredential(
            AppSettings(),
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_ALIYUN,
                apiKey = "sk-ali-fresh-003"
            )
        )
        assertEquals("aliyun_bailian", withAliyun.llmConfig.presetId)
        assertEquals("https://dashscope.aliyuncs.com/compatible-mode/v1", withAliyun.llmConfig.baseUrl)
        assertEquals("sk-ali-fresh-003", withAliyun.llmConfig.apiKey)
        assertEquals("qwen-turbo-latest", withAliyun.llmConfig.model)
        assertEquals("aliyun_asr_ws", withAliyun.sttConfig.presetId)
        assertEquals(SttProtocol.ALIYUN_DASHSCOPE_WS, withAliyun.sttConfig.protocol)
        assertEquals("sk-ali-fresh-003", withAliyun.sttConfig.apiKey)

        // 4. Volcengine saved on fresh AppSettings -> auto-syncs Doubao Ark LLM + SAUC WS STT
        val withVolc = UnifiedProviderCatalog.updateProviderCredential(
            AppSettings(),
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_VOLCENGINE,
                apiKey = "ark-volc-004",
                sttApiKey = "speech-volc-004",
                appId = "99887766"
            )
        )
        assertEquals("doubao", withVolc.llmConfig.presetId)
        assertEquals("https://ark.cn-beijing.volces.com/api/v3", withVolc.llmConfig.baseUrl)
        assertEquals("ark-volc-004", withVolc.llmConfig.apiKey)
        assertEquals("doubao-seed-2-1-lite-260915", withVolc.llmConfig.model)
        assertEquals("volcengine_sauc_ws", withVolc.sttConfig.presetId)
        assertEquals(SttProtocol.VOLCENGINE_SAUC_WS, withVolc.sttConfig.protocol)
        assertEquals("speech-volc-004", withVolc.sttConfig.apiKey)
        assertEquals("99887766", withVolc.sttConfig.appId)

        // 5. Custom gateway saved on fresh AppSettings -> auto-syncs customBaseUrl & apiKey
        val withCustom = UnifiedProviderCatalog.updateProviderCredential(
            AppSettings(),
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_CUSTOM,
                apiKey = "sk-custom-005",
                customBaseUrl = "https://gw.example.com/v1"
            )
        )
        assertEquals("openai_llm", withCustom.llmConfig.presetId)
        assertEquals("https://gw.example.com/v1", withCustom.llmConfig.baseUrl)
        assertEquals("sk-custom-005", withCustom.llmConfig.apiKey)
        assertEquals("custom_stt", withCustom.sttConfig.presetId)
        assertEquals("https://gw.example.com/v1", withCustom.sttConfig.baseUrl)
        assertEquals("sk-custom-005", withCustom.sttConfig.apiKey)

        // 6. DeepSeek saved on fresh AppSettings -> auto-syncs DeepSeek LLM & ASR
        val withDeepSeek = UnifiedProviderCatalog.updateProviderCredential(
            AppSettings(),
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_DEEPSEEK,
                apiKey = "sk-ds-006"
            )
        )
        assertEquals("deepseek", withDeepSeek.llmConfig.presetId)
        assertEquals("https://api.deepseek.com/v1", withDeepSeek.llmConfig.baseUrl)
        assertEquals("sk-ds-006", withDeepSeek.llmConfig.apiKey)
        assertEquals("deepseek_asr", withDeepSeek.sttConfig.presetId)
        assertEquals("https://api.deepseek.com/v1/tools/asr", withDeepSeek.sttConfig.baseUrl)
        assertEquals("sk-ds-006", withDeepSeek.sttConfig.apiKey)
    }

    @Test
    fun updateProviderCredential_doesNotOverwriteExplicitLocalOfflineOrOllamaPresets() {
        val withLocalSlmPreset = AppSettings(
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "local_offline_slm",
                baseUrl = "",
                apiKey = "",
                model = "slm_qwen3_5_0_8b"
            )
        )
        val afterCloudKey = UnifiedProviderCatalog.updateProviderCredential(
            withLocalSlmPreset,
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_ALIYUN,
                apiKey = "sk-ali-should-not-overwrite-local"
            )
        )
        assertEquals("local_offline_slm", afterCloudKey.llmConfig.presetId)
        assertEquals("slm_qwen3_5_0_8b", afterCloudKey.llmConfig.model)
        assertEquals("", afterCloudKey.llmConfig.apiKey)

        val withOllama = AppSettings(
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "ollama",
                baseUrl = "http://192.168.1.50:11434/v1",
                apiKey = "",
                model = "qwen2.5:7b"
            )
        )
        val afterDeepSeekKey = UnifiedProviderCatalog.updateProviderCredential(
            withOllama,
            ProviderCredential(
                providerId = UnifiedProviderCatalog.ID_DEEPSEEK,
                apiKey = "sk-ds-should-not-overwrite-ollama"
            )
        )
        assertEquals("ollama", afterDeepSeekKey.llmConfig.presetId)
        assertEquals("http://192.168.1.50:11434/v1", afterDeepSeekKey.llmConfig.baseUrl)
        assertEquals("", afterDeepSeekKey.llmConfig.apiKey)
    }

    @Test
    fun resolveEffectiveLlmConfig_inheritsFromVaultWithoutSlotOverride_forAllProviders() {
        // 1. SiliconFlow: slot apiKey blank, vault has SiliconFlow key -> same-provider inherit
        val sfSettings = AppSettings(
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "siliconflow_llm",
                baseUrl = "https://api.siliconflow.cn/v1",
                apiKey = "",
                model = "Qwen/Qwen3-8B"
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_SILICONFLOW to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_SILICONFLOW,
                    apiKey = "sk-sf-vault"
                )
            )
        )
        val effSf = engine.resolveEffectiveLlmConfig(sfSettings)
        assertEquals("sk-sf-vault", effSf.apiKey)
        assertEquals("https://api.siliconflow.cn/v1", effSf.baseUrl)
        assertEquals("Qwen/Qwen3-8B", effSf.model)

        // 2. Aliyun: slot left at unconfigured openai_llm default, vault has Aliyun key -> cross-slot vault fallback
        val aliSettings = AppSettings(
            sttConfig = SttConfig(
                presetId = "aliyun_asr_ws",
                protocol = SttProtocol.ALIYUN_DASHSCOPE_WS,
                baseUrl = "wss://dashscope.aliyuncs.com/api-ws/v1/inference",
                apiKey = "sk-ali-vault",
                model = "paraformer-realtime-v2"
            ),
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "openai_llm",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                model = "gpt-4o-mini"
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_ALIYUN to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_ALIYUN,
                    apiKey = "sk-ali-vault"
                )
            )
        )
        val effAli = engine.resolveEffectiveLlmConfig(aliSettings)
        assertEquals("aliyun_bailian", effAli.presetId)
        assertEquals("https://dashscope.aliyuncs.com/compatible-mode/v1", effAli.baseUrl)
        assertEquals("sk-ali-vault", effAli.apiKey)
        assertEquals("qwen-turbo-latest", effAli.model)

        // 3. Volcengine: slot apiKey blank -> prefers apiKey, falls back to sttApiKey if apiKey blank
        val volcSettings = AppSettings(
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "doubao",
                baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
                apiKey = "",
                model = "doubao-seed-2-1-lite-260915"
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_VOLCENGINE to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_VOLCENGINE,
                    apiKey = "",
                    sttApiKey = "volc-speech-fallback"
                )
            )
        )
        val effVolc = engine.resolveEffectiveLlmConfig(volcSettings)
        assertEquals("volc-speech-fallback", effVolc.apiKey)
        assertEquals("https://ark.cn-beijing.volces.com/api/v3", effVolc.baseUrl)

        // 4. Custom gateway: slot left at default openai_llm baseUrl, vault has customBaseUrl + apiKey
        val customSettings = AppSettings(
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "openai_llm",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                model = "gpt-4o-mini"
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_CUSTOM to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_CUSTOM,
                    apiKey = "sk-custom-gw",
                    customBaseUrl = "https://my-newapi.example.com/v1"
                )
            )
        )
        val effCustom = engine.resolveEffectiveLlmConfig(customSettings)
        assertEquals("sk-custom-gw", effCustom.apiKey)
        assertEquals("https://my-newapi.example.com/v1", effCustom.baseUrl)

        // 5. DeepSeek: slot apiKey blank, vault has customBaseUrl with /tools/asr suffix -> strips suffix cleanly
        val dsSettings = AppSettings(
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "deepseek",
                baseUrl = "",
                apiKey = "",
                model = ""
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_DEEPSEEK to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_DEEPSEEK,
                    apiKey = "sk-ds-vault",
                    customBaseUrl = "https://proxy.example.com/deepseek/v1/tools/asr"
                )
            )
        )
        val effDs = engine.resolveEffectiveLlmConfig(dsSettings)
        assertEquals("sk-ds-vault", effDs.apiKey)
        assertEquals("https://proxy.example.com/deepseek/v1", effDs.baseUrl)
        assertEquals("deepseek-chat", effDs.model)
    }

    @Test
    fun resolveEffectiveSttConfig_andDiscoveryEndpoints_inheritVaultCredentialsCleanly() {
        // 1. Volcengine STT blank key -> inherits sttApiKey + appId from vault, discovery uses Ark HTTP endpoint
        val volcSttSettings = AppSettings(
            sttConfig = SttConfig(
                presetId = "volcengine_sauc_ws",
                protocol = SttProtocol.VOLCENGINE_SAUC_WS,
                baseUrl = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async",
                apiKey = "",
                appId = "",
                model = "bigmodel"
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_VOLCENGINE to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_VOLCENGINE,
                    apiKey = "ark-volc-key",
                    sttApiKey = "volc-stt-token",
                    appId = "123456"
                )
            )
        )
        val effVolcStt = engine.resolveEffectiveSttConfig(volcSttSettings)
        assertEquals("volc-stt-token", effVolcStt.apiKey)
        assertEquals("123456", effVolcStt.appId)

        val (sttDiscUrl, sttDiscKey, _) = resolveModelDiscoveryEndpoint(
            slot = ModelCapabilitySlot.STT,
            settings = volcSttSettings,
            aiEngine = engine
        )
        assertEquals("https://ark.cn-beijing.volces.com/api/v3", sttDiscUrl)
        assertEquals("ark-volc-key", sttDiscKey)

        // 2. DeepSeek ASR /tools/asr -> discovery strips /tools/asr and inherits vault key
        val dsSttSettings = AppSettings(
            sttConfig = SttConfig(
                presetId = "deepseek_asr",
                protocol = SttProtocol.OPENAI_HTTP,
                baseUrl = "https://api.deepseek.com/v1/tools/asr",
                apiKey = "",
                model = "deepseek-asr"
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_DEEPSEEK to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_DEEPSEEK,
                    apiKey = "sk-ds-discovery"
                )
            )
        )
        val (dsSttUrl, dsSttKey, _) = resolveModelDiscoveryEndpoint(
            slot = ModelCapabilitySlot.STT,
            settings = dsSttSettings,
            aiEngine = engine
        )
        assertEquals("https://api.deepseek.com/v1", dsSttUrl)
        assertEquals("sk-ds-discovery", dsSttKey)

        // 3. LLM & Multimodal discovery when slot apiKey blank and only SiliconFlow key is in vault
        val sfOnlyVault = AppSettings(
            llmConfig = LlmConfig(
                enabled = true,
                presetId = "openai_llm",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                model = "gpt-4o-mini"
            ),
            multimodalConfig = MultimodalConfig(
                presetId = "gemini",
                protocol = MultimodalProtocol.GEMINI_NATIVE,
                baseUrl = "https://generativelanguage.googleapis.com/v1beta",
                apiKey = "",
                model = "gemini-3.5-flash-lite"
            ),
            providerVault = mapOf(
                UnifiedProviderCatalog.ID_SILICONFLOW to ProviderCredential(
                    providerId = UnifiedProviderCatalog.ID_SILICONFLOW,
                    apiKey = "sk-sf-discovery"
                )
            )
        )
        val (llmUrl, llmKey, _) = resolveModelDiscoveryEndpoint(
            slot = ModelCapabilitySlot.LLM,
            settings = sfOnlyVault,
            aiEngine = engine
        )
        assertEquals("https://api.siliconflow.cn/v1", llmUrl)
        assertEquals("sk-sf-discovery", llmKey)

        val (mmUrl, mmKey, mmProto) = resolveModelDiscoveryEndpoint(
            slot = ModelCapabilitySlot.MULTIMODAL,
            settings = sfOnlyVault,
            aiEngine = engine
        )
        assertEquals("https://api.siliconflow.cn/v1", mmUrl)
        assertEquals("sk-sf-discovery", mmKey)
        assertEquals(MultimodalProtocol.OPENAI_AUDIO_CHAT, mmProto)

        // 4. OfflineRouteBridge also reports hasCloudLlm = true in DUAL_STAGE when only vault has SiliconFlow key
        val cloudAvail = OfflineRouteBridge.projectCloudAvailability(sfOnlyVault)
        assertTrue(cloudAvail.hasCloudLlm)
    }
}
