package com.typefree.ime.ux

import com.typefree.ime.data.DoublePinyinLayout
import com.typefree.ime.i18n.AppLang
import com.typefree.ime.ui.screens.CommonPhrasesUiHelper
import com.typefree.ime.ui.screens.OnboardingPinyinDictFlowHelper
import com.typefree.ime.ui.screens.OnboardingStage
import com.typefree.ime.ui.screens.OnboardingTypingChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CommonPhrasesRedesignAndOnboardingTest {

    private fun resolveProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (File(dir, "app/src/main/java/com/typefree/ime/ui/screens/ClipboardAndPhrasesScreen.kt").exists()) {
                return dir
            }
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    @Test
    fun `starter preset banner collapses by default when user already has phrases or imported packs`() {
        assertTrue(
            CommonPhrasesUiHelper.shouldExpandStarterPacksByDefault(
                totalPhraseCount = 0,
                appliedPackCount = 0
            )
        )
        assertFalse(
            CommonPhrasesUiHelper.shouldExpandStarterPacksByDefault(
                totalPhraseCount = 7,
                appliedPackCount = 0
            )
        )
        assertFalse(
            CommonPhrasesUiHelper.shouldExpandStarterPacksByDefault(
                totalPhraseCount = 7,
                appliedPackCount = 1
            )
        )
        assertFalse(
            CommonPhrasesUiHelper.shouldExpandStarterPacksByDefault(
                totalPhraseCount = 0,
                appliedPackCount = 1
            )
        )
    }

    @Test
    fun `shortcut and voice trigger badges format cleanly without duplicate slash or color emoji`() {
        assertEquals(
            "/tf · 九键 83",
            CommonPhrasesUiHelper.formatShortcutBadge("/tf", "/83", AppLang.ZH_CN)
        )
        assertEquals(
            "/tf · T9 83",
            CommonPhrasesUiHelper.formatShortcutBadge("/tf", "83", AppLang.EN)
        )
        assertEquals(
            "/tf · 九鍵 83",
            CommonPhrasesUiHelper.formatShortcutBadge("/tf", "/83", AppLang.ZH_TW)
        )
        assertEquals(
            "/yx",
            CommonPhrasesUiHelper.formatShortcutBadge("/yx", "", AppLang.ZH_CN)
        )
        assertEquals(
            "",
            CommonPhrasesUiHelper.formatShortcutBadge("", "83", AppLang.ZH_CN)
        )

        assertEquals("", CommonPhrasesUiHelper.formatVoiceTriggerBadge(emptyList()))
        assertEquals("typefree官网", CommonPhrasesUiHelper.formatVoiceTriggerBadge(listOf("typefree官网")))
        assertEquals("发邮箱 +2", CommonPhrasesUiHelper.formatVoiceTriggerBadge(listOf("发邮箱", "我的邮箱", "工作邮箱")))
    }

    @Test
    fun `common phrases screen eliminates raw backticks system emojis wrapped search and hard card clipping`() {
        val root = resolveProjectRoot()
        val phrasesSrc = File(
            root,
            "app/src/main/java/com/typefree/ime/ui/screens/ClipboardAndPhrasesScreen.kt"
        ).readText()
        val sharedSrc = File(
            root,
            "app/src/main/java/com/typefree/ime/ui/screens/SharedSettingsComponents.kt"
        ).readText()

        // 1. No raw markdown backticks or 4-line text wall on the main phrases screen
        assertFalse("ClipboardAndPhrasesScreen must NOT render raw backticks", phrasesSrc.contains('`'))
        assertFalse("Old 4-line intro text wall must be removed", phrasesSrc.contains("空缓冲单敲"))

        // 2. Zero system color emojis in phrases screen
        val forbiddenEmojis = listOf("🎙", "✏", "🗑", "📌")
        forbiddenEmojis.forEach { emoji ->
            assertFalse("ClipboardAndPhrasesScreen must NOT use system emoji $emoji", phrasesSrc.contains(emoji))
        }

        // 3. Single-line search bar in top position with compact TrayImport / TrayExport buttons
        assertFalse("Old overflowing search placeholder must be removed", phrasesSrc.contains("搜索常用语正文、备注、/快捷码或语音口令…"))
        assertTrue(phrasesSrc.contains("搜索常用语或 /编码"))
        assertTrue(phrasesSrc.contains("TypeFreeIcons.TrayImport"))
        assertTrue(phrasesSrc.contains("TypeFreeIcons.TrayExport"))
        assertTrue(phrasesSrc.contains("singleLine = true"))
        assertTrue(phrasesSrc.contains("overflow = TextOverflow.Ellipsis"))

        // 3b. Unified grouped tools card + full-width bottom sheet direct command editor
        val directSectionSrc = File(
            root,
            "app/src/main/java/com/typefree/ime/ui/screens/AndroidDirectCommandsSection.kt"
        ).readText()
        assertTrue(phrasesSrc.contains("embeddedInGroupCard = true"))
        assertTrue(directSectionSrc.contains("ModalBottomSheet("))
        assertTrue(directSectionSrc.contains("SpringSegmentedControl("))
        assertTrue(directSectionSrc.contains("AlignedSelectionGrid("))
        assertFalse("Long truncating direct command subtitle must be shortened", directSectionSrc.contains("仅执行手机安全子集"))

        // 4. Smart collapsible starter preset banner with full-bleed LazyRow contentPadding
        assertTrue(phrasesSrc.contains("CommonPhrasesUiHelper.shouldExpandStarterPacksByDefault"))
        assertTrue(phrasesSrc.contains("SmoothDisclosure(expanded = expanded)"))
        assertTrue(phrasesSrc.contains("LazyRow("))
        assertTrue(phrasesSrc.contains("contentPadding = PaddingValues(horizontal = 14.dp)"))

        // 5. Refined phrase entry card using vector icons & overflow menu for reorder/delete
        assertTrue(phrasesSrc.contains("TypeFreeIcons.Mic"))
        assertTrue(phrasesSrc.contains("TypeFreeIcons.Copy"))
        assertTrue(phrasesSrc.contains("TypeFreeIcons.MoreHoriz"))
        assertTrue(phrasesSrc.contains("TypeFreeIcons.Trash"))
        assertTrue(phrasesSrc.contains("DropdownMenu("))
        assertFalse("Legacy crowded text arrow buttons must be removed", phrasesSrc.contains("↑ 上移"))
        assertFalse("Legacy crowded text arrow buttons must be removed", phrasesSrc.contains("↓ 下移"))

        // 6. Dynamic variable chips & syntax guidance live in SharedSnippetEditorDialog without raw backticks
        val editorStart = sharedSrc.indexOf("fun SharedSnippetEditorDialog(")
        val editorEnd = sharedSrc.indexOf("private fun buildSharedAiDevPresetPack(")
        assertTrue("SharedSnippetEditorDialog section must exist", editorStart >= 0 && editorEnd > editorStart)
        val editorBlock = sharedSrc.substring(editorStart, editorEnd)
        assertFalse("SharedSnippetEditorDialog must NOT contain raw backticks", editorBlock.contains('`'))
        listOf("{{date}}", "{{time}}", "{{lunar}}", "{{clipboard}}", "{{cursor}}").forEach { token ->
            assertTrue("SharedSnippetEditorDialog must expose dynamic variable $token", editorBlock.contains(token))
        }
    }

    @Test
    fun `onboarding pinyin dict and octagram grammar step covers full pinyin T9 and all 6 double pinyin layouts`() {
        val helper = OnboardingPinyinDictFlowHelper

        // Full Pinyin (rime_ice), T9 Pinyin, and Shuangpin (all 6 layouts) all enter PINYIN_DICT_PACKS
        val coveredChoices = listOf(
            OnboardingTypingChoice.PINYIN_26 to helper.BUILTIN_RIME_ICE_ID,
            OnboardingTypingChoice.PINYIN_T9 to helper.BUILTIN_RIME_ICE_ID,
            OnboardingTypingChoice.PINYIN_T9 to "luna_pinyin",
            OnboardingTypingChoice.DOUBLE_FLYPY to helper.BUILTIN_RIME_ICE_ID,
            OnboardingTypingChoice.DOUBLE_FLYPY to "luna_pinyin",
            OnboardingTypingChoice.DOUBLE_FLYPY to "pinyin_simp"
        )
        coveredChoices.forEach { (choice, variant) ->
            assertTrue("Expected $choice (variant=$variant) to enter PINYIN_DICT_PACKS", helper.isPinyinChoice(choice, variant))
            assertEquals(5, helper.totalSteps(choice, variant))
            assertEquals(OnboardingStage.ENABLE_SWITCH, helper.resolveStage(0, choice, variant))
            assertEquals(OnboardingStage.TYPING_SCHEME, helper.resolveStage(1, choice, variant))
            assertEquals(OnboardingStage.PINYIN_DICT_PACKS, helper.resolveStage(2, choice, variant))
            assertEquals(OnboardingStage.VOICE_AI_ROUTE, helper.resolveStage(3, choice, variant))
            assertEquals(OnboardingStage.LIVE_TRIAL, helper.resolveStage(4, choice, variant))
            assertEquals(2, helper.stepIndexForStage(OnboardingStage.PINYIN_DICT_PACKS, choice, variant))
            assertEquals(3, helper.stepIndexForStage(OnboardingStage.VOICE_AI_ROUTE, choice, variant))
            assertEquals(4, helper.stepIndexForStage(OnboardingStage.LIVE_TRIAL, choice, variant))
        }

        // Non-rime-ice choices remain 4 steps without PINYIN_DICT_PACKS
        val skippedChoices = listOf(
            OnboardingTypingChoice.PINYIN_26 to "luna_pinyin",
            OnboardingTypingChoice.PINYIN_26 to "pinyin_simp",
            OnboardingTypingChoice.ENGLISH_QWERTY to helper.BUILTIN_RIME_ICE_ID,
            OnboardingTypingChoice.CODETABLE to helper.BUILTIN_RIME_ICE_ID
        )
        skippedChoices.forEach { (choice, variant) ->
            assertFalse("Expected $choice (variant=$variant) to skip PINYIN_DICT_PACKS", helper.isPinyinChoice(choice, variant))
            assertEquals(4, helper.totalSteps(choice, variant))
            assertEquals(OnboardingStage.VOICE_AI_ROUTE, helper.resolveStage(2, choice, variant))
            assertEquals(OnboardingStage.LIVE_TRIAL, helper.resolveStage(3, choice, variant))
        }

        // All 6 Double Pinyin layouts share rime_ice + octagram grammar schema patch list
        assertEquals(7, DoublePinyinLayout.entries.size)
        DoublePinyinLayout.entries.forEach { layout ->
            assertTrue(
                "DoublePinyinLayout ${layout.name} (${layout.rimeSchemaId}) must be in ALL_SCHEMA_IDS",
                layout.rimeSchemaId in DoublePinyinLayout.ALL_SCHEMA_IDS
            )
        }

        // Verify onboarding dict step copy explicitly addresses Full / Shuangpin / T9 users
        val root = resolveProjectRoot()
        val onboardingSrc = File(
            root,
            "app/src/main/java/com/typefree/ime/ui/screens/OnboardingFlowScreen.kt"
        ).readText()
        assertTrue(onboardingSrc.contains("全拼/双拼/九键通用"))
        assertTrue(onboardingSrc.contains("大幅减少全拼/双拼/九键长句连打同音错字"))
    }
}
