package com.typefree.core.ime

import com.typefree.core.ime.coordinator.CommitAction
import com.typefree.core.ime.coordinator.CoordinatorKeyOutcome
import com.typefree.core.ime.coordinator.CoordinatorModeBadge
import com.typefree.core.ime.coordinator.RimeCoreSessionPort
import com.typefree.core.ime.coordinator.RimeDecodeFrame
import com.typefree.core.ime.coordinator.SlashSnippetEntry
import com.typefree.core.ime.coordinator.TypeFreeKeyCoordinator
import com.typefree.core.ime.enhancer.BriefPrefixIndex
import com.typefree.core.ime.enhancer.OpenWordFrequencyTable
import com.typefree.core.ime.enhancer.CodetableCodeDeriver
import com.typefree.core.ime.enhancer.DirectCommandEngine
import com.typefree.core.ime.enhancer.EnglishWordTrie
import com.typefree.core.ime.enhancer.PassiveMathSuggestion
import com.typefree.core.ime.enhancer.PhraseSuggestion
import com.typefree.core.ime.enhancer.PhraseSuggestionTracker
import com.typefree.core.ime.enhancer.ReverseSplitEngine
import com.typefree.core.ime.enhancer.SafeMathEvaluator
import com.typefree.core.ime.enhancer.ShadowDictManager
import com.typefree.core.ime.profile.SchemaInspector
import com.typefree.core.ime.profile.SchemaProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class CodetableV362EnhancementsTest {

    private class ScriptedRimePort(
        private val frameProvider: (String) -> RimeDecodeFrame
    ) : RimeCoreSessionPort {
        private val buf = StringBuilder()
        private val options = HashMap<String, Boolean>()
        val charHistory = ArrayList<Char>()

        override fun sendChar(ch: Char): RimeDecodeFrame {
            charHistory.add(ch)
            buf.append(ch)
            val frame = frameProvider(buf.toString())
            if (frame.autoCommittedText != null) {
                buf.clear()
                buf.append(frame.rawInput)
            }
            return frame
        }

        override fun sendBackspace(): RimeDecodeFrame {
            if (buf.isNotEmpty()) buf.deleteCharAt(buf.length - 1)
            return currentFrame()
        }

        override fun selectCandidate(index: Int): Pair<String?, RimeDecodeFrame> {
            val picked = currentFrame().candidates.getOrNull(index)?.first
            buf.clear()
            return picked to currentFrame()
        }

        override fun commitCurrentComposition(): String? {
            val top = currentFrame().candidates.firstOrNull()?.first
            buf.clear()
            return top
        }

        override fun clearComposition() {
            buf.clear()
        }

        override fun currentFrame(maxCandidates: Int): RimeDecodeFrame {
            val raw = buf.toString()
            if (raw.isEmpty()) return RimeDecodeFrame()
            val f = frameProvider(raw)
            return f.copy(candidates = f.candidates.take(maxCandidates))
        }

        override fun setOption(option: String, value: Boolean) {
            options[option] = value
        }

        override fun getOption(option: String): Boolean = options[option] ?: false
    }

    @Test
    fun `1_schema_inspector_direct_commands_only_flypy_and_ouj_preserves_rime_candidates`() {
        val flypyProfile = SchemaInspector.inspect(
            """
            schema:
              schema_id: flypy
              name: 小鹤音形
            engine:
              translators:
                - table_translator
            speller:
              alphabet: "abcdefghijklmnopqrstuvwxyz;'"
            translator:
              dictionary: flypy
            """.trimIndent()
        )
        assertTrue(flypyProfile.directCommandsEnabled)

        val wubiProfile = SchemaInspector.inspect(
            """
            schema:
              schema_id: wubi86
              name: 五笔86
            engine:
              translators:
                - table_translator
            speller:
              alphabet: "abcdefghijklmnopqrstuvwxy"
            translator:
              dictionary: wubi86
            """.trimIndent()
        )
        assertFalse(wubiProfile.directCommandsEnabled)

        val xkjdProfile = SchemaInspector.inspect(
            """
            schema:
              schema_id: xkjd6
              name: 星空键道6
            engine:
              translators:
                - table_translator
            speller:
              alphabet: "abcdefghijklmnopqrstuvwxyz"
              auto_select_pattern: "^[a-z][a-z][aiouv]+$"
            translator:
              dictionary: xkjd6
            """.trimIndent()
        )
        assertFalse(xkjdProfile.directCommandsEnabled)
        assertFalse(SchemaProfile.defaultSentencePinyin().directCommandsEnabled)

        // `ouj` keeps Rime candidate `偶见` after time candidates & allows 4th char `oujm`
        val port = ScriptedRimePort { raw ->
            when (raw) {
                "o" -> RimeDecodeFrame(raw, raw, listOf("哦" to ""))
                "ou" -> RimeDecodeFrame(raw, raw, listOf("偶" to ""))
                "ouj" -> RimeDecodeFrame(raw, raw, listOf("偶见" to ""))
                "oujm" -> RimeDecodeFrame(raw, raw, listOf("偶见面" to "", "偶见吗" to ""))
                else -> RimeDecodeFrame(raw, raw, emptyList())
            }
        }
        val fixedMillis = Instant.parse("2026-11-19T04:05:06Z").toEpochMilli()
        val coord = TypeFreeKeyCoordinator(
            profile = flypyProfile,
            rimePort = port,
            directCommandEngine = DirectCommandEngine(zoneId = ZoneId.of("Asia/Shanghai"))
        )

        coord.onCharKey('o', fixedMillis)
        coord.onCharKey('u', fixedMillis)
        val oujOut = coord.onCharKey('j', fixedMillis) as CoordinatorKeyOutcome.Consumed
        val texts = oujOut.ui.candidates.map { it.commitText }
        assertEquals(4, texts.size)
        assertEquals("12:05", texts[0])
        assertEquals("12时05分06秒", texts[1])
        assertEquals((fixedMillis / 1000L).toString(), texts[2])
        assertEquals("偶见", texts[3])

        // Selecting index 3 (`偶见`) commits `偶见` cleanly
        val pickOujian = coord.selectCandidate(3, fixedMillis) as CoordinatorKeyOutcome.Commit
        assertEquals("偶见", (pickOujian.action as CommitAction.PlainText).text)
        assertFalse(coord.isComposing)

        // Typing `oujm` continues into Rime 4th-code candidates
        coord.onCharKey('o', fixedMillis)
        coord.onCharKey('u', fixedMillis)
        coord.onCharKey('j', fixedMillis)
        val oujmOut = coord.onCharKey('m', fixedMillis) as CoordinatorKeyOutcome.Consumed
        assertEquals(listOf("偶见面", "偶见吗"), oujmOut.ui.candidates.map { it.commitText })

        // Backspace from `oujm` -> `ouj` restores time + `偶见`, then Backspace -> `ou` restores `偶`
        val backToOuj = coord.onBackspace(fixedMillis) as CoordinatorKeyOutcome.Consumed
        assertEquals("ouj", backToOuj.ui.rawCode)
        assertEquals("偶见", backToOuj.ui.candidates.last().commitText)
        val backToOu = coord.onBackspace(fixedMillis) as CoordinatorKeyOutcome.Consumed
        assertEquals("ou", backToOu.ui.rawCode)
        assertEquals(listOf("偶"), backToOu.ui.candidates.map { it.commitText })
    }

    @Test
    fun `2_passive_math_detection_extracts_valid_expressions_and_rejects_bare_numbers`() {
        assertEquals(
            PassiveMathSuggestion("125*8", "1000", endsWithEquals = true),
            SafeMathEvaluator.detectTrailingExpression("125*8=")
        )
        assertEquals(
            PassiveMathSuggestion("(35+15)*2", "100", endsWithEquals = true),
            SafeMathEvaluator.detectTrailingExpression("(35+15)*2=")
        )
        assertEquals(
            PassiveMathSuggestion("12+8", "20", endsWithEquals = true),
            SafeMathEvaluator.detectTrailingExpression("价格=12+8=")
        )
        assertEquals(
            PassiveMathSuggestion("(35+15)*2", "100", endsWithEquals = false),
            SafeMathEvaluator.detectTrailingExpression("价格(35+15)*2")
        )
        assertEquals(
            PassiveMathSuggestion("12÷4+2^3", "11", endsWithEquals = false),
            SafeMathEvaluator.detectTrailingExpression("总计: 12÷4+2^3")
        )
        assertEquals(
            PassiveMathSuggestion("10%3", "1", endsWithEquals = true),
            SafeMathEvaluator.detectTrailingExpression("10%3=")
        )

        assertNull(SafeMathEvaluator.detectTrailingExpression(""))
        assertNull(SafeMathEvaluator.detectTrailingExpression("=50"))
        assertNull(SafeMathEvaluator.detectTrailingExpression("a=50"))
        assertNull(SafeMathEvaluator.detectTrailingExpression("100="))
        assertNull(SafeMathEvaluator.detectTrailingExpression("125*8=1000"))
        assertNull(SafeMathEvaluator.detectTrailingExpression("-50="))
        assertNull(SafeMathEvaluator.detectTrailingExpression("(-50)"))
        assertNull(SafeMathEvaluator.detectTrailingExpression("12+"))
        assertNull(SafeMathEvaluator.detectTrailingExpression("12+8 "))
        assertNull(SafeMathEvaluator.detectTrailingExpression("10/0="))
    }

    @Test
    fun `3_single_char_mode_4th_key_autocommit_interception_and_backspace_replay`() {
        // Simulates real librime speller: 3 chars `abc` has single-char candidates;
        // 4th char `d` triggers multi-char autoCommit ("可能") and leaves leftover rawInput="d"
        val port = ScriptedRimePort { raw ->
            when (raw) {
                "a" -> RimeDecodeFrame("a", "a", listOf("啊" to ""))
                "ab" -> RimeDecodeFrame("ab", "ab", listOf("阿" to "", "阿伯" to ""))
                "abc" -> RimeDecodeFrame("abc", "abc", listOf("安" to "", "安康" to ""))
                "abcd" -> RimeDecodeFrame(
                    rawInput = "d",
                    preedit = "d",
                    candidates = listOf("的" to ""),
                    autoCommittedText = "可能"
                )
                else -> RimeDecodeFrame(raw, raw, emptyList())
            }
        }
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = port
        )
        coord.setSingleCharModeEnabled(true)

        coord.onCharKey('a')
        coord.onCharKey('b')
        coord.onCharKey('c')
        assertEquals(listOf("安"), coord.snapshotUi().candidates.map { it.commitText })

        // 4th key `d`: multi-char `可能` is intercepted; rawCode preserved as `abcd`, no leftover `d` candidates!
        val fourth = coord.onCharKey('d') as CoordinatorKeyOutcome.Consumed
        assertEquals("abcd", fourth.ui.rawCode)
        assertTrue(fourth.ui.candidates.isEmpty())

        // Backspace MUST replay `abc` into Rime and restore single-char candidate `安` (without `安康`)
        val back = coord.onBackspace() as CoordinatorKeyOutcome.Consumed
        assertEquals("abc", back.ui.rawCode)
        assertEquals(listOf("安"), back.ui.candidates.map { it.commitText })
    }

    @Test
    fun `4_orq_date_offset_stepping_bounds_and_reset_on_exit`() {
        val fixedDate = LocalDate.of(2026, 11, 19)
        val port = ScriptedRimePort { raw -> RimeDecodeFrame(raw, raw, listOf("字$raw" to "")) }
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = port,
            directCommandEngine = DirectCommandEngine(dateProvider = { fixedDate })
        )

        for (c in "orq") coord.onCharKey(c)
        val initSnap = coord.snapshotUi()
        assertTrue(initSnap.isOrqDateActive)
        assertEquals(0, initSnap.orqDateOffsetDays)
        assertEquals(6, initSnap.candidates.size)
        assertEquals("明天（11月20日）", initSnap.candidates[4].displayText)
        assertEquals("昨天（11月18日）", initSnap.candidates[5].displayText)

        // Step -1 day
        val prevSnap = coord.adjustOrqDateOffset(-1)
        assertTrue(prevSnap.isOrqDateActive)
        assertEquals(-1, prevSnap.orqDateOffsetDays)
        assertEquals(4, prevSnap.candidates.size)
        assertEquals("2026年11月18日", prevSnap.candidates[0].commitText)
        assertEquals("2026-11-18", prevSnap.candidates[1].commitText)
        assertEquals("星期三", prevSnap.candidates[2].commitText)

        // Bounds clamping -3650..3650
        val maxSnap = coord.adjustOrqDateOffset(10_000)
        assertEquals(3650, maxSnap.orqDateOffsetDays)
        val minSnap = coord.adjustOrqDateOffset(-20_000)
        assertEquals(-3650, minSnap.orqDateOffsetDays)

        // Typing 4th key leaves `orq` and resets orqDateOffsetDays to 0
        val fourth = coord.onCharKey('a')
        assertTrue(fourth is CoordinatorKeyOutcome.Commit)
        assertEquals(0, coord.orqDateOffsetDays)
        assertFalse(coord.snapshotUi().isOrqDateActive)

        // Backspace from `orq` resets orqDateOffsetDays to 0
        coord.reset()
        for (c in "orq") coord.onCharKey(c)
        coord.adjustOrqDateOffset(5)
        assertEquals(5, coord.orqDateOffsetDays)
        val backFromOrq = coord.onBackspace() as CoordinatorKeyOutcome.Consumed
        assertEquals("or", backFromOrq.ui.rawCode)
        assertFalse(backFromOrq.ui.isOrqDateActive)
        assertEquals(0, coord.orqDateOffsetDays)

        // Legacy `=` does NOT trigger math direct mode; `=` when idle commits directly
        coord.reset()
        val eqOut = coord.onCharKey('=') as CoordinatorKeyOutcome.Commit
        assertEquals("=", (eqOut.action as CommitAction.PlainText).text)
        assertFalse(coord.isComposing)
    }

    @Test
    fun `5_slash_snippet_mode_filtering_double_slash_space_enter_and_backspace`() {
        val port = ScriptedRimePort { raw -> RimeDecodeFrame(raw, raw, listOf("字$raw" to "")) }
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = port
        )
        coord.updateSlashSnippets(
            listOf(
                SlashSnippetEntry("/sdx", "收单地址前缀", "prefix-sdx"),
                SlashSnippetEntry(";sd", "收单地址", "北京市朝阳区1号"),
                SlashSnippetEntry("yx", "工作邮箱", "dev@example.com")
            )
        )

        // 1) Idle `/` enters SLASH_SNIPPET mode and immediately shows all snippets
        val enterSlash = coord.onCharKey('/') as CoordinatorKeyOutcome.Consumed
        assertEquals(CoordinatorModeBadge.SLASH_SNIPPET, enterSlash.ui.badge)
        assertEquals("/", enterSlash.ui.rawCode)
        assertEquals(3, enterSlash.ui.candidates.size)

        // 2) Typing `s` filters to s* (`sdx`, `sd`)
        val afterS = coord.onCharKey('s') as CoordinatorKeyOutcome.Consumed
        assertEquals("/s", afterS.ui.rawCode)
        assertEquals(listOf("prefix-sdx", "北京市朝阳区1号"), afterS.ui.candidates.map { it.commitText })

        // 3) Typing `d` matches exact `sd` pinned at top ahead of prefix `sdx`
        val afterD = coord.onCharKey('d') as CoordinatorKeyOutcome.Consumed
        assertEquals("/sd", afterD.ui.rawCode)
        assertEquals(listOf("北京市朝阳区1号", "prefix-sdx"), afterD.ui.candidates.map { it.commitText })

        // 4) Backspace returns to `/s`, then `/`, then exits slash mode
        assertEquals("/s", (coord.onBackspace() as CoordinatorKeyOutcome.Consumed).ui.rawCode)
        assertEquals("/", (coord.onBackspace() as CoordinatorKeyOutcome.Consumed).ui.rawCode)
        val exited = coord.onBackspace() as CoordinatorKeyOutcome.Consumed
        assertFalse(exited.ui.isComposing)

        // 5) `//` commits `/` and exits
        coord.onCharKey('/')
        val doubleSlash = coord.onCharKey('/') as CoordinatorKeyOutcome.Commit
        assertEquals("/", (doubleSlash.action as CommitAction.PlainText).text)
        assertFalse(coord.isComposing)

        // 6) `/` + Space commits `/` and exits
        coord.onCharKey('/')
        val slashSpace = coord.onSpace() as CoordinatorKeyOutcome.Commit
        assertEquals("/", (slashSpace.action as CommitAction.PlainText).text)
        assertFalse(coord.isComposing)

        // 7) `/` + Enter commits `/` and exits
        coord.onCharKey('/')
        val slashEnter = coord.onEnter() as CoordinatorKeyOutcome.Commit
        assertEquals("/", (slashEnter.action as CommitAction.PlainText).text)
        assertFalse(coord.isComposing)

        // 8) Selecting snippet candidate commits content and exits
        coord.onCharKey('/')
        coord.onCharKey('y')
        coord.onCharKey('x')
        val pickEmail = coord.selectCandidate(0) as CoordinatorKeyOutcome.Commit
        assertEquals("dev@example.com", (pickEmail.action as CommitAction.PlainText).text)
        assertFalse(coord.isComposing)
    }

    @Test
    fun `6_brief_prefix_index_v3_multi_continuations_and_coordinator_toggle`() {
        val dictLines = sequenceOf(
            "---",
            "name: flypy",
            "...",
            "一词\taaaa",
            "二词\taaab",
            "三词\taaac",
            "四词\taaad",
            "五词\taaae",
            "六词\taaaf",
            "七词\taaag",
            "八词\taaah",
            "九词\taaai",
            "单\tabc",
            "双字\tabcd"
        )
        val index = BriefPrefixIndex.buildFromDictLines(mainDictLines = dictLines)
        val nats = index.lookupNaturalContinuations("aaa")
        assertEquals(8, nats.size)
        assertEquals(
            listOf("一词", "二词", "三词", "四词", "五词", "六词", "七词", "八词"),
            nats.map { it.word }
        )
        assertEquals(listOf("一词", "二词"), index.lookupNaturalContinuations("aaa", limit = 2).map { it.word })

        val tempDir = Files.createTempDirectory("brief_v3_multi_").toFile()
        try {
            val snap = File(tempDir, "test.brief.idx")
            index.writeSnapshot(snap)
            val reloaded = BriefPrefixIndex.readSnapshot(snap)
            assertEquals(nats, reloaded.lookupNaturalContinuations("aaa"))

            val shadowMgr = ShadowDictManager(tempDir, "flypy")
            shadowMgr.blockWord("二词")

            val port = ScriptedRimePort { raw ->
                when (raw) {
                    "aaa" -> RimeDecodeFrame("aaa", "aaa", listOf("八词" to "~h", "九词" to "~i"))
                    else -> RimeDecodeFrame(raw, raw, emptyList())
                }
            }
            val coord = TypeFreeKeyCoordinator(
                profile = SchemaProfile.defaultXiaoheFlypy(),
                rimePort = port,
                reverseSplitEngine = ReverseSplitEngine(reloaded),
                shadowDictManager = shadowMgr
            )

            // Enabled: hoists remaining 7 continuations (二词 blocked), deduplicates 八词, keeps 九词 from Rime
            for (c in "aaa") coord.onCharKey(c)
            assertEquals(
                listOf("一词", "三词", "四词", "五词", "六词", "七词", "八词", "九词"),
                coord.snapshotUi().candidates.map { it.commitText }
            )

            // Single-char mode filters multi-char continuations
            coord.reset()
            coord.setSingleCharModeEnabled(true)
            for (c in "ab") coord.onCharKey(c)
            assertEquals(listOf("单"), coord.snapshotUi().candidates.map { it.commitText })

            // Disabling naturalContinuationEnabled on FIXED_YINXING suppresses Rime `~` completions too
            coord.reset()
            coord.setSingleCharModeEnabled(false)
            coord.setNaturalContinuationEnabled(false)
            for (c in "aaa") coord.onCharKey(c)
            assertEquals(emptyList<String>(), coord.snapshotUi().candidates.map { it.commitText })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `7_l1_codetable_code_deriver_and_l2_phrase_suggestion_tracker`() {
        val extBFish = "\uD867\uDF7E" // 𩽾 -> anan
        val reverseMap = mapOf(
            "林" to listOf("lb", "lbmm"),
            "致" to listOf("vi", "viwz"),
            "远" to listOf("yr", "yrze"),
            "北" to listOf("bk", "bkbx"),
            "京" to listOf("jk", "jkdx"),
            "大" to listOf("d", "dada"),
            "学" to listOf("xp", "xpzi"),
            "中" to listOf("v", "vsvl"),
            "华" to listOf("hx", "hxrh"),
            "人" to listOf("r", "rfpf"),
            "民" to listOf("mb", "mbui"),
            "国" to listOf("go", "gowd"),
            extBFish to listOf("anan")
        )

        // L1: 2-char AaAbBaBb, 3-char AaBaCaCb, 4-char AaBaCaZa, 5-char AaBaCaZa, CJK Ext-B, invalid
        assertEquals("bkjk", CodetableCodeDeriver.deriveXiaohe4Code("北京", reverseMap))
        assertEquals("lvyr", CodetableCodeDeriver.deriveXiaohe4Code("林致远", reverseMap))
        assertEquals("bjdx", CodetableCodeDeriver.deriveXiaohe4Code("北京大学", reverseMap))
        assertEquals("vhrg", CodetableCodeDeriver.deriveXiaohe4Code("中华人民国", reverseMap))
        assertEquals("${extBFish}林".let { "anlb" }, CodetableCodeDeriver.deriveXiaohe4Code("${extBFish}林", reverseMap))
        assertNull(CodetableCodeDeriver.deriveXiaohe4Code("林", reverseMap))
        assertNull(CodetableCodeDeriver.deriveXiaohe4Code("林A", reverseMap))
        assertNull(CodetableCodeDeriver.deriveXiaohe4Code("林无", reverseMap))

        // L2: PhraseSuggestionTracker 4 gates & bounded LRU / dismissed sets
        val tracker = PhraseSuggestionTracker(maxTrackedEntries = 4, maxDismissedEntries = 3, minRepeatCount = 3)
        val existingDict = setOf("北京", "大学", "致远")
        val uniqueSingleCodes = setOf("aaaa")

        // Gate 4: unique single-char code `aaaa` is never suggested
        repeat(3) {
            tracker.resetWindow()
            assertNull(tracker.recordCommittedUnit("阿", "aa", { it in existingDict }, { it in uniqueSingleCodes }))
            assertNull(tracker.recordCommittedUnit("啊", "aa", { it in existingDict }, { it in uniqueSingleCodes }))
        }

        // Gate 1..3: `林致远` repeated 3 times triggers PhraseSuggestion("林致远", "lvyr") on 3rd pass
        repeat(2) {
            tracker.resetWindow()
            assertNull(tracker.recordCommittedUnit("林", "lb", { it in existingDict }, { it in uniqueSingleCodes }))
            assertNull(tracker.recordCommittedUnit("致", "vi", { it in existingDict }, { it in uniqueSingleCodes }))
            assertNull(tracker.recordCommittedUnit("远", "yr", { it in existingDict }, { it in uniqueSingleCodes }))
        }
        tracker.resetWindow()
        assertNull(tracker.recordCommittedUnit("林", "lb", { it in existingDict }, { it in uniqueSingleCodes }))
        // Note: on 3rd `致`, `林致` also reaches 3; verify `林致` or `林致远` works cleanly
        val midSuggestion = tracker.recordCommittedUnit("致", "vi", { it in existingDict }, { it in uniqueSingleCodes })
        assertEquals(PhraseSuggestion("林致", "lbvi"), midSuggestion)
        val fullSuggestion = tracker.recordCommittedUnit("远", "yr", { it in existingDict }, { it in uniqueSingleCodes })
        assertEquals(PhraseSuggestion("林致远", "lvyr"), fullSuggestion)

        // Dismissing prevents re-suggestion
        tracker.markDismissed("林致远")
        tracker.markAccepted("林致")
        tracker.resetWindow()
        tracker.recordCommittedUnit("林", "lb", { it in existingDict }, { it in uniqueSingleCodes })
        assertNull(tracker.recordCommittedUnit("致", "vi", { it in existingDict }, { it in uniqueSingleCodes }))
        assertNull(tracker.recordCommittedUnit("远", "yr", { it in existingDict }, { it in uniqueSingleCodes }))

        // LRU cap bounded at maxTrackedEntries = 4
        val pairs = listOf("甲乙", "丙丁", "戊己", "庚辛", "壬癸", "子丑")
        for (p in pairs) {
            tracker.resetWindow()
            tracker.recordCommittedUnit(p.substring(0, 1), "aa", { false }, { false })
            tracker.recordCommittedUnit(p.substring(1, 2), "bb", { false }, { false })
        }
        assertTrue("trackedCount must stay <= 4, was ${tracker.trackedCount()}", tracker.trackedCount() <= 4)
    }

    @Test
    fun `8_english_word_trie_prioritizes_high_frequency_short_words`() {
        val trie = EnglishWordTrie.defaultBuiltIn()
        val thSuggestions = trie.suggestWords("th", limit = 6)
        assertTrue("Expected 'the' in top suggestions for 'th', got $thSuggestions", "the" in thSuggestions)
        assertEquals("the", thSuggestions.first())

        val apSuggestions = trie.suggestWords("ap", limit = 6)
        assertTrue("Expected 'app' and 'api' in top suggestions for 'ap', got $apSuggestions", "app" in apSuggestions && "api" in apSuggestions)
    }

    @Test
    fun `9_schema_package_importer_keeps_direct_commands_disabled_for_non_flypy_lua_schema`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("v362_non_flypy_lua_").toFile()
        try {
            val stagingDir = File(tempRoot, "staging")
            val schemasDir = File(tempRoot, "schemas")
            val zipBytes = java.io.ByteArrayOutputStream().use { baos ->
                java.util.zip.ZipOutputStream(baos, java.nio.charset.StandardCharsets.UTF_8).use { zos ->
                    zos.putNextEntry(java.util.zip.ZipEntry("xkjd6.schema.yaml"))
                    zos.write(
                        """
                        schema:
                          schema_id: xkjd6
                          name: 星空键道6
                        engine:
                          processors:
                            - lua_processor@topup_processor
                          translators:
                            - table_translator
                        speller:
                          alphabet: "abcdefghijklmnopqrstuvwxyz"
                          auto_select_pattern: "^[bcdfghjklmnpqrstwxyz]{2}[aiouv].*$"
                        translator:
                          dictionary: xkjd6
                        """.trimIndent().toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                    )
                    zos.closeEntry()
                    zos.putNextEntry(java.util.zip.ZipEntry("xkjd6.dict.yaml"))
                    zos.write("---\nname: xkjd6\n...\n星\txgoi\n".toByteArray(java.nio.charset.StandardCharsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(java.util.zip.ZipEntry("rime.lua"))
                    zos.write("topup_processor = require('topup_processor')\n".toByteArray(java.nio.charset.StandardCharsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(java.util.zip.ZipEntry("lua/topup_processor.lua"))
                    zos.write("return {}\n".toByteArray(java.nio.charset.StandardCharsets.UTF_8))
                    zos.closeEntry()
                }
                baos.toByteArray()
            }
            val importer = com.typefree.core.ime.importer.SchemaPackageImporter(
                stagingParentDir = stagingDir,
                targetSchemasRootDir = schemasDir,
                stagingCompiler = { _, _ -> true }
            )
            val result = importer.importZip(java.io.ByteArrayInputStream(zipBytes))
            assertEquals("xkjd6", result.schemaId)
            assertFalse("Non-flypy Lua schema MUST keep directCommandsEnabled=false", result.profile.directCommandsEnabled)
            val tomlText = File(result.installedDir, "typefree.toml").readText(java.nio.charset.StandardCharsets.UTF_8)
            assertTrue("typefree.toml must persist direct_commands_enabled = false", tomlText.contains("direct_commands_enabled = false"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `10_v363_device_qa_fixes_appl_4char_split_math_space_boundary_and_reduplication_filter`() {
        // 1) TC-09: `appl` 4th key must NOT be wiped by Rime speller returning `rawInput="l"`
        val briefIndex = BriefPrefixIndex.buildFromDictLines(
            mainDictLines = sequenceOf(
                "---",
                "name: flypy",
                "...",
                "安排\tap",
                "平\tp",
                "皮肤\tp",
                "漂亮\tpl",
                "了\tl"
            ),
            gt4GuardTwoPrefixes = setOf("ok", "os")
        )
        val spellerClearingPort = ScriptedRimePort { raw ->
            when (raw) {
                "a" -> RimeDecodeFrame("a", "a", listOf("啊" to ""))
                "ap" -> RimeDecodeFrame("ap", "ap", listOf("安排" to ""))
                "app" -> RimeDecodeFrame("app", "app", emptyList())
                "appl" -> RimeDecodeFrame("l", "l", listOf("了" to ""))
                else -> RimeDecodeFrame(raw, raw, emptyList())
            }
        }
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = spellerClearingPort,
            reverseSplitEngine = ReverseSplitEngine(briefIndex)
        )
        coord.onCharKey('a')
        coord.onCharKey('p')
        val third = coord.onCharKey('p') as CoordinatorKeyOutcome.Consumed
        assertTrue(third.ui.isReverseSplitActive)
        // 4th char `l`: unique 2+2 reverse split `ap'pl -> 安排漂亮` auto-commits!
        val fourth = coord.onCharKey('l') as CoordinatorKeyOutcome.Commit
        assertEquals("安排漂亮", (fourth.action as CommitAction.PlainText).text)

        // 2) TC-24: `123*8=1000 1*1` MUST NOT glue `1000` and `1` into `10001*1`
        val mathHit = SafeMathEvaluator.detectTrailingExpression("123*8=1000 1*1")
        assertNotNull(mathHit)
        assertEquals("1*1", mathHit!!.expression)
        assertEquals("1", mathHit.formattedResult)

        // 3) TC-31: Repeated `你好` + `你好` MUST NOT trigger reduplicated `你好你好`
        val tracker = PhraseSuggestionTracker(minRepeatCount = 3)
        repeat(6) {
            val s1 = tracker.recordCommittedUnit("你", "ni", { false }, { false })
            val s2 = tracker.recordCommittedUnit("好", "hc", { it == "你好" }, { false })
            assertTrue(s1?.word != "你好你好")
            assertTrue(s2?.word != "你好你好")
        }
    }

    @Test
    fun `12_live_26_slot_empty_3code_continuation_probing_filters_autoclear_restarts`() {
        val singleCharBaseline = ('a'..'z').associate { ch -> ch.toString() to listOf("单$ch") }
        val genuine4Code = mapOf("xyza" to listOf("星云"), "xyzf" to listOf("细雨"))
        val probingPort = object : RimeCoreSessionPort {
            private var buf = ""
            override fun sendChar(ch: Char): RimeDecodeFrame {
                buf += ch
                return RimeDecodeFrame(rawInput = buf, preedit = buf, candidates = emptyList())
            }
            override fun sendBackspace(): RimeDecodeFrame {
                buf = buf.dropLast(1)
                return RimeDecodeFrame(rawInput = buf, preedit = buf, candidates = emptyList())
            }
            override fun selectCandidate(index: Int): Pair<String?, RimeDecodeFrame> = null to RimeDecodeFrame()
            override fun commitCurrentComposition(): String? = buf.also { buf = "" }
            override fun clearComposition() { buf = "" }
            override fun currentFrame(maxCandidates: Int): RimeDecodeFrame = RimeDecodeFrame(buf, buf, emptyList())
            override fun setOption(option: String, value: Boolean) {}
            override fun getOption(option: String): Boolean = false
            override fun probeBatchCandidates(codes: List<String>, maxCount: Int): List<List<String>> {
                return codes.map { code ->
                    when {
                        code.length == 1 -> singleCharBaseline[code].orEmpty()
                        code in genuine4Code -> genuine4Code[code].orEmpty()
                        // Simulate Rime `auto_clear: max_length` restarting on the 4th char!
                        code.length == 4 -> singleCharBaseline[code.last().toString()].orEmpty()
                        else -> emptyList()
                    }
                }
            }
        }
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = probingPort,
            reverseSplitEngine = ReverseSplitEngine(BriefPrefixIndex.empty())
        )
        coord.onCharKey('x')
        coord.onCharKey('y')
        val third = coord.onCharKey('z') as CoordinatorKeyOutcome.Consumed
        assertEquals(listOf("星云", "细雨"), third.ui.candidates.map { it.commitText })
        assertEquals(listOf("~a", "~f"), third.ui.candidates.map { it.codeHint })
    }

    @Test
    fun `13_custom_continuation_limit_and_precompiled_frequency_rerank_leave_plaintext_order_untouched`() {
        val freqMap = OpenWordFrequencyTable.parseLines(
            sequenceOf(
                "---",
                "name: base",
                "sort: by_weight",
                "...",
                "# comment",
                "会在\thui zai\t500270",
                "汇总\thui zong\t219395",
                "会做\thui zuo\t81040",
                "灰枣\thui zao\t0"
            )
        )
        assertEquals(500270, freqMap["会在"])
        assertEquals(219395, freqMap["汇总"])
        assertEquals(81040, freqMap["会做"])
        assertEquals(null, freqMap["灰枣"])

        // A. Precompiled `.table.bin` path (empty static index -> 26-slot live probing):
        //    `hvz` has 11 4-code entries; frequency ranker lifts 会在/汇总/会做 ahead of 灰枣/惠泽/回赠,
        //    and custom limit = 3 caps output cleanly (and dynamic limit change to 5 expands without cache invalidation).
        val hvzSlots = mapOf(
            "hvzc" to listOf("灰枣"),
            "hvzd" to listOf("会在"),
            "hvze" to listOf("惠泽"),
            "hvzg" to listOf("回赠"),
            "hvzi" to listOf("汗珠子"),
            "hvzj" to listOf("回赞"),
            "hvzo" to listOf("会做"),
            "hvzs" to listOf("汇总"),
            "hvzu" to listOf("回族"),
            "hvzv" to listOf("回嘴"),
            "hvzz" to listOf("会走")
        )
        val precompiledPort = object : RimeCoreSessionPort {
            private var buf = ""
            override fun sendChar(ch: Char): RimeDecodeFrame {
                buf += ch
                // Also simulate Rime native `enable_completion: true` returning extra `~` items
                val nativeCompletions = if (buf == "hvz") {
                    listOf("灰枣" to "~c", "惠泽" to "~e", "回赠" to "~g", "回族" to "~u")
                } else {
                    emptyList()
                }
                return RimeDecodeFrame(rawInput = buf, preedit = buf, candidates = nativeCompletions)
            }
            override fun sendBackspace(): RimeDecodeFrame {
                buf = buf.dropLast(1)
                return RimeDecodeFrame(rawInput = buf, preedit = buf, candidates = emptyList())
            }
            override fun selectCandidate(index: Int): Pair<String?, RimeDecodeFrame> = null to RimeDecodeFrame()
            override fun commitCurrentComposition(): String? = buf.also { buf = "" }
            override fun clearComposition() { buf = "" }
            override fun currentFrame(maxCandidates: Int): RimeDecodeFrame {
                val nativeCompletions = if (buf == "hvz") {
                    listOf("灰枣" to "~c", "惠泽" to "~e", "回赠" to "~g", "回族" to "~u")
                } else {
                    emptyList()
                }
                return RimeDecodeFrame(buf, buf, nativeCompletions)
            }
            override fun setOption(option: String, value: Boolean) {}
            override fun getOption(option: String): Boolean = false
            override fun probeBatchCandidates(codes: List<String>, maxCount: Int): List<List<String>> {
                return codes.map { code -> hvzSlots[code].orEmpty() }
            }
        }

        val precompiledCoord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = precompiledPort,
            reverseSplitEngine = ReverseSplitEngine(BriefPrefixIndex.empty()),
            naturalContinuationLimit = 3,
            liveContinuationWordFrequencyLookup = { w -> freqMap[w] ?: 0 }
        )
        for (c in "hvz") precompiledCoord.onCharKey(c)
        assertEquals(
            listOf("会在", "汇总", "会做"),
            precompiledCoord.snapshotUi().candidates.map { it.commitText }
        )
        assertEquals(
            listOf("~d", "~s", "~o"),
            precompiledCoord.snapshotUi().candidates.map { it.codeHint }
        )

        // Raising limit to 5 preserves alphabetical tie-break for zero-frequency entries
        precompiledCoord.setNaturalContinuationLimit(5)
        assertEquals(
            listOf("会在", "汇总", "会做", "灰枣", "惠泽"),
            precompiledCoord.snapshotUi().candidates.map { it.commitText }
        )

        // B. Plain-text `.dict.yaml` import path MUST keep exact original dict line order
        //    even when a frequency lookup is attached!
        val plainDictIndex = BriefPrefixIndex.buildFromDictLines(
            mainDictLines = sequenceOf(
                "---",
                "name: flypy",
                "sort: original",
                "...",
                "汇总\thvzs",
                "回赠\thvzg",
                "汗珠子\thvzi",
                "会在\thvzd",
                "灰枣\thvzc"
            )
        )
        val plainCoord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = precompiledPort,
            reverseSplitEngine = ReverseSplitEngine(plainDictIndex),
            naturalContinuationLimit = 3,
            liveContinuationWordFrequencyLookup = { w -> freqMap[w] ?: 0 }
        )
        precompiledPort.clearComposition()
        for (c in "hvz") plainCoord.onCharKey(c)
        // Must strictly follow `.dict.yaml` line order (汇总 -> 回赠 -> 汗珠子), NOT `会在` first!
        assertEquals(
            listOf("汇总", "回赠", "汗珠子"),
            plainCoord.snapshotUi().candidates.map { it.commitText }
        )
    }

    @Test
    fun `12_schema_inspector_parses_non_standard_columns_order_like_tigress_dict`() {
        val tigressStyleDict = """
            name: tigress
            version: "2026.08.15"
            sort: by_weight
            columns:
              - text
              - weight
              - code
              - stem
            ...
            的	10359470	u	un
            他	2260948	je	je
            这	2256430	vu	vu
            我们	116006	tuja
        """.trimIndent()

        // All 2-letter slots (`je`, `vu`) are single chars, so ratio MUST be 0.0 (FIXED_SHAPECODE)
        val ratio = com.typefree.core.ime.profile.SchemaInspector.computeTwoBriefMultiCharRatioFromDict(tigressStyleDict)
        assertEquals(0.0, ratio, 1e-9)

        val multiPhraseColumnsDict = """
            name: custom_yinxing
            columns:
              - text
              - weight
              - code
            ...
            功能	1000	gn
            我们	1000	wm
        """.trimIndent()
        val ratio2 = com.typefree.core.ime.profile.SchemaInspector.computeTwoBriefMultiCharRatioFromDict(multiPhraseColumnsDict)
        assertEquals(2.0 / 676.0, ratio2, 1e-9)
    }

    @Test
    fun `13_phrase_suggestion_tracker_respects_3code_dedup_and_3code_two_char_window_units`() {
        val tracker = com.typefree.core.ime.enhancer.PhraseSuggestionTracker(minRepeatCount = 3)
        val reverseMap = mapOf(
            "功" to "gsgl",
            "能" to "ngyb",
            "表" to "bnui",
            "一" to "yi"
        )
        // Simulate existing 3-code entry `gsn -> 功能` in base table
        val baseDictByCode = mapOf(
            "gsn" to listOf("功能"),
            "gn" to listOf("功能")
        )
        fun existsInBase(word: String, fullCode: String): Boolean {
            val probes = listOfNotNull(
                fullCode,
                fullCode.takeIf { it.length >= 3 }?.substring(0, 3),
                fullCode.takeIf { it.length >= 2 }?.substring(0, 2),
                if (word.codePointCount(0, word.length) == 2 && fullCode.length >= 4) {
                    "${fullCode[0]}${fullCode[2]}"
                } else null
            )
            return probes.any { c -> word in baseDictByCode[c].orEmpty() }
        }

        // Typing `功` (gs) + `能` (ng) 3 times MUST NOT suggest `功能` because base table already has it!
        repeat(3) {
            assertNull(
                tracker.recordCommittedUnitWithCodeCheck(
                    text = "功",
                    code = "gs",
                    existsInDict = ::existsInBase,
                    isUniqueSingleCharCode = { false },
                    singleCharCodeLookup = { reverseMap[it] }
                )
            )
            assertNull(
                tracker.recordCommittedUnitWithCodeCheck(
                    text = "能",
                    code = "ng",
                    existsInDict = ::existsInBase,
                    isUniqueSingleCharCode = { false },
                    singleCharCodeLookup = { reverseMap[it] }
                )
            )
            tracker.resetWindow()
        }

        // Typing 3-code two-char phrase `功能` (gsn) + single char `表` (bn) 3 times
        // MUST recover `功`/`能` codes from reverse lookup and suggest 3-char phrase `功能表` -> `gnbn`!
        var suggested: com.typefree.core.ime.enhancer.PhraseSuggestion? = null
        repeat(3) {
            tracker.recordCommittedUnitWithCodeCheck(
                text = "功能",
                code = "gsn",
                existsInDict = ::existsInBase,
                isUniqueSingleCharCode = { false },
                singleCharCodeLookup = { reverseMap[it] }
            )
            suggested = tracker.recordCommittedUnitWithCodeCheck(
                text = "表",
                code = "bn",
                existsInDict = ::existsInBase,
                isUniqueSingleCharCode = { false },
                singleCharCodeLookup = { reverseMap[it] }
            )
            tracker.resetWindow()
        }
        assertEquals("功能表", suggested?.word)
        assertEquals("gnbn", suggested?.code)
    }

    @Test
    fun `14_mi10_ultra_xiaohe_completion_suppression_has_more_and_minimal_flypy_toml_self_heal`() {
        val extBFish = "\uD867\uDF7E" // 𩽾
        val dictLines = sequenceOf(
            "---",
            "name: flypy",
            "sort: original",
            "...",
            "和\th",
            "化\th",
            "哈\tha",
            "何必\thb",
            "安\tan",
            "$extBFish\tana",
            "案\tanb",
            "按\tanf",
            "按\tanfn",
            "安防\tanfg",
            "安抚\tanfu",
            "会在\thvzd",
            "汇总\thvzs",
            "会做\thvzo",
            "灰枣\thvzc",
            "丁\tokhguu",
            "百\tokhgbd"
        )
        val index = BriefPrefixIndex.buildFromDictLines(
            mainDictLines = dictLines,
            gt4GuardTwoPrefixes = setOf("ok", "os")
        )
        val port = ScriptedRimePort { raw ->
            when (raw) {
                "h" -> RimeDecodeFrame(
                    rawInput = "h",
                    preedit = "h",
                    candidates = listOf(
                        "和" to "",
                        "化" to "",
                        "哈" to "~a",
                        "何必" to "〔~b〕",
                        "好" to "[~c]",
                        "花" to "(~x)",
                        "海" to "（~d）"
                    ),
                    hasMore = true
                )
                "i" -> RimeDecodeFrame(
                    rawInput = "i",
                    preedit = "i",
                    candidates = listOf("一" to "~b", "以" to "〔~c〕"),
                    hasMore = true
                )
                "an" -> RimeDecodeFrame(
                    rawInput = "an",
                    preedit = "an",
                    candidates = listOf(
                        "安" to "",
                        extBFish to "~a",
                        "案" to "〔~b〕",
                        "按" to "~f"
                    ),
                    hasMore = true
                )
                "anf" -> RimeDecodeFrame(
                    rawInput = "anf",
                    preedit = "anf",
                    candidates = listOf(
                        "按" to "",
                        "安防" to "~g",
                        "安抚" to "〔~u〕"
                    ),
                    hasMore = true
                )
                "hvz" -> RimeDecodeFrame(
                    rawInput = "hvz",
                    preedit = "hvz",
                    candidates = listOf(
                        "会在" to "~d",
                        "汇总" to "~s",
                        "会做" to "~o",
                        "灰枣" to "~c"
                    ),
                    hasMore = true
                )
                "okhg" -> RimeDecodeFrame(
                    rawInput = "okhg",
                    preedit = "okhg",
                    candidates = listOf("丁" to "~uu", "百" to "〔~bd〕"),
                    hasMore = false
                )
                else -> RimeDecodeFrame(rawInput = raw, preedit = raw, candidates = emptyList())
            }
        }
        val coord = TypeFreeKeyCoordinator(
            profile = SchemaProfile.defaultXiaoheFlypy(),
            rimePort = port,
            reverseSplitEngine = ReverseSplitEngine(index),
            naturalContinuationLimit = 3
        )

        // 1) Exact 1-brief (`h`), 2-brief (`an`), 3-brief (`anf`) suppress 100% of `~` completions and clear hasMoreCandidates
        coord.onCharKey('h')
        val hSnap = coord.snapshotUi()
        assertEquals(listOf("和", "化"), hSnap.candidates.map { it.commitText })
        assertFalse("hasMoreCandidates must be false when Rime page already hit suppressed completions", hSnap.hasMoreCandidates)
        coord.reset()

        for (c in "an") coord.onCharKey(c)
        val anSnap = coord.snapshotUi()
        assertEquals(listOf("安"), anSnap.candidates.map { it.commitText })
        assertFalse(anSnap.hasMoreCandidates)
        coord.reset()

        for (c in "anf") coord.onCharKey(c)
        val anfSnap = coord.snapshotUi()
        assertEquals(listOf("按"), anfSnap.candidates.map { it.commitText })
        assertFalse(anfSnap.hasMoreCandidates)
        coord.reset()

        // 2) Single-letter unassigned key (`i`) suppresses 4-code `~` completions
        coord.onCharKey('i')
        val iSnap = coord.snapshotUi()
        assertEquals(emptyList<String>(), iSnap.candidates.map { it.commitText })
        assertFalse(iSnap.hasMoreCandidates)
        coord.reset()

        // 3) Empty 3-code prefix (`hvz`): caps at 3 continuations + clears hasMoreCandidates; disabling toggle suppresses all
        for (c in "hvz") coord.onCharKey(c)
        val hvzSnap = coord.snapshotUi()
        assertEquals(listOf("会在", "汇总", "会做"), hvzSnap.candidates.map { it.commitText })
        assertFalse(hvzSnap.hasMoreCandidates)

        coord.setNaturalContinuationEnabled(false)
        val hvzDisabledSnap = coord.snapshotUi()
        assertEquals(emptyList<String>(), hvzDisabledSnap.candidates.map { it.commitText })
        assertFalse(hvzDisabledSnap.hasMoreCandidates)
        coord.setNaturalContinuationEnabled(true)
        coord.reset()

        // 4) Extended >4-code prefix (`okhg -> 丁 ~uu`) remains unsuppressed regardless of naturalContinuationEnabled
        for (c in "okhg") coord.onCharKey(c)
        assertEquals(listOf("丁", "百"), coord.snapshotUi().candidates.map { it.commitText })
        coord.setNaturalContinuationEnabled(false)
        assertEquals(listOf("丁", "百"), coord.snapshotUi().candidates.map { it.commitText })
        coord.setNaturalContinuationEnabled(true)
        coord.reset()

        // 5) Wildcard backtick (`h``) Tier 3 prefix fallback and PUSH_TOPUP_CODE / SENTENCE_PINYIN remain unaffected
        coord.onCharKey('h')
        coord.onCharKey('`')
        val wildcardCands = coord.snapshotUi().candidates.map { it.commitText }
        assertTrue("Wildcard h` must still derive single-char completions, got $wildcardCands", "哈" in wildcardCands)
        coord.reset()

        val pushCoord = TypeFreeKeyCoordinator(
            profile = SchemaProfile(
                schemaId = "xkjd6",
                displayName = "星空键道6",
                archetype = com.typefree.core.ime.profile.SchemaArchetype.PUSH_TOPUP_CODE,
                maxCodeLength = 0
            ),
            rimePort = port
        )
        pushCoord.onCharKey('h')
        assertTrue("PUSH_TOPUP_CODE must retain Rime completions", pushCoord.snapshotUi().candidates.size > 2)

        // 6) Minimal converted `flypy.schema.yaml` without `max_code_length` + legacy `PUSH_TOPUP_CODE` typefree.toml self-heal
        val minimalConvertedFlypyYaml = """
            schema:
              schema_id: flypy
              name: 小鹤音形
            engine:
              translators:
                - table_translator
            speller:
              alphabet: "abcdefghijklmnopqrstuvwxyz"
              auto_select: true
            translator:
              dictionary: flypy
        """.trimIndent()
        val freshInspected = com.typefree.core.ime.profile.SchemaInspector.inspect(minimalConvertedFlypyYaml)
        assertEquals(com.typefree.core.ime.profile.SchemaArchetype.FIXED_YINXING, freshInspected.archetype)
        assertEquals(4, freshInspected.maxCodeLength)
        assertTrue(freshInspected.reverseSplitEnabled)
        assertTrue(freshInspected.fifthKeyTopCommit)
        assertTrue(freshInspected.autoCommitUniqueFull)

        val staleMisclassifiedToml = """
            schema_id = "flypy"
            display_name = "小鹤音形"
            archetype = "PUSH_TOPUP_CODE"
            max_code_length = 0
            reverse_split_enabled = false
            fifth_key_top_commit = false
            auto_commit_unique_full = false
            direct_commands_enabled = true
        """.trimIndent()
        val healedProfile = com.typefree.core.ime.profile.SchemaInspector.inspect(
            schemaYaml = minimalConvertedFlypyYaml,
            tomlOverrideContent = staleMisclassifiedToml
        )
        assertEquals(com.typefree.core.ime.profile.SchemaArchetype.FIXED_YINXING, healedProfile.archetype)
        assertEquals(4, healedProfile.maxCodeLength)
        assertTrue(healedProfile.reverseSplitEnabled)
        assertTrue(healedProfile.fifthKeyTopCommit)
        assertTrue(healedProfile.autoCommitUniqueFull)
    }
}
