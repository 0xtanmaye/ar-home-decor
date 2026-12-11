package com.arhomedecor.app.ar

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class FurnitureEditorTest {

    @Test
    fun tapOnAFloorARCoreHasTooLowIsMovedToWhereTheFingerMeetsTheShownFloor() {
        val eye = floatArrayOf(0f, 0f, 0f)
        // Looking down at 45 degrees: the floor 1 m below is met 1 m ahead, not 1.25 m.
        assertArrayEquals(floatArrayOf(0f, -1f, -1f), pointAtHeight(eye, floatArrayOf(0f, -1.25f, -1.25f), -1f), 1e-5f)
        // A height the ray never reaches: the tapped point is kept.
        assertArrayEquals(floatArrayOf(0f, -1.25f, -1.25f), pointAtHeight(eye, floatArrayOf(0f, -1.25f, -1.25f), 0.5f), 1e-5f)
    }
}
