package com.arhomedecor.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasuredLowTopsTest {

    private val imageWidth = 40
    private val imageHeight = 30
    private val floorY = -1.2f
    private val cameraY = 0f

    /** One measured point [above] metres over the floor at pixel ([u], [v]). */
    private fun lowTopsWith(u: Int, v: Int, above: Float, steep: Boolean = false, floor: Float? = floorY) =
        MeasuredLowTops().apply {
            update(
                points = floatArrayOf(0.3f, floorY + above, -1.5f),
                pixels = intArrayOf(v * imageWidth + u),
                steep = booleanArrayOf(steep),
                count = 1,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                floorY = floor,
                cameraY = cameraY,
                baseTolerance = 0.03f,
                lowTopHeight = 0.3f,
            )
        }

    private fun MeasuredLowTops.at(u: Int, v: Int) = values[v * imageWidth + u] != 0.toByte()

    @Test
    fun aMeasuredLowTopSupportsTheSquareAroundIt() {
        val lowTops = lowTopsWith(20, 15, above = 0.12f)
        val r = MeasuredLowTops.RADIUS_PIXELS
        assertTrue(lowTops.at(20, 15))
        assertTrue(lowTops.at(20 + r, 15 - r))
        assertTrue(lowTops.at(20 - r, 15 + r))
        assertFalse(lowTops.at(20 + r + 1, 15))
        assertFalse(lowTops.at(20, 15 - r - 1))
        assertEquals(((2 * r + 1) * (2 * r + 1)), lowTops.values.count { it != 0.toByte() })
        // UVs address pixels as the depth image's do.
        assertTrue(lowTops.supportedAt((20 + 0.5f) / imageWidth, (15 + 0.5f) / imageHeight))
        assertFalse(lowTops.supportedAt(0.5f / imageWidth, 0.5f / imageHeight))
    }

    @Test
    fun onlyLowSurfacesFacingUpAboveTheFloorCount() {
        // The tolerance for a camera 1.2 m up is 0.03 + 0.02 * 1.2 = 0.054 m.
        assertFalse("at the floor", lowTopsWith(20, 15, above = 0.04f).at(20, 15))
        assertTrue("just above the tolerance", lowTopsWith(20, 15, above = 0.06f).at(20, 15))
        assertFalse("a furniture top", lowTopsWith(20, 15, above = 0.35f).at(20, 15))
        assertFalse("below the floor", lowTopsWith(20, 15, above = -0.1f).at(20, 15))
        assertFalse("steep: a furniture side", lowTopsWith(20, 15, above = 0.12f, steep = true).at(20, 15))
        assertFalse("no floor yet", lowTopsWith(20, 15, above = 0.12f, floor = null).at(20, 15))
    }

    @Test
    fun aMarkAtTheImageEdgeStaysInside() {
        val lowTops = lowTopsWith(0, 0, above = 0.12f)
        assertTrue(lowTops.at(0, 0))
        assertTrue(lowTops.at(MeasuredLowTops.RADIUS_PIXELS, MeasuredLowTops.RADIUS_PIXELS))
        assertFalse(lowTops.supportedAt(-0.01f, 0f))
        assertFalse(lowTops.supportedAt(1f, 0.5f))
    }

    @Test
    fun eachMeasurementReplacesTheLast() {
        val lowTops = lowTopsWith(20, 15, above = 0.12f)
        lowTops.update(FloatArray(0), IntArray(0), BooleanArray(0), 0, imageWidth, imageHeight, floorY, cameraY, 0.03f, 0.3f)
        assertTrue(lowTops.values.all { it == 0.toByte() })
    }
}
