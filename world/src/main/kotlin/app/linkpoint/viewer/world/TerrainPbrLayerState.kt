package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import java.util.UUID

class TerrainPbrLayerState {
    val detailApplied = BooleanArray(4)
    val detailIds = arrayOfNulls<UUID>(4)

    val normalApplied = BooleanArray(4)
    val normalIds = arrayOfNulls<UUID>(4)

    val mrApplied = BooleanArray(4)
    val mrIds = arrayOfNulls<UUID>(4)

    val occlusionApplied = BooleanArray(4)
    val occlusionIds = arrayOfNulls<UUID>(4)

    val emissiveApplied = BooleanArray(4)
    val emissiveIds = arrayOfNulls<UUID>(4)

    val activeMaterialIds = arrayOfNulls<UUID>(4)
    val resolvedMaterials = arrayOfNulls<GltfMaterial>(4)

    val appliedFallbacks = Array(4) { TERRAIN_LINEAR_FALLBACK_COLORS[it].copyOf() }
    val appliedBaseColorFactors = Array(4) { floatArrayOf(1f, 1f, 1f) }
    val appliedEmissiveFactors = Array(4) { floatArrayOf(0f, 0f, 0f) }
    val appliedRoughness = FloatArray(4) { TERRAIN_LEGACY_ROUGHNESS }
    val appliedMetallic = FloatArray(4)
    val appliedNormalScale = FloatArray(4) { 1f }
    val appliedOcclusionStrength = FloatArray(4)
    val appliedOcclusionUse = FloatArray(4)
    val appliedBaseTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedNormalTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedMrTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedOcclusionTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedEmissiveTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedRegionTransforms = Array(4) { TERRAIN_IDENTITY_TRANSFORM }
    val appliedTransformMaterials = arrayOfNulls<GltfMaterial>(4)

    fun collectActiveTextures(out: MutableSet<UUID>) {
        for (i in 0..3) {
            if (detailApplied[i]) {
                detailIds[i]?.let { out += it }
            }
            if (normalApplied[i]) {
                normalIds[i]?.let { out += it }
            }
            if (mrApplied[i]) {
                mrIds[i]?.let { out += it }
            }
            if (occlusionApplied[i]) {
                occlusionIds[i]?.let { out += it }
            }
            if (emissiveApplied[i]) {
                emissiveIds[i]?.let { out += it }
            }
        }
    }

    fun clearAll(onUnbindTexture: (UUID) -> Unit = {}) {
        for (i in 0..3) {
            if (detailApplied[i]) detailIds[i]?.let(onUnbindTexture)
            if (normalApplied[i]) normalIds[i]?.let(onUnbindTexture)
            if (mrApplied[i]) mrIds[i]?.let(onUnbindTexture)
            if (occlusionApplied[i]) occlusionIds[i]?.let(onUnbindTexture)
            if (emissiveApplied[i]) emissiveIds[i]?.let(onUnbindTexture)
            detailApplied[i] = false
            detailIds[i] = null
            normalApplied[i] = false
            normalIds[i] = null
            mrApplied[i] = false
            mrIds[i] = null
            occlusionApplied[i] = false
            occlusionIds[i] = null
            emissiveApplied[i] = false
            emissiveIds[i] = null
            appliedEmissiveFactors[i].fill(0f)
            appliedOcclusionUse[i] = 0f
            appliedOcclusionTransforms[i] = TerrainAffineTransform.IDENTITY
            appliedEmissiveTransforms[i] = TerrainAffineTransform.IDENTITY
            activeMaterialIds[i] = null
            resolvedMaterials[i] = null
            appliedRegionTransforms[i] = TERRAIN_IDENTITY_TRANSFORM
            appliedTransformMaterials[i] = null
        }
    }
}

/**
 * Resolve a terrain material or detail texture UUID for fetching/uploading. Terrain has no
 * owning avatar, so the null/blank UUIDs, built-in invisible textures, and Bakes on Mesh
 * sentinels all resolve to null (the layer keeps its fallback colour / factor-only shading)
 * instead of enqueueing fetches for a sentinel id, matching the secondary-slot rule for
 * unowned faces.
 */
internal fun resolveTerrainTextureId(id: UUID?): UUID? = AvatarAppearanceResolver.resolveSecondaryTexture(id, hasOwnerAvatar = false)

internal fun resolveTerrainEmissiveFactor(
    emissive: FloatArray,
    emissiveStrength: Float,
): FloatArray {
    val strength = emissiveStrength.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 1f
    return floatArrayOf(
        (emissive.getOrElse(0) { 0f }.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f) * strength,
        (emissive.getOrElse(1) { 0f }.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f) * strength,
        (emissive.getOrElse(2) { 0f }.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f) * strength,
    )
}

internal inline fun <S : Any> reconcileTerrainSlice(
    slot: Int,
    desiredId: UUID?,
    applied: BooleanArray,
    ids: Array<UUID?>,
    resolveSlice: (UUID) -> S?,
    uploadSlice: (slot: Int, slice: S) -> Unit,
    onUnbindTexture: (UUID) -> Unit,
): Boolean {
    var changed = false
    if (desiredId == null) {
        if (applied[slot]) {
            ids[slot]?.let(onUnbindTexture)
            applied[slot] = false
            changed = true
        }
        ids[slot] = null
        return changed
    }
    if (ids[slot] != desiredId) {
        if (applied[slot]) {
            ids[slot]?.let(onUnbindTexture)
            applied[slot] = false
            changed = true
        }
        ids[slot] = desiredId
    }
    if (!applied[slot]) {
        val slice = resolveSlice(desiredId)
        if (slice != null) {
            uploadSlice(slot, slice)
            applied[slot] = true
            changed = true
        }
    }
    return changed
}

internal inline fun applyTerrainTransform(
    slot: Int,
    desired: TerrainAffineTransform,
    applied: Array<TerrainAffineTransform>,
    updateTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
): Boolean {
    val prev = applied[slot]
    if (prev == desired) return false
    applied[slot] = desired
    updateTransform(slot, desired)
    return prev.offsetU != desired.offsetU || prev.offsetV != desired.offsetV
}

internal inline fun <S : Any> reconcileTerrainPbrLayers(
    info: TerrainInfo,
    state: TerrainPbrLayerState,
    requestMaterial: (UUID) -> Unit,
    peekMaterial: (UUID) -> GltfMaterial?,
    resolveDetailSlice: (UUID) -> S?,
    resolveNormalSlice: (UUID) -> S?,
    resolveMrSlice: (UUID) -> S?,
    uploadDetailSlice: (slot: Int, slice: S) -> Unit,
    uploadNormalSlice: (slot: Int, slice: S) -> Unit,
    uploadMrSlice: (slot: Int, slice: S) -> Unit,
    updateDetailUse: (BooleanArray) -> Unit,
    updateNormalUse: (BooleanArray) -> Unit,
    updateMrUse: (BooleanArray) -> Unit,
    updateFallbackColor: (slot: Int, r: Float, g: Float, b: Float) -> Unit,
    updateBaseColorFactor: (slot: Int, r: Float, g: Float, b: Float) -> Unit,
    updateRoughnessFactors: (FloatArray) -> Unit,
    updateMetallicFactors: (FloatArray) -> Unit,
    updateNormalScales: (FloatArray) -> Unit,
    updateOcclusionStrengths: (FloatArray) -> Unit,
    updateBaseTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
    updateBaseOffsets: (Array<TerrainAffineTransform>) -> Unit,
    updateNormalTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
    updateNormalOffsets: (Array<TerrainAffineTransform>) -> Unit,
    updateMrTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
    updateMrOffsets: (Array<TerrainAffineTransform>) -> Unit,
    onUnbindTexture: (UUID) -> Unit = {},
    resolveOcclusionSlice: (UUID) -> S? = { null },
    uploadOcclusionSlice: (slot: Int, slice: S) -> Unit = { _, _ -> },
    updateOcclusionUse: (FloatArray) -> Unit = {},
    updateOcclusionTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit = { _, _ -> },
    updateOcclusionOffsets: (Array<TerrainAffineTransform>) -> Unit = {},
    resolveEmissiveSlice: (UUID) -> S? = { null },
    uploadEmissiveSlice: (slot: Int, slice: S) -> Unit = { _, _ -> },
    updateEmissiveUse: (BooleanArray) -> Unit = {},
    updateEmissiveFactor: (slot: Int, r: Float, g: Float, b: Float) -> Unit = { _, _, _, _ -> },
    updateEmissiveTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit = { _, _ -> },
    updateEmissiveOffsets: (Array<TerrainAffineTransform>) -> Unit = {},
    pbrEnabled: Boolean = true,
    allowSecondaryMaps: Boolean = true,
    rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null,
    hasMrCompanionSlice: (slot: Int) -> Boolean = { true },
    hasOcclusionCompanionSlice: (slot: Int) -> Boolean = { true },
    noinline resolveCompositedOcclusionSlice: ((slot: Int, mrId: UUID?, occId: UUID) -> S?)? = null,
) {
    val effectiveAllowSecondaryMaps =
        allowSecondaryMaps && !shouldSuppressRlvaSecondaryMaps(rlvaCameraTextureOverride, isHud = false)
    var detailUseChanged = false
    var normalUseChanged = false
    var mrUseChanged = false
    var occlusionUseChanged = false
    var emissiveUseChanged = false
    var roughnessChanged = false
    var metallicChanged = false
    var normalScaleChanged = false
    var occlusionChanged = false
    var baseOffsetsChanged = false
    var normalOffsetsChanged = false
    var mrOffsetsChanged = false
    var occlusionOffsetsChanged = false
    var emissiveOffsetsChanged = false

    for (i in 0..3) {
        val rawMatId = if (pbrEnabled) {
            resolveTerrainTextureId(info.materialIds.getOrNull(i))
        } else {
            null
        }
        if (state.activeMaterialIds[i] != rawMatId) {
            state.activeMaterialIds[i] = rawMatId
            state.resolvedMaterials[i] = null
        }
        val mat: GltfMaterial? = if (rawMatId != null) {
            state.resolvedMaterials[i] ?: run {
                requestMaterial(rawMatId)
                peekMaterial(rawMatId)?.also { state.resolvedMaterials[i] = it }
            }
        } else {
            null
        }
        val regionXform = info.materialTransforms.getOrNull(i) ?: TERRAIN_IDENTITY_TRANSFORM

        val desiredDetailId: UUID?
        val desiredFallbackR: Float
        val desiredFallbackG: Float
        val desiredFallbackB: Float
        val desiredFactorR: Float
        val desiredFactorG: Float
        val desiredFactorB: Float
        val desiredEmissiveR: Float
        val desiredEmissiveG: Float
        val desiredEmissiveB: Float
        val desiredRoughness: Float
        val desiredMetallic: Float
        val desiredNormalScale: Float
        val desiredOcclusion: Float
        val desiredNormalId: UUID?
        val desiredMrId: UUID?
        val desiredOccId: UUID?
        val desiredEmissiveId: UUID?
        val desiredBaseXform: TerrainAffineTransform
        val desiredNormalXform: TerrainAffineTransform
        val desiredMrXform: TerrainAffineTransform
        val desiredOccXform: TerrainAffineTransform
        val desiredEmissiveXform: TerrainAffineTransform

        if (mat != null) {
            val matBaseTex = resolveTerrainTextureId(mat.textures[TextureSlot.BASE_COLOR])
            if (matBaseTex != null) {
                desiredDetailId = matBaseTex
                val defFb = TERRAIN_LINEAR_FALLBACK_COLORS[i]
                desiredFallbackR = defFb[0]
                desiredFallbackG = defFb[1]
                desiredFallbackB = defFb[2]
                desiredFactorR = mat.baseColor.getOrElse(0) { 1f }
                desiredFactorG = mat.baseColor.getOrElse(1) { 1f }
                desiredFactorB = mat.baseColor.getOrElse(2) { 1f }
            } else {
                desiredDetailId = null
                desiredFallbackR = mat.baseColor.getOrElse(0) { 1f }
                desiredFallbackG = mat.baseColor.getOrElse(1) { 1f }
                desiredFallbackB = mat.baseColor.getOrElse(2) { 1f }
                desiredFactorR = 1f
                desiredFactorG = 1f
                desiredFactorB = 1f
            }
            val emissiveFactor = resolveTerrainEmissiveFactor(mat.emissive, mat.emissiveStrength)
            desiredEmissiveR = emissiveFactor[0]
            desiredEmissiveG = emissiveFactor[1]
            desiredEmissiveB = emissiveFactor[2]
            desiredRoughness = mat.roughnessFactor
            desiredMetallic = mat.metallicFactor
            desiredNormalScale = mat.normalScale
            desiredNormalId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.NORMAL])
            } else {
                null
            }
            desiredMrId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.METALLIC_ROUGHNESS])
            } else {
                null
            }
            desiredOccId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.OCCLUSION])
            } else {
                null
            }
            desiredEmissiveId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.EMISSIVE])
            } else {
                null
            }
            desiredOcclusion = if (desiredOccId != null) mat.occlusionStrength else 0f
            if (state.appliedTransformMaterials[i] !== mat || state.appliedRegionTransforms[i] != regionXform) {
                desiredBaseXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.BASE_COLOR] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredNormalXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.NORMAL] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredMrXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.METALLIC_ROUGHNESS] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredOccXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.OCCLUSION] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredEmissiveXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.EMISSIVE] ?: TERRAIN_IDENTITY_TRANSFORM)
                state.appliedTransformMaterials[i] = mat
                state.appliedRegionTransforms[i] = regionXform
            } else {
                desiredBaseXform = state.appliedBaseTransforms[i]
                desiredNormalXform = state.appliedNormalTransforms[i]
                desiredMrXform = state.appliedMrTransforms[i]
                desiredOccXform = state.appliedOcclusionTransforms[i]
                desiredEmissiveXform = state.appliedEmissiveTransforms[i]
            }
        } else {
            desiredDetailId = resolveTerrainTextureId(info.detailTextureIds.getOrNull(i))
            val defFb = TERRAIN_LINEAR_FALLBACK_COLORS[i]
            desiredFallbackR = defFb[0]
            desiredFallbackG = defFb[1]
            desiredFallbackB = defFb[2]
            desiredFactorR = 1f
            desiredFactorG = 1f
            desiredFactorB = 1f
            desiredEmissiveR = 0f
            desiredEmissiveG = 0f
            desiredEmissiveB = 0f
            desiredRoughness = TERRAIN_LEGACY_ROUGHNESS
            desiredMetallic = TERRAIN_LEGACY_METALLIC
            desiredNormalScale = 1f
            desiredOcclusion = 0f
            desiredNormalId = null
            desiredMrId = null
            desiredOccId = null
            desiredEmissiveId = null
            desiredBaseXform = TerrainAffineTransform.IDENTITY
            desiredNormalXform = TerrainAffineTransform.IDENTITY
            desiredMrXform = TerrainAffineTransform.IDENTITY
            desiredOccXform = TerrainAffineTransform.IDENTITY
            desiredEmissiveXform = TerrainAffineTransform.IDENTITY
            state.appliedTransformMaterials[i] = null
            state.appliedRegionTransforms[i] = TERRAIN_IDENTITY_TRANSFORM
        }

        val curFb = state.appliedFallbacks[i]
        if (curFb[0] != desiredFallbackR || curFb[1] != desiredFallbackG || curFb[2] != desiredFallbackB) {
            curFb[0] = desiredFallbackR
            curFb[1] = desiredFallbackG
            curFb[2] = desiredFallbackB
            updateFallbackColor(i, desiredFallbackR, desiredFallbackG, desiredFallbackB)
        }
        val curFactor = state.appliedBaseColorFactors[i]
        if (curFactor[0] != desiredFactorR || curFactor[1] != desiredFactorG || curFactor[2] != desiredFactorB) {
            curFactor[0] = desiredFactorR
            curFactor[1] = desiredFactorG
            curFactor[2] = desiredFactorB
            updateBaseColorFactor(i, desiredFactorR, desiredFactorG, desiredFactorB)
        }
        val curEmissive = state.appliedEmissiveFactors[i]
        if (curEmissive[0] != desiredEmissiveR || curEmissive[1] != desiredEmissiveG || curEmissive[2] != desiredEmissiveB) {
            curEmissive[0] = desiredEmissiveR
            curEmissive[1] = desiredEmissiveG
            curEmissive[2] = desiredEmissiveB
            updateEmissiveFactor(i, desiredEmissiveR, desiredEmissiveG, desiredEmissiveB)
        }
        if (state.appliedRoughness[i] != desiredRoughness) {
            state.appliedRoughness[i] = desiredRoughness
            roughnessChanged = true
        }
        if (state.appliedMetallic[i] != desiredMetallic) {
            state.appliedMetallic[i] = desiredMetallic
            metallicChanged = true
        }
        if (state.appliedNormalScale[i] != desiredNormalScale) {
            state.appliedNormalScale[i] = desiredNormalScale
            normalScaleChanged = true
        }
        if (state.appliedOcclusionStrength[i] != desiredOcclusion) {
            state.appliedOcclusionStrength[i] = desiredOcclusion
            occlusionChanged = true
        }
        if (applyTerrainTransform(i, desiredBaseXform, state.appliedBaseTransforms, updateBaseTransform)) {
            baseOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredNormalXform, state.appliedNormalTransforms, updateNormalTransform)) {
            normalOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredMrXform, state.appliedMrTransforms, updateMrTransform)) {
            mrOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredOccXform, state.appliedOcclusionTransforms, updateOcclusionTransform)) {
            occlusionOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredEmissiveXform, state.appliedEmissiveTransforms, updateEmissiveTransform)) {
            emissiveOffsetsChanged = true
        }

        // Reconcile sRGB detail / baseColor slice for layer i.
        val effectiveDetailId = resolveRlvaTerrainDetailTextureId(desiredDetailId, rlvaCameraTextureOverride)
        if (reconcileTerrainSlice(i, effectiveDetailId, state.detailApplied, state.detailIds, resolveDetailSlice, uploadDetailSlice, onUnbindTexture)) {
            detailUseChanged = true
        }

        // Reconcile linear normal map slice for layer i.
        if (reconcileTerrainSlice(i, desiredNormalId, state.normalApplied, state.normalIds, resolveNormalSlice, uploadNormalSlice, onUnbindTexture)) {
            normalUseChanged = true
        }

        // Reconcile linear metallic-roughness-AO map slice for layer i.
        val mrChanged = reconcileTerrainSlice(i, desiredMrId, state.mrApplied, state.mrIds, resolveMrSlice, uploadMrSlice, onUnbindTexture)
        if (mrChanged) {
            mrUseChanged = true
            // If MR just uploaded after a moderate trim cleared occAlphaSlices, invalidate
            // occlusionApplied so the companion occlusion channel re-fetches and composites cleanly.
            if (state.mrApplied[i] && state.occlusionApplied[i] && !hasOcclusionCompanionSlice(i)) {
                state.occlusionApplied[i] = false
            }
        }

        // Reconcile ambient occlusion for layer i:
        // 0 = none, 1 = packed ORM (reuses uMrArray mr.r), 2 = separate uMrArray.a slice.
        val isPackedOrm = desiredOccId != null &&
            desiredMrId != null &&
            desiredOccId == desiredMrId &&
            desiredOccXform == desiredMrXform
        val separateOccId = if (desiredOccId != null && !isPackedOrm) desiredOccId else null
        val occChanged = reconcileTerrainSlice(
            slot = i,
            desiredId = separateOccId,
            applied = state.occlusionApplied,
            ids = state.occlusionIds,
            resolveSlice = { occId ->
                if (resolveCompositedOcclusionSlice != null) {
                    resolveCompositedOcclusionSlice(i, desiredMrId, occId)
                } else {
                    resolveOcclusionSlice(occId)
                }
            },
            uploadSlice = uploadOcclusionSlice,
            onUnbindTexture = onUnbindTexture,
        )
        if (occChanged && state.occlusionApplied[i] && state.mrApplied[i] && !hasMrCompanionSlice(i)) {
            // Separate occlusion just uploaded after a moderate trim cleared mrRgbSlices; re-fetch
            // the companion MR channel so RGB is not left overwritten with white.
            state.mrApplied[i] = false
            mrUseChanged = true
            val _ = reconcileTerrainSlice(i, desiredMrId, state.mrApplied, state.mrIds, resolveMrSlice, uploadMrSlice, onUnbindTexture)
        }
        val desiredOcclusionUse = when {
            desiredOcclusion <= 0f || desiredOccId == null -> 0f
            isPackedOrm && state.mrApplied[i] -> 1f
            !isPackedOrm && state.occlusionApplied[i] -> 2f
            else -> 0f
        }
        if (state.appliedOcclusionUse[i] != desiredOcclusionUse) {
            state.appliedOcclusionUse[i] = desiredOcclusionUse
            occlusionUseChanged = true
        }

        // Reconcile sRGB emissive map slice for layer i.
        if (reconcileTerrainSlice(i, desiredEmissiveId, state.emissiveApplied, state.emissiveIds, resolveEmissiveSlice, uploadEmissiveSlice, onUnbindTexture)) {
            emissiveUseChanged = true
        }
    }

    if (detailUseChanged) updateDetailUse(state.detailApplied)
    if (normalUseChanged) updateNormalUse(state.normalApplied)
    if (mrUseChanged) updateMrUse(state.mrApplied)
    if (occlusionUseChanged) updateOcclusionUse(state.appliedOcclusionUse)
    if (emissiveUseChanged) updateEmissiveUse(state.emissiveApplied)
    if (roughnessChanged) updateRoughnessFactors(state.appliedRoughness)
    if (metallicChanged) updateMetallicFactors(state.appliedMetallic)
    if (normalScaleChanged) updateNormalScales(state.appliedNormalScale)
    if (occlusionChanged) updateOcclusionStrengths(state.appliedOcclusionStrength)
    if (baseOffsetsChanged) updateBaseOffsets(state.appliedBaseTransforms)
    if (normalOffsetsChanged) updateNormalOffsets(state.appliedNormalTransforms)
    if (mrOffsetsChanged) updateMrOffsets(state.appliedMrTransforms)
    if (occlusionOffsetsChanged) updateOcclusionOffsets(state.appliedOcclusionTransforms)
    if (emissiveOffsetsChanged) updateEmissiveOffsets(state.appliedEmissiveTransforms)
}

internal fun resetTerrainPbrCaches(
    state: TerrainPbrLayerState,
    onUnbindTexture: (UUID) -> Unit = {},
    resetSliceCache: () -> Unit = {},
    isMaterialAlive: () -> Boolean = { true },
    setFloat3: (name: String, x: Float, y: Float, z: Float) -> Unit,
    setFloat4: (name: String, x: Float, y: Float, z: Float, w: Float) -> Unit,
) {
    resetSliceCache()
    state.clearAll(onUnbindTexture)
    if (!isMaterialAlive()) return
    for (i in 0..3) {
        setFloat3("uEmissiveFactor$i", 0f, 0f, 0f)
        setFloat4("uOcclusionXform$i", 1f, 0f, 0f, 1f)
        setFloat4("uEmissiveXform$i", 1f, 0f, 0f, 1f)
    }
    setFloat4("uOcclusionOffset01", 0f, 0f, 0f, 0f)
    setFloat4("uOcclusionOffset23", 0f, 0f, 0f, 0f)
    setFloat4("uEmissiveOffset01", 0f, 0f, 0f, 0f)
    setFloat4("uEmissiveOffset23", 0f, 0f, 0f, 0f)
    setFloat4("uDetailUse", 0f, 0f, 0f, 0f)
    setFloat4("uNormalUse", 0f, 0f, 0f, 0f)
    setFloat4("uMrUse", 0f, 0f, 0f, 0f)
    setFloat4("uOcclusionUse", 0f, 0f, 0f, 0f)
    setFloat4("uEmissiveUse", 0f, 0f, 0f, 0f)
}

internal fun linearizeTerrainFallbackColor(srgb: FloatArray): FloatArray = floatArrayOf(
    DynamicSH.srgbToLinear(srgb[0].toDouble()).toFloat(),
    DynamicSH.srgbToLinear(srgb[1].toDouble()).toFloat(),
    DynamicSH.srgbToLinear(srgb[2].toDouble()).toFloat(),
)

internal fun <T : Any> rebindTerrainArraySamplers(
    detailArray: T?,
    defaultDetailArray: T,
    normalArray: T?,
    defaultNormalArray: T,
    mrArray: T?,
    defaultMrArray: T,
    emissiveArray: T?,
    defaultEmissiveArray: T,
    isTextureAlive: (T) -> Boolean = { true },
    bindSampler: (paramName: String, texture: T) -> Unit,
) {
    val activeDetail = detailArray?.takeIf(isTextureAlive) ?: defaultDetailArray
    if (isTextureAlive(activeDetail)) bindSampler("uDetailArray", activeDetail)
    val activeNormal = normalArray?.takeIf(isTextureAlive) ?: defaultNormalArray
    if (isTextureAlive(activeNormal)) bindSampler("uNormalArray", activeNormal)
    val activeMr = mrArray?.takeIf(isTextureAlive) ?: defaultMrArray
    if (isTextureAlive(activeMr)) bindSampler("uMrArray", activeMr)
    val activeEmissive = emissiveArray?.takeIf(isTextureAlive) ?: defaultEmissiveArray
    if (isTextureAlive(activeEmissive)) bindSampler("uEmissiveArray", activeEmissive)
}
