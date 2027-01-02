package com.typefree.core.ime.edit

/**
 * Pure, deterministic policy for "empty paired symbol" backspace.
 *
 * When the cursor sits directly between an immediately adjacent, empty matching pair
 * (e.g. `(|)`, `“|”`, `【|】`), a single idle Backspace should delete both the opener
 * before the cursor and the closer after it. Anything else falls back to the normal
 * one-character backspace so prose is never removed:
 *
 * - any character (including whitespace) between the pair,
 * - opener/closer mismatch,
 * - active selection,
 * - IME composing (engine raw code or host composing region),
 * - repeat / multi-count backspace (long-press auto-repeat),
 * - context that cannot be positively confirmed (null / empty / surrogate halves).
 *
 * Nested pairs such as `((|))` only remove the innermost pair because only the
 * code unit immediately before and immediately after the cursor are inspected.
 */
object EmptyPairBackspacePolicy {

    /** Explicit opener → closer table. All entries are BMP, non-surrogate characters. */
    val PAIRS: Map<Char, Char> = linkedMapOf(
        '(' to ')',
        '（' to '）',
        '[' to ']',
        '［' to '］',
        '【' to '】',
        '{' to '}',
        '｛' to '｝',
        '<' to '>',
        '《' to '》',
        '〈' to '〉',
        '"' to '"',
        '“' to '”',
        '\'' to '\'',
        '‘' to '’',
        '「' to '」',
        '『' to '』',
        '〔' to '〕',
        '〖' to '〗'
    )

    sealed interface Decision {
        /** Perform the normal single backspace. */
        object Normal : Decision

        /** Delete [deleteBefore] code units before and [deleteAfter] code units after the cursor. */
        data class DeletePair(
            val opener: Char,
            val closer: Char,
            val deleteBefore: Int = 1,
            val deleteAfter: Int = 1
        ) : Decision
    }

    /**
     * @param before text immediately before the cursor (only the last code unit is used;
     *   callers typically pass `getTextBeforeCursor(2)`).
     * @param after text immediately after the cursor (only the first code unit is used).
     * @param repeatCount 0 for a single press; > 0 for long-press auto-repeat ticks.
     */
    fun resolve(
        before: CharSequence?,
        after: CharSequence?,
        hasSelection: Boolean,
        isComposing: Boolean,
        repeatCount: Int = 0
    ): Decision {
        if (hasSelection || isComposing || repeatCount != 0) return Decision.Normal
        if (before.isNullOrEmpty() || after.isNullOrEmpty()) return Decision.Normal
        val opener = before[before.length - 1]
        val closer = after[0]
        if (opener.isSurrogate() || closer.isSurrogate()) return Decision.Normal
        val expectedCloser = PAIRS[opener] ?: return Decision.Normal
        if (closer != expectedCloser) return Decision.Normal
        return Decision.DeletePair(opener = opener, closer = closer)
    }
}
