package com.arhomedecor.app.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer

/**
 * Puts the real room's depth into the depth buffer (see real_depth.mat), after the camera image,
 * grids and paint and before the furniture, so that real objects hide furniture behind them.
 */
class RealDepth(private val engine: Engine, private val scene: Scene, material: Material) {
    private val entity = EntityManager.get().create()
    private val instance = material.createInstance()
    private val vertices = VertexBuffer.Builder()
        .vertexCount(4)
        .bufferCount(2)
        .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT4, 0, 16)
        .attribute(VertexBuffer.VertexAttribute.UV0, 1, VertexBuffer.AttributeType.FLOAT2, 0, 8)
        .build(engine)
    private val indices = IndexBuffer.Builder().indexCount(6).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
    private val sampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )
    private val uvs = FloatArray(8)
    private var inScene = false

    init {
        vertices.setBufferAt(engine, 0, floatBufferOf(FloatArray(16) { i ->
            when (i % 4) {
                0 -> CORNERS[i / 4 * 2]
                1 -> CORNERS[i / 4 * 2 + 1]
                2 -> 0f
                else -> 1f
            }
        }))
        vertices.setBufferAt(engine, 1, floatBufferOf(uvs))
        indices.setBuffer(engine, shortBufferOf(shortArrayOf(0, 1, 2, 2, 1, 3)))
        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vertices, indices)
            .material(0, instance)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .channel(REAL_DEPTH_CHANNEL)
            .build(engine, entity)
    }

    /**
     * Shown only while [needed] and there is depth. [ndcToUv] maps screen NDC to depth-image UV,
     * [projection] is the camera's, and [cameraAboveFloor] is in metres, null without a floor.
     */
    fun update(needed: Boolean, depth: DepthTexture, ndcToUv: FloatArray, projection: FloatArray, cameraAboveFloor: Float?) {
        val show = needed && depth.available
        if (show != inScene) {
            if (show) scene.addEntity(entity) else scene.remove(entity)
            inScene = show
        }
        if (!show) return
        var changed = false
        for (i in 0 until 4) {
            for (row in 0 until 2) {
                val value = ndcToUv[row * 3] * CORNERS[i * 2] + ndcToUv[row * 3 + 1] * CORNERS[i * 2 + 1] + ndcToUv[row * 3 + 2]
                if (uvs[i * 2 + row] != value) changed = true
                uvs[i * 2 + row] = value
            }
        }
        if (changed) vertices.setBufferAt(engine, 1, floatBufferOf(uvs))
        val uvToNdc = invertAffine2d(ndcToUv)
        instance.setParameter("depthTexture", depth.texture, sampler)
        instance.setParameter("ndcFromUvX", uvToNdc[0], uvToNdc[1], uvToNdc[2])
        instance.setParameter("ndcFromUvY", uvToNdc[3], uvToNdc[4], uvToNdc[5])
        instance.setParameter("projectionScaleOffset", projection[0], projection[5], projection[8], projection[9])
        instance.setParameter("cameraAboveFloor", cameraAboveFloor ?: 0f)
    }

    fun destroy() {
        if (inScene) scene.remove(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
        engine.destroyMaterialInstance(instance)
        engine.destroyVertexBuffer(vertices)
        engine.destroyIndexBuffer(indices)
    }

    private companion object {
        val CORNERS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    }
}
