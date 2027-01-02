package com.typefree.rime

import java.io.File
import java.nio.charset.StandardCharsets

data class RimeCandidate(
    val text: String,
    val comment: String = ""
)

data class RimeContextSnapshot(
    val preedit: String = "",
    val rawInput: String = "",
    val candidates: List<RimeCandidate> = emptyList(),
    val pageNo: Int = 0,
    val isLastPage: Boolean = true,
    val hasMore: Boolean = false
)

/**
 * Thin Kotlin interface over `librime` C API (`rime_api.h`), implemented by [RimeBridge]
 * via standard UTF-8 `ByteArray` JNI in production and by lightweight test fakes in JVM unit tests.
 */
interface RimeSessionClient {
    val activeSchemaId: String
    var pageSize: Int
    val isNativeLoaded: Boolean
    val isDeployed: Boolean
    val wordCount: Int

    fun initialize(sharedDir: String, userDir: String): Boolean
    fun deploy(schemaId: String = activeSchemaId): Boolean
    fun selectSchema(schemaId: String): Boolean
    fun processKey(keyCode: Int, mask: Int = 0): Boolean
    fun processKeyText(keys: String): RimeContextSnapshot
    fun getContext(maxCandidates: Int = pageSize): RimeContextSnapshot
    fun selectCandidate(index: Int): String?
    fun commitComposition(): String?
    fun getCommit(): String?
    fun clearComposition()
    fun setOption(option: String, value: Boolean)
    fun getOption(option: String): Boolean
    fun syncUserData(): Boolean
    fun getVersion(): String

    fun warmupTempSchema(schemaId: String): Boolean = false

    fun enterTempSchema(schemaId: String): Boolean = selectSchema(schemaId)

    fun exitTempSchema(restoreSchemaId: String = "") {
        if (restoreSchemaId.isNotBlank()) {
            selectSchema(restoreSchemaId)
        }
    }

    /**
     * Read-only isolated probe for Track 5.2 702-slot (`26 + 676`) dynamic `BriefPrefixIndex` construction.
     */
    fun probeCandidatesForCode(code: String, maxCount: Int = 8): List<String> {
        if (code.isEmpty()) return emptyList()
        val snap = processKeyText(code)
        clearComposition()
        return snap.candidates.take(maxCount).map { it.text }
    }

    /**
     * Single-session batch probe over all requested codes (e.g. 702 slots in one JNI crossing).
     */
    fun probeBatchCandidatesForCodes(codes: List<String>, maxCount: Int = 6): List<List<String>> {
        return codes.map { probeCandidatesForCode(it, maxCount) }
    }
}

/**
 * Thin JNI wrapper over upstream `librime` (`librime 1.17.0`) using standard UTF-8 [ByteArray]
 * transport across the JNI boundary so CJK Extension B~I 4-byte code points (e.g. `𩽾` U+29F7E)
 * never suffer JNI Modified-UTF8 surrogate corruption.
 */
class RimeBridge : RimeSessionClient {

    private var primarySchemaId: String = "rime_ice"
    private var tempActiveSchemaId: String? = null

    override val activeSchemaId: String
        get() = tempActiveSchemaId ?: primarySchemaId

    override var pageSize: Int = 24

    override val isNativeLoaded: Boolean
        get() = nativeLibraryLoaded

    @Volatile
    override var isDeployed: Boolean = false
        private set

    @Volatile
    override var wordCount: Int = 0
        private set

    private var currentSharedDir: String = ""
    private var currentUserDir: String = ""

    @Synchronized
    override fun initialize(sharedDir: String, userDir: String): Boolean {
        File(sharedDir).mkdirs()
        File(userDir).mkdirs()
        currentSharedDir = sharedDir
        currentUserDir = userDir
        tempActiveSchemaId = null
        if (!nativeLibraryLoaded) return false
        return runCatching { nativeInitialize(sharedDir, userDir) }.getOrDefault(false)
    }

    override fun deploy(schemaId: String): Boolean {
        val sharedDirSnapshot: String
        val ok = synchronized(this) {
            tempActiveSchemaId = null
            if (schemaId.isNotBlank()) {
                primarySchemaId = schemaId
            }
            if (!nativeLibraryLoaded) return false
            val deployed = runCatching { nativeDeploy(primarySchemaId) }.getOrDefault(false)
            if (deployed) {
                isDeployed = true
            }
            sharedDirSnapshot = currentSharedDir
            deployed
        }
        if (ok && sharedDirSnapshot.isNotEmpty()) {
            wordCount = countDictionaryEntries(File(sharedDirSnapshot))
        }
        return ok
    }

    override fun selectSchema(schemaId: String): Boolean {
        if (schemaId.isBlank()) return false
        val sharedDirSnapshot: String
        val shouldCount: Boolean
        val ok = synchronized(this) {
            tempActiveSchemaId = null
            if (!nativeLibraryLoaded) {
                primarySchemaId = schemaId
                return false
            }
            val selected = runCatching { nativeSelectSchema(schemaId) }.getOrDefault(false)
            if (selected) {
                primarySchemaId = schemaId
                isDeployed = true
            }
            sharedDirSnapshot = currentSharedDir
            shouldCount = selected && wordCount == 0 && sharedDirSnapshot.isNotEmpty()
            selected
        }
        if (shouldCount) {
            wordCount = countDictionaryEntries(File(sharedDirSnapshot))
        }
        return ok
    }

    @Synchronized
    override fun warmupTempSchema(schemaId: String): Boolean {
        if (schemaId.isBlank() || !nativeLibraryLoaded) return false
        return runCatching { nativeWarmupTempSchema(schemaId) }.getOrDefault(false)
    }

    @Synchronized
    override fun enterTempSchema(schemaId: String): Boolean {
        if (schemaId.isBlank()) return false
        if (!nativeLibraryLoaded) {
            tempActiveSchemaId = schemaId
            return false
        }
        val ok = runCatching { nativeEnterTempSchema(schemaId) }.getOrDefault(false)
        if (ok) {
            tempActiveSchemaId = schemaId
        }
        return ok
    }

    @Synchronized
    override fun exitTempSchema(restoreSchemaId: String) {
        tempActiveSchemaId = null
        if (!nativeLibraryLoaded) return
        runCatching { nativeExitTempSchema() }
    }

    @Synchronized
    override fun processKey(keyCode: Int, mask: Int): Boolean {
        if (!nativeLibraryLoaded) return false
        return runCatching { nativeProcessKey(keyCode, mask) }.getOrDefault(false)
    }

    @Synchronized
    override fun processKeyText(keys: String): RimeContextSnapshot {
        if (!nativeLibraryLoaded) return RimeContextSnapshot()
        runCatching { nativeProcessKeyText(keys) }
        return getContext(pageSize)
    }

    @Synchronized
    override fun getContext(maxCandidates: Int): RimeContextSnapshot {
        if (!nativeLibraryLoaded) return RimeContextSnapshot()
        val limit = maxCandidates.coerceAtLeast(1)
        val preedit = runCatching {
            String(nativeGetPreeditUtf8(), StandardCharsets.UTF_8)
        }.getOrElse {
            runCatching { nativeGetPreedit() }.getOrDefault("")
        }
        val rawInput = runCatching {
            String(nativeGetRawInputUtf8(), StandardCharsets.UTF_8)
        }.getOrElse {
            runCatching { nativeGetRawInput() }.getOrDefault("")
        }
        val rawCandidateItems: List<String> = runCatching {
            nativeGetCandidatesUtf8(limit + 1).map { bytes ->
                String(bytes, StandardCharsets.UTF_8)
            }
        }.getOrElse {
            runCatching { nativeGetCandidates(limit + 1).toList() }.getOrDefault(emptyList())
        }

        val hasMore = rawCandidateItems.size > limit
        val parsed = rawCandidateItems.take(limit).mapNotNull { item ->
            val tabIdx = item.indexOf('\t')
            if (tabIdx < 0) {
                if (item.isNotEmpty()) RimeCandidate(item) else null
            } else {
                val text = item.substring(0, tabIdx)
                val comment = item.substring(tabIdx + 1)
                if (text.isNotEmpty()) RimeCandidate(text, comment) else null
            }
        }
        return RimeContextSnapshot(
            preedit = preedit,
            rawInput = rawInput,
            candidates = parsed,
            pageNo = 0,
            isLastPage = !hasMore,
            hasMore = hasMore
        )
    }

    @Synchronized
    override fun probeCandidatesForCode(code: String, maxCount: Int): List<String> {
        if (code.isEmpty() || !nativeLibraryLoaded) return emptyList()
        val codeBytes = code.toByteArray(StandardCharsets.UTF_8)
        return runCatching {
            nativeProbeCandidatesForCodeUtf8(codeBytes, maxCount).map { bytes ->
                String(bytes, StandardCharsets.UTF_8)
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    override fun probeBatchCandidatesForCodes(codes: List<String>, maxCount: Int): List<List<String>> {
        if (codes.isEmpty() || maxCount <= 0 || !nativeLibraryLoaded) {
            return List(codes.size) { emptyList() }
        }
        val codeByteArray = Array(codes.size) { i ->
            codes[i].toByteArray(StandardCharsets.UTF_8)
        }
        return runCatching {
            val rawSlots = nativeProbeBatchCodesUtf8(codeByteArray, maxCount)
            List(codes.size) { idx ->
                val rawBytes = rawSlots.getOrNull(idx) ?: return@List emptyList()
                if (rawBytes.isEmpty()) {
                    emptyList()
                } else {
                    String(rawBytes, StandardCharsets.UTF_8)
                        .split('\u001F')
                        .filter { it.isNotEmpty() }
                }
            }
        }.getOrElse {
            codes.map { probeCandidatesForCode(it, maxCount) }
        }
    }

    @Synchronized
    override fun selectCandidate(index: Int): String? {
        if (!nativeLibraryLoaded) return null
        return runCatching {
            nativeSelectCandidateUtf8(index)?.let { String(it, StandardCharsets.UTF_8) }
        }.getOrElse {
            runCatching { nativeSelectCandidate(index) }.getOrNull()
        }
    }

    @Synchronized
    override fun commitComposition(): String? {
        if (!nativeLibraryLoaded) return null
        return runCatching {
            nativeCommitCompositionUtf8()?.let { String(it, StandardCharsets.UTF_8) }
        }.getOrElse {
            runCatching { nativeCommitComposition() }.getOrNull()
        }
    }

    @Synchronized
    override fun getCommit(): String? {
        if (!nativeLibraryLoaded) return null
        return runCatching {
            nativeGetCommitUtf8()?.let { String(it, StandardCharsets.UTF_8) }
        }.getOrElse {
            runCatching { nativeGetCommit() }.getOrNull()
        }
    }

    @Synchronized
    override fun clearComposition() {
        if (!nativeLibraryLoaded) return
        runCatching { nativeClearComposition() }
    }

    @Synchronized
    override fun setOption(option: String, value: Boolean) {
        if (!nativeLibraryLoaded) return
        runCatching { nativeSetOption(option, value) }
    }

    @Synchronized
    override fun getOption(option: String): Boolean {
        if (!nativeLibraryLoaded) return false
        return runCatching { nativeGetOption(option) }.getOrDefault(false)
    }

    @Synchronized
    override fun syncUserData(): Boolean {
        if (!nativeLibraryLoaded) return false
        return runCatching { nativeSyncUserData() }.getOrDefault(false)
    }

    override fun getVersion(): String {
        if (!nativeLibraryLoaded) return "unavailable"
        return runCatching { nativeGetVersion() }.getOrDefault("unknown")
    }

    private data class DictFileStat(val length: Long, val lastModified: Long, val count: Int)
    private val dictCountLock = Any()
    private val dictCountCache = HashMap<String, DictFileStat>()

    internal fun countDictionaryEntries(sharedDir: File): Int {
        if (!sharedDir.exists()) return 0
        val dictFiles = sharedDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".dict.yaml") }
            .toList()
        val cachedSnapshot = synchronized(dictCountLock) { HashMap(dictCountCache) }
        val updatedEntries = HashMap<String, DictFileStat>(dictFiles.size * 2)
        var count = 0
        for (file in dictFiles) {
            val pathKey = file.absolutePath
            val len = file.length()
            val mtime = file.lastModified()
            val cached = cachedSnapshot[pathKey]
            if (cached != null && cached.length == len && cached.lastModified == mtime) {
                updatedEntries[pathKey] = cached
                count += cached.count
                continue
            }
            var fileCount = 0
            var inBody = false
            runCatching {
                file.forEachLine(Charsets.UTF_8) { line ->
                    val trimmed = line.trim()
                    if (trimmed == "...") {
                        inBody = true
                    } else if (inBody && trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                        fileCount++
                    }
                }
            }
            val stat = DictFileStat(len, mtime, fileCount)
            updatedEntries[pathKey] = stat
            count += fileCount
        }
        synchronized(dictCountLock) {
            dictCountCache.clear()
            dictCountCache.putAll(updatedEntries)
        }
        return count
    }

    /** Optional all-Pinyin model; native calls share librime's process mutex. */
    @Synchronized fun loadNeuralModel(path: String): Boolean =
        isNativeLoaded && nativeNeuralLoad(path.toByteArray(Charsets.UTF_8))
    @Synchronized fun unloadNeuralModel() { if (isNativeLoaded) nativeNeuralUnload() }
    @Synchronized fun isNeuralModelLoaded(): Boolean = isNativeLoaded && nativeNeuralIsLoaded()
    @Synchronized fun clearNeuralCache() { if (isNativeLoaded) nativeNeuralClearCache() }
    @Synchronized fun setNeuralInspectionPoolSize(size: Int) {
        if (isNativeLoaded) nativeNeuralPoolSize(size)
    }
    @Synchronized fun scoreNeuralCandidates(preceding: String, candidates: List<String>): DoubleArray? =
        if (isNativeLoaded) nativeNeuralScore(preceding.toByteArray(Charsets.UTF_8),
            candidates.map { it.toByteArray(Charsets.UTF_8) }.toTypedArray()) else null
    private external fun nativeNeuralLoad(path: ByteArray): Boolean
    private external fun nativeNeuralUnload()
    private external fun nativeNeuralIsLoaded(): Boolean
    private external fun nativeNeuralClearCache()
    private external fun nativeNeuralPoolSize(size: Int)
    private external fun nativeNeuralScore(preceding: ByteArray, candidates: Array<ByteArray>): DoubleArray?

    private external fun nativeInitialize(sharedDir: String, userDir: String): Boolean
    private external fun nativeDeploy(schemaId: String): Boolean
    private external fun nativeSelectSchema(schemaId: String): Boolean
    private external fun nativeWarmupTempSchema(schemaId: String): Boolean
    private external fun nativeEnterTempSchema(schemaId: String): Boolean
    private external fun nativeExitTempSchema()
    private external fun nativeProcessKey(keyCode: Int, mask: Int): Boolean
    private external fun nativeProcessKeyText(keys: String): Boolean
    private external fun nativeGetPreedit(): String
    private external fun nativeGetPreeditUtf8(): ByteArray
    private external fun nativeGetRawInput(): String
    private external fun nativeGetRawInputUtf8(): ByteArray
    private external fun nativeGetCandidates(maxCount: Int): Array<String>
    private external fun nativeGetCandidatesUtf8(maxCount: Int): Array<ByteArray>
    private external fun nativeProbeCandidatesForCodeUtf8(codeUtf8: ByteArray, maxCount: Int): Array<ByteArray>
    private external fun nativeProbeBatchCodesUtf8(codesUtf8: Array<ByteArray>, maxCount: Int): Array<ByteArray>
    private external fun nativeSelectCandidate(index: Int): String?
    private external fun nativeSelectCandidateUtf8(index: Int): ByteArray?
    private external fun nativeCommitComposition(): String?
    private external fun nativeCommitCompositionUtf8(): ByteArray?
    private external fun nativeGetCommit(): String?
    private external fun nativeGetCommitUtf8(): ByteArray?
    private external fun nativeClearComposition()
    private external fun nativeSetOption(option: String, value: Boolean)
    private external fun nativeGetOption(option: String): Boolean
    private external fun nativeSyncUserData(): Boolean
    private external fun nativeGetVersion(): String

    companion object {
        const val XK_BackSpace = 0xff08
        const val KEY_BACKSPACE = XK_BackSpace
        const val XK_Return = 0xff0d
        const val XK_Escape = 0xff1b
        const val XK_space = 0x0020

        @Volatile
        private var nativeLibraryLoaded: Boolean = false

        init {
            nativeLibraryLoaded = try {
                System.loadLibrary("rime")
                System.loadLibrary("rime_jni")
                true
            } catch (_: UnsatisfiedLinkError) {
                loadHostMacOsNativeLibraries()
            } catch (_: Throwable) {
                false
            }
        }

        private fun loadHostMacOsNativeLibraries(): Boolean {
            val candidates = listOfNotNull(
                System.getProperty("typefree.rime.native.dir")?.takeIf { it.isNotBlank() }?.let { File(it) },
                File("rime/build/host-macos"),
                File("../rime/build/host-macos")
            )
            for (dir in candidates) {
                val librime = File(dir, "librime.dylib")
                val libjni = File(dir, "librime_jni.dylib")
                if (librime.isFile && libjni.isFile) {
                    val loaded = runCatching {
                        System.load(librime.canonicalPath)
                        System.load(libjni.canonicalPath)
                        true
                    }.getOrDefault(false)
                    if (loaded) return true
                }
            }
            return false
        }
    }
}
