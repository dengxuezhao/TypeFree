package com.typefree.ime.bubble

import com.typefree.ime.data.VoiceIntentMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleInteractionPolicyTest {

    @Test
    fun keyboardAvoidanceLiftsOrbAboveThirdPartyImeWithoutClobberingPreferredY() {
        val screenH = 2340
        val orbH = 192
        val clearance = 36

        // No IME open -> stays at preferred Y
        assertEquals(
            1600,
            BubbleInteractionPolicy.computeKeyboardAvoidanceY(
                preferredY = 1600,
                orbHeightPx = orbH,
                screenHeightPx = screenH,
                imeTopPx = 0,
                clearancePx = clearance
            )
        )

        // Third-party IME opens with top at 1420 -> lifts orb to 1420 - 192 - 36 = 1192
        assertEquals(
            1192,
            BubbleInteractionPolicy.computeKeyboardAvoidanceY(
                preferredY = 1600,
                orbHeightPx = orbH,
                screenHeightPx = screenH,
                imeTopPx = 1420,
                clearancePx = clearance
            )
        )

        // Orb already above IME (preferredY = 700) -> untouched
        assertEquals(
            700,
            BubbleInteractionPolicy.computeKeyboardAvoidanceY(
                preferredY = 700,
                orbHeightPx = orbH,
                screenHeightPx = screenH,
                imeTopPx = 1420,
                clearancePx = clearance
            )
        )
    }

    @Test
    fun holdCancelArmsOnInwardOrUpwardSlideForBothDockEdges() {
        val threshold = 168f

        // Right-docked: sliding left (-X) or up (-Y) arms cancel; sliding right (+X) does not
        assertTrue(BubbleInteractionPolicy.isHoldCancelArmed(-170f, 0f, dockLeft = false, cancelThresholdPx = threshold))
        assertTrue(BubbleInteractionPolicy.isHoldCancelArmed(0f, -170f, dockLeft = false, cancelThresholdPx = threshold))
        assertFalse(BubbleInteractionPolicy.isHoldCancelArmed(200f, 10f, dockLeft = false, cancelThresholdPx = threshold))
        assertFalse(BubbleInteractionPolicy.isHoldCancelArmed(-80f, -80f, dockLeft = false, cancelThresholdPx = threshold))

        // Left-docked: sliding right (+X) or up (-Y) arms cancel; sliding left (-X) does not
        assertTrue(BubbleInteractionPolicy.isHoldCancelArmed(175f, 0f, dockLeft = true, cancelThresholdPx = threshold))
        assertTrue(BubbleInteractionPolicy.isHoldCancelArmed(0f, -180f, dockLeft = true, cancelThresholdPx = threshold))
        assertFalse(BubbleInteractionPolicy.isHoldCancelArmed(-200f, 0f, dockLeft = true, cancelThresholdPx = threshold))
    }

    @Test
    fun bottomDismissZoneHitTestsCenteredBottomTarget() {
        assertTrue(
            BubbleInteractionPolicy.isInBottomDismissZone(
                orbCenterXPx = 540f,
                orbCenterYPx = 2120f,
                screenWidthPx = 1080,
                screenHeightPx = 2340,
                dismissRadiusPx = 220f,
                bottomMarginPx = 228f
            )
        )
        assertFalse(
            BubbleInteractionPolicy.isInBottomDismissZone(
                orbCenterXPx = 120f,
                orbCenterYPx = 1200f,
                screenWidthPx = 1080,
                screenHeightPx = 2340,
                dismissRadiusPx = 220f,
                bottomMarginPx = 228f
            )
        )
    }

    @Test
    fun effectiveBubbleIntentHonorsExplicitOverrideAndSelectionDefault() {
        assertEquals(
            VoiceIntentMode.DICTATE,
            BubbleInteractionPolicy.resolveEffectiveBubbleIntent(null, "")
        )
        assertEquals(
            VoiceIntentMode.SPEAK_TO_EDIT,
            BubbleInteractionPolicy.resolveEffectiveBubbleIntent(null, "原选中句子")
        )
        assertEquals(
            VoiceIntentMode.TRANSLATE,
            BubbleInteractionPolicy.resolveEffectiveBubbleIntent(VoiceIntentMode.TRANSLATE, "原选中句子")
        )
        assertEquals(
            VoiceIntentMode.HELP_ME_WRITE,
            BubbleInteractionPolicy.resolveEffectiveBubbleIntent(VoiceIntentMode.HELP_ME_WRITE, "")
        )
        assertEquals(
            VoiceIntentMode.DICTATE,
            BubbleInteractionPolicy.resolveEffectiveBubbleIntent(VoiceIntentMode.SPEAK_TO_EDIT, "")
        )
    }

    @Test
    fun undoRestoredTextRevertsExactSpliceOrTrailingInsertion() {
        // Exact mid-string replacement undo
        assertEquals(
            "你好，明天见",
            BubbleInteractionPolicy.computeUndoRestoredText(
                currentText = "你好，周四上午十点见",
                insertedText = "周四上午十点",
                previousFullText = "你好，明天见",
                insertStart = 3,
                insertEnd = 5
            )
        )

        // Trailing append fallback undo
        assertEquals(
            "前缀：",
            BubbleInteractionPolicy.computeUndoRestoredText(
                currentText = "前缀：刚说的内容",
                insertedText = "刚说的内容",
                previousFullText = null,
                insertStart = 0,
                insertEnd = 0
            )
        )

        // Modified elsewhere -> refuses unsafe overwrite
        assertNull(
            BubbleInteractionPolicy.computeUndoRestoredText(
                currentText = "用户又自己改了整段话",
                insertedText = "刚说的内容",
                previousFullText = "原文本",
                insertStart = 0,
                insertEnd = 3
            )
        )
    }

    @Test
    fun halfDockOffsetAndAuxFlipFollowScreenEdgeGeometry() {
        assertEquals(0f, BubbleInteractionPolicy.computeHalfDockOffsetDp(dockLeft = true, halfDocked = false), 0.01f)
        assertEquals(-BubbleInteractionPolicy.HALF_DOCK_OFFSET_DP, BubbleInteractionPolicy.computeHalfDockOffsetDp(dockLeft = true, halfDocked = true), 0.01f)
        assertEquals(BubbleInteractionPolicy.HALF_DOCK_OFFSET_DP, BubbleInteractionPolicy.computeHalfDockOffsetDp(dockLeft = false, halfDocked = true), 0.01f)

        assertTrue(BubbleInteractionPolicy.shouldPlaceAuxBelowCapsule(orbTopYPx = 120, auxHeightPx = 228, statusBarGuardPx = 84))
        assertFalse(BubbleInteractionPolicy.shouldPlaceAuxBelowCapsule(orbTopYPx = 900, auxHeightPx = 228, statusBarGuardPx = 84))
    }

    @Test
    fun absoluteDragTracksFingerOneToOneWithoutRunawayDrift() {
        // Right-docked orb starting flush at right edge: screenW=1080, orbW=192 -> startOrbLeft=888
        val pos = BubbleInteractionPolicy.computeAbsoluteDragPosition(
            startOrbLeftPx = 888,
            startOrbTopPx = 1000,
            downRawX = 980f,
            downRawY = 1090f,
            currentRawX = 580f, // moved left 400px
            currentRawY = 1490f, // moved down 400px
            orbWidthPx = 192,
            orbHeightPx = 192,
            screenWidthPx = 1080,
            screenHeightPx = 2340,
            isRightAnchored = true
        )
        // Expected left = 888 - 400 = 488 -> right-anchored windowX = (1080 - 192) - 488 = 400
        assertEquals(400, pos.windowX)
        assertEquals(1400, pos.windowY)
        assertEquals(584f, pos.centerXPx, 0.1f)
        assertEquals(1496f, pos.centerYPx, 0.1f)

        // Calling again with identical rawX/rawY must be idempotent (zero cumulative drift!)
        val posRepeat = BubbleInteractionPolicy.computeAbsoluteDragPosition(
            startOrbLeftPx = 888,
            startOrbTopPx = 1000,
            downRawX = 980f,
            downRawY = 1090f,
            currentRawX = 580f,
            currentRawY = 1490f,
            orbWidthPx = 192,
            orbHeightPx = 192,
            screenWidthPx = 1080,
            screenHeightPx = 2340,
            isRightAnchored = true
        )
        assertEquals(pos, posRepeat)
    }

    @Test
    fun nextTranslateTargetCyclesConfiguredLanguagesCleanly() {
        val targets = listOf("English (US)", "日本語", "한국어")
        assertEquals("日本語", BubbleInteractionPolicy.nextTranslateTarget("English (US)", targets))
        assertEquals("한국어", BubbleInteractionPolicy.nextTranslateTarget("日本語", targets))
        assertEquals("English (US)", BubbleInteractionPolicy.nextTranslateTarget("한국어", targets))
        assertEquals("English (US)", BubbleInteractionPolicy.nextTranslateTarget("Unknown", targets))
    }

    @Test
    fun undoFingerprintAllowsFirstInsertSendButtonWidthShrinkage() {
        // Empty QQ/WeChat EditText before 1st insertion (wide box because Send button is hidden)
        val beforeFirstInsert = InputTargetFingerprint(
            packageName = "com.tencent.mobileqq",
            windowId = 42,
            viewIdResourceName = "com.tencent.mobileqq:id/input",
            boundsLeft = 140,
            boundsTop = 2120,
            boundsRight = 920,
            boundsBottom = 2230
        )
        // After 1st insertion: Send button appears on right -> boundsRight shrinks by 150px!
        val afterFirstInsertWithId = beforeFirstInsert.copy(boundsRight = 770)
        assertFalse(afterFirstInsertWithId.matches(beforeFirstInsert))
        assertTrue(afterFirstInsertWithId.matchesForUndo(beforeFirstInsert))

        // Same scenario when app exposes no viewIdResourceName (e.g. Flutter/Compose chat box)
        val beforeNoId = beforeFirstInsert.copy(viewIdResourceName = "")
        val afterNoId = beforeNoId.copy(boundsRight = 740, boundsBottom = 2300)
        assertTrue(afterNoId.matchesForUndo(beforeNoId))

        // Different app, window, or viewId must still be rejected!
        assertFalse(afterFirstInsertWithId.copy(packageName = "com.tencent.mm").matchesForUndo(beforeFirstInsert))
        assertFalse(afterFirstInsertWithId.copy(windowId = 99).matchesForUndo(beforeFirstInsert))
        assertFalse(
            afterFirstInsertWithId.copy(viewIdResourceName = "com.tencent.mobileqq:id/search")
                .matchesForUndo(beforeFirstInsert)
        )
    }
}
