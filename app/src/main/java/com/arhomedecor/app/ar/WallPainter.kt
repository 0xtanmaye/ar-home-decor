package com.arhomedecor.app.ar

import android.util.Log
import com.arhomedecor.app.render.ArRenderer
import com.arhomedecor.app.render.ManualWall
import com.arhomedecor.app.render.PaintColor
import com.arhomedecor.app.render.PaintPattern
import com.arhomedecor.app.render.UP
import com.arhomedecor.app.render.WallPaint
import com.arhomedecor.app.render.dot
import com.arhomedecor.app.render.intersectRayPlane
import com.arhomedecor.app.render.movedAlongNormal
import com.arhomedecor.app.render.wallOutline
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Paints the wall the user taps, and keeps track of each painted wall's real colour, which
 * changes as the camera adjusts to the light.
 */
class WallPainter(private val renderer: ArRenderer) {
    private var lastColorNanos = 0L

    /**
     * Paints the wall at ([x], [y]): one in [walls] (marked or painted before), one ARCore
     * detected, or one that depth sees there; a new wall is added to [walls]. Returns false if
     * there is no wall.
     */
    fun paint(
        session: Session, frame: Frame, view: ScreenView, x: Float, y: Float, width: Int, height: Int,
        walls: MutableList<ManualWall>, detectedCorrections: Map<Plane, Float>, color: PaintColor, pattern: PaintPattern,
    ): Boolean {
        val seen = depthAt(x, y)?.let { view.pointAt(x, y, it) }
        val known = walls.filter { it.anchor.trackingState == TrackingState.TRACKING }
            .mapNotNull { wall -> hitOn(wall, view, x, y, seen)?.let { wall to it } }
            .minByOrNull { it.second }?.first
        val found = if (known != null) null else {
            (wallFromPlane(frame, view, x, y, width, height, seen, detectedCorrections) ?: wallFromDepth(view, x, y))
                ?.let { aligned(it, view, x, y) }
        }
        if (known == null && found == null) {
            Log.i(TAG, "no wall at the tap: depth=${depthAt(x, y)} detectedWalls=${renderer.detectedWalls.size}")
            return false
        }

        val around = FloatArray(50) { i -> if (i % 2 == 0) x + (i / 2 % 5 - 2) * 0.012f else y + (i / 2 / 5 - 2) * 0.006f }
        val colors = cameraColors(frame, around, width, height)
        if (colors.isEmpty()) return false
        val wallColor = medianColor(colors)
        if (known != null) {
            known.paint = WallPaint(color, pattern, wallColor, ownsWall = known.paint?.ownsWall ?: false)
        } else {
            walls += createWall(session, view, found!!).apply { paint = WallPaint(color, pattern, wallColor, ownsWall = true) }
        }
        Log.i(
            TAG,
            String.format(
                Locale.US, "painted %s wall %s %s, its colour %.3f %.3f %.3f",
                if (known != null) "known" else found!!.source, color.name, pattern, wallColor[0], wallColor[1], wallColor[2],
            ),
        )
        return true
    }

    /** Distance to [wall] at ([x], [y]), or null if it isn't there or depth [seen] is elsewhere. */
    private fun hitOn(wall: ManualWall, view: ScreenView, x: Float, y: Float, seen: FloatArray?): Float? {
        val pose = wall.pose()
        val normal = pose.rotateVector(wall.normal)
        val distance = intersectRayPlane(view.origin, view.ray(x, y), pose.translation, normal) ?: return null
        val hit = view.pointAt(x, y, distance)
        val fromBase = FloatArray(3) { hit[it] - pose.translation[it] }
        val along = dot(fromBase, pose.rotateVector(wall.alongWall))
        if (along !in wall.outline[0]..wall.outline[4] || fromBase[1] !in wall.outline[1]..wall.outline[5]) return null
        if (seen != null && abs(dot(FloatArray(3) { seen[it] - hit[it] }, normal)) > SAME_WALL_METRES) return null
        return distance
    }

    private class FoundWall(val point: FloatArray, val along: FloatArray, val source: String)

    /**
     * The wall ARCore detected at ([x], [y]), or one whose plane passes through what depth sees
     * there: a real wall goes on past the textured part that ARCore outlined.
     */
    private fun wallFromPlane(
        frame: Frame, view: ScreenView, x: Float, y: Float, width: Int, height: Int, seen: FloatArray?, corrections: Map<Plane, Float>,
    ): FoundWall? {
        val tapped = frame.hitTest(x * width, y * height).mapNotNull { it.trackable as? Plane }
        var best: FoundWall? = null
        var bestGap = Float.MAX_VALUE
        for (plane in renderer.detectedWalls) {
            if (seen == null && plane !in tapped) continue
            val pose = plane.centerPose.movedAlongNormal(corrections[plane] ?: 0f)
            val normal = pose.rotateVector(UP)
            val distance = intersectRayPlane(view.origin, view.ray(x, y), pose.translation, normal) ?: continue
            val point = view.pointAt(x, y, distance)
            val gap = if (seen == null) 0f else abs(dot(FloatArray(3) { seen[it] - point[it] }, normal))
            if (gap > (if (plane in tapped) SAME_WALL_METRES else BEYOND_OUTLINE_METRES) || gap >= bestGap) continue
            val length = hypot(normal[0], normal[2])
            best = FoundWall(point, floatArrayOf(-normal[2] / length, 0f, normal[0] / length), "detected")
            bestGap = gap
        }
        return best
    }

    /**
     * Fits an upright wall to what depth sees around the tap: widely, which gives its direction
     * best, or else close by, where less of what stands around the wall gets in.
     */
    private fun wallFromDepth(view: ScreenView, x: Float, y: Float): FoundWall? {
        val line = fitAround(view, x, y, 0.3f, 0.1f) ?: fitAround(view, x, y, 0.15f, 0.06f) ?: return null
        val normal = floatArrayOf(-line.along[2], 0f, line.along[0])
        val distance = intersectRayPlane(view.origin, view.ray(x, y), line.point, normal) ?: return null
        return FoundWall(view.pointAt(x, y, distance), line.along, "measured")
    }

    /** The wall within ([reachX], [reachY]) of the tap, in screen fractions, if most of that is one. */
    private fun fitAround(view: ScreenView, x: Float, y: Float, reachX: Float, reachY: Float): WallLine? {
        val points = ArrayList<FloatArray>()
        for (row in -8..8) for (column in -10..10) {
            val px = x + column * reachX / 10
            val py = y + row * reachY / 8
            if (px !in 0f..1f || py !in 0f..1f) continue
            depthAt(px, py)?.let { points += view.pointAt(px, py, it) }
        }
        val line = fitUprightWall(points)
        val share = line?.share ?: 0f
        Log.i(TAG, String.format(Locale.US, "%.0f%% of %d points around the tap on a wall", share * 100, points.size))
        return line.takeIf { share >= MIN_WALL_SHARE }
    }

    /**
     * [found], turned and moved to fit all of the wall that depth sees on the screen: the little
     * around the tap, or the part ARCore outlined, gives the wall's direction only roughly, and
     * paint would leave the real wall a metre or two further along.
     */
    private fun aligned(found: FoundWall, view: ScreenView, x: Float, y: Float): FoundWall {
        val lowest = (renderer.floorY ?: -Float.MAX_VALUE) + 0.15f // the floor is not the wall
        val points = ArrayList<FloatArray>()
        for (row in 0 until 40) for (column in 0 until 24) {
            val px = (column + 0.5f) / 24
            val py = (row + 0.5f) / 40
            val depth = depthAt(px, py) ?: continue
            view.pointAt(px, py, depth).takeIf { it[1] > lowest }?.let { points += it }
        }
        val line = alignWall(WallLine(found.point, found.along, 1f), points)
        val normal = floatArrayOf(-line.along[2], 0f, line.along[0])
        val distance = intersectRayPlane(view.origin, view.ray(x, y), line.point, normal) ?: return found
        val turned = Math.toDegrees(acos(abs(dot(line.along, found.along)).coerceAtMost(1f)).toDouble())
        Log.i(TAG, String.format(Locale.US, "aligned the %s wall to %d points: turned %.1f degrees", found.source, points.size, turned))
        return FoundWall(view.pointAt(x, y, distance), line.along, found.source)
    }

    private fun createWall(session: Session, view: ScreenView, found: FoundWall): ManualWall {
        val floorY = renderer.floorY ?: (view.origin[1] - TYPICAL_CAMERA_HEIGHT_METRES)
        var normal = floatArrayOf(-found.along[2], 0f, found.along[0])
        if (dot(FloatArray(3) { view.origin[it] - found.point[it] }, normal) < 0) normal = FloatArray(3) { -normal[it] }
        // Generous: depth trims it at the corners of the room. Without depth, stay near the tap.
        val halfLength = if (renderer.depth.available) 4f else 1.2f
        val height = renderer.ceilingY?.let { it - floorY }?.takeIf { it in 2f..4f } ?: TYPICAL_ROOM_HEIGHT_METRES
        val anchor = session.createAnchor(Pose.makeTranslation(found.point[0], floorY, found.point[2]))
        return ManualWall(anchor, found.along, normal, wallOutline(halfLength, 0f, height))
    }

    /**
     * Follows each painted wall's real colour: the camera's exposure and white balance change as
     * it looks around, and the wall has to be recognised by its colour in every image.
     */
    fun updateColors(frame: Frame, view: ScreenView, width: Int, height: Int, walls: List<ManualWall>, nowNanos: Long) {
        if (nowNanos - lastColorNanos < COLOR_INTERVAL_NANOS) return
        lastColorNanos = nowNanos
        for (wall in walls) {
            val paint = wall.paint ?: continue
            if (wall.anchor.trackingState != TrackingState.TRACKING) continue
            val pose = wall.pose()
            val along = pose.rotateVector(wall.alongWall)
            val onScreen = ArrayList<Float>()
            for (column in 0..32) for (row in 1..9) {
                val u = wall.outline[0] + (wall.outline[4] - wall.outline[0]) * column / 32
                val v = wall.outline[5] * row / 10
                val point = FloatArray(3) { pose.translation[it] + along[it] * u + UP[it] * v }
                val (px, py, distance) = view.project(point) ?: continue
                if (px !in 0f..1f || py !in 0f..1f) continue
                val real = depthAt(px, py)
                if (real != null && abs(real - distance) > SAME_WALL_METRES) continue
                onScreen += px
                onScreen += py
            }
            if (onScreen.isEmpty()) continue
            val colors = cameraColors(frame, onScreen.toFloatArray(), width, height).filter { looksLike(it, paint.wallColor) }
            if (colors.size < MIN_COLOR_SAMPLES) continue
            val now = medianColor(colors)
            paint.wallColor = FloatArray(3) { paint.wallColor[it] + COLOR_SMOOTHING * (now[it] - paint.wallColor[it]) }
        }
    }

    /** Real depth in metres at a position on the screen, or null where it isn't known. */
    private fun depthAt(x: Float, y: Float): Float? {
        val m = renderer.ndcToUv
        val ndcX = 2 * x - 1
        val ndcY = 1 - 2 * y
        return renderer.depth.depthAt(m[0] * ndcX + m[1] * ndcY + m[2], m[3] * ndcX + m[4] * ndcY + m[5]).takeIf { it > 0f }
    }

    private companion object {
        const val TAG = "ArPaint"

        /** Depth on a plain wall can be off by 10–20 cm (see WallCorrection). */
        const val SAME_WALL_METRES = 0.35f

        /** Closer, where only the plane's continuation says that it is the same wall. */
        const val BEYOND_OUTLINE_METRES = 0.2f
        const val TYPICAL_CAMERA_HEIGHT_METRES = 1.4f
        const val TYPICAL_ROOM_HEIGHT_METRES = 3f
        const val COLOR_INTERVAL_NANOS = 200_000_000L
        const val COLOR_SMOOTHING = 0.3f
        const val MIN_COLOR_SAMPLES = 8
    }
}

/** Depth on a plain wall ripples by a few centimetres. */
private const val WALL_LINE_METRES = 0.06f

/** Wider, to take in a wall whose direction is still a few degrees off. */
private const val WALL_ALIGN_METRES = 0.1f

/**
 * A line on the floor plan: the foot of an upright wall, with its horizontal unit direction, and
 * the share of the points it was fitted to that lie on it.
 */
internal class WallLine(val point: FloatArray, val along: FloatArray, val share: Float)

/** Below this, what surrounds the tap is not clearly one wall. */
private const val MIN_WALL_SHARE = 0.5f

/**
 * The upright wall that most of the world-space [points] lie on, or null if there is none: seen
 * from above, a wall's points form a line, while a floor's or a piled-up bed's spread out.
 */
internal fun fitUprightWall(points: List<FloatArray>): WallLine? {
    if (points.size < 40) return null
    val random = Random(1) // the same points always give the same wall
    var best = emptyList<FloatArray>()
    repeat(60) {
        val a = points[random.nextInt(points.size)]
        val b = points[random.nextInt(points.size)]
        val length = hypot(b[0] - a[0], b[2] - a[2])
        if (length < 0.1f) return@repeat
        val nx = -(b[2] - a[2]) / length
        val nz = (b[0] - a[0]) / length
        val near = points.filter { abs((it[0] - a[0]) * nx + (it[2] - a[2]) * nz) < WALL_LINE_METRES }
        if (near.size > best.size) best = near
    }
    if (best.isEmpty() || best.maxOf { it[1] } - best.minOf { it[1] } < 0.15f) return null // an edge, not a wall
    return lineThrough(best, best.size / points.size.toFloat())
}

/** [line] fitted again, a few times, to those of the [points] that lie near it. */
internal fun alignWall(line: WallLine, points: List<FloatArray>): WallLine {
    var aligned = line
    repeat(4) {
        val near = points.filter {
            val dx = it[0] - aligned.point[0]
            val dz = it[2] - aligned.point[2]
            abs(dz * aligned.along[0] - dx * aligned.along[2]) < WALL_ALIGN_METRES
        }
        if (near.size < 40) return aligned
        aligned = lineThrough(near, near.size / points.size.toFloat())
    }
    return aligned
}

/** The line through the [points] seen from above, along their greatest spread. */
private fun lineThrough(points: List<FloatArray>, share: Float): WallLine {
    val cx = points.map { it[0] }.average()
    val cz = points.map { it[2] }.average()
    var xx = 0.0
    var xz = 0.0
    var zz = 0.0
    for (p in points) {
        xx += (p[0] - cx) * (p[0] - cx)
        xz += (p[0] - cx) * (p[2] - cz)
        zz += (p[2] - cz) * (p[2] - cz)
    }
    val angle = 0.5 * Math.atan2(2 * xz, xx - zz)
    return WallLine(
        floatArrayOf(cx.toFloat(), 0f, cz.toFloat()),
        floatArrayOf(Math.cos(angle).toFloat(), 0f, Math.sin(angle).toFloat()),
        share,
    )
}
