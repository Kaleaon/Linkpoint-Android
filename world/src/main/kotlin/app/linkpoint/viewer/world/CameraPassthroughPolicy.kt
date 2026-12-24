package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.StudioBackdropMode
import com.google.android.filament.SwapChainFlags

/** Camera lens facing for Camera Passthrough preview. */
enum class CameraPassthroughLens {
    REAR,
    FRONT,
    ;

    fun toggled(): CameraPassthroughLens = when (this) {
        REAR -> FRONT
        FRONT -> REAR
    }
}

/** Active runtime camera passthrough backend. */
enum class CameraPassthroughBackend {
    NONE,
    CAMERAX_2D,
    ARCORE_6DOF,
}

/** Non-blocking capability state for Google Play Services for AR (ARCore). */
enum class ArCoreAvailabilityStatus {
    UNKNOWN,
    CHECKING,
    SUPPORTED_INSTALLED,
    SUPPORTED_NEEDS_INSTALL,
    UNSUPPORTED,
}

/** Tracking and surface-anchoring state for an active ARCore 6DoF passthrough session. */
enum class ArCoreTrackingStatus {
    INACTIVE,
    INITIALIZING,
    SCANNING_SURFACES,
    SURFACE_READY,
    ANCHORED,
    TRACKING_LOST,
}

/** Reason why ARCore 6DoF tracking fell back to 2D CameraX + 3DoF gyroscope passthrough. */
enum class ArCoreFallbackReason {
    NONE,
    FRONT_CAMERA,
    CONSTRAINED_DEVICE_TIER,
    ADAPTIVE_BUDGET_CONSERVE,
    ARCORE_UNSUPPORTED,
    ARCORE_INSTALL_REQUIRED,
    ARCORE_SESSION_FAILED,
}

/** Actionable reason why Camera Passthrough is currently unavailable or paused. */
enum class CameraPassthroughUnavailableReason {
    NONE,
    UNSUPPORTED_BACKEND,
    NO_CAMERA_HARDWARE,
    PERMISSION_DENIED,
    THERMAL_THROTTLED,
    BATTERY_SAVER,
    MEMORY_TRIMMED,
}

/** Resolved runtime state for ARCore 6DoF or CameraX 2D passthrough preview. */
data class CameraPassthroughState(
    val requested: Boolean = false,
    val active: Boolean = false,
    val lens: CameraPassthroughLens = CameraPassthroughLens.REAR,
    val unavailableReason: CameraPassthroughUnavailableReason = CameraPassthroughUnavailableReason.NONE,
    val shouldRevertBackdrop: Boolean = false,
    val backend: CameraPassthroughBackend = if (active) CameraPassthroughBackend.CAMERAX_2D else CameraPassthroughBackend.NONE,
    val arCoreAvailability: ArCoreAvailabilityStatus = ArCoreAvailabilityStatus.UNKNOWN,
    val arCoreTrackingStatus: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
    val arCoreFallbackReason: ArCoreFallbackReason = ArCoreFallbackReason.NONE,
    val liveLightMatchEnabled: Boolean = false,
) {
    /** True when ARCore 6DoF tracking and in-Filament camera backdrop rendering are active. */
    val isArCoreActive: Boolean
        get() = active && backend == CameraPassthroughBackend.ARCORE_6DOF

    /** True when 2D CameraX preview behind a translucent Filament surface is active. */
    val isCameraXActive: Boolean
        get() = active && backend == CameraPassthroughBackend.CAMERAX_2D

    /** True when the avatar is currently anchored to a detected ARCore horizontal surface. */
    val isSurfaceAnchored: Boolean
        get() = isArCoreActive && arCoreTrackingStatus == ArCoreTrackingStatus.ANCHORED
}

/**
 * Pure-Kotlin policy and state machine for ARCore 6DoF and CameraX 2D passthrough preview.
 *
 * Guarantees:
 * - ARCore 6DoF is selected only when rear camera, hardware Filament passthrough support, camera
 *   permission, `SUPPORTED_INSTALLED` ARCore availability, and healthy session state all hold.
 * - Unsupported devices, front-camera sessions, and session failures fall back cleanly to 2D
 *   CameraX + 3DoF gyroscope passthrough with a concise [ArCoreFallbackReason].
 * - Transparent Filament `SwapChainFlags.CONFIG_TRANSPARENT` is used only for 2D CameraX overlay
 *   mode; ARCore 6DoF renders the camera background directly inside Filament with an opaque
 *   `SwapChainFlags.CONFIG_DEFAULT` swapchain so Ultra HDR snapshots and MP4 recording capture the
 *   unified composite frame.
 * - Both ARCore and CameraX are suspended immediately whenever the app pauses (`!isWorldResumed`),
 *   enters PiP/external-only mode, or escalates into severe thermal throttling.
 * - Selecting [StudioBackdropMode.CAMERA_PASSTHROUGH] automatically enables `isolateSelfOnly` when
 *   no specific scene object is already isolated.
 */
object CameraPassthroughPolicy {

    /** Resolve Filament `Engine.createSwapChain` flags for legacy transparent passthrough check. */
    fun resolveSwapChainFlags(
        transparentPassthrough: Boolean,
        translucentBlendSupported: Boolean,
    ): Long = if (transparentPassthrough && translucentBlendSupported) {
        SwapChainFlags.CONFIG_TRANSPARENT
    } else {
        SwapChainFlags.CONFIG_DEFAULT
    }

    /**
     * Resolve Filament `Engine.createSwapChain` flags for the active [backend].
     * ARCore renders the camera feed inside Filament on an opaque swapchain; only 2D CameraX
     * passthrough requires a transparent swapchain.
     */
    fun resolveSwapChainFlagsForBackend(
        backend: CameraPassthroughBackend,
        translucentBlendSupported: Boolean,
    ): Long = if (backend == CameraPassthroughBackend.CAMERAX_2D && translucentBlendSupported) {
        SwapChainFlags.CONFIG_TRANSPARENT
    } else {
        SwapChainFlags.CONFIG_DEFAULT
    }

    /**
     * Resolve updated [CinematicLookSettings] when the user selects [backdrop] in Phototools.
     * Automatically enables [CinematicLookSettings.isolateSelfOnly] when entering
     * [StudioBackdropMode.CAMERA_PASSTHROUGH] and no specific object is currently isolated.
     */
    fun resolveBackdropSelection(
        current: CinematicLookSettings,
        backdrop: StudioBackdropMode,
        hasExplicitObjectIsolation: Boolean,
    ): CinematicLookSettings {
        val nextIsolateSelf = if (backdrop.isTransparentPassthrough && !hasExplicitObjectIsolation) {
            true
        } else {
            current.isolateSelfOnly
        }
        return current.copy(
            studioBackdrop = backdrop,
            isolateSelfOnly = nextIsolateSelf,
        )
    }

    /**
     * Returns true when the current [deviceTier] and adaptive frame-budget state permit
     * ARCore 6DoF tracking and HDR light estimation.
     */
    fun isArCoreAllowedForPerformanceBudget(
        deviceTier: DeviceTier,
        isSevereAdaptiveBudget: Boolean,
    ): Boolean = deviceTier != DeviceTier.CONSTRAINED && !isSevereAdaptiveBudget

    /**
     * Evaluate whether Camera Passthrough should run via ARCore 6DoF, fall back to 2D CameraX,
     * pause, or revert to the standard opaque backdrop given current hardware, permission,
     * ARCore availability, device tier, adaptive frame budget, lifecycle, and thermal signals.
     */
    fun resolveState(
        backdrop: StudioBackdropMode,
        rendererSupportsPassthrough: Boolean,
        hasCameraHardware: Boolean,
        hasCameraPermission: Boolean,
        permissionDenied: Boolean,
        isWorldResumed: Boolean,
        isSevereThermal: Boolean,
        isInPip: Boolean,
        externalDisplayOnlyMode: Boolean,
        lens: CameraPassthroughLens,
        arCoreAvailability: ArCoreAvailabilityStatus = ArCoreAvailabilityStatus.UNSUPPORTED,
        arCoreTrackingStatus: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
        arCoreSessionFailed: Boolean = false,
        liveLightMatchRequested: Boolean = true,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        isSevereAdaptiveBudget: Boolean = false,
        rendererSupportsArCore: Boolean = true,
        stereoPreviewEnabled: Boolean = false,
        batterySaver: Boolean = false,
        isThermalThrottling: Boolean = false,
        memoryTrimPaused: Boolean = false,
    ): CameraPassthroughState {
        if (!backdrop.isTransparentPassthrough) {
            return CameraPassthroughState(
                requested = false,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.NONE,
                shouldRevertBackdrop = false,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }
        if (!rendererSupportsPassthrough) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.UNSUPPORTED_BACKEND,
                shouldRevertBackdrop = true,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }
        if (!hasCameraHardware) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.NO_CAMERA_HARDWARE,
                shouldRevertBackdrop = true,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }
        if (!hasCameraPermission) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = if (permissionDenied) {
                    CameraPassthroughUnavailableReason.PERMISSION_DENIED
                } else {
                    CameraPassthroughUnavailableReason.NONE
                },
                shouldRevertBackdrop = permissionDenied,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }
        if (isSevereThermal) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.THERMAL_THROTTLED,
                shouldRevertBackdrop = false,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }
        val lifecycleAllowsCamera = isWorldResumed && !isInPip && !externalDisplayOnlyMode
        if (!lifecycleAllowsCamera) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.NONE,
                shouldRevertBackdrop = false,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }

        val performanceAllowsArCore = isArCoreAllowedForPerformanceBudget(
            deviceTier = deviceTier,
            isSevereAdaptiveBudget = isSevereAdaptiveBudget,
        )
        val canUseArCore =
            rendererSupportsArCore &&
                !stereoPreviewEnabled &&
                lens == CameraPassthroughLens.REAR &&
                performanceAllowsArCore &&
                arCoreAvailability == ArCoreAvailabilityStatus.SUPPORTED_INSTALLED &&
                !arCoreSessionFailed

        if (canUseArCore) {
            val resolvedTracking = if (arCoreTrackingStatus == ArCoreTrackingStatus.INACTIVE) {
                ArCoreTrackingStatus.INITIALIZING
            } else {
                arCoreTrackingStatus
            }
            return CameraPassthroughState(
                requested = true,
                active = true,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.NONE,
                shouldRevertBackdrop = false,
                backend = CameraPassthroughBackend.ARCORE_6DOF,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = resolvedTracking,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = liveLightMatchRequested && !batterySaver && !isThermalThrottling,
            )
        }

        if (isThermalThrottling) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.THERMAL_THROTTLED,
                shouldRevertBackdrop = false,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }
        if (memoryTrimPaused) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.MEMORY_TRIMMED,
                shouldRevertBackdrop = false,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }
        if (batterySaver) {
            return CameraPassthroughState(
                requested = true,
                active = false,
                lens = lens,
                unavailableReason = CameraPassthroughUnavailableReason.BATTERY_SAVER,
                shouldRevertBackdrop = false,
                backend = CameraPassthroughBackend.NONE,
                arCoreAvailability = arCoreAvailability,
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
                arCoreFallbackReason = ArCoreFallbackReason.NONE,
                liveLightMatchEnabled = false,
            )
        }

        val fallbackReason = when {
            lens == CameraPassthroughLens.FRONT -> ArCoreFallbackReason.FRONT_CAMERA

            deviceTier == DeviceTier.CONSTRAINED -> ArCoreFallbackReason.CONSTRAINED_DEVICE_TIER

            isSevereAdaptiveBudget -> ArCoreFallbackReason.ADAPTIVE_BUDGET_CONSERVE

            arCoreSessionFailed -> ArCoreFallbackReason.ARCORE_SESSION_FAILED

            !rendererSupportsArCore -> ArCoreFallbackReason.ARCORE_UNSUPPORTED

            stereoPreviewEnabled -> ArCoreFallbackReason.ARCORE_UNSUPPORTED

            arCoreAvailability == ArCoreAvailabilityStatus.SUPPORTED_NEEDS_INSTALL ->
                ArCoreFallbackReason.ARCORE_INSTALL_REQUIRED

            arCoreAvailability == ArCoreAvailabilityStatus.UNSUPPORTED ->
                ArCoreFallbackReason.ARCORE_UNSUPPORTED

            else -> ArCoreFallbackReason.NONE
        }
        return CameraPassthroughState(
            requested = true,
            active = true,
            lens = lens,
            unavailableReason = CameraPassthroughUnavailableReason.NONE,
            shouldRevertBackdrop = false,
            backend = CameraPassthroughBackend.CAMERAX_2D,
            arCoreAvailability = arCoreAvailability,
            arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
            arCoreFallbackReason = fallbackReason,
            liveLightMatchEnabled = false,
        )
    }
}
