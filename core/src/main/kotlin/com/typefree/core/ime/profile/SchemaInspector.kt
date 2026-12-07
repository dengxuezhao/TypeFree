package com.typefree.core.ime.profile

/**
 * Static & probing-assisted Rime `.schema.yaml` inspector that infers [SchemaProfile] across
 * all four major Chinese input archetypes (`FIXED_YINXING`, `PUSH_TOPUP_CODE`, `FIXED_SHAPECODE`,
 * `SENTENCE_PINYIN`).
 */
object SchemaInspector {

    const val YINXING_MULTI_CHAR_SLOT_THRESHOLD: Double = 0.25

    data class ParsedSchemaMetadata(
        val schemaId: String,
        val displayName: String,
        val description: String = "",
        val translators: List<String>,
        val spellerAlphabet: String,
        val maxCodeLength: Int?,
        val autoSelect: Boolean,
        val autoSelectPattern: String,
        val hasSpellerAlgebra: Boolean,
        val spellerAlgebraLines: List<String>,
        val enableSentence: Boolean?,
        val mainDictionary: String?,
        val reverseLookupDict: String?,
        val affixPrefixes: Set<String>,
        val customPhraseUserDicts: List<String>,
        val hasLuaTranslators: Boolean
    )

    fun parseSchemaYaml(schemaYaml: String): ParsedSchemaMetadata {
        var currentSection = ""
        var currentSubSection = ""
        var schemaId = "custom"
        var displayName = "自定义方案"
        var inlineDescription = ""
        val descriptionLines = mutableListOf<String>()
        var descriptionBlockIndent = -1
        val translators = mutableListOf<String>()
        var spellerAlphabet = "abcdefghijklmnopqrstuvwxyz"
        var maxCodeLength: Int? = null
        var autoSelect = false
        var autoSelectPattern = ""
        val spellerAlgebraLines = mutableListOf<String>()
        var enableSentence: Boolean? = null
        var mainDictionary: String? = null
        var reverseLookupDict: String? = null
        val affixPrefixes = linkedSetOf<String>()
        val customPhraseDicts = mutableListOf<String>()
        var hasLuaTranslators = false

        schemaYaml.lineSequence().forEach { rawLine ->
            val noComment = stripYamlComment(rawLine)
            if (noComment.isBlank()) return@forEach
            val indent = noComment.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val trimmed = noComment.trim()

            if (currentSection == "schema" && currentSubSection == "description") {
                if (indent > descriptionBlockIndent) {
                    descriptionLines.add(trimmed)
                    return@forEach
                } else {
                    currentSubSection = ""
                    descriptionBlockIndent = -1
                }
            }

            if (indent == 0 && trimmed.endsWith(":") && !trimmed.startsWith("-")) {
                currentSection = trimmed.removeSuffix(":").trim()
                currentSubSection = ""
                descriptionBlockIndent = -1
                return@forEach
            }
            if (indent in 1..3 && trimmed.endsWith(":") && !trimmed.startsWith("-")) {
                val subKey = trimmed.removeSuffix(":").trim()
                currentSubSection = subKey
                if (currentSection == "schema" && subKey == "description") {
                    descriptionBlockIndent = indent
                }
                return@forEach
            }

            when (currentSection) {
                "schema" -> {
                    if (trimmed.startsWith("schema_id:")) {
                        schemaId = cleanYamlScalar(trimmed.substringAfter("schema_id:"))
                    } else if (trimmed.startsWith("name:") && currentSubSection.isEmpty()) {
                        displayName = cleanYamlScalar(trimmed.substringAfter("name:"))
                    } else if (trimmed.startsWith("description:") && indent in 1..3) {
                        val after = trimmed.substringAfter("description:").trim()
                        if (after == "|" || after == "|-" || after == "|+" ||
                            after == ">" || after == ">-" || after == ">+" || after.isEmpty()
                        ) {
                            currentSubSection = "description"
                            descriptionBlockIndent = indent
                        } else {
                            inlineDescription = cleanYamlScalar(after)
                        }
                    }
                }
                "engine" -> {
                    if (currentSubSection == "translators" && trimmed.startsWith("-")) {
                        val item = cleanYamlScalar(trimmed.removePrefix("-"))
                        translators.add(item)
                        if (item.startsWith("lua_translator")) {
                            hasLuaTranslators = true
                        }
                    }
                }
                "speller" -> {
                    when {
                        trimmed.startsWith("alphabet:") -> {
                            spellerAlphabet = cleanYamlScalar(trimmed.substringAfter("alphabet:"))
                        }
                        trimmed.startsWith("max_code_length:") -> {
                            maxCodeLength = cleanYamlScalar(trimmed.substringAfter("max_code_length:")).toIntOrNull()
                        }
                        trimmed.startsWith("auto_select:") -> {
                            autoSelect = cleanYamlScalar(trimmed.substringAfter("auto_select:"))
                                .equals("true", ignoreCase = true)
                        }
                        trimmed.startsWith("auto_select_pattern:") -> {
                            autoSelectPattern = cleanYamlScalar(trimmed.substringAfter("auto_select_pattern:"))
                        }
                        currentSubSection == "algebra" && trimmed.startsWith("-") -> {
                            spellerAlgebraLines.add(cleanYamlScalar(trimmed.removePrefix("-")))
                        }
                    }
                }
                "translator" -> {
                    when {
                        trimmed.startsWith("dictionary:") -> {
                            mainDictionary = cleanYamlScalar(trimmed.substringAfter("dictionary:")).ifBlank { null }
                        }
                        trimmed.startsWith("enable_sentence:") -> {
                            enableSentence = cleanYamlScalar(trimmed.substringAfter("enable_sentence:"))
                                .toBooleanStrictOrNull()
                        }
                    }
                }
                "reverse_lookup" -> {
                    if (trimmed.startsWith("dictionary:")) {
                        reverseLookupDict = cleanYamlScalar(trimmed.substringAfter("dictionary:")).ifBlank { null }
                    }
                }
                "recognizer" -> {
                    if (currentSubSection == "patterns" && trimmed.contains(":")) {
                        val patternVal = cleanYamlScalar(trimmed.substringAfter(":"))
                        extractAffixGuardsFromPattern(patternVal, affixPrefixes)
                    }
                }
                else -> {
                    if (currentSection.startsWith("custom_phrase") && trimmed.startsWith("user_dict:")) {
                        val udict = cleanYamlScalar(trimmed.substringAfter("user_dict:"))
                        if (udict.isNotEmpty()) customPhraseDicts.add(udict)
                    } else if (currentSection.endsWith("_mode") && trimmed.startsWith("prefix:")) {
                        val pfx = cleanYamlScalar(trimmed.substringAfter("prefix:"))
                        if (pfx.length in 2..3 && pfx.all { it in 'a'..'z' }) {
                            affixPrefixes.add(pfx)
                        }
                    }
                }
            }
        }

        extractAffixGuardsFromPattern(autoSelectPattern, affixPrefixes)

        val resolvedDescription = if (descriptionLines.isNotEmpty()) {
            descriptionLines.joinToString("\n")
        } else {
            inlineDescription
        }

        return ParsedSchemaMetadata(
            schemaId = schemaId,
            displayName = displayName,
            description = resolvedDescription,
            translators = translators,
            spellerAlphabet = spellerAlphabet,
            maxCodeLength = maxCodeLength,
            autoSelect = autoSelect,
            autoSelectPattern = autoSelectPattern,
            hasSpellerAlgebra = spellerAlgebraLines.isNotEmpty(),
            spellerAlgebraLines = spellerAlgebraLines,
            enableSentence = enableSentence,
            mainDictionary = mainDictionary,
            reverseLookupDict = reverseLookupDict,
            affixPrefixes = affixPrefixes,
            customPhraseUserDicts = customPhraseDicts,
            hasLuaTranslators = hasLuaTranslators
        )
    }

    /**
     * Computes the fraction of 676 two-letter `aa..zz` slots whose top-1 candidate is a
     * multi-character phrase (`codePoints >= 2`), e.g. `41.0%` (`277/676`) on Xiaohe Flypy vs `0%` on Wubi 86.
     */
    fun computeTwoBriefMultiCharRatioFromDict(dictYamlContent: CharSequence): Double {
        return computeTwoBriefMultiCharRatioFromLines(dictYamlContent.lineSequence())
    }

    fun computeTwoBriefMultiCharRatioFromLines(lines: Sequence<String>): Double {
        val top1BySlot = BooleanArray(676)
        val seenSlot = BooleanArray(676)
        val headerBuffer = ArrayList<String>(32)
        var sawEllipsis = false
        var textColIdx = 0
        var codeColIdx = 1
        var bodyStarted = false

        fun parseHeaderColumns(hLines: List<String>) {
            val parsedColumns = mutableListOf<String>()
            var inColumns = false
            for (hLine in hLines) {
                val trimmed = stripYamlComment(hLine).trim()
                if (trimmed.isEmpty() || trimmed == "---") continue
                if (trimmed == "columns:") {
                    inColumns = true
                    continue
                }
                if (inColumns) {
                    if (trimmed.startsWith("-")) {
                        parsedColumns.add(cleanYamlScalar(trimmed.removePrefix("-")).lowercase())
                    } else if (hLine.isNotEmpty() && !hLine.first().isWhitespace()) {
                        inColumns = false
                    }
                }
            }
            if (parsedColumns.isNotEmpty()) {
                val tIdx = parsedColumns.indexOf("text")
                val cIdx = parsedColumns.indexOf("code")
                if (tIdx >= 0) textColIdx = tIdx
                if (cIdx >= 0) codeColIdx = cIdx
            }
        }

        fun consumeBodyLine(raw: String, hasYamlHeader: Boolean) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return
            val parts = raw.split('\t')
            if (parts.size < 2) return

            val (word, code) = if (hasYamlHeader) {
                val w = parts.getOrNull(textColIdx)?.trim().orEmpty()
                val c = parts.getOrNull(codeColIdx)?.trim().orEmpty()
                w to c
            } else {
                val col0 = parts[0].trim()
                val col1 = parts[1].trim()
                if (!col0.all { it in 'a'..'z' || it == ';' }) col0 to col1 else col1 to col0
            }

            if (code.length == 2 && code[0] in 'a'..'z' && code[1] in 'a'..'z') {
                if (word.isEmpty() || word.contains('$') || word.contains('{')) return
                val idx = (code[0] - 'a') * 26 + (code[1] - 'a')
                if (!seenSlot[idx]) {
                    seenSlot[idx] = true
                    top1BySlot[idx] = word.codePointCount(0, word.length) >= 2
                }
            }
        }

        for (line in lines) {
            if (!bodyStarted) {
                if (line.trim() == "...") {
                    sawEllipsis = true
                    bodyStarted = true
                    parseHeaderColumns(headerBuffer)
                    headerBuffer.clear()
                    continue
                }
                if (headerBuffer.size < 128 && (headerBuffer.isNotEmpty() || line.trim() == "---" || !line.contains('\t'))) {
                    headerBuffer.add(line)
                    continue
                } else {
                    // Plain TSV without YAML header
                    bodyStarted = true
                    for (buffered in headerBuffer) {
                        consumeBodyLine(buffered, hasYamlHeader = false)
                    }
                    headerBuffer.clear()
                    consumeBodyLine(line, hasYamlHeader = false)
                }
            } else {
                consumeBodyLine(line, hasYamlHeader = sawEllipsis)
            }
        }

        val multiCount = top1BySlot.count { it }
        return multiCount.toDouble() / 676.0
    }

    fun inspect(
        schemaYaml: String,
        dictYamlContent: CharSequence? = null,
        probedTwoBriefMultiCharRatio: Double? = null,
        tomlOverrideContent: String? = null
    ): SchemaProfile {
        return inspectWithLazyDictLines(
            schemaYaml = schemaYaml,
            dictLinesProvider = dictYamlContent?.let { content -> { content.lineSequence() } },
            probedTwoBriefMultiCharRatio = probedTwoBriefMultiCharRatio,
            tomlOverrideContent = tomlOverrideContent
        )
    }

    fun inspectWithLazyDictLines(
        schemaYaml: String,
        dictLinesProvider: (() -> Sequence<String>)? = null,
        probedTwoBriefMultiCharRatio: Double? = null,
        tomlOverrideContent: String? = null
    ): SchemaProfile {
        val meta = parseSchemaYaml(schemaYaml)
        val isSentenceScript = meta.translators.any { it == "script_translator" || it.startsWith("script_translator@") } &&
            meta.enableSentence != false &&
            meta.translators.none { it == "table_translator" || it.startsWith("table_translator@") }

        val isPushTopup = !isSentenceScript && isPushTopupPattern(meta)
        val ratio = when {
            isSentenceScript || isPushTopup -> null
            probedTwoBriefMultiCharRatio != null -> probedTwoBriefMultiCharRatio
            dictLinesProvider != null -> dictLinesProvider().let(::computeTwoBriefMultiCharRatioFromLines)
            else -> null
        }

        val archetype = when {
            isSentenceScript -> SchemaArchetype.SENTENCE_PINYIN
            isPushTopup -> SchemaArchetype.PUSH_TOPUP_CODE
            ratio != null -> {
                if (ratio >= YINXING_MULTI_CHAR_SLOT_THRESHOLD) {
                    SchemaArchetype.FIXED_YINXING
                } else {
                    SchemaArchetype.FIXED_SHAPECODE
                }
            }
            meta.schemaId.contains("flypy", ignoreCase = true) ||
                meta.displayName.contains("小鹤音形") -> SchemaArchetype.FIXED_YINXING
            else -> SchemaArchetype.FIXED_SHAPECODE
        }

        val sanitizedAlphabet = if (archetype == SchemaArchetype.FIXED_YINXING) {
            meta.spellerAlphabet.replace(";", "")
        } else {
            meta.spellerAlphabet
        }
        val guideKey: Char? = if (';' in sanitizedAlphabet) null else ';'

        val isFlypyDirect = meta.schemaId == "flypy"
        val inferred = when (archetype) {
            SchemaArchetype.FIXED_YINXING -> SchemaProfile(
                schemaId = meta.schemaId,
                displayName = meta.displayName,
                archetype = SchemaArchetype.FIXED_YINXING,
                maxCodeLength = 4,
                lockNaturalOrder = true,
                allowAutoLearn = false,
                overlayGuideKey = guideKey,
                overlayShowAllOnEnter = true,
                semicolonSelectsSecond = true,
                reverseSplitEnabled = true,
                reverseSplitSuffixOnly = true,
                fifthKeyTopCommit = true,
                autoCommitUniqueFull = true,
                directCommandsEnabled = isFlypyDirect,
                reverseLookupDict = meta.reverseLookupDict,
                gt4GuardPrefixes = meta.affixPrefixes.ifEmpty {
                    if (meta.schemaId == "flypy") setOf("ok", "os") else emptySet()
                },
                spellerAlphabet = sanitizedAlphabet
            )

            SchemaArchetype.PUSH_TOPUP_CODE -> SchemaProfile(
                schemaId = meta.schemaId,
                displayName = meta.displayName,
                archetype = SchemaArchetype.PUSH_TOPUP_CODE,
                maxCodeLength = (meta.maxCodeLength ?: 0).coerceAtLeast(0),
                lockNaturalOrder = true,
                allowAutoLearn = false,
                overlayGuideKey = guideKey,
                overlayShowAllOnEnter = true,
                semicolonSelectsSecond = guideKey != null,
                reverseSplitEnabled = false,
                reverseSplitSuffixOnly = false,
                fifthKeyTopCommit = false,
                autoCommitUniqueFull = false,
                directCommandsEnabled = isFlypyDirect,
                reverseLookupDict = meta.reverseLookupDict,
                gt4GuardPrefixes = meta.affixPrefixes,
                spellerAlphabet = sanitizedAlphabet
            )

            SchemaArchetype.FIXED_SHAPECODE -> SchemaProfile(
                schemaId = meta.schemaId,
                displayName = meta.displayName,
                archetype = SchemaArchetype.FIXED_SHAPECODE,
                maxCodeLength = meta.maxCodeLength ?: 4,
                lockNaturalOrder = true,
                allowAutoLearn = false,
                overlayGuideKey = guideKey,
                overlayShowAllOnEnter = true,
                semicolonSelectsSecond = true,
                reverseSplitEnabled = false,
                reverseSplitSuffixOnly = true,
                fifthKeyTopCommit = true,
                autoCommitUniqueFull = true,
                directCommandsEnabled = isFlypyDirect,
                reverseLookupDict = meta.reverseLookupDict,
                gt4GuardPrefixes = meta.affixPrefixes,
                spellerAlphabet = sanitizedAlphabet
            )

            SchemaArchetype.SENTENCE_PINYIN -> SchemaProfile(
                schemaId = meta.schemaId,
                displayName = meta.displayName,
                archetype = SchemaArchetype.SENTENCE_PINYIN,
                maxCodeLength = 0,
                lockNaturalOrder = false,
                allowAutoLearn = true,
                overlayGuideKey = guideKey,
                overlayShowAllOnEnter = true,
                semicolonSelectsSecond = true,
                reverseSplitEnabled = false,
                reverseSplitSuffixOnly = false,
                fifthKeyTopCommit = false,
                autoCommitUniqueFull = false,
                directCommandsEnabled = isFlypyDirect,
                reverseLookupDict = meta.reverseLookupDict,
                gt4GuardPrefixes = emptySet(),
                spellerAlphabet = sanitizedAlphabet
            )
        }

        return if (!tomlOverrideContent.isNullOrBlank()) {
            val overridden = TypeFreeTomlParser.parse(tomlOverrideContent, baseProfile = inferred)
            val isFlypyFamily = meta.schemaId.equals("flypy", ignoreCase = true) ||
                meta.schemaId.startsWith("flypy_", ignoreCase = true) ||
                meta.displayName.contains("小鹤音形")
            if (isFlypyFamily &&
                inferred.archetype == SchemaArchetype.FIXED_YINXING &&
                overridden.archetype == SchemaArchetype.PUSH_TOPUP_CODE &&
                overridden.maxCodeLength == 0
            ) {
                inferred
            } else {
                overridden
            }
        } else {
            inferred
        }
    }

    private fun isPushTopupPattern(meta: ParsedSchemaMetadata): Boolean {
        val sid = meta.schemaId.lowercase()
        val name = meta.displayName
        val desc = meta.description
        if (sid == "flypy" || sid.startsWith("flypy_") || name.contains("小鹤音形")) {
            return false
        }
        val hasTableTranslator = meta.translators.any {
            it == "table_translator" || it.startsWith("table_translator@")
        }
        if (sid.startsWith("xkjd") || sid.contains("jiandao") || sid.startsWith("sbzr") ||
            sid.startsWith("sbfm") || sid.startsWith("sbjm") || name.contains("键道") ||
            name.contains("顶功") || name.contains("声笔") || desc.contains("顶功")
        ) {
            return true
        }
        if (hasTableTranslator &&
            meta.autoSelect &&
            (meta.maxCodeLength == null || meta.maxCodeLength <= 0) &&
            meta.autoSelectPattern.isEmpty()
        ) {
            return true
        }
        val pat = meta.autoSelectPattern
        // Character-space separation push-topup regexes (e.g. Keytao 6 `[aiouv]` stroke separation)
        if (pat.contains("[aiouv]") || pat.contains("[aeiou]") || pat.contains("[vui]") ||
            (pat.contains("[") && !pat.contains("[a-z]") && !pat.contains("[ks]"))
        ) {
            return true
        }
        // Complex speller algebra (feijian / topup derivations) on a table_translator schema
        if (hasTableTranslator && meta.spellerAlgebraLines.size >= 3) {
            val nonWildcardRules = meta.spellerAlgebraLines.count { !it.contains("`") }
            if (nonWildcardRules >= 2) return true
        }
        return false
    }

    private fun extractAffixGuardsFromPattern(pattern: String, target: MutableSet<String>) {
        if (pattern.isEmpty()) return
        // Match explicit `o[ks]` style character classes or `^ok` / `^os`
        val bracketRegex = Regex("""([a-z])\[([a-z]+)]""")
        bracketRegex.findAll(pattern).forEach { m ->
            val head = m.groupValues[1]
            for (ch in m.groupValues[2]) {
                target.add("$head$ch")
            }
        }
        val plainPrefixRegex = Regex("""\^([a-z]{2})\[\^?a-z""")
        plainPrefixRegex.findAll(pattern).forEach { m ->
            target.add(m.groupValues[1])
        }
    }

    private fun stripYamlComment(line: String): String {
        var inSingle = false
        var inDouble = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == '"' && !inSingle && (i == 0 || line[i - 1] != '\\')) inDouble = !inDouble
            else if (c == '#' && !inSingle && !inDouble && (i == 0 || line[i - 1].isWhitespace())) {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun cleanYamlScalar(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2) {
            if ((trimmed.startsWith('"') && trimmed.endsWith('"')) ||
                (trimmed.startsWith('\'') && trimmed.endsWith('\''))
            ) {
                return trimmed.substring(1, trimmed.length - 1)
            }
        }
        return trimmed
    }
}
