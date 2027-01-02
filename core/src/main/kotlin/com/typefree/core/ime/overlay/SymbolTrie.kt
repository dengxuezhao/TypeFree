package com.typefree.core.ime.overlay

import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.core.ime.coordinator.DirectCommandType
import com.typefree.core.ime.coordinator.EditorActionSequence
import com.typefree.core.ime.coordinator.EnhancedCandidate
import com.typefree.core.ime.coordinator.SafeEditorAction
import java.io.File
import java.nio.charset.StandardCharsets

data class OverlaySymbolEntry(
    val key: String,
    val displayText: String,
    val label: String = "",
    val action: CommitAction
)

/**
 * Prefix trie supporting 1~2+ key non-code-element quick symbols with action payloads
 * (`PlainText`, `PairedText`, `UndoLastCommit`, `RepeatLastCommit`, `Command`).
 */
class SymbolTrie(
    val guideKey: Char = ';',
    val doubleTapCommit: String = "；",
    val doubleTapAsciiCommit: String = ";",
    val showAllOnEnter: Boolean = true,
    entries: List<OverlaySymbolEntry> = defaultXiaoheEntries(),
    val spaceCommit: String? = null,
    val spaceAsciiCommit: String? = null
) {
    class Node {
        var entry: OverlaySymbolEntry? = null
        val children: LinkedHashMap<Char, Node> = LinkedHashMap()
        val hasChildren: Boolean get() = children.isNotEmpty()
    }

    private val root = Node()
    private val orderedEntries: List<OverlaySymbolEntry> = entries.toList()

    init {
        for (item in orderedEntries) {
            if (item.key.isEmpty()) continue
            var cur = root
            for (ch in item.key) {
                cur = cur.children.getOrPut(ch) { Node() }
            }
            cur.entry = item
        }
    }

    val size: Int
        get() = orderedEntries.size

    fun entriesList(): List<OverlaySymbolEntry> = orderedEntries

    fun effectiveDoubleTapCommit(asciiPunct: Boolean = false): String =
        if (asciiPunct) doubleTapAsciiCommit else doubleTapCommit

    /**
     * Primary `guide + Space` output. Without an explicit `space_commit` override, every scheme using the
     * default `;` guide with `；` double-tap shares [SemicolonGuidePolicy] defaults (`; + Space -> ：`,
     * `;; / 2nd candidate -> ；`, ASCII punct `:` / `;`); custom guide keys or custom double-tap outputs
     * keep the legacy single-output behavior.
     */
    fun effectiveSpaceCommit(asciiPunct: Boolean = false): String {
        val primary = spaceCommit?.takeIf { it.isNotEmpty() }
        val implicitPrimary = if (primary == null) {
            SemicolonGuidePolicy.implicitPrimaryCommit(guideKey, doubleTapCommit)
        } else {
            null
        }
        if (!asciiPunct) {
            return primary ?: implicitPrimary ?: doubleTapCommit
        }
        val asciiPrimary = spaceAsciiCommit?.takeIf { it.isNotEmpty() }
        if (asciiPrimary != null) return asciiPrimary
        return when {
            primary != null -> mapAsciiGuidePunct(primary)
            implicitPrimary != null -> mapAsciiGuidePunct(implicitPrimary)
            else -> doubleTapAsciiCommit
        }
    }

    fun withEntries(newEntries: List<OverlaySymbolEntry>): SymbolTrie = SymbolTrie(
        guideKey = guideKey,
        doubleTapCommit = doubleTapCommit,
        doubleTapAsciiCommit = doubleTapAsciiCommit,
        showAllOnEnter = showAllOnEnter,
        entries = newEntries,
        spaceCommit = spaceCommit,
        spaceAsciiCommit = spaceAsciiCommit
    )

    fun withGuideCommits(
        spaceCommit: String?,
        spaceAsciiCommit: String? = null,
        doubleTapCommit: String = this.doubleTapCommit,
        doubleTapAsciiCommit: String = this.doubleTapAsciiCommit
    ): SymbolTrie = SymbolTrie(
        guideKey = guideKey,
        doubleTapCommit = doubleTapCommit,
        doubleTapAsciiCommit = doubleTapAsciiCommit,
        showAllOnEnter = showAllOnEnter,
        entries = orderedEntries,
        spaceCommit = spaceCommit?.takeIf { it.isNotEmpty() },
        spaceAsciiCommit = spaceAsciiCommit?.takeIf { it.isNotEmpty() }
    )

    fun withoutSpaceCommitOverride(): SymbolTrie {
        if (spaceCommit == null && spaceAsciiCommit == null) return this
        return SymbolTrie(
            guideKey = guideKey,
            doubleTapCommit = "；".takeIf { guideKey == ';' } ?: doubleTapCommit,
            doubleTapAsciiCommit = ";".takeIf { guideKey == ';' } ?: doubleTapAsciiCommit,
            showAllOnEnter = showAllOnEnter,
            entries = orderedEntries,
            spaceCommit = null,
            spaceAsciiCommit = null
        )
    }

    fun mergeExtractedEntries(extraEntries: List<OverlaySymbolEntry>): SymbolTrie {
        if (extraEntries.isEmpty()) return this
        val mergedMap = LinkedHashMap<String, OverlaySymbolEntry>(orderedEntries.size + extraEntries.size)
        for (existing in orderedEntries) {
            mergedMap[existing.key] = existing
        }
        for (extra in extraEntries) {
            if (extra.key.isEmpty()) continue
            val current = mergedMap[extra.key]
            if (current == null || current.action is CommitAction.PlainText) {
                mergedMap[extra.key] = extra
            }
        }
        return withEntries(mergedMap.values.toList())
    }

    fun serializeQuickSymbolsYaml(): String {
        fun quoteYaml(s: String): String {
            val escaped = buildString(s.length + 4) {
                for (ch in s) {
                    when (ch) {
                        '\\' -> append("\\\\")
                        '"' -> append("\\\"")
                        '\t' -> append("\\t")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        else -> append(ch)
                    }
                }
            }
            return "\"$escaped\""
        }

        return buildString {
            appendLine("# TypeFree Overlay Quick Symbols")
            appendLine("guide_key: ${quoteYaml(guideKey.toString())}")
            if (!spaceCommit.isNullOrEmpty()) {
                appendLine("space_commit: ${quoteYaml(spaceCommit)}")
            }
            if (!spaceAsciiCommit.isNullOrEmpty()) {
                appendLine("space_ascii_commit: ${quoteYaml(spaceAsciiCommit)}")
            }
            appendLine("double_tap_commit: ${quoteYaml(doubleTapCommit)}")
            appendLine("double_tap_ascii_commit: ${quoteYaml(doubleTapAsciiCommit)}")
            appendLine("show_all_on_enter: $showAllOnEnter")
            appendLine()
            appendLine("entries:")
            for (item in orderedEntries) {
                val labelPart = if (item.label.isNotEmpty()) ", label: ${quoteYaml(item.label)}" else ""
                val body = when (val act = item.action) {
                    is CommitAction.PairedText ->
                        "type: \"pair\", left: ${quoteYaml(act.left)}, right: ${quoteYaml(act.right)}$labelPart"
                    CommitAction.UndoLastCommit ->
                        "type: \"undo_last_commit\"$labelPart"
                    CommitAction.RepeatLastCommit ->
                        "type: \"repeat_last_commit\"$labelPart"
                    is CommitAction.Command -> when (act.commandType) {
                        DirectCommandType.TRIGGER_DUAL_LOOKUP ->
                            "type: \"dual_lookup\", target: ${quoteYaml(act.payload.ifBlank { "ocul" })}$labelPart"
                        else ->
                            "type: \"plain\", text: ${quoteYaml(item.displayText)}$labelPart"
                    }
                    is CommitAction.EditorAction ->
                        "type: \"editor_action\", editorAction: ${quoteYaml(act.editorAction.name)}$labelPart"
                    is CommitAction.EditorSequence ->
                        "type: \"editor_action\", sequence: ${quoteYaml(act.sequence.toCanonicalDsl())}$labelPart"
                    is CommitAction.PlainText ->
                        "type: \"plain\", text: ${quoteYaml(act.text)}$labelPart"
                    else ->
                        "type: \"plain\", text: ${quoteYaml(item.displayText)}$labelPart"
                }
                appendLine("  ${item.key}: { $body }")
            }
        }
    }

    fun findNode(prefix: String): Node? {
        var cur = root
        for (ch in prefix) {
            cur = cur.children[ch] ?: return null
        }
        return cur
    }

    fun collectCandidates(
        prefix: String,
        lastCommittedPreview: String = "",
        asciiPunct: Boolean = false
    ): List<EnhancedCandidate> {
        if (prefix.isEmpty()) {
            if (!showAllOnEnter) return emptyList()
            val primaryOut = effectiveSpaceCommit(asciiPunct)
            val secondaryOut = effectiveDoubleTapCommit(asciiPunct)
            val guideCandidates = ArrayList<EnhancedCandidate>(2)
            if (primaryOut != secondaryOut) {
                guideCandidates.add(
                    EnhancedCandidate(
                        displayText = primaryOut,
                        commitText = primaryOut,
                        codeHint = "",
                        action = CommitAction.PlainText(primaryOut)
                    )
                )
                guideCandidates.add(
                    EnhancedCandidate(
                        displayText = secondaryOut,
                        commitText = secondaryOut,
                        codeHint = guideKey.toString(),
                        action = CommitAction.PlainText(secondaryOut)
                    )
                )
            } else {
                guideCandidates.add(
                    EnhancedCandidate(
                        displayText = secondaryOut,
                        commitText = secondaryOut,
                        codeHint = guideKey.toString(),
                        action = CommitAction.PlainText(secondaryOut)
                    )
                )
            }
            val entries = orderedEntries
                .filter { it.key.length == 1 }
                .map { toCandidate(it, showKeyHint = true, lastCommittedPreview = lastCommittedPreview) }
            return guideCandidates + entries
        }
        val node = findNode(prefix) ?: return emptyList()
        val out = ArrayList<EnhancedCandidate>(12)
        node.entry?.let { primary ->
            out.add(toCandidate(primary, showKeyHint = false, lastCommittedPreview = lastCommittedPreview))
        }
        fun dfs(cur: Node) {
            for ((_, child) in cur.children) {
                child.entry?.let { e ->
                    out.add(toCandidate(e, showKeyHint = true, lastCommittedPreview = lastCommittedPreview))
                }
                dfs(child)
            }
        }
        dfs(node)
        return out
    }

    private fun toCandidate(
        entry: OverlaySymbolEntry,
        showKeyHint: Boolean,
        lastCommittedPreview: String
    ): EnhancedCandidate {
        val display = when (val act = entry.action) {
            is CommitAction.RepeatLastCommit -> {
                if (lastCommittedPreview.isNotEmpty()) lastCommittedPreview else "↻重复"
            }
            is CommitAction.UndoLastCommit -> "↶撤回"
            is CommitAction.Command -> if (act.commandType == DirectCommandType.TRIGGER_DUAL_LOOKUP) {
                entry.displayText.ifBlank { "⚡双检" }
            } else {
                entry.displayText
            }
            is CommitAction.PairedText -> "${act.left}${act.right}"
            is CommitAction.EditorAction -> formatEditorActionDisplay(act.editorAction)
            is CommitAction.EditorSequence -> formatEditorSequenceDisplay(act.sequence)
            is CommitAction.PlainText -> when (act.text) {
                "\u3000" -> "␣全角"
                "\t" -> "⇥Tab"
                else -> entry.displayText
            }
            else -> entry.displayText
        }
        val hint = buildString {
            if (showKeyHint) append(entry.key)
            if (entry.label.isNotEmpty()) {
                if (isNotEmpty()) append("·")
                append(entry.label)
            }
        }
        return EnhancedCandidate(
            displayText = display,
            commitText = when (val a = entry.action) {
                is CommitAction.PlainText -> a.text
                is CommitAction.PairedText -> a.left + a.right
                else -> display
            },
            codeHint = hint,
            action = entry.action
        )
    }

    companion object {
        /**
         * Parses `quick_symbols.yaml` preserving full-width space (`\u3000`) and escape sequences (`\t`).
         */
        fun parseQuickSymbolsYaml(yamlContent: String): SymbolTrie {
            var guideKey = ';'
            var spaceCommit: String? = null
            var spaceAsciiCommit: String? = null
            var doubleTap = "；"
            var doubleTapAscii = ";"
            var showAll = true
            val entries = ArrayList<OverlaySymbolEntry>(40)

            val entryRegex = Regex("""^\s*([a-zA-Z0-9]{1,4}):\s*\{(.*)\}\s*$""")

            yamlContent.lineSequence().forEach { rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                when {
                    trimmed.startsWith("guide_key:") -> {
                        val v = unquoteYaml(trimmed.substringAfter("guide_key:"))
                        if (v.isNotEmpty()) guideKey = v[0]
                    }
                    trimmed.startsWith("space_commit:") -> {
                        spaceCommit = unquoteYaml(trimmed.substringAfter("space_commit:")).takeIf { it.isNotEmpty() }
                    }
                    trimmed.startsWith("space_ascii_commit:") -> {
                        spaceAsciiCommit = unquoteYaml(trimmed.substringAfter("space_ascii_commit:")).takeIf { it.isNotEmpty() }
                    }
                    trimmed.startsWith("double_tap_commit:") -> {
                        doubleTap = unquoteYaml(trimmed.substringAfter("double_tap_commit:"))
                    }
                    trimmed.startsWith("double_tap_ascii_commit:") -> {
                        doubleTapAscii = unquoteYaml(trimmed.substringAfter("double_tap_ascii_commit:"))
                    }
                    trimmed.startsWith("show_all_on_enter:") -> {
                        showAll = trimmed.substringAfter("show_all_on_enter:").trim().toBooleanStrictOrNull() ?: true
                    }
                    else -> {
                        val m = entryRegex.matchEntire(rawLine)
                        if (m != null) {
                            val key = m.groupValues[1]
                            val props = parseInlineObject(m.groupValues[2])
                            val type = props["type"] ?: "plain"
                            val label = props["label"].orEmpty()
                            val parsed = when (type) {
                                "pair" -> {
                                    val left = props["left"].orEmpty()
                                    val right = props["right"].orEmpty()
                                    OverlaySymbolEntry(
                                        key = key,
                                        displayText = left + right,
                                        label = label,
                                        action = CommitAction.PairedText(left, right)
                                    )
                                }
                                "undo_last_commit" -> OverlaySymbolEntry(
                                    key = key,
                                    displayText = "↶撤回",
                                    label = label.ifEmpty { "撤回上屏" },
                                    action = CommitAction.UndoLastCommit
                                )
                                "repeat_last_commit" -> OverlaySymbolEntry(
                                    key = key,
                                    displayText = "↻重复",
                                    label = label.ifEmpty { "重复上屏" },
                                    action = CommitAction.RepeatLastCommit
                                )
                                "dual_lookup" -> {
                                    val target = props["target"].orEmpty().trim().ifEmpty { "ocul" }
                                    OverlaySymbolEntry(
                                        key = key,
                                        displayText = "⚡双检",
                                        label = label.ifEmpty { "双检($target)" },
                                        action = CommitAction.Command(DirectCommandType.TRIGGER_DUAL_LOOKUP, target)
                                    )
                                }
                                "editor_action" -> {
                                    val seqSpec = props["sequence"].orEmpty().trim()
                                    val parsedSeq = if (seqSpec.isNotEmpty()) EditorActionSequence.parseOrNull(seqSpec) else null
                                    if (parsedSeq != null) {
                                        OverlaySymbolEntry(
                                            key = key,
                                            displayText = formatEditorSequenceDisplay(parsedSeq),
                                            label = label.ifEmpty { parsedSeq.formatCompactLabel() },
                                            action = CommitAction.EditorSequence(parsedSeq)
                                        )
                                    } else {
                                        val actionName = props["editorAction"].orEmpty().trim()
                                        val parsedAction = SafeEditorAction.entries.firstOrNull {
                                            it.name.equals(actionName, ignoreCase = true)
                                        } ?: SafeEditorAction.END
                                        OverlaySymbolEntry(
                                            key = key,
                                            displayText = formatEditorActionDisplay(parsedAction),
                                            label = label.ifEmpty { formatEditorActionLabel(parsedAction) },
                                            action = CommitAction.EditorAction(parsedAction)
                                        )
                                    }
                                }
                                else -> {
                                    val text = props["text"].orEmpty()
                                    OverlaySymbolEntry(
                                        key = key,
                                        displayText = text,
                                        label = label,
                                        action = CommitAction.PlainText(text)
                                    )
                                }
                            }
                            entries.add(parsed)
                        }
                    }
                }
            }

            return SymbolTrie(
                guideKey = guideKey,
                doubleTapCommit = doubleTap,
                doubleTapAsciiCommit = doubleTapAscii,
                showAllOnEnter = showAll,
                entries = if (entries.isNotEmpty()) entries else defaultXiaoheEntries(),
                spaceCommit = spaceCommit,
                spaceAsciiCommit = spaceAsciiCommit
            )
        }

        fun mapAsciiGuidePunct(text: String): String = when (text) {
            "：" -> ":"
            "；" -> ";"
            else -> text
        }

        /**
         * Extracts single-guide-key entries (`word\t;\t[optionalWeight]`, e.g. Xiaohe `flypy_top.txt`
         * `：\t;` & `；\t;`), preserving file order for equal weights and sorting higher explicit weights first.
         */
        fun extractSingleGuideCandidatesFromLines(
            lines: Sequence<String>,
            guideKey: Char = ';'
        ): List<String> {
            data class WeightedCandidate(val word: String, val weight: Double)
            val guideStr = guideKey.toString()
            val collected = ArrayList<WeightedCandidate>(4)
            for (rawLine in lines) {
                val line = rawLine.trimEnd('\r', '\n')
                if (line.isBlank() || line.trimStart().startsWith("#")) continue
                val tab1 = line.indexOf('\t')
                if (tab1 <= 0) continue
                val word = line.substring(0, tab1)
                if (word.isEmpty()) continue
                val rest = line.substring(tab1 + 1)
                val tab2 = rest.indexOf('\t')
                val code = (if (tab2 >= 0) rest.substring(0, tab2) else rest).trim()
                if (code != guideStr) continue
                val weight = if (tab2 >= 0) {
                    rest.substring(tab2 + 1).substringBefore('\t').trim().toDoubleOrNull() ?: 0.0
                } else {
                    0.0
                }
                collected.add(WeightedCandidate(word = word, weight = weight))
            }
            if (collected.isEmpty()) return emptyList()
            val ordered = collected.sortedByDescending { it.weight }
            val dedup = ArrayList<String>(ordered.size)
            val seen = HashSet<String>(ordered.size)
            for (item in ordered) {
                if (seen.add(item.word)) dedup.add(item.word)
            }
            return dedup
        }

        fun extractSingleGuideCandidatesFromTxt(txtFile: File, guideKey: Char = ';'): List<String> {
            if (!txtFile.isFile) return emptyList()
            return runCatching {
                txtFile.bufferedReader(StandardCharsets.UTF_8).useLines { seq ->
                    extractSingleGuideCandidatesFromLines(seq, guideKey)
                }
            }.getOrDefault(emptyList())
        }

        fun applySingleGuideCandidates(
            baseTrie: SymbolTrie,
            singleGuideCandidates: List<String>,
            isXiaoheSchema: Boolean = false
        ): SymbolTrie {
            if (baseTrie.spaceCommit != null || baseTrie.guideKey != ';') return baseTrie
            if (singleGuideCandidates.size >= 2) {
                val first = singleGuideCandidates[0]
                val second = singleGuideCandidates[1]
                return baseTrie.withGuideCommits(
                    spaceCommit = first,
                    spaceAsciiCommit = mapAsciiGuidePunct(first),
                    doubleTapCommit = second,
                    doubleTapAsciiCommit = mapAsciiGuidePunct(second)
                )
            }
            if (singleGuideCandidates.size == 1) {
                val first = singleGuideCandidates[0]
                val second = if (first == "：") "；" else baseTrie.doubleTapCommit
                return baseTrie.withGuideCommits(
                    spaceCommit = first,
                    spaceAsciiCommit = mapAsciiGuidePunct(first),
                    doubleTapCommit = second,
                    doubleTapAsciiCommit = mapAsciiGuidePunct(second)
                )
            }
            if (isXiaoheSchema) {
                return baseTrie.withGuideCommits(
                    spaceCommit = "：",
                    spaceAsciiCommit = ":",
                    doubleTapCommit = "；",
                    doubleTapAsciiCommit = ";"
                )
            }
            return baseTrie
        }

        /**
         * Resolves schema-specific single-guide-key primary/secondary habits (e.g. Xiaohe Flypy
         * `flypy_top.txt` `：\t;` + `；\t;`, where `; + Space -> ：` and `;; / secondary -> ；`)
         * without affecting general schemas or overriding explicit `space_commit` in `quick_symbols.yaml`.
         */
        fun applySchemaGuideDefaults(
            baseTrie: SymbolTrie,
            schemaDir: File,
            schemaId: String,
            schemaDisplayName: String = "",
            fallbackSingleGuideCandidates: List<String> = emptyList()
        ): SymbolTrie {
            if (baseTrie.spaceCommit != null || baseTrie.guideKey != ';') return baseTrie
            val cleanId = schemaId.trim()
            val topFile = if (cleanId.isNotEmpty()) File(schemaDir, "${cleanId}_top.txt") else null
            val extracted = if (topFile != null && topFile.isFile) {
                extractSingleGuideCandidatesFromTxt(topFile, baseTrie.guideKey)
            } else {
                emptyList()
            }
            val effectiveCandidates = if (extracted.isNotEmpty()) extracted else fallbackSingleGuideCandidates
            val isXiaohe = cleanId.equals("flypy", ignoreCase = true) || schemaDisplayName.contains("小鹤音形")
            return applySingleGuideCandidates(
                baseTrie = baseTrie,
                singleGuideCandidates = effectiveCandidates,
                isXiaoheSchema = isXiaohe
            )
        }

        fun defaultXiaohe(): SymbolTrie = SymbolTrie()

        fun formatEditorSequenceDisplay(sequence: EditorActionSequence): String {
            sequence.matchKnownPreset()?.let { return formatEditorActionDisplay(it) }
            val compact = sequence.formatCompactLabel()
            return if (compact.length > 10) "⚡" + compact.take(8) + "…" else "⚡$compact"
        }

        fun formatEditorActionDisplay(action: SafeEditorAction): String = when (action) {
            SafeEditorAction.END -> "⇥End"
            SafeEditorAction.HOME -> "⇤Home"
            SafeEditorAction.RIGHT -> "→右移"
            SafeEditorAction.LEFT -> "←左移"
            SafeEditorAction.UP -> "↑上移"
            SafeEditorAction.DOWN -> "↓下移"
            SafeEditorAction.TAB -> "⇥Tab"
            SafeEditorAction.SHIFT_TAB -> "⇤⇧Tab"
            SafeEditorAction.ENTER -> "↵Enter"
            SafeEditorAction.BACKSPACE -> "⌫退格"
            SafeEditorAction.DELETE -> "⌦删除"
            SafeEditorAction.ESCAPE -> "⎋Esc"
            SafeEditorAction.SELECT_LINE_HOME -> "⇤选首"
            SafeEditorAction.SELECT_LINE_END -> "⇥选尾"
            SafeEditorAction.WORD_LEFT -> "⇠词左"
            SafeEditorAction.WORD_RIGHT -> "⇢词右"
            SafeEditorAction.SELECT_WORD_LEFT -> "⇠选词"
            SafeEditorAction.SELECT_WORD_RIGHT -> "⇢选词"
            SafeEditorAction.DOC_HOME -> "⤒文首"
            SafeEditorAction.DOC_END -> "⤓文尾"
            SafeEditorAction.MOD_A -> "⌘A全选"
            SafeEditorAction.MOD_C -> "⌘C复制"
            SafeEditorAction.MOD_X -> "⌘X剪切"
            SafeEditorAction.MOD_V -> "⌘V粘贴"
            SafeEditorAction.MOD_Z -> "⌘Z撤销"
            SafeEditorAction.MOD_SHIFT_Z -> "⌘⇧Z重做"
            SafeEditorAction.MOD_S -> "⌘S保存"
            SafeEditorAction.MOD_F -> "⌘F查找"
            SafeEditorAction.DELETE_LINE -> "⌫删行"
            SafeEditorAction.DELETE_LINE_FULL -> "⌫整行"
            SafeEditorAction.DELETE_TO_LINE_START -> "⇤删首"
            SafeEditorAction.DELETE_TO_LINE_END -> "⇥删尾"
            SafeEditorAction.SELECT_LINE -> "▤选行"
            SafeEditorAction.COPY_LINE -> "⧉复行"
            SafeEditorAction.INSERT_LINE_ABOVE -> "↥上空行"
            SafeEditorAction.INSERT_LINE_BELOW -> "↧下空行"
        }

        fun formatEditorActionLabel(action: SafeEditorAction): String =
            EditorActionSequence.presetDisplayLabel(action)

        fun defaultXiaoheEntries(): List<OverlaySymbolEntry> = listOf(
            OverlaySymbolEntry("q", "：“", action = CommitAction.PlainText("：“")),
            OverlaySymbolEntry("w", "？", action = CommitAction.PlainText("？")),
            OverlaySymbolEntry("e", "（", action = CommitAction.PlainText("（")),
            OverlaySymbolEntry("r", "）", action = CommitAction.PlainText("）")),
            OverlaySymbolEntry("t", "\t", label = "Tab", action = CommitAction.PlainText("\t")),
            OverlaySymbolEntry("y", "《》", action = CommitAction.PairedText("《", "》")),
            OverlaySymbolEntry("u", "『", action = CommitAction.PlainText("『")),
            OverlaySymbolEntry("i", "↶撤回", label = "撤回上屏", action = CommitAction.UndoLastCommit),
            OverlaySymbolEntry("o", "「」", action = CommitAction.PairedText("「", "」")),
            OverlaySymbolEntry("p", "『』", action = CommitAction.PairedText("『", "』")),
            OverlaySymbolEntry("a", "！", action = CommitAction.PlainText("！")),
            OverlaySymbolEntry("s", "……", action = CommitAction.PlainText("……")),
            OverlaySymbolEntry("d", "、", action = CommitAction.PlainText("、")),
            OverlaySymbolEntry("f", "↻重复", label = "重复上屏", action = CommitAction.RepeatLastCommit),
            OverlaySymbolEntry("g", "·", action = CommitAction.PlainText("·")),
            OverlaySymbolEntry("h", "[]", action = CommitAction.PairedText("[", "]")),
            OverlaySymbolEntry("j", "“”", action = CommitAction.PairedText("“", "”")),
            OverlaySymbolEntry("k", "（）", action = CommitAction.PairedText("（", "）")),
            OverlaySymbolEntry("l", "〔〕", action = CommitAction.PairedText("〔", "〕")),
            OverlaySymbolEntry("z", "”", action = CommitAction.PlainText("”")),
            OverlaySymbolEntry("x", "→", action = CommitAction.PlainText("→")),
            OverlaySymbolEntry("c", "’", action = CommitAction.PlainText("’")),
            OverlaySymbolEntry("v", "——", action = CommitAction.PlainText("——")),
            OverlaySymbolEntry("b", "　", label = "全角空格", action = CommitAction.PlainText("\u3000")),
            OverlaySymbolEntry("n", "=", action = CommitAction.PlainText("=")),
            OverlaySymbolEntry("m", "@", action = CommitAction.PlainText("@")),
            OverlaySymbolEntry("mq", "①", action = CommitAction.PlainText("①")),
            OverlaySymbolEntry("mw", "②", action = CommitAction.PlainText("②")),
            OverlaySymbolEntry("me", "③", action = CommitAction.PlainText("③")),
            OverlaySymbolEntry("mr", "④", action = CommitAction.PlainText("④")),
            OverlaySymbolEntry("mt", "⑤", action = CommitAction.PlainText("⑤")),
            OverlaySymbolEntry("my", "⑥", action = CommitAction.PlainText("⑥")),
            OverlaySymbolEntry("mu", "⑦", action = CommitAction.PlainText("⑦")),
            OverlaySymbolEntry("mi", "⑧", action = CommitAction.PlainText("⑧")),
            OverlaySymbolEntry("mo", "⑨", action = CommitAction.PlainText("⑨")),
            OverlaySymbolEntry("mp", "⑩", action = CommitAction.PlainText("⑩"))
        )

        private fun parseInlineObject(body: String): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            val tokenRegex = Regex("""([a-zA-Z0-9_]+)\s*:\s*("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'|[^,}]+)""")
            tokenRegex.findAll(body).forEach { m ->
                val k = m.groupValues[1].trim()
                val v = unquoteYaml(m.groupValues[2])
                result[k] = v
            }
            return result
        }

        private fun unquoteYaml(raw: String): String {
            val t = raw.trim()
            if (t.length >= 2 && t.startsWith('"') && t.endsWith('"')) {
                return buildString {
                    var i = 1
                    while (i < t.length - 1) {
                        val c = t[i]
                        if (c == '\\' && i + 1 < t.length - 1) {
                            when (val next = t[i + 1]) {
                                't' -> append('\t')
                                'n' -> append('\n')
                                'r' -> append('\r')
                                '"' -> append('"')
                                '\\' -> append('\\')
                                else -> append(next)
                            }
                            i += 2
                        } else {
                            append(c)
                            i += 1
                        }
                    }
                }
            }
            if (t.length >= 2 && t.startsWith('\'') && t.endsWith('\'')) {
                return t.substring(1, t.length - 1)
            }
            return t
        }
    }
}
