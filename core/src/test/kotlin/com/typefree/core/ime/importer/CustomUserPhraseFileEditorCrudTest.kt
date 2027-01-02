package com.typefree.core.ime.importer

import com.typefree.core.ime.enhancer.ContextTriggerDictManager
import com.typefree.core.ime.enhancer.PersistentCodetablePhraseLearner
import com.typefree.core.ime.enhancer.UserEnglishLexiconStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class CustomUserPhraseFileEditorCrudTest {

    @Test
    fun `updatePhrase supports in-place edit and pin toggling while preserving row order`() {
        val dir = Files.createTempDirectory("tf_crud_test_").toFile()
        try {
            val mutations = ArrayList<String>()
            val editor = CustomUserPhraseFileEditor(dir, "flypy") { file, code, word, added ->
                mutations.add("$file:$word:$code:$added")
            }

            editor.addPhrase("第一词", "dyci", isTopPinned = false)
            editor.addPhrase("第二词", "deci", isTopPinned = false)
            editor.addPhrase("第三词", "dsci", isTopPinned = false)

            // 1. In-place edit preserves position at index 1
            assertTrue(
                editor.updatePhrase(
                    oldWord = "第二词",
                    oldCode = "deci",
                    oldIsTopPinned = false,
                    newWord = "改后二词",
                    newCode = "ghrc",
                    newIsTopPinned = false
                )
            )
            assertEquals(
                listOf("第一词" to "dyci", "改后二词" to "ghrc", "第三词" to "dsci"),
                editor.listPhrases(isTopPinned = false).map { it.word to it.code }
            )

            // 2. Pin toggle moves from _user.txt to _top.txt
            assertTrue(
                editor.updatePhrase(
                    oldWord = "改后二词",
                    oldCode = "ghrc",
                    oldIsTopPinned = false,
                    newWord = "改后二词",
                    newCode = "ghrc",
                    newIsTopPinned = true
                )
            )
            assertEquals(
                listOf("第一词" to "dyci", "第三词" to "dsci"),
                editor.listPhrases(isTopPinned = false).map { it.word to it.code }
            )
            assertEquals(
                listOf("改后二词" to "ghrc"),
                editor.listPhrases(isTopPinned = true).map { it.word to it.code }
            )
            assertTrue(mutations.isNotEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `importPhrasesTsv and exportPhrasesTsv handle multi-format paste and section roundtrip`() {
        val dir = Files.createTempDirectory("tf_tsv_test_").toFile()
        try {
            val editor = CustomUserPhraseFileEditor(dir, "flypy")
            val rawInput = """
                ---
                name: custom_export
                version: "1.0"
                ...
                # [置顶词]
                置顶甲	zdja	100
                zdjb	置顶乙

                # [自造词]
                普通丙 ptbg
                自动推码词
                置顶甲	zdja
                无法推码孤行
            """.trimIndent()

            val res = editor.importPhrasesTsv(
                rawText = rawInput,
                defaultIsTopPinned = false,
                codeDeriver = { word -> if (word == "自动推码词") "zdtm" else null }
            )

            assertEquals(2, res.addedTopCount)
            assertEquals(3, res.addedUserCount)
            assertEquals(0, res.skippedDuplicateCount) // 置顶甲 is in _top, second 置顶甲 is under # [自造词] -> _user!
            assertEquals(1, res.invalidLineCount)

            assertEquals(
                listOf("置顶甲" to "zdja", "置顶乙" to "zdjb"),
                editor.listPhrases(isTopPinned = true).map { it.word to it.code }
            )
            assertEquals(
                listOf("普通丙" to "ptbg", "自动推码词" to "zdtm", "置顶甲" to "zdja"),
                editor.listPhrases(isTopPinned = false).map { it.word to it.code }
            )

            // Re-importing exported TSV reports 0 added and 5 duplicates
            val exported = editor.exportPhrasesTsv()
            assertTrue(exported.contains("# [置顶词]"))
            assertTrue(exported.contains("# [自造词]"))
            val reimport = editor.importPhrasesTsv(exported, defaultIsTopPinned = false)
            assertEquals(0, reimport.totalAdded)
            assertEquals(5, reimport.skippedDuplicateCount)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `temp staging pools list promote and delete cleanly for both Chinese and English`() {
        val dir = Files.createTempDirectory("tf_staging_test_").toFile()
        try {
            // 1. Chinese codetable staging pool
            dir.resolve("tigress.temp_phrases.tsv").writeText(
                "# header\n入输\tjuyj\t1\t1000\n误触词\twcci\t2\t2000\n",
                StandardCharsets.UTF_8
            )
            val learner = PersistentCodetablePhraseLearner(dir, "tigress")
            val listed = learner.listTempPhrases()
            assertEquals(listOf("误触词", "入输"), listed.map { it.word })
            assertEquals(2, listed.first().count)
            assertEquals(3, listed.first().targetCount)

            assertTrue(learner.promoteTempPhraseNow("入输", "juyj", isTopPinned = false))
            assertTrue(learner.removeOrDismissPhrase("误触词", "wcci"))
            assertTrue(learner.listTempPhrases().isEmpty())
            assertEquals(
                listOf("入输" to "juyj"),
                CustomUserPhraseFileEditor(dir, "tigress").listPhrases(false).map { it.word to it.code }
            )

            // 2. Personal English staging pool + tombstone clearing on manual upsert/edit
            val enStore = UserEnglishLexiconStore(sharedDir = dir)
            assertEquals(emptyList<String>(), enStore.observeCommittedText("WorkBuddy", nowMs = 100L))
            val enStaged = enStore.listStagingWords()
            assertEquals(1, enStaged.size)
            assertEquals("WorkBuddy", enStaged[0].word)
            assertEquals(1, enStaged[0].count)
            assertEquals(2, enStaged[0].targetCount)

            assertEquals("WorkBuddy", enStore.promoteStagingWordNow("WorkBuddy", nowMs = 200L))
            assertTrue(enStore.listStagingWords().isEmpty())
            assertTrue(enStore.containsPromoted("workbuddy"))

            assertTrue(enStore.updatePromotedWord("WorkBuddy", "WorkBuddyPro", nowMs = 300L))
            assertFalse(enStore.containsPromoted("workbuddy"))
            assertTrue(enStore.containsPromoted("workbuddypro"))

            // Delete & tombstone, then manual batch import clears tombstone cleanly
            assertTrue(enStore.removeAndTombstoneWord("WorkBuddyPro"))
            assertFalse(enStore.containsPromoted("workbuddypro"))
            val batchRes = enStore.importPromotedWordsTsv("WorkBuddyPro\nZcodeMax\nbad_123")
            assertEquals(2, batchRes.addedCount)
            assertEquals(1, batchRes.invalidLineCount)
            val reloaded = UserEnglishLexiconStore(sharedDir = dir)
            assertNotNull(reloaded)
            assertTrue(reloaded.containsPromoted("workbuddypro"))
            assertTrue(reloaded.containsPromoted("zcodemax"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `ContextTriggerDictManager supports search update remove strict line validation and GBK external reload`() {
        val dir = Files.createTempDirectory("tf_ctx_crud_").toFile()
        try {
            val mgr = ContextTriggerDictManager(dir, "flypy")
            val parsed = ContextTriggerDictManager.parseMixedDictLines(
                sequenceOf(
                    "阿莫#[阿莫西林胶囊|阿莫西林片]##1#1",
                    "检测#监测血压#ocul#1#1",
                    "头孢#头孢克肟#ocul#1#1"
                ),
                boundSchemaId = "flypy"
            )
            assertEquals(3, mgr.importAndMergeRules(parsed.contextRules, overwriteExisting = false))

            val searchPage = mgr.searchRules(query = "头孢", offset = 0, limit = 20)
            assertEquals(3, searchPage.totalCount)
            assertEquals(1, searchPage.matchedCount)
            assertEquals(2, searchPage.rules.single().orderIndex)

            // Update single rule in-place
            val updated = mgr.updateRule(
                orderIndex = 2,
                expectedRawLine = "头孢#头孢克肟#ocul#1#1",
                newRawLine = "头孢#头孢地尼分散片#ocul#1#1"
            )
            assertEquals("头孢#头孢地尼分散片#ocul#1#1", updated.rawLine)

            // Remove middle rule
            assertTrue(mgr.removeRule(orderIndex = 1, expectedRawLine = "检测#监测血压#ocul#1#1"))
            assertEquals(2, mgr.ruleCount)

            // Strict source save reports exact 1-based line number on syntax error and preserves existing rules
            val badSave = mgr.saveSourceTextStrict(
                "# 注释头\n阿莫#[阿莫西林胶囊|阿莫西林片]##1#1\n错误无分隔符行\n头孢#头孢地尼分散片#ocul#1#1"
            )
            assertFalse(badSave.ok)
            assertEquals(3, badSave.rejectedLineNumber)
            assertTrue(badSave.errorMessage.orEmpty().contains("第 3 行"))
            assertEquals(2, mgr.ruleCount)

            // Simulate external editor saving GB18030 file -> auto-normalizes to UTF-8 and reloads!
            val targetFile = mgr.ensureEditableFileOnDisk()
            val gbkBytes = "# 外部GBK保存\r\n检验#检验科报告#ocul#0#1\r\n".toByteArray(Charset.forName("GB18030"))
            targetFile.writeBytes(gbkBytes)
            targetFile.setLastModified(System.currentTimeMillis() + 3_000L)

            val (reloaded, warn) = mgr.reloadIfModifiedExternally()
            assertTrue(reloaded)
            assertNull(warn)
            assertEquals(1, mgr.ruleCount)
            assertEquals("检验#检验科报告#ocul#0#1", mgr.listRules().single().rawLine)
            assertTrue(targetFile.readText(StandardCharsets.UTF_8).contains("检验#检验科报告#ocul#0#1"))

            // Simulate external broken save -> keeps existing valid rule in memory!
            targetFile.writeText("完全损坏的临时编辑行\n", StandardCharsets.UTF_8)
            targetFile.setLastModified(System.currentTimeMillis() + 6_000L)
            val (brokenReloaded, brokenErr) = mgr.reloadIfModifiedExternally()
            assertFalse(brokenReloaded)
            assertTrue(brokenErr.orEmpty().contains("第 1 行"))
            assertEquals(1, mgr.ruleCount)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `SubDictToggleManager supports entry update remove and strict plain-text source save`() {
        val sharedDir = Files.createTempDirectory("tf_subdict_crud_").toFile()
        try {
            val extDir = sharedDir.resolve("ext").apply { mkdirs() }
            val dictFile = extDir.resolve("med.dict.yaml")
            dictFile.writeText(
                """
                # Rime dictionary
                ---
                name: ext/med
                version: "1.0"
                sort: by_weight
                ...
                医疗专词	ylzr	100
                临床路径	lclj
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )

            val mgr = SubDictToggleManager(sharedDir)
            val preview1 = mgr.previewSubDict("ext/med", query = "临床", limit = 20)
            assertEquals(2, preview1.totalCount)
            assertEquals(1, preview1.matchedCount)
            val lcEntry = preview1.entries.single()
            assertTrue(lcEntry.lineIndex >= 0)

            assertTrue(
                SubDictToggleManager.updateDictFileEntry(
                    file = dictFile,
                    lineIndex = lcEntry.lineIndex,
                    expectedWord = "临床路径",
                    newWord = "临床指南",
                    newCode = "lczn",
                    newWeight = "200",
                    isPinyin = false
                )
            )

            val preview2 = mgr.previewSubDict("ext/med", query = "", limit = 20)
            assertEquals(listOf("医疗专词" to "ylzr", "临床指南" to "lczn"), preview2.entries.map { it.word to it.code })

            val ylEntry = preview2.entries.first { it.word == "医疗专词" }
            assertTrue(
                SubDictToggleManager.removeDictFileEntry(
                    file = dictFile,
                    lineIndex = ylEntry.lineIndex,
                    expectedWord = "医疗专词"
                )
            )
            assertEquals(1, mgr.previewSubDict("ext/med").totalCount)

            // Strict source save rejects malformed line with exact line number
            val (badOk, badMsg) = SubDictToggleManager.saveEditableDictSourceStrict(
                file = dictFile,
                rawText = "---\nname: ext/med\n...\n临床指南\tlczn\n孤立无编码无效行\n",
                defaultDictName = "ext/med",
                isPinyin = false
            )
            assertFalse(badOk)
            assertTrue(badMsg.contains("第 5 行"))

            // Valid source save (even bare TSV without YAML header) normalizes and writes valid dict.yaml
            val (goodOk, _) = SubDictToggleManager.saveEditableDictSourceStrict(
                file = dictFile,
                rawText = "重症医学\tzzyx\t300\n急诊科\tjzk\n",
                defaultDictName = "ext/med",
                isPinyin = false
            )
            assertTrue(goodOk)
            assertEquals(2, mgr.previewSubDict("ext/med").totalCount)
        } finally {
            sharedDir.deleteRecursively()
        }
    }

    @Test
    fun `SubDictToggleManager streams large dictionary preview update remove stabledb and GB18030 cleanly`() {
        val sharedDir = Files.createTempDirectory("tf_subdict_stream_").toFile()
        val userDir = Files.createTempDirectory("tf_subdict_stream_user_").toFile()
        try {
            val extDir = sharedDir.resolve("ext").apply { mkdirs() }
            val bigFile = extDir.resolve("big_lexicon.dict.yaml")
            val totalEntries = 25_000
            bigFile.bufferedWriter(StandardCharsets.UTF_8).use { w ->
                w.write("---\nname: ext/big_lexicon\nversion: \"1.0\"\nsort: original\n...\n")
                for (i in 0 until totalEntries) {
                    w.write("词条$i\tcode$i\t${100 + (i % 50)}\n")
                }
            }

            // Streaming preview finds deep entry with exact lineIndex
            val page = SubDictToggleManager.previewDictFile(bigFile, query = "词条24998", limit = 20)
            assertEquals(totalEntries, page.totalCount)
            assertEquals(1, page.matchedCount)
            val target = page.entries.single()
            assertEquals("词条24998", target.word)
            assertEquals("code24998", target.code)
            assertEquals(5 + 24998, target.lineIndex)

            // Streaming update replaces existing target file without leaving .tmp.* artifacts
            assertTrue(
                SubDictToggleManager.updateDictFileEntry(
                    file = bigFile,
                    lineIndex = target.lineIndex,
                    expectedWord = "词条24998",
                    newWord = "修正词条24998",
                    newCode = "xzct",
                    newWeight = "999",
                    isPinyin = false
                )
            )
            val afterUpdate = SubDictToggleManager.previewDictFile(bigFile, query = "修正词条24998", limit = 10)
            assertEquals(totalEntries, afterUpdate.totalCount)
            assertEquals(1, afterUpdate.matchedCount)
            assertEquals("xzct", afterUpdate.entries.single().code)
            assertEquals("999", afterUpdate.entries.single().weight)

            // Streaming remove deletes target line cleanly
            assertTrue(
                SubDictToggleManager.removeDictFileEntry(
                    file = bigFile,
                    lineIndex = afterUpdate.entries.single().lineIndex,
                    expectedWord = "修正词条24998"
                )
            )
            assertEquals(totalEntries - 1, SubDictToggleManager.countDictFileEntries(bigFile))

            // Streaming stabledb sync writes both shared and user copies with zero leftover tmp files
            val mgr = SubDictToggleManager(sharedDir, userDir)
            mgr.syncExtDictStableDbAfterEdit("ext/big_lexicon")
            val sharedStable = sharedDir.resolve("ext/big_lexicon.txt")
            val userStable = userDir.resolve("ext/big_lexicon.txt")
            assertTrue(sharedStable.isFile)
            assertTrue(userStable.isFile)
            assertEquals(sharedStable.length(), userStable.length())
            assertTrue(
                "No stale .tmp files should remain in ext/",
                extDir.listFiles().orEmpty().none { it.name.contains(".tmp.") }
            )

            // GB18030 encoded file + UTF-8 BOM + CRLF streaming compatibility
            val gbkFile = extDir.resolve("gbk_sample.dict.yaml")
            gbkFile.writeBytes(
                "---\r\nname: ext/gbk_sample\r\n...\r\n中文词条\tzwct\t50\r\n".toByteArray(java.nio.charset.Charset.forName("GB18030"))
            )
            val gbkPreview = SubDictToggleManager.previewDictFile(gbkFile, query = "中文词条", limit = 10)
            assertEquals(1, gbkPreview.matchedCount)
            assertTrue(
                SubDictToggleManager.updateDictFileEntry(
                    file = gbkFile,
                    lineIndex = gbkPreview.entries.single().lineIndex,
                    expectedWord = "中文词条",
                    newWord = "中文新词",
                    newCode = "zwxc",
                    newWeight = "88",
                    isPinyin = false
                )
            )
            val gbkAfter = SubDictToggleManager.previewDictFile(gbkFile, query = "中文新词", limit = 10)
            assertEquals(1, gbkAfter.matchedCount)
            assertEquals("zwxc", gbkAfter.entries.single().code)
        } finally {
            sharedDir.deleteRecursively()
            userDir.deleteRecursively()
        }
    }
}
