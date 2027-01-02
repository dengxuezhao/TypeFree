package com.typefree.core.ime.lexicon

import com.typefree.core.ime.lexicon.T9SupplementalDigitIndex.SupplementalCandidateTag
import com.typefree.core.ime.lexicon.T9SupplementalDigitIndex.T9CoreCodeGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.CRC32
import kotlin.random.Random

class T9SupplementalDigitIndexTest {

    private data class MockRimeCand(
        val text: String,
        val comment: String = "",
        val isSupplementalExact: Boolean = false,
        val canonicalPinyin: String? = null,
        val consumedDigitLen: Int = 0
    )

    @Test
    fun `binary serialization mmap and byte-buffer readers handle over-20-digit long phrases without truncation`() {
        val tempDir = Files.createTempDirectory("t9-supp-idx-test-").toFile()
        try {
            val coreFile = File(tempDir, "t9_core_base.dict.yaml")
            val userFile = File(tempDir, "user_custom.dict.yaml")
            val directFile = File(tempDir, "cn_en_t9.txt")
            val extFile = File(tempDir, "ext.dict.yaml")
            val indexFile = File(tempDir, T9SupplementalDigitIndex.DEFAULT_INDEX_FILENAME)

            coreFile.writeText(
                """
                ---
                name: t9_core_base
                version: "1.0"
                sort: by_weight
                ...
                什么	shen me	14000000
                人工智能	ren gong zhi neng	850000
                实事求是	shi shi qiu shi	320000
                知识	zhi shi	650000
                单	shan	12000
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )

            userFile.writeText(
                """
                ---
                name: user_custom
                version: "1.0"
                ...
                团队专有词	tuan dui zhuan you ci	90000
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )

            directFile.writeText(
                """
                # Rime table
                USB接口	872543568	900000
                WiFi密码	94346462	900000
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )

            // Include short, medium, foreign middle-dot (`·`), and >20-digit (21..59 digits) phrases,
            // plus duplicates, core-high-rank overlaps, and noise lines that must be rejected.
            extFile.writeText(
                """
                ---
                name: ext
                version: "2026-06-30"
                sort: by_weight
                ...
                阿贝尔奖	a bei er jiang	1200
                阿贝尔奖	a bei er jiang	1650
                阿拔斯王朝	a ba si wang chao	1100
                阿诺德·施瓦辛格	a nuo de shi wa xin ge	1450
                中华人民共和国民法典	zhong hua ren min gong he guo min fa dian	1750
                阿奇霉素氯化钠注射液	a qi mei su lv hua na zhu she ye	1380
                超长九键扩展专有词条零截断回归验证探针	chao chang jiu jian kuo zhan zhuan you ci tiao ling jie duan hui gui yan zheng tan zhen	1800
                人工智能	ren gong zhi neng	100
                团队专有词	tuan dui zhuan you ci	500
                啊啊啊啊啊啊	a a a a a a	100
                单字	dan	100
                纯权重无拼音词条	1200
                单	dan	500
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )

            val expectedSig = T9SupplementalDigitIndex.computeSourceSignature(
                extendedDictFiles = listOf(extFile),
                coreBaseDictFiles = listOf(coreFile),
                userCoreDictFiles = listOf(userFile),
                directCodeFiles = listOf(directFile)
            )

            T9SupplementalDigitIndex.buildToFile(
                targetFile = indexFile,
                extendedDictFiles = listOf(extFile),
                coreBaseDictFiles = listOf(coreFile),
                userCoreDictFiles = listOf(userFile),
                directCodeFiles = listOf(directFile),
                sourceSignature = expectedSig
            )

            assertTrue("Index file must exist and be non-empty", indexFile.isFile && indexFile.length() > 64L)
            assertFalse(
                "No leftover .tmp file may remain after atomic buildToFile",
                tempDir.listFiles().orEmpty().any { it.name.endsWith(".tmp") }
            )
            assertEquals(expectedSig, T9SupplementalDigitIndex.peekSourceSignature(indexFile))
            assertNull(T9SupplementalDigitIndex.openIfSignatureMatches(indexFile, "stale-sig"))

            val mmapIndex = T9SupplementalDigitIndex.openMmap(indexFile)
            val byteIndex = T9SupplementalDigitIndex.openBytes(indexFile)

            for (idx in listOf(mmapIndex, byteIndex)) {
                assertEquals(expectedSig, idx.sourceSignature)
                // Only the 6 valid non-core extended phrases should be indexed (deduped阿贝尔奖=1650).
                assertEquals(6, idx.totalEntries)
                assertTrue("maxDigitLength (${idx.maxDigitLength}) must exceed 50 digits", idx.maxDigitLength >= 55)

                // 1. Deduplicated weight max kept (1650 > 1200)
                val abelDigits = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits("a bei er jiang"))
                val abelHits = idx.lookupExact(abelDigits)
                assertEquals(1, abelHits.size)
                assertEquals("阿贝尔奖", abelHits[0].word)
                assertEquals("a bei er jiang", abelHits[0].normalizedPinyin)
                assertEquals(1650, abelHits[0].weight)
                assertEquals(abelDigits.length, abelHits[0].digitLength)

                // 2. High-ranked core entry ("人工智能") & user dict entry ("团队专有词") excluded from supplement
                val aiDigits = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits("ren gong zhi neng"))
                assertTrue(idx.lookupExact(aiDigits).isEmpty())
                val teamDigits = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits("tuan dui zhuan you ci"))
                assertTrue(idx.lookupExact(teamDigits).isEmpty())

                // 3. Foreign transliterated name with middle dot (`·`) -> 16 digits + >20-digit middle-dot name (23 digits)
                val arnoldDigits = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits("a nuo de shi wa xin ge"))
                assertEquals(16, arnoldDigits.length)
                val arnoldHits = idx.lookupExact(arnoldDigits)
                assertEquals(listOf("阿诺德·施瓦辛格"), arnoldHits.map { it.word })

                // 4. 10-char proper noun -> 32 digits (>20 digits, zero 64-bit truncation!)
                val civilCodeDigits = requireNotNull(
                    T9SupplementalDigitIndex.pinyinToT9Digits("zhong hua ren min gong he guo min fa dian")
                )
                assertEquals(32, civilCodeDigits.length)
                val civilHits = idx.lookupExact(civilCodeDigits)
                assertEquals(listOf("中华人民共和国民法典"), civilHits.map { it.word })
                assertEquals(32, civilHits[0].digitLength)
                // 20-digit truncated prefix MUST NOT match the 32-digit entry!
                assertTrue(idx.lookupExact(civilCodeDigits.take(20)).isEmpty())

                // 5. 10-char medical compound with `lv` -> 28 digits
                val medDigits = requireNotNull(
                    T9SupplementalDigitIndex.pinyinToT9Digits("a qi mei su lv hua na zhu she ye")
                )
                assertTrue(medDigits.length > 20)
                assertEquals(listOf("阿奇霉素氯化钠注射液"), idx.lookupExact(medDigits).map { it.word })

                // 6. 17-char ultra-long probe -> 59 digits
                val ultraDigits = requireNotNull(
                    T9SupplementalDigitIndex.pinyinToT9Digits(
                        "chao chang jiu jian kuo zhan zhuan you ci tiao ling jie duan hui gui yan zheng tan zhen"
                    )
                )
                assertTrue("Expected >50 digits, got ${ultraDigits.length}", ultraDigits.length > 50)
                assertEquals(listOf("超长九键扩展专有词条零截断回归验证探针"), idx.lookupExact(ultraDigits).map { it.word })
            }

            // Verify corrupted trailer is caught cleanly
            val rawBytes = Files.readAllBytes(indexFile.toPath())
            rawBytes[rawBytes.size - 1] = (rawBytes[rawBytes.size - 1].toInt() xor 0xFF).toByte()
            var threwOnCorrupt = false
            try {
                T9SupplementalDigitIndex.fromByteArray(rawBytes)
            } catch (_: IOException) {
                threwOnCorrupt = true
            }
            assertTrue("Corrupt trailer sentinel must throw IOException", threwOnCorrupt)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `locked-syllable prefix filtering enforces exact syllable boundaries and lu vs lv contrast`() {
        // Construct colliding entries sharing the exact same T9 digit sequences:
        // 1) "6442664" -> "ni hao mi" (64-426-64) vs "mi gao ni" (64-426-64) vs "nin ao mi" (646-26-64)!
        //    Wait: check "646-26-64" = "6462664" vs "64-626-64" = "6462664"!
        //    YES! "ni nao mi" = 64 + 626 + 64 = "6462664", AND "nin ao mi" = 646 + 26 + 64 = "6462664",
        //    AND "mi mao ni" = 64 + 626 + 64 = "6462664"!
        //    All three map to the EXACT same 7 digits "6462664"!
        // 2) "585464" -> "lv ling" (58-5464) vs "lu ling" (58-5464)!
        // 3) "583546" -> "lve lin" / "lue lin" (583-546)!
        val bytes = T9SupplementalDigitIndex.buildFromEntriesToBytes(
            extendedEntries = listOf(
                Triple("迷猫泥", "mi mao ni", 1500),
                Triple("您奥秘", "nin ao mi", 1400),
                Triple("泥脑迷", "ni nao mi", 1200),
                Triple("绿岭", "lü ling", 1100),
                Triple("鹿岭", "lu ling", 1300),
                Triple("略林", "lue lin", 1250),
                Triple("知书达礼", "zhi shu da li", 1600),
                Triple("自述大理", "zi shu da li", 1650) // "zi" = 94, "zhi" = 944 (different length), let's add "yi an da li" = 94-26-32-54 vs "zhan da li" = 9426-32-54!
            ) + listOf(
                Triple("一按大理", "yi an da li", 1700), // 94 + 26 + 32 + 54 = 94263254
                Triple("占大理", "zhan da li", 1500)    // 9426 + 32 + 54 = 94263254
            )
        )
        val index = T9SupplementalDigitIndex.fromByteArray(bytes)

        // Unlocked "6462664" returns all three colliding words sorted by weight DESC
        val all6462664 = index.lookupExact("6462664")
        assertEquals(listOf("迷猫泥", "您奥秘", "泥脑迷"), all6462664.map { it.word })

        // Locked "ni'" + unlocked "62664" MUST match ONLY "泥脑迷" ("ni nao mi"),
        // NEVER "迷猫泥" ("mi ...") and NEVER syllable-boundary false-prefix "您奥秘" ("nin ...")!
        val lockedNi1 = index.lookupLocked(lockedSyllables = listOf("ni'"), unlockedDigits = "62664")
        assertEquals(listOf("泥脑迷"), lockedNi1.map { it.word })

        // Equivalent raw T9 mixed code "ni'62664" and full-digit + locked list
        assertEquals(listOf("泥脑迷"), index.lookupExact("ni'62664").map { it.word })
        assertEquals(listOf("泥脑迷"), index.lookupExact("6462664", lockedSyllables = listOf("ni'")).map { it.word })

        // Multi-syllable lock "ni'nao" + unlocked "64"
        assertEquals(listOf("泥脑迷"), index.lookupExact("ni'nao'64").map { it.word })
        assertEquals(listOf("您奥秘"), index.lookupLocked(listOf("nin", "ao"), "64").map { it.word })

        // `lu` vs `lv` (`lü`) strict phonemic contrast on "585464"
        assertEquals(listOf("鹿岭", "绿岭"), index.lookupExact("585464").map { it.word })
        assertEquals(listOf("绿岭"), index.lookupLocked(listOf("lv'"), "5464").map { it.word })
        assertEquals(listOf("绿岭"), index.lookupExact("lü'5464").map { it.word })
        assertEquals(listOf("鹿岭"), index.lookupLocked(listOf("lu"), "5464").map { it.word })

        // `lue` vs `lve` orthographic equivalence on "583546"
        val lveHitsFromLue = index.lookupLocked(listOf("lue'"), "546")
        val lveHitsFromLve = index.lookupLocked(listOf("lve'"), "546")
        assertEquals(listOf("略林"), lveHitsFromLue.map { it.word })
        assertEquals(listOf("略林"), lveHitsFromLve.map { it.word })
        assertEquals("lve lin", lveHitsFromLue[0].normalizedPinyin)

        // Consonant initial lock ("zh'" on "94263254" -> "zh'263254" matches "zhan da li", NOT "yi an da li"!)
        assertEquals(listOf("一按大理", "占大理"), index.lookupExact("94263254").map { it.word })
        assertEquals(listOf("占大理"), index.lookupExact("zh'263254").map { it.word })
    }

    @Test
    fun `guarded candidate merger protects Top-3 and keyed core encodings while rescuing 0-full-span and slots 4-5`() {
        val bytes = T9SupplementalDigitIndex.buildFromEntriesToBytes(
            coreBaseEntries = listOf(
                Triple("手机", "shou ji", 8000000),
                Triple("收集", "shou ji", 900000),
                Triple("手记", "shou ji", 850000),
                Triple("授记", "shou ji", 12000),
                Triple("受激", "shou ji", 45000),
                Triple("熟记", "shu ji", 45000),
                Triple("实事求是", "shi shi qiu shi", 320000),
                Triple("阿爸", "a ba", 25000) // Short 2-char core word ("2222"), NOT full-code for 11-digit query!
            ),
            userCoreEntries = listOf(
                Triple("私募基金", "si mu ji jin", 90000)
            ),
            directCoreCodes = listOf(
                "USB接口" to "872543568",
                "WiFi密码" to "94346462"
            ),
            extendedEntries = listOf(
                Triple("斯慕吉", "si mu ji", 1600),   // "746854" collides with "手机"
                Triple("日暮篱", "ri mu li", 1500),   // "746854" collides with "手机"
                Triple("阿贝尔奖", "a bei er jiang", 1700), // "22233754264" (11 digits)
                Triple("世事秋时", "shi shi qiu shi", 1400), // "744744748744" / collides if full code, NOT abbrev
                Triple("四喜丸子", "si xi wan zi", 1300),    // "749492694"
                Triple("优速必接口", "you su bi jie kou", 1200) // "9687824543568" (distinct), let's also add an exact collision for "872543568": "图萨比接口"? "tu sa bi jie kou" = 88-72-24-543-568 (11d); "wu sa jie kou" = 98-72-543-568; "tu pa jie kou" = 8-72-543-568 -> "tu"(88) no, "u" doesn't exist, "ta sa jie kou"? '8'=t,u,v -> "tu"(88), "ta"(82), so 8-7-2 is T-S-A! In Pinyin: "ta qi jie kou" = 82-74... wait: "872543568" = "87-25-43-568" -> "tu"(88), "wu"(98)... no valid Mandarin syllable starts with "87"! Only USB (`cn_en_t9`) has "872"!
            ) + listOf(
                Triple("微风密码", "wei feng mi ma", 1500) // "93433646462"; for "94346462" ("WiFi密码"): "yi ge mi ma" = 94-43-64-62 = "94436462"; "zhi di mi ma" = 944-34-64-62; "zi di mi ma" = 94-34-64-62 = "94346462"!
                ,
                Triple("子弟密码", "zi di mi ma", 1600) // Exact digit collision "94346462" with direct core "WiFi密码"!
            )
        )
        val index = T9SupplementalDigitIndex.fromByteArray(bytes)
        val guard = index.coreCodeGuard

        // Verify keyed T9CoreCodeGuard patterns:
        assertTrue("Full-code core match must be protected", guard.isProtected("实事求是", "744744748744"))
        assertTrue("1-digit all-initial-abbrev core match must be protected", guard.isProtected("实事求是", "7777"))
        assertTrue("2-digit zh/ch/sh all-initial-abbrev core match must be protected", guard.isProtected("实事求是", "7474774"))
        assertTrue("Last-syllable-abbrev core match must be protected", guard.isProtected("实事求是", "74474474874"))
        assertTrue("User custom dict match must be protected", guard.isProtected("私募基金", "746854546"))
        assertTrue("User custom dict all-initial-abbrev must be protected", guard.isProtected("私募基金", "7655"))
        assertTrue("Direct cn_en_t9 code must be protected", guard.isProtected("WiFi密码", "94346462"))
        val abelDigits = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits("a bei er jiang"))
        assertEquals("22343754264", abelDigits)
        assertFalse(
            "Keyed guard MUST NOT protect core word '阿爸' ('222') when activeDigits is 11-digit '$abelDigits'",
            guard.isProtected("阿爸", abelDigits)
        )

        val factory = { word: String, tag: SupplementalCandidateTag ->
            MockRimeCand(
                text = word,
                comment = tag.canonicalPinyin,
                isSupplementalExact = tag.isSupplementalExact,
                canonicalPinyin = tag.canonicalPinyin,
                consumedDigitLen = tag.consumedDigitLen
            )
        }

        // Case 1: All 5 slots in Top-5 are protected core matches for "746854" -> 0 displaced, 0 injected!
        val allProtectedRime = listOf(
            MockRimeCand("手机", "shou ji"),
            MockRimeCand("收集", "shou ji"),
            MockRimeCand("手记", "shou ji"),
            MockRimeCand("受激", "shou ji"),
            MockRimeCand("授记", "shou ji"),
            MockRimeCand("手", "shou")
        )
        val resAllProtected = index.mergeSupplementalCandidates(
            rimeCandidates = allProtectedRime,
            activeCode = "746854",
            textExtractor = { it.text },
            commentExtractor = { it.comment },
            supplementalCandidateFactory = factory
        )
        assertEquals(0, resAllProtected.injectedCount)
        assertEquals(listOf("手机", "收集", "手记", "受激", "授记", "手"), resAllProtected.candidates.map { it.text })

        // Case 2: Slot #4 is protected ("受激" -> "746854"), Slot #5 is unprotected ("熟记" -> "74854" != "746854"!) ->
        // Top-3 untouched, #4 stays "受激", 1 supplemental item ("斯慕吉") injected at #5, "熟记" pushed to #6!
        val slot4ProtectedOnly = listOf(
            MockRimeCand("手机", "shou ji"),
            MockRimeCand("收集", "shou ji"),
            MockRimeCand("手记", "shou ji"),
            MockRimeCand("受激", "shou ji"),
            MockRimeCand("熟记", "shu ji"),
            MockRimeCand("收", "shou")
        )
        val resSlot4Protected = index.mergeSupplementalCandidates(
            rimeCandidates = slot4ProtectedOnly,
            activeCode = "746854",
            textExtractor = { it.text },
            commentExtractor = { it.comment },
            supplementalCandidateFactory = factory
        )
        assertEquals(1, resSlot4Protected.injectedCount)
        assertEquals(
            listOf("手机", "收集", "手记", "受激", "斯慕吉", "熟记", "收"),
            resSlot4Protected.candidates.map { it.text }
        )
        assertTrue(resSlot4Protected.items[4].isSupplementalExact)
        assertEquals("si mu ji", resSlot4Protected.items[4].canonicalPinyin)
        assertEquals(6, resSlot4Protected.items[4].consumedDigitLen)
        assertFalse(resSlot4Protected.items[3].isSupplementalExact)

        // Case 3: Slot #4 is unprotected Poet noise, Slot #5 IS protected direct cn_en_t9 ("WiFi密码") ->
        // Protected "WiFi密码" MUST NOT fall out of Top-5 (0 loss!), "子弟密码" injected into the single open slot,
        // and unprotected Poet noise pushed down to #6!
        val slot5ProtectedCnEn = listOf(
            MockRimeCand("一地密码", "yi di mi ma"),
            MockRimeCand("之地密码", "zhi di mi ma"),
            MockRimeCand("以地密码", "yi di mi ma"),
            MockRimeCand("自地密码", "zi di mi ma"), // Unprotected Poet assembly
            MockRimeCand("WiFi密码", ""),             // Protected direct cn_en_t9 (empty comment!)
            MockRimeCand("自", "zi")
        )
        val resSlot5Protected = index.mergeSupplementalCandidates(
            rimeCandidates = slot5ProtectedCnEn,
            activeCode = "94346462",
            textExtractor = { it.text },
            commentExtractor = { it.comment },
            supplementalCandidateFactory = factory
        )
        assertEquals(1, resSlot5Protected.injectedCount)
        val top5Slot5Case = resSlot5Protected.candidates.take(5).map { it.text }
        assertTrue("Protected 'WiFi密码' at index 4 must remain in Top-5, got $top5Slot5Case", "WiFi密码" in top5Slot5Case)
        assertTrue("Supplemental '子弟密码' must enter Top-5, got $top5Slot5Case", "子弟密码" in top5Slot5Case)
        assertEquals("Displaced '自地密码' must be pushed to #6, not deleted", "自地密码", resSlot5Protected.candidates[5].text)

        // Case 4: Normal full-span Poet sentence at #1 + unprotected partial/core-surface prefixes at #4/#5
        // ("阿爸" is a core word for "2222", NOT for "22233754264" -> keyed guard leaves #4 unprotected!)
        val abelNormalRime = listOf(
            MockRimeCand("阿贝尔将", "a bei er jiang"), // Full-span Poet sentence -> Top-3 stays untouched!
            MockRimeCand("阿贝", "a bei"),
            MockRimeCand("阿爸", "a ba"),
            MockRimeCand("阿爸", "a ba"), // Wait: let's put distinct partial candidates
            MockRimeCand("阿", "a")
        ).let {
            listOf(
                MockRimeCand("阿贝尔将", "a bei er jiang"),
                MockRimeCand("阿贝", "a bei"),
                MockRimeCand("阿吧", "a ba"),
                MockRimeCand("阿爸", "a ba"),
                MockRimeCand("阿", "a")
            )
        }
        val resAbelNormal = index.mergeSupplementalCandidates(
            rimeCandidates = abelNormalRime,
            activeCode = abelDigits,
            textExtractor = { it.text },
            commentExtractor = { it.comment },
            supplementalCandidateFactory = factory
        )
        assertEquals(1, resAbelNormal.injectedCount)
        assertEquals(
            listOf("阿贝尔将", "阿贝", "阿吧", "阿贝尔奖", "阿爸", "阿"),
            resAbelNormal.candidates.map { it.text }
        )
        assertEquals(11, resAbelNormal.items[3].consumedDigitLen)
        assertEquals("a bei er jiang", resAbelNormal.items[3].canonicalPinyin)

        // Case 5: Exceptional 0-full-span rescue — Rime returned ONLY short partial prefixes ("阿爸", "阿")
        // for 11-digit "22343754264" -> exact full-span multi-char "阿贝尔奖" promotes to #1!
        val abelOnlyShortPrefixes = listOf(
            MockRimeCand("阿爸", "a ba"),
            MockRimeCand("阿", "a"),
            MockRimeCand("把", "ba")
        )
        val resAbelZeroFullSpan = index.mergeSupplementalCandidates(
            rimeCandidates = abelOnlyShortPrefixes,
            activeCode = abelDigits,
            textExtractor = { it.text },
            commentExtractor = { it.comment },
            supplementalCandidateFactory = factory
        )
        assertEquals(1, resAbelZeroFullSpan.injectedCount)
        assertEquals(
            listOf("阿贝尔奖", "阿爸", "阿", "把"),
            resAbelZeroFullSpan.candidates.map { it.text }
        )
        assertTrue(resAbelZeroFullSpan.items[0].isSupplementalExact)

        // Case 6: Trailing garbage or <4 digits -> untouched
        val resGarbage = index.mergeSupplementalCandidates(
            rimeCandidates = abelNormalRime,
            activeCode = "${abelDigits}1", // '1' is not a valid T9 pinyin digit
            textExtractor = { it.text },
            commentExtractor = { it.comment },
            supplementalCandidateFactory = factory
        )
        assertEquals(0, resGarbage.injectedCount)
        assertEquals(abelNormalRime, resGarbage.candidates)
    }

    @Test
    fun `large lexicon benchmark verifies zero core loss over 95 percent ext Top-5 recall and p95 under 50 microseconds`() {
        val repoRoot = resolveRepoRoot()
        val coreBaseFile = File(repoRoot, "app/src/main/assets/rime/cn_dicts/base.dict.yaml")
        val cnEnFile = File(repoRoot, "app/src/main/assets/rime/en_dicts/cn_en_t9.txt")
        assertTrue("Bundled 153k base.dict.yaml must exist at ${coreBaseFile.path}", coreBaseFile.isFile)
        assertTrue("Bundled cn_en_t9.txt must exist at ${cnEnFile.path}", cnEnFile.isFile)

        val tempDir = Files.createTempDirectory("t9-supp-bench-").toFile()
        try {
            val cachedUpstreamExt = File(repoRoot, "build/corpus-cache/upstream_ext.dict.yaml")
                .takeIf { it.isFile && it.length() > 1_000_000L }

            val extFileToIndex: File
            val sampledExtTargets: List<Triple<String, String, String>> // (word, pinyin, digits)

            if (cachedUpstreamExt != null) {
                extFileToIndex = cachedUpstreamExt
                // Deterministically sample 400 diverse ext-only phrases (including >20-digit long phrases)
                val samples = ArrayList<Triple<String, String, String>>(420)
                val longSamples = ArrayList<Triple<String, String, String>>(60)
                var seenValid = 0
                T9SupplementalDigitIndex.streamRimeDictStream(cachedUpstreamExt.inputStream().buffered()) { w, c, _ ->
                    val syls = T9SupplementalDigitIndex.normalizePinyinPhrase(c) ?: return@streamRimeDictStream
                    if (!T9SupplementalDigitIndex.isReliableMultiCharPinyinEntry(w, syls)) return@streamRimeDictStream
                    val normPy = syls.joinToString(" ")
                    val digits = T9SupplementalDigitIndex.pinyinToT9Digits(normPy) ?: return@streamRimeDictStream
                    if (digits.length < 6) return@streamRimeDictStream
                    seenValid++
                    if (digits.length > 20 && longSamples.size < 50 && seenValid % 250 == 0) {
                        longSamples.add(Triple(w, normPy, digits))
                    } else if (samples.size < 350 && seenValid % 800 == 0) {
                        samples.add(Triple(w, normPy, digits))
                    }
                }
                sampledExtTargets = samples + longSamples
            } else {
                // Self-contained fallback generator with 25,000 realistic multi-syllable extended entries
                val synthFile = File(tempDir, "synthetic_ext.dict.yaml")
                val sylBank = listOf(
                    "a", "ba", "bei", "er", "jiang", "nuo", "de", "shi", "wa", "xin", "ge",
                    "zhong", "hua", "ren", "min", "gong", "he", "guo", "fa", "dian", "lv",
                    "xing", "shou", "ji", "kuo", "zhan", "zhuan", "you", "tan", "zhen", "ke", "xue"
                )
                val charBank = "阿巴贝尔奖诺德施瓦辛格中华人民共和法典旅行手记扩展专有探针科学星云量子算法模型"
                val samples = ArrayList<Triple<String, String, String>>(400)
                val rng = Random(20261231)
                synthFile.bufferedWriter(StandardCharsets.UTF_8).use { w ->
                    w.write("---\nname: ext\nversion: \"1.0\"\nsort: by_weight\n...\n")
                    for (i in 0 until 25_000) {
                        val len = when {
                            i % 10 == 0 -> 7 // >20 digits
                            i % 4 == 0 -> 5
                            else -> 4
                        }
                        val wordSb = StringBuilder(len)
                        val pyParts = ArrayList<String>(len)
                        for (k in 0 until len) {
                            val idx = (i * 17 + k * 31 + rng.nextInt(7)) % sylBank.size
                            pyParts.add(sylBank[idx])
                            wordSb.append(charBank[(i * 13 + k * 7 + idx) % charBank.length])
                        }
                        // Ensure unique non-repeating word surface
                        wordSb.setCharAt(0, (0x4E00 + (i % 4000)).toChar())
                        wordSb.setCharAt(1, (0x5E00 + ((i / 4000) % 4000)).toChar())
                        val word = wordSb.toString()
                        val py = pyParts.joinToString(" ")
                        val wt = 50 + (i % 1500)
                        w.write("$word\t$py\t$wt\n")
                        if (i % 60 == 0 && samples.size < 400) {
                            val digits = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits(py))
                            samples.add(Triple(word, py, digits))
                        }
                    }
                }
                extFileToIndex = synthFile
                sampledExtTargets = samples
            }

            val indexFile = File(tempDir, T9SupplementalDigitIndex.DEFAULT_INDEX_FILENAME)
            val buildStartNs = System.nanoTime()
            T9SupplementalDigitIndex.buildToFile(
                targetFile = indexFile,
                extendedDictFiles = listOf(extFileToIndex),
                coreBaseDictFiles = listOf(coreBaseFile),
                directCodeFiles = listOf(cnEnFile)
            )
            val buildMs = (System.nanoTime() - buildStartNs) / 1_000_000.0
            val index = T9SupplementalDigitIndex.openMmap(indexFile)
            assertTrue("Expected >= 20,000 indexed entries, got ${index.totalEntries}", index.totalEntries >= 20_000)
            assertTrue("Expected >20-digit phrases indexed, maxDigitLength=${index.maxDigitLength}", index.maxDigitLength > 20)

            // 1. Regression Proof A: 0 loss on protected core candidates (indices 0..4) across 300 real core words
            val coreSamples = ArrayList<Pair<String, String>>(320)
            var coreSeen = 0
            T9SupplementalDigitIndex.streamRimeDictStream(coreBaseFile.inputStream().buffered()) { w, c, _ ->
                if (coreSamples.size >= 300) return@streamRimeDictStream
                val syls = T9SupplementalDigitIndex.normalizePinyinPhrase(c) ?: return@streamRimeDictStream
                if (w.codePointCount(0, w.length) < 2 || syls.size < 2) return@streamRimeDictStream
                val digits = T9SupplementalDigitIndex.pinyinToT9Digits(syls.joinToString(" ")) ?: return@streamRimeDictStream
                if (digits.length < 4) return@streamRimeDictStream
                coreSeen++
                if (coreSeen % 200 == 0) {
                    coreSamples.add(w to digits)
                }
            }
            assertEquals(300, coreSamples.size)

            var protectedCoreLosses = 0
            for ((idx, pair) in coreSamples.withIndex()) {
                val (coreWord, coreDigits) = pair
                // Put the real protected core word at vulnerable slot #4 or #5 alongside colliding synthetic supplemental hits!
                val slotToTest = if (idx % 2 == 0) 3 else 4
                val rimeList = MutableList(6) { pos ->
                    MockRimeCand(text = "占位候选$pos", comment = "")
                }
                rimeList[slotToTest] = MockRimeCand(text = coreWord, comment = "")
                // Force colliding supplemental hits against coreDigits to stress-test the guard
                val adversarialHits = listOf(
                    T9SupplementalDigitIndex.SupplementalEntry("对抗扩展甲", "ce shi", 1800, coreDigits.length),
                    T9SupplementalDigitIndex.SupplementalEntry("对抗扩展乙", "ce shi", 1700, coreDigits.length)
                )
                val merged = T9SupplementalDigitIndex.mergePrecomputedSupplementalCandidates(
                    rimeCandidates = rimeList,
                    fullDigits = coreDigits,
                    supplementalHits = adversarialHits,
                    protectedCodeChecker = index.coreCodeGuard,
                    textExtractor = { it.text },
                    commentExtractor = { it.comment },
                    supplementalCandidateFactory = { w, tag ->
                        MockRimeCand(w, tag.canonicalPinyin, true, tag.canonicalPinyin, tag.consumedDigitLen)
                    }
                )
                val top5Texts = merged.candidates.take(5).map { it.text }
                if (coreWord !in top5Texts) {
                    protectedCoreLosses++
                }
            }
            assertEquals("Expected STRICT ZERO loss on protected core candidates in indices 0..4", 0, protectedCoreLosses)

            // 2. Regression Proof B: >95% Top-5 recall lift on ext-exclusive full-code words
            assertTrue("Need >= 200 sampled ext targets, got ${sampledExtTargets.size}", sampledExtTargets.size >= 200)
            var recalledInTop5 = 0
            for ((extWord, extPy, extDigits) in sampledExtTargets) {
                // Simulate realistic T9 Rime output when an ext-exclusive word is typed:
                // #1 Poet full-span sentence (carrying full-span syllables `extPy`), #2..#5 partial prefixes.
                val simulatedRime = listOf(
                    MockRimeCand("整句拼装词", extPy),
                    MockRimeCand("前缀二字", "qian zhui"),
                    MockRimeCand("候选三", "hou xuan"),
                    MockRimeCand("短词四", "duan ci"),
                    MockRimeCand("单", "dan"),
                    MockRimeCand("字", "zi")
                )
                val merged = index.mergeSupplementalCandidates(
                    rimeCandidates = simulatedRime,
                    activeCode = extDigits,
                    textExtractor = { it.text },
                    commentExtractor = { it.comment },
                    supplementalCandidateFactory = { w, tag ->
                        MockRimeCand(w, tag.canonicalPinyin, true, tag.canonicalPinyin, tag.consumedDigitLen)
                    }
                )
                // Top-3 must NEVER be displaced because simulatedRime[0] is full-span
                assertEquals("整句拼装词", merged.candidates[0].text)
                assertEquals("前缀二字", merged.candidates[1].text)
                assertEquals("候选三", merged.candidates[2].text)
                if (extWord in merged.candidates.take(5).map { it.text }) {
                    recalledInTop5++
                }
            }
            val recallRate = recalledInTop5.toDouble() / sampledExtTargets.size.toDouble()
            assertTrue(
                "Expected > 95% Top-5 recall on ext-exclusive full-code phrases, got ${"%.2f".format(recallRate * 100)}% ($recalledInTop5/${sampledExtTargets.size})",
                recallRate > 0.95
            )

            // 3. Latency Benchmark: 10,000 queries (hits + >20-digit hits + locked-syllable hits + misses), p95 < 0.05 ms (50 us)
            val querySchedule = ArrayList<Pair<String, List<String>>>(10_000)
            for (i in 0 until 10_000) {
                val sample = sampledExtTargets[i % sampledExtTargets.size]
                when (i % 4) {
                    0 -> querySchedule.add(sample.third to emptyList()) // Exact full-digit hit (incl. >20-digit)
                    1 -> {
                        val firstSyl = sample.second.substringBefore(' ')
                        querySchedule.add(sample.third to listOf(firstSyl)) // Locked-syllable prefix hit
                    }
                    2 -> querySchedule.add("928374659283" to emptyList()) // Mid-length miss
                    else -> querySchedule.add("73648293746582937465829374" to emptyList()) // >20-digit miss
                }
            }

            // JVM warmup
            var blackhole = 0
            for (i in 0 until 2_500) {
                val (q, locked) = querySchedule[i]
                blackhole += index.lookupExact(q, lockedSyllables = locked).size
            }

            val latenciesMs = DoubleArray(10_000)
            for (i in 0 until 10_000) {
                val (q, locked) = querySchedule[i]
                val t0 = System.nanoTime()
                val hits = index.lookupExact(q, lockedSyllables = locked)
                val elapsedNs = System.nanoTime() - t0
                blackhole += hits.size
                latenciesMs[i] = elapsedNs / 1_000_000.0
            }
            latenciesMs.sort()
            val p50Ms = latenciesMs[5_000]
            val p95Ms = latenciesMs[9_500]
            val p99Ms = latenciesMs[9_900]
            println(
                "[T9SupplementalDigitIndexBench] entries=${index.totalEntries} uniqueKeys=${index.uniqueDigitKeys} " +
                    "fileBytes=${indexFile.length()} buildMs=${"%.1f".format(buildMs)} " +
                    "recall=${"%.2f".format(recallRate * 100)}% coreLoss=$protectedCoreLosses " +
                    "p50=${"%.4f".format(p50Ms)}ms p95=${"%.4f".format(p95Ms)}ms p99=${"%.4f".format(p99Ms)}ms bh=$blackhole"
            )
            assertTrue(
                "Single-query p95 latency (${String.format("%.4f", p95Ms)} ms) must be < 0.05 ms (50 us)",
                p95Ms < 0.05
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `corrupt binary detection rejects all 6 Codex Section 6_2 mutations and hardens in-memory lookup bounds`() {
        val tempDir = Files.createTempDirectory("t9-supp-corrupt-p104-").toFile()
        try {
            val extFile = File(tempDir, "ext.dict.yaml")
            val coreFile = File(tempDir, "core.dict.yaml")
            val indexFile = File(tempDir, T9SupplementalDigitIndex.DEFAULT_INDEX_FILENAME)

            coreFile.writeText(
                """
                ---
                name: core
                version: "1.0"
                ...
                你好	ni hao	2000000
                米糕	mi gao	50000
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            extFile.writeText(
                """
                ---
                name: ext
                version: "1.0"
                ...
                泥蒿	ni hao	500
                米好	mi hao	300
                阿贝尔奖	a bei er jiang	600
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )

            T9SupplementalDigitIndex.buildToFile(
                targetFile = indexFile,
                extendedDictFiles = listOf(extFile),
                coreBaseDictFiles = listOf(coreFile)
            )
            val validBytes = Files.readAllBytes(indexFile.toPath())
            val validOpened = T9SupplementalDigitIndex.open(indexFile)
            assertEquals(listOf("泥蒿", "米好"), validOpened.lookupExact("64426").map { it.word })

            fun assertOpenRejects(label: String, candidateBytes: ByteArray) {
                val f = File(tempDir, "mut_$label.t9idx")
                Files.write(f.toPath(), candidateBytes)
                var threwMmap = false
                try {
                    T9SupplementalDigitIndex.open(f, preferMmap = true)
                } catch (_: IOException) {
                    threwMmap = true
                }
                assertTrue("Expected open(preferMmap=true) to throw IOException on [$label]", threwMmap)

                var threwBytes = false
                try {
                    T9SupplementalDigitIndex.open(f, preferMmap = false)
                } catch (_: IOException) {
                    threwBytes = true
                }
                assertTrue("Expected open(preferMmap=false) to throw IOException on [$label]", threwBytes)
                assertNull("openOrNull must return null on [$label]", T9SupplementalDigitIndex.openOrNull(f))
            }

            fun recomputeTrailerCrc(mutated: ByteArray): ByteArray {
                val copy = mutated.copyOf()
                val payloadLen = copy.size - 8
                val crc = CRC32()
                crc.update(copy, 0, payloadLen)
                ByteBuffer.wrap(copy, payloadLen, 8).order(ByteOrder.BIG_ENDIAN).apply {
                    putInt(crc.value.toInt())
                    putInt(T9SupplementalDigitIndex.TRAILER_MAGIC)
                }
                return copy
            }

            // Locate exact offsets in validBytes (`64426` packed BCD = 0x64, 0x42, 0x60; `"泥蒿"` UTF-8 bytes)
            val bcd64426 = byteArrayOf(0x64, 0x42, 0x60)
            val bcdPos = findSubarrayOffset(validBytes, bcd64426)
            assertTrue("Expected packed BCD 64426 in serialized index", bcdPos > 0)
            val postingOffsetFieldPos = bcdPos + bcd64426.size

            val nihaoWordUtf8 = "泥蒿".toByteArray(StandardCharsets.UTF_8)
            val sihaoWordUtf8 = "泤蒿".toByteArray(StandardCharsets.UTF_8)
            assertEquals(nihaoWordUtf8.size, sihaoWordUtf8.size)
            val wordBytePos = findSubarrayOffset(validBytes, nihaoWordUtf8)
            assertTrue("Expected UTF-8 '泥蒿' in serialized postings", wordBytePos > 0)

            // Locate bucket-directory offset entry for digitLength = 5 (uint16 5 followed by int32 count=1)
            val bucket5EntryHeader = byteArrayOf(0x00, 0x05, 0x00, 0x00, 0x00, 0x01)
            val bucketDirEntryPos = findSubarrayOffset(validBytes, bucket5EntryHeader)
            assertTrue("Expected bucket directory entry for digitLength=5", bucketDirEntryPos > 0)
            val bucketKeysOffsetFieldPos = bucketDirEntryPos + 6

            // 1. Truncate final byte
            assertOpenRejects("1_truncated_final_byte", validBytes.copyOf(validBytes.size - 1))

            // 2. Change header magic
            val badMagic = validBytes.copyOf().also { it[0] = 0x00 }
            assertOpenRejects("2_bad_header_magic", badMagic)

            // 3. Invalid bucket-directory offset (both raw 1-byte/4-byte mutation AND forged valid CRC32!)
            val badBucketDirRaw = validBytes.copyOf().also {
                ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN).putInt(bucketKeysOffsetFieldPos, it.size + 2)
            }
            assertOpenRejects("3a_bad_bucket_dir_offset_raw", badBucketDirRaw)
            assertOpenRejects("3b_bad_bucket_dir_offset_forged_crc", recomputeTrailerCrc(badBucketDirRaw))

            // 4. Invalid posting offset (both raw mutation AND forged valid CRC32!)
            val badPostingRaw = validBytes.copyOf().also {
                ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN).putInt(postingOffsetFieldPos, it.size + 2)
            }
            assertOpenRejects("4a_bad_posting_offset_raw", badPostingRaw)
            assertOpenRejects("4b_bad_posting_offset_forged_crc", recomputeTrailerCrc(badPostingRaw))

            // 5. Change 1 encoded word byte (`泥蒿` -> `泤蒿`, same UTF-8 length, valid CJK character!)
            var diffBytes = 0
            val mutatedWordBytes = validBytes.copyOf()
            for (i in nihaoWordUtf8.indices) {
                if (nihaoWordUtf8[i] != sihaoWordUtf8[i]) {
                    mutatedWordBytes[wordBytePos + i] = sihaoWordUtf8[i]
                    diffBytes++
                }
            }
            assertEquals("Expected 1-byte UTF-8 mutation between 泥蒿 and 泤蒿", 1, diffBytes)
            assertOpenRejects("5_word_1byte_nihao_to_sihao", mutatedWordBytes)

            // 6. Invalid BCD data (`<2` nibble `0x14`, `>9` nibble `0xA4`, and non-zero odd pad `0x61`)
            for ((tag, badBcdByte, byteIdx) in listOf(
                Triple("6a_bcd_lt2", 0x14.toByte(), 0),
                Triple("6b_bcd_gt9", 0xA4.toByte(), 0),
                Triple("6c_bcd_nonzero_odd_pad", 0x61.toByte(), 2)
            )) {
                val badBcd = validBytes.copyOf().also { it[bcdPos + byteIdx] = badBcdByte }
                assertOpenRejects("${tag}_raw", badBcd)
                assertOpenRejects("${tag}_forged_crc", recomputeTrailerCrc(badBcd))
            }

            // 7. Harden `lookupExact` against post-open in-memory buffer corruption:
            //    never throw IndexOutOfBoundsException, and reject invalid BCD nibbles!
            val liveBacking = validBytes.copyOf()
            val liveIndex = T9SupplementalDigitIndex.fromByteArray(liveBacking)
            assertEquals(listOf("泥蒿", "米好"), liveIndex.lookupExact("64426").map { it.word })

            // Corrupt posting offset in backing array post-open -> must return emptyList(), NEVER throw!
            ByteBuffer.wrap(liveBacking).order(ByteOrder.BIG_ENDIAN).putInt(postingOffsetFieldPos, liveBacking.size + 100)
            assertTrue("Post-open out-of-bounds posting offset must safely return empty", liveIndex.lookupExact("64426").isEmpty())

            // Restore posting offset, then corrupt BCD odd trailing pad nibble `0x60 -> 0x61` -> must reject!
            System.arraycopy(validBytes, 0, liveBacking, 0, validBytes.size)
            assertEquals(listOf("泥蒿", "米好"), liveIndex.lookupExact("64426").map { it.word })
            liveBacking[bcdPos + 2] = 0x61.toByte()
            assertTrue("Post-open non-zero odd trailing BCD nibble must be rejected", liveIndex.lookupExact("64426").isEmpty())
            liveBacking[bcdPos + 2] = 0x60.toByte()
            liveBacking[bcdPos] = 0xA4.toByte()
            assertTrue("Post-open >9 BCD nibble must be rejected", liveIndex.lookupExact("64426").isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `full 512-digit capacity indexes persists opens and matches exact 256 260 510 and 512 digit entries`() {
        assertEquals(512, T9SupplementalDigitIndex.MAX_INDEXED_DIGITS)
        val tempDir = Files.createTempDirectory("t9-supp-512-p111-").toFile()
        try {
            val extFile = File(tempDir, "ext_long.dict.yaml")
            val indexFile = File(tempDir, T9SupplementalDigitIndex.DEFAULT_INDEX_FILENAME)

            // Build exact 256, 260, 510, and 512-digit valid Mandarin Pinyin phrases:
            // "zhong" = 5 digits ("94664"), "ni" = 2 digits ("64"), "hao" = 3 digits ("426"), "zhuang" = 6 digits ("948264")
            fun buildPhraseOfExactDigits(targetDigits: Int, tagChar: Char): Triple<String, String, String> {
                val syls = ArrayList<String>(130)
                val chars = StringBuilder(130)
                var rem = targetDigits
                var idx = 0
                while (rem > 0) {
                    val pick: Pair<String, Char> = when {
                        rem == 7 -> "zhong" to '中' // leaves 2
                        rem == 6 -> "zhuang" to '装'
                        rem == 5 -> "zhong" to '中'
                        rem == 4 -> "ni" to '泥' // leaves 2
                        rem == 3 -> "hao" to '蒿'
                        rem == 2 -> "ni" to '泥'
                        rem >= 8 -> "ni" to if (idx % 2 == 0) '泥' else tagChar
                        else -> error("Unreachable remainder $rem")
                    }
                    val dLen = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits(pick.first)).length
                    syls.add(pick.first)
                    chars.append(pick.second)
                    rem -= dLen
                    idx++
                }
                // Guarantee non-all-same surface characters
                chars.setCharAt(0, tagChar)
                chars.setCharAt(1, '测')
                val word = chars.toString()
                val py = syls.joinToString(" ")
                val digits = requireNotNull(T9SupplementalDigitIndex.pinyinToT9Digits(py))
                assertEquals("Constructed phrase must have exact digit length", targetDigits, digits.length)
                return Triple(word, py, digits)
            }

            val targets = listOf(
                buildPhraseOfExactDigits(256, '甲'),
                buildPhraseOfExactDigits(260, '乙'),
                buildPhraseOfExactDigits(510, '丙'),
                buildPhraseOfExactDigits(512, '丁')
            )
            // Also add a 513-digit entry to confirm >512 is cleanly ignored without breaking 512!
            val over512 = buildPhraseOfExactDigits(513, '戊')

            extFile.bufferedWriter(StandardCharsets.UTF_8).use { w ->
                w.write("---\nname: ext_long\nversion: \"1.0\"\n...\n")
                for ((word, py, _) in targets) {
                    w.write("$word\t$py\t900\n")
                }
                w.write("${over512.first}\t${over512.second}\t900\n")
            }

            T9SupplementalDigitIndex.buildToFile(
                targetFile = indexFile,
                extendedDictFiles = listOf(extFile)
            )

            for (opened in listOf(
                T9SupplementalDigitIndex.openMmap(indexFile),
                T9SupplementalDigitIndex.openBytes(indexFile)
            )) {
                assertEquals(512, opened.maxDigitLength)
                assertEquals(4, opened.totalEntries)
                for ((expectedWord, expectedPy, exactDigits) in targets) {
                    val hits = opened.lookupExact(exactDigits)
                    assertEquals("Expected exact hit for ${exactDigits.length}-digit query", 1, hits.size)
                    assertEquals(expectedWord, hits[0].word)
                    assertEquals(expectedPy, hits[0].normalizedPinyin)
                    assertEquals(exactDigits.length, hits[0].digitLength)
                }
                assertTrue("513-digit query must exceed 512 cap cleanly", opened.lookupExact(over512.third).isEmpty())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `computeSourceSignature detects content replacement with identical filename byte length and mtime`() {
        val tempDir = Files.createTempDirectory("t9-supp-sig-p106-").toFile()
        try {
            val extFile = File(tempDir, "ext.dict.yaml")
            val indexFile = File(tempDir, T9SupplementalDigitIndex.DEFAULT_INDEX_FILENAME)
            val fixedMtime = 1_798_670_589_000L

            val contentA = "---\nname: ext\n...\n泥蒿\tni hao\t500\n"
            val contentB = "---\nname: ext\n...\n米好\tmi hao\t500\n"
            val bytesA = contentA.toByteArray(StandardCharsets.UTF_8)
            val bytesB = contentB.toByteArray(StandardCharsets.UTF_8)
            assertEquals("Test fixture must have identical UTF-8 byte length", bytesA.size, bytesB.size)

            Files.write(extFile.toPath(), bytesA)
            assertTrue(extFile.setLastModified(fixedMtime))
            val sigA = T9SupplementalDigitIndex.computeSourceSignature(extendedDictFiles = listOf(extFile))

            T9SupplementalDigitIndex.buildToFile(
                targetFile = indexFile,
                extendedDictFiles = listOf(extFile),
                sourceSignature = sigA
            )
            assertNotNull(T9SupplementalDigitIndex.openIfSignatureMatches(indexFile, sigA))

            // Replace file contents in-place with identical filename, byte length, and mtime (`泥蒿` -> `米好`)!
            Files.write(extFile.toPath(), bytesB)
            assertTrue(extFile.setLastModified(fixedMtime))
            assertEquals(bytesA.size.toLong(), extFile.length())
            assertEquals(fixedMtime, extFile.lastModified())

            val sigB = T9SupplementalDigitIndex.computeSourceSignature(extendedDictFiles = listOf(extFile))
            assertFalse("Content-sensitive signature must change on same-size+mtime replacement: $sigA vs $sigB", sigA == sigB)
            assertNull(
                "openIfSignatureMatches must reject stale index after same-metadata content replacement",
                T9SupplementalDigitIndex.openIfSignatureMatches(indexFile, sigB)
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `post-freeze full-composition override merge enforces all 4 Rank 4 and 5 protection masks`() {
        // Reproduce Codex Section 6.5 35-digit post-freeze scenario across all 4 masks (0, 1, 2, 3):
        val full35Digits = "64426".repeat(7)
        val frozenPrefix30 = "你好".repeat(6)
        val c1 = frozenPrefix30 + "你好"
        val c2 = "你好".repeat(5) + "你敢你好"
        val c3 = frozenPrefix30 + "你敢"
        val c4 = frozenPrefix30 + "你搞"
        val c5 = frozenPrefix30 + "米糕"
        val supp1Word = "泥蒿".repeat(7)
        val supp2Word = "米好" + "泥蒿".repeat(6)
        val basePostFreezeList = listOf(c1, c2, c3, c4, c5)

        val extBytes = T9SupplementalDigitIndex.buildFromEntriesToBytes(
            extendedEntries = listOf(
                Triple(supp1Word, List(7) { "ni hao" }.joinToString(" "), 500),
                Triple(supp2Word, (listOf("mi hao") + List(6) { "ni hao" }).joinToString(" "), 400)
            )
        )
        val index = T9SupplementalDigitIndex.fromByteArray(extBytes)
        val fullFrozenHits = index.lookupExact(full35Digits, limit = 4)
        assertEquals(listOf(supp1Word, supp2Word), fullFrozenHits.map { it.word })

        val pyC4 = (List(6) { "ni hao" } + listOf("ni gao")).joinToString(" ")
        val pyC5 = (List(6) { "ni hao" } + listOf("mi gao")).joinToString(" ")

        // 1. Full-word guard masks 0..3 (Codex Section 6.5 exact fixture)
        for (mask in 0..3) {
            val guardEntries = ArrayList<Pair<String, String>>(2)
            if ((mask and 1) != 0) guardEntries.add(c4 to pyC4)
            if ((mask and 2) != 0) guardEntries.add(c5 to pyC5)
            val guard = T9CoreCodeGuard.fromEntries(guardEntries)
            assertEquals((mask and 1) != 0, guard.isProtected(c4, full35Digits))
            assertEquals((mask and 2) != 0, guard.isProtected(c5, full35Digits))

            val merged = index.mergePrecomputedSupplementalHits(
                rimeCandidates = basePostFreezeList,
                fullLogicalCode = full35Digits,
                supplementalHits = fullFrozenHits,
                protectedCodeChecker = guard,
                textExtractor = { it },
                supplementalCandidateFactory = { word, _ -> word }
            )

            val expected = when (mask) {
                0 -> listOf(c1, c2, c3, supp1Word, supp2Word, c4, c5)
                1 -> listOf(c1, c2, c3, c4, supp1Word, c5)
                2 -> listOf(c1, c2, c3, c5, supp1Word, c4)
                3 -> listOf(c1, c2, c3, c4, c5)
                else -> error("Unreachable")
            }
            assertEquals("Post-freeze full-word guard mismatch for mask=$mask", expected, merged.candidates)
        }

        // 2. Real sliding-freeze composite guard (`frozenPrefixText` + `activeTailCode = "64426"` where
        //    only 2-char tail words `"你搞"` / `"米糕"` live in coreCodeGuard!) across all 4 masks 0..3:
        for (mask in 0..3) {
            val tailGuardEntries = ArrayList<Pair<String, String>>(2)
            if ((mask and 1) != 0) tailGuardEntries.add("你搞" to "ni gao")
            if ((mask and 2) != 0) tailGuardEntries.add("米糕" to "mi gao")
            val tailGuard = T9CoreCodeGuard.fromEntries(tailGuardEntries)

            val merged = index.mergeSupplementalStringCandidates(
                rimeCandidates = basePostFreezeList,
                activeCode = full35Digits,
                protectedCodeChecker = tailGuard,
                overrideHits = fullFrozenHits,
                frozenPrefixText = frozenPrefix30,
                activeTailCode = "64426"
            )
            val expected = when (mask) {
                0 -> listOf(c1, c2, c3, supp1Word, supp2Word, c4, c5)
                1 -> listOf(c1, c2, c3, c4, supp1Word, c5)
                2 -> listOf(c1, c2, c3, c5, supp1Word, c4)
                3 -> listOf(c1, c2, c3, c4, c5)
                else -> error("Unreachable")
            }
            assertEquals("Post-freeze tail-word guard mismatch for mask=$mask", expected, merged.candidates)
        }
    }

    private fun findSubarrayOffset(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun resolveRepoRoot(): File {
        var cur: File? = File(".").canonicalFile
        repeat(5) {
            if (cur != null && File(cur, "settings.gradle.kts").isFile &&
                (File(cur, "core-oss").isDirectory || File(cur, "core").isDirectory)
            ) {
                return cur
            }
            cur = cur?.parentFile
        }
        return File(".").canonicalFile
    }
}
