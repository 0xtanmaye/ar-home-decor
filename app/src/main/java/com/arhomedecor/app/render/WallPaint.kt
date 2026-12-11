package com.arhomedecor.app.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.ar.core.TrackingState

/** A paint colour, as a name and sRGB value (0xRRGGBB). */
class PaintColor(val name: String, val rgb: Int)

/** Colours on offer. Recordings refer to them by place in this list, so add new ones at the end. */
val PAINT_COLORS = listOf(
    PaintColor("Terracotta", 0xC8694A),
    PaintColor("Sage", 0x9CAF88),
    PaintColor("Sky", 0x8FB8DE),
    PaintColor("Navy", 0x2F4468),
    PaintColor("Mustard", 0xE0B04A),
    PaintColor("Blush", 0xE8B9B0),
    PaintColor("Teal", 0x3F8F8B),
    PaintColor("Lavender", 0xB9A7D6),
    PaintColor("Sand", 0xDCC7A1),
    PaintColor("Charcoal", 0x55585C),
)

/** Order matters: wall_paint.mat and session recordings use the ordinals. */
enum class PaintPattern(val label: String) {
    PLAIN("Plain"),
    STRIPES("Stripes"),
    DIAMONDS("Diamonds"),
    BRICKS("Bricks"),
    TWO_TONE("Two-tone"),
}

/** New paint on a wall. */
class WallPaint(
    val color: PaintColor,
    val pattern: PaintPattern,
    /** The real wall's colour as the camera sees it now, in linear RGB (see WallPainter). */
    var wallColor: FloatArray,
    /** The wall was only created to be painted, so it goes when the paint is removed. */
    val ownsWall: Boolean,
)

/** Draws painted walls (see wall_paint.mat) over the camera image. */
class WallPaintRenderer(private val engine: Engine, private val scene: Scene, private val material: Material) {
    private class PaintMesh(val entity: Int, val instance: MaterialInstance, val vertices: VertexBuffer, val indices: IndexBuffer) {
        var inScene = false
    }

    private val meshes = HashMap<ManualWall, PaintMesh>()
    private val transform = FloatArray(16)
    private val cameraSampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )

    /** [ndcToUv] maps screen NDC to camera-image and depth-image UV (see [ndcToUvAffine]). */
    fun update(walls: List<ManualWall>, cameraTexture: Texture?, depth: DepthTexture, ndcToUv: FloatArray) {
        val painted = if (cameraTexture == null) emptyList() else walls.filter { it.paint != null }
        val iterator = meshes.entries.iterator()
        while (iterator.hasNext()) {
            val (wall, mesh) = iterator.next()
            if (wall in painted) continue
            destroyMesh(mesh)
            iterator.remove()
        }
        for (wall in painted) {
            val mesh = meshes.getOrPut(wall) { createMesh(wall) }
            val tracking = wall.anchor.trackingState == TrackingState.TRACKING
            if (tracking != mesh.inScene) {
                if (tracking) scene.addEntity(mesh.entity) else scene.remove(mesh.entity)
                mesh.inScene = tracking
            }
            if (!tracking) continue
            wall.pose().toMatrix(transform, 0)
            engine.transformManager.setTransform(engine.transformManager.getInstance(mesh.entity), transform)
            bind(mesh.instance, wall.paint!!, cameraTexture!!, depth, ndcToUv)
        }
    }

    private fun bind(m: MaterialInstance, paint: WallPaint, cameraTexture: Texture, depth: DepthTexture, ndcToUv: FloatArray) {
        val first = srgbToLinear(paint.color.rgb)
        val second = secondColor(first, paint.pattern)
        m.setParameter("cameraTexture", cameraTexture, cameraSampler)
        m.setParameter("depthTexture", depth.texture, cameraSampler)
        m.setParameter("depthEnabled", if (depth.available) 1f else 0f)
        m.setParameter("uvFromNdcU", ndcToUv[0], ndcToUv[1], ndcToUv[2])
        m.setParameter("uvFromNdcV", ndcToUv[3], ndcToUv[4], ndcToUv[5])
        m.setParameter("paintColor", first[0], first[1], first[2])
        m.setParameter("secondColor", second[0], second[1], second[2])
        m.setParameter("pattern", paint.pattern.ordinal.toFloat())
        val wall = paint.wallColor
        m.setParameter("wallColor", wall[0], wall[1], wall[2])
        m.setParameter("light", paintLight(luminance(wall)))
    }

    private fun createMesh(wall: ManualWall): PaintMesh {
        val outline = wall.outline
        val positions = FloatArray(12)
        for (i in 0 until 4) {
            for (axis in 0 until 3) {
                positions[i * 3 + axis] = outline[i * 2] * wall.alongWall[axis] + outline[i * 2 + 1] * UP[axis]
            }
        }
        val vertices = VertexBuffer.Builder()
            .vertexCount(4)
            .bufferCount(2)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.UV0, 1, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        vertices.setBufferAt(engine, 0, floatBufferOf(positions))
        vertices.setBufferAt(engine, 1, floatBufferOf(outline))
        val indices = IndexBuffer.Builder().indexCount(6).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        indices.setBuffer(engine, shortBufferOf(shortArrayOf(0, 1, 2, 0, 2, 3)))
        val instance = material.createInstance()
        val entity = EntityManager.get().create()
        engine.transformManager.create(entity)
        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vertices, indices)
            .material(0, instance)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            // Before the grids (default 4), so that they stay visible on top.
            .priority(3)
            .build(engine, entity)
        return PaintMesh(entity, instance, vertices, indices)
    }

    private fun destroyMesh(mesh: PaintMesh) {
        if (mesh.inScene) scene.remove(mesh.entity)
        engine.destroyEntity(mesh.entity)
        EntityManager.get().destroy(mesh.entity)
        engine.destroyMaterialInstance(mesh.instance)
        engine.destroyVertexBuffer(mesh.vertices)
        engine.destroyIndexBuffer(mesh.indices)
    }

    fun destroy() {
        meshes.values.forEach(::destroyMesh)
        meshes.clear()
    }
}

/** How much light plain walls typically reflect: most are white or pale. */
private const val TYPICAL_WALL_REFLECTANCE = 0.7f

/**
 * The light falling on a wall that looks [wallLuminance] bright (linear), taking it for a typical
 * pale one: new paint reflects its own colour's share of the same light, so it is as dim or
 * bright as the room. Limited, because a wall that is dark itself would make its room look dark.
 */
internal fun paintLight(wallLuminance: Float): Float = (wallLuminance / TYPICAL_WALL_REFLECTANCE).coerceIn(0.35f, 1.1f)

internal fun luminance(linear: FloatArray): Float = 0.2126f * linear[0] + 0.7152f * linear[1] + 0.0722f * linear[2]

internal fun srgbToLinear(value: Float): Float =
    if (value <= 0.04045f) value / 12.92f else Math.pow((value + 0.055) / 1.055, 2.4).toFloat()

internal fun srgbToLinear(rgb: Int): FloatArray =
    FloatArray(3) { srgbToLinear(((rgb shr (16 - 8 * it)) and 0xFF) / 255f) }

/** The pattern's other colour: pale mortar for bricks, otherwise the paint mixed with white. */
private fun secondColor(first: FloatArray, pattern: PaintPattern): FloatArray = when (pattern) {
    PaintPattern.BRICKS -> floatArrayOf(0.62f, 0.60f, 0.56f)
    else -> FloatArray(3) { first[it] * 0.35f + 0.8f * 0.65f }
}
