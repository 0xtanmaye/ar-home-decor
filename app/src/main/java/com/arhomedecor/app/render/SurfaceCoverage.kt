package com.arhomedecor.app.render

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Size of a coverage cell. Small enough for a clean edge, large enough to fill quickly. */
internal const val COVERAGE_CELL_METRES = 0.04f

/**
 * A cell is refuted (drawn nowhere) once at least this many frames saw through it...
 */
internal const val COVERAGE_MIN_REFUTING_FRAMES = 3

/**
 * ...and at least this many times as many frames saw through it as saw the surface there. A
 * glossy top reflects the room, which reads as seeing through it, but its own texture is
 * measured too; a real gap (the floor past a table's edge, a lower cabinet ARCore merged into a
 * desk) is only ever seen through.
 */
internal const val COVERAGE_REFUTING_RATIO = 4

/** Frames that saw the surface in a cell for it to count as fully confirmed. */
internal const val COVERAGE_CONFIRMING_FRAMES = 4

/** Frame counts stop growing here, so old evidence can still be outweighed. */
internal const val COVERAGE_MAX_FRAMES = 30

/**
 * A measured point within this distance of a surface's height (plus [COVERAGE_TOLERANCE_PER_METRE]
 * per metre from the camera) lies on it.
 */
internal const val COVERAGE_TOLERANCE_METRES = 0.025f
internal const val COVERAGE_TOLERANCE_PER_METRE = 0.01f

/**
 * How far below a raised surface's height its top can lie. A soft or cluttered top is not flat,
 * and ARCore places it at the height of the points it tracked, which sit on what stands out
 * (pillows, folds of a blanket): on a made bed, most of the bedding was measured 2–6 cm below
 * that height and some of it 10 cm below, more of it the further from the pillows. Measured
 * points down to this far below a raised surface are taken for its top where it is drawn; only
 * points further down see through it, as the floor or a lower piece of furniture seen past its
 * edge does. A top less than this below it (a bedside table almost as high as the bed) is drawn
 * as part of it. It is more than the tolerance for points on a surface at any distance raw depth
 * is kept to. Floors don't use it: below a floor there are only reflections.
 *
 * These points don't count towards the support a surface has at its height
 * ([SurfaceCoverage.confirmedAreaAt]): only raised surfaces take them in, so a surface would gain
 * support while taken for a raised surface and lose it as a floor, and could flip between the two.
 */
internal const val COVERAGE_TOP_DEPTH_METRES = 0.1f

/**
 * A confirmed cell supports a surface at its current height only if it was last measured within
 * this of that height: the tolerance points are matched with at a typical 2.5 m. ARCore refines
 * a tracked surface's height by a centimetre or two, and cells measured again follow it; but after
 * losing its place it has slid a floor by 10–20 cm over a few seconds, and what was measured
 * before then no longer says the surface is where the plane now is (see [SurfaceCoverage.confirmedAreaAt]).
 */
internal const val COVERAGE_SUPPORT_HEIGHT_METRES = 0.05f

/**
 * What a cell's frame counts say, from 0 to 1: 0 = refuted (repeatedly seen through and hardly
 * ever seen), 0.5 = no clear evidence either way, rising to 1 as more frames saw the surface
 * there than saw through it.
 */
/**
 * From this [coverageValue] on (measured in two more frames than seen through), a cell beyond
 * ARCore's outline is drawn clearly (plane.mat fades confirmed cells in between 0.6 and 0.85),
 * so a tap there counts as a tap on the surface.
 */
internal const val COVERAGE_DRAWN_VALUE = 0.75f

internal fun coverageValue(seen: Int, seenThrough: Int): Float = when {
    seenThrough >= COVERAGE_MIN_REFUTING_FRAMES && seenThrough >= COVERAGE_REFUTING_RATIO * seen -> 0f
    seen > seenThrough -> 0.5f + 0.5f * minOf(1f, seen.toFloat() / COVERAGE_CONFIRMING_FRAMES)
    else -> 0.5f
}

/**
 * Where a horizontal surface really extends, built up over time from depth that ARCore measured
 * (raw depth), as a grid of cells in world (x, z).
 *
 * ARCore's own outline of a surface is a hull of the points it tracked: it often stops short of
 * the real edge, and when ARCore merges two nearby surfaces it spans the gap between them. The
 * smoothed depth image covers everything, but on plain or glossy surfaces it is filled in rather
 * than measured, so it can agree with a surface where there is none. Each cell here counts the
 * frames in which measurements saw the surface there and (optionally) the frames in which they
 * saw through it, to something below; see [coverageValue].
 */
class SurfaceCoverage {
    // Frame counts per cell: seen in the low 16 bits, seen through in the high 16 bits.
    private val counts = HashMap<Long, Int>()

    // Frame counts per cell in which a raised surface's top was measured only below its height
    // (see COVERAGE_TOP_DEPTH_METRES). They add to "seen" where the surface is drawn.
    private val seenLow = HashMap<Long, Int>()

    // Per-frame tallies, reused between calls.
    private val frameVotes = HashMap<Long, Int>()
    private val frameLow = HashSet<Long>()

    /** Whether any cell has been seen through (see [forgetBelow]). */
    private var hasSeenThrough = false

    /** Changes each time the evidence changes, so callers can tell when to redraw. */
    var version = 0
        private set

    /** For diagnostics: points at the surface's height in the last [observe], and how many of them were steep. */
    var lastPointsAtHeight = 0
        private set
    var lastSteepAtHeight = 0
        private set

    /** Cells at or above [COVERAGE_DRAWN_VALUE]: where measured depth has confirmed the surface. */
    private var confirmedCells = 0

    /** For confirmed cells: the surface's height (mm) when the cell was last measured at it. */
    private val confirmedAtMillimetres = HashMap<Long, Int>()

    /** Area that measured depth has confirmed, in square metres. */
    val confirmedArea: Float get() = confirmedCells * COVERAGE_CELL_METRES * COVERAGE_CELL_METRES

    /**
     * Area confirmed by measurements made with the surface at about [surfaceY] (within
     * [COVERAGE_SUPPORT_HEIGHT_METRES]), in square metres: how well measured depth supports the
     * surface where it is now.
     */
    fun confirmedAreaAt(surfaceY: Float): Float {
        val millimetres = toMillimetres(surfaceY)
        val tolerance = toMillimetres(COVERAGE_SUPPORT_HEIGHT_METRES)
        var cells = 0
        for (at in confirmedAtMillimetres.values) {
            if (abs(at - millimetres) <= tolerance) cells++
        }
        return cells * COVERAGE_CELL_METRES * COVERAGE_CELL_METRES
    }

    /**
     * The height most of the confirmed area was last measured at (give or take
     * [COVERAGE_SUPPORT_HEIGHT_METRES]), or null if nothing is confirmed.
     */
    fun measuredHeight(): Float? {
        if (confirmedAtMillimetres.isEmpty()) return null
        val heights = confirmedAtMillimetres.values.toIntArray().apply { sort() }
        val span = 2 * toMillimetres(COVERAGE_SUPPORT_HEIGHT_METRES)
        var first = 0
        var bestFirst = 0
        var bestCount = 0
        for (last in heights.indices) {
            while (heights[last] - heights[first] > span) first++
            if (last - first + 1 > bestCount) {
                bestCount = last - first + 1
                bestFirst = first
            }
        }
        return heights[bestFirst + bestCount / 2] / 1000f
    }

    /**
     * Adds one frame of measurements: [count] world points in [points] (x, y, z triples) seen
     * from [camera] (x, y, z), against a surface at height [surfaceY].
     *
     * A point at the surface's height votes for the cell it lies in, unless [steep] marks it as
     * lying on a steep surface: a wall or the side of a cabinet passes through a table's height
     * too, and would otherwise confirm the table along it. [countsAgainst] is for raised
     * surfaces: a point further below than [COVERAGE_TOP_DEPTH_METRES] votes against the cell
     * where its line of sight crossed the surface's height (the camera saw through the surface
     * there), and one less far below is taken for the top where it is drawn. Each cell then counts
     * one frame for the side with more votes, so a burst of noisy pixels counts no more than a
     * single one; a cell with neither counts a frame of the top below the surface's height if it
     * was measured there.
     */
    fun observe(
        points: FloatArray,
        count: Int,
        camera: FloatArray,
        surfaceY: Float,
        countsAgainst: Boolean,
        steep: BooleanArray? = null,
    ) {
        val cameraAbove = camera[1] - surfaceY
        if (cameraAbove <= 0f) return // seen from below: not a surface to put things on
        frameVotes.clear()
        frameLow.clear()
        lastPointsAtHeight = 0
        lastSteepAtHeight = 0
        for (i in 0 until count) {
            val x = points[i * 3]
            val y = points[i * 3 + 1]
            val z = points[i * 3 + 2]
            val dx = x - camera[0]
            val dy = y - camera[1]
            val dz = z - camera[2]
            val tolerance = COVERAGE_TOLERANCE_METRES + COVERAGE_TOLERANCE_PER_METRE * sqrt(dx * dx + dy * dy + dz * dz)
            val height = y - surfaceY
            if (abs(height) <= tolerance) {
                lastPointsAtHeight++
                if (steep == null || !steep[i]) vote(cellKey(x, z), 1) else lastSteepAtHeight++
            } else if (countsAgainst && height < 0f) {
                if (height >= -COVERAGE_TOP_DEPTH_METRES) {
                    if (steep == null || !steep[i]) frameLow += cellKey(x, z)
                } else {
                    // Where the line of sight crossed the surface's height on its way down to the point.
                    val t = cameraAbove / (camera[1] - y)
                    vote(cellKey(camera[0] + dx * t, camera[2] + dz * t), -1)
                }
            }
        }
        var changed = false
        val surfaceMillimetres = toMillimetres(surfaceY)
        for ((key, votes) in frameVotes) {
            if (votes == 0) continue
            val packed = counts[key] ?: 0
            var seen = packed and 0xFFFF
            var seenThrough = packed ushr 16
            if (votes > 0) {
                seen = minOf(seen + 1, COVERAGE_MAX_FRAMES)
            } else {
                seenThrough = minOf(seenThrough + 1, COVERAGE_MAX_FRAMES)
                hasSeenThrough = true
            }
            setCounts(key, packed, seen or (seenThrough shl 16), if (votes > 0) surfaceMillimetres else null)
            changed = true
        }
        for (key in frameLow) {
            if ((frameVotes[key] ?: 0) != 0) continue // measured at the height, or seen through
            val low = seenLow[key] ?: 0
            if (low >= COVERAGE_MAX_FRAMES) continue
            seenLow[key] = low + 1
            changed = true
        }
        if (changed) version++
    }

    /**
     * Drops what measurements found below the surface (seen through it, or a soft top below its
     * height), keeping what they found at its height, once the plane is taken for a floor: below
     * a floor there are only reflections. Evidence from while it was taken for a raised surface,
     * or taken over from one ARCore merged into it (a piece of glossy floor ARCore first placed
     * 10–15 cm high), would otherwise keep cutting holes in it.
     */
    fun forgetBelow() {
        if (!hasSeenThrough && seenLow.isEmpty()) return
        if (hasSeenThrough) {
            hasSeenThrough = false
            val keys = counts.keys.toList()
            for (key in keys) {
                val packed = counts.getValue(key)
                if (packed ushr 16 != 0) setCounts(key, packed, packed and 0xFFFF, null)
            }
        }
        seenLow.clear()
        version++
    }

    /**
     * [coverageValue] of the cell containing (x, z) where the surface is drawn: frames that
     * measured its top below its height count as seen (see [COVERAGE_TOP_DEPTH_METRES]).
     */
    fun valueAt(x: Float, z: Float): Float = drawnValue(cellKey(x, z))

    private fun drawnValue(key: Long): Float {
        val packed = counts[key] ?: 0
        return coverageValue((packed and 0xFFFF) + (seenLow[key] ?: 0), packed ushr 16)
    }

    /** Takes over another coverage's evidence, e.g. when ARCore merges its plane into this one. */
    fun absorb(other: SurfaceCoverage) {
        if (other.counts.isEmpty() && other.seenLow.isEmpty()) return
        for ((key, theirs) in other.counts) {
            val mine = counts[key] ?: 0
            val seen = minOf((mine and 0xFFFF) + (theirs and 0xFFFF), COVERAGE_MAX_FRAMES)
            val seenThrough = minOf((mine ushr 16) + (theirs ushr 16), COVERAGE_MAX_FRAMES)
            if (seenThrough > 0) hasSeenThrough = true
            setCounts(key, mine, seen or (seenThrough shl 16), other.confirmedAtMillimetres[key])
        }
        for ((key, theirs) in other.seenLow) seenLow[key] = minOf((seenLow[key] ?: 0) + theirs, COVERAGE_MAX_FRAMES)
        version++
    }

    /**
     * Replaces a cell's counts ([before] to [after]), keeping [confirmedCells] up to date, and for
     * a confirmed cell the height it was measured at: [seenAtMillimetres] if it was measured now,
     * else the height already recorded. A cell confirmed without a known height (two merged
     * halves, neither confirmed on its own) supports no particular height.
     */
    private fun setCounts(key: Long, before: Int, after: Int, seenAtMillimetres: Int?) {
        counts[key] = after
        val wasConfirmed = valueOf(before) >= COVERAGE_DRAWN_VALUE
        val isConfirmed = valueOf(after) >= COVERAGE_DRAWN_VALUE
        if (isConfirmed != wasConfirmed) confirmedCells += if (isConfirmed) 1 else -1
        if (!isConfirmed) {
            confirmedAtMillimetres.remove(key)
        } else if (seenAtMillimetres != null) {
            confirmedAtMillimetres[key] = seenAtMillimetres
        }
    }

    /**
     * Writes [valueAt] for each cell of a [columns] x [rows] block, starting at the cell
     * containing ([minX], [minZ]), as bytes (0..255): row by row, x increasing along a row and
     * z from row to row.
     */
    fun rasterize(minX: Float, minZ: Float, columns: Int, rows: Int, out: ByteArray) {
        val firstColumn = cellIndex(minX)
        val firstRow = cellIndex(minZ)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val value = drawnValue(packKey(firstColumn + column, firstRow + row))
                out[row * columns + column] = (value * 255f + 0.5f).toInt().toByte()
            }
        }
    }

    private fun vote(key: Long, vote: Int) {
        frameVotes[key] = (frameVotes[key] ?: 0) + vote
    }

    private fun cellKey(x: Float, z: Float): Long = packKey(cellIndex(x), cellIndex(z))

    companion object {
        private fun valueOf(packed: Int): Float = coverageValue(packed and 0xFFFF, packed ushr 16)

        private fun toMillimetres(metres: Float): Int = (metres * 1000f).roundToInt()

        /** Index of the cell containing [coordinate] along one axis. */
        internal fun cellIndex(coordinate: Float): Int = floor(coordinate / COVERAGE_CELL_METRES).toInt()

        private fun packKey(column: Int, row: Int): Long = (column.toLong() shl 32) or (row.toLong() and 0xFFFFFFFFL)
    }
}

/**
 * World position of a depth-image pixel at ([u], [v]) (pixel indices) measuring [depth] metres
 * along the camera axis, written to [out] at [offset].
 *
 * [intrinsics] are the depth image's (fx, fy, cx, cy) in pixels. [cameraToWorld] is the camera's
 * column-major pose matrix in ARCore's convention: +x towards increasing image column, +y towards
 * decreasing image row, looking along -z.
 */
internal fun depthPixelToWorld(
    u: Int,
    v: Int,
    depth: Float,
    intrinsics: FloatArray,
    cameraToWorld: FloatArray,
    out: FloatArray,
    offset: Int,
) {
    depthPixelToCamera(u, v, depth, intrinsics, out, offset)
    val x = out[offset]
    val y = out[offset + 1]
    val z = out[offset + 2]
    val m = cameraToWorld
    out[offset] = m[0] * x + m[4] * y + m[8] * z + m[12]
    out[offset + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
    out[offset + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
}

/** Like [depthPixelToWorld], but in the camera's own frame (+x right, +y up, looking along -z). */
internal fun depthPixelToCamera(u: Int, v: Int, depth: Float, intrinsics: FloatArray, out: FloatArray, offset: Int) {
    out[offset] = (u + 0.5f - intrinsics[2]) * depth / intrinsics[0]
    out[offset + 1] = -(v + 0.5f - intrinsics[3]) * depth / intrinsics[1]
    out[offset + 2] = -depth
}
