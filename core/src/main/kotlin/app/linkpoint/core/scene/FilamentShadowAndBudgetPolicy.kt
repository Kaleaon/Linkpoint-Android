package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier

internal fun resolveSunCascadeCountImpl(
    shadowDetail: Int,
    gpuOverloaded: Boolean,
    batterySaver: Boolean,
    cascadeReduction: Int,
    deviceTier: DeviceTier,
): Int {
    if (shadowDetail <= 0 || batterySaver || gpuOverloaded) return 0
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    if (tierPolicy.maxSunShadowCascades <= 0) return 0
    val safeReduction = cascadeReduction.coerceAtLeast(0)
    if (safeReduction >= 2) return 0
    if (deviceTier == DeviceTier.CONSTRAINED && safeReduction >= 1 && shadowDetail <= 1) return 0
    val baseCascades = when (shadowDetail) {
        1 -> 2
        2 -> 3
        else -> 4
    }
    val resolved = if (safeReduction > 0) {
        (baseCascades - safeReduction).coerceAtLeast(1)
    } else {
        baseCascades
    }
    return resolved.coerceAtMost(tierPolicy.maxSunShadowCascades)
}

internal fun resolveShadowMapMaxSizeImpl(
    shadowDetail: Int,
    gpuOverloaded: Boolean,
    batterySaver: Boolean,
    deviceTier: DeviceTier,
): Int {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val base = when {
        gpuOverloaded || batterySaver -> 1024
        shadowDetail <= 1 -> 1024
        else -> 2048
    }
    return base.coerceAtMost(tierPolicy.maxShadowMapSize)
}

internal fun shouldUseLitWaterShadowsImpl(
    sunShadowsActive: Boolean,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean = sunShadowsActive &&
    !batterySaver &&
    powerPolicy.allowLitWaterShadows &&
    deviceTier != DeviceTier.CONSTRAINED

internal fun shouldUseLitWaterShadowsFromDetailImpl(
    shadowDetail: Int,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    cascadeReduction: Int,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean {
    val cascades = resolveSunCascadeCountImpl(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
    )
    val sunShadowsActive = sunShadowsEnabled(shadowDetail) && cascades > 0
    val effectivePowerPolicy = powerPolicy.copy(
        batterySaverEnabled = powerPolicy.batterySaverEnabled || batterySaver,
        gpuOverloaded = powerPolicy.gpuOverloaded || gpuOverloaded || cascadeReduction > 0,
    )
    return shouldUseLitWaterShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = effectivePowerPolicy,
    )
}

internal fun shouldUseLocalProbeShadowsImpl(
    sunShadowsActive: Boolean,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean = sunShadowsActive &&
    !batterySaver &&
    powerPolicy.allowLocalProbeShadows &&
    RenderTierPolicy.forTier(deviceTier).allowLocalProbeCapture &&
    deviceTier != DeviceTier.CONSTRAINED

internal fun shouldUseLocalProbeShadowsFromDetailImpl(
    shadowDetail: Int,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    cascadeReduction: Int,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean {
    val cascades = resolveSunCascadeCountImpl(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
    )
    val sunShadowsActive = sunShadowsEnabled(shadowDetail) && cascades > 0
    val effectivePowerPolicy = powerPolicy.copy(
        batterySaverEnabled = powerPolicy.batterySaverEnabled || batterySaver,
        gpuOverloaded = powerPolicy.gpuOverloaded || gpuOverloaded || cascadeReduction > 0,
    )
    return shouldUseLocalProbeShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = effectivePowerPolicy,
    )
}

internal fun shouldUsePlanarMirrorShadowsImpl(
    sunShadowsActive: Boolean,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean = sunShadowsActive &&
    !batterySaver &&
    powerPolicy.allowPlanarMirrorShadows &&
    RenderTierPolicy.forTier(deviceTier).allowPlanarMirrors &&
    deviceTier != DeviceTier.CONSTRAINED

internal fun shouldUsePlanarMirrorShadowsFromDetailImpl(
    shadowDetail: Int,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    cascadeReduction: Int,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean {
    val cascades = resolveSunCascadeCountImpl(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
    )
    val sunShadowsActive = sunShadowsEnabled(shadowDetail) && cascades > 0
    val effectivePowerPolicy = powerPolicy.copy(
        batterySaverEnabled = powerPolicy.batterySaverEnabled || batterySaver,
        gpuOverloaded = powerPolicy.gpuOverloaded || gpuOverloaded || cascadeReduction > 0,
    )
    return shouldUsePlanarMirrorShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = effectivePowerPolicy,
    )
}

internal fun shouldUseWaterPlanarReflectionShadowsImpl(
    sunShadowsActive: Boolean,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean = sunShadowsActive &&
    !batterySaver &&
    powerPolicy.allowWaterPlanarReflectionShadows &&
    RenderTierPolicy.forTier(deviceTier).allowWaterPlanarReflection &&
    deviceTier != DeviceTier.CONSTRAINED

internal fun shouldUseWaterPlanarReflectionShadowsFromDetailImpl(
    shadowDetail: Int,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    cascadeReduction: Int,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean {
    val cascades = resolveSunCascadeCountImpl(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = cascadeReduction,
        deviceTier = deviceTier,
    )
    val sunShadowsActive = sunShadowsEnabled(shadowDetail) && cascades > 0
    val effectivePowerPolicy = powerPolicy.copy(
        batterySaverEnabled = powerPolicy.batterySaverEnabled || batterySaver,
        gpuOverloaded = powerPolicy.gpuOverloaded || gpuOverloaded || cascadeReduction > 0,
    )
    return shouldUseWaterPlanarReflectionShadowsImpl(
        sunShadowsActive = sunShadowsActive,
        deviceTier = deviceTier,
        batterySaver = batterySaver,
        powerPolicy = effectivePowerPolicy,
    )
}

internal fun selectCascadeSplitPositionsImpl(fullFourCascadeSplits: FloatArray, cascades: Int): FloatArray {
    val c = cascades.coerceIn(1, 4)
    val raw0 = fullFourCascadeSplits.getOrNull(0)?.takeIf { it.isFinite() } ?: 0.08f
    val raw1 = fullFourCascadeSplits.getOrNull(1)?.takeIf { it.isFinite() } ?: 0.25f
    val raw2 = fullFourCascadeSplits.getOrNull(2)?.takeIf { it.isFinite() } ?: 0.55f
    val s0 = raw0.coerceIn(0.01f, 0.90f)
    val s1 = raw1.coerceIn(s0 + 0.01f, 0.94f)
    val s2 = raw2.coerceIn(s1 + 0.01f, 0.97f)
    return when (c) {
        2 -> {
            val pad1 = s2.coerceIn(s1 + 0.01f, 0.98f)
            val pad2 = ((pad1 + 1f) * 0.5f).coerceIn(pad1 + 0.005f, 0.995f)
            floatArrayOf(s1, pad1, pad2)
        }

        3 -> {
            val pad2 = ((s2 + 1f) * 0.5f).coerceIn(s2 + 0.005f, 0.995f)
            floatArrayOf(s0, s2, pad2)
        }

        else -> floatArrayOf(s0, s1, s2)
    }
}

internal fun shouldRunSceneSyncImpl(
    nowMs: Long,
    lastSyncMs: Long,
    sceneVersionChanged: Boolean,
    forceSync: Boolean,
    gpuOverloaded: Boolean,
    batterySaver: Boolean,
): Boolean {
    if (forceSync || lastSyncMs <= 0L) return true
    val elapsedMs = (nowMs - lastSyncMs).coerceAtLeast(0L)
    if (sceneVersionChanged) {
        val minInterval = if (gpuOverloaded || batterySaver) {
            FilamentRenderPolicy.OVERLOADED_SCENE_SYNC_INTERVAL_MS
        } else {
            FilamentRenderPolicy.MIN_SCENE_SYNC_INTERVAL_MS
        }
        return elapsedMs >= minInterval
    }
    val periodicInterval = if (gpuOverloaded || batterySaver) {
        FilamentRenderPolicy.PERIODIC_SCENE_SYNC_INTERVAL_MS * 2L
    } else {
        FilamentRenderPolicy.PERIODIC_SCENE_SYNC_INTERVAL_MS
    }
    return elapsedMs >= periodicInterval
}

internal fun shouldRenderParticleBatchImpl(hasRequestedTexture: Boolean, textureResident: Boolean): Boolean = !hasRequestedTexture || textureResident

internal fun sanitizeParticleScaleImpl(rawSize: Float): Float {
    if (!rawSize.isFinite() || rawSize <= 0f) return FilamentRenderPolicy.MIN_PARTICLE_SIZE_METERS
    return rawSize.coerceIn(
        FilamentRenderPolicy.MIN_PARTICLE_SIZE_METERS,
        FilamentRenderPolicy.MAX_PARTICLE_SIZE_METERS,
    )
}

internal fun particleNearCameraAlphaFactorImpl(distanceMeters: Float): Float {
    if (!distanceMeters.isFinite() || distanceMeters <= FilamentRenderPolicy.PARTICLE_NEAR_FADE_START_METERS) return 0f
    if (distanceMeters >= FilamentRenderPolicy.PARTICLE_NEAR_FADE_END_METERS) return 1f
    val t = (distanceMeters - FilamentRenderPolicy.PARTICLE_NEAR_FADE_START_METERS) /
        (FilamentRenderPolicy.PARTICLE_NEAR_FADE_END_METERS - FilamentRenderPolicy.PARTICLE_NEAR_FADE_START_METERS)
    return t * t * (3f - 2f * t)
}

internal fun resolveOffscreenPassBudgetCapImpl(
    deviceTier: DeviceTier,
    budgetTier: OffscreenPassBudgetTier,
    powerPolicy: FilamentPowerLoadPolicy,
    moderateLoad: Boolean,
    gpuBackpressure: Boolean,
): Int {
    if (budgetTier == OffscreenPassBudgetTier.CONSERVE || powerPolicy.isConstrained || gpuBackpressure) {
        return FilamentRenderPolicy.OFFSCREEN_PASS_BUDGET_CONSERVE_UNITS
    }
    if (budgetTier == OffscreenPassBudgetTier.BALANCED || moderateLoad || deviceTier == DeviceTier.CONSTRAINED || powerPolicy.thermalPreThrottle) {
        return FilamentRenderPolicy.OFFSCREEN_PASS_BUDGET_BALANCED_UNITS
    }
    return FilamentRenderPolicy.OFFSCREEN_PASS_BUDGET_FULL_UNITS
}

internal fun resolveSunShadowPassCostImpl(cascadeCount: Int): Int = if (cascadeCount >= 2) {
    FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST
} else {
    FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST
}

internal fun resolveProjectorShadowPassCostImpl(activeSlotCount: Int): Int = if (activeSlotCount >= 2) {
    FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST
} else {
    FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST
}

internal fun resolveLocalProbePassCostImpl(isPrefiltering: Boolean): Int = if (isPrefiltering) {
    FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST
} else {
    FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST
}

internal fun defaultOffscreenPassStarvationCeilingImpl(pass: OffscreenPassKind): Int = when (pass) {
    OffscreenPassKind.SUN_SHADOW,
    OffscreenPassKind.WATER_REFRACTION,
    OffscreenPassKind.PLANAR_MIRROR,
    OffscreenPassKind.WATER_PLANAR_REFLECTION,
    OffscreenPassKind.SCENE_DEPTH,
    -> FilamentRenderPolicy.OFFSCREEN_CAMERA_PASS_STARVATION_CEILING_FRAMES

    OffscreenPassKind.PROJECTOR_SHADOW,
    OffscreenPassKind.PROJECTOR_GOBO_ATLAS,
    -> FilamentRenderPolicy.OFFSCREEN_PROJECTOR_SHADOW_STARVATION_CEILING_FRAMES

    OffscreenPassKind.LOCAL_PROBE,
    OffscreenPassKind.SKY_GGX_PREFILTER,
    OffscreenPassKind.GOD_RAYS,
    -> FilamentRenderPolicy.OFFSCREEN_BACKGROUND_PASS_STARVATION_CEILING_FRAMES
}
