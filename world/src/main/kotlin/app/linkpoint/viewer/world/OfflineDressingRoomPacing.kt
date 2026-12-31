package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.viewer.world.shared.PresentationPacingPolicy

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
    val shadowsEnabled: Boolean = false,
    val shadowMapSize: Int = 0,
    val ssaoEnabled: Boolean = false,
    val ssaoResolution: Float = 0.5f,
    val ssaoQuality: FilamentQualityLevel = FilamentQualityLevel.LOW,
    val screenSpaceRefractionEnabled: Boolean = false,
    val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.HIGH,
    val dithering: FilamentDithering = FilamentDithering.NONE,
)

fun resolveDressingRoomRenderProfile(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
): DressingRoomRenderProfile {
    val base = resolveStudioBaseRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        dynamicResolutionEnabled = deviceTier == DeviceTier.CONSTRAINED,
        batterySaverEnabled = batterySaverEnabled,
        thermalTier = thermalTier,
        gameMode = gameMode,
    )
    return DressingRoomRenderProfile(
        deviceTier = deviceTier,
        capTo30Fps = base.capTo30Fps,
        antiAliasingEnabled = base.antiAliasingEnabled,
        resolutionProfile = base.resolutionProfile,
        anisotropyLevel = base.anisotropyLevel,
        shadowsEnabled = base.shadowsEnabled,
        shadowMapSize = base.shadowMapSize,
        ssaoEnabled = base.ssaoEnabled,
        ssaoResolution = base.ssaoResolution,
        ssaoQuality = base.ssaoQuality,
        screenSpaceRefractionEnabled = base.screenSpaceRefractionEnabled,
        hdrColorBufferQuality = base.hdrColorBufferQuality,
        dithering = base.dithering,
    )
}

/**
 * Pure-Kotlin dirty-driven frame scheduler for [OfflineDressingRoomRenderer] that posts a
 * `Choreographer` callback only when at least one dirty flag is set and paces active gesture
 * frames via [AdaptiveVSyncController.shouldRenderFrame].
 */
class DressingRoomFrameScheduler(
    private val postFrameCallback: () -> Unit,
    private val removeFrameCallback: () -> Unit,
    private val onResetPresentationPacing: () -> Unit = {},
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
        onResetPresentationPacing()
        if (isFrameCallbackScheduled) {
            isFrameCallbackScheduled = false
            removeFrameCallback()
        }
    }

    fun onDestroyed() {
        destroyed = true
        started = false
        hasValidSurface = false
        onResetPresentationPacing()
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
        onSkippedFrame: (frameTimeNanos: Long, reason: FilamentSkipFrameReason) -> Unit = { _, _ -> },
        renderFrame: (
            lightingDirty: Boolean,
            poseDirty: Boolean,
            sceneDirty: Boolean,
            cameraDirty: Boolean,
            surfaceDirty: Boolean,
        ) -> Boolean,
    ): Boolean {
        isFrameCallbackScheduled = false
        if (destroyed || !started || !hasValidSurface || !isAnyDirty) {
            onResetPresentationPacing()
            return false
        }

        if (!AdaptiveVSyncController.shouldRenderFrame(
                frameTimeNanos = frameTimeNanos,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                decision = vsyncDecision,
            )
        ) {
            onSkippedFrame(frameTimeNanos, FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC)
            requestRender()
            return false
        }
        if (PresentationPacingPolicy.isIdleGap(
                frameTimeNanos = frameTimeNanos,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                decision = vsyncDecision,
            )
        ) {
            onResetPresentationPacing()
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

        onSkippedFrame(frameTimeNanos, FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF)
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
        requestRender()
        return false
    }
}
