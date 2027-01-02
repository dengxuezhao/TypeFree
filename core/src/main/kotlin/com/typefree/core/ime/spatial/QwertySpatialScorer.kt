package com.typefree.core.ime.spatial

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Rendered bounding box of a single character keycap in a shared 2D coordinate space
 * (e.g. window pixels, canvas pixels, or normalized layout units).
 */
data class SpatialKeyBox(
    val code: Char,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float
        get() = (right - left).coerceAtLeast(MIN_DIMENSION)

    val height: Float
        get() = (bottom - top).coerceAtLeast(MIN_DIMENSION)

    val centerX: Float
        get() = (left + right) * 0.5f

    val centerY: Float
        get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float): Boolean =
        x in left..right && y in top..bottom

    /**
     * Euclidean edge-to-edge gap between two axis-aligned keycap boxes (`0f` when overlapping or touching).
     */
    fun edgeGapTo(other: SpatialKeyBox): Float {
        val dx = maxOf(0f, maxOf(left, other.left) - minOf(right, other.right))
        val dy = maxOf(0f, maxOf(top, other.top) - minOf(bottom, other.bottom))
        return sqrt(dx * dx + dy * dy)
    }

    companion object {
        private const val MIN_DIMENSION = 1e-3f
    }
}

/**
 * Border-zone spatial neighbor alternative attached to a character keystroke.
 *
 * @property altChar Lowercase character code of the physical neighbor key.
 * @property logPenalty Non-negative anisotropic Gaussian negative log-likelihood delta
 *   `0.5 * max(0, d_alt^2(x, y) - d_primary^2(x, y))` (`0f` right on the shared 50/50 boundary).
 */
data class SpatialKeyAlternative(
    val altChar: Char,
    val logPenalty: Float
)

/**
 * Result of resolving both the primary key and any boundary neighbor alternatives for a 2D touch `(x, y)`.
 */
data class SpatialTouchScore(
    val primaryChar: Char,
    val alternatives: List<SpatialKeyAlternative>
)

/**
 * Precomputed physical adjacency topology derived from live rendered [SpatialKeyBox]es.
 * Ensures dead-center neighbor substitution respects split-keyboard center chasms (`T|Y`, `G|H`, `V|B`)
 * and custom swapped-key layouts identically to border [QwertySpatialScorer] scoring.
 */
class PhysicalKeyAdjacency(
    private val allNeighbors: Map<Char, CharArray>,
    private val sameRowNeighbors: Map<Char, Set<Char>>
) {
    val isEmpty: Boolean
        get() = allNeighbors.isEmpty()

    fun neighborsOf(ch: Char): CharArray? = allNeighbors[ch.lowercaseChar()]

    fun sameRowNeighborsOf(ch: Char): Set<Char> = sameRowNeighbors[ch.lowercaseChar()].orEmpty()
}

/**
 * Layout-agnostic anisotropic 2D Gaussian spatial touch model for 26-key QWERTY and custom grid layouts.
 *
 * Key properties:
 * 1. **Per-Key Anisotropic Scaling**: Normalizes horizontal and vertical offsets by each key's own live
 *    rendered `(width, height)`, adapting automatically across portrait, wide-flat landscape keys,
 *    `82%` one-handed narrow mode, floating mini keyboards, custom height scales, and swapped-key layouts.
 * 2. **Dynamic Physical Adjacency (Split-Keyboard Safe)**: Two keys qualify as physical neighbors iff their
 *    bounding-box edge gap is `< edgeGapFactor * min(avgWidth, avgHeight)` (`0.65f` default). Across split
 *    ergonomic layouts (such as `ergo-split-ortho`), center-chasm pairs (`T`/`Y`, `G`/`H`, `V`/`B`, `B`/`N`
 *    when split) exceed the gap threshold and never cross-correct.
 * 3. **Center Dead-Zone (`0` overhead, `0` false positives)**: Touches safely inside the primary key's center
 *    zone (`< ~36%` of center-to-center pitch toward every neighbor) emit `emptyList()`. Near shared borders
 *    (`~36%..50%+` inside primary key, corresponding to a `~38%..62%` boundary band across the key seam),
 *    emits Top-1..2 [SpatialKeyAlternative]s sorted by ascending [SpatialKeyAlternative.logPenalty].
 */
class QwertySpatialScorer(
    keyBoxes: List<SpatialKeyBox>,
    val sigmaX: Float = DEFAULT_SIGMA_X,
    val sigmaY: Float = DEFAULT_SIGMA_Y,
    val edgeGapFactor: Float = DEFAULT_EDGE_GAP_FACTOR,
    val centerDeadZoneBoxRatio: Float = DEFAULT_CENTER_DEAD_ZONE_BOX_RATIO,
    val minPitchProjectionRatio: Float = DEFAULT_MIN_PITCH_PROJECTION_RATIO,
    val maxLogPenalty: Float = DEFAULT_MAX_LOG_PENALTY,
    val maxAlternatives: Int = DEFAULT_MAX_ALTERNATIVES
) {
    private val normalizedBoxes: List<SpatialKeyBox>
    private val boxByChar: Map<Char, SpatialKeyBox>
    private val neighborsByChar: Map<Char, List<SpatialKeyBox>>

    val avgKeyWidth: Float
    val avgKeyHeight: Float
    val maxNeighborEdgeGap: Float

    init {
        val dedup = LinkedHashMap<Char, SpatialKeyBox>(keyBoxes.size)
        for (raw in keyBoxes) {
            val lower = raw.code.lowercaseChar()
            if (raw.right > raw.left && raw.bottom > raw.top) {
                dedup[lower] = if (raw.code == lower) raw else raw.copy(code = lower)
            }
        }
        normalizedBoxes = dedup.values.toList()
        boxByChar = dedup

        if (normalizedBoxes.isEmpty()) {
            avgKeyWidth = 0f
            avgKeyHeight = 0f
            maxNeighborEdgeGap = 0f
            neighborsByChar = emptyMap()
        } else {
            var sumW = 0f
            var sumH = 0f
            for (b in normalizedBoxes) {
                sumW += b.width
                sumH += b.height
            }
            avgKeyWidth = sumW / normalizedBoxes.size
            avgKeyHeight = sumH / normalizedBoxes.size
            maxNeighborEdgeGap = edgeGapFactor * min(avgKeyWidth, avgKeyHeight)

            val adj = HashMap<Char, List<SpatialKeyBox>>(normalizedBoxes.size * 2)
            for (i in normalizedBoxes.indices) {
                val a = normalizedBoxes[i]
                val list = ArrayList<SpatialKeyBox>(8)
                for (j in normalizedBoxes.indices) {
                    if (i == j) continue
                    val b = normalizedBoxes[j]
                    if (a.edgeGapTo(b) < maxNeighborEdgeGap) {
                        list.add(b)
                    }
                }
                adj[a.code] = list
            }
            neighborsByChar = adj
        }
    }

    val keyCount: Int
        get() = normalizedBoxes.size

    val adjacency: PhysicalKeyAdjacency by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (neighborsByChar.isEmpty()) {
            PhysicalKeyAdjacency(emptyMap(), emptyMap())
        } else {
            val allMap = HashMap<Char, CharArray>(neighborsByChar.size * 2)
            val sameRowMap = HashMap<Char, Set<Char>>(neighborsByChar.size * 2)
            for ((ch, nbBoxes) in neighborsByChar) {
                val primary = boxByChar[ch] ?: continue
                val arr = CharArray(nbBoxes.size)
                val sameRow = HashSet<Char>(4)
                for (i in nbBoxes.indices) {
                    val nb = nbBoxes[i]
                    arr[i] = nb.code
                    val rowTol = SAME_ROW_CENTER_Y_TOLERANCE_RATIO * min(primary.height, nb.height)
                    if (abs(nb.centerY - primary.centerY) <= rowTol) {
                        sameRow.add(nb.code)
                    }
                }
                allMap[ch] = arr
                sameRowMap[ch] = sameRow
            }
            PhysicalKeyAdjacency(allMap, sameRowMap)
        }
    }

    fun boxFor(keyChar: Char): SpatialKeyBox? = boxByChar[keyChar.lowercaseChar()]

    /**
     * Returns physical neighbor key characters within [maxNeighborEdgeGap] of [keyChar].
     */
    fun neighborsOf(keyChar: Char): Set<Char> {
        val list = neighborsByChar[keyChar.lowercaseChar()] ?: return emptySet()
        if (list.isEmpty()) return emptySet()
        val out = LinkedHashSet<Char>(list.size)
        for (b in list) out.add(b.code)
        return out
    }

    /**
     * Anisotropic normalized squared distance:
     * `d_i^2(x, y) = ((x - cx_i) / (sigmaX * w_i))^2 + ((y - cy_i) / (sigmaY * h_i))^2`.
     */
    fun normalizedDistanceSq(box: SpatialKeyBox, touchX: Float, touchY: Float): Float {
        val nx = (touchX - box.centerX) / (sigmaX * box.width)
        val ny = (touchY - box.centerY) / (sigmaY * box.height)
        return nx * nx + ny * ny
    }

    /**
     * Computes Top-1..[maxAlternatives] spatial neighbor alternatives when [primaryChar] was triggered
     * by a touch release at `(touchX, touchY)` in the same coordinate space as [keyBoxes].
     */
    fun scoreForPrimaryKey(
        primaryChar: Char,
        touchX: Float,
        touchY: Float
    ): List<SpatialKeyAlternative> {
        if (maxAlternatives <= 0 || !touchX.isFinite() || !touchY.isFinite()) return emptyList()
        val code = primaryChar.lowercaseChar()
        val primary = boxByChar[code] ?: return emptyList()

        // Fast center dead-zone exit: zero neighbor iteration on clean center taps.
        val absDxRatio = kotlin.math.abs(touchX - primary.centerX) / primary.width
        val absDyRatio = kotlin.math.abs(touchY - primary.centerY) / primary.height
        if (absDxRatio < centerDeadZoneBoxRatio && absDyRatio < centerDeadZoneBoxRatio) {
            return emptyList()
        }

        val neighbors = neighborsByChar[code]
        if (neighbors.isNullOrEmpty()) return emptyList()

        val dPrimarySq = normalizedDistanceSq(primary, touchX, touchY)
        var best1Char = '\u0000'
        var best1Penalty = Float.POSITIVE_INFINITY
        var best2Char = '\u0000'
        var best2Penalty = Float.POSITIVE_INFINITY

        for (i in neighbors.indices) {
            val nb = neighbors[i]
            // Anisotropic center-to-center pitch projection so wide-flat landscape keys and tall
            // narrow one-handed keys share identical relative border geometry.
            val meanW = (primary.width + nb.width) * 0.5f
            val meanH = (primary.height + nb.height) * 0.5f
            val vx = (nb.centerX - primary.centerX) / meanW
            val vy = (nb.centerY - primary.centerY) / meanH
            val vNormSq = vx * vx + vy * vy
            if (vNormSq <= 1e-6f) continue

            val ux = (touchX - primary.centerX) / meanW
            val uy = (touchY - primary.centerY) / meanH
            val pitchRatio = (ux * vx + uy * vy) / vNormSq
            if (pitchRatio < minPitchProjectionRatio) continue

            val dAltSq = normalizedDistanceSq(nb, touchX, touchY)
            val logPenalty = (0.5f * (dAltSq - dPrimarySq)).coerceAtLeast(0f)
            if (logPenalty > maxLogPenalty) continue

            if (logPenalty < best1Penalty) {
                best2Char = best1Char
                best2Penalty = best1Penalty
                best1Char = nb.code
                best1Penalty = logPenalty
            } else if (logPenalty < best2Penalty) {
                best2Char = nb.code
                best2Penalty = logPenalty
            }
        }

        if (best1Char == '\u0000') return emptyList()
        return if (maxAlternatives == 1 || best2Char == '\u0000') {
            listOf(SpatialKeyAlternative(best1Char, best1Penalty))
        } else {
            listOf(
                SpatialKeyAlternative(best1Char, best1Penalty),
                SpatialKeyAlternative(best2Char, best2Penalty)
            )
        }
    }

    /**
     * Resolves the nearest primary key for `(touchX, touchY)` (by anisotropic normalized squared distance)
     * and returns its [SpatialTouchScore]. Returns `null` only if the layout has no keys or non-finite coords.
     */
    fun scoreTouch(touchX: Float, touchY: Float): SpatialTouchScore? {
        if (normalizedBoxes.isEmpty() || !touchX.isFinite() || !touchY.isFinite()) return null
        var bestBox = normalizedBoxes[0]
        var bestDistSq = normalizedDistanceSq(bestBox, touchX, touchY)
        for (i in 1 until normalizedBoxes.size) {
            val box = normalizedBoxes[i]
            val distSq = normalizedDistanceSq(box, touchX, touchY)
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                bestBox = box
            }
        }
        return SpatialTouchScore(
            primaryChar = bestBox.code,
            alternatives = scoreForPrimaryKey(bestBox.code, touchX, touchY)
        )
    }

    companion object {
        const val DEFAULT_SIGMA_X = 0.44f
        const val DEFAULT_SIGMA_Y = 0.44f
        const val DEFAULT_EDGE_GAP_FACTOR = 0.65f
        const val DEFAULT_CENTER_DEAD_ZONE_BOX_RATIO = 0.26f
        const val DEFAULT_MIN_PITCH_PROJECTION_RATIO = 0.36f
        const val DEFAULT_MAX_LOG_PENALTY = 1.35f
        const val DEFAULT_MAX_ALTERNATIVES = 2
        private const val SAME_ROW_CENTER_Y_TOLERANCE_RATIO = 0.45f
    }
}
