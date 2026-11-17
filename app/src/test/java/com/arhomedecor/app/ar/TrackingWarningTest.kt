package com.arhomedecor.app.ar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingWarningTest {

    private val frame = 33_333_333L

    /** Feeds [counts] one frame apart from [startFrame]; returns the frame after the last. */
    private fun FewFeaturesWarning.feed(counts: List<Int>, startFrame: Int = 0, tracking: Boolean = true): Int {
        counts.forEachIndexed { i, count -> update(count, tracking, (startFrame + i) * frame) }
        return startFrame + counts.size
    }

    @Test
    fun halfASecondWithAlmostNothingToTrackWarns() {
        val warning = FewFeaturesWarning()
        val next = warning.feed(List(10) { 13 } + List(15) { 0 })
        assertFalse("not yet half a second", warning.active)
        warning.feed(List(2) { 1 }, next)
        assertTrue(warning.active)
    }

    @Test
    fun aFewBlurredFramesDoNot() {
        val warning = FewFeaturesWarning()
        warning.feed(List(5) { 0 } + List(30) { 12 } + List(8) { 2 } + List(30) { 12 })
        assertFalse(warning.active)
    }

    @Test
    fun theWarningGoesAwayOnceThereIsDetailAgain() {
        val warning = FewFeaturesWarning()
        val next = warning.feed(List(20) { 0 })
        assertTrue(warning.active)
        warning.feed(List(20) { 9 }, next)
        assertFalse(warning.active)
    }

    @Test
    fun noWarningOnceTrackingIsLost() {
        val warning = FewFeaturesWarning()
        val next = warning.feed(List(20) { 0 })
        assertTrue(warning.active)
        warning.update(0, tracking = false, frameTimeNanos = next * frame)
        assertFalse(warning.active)
    }
}
