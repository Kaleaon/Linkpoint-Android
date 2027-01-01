package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.SheenChannelMask

/**
 * Pure-Kotlin draw-list planner modeled on Lumiya's `DrawList` pipeline:
 * - Opaque faces are sorted by resolved shader program ([resolveProgramId]), rigging/skeleton group
 *   (`isRigged`, `skeletonGroupKey`), alpha-masking (`alphaCutoff > 0f`), coarse quantized depth
 *   bucket ([quantizeOpaqueDepthBucket]) for early-Z efficiency, bound `textureGlId` for texture
 *   batching within each depth band, and exact `distSq` as a front-to-back tie-breaker.
 * - Transparent faces are sorted strictly back-to-front (`distSq` descending) for accurate alpha blending.
 * - Up to [GlesShaderCatalog.MAX_POINT_LIGHTS_ES3] (ES 3.0) or [GlesShaderCatalog.MAX_POINT_LIGHTS_ES2] (ES 2.0) nearest active lights are selected per frame.
 */
object GlesDrawListPlanner {
    const val MIN_INSTANCES_PER_BATCH: Int = 2
    const val MAX_INSTANCES_PER_BATCH: Int = GlesShaderCatalog.MAX_INSTANCES_PER_BATCH

    private const val DEPTH_BUCKET_0_MAX_DIST_SQ = 64f // < 8 m
    private const val DEPTH_BUCKET_1_MAX_DIST_SQ = 256f // 8..16 m
    private const val DEPTH_BUCKET_2_MAX_DIST_SQ = 1024f // 16..32 m
    private const val DEPTH_BUCKET_3_MAX_DIST_SQ = 4096f // 32..64 m
    private const val DEPTH_BUCKET_4_MAX_DIST_SQ = 16384f // 64..128 m
    private const val DEPTH_BUCKET_5_MAX_DIST_SQ = 65536f // 128..256 m
    private const val DEPTH_BUCKET_FAR = 6
    private const val DEPTH_BUCKET_NAN = 7

    /**
     * Returns true when a fullbright face needs `PRIM_LIT` (with `uFullbright = 1.0`) instead of
     * `PRIM_UNLIT` so glTF 2.0 PBR KHR UV transforms and emissive maps/factors remain active.
     */
    fun <T> requiresLitFullbright(item: GlesDrawItem<T>): Boolean = item.isPbr ||
        item.emissiveMask ||
        item.hasEmissiveMap ||
        item.emissiveR > 0f ||
        item.emissiveG > 0f ||
        item.emissiveB > 0f ||
        item.baseKhr != null ||
        item.emissiveKhr != null

    /**
     * Returns `true` when [item] uses ES 3.0 `STANDARD`-profile extended PBR features
     * (anisotropy, thin-film iridescence, or any of clearcoat/clearcoatNormal/sheen/anisotropy
     * maps) on a non-refractive (`transmissionFactor <= 0`), non-mirror explicit PBR face.
     */
    fun <T> isExtendedPbrDrawItem(item: GlesDrawItem<T>): Boolean = item.isPbr &&
        !item.legacySpecularMode &&
        !item.isSilhouette &&
        item.transmissionFactor <= 0f &&
        !item.isMirror &&
        (
            item.anisotropyStrength > 0f ||
                item.iridescenceFactor > 0f ||
                (item.hasClearcoatMap && item.clearcoatTexGlId != 0 && item.clearcoatChannelMask > 0.5f) ||
                (item.hasClearcoatNormalMap && item.clearcoatNormalTexGlId != 0) ||
                (item.hasSheenMap && item.sheenTexGlId != 0 && item.sheenChannelMask > 0.5f) ||
                (!item.isTransparent && item.hasSheenMap && item.sheenTexGlId != 0 && item.diffuseTransmissionChannelMask > 0.5f) ||
                (item.hasAnisotropyMap && item.anisotropyTexGlId != 0)
            )

    /**
     * Resolve the base fallback program when an extended PBR shader ([GlesShaderProgramId.PRIM_LIT_EXT]
     * or [GlesShaderProgramId.RIGGED_MESH_EXT]) is unavailable (ES 2.0, `CONSTRAINED`, or not yet compiled).
     */
    fun resolveFallbackProgramId(programId: GlesShaderProgramId): GlesShaderProgramId = when (programId) {
        GlesShaderProgramId.PRIM_LIT_EXT -> GlesShaderProgramId.PRIM_LIT
        GlesShaderProgramId.RIGGED_MESH_EXT -> GlesShaderProgramId.RIGGED_MESH
        else -> programId
    }

    /** Resolve the shader program for a draw item while preserving PBR/emissive fullbright faces. */
    fun <T> resolveProgramId(
        item: GlesDrawItem<T>,
        allowExtendedPbr: Boolean = true,
    ): GlesShaderProgramId = when {
        item.isSilhouette -> GlesShaderProgramId.AVATAR_SILHOUETTE

        item.isRigged && item.boneMatrices != null -> if (allowExtendedPbr && isExtendedPbrDrawItem(item)) {
            GlesShaderProgramId.RIGGED_MESH_EXT
        } else {
            GlesShaderProgramId.RIGGED_MESH
        }

        item.fullbright && !requiresLitFullbright(item) -> GlesShaderProgramId.PRIM_UNLIT

        allowExtendedPbr && isExtendedPbrDrawItem(item) -> GlesShaderProgramId.PRIM_LIT_EXT

        else -> GlesShaderProgramId.PRIM_LIT
    }

    /** Stable opaque pass ordering for resolved draw-item shader programs. */
    private fun programSortOrder(programId: GlesShaderProgramId): Int = when (programId) {
        GlesShaderProgramId.PRIM_LIT -> 0
        GlesShaderProgramId.PRIM_LIT_EXT -> 1
        GlesShaderProgramId.PRIM_UNLIT -> 2
        GlesShaderProgramId.RIGGED_MESH -> 3
        GlesShaderProgramId.RIGGED_MESH_EXT -> 4
        GlesShaderProgramId.AVATAR_SILHOUETTE -> 5
        else -> 6 + programId.ordinal
    }

    /**
     * Quantizes squared camera distance into coarse power-of-2 depth bands (`<8m`, `8..16m`,
     * `16..32m`, `32..64m`, `64..128m`, `128..256m`, `>=256m`, `NaN`).
     *
     * Coarse buckets preserve front-to-back early-Z rejection across depth bands while allowing
     * items at different distances within the same band to batch shared textures.
     */
    internal fun quantizeOpaqueDepthBucket(distSq: Float): Int = when {
        distSq.isNaN() -> DEPTH_BUCKET_NAN
        distSq < DEPTH_BUCKET_0_MAX_DIST_SQ -> 0
        distSq < DEPTH_BUCKET_1_MAX_DIST_SQ -> 1
        distSq < DEPTH_BUCKET_2_MAX_DIST_SQ -> 2
        distSq < DEPTH_BUCKET_3_MAX_DIST_SQ -> 3
        distSq < DEPTH_BUCKET_4_MAX_DIST_SQ -> 4
        distSq < DEPTH_BUCKET_5_MAX_DIST_SQ -> 5
        else -> DEPTH_BUCKET_FAR
    }

    /** Resolve the diagnostic shader path label aligned with [resolveProgramId] and [requiresLitFullbright]. */
    fun <T> resolveShaderPathLabel(item: GlesDrawItem<T>): String = when (resolveProgramId(item)) {
        GlesShaderProgramId.AVATAR_SILHOUETTE -> GlesShaderProgramId.AVATAR_SILHOUETTE.programName
        GlesShaderProgramId.RIGGED_MESH -> GlesShaderProgramId.RIGGED_MESH.programName
        GlesShaderProgramId.RIGGED_MESH_EXT -> GlesShaderProgramId.RIGGED_MESH_EXT.programName
        GlesShaderProgramId.PRIM_LIT_EXT -> GlesShaderProgramId.PRIM_LIT_EXT.programName
        GlesShaderProgramId.PRIM_UNLIT -> GlesShaderProgramId.PRIM_UNLIT.programName
        else -> if (item.isPbr) "gles_prim_pbr" else GlesShaderProgramId.PRIM_LIT.programName
    }

    /**
     * Resolve the directional sun shadow-map shader program for an opaque/masked caster.
     *
     * Falls back cleanly to unmasked shadow shaders when deferred masked programs have not
     * finished compiling during early frame warmup.
     */
    fun <T> resolveShadowProgramId(
        item: GlesDrawItem<T>,
        riggedAvailable: Boolean = true,
        maskedStaticAvailable: Boolean = true,
        maskedRiggedAvailable: Boolean = true,
    ): GlesShaderProgramId {
        val isRiggedCandidate = item.isRigged && item.boneMatrices != null && item.boneCount > 0
        val isMasked = item.alphaCutoff > 0f
        return when {
            isRiggedCandidate && isMasked -> when {
                maskedRiggedAvailable -> GlesShaderProgramId.SHADOW_RIGGED_MASKED
                riggedAvailable -> GlesShaderProgramId.SHADOW_RIGGED
                maskedStaticAvailable -> GlesShaderProgramId.SHADOW_DEPTH_MASKED
                else -> GlesShaderProgramId.SHADOW_DEPTH
            }

            isRiggedCandidate -> if (riggedAvailable) GlesShaderProgramId.SHADOW_RIGGED else GlesShaderProgramId.SHADOW_DEPTH

            isMasked -> if (maskedStaticAvailable) GlesShaderProgramId.SHADOW_DEPTH_MASKED else GlesShaderProgramId.SHADOW_DEPTH

            else -> GlesShaderProgramId.SHADOW_DEPTH
        }
    }

    private val OPAQUE_COMPARATOR =
        Comparator<GlesDrawItem<*>> { a, b ->
            var cmp = programSortOrder(resolveProgramId(a)).compareTo(programSortOrder(resolveProgramId(b)))
            if (cmp != 0) return@Comparator cmp
            cmp = a.isRigged.compareTo(b.isRigged)
            if (cmp != 0) return@Comparator cmp
            cmp = a.skeletonGroupKey.compareTo(b.skeletonGroupKey)
            if (cmp != 0) return@Comparator cmp
            cmp = (a.alphaCutoff > 0f).compareTo(b.alphaCutoff > 0f)
            if (cmp != 0) return@Comparator cmp
            cmp = quantizeOpaqueDepthBucket(a.distSq).compareTo(quantizeOpaqueDepthBucket(b.distSq))
            if (cmp != 0) return@Comparator cmp
            cmp = a.textureGlId.compareTo(b.textureGlId)
            if (cmp != 0) return@Comparator cmp
            a.distSq.compareTo(b.distSq)
        }

    private val TRANSPARENT_COMPARATOR =
        Comparator<GlesDrawItem<*>> { a, b ->
            b.distSq.compareTo(a.distSq)
        }

    fun <T> planDrawLists(items: List<GlesDrawItem<T>>): GlesDrawListBuckets<T> {
        if (items.isEmpty()) return GlesDrawListBuckets(emptyList(), emptyList(), emptyList(), emptyList())
        val opaque = ArrayList<GlesDrawItem<T>>(items.size)
        val transparent = ArrayList<GlesDrawItem<T>>(items.size / 4)
        val transmissive = ArrayList<GlesDrawItem<T>>(0)
        for (i in items.indices) {
            val item = items[i]
            when {
                item.isTransparent -> transparent += item
                isGlesTransmissiveDrawItem(item) -> transmissive += item
                else -> opaque += item
            }
        }
        opaque.sortWith(OPAQUE_COMPARATOR)
        transparent.sortWith(TRANSPARENT_COMPARATOR)
        if (transmissive.size > 1) {
            transmissive.sortWith(TRANSPARENT_COMPARATOR)
        }
        val opaqueBatches = planOpaqueInstanceBatches(opaque)
        return GlesDrawListBuckets(
            opaque = opaque,
            transparent = transparent,
            opaqueBatches = opaqueBatches,
            transmissive = transmissive,
        )
    }

    /**
     * Returns `true` when [item] is eligible for ES 3.0 static hardware instancing.
     *
     * Excludes transparent faces, transmissive PBR faces, rigged/skinned faces, avatar
     * loading/reveal silhouettes, and animated-UV faces so they continue through the existing
     * single-item draw path.
     */
    fun <T> isEligibleForStaticInstancing(item: GlesDrawItem<T>): Boolean {
        if (item.isTransparent ||
            isGlesTransmissiveDrawItem(item) ||
            item.isRigged ||
            item.boneMatrices != null ||
            item.isSilhouette ||
            item.textureAnim != null ||
            item.isMirror
        ) {
            return false
        }
        val progId = resolveProgramId(item)
        return progId == GlesShaderProgramId.PRIM_LIT ||
            progId == GlesShaderProgramId.PRIM_LIT_EXT ||
            progId == GlesShaderProgramId.PRIM_UNLIT
    }

    private fun normalizeZero(v: Float): Float = if (v == 0f) 0f else v

    private data class ColorBatchKey<T>(
        val programId: GlesShaderProgramId,
        val mesh: T,
        val doubleSided: Boolean,
        val textureGlId: Int,
        val textureFlipY: Boolean,
        val textureIsSrgb: Boolean,
        val repeatU: Float,
        val repeatV: Float,
        val offsetU: Float,
        val offsetV: Float,
        val cosRot: Float,
        val sinRot: Float,
        val alphaCutoff: Float,
        val glow: Float,
        val fullbright: Boolean,
        val isPbr: Boolean,
        val metallic: Float,
        val roughness: Float,
        val emissiveR: Float,
        val emissiveG: Float,
        val emissiveB: Float,
        val emissiveMask: Boolean,
        val normalScale: Float,
        val occlusionStrength: Float,
        val ior: Float,
        val specularFactor: Float,
        val specularColorR: Float,
        val specularColorG: Float,
        val specularColorB: Float,
        val clearcoatFactor: Float,
        val clearcoatRoughnessFactor: Float,
        val clearcoatNormalScale: Float,
        val sheenColorR: Float,
        val sheenColorG: Float,
        val sheenColorB: Float,
        val sheenRoughnessFactor: Float,
        val anisotropyStrength: Float,
        val anisotropyRotation: Float,
        val iridescenceFactor: Float,
        val iridescenceIor: Float,
        val iridescenceThickness: Float,
        val avatarSkinSubsurface: Boolean,
        val pbrDiffuseTransmissionSubsurface: Boolean,
        val subsurfaceThickness: Float,
        val subsurfacePower: Float,
        val subsurfaceColorR: Float,
        val subsurfaceColorG: Float,
        val subsurfaceColorB: Float,
        val hasNormalMap: Boolean,
        val normalTexGlId: Int,
        val normalTexFlipY: Boolean,
        val hasMrMap: Boolean,
        val mrTexGlId: Int,
        val mrTexFlipY: Boolean,
        val hasEmissiveMap: Boolean,
        val emissiveTexGlId: Int,
        val emissiveTexFlipY: Boolean,
        val emissiveTexIsSrgb: Boolean,
        val hasOcclusionMap: Boolean,
        val occlusionTexGlId: Int,
        val occlusionTexFlipY: Boolean,
        val hasSpecularMap: Boolean,
        val specularTexGlId: Int,
        val specularTexFlipY: Boolean,
        val specularTexIsSrgb: Boolean,
        val specularChannelMask: Float,
        val hasClearcoatMap: Boolean,
        val clearcoatTexGlId: Int,
        val clearcoatTexFlipY: Boolean,
        val clearcoatChannelMask: Float,
        val hasClearcoatNormalMap: Boolean,
        val clearcoatNormalTexGlId: Int,
        val clearcoatNormalTexFlipY: Boolean,
        val hasSheenMap: Boolean,
        val sheenTexGlId: Int,
        val sheenTexFlipY: Boolean,
        val sheenTexIsSrgb: Boolean,
        val sheenChannelMask: Float,
        val diffuseTransmissionChannelMask: Float,
        val hasAnisotropyMap: Boolean,
        val anisotropyTexGlId: Int,
        val anisotropyTexFlipY: Boolean,
        val baseKhr: TextureTransform?,
        val normalKhr: TextureTransform?,
        val mrKhr: TextureTransform?,
        val emissiveKhr: TextureTransform?,
        val occlusionKhr: TextureTransform?,
        val specularKhr: TextureTransform?,
        val clearcoatKhr: TextureTransform?,
        val clearcoatNormalKhr: TextureTransform?,
        val sheenKhr: TextureTransform?,
        val anisotropyKhr: TextureTransform?,
        val legacyNormalUv: Boolean,
        val legacySpecularMode: Boolean,
        val specColorR: Float,
        val specColorG: Float,
        val specColorB: Float,
        val specExp: Float,
        val envIntensity: Float,
    )

    private data class UnmaskedShadowBatchKey<T>(
        val mesh: T,
        val doubleSided: Boolean,
    )

    private data class MaskedShadowBatchKey<T>(
        val mesh: T,
        val doubleSided: Boolean,
        val textureGlId: Int,
        val textureFlipY: Boolean,
        val colorA: Float,
        val alphaCutoff: Float,
        val repeatU: Float,
        val repeatV: Float,
        val offsetU: Float,
        val offsetV: Float,
        val cosRot: Float,
        val sinRot: Float,
        val baseKhr: TextureTransform?,
    )

    private fun <T> colorBatchKey(
        programId: GlesShaderProgramId,
        item: GlesDrawItem<T>,
    ): ColorBatchKey<T> {
        val isLit = programId == GlesShaderProgramId.PRIM_LIT || programId == GlesShaderProgramId.PRIM_LIT_EXT
        val isExt = programId == GlesShaderProgramId.PRIM_LIT_EXT
        return ColorBatchKey(
            programId = programId,
            mesh = item.mesh,
            doubleSided = item.doubleSided,
            textureGlId = item.textureGlId,
            textureFlipY = item.textureGlId != 0 && item.textureFlipY,
            textureIsSrgb = item.textureIsSrgb,
            repeatU = normalizeZero(item.repeatU),
            repeatV = normalizeZero(item.repeatV),
            offsetU = normalizeZero(item.offsetU),
            offsetV = normalizeZero(item.offsetV),
            cosRot = normalizeZero(item.cosRot),
            sinRot = normalizeZero(item.sinRot),
            alphaCutoff = normalizeZero(item.alphaCutoff),
            glow = normalizeZero(item.glow),
            fullbright = item.fullbright,
            isPbr = isLit && item.isPbr,
            metallic = if (isLit) normalizeZero(item.metallic) else 0f,
            roughness = if (isLit) normalizeZero(item.roughness) else 0f,
            emissiveR = if (isLit) normalizeZero(item.emissiveR) else 0f,
            emissiveG = if (isLit) normalizeZero(item.emissiveG) else 0f,
            emissiveB = if (isLit) normalizeZero(item.emissiveB) else 0f,
            emissiveMask = isLit && item.emissiveMask,
            normalScale = if (isLit) normalizeZero(item.normalScale) else 0f,
            occlusionStrength = if (isLit) normalizeZero(item.occlusionStrength) else 0f,
            ior = if (isLit) normalizeZero(item.ior) else 0f,
            specularFactor = if (isLit) normalizeZero(item.specularFactor) else 0f,
            specularColorR = if (isLit) normalizeZero(item.specularColorR) else 0f,
            specularColorG = if (isLit) normalizeZero(item.specularColorG) else 0f,
            specularColorB = if (isLit) normalizeZero(item.specularColorB) else 0f,
            clearcoatFactor = if (isLit && !item.legacySpecularMode) normalizeZero(item.clearcoatFactor) else 0f,
            clearcoatRoughnessFactor = if (isLit && !item.legacySpecularMode) normalizeZero(item.clearcoatRoughnessFactor) else 0f,
            clearcoatNormalScale = if (isExt && !item.legacySpecularMode) normalizeZero(item.clearcoatNormalScale) else 0f,
            sheenColorR = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenColorR) else 0f,
            sheenColorG = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenColorG) else 0f,
            sheenColorB = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenColorB) else 0f,
            sheenRoughnessFactor = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenRoughnessFactor) else 0f,
            anisotropyStrength = if (isExt && !item.legacySpecularMode) normalizeZero(item.anisotropyStrength) else 0f,
            anisotropyRotation = if (isExt && !item.legacySpecularMode) normalizeZero(item.anisotropyRotation) else 0f,
            iridescenceFactor = if (isExt && !item.legacySpecularMode) normalizeZero(item.iridescenceFactor) else 0f,
            iridescenceIor = if (isExt && !item.legacySpecularMode) normalizeZero(item.iridescenceIor) else 0f,
            iridescenceThickness = if (isExt && !item.legacySpecularMode) normalizeZero(item.iridescenceThickness) else 0f,
            avatarSkinSubsurface = isLit && item.avatarSkinSubsurface && !item.isTransparent,
            pbrDiffuseTransmissionSubsurface = isLit && item.pbrDiffuseTransmissionSubsurface && !item.isTransparent,
            subsurfaceThickness = if (isLit && item.pbrDiffuseTransmissionSubsurface && !item.isTransparent) normalizeZero(item.subsurfaceThickness) else 0f,
            subsurfacePower = if (isLit && item.pbrDiffuseTransmissionSubsurface && !item.isTransparent) normalizeZero(item.subsurfacePower) else 0f,
            subsurfaceColorR = if (isLit && item.pbrDiffuseTransmissionSubsurface && !item.isTransparent) normalizeZero(item.subsurfaceColorR) else 0f,
            subsurfaceColorG = if (isLit && item.pbrDiffuseTransmissionSubsurface && !item.isTransparent) normalizeZero(item.subsurfaceColorG) else 0f,
            subsurfaceColorB = if (isLit && item.pbrDiffuseTransmissionSubsurface && !item.isTransparent) normalizeZero(item.subsurfaceColorB) else 0f,
            hasNormalMap = isLit && item.hasNormalMap,
            normalTexGlId = if (isLit && item.hasNormalMap) item.normalTexGlId else 0,
            normalTexFlipY = isLit && item.hasNormalMap && item.normalTexGlId != 0 && item.normalTexFlipY,
            hasMrMap = isLit && item.hasMrMap,
            mrTexGlId = if (isLit && item.hasMrMap) item.mrTexGlId else 0,
            mrTexFlipY = isLit && item.hasMrMap && item.mrTexGlId != 0 && item.mrTexFlipY,
            hasEmissiveMap = isLit && item.hasEmissiveMap,
            emissiveTexGlId = if (isLit && item.hasEmissiveMap) item.emissiveTexGlId else 0,
            emissiveTexFlipY = isLit && item.hasEmissiveMap && item.emissiveTexGlId != 0 && item.emissiveTexFlipY,
            emissiveTexIsSrgb = isLit && item.hasEmissiveMap && item.emissiveTexIsSrgb,
            hasOcclusionMap = isLit && item.hasOcclusionMap,
            occlusionTexGlId = if (isLit && item.hasOcclusionMap) item.occlusionTexGlId else 0,
            occlusionTexFlipY = isLit && item.hasOcclusionMap && item.occlusionTexGlId != 0 && item.occlusionTexFlipY,
            hasSpecularMap = isLit && item.hasSpecularMap,
            specularTexGlId = if (isLit && item.hasSpecularMap) item.specularTexGlId else 0,
            specularTexFlipY = isLit && item.hasSpecularMap && item.specularTexGlId != 0 && item.specularTexFlipY,
            specularTexIsSrgb = isLit && item.hasSpecularMap && item.specularTexIsSrgb,
            specularChannelMask = if (isLit && item.hasSpecularMap) item.specularChannelMask else SpecularChannelMode.MASK_NONE,
            hasClearcoatMap = isExt && item.hasClearcoatMap,
            clearcoatTexGlId = if (isExt && item.hasClearcoatMap) item.clearcoatTexGlId else 0,
            clearcoatTexFlipY = isExt && item.hasClearcoatMap && item.clearcoatTexGlId != 0 && item.clearcoatTexFlipY,
            clearcoatChannelMask = if (isExt && item.hasClearcoatMap) item.clearcoatChannelMask else ClearcoatChannelMask.NONE,
            hasClearcoatNormalMap = isExt && item.hasClearcoatNormalMap,
            clearcoatNormalTexGlId = if (isExt && item.hasClearcoatNormalMap) item.clearcoatNormalTexGlId else 0,
            clearcoatNormalTexFlipY = isExt && item.hasClearcoatNormalMap && item.clearcoatNormalTexGlId != 0 && item.clearcoatNormalTexFlipY,
            hasSheenMap = isExt && item.hasSheenMap,
            sheenTexGlId = if (isExt && item.hasSheenMap) item.sheenTexGlId else 0,
            sheenTexFlipY = isExt && item.hasSheenMap && item.sheenTexGlId != 0 && item.sheenTexFlipY,
            sheenTexIsSrgb = isExt && item.hasSheenMap && item.sheenTexIsSrgb,
            sheenChannelMask = if (isExt && item.hasSheenMap) item.sheenChannelMask else SheenChannelMask.NONE,
            diffuseTransmissionChannelMask = if (isExt && item.hasSheenMap && !item.isTransparent) {
                item.diffuseTransmissionChannelMask
            } else {
                DiffuseTransmissionChannelMask.NONE
            },
            hasAnisotropyMap = isExt && item.hasAnisotropyMap,
            anisotropyTexGlId = if (isExt && item.hasAnisotropyMap) item.anisotropyTexGlId else 0,
            anisotropyTexFlipY = isExt && item.hasAnisotropyMap && item.anisotropyTexGlId != 0 && item.anisotropyTexFlipY,
            baseKhr = if (isLit) item.baseKhr else null,
            normalKhr = if (isLit) item.normalKhr else null,
            mrKhr = if (isLit) item.mrKhr else null,
            emissiveKhr = if (isLit) item.emissiveKhr else null,
            occlusionKhr = if (isLit) item.occlusionKhr else null,
            specularKhr = if (isLit) item.specularKhr else null,
            clearcoatKhr = if (isExt) item.clearcoatKhr else null,
            clearcoatNormalKhr = if (isExt) item.clearcoatNormalKhr else null,
            sheenKhr = if (isExt) item.sheenKhr else null,
            anisotropyKhr = if (isExt) item.anisotropyKhr else null,
            legacyNormalUv = isLit && item.legacyNormalUv,
            legacySpecularMode = isLit && item.legacySpecularMode,
            specColorR = if (isLit && item.legacySpecularMode) normalizeZero(item.specColorR) else 0f,
            specColorG = if (isLit && item.legacySpecularMode) normalizeZero(item.specColorG) else 0f,
            specColorB = if (isLit && item.legacySpecularMode) normalizeZero(item.specColorB) else 0f,
            specExp = if (isLit && item.legacySpecularMode) normalizeZero(item.specExp) else 0f,
            envIntensity = if (isLit && item.legacySpecularMode) normalizeZero(item.envIntensity) else 0f,
        )
    }

    private fun <T> emitChunkedBatches(
        programId: GlesShaderProgramId,
        group: List<GlesDrawItem<T>>,
        maxInstancesPerBatch: Int,
        outBatches: MutableList<GlesInstanceBatch<T>>,
    ) {
        val total = group.size
        if (total == 0) return
        if (total <= maxInstancesPerBatch) {
            outBatches += GlesInstanceBatch(programId = programId, items = group)
            return
        }
        var offset = 0
        while (offset < total) {
            val end = minOf(offset + maxInstancesPerBatch, total)
            outBatches += GlesInstanceBatch(programId = programId, items = group.subList(offset, end))
            offset = end
        }
    }

    /**
     * Groups already-sorted [opaqueItems] into ES 3.0 static instancing batches of 2..[maxInstancesPerBatch]
     * items while preserving coarse front-to-back depth buckets, alpha-masking order, and shader
     * program grouping. Ineligible items (rigged, silhouette, transparent, animated-UV) and
     * singletons stay unbatched (`items.size == 1`).
     */
    fun <T> planOpaqueInstanceBatches(
        opaqueItems: List<GlesDrawItem<T>>,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        if (opaqueItems.isEmpty()) return ArrayList(0)
        val cap = maxInstancesPerBatch.coerceIn(MIN_INSTANCES_PER_BATCH, MAX_INSTANCES_PER_BATCH)
        val result = ArrayList<GlesInstanceBatch<T>>(opaqueItems.size)
        val bandGroups = LinkedHashMap<ColorBatchKey<T>, ArrayList<GlesDrawItem<T>>>()
        var bandProgramId: GlesShaderProgramId? = null
        var bandMasked = false
        var bandDepthBucket = -1

        fun flushBand() {
            val progId = bandProgramId ?: return
            if (bandGroups.isEmpty()) return
            for (group in bandGroups.values) {
                emitChunkedBatches(progId, group, cap, result)
            }
            bandGroups.clear()
        }

        for (i in opaqueItems.indices) {
            val item = opaqueItems[i]
            val progId = resolveProgramId(item)
            if (!isEligibleForStaticInstancing(item)) {
                flushBand()
                bandProgramId = null
                result += GlesInstanceBatch(programId = progId, items = listOf(item))
                continue
            }
            val masked = item.alphaCutoff > 0f
            val depthBucket = quantizeOpaqueDepthBucket(item.distSq)
            if (bandProgramId != progId || bandMasked != masked || bandDepthBucket != depthBucket) {
                flushBand()
                bandProgramId = progId
                bandMasked = masked
                bandDepthBucket = depthBucket
            }
            val key = colorBatchKey(progId, item)
            val list = bandGroups.getOrPut(key) { ArrayList(4) }
            list += item
        }
        flushBand()
        return result
    }

    /**
     * Allocation-reusing variant of [planOpaqueInstanceBatches] backed by [scratch] for offscreen
     * opaque passes (such as the planar mirror reflection pass).
     */
    internal fun <T> planOpaqueInstanceBatchesInto(
        opaqueItems: List<GlesDrawItem<T>>,
        scratch: GlesOpaqueBatchScratch<T>,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        scratch.reset()
        if (opaqueItems.isEmpty()) return scratch.batches
        val cap = maxInstancesPerBatch.coerceIn(MIN_INSTANCES_PER_BATCH, MAX_INSTANCES_PER_BATCH)
        val outBatches = scratch.batches
        val bandGroups = scratch.groupMap
        var bandProgramId: GlesShaderProgramId? = null
        var bandMasked = false
        var bandDepthBucket = -1

        fun flushBand() {
            val progId = bandProgramId ?: return
            if (bandGroups.isEmpty()) return
            for (group in bandGroups.values) {
                emitChunkedBatches(progId, group, cap, outBatches)
            }
            bandGroups.clear()
        }

        for (i in opaqueItems.indices) {
            val item = opaqueItems[i]
            val progId = resolveProgramId(item)
            if (!isEligibleForStaticInstancing(item)) {
                flushBand()
                bandProgramId = null
                val single = scratch.acquireGroupList()
                single += item
                outBatches += GlesInstanceBatch(programId = progId, items = single)
                continue
            }
            val masked = item.alphaCutoff > 0f
            val depthBucket = quantizeOpaqueDepthBucket(item.distSq)
            if (bandProgramId != progId || bandMasked != masked || bandDepthBucket != depthBucket) {
                flushBand()
                bandProgramId = progId
                bandMasked = masked
                bandDepthBucket = depthBucket
            }
            val key = colorBatchKey(progId, item)
            var list = bandGroups[key]
            if (list == null) {
                list = scratch.acquireGroupList()
                bandGroups[key] = list
            }
            list += item
        }
        flushBand()
        return outBatches
    }

    /**
     * Resolves opaque static-instancing batches for a render pass without per-frame heap
     * allocations:
     * - Returns [emptyList] when [instancingEnabled] is `false` or [filteredOpaque] is empty.
     * - Reuses [sourceBatches] directly when [filteredOpaque] is identical (`===`) to
     *   [sourceOpaque].
     * - Otherwise replans batches from [filteredOpaque] into the reusable [scratch] workspace.
     *
     * Callers sharing [scratch] across sequential passes must not nest opaque draw calls because
     * [planOpaqueInstanceBatchesInto] resets [scratch] on each invocation.
     */
    internal fun <T> resolveOpaqueInstanceBatchesForPass(
        sourceOpaque: List<GlesDrawItem<T>>,
        sourceBatches: List<GlesInstanceBatch<T>>,
        filteredOpaque: List<GlesDrawItem<T>>,
        scratch: GlesOpaqueBatchScratch<T>,
        instancingEnabled: Boolean,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        if (!instancingEnabled || filteredOpaque.isEmpty()) return emptyList()
        if (filteredOpaque === sourceOpaque) return sourceBatches
        return planOpaqueInstanceBatchesInto(
            opaqueItems = filteredOpaque,
            scratch = scratch,
            maxInstancesPerBatch = maxInstancesPerBatch,
        )
    }

    /**
     * Groups directional sun shadow casters into ES 3.0 static instancing batches of
     * 2..[maxInstancesPerBatch] items for `SHADOW_DEPTH` and `SHADOW_DEPTH_MASKED`.
     * Rigged, silhouette, transparent, animated-UV, and singleton casters stay unbatched.
     */
    fun <T> planShadowInstanceBatches(
        shadowCasters: List<GlesDrawItem<T>>,
        riggedAvailable: Boolean = true,
        maskedStaticAvailable: Boolean = true,
        maskedRiggedAvailable: Boolean = true,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        if (shadowCasters.isEmpty()) return emptyList()
        val scratch = GlesShadowBatchScratch<T>()
        planShadowInstanceBatchesInto(
            shadowCasters = shadowCasters,
            riggedAvailable = riggedAvailable,
            maskedStaticAvailable = maskedStaticAvailable,
            maskedRiggedAvailable = maskedRiggedAvailable,
            scratch = scratch,
            maxInstancesPerBatch = maxInstancesPerBatch,
        )
        return scratch.batches.toList()
    }

    /**
     * Allocation-reusing variant of [planShadowInstanceBatches] backed by [scratch] for use inside
     * `GlesEnvironmentPasses.renderSunShadowMap`.
     */
    internal fun <T> planShadowInstanceBatchesInto(
        shadowCasters: List<GlesDrawItem<T>>,
        riggedAvailable: Boolean = true,
        maskedStaticAvailable: Boolean = true,
        maskedRiggedAvailable: Boolean = true,
        scratch: GlesShadowBatchScratch<T>,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ) {
        scratch.reset()
        if (shadowCasters.isEmpty()) return
        val cap = maxInstancesPerBatch.coerceIn(MIN_INSTANCES_PER_BATCH, MAX_INSTANCES_PER_BATCH)
        val outBatches = scratch.batches
        val groups = scratch.groupMap
        var activeProgramId: GlesShaderProgramId? = null

        fun flushActiveProgram() {
            val progId = activeProgramId ?: return
            if (groups.isEmpty()) return
            for (group in groups.values) {
                emitChunkedBatches(progId, group, cap, outBatches)
            }
            groups.clear()
        }

        for (i in shadowCasters.indices) {
            val item = shadowCasters[i]
            val selectedId =
                resolveShadowProgramId(
                    item = item,
                    riggedAvailable = riggedAvailable,
                    maskedStaticAvailable = maskedStaticAvailable,
                    maskedRiggedAvailable = maskedRiggedAvailable,
                )
            val eligibleStatic =
                !item.isTransparent &&
                    !item.isRigged &&
                    item.boneMatrices == null &&
                    !item.isSilhouette &&
                    item.textureAnim == null &&
                    (selectedId == GlesShaderProgramId.SHADOW_DEPTH || selectedId == GlesShaderProgramId.SHADOW_DEPTH_MASKED)
            if (!eligibleStatic) {
                flushActiveProgram()
                activeProgramId = null
                val single = scratch.acquireGroupList()
                single += item
                outBatches += GlesInstanceBatch(programId = selectedId, items = single)
                continue
            }
            if (activeProgramId != selectedId) {
                flushActiveProgram()
                activeProgramId = selectedId
            }
            val key: Any =
                if (selectedId == GlesShaderProgramId.SHADOW_DEPTH_MASKED) {
                    MaskedShadowBatchKey(
                        mesh = item.mesh,
                        doubleSided = item.doubleSided,
                        textureGlId = item.textureGlId,
                        textureFlipY = item.textureGlId != 0 && item.textureFlipY,
                        colorA = normalizeZero(item.colorA),
                        alphaCutoff = normalizeZero(item.alphaCutoff),
                        repeatU = normalizeZero(item.repeatU),
                        repeatV = normalizeZero(item.repeatV),
                        offsetU = normalizeZero(item.offsetU),
                        offsetV = normalizeZero(item.offsetV),
                        cosRot = normalizeZero(item.cosRot),
                        sinRot = normalizeZero(item.sinRot),
                        baseKhr = item.baseKhr,
                    )
                } else {
                    UnmaskedShadowBatchKey(
                        mesh = item.mesh,
                        doubleSided = item.doubleSided,
                    )
                }
            var list = groups[key]
            if (list == null) {
                list = scratch.acquireGroupList()
                groups[key] = list
            }
            list += item
        }
        flushActiveProgram()
    }

    internal fun <T> sortOpaqueInPlace(items: MutableList<GlesDrawItem<T>>) {
        items.sortWith(OPAQUE_COMPARATOR)
    }

    internal fun <T> sortTransparentInPlace(items: MutableList<GlesDrawItem<T>>) {
        items.sortWith(TRANSPARENT_COMPARATOR)
    }

    /**
     * Returns `true` when [a] and [b] share the same primary opaque pass sort keys
     * (`resolveProgramId`, `isRigged`, `skeletonGroupKey`, `alphaCutoff > 0f`, and coarse
     * quantized depth bucket), allowing in-place replacement without re-sorting the opaque bucket.
     */
    internal fun <T> opaquePrimarySortKeyMatches(
        a: GlesDrawItem<T>,
        b: GlesDrawItem<T>,
    ): Boolean = resolveProgramId(a) == resolveProgramId(b) &&
        a.isRigged == b.isRigged &&
        a.skeletonGroupKey == b.skeletonGroupKey &&
        (a.alphaCutoff > 0f) == (b.alphaCutoff > 0f) &&
        quantizeOpaqueDepthBucket(a.distSq) == quantizeOpaqueDepthBucket(b.distSq)
}
