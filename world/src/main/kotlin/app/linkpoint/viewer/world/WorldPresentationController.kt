package app.linkpoint.viewer.world

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.ReplayBufferDecision
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TimelapseRecordingDecision
import app.linkpoint.core.scene.VideoRecordingDecision
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import com.google.android.filament.Skybox

/**
 * Immutable UI and lifecycle state for dual-display Presentation Theater Mode.
 */
data class ExternalPresentationState(
    val availableDisplays: List<ExternalPresentationDisplay> = emptyList(),
    val theaterModeEnabled: Boolean = false,
    val activeDisplayId: Int? = null,
    val activeDisplayName: String? = null,
    val activeDisplayWidthPx: Int = 0,
    val activeDisplayHeightPx: Int = 0,
    val showWornHudsOnExternalDisplay: Boolean = false,
    val externalSurfaceReady: Boolean = false,
) {
    val hasExternalDisplay: Boolean
        get() = availableDisplays.isNotEmpty()

    val isPresentingExternally: Boolean
        get() = theaterModeEnabled && activeDisplayId != null

    val activeResolutionLabel: String
        get() = if (activeDisplayWidthPx > 0 && activeDisplayHeightPx > 0) {
            "$activeDisplayWidthPx×$activeDisplayHeightPx"
        } else {
            availableDisplays.firstOrNull { it.displayId == activeDisplayId }?.resolutionLabel.orEmpty()
        }
}

/**
 * Pure-Kotlin state reducer for [ExternalPresentationState] transitions across hot-plug events,
 * user toggles, and Activity lifecycle dismissal.
 */
object ExternalPresentationPolicy {
    fun onAvailableDisplaysChanged(
        current: ExternalPresentationState,
        displays: List<ExternalPresentationDisplay>,
    ): ExternalPresentationState {
        val activeId = current.activeDisplayId
        val matchingActive = activeId?.let { id -> displays.firstOrNull { it.displayId == id } }
        return if (current.theaterModeEnabled && matchingActive == null) {
            current.copy(
                availableDisplays = displays,
                theaterModeEnabled = false,
                activeDisplayId = null,
                activeDisplayName = null,
                activeDisplayWidthPx = 0,
                activeDisplayHeightPx = 0,
                externalSurfaceReady = false,
            )
        } else if (matchingActive != null) {
            current.copy(
                availableDisplays = displays,
                activeDisplayName = matchingActive.name,
                activeDisplayWidthPx = if (current.activeDisplayWidthPx > 0) current.activeDisplayWidthPx else matchingActive.widthPx,
                activeDisplayHeightPx = if (current.activeDisplayHeightPx > 0) current.activeDisplayHeightPx else matchingActive.heightPx,
            )
        } else {
            current.copy(availableDisplays = displays)
        }
    }

    fun setTheaterModeEnabled(
        current: ExternalPresentationState,
        enabled: Boolean,
        preferredDisplayId: Int? = null,
    ): ExternalPresentationState {
        if (!enabled) {
            return current.copy(
                theaterModeEnabled = false,
                activeDisplayId = null,
                activeDisplayName = null,
                activeDisplayWidthPx = 0,
                activeDisplayHeightPx = 0,
                externalSurfaceReady = false,
            )
        }
        val target = preferredDisplayId?.let { id -> current.availableDisplays.firstOrNull { it.displayId == id } }
            ?: current.activeDisplayId?.let { id -> current.availableDisplays.firstOrNull { it.displayId == id } }
            ?: current.availableDisplays.firstOrNull()
            ?: return current.copy(
                theaterModeEnabled = false,
                activeDisplayId = null,
                activeDisplayName = null,
                activeDisplayWidthPx = 0,
                activeDisplayHeightPx = 0,
                externalSurfaceReady = false,
            )
        val sameDisplay = current.theaterModeEnabled && current.activeDisplayId == target.displayId
        return current.copy(
            theaterModeEnabled = true,
            activeDisplayId = target.displayId,
            activeDisplayName = target.name,
            activeDisplayWidthPx = if (sameDisplay && current.activeDisplayWidthPx > 0) current.activeDisplayWidthPx else target.widthPx,
            activeDisplayHeightPx = if (sameDisplay && current.activeDisplayHeightPx > 0) current.activeDisplayHeightPx else target.heightPx,
            externalSurfaceReady = if (sameDisplay) current.externalSurfaceReady else false,
        )
    }

    fun onSurfaceReadyChanged(
        current: ExternalPresentationState,
        ready: Boolean,
        widthPx: Int,
        heightPx: Int,
    ): ExternalPresentationState {
        if (!current.theaterModeEnabled) {
            return current.copy(externalSurfaceReady = false)
        }
        return current.copy(
            externalSurfaceReady = ready,
            activeDisplayWidthPx = if (widthPx > 0) widthPx else current.activeDisplayWidthPx,
            activeDisplayHeightPx = if (heightPx > 0) heightPx else current.activeDisplayHeightPx,
        )
    }

    fun onPresentationDismissed(
        current: ExternalPresentationState,
        dismissedDisplayId: Int? = null,
    ): ExternalPresentationState {
        if (dismissedDisplayId != null && current.activeDisplayId != null && current.activeDisplayId != dismissedDisplayId) {
            return current
        }
        return setTheaterModeEnabled(current, enabled = false)
    }

    /**
     * Resolves the display cutout mode for an external presentation window:
     * `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` on API 30+ and
     * `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` on API 29.
     */
    @SuppressLint("InlinedApi")
    fun resolveDisplayCutoutMode(sdkInt: Int = Build.VERSION.SDK_INT): Int = if (sdkInt >= Build.VERSION_CODES.R) {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    } else {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    /**
     * Configures an external [Presentation] [Window] for full-bleed Theater Mode: edge-to-edge
     * layout, API 29–34 contrast scrim disabling, API-appropriate display cutout mode, and
     * transient immersive system bar hiding.
     */
    // The API 29 contrast-scrim control is deprecated at 35 but still needed on API 29-34.
    @Suppress("DEPRECATION")
    fun configurePresentationWindow(
        window: Window,
        view: View,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (sdkInt < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        window.attributes = WindowManager.LayoutParams().apply {
            val _ = copyFrom(window.attributes)
            layoutInDisplayCutoutMode = resolveDisplayCutoutMode(sdkInt)
        }
        WindowCompat.getInsetsController(window, view).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/**
 * Full-screen, HUD-free Android [Presentation] hosting a dedicated [SurfaceView] for Linkpoint's
 * secondary Filament `SwapChain` on an external monitor or wired display glasses.
 *
 * Lifecycle is strictly bound to [MainActivity] so no `SYSTEM_ALERT_WINDOW` permission is required.
 */
private class WorldExternalPresentation(
    outerContext: Context,
    display: Display,
) : Presentation(outerContext, display) {
    val surfaceView: SurfaceView = SurfaceView(context).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        keepScreenOn = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(surfaceView)
        }
        setContentView(container)
        window?.let { presentationWindow ->
            ExternalPresentationPolicy.configurePresentationWindow(
                window = presentationWindow,
                view = presentationWindow.decorView,
            )
        }
    }
}

/**
 * Activity-scoped controller that owns the [android.app.Presentation] window for external display
 * Theater Mode and binds its [SurfaceView] to the active [WorldRenderEngine].
 */
class WorldPresentationController(
    private val activity: Activity,
    private val resolveDisplay: (displayId: Int) -> Display?,
    private val onSurfaceReadyChanged: (ready: Boolean, widthPx: Int, heightPx: Int) -> Unit,
    private val onPresentationDismissed: (displayId: Int?) -> Unit,
) {
    private var activePresentation: WorldExternalPresentation? = null
    private var activeDisplayId: Int? = null
    private var boundEngine: WorldRenderEngine? = null
    private var activityStarted: Boolean = false
    private var destroyed: Boolean = false

    val isShowing: Boolean
        get() = activePresentation?.isShowing == true

    fun onActivityStarted() {
        activityStarted = true
    }

    fun onActivityStopped() {
        activityStarted = false
        dismiss(notifyHost = true)
    }

    fun destroy() {
        destroyed = true
        activityStarted = false
        dismiss(notifyHost = false)
    }

    /**
     * Synchronizes the [Presentation] window and secondary Filament `SwapChain` binding with the
     * latest [ExternalPresentationState] and active [WorldRenderEngine].
     */
    fun sync(
        state: ExternalPresentationState,
        engine: WorldRenderEngine?,
    ) {
        if (destroyed || activity.isFinishing || activity.isDestroyed) {
            dismiss(notifyHost = false)
            return
        }
        val targetDisplayId = state.activeDisplayId
        val shouldShow = activityStarted &&
            state.theaterModeEnabled &&
            targetDisplayId != null &&
            engine != null &&
            engine.supportsExternalPresentationDisplay

        if (!shouldShow) {
            if (activePresentation != null || boundEngine != null) {
                dismiss(notifyHost = false)
            }
            return
        }

        val display = resolveDisplay(targetDisplayId)
        if (display == null || !display.isValid) {
            dismiss(notifyHost = true)
            return
        }

        val currentPresentation = activePresentation
        if (currentPresentation != null && activeDisplayId == targetDisplayId && currentPresentation.isShowing) {
            if (boundEngine !== engine) {
                boundEngine?.detachExternalDisplay()
                boundEngine = engine
                engine.attachExternalDisplay(
                    surfaceView = currentPresentation.surfaceView,
                    display = display,
                    onSurfaceReadyChanged = onSurfaceReadyChanged,
                )
            }
            return
        }

        // Switching displays or opening a fresh Presentation window.
        dismiss(notifyHost = false)

        val presentation = WorldExternalPresentation(activity, display)
        presentation.setOnDismissListener {
            if (activePresentation === presentation) {
                val dismissedId = activeDisplayId
                activePresentation = null
                activeDisplayId = null
                boundEngine?.detachExternalDisplay()
                boundEngine = null
                onSurfaceReadyChanged(false, 0, 0)
                onPresentationDismissed(dismissedId)
            }
        }
        val shown = runCatching {
            presentation.show()
            true
        }.getOrElse { ex ->
            if (ex is WindowManager.InvalidDisplayException || ex is IllegalStateException || ex is IllegalArgumentException) {
                false
            } else {
                false
            }
        }
        if (!shown) {
            onSurfaceReadyChanged(false, 0, 0)
            onPresentationDismissed(targetDisplayId)
            return
        }

        activePresentation = presentation
        activeDisplayId = targetDisplayId
        boundEngine = engine
        engine.attachExternalDisplay(
            surfaceView = presentation.surfaceView,
            display = display,
            onSurfaceReadyChanged = onSurfaceReadyChanged,
        )
    }

    fun dismiss(notifyHost: Boolean = true) {
        val presentation = activePresentation
        val dismissedId = activeDisplayId
        val engine = boundEngine
        activePresentation = null
        activeDisplayId = null
        boundEngine = null

        engine?.detachExternalDisplay()
        if (presentation != null) {
            presentation.setOnDismissListener(null)
            val _ = runCatching {
                if (presentation.isShowing) {
                    presentation.dismiss()
                }
            }
        }
        onSurfaceReadyChanged(false, 0, 0)
        if (notifyHost && dismissedId != null) {
            onPresentationDismissed(dismissedId)
        }
    }
}

internal fun resolveWorldVideoRecordingPolicy(
    deviceTier: DeviceTier,
    graphicsPresetLevel: Int,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    powerState: DevicePowerState,
    batterySaverEnabled: Boolean = false,
    gpuOverloaded: Boolean = false,
    availableStorageBytes: Long? = null,
): VideoRecordingDecision {
    val videoPowerPolicy = budget.toFilamentPowerLoadPolicy(
        batterySaverEnabled = powerState.isEffectiveBatterySaver(batterySaverEnabled),
        thermalThrottling = powerState.isThermalProtectionActive || powerState.isSevereThermal,
        gpuOverloaded = gpuOverloaded,
    )
    return VideoRecordingPolicy.evaluate(
        deviceTier = deviceTier,
        graphicsPresetLevel = graphicsPresetLevel,
        powerPolicy = videoPowerPolicy,
        thermalLevel = powerState.thermalPressure.toVideoThermalLevel(),
        budgetTier = budget.tier.toVideoBudgetTier(),
        availableStorageBytes = availableStorageBytes,
    )
}

internal fun resolveWorldReplayBufferPolicy(
    deviceTier: DeviceTier,
    graphicsPresetLevel: Int,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    powerState: DevicePowerState,
    batterySaverEnabled: Boolean = false,
    gpuOverloaded: Boolean = false,
    availableStorageBytes: Long? = null,
): ReplayBufferDecision {
    val videoPowerPolicy = budget.toFilamentPowerLoadPolicy(
        batterySaverEnabled = powerState.isEffectiveBatterySaver(batterySaverEnabled),
        thermalThrottling = powerState.isThermalProtectionActive || powerState.isSevereThermal,
        gpuOverloaded = gpuOverloaded,
    )
    return VideoRecordingPolicy.evaluateReplay(
        deviceTier = deviceTier,
        graphicsPresetLevel = graphicsPresetLevel,
        powerPolicy = videoPowerPolicy,
        thermalLevel = powerState.thermalPressure.toVideoThermalLevel(),
        budgetTier = budget.tier.toVideoBudgetTier(),
        availableStorageBytes = availableStorageBytes,
    )
}

internal fun resolveWorldTimelapseRecordingPolicy(
    deviceTier: DeviceTier,
    graphicsPresetLevel: Int,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    powerState: DevicePowerState,
    batterySaverEnabled: Boolean = false,
    gpuOverloaded: Boolean = false,
    availableStorageBytes: Long? = null,
): TimelapseRecordingDecision {
    val videoPowerPolicy = budget.toFilamentPowerLoadPolicy(
        batterySaverEnabled = powerState.isEffectiveBatterySaver(batterySaverEnabled),
        thermalThrottling = powerState.isThermalProtectionActive || powerState.isSevereThermal,
        gpuOverloaded = gpuOverloaded,
    )
    return VideoRecordingPolicy.evaluateTimelapse(
        deviceTier = deviceTier,
        graphicsPresetLevel = graphicsPresetLevel,
        powerPolicy = videoPowerPolicy,
        thermalLevel = powerState.thermalPressure.toVideoThermalLevel(),
        budgetTier = budget.tier.toVideoBudgetTier(),
        availableStorageBytes = availableStorageBytes,
    )
}

/**
 * Cadence mode for the secondary Filament external-display mirror pass when mirroring alongside
 * the primary window (`externalDisplayOnlyMode == false`).
 */
internal enum class ExternalDisplayMirrorMode(val frameInterval: Int) {
    /** Render the secondary mirror pass on every eligible primary frame at native resolution. */
    FULL(frameInterval = 1),

    /** Pace the secondary mirror pass to every second eligible primary frame under moderate load. */
    PACED(frameInterval = 2),

    /** Pause the secondary mirror pass to protect primary responsiveness, battery, and thermals. */
    PAUSED(frameInterval = 0),
}

/**
 * Pure-Kotlin, zero-allocation power-and-thermal policy for the secondary external-display mirror
 * pass, modeled on [resolveWorldVideoRecordingPolicy].
 *
 * - Returns [ExternalDisplayMirrorMode.PAUSED] on [DeviceTier.CONSTRAINED], effective Battery Saver,
 *   active or severe thermal throttling, GPU overload, or [AdaptiveFrameGovernor.BudgetTier.CONSERVE].
 * - Returns [ExternalDisplayMirrorMode.PACED] under [AdaptiveFrameGovernor.BudgetTier.BALANCED],
 *   thermal pre-throttle, or explicit mild load.
 * - Returns [ExternalDisplayMirrorMode.FULL] on unconstrained [AdaptiveFrameGovernor.BudgetTier.FULL]
 *   frames so capable devices keep full native external resolution and full frame cadence.
 */
internal fun resolveExternalDisplayMirrorMode(
    deviceTier: DeviceTier,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    powerState: DevicePowerState,
    batterySaverEnabled: Boolean = false,
    appliedThermalTier: ThermalHeadroomTier = powerState.thermalTier,
    gpuOverloaded: Boolean = false,
    mildLoad: Boolean = false,
): ExternalDisplayMirrorMode {
    if (deviceTier == DeviceTier.CONSTRAINED ||
        powerState.isEffectiveBatterySaver(batterySaverEnabled) ||
        powerState.isThermalProtectionActive ||
        powerState.isSevereThermal ||
        appliedThermalTier == ThermalHeadroomTier.THROTTLED ||
        gpuOverloaded ||
        budget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE
    ) {
        return ExternalDisplayMirrorMode.PAUSED
    }
    if (budget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ||
        powerState.isThermalPreThrottle ||
        appliedThermalTier == ThermalHeadroomTier.PRE_THROTTLE ||
        mildLoad
    ) {
        return ExternalDisplayMirrorMode.PACED
    }
    return ExternalDisplayMirrorMode.FULL
}

/**
 * Pure-Kotlin, zero-allocation cadence tracker for secondary external-display mirror frames.
 */
internal class ExternalDisplayMirrorPacer {
    private val mirrorBackoff = FilamentBeginFrameBackoff()

    var pacedFrameCounter: Int = 0
        private set

    var lastMode: ExternalDisplayMirrorMode = ExternalDisplayMirrorMode.PAUSED
        private set

    /**
     * Evaluates whether the secondary mirror pass should execute on the current rendered primary
     * frame under [mode], advancing the internal cadence counter without allocating.
     */
    fun shouldRenderFrame(mode: ExternalDisplayMirrorMode): Boolean {
        lastMode = mode
        return when (mode) {
            ExternalDisplayMirrorMode.PAUSED -> {
                pacedFrameCounter = 0
                mirrorBackoff.reset()
                false
            }

            ExternalDisplayMirrorMode.FULL -> {
                pacedFrameCounter = 0
                mirrorBackoff.shouldAttemptBeginFrame()
            }

            ExternalDisplayMirrorMode.PACED -> {
                val interval = mode.frameInterval.coerceAtLeast(2)
                val shouldRender = pacedFrameCounter == 0
                pacedFrameCounter = (pacedFrameCounter + 1) % interval
                shouldRender && mirrorBackoff.shouldAttemptBeginFrame()
            }
        }
    }

    /** A failed secondary beginFrame arms only the secondary cooldown. */
    fun onMirrorFrameSkipped() {
        mirrorBackoff.onBeginFrameSkipped()
        pacedFrameCounter = 0
    }

    fun onMirrorFrameAccepted() {
        mirrorBackoff.onBeginFrameAccepted()
    }

    /** Reset all cadence state on external surface attach/detach and renderer lifecycle transitions. */
    fun reset() {
        pacedFrameCounter = 0
        lastMode = ExternalDisplayMirrorMode.PAUSED
        mirrorBackoff.reset()
    }
}

/**
 * Zero-allocation coordinator for a single secondary external-display mirror pass:
 * invokes [beginFrame], runs [renderPass] and measures [endFrame] swap duration on success,
 * or updates only [mirrorPacer] when [beginFrame] returns `false`.
 *
 * Returns the measured swap duration in nanoseconds (`0L` if [beginFrame] returned `false`).
 */
internal inline fun executeSecondaryExternalMirrorPass(
    mirrorPacer: ExternalDisplayMirrorPacer,
    nanoTime: () -> Long = System::nanoTime,
    beginFrame: () -> Boolean,
    renderPass: () -> Unit,
    endFrame: () -> Unit,
): Long {
    if (!beginFrame()) {
        mirrorPacer.onMirrorFrameSkipped()
        return 0L
    }
    mirrorPacer.onMirrorFrameAccepted()
    var secondarySwapPhaseNs = 0L
    try {
        renderPass()
    } finally {
        val swapStartNs = nanoTime()
        endFrame()
        secondarySwapPhaseNs = (nanoTime() - swapStartNs).coerceAtLeast(0L)
    }
    return secondarySwapPhaseNs
}

/**
 * Decodes [StudioBackdropMode]'s display-sRGB backdrop channels to linear RGB for Filament's
 * [Skybox.Builder.color], matching the ES 3.0 linear HDR path in `resolveGlesClearColor`.
 * Filament's `ColorGrading` stage always performs linear-to-sRGB encoding on the main 3D view.
 */
internal fun resolveStudioBackdropLinearColor(mode: StudioBackdropMode): FloatArray = floatArrayOf(
    DynamicSH.srgbToLinear(mode.clearR.coerceIn(0f, 1f).toDouble()).toFloat(),
    DynamicSH.srgbToLinear(mode.clearG.coerceIn(0f, 1f).toDouble()).toFloat(),
    DynamicSH.srgbToLinear(mode.clearB.coerceIn(0f, 1f).toDouble()).toFloat(),
)
