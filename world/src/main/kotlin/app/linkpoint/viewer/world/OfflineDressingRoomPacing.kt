package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults

/**
 * User-configurable power and frame-pacing settings forwarded from [app.linkpoint.viewer.ViewerHost]
 * to [OfflineDressingRoomRenderer] while the dressing room sheet is open.
 */
data class DressingRoomRenderSettings(
    val batterySaverEnabled: Boolean = false,
    val frameRateCap: FrameRateCap = FrameRateCap.AUTO,
    val vsyncMode: VSyncMode = VSyncMode.ADAPTIVE,
)

/**
 * Pure-Kotlin render quality and frame-pacing profile for [OfflineDressingRoomRenderer], matching
 * [PlanetRendererConfig] on [DeviceTier.CONSTRAINED], battery saver, and thermal throttling.
 */
data class DressingRoomRenderProfile(
    val deviceTier: DeviceTier,
    val capTo30Fps: Boolean,
    val antiAliasingEnabled: Boolean,
    val resolutionProfile: WorldRenderOptimization.RenderResolutionProfile,
    val anisotropyLevel: Float = 0f,
)

fun resolveDressingRoomRenderProfile(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
): DressingRoomRenderProfile {
    val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
    val isConstrained = deviceTier == DeviceTier.CONSTRAINED
    val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
    val resolutionProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
        dynamicResolutionEnabled = isConstrained,
        drawDistanceMeters = tierDefaults.drawDistanceMeters,
        maxDrawnObjects = tierDefaults.maxDrawnObjects,
        batterySaverEnabled = batterySaverEnabled,
        thermalTier = thermalTier,
        deviceTier = deviceTier,
        gameMode = gameMode,
        dynamicResolutionSupported = postProcessingSupported,
    )
    val reducedQuality = isConstrained || effectiveBatteryEco || thermalTier == ThermalHeadroomTier.THROTTLED
    val anisotropyLevel = if (!postProcessingSupported || reducedQuality) {
        WorldRenderOptimization.MIN_ANISOTROPY_LEVEL
    } else {
        val tierAnisotropy = when (deviceTier) {
            DeviceTier.CONSTRAINED -> WorldRenderOptimization.MIN_ANISOTROPY_LEVEL
            DeviceTier.STANDARD -> 4f
            DeviceTier.HIGH_END -> WorldRenderOptimization.MAX_ANISOTROPY_LEVEL
        }
        if (thermalTier == ThermalHeadroomTier.PRE_THROTTLE) {
            minOf(tierAnisotropy, WorldRenderOptimization.THERMAL_PRE_THROTTLE_MAX_ANISOTROPY_LEVEL)
        } else {
            tierAnisotropy
        }
    }
    return DressingRoomRenderProfile(
        deviceTier = deviceTier,
        capTo30Fps = reducedQuality,
        antiAliasingEnabled = postProcessingSupported && !reducedQuality,
        resolutionProfile = resolutionProfile,
        anisotropyLevel = anisotropyLevel,
    )
}

/**
 * Pure-Kotlin on-demand frame scheduler and 30 FPS gesture pacer for [OfflineDressingRoomRenderer].
 *
 * Ensures static dressing room scenes schedule zero [android.view.Choreographer] callbacks when
 * clean, wakes on demand when camera/pose/lighting/surface/assets change, enforces a 30 FPS
 * minimum interval when [capTo30Fps] is enabled, and guarantees at least one frame renders before
 * post-render callbacks (such as `PixelCopy` portrait capture) execute.
 */
class DressingRoomFramePacer(
    private val capTo30Fps: Boolean,
    private val scheduleFrame: () -> Unit,
    private val cancelFrame: () -> Unit,
) {
    private data class PendingCapture(
        val onRendered: () -> Unit,
        val onCancelled: () -> Unit,
    )

    @Volatile
    var isFrameDirty: Boolean = true
        private set

    @Volatile
    var isFrameScheduled: Boolean = false
        private set

    @Volatile
    var hasRenderedFrame: Boolean = false
        private set

    var lastRenderedFrameNanos: Long = 0L
        private set

    private val pendingCaptures = ArrayList<PendingCapture>()

    fun markDirty(started: Boolean, destroyed: Boolean) {
        if (destroyed) return
        isFrameDirty = true
        requestFrameIfDirty(started = started, destroyed = destroyed)
    }

    fun requestFrameIfDirty(started: Boolean, destroyed: Boolean) {
        if (destroyed || !started || !isFrameDirty || isFrameScheduled) return
        isFrameScheduled = true
        scheduleFrame()
    }

    fun requestPostRenderCapture(
        started: Boolean,
        destroyed: Boolean,
        onRendered: () -> Unit,
        onCancelled: () -> Unit,
    ) {
        if (destroyed || !started) {
            onCancelled()
            return
        }
        val _ = pendingCaptures.add(PendingCapture(onRendered = onRendered, onCancelled = onCancelled))
        markDirty(started = started, destroyed = destroyed)
    }

    fun onDoFrame(
        frameTimeNanos: Long,
        started: Boolean,
        destroyed: Boolean,
        hasSurface: Boolean,
        renderFrame: () -> Boolean,
    ): Boolean {
        isFrameScheduled = false
        if (destroyed || !started || !isFrameDirty || !hasSurface) {
            return false
        }
        if (!WorldRenderOptimization.shouldRenderFrame(
                frameTimeNanos = frameTimeNanos,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                batterySaverEnabled = capTo30Fps,
            )
        ) {
            isFrameScheduled = true
            scheduleFrame()
            return false
        }

        isFrameDirty = false
        val rendered = renderFrame()
        if (rendered) {
            lastRenderedFrameNanos = frameTimeNanos
            hasRenderedFrame = true
            if (pendingCaptures.isNotEmpty()) {
                val callbacks = ArrayList(pendingCaptures)
                pendingCaptures.clear()
                for (cb in callbacks) {
                    cb.onRendered()
                }
            }
            if (isFrameDirty && started && !destroyed && !isFrameScheduled) {
                isFrameScheduled = true
                scheduleFrame()
            }
            return true
        }

        isFrameDirty = true
        if (started && !destroyed && !isFrameScheduled) {
            isFrameScheduled = true
            scheduleFrame()
        }
        return false
    }

    fun cancelAll() {
        isFrameScheduled = false
        cancelFrame()
        if (pendingCaptures.isNotEmpty()) {
            val callbacks = ArrayList(pendingCaptures)
            pendingCaptures.clear()
            for (cb in callbacks) {
                cb.onCancelled()
            }
        }
    }
}

/**
 * Pure-Kotlin dirty-driven frame scheduler for [OfflineDressingRoomRenderer] that posts a
 * `Choreographer` callback only when at least one dirty flag is set and paces active gesture
 * frames via [AdaptiveVSyncController.shouldRenderFrame].
 */
class DressingRoomFrameScheduler(
    private val postFrameCallback: () -> Unit,
    private val removeFrameCallback: () -> Unit,
) {
    @Volatile
    var cameraDirty: Boolean = true
        private set

    @Volatile
    var surfaceDirty: Boolean = true
        private set

    @Volatile
    var poseDirty: Boolean = true
        private set

    @Volatile
    var lightingDirty: Boolean = true
        private set

    @Volatile
    var sceneDirty: Boolean = false
        private set

    @Volatile
    var viewQualityDirty: Boolean = false
        private set

    @Volatile
    var started: Boolean = false
        private set

    @Volatile
    var destroyed: Boolean = false
        private set

    @Volatile
    var hasValidSurface: Boolean = false
        private set

    @Volatile
    var isFrameCallbackScheduled: Boolean = false
        private set

    var lastRenderedFrameNanos: Long = 0L
        private set

    val isAnyDirty: Boolean
        get() = cameraDirty || surfaceDirty || poseDirty || lightingDirty || sceneDirty || viewQualityDirty

    fun markCameraDirty() {
        cameraDirty = true
        requestRender()
    }

    fun markSurfaceDirty() {
        surfaceDirty = true
        cameraDirty = true
        requestRender()
    }

    fun markPoseDirty() {
        poseDirty = true
        requestRender()
    }

    fun markLightingDirty() {
        lightingDirty = true
        requestRender()
    }

    fun markSceneDirty() {
        sceneDirty = true
        requestRender()
    }

    fun markViewQualityDirty() {
        viewQualityDirty = true
        requestRender()
    }

    fun onStarted() {
        if (destroyed) return
        started = true
        requestRender()
    }

    fun onSurfaceReady() {
        if (destroyed) return
        hasValidSurface = true
        surfaceDirty = true
        cameraDirty = true
        requestRender()
    }

    fun onSurfaceDestroyed() {
        hasValidSurface = false
        if (isFrameCallbackScheduled) {
            isFrameCallbackScheduled = false
            removeFrameCallback()
        }
    }

    fun onDestroyed() {
        destroyed = true
        started = false
        hasValidSurface = false
        if (isFrameCallbackScheduled) {
            isFrameCallbackScheduled = false
            removeFrameCallback()
        }
    }

    fun requestRender() {
        if (destroyed || !started || !hasValidSurface || !isAnyDirty || isFrameCallbackScheduled) return
        isFrameCallbackScheduled = true
        postFrameCallback()
    }

    /**
     * Executes one `Choreographer.doFrame` step. Returns `true` if a frame was submitted via
     * [renderFrame], or `false` if skipped (idle, surface unavailable, or paced by
     * [AdaptiveVSyncController]).
     */
    fun onDoFrame(
        frameTimeNanos: Long,
        vsyncDecision: VSyncDecision,
        renderFrame: (
            lightingDirty: Boolean,
            poseDirty: Boolean,
            sceneDirty: Boolean,
            cameraDirty: Boolean,
            surfaceDirty: Boolean,
        ) -> Boolean,
    ): Boolean {
        isFrameCallbackScheduled = false
        if (destroyed || !started || !hasValidSurface || !isAnyDirty) return false

        if (!AdaptiveVSyncController.shouldRenderFrame(
                frameTimeNanos = frameTimeNanos,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                decision = vsyncDecision,
            )
        ) {
            requestRender()
            return false
        }

        val needLighting = lightingDirty
        val needPose = poseDirty
        val needScene = sceneDirty
        val needCamera = cameraDirty
        val needSurface = surfaceDirty
        lightingDirty = false
        poseDirty = false
        sceneDirty = false
        cameraDirty = false
        surfaceDirty = false
        viewQualityDirty = false

        val submitted = renderFrame(needLighting, needPose, needScene, needCamera, needSurface)
        if (submitted) {
            lastRenderedFrameNanos = frameTimeNanos
            if (isAnyDirty) {
                requestRender()
            }
            return true
        }

        surfaceDirty = true
        requestRender()
        return false
    }

    /** Renders a synchronous frame for portrait capture even when all dirty flags are clear. */
    fun renderForCapture(
        frameTimeNanos: Long,
        renderFrame: (
            lightingDirty: Boolean,
            poseDirty: Boolean,
            sceneDirty: Boolean,
            cameraDirty: Boolean,
            surfaceDirty: Boolean,
        ) -> Boolean,
    ): Boolean {
        if (destroyed || !hasValidSurface) return false
        val needLighting = lightingDirty
        val needPose = poseDirty
        val needScene = sceneDirty
        val needCamera = cameraDirty
        val needSurface = surfaceDirty
        lightingDirty = false
        poseDirty = false
        sceneDirty = false
        cameraDirty = false
        surfaceDirty = false
        viewQualityDirty = false

        val submitted = renderFrame(needLighting, needPose, needScene, needCamera, needSurface)
        if (submitted) {
            lastRenderedFrameNanos = frameTimeNanos
            return true
        }
        surfaceDirty = true
        return false
    }
}
