package com.typefree.ime.v360

import android.view.inputmethod.InputConnection
import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.core.ime.coordinator.CoordinatorModeBadge
import com.typefree.core.ime.coordinator.CoordinatorUiSnapshot
import com.typefree.core.ime.coordinator.EnhancedCandidate
import com.typefree.core.ime.enhancer.BriefPrefixIndex
import com.typefree.core.ime.importer.ImportMode
import com.typefree.core.ime.overlay.SymbolTrie
import com.typefree.core.ime.profile.SchemaArchetype
import com.typefree.core.ime.profile.SchemaProfile
import com.typefree.ime.commit.AndroidCommitExecutor
import com.typefree.ime.commit.EditorBatchConnection
import com.typefree.ime.data.AppRepository
import com.typefree.ime.data.AppSettings
import com.typefree.ime.data.HistoryRetention
import com.typefree.ime.data.InMemoryKeyValueStore
import com.typefree.ime.data.InputScheme
import com.typefree.ime.data.JvmAesGcmCipher
import com.typefree.ime.data.SecretVault
import com.typefree.ime.ime.ImeHostCallbacks
import com.typefree.ime.ime.ImeLogic
import com.typefree.ime.ime.ImeUiState
import com.typefree.ime.ime.KeyboardTabMode
import com.typefree.ime.ime.TypingController
import com.typefree.ime.ime.UndoSnapshot
import com.typefree.ime.ime.engine.CodetableEnhancedInputEngine
import com.typefree.ime.ime.engine.EngineResult
import com.typefree.ime.ime.engine.KeyInput
import com.typefree.ime.ime.engine.RimeDataManager
import com.typefree.ime.ime.engine.RimeDeploymentState
import com.typefree.ime.ime.engine.RimeInputEngine
import com.typefree.ime.ime.predict.PredictionStore
import com.typefree.ime.ime.predict.StaticPredictor
import com.typefree.ime.network.AiPipelineEngine
import com.typefree.ime.ui.CandidateBarViewModel
import com.typefree.rime.RimeBridge
import com.typefree.rime.RimeCandidate
import com.typefree.rime.RimeContextSnapshot
import com.typefree.rime.RimeSessionClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
 * Host `:app` acceptance tests verifying `AndroidCommitExecutor` Mock InputConnection
 * paired-symbol cursor centering & `;i` atomic undo (`QA-OVERLAY-02`), 4-byte CJK Ext-B
 * surrogate pair undo, `Auto-Learn v2.0` isolation, and `CandidateBarViewModel` mapping.
 */
class XiaoheCodetableAcceptanceTest {

    private class MockBufferInputConnection : EditorBatchConnection {
        val buffer = StringBuilder()
        var selectionStart: Int = 0
        var selectionEnd: Int = 0
        var batchDepth: Int = 0
        val commitHistory = ArrayList<Pair<String, Int>>()

        override fun beginBatchEdit(): Boolean {
            batchDepth++
            return true
        }

        override fun endBatchEdit(): Boolean {
            batchDepth = (batchDepth - 1).coerceAtLeast(0)
            return batchDepth == 0
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            val s = selectionStart.coerceIn(0, buffer.length)
            val e = selectionEnd.coerceIn(s, buffer.length)
            buffer.replace(s, e, text.toString())
            val nextCursor = if (newCursorPosition > 0) {
                s + text.length
            } else {
                s
            }
            selectionStart = nextCursor
            selectionEnd = nextCursor
            commitHistory.add(text.toString() to newCursorPosition)
            return true
        }

        override fun getExtractedSelectionStart(): Int = selectionStart

        override fun setSelection(start: Int, end: Int): Boolean {
            selectionStart = start.coerceIn(0, buffer.length)
            selectionEnd = end.coerceIn(0, buffer.length)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val delAfterEnd = (selectionEnd + afterLength).coerceAtMost(buffer.length)
            if (delAfterEnd > selectionEnd) {
                buffer.delete(selectionEnd, delAfterEnd)
            }
            val delBeforeStart = (selectionStart - beforeLength).coerceAtLeast(0)
            if (selectionStart > delBeforeStart) {
                buffer.delete(delBeforeStart, selectionStart)
            }
            selectionStart = delBeforeStart
            selectionEnd = delBeforeStart
            return true
        }

        override fun sendDpadLeftKeyEvent() {
            if (selectionStart > 0) {
                selectionStart--
                selectionEnd = selectionStart
            }
        }
    }

    @Test
    fun `QA-OVERLAY-02 Mock InputConnection paired bracket cursor centering and atomic undo`() {
        val mockIc = MockBufferInputConnection()
        val xiaoheProfile = SchemaProfile.defaultXiaoheFlypy()
        val executor = AndroidCommitExecutor(connectionProvider = { mockIc })

        // 1) `;o` -> commitText("「」", 1) + cursor centered at index 1
        executor.execute(CommitAction.PairedText("「", "」"), profile = xiaoheProfile)
        assertEquals(listOf("「」" to 1), mockIc.commitHistory)
        assertEquals("「」", mockIc.buffer.toString())
        assertEquals("Cursor must sit at index 1 between 「 and 」", 1, mockIc.selectionStart)
        assertEquals(1, mockIc.selectionEnd)
        assertEquals(0, mockIc.batchDepth)

        // 2) Immediate `;i` -> atomically deletes both 「 and 」
        executor.execute(CommitAction.UndoLastCommit, profile = xiaoheProfile)
        assertEquals("Both brackets must be atomically undone", "", mockIc.buffer.toString())
        assertEquals(0, mockIc.selectionStart)

        // 3) 4-byte CJK Ext-B `𩽾` (2 UTF-16 code units) commit + `;f` repeat + `;i` undo
        val extB = "\uD867\uDF7E"
        executor.execute(CommitAction.PlainText(extB), profile = xiaoheProfile)
        assertEquals(extB, mockIc.buffer.toString())
        executor.execute(CommitAction.RepeatLastCommit, profile = xiaoheProfile)
        assertEquals(extB + extB, mockIc.buffer.toString())
        executor.execute(CommitAction.UndoLastCommit, profile = xiaoheProfile)
        assertEquals(extB, mockIc.buffer.toString())
        assertEquals("Xiaohe codetable must NEVER increment Auto-Learn count", 0, executor.autoLearnCommitCount)
    }

    @Test
    fun `CandidateBarViewModel maps reverse-split preedit and suffix-only secondary candidate`() {
        val snapshot = CoordinatorUiSnapshot(
            isComposing = true,
            rawCode = "hfkn",
            preedit = "hf'kn",
            badge = CoordinatorModeBadge.NONE,
            candidates = listOf(
                EnhancedCandidate(displayText = "很可能", commitText = "很可能"),
                EnhancedCandidate(displayText = "困难", commitText = "很困难")
            ),
            isReverseSplitActive = true
        )
        val vm = CandidateBarViewModel()
        val state = vm.updateFromCoordinator(snapshot)
        assertTrue(state.isComposing)
        assertEquals("hf'kn", state.preeditText)
        assertEquals("很可能", state.candidates[0].displayText)
        assertEquals("很可能", state.candidates[0].text)
        assertEquals("困难", state.candidates[1].displayText)
        assertEquals("很困难", state.candidates[1].text)
    }

    private class FakeHostRimeClient : RimeSessionClient {
        override var activeSchemaId: String = "rime_ice"
        override var pageSize: Int = 24
        override val isNativeLoaded: Boolean = false
        override var isDeployed: Boolean = false
        override var wordCount: Int = 0

        val options = HashMap<String, Boolean>()
        val schemaSelectHistory = ArrayList<String>()
        private val rawBuf = StringBuilder()
        var autoCommit4CodeMap: Map<String, String> = emptyMap()
        private var pendingAutoCommit: String? = null

        var schemaTables: Map<String, Map<String, List<String>>> = mapOf(
            "flypy" to mapOf(
                "h" to listOf("和"),
                "hf" to listOf("很"),
                "kn" to listOf("可能", "困难"),
                "an" to (1..40).map { "安$it" }
            ),
            "rime_ice" to mapOf(
                "ni" to listOf("你", "泥"),
                "nihao" to listOf("你好")
            ),
            "xkjd6" to mapOf(
                "a" to listOf("一"),
                "b" to listOf("不")
            )
        )

        override fun initialize(sharedDir: String, userDir: String): Boolean = true

        override fun deploy(schemaId: String): Boolean {
            if (schemaId.isNotBlank()) activeSchemaId = schemaId
            isDeployed = true
            wordCount = 12345
            return true
        }

        override fun selectSchema(schemaId: String): Boolean {
            activeSchemaId = schemaId
            schemaSelectHistory.add(schemaId)
            rawBuf.clear()
            return true
        }

        override fun processKey(keyCode: Int, mask: Int): Boolean {
            if (keyCode == RimeBridge.XK_BackSpace) {
                if (rawBuf.isNotEmpty()) rawBuf.deleteCharAt(rawBuf.length - 1)
                return true
            }
            val ch = keyCode.toChar()
            if (ch in 'a'..'z' || ch == '\'') {
                rawBuf.append(ch)
                if (rawBuf.length == 4) {
                    val auto = autoCommit4CodeMap[rawBuf.toString()]
                    if (auto != null) {
                        pendingAutoCommit = auto
                        rawBuf.clear()
                    }
                }
                return true
            }
            return false
        }

        override fun processKeyText(keys: String): RimeContextSnapshot {
            rawBuf.clear()
            keys.forEach { processKey(it.code, 0) }
            return getContext(pageSize)
        }

        override fun getContext(maxCandidates: Int): RimeContextSnapshot {
            val raw = rawBuf.toString()
            if (raw.isEmpty()) return RimeContextSnapshot()
            val fullList = schemaTables[activeSchemaId]?.get(raw).orEmpty()
            val hasMore = fullList.size > maxCandidates
            return RimeContextSnapshot(
                preedit = raw,
                rawInput = raw,
                candidates = fullList.take(maxCandidates).map { RimeCandidate(it) },
                hasMore = hasMore,
                isLastPage = !hasMore
            )
        }

        override fun selectCandidate(index: Int): String? {
            val picked = getContext(pageSize).candidates.getOrNull(index)?.text
            rawBuf.clear()
            return picked
        }

        override fun commitComposition(): String? {
            val top = getContext(pageSize).candidates.firstOrNull()?.text
            rawBuf.clear()
            return top
        }

        override fun getCommit(): String? {
            val out = pendingAutoCommit
            pendingAutoCommit = null
            return out
        }
        override fun clearComposition() { rawBuf.clear() }
        override fun probeCandidatesForCode(code: String, maxCount: Int): List<String> =
            schemaTables[activeSchemaId]?.get(code).orEmpty().take(maxCount)
        override fun setOption(option: String, value: Boolean) { options[option] = value }
        override fun getOption(option: String): Boolean = options[option] ?: false
        override fun syncUserData(): Boolean = true
        override fun getVersion(): String = "1.17.0-test"
    }

    private class TestImeHost(
        override val scope: CoroutineScope,
        private val mockIc: MockBufferInputConnection,
        initialSettings: AppSettings = AppSettings(inputScheme = InputScheme.FLYPY_TABLE)
    ) : ImeHostCallbacks {
        override val repository: AppRepository
            get() = throw UnsupportedOperationException("TestImeHost uses settingsOverride")

        override val aiEngine: AiPipelineEngine = AiPipelineEngine()
        override val stateFlow = MutableStateFlow(
            ImeUiState(
                tabMode = KeyboardTabMode.QWERTY,
                isFlypyChineseMode = true,
                activeInputScheme = initialSettings.inputScheme
            )
        )

        var currentSettings: AppSettings = initialSettings
        val undoStack = ArrayDeque<UndoSnapshot>()
        val toasts = ArrayList<String>()
        var helpMeWriteOpenCount = 0

        override fun currentInputConnection(): InputConnection? = null
        override fun performKeyFeedback(strong: Boolean) {}
        override fun performHaptic(strong: Boolean) {}
        override fun showQuickActionToast(message: String) { toasts.add(message) }

        override fun commitDirectText(
            text: String,
            recordUndo: Boolean,
            markManualEdit: Boolean,
            playFeedback: Boolean
        ) {
            mockIc.beginBatchEdit()
            mockIc.commitText(text, 1)
            mockIc.endBatchEdit()
            if (recordUndo) {
                pushUndoSnapshot(ImeLogic.createUndoSnapshot(text, ""))
            }
            syncEditorTextFromMock()
        }

        fun syncEditorTextFromMock() {
            stateFlow.update { it.copy(currentEditorText = mockIc.buffer.toString()) }
        }

        override fun pushUndoSnapshot(snapshot: UndoSnapshot?) {
            if (snapshot != null) {
                undoStack.addFirst(snapshot)
                stateFlow.update { it.copy(undoSnapshot = undoStack.firstOrNull()) }
            }
        }

        override fun peekTopUndoSnapshot(): UndoSnapshot? = undoStack.firstOrNull()
        override fun recordManualEditTouch() {}
        override fun tryAutoLearnFromRecentEdit() {}
        override fun onDictationCommittedForAutoLearn(fullBufferAfterCommit: String) {}
        override fun clearAutoLearnBaseline() {}
        override fun readSelectedTextSafely(): String = ""
        override fun readSurroundingBeforeCursor(maxChars: Int): String = mockIc.buffer.toString().takeLast(maxChars)
        override fun readFullEditorTextSafely(): String = mockIc.buffer.toString()
        override fun readSystemClipboardText(): String = ""
        override fun syncSystemClipboardIfNeeded(allowFreshBanner: Boolean) {}
        override fun openHelpMeWriteFromCommand() { helpMeWriteOpenCount++ }
        override fun archiveWavForHistory(wavFile: File, retention: HistoryRetention): File = wavFile
        override fun getLastRecordingWavFile(): File = File("dummy.wav")
        override fun hasRetryWavFile(): Boolean = false
    }

    private fun resolveXiaoheAssetsDir(): File? {
        return listOf(
            File("src/xiaohe/assets/rime"),
            File("app/src/xiaohe/assets/rime")
        ).firstOrNull { File(it, "flypy.schema.yaml").exists() }
    }

    private fun resolveMainRimeAssetsDir(): File? {
        return listOf(
            File("src/main/assets/rime"),
            File("app/src/main/assets/rime")
        ).firstOrNull { File(it, "default.yaml").exists() }
    }

    @Test
    fun `Host scheme switching preserves shared RimeBridge schema and isolation options (P0-2)`() {
        val tempRoot = Files.createTempDirectory("host_p02_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            File(sharedDir, "flypy.schema.yaml").writeText(
                """
                schema:
                  schema_id: flypy
                  name: 小鹤音形
                engine:
                  translators:
                    - table_translator
                speller:
                  alphabet: "abcdefghijklmnopqrstuvwxyz'"
                  max_code_length: 4
                translator:
                  dictionary: flypy
                  enable_user_dict: false
                """.trimIndent(),
                StandardCharsets.UTF_8
            )
            File(sharedDir, "flypy.dict.yaml").writeText(
                "---\nname: flypy\n...\n很\thf\n可能\tkn\n",
                StandardCharsets.UTF_8
            )

            val fakeBridge = FakeHostRimeClient()
            val dm = RimeDataManager(sharedDir, userDir, fakeBridge)
            val rimeInputEngine = RimeInputEngine(
                rimeBridge = fakeBridge,
                initialScheme = InputScheme.FLYPY_TABLE,
                externalEnhancedSchemePredicate = { dm.isSchemeHandledByEnhancedEngine(it) },
                customSchemaIdProvider = { dm.resolveCustomSchemaId() }
            )

            dm.deployDefaultSync(InputScheme.FLYPY_TABLE)
            assertTrue(dm.activateEnhancedSchemeSync(InputScheme.FLYPY_TABLE))
            val enhanced = CodetableEnhancedInputEngine(
                rimeClient = fakeBridge,
                initialProfile = dm.activeSchemaProfile,
                symbolTrie = dm.activeSymbolTrie,
                briefIndex = dm.activeBriefIndex,
                schemaDir = sharedDir
            )
            // Calling RimeInputEngine lifecycle methods while FLYPY_TABLE is active MUST NOT hijack bridge!
            rimeInputEngine.setInputScheme(InputScheme.FLYPY_TABLE)
            rimeInputEngine.setIncognitoMode(false)
            rimeInputEngine.setFixedCandidateOrder(false)

            assertEquals("flypy", fakeBridge.activeSchemaId)
            assertEquals(false, fakeBridge.getOption("enable_user_dict"))
            assertEquals(true, fakeBridge.getOption("_incognito"))
            assertEquals(true, fakeBridge.getOption("fixed_candidate_order"))

            // Switch to RIME_PINYIN -> RimeInputEngine owns bridge cleanly
            var activeEnhanced = false
            enhanced.isActiveEnginePredicate = { activeEnhanced }
            rimeInputEngine.setInputScheme(InputScheme.RIME_PINYIN)
            rimeInputEngine.setIncognitoMode(false)
            enhanced.setIncognitoMode(false) // must be a no-op when not active!
            assertEquals("rime_ice", fakeBridge.activeSchemaId)
            assertEquals(true, fakeBridge.getOption("enable_user_dict"))
            assertEquals(false, fakeBridge.getOption("_incognito"))

            // Import custom xkjd6 package -> RIME_CUSTOM resolves to "xkjd6", NOT hardcoded "custom"
            val xkjdZip = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos, StandardCharsets.UTF_8).use { zos ->
                    zos.putNextEntry(ZipEntry("xkjd6.schema.yaml"))
                    zos.write(
                        """
                        schema:
                          schema_id: xkjd6
                          name: 星空键道6
                        engine:
                          translators:
                            - table_translator
                        speller:
                          alphabet: "abcdefghijklmnopqrstuvwxyz"
                          auto_select_pattern: "^[bcdfghjklmnpqrstwxyz]{2}[aiouv].*$"
                        translator:
                          dictionary: xkjd6
                        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                    )
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("xkjd6.dict.yaml"))
                    zos.write("---\nname: xkjd6\n...\n一\ta\n".toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                }
                baos.toByteArray()
            }
            val imported = dm.importEnhancedSchemaPackageSync(ByteArrayInputStream(xkjdZip))
            assertEquals("xkjd6", imported.schemaId)
            assertEquals("xkjd6", dm.resolveCustomSchemaId())

            activeEnhanced = true
            assertTrue(dm.activateEnhancedSchemeSync(InputScheme.RIME_CUSTOM))
            enhanced.refreshFromMetadata(
                dm.activeSchemaProfile,
                dm.activeSymbolTrie,
                dm.activeBriefIndex,
                dm.activeReverseLookupMap
            )
            rimeInputEngine.setInputScheme(InputScheme.RIME_CUSTOM)
            assertEquals("xkjd6", fakeBridge.activeSchemaId)
            assertEquals(SchemaArchetype.PUSH_TOPUP_CODE, enhanced.activeProfile.archetype)
            assertEquals(false, fakeBridge.getOption("enable_user_dict"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `TypingController + CodetableEnhancedInputEngine + AndroidCommitExecutor syncs v360 editor text, undo, and pagination`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val mockIc = MockBufferInputConnection()
            val host = TestImeHost(scope, mockIc, AppSettings(inputScheme = InputScheme.FLYPY_TABLE))
            val fakeBridge = FakeHostRimeClient().apply { selectSchema("flypy") }
            val briefIdx = BriefPrefixIndex.buildFromDictLines(
                mainDictLines = sequenceOf("---", "name: flypy", "...", "很\thf", "可能\tkn", "困难\tkn"),
                gt4GuardTwoPrefixes = setOf("ok", "os")
            )
            lateinit var controller: TypingController
            var undoCallbackCount = 0
            val executor = AndroidCommitExecutor(
                connectionProvider = { mockIc },
                onTextCommitted = { text, _ ->
                    controller.recordExternalCommit(text)
                    host.pushUndoSnapshot(ImeLogic.createUndoSnapshot(text, ""))
                    host.syncEditorTextFromMock()
                    controller.predictionCoordinator.onWordCommitted(
                        committedText = text,
                        isComposing = controller.isComposing
                    )
                },
                onUndoExecuted = {
                    host.undoStack.removeFirstOrNull()
                    host.stateFlow.update { it.copy(undoSnapshot = host.undoStack.firstOrNull()) }
                    undoCallbackCount++
                    host.syncEditorTextFromMock()
                }
            )
            val enhanced = CodetableEnhancedInputEngine(
                rimeClient = fakeBridge,
                initialProfile = SchemaProfile.defaultXiaoheFlypy(),
                symbolTrie = SymbolTrie.defaultXiaohe(),
                briefIndex = briefIdx,
                commitExecutor = executor,
                onOpenHelpMeWrite = { host.openHelpMeWriteFromCommand() }
            )
            controller = TypingController(
                host = host,
                predictionStore = PredictionStore.inMemory(),
                staticPredictor = StaticPredictor(),
                settingsOverride = { host.currentSettings }
            ).apply {
                isRimeReady = true
                enhancedSchemePredicate = { it == InputScheme.FLYPY_TABLE || it == InputScheme.RIME_CUSTOM }
                codetableEnhancedEngine = enhanced
            }

            // 1) P0-3: resetComposing() clears codetableEnhancedEngine + UI preedit
            controller.commitQwertyChar("h")
            controller.commitQwertyChar("f")
            assertTrue(controller.isComposing)
            assertEquals("hf", host.stateFlow.value.flypyComposingCode)
            controller.resetComposing()
            assertFalse(controller.isComposing)
            assertEquals("", host.stateFlow.value.flypyComposingCode)

            // 2) P0-4: reverse-split `hfkn` commit syncs buffer, undoStack, and currentEditorText
            for (c in listOf("h", "f", "k", "n")) controller.commitQwertyChar(c)
            controller.selectFlypyCandidate(0)
            assertEquals("很可能", mockIc.buffer.toString())
            assertEquals("很可能", host.stateFlow.value.currentEditorText)
            assertEquals(1, host.undoStack.size)

            // 3) `;o` paired bracket + `;i` atomic undo updates undo count & editor text
            controller.commitQwertyChar(";")
            controller.commitQwertyChar("o")
            assertEquals("很可能「」", mockIc.buffer.toString())
            assertEquals(4, mockIc.selectionStart)
            assertEquals("很可能「」", host.stateFlow.value.currentEditorText)

            controller.commitQwertyChar(";")
            controller.commitQwertyChar("i")
            assertEquals("很可能", mockIc.buffer.toString())
            assertEquals("很可能", host.stateFlow.value.currentEditorText)
            assertEquals(1, undoCallbackCount)

            // 4) P2-1: requestMoreCandidates expands >24 candidates
            controller.commitQwertyChar("a")
            controller.commitQwertyChar("n")
            assertEquals(24, host.stateFlow.value.flypyCandidates.size)
            controller.requestMoreCandidates(60)
            assertTrue(fakeBridge.pageSize >= 60)
            assertEquals(40, host.stateFlow.value.flypyCandidates.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `Async custom-drawn editor stale cursor centering and external cursor change guard (P1-2)`() {
        var selectionSetTo: Pair<Int, Int>? = null
        var deletedBeforeAfter: Pair<Int, Int>? = null
        val staleEditorIc = object : EditorBatchConnection {
            val content = StringBuilder("hello")
            override fun beginBatchEdit(): Boolean = true
            override fun endBatchEdit(): Boolean = true
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                content.append(text)
                return true
            }
            // Simulates WeChat/Feishu async editor returning stale pre-commit cursor `5` even inside batch edit
            override fun getExtractedSelectionStart(): Int = 5
            override fun setSelection(start: Int, end: Int): Boolean {
                selectionSetTo = start to end
                return true
            }
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                deletedBeforeAfter = beforeLength to afterLength
                return true
            }
            override fun sendDpadLeftKeyEvent() {}
        }

        val executor = AndroidCommitExecutor(connectionProvider = { staleEditorIc })
        val profile = SchemaProfile.defaultXiaoheFlypy()
        executor.execute(CommitAction.PairedText("「", "」"), profile = profile)
        assertEquals("Cursor MUST center at index 6 (5 + 1), not shift left to 4", 6 to 6, selectionSetTo)
        assertEquals(6, executor.expectedCenteredCursor)

        // Normal onUpdateSelection matching centered cursor `6` preserves atomic `;i` undo
        executor.notifyExternalCursorChange(6, 6)
        executor.execute(CommitAction.UndoLastCommit, profile = profile)
        assertEquals(1 to 1, deletedBeforeAfter)

        // Moving cursor manually to index 2 invalidates centered undo so `;i` does NOT delete unrelated chars
        deletedBeforeAfter = null
        executor.execute(CommitAction.PairedText("「", "」"), profile = profile)
        executor.notifyExternalCursorChange(2, 2)
        executor.execute(CommitAction.UndoLastCommit, profile = profile)
        assertEquals(null, deletedBeforeAfter)
    }

    @Test
    fun `Real xiaohe_flypy_typefree_ready bundle end-to-end RimeDataManager import and oqm toggle`() {
        val xiaoheDir = resolveXiaoheAssetsDir() ?: return
        val tempRoot = Files.createTempDirectory("host_real_xiaohe_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared")
            val userDir = File(tempRoot, "user")
            val hasPlainDict = File(xiaoheDir, "flypy.dict.yaml").exists()
            val zipBytes = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos, StandardCharsets.UTF_8).use { zos ->
                    xiaoheDir.walkTopDown().filter { it.isFile }.forEach { f ->
                        val rel = f.relativeTo(xiaoheDir).invariantSeparatorsPath
                        zos.putNextEntry(ZipEntry(rel))
                        zos.write(f.readBytes())
                        zos.closeEntry()
                    }
                }
                baos.toByteArray()
            }

            val fakeBridge = FakeHostRimeClient()
            val dm = RimeDataManager(sharedDir, userDir, fakeBridge)
            val result = dm.importEnhancedSchemaPackageSync(ByteArrayInputStream(zipBytes))

            assertEquals("flypy", result.schemaId)
            assertEquals(
                if (hasPlainDict) ImportMode.PLAIN_DICT_COMPILE else ImportMode.PRECOMPILED_BIN,
                result.importMode
            )
            assertEquals(SchemaArchetype.FIXED_YINXING, result.profile.archetype)
            if (hasPlainDict) {
                assertTrue(result.briefIndex.populatedBrief2Slots > 500)
            }
            assertTrue(dm.activeReverseLookupMap.size > 5_000)

            var asyncDeployCount = 0
            val engine = CodetableEnhancedInputEngine(
                rimeClient = fakeBridge,
                initialProfile = dm.activeSchemaProfile,
                symbolTrie = dm.activeSymbolTrie,
                briefIndex = dm.activeBriefIndex,
                reverseLookupMap = dm.activeReverseLookupMap,
                schemaDir = sharedDir,
                onAsyncReloadSchema = { sid ->
                    asyncDeployCount++
                    fakeBridge.deploy(sid)
                }
            )
            val toggled = engine.subDictToggleManager?.toggleFullCodeDict("flypy")
            assertEquals(false, toggled)
            assertEquals(1, asyncDeployCount)
            assertTrue(File(sharedDir, "flypy.custom.yaml").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Real native librime deploys flypy, decodes n and okhguu, reverse-splits hfkn, and toggles ojf simplification`() {
        val xiaoheDir = resolveXiaoheAssetsDir() ?: return
        val mainDir = resolveMainRimeAssetsDir() ?: return
        val nativeDylibPresent = listOf(
            File("rime/build/host-macos/librime_jni.dylib"),
            File("../rime/build/host-macos/librime_jni.dylib")
        ).any { it.isFile }

        val bridge = RimeBridge()
        if (!bridge.isNativeLoaded) {
            if (nativeDylibPresent) {
                throw AssertionError("Host librime_jni.dylib exists but failed to load in RimeBridge")
            }
            return
        }

        val tempRoot = Files.createTempDirectory("native_librime_xiaohe_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            mainDir.copyRecursively(sharedDir, overwrite = true)
            xiaoheDir.copyRecursively(sharedDir, overwrite = true)

            val dm = RimeDataManager(sharedDir, userDir, bridge)
            val deployState = dm.deployDefaultSync(InputScheme.FLYPY_TABLE)
            assertTrue(
                "Expected native RimeDeploymentState.Ready, got $deployState",
                deployState is RimeDeploymentState.Ready
            )
            val ready = deployState as RimeDeploymentState.Ready
            assertEquals("flypy", ready.activeSchemaId)
            assertTrue(File(sharedDir, "default.custom.yaml").exists())
            assertTrue(File(sharedDir, "opencc/s2tw.json").exists())
            assertTrue(dm.activateEnhancedSchemeSync(InputScheme.FLYPY_TABLE))

            val engine = CodetableEnhancedInputEngine(
                rimeClient = bridge,
                initialProfile = dm.activeSchemaProfile,
                symbolTrie = dm.activeSymbolTrie,
                briefIndex = dm.activeBriefIndex,
                reverseLookupMap = dm.activeReverseLookupMap,
                schemaDir = sharedDir
            )

            // 1) Normal Xiaohe input `n` -> exact 2 candidates `["你", "内容"]` (no pinyin/completion leakage)
            engine.onKey(KeyInput.CharKey('n'))
            val nCandidates = engine.state.value.candidates.map { it.text }
            assertEquals("Expected exact Xiaohe 1-brief candidates for `n`, got $nCandidates", listOf("你", "内容"), nCandidates)
            engine.clear()

            // 2) >4-code `okhguu` -> `丁` (must NOT be truncated to `khguu`)
            for (ch in "okhguu") {
                engine.onKey(KeyInput.CharKey(ch))
            }
            val okCandidates = engine.state.value.candidates.map { it.text }
            assertTrue("Expected `丁` for `okhguu`, got $okCandidates", "丁" in okCandidates)
            engine.clear()

            // 3) Empty-code 2+2 reverse split `hfkn` -> `很可能` / `困难` (commitText=`很困难`)
            for (ch in "hfkn") {
                engine.onKey(KeyInput.CharKey(ch))
            }
            val hfknCandidates = engine.state.value.candidates
            assertTrue("Expected candidates for `hfkn`", hfknCandidates.isNotEmpty())
            assertEquals("很可能", hfknCandidates[0].text)
            assertTrue(
                "Expected `很困难` (displayText=`困难`) in `hfkn` secondary candidates, got $hfknCandidates",
                hfknCandidates.any { it.text == "很困难" && it.displayText == "困难" }
            )
            engine.clear()

            // 4) `ojf` toggles OpenCC simplification (`s2tw.json`), converting `内容` -> `內容`, `个` -> `個`, `国` -> `國`
            assertFalse(bridge.getOption("simplification"))
            for (ch in "ojf") {
                engine.onKey(KeyInput.CharKey(ch))
            }
            val ojfCands = engine.state.value.candidates
            assertTrue("Expected [简繁切换] candidate for `ojf`, got ${ojfCands.map { it.text }}", ojfCands.isNotEmpty())
            val toggleResult = engine.select(0)
            assertTrue(toggleResult is EngineResult.Consumed)
            assertTrue("`ojf` must enable native librime simplification option", bridge.getOption("simplification"))

            engine.onKey(KeyInput.CharKey('n'))
            val tradNCandidates = engine.state.value.candidates.map { it.text }
            assertTrue(
                "Expected OpenCC traditional `內容` for `n` when simplification=true, got $tradNCandidates",
                "內容" in tradNCandidates
            )
            engine.clear()

            engine.onKey(KeyInput.CharKey('g'))
            val tradGCandidates = engine.state.value.candidates.map { it.text }
            assertTrue(
                "Expected OpenCC traditional `個` for `g` when simplification=true, got $tradGCandidates",
                "個" in tradGCandidates
            )
            engine.clear()

            for (ch in "gok") {
                engine.onKey(KeyInput.CharKey(ch))
            }
            val tradGokCandidates = engine.state.value.candidates.map { it.text }
            assertTrue(
                "Expected OpenCC traditional `國` for `gok` when simplification=true, got $tradGokCandidates",
                "國" in tradGokCandidates
            )
            engine.clear()

            // 5) Quick symbol overlay (`;` / `；`) and zero-interference `=` (passive math only, never intercepted)
            val semiEnter = engine.onKey(KeyInput.CharKey('；'))
            assertTrue(semiEnter is EngineResult.Consumed)
            assertTrue(engine.coordinator.overlayController.isActive)
            val semiA = engine.onKey(KeyInput.CharKey('a'))
            assertEquals(EngineResult.Commit("！", remainComposing = false), semiA)

            val eqRes = engine.onKey(KeyInput.CharKey('='))
            assertTrue(
                "v3.6.2 must never hijack `=` into composing mode, got $eqRes",
                eqRes is EngineResult.Commit && !engine.state.value.isComposing
            )
            val passive = com.typefree.core.ime.enhancer.SafeMathEvaluator.detectTrailingExpression("125*8=")
            assertEquals("1000", passive?.formattedResult)
            engine.clear()

            // 6) Verify real native librime deploy catches missing/invalid schema instead of ignoring select_schema failure
            val invalidDeploy = bridge.deploy("nonexistent_schema_xyz")
            assertFalse("Deploying nonexistent schema must return false", invalidDeploy)

            // 7) Verify SchemaPackageImporter strips legacy `prefix: "o"` and compiles cleanly via real librime
            val legacyBrokenSchema = File(xiaoheDir, "flypy.schema.yaml")
                .readText(StandardCharsets.UTF_8)
                .replace("tag: ok_mode", "tag: ok_mode\n  prefix: \"o\"")
            val legacyZip = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos, StandardCharsets.UTF_8).use { zos ->
                    xiaoheDir.listFiles().orEmpty().filter { it.isFile }.forEach { f ->
                        zos.putNextEntry(ZipEntry(f.name))
                        if (f.name == "flypy.schema.yaml") {
                            zos.write(legacyBrokenSchema.toByteArray(StandardCharsets.UTF_8))
                        } else {
                            zos.write(f.readBytes())
                        }
                        zos.closeEntry()
                    }
                }
                baos.toByteArray()
            }
            val importRoot = Files.createTempDirectory("native_import_xiaohe_").toFile()
            try {
                val impShared = File(importRoot, "shared").apply { mkdirs() }
                val impUser = File(importRoot, "user").apply { mkdirs() }
                mainDir.copyRecursively(impShared, overwrite = true)
                val impDm = RimeDataManager(impShared, impUser, bridge)
                val impRes = impDm.importEnhancedSchemaPackageSync(ByteArrayInputStream(legacyZip))
                assertEquals("flypy", impRes.schemaId)
                val importedSchemaText = File(impShared, "flypy.schema.yaml").readText(StandardCharsets.UTF_8)
                assertFalse("Importer must strip legacy ok_mode prefix: \"o\"", importedSchemaText.contains("prefix:"))

                val snapOk = bridge.processKeyText("okhguu")
                assertTrue(
                    "Imported flypy must decode `okhguu` -> `丁` in real librime, got ${snapOk.candidates.map { it.text }}",
                    snapOk.candidates.any { it.text == "丁" }
                )
            } finally {
                importRoot.deleteRecursively()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Overwrite-install on com_typefree_ime migrates xiaohe flavor once to FLYPY_TABLE while keeping manual overrides`() {
        // Pure migration matrix across both flavors
        assertEquals(
            InputScheme.FLYPY_TABLE,
            AppRepository.resolveUpgradedInputScheme(
                rawInputScheme = InputScheme.RIME_PINYIN,
                isXiaoheFlavor = true,
                alreadyMigratedXiaoheScheme = false
            )
        )
        assertEquals(
            InputScheme.FLYPY_TABLE,
            AppRepository.resolveUpgradedInputScheme(
                rawInputScheme = InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                isXiaoheFlavor = true,
                alreadyMigratedXiaoheScheme = false
            )
        )
        assertEquals(
            InputScheme.RIME_CUSTOM,
            AppRepository.resolveUpgradedInputScheme(
                rawInputScheme = InputScheme.RIME_CUSTOM,
                isXiaoheFlavor = true,
                alreadyMigratedXiaoheScheme = false
            )
        )
        assertEquals(
            InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
            AppRepository.resolveUpgradedInputScheme(
                rawInputScheme = InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                isXiaoheFlavor = true,
                alreadyMigratedXiaoheScheme = true
            )
        )
        assertEquals(
            InputScheme.RIME_PINYIN,
            AppRepository.resolveUpgradedInputScheme(
                rawInputScheme = InputScheme.RIME_PINYIN,
                isXiaoheFlavor = false,
                alreadyMigratedXiaoheScheme = false
            )
        )

        val publicStore = InMemoryKeyValueStore()
        val secretStore = InMemoryKeyValueStore()
        val cipher = JvmAesGcmCipher()
        publicStore.putString(
            AppRepository.KEY_SETTINGS,
            """{"inputScheme":"RIME_PINYIN","fixedCandidateOrder":true}"""
        )

        val upgradedRepo = AppRepository(
            appContext = null,
            publicStore = publicStore,
            secretVault = SecretVault(secretStore, cipher)
        )
        assertEquals(true, upgradedRepo.settings.value.fixedCandidateOrder)
        if (com.typefree.ime.BuildConfig.IS_XIAOHE_FLAVOR) {
            assertEquals(InputScheme.FLYPY_TABLE, upgradedRepo.settings.value.inputScheme)
            assertTrue(publicStore.getBoolean(AppRepository.KEY_MIGRATED_V360_XIAOHE_SCHEME, false))

            // Subsequent manual switch after one-time migration must stick across reload
            upgradedRepo.updateSettings { it.copy(inputScheme = InputScheme.RIME_DOUBLE_PINYIN_FLYPY) }
            val reloadedRepo = AppRepository(
                appContext = null,
                publicStore = publicStore,
                secretVault = SecretVault(secretStore, cipher)
            )
            assertEquals(InputScheme.RIME_DOUBLE_PINYIN_FLYPY, reloadedRepo.settings.value.inputScheme)
            assertEquals(true, reloadedRepo.settings.value.fixedCandidateOrder)
        } else {
            assertEquals(InputScheme.RIME_PINYIN, upgradedRepo.settings.value.inputScheme)
        }
    }

    @Test
    fun `Disabling oqm flypy_full in real librime keeps main codetable decoding and mutes only full-code table`() {
        val bridge = RimeBridge()
        if (!bridge.isNativeLoaded) return

        val tempRoot = Files.createTempDirectory("native_oqm_toggle_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            resolveMainRimeAssetsDir()?.copyRecursively(sharedDir, overwrite = true)

            File(sharedDir, "flypy.schema.yaml").writeText(
                """
                schema:
                  schema_id: flypy
                  name: 小鹤音形
                  version: "10.26"
                engine:
                  processors:
                    - speller
                    - selector
                    - navigator
                    - express_editor
                  segmentors:
                    - abc_segmentor
                  translators:
                    - table_translator
                    - table_translator@custom_phraseQMZ
                speller:
                  alphabet: "abcdefghijklmnopqrstuvwxyz'"
                  initials: "abcdefghijklmnopqrstuvwxyz"
                  max_code_length: 4
                translator:
                  dictionary: flypy
                  enable_charset_filter: false
                  enable_sentence: false
                  enable_completion: true
                  enable_user_dict: false
                custom_phraseQMZ:
                  dictionary: ""
                  user_dict: flypy_full
                  db_class: stabledb
                  enable_sentence: false
                  enable_completion: false
                  initial_quality: -1
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            File(sharedDir, "flypy.dict.yaml").writeText(
                """
                ---
                name: flypy
                version: "1.0"
                sort: original
                ...
                小鹤	xnhe
                你	n
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            File(sharedDir, "flypy_full.txt").writeText(
                """
                # Rime table
                # coding: utf-8
                #@/db_name	flypy_full
                #@/db_type	stabledb
                鹤全	hepn
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )

            val dm = RimeDataManager(sharedDir, userDir, bridge)
            val initialState = dm.reloadActiveEnhancedSchemaSync("flypy")
            assertTrue("Initial deploy must succeed, got $initialState", initialState is RimeDeploymentState.Ready)

            // Both main dict and flypy_full decode before oqm is disabled
            assertTrue(bridge.processKeyText("xnhe").candidates.any { it.text == "小鹤" })
            assertTrue(bridge.processKeyText("hepn").candidates.any { it.text == "鹤全" })

            // Disable oqm (`flypy_full`) and reload
            val mgr = com.typefree.core.ime.importer.SubDictToggleManager(sharedDir, userDir)
            assertFalse(mgr.toggleFullCodeDict("flypy"))
            val disabledState = dm.reloadActiveEnhancedSchemaSync("flypy")
            assertTrue("Reload after disabling oqm must succeed, got $disabledState", disabledState is RimeDeploymentState.Ready)

            // Main codetable must still decode normally (never empty-code!) while flypy_full is muted
            val mainAfterDisable = bridge.processKeyText("xnhe").candidates.map { it.text }
            assertTrue("Main codetable broke after disabling oqm: $mainAfterDisable", "小鹤" in mainAfterDisable)
            val fullAfterDisable = bridge.processKeyText("hepn").candidates.map { it.text }
            assertFalse("flypy_full entry should be muted when oqm is disabled: $fullAfterDisable", "鹤全" in fullAfterDisable)

            // Re-enable oqm (`flypy_full`) and reload
            assertTrue(mgr.toggleFullCodeDict("flypy"))
            val reenabledState = dm.reloadActiveEnhancedSchemaSync("flypy")
            assertTrue("Reload after re-enabling oqm must succeed, got $reenabledState", reenabledState is RimeDeploymentState.Ready)
            assertTrue(bridge.processKeyText("xnhe").candidates.any { it.text == "小鹤" })
            assertTrue(bridge.processKeyText("hepn").candidates.any { it.text == "鹤全" })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `inputSchemeLabel reflects selected double pinyin layout such as NATURAL instead of hardcoding Flypy`() {
        assertEquals(
            "自然码（整句）",
            com.typefree.ime.i18n.AppStrings.inputSchemeLabel(
                InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                com.typefree.ime.i18n.AppLang.ZH_CN,
                com.typefree.ime.data.DoublePinyinLayout.NATURAL
            )
        )
        assertEquals(
            "微软双拼（整句）",
            com.typefree.ime.i18n.AppStrings.inputSchemeLabel(
                InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                com.typefree.ime.i18n.AppLang.ZH_CN,
                com.typefree.ime.data.DoublePinyinLayout.MSPY
            )
        )
        assertEquals(
            "Double Pinyin (Ziranma)",
            com.typefree.ime.i18n.AppStrings.inputSchemeLabel(
                InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                com.typefree.ime.i18n.AppLang.EN,
                com.typefree.ime.data.DoublePinyinLayout.NATURAL
            )
        )
    }

    @Test
    fun `Real native librime suppresses enable_completion flood on converted flypy for h, an, anf while preserving okhg`() {
        val bridge = RimeBridge()
        if (!bridge.isNativeLoaded) return

        val tempRoot = Files.createTempDirectory("native_flypy_completion_suppress_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            resolveMainRimeAssetsDir()?.copyRecursively(sharedDir, overwrite = true)

            // Third-party / Sogou-converted flypy schema with `enable_completion: true`
            val convertedSchemaYaml = """
                schema:
                  schema_id: flypy
                  name: 小鹤音形
                  version: "10.9.converted"
                engine:
                  processors:
                    - ascii_composer
                    - speller
                    - selector
                    - navigator
                    - express_editor
                  segmentors:
                    - ascii_segmentor
                    - abc_segmentor
                    - fallback_segmentor
                  translators:
                    - table_translator
                speller:
                  alphabet: "abcdefghijklmnopqrstuvwxyz"
                  max_code_length: 4
                  auto_select: true
                translator:
                  dictionary: flypy
                  enable_charset_filter: false
                  enable_sentence: false
                  enable_completion: true
                  enable_user_dict: false
            """.trimIndent() + "\n"

            val convertedDictYaml = buildString {
                appendLine("---")
                appendLine("name: flypy")
                appendLine("version: \"1.0\"")
                appendLine("sort: original")
                appendLine("use_preset_vocabulary: false")
                appendLine("...")
                appendLine("和\th")
                appendLine("化\th")
                appendLine("哈\tha")
                appendLine("何必\thb")
                for (ch in 'c'..'z') {
                    appendLine("鹤补$ch\th$ch")
                }
                appendLine("安\tan")
                appendLine("按\tanf")
                appendLine("按\tanfn")
                appendLine("安抚\tanfu")
                for (ch in 'a'..'z') {
                    if (ch != 'f') appendLine("安补$ch\tan$ch")
                }
                // Populate >=25% two-brief multi-char phrase slots matching real Xiaohe YinXing (~41%)
                for (c0 in 'b'..'g') {
                    for (c1 in 'a'..'z') {
                        appendLine("双词$c0$c1\t$c0$c1")
                    }
                }
                appendLine("丁\tokhguu")
            }

            val zipBytes = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos, StandardCharsets.UTF_8).use { zos ->
                    zos.putNextEntry(ZipEntry("flypy.schema.yaml"))
                    zos.write(convertedSchemaYaml.toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("flypy.dict.yaml"))
                    zos.write(convertedDictYaml.toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                }
                baos.toByteArray()
            }

            val dm = RimeDataManager(sharedDir, userDir, bridge)
            val imported = dm.importEnhancedSchemaPackageSync(ByteArrayInputStream(zipBytes))
            assertEquals("flypy", imported.schemaId)
            assertEquals(SchemaArchetype.FIXED_YINXING, dm.activeSchemaProfile.archetype)

            val engine = CodetableEnhancedInputEngine(
                rimeClient = bridge,
                initialProfile = dm.activeSchemaProfile,
                symbolTrie = dm.activeSymbolTrie,
                briefIndex = dm.activeBriefIndex,
                reverseLookupMap = dm.activeReverseLookupMap,
                schemaDir = sharedDir
            )

            // 1) `h` -> strictly `[和, 化]` and `hasMore == false` despite >24 `~` completions in native librime
            engine.onKey(KeyInput.CharKey('h'))
            assertEquals(listOf("和", "化"), engine.state.value.candidates.map { it.text })
            assertFalse("hasMore must be false for `h`", engine.state.value.hasMore)
            engine.clear()

            // 2) `an` -> strictly `[安]` and `hasMore == false`
            engine.onKey(KeyInput.CharKey('a'))
            engine.onKey(KeyInput.CharKey('n'))
            assertEquals(listOf("安"), engine.state.value.candidates.map { it.text })
            assertFalse("hasMore must be false for `an`", engine.state.value.hasMore)
            engine.clear()

            // 3) `anf` -> strictly `[按]` and `hasMore == false`
            for (ch in "anf") engine.onKey(KeyInput.CharKey(ch))
            assertEquals(listOf("按"), engine.state.value.candidates.map { it.text })
            assertFalse("hasMore must be false for `anf`", engine.state.value.hasMore)
            engine.clear()

            // 4) `okhg` -> extended >4-code prefix still surfaces `丁` (`~uu`)
            for (ch in "okhg") engine.onKey(KeyInput.CharKey(ch))
            val okhgCands = engine.state.value.candidates
            assertTrue("Expected `丁` for `okhg`, got $okhgCands", okhgCands.any { it.text == "丁" && it.codeHint.contains("~uu") })
            engine.clear()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `android codetable add-word $cmd auto-routes to direct_commands and commits multiline poem with spaces`() {
        val tempRoot = Files.createTempDirectory("tf_android_cmd_poem_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            val bridge = FakeHostRimeClient()
            val dm = RimeDataManager(sharedDir, userDir, bridge)

            val rawCmd = "\$cmd(\u3000\u3000\u3000静夜思·李白\\r\\n床前明月光，疑是地上霜。\\r\\n举头望明月，低头思故乡。\\r\\n,『静夜思』)\tjysi"
            val parsed = dm.tryUpsertDirectCommandFromPhraseInput(rawCmd, "", schemaId = "flypy")
                as com.typefree.core.ime.enhancer.DdcmdParseResult.Accepted
            assertEquals("jysi", parsed.command.code)
            assertEquals("『静夜思』", parsed.command.label)

            val engine = CodetableEnhancedInputEngine(
                rimeClient = bridge,
                initialProfile = SchemaProfile.defaultXiaoheFlypy(),
                schemaDir = sharedDir,
                userDir = userDir
            )
            // 1. Typing `jysi` surfaces `『静夜思』` and Space commits full multiline poem with leading `\u3000`
            for (ch in "jysi") engine.onKey(KeyInput.CharKey(ch))
            assertEquals("『静夜思』", engine.state.value.candidates.firstOrNull()?.displayText)
            val commitRes = engine.onKey(KeyInput.Space) as EngineResult.Commit
            assertEquals(
                "\u3000\u3000\u3000静夜思·李白\n床前明月光，疑是地上霜。\n举头望明月，低头思故乡。\n",
                commitRes.text
            )

            // 2. Unified semicolon overlay: `;` -> #1 `：`, #2 `；`; `;` + Space -> `：`, `;;` -> `；`
            engine.onKey(KeyInput.CharKey(';'))
            assertEquals("：", engine.state.value.candidates.firstOrNull()?.text)
            assertEquals("；", engine.state.value.candidates.getOrNull(1)?.text)
            val spaceColon = engine.onKey(KeyInput.Space) as EngineResult.Commit
            assertEquals("：", spaceColon.text)

            engine.onKey(KeyInput.CharKey(';'))
            val doubleSemi = engine.onKey(KeyInput.CharKey(';')) as EngineResult.Commit
            assertEquals("；", doubleSemi.text)

            // 3. Pinyin RimeInputEngine shares the same `;` primary `：` / `;;` secondary `；` ordering
            val rimeEngine = RimeInputEngine(
                rimeBridge = bridge,
                initialScheme = InputScheme.RIME_PINYIN
            )
            rimeEngine.onKey(KeyInput.CharKey(';'))
            assertEquals("：", rimeEngine.state.value.candidates.firstOrNull()?.text)
            assertEquals("；", rimeEngine.state.value.candidates.getOrNull(1)?.text)
            val rimeDoubleSemi = rimeEngine.onKey(KeyInput.CharKey(';')) as EngineResult.Commit
            assertEquals("；", rimeDoubleSemi.text)

            rimeEngine.onKey(KeyInput.CharKey(';'))
            val rimeSpaceColon = rimeEngine.onKey(KeyInput.Space) as EngineResult.Commit
            assertEquals("：", rimeSpaceColon.text)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `AndroidCommitExecutor reentrant recordExternalCommit does not double recentCommittedContext on split commits for 4-code autoCommit dual lookup`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tempRoot = java.nio.file.Files.createTempDirectory("tf_android_dual_reentrant_").toFile()
        try {
            val sharedDir = java.io.File(tempRoot, "shared").apply { mkdirs() }
            val userDir = java.io.File(tempRoot, "user").apply { mkdirs() }
            val mockIc = MockBufferInputConnection()
            val host = TestImeHost(
                scope,
                mockIc,
                AppSettings(inputScheme = InputScheme.RIME_CUSTOM, useSurroundingContext = true)
            )
            val fakeBridge = FakeHostRimeClient().apply {
                schemaTables = mapOf(
                    "flypy" to mapOf(
                        "wu" to listOf("无"),
                        "ke" to listOf("可"),
                        "hzfw" to listOf("胡作非为")
                    )
                )
                autoCommit4CodeMap = mapOf("hzfw" to "胡作非为")
                selectSchema("flypy")
            }
            val dm = RimeDataManager(sharedDir, userDir, fakeBridge)
            val report = dm.importPangMixedDictSync(
                rawText = "无可#厚非#hzfw#1#0",
                schemaId = "flypy",
                overwriteContextRules = true
            )
            assertTrue(report.ok)

            lateinit var controller: TypingController
            val executor = AndroidCommitExecutor(
                connectionProvider = { mockIc },
                onTextCommitted = { text, _ ->
                    // Mirrors TypeFreeInputMethodService.onEnhancedEngineCommitted
                    controller.recordExternalCommit(text)
                    host.syncEditorTextFromMock()
                }
            )
            val enhanced = CodetableEnhancedInputEngine(
                rimeClient = fakeBridge,
                initialProfile = SchemaProfile.defaultXiaoheFlypy(),
                symbolTrie = SymbolTrie.defaultXiaohe(),
                schemaDir = sharedDir,
                userDir = userDir,
                commitExecutor = executor
            )
            controller = TypingController(
                host = host,
                predictionStore = PredictionStore.inMemory(),
                staticPredictor = StaticPredictor(),
                settingsOverride = { host.currentSettings }
            ).apply {
                isRimeReady = true
                enhancedSchemePredicate = { it == InputScheme.FLYPY_TABLE || it == InputScheme.RIME_CUSTOM }
                codetableEnhancedEngine = enhanced
            }

            // Type "无" (`wu` + Space) then "可" (`ke` + Space) separately
            controller.commitQwertyChar("w")
            controller.commitQwertyChar("u")
            controller.insertSpace()
            assertEquals("无", mockIc.buffer.toString())
            assertEquals("无", enhanced.coordinator.recentCommittedContext)

            controller.commitQwertyChar("k")
            controller.commitQwertyChar("e")
            controller.insertSpace()
            assertEquals("无可", mockIc.buffer.toString())
            assertEquals("无可", enhanced.coordinator.recentCommittedContext)

            // Immediately type `hzfw` (< 1.2s): context trigger "厚非" must override 4-code autoCommit "胡作非为"
            for (c in listOf("h", "z", "f", "w")) controller.commitQwertyChar(c)
            assertEquals("无可", mockIc.buffer.toString())
            assertEquals(listOf("厚非", "胡作非为"), host.stateFlow.value.flypyCandidates.map { it.text })
            controller.insertSpace()
            assertEquals("无可厚非", mockIc.buffer.toString())

            // Single-char mode filters out 4-char Rime word "胡作非为", leaving "厚非" as the unique 4-code match -> auto-commits immediately on 'w'!
            mockIc.buffer.clear()
            mockIc.selectionStart = 0
            mockIc.selectionEnd = 0
            enhanced.coordinator.onFocusChanged()
            enhanced.setSingleCharModeEnabled(true)
            for (c in listOf("w", "u")) controller.commitQwertyChar(c)
            controller.insertSpace()
            for (c in listOf("k", "e")) controller.commitQwertyChar(c)
            controller.insertSpace()
            for (c in listOf("h", "z", "f", "w")) controller.commitQwertyChar(c)
            assertEquals("无可厚非", mockIc.buffer.toString())
        } finally {
            scope.cancel()
            tempRoot.deleteRecursively()
        }
    }
}
