package com.typefree.core.ime.edit

import com.typefree.core.ime.edit.EmptyPairBackspacePolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmptyPairBackspacePolicyTest {

    private fun resolve(
        before: CharSequence?,
        after: CharSequence?,
        hasSelection: Boolean = false,
        isComposing: Boolean = false,
        repeatCount: Int = 0
    ) = EmptyPairBackspacePolicy.resolve(before, after, hasSelection, isComposing, repeatCount)

    @Test
    fun everyPairInTableDeletesBothSides() {
        val expected = listOf(
            "()", "（）", "[]", "［］", "【】", "{}", "｛｝", "<>", "《》", "〈〉",
            "\"\"", "“”", "''", "‘’", "「」", "『』", "〔〕", "〖〗"
        )
        assertEquals(expected.size, EmptyPairBackspacePolicy.PAIRS.size)
        for (pair in expected) {
            val decision = resolve("x" + pair[0], pair[1] + "y")
            assertEquals("pair $pair", Decision.DeletePair(pair[0], pair[1], 1, 1), decision)
        }
    }

    @Test
    fun pairAtStartAndEndOfField() {
        assertEquals(Decision.DeletePair('(', ')'), resolve("(", ")"))
    }

    @Test
    fun nestedPairDeletesOnlyInnermost() {
        val decision = resolve("((", "))") as Decision.DeletePair
        assertEquals(1, decision.deleteBefore)
        assertEquals(1, decision.deleteAfter)
        assertEquals(Decision.DeletePair('【', '】'), resolve("（【", "】）"))
    }

    @Test
    fun whitespaceOrContentBetweenFallsBack() {
        assertEquals(Decision.Normal, resolve("( ", ")"))
        assertEquals(Decision.Normal, resolve("(", " )"))
        assertEquals(Decision.Normal, resolve("(a", ")"))
        assertEquals(Decision.Normal, resolve("“\n", "”"))
        assertEquals(Decision.Normal, resolve("（\u3000", "）"))
    }

    @Test
    fun mismatchedOrReversedPairFallsBack() {
        assertEquals(Decision.Normal, resolve("(", "]"))
        assertEquals(Decision.Normal, resolve("（", ")"))
        assertEquals(Decision.Normal, resolve("“", "“"))
        assertEquals(Decision.Normal, resolve("”", "“"))
        assertEquals(Decision.Normal, resolve(")", "("))
        assertEquals(Decision.Normal, resolve("‘", "'"))
    }

    @Test
    fun selectionComposingAndRepeatFallBack() {
        assertEquals(Decision.Normal, resolve("(", ")", hasSelection = true))
        assertEquals(Decision.Normal, resolve("(", ")", isComposing = true))
        assertEquals(Decision.Normal, resolve("(", ")", repeatCount = 1))
        assertEquals(Decision.Normal, resolve("(", ")", repeatCount = 5))
        assertEquals(Decision.Normal, resolve("(", ")", repeatCount = -1))
    }

    @Test
    fun nullOrEmptyContextFallsBack() {
        assertEquals(Decision.Normal, resolve(null, ")"))
        assertEquals(Decision.Normal, resolve("(", null))
        assertEquals(Decision.Normal, resolve("", ")"))
        assertEquals(Decision.Normal, resolve("(", ""))
        assertEquals(Decision.Normal, resolve(null, null))
    }

    @Test
    fun surrogatePairsAroundCursorFallBack() {
        val emoji = "\uD83D\uDE00" // 😀
        assertEquals(Decision.Normal, resolve("a$emoji", ")"))
        assertEquals(Decision.Normal, resolve("(", emoji))
        assertEquals(Decision.Normal, resolve(emoji, emoji))
        // Lone surrogate halves (truncated context) never match.
        assertEquals(Decision.Normal, resolve("\uD83D", ")"))
        assertEquals(Decision.Normal, resolve("(", "\uDE00"))
        // Emoji outside the immediate pair does not block the pair (including 2-char IC slices
        // where getTextBeforeCursor(2) captures the low surrogate of a preceding emoji).
        assertEquals(Decision.DeletePair('(', ')'), resolve("$emoji(", ")$emoji"))
        assertEquals(Decision.DeletePair('(', ')'), resolve("\uDE00(", ")\uD83D"))
    }

    @Test
    fun cjkProseIsNeverTreatedAsPair() {
        assertEquals(Decision.Normal, resolve("你好", "世界"))
        assertEquals(Decision.Normal, resolve("他说：“你好", "”"))
        assertEquals(Decision.Normal, resolve("书名《三体", "》"))
        assertEquals(Decision.Normal, resolve("。", "，"))
        assertEquals(Decision.Normal, resolve("don", "'t"))
    }

    @Test
    fun tableContainsNoSurrogates() {
        assertTrue(EmptyPairBackspacePolicy.PAIRS.all { (k, v) -> !k.isSurrogate() && !v.isSurrogate() })
    }
}
