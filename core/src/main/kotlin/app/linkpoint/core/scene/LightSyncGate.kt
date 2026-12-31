package app.linkpoint.core.scene

/**
 * Pure-Kotlin dirty-input gate for Filament punctual-light synchronization.
 *
 * Skips redundant light rescans, sorting, and fade ticks on stationary frames once all inputs
 * (light-relevant scene version via [SceneStore.lightVersion], camera pose/target, resolved light
 * budget, shadow/battery/GPU overload state) are unchanged and all tracked light fades have
 * settled, while still retrying pending projector textures on throttled scene-sync ticks.
 */
class LightSyncGate {
    private var synced = false
    private var lastSceneVersion = Long.MIN_VALUE
    private var lastDynamicLightRevision = Long.MIN_VALUE
    private var lastCamX = Float.NaN
    private var lastCamY = Float.NaN
    private var lastCamZ = Float.NaN
    private var lastTargetX = Float.NaN
    private var lastTargetY = Float.NaN
    private var lastTargetZ = Float.NaN
    private var lastMaxLocalLights = -1
    private var lastMaxLightRangeMeters = Float.NaN
    private var lastAllowProjectorPrefetch = false
    private var lastEffectiveSpotShadowDetail = -1
    private var lastSpotShadowMapSize = -1
    private var lastMaxPointShadows = -1
    private var lastPointShadowMapSize = -1
    private var lastEffectiveBatterySaver = false
    private var lastGpuOverloaded = false
    private var lastThermalThrottling = false
    private var lastFovYDegrees = Float.NaN
    private var lastAspect = Float.NaN
    private var lastStereoPreviewActive = false
    private var lastCubemapCaptureActive = false
    private var lastRenderAttachedLights = true

    /** True when the last sync observed at least one textured spotlight awaiting texture decode. */
    var hasPendingProjectorTextures: Boolean = false
        private set

    /**
     * Returns true when a full light sync pass must execute for the current frame.
     */
    fun shouldSync(
        sceneVersion: Long,
        camX: Float,
        camY: Float,
        camZ: Float,
        targetX: Float,
        targetY: Float,
        targetZ: Float,
        maxLocalLights: Int,
        maxLightRangeMeters: Float,
        allowProjectorPrefetch: Boolean,
        effectiveSpotShadowDetail: Int,
        effectiveBatterySaver: Boolean,
        gpuOverloaded: Boolean,
        hasActiveFades: Boolean,
        allowPendingProjectorRetry: Boolean,
        spotShadowMapSize: Int = SPOT_SHADOW_MAP_SIZE_DEFAULT,
        maxPointShadows: Int = 0,
        pointShadowMapSize: Int = POINT_SHADOW_MAP_SIZE_MIN,
        thermalThrottling: Boolean = false,
        dynamicLightRevision: Long = 0L,
        fovYDegrees: Float = 60f,
        aspect: Float = 1f,
        stereoPreviewActive: Boolean = false,
        cubemapCaptureActive: Boolean = false,
        renderAttachedLights: Boolean = true,
    ): Boolean {
        if (!synced || hasActiveFades) return true
        if (hasPendingProjectorTextures && allowPendingProjectorRetry) return true
        return sceneVersion != lastSceneVersion ||
            dynamicLightRevision != lastDynamicLightRevision ||
            camX != lastCamX ||
            camY != lastCamY ||
            camZ != lastCamZ ||
            targetX != lastTargetX ||
            targetY != lastTargetY ||
            targetZ != lastTargetZ ||
            maxLocalLights != lastMaxLocalLights ||
            maxLightRangeMeters != lastMaxLightRangeMeters ||
            allowProjectorPrefetch != lastAllowProjectorPrefetch ||
            effectiveSpotShadowDetail != lastEffectiveSpotShadowDetail ||
            spotShadowMapSize != lastSpotShadowMapSize ||
            maxPointShadows != lastMaxPointShadows ||
            pointShadowMapSize != lastPointShadowMapSize ||
            effectiveBatterySaver != lastEffectiveBatterySaver ||
            gpuOverloaded != lastGpuOverloaded ||
            thermalThrottling != lastThermalThrottling ||
            fovYDegrees != lastFovYDegrees ||
            aspect != lastAspect ||
            stereoPreviewActive != lastStereoPreviewActive ||
            cubemapCaptureActive != lastCubemapCaptureActive ||
            renderAttachedLights != lastRenderAttachedLights
    }

    /** Records the inputs from a completed light sync pass. */
    fun recordSynced(
        sceneVersion: Long,
        camX: Float,
        camY: Float,
        camZ: Float,
        targetX: Float,
        targetY: Float,
        targetZ: Float,
        maxLocalLights: Int,
        maxLightRangeMeters: Float,
        allowProjectorPrefetch: Boolean,
        effectiveSpotShadowDetail: Int,
        effectiveBatterySaver: Boolean,
        gpuOverloaded: Boolean,
        hasPendingProjectorTextures: Boolean,
        spotShadowMapSize: Int = SPOT_SHADOW_MAP_SIZE_DEFAULT,
        maxPointShadows: Int = 0,
        pointShadowMapSize: Int = POINT_SHADOW_MAP_SIZE_MIN,
        thermalThrottling: Boolean = false,
        dynamicLightRevision: Long = 0L,
        fovYDegrees: Float = 60f,
        aspect: Float = 1f,
        stereoPreviewActive: Boolean = false,
        cubemapCaptureActive: Boolean = false,
        renderAttachedLights: Boolean = true,
    ) {
        synced = true
        lastSceneVersion = sceneVersion
        lastDynamicLightRevision = dynamicLightRevision
        lastCamX = camX
        lastCamY = camY
        lastCamZ = camZ
        lastTargetX = targetX
        lastTargetY = targetY
        lastTargetZ = targetZ
        lastMaxLocalLights = maxLocalLights
        lastMaxLightRangeMeters = maxLightRangeMeters
        lastAllowProjectorPrefetch = allowProjectorPrefetch
        lastEffectiveSpotShadowDetail = effectiveSpotShadowDetail
        lastSpotShadowMapSize = spotShadowMapSize
        lastMaxPointShadows = maxPointShadows
        lastPointShadowMapSize = pointShadowMapSize
        lastEffectiveBatterySaver = effectiveBatterySaver
        lastGpuOverloaded = gpuOverloaded
        lastThermalThrottling = thermalThrottling
        lastFovYDegrees = fovYDegrees
        lastAspect = aspect
        lastStereoPreviewActive = stereoPreviewActive
        lastCubemapCaptureActive = cubemapCaptureActive
        lastRenderAttachedLights = renderAttachedLights
        this.hasPendingProjectorTextures = hasPendingProjectorTextures
    }

    /** Forces the next [shouldSync] call to return true (e.g., on region change or cache reset). */
    fun invalidate() {
        synced = false
        hasPendingProjectorTextures = false
    }
}
