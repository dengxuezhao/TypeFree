package com.typefree.core.ime.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QwertySpatialScorerTest {

    private fun buildStandardQwertyBoxes(
        totalWidth: Float,
        totalHeight: Float,
        originX: Float = 0f,
        originY: Float = 0f,
        hPadRatio: Float = 0.065f,
        vPadRatio: Float = 0.10f,
        includeSemicolon: Boolean = false,
        swaps: Map<Char, Char> = emptyMap()
    ): List<SpatialKeyBox> {
        val row0 = "qwertyuiop"
        val row1 = if (includeSemicolon) "asdfghjkl;" else "asdfghjkl"
        val row2 = "zxcvbnm"
        val pitchX = totalWidth / 10f
        val pitchY = totalHeight / 3f
        val hPad = pitchX * hPadRatio
        val vPad = pitchY * vPadRatio
        val out = ArrayList<SpatialKeyBox>(27)

        fun mapChar(ch: Char): Char = swaps[ch] ?: ch

        row0.forEachIndexed { i, ch ->
            val left = originX + i * pitchX + hPad
            val right = originX + (i + 1) * pitchX - hPad
            out.add(SpatialKeyBox(mapChar(ch), left, originY + vPad, right, originY + pitchY - vPad))
        }
        val row1Offset = if (includeSemicolon) 0f else 0.5f * pitchX
        row1.forEachIndexed { i, ch ->
            val left = originX + row1Offset + i * pitchX + hPad
            val right = left + pitchX - 2f * hPad
            out.add(SpatialKeyBox(mapChar(ch), left, originY + pitchY + vPad, right, originY + 2f * pitchY - vPad))
        }
        val row2Offset = 1.5f * pitchX
        row2.forEachIndexed { i, ch ->
            val left = originX + row2Offset + i * pitchX + hPad
            val right = left + pitchX - 2f * hPad
            out.add(SpatialKeyBox(mapChar(ch), left, originY + 2f * pitchY + vPad, right, originY + 3f * pitchY - vPad))
        }
        return out
    }

    /**
     * Builds a split ergonomic ortholinear layout matching `ergo-split-ortho` (`1.15f` center gap
     * on rows 1 & 2, and configurable row 3 split either between `V|B` or `B|N` with `>= 0.85f` chasm).
     */
    private fun buildErgoSplitOrthoBoxes(
        totalWidth: Float,
        totalHeight: Float,
        splitRow3BetweenBAndN: Boolean = false
    ): List<SpatialKeyBox> {
        val out = ArrayList<SpatialKeyBox>(27)
        val rowH = totalHeight / 3f
        val hPad = 2.0f
        val vPad = 3.0f

        fun emitRow(rowIdx: Int, leftKeys: String, spacerWeight: Float, rightKeys: String, leadWeight: Float = 0f, tailWeight: Float = 0f) {
            val totalWeight = leadWeight + leftKeys.length + spacerWeight + rightKeys.length + tailWeight
            val unitW = totalWidth / totalWeight
            val top = rowIdx * rowH + vPad
            val bottom = (rowIdx + 1) * rowH - vPad
            var cursor = leadWeight * unitW
            for (ch in leftKeys) {
                out.add(SpatialKeyBox(ch, cursor + hPad, top, cursor + unitW - hPad, bottom))
                cursor += unitW
            }
            cursor += spacerWeight * unitW
            for (ch in rightKeys) {
                out.add(SpatialKeyBox(ch, cursor + hPad, top, cursor + unitW - hPad, bottom))
                cursor += unitW
            }
        }

        emitRow(0, "qwert", 1.15f, "yuiop")
        emitRow(1, "asdfg", 1.15f, "hjkl;")
        if (splitRow3BetweenBAndN) {
            emitRow(2, "zxcvb", 0.95f, "nm", leadWeight = 1.15f, tailWeight = 1.45f)
        } else {
            emitRow(2, "zxcv", 0.85f, "bnm", leadWeight = 1.15f, tailWeight = 1.45f)
        }
        return out
    }

    @Test
    fun portrait26Key_centerDeadZoneZeroAnd25Pct_borderGradient45And55Pct() {
        // Calibrated to 1080px portrait 26-key (pitchX = 107px, 3 alpha rows = 465px -> pitchY = 155px)
        val scorer = QwertySpatialScorer(buildStandardQwertyBoxes(totalWidth = 1070f, totalHeight = 465f))
        val hBox = scorer.boxFor('h')!!
        val jBox = scorer.boxFor('j')!!

        fun sampleAt(alpha: Float): Pair<Float, Float> {
            val x = hBox.centerX + alpha * (jBox.centerX - hBox.centerX)
            val y = hBox.centerY + alpha * (jBox.centerY - hBox.centerY)
            return x to y
        }

        // 0% dead-center -> 0 alternatives
        val (x0, y0) = sampleAt(0.0f)
        val s0 = scorer.scoreTouch(x0, y0)!!
        assertEquals('h', s0.primaryChar)
        assertTrue("Expected empty spatialAlts at 0% dead-center, got ${s0.alternatives}", s0.alternatives.isEmpty())

        // 25% inside primary key -> still safely inside center dead-zone -> 0 alternatives
        val (x25, y25) = sampleAt(0.25f)
        val s25 = scorer.scoreTouch(x25, y25)!!
        assertEquals('h', s25.primaryChar)
        assertTrue("Expected empty spatialAlts at 25% dead-zone, got ${s25.alternatives}", s25.alternatives.isEmpty())

        // 45% near H|J shared border (still inside H) -> primary 'h', Top-1 alternative 'j'
        val (x45, y45) = sampleAt(0.45f)
        val s45 = scorer.scoreTouch(x45, y45)!!
        assertEquals('h', s45.primaryChar)
        assertTrue("Expected 'j' as Top-1 spatialAlt at 45% border", s45.alternatives.isNotEmpty())
        assertEquals('j', s45.alternatives.first().altChar)
        val pen45 = s45.alternatives.first().logPenalty
        assertTrue("Expected small positive logPenalty at 45%, got $pen45", pen45 in 0.05f..0.75f)

        // 50% exact seam -> logPenalty ~ 0
        val (x50, y50) = sampleAt(0.50f)
        val altsAtSeam = scorer.scoreForPrimaryKey('h', x50, y50)
        assertEquals('j', altsAtSeam.first().altChar)
        assertEquals(0.0f, altsAtSeam.first().logPenalty, 1e-3f)

        // 55% just crossed into neighbor J -> primary 'j', Top-1 alternative 'h' with symmetric penalty
        val (x55, y55) = sampleAt(0.55f)
        val s55 = scorer.scoreTouch(x55, y55)!!
        assertEquals('j', s55.primaryChar)
        assertTrue("Expected 'h' as Top-1 spatialAlt at 55% border", s55.alternatives.isNotEmpty())
        assertEquals('h', s55.alternatives.first().altChar)
        assertEquals(pen45, s55.alternatives.first().logPenalty, 1e-3f)

        // 100% dead-center on neighbor J -> 0 alternatives
        val (x100, y100) = sampleAt(1.0f)
        val s100 = scorer.scoreTouch(x100, y100)!!
        assertEquals('j', s100.primaryChar)
        assertTrue("Expected empty spatialAlts at 100% neighbor center", s100.alternatives.isEmpty())
    }

    @Test
    fun landscapeWideFlatKeys_anisotropicScalingAdaptsWithoutCrossRowLeakage() {
        // Wide-flat landscape keys: 2200px wide x 270px tall (key width ~205px, key height ~72px, ~2.85:1 aspect)
        val scorer = QwertySpatialScorer(buildStandardQwertyBoxes(totalWidth = 2200f, totalHeight = 270f))
        val rBox = scorer.boxFor('r')!!
        val tBox = scorer.boxFor('t')!!
        val fBox = scorer.boxFor('f')!!

        // Pure horizontal border tap at 45% from R toward T (y == rBox.centerY):
        // Must emit 't', and MUST NOT emit next-row 'f' or 'd' despite smaller raw pixel Δy than Δx!
        val horizX = rBox.centerX + 0.45f * (tBox.centerX - rBox.centerX)
        val horizAlts = scorer.scoreForPrimaryKey('r', horizX, rBox.centerY)
        assertEquals(listOf('t'), horizAlts.map { it.altChar })

        // Vertical border tap at 45% from R toward lower-row F: must emit 'f'
        val vertX = rBox.centerX + 0.45f * (fBox.centerX - rBox.centerX)
        val vertY = rBox.centerY + 0.45f * (fBox.centerY - rBox.centerY)
        val vertAlts = scorer.scoreForPrimaryKey('r', vertX, vertY)
        assertTrue("Expected 'f' in vertical border alts, got $vertAlts", vertAlts.any { it.altChar == 'f' })

        // Dead-zone at 25% of wide key width still holds cleanly
        val deadX = rBox.centerX + 0.25f * (tBox.centerX - rBox.centerX)
        assertTrue(scorer.scoreForPrimaryKey('r', deadX, rBox.centerY).isEmpty())
    }

    @Test
    fun oneHanded82PctNarrowAndFloatingMiniAndHeightScaledKeys_adaptAutomatically() {
        // 82% one-handed right-docked narrow keyboard (offset originX = 194px, width = 885px, height = 450px)
        val oneHanded = QwertySpatialScorer(
            buildStandardQwertyBoxes(totalWidth = 885f, totalHeight = 450f, originX = 194.4f, originY = 1700f)
        )
        // Floating mini keyboard (width = 620px, height = 280px, arbitrary floating window offset)
        val floatingMini = QwertySpatialScorer(
            buildStandardQwertyBoxes(totalWidth = 620f, totalHeight = 280f, originX = 230f, originY = 920f)
        )
        // Tall custom height-scaled keyboard (1.30x vertical stretch)
        val tallScaled = QwertySpatialScorer(
            buildStandardQwertyBoxes(totalWidth = 1080f, totalHeight = 610f, originX = 0f, originY = 1550f)
        )

        for (scorer in listOf(oneHanded, floatingMini, tallScaled)) {
            val u = scorer.boxFor('u')!!
            val i = scorer.boxFor('i')!!
            // 25% -> empty
            assertTrue(
                scorer.scoreForPrimaryKey('u', u.centerX + 0.25f * (i.centerX - u.centerX), u.centerY).isEmpty()
            )
            // 45% -> 'i'
            val borderAlts = scorer.scoreForPrimaryKey('u', u.centerX + 0.45f * (i.centerX - u.centerX), u.centerY)
            assertNotNull(borderAlts.firstOrNull())
            assertEquals('i', borderAlts.first().altChar)
        }
    }

    @Test
    fun ergoSplitOrtho_centerChasmIsolatesTY_GH_VB_and_BN() {
        // 1. Exact `ergo-split-ortho` topology (rows 1 & 2 split T|Y and G|H, row 3 split V|B) across both
        //    wide foldable (1800x300) and portrait (1080x450) aspect ratios.
        for ((w, h) in listOf(1800f to 300f, 1080f to 450f)) {
            val splitScorer = QwertySpatialScorer(buildErgoSplitOrthoBoxes(w, h, splitRow3BetweenBAndN = false))
            assertFalse("T and Y across chasm must NOT be neighbors", 'y' in splitScorer.neighborsOf('t'))
            assertFalse("Y and T across chasm must NOT be neighbors", 't' in splitScorer.neighborsOf('y'))
            assertFalse("G and H across chasm must NOT be neighbors", 'h' in splitScorer.neighborsOf('g'))
            assertFalse("H and G across chasm must NOT be neighbors", 'g' in splitScorer.neighborsOf('h'))
            assertFalse("V and B across chasm must NOT be neighbors", 'b' in splitScorer.neighborsOf('v'))
            assertFalse("B and V across chasm must NOT be neighbors", 'v' in splitScorer.neighborsOf('b'))

            // Intra-half neighbors remain connected
            assertTrue('r' in splitScorer.neighborsOf('t'))
            assertTrue('g' in splitScorer.neighborsOf('t'))
            assertTrue('u' in splitScorer.neighborsOf('y'))
            assertTrue('h' in splitScorer.neighborsOf('y'))

            // Tapping right on T's inner chasm-facing right edge must NEVER emit 'y' or 'h'
            val tBox = splitScorer.boxFor('t')!!
            val tInnerEdgeAlts = splitScorer.scoreForPrimaryKey('t', tBox.right, tBox.centerY)
            assertFalse("Chasm edge tap on T must never cross-correct to Y: $tInnerEdgeAlts", tInnerEdgeAlts.any { it.altChar == 'y' || it.altChar == 'h' })

            val gBox = splitScorer.boxFor('g')!!
            val gInnerEdgeAlts = splitScorer.scoreForPrimaryKey('g', gBox.right, gBox.centerY)
            assertFalse("Chasm edge tap on G must never cross-correct to H: $gInnerEdgeAlts", gInnerEdgeAlts.any { it.altChar == 'h' || it.altChar == 'y' || it.altChar == 'b' })
        }

        // 2. Standard B|N split variant (`zxcvb | spacer | nm`): B and N across center chasm are isolated
        val bnSplitScorer = QwertySpatialScorer(buildErgoSplitOrthoBoxes(1800f, 300f, splitRow3BetweenBAndN = true))
        assertFalse("B and N across chasm must NOT be neighbors", 'n' in bnSplitScorer.neighborsOf('b'))
        assertFalse("N and B across chasm must NOT be neighbors", 'b' in bnSplitScorer.neighborsOf('n'))
        val bBox = bnSplitScorer.boxFor('b')!!
        assertTrue(
            bnSplitScorer.scoreForPrimaryKey('b', bBox.right, bBox.centerY).none { it.altChar == 'n' }
        )
    }

    @Test
    fun swappedKeyCustomLayout_adaptsNeighborsFromLiveRenderedCoordinates() {
        // Custom layout where user swapped 'j' <-> 'p' and 'f' <-> 'l'
        val swaps = mapOf('j' to 'p', 'p' to 'j', 'f' to 'l', 'l' to 'f')
        val scorer = QwertySpatialScorer(
            buildStandardQwertyBoxes(totalWidth = 1080f, totalHeight = 450f, swaps = swaps)
        )
        // 'p' now sits between 'h' and 'k'; 'j' now sits at top-right next to 'o'
        assertTrue('p' in scorer.neighborsOf('h'))
        assertFalse('j' in scorer.neighborsOf('h'))
        assertTrue('j' in scorer.neighborsOf('o'))

        val hBox = scorer.boxFor('h')!!
        val pBox = scorer.boxFor('p')!!
        val borderX = hBox.centerX + 0.45f * (pBox.centerX - hBox.centerX)
        val alts = scorer.scoreForPrimaryKey('h', borderX, hBox.centerY)
        assertEquals('p', alts.first().altChar)

        // Verify PhysicalKeyAdjacency reflects swapped same-row vs cross-row topology
        val adj = scorer.adjacency
        assertFalse(adj.isEmpty)
        assertTrue('p' in adj.sameRowNeighborsOf('h'))
        assertFalse('j' in (adj.neighborsOf('h')?.toSet().orEmpty()))
        assertTrue('j' in adj.sameRowNeighborsOf('o'))

        // Verify PhysicalKeyAdjacency isolates split center chasm across T|Y, G|H, V|B
        val splitAdj = QwertySpatialScorer(buildErgoSplitOrthoBoxes(2560f, 320f)).adjacency
        assertFalse('y' in (splitAdj.neighborsOf('t')?.toSet().orEmpty()))
        assertFalse('t' in (splitAdj.neighborsOf('y')?.toSet().orEmpty()))
        assertFalse('h' in (splitAdj.neighborsOf('g')?.toSet().orEmpty()))
        assertTrue('r' in splitAdj.sameRowNeighborsOf('t'))
        assertFalse('g' in splitAdj.sameRowNeighborsOf('t'))
        assertTrue('g' in (splitAdj.neighborsOf('t')?.toSet().orEmpty()))
    }
}
