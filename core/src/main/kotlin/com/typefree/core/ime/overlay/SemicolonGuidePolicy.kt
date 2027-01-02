package com.typefree.core.ime.overlay

import com.typefree.core.ime.profile.SchemaArchetype
import com.typefree.core.ime.profile.SchemaProfile
import java.util.Locale

/**
 * Single cross-platform policy for the `;` fast-symbol guide (Android, macOS, Windows, iOS parity).
 *
 * Defaults shared by every scheme with the `;` guide enabled (full pinyin, double pinyin, Wubi / Huma /
 * Zhengma codetables, Xiaohe Yinxing):
 * - `;` + Space (or 1st candidate) -> `：`, `;;` (or 2nd candidate) -> `；`;
 * - ASCII punctuation mode -> `:` / `;`;
 * - per-scheme overrides (`quick_symbols.yaml` `space_commit` / `double_tap_commit`, `<schema>_top.txt`)
 *   still win over these defaults via [SymbolTrie].
 *
 * Double pinyin layouts using `;` as a mid-word final (Microsoft / Sogou / Ziguang) only enter the guide
 * when idle (empty composition): `;` can never start a syllable there, while mid-composition `;` must
 * keep flowing to the speller untouched.
 */
object SemicolonGuidePolicy {
    const val DEFAULT_GUIDE_KEY: Char = ';'
    const val FULL_WIDTH_GUIDE_KEY: Char = '；'
    const val DEFAULT_PRIMARY_COMMIT: String = "："
    const val DEFAULT_SECONDARY_COMMIT: String = "；"
    const val DEFAULT_PRIMARY_ASCII_COMMIT: String = ":"
    const val DEFAULT_SECONDARY_ASCII_COMMIT: String = ";"

    /** Built-in double pinyin schema ids whose speller treats `;` as a phonetic final. */
    val SEMICOLON_FINAL_SCHEMA_IDS: Set<String> = setOf(
        "double_pinyin_mspy",
        "double_pinyin_sogou",
        "double_pinyin_ziguang"
    )

    fun isGuideChar(ch: Char, guideKey: Char? = DEFAULT_GUIDE_KEY): Boolean {
        if (guideKey == null) return false
        return ch == guideKey || (guideKey == DEFAULT_GUIDE_KEY && ch == FULL_WIDTH_GUIDE_KEY)
    }

    /**
     * Implicit primary (`guide + Space`) output when no explicit `space_commit` override exists:
     * only the stock `;` guide with stock `；` double-tap gets the shared `：` primary.
     */
    fun implicitPrimaryCommit(guideKey: Char, doubleTapCommit: String): String? =
        if (guideKey == DEFAULT_GUIDE_KEY && doubleTapCommit == DEFAULT_SECONDARY_COMMIT) {
            DEFAULT_PRIMARY_COMMIT
        } else {
            null
        }

    fun usesSemicolonAsFinalKey(schemaId: String): Boolean =
        schemaId.trim().lowercase(Locale.ROOT) in SEMICOLON_FINAL_SCHEMA_IDS

    /** `true` when `;` is a mid-word phonetic final for [profile] (sentence pinyin with `;` in the alphabet). */
    fun usesSemicolonAsFinalKey(profile: SchemaProfile): Boolean =
        profile.archetype == SchemaArchetype.SENTENCE_PINYIN &&
            (profile.isCodeAlphabetChar(DEFAULT_GUIDE_KEY) || usesSemicolonAsFinalKey(profile.schemaId))

    /**
     * Guide key that may open the fast-symbol overlay when the composition is empty, or `null` when the
     * guide is disabled for [profile]. `;`-final double pinyin layouts get `;` back for idle use even
     * when their profile left [SchemaProfile.overlayGuideKey] `null` because `;` is a code char.
     */
    fun idleGuideKey(profile: SchemaProfile, allowSemicolonFinalSchemes: Boolean = true): Char? {
        if (profile.overlayEnabled) return profile.overlayGuideKey
        val configured = profile.overlayGuideKey
        if (allowSemicolonFinalSchemes &&
            usesSemicolonAsFinalKey(profile) &&
            (configured == null || configured == DEFAULT_GUIDE_KEY)
        ) {
            return DEFAULT_GUIDE_KEY
        }
        return null
    }

    /** Whether [ch] should open the `;` fast-symbol guide. Never fires mid-composition. */
    fun shouldEnterGuide(
        profile: SchemaProfile,
        ch: Char,
        isIdle: Boolean,
        allowSemicolonFinalSchemes: Boolean = true
    ): Boolean {
        if (!isIdle) return false
        return isGuideChar(ch, idleGuideKey(profile, allowSemicolonFinalSchemes))
    }

    /**
     * Engine-agnostic variant for engines without a [SchemaProfile] (Android `RimeInputEngine`, iOS):
     * `;` (or `；`) opens the guide only when idle, for every layout (including `;`-final ones).
     */
    fun shouldEnterGuideWhenIdle(ch: Char, isIdle: Boolean, guideKey: Char? = DEFAULT_GUIDE_KEY): Boolean =
        isIdle && isGuideChar(ch, guideKey)

    /**
     * Whether a mid-composition `;` is a phonetic code char that must reach the speller untouched
     * (Microsoft / Sogou / Ziguang double pinyin), instead of selecting the 2nd candidate.
     */
    fun isMidCompositionSemicolonCode(ch: Char, isComposing: Boolean, semicolonIsFinalKey: Boolean): Boolean =
        ch == DEFAULT_GUIDE_KEY && isComposing && semicolonIsFinalKey

    /** `;` fast-symbol primary/secondary pair used by candidate bars when only defaults apply. */
    fun defaultGuidePair(asciiPunct: Boolean): Pair<String, String> =
        if (asciiPunct) {
            DEFAULT_PRIMARY_ASCII_COMMIT to DEFAULT_SECONDARY_ASCII_COMMIT
        } else {
            DEFAULT_PRIMARY_COMMIT to DEFAULT_SECONDARY_COMMIT
        }
}
