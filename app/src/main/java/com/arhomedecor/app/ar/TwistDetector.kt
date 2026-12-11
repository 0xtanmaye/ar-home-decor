package com.arhomedecor.app.ar

import android.view.MotionEvent
import kotlin.math.PI
import kotlin.math.atan2

/** Reports two fingers turning about each other, in radians, anticlockwise as seen on the screen. */
class TwistDetector(private val onTwist: (Float) -> Unit) {
    private var twisting = false
    private var lastAngle = 0f

    /** Returns true from the moment a second finger touches until all are lifted. */
    fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> twisting = false
            MotionEvent.ACTION_POINTER_DOWN -> {
                twisting = true
                lastAngle = angle(event)
            }
            MotionEvent.ACTION_MOVE -> if (twisting && event.pointerCount >= 2) {
                val now = angle(event)
                onTwist(angleBetween(lastAngle, now))
                lastAngle = now
            }
            // A finger was lifted: what remains is measured afresh when another touches.
            MotionEvent.ACTION_POINTER_UP -> if (event.pointerCount > 2) lastAngle = angle(event)
        }
        return twisting
    }

    /** Screen y points down, so it is negated to make anticlockwise positive. */
    private fun angle(event: MotionEvent) = atan2(event.getY(0) - event.getY(1), event.getX(1) - event.getX(0))
}

/** The turn from one angle to another, the short way round. */
internal fun angleBetween(from: Float, to: Float): Float {
    val full = (2 * PI).toFloat()
    val turn = (to - from) % full
    return when {
        turn > PI -> turn - full
        turn < -PI -> turn + full
        else -> turn
    }
}
