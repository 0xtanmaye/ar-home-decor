package com.arhomedecor.app.ar

import com.arhomedecor.app.render.ManualWall
import com.arhomedecor.app.render.RawDepthPoints
import com.arhomedecor.app.render.UP
import com.arhomedecor.app.render.distanceToPolygon
import com.arhomedecor.app.render.dot
import com.arhomedecor.app.render.movedAlongNormal
import com.google.ar.core.Plane

/**
 * Measures how far walls are from the real walls, from measured (raw) depth: the points on steep
 * surfaces over each wall, from half a metre behind it up to the camera. The median gap along the
 * wall's normal is reported for each wall: positive means the wall stands in front of the real one.
 *
 * Measured points only: the smoothed depth image fills in plain areas from what surrounds them,
 * and on a plain wall that is often furniture standing in front of it. In one recording it put a
 * marked wall 10–16 cm in front of the real one where measured points gave 3–7 cm.
 */
class WallDepthProbe {
    /** Walls marked by hand, over their whole rectangle. */
    fun measure(points: RawDepthPoints, walls: List<ManualWall>): Map<ManualWall, FloorDepthProbe.Result> {
        val result = HashMap<ManualWall, FloorDepthProbe.Result>()
        for (wall in walls) {
            val pose = wall.pose()
            // The outline is a rectangle (u along the wall, v up): corners 0 and 2 are opposite.
            val outline = wall.outline
            val fit = fitWall(
                points.points, points.steep, points.count, points.cameraPosition,
                pose.translation, pose.rotateVector(wall.normal), pose.rotateVector(wall.alongWall), UP,
            ) { u, v -> u in outline[0]..outline[4] && v in outline[1]..outline[5] }
            fit?.let { result[wall] = it }
        }
        return result
    }

    /**
     * Walls ARCore detected, over the outline it detected each in, each moved by its correction so
     * far ([corrections]: metres along its normal, as [ManualWall.depthCorrectionMetres]).
     */
    fun measureDetected(points: RawDepthPoints, planes: List<Plane>, corrections: Map<Plane, Float>): Map<Plane, FloorDepthProbe.Result> {
        val result = HashMap<Plane, FloorDepthProbe.Result>()
        for (plane in planes) {
            val pose = plane.centerPose.movedAlongNormal(corrections[plane] ?: 0f)
            val polygon = plane.polygon
            val outline = FloatArray(polygon.remaining()) { polygon.get(it) }
            // ARCore's outline is (x, z) in the plane's frame, whose y axis is the normal.
            val fit = fitWall(
                points.points, points.steep, points.count, points.cameraPosition,
                pose.translation, pose.rotateVector(UP), pose.rotateVector(X_AXIS), pose.rotateVector(Z_AXIS),
            ) { u, v -> distanceToPolygon(u, v, outline) == 0f }
            fit?.let { result[plane] = it }
        }
        return result
    }

    private companion object {
        val X_AXIS = floatArrayOf(1f, 0f, 0f)
        val Z_AXIS = floatArrayOf(0f, 0f, 1f)
    }
}

/**
 * [robustFit] of the gaps between a wall through [origin] facing along [normal] and the first
 * [count] measured [points] (x, y, z triples) that lie on steep surfaces ([steep]) over it: where
 * their coordinates along [axisU] and [axisV] from [origin] are [inside] its outline. Only points
 * between half a metre behind the wall and the [camera] count.
 */
internal inline fun fitWall(
    points: FloatArray,
    steep: BooleanArray,
    count: Int,
    camera: FloatArray,
    origin: FloatArray,
    normal: FloatArray,
    axisU: FloatArray,
    axisV: FloatArray,
    inside: (u: Float, v: Float) -> Boolean,
): FloorDepthProbe.Result? {
    val d = FloatArray(3)
    d[0] = camera[0] - origin[0]
    d[1] = camera[1] - origin[1]
    d[2] = camera[2] - origin[2]
    val cameraOffset = dot(d, normal)
    val offsets = ArrayList<Float>()
    for (i in 0 until count) {
        if (!steep[i]) continue
        d[0] = points[i * 3] - origin[0]
        d[1] = points[i * 3 + 1] - origin[1]
        d[2] = points[i * 3 + 2] - origin[2]
        if (!inside(dot(d, axisU), dot(d, axisV))) continue
        val offset = -dot(d, normal)
        if (offset < -cameraOffset || offset > INLIER_LIMIT_METRES * 2) continue
        offsets += offset
    }
    return robustFit(offsets)
}
