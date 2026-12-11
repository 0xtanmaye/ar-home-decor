package com.arhomedecor.app.render

import kotlin.math.abs
import kotlin.math.hypot

/**
 * What a detected plane is taken to be. ARCore only reports orientation (upward, downward,
 * vertical); the rest is inferred from geometry by the rules in this file.
 */
enum class PlaneKind {
    FLOOR,

    /** Tables, beds and other upward-facing surfaces above the floor. */
    RAISED_SURFACE,
    WALL,
    CEILING,

    /**
     * A vertical plane on the side or front of a table or cabinet, or one too low to tell from
     * one (see [classifyVertical]): not drawn.
     */
    FURNITURE_SIDE,
}

/** Counts of planes currently shown, by kind. [walls] counts ARCore-detected walls only. */
data class PlaneCounts(
    val floors: Int = 0,
    val raisedSurfaces: Int = 0,
    val walls: Int = 0,
    val ceilings: Int = 0,
    val markedWalls: Int = 0,
    /** Vertical planes recognised as furniture sides and therefore hidden. */
    val furnitureSides: Int = 0,
)

/**
 * Upward-facing planes within this height of their local floor count as floor. ARCore often places
 * a distant piece of floor 10–15 cm too high, and after losing its place up to 20 cm off; depth
 * can't tell, as it reads a distant floor too high as well. Furniture is taller: seats, beds and
 * low tables start at about 35 cm. This is halfway between the two.
 */
internal const val FLOOR_TOLERANCE_METRES = 0.25f

/** Hysteresis: a floor must rise this far to become a raised surface... */
internal const val FLOOR_EXIT_METRES = 0.28f

/** ...and a raised surface must drop this low to become floor again. */
internal const val FLOOR_ENTER_METRES = 0.22f

/** Planes whose footprints come this close count as neighbours when finding the local floor. */
internal const val NEIGHBOUR_GAP_METRES = 1.0f

/**
 * A plane the camera has never been at least this high above is not a floor the user is
 * standing on: people scan with the phone at waist to eye height, so it is a table or similar.
 */
internal const val MIN_CAMERA_HEIGHT_ABOVE_FLOOR_METRES = 0.9f

/**
 * Measured depth supports an upward plane once it has confirmed at least this much of it (a patch
 * about 30 cm square: more than a few stray cells); see [localFloorReferences].
 */
internal const val MIN_CONFIRMED_AREA_SQUARE_METRES = 0.1f

/**
 * Footprint of an upward-facing plane: centre height and position, outline radius, and the area
 * measured depth has confirmed at its current height (see [SurfaceCoverage.confirmedAreaAt]).
 */
internal class HorizontalPlaneInfo(
    val y: Float,
    val x: Float,
    val z: Float,
    val radius: Float,
    val confirmedArea: Float = 0f,
)

/**
 * For each plane, the index of the plane that is its local floor.
 *
 * ARCore labels every upward-facing surface the same way (floor, table, bed), so each plane's
 * floor is the lowest upward plane among its neighbours (including itself). Looking only
 * nearby matters: another room's floor can sit lower, through a real step or slight drift,
 * and must not turn this room's floor into a "raised surface".
 *
 * ARCore can also place a plane at the wrong height: after losing its place and recovering, it
 * has made new pieces of floor 10–20 cm below the floor it had already found, and moved older
 * pieces by as much. Measured depth tells them apart: it finds the real floor widely at its
 * height, and a misplaced piece below it only in scattered spots (a glossy floor's reflections
 * appear below it). So where measured depth supports some of a plane's neighbours, a lower one is
 * only taken as its floor if depth supports it at least as well as the plane itself; otherwise
 * it still classifies itself, but doesn't turn a well-measured floor into a raised surface. The
 * floor beside a bed or table is normally the better measured of the two; until it is (a bed
 * scanned before the floor next to it), the bed is judged by the camera's height alone (see
 * [classifyUpward]). Without depth, the lowest neighbour is used.
 */
internal fun localFloorReferences(planes: List<HorizontalPlaneInfo>, neighbourGap: Float = NEIGHBOUR_GAP_METRES): IntArray =
    IntArray(planes.size) { i ->
        val plane = planes[i]
        val neighbours = planes.indices.filter { j ->
            j == i || plane.gapTo(planes[j]) <= neighbourGap
        }
        val depthSupported = neighbours.any { planes[it].confirmedArea >= MIN_CONFIRMED_AREA_SQUARE_METRES }
        var lowest = i
        for (j in neighbours) {
            if (depthSupported && j != i && !planes[j].canBeFloorOf(plane)) continue
            if (planes[j].y < planes[lowest].y) lowest = j
        }
        lowest
    }

/** Horizontal distance between the two planes' outlines, taken as circles (negative: they overlap). */
private fun HorizontalPlaneInfo.gapTo(other: HorizontalPlaneInfo): Float =
    hypot(x - other.x, z - other.z) - radius - other.radius

/** Whether measured depth supports this plane well enough to be [other]'s floor (see [localFloorReferences]). */
private fun HorizontalPlaneInfo.canBeFloorOf(other: HorizontalPlaneInfo): Boolean =
    confirmedArea >= MIN_CONFIRMED_AREA_SQUARE_METRES && confirmedArea >= other.confirmedArea

/**
 * Floor or raised surface, from the plane's height above its local floor. [wasFloor] (the
 * previous classification, null for a new plane) adds hysteresis so a plane near the
 * threshold doesn't flicker between the two.
 *
 * The lowest plane nearby is not necessarily a floor: it may be a desk seen before the floor
 * around it, and then the desk's other pieces would count as floor too. [floorMaxCameraHeight],
 * the highest the camera has been above that local floor plane, settles it (see
 * [MIN_CAMERA_HEIGHT_ABOVE_FLOOR_METRES]).
 */
internal fun classifyUpward(
    planeY: Float,
    localFloorY: Float,
    wasFloor: Boolean?,
    floorMaxCameraHeight: Float = Float.MAX_VALUE,
): PlaneKind {
    if (floorMaxCameraHeight < MIN_CAMERA_HEIGHT_ABOVE_FLOOR_METRES) return PlaneKind.RAISED_SURFACE
    val threshold = when (wasFloor) {
        true -> FLOOR_EXIT_METRES
        false -> FLOOR_ENTER_METRES
        null -> FLOOR_TOLERANCE_METRES
    }
    return if (planeY - localFloorY <= threshold) PlaneKind.FLOOR else PlaneKind.RAISED_SURFACE
}

/** A floor this far from where depth had measured it has slid, not been refined (see [FloorSlide]). */
internal const val FLOOR_SLIDE_METRES = 0.1f

/**
 * Whether a floor that ARCore moved after losing its place is still where depth had measured it.
 *
 * When ARCore finds its place again it can slide a floor 10–25 cm away from the real one within
 * seconds. It can also move its whole map by as much, camera included, and then the floor really
 * is at the new height. Only what is measured now tells the two apart, so the latest measured
 * points vote for the height they lie nearer to: the old one or ARCore's. Smaller moves are
 * ARCore's normal refinements, which are better than depth's own error on glossy floors.
 */
internal class FloorSlide {
    private var votesForMeasured = 0f
    private var votesForArCore = 0f

    /** Whether the floor is to be kept at the height it was measured at. */
    var held = false
        private set

    /** Adds a frame of [points] (x, y, z triples; those marked [steep] are not floor). */
    fun observe(points: FloatArray, count: Int, steep: BooleanArray, measuredY: Float, arCoreY: Float) {
        votesForMeasured *= VOTE_KEPT_PER_FRAME
        votesForArCore *= VOTE_KEPT_PER_FRAME
        val heights = minOf(measuredY, arCoreY) - FLOOR_SLIDE_METRES..maxOf(measuredY, arCoreY) + FLOOR_SLIDE_METRES
        for (i in 0 until count) {
            val y = points[i * 3 + 1]
            if (steep[i] || y !in heights) continue
            if (abs(y - measuredY) < abs(y - arCoreY)) votesForMeasured++ else votesForArCore++
        }
        if (votesForMeasured + votesForArCore < MIN_VOTES) return // the floor is hardly in view
        held = votesForMeasured > votesForArCore * (if (held) 1f else CLEAR_MAJORITY)
    }

    fun describe(): String = "votes=${votesForMeasured.toInt()}:${votesForArCore.toInt()}"

    private companion object {
        /** Depth is measured about 10 times a second, so votes fade within a second or two. */
        const val VOTE_KEPT_PER_FRAME = 0.9f
        const val MIN_VOTES = 200f

        /** To start keeping the floor; a floor that really slid gets hardly any votes at its new height. */
        const val CLEAR_MAJORITY = 4f
    }
}

/**
 * For each plane, the index of the one at whose height it is shown. That is itself, except for a
 * piece of floor beside a larger one ([areas]) that it was judged to belong to: a home's floor is
 * level, so of two heights at most one is right, and ARCore places the larger piece better.
 */
internal fun floorLevels(planes: List<HorizontalPlaneInfo>, areas: FloatArray, kinds: List<PlaneKind>): IntArray {
    val levels = IntArray(planes.size) { i ->
        if (kinds[i] != PlaneKind.FLOOR) return@IntArray i
        planes.indices.filter { j ->
            j != i && kinds[j] == PlaneKind.FLOOR && areas[j] > areas[i] &&
                abs(planes[j].y - planes[i].y) <= FLOOR_EXIT_METRES && planes[i].gapTo(planes[j]) <= NEIGHBOUR_GAP_METRES
        }.maxByOrNull { areas[it] } ?: i
    }
    // The larger piece may itself belong to a still larger one; areas only grow along the way.
    for (i in levels.indices) while (levels[levels[i]] != levels[i]) levels[i] = levels[levels[i]]
    return levels
}

/** Pieces of a surface within this height of a larger plane covering them are redundant... */
internal const val REDUNDANT_HEIGHT_METRES = 0.05f

/** ...when their centre lies inside that plane's outline or this close to it. */
internal const val REDUNDANT_GAP_METRES = 0.1f

/** An upward-facing plane in world space: height, centre (x, z), area and outline ((x, z) pairs). */
internal class UpwardFootprint(val y: Float, val x: Float, val z: Float, val area: Float, val outline: FloatArray)

/**
 * Indices of planes that lie within a larger plane of the same kind at the same height. ARCore
 * often starts a new plane on part of a surface it already tracks and merges the two a few
 * seconds later; drawing both meanwhile shows overlapping, misaligned grids.
 */
internal fun redundantPlanes(planes: List<UpwardFootprint>, kinds: List<PlaneKind>): Set<Int> =
    planes.indices.filterTo(HashSet()) { i ->
        val piece = planes[i]
        planes.indices.any { j ->
            val other = planes[j]
            j != i && kinds[j] == kinds[i] && other.area > piece.area &&
                abs(other.y - piece.y) <= REDUNDANT_HEIGHT_METRES &&
                distanceToPolygon(piece.x, piece.z, other.outline) <= REDUNDANT_GAP_METRES
        }
    }

/** Area of a simple polygon ((x, z) pairs), by the shoelace formula. */
internal fun polygonArea(polygon: FloatArray): Float {
    val count = polygon.size / 2
    var twiceArea = 0f
    for (i in 0 until count) {
        val j = (i + 1) % count
        twiceArea += polygon[i * 2] * polygon[j * 2 + 1] - polygon[j * 2] * polygon[i * 2 + 1]
    }
    return abs(twiceArea) / 2f
}

/**
 * A furniture side's top edge rises at most this far above the raised surface it belongs to
 * (ARCore's estimates of the two heights differ a little)...
 */
internal const val FURNITURE_MAX_RISE_METRES = 0.15f

/** ...hangs at least this far below it... */
internal const val FURNITURE_MIN_DROP_METRES = 0.15f

/** ...and is horizontally this close to the surface's outline. */
internal const val FURNITURE_MAX_GAP_METRES = 0.4f

/** Looser limits for a plane already recognised as a furniture side, so it doesn't flicker. */
internal const val FURNITURE_MAX_RISE_KEEP_METRES = 0.25f
internal const val FURNITURE_MAX_GAP_KEEP_METRES = 0.6f

/**
 * ARCore vertical planes whose top is lower than this above the floor are not shown as walls:
 * at that height they are usually the side of a bed, desk or cabinet, often found before the
 * top surface that would identify it. Walls continue higher; ARCore extends a wall plane upwards
 * as it sees more of it, and walls are marked by hand where it can't.
 */
internal const val MIN_WALL_TOP_ABOVE_FLOOR_METRES = 1.0f

/**
 * Wall or furniture side, for an ARCore vertical plane. [floorY] is the height of the floor near
 * it, or null if unknown.
 */
internal fun classifyVertical(
    side: VerticalPlaneExtent,
    raised: List<RaisedFootprint>,
    floorY: Float?,
    wasFurnitureSide: Boolean,
): PlaneKind {
    val tooLow = floorY != null && side.topY - floorY < MIN_WALL_TOP_ABOVE_FLOOR_METRES
    return if (tooLow || isFurnitureSide(side, raised, wasFurnitureSide)) PlaneKind.FURNITURE_SIDE else PlaneKind.WALL
}

/**
 * A vertical plane in world space: its lowest and highest points, and the two ends of its
 * horizontal extent as (x, z).
 */
internal class VerticalPlaneExtent(
    val bottomY: Float,
    val topY: Float,
    val endA: FloatArray,
    val endB: FloatArray,
)

/** A raised surface's height and its outline in world space, as (x, z) pairs. */
internal class RaisedFootprint(val y: Float, val outline: FloatArray)

/**
 * Whether a vertical plane is the side or front of a table, desk or cabinet rather than a wall:
 * it is beside a raised surface, hangs down below it, and doesn't rise above it. ARCore finds
 * such panels as readily as walls (they are often more textured than plain walls), but they are
 * not surfaces anyone would paint.
 *
 * Its top needn't reach the surface's height: a desk's drawers or a cabinet's doors often start
 * well below the top's front edge, and ARCore may only have found part of a panel so far.
 * Whatever is beside a table and entirely below its top is furniture, or wall hidden under it;
 * walls continue above furniture, and ARCore extends a wall plane upwards as it sees more of it.
 */
internal fun isFurnitureSide(side: VerticalPlaneExtent, raised: List<RaisedFootprint>, wasFurnitureSide: Boolean): Boolean {
    val maxRise = if (wasFurnitureSide) FURNITURE_MAX_RISE_KEEP_METRES else FURNITURE_MAX_RISE_METRES
    val maxGap = if (wasFurnitureSide) FURNITURE_MAX_GAP_KEEP_METRES else FURNITURE_MAX_GAP_METRES
    return raised.any { surface ->
        side.topY - surface.y <= maxRise &&
            surface.y - side.bottomY >= FURNITURE_MIN_DROP_METRES &&
            segmentDistanceToPolygon(side.endA, side.endB, surface.outline) <= maxGap
    }
}

/**
 * Shortest horizontal distance between the segment [a]–[b] and a polygon ((x, z) pairs), or 0
 * if they touch. Sampling the segment is enough here: furniture sides are at most a few metres
 * wide and the answer is compared with a tolerance of tens of centimetres.
 */
internal fun segmentDistanceToPolygon(a: FloatArray, b: FloatArray, polygon: FloatArray): Float {
    val samples = 8
    var best = Float.MAX_VALUE
    for (i in 0..samples) {
        val t = i.toFloat() / samples
        val distance = distanceToPolygon(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, polygon)
        if (distance < best) best = distance
    }
    return best
}

/** Distance from (x, z) to a simple polygon ((x, z) pairs): 0 inside, else to the nearest edge. */
internal fun distanceToPolygon(x: Float, z: Float, polygon: FloatArray): Float {
    val count = polygon.size / 2
    if (count < 3) return Float.MAX_VALUE
    var inside = false
    var nearest = Float.MAX_VALUE
    var j = count - 1
    for (i in 0 until count) {
        val xi = polygon[i * 2]
        val zi = polygon[i * 2 + 1]
        val xj = polygon[j * 2]
        val zj = polygon[j * 2 + 1]
        // Even-odd rule: count edges crossed by a ray from the point towards +x.
        if ((zi > z) != (zj > z) && x < (xj - xi) * (z - zi) / (zj - zi) + xi) inside = !inside
        nearest = minOf(nearest, distanceToSegment(x, z, xi, zi, xj, zj))
        j = i
    }
    return if (inside) 0f else nearest
}

private fun distanceToSegment(x: Float, z: Float, x1: Float, z1: Float, x2: Float, z2: Float): Float {
    val dx = x2 - x1
    val dz = z2 - z1
    val lengthSquared = dx * dx + dz * dz
    val t = if (lengthSquared > 0f) (((x - x1) * dx + (z - z1) * dz) / lengthSquared).coerceIn(0f, 1f) else 0f
    return hypot(x - (x1 + t * dx), z - (z1 + t * dz))
}
