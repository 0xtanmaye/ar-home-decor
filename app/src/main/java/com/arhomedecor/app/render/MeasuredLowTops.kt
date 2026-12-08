package com.arhomedecor.app.render

/**
 * Where ARCore's raw depth measured a low surface facing up just above the floor, which the
 * floor's low-top rule needs nearby before it takes a low top in front of the floor for the floor
 * itself (see LOW_TOP_HEIGHT_METRES in PlaneRenderer.kt and lowTopHeight in plane.mat).
 *
 * The rule is there because depth misjudges glossy floor tiles as tilted towards the camera, so
 * that the floor further away reads as a low top in front of itself; raw depth measures that low
 * top as well as the smoothed image does. The smoothed image can also make up a low top where
 * nothing was measured: a dark glossy furniture side mirrors the floor, and the smoothed image
 * blends the side with the mirrored floor into a low surface facing up. Raw depth measures next
 * to nothing on such a side, so there the floor stays hidden behind it.
 *
 * Per depth-image pixel, row-major like the depth image (so the same UVs address it): 255 within
 * [RADIUS_PIXELS] of a measured low top, else 0.
 */
internal class MeasuredLowTops {
    var width = 0
        private set
    var height = 0
        private set
    var values = ByteArray(0)
        private set

    private var marked = ByteArray(0)
    private var rows = ByteArray(0)

    /**
     * Rebuilds from the latest measurement: [count] world points ([points], x, y, z each), the
     * depth-image pixel each was measured at ([pixels], v * [imageWidth] + u) and whether each lies
     * on a steep surface ([steep]). A point counts if it is not steep and lies more than the floor
     * check's tolerance above [floorY] (null when no floor is known) but below [lowTopHeight].
     * [cameraY] is the camera's height when the points were measured, for the tolerance.
     */
    fun update(
        points: FloatArray,
        pixels: IntArray,
        steep: BooleanArray,
        count: Int,
        imageWidth: Int,
        imageHeight: Int,
        floorY: Float?,
        cameraY: Float,
        baseTolerance: Float,
        lowTopHeight: Float,
    ) {
        if (imageWidth != width || imageHeight != height) {
            width = imageWidth
            height = imageHeight
            values = ByteArray(width * height)
            marked = ByteArray(width * height)
            rows = ByteArray(width * height)
        }
        marked.fill(0)
        if (floorY != null) {
            // plane.mat's tolerance where it is widest: a floor point straight ahead of the camera.
            val tolerance = baseTolerance + DEPTH_NOISE_PER_METRE * maxOf(0f, cameraY - floorY)
            for (i in 0 until count) {
                if (steep[i]) continue
                val above = points[i * 3 + 1] - floorY
                if (above > tolerance && above < lowTopHeight) marked[pixels[i]] = 1
            }
        }
        // Grow each mark into a square of side 2 * RADIUS_PIXELS + 1: along rows, then columns.
        for (v in 0 until height) {
            val row = v * width
            for (u in 0 until width) {
                var any: Byte = 0
                for (k in maxOf(0, u - RADIUS_PIXELS)..minOf(width - 1, u + RADIUS_PIXELS)) {
                    if (marked[row + k] != 0.toByte()) {
                        any = 1
                        break
                    }
                }
                rows[row + u] = any
            }
        }
        for (v in 0 until height) {
            for (u in 0 until width) {
                var any = false
                for (k in maxOf(0, v - RADIUS_PIXELS)..minOf(height - 1, v + RADIUS_PIXELS)) {
                    if (rows[k * width + u] != 0.toByte()) {
                        any = true
                        break
                    }
                }
                values[v * width + u] = if (any) 255.toByte() else 0
            }
        }
    }

    /** Whether a measured low top lies near depth-image UV ([u], [v] in 0..1). */
    fun supportedAt(u: Float, v: Float): Boolean {
        if (width == 0 || u < 0f || u >= 1f || v < 0f || v >= 1f) return false
        return values[(v * height).toInt() * width + (u * width).toInt()] != 0.toByte()
    }

    companion object {
        /**
         * How far from a measured low top, in depth-image pixels (3 is about 2.5 degrees of
         * view), the smoothed image's low tops are believed. Raw depth leaves gaps even on the
         * misjudged tiles. On depth dumped from the two recordings, three pixels kept about two
         * thirds of the smoothed image's low tops on glossy tiles, and almost none (4%) on a
         * glossy desk side mirroring the floor.
         */
        const val RADIUS_PIXELS = 3
    }
}
