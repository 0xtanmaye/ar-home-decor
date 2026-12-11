package com.arhomedecor.app.ar

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class WallPainterTest {
    private val random = Random(7)
    private fun noise(metres: Float) = (random.nextFloat() * 2 - 1) * metres

    /** Points on an upright wall at z = 2 + slope * x, between [fromX] and [toX]. */
    private fun wall(count: Int, fromX: Float, toX: Float, slope: Float, noise: Float) = List(count) {
        val x = fromX + (toX - fromX) * random.nextFloat()
        floatArrayOf(x, random.nextFloat() * 2, 2 + slope * x + noise(noise))
    }

    private fun slopeOf(line: WallLine) = line.along[2] / line.along[0]

    @Test
    fun findsTheWallBehindSomeFurniture() {
        val chair = List(60) { floatArrayOf(noise(0.3f), random.nextFloat(), 1.2f + noise(0.3f)) }
        val line = fitUprightWall(wall(200, -0.5f, 0.5f, 0.3f, 0.02f) + chair)!!
        assertEquals(200f / 260, line.share, 0.1f)
        assertEquals(0.3f, slopeOf(line), 0.1f)
    }

    @Test
    fun aFloorIsNotAWall() {
        val floor = List(300) { floatArrayOf(noise(1f), noise(0.02f), 2 + noise(1f)) }
        val line = fitUprightWall(floor)
        assertTrue(line == null || line.share < 0.3f)
        assertNull(fitUprightWall(floor.take(10)))
    }

    @Test
    fun aligningCorrectsTheDirectionFromMoreOfTheWall() {
        val rough = WallLine(floatArrayOf(0f, 0f, 2f), floatArrayOf(0.9962f, 0f, 0.0872f), 1f) // 5 degrees off
        val aligned = alignWall(rough, wall(600, -1.5f, 1.5f, 0f, 0.03f))
        assertTrue(abs(slopeOf(aligned)) < 0.01f)
    }

    @Test
    fun recognisesTheWallInLessLightButNotAnotherColour() {
        val wall = floatArrayOf(0.40f, 0.42f, 0.44f)
        assertTrue(looksLike(FloatArray(3) { wall[it] * 0.4f }, wall))
        assertFalse(looksLike(floatArrayOf(0.40f, 0.20f, 0.10f), wall))
        assertFalse(looksLike(FloatArray(3) { wall[it] * 0.1f }, wall))
    }

    @Test
    fun readsGreysAndReversesTheDisplayCurve() {
        assertArrayEquals(floatArrayOf(0.2159f, 0.2159f, 0.2159f), yuvToLinear(128, 128, 128), 1e-3f)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), yuvToLinear(255, 128, 128), 1e-4f)
    }

    @Test
    fun medianIgnoresAFewOddSamples() {
        val colors = List(9) { floatArrayOf(0.4f, 0.4f, 0.4f) } + List(3) { floatArrayOf(0f, 0f, 0f) }
        assertArrayEquals(floatArrayOf(0.4f, 0.4f, 0.4f), medianColor(colors), 0f)
    }
}
