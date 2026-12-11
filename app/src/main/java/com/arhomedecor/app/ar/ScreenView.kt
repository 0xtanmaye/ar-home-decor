package com.arhomedecor.app.ar

import com.arhomedecor.app.render.cameraRayDirection
import com.google.ar.core.Camera
import com.google.ar.core.Pose

/**
 * The camera's view in one frame, to go between the screen and the room. Screen positions are
 * fractions of the view's width and height, from the top left, as in [UserAction.Tap].
 */
class ScreenView(camera: Camera) {
    private val pose: Pose = camera.displayOrientedPose
    private val worldToCamera = pose.inverse()
    private val projection = FloatArray(16).also { camera.getProjectionMatrix(it, 0, 0.05f, 30f) }

    val origin: FloatArray = pose.translation

    /** Direction through ([x], [y]), scaled so that its length is 1 per metre of depth. */
    fun ray(x: Float, y: Float): FloatArray = pose.rotateVector(cameraRayDirection(2 * x - 1, 1 - 2 * y, projection))

    /** World point seen at ([x], [y]) at [depth] metres along the camera's axis. */
    fun pointAt(x: Float, y: Float, depth: Float): FloatArray {
        val ray = ray(x, y)
        return FloatArray(3) { origin[it] + ray[it] * depth }
    }

    /** Where the world [point] appears, as (x, y, depth in metres), or null if behind the camera. */
    fun project(point: FloatArray): FloatArray? {
        val p = worldToCamera.transformPoint(point)
        val depth = -p[2]
        if (depth < 0.05f) return null
        val ndcX = p[0] / depth * projection[0] - projection[8]
        val ndcY = p[1] / depth * projection[5] - projection[9]
        return floatArrayOf((ndcX + 1) / 2, (1 - ndcY) / 2, depth)
    }
}

/**
 * Distance t along [direction] from [origin] to the box from [low] to [high], or null if the ray
 * misses it.
 */
internal fun rayToBox(origin: FloatArray, direction: FloatArray, low: FloatArray, high: FloatArray): Float? {
    var near = 0f
    var far = Float.MAX_VALUE
    for (i in 0 until 3) {
        if (kotlin.math.abs(direction[i]) < 1e-6f) {
            if (origin[i] < low[i] || origin[i] > high[i]) return null
            continue
        }
        val a = (low[i] - origin[i]) / direction[i]
        val b = (high[i] - origin[i]) / direction[i]
        near = maxOf(near, minOf(a, b))
        far = minOf(far, maxOf(a, b))
    }
    return near.takeIf { near <= far }
}
