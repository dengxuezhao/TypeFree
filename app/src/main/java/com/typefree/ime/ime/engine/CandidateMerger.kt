package com.typefree.ime.ime.engine

import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.core.ime.coordinator.DirectCommandType
import com.typefree.core.ime.coordinator.EnhancedCandidate
import com.typefree.core.ime.enhancer.CommandScope
import com.typefree.core.ime.enhancer.DirectCommandEngine
import com.typefree.core.ime.enhancer.DirectCommandSafety
import com.typefree.core.ime.enhancer.SnippetTemplateExpander
import com.typefree.core.ime.enhancer.UserDirectCommandRegistry
import com.typefree.ime.data.SnippetEntry
import com.typefree.ime.data.SnippetMatcher
import com.typefree.ime.ime.flypy.FlypyCandidate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Shared Kotlin-layer candidate merger for both [FlypyInputEngine] and `RimeInputEngine`:
 * - Custom user snippets (`/yx`, `/dz`, or legacy `;yx`) expanded uniformly via `:core-oss`
 *   [SnippetTemplateExpander] with `{{date}}`, `{{date:PATTERN}}`, `{{time}}`, `{{lunar}}`,
 *   `{{clipboard}}`, and `{{cursor}}` / `$|` caret positioning
 * - Single-key `/` self-discovery quick menu & universal `/rq`, `/sj`, `/nl`, `/ai`, `/jc`, `/fi`
 * - Dynamic date/time/weekday commands (`orq`, `ouj`) without requiring librime-lua
 * - `;f` repeat last committed text & `;x` built-in quick symbols
 */
object CandidateMerger {

    val DEFAULT_SEMICOLON_QUICK_SYMBOLS: Map<String, List<String>> = mapOf(
        ";" to listOf("：", "；"),
        ";q" to listOf("：“"),
        ";w" to listOf("？"),
        ";e" to listOf("（"),
        ";r" to listOf("）"),
        ";t" to listOf("～"),
        ";y" to listOf("·"),
        ";u" to listOf("『"),
        ";i" to listOf("』"),
        ";o" to listOf("〖"),
        ";p" to listOf("〗"),
        ";a" to listOf("！"),
        ";s" to listOf("……"),
        ";d" to listOf("、"),
        ";g" to listOf("“"),
        ";h" to listOf("”"),
        ";j" to listOf("‘"),
        ";k" to listOf("’"),
        ";l" to listOf("—"),
        ";z" to listOf("【"),
        ";x" to listOf("】"),
        ";c" to listOf("《"),
        ";v" to listOf("》"),
        ";b" to listOf("％"),
        ";n" to listOf("￥"),
        ";m" to listOf("—")
    )

    fun normalizeSnippets(snippets: List<SnippetEntry>): List<SnippetEntry> {
        return snippets.mapNotNull { entry ->
            if (!entry.enabled || entry.content.isBlank()) return@mapNotNull null
            if (SnippetMatcher.isDesktopOnlySnippetContent(entry.content)) return@mapNotNull null
            val normCode = SnippetMatcher.normalizeFlypyCode(entry.flypyCode)
            entry.copy(flypyCode = normCode)
        }
    }

    private fun expandSnippetToCandidate(
        entry: SnippetEntry,
        codeHint: String,
        nowMillis: Long,
        clipboardText: String,
        incognito: Boolean,
        lastCommittedText: String
    ): FlypyCandidate {
        val needsExpand = entry.content.contains("{{") || entry.content.contains(SnippetTemplateExpander.CURSOR_MARKER)
        return if (needsExpand) {
            val expanded = SnippetTemplateExpander.expand(
                template = entry.content,
                nowMillis = nowMillis,
                clipboardText = clipboardText,
                incognito = incognito,
                lastCommittedText = lastCommittedText
            )
            val cursorLeft = if (expanded.hasCursorMarker) expanded.rightPart.length else 0
            val display = if (expanded.text.contains('\n')) {
                val titleClean = entry.title.trim()
                if (titleClean.isNotEmpty()) titleClean
                else expanded.text.replace(Regex("\\s+"), " ").trim().let {
                    if (it.length > 24) it.take(24) + "…" else it
                }
            } else {
                expanded.text
            }
            FlypyCandidate(
                text = expanded.text,
                codeHint = codeHint,
                displayText = display,
                cursorLeftOffset = cursorLeft
            )
        } else {
            FlypyCandidate(text = entry.content, codeHint = codeHint)
        }
    }

    private fun mapEnhancedToFlypyCandidate(
        ec: EnhancedCandidate,
        overrideCodeHint: String? = null
    ): FlypyCandidate? {
        return when (val action = ec.action) {
            is CommitAction.OpenLocalPath,
            is CommitAction.OpenSystemTool,
            is CommitAction.LaunchApp -> null
            is CommitAction.OpenUrl -> {
                if (!DirectCommandSafety.isSafeHttpUrl(action.url)) return null
                FlypyCandidate(
                    text = ec.commitText.ifEmpty { ec.displayText },
                    codeHint = overrideCodeHint ?: ec.codeHint,
                    displayText = ec.displayText.ifEmpty { action.url },
                    directCommitAction = action
                )
            }
            is CommitAction.EditorAction -> {
                if (action.editorAction !in AndroidDirectCommandPolicy.MOBILE_SUPPORTED_EDITOR_ACTIONS) return null
                FlypyCandidate(
                    text = ec.commitText.ifEmpty { ec.displayText },
                    codeHint = overrideCodeHint ?: ec.codeHint,
                    displayText = ec.displayText.ifEmpty { action.editorAction.name },
                    directCommitAction = action
                )
            }
            is CommitAction.EditorSequence -> {
                if (!AndroidDirectCommandPolicy.isEditorSequenceMobileSupported(action.sequence)) return null
                FlypyCandidate(
                    text = ec.commitText.ifEmpty { ec.displayText },
                    codeHint = overrideCodeHint ?: ec.codeHint,
                    displayText = ec.displayText,
                    directCommitAction = action
                )
            }
            is CommitAction.Command -> FlypyCandidate(
                text = ec.commitText.ifEmpty { ec.displayText },
                codeHint = overrideCodeHint ?: ec.codeHint,
                displayText = ec.displayText,
                directCommand = action.commandType
            )
            is CommitAction.PairedText -> {
                val combined = action.left + action.right
                FlypyCandidate(
                    text = combined,
                    codeHint = overrideCodeHint ?: ec.codeHint,
                    displayText = ec.displayText.ifEmpty { combined },
                    cursorLeftOffset = action.right.length
                )
            }
            else -> FlypyCandidate(
                text = ec.commitText.ifEmpty { ec.displayText },
                codeHint = overrideCodeHint ?: ec.codeHint,
                displayText = ec.displayText.ifEmpty { ec.commitText }
            )
        }
    }

    private val SUPPORTED_SLASH_BUILTIN_CODES: List<String> = listOf("rq", "sj", "nl", "xq", "ai", "jc", "fi")

    private fun matchesBuiltinSlashQuery(
        builtinCode: String,
        query: String,
        exact: Boolean
    ): Boolean {
        if (query.isEmpty()) return false
        if (exact) {
            if (builtinCode.length != query.length) return false
        } else {
            if (builtinCode.length <= query.length) return false
        }
        for (i in query.indices) {
            val q = query[i]
            val c = builtinCode[i]
            val matched = (q == c) || (q in '2'..'9' && T9PinyinHelper.charToT9Digit(c) == q)
            if (!matched) return false
        }
        return true
    }

    private fun hasExactBuiltinSlashMatch(query: String): Boolean {
        if (query.isEmpty()) return false
        if (!query.all { it in 'a'..'z' || it in '2'..'9' }) return false
        return SUPPORTED_SLASH_BUILTIN_CODES.any { matchesBuiltinSlashQuery(it, query, exact = true) }
    }

    private fun formatWeekdayCandidates(nowMillis: Long): List<FlypyCandidate> {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val suffix = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "一"
            Calendar.TUESDAY -> "二"
            Calendar.WEDNESDAY -> "三"
            Calendar.THURSDAY -> "四"
            Calendar.FRIDAY -> "五"
            Calendar.SATURDAY -> "六"
            else -> "日"
        }
        val enDay = SimpleDateFormat("EEEE", Locale.US).format(Date(nowMillis))
        return listOf(
            FlypyCandidate(text = "星期$suffix", codeHint = "/xq · 星期"),
            FlypyCandidate(text = "周$suffix", codeHint = "/xq"),
            FlypyCandidate(text = enDay, codeHint = "/xq")
        )
    }

    private fun evaluateSingleBuiltinSlashCode(
        code: String,
        engine: DirectCommandEngine,
        nowMillis: Long
    ): List<FlypyCandidate> {
        if (code == "xq") {
            return formatWeekdayCandidates(nowMillis)
        }
        return engine.evaluateSlashGlobalBuiltin(
            query = code,
            nowMillis = nowMillis,
            includePrefixHints = false
        ).mapNotNull { ec ->
            if ((ec.action as? CommitAction.Command)?.commandType == DirectCommandType.TOGGLE_SINGLE_CHAR_MODE) {
                null
            } else {
                mapEnhancedToFlypyCandidate(ec)
            }
        }
    }

    fun slashBuiltinCandidates(
        rawCode: String,
        nowMillis: Long = System.currentTimeMillis(),
        clipboardText: String = "",
        incognito: Boolean = false,
        reverseLookupMap: Map<String, List<String>> = emptyMap(),
        includePrefixHints: Boolean = true
    ): List<FlypyCandidate> {
        if (!rawCode.startsWith("/")) return emptyList()
        val query = rawCode.removePrefix("/").lowercase(Locale.ROOT)
        val engine = DirectCommandEngine(
            reverseLookupMap = reverseLookupMap,
            clipboardReader = { clipboardText },
            incognitoStateProvider = { incognito }
        )
        if (query.isEmpty()) {
            val out = ArrayList<FlypyCandidate>(6)
            engine.evaluateSlashGlobalBuiltin("rq", nowMillis = nowMillis, includePrefixHints = false)
                .firstOrNull()
                ?.let { mapEnhancedToFlypyCandidate(it, overrideCodeHint = "/rq · 日期与农历") }
                ?.let(out::add)
            engine.evaluateSlashGlobalBuiltin("sj", nowMillis = nowMillis, includePrefixHints = false)
                .firstOrNull()
                ?.let { mapEnhancedToFlypyCandidate(it, overrideCodeHint = "/sj · 时间") }
                ?.let(out::add)
            engine.evaluateSlashGlobalBuiltin("nl", nowMillis = nowMillis, includePrefixHints = false)
                .firstOrNull()
                ?.let { mapEnhancedToFlypyCandidate(it, overrideCodeHint = "/nl · 农历") }
                ?.let(out::add)
            out.add(
                FlypyCandidate(
                    text = "[💡 随手问 AI]",
                    codeHint = "/ai",
                    displayText = "[💡 随手问 AI]",
                    directCommand = DirectCommandType.OPEN_ASK_AI
                )
            )
            out.add(
                FlypyCandidate(
                    text = "[➕ 快捷造词]",
                    codeHint = "/jc",
                    displayText = "[➕ 快捷造词]",
                    directCommand = DirectCommandType.OPEN_QUICK_ADD_WORD
                )
            )
            if (reverseLookupMap.isNotEmpty()) {
                out.add(
                    FlypyCandidate(
                        text = "[🔍 剪贴板查码]",
                        codeHint = "/fi",
                        displayText = "[🔍 剪贴板查码]"
                    )
                )
            }
            return out
        }

        if (!query.all { it in 'a'..'z' || it in '2'..'9' }) return emptyList()
        val hasT9Digits = query.any { it in '2'..'9' }

        // 1. Exact-length built-in slash command match (supports both alphabetic `/rq` and T9 `/77`, `/r7`, `/75`, `/65`, `/97`, `/24`, `/52`, `/34`)
        val exactCodes = SUPPORTED_SLASH_BUILTIN_CODES.filter { matchesBuiltinSlashQuery(it, query, exact = true) }
        if (exactCodes.isNotEmpty()) {
            val out = ArrayList<FlypyCandidate>()
            val seen = HashSet<String>()
            for (code in exactCodes) {
                for (cand in evaluateSingleBuiltinSlashCode(code, engine, nowMillis)) {
                    val key = "${cand.text}|${cand.directCommand?.name.orEmpty()}"
                    if (seen.add(key)) out.add(cand)
                }
            }
            return out
        }

        if (!hasT9Digits) {
            val exactExtra = engine.evaluateSlashGlobalBuiltin(
                query = query,
                nowMillis = nowMillis,
                includePrefixHints = false
            ).mapNotNull { mapEnhancedToFlypyCandidate(it) }
            if (exactExtra.isNotEmpty()) return exactExtra
        }

        if (!includePrefixHints) return emptyList()

        // 2. Prefix hint candidates (for alphabetic queries and T9 digit prefixes when no user snippet matches)
        val out = ArrayList<FlypyCandidate>()
        val seen = HashSet<String>()
        for (code in SUPPORTED_SLASH_BUILTIN_CODES) {
            if (!matchesBuiltinSlashQuery(code, query, exact = false)) continue
            val first = evaluateSingleBuiltinSlashCode(code, engine, nowMillis).firstOrNull() ?: continue
            val hint = if (first.codeHint.startsWith("/")) first.codeHint else "/$code"
            val candidate = first.copy(codeHint = hint)
            val key = "${candidate.text}|${candidate.directCommand?.name.orEmpty()}"
            if (seen.add(key)) out.add(candidate)
        }
        if (!hasT9Digits) {
            engine.evaluateSlashGlobalBuiltin(
                query = query,
                nowMillis = nowMillis,
                includePrefixHints = true
            ).mapNotNull { ec ->
                // Skip `dz` single-char toggle on Pinyin/RimeInputEngine where singleCharMode isn't used
                if ((ec.action as? CommitAction.Command)?.commandType == DirectCommandType.TOGGLE_SINGLE_CHAR_MODE) {
                    null
                } else {
                    mapEnhancedToFlypyCandidate(ec)
                }
            }.forEach { cand ->
                val key = "${cand.text}|${cand.directCommand?.name.orEmpty()}"
                if (seen.add(key)) out.add(cand)
            }
        }
        return out
    }

    private fun matchesSlashCode(
        snippetCode: String,
        queryCode: String,
        exact: Boolean
    ): Boolean {
        if (!snippetCode.startsWith("/") || !queryCode.startsWith("/")) return false
        val codeBody = snippetCode.removePrefix("/")
        val queryBody = queryCode.removePrefix("/")
        if (codeBody.isEmpty() || queryBody.isEmpty()) return false
        if (exact) {
            if (codeBody.length != queryBody.length) return false
        } else {
            if (codeBody.length <= queryBody.length) return false
        }
        for (i in queryBody.indices) {
            val q = queryBody[i]
            val c = codeBody[i]
            val matched = (q == c) || (q in '2'..'9' && T9PinyinHelper.charToT9Digit(c) == q)
            if (!matched) return false
        }
        return true
    }

    fun hasCustomSnippetContinuation(prefix: String, normalizedSnippets: List<SnippetEntry>): Boolean {
        if (prefix.isEmpty()) return false
        if (prefix.startsWith("/")) {
            if (prefix == "/") return true
            return normalizedSnippets.any { matchesSlashCode(it.flypyCode, prefix, exact = false) }
        }
        return normalizedSnippets.any {
            it.flypyCode.isNotEmpty() && it.flypyCode.length > prefix.length && it.flypyCode.startsWith(prefix)
        }
    }

    fun exactSnippetsForCode(
        code: String,
        normalizedSnippets: List<SnippetEntry>,
        nowMillis: Long = System.currentTimeMillis(),
        allowSlashAlias: Boolean = false,
        clipboardText: String = "",
        incognito: Boolean = false,
        lastCommittedText: String = ""
    ): List<FlypyCandidate> {
        if (code.isEmpty()) return emptyList()
        val hasDigits = code.startsWith("/") && code.any { it in '2'..'9' }
        val slashAlias = if (allowSlashAlias && !code.startsWith("/")) "/$code" else null
        return normalizedSnippets
            .filter { entry ->
                entry.flypyCode.isNotEmpty() && (
                    if (code.startsWith("/")) matchesSlashCode(entry.flypyCode, code, exact = true)
                    else entry.flypyCode == code || (slashAlias != null && entry.flypyCode == slashAlias)
                )
            }
            .map { entry ->
                val titlePart = entry.title.trim().take(6)
                val hint = when {
                    hasDigits && titlePart.isNotEmpty() -> "${entry.flypyCode} ⚡$titlePart"
                    hasDigits -> entry.flypyCode
                    titlePart.isNotEmpty() -> "⚡$titlePart"
                    else -> "⚡短语"
                }
                expandSnippetToCandidate(
                    entry = entry,
                    codeHint = hint,
                    nowMillis = nowMillis,
                    clipboardText = clipboardText,
                    incognito = incognito,
                    lastCommittedText = lastCommittedText
                )
            }
    }

    fun prefixSnippetsForCode(
        code: String,
        normalizedSnippets: List<SnippetEntry>,
        nowMillis: Long = System.currentTimeMillis(),
        clipboardText: String = "",
        incognito: Boolean = false,
        lastCommittedText: String = ""
    ): List<FlypyCandidate> {
        if (code == "/") {
            val coded = normalizedSnippets
                .filter { it.flypyCode.startsWith("/") }
                .map { entry ->
                    val label = entry.title.trim().take(6)
                    val hint = if (label.isNotEmpty()) "${entry.flypyCode} $label" else entry.flypyCode
                    expandSnippetToCandidate(
                        entry = entry,
                        codeHint = hint,
                        nowMillis = nowMillis,
                        clipboardText = clipboardText,
                        incognito = incognito,
                        lastCommittedText = lastCommittedText
                    )
                }
            val uncoded = normalizedSnippets
                .filter { it.flypyCode.isEmpty() }
                .map { entry ->
                    val label = entry.title.trim().take(6)
                    val hint = if (label.isNotEmpty()) "📌$label" else "📌常用"
                    expandSnippetToCandidate(
                        entry = entry,
                        codeHint = hint,
                        nowMillis = nowMillis,
                        clipboardText = clipboardText,
                        incognito = incognito,
                        lastCommittedText = lastCommittedText
                    )
                }
            return coded + uncoded
        }
        if (!(code.startsWith("/") || code.startsWith(";")) || code.length < 2) return emptyList()
        return normalizedSnippets
            .filter { entry ->
                entry.flypyCode.isNotEmpty() && (
                    if (code.startsWith("/")) matchesSlashCode(entry.flypyCode, code, exact = false)
                    else entry.flypyCode.length > code.length && entry.flypyCode.startsWith(code)
                )
            }
            .map { entry ->
                val label = entry.title.trim().take(6)
                val hint = if (label.isNotEmpty()) "${entry.flypyCode} $label" else entry.flypyCode
                expandSnippetToCandidate(
                    entry = entry,
                    codeHint = hint,
                    nowMillis = nowMillis,
                    clipboardText = clipboardText,
                    incognito = incognito,
                    lastCommittedText = lastCommittedText
                )
            }
    }

    fun dynamicCommandCandidates(code: String, nowMillis: Long = System.currentTimeMillis()): List<FlypyCandidate> {
        return when (code) {
            "orq" -> {
                val date = Date(nowMillis)
                val cnFmt = SimpleDateFormat("yyyy年MM月dd日", Locale.CHINA).format(date)
                val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)
                val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
                val suffix = when (cal.get(Calendar.DAY_OF_WEEK)) {
                    Calendar.MONDAY -> "一"
                    Calendar.TUESDAY -> "二"
                    Calendar.WEDNESDAY -> "三"
                    Calendar.THURSDAY -> "四"
                    Calendar.FRIDAY -> "五"
                    Calendar.SATURDAY -> "六"
                    else -> "日"
                }
                listOf(
                    FlypyCandidate(cnFmt),
                    FlypyCandidate(isoFmt),
                    FlypyCandidate("星期$suffix")
                )
            }
            "ouj" -> {
                val date = Date(nowMillis)
                val hm = SimpleDateFormat("HH:mm", Locale.US).format(date)
                val hms = SimpleDateFormat("HH:mm:ss", Locale.US).format(date)
                listOf(
                    FlypyCandidate(hm),
                    FlypyCandidate(hms)
                )
            }
            else -> emptyList()
        }
    }

    fun slashUserDirectCommandCandidates(
        rawCode: String,
        userCommandRegistry: UserDirectCommandRegistry?,
        activeSchemaId: String = "",
        nowMillis: Long = System.currentTimeMillis(),
        clipboardText: String = "",
        incognito: Boolean = false,
        lastCommittedText: String = "",
        includePrefixHints: Boolean = true
    ): Pair<List<FlypyCandidate>, List<FlypyCandidate>> {
        if (userCommandRegistry == null || !rawCode.startsWith("/")) {
            return emptyList<FlypyCandidate>() to emptyList()
        }
        val query = rawCode.removePrefix("/").lowercase(Locale.ROOT)
        val eligible = userCommandRegistry.allCommands().filter { cmd ->
            cmd.enabled &&
                AndroidDirectCommandPolicy.isMobileExecutable(cmd) &&
                when (cmd.scope) {
                    CommandScope.SLASH_GLOBAL -> true
                    CommandScope.SCHEMA_BOUND -> activeSchemaId.isNotBlank() && cmd.boundSchemaId == activeSchemaId
                    CommandScope.FLYPY_DIRECT -> false
                }
        }
        if (eligible.isEmpty()) return emptyList<FlypyCandidate>() to emptyList()

        fun toCandidate(cmd: com.typefree.core.ime.enhancer.UserDirectCommand): FlypyCandidate? {
            val ec = userCommandRegistry.buildCandidate(
                command = cmd,
                nowMillis = nowMillis,
                clipboardText = clipboardText,
                lastCommittedText = lastCommittedText,
                incognito = incognito,
                codePrefixHint = "/"
            ) ?: return null
            return mapEnhancedToFlypyCandidate(ec)
        }

        if (query.isEmpty()) {
            return emptyList<FlypyCandidate>() to eligible.mapNotNull(::toCandidate)
        }
        val exact = eligible
            .filter { matchesSlashCode("/${it.code}", rawCode, exact = true) }
            .mapNotNull(::toCandidate)
        val prefix = if (includePrefixHints) {
            eligible
                .filter { matchesSlashCode("/${it.code}", rawCode, exact = false) }
                .mapNotNull(::toCandidate)
        } else {
            emptyList()
        }
        return exact to prefix
    }

    fun mergeCandidates(
        rawCode: String,
        engineCandidates: List<FlypyCandidate>,
        normalizedSnippets: List<SnippetEntry>,
        lastCommittedText: String = "",
        nowMillis: Long = System.currentTimeMillis(),
        includeBuiltInQuickSymbols: Boolean = false,
        clipboardText: String = "",
        incognito: Boolean = false,
        reverseLookupMap: Map<String, List<String>> = emptyMap(),
        userCommandRegistry: UserDirectCommandRegistry? = null,
        activeSchemaId: String = "",
        inlineSnippetCandidatesEnabled: Boolean = false,
        allowSemanticSnippetCandidates: Boolean = true
    ): List<FlypyCandidate> {
        if (rawCode.isEmpty()) return engineCandidates
        if (rawCode.startsWith("/")) {
            fun dedupeKey(item: FlypyCandidate): String {
                val actionTag = item.directCommitAction?.toString().orEmpty()
                return if (actionTag.isEmpty()) {
                    "${item.text}|${item.directCommand?.name.orEmpty()}"
                } else {
                    "${item.text}|${item.directCommand?.name.orEmpty()}|$actionTag"
                }
            }

            if (rawCode == "/") {
                val builtins = slashBuiltinCandidates(
                    rawCode = rawCode,
                    nowMillis = nowMillis,
                    clipboardText = clipboardText,
                    incognito = incognito,
                    reverseLookupMap = reverseLookupMap
                )
                val (_, userDirectCommands) = slashUserDirectCommandCandidates(
                    rawCode = rawCode,
                    userCommandRegistry = userCommandRegistry,
                    activeSchemaId = activeSchemaId,
                    nowMillis = nowMillis,
                    clipboardText = clipboardText,
                    incognito = incognito,
                    lastCommittedText = lastCommittedText,
                    includePrefixHints = true
                )
                val userSnippets = prefixSnippetsForCode(
                    code = "/",
                    normalizedSnippets = normalizedSnippets,
                    nowMillis = nowMillis,
                    clipboardText = clipboardText,
                    incognito = incognito,
                    lastCommittedText = lastCommittedText
                )
                val out = ArrayList<FlypyCandidate>(builtins.size + userDirectCommands.size + userSnippets.size)
                val seen = HashSet<String>()
                fun addUnique(items: List<FlypyCandidate>) {
                    for (item in items) {
                        if (item.text.isEmpty() && item.directCommitAction == null && item.directCommand == null) continue
                        if (seen.add(dedupeKey(item))) out.add(item)
                    }
                }
                addUnique(builtins)
                addUnique(userDirectCommands)
                addUnique(userSnippets)
                return out
            }
            val exactSnippets = exactSnippetsForCode(
                code = rawCode,
                normalizedSnippets = normalizedSnippets,
                nowMillis = nowMillis,
                allowSlashAlias = false,
                clipboardText = clipboardText,
                incognito = incognito,
                lastCommittedText = lastCommittedText
            )
            val prefixSnippets = prefixSnippetsForCode(
                code = rawCode,
                normalizedSnippets = normalizedSnippets,
                nowMillis = nowMillis,
                clipboardText = clipboardText,
                incognito = incognito,
                lastCommittedText = lastCommittedText
            )
            val (exactDirectCommands, prefixDirectCommands) = slashUserDirectCommandCandidates(
                rawCode = rawCode,
                userCommandRegistry = userCommandRegistry,
                activeSchemaId = activeSchemaId,
                nowMillis = nowMillis,
                clipboardText = clipboardText,
                incognito = incognito,
                lastCommittedText = lastCommittedText,
                includePrefixHints = true
            )
            val query = rawCode.removePrefix("/").lowercase(Locale.ROOT)
            val hasT9Digits = query.any { it in '2'..'9' }
            val isExactBuiltin = hasExactBuiltinSlashMatch(query)
            val allowBuiltinPrefixHints = !hasT9Digits ||
                (exactSnippets.isEmpty() && prefixSnippets.isEmpty() && exactDirectCommands.isEmpty() && prefixDirectCommands.isEmpty())
            val builtins = slashBuiltinCandidates(
                rawCode = rawCode,
                nowMillis = nowMillis,
                clipboardText = clipboardText,
                incognito = incognito,
                reverseLookupMap = reverseLookupMap,
                includePrefixHints = allowBuiltinPrefixHints
            )
            val out = ArrayList<FlypyCandidate>(
                exactSnippets.size + exactDirectCommands.size + builtins.size + prefixSnippets.size + prefixDirectCommands.size
            )
            val seen = HashSet<String>()
            fun addUnique(items: List<FlypyCandidate>) {
                for (item in items) {
                    if (seen.add(dedupeKey(item))) out.add(item)
                }
            }
            addUnique(exactSnippets)
            addUnique(exactDirectCommands)
            if (isExactBuiltin) {
                addUnique(builtins)
                addUnique(prefixSnippets)
                addUnique(prefixDirectCommands)
            } else {
                addUnique(prefixSnippets)
                addUnique(prefixDirectCommands)
                addUnique(builtins)
            }
            return out
        }

        val dynamic = dynamicCommandCandidates(rawCode, nowMillis)
        val exactSnippets = exactSnippetsForCode(
            code = rawCode,
            normalizedSnippets = normalizedSnippets,
            nowMillis = nowMillis,
            allowSlashAlias = inlineSnippetCandidatesEnabled || dynamic.isNotEmpty(),
            clipboardText = clipboardText,
            incognito = incognito,
            lastCommittedText = lastCommittedText
        )
        val prefixSnippets = prefixSnippetsForCode(
            code = rawCode,
            normalizedSnippets = normalizedSnippets,
            nowMillis = nowMillis,
            clipboardText = clipboardText,
            incognito = incognito,
            lastCommittedText = lastCommittedText
        )
        if (rawCode == ";f") {
            val repeatList = if (lastCommittedText.isNotEmpty()) {
                listOf(FlypyCandidate(text = lastCommittedText))
            } else {
                emptyList()
            }
            return exactSnippets + repeatList + prefixSnippets
        }
        val seenTexts = exactSnippets.mapTo(HashSet()) { it.text }
        val dedupDynamic = dynamic.filter { it.text !in seenTexts }
        val base = if (engineCandidates.isEmpty() && includeBuiltInQuickSymbols && rawCode.startsWith(";")) {
            DEFAULT_SEMICOLON_QUICK_SYMBOLS[rawCode]?.map { FlypyCandidate(it) }.orEmpty()
        } else {
            engineCandidates
        }
        val baseWithSemantic = if (allowSemanticSnippetCandidates &&
            !incognito &&
            !rawCode.startsWith("/") &&
            !rawCode.startsWith(";") &&
            base.isNotEmpty() &&
            normalizedSnippets.isNotEmpty()
        ) {
            val semanticMatches = com.typefree.core.context.PersonalContextBus.matchSemanticCandidatesForTopWords(
                topCandidateWords = base.take(2).map { it.text },
                snippets = normalizedSnippets.map { it.toRawPersonalSnippetInput() },
                incognito = false,
                nowMillis = nowMillis,
                lastCommittedText = lastCommittedText,
                maxResults = 2
            )
            if (semanticMatches.isEmpty()) {
                base
            } else {
                val existingTexts = HashSet<String>(seenTexts.size + dedupDynamic.size + base.size)
                existingTexts.addAll(seenTexts)
                dedupDynamic.forEach { existingTexts.add(it.text) }
                base.forEach { existingTexts.add(it.text) }
                val semanticCands = semanticMatches.mapNotNull { m ->
                    if (!existingTexts.add(m.expandedText)) return@mapNotNull null
                    val display = if (m.expandedText.contains('\n')) m.displayTitle else m.expandedText
                    FlypyCandidate(
                        text = m.expandedText,
                        codeHint = "📋${m.displayTitle}",
                        displayText = display,
                        cursorLeftOffset = m.cursorLeftOffset
                    )
                }
                if (semanticCands.isEmpty()) base else listOf(base.first()) + semanticCands + base.drop(1)
            }
        } else {
            base
        }
        return exactSnippets + dedupDynamic + baseWithSemantic + prefixSnippets
    }
}
