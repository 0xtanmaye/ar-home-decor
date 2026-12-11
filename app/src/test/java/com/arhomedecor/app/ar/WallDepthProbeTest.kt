package com.arhomedecor.app.ar

import com.arhomedecor.app.render.distanceToPolygon
import org.junit.Assert.assertEquals
import org.junit.Test

class WallDepthProbeTest {

    @Test
    fun aWallStandingInFrontOfTheMeasuredOneReadsTheGapOverItsOutline() {
        // A detected wall through the origin facing +z, with a 1 m by 0.7 m outline; the real
        // wall 18 cm behind it, as when a laptop and cables on a desk pulled ARCore's wall forward.
        val outline = floatArrayOf(-0.5f, -0.35f, 0.5f, -0.35f, 0.5f, 0.35f, -0.5f, 0.35f)
        val points = ArrayList<Float>()
        val steep = ArrayList<Boolean>()
        fun add(x: Float, y: Float, z: Float, isSteep: Boolean = true) {
            points += listOf(x, y, z)
            steep += isSteep
        }
        for (i in 0 until 10) add(-0.4f + 0.08f * i, 0.1f, -0.18f)
        // Beside the outline (a cupboard further along), and the desk top in front: left out.
        for (i in 0 until 10) add(0.8f, 0.1f, 0.05f)
        for (i in 0 until 10) add(0f, -0.3f, 0.3f, isSteep = false)

        val fit = fitWall(
            points.toFloatArray(), steep.toBooleanArray(), steep.size, floatArrayOf(0f, 0.2f, 1.5f),
            floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f),
        ) { u, v -> distanceToPolygon(u, v, outline) == 0f }!!

        assertEquals(0.18f, fit.offsetMetres, 1e-4f)
        assertEquals(10, fit.samples)
        assertEquals(1f, fit.inlierFraction, 1e-4f)
    }
}
