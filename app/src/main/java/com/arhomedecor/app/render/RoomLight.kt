package com.arhomedecor.app.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.ar.core.Frame
import com.google.ar.core.LightEstimate
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The light on virtual objects: a soft lamp from above that casts shadows, and a plain room (pale
 * ceiling, darker floor, one window) to reflect, both as bright and as tinted as ARCore estimates
 * the real room to be.
 */
class RoomLight(private val engine: Engine, private val scene: Scene) {
    private val lamp = EntityManager.get().create()
    private val reflections = buildReflections()
    private val indirect = IndirectLight.Builder()
        .reflections(reflections)
        // Two bands of spherical harmonics: light from all around, and more from above (y).
        .irradiance(2, floatArrayOf(0.32f, 0.32f, 0.32f, 0.14f, 0.14f, 0.14f, 0f, 0f, 0f, 0f, 0f, 0f))
        .intensity(1f)
        .build(engine)

    /** Brightness relative to a normally lit room, and the light's colour, both smoothed. */
    private var brightness = 1f
    private val tint = floatArrayOf(1f, 1f, 1f)
    private val estimate = FloatArray(4)

    init {
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 1f, 1f)
            .intensity(LAMP_INTENSITY)
            .direction(0.25f, -1f, -0.35f)
            .castShadows(true)
            .shadowOptions(shadowOptions())
            .build(engine, lamp)
        scene.addEntity(lamp)
        scene.setIndirectLight(indirect)
    }

    /**
     * Filament 1.77's Java class starts with every option at zero, which means no shadows, so all
     * are set here: to the defaults in Filament's LightManager.h except where noted.
     */
    private fun shadowOptions() = LightManager.ShadowOptions().apply {
        mapSize = 2048 // finer, for chair legs
        shadowCascades = 1
        setCascadeSplitPositions(0.125f, 0.25f, 0.5f)
        constantBias = 0.001f
        normalBias = 1f
        shadowFar = 8f // sharper: nothing further away is furniture in the same room
        shadowNearHint = 1f
        shadowFarHint = 100f
        stable = true // no shimmering as the phone moves
        lispsm = true
        polygonOffsetConstant = 0.5f
        polygonOffsetSlope = 2f
        screenSpaceContactShadows = false
        stepCount = 8
        maxShadowDistance = 0.3f
        shadowBulbRadius = 0.06f // a soft, indoor shadow
        // No rotation: Filament 1.77's Java binding passes these on as (w, x, y, z).
        setTransform(1f, 0f, 0f, 0f)
        penumbraScale = 1f
        penumbraRatioScale = 1f
    }

    /** Follows ARCore's estimate of the light in the camera image. */
    fun update(frame: Frame) {
        val light = frame.lightEstimate
        if (light.state != LightEstimate.State.VALID) return
        light.getColorCorrection(estimate, 0)
        val strongest = max(estimate[0], max(estimate[1], estimate[2]))
        if (strongest <= 0f) return
        for (i in 0 until 3) tint[i] += SMOOTHING * (estimate[i] / strongest - tint[i])
        brightness += SMOOTHING * ((light.pixelIntensity / NORMAL_PIXEL_INTENSITY).coerceIn(0.45f, 1.25f) - brightness)
        val lights = engine.lightManager
        val instance = lights.getInstance(lamp)
        lights.setColor(instance, tint[0], tint[1], tint[2])
        lights.setIntensity(instance, LAMP_INTENSITY * brightness)
        indirect.intensity = brightness
    }

    /**
     * A small cube map of the plain room, blurrier in each smaller level, as Filament reflects
     * rougher materials from smaller levels.
     */
    // Texture.PixelBufferDescriptor is deprecated in favour of the top-level class, but
    // Texture.setImage() in Filament 1.77 only accepts the nested type.
    @Suppress("DEPRECATION")
    private fun buildReflections(): Texture {
        val texture = Texture.Builder()
            .width(REFLECTION_SIZE)
            .height(REFLECTION_SIZE)
            .levels(REFLECTION_LEVELS)
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(Texture.InternalFormat.R11F_G11F_B10F)
            .build(engine)
        for (level in 0 until REFLECTION_LEVELS) {
            val size = REFLECTION_SIZE shr level
            val values = FloatArray(6 * size * size * 3)
            var at = 0
            for (face in 0 until 6) for (row in 0 until size) for (column in 0 until size) {
                val light = roomLightFrom(cubeDirection(face, (column + 0.5f) / size, (row + 0.5f) / size), level)
                repeat(3) { values[at++] = light }
            }
            texture.setImage(
                engine, level, 0, 0, 0, size, size, 6,
                Texture.PixelBufferDescriptor(floatBufferOf(values), Texture.Format.RGB, Texture.Type.FLOAT),
            )
        }
        return texture
    }

    fun destroy() {
        scene.setIndirectLight(null)
        engine.destroyIndirectLight(indirect)
        engine.destroyTexture(reflections)
        engine.destroyEntity(lamp)
        EntityManager.get().destroy(lamp)
    }

    private companion object {
        // In output units, not physical ones (the camera's exposure is 1).
        const val LAMP_INTENSITY = 2f
        const val REFLECTION_SIZE = 32
        const val REFLECTION_LEVELS = 5

        /** ARCore's average pixel intensity (0..1, as displayed) in a normally lit room. */
        const val NORMAL_PIXEL_INTENSITY = 0.45f

        /** Share of each new estimate taken over per camera frame: settles within a second. */
        const val SMOOTHING = 0.08f
    }
}

/** Unit direction through a cube map face (+X, -X, +Y, -Y, +Z, -Z) at texture coordinates (s, t). */
private fun cubeDirection(face: Int, s: Float, t: Float): FloatArray {
    val a = 2 * s - 1
    val b = 2 * t - 1
    val d = when (face) {
        0 -> floatArrayOf(1f, -b, -a)
        1 -> floatArrayOf(-1f, -b, a)
        2 -> floatArrayOf(a, 1f, b)
        3 -> floatArrayOf(a, -1f, -b)
        4 -> floatArrayOf(a, -b, 1f)
        else -> floatArrayOf(-a, -b, -1f)
    }
    val length = sqrt(dot(d, d))
    return FloatArray(3) { d[it] / length }
}

private val WINDOW_DIRECTION = floatArrayOf(0.48f, 0.6f, 0.64f)

private fun roomLightFrom(direction: FloatArray, level: Int): Float {
    val room = 0.3f + 0.2f * direction[1]
    // The window's light spreads out, and so gets dimmer, as reflections get blurrier.
    val sharpness = 60f / (1 shl (2 * level)).toFloat()
    val window = 2.5f / (1 + 2 * level) * max(0f, dot(direction, WINDOW_DIRECTION)).pow(sharpness)
    return room + window
}
