package com.typefree.ime.ime

import android.view.inputmethod.InputConnection
import com.typefree.core.ime.coordinator.DirectCommandType
import com.typefree.core.ime.profile.SchemaProfile
import com.typefree.ime.data.AppRepository
import com.typefree.ime.data.AppSettings
import com.typefree.ime.data.HistoryRetention
import com.typefree.ime.data.InputScheme
import com.typefree.ime.data.SnippetEntry
import com.typefree.ime.ime.candidates.CandidatePaginationGuard
import com.typefree.ime.ime.engine.CandidateMerger
import com.typefree.ime.ime.engine.CodetableEnhancedInputEngine
import com.typefree.ime.ime.engine.EngineResult
import com.typefree.ime.ime.engine.KeyInput
import com.typefree.ime.ime.engine.RimeDataManager
import com.typefree.ime.ime.engine.RimeDeploymentState
import com.typefree.ime.ime.engine.RimeInputEngine
import com.typefree.ime.ime.engine.T9PinyinHelper
import com.typefree.ime.network.AiPipelineEngine
import com.typefree.ime.ui.screens.OnboardingPinyinDictFlowHelper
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest

class CandidatePaginationAndBigCharset41448Test {

    private class StubImeHostCallbacks(
        override val scope: CoroutineScope,
        initialSettings: AppSettings = AppSettings(inputScheme = InputScheme.RIME_PINYIN)
    ) : ImeHostCallbacks {
        override val repository: AppRepository
            get() = throw UnsupportedOperationException("Uses settingsOverride")
        override val aiEngine: AiPipelineEngine = AiPipelineEngine()
        override val stateFlow = MutableStateFlow(
            ImeUiState(
                tabMode = KeyboardTabMode.QWERTY,
                isFlypyChineseMode = true,
                activeInputScheme = initialSettings.inputScheme
            )
        )
        var currentSettings: AppSettings = initialSettings
        val buffer = StringBuilder()

        override fun currentInputConnection(): InputConnection? = null
        override fun performKeyFeedback(strong: Boolean) {}
        override fun performHaptic(strong: Boolean) {}
        override fun showQuickActionToast(message: String) {}
        override fun commitDirectText(
            text: String,
            recordUndo: Boolean,
            markManualEdit: Boolean,
            playFeedback: Boolean
        ) {
            buffer.append(text)
            stateFlow.update { it.copy(currentEditorText = buffer.toString()) }
        }
        override fun pushUndoSnapshot(snapshot: UndoSnapshot?) {}
        override fun peekTopUndoSnapshot(): UndoSnapshot? = null
        override fun replaceTopUndoInsertedLength(prevInsertedLength: Int, newInsertedLength: Int) {}
        override fun recordManualEditTouch() {}
        override fun tryAutoLearnFromRecentEdit() {}
        override fun onDictationCommittedForAutoLearn(fullBufferAfterCommit: String) {}
        override fun clearAutoLearnBaseline() {}
        override fun readSelectedTextSafely(): String = ""
        override fun readSurroundingBeforeCursor(maxChars: Int): String = buffer.toString().takeLast(maxChars)
        override fun readFullEditorTextSafely(): String = buffer.toString()
        override fun readSystemClipboardText(): String = ""
        override fun syncSystemClipboardIfNeeded(allowFreshBanner: Boolean) {}
        override fun archiveWavForHistory(wavFile: File, retention: HistoryRetention): File = wavFile
        override fun getLastRecordingWavFile(): File = File("dummy.wav")
        override fun hasRetryWavFile(): Boolean = false
    }

    private class LargePoolFakeRimeClient(
        private val poolSize: Int = 1500
    ) : RimeSessionClient {
        override var activeSchemaId: String = "rime_ice"
        override var pageSize: Int = RimeInputEngine.DEFAULT_PAGE_SIZE
        override val isNativeLoaded: Boolean = false
        override var isDeployed: Boolean = true
        override var wordCount: Int = poolSize

        private val rawBuf = StringBuilder()
        var deployCount: Int = 0
            private set

        private fun candidateLabelAt(index: Int): String {
            return if (index == 64) "祎" else "字${index + 1}"
        }

        override fun initialize(sharedDir: String, userDir: String): Boolean = true

        override fun deploy(schemaId: String): Boolean {
            if (schemaId.isNotBlank()) activeSchemaId = schemaId
            isDeployed = true
            deployCount++
            return true
        }

        override fun selectSchema(schemaId: String): Boolean {
            activeSchemaId = schemaId
            rawBuf.clear()
            return true
        }

        override fun processKey(keyCode: Int, mask: Int): Boolean {
            if (keyCode == RimeBridge.XK_BackSpace) {
                if (rawBuf.isNotEmpty()) {
                    rawBuf.deleteCharAt(rawBuf.length - 1)
                    return true
                }
                return false
            }
            val ch = keyCode.toChar()
            if (ch in 'a'..'z' || ch in '2'..'9' || ch == '\'') {
                rawBuf.append(ch)
                return true
            }
            return false
        }

        override fun processKeyText(keys: String): RimeContextSnapshot {
            rawBuf.clear().append(keys)
            return getContext(pageSize)
        }

        override fun getContext(maxCandidates: Int): RimeContextSnapshot {
            val raw = rawBuf.toString()
            if (raw.isEmpty()) return RimeContextSnapshot()
            val limit = maxCandidates.coerceAtLeast(1)
            val takeCount = minOf(poolSize, limit)
            val list = List(takeCount) { idx -> RimeCandidate(candidateLabelAt(idx)) }
            return RimeContextSnapshot(
                preedit = raw,
                rawInput = raw,
                candidates = list,
                hasMore = poolSize > limit
            )
        }

        override fun selectCandidate(index: Int): String? {
            if (rawBuf.isEmpty() || index !in 0 until poolSize) return null
            val picked = candidateLabelAt(index)
            rawBuf.clear()
            return picked
        }

        override fun commitComposition(): String? = selectCandidate(0)
        override fun getCommit(): String? = null
        override fun clearComposition() {
            rawBuf.clear()
        }

        override fun setOption(option: String, value: Boolean) {}
        override fun getOption(option: String): Boolean = false
        override fun syncUserData(): Boolean = true
        override fun getVersion(): String = "1.17.0-pagination-test"
    }

    @Test
    fun `RimeInputEngine steps from 24 to 80 to 160 up to 1200 cap and resets to 24 on clear commit and backspace`() {
        val fakeBridge = LargePoolFakeRimeClient(poolSize = 1500)
        val engine = RimeInputEngine(rimeBridge = fakeBridge, initialScheme = InputScheme.RIME_PINYIN)

        // 1. Default unexpanded page stays at 24
        engine.onKey(KeyInput.CharKey('y'))
        engine.onKey(KeyInput.CharKey('i'))
        assertEquals(24, engine.state.value.candidates.size)
        assertEquals(24, fakeBridge.pageSize)
        assertTrue(engine.state.value.hasMore)

        // 2. Expanded sheet first fetch pulls 80 -> 65th candidate "祎" (index 64) is visible immediately
        engine.requestMoreCandidates(RimeInputEngine.INITIAL_EXPANDED_CANDIDATES)
        assertEquals(80, engine.state.value.candidates.size)
        assertEquals("祎", engine.state.value.candidates[64].text)
        assertTrue(engine.state.value.hasMore)

        // 3. Repeated no-arg requestMoreCandidates() steps +80 cleanly all the way to 1200
        var expected = 80
        while (expected < RimeInputEngine.MAX_CANDIDATE_FETCH_LIMIT) {
            engine.requestMoreCandidates()
            expected = (expected + RimeInputEngine.CANDIDATE_LOAD_STEP)
                .coerceAtMost(RimeInputEngine.MAX_CANDIDATE_FETCH_LIMIT)
            assertEquals(expected, engine.state.value.candidates.size)
            assertEquals(expected, fakeBridge.pageSize)
            if (expected < RimeInputEngine.MAX_CANDIDATE_FETCH_LIMIT) {
                assertTrue("Expected hasMore=true at $expected", engine.state.value.hasMore)
            } else {
                assertFalse(
                    "hasMore must become false once MAX_CANDIDATE_FETCH_LIMIT (1200) is reached",
                    engine.state.value.hasMore
                )
            }
        }
        assertEquals(1200, engine.state.value.candidates.size)
        assertFalse(engine.state.value.hasMore)

        // Calling again at cap stays at 1200 with hasMore=false
        engine.requestMoreCandidates()
        assertEquals(1200, engine.state.value.candidates.size)
        assertFalse(engine.state.value.hasMore)

        // 4. Selecting index 64 commits "祎" and resets pageSize back to 24
        val commitRes = engine.select(64)
        assertTrue(commitRes is EngineResult.Commit)
        assertEquals("祎", (commitRes as EngineResult.Commit).text)
        assertEquals(24, fakeBridge.pageSize)

        // Next code starts fresh at 24
        engine.onKey(KeyInput.CharKey('y'))
        engine.onKey(KeyInput.CharKey('i'))
        assertEquals(24, engine.state.value.candidates.size)

        // 5. Backspace to empty resets back to 24
        engine.requestMoreCandidates(RimeInputEngine.INITIAL_EXPANDED_CANDIDATES)
        assertEquals(80, engine.state.value.candidates.size)
        engine.onKey(KeyInput.Backspace())
        engine.onKey(KeyInput.Backspace())
        assertFalse(engine.state.value.isComposing)
        assertEquals(24, fakeBridge.pageSize)

        // 6. clear() resets back to 24
        engine.onKey(KeyInput.CharKey('y'))
        engine.requestMoreCandidates() // 24 + 80 = 104
        assertEquals(104, engine.state.value.candidates.size)
        engine.clear()
        assertEquals(24, fakeBridge.pageSize)
    }

    @Test
    fun `RimeInputEngine exhausts smaller dictionary cleanly and caps T9 mode at 1200`() {
        val smallPool = LargePoolFakeRimeClient(poolSize = 130)
        val engine = RimeInputEngine(rimeBridge = smallPool, initialScheme = InputScheme.RIME_PINYIN)
        engine.onKey(KeyInput.CharKey('y'))
        engine.onKey(KeyInput.CharKey('i'))
        assertEquals(24, engine.state.value.candidates.size)
        assertTrue(engine.state.value.hasMore)

        engine.requestMoreCandidates(RimeInputEngine.INITIAL_EXPANDED_CANDIDATES)
        assertEquals(80, engine.state.value.candidates.size)
        assertTrue(engine.state.value.hasMore)

        engine.requestMoreCandidates()
        assertEquals(130, engine.state.value.candidates.size)
        assertFalse("hasMore must turn false once Rime dictionary is exhausted", engine.state.value.hasMore)

        // T9 mode ("94") also caps hasMore at 1200
        val t9Pool = LargePoolFakeRimeClient(poolSize = 1400)
        val t9Engine = RimeInputEngine(rimeBridge = t9Pool, initialScheme = InputScheme.RIME_T9_PINYIN)
        t9Engine.onKey(KeyInput.CharKey('9'))
        t9Engine.onKey(KeyInput.CharKey('4'))
        assertEquals(24, t9Engine.state.value.candidates.size)
        assertTrue(t9Engine.state.value.hasMore)
        t9Engine.requestMoreCandidates(1200)
        assertEquals(1200, t9Engine.state.value.candidates.size)
        assertFalse("T9 hasMore must turn false at 1200 cap", t9Engine.state.value.hasMore)
    }

    @Test
    fun `CodetableEnhancedInputEngine steps from 24 to 80 to 160 up to 1200 and resets on commit or backspace`() {
        val fakeClient = LargePoolFakeRimeClient(poolSize = 1500)
        val engine = CodetableEnhancedInputEngine(
            rimeClient = fakeClient,
            initialProfile = SchemaProfile.defaultSentencePinyin()
        )

        engine.onKey(KeyInput.CharKey('y'))
        engine.onKey(KeyInput.CharKey('i'))
        assertEquals(24, engine.state.value.candidates.size)
        assertTrue(engine.state.value.hasMore)

        engine.requestMoreCandidates(RimeInputEngine.INITIAL_EXPANDED_CANDIDATES)
        assertEquals(80, engine.state.value.candidates.size)
        assertEquals("祎", engine.state.value.candidates[64].text)
        assertTrue(engine.state.value.hasMore)

        var expected = 80
        while (expected < RimeInputEngine.MAX_CANDIDATE_FETCH_LIMIT) {
            engine.requestMoreCandidates()
            expected = (expected + RimeInputEngine.CANDIDATE_LOAD_STEP)
                .coerceAtMost(RimeInputEngine.MAX_CANDIDATE_FETCH_LIMIT)
            assertEquals(expected, engine.state.value.candidates.size)
            assertEquals(expected, fakeClient.pageSize)
        }
        assertEquals(1200, engine.state.value.candidates.size)
        assertFalse(
            "CodetableEnhancedInputEngine hasMore must be false at 1200 cap",
            engine.state.value.hasMore
        )

        // Commit 65th candidate ("祎") resets maxCandidates back to 24
        val res = engine.select(64)
        assertTrue(res is EngineResult.Commit)
        assertEquals("祎", (res as EngineResult.Commit).text)
        assertEquals(24, fakeClient.pageSize)

        // Typing again starts at 24
        engine.onKey(KeyInput.CharKey('y'))
        engine.onKey(KeyInput.CharKey('i'))
        assertEquals(24, engine.state.value.candidates.size)

        // Backspacing to empty resets back to 24
        engine.requestMoreCandidates(80)
        assertEquals(80, engine.state.value.candidates.size)
        engine.onKey(KeyInput.Backspace())
        engine.onKey(KeyInput.Backspace())
        assertFalse(engine.state.value.isComposing)
        assertEquals(24, fakeClient.pageSize)
    }

    @Test
    fun `TypingController toggleFlypyCandidateSheet pulls 80 on expand and requestMoreCandidates steps by 80`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val host = StubImeHostCallbacks(
                scope = scope,
                initialSettings = AppSettings(inputScheme = InputScheme.RIME_PINYIN)
            )
            val controller = TypingController(
                host = host,
                settingsOverride = { host.currentSettings }
            )
            val fakeBridge = LargePoolFakeRimeClient(poolSize = 300)
            controller.rimeInputEngine = RimeInputEngine(
                rimeBridge = fakeBridge,
                initialScheme = InputScheme.RIME_PINYIN
            )
            controller.isRimeReady = true

            controller.commitQwertyChar("y")
            controller.commitQwertyChar("i")
            assertEquals(24, host.stateFlow.value.flypyCandidates.size)
            assertTrue(host.stateFlow.value.hasMoreCandidates)

            controller.toggleFlypyCandidateSheet()
            assertTrue(host.stateFlow.value.isFlypyCandidateSheetExpanded)
            assertEquals(80, host.stateFlow.value.flypyCandidates.size)
            assertEquals("祎", host.stateFlow.value.flypyCandidates[64].text)

            // Default no-arg requestMoreCandidates() steps 80 -> 160 -> 240 -> 300 (exhausted)
            controller.requestMoreCandidates()
            assertEquals(160, host.stateFlow.value.flypyCandidates.size)
            assertTrue(host.stateFlow.value.hasMoreCandidates)

            controller.requestMoreCandidates()
            assertEquals(240, host.stateFlow.value.flypyCandidates.size)
            assertTrue(host.stateFlow.value.hasMoreCandidates)

            controller.requestMoreCandidates()
            assertEquals(300, host.stateFlow.value.flypyCandidates.size)
            assertFalse(host.stateFlow.value.hasMoreCandidates)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `CandidatePaginationGuard prevents multi-frame burst fetches supports tablet maxValue zero and resets on shrink`() {
        // 1. Unmeasured Int.MAX_VALUE never triggers
        assertFalse(CandidatePaginationGuard.isGridNearBottom(0, Int.MAX_VALUE))
        assertFalse(CandidatePaginationGuard.isStripNearEnd(0, Int.MAX_VALUE))

        // 2. Phone grid: scrolls to bottom at 80, marks requested, refuses duplicate at 80, stops when layout grows maxValue
        var state = CandidatePaginationGuard.onCodeOrSessionReset()
        assertFalse(CandidatePaginationGuard.isGridNearBottom(scrollValue = 0, scrollMaxValue = 420))
        assertTrue(CandidatePaginationGuard.isGridNearBottom(scrollValue = 340, scrollMaxValue = 420))
        assertTrue(
            CandidatePaginationGuard.shouldRequestMore(
                state = state,
                currentCandidateCount = 80,
                hasMoreCandidates = true,
                isNearEnd = true
            )
        )
        state = CandidatePaginationGuard.markRequested(state, 80)

        // Same count before recomposition/layout finishes -> blocked!
        assertFalse(
            CandidatePaginationGuard.shouldRequestMore(
                state = state,
                currentCandidateCount = 80,
                hasMoreCandidates = true,
                isNearEnd = true
            )
        )

        // After withFrameNanos layout settles on phone, count is 160 and maxValue grew to 960 -> not near bottom -> stops at 160!
        state = CandidatePaginationGuard.syncCandidateCount(state, 160)
        val phoneStillNearBottom = CandidatePaginationGuard.isGridNearBottom(scrollValue = 340, scrollMaxValue = 960)
        assertFalse(phoneStillNearBottom)
        assertFalse(
            CandidatePaginationGuard.shouldRequestMore(
                state = state,
                currentCandidateCount = 160,
                hasMoreCandidates = true,
                isNearEnd = phoneStillNearBottom
            )
        )

        // User scrolls down to new bottom -> allowed (160 != 80)
        assertTrue(
            CandidatePaginationGuard.shouldRequestMore(
                state = state,
                currentCandidateCount = 160,
                hasMoreCandidates = true,
                isNearEnd = CandidatePaginationGuard.isGridNearBottom(scrollValue = 900, scrollMaxValue = 960)
            )
        )

        // 3. Tablet big screen (maxValue == 0): allows multi-batch fill across layout frames, stops when no growth or hasMore=false
        var tabletState = CandidatePaginationGuard.onCodeOrSessionReset()
        assertTrue(CandidatePaginationGuard.isGridNearBottom(scrollValue = 0, scrollMaxValue = 0))
        assertTrue(CandidatePaginationGuard.shouldRequestMore(tabletState, 80, hasMoreCandidates = true, isNearEnd = true))
        tabletState = CandidatePaginationGuard.markRequested(tabletState, 80)
        // If callback didn't grow list (count stuck at 80), guard prevents infinite loop!
        assertFalse(CandidatePaginationGuard.shouldRequestMore(tabletState, 80, hasMoreCandidates = true, isNearEnd = true))
        // After layout grows list to 160 while maxValue is still 0, allows next batch
        tabletState = CandidatePaginationGuard.syncCandidateCount(tabletState, 160)
        assertTrue(CandidatePaginationGuard.shouldRequestMore(tabletState, 160, hasMoreCandidates = true, isNearEnd = true))
        tabletState = CandidatePaginationGuard.markRequested(tabletState, 160)
        // Once hasMore becomes false, stops immediately
        tabletState = CandidatePaginationGuard.syncCandidateCount(tabletState, 240)
        assertFalse(CandidatePaginationGuard.shouldRequestMore(tabletState, 240, hasMoreCandidates = false, isNearEnd = true))

        // 4. List shrinks (e.g. code changed / backspaced): dedup token resets so count 80 can request again
        val shrunk = CandidatePaginationGuard.syncCandidateCount(state, 24)
        assertEquals(-1, shrunk.lastRequestedCandidateCount)
        assertTrue(CandidatePaginationGuard.shouldRequestMore(shrunk, 24, hasMoreCandidates = true, isNearEnd = true))

        // 5. Horizontal strip threshold & no auto-expand when maxValue == 0
        assertFalse(CandidatePaginationGuard.isStripNearEnd(scrollValue = 0, scrollMaxValue = 0))
        assertFalse(CandidatePaginationGuard.isStripNearEnd(scrollValue = 500, scrollMaxValue = 549))
        assertTrue(CandidatePaginationGuard.isStripNearEnd(scrollValue = 501, scrollMaxValue = 549))

        // 6. Source guard: CandidateStrips.kt removed `.take(38)` and uses `withFrameNanos` + `CandidatePaginationGuard`
        val root = resolveProjectRoot()
        val stripsSrc = File(root, "app/src/main/java/com/typefree/ime/ime/candidates/CandidateStrips.kt").readText()
        assertFalse("CandidateStrip must not hard-truncate candidates with .take(38)", stripsSrc.contains(".take(38)"))
        assertTrue(stripsSrc.contains("withFrameNanos"))
        assertTrue(stripsSrc.contains("CandidatePaginationGuard"))
        assertFalse(
            "Must NOT put candidates.size directly into LaunchedEffect key",
            stripsSrc.contains("LaunchedEffect(candidates.size")
        )
    }

    @Test
    fun `RimeDataManager keeps cn_dicts 41448 strictly last preserves other packs and matches macOS SHA256`() = runBlocking {
        // 1. Verify constants align 100% with macOS MacRimeLexiconDownloader.kt
        assertEquals("6810e8916d160498620a16fef2135956fecbd485", RimeDataManager.RIME_ICE_RELEASE_COMMIT)
        assertEquals(
            "https://raw.githubusercontent.com/iDvel/rime-ice/6810e8916d160498620a16fef2135956fecbd485/cn_dicts/41448.dict.yaml",
            RimeDataManager.RIME_ICE_BIG_CHARSET_41448_URL
        )
        assertEquals(
            "e95f1484842c52197c539afb6591d99d5df4f23e47d1a059d5e2e97d51ef61b9",
            RimeDataManager.RIME_ICE_BIG_CHARSET_41448_SHA256
        )
        val root = resolveProjectRoot()
        val macDownloaderFile = File(
            root,
            "macos/core-daemon/src/main/kotlin/com/typefree/macos/daemon/MacRimeLexiconDownloader.kt"
        )
        if (macDownloaderFile.isFile) {
            val macSrc = macDownloaderFile.readText()
            assertTrue(macSrc.contains(RimeDataManager.RIME_ICE_BIG_CHARSET_41448_SHA256))
            assertTrue(macSrc.contains(RimeDataManager.RIME_ICE_RELEASE_COMMIT))
        }

        // Mirror chain includes domestic direct, jsDelivr, gh-proxy, and GitHub raw origin last
        val chain41448 = RimeDataManager.resolveDownloadMirrorChain(RimeDataManager.RIME_ICE_BIG_CHARSET_41448_URL)
        assertEquals("https://typefree.xuezhao.space/downloads/rime/41448.dict.yaml", chain41448.first())
        assertTrue(chain41448.any { it.startsWith("https://fastly.jsdelivr.net/gh/iDvel/rime-ice@${RimeDataManager.RIME_ICE_RELEASE_COMMIT}/cn_dicts/41448.dict.yaml") })
        assertTrue(chain41448.any { it.startsWith("https://edgeone.gh-proxy.org/") })
        assertEquals(RimeDataManager.RIME_ICE_BIG_CHARSET_41448_URL, chain41448.last())

        // Wanxiang LTS grammar preset includes CNB domestic direct mirrors
        val wanxiangPreset = RimeDataManager.GRAMMAR_MODEL_PRESETS.first { it.id == "wanxiang-lts-zh-hans" }
        val wanxiangChain = RimeDataManager.resolveDownloadMirrorChain(wanxiangPreset.url, wanxiangPreset.mirrorUrls)
        assertTrue(wanxiangChain.first().startsWith("https://cnb.cool/"))
        assertEquals(wanxiangPreset.url, wanxiangChain.last())

        // 2. Test combined install ordering: 8105, base, ext, tencent, others, user_*, and 41448 STRICTLY LAST
        val tempRoot = Files.createTempDirectory("typefree_41448_test_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared")
            val userDir = File(tempRoot, "user")
            val fakeBridge = LargePoolFakeRimeClient(poolSize = 100)
            val dm = RimeDataManager(sharedDir = sharedDir, userDir = userDir, rimeBridge = fakeBridge)
            val cnDicts = File(sharedDir, "cn_dicts").apply { mkdirs() }

            File(cnDicts, "8105.dict.yaml").writeText("---\nname: 8105\n...\n一\tyi\t1000\n", StandardCharsets.UTF_8)
            File(cnDicts, "base.dict.yaml").writeText("---\nname: base\n...\n我们\two men\t1000\n", StandardCharsets.UTF_8)
            File(cnDicts, "ext.dict.yaml").writeText("---\nname: ext\n...\n扩展\tkuo zhan\t500\n", StandardCharsets.UTF_8)
            File(cnDicts, "others.dict.yaml").writeText("---\nname: others\n...\n补充\tbu chong\t200\n", StandardCharsets.UTF_8)
            File(cnDicts, "tencent.dict.yaml").writeText(
                "---\nname: tencent\n...\n" + "腾讯\tteng xun\t100\n".repeat(65_000),
                StandardCharsets.UTF_8
            )
            File(cnDicts, "user_custom.dict.yaml").writeText("---\nname: user_custom\n...\n自造词\tzi zao ci\t900\n", StandardCharsets.UTF_8)
            File(sharedDir, RimeDataManager.FULL_DICT_MARKER_FILENAME).writeText(RimeDataManager.RIME_ICE_BASE_DICT_SHA256)

            assertFalse(dm.hasBigCharset41448Dictionary())

            // Reject mismatched SHA-256 cleanly
            var shaRejected = false
            try {
                dm.installBigCharset41448FromStreamSync(
                    inputStream = ByteArrayInputStream("---\nname: 41448\n...\n𠀀\tyi\t1\n".toByteArray(StandardCharsets.UTF_8)),
                    expectedSha256 = "0000000000000000000000000000000000000000000000000000000000000000"
                )
            } catch (_: SecurityException) {
                shaRejected = true
            }
            assertTrue("Mismatched SHA-256 must throw SecurityException", shaRejected)
            assertFalse(dm.hasBigCharset41448Dictionary())

            // Install with matching SHA-256
            val sample41448 = "---\nname: 41448\nversion: \"test\"\n...\n𪚥\tzhe\t1\n祎\tyi\t2\n"
            val sampleBytes = sample41448.toByteArray(StandardCharsets.UTF_8)
            val sampleSha = MessageDigest.getInstance("SHA-256")
                .digest(sampleBytes)
                .joinToString("") { "%02x".format(it) }

            val installedState = dm.installBigCharset41448FromStreamSync(
                inputStream = ByteArrayInputStream(sampleBytes),
                expectedSha256 = sampleSha
            )
            assertTrue(installedState is RimeDeploymentState.Ready)
            assertTrue((installedState as RimeDeploymentState.Ready).hasBigCharset41448)
            assertTrue(dm.hasBigCharset41448Dictionary())
            assertTrue(dm.hasFullRimeIceDictionary())
            assertTrue(dm.hasTencentRimeIceDictionary())

            fun readImportTables(): List<String> {
                return File(sharedDir, "rime_ice.dict.yaml")
                    .readLines(StandardCharsets.UTF_8)
                    .map { it.trim() }
                    .filter { it.startsWith("- cn_dicts/") }
                    .map { it.removePrefix("- ") }
            }

            assertEquals(
                listOf(
                    "cn_dicts/8105",
                    "cn_dicts/base",
                    "cn_dicts/ext",
                    "cn_dicts/tencent",
                    "cn_dicts/others",
                    "cn_dicts/user_custom",
                    "cn_dicts/41448"
                ),
                readImportTables()
            )

            // Removing tencent preserves full_rime_ice and 41448 (with 41448 STILL strictly last)
            val afterRemoveTencent = dm.removeTencentRimeIceDictionary()
            assertTrue(afterRemoveTencent is RimeDeploymentState.Ready)
            assertFalse(dm.hasTencentRimeIceDictionary())
            assertTrue(dm.hasFullRimeIceDictionary())
            assertTrue(dm.hasBigCharset41448Dictionary())
            assertEquals(
                listOf(
                    "cn_dicts/8105",
                    "cn_dicts/base",
                    "cn_dicts/ext",
                    "cn_dicts/others",
                    "cn_dicts/user_custom",
                    "cn_dicts/41448"
                ),
                readImportTables()
            )

            // Re-add tencent & remove 41448 -> preserves full_rime_ice & tencent while dropping 41448
            File(cnDicts, "tencent.dict.yaml").writeText(
                "---\nname: tencent\n...\n" + "腾讯\tteng xun\t100\n".repeat(65_000),
                StandardCharsets.UTF_8
            )
            val afterRemove41448 = dm.removeBigCharset41448Dictionary()
            assertTrue(afterRemove41448 is RimeDeploymentState.Ready)
            assertFalse((afterRemove41448 as RimeDeploymentState.Ready).hasBigCharset41448)
            assertFalse(dm.hasBigCharset41448Dictionary())
            assertTrue(dm.hasFullRimeIceDictionary())
            assertTrue(dm.hasTencentRimeIceDictionary())
            assertEquals(
                listOf(
                    "cn_dicts/8105",
                    "cn_dicts/base",
                    "cn_dicts/ext",
                    "cn_dicts/tencent",
                    "cn_dicts/others",
                    "cn_dicts/user_custom"
                ),
                readImportTables()
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `OnboardingPinyinDictFlowHelper supports 41448 big charset and 3-way exclusive grammar including Wanxiang LTS`() {
        val helper = OnboardingPinyinDictFlowHelper

        // Verify pack constants & specs
        val spec41448 = helper.PACK_SPECS.first { it.id == helper.PACK_BIG_CHARSET_41448 }
        assertFalse(spec41448.isGrammarGroup)
        assertFalse(spec41448.defaultChecked)
        assertEquals(0.4, spec41448.sizeMb, 0.001)

        val specWanxiang = helper.PACK_SPECS.first { it.id == helper.PACK_GRAM_WANXIANG }
        assertTrue(specWanxiang.isGrammarGroup)
        assertFalse(specWanxiang.defaultChecked)
        assertEquals(366.0, specWanxiang.sizeMb, 0.001)

        // Default selection remains Full Rime-Ice (15.7) + BGC Lite Grammar (10.0) = 25.7 MB
        val defaults = helper.defaultSelectedIds()
        assertEquals(setOf(helper.PACK_RIME_ICE_FULL, helper.PACK_GRAM_BGC), defaults)
        assertEquals(25.7, helper.totalSelectedMb(defaults), 0.01)

        // Add Tencent + 41448 (multi-select additive)
        val withDicts = helper.togglePack(
            helper.togglePack(defaults, helper.PACK_TENCENT_VEC),
            helper.PACK_BIG_CHARSET_41448
        )
        assertTrue(helper.PACK_RIME_ICE_FULL in withDicts)
        assertTrue(helper.PACK_TENCENT_VEC in withDicts)
        assertTrue(helper.PACK_BIG_CHARSET_41448 in withDicts)
        assertTrue(helper.PACK_GRAM_BGC in withDicts)
        assertEquals(15.7 + 17.3 + 0.4 + 10.0, helper.totalSelectedMb(withDicts), 0.01)

        // Switch grammar BGC -> BGW -> Wanxiang LTS (3-way mutually exclusive, keeping all 3 dict packs)
        val withBgw = helper.togglePack(withDicts, helper.PACK_GRAM_BGW)
        assertFalse(helper.PACK_GRAM_BGC in withBgw)
        assertTrue(helper.PACK_GRAM_BGW in withBgw)
        assertFalse(helper.PACK_GRAM_WANXIANG in withBgw)

        val withWanxiang = helper.togglePack(withBgw, helper.PACK_GRAM_WANXIANG)
        assertFalse(helper.PACK_GRAM_BGC in withWanxiang)
        assertFalse(helper.PACK_GRAM_BGW in withWanxiang)
        assertTrue(helper.PACK_GRAM_WANXIANG in withWanxiang)
        assertTrue(helper.PACK_BIG_CHARSET_41448 in withWanxiang)
        assertEquals(15.7 + 17.3 + 0.4 + 366.0, helper.totalSelectedMb(withWanxiang), 0.01)

        val wanxiangPlan = helper.buildEnqueuePlan(withWanxiang)
        assertTrue(wanxiangPlan.hasAnyTask)
        assertTrue(wanxiangPlan.downloadFullRimeIce)
        assertTrue(wanxiangPlan.downloadTencentVec)
        assertTrue(wanxiangPlan.downloadBigCharset41448)
        assertEquals(helper.PACK_GRAM_WANXIANG, wanxiangPlan.grammarModelId)

        // Tapping selected Wanxiang again unchecks grammar completely (0 grammar models)
        val noGrammar = helper.togglePack(withWanxiang, helper.PACK_GRAM_WANXIANG)
        assertFalse(helper.PACK_GRAM_BGC in noGrammar)
        assertFalse(helper.PACK_GRAM_BGW in noGrammar)
        assertFalse(helper.PACK_GRAM_WANXIANG in noGrammar)
        val noGrammarPlan = helper.buildEnqueuePlan(noGrammar)
        assertNull(noGrammarPlan.grammarModelId)
        assertTrue(noGrammarPlan.downloadBigCharset41448)
        assertEquals(15.7 + 17.3 + 0.4, helper.totalSelectedMb(noGrammar), 0.01)

        // Selecting ONLY 41448 still produces hasAnyTask = true
        val only41448Plan = helper.buildEnqueuePlan(setOf(helper.PACK_BIG_CHARSET_41448))
        assertTrue(only41448Plan.hasAnyTask)
        assertFalse(only41448Plan.downloadFullRimeIce)
        assertFalse(only41448Plan.downloadTencentVec)
        assertTrue(only41448Plan.downloadBigCharset41448)
        assertNull(only41448Plan.grammarModelId)

        // Verify Android dictionary download screens wire 41448 & Onboarding wires Wanxiang LTS
        val root = resolveProjectRoot()
        val studioSrc = File(root, "app/src/main/java/com/typefree/ime/ui/screens/KeyboardStudioScreen.kt").readText()
        val onboardingSrc = File(root, "app/src/main/java/com/typefree/ime/ui/screens/OnboardingFlowScreen.kt").readText()

        assertTrue(studioSrc.contains("downloadBigCharset41448Dictionary"))
        assertTrue(studioSrc.contains("removeBigCharset41448Dictionary"))
        assertTrue(onboardingSrc.contains("PACK_BIG_CHARSET_41448"))
        assertTrue(onboardingSrc.contains("PACK_GRAM_WANXIANG"))
        assertTrue(onboardingSrc.contains("downloadBigCharset41448 = plan.downloadBigCharset41448"))
    }

    @Test
    fun `T9 long sentence preedit never falls back to raw digits and t9 schema disables completion with spelling_hints 64`() {
        // 1. Verify t9.schema.yaml updated to v1.2.0, spelling_hints: 64, completion disabled, per-reading span bucketing & cn_en_t9 enabled
        val root = resolveProjectRoot()
        val t9SchemaText = File(root, "app/src/main/assets/rime/t9.schema.yaml").readText(StandardCharsets.UTF_8)
        assertTrue(t9SchemaText.contains("version: \"1.2.0\""))
        assertTrue(t9SchemaText.contains("spelling_hints: 64"))
        assertTrue(t9SchemaText.contains("enable_completion: false"))
        assertTrue(t9SchemaText.contains("enable_word_completion: false"))
        assertTrue(t9SchemaText.contains("max_span_homophones: 8"))
        assertTrue(t9SchemaText.contains("table_translator@cn_en"))

        // 2. Verify T9PinyinHelper.formatT9Preedit decodes 9+ syllable T9 preedit cleanly even when comment is empty
        val spaced9Syllables = "944 98 926 9426 74264 548 9464 53 62"
        val decodedSpaced = T9PinyinHelper.formatT9Preedit(
            rimePreedit = spaced9Syllables,
            topCandidateComment = ""
        )
        assertFalse("Decoded preedit must NOT contain raw digits: $decodedSpaced", decodedSpaced.any { it in '2'..'9' })
        assertEquals(9, decodedSpaced.split(' ').filter { it.isNotBlank() }.size)
        assertTrue("First syllable of 944 must decode to zhi: $decodedSpaced", decodedSpaced.startsWith("zhi "))

        val compact28Digits = "9449892694267426454894645362"
        val decodedCompact = T9PinyinHelper.formatT9Preedit(
            rimePreedit = compact28Digits,
            topCandidateComment = ""
        )
        assertFalse("Compact 28-digit fallback must NOT contain raw digits: $decodedCompact", decodedCompact.any { it in '2'..'9' })
        assertTrue("Compact fallback must contain spaces separating syllables: $decodedCompact", decodedCompact.contains(' '))

        val withCommittedPrefix = T9PinyinHelper.formatT9Preedit(
            rimePreedit = "只需要9426 74264 548 9464 53 62",
            topCandidateComment = ""
        )
        assertTrue(withCommittedPrefix.startsWith("只需要 "))
        assertFalse(withCommittedPrefix.any { it in '2'..'9' })

        // 3. Verify RimeDataManager.syncGrammarPatches clamps t9 beam width (max_homophones=2, max_homographs=2, max_len<=3)
        //    while keeping rime_ice / double_pinyin_flypy at 7/7, and upgrades from 4.0.8-typo1 invalidating t9 cache cleanly
        val tempRoot = Files.createTempDirectory("typefree_t9_grammar_beam_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            val fakeBridge = LargePoolFakeRimeClient(poolSize = 100)
            val dm = RimeDataManager(sharedDir = sharedDir, userDir = userDir, rimeBridge = fakeBridge)

            // Simulate upgrade from 4.0.8-typo1 with existing 500k rime_ice.table.bin and stale t9.prism.bin
            File(sharedDir, RimeDataManager.BUILTIN_ASSETS_VERSION_FILENAME).writeText("4.0.8-typo1", StandardCharsets.UTF_8)
            File(sharedDir, "t9.schema.yaml").writeText("spelling_hints: 8\nenable_completion: true\n", StandardCharsets.UTF_8)
            val userBuild = File(userDir, "build").apply { mkdirs() }
            val tableBin = File(userBuild, "rime_ice.table.bin").apply { writeBytes(ByteArray(128) { 7 }) }
            val t9Prism = File(userBuild, "t9.prism.bin").apply { writeBytes(ByteArray(64) { 3 }) }
            val t9CompiledYaml = File(userBuild, "t9.schema.yaml").apply { writeText("old") }

            dm.deployDefaultSync(InputScheme.RIME_T9_PINYIN)
            assertTrue("500k rime_ice.table.bin must be preserved on 4.0.8-typo1 -> 4.0.9-t9perf1 upgrade", tableBin.exists())
            assertFalse("Stale t9.prism.bin must be invalidated for recompile", t9Prism.exists())
            assertFalse("Stale compiled t9.schema.yaml must be invalidated", t9CompiledYaml.exists())
            val refreshedT9 = File(sharedDir, "t9.schema.yaml").readText(StandardCharsets.UTF_8)
            assertTrue(refreshedT9.contains("spelling_hints: 64"))
            assertTrue(refreshedT9.contains("enable_completion: false"))

            // Test Wanxiang LTS grammar patch on t9 vs rime_ice
            File(sharedDir, "wanxiang-lts-zh-hans.gram").writeBytes(ByteArray(64) { 1 })
            dm.syncGrammarPatches("wanxiang-lts-zh-hans")
            val t9Custom = File(sharedDir, "t9.custom.yaml").readText(StandardCharsets.UTF_8)
            assertTrue(t9Custom.contains("collocation_max_length: 3"))
            assertTrue(t9Custom.contains("collocation_min_length: 2"))
            assertTrue(t9Custom.contains("translator/max_homophones: 2"))
            assertTrue(t9Custom.contains("translator/max_homographs: 2"))

            val fullCustom = File(sharedDir, "rime_ice.custom.yaml").readText(StandardCharsets.UTF_8)
            assertTrue(fullCustom.contains("collocation_max_length: 5"))
            assertTrue(fullCustom.contains("translator/max_homophones: 7"))
            assertTrue(fullCustom.contains("translator/max_homographs: 7"))

            // Test BGC compact grammar patch on t9 stays at collocation_max_length: 2
            File(sharedDir, "zh-hans-t-essay-bgc-compact.gram").writeBytes(ByteArray(64) { 1 })
            dm.syncGrammarPatches("zh-hans-t-essay-bgc-compact")
            val t9BgcCustom = File(sharedDir, "t9.custom.yaml").readText(StandardCharsets.UTF_8)
            assertTrue(t9BgcCustom.contains("collocation_max_length: 2"))
            assertTrue(t9BgcCustom.contains("collocation_min_length: 2"))
            assertTrue(t9BgcCustom.contains("translator/max_homophones: 2"))
            assertTrue(t9BgcCustom.contains("translator/max_homographs: 2"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `T9 slash commands match rq 77 sj 75 nl 65 xq 97 ai 24 jc 52 fi 34 while preserving user snippet priority`() {
        val fakeBridge = LargePoolFakeRimeClient(poolSize = 40)
        val engine = RimeInputEngine(
            rimeBridge = fakeBridge,
            initialScheme = InputScheme.RIME_T9_PINYIN
        )
        val fixedNow = 1_765_612_800_000L // deterministic timestamp

        fun typeSlash(code: String) {
            engine.clear()
            for (ch in code) {
                engine.onKey(KeyInput.CharKey(ch, fixedNow))
            }
        }

        // 1. `/7` prefix without user snippets shows built-in hints (/rq, /sj) instead of empty
        typeSlash("/7")
        val prefix7 = engine.state.value.candidates
        assertTrue("Expected non-empty built-in hints for /7", prefix7.isNotEmpty())
        assertTrue(prefix7.any { it.codeHint.startsWith("/rq") })
        assertTrue(prefix7.any { it.codeHint.startsWith("/sj") })

        // 2. `/77` -> `/rq` date & lunar candidates (and mixed `/r7` also matches `/rq`)
        typeSlash("/77")
        val rqCands = engine.state.value.candidates
        assertTrue("Expected date candidates for /77, got $rqCands", rqCands.any { it.text.contains("年") && it.text.contains("月") })
        assertTrue("Expected ISO date candidate for /77, got $rqCands", rqCands.any { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it.text) })

        val mixedR7 = CandidateMerger.slashBuiltinCandidates("/r7", nowMillis = fixedNow)
        assertTrue(mixedR7.any { it.text.contains("年") && it.text.contains("月") })

        // 3. `/75` -> `/sj` time candidates
        typeSlash("/75")
        val sjCands = engine.state.value.candidates
        assertTrue("Expected time candidates for /75, got $sjCands", sjCands.any { it.text.contains(":") })

        // 4. `/65` -> `/nl` lunar candidates
        typeSlash("/65")
        val nlCands = engine.state.value.candidates
        assertTrue("Expected lunar candidates for /65, got $nlCands", nlCands.isNotEmpty())

        // 5. `/97` -> `/xq` weekday candidates
        typeSlash("/97")
        val xqCands = engine.state.value.candidates
        assertTrue("Expected weekday candidates for /97, got $xqCands", xqCands.any { it.text.startsWith("星期") })

        // 6. `/24` -> `/ai` Ask AI command
        typeSlash("/24")
        val aiCands = engine.state.value.candidates
        assertTrue("Expected OPEN_ASK_AI for /24, got $aiCands", aiCands.any { it.directCommand == DirectCommandType.OPEN_ASK_AI })
        val aiSelect = engine.select(0)
        assertEquals(EngineResult.Command(DirectCommandType.OPEN_ASK_AI), aiSelect)

        // 7. `/52` -> `/jc` Quick Add Word command
        typeSlash("/52")
        val jcCands = engine.state.value.candidates
        assertTrue("Expected OPEN_QUICK_ADD_WORD for /52, got $jcCands", jcCands.any { it.directCommand == DirectCommandType.OPEN_QUICK_ADD_WORD })
        val jcSelect = engine.select(0)
        assertEquals(EngineResult.Command(DirectCommandType.OPEN_QUICK_ADD_WORD), jcSelect)

        // 8. `/34` -> `/fi` reverse lookup when reverseLookupMap is provided
        val fiCands = CandidateMerger.slashBuiltinCandidates(
            rawCode = "/34",
            nowMillis = fixedNow,
            clipboardText = "好",
            reverseLookupMap = mapOf("好" to listOf("hc", "hcnz"))
        )
        assertTrue("Expected reverse lookup candidate for /34, got $fiCands", fiCands.isNotEmpty())

        // 9. User custom snippet priority & /9 compatibility:
        //    - `/yx` under `/9` suppresses `/9` built-in prefix hint (exact V391 compatibility)
        //    - `/sp` (same T9 code `/77` as `/rq`) ranks user snippet FIRST, followed by `/rq` date candidates
        engine.updateSnippets(
            listOf(
                SnippetEntry(id = "s1", title = "工作邮箱", flypyCode = "/yx", content = "dev@typefree.space", enabled = true),
                SnippetEntry(id = "s2", title = "视频链接", flypyCode = "/sp", content = "https://video.example", enabled = true)
            ),
            nowMillis = fixedNow
        )
        typeSlash("/9")
        assertEquals(listOf("dev@typefree.space"), engine.state.value.candidates.map { it.text })

        typeSlash("/77")
        val merged77 = engine.state.value.candidates
        assertEquals("https://video.example", merged77.first().text)
        assertTrue("Built-in /rq must still appear after same-code user snippet", merged77.drop(1).any { it.text.contains("年") && it.text.contains("月") })
    }

    private fun resolveProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            if (File(dir, "app/src/main/java/com/typefree/ime/ime/candidates/CandidateStrips.kt").exists()) {
                return dir
            }
            dir = dir.parentFile ?: return dir
        }
        return dir
    }
}
