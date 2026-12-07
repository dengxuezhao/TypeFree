package com.typefree.ime.ime.engine

import com.typefree.ime.data.SnippetEntry
import com.typefree.ime.data.SnippetMatcher
import com.typefree.ime.ime.flypy.FlypyCandidate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Shared Kotlin-layer candidate merger for both [FlypyInputEngine] and `RimeInputEngine`:
 * - Custom user snippets (`;sd`, `;yx`, `;dz`, or alpha triggers)
 * - Dynamic date/time/weekday commands (`orq`, `ouj`, `oxq`) without requiring librime-lua
 * - `;f` repeat last committed text & `;x` built-in quick symbols
 */
object CandidateMerger {

    val DEFAULT_SEMICOLON_QUICK_SYMBOLS: Map<String, List<String>> = mapOf(
        ";" to listOf("；", "："),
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
            val normCode = SnippetMatcher.normalizeFlypyCode(entry.flypyCode)
            entry.copy(flypyCode = normCode)
        }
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
            if (prefix == "/") return normalizedSnippets.isNotEmpty()
            return normalizedSnippets.any { matchesSlashCode(it.flypyCode, prefix, exact = false) }
        }
        return normalizedSnippets.any {
            it.flypyCode.isNotEmpty() && it.flypyCode.length > prefix.length && it.flypyCode.startsWith(prefix)
        }
    }

    fun exactSnippetsForCode(code: String, normalizedSnippets: List<SnippetEntry>): List<FlypyCandidate> {
        if (code.isEmpty()) return emptyList()
        val hasDigits = code.startsWith("/") && code.any { it in '2'..'9' }
        return normalizedSnippets
            .filter { entry ->
                entry.flypyCode.isNotEmpty() && (
                    if (code.startsWith("/")) matchesSlashCode(entry.flypyCode, code, exact = true)
                    else entry.flypyCode == code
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
                FlypyCandidate(text = entry.content, codeHint = hint)
            }
    }

    fun prefixSnippetsForCode(code: String, normalizedSnippets: List<SnippetEntry>): List<FlypyCandidate> {
        if (code == "/") {
            val coded = normalizedSnippets
                .filter { it.flypyCode.startsWith("/") }
                .map { entry ->
                    val label = entry.title.trim().take(6)
                    val hint = if (label.isNotEmpty()) "${entry.flypyCode} $label" else entry.flypyCode
                    FlypyCandidate(text = entry.content, codeHint = hint)
                }
            val uncoded = normalizedSnippets
                .filter { it.flypyCode.isEmpty() }
                .map { entry ->
                    val label = entry.title.trim().take(6)
                    val hint = if (label.isNotEmpty()) "📌$label" else "📌常用"
                    FlypyCandidate(text = entry.content, codeHint = hint)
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
                FlypyCandidate(text = entry.content, codeHint = hint)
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

    fun mergeCandidates(
        rawCode: String,
        engineCandidates: List<FlypyCandidate>,
        normalizedSnippets: List<SnippetEntry>,
        lastCommittedText: String = "",
        nowMillis: Long = System.currentTimeMillis(),
        includeBuiltInQuickSymbols: Boolean = false
    ): List<FlypyCandidate> {
        if (rawCode.isEmpty()) return engineCandidates
        val exactSnippets = exactSnippetsForCode(rawCode, normalizedSnippets)
        val prefixSnippets = prefixSnippetsForCode(rawCode, normalizedSnippets)
        if (rawCode == ";f") {
            val repeatList = if (lastCommittedText.isNotEmpty()) {
                listOf(FlypyCandidate(text = lastCommittedText))
            } else {
                emptyList()
            }
            return exactSnippets + repeatList + prefixSnippets
        }
        val dynamic = dynamicCommandCandidates(rawCode, nowMillis)
        val base = if (engineCandidates.isEmpty() && includeBuiltInQuickSymbols && rawCode.startsWith(";")) {
            DEFAULT_SEMICOLON_QUICK_SYMBOLS[rawCode]?.map { FlypyCandidate(it) }.orEmpty()
        } else {
            engineCandidates
        }
        return exactSnippets + dynamic + base + prefixSnippets
    }
}
