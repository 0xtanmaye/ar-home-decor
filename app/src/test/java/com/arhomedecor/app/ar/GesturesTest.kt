package com.arhomedecor.app.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GesturesTest {
    private val low = floatArrayOf(-0.5f, 0f, -0.5f)
    private val high = floatArrayOf(0.5f, 1f, 0.5f)

    @Test
    fun aTapHitsTheBoxItPointsAt() {
        val camera = floatArrayOf(0f, 0.5f, 3f)
        assertEquals(2.5f, rayToBox(camera, floatArrayOf(0f, 0f, -1f), low, high)!!, 1e-5f)
        assertNull(rayToBox(camera, floatArrayOf(0.5f, 0f, -1f), low, high)) // passes beside it
        assertNull(rayToBox(camera, floatArrayOf(0f, 0f, 1f), low, high)) // behind the camera
    }

    @Test
    fun twistGoesTheShortWayRound() {
        assertEquals(0.2f, angleBetween(3.0416f, -3.0416f), 1e-3f)
        assertEquals(-0.2f, angleBetween(-3.0416f, 3.0416f), 1e-3f)
        assertEquals(0.5f, angleBetween(0.25f, 0.75f), 1e-6f)
    }
}
