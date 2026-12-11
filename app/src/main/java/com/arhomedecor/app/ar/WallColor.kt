package com.arhomedecor.app.ar

import com.arhomedecor.app.render.luminance
import com.arhomedecor.app.render.srgbToLinear
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.ResourceExhaustedException
import kotlin.math.abs

/**
 * The camera image's colours (linear RGB) at [points] ((x, y) pairs, in screen fractions of a
 * view of [width] x [height]), leaving out points outside the image; empty without an image.
 */
internal fun cameraColors(frame: Frame, points: FloatArray, width: Int, height: Int): List<FloatArray> {
    val onView = FloatArray(points.size) { points[it] * if (it % 2 == 0) width else height }
    val onImage = FloatArray(points.size)
    frame.transformCoordinates2d(Coordinates2d.VIEW, onView, Coordinates2d.IMAGE_PIXELS, onImage)
    val image = try {
        frame.acquireCameraImage()
    } catch (e: NotYetAvailableException) {
        return emptyList()
    } catch (e: ResourceExhaustedException) {
        return emptyList()
    }
    image.use {
        val (yPlane, uPlane, vPlane) = it.planes
        return (0 until points.size / 2).mapNotNull { i ->
            val x = onImage[i * 2].toInt()
            val y = onImage[i * 2 + 1].toInt()
            if (x !in 0 until it.width || y !in 0 until it.height) return@mapNotNull null
            val chroma = y / 2 * uPlane.rowStride + x / 2 * uPlane.pixelStride
            yuvToLinear(
                yPlane.buffer.get(y * yPlane.rowStride + x * yPlane.pixelStride).toInt() and 0xFF,
                uPlane.buffer.get(chroma).toInt() and 0xFF,
                vPlane.buffer.get(y / 2 * vPlane.rowStride + x / 2 * vPlane.pixelStride).toInt() and 0xFF,
            )
        }
    }
}

/** Full-range BT.601 YUV, as Android cameras give, to linear RGB. */
internal fun yuvToLinear(y: Int, u: Int, v: Int): FloatArray {
    val r = y + 1.402f * (v - 128)
    val g = y - 0.344f * (u - 128) - 0.714f * (v - 128)
    val b = y + 1.772f * (u - 128)
    return floatArrayOf(r, g, b).also { for (i in 0 until 3) it[i] = srgbToLinear((it[i] / 255f).coerceIn(0f, 1f)) }
}

/** The middle value of each channel: a few odd samples (a switch, a nail) don't shift it. */
internal fun medianColor(colors: List<FloatArray>): FloatArray =
    FloatArray(3) { channel -> colors.map { it[channel] }.sorted()[colors.size / 2] }

/** Whether [color] could be a wall of colour [wall] in more or less light (as in wall_paint.mat). */
internal fun looksLike(color: FloatArray, wall: FloatArray): Boolean {
    val sum = color.sum().coerceAtLeast(1e-4f)
    val wallSum = wall.sum().coerceAtLeast(1e-4f)
    val brightness = luminance(color) / luminance(wall).coerceAtLeast(1e-4f)
    return (0 until 3).all { abs(color[it] / sum - wall[it] / wallSum) < 0.06f } && brightness in 0.25f..3f
}
