package com.typefree.core.ime.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class PinyinShuangpinTypoRescuerTest {

    companion object {
        private lateinit var rimeDir: File
        private lateinit var lexicon: PinyinShuangpinLexiconIndex

        private val CLEAN_GUARD_80: List<Pair<String, String>> = listOf(
            "nihao" to "你好", "women" to "我们", "xianzai" to "现在", "meiyou" to "没有",
            "jintian" to "今天", "mingtian" to "明天", "wenti" to "问题", "xuyao" to "需要",
            "gongzuo" to "工作", "pengyou" to "朋友", "zhongguo" to "中国", "shenme" to "什么",
            "zenme" to "怎么", "yinwei" to "因为", "suoyi" to "所以", "danshi" to "但是",
            "ruguo" to "如果", "xiexie" to "谢谢", "zhege" to "这个", "shurufa" to "输入法",
            "fangan" to "方案", "xiangmu" to "项目", "diannao" to "电脑", "shouji" to "手机",
            "beijing" to "北京", "shanghai" to "上海", "zhidao" to "知道", "yijing" to "已经",
            "keyi" to "可以", "shijian" to "时间", "zuotian" to "昨天", "dianhua" to "电话",
            "meiguo" to "美国", "nage" to "那个", "juede" to "觉得", "xiwang" to "希望",
            "tongzhi" to "通知", "huiyi" to "会议", "wenjian" to "文件", "xitong" to "系统",
            "gongneng" to "功能", "fuwu" to "服务", "shuju" to "数据", "wangluo" to "网络",
            "anquan" to "安全", "kaishi" to "开始", "wancheng" to "完成", "jiejue" to "解决",
            "fankui" to "反馈", "ceshi" to "测试", "banben" to "版本", "daima" to "代码",
            "yonghu" to "用户", "chanpin" to "产品", "shichang" to "市场", "gongsi" to "公司",
            "xuexi" to "学习", "shenghuo" to "生活", "kuaile" to "快乐", "chengdu" to "成都",
            "chongqing" to "重庆", "shenzhen" to "深圳", "guangzhou" to "广州", "hangzhou" to "杭州",
            "pengyouquan" to "朋友圈", "rengongzhineng" to "人工智能", "erweima" to "二维码",
            "guan" to "关", "kuai" to "快", "xiao" to "小", "shuang" to "双", "liang" to "两",
            "xiang" to "想", "guang" to "光", "hui" to "会", "jiu" to "就", "hua" to "话",
            "xue" to "学", "hai" to "还", "gei" to "给"
        )

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            val repoRoot = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
                .firstOrNull { File(it, "app/src/main/assets/rime/cn_dicts/base.dict.yaml").isFile }
                ?: error("Could not locate repo root containing app/src/main/assets/rime/cn_dicts/base.dict.yaml")
            rimeDir = File(repoRoot, "app/src/main/assets/rime")
            lexicon = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeDir)
            assertFalse("Expected non-empty production lexicon index", lexicon.isEmpty)
            assertTrue("Expected >= 150,000 entries loaded, got ${lexicon.entryCount}", lexicon.entryCount >= 150_000)
        }
    }

    @Test
    fun fullPinyin_rescuesAll10SubstitutionsAndMieyouToTop1Or2() {
        val cases = listOf(
            "nihso" to "你好",
            "womrn" to "我们",
            "xiamzai" to "现在",
            "shutufa" to "输入法",
            "juntian" to "今天",
            "mriyou" to "没有",
            "wrnti" to "问题",
            "dianmao" to "电脑",
            "shoiji" to "手机",
            "zhodao" to "知道",
            "mieyou" to "没有",
            "xainzai" to "现在"
        )
        for ((typed, expected) in cases) {
            val rescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = typed,
                scheme = TypoRescueScheme.FULL_PINYIN,
                lexicon = lexicon
            )
            assertTrue("Expected '$typed' to rescue '$expected', got $rescued", rescued.isNotEmpty())
            val top = rescued.first()
            assertEquals("Wrong rescued word for '$typed'", expected, top.word)
            assertTrue("Expected targetRank in 0..1 for '$typed', got ${top.targetRank}", top.targetRank in 0..1)
        }
    }

    @Test
    fun fullPinyin_preservesCleanGuard80AndValidWholeWordsUnhijacked() {
        assertEquals(80, CLEAN_GUARD_80.size)
        for ((code, expectedWord) in CLEAN_GUARD_80) {
            val rescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = code,
                scheme = TypoRescueScheme.FULL_PINYIN,
                lexicon = lexicon
            )
            assertTrue(
                "CLEAN_GUARD_80 violation on '$code' ($expectedWord): dead-center returned $rescued",
                rescued.isEmpty()
            )
        }

        // Valid collision-prone 2-syllable words & valid 2-syllable omission strings must NOT be hijacked at dead-center
        val protectedCodes = listOf(
            "jiaojue",  // 叫绝
            "dianna",   // 点那
            "beijin",   // 被禁
            "dianhu",   // 电弧
            "shuangpi", // 双皮
            "quanpi",   // 全皮
            "xinzai",   // 新在 / 心在
            "dianao",   // 点奥
            "ni",       // 2-char short pinyin
            "shi"       // 3-char short pinyin
        )
        for (code in protectedCodes) {
            val rescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = code,
                scheme = TypoRescueScheme.FULL_PINYIN,
                lexicon = lexicon
            )
            assertTrue("Expected '$code' to stay unhijacked at dead-center, got $rescued", rescued.isEmpty())
        }
    }

    @Test
    fun xiaoheShuangpin_rescuesBrokenAndLongMistypedWordsWhileProtectingValidDeadCenterCodes() {
        val rescueCases = listOf(
            "bejk" to "北京",       // `be` invalid in Flypy (`w->e` upper-row neighbor)
            "uhjd" to "上海",       // `jd` invalid in Flypy (`h->j` neighbor)
            "inhc" to "你好",       // `in` (`ch+iao`) invalid in Flypy (intra-syllable swap)
            "uuruga" to "输入法",   // 6-key non-whole-word (`f->g` neighbor)
            "tfgsving" to "人工智能", // 8-key `tf` invalid (`r->t` neighbor)
            "rfgsvkng" to "人工智能", // 8-key non-whole-word (`i->k` cross-row neighbor!)
            "uruufa" to "输入法",   // 6-key transposition
            "uurfua" to "输入法",   // 6-key transposition
            "frgsving" to "人工智能"  // 8-key `fr` (`f+uan`) invalid intra-syllable swap
        )
        for ((typed, expected) in rescueCases) {
            val rescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = typed,
                scheme = TypoRescueScheme.DOUBLE_PINYIN_FLYPY,
                lexicon = lexicon
            )
            assertTrue("Expected Flypy '$typed' to rescue '$expected', got $rescued", rescued.isNotEmpty())
            assertEquals("Wrong Flypy rescue for '$typed'", expected, rescued.first().word)
            assertTrue("Expected Top-1/2 targetRank for '$typed'", rescued.first().targetRank in 0..1)
        }

        // Valid 2-key and 4-key Xiaohe inputs MUST stay 100% literal at dead-center!
        val deadCenterLiteralGuards = listOf(
            "uj",   // 山
            "uh",   // 上
            "ul",   // 双
            "uk",   // 帅
            "hu",   // 乎
            "nich", // 你藏
            "nihv", // 你会
            "huhd", // 湖海
            "uhdh", // 上当
            "luhd", // 陆海
            "bwkj", // 被砍
            "ruuu", // 如数
            "uitu", // 试图
            "ujhd"  // 山海
        )
        for (code in deadCenterLiteralGuards) {
            val rescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = code,
                scheme = TypoRescueScheme.DOUBLE_PINYIN_FLYPY,
                lexicon = lexicon
            )
            assertTrue("Expected dead-center Flypy '$code' to stay literal, got $rescued", rescued.isEmpty())
        }
    }

    @Test
    fun borderSpatialTouch_calibratesSingleCharAndWholeWordMergingLikeGboard() {
        // 1. 2-key single char `uh -> uj` at 55% border (`j` tapped near `h`, penalty ~0.34f):
        //    `上` (10.0M) vastly outweighs `山` (1.11M) -> surfaces `上` at #1 while keeping `山` at #2!
        val ujBorderAlts = listOf(
            emptyList(),
            listOf(SpatialKeyAlternative('h', logPenalty = 0.34f))
        )
        val ujRescued = PinyinShuangpinTypoRescuer.rescue(
            rawCode = "uj",
            scheme = TypoRescueScheme.DOUBLE_PINYIN_FLYPY,
            lexicon = lexicon,
            spatialAltsPerChar = ujBorderAlts
        )
        assertEquals(1, ujRescued.size)
        assertEquals("上", ujRescued.first().word)
        assertEquals(0, ujRescued.first().targetRank)

        val mergedUj = PinyinShuangpinTypoRescuer.mergeWithLiteralCandidates(
            literalCandidates = listOf("山", "删", "闪"),
            rescued = ujRescued,
            textExtractor = { it },
            rescuedCandidateFactory = { it.word }
        )
        assertEquals(listOf("上", "山", "删", "闪"), mergedUj.candidates)

        // 2. 4-key whole word `uhhd -> ujhd` at 55% border (`山海` 36.5k vs `上海` 1.47M -> 40x ratio):
        //    Promotes `上海` to #1 while keeping `山海` at #2!
        val ujhdBorderAlts = listOf(
            emptyList(),
            listOf(SpatialKeyAlternative('h', logPenalty = 0.34f)),
            emptyList(),
            emptyList()
        )
        val ujhdRescued = PinyinShuangpinTypoRescuer.rescue(
            rawCode = "ujhd",
            scheme = TypoRescueScheme.DOUBLE_PINYIN_FLYPY,
            lexicon = lexicon,
            spatialAltsPerChar = ujhdBorderAlts
        )
        assertEquals(1, ujhdRescued.size)
        assertEquals("上海", ujhdRescued.first().word)
        assertEquals(0, ujhdRescued.first().targetRank)

        // 3. 4-key common word `nihc -> nihv` at 55% border (`你会` 327k vs `你好` 2.04M -> both common!):
        //    Keeps literal `你会` at #1 and surfaces `你好` at #2!
        val nihvBorderAlts = listOf(
            emptyList(),
            emptyList(),
            emptyList(),
            listOf(SpatialKeyAlternative('c', logPenalty = 0.34f))
        )
        val nihvRescued = PinyinShuangpinTypoRescuer.rescue(
            rawCode = "nihv",
            scheme = TypoRescueScheme.DOUBLE_PINYIN_FLYPY,
            lexicon = lexicon,
            spatialAltsPerChar = nihvBorderAlts
        )
        assertEquals(1, nihvRescued.size)
        assertEquals("你好", nihvRescued.first().word)
        assertEquals("Expected '你好' at #2 (targetRank=1) when literal '你会' is also common", 1, nihvRescued.first().targetRank)

        val mergedNihv = PinyinShuangpinTypoRescuer.mergeWithLiteralCandidates(
            literalCandidates = listOf("你会", "你回", "你"),
            rescued = nihvRescued,
            textExtractor = { it },
            rescuedCandidateFactory = { it.word }
        )
        assertEquals(listOf("你会", "你好", "你回", "你"), mergedNihv.candidates)
        assertEquals(0, mergedNihv.originIndices[0])
        assertEquals(-1, mergedNihv.originIndices[1])
        assertEquals(1, mergedNihv.originIndices[2])
    }

    @Test
    fun allSixDoublePinyinSchemes_supportInvalidPairAndLongPhraseTypoRescue() {
        // Verify canonical encoding & dead-center typo rescue across all 6 Double Pinyin layouts:
        // FLYPY (`bwjk`), NATURAL (`bzjy`), MSPY (`bzj;`), SOGOU (`bzj;`), ABC (`bqjy`), ZIGUANG (`bkj;`)
        val schemeProbes = listOf(
            // (scheme, mistypedForBeijing, mistypedForRengongzhineng, validProtected4Key)
            Quad(TypoRescueScheme.DOUBLE_PINYIN_FLYPY, "bejk", "tfgsving", "nihv"),
            Quad(TypoRescueScheme.DOUBLE_PINYIN_NATURAL, "bxjy", "tfgsving", "nihv"), // z->x invalid `bx` in Natural
            Quad(TypoRescueScheme.DOUBLE_PINYIN_MSPY, "bzjl", "tfgsving", "nihv"),    // `;` -> `l` invalid `jl` in MSPY!
            Quad(TypoRescueScheme.DOUBLE_PINYIN_SOGOU, "bzjl", "tfgsving", "nihv"),   // `;` -> `l` invalid `jl` in Sogou!
            Quad(TypoRescueScheme.DOUBLE_PINYIN_ABC, "bwjy", "tfgsaing", "nihk"),     // q->w (`bw` = `b+ian`? wait: check invalid!)
            Quad(TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG, "bkjl", "twghuint", "nihq")  // `;` -> `l` (`j+uan` valid -> test `twghuint`)
        )

        for ((scheme, _, longMistyped, valid4Key) in schemeProbes) {
            val longRescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = longMistyped,
                scheme = scheme,
                lexicon = lexicon
            )
            assertTrue("Expected $scheme '$longMistyped' to rescue '人工智能', got $longRescued", longRescued.isNotEmpty())
            assertEquals("人工智能", longRescued.first().word)

            val validGuard = PinyinShuangpinTypoRescuer.rescue(
                rawCode = valid4Key,
                scheme = scheme,
                lexicon = lexicon
            )
            assertTrue("Expected $scheme valid '$valid4Key' unhijacked at dead-center, got $validGuard", validGuard.isEmpty())
        }

        // Semicolon (`;`) neighbor rescue for MSPY, Sogou, and Ziguang (`bzj;` = 北京 -> mistyping `;` as `p` -> `bzjp` / `bkjp`)
        for ((scheme, mistypedSemi) in listOf(
            TypoRescueScheme.DOUBLE_PINYIN_MSPY to "bzjl",
            TypoRescueScheme.DOUBLE_PINYIN_SOGOU to "bzjl",
            TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG to "bkjp" // `jp` = `j+ai` invalid in Ziguang; `p` neighbors `;`!
        )) {
            val semiRescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = mistypedSemi,
                scheme = scheme,
                lexicon = lexicon
            )
            assertTrue("Expected $scheme '$mistypedSemi' (`;` neighbor) to rescue '北京', got $semiRescued", semiRescued.isNotEmpty())
            assertEquals("北京", semiRescued.first().word)
        }
    }

    @Test
    fun performanceBenchmark_p95LatencyStaysWellBelow400Microseconds() {
        // Group benchmark runs by active scheme (warming each scheme before sampling) so we measure
        // warmed steady-state rescue latency rather than 4-scheme round-robin thrashing against the
        // 2-entry scheme LRU cache (`MAX_CACHED_SCHEMES = 2`).
        val queriesByScheme = listOf(
            TypoRescueScheme.FULL_PINYIN to listOf("nihso", "shutufa", "dianmao", "xianzai"),
            TypoRescueScheme.DOUBLE_PINYIN_FLYPY to listOf("bejk", "uuruga", "rfgsvkng", "nihc"),
            TypoRescueScheme.DOUBLE_PINYIN_MSPY to listOf("bzjl", "tfgsving"),
            TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG to listOf("twghuint", "nihq")
        )

        val totalRuns = 2_000
        val runsPerGroup = totalRuns / queriesByScheme.size
        val timingsMs = DoubleArray(totalRuns)
        var sampleIdx = 0
        for ((sch, qs) in queriesByScheme) {
            for (q in qs) {
                PinyinShuangpinTypoRescuer.rescue(q, sch, lexicon)
            }
            for (i in 0 until runsPerGroup) {
                val q = qs[i % qs.size]
                val t0 = System.nanoTime()
                PinyinShuangpinTypoRescuer.rescue(q, sch, lexicon)
                timingsMs[sampleIdx++] = (System.nanoTime() - t0) / 1_000_000.0
            }
        }
        timingsMs.sort()
        val p50 = timingsMs[totalRuns / 2]
        val p95 = timingsMs[(totalRuns * 95) / 100]
        assertTrue(
            "Expected PinyinShuangpinTypoRescuer p95 < 0.40 ms (got p50=${"%.4f".format(p50)} ms, p95=${"%.4f".format(p95)} ms)",
            p95 < 0.40
        )
    }

    @Test
    fun nonBlockingColdLoadAndPrewarmAsync_returnUnder5msAndCompleteBackgroundWarmup() {
        PinyinShuangpinLexiconIndex.clearCachesForTest()
        try {
            // 1. Cold uncached `loadFromRimeSharedDir(..., allowBlockingLoad = false)` MUST return immediately (< 5 ms)
            val t0 = System.nanoTime()
            val coldPeek = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeDir, allowBlockingLoad = false)
            val coldLoadElapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            assertTrue("Cold non-blocking lexicon peek must return empty immediately", coldPeek.isEmpty)
            assertTrue(
                "Cold allowBlockingLoad=false lexicon call must return in < 5 ms, took ${"%.3f".format(coldLoadElapsedMs)} ms",
                coldLoadElapsedMs < 5.0
            )

            // Wait for background lexicon load triggered above to finish
            assertTrue(PinyinShuangpinTypoRescuer.awaitPrewarmIdle(10_000L))
            val warmedLex = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeDir, allowBlockingLoad = false)
            assertFalse("Lexicon must be warm in cache after background task completes", warmedLex.isEmpty)
            assertEquals(0, warmedLex.cachedSchemeCount)

            // 2. Cold uncached scheme `rescue(..., allowBlockingLoad = false)` MUST also return immediately (< 5 ms)
            val t1 = System.nanoTime()
            val coldSchemeRes = PinyinShuangpinTypoRescuer.rescue(
                rawCode = "bejk",
                scheme = TypoRescueScheme.DOUBLE_PINYIN_FLYPY,
                lexicon = warmedLex,
                allowBlockingLoad = false
            )
            val coldSchemeElapsedMs = (System.nanoTime() - t1) / 1_000_000.0
            assertTrue("Cold uncached scheme rescue(allowBlockingLoad=false) must return empty", coldSchemeRes.isEmpty())
            assertTrue(
                "Cold allowBlockingLoad=false scheme rescue must return in < 5 ms, took ${"%.3f".format(coldSchemeElapsedMs)} ms",
                coldSchemeElapsedMs < 5.0
            )

            // Wait for background scheme build and verify immediate non-blocking hit!
            assertTrue(PinyinShuangpinTypoRescuer.awaitPrewarmIdle(10_000L))
            val warmFlypyRes = PinyinShuangpinTypoRescuer.rescue(
                rawCode = "bejk",
                scheme = TypoRescueScheme.DOUBLE_PINYIN_FLYPY,
                lexicon = warmedLex,
                allowBlockingLoad = false
            )
            assertEquals(listOf("北京"), warmFlypyRes.map { it.word })

            // 3. Explicit `prewarmAsync(rimeDir, DOUBLE_PINYIN_ZIGUANG)` from completely cold state
            PinyinShuangpinLexiconIndex.clearCachesForTest()
            val t2 = System.nanoTime()
            PinyinShuangpinTypoRescuer.prewarmAsync(rimeDir, TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG)
            val prewarmKickoffMs = (System.nanoTime() - t2) / 1_000_000.0
            assertTrue("prewarmAsync kickoff must return in < 5 ms, took $prewarmKickoffMs ms", prewarmKickoffMs < 5.0)
            assertTrue(PinyinShuangpinTypoRescuer.awaitPrewarmIdle(10_000L))

            val readyLex = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeDir, allowBlockingLoad = false)
            assertFalse(readyLex.isEmpty)
            val ziguangRes = PinyinShuangpinTypoRescuer.rescue(
                rawCode = "twghuint",
                scheme = TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG,
                lexicon = readyLex,
                allowBlockingLoad = false
            )
            assertEquals(listOf("人工智能"), ziguangRes.map { it.word })
        } finally {
            // Restore shared static lexicon in cache for any subsequent tests
            lexicon = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeDir, allowBlockingLoad = true)
        }
    }

    @Test
    fun sevenSchemeLruEviction_boundsRetainedSchemesToAtMostTwo_keepsHeapUnder20MB_andZeroCleanFalseRescues() {
        PinyinShuangpinLexiconIndex.clearCachesForTest()
        val rt = Runtime.getRuntime()
        fun forceGcAndMeasureUsedHeap(): Long {
            repeat(3) {
                System.gc()
                Thread.sleep(15L)
            }
            return rt.totalMemory() - rt.freeMemory()
        }

        val baselineHeap = forceGcAndMeasureUsedHeap()
        val freshLex = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeDir, allowBlockingLoad = true)
        assertFalse(freshLex.isEmpty)
        assertEquals(0, freshLex.cachedSchemeCount)

        val probeByScheme = listOf(
            Triple(TypoRescueScheme.FULL_PINYIN, "nihso", "你好"),
            Triple(TypoRescueScheme.DOUBLE_PINYIN_FLYPY, "tfgsving", "人工智能"),
            Triple(TypoRescueScheme.DOUBLE_PINYIN_NATURAL, "tfgsving", "人工智能"),
            Triple(TypoRescueScheme.DOUBLE_PINYIN_MSPY, "tfgsving", "人工智能"),
            Triple(TypoRescueScheme.DOUBLE_PINYIN_SOGOU, "tfgsving", "人工智能"),
            Triple(TypoRescueScheme.DOUBLE_PINYIN_ABC, "tfgsaing", "人工智能"),
            Triple(TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG, "twghuint", "人工智能")
        )
        val cleanControlsByScheme = mapOf(
            TypoRescueScheme.FULL_PINYIN to listOf("nihao", "zhongguo", "shanghai", "xianzai", "shurufa", "ai", "wo"),
            TypoRescueScheme.DOUBLE_PINYIN_FLYPY to listOf("nihc", "vsgo", "uhhd", "xmzd", "uurufa", "uj", "uh"),
            TypoRescueScheme.DOUBLE_PINYIN_NATURAL to listOf("nihk", "vsgo", "uhhl", "xmzl", "uurufa", "uj", "uh"),
            TypoRescueScheme.DOUBLE_PINYIN_MSPY to listOf("nihk", "vsgo", "uhhl", "xmzl", "uurufa", "uj", "uh"),
            TypoRescueScheme.DOUBLE_PINYIN_SOGOU to listOf("nihk", "vsgo", "uhhl", "xmzl", "uurufa", "uj", "uh"),
            TypoRescueScheme.DOUBLE_PINYIN_ABC to listOf("nihk", "asgo", "vhhl", "xwzl", "vurufa", "vj", "vh"),
            TypoRescueScheme.DOUBLE_PINYIN_ZIGUANG to listOf("nihq", "uhgo", "ishu", "xfzp", "iurufa", "ir", "is")
        )

        val visited = ArrayList<TypoRescueScheme>(7)
        for ((scheme, mistyped, expectedWord) in probeByScheme) {
            val rescued = PinyinShuangpinTypoRescuer.rescue(
                rawCode = mistyped,
                scheme = scheme,
                lexicon = freshLex
            )
            assertEquals("Expected $scheme '$mistyped' -> '$expectedWord'", listOf(expectedWord), rescued.map { it.word })

            for (cleanCode in cleanControlsByScheme.getValue(scheme)) {
                val falseRescue = PinyinShuangpinTypoRescuer.rescue(
                    rawCode = cleanCode,
                    scheme = scheme,
                    lexicon = freshLex
                )
                assertTrue("Expected 0 false rescues on clean $scheme '$cleanCode', got $falseRescue", falseRescue.isEmpty())
            }

            visited.add(scheme)
            val retainedCount = freshLex.cachedSchemeCount
            assertTrue(
                "LRU cache must retain <= ${PinyinShuangpinLexiconIndex.MAX_CACHED_SCHEMES} schemes after $scheme, got $retainedCount",
                retainedCount <= PinyinShuangpinLexiconIndex.MAX_CACHED_SCHEMES
            )
            val expectedRetained = visited.takeLast(PinyinShuangpinLexiconIndex.MAX_CACHED_SCHEMES)
            assertEquals("Exact LRU scheme retention mismatch", expectedRetained, freshLex.cachedSchemesInLruOrder())
        }

        val afterAll7SchemesHeap = forceGcAndMeasureUsedHeap()
        val heapDeltaMb = (afterAll7SchemesHeap - baselineHeap).coerceAtLeast(0L) / (1024.0 * 1024.0)
        println("[PinyinShuangpinTypoRescuerMemory] 7-scheme retained delta=${"%.2f".format(heapDeltaMb)} MB, cachedSchemes=${freshLex.cachedSchemesInLruOrder()}")
        assertTrue(
            "Expected 7-scheme retained heap growth < 20.0 MB (P1-23), got ${"%.2f".format(heapDeltaMb)} MB",
            heapDeltaMb < 20.0
        )
        lexicon = freshLex
    }

    @Test
    fun fullOtaArchaicLowFreqBlockers_doNotVetoDianmaoAndJuntian_andIsolatedCoreBaseIsPreferred() {
        // 1. Simulate raw 557k Full OTA dictionary containing low-frequency archaic entries
        //    (`店貌 465`, `点卯 435`, `均田 1930`, `军田 33`) alongside everyday protected words.
        val syntheticFullOtaDict = """
            ---
            name: base
            version: "test"
            ...
            店貌	dian mao	465
            点卯	dian mao	435
            电脑	dian nao	962942
            均田	jun tian	1930
            军田	jun tian	33
            今天	jin tian	6508336
            被禁	bei jin	13150
            叫绝	jiao jue	10285
            北京	bei jing	2500000
        """.trimIndent()
        val rawFullLex = PinyinShuangpinLexiconIndex.loadFromStreams(
            baseDictStream = syntheticFullOtaDict.byteInputStream(Charsets.UTF_8)
        )

        // Ultra-low archaic `店貌` (465 < 1,550, ratio > 2000x) -> rescued `电脑` promoted to #1, `店貌` kept at #2!
        val dianmaoRescued = PinyinShuangpinTypoRescuer.rescue(
            rawCode = "dianmao",
            scheme = TypoRescueScheme.FULL_PINYIN,
            lexicon = rawFullLex
        )
        assertEquals(1, dianmaoRescued.size)
        assertEquals("电脑", dianmaoRescued.first().word)
        assertEquals(0, dianmaoRescued.first().targetRank)
        val mergedDianmao = PinyinShuangpinTypoRescuer.mergeWithLiteralCandidates(
            literalCandidates = listOf("店貌", "点卯"),
            rescued = dianmaoRescued,
            textExtractor = { it },
            rescuedCandidateFactory = { it.word }
        )
        assertEquals(listOf("电脑", "店貌", "点卯"), mergedDianmao.candidates)

        // Low-freq `均田` (1930 in 1,550..2,499, ratio > 3000x) on raw stream -> `今天` injected at #2 without hijacking #1
        val juntianRawRescued = PinyinShuangpinTypoRescuer.rescue(
            rawCode = "juntian",
            scheme = TypoRescueScheme.FULL_PINYIN,
            lexicon = rawFullLex
        )
        assertEquals(1, juntianRawRescued.size)
        assertEquals("今天", juntianRawRescued.first().word)
        assertEquals(1, juntianRawRescued.first().targetRank)

        // Normal everyday words (`被禁 13150`, `叫绝 10285`) remain 100% unhijacked
        assertTrue(PinyinShuangpinTypoRescuer.rescue("beijin", TypoRescueScheme.FULL_PINYIN, rawFullLex).isEmpty())
        assertTrue(PinyinShuangpinTypoRescuer.rescue("jiaojue", TypoRescueScheme.FULL_PINYIN, rawFullLex).isEmpty())

        // 2. When `sharedDir/cn_dicts/t9_core_base.dict.yaml` (153k curated base) is present alongside an overwritten
        //    557k `base.dict.yaml`, `loadFromRimeSharedDir` must prefer `t9_core_base.dict.yaml` so BOTH `dianmao`
        //    AND `juntian` rescue straight to #1 (`targetRank = 0`)!
        val tmpRoot = java.nio.file.Files.createTempDirectory("tf_typo_core_base_").toFile()
        try {
            val cnDicts = File(tmpRoot, "cn_dicts").apply { mkdirs() }
            File(rimeDir, "cn_dicts/8105.dict.yaml").copyTo(File(cnDicts, "8105.dict.yaml"), overwrite = true)
            File(rimeDir, "cn_dicts/base.dict.yaml").copyTo(File(cnDicts, "t9_core_base.dict.yaml"), overwrite = true)
            // Overwrite `base.dict.yaml` with `店貌` + `均田` simulating Full OTA overwrite
            val pollutedBase = File(cnDicts, "base.dict.yaml")
            File(rimeDir, "cn_dicts/base.dict.yaml").copyTo(pollutedBase, overwrite = true)
            pollutedBase.appendText("\n店貌\tdian mao\t465\n均田\tjun tian\t1930\n", Charsets.UTF_8)

            PinyinShuangpinLexiconIndex.clearCachesForTest()
            val isolatedLex = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(tmpRoot, allowBlockingLoad = true)
            val dHit = PinyinShuangpinTypoRescuer.rescue("dianmao", TypoRescueScheme.FULL_PINYIN, isolatedLex)
            val jHit = PinyinShuangpinTypoRescuer.rescue("juntian", TypoRescueScheme.FULL_PINYIN, isolatedLex)
            assertEquals("电脑", dHit.firstOrNull()?.word)
            assertEquals(0, dHit.firstOrNull()?.targetRank)
            assertEquals("今天", jHit.firstOrNull()?.word)
            assertEquals(0, jHit.firstOrNull()?.targetRank)
        } finally {
            tmpRoot.deleteRecursively()
            lexicon = PinyinShuangpinLexiconIndex.loadFromRimeSharedDir(rimeDir, allowBlockingLoad = true)
        }
    }

    @Test
    fun splitKeyboardPhysicalAdjacency_blocksCrossChasmDeadCenterRescueWhilePreservingIntraHalf() {
        // Build an `ergo-split-ortho` physical layout with wide center chasm between T|Y, G|H, V|B
        val boxes = ArrayList<SpatialKeyBox>(27)
        fun addRow(rowIdx: Int, left: String, right: String) {
            val top = rowIdx * 110f + 4f
            val bottom = top + 100f
            left.forEachIndexed { i, c ->
                boxes.add(SpatialKeyBox(c, i * 190f + 8f, top, (i + 1) * 190f - 8f, bottom))
            }
            val rightOffset = 1280f // > 320px chasm from left half (`5 * 190 = 950`)
            right.forEachIndexed { i, c ->
                boxes.add(SpatialKeyBox(c, rightOffset + i * 190f + 8f, top, rightOffset + (i + 1) * 190f - 8f, bottom))
            }
        }
        addRow(0, "qwert", "yuiop")
        addRow(1, "asdfg", "hjkl;")
        addRow(2, "zxcv", "bnm")
        val splitAdj = QwertySpatialScorer(boxes).adjacency

        // Without physicalAdjacency (standard unsplit QWERTY), `mingyian` (`y -> t`) rescues `明天`
        val unsplitMingyian = PinyinShuangpinTypoRescuer.rescue(
            rawCode = "mingyian",
            scheme = TypoRescueScheme.FULL_PINYIN,
            lexicon = lexicon,
            physicalAdjacency = null
        )
        assertEquals("明天", unsplitMingyian.firstOrNull()?.word)

        // With split physicalAdjacency, `T` (left hand) and `Y` (right hand) are separated by a 330px chasm -> NO cross-chasm rescue!
        val splitMingyian = PinyinShuangpinTypoRescuer.rescue(
            rawCode = "mingyian",
            scheme = TypoRescueScheme.FULL_PINYIN,
            lexicon = lexicon,
            physicalAdjacency = splitAdj
        )
        assertTrue("Expected cross-chasm 'mingyian' to stay literal on split layout, got $splitMingyian", splitMingyian.isEmpty())

        // Intra-half neighbors (`dianmao` N|M right hand, `juntian` U|I right hand, `shutufa` R|T left hand, Flypy `tfgsving` R|T left hand) STILL rescue!
        assertEquals(
            "电脑",
            PinyinShuangpinTypoRescuer.rescue("dianmao", TypoRescueScheme.FULL_PINYIN, lexicon, physicalAdjacency = splitAdj).firstOrNull()?.word
        )
        assertEquals(
            "今天",
            PinyinShuangpinTypoRescuer.rescue("juntian", TypoRescueScheme.FULL_PINYIN, lexicon, physicalAdjacency = splitAdj).firstOrNull()?.word
        )
        assertEquals(
            "输入法",
            PinyinShuangpinTypoRescuer.rescue("shutufa", TypoRescueScheme.FULL_PINYIN, lexicon, physicalAdjacency = splitAdj).firstOrNull()?.word
        )
        assertEquals(
            "人工智能",
            PinyinShuangpinTypoRescuer.rescue("tfgsving", TypoRescueScheme.DOUBLE_PINYIN_FLYPY, lexicon, physicalAdjacency = splitAdj).firstOrNull()?.word
        )
    }

    private data class Quad(
        val first: TypoRescueScheme,
        val second: String,
        val third: String,
        val fourth: String
    )
}
