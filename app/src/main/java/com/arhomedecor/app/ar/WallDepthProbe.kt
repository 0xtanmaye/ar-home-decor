package com.arhomedecor.app.ar

import com.arhomedecor.app.render.ManualWall
import com.arhomedecor.app.render.RawDepthPoints
import com.arhomedecor.app.render.UP
import com.arhomedecor.app.render.dot

/**
 * Measures how far marked walls are from the real walls, from measured (raw) depth: the points on
 * steep surfaces within each wall's rectangle, from half a metre behind it up to the camera. The
 * median gap along the wall's normal is reported for each wall: positive means the marked wall
 * stands in front of the real one.
 *
 * Measured points only: the smoothed depth image fills in plain areas from what surrounds them,
 * and on a plain wall that is often furniture standing in front of it. In one recording it put a
 * marked wall 10–16 cm in front of the real one where measured points gave 3–7 cm.
 */
class WallDepthProbe {
    fun measure(points: RawDepthPoints, walls: List<ManualWall>): Map<ManualWall, FloorDepthProbe.Result> {
        val result = HashMap<ManualWall, FloorDepthProbe.Result>()
        val camera = points.cameraPosition
        val d = FloatArray(3)
        for (wall in walls) {
            val pose = wall.pose()
            val origin = pose.translation
            val normal = pose.rotateVector(wall.normal)
            val along = pose.rotateVector(wall.alongWall)
            // The outline is a rectangle (u along the wall, v up): corners 0 and 2 are opposite.
            val outline = wall.outline
            d[0] = camera[0] - origin[0]
            d[1] = camera[1] - origin[1]
            d[2] = camera[2] - origin[2]
            val cameraOffset = dot(d, normal)
            val offsets = ArrayList<Float>()
            for (i in 0 until points.count) {
                if (!points.steep[i]) continue
                d[0] = points.points[i * 3] - origin[0]
                d[1] = points.points[i * 3 + 1] - origin[1]
                d[2] = points.points[i * 3 + 2] - origin[2]
                if (dot(d, along) !in outline[0]..outline[4] || dot(d, UP) !in outline[1]..outline[5]) continue
                val offset = -dot(d, normal)
                if (offset < -cameraOffset || offset > INLIER_LIMIT_METRES * 2) continue
                offsets += offset
            }
            robustFit(offsets)?.let { result[wall] = it }
        }
        return result
    }
}
