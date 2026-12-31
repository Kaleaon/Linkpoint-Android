package app.linkpoint.viewer.world

import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.canPackSplitClearcoatTransforms
import app.linkpoint.viewer.world.shared.canPackSplitSheenTransforms
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.util.UUID

internal val BUILD_STUDIO_EXTENDED_PBR_MATERIAL_NAMES: List<String> = listOf(
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
)

private val DEFAULT_BUILD_STUDIO_COLLECTION_FACE_APPEARANCE = FaceAppearance(
    textureId = FaceAppearance.NULL_ID,
    color = floatArrayOf(0.85f, 0.85f, 0.85f, 1f),
    repeatU = 1f,
    repeatV = 1f,
    glow = 0f,
)

/**
 * Returns the ordered list of extended PBR Filament materials (`prim_lit_ext*`) that are enabled
 * by [RenderTierPolicy] for [deviceTier], supported when [allowLit] is `true`, and not yet in
 * [loadedMaterialNames].
 */
internal fun selectBuildStudioExtendedPbrMaterialNames(
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
    loadedMaterialNames: Set<String> = emptySet(),
): List<String> {
    if (!allowLit) return emptyList()
    val policy = RenderTierPolicy.forTier(deviceTier)
    return BUILD_STUDIO_EXTENDED_PBR_MATERIAL_NAMES.filter { name ->
        name !in loadedMaterialNames && policy.isMaterialEnabled(name)
    }
}

/**
 * Returns whether Offline Build Studio can bind extended PBR Filament shaders (`prim_lit_ext*`)
 * for [deviceTier] when lit rendering is supported ([allowLit]).
 */
internal fun isBuildStudioExtendedPbrEnabled(
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
): Boolean = selectBuildStudioExtendedPbrMaterialNames(
    deviceTier = deviceTier,
    allowLit = allowLit,
).isNotEmpty()

/**
 * Returns whether [shader] accepts extended PBR clearcoat, sheen, and anisotropy samplers in
 * Offline Build Studio (`OPAQUE_LIT`, `MASKED_LIT`, and `BLEND_LIT`).
 *
 * `REFRACTIVE_LIT` (`Materials.faceLitRefract`), `UNLIT_*`, and `HIDDEN` shaders do not bind
 * extended PBR samplers.
 */
internal fun shaderSupportsBuildStudioExtendedPbr(
    shader: WorldRenderOptimization.FilamentFaceShader,
): Boolean = when (shader) {
    WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
    WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
    WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
    -> true

    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
    WorldRenderOptimization.FilamentFaceShader.HIDDEN,
    -> false
}

/**
 * Resolves the packed extended PBR texture plan for Offline Build Studio using the same clearcoat,
 * sheen, and anisotropy packing rules as [WorldRendererSceneSyncDelegate.resolveExtendedPbrPlan].
 */
internal fun resolveBuildStudioExtendedPbrPlan(
    pbr: ResolvedPbr?,
    allowExtendedPbr: Boolean = true,
): ExtendedPbrPlan {
    if (pbr == null || !allowExtendedPbr || !pbr.hasExtendedPbrTextures || pbr.legacySpecular != null) {
        return ExtendedPbrPlan()
    }
    val iridId = pbr.textures[TextureSlot.IRIDESCENCE]?.takeUnless { it == FaceAppearance.NULL_ID }
    val iridKhr = if (iridId != null) pbr.transforms[TextureSlot.IRIDESCENCE] else null
    val iridThickId = pbr.textures[TextureSlot.IRIDESCENCE_THICKNESS]?.takeUnless { it == FaceAppearance.NULL_ID }
    val iridThickKhr = if (iridThickId != null) pbr.transforms[TextureSlot.IRIDESCENCE_THICKNESS] else null
    val hasIridescenceMap = iridId != null || iridThickId != null
    val ccId = pbr.textures[TextureSlot.CLEARCOAT]?.takeUnless { it == FaceAppearance.NULL_ID }
    val ccRoughId = pbr.textures[TextureSlot.CLEARCOAT_ROUGHNESS]?.takeUnless { it == FaceAppearance.NULL_ID }
    val ccKhr = pbr.transforms[TextureSlot.CLEARCOAT] ?: TextureTransform()
    val ccRoughKhr = pbr.transforms[TextureSlot.CLEARCOAT_ROUGHNESS] ?: TextureTransform()
    val clearcoatId: UUID?
    val clearcoatKhr: TextureTransform?
    val clearcoatRoughnessId: UUID?
    val clearcoatRoughnessKhr: TextureTransform?
    val clearcoatNeedsPacked: Boolean
    val clearcoatChannelMask: Float
    when {
        ccId != null && ccId == ccRoughId && ccKhr == ccRoughKhr -> {
            clearcoatId = ccId
            clearcoatKhr = ccKhr
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS
        }

        !hasIridescenceMap && ccId != null && ccRoughId != null && canPackSplitClearcoatTransforms(ccKhr, ccRoughKhr) -> {
            clearcoatId = ccId
            clearcoatKhr = ccKhr
            clearcoatRoughnessId = ccRoughId
            clearcoatRoughnessKhr = ccRoughKhr
            clearcoatNeedsPacked = true
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS
        }

        ccId != null -> {
            clearcoatId = ccId
            clearcoatKhr = ccKhr
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT
        }

        ccRoughId != null -> {
            clearcoatId = ccRoughId
            clearcoatKhr = ccRoughKhr
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_ROUGHNESS
        }

        else -> {
            clearcoatId = null
            clearcoatKhr = null
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.NONE
        }
    }
    val ccNormalId = pbr.textures[TextureSlot.CLEARCOAT_NORMAL]?.takeUnless { it == FaceAppearance.NULL_ID }
    val ccNormalKhr = if (ccNormalId != null) pbr.transforms[TextureSlot.CLEARCOAT_NORMAL] else null
    val shColorId = pbr.textures[TextureSlot.SHEEN_COLOR]?.takeUnless { it == FaceAppearance.NULL_ID }
    val shRoughId = pbr.textures[TextureSlot.SHEEN_ROUGHNESS]?.takeUnless { it == FaceAppearance.NULL_ID }
    val shColorKhr = pbr.transforms[TextureSlot.SHEEN_COLOR] ?: TextureTransform()
    val shRoughKhr = pbr.transforms[TextureSlot.SHEEN_ROUGHNESS] ?: TextureTransform()
    val sheenId: UUID?
    val sheenKhr: TextureTransform?
    val sheenRoughnessId: UUID?
    val sheenRoughnessKhr: TextureTransform?
    val sheenNeedsPacked: Boolean
    val sheenChannelMask: Float
    val sheenUsesSrgb: Boolean
    when {
        shColorId != null && shColorId == shRoughId && shColorKhr == shRoughKhr -> {
            sheenId = shColorId
            sheenKhr = shColorKhr
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS
            sheenUsesSrgb = true
        }

        shColorId != null && shRoughId != null && canPackSplitSheenTransforms(shColorKhr, shRoughKhr) -> {
            sheenId = shColorId
            sheenKhr = shColorKhr
            sheenRoughnessId = shRoughId
            sheenRoughnessKhr = shRoughKhr
            sheenNeedsPacked = true
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS
            sheenUsesSrgb = true
        }

        shColorId != null -> {
            sheenId = shColorId
            sheenKhr = shColorKhr
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR
            sheenUsesSrgb = true
        }

        shRoughId != null -> {
            sheenId = shRoughId
            sheenKhr = shRoughKhr
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.SHEEN_ROUGHNESS
            sheenUsesSrgb = false
        }

        else -> {
            sheenId = null
            sheenKhr = null
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.NONE
            sheenUsesSrgb = false
        }
    }
    val anisoId = pbr.textures[TextureSlot.ANISOTROPY]?.takeUnless { it == FaceAppearance.NULL_ID }
    val anisoKhr = if (anisoId != null) pbr.transforms[TextureSlot.ANISOTROPY] else null
    return ExtendedPbrPlan(
        clearcoatId = clearcoatId,
        clearcoatKhr = clearcoatKhr,
        clearcoatRoughnessId = clearcoatRoughnessId,
        clearcoatRoughnessKhr = clearcoatRoughnessKhr,
        clearcoatNeedsPacked = clearcoatNeedsPacked,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalId = ccNormalId,
        clearcoatNormalKhr = ccNormalKhr,
        sheenId = sheenId,
        sheenKhr = sheenKhr,
        sheenRoughnessId = sheenRoughnessId,
        sheenRoughnessKhr = sheenRoughnessKhr,
        sheenNeedsPacked = sheenNeedsPacked,
        sheenChannelMask = sheenChannelMask,
        sheenUsesSrgb = sheenUsesSrgb,
        anisotropyId = anisoId,
        anisotropyKhr = anisoKhr,
        iridescenceId = iridId,
        iridescenceKhr = iridKhr,
        iridescenceThicknessId = iridThickId,
        iridescenceThicknessKhr = iridThickKhr,
    )
}

/**
 * Returns the [TextureColorSpace] required for a bound glTF PBR [TextureSlot] on [deviceTier], or
 * `null` for slots that [OfflineBuildStudioRenderer] does not bind on that tier:
 * - [TextureColorSpace.SRGB] for `BASE_COLOR` and `EMISSIVE` on all tiers, and for `SHEEN_COLOR`
 *   when extended PBR shaders (`prim_lit_ext*`) are enabled for [deviceTier] (`STANDARD` /
 *   `HIGH_END`)
 * - [TextureColorSpace.LINEAR] for `NORMAL`, `METALLIC_ROUGHNESS`, and `OCCLUSION` on all tiers,
 *   and for `CLEARCOAT`, `CLEARCOAT_ROUGHNESS`, `CLEARCOAT_NORMAL`, `SHEEN_ROUGHNESS`, and
 *   `ANISOTROPY` when extended PBR shaders are enabled for [deviceTier] (`STANDARD` / `HIGH_END`)
 * - `null` for all six extended PBR slots on [DeviceTier.CONSTRAINED] (where [RenderTierPolicy]
 *   disables `prim_lit_ext*`) and for [TextureSlot.SPECULAR] on all tiers
 */
internal fun buildStudioColorSpaceForPbrSlot(
    slot: TextureSlot,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): TextureColorSpace? {
    val extendedEnabled = isBuildStudioExtendedPbrEnabled(deviceTier)
    return when (slot) {
        TextureSlot.BASE_COLOR,
        TextureSlot.EMISSIVE,
        -> TextureColorSpace.SRGB

        TextureSlot.NORMAL,
        TextureSlot.METALLIC_ROUGHNESS,
        TextureSlot.OCCLUSION,
        -> TextureColorSpace.LINEAR

        TextureSlot.SHEEN_COLOR -> if (extendedEnabled) TextureColorSpace.SRGB else null

        TextureSlot.CLEARCOAT,
        TextureSlot.CLEARCOAT_ROUGHNESS,
        TextureSlot.CLEARCOAT_NORMAL,
        TextureSlot.SHEEN_ROUGHNESS,
        TextureSlot.ANISOTROPY,
        TextureSlot.IRIDESCENCE,
        TextureSlot.IRIDESCENCE_THICKNESS,
        -> if (extendedEnabled) TextureColorSpace.LINEAR else null

        TextureSlot.SPECULAR,
        TextureSlot.DIFFUSE_TRANSMISSION,
        TextureSlot.DIFFUSE_TRANSMISSION_COLOR,
        -> null
    }
}

private fun isBuildStudioBasePbrSlot(slot: TextureSlot): Boolean = when (slot) {
    TextureSlot.BASE_COLOR,
    TextureSlot.NORMAL,
    TextureSlot.METALLIC_ROUGHNESS,
    TextureSlot.EMISSIVE,
    TextureSlot.OCCLUSION,
    -> true

    TextureSlot.SPECULAR,
    TextureSlot.CLEARCOAT,
    TextureSlot.CLEARCOAT_ROUGHNESS,
    TextureSlot.CLEARCOAT_NORMAL,
    TextureSlot.SHEEN_COLOR,
    TextureSlot.SHEEN_ROUGHNESS,
    TextureSlot.ANISOTROPY,
    TextureSlot.IRIDESCENCE,
    TextureSlot.IRIDESCENCE_THICKNESS,
    TextureSlot.DIFFUSE_TRANSMISSION,
    TextureSlot.DIFFUSE_TRANSMISSION_COLOR,
    -> false
}

/**
 * Collects all non-null texture [UUID]s referenced by renderable prims in [objects] along with the
 * required [TextureColorSpace]s for each UUID, preserving deterministic encounter order.
 *
 * Includes:
 * - Legacy [FaceAppearance] textures ([TextureColorSpace.SRGB])
 * - Base glTF PBR slots (`BASE_COLOR`, `NORMAL`, `METALLIC_ROUGHNESS`, `EMISSIVE`, `OCCLUSION`)
 * - Packed extended glTF PBR slots (`CLEARCOAT`, `CLEARCOAT_ROUGHNESS`, `CLEARCOAT_NORMAL`,
 *   `SHEEN_COLOR`, `SHEEN_ROUGHNESS`, `ANISOTROPY`) via [resolveBuildStudioExtendedPbrPlan] ONLY
 *   when [isBuildStudioExtendedPbrEnabled] is `true` for [deviceTier] / [allowLit] AND the face
 *   shader is `OPAQUE_LIT`, `MASKED_LIT`, or `BLEND_LIT`
 * - Legacy Blinn-Phong [LegacyMaterial] `normMap` and `specMap` textures
 *   ([TextureColorSpace.LINEAR]) for faces without an active glTF PBR base material or override
 *
 * Unbound glTF `SPECULAR` maps, extended PBR maps on [DeviceTier.CONSTRAINED] or on
 * `REFRACTIVE_LIT` / `UNLIT_*` / `HIDDEN` faces, unbound split extended slots, and shadowed legacy
 * maps are excluded so they do not consume GPU texture budget.
 */
internal fun collectActiveBuildStudioTextureColorSpaces(
    objects: Iterable<SimObject>,
    overridesForObject: (Long) -> Map<Int, MaterialOverride>? = { null },
    baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
    legacyMaterialsForObject: (Long) -> Map<Int, LegacyMaterial>? = { null },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    allowLit: Boolean = true,
    allowLitRefraction: Boolean = false,
): LinkedHashMap<UUID, LinkedHashSet<TextureColorSpace>> {
    val active = LinkedHashMap<UUID, LinkedHashSet<TextureColorSpace>>()
    val extendedPbrTierEnabled = isBuildStudioExtendedPbrEnabled(deviceTier = deviceTier, allowLit = allowLit)

    fun record(id: UUID?, colorSpace: TextureColorSpace) {
        if (id == null || id == FaceAppearance.NULL_ID) return
        val spaces = active.getOrPut(id) { LinkedHashSet() }
        val _ = spaces.add(colorSpace)
    }

    for (obj in objects) {
        if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
        val textures = obj.textures
        if (textures != null) {
            record(textures.default.textureId, TextureColorSpace.SRGB)
            for (faceIdx in textures.explicitFaces) {
                record(textures.face(faceIdx).textureId, TextureColorSpace.SRGB)
            }
        }
        val overrides = overridesForObject(obj.localId)
        val matIds = obj.materialIds
        if (matIds.isNotEmpty() || !overrides.isNullOrEmpty()) {
            val faceIndices = LinkedHashSet<Int>(matIds.size + (overrides?.size ?: 0))
            for (idx in matIds.indices) {
                if (matIds[idx] != FaceAppearance.NULL_ID) {
                    val _ = faceIndices.add(idx)
                }
            }
            if (overrides != null) {
                for (faceIdx in overrides.keys) {
                    val _ = faceIndices.add(faceIdx)
                }
            }
            for (faceIdx in faceIndices) {
                val baseId = matIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
                val override = overrides?.get(faceIdx)
                if (baseId == null && override == null) continue
                val baseMat = baseId?.let(baseMaterialLookup)
                val resolved = ResolvedPbr.resolve(baseMat, override)
                for ((slot, texId) in resolved.textures) {
                    if (!isBuildStudioBasePbrSlot(slot)) continue
                    val colorSpace = buildStudioColorSpaceForPbrSlot(slot, deviceTier) ?: continue
                    record(texId, colorSpace)
                }
                if (extendedPbrTierEnabled && resolved.hasExtendedPbrTextures) {
                    val faceApp = textures?.face(faceIdx) ?: DEFAULT_BUILD_STUDIO_COLLECTION_FACE_APPEARANCE
                    val decision = resolveBuildStudioFaceDecision(
                        faceApp = faceApp,
                        textureHasAlpha = false,
                        textureFullyTransparent = false,
                        allowLit = allowLit,
                        pbrAlphaMode = resolved.alphaMode,
                        pbrAlphaCutoff = resolved.alphaCutoff,
                        pbrBaseColorAlpha = resolved.baseColor.getOrElse(3) { 1f },
                        transmissionFactor = resolved.transmissionFactor,
                        allowLitRefraction = allowLitRefraction,
                        isUnlit = resolved.unlit,
                    )
                    if (shaderSupportsBuildStudioExtendedPbr(decision.shader)) {
                        val extPlan = resolveBuildStudioExtendedPbrPlan(
                            pbr = resolved,
                            allowExtendedPbr = true,
                        )
                        record(extPlan.clearcoatId, TextureColorSpace.LINEAR)
                        record(extPlan.clearcoatRoughnessId, TextureColorSpace.LINEAR)
                        record(extPlan.clearcoatNormalId, TextureColorSpace.LINEAR)
                        record(
                            extPlan.sheenId,
                            if (extPlan.sheenUsesSrgb) TextureColorSpace.SRGB else TextureColorSpace.LINEAR,
                        )
                        record(extPlan.sheenRoughnessId, TextureColorSpace.LINEAR)
                        record(extPlan.anisotropyId, TextureColorSpace.LINEAR)
                        record(extPlan.iridescenceId, TextureColorSpace.LINEAR)
                        record(extPlan.iridescenceThicknessId, TextureColorSpace.LINEAR)
                    }
                }
            }
        }
        val legacyMaterials = legacyMaterialsForObject(obj.localId)
        if (!legacyMaterials.isNullOrEmpty()) {
            for ((faceIdx, legacyMat) in legacyMaterials) {
                val hasPbrBase = matIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID } != null
                val hasPbrOverride = overrides?.get(faceIdx) != null
                if (hasPbrBase || hasPbrOverride) continue
                record(legacyMat.normMap, TextureColorSpace.LINEAR)
                record(legacyMat.specMap, TextureColorSpace.LINEAR)
            }
        }
    }
    return active
}

internal data class BuildStudioSplitExtendedPbrKeys(
    val clearcoatKeys: Set<SplitClearcoatKey> = emptySet(),
    val sheenKeys: Set<SplitSheenKey> = emptySet(),
) {
    val isEmpty: Boolean
        get() = clearcoatKeys.isEmpty() && sheenKeys.isEmpty()
}

internal fun collectActiveBuildStudioSplitExtendedPbrKeys(
    objects: Iterable<SimObject>,
    targetMaxDimension: Int,
    overridesForObject: (Long) -> Map<Int, MaterialOverride>? = { null },
    baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    allowLit: Boolean = true,
    allowLitRefraction: Boolean = false,
): BuildStudioSplitExtendedPbrKeys {
    if (!isBuildStudioExtendedPbrEnabled(deviceTier = deviceTier, allowLit = allowLit)) {
        return BuildStudioSplitExtendedPbrKeys()
    }
    val clearcoatKeys = LinkedHashSet<SplitClearcoatKey>()
    val sheenKeys = LinkedHashSet<SplitSheenKey>()
    val dim = targetMaxDimension.coerceAtLeast(1)
    for (obj in objects) {
        if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
        val textures = obj.textures
        val overrides = overridesForObject(obj.localId)
        val matIds = obj.materialIds
        if (matIds.isEmpty() && overrides.isNullOrEmpty()) continue
        val faceIndices = LinkedHashSet<Int>(matIds.size + (overrides?.size ?: 0))
        for (idx in matIds.indices) {
            if (matIds[idx] != FaceAppearance.NULL_ID) {
                val _ = faceIndices.add(idx)
            }
        }
        if (overrides != null) {
            for (faceIdx in overrides.keys) {
                val _ = faceIndices.add(faceIdx)
            }
        }
        for (faceIdx in faceIndices) {
            val baseId = matIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
            val override = overrides?.get(faceIdx)
            if (baseId == null && override == null) continue
            val baseMat = baseId?.let(baseMaterialLookup)
            val resolved = ResolvedPbr.resolve(baseMat, override)
            if (!resolved.hasExtendedPbrTextures) continue
            val faceApp = textures?.face(faceIdx) ?: DEFAULT_BUILD_STUDIO_COLLECTION_FACE_APPEARANCE
            val decision = resolveBuildStudioFaceDecision(
                faceApp = faceApp,
                textureHasAlpha = false,
                textureFullyTransparent = false,
                allowLit = allowLit,
                pbrAlphaMode = resolved.alphaMode,
                pbrAlphaCutoff = resolved.alphaCutoff,
                pbrBaseColorAlpha = resolved.baseColor.getOrElse(3) { 1f },
                transmissionFactor = resolved.transmissionFactor,
                allowLitRefraction = allowLitRefraction,
                isUnlit = resolved.unlit,
            )
            if (!shaderSupportsBuildStudioExtendedPbr(decision.shader)) continue
            val extPlan = resolveBuildStudioExtendedPbrPlan(
                pbr = resolved,
                allowExtendedPbr = true,
            )
            if (extPlan.clearcoatNeedsPacked && extPlan.clearcoatId != null && extPlan.clearcoatRoughnessId != null) {
                val _ = clearcoatKeys.add(
                    SplitClearcoatKey(
                        clearcoatTextureId = extPlan.clearcoatId,
                        clearcoatTransform = extPlan.clearcoatKhr ?: TextureTransform(),
                        clearcoatRoughnessTextureId = extPlan.clearcoatRoughnessId,
                        clearcoatRoughnessTransform = extPlan.clearcoatRoughnessKhr ?: TextureTransform(),
                        targetMaxDimension = dim,
                    ),
                )
            }
            if (extPlan.sheenNeedsPacked && extPlan.sheenId != null && extPlan.sheenRoughnessId != null) {
                val _ = sheenKeys.add(
                    SplitSheenKey(
                        sheenColorTextureId = extPlan.sheenId,
                        sheenColorTransform = extPlan.sheenKhr ?: TextureTransform(),
                        sheenRoughnessTextureId = extPlan.sheenRoughnessId,
                        sheenRoughnessTransform = extPlan.sheenRoughnessKhr ?: TextureTransform(),
                        targetMaxDimension = dim,
                    ),
                )
            }
        }
    }
    return BuildStudioSplitExtendedPbrKeys(
        clearcoatKeys = clearcoatKeys,
        sheenKeys = sheenKeys,
    )
}

/**
 * Collects all non-null texture [UUID]s referenced by renderable prims in [objects], preserving
 * deterministic encounter order.
 */
internal fun collectActiveBuildStudioTextureIds(
    objects: Iterable<SimObject>,
    overridesForObject: (Long) -> Map<Int, MaterialOverride>? = { null },
    baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
    legacyMaterialsForObject: (Long) -> Map<Int, LegacyMaterial>? = { null },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    allowLit: Boolean = true,
    allowLitRefraction: Boolean = false,
): LinkedHashSet<UUID> = LinkedHashSet(
    collectActiveBuildStudioTextureColorSpaces(
        objects = objects,
        overridesForObject = overridesForObject,
        baseMaterialLookup = baseMaterialLookup,
        legacyMaterialsForObject = legacyMaterialsForObject,
        deviceTier = deviceTier,
        allowLit = allowLit,
        allowLitRefraction = allowLitRefraction,
    ).keys,
)

/**
 * Selects up to `DeviceTierDefaults.forTier(deviceTier).maxDrawnObjects` renderable prims for
 * synchronous GPU upload in [OfflineBuildStudioRenderer], always returning them in priority order:
 * 1. Directly selected prims ([selectedLocalIds])
 * 2. Other prims belonging to selected linksets
 * 3. Remaining prims ordered by squared distance from world position to [cameraTarget]
 *
 * Ties within each priority bucket break deterministically by [SimObject.localId] ascending.
 */
internal fun selectBuildStudioPrimsForUpload(
    scene: SceneStore,
    selectedLocalIds: Collection<Long>,
    cameraTarget: Vec3,
    deviceTier: DeviceTier,
    objects: List<SimObject> = scene.snapshot(),
): List<SimObject> {
    val maxPrims = DeviceTierDefaults.forTier(deviceTier).maxDrawnObjects
    if (maxPrims <= 0) return emptyList()

    val renderable = ArrayList<SimObject>(objects.size)
    for (obj in objects) {
        if (!obj.isAvatar && obj.pcode == PCode.PRIM) {
            val _ = renderable.add(obj)
        }
    }
    if (renderable.isEmpty()) return emptyList()

    val selectedSet = HashSet<Long>(selectedLocalIds.size * 2 + 1)
    for (id in selectedLocalIds) {
        val _ = selectedSet.add(id)
    }

    val selectedLinksetIds = HashSet<Long>(selectedSet.size * 2 + 1)
    for (id in selectedSet) {
        val _ = selectedLinksetIds.add(id)
        val obj = scene.get(id) ?: continue
        for (member in scene.linksetMembers(obj)) {
            val _ = selectedLinksetIds.add(member.localId)
        }
    }

    class ScoredPrim(
        val obj: SimObject,
        val priority: Int,
        val distanceSq: Float,
    )

    val scored = ArrayList<ScoredPrim>(renderable.size)
    for (obj in renderable) {
        val priority = when {
            obj.localId in selectedSet -> 0
            obj.localId in selectedLinksetIds -> 1
            else -> 2
        }
        val worldPos = scene.worldTransform(obj)?.first ?: obj.position
        val dx = worldPos.x - cameraTarget.x
        val dy = worldPos.y - cameraTarget.y
        val dz = worldPos.z - cameraTarget.z
        val rawDistSq = dx * dx + dy * dy + dz * dz
        val distSq = if (rawDistSq.isFinite()) rawDistSq else Float.POSITIVE_INFINITY
        val _ = scored.add(ScoredPrim(obj = obj, priority = priority, distanceSq = distSq))
    }

    scored.sortWith(
        compareBy<ScoredPrim> { it.priority }
            .thenBy { it.distanceSq }
            .thenBy { it.obj.localId },
    )

    val limit = minOf(scored.size, maxPrims)
    val result = ArrayList<SimObject>(limit)
    for (i in 0 until limit) {
        val _ = result.add(scored[i].obj)
    }
    return result
}

/**
 * Pure-Kotlin cumulative GPU texture budget, unreferenced eviction, and tier-cap controller for
 * [OfflineBuildStudioRenderer].
 *
 * Tracks resident GPU texture count and decoded byte footprint across multiple load passes against
 * [maxOfflineGpuTexturesForTier] and [DressingRoomTextureBudget.maxDecodedBytes], guaranteeing
 * flush + unbind-before-destroy whenever resident textures are evicted.
 */
internal class BuildStudioTextureBudgetController<T : Any>(
    private val textureCache: DressingRoomTextureCache<T>,
) {
    private val residentBytesByKey = LinkedHashMap<DressingRoomTextureKey, Long>()
    private val residentIdsOrder = LinkedHashSet<UUID>()
    private val textureMetadataMap = LinkedHashMap<UUID, TextureData>()
    private val attemptedIds = LinkedHashSet<UUID>()

    var residentBytes: Long = 0L
        private set

    val residentCount: Int
        get() = textureCache.size

    val colorRequiresShaderSrgbDecode: Boolean
        get() = textureCache.colorRequiresShaderSrgbDecode

    val attemptedTextureIds: Set<UUID>
        get() = attemptedIds

    val textureMetadata: Map<UUID, TextureData>
        get() = textureMetadataMap

    fun colorTexture(id: UUID): T? = textureCache.colorTexture(id)

    fun linearTexture(id: UUID): T? = textureCache.linearTexture(id)

    fun hasAllColorSpaces(
        id: UUID,
        spaces: Set<TextureColorSpace> = DEFAULT_SRGB_COLOR_SPACES,
    ): Boolean {
        val effectiveSpaces = if (spaces.isEmpty()) DEFAULT_SRGB_COLOR_SPACES else spaces
        for (space in effectiveSpaces) {
            if (!textureCache.contains(DressingRoomTextureKey(id, space))) {
                return false
            }
        }
        return true
    }

    fun metadataFor(id: UUID): TextureData? = textureMetadataMap[id]

    fun maxTextureCount(deviceTier: DeviceTier): Int = maxOfflineGpuTexturesForTier(deviceTier)

    fun maxDecodedBytes(deviceTier: DeviceTier): Long = DressingRoomTextureBudget.forDeviceTier(deviceTier).maxDecodedBytes

    fun remainingTextureSlots(deviceTier: DeviceTier): Int = (maxTextureCount(deviceTier) - residentCount).coerceAtLeast(0)

    fun remainingDecodedBytes(deviceTier: DeviceTier): Long = (maxDecodedBytes(deviceTier) - residentBytes).coerceAtLeast(0L)

    /**
     * Evicts any resident GPU texture whose [UUID] is no longer present in [activeTextureIds].
     * Flushes Filament once before unbinding and destroying evicted textures (both sRGB and linear
     * entries for each evicted UUID), and cleans up corresponding metadata and attempted-ID
     * entries. If [flushAndWait] returns `false`, defers eviction and returns `0` without unbinding
     * or destroying resident textures.
     */
    fun evictUnreferenced(
        activeTextureIds: Set<UUID>,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val toEvict = ArrayList<UUID>()
        for (id in residentIdsOrder) {
            if (id !in activeTextureIds) {
                val _ = toEvict.add(id)
            }
        }
        val staleAttempts = attemptedIds.filter { it !in activeTextureIds && it !in residentIdsOrder }
        for (id in staleAttempts) {
            val _ = attemptedIds.remove(id)
        }
        if (toEvict.isEmpty()) return 0

        if (!flushAndWait()) return 0
        for (id in toEvict) {
            val _ = evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    /**
     * Enforces [deviceTier] texture count and decoded byte caps against currently resident GPU
     * textures (e.g. after a runtime downgrade in `drainPendingDeviceTier()`), with flush +
     * unbind-before-destroy. When [prioritizedTextureIds] is non-empty, evicts resident textures
     * absent from [prioritizedTextureIds] first and then lowest-priority entries first (retaining
     * selected and nearest prim textures); when empty, falls back to oldest-inserted eviction
     * order. If [flushAndWait] returns `false`, defers eviction and returns `0` without unbinding
     * or destroying resident textures.
     */
    fun enforceTierCap(
        deviceTier: DeviceTier,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
        prioritizedTextureIds: Iterable<UUID> = emptyList(),
    ): Int {
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        var projectedCount = residentCount
        var projectedBytes = residentBytes
        val evictionCandidates = buildEvictionOrder(prioritizedTextureIds)
        val toEvict = ArrayList<UUID>()
        for (id in evictionCandidates) {
            if (projectedCount <= maxCount && projectedBytes <= maxBytes) break
            var idSlots = 0
            var idBytes = 0L
            for (space in TextureColorSpace.entries) {
                val bytes = residentBytesByKey[DressingRoomTextureKey(id, space)] ?: continue
                idSlots++
                idBytes += bytes
            }
            val _ = toEvict.add(id)
            projectedCount = (projectedCount - idSlots).coerceAtLeast(0)
            projectedBytes = (projectedBytes - idBytes).coerceAtLeast(0L)
        }
        if (toEvict.isEmpty()) return 0

        if (!flushAndWait()) return 0
        for (id in toEvict) {
            val _ = evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    /**
     * Evicts strictly lower-priority resident GPU textures when higher-priority textures in
     * [prioritizedTextureIds] are missing one or more required [TextureColorSpace]s and the
     * [deviceTier] slot cap or decoded byte budget cannot accommodate them.
     *
     * Flushes Filament once before unbinding and destroying evicted textures and clears their
     * metadata and [attemptedTextureIds] entries so they remain reloadable later. Never evicts
     * a resident texture for a missing texture of equal or lower priority. If [flushAndWait]
     * returns `false`, defers eviction and returns `0` without unbinding or destroying resident
     * textures.
     */
    fun evictLowerPriorityForMissing(
        prioritizedTextureIds: Iterable<UUID>,
        deviceTier: DeviceTier,
        requiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap(),
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        if (residentIdsOrder.isEmpty()) return 0
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        if (maxCount <= 0 || maxBytes <= 0L) return 0

        val priorityById = buildPriorityRankMap(prioritizedTextureIds)
        if (priorityById.isEmpty()) return 0

        class MissingEntry(
            val priorityRank: Int,
            val neededSlots: Int,
        )

        val missingEntries = ArrayList<MissingEntry>()
        for ((id, rank) in priorityById) {
            val spaces = requiredColorSpaces[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_COLOR_SPACES
            if (hasAllColorSpaces(id, spaces)) continue
            if (id in attemptedIds && id !in residentIdsOrder) continue
            var neededSlots = 0
            for (space in spaces) {
                if (!textureCache.contains(DressingRoomTextureKey(id, space))) {
                    neededSlots++
                }
            }
            if (neededSlots > 0) {
                val _ = missingEntries.add(MissingEntry(priorityRank = rank, neededSlots = neededSlots))
            }
        }
        if (missingEntries.isEmpty()) return 0

        class ResidentEntry(
            val id: UUID,
            val priorityRank: Int,
            val insertionIndex: Int,
            val residentSlots: Int,
            val residentBytes: Long,
        )

        val residentByLowestPriority = ArrayList<ResidentEntry>(residentIdsOrder.size)
        var insertionIndex = 0
        for (id in residentIdsOrder) {
            var idSlots = 0
            var idBytes = 0L
            for (space in TextureColorSpace.entries) {
                val bytes = residentBytesByKey[DressingRoomTextureKey(id, space)] ?: continue
                idSlots++
                idBytes += bytes
            }
            val _ = residentByLowestPriority.add(
                ResidentEntry(
                    id = id,
                    priorityRank = priorityById[id] ?: Int.MAX_VALUE,
                    insertionIndex = insertionIndex++,
                    residentSlots = idSlots,
                    residentBytes = idBytes,
                ),
            )
        }
        residentByLowestPriority.sortWith(
            compareByDescending<ResidentEntry> { it.priorityRank }
                .thenBy { it.insertionIndex },
        )

        val avgBytesPerSlot = if (residentCount > 0 && residentBytes > 0L) {
            (residentBytes / residentCount.toLong()).coerceAtLeast(1L)
        } else {
            0L
        }

        var projectedCount = residentCount
        var projectedBytes = residentBytes
        var evictionCursor = 0
        val toEvict = ArrayList<UUID>()

        for (missing in missingEntries) {
            val estimatedNeededBytes = if (avgBytesPerSlot > 0L) {
                minOf(avgBytesPerSlot * missing.neededSlots.toLong(), maxBytes)
            } else {
                0L
            }
            while (
                evictionCursor < residentByLowestPriority.size &&
                residentByLowestPriority[evictionCursor].priorityRank > missing.priorityRank &&
                (projectedCount + missing.neededSlots > maxCount || projectedBytes + estimatedNeededBytes > maxBytes)
            ) {
                val victim = residentByLowestPriority[evictionCursor++]
                val _ = toEvict.add(victim.id)
                projectedCount = (projectedCount - victim.residentSlots).coerceAtLeast(0)
                projectedBytes = (projectedBytes - victim.residentBytes).coerceAtLeast(0L)
            }
            if (projectedCount + missing.neededSlots <= maxCount && projectedBytes + estimatedNeededBytes <= maxBytes) {
                projectedCount += missing.neededSlots
                projectedBytes += estimatedNeededBytes
            }
        }

        if (toEvict.isEmpty()) return 0
        if (!flushAndWait()) return 0
        for (id in toEvict) {
            val _ = evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    private fun buildPriorityRankMap(prioritizedTextureIds: Iterable<UUID>): LinkedHashMap<UUID, Int> {
        val priorityById = LinkedHashMap<UUID, Int>()
        var rank = 0
        for (id in prioritizedTextureIds) {
            if (id !in priorityById) {
                priorityById[id] = rank++
            }
        }
        return priorityById
    }

    private fun buildEvictionOrder(prioritizedTextureIds: Iterable<UUID>): List<UUID> {
        val priorityById = buildPriorityRankMap(prioritizedTextureIds)
        if (priorityById.isEmpty()) {
            return residentIdsOrder.toList()
        }
        val indexed = residentIdsOrder.mapIndexed { idx, id -> id to idx }
        return indexed
            .sortedWith(
                compareByDescending<Pair<UUID, Int>> { priorityById[it.first] ?: Int.MAX_VALUE }
                    .thenBy { it.second },
            )
            .map { it.first }
    }

    /**
     * Clears non-resident entries from [attemptedTextureIds] so previously skipped or oversized
     * textures can be retried after a runtime [DeviceTier] upgrade.
     */
    fun clearUnresidentAttempts() {
        val iter = attemptedIds.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in residentIdsOrder) {
                iter.remove()
            }
        }
    }

    /**
     * Removes any resident [UUID] from [attemptedTextureIds] if it now requires an additional
     * [TextureColorSpace] that is not yet uploaded (for example, a texture already loaded in
     * `SRGB` that is subsequently bound to a `LINEAR` normal or metallic-roughness slot).
     */
    fun clearAttemptsForMissingColorSpaces(requiredColorSpaces: Map<UUID, Set<TextureColorSpace>>) {
        for ((id, spaces) in requiredColorSpaces) {
            if (id in residentIdsOrder && !hasAllColorSpaces(id, spaces)) {
                val _ = attemptedIds.remove(id)
            }
        }
    }

    /**
     * Returns active texture IDs that are missing one or more required [TextureColorSpace]s and
     * are not permanently attempted, or an empty list when the cumulative tier count or byte
     * budget is already exhausted.
     */
    fun selectMissingIdsToLoad(
        activeTextureIds: Iterable<UUID>,
        deviceTier: DeviceTier,
        requiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap(),
    ): List<UUID> {
        if (remainingTextureSlots(deviceTier) <= 0 || remainingDecodedBytes(deviceTier) <= 0L) {
            return emptyList()
        }
        val missing = ArrayList<UUID>()
        for (id in activeTextureIds) {
            val spaces = requiredColorSpaces[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_COLOR_SPACES
            if (hasAllColorSpaces(id, spaces)) continue
            if (id in attemptedIds && id !in residentIdsOrder) continue
            val _ = missing.add(id)
        }
        return missing
    }

    fun markAttempted(id: UUID) {
        val _ = attemptedIds.add(id)
    }

    /**
     * Uploads decoded textures to [textureCache] in each required [TextureColorSpace] (`SRGB`,
     * `LINEAR`, or both when reused across slots) while enforcing cumulative [deviceTier] count
     * and decoded byte ceilings. Textures skipped due to exhausted budget are NOT added to
     * [attemptedTextureIds] so they remain eligible once space opens up.
     *
     * Returns the number of GPU texture entries uploaded.
     */
    fun commitDecodedTextures(
        decoded: Map<UUID, TextureData>,
        deviceTier: DeviceTier,
        requiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap(),
        createTexture: (TextureData, Texture.InternalFormat) -> T?,
    ): Int {
        if (decoded.isEmpty()) return 0
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        var uploadedCount = 0
        for ((id, texData) in decoded) {
            val spaces = requiredColorSpaces[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_COLOR_SPACES
            val texBytes = texData.levels.sumOf { it.size.toLong() }
            if (texBytes <= 0L) continue
            var uploadedAnyForId = false
            for (space in spaces) {
                val key = DressingRoomTextureKey(id, space)
                if (textureCache.contains(key)) continue
                if (residentCount >= maxCount || residentBytes + texBytes > maxBytes) {
                    continue
                }
                textureCache.uploadMissing(
                    keys = listOf(key),
                    decoded = mapOf(id to texData),
                    createTexture = createTexture,
                )
                if (textureCache.contains(key)) {
                    residentBytesByKey[key] = texBytes
                    val _ = residentIdsOrder.add(id)
                    residentBytes += texBytes
                    uploadedCount++
                    uploadedAnyForId = true
                }
            }
            if (uploadedAnyForId) {
                textureMetadataMap[id] = TextureData(
                    width = texData.width,
                    height = texData.height,
                    hasAlpha = texData.hasAlpha,
                    levels = emptyList(),
                    isFullyTransparent = texData.isFullyTransparent,
                    isTopDown = texData.isTopDown,
                )
            }
            if (hasAllColorSpaces(id, spaces)) {
                val _ = attemptedIds.add(id)
            }
        }
        return uploadedCount
    }

    /**
     * Evicts any resident GPU textures matching [ids], unbinding each before destruction, and
     * clears their tracked byte counts, ordering, metadata, and attempted-ID entries.
     *
     * Returns the number of GPU texture entries destroyed.
     */
    fun evictIds(
        ids: Iterable<UUID>,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        var evictedCount = 0
        for (id in ids) {
            evictedCount += evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return evictedCount
    }

    /**
     * Evicts all resident GPU textures, unbinding each before destruction, and clears metadata and
     * evicted entries from [attemptedTextureIds].
     */
    fun evictAll(
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val evictedIds = residentIdsOrder.toList()
        textureCache.destroyAll { tex ->
            onBeforeDestroyTexture(tex)
            destroyTexture(tex)
        }
        residentBytesByKey.clear()
        residentIdsOrder.clear()
        residentBytes = 0L
        textureMetadataMap.clear()
        for (id in evictedIds) {
            val _ = attemptedIds.remove(id)
        }
        return evictedIds.size
    }

    /** Drops all CPU-side tracking without touching native GPU handles (abandoned teardown). */
    fun clearCpuOnly() {
        textureCache.clear()
        residentBytesByKey.clear()
        residentIdsOrder.clear()
        residentBytes = 0L
        textureMetadataMap.clear()
        attemptedIds.clear()
    }

    private fun evictSingleIdLocked(
        id: UUID,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val removed = textureCache.remove(id)
        for (tex in removed) {
            onBeforeDestroyTexture(tex)
            destroyTexture(tex)
        }
        var removedBytes = 0L
        for (space in TextureColorSpace.entries) {
            removedBytes += residentBytesByKey.remove(DressingRoomTextureKey(id, space)) ?: 0L
        }
        val _ = residentIdsOrder.remove(id)
        residentBytes = (residentBytes - removedBytes).coerceAtLeast(0L)
        val _ = textureMetadataMap.remove(id)
        val _ = attemptedIds.remove(id)
        return removed.size
    }

    companion object {
        private val DEFAULT_SRGB_COLOR_SPACES: Set<TextureColorSpace> = setOf(TextureColorSpace.SRGB)
    }
}

internal data class BuildStudioTrimResult(
    val completed: Boolean,
    val evictedTextures: Int,
)

/**
 * Shared Filament resource cleanup contract used by [BuildStudioTrimCoordinator] across
 * [OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer].
 */
internal interface FilamentBuildStudioTrimHost<T : Any> {
    fun cancelTextureLoad()
    fun clearSceneGeometry()
    fun flushAndWait(reason: String): Boolean
    fun onBeforeDestroyTexture(texture: T)
    fun destroyTexture(texture: T)
    fun trimMaterials(aggressive: Boolean)
    fun reclaimRetiredMaterials()
    fun clearStagingPool()
    fun clearSessionCaches() = Unit
    fun releaseScratchBuffers() = Unit
    fun markSceneGeometryDirty()
    fun requestPostDrainFrame(fromStoppedHandler: Boolean)
}

/**
 * Reusable Filament-backed [FilamentBuildStudioTrimHost] implementation shared by
 * [OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer].
 */
internal class FilamentEngineBuildStudioTrimHost(
    private val engine: Engine,
    private val logTag: String,
    private val logScope: String,
    private val materialsProvider: () -> Materials?,
    private val stagingBufferPool: DressingRoomStagingBufferPool,
    private val textureLoadQueue: BuildStudioTextureLoadQueue,
    private val onCancelTextureLoadJobs: () -> Unit,
    private val onClearSceneGeometry: () -> Unit,
    private val onReclaimRetiredMaterials: () -> Unit,
    private val onClearSessionCaches: () -> Unit = {},
    private val onMarkSceneGeometryDirty: () -> Unit,
    private val onRequestPostDrainFrame: (fromStoppedHandler: Boolean) -> Unit,
) : FilamentBuildStudioTrimHost<Texture> {
    override fun cancelTextureLoad() {
        textureLoadQueue.clearPendingAndInFlight()
        onCancelTextureLoadJobs()
    }

    override fun clearSceneGeometry() = onClearSceneGeometry()

    override fun flushAndWait(reason: String): Boolean = flushFilamentEngineBounded(
        timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
        flushAndWait = { ns -> engine.flushAndWait(ns) },
        onTimeout = { waitedNanos ->
            Log.w(
                logTag,
                "Filament engine.flushAndWait($waitedNanos ns) timed out during $logScope $reason; deferring teardown",
            )
        },
    )

    override fun onBeforeDestroyTexture(texture: Texture) {
        materialsProvider()?.onBeforeDestroyTexture(texture, null)
    }

    override fun destroyTexture(texture: Texture) = engine.destroyTexture(texture)

    override fun trimMaterials(aggressive: Boolean) {
        materialsProvider()?.trimCaches(aggressive = aggressive)
    }

    override fun reclaimRetiredMaterials() = onReclaimRetiredMaterials()

    override fun clearStagingPool() = stagingBufferPool.clear()

    override fun clearSessionCaches() = onClearSessionCaches()

    override fun releaseScratchBuffers() = Geometry.releaseScratchBuffers()

    override fun markSceneGeometryDirty() = onMarkSceneGeometryDirty()

    override fun requestPostDrainFrame(fromStoppedHandler: Boolean) = onRequestPostDrainFrame(fromStoppedHandler)
}

/**
 * Pure-Kotlin coordinator for memory-trim eviction, GPU cache flushes, and lazy post-trim texture
 * reload across [OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer].
 */
internal class BuildStudioTrimCoordinator<T : Any>(
    private val textureController: BuildStudioTextureBudgetController<T>,
) {
    @Volatile
    var texturesEvictedByTrim: Boolean = false
        private set

    fun executeNormalTrim(
        host: FilamentBuildStudioTrimHost<T>,
        aggressive: Boolean = false,
        fromStoppedHandler: Boolean = false,
        flushReason: String = "memory trim",
    ): BuildStudioTrimResult {
        host.cancelTextureLoad()
        if (!host.flushAndWait(flushReason)) {
            host.clearStagingPool()
            host.clearSessionCaches()
            host.releaseScratchBuffers()
            return BuildStudioTrimResult(completed = false, evictedTextures = 0)
        }
        host.clearSceneGeometry()
        val evictedCount = textureController.evictAll(
            onBeforeDestroyTexture = host::onBeforeDestroyTexture,
            destroyTexture = host::destroyTexture,
        )
        host.trimMaterials(aggressive = aggressive)
        host.reclaimRetiredMaterials()
        host.clearStagingPool()
        host.clearSessionCaches()
        host.releaseScratchBuffers()
        if (evictedCount > 0) {
            texturesEvictedByTrim = true
        }
        host.markSceneGeometryDirty()
        host.requestPostDrainFrame(fromStoppedHandler = fromStoppedHandler)
        return BuildStudioTrimResult(completed = true, evictedTextures = evictedCount)
    }

    /**
     * Executes a pending memory trim for [tier] through [host], synchronizes [textureLoadQueue]
     * with remaining attempted texture IDs, runs [onAggressiveTrimCompleted] if an aggressive
     * recoverable trim succeeded, and updates [trimDispatcher] retries based on completion.
     */
    fun drainTrim(
        tier: MemoryTrimTier,
        host: FilamentBuildStudioTrimHost<T>,
        textureLoadQueue: BuildStudioTextureLoadQueue,
        trimDispatcher: RenderThreadTrimDispatcher,
        fromStoppedHandler: Boolean = false,
        onAggressiveTrimCompleted: () -> Unit = {},
    ): BuildStudioTrimResult {
        val result = executeNormalTrim(
            host = host,
            aggressive = tier.isAggressive,
            fromStoppedHandler = fromStoppedHandler,
            flushReason = "memory trim ($tier)",
        )
        if (result.completed && tier.isAggressive) {
            onAggressiveTrimCompleted()
        }
        textureLoadQueue.retainAttempted(textureController.attemptedTextureIds)
        if (!result.completed) {
            val _ = trimDispatcher.scheduleRetry(tier)
        } else {
            trimDispatcher.resetRetries()
        }
        return result
    }

    /**
     * Executes a GPU cache invalidation flush (triggered by active-grid or bucket cache clears)
     * on the owning render thread.
     *
     * When [flushTextures] is true, waits for bounded Filament engine flush before destroying
     * uploaded GPU textures and returns `completed = false` on timeout so the caller can re-arm
     * its coalescing flush signal without leaking or tearing down live textures prematurely.
     */
    fun executeGpuCacheFlush(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        host: FilamentBuildStudioTrimHost<T>,
        fromStoppedHandler: Boolean = false,
        flushReason: String = "GPU cache flush",
    ): BuildStudioTrimResult {
        if (!flushTextures && !flushGeometry) {
            return BuildStudioTrimResult(completed = true, evictedTextures = 0)
        }
        host.cancelTextureLoad()
        if (flushTextures) {
            if (!host.flushAndWait(flushReason)) {
                host.clearStagingPool()
                host.clearSessionCaches()
                host.releaseScratchBuffers()
                return BuildStudioTrimResult(completed = false, evictedTextures = 0)
            }
            host.clearSceneGeometry()
            val evictedCount = textureController.evictAll(
                onBeforeDestroyTexture = host::onBeforeDestroyTexture,
                destroyTexture = host::destroyTexture,
            )
            host.trimMaterials(aggressive = false)
            host.reclaimRetiredMaterials()
            host.clearStagingPool()
            host.clearSessionCaches()
            host.releaseScratchBuffers()
            texturesEvictedByTrim = true
            host.markSceneGeometryDirty()
            host.requestPostDrainFrame(fromStoppedHandler = fromStoppedHandler)
            return BuildStudioTrimResult(completed = true, evictedTextures = evictedCount)
        }
        host.clearSceneGeometry()
        host.trimMaterials(aggressive = false)
        host.reclaimRetiredMaterials()
        host.clearStagingPool()
        host.clearSessionCaches()
        host.releaseScratchBuffers()
        texturesEvictedByTrim = true
        host.markSceneGeometryDirty()
        host.requestPostDrainFrame(fromStoppedHandler = fromStoppedHandler)
        return BuildStudioTrimResult(completed = true, evictedTextures = 0)
    }

    /**
     * Consumes and drains any pending GPU cache flush signal through [host], synchronizing
     * [textureLoadQueue], re-queueing the signal on timeout, and invoking [onFlushResult] so
     * callers can apply renderer-specific stopped-state retry policy.
     */
    fun drainGpuCacheFlush(
        pendingSignal: PendingGpuCacheFlushSignal,
        host: FilamentBuildStudioTrimHost<T>,
        textureLoadQueue: BuildStudioTextureLoadQueue,
        fromStoppedHandler: Boolean = false,
        onFlushResult: (completed: Boolean) -> Unit = {},
    ): BuildStudioTrimResult? {
        val request = pendingSignal.consume() ?: return null
        val result = executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            host = host,
            fromStoppedHandler = fromStoppedHandler,
        )
        textureLoadQueue.retainAttempted(textureController.attemptedTextureIds)
        if (!result.completed) {
            pendingSignal.request(
                flushTextures = request.flushTextures,
                flushGeometry = request.flushGeometry,
                flushMedia = request.flushMedia,
            )
        }
        onFlushResult(result.completed)
        return result
    }

    /**
     * Triggers [startTextureLoad] at most once after a normal trim evicted GPU textures, only when
     * rendering is active with a valid `SwapChain` and no texture load job is currently running.
     */
    fun reloadEvictedTexturesIfNeeded(
        hasValidSwapChain: Boolean,
        isLoadRunning: Boolean,
        startTextureLoad: () -> Unit,
    ): Boolean {
        if (!texturesEvictedByTrim || !hasValidSwapChain || isLoadRunning) {
            return false
        }
        texturesEvictedByTrim = false
        startTextureLoad()
        return true
    }

    fun onTexturesUploaded() {
        texturesEvictedByTrim = false
    }
}
