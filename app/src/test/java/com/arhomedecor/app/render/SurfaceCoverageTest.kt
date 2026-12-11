package com.arhomedecor.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceCoverageTest {

    // Camera 0.5 m above a desk top at y = 0.
    private val camera = floatArrayOf(0f, 0.5f, 0f)

    private fun SurfaceCoverage.see(vararg xyz: Float, countsAgainst: Boolean = true) =
        observe(xyz, xyz.size / 3, camera, surfaceY = 0f, countsAgainst = countsAgainst)

    // On the desk at x = 0.5, and the floor 0.5 m below seen past the desk's height at x = 0.5.
    private val onDesk = floatArrayOf(0.5f, 0.005f, 0.01f)
    private val pastDesk = floatArrayOf(1f, -0.5f, 0.02f)

    @Test
    fun repeatedMeasurementsOnTheSurfaceConfirmACell() {
        val coverage = SurfaceCoverage()
        assertEquals("never measured", 0.5f, coverage.valueAt(0.5f, 0.01f), 0f)
        repeat(2) { coverage.see(*onDesk) }
        assertEquals(0.75f, coverage.valueAt(0.5f, 0.01f), 1e-6f)
        repeat(5) { coverage.see(*onDesk) }
        assertEquals(1f, coverage.valueAt(0.5f, 0.01f), 1e-6f)
    }

    @Test
    fun aCellOnlyEverSeenThroughIsRefuted() {
        val coverage = SurfaceCoverage()
        repeat(COVERAGE_MIN_REFUTING_FRAMES - 1) { coverage.see(*pastDesk) }
        assertEquals("not yet", 0.5f, coverage.valueAt(0.5f, 0.02f), 0f)
        coverage.see(*pastDesk)
        assertEquals(0f, coverage.valueAt(0.5f, 0.02f), 0f)
        assertEquals("the point itself says nothing about its own cell", 0.5f, coverage.valueAt(1f, 0.02f), 0f)
    }

    @Test
    fun aSoftTopReadAFewCentimetresLowIsStillTheSurface() {
        // Bedding 6 cm below the height ARCore gave the bed (it tracked the pillows): beyond the
        // tolerance for a flat top, but part of this one.
        val coverage = SurfaceCoverage()
        repeat(2) { coverage.see(0.5f, -0.06f, 0.02f) }
        assertEquals(coverageValue(seen = 2, seenThrough = 0), coverage.valueAt(0.5f, 0.02f), 0f)
        assertEquals("drawn, but not support for the surface's height", 0f, coverage.confirmedArea, 0f)
        // Measured at the height in the same frame: counted once.
        coverage.see(0.5f, -0.06f, 0.02f, 0.5f, 0f, 0.02f)
        assertEquals(coverageValue(seen = 3, seenThrough = 0), coverage.valueAt(0.5f, 0.02f), 0f)
        // Floors leave it out once the plane is taken for one.
        coverage.forgetBelow()
        assertEquals(coverageValue(seen = 1, seenThrough = 0), coverage.valueAt(0.5f, 0.02f), 0f)
        // 12 cm below: lower than the top, seen through where the line of sight crossed its height.
        val past = SurfaceCoverage()
        repeat(COVERAGE_MIN_REFUTING_FRAMES) { past.see(0.5f, -0.12f, 0.02f) }
        assertEquals(0f, past.valueAt(0.42f, 0.02f), 0f)
    }

    @Test
    fun glossyTopSeenAsOftenAsReflectingIsNotRefuted() {
        // Reflections read as seeing through, but the top's own texture is measured too.
        val coverage = SurfaceCoverage()
        repeat(6) { coverage.see(*pastDesk) }
        repeat(2) { coverage.see(*onDesk) }
        assertEquals(0.5f, coverage.valueAt(0.5f, 0.01f), 0f)
    }

    @Test
    fun floorsIgnoreReadingsBelowThem() {
        val coverage = SurfaceCoverage()
        repeat(5) { coverage.see(*pastDesk, countsAgainst = false) }
        assertEquals(0.5f, coverage.valueAt(0.5f, 0.02f), 0f)
        // Nor does a floor take in readings a few centimetres below it, as a soft top does.
        repeat(5) { coverage.see(0.5f, -0.06f, 0.02f, countsAgainst = false) }
        assertEquals(0, coverage.version)
    }

    @Test
    fun aFloorForgetsBeingSeenThroughButNotBeingSeen() {
        // A piece of floor first taken for a raised surface was "seen through" to the floor
        // below it; once it is a floor that evidence no longer applies.
        val coverage = SurfaceCoverage()
        repeat(COVERAGE_MIN_REFUTING_FRAMES) { coverage.see(*pastDesk) }
        repeat(3) { coverage.see(*onDesk) }
        repeat(6) { coverage.see(*pastDesk.copyOf().also { it[0] = 2f }) } // through the cell at x = 1
        assertEquals(0f, coverage.valueAt(1f, 0.02f), 0f)
        val versionBefore = coverage.version
        coverage.forgetBelow()
        assertEquals("no evidence left", 0.5f, coverage.valueAt(1f, 0.02f), 0f)
        assertEquals("seen 3 times, nothing against", coverageValue(seen = 3, seenThrough = 0), coverage.valueAt(0.5f, 0.01f), 0f)
        assertTrue(coverage.version > versionBefore)
        assertEquals("nothing more to forget", coverage.version, coverage.also { it.forgetBelow() }.version)
    }

    @Test
    fun aFloorForgetsWhatItTookOverFromAMergedRaisedSurface() {
        val floor = SurfaceCoverage()
        val raised = SurfaceCoverage()
        repeat(COVERAGE_MIN_REFUTING_FRAMES) { raised.see(*pastDesk) }
        floor.absorb(raised)
        assertEquals(0f, floor.valueAt(0.5f, 0.02f), 0f)
        floor.forgetBelow()
        assertEquals(0.5f, floor.valueAt(0.5f, 0.02f), 0f)
    }

    @Test
    fun steepPointsDoNotConfirm() {
        // A wall crossing the desk's height at x = 0.5 is at the right height, but not a top.
        val coverage = SurfaceCoverage()
        repeat(5) {
            coverage.observe(onDesk, 1, camera, surfaceY = 0f, countsAgainst = true, steep = booleanArrayOf(true))
        }
        assertEquals(0, coverage.version)
        // Not known to be steep (a top, or too sparse to tell): confirms.
        coverage.observe(onDesk, 1, camera, surfaceY = 0f, countsAgainst = true, steep = booleanArrayOf(false))
        assertEquals(coverageValue(seen = 1, seenThrough = 0), coverage.valueAt(0.5f, 0.01f), 0f)
    }

    @Test
    fun orientationDoesNotAffectSeeingThrough() {
        val coverage = SurfaceCoverage()
        repeat(COVERAGE_MIN_REFUTING_FRAMES) {
            coverage.observe(pastDesk, 1, camera, surfaceY = 0f, countsAgainst = true, steep = booleanArrayOf(true))
        }
        assertEquals(0f, coverage.valueAt(0.5f, 0.02f), 0f)
    }

    @Test
    fun pointsAboveTheSurfaceSayNothing() {
        // Something standing on the desk neither confirms nor refutes it.
        val coverage = SurfaceCoverage()
        coverage.see(0.3f, 0.2f, 0f)
        assertEquals(0, coverage.version)
    }

    @Test
    fun eachCellCountsOneFrameForTheMajority() {
        val coverage = SurfaceCoverage()
        // Three readings on the desk at x = 0.5 and one seeing past it at the same spot.
        coverage.see(0.5f, 0f, 0f, 0.51f, 0f, 0f, 0.505f, 0f, 0f, 1f, -0.5f, 0f)
        assertEquals(coverageValue(seen = 1, seenThrough = 0), coverage.valueAt(0.5f, 0f), 0f)
    }

    @Test
    fun rasterizeWritesValuesAsBytes() {
        val coverage = SurfaceCoverage()
        repeat(5) { coverage.see(0.01f, 0f, 0.01f) }
        repeat(5) { coverage.see(1f, -0.5f, 0.01f) } // refutes x = 0.5 (cell 12)
        val out = ByteArray(13)
        coverage.rasterize(minX = 0.01f, minZ = 0.01f, columns = 13, rows = 1, out = out)
        assertEquals("confirmed", 255, out[0].toInt() and 0xFF)
        assertEquals("never measured", 128, out[1].toInt() and 0xFF)
        assertEquals("seen through", 0, out[12].toInt() and 0xFF)
    }

    @Test
    fun absorbingAddsTheOtherPlanesCounts() {
        val a = SurfaceCoverage()
        val b = SurfaceCoverage()
        a.see(*onDesk)
        repeat(2) { b.see(*onDesk) }
        val versionBefore = a.version
        a.absorb(b)
        assertEquals(coverageValue(seen = 3, seenThrough = 0), a.valueAt(0.5f, 0.01f), 0f)
        assertTrue(a.version > versionBefore)
    }

    @Test
    fun confirmedAreaCountsConfirmedCells() {
        val cell = COVERAGE_CELL_METRES * COVERAGE_CELL_METRES
        val a = SurfaceCoverage()
        a.see(*onDesk)
        assertEquals("seen once: not yet confirmed", 0f, a.confirmedArea, 0f)
        a.see(*onDesk)
        assertEquals(cell, a.confirmedArea, 1e-9f)
        // Seen through often enough, the cell is refuted and no longer counts.
        repeat(10) { a.see(*pastDesk) }
        assertEquals(0f, a.confirmedArea, 0f)

        // Absorbing a plane's coverage counts the cells its evidence confirms.
        val b = SurfaceCoverage()
        val c = SurfaceCoverage()
        b.see(*onDesk)
        c.see(*onDesk)
        b.absorb(c)
        assertEquals(cell, b.confirmedArea, 1e-9f)
    }

    @Test
    fun supportCountsOnlyWhatWasMeasuredAtTheSurfacesCurrentHeight() {
        val cell = COVERAGE_CELL_METRES * COVERAGE_CELL_METRES
        val coverage = SurfaceCoverage()
        repeat(2) { coverage.see(*onDesk) }
        assertEquals(cell, coverage.confirmedAreaAt(0f), 1e-9f)
        // Refined by a centimetre or two: still the same measurements.
        assertEquals(cell, coverage.confirmedAreaAt(0.03f), 1e-9f)
        // Slid 15 cm (as after ARCore recovers its place): they no longer support it there,
        // though the cell stays confirmed.
        assertEquals(0f, coverage.confirmedAreaAt(-0.15f), 0f)
        assertEquals(cell, coverage.confirmedArea, 1e-9f)
        assertEquals(0f, coverage.measuredHeight()!!, 1e-6f)
    }

    @Test
    fun measuringAgainAfterARefinementMovesTheSupportWithTheSurface() {
        val cell = COVERAGE_CELL_METRES * COVERAGE_CELL_METRES
        val coverage = SurfaceCoverage()
        repeat(2) { coverage.see(*onDesk) }
        // The surface is now placed 2 cm higher and the same spot is measured again there.
        coverage.observe(onDesk, 1, camera, surfaceY = 0.02f, countsAgainst = true)
        assertEquals(cell, coverage.confirmedAreaAt(0.06f), 1e-9f)
    }

    @Test
    fun absorbedCellsKeepTheHeightTheyWereMeasuredAt() {
        val a = SurfaceCoverage()
        val b = SurfaceCoverage()
        repeat(2) { b.see(*onDesk) }
        a.absorb(b)
        assertEquals(COVERAGE_CELL_METRES * COVERAGE_CELL_METRES, a.confirmedAreaAt(0f), 1e-9f)
        assertEquals(0f, a.confirmedAreaAt(0.2f), 0f)
    }

    @Test
    fun cellsAreIndexedFromNegativeCoordinatesToo() {
        assertEquals(-1, SurfaceCoverage.cellIndex(-0.01f))
        assertEquals(0, SurfaceCoverage.cellIndex(0.01f))
    }

    @Test
    fun depthPixelBecomesAWorldPoint() {
        val intrinsics = floatArrayOf(100f, 100f, 50.5f, 50.5f)
        // Camera 1.2 m above the origin, looking straight down: camera -z is world -y and
        // camera +y (image up) is world -z.
        val cameraToWorld = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 0f, -1f, 0f,
            0f, 1f, 0f, 0f,
            0f, 1.2f, 0f, 1f,
        )
        val out = FloatArray(3)
        depthPixelToWorld(50, 50, 1.2f, intrinsics, cameraToWorld, out, 0)
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(0f, out[1], 1e-6f)
        assertEquals(0f, out[2], 1e-6f)
        // 10 pixels right and 10 up in the image: 0.12 m along world x and world -z.
        depthPixelToWorld(60, 40, 1.2f, intrinsics, cameraToWorld, out, 0)
        assertEquals(0.12f, out[0], 1e-6f)
        assertEquals(0f, out[1], 1e-6f)
        assertEquals(-0.12f, out[2], 1e-6f)
    }
}
