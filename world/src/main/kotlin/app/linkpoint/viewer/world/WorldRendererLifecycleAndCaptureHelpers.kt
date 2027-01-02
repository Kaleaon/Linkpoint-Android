package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.*
import com.google.android.filament.*
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Pure-Kotlin local probe detachment helper executed before [LocalProbeCapturePass.releaseTargets]
 * across frame fallback, aggressive memory trim, and device-tier downgrade teardown paths.
 *
 * Clears local probe texture/SH state whenever either is active, restores the outdoor sky
 * cubemap and SH when [dynamicSkyIbl] is enabled, and destroys the scene [IndirectLight]
 * immediately when [dynamicSkyIbl] is disabled while an `IndirectLight` is still installed so
 * retiring cached probe cubemaps into `FilamentTextureDestroyer` (or flushing them during a
 * stopped memory trim) can never trigger an `FTexture` use-after-free.
 */
internal inline fun detachLocalProbeBeforeRelease(
    hasActiveLocalProbe: Boolean,
    dynamicSkyIbl: Boolean,
    iblInstalled: Boolean,
    clearActiveLocalProbe: () -> Unit,
    restoreOutdoorReflections: () -> Unit,
    destroyIndirectLight: () -> Unit,
) {
    if (hasActiveLocalProbe) {
        clearActiveLocalProbe()
        if (dynamicSkyIbl) {
            restoreOutdoorReflections()
        }
    }
    if (!dynamicSkyIbl && iblInstalled) {
        destroyIndirectLight()
    }
}

/** 1 Hz cadence for periodic [WorldRenderer.syncEnvironment] updates when `dynamicSkyIbl` is unchanged. */
internal const val ENVIRONMENT_SYNC_INTERVAL_NS: Long = 1_000_000_000L

/**
 * Pure-Kotlin throttle decision for [WorldRenderer.syncEnvironment]. Bypasses the 1 Hz throttle
 * on the first sync (`lastEnvNanos == 0L`) and whenever [dynamicSkyIbl] transitions so IBL
 * teardown or rebuild runs immediately on the next frame.
 */
internal fun shouldThrottleEnvironmentSync(
    nowNanos: Long,
    lastEnvNanos: Long,
    lastSyncedDynamicSkyIbl: Boolean?,
    dynamicSkyIbl: Boolean,
    intervalNanos: Long = ENVIRONMENT_SYNC_INTERVAL_NS,
): Boolean = lastEnvNanos != 0L &&
    lastSyncedDynamicSkyIbl == dynamicSkyIbl &&
    nowNanos - lastEnvNanos < intervalNanos

/**
 * Immutable snapshot of the active rendering viewport dimensions and aspect ratio used during
 * scene update, culling, environment, and sun-shadow synchronization.
 */
internal data class ActiveViewportContext(
    val width: Int,
    val height: Int,
    val aspect: Double,
)

/**
 * Resolves the active viewport context for a frame without mutating primary screen dimensions.
 * In external-display-only mode with valid positive external dimensions, resolves the external
 * viewport; otherwise preserves the primary viewport.
 */
internal fun resolveActiveViewportContext(
    externalDisplayOnlyMode: Boolean,
    primaryWidth: Int,
    primaryHeight: Int,
    primaryAspect: Double,
    externalWidth: Int,
    externalHeight: Int,
): ActiveViewportContext {
    if (externalDisplayOnlyMode && externalWidth > 0 && externalHeight > 0) {
        return ActiveViewportContext(
            width = externalWidth,
            height = externalHeight,
            aspect = externalWidth.toDouble() / externalHeight.coerceAtLeast(1),
        )
    }
    return ActiveViewportContext(
        width = primaryWidth,
        height = primaryHeight,
        aspect = primaryAspect,
    )
}

/** Clamps an active viewport aspect ratio to the safe minimum used by frustum and occlusion math. */
internal fun resolveSafeViewportAspect(activeAspect: Double): Float = activeAspect.toFloat().coerceAtLeast(0.2f)

/** Computes the per-eye stereo aspect ratio from active viewport dimensions. */
internal fun resolveActiveStereoAspect(activeWidth: Int, activeHeight: Int): Float = (activeWidth / 2).toFloat() / activeHeight.coerceAtLeast(1)

/** Computes the vertical sky/water pixel angle (radians per pixel) for the active viewport height. */
internal fun resolveSkyPixelAngleRadians(activeHeight: Int): Float = (Math.toRadians(60.0) / activeHeight.coerceAtLeast(1)).toFloat()

/** Returns true when a viewport resize changes width or height and should invalidate sun shadows and environment sync throttling. */
internal fun shouldInvalidateViewportEnvironmentAndShadows(
    previousWidth: Int,
    previousHeight: Int,
    nextWidth: Int,
    nextHeight: Int,
): Boolean = previousWidth != nextWidth || previousHeight != nextHeight

/**
 * Pure-Kotlin lifecycle stop dispatcher executed by [WorldRenderer.stop] when the renderer is
 * backgrounded. Stops active manual recordings, disarms armed Instant Replay buffers without
 * saving a clip, and cleans up any pending encoder fault on the Filament thread.
 */
inline fun handleVideoRecorderLifecycleStop(
    currentState: VideoRecordingState?,
    stopRecording: (VideoStopReason) -> Unit,
    disarmReplay: (VideoStopReason) -> Unit,
    cleanupPendingFault: () -> Unit,
) {
    when (currentState) {
        VideoRecordingState.RECORDING, VideoRecordingState.STARTING -> stopRecording(VideoStopReason.BACKGROUNDED)
        VideoRecordingState.ARMED_REPLAY -> disarmReplay(VideoStopReason.BACKGROUNDED)
        VideoRecordingState.ERROR -> cleanupPendingFault()
        VideoRecordingState.IDLE, VideoRecordingState.STOPPING, null -> Unit
    }
}

/**
 * Pure-Kotlin memory-trim guard executed by [WorldRenderer.drainPendingTrim]. Disarms Instant
 * Replay strictly on [MemoryTrimTier.AGGRESSIVE] when the recorder is in
 * [VideoRecordingState.ARMED_REPLAY] so [MemoryTrimTier.MODERATE]/[MemoryTrimTier.NORMAL] trims
 * preserve the user's buffer and active `RECORDING`/`STARTING` sessions are never interrupted.
 */
inline fun disarmArmedReplayOnMemoryTrim(
    tier: MemoryTrimTier,
    currentState: VideoRecordingState?,
    disarmReplay: (VideoStopReason) -> Unit,
) {
    if (tier.isAggressive && currentState == VideoRecordingState.ARMED_REPLAY) {
        disarmReplay(VideoStopReason.POWER_OR_THERMAL_POLICY)
    }
}

/**
 * Pure-Kotlin device-tier guard executed by [WorldRenderer.drainPendingDeviceTier]. When
 * downgrading to [DeviceTier.CONSTRAINED] while [VideoRecordingState.ARMED_REPLAY], records
 * [VideoPolicyBlockReason.CONSTRAINED_DEVICE] before disarming so observers see the block reason
 * alongside the [VideoRecordingState.IDLE] transition, without interfering with active
 * `RECORDING` or `STARTING` sessions.
 */
inline fun disarmArmedReplayOnDeviceTierChange(
    nextTier: DeviceTier,
    currentState: VideoRecordingState?,
    recordBlockReason: (VideoPolicyBlockReason) -> Unit,
    disarmReplay: (VideoStopReason) -> Unit,
) {
    if (nextTier == DeviceTier.CONSTRAINED && currentState == VideoRecordingState.ARMED_REPLAY) {
        recordBlockReason(VideoPolicyBlockReason.CONSTRAINED_DEVICE)
        disarmReplay(VideoStopReason.POWER_OR_THERMAL_POLICY)
    }
}

/**
 * Pure-Kotlin memory-trim teardown helper for ARCore passthrough GPU resources executed by
 * [WorldRenderer.drainPendingTrim]. Always destroys the scene layer when passthrough is inactive
 * (`!arCoreSessionActive`), and under [MemoryTrimTier.AGGRESSIVE] deactivates an active session
 * before releasing the layer so OES textures, materials, and geometry buffers are reclaimed.
 */
internal inline fun trimArCorePassthroughResources(
    tier: MemoryTrimTier,
    arCoreSessionActive: Boolean,
    hasSceneLayer: Boolean,
    deactivateActiveSession: () -> Unit,
    destroySceneLayer: () -> Unit,
): Boolean {
    if (tier.isAggressive && arCoreSessionActive) {
        deactivateActiveSession()
    }
    val shouldDestroyLayer = hasSceneLayer && (!arCoreSessionActive || tier.isAggressive)
    if (shouldDestroyLayer) {
        destroySceneLayer()
    }
    return shouldDestroyLayer
}

/**
 * Returns true when any 3D parcel overlay layer (property lines, land ownership tints, or
 * ban-line fences) is enabled via either direct renderer toggles or [RenderDebugFilter].
 */
internal fun isParcelOverlayActive(
    showPropertyLines: Boolean,
    showLandOwners: Boolean,
    banLineMode: BanLineMode,
    filter: RenderDebugFilter,
): Boolean = showPropertyLines ||
    filter.showPropertyLines ||
    showLandOwners ||
    filter.showLandOwners ||
    banLineMode != BanLineMode.HIDE ||
    filter.banLineMode != BanLineMode.HIDE

/**
 * Returns true when a memory trim should release parcel overlay GPU buffers and invalidate
 * overlay sync/cache keys.
 *
 * Always releases on stopped trims, [MemoryTrimTier.AGGRESSIVE] trims, or whenever no parcel
 * overlay layer is active, while keeping visibly active foreground overlays resident during
 * [MemoryTrimTier.MODERATE] and [MemoryTrimTier.NORMAL] trims to avoid same-frame rebuild churn.
 */
internal fun shouldClearParcelOverlayOnTrim(
    tier: MemoryTrimTier,
    fromStoppedHandler: Boolean,
    parcelOverlayActive: Boolean,
): Boolean = fromStoppedHandler || tier.isAggressive || !parcelOverlayActive

/**
 * Pure-Kotlin memory-trim coordinator for parcel overlay GPU resources shared by Filament
 * (`WorldRendererDiagnosticsDelegate.drainPendingTrim`) and OpenGL ES
 * (`GlesWorldRendererLifecycle.drainPendingTrim`).
 */
internal inline fun trimParcelOverlayResources(
    tier: MemoryTrimTier,
    fromStoppedHandler: Boolean,
    parcelOverlayActive: Boolean,
    clearOverlay: () -> Unit,
): Boolean {
    if (!shouldClearParcelOverlayOnTrim(tier, fromStoppedHandler, parcelOverlayActive)) {
        return false
    }
    clearOverlay()
    return true
}

/**
 * Returns true when `WorldRenderer.doFrame` should pump a 1x1 headless pbuffer `SwapChain` for
 * background asset warmup. Suppresses headless `SwapChain` creation while a visible
 * `WorldSurfaceView` is already attached and awaiting `SurfaceHolder.Callback.surfaceCreated`,
 * preventing short-lived pbuffer/window `SwapChain` churn on software GLES drivers.
 */
internal fun shouldRunHeadlessBackgroundWarmup(
    backgroundWarmupEnabled: Boolean,
    effectiveBatterySaver: Boolean,
    hasVisibleAttachedSurface: Boolean,
    pocketModeEnabled: Boolean = false,
): Boolean = backgroundWarmupEnabled && !effectiveBatterySaver && !hasVisibleAttachedSurface && !pocketModeEnabled

/** Bounded main-thread Filament flush budget during stopped memory trims (500 ms, well below 5 s ANR). */
internal const val WORLD_STOPPED_TRIM_FLUSH_TIMEOUT_NS: Long = 500_000_000L

/** Bounded main-thread Filament flush budget during [WorldRenderer.destroy] (1.2 s, matching SwapChain teardown). */
internal const val WORLD_DESTROY_FLUSH_TIMEOUT_NS: Long =
    SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS

/**
 * Flush Filament during a stopped memory trim with a bounded timeout and only call
 * [flushAllTextures] when the flush completes before [timeoutNanos], preventing `FTexture`
 * use-after-free if the backend thread is stalled.
 */
internal inline fun flushStoppedTrimTexturesBounded(
    timeoutNanos: Long = WORLD_STOPPED_TRIM_FLUSH_TIMEOUT_NS,
    flushAndWait: (Long) -> Boolean,
    flushAllTextures: () -> Unit,
    onTimeout: (Long) -> Unit,
): Boolean {
    val flushed = flushFilamentEngineBounded(
        timeoutNanos = timeoutNanos,
        flushAndWait = flushAndWait,
        onTimeout = onTimeout,
    )
    if (flushed) {
        flushAllTextures()
    }
    return flushed
}

/**
 * Returns the caller-provided [resolvedBase] when present, or falls back to resolving
 * [effectiveRawTexId] without an owning avatar so synthetic `IMG_USE_BAKED_*` sentinels
 * never leak into Filament material invisibility checks or luminance bump lookups.
 */
internal fun resolveInstanceBaseTexture(
    resolvedBase: ResolvedAvatarTexture?,
    effectiveRawTexId: UUID?,
): ResolvedAvatarTexture = resolvedBase
    ?: AvatarAppearanceResolver.resolveFaceTexture(effectiveRawTexId, hasOwnerAvatar = false)

/**
 * Idempotent release guard for offscreen HDR capture GPU resources. Calling [markAbandoned]
 * transitions the guard to the released state without invoking native Filament teardown APIs so
 * any queued `readRenderTargetPixels` callback running after engine abandonment becomes a no-op.
 */
internal class HdrCaptureReleaseGuard {
    private val released = AtomicBoolean(false)

    val isReleased: Boolean
        get() = released.get()

    fun markAbandoned() {
        released.set(true)
    }

    inline fun releaseOnce(action: () -> Unit): Boolean {
        if (!released.compareAndSet(false, true)) return false
        action()
        return true
    }
}

internal interface HdrCaptureResourceHandle {
    val isReleased: Boolean
    fun markAbandoned()
}

/**
 * Thread-safe tracker for in-flight offscreen HDR capture resource handles.
 * Separates normal teardown ([drainAndReleaseAll]) from stalled-engine abandonment ([abandonAll])
 * so abandoned handles are marked released before clearing without invoking native destroy calls.
 */
internal class HdrCaptureResourceTracker<T : HdrCaptureResourceHandle> {
    private val inFlight: MutableSet<T> = Collections.synchronizedSet(mutableSetOf())

    val activeCount: Int
        get() = synchronized(inFlight) { inFlight.size }

    fun track(handle: T) {
        val _ = inFlight.add(handle)
    }

    fun finishHandle(
        handle: T,
        teardownAbandoned: Boolean,
        releaseNative: (T) -> Unit,
    ) {
        val _ = inFlight.remove(handle)
        if (teardownAbandoned) {
            handle.markAbandoned()
        } else {
            releaseNative(handle)
        }
    }

    fun drainAndReleaseAll(releaseNative: (T) -> Unit) {
        val remaining = synchronized(inFlight) {
            val copy = inFlight.toList()
            inFlight.clear()
            copy
        }
        for (handle in remaining) {
            releaseNative(handle)
        }
    }

    fun abandonAll() {
        synchronized(inFlight) {
            for (handle in inFlight) {
                handle.markAbandoned()
            }
            inFlight.clear()
        }
    }
}

/**
 * Executes the completion and cleanup lifecycle for an asynchronous `readRenderTargetPixels`
 * callback. Always clears the direct readback buffer in `finally`, and skips native Filament
 * resource destruction whenever [teardownAbandoned] is true or the handle was already abandoned.
 */
internal fun <T : HdrCaptureResourceHandle> finishHdrReadbackCallback(
    cancelled: Boolean,
    destroyed: Boolean,
    teardownAbandoned: () -> Boolean,
    hasBuffer: Boolean,
    readFrame: () -> HdrLinearFrame?,
    finishRequest: (HdrLinearFrame?) -> Unit,
    clearBuffer: () -> Unit,
    tracker: HdrCaptureResourceTracker<T>,
    handle: T,
    releaseNative: (T) -> Unit,
) {
    try {
        if (cancelled || destroyed || teardownAbandoned() || !hasBuffer) {
            finishRequest(null)
        } else {
            finishRequest(readFrame())
        }
    } catch (_: Exception) {
        finishRequest(null)
    } finally {
        clearBuffer()
        tracker.finishHandle(handle, teardownAbandoned(), releaseNative)
    }
}

/**
 * Pure-Kotlin sun shadow casting enablement decision shared between [WorldRenderer.syncSunShadows]
 * and [WorldRenderer.applyArCoreHdrLightEstimate].
 */
internal fun resolveSunShadowCastingEnabled(
    shadowDetail: Int,
    gpuOverloaded: Boolean,
    batterySaver: Boolean,
    cascadeReduction: Int,
    deviceTier: DeviceTier,
    cascades: Int = FilamentRenderPolicy.resolveSunCascadeCount(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
    ),
): Boolean = sunShadowsEnabled(shadowDetail) && cascades > 0

/**
 * Applies an [ArCoreHdrLightEstimate] to the directional sun light while preserving the same
 * shadow-casting guardrails as [WorldRenderer.syncSunShadows]. Returns the resolved shadow-caster
 * state (`true` or `false`).
 */
internal inline fun applyArCoreSunLightEstimate(
    estimate: ArCoreHdrLightEstimate,
    shadowDetail: Int,
    gpuOverloaded: Boolean,
    batterySaver: Boolean,
    cascadeReduction: Int,
    deviceTier: DeviceTier,
    appliedSunShadowCaster: Boolean?,
    cascades: Int = FilamentRenderPolicy.resolveSunCascadeCount(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
    ),
    setDirection: (Float, Float, Float) -> Unit,
    setColor: (Float, Float, Float) -> Unit,
    setIntensity: (Float) -> Unit,
    setShadowCaster: (Boolean) -> Unit,
): Boolean {
    setDirection(estimate.directionX, estimate.directionY, estimate.directionZ)
    setColor(estimate.colorR, estimate.colorG, estimate.colorB)
    setIntensity(estimate.intensityLux)
    val shouldCastSunShadows = resolveSunShadowCastingEnabled(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
        cascades = cascades,
    )
    if (appliedSunShadowCaster != shouldCastSunShadows) {
        setShadowCaster(shouldCastSunShadows)
    }
    return shouldCastSunShadows
}

/**
 * Pure-Kotlin coordinator for releasing ARCore session, Filament scene-layer GPU resources,
 * tracking status, and lighting overrides on passthrough deactivation or aggressive memory trim.
 */
internal inline fun teardownArCorePassthroughLifecycle(
    hasActiveSession: Boolean,
    hasSceneLayer: Boolean,
    hasLightingOverride: Boolean,
    pauseAndCloseSession: () -> Unit,
    destroySceneLayer: () -> Unit,
    resetTrackingStatus: () -> Unit,
    restoreLighting: () -> Unit,
) {
    // Destroy and flush the Filament Stream before releasing ArCoreEglFrameBridge so Filament
    // completes sampling and dispatches HardwareBuffer release callbacks while the EGL worker
    // thread and ImageReader ring are still alive.
    if (hasSceneLayer) {
        destroySceneLayer()
    }
    if (hasActiveSession) {
        pauseAndCloseSession()
        resetTrackingStatus()
    }
    if (hasLightingOverride) {
        restoreLighting()
    }
}

/**
 * Restores the full mono viewport, camera projection, and stereoscopic teardown state when
 * returning to mono rendering after a panorama capture (`lastAppliedFov = -1.0`), FOV change, or
 * stereoscopic preview (`lastStereoApplied = true`).
 *
 * Viewport restoration and stereo cleanup are intentionally decoupled from [arCoreSessionActive]
 * so active ARCore sessions do not stay cropped or leak stereo GPU targets after panorama or
 * stereo passes while preserving [arCoreCustomProjection].
 *
 * @return the updated `lastAppliedFov` value (`fovDegrees` when restored, otherwise [lastAppliedFov]).
 */
internal inline fun restoreMonoViewportAndProjectionIfNeeded(
    arCoreSessionActive: Boolean,
    arCoreCustomProjection: DoubleArray?,
    lastStereoApplied: Boolean,
    lastAppliedFov: Double,
    fovDegrees: Double,
    viewportWidth: Int,
    viewportHeight: Int,
    restoreViewport: (width: Int, height: Int) -> Unit,
    applyPerspectiveProjection: () -> Unit,
    applyArCoreCustomProjection: (DoubleArray) -> Unit,
    cleanupStereoState: () -> Unit,
): Double {
    val needsMonoRestore = lastStereoApplied || abs(lastAppliedFov - fovDegrees) > 0.05
    if (!needsMonoRestore) {
        return lastAppliedFov
    }
    if (viewportWidth > 0 && viewportHeight > 0) {
        restoreViewport(viewportWidth, viewportHeight)
    }
    if (arCoreSessionActive && arCoreCustomProjection != null) {
        applyArCoreCustomProjection(arCoreCustomProjection)
    } else {
        applyPerspectiveProjection()
    }
    if (lastStereoApplied) {
        cleanupStereoState()
    }
    return fovDegrees
}
