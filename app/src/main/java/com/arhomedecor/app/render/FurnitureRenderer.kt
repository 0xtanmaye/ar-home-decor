package com.arhomedecor.app.render

import android.content.Context
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.ar.core.Anchor
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Furniture is drawn after everything else and after the real room's depth (see RealDepth). */
internal const val REAL_DEPTH_CHANNEL = 3
internal const val FURNITURE_CHANNEL = 4

/**
 * A piece of furniture in the room. Its [anchor] stands on the surface with no rotation of its
 * own, so the piece stays upright; [yaw] turns it about the vertical, in radians. [surface] is the
 * plane it was put on.
 */
class FurnitureItem(val model: FurnitureModel, var anchor: Anchor, var surface: Plane?, var yaw: Float) {
    /** The height of its floor, where that is kept elsewhere than ARCore has it, and so the anchor too. */
    var floorY: Float? = null

    /** Where it stands, or null while ARCore has lost the spot. */
    fun pose(): Pose? = anchor.takeIf { it.trackingState == TrackingState.TRACKING }?.pose
        ?.let { Pose(floatArrayOf(it.tx(), floorY ?: it.ty(), it.tz()), it.rotationQuaternion) }
        ?.compose(Pose.makeRotation(0f, sin(yaw / 2), 0f, cos(yaw / 2)))
}

/** Draws placed furniture, with its shadow on the surface it stands on. */
class FurnitureRenderer(
    private val context: Context,
    private val engine: Engine,
    private val scene: Scene,
    private val modelLoader: ModelLoader,
    private val shadowMaterial: Material,
) {
    /** An item's model. Its textures are decoded in the background; it appears once complete. */
    private class Loaded(val asset: FilamentAsset, var resources: ResourceLoader?) {
        var inScene = false
    }

    private val loaded = HashMap<FurnitureItem, Loaded>()
    private val matrix = FloatArray(16)

    private val shadowVertices = VertexBuffer.Builder()
        .vertexCount(4)
        .bufferCount(2)
        .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
        .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
        .build(engine)
        .also {
            val s = SHADOW_AREA_METRES / 2
            it.setBufferAt(engine, 0, floatBufferOf(floatArrayOf(-s, 0f, -s, -s, 0f, s, s, 0f, s, s, 0f, -s)))
            // Filament needs the normal to place shadows: the rotation that takes z to straight up.
            it.setBufferAt(engine, 1, floatBufferOf(FloatArray(16) { i -> FACING_UP[i % 4] }))
        }
    private val shadowIndices = IndexBuffer.Builder()
        .indexCount(6)
        .bufferType(IndexBuffer.Builder.IndexType.USHORT)
        .build(engine)
        .also { it.setBuffer(engine, shortBufferOf(shortArrayOf(0, 1, 2, 0, 2, 3))) }

    /** One shadow-catching area per height that furniture stands at; spare ones are hidden. */
    private val shadowAreas = ArrayList<Int>()
    private var shadowAreasShown = 0

    fun update(items: List<FurnitureItem>) {
        val iterator = loaded.entries.iterator()
        while (iterator.hasNext()) {
            val (item, entry) = iterator.next()
            if (item in items) continue
            destroyLoaded(entry)
            iterator.remove()
        }
        val stands = ArrayList<Pose>()
        for (item in items) {
            val entry = loaded.getOrPut(item) {
                val (asset, resources) = modelLoader.beginLoad(context, item.model.modelAsset)
                setUpRenderables(asset)
                Loaded(asset, resources)
            }
            entry.resources?.let {
                it.asyncUpdateLoad()
                if (it.asyncGetLoadProgress() >= 1f) {
                    entry.asset.releaseSourceData()
                    it.destroy()
                    entry.resources = null
                }
            }
            val pose = if (entry.resources == null) item.pose() else null
            if ((pose != null) != entry.inScene) {
                if (pose != null) scene.addEntities(entry.asset.entities) else scene.removeEntities(entry.asset.entities)
                entry.inScene = pose != null
            }
            if (pose == null) continue
            pose.toMatrix(matrix, 0)
            val transforms = engine.transformManager
            transforms.setTransform(transforms.getInstance(entry.asset.root), matrix)
            // Pieces at the same height share an area: two would darken each other's shadows twice.
            if (stands.none { abs(it.ty() - pose.ty()) < SAME_HEIGHT_METRES }) stands += pose
        }
        showShadowAreas(stands)
    }

    private fun setUpRenderables(asset: FilamentAsset) {
        val renderables = engine.renderableManager
        for (entity in asset.renderableEntities) {
            val instance = renderables.getInstance(entity)
            renderables.setChannel(instance, FURNITURE_CHANNEL)
            renderables.setCastShadows(instance, true)
            renderables.setReceiveShadows(instance, true)
        }
    }

    private fun showShadowAreas(stands: List<Pose>) {
        while (shadowAreas.size < stands.size) shadowAreas += createShadowArea()
        stands.forEachIndexed { i, pose ->
            // Just above the surface, clear of the model's own underside.
            Pose.makeTranslation(pose.tx(), pose.ty() + 0.002f, pose.tz()).toMatrix(matrix, 0)
            val transforms = engine.transformManager
            transforms.setTransform(transforms.getInstance(shadowAreas[i]), matrix)
        }
        for (i in shadowAreas.indices) {
            if (i < stands.size && i >= shadowAreasShown) scene.addEntity(shadowAreas[i])
            if (i >= stands.size && i < shadowAreasShown) scene.remove(shadowAreas[i])
        }
        shadowAreasShown = stands.size
    }

    private fun createShadowArea(): Int {
        val entity = EntityManager.get().create()
        engine.transformManager.create(entity)
        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, shadowVertices, shadowIndices)
            .material(0, shadowMaterial.defaultInstance)
            .boundingBox(Box(0f, 0f, 0f, SHADOW_AREA_METRES / 2, 0.01f, SHADOW_AREA_METRES / 2))
            .culling(false)
            .castShadows(false)
            .receiveShadows(true)
            .channel(FURNITURE_CHANNEL)
            .build(engine, entity)
        return entity
    }

    private fun destroyLoaded(entry: Loaded) {
        if (entry.inScene) scene.removeEntities(entry.asset.entities)
        entry.resources?.let {
            it.asyncCancelLoad()
            it.destroy()
        }
        modelLoader.destroyAsset(entry.asset)
    }

    fun destroy() {
        update(emptyList())
        for (entity in shadowAreas) {
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        engine.destroyVertexBuffer(shadowVertices)
        engine.destroyIndexBuffer(shadowIndices)
    }

    private companion object {
        const val SHADOW_AREA_METRES = 12f
        const val SAME_HEIGHT_METRES = 0.05f
        val FACING_UP = floatArrayOf(-0.70710678f, 0f, 0f, 0.70710678f)
    }
}
