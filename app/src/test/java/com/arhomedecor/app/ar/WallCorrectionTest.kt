package com.arhomedecor.app.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WallCorrectionTest {

    private fun WallCorrection.feed(offsets: List<Float>, inliers: Float = 0.97f, current: Float = 0f): Float? {
        var result: Float? = null
        for (offset in offsets) result = add(offset, inliers, current)
        return result
    }

    @Test
    fun aSecondOfAgreeingReadingsMovesTheWallOntoTheRealOne() {
        val correction = WallCorrection()
        // Marked about 10 cm in front of the real wall, as in a recording.
        assertNull(correction.feed(listOf(0.125f, 0.099f, 0.093f)))
        assertEquals(-0.0995f, correction.add(0.100f, 0.97f, 0f)!!, 1e-4f)
    }

    @Test
    fun scatteredReadingsMoveNothing() {
        // A plain wall just before tracking was lost.
        assertNull(WallCorrection().feed(listOf(0.093f, -0.152f, 0.038f, 0.093f)))
    }

    @Test
    fun readingsMostlyOffTheWallStartOver() {
        val correction = WallCorrection()
        correction.feed(listOf(0.10f, 0.10f, 0.10f))
        // A sofa against the wall in view: not a reading of the wall, and the run is broken.
        assertNull(correction.add(-0.15f, 0.6f, 0f))
        assertNull(correction.add(0.10f, 0.97f, 0f))
    }

    @Test
    fun readingsStartOverAgainstTheMovedWall() {
        val correction = WallCorrection()
        val moved = correction.feed(listOf(0.10f, 0.10f, 0.10f, 0.10f))!!
        assertNull(correction.feed(listOf(0.10f, 0.10f, 0.10f), current = moved))
    }

    @Test
    fun aWallAlreadyOnTheRealOneStaysPut() {
        assertNull(WallCorrection().feed(listOf(0.004f, -0.003f, 0.006f, 0.002f)))
    }

    @Test
    fun aWallMovesAtMostTheProbesInlierLimitFromItsTaps() {
        val moved = WallCorrection().feed(listOf(0.15f, 0.15f, 0.15f, 0.15f), current = -0.2f)!!
        assertEquals(-WALL_CORRECTION_MAX_METRES, moved, 1e-6f)
    }

    @Test
    fun resetStartsOver() {
        val correction = WallCorrection()
        correction.feed(listOf(0.10f, 0.10f, 0.10f))
        correction.reset()
        assertNull(correction.add(0.10f, 0.97f, 0f))
    }
}
