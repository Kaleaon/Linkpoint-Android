package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import com.google.android.filament.*
import java.util.UUID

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
