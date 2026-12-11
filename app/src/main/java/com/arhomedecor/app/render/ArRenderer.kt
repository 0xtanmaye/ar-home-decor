package com.arhomedecor.app.render

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import android.view.Surface
import android.view.SurfaceView
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Material
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.SwapChainFlags
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.ar.core.Camera
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState

/**
 * Renders one AR frame: camera image, detected planes, wall paint, furniture and placed models.
 *
 * Must be created, used and destroyed on the main thread: the shared EGL context that ARCore
 * updates camera textures in is current there, and Filament's API is single-threaded.
 */
class ArRenderer(
    context: Context,
    surfaceView: SurfaceView,
    private val onViewportChanged: (width: Int, height: Int) -> Unit,
) : UiHelper.RendererCallback {

    private val egl = SharedEglContext()
    private val engine: Engine = Engine.create(egl.context)
    private val renderer: Renderer = engine.createRenderer()
    private val scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera = engine.createCamera(cameraEntity)
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var swapChain: SwapChain? = null

    /** Hardware sRGB output where available: exact colours and no extra post-processing pass. */
    private val srgbSwapChain = SwapChain.isSRGBSwapChainSupported(engine)
    private var colorGrading: ColorGrading? = null

    private val backgroundMaterial = loadMaterial(context, "materials/camera_background.filamat")
    private val planeMaterial = loadMaterial(context, "materials/plane.filamat")
    private val cameraBackground = CameraBackground(engine, backgroundMaterial)
    private val planeRenderer = PlaneRenderer(engine, scene, planeMaterial)
    private val realDepthMaterial = loadMaterial(context, "materials/real_depth.filamat")
    private val shadowMaterial = loadMaterial(context, "materials/floor_shadow.filamat")
    private val paintMaterial = loadMaterial(context, "materials/wall_paint.filamat")
    private val realDepth = RealDepth(engine, scene, realDepthMaterial)
    private val paintRenderer = WallPaintRenderer(engine, scene, paintMaterial)

    /** Latest ARCore depth image; unavailable on devices or sessions without depth. */
    val depth = DepthTexture(engine)

    /** Measured (raw) depth points, which build up where each surface really extends. */
    private val rawDepth = RawDepthPoints()

    /** The latest measured depth points (see [RawDepthPoints.imageTimestamp] for when they change). */
    val measuredDepth: RawDepthPoints get() = rawDepth

    /** Raw depth and coverage figures since the last call, for the stats log. */
    fun takeRawDepthSummary(): String = "${rawDepth.takeSummary()} ${planeRenderer.takeCoverageSummary()}"

    private val modelLoader = ModelLoader(engine)
    private val referenceCube = PlacedModel(modelLoader.loadGlb(context, REFERENCE_CUBE_ASSET))
    private val wallMarker = PlacedModel(modelLoader.loadGlb(context, WALL_MARKER_ASSET))

    private val furnitureRenderer = FurnitureRenderer(context, engine, scene, modelLoader, shadowMaterial)
    private val roomLight = RoomLight(engine, scene)

    /** Four samples a pixel where the phone can, for smooth furniture edges. */
    private val multisampled = SwapChain.isMSAASwapChainSupported(engine, 4)

    private val projection = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val depthIntrinsics = FloatArray(4)
    private val cameraToWorld = FloatArray(16)
    private val projectionDouble = DoubleArray(16)
    private val cameraModelMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)

    /** Maps screen NDC to camera-image and depth-image UV (see [ndcToUvAffine]). */
    val ndcToUv: FloatArray get() = cameraBackground.ndcToUv

    /** Whether the grids on detected surfaces are drawn. They are kept up to date either way. */
    var gridsVisible = true
        set(value) {
            field = value
            view.setVisibleLayers(GRID_LAYER, if (value) GRID_LAYER else 0)
        }

    val planeCounts: PlaneCounts get() = planeRenderer.counts

    /** World-space height of the floor nearest the camera, or null until one is found. */
    val floorY: Float? get() = planeRenderer.floorY

    /** How a tracked ARCore plane was classified in the last frame (null if not drawn). */
    fun planeKind(plane: Plane): PlaneKind? = planeRenderer.kindOf(plane)

    /** Whether [plane] is a piece of floor shown at another height than ARCore gave it: the larger floor's. */
    fun isMisplacedFloor(plane: Plane): Boolean = planeRenderer.isMisplacedFloor(plane)

    /** The height the floor [plane] is kept at, if ARCore slid it away from where it was measured. */
    fun heldFloorY(plane: Plane): Float? = planeRenderer.heldFloorY(plane)

    /**
     * Whether a floor or raised surface is drawn at [pose] beyond ARCore's outline of [plane],
     * because measured depth confirmed it there.
     */
    fun isConfirmedSurfaceAt(plane: Plane, pose: Pose): Boolean = planeRenderer.isConfirmedAt(plane, pose.tx(), pose.tz())

    /** World-space height of the ceiling, or null if none has been detected. */
    val ceilingY: Float? get() = planeRenderer.ceilingY
    val raisedSurfaceHeights: List<Float> get() = planeRenderer.raisedSurfaceHeights

    /** Planes ARCore permanently discarded during the last rendered frame. */
    val planesDiscardedLastFrame: Int get() = planeRenderer.discardedLastUpdate

    /** Planes ARCore has on hold after losing its place (see [PlaneRenderer.pausedPlanes]). */
    val pausedPlanes: Int get() = planeRenderer.pausedPlanes

    /** ARCore wall detections hidden because they lie on a marked wall. */
    val planesOnMarkedWalls: Int get() = planeRenderer.planesOnMarkedWalls

    /** ARCore planes drawn as walls in the last frame. */
    val detectedWalls: List<Plane> get() = planeRenderer.detectedWalls

    /** The plane's short id in the log ("P<id>"). */
    fun planeId(plane: Plane): Int = planeRenderer.idOf(plane)

    init {
        view.setScene(scene)
        view.setCamera(camera)
        view.setAntiAliasing(View.AntiAliasing.NONE)
        if (srgbSwapChain) {
            view.setPostProcessingEnabled(false)
        } else {
            // Fallback: post-processing applies the sRGB output curve; a linear tone mapper
            // keeps the camera image unchanged.
            colorGrading = ColorGrading.Builder().toneMapper(ToneMapper.Linear()).build(engine)
            view.setColorGrading(colorGrading)
        }
        view.setVisibleLayers(GRID_LAYER, GRID_LAYER)
        view.setShadowType(View.ShadowType.PCSS)
        Log.i(TAG, "sRGB swap chain supported: $srgbSwapChain, 4x MSAA: $multisampled")
        // Light values below are in output units, not physical units.
        camera.setExposure(1f)
        renderer.setClearOptions(Renderer.ClearOptions().apply { clear = true })

        scene.addEntity(cameraBackground.entity)

        uiHelper.setRenderCallback(this)
        uiHelper.attachTo(surfaceView)
    }

    /**
     * Logs where each floor's and raised surface's grid is drawn and on what evidence (tag
     * ArSurfaces), for the frame last drawn with [camera].
     */
    fun logDrawnAreas(camera: Camera) {
        if (!depth.available || camera.trackingState != TrackingState.TRACKING) return
        camera.displayOrientedPose.inverse().toMatrix(viewMatrix, 0)
        // The depth image covers the camera texture's view at lower resolution (see RawDepthPoints).
        val texture = camera.textureIntrinsics
        val focal = texture.focalLength
        val principal = texture.principalPoint
        val size = texture.imageDimensions
        val scaleX = depth.width / size[0].toFloat()
        val scaleY = depth.height / size[1].toFloat()
        depthIntrinsics[0] = focal[0] * scaleX
        depthIntrinsics[1] = focal[1] * scaleY
        depthIntrinsics[2] = principal[0] * scaleX
        depthIntrinsics[3] = principal[1] * scaleY
        camera.pose.toMatrix(cameraToWorld, 0)
        planeRenderer.logDrawnAreas(
            viewMatrix, camera.pose.ty(), projection, cameraBackground.ndcToUv, depth, depthIntrinsics, cameraToWorld,
        )
    }

    /** Development aid: colour planes by the depth check's result instead of drawing grids. */
    fun setDepthDebugView(enabled: Boolean) = planeRenderer.setDebugView(enabled)

    fun attachSession(session: Session) {
        cameraBackground.attachTo(session)
    }

    /** What the user has placed: null poses hide the object. */
    class Content(
        val referenceCubePose: Pose?,
        val wallMarkerPose: Pose?,
        val walls: List<ManualWall>,
        /** How far each wall ARCore detected is drawn from where ARCore puts it (see PlaneRenderer.update). */
        val wallCorrections: Map<Plane, Float>,
        val furniture: List<FurnitureItem>,
    )

    /** Draws the frame returned by the latest Session.update(). */
    fun render(session: Session, frame: Frame, frameTimeNanos: Long, content: Content) {
        val chain = swapChain ?: return
        // Make ARCore's texture update (done in the shared context) visible to Filament's context.
        GLES30.glFlush()

        cameraBackground.update(frame)
        depth.update(frame)
        val arCamera = frame.camera
        arCamera.getProjectionMatrix(projection, 0, NEAR_METRES, FAR_METRES)
        planeRenderer.setDepthInputs(depth.texture, cameraBackground.ndcToUv, projection, depth.available)

        for (i in 0 until 16) projectionDouble[i] = projection[i].toDouble()
        camera.setCustomProjection(projectionDouble, NEAR_METRES.toDouble(), FAR_METRES.toDouble())
        if (arCamera.trackingState == TrackingState.TRACKING) {
            arCamera.displayOrientedPose.toMatrix(cameraModelMatrix, 0)
            camera.setModelMatrix(cameraModelMatrix)
        }

        val measured = if (depth.available && rawDepth.update(frame)) rawDepth else null
        planeRenderer.update(session, frame, content.walls, content.wallCorrections, depth.available, measured, arCamera.pose, frameTimeNanos)
        paintRenderer.update(content.walls, cameraBackground.currentTexture, depth, cameraBackground.ndcToUv)
        roomLight.update(frame)
        furnitureRenderer.update(content.furniture)
        realDepth.update(
            content.furniture.isNotEmpty(), depth, cameraBackground.ndcToUv, projection,
            floorY?.let { arCamera.displayOrientedPose.ty() - it },
        )
        referenceCube.place(content.referenceCubePose)
        wallMarker.place(content.wallMarkerPose)

        if (renderer.beginFrame(chain, frameTimeNanos)) {
            renderer.render(view)
            renderer.endFrame()
        }
    }

    /** A loaded model that is shown at a pose, or hidden. */
    private inner class PlacedModel(val asset: FilamentAsset) {
        private var inScene = false

        fun place(pose: Pose?) {
            if (pose == null) {
                if (inScene) {
                    scene.removeEntities(asset.entities)
                    inScene = false
                }
                return
            }
            pose.toMatrix(modelMatrix, 0)
            val transforms = engine.transformManager
            transforms.setTransform(transforms.getInstance(asset.root), modelMatrix)
            if (!inScene) {
                scene.addEntities(asset.entities)
                inScene = true
            }
        }

        fun destroy() {
            place(null)
            modelLoader.destroyAsset(asset)
        }
    }

    // UiHelper callbacks (main thread).

    override fun onNativeWindowChanged(surface: Surface) {
        swapChain?.let(engine::destroySwapChain)
        var flags = uiHelper.swapChainFlags
        if (srgbSwapChain) flags = flags or SwapChainFlags.CONFIG_SRGB_COLORSPACE
        if (multisampled) flags = flags or SwapChainFlags.CONFIG_MSAA_4_SAMPLES
        swapChain = engine.createSwapChain(surface, flags)
    }

    override fun onDetachedFromSurface() {
        swapChain?.let {
            engine.destroySwapChain(it)
            // The surface is about to be destroyed: make sure Filament has finished with it.
            engine.flushAndWait()
        }
        swapChain = null
    }

    override fun onResized(width: Int, height: Int) {
        view.setViewport(Viewport(0, 0, width, height))
        onViewportChanged(width, height)
    }

    fun destroy() {
        uiHelper.detach()
        referenceCube.destroy()
        wallMarker.destroy()
        furnitureRenderer.destroy()
        modelLoader.destroy()
        planeRenderer.destroy()
        paintRenderer.destroy()
        realDepth.destroy()
        roomLight.destroy()
        depth.destroy()
        cameraBackground.destroy()
        engine.destroyMaterial(planeMaterial)
        engine.destroyMaterial(realDepthMaterial)
        engine.destroyMaterial(shadowMaterial)
        engine.destroyMaterial(paintMaterial)
        engine.destroyMaterial(backgroundMaterial)
        colorGrading?.let(engine::destroyColorGrading)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        swapChain?.let(engine::destroySwapChain)
        swapChain = null
        engine.destroy()
        // Filament is gone, so the camera textures can be deleted from the shared context.
        cameraBackground.deleteGlTextures()
        egl.release()
    }

    private fun loadMaterial(context: Context, path: String): Material {
        val buffer = context.readAssetToDirectBuffer(path)
        return Material.Builder().payload(buffer, buffer.remaining()).build(engine)
    }

    companion object {
        private const val TAG = "ArRenderer"
        private const val NEAR_METRES = 0.05f
        private const val FAR_METRES = 30f
        const val REFERENCE_CUBE_ASSET = "models/reference_cube_50cm.glb"
        const val WALL_MARKER_ASSET = "models/marker_4cm.glb"
        const val REFERENCE_CUBE_EDGE_METRES = 0.5f

        init {
            Gltfio.init()
        }
    }
}
