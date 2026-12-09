package com.typefree.ime.ime

import com.typefree.ime.data.AppRepository
import com.typefree.ime.data.ClipboardEntry
import com.typefree.ime.ime.clipboard.ClipboardFilterTab
import com.typefree.ime.ime.clipboard.ClipboardSmartExtractor
import com.typefree.ime.ime.clipboard.SmartClipKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardManagerTest {

    @Test
    fun `extracts 6-digit OTP from Chinese SMS while skipping year prefix`() {
        val sms = "【飞书】2026年安全提醒：您的登录验证码是 638291，5分钟内有效，请勿泄露。"
        val extracted = ClipboardSmartExtractor.extractPrimary(sms)
        assertNotNull(extracted)
        assertEquals(SmartClipKind.OTP_CODE, extracted?.kind)
        assertEquals("638291", extracted?.extractedValue)
        assertEquals("🔢 仅填 638291", extracted?.chipLabel)
    }

    @Test
    fun `extracts English verification code`() {
        val msg = "Your GitHub authentication passcode is 904812. Do not share it."
        val extracted = ClipboardSmartExtractor.extractPrimary(msg)
        assertNotNull(extracted)
        assertEquals(SmartClipKind.OTP_CODE, extracted?.kind)
        assertEquals("904812", extracted?.extractedValue)
    }

    @Test
    fun `extracts URL cleanly without trailing Chinese punctuation`() {
        val msg = "安卓小鹤官网地址：https://flypy.cc/download，点此查看教程。"
        val extracted = ClipboardSmartExtractor.extractPrimary(msg)
        assertNotNull(extracted)
        assertEquals(SmartClipKind.URL, extracted?.kind)
        assertEquals("https://flypy.cc/download", extracted?.extractedValue)
    }

    @Test
    fun `extracts email and mainland phone number`() {
        val emailMsg = "请发送简历至 dev.team@typefree.org 谢谢"
        val emailExt = ClipboardSmartExtractor.extractPrimary(emailMsg)
        assertEquals(SmartClipKind.EMAIL, emailExt?.kind)
        assertEquals("dev.team@typefree.org", emailExt?.extractedValue)

        val phoneMsg = "收件人王先生 联系电话 +86 138-0013-8000 顺丰到付"
        val phoneExt = ClipboardSmartExtractor.extractPrimary(phoneMsg)
        assertEquals(SmartClipKind.PHONE, phoneExt?.kind)
        assertEquals("13800138000", phoneExt?.extractedValue)

        assertNull(ClipboardSmartExtractor.extractPrimary("今天下午三点开产品评审会"))
    }

    @Test
    fun `filterItems separates ALL PINNED and SMART tabs accurately`() {
        val entries = listOf(
            ClipboardEntry(id = "1", text = "北京市海淀区中关村软件园", timestamp = 300L, isPinned = true),
            ClipboardEntry(id = "2", text = "【顺丰】取件码 884216", timestamp = 200L, isPinned = false),
            ClipboardEntry(id = "3", text = "普通临时备注文本", timestamp = 100L, isPinned = false)
        )

        assertEquals(3, ClipboardSmartExtractor.filterItems(entries, ClipboardFilterTab.ALL).size)
        assertEquals(
            listOf("1"),
            ClipboardSmartExtractor.filterItems(entries, ClipboardFilterTab.PINNED).map { it.id }
        )
        assertEquals(
            listOf("2"),
            ClipboardSmartExtractor.filterItems(entries, ClipboardFilterTab.SMART).map { it.id }
        )
    }

    @Test
    fun `upsertClipboardList deduplicates preserves pin state and caps unpinned at 200`() {
        var list = emptyList<ClipboardEntry>()

        // Seed 2 pinned items
        val (afterFirst, p1) = AppRepository.upsertClipboardList(list, "常用地址A", forcePinned = true, nowMs = 100L)
        assertNotNull(p1)
        assertEquals("常用地址A", p1?.text)
        list = afterFirst
        list = AppRepository.upsertClipboardList(list, "常用邮箱B", forcePinned = true, nowMs = 200L).first

        // Re-copying an already pinned item with forcePinned=false MUST preserve its isPinned=true status!
        list = AppRepository.upsertClipboardList(list, "常用地址A", forcePinned = false, nowMs = 300L).first
        val pinnedA = list.first { it.text == "常用地址A" }
        assertTrue(pinnedA.isPinned)
        assertEquals(300L, pinnedA.timestamp)

        // Add 205 unpinned items -> unpinned should cap at 200, while all 2 pinned items remain at the top!
        for (i in 1..205) {
            list = AppRepository.upsertClipboardList(
                existing = list,
                rawText = "临时复制条目 #$i",
                forcePinned = false,
                nowMs = 1000L + i
            ).first
        }

        assertEquals(202, list.size)
        assertEquals(2, list.count { it.isPinned })
        assertEquals(200, list.count { !it.isPinned })
        assertTrue(list[0].isPinned && list[1].isPinned)
        assertEquals("临时复制条目 #205", list[2].text)
    }

    @Test
    fun `smart extractor cache warms and peeks exact smart count without rescanning`() {
        ClipboardSmartExtractor.clearCacheForTest()
        val longPlainScript = buildString {
            repeat(80) { idx ->
                append("# step $idx installing local helper modules without entities\n")
            }
        }
        val entries = listOf(
            ClipboardEntry(id = "a", text = "【菜鸟驿站】取件码 3-2-1048 请及时领取", timestamp = 300L),
            ClipboardEntry(id = "b", text = longPlainScript, timestamp = 200L),
            ClipboardEntry(id = "c", text = "官网 https://typefree.xuezhao.space/pro 查看详情", timestamp = 100L),
            ClipboardEntry(id = "d", text = "短词", timestamp = 50L)
        )

        assertNull(ClipboardSmartExtractor.peekCachedSmartCount(entries))
        assertEquals(0, ClipboardSmartExtractor.peekPartialCachedSmartCount(entries))

        val total = ClipboardSmartExtractor.countSmartItems(entries)
        assertEquals(2, total)
        assertEquals(2, ClipboardSmartExtractor.peekCachedSmartCount(entries))
        assertEquals(2, ClipboardSmartExtractor.peekPartialCachedSmartCount(entries))
    }

    @Test
    fun `formatCardBodyPreview bounds multi-kilobyte clipboard text to compact non-empty lines`() {
        val multiKb = buildString {
            append("\n   \n  # 1. 下载并解压 Win32-OpenSSH   \n\n")
            append("Expand-Archive -Path OpenSSH.zip   \n")
            repeat(120) { idx ->
                append("line_$idx = very_long_payload_segment_for_benchmarking_card_preview_truncation\n")
            }
        }

        val preview = ClipboardSmartExtractor.formatCardBodyPreview(multiKb)
        assertTrue(preview.startsWith("# 1. 下载并解压 Win32-OpenSSH\nExpand-Archive -Path OpenSSH.zip"))
        assertTrue("Expected bounded preview <= 220 chars, got ${preview.length}", preview.length <= 220)
        assertTrue("Expected at most 4 lines", preview.lines().size <= 4)
        assertEquals("", ClipboardSmartExtractor.formatCardBodyPreview("   \n\n  "))
    }
}
