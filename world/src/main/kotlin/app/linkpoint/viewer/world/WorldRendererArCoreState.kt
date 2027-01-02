package app.linkpoint.viewer.world

/**
 * ARCore 6DoF in-Filament passthrough runtime state owned by [WorldRenderer].
 */
internal class WorldRendererArCoreState {
    @Volatile var arCorePassthroughRequested: Boolean = false

    @Volatile var arCoreLiveLightMatchRequested: Boolean = false

    @Volatile var arCoreResetAnchorRequested: Boolean = false

    @Volatile var pendingArCoreTapX: Float = Float.NaN

    @Volatile var pendingArCoreTapY: Float = Float.NaN
    var arCoreEglBridge: ArCoreEglFrameBridge? = null
    var arCoreSceneLayer: ArCoreFilamentSceneLayer? = null
    var arCoreSessionActive: Boolean = false
    var arCoreConsecutiveTransferErrors: Int = 0
    var arCoreCustomProjection: DoubleArray? = null
    var arCoreLightingOverrideActive: Boolean = false
    var lastReportedArCoreTracking: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
}

/**
 * ARCore 6DoF in-Filament passthrough runs on both hardware Vulkan and hardware OpenGL ES
 * backends via a lazily-created offscreen EGL 1.4 context and [android.hardware.HardwareBuffer]
 * ring bridged into Filament's external [com.google.android.filament.Stream]. Software OpenGL
 * ES (`!postProcessingSupported`) falls back to 2D CameraX.
 */
internal val WorldRenderer.arCorePassthroughSupported: Boolean
    get() = postProcessingSupported

internal val WorldRenderer.shouldUseArCoreBackdrop: Boolean
    get() = arCorePassthroughRequested &&
        arCorePassthroughSupported &&
        !activeFrameEffectiveStereoActive &&
        cubemapPoseOverride == null &&
        isArCoreAllowedOnRenderThread()

internal var WorldRenderer.arCorePassthroughRequested: Boolean
    get() = arCoreState.arCorePassthroughRequested
    set(value) {
        arCoreState.arCorePassthroughRequested = value
    }
internal var WorldRenderer.arCoreLiveLightMatchRequested: Boolean
    get() = arCoreState.arCoreLiveLightMatchRequested
    set(value) {
        arCoreState.arCoreLiveLightMatchRequested = value
    }
internal var WorldRenderer.arCoreResetAnchorRequested: Boolean
    get() = arCoreState.arCoreResetAnchorRequested
    set(value) {
        arCoreState.arCoreResetAnchorRequested = value
    }
internal var WorldRenderer.pendingArCoreTapX: Float
    get() = arCoreState.pendingArCoreTapX
    set(value) {
        arCoreState.pendingArCoreTapX = value
    }
internal var WorldRenderer.pendingArCoreTapY: Float
    get() = arCoreState.pendingArCoreTapY
    set(value) {
        arCoreState.pendingArCoreTapY = value
    }
internal var WorldRenderer.arCoreEglBridge: ArCoreEglFrameBridge?
    get() = arCoreState.arCoreEglBridge
    set(value) {
        arCoreState.arCoreEglBridge = value
    }
internal var WorldRenderer.arCoreSceneLayer: ArCoreFilamentSceneLayer?
    get() = arCoreState.arCoreSceneLayer
    set(value) {
        arCoreState.arCoreSceneLayer = value
    }
internal var WorldRenderer.arCoreSessionActive: Boolean
    get() = arCoreState.arCoreSessionActive
    set(value) {
        arCoreState.arCoreSessionActive = value
    }
internal var WorldRenderer.arCoreConsecutiveTransferErrors: Int
    get() = arCoreState.arCoreConsecutiveTransferErrors
    set(value) {
        arCoreState.arCoreConsecutiveTransferErrors = value
    }
internal var WorldRenderer.arCoreCustomProjection: DoubleArray?
    get() = arCoreState.arCoreCustomProjection
    set(value) {
        arCoreState.arCoreCustomProjection = value
    }
internal var WorldRenderer.arCoreLightingOverrideActive: Boolean
    get() = arCoreState.arCoreLightingOverrideActive
    set(value) {
        arCoreState.arCoreLightingOverrideActive = value
    }
internal var WorldRenderer.lastReportedArCoreTracking: ArCoreTrackingStatus
    get() = arCoreState.lastReportedArCoreTracking
    set(value) {
        arCoreState.lastReportedArCoreTracking = value
    }
