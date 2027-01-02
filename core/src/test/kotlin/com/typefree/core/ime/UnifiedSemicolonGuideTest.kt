package com.typefree.core.ime

import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.core.ime.coordinator.CoordinatorKeyOutcome
import com.typefree.core.ime.coordinator.RimeCoreSessionPort
import com.typefree.core.ime.coordinator.RimeDecodeFrame
import com.typefree.core.ime.coordinator.TypeFreeKeyCoordinator
import com.typefree.core.ime.overlay.OverlaySymbolController
import com.typefree.core.ime.overlay.SemicolonGuidePolicy
import com.typefree.core.ime.overlay.SymbolTrie
import com.typefree.core.ime.profile.SchemaArchetype
import com.typefree.core.ime.profile.SchemaProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unified `;` fast-symbol guide across full pinyin, double pinyin (incl. `;`-final layouts), codetables
 * (Wubi / Huma / Zhengma) and Xiaohe Yinxing via [SemicolonGuidePolicy] + [SymbolTrie].
 */
class UnifiedSemicolonGuideTest {

    private class FakeRimePort(
        private val table: Map<String, List<String>> = emptyMap()
    ) : RimeCoreSessionPort {
        val fed = StringBuilder()
        private val buf = StringBuilder()
        private val options = HashMap<String, Boolean>()

        override fun sendChar(ch: Char): RimeDecodeFrame {
            fed.append(ch)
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

    private fun mspyProfile(guide: Char? = null): SchemaProfile = SchemaProfile.defaultSentencePinyin(
        schemaId = "double_pinyin_mspy",
        displayName = "微软双拼"
    ).copy(
        overlayGuideKey = guide,
        semicolonSelectsSecond = false,
        spellerAlphabet = "abcdefghijklmnopqrstuvwxyz;"
    )

    private fun codetableProfile(id: String): SchemaProfile = SchemaProfile(
        schemaId = id,
        displayName = id,
        archetype = SchemaArchetype.FIXED_SHAPECODE,
        spellerAlphabet = "abcdefghijklmnopqrstuvwxyz"
    )

    private fun allProfiles(): List<SchemaProfile> = listOf(
        SchemaProfile.defaultSentencePinyin(),
        SchemaProfile.defaultSentencePinyin("double_pinyin_flypy", "小鹤双拼"),
        mspyProfile(),
        codetableProfile("wubi86"),
        codetableProfile("tiger"),
        codetableProfile("zhengma"),
        SchemaProfile.defaultXiaoheFlypy()
    )

    @Test
    fun `default trie gives colon on space and semicolon on double tap or second candidate`() {
        val trie = SymbolTrie.defaultXiaohe()
        assertNull(trie.spaceCommit)
        assertEquals("：", trie.effectiveSpaceCommit(asciiPunct = false))
        assertEquals("；", trie.effectiveDoubleTapCommit(asciiPunct = false))
        assertEquals(":", trie.effectiveSpaceCommit(asciiPunct = true))
        assertEquals(";", trie.effectiveDoubleTapCommit(asciiPunct = true))
        val zh = trie.collectCandidates("")
        assertEquals(listOf("：", "；"), zh.take(2).map { it.commitText })
        val ascii = trie.collectCandidates("", asciiPunct = true)
        assertEquals(listOf(":", ";"), ascii.take(2).map { it.commitText })
    }

    @Test
    fun `explicit per-scheme overrides still win over shared defaults`() {
        val swapped = SymbolTrie.defaultXiaohe().withGuideCommits(
            spaceCommit = "；",
            spaceAsciiCommit = ";",
            doubleTapCommit = "：",
            doubleTapAsciiCommit = ":"
        )
        assertEquals("；", swapped.effectiveSpaceCommit())
        assertEquals("：", swapped.effectiveDoubleTapCommit())
        val yaml = SymbolTrie.parseQuickSymbolsYaml(
            "guide_key: \";\"\nspace_commit: \"·\"\ndouble_tap_commit: \"；\"\nentries:\n  a: { type: \"plain\", text: \"！\" }\n"
        )
        assertEquals("·", yaml.effectiveSpaceCommit())
        // Custom double-tap without space override keeps single-output legacy behavior.
        val custom = SymbolTrie(doubleTapCommit = "※")
        assertEquals("※", custom.effectiveSpaceCommit())
        assertEquals(1, custom.collectCandidates("").count { it.commitText == "※" })
        // Non-`;` guide keys never inherit the `：` primary.
        val slashGuide = SymbolTrie(guideKey = '`', doubleTapCommit = "`")
        assertEquals("`", slashGuide.effectiveSpaceCommit())
    }

    @Test
    fun `policy enters guide only when idle and recognizes full-width semicolon`() {
        assertTrue(SemicolonGuidePolicy.isGuideChar(';'))
        assertTrue(SemicolonGuidePolicy.isGuideChar('；'))
        assertFalse(SemicolonGuidePolicy.isGuideChar(':'))
        assertFalse(SemicolonGuidePolicy.isGuideChar(';', guideKey = null))
        assertTrue(SemicolonGuidePolicy.shouldEnterGuideWhenIdle(';', isIdle = true))
        assertFalse(SemicolonGuidePolicy.shouldEnterGuideWhenIdle(';', isIdle = false))
        for (profile in allProfiles()) {
            assertTrue("${profile.schemaId} idle ;", SemicolonGuidePolicy.shouldEnterGuide(profile, ';', isIdle = true))
            assertFalse("${profile.schemaId} composing ;", SemicolonGuidePolicy.shouldEnterGuide(profile, ';', isIdle = false))
        }
    }

    @Test
    fun `semicolon final double pinyin layouts keep mid-word semicolon as a code key`() {
        assertTrue(SemicolonGuidePolicy.usesSemicolonAsFinalKey("double_pinyin_mspy"))
        assertTrue(SemicolonGuidePolicy.usesSemicolonAsFinalKey("double_pinyin_sogou"))
        assertTrue(SemicolonGuidePolicy.usesSemicolonAsFinalKey("double_pinyin_ziguang"))
        assertFalse(SemicolonGuidePolicy.usesSemicolonAsFinalKey("double_pinyin_flypy"))
        assertTrue(SemicolonGuidePolicy.usesSemicolonAsFinalKey(mspyProfile()))
        assertFalse(SemicolonGuidePolicy.usesSemicolonAsFinalKey(SchemaProfile.defaultSentencePinyin()))
        assertEquals(';', SemicolonGuidePolicy.idleGuideKey(mspyProfile()))
        assertNull(SemicolonGuidePolicy.idleGuideKey(mspyProfile(), allowSemicolonFinalSchemes = false))
        assertTrue(SemicolonGuidePolicy.isMidCompositionSemicolonCode(';', isComposing = true, semicolonIsFinalKey = true))
        assertFalse(SemicolonGuidePolicy.isMidCompositionSemicolonCode(';', isComposing = false, semicolonIsFinalKey = true))
        assertFalse(SemicolonGuidePolicy.isMidCompositionSemicolonCode(';', isComposing = true, semicolonIsFinalKey = false))
        // A codetable using `;` as a real code element stays guide-less.
        val semiCodetable = codetableProfile("custom_semi").copy(
            overlayGuideKey = null,
            spellerAlphabet = "abcdefghijklmnopqrstuvwxyz;"
        )
        assertNull(SemicolonGuidePolicy.idleGuideKey(semiCodetable))
    }

    @Test
    fun `every scheme opens the guide on idle semicolon and commits colon on space`() {
        for (profile in allProfiles()) {
            val port = FakeRimePort()
            val coord = TypeFreeKeyCoordinator(profile = profile, rimePort = port, overlayController = OverlaySymbolController())
            val entered = coord.onCharKey(';', nowMillis = 1_000L)
            assertTrue("${profile.schemaId} must consume idle ;", entered is CoordinatorKeyOutcome.Consumed)
            entered as CoordinatorKeyOutcome.Consumed
            assertEquals("${profile.schemaId} first cand", "：", entered.ui.candidates[0].commitText)
            assertEquals("${profile.schemaId} second cand", "；", entered.ui.candidates[1].commitText)
            assertEquals("", port.fed.toString())
            val space = coord.onSpace(nowMillis = 1_010L) as CoordinatorKeyOutcome.Commit
            assertEquals("${profile.schemaId} ; + Space", CommitAction.PlainText("："), space.action)

            coord.onCharKey(';', nowMillis = 1_020L)
            val doubleTap = coord.onCharKey(';', nowMillis = 1_030L) as CoordinatorKeyOutcome.Commit
            assertEquals("${profile.schemaId} ;;", CommitAction.PlainText("；"), doubleTap.action)

            coord.onCharKey(';', nowMillis = 1_040L)
            val second = coord.selectCandidate(1, nowMillis = 1_050L) as CoordinatorKeyOutcome.Commit
            assertEquals("${profile.schemaId} ; + 2nd", CommitAction.PlainText("；"), second.action)
        }
    }

    @Test
    fun `ascii punctuation mode commits half-width colon and semicolon`() {
        val port = FakeRimePort().apply { setOption("ascii_punct", true) }
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultSentencePinyin(),
            rimePort = port,
            overlayController = OverlaySymbolController()
        )
        coord.onCharKey(';', nowMillis = 1L)
        assertEquals(CommitAction.PlainText(":"), (coord.onSpace(nowMillis = 2L) as CoordinatorKeyOutcome.Commit).action)
        coord.onCharKey(';', nowMillis = 3L)
        assertEquals(CommitAction.PlainText(";"), (coord.onCharKey(';', nowMillis = 4L) as CoordinatorKeyOutcome.Commit).action)
    }

    @Test
    fun `mspy idle semicolon opens guide while mid-word semicolon reaches librime`() {
        val port = FakeRimePort(table = mapOf("x;" to listOf("醒", "星")))
        val coord = TypeFreeKeyCoordinator(profile = mspyProfile(), rimePort = port, overlayController = OverlaySymbolController())
        assertTrue(coord.isIdleOverlayGuideTrigger(';'))
        coord.onCharKey('x', nowMillis = 10L)
        assertFalse("mid-composition ; must not open the guide", coord.isIdleOverlayGuideTrigger(';'))
        val mid = coord.onCharKey(';', nowMillis = 11L)
        assertTrue(mid is CoordinatorKeyOutcome.Consumed)
        assertFalse(coord.overlayController.isActive)
        assertEquals("x;", port.fed.toString())
        assertEquals("醒", (mid as CoordinatorKeyOutcome.Consumed).ui.candidates.first().commitText)
        coord.reset()

        coord.semicolonGuideOnFinalKeySchemes = false
        assertFalse(coord.isIdleOverlayGuideTrigger(';'))
        coord.semicolonGuideOnFinalKeySchemes = true
        val idle = coord.onCharKey(';', nowMillis = 20L) as CoordinatorKeyOutcome.Consumed
        assertTrue(coord.overlayController.isActive)
        assertEquals("：", idle.ui.candidates.first().commitText)
    }

    @Test
    fun `overlay with show-all disabled still commits colon on space`() {
        val trie = SymbolTrie(showAllOnEnter = false)
        val controller = OverlaySymbolController(trie)
        controller.enter()
        val step = controller.onSpace()
        assertEquals(
            com.typefree.core.ime.overlay.OverlayStepResult.CommitAndExit(CommitAction.PlainText("：")),
            step
        )
    }

    @Test
    fun `explicit quote guide entry is refused while composing and works when idle`() {
        val port = FakeRimePort(table = mapOf("ni" to listOf("你")))
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultSentencePinyin(),
            rimePort = port,
            quoteGuideEnabled = false
        )
        coord.onCharKey('n', nowMillis = 1L)
        assertEquals(CoordinatorKeyOutcome.PassThrough, coord.enterQuoteGuideExplicit(nowMillis = 2L))
        assertFalse(coord.isQuoteGuideActive)
        coord.reset()
        val entered = coord.enterQuoteGuideExplicit(nowMillis = 3L)
        assertTrue(entered is CoordinatorKeyOutcome.Consumed)
        assertTrue(coord.isQuoteGuideActive)
        coord.onCharKey('1', nowMillis = 4L)
        coord.onCharKey('2', nowMillis = 5L)
        val cands = coord.snapshotUi(6L).candidates.map { it.commitText }
        assertTrue("RMB/number route expected, got $cands", cands.isNotEmpty())
    }
}
