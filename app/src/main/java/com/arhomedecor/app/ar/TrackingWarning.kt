package com.arhomedecor.app.ar

/**
 * Fewer tracked feature points than this can't fix the camera's position from the image: a pose
 * from points needs at least four for a unique solution. ARCore then relies on the motion
 * sensors, which drift within a second or two, after which it reports tracking as lost.
 */
internal const val MIN_FEATURE_POINTS = 4

/**
 * How long the count must stay below [MIN_FEATURE_POINTS] (or back at it or above) before the
 * warning changes: longer than a blurred frame or two, shorter than the second or two before
 * ARCore gives up.
 */
internal const val FEW_FEATURES_NANOS = 500_000_000L

/**
 * Warns before tracking is lost for lack of detail: pointed at a plain wall, ARCore loses its
 * place, and with it the marked walls and surfaces found so far, until it recognises an area it
 * has seen. Feeding it each frame's feature-point count tells whether to show the warning.
 */
internal class FewFeaturesWarning {
    /** Whether the warning is showing. */
    var active = false
        private set

    // Since when the count has been on the other side of the threshold from [active].
    private var changeSinceNanos = -1L

    /**
     * Updates the warning with this frame's [featurePoints] while [tracking]. Returns true if the
     * warning appeared or went away.
     */
    fun update(featurePoints: Int, tracking: Boolean, frameTimeNanos: Long): Boolean {
        if (!tracking) {
            // Lost already: the tracking hint says what to do instead.
            changeSinceNanos = -1L
            val changed = active
            active = false
            return changed
        }
        val few = featurePoints < MIN_FEATURE_POINTS
        if (few == active) {
            changeSinceNanos = -1L
            return false
        }
        if (changeSinceNanos < 0) changeSinceNanos = frameTimeNanos
        if (frameTimeNanos - changeSinceNanos < FEW_FEATURES_NANOS) return false
        active = few
        changeSinceNanos = -1L
        return true
    }
}
