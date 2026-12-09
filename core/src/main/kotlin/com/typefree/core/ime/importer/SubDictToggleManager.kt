package com.typefree.core.ime.importer

import com.typefree.core.ime.enhancer.DirectCommandEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Manages hot-pluggable sub-dictionaries (Layer +1, e.g. `flypy_full` for `oqm` 全码字出简让全
 * and user `ext/<name>.dict.yaml` domain lexicons) by writing `<schemaId>.custom.yaml` patches and
 * triggering fast session reloads without altering Layer 0 main dictionary order.
 */
class SubDictToggleManager(
    private val schemaRootDir: File,
    private val userDir: File? = null,
    private val onReloadSession: (schemaId: String) -> Unit = {}
) {
    constructor(
        schemaRootDir: File,
        onReloadSession: (schemaId: String) -> Unit
    ) : this(
        schemaRootDir = schemaRootDir,
        userDir = null,
        onReloadSession = onReloadSession
    )

    data class SubDictDescriptor(
        val name: String,
        val displayName: String,
        val isBuiltIn: Boolean,
        val enabled: Boolean,
        val relativePath: String,
        val entryCount: Int = 0
    )

    data class DictEntryPreview(
        val word: String,
        val code: String,
        val weight: String? = null
    )

    data class DictPreviewPage(
        val totalCount: Int,
        val matchedCount: Int,
        val entries: List<DictEntryPreview>,
        val isBinaryOnly: Boolean = false
    )

    private val schemaStates = HashMap<String, LinkedHashMap<String, Boolean>>()
    private val loadedCustomSignatures = HashMap<String, String>()

    private fun stateMap(schemaId: String): LinkedHashMap<String, Boolean> {
        return schemaStates.getOrPut(schemaId) { LinkedHashMap() }
    }

    private fun resolveCustomFileForRead(schemaId: String): File {
        val sharedCustom = File(schemaRootDir, "$schemaId.custom.yaml")
        if (sharedCustom.isFile) return sharedCustom
        val userCustom = userDir?.let { File(it, "$schemaId.custom.yaml") }
        return if (userCustom != null && userCustom.isFile) userCustom else sharedCustom
    }

    private fun computeCustomSignature(file: File): String {
        return if (file.isFile) "${file.lastModified()}:${file.length()}" else "missing"
    }

    private fun ensureLoadedFromDisk(schemaId: String) {
        if (schemaId.isBlank()) return
        val customFile = resolveCustomFileForRead(schemaId)
        val sig = computeCustomSignature(customFile)
        val prevSig = loadedCustomSignatures[schemaId]
        if (prevSig == sig) return
        loadedCustomSignatures[schemaId] = sig

        val enabledSubDicts = stateMap(schemaId)
        if (!customFile.isFile) return
        val text = runCatching { customFile.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        if (text.isEmpty()) return

        enabledSubDicts.clear()
        val fullDisabledByNewPatch = FULL_CODE_DISABLE_PATCH_REGEX.containsMatchIn(text)
        val fullDisabledByLegacyPatch = text.contains("table_translator@custom_phraseQMZ")
        if (fullDisabledByNewPatch || fullDisabledByLegacyPatch) {
            enabledSubDicts["flypy_full"] = false
        }
        val userDictRegex = Regex("""^\s*"ext_dict_\d+/user_dict":\s*(.+?)\s*$""", RegexOption.MULTILINE)
        userDictRegex.findAll(text).forEach { match ->
            val dictName = match.groupValues[1].trim().trim('"', '\'')
            if (dictName.isNotEmpty() && dictName !in enabledSubDicts) {
                enabledSubDicts[dictName] = true
            }
        }
        // Backward compatibility with legacy v4.0.1 `"ext_dict_N/dictionary": ext/...` patches
        val legacyDictRegex = Regex("""^\s*"ext_dict_\d+/dictionary":\s*(.+?)\s*$""", RegexOption.MULTILINE)
        legacyDictRegex.findAll(text).forEach { match ->
            val dictName = match.groupValues[1].trim().trim('"', '\'')
            if (dictName.isNotEmpty() && dictName !in enabledSubDicts) {
                enabledSubDicts[dictName] = true
            }
        }
    }

    fun isSubDictEnabled(
        subDictName: String,
        defaultEnabled: Boolean = true,
        schemaId: String = "flypy"
    ): Boolean {
        ensureLoadedFromDisk(schemaId)
        return stateMap(schemaId)[subDictName] ?: defaultEnabled
    }

    fun setSubDictEnabled(schemaId: String, subDictName: String, enabled: Boolean) {
        ensureLoadedFromDisk(schemaId)
        stateMap(schemaId)[subDictName] = enabled
        writeCustomYamlPatch(schemaId)
        onReloadSession(schemaId)
    }

    /**
     * Flips `flypy_full` (`custom_phraseQMZ`) for Xiaohe `oqm` command and returns the new state.
     */
    fun toggleFullCodeDict(schemaId: String = "flypy"): Boolean {
        val next = !isSubDictEnabled("flypy_full", defaultEnabled = true, schemaId = schemaId)
        setSubDictEnabled(schemaId, "flypy_full", next)
        return next
    }

    fun listAvailableSubDicts(schemaId: String = "flypy"): List<SubDictDescriptor> {
        ensureLoadedFromDisk(schemaId)
        val result = ArrayList<SubDictDescriptor>()

        val fullDictFile = File(schemaRootDir, "flypy_full.dict.yaml")
        val fullTxtFile = File(schemaRootDir, "flypy_full.txt").takeIf { it.isFile }
            ?: userDir?.let { File(it, "flypy_full.txt") }?.takeIf { it.isFile }
        val fullBinFile = File(schemaRootDir, "build/flypy_full.table.bin")
        val hasFlypyFull = fullDictFile.isFile ||
            fullTxtFile != null ||
            fullBinFile.isFile ||
            (schemaId == "flypy" && File(schemaRootDir, "flypy.schema.yaml").let { f ->
                f.isFile && runCatching { f.readText(StandardCharsets.UTF_8) }.getOrDefault("").contains("flypy_full")
            })
        if (hasFlypyFull) {
            val readableFull = when {
                fullDictFile.isFile -> fullDictFile
                fullTxtFile != null -> fullTxtFile
                else -> null
            }
            result.add(
                SubDictDescriptor(
                    name = "flypy_full",
                    displayName = "全码字词库 (flypy_full)",
                    isBuiltIn = true,
                    enabled = isSubDictEnabled("flypy_full", defaultEnabled = true, schemaId = schemaId),
                    relativePath = when {
                        fullDictFile.isFile -> "flypy_full.dict.yaml"
                        fullTxtFile != null -> "flypy_full.txt"
                        else -> "build/flypy_full.table.bin"
                    },
                    entryCount = readableFull?.let { countDictFileEntries(it) } ?: 0
                )
            )
        }

        val extDir = File(schemaRootDir, "ext")
        if (extDir.isDirectory) {
            extDir.listFiles()
                .orEmpty()
                .filter { it.isFile && it.name.endsWith(".dict.yaml", ignoreCase = true) }
                .sortedBy { it.name }
                .forEach { dictFile ->
                    val stem = dictFile.name.removeSuffix(".dict.yaml")
                    val dictName = "ext/$stem"
                    result.add(
                        SubDictDescriptor(
                            name = dictName,
                            displayName = stem,
                            isBuiltIn = false,
                            enabled = isSubDictEnabled(dictName, defaultEnabled = false, schemaId = schemaId),
                            relativePath = "ext/${dictFile.name}",
                            entryCount = countDictFileEntries(dictFile)
                        )
                    )
                }
        }
        return result
    }

    fun importExtDict(
        sourceFileName: String,
        contentStream: InputStream,
        schemaId: String = "flypy"
    ): SubDictDescriptor {
        val (sanitizedStem, normalizedContent) = normalizeDictOrTsvToRimeYaml(
            sourceFileName = sourceFileName,
            contentStream = contentStream,
            targetDictNamePrefix = "ext/"
        )
        val dictName = "ext/$sanitizedStem"
        val extDir = File(schemaRootDir, "ext")
        extDir.mkdirs()
        val targetFile = File(extDir, "$sanitizedStem.dict.yaml")
        targetFile.writeText(normalizedContent, StandardCharsets.UTF_8)
        writeStableDbTxtForExtDict(dictName, normalizedContent)

        setSubDictEnabled(schemaId, dictName, true)
        return SubDictDescriptor(
            name = dictName,
            displayName = sanitizedStem,
            isBuiltIn = false,
            enabled = true,
            relativePath = "ext/$sanitizedStem.dict.yaml",
            entryCount = countDictFileEntries(targetFile)
        )
    }

    fun previewSubDict(
        subDictName: String,
        query: String = "",
        limit: Int = 500
    ): DictPreviewPage {
        val clean = subDictName.trim()
        if (clean == "flypy_full") {
            val candidates = listOfNotNull(
                File(schemaRootDir, "flypy_full.dict.yaml"),
                File(schemaRootDir, "flypy_full.txt"),
                userDir?.let { File(it, "flypy_full.txt") }
            )
            val textFile = candidates.firstOrNull { it.isFile }
            if (textFile != null) {
                return previewDictFile(textFile, query = query, limit = limit)
            }
            val binExists = File(schemaRootDir, "build/flypy_full.table.bin").isFile
            return DictPreviewPage(
                totalCount = 0,
                matchedCount = 0,
                entries = emptyList(),
                isBinaryOnly = binExists
            )
        }
        if (!clean.startsWith("ext/")) {
            return DictPreviewPage(0, 0, emptyList())
        }
        val stem = clean.removePrefix("ext/").removeSuffix(".dict.yaml").trim()
        if (stem.isEmpty() || stem.contains('/') || stem.contains('\\') || stem.contains("..")) {
            return DictPreviewPage(0, 0, emptyList())
        }
        val yamlFile = File(schemaRootDir, "ext/$stem.dict.yaml")
        if (yamlFile.isFile) {
            return previewDictFile(yamlFile, query = query, limit = limit)
        }
        val txtFile = File(schemaRootDir, "ext/$stem.txt")
        if (txtFile.isFile) {
            return previewDictFile(txtFile, query = query, limit = limit)
        }
        return DictPreviewPage(0, 0, emptyList())
    }

    fun removeExtDict(schemaId: String, subDictName: String): Boolean {
        val clean = subDictName.trim()
        if (!clean.startsWith("ext/")) return false
        val stem = clean.removePrefix("ext/").removeSuffix(".dict.yaml").trim()
        if (stem.isEmpty() || stem.contains('/') || stem.contains('\\') || stem.contains("..")) {
            return false
        }
        ensureLoadedFromDisk(schemaId)
        val dictKey = "ext/$stem"
        stateMap(schemaId).remove(dictKey)
        val yamlFile = File(schemaRootDir, "ext/$stem.dict.yaml")
        val sharedTxt = File(schemaRootDir, "ext/$stem.txt")
        val userTxt = userDir?.let { File(it, "ext/$stem.txt") }
        var deleted = false
        if (yamlFile.isFile && yamlFile.delete()) deleted = true
        if (sharedTxt.isFile && sharedTxt.delete()) deleted = true
        if (userTxt != null && userTxt.isFile) userTxt.delete()
        writeCustomYamlPatch(schemaId)
        onReloadSession(schemaId)
        return deleted
    }

    fun loadEnabledExtReverseLookup(schemaId: String = "flypy"): Map<String, List<String>> {
        val merged = LinkedHashMap<String, MutableList<String>>()
        for (descriptor in listAvailableSubDicts(schemaId)) {
            if (descriptor.isBuiltIn || !descriptor.enabled) continue
            val dictFile = File(schemaRootDir, descriptor.relativePath)
            if (!dictFile.isFile) continue
            val parsed = runCatching {
                dictFile.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                    DirectCommandEngine.loadReverseLookupFromDictLines(lines)
                }
            }.getOrDefault(emptyMap())
            for ((word, codes) in parsed) {
                val dst = merged.getOrPut(word) { ArrayList(codes.size) }
                for (code in codes) {
                    if (code !in dst) {
                        dst.add(code)
                    }
                }
            }
        }
        return merged
    }

    /**
     * Loads `code -> [word1, word2, ...]` for all enabled `ext/<stem>.dict.yaml` sub-dictionaries
     * without filtering `ok*` zero-initial syllables (e.g. Xiaohe `奥特曼 -> oktm`, `思维链 -> swlm`),
     * so `CodetableEnhancedInputEngine` blocks empty-code reverse-split and merges candidates cleanly.
     */
    fun loadEnabledExtCodeToWords(schemaId: String = "flypy"): Map<String, List<String>> {
        val merged = LinkedHashMap<String, MutableList<String>>()
        for (descriptor in listAvailableSubDicts(schemaId)) {
            if (descriptor.isBuiltIn || !descriptor.enabled) continue
            val dictFile = File(schemaRootDir, descriptor.relativePath)
            if (!dictFile.isFile) continue
            runCatching {
                dictFile.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                    for ((word, code, _) in parseRimeDictBodyRows(lines)) {
                        val normalizedCode = code.lowercase().trimEnd('\'')
                        if (word.isEmpty() || normalizedCode.isEmpty()) continue
                        val dst = merged.getOrPut(normalizedCode) { ArrayList(2) }
                        if (word !in dst) {
                            dst.add(word)
                        }
                    }
                }
            }
        }
        return merged
    }

    /**
     * Ensures `<schemaId>.custom.yaml` (upgrading legacy `dictionary: ext/...` patches if present)
     * and `ext/<stem>.txt` `stabledb` tables are synchronized to both `schemaRootDir` and `userDir`
     * prior to `librime` deployment.
     */
    fun syncPreparedFilesForSchema(schemaId: String) {
        if (schemaId.isBlank()) return
        ensureLoadedFromDisk(schemaId)
        val sharedCustom = File(schemaRootDir, "$schemaId.custom.yaml")
        val userCustom = userDir?.let { File(it, "$schemaId.custom.yaml") }
        if (!sharedCustom.isFile && (userCustom == null || !userCustom.isFile)) {
            return
        }
        val state = stateMap(schemaId)
        val hasEnabledExt = state.any { it.key != "flypy_full" && it.value }
        val fullDisabled = state["flypy_full"] == false
        val sharedText = if (sharedCustom.isFile) {
            runCatching { sharedCustom.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
        val userText = if (userCustom != null && userCustom.isFile) {
            runCatching { userCustom.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
        val hasBrokenMinusPatch = sharedText.contains("engine/translators/-") ||
            userText.contains("engine/translators/-")
        val needsLegacyUpgrade = hasBrokenMinusPatch || (hasEnabledExt && !sharedText.contains("/user_dict\":"))
        val userOutOfSync = userCustom != null &&
            userCustom.absolutePath != sharedCustom.absolutePath &&
            (!userCustom.isFile || userText != sharedText)

        if (needsLegacyUpgrade || userOutOfSync || hasEnabledExt || fullDisabled) {
            writeCustomYamlPatch(schemaId)
        }
    }

    private fun writeStableDbTxtForExtDict(dictName: String, dictYamlContent: String? = null) {
        val cleanName = dictName.trim()
        if (!cleanName.startsWith("ext/")) return
        val stem = cleanName.removePrefix("ext/").trim()
        if (stem.isEmpty() || stem.contains('/') || stem.contains('\\') || stem.contains("..")) return

        val yamlFile = File(schemaRootDir, "ext/$stem.dict.yaml")
        val rawYaml = dictYamlContent ?: if (yamlFile.isFile) {
            runCatching { yamlFile.readText(StandardCharsets.UTF_8) }.getOrNull()
        } else {
            null
        } ?: return

        val stableTxtContent = buildString {
            appendLine("# Rime table")
            appendLine("# coding: utf-8")
            appendLine("#@/db_name\t$cleanName")
            appendLine("#@/db_type\tstabledb")
            for ((word, code, weight) in parseRimeDictBodyRows(rawYaml.lineSequence())) {
                if (weight != null) {
                    appendLine("$word\t$code\t$weight")
                } else {
                    appendLine("$word\t$code")
                }
            }
        }
        val sharedTxt = File(schemaRootDir, "ext/$stem.txt")
        sharedTxt.parentFile?.mkdirs()
        sharedTxt.writeText(stableTxtContent, StandardCharsets.UTF_8)

        val targetUserDir = userDir
        if (targetUserDir != null && targetUserDir.absolutePath != schemaRootDir.absolutePath) {
            val userTxt = File(targetUserDir, "ext/$stem.txt")
            userTxt.parentFile?.mkdirs()
            userTxt.writeText(stableTxtContent, StandardCharsets.UTF_8)
        }
    }

    private fun ensureStableDbFilesForEnabledExtDicts(extraEnabled: List<String>) {
        for (extDict in extraEnabled) {
            if (!extDict.startsWith("ext/")) continue
            val stem = extDict.removePrefix("ext/").trim()
            if (stem.isEmpty()) continue
            val yamlFile = File(schemaRootDir, "ext/$stem.dict.yaml")
            if (!yamlFile.isFile) continue
            val sharedTxt = File(schemaRootDir, "ext/$stem.txt")
            val userTxt = userDir?.takeIf { it.absolutePath != schemaRootDir.absolutePath }
                ?.let { File(it, "ext/$stem.txt") }
            val needsWrite = !sharedTxt.isFile ||
                sharedTxt.lastModified() < yamlFile.lastModified() ||
                (userTxt != null && (!userTxt.isFile || userTxt.lastModified() < sharedTxt.lastModified()))
            if (needsWrite) {
                writeStableDbTxtForExtDict(extDict)
            }
        }
    }

    private fun parseRimeDictBodyRows(lines: Sequence<String>): List<Triple<String, String, String?>> {
        val rows = ArrayList<Triple<String, String, String?>>()
        var inYamlHeader = false
        var isRimeDictYaml = false
        for (raw in lines) {
            val clean = raw.removePrefix("\uFEFF")
            val trimmed = clean.trim()
            if (trimmed == "---") {
                inYamlHeader = true
                isRimeDictYaml = true
                continue
            }
            if (inYamlHeader) {
                if (trimmed == "...") inYamlHeader = false
                continue
            }
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = clean.split('\t')
            if (cols.size < 2) continue
            val c0 = cols[0].trim()
            val c1 = cols[1].trim()
            if (c0.isEmpty() || c1.isEmpty()) continue
            val (word, code) = if (isRimeDictYaml || !c0.all { it in 'a'..'z' || it in 'A'..'Z' || it == ';' || it == '\'' }) {
                c0 to c1.lowercase()
            } else {
                c1 to c0.lowercase()
            }
            val weight = cols.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            rows.add(Triple(word, code, weight))
        }
        return rows
    }

    private fun resolveFullCodeTranslatorNamespaces(schemaId: String): List<String> {
        val candidates = listOfNotNull(
            File(schemaRootDir, "$schemaId.schema.yaml").takeIf { it.isFile },
            userDir?.let { File(it, "$schemaId.schema.yaml") }?.takeIf { it.isFile }
        )
        val found = LinkedHashSet<String>()
        for (schemaFile in candidates) {
            val text = runCatching { schemaFile.readText(StandardCharsets.UTF_8) }.getOrNull() ?: continue
            var currentTopSection: String? = null
            for (rawLine in text.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val indent = rawLine.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
                if (indent == 0 && trimmed.endsWith(":") && !trimmed.startsWith("-")) {
                    currentTopSection = trimmed.removeSuffix(":").trim().trim('"', '\'')
                    continue
                }
                val section = currentTopSection ?: continue
                if (section in NON_TRANSLATOR_TOP_SECTIONS) continue
                if (trimmed.startsWith("user_dict:") || trimmed.startsWith("dictionary:")) {
                    val value = trimmed.substringAfter(":").substringBefore("#").trim().trim('"', '\'')
                    if (value == "flypy_full") {
                        found.add(section)
                    }
                }
            }
            if (found.isNotEmpty()) break
        }
        if (found.isEmpty()) {
            found.add(DEFAULT_FULL_CODE_TRANSLATOR_NAMESPACE)
        }
        return found.toList()
    }

    private fun writeCustomYamlPatch(schemaId: String) {
        schemaRootDir.mkdirs()
        val customFile = File(schemaRootDir, "$schemaId.custom.yaml")
        val enabledSubDicts = stateMap(schemaId)
        val fullEnabled = enabledSubDicts["flypy_full"] ?: true
        val extraEnabled = enabledSubDicts.entries
            .filter { it.key != "flypy_full" && it.value }
            .map { it.key }

        ensureStableDbFilesForEnabledExtDicts(extraEnabled)

        val content = buildString {
            appendLine("# Generated by TypeFree SubDictToggleManager")
            if (fullEnabled && extraEnabled.isEmpty()) {
                appendLine("patch: {}")
            } else {
                appendLine("patch:")
                if (!fullEnabled) {
                    // librime ConfigCompiler does not support `engine/translators/-` list removal
                    // (it fails TypeCheckedCopyOnWrite and aborts compiled schema output).
                    // Disabling `enable_user_dict` + clearing `dictionary` cleanly mutes the
                    // full-code TableTranslator while keeping the primary codetable untouched.
                    for (ns in resolveFullCodeTranslatorNamespaces(schemaId)) {
                        appendLine("  \"$ns/enable_user_dict\": false")
                        appendLine("  \"$ns/dictionary\": \"\"")
                    }
                }
                if (extraEnabled.isNotEmpty()) {
                    appendLine("  \"engine/translators/+\":")
                    extraEnabled.forEachIndexed { idx, _ ->
                        appendLine("    - table_translator@ext_dict_$idx")
                    }
                    extraEnabled.forEachIndexed { idx, extDict ->
                        val tag = "ext_dict_$idx"
                        appendLine("  \"$tag/dictionary\": \"\"")
                        appendLine("  \"$tag/user_dict\": $extDict")
                        appendLine("  \"$tag/db_class\": stabledb")
                        appendLine("  \"$tag/enable_sentence\": false")
                        appendLine("  \"$tag/enable_completion\": false")
                        appendLine("  \"$tag/initial_quality\": -1")
                    }
                }
            }
        }
        val existingShared = if (customFile.isFile) {
            runCatching { customFile.readText(StandardCharsets.UTF_8) }.getOrNull()
        } else {
            null
        }
        if (existingShared != content) {
            customFile.writeText(content, StandardCharsets.UTF_8)
        }
        val targetUserDir = userDir
        if (targetUserDir != null && targetUserDir.absolutePath != schemaRootDir.absolutePath) {
            targetUserDir.mkdirs()
            val userCustomFile = File(targetUserDir, "$schemaId.custom.yaml")
            val existingUser = if (userCustomFile.isFile) {
                runCatching { userCustomFile.readText(StandardCharsets.UTF_8) }.getOrNull()
            } else {
                null
            }
            if (existingUser != content) {
                userCustomFile.writeText(content, StandardCharsets.UTF_8)
            }
        }
        loadedCustomSignatures[schemaId] = computeCustomSignature(customFile)
    }

    private fun sanitizeFileStem(raw: String): String {
        val replaced = raw.replace(Regex("""[^A-Za-z0-9_\-\u4E00-\u9FFF]"""), "_")
            .replace(Regex("""_+"""), "_")
            .trim('_', '-', '.')
        return replaced.take(64)
    }

    private fun normalizeRimeDictYaml(rawText: String, dictName: String, fileName: String): String {
        val lines = rawText.lines()
        val ellipsisIndex = lines.indexOfFirst { it.trim() == "..." }
        if (ellipsisIndex < 0) {
            throw IllegalArgumentException("词库语法错误：$fileName 缺失独立的 `...` 表头结束分隔行")
        }
        val headerLines = lines.subList(0, ellipsisIndex).toMutableList()
        val bodyLines = lines.subList(ellipsisIndex + 1, lines.size)

        val nameIdx = headerLines.indexOfFirst { it.trimStart().startsWith("name:") }
        if (nameIdx >= 0) {
            headerLines[nameIdx] = "name: $dictName"
        } else {
            val dashIdx = headerLines.indexOfFirst { it.trim() == "---" }
            if (dashIdx >= 0) {
                headerLines.add(dashIdx + 1, "name: $dictName")
            } else {
                headerLines.add(0, "---")
                headerLines.add(1, "name: $dictName")
            }
        }

        return buildString {
            headerLines.forEach { appendLine(it) }
            appendLine("...")
            bodyLines.forEachIndexed { idx, line ->
                if (idx < bodyLines.lastIndex || line.isNotEmpty()) {
                    appendLine(line)
                }
            }
        }
    }

    private fun convertTsvToRimeDictYaml(rawText: String, dictName: String, fileName: String): String {
        val parsedRows = ArrayList<List<String>>()
        for (rawLine in rawText.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = rawLine.split('\t').map { it.trim() }
            if (cols.size >= 2 && cols[0].isNotEmpty() && cols[1].isNotEmpty()) {
                parsedRows.add(cols)
            }
        }
        if (parsedRows.isEmpty()) {
            throw IllegalArgumentException("未检测到有效的制表符词条: $fileName")
        }

        fun isAsciiCodeToken(token: String): Boolean {
            return token.isNotEmpty() && token.all { it in 'a'..'z' || it in 'A'..'Z' || it == ';' || it == '\'' }
        }

        var col0CodeVotes = 0
        var col1CodeVotes = 0
        for (cols in parsedRows.take(64)) {
            val c0 = isAsciiCodeToken(cols[0])
            val c1 = isAsciiCodeToken(cols[1])
            if (c0 && !c1) col0CodeVotes++
            else if (!c0 && c1) col1CodeVotes++
        }
        val codeFirst = col0CodeVotes > col1CodeVotes

        val entries = ArrayList<String>(parsedRows.size)
        for (cols in parsedRows) {
            if (codeFirst) {
                val code = cols[0].lowercase()
                if (cols.size == 3 && cols[2].all { it.isDigit() }) {
                    entries.add("${cols[1]}\t$code\t${cols[2]}")
                } else {
                    for (word in cols.drop(1)) {
                        if (word.isNotEmpty()) {
                            entries.add("$word\t$code")
                        }
                    }
                }
            } else {
                val word = cols[0]
                val code = cols[1].lowercase()
                if (cols.size >= 3 && cols[2].all { it.isDigit() }) {
                    entries.add("$word\t$code\t${cols[2]}")
                } else {
                    entries.add("$word\t$code")
                }
            }
        }
        if (entries.isEmpty()) {
            throw IllegalArgumentException("未检测到有效的词条映射: $fileName")
        }

        return buildString {
            appendLine("# Rime dictionary - Imported by TypeFree")
            appendLine("# encoding: utf-8")
            appendLine("---")
            appendLine("name: $dictName")
            appendLine("version: \"1.0\"")
            appendLine("sort: original")
            appendLine("use_preset_vocabulary: false")
            appendLine("...")
            entries.forEach { appendLine(it) }
        }
    }

    private fun readBoundedBytes(stream: InputStream): ByteArray {
        val buffer = ByteArray(16 * 1024)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val n = stream.read(buffer)
            if (n <= 0) break
            total += n
            if (total > MAX_EXT_DICT_BYTES) {
                throw IllegalArgumentException("扩展词库体积超过 64MB 上限")
            }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun decodeUtf8OrGb18030(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        val strictUtf8 = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            strictUtf8.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("GB18030"))
        }
    }

    companion object {
        private const val MAX_EXT_DICT_BYTES = 64L * 1024L * 1024L
        private const val DEFAULT_FULL_CODE_TRANSLATOR_NAMESPACE = "custom_phraseQMZ"
        private val NON_TRANSLATOR_TOP_SECTIONS = setOf(
            "schema", "switches", "engine", "speller", "translator",
            "reverse_lookup", "punctuator", "key_binder", "recognizer", "menu"
        )
        private val FULL_CODE_DISABLE_PATCH_REGEX = Regex(
            """^\s*"[^"]+/enable_user_dict":\s*false\s*$""",
            RegexOption.MULTILINE
        )

        private val VALID_MANDARIN_SYLLABLES: Set<String> = setOf(
            "a", "ai", "an", "ang", "ao",
            "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biao", "bie", "bin", "bing", "bo", "bu",
            "ca", "cai", "can", "cang", "cao", "ce", "cei", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou", "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo",
            "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo",
            "e", "ei", "en", "eng", "er",
            "fa", "fan", "fang", "fei", "fen", "feng", "fiao", "fo", "fou", "fu",
            "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
            "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng", "hm", "hng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
            "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong", "jiu", "ju", "juan", "jue", "jun",
            "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
            "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long", "lou", "lu", "luan", "lue", "lun", "luo", "lv", "lve",
            "m", "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
            "n", "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ng", "ni", "nia", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nue", "nun", "nuo", "nv", "nve",
            "o", "ou",
            "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
            "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong", "qiu", "qu", "quan", "que", "qun",
            "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "rua", "ruan", "rui", "run", "ruo",
            "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou", "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo",
            "ta", "tai", "tan", "tang", "tao", "te", "tei", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
            "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
            "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun",
            "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun",
            "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhei", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo"
        )

        /**
         * Splits concatenated Mandarin pinyin such as `"siweilian"` or `"xi'an"` into space-separated
         * syllables (`"si wei lian"`, `"xi an"`), preferring exact alignment with [expectedSyllableCount]
         * when `word` is pure CJK so `"lian"` vs `"li an"` disambiguates deterministically.
         */
        internal fun normalizeOrSplitPinyinCode(rawCode: String, word: String): String {
            val cleaned = rawCode.trim().lowercase().replace("ü", "v")
            if (cleaned.isEmpty()) return ""
            if (cleaned.contains(' ')) {
                return cleaned.split(Regex("""\s+""")).filter { it.isNotEmpty() }.joinToString(" ")
            }
            val apostropheParts = cleaned.split('\'').map { it.trim() }.filter { it.isNotEmpty() }
            val cjkCount = word.codePoints().filter { cp ->
                (cp in 0x4E00..0x9FFF) || (cp in 0x3400..0x4DBF) || (cp in 0x20000..0x2A6DF)
            }.count().toInt()
            if (apostropheParts.size > 1 && apostropheParts.all { it in VALID_MANDARIN_SYLLABLES }) {
                return apostropheParts.joinToString(" ")
            }
            if (cjkCount <= 1 && cleaned in VALID_MANDARIN_SYLLABLES) {
                return cleaned
            }

            fun segmentPart(s: String, targetCount: Int?): List<String>? {
                if (s.isEmpty()) return if (targetCount == null || targetCount == 0) emptyList() else null
                val memo = HashMap<Pair<Int, Int>, List<String>?>()
                fun dfs(pos: Int, used: Int): List<String>? {
                    if (targetCount != null && used > targetCount) return null
                    if (pos == s.length) {
                        return if (targetCount == null || used == targetCount) emptyList() else null
                    }
                    if (targetCount != null) {
                        val remSyllables = targetCount - used
                        val remChars = s.length - pos
                        if (remSyllables <= 0 || remChars < remSyllables || remChars > remSyllables * 6) {
                            return null
                        }
                    }
                    val key = pos to used
                    if (memo.containsKey(key)) return memo[key]
                    val maxLen = minOf(6, s.length - pos)
                    for (len in maxLen downTo 1) {
                        val sub = s.substring(pos, pos + len)
                        if (sub in VALID_MANDARIN_SYLLABLES) {
                            val rest = dfs(pos + len, used + 1)
                            if (rest != null) {
                                val ans = ArrayList<String>(1 + rest.size)
                                ans.add(sub)
                                ans.addAll(rest)
                                memo[key] = ans
                                return ans
                            }
                        }
                    }
                    memo[key] = null
                    return null
                }
                return dfs(0, 0)
            }

            val stripped = cleaned.replace("'", "")
            if (cjkCount >= 2) {
                segmentPart(stripped, cjkCount)?.let { return it.joinToString(" ") }
            }
            segmentPart(stripped, null)?.let { return it.joinToString(" ") }
            return cleaned
        }

        private fun isPureCjkPhrase(word: String): Boolean {
            if (word.isEmpty()) return false
            var count = 0
            val iter = word.codePoints().iterator()
            while (iter.hasNext()) {
                val cp = iter.nextInt()
                val isCjk = (cp in 0x4E00..0x9FFF) || (cp in 0x3400..0x4DBF) || (cp in 0x20000..0x2A6DF)
                if (!isCjk) return false
                count++
            }
            return count >= 1
        }

        fun normalizeDictOrTsvToRimeYaml(
            sourceFileName: String,
            contentStream: InputStream,
            targetDictNamePrefix: String = "ext/"
        ): Pair<String, String> {
            val baseName = sourceFileName
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .trim()
            val lower = baseName.lowercase()
            val (rawStem, isDictYaml) = when {
                lower.endsWith(".dict.yaml") -> baseName.dropLast(".dict.yaml".length) to true
                lower.endsWith(".yaml") -> baseName.dropLast(".yaml".length) to true
                lower.endsWith(".yml") -> baseName.dropLast(".yml".length) to true
                lower.endsWith(".tsv") -> baseName.dropLast(".tsv".length) to false
                lower.endsWith(".txt") -> baseName.dropLast(".txt".length) to false
                else -> throw IllegalArgumentException("不支持的扩展词库格式: $baseName（仅支持 .dict.yaml / .tsv / .txt）")
            }

            val sanitizedStem = sanitizeStemStatic(rawStem)
            if (sanitizedStem.isEmpty()) {
                throw IllegalArgumentException("无效的扩展词库文件名: $sourceFileName")
            }

            val rawText = decodeUtf8OrGb18030Static(readBoundedBytesStatic(contentStream))
                .removePrefix("\uFEFF")
                .replace("\r\n", "\n")
                .replace('\r', '\n')

            val isPinyinMode = targetDictNamePrefix.startsWith("cn_dicts/")
            val dictName = "$targetDictNamePrefix$sanitizedStem"
            val normalizedContent = if (isDictYaml || rawText.lineSequence().any { it.trim() == "..." }) {
                normalizeRimeDictYamlStatic(rawText, dictName, baseName, isPinyinMode = isPinyinMode)
            } else {
                convertTsvToRimeDictYamlStatic(rawText, dictName, baseName, isPinyinMode = isPinyinMode)
            }
            return sanitizedStem to normalizedContent
        }

        private fun sanitizeStemStatic(raw: String): String {
            val replaced = raw.replace(Regex("""[^A-Za-z0-9_\-\u4E00-\u9FFF]"""), "_")
                .replace(Regex("""_+"""), "_")
                .trim('_', '-', '.')
            return replaced.take(64)
        }

        private fun normalizePinyinBodyLine(rawLine: String): String {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return rawLine
            val cols = if (rawLine.contains('\t')) {
                rawLine.split('\t').map { it.trim() }
            } else {
                parseSpaceSeparatedPinyinRow(trimmed)
            }
            if (cols.isEmpty() || cols[0].isEmpty()) return rawLine
            if (cols.size == 1) {
                return cols[0]
            }
            val rawC0 = cols[0]
            val rawC1 = cols[1]
            fun looksLikeAsciiCode(s: String): Boolean =
                s.isNotEmpty() &&
                    s.any { it in 'a'..'z' || it in 'A'..'Z' } &&
                    s.all { it in 'a'..'z' || it in 'A'..'Z' || it == ' ' || it == '\'' || it == ';' }
            val isCodeFirstTab = rawLine.contains('\t') &&
                looksLikeAsciiCode(rawC0) &&
                rawC1.any { it.code > 127 } &&
                !looksLikeAsciiCode(rawC1)
            val c0 = if (isCodeFirstTab) rawC1 else rawC0
            val c1 = if (isCodeFirstTab) rawC0 else rawC1
            // `思维链\t100` (word + weight, no pinyin) -> `思维链\t\t100` so Rime auto-encodes via `8105`!
            if (c1.isNotEmpty() && c1.all { it.isDigit() }) {
                return "$c0\t\t$c1"
            }
            if (c1.isEmpty()) {
                val w = cols.getOrNull(2)?.takeIf { it.isNotEmpty() }
                return if (w != null) "$c0\t\t$w" else c0
            }
            val splitCode = normalizeOrSplitPinyinCode(c1, c0)
            val weight = cols.getOrNull(2)?.takeIf { it.isNotEmpty() }
            // If `word` is pure CJK (length >= 2) and `splitCode` still has no spaces (unparseable code like a 4-letter Flypy code `swlm`!),
            // drop the non-pinyin code so `librime` auto-encodes `思维链` cleanly via `8105`!
            val syllables = splitCode.split(' ').filter { it.isNotEmpty() }
            val validPinyinSyllables = syllables.isNotEmpty() && syllables.all { it in VALID_MANDARIN_SYLLABLES }
            if (!validPinyinSyllables && isPureCjkPhrase(c0)) {
                return if (weight != null && weight.all { it.isDigit() }) "$c0\t\t$weight" else c0
            }
            return if (weight != null) "$c0\t$splitCode\t$weight" else "$c0\t$splitCode"
        }

        private fun parseSpaceSeparatedPinyinRow(trimmed: String): List<String> {
            val tokens = trimmed.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (tokens.size <= 1) return tokens
            fun isAsciiToken(t: String) = t.any { it in 'a'..'z' || it in 'A'..'Z' } &&
                t.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }
            val firstNonCjk = tokens.indexOfFirst { isAsciiToken(it) || it.all(Char::isDigit) }
            if (firstNonCjk <= 0) {
                // Check code-first (`si wei lian 思维链 100`)
                val firstWordIdx = tokens.indexOfFirst { !isAsciiToken(it) && !it.all(Char::isDigit) }
                if (firstWordIdx > 0 && tokens.subList(0, firstWordIdx).all { isAsciiToken(it) }) {
                    val code = tokens.subList(0, firstWordIdx).joinToString(" ")
                    val word = tokens[firstWordIdx]
                    val weight = tokens.getOrNull(firstWordIdx + 1)?.takeIf { it.all(Char::isDigit) }
                    return if (weight != null) listOf(word, code, weight) else listOf(word, code)
                }
                return listOf(trimmed)
            }
            val word = tokens.subList(0, firstNonCjk).joinToString(" ")
            val rest = tokens.subList(firstNonCjk, tokens.size)
            if (rest.size == 1 && rest[0].all(Char::isDigit)) {
                return listOf(word, rest[0])
            }
            val trailingWeight = rest.lastOrNull()?.takeIf { rest.size >= 2 && it.all(Char::isDigit) }
            val codeTokens = if (trailingWeight != null) rest.dropLast(1) else rest
            return if (codeTokens.all { isAsciiToken(it) }) {
                val code = codeTokens.joinToString(" ")
                if (trailingWeight != null) listOf(word, code, trailingWeight) else listOf(word, code)
            } else {
                listOf(trimmed)
            }
        }

        private fun normalizeRimeDictYamlStatic(
            rawText: String,
            dictName: String,
            fileName: String,
            isPinyinMode: Boolean = false
        ): String {
            val lines = rawText.lines()
            val ellipsisIndex = lines.indexOfFirst { it.trim() == "..." }
            if (ellipsisIndex < 0) {
                throw IllegalArgumentException("词库语法错误：$fileName 缺失独立的 `...` 表头结束分隔行")
            }
            val headerLines = lines.subList(0, ellipsisIndex).toMutableList()
            val bodyLines = lines.subList(ellipsisIndex + 1, lines.size)

            val nameIdx = headerLines.indexOfFirst { it.trimStart().startsWith("name:") }
            if (nameIdx >= 0) {
                headerLines[nameIdx] = "name: $dictName"
            } else {
                val dashIdx = headerLines.indexOfFirst { it.trim() == "---" }
                if (dashIdx >= 0) {
                    headerLines.add(dashIdx + 1, "name: $dictName")
                } else {
                    headerLines.add(0, "---")
                    headerLines.add(1, "name: $dictName")
                }
            }

            return buildString {
                headerLines.forEach { appendLine(it) }
                appendLine("...")
                bodyLines.forEachIndexed { idx, line ->
                    if (idx < bodyLines.lastIndex || line.isNotEmpty()) {
                        appendLine(if (isPinyinMode) normalizePinyinBodyLine(line) else line)
                    }
                }
            }
        }

        private fun convertTsvToRimeDictYamlStatic(
            rawText: String,
            dictName: String,
            fileName: String,
            isPinyinMode: Boolean = false
        ): String {
            if (isPinyinMode) {
                val pinyinEntries = ArrayList<String>()
                for (rawLine in rawText.lineSequence()) {
                    val trimmed = rawLine.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                    val normalized = normalizePinyinBodyLine(rawLine).trim()
                    if (normalized.isNotEmpty()) {
                        pinyinEntries.add(normalized)
                    }
                }
                if (pinyinEntries.isEmpty()) {
                    throw IllegalArgumentException("未检测到有效的词条: $fileName")
                }
                return buildString {
                    appendLine("# Rime dictionary - Imported by TypeFree")
                    appendLine("# encoding: utf-8")
                    appendLine("---")
                    appendLine("name: $dictName")
                    appendLine("version: \"1.0\"")
                    appendLine("sort: by_weight")
                    appendLine("use_preset_vocabulary: false")
                    appendLine("...")
                    pinyinEntries.forEach { appendLine(it) }
                }
            }

            val parsedRows = ArrayList<List<String>>()
            for (rawLine in rawText.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val cols = rawLine.split('\t').map { it.trim() }
                if (cols.size >= 2 && cols[0].isNotEmpty() && cols[1].isNotEmpty()) {
                    parsedRows.add(cols)
                }
            }
            if (parsedRows.isEmpty()) {
                throw IllegalArgumentException("未检测到有效的制表符词条: $fileName")
            }

            fun isAsciiCodeToken(token: String): Boolean {
                return token.isNotEmpty() &&
                    token.any { it in 'a'..'z' || it in 'A'..'Z' } &&
                    token.all { it in 'a'..'z' || it in 'A'..'Z' || it == ';' || it == '\'' || it == ' ' }
            }

            var col0CodeVotes = 0
            var col1CodeVotes = 0
            for (cols in parsedRows.take(64)) {
                val c0 = isAsciiCodeToken(cols[0])
                val c1 = isAsciiCodeToken(cols[1])
                if (c0 && !c1) col0CodeVotes++
                else if (!c0 && c1) col1CodeVotes++
            }
            val codeFirst = col0CodeVotes > col1CodeVotes

            val entries = ArrayList<String>(parsedRows.size)
            for (cols in parsedRows) {
                if (codeFirst) {
                    val code = cols[0].lowercase()
                    if (cols.size == 3 && cols[2].all { it.isDigit() }) {
                        entries.add("${cols[1]}\t$code\t${cols[2]}")
                    } else {
                        for (word in cols.drop(1)) {
                            if (word.isNotEmpty()) {
                                entries.add("$word\t$code")
                            }
                        }
                    }
                } else {
                    val word = cols[0]
                    val code = cols[1].lowercase()
                    if (cols.size >= 3 && cols[2].all { it.isDigit() }) {
                        entries.add("$word\t$code\t${cols[2]}")
                    } else {
                        entries.add("$word\t$code")
                    }
                }
            }
            if (entries.isEmpty()) {
                throw IllegalArgumentException("未检测到有效的词条映射: $fileName")
            }

            return buildString {
                appendLine("# Rime dictionary - Imported by TypeFree")
                appendLine("# encoding: utf-8")
                appendLine("---")
                appendLine("name: $dictName")
                appendLine("version: \"1.0\"")
                appendLine("sort: original")
                appendLine("use_preset_vocabulary: false")
                appendLine("...")
                entries.forEach { appendLine(it) }
            }
        }

        private fun readBoundedBytesStatic(stream: InputStream): ByteArray {
            val buffer = ByteArray(16 * 1024)
            val out = ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val n = stream.read(buffer)
                if (n <= 0) break
                total += n
                if (total > MAX_EXT_DICT_BYTES) {
                    throw IllegalArgumentException("扩展词库体积超过 64MB 上限")
                }
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }

        private fun decodeUtf8OrGb18030Static(bytes: ByteArray): String {
            if (bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()
            ) {
                return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
            }
            val strictUtf8 = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                strictUtf8.decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, Charset.forName("GB18030"))
            }
        }

        fun countDictFileEntries(file: File): Int {
            if (!file.isFile) return 0
            return previewDictFile(file, query = "", limit = 0).totalCount
        }

        fun previewDictFile(
            file: File,
            query: String = "",
            limit: Int = 500
        ): DictPreviewPage {
            if (!file.isFile) return DictPreviewPage(0, 0, emptyList())
            val q = query.trim().lowercase()
            val entries = ArrayList<DictEntryPreview>(limit.coerceIn(0, 1000))
            var totalCount = 0
            var matchedCount = 0

            fun emitEntry(word: String, code: String, weight: String?) {
                if (word.isEmpty()) return
                totalCount++
                val matches = q.isEmpty() ||
                    word.lowercase().contains(q) ||
                    code.lowercase().contains(q)
                if (matches) {
                    matchedCount++
                    if (entries.size < limit) {
                        entries.add(DictEntryPreview(word = word, code = code, weight = weight))
                    }
                }
            }

            fun isAsciiCodeToken(token: String): Boolean {
                return token.isNotEmpty() &&
                    token.any { it in 'a'..'z' || it in 'A'..'Z' } &&
                    token.all { it in 'a'..'z' || it in 'A'..'Z' || it == ';' || it == '\'' || it == ' ' }
            }

            runCatching {
                file.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                    var inYamlHeader = false
                    var isRimeDictYaml = false
                    for (raw in lines) {
                        val clean = raw.removePrefix("\uFEFF")
                        val trimmed = clean.trim()
                        if (trimmed == "---") {
                            inYamlHeader = true
                            isRimeDictYaml = true
                            continue
                        }
                        if (inYamlHeader) {
                            if (trimmed == "...") inYamlHeader = false
                            continue
                        }
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                        val cols = clean.split('\t')
                        if (cols.size == 1) {
                            emitEntry(word = cols[0].trim(), code = "", weight = null)
                            continue
                        }
                        val c0 = cols[0].trim()
                        val c1 = cols[1].trim()
                        if (isRimeDictYaml) {
                            val weight = cols.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
                            emitEntry(word = c0, code = c1, weight = weight)
                        } else if (isAsciiCodeToken(c0) && !isAsciiCodeToken(c1)) {
                            val c2 = cols.getOrNull(2)?.trim()
                            if (cols.size == 3 && !c2.isNullOrEmpty() && c2.all(Char::isDigit)) {
                                emitEntry(word = c1, code = c0.lowercase(), weight = c2)
                            } else {
                                for (w in cols.drop(1)) {
                                    val wt = w.trim()
                                    if (wt.isNotEmpty()) {
                                        emitEntry(word = wt, code = c0.lowercase(), weight = null)
                                    }
                                }
                            }
                        } else {
                            val weight = cols.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
                            emitEntry(word = c0, code = c1, weight = weight)
                        }
                    }
                }
            }

            return DictPreviewPage(
                totalCount = totalCount,
                matchedCount = matchedCount,
                entries = entries
            )
        }
    }
}
