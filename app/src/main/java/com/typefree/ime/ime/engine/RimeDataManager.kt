package com.typefree.ime.ime.engine

import android.content.Context
import com.typefree.core.ime.enhancer.BriefPrefixIndex
import com.typefree.core.ime.enhancer.CodetableAutoEncoder
import com.typefree.core.ime.enhancer.CommandScope
import com.typefree.core.ime.enhancer.ContextTriggerDictManager
import com.typefree.core.ime.enhancer.DdcmdCompatibilityParser
import com.typefree.core.ime.enhancer.DdcmdParseResult
import com.typefree.core.ime.enhancer.OpenWordFrequencyTable
import com.typefree.core.ime.enhancer.DirectCommandEngine
import com.typefree.core.ime.enhancer.PangWorkspaceApplyReport
import com.typefree.core.ime.enhancer.RimeCodeProber
import com.typefree.core.ime.enhancer.ShadowDictManager
import com.typefree.core.ime.enhancer.UserDirectCommandRegistry
import com.typefree.core.ime.importer.CustomUserPhraseFileEditor
import com.typefree.core.ime.importer.ImportMode
import com.typefree.core.ime.importer.SchemaImportResult
import com.typefree.core.ime.importer.SchemaPackageImporter
import com.typefree.core.ime.importer.SubDictToggleManager
import com.typefree.core.ime.overlay.SymbolTrie
import com.typefree.core.ime.profile.SchemaInspector
import com.typefree.core.ime.profile.SchemaProfile
import com.typefree.core.ime.profile.TypeFreeTomlParser
import com.typefree.ime.BuildConfig
import com.typefree.ime.data.DoublePinyinLayout
import com.typefree.ime.data.FuzzyPinyinConfig
import com.typefree.ime.data.InputScheme
import com.typefree.ime.diagnostics.ImeDiagnosticLogger
import com.typefree.rime.RimeBridge
import com.typefree.rime.RimeSessionClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class GrammarModelPreset(
    val id: String,
    val displayName: String,
    val sizeLabel: String,
    val subtitle: String,
    val url: String,
    val expectedBytes: Long,
    val minExpectedBytes: Long = 0L,
    val mirrorUrls: List<String> = emptyList()
)

sealed interface RimeDeploymentState {
    data object Idle : RimeDeploymentState

    data class Deploying(
        val progress: Float,
        val message: String,
        val taskId: String? = null
    ) : RimeDeploymentState

    data class Ready(
        val wordCount: Int,
        val hasFullRimeIce: Boolean,
        val activeSchemaId: String,
        val customSchemaName: String? = null,
        val deployDurationMs: Long = 0L,
        val hasExtRimeIce: Boolean = false,
        val hasTencentRimeIce: Boolean = false,
        val activeGrammarModelId: String? = null,
        val hasBigCharset41448: Boolean = false
    ) : RimeDeploymentState

    data class Error(
        val message: String,
        val taskId: String? = null
    ) : RimeDeploymentState
}

/**
 * Manages `filesDir/rime/shared` and `filesDir/rime/user`, background `librime` deployment,
 * SHA-256-verified on-demand `rime-ice` full lexicon downloading, and `.zip` Rime schema importing.
 */
class RimeDataManager(
    val sharedDir: File,
    val userDir: File,
    val rimeBridge: RimeSessionClient = RimeBridge(),
    private val appContext: Context? = null
) {
    constructor(context: Context, rimeBridge: RimeSessionClient = RimeBridge()) : this(
        sharedDir = File(context.filesDir, "rime/shared"),
        userDir = File(context.filesDir, "rime/user"),
        rimeBridge = rimeBridge,
        appContext = context.applicationContext
    )

    private val _deploymentState = MutableStateFlow<RimeDeploymentState>(RimeDeploymentState.Idle)
    val deploymentState: StateFlow<RimeDeploymentState> = _deploymentState.asStateFlow()

    private val _metadataVersion = MutableStateFlow(0L)
    val metadataVersion: StateFlow<Long> = _metadataVersion.asStateFlow()

    data class CustomSchemaUiSnapshot(
        val hasCustomImported: Boolean = false,
        val hasXiaoheInstalled: Boolean = false,
        val installedSchemas: List<InstalledCustomSchema> = emptyList(),
        val activeCustomSchemaId: String = "",
        val customSchemaName: String? = null
    )

    private val _customSchemaSnapshot = MutableStateFlow(CustomSchemaUiSnapshot())
    val customSchemaSnapshot: StateFlow<CustomSchemaUiSnapshot> = _customSchemaSnapshot.asStateFlow()

    fun refreshCustomSchemaSnapshotSync(): CustomSchemaUiSnapshot {
        val snap = CustomSchemaUiSnapshot(
            hasCustomImported = hasCustomSchemaImported(),
            hasXiaoheInstalled = hasXiaoheSchemaInstalled(),
            installedSchemas = listInstalledCustomSchemas(),
            activeCustomSchemaId = resolveCustomSchemaId(),
            customSchemaName = readCustomSchemaName()
        )
        _customSchemaSnapshot.value = snap
        return snap
    }

    private val backgroundReloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var activeSchemaProfile: SchemaProfile = if (BuildConfig.IS_XIAOHE_FLAVOR) {
        SchemaProfile.defaultXiaoheFlypy()
    } else {
        SchemaProfile.defaultSentencePinyin()
    }
        private set

    @Volatile
    var activeBriefIndex: BriefPrefixIndex = BriefPrefixIndex.empty()
        private set

    @Volatile
    var activeSymbolTrie: SymbolTrie = SymbolTrie.defaultXiaohe()
        private set

    private val deployLock = Any()

    @Volatile
    var activeReverseLookupMap: Map<String, List<String>> = emptyMap()
        private set

    @Volatile
    var activeLiveWordFrequencyLookup: ((String) -> Int)? = null
        private set

    @Volatile
    private var cachedOpenWordFrequencyMap: Map<String, Int>? = null

    @Volatile
    var currentFuzzyPinyinConfig: FuzzyPinyinConfig = FuzzyPinyinConfig()
        private set

    @Volatile
    var currentPinyinTypoCorrectionEnabled: Boolean = true
        private set

    @Volatile
    var currentPinyinTypoDisabledRuleIds: List<String> = emptyList()
        private set

    fun setFuzzyPinyinConfigOnly(config: FuzzyPinyinConfig) {
        currentFuzzyPinyinConfig = config
    }

    fun setPinyinTypoCorrectionEnabledOnly(
        enabled: Boolean,
        disabledRuleIds: Collection<String> = currentPinyinTypoDisabledRuleIds
    ) {
        currentPinyinTypoCorrectionEnabled = enabled
        currentPinyinTypoDisabledRuleIds = com.typefree.core.ime.enhancer.PinyinTypoCorrectionCatalog.normalizeRuleIds(disabledRuleIds)
    }

    private fun getOrLoadOpenWordFrequencyMap(): Map<String, Int> {
        cachedOpenWordFrequencyMap?.let { return it }
        val loaded = OpenWordFrequencyTable.loadFromRimeDictFiles(
            listOf(
                File(sharedDir, BASE_DICT_RELATIVE_PATH),
                File(sharedDir, CHAR_DICT_RELATIVE_PATH)
            )
        )
        if (loaded.isNotEmpty()) {
            cachedOpenWordFrequencyMap = loaded
        }
        return loaded
    }

    @Volatile
    private var hasOperationalNativeEngine: Boolean = false

    val isReady: Boolean
        get() = hasOperationalNativeEngine || rimeBridge.isDeployed || _deploymentState.value is RimeDeploymentState.Ready

    /**
     * Guarantees that if an optional online dictionary/grammar download fails before or during a
     * session, the bundled built-in `rime_ice` + `t9` dictionary inside the APK remains deployed
     * and ready so 9-key T9 and Pinyin input never become inoperable, while preserving the current
     * [deploymentState] error banner for Settings UI feedback.
     */
    private fun ensureBuiltInFallbackEngineOperational() {
        if (hasOperationalNativeEngine || rimeBridge.isDeployed) return
        val preservedState = _deploymentState.value
        runCatching {
            synchronized(deployLock) {
                if (hasOperationalNativeEngine || rimeBridge.isDeployed) return@synchronized
                sharedDir.mkdirs()
                userDir.mkdirs()
                extractBuiltInAssetsIfNeeded(forceOverwrite = false)
                ensurePrecompiledXiaoheBinariesPresent()
                syncRimeIceDictYaml()
                syncGrammarPatches(installedGrammarModelId())
                val fallbackSchema = rimeBridge.activeSchemaId.ifBlank { "rime_ice" }
                ensureDefaultCustomYaml(sharedDir, primarySchemaId = fallbackSchema)
                rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
                val ok = rimeBridge.deploy(fallbackSchema)
                refreshEnhancedMetadataFromDir(sharedDir, fallbackSchema)
                if (ok || !rimeBridge.isNativeLoaded) {
                    hasOperationalNativeEngine = true
                }
            }
        }
        if (preservedState is RimeDeploymentState.Error) {
            _deploymentState.value = preservedState
        }
    }

    fun hasFullRimeIceDictionary(): Boolean {
        val marker = File(sharedDir, FULL_DICT_MARKER_FILENAME)
        val baseDict = File(sharedDir, BASE_DICT_RELATIVE_PATH)
        return marker.exists() || (baseDict.exists() && baseDict.length() > 12_000_000L)
    }

    fun hasExtRimeIceDictionary(): Boolean {
        val extDict = File(sharedDir, EXT_DICT_RELATIVE_PATH)
        return extDict.isFile && extDict.length() > 500_000L
    }

    fun hasTencentRimeIceDictionary(): Boolean {
        val tencentDict = File(sharedDir, TENCENT_DICT_RELATIVE_PATH)
        return tencentDict.isFile && tencentDict.length() > 1_000_000L
    }

    fun hasBigCharset41448Dictionary(): Boolean {
        val bigCharset = File(sharedDir, BIG_CHARSET_41448_RELATIVE_PATH)
        return bigCharset.isFile && bigCharset.length() > 0L
    }

    fun installedGrammarModelId(): String? {
        if (!sharedDir.isDirectory) return null
        val gramFile = sharedDir.listFiles().orEmpty()
            .filter {
                it.isFile &&
                    it.name.endsWith(".gram") &&
                    it.name != BUILTIN_GRAMMAR_FILENAME &&
                    it.length() > 0L
            }
            .sortedByDescending { it.lastModified() }
            .firstOrNull()
        return gramFile?.name?.removeSuffix(".gram")
    }

    private fun buildReadyState(
        wordCount: Int,
        deployDurationMs: Long,
        customSchemaName: String? = readCustomSchemaName(),
        activeSchemaIdOverride: String? = null
    ): RimeDeploymentState.Ready {
        hasOperationalNativeEngine = true
        refreshCustomSchemaSnapshotSync()
        val resolvedSchema = activeSchemaIdOverride?.takeIf { it.isNotBlank() }
            ?: rimeBridge.activeSchemaId
        return RimeDeploymentState.Ready(
            wordCount = wordCount,
            hasFullRimeIce = hasFullRimeIceDictionary(),
            activeSchemaId = resolvedSchema,
            customSchemaName = customSchemaName,
            deployDurationMs = deployDurationMs,
            hasExtRimeIce = hasExtRimeIceDictionary(),
            hasTencentRimeIce = hasTencentRimeIceDictionary(),
            activeGrammarModelId = installedGrammarModelId(),
            hasBigCharset41448 = hasBigCharset41448Dictionary()
        )
    }

    /**
     * Reconciles UI-observed [deploymentState] if the underlying native Rime engine is already
     * deployed/operational (e.g. via `activateEnhancedSchemeSync` or `ensureBuiltInSchemaDeployedSync`)
     * while [_deploymentState] was still sitting at initial [RimeDeploymentState.Idle].
     */
    fun syncDeploymentStateIfOperational() {
        if (_deploymentState.value is RimeDeploymentState.Idle &&
            (hasOperationalNativeEngine || rimeBridge.isDeployed)
        ) {
            _deploymentState.value = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = 1L
            )
        }
    }

    private fun writeTextIfChanged(target: File, content: String): Boolean {
        val existing = if (target.isFile) {
            runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
        } else {
            null
        }
        if (existing == content) return false
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        return true
    }

    private fun canFastSelectCompiledSchema(schemaId: String): Boolean {
        if (schemaId.isBlank()) return false
        val userBuild = File(userDir, "build")
        val compiledDefault = File(userBuild, "default.yaml")
        val compiledSchema = File(userBuild, "$schemaId.schema.yaml")
        if (!compiledDefault.isFile || compiledDefault.length() == 0L) return false
        if (!compiledSchema.isFile || compiledSchema.length() == 0L) return false

        val compiledDefaultMtime = compiledDefault.lastModified()
        val sharedDefaultCustom = File(sharedDir, "default.custom.yaml")
        if (sharedDefaultCustom.isFile && sharedDefaultCustom.lastModified() > compiledDefaultMtime) return false
        val userDefaultCustom = File(userDir, "default.custom.yaml")
        if (userDefaultCustom.isFile && userDefaultCustom.lastModified() > compiledDefaultMtime) return false

        val compiledSchemaMtime = compiledSchema.lastModified()
        val sourceSchema = File(sharedDir, "$schemaId.schema.yaml")
        if (sourceSchema.isFile && sourceSchema.lastModified() > compiledSchemaMtime) return false
        val sharedCustom = File(sharedDir, "$schemaId.custom.yaml")
        if (sharedCustom.isFile && sharedCustom.lastModified() > compiledSchemaMtime) return false
        val userCustom = File(userDir, "$schemaId.custom.yaml")
        if (userCustom.isFile && userCustom.lastModified() > compiledSchemaMtime) return false

        val isBuiltinPinyinFamily = schemaId == "rime_ice" || schemaId == "t9" || schemaId in DoublePinyinLayout.ALL_SCHEMA_IDS
        if (isBuiltinPinyinFamily) {
            val tableBin = File(userBuild, "rime_ice.table.bin")
            val prismBin = File(userBuild, "$schemaId.prism.bin")
            if (!tableBin.isFile || tableBin.length() == 0L) return false
            if (!prismBin.isFile || prismBin.length() == 0L) return false
            val tableMtime = tableBin.lastModified()
            val rootDict = File(sharedDir, "rime_ice.dict.yaml")
            if (rootDict.isFile && rootDict.lastModified() > tableMtime) return false
            val cnDicts = File(sharedDir, "cn_dicts")
            if (cnDicts.isDirectory) {
                val newerDict = cnDicts.listFiles().orEmpty().any { f ->
                    f.isFile && f.name.endsWith(".dict.yaml") && f.lastModified() > tableMtime
                }
                if (newerDict) return false
            }
            return true
        }

        val sharedBuild = File(sharedDir, "build")
        val tableBin = File(userBuild, "$schemaId.table.bin").takeIf { it.isFile && it.length() > 0L }
            ?: File(sharedBuild, "$schemaId.table.bin").takeIf { it.isFile && it.length() > 0L }
            ?: return false
        val prismBin = File(userBuild, "$schemaId.prism.bin").takeIf { it.isFile && it.length() > 0L }
            ?: File(sharedBuild, "$schemaId.prism.bin").takeIf { it.isFile && it.length() > 0L }
            ?: return false
        val sourceDict = File(sharedDir, "$schemaId.dict.yaml")
        if (sourceDict.isFile && sourceDict.lastModified() > tableBin.lastModified()) return false
        return true
    }

    fun hasCustomSchemaImported(): Boolean {
        val meta = File(sharedDir, CUSTOM_SCHEMA_META_FILENAME)
        return meta.exists() && meta.length() > 0L
    }

    fun hasXiaoheSchemaInstalled(): Boolean = File(sharedDir, "flypy.schema.yaml").exists()

    fun resolveCustomSchemaId(): String {
        val idFile = File(sharedDir, CUSTOM_SCHEMA_ID_FILENAME)
        if (idFile.exists()) {
            val saved = runCatching { idFile.readText(Charsets.UTF_8).trim() }.getOrNull()
            if (!saved.isNullOrBlank()) return saved
        }
        val builtinSchemas = buildSet {
            add("rime_ice.schema.yaml")
            add("t9.schema.yaml")
            add("flypy.schema.yaml")
            addAll(DoublePinyinLayout.ALL_SCHEMA_FILES)
        }
        val customSchemaFile = sharedDir.listFiles().orEmpty()
            .filter {
                it.isFile &&
                    it.name.endsWith(".schema.yaml") &&
                    it.name !in builtinSchemas &&
                    !it.name.endsWith("dz.schema.yaml")
            }
            .sortedBy { it.name }
            .firstOrNull()
        if (customSchemaFile != null) {
            val parsedId = parseSchemaMetadata(customSchemaFile).first
            if (!parsedId.isNullOrBlank()) return parsedId
        }
        val activeId = activeSchemaProfile.schemaId
        if (activeId.isNotBlank() &&
            activeId != "rime_ice" &&
            activeId != "t9" &&
            activeId !in DoublePinyinLayout.ALL_SCHEMA_IDS
        ) {
            return activeId
        }
        return if (hasXiaoheSchemaInstalled()) "flypy" else "custom"
    }

    fun isSchemeHandledByEnhancedEngine(scheme: InputScheme): Boolean {
        return when (scheme) {
            InputScheme.FLYPY_TABLE -> hasXiaoheSchemaInstalled()
            InputScheme.RIME_CUSTOM -> hasCustomSchemaImported()
            else -> false
        }
    }

    fun activateEnhancedSchemeSync(scheme: InputScheme): Boolean = synchronized(deployLock) {
        if (!isSchemeHandledByEnhancedEngine(scheme)) return@synchronized false
        val targetSchemaId = when (scheme) {
            InputScheme.FLYPY_TABLE -> "flypy"
            InputScheme.RIME_CUSTOM -> resolveCustomSchemaId()
            else -> return@synchronized false
        }
        if (targetSchemaId == "flypy") {
            ensurePrecompiledXiaoheBinariesPresent()
        }
        val prismOutdated = rimeBridge.isNativeLoaded &&
            !isCompatibleRimePrismBinary(File(userDir, "build/$targetSchemaId.prism.bin"))
        var selected = if (!prismOutdated) rimeBridge.selectSchema(targetSchemaId) else false
        if (!selected && rimeBridge.isNativeLoaded) {
            prepareEnhancedSubDictsBeforeDeploy(targetSchemaId)
            ensureDefaultCustomYaml(sharedDir, primarySchemaId = targetSchemaId)
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            selected = rimeBridge.deploy(targetSchemaId)
            if (selected) {
                syncUpgradedPrecompiledPrismBackToShared(targetSchemaId)
            }
        }
        if (!selected) {
            ImeDiagnosticLogger.record(
                "RIME",
                "switch_scheme_err",
                "schema=$targetSchemaId native=${rimeBridge.isNativeLoaded}"
            )
        } else if (_deploymentState.value !is RimeDeploymentState.Ready) {
            _deploymentState.value = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = 1L,
                activeSchemaIdOverride = targetSchemaId
            )
        }
        refreshEnhancedMetadataFromDir(sharedDir, targetSchemaId)
        selected
    }

    data class InstalledCustomSchema(
        val schemaId: String,
        val displayName: String
    )

    fun listInstalledCustomSchemas(): List<InstalledCustomSchema> {
        if (!sharedDir.isDirectory) return emptyList()
        val builtinSchemas = buildSet {
            add("rime_ice.schema.yaml")
            add("t9.schema.yaml")
            add("melt_eng.schema.yaml")
            addAll(DoublePinyinLayout.ALL_SCHEMA_FILES)
            if (BuildConfig.USE_PRIVATE_DICT) {
                add("flypy.schema.yaml")
            }
        }
        val out = ArrayList<InstalledCustomSchema>()
        val seen = HashSet<String>()
        sharedDir.listFiles().orEmpty()
            .filter {
                it.isFile &&
                    it.name.endsWith(".schema.yaml") &&
                    it.name !in builtinSchemas &&
                    !it.name.endsWith("dz.schema.yaml")
            }
            .sortedBy { it.name }
            .forEach { file ->
                val (parsedId, parsedName) = parseSchemaMetadata(file)
                val id = parsedId?.takeIf { it.isNotBlank() } ?: file.name.removeSuffix(".schema.yaml")
                if (id.isNotBlank() && seen.add(id)) {
                    val presetName = PresetSchemaCatalog.BUILT_IN_PRESETS.firstOrNull { it.id == id }?.displayName
                        ?: if (id == "flypy") "小鹤音形" else null
                    val name = parsedName?.takeIf { it.isNotBlank() } ?: presetName ?: id
                    out.add(InstalledCustomSchema(schemaId = id, displayName = name))
                }
            }
        return out
    }

    fun selectCustomSchemaSync(schemaId: String): Boolean = synchronized(deployLock) {
        val cleanId = schemaId.trim()
        if (cleanId.isEmpty()) return@synchronized false
        val schemaFile = File(sharedDir, "$cleanId.schema.yaml")
        if (!schemaFile.isFile) return@synchronized false
        val (_, parsedName) = parseSchemaMetadata(schemaFile)
        val presetName = PresetSchemaCatalog.BUILT_IN_PRESETS.firstOrNull { it.id == cleanId }?.displayName
        val displayName = parsedName?.takeIf { it.isNotBlank() } ?: presetName ?: cleanId
        File(sharedDir, CUSTOM_SCHEMA_ID_FILENAME).writeText(cleanId, Charsets.UTF_8)
        File(sharedDir, CUSTOM_SCHEMA_META_FILENAME).writeText(displayName, Charsets.UTF_8)
        val patchedPinyinSimp = cleanId == "pinyin_simp" && ensureSimplifierInPinyinSimpSchema(schemaFile)
        if (patchedPinyinSimp) {
            runCatching { File(userDir, "build/pinyin_simp.schema.yaml").delete() }
        }
        prepareEnhancedSubDictsBeforeDeploy(cleanId)
        ensureDefaultCustomYaml(sharedDir, primarySchemaId = cleanId)
        val customPrismOutdated = rimeBridge.isNativeLoaded &&
            !isCompatibleRimePrismBinary(File(userDir, "build/$cleanId.prism.bin"))
        if (patchedPinyinSimp || customPrismOutdated) {
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            if (rimeBridge.deploy(cleanId)) {
                syncUpgradedPrecompiledPrismBackToShared(cleanId)
            }
        }
        var selectedOk = rimeBridge.selectSchema(cleanId)
        if (!selectedOk) {
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(cleanId)
            syncUpgradedPrecompiledPrismBackToShared(cleanId)
            selectedOk = rimeBridge.selectSchema(cleanId)
            if (!selectedOk) {
                ImeDiagnosticLogger.record("RIME", "select_custom_err", "schema=$cleanId")
            }
        }
        refreshEnhancedMetadataFromDir(sharedDir, cleanId)
        refreshCustomSchemaSnapshotSync()
        if (selectedOk && _deploymentState.value !is RimeDeploymentState.Ready) {
            _deploymentState.value = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = 1L,
                customSchemaName = displayName,
                activeSchemaIdOverride = cleanId
            )
        }
        _metadataVersion.value++
        true
    }

    fun readCustomSchemaName(): String? {
        val meta = File(sharedDir, CUSTOM_SCHEMA_META_FILENAME)
        if (!meta.exists()) return null
        return runCatching { meta.readText(Charsets.UTF_8).trim().ifEmpty { null } }.getOrNull()
    }

    fun notifyExternalUserDataSynced() {
        val activeId = activeSchemaProfile.schemaId.ifBlank { rimeBridge.activeSchemaId }
        if (activeId.isNotBlank() && sharedDir.isDirectory) {
            runCatching { refreshEnhancedMetadataFromDir(sharedDir, activeId) }
        }
        refreshCustomSchemaSnapshotSync()
        _metadataVersion.value++
    }

    fun syncUserDataLocked(): Boolean = synchronized(deployLock) {
        if (!isReady) return@synchronized false
        runCatching { rimeBridge.syncUserData() }.getOrDefault(false)
    }

    fun resolveTargetSchemaId(
        scheme: InputScheme,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): String = when {
        scheme == InputScheme.FLYPY_TABLE && hasXiaoheSchemaInstalled() -> "flypy"
        scheme == InputScheme.RIME_CUSTOM && hasCustomSchemaImported() -> resolveCustomSchemaId()
        scheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY -> doublePinyinLayout.rimeSchemaId
        scheme == InputScheme.RIME_T9_PINYIN -> "t9"
        scheme == InputScheme.RIME_PINYIN -> "rime_ice"
        scheme.rimeSchemaId.isNotBlank() -> scheme.rimeSchemaId
        hasXiaoheSchemaInstalled() && BuildConfig.IS_XIAOHE_FLAVOR -> "flypy"
        else -> "rime_ice"
    }

    private fun prepareTargetSchemaBeforeDeployLocked(targetSchema: String) {
        ensurePrecompiledXiaoheBinariesPresent()
        val isEnhanced = targetSchema !in DoublePinyinLayout.ALL_SCHEMA_IDS &&
            targetSchema != "rime_ice" &&
            targetSchema != "t9"
        if (isEnhanced) {
            prepareEnhancedSubDictsBeforeDeploy(targetSchema, forceInvalidateSchemaCache = false)
        }
        ensureDefaultCustomYaml(sharedDir, primarySchemaId = targetSchema)
    }

    fun syncExternalUserDbFromPeerSync(clearExistingUserDb: Boolean): Boolean = synchronized(deployLock) {
        if (!isReady) return@synchronized false
        val currentSchema = activeSchemaProfile.schemaId
            .takeIf { it.isNotBlank() && (it != "rime_ice" || rimeBridge.activeSchemaId.isBlank()) }
            ?: rimeBridge.activeSchemaId.ifBlank { "rime_ice" }
        ensurePrecompiledXiaoheBinariesPresent()
        if (clearExistingUserDb) {
            prepareTargetSchemaBeforeDeployLocked(currentSchema)
            runCatching { rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath) }
            userDir.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name.endsWith(".userdb", ignoreCase = true)) {
                    runCatching { child.deleteRecursively() }
                }
            }
            ensurePrecompiledXiaoheBinariesPresent()
            runCatching { rimeBridge.deploy(currentSchema) }
        }
        val ok = runCatching { rimeBridge.syncUserData() }.getOrDefault(false)
        ensurePrecompiledXiaoheBinariesPresent()
        if (currentSchema.isNotBlank()) {
            val prismOutdated = rimeBridge.isNativeLoaded &&
                !isCompatibleRimePrismBinary(File(userDir, "build/$currentSchema.prism.bin"))
            var selected = if (!prismOutdated) {
                runCatching { rimeBridge.selectSchema(currentSchema) }.getOrDefault(false)
            } else {
                false
            }
            if (!selected && rimeBridge.isNativeLoaded) {
                runCatching {
                    prepareTargetSchemaBeforeDeployLocked(currentSchema)
                    rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
                    selected = rimeBridge.deploy(currentSchema) && rimeBridge.selectSchema(currentSchema)
                    if (selected) {
                        syncUpgradedPrecompiledPrismBackToShared(currentSchema)
                    }
                }
            }
        }
        ok
    }

    /**
     * Extracts built-in `iDvel/rime-ice` schemas and dictionaries into [sharedDir]
     * and runs `librime` deployment (`RimeStartMaintenance` + `build/<schema>.bin` generation).
     */
    fun deployDefaultSync(
        initialScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): RimeDeploymentState = synchronized(deployLock) {
        val t0 = System.currentTimeMillis()
        try {
            _deploymentState.value = RimeDeploymentState.Deploying(0.15f, "正在准备 Rime 共享词库目录…")
            sharedDir.mkdirs()
            userDir.mkdirs()

            val assetsMutated = extractBuiltInAssetsIfNeeded(forceOverwrite = false)
            val existingPinyinSimp = File(sharedDir, "pinyin_simp.schema.yaml")
            val patchedPinyinSimp = existingPinyinSimp.isFile && ensureSimplifierInPinyinSimpSchema(existingPinyinSimp)
            if (patchedPinyinSimp) {
                runCatching { File(userDir, "build/pinyin_simp.schema.yaml").delete() }
            }
            ensurePrecompiledXiaoheBinariesPresent()
            val dictYamlMutated = syncRimeIceDictYaml()
            val grammarMutated = syncGrammarPatches(installedGrammarModelId())

            val hasXiaoheBundle = hasXiaoheSchemaInstalled()
            val schemaId = when {
                initialScheme == InputScheme.FLYPY_TABLE && hasXiaoheBundle -> "flypy"
                initialScheme == InputScheme.RIME_CUSTOM && hasCustomSchemaImported() -> resolveCustomSchemaId()
                initialScheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY -> doublePinyinLayout.rimeSchemaId
                initialScheme.rimeSchemaId.isNotBlank() -> initialScheme.rimeSchemaId
                hasXiaoheBundle && BuildConfig.IS_XIAOHE_FLAVOR -> "flypy"
                else -> "rime_ice"
            }
            val isEnhancedSchema = schemaId !in DoublePinyinLayout.ALL_SCHEMA_IDS && schemaId != "rime_ice" && schemaId != "t9"
            val enhancedSubDictMutated = if (isEnhancedSchema) {
                prepareEnhancedSubDictsBeforeDeploy(schemaId, forceInvalidateSchemaCache = false)
            } else {
                false
            }
            val defaultCustomMutated = ensureDefaultCustomYaml(sharedDir, primarySchemaId = schemaId)
            val anyConfigMutated = assetsMutated || patchedPinyinSimp || dictYamlMutated || grammarMutated || enhancedSubDictMutated || defaultCustomMutated

            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            val ok = if (!anyConfigMutated && canFastSelectCompiledSchema(schemaId) && rimeBridge.isNativeLoaded) {
                if (rimeBridge.selectSchema(schemaId)) {
                    true
                } else {
                    _deploymentState.value = RimeDeploymentState.Deploying(0.55f, "正在编译 librime 音节棱镜与词典表…")
                    rimeBridge.deploy(schemaId)
                }
            } else {
                _deploymentState.value = RimeDeploymentState.Deploying(0.55f, "正在编译 librime 音节棱镜与词典表…")
                rimeBridge.deploy(schemaId)
            }
            val fallbackSyncDir = File(userDir, "sync/cloud_synced")
            if (fallbackSyncDir.isDirectory &&
                fallbackSyncDir.listFiles()?.any { it.isFile && it.name.endsWith(".userdb.txt", ignoreCase = true) } == true &&
                !File(userDir, "rime_ice.userdb/CURRENT").isFile
            ) {
                runCatching {
                    rimeBridge.syncUserData()
                    rimeBridge.selectSchema(schemaId)
                }
            }
            refreshEnhancedMetadataFromDir(sharedDir, schemaId)
            if (!ok && rimeBridge.isNativeLoaded) {
                throw IllegalStateException("librime 原生部署未完成 ($schemaId)")
            }

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed
            )
            _deploymentState.value = ready
            ready
        } catch (e: Exception) {
            ImeDiagnosticLogger.record(
                "RIME",
                "deploy_err",
                "schema=${initialScheme.name} cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error(e.message ?: "Rime 部署失败")
            _deploymentState.value = err
            err
        }
    }

    /**
     * On-demand prism compilation when switching to an uncompiled built-in Shuangpin layout
     * (`double_pinyin`, `double_pinyin_mspy`, `double_pinyin_sogou`, `double_pinyin_abc`, `double_pinyin_ziguang`).
     * Reuses the already-compiled `rime_ice.table.bin` so first-launch deploy latency stays 0ms higher.
     */
    fun ensureBuiltInSchemaDeployedSync(schemaId: String): Boolean = synchronized(deployLock) {
        if (schemaId !in DoublePinyinLayout.ALL_SCHEMA_IDS && schemaId != "rime_ice" && schemaId != "t9") {
            return@synchronized false
        }
        sharedDir.mkdirs()
        userDir.mkdirs()
        extractBuiltInAssetsIfNeeded(forceOverwrite = false)
        syncGrammarPatches(installedGrammarModelId())
        ensureDefaultCustomYaml(sharedDir, primarySchemaId = schemaId)
        rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
        rimeBridge.deploy(schemaId)
        val selected = rimeBridge.selectSchema(schemaId)
        if (selected && _deploymentState.value !is RimeDeploymentState.Ready) {
            _deploymentState.value = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = 1L,
                activeSchemaIdOverride = schemaId
            )
        }
        selected
    }

    suspend fun ensureDefaultDeployed(
        initialScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): RimeDeploymentState {
        val current = _deploymentState.value
        if (current is RimeDeploymentState.Ready) return current
        return withContext(Dispatchers.IO) {
            deployDefaultSync(initialScheme, doublePinyinLayout)
        }
    }

    /**
     * Imports a Rime schema package (`.zip`) containing `.schema.yaml`, `.dict.yaml`, `.yaml`, `.tsv`, or `.txt`
     * into [sharedDir] and triggers a hot re-deploy.
     */
    fun importRimeSchemaZipSync(zipInputStream: InputStream): RimeDeploymentState {
        val t0 = System.currentTimeMillis()
        val taskId = "schema:zip"
        return try {
            _deploymentState.value = RimeDeploymentState.Deploying(0.10f, "正在解压 Rime 方案包 (.zip)…", taskId = taskId)
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)

            var extractedFiles = 0
            var detectedSchemaId: String? = null
            var detectedSchemaName: String? = null

            val canonicalTargetRoot = sharedDir.canonicalPath + File.separator
            ZipInputStream(zipInputStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val cleanRelative = entry.name
                            .replace('\\', '/')
                            .trimStart('/')
                        val rawName = File(cleanRelative).name
                        val lower = rawName.lowercase()
                        val isYamlOrDict = lower.endsWith(".yaml") ||
                            lower.endsWith(".tsv") ||
                            lower.endsWith(".txt")
                        val isLuaScript = lower.endsWith(".lua") &&
                            (cleanRelative == "rime.lua" || cleanRelative.startsWith("lua/"))
                        val isOpenccAsset = cleanRelative.startsWith("opencc/") && (
                            lower.endsWith(".json") ||
                                lower.endsWith(".ocd2") ||
                                lower.endsWith(".ocd") ||
                                lower.endsWith(".txt")
                            )
                        val isAllowed = isYamlOrDict || isLuaScript || isOpenccAsset
                        if (isAllowed && !rawName.startsWith(".") && !cleanRelative.contains("..")) {
                            val preserveRelativeDir = cleanRelative == "rime.lua" ||
                                cleanRelative.startsWith("cn_dicts/") ||
                                cleanRelative.startsWith("lua/") ||
                                cleanRelative.startsWith("opencc/")
                            val outFile = if (preserveRelativeDir) {
                                File(sharedDir, cleanRelative)
                            } else {
                                File(sharedDir, rawName)
                            }
                            outFile.parentFile?.mkdirs()
                            val canonicalOut = outFile.canonicalPath
                            if (!canonicalOut.startsWith(canonicalTargetRoot)) {
                                throw SecurityException("非法压缩包路径: ${entry.name}")
                            }
                            FileOutputStream(outFile).use { fos ->
                                zis.copyTo(fos)
                            }
                            extractedFiles++

                            if (lower.endsWith(".schema.yaml")) {
                                val (sid, sname) = parseSchemaMetadata(outFile)
                                if (sid == "pinyin_simp") {
                                    ensureSimplifierInPinyinSimpSchema(outFile)
                                }
                                if (sid != null && detectedSchemaId == null) detectedSchemaId = sid
                                if (sname != null && detectedSchemaName == null) detectedSchemaName = sname
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            if (extractedFiles == 0) {
                throw IllegalArgumentException("压缩包内未找到有效的 Rime 词库或方案文件 (.yaml / .dict.yaml / .tsv / .txt)")
            }

            val metaLabel = detectedSchemaName ?: detectedSchemaId ?: "自定义 Rime 方案 ($extractedFiles 个文件)"
            File(sharedDir, CUSTOM_SCHEMA_META_FILENAME).writeText(metaLabel, Charsets.UTF_8)

            _deploymentState.value = RimeDeploymentState.Deploying(0.75f, "正在重新部署 Rime 方案「$metaLabel」…", taskId = taskId)
            val targetSchema = detectedSchemaId ?: rimeBridge.activeSchemaId
            File(sharedDir, CUSTOM_SCHEMA_ID_FILENAME).writeText(targetSchema, Charsets.UTF_8)
            invalidateCompiledTableFiles()
            ensureDefaultCustomYaml(sharedDir, primarySchemaId = targetSchema)
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(targetSchema)

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed,
                customSchemaName = metaLabel
            )
            _deploymentState.value = ready
            ready
        } catch (e: Exception) {
            val err = RimeDeploymentState.Error(e.message ?: "导入 Rime 方案包失败", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    suspend fun importRimeSchemaZip(zipInputStream: InputStream): RimeDeploymentState {
        return withContext(Dispatchers.IO) {
            importRimeSchemaZipSync(zipInputStream)
        }
    }

    /**
     * Verifies the downloaded `rime-ice` `cn_dicts/base.dict.yaml` stream against [expectedSha256]
     * before replacing `cn_dicts/base.dict.yaml` and triggering `librime` table compilation.
     *
     * Rejects deployment with [SecurityException] and transitions [deploymentState] to
     * [RimeDeploymentState.Error] if the SHA-256 digest does not match.
     */
    fun installFullRimeIceFromStreamSync(
        inputStream: InputStream,
        expectedSha256: String = RIME_ICE_BASE_DICT_SHA256
    ): RimeDeploymentState {
        val t0 = System.currentTimeMillis()
        val taskId = "pack:rime_ice"
        return try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)

            _deploymentState.value = RimeDeploymentState.Deploying(0.40f, "正在校验雾凇拼音词库 SHA-256 签名…", taskId = taskId)
            val targetFile = File(sharedDir, BASE_DICT_RELATIVE_PATH)
            targetFile.parentFile?.mkdirs()
            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")

            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var read = input.read(buffer)
                    while (read > 0) {
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        totalBytes += read
                        read = input.read(buffer)
                    }
                }
            }

            if (totalBytes <= 0L) {
                tmpFile.delete()
                throw IllegalArgumentException("下载的雾凇词库内容为空")
            }

            val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val normalizedExpected = expectedSha256.trim().lowercase()
            if (normalizedExpected.isNotEmpty() && actualSha256 != normalizedExpected) {
                tmpFile.delete()
                throw SecurityException(
                    "词库 SHA-256 校验失败，已拒绝部署 (expected=${normalizedExpected.take(12)}…, actual=${actualSha256.take(12)}…)"
                )
            }

            val entryCount = countDictEntriesInFile(tmpFile)
            if (entryCount == 0) {
                tmpFile.delete()
                throw IllegalArgumentException("下载的雾凇词库格式无效（未找到有效词条）")
            }

            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            File(sharedDir, FULL_DICT_MARKER_FILENAME).writeText(actualSha256, Charsets.UTF_8)
            syncRimeIceDictYaml()

            _deploymentState.value = RimeDeploymentState.Deploying(0.80f, "正在编译完整雾凇词库 ($entryCount 词条)…", taskId = taskId)
            invalidateCompiledTableFiles()
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(rimeBridge.activeSchemaId)

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount.takeIf { it > 0 } ?: entryCount,
                deployDurationMs = elapsed
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            ImeDiagnosticLogger.record(
                "RIME",
                "dict_deploy_err",
                "op=full_deploy cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error(e.message ?: "雾凇词库校验或部署失败", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    /**
     * Downloads a single pinned file across the domestic + global mirror chain with SHA-256
     * verification and real-time progress reporting into [targetFile] atomically via `.tmp`.
     */
    private fun downloadVerifiedFileSync(
        client: OkHttpClient,
        url: String,
        targetFile: File,
        expectedSha256: String,
        label: String,
        progressStart: Float,
        progressEnd: Float,
        taskId: String? = null
    ): Long {
        targetFile.parentFile?.mkdirs()
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        val isPlay = isPlayChannelBuild()
        val useEn = isPlay && isNonChineseLocale()
        val candidates = resolveDownloadMirrorChain(url, isPlayChannel = isPlay)
        var lastError: Throwable? = null

        for ((mirrorIdx, candidateUrl) in candidates.withIndex()) {
            tmpFile.delete()
            try {
                val mirrorTag = describeMirrorTag(candidateUrl, mirrorIdx, candidates.size, english = useEn)
                val req = Request.Builder().url(candidateUrl).get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("$label ($mirrorTag) HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("$label ($mirrorTag) 响应体为空")
                    val contentLen = body.contentLength()
                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalBytes = 0L
                    var lastReportMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var read = input.read(buffer)
                            while (read > 0) {
                                digest.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                                totalBytes += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 200L) {
                                    lastReportMs = now
                                    val frac = if (contentLen > 0L) {
                                        (totalBytes.toFloat() / contentLen.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0.5f
                                    }
                                    val pct = (frac * 100).toInt()
                                    val mbDone = "%.1f".format(totalBytes / (1024.0 * 1024.0))
                                    val detail = if (useEn) {
                                        if (contentLen > 0L) {
                                            val mbTotal = "%.1f".format(contentLen / (1024.0 * 1024.0))
                                            "Downloading $label [$mirrorTag] ($mbDone / $mbTotal MB · $pct%)…"
                                        } else {
                                            "Downloading $label [$mirrorTag] ($mbDone MB)…"
                                        }
                                    } else {
                                        if (contentLen > 0L) {
                                            val mbTotal = "%.1f".format(contentLen / (1024.0 * 1024.0))
                                            "正在下载 $label [$mirrorTag] ($mbDone / $mbTotal MB · $pct%)…"
                                        } else {
                                            "正在下载 $label [$mirrorTag] ($mbDone MB)…"
                                        }
                                    }
                                    _deploymentState.value = RimeDeploymentState.Deploying(
                                        progress = progressStart + (progressEnd - progressStart) * frac,
                                        message = detail,
                                        taskId = taskId
                                    )
                                }
                                read = input.read(buffer)
                            }
                        }
                    }

                    if (totalBytes <= 0L) {
                        throw IllegalStateException("$label ($mirrorTag) 内容为空")
                    }

                    val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                    val normalizedExpected = expectedSha256.trim().lowercase()
                    if (normalizedExpected.isNotEmpty() && actualSha256 != normalizedExpected) {
                        throw SecurityException(
                            "$label ($mirrorTag) SHA-256 校验失败 (expected=${normalizedExpected.take(12)}…, actual=${actualSha256.take(12)}…)"
                        )
                    }

                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.copyTo(targetFile, overwrite = true)
                        tmpFile.delete()
                    }
                    return totalBytes
                }
            } catch (e: Throwable) {
                tmpFile.delete()
                if (e is kotlinx.coroutines.CancellationException) throw e
                lastError = e
            }
        }
        throw (lastError ?: IllegalStateException("$label 所有加速线路与源站均下载失败"))
    }

    /**
     * Downloads the pinned upstream `iDvel/rime-ice` full standard suite (`base` + `ext` + `others`,
     * ~15.7 MB total, `tag 2026.06.30`) over domestic/global HTTPS mirrors, verifies each file's
     * SHA-256 digest in staging files before atomic swap, updates `rime_ice.dict.yaml`, and redeploys.
     */
    suspend fun downloadFullRimeIceDictionary(): RimeDeploymentState = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val taskId = "pack:rime_ice"
        val stagedBase = File(sharedDir, "$BASE_DICT_RELATIVE_PATH.stage")
        val stagedExt = File(sharedDir, "$EXT_DICT_RELATIVE_PATH.stage")
        val stagedOthers = File(sharedDir, "$OTHERS_DICT_RELATIVE_PATH.stage")
        try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)

            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()

            val isPlay = isPlayChannelBuild()
            val useEn = isPlay && isNonChineseLocale()
            _deploymentState.value = RimeDeploymentState.Deploying(
                progress = 0.05f,
                message = when {
                    useEn -> "Downloading Rime-Ice base dictionary (1/3)…"
                    isPlay -> "正在下载雾凇基础词库 (1/3)…"
                    else -> "正在连接国内加速源下载雾凇基础词库 (1/3)…"
                },
                taskId = taskId
            )
            downloadVerifiedFileSync(
                client = client,
                url = RIME_ICE_BASE_DICT_URL,
                targetFile = stagedBase,
                expectedSha256 = RIME_ICE_BASE_DICT_SHA256,
                label = if (useEn) "Rime-Ice base (1/3)" else "雾凇基础词库 base (1/3)",
                progressStart = 0.05f,
                progressEnd = 0.25f,
                taskId = taskId
            )

            downloadVerifiedFileSync(
                client = client,
                url = RIME_ICE_EXT_DICT_URL,
                targetFile = stagedExt,
                expectedSha256 = RIME_ICE_EXT_DICT_SHA256,
                label = if (useEn) "Rime-Ice ext (2/3)" else "雾凇扩展词库 ext (2/3)",
                progressStart = 0.25f,
                progressEnd = 0.72f,
                taskId = taskId
            )

            downloadVerifiedFileSync(
                client = client,
                url = RIME_ICE_OTHERS_DICT_URL,
                targetFile = stagedOthers,
                expectedSha256 = RIME_ICE_OTHERS_DICT_SHA256,
                label = if (useEn) "Rime-Ice others (3/3)" else "雾凇补充词库 others (3/3)",
                progressStart = 0.72f,
                progressEnd = 0.76f,
                taskId = taskId
            )

            listOf(
                stagedBase to File(sharedDir, BASE_DICT_RELATIVE_PATH),
                stagedExt to File(sharedDir, EXT_DICT_RELATIVE_PATH),
                stagedOthers to File(sharedDir, OTHERS_DICT_RELATIVE_PATH)
            ).forEach { (staged, live) ->
                live.parentFile?.mkdirs()
                if (!staged.renameTo(live)) {
                    staged.copyTo(live, overwrite = true)
                    staged.delete()
                }
            }

            File(sharedDir, FULL_DICT_MARKER_FILENAME).writeText(RIME_ICE_BASE_DICT_SHA256, Charsets.UTF_8)
            syncRimeIceDictYaml()
            syncGrammarPatches(installedGrammarModelId())

            val entryCount = countDictEntriesInFile(File(sharedDir, BASE_DICT_RELATIVE_PATH)) +
                countDictEntriesInFile(File(sharedDir, EXT_DICT_RELATIVE_PATH)) +
                countDictEntriesInFile(File(sharedDir, OTHERS_DICT_RELATIVE_PATH))
            _deploymentState.value = RimeDeploymentState.Deploying(
                progress = 0.82f,
                message = "正在编译完整雾凇词库 ($entryCount 词条，请稍候)…",
                taskId = taskId
            )
            invalidateCompiledTableFiles()
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(rimeBridge.activeSchemaId)

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount.takeIf { it > 0 } ?: entryCount,
                deployDurationMs = elapsed
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            runCatching { stagedBase.delete() }
            runCatching { stagedExt.delete() }
            runCatching { stagedOthers.delete() }
            ImeDiagnosticLogger.record(
                "RIME",
                "dict_download_err",
                "op=full_download cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error("下载或校验失败: ${e.message ?: "网络异常"}", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    /**
     * Downloads the optional `iDvel/rime-ice` `cn_dicts/tencent.dict.yaml` (~17.3 MB)
     * with SHA-256 verification and mounts it into `rime_ice.dict.yaml`.
     */
    suspend fun downloadTencentRimeIceDictionary(): RimeDeploymentState = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val taskId = "pack:tencent"
        try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)

            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()

            downloadVerifiedFileSync(
                client = client,
                url = RIME_ICE_TENCENT_DICT_URL,
                targetFile = File(sharedDir, TENCENT_DICT_RELATIVE_PATH),
                expectedSha256 = RIME_ICE_TENCENT_DICT_SHA256,
                label = "腾讯词向量扩展库",
                progressStart = 0.05f,
                progressEnd = 0.72f,
                taskId = taskId
            )

            syncRimeIceDictYaml()
            syncGrammarPatches(installedGrammarModelId())

            _deploymentState.value = RimeDeploymentState.Deploying(
                progress = 0.80f,
                message = "正在编译腾讯词向量大词库（约需 10–25 秒）…",
                taskId = taskId
            )
            invalidateCompiledTableFiles()
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(rimeBridge.activeSchemaId)

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            ImeDiagnosticLogger.record(
                "RIME",
                "dict_download_err",
                "op=tencent_download cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error("腾讯词库下载或编译失败: ${e.message ?: "网络异常"}", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    suspend fun removeTencentRimeIceDictionary(): RimeDeploymentState = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        runCatching { File(sharedDir, TENCENT_DICT_RELATIVE_PATH).delete() }
        syncRimeIceDictYaml()
        _deploymentState.value = RimeDeploymentState.Deploying(0.65f, "正在卸载腾讯词库并重新编译…", taskId = "pack:tencent")
        invalidateCompiledTableFiles()
        rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
        rimeBridge.deploy(rimeBridge.activeSchemaId)
        val ready = buildReadyState(
            wordCount = rimeBridge.wordCount,
            deployDurationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
        )
        _deploymentState.value = ready
        _metadataVersion.value++
        ready
    }

    /**
     * Installs and verifies `cn_dicts/41448.dict.yaml` from a stream (used for deterministic
     * offline/unit verification as well as stream-based installation), mounting `cn_dicts/41448`
     * strictly at the end of `rime_ice.dict.yaml` so 8,105 common chars always outrank rare chars.
     */
    fun installBigCharset41448FromStreamSync(
        inputStream: InputStream,
        expectedSha256: String = RIME_ICE_BIG_CHARSET_41448_SHA256
    ): RimeDeploymentState = synchronized(deployLock) {
        val t0 = System.currentTimeMillis()
        val taskId = "pack:41448"
        val targetFile = File(sharedDir, BIG_CHARSET_41448_RELATIVE_PATH)
        val stagedFile = File(sharedDir, "$BIG_CHARSET_41448_RELATIVE_PATH.stage")
        try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)
            stagedFile.parentFile?.mkdirs()

            _deploymentState.value = RimeDeploymentState.Deploying(0.35f, "正在校验 41448 通用大字集 SHA-256 签名…", taskId = taskId)
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            inputStream.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var read = input.read(buffer)
                    while (read > 0) {
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        totalBytes += read
                        read = input.read(buffer)
                    }
                }
            }
            if (totalBytes <= 0L) {
                stagedFile.delete()
                throw IllegalArgumentException("下载的 41448 通用大字集内容为空")
            }
            val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val normalizedExpected = expectedSha256.trim().lowercase()
            if (normalizedExpected.isNotEmpty() && actualSha256 != normalizedExpected) {
                stagedFile.delete()
                throw SecurityException(
                    "41448 通用大字集 SHA-256 校验失败，已拒绝部署 (expected=${normalizedExpected.take(12)}…, actual=${actualSha256.take(12)}…)"
                )
            }
            val entryCount = countDictEntriesInFile(stagedFile)
            if (entryCount == 0) {
                stagedFile.delete()
                throw IllegalArgumentException("下载的 41448 通用大字集格式无效（未找到有效字条）")
            }

            targetFile.parentFile?.mkdirs()
            if (!stagedFile.renameTo(targetFile)) {
                stagedFile.copyTo(targetFile, overwrite = true)
                stagedFile.delete()
            }
            syncRimeIceDictYaml()
            syncGrammarPatches(installedGrammarModelId())

            _deploymentState.value = RimeDeploymentState.Deploying(0.78f, "正在重新编译雾凇字表（保留常用字优先排序）…", taskId = taskId)
            invalidateCompiledTableFiles()
            val targetSchema = rimeBridge.activeSchemaId.ifBlank { "rime_ice" }
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(targetSchema)

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount.takeIf { it > 0 } ?: entryCount,
                deployDurationMs = elapsed
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            runCatching { stagedFile.delete() }
            ImeDiagnosticLogger.record(
                "RIME",
                "dict_deploy_err",
                "op=big_charset_41448_stream cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error("41448 通用大字集校验或部署失败: ${e.message ?: "未知错误"}", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    /**
     * Downloads the optional `iDvel/rime-ice` `cn_dicts/41448.dict.yaml` (~378 KB / ~0.4 MB,
     * 4.6 万字 covering rare CJK / historical names / traditional variants) with strict SHA-256
     * verification, atomically swaps it into `cn_dicts/41448.dict.yaml`, appends `cn_dicts/41448`
     * at the end of `rime_ice.dict.yaml`, and hot-redeploys the active Pinyin / Shuangpin / T9 schema.
     */
    suspend fun downloadBigCharset41448Dictionary(): RimeDeploymentState = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val taskId = "pack:41448"
        val staged41448 = File(sharedDir, "$BIG_CHARSET_41448_RELATIVE_PATH.stage")
        val live41448 = File(sharedDir, BIG_CHARSET_41448_RELATIVE_PATH)
        try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)

            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()

            val isPlay = isPlayChannelBuild()
            val useEn = isPlay && isNonChineseLocale()
            _deploymentState.value = RimeDeploymentState.Deploying(
                progress = 0.05f,
                message = when {
                    useEn -> "Downloading 41448 Big Charset (~0.4 MB)…"
                    isPlay -> "正在下载 41448 通用大字集（约 0.4 MB）…"
                    else -> "正在连接国内加速源下载 41448 通用大字集（约 0.4 MB）…"
                },
                taskId = taskId
            )
            downloadVerifiedFileSync(
                client = client,
                url = RIME_ICE_BIG_CHARSET_41448_URL,
                targetFile = staged41448,
                expectedSha256 = RIME_ICE_BIG_CHARSET_41448_SHA256,
                label = if (useEn) "41448 Big Charset" else "41448 通用大字集",
                progressStart = 0.05f,
                progressEnd = 0.65f,
                taskId = taskId
            )

            live41448.parentFile?.mkdirs()
            if (!staged41448.renameTo(live41448)) {
                staged41448.copyTo(live41448, overwrite = true)
                staged41448.delete()
            }

            syncRimeIceDictYaml()
            syncGrammarPatches(installedGrammarModelId())

            _deploymentState.value = RimeDeploymentState.Deploying(
                progress = 0.78f,
                message = "正在重新编译雾凇字表（保留常用字优先排序）…",
                taskId = taskId
            )
            invalidateCompiledTableFiles()
            val targetSchema = rimeBridge.activeSchemaId.ifBlank { "rime_ice" }
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(targetSchema)

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            runCatching { staged41448.delete() }
            ImeDiagnosticLogger.record(
                "RIME",
                "dict_download_err",
                "op=big_charset_41448_download cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error("41448 通用大字集下载或编译失败: ${e.message ?: "网络异常"}", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    /**
     * Removes `cn_dicts/41448.dict.yaml` while preserving all other installed dictionaries
     * (`base`, `ext`, `others`, `tencent`, `user_*`), regenerates `rime_ice.dict.yaml`,
     * and hot-redeploys to restore the compact 8,105-character table.
     */
    suspend fun removeBigCharset41448Dictionary(): RimeDeploymentState = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        runCatching { File(sharedDir, BIG_CHARSET_41448_RELATIVE_PATH).delete() }
        syncRimeIceDictYaml()
        syncGrammarPatches(installedGrammarModelId())
        _deploymentState.value = RimeDeploymentState.Deploying(0.65f, "正在卸载 41448 通用大字集并恢复精简字表…", taskId = "pack:41448")
        invalidateCompiledTableFiles()
        val targetSchema = rimeBridge.activeSchemaId.ifBlank { "rime_ice" }
        rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
        rimeBridge.deploy(targetSchema)
        val ready = buildReadyState(
            wordCount = rimeBridge.wordCount,
            deployDurationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
        )
        _deploymentState.value = ready
        _metadataVersion.value++
        ready
    }

    /**
     * Installs an octagram `.gram` language model stream into [sharedDir], cleans up older `.gram`
     * files, writes `grammar:` patches for `rime_ice`, `double_pinyin_flypy`, and `t9`, and redeploys.
     */
    fun installGrammarModelFromStreamSync(
        modelId: String,
        inputStream: InputStream,
        expectedBytes: Long = -1L,
        label: String = modelId,
        minExpectedBytes: Long = 0L,
        requireGrammarHeader: Boolean = false
    ): RimeDeploymentState = synchronized(deployLock) {
        val cleanId = modelId.trim().removeSuffix(".gram")
        require(cleanId.isNotEmpty() && !cleanId.contains("/") && !cleanId.contains("..")) {
            "非法语法模型名称: $modelId"
        }
        val taskId = "gram:$cleanId"
        val t0 = System.currentTimeMillis()
        try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)

            val targetFile = File(sharedDir, "$cleanId.gram")
            val tmpFile = File(sharedDir, "$cleanId.gram.tmp")
            var totalBytes = 0L
            var lastReportMs = 0L

            try {
                inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read = input.read(buffer)
                        while (read > 0) {
                            output.write(buffer, 0, read)
                            totalBytes += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 200L) {
                                lastReportMs = now
                                val frac = if (expectedBytes > 0L) {
                                    (totalBytes.toFloat() / expectedBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0.5f
                                }
                                val pct = (frac * 100).toInt()
                                val mbDone = "%.1f".format(totalBytes / (1024.0 * 1024.0))
                                val useEn = isPlayChannelBuild() && isNonChineseLocale()
                                val msg = if (useEn) {
                                    if (expectedBytes > 0L) {
                                        val mbTotal = "%.1f".format(expectedBytes / (1024.0 * 1024.0))
                                        "Downloading grammar model $label ($mbDone / $mbTotal MB · $pct%)…"
                                    } else {
                                        "Installing grammar model $label ($mbDone MB)…"
                                    }
                                } else {
                                    if (expectedBytes > 0L) {
                                        val mbTotal = "%.1f".format(expectedBytes / (1024.0 * 1024.0))
                                        "正在下载语法模型 $label ($mbDone / $mbTotal MB · $pct%)…"
                                    } else {
                                        "正在安装语法模型 $label ($mbDone MB)…"
                                    }
                                }
                                _deploymentState.value = RimeDeploymentState.Deploying(
                                    progress = 0.05f + 0.78f * frac,
                                    message = msg,
                                    taskId = taskId
                                )
                            }
                            read = input.read(buffer)
                        }
                    }
                }
            } catch (e: Exception) {
                tmpFile.delete()
                throw e
            }

            if (totalBytes <= 0L) {
                tmpFile.delete()
                throw IllegalArgumentException("语法模型内容为空")
            }
            if (expectedBytes > 0L && totalBytes != expectedBytes) {
                tmpFile.delete()
                throw IllegalStateException("语法模型下载不完整 (expected=$expectedBytes, actual=$totalBytes)")
            }
            if (minExpectedBytes > 0L && totalBytes < minExpectedBytes) {
                tmpFile.delete()
                throw IllegalStateException("语法模型体积异常偏小 (min=$minExpectedBytes, actual=$totalBytes)")
            }
            if (requireGrammarHeader && !hasValidGramHeader(tmpFile)) {
                tmpFile.delete()
                throw IllegalStateException("语法模型文件头校验失败（非有效 Rime::Grammar 二进制）")
            }

            // Remove previously installed external .gram models while keeping the bundled built-in model
            sharedDir.listFiles().orEmpty().forEach { f ->
                if (f.isFile &&
                    f.name.endsWith(".gram") &&
                    f.name != BUILTIN_GRAMMAR_FILENAME &&
                    f.name != targetFile.name
                ) {
                    runCatching { f.delete() }
                }
            }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }

            syncGrammarPatches(cleanId)
            _deploymentState.value = RimeDeploymentState.Deploying(0.88f, "正在启用八元组语法模型 ($label)…", taskId = taskId)
            // Only schema yaml build cache needs rebuild; dictionaries do not need full recompilation
            clearSchemaYamlBuildCache()
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            rimeBridge.deploy(rimeBridge.activeSchemaId)

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            ImeDiagnosticLogger.record(
                "RIME",
                "grammar_err",
                "op=grammar_install cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error("语法模型安装失败: ${e.message ?: "网络异常"}", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    suspend fun downloadGrammarModel(preset: GrammarModelPreset): RimeDeploymentState = withContext(Dispatchers.IO) {
        val cleanId = preset.id.trim().removeSuffix(".gram")
        val taskId = "gram:$cleanId"
        try {
            val isPlay = isPlayChannelBuild()
            val useEn = isPlay && isNonChineseLocale()
            val candidates = resolveDownloadMirrorChain(preset.url, preset.mirrorUrls, isPlayChannel = isPlay)
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(240, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()

            var lastErr: Throwable? = null
            for ((mirrorIdx, candidateUrl) in candidates.withIndex()) {
                val mirrorTag = describeMirrorTag(candidateUrl, mirrorIdx, candidates.size, english = useEn)
                try {
                    _deploymentState.value = RimeDeploymentState.Deploying(
                        progress = 0.03f,
                        message = if (useEn) {
                            "Downloading ${preset.id} (${preset.sizeLabel}) via $mirrorTag…"
                        } else {
                            "正在通过 $mirrorTag 下载 ${preset.displayName} (${preset.sizeLabel})…"
                        },
                        taskId = taskId
                    )
                    val req = Request.Builder().url(candidateUrl).get().build()
                    val ready = client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("HTTP ${resp.code}")
                        }
                        val body = resp.body ?: throw IllegalStateException("空响应体")
                        val expectedLen = preset.expectedBytes.takeIf { it > 0L } ?: body.contentLength()
                        body.byteStream().use { stream ->
                            installGrammarModelFromStreamSync(
                                modelId = preset.id,
                                inputStream = stream,
                                expectedBytes = expectedLen,
                                label = "${if (useEn) preset.id else preset.displayName} [$mirrorTag]",
                                minExpectedBytes = preset.minExpectedBytes,
                                requireGrammarHeader = true
                            )
                        }
                    }
                    return@withContext ready
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    lastErr = e
                }
            }
            throw (lastErr ?: IllegalStateException("所有加速线路均不可达"))
        } catch (e: Exception) {
            ImeDiagnosticLogger.record(
                "RIME",
                "grammar_err",
                "op=grammar_download cls=${e::class.java.simpleName}"
            )
            val err = RimeDeploymentState.Error("语法模型下载失败: ${e.message ?: "网络异常"}", taskId = taskId)
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            throw e
        }
    }

    /**
     * Enqueues background domestic-accelerated downloads for Pinyin dictionary & grammar packs
     * selected during Onboarding without blocking the user from advancing to the next step.
     * Runs on Application-scoped [backgroundReloadScope] so finishing Onboarding never cancels it.
     */
    fun enqueueOnboardingPinyinPacksAsync(
        downloadFullRimeIce: Boolean,
        downloadTencentVec: Boolean,
        grammarModelId: String?,
        downloadBigCharset41448: Boolean = false
    ) {
        if (!downloadFullRimeIce && !downloadTencentVec && !downloadBigCharset41448 && grammarModelId.isNullOrBlank()) return
        backgroundReloadScope.launch {
            if (downloadFullRimeIce && !hasFullRimeIceDictionary()) {
                runCatching { downloadFullRimeIceDictionary() }
            }
            if (downloadTencentVec && !hasTencentRimeIceDictionary()) {
                runCatching { downloadTencentRimeIceDictionary() }
            }
            if (downloadBigCharset41448 && !hasBigCharset41448Dictionary()) {
                runCatching { downloadBigCharset41448Dictionary() }
            }
            val cleanGramId = grammarModelId?.trim().orEmpty()
            if (cleanGramId.isNotEmpty() && installedGrammarModelId() != cleanGramId) {
                val preset = GRAMMAR_MODEL_PRESETS.firstOrNull { it.id == cleanGramId }
                if (preset != null) {
                    runCatching { downloadGrammarModel(preset) }
                }
            }
        }
    }

    fun removeGrammarModelSync(): RimeDeploymentState = synchronized(deployLock) {
        val t0 = System.currentTimeMillis()
        _deploymentState.value = RimeDeploymentState.Deploying(0.35f, "正在停用语法模型并重新加载…", taskId = "gram:remove")
        sharedDir.listFiles().orEmpty().forEach { f ->
            if (f.isFile &&
                ((f.name.endsWith(".gram") && f.name != BUILTIN_GRAMMAR_FILENAME) || f.name.endsWith(".gram.tmp"))
            ) {
                runCatching { f.delete() }
            }
        }
        syncGrammarPatches(null)
        _deploymentState.value = RimeDeploymentState.Deploying(0.75f, "正在停用语法模型并重新加载…", taskId = "gram:remove")
        clearSchemaYamlBuildCache()
        rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
        rimeBridge.deploy(rimeBridge.activeSchemaId)
        val ready = buildReadyState(
            wordCount = rimeBridge.wordCount,
            deployDurationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
        )
        _deploymentState.value = ready
        _metadataVersion.value++
        ready
    }

    suspend fun removeGrammarModel(): RimeDeploymentState = withContext(Dispatchers.IO) {
        removeGrammarModelSync()
    }

    /**
     * Dynamically writes `rime_ice.dict.yaml` based on which `.dict.yaml` sub-tables under
     * `cn_dicts/` exist in [sharedDir] (`8105`, `base`, plus optional `ext`, `tencent`, `others`,
     * user dicts, and optional `41448` strictly last).
     */
    fun syncRimeIceDictYaml(): Boolean {
        val cnDicts = File(sharedDir, "cn_dicts")
        val tables = ArrayList<String>(7)
        if (File(cnDicts, "8105.dict.yaml").isFile) tables.add("cn_dicts/8105")
        if (File(cnDicts, "base.dict.yaml").isFile) tables.add("cn_dicts/base")
        if (File(cnDicts, "ext.dict.yaml").isFile) tables.add("cn_dicts/ext")
        if (File(cnDicts, "tencent.dict.yaml").isFile) tables.add("cn_dicts/tencent")
        if (File(cnDicts, "others.dict.yaml").isFile) tables.add("cn_dicts/others")
        cnDicts.listFiles().orEmpty()
            .filter {
                it.isFile &&
                    it.name.startsWith("user_") &&
                    it.name.endsWith(".dict.yaml")
            }
            .sortedBy { it.name }
            .forEach { f ->
                tables.add("cn_dicts/${f.name.removeSuffix(".dict.yaml")}")
            }
        // Keep optional 41448 big charset LAST so 8105 common chars, phrase dicts, and user dicts always outrank rare chars.
        if (File(cnDicts, "41448.dict.yaml").isFile) tables.add("cn_dicts/41448")
        if (tables.isEmpty()) {
            tables.add("cn_dicts/8105")
            tables.add("cn_dicts/base")
        }
        val yaml = buildString {
            appendLine("# Auto-managed by TypeFree RimeDataManager (iDvel/rime-ice tag $RIME_ICE_RELEASE_TAG)")
            appendLine("# encoding: utf-8")
            appendLine()
            appendLine("---")
            appendLine("name: rime_ice")
            appendLine("version: \"$RIME_ICE_RELEASE_TAG\"")
            appendLine("import_tables:")
            for (t in tables) {
                appendLine("  - $t")
            }
            appendLine("...")
        }
        val dictChanged = writeTextIfChanged(File(sharedDir, "rime_ice.dict.yaml"), yaml)
        val t9Changed = syncT9IceDictYaml()
        val meltChanged = ensureMeltEngDependencySchema(sharedDir)
        return dictChanged || t9Changed || meltChanged
    }

    internal fun ensureMeltEngDependencySchema(dir: File = sharedDir): Boolean {
        val meltDict = File(dir, "melt_eng.dict.yaml")
        if (!meltDict.isFile) return false
        return writeTextIfChanged(File(dir, "melt_eng.schema.yaml"), MELT_ENG_AUX_SCHEMA_YAML)
    }

    internal fun syncT9IceDictYaml(): Boolean {
        val cnDicts = File(sharedDir, "cn_dicts").apply { mkdirs() }
        runCatching { File(sharedDir, LEGACY_T9_BASE_DICT_RELATIVE_PATH).delete() }
        val t9Tables = ArrayList<String>(5)
        if (File(cnDicts, "8105.dict.yaml").isFile) t9Tables.add("cn_dicts/8105")
        if (File(cnDicts, "base.dict.yaml").isFile) t9Tables.add("cn_dicts/base")
        cnDicts.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith("user_") && it.name.endsWith(".dict.yaml") }
            .sortedBy { it.name }
            .forEach { f -> t9Tables.add("cn_dicts/${f.name.removeSuffix(".dict.yaml")}") }
        if (File(cnDicts, "41448.dict.yaml").isFile) t9Tables.add("cn_dicts/41448")
        if (t9Tables.isEmpty()) {
            t9Tables.add("cn_dicts/8105")
            t9Tables.add("cn_dicts/base")
        }
        val t9Yaml = buildString {
            appendLine("# Auto-managed by TypeFree RimeDataManager (T9 shared core + user dicts, isolated from ext/tencent)")
            appendLine("# encoding: utf-8")
            appendLine()
            appendLine("---")
            appendLine("name: t9_ice")
            appendLine("version: \"$RIME_ICE_RELEASE_TAG\"")
            appendLine("import_tables:")
            for (t in t9Tables) {
                appendLine("  - $t")
            }
            appendLine("...")
        }
        return writeTextIfChanged(File(sharedDir, T9_DICT_RELATIVE_PATH), t9Yaml)
    }

    /**
     * Unified `.custom.yaml` generator for all 8 built-in Pinyin / T9 / Shuangpin schemas:
     * merges `librime-octagram` grammar scoring AND collision-free Fuzzy Pinyin `speller/algebra`
     * rules into a single deterministic `$schema.custom.yaml` file so neither feature overwrites
     * the other. Also cleans up any shadowing `userDir/$schema.custom.yaml`.
     */
    fun syncGrammarPatches(
        activeModelId: String?,
        fuzzyConfig: FuzzyPinyinConfig = currentFuzzyPinyinConfig,
        pinyinTypoCorrectionEnabled: Boolean = currentPinyinTypoCorrectionEnabled,
        pinyinTypoDisabledRuleIds: Collection<String> = currentPinyinTypoDisabledRuleIds
    ): Boolean {
        currentFuzzyPinyinConfig = fuzzyConfig
        currentPinyinTypoCorrectionEnabled = pinyinTypoCorrectionEnabled
        val normalizedDisabled = com.typefree.core.ime.enhancer.PinyinTypoCorrectionCatalog.normalizeRuleIds(pinyinTypoDisabledRuleIds)
        currentPinyinTypoDisabledRuleIds = normalizedDisabled
        val targetSchemas = listOf("rime_ice", "t9") + DoublePinyinLayout.ALL_SCHEMA_IDS
        val cleanId = activeModelId?.trim()?.takeIf { it.isNotEmpty() && File(sharedDir, "$it.gram").isFile }
        val fuzzyRules = FuzzyPinyinAlgebraBuilder.buildFuzzyRules(fuzzyConfig)
        var anyMutated = false

        for (schema in targetSchemas) {
            val staleUserCustom = File(userDir, "$schema.custom.yaml")
            if (staleUserCustom.exists()) {
                if (runCatching { staleUserCustom.delete() }.getOrDefault(false)) {
                    anyMutated = true
                }
            }
            val needsTypoOverride = (schema == "rime_ice" && (!pinyinTypoCorrectionEnabled || normalizedDisabled.isNotEmpty()))
            val customFile = File(sharedDir, "$schema.custom.yaml")
            if (cleanId == null && fuzzyRules.isEmpty() && !needsTypoOverride) {
                if (customFile.exists() && runCatching { customFile.delete() }.getOrDefault(false)) {
                    anyMutated = true
                }
            } else {
                val baseSchemaFile = File(sharedDir, "$schema.schema.yaml")
                val mergedAlgebra = if ((fuzzyRules.isNotEmpty() || needsTypoOverride) && baseSchemaFile.isFile) {
                    val rawBaseAlgebra = FuzzyPinyinAlgebraBuilder.extractBaseSpellerAlgebra(
                        baseSchemaFile.readText(Charsets.UTF_8)
                    )
                    val effectiveBaseAlgebra = if (schema == "rime_ice") {
                        FuzzyPinyinAlgebraBuilder.filterFullPinyinTypoCorrectionRules(
                            rawBaseAlgebra,
                            typoCorrectionEnabled = pinyinTypoCorrectionEnabled,
                            disabledRuleIds = normalizedDisabled
                        )
                    } else {
                        rawBaseAlgebra
                    }
                    FuzzyPinyinAlgebraBuilder.mergeAlgebraWithFuzzyRules(effectiveBaseAlgebra, fuzzyRules)
                } else {
                    emptyList()
                }
                if (cleanId == null && mergedAlgebra.isEmpty()) {
                    if (customFile.exists() && runCatching { customFile.delete() }.getOrDefault(false)) {
                        anyMutated = true
                    }
                    continue
                }
                val patchYaml = buildString {
                    appendLine("# Auto-managed by TypeFree RimeDataManager (unified octagram + fuzzy pinyin)")
                    appendLine("patch:")
                    if (cleanId != null) {
                        val (baseMaxLen, baseMinLen) = when {
                            cleanId.contains("-bgc", ignoreCase = true) -> 2 to 2
                            cleanId.contains("-bgw", ignoreCase = true) -> 4 to 3
                            else -> 5 to 2
                        }
                        // Narrow T9 grammar beam width to avoid exponential Poet::MakeSentence stalls on
                        // long 20–30 digit T9 compositions (each digit fans out to 3–4 letters).
                        val collocationMaxLen = if (schema == "t9") minOf(baseMaxLen, 3) else baseMaxLen
                        val collocationMinLen = if (schema == "t9") 2 else baseMinLen
                        val maxHomophones = if (schema == "t9") 2 else 7
                        val maxHomographs = if (schema == "t9") 2 else 7
                        appendLine("  grammar:")
                        appendLine("    language: $cleanId")
                        appendLine("    collocation_max_length: $collocationMaxLen")
                        appendLine("    collocation_min_length: $collocationMinLen")
                        appendLine("    collocation_penalty: -12")
                        appendLine("    non_collocation_penalty: -12")
                        appendLine("    weak_collocation_penalty: -24")
                        appendLine("    rear_penalty: -18")
                        appendLine("  translator/contextual_suggestions: true")
                        appendLine("  translator/max_homophones: $maxHomophones")
                        appendLine("  translator/max_homographs: $maxHomographs")
                    }
                    if (mergedAlgebra.isNotEmpty()) {
                        appendLine("  speller/algebra:")
                        for (rule in mergedAlgebra) {
                            appendLine("    - $rule")
                        }
                    }
                }
                sharedDir.mkdirs()
                if (writeTextIfChanged(customFile, patchYaml)) {
                    anyMutated = true
                }
            }
        }
        return anyMutated
    }

    /**
     * Applies updated [FuzzyPinyinConfig] across all 8 built-in Pinyin / T9 / Shuangpin schemas,
     * invalidating ONLY the 8 built-in `.prism.bin` + `.schema.yaml` build outputs (preserving
     * `rime_ice.table.bin` and precompiled `flypy.*.bin`) before redeploying the active schema.
     */
    fun applyFuzzyPinyinConfigSync(
        config: FuzzyPinyinConfig,
        activeScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY,
        pinyinTypoCorrectionEnabled: Boolean = currentPinyinTypoCorrectionEnabled,
        pinyinTypoDisabledRuleIds: Collection<String> = currentPinyinTypoDisabledRuleIds
    ): RimeDeploymentState = synchronized(deployLock) {
        val t0 = System.currentTimeMillis()
        val fuzzyRulesChanged = !config.hasSameEngineRules(currentFuzzyPinyinConfig)
        val normalizedDisabled = com.typefree.core.ime.enhancer.PinyinTypoCorrectionCatalog.normalizeRuleIds(pinyinTypoDisabledRuleIds)
        currentFuzzyPinyinConfig = config
        currentPinyinTypoCorrectionEnabled = pinyinTypoCorrectionEnabled
        currentPinyinTypoDisabledRuleIds = normalizedDisabled
        try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            if (!File(sharedDir, "rime_ice.schema.yaml").isFile) {
                extractBuiltInAssetsIfNeeded(forceOverwrite = false)
                ensurePrecompiledXiaoheBinariesPresent()
            }
            syncGrammarPatches(installedGrammarModelId(), config, pinyinTypoCorrectionEnabled, normalizedDisabled)
            if (fuzzyRulesChanged) {
                invalidateBuiltInPinyinPrismsOnly()
            } else {
                invalidateRimeIcePrismOnly()
            }

            val targetSchema = resolveTargetSchemaId(activeScheme, doublePinyinLayout)
            val isPinyinTarget = activeScheme == InputScheme.RIME_PINYIN ||
                activeScheme == InputScheme.RIME_T9_PINYIN ||
                activeScheme == InputScheme.RIME_DOUBLE_PINYIN_FLYPY
            if (!isPinyinTarget && isSchemeHandledByEnhancedEngine(activeScheme)) {
                ensureDefaultCustomYaml(sharedDir, primarySchemaId = targetSchema)
                if (isReady &&
                    rimeBridge.activeSchemaId == targetSchema &&
                    activeSchemaProfile.schemaId == targetSchema
                ) {
                    val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    val ready = buildReadyState(
                        wordCount = rimeBridge.wordCount,
                        deployDurationMs = elapsed,
                        activeSchemaIdOverride = targetSchema
                    )
                    _deploymentState.value = ready
                    _metadataVersion.value++
                    return@synchronized ready
                }
                val activated = activateEnhancedSchemeSync(activeScheme)
                if (activated || !rimeBridge.isNativeLoaded) {
                    val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    val ready = buildReadyState(
                        wordCount = rimeBridge.wordCount,
                        deployDurationMs = elapsed,
                        activeSchemaIdOverride = targetSchema
                    )
                    _deploymentState.value = ready
                    _metadataVersion.value++
                    return@synchronized ready
                }
            }
            prepareTargetSchemaBeforeDeployLocked(targetSchema)
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            val deployed = rimeBridge.deploy(targetSchema)
            if (deployed) {
                syncUpgradedPrecompiledPrismBackToShared(targetSchema)
            }
            val selected = rimeBridge.selectSchema(targetSchema)
            refreshEnhancedMetadataFromDir(sharedDir, targetSchema)
            if ((!deployed && !selected) && rimeBridge.isNativeLoaded) {
                throw IllegalStateException("librime 部署未完成 ($targetSchema)")
            }

            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed,
                activeSchemaIdOverride = targetSchema
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            val err = RimeDeploymentState.Error(e.message ?: "更新模糊音规则失败")
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            err
        }
    }

    suspend fun applyFuzzyPinyinConfig(
        config: FuzzyPinyinConfig,
        activeScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY,
        pinyinTypoCorrectionEnabled: Boolean = currentPinyinTypoCorrectionEnabled,
        pinyinTypoDisabledRuleIds: Collection<String> = currentPinyinTypoDisabledRuleIds
    ): RimeDeploymentState = withContext(Dispatchers.IO) {
        applyFuzzyPinyinConfigSync(config, activeScheme, doublePinyinLayout, pinyinTypoCorrectionEnabled, pinyinTypoDisabledRuleIds)
    }

    private fun invalidateRimeIcePrismOnly() {
        val buildDirs = listOf(File(userDir, "build"), File(sharedDir, "build"))
        for (dir in buildDirs) {
            if (!dir.isDirectory) continue
            runCatching { File(dir, "rime_ice.prism.bin").delete() }
            runCatching { File(dir, "rime_ice.schema.yaml").delete() }
        }
    }

    private fun invalidateT9PrismOnly() {
        val buildDirs = listOf(File(userDir, "build"), File(sharedDir, "build"))
        for (dir in buildDirs) {
            if (!dir.isDirectory) continue
            runCatching { File(dir, "t9.prism.bin").delete() }
            runCatching { File(dir, "t9.schema.yaml").delete() }
        }
    }

    private fun invalidateBuiltInPinyinPrismsOnly() {
        val targetSchemas = listOf("rime_ice", "t9") + DoublePinyinLayout.ALL_SCHEMA_IDS
        val buildDirs = listOf(File(userDir, "build"), File(sharedDir, "build"))
        for (dir in buildDirs) {
            if (!dir.isDirectory) continue
            for (sid in targetSchemas) {
                runCatching { File(dir, "$sid.prism.bin").delete() }
                runCatching { File(dir, "$sid.schema.yaml").delete() }
            }
        }
    }

    private fun clearSchemaYamlBuildCache() {
        val dirs = listOf(File(userDir, "build"), File(sharedDir, "build"))
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            dir.listFiles().orEmpty().forEach { f ->
                if (f.name.endsWith(".yaml")) {
                    runCatching { f.delete() }
                }
            }
        }
    }

    fun restoreDefaultRimeDataSync(
        scheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): RimeDeploymentState {
        File(sharedDir, FULL_DICT_MARKER_FILENAME).delete()
        File(sharedDir, CUSTOM_SCHEMA_META_FILENAME).delete()
        File(sharedDir, CUSTOM_SCHEMA_ID_FILENAME).delete()
        val builtinSet = BUILTIN_ASSET_FILES.toSet()
        sharedDir.listFiles().orEmpty().forEach { f ->
            if (f.isFile && f.name !in builtinSet) {
                f.delete()
            }
        }
        val cnDictsDir = File(sharedDir, "cn_dicts")
        if (cnDictsDir.exists()) {
            cnDictsDir.walkBottomUp().forEach { f ->
                if (f != cnDictsDir) {
                    val rel = f.relativeTo(sharedDir).invariantSeparatorsPath
                    if (f.isFile && rel !in builtinSet) {
                        f.delete()
                    } else if (f.isDirectory && f.listFiles().isNullOrEmpty()) {
                        f.delete()
                    }
                }
            }
        }
        File(sharedDir, "lua").deleteRecursively()
        File(sharedDir, "opencc").deleteRecursively()
        syncGrammarPatches(null)
        invalidateCompiledTableFiles()
        extractBuiltInAssetsIfNeeded(forceOverwrite = true)
        ensurePrecompiledXiaoheBinariesPresent()
        syncRimeIceDictYaml()
        val res = deployDefaultSync(scheme, doublePinyinLayout)
        _metadataVersion.value++
        return res
    }

    suspend fun restoreDefaultRimeData(
        scheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): RimeDeploymentState {
        return withContext(Dispatchers.IO) {
            restoreDefaultRimeDataSync(scheme, doublePinyinLayout)
        }
    }

    private fun invalidateCompiledTableFiles() {
        // Never wipe precompiled binaries stored in `sharedDir/build/` (e.g. official Xiaohe `flypy.table.bin`
        // that has no `.dict.yaml` source). Only invalidate compiled outputs in `userDir/build/` and then
        // re-mirror any precompiled `sharedDir/build/*.bin` back into `userDir/build/`.
        val userBuildDir = File(userDir, "build")
        if (userBuildDir.exists()) {
            userBuildDir.listFiles().orEmpty().forEach { f ->
                if (f.name.endsWith(".bin") || f.name.endsWith(".yaml")) {
                    runCatching { f.delete() }
                }
            }
        }
        val sharedBuildDir = File(sharedDir, "build")
        if (sharedBuildDir.exists()) {
            sharedBuildDir.listFiles().orEmpty().forEach { f ->
                if (f.name.endsWith(".yaml")) {
                    runCatching { f.delete() }
                }
            }
            syncPrecompiledBinariesToUserBuild(sharedBuildDir)
        }
    }

    /**
     * Self-healing guard for precompiled Xiaohe bundles (`flypy.table.bin` without `flypy.dict.yaml`):
     * guarantees `shared/build/flypy.{table,prism,reverse}.bin` and `user/build/flypy.*.bin` exist
     * even after full `rime_ice` downloads, schema imports, or interrupted upgrades.
     */
    private fun ensurePrecompiledXiaoheBinariesPresent() {
        if (!File(sharedDir, "flypy.schema.yaml").exists()) return
        if (File(sharedDir, "flypy.dict.yaml").exists()) return
        val precompiledNames = listOf(
            "build/flypy.table.bin",
            "build/flypy.prism.bin",
            "build/flypy.reverse.bin"
        )
        val ctx = appContext
        if (ctx != null) {
            for (rel in precompiledNames) {
                val target = File(sharedDir, rel)
                if (!target.exists() || target.length() == 0L) {
                    target.parentFile?.mkdirs()
                    runCatching {
                        ctx.assets.open("rime/$rel").use { input ->
                            FileOutputStream(target).use { output -> input.copyTo(output) }
                        }
                    }
                }
            }
        }
        val sharedTable = File(sharedDir, "build/flypy.table.bin")
        val userTable = File(userDir, "build/flypy.table.bin")
        val sharedPrism = File(sharedDir, "build/flypy.prism.bin")
        val userPrism = File(userDir, "build/flypy.prism.bin")
        if (sharedTable.isFile && sharedTable.length() > 0L) {
            val tableNeedsSync = !userTable.isFile || userTable.length() != sharedTable.length()
            val prismNeedsSync = isCompatibleRimePrismBinary(sharedPrism) && !isCompatibleRimePrismBinary(userPrism)
            if (tableNeedsSync || prismNeedsSync) {
                syncPrecompiledBinariesToUserBuild(File(sharedDir, "build"))
            }
        }
    }

    /**
     * Dual-track `.zip` schema package import (5.1 Plain `.dict.yaml` Staging Compile +
     * 5.2 Precompiled `build/<schema>.table.bin` Passthrough with 702-slot JNI dynamic probing).
     */
    fun importEnhancedSchemaPackageSync(
        zipInputStream: InputStream,
        taskId: String? = null
    ): SchemaImportResult {
        val t0 = System.currentTimeMillis()
        return try {
            _deploymentState.value = RimeDeploymentState.Deploying(0.50f, "正在导入并校验方案包…", taskId = taskId)
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)

            val stagingRoot = File(appContext?.cacheDir ?: File(sharedDir.parentFile, "cache"), "schema_staging")
            val schemasRoot = File(sharedDir.parentFile ?: sharedDir, "schemas")
            val batchProber = object : RimeCodeProber {
                override fun probeCandidates(code: String, maxCount: Int): List<String> =
                    rimeBridge.probeCandidatesForCode(code, maxCount)

                override fun probeBatch(codes: List<String>, maxCount: Int): List<List<String>> =
                    rimeBridge.probeBatchCandidatesForCodes(codes, maxCount)
            }
            val importer = SchemaPackageImporter(
                stagingParentDir = stagingRoot,
                targetSchemasRootDir = schemasRoot,
                stagingCompiler = { dir, sid ->
                    val openccSrc = File(sharedDir, "opencc")
                    val stagedOpencc = File(dir, "opencc")
                    val copiedOpencc = if (openccSrc.exists() && openccSrc.isDirectory && !stagedOpencc.exists()) {
                        openccSrc.copyRecursively(stagedOpencc, overwrite = true)
                        true
                    } else {
                        false
                    }
                    val sharedDefault = File(sharedDir, "default.yaml")
                    val stagedDefault = File(dir, "default.yaml")
                    if (sharedDefault.exists()) {
                        sharedDefault.copyTo(stagedDefault, overwrite = true)
                    }
                    ensureDefaultCustomYaml(dir, primarySchemaId = sid)
                    try {
                        rimeBridge.initialize(dir.absolutePath, userDir.absolutePath)
                        if (rimeBridge.isNativeLoaded) rimeBridge.deploy(sid) else true
                    } finally {
                        if (copiedOpencc) stagedOpencc.deleteRecursively()
                        runCatching { stagedDefault.delete() }
                        runCatching { File(dir, "default.custom.yaml").delete() }
                    }
                },
                codeProberFactory = { dir, sid ->
                    val openccSrc = File(sharedDir, "opencc")
                    val stagedOpencc = File(dir, "opencc")
                    val copiedOpencc = if (openccSrc.exists() && openccSrc.isDirectory && !stagedOpencc.exists()) {
                        openccSrc.copyRecursively(stagedOpencc, overwrite = true)
                        true
                    } else {
                        false
                    }
                    val sharedDefault = File(sharedDir, "default.yaml")
                    val stagedDefault = File(dir, "default.yaml")
                    if (sharedDefault.exists() && !stagedDefault.exists()) {
                        sharedDefault.copyTo(stagedDefault, overwrite = true)
                    }
                    syncPrecompiledBinariesToUserBuild(File(dir, "build"))
                    ensureDefaultCustomYaml(dir, primarySchemaId = sid)
                    rimeBridge.initialize(dir.absolutePath, userDir.absolutePath)
                    if (rimeBridge.isNativeLoaded) {
                        // Reuse existing build/<sid>.table.bin and auto-upgrade legacy prism v3 -> v5
                        rimeBridge.deploy(sid)
                    } else {
                        rimeBridge.selectSchema(sid)
                    }
                    if (copiedOpencc) runCatching { stagedOpencc.deleteRecursively() }
                    batchProber
                }
            )
            val result = importer.importZip(zipInputStream)
            if (result.importMode == ImportMode.PRECOMPILED_BIN) {
                // Remove stale plain-text dict & brief snapshot from earlier installs so librime reuses the imported official table.bin
                runCatching { File(sharedDir, "${result.schemaId}.dict.yaml").delete() }
                runCatching { File(sharedDir, "${result.schemaId}.brief.idx").delete() }
            }
            // Sync imported schema files into active sharedDir without invalidating staging or precompiled build/*.bin
            result.installedDir.walkTopDown().filter { it.isFile }.forEach { src ->
                val rel = src.relativeTo(result.installedDir).invariantSeparatorsPath
                val dst = File(sharedDir, rel)
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
            if (result.schemaId == "pinyin_simp") {
                val psSchema = File(sharedDir, "pinyin_simp.schema.yaml")
                if (psSchema.isFile && ensureSimplifierInPinyinSimpSchema(psSchema)) {
                    runCatching { File(userDir, "build/pinyin_simp.schema.yaml").delete() }
                }
            }
            prepareEnhancedSubDictsBeforeDeploy(result.schemaId)
            ensureDefaultCustomYaml(sharedDir, primarySchemaId = result.schemaId)
            if (result.importMode == ImportMode.PRECOMPILED_BIN) {
                syncPrecompiledBinariesToUserBuild(File(result.installedDir, "build"))
                rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
                if (rimeBridge.isNativeLoaded) {
                    // Preserves official primary table.bin (`reuse existing table`) while upgrading prism v3 -> v5 & compiling schema YAML
                    if (rimeBridge.deploy(result.schemaId)) {
                        syncUpgradedPrecompiledPrismBackToShared(result.schemaId)
                    }
                } else {
                    rimeBridge.selectSchema(result.schemaId)
                }
            } else {
                rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
                rimeBridge.deploy(result.schemaId)
            }
            activeSchemaProfile = result.profile.copy(
                directCommandsEnabled = result.profile.schemaId == "flypy" && result.profile.directCommandsEnabled
            )
            activeBriefIndex = result.briefIndex
            activeSymbolTrie = result.quickSymbolTrie
            activeReverseLookupMap = emptyMap()
            refreshReverseLookupFromDir(sharedDir, result.profile.reverseLookupDict)
            File(sharedDir, CUSTOM_SCHEMA_META_FILENAME).writeText(result.displayName, Charsets.UTF_8)
            File(sharedDir, CUSTOM_SCHEMA_ID_FILENAME).writeText(result.schemaId, Charsets.UTF_8)
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            _deploymentState.value = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed,
                customSchemaName = result.displayName,
                activeSchemaIdOverride = result.schemaId
            )
            _metadataVersion.value++
            result
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val friendlyMsg = if (e is OutOfMemoryError) {
                "方案包词库体积过大导致内存不足，请使用精简或预编译词库包重试"
            } else {
                e.message ?: "导入方案包失败"
            }
            _deploymentState.value = RimeDeploymentState.Error(friendlyMsg, taskId = taskId)
            ensureBuiltInFallbackEngineOperational()
            if (e is Exception) throw e else throw IllegalStateException(friendlyMsg, e)
        }
    }

    suspend fun importEnhancedSchemaPackage(
        zipInputStream: InputStream,
        taskId: String? = null
    ): SchemaImportResult {
        return withContext(Dispatchers.IO) {
            importEnhancedSchemaPackageSync(zipInputStream, taskId = taskId)
        }
    }

    suspend fun installPresetSchema(context: Context, assetPath: String): SchemaImportResult {
        val fallbackId = File(assetPath).nameWithoutExtension.ifBlank { "preset" }
        return installPresetSchemaFromAsset(context, assetPath, taskId = "schema:$fallbackId")
    }

    private suspend fun installPresetSchemaFromAsset(
        context: Context,
        assetPath: String,
        taskId: String
    ): SchemaImportResult {
        return withContext(Dispatchers.IO) {
            context.assets.open(assetPath).use { stream ->
                importEnhancedSchemaPackageSync(stream, taskId = taskId)
            }
        }
    }

    suspend fun installPresetSchema(
        context: Context,
        preset: PresetSchemaCatalog.PresetSchemaInfo
    ): SchemaImportResult {
        val taskId = "schema:${preset.id.trim().ifBlank { "preset" }}"
        if (preset.assetPath.isNotBlank()) {
            return installPresetSchemaFromAsset(context, preset.assetPath, taskId = taskId)
        }
        throw IllegalArgumentException("方案 ${preset.id} 缺少本地预设包路径")
    }

    fun getShadowDictManager(schemaId: String = activeSchemaProfile.schemaId): ShadowDictManager {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return ShadowDictManager(
            schemaDir = sharedDir,
            schemaId = targetId
        )
    }

    fun getContextTriggerManager(schemaId: String = activeSchemaProfile.schemaId): ContextTriggerDictManager {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return ContextTriggerDictManager(sharedDir, targetId)
    }

    fun importPangMixedDictSync(
        rawText: String,
        schemaId: String = activeSchemaProfile.schemaId,
        overwriteContextRules: Boolean = false
    ): PangWorkspaceApplyReport {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val directRegistry = UserDirectCommandRegistry(sharedDir)
        val report = ContextTriggerDictManager.importMixedDictIntoWorkspace(
            rawText = rawText,
            schemaDir = sharedDir,
            schemaId = targetId,
            contextManager = ContextTriggerDictManager(sharedDir, targetId),
            directCommandRegistry = directRegistry,
            currentSymbolTrie = activeSymbolTrie,
            overwriteContextRules = overwriteContextRules
        )
        val updatedTrie = report.updatedSymbolTrie
        if (updatedTrie != null) {
            saveQuickSymbolsTrie(updatedTrie, targetId)
        }
        if (report.ok) {
            if (appContext != null) {
                runCatching { com.typefree.ime.TypeFreeApp.instance.userDirectCommandRegistry.loadFromDisk() }
            }
            refreshExternalFileSignatures()
            _metadataVersion.value++
        }
        return report
    }

    fun clearContextTriggerRulesSync(schemaId: String = activeSchemaProfile.schemaId) {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        ContextTriggerDictManager(sharedDir, targetId).clearAll()
        refreshExternalFileSignatures()
        _metadataVersion.value++
    }

    fun updateContextTriggerRuleSync(
        schemaId: String = activeSchemaProfile.schemaId,
        orderIndex: Int,
        expectedRawLine: String?,
        newRawLine: String
    ) {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        ContextTriggerDictManager(sharedDir, targetId).updateRule(
            orderIndex = orderIndex,
            expectedRawLine = expectedRawLine,
            newRawLine = newRawLine
        )
        refreshExternalFileSignatures()
        _metadataVersion.value++
    }

    fun removeContextTriggerRuleSync(
        schemaId: String = activeSchemaProfile.schemaId,
        orderIndex: Int,
        expectedRawLine: String?
    ): Boolean {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val removed = ContextTriggerDictManager(sharedDir, targetId).removeRule(
            orderIndex = orderIndex,
            expectedRawLine = expectedRawLine
        )
        if (removed) {
            refreshExternalFileSignatures()
            _metadataVersion.value++
        }
        return removed
    }

    fun exportContextTriggerSourceSync(schemaId: String = activeSchemaProfile.schemaId): String {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return ContextTriggerDictManager(sharedDir, targetId).exportSourceText()
    }

    fun saveContextTriggerSourceSync(
        schemaId: String = activeSchemaProfile.schemaId,
        rawText: String
    ): com.typefree.core.ime.enhancer.ContextTriggerTextSaveResult {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val res = ContextTriggerDictManager(sharedDir, targetId).saveSourceTextStrict(rawText)
        if (res.ok) {
            refreshExternalFileSignatures()
            _metadataVersion.value++
        }
        return res
    }

    private val externalSigLock = Any()
    private val trackedExternalFileSigs = HashMap<String, String>()
    @Volatile
    private var externalSigsInitialized: Boolean = false

    private fun collectTrackedPlainLexiconFiles(): List<File> {
        val out = ArrayList<File>(16)
        if (sharedDir.isDirectory) {
            sharedDir.listFiles().orEmpty().forEach { f ->
                if (!f.isFile) return@forEach
                val n = f.name
                if (n.endsWith("_top.txt") || n.endsWith("_user.txt") || n.endsWith(".context_triggers.txt")) {
                    out.add(f)
                }
            }
            File(sharedDir, "ext").listFiles().orEmpty().forEach { f ->
                if (f.isFile && f.name.endsWith(".dict.yaml", ignoreCase = true)) out.add(f)
            }
            File(sharedDir, "cn_dicts").listFiles().orEmpty().forEach { f ->
                if (f.isFile && f.name.startsWith("user_") && f.name.endsWith(".dict.yaml", ignoreCase = true)) out.add(f)
            }
        }
        return out
    }

    fun refreshExternalFileSignatures() {
        synchronized(externalSigLock) {
            trackedExternalFileSigs.clear()
            for (f in collectTrackedPlainLexiconFiles()) {
                trackedExternalFileSigs[f.absolutePath] = "${f.lastModified()}:${f.length()}"
            }
            externalSigsInitialized = true
        }
    }

    /**
     * Checks whether any plain-text lexicon file in `files/rime/shared` was edited externally
     * (e.g. via `TypeFreeLexiconDocumentsProvider` in MT Manager / Files app) and hot-reloads
     * changed files automatically on `onStartInput`.
     */
    fun checkAndReloadExternalLexiconChangesSync(
        currentScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): Boolean {
        val changedFiles = ArrayList<File>()
        synchronized(externalSigLock) {
            if (!externalSigsInitialized) {
                refreshExternalFileSignatures()
                return false
            }
            val currentFiles = collectTrackedPlainLexiconFiles()
            val seenPaths = HashSet<String>(currentFiles.size)
            for (f in currentFiles) {
                val p = f.absolutePath
                seenPaths.add(p)
                val sig = "${f.lastModified()}:${f.length()}"
                if (trackedExternalFileSigs[p] != sig) {
                    changedFiles.add(f)
                }
            }
            val deleted = trackedExternalFileSigs.keys.filter { it !in seenPaths }
            for (d in deleted) {
                changedFiles.add(File(d))
            }
        }
        if (changedFiles.isEmpty()) return false

        var needPinyinRedeploy = false
        var needCodetableRedeploy = false
        var anyMemoryReload = false
        val activeId = activeSchemaProfile.schemaId.ifBlank { "flypy" }

        for (file in changedFiles) {
            val n = file.name
            when {
                n.endsWith(".context_triggers.txt") -> {
                    val schema = n.removeSuffix(".context_triggers.txt")
                    val (reloaded, _) = ContextTriggerDictManager(sharedDir, schema).reloadIfModifiedExternally(force = true)
                    if (reloaded) anyMemoryReload = true
                }
                n.endsWith("_top.txt") || n.endsWith("_user.txt") -> {
                    if (file.isFile) {
                        runCatching {
                            val bytes = file.readBytes()
                            val utf8 = ContextTriggerDictManager.decodeTextAutoCharset(bytes)
                                .removePrefix("\uFEFF")
                                .replace("\r\n", "\n")
                                .toByteArray(Charsets.UTF_8)
                            if (!bytes.contentEquals(utf8)) file.writeBytes(utf8)
                        }
                    }
                    anyMemoryReload = true
                    if (!n.startsWith("en_personal")) needCodetableRedeploy = true
                }
                file.parentFile?.name == "ext" && n.endsWith(".dict.yaml", ignoreCase = true) -> {
                    val stem = n.removeSuffix(".dict.yaml")
                    if (!file.isFile || SubDictToggleManager.validateAndNormalizeExternalDictFile(file, "ext/$stem", isPinyin = false).first) {
                        if (file.isFile) {
                            getSubDictToggleManager().syncExtDictStableDbAfterEdit("ext/$stem")
                        }
                        anyMemoryReload = true
                        needCodetableRedeploy = true
                    }
                }
                file.parentFile?.name == "cn_dicts" && n.startsWith("user_") && n.endsWith(".dict.yaml", ignoreCase = true) -> {
                    val stem = n.removePrefix("user_").removeSuffix(".dict.yaml")
                    if (!file.isFile || SubDictToggleManager.validateAndNormalizeExternalDictFile(file, "cn_dicts/user_$stem", isPinyin = true).first) {
                        needPinyinRedeploy = true
                    }
                }
            }
        }

        refreshExternalFileSignatures()
        if (anyMemoryReload) {
            _metadataVersion.value++
        }
        if (needPinyinRedeploy) {
            synchronized(deployLock) {
                syncRimeIceDictYaml()
                invalidateCompiledTableFiles()
                if (isReady) {
                    runCatching { deployDefaultSync(currentScheme, doublePinyinLayout) }
                }
                _metadataVersion.value++
            }
        } else if (needCodetableRedeploy && isReady) {
            runCatching {
                SubDictToggleManager(sharedDir, userDir).syncPreparedFilesForSchema(activeId)
                reloadActiveEnhancedSchemaSync(activeId)
            }
        }
        return anyMemoryReload || needPinyinRedeploy || needCodetableRedeploy
    }

    private fun resolveEditableCustomDictFile(isPinyin: Boolean, dictIdOrStem: String): File? {
        return if (isPinyin) {
            val cleanStem = dictIdOrStem.trim().removePrefix("user_").removeSuffix(".dict.yaml")
            if (cleanStem.isEmpty() || cleanStem.contains('/') || cleanStem.contains('\\') || cleanStem.contains("..")) return null
            File(sharedDir, "cn_dicts/user_$cleanStem.dict.yaml").takeIf { it.isFile }
        } else {
            getSubDictToggleManager().resolveEditableExtDictFile(dictIdOrStem)
        }
    }

    fun readCustomDictEditableSourceSync(
        isPinyin: Boolean,
        dictIdOrStem: String
    ): SubDictToggleManager.EditableDictSourcePayload {
        val file = resolveEditableCustomDictFile(isPinyin, dictIdOrStem)
            ?: return SubDictToggleManager.EditableDictSourcePayload(
                ok = false,
                content = "",
                lineCount = 0,
                message = "未找到可编辑的自定义词库文件"
            )
        return SubDictToggleManager.readEditableDictSource(file)
    }

    fun updateCustomDictEntrySync(
        isPinyin: Boolean,
        schemaId: String,
        dictIdOrStem: String,
        lineIndex: Int,
        expectedWord: String,
        newWord: String,
        newCode: String,
        newWeight: String?,
        currentScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): Boolean {
        val file = resolveEditableCustomDictFile(isPinyin, dictIdOrStem) ?: return false
        val ok = SubDictToggleManager.updateDictFileEntry(
            file = file,
            lineIndex = lineIndex,
            expectedWord = expectedWord,
            newWord = newWord,
            newCode = newCode,
            newWeight = newWeight,
            isPinyin = isPinyin
        )
        if (!ok) return false
        applyCustomDictPostEditSync(isPinyin, schemaId, dictIdOrStem, currentScheme, doublePinyinLayout)
        return true
    }

    fun removeCustomDictEntrySync(
        isPinyin: Boolean,
        schemaId: String,
        dictIdOrStem: String,
        lineIndex: Int,
        expectedWord: String,
        currentScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): Boolean {
        val file = resolveEditableCustomDictFile(isPinyin, dictIdOrStem) ?: return false
        val ok = SubDictToggleManager.removeDictFileEntry(
            file = file,
            lineIndex = lineIndex,
            expectedWord = expectedWord
        )
        if (!ok) return false
        applyCustomDictPostEditSync(isPinyin, schemaId, dictIdOrStem, currentScheme, doublePinyinLayout)
        return true
    }

    fun saveCustomDictEditableSourceSync(
        isPinyin: Boolean,
        schemaId: String,
        dictIdOrStem: String,
        rawText: String,
        currentScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): Pair<Boolean, String> {
        val file = resolveEditableCustomDictFile(isPinyin, dictIdOrStem)
            ?: return false to "未找到可编辑的自定义词库文件"
        val defaultName = if (isPinyin) {
            val cleanStem = dictIdOrStem.trim().removePrefix("user_").removeSuffix(".dict.yaml")
            "cn_dicts/user_$cleanStem"
        } else {
            val cleanStem = dictIdOrStem.trim().removePrefix("ext/").removeSuffix(".dict.yaml")
            "ext/$cleanStem"
        }
        val (ok, msg) = SubDictToggleManager.saveEditableDictSourceStrict(
            file = file,
            rawText = rawText,
            defaultDictName = defaultName,
            isPinyin = isPinyin
        )
        if (ok) {
            applyCustomDictPostEditSync(isPinyin, schemaId, dictIdOrStem, currentScheme, doublePinyinLayout)
        }
        return ok to msg
    }

    private fun applyCustomDictPostEditSync(
        isPinyin: Boolean,
        schemaId: String,
        dictIdOrStem: String,
        currentScheme: InputScheme,
        doublePinyinLayout: DoublePinyinLayout
    ) {
        if (isPinyin) {
            synchronized(deployLock) {
                syncRimeIceDictYaml()
                invalidateCompiledTableFiles()
                refreshExternalFileSignatures()
                if (isReady) {
                    runCatching { deployDefaultSync(currentScheme, doublePinyinLayout) }
                }
                _metadataVersion.value++
            }
        } else {
            val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
            val extName = if (dictIdOrStem.trim().startsWith("ext/")) dictIdOrStem.trim() else "ext/${dictIdOrStem.trim()}"
            getSubDictToggleManager().syncExtDictStableDbAfterEdit(extName)
            refreshExternalFileSignatures()
            _metadataVersion.value++
            if (isReady && (rimeBridge.activeSchemaId == targetId || activeSchemaProfile.schemaId == targetId)) {
                runCatching { reloadActiveEnhancedSchemaSync(targetId) }
            }
        }
    }

    /**
     * Parses a Duoduo/Pang `$cmd(...)` or `$ddcmd(...)` phrase input and saves it into
     * `sharedDir/direct_commands.yaml` scoped to `schemaId`.
     * Returns `null` if `rawWord` is a regular phrase (not a `$cmd`/`$ddcmd` expression).
     */
    fun tryUpsertDirectCommandFromPhraseInput(
        rawWord: String,
        rawCode: String,
        schemaId: String = activeSchemaProfile.schemaId
    ): DdcmdParseResult? {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val parsed = DdcmdCompatibilityParser.tryParseCmdPhraseInput(
            rawWord = rawWord,
            rawCode = rawCode,
            defaultScope = CommandScope.SCHEMA_BOUND,
            boundSchemaId = targetId
        ) ?: return null
        if (parsed is DdcmdParseResult.Accepted) {
            if (!AndroidDirectCommandPolicy.isMobileExecutable(parsed.command)) {
                return DdcmdParseResult.Rejected(
                    rawLine = rawWord,
                    code = parsed.command.code,
                    label = parsed.command.label,
                    reason = "该直通命令仅支持桌面端（macOS / Windows），手机端仅支持文本模板、网页直达、输入开关与安全编辑动作"
                )
            }
            val registry = UserDirectCommandRegistry(sharedDir)
            val saved = registry.upsert(parsed.command, persist = true)
            if (!saved) {
                return DdcmdParseResult.Rejected(
                    rawLine = rawWord,
                    code = parsed.command.code,
                    label = parsed.command.label,
                    reason = "直通命令校验未通过，未能保存"
                )
            }
            if (appContext != null) {
                runCatching { com.typefree.ime.TypeFreeApp.instance.userDirectCommandRegistry.loadFromDisk() }
            }
            _metadataVersion.value++
        }
        return parsed
    }

    fun getUserPhraseEditor(schemaId: String = activeSchemaProfile.schemaId): CustomUserPhraseFileEditor {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return CustomUserPhraseFileEditor(
            schemaDir = sharedDir,
            schemaId = targetId
        )
    }

    fun removePersonalEnglishWord(word: String): Boolean {
        val clean = word.trim()
        if (clean.isEmpty()) return false
        val enStore = com.typefree.core.ime.enhancer.UserEnglishLexiconStore(
            sharedDir = sharedDir
        )
        val removed = enStore.removeAndTombstoneWord(clean)
        if (removed) {
            _metadataVersion.value++
        }
        return removed
    }

    private fun buildUserEnglishStoreForAdmin(): com.typefree.core.ime.enhancer.UserEnglishLexiconStore {
        return com.typefree.core.ime.enhancer.UserEnglishLexiconStore(
            sharedDir = sharedDir
        )
    }

    private fun buildPersistentLearnerForAdmin(
        schemaId: String
    ): com.typefree.core.ime.enhancer.PersistentCodetablePhraseLearner {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return com.typefree.core.ime.enhancer.PersistentCodetablePhraseLearner(
            schemaDir = sharedDir,
            schemaId = targetId
        )
    }

    /**
     * Applies hot-reload for personal lexicon edits (`_top.txt`, `_user.txt`, `*.temp_phrases.tsv`,
     * `en_personal_user.txt`, `en_personal.staging.tsv`) without requiring manual redeploy taps.
     */
    fun applyPersonalLexiconHotReloadSync(schemaId: String = activeSchemaProfile.schemaId) {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        refreshExternalFileSignatures()
        if (targetId == "en_personal") {
            _metadataVersion.value++
            return
        }
        runCatching {
            SubDictToggleManager(sharedDir, userDir).syncPreparedFilesForSchema(targetId)
        }
        runCatching {
            File(sharedDir, "$targetId.brief.idx").delete()
        }
        // Increment immediately so active CodetableEnhancedInputEngine reloads runtimeUserWordsByCode & temp pool in <2ms
        _metadataVersion.value++
        val activeNativeId = rimeBridge.activeSchemaId.ifBlank { activeSchemaProfile.schemaId }
        if (rimeBridge.isNativeLoaded && isReady && activeNativeId == targetId) {
            runCatching {
                reloadActiveEnhancedSchemaSync(targetId)
            }
        }
    }

    fun addPersonalPhraseSync(
        schemaId: String,
        word: String,
        code: String,
        isTopPinned: Boolean,
        fallbackReverseMap: Map<String, List<String>> = emptyMap()
    ): String {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val cleanWord = word.trim()
        require(cleanWord.isNotEmpty()) { "词条不能为空" }
        if (targetId == "en_personal") {
            require(com.typefree.core.ime.enhancer.UserEnglishLexiconStore.isValidAsciiAlphaWord(cleanWord)) {
                "个人英文词条需为 3~24 位纯英文字母"
            }
            buildUserEnglishStoreForAdmin().upsertPromotedWord(cleanWord)
            applyPersonalLexiconHotReloadSync("en_personal")
            return cleanWord.lowercase(java.util.Locale.ROOT)
        }
        val resolvedCode = code.trim().lowercase(java.util.Locale.ROOT).ifEmpty {
            derivePhraseCodeForSchema(targetId, cleanWord, fallbackReverseMap).orEmpty()
        }
        require(resolvedCode.isNotEmpty()) { "请输入或推导有效编码" }
        getUserPhraseEditor(targetId).addPhrase(cleanWord, resolvedCode, isTopPinned)
        runCatching { getShadowDictManager(targetId).unblockWord(cleanWord) }
        applyPersonalLexiconHotReloadSync(targetId)
        return resolvedCode
    }

    fun updatePersonalPhraseSync(
        schemaId: String,
        oldWord: String,
        oldCode: String,
        oldIsTopPinned: Boolean,
        newWord: String,
        newCode: String,
        newIsTopPinned: Boolean,
        fallbackReverseMap: Map<String, List<String>> = emptyMap()
    ): String {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val cleanNewWord = newWord.trim()
        require(cleanNewWord.isNotEmpty()) { "词条不能为空" }
        if (targetId == "en_personal") {
            require(com.typefree.core.ime.enhancer.UserEnglishLexiconStore.isValidAsciiAlphaWord(cleanNewWord)) {
                "个人英文词条需为 3~24 位纯英文字母"
            }
            val ok = buildUserEnglishStoreForAdmin().updatePromotedWord(oldWord.trim(), cleanNewWord)
            require(ok) { "未找到原英文词条：${oldWord.trim()}" }
            applyPersonalLexiconHotReloadSync("en_personal")
            return cleanNewWord.lowercase(java.util.Locale.ROOT)
        }
        val resolvedCode = newCode.trim().lowercase(java.util.Locale.ROOT).ifEmpty {
            derivePhraseCodeForSchema(targetId, cleanNewWord, fallbackReverseMap).orEmpty()
        }
        require(resolvedCode.isNotEmpty()) { "请输入或推导有效编码" }
        val ok = getUserPhraseEditor(targetId).updatePhrase(
            oldWord = oldWord.trim(),
            oldCode = oldCode.trim(),
            oldIsTopPinned = oldIsTopPinned,
            newWord = cleanNewWord,
            newCode = resolvedCode,
            newIsTopPinned = newIsTopPinned
        )
        require(ok) { "未找到原词条：${oldWord.trim()}" }
        runCatching { getShadowDictManager(targetId).unblockWord(cleanNewWord) }
        applyPersonalLexiconHotReloadSync(targetId)
        return resolvedCode
    }

    fun removePersonalPhraseSync(
        schemaId: String,
        word: String,
        code: String,
        isTopPinned: Boolean
    ): Boolean {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val r1 = if (targetId == "en_personal") removePersonalEnglishWord(word) else false
        val r2 = getUserPhraseEditor(targetId).removePhrase(word, code, isTopPinned)
        val removed = r1 || r2
        if (removed) {
            applyPersonalLexiconHotReloadSync(targetId)
        }
        return removed
    }

    fun listTempStagingPhrasesSync(
        schemaId: String
    ): List<com.typefree.core.ime.enhancer.PersistentCodetablePhraseLearner.TempPhraseSnapshot> {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return if (targetId == "en_personal") {
            buildUserEnglishStoreForAdmin().listStagingWords().map { s ->
                com.typefree.core.ime.enhancer.PersistentCodetablePhraseLearner.TempPhraseSnapshot(
                    word = s.word,
                    code = s.lowerKey,
                    count = s.count,
                    targetCount = s.targetCount,
                    updatedAtMs = s.updatedAtMs
                )
            }
        } else {
            buildPersistentLearnerForAdmin(targetId).listTempPhrases()
        }
    }

    fun promoteTempStagingPhraseSync(
        schemaId: String,
        word: String,
        code: String,
        isTopPinned: Boolean = false
    ): Boolean {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val ok = if (targetId == "en_personal") {
            buildUserEnglishStoreForAdmin().promoteStagingWordNow(word) != null
        } else {
            val promoted = buildPersistentLearnerForAdmin(targetId).promoteTempPhraseNow(word, code, isTopPinned)
            if (promoted) {
                runCatching { getShadowDictManager(targetId).unblockWord(word.trim()) }
            }
            promoted
        }
        if (ok) {
            applyPersonalLexiconHotReloadSync(targetId)
        }
        return ok
    }

    fun removeTempStagingPhraseSync(
        schemaId: String,
        word: String,
        code: String
    ): Boolean {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val ok = if (targetId == "en_personal") {
            removePersonalEnglishWord(word)
        } else {
            buildPersistentLearnerForAdmin(targetId).removeOrDismissPhrase(word, code.ifBlank { null })
        }
        if (ok) {
            applyPersonalLexiconHotReloadSync(targetId)
        }
        return ok
    }

    fun exportPersonalPhrasesTsvSync(schemaId: String): String {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return if (targetId == "en_personal") {
            buildUserEnglishStoreForAdmin().exportPromotedWordsTsv()
        } else {
            getUserPhraseEditor(targetId).exportPhrasesTsv()
        }
    }

    fun importPersonalPhrasesTsvSync(
        schemaId: String,
        rawText: String,
        defaultIsTopPinned: Boolean,
        fallbackReverseMap: Map<String, List<String>> = emptyMap()
    ): CustomUserPhraseFileEditor.BatchImportResult {
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val res = if (targetId == "en_personal") {
            val enRes = buildUserEnglishStoreForAdmin().importPromotedWordsTsv(rawText)
            CustomUserPhraseFileEditor.BatchImportResult(
                addedTopCount = 0,
                addedUserCount = enRes.addedCount,
                skippedDuplicateCount = enRes.skippedDuplicateCount,
                invalidLineCount = enRes.invalidLineCount
            )
        } else {
            getUserPhraseEditor(targetId).importPhrasesTsv(
                rawText = rawText,
                defaultIsTopPinned = defaultIsTopPinned,
                codeDeriver = { rawWord -> derivePhraseCodeForSchema(targetId, rawWord, fallbackReverseMap) }
            )
        }
        if (res.totalAdded > 0) {
            applyPersonalLexiconHotReloadSync(targetId)
        }
        return res
    }

    fun derivePhraseCodeForSchema(
        schemaId: String,
        word: String,
        fallbackReverseMap: Map<String, List<String>> = emptyMap()
    ): String? {
        val cleanWord = word.trim()
        if (cleanWord.isEmpty()) return null
        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        if (targetId == "en_personal") {
            return if (com.typefree.core.ime.enhancer.UserEnglishLexiconStore.isValidAsciiAlphaWord(cleanWord)) {
                cleanWord.lowercase(java.util.Locale.ROOT)
            } else {
                null
            }
        }
        if (targetId == "rime_ice") {
            val charFile = File(sharedDir, "cn_dicts/8105.dict.yaml")
            val needed = HashSet<String>(cleanWord.length)
            var offset = 0
            var charCount = 0
            while (offset < cleanWord.length) {
                val cp = cleanWord.codePointAt(offset)
                needed.add(cleanWord.substring(offset, offset + Character.charCount(cp)))
                charCount++
                offset += Character.charCount(cp)
            }
            if (charCount < 2) return null
            val found = HashMap<String, String>(needed.size)
            if (charFile.isFile) {
                runCatching {
                    charFile.forEachLine(Charsets.UTF_8) { raw ->
                        if (found.size == needed.size) return@forEachLine
                        val trimmed = raw.trim()
                        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed == "---" || trimmed == "...") return@forEachLine
                        val parts = raw.split('\t')
                        if (parts.size < 2) return@forEachLine
                        val ch = parts[0].trim()
                        if (ch in needed && !found.containsKey(ch)) {
                            val py = parts[1].trim().lowercase(java.util.Locale.ROOT).filter { it in 'a'..'z' }
                            if (py.isNotEmpty()) found[ch] = py
                        }
                    }
                }
            }
            if (found.size < needed.size) return null
            val sb = StringBuilder(cleanWord.length * 4)
            var cur = 0
            while (cur < cleanWord.length) {
                val cp = cleanWord.codePointAt(cur)
                val ch = cleanWord.substring(cur, cur + Character.charCount(cp))
                sb.append(found[ch] ?: return null)
                cur += Character.charCount(cp)
            }
            return sb.toString()
        }
        val meta = com.typefree.core.ime.enhancer.RimeDictTableParser.loadSchemaDictMetadataFromDir(sharedDir, targetId)
        val reverseMap = when {
            targetId == activeSchemaProfile.schemaId && activeReverseLookupMap.isNotEmpty() -> activeReverseLookupMap
            meta != null && meta.reverseLookupMap.isNotEmpty() -> meta.reverseLookupMap
            else -> fallbackReverseMap
        }
        val secondaryReverseMap = when {
            meta != null && meta.reverseLookupMap.isNotEmpty() && reverseMap !== meta.reverseLookupMap -> meta.reverseLookupMap
            else -> fallbackReverseMap
        }
        if (reverseMap.isEmpty() && secondaryReverseMap.isEmpty() && meta?.stemByChar.isNullOrEmpty()) return null
        return com.typefree.core.ime.enhancer.CodetableCodeDeriver.derivePhraseCode(
            phrase = cleanWord,
            reverseLookupMap = reverseMap,
            stemByChar = meta?.stemByChar.orEmpty(),
            encoderRules = meta?.encoderRules.orEmpty(),
            excludeCodePrefixes = meta?.excludeCodePrefixes.orEmpty(),
            fallbackReverseLookupMap = secondaryReverseMap
        )
    }

    /**
     * Fast in-memory check consulting loaded Rime / codetable vocabulary for Auto-Learn v3.5 word boundary segmentation.
     */
    fun containsKnownRimeWord(word: String): Boolean {
        val clean = word.trim()
        if (clean.length < 2) return false
        if (activeReverseLookupMap.containsKey(clean)) return true
        if (cachedOpenWordFrequencyMap?.containsKey(clean) == true) return true
        return false
    }

    /**
     * Writes a voice Auto-Learn v3.5 promoted proper noun back into the user's non-pinned
     * dynamic keyboard lexicon (`<schemaId>_user.txt` for CJK, `en_personal_user.txt` for ASCII identifiers)
     * without ever modifying `_top.txt` pinned brief slots or triggering a blocking Rime redeploy.
     */
    fun syncVoicePromotedWordToUserDictSync(
        word: String,
        schemaId: String = activeSchemaProfile.schemaId
    ): Boolean {
        val cleanWord = word.trim()
        if (cleanWord.isEmpty()) return false
        if (com.typefree.ime.privacy.LocalPiiRedactor.redactText(cleanWord).hasHighRiskCredentials) return false

        if (com.typefree.core.ime.enhancer.UserEnglishLexiconStore.isValidAsciiAlphaWord(cleanWord)) {
            val saved = buildUserEnglishStoreForAdmin().upsertPromotedWord(cleanWord)
            if (saved) {
                applyPersonalLexiconHotReloadSync("en_personal")
            }
            return saved
        }

        val cpCount = cleanWord.codePointCount(0, cleanWord.length)
        val allCjk = cleanWord.codePoints().allMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }
        if (!allCjk || cpCount !in 2..10) return false

        val targetId = schemaId.trim().ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val derivedCode = derivePhraseCodeForSchema(targetId, cleanWord)?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        if (derivedCode.isEmpty()) return false

        val editor = getUserPhraseEditor(targetId)
        val alreadyExists = editor.listPhrases(isTopPinned = true).any { it.word == cleanWord } ||
            editor.listPhrases(isTopPinned = false).any { it.word == cleanWord }
        if (alreadyExists) return false

        editor.addPhrase(word = cleanWord, code = derivedCode, isTopPinned = false)
        applyPersonalLexiconHotReloadSync(targetId)
        return true
    }

    fun getCodetableAutoEncoder(schemaId: String = activeSchemaProfile.schemaId): CodetableAutoEncoder {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        return CodetableAutoEncoder(
            userDictFile = File(sharedDir, "${targetId}_user.txt"),
            schemaId = targetId
        )
    }

    fun getSubDictToggleManager(): SubDictToggleManager {
        return SubDictToggleManager(sharedDir, userDir) { sid ->
            refreshReverseLookupFromDir(sharedDir, activeSchemaProfile.reverseLookupDict)
            _metadataVersion.value++
            if (appContext != null) {
                backgroundReloadScope.launch {
                    runCatching { reloadActiveEnhancedSchemaSync(sid) }
                }
            }
        }
    }

    fun saveQuickSymbolsTrie(trie: SymbolTrie, schemaId: String = activeSchemaProfile.schemaId) {
        sharedDir.mkdirs()
        val serialized = trie.serializeQuickSymbolsYaml()
        File(sharedDir, "quick_symbols.yaml").writeText(serialized, Charsets.UTF_8)
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }
        if (targetId.isNotBlank()) {
            File(sharedDir, "$targetId.quick_symbols.yaml").writeText(serialized, Charsets.UTF_8)
        }
        if (targetId == activeSchemaProfile.schemaId || targetId.isBlank()) {
            activeSymbolTrie = trie
        }
        _metadataVersion.value++
    }

    fun resetQuickSymbolsToDefault(schemaId: String = activeSchemaProfile.schemaId): SymbolTrie {
        val defaultTrie = SymbolTrie.defaultXiaohe()
        saveQuickSymbolsTrie(defaultTrie, schemaId)
        return defaultTrie
    }

    data class PinyinUserDictDescriptor(
        val stem: String,
        val relativePath: String,
        val entryCount: Int
    )

    suspend fun importExtSubDictionary(
        fileName: String,
        inputStream: InputStream,
        schemaId: String = activeSchemaProfile.schemaId
    ): SubDictToggleManager.SubDictDescriptor = withContext(Dispatchers.IO) {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val mgr = SubDictToggleManager(sharedDir, userDir)
        val descriptor = mgr.importExtDict(
            sourceFileName = fileName,
            contentStream = inputStream,
            schemaId = targetId
        )
        reloadActiveEnhancedSchemaSync(targetId)
        descriptor
    }

    suspend fun removeExtSubDictionary(
        subDictName: String,
        schemaId: String = activeSchemaProfile.schemaId
    ): RimeDeploymentState = withContext(Dispatchers.IO) {
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val mgr = SubDictToggleManager(sharedDir, userDir)
        mgr.removeExtDict(targetId, subDictName)
        reloadActiveEnhancedSchemaSync(targetId)
    }

    fun listPinyinUserDicts(): List<String> {
        val cnDicts = File(sharedDir, "cn_dicts")
        if (!cnDicts.isDirectory) return emptyList()
        return cnDicts.listFiles().orEmpty()
            .filter {
                it.isFile &&
                    it.name.startsWith("user_") &&
                    it.name.endsWith(".dict.yaml")
            }
            .sortedBy { it.name }
            .map { it.name.removePrefix("user_").removeSuffix(".dict.yaml") }
    }

    fun listPinyinUserDictDescriptors(): List<PinyinUserDictDescriptor> {
        val cnDicts = File(sharedDir, "cn_dicts")
        if (!cnDicts.isDirectory) return emptyList()
        return cnDicts.listFiles().orEmpty()
            .filter {
                it.isFile &&
                    it.name.startsWith("user_") &&
                    it.name.endsWith(".dict.yaml")
            }
            .sortedBy { it.name }
            .map { file ->
                val stem = file.name.removePrefix("user_").removeSuffix(".dict.yaml")
                PinyinUserDictDescriptor(
                    stem = stem,
                    relativePath = "cn_dicts/${file.name}",
                    entryCount = SubDictToggleManager.countDictFileEntries(file)
                )
            }
    }

    fun previewPinyinUserDict(
        stem: String,
        query: String = "",
        limit: Int = 500
    ): SubDictToggleManager.DictPreviewPage {
        val cleanStem = stem.trim().removePrefix("user_").removeSuffix(".dict.yaml")
        if (cleanStem.isEmpty() || cleanStem.contains('/') || cleanStem.contains('\\') || cleanStem.contains("..")) {
            return SubDictToggleManager.DictPreviewPage(0, 0, emptyList())
        }
        val targetFile = File(sharedDir, "cn_dicts/user_$cleanStem.dict.yaml")
        return SubDictToggleManager.previewDictFile(targetFile, query = query, limit = limit)
    }

    suspend fun importPinyinUserDict(
        sourceFileName: String,
        inputStream: InputStream,
        currentScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): Pair<String, RimeDeploymentState> = withContext(Dispatchers.IO) {
        synchronized(deployLock) {
            sharedDir.mkdirs()
            userDir.mkdirs()
            extractBuiltInAssetsIfNeeded(forceOverwrite = false)
            val (stem, normalizedContent) = SubDictToggleManager.normalizeDictOrTsvToRimeYaml(
                sourceFileName = sourceFileName,
                contentStream = inputStream,
                targetDictNamePrefix = "cn_dicts/user_"
            )
            val cnDicts = File(sharedDir, "cn_dicts").apply { mkdirs() }
            val outFile = File(cnDicts, "user_$stem.dict.yaml")
            outFile.writeText(normalizedContent, Charsets.UTF_8)
            syncRimeIceDictYaml()
            invalidateCompiledTableFiles()
            val deployed = deployDefaultSync(currentScheme, doublePinyinLayout)
            _metadataVersion.value++
            stem to deployed
        }
    }

    suspend fun removePinyinUserDict(
        stem: String,
        currentScheme: InputScheme = InputScheme.RIME_PINYIN,
        doublePinyinLayout: DoublePinyinLayout = DoublePinyinLayout.FLYPY
    ): RimeDeploymentState = withContext(Dispatchers.IO) {
        synchronized(deployLock) {
            val cleanStem = stem.trim().removePrefix("user_").removeSuffix(".dict.yaml")
            require(cleanStem.isNotEmpty() && !cleanStem.contains('/') && !cleanStem.contains('\\') && !cleanStem.contains("..")) {
                "无效的拼音词库名称: $stem"
            }
            val targetFile = File(sharedDir, "cn_dicts/user_$cleanStem.dict.yaml")
            if (targetFile.isFile) {
                targetFile.delete()
            }
            syncRimeIceDictYaml()
            invalidateCompiledTableFiles()
            val deployed = deployDefaultSync(currentScheme, doublePinyinLayout)
            _metadataVersion.value++
            deployed
        }
    }

    fun reloadActiveEnhancedSchemaSync(schemaId: String = activeSchemaProfile.schemaId): RimeDeploymentState = synchronized(deployLock) {
        val t0 = System.currentTimeMillis()
        val targetId = schemaId.ifBlank { activeSchemaProfile.schemaId }.ifBlank { "flypy" }
        val sharedCompiledSchema = File(sharedDir, "build/$targetId.schema.yaml")
        val userCompiledSchema = File(userDir, "build/$targetId.schema.yaml")
        val sharedCompiledBackup = if (sharedCompiledSchema.isFile) {
            runCatching { sharedCompiledSchema.readBytes() }.getOrNull()
        } else {
            null
        }
        val userCompiledBackup = if (userCompiledSchema.isFile) {
            runCatching { userCompiledSchema.readBytes() }.getOrNull()
        } else {
            null
        }
        return@synchronized try {
            sharedDir.mkdirs()
            userDir.mkdirs()
            if (targetId == "flypy") {
                ensurePrecompiledXiaoheBinariesPresent()
            }
            val dictFile = File(sharedDir, "$targetId.dict.yaml")
            val briefSnap = File(sharedDir, "$targetId.brief.idx")
            if (dictFile.exists() && briefSnap.exists()) {
                runCatching { briefSnap.delete() }
            }
            prepareEnhancedSubDictsBeforeDeploy(targetId)
            ensureDefaultCustomYaml(sharedDir, primarySchemaId = targetId)
            rimeBridge.initialize(sharedDir.absolutePath, userDir.absolutePath)
            val ok = rimeBridge.deploy(targetId)
            if (!ok && rimeBridge.isNativeLoaded) {
                if (sharedCompiledBackup != null && !sharedCompiledSchema.isFile) {
                    runCatching {
                        sharedCompiledSchema.parentFile?.mkdirs()
                        sharedCompiledSchema.writeBytes(sharedCompiledBackup)
                    }
                }
                if (userCompiledBackup != null && !userCompiledSchema.isFile) {
                    runCatching {
                        userCompiledSchema.parentFile?.mkdirs()
                        userCompiledSchema.writeBytes(userCompiledBackup)
                    }
                }
                hasOperationalNativeEngine = false
                rimeBridge.selectSchema(targetId)
                throw IllegalStateException("librime 原生重载未完成 ($targetId)")
            }
            refreshEnhancedMetadataFromDir(sharedDir, targetId)
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val ready = buildReadyState(
                wordCount = rimeBridge.wordCount,
                deployDurationMs = elapsed,
                activeSchemaIdOverride = rimeBridge.activeSchemaId.ifBlank { targetId }
            )
            _deploymentState.value = ready
            _metadataVersion.value++
            ready
        } catch (e: Exception) {
            val err = RimeDeploymentState.Error(e.message ?: "Rime 重载失败")
            _deploymentState.value = err
            ensureBuiltInFallbackEngineOperational()
            err
        }
    }

    suspend fun reloadActiveEnhancedSchema(
        schemaId: String = activeSchemaProfile.schemaId
    ): RimeDeploymentState = withContext(Dispatchers.IO) {
        reloadActiveEnhancedSchemaSync(schemaId)
    }

    private fun refreshEnhancedMetadataFromDir(dir: File, schemaId: String) {
        val schemaFile = File(dir, "$schemaId.schema.yaml")
        val tomlFile = File(dir, "typefree.toml")
        val dictFile = File(dir, "$schemaId.dict.yaml")
        val perSchemaQuickFile = File(dir, "$schemaId.quick_symbols.yaml")
        val quickFile = if (perSchemaQuickFile.exists()) perSchemaQuickFile else File(dir, "quick_symbols.yaml")
        val briefSnap = File(dir, "$schemaId.brief.idx")
        val topFile = File(dir, "${schemaId}_top.txt")
        val userFile = File(dir, "${schemaId}_user.txt")

        activeSymbolTrie = if (quickFile.exists()) {
            runCatching {
                SymbolTrie.parseQuickSymbolsYaml(quickFile.readText(Charsets.UTF_8))
            }.getOrDefault(SymbolTrie.defaultXiaohe())
        } else {
            SymbolTrie.defaultXiaohe()
        }
        if (schemaFile.exists()) {
            val matchingToml = if (tomlFile.exists()) {
                runCatching { tomlFile.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { text ->
                    val parsed = TypeFreeTomlParser.parse(text)
                    parsed.schemaId == schemaId || !text.contains("schema_id")
                }
            } else {
                null
            }
            runCatching {
                val inspected = SchemaInspector.inspect(
                    schemaYaml = schemaFile.readText(Charsets.UTF_8),
                    dictYamlContent = if (dictFile.exists()) dictFile.readText(Charsets.UTF_8) else null,
                    tomlOverrideContent = matchingToml
                )
                activeSchemaProfile = inspected.copy(
                    directCommandsEnabled = inspected.schemaId == "flypy" && inspected.directCommandsEnabled
                )
            }
        } else {
            activeSchemaProfile = if (BuildConfig.IS_XIAOHE_FLAVOR && schemaId == "flypy") {
                SchemaProfile.defaultXiaoheFlypy()
            } else {
                SchemaProfile.defaultSentencePinyin(schemaId = schemaId)
            }
        }
        val dictFresh = !dictFile.exists() || briefSnap.lastModified() >= dictFile.lastModified()
        val topFresh = !topFile.exists() || briefSnap.lastModified() >= topFile.lastModified()
        val userFresh = !userFile.exists() || briefSnap.lastModified() >= userFile.lastModified()
        val canReuseBriefSnapshot = briefSnap.exists() &&
            isBriefSnapshotCurrentVersion(briefSnap) &&
            dictFresh &&
            topFresh &&
            userFresh
        activeBriefIndex = if (activeSchemaProfile.reverseSplitEnabled) {
            runCatching {
                when {
                    canReuseBriefSnapshot -> BriefPrefixIndex.readSnapshot(briefSnap)
                    dictFile.exists() -> {
                        val built = BriefPrefixIndex.buildFromDictLines(
                            mainDictLines = dictFile.readLines(Charsets.UTF_8).asSequence(),
                            topDictLines = topFile.takeIf { it.exists() }
                                ?.readLines(Charsets.UTF_8).orEmpty().asSequence(),
                            userDictLines = userFile.takeIf { it.exists() }
                                ?.readLines(Charsets.UTF_8).orEmpty().asSequence(),
                            gt4GuardTwoPrefixes = activeSchemaProfile.gt4GuardPrefixes
                        )
                        runCatching { built.writeSnapshot(briefSnap) }
                        built
                    }
                    else -> {
                        val okLines = File(dir, "${schemaId}_ok.txt")
                            .takeIf { it.exists() }
                            ?.readLines(Charsets.UTF_8)
                            .orEmpty()
                            .asSequence()
                        val probed = BriefPrefixIndex.buildFrom702SlotProbing(
                            prober = object : RimeCodeProber {
                                override fun probeCandidates(code: String, maxCount: Int): List<String> =
                                    rimeBridge.probeCandidatesForCode(code, maxCount)

                                override fun probeBatch(codes: List<String>, maxCount: Int): List<List<String>> =
                                    rimeBridge.probeBatchCandidatesForCodes(codes, maxCount)
                            },
                            topDictLines = topFile.takeIf { it.exists() }
                                ?.readLines(Charsets.UTF_8).orEmpty().asSequence(),
                            userDictLines = userFile.takeIf { it.exists() }
                                ?.readLines(Charsets.UTF_8).orEmpty().asSequence(),
                            affixGuardPrefixes = activeSchemaProfile.gt4GuardPrefixes,
                            extraContinuationLines = okLines
                        )
                        if (probed.totalBrief1Entries > 0 || probed.totalBrief2Entries > 0) {
                            runCatching { probed.writeSnapshot(briefSnap) }
                        }
                        probed
                    }
                }
            }.getOrDefault(BriefPrefixIndex.empty())
        } else {
            BriefPrefixIndex.empty()
        }
        activeLiveWordFrequencyLookup = if (activeSchemaProfile.reverseSplitEnabled && !dictFile.exists()) {
            val freqMap = getOrLoadOpenWordFrequencyMap()
            if (freqMap.isNotEmpty()) {
                { word -> freqMap[word] ?: 0 }
            } else {
                null
            }
        } else {
            null
        }
        activeReverseLookupMap = emptyMap()
        refreshReverseLookupFromDir(dir, activeSchemaProfile.reverseLookupDict)
    }

    private fun refreshReverseLookupFromDir(dir: File, reverseDictName: String?) {
        val merged = LinkedHashMap<String, MutableList<String>>()
        val lowerRev = reverseDictName?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        val isPhoneticOrStrokeReverse = lowerRev.startsWith("pinyin") ||
            lowerRev.startsWith("luna_pinyin") ||
            lowerRev.startsWith("rime_ice") ||
            lowerRev.startsWith("stroke")
        if (!reverseDictName.isNullOrBlank() && !isPhoneticOrStrokeReverse) {
            val dzFile = File(dir, "$reverseDictName.dict.yaml")
            if (dzFile.exists()) {
                runCatching {
                    val baseMap = DirectCommandEngine.loadReverseLookupFromDictLines(
                        dzFile.readLines(Charsets.UTF_8).asSequence()
                    )
                    for ((word, codes) in baseMap) {
                        val list = merged.getOrPut(word) { ArrayList(codes.size) }
                        for (code in codes) {
                            if (code !in list) list.add(code)
                        }
                    }
                }
            }
        }
        val extRoot = if (File(dir, "ext").isDirectory) dir else sharedDir
        runCatching {
            val extMap = SubDictToggleManager(extRoot, userDir).loadEnabledExtReverseLookup(activeSchemaProfile.schemaId)
            for ((word, codes) in extMap) {
                val list = merged.getOrPut(word) { ArrayList(codes.size) }
                for (code in codes) {
                    if (code !in list) list.add(code)
                }
            }
        }
        val currentId = activeSchemaProfile.schemaId
        if (merged.isEmpty() &&
            currentId.isNotBlank() &&
            activeSchemaProfile.archetype != com.typefree.core.ime.profile.SchemaArchetype.SENTENCE_PINYIN
        ) {
            com.typefree.core.ime.enhancer.RimeDictTableParser.loadSchemaDictMetadataFromDir(dir, currentId)?.let { parsed ->
                for ((word, codes) in parsed.reverseLookupMap) {
                    if (currentId == "flypy") {
                        if (com.typefree.core.ime.enhancer.Utf8Safety.isSingleCharacter(word)) {
                            val valid4 = codes.filter { it.length == 4 && it.all { c -> c in 'a'..'z' } }
                            if (valid4.isNotEmpty()) {
                                val list = merged.getOrPut(word) { ArrayList(valid4.size) }
                                for (c in valid4) if (c !in list) list.add(c)
                            }
                        }
                    } else {
                        val list = merged.getOrPut(word) { ArrayList(codes.size) }
                        for (c in codes) if (c !in list) list.add(c)
                    }
                }
            }
        }
        if (merged.isEmpty() && currentId == "flypy") {
            val ctx = appContext
            if (ctx != null) {
                runCatching {
                    ctx.assets.open("flypy_dz.tsv").bufferedReader(Charsets.UTF_8).useLines { seq ->
                        val assetMap = DirectCommandEngine.loadReverseLookupFromDictLines(seq)
                        for ((word, codes) in assetMap) {
                            val list = merged.getOrPut(word) { ArrayList(codes.size) }
                            for (c in codes) if (c !in list) list.add(c)
                        }
                    }
                }
            }
        }
        activeReverseLookupMap = merged
    }

    private fun isBriefSnapshotCurrentVersion(file: File): Boolean {
        if (!file.isFile || file.length() < 8L) return false
        return runCatching {
            java.io.DataInputStream(FileInputStream(file)).use { input ->
                val magic = input.readInt()
                val version = input.readInt()
                magic == 0x54464249 && version == BriefPrefixIndex.SNAPSHOT_VERSION
            }
        }.getOrDefault(false)
    }

    private fun prepareEnhancedSubDictsBeforeDeploy(
        schemaId: String,
        forceInvalidateSchemaCache: Boolean = true
    ): Boolean {
        val cleanId = schemaId.trim()
        if (cleanId.isEmpty()) return false
        val sharedCustom = File(sharedDir, "$cleanId.custom.yaml")
        val userCustom = File(userDir, "$cleanId.custom.yaml")
        val sharedBefore = if (sharedCustom.isFile) runCatching { sharedCustom.readText(Charsets.UTF_8) }.getOrNull() else null
        val userBefore = if (userCustom.isFile) runCatching { userCustom.readText(Charsets.UTF_8) }.getOrNull() else null
        runCatching {
            SubDictToggleManager(sharedDir, userDir).syncPreparedFilesForSchema(cleanId)
        }
        val sharedAfter = if (sharedCustom.isFile) runCatching { sharedCustom.readText(Charsets.UTF_8) }.getOrNull() else null
        val userAfter = if (userCustom.isFile) runCatching { userCustom.readText(Charsets.UTF_8) }.getOrNull() else null
        val customChanged = sharedBefore != sharedAfter || userBefore != userAfter

        val hasSourceSchema = File(sharedDir, "$cleanId.schema.yaml").isFile ||
            File(userDir, "$cleanId.schema.yaml").isFile
        val hasCustomPatch = sharedCustom.isFile || userCustom.isFile
        val userCompiledSchema = File(userDir, "build/$cleanId.schema.yaml")
        val cacheStale = !userCompiledSchema.isFile ||
            (sharedCustom.isFile && sharedCustom.lastModified() > userCompiledSchema.lastModified()) ||
            (userCustom.isFile && userCustom.lastModified() > userCompiledSchema.lastModified())
        if (hasSourceSchema && hasCustomPatch && (forceInvalidateSchemaCache || customChanged || cacheStale)) {
            // Clear cached compiled schema YAML (never touching .bin tables) so 1-second mtime granularity
            // or prepackaged build/<schemaId>.schema.yaml never skips `.custom.yaml` auto-patching.
            runCatching { File(sharedDir, "build/$cleanId.schema.yaml").delete() }
            runCatching { userCompiledSchema.delete() }
            return true
        }
        return customChanged
    }

    private fun ensureDefaultCustomYaml(dir: File, primarySchemaId: String? = null): Boolean {
        val discoveredIds = LinkedHashSet<String>()
        fun collectSchemaIdsFromDir(schemaDir: File) {
            if (!schemaDir.isDirectory) return
            schemaDir.listFiles().orEmpty()
                .filter { it.isFile && it.name.endsWith(".schema.yaml") }
                .sortedBy { it.name }
                .forEach { file ->
                    val sid = parseSchemaMetadata(file).first
                        ?: file.name.removeSuffix(".schema.yaml")
                    if (sid.isNotBlank() && (!sid.endsWith("dz") || sid == primarySchemaId)) {
                        discoveredIds.add(sid)
                    }
                }
        }
        collectSchemaIdsFromDir(dir)
        collectSchemaIdsFromDir(File(dir, "build"))

        val orderedIds = LinkedHashSet<String>()
        if (!primarySchemaId.isNullOrBlank() && primarySchemaId in discoveredIds) {
            orderedIds.add(primarySchemaId)
        }
        for (builtinId in listOf("rime_ice", "t9", "double_pinyin_flypy", "flypy")) {
            if (builtinId in discoveredIds) {
                orderedIds.add(builtinId)
            }
        }
        for (sid in discoveredIds) {
            if (sid in DoublePinyinLayout.ALL_SCHEMA_IDS) {
                val alreadyCompiled = File(userDir, "build/$sid.prism.bin").exists() ||
                    File(dir, "build/$sid.prism.bin").exists()
                if (sid == primarySchemaId || alreadyCompiled) {
                    orderedIds.add(sid)
                }
            } else {
                orderedIds.add(sid)
            }
        }
        if (orderedIds.isEmpty()) return false

        val content = buildString {
            appendLine("# Auto-generated by TypeFree RimeDataManager")
            appendLine("patch:")
            appendLine("  schema_list:")
            for (sid in orderedIds) {
                appendLine("    - schema: $sid")
            }
        }
        val changed = writeTextIfChanged(File(dir, "default.custom.yaml"), content)
        if (changed) {
            // Clear cached compiled default.yaml only when schema_list actually changed
            // so 1-second timestamp granularity never skips schema_list rebuild.
            runCatching { File(dir, "build/default.yaml").delete() }
            runCatching { File(userDir, "build/default.yaml").delete() }
        }
        return changed
    }

    internal fun ensureSimplifierInPinyinSimpSchema(schemaFile: File): Boolean {
        return runCatching {
            val raw = schemaFile.readText(Charsets.UTF_8)
            if (raw.contains("simplifier")) return@runCatching false
            var patched = raw
            if (patched.contains("switches:")) {
                patched = patched.replaceFirst(
                    "switches:",
                    "switches:\n  - name: traditionalization\n    states: [ 简, 繁 ]\n    reset: 0"
                )
            }
            patched = when {
                patched.contains("  filters:") ->
                    patched.replaceFirst("  filters:", "  filters:\n    - simplifier@traditionalize")
                patched.contains("  translators:") ->
                    patched.replaceFirst(
                        "  translators:",
                        "  filters:\n    - simplifier@traditionalize\n    - uniquifier\n  translators:"
                    )
                else -> patched
            }
            patched = patched.trimEnd() +
                "\n\ntraditionalize:\n  option_name: traditionalization\n  opencc_config: s2t.json\n  tips: none\n"
            schemaFile.writeText(patched, Charsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    private fun needsBuiltInAssetRefresh(): Boolean {
        val versionFile = File(sharedDir, BUILTIN_ASSETS_VERSION_FILENAME)
        val recordedVersion = if (versionFile.exists()) {
            runCatching { versionFile.readText(Charsets.UTF_8).trim() }.getOrNull()
        } else {
            null
        }
        if (recordedVersion != BUILTIN_ASSETS_VERSION) return true

        val rimeIceSchema = File(sharedDir, "rime_ice.schema.yaml")
        if (rimeIceSchema.exists()) {
            val rimeIceText = runCatching { rimeIceSchema.readText(Charsets.UTF_8) }.getOrDefault("")
            if (!rimeIceText.contains("simplifier@traditionalize")) return true
        }

        val t9Schema = File(sharedDir, "t9.schema.yaml")
        if (t9Schema.exists()) {
            val t9Text = runCatching { t9Schema.readText(Charsets.UTF_8) }.getOrDefault("")
            if (t9Text.contains("spelling_hints: 8") ||
                t9Text.contains("enable_completion: true") ||
                t9Text.contains("enable_word_completion: true")
            ) {
                return true
            }
        }

        val defaultYaml = File(sharedDir, "default.yaml")
        if (defaultYaml.exists()) {
            val defaultText = runCatching { defaultYaml.readText(Charsets.UTF_8) }.getOrDefault("")
            if (!defaultText.contains("flypy")) return true
        }
        val flypySchema = File(sharedDir, "flypy.schema.yaml")
        if (flypySchema.exists()) {
            val schemaText = runCatching { flypySchema.readText(Charsets.UTF_8) }.getOrDefault("")
            if (schemaText.contains("prefix: \"o\"") || schemaText.contains("prefix: 'o'")) return true
        }
        return false
    }

    private fun extractBuiltInAssetsIfNeeded(forceOverwrite: Boolean): Boolean {
        val ctx = appContext
        var mutated = false
        if (ctx != null) {
            val versionFile = File(sharedDir, BUILTIN_ASSETS_VERSION_FILENAME)
            val prevRecordedVersion = if (versionFile.exists()) {
                runCatching { versionFile.readText(Charsets.UTF_8).trim() }.getOrNull()
            } else {
                null
            }
            val upgradeRefresh = needsBuiltInAssetRefresh()
            val effectiveForce = forceOverwrite || upgradeRefresh
            if (effectiveForce && !forceOverwrite) {
                mutated = true
                if (prevRecordedVersion == "3.9.1-sp6" && File(userDir, "build/rime_ice.table.bin").exists()) {
                    // Only .schema.yaml gained simplifier@traditionalize; wipe compiled .yaml cache while preserving 500k-word table.bin
                    clearSchemaYamlBuildCache()
                } else if (prevRecordedVersion == "4.0.0-trad2" && File(userDir, "build/rime_ice.table.bin").exists()) {
                    // Only rime_ice.schema.yaml gained safe full-Pinyin typo-correction rules;
                    // rebuild rime_ice prism only while preserving 500k-word table.bin and all other schemas
                    clearSchemaYamlBuildCache()
                    invalidateRimeIcePrismOnly()
                } else if (prevRecordedVersion == "4.0.8-typo1" && File(userDir, "build/rime_ice.table.bin").exists()) {
                    // Only t9.schema.yaml changed (spelling_hints: 64 & completion disabled);
                    // rebuild t9 schema + prism while preserving 500k-word rime_ice.table.bin
                    clearSchemaYamlBuildCache()
                    invalidateT9PrismOnly()
                } else {
                    invalidateCompiledTableFiles()
                }
            }
            val preserveFullBaseDict = !forceOverwrite && hasFullRimeIceDictionary()
            val allAssets = BUILTIN_ASSET_FILES + XIAOHE_FLAVOR_OPTIONAL_ASSETS
            var extractedFlypyDictYaml = false
            var extractedPrecompiledFlypyTable = false
            for (assetName in allAssets) {
                if (preserveFullBaseDict && assetName == BASE_DICT_RELATIVE_PATH) {
                    continue
                }
                val target = File(sharedDir, assetName)
                target.parentFile?.mkdirs()
                val shouldCopy = effectiveForce || !target.exists() || target.length() == 0L
                val existsInApk = runCatching {
                    ctx.assets.open("rime/$assetName").use { input ->
                        if (shouldCopy) {
                            FileOutputStream(target).use { output ->
                                input.copyTo(output)
                            }
                            mutated = true
                        }
                    }
                    true
                }.getOrDefault(false)
                if (existsInApk) {
                    if (assetName == "flypy.dict.yaml") extractedFlypyDictYaml = true
                    if (assetName == "build/flypy.table.bin") extractedPrecompiledFlypyTable = true
                }
            }
            if (extractedPrecompiledFlypyTable && !extractedFlypyDictYaml) {
                // Switching from a plain-text Xiaohe bundle to an official precompiled table.bin bundle:
                // delete stale flypy.dict.yaml & brief.idx and mirror build/flypy.*.bin into user/build/ so librime reuses the official table.
                if (runCatching { File(sharedDir, "flypy.dict.yaml").delete() }.getOrDefault(false)) {
                    mutated = true
                }
                runCatching { File(sharedDir, "flypy.brief.idx").delete() }
                syncPrecompiledBinariesToUserBuild(File(sharedDir, "build"))
            }
            if (ensureMeltEngDependencySchema(sharedDir)) {
                mutated = true
            }
            if (runCatching { File(sharedDir, LEGACY_T9_BASE_DICT_RELATIVE_PATH).delete() }.getOrDefault(false)) {
                mutated = true
            }
            writeTextIfChanged(File(sharedDir, BUILTIN_ASSETS_VERSION_FILENAME), BUILTIN_ASSETS_VERSION)
            return mutated
        }

        // Unit-test fallback when appContext is null: copy from workspace assets/rime if present
        val prevFallbackVersion = File(sharedDir, BUILTIN_ASSETS_VERSION_FILENAME)
            .takeIf { it.exists() }
            ?.let { runCatching { it.readText(Charsets.UTF_8).trim() }.getOrNull() }
        val fallbackUpgradeRefresh = !forceOverwrite &&
            prevFallbackVersion != null &&
            prevFallbackVersion != BUILTIN_ASSETS_VERSION
        if (fallbackUpgradeRefresh) {
            mutated = true
            if (prevFallbackVersion == "4.0.8-typo1" && File(userDir, "build/rime_ice.table.bin").exists()) {
                clearSchemaYamlBuildCache()
                invalidateT9PrismOnly()
            } else {
                invalidateCompiledTableFiles()
            }
        }
        val preserveFullBaseDictFallback = !forceOverwrite && hasFullRimeIceDictionary()
        val localAssetDirs = listOf(
            File("src/main/assets/rime"),
            File("app/src/main/assets/rime"),
            File("../app/src/main/assets/rime")
        )
        val sourceDir = localAssetDirs.firstOrNull { it.exists() && it.isDirectory }
        if (sourceDir != null) {
            for (assetName in BUILTIN_ASSET_FILES) {
                if (preserveFullBaseDictFallback && assetName == BASE_DICT_RELATIVE_PATH) {
                    continue
                }
                val src = File(sourceDir, assetName)
                val dst = File(sharedDir, assetName)
                dst.parentFile?.mkdirs()
                if (src.exists() && (forceOverwrite || fallbackUpgradeRefresh || !dst.exists() || dst.length() == 0L)) {
                    src.copyTo(dst, overwrite = true)
                    mutated = true
                }
            }
        }
        if (BuildConfig.IS_XIAOHE_FLAVOR) {
            val xiaoheAssetDirs = listOf(
                File("src/xiaohe/assets/rime"),
                File("app/src/xiaohe/assets/rime"),
                File("../app/src/xiaohe/assets/rime")
            )
            val xiaoheDir = xiaoheAssetDirs.firstOrNull { it.exists() && it.isDirectory }
            if (xiaoheDir != null) {
                for (assetName in XIAOHE_FLAVOR_OPTIONAL_ASSETS) {
                    val src = File(xiaoheDir, assetName)
                    val dst = File(sharedDir, assetName)
                    dst.parentFile?.mkdirs()
                    if (src.exists() && (forceOverwrite || !dst.exists() || dst.length() == 0L)) {
                        src.copyTo(dst, overwrite = true)
                        mutated = true
                    }
                }
                if (File(xiaoheDir, "build/flypy.table.bin").exists() && !File(xiaoheDir, "flypy.dict.yaml").exists()) {
                    if (runCatching { File(sharedDir, "flypy.dict.yaml").delete() }.getOrDefault(false)) {
                        mutated = true
                    }
                    syncPrecompiledBinariesToUserBuild(File(sharedDir, "build"))
                }
            }
        }
        if (ensureMeltEngDependencySchema(sharedDir)) {
            mutated = true
        }
        if (runCatching { File(sharedDir, LEGACY_T9_BASE_DICT_RELATIVE_PATH).delete() }.getOrDefault(false)) {
            mutated = true
        }
        writeTextIfChanged(File(sharedDir, BUILTIN_ASSETS_VERSION_FILENAME), BUILTIN_ASSETS_VERSION)
        return mutated
    }

    private fun syncPrecompiledBinariesToUserBuild(sourceBuildDir: File) {
        if (!sourceBuildDir.isDirectory) return
        val userBuildDir = File(userDir, "build").apply { mkdirs() }
        sourceBuildDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".bin") }
            .forEach { src ->
                val dst = File(userBuildDir, src.name)
                if (src.name.endsWith(".prism.bin") &&
                    isCompatibleRimePrismBinary(dst) &&
                    !isCompatibleRimePrismBinary(src)
                ) {
                    return@forEach
                }
                runCatching { src.copyTo(dst, overwrite = true) }
            }
    }

    private fun syncUpgradedPrecompiledPrismBackToShared(schemaId: String) {
        val cleanId = schemaId.trim()
        if (cleanId.isEmpty()) return
        if (File(sharedDir, "$cleanId.dict.yaml").isFile) return
        val sharedTable = File(sharedDir, "build/$cleanId.table.bin")
        if (!sharedTable.isFile || sharedTable.length() <= 0L) return
        val userPrism = File(userDir, "build/$cleanId.prism.bin")
        val sharedPrism = File(sharedDir, "build/$cleanId.prism.bin")
        if (isCompatibleRimePrismBinary(userPrism) &&
            (!isCompatibleRimePrismBinary(sharedPrism) || sharedPrism.length() != userPrism.length())
        ) {
            runCatching {
                sharedPrism.parentFile?.mkdirs()
                userPrism.copyTo(sharedPrism, overwrite = true)
            }
        }
    }

    private fun isCompatibleRimePrismBinary(file: File): Boolean {
        if (!file.isFile || file.length() <= 32L) return false
        return runCatching {
            val header = ByteArray(24)
            val read = file.inputStream().use { it.read(header) }
            if (read < 16) return@runCatching false
            val ascii = String(header, 0, read, Charsets.US_ASCII)
            if (!ascii.startsWith("Rime::Prism/")) return@runCatching false
            val verToken = ascii.removePrefix("Rime::Prism/").takeWhile { it.isDigit() || it == '.' }
            val ver = verToken.toDoubleOrNull() ?: return@runCatching false
            ver >= 5.0
        }.getOrDefault(false)
    }

    private fun countDictEntriesInFile(file: File): Int {
        if (!file.exists()) return 0
        var count = 0
        var inYamlHeader = false
        runCatching {
            file.forEachLine(Charsets.UTF_8) { raw ->
                val trimmed = raw.trim()
                if (trimmed == "---") {
                    inYamlHeader = true
                } else if (inYamlHeader) {
                    if (trimmed == "...") inYamlHeader = false
                } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && trimmed.contains('\t')) {
                    count++
                }
            }
        }
        return count
    }

    private fun parseSchemaMetadata(schemaFile: File): Pair<String?, String?> {
        var schemaId: String? = null
        var schemaName: String? = null
        runCatching {
            schemaFile.forEachLine(Charsets.UTF_8) { raw ->
                val line = raw.trim()
                if (line.startsWith("schema_id:")) {
                    schemaId = line.substringAfter("schema_id:").trim().trim('"', '\'')
                } else if (line.startsWith("name:") && schemaName == null) {
                    schemaName = line.substringAfter("name:").trim().trim('"', '\'')
                }
            }
        }
        return schemaId to schemaName
    }

    companion object {
        const val BASE_DICT_RELATIVE_PATH = "cn_dicts/base.dict.yaml"
        const val CHAR_DICT_RELATIVE_PATH = "cn_dicts/8105.dict.yaml"
        const val EXT_DICT_RELATIVE_PATH = "cn_dicts/ext.dict.yaml"
        const val OTHERS_DICT_RELATIVE_PATH = "cn_dicts/others.dict.yaml"
        const val TENCENT_DICT_RELATIVE_PATH = "cn_dicts/tencent.dict.yaml"
        const val BIG_CHARSET_41448_RELATIVE_PATH = "cn_dicts/41448.dict.yaml"
        const val FULL_DICT_MARKER_FILENAME = ".full_rime_ice_sha256"
        const val CUSTOM_SCHEMA_META_FILENAME = ".custom_schema_name"
        const val CUSTOM_SCHEMA_ID_FILENAME = ".custom_schema_id"
        const val T9_DICT_RELATIVE_PATH = "t9_ice.dict.yaml"
        const val LEGACY_T9_BASE_DICT_RELATIVE_PATH = "cn_dicts/t9_base.dict.yaml"
        const val CN_EN_T9_RELATIVE_PATH = "en_dicts/cn_en_t9.txt"
        const val BUILTIN_GRAMMAR_MODEL_ID = "typefree-zh-hans-lt"
        const val BUILTIN_GRAMMAR_FILENAME = "$BUILTIN_GRAMMAR_MODEL_ID.gram"
        const val BUILTIN_ASSETS_VERSION_FILENAME = ".builtin_assets_version"
        const val BUILTIN_ASSETS_VERSION = "4.1.10-cnen1"

        internal val MELT_ENG_AUX_SCHEMA_YAML = """
            # Auto-managed by TypeFree (auxiliary compiler schema for table_translator@melt_eng)
            # encoding: utf-8

            schema:
              schema_id: melt_eng
              name: Easy English Nano
              version: "2026-06-30"

            switches:
              - name: ascii_mode
                reset: 0

            engine:
              processors:
                - ascii_composer
                - speller
                - selector
                - navigator
                - express_editor
              segmentors:
                - abc_segmentor
                - fallback_segmentor
              translators:
                - table_translator

            speller:
              alphabet: zyxwvutsrqponmlkjihgfedcbaZYXWVUTSRQPONMLKJIHGFEDCBA._-
              delimiter: " '"
              algebra:
                - derive/^([A-Za-z._-]+)$/\L$1/

            translator:
              dictionary: melt_eng
              enable_sentence: false
              enable_user_dict: false
        """.trimIndent() + "\n"

        val OPENCC_ASSET_FILES = listOf(
            "opencc/s2tw.json",
            "opencc/s2t.json",
            "opencc/t2s.json",
            "opencc/s2twp.json",
            "opencc/s2hk.json",
            "opencc/t2tw.json",
            "opencc/tw2s.json",
            "opencc/CJK_Compatibility_Ideographs.ocd2",
            "opencc/STPhrases.ocd2",
            "opencc/STPhrases_GeneratedFromRegionalPhrases.ocd2",
            "opencc/STCharacters.ocd2",
            "opencc/TWVariantsPhrases.ocd2",
            "opencc/TWVariants.ocd2",
            "opencc/TWPhrases.ocd2",
            "opencc/TWVariantsRevPhrases.ocd2",
            "opencc/TWVariantsRev.ocd2",
            "opencc/HKVariantsPhrases.ocd2",
            "opencc/HKVariants.ocd2",
            "opencc/TSPhrases.ocd2",
            "opencc/TSCharactersExt.ocd2",
            "opencc/TSCharacters.ocd2"
        )

        val ENGLISH_MIX_ASSET_FILES = listOf(
            "melt_eng.dict.yaml",
            "en_dicts/en.dict.yaml",
            "en_dicts/en_ext.dict.yaml",
            "en_dicts/cn_en.txt",
            CN_EN_T9_RELATIVE_PATH
        ) + DoublePinyinLayout.ALL_CN_EN_ASSETS

        val BUILTIN_ASSET_FILES = listOf(
            "default.yaml",
            "rime_ice.schema.yaml",
            "t9.schema.yaml",
            "rime_ice.dict.yaml",
            T9_DICT_RELATIVE_PATH,
            BUILTIN_GRAMMAR_FILENAME,
            CHAR_DICT_RELATIVE_PATH,
            BASE_DICT_RELATIVE_PATH
        ) + DoublePinyinLayout.ALL_SCHEMA_FILES + ENGLISH_MIX_ASSET_FILES + OPENCC_ASSET_FILES

        val XIAOHE_FLAVOR_OPTIONAL_ASSETS = listOf(
            "flypy.schema.yaml",
            "flypy.dict.yaml",
            "flypy_top.txt",
            "flypy_sys.txt",
            "flypy_user.txt",
            "flypy_full.txt",
            "flypy_ok.txt",
            "flypydz.schema.yaml",
            "flypydz.dict.yaml",
            "quick_symbols.yaml",
            "typefree.toml",
            "build/flypy.table.bin",
            "build/flypy.prism.bin",
            "build/flypy.reverse.bin"
        )

        const val OFFICIAL_CN_RIME_MIRROR_BASE_URL =
            "https://typefree.xuezhao.space/downloads/rime"

        fun isPlayChannelBuild(
            channelCode: String = ""
        ): Boolean = channelCode.equals("play", ignoreCase = true)

        private fun isNonChineseLocale(): Boolean {
            val lang = java.util.Locale.getDefault().language.lowercase()
            return lang != "zh"
        }

        fun describeMirrorTag(
            url: String,
            mirrorIdx: Int,
            totalCount: Int,
            english: Boolean = false
        ): String {
            val lower = url.lowercase()
            if (english) {
                return when {
                    lower.startsWith("https://github.com/") || lower.startsWith("https://raw.githubusercontent.com/") -> "GitHub"
                    lower.contains("jsdelivr.net/") -> "jsDelivr CDN"
                    lower.startsWith(OFFICIAL_CN_RIME_MIRROR_BASE_URL.lowercase()) -> "TypeFree CDN"
                    lower.startsWith("https://cnb.cool/") -> "CNB Mirror"
                    else -> "Mirror ${mirrorIdx + 1}"
                }
            }
            return when {
                lower.startsWith("https://cnb.cool/") -> "CNB 国内官方源"
                lower.startsWith(OFFICIAL_CN_RIME_MIRROR_BASE_URL.lowercase()) -> "官方国内直连"
                lower.contains("jsdelivr.net/") -> "jsDelivr 国内 CDN"
                lower.startsWith("https://edgeone.gh-proxy.org/") -> "EdgeOne 加速源"
                lower.startsWith("https://cdn.gh-proxy.org/") -> "CDN 加速源"
                lower.startsWith("https://gh-proxy.") || lower.startsWith("https://hk.gh-proxy.") -> "镜像加速 ${mirrorIdx + 1}"
                lower.startsWith("https://github.com/") || lower.startsWith("https://raw.githubusercontent.com/") || mirrorIdx == totalCount - 1 -> "GitHub 源站"
                else -> "加速线路 ${mirrorIdx + 1}"
            }
        }

        /**
         * Builds an ordered download URL fallback chain for any Rime dictionary or `.gram` model
         * while keeping cryptographic SHA-256 / exact-byte verification:
         * - When [isPlayChannel] is `false` (default, domestic channels): prioritizes CNB / domestic
         *   first-party CDN / jsDelivr / gh-proxy mirrors before GitHub origin.
         * - When [isPlayChannel] is `true` (Google Play global): prioritizes direct GitHub origin
         *   and global jsDelivr CDN first so overseas users & Play reviewers get low-latency direct downloads.
         */
        fun resolveDownloadMirrorChain(
            primaryUrl: String,
            extraPrimaryMirrors: List<String> = emptyList(),
            isPlayChannel: Boolean = false
        ): List<String> {
            val clean = primaryUrl.trim()
            if (clean.isEmpty() || !clean.startsWith("https://")) {
                return if (isPlayChannel) {
                    (listOf(clean) + extraPrimaryMirrors.map { it.trim() }).filter { it.isNotEmpty() }.distinct()
                } else {
                    (extraPrimaryMirrors.map { it.trim() } + clean).filter { it.isNotEmpty() }.distinct()
                }
            }
            val result = LinkedHashSet<String>()
            if (isPlayChannel) {
                result.add(clean)
                if (clean.startsWith("https://raw.githubusercontent.com/")) {
                    val rest = clean.removePrefix("https://raw.githubusercontent.com/")
                    val segments = rest.split('/', limit = 4)
                    if (segments.size == 4) {
                        val (owner, repo, ref, path) = segments
                        result.add("https://fastly.jsdelivr.net/gh/$owner/$repo@$ref/$path")
                        result.add("https://testingcf.jsdelivr.net/gh/$owner/$repo@$ref/$path")
                        result.add("https://gcore.jsdelivr.net/gh/$owner/$repo@$ref/$path")
                    }
                }
                val fileName = clean.substringBefore('?').substringAfterLast('/').trim()
                if ((clean.startsWith("https://raw.githubusercontent.com/") || clean.startsWith("https://github.com/")) &&
                    fileName.isNotEmpty() && !fileName.contains('/')
                ) {
                    result.add("$OFFICIAL_CN_RIME_MIRROR_BASE_URL/$fileName")
                }
                extraPrimaryMirrors.forEach { m ->
                    val t = m.trim()
                    if (t.startsWith("https://")) result.add(t)
                }
                return result.toList()
            }

            extraPrimaryMirrors.forEach { m ->
                val t = m.trim()
                if (t.startsWith("https://")) result.add(t)
            }
            if (!clean.startsWith("https://raw.githubusercontent.com/") && !clean.startsWith("https://github.com/")) {
                result.add(clean)
                return result.toList()
            }
            val fileName = clean.substringBefore('?').substringAfterLast('/').trim()
            if (fileName.isNotEmpty() && !fileName.contains('/')) {
                result.add("$OFFICIAL_CN_RIME_MIRROR_BASE_URL/$fileName")
            }
            if (clean.startsWith("https://raw.githubusercontent.com/")) {
                // https://raw.githubusercontent.com/<owner>/<repo>/<ref>/<path...>
                val rest = clean.removePrefix("https://raw.githubusercontent.com/")
                val segments = rest.split('/', limit = 4)
                if (segments.size == 4) {
                    val (owner, repo, ref, path) = segments
                    result.add("https://fastly.jsdelivr.net/gh/$owner/$repo@$ref/$path")
                    result.add("https://testingcf.jsdelivr.net/gh/$owner/$repo@$ref/$path")
                    result.add("https://gcore.jsdelivr.net/gh/$owner/$repo@$ref/$path")
                }
            }
            result.add("https://edgeone.gh-proxy.org/$clean")
            result.add("https://cdn.gh-proxy.org/$clean")
            result.add("https://gh-proxy.org/$clean")
            result.add("https://gh-proxy.com/$clean")
            result.add("https://hk.gh-proxy.com/$clean")
            result.add(clean)
            return result.toList()
        }

        /**
         * Pinned upstream `iDvel/rime-ice` release (`2026.06.30`, commit `6810e8916d160498620a16fef2135956fecbd485`)
         * and exact SHA-256 digests for `cn_dicts/{base,ext,others,tencent,41448}.dict.yaml`.
         */
        const val RIME_ICE_RELEASE_TAG = "2026.06.30"
        const val RIME_ICE_RELEASE_COMMIT = "6810e8916d160498620a16fef2135956fecbd485"
        const val RIME_ICE_BASE_DICT_URL =
            "https://raw.githubusercontent.com/iDvel/rime-ice/$RIME_ICE_RELEASE_COMMIT/cn_dicts/base.dict.yaml"
        const val RIME_ICE_BASE_DICT_SHA256 =
            "5a10ef44d5939071c026d954e181c5ebea2b96468da84da391966866d12cbe9f"
        const val RIME_ICE_EXT_DICT_URL =
            "https://raw.githubusercontent.com/iDvel/rime-ice/$RIME_ICE_RELEASE_COMMIT/cn_dicts/ext.dict.yaml"
        const val RIME_ICE_EXT_DICT_SHA256 =
            "436a551937c496c5d6a46e95f8858d239d226a2204c2d64c8beefbff744f6bdd"
        const val RIME_ICE_OTHERS_DICT_URL =
            "https://raw.githubusercontent.com/iDvel/rime-ice/$RIME_ICE_RELEASE_COMMIT/cn_dicts/others.dict.yaml"
        const val RIME_ICE_OTHERS_DICT_SHA256 =
            "6a6b1a77d94c7cdf9203cf426e67f350215d2d73259fe3769c97d2a18f521c28"
        const val RIME_ICE_TENCENT_DICT_URL =
            "https://raw.githubusercontent.com/iDvel/rime-ice/$RIME_ICE_RELEASE_COMMIT/cn_dicts/tencent.dict.yaml"
        const val RIME_ICE_TENCENT_DICT_SHA256 =
            "a57c5d1bdd0f4803cc2747b06447992eb8aa0f7f868404b78a0953f08cc0a7c2"
        const val RIME_ICE_BIG_CHARSET_41448_URL =
            "https://raw.githubusercontent.com/iDvel/rime-ice/$RIME_ICE_RELEASE_COMMIT/cn_dicts/41448.dict.yaml"
        const val RIME_ICE_BIG_CHARSET_41448_SHA256 =
            "e95f1484842c52197c539afb6591d99d5df4f23e47d1a059d5e2e97d51ef61b9"

        const val GRAM_FORMAT_PREFIX = "Rime::Grammar/"

        fun hasValidGramHeader(file: File): Boolean {
            if (!file.isFile || file.length() < GRAM_FORMAT_PREFIX.length) return false
            val header = ByteArray(GRAM_FORMAT_PREFIX.length)
            val read = runCatching {
                FileInputStream(file).use { it.read(header) }
            }.getOrDefault(-1)
            return read == header.size &&
                String(header, Charsets.US_ASCII) == GRAM_FORMAT_PREFIX
        }

        /**
         * Third-party open-source `.gram` language models downloaded on demand by the user
         * (never bundled in APK/AAB; loaded at runtime by BSD-3-Clause `librime-octagram`).
         */
        val GRAMMAR_MODEL_PRESETS: List<GrammarModelPreset> = listOf(
            GrammarModelPreset(
                id = "zh-hans-t-essay-bgc-compact",
                displayName = "八股文轻量模型",
                sizeLabel = "10 MB",
                subtitle = "Rime 社区开源模型（LGPL-3.0）· 下载快、内存极省，适合先体验长句纠偏",
                url = "https://github.com/lotem/rime-octagram-data/releases/download/20260712/zh-hans-t-essay-bgc-compact.gram",
                expectedBytes = 10_397_740L,
                minExpectedBytes = 1_000_000L
            ),
            GrammarModelPreset(
                id = "zh-hans-t-essay-bgw-compact",
                displayName = "八股文标准模型",
                sizeLabel = "39 MB",
                subtitle = "Rime 社区开源模型（LGPL-3.0）· 覆盖更广，日常全拼/双拼均衡推荐",
                url = "https://github.com/lotem/rime-octagram-data/releases/download/20260712/zh-hans-t-essay-bgw-compact.gram",
                expectedBytes = 40_925_228L,
                minExpectedBytes = 10_000_000L
            ),
            GrammarModelPreset(
                id = "wanxiang-lts-zh-hans",
                displayName = "万象 LTS 旗舰模型",
                sizeLabel = "366 MB",
                subtitle = "万象社区开源模型（CC-BY-4.0）· 现代语料整句准确率最高（国内 CNB 官方源直连，建议 Wi-Fi 按需下载）",
                url = "https://github.com/amzxyz/rime-wanxiang-data/releases/download/LTS/wanxiang-lts-zh-hans.gram",
                expectedBytes = -1L,
                minExpectedBytes = 100_000_000L,
                mirrorUrls = listOf(
                    "https://cnb.cool/amzxyz/rime-wanxiang/-/releases/download/model/wanxiang-lts-zh-hans.gram",
                    "https://cnb.cool/Mintimate/rime/oh-my-rime/-/releases/download/latest/wanxiang-lts-zh-hans.gram"
                )
            )
        )

        fun computeFileSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(16 * 1024)
                var n = fis.read(buf)
                while (n > 0) {
                    digest.update(buf, 0, n)
                    n = fis.read(buf)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
