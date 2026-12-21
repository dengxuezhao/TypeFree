package com.typefree.ime.v391

import android.os.Build
import android.text.InputType
import androidx.compose.ui.unit.dp
import com.typefree.ime.data.AppRepository
import com.typefree.ime.data.AppSettings
import com.typefree.ime.data.CandidateFontScale
import com.typefree.ime.data.InMemoryKeyValueStore
import com.typefree.ime.data.JvmAesGcmCipher
import com.typefree.ime.data.KeyboardHeightMode
import com.typefree.ime.data.OneHandedMode
import com.typefree.ime.data.SecretVault
import com.typefree.ime.data.SpaceLongPressAction
import com.typefree.ime.ime.KeyboardMetrics
import com.typefree.ime.ime.chrome.InlineClipBounds
import com.typefree.ime.ime.chrome.computeInlineChipClipBounds
import com.typefree.ime.ime.chrome.computeInlineChipClipRect
import com.typefree.ime.ime.autofill.InflatedInlineChip
import com.typefree.ime.ime.autofill.InlineAutofillController
import com.typefree.ime.ime.autofill.InlineAutofillPlatformAdapter
import com.typefree.ime.ime.autofill.InlineRequestPlan
import com.typefree.ime.ime.autofill.InlineSuggestionDescriptor
import com.typefree.ime.ime.autofill.InlineSuggestionKind
import com.typefree.ime.ime.autofill.InlineSuggestionSource
import com.typefree.ime.ime.autofill.JetpackInlineStyleSpec
import com.typefree.ime.ime.autofill.shouldPinInlineChip
import com.typefree.ime.ui.screens.ApiConfigBackupHelper
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardMetricsAndAutofillCoreTest {

    @Test
    fun `legacy fromLevel preserves exact v3_9_0 pixel heights and stretch vs lift behavior`() {
        val expectedStretch4Row = listOf(227, 239, 252, 269, 281)
        KeyboardMetrics.ALL_LEVELS.forEachIndexed { idx, level ->
            val m = KeyboardMetrics.fromLevel(
                level = level,
                isLandscape = false,
                heightMode = KeyboardHeightMode.STRETCH,
                showNumberRow = false
            )
            assertEquals(expectedStretch4Row[idx].dp, m.frameHeight)
            assertEquals(34.dp, m.topBarHeight)
            assertEquals(29.dp, m.candidateChipHeight)
            assertEquals(15.5f, m.candidateFontSizeSp, 0.001f)
            assertEquals(42, m.fixedChromeDp)
            assertEquals(0.dp, m.liftHeight)
        }

        val expectedLift4Row = listOf(252, 260, 268, 276, 284)
        KeyboardMetrics.ALL_LIFT_LEVELS.forEachIndexed { idx, liftLevel ->
            val m = KeyboardMetrics.fromLevel(
                level = 2, // Legacy LIFT mode ignores stretch level when decoupledLiftDp is null
                isLandscape = false,
                heightMode = KeyboardHeightMode.LIFT,
                liftLevel = liftLevel,
                showNumberRow = false
            )
            assertEquals(1.00f, m.scale, 0.0001f)
            assertEquals(1.00f, m.keyFontScale, 0.0001f)
            assertEquals(210.dp, m.keyAreaHeight)
            assertEquals((liftLevel * 8).dp, m.liftHeight)
            assertEquals(expectedLift4Row[idx].dp, m.frameHeight)
        }

        val landscape = KeyboardMetrics.fromLevel(
            level = 2,
            isLandscape = true,
            heightMode = KeyboardHeightMode.LIFT,
            liftLevel = 4
        )
        assertEquals(0.dp, landscape.liftHeight)
        assertEquals(190.dp, landscape.frameHeight)
    }

    @Test
    fun `decoupled resolve combines key scale and 0_to_56dp bottom lift additively and zeroes lift in landscape`() {
        // Simultaneous level = +2 (1.14x -> 239.dp) + bottomLiftDp = 48 -> 42 + 239 + 48 = 329.dp
        val comfortPlusLift = KeyboardMetrics.resolve(
            level = 2,
            bottomLiftDp = 48,
            isLandscape = false,
            showNumberRow = false,
            candidateFontScale = CandidateFontScale.STANDARD
        )
        assertEquals(2, comfortPlusLift.level)
        assertEquals(1.14f, comfortPlusLift.scale, 0.0001f)
        assertEquals(1.00f, comfortPlusLift.elementScale, 0.0001f)
        assertEquals(1.08f, comfortPlusLift.keyFontScale, 0.0001f)
        assertEquals(239.dp, comfortPlusLift.keyAreaHeight)
        assertEquals(48.dp, comfortPlusLift.liftHeight)
        assertEquals(329.dp, comfortPlusLift.frameHeight)

        // Same result via optional decoupledLiftDp parameter on fromLevel
        val viaFromLevel = KeyboardMetrics.fromLevel(
            level = 2,
            isLandscape = false,
            decoupledLiftDp = 48,
            candidateFontScale = CandidateFontScale.STANDARD
        )
        assertEquals(comfortPlusLift, viaFromLevel)

        // Compact (-2 -> 0.88x -> 185.dp) + max 64dp bottom cushion -> 42 + 185 + 64 = 291.dp
        val compactMaxLift = KeyboardMetrics.resolve(
            level = -2,
            bottomLiftDp = 99, // Clamps to 64dp
            isLandscape = false,
            showNumberRow = false
        )
        assertEquals(0.88f, compactMaxLift.scale, 0.0001f)
        assertEquals(0.88f, compactMaxLift.elementScale, 0.0001f)
        assertEquals(0.94f, compactMaxLift.keyFontScale, 0.0001f)
        assertEquals(185.dp, compactMaxLift.keyAreaHeight)
        assertEquals(64.dp, compactMaxLift.liftHeight)
        assertEquals(291.dp, compactMaxLift.frameHeight)

        // Negative bottomLiftDp clamps to 0.dp
        val clampedZeroLift = KeyboardMetrics.resolve(level = 0, bottomLiftDp = -12)
        assertEquals(0.dp, clampedZeroLift.liftHeight)
        assertEquals(252.dp, clampedZeroLift.frameHeight)

        // Gentle keyFontScale table across -2..+2
        val expectedKeyFontScales = listOf(0.94f, 0.97f, 1.00f, 1.04f, 1.08f)
        KeyboardMetrics.ALL_LEVELS.forEachIndexed { idx, lvl ->
            val m = KeyboardMetrics.resolve(level = lvl, bottomLiftDp = 16)
            assertEquals(expectedKeyFontScales[idx], m.keyFontScale, 0.0001f)
        }

        // Landscape enforces 0.dp bottom lift regardless of portrait bottomLiftDp
        val landscapeComfortLift = KeyboardMetrics.resolve(
            level = 2,
            bottomLiftDp = 48,
            isLandscape = true,
            showNumberRow = false
        )
        assertEquals(0.dp, landscapeComfortLift.liftHeight)
        assertEquals(148.dp, landscapeComfortLift.keyAreaHeight)
        assertEquals(190.dp, landscapeComfortLift.frameHeight)
        assertEquals(0.90f, landscapeComfortLift.keyFontScale, 0.0001f)
    }

    @Test
    fun `CandidateFontScale links topBarHeight, candidateChipHeight, candidateFontSizeSp, and frameHeight invariants`() {
        val mStandard = KeyboardMetrics.resolve(
            level = 0,
            bottomLiftDp = 0,
            candidateFontScale = CandidateFontScale.STANDARD
        )
        assertEquals(0, CandidateFontScale.STANDARD.level)
        assertEquals(34.dp, mStandard.topBarHeight)
        assertEquals(29.dp, mStandard.candidateChipHeight)
        assertEquals(15.5f, mStandard.candidateFontSizeSp, 0.001f)
        assertEquals(42, mStandard.fixedChromeDp)
        assertEquals(252.dp, mStandard.frameHeight)

        val mLarge = KeyboardMetrics.resolve(
            level = 0,
            bottomLiftDp = 0,
            candidateFontScale = CandidateFontScale.LARGE
        )
        assertEquals(1, CandidateFontScale.LARGE.level)
        assertEquals(38.dp, mLarge.topBarHeight)
        assertEquals(33.dp, mLarge.candidateChipHeight)
        assertEquals(17.0f, mLarge.candidateFontSizeSp, 0.001f)
        assertEquals(46, mLarge.fixedChromeDp)
        assertEquals(256.dp, mLarge.frameHeight)

        val mExtraLarge = KeyboardMetrics.resolve(
            level = 0,
            bottomLiftDp = 0,
            candidateFontScale = CandidateFontScale.EXTRA_LARGE
        )
        assertEquals(2, CandidateFontScale.EXTRA_LARGE.level)
        assertEquals(44.dp, mExtraLarge.topBarHeight)
        assertEquals(38.dp, mExtraLarge.candidateChipHeight)
        assertEquals(19.5f, mExtraLarge.candidateFontSizeSp, 0.001f)
        assertEquals(52, mExtraLarge.fixedChromeDp)
        assertEquals(262.dp, mExtraLarge.frameHeight)

        // Exhaustive additive frameHeight invariant across scales, levels, lift values, number row, and orientation
        for (fontScale in CandidateFontScale.entries) {
            for (level in KeyboardMetrics.ALL_LEVELS) {
                for (lift in listOf(0, 16, 48, 56)) {
                    for (numRow in listOf(false, true)) {
                        for (landscape in listOf(false, true)) {
                            val m = KeyboardMetrics.resolve(
                                level = level,
                                bottomLiftDp = lift,
                                isLandscape = landscape,
                                showNumberRow = numRow,
                                candidateFontScale = fontScale
                            )
                            val expectedChrome = m.topBarHeight.value.toInt() + 8
                            assertEquals(expectedChrome, m.fixedChromeDp)
                            val expectedFrame = m.fixedChromeDp +
                                m.keyAreaHeight.value.toInt() +
                                m.liftHeight.value.toInt()
                            assertEquals(expectedFrame.dp, m.frameHeight)
                            if (landscape) {
                                assertEquals(0.dp, m.liftHeight)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `AppSettings defaults, legacy lift migration, AppRepository hydration, and backup round-trip`() {
        val defaults = AppSettings()
        assertEquals(KeyboardMetrics.DEFAULT_LEVEL, defaults.keyboardHeightLevel)
        assertEquals(KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP, defaults.keyboardBottomLiftDp)
        assertEquals(36, defaults.resolvedBottomLiftDp())
        assertEquals(CandidateFontScale.STANDARD, defaults.candidateFontScale)
        assertEquals(OneHandedMode.OFF, defaults.oneHandedMode)
        assertFalse(defaults.t9LeftHandedMirror)
        assertEquals(SpaceLongPressAction.VOICE_HOLD, defaults.spaceLongPressAction)
        val defaultMetrics = KeyboardMetrics.fromSettings(defaults)
        assertEquals(1.08f, defaultMetrics.scale, 0.0001f)
        assertEquals(227.dp, defaultMetrics.keyAreaHeight)
        assertEquals(36.dp, defaultMetrics.liftHeight)
        assertEquals(305.dp, defaultMetrics.frameHeight)

        // Pure helper migration from legacy LIFT levels 0..4 -> 0/8/16/24/32dp
        for (lvl in 0..4) {
            val legacyLift = AppSettings(
                keyboardHeightMode = KeyboardHeightMode.LIFT,
                keyboardLiftLevel = lvl,
                keyboardBottomLiftDp = -1
            )
            assertEquals(lvl * 8, legacyLift.resolvedBottomLiftDp())
            assertEquals(
                lvl * 8,
                AppRepository.migrateSettingsToV391DecoupledLift(legacyLift).keyboardBottomLiftDp
            )
        }
        // Legacy STRETCH mode migrates to 0dp bottom lift while preserving keyboardHeightLevel
        val legacyStretch = AppSettings(
            keyboardHeightMode = KeyboardHeightMode.STRETCH,
            keyboardHeightLevel = 2,
            keyboardLiftLevel = 3,
            keyboardBottomLiftDp = -1
        )
        assertEquals(0, legacyStretch.resolvedBottomLiftDp())
        val migratedStretch = AppRepository.migrateSettingsToV391DecoupledLift(legacyStretch)
        assertEquals(0, migratedStretch.keyboardBottomLiftDp)
        assertEquals(281.dp, KeyboardMetrics.fromSettings(migratedStretch).frameHeight)

        // AppRepository loading v3.9.0 JSON (without v3.9.1 keys) migrates keyboardLiftLevel * 8 cleanly
        val publicStore = InMemoryKeyValueStore()
        val secretStore = InMemoryKeyValueStore()
        val cipher = JvmAesGcmCipher()
        publicStore.putBoolean(AppRepository.KEY_MIGRATED_V340_COMPACT_4ROW_AND_LIFT, true)
        publicStore.putString(
            AppRepository.KEY_SETTINGS,
            """
            {
              "keyboardHeightMode": "LIFT",
              "keyboardLiftLevel": 3,
              "keyboardHeightLevel": 0
            }
            """.trimIndent()
        )
        val repo = AppRepository(
            appContext = null,
            publicStore = publicStore,
            secretVault = SecretVault(secretStore, cipher)
        )
        val hydrated = repo.settings.value
        assertEquals(24, hydrated.keyboardBottomLiftDp)
        assertEquals(CandidateFontScale.STANDARD, hydrated.candidateFontScale)
        assertEquals(OneHandedMode.OFF, hydrated.oneHandedMode)
        assertFalse(hydrated.t9LeftHandedMirror)
        assertEquals(SpaceLongPressAction.VOICE_HOLD, hydrated.spaceLongPressAction)
        assertEquals(276.dp, KeyboardMetrics.fromSettings(hydrated).frameHeight)

        // Persist updated v3.9.1 fields and reload repository
        repo.updateSettings {
            it.copy(
                keyboardHeightLevel = 1,
                keyboardBottomLiftDp = 44,
                candidateFontScale = CandidateFontScale.LARGE,
                oneHandedMode = OneHandedMode.LEFT,
                t9LeftHandedMirror = true,
                spaceLongPressAction = SpaceLongPressAction.TOGGLE_LANGUAGE
            )
        }
        val reloaded = AppRepository(
            appContext = null,
            publicStore = publicStore,
            secretVault = SecretVault(secretStore, cipher)
        ).settings.value
        assertEquals(1, reloaded.keyboardHeightLevel)
        assertEquals(44, reloaded.keyboardBottomLiftDp)
        assertEquals(CandidateFontScale.LARGE, reloaded.candidateFontScale)
        assertEquals(OneHandedMode.LEFT, reloaded.oneHandedMode)
        assertTrue(reloaded.t9LeftHandedMirror)
        assertEquals(SpaceLongPressAction.TOGGLE_LANGUAGE, reloaded.spaceLongPressAction)
        // 46 (LARGE chrome) + 227 (1.08x 4-row) + 44 (lift) = 317.dp
        assertEquals(317.dp, KeyboardMetrics.fromSettings(reloaded).frameHeight)

        // ApiConfigBackupHelper round-trip and legacy backup migration
        val exportedJson = ApiConfigBackupHelper.exportSettingsJson(reloaded, includeSecrets = false)
        val imported = ApiConfigBackupHelper.parseAndMergeConfigJson(exportedJson, AppSettings()).getOrThrow()
        assertEquals(44, imported.keyboardBottomLiftDp)
        assertEquals(CandidateFontScale.LARGE, imported.candidateFontScale)
        assertEquals(OneHandedMode.LEFT, imported.oneHandedMode)
        assertTrue(imported.t9LeftHandedMirror)
        assertEquals(SpaceLongPressAction.TOGGLE_LANGUAGE, imported.spaceLongPressAction)

        val legacyBackupImported = ApiConfigBackupHelper.parseAndMergeConfigJson(
            """{"keyboardHeightMode": "LIFT", "keyboardLiftLevel": 4}""",
            AppSettings()
        ).getOrThrow()
        assertEquals(32, legacyBackupImported.keyboardBottomLiftDp)
    }

    @Test
    fun `InlineAutofillController scales request specs by CandidateFontScale and guards async inflation sessions`() {
        val fakeAdapter = object : InlineAutofillPlatformAdapter<InlineRequestPlan, List<InlineSuggestionDescriptor>> {
            override fun buildPlatformRequest(plan: InlineRequestPlan): InlineRequestPlan = plan
            override fun extractDescriptors(
                response: List<InlineSuggestionDescriptor>
            ): List<InlineSuggestionDescriptor> = response
        }

        val controller = InlineAutofillController()
        val normalPasswordInputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD

        // Below Android 11 (API 29) or TYPE_NULL -> no request
        assertNull(
            controller.createPlatformRequestWithAdapter(
                adapter = fakeAdapter,
                sdkInt = Build.VERSION_CODES.Q,
                inputType = normalPasswordInputType,
                metrics = KeyboardMetrics.resolve(),
                density = 3.0f,
                screenWidthPx = 1080
            )
        )
        assertNull(
            controller.createPlatformRequestWithAdapter(
                adapter = fakeAdapter,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                inputType = InputType.TYPE_NULL,
                metrics = KeyboardMetrics.resolve(),
                density = 3.0f,
                screenWidthPx = 1080
            )
        )

        // API 30+ chip heights follow CandidateFontScale (29dp / 33dp / 38dp * 3.0x = 87px / 99px / 114px)
        val expectedHeightsAt3x = mapOf(
            CandidateFontScale.STANDARD to 87,
            CandidateFontScale.LARGE to 99,
            CandidateFontScale.EXTRA_LARGE to 114
        )
        for ((scale, expectedPx) in expectedHeightsAt3x) {
            val plan = controller.createPlatformRequestWithAdapter(
                adapter = fakeAdapter,
                sdkInt = Build.VERSION_CODES.R,
                inputType = normalPasswordInputType,
                metrics = KeyboardMetrics.resolve(candidateFontScale = scale),
                density = 3.0f,
                screenWidthPx = 1080,
                isDarkTheme = true
            )
            assertNotNull(plan)
            assertEquals(InlineAutofillController.DEFAULT_MAX_SUGGESTIONS, plan!!.maxSuggestionCount)
            assertEquals(expectedPx, plan.regularChipSpecs.first().heightPx)
            assertEquals(expectedPx, plan.regularChipSpecs.first().minWidthPx)
            assertEquals(778, plan.regularChipSpecs.first().maxWidthPx) // round(1080 * 0.72)
            assertEquals(expectedPx, plan.tooltipSpec.heightPx)
            val wire = plan.styleSpec.toWireMetadataMap()
            assertEquals(
                listOf(JetpackInlineStyleSpec.INLINE_UI_VERSION_V1),
                wire[JetpackInlineStyleSpec.KEY_INLINE_UI_VERSIONS]
            )
        }

        // Out-of-order async inflation + pinned action separation + stale session rejection
        controller.onStartInputSession(sdkInt = Build.VERSION_CODES.R, inputType = normalPasswordInputType)
        assertTrue(controller.state.value.isEligibleEditor)

        val d0 = InlineSuggestionDescriptor(
            index = 0,
            kind = InlineSuggestionKind.SUGGESTION,
            source = InlineSuggestionSource.AUTOFILL,
            isPinned = false,
            autofillHints = listOf("username")
        )
        val d1 = InlineSuggestionDescriptor(
            index = 1,
            kind = InlineSuggestionKind.SUGGESTION,
            source = InlineSuggestionSource.AUTOFILL,
            isPinned = false,
            autofillHints = listOf("password")
        )
        val d2Pinned = InlineSuggestionDescriptor(
            index = 2,
            kind = InlineSuggestionKind.ACTION,
            source = InlineSuggestionSource.AUTOFILL,
            isPinned = true
        )

        val session1 = controller.beginResponseInflation(listOf(d0, d1, d2Pinned))
        assertTrue(controller.state.value.hasPendingInflation)
        assertFalse(controller.state.value.hasVisibleSuggestions)

        // Inflate out-of-order: 2 -> 1 -> 0
        assertTrue(controller.onSuggestionInflated(session1, d2Pinned, widthPx = 99, heightPx = 87))
        assertTrue(controller.state.value.hasPendingInflation)
        assertEquals(1, controller.state.value.pinnedActionChips.size)

        assertTrue(controller.onSuggestionInflated(session1, d1, widthPx = 320, heightPx = 87))
        assertTrue(controller.onSuggestionInflated(session1, d0, widthPx = 280, heightPx = 87))
        assertFalse(controller.state.value.hasPendingInflation)
        assertEquals(listOf(0, 1), controller.state.value.regularChips.map { it.descriptor.index })
        assertEquals(listOf(2), controller.state.value.pinnedActionChips.map { it.descriptor.index })

        // Active preedit hides autofill strip; empty preedit shows it until dismissed
        assertFalse(controller.shouldShowInlineStrip(isComposing = true))
        assertTrue(controller.shouldShowInlineStrip(isComposing = false))
        controller.dismissCurrentSuggestions()
        assertFalse(controller.shouldShowInlineStrip(isComposing = false))

        // Finishing input invalidates session1 and rejects late callbacks
        controller.onFinishInputSession()
        assertFalse(controller.state.value.hasVisibleSuggestions)
        assertFalse(controller.onSuggestionInflated(session1, d0, widthPx = 280, heightPx = 87))
        assertEquals(0, controller.state.value.totalChipCount)
    }

    @Test
    fun `Cross-device screenWidthDp scaling anchors Xiaomi 15 at 375dp, scales Redmi K70 at 432dp, and caps tablets`() {
        val mi15 = KeyboardMetrics.resolve(
            screenWidthDp = 375,
            systemFontScale = 1.0f
        )
        assertEquals(1.0f, mi15.widthScale, 0.0001f)
        assertEquals(227.dp, mi15.keyAreaHeight)
        assertEquals(36.dp, mi15.liftHeight)
        assertEquals(305.dp, mi15.frameHeight)
        assertEquals(15.5f, mi15.candidateFontSizeSp, 0.001f)
        assertEquals(13.5f, mi15.preeditFontSizeSp, 0.001f)

        val mi15Baseline = KeyboardMetrics.resolve(
            level = 0,
            bottomLiftDp = 0,
            screenWidthDp = 375,
            systemFontScale = 1.0f
        )
        assertEquals(210.dp, mi15Baseline.keyAreaHeight)
        assertEquals(252.dp, mi15Baseline.frameHeight)

        val k70 = KeyboardMetrics.resolve(
            screenWidthDp = 432,
            systemFontScale = 1.18f,
            showNumberRow = true
        )
        assertEquals(432f / 375f, k70.widthScale, 0.0001f)
        assertTrue("Redmi K70 5-row key area should scale above fixed 252dp", k70.keyAreaHeight > 252.dp)
        assertTrue("Redmi K70 candidate font should reflect widthScale * dampedSysFont", k70.candidateFontSizeSp > 19.0f)
        assertTrue("Preedit capsule always fits inside 28dp overhang", k70.preeditCapsuleHeight <= 26.dp)
        assertEquals(
            k70.fixedChromeDp.dp + k70.keyAreaHeight + k70.liftHeight,
            k70.frameHeight
        )

        val tablet = KeyboardMetrics.resolve(
            screenWidthDp = 720,
            systemFontScale = 1.30f
        )
        assertEquals(KeyboardMetrics.TABLET_MAX_WIDTH_SCALE, tablet.widthScale, 0.0001f)
        assertEquals(
            tablet.fixedChromeDp.dp + tablet.keyAreaHeight + tablet.liftHeight,
            tablet.frameHeight
        )
    }

    @Test
    fun `ToolPanelAdjustHelper formats delta-only compact subtitles across all 90 combinations without truncation`() {
        assertTrue(
            com.typefree.ime.ime.ToolPanelAdjustHelper.isAllDefault(
                KeyboardMetrics.DEFAULT_LEVEL,
                KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                CandidateFontScale.STANDARD
            )
        )
        assertFalse(
            com.typefree.ime.ime.ToolPanelAdjustHelper.isAllDefault(
                0,
                0,
                CandidateFontScale.STANDARD
            )
        )
        assertEquals(
            "默认",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                1,
                36,
                CandidateFontScale.STANDARD,
                com.typefree.ime.i18n.AppLang.ZH_CN
            )
        )
        assertEquals(
            "无垫高",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                1,
                0,
                CandidateFontScale.STANDARD,
                com.typefree.ime.i18n.AppLang.ZH_CN
            )
        )
        assertEquals(
            "No Lift",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                1,
                0,
                CandidateFontScale.STANDARD,
                com.typefree.ime.i18n.AppLang.EN
            )
        )
        assertEquals(
            "垫高 56dp",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                1,
                56,
                CandidateFontScale.STANDARD,
                com.typefree.ime.i18n.AppLang.ZH_CN
            )
        )
        assertEquals(
            "舒适 +24 大",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                2,
                24,
                CandidateFontScale.LARGE,
                com.typefree.ime.i18n.AppLang.ZH_CN
            )
        )
        assertEquals(
            "标准 0dp 大",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                0,
                0,
                CandidateFontScale.LARGE,
                com.typefree.ime.i18n.AppLang.ZH_CN
            )
        )
        for (lvl in KeyboardMetrics.ALL_LEVELS) {
            for (lift in com.typefree.ime.ime.ToolPanelAdjustHelper.LIFT_PRESET_DPS) {
                for (scale in CandidateFontScale.entries) {
                    val sub = com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                        lvl,
                        lift,
                        scale,
                        com.typefree.ime.i18n.AppLang.ZH_CN
                    )
                    assertTrue("Subtitle '$sub' must stay compact (<= 9 chars)", sub.length <= 9)
                }
            }
        }
    }

    @Test
    fun `resolveDecorOverlapBottomInset preserves OriginOS_MagicOS overlap and removes Samsung One UI double padding`() {
        // 1. vivo OriginOS 7 / MagicOS 11: ComposeView extends to decorView bottom (reserved == 0),
        //    so the full 126px (~48dp) earth/switcher bar inset MUST be preserved.
        val originOs = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 126,
            decorHeightPx = 2400,
            inputBottomInWindowPx = 2400,
            inputHeightPx = 880,
            inputLaidOut = true,
            decorBottomOnScreenPx = 2400,
            screenBottomPx = 2400
        )
        assertEquals(0, originOs.reservedBelowInputPx)
        assertEquals(0, originOs.inWindowReservedPx)
        assertEquals(126, originOs.effectiveBottomInsetPx)
        assertEquals(0, KeyboardMetrics.resolveNavBarBackdropHeightPx(originOs, isFullScreenPeekCapturing = false))
        assertEquals(
            126,
            KeyboardMetrics.resolveEffectiveBottomInsetPx(
                composeSystemBarsBottomPx = 0,
                decorEffectiveBottomInsetPx = originOs.effectiveBottomInsetPx,
                reservedBelowInputPx = originOs.reservedBelowInputPx
            )
        )

        // 2. Samsung W25 (One UI 8 / Android 16) same-window nav bar reservation:
        //    decorView spans 2520px, while inputArea ends at 2394px (126px above bottom white nav bar).
        val samsungSameWindow = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 126,
            decorHeightPx = 2520,
            inputBottomInWindowPx = 2394,
            inputHeightPx = 880,
            inputLaidOut = true,
            decorBottomOnScreenPx = 2520,
            screenBottomPx = 2520
        )
        assertEquals(126, samsungSameWindow.reservedBelowInputPx)
        assertEquals(126, samsungSameWindow.inWindowReservedPx)
        assertEquals(0, samsungSameWindow.effectiveBottomInsetPx)
        assertEquals(126, KeyboardMetrics.resolveNavBarBackdropHeightPx(samsungSameWindow, isFullScreenPeekCapturing = false))
        assertEquals(0, KeyboardMetrics.resolveNavBarBackdropHeightPx(samsungSameWindow, isFullScreenPeekCapturing = true))
        // Even if Compose's own WindowInsets.systemBars wasn't consumed by parent, reserved 126px is deducted.
        assertEquals(
            0,
            KeyboardMetrics.resolveEffectiveBottomInsetPx(
                composeSystemBarsBottomPx = 126,
                decorEffectiveBottomInsetPx = samsungSameWindow.effectiveBottomInsetPx,
                reservedBelowInputPx = samsungSameWindow.reservedBelowInputPx
            )
        )

        // 3. Whole SoftInputWindow shifted above system nav bar (decorBottomOnScreen = 2394 < screenBottom = 2520)
        val samsungWholeWindowShift = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 126,
            decorHeightPx = 880,
            inputBottomInWindowPx = 880,
            inputHeightPx = 880,
            inputLaidOut = true,
            decorBottomOnScreenPx = 2394,
            screenBottomPx = 2520
        )
        assertEquals(126, samsungWholeWindowShift.reservedBelowInputPx)
        assertEquals(0, samsungWholeWindowShift.effectiveBottomInsetPx)

        // 4. Partial reservation (e.g. 42px gesture bar reserved, 110px switcher bar overlaid -> exact 68px delta)
        val partialOverlap = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 110,
            decorHeightPx = 2400,
            inputBottomInWindowPx = 2358,
            inputHeightPx = 820,
            inputLaidOut = true,
            decorBottomOnScreenPx = 2400,
            screenBottomPx = 2400
        )
        assertEquals(42, partialOverlap.reservedBelowInputPx)
        assertEquals(68, partialOverlap.effectiveBottomInsetPx)

        // 5. Unsynced WRAP_CONTENT mWindowTop == 0 before WindowManager positions IME window:
        //    must NOT falsely subtract 1520px and wipe out OriginOS 7 protection.
        val unsyncedWrapContent = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 126,
            decorHeightPx = 880,
            inputBottomInWindowPx = 880,
            inputHeightPx = 880,
            inputLaidOut = true,
            decorBottomOnScreenPx = 880,
            screenBottomPx = 2400
        )
        assertEquals(0, unsyncedWrapContent.reservedBelowInputPx)
        assertEquals(126, unsyncedWrapContent.effectiveBottomInsetPx)

        // 6. Pre-layout first frame holds previous effective inset clamped to raw (never falsely subtracts)
        val preLayoutCold = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 126,
            decorHeightPx = 2400,
            inputBottomInWindowPx = 0,
            inputHeightPx = 0,
            inputLaidOut = false,
            previousEffectiveBottomInsetPx = 0
        )
        assertFalse(preLayoutCold.inputLaidOut)
        assertEquals(0, preLayoutCold.reservedBelowInputPx)
        assertEquals(0, preLayoutCold.effectiveBottomInsetPx)

        val preLayoutWarm = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 126,
            decorHeightPx = 2400,
            inputBottomInWindowPx = 0,
            inputHeightPx = 0,
            inputLaidOut = false,
            previousEffectiveBottomInsetPx = 110
        )
        assertEquals(110, preLayoutWarm.effectiveBottomInsetPx)

        // 7. Dynamic shrink / landscape / hidden nav bar drops cleanly back to 0 (no monotonic latch)
        val hiddenNavBar = KeyboardMetrics.resolveDecorOverlapBottomInset(
            rawDecorBottomInsetPx = 0,
            decorHeightPx = 1080,
            inputBottomInWindowPx = 1080,
            inputHeightPx = 520,
            inputLaidOut = true,
            previousEffectiveBottomInsetPx = 126
        )
        assertEquals(0, hiddenNavBar.effectiveBottomInsetPx)
        assertEquals(0, hiddenNavBar.reservedBelowInputPx)
    }

    @Test
    fun `Bitwarden inline autofill preserves remote chip width, guards request session, and clipboard bottom symbols roundtrip`() {
        val controller = InlineAutofillController()
        val pwdType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        controller.onStartInputSession(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, pwdType)
        val desc = InlineSuggestionDescriptor(index = 0, kind = InlineSuggestionKind.SUGGESTION)
        val sid = controller.beginResponseInflation(listOf(desc))
        assertTrue(controller.onSuggestionInflated(sid, desc, widthPx = 412, heightPx = 87))
        assertEquals(412, controller.state.value.regularChips.single().widthPx)

        // Subsequent ensureRequestSession must NOT wipe already-inflated or pending suggestions!
        val keptSid = controller.ensureRequestSession(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, pwdType)
        assertEquals(sid, keptSid)
        assertTrue(controller.state.value.hasVisibleSuggestions)
        assertEquals(412, controller.state.value.regularChips.single().widthPx)

        // Verify TopBar InlineChipAndroidView binds targetWidthPx (never unconditionally clobbering with WRAP_CONTENT)
        val topBarFile = listOf(
            java.io.File("src/main/java/com/typefree/ime/ime/chrome/TypeFreeTopBar.kt"),
            java.io.File("app/src/main/java/com/typefree/ime/ime/chrome/TypeFreeTopBar.kt")
        ).first { it.exists() }
        val topBarSrc = topBarFile.readText()
        assertTrue(
            "InlineChipAndroidView must preserve remote rendered targetWidthPx",
            topBarSrc.contains("targetWidthPx: Int") &&
                topBarSrc.contains("inlineView.layoutParams?.width")
        )

        // ClipboardBottomSymbols default 18 items + custom editable roundtrip (including newline)
        assertEquals(18, com.typefree.ime.data.ClipboardBottomSymbols.DEFAULT_SYMBOLS.size)
        val edited = com.typefree.ime.data.ClipboardBottomSymbols.fromEditableText("， 。 -> \\n @ #")
        assertEquals(listOf("，", "。", "->", "\n", "@", "#"), edited)
        assertEquals("↵", com.typefree.ime.data.ClipboardBottomSymbols.displayLabel("\n"))
        assertEquals("， 。 -> \\n @ #", com.typefree.ime.data.ClipboardBottomSymbols.toEditableText(edited))
        val settingsWithCustom = AppSettings(clipboardBottomSymbols = edited)
        assertEquals(edited, settingsWithCustom.resolvedClipboardBottomSymbols())
        assertEquals(
            com.typefree.ime.data.ClipboardBottomSymbols.DEFAULT_SYMBOLS,
            AppSettings(clipboardBottomSymbols = null).resolvedClipboardBottomSymbols()
        )
    }

    @Test
    fun `computeInlineChipClipBounds handles full visibility, edge clipping, offscreen hide, and unmeasured guards`() {
        // 1. Unmeasured / invalid dimensions -> null (clear clip)
        assertNull(computeInlineChipClipBounds(scrollX = 0, viewportWidth = 0, childLeft = 0, childWidth = 120, childHeight = 40))
        assertNull(computeInlineChipClipBounds(scrollX = 0, viewportWidth = 300, childLeft = 0, childWidth = 0, childHeight = 40))
        assertNull(computeInlineChipClipBounds(scrollX = 0, viewportWidth = 300, childLeft = 0, childWidth = 120, childHeight = 0))

        // 2. Completely inside viewport -> null (no clipping needed)
        assertNull(computeInlineChipClipBounds(scrollX = 0, viewportWidth = 300, childLeft = 0, childWidth = 120, childHeight = 40))
        assertNull(computeInlineChipClipBounds(scrollX = 0, viewportWidth = 300, childLeft = 180, childWidth = 120, childHeight = 40))
        assertNull(computeInlineChipClipBounds(scrollX = 50, viewportWidth = 300, childLeft = 80, childWidth = 100, childHeight = 40))
        assertNull(computeInlineChipClipRect(scrollX = 50, viewportWidth = 300, childLeft = 80, childWidth = 100, childHeight = 40))

        // 3. Left edge partially clipped
        assertEquals(
            InlineClipBounds(left = 30, top = 0, right = 100, bottom = 40),
            computeInlineChipClipBounds(scrollX = 50, viewportWidth = 300, childLeft = 20, childWidth = 100, childHeight = 40)
        )

        // 4. Right edge partially clipped
        assertEquals(
            InlineClipBounds(left = 0, top = 0, right = 40, bottom = 40),
            computeInlineChipClipBounds(scrollX = 0, viewportWidth = 300, childLeft = 260, childWidth = 100, childHeight = 40)
        )

        // 5. Both left & right edges clipped (chip wider than viewport)
        assertEquals(
            InlineClipBounds(left = 30, top = 0, right = 110, bottom = 40),
            computeInlineChipClipBounds(scrollX = 50, viewportWidth = 80, childLeft = 20, childWidth = 200, childHeight = 40)
        )

        // 6. Completely scrolled out to the left (touching boundary & past boundary) -> empty (0,0,0,0)
        assertEquals(
            InlineClipBounds(0, 0, 0, 0),
            computeInlineChipClipBounds(scrollX = 120, viewportWidth = 300, childLeft = 20, childWidth = 100, childHeight = 40)
        )
        assertEquals(
            InlineClipBounds(0, 0, 0, 0),
            computeInlineChipClipBounds(scrollX = 200, viewportWidth = 300, childLeft = 20, childWidth = 100, childHeight = 40)
        )

        // 7. Completely scrolled out to the right (touching boundary & past boundary) -> empty (0,0,0,0)
        assertEquals(
            InlineClipBounds(0, 0, 0, 0),
            computeInlineChipClipBounds(scrollX = 0, viewportWidth = 300, childLeft = 300, childWidth = 100, childHeight = 40)
        )
        assertEquals(
            InlineClipBounds(0, 0, 0, 0),
            computeInlineChipClipBounds(scrollX = 0, viewportWidth = 300, childLeft = 360, childWidth = 100, childHeight = 40)
        )
        assertNotNull(
            computeInlineChipClipRect(scrollX = 0, viewportWidth = 300, childLeft = 360, childWidth = 100, childHeight = 40)
        )
    }

    @Test
    fun `shouldPinInlineChip routes unpinned Bitwarden vault action and oversized pinned banners into regularChips`() {
        // 1. Unpinned ACTION chip (e.g. Bitwarden "My Vault" ~200dp wide, isPinned = false) -> regularChips
        val unpinnedVaultDesc = InlineSuggestionDescriptor(
            index = 2,
            kind = InlineSuggestionKind.ACTION,
            source = InlineSuggestionSource.AUTOFILL,
            isPinned = false
        )
        assertFalse(
            shouldPinInlineChip(InflatedInlineChip(descriptor = unpinnedVaultDesc, widthPx = 600, heightPx = 87))
        )

        // 2. Oversized mis-pinned banner (isPinned = true, widthPx = 600 > 87 * 2.2 = 191) -> downgraded to regularChips
        val widePinnedDesc = InlineSuggestionDescriptor(
            index = 3,
            kind = InlineSuggestionKind.ACTION,
            source = InlineSuggestionSource.AUTOFILL,
            isPinned = true
        )
        assertFalse(
            shouldPinInlineChip(InflatedInlineChip(descriptor = widePinnedDesc, widthPx = 600, heightPx = 87))
        )

        // 3. Compact pinned icon (isPinned = true, widthPx = 99 <= 191) -> pinnedActionChips
        val compactPinnedDesc = InlineSuggestionDescriptor(
            index = 4,
            kind = InlineSuggestionKind.ACTION,
            source = InlineSuggestionSource.AUTOFILL,
            isPinned = true
        )
        assertTrue(
            shouldPinInlineChip(InflatedInlineChip(descriptor = compactPinnedDesc, widthPx = 99, heightPx = 87))
        )

        // 4. End-to-end controller partitioning: 2 accounts + unpinned wide Bitwarden Vault + wide mis-pinned + compact pinned icon
        val controller = InlineAutofillController()
        val pwdType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        controller.onStartInputSession(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, pwdType)
        val acct0 = InlineSuggestionDescriptor(index = 0, kind = InlineSuggestionKind.SUGGESTION, isPinned = false)
        val acct1 = InlineSuggestionDescriptor(index = 1, kind = InlineSuggestionKind.SUGGESTION, isPinned = false)
        val sid = controller.beginResponseInflation(listOf(acct0, acct1, unpinnedVaultDesc, widePinnedDesc, compactPinnedDesc))

        assertTrue(controller.onSuggestionInflated(sid, acct0, widthPx = 380, heightPx = 87))
        assertTrue(controller.onSuggestionInflated(sid, acct1, widthPx = 410, heightPx = 87))
        assertTrue(controller.onSuggestionInflated(sid, unpinnedVaultDesc, widthPx = 600, heightPx = 87))
        assertTrue(controller.onSuggestionInflated(sid, widePinnedDesc, widthPx = 600, heightPx = 87))
        assertTrue(controller.onSuggestionInflated(sid, compactPinnedDesc, widthPx = 99, heightPx = 87))

        assertEquals(listOf(0, 1, 2, 3), controller.state.value.regularChips.map { it.descriptor.index })
        assertEquals(listOf(4), controller.state.value.pinnedActionChips.map { it.descriptor.index })

        // 5. No-match site (only Bitwarden unpinned vault action): enters regularChips so it sits left-aligned cleanly
        val sid2 = controller.beginResponseInflation(listOf(unpinnedVaultDesc))
        assertTrue(controller.onSuggestionInflated(sid2, unpinnedVaultDesc, widthPx = 600, heightPx = 87))
        assertEquals(listOf(2), controller.state.value.regularChips.map { it.descriptor.index })
        assertTrue(controller.state.value.pinnedActionChips.isEmpty())
    }

    @Test
    fun `inline resize continuous heightScale clamping, legacy fallback, Gson missing-field guard, and backup round-trip`() {
        // 1. Boundary clamping & 0.01f quantization + non-finite fallback
        assertEquals(0.85f, KeyboardMetrics.clampHeightScale(0.40f), 0.0001f)
        assertEquals(1.25f, KeyboardMetrics.clampHeightScale(1.90f), 0.0001f)
        assertEquals(1.03f, KeyboardMetrics.clampHeightScale(1.034f), 0.0001f)
        assertEquals(KeyboardMetrics.DEFAULT_HEIGHT_SCALE, KeyboardMetrics.clampHeightScale(Float.NaN), 0.0001f)
        assertEquals(KeyboardMetrics.DEFAULT_HEIGHT_SCALE, KeyboardMetrics.clampHeightScale(Float.POSITIVE_INFINITY), 0.0001f)

        // 2. Legacy fallback when keyboardHeightScale < 0f
        for (lvl in KeyboardMetrics.ALL_LEVELS) {
            val legacy = AppSettings(keyboardHeightLevel = lvl, keyboardHeightScale = -1f)
            assertEquals(KeyboardMetrics.scaleForLevel(lvl), legacy.resolvedHeightScale(), 0.0001f)
        }
        val explicit = AppSettings(keyboardHeightLevel = 0, keyboardHeightScale = 1.19f)
        assertEquals(1.19f, explicit.resolvedHeightScale(), 0.0001f)
        assertEquals(1.19f, KeyboardMetrics.fromSettings(explicit).scale, 0.0001f)

        // 3. Gson missing-field guard: legacy JSON without `keyboardHeightScale` MUST hydrate to -1f (never 0f)
        val publicStore = InMemoryKeyValueStore()
        val secretStore = InMemoryKeyValueStore()
        val cipher = JvmAesGcmCipher()
        publicStore.putBoolean(AppRepository.KEY_MIGRATED_V340_COMPACT_4ROW_AND_LIFT, true)
        publicStore.putString(
            AppRepository.KEY_SETTINGS,
            """{"keyboardHeightLevel": 2, "keyboardBottomLiftDp": 60}"""
        )
        val repo = AppRepository(
            appContext = null,
            publicStore = publicStore,
            secretVault = SecretVault(secretStore, cipher)
        )
        val hydrated = repo.settings.value
        assertEquals(-1f, hydrated.keyboardHeightScale, 0.0001f)
        assertEquals(1.14f, hydrated.resolvedHeightScale(), 0.0001f)
        assertEquals(60, hydrated.resolvedBottomLiftDp())

        // Persist continuous scale + 64dp lift and reload
        repo.updateSettings {
            it.copy(
                keyboardHeightScale = 1.21f,
                keyboardHeightLevel = KeyboardMetrics.nearestLevelForScale(1.21f),
                keyboardBottomLiftDp = 64
            )
        }
        val reloaded = AppRepository(
            appContext = null,
            publicStore = publicStore,
            secretVault = SecretVault(secretStore, cipher)
        ).settings.value
        assertEquals(1.21f, reloaded.keyboardHeightScale, 0.0001f)
        assertEquals(64, reloaded.keyboardBottomLiftDp)

        // 4. ApiConfigBackupHelper round-trip & legacy backup import resetting keyboardHeightScale to -1f
        val exported = ApiConfigBackupHelper.exportSettingsJson(reloaded, includeSecrets = false)
        val imported = ApiConfigBackupHelper.parseAndMergeConfigJson(exported, AppSettings()).getOrThrow()
        assertEquals(1.21f, imported.keyboardHeightScale, 0.0001f)
        assertEquals(64, imported.keyboardBottomLiftDp)

        val legacyBackup = ApiConfigBackupHelper.parseAndMergeConfigJson(
            """{"keyboardHeightLevel": -1}""",
            reloaded
        ).getOrThrow()
        assertEquals(-1, legacyBackup.keyboardHeightLevel)
        assertEquals(-1f, legacyBackup.keyboardHeightScale, 0.0001f)
        assertEquals(0.94f, legacyBackup.resolvedHeightScale(), 0.0001f)
    }

    @Test
    fun `inline resize verticalCellPad and keyFontScale interpolate smoothly while chrome, subFontScale, and landscape stay locked`() {
        val mMin = KeyboardMetrics.resolve(
            heightScaleOverride = 0.85f,
            bottomLiftDp = 36,
            isLandscape = false,
            showNumberRow = false,
            candidateFontScale = CandidateFontScale.STANDARD
        )
        val mStd = KeyboardMetrics.resolve(
            heightScaleOverride = 1.00f,
            bottomLiftDp = 36,
            isLandscape = false,
            showNumberRow = false,
            candidateFontScale = CandidateFontScale.STANDARD
        )
        val mDef = KeyboardMetrics.resolve(
            heightScaleOverride = 1.08f,
            bottomLiftDp = 36,
            isLandscape = false,
            showNumberRow = false,
            candidateFontScale = CandidateFontScale.STANDARD
        )
        val mMax = KeyboardMetrics.resolve(
            heightScaleOverride = 1.25f,
            bottomLiftDp = 36,
            isLandscape = false,
            showNumberRow = false,
            candidateFontScale = CandidateFontScale.STANDARD
        )

        // 1. keyRowVerticalPad smoothly interpolates 3.0dp .. 4.2dp (~3.3dp at 1.00f)
        assertEquals(3.0f, mMin.keyRowVerticalPad.value, 0.01f)
        assertTrue(mStd.keyRowVerticalPad.value in 3.2f..3.4f)
        assertTrue(mDef.keyRowVerticalPad.value > mStd.keyRowVerticalPad.value)
        assertEquals(4.2f, mMax.keyRowVerticalPad.value, 0.01f)

        // 2. keyFontScale half-amplitude continuous curve (0.93f .. 1.12f)
        assertEquals(0.93f, mMin.keyFontScale, 0.005f)
        assertEquals(1.00f, mStd.keyFontScale, 0.001f)
        assertEquals(1.04f, mDef.keyFontScale, 0.001f)
        assertEquals(1.12f, mMax.keyFontScale, 0.005f)

        // 3. Locked invariants across height drags: topBarHeight, fixedChromeDp, candidateFontSizeSp,
        //    topBarActionButtonSize, subFontScale, liftHeight, and elementScale <= 1.0f
        for (m in listOf(mMin, mStd, mDef, mMax)) {
            assertEquals(34.dp, m.topBarHeight)
            assertEquals(42, m.fixedChromeDp)
            assertEquals(15.5f, m.candidateFontSizeSp, 0.001f)
            assertEquals(28.dp, m.topBarActionButtonSize)
            assertEquals(1.00f, m.subFontScale, 0.0001f)
            assertEquals(36.dp, m.liftHeight)
            assertTrue(m.elementScale <= 1.0f)
        }
        assertEquals(0.85f, mMin.elementScale, 0.0001f)
        assertEquals(1.00f, mMax.elementScale, 0.0001f)

        // 4. Bottom-edge lift drag (0..64dp) ONLY translates liftHeight & frameHeight; key area, row pad, font, topBar stay 100% unchanged
        val lift0 = KeyboardMetrics.resolve(heightScaleOverride = 1.08f, bottomLiftDp = 0)
        val lift64 = KeyboardMetrics.resolve(heightScaleOverride = 1.08f, bottomLiftDp = 64)
        assertEquals(lift0.keyAreaHeight, lift64.keyAreaHeight)
        assertEquals(lift0.keyRowVerticalPad, lift64.keyRowVerticalPad)
        assertEquals(lift0.keyFontScale, lift64.keyFontScale, 0.0001f)
        assertEquals(lift0.subFontScale, lift64.subFontScale, 0.0001f)
        assertEquals(lift0.topBarHeight, lift64.topBarHeight)
        assertEquals(0.dp, lift0.liftHeight)
        assertEquals(64.dp, lift64.liftHeight)
        assertEquals(64.dp, lift64.frameHeight - lift0.frameHeight)

        // 5. Compact landscape immunity: ignores continuous heightScaleOverride and bottomLiftDp
        val compactLand = KeyboardMetrics.resolve(
            heightScaleOverride = 1.25f,
            bottomLiftDp = 64,
            isLandscape = true,
            screenHeightDp = 412
        )
        assertEquals(0.88f * 0.80f, compactLand.scale, 0.0001f)
        assertEquals(0.dp, compactLand.liftHeight)
        assertEquals(KeyboardMetrics.KEY_FONT_SCALE_LANDSCAPE, compactLand.keyFontScale, 0.0001f)
        assertEquals(3.0.dp, compactLand.keyRowVerticalPad)
    }

    @Test
    fun `inline resize stage height screen cap, unified contentTopInsets, drag math, subtitle, and reset default`() {
        // 1. Fixed stage height capped strictly <= (screenHeightDp * 0.56f).roundToInt()
        val shortScreenStage = KeyboardMetrics.maxInlineResizeStageHeightDp(
            isLandscape = false,
            showNumberRow = true,
            candidateFontScale = CandidateFontScale.EXTRA_LARGE,
            screenWidthDp = 375,
            screenHeightDp = 640
        )
        assertTrue(
            "Stage height $shortScreenStage must be <= 56% of 640dp (358dp)",
            shortScreenStage <= (640 * 0.56f).toInt() + 1
        )
        assertEquals(358, shortScreenStage)

        val tallScreenStage = KeyboardMetrics.maxInlineResizeStageHeightDp(
            isLandscape = false,
            showNumberRow = false,
            candidateFontScale = CandidateFontScale.STANDARD,
            screenWidthDp = 375,
            screenHeightDp = 900
        )
        // 42 chrome + round(210 * 1.25 = 263) + 64 lift + 48 headroom = 417dp <= 504dp (56% of 900)
        assertEquals(417, tallScreenStage)

        // 2. Unified contentTopInsets (no double-counting of 28dp overhang)
        val contentTop = KeyboardMetrics.computeInlineResizeContentTopInset(
            baseContentTopInsets = 1100,
            stageHeightPx = 1215,
            entryFrameHeightPx = 915,
            decorHeight = 2400
        )
        assertEquals(1400, contentTop) // 1100 + (1215 - 915)

        // 3. InlineResizeMath 1:1 drag math & detent haptics
        val draggedUpScale = com.typefree.ime.ime.InlineResizeMath.computeDraggedHeightScale(
            startScale = 1.00f,
            totalDeltaYPx = -63f, // -21dp at 3x -> +0.10 scale on 210dp base
            density = 3f,
            effectiveBaseKeyAreaDp = 210f
        )
        assertEquals(1.10f, draggedUpScale, 0.0001f)
        val draggedUpLift = com.typefree.ime.ime.InlineResizeMath.computeDraggedBottomLiftDp(
            startLiftDp = 36,
            totalDeltaYPx = -60f, // -20dp at 3x -> +20dp lift = 56dp
            density = 3f
        )
        assertEquals(56, draggedUpLift)
        assertEquals(36, KeyboardMetrics.MAX_SIDE_MARGIN_DP)
        val draggedLeftInward = com.typefree.ime.ime.InlineResizeMath.computeDraggedSideMarginDp(
            startMarginDp = 8,
            totalDeltaXPx = 36f, // +12dp at 3x, left handle dragged inward
            density = 3f,
            fromLeftHandle = true
        )
        assertEquals(20, draggedLeftInward)
        val draggedRightInward = com.typefree.ime.ime.InlineResizeMath.computeDraggedSideMarginDp(
            startMarginDp = 8,
            totalDeltaXPx = -36f, // right handle dragged inward
            density = 3f,
            fromLeftHandle = false
        )
        assertEquals(20, draggedRightInward)
        assertEquals(
            36,
            com.typefree.ime.ime.InlineResizeMath.computeDraggedSideMarginDp(
                startMarginDp = 30,
                totalDeltaXPx = 90f,
                density = 3f,
                fromLeftHandle = true
            )
        )
        assertEquals(
            0,
            com.typefree.ime.ime.InlineResizeMath.computeDraggedSideMarginDp(
                startMarginDp = 4,
                totalDeltaXPx = -30f,
                density = 3f,
                fromLeftHandle = true
            )
        )
        assertEquals(
            "键区 104% · 垫高 0dp · 边距 16dp",
            com.typefree.ime.ime.InlineResizeMath.formatLiveReadout(
                heightScale = 1.04f,
                bottomLiftDp = 0,
                sideMarginDp = 16,
                lang = com.typefree.ime.i18n.AppLang.ZH_CN
            )
        )

        // Detent haptic triggers when crossing default 1.08f / 36dp or hitting bounds
        assertTrue(com.typefree.ime.ime.InlineResizeMath.shouldTriggerDetentHaptic(1.07f, 1.08f, 36, 36))
        assertTrue(com.typefree.ime.ime.InlineResizeMath.shouldTriggerDetentHaptic(0.86f, 0.85f, 36, 36))
        assertTrue(com.typefree.ime.ime.InlineResizeMath.shouldTriggerDetentHaptic(1.24f, 1.25f, 36, 36))
        assertTrue(com.typefree.ime.ime.InlineResizeMath.shouldTriggerDetentHaptic(1.08f, 1.08f, 35, 36))
        assertTrue(com.typefree.ime.ime.InlineResizeMath.shouldTriggerDetentHaptic(1.08f, 1.08f, 1, 0))
        assertTrue(com.typefree.ime.ime.InlineResizeMath.shouldTriggerDetentHaptic(1.08f, 1.08f, 63, 64))
        assertFalse(com.typefree.ime.ime.InlineResizeMath.shouldTriggerDetentHaptic(1.02f, 1.03f, 20, 21))

        // 4. ToolPanelAdjustHelper continuous percentage subtitle & reset default (108% + 36dp)
        assertEquals(
            "103%",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                heightLevel = 0,
                bottomLiftDp = 36,
                fontScale = CandidateFontScale.STANDARD,
                lang = com.typefree.ime.i18n.AppLang.ZH_CN,
                heightScale = 1.03f
            )
        )
        assertTrue(
            com.typefree.ime.ime.ToolPanelAdjustHelper.isAllDefault(
                heightLevel = 1,
                bottomLiftDp = 36,
                fontScale = CandidateFontScale.STANDARD,
                heightScale = 1.08f
            )
        )
        val reset = com.typefree.ime.ui.screens.KeyboardStudioV391Helper.resetKeyboardSizeAdjustments(
            AppSettings(keyboardHeightScale = 1.22f, keyboardHeightLevel = 2, keyboardBottomLiftDp = 64)
        )
        assertEquals(-1f, reset.keyboardHeightScale, 0.0001f)
        assertEquals(1.08f, reset.resolvedHeightScale(), 0.0001f)
        assertEquals(36, reset.resolvedBottomLiftDp())
        assertEquals(KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP, reset.keyboardSideMarginDp)
    }

    @Test
    fun `keyboard side margin defaults, clamps, persists, hydrates, and round-trips through backup`() {
        val defaults = AppSettings()
        assertEquals(KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP, defaults.keyboardSideMarginDp)
        assertEquals(0, defaults.resolvedSideMarginDp())
        assertEquals(0.dp, KeyboardMetrics.fromSettings(defaults).sideMargin)

        assertEquals(0, AppSettings(keyboardSideMarginDp = -8).resolvedSideMarginDp())
        assertEquals(
            KeyboardMetrics.MAX_SIDE_MARGIN_DP,
            AppSettings(keyboardSideMarginDp = 99).resolvedSideMarginDp()
        )
        assertEquals(
            12.dp,
            KeyboardMetrics.fromSettings(AppSettings(keyboardSideMarginDp = 12)).sideMargin
        )
        assertEquals(
            305.dp,
            KeyboardMetrics.fromSettings(AppSettings(keyboardSideMarginDp = 12)).frameHeight
        )

        val publicStore = InMemoryKeyValueStore()
        val secretStore = InMemoryKeyValueStore()
        val cipher = JvmAesGcmCipher()
        publicStore.putBoolean(AppRepository.KEY_MIGRATED_V340_COMPACT_4ROW_AND_LIFT, true)
        publicStore.putString(
            AppRepository.KEY_SETTINGS,
            """{"keyboardHeightLevel": 1, "keyboardBottomLiftDp": 36}"""
        )
        val repo = AppRepository(
            appContext = null,
            publicStore = publicStore,
            secretVault = SecretVault(secretStore, cipher)
        )
        assertEquals(0, repo.settings.value.keyboardSideMarginDp)
        assertEquals(0, repo.settings.value.resolvedSideMarginDp())

        repo.updateSettings { it.copy(keyboardSideMarginDp = 16) }
        val reloaded = AppRepository(
            appContext = null,
            publicStore = publicStore,
            secretVault = SecretVault(secretStore, cipher)
        ).settings.value
        assertEquals(16, reloaded.keyboardSideMarginDp)
        assertEquals(16.dp, KeyboardMetrics.fromSettings(reloaded).sideMargin)

        val exported = ApiConfigBackupHelper.exportSettingsJson(reloaded, includeSecrets = false)
        assertTrue(exported.contains("\"keyboardSideMarginDp\""))
        val imported = ApiConfigBackupHelper.parseAndMergeConfigJson(exported, AppSettings()).getOrThrow()
        assertEquals(16, imported.keyboardSideMarginDp)

        val legacyBackup = ApiConfigBackupHelper.parseAndMergeConfigJson(
            """{"keyboardBottomLiftDp": 48}""",
            AppSettings(keyboardSideMarginDp = 8)
        ).getOrThrow()
        assertEquals(8, legacyBackup.keyboardSideMarginDp)
        assertEquals(48, legacyBackup.keyboardBottomLiftDp)

        assertTrue(
            com.typefree.ime.ime.ToolPanelAdjustHelper.isAllDefault(
                heightLevel = KeyboardMetrics.DEFAULT_LEVEL,
                bottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                fontScale = CandidateFontScale.STANDARD,
                sideMarginDp = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
            )
        )
        assertFalse(
            com.typefree.ime.ime.ToolPanelAdjustHelper.isAllDefault(
                heightLevel = KeyboardMetrics.DEFAULT_LEVEL,
                bottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                fontScale = CandidateFontScale.STANDARD,
                sideMarginDp = 8
            )
        )
        assertEquals(
            "边距 12dp",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                heightLevel = KeyboardMetrics.DEFAULT_LEVEL,
                bottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                fontScale = CandidateFontScale.STANDARD,
                lang = com.typefree.ime.i18n.AppLang.ZH_CN,
                sideMarginDp = 12
            )
        )
        assertEquals(
            "Inset 12dp",
            com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                heightLevel = KeyboardMetrics.DEFAULT_LEVEL,
                bottomLiftDp = KeyboardMetrics.DEFAULT_BOTTOM_LIFT_DP,
                fontScale = CandidateFontScale.STANDARD,
                lang = com.typefree.ime.i18n.AppLang.EN,
                sideMarginDp = 12
            )
        )

        val fourWay = com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
            heightLevel = 2,
            bottomLiftDp = 24,
            fontScale = CandidateFontScale.LARGE,
            lang = com.typefree.ime.i18n.AppLang.ZH_CN,
            sideMarginDp = 24
        )
        assertTrue(
            "Four-way subtitle must keep the font marker, got '$fourWay'",
            fourWay.contains("大")
        )
        assertTrue(
            "Four-way subtitle must keep the side margin, got '$fourWay'",
            fourWay.contains("24")
        )

        val continuousThreeWay = com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
            heightLevel = 0,
            bottomLiftDp = 24,
            fontScale = CandidateFontScale.LARGE,
            lang = com.typefree.ime.i18n.AppLang.ZH_CN,
            heightScale = 1.03f,
            sideMarginDp = KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP
        )
        assertEquals("103% +24 大", continuousThreeWay)
        assertFalse(
            "Unchanged default margin must not appear as ·0dp, got '$continuousThreeWay'",
            continuousThreeWay.contains("0dp")
        )

        val deviceLikeSubtitle = com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
            heightLevel = 0,
            bottomLiftDp = 0,
            fontScale = CandidateFontScale.STANDARD,
            lang = com.typefree.ime.i18n.AppLang.ZH_CN,
            heightScale = 1.04f,
            sideMarginDp = 16
        )
        assertEquals("104% 0dp 16", deviceLikeSubtitle)
        assertFalse(
            "Readable subtitle must not smash tokens into '$deviceLikeSubtitle'",
            deviceLikeSubtitle.contains("1040dp")
        )

        val continuousFourWay = com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
            heightLevel = 0,
            bottomLiftDp = 64,
            fontScale = CandidateFontScale.EXTRA_LARGE,
            lang = com.typefree.ime.i18n.AppLang.ZH_CN,
            heightScale = 1.25f,
            sideMarginDp = 24
        )
        assertTrue(
            "Continuous four-way subtitle must keep the percent marker, got '$continuousFourWay'",
            continuousFourWay.contains("125%")
        )
        assertTrue(
            "Continuous four-way subtitle must keep the font marker, got '$continuousFourWay'",
            continuousFourWay.contains("超")
        )
        assertTrue(
            "Continuous four-way subtitle must keep the side margin, got '$continuousFourWay'",
            continuousFourWay.contains("24")
        )

        val continuousHeightScales = listOf(
            KeyboardMetrics.MIN_HEIGHT_SCALE,
            1.03f,
            1.04f,
            KeyboardMetrics.DEFAULT_HEIGHT_SCALE,
            KeyboardMetrics.MAX_HEIGHT_SCALE
        )
        for (lvl in KeyboardMetrics.ALL_LEVELS) {
            for (lift in com.typefree.ime.ime.ToolPanelAdjustHelper.LIFT_PRESET_DPS) {
                for (scale in CandidateFontScale.entries) {
                    for (margin in com.typefree.ime.ime.ToolPanelAdjustHelper.SIDE_MARGIN_PRESET_DPS) {
                        val sub = com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                            heightLevel = lvl,
                            bottomLiftDp = lift,
                            fontScale = scale,
                            lang = com.typefree.ime.i18n.AppLang.ZH_CN,
                            sideMarginDp = margin
                        )
                        if (margin == KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP) {
                            assertFalse(
                                "Unchanged default margin must not leak into '$sub' for level=$lvl lift=$lift font=$scale",
                                sub.contains("·0") || (sub.contains("0dp") && lift != 0)
                            )
                        }
                        for (heightScale in continuousHeightScales) {
                            val continuousSub = com.typefree.ime.ime.ToolPanelAdjustHelper.formatCompactSubtitle(
                                heightLevel = lvl,
                                bottomLiftDp = lift,
                                fontScale = scale,
                                lang = com.typefree.ime.i18n.AppLang.ZH_CN,
                                heightScale = heightScale,
                                sideMarginDp = margin
                            )
                            assertFalse(
                                "Continuous subtitle must keep readable tokens, got '$continuousSub'",
                                continuousSub.contains("1040dp") ||
                                    continuousSub.contains("1030dp") ||
                                    continuousSub.contains("1250dp")
                            )
                            if (margin == KeyboardMetrics.DEFAULT_SIDE_MARGIN_DP &&
                                abs(heightScale - KeyboardMetrics.DEFAULT_HEIGHT_SCALE) >= 0.005f
                            ) {
                                assertFalse(
                                    "Unchanged default margin must not leak into continuous '$continuousSub'",
                                    continuousSub.contains("·0") ||
                                        (continuousSub.contains("0dp") && lift != 0)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `pickActiveDragHandle selects left right top bottom, nearest corner, margin-zero edges, and ignores side hits outside the key body`() {
        val stageWidthPx = 1080f
        val keyboardTopYPx = 400f
        val liftBoundaryYPx = 960f
        val hitHalfPx = 32f
        val sideMarginPx = 36f
        val leftEdgeXPx = sideMarginPx
        val rightEdgeXPx = stageWidthPx - sideMarginPx
        val midY = (keyboardTopYPx + liftBoundaryYPx) / 2f
        fun pick(
            downX: Float,
            downY: Float,
            marginPx: Float = sideMarginPx
        ) = com.typefree.ime.ime.InlineResizeMath.pickActiveDragHandle(
            downX = downX,
            downY = downY,
            stageWidthPx = stageWidthPx,
            keyboardTopYPx = keyboardTopYPx,
            liftBoundaryYPx = liftBoundaryYPx,
            sideMarginPx = marginPx,
            hitHalfPx = hitHalfPx
        )

        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.LEFT_MARGIN,
            pick(leftEdgeXPx, midY)
        )
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.RIGHT_MARGIN,
            pick(rightEdgeXPx, midY)
        )
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.TOP_HEIGHT,
            pick(stageWidthPx / 2f, keyboardTopYPx)
        )
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.BOTTOM_LIFT,
            pick(stageWidthPx / 2f, liftBoundaryYPx)
        )

        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.LEFT_MARGIN,
            pick(leftEdgeXPx, keyboardTopYPx + 10f)
        )
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.TOP_HEIGHT,
            pick(leftEdgeXPx + 10f, keyboardTopYPx)
        )
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.RIGHT_MARGIN,
            pick(rightEdgeXPx, liftBoundaryYPx - 10f)
        )
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.BOTTOM_LIFT,
            pick(rightEdgeXPx - 10f, liftBoundaryYPx)
        )

        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.LEFT_MARGIN,
            pick(0f, midY, marginPx = 0f)
        )
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.RIGHT_MARGIN,
            pick(stageWidthPx, midY, marginPx = 0f)
        )

        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.NONE,
            pick(leftEdgeXPx, liftBoundaryYPx + hitHalfPx + 8f)
        )
        assertNull(pick(leftEdgeXPx, keyboardTopYPx - hitHalfPx - 8f))
        assertEquals(
            com.typefree.ime.ime.InlineResizeMath.ActiveDragHandle.NONE,
            pick(stageWidthPx / 2f, midY)
        )
    }
}
