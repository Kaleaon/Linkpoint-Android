package app.linkpoint.viewer.theme

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.world.DevicePowerState

/**
 * Semantic surface treatment descriptor resolved from [NavChrome] per `skin-contracts.v1.json`.
 */
enum class SurfaceTreatment {
    STANDARD,
    BEVEL,
    GLOSS,
    FROSTED,
    AQUA_PORCELAIN,
}

/**
 * Motion curve profile from linkpoint-design `android-canonical-tokens.schema.v4.json`.
 */
enum class MotionProfile(val label: String, @param:StringRes val labelRes: Int) {
    REDUCED("Reduced", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_MOTION_PROFILE_REDUCED)),
    STANDARD("Standard", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_MOTION_PROFILE_STANDARD)),
    EXPRESSIVE("Expressive", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_MOTION_PROFILE_EXPRESSIVE)),
}

/**
 * Effective UI effects state resolved from user preferences, device hardware tier,
 * live power/thermal telemetry, and reduced-motion settings.
 */
data class UiEffectsState(
    val crtEffectsEnabled: Boolean,
    val glassEffectsEnabled: Boolean,
    val decorativeAnimationsEnabled: Boolean,
    val powerOrThermalSuspended: Boolean,
    val crtPausedByPowerPolicy: Boolean,
    val glassPausedByPowerPolicy: Boolean,
    val expressiveMotionEnabled: Boolean = false,
    val expressiveMotionDowngraded: Boolean = false,
    val hardwareTier: DeviceHardwareTier = DeviceHardwareTier.STANDARD,
    val crtPausedByReducedMotion: Boolean = false,
) {
    /**
     * True when live API 31+ `RenderEffect` 2D Compose backdrop blur is permitted by user
     * preferences, hardware tier ([DeviceHardwareTier.STANDARD]), and live power/thermal policy.
     */
    val backdropBlurAllowed: Boolean
        get() = glassEffectsEnabled &&
            hardwareTier == DeviceHardwareTier.STANDARD &&
            !powerOrThermalSuspended
}

/**
 * Pure, unit-testable policy that resolves effective UI effects flags without mutating
 * persisted user preferences.
 */
object UiEffectsPolicy {
    /**
     * Memory class threshold (in MiB) at or below which a device is classified as
     * [DeviceHardwareTier.CONSTRAINED] even when [ActivityManager.isLowRamDevice] is false.
     */
    const val LOW_MEMORY_CLASS_MB = 128

    /** Minimum Android API level (Android 12 / API 31) required for `RenderEffect.createBlurEffect`. */
    const val MIN_BACKDROP_BLUR_API = 31

    /**
     * Pure-Kotlin gating check for API 31+ 2D Compose `RenderEffect` backdrop blur passes.
     * Enforces API 31+, [SurfaceTreatment.FROSTED], active glass effects, [DeviceHardwareTier.STANDARD],
     * no active power/thermal throttling, and a positive blur radius.
     */
    fun isBackdropBlurEligible(
        sdkInt: Int,
        surfaceTreatment: SurfaceTreatment,
        glassEffectsEnabled: Boolean,
        hardwareTier: DeviceHardwareTier = DeviceHardwareTier.STANDARD,
        powerOrThermalSuspended: Boolean = false,
        blurRadius: Float = 0f,
    ): Boolean = sdkInt >= MIN_BACKDROP_BLUR_API &&
        surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEffectsEnabled &&
        hardwareTier == DeviceHardwareTier.STANDARD &&
        !powerOrThermalSuspended &&
        blurRadius > 0f

    /** Convenience overload checking pre-resolved [backdropBlurAllowed] alongside API level and treatment. */
    fun isBackdropBlurEligible(
        sdkInt: Int,
        surfaceTreatment: SurfaceTreatment,
        glassEffectsEnabled: Boolean,
        backdropBlurAllowed: Boolean,
        blurRadius: Float,
    ): Boolean = sdkInt >= MIN_BACKDROP_BLUR_API &&
        surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEffectsEnabled &&
        backdropBlurAllowed &&
        blurRadius > 0f

    /** Pure hardware-tier classifier suitable for unit tests and startup detection. */
    fun classifyHardwareTier(
        isLowRamDevice: Boolean,
        memoryClassMb: Int,
    ): DeviceHardwareTier = classifyDeviceHardwareTier(
        isLowRamDevice = isLowRamDevice,
        memoryClassMb = memoryClassMb,
    )

    /** Evaluates the device hardware tier once from Android's [ActivityManager]. */
    fun detectHardwareTier(context: Context): DeviceHardwareTier = detectDeviceHardwareTier(context)

    /** Default preference value for optional CRT and Liquid Glass effects when no preference is stored. */
    fun defaultEffectsEnabled(hardwareTier: DeviceHardwareTier): Boolean = defaultUiEffectsEnabled(hardwareTier)

    /**
     * True when live in-app Battery Saver, OS Battery Saver, Android Game Mode Battery, or thermal
     * throttling should temporarily suspend optional AGSL shaders, CRT scanlines, and continuous
     * decorative loops.
     */
    fun isPowerOrThermalSuspended(
        appBatterySaver: Boolean,
        osPowerSaveMode: Boolean,
        thermalThrottling: Boolean,
        gameModeBattery: Boolean = false,
    ): Boolean = appBatterySaver || osPowerSaveMode || gameModeBattery || thermalThrottling

    /** Convenience overload evaluating [isPowerOrThermalSuspended] from [DevicePowerState]. */
    fun isPowerOrThermalSuspended(powerState: DevicePowerState): Boolean = powerState.effectiveBatterySaver || powerState.isThermalProtectionActive

    /**
     * Resolves effective UI effects from optional persisted preferences (`null` = unset),
     * hardware tier, live power/thermal state, reduced-motion preference, and active
     * layout [motionProfile].
     */
    fun resolve(
        crtPreference: Boolean?,
        glassPreference: Boolean?,
        hardwareTier: DeviceHardwareTier = DeviceHardwareTier.STANDARD,
        appBatterySaver: Boolean = false,
        osPowerSaveMode: Boolean = false,
        thermalThrottling: Boolean = false,
        reducedMotion: Boolean = false,
        motionProfile: MotionProfile = MotionProfile.STANDARD,
        gameModeBattery: Boolean = false,
    ): UiEffectsState {
        val defaultOn = defaultEffectsEnabled(hardwareTier)
        val desiredCrt = crtPreference ?: defaultOn
        val desiredGlass = glassPreference ?: defaultOn
        val suspended = isPowerOrThermalSuspended(
            appBatterySaver = appBatterySaver,
            osPowerSaveMode = osPowerSaveMode,
            thermalThrottling = thermalThrottling,
            gameModeBattery = gameModeBattery,
        )
        val effectiveCrt = desiredCrt && !suspended && !reducedMotion
        val effectiveGlass = desiredGlass && !suspended
        val effectiveDecorativeAnimations =
            hardwareTier != DeviceHardwareTier.CONSTRAINED && !suspended && !reducedMotion
        val expressiveRequested = motionProfile == MotionProfile.EXPRESSIVE
        val expressiveMotionEnabled = expressiveRequested && effectiveDecorativeAnimations
        return UiEffectsState(
            crtEffectsEnabled = effectiveCrt,
            glassEffectsEnabled = effectiveGlass,
            decorativeAnimationsEnabled = effectiveDecorativeAnimations,
            powerOrThermalSuspended = suspended,
            crtPausedByPowerPolicy = desiredCrt && suspended,
            glassPausedByPowerPolicy = desiredGlass && suspended,
            expressiveMotionEnabled = expressiveMotionEnabled,
            expressiveMotionDowngraded = expressiveRequested && !expressiveMotionEnabled,
            hardwareTier = hardwareTier,
            crtPausedByReducedMotion = desiredCrt && !suspended && reducedMotion,
        )
    }

    /** Convenience overload reading live power and thermal state from [DevicePowerState]. */
    fun resolve(
        crtPreference: Boolean?,
        glassPreference: Boolean?,
        hardwareTier: DeviceHardwareTier = DeviceHardwareTier.STANDARD,
        powerState: DevicePowerState,
        reducedMotion: Boolean = false,
        motionProfile: MotionProfile = MotionProfile.STANDARD,
    ): UiEffectsState = resolve(
        crtPreference = crtPreference,
        glassPreference = glassPreference,
        hardwareTier = hardwareTier,
        appBatterySaver = powerState.appBatterySaver,
        osPowerSaveMode = powerState.osPowerSaveMode,
        thermalThrottling = powerState.isThermalProtectionActive,
        reducedMotion = reducedMotion,
        motionProfile = motionProfile,
        gameModeBattery = powerState.isGameModeBattery,
    )
}
