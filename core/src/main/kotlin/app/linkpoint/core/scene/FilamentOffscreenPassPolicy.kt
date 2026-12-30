package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier
import kotlin.math.abs
import kotlin.math.sqrt

internal fun shouldRunRefractionPassImpl(
    showWater: Boolean,
    isolatedObject: Boolean,
    isUnderwater: Boolean,
    hasWaterPrims: Boolean,
    cameraZ: Float,
    regionWaterHeight: Float,
    cameraForwardZ: Float,
    shadowDetail: Int,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    if (!tierPolicy.allowWaterRefraction) return false
    if (!showWater || isolatedObject) return false
    if (batterySaver || gpuOverloaded || !powerPolicy.allowWaterRefraction || shadowDetail <= 0) return false
    if (!hasWaterPrims) {
        val deltaZ = if (isUnderwater) regionWaterHeight - cameraZ else cameraZ - regionWaterHeight
        if (deltaZ > FilamentRenderPolicy.REFRACTION_MAX_ALTITUDE_METERS) return false
        if (isUnderwater && cameraForwardZ < -0.55f) return false
        if (!isUnderwater && deltaZ > FilamentRenderPolicy.REFRACTION_LOOK_UP_ALTITUDE_METERS && cameraForwardZ > 0.15f) return false
    }
    return true
}

internal fun shouldReleaseRefractionTargetImpl(
    shadowDetail: Int,
    powerPolicy: FilamentPowerLoadPolicy,
    deviceTier: DeviceTier,
): Boolean = shadowDetail <= 0 ||
    !RenderTierPolicy.forTier(deviceTier).allowWaterRefraction ||
    !powerPolicy.allowWaterRefraction

internal fun shouldAllowStereoPreviewImpl(
    stereoPreviewEnabled: Boolean,
    viewportWidth: Int,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    thermalThrottling: Boolean,
    conserveMode: Boolean,
): Boolean {
    if (!stereoPreviewEnabled || viewportWidth < 2) return false
    if (!RenderTierPolicy.forTier(deviceTier).allowStereoPreview) return false
    if (batterySaver || thermalThrottling || conserveMode) return false
    return true
}

internal fun shouldRedrawRefractionPassImpl(
    hasValidTarget: Boolean,
    wasActivePreviousFrame: Boolean,
    framesSinceLastRedraw: Int,
    previousPose: CameraPose?,
    currentPose: CameraPose,
    moderateLoad: Boolean,
    waterVisibilityChanged: Boolean,
): Boolean {
    if (!hasValidTarget || !wasActivePreviousFrame || previousPose == null || waterVisibilityChanged) {
        return true
    }
    if (previousPose.fovYDegrees != currentPose.fovYDegrees ||
        cameraUpDirectionDelta(previousPose, currentPose) >= FilamentRenderPolicy.REFRACTION_CAMERA_DIR_EPSILON
    ) {
        return true
    }
    val dx = currentPose.eye.x - previousPose.eye.x
    val dy = currentPose.eye.y - previousPose.eye.y
    val dz = currentPose.eye.z - previousPose.eye.z
    val posDeltaSq = dx * dx + dy * dy + dz * dz
    val prevFwd = (previousPose.center - previousPose.eye).normalized()
    val currFwd = (currentPose.center - currentPose.eye).normalized()
    val dirDelta = 1f - prevFwd.dot(currFwd).coerceIn(-1f, 1f)

    if (posDeltaSq >= FilamentRenderPolicy.REFRACTION_CAMERA_SNAP_METERS * FilamentRenderPolicy.REFRACTION_CAMERA_SNAP_METERS ||
        dirDelta >= FilamentRenderPolicy.REFRACTION_CAMERA_SNAP_DIR_DELTA
    ) {
        return true
    }

    val cameraMoved =
        posDeltaSq >= FilamentRenderPolicy.REFRACTION_CAMERA_POS_EPSILON_METERS * FilamentRenderPolicy.REFRACTION_CAMERA_POS_EPSILON_METERS ||
            dirDelta >= FilamentRenderPolicy.REFRACTION_CAMERA_DIR_EPSILON

    if (!cameraMoved) {
        return framesSinceLastRedraw >= FilamentRenderPolicy.REFRACTION_MAX_STALE_FRAMES
    }

    val cadence = if (moderateLoad) {
        FilamentRenderPolicy.REFRACTION_MODERATE_LOAD_CADENCE_FRAMES
    } else {
        FilamentRenderPolicy.REFRACTION_STEADY_CADENCE_FRAMES
    }
    return framesSinceLastRedraw >= cadence
}

internal fun shouldRedrawSceneDepthPassImpl(
    hasValidTarget: Boolean,
    wasActivePreviousFrame: Boolean,
    framesSinceLastRedraw: Int,
    previousPose: CameraPose?,
    currentPose: CameraPose,
    moderateLoad: Boolean,
): Boolean {
    if (!hasValidTarget || !wasActivePreviousFrame || previousPose == null) {
        return true
    }
    // A projection or roll change changes screen-space depth even when eye/forward are stationary.
    if (previousPose.fovYDegrees != currentPose.fovYDegrees ||
        cameraUpDirectionDelta(previousPose, currentPose) >= FilamentRenderPolicy.SCENE_DEPTH_CAMERA_DIR_EPSILON
    ) {
        return true
    }
    val dx = currentPose.eye.x - previousPose.eye.x
    val dy = currentPose.eye.y - previousPose.eye.y
    val dz = currentPose.eye.z - previousPose.eye.z
    val posDeltaSq = dx * dx + dy * dy + dz * dz

    val prevFx = previousPose.center.x - previousPose.eye.x
    val prevFy = previousPose.center.y - previousPose.eye.y
    val prevFz = previousPose.center.z - previousPose.eye.z
    val prevLenSq = prevFx * prevFx + prevFy * prevFy + prevFz * prevFz
    val currFx = currentPose.center.x - currentPose.eye.x
    val currFy = currentPose.center.y - currentPose.eye.y
    val currFz = currentPose.center.z - currentPose.eye.z
    val currLenSq = currFx * currFx + currFy * currFy + currFz * currFz
    val dirDot = if (prevLenSq > 0f && currLenSq > 0f) {
        val invPrevLen = 1f / sqrt(prevLenSq)
        val invCurrLen = 1f / sqrt(currLenSq)
        ((prevFx * currFx + prevFy * currFy + prevFz * currFz) * invPrevLen * invCurrLen)
            .coerceIn(-1f, 1f)
    } else {
        0f
    }
    val dirDelta = 1f - dirDot

    if (posDeltaSq >= FilamentRenderPolicy.SCENE_DEPTH_CAMERA_SNAP_METERS * FilamentRenderPolicy.SCENE_DEPTH_CAMERA_SNAP_METERS ||
        dirDelta >= FilamentRenderPolicy.SCENE_DEPTH_CAMERA_SNAP_DIR_DELTA
    ) {
        return true
    }

    val cameraMoved =
        posDeltaSq >= FilamentRenderPolicy.SCENE_DEPTH_CAMERA_POS_EPSILON_METERS * FilamentRenderPolicy.SCENE_DEPTH_CAMERA_POS_EPSILON_METERS ||
            dirDelta >= FilamentRenderPolicy.SCENE_DEPTH_CAMERA_DIR_EPSILON

    if (!cameraMoved) {
        return framesSinceLastRedraw >= FilamentRenderPolicy.SCENE_DEPTH_MAX_STALE_FRAMES
    }

    val cadence = if (moderateLoad) {
        FilamentRenderPolicy.SCENE_DEPTH_MODERATE_LOAD_CADENCE_FRAMES
    } else {
        FilamentRenderPolicy.SCENE_DEPTH_STEADY_CADENCE_FRAMES
    }
    return framesSinceLastRedraw >= cadence
}

internal fun isParticleDepthPoseCompatibleImpl(
    previousPose: CameraPose?,
    currentPose: CameraPose,
): Boolean = !shouldRedrawSceneDepthPassImpl(
    hasValidTarget = true,
    wasActivePreviousFrame = true,
    framesSinceLastRedraw = 0,
    previousPose = previousPose,
    currentPose = currentPose,
    moderateLoad = false,
)

private fun cameraUpDirectionDelta(previousPose: CameraPose, currentPose: CameraPose): Float {
    val a = previousPose.up
    val b = currentPose.up
    val aLenSq = a.x * a.x + a.y * a.y + a.z * a.z
    val bLenSq = b.x * b.x + b.y * b.y + b.z * b.z
    if (!aLenSq.isFinite() || !bLenSq.isFinite() || aLenSq <= 0f || bLenSq <= 0f) return 1f
    val denom = sqrt(aLenSq) * sqrt(bLenSq)
    if (!denom.isFinite() || denom <= 0f) return 1f
    val dot = (a.x * b.x + a.y * b.y + a.z * b.z) / denom
    if (!dot.isFinite()) return 1f
    return 1f - dot.coerceIn(-1f, 1f)
}

internal fun hasProjectorShadowPoseChangedImpl(previous: SpotProjector, current: SpotProjector): Boolean {
    if (previous.localId != current.localId) return true
    val dx = current.origin.x - previous.origin.x
    val dy = current.origin.y - previous.origin.y
    val dz = current.origin.z - previous.origin.z
    val posDeltaSq = dx * dx + dy * dy + dz * dz
    if (posDeltaSq >= FilamentRenderPolicy.PROJECTOR_SHADOW_POS_EPSILON_METERS * FilamentRenderPolicy.PROJECTOR_SHADOW_POS_EPSILON_METERS) {
        return true
    }
    val axisDelta = 1f - previous.axis.normalized().dot(current.axis.normalized()).coerceIn(-1f, 1f)
    if (axisDelta >= FilamentRenderPolicy.PROJECTOR_SHADOW_DIR_EPSILON) return true
    val upDelta = 1f - previous.up.normalized().dot(current.up.normalized()).coerceIn(-1f, 1f)
    if (upDelta >= FilamentRenderPolicy.PROJECTOR_SHADOW_DIR_EPSILON) return true
    return abs(previous.tanHalfFov - current.tanHalfFov) >= FilamentRenderPolicy.PROJECTOR_SHADOW_FRUSTUM_EPSILON ||
        abs(previous.aspect - current.aspect) >= FilamentRenderPolicy.PROJECTOR_SHADOW_FRUSTUM_EPSILON ||
        abs(previous.near - current.near) >= FilamentRenderPolicy.PROJECTOR_SHADOW_FRUSTUM_EPSILON ||
        abs(previous.far - current.far) >= FilamentRenderPolicy.PROJECTOR_SHADOW_FRUSTUM_EPSILON
}

internal fun shouldRedrawProjectorShadowPassSingleImpl(
    hasValidTarget: Boolean,
    wasActivePreviousFrame: Boolean,
    framesSinceLastRedraw: Int,
    previousProjector: SpotProjector?,
    currentProjector: SpotProjector,
    structuralVersionChanged: Boolean,
    hasSceneMotion: Boolean,
    avatarMoved: Boolean,
    moderateLoad: Boolean,
    maxStaleFrames: Int,
): Boolean {
    if (!hasValidTarget || !wasActivePreviousFrame || previousProjector == null) {
        return true
    }
    if (structuralVersionChanged || hasProjectorShadowPoseChangedImpl(previousProjector, currentProjector)) {
        return true
    }
    if (hasSceneMotion || avatarMoved) {
        val cadence = if (moderateLoad) {
            FilamentRenderPolicy.PROJECTOR_SHADOW_MODERATE_LOAD_CADENCE_FRAMES
        } else {
            FilamentRenderPolicy.PROJECTOR_SHADOW_MOTION_CADENCE_FRAMES
        }
        return framesSinceLastRedraw >= minOf(cadence, maxStaleFrames)
    }
    return framesSinceLastRedraw >= maxStaleFrames
}

internal fun shouldRedrawProjectorShadowPassMultiImpl(
    hasValidTarget: Boolean,
    wasActivePreviousFrame: Boolean,
    framesSinceLastRedraw: Int,
    previousProjectors: List<SpotProjector>,
    currentProjectors: List<SpotProjector>,
    structuralVersionChanged: Boolean,
    hasSceneMotion: Boolean,
    avatarMoved: Boolean,
    moderateLoad: Boolean,
    maxStaleFrames: Int,
): Boolean {
    if (currentProjectors.isEmpty()) return false
    if (!hasValidTarget || !wasActivePreviousFrame || previousProjectors.size != currentProjectors.size) {
        return true
    }
    if (structuralVersionChanged) return true
    for (i in currentProjectors.indices) {
        if (hasProjectorShadowPoseChangedImpl(previousProjectors[i], currentProjectors[i])) {
            return true
        }
    }
    if (hasSceneMotion || avatarMoved) {
        val cadence = if (moderateLoad) {
            FilamentRenderPolicy.PROJECTOR_SHADOW_MODERATE_LOAD_CADENCE_FRAMES
        } else {
            FilamentRenderPolicy.PROJECTOR_SHADOW_MOTION_CADENCE_FRAMES
        }
        return framesSinceLastRedraw >= minOf(cadence, maxStaleFrames)
    }
    return framesSinceLastRedraw >= maxStaleFrames
}

internal fun localProbeDynamicFaceCadenceFramesImpl(moderateLoad: Boolean): Int = if (moderateLoad) {
    FilamentRenderPolicy.LOCAL_PROBE_DYNAMIC_FACE_CADENCE_MODERATE_FRAMES
} else {
    FilamentRenderPolicy.LOCAL_PROBE_DYNAMIC_FACE_CADENCE_NORMAL_FRAMES
}

internal fun resolveLocalProbeResolutionImpl(
    deviceTier: DeviceTier,
    effectsBudgetTier: EffectsQualityTier,
    powerPolicy: FilamentPowerLoadPolicy,
    moderateLoad: Boolean,
): FilamentRenderPolicy.LocalProbeResolutionSpec {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    if (
        !tierPolicy.allowLocalProbeCapture ||
        powerPolicy.isConstrained ||
        moderateLoad ||
        effectsBudgetTier == EffectsQualityTier.LOW
    ) {
        return FilamentRenderPolicy.LocalProbeResolutionSpec(
            FilamentRenderPolicy.LOCAL_PROBE_SIZE_LOW,
            FilamentRenderPolicy.LOCAL_PROBE_LEVELS_LOW,
        )
    }
    val maxSize = tierPolicy.maxLocalProbeCubemapSize
    if (
        deviceTier == DeviceTier.HIGH_END &&
        effectsBudgetTier >= EffectsQualityTier.HIGH &&
        maxSize >= FilamentRenderPolicy.LOCAL_PROBE_SIZE_HIGH
    ) {
        return FilamentRenderPolicy.LocalProbeResolutionSpec(
            FilamentRenderPolicy.LOCAL_PROBE_SIZE_HIGH,
            FilamentRenderPolicy.LOCAL_PROBE_LEVELS_HIGH,
        )
    }
    if (maxSize >= FilamentRenderPolicy.LOCAL_PROBE_SIZE_STANDARD) {
        return FilamentRenderPolicy.LocalProbeResolutionSpec(
            FilamentRenderPolicy.LOCAL_PROBE_SIZE_STANDARD,
            FilamentRenderPolicy.LOCAL_PROBE_LEVELS_STANDARD,
        )
    }
    return FilamentRenderPolicy.LocalProbeResolutionSpec(
        FilamentRenderPolicy.LOCAL_PROBE_SIZE_LOW,
        FilamentRenderPolicy.LOCAL_PROBE_LEVELS_LOW,
    )
}

internal fun shouldRunLocalProbeCaptureImpl(
    dynamicSkyIbl: Boolean,
    isolatedObject: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
    allowLocalProbeCapture: Boolean,
): Boolean {
    if (!dynamicSkyIbl || isolatedObject || !allowLocalProbeCapture) return false
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    if (!tierPolicy.allowLocalProbeCapture) return false
    return powerPolicy.allowLocalProbeCapture
}

internal fun shouldReleaseLocalProbeTargetsImpl(
    dynamicSkyIbl: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
    allowLocalProbeCapture: Boolean,
): Boolean {
    if (!dynamicSkyIbl || !allowLocalProbeCapture) return true
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    return !tierPolicy.allowLocalProbeCapture || !powerPolicy.allowLocalProbeCapture
}

internal fun shouldRunPlanarMirrorPassImpl(
    isolatedObject: Boolean,
    shadowDetail: Int,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
    allowPlanarMirrors: Boolean,
): Boolean {
    if (isolatedObject || shadowDetail <= 0 || !allowPlanarMirrors) return false
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    if (!tierPolicy.allowPlanarMirrors) return false
    return powerPolicy.allowPlanarMirrors
}

internal fun shouldReleasePlanarMirrorTargetImpl(
    shadowDetail: Int,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
    allowPlanarMirrors: Boolean,
): Boolean {
    if (shadowDetail <= 0 || !allowPlanarMirrors) return true
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    return !tierPolicy.allowPlanarMirrors || !powerPolicy.allowPlanarMirrors
}

internal fun shouldRedrawPlanarMirrorPassImpl(
    hasValidTarget: Boolean,
    wasActivePreviousFrame: Boolean,
    framesSinceLastRedraw: Int,
    previousMirrorLocalId: Long?,
    currentMirrorLocalId: Long,
    previousPose: CameraPose?,
    currentPose: CameraPose,
    structuralVersionChanged: Boolean,
    moderateLoad: Boolean,
): Boolean {
    if (!hasValidTarget ||
        !wasActivePreviousFrame ||
        previousPose == null ||
        previousMirrorLocalId != currentMirrorLocalId ||
        structuralVersionChanged
    ) {
        return true
    }
    if (previousPose.fovYDegrees != currentPose.fovYDegrees ||
        cameraUpDirectionDelta(previousPose, currentPose) >= FilamentRenderPolicy.PLANAR_MIRROR_CAMERA_DIR_EPSILON
    ) {
        return true
    }
    val dx = currentPose.eye.x - previousPose.eye.x
    val dy = currentPose.eye.y - previousPose.eye.y
    val dz = currentPose.eye.z - previousPose.eye.z
    val posDeltaSq = dx * dx + dy * dy + dz * dz
    val prevFwd = (previousPose.center - previousPose.eye).normalized()
    val currFwd = (currentPose.center - currentPose.eye).normalized()
    val dirDelta = 1f - prevFwd.dot(currFwd).coerceIn(-1f, 1f)

    if (posDeltaSq >= FilamentRenderPolicy.PLANAR_MIRROR_CAMERA_SNAP_METERS * FilamentRenderPolicy.PLANAR_MIRROR_CAMERA_SNAP_METERS ||
        dirDelta >= FilamentRenderPolicy.PLANAR_MIRROR_CAMERA_SNAP_DIR_DELTA
    ) {
        return true
    }

    val cameraMoved =
        posDeltaSq >= FilamentRenderPolicy.PLANAR_MIRROR_CAMERA_POS_EPSILON_METERS * FilamentRenderPolicy.PLANAR_MIRROR_CAMERA_POS_EPSILON_METERS ||
            dirDelta >= FilamentRenderPolicy.PLANAR_MIRROR_CAMERA_DIR_EPSILON

    if (!cameraMoved) {
        return framesSinceLastRedraw >= FilamentRenderPolicy.PLANAR_MIRROR_MAX_STALE_FRAMES
    }

    val cadence = if (moderateLoad) {
        FilamentRenderPolicy.PLANAR_MIRROR_MODERATE_LOAD_CADENCE_FRAMES
    } else {
        FilamentRenderPolicy.PLANAR_MIRROR_STEADY_CADENCE_FRAMES
    }
    return framesSinceLastRedraw >= cadence
}

internal fun shouldRunWaterPlanarReflectionPassImpl(
    showWater: Boolean,
    isolatedObject: Boolean,
    pictureInPictureMode: Boolean,
    cameraZ: Float,
    waterHeight: Float,
    shadowDetail: Int,
    batterySaver: Boolean,
    gpuOverloaded: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
    allowWaterPlanarReflection: Boolean,
    minClearanceMeters: Float,
): Boolean {
    if (!showWater ||
        isolatedObject ||
        pictureInPictureMode ||
        shadowDetail <= 0 ||
        batterySaver ||
        gpuOverloaded ||
        !allowWaterPlanarReflection
    ) {
        return false
    }
    if (!cameraZ.isFinite() || !waterHeight.isFinite() || cameraZ <= waterHeight + minClearanceMeters) {
        return false
    }
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    if (!tierPolicy.allowWaterPlanarReflection) return false
    return powerPolicy.allowWaterPlanarReflection
}

internal fun shouldReleaseWaterPlanarReflectionTargetImpl(
    shadowDetail: Int,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
    allowWaterPlanarReflection: Boolean,
    pictureInPictureMode: Boolean,
): Boolean {
    if (shadowDetail <= 0 || !allowWaterPlanarReflection || pictureInPictureMode) return true
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    return !tierPolicy.allowWaterPlanarReflection || !powerPolicy.allowWaterPlanarReflection
}

internal fun shouldRedrawWaterPlanarReflectionPassImpl(
    hasValidTarget: Boolean,
    wasActivePreviousFrame: Boolean,
    framesSinceLastRedraw: Int,
    previousWaterHeight: Float,
    currentWaterHeight: Float,
    previousPose: CameraPose?,
    currentPose: CameraPose,
    structuralVersionChanged: Boolean,
    moderateLoad: Boolean,
): Boolean {
    if (!hasValidTarget ||
        !wasActivePreviousFrame ||
        previousPose == null ||
        structuralVersionChanged ||
        !previousWaterHeight.isFinite() ||
        !currentWaterHeight.isFinite() ||
        abs(currentWaterHeight - previousWaterHeight) > FilamentRenderPolicy.WATER_PLANAR_REFLECTION_WATER_HEIGHT_EPSILON_METERS
    ) {
        return true
    }
    if (previousPose.fovYDegrees != currentPose.fovYDegrees ||
        cameraUpDirectionDelta(previousPose, currentPose) >= FilamentRenderPolicy.WATER_PLANAR_REFLECTION_CAMERA_DIR_EPSILON
    ) {
        return true
    }
    val dx = currentPose.eye.x - previousPose.eye.x
    val dy = currentPose.eye.y - previousPose.eye.y
    val dz = currentPose.eye.z - previousPose.eye.z
    val posDeltaSq = dx * dx + dy * dy + dz * dz
    val prevFwd = (previousPose.center - previousPose.eye).normalized()
    val currFwd = (currentPose.center - currentPose.eye).normalized()
    val dirDelta = 1f - prevFwd.dot(currFwd).coerceIn(-1f, 1f)

    if (posDeltaSq >=
        FilamentRenderPolicy.WATER_PLANAR_REFLECTION_CAMERA_SNAP_METERS *
        FilamentRenderPolicy.WATER_PLANAR_REFLECTION_CAMERA_SNAP_METERS ||
        dirDelta >= FilamentRenderPolicy.WATER_PLANAR_REFLECTION_CAMERA_SNAP_DIR_DELTA
    ) {
        return true
    }

    val cameraMoved =
        posDeltaSq >=
            FilamentRenderPolicy.WATER_PLANAR_REFLECTION_CAMERA_POS_EPSILON_METERS *
            FilamentRenderPolicy.WATER_PLANAR_REFLECTION_CAMERA_POS_EPSILON_METERS ||
            dirDelta >= FilamentRenderPolicy.WATER_PLANAR_REFLECTION_CAMERA_DIR_EPSILON

    if (!cameraMoved) {
        return framesSinceLastRedraw >= FilamentRenderPolicy.WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES
    }

    val cadence = if (moderateLoad) {
        FilamentRenderPolicy.WATER_PLANAR_REFLECTION_MODERATE_LOAD_CADENCE_FRAMES
    } else {
        FilamentRenderPolicy.WATER_PLANAR_REFLECTION_STEADY_CADENCE_FRAMES
    }
    return framesSinceLastRedraw >= cadence
}

internal fun isWaterVisibleInFrustumImpl(
    pose: CameraPose,
    aspect: Float,
    fovDegrees: Float,
    drawDistanceMeters: Float,
    waterHeight: Float,
    waterPrimBounds: List<WaterAabb>,
    eyeInsideWaterPrim: Boolean,
    near: Float,
): Boolean {
    if (eyeInsideWaterPrim) return true
    if (pose.eye.z <= waterHeight + FilamentRenderPolicy.WATER_SURFACE_GUARD_METERS) return true
    val safeNear = near.coerceAtLeast(0.05f)
    val far = drawDistanceMeters.coerceAtLeast(safeNear + 1f)
    val culler = FrustumCuller.fromCamera(
        pose = pose.copy(fovYDegrees = fovDegrees),
        aspect = aspect.coerceAtLeast(0.2f),
        near = safeNear,
        far = far,
    )
    // Bound the region-water AABB horizontally to drawDistanceMeters around pose.eye rather
    // than the raw [-1408, 1664] quad extents so elevated skyboxes accurately cull water.
    if (culler.intersectsAabb(
            minX = pose.eye.x - far,
            minY = pose.eye.y - far,
            minZ = waterHeight - FilamentRenderPolicy.REGION_WATER_SLAB_HALF_Z_METERS,
            maxX = pose.eye.x + far,
            maxY = pose.eye.y + far,
            maxZ = waterHeight + FilamentRenderPolicy.REGION_WATER_SLAB_HALF_Z_METERS,
        )
    ) {
        return true
    }
    for (i in waterPrimBounds.indices) {
        val b = waterPrimBounds[i]
        if (culler.intersectsAabb(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)) {
            return true
        }
    }
    return false
}
