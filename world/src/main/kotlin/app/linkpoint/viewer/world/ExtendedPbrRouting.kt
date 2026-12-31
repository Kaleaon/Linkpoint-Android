package app.linkpoint.viewer.world

import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Engine
import com.google.android.filament.Material

internal const val MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED = "prim_lit_ext_fl2_instanced"
internal const val MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED = "prim_lit_ext_fl2_mask_instanced"

/**
 * Result of routing an extended PBR face between Feature Level 2 (`prim_lit_ext_fl2*`, which
 * declares `uAnisotropyMap`, `uLocalProbeMap`, and `uProjMap` simultaneously within FL2's
 * 16-sampler budget) and the Feature Level 1 9-sampler fallback variants (`prim_lit_ext_proj*`,
 * `prim_lit_ext_probe*`, `prim_lit_ext*`).
 */
internal data class ExtendedPbrRoutingSelection<T>(
    val useExtendedPbr: Boolean,
    val useExtendedPbrFl2: Boolean,
    val useExtendedPbrProj: Boolean,
    val useExtendedPbrProbe: Boolean,
    val selectedMaterial: T?,
    val selectedTwoPass: Boolean,
    val effectiveLocalProbeId: Long,
)

/**
 * Pure-Kotlin extended PBR routing policy.
 *
 * Routes to the FL2 variant when [wantsExtendedPbr] and [supportsFeatureLevel2] hold and the
 * material needs anisotropy alongside a local box probe or spotlight projector (or both a local
 * probe and a projector simultaneously). When FL2 is unsupported or unavailable, falls back
 * cleanly to the existing FL1 9-sampler routing (`proj` -> `probe` -> base `ext`) with zero
 * FL1 sampler-limit regressions.
 */
internal fun <T> resolveExtendedPbrRouting(
    wantsExtendedPbr: Boolean,
    supportsFeatureLevel2: Boolean,
    hasAnisotropyMap: Boolean,
    hasActiveProjector: Boolean,
    localProbeId: Long,
    useTwoPass: Boolean,
    resolveFl2Material: (useTwoPass: Boolean) -> T?,
    resolveProjMaterial: (useTwoPass: Boolean) -> T?,
    extendedProbeMaterial: T?,
    extendedProbeIsTwoPass: Boolean,
    extendedMaterial: T?,
    extendedIsTwoPass: Boolean,
): ExtendedPbrRoutingSelection<T> {
    if (!wantsExtendedPbr) {
        return ExtendedPbrRoutingSelection(
            useExtendedPbr = false,
            useExtendedPbrFl2 = false,
            useExtendedPbrProj = false,
            useExtendedPbrProbe = false,
            selectedMaterial = null,
            selectedTwoPass = false,
            effectiveLocalProbeId = localProbeId,
        )
    }

    val hasLocalProbe = localProbeId != 0L
    val needsFl2 = supportsFeatureLevel2 && (
        (hasAnisotropyMap && (hasActiveProjector || hasLocalProbe)) ||
            (hasActiveProjector && hasLocalProbe)
        )
    if (needsFl2) {
        val twoPassFl2 = if (useTwoPass) resolveFl2Material(true) else null
        val singlePassFl2 = if (twoPassFl2 == null) resolveFl2Material(false) else null
        val fl2Material = twoPassFl2 ?: singlePassFl2
        if (fl2Material != null) {
            return ExtendedPbrRoutingSelection(
                useExtendedPbr = true,
                useExtendedPbrFl2 = true,
                useExtendedPbrProj = false,
                useExtendedPbrProbe = false,
                selectedMaterial = fl2Material,
                selectedTwoPass = twoPassFl2 != null,
                effectiveLocalProbeId = localProbeId,
            )
        }
    }

    val twoPassExtendedProj = if (!hasAnisotropyMap && hasActiveProjector && useTwoPass) {
        resolveProjMaterial(true)
    } else {
        null
    }
    val singlePassExtendedProj = if (!hasAnisotropyMap && hasActiveProjector && twoPassExtendedProj == null) {
        resolveProjMaterial(false)
    } else {
        null
    }
    val extendedProjMaterial = twoPassExtendedProj ?: singlePassExtendedProj
    val useExtendedPbrProj = extendedProjMaterial != null
    val useExtendedPbrProbe = !useExtendedPbrProj && !hasAnisotropyMap && extendedProbeMaterial != null
    val useExtendedPbr = useExtendedPbrProj || useExtendedPbrProbe || extendedMaterial != null
    val selectedMaterial = when {
        useExtendedPbrProj -> extendedProjMaterial
        useExtendedPbrProbe -> extendedProbeMaterial
        useExtendedPbr -> extendedMaterial
        else -> null
    }
    val selectedTwoPass = when {
        !useTwoPass -> false
        useExtendedPbrProj -> twoPassExtendedProj != null
        useExtendedPbrProbe -> extendedProbeIsTwoPass
        useExtendedPbr -> extendedIsTwoPass
        else -> false
    }
    val effectiveLocalProbeId = if (useExtendedPbr && !useExtendedPbrProbe) 0L else localProbeId
    return ExtendedPbrRoutingSelection(
        useExtendedPbr = useExtendedPbr,
        useExtendedPbrFl2 = false,
        useExtendedPbrProj = useExtendedPbrProj,
        useExtendedPbrProbe = useExtendedPbrProbe,
        selectedMaterial = selectedMaterial,
        selectedTwoPass = selectedTwoPass,
        effectiveLocalProbeId = effectiveLocalProbeId,
    )
}

internal fun Materials.supportsFeatureLevel2(): Boolean = try {
    engine.activeFeatureLevel >= Engine.FeatureLevel.FEATURE_LEVEL_2
} catch (_: Throwable) {
    false
}

internal fun Materials.resolveExtendedFl2Material(
    cacheKind: Materials.CacheKind,
    useTwoPass: Boolean = false,
): Material? {
    if (!supportsFeatureLevel2()) return null
    val (assetName, gateMaterialName) = when (cacheKind) {
        Materials.CacheKind.LIT ->
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2 to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2

        Materials.CacheKind.LIT_MASKED ->
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK

        Materials.CacheKind.LIT_BLEND -> if (useTwoPass) {
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS
        } else {
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND
        }

        else -> return null
    }
    if (!RenderTierPolicy.forTier(activeDeviceTier).isMaterialEnabled(gateMaterialName)) {
        return null
    }
    return ensureLazyProjectorMaterial(assetName)
}

/**
 * Result of routing a refractive PBR face between Feature Level 2 (`prim_lit_refract_fl2` /
 * `prim_lit_refract_thin_fl2`, which enable `uLocalProbeMap` and `uIblDiffuseSh0..3` at 10 user
 * samplers within FL2's 11-user-sampler / 16-total-sampler budget) and the Feature Level 1
 * 9-sampler fallback variants (`prim_lit_refract` / `prim_lit_refract_thin`).
 */
internal data class RefractRoutingSelection<T>(
    val useRefractFl2: Boolean,
    val selectedMaterial: T?,
    val effectiveLocalProbeId: Long,
)

/**
 * Pure-Kotlin refractive PBR routing policy.
 *
 * Routes to the FL2 refractive variant when [supportsFeatureLevel2] holds and [resolveFl2Material]
 * supplies a material, preserving [localProbeId] for per-probe cubemap and diffuse SH binding.
 * Otherwise falls back cleanly to [fl1Material] with `effectiveLocalProbeId = 0L`.
 */
internal fun <T> resolveRefractRouting(
    thin: Boolean,
    supportsFeatureLevel2: Boolean,
    localProbeId: Long,
    resolveFl2Material: (thin: Boolean) -> T?,
    fl1Material: T?,
): RefractRoutingSelection<T> {
    if (supportsFeatureLevel2) {
        val fl2Material = resolveFl2Material(thin)
        if (fl2Material != null) {
            return RefractRoutingSelection(
                useRefractFl2 = true,
                selectedMaterial = fl2Material,
                effectiveLocalProbeId = localProbeId,
            )
        }
    }
    return RefractRoutingSelection(
        useRefractFl2 = false,
        selectedMaterial = fl1Material,
        effectiveLocalProbeId = 0L,
    )
}

internal fun Materials.resolveRefractFl2Material(thin: Boolean): Material? {
    if (!supportsFeatureLevel2()) return null
    val assetName = if (thin) {
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2
    } else {
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2
    }
    if (!RenderTierPolicy.forTier(activeDeviceTier).isMaterialEnabled(assetName)) {
        return null
    }
    return ensureLazyProjectorMaterial(assetName)
}
