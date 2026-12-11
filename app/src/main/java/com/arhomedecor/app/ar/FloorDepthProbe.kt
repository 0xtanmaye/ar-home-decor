package com.arhomedecor.app.ar

import com.arhomedecor.app.render.DepthTexture
import com.google.ar.core.Camera
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import kotlin.math.abs

/**
 * Measures how far the detected floor plane is from the real floor seen in the depth image.
 *
 * A grid of screen points is hit-tested against the floor plane; for each hit, the depth image
 * says where the real surface is along the same camera ray. The median vertical gap is reported:
 * positive means the plane sits above the real floor.
 */
class FloorDepthProbe {
    /**
     * [offsetMetres] is the median over [samples] inlier samples; [inlierFraction] is the share
     * of all samples that were inliers (the rest saw something in front of, or far behind, the
     * plane: furniture, people, reflections).
     */
    data class Result(val offsetMetres: Float, val samples: Int, val inlierFraction: Float)

    private var viewWidth = 0
    private var viewHeight = 0
    private var viewPoints = FloatArray(0)
    private var texturePoints = FloatArray(0)

    fun measure(frame: Frame, camera: Camera, depth: DepthTexture, floorY: Float, width: Int, height: Int): Result? {
        if (!depth.available || width == 0 || height == 0) return null
        if (width != viewWidth || height != viewHeight) buildGrid(width, height)
        frame.transformCoordinates2d(Coordinates2d.VIEW, viewPoints, Coordinates2d.TEXTURE_NORMALIZED, texturePoints)

        val cameraPose = camera.pose
        val worldToCamera = cameraPose.inverse()
        val offsets = ArrayList<Float>(viewPoints.size / 2)
        for (k in 0 until viewPoints.size / 2) {
            val hit = frame.hitTest(viewPoints[k * 2], viewPoints[k * 2 + 1]).firstOrNull {
                val plane = it.trackable as? Plane
                plane != null &&
                    plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                    abs(it.hitPose.ty() - floorY) <= SAME_FLOOR_METRES &&
                    plane.isPoseInPolygon(it.hitPose)
            } ?: continue
            val hitPoint = hit.hitPose.translation
            // ARCore cameras look down -Z; depth images store distance along that axis.
            val planeDepth = -worldToCamera.transformPoint(hitPoint)[2]
            val realDepth = depth.depthAt(texturePoints[k * 2], texturePoints[k * 2 + 1])
            if (planeDepth <= 0f || realDepth <= 0f) continue
            offsets += planeOffsetFromRealSurface(cameraPose.ty() - hitPoint[1], planeDepth, realDepth)
        }
        return robustFit(offsets)
    }

    private fun buildGrid(width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
        viewPoints = FloatArray(COLUMNS * ROWS * 2)
        texturePoints = FloatArray(viewPoints.size)
        var k = 0
        for (row in 0 until ROWS) {
            for (column in 0 until COLUMNS) {
                viewPoints[k++] = (column + 0.5f) / COLUMNS * width
                viewPoints[k++] = (row + 0.5f) / ROWS * height
            }
        }
    }

    private companion object {
        /** Planes this close to the floor's height are pieces of the same floor. */
        const val SAME_FLOOR_METRES = 0.10f
        const val COLUMNS = 8
        const val ROWS = 14
    }
}

/** Offsets further than this from the plane are other objects, not the surface itself. */
internal const val INLIER_LIMIT_METRES = 0.25f
internal const val MIN_INLIER_SAMPLES = 8

/** Median of the samples that plausibly lie on the surface, or null if too few do. */
internal fun robustFit(offsets: List<Float>): FloorDepthProbe.Result? {
    val inliers = offsets.filter { kotlin.math.abs(it) <= INLIER_LIMIT_METRES }
    if (inliers.size < MIN_INLIER_SAMPLES) return null
    return FloorDepthProbe.Result(median(inliers), inliers.size, inliers.size.toFloat() / offsets.size)
}

/**
 * Gap, measured along the plane's normal, between a plane and the real surface seen on the same
 * camera ray. [cameraDistanceToPlane] is how far the camera is from the plane along its normal
 * (for a floor: the camera's height above it).
 *
 * Points on a ray scale with depth, so the real point is the plane point scaled by
 * realDepth / planeDepth about the camera. Positive means the plane is in front of the real
 * surface (towards the camera): above a floor, or standing out from a wall.
 */
internal fun planeOffsetFromRealSurface(cameraDistanceToPlane: Float, planeDepth: Float, realDepth: Float): Float =
    cameraDistanceToPlane * (realDepth / planeDepth - 1f)

internal fun median(values: List<Float>): Float {
    require(values.isNotEmpty()) { "median of no values" }
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2f
}
