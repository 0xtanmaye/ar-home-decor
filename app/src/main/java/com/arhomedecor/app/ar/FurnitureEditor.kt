package com.arhomedecor.app.ar

import android.util.Log
import com.arhomedecor.app.render.FURNITURE_CATALOG
import com.arhomedecor.app.render.FurnitureItem
import com.arhomedecor.app.render.FurnitureModel
import com.google.ar.core.Anchor
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import java.util.Locale
import kotlin.math.atan2

/**
 * The furniture in the room and what the user does with it. Pieces stand on detected surfaces at
 * their real size, so they can be moved and turned but not resized. [heldFloorY] gives the height
 * of a floor that is kept elsewhere than ARCore has it (see PlaneRenderer.heldFloorY).
 */
class FurnitureEditor(private val heldFloorY: (Plane) -> Float?) {
    private val placed = ArrayList<FurnitureItem>()
    val items: List<FurnitureItem> get() = placed

    /** Chosen in the catalogue, to be placed with the next tap on a surface. */
    var chosen: FurnitureModel? = null
        private set

    /** The piece being moved, turned or removed. */
    var selected: FurnitureItem? = null
        private set

    /** While dragging: from the finger to the spot the piece stands on, in screen fractions. */
    private var dragOffset: FloatArray? = null

    fun choose(index: Int) {
        chosen = FURNITURE_CATALOG.getOrNull(index)
        selected = null
    }

    /** Places the chosen piece at [hit], facing the camera; otherwise selects the piece tapped. */
    fun tap(view: ScreenView, x: Float, y: Float, hit: HitResult?) {
        val model = chosen
        if (model == null) {
            selected = itemAt(view, x, y)
            return
        }
        if (hit == null || placed.size >= MAX_ITEMS) return
        val at = standingPoint(view, hit)
        val yaw = atan2(view.origin[0] - at[0], view.origin[2] - at[2])
        val item = FurnitureItem(model, uprightAnchor(view, hit), hit.trackable as? Plane, yaw)
        placed += item
        selected = item
        chosen = null
        Log.i(TAG, String.format(Locale.US, "placed %s %.2f m from camera", model.id, hit.distance))
    }

    /** Begins moving the piece under the finger or, if there is none, the selected one. */
    fun startDrag(view: ScreenView, x: Float, y: Float) {
        itemAt(view, x, y)?.let { selected = it }
        // The finger is usually on the piece's body, not where it stands: keep the two apart by
        // as much as they are now, so that it doesn't jump to the finger.
        dragOffset = selected?.pose()?.let { view.project(it.translation) }?.let { floatArrayOf(it[0] - x, it[1] - y) }
    }

    /** Moves the selected piece; [hitAt] finds the surface at a position on the screen. */
    fun drag(view: ScreenView, x: Float, y: Float, hitAt: (Float, Float) -> HitResult?) {
        val item = selected ?: return
        val offset = dragOffset ?: return
        val hit = hitAt(x + offset[0], y + offset[1]) ?: return
        item.anchor.detach()
        item.anchor = uprightAnchor(view, hit)
        item.surface = hit.trackable as? Plane
    }

    /** Keeps pieces on their floors where those are kept elsewhere than ARCore has them. */
    fun followFloors() = placed.forEach { item -> item.floorY = item.surface?.let(heldFloorY) }

    fun turn(radians: Float) {
        selected?.let { it.yaw += radians }
    }

    fun removeSelected() {
        val item = selected ?: return
        item.anchor.detach()
        placed -= item
        selected = null
    }

    fun clear() {
        placed.forEach { it.anchor.detach() }
        placed.clear()
        selected = null
        chosen = null
    }

    private fun itemAt(view: ScreenView, x: Float, y: Float): FurnitureItem? {
        val ray = view.ray(x, y)
        return placed.mapNotNull { item ->
            val toItem = item.pose()?.inverse() ?: return@mapNotNull null
            val m = item.model
            rayToBox(
                toItem.transformPoint(view.origin), toItem.rotateVector(ray),
                floatArrayOf(-m.width / 2, 0f, -m.depth / 2), floatArrayOf(m.width / 2, m.height, m.depth / 2),
            )?.let { item to it }
        }.minByOrNull { it.second }?.first
    }

    /** On the surface, so that the piece follows ARCore's refinements of it, but not turned like it. */
    private fun uprightAnchor(view: ScreenView, hit: HitResult): Anchor =
        hit.trackable.createAnchor(Pose.makeTranslation(standingPoint(view, hit)))

    /**
     * Where a piece put at [hit] is anchored: under the finger. On a floor kept at another height
     * than ARCore has it, that is where the finger's ray meets the floor as shown, but at ARCore's
     * height, so that the piece is right again when ARCore puts the floor back.
     */
    private fun standingPoint(view: ScreenView, hit: HitResult): FloatArray {
        val at = hit.hitPose.translation
        val shownY = (hit.trackable as? Plane)?.let(heldFloorY) ?: return at
        return pointAtHeight(view.origin, at, shownY).also { it[1] = at[1] }
    }

    private companion object {
        const val TAG = "ArFurniture"

        /** ARCore slows down with many anchors, and phones with many models. */
        const val MAX_ITEMS = 15
    }
}

/** Where the line from [eye] through [point] reaches height [y], or [point] if it doesn't get there. */
internal fun pointAtHeight(eye: FloatArray, point: FloatArray, y: Float): FloatArray {
    val t = (y - eye[1]) / (point[1] - eye[1])
    if (!t.isFinite() || t <= 0f) return point.copyOf()
    return FloatArray(3) { eye[it] + (point[it] - eye[it]) * t }
}
