package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.viewer.world.WorldRenderOptimization.ColorGradingBuildKey
import app.linkpoint.viewer.world.WorldRenderOptimization.ColorGradingOutputProfile

internal fun WorldRenderOptimization.buildColorGradingKeyImpl(
    grade: ResolvedCinematicGrade,
    lutQuality: ColorGradingLutQuality,
    wideColorGamutEnabled: Boolean,
): ColorGradingBuildKey = ColorGradingBuildKey(
    toneMapper = grade.toneMapper,
    exposureEv = grade.exposureEv,
    contrast = grade.contrast,
    saturation = grade.saturation,
    temperature = grade.temperature,
    tint = grade.tint,
    shadowsBalance = grade.shadowsBalance,
    midtonesBalance = grade.midtonesBalance,
    highlightsBalance = grade.highlightsBalance,
    lutQuality = lutQuality,
    wideColorGamutEnabled = wideColorGamutEnabled,
)

internal fun WorldRenderOptimization.resolveInteractiveColorGradingLutQualityImpl(
    requestedLutQuality: ColorGradingLutQuality,
    hasAppliedColorGrading: Boolean,
    nowNanos: Long,
    lastGradingInputChangeNanos: Long?,
    settleWindowNanos: Long = COLOR_GRADING_ULTRA_SETTLE_WINDOW_NANOS,
): ColorGradingLutQuality {
    if (requestedLutQuality != ColorGradingLutQuality.ULTRA) {
        return requestedLutQuality
    }
    if (!hasAppliedColorGrading || lastGradingInputChangeNanos == null) {
        return ColorGradingLutQuality.ULTRA
    }
    val elapsedNanos = nowNanos - lastGradingInputChangeNanos
    return if (elapsedNanos < 0L || elapsedNanos >= settleWindowNanos) {
        ColorGradingLutQuality.ULTRA
    } else {
        ColorGradingLutQuality.HIGH
    }
}

internal fun WorldRenderOptimization.resolveColorGradingOutputProfileImpl(
    phototoolsGradingActive: Boolean,
    displayWideColorGamut: Boolean,
    batterySaverEnabled: Boolean = false,
    osPowerSaveMode: Boolean = false,
    thermalThrottling: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): ColorGradingOutputProfile {
    val throttled =
        deviceTier == DeviceTier.CONSTRAINED ||
            batterySaverEnabled ||
            osPowerSaveMode ||
            thermalThrottling ||
            thermalTier != ThermalHeadroomTier.NORMAL
    if (throttled) {
        return ColorGradingOutputProfile(
            lutQuality = ColorGradingLutQuality.MEDIUM,
            outputColorSpace = DisplayOutputColorSpace.SRGB,
            wideColorGamutEnabled = false,
            temporalDitheringEnabled = false,
        )
    }
    val lutQuality = if (phototoolsGradingActive) {
        ColorGradingLutQuality.ULTRA
    } else {
        ColorGradingLutQuality.HIGH
    }
    return ColorGradingOutputProfile(
        lutQuality = lutQuality,
        outputColorSpace = DisplayOutputColorSpace.SRGB,
        wideColorGamutEnabled = false,
        temporalDitheringEnabled = true,
    )
}

internal fun WorldRenderOptimization.shouldMarkQualityPostDirtyAfterGlowSyncImpl(
    previousColorGradingProfile: ColorGradingOutputProfile?,
    nextColorGradingProfile: ColorGradingOutputProfile,
    previousBloomEnabled: Boolean,
    nextBloomEnabled: Boolean,
    previousViewDithering: FilamentDithering?,
    nextViewDithering: FilamentDithering,
    previousQualityRequiresPost: Boolean,
    nextQualityRequiresPost: Boolean,
): Boolean = previousColorGradingProfile != nextColorGradingProfile ||
    previousBloomEnabled != nextBloomEnabled ||
    previousViewDithering != nextViewDithering ||
    previousQualityRequiresPost != nextQualityRequiresPost
