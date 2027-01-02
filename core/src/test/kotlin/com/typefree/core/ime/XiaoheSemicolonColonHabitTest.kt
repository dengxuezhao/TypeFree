package com.typefree.core.ime

import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.core.ime.coordinator.CoordinatorKeyOutcome
import com.typefree.core.ime.coordinator.RimeCoreSessionPort
import com.typefree.core.ime.coordinator.RimeDecodeFrame
import com.typefree.core.ime.coordinator.TypeFreeKeyCoordinator
import com.typefree.core.ime.importer.SchemaPackageImporter
import com.typefree.core.ime.overlay.OverlaySymbolController
import com.typefree.core.ime.overlay.OverlaySymbolEntry
import com.typefree.core.ime.overlay.SymbolTrie
import com.typefree.core.ime.profile.SchemaProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Regression suite for Xiaohe Flypy semicolon/colon habit preservation
 * (Roadmap 6ff791ec-2d4e-4c93-9d19-96408264bb8d):
 * - `;` + Space -> `：` (`:` in ascii_punct)
 * - `;;` (guide + secondary on desktop / long-press guide on mobile) -> `；` (`;` in ascii_punct)
 * - `;` + secondary select (`selectCandidate(1)`, mobile comma tap / desktop `2`) -> `；` (NOT `：“`)
 * - `flypy_top.txt` weight ordering (`；\t;\t10` promotes `；` to Space and `：` to secondary)
 * - Zero leakage into non-Xiaohe schemas (`rime_ice`, `wubi86`, etc.)
 */
class XiaoheSemicolonColonHabitTest {

    private class FakeRimePort(
        private val table: Map<String, List<String>> = emptyMap()
    ) : RimeCoreSessionPort {
        private val buf = StringBuilder()
        private val options = HashMap<String, Boolean>()

        override fun sendChar(ch: Char): RimeDecodeFrame {
            buf.append(ch)
            return currentFrame(24)
        }

        override fun sendBackspace(): RimeDecodeFrame {
            if (buf.isNotEmpty()) buf.deleteCharAt(buf.length - 1)
            return currentFrame(24)
        }

        override fun currentFrame(maxCandidates: Int): RimeDecodeFrame {
            val code = buf.toString()
            if (code.isEmpty()) return RimeDecodeFrame()
            val cands = table[code].orEmpty().take(maxCandidates).map { it to "" }
            return RimeDecodeFrame(rawInput = code, preedit = code, candidates = cands)
        }

        override fun selectCandidate(index: Int): Pair<String?, RimeDecodeFrame> {
            val chosen = table[buf.toString()]?.getOrNull(index)
            buf.clear()
            return chosen to RimeDecodeFrame()
        }

        override fun commitCurrentComposition(): String? {
            val chosen = table[buf.toString()]?.firstOrNull()
            buf.clear()
            return chosen
        }

        override fun clearComposition() {
            buf.clear()
        }

        override fun getOption(option: String): Boolean = options[option] ?: false
        override fun setOption(option: String, value: Boolean) {
            options[option] = value
        }
    }

    private fun buildZip(files: Map<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos, StandardCharsets.UTF_8).use { zos ->
            for ((name, content) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun sampleFlypySchemaYaml(): String = """
        schema:
          schema_id: flypy
          name: 小鹤音形
        speller:
          alphabet: "abcdefghijklmnopqrstuvwxyz;'"
          initials: "abcdefghijklmnopqrstuvwxyz"
          max_code_length: 4
          auto_select: true
        translator:
          dictionary: flypy
        custom_phraseVD:
          dictionary: ""
          user_dict: flypy_top
          initial_quality: 100
        custom_phraseXT:
          dictionary: ""
          user_dict: flypy_sys
          initial_quality: -1
    """.trimIndent() + "\n"

    private fun sampleFlypyDictYaml(): String = """
        ---
        name: flypy
        version: "10.26"
        sort: original
        ...
        安	an
        按	an
        测试	ceui
    """.trimIndent() + "\n"

    @Test
    fun `importing Xiaohe package with flypy_top maps semicolon+Space to colon and secondary or double-tap to semicolon`() {
        val tempRoot = Files.createTempDirectory("xiaohe_semi_colon_import_").toFile()
        try {
            val zipBytes = buildZip(
                mapOf(
                    "flypy.schema.yaml" to sampleFlypySchemaYaml(),
                    "flypy.dict.yaml" to sampleFlypyDictYaml(),
                    "flypy_top.txt" to "# official top\n：\t;\n；\t;\n",
                    "flypy_sys.txt" to "：“\t;q\n？\t;w\n★\t;qq\n"
                )
            )
            val importer = SchemaPackageImporter(
                stagingParentDir = File(tempRoot, "staging"),
                targetSchemasRootDir = File(tempRoot, "schemas")
            )
            val result = importer.importZip(ByteArrayInputStream(zipBytes))

            assertEquals("flypy", result.schemaId)
            assertEquals("：", result.quickSymbolTrie.spaceCommit)
            assertEquals(":", result.quickSymbolTrie.spaceAsciiCommit)
            assertEquals("；", result.quickSymbolTrie.doubleTapCommit)
            assertEquals(";", result.quickSymbolTrie.doubleTapAsciiCommit)

            // Per-schema quick_symbols persists `space_commit: "："`, while shared quick_symbols stays unpolluted
            val perSchemaFile = File(result.installedDir, "flypy.quick_symbols.yaml")
            assertTrue("flypy.quick_symbols.yaml must be generated", perSchemaFile.isFile)
            val parsedPerSchema = SymbolTrie.parseQuickSymbolsYaml(perSchemaFile.readText(StandardCharsets.UTF_8))
            assertEquals("：", parsedPerSchema.spaceCommit)
            assertEquals("；", parsedPerSchema.doubleTapCommit)

            val globalFile = File(result.installedDir, "quick_symbols.yaml")
            assertTrue("global quick_symbols.yaml should still exist for extracted entries", globalFile.isFile)
            val parsedGlobal = SymbolTrie.parseQuickSymbolsYaml(globalFile.readText(StandardCharsets.UTF_8))
            assertNull("global quick_symbols.yaml must NOT leak flypy space_commit", parsedGlobal.spaceCommit)
            assertEquals("★", parsedGlobal.collectCandidates("qq").first().commitText)

            // Drive TypeFreeKeyCoordinator with imported Xiaohe trie
            val port = FakeRimePort(mapOf("an" to listOf("安", "按")))
            val coord = TypeFreeKeyCoordinator(
                profile = result.profile,
                rimePort = port,
                overlayController = OverlaySymbolController(parsedPerSchema)
            )

            // 1) Idle `;` shows #1 `：`, #2 `；`, #3 `：“`
            val entered = coord.onCharKey(';', nowMillis = 1000L) as CoordinatorKeyOutcome.Consumed
            assertEquals("：", entered.ui.candidates[0].commitText)
            assertEquals("；", entered.ui.candidates[1].commitText)
            assertEquals("：“", entered.ui.candidates[2].commitText)

            // 2) `;` + Space -> `：`
            val spaceOut = coord.onSpace(nowMillis = 1010L) as CoordinatorKeyOutcome.Commit
            assertEquals(CommitAction.PlainText("："), spaceOut.action)
            assertFalse(coord.isComposing)

            // 3) `;;` (desktop guide + secondary / mobile long-press guide) -> `；`
            coord.onCharKey(';', nowMillis = 1020L)
            val doubleSemi = coord.onCharKey(';', nowMillis = 1030L) as CoordinatorKeyOutcome.Commit
            assertEquals(CommitAction.PlainText("；"), doubleSemi.action)

            // 4) `;` + selectCandidate(1) (mobile comma secondary tap / desktop `2`) -> `；` (NOT `：“`)
            coord.onCharKey(';', nowMillis = 1040L)
            val secondarySelect = coord.selectCandidate(1, nowMillis = 1050L) as CoordinatorKeyOutcome.Commit
            assertEquals(CommitAction.PlainText("；"), secondarySelect.action)

            // 5) `;q` (branch due to extracted `;qq`) + Space -> `：“`, `;qq` -> `★`, `;w` -> `？`, `;a` -> `！`
            coord.onCharKey(';', nowMillis = 1060L)
            assertTrue(coord.onCharKey('q', nowMillis = 1065L) is CoordinatorKeyOutcome.Consumed)
            assertEquals(
                CommitAction.PlainText("：“"),
                (coord.onSpace(nowMillis = 1070L) as CoordinatorKeyOutcome.Commit).action
            )
            coord.onCharKey(';', nowMillis = 1072L)
            assertTrue(coord.onCharKey('q', nowMillis = 1074L) is CoordinatorKeyOutcome.Consumed)
            assertEquals(
                CommitAction.PlainText("★"),
                (coord.onCharKey('q', nowMillis = 1076L) as CoordinatorKeyOutcome.Commit).action
            )
            coord.onCharKey(';', nowMillis = 1078L)
            assertEquals(
                CommitAction.PlainText("？"),
                (coord.onCharKey('w', nowMillis = 1079L) as CoordinatorKeyOutcome.Commit).action
            )
            coord.onCharKey(';', nowMillis = 1080L)
            assertEquals(
                CommitAction.PlainText("！"),
                (coord.onCharKey('a', nowMillis = 1090L) as CoordinatorKeyOutcome.Commit).action
            )

            // 6) ASCII punctuation mode: `;` + Space -> `:`, `;;` -> `;`, `;` + secondary -> `;`
            port.setOption("ascii_punct", true)
            val asciiEntered = coord.onCharKey(';', nowMillis = 1100L) as CoordinatorKeyOutcome.Consumed
            assertEquals(":", asciiEntered.ui.candidates[0].commitText)
            assertEquals(";", asciiEntered.ui.candidates[1].commitText)
            assertEquals(
                CommitAction.PlainText(":"),
                (coord.onSpace(nowMillis = 1110L) as CoordinatorKeyOutcome.Commit).action
            )
            coord.onCharKey(';', nowMillis = 1120L)
            assertEquals(
                CommitAction.PlainText(";"),
                (coord.onCharKey(';', nowMillis = 1130L) as CoordinatorKeyOutcome.Commit).action
            )
            coord.onCharKey(';', nowMillis = 1140L)
            assertEquals(
                CommitAction.PlainText(";"),
                (coord.selectCandidate(1, nowMillis = 1150L) as CoordinatorKeyOutcome.Commit).action
            )

            // 7) Composing `an` + `;` still selects 2nd Chinese candidate `按`
            port.setOption("ascii_punct", false)
            coord.onCharKey('a', nowMillis = 1200L)
            coord.onCharKey('n', nowMillis = 1210L)
            val secondWord = coord.onCharKey(';', nowMillis = 1220L) as CoordinatorKeyOutcome.Commit
            assertEquals("按", (secondWord.action as CommitAction.PlainText).text)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `flypy_top explicit weight reverses primary and secondary between semicolon and colon`() {
        val tempRoot = Files.createTempDirectory("xiaohe_semi_weight_").toFile()
        try {
            File(tempRoot, "flypy_top.txt").writeText(
                "# user promoted semicolon to #1 with explicit weight\n：\t;\n；\t;\t10\n",
                StandardCharsets.UTF_8
            )
            val resolved = SymbolTrie.applySchemaGuideDefaults(
                baseTrie = SymbolTrie.defaultXiaohe(),
                schemaDir = tempRoot,
                schemaId = "flypy"
            )
            assertEquals("；", resolved.spaceCommit)
            assertEquals("：", resolved.doubleTapCommit)

            val coord = TypeFreeKeyCoordinator(
                profile = SchemaProfile.defaultXiaoheFlypy(),
                rimePort = FakeRimePort(),
                overlayController = OverlaySymbolController(resolved)
            )
            val entered = coord.onCharKey(';', nowMillis = 2000L) as CoordinatorKeyOutcome.Consumed
            assertEquals("；", entered.ui.candidates[0].commitText)
            assertEquals("：", entered.ui.candidates[1].commitText)

            assertEquals(
                CommitAction.PlainText("；"),
                (coord.onSpace(nowMillis = 2010L) as CoordinatorKeyOutcome.Commit).action
            )
            coord.onCharKey(';', nowMillis = 2020L)
            assertEquals(
                CommitAction.PlainText("："),
                (coord.onCharKey(';', nowMillis = 2030L) as CoordinatorKeyOutcome.Commit).action
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `existing workspace without re-import resolves flypy defaults while keeping non-Xiaohe schemas unchanged`() {
        val tempRoot = Files.createTempDirectory("xiaohe_existing_ws_").toFile()
        try {
            // Simulate legacy quick_symbols.yaml (no space_commit) alongside flypy_top.txt
            val legacyYaml = SymbolTrie.defaultXiaohe().serializeQuickSymbolsYaml()
            assertFalse(legacyYaml.contains("space_commit:"))
            val legacyTrie = SymbolTrie.parseQuickSymbolsYaml(legacyYaml)

            // Even without flypy_top.txt, flypy schema gets Xiaohe default (`：` primary, `；` secondary)
            val flypyFallback = SymbolTrie.applySchemaGuideDefaults(
                baseTrie = legacyTrie,
                schemaDir = tempRoot,
                schemaId = "flypy"
            )
            assertEquals("：", flypyFallback.spaceCommit)
            assertEquals("；", flypyFallback.doubleTapCommit)

            // Non-Xiaohe schemas (`rime_ice`, `wubi86`, `tiger`) never persist a flypy space_commit override,
            // yet share the unified SemicolonGuidePolicy defaults (`; + Space -> ：`, `;; / 2nd -> ；`).
            for (otherSchema in listOf("rime_ice", "wubi86", "tiger", "double_pinyin_flypy")) {
                val otherTrie = SymbolTrie.applySchemaGuideDefaults(
                    baseTrie = legacyTrie,
                    schemaDir = tempRoot,
                    schemaId = otherSchema
                )
                assertNull("$otherSchema must keep spaceCommit == null", otherTrie.spaceCommit)
                assertEquals("：", otherTrie.effectiveSpaceCommit(asciiPunct = false))
                assertEquals("；", otherTrie.effectiveDoubleTapCommit(asciiPunct = false))
                val cands = otherTrie.collectCandidates("", asciiPunct = false)
                assertEquals("：", cands[0].commitText)
                assertEquals("；", cands[1].commitText)
                assertEquals("：“", cands[2].commitText)
            }

            // Preserving spaceCommit across entry edits & YAML round-trip
            val edited = flypyFallback.withEntries(
                flypyFallback.entriesList() + OverlaySymbolEntry("zz", "※", action = CommitAction.PlainText("※"))
            )
            val roundTripped = SymbolTrie.parseQuickSymbolsYaml(edited.serializeQuickSymbolsYaml())
            assertEquals("：", roundTripped.spaceCommit)
            assertEquals(":", roundTripped.spaceAsciiCommit)
            assertEquals("；", roundTripped.doubleTapCommit)
            assertEquals("※", roundTripped.collectCandidates("zz").first().commitText)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
