package com.arhomedecor.app.ar

import kotlin.math.abs

/** Readings of a marked wall's fit that must agree before it is moved: a second of status updates. */
internal const val WALL_CORRECTION_READINGS = 4

/**
 * ...to within this of their median: the accuracy the testing guide counts as a good wall fit.
 * Readings that scatter more (a plain wall seen with little else, tracking about to be lost)
 * move nothing.
 */
internal const val WALL_CORRECTION_AGREEMENT_METRES = 0.03f

/**
 * A reading counts only if nearly all of what depth measured over the wall lies on one surface:
 * a bare stretch of wall. Furniture stands in front of walls, and a sofa or headboard against one,
 * often more textured than the wall behind it, pulls the reading towards the camera.
 */
internal const val WALL_CORRECTION_MIN_INLIER_FRACTION = 0.9f

/** Smaller offsets are within the depth noise: not worth moving the wall for. */
internal const val WALL_CORRECTION_MIN_METRES = 0.01f

/**
 * A wall is moved at most this far from where it was tapped: the probe's limit for what still
 * counts as the wall's own surface.
 */
internal const val WALL_CORRECTION_MAX_METRES = INLIER_LIMIT_METRES

/**
 * Moves a marked wall onto the real wall that depth measures.
 *
 * Two taps on the line where the wall meets the floor give the wall's direction well, but where
 * it stands only to within several centimetres: a fingertip on a line one or two metres away,
 * seen at a shallow angle. Depth measures the wall's surface directly, but on a plain wall it can
 * scatter by 10–20 cm from one reading to the next, especially just before tracking is lost, and
 * furniture in front of a wall pulls it forward. So the wall is only moved when
 * [WALL_CORRECTION_READINGS] readings in a row, each of bare wall, agree; it is then moved by
 * their median, and the readings start over against its new position.
 */
internal class WallCorrection {
    private val readings = ArrayList<Float>()

    /**
     * Adds a reading of the wall's offset from depth (positive: the marked wall stands in front of
     * the real one) with the share of samples on its surface. Returns the wall's new
     * [ManualWall.depthCorrectionMetres][com.arhomedecor.app.render.ManualWall.depthCorrectionMetres]
     * if it should move now ([current] is the correction so far), or null.
     */
    fun add(offset: Float, inlierFraction: Float, current: Float): Float? {
        if (inlierFraction < WALL_CORRECTION_MIN_INLIER_FRACTION) {
            readings.clear()
            return null
        }
        readings += offset
        if (readings.size > WALL_CORRECTION_READINGS) readings.removeAt(0)
        if (readings.size < WALL_CORRECTION_READINGS) return null
        val middle = median(readings)
        if (readings.any { abs(it - middle) > WALL_CORRECTION_AGREEMENT_METRES }) return null
        readings.clear()
        if (abs(middle) < WALL_CORRECTION_MIN_METRES) return null
        // In front of the real wall means moving back, against the normal.
        val target = (current - middle).coerceIn(-WALL_CORRECTION_MAX_METRES, WALL_CORRECTION_MAX_METRES)
        return target.takeIf { it != current }
    }

    /**
     * Starts over: readings taken while ARCore tracked poorly are no evidence, and neither are
     * those before it. (An image that measured too little of the wall just adds no reading.)
     */
    fun reset() = readings.clear()
}
