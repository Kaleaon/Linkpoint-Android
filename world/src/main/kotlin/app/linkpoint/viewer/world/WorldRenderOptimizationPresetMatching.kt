package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy

internal fun resolveCloudShadingTierImpl(
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    gpuOverloaded: Boolean,
    postProcessingSupported: Boolean,
    volumetricCloudsRequested: Boolean,
): CloudShadingTier {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = batterySaverEnabled ||
        gpuOverloaded ||
        thermalThrottling ||
        deviceTier == DeviceTier.CONSTRAINED ||
        !tierPolicy.allowHeavyPostAndAa ||
        !postProcessingSupported
    return if (!throttled && volumetricCloudsRequested) {
        CloudShadingTier.VOLUMETRIC_CIRRUS
    } else {
        CloudShadingTier.LEGACY_SINGLE_TAP
    }
}
