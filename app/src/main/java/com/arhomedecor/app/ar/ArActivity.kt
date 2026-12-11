package com.arhomedecor.app.ar

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import com.arhomedecor.app.device.ArCoreSessionLock
import com.arhomedecor.app.device.DeviceCapabilityChecker
import com.arhomedecor.app.render.ArRenderer
import com.arhomedecor.app.render.ManualWall
import com.arhomedecor.app.render.PAINT_COLORS
import com.arhomedecor.app.render.PaintPattern
import com.arhomedecor.app.render.PlaneKind
import com.arhomedecor.app.render.wallFromFloorPoints
import com.arhomedecor.app.render.wallOutline
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Intent extra (debuggable builds only): file name of a recording to play back instead of the camera. */
const val EXTRA_PLAYBACK = "playback"

/** Intent extra (debuggable builds only): true to show the depth check's debug colours. */
const val EXTRA_DEPTH_DEBUG = "depthDebug"

/**
 * Live AR view: camera feed, detected floors/walls, furniture and wall paint, and a reference
 * cube to check sizes with. Everything per-frame runs on the main thread in a Choreographer callback.
 */
class ArActivity : ComponentActivity(), Choreographer.FrameCallback {

    private lateinit var renderer: ArRenderer
    private var session: Session? = null
    private var installRequested = false
    private var running = false

    private var viewportWidth = 0
    private var viewportHeight = 0

    /** User actions waiting for the next frame (see [UserAction]). */
    private val pendingActions = ArrayDeque<UserAction>()
    private var mode = PlacementMode.FURNITURE
    private val furniture = FurnitureEditor(heldFloorY = { renderer.heldFloorY(it) })
    private lateinit var painter: WallPainter
    private var paintColor = 0
    private var paintPattern = 0
    private var cubeAnchor: Anchor? = null
    private val walls = ArrayList<ManualWall>()
    /** First tap along a wall's base, waiting for the second. */
    private var wallStartAnchor: Anchor? = null

    private var lastCameraTimestamp = 0L
    private var frameCpuNanosTotal = 0L
    private var frameCpuNanosMax = 0L
    private var framesTimed = 0

    private var lastTrackingState: TrackingState? = null
    private var lastFailureReason: TrackingFailureReason? = null
    private var visiblePlanes = 0
    private var mapOnHold = false
    private var lastFrameNanos = 0L
    private var notice: String? = null
    private var noticeNanos = 0L

    private val fpsCounter = FpsCounter()
    private val floorProbe = FloorDepthProbe()
    private var floorProbeResult: FloorDepthProbe.Result? = null
    private val wallProbe = WallDepthProbe()
    private var wallProbeResult: FloorDepthProbe.Result? = null
    private val wallCorrections = HashMap<ManualWall, WallCorrection>()
    private var lastWallDepthTimestamp = -1L

    /** For walls ARCore detected: readings so far, and how far each is drawn from ARCore's pose. */
    private val detectedWallReadings = HashMap<Plane, WallCorrection>()
    private val detectedWallCorrections = HashMap<Plane, Float>()

    // Feature points ARCore tracked in each frame since the last stats line (see countFeaturePoints).
    private var featurePointsTotal = 0L
    private var featurePointsMin = Int.MAX_VALUE
    private var featureFrames = 0
    private var featurePointsLastFrame = 0
    private val fewFeaturesWarning = FewFeaturesWarning()
    private var lastStatusNanos = 0L
    private var lastLogNanos = 0L
    private val status = MutableStateFlow(ArStatus(mode = mode))

    /** Recording and playback are development tools, offered only in debuggable builds. */
    private val devTools by lazy { applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 }
    private val recorder by lazy { SessionRecorder(java.io.File(filesDir, RECORDINGS_DIR)) }
    /** Recording to play back instead of the camera, from the launching intent. */
    private var playbackRequest: String? = null
    private var recordingStartNanos = 0L
    private var recordModeOnNextFrame = false
    private var recordingLimitReached = false
    private var playbackEndLogged = false

    private val choreographer: Choreographer = Choreographer.getInstance()

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) showError("Camera access is needed for live AR.")
    }

    @SuppressLint("ClickableViewAccessibility") // Taps place objects in 3D; there is no 2D click target.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val surfaceView = SurfaceView(this)
        renderer = ArRenderer(this, surfaceView) { width, height ->
            viewportWidth = width
            viewportHeight = height
            applyDisplayGeometry()
        }
        painter = WallPainter(renderer)

        var dragging = false
        val gestures = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean {
                    dragging = false
                    return true
                }

                override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                    if (mode != PlacementMode.FURNITURE || e1 == null || viewportWidth == 0 || viewportHeight == 0) return true
                    if (!dragging) enqueue(UserAction.StartDrag(e1.x / viewportWidth, e1.y / viewportHeight))
                    dragging = true
                    // Only the finger's latest position in each frame matters.
                    if (pendingActions.lastOrNull() is UserAction.Drag) pendingActions.removeLast()
                    enqueue(UserAction.Drag(e2.x / viewportWidth, e2.y / viewportHeight))
                    return true
                }

                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    if (viewportWidth > 0 && viewportHeight > 0) {
                        enqueue(UserAction.Tap(e.x / viewportWidth, e.y / viewportHeight))
                    }
                    return true
                }
            },
        )
        val twist = TwistDetector { radians -> if (mode == PlacementMode.FURNITURE) enqueue(UserAction.Turn(radians)) }
        surfaceView.setOnTouchListener { _, event -> if (twist.onTouchEvent(event)) true else gestures.onTouchEvent(event) }

        val overlay = ComposeView(this).apply {
            setContent {
                MaterialTheme {
                    val current by status.collectAsState()
                    ArOverlay(
                        current,
                        CUBE_EDGE_CENTIMETRES,
                        onModeChange = { enqueue(UserAction.SetMode(it)) },
                        onClearWalls = { enqueue(UserAction.ClearWalls) },
                        onMarkProblem = { enqueue(UserAction.MarkProblem) },
                        onChooseFurniture = { enqueue(UserAction.ChooseFurniture(it)) },
                        onTurnFurniture = { enqueue(UserAction.Turn(it)) },
                        onRemoveFurniture = { enqueue(UserAction.RemoveFurniture) },
                        onChoosePaint = { color, pattern -> enqueue(UserAction.ChoosePaint(color, pattern)) },
                        onRemovePaint = { enqueue(UserAction.RemovePaint) },
                        onShowGrids = { visible ->
                            renderer.gridsVisible = visible
                            status.update { it.copy(gridsVisible = visible) }
                        },
                    )
                }
            }
        }
        setContentView(
            FrameLayout(this).apply {
                addView(surfaceView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            },
        )

        if (devTools) {
            playbackRequest = intent.getStringExtra(EXTRA_PLAYBACK)
            renderer.setDepthDebugView(intent.getBooleanExtra(EXTRA_DEPTH_DEBUG, false))
            status.update { it.copy(devTools = true, playback = playbackRequest) }
        }
        if (!DeviceCapabilityChecker.hasCameraPermission(this)) {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!DeviceCapabilityChecker.hasCameraPermission(this)) return
        val activeSession = session ?: createSession() ?: return
        playbackRequest?.let { name ->
            // Only before the session's first resume; afterwards the playback just continues.
            playbackRequest = null
            if (!recorder.startPlayback(activeSession, name)) {
                showError("Could not play back $name.")
                return
            }
            // Switching the session to a dataset drops its camera textures and display geometry.
            renderer.attachSession(activeSession)
            applyDisplayGeometry()
        }
        try {
            activeSession.resume()
        } catch (e: CameraNotAvailableException) {
            Log.e(TAG, "Camera not available", e)
            showError("The camera is not available. Close other camera apps and try again.")
            return
        }
        running = true
        choreographer.postFrameCallback(this)
        if (devTools && !recorder.isPlayingBack) startRecording(activeSession)
    }

    override fun onPause() {
        super.onPause()
        running = false
        choreographer.removeFrameCallback(this)
        // Stopped before pausing, so that a marked recording is renamed (pausing would also end it).
        session?.let(recorder::stopRecording)
        session?.pause()
        status.update { it.copy(recordingSeconds = null, problemMarked = false, recordingLimitReached = false) }
    }

    /**
     * Debug builds record every live session from the start, so that whatever goes wrong can be
     * replayed (see [SessionRecorder]). Each return to this screen starts a new recording.
     */
    private fun startRecording(session: Session) {
        if (recorder.startRecording(session)) {
            recordingStartNanos = System.nanoTime() // the same clock as frame times
            recordModeOnNextFrame = true
            recordingLimitReached = false
            status.update { it.copy(recordingSeconds = 0, problemMarked = false, recordingLimitReached = false) }
        } else {
            showNotice("Could not start recording this session.")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pendingActions.clear()
        cubeAnchor?.detach()
        cubeAnchor = null
        furniture.clear()
        clearWalls()
        session?.close()
        session = null
        renderer.destroy()
    }

    private fun createSession(): Session? {
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    // Play Store opens; onResume runs again when the user comes back.
                    installRequested = true
                    return null
                }
                ArCoreApk.InstallStatus.INSTALLED -> Unit
            }
            val newSession = synchronized(ArCoreSessionLock) { Session(this) }
            newSession.configure(
                Config(newSession).apply {
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                    // Don't block on the camera: render at display rate with the newest image.
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    focusMode = Config.FocusMode.AUTO
                    // Furniture is lit as brightly as the room.
                    lightEstimationMode = Config.LightEstimationMode.AMBIENT_INTENSITY
                    // Depth lets planes be checked against the real surface; optional, so
                    // devices without it still get plain plane rendering.
                    depthMode = if (newSession.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                        Config.DepthMode.AUTOMATIC
                    } else {
                        Config.DepthMode.DISABLED
                    }
                },
            )
            renderer.attachSession(newSession)
            session = newSession
            applyDisplayGeometry()
            return newSession
        } catch (e: Exception) {
            Log.e(TAG, "Could not create AR session", e)
            showError(
                when (e) {
                    is UnavailableUserDeclinedInstallationException ->
                        "Google Play Services for AR is needed for live AR."
                    is UnavailableDeviceNotCompatibleException -> "This device doesn't support live AR."
                    is UnavailableApkTooOldException -> "Please update Google Play Services for AR."
                    is UnavailableSdkTooOldException -> "Please update this app."
                    else -> "AR could not start: ${e.message}"
                },
            )
            return null
        }
    }

    private fun applyDisplayGeometry() {
        if (viewportWidth == 0 || viewportHeight == 0) return
        session?.setDisplayGeometry(displayRotation(), viewportWidth, viewportHeight)
    }

    @Suppress("DEPRECATION") // Activity.display needs API 30; minSdk is 24.
    private fun displayRotation(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display!!.rotation else windowManager.defaultDisplay.rotation

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        choreographer.postFrameCallback(this)
        val activeSession = session ?: return

        val frame = try {
            activeSession.update()
        } catch (e: CameraNotAvailableException) {
            Log.e(TAG, "Camera lost", e)
            showError("The camera was disconnected. Close and reopen this screen.")
            return
        }
        // Before the check below: once a recording has been played to its end, no new images come.
        if (!playbackEndLogged && recorder.playbackEnded(activeSession)) {
            playbackEndLogged = true
            Log.i(EVENT_TAG, "playback finished: ${recorder.playbackName}")
            // Without new images there are no more status updates either, so show it now.
            status.update { it.copy(notice = PLAYBACK_FINISHED_NOTICE) }
        }
        // No camera image yet (first frames after resume), or no new one since the last draw:
        // the camera runs slower than the display, and redrawing the same image and pose would
        // only cost battery and heat.
        if (frame.timestamp == 0L || frame.timestamp == lastCameraTimestamp) return
        lastCameraTimestamp = frame.timestamp
        val cpuStart = System.nanoTime()

        lastFrameNanos = frameTimeNanos
        val camera = frame.camera
        handleActions(activeSession, frame, camera)
        furniture.followFloors()
        val content = ArRenderer.Content(
            referenceCubePose = cubeAnchor?.takeIf { it.trackingState == TrackingState.TRACKING }?.pose,
            wallMarkerPose = wallStartAnchor?.takeIf { it.trackingState == TrackingState.TRACKING }?.pose,
            walls = walls,
            wallCorrections = detectedWallCorrections,
            furniture = furniture.items,
        )
        if (camera.trackingState == TrackingState.TRACKING && walls.any { it.paint != null }) {
            painter.updateColors(frame, ScreenView(camera), viewportWidth, viewportHeight, walls, frameTimeNanos)
        }
        renderer.render(activeSession, frame, frameTimeNanos, content)
        countFeaturePoints(frame, camera, frameTimeNanos)
        logTrackingEvents(camera, frameTimeNanos)

        fpsCounter.onFrame(frameTimeNanos)
        publishStatus(frame, camera, frameTimeNanos)

        val cpuNanos = System.nanoTime() - cpuStart
        frameCpuNanosTotal += cpuNanos
        frameCpuNanosMax = maxOf(frameCpuNanosMax, cpuNanos)
        framesTimed++
    }

    private fun enqueue(action: UserAction) {
        pendingActions.addLast(action)
    }

    private fun handleActions(session: Session, frame: Frame, camera: Camera) {
        recorder.checkRecording(session)
        if (recorder.recordingName != null &&
            lastFrameNanos - recordingStartNanos >= SessionRecorder.MAX_RECORDING_SECONDS * 1_000_000_000L
        ) {
            recorder.stopRecording(session)
            recordingLimitReached = true
        }
        // While playing back, the recording's own actions are repeated. Live ones are added, so
        // that furniture and paint can be tried out in a recorded room.
        val replayed = if (recorder.isPlayingBack) {
            recorder.recordedActions(frame).onEach { Log.i(EVENT_TAG, "replaying $it") }
        } else {
            emptyList()
        }
        val actions = replayed + pendingActions
        pendingActions.clear()
        // Playback starts in the default mode, so a recording first notes the mode it began in.
        val initialMode = if (recordModeOnNextFrame) listOf(UserAction.SetMode(mode)) else emptyList()
        recordModeOnNextFrame = false
        recorder.record(frame, initialMode + actions)
        for (action in actions) {
            when (action) {
                is UserAction.Tap -> if (camera.trackingState == TrackingState.TRACKING) {
                    val x = action.x * viewportWidth
                    val y = action.y * viewportHeight
                    when (mode) {
                        PlacementMode.CUBE -> placeCube(frame, x, y)
                        PlacementMode.WALL -> markWallPoint(session, frame, camera, x, y)
                        PlacementMode.FURNITURE -> {
                            val spot = furnitureSpot(frame, x, y)
                            if (furniture.chosen != null) {
                                if (spot == null) showNotice(NO_FLOOR_HERE_NOTICE) else notice = null
                            }
                            furniture.tap(ScreenView(camera), action.x, action.y, spot)
                        }
                        PlacementMode.PAINT -> paintWall(session, frame, camera, action.x, action.y)
                    }
                }
                is UserAction.ChooseFurniture -> furniture.choose(action.index)
                is UserAction.StartDrag -> if (camera.trackingState == TrackingState.TRACKING) {
                    furniture.startDrag(ScreenView(camera), action.x, action.y)
                }
                is UserAction.Drag -> if (camera.trackingState == TrackingState.TRACKING) {
                    furniture.drag(ScreenView(camera), action.x, action.y) { x, y -> furnitureSpot(frame, x * viewportWidth, y * viewportHeight) }
                }
                is UserAction.Turn -> furniture.turn(action.radians)
                UserAction.RemoveFurniture -> furniture.removeSelected()
                is UserAction.ChoosePaint -> {
                    paintColor = action.color.coerceIn(PAINT_COLORS.indices)
                    paintPattern = action.pattern.coerceIn(PaintPattern.entries.indices)
                }
                UserAction.RemovePaint -> removePaint()
                is UserAction.SetMode -> setMode(action.mode)
                UserAction.ClearWalls -> clearWalls()
                UserAction.MarkProblem -> markProblem()
            }
        }
    }

    /** Live: keeps this session's recording. Played back: shows where the problem was marked. */
    private fun markProblem() {
        when {
            recorder.isPlayingBack -> showNotice(PROBLEM_MARKED_IN_PLAYBACK_NOTICE)
            recorder.markProblem() -> showNotice(PROBLEM_MARKED_NOTICE)
            else -> showNotice(NOT_RECORDING_NOTICE)
        }
        Log.i(EVENT_TAG, "problem marked")
    }

    private fun placeCube(frame: Frame, x: Float, y: Float) {
        val hit = frame.hitTest(x, y).firstOrNull(::isHorizontalSurfaceHit) ?: return
        cubeAnchor?.detach()
        cubeAnchor = hit.createAnchor()
        Log.i(TAG, String.format(Locale.US, "Placed reference cube %.2f m from camera", hit.distance))
    }

    /**
     * Where furniture can stand at ([x], [y]): on a surface known to be there, or otherwise on the
     * floor, which is flat and goes on beyond what ARCore has outlined.
     */
    private fun furnitureSpot(frame: Frame, x: Float, y: Float): HitResult? {
        val hits = frame.hitTest(x, y)
        return hits.firstOrNull(::isHorizontalSurfaceHit) ?: hits.firstOrNull(::isFloorLevelHit)
    }

    private fun paintWall(session: Session, frame: Frame, camera: Camera, x: Float, y: Float) {
        val painted = painter.paint(
            session, frame, ScreenView(camera), x, y, viewportWidth, viewportHeight,
            walls, detectedWallCorrections, PAINT_COLORS[paintColor], PaintPattern.entries[paintPattern],
        )
        if (painted) notice = null else showNotice(NO_WALL_HERE_NOTICE)
    }

    /** Takes the paint off every wall; walls that were only there to be painted go too. */
    private fun removePaint() {
        val (created, marked) = walls.partition { it.paint?.ownsWall == true }
        created.forEach {
            it.anchor.detach()
            wallCorrections.remove(it)
        }
        walls.removeAll(created.toSet())
        marked.forEach { it.paint = null }
    }

    /**
     * Wall marking: the first tap on the floor at the wall's base is kept as a marker; the second
     * defines the wall's direction. Floor hits outside ARCore's floor outline are accepted: the
     * floor is flat, and its outline often stops short of a plain wall.
     */
    private fun markWallPoint(session: Session, frame: Frame, camera: Camera, x: Float, y: Float) {
        val hit = frame.hitTest(x, y).firstOrNull(::isFloorLevelHit) ?: return
        val heldY = (hit.trackable as? Plane)?.let(renderer::heldFloorY)
        val point = hit.hitPose.translation.let { if (heldY == null) it else pointAtHeight(ScreenView(camera).origin, it, heldY) }
        val floorY = point[1]
        val start = wallStartAnchor
        if (start == null) {
            wallStartAnchor = session.createAnchor(Pose.makeTranslation(point))
            Log.i(TAG, String.format(Locale.US, "Wall start marked %.2f m from camera", hit.distance))
            return
        }

        val geometry = wallFromFloorPoints(start.pose.translation, point, camera.pose.translation)
        if (geometry == null) {
            showNotice(WALL_TAPS_TOO_CLOSE_NOTICE)
            return
        }
        // Up to the ceiling when one is detected at a plausible height, otherwise a typical room height.
        val height = renderer.ceilingY?.let { it - floorY }?.takeIf { it in 2.0f..4.0f } ?: DEFAULT_WALL_HEIGHT_METRES
        // With depth, the extra width is trimmed back to the real wall's edges; without it, keep close to the taps.
        val margin = if (renderer.depth.available) WALL_MARGIN_WITH_DEPTH_METRES else WALL_MARGIN_METRES
        val anchor = session.createAnchor(Pose.makeTranslation(geometry.midpoint))
        walls += ManualWall(anchor, geometry.alongWall, geometry.normal, wallOutline(geometry.halfLength, margin, height))
        start.detach()
        wallStartAnchor = null
        Log.i(
            TAG,
            String.format(Locale.US, "Marked wall: taps %.2f m apart, height %.2f m", geometry.halfLength * 2, height),
        )
    }

    private fun setMode(newMode: PlacementMode) {
        mode = newMode
        // A half-marked wall makes no sense once the user switches away.
        wallStartAnchor?.detach()
        wallStartAnchor = null
        status.update { it.copy(mode = newMode, wallStartPlaced = false) }
    }

    private fun clearWalls() {
        walls.forEach { it.anchor.detach() }
        walls.clear()
        wallCorrections.clear()
        wallStartAnchor?.detach()
        wallStartAnchor = null
        wallProbeResult = null
        status.update { it.copy(markedWalls = 0, wallStartPlaced = false, wallOffsetMetres = null) }
    }

    private fun showNotice(message: String) {
        notice = message
        noticeNanos = lastFrameNanos
    }

    /**
     * Logs tracking changes as they happen (the stats line is only once a second, so short
     * losses would be missed) and detects ARCore discarding its whole map.
     */
    private fun logTrackingEvents(camera: Camera, frameTimeNanos: Long) {
        val state = camera.trackingState
        val reason = camera.trackingFailureReason
        if (state != lastTrackingState || reason != lastFailureReason) {
            Log.i(EVENT_TAG, "tracking $lastTrackingState/$lastFailureReason -> $state/$reason featurePoints=$featurePointsLastFrame")
            lastTrackingState = state
            lastFailureReason = reason
        }

        val counts = renderer.planeCounts
        val planesNow = counts.floors + counts.raisedSurfaces + counts.walls + counts.ceilings
        val discarded = renderer.planesDiscardedLastFrame
        if (discarded > 0) {
            Log.i(EVENT_TAG, "ARCore discarded $discarded planes ($visiblePlanes visible before, $planesNow after)")
            // Several planes gone at once and nothing left: ARCore restarted its map.
            if (discarded >= 2 && planesNow == 0) {
                Log.w(EVENT_TAG, "map reset")
                showNotice(MAP_RESET_NOTICE)
            }
        }
        visiblePlanes = planesNow

        // ARCore can lose its place without the camera ever reporting lost tracking: it starts
        // a fresh map and puts the old planes and anchors on hold until it recognises the area.
        val pausedMarks = walls.count { it.anchor.trackingState == TrackingState.PAUSED } +
            furniture.items.count { it.anchor.trackingState == TrackingState.PAUSED } +
            (if (cubeAnchor?.trackingState == TrackingState.PAUSED) 1 else 0)
        val onHold = state == TrackingState.TRACKING &&
            (pausedMarks > 0 || renderer.pausedPlanes >= MIN_PAUSED_PLANES_FOR_HOLD)
        if (onHold != mapOnHold) {
            Log.w(
                EVENT_TAG,
                if (onHold) "map on hold: ${renderer.pausedPlanes} planes and $pausedMarks marks paused" else "map restored",
            )
            mapOnHold = onHold
        }
    }

    /**
     * Floor or table/bed where the surface is known to be (the reference cube needs real
     * support): within ARCore's outline, or beyond it where measured depth confirmed it, which is
     * where its grid is drawn too. ARCore also reports hits on a plane beyond its outline, so a
     * hit past a table's real edge is rejected here and the floor behind it is tried next.
     */
    private fun isHorizontalSurfaceHit(hit: HitResult): Boolean {
        val plane = hit.trackable as? Plane ?: return false
        if (plane.type != Plane.Type.HORIZONTAL_UPWARD_FACING || renderer.isMisplacedFloor(plane)) return false
        return plane.isPoseInPolygon(hit.hitPose) || renderer.isConfirmedSurfaceAt(plane, hit.hitPose)
    }

    /**
     * Anywhere on a floor plane, even beyond its detected outline. Not on a piece of floor at the
     * wrong height: the floor it belongs to is hit at the same spot, at the height it is shown at.
     */
    private fun isFloorLevelHit(hit: HitResult): Boolean {
        val plane = hit.trackable as? Plane ?: return false
        return renderer.planeKind(plane) == PlaneKind.FLOOR && !renderer.isMisplacedFloor(plane)
    }

    private fun publishStatus(frame: Frame, camera: Camera, frameTimeNanos: Long) {
        if (frameTimeNanos - lastStatusNanos < STATUS_INTERVAL_NANOS) return
        lastStatusNanos = frameTimeNanos

        val counts = renderer.planeCounts
        val isTracking = camera.trackingState == TrackingState.TRACKING
        val floorY = renderer.floorY?.takeIf { isTracking }
        val cameraHeight = floorY?.let { camera.pose.ty() - it }
        val logDue = frameTimeNanos - lastLogNanos >= LOG_INTERVAL_NANOS
        if (logDue) {
            // ~100 hit tests: once a second is plenty.
            floorProbeResult = floorY?.let {
                floorProbe.measure(frame, camera, renderer.depth, it, viewportWidth, viewportHeight)
            }
        }
        measureWalls(camera)
        val cubeDistance = cubeAnchor?.takeIf { camera.trackingState == TrackingState.TRACKING }?.let { anchor ->
            val a = anchor.pose
            val c = camera.pose
            val dx = a.tx() - c.tx()
            val dy = a.ty() - c.ty()
            val dz = a.tz() - c.tz()
            sqrt(dx * dx + dy * dy + dz * dz)
        }
        status.update {
            it.copy(
                fps = fpsCounter.fps,
                tracking = camera.trackingState,
                failureReason = camera.trackingFailureReason,
                floors = counts.floors,
                raisedSurfaces = counts.raisedSurfaces,
                walls = counts.walls,
                cameraHeightMetres = cameraHeight,
                depthActive = renderer.depth.available,
                floorOffsetMetres = floorProbeResult?.offsetMetres,
                floorFitInliers = floorProbeResult?.inlierFraction,
                cubeDistanceMetres = cubeDistance,
                mode = mode,
                wallStartPlaced = wallStartAnchor != null,
                markedWalls = counts.markedWalls,
                paintedWalls = walls.count { wall -> wall.paint != null },
                chosenFurniture = furniture.chosen,
                selectedFurniture = furniture.selected?.model,
                placedFurniture = furniture.items.size,
                paintColor = paintColor,
                paintPattern = paintPattern,
                wallOffsetMetres = wallProbeResult?.offsetMetres,
                wallFitInliers = wallProbeResult?.inlierFraction,
                notice = notice?.takeIf { frameTimeNanos - noticeNanos < NOTICE_DURATION_NANOS },
                mapOnHold = mapOnHold,
                fewFeatures = fewFeaturesWarning.active,
                recordingSeconds = recorder.recordingName?.let {
                    ((frameTimeNanos - recordingStartNanos) / 1_000_000_000L).toInt()
                },
                problemMarked = recorder.problemMarked,
                recordingLimitReached = recordingLimitReached,
            )
        }

        if (logDue) {
            lastLogNanos = frameTimeNanos
            val s = status.value
            val raised = renderer.raisedSurfaceHeights.joinToString(",") { String.format(Locale.US, "%.2f", it) }
            val probe = floorProbeResult
            Log.i(
                STATS_TAG,
                "fps=${s.fps} tracking=${s.tracking} reason=${s.failureReason} floors=${s.floors} " +
                    "raised=[$raised] walls=${s.walls} furnitureSides=${counts.furnitureSides} ceilings=${counts.ceilings} " +
                    "cameraHeight=${s.cameraHeightMetres?.let { String.format(Locale.US, "%.3f", it) } ?: "none"} " +
                    "depth=${renderer.depth.width}x${renderer.depth.height} " +
                    "floorFit=${probe?.let { String.format(Locale.US, "%+.3f", it.offsetMetres) } ?: "none"} " +
                    "floorFitSamples=${probe?.samples ?: 0} " +
                    "floorFitInliers=${probe?.let { String.format(Locale.US, "%.2f", it.inlierFraction) } ?: "none"} " +
                    "markedWalls=${counts.markedWalls} " +
                    "wallsOnMarked=${renderer.planesOnMarkedWalls} " +
                    "pausedPlanes=${renderer.pausedPlanes} " +
                    "wallFit=${wallProbeResult?.let { String.format(Locale.US, "%+.3f", it.offsetMetres) } ?: "none"} " +
                    "wallFitSamples=${wallProbeResult?.samples ?: 0} " +
                    "wallFitInliers=${wallProbeResult?.let { String.format(Locale.US, "%.2f", it.inlierFraction) } ?: "none"} " +
                    "cube=${s.cubeDistanceMetres?.let { String.format(Locale.US, "%.3f", it) } ?: "none"} " +
                    "featurePoints=${if (featureFrames > 0) featurePointsTotal / featureFrames else 0}/" +
                    "${if (featureFrames > 0) featurePointsMin else 0} " +
                    "cpuMsAvg=${String.format(Locale.US, "%.1f", frameCpuNanosTotal / 1e6 / maxOf(framesTimed, 1))} " +
                    "cpuMsMax=${String.format(Locale.US, "%.1f", frameCpuNanosMax / 1e6)} " +
                    "${renderer.depth.takeTimingSummary()} ${renderer.takeRawDepthSummary()} " +
                    "session=${when {
                        recorder.isPlayingBack -> "playback:${recorder.playbackName}"
                        recorder.recordingName != null -> "recording:${recorder.recordingName}"
                        else -> "live"
                    }} " +
                    "frameTs=${frame.timestamp}",
            )
            renderer.logDrawnAreas(camera)
            frameCpuNanosTotal = 0L
            frameCpuNanosMax = 0L
            framesTimed = 0
            featurePointsTotal = 0L
            featurePointsMin = Int.MAX_VALUE
            featureFrames = 0
        }
    }

    /** Feature points ARCore is tracking in this frame: few means it may soon lose its place. */
    private fun countFeaturePoints(frame: Frame, camera: Camera, frameTimeNanos: Long) {
        val tracking = camera.trackingState == TrackingState.TRACKING
        val count = if (tracking) frame.acquirePointCloud().use { it.points.remaining() / 4 } else 0
        featurePointsLastFrame = count
        if (tracking) {
            featurePointsTotal += count
            featurePointsMin = minOf(featurePointsMin, count)
            featureFrames++
        }
        if (fewFeaturesWarning.update(count, tracking, frameTimeNanos)) {
            val change = when {
                fewFeaturesWarning.active -> "on"
                tracking -> "off"
                else -> "off (tracking lost)"
            }
            Log.i(EVENT_TAG, "few features warning $change featurePoints=$count")
        }
    }

    /**
     * Measures marked walls against measured depth once per new measurement, for the panel's wall
     * fit, and moves them onto the real walls (see [WallCorrection]). Walls ARCore detected are
     * moved the same way (see [measureDetectedWalls]). Only while ARCore tracks well: when it is
     * unsure of the camera's position, depth lands in the wrong place too.
     */
    private fun measureWalls(camera: Camera) {
        val measuredDepth = renderer.measuredDepth
        if (measuredDepth.imageTimestamp == lastWallDepthTimestamp) return
        lastWallDepthTimestamp = measuredDepth.imageTimestamp
        val trackingWell = camera.trackingState == TrackingState.TRACKING &&
            camera.trackingFailureReason == TrackingFailureReason.NONE && !mapOnHold
        val trackedWalls = walls.filter { it.anchor.trackingState == TrackingState.TRACKING }
        val measured = if (trackingWell) wallProbe.measure(measuredDepth, trackedWalls) else emptyMap()
        // The panel shows the wall most in view.
        wallProbeResult = measured.values.maxByOrNull { it.samples }
        walls.forEachIndexed { i, wall ->
            val correction = wallCorrections.getOrPut(wall) { WallCorrection() }
            if (!trackingWell || wall.anchor.trackingState != TrackingState.TRACKING) {
                correction.reset()
                return@forEachIndexed
            }
            // Too little of the wall measured in this image: no evidence either way.
            val reading = measured[wall] ?: return@forEachIndexed
            val moved = correction.add(reading.offsetMetres, reading.inlierFraction, wall.depthCorrectionMetres)
            Log.i(
                WALL_TAG,
                String.format(
                    Locale.US,
                    "W%d fit=%+.3f samples=%d inliers=%.2f correction=%+.3f%s",
                    i + 1, reading.offsetMetres, reading.samples, reading.inlierFraction, wall.depthCorrectionMetres,
                    moved?.let { String.format(Locale.US, " -> moved to %+.3f", it) } ?: "",
                ),
            )
            if (moved != null) wall.depthCorrectionMetres = moved
        }
        measureDetectedWalls(trackingWell)
    }

    /**
     * Moves walls ARCore detected onto the real walls, as marked walls are: ARCore can place one
     * in front of a plain wall, pulled forward by what stands before it (see [WallCorrection]).
     */
    private fun measureDetectedWalls(trackingWell: Boolean) {
        val detected = renderer.detectedWalls
        // A run of readings ends while tracking is poor or the wall isn't drawn, as for marked walls.
        if (trackingWell) detectedWallReadings.keys.retainAll(detected.toHashSet()) else detectedWallReadings.clear()
        // A correction is kept until ARCore drops the plane: a paused plane can come back.
        detectedWallCorrections.keys.removeAll { it.trackingState == TrackingState.STOPPED || it.subsumedBy != null }
        if (!trackingWell) return
        val measured = wallProbe.measureDetected(renderer.measuredDepth, detected, detectedWallCorrections)
        for ((plane, reading) in measured) {
            val current = detectedWallCorrections[plane] ?: 0f
            val moved = detectedWallReadings.getOrPut(plane) { WallCorrection(maxForwardMetres = 0f) }
                .add(reading.offsetMetres, reading.inlierFraction, current) ?: continue
            Log.i(
                WALL_TAG,
                String.format(
                    Locale.US,
                    "P%d fit=%+.3f samples=%d inliers=%.2f correction=%+.3f -> moved to %+.3f",
                    renderer.planeId(plane), reading.offsetMetres, reading.samples, reading.inlierFraction, current, moved,
                ),
            )
            detectedWallCorrections[plane] = moved
        }
    }

    private fun showError(message: String) {
        status.update { it.copy(error = message) }
    }

    private companion object {
        const val TAG = "ArActivity"
        const val STATS_TAG = "ArStats"
        const val EVENT_TAG = "ArEvents"
        const val WALL_TAG = "ArWalls"
        const val STATUS_INTERVAL_NANOS = 250_000_000L
        const val NOTICE_DURATION_NANOS = 5_000_000_000L
        const val LOG_INTERVAL_NANOS = 1_000_000_000L
        const val DEFAULT_WALL_HEIGHT_METRES = 2.8f
        const val RECORDINGS_DIR = "recordings"

        /** A single paused plane can be a passing glitch; several mean the map is on hold. */
        const val MIN_PAUSED_PLANES_FOR_HOLD = 3
        const val WALL_MARGIN_METRES = 0.3f
        const val WALL_MARGIN_WITH_DEPTH_METRES = 3.0f
        val CUBE_EDGE_CENTIMETRES = (ArRenderer.REFERENCE_CUBE_EDGE_METRES * 100).roundToInt()
    }
}
