package com.arhomedecor.app.ar

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Something the user did that changes the AR scene. Actions are applied in the frame loop, and
 * recorded into session recordings so that playback repeats them at the same moments.
 */
sealed interface UserAction {
    /** A tap on the camera view; [x] and [y] are fractions of the view's width and height. */
    data class Tap(val x: Float, val y: Float) : UserAction

    data class SetMode(val mode: PlacementMode) : UserAction

    data object ClearWalls : UserAction

    /** Choose the piece at [index] in FURNITURE_CATALOG, to be placed with the next tap; -1 for none. */
    data class ChooseFurniture(val index: Int) : UserAction

    /** A finger starts moving from this position; positions are as in [Tap]. */
    data class StartDrag(val x: Float, val y: Float) : UserAction

    data class Drag(val x: Float, val y: Float) : UserAction

    /** Turn the selected piece, anticlockwise seen from above. */
    data class Turn(val radians: Float) : UserAction

    data object RemoveFurniture : UserAction

    /** Choose what taps paint walls with: places in PAINT_COLORS and PaintPattern. */
    data class ChoosePaint(val color: Int, val pattern: Int) : UserAction

    data object RemovePaint : UserAction

    /** The user saw something wrong at this moment; the session's recording is kept. */
    data object MarkProblem : UserAction
}

// Byte layout: format version, action type, then the action's fields (little-endian).
private const val FORMAT_VERSION: Byte = 1
private const val TYPE_TAP: Byte = 1
private const val TYPE_SET_MODE: Byte = 2
private const val TYPE_CLEAR_WALLS: Byte = 3
private const val TYPE_MARK_PROBLEM: Byte = 4
private const val TYPE_CHOOSE_FURNITURE: Byte = 5
private const val TYPE_START_DRAG: Byte = 6
private const val TYPE_DRAG: Byte = 7
private const val TYPE_TURN: Byte = 8
private const val TYPE_REMOVE_FURNITURE: Byte = 9
private const val TYPE_CHOOSE_PAINT: Byte = 10
private const val TYPE_REMOVE_PAINT: Byte = 11

fun UserAction.encode(): ByteBuffer {
    val buffer = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put(FORMAT_VERSION)
    when (this) {
        is UserAction.Tap -> buffer.put(TYPE_TAP).putFloat(x).putFloat(y)
        is UserAction.SetMode -> buffer.put(TYPE_SET_MODE).put(mode.ordinal.toByte())
        UserAction.ClearWalls -> buffer.put(TYPE_CLEAR_WALLS)
        UserAction.MarkProblem -> buffer.put(TYPE_MARK_PROBLEM)
        is UserAction.ChooseFurniture -> buffer.put(TYPE_CHOOSE_FURNITURE).put(index.toByte())
        is UserAction.StartDrag -> buffer.put(TYPE_START_DRAG).putFloat(x).putFloat(y)
        is UserAction.Drag -> buffer.put(TYPE_DRAG).putFloat(x).putFloat(y)
        is UserAction.Turn -> buffer.put(TYPE_TURN).putFloat(radians)
        UserAction.RemoveFurniture -> buffer.put(TYPE_REMOVE_FURNITURE)
        is UserAction.ChoosePaint -> buffer.put(TYPE_CHOOSE_PAINT).put(color.toByte()).put(pattern.toByte())
        UserAction.RemovePaint -> buffer.put(TYPE_REMOVE_PAINT)
    }
    buffer.flip()
    return buffer
}

/** The action in [data], or null if it is not one this version of the app understands. */
fun decodeUserAction(data: ByteBuffer): UserAction? {
    val buffer = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    if (buffer.remaining() < 2 || buffer.get() != FORMAT_VERSION) return null
    return when (buffer.get()) {
        TYPE_TAP -> if (buffer.remaining() >= 8) UserAction.Tap(buffer.getFloat(), buffer.getFloat()) else null
        TYPE_SET_MODE -> if (buffer.hasRemaining()) {
            PlacementMode.entries.getOrNull(buffer.get().toInt())?.let(UserAction::SetMode)
        } else {
            null
        }
        TYPE_CLEAR_WALLS -> UserAction.ClearWalls
        TYPE_MARK_PROBLEM -> UserAction.MarkProblem
        TYPE_CHOOSE_FURNITURE -> if (buffer.hasRemaining()) UserAction.ChooseFurniture(buffer.get().toInt()) else null
        TYPE_START_DRAG -> if (buffer.remaining() >= 8) UserAction.StartDrag(buffer.getFloat(), buffer.getFloat()) else null
        TYPE_DRAG -> if (buffer.remaining() >= 8) UserAction.Drag(buffer.getFloat(), buffer.getFloat()) else null
        TYPE_TURN -> if (buffer.remaining() >= 4) UserAction.Turn(buffer.getFloat()) else null
        TYPE_REMOVE_FURNITURE -> UserAction.RemoveFurniture
        TYPE_CHOOSE_PAINT -> if (buffer.remaining() >= 2) {
            UserAction.ChoosePaint(buffer.get().toInt(), buffer.get().toInt())
        } else {
            null
        }
        TYPE_REMOVE_PAINT -> UserAction.RemovePaint
        else -> null
    }
}
