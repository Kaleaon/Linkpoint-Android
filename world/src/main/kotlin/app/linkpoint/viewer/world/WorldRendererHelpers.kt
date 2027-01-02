package app.linkpoint.viewer.world

import android.os.Build
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.*
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

internal const val WORLD_AVATAR_SKIN_DISTANCE = 48f
internal const val WORLD_AVATAR_GPU_SKIN_DISTANCE = 96f

/**
 * Extended `engine.flushAndWait` budget used during `WorldRenderer.destroy()` on software OpenGL ES
 * renderers (e.g. SwiftShader on Android emulators, where `postProcessingSupported == false`),
 * where flushing a full scene frame routinely exceeds 1.2s. Kept strictly below Android's 5s ANR
 * threshold so teardown still degrades safely if the driver stalls.
 */
internal const val WORLD_SOFTWARE_DESTROY_FLUSH_TIMEOUT_NS = 4_000_000_000L

internal fun resolveWorldDestroyFlushTimeoutNanos(
    postProcessingSupported: Boolean,
    hardwareTimeoutNanos: Long = WorldRenderer.DESTROY_FLUSH_TIMEOUT_NS,
    softwareTimeoutNanos: Long = WORLD_SOFTWARE_DESTROY_FLUSH_TIMEOUT_NS,
): Long = if (postProcessingSupported) hardwareTimeoutNanos else maxOf(hardwareTimeoutNanos, softwareTimeoutNanos)

/**
 * Resolves the live self avatar in [scene] by [selfId] via [SceneStore.findByFullId], returning
 * `null` if [selfId] is absent or maps to a non-avatar object.
 */
internal fun resolveLiveSelfAvatar(scene: SceneStore, selfId: UUID?): SimObject? = selfId?.let { scene.findByFullId(it)?.takeIf { obj -> obj.isAvatar } }

/**
 * Executes the secondary external-display mirror passes inside `renderer.beginFrame`/`endFrame`,
 * ensuring the opaque ARCore camera background renders before the translucent main 3D view when
 * [arCoreSessionActive] is true.
 */
internal inline fun renderSecondaryExternalFramePasses(
    arCoreSessionActive: Boolean,
    renderArCoreBackground: () -> Unit,
    renderMainView: () -> Unit,
    shouldRenderHuds: Boolean,
    renderHuds: () -> Unit,
) {
    if (arCoreSessionActive) {
        renderArCoreBackground()
    }
    renderMainView()
    if (shouldRenderHuds) {
        renderHuds()
    }
}

internal fun shouldRebuildLightEntity(previousIsSpot: Boolean?, currentIsSpot: Boolean): Boolean = previousIsSpot == null || previousIsSpot != currentIsSpot

internal fun buildSunShadowOptions(
    requestedMapSize: Int,
    maxMapSize: Int,
    cascades: Int,
    splitFractions: FloatArray,
    cascadeSplitPositions: FloatArray? = null,
    shadowFar: Float,
    contactShadows: Boolean,
): LightManager.ShadowOptions {
    val clampedCascades = cascades.coerceIn(1, 4)
    val shadowOptions = LightManager.ShadowOptions()
    shadowOptions.mapSize = quantizeSunShadowMapSize(requestedMapSize, maxMapSize)
    shadowOptions.shadowCascades = clampedCascades
    if (clampedCascades > 1) {
        shadowOptions.setCascadeSplitPositions(
            cascadeSplitPositions
                ?: FilamentRenderPolicy.selectCascadeSplitPositions(splitFractions, clampedCascades),
        )
    }
    shadowOptions.stable = true
    shadowOptions.shadowFar = shadowFar
    shadowOptions.shadowFarHint = SHADOW_FAR_HINT_DEFAULT
    shadowOptions.constantBias = 0.001f
    shadowOptions.normalBias = 1.0f
    shadowOptions.shadowBulbRadius = FilamentRenderPolicy.resolveSunShadowBulbRadius()
    shadowOptions.screenSpaceContactShadows = contactShadows
    return shadowOptions
}

internal fun shouldApplySunShadowOptions(
    enabled: Boolean,
    applied: SunShadowOptions?,
    quantizedMapSize: Int,
    appliedCascades: Int,
    cascades: Int,
    appliedContactShadows: Boolean?,
    contactShadows: Boolean,
    appliedShadowFar: Float,
    shadowFar: Float,
    splitFractions: FloatArray,
): Boolean = enabled && (
    applied == null ||
        applied.mapSize != quantizedMapSize ||
        appliedCascades != cascades ||
        appliedContactShadows != contactShadows ||
        shouldUpdateSunShadowFar(appliedShadowFar, shadowFar) ||
        applied.splitFractions.size != splitFractions.size ||
        applied.splitFractions.indices.any {
            abs(applied.splitFractions[it] - splitFractions[it]) > SUN_SPLIT_APPLY_EPSILON
        }
    )

internal fun buildSpotShadowOptions(
    mapSize: Int,
    falloffMeters: Float,
    contactShadows: Boolean,
): LightManager.ShadowOptions {
    val shadowOptions = LightManager.ShadowOptions()
    shadowOptions.mapSize = mapSize
    shadowOptions.constantBias = 0.001f
    shadowOptions.normalBias = 1.0f
    shadowOptions.shadowBulbRadius = SPOT_SHADOW_BULB_RADIUS_METERS
    shadowOptions.shadowFar = if (falloffMeters.isFinite()) falloffMeters.coerceAtLeast(1f) else 1f
    shadowOptions.shadowFarHint = SHADOW_FAR_HINT_DEFAULT
    shadowOptions.screenSpaceContactShadows = contactShadows
    return shadowOptions
}

internal fun buildPointShadowOptions(
    mapSize: Int,
    falloffMeters: Float,
    contactShadows: Boolean,
): LightManager.ShadowOptions {
    val shadowOptions = LightManager.ShadowOptions()
    shadowOptions.mapSize = if (mapSize >= POINT_SHADOW_MAP_SIZE_MAX) {
        POINT_SHADOW_MAP_SIZE_MAX
    } else {
        POINT_SHADOW_MAP_SIZE_MIN
    }
    shadowOptions.constantBias = 0.001f
    shadowOptions.normalBias = 1.0f
    shadowOptions.shadowBulbRadius = POINT_SHADOW_BULB_RADIUS_METERS
    shadowOptions.shadowFar = if (falloffMeters.isFinite()) falloffMeters.coerceAtLeast(1f) else 1f
    shadowOptions.shadowFarHint = SHADOW_FAR_HINT_DEFAULT
    shadowOptions.screenSpaceContactShadows = contactShadows
    return shadowOptions
}

internal fun effectiveWorldLodFactor(
    lodFactor: Float,
    lodScaleMultiplier: Float,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Float {
    val tierCapped = if (deviceTier == DeviceTier.CONSTRAINED) {
        minOf(lodFactor, DeviceTierDefaults.CONSTRAINED.lodFactor)
    } else {
        lodFactor
    }
    return (tierCapped * lodScaleMultiplier).coerceAtLeast(0.25f)
}

internal fun avatarReskinMaxDistanceSq(
    isGpuSkinned: Boolean,
    maxSkinD2: Float = WORLD_AVATAR_SKIN_DISTANCE * WORLD_AVATAR_SKIN_DISTANCE,
    maxGpuSkinD2: Float = WORLD_AVATAR_GPU_SKIN_DISTANCE * WORLD_AVATAR_GPU_SKIN_DISTANCE,
): Float = if (isGpuSkinned) maxGpuSkinD2 else maxSkinD2

/**
 * Strips extended glTF 2.0 PBR properties (refraction/transmission/thickness/volume/dispersion,
 * diffuse-transmission subsurface, clearcoat, sheen, anisotropy, and iridescence) while preserving
 * base color, metallic, roughness, alpha mode/cutoff, double-sided, unlit, emissive, and base-color
 * texture transforms for `BASE_COLOR_ONLY` or safety-clamped avatar attachments.
 */
internal fun ResolvedPbr.withoutExtendedPbrPasses(): ResolvedPbr = copy(
    clearcoatFactor = 0f,
    clearcoatRoughnessFactor = 0f,
    clearcoatNormalScale = 1f,
    sheenColorFactor = floatArrayOf(0f, 0f, 0f),
    sheenRoughnessFactor = 0f,
    anisotropyStrength = 0f,
    anisotropyRotation = 0f,
    transmissionFactor = 0f,
    transmissionTextureId = null,
    transmissionTextureTransform = TextureTransform(),
    thicknessFactor = 0f,
    thicknessTextureId = null,
    thicknessTextureTransform = TextureTransform(),
    attenuationDistance = Float.POSITIVE_INFINITY,
    attenuationColor = floatArrayOf(1f, 1f, 1f),
    iridescenceFactor = 0f,
    iridescenceIor = GltfMaterial.DEFAULT_IRIDESCENCE_IOR,
    iridescenceThicknessMinimum = GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM,
    iridescenceThicknessMaximum = GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM,
    diffuseTransmissionFactor = 0f,
    diffuseTransmissionColorFactor = floatArrayOf(1f, 1f, 1f),
    dispersion = 0f,
)

/**
 * Resolve the effective [ResolvedPbr] passed to Filament's lit material builders for one face.
 *
 * Strict precedence:
 * 1. Explicit glTF 2.0 PBR material or `0x4175` override ([pbr]), stripped of extended PBR passes
 *    when [allowExtendedPbrPasses] is `false`.
 * 2. Legacy Blinn-Phong `RenderMaterials` ([legacyMaterial]) converted to dielectric PBR (`metallic = 0.0f`).
 * 3. Legacy `FaceAppearance.shininess` (`1..3`) mapped to bounded dielectric roughness (`metallic = 0.0f`).
 * 4. Matte dielectric fallback: [WorldRenderer.AVATAR_SKIN_PBR] for BoM / GPU-skinned faces,
 *    or [WorldRenderer.LEGACY_PRIM_PBR] for static non-PBR prims/meshes.
 */
internal fun resolveEffectiveFacePbr(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    isBom: Boolean = false,
    isGpuSkinned: Boolean = false,
    hud: Boolean = false,
    shininess: Int = 0,
    allowExtendedPbrPasses: Boolean = true,
): ResolvedPbr {
    if (pbr != null) return if (allowExtendedPbrPasses) pbr else pbr.withoutExtendedPbrPasses()
    if (!hud && legacyMaterial != null) return legacyMaterial.toDielectricPbr()
    if (!hud) {
        LegacySurfaceMaterial.toDielectricPbr(shininess)?.let { return it }
    }
    return if (isBom || (!hud && isGpuSkinned)) LitMaterial.AVATAR_SKIN_PBR else LitMaterial.LEGACY_PRIM_PBR
}

/**
 * Returns `true` for classic system avatar skin faces (`FACE_HEAD`, `FACE_UPPER`, `FACE_LOWER`)
 * eligible for Filament's `subsurface` shading model, explicitly excluding `FACE_EYES` so eyes
 * retain crisp dielectric specular shading.
 */
internal fun isClassicAvatarSkinFace(faceIndex: Int): Boolean = faceIndex == AvatarBodyMesh.FACE_HEAD ||
    faceIndex == AvatarBodyMesh.FACE_UPPER ||
    faceIndex == AvatarBodyMesh.FACE_LOWER

/**
 * Returns `true` for non-PBR Bakes on Mesh (BoM) skin attachment faces eligible for Filament's
 * `subsurface` shading model when rendered through opaque or masked lit paths.
 *
 * Only known skin bake slots qualify; eye, hair, skirt and arbitrary auxiliary bakes
 * remain standard lit. Legacy Blinn-Phong `RenderMaterials` and `FaceAppearance.shininess`
 * presets remain eligible because both Filament and GLES subsurface shaders evaluate legacy
 * normal and specular channels alongside subsurface shading. Excludes HUD faces, fullbright
 * faces, and explicit glTF 2.0 PBR materials.
 */
internal fun isNonPbrBomSkinFace(
    isBom: Boolean,
    bomSlot: Int?,
    pbr: ResolvedPbr?,
    hud: Boolean = false,
    fullbright: Boolean = false,
): Boolean = isBom &&
    isKnownSkinBakeSlot(bomSlot) &&
    !hud &&
    !fullbright &&
    pbr == null

private fun isKnownSkinBakeSlot(bomSlot: Int?): Boolean = when (bomSlot) {
    AvatarTextureSlots.HEAD_BAKED,
    AvatarTextureSlots.UPPER_BAKED,
    AvatarTextureSlots.LOWER_BAKED,
    AvatarTextureSlots.LEFTARM_BAKED,
    AvatarTextureSlots.LEFTLEG_BAKED,
    -> true

    else -> false
}

/**
 * Returns `true` when a face must rebind due to a screen-space refraction (`prim_lit_refract` /
 * `prim_lit_refract_thin`) tier, thickness-mode, or eligibility transition.
 *
 * Ineligible faces (HUD, fullbright, unlit, unlit-only renderer, non-positive/non-finite
 * transmission) and non-refractable alpha paths (hidden, masked, highlight-transparent) never
 * request an upgrade to a refractive shader, preventing repeated rebinds on steady-state passes.
 */
internal fun shouldRebindForRefractTierChange(
    hud: Boolean,
    fullbright: Boolean,
    isUnlit: Boolean,
    allowLit: Boolean,
    transmissionFactor: Float,
    appliedShaderPath: String,
    allowLitRefraction: Boolean,
    thicknessFactor: Float = 0f,
): Boolean {
    val appliedRefract = appliedShaderPath == RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT ||
        appliedShaderPath == RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN
    val refractEligible = !hud &&
        !fullbright &&
        !isUnlit &&
        allowLit &&
        transmissionFactor.isFinite() &&
        transmissionFactor > 0f
    if (!refractEligible) return appliedRefract
    if (!allowLitRefraction) return appliedRefract
    val expectedRefractPath = if (thicknessFactor.isFinite() && thicknessFactor > 0f) {
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT
    } else {
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN
    }
    if (appliedRefract) return appliedShaderPath != expectedRefractPath
    return when (appliedShaderPath) {
        "",
        "hidden",
        "hidden_avatar_reveal_gate",
        WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_HIGHLIGHT,
        "prim_mask",
        "prim_lit_mask",
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK,
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        -> false

        else -> true
    }
}

/**
 * Returns `true` when a non-PBR BoM skin attachment face must rebind between standard/extended lit
 * (`prim_lit` / `prim_lit_ext*` and `_mask` variants) and dedicated subsurface skin
 * (`avatar_skin_sss` / `avatar_skin_sss_mask`) shaders due to optional material attachment,
 * thermal/tier changes, or eligibility changes.
 */
internal fun shouldRebindForBomSkinSssTierChange(
    bomSkinSssEligible: Boolean,
    appliedShaderPath: String,
    allowOpaqueSubsurface: Boolean,
    allowMaskedSubsurface: Boolean,
): Boolean {
    val appliedBomSss = appliedShaderPath == RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS ||
        appliedShaderPath == RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK
    val opaqueLitFallback = appliedShaderPath == "prim_lit" ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2 ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3
    val maskedLitFallback = appliedShaderPath == "prim_lit_mask" ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK ||
        appliedShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK
    return (!bomSkinSssEligible && appliedBomSss) || (
        bomSkinSssEligible && (
            (opaqueLitFallback && allowOpaqueSubsurface) ||
                (maskedLitFallback && allowMaskedSubsurface) ||
                (appliedShaderPath == RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS && !allowOpaqueSubsurface) ||
                (appliedShaderPath == RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK && !allowMaskedSubsurface)
            )
        )
}

/**
 * Returns whether at least one eligible extended-PBR material variant (FL3, FL2, projector, probe,
 * or base extended-PBR) is currently loaded for a face with [alphaMode], [hasAnisotropyTexture],
 * [hasActiveProjector], [hasProjectorShadows], [hasLocalProbe], [supportsFeatureLevel2], and
 * [supportsFeatureLevel3].
 */
internal fun isExtPbrReadyForFace(
    hasExtendedTexture: Boolean,
    alphaMode: AlphaMode?,
    hasAnisotropyTexture: Boolean,
    hasActiveProjector: Boolean,
    hasLocalProbe: Boolean,
    supportsFeatureLevel2: Boolean,
    extMaterialReady: Boolean,
    extProbeMaterialReady: Boolean,
    extProjMaterialReady: Boolean,
    extFl2MaterialReady: Boolean,
    extTwoPassMaterialReady: Boolean = false,
    extProbeTwoPassMaterialReady: Boolean = false,
    extProjTwoPassMaterialReady: Boolean = false,
    extFl2TwoPassMaterialReady: Boolean = false,
    supportsFeatureLevel3: Boolean = false,
    hasProjectorShadows: Boolean = false,
    extFl3MaterialReady: Boolean = false,
    extFl3TwoPassMaterialReady: Boolean = false,
): Boolean {
    if (!hasExtendedTexture) return false
    val hasMultiFeatureCombo = (hasAnisotropyTexture && (hasActiveProjector || hasLocalProbe)) ||
        (hasActiveProjector && hasLocalProbe)
    val needsFl3 = supportsFeatureLevel3 && (
        hasMultiFeatureCombo || (hasActiveProjector && hasProjectorShadows)
        )
    val fl3Ready = needsFl3 && (extFl3MaterialReady || (alphaMode == AlphaMode.BLEND && extFl3TwoPassMaterialReady))
    val needsFl2 = supportsFeatureLevel2 && hasMultiFeatureCombo
    val fl2Ready = needsFl2 && (extFl2MaterialReady || (alphaMode == AlphaMode.BLEND && extFl2TwoPassMaterialReady))
    val projReady = !hasAnisotropyTexture && hasActiveProjector &&
        (extProjMaterialReady || (alphaMode == AlphaMode.BLEND && extProjTwoPassMaterialReady))
    val probeReady = !hasAnisotropyTexture &&
        (extProbeMaterialReady || (alphaMode == AlphaMode.BLEND && extProbeTwoPassMaterialReady))
    val baseExtReady = extMaterialReady || (alphaMode == AlphaMode.BLEND && extTwoPassMaterialReady)
    return fl3Ready || fl2Ready || projReady || probeReady || baseExtReady
}

internal fun Materials.isExtPbrReadyForFace(
    hasExtendedTexture: Boolean,
    alphaMode: AlphaMode?,
    hasAnisotropyTexture: Boolean,
    hasLocalProbe: Boolean,
): Boolean = when (alphaMode) {
    AlphaMode.MASK -> isExtPbrReadyForFace(
        hasExtendedTexture = hasExtendedTexture,
        alphaMode = alphaMode,
        hasAnisotropyTexture = hasAnisotropyTexture,
        hasActiveProjector = hasActiveProjector,
        hasLocalProbe = hasLocalProbe,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        extMaterialReady = isPrimLitExtMaskReady,
        extProbeMaterialReady = isPrimLitExtProbeMaskReady,
        extProjMaterialReady = isPrimLitExtProjMaskReady,
        extFl2MaterialReady = isPrimLitExtFl2MaskReady,
        supportsFeatureLevel3 = supportsFeatureLevel3(),
        hasProjectorShadows = hasBoundProjectorShadow,
        extFl3MaterialReady = isPrimLitExtFl3MaskReady,
    )

    AlphaMode.BLEND -> isExtPbrReadyForFace(
        hasExtendedTexture = hasExtendedTexture,
        alphaMode = alphaMode,
        hasAnisotropyTexture = hasAnisotropyTexture,
        hasActiveProjector = hasActiveProjector,
        hasLocalProbe = hasLocalProbe,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        extMaterialReady = isPrimLitExtBlendReady,
        extProbeMaterialReady = isPrimLitExtProbeBlendReady,
        extProjMaterialReady = isPrimLitExtProjBlendReady,
        extFl2MaterialReady = isPrimLitExtFl2BlendReady,
        extTwoPassMaterialReady = isPrimLitExtBlend2PassReady,
        extProbeTwoPassMaterialReady = isPrimLitExtProbeBlend2PassReady,
        extProjTwoPassMaterialReady = isPrimLitExtProjBlend2PassReady,
        extFl2TwoPassMaterialReady = isPrimLitExtFl2Blend2PassReady,
        supportsFeatureLevel3 = supportsFeatureLevel3(),
        hasProjectorShadows = hasBoundProjectorShadow,
        extFl3MaterialReady = isPrimLitExtFl3BlendReady,
        extFl3TwoPassMaterialReady = isPrimLitExtFl3Blend2PassReady,
    )

    else -> isExtPbrReadyForFace(
        hasExtendedTexture = hasExtendedTexture,
        alphaMode = alphaMode,
        hasAnisotropyTexture = hasAnisotropyTexture,
        hasActiveProjector = hasActiveProjector,
        hasLocalProbe = hasLocalProbe,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        extMaterialReady = isPrimLitExtReady,
        extProbeMaterialReady = isPrimLitExtProbeReady,
        extProjMaterialReady = isPrimLitExtProjReady,
        extFl2MaterialReady = isPrimLitExtFl2Ready,
        supportsFeatureLevel3 = supportsFeatureLevel3(),
        hasProjectorShadows = hasBoundProjectorShadow,
        extFl3MaterialReady = isPrimLitExtFl3Ready,
    )
}

/**
 * Returns `true` when a face currently bound to an extended-PBR shader path must rebind because
 * projector activation/deactivation, projector shadow state, probe warmup, FL3/FL2 routing state,
 * or tier downgrade changed the expected extended-PBR shader variant.
 *
 * Non-extended shader paths return `false` so faces without resident extended textures or gated
 * by avatar quality never thrash; initial promotion into extended-PBR is tracked by
 * `appliedExtPbrReady`.
 */
internal fun shouldRebindForExtPbrRoutingChange(
    hasExtendedTexture: Boolean,
    appliedShaderPath: String,
    extMaterialReady: Boolean,
    hasAnisotropyTexture: Boolean = false,
    extProbeMaterialReady: Boolean = false,
    hasActiveProjector: Boolean = false,
    extProjMaterialReady: Boolean = false,
    wantTwoPassBlend: Boolean = false,
    extTwoPassMaterialReady: Boolean = extMaterialReady,
    extProbeTwoPassMaterialReady: Boolean = extProbeMaterialReady,
    extProjTwoPassMaterialReady: Boolean = extProjMaterialReady,
    supportsFeatureLevel2: Boolean = false,
    hasLocalProbe: Boolean = false,
    extFl2MaterialReady: Boolean = false,
    extFl2TwoPassMaterialReady: Boolean = extFl2MaterialReady,
    supportsFeatureLevel3: Boolean = false,
    hasProjectorShadows: Boolean = false,
    extFl3MaterialReady: Boolean = false,
    extFl3TwoPassMaterialReady: Boolean = extFl3MaterialReady,
): Boolean {
    val baseShaderPath = when (appliedShaderPath) {
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3,
        -> "prim_lit"

        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK,
        -> "prim_lit_mask"

        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS,
        -> if (wantTwoPassBlend) {
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS
        } else {
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND
        }

        else -> return false
    }
    val expectedShaderPath = WorldRenderOptimization.selectLitExtShaderPath(
        baseShaderPath = baseShaderPath,
        hasExtendedTexture = hasExtendedTexture,
        extMaterialReady = extMaterialReady,
        hasAnisotropyTexture = hasAnisotropyTexture,
        extProbeMaterialReady = extProbeMaterialReady,
        hasActiveProjector = hasActiveProjector,
        extProjMaterialReady = extProjMaterialReady,
        extTwoPassMaterialReady = extTwoPassMaterialReady,
        extProbeTwoPassMaterialReady = extProbeTwoPassMaterialReady,
        extProjTwoPassMaterialReady = extProjTwoPassMaterialReady,
        supportsFeatureLevel2 = supportsFeatureLevel2,
        hasLocalProbe = hasLocalProbe,
        extFl2MaterialReady = extFl2MaterialReady,
        extFl2TwoPassMaterialReady = extFl2TwoPassMaterialReady,
        supportsFeatureLevel3 = supportsFeatureLevel3,
        hasProjectorShadows = hasProjectorShadows,
        extFl3MaterialReady = extFl3MaterialReady,
        extFl3TwoPassMaterialReady = extFl3TwoPassMaterialReady,
    )
    return expectedShaderPath != appliedShaderPath
}

internal fun Materials.shouldRebindForExtPbrRoutingChange(
    hasExtendedTexture: Boolean,
    appliedShaderPath: String,
    hasAnisotropyTexture: Boolean,
    wantTwoPassBlend: Boolean,
    hasLocalProbe: Boolean,
): Boolean = when (appliedShaderPath) {
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3,
    -> shouldRebindForExtPbrRoutingChange(
        hasExtendedTexture = hasExtendedTexture,
        appliedShaderPath = appliedShaderPath,
        extMaterialReady = isPrimLitExtReady,
        hasAnisotropyTexture = hasAnisotropyTexture,
        extProbeMaterialReady = isPrimLitExtProbeReady,
        hasActiveProjector = hasActiveProjector,
        extProjMaterialReady = isPrimLitExtProjReady,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        hasLocalProbe = hasLocalProbe,
        extFl2MaterialReady = isPrimLitExtFl2Ready,
        supportsFeatureLevel3 = supportsFeatureLevel3(),
        hasProjectorShadows = hasBoundProjectorShadow,
        extFl3MaterialReady = isPrimLitExtFl3Ready,
    )

    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK,
    -> shouldRebindForExtPbrRoutingChange(
        hasExtendedTexture = hasExtendedTexture,
        appliedShaderPath = appliedShaderPath,
        extMaterialReady = isPrimLitExtMaskReady,
        hasAnisotropyTexture = hasAnisotropyTexture,
        extProbeMaterialReady = isPrimLitExtProbeMaskReady,
        hasActiveProjector = hasActiveProjector,
        extProjMaterialReady = isPrimLitExtProjMaskReady,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        hasLocalProbe = hasLocalProbe,
        extFl2MaterialReady = isPrimLitExtFl2MaskReady,
        supportsFeatureLevel3 = supportsFeatureLevel3(),
        hasProjectorShadows = hasBoundProjectorShadow,
        extFl3MaterialReady = isPrimLitExtFl3MaskReady,
    )

    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND,
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS,
    -> shouldRebindForExtPbrRoutingChange(
        hasExtendedTexture = hasExtendedTexture,
        appliedShaderPath = appliedShaderPath,
        extMaterialReady = isPrimLitExtBlendReady,
        hasAnisotropyTexture = hasAnisotropyTexture,
        extProbeMaterialReady = isPrimLitExtProbeBlendReady,
        hasActiveProjector = hasActiveProjector,
        extProjMaterialReady = isPrimLitExtProjBlendReady,
        wantTwoPassBlend = wantTwoPassBlend,
        extTwoPassMaterialReady = isPrimLitExtBlend2PassReady,
        extProbeTwoPassMaterialReady = isPrimLitExtProbeBlend2PassReady,
        extProjTwoPassMaterialReady = isPrimLitExtProjBlend2PassReady,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        hasLocalProbe = hasLocalProbe,
        extFl2MaterialReady = isPrimLitExtFl2BlendReady,
        extFl2TwoPassMaterialReady = isPrimLitExtFl2Blend2PassReady,
        supportsFeatureLevel3 = supportsFeatureLevel3(),
        hasProjectorShadows = hasBoundProjectorShadow,
        extFl3MaterialReady = isPrimLitExtFl3BlendReady,
        extFl3TwoPassMaterialReady = isPrimLitExtFl3Blend2PassReady,
    )

    else -> false
}

/**
 * Shared shader-tier change predicate used by both the pre-fetch and post-fetch early-return
 * guards in `WorldRendererMaterialTextureDelegate.refreshTextures` so resident faces never skip
 * shader rebinding when an optional material warms up or a runtime tier changes.
 */
internal fun hasRefreshFaceShaderTierChange(
    gateStateChanged: Boolean,
    mirrorTierChanged: Boolean,
    refractTierChanged: Boolean,
    bomSkinSssTierChanged: Boolean,
    coreLitMaterialChanged: Boolean,
    localProbeBucketChanged: Boolean,
    extProbeUpgradePending: Boolean,
    blendTierChanged: Boolean,
    extPbrRoutingChanged: Boolean = false,
): Boolean = gateStateChanged ||
    mirrorTierChanged ||
    refractTierChanged ||
    bomSkinSssTierChanged ||
    coreLitMaterialChanged ||
    localProbeBucketChanged ||
    extProbeUpgradePending ||
    blendTierChanged ||
    extPbrRoutingChanged

/**
 * Whether PBR emissive textures are allowed for a face.
 *
 * HUD prims are always exempt from secondary-map stripping so HUD UI elements retain their
 * emissive maps under `CONSERVE` budget tier, while world prims respect [allowSecondaryMaps].
 */
internal fun shouldAllowEmissiveMap(
    hud: Boolean,
    allowSecondaryMaps: Boolean,
): Boolean = hud || allowSecondaryMaps

/**
 * Resolve the target decode dimension for an emissive texture fetch.
 *
 * When secondary maps are disabled (`secondaryTargetDim <= 0`), HUD prims still fetch emissive
 * maps and fall back to [baseTargetDim].
 */
internal fun resolveEmissiveTargetDimension(
    hud: Boolean,
    secondaryTargetDim: Int,
    baseTargetDim: Int,
): Int = if (hud && secondaryTargetDim <= 0) baseTargetDim else secondaryTargetDim

/**
 * Resolve the effective legacy `FaceAppearance.bumpiness` preset (`1..17`), enforcing strict
 * precedence so HUD faces, disallowed secondary-map policies, glTF 2.0 PBR materials, and legacy
 * `RenderMaterials` always override procedural/luminance bumpiness fallback (`0`).
 */
internal fun resolveEffectiveLegacyBumpiness(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    bumpiness: Int,
    hud: Boolean = false,
    allowSecondaryMaps: Boolean = true,
): Int {
    if (hud || !allowSecondaryMaps || pbr != null || legacyMaterial != null) return LegacySurfaceMaterial.BUMP_NONE
    val masked = LegacySurfaceMaterial.normalizedBumpiness(bumpiness)
    return if (LegacySurfaceMaterial.isSupportedBump(masked)) masked else LegacySurfaceMaterial.BUMP_NONE
}

/**
 * Resolve whether a Filament face material should disable backface culling.
 *
 * HUD faces always render double-sided to match OpenGL ES HUD drawing (`glDisable(GL_CULL_FACE)`)
 * and two-sided HUD ray picking. Non-HUD faces respect [effectivePbrDoubleSided].
 */
internal fun resolveFaceDoubleSided(
    hud: Boolean,
    effectivePbrDoubleSided: Boolean,
): Boolean = hud || effectivePbrDoubleSided

/**
 * Resolve the normal map texture UUID for one face with strict glTF PBR precedence over legacy
 * `RenderMaterials` `NormMap`. HUD faces always skip legacy normal map resolution.
 */
internal fun resolveEffectiveNormalTextureId(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    mediaTextureId: UUID? = null,
    hud: Boolean = false,
): UUID? = if (pbr != null) {
    effectiveSlotTexture(pbr, TextureSlot.NORMAL, mediaTextureId)
} else if (!hud) {
    legacyMaterial?.normMap
} else {
    null
}

/**
 * Resolve the texture UUID bound to `uMetallicRoughnessMap` for one face with strict glTF PBR
 * precedence over legacy `RenderMaterials` `SpecMap`. HUD faces always skip legacy specular
 * resolution.
 */
internal fun resolveEffectiveMrOrSpecTextureId(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    mediaTextureId: UUID? = null,
    hud: Boolean = false,
): UUID? = if (pbr != null) {
    effectiveSlotTexture(pbr, TextureSlot.METALLIC_ROUGHNESS, mediaTextureId)
} else if (!hud) {
    legacyMaterial?.specMap
} else {
    null
}

/**
 * True when a non-HUD, non-glTF-PBR face evaluates legacy Blinn-Phong `RenderMaterials` specular
 * channels (reusing `uMetallicRoughnessMap` + `uKhrMrXform`/`uKhrMrRotation` for `SpecMap` and
 * `NormMap.a` for per-texel glossiness).
 */
internal fun resolveLegacySpecularMode(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    hud: Boolean = false,
): Boolean = !hud && pbr == null && legacyMaterial != null

/**
 * True when a non-HUD, non-glTF-PBR face uses `PRIM_ALPHA_MODE_EMISSIVE`, routing diffuse texture
 * alpha into `material.emissive` via `uEmissiveMask`.
 */
internal fun resolveDiffuseAlphaEmissiveMask(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    hud: Boolean = false,
): Boolean = !hud && pbr == null && legacyMaterial?.isEmissiveMask == true

/**
 * True when a non-HUD, non-glTF-PBR face samples a legacy Blinn-Phong `RenderMaterials` normal map
 * (`NormMap`), so the lit shader transforms raw `getUV0()` with Second Life TextureEntry math
 * instead of composing `khrUv` on top of the diffuse TextureEntry transform.
 */
internal fun resolveLegacyNormalUv(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    hud: Boolean = false,
): Boolean = !hud && pbr == null && legacyMaterial?.normMap != null

/**
 * Resolves and composes a Shared Media auto-scale UV transform onto [baseTransform] for a face
 * whose resident media texture has dimensions [residentTextureWidth] x [residentTextureHeight].
 */
internal fun resolveFaceMediaAutoScaleTransform(
    obj: SimObject,
    faceIndex: Int,
    mediaImpl: ObjectMediaPlayback.MediaImplState?,
    residentTextureWidth: Int,
    residentTextureHeight: Int,
    flipV: Boolean = false,
    baseTransform: TextureTransform? = null,
): TextureTransform? {
    val mediaEntry = obj.mediaEntries.getOrNull(faceIndex)
    val autoScale = mediaImpl?.autoScale ?: mediaEntry?.autoScale ?: false
    val widthPx = mediaImpl?.widthPx ?: mediaEntry?.widthPx ?: 0
    val heightPx = mediaImpl?.heightPx ?: mediaEntry?.heightPx ?: 0
    val (scaleU, scaleV) = ObjectMediaPlayback.resolveAutoScaleUvRatios(
        autoScale = autoScale,
        widthPx = widthPx,
        heightPx = heightPx,
        textureWidth = residentTextureWidth,
        textureHeight = residentTextureHeight,
    )
    return ObjectMediaPlayback.composeMediaAutoScaleTransform(
        baseTransform = baseTransform,
        scaleU = scaleU,
        scaleV = scaleV,
        flipV = flipV,
    )
}

internal fun resolveWorldMeshLod(
    distance: Float,
    radius: Float,
    lodFactor: Float,
    preferredLod: String? = null,
    fovDegrees: Float = CameraRig.DEFAULT_FOV_DEGREES,
    maxFovZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
): String = preferredLod ?: MeshLod.selectLodName(
    distance = distance,
    radius = radius,
    lodFactor = lodFactor,
    fovDegrees = fovDegrees,
    maxFovZoomMultiplier = maxFovZoomMultiplier,
)

@Suppress("UNUSED_PARAMETER")
internal fun materialIsolationKeyForFace(o: SimObject, faceIndex: Int, hud: Boolean): Long = if (o.textureAnim?.appliesToFace(faceIndex) == true) o.localId else 0L

internal fun textureAnimSignaturePart(anim: TextureAnimParams?): Int = if (anim?.isEnabled == true) anim.face + 2 else 0

internal fun resolveInitialDrawnBounds(
    minX: Float,
    minY: Float,
    minZ: Float,
    maxX: Float,
    maxY: Float,
    maxZ: Float,
    isGpuSkinnedRigged: Boolean,
    initialPosedBounds: FloatArray?,
): Pair<Vec3, Box> {
    if (isGpuSkinnedRigged && initialPosedBounds != null && initialPosedBounds.size >= MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE) {
        val cx = initialPosedBounds[0]
        val cy = initialPosedBounds[1]
        val cz = initialPosedBounds[2]
        val hx = initialPosedBounds[3]
        val hy = initialPosedBounds[4]
        val hz = initialPosedBounds[5]
        if (cx.isFinite() && cy.isFinite() && cz.isFinite() &&
            hx.isFinite() && hy.isFinite() && hz.isFinite()
        ) {
            val safeHx = hx.coerceIn(MeshSkinner.MIN_POSED_HALF_EXTENT, MeshSkinner.MAX_POSED_HALF_EXTENT)
            val safeHy = hy.coerceIn(MeshSkinner.MIN_POSED_HALF_EXTENT, MeshSkinner.MAX_POSED_HALF_EXTENT)
            val safeHz = hz.coerceIn(MeshSkinner.MIN_POSED_HALF_EXTENT, MeshSkinner.MAX_POSED_HALF_EXTENT)
            return Vec3(safeHx, safeHy, safeHz) to Box(cx, cy, cz, safeHx, safeHy, safeHz)
        }
    }
    val rawHalfExtents = Vec3(
        ((maxX - minX) * 0.5f).coerceAtLeast(0.02f),
        ((maxY - minY) * 0.5f).coerceAtLeast(0.02f),
        ((maxZ - minZ) * 0.5f).coerceAtLeast(0.02f),
    )
    val localBox = Box(
        (minX + maxX) / 2f,
        (minY + maxY) / 2f,
        (minZ + maxZ) / 2f,
        ((maxX - minX) / 2f).coerceAtLeast(1e-3f),
        ((maxY - minY) / 2f).coerceAtLeast(1e-3f),
        ((maxZ - minZ) / 2f).coerceAtLeast(1e-3f),
    )
    return rawHalfExtents to localBox
}

internal fun cullingLocalHalfExtentsFromBox(
    rawLocalHalfExtents: Vec3,
    localBoundingBox: Box,
): Vec3 {
    val ctr = localBoundingBox.center
    val he = localBoundingBox.halfExtent
    return Vec3(
        maxOf(abs(rawLocalHalfExtents.x), abs(ctr[0]) + abs(he[0])),
        maxOf(abs(rawLocalHalfExtents.y), abs(ctr[1]) + abs(he[1])),
        maxOf(abs(rawLocalHalfExtents.z), abs(ctr[2]) + abs(he[2])),
    )
}

/** Resolves static geometry keys for [WorldRenderer.resolveStaticGeometryKey] and [StaticInstancePool]. */
internal fun resolveStaticGeometryKey(
    o: SimObject,
    meshLod: String?,
    heightmap: Heightmap? = null,
): SharedGeometryKey? {
    if (o.isAvatar) return SharedGeometryKey.AvatarJellyDollSilhouette
    val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
    if (PCode.isFoliage(o.pcode)) {
        val detailTier = MeshLod.detailFromName(meshLod) ?: 3
        val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
        val terrainKey = if (heightmap != null) FoliageMeshGenerator.terrainConformanceKey(o, heightmap) else 0L
        return SharedGeometryKey.Foliage(o.pcode, species, detailTier, mask, terrainKey)
    }
    val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
    val s = o.sculpt
    return if (s != null) {
        if (s.kind == SculptKind.MESH) {
            val lod = meshLod ?: return null
            SharedGeometryKey.Mesh(s.assetId, lod, mask, planarKey)
        } else {
            SharedGeometryKey.Sculpt(s.assetId, s.type, mask, MeshLod.sculptGridForLodName(meshLod), planarKey)
        }
    } else {
        SharedGeometryKey.Prim(
            o.params,
            mask,
            MeshLod.primDetailForLodName(meshLod),
            planarKey,
        )
    }
}

/**
 * Pure-Kotlin geometry/material cache signature backing [WorldRenderer.signature].
 * Includes [attachmentPoint] so moving an attachment between slots invalidates cached render state.
 */
fun computeWorldObjectSignature(
    o: SimObject,
    meshLod: String? = null,
    ownerKey: Long = 0L,
    attachmentPoint: Int = 0,
    gpuSkinningEnabled: Boolean = false,
    cpuSkinRequired: Boolean = false,
    pbrOverridesHash: Int = 0,
    animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
    foliageTerrainKey: Long = 0L,
    isJellyDolled: Boolean = false,
): Int {
    // System avatars keep a stable entity signature across appearance changes; baked textures
    // and BoM hiding update in-place inside refreshTextures without reallocating vertex buffers.
    // JellyDoll state IS included so transitioning between full-detail and silhouette triggers
    // clean renderable replacement.
    if (o.isAvatar) {
        val gpuFlag = if (gpuSkinningEnabled) 1 else 0
        val jellyFlag = if (isJellyDolled) 2 else 0
        return 0x41564154 xor gpuFlag xor jellyFlag
    }
    var h = o.params.hashCode()
    h = h * 31 + o.pcode
    h = h * 31 + (o.treeSpecies ?: -1)
    h = h * 31 + foliageTerrainKey.hashCode()
    h = h * 31 + ownerKey.hashCode()
    h = h * 31 + attachmentPoint
    h = h * 31 + animeshRootLocalId.hashCode()
    h = h * 31 + (o.sculpt?.assetId?.hashCode() ?: 0)
    h = h * 31 + (o.sculpt?.type ?: 0)
    h = h * 31 + Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
    h = h * 31 + (PlanarUvProjector.cacheKey(o.textures, o.scale)?.hashCode() ?: 0)
    h = h * 31 + (meshLod?.hashCode() ?: 0)
    val te = o.textures
    if (te != null) {
        h = h * 31 + te.default.hashCode()
        for (f in te.explicitFaces.sorted()) h = h * 31 + f * 7 + te.face(f).hashCode()
    }
    // Per-face PBR overrides (design §6, step 3a): a 0x4175 message bumps the scene
    // version, and the changed override map must rebuild the cached Drawn.
    h = h * 31 + pbrOverridesHash
    // Per-face base material ids (design §6, step 3b): a Full update replaces the
    // object with new ids, so the cached Drawn must rebuild to re-resolve them.
    h = h * 31 + o.materialIds.hashCode()
    // Re-evaluate rigged meshes if GPU skinning is toggled or a face fell back to CPU skinning.
    if (o.sculpt?.kind == SculptKind.MESH) {
        h = h * 31 + if (gpuSkinningEnabled) 1 else 0
        h = h * 31 + if (cpuSkinRequired) 1 else 0
    }
    // Texture animation transitions a prim between shared (0L) and per-object isolated materials.
    h = h * 31 + textureAnimSignaturePart(o.textureAnim)
    return h
}

/**
 * Resolved Filament `View` anti-aliasing configuration derived solely from
 * [WorldRenderOptimization.QualityPostOptionsProfile] (keeping FXAA, TAA, and MSAA mutually
 * exclusive) with power/thermal/tier throttling guards.
 */
internal data class ResolvedWorldViewAntiAliasing(
    val fxaaEnabled: Boolean,
    val taaEnabled: Boolean,
    val taaUpscalingFactor: Float,
    val taaMotionVectorsEnabled: Boolean = false,
    val taaFeedback: Float = WorldRenderOptimization.DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS,
    val msaaEnabled: Boolean,
    val msaaSampleCount: Int,
    val msaaCustomResolve: Boolean = false,
    val taaPlan: FilamentTaaQualityPlan = FilamentTaaQualityPlan.DISABLED,
) {
    val taaPreventFlickering: Boolean
        get() = taaPlan.preventFlickering

    val taaBoxType: FilamentTaaBoxType
        get() = taaPlan.boxType

    val taaVarianceGamma: Float
        get() = taaPlan.varianceGamma

    val taaDepthDisocclusion: Boolean
        get() = taaPlan.depthDisocclusion

    val taaSharpness: Float
        get() = taaPlan.sharpness
}

/**
 * Resolve Filament `View` anti-aliasing options (`FXAA`, `TAA`, `MSAA`) for [WorldRenderer]
 * using [WorldRenderOptimization.resolveQualityPostOptions] as the single anti-aliasing owner.
 */
internal fun resolveWorldViewAntiAliasing(
    profile: WorldRenderOptimization.QualityPostOptionsProfile,
    powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    postProcessingSupported: Boolean = true,
): ResolvedWorldViewAntiAliasing {
    val throttled = !powerPolicy.allowHighViewQuality ||
        !RenderTierPolicy.forTier(deviceTier).allowHeavyPostAndAa
    val taaEnabled = !throttled && profile.taaEnabled
    val taaMotionVectorsEnabled = taaEnabled && profile.taaMotionVectorsEnabled
    val taaPlan = if (taaEnabled) {
        val basePlan = if (profile.taaPlan.enabled) {
            profile.taaPlan
        } else {
            FilamentTaaQualityPlan(
                enabled = true,
                feedback = profile.taaFeedback,
                upscaling = profile.taaUpscalingFactor,
                preventFlickering = true,
                boxType = FilamentTaaBoxType.AABB_VARIANCE,
                varianceGamma = FilamentRenderPolicy.HIGH_TAA_VARIANCE_GAMMA,
                depthDisocclusion = false,
                sharpness = if (profile.taaUpscalingFactor > WorldRenderOptimization.DISABLED_TAA_UPSCALING_FACTOR) {
                    FilamentRenderPolicy.TAA_UPSCALING_SHARPNESS
                } else {
                    FilamentRenderPolicy.TAA_NATIVE_SHARPNESS
                },
            )
        }
        val effectiveFeedback = if (taaMotionVectorsEnabled) {
            basePlan.feedback
        } else {
            WorldRenderOptimization.DEFAULT_TAA_FEEDBACK_WITHOUT_MOTION_VECTORS
        }
        basePlan.copy(
            enabled = true,
            feedback = effectiveFeedback,
            upscaling = profile.taaUpscalingFactor,
        )
    } else {
        FilamentTaaQualityPlan.DISABLED
    }
    val msaaSampleCount = if (throttled) 1 else profile.msaaSampleCount.coerceAtLeast(1)
    val msaaCustomResolve = msaaSampleCount > 1 &&
        deviceTier == DeviceTier.HIGH_END &&
        !throttled &&
        postProcessingSupported
    return ResolvedWorldViewAntiAliasing(
        fxaaEnabled = profile.fxaaEnabled,
        taaEnabled = taaPlan.enabled,
        taaUpscalingFactor = taaPlan.upscaling,
        taaMotionVectorsEnabled = taaMotionVectorsEnabled,
        taaFeedback = taaPlan.feedback,
        msaaEnabled = msaaSampleCount > 1,
        msaaSampleCount = msaaSampleCount,
        msaaCustomResolve = msaaCustomResolve,
        taaPlan = taaPlan,
    )
}

internal fun FilamentTaaBoxType.toFilamentBoxType(): View.TemporalAntiAliasingOptions.BoxType = when (this) {
    FilamentTaaBoxType.AABB -> View.TemporalAntiAliasingOptions.BoxType.AABB
    FilamentTaaBoxType.AABB_VARIANCE -> View.TemporalAntiAliasingOptions.BoxType.AABB_VARIANCE
}

internal fun FilamentQualityLevel.toFilamentViewQualityLevel(): View.QualityLevel = when (this) {
    FilamentQualityLevel.LOW -> View.QualityLevel.LOW
    FilamentQualityLevel.MEDIUM -> View.QualityLevel.MEDIUM
    FilamentQualityLevel.HIGH -> View.QualityLevel.HIGH
    FilamentQualityLevel.ULTRA -> View.QualityLevel.ULTRA
}

internal fun FilamentDithering.toFilamentViewDithering(): View.Dithering = when (this) {
    FilamentDithering.NONE -> View.Dithering.NONE
    FilamentDithering.TEMPORAL -> View.Dithering.TEMPORAL
}

/**
 * Apply resolved HDR color buffer precision (`View.RenderQuality.hdrColorBuffer`) and
 * `View.Dithering` to any Filament [View] across the main world renderer and secondary 3D views.
 */
internal fun applyFilamentViewBufferAndDithering(
    view: View,
    hdrColorBufferQuality: FilamentQualityLevel,
    dithering: FilamentDithering,
) {
    val renderQuality = View.RenderQuality()
    renderQuality.hdrColorBuffer = hdrColorBufferQuality.toFilamentViewQualityLevel()
    view.renderQuality = renderQuality
    view.dithering = dithering.toFilamentViewDithering()
}

/**
 * Resolve Filament `View.RenderQuality.hdrColorBuffer` precision for [WorldRenderer] with
 * tier, software-GL, and power/thermal throttling guards (`LOW` when post-processing is
 * unsupported, `MEDIUM` = 32-bit `R11F_G11F_B10F`, `HIGH` = 64-bit `RGBA16F`), while honoring
 * lower quality requests from [viewQuality] and [profile].
 */
internal fun resolveWorldViewHdrColorBufferQuality(
    viewQuality: FilamentViewQualityPlan,
    profile: WorldRenderOptimization.QualityPostOptionsProfile,
    powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    postProcessingSupported: Boolean = true,
): FilamentQualityLevel {
    val baseline = FilamentRenderPolicy.resolveViewBufferAndDithering(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        reducedQuality = !powerPolicy.allowHighViewQuality,
    ).hdrColorBufferQuality
    if (baseline != FilamentQualityLevel.HIGH) {
        return baseline
    }
    return if (profile.hdrColorBufferQuality >= FilamentQualityLevel.HIGH) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.MEDIUM
    }
}

/**
 * Resolved Filament 1.81.1 `View.AmbientOcclusionOptions` configuration for [WorldRenderer],
 * including bilateral upsampling, bent normals, and conservative mobile SSCT contact-shadow defaults.
 */
internal data class ResolvedWorldViewSsaoOptions(
    val enabled: Boolean,
    val resolution: Float,
    val radius: Float,
    val intensity: Float,
    val bilateralThreshold: Float,
    val quality: FilamentQualityLevel,
    val upsampling: FilamentQualityLevel,
    val bentNormals: Boolean,
    val ssctEnabled: Boolean,
    val ssctLightConeRad: Float = DEFAULT_SSCT_LIGHT_CONE_RAD,
    val ssctShadowDistance: Float = DEFAULT_SSCT_SHADOW_DISTANCE,
    val ssctContactDistanceMax: Float = DEFAULT_SSCT_CONTACT_DISTANCE_MAX,
    val ssctIntensity: Float = DEFAULT_SSCT_INTENSITY,
    val ssctDepthBias: Float = DEFAULT_SSCT_DEPTH_BIAS,
    val ssctDepthSlopeBias: Float = DEFAULT_SSCT_DEPTH_SLOPE_BIAS,
    val ssctSampleCount: Int = DEFAULT_SSCT_SAMPLE_COUNT,
    val ssctRayCount: Int = DEFAULT_SSCT_RAY_COUNT,
) {
    companion object {
        const val DEFAULT_SSCT_LIGHT_CONE_RAD: Float = 0.5f
        const val DEFAULT_SSCT_SHADOW_DISTANCE: Float = 0.25f
        const val DEFAULT_SSCT_CONTACT_DISTANCE_MAX: Float = 0.75f
        const val DEFAULT_SSCT_INTENSITY: Float = 0.65f
        const val DEFAULT_SSCT_DEPTH_BIAS: Float = 0.015f
        const val DEFAULT_SSCT_DEPTH_SLOPE_BIAS: Float = 0.015f
        const val DEFAULT_SSCT_SAMPLE_COUNT: Int = 4
        const val DEFAULT_SSCT_RAY_COUNT: Int = 1
    }
}

fun isHdrSnapshotRenderStateEligible(
    deviceTier: DeviceTier,
    batterySaverActive: Boolean,
    started: Boolean,
    destroyed: Boolean,
    viewportWidth: Int,
    viewportHeight: Int,
    stereoPreviewEnabled: Boolean,
    cubemapCaptureActive: Boolean,
    externalDisplayOnlyMode: Boolean,
    externalViewportWidth: Int = viewportWidth,
    externalViewportHeight: Int = viewportHeight,
    sdkInt: Int = Build.VERSION.SDK_INT,
    thermalProtectionActive: Boolean = false,
): Boolean {
    if (
        !SnapshotCapture.isUltraHdrSupported(
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverActive,
            sdkInt = sdkInt,
            thermalProtectionActive = thermalProtectionActive,
        )
    ) {
        return false
    }
    val activeWidth = if (externalDisplayOnlyMode) externalViewportWidth else viewportWidth
    val activeHeight = if (externalDisplayOnlyMode) externalViewportHeight else viewportHeight
    if (!started || destroyed || activeWidth <= 0 || activeHeight <= 0) return false
    if (stereoPreviewEnabled || cubemapCaptureActive) return false
    return true
}

/**
 * Resolve the GPU upload [TextureColorSpace] for any prim/mesh/HUD face's base-color texture.
 *
 * All visible color faces — lit, fullbright, HUD, and unlit opaque/mask/blend — upload in
 * [TextureColorSpace.SRGB] so hardware mipmaps filter in linear light, shaders skip redundant
 * per-fragment `pow(2.4)` decoding, and shared color textures occupy a single GPU cache entry.
 */
internal fun resolveBaseColorSpaceForFace(
    hud: Boolean,
    fullbright: Boolean,
    glow: Float,
    allowLitBlend: Boolean,
    faceAlpha: Float,
    isBom: Boolean,
    textureHasAlpha: Boolean,
    textureFullyTransparent: Boolean,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
): TextureColorSpace {
    if (hud || fullbright || pbr?.unlit == true) return TextureColorSpace.SRGB
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = false,
        faceAlpha = faceAlpha,
        isBom = isBom,
        textureHasAlpha = textureHasAlpha,
        textureFullyTransparent = textureFullyTransparent,
        pbrAlphaMode = pbr?.alphaMode,
        pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
        legacyAlphaMode = legacyMat?.diffuseAlphaMode,
        legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
    )
    return when (
        WorldRenderOptimization.selectFilamentFaceShader(
            resolvedAlpha = resolvedAlpha,
            fullbright = false,
            glow = glow,
            hud = false,
            allowLitBlend = allowLitBlend,
            isUnlit = pbr?.unlit == true,
        )
    ) {
        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
        WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
        WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
        WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
        WorldRenderOptimization.FilamentFaceShader.HIDDEN,
        -> TextureColorSpace.SRGB
    }
}

/**
 * Resolve Filament `View.AmbientOcclusionOptions` for [WorldRenderer] with bilateral upsampling
 * on half-resolution presets, bent normals on unthrottled High+ presets, and conservative SSCT
 * contact shadows on unthrottled High-Ultra/Ultra presets on non-constrained tiers.
 */
internal fun resolveWorldViewSsaoOptions(
    viewQuality: FilamentViewQualityPlan,
    profile: WorldRenderOptimization.QualityPostOptionsProfile,
    powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    directionalContactShadowsActive: Boolean = false,
): ResolvedWorldViewSsaoOptions {
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val throttled = !powerPolicy.allowHighViewQuality || !tierPolicy.allowHeavyPostAndAa
    val enabled = !throttled && profile.ssaoEnabled
    if (!enabled) {
        return ResolvedWorldViewSsaoOptions(
            enabled = false,
            resolution = 0.5f,
            radius = profile.ssaoRadius,
            intensity = 0f,
            bilateralThreshold = profile.ssaoBilateralThreshold,
            quality = FilamentQualityLevel.LOW,
            upsampling = FilamentQualityLevel.LOW,
            bentNormals = false,
            ssctEnabled = false,
        )
    }
    val quality = when {
        profile.ssaoQuality == SsaoQuality.HIGH && deviceTier == DeviceTier.HIGH_END -> FilamentQualityLevel.ULTRA
        profile.ssaoQuality == SsaoQuality.HIGH -> FilamentQualityLevel.HIGH
        profile.ssaoQuality == SsaoQuality.MEDIUM -> FilamentQualityLevel.MEDIUM
        else -> FilamentQualityLevel.LOW
    }
    val upsampling = if (profile.ssaoResolution < 1.0f) {
        FilamentQualityLevel.HIGH
    } else {
        FilamentQualityLevel.LOW
    }
    val bentNormals = profile.ssaoBentNormals
    val ssctEnabled = profile.ssaoSsctEnabled &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !directionalContactShadowsActive
    return ResolvedWorldViewSsaoOptions(
        enabled = true,
        resolution = profile.ssaoResolution,
        radius = profile.ssaoRadius,
        intensity = profile.ssaoIntensity,
        bilateralThreshold = profile.ssaoBilateralThreshold,
        quality = quality,
        upsampling = upsampling,
        bentNormals = bentNormals,
        ssctEnabled = ssctEnabled,
    )
}

/**
 * Resolve Filament's world-space `AmbientOcclusionOptions.ssctLightDirection` light-travel vector
 * from `Lighting.lightDir` (which points towards the active sun or moon).
 *
 * Filament 1.81.1 transforms `ssct.lightDirection` into view space and negates it for cone tracing,
 * so it expects the normalized light-travel vector `-lightDir`, matching `LightManager.setDirection`.
 * Falls back to downward Z `(0f, 0f, -1f)` if [lightDir] is short, non-finite, or near zero.
 */
internal fun resolveSsctLightDirection(lightDir: FloatArray): FloatArray {
    if (lightDir.size < 3) {
        return floatArrayOf(0f, 0f, -1f)
    }
    val dx = -lightDir[0].toDouble()
    val dy = -lightDir[1].toDouble()
    val dz = -lightDir[2].toDouble()
    if (!dx.isFinite() || !dy.isFinite() || !dz.isFinite()) {
        return floatArrayOf(0f, 0f, -1f)
    }
    val len = sqrt(dx * dx + dy * dy + dz * dz)
    if (!len.isFinite() || len <= 1e-6) {
        return floatArrayOf(0f, 0f, -1f)
    }
    val nx = (dx / len).toFloat()
    val ny = (dy / len).toFloat()
    val nz = (dz / len).toFloat()
    return floatArrayOf(
        if (nx == 0f) 0f else nx,
        if (ny == 0f) 0f else ny,
        if (nz == 0f) 0f else nz,
    )
}

/**
 * Hysteresis check for SSCT light direction updates so tiny sun/moon drift does not churn
 * `View.ambientOcclusionOptions` while significant movement updates contact shadows promptly.
 */
internal fun shouldUpdateSsctLightDirection(
    applied: FloatArray?,
    candidate: FloatArray,
    dotThreshold: Float = 0.999f,
): Boolean {
    if (applied == null || applied.size < 3 || candidate.size < 3) {
        return true
    }
    val dot = applied[0] * candidate[0] + applied[1] * candidate[1] + applied[2] * candidate[2]
    if (!dot.isFinite()) {
        return true
    }
    return dot < dotThreshold
}

/**
 * Pure-Kotlin helper returning the current [LegacyMaterialFetcher.completionVersion], or `0L` when
 * legacy material fetching is disabled (null fetcher).
 */
internal fun resolveLegacyMaterialCompletionVersion(
    legacyMaterialFetcher: LegacyMaterialFetcher?,
): Long = legacyMaterialFetcher?.completionVersion ?: 0L

/**
 * Pure-Kotlin helper reporting whether [legacyMaterialFetcher] has queued or in-flight requests.
 */
internal fun hasPendingLegacyMaterials(
    legacyMaterialFetcher: LegacyMaterialFetcher?,
): Boolean = (legacyMaterialFetcher?.pending ?: 0) > 0

/**
 * Returns `true` when [textureId] matches a non-null, non-[FaceAppearance.NULL_ID] viewer-local
 * Shared Media UUID ([SimObject.mediaTextureIds]).
 */
internal fun isSyntheticMediaTextureId(
    textureId: UUID?,
    mediaId: UUID?,
): Boolean {
    val sanitizedMediaId = mediaId?.takeUnless { it == FaceAppearance.NULL_ID } ?: return false
    return textureId == sanitizedMediaId
}

/**
 * Returns the sanitized viewer-local Shared Media UUID from [mediaId] only when [getResidentMedia]
 * finds a resident GPU media frame. When Shared Media is idle, disabled, out of the active WebView
 * pool, or evicted, this returns `null` so `effectiveBaseColorTexture` and `effectiveSlotTexture`
 * fall back to the face's diffuse or PBR texture (matching the official viewer's `switchTexture`
 * behavior).
 */
internal inline fun <T> resolveResidentMediaTextureId(
    mediaId: UUID?,
    getResidentMedia: (UUID) -> T?,
): UUID? {
    val sanitizedMediaId = mediaId?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
    return if (getResidentMedia(sanitizedMediaId) != null) sanitizedMediaId else null
}

/**
 * Resolve a Filament prim face texture slot (base color or PBR emissive).
 *
 * Synthetic Shared Media UUIDs from [SimObject.mediaTextureIds] are looked up via
 * [getResidentMedia] and never call [getTexture] or [enqueuePriority] when no media frame has
 * arrived yet. Ordinary asset UUIDs continue normal [getTexture] and [enqueuePriority] fetching.
 */
internal inline fun <T> resolveFilamentFaceTextureSlot(
    textureId: UUID?,
    mediaId: UUID?,
    getResidentMedia: (UUID) -> T?,
    getTexture: (UUID) -> T?,
    isPreviewMip: (T) -> Boolean,
    enqueuePriority: (UUID) -> Unit,
): T? {
    if (textureId == null) return null
    if (isSyntheticMediaTextureId(textureId, mediaId)) {
        return getResidentMedia(textureId)
    }
    val res = getTexture(textureId)
    if (res == null || isPreviewMip(res)) {
        enqueuePriority(textureId)
    }
    return res
}

/**
 * Compute the desired pending texture UUID to record in a face's `desiredBase`/`desiredEmissive`
 * slot. Synthetic Shared Media UUIDs never stay pending while awaiting their first media frame so
 * [HudSyncGate.hasPendingTextures] does not poll continuously.
 */
internal fun pendingDesiredTextureId(
    textureId: UUID?,
    isMedia: Boolean,
    isPending: Boolean,
): UUID? = if (textureId != null && !isMedia && isPending) textureId else null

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
