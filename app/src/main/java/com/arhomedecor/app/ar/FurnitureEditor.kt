package com.arhomedecor.app.ar

import android.util.Log
import com.arhomedecor.app.render.FURNITURE_CATALOG
import com.arhomedecor.app.render.FurnitureItem
import com.arhomedecor.app.render.FurnitureModel
import com.google.ar.core.HitResult
import com.google.ar.core.Pose
import java.util.Locale
import kotlin.math.atan2

/**
 * The furniture in the room and what the user does with it. Pieces stand on detected surfaces at
 * their real size, so they can be moved and turned but not resized.
 */
class FurnitureEditor {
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
        val at = hit.hitPose
        val yaw = atan2(view.origin[0] - at.tx(), view.origin[2] - at.tz())
        val item = FurnitureItem(model, uprightAnchor(hit), yaw)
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
    fun drag(x: Float, y: Float, hitAt: (Float, Float) -> HitResult?) {
        val item = selected ?: return
        val offset = dragOffset ?: return
        val hit = hitAt(x + offset[0], y + offset[1]) ?: return
        item.anchor.detach()
        item.anchor = uprightAnchor(hit)
    }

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
    private fun uprightAnchor(hit: HitResult) = hit.trackable.createAnchor(Pose.makeTranslation(hit.hitPose.translation))

    private companion object {
        const val TAG = "ArFurniture"

        /** ARCore slows down with many anchors, and phones with many models. */
        const val MAX_ITEMS = 15
    }
}
