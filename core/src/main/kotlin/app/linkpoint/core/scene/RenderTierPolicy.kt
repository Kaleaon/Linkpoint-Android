package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import kotlin.math.roundToInt

/**
 * Deterministic per-[DeviceTier] rendering and native material-cache ceilings shared across
 * Filament (`WorldRenderer`), OpenGL ES (`GlesWorldRenderer`), `AdaptiveFrameGovernor`,
 * `FilamentRenderPolicy`, `WorldRenderOptimization`, and `Materials`.
 *
 * Pure-JVM model in `:core` with zero Android framework imports so all tier decisions run
 * in fast host unit tests without mutating user preferences.
 */
data class RenderTierPolicy(
    val tier: DeviceTier,
    /** Maximum dynamic-resolution scale factor permitted on this tier (`1.0f` = native). */
    val dynamicResMaxScale: Float,
    /** Minimum dynamic-resolution scale floor permitted on this tier. */
    val dynamicResMinScale: Float,
    /** Whether high-quality upscaling is allowed when dynamic resolution is active. */
    val allowHighQualityUpscaling: Boolean,
    /** Whether dynamic resolution scaling is forced active even when the user toggle is off. */
    val forceDynamicResolution: Boolean,
    /** Maximum dithering mode permitted on this tier. */
    val dithering: FilamentDithering,
    /** Maximum directional sun shadow cascade count permitted on this tier. */
    val maxSunShadowCascades: Int,
    /** Maximum square shadow-map resolution (px) permitted on this tier. */
    val maxShadowMapSize: Int,
    /** Maximum concurrent shadow-casting local point lights (6 cube faces each) permitted on this tier. */
    val maxPointLightShadows: Int = STANDARD_MAX_POINT_LIGHT_SHADOWS,
    /** Maximum per-face cube shadow-map resolution (px) for local point lights on this tier (`0` = disabled). */
    val maxPointShadowMapSize: Int = STANDARD_MAX_POINT_SHADOW_MAP_SIZE,
    /** Maximum Filament shadow filtering type permitted on this tier. */
    val maxShadowType: FilamentShadowType,
    /** Maximum Filament `View.RenderQuality.hdrColorBuffer` precision permitted on this tier. */
    val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.MEDIUM,
    /** Whether offscreen behind-water refraction passes are permitted on this tier. */
    val allowWaterRefraction: Boolean,
    /** Whether side-by-side dual-eye stereoscopic preview is permitted on this tier. */
    val allowStereoPreview: Boolean = true,
    /** Whether amortized local reflection probe cubemap capture is permitted on this tier. */
    val allowLocalProbeCapture: Boolean = allowWaterRefraction,
    /** Maximum square local reflection probe cubemap dimension (px) permitted on this tier (`0` = disabled). */
    val maxLocalProbeCubemapSize: Int = if (allowLocalProbeCapture) STANDARD_MAX_LOCAL_PROBE_CUBEMAP_SIZE else CONSTRAINED_MAX_LOCAL_PROBE_CUBEMAP_SIZE,
    /** Base square pixel dimension for dynamic sky IBL cubemap generation on this tier. */
    val skyCubemapSize: Int = STANDARD_SKY_CUBEMAP_SIZE,
    /** Whether dedicated offscreen planar mirror passes are permitted on this tier. */
    val allowPlanarMirrors: Boolean = allowWaterRefraction,
    /** Whether dedicated offscreen planar water reflection passes are permitted on this tier. */
    val allowWaterPlanarReflection: Boolean = allowPlanarMirrors,
    /** Whether MSAA (> 1x), TAA, SSAO, and SSR are permitted on this tier. */
    val allowHeavyPostAndAa: Boolean,
    /** Whether optional post-FX (bloom, depth of field, weather precipitation) are capped off. */
    val capOptionalPostFx: Boolean,
    /** Maximum cached unlit `MaterialInstance` slots in `Materials`. */
    val maxUnlitMaterialInstances: Int,
    /** Maximum cached opaque lit `MaterialInstance` slots in `Materials`. */
    val maxLitMaterialInstances: Int,
    /** Maximum cached masked lit `MaterialInstance` slots in `Materials`. */
    val maxLitMaskedMaterialInstances: Int,
    /** Maximum cached transparent lit `MaterialInstance` slots in `Materials`. */
    val maxLitBlendMaterialInstances: Int,
    /** Maximum cached planar mirror `MaterialInstance` slots in `Materials` (`0` on constrained devices). */
    val maxMirrorMaterialInstances: Int = if (allowPlanarMirrors) STANDARD_MAX_MIRROR_INSTANCES else CONSTRAINED_MAX_MIRROR_INSTANCES,
    /** Whether lit translucent blending (`prim_lit_blend` / `prim_lit_blend_2pass`) is permitted on this tier. */
    val allowLitBlend: Boolean = true,
    /** Whether two-pass double-sided blending (`prim_lit_blend_2pass` / `prim_blend_2pass`) is permitted on this tier. */
    val allowTwoPassBlend: Boolean = true,
    /** Whether Filament screen-space refraction (`prim_lit_refract`) is permitted on this tier. */
    val allowScreenSpaceRefraction: Boolean = true,
    /** Whether extended glTF PBR shaders (`prim_lit_ext*`) and their extended maps / ORM repacks are permitted on this tier. */
    val allowExtendedPbr: Boolean = true,
    /** Maximum cached refractive lit `MaterialInstance` slots in `Materials` (`0` on constrained devices). */
    val maxLitRefractMaterialInstances: Int = if (allowScreenSpaceRefraction) STANDARD_MAX_LIT_REFRACT_INSTANCES else CONSTRAINED_MAX_LIT_REFRACT_INSTANCES,
    /** Whether dedicated Filament subsurface avatar skin materials (`avatar_skin_sss` / `avatar_skin_sss_mask`) are permitted on this tier. */
    val allowAvatarSkinSubsurface: Boolean = true,
    /** Maximum cached opaque subsurface avatar skin `MaterialInstance` slots in `Materials` (`0` on constrained devices). */
    val maxAvatarSkinSssMaterialInstances: Int = if (allowAvatarSkinSubsurface) STANDARD_MAX_AVATAR_SKIN_SSS_INSTANCES else CONSTRAINED_MAX_AVATAR_SKIN_SSS_INSTANCES,
    /** Maximum cached masked subsurface avatar skin `MaterialInstance` slots in `Materials` (`0` on constrained devices). */
    val maxAvatarSkinSssMaskMaterialInstances: Int = if (allowAvatarSkinSubsurface) STANDARD_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES else CONSTRAINED_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES,
    /** Square pixel dimension for Filament PBR terrain normal/MR `SAMPLER_2D_ARRAY` textures. */
    val terrainPbrArrayDimension: Int = STANDARD_TERRAIN_PBR_ARRAY_DIMENSION,
    /** Maximum cached CPU-side PBR terrain normal/MR slice `ByteArray` entries in `TerrainPbrSliceCache`. */
    val maxTerrainPbrSliceCacheEntries: Int = STANDARD_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES,
    /** Maximum media texture dimension (px) permitted on this tier. */
    val maxMediaTextureDimension: Int = STANDARD_MAX_MEDIA_TEXTURE_DIMENSION,
    /** Whether secondary PBR/legacy material maps (normal, metallic-roughness/specular, emissive) are allowed. */
    val allowSecondaryMaterialMaps: Boolean = true,
    /** Integer divisor applied to base-color target dimension when fetching secondary material maps (`1` = full). */
    val secondaryMapDimensionDivisor: Int = STANDARD_SECONDARY_MAP_DIMENSION_DIVISOR,
    /** Hard maximum square dimension (px) for secondary material maps on this tier. */
    val secondaryMapMaxDimension: Int = UNRESTRICTED_SECONDARY_MAP_MAX_DIMENSION,
    /** Maximum camera distance (meters) at which secondary material maps are fetched and bound. */
    val secondaryMapMaxDistanceMeters: Float = UNRESTRICTED_SECONDARY_MAP_DISTANCE_METERS,
    /** Maximum active diagnostic category beacons permitted on this tier. */
    val maxCategoryBeacons: Int = STANDARD_MAX_CATEGORY_BEACONS,
    /**
     * Maximum number of non-self, non-impostor (full-detail) avatars permitted simultaneously
     * on this tier ([UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS] = unlimited).
     */
    val maxNonImpostorAvatars: Int = UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
    /**
     * Maximum number of actively skinned world Animesh (`ownerAvatar == null`) roots permitted
     * simultaneously on this tier ([UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH] = unlimited).
     */
    val maxActiveWorldAnimesh: Int = UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
    /**
     * Minimum fraction (`0f..1f`) of `effectiveMaxDrawnObjects` reserved for tier-2 world geometry
     * before tier-1 nearby avatars and attachments consume remaining draw slots (`0f` = disabled).
     */
    val minWorldGeometryShare: Float = UNRESTRICTED_MIN_WORLD_GEOMETRY_SHARE,
    /**
     * Maximum Avatar Rendering Cost (ARC) safety ceiling for exempt avatars (`ALWAYS_RENDER` or
     * `alwaysShowFriends` matches) on this tier ([UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY] =
     * unrestricted up to the crasher spike threshold).
     */
    val exemptMaxAvatarComplexity: Int = UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
    /**
     * Maximum number of non-self remote avatars permitted to allocate dedicated facial vertex
     * morph buffers simultaneously on this tier ([UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS] = unlimited).
     */
    val maxMorphedRemoteAvatars: Int = UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
    /**
     * Maximum camera distance (meters) at which non-self remote avatars enable classic facial
     * vertex morphs ([UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS] = unlimited).
     */
    val avatarMorphMaxDistanceMeters: Float = UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
    /**
     * Maximum effective avatar attachment mesh LOD factor permitted on this tier
     * ([UNRESTRICTED_MAX_AVATAR_LOD_FACTOR] = 4.0f).
     */
    val maxAvatarLodFactor: Float = UNRESTRICTED_MAX_AVATAR_LOD_FACTOR,
    /**
     * Maximum number of rendered body attachments per non-self remote avatar permitted on this
     * tier ([UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR] = unlimited).
     */
    val maxAttachmentsPerAvatar: Int = UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
) {
    /** Total bounded `MaterialInstance` slots across all four `Materials` caches. */
    val totalMaterialCacheSlots: Int
        get() = maxUnlitMaterialInstances +
            maxLitMaterialInstances +
            maxLitMaskedMaterialInstances +
            maxLitBlendMaterialInstances

    /**
     * Returns whether secondary material maps are permitted at [distanceMeters] on this tier,
     * applying [hysteresisMeters] when [currentlyBound] is `true` so objects hovering near the
     * distance cutoff do not oscillate between bound and unbound materials.
     */
    fun allowsSecondaryMapsAtDistance(
        distanceMeters: Float,
        currentlyBound: Boolean = false,
        hysteresisMeters: Float = DEFAULT_SECONDARY_MAP_DISTANCE_HYSTERESIS_METERS,
    ): Boolean {
        if (!allowSecondaryMaterialMaps) return false
        if (!secondaryMapMaxDistanceMeters.isFinite()) return true
        if (!distanceMeters.isFinite()) return false
        val safeHysteresis = if (currentlyBound) hysteresisMeters.coerceAtLeast(0f) else 0f
        return distanceMeters <= secondaryMapMaxDistanceMeters + safeHysteresis
    }

    /**
     * Resolves the secondary-map target max dimension for a face whose base-color texture uses
     * [baseTargetDimension], clamping to [secondaryMapMaxDimension] while preserving [baseTargetDimension]
     * untouched when [secondaryMapDimensionDivisor] is `1` and [secondaryMapMaxDimension] is not lower.
     */
    fun resolveSecondaryMapTargetDimension(
        baseTargetDimension: Int,
        minDimension: Int = MIN_SECONDARY_MAP_DIMENSION,
    ): Int {
        if (!allowSecondaryMaterialMaps) return 0
        val safeBase = baseTargetDimension.coerceAtLeast(1)
        val safeDivisor = secondaryMapDimensionDivisor.coerceAtLeast(1)
        val safeMax = secondaryMapMaxDimension.coerceAtLeast(1)
        if (safeDivisor == 1 && safeMax >= safeBase) return safeBase
        val scaled = (safeBase / safeDivisor).coerceAtLeast(1)
        val floorDim = minOf(safeBase, minDimension.coerceAtLeast(1), safeMax)
        return scaled.coerceAtLeast(floorDim).coerceAtMost(safeMax)
    }

    /**
     * Resolve the active non-impostor non-self avatar cap by scaling [maxNonImpostorAvatars]
     * with [scale] (from `AdaptiveFrameGovernor`) and clamping to [ceiling], preserving
     * [UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS] when both tier and governor are unrestricted.
     */
    fun resolveEffectiveMaxNonImpostorAvatars(
        scale: Float = 1.0f,
        ceiling: Int = UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
        minCap: Int = MIN_SCALED_NON_IMPOSTOR_AVATARS,
    ): Int = resolveScaledCrowdCap(
        baseCap = maxNonImpostorAvatars,
        scale = scale,
        ceiling = ceiling,
        minCap = minCap,
        unrestrictedValue = UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
    )

    /**
     * Resolve the active per-avatar body attachment cap for remote avatars by scaling
     * [maxAttachmentsPerAvatar] with [scale] (from `AdaptiveFrameGovernor`) and clamping to
     * [ceiling], preserving [UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR] when both tier and
     * governor are unrestricted.
     */
    fun resolveEffectiveMaxAttachmentsPerAvatar(
        scale: Float = 1.0f,
        ceiling: Int = UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        minCap: Int = MIN_SCALED_ATTACHMENTS_PER_AVATAR,
    ): Int = resolveScaledCrowdCap(
        baseCap = maxAttachmentsPerAvatar,
        scale = scale,
        ceiling = ceiling,
        minCap = minCap,
        unrestrictedValue = UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
    )

    /**
     * Resolve the active maximum avatar attachment mesh LOD factor ceiling combining this tier's
     * [maxAvatarLodFactor] with any governor/thermal [ceiling].
     */
    fun resolveEffectiveMaxAvatarLodFactor(
        ceiling: Float = UNRESTRICTED_MAX_AVATAR_LOD_FACTOR,
    ): Float {
        val tierCap = if (maxAvatarLodFactor.isFinite() && maxAvatarLodFactor > 0f) {
            maxAvatarLodFactor
        } else {
            UNRESTRICTED_MAX_AVATAR_LOD_FACTOR
        }
        val govCap = if (ceiling.isFinite() && ceiling > 0f) {
            ceiling
        } else {
            UNRESTRICTED_MAX_AVATAR_LOD_FACTOR
        }
        return minOf(tierCap, govCap)
    }

    /**
     * Resolve the active world Animesh skinning cap by scaling [maxActiveWorldAnimesh]
     * with [scale] (from `AdaptiveFrameGovernor`) and clamping to [ceiling], preserving
     * [UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH] when both tier and governor are unrestricted.
     */
    fun resolveEffectiveMaxActiveWorldAnimesh(
        scale: Float = 1.0f,
        ceiling: Int = UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
        minCap: Int = MIN_SCALED_ACTIVE_WORLD_ANIMESH,
    ): Int = resolveScaledCrowdCap(
        baseCap = maxActiveWorldAnimesh,
        scale = scale,
        ceiling = ceiling,
        minCap = minCap,
        unrestrictedValue = UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
    )

    /**
     * Resolve the active minimum fraction of `effectiveMaxDrawnObjects` reserved for tier-2
     * world geometry, combining this tier's [minWorldGeometryShare] with any governor [floorShare],
     * lowering the floor to [PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE] when [degradationPriority]
     * is [GovernorDegradationPriority.PROTECT_AVATARS], and raising the active floor to
     * [PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE] when [degradationPriority] is
     * [GovernorDegradationPriority.PROTECT_WORLD].
     */
    fun resolveEffectiveMinWorldGeometryShare(
        floorShare: Float = 0f,
        degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
    ): Float {
        val tierShare = if (minWorldGeometryShare.isFinite()) minWorldGeometryShare.coerceIn(0f, 1f) else 0f
        val safeFloor = if (floorShare.isFinite()) floorShare.coerceIn(0f, 1f) else 0f
        val baseShare = maxOf(tierShare, safeFloor)
        if (baseShare <= 0f) return 0f
        return when (degradationPriority) {
            GovernorDegradationPriority.PROTECT_AVATARS ->
                minOf(baseShare, PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE)

            GovernorDegradationPriority.PROTECT_WORLD ->
                maxOf(baseShare, PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE)

            GovernorDegradationPriority.BALANCED -> baseShare
        }
    }

    /**
     * Resolve the active ARC safety ceiling for exempt avatars (`ALWAYS_RENDER` and
     * `alwaysShowFriends` matches) by scaling [exemptMaxAvatarComplexity] with [scale] (from
     * `AdaptiveFrameGovernor`) and clamping to [ceiling], preserving
     * [UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY] (`0`) when both tier and governor are
     * unrestricted.
     */
    fun resolveEffectiveExemptMaxAvatarComplexity(
        scale: Float = 1.0f,
        ceiling: Int = UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        minCap: Int = MIN_CONSTRAINED_EXEMPT_MAX_AVATAR_COMPLEXITY,
    ): Int {
        val hasCeiling = ceiling > 0
        if (exemptMaxAvatarComplexity <= 0) {
            return if (hasCeiling) ceiling else UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY
        }
        val safeScale = if (scale.isFinite()) scale.coerceIn(0.1f, 1.0f) else 1.0f
        val scaled = if (safeScale >= 0.999f) {
            exemptMaxAvatarComplexity
        } else {
            val floor = minOf(exemptMaxAvatarComplexity, minCap.coerceAtLeast(1))
            (exemptMaxAvatarComplexity * safeScale).roundToInt().coerceAtLeast(floor)
        }
        return if (hasCeiling) minOf(scaled, ceiling) else scaled
    }

    /**
     * Resolve the active cap on simultaneously morphed non-self remote avatars by scaling
     * [maxMorphedRemoteAvatars] with [scale] (from `AdaptiveFrameGovernor`) and clamping to
     * [ceiling], preserving [UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS] when both tier and governor
     * are unrestricted.
     */
    fun resolveEffectiveMaxMorphedRemoteAvatars(
        scale: Float = 1.0f,
        ceiling: Int = UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
        minCap: Int = MIN_SCALED_MORPHED_REMOTE_AVATARS,
    ): Int = resolveScaledCrowdCap(
        baseCap = maxMorphedRemoteAvatars,
        scale = scale,
        ceiling = ceiling,
        minCap = minCap,
        unrestrictedValue = UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
    )

    /**
     * Resolve the active maximum camera distance (meters) for non-self remote avatar facial
     * vertex morphs, taking the tighter finite bound of [avatarMorphMaxDistanceMeters] and
     * [ceilingMeters].
     */
    fun resolveEffectiveAvatarMorphMaxDistanceMeters(
        ceilingMeters: Float = UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
    ): Float {
        val tierLimit = if (avatarMorphMaxDistanceMeters.isFinite() && avatarMorphMaxDistanceMeters > 0f) {
            avatarMorphMaxDistanceMeters
        } else {
            UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS
        }
        val ceilingLimit = if (ceilingMeters.isFinite() && ceilingMeters > 0f) {
            ceilingMeters
        } else {
            UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS
        }
        return minOf(tierLimit, ceilingLimit)
    }

    /**
     * Returns whether classic facial vertex morphs are permitted at [distanceMeters] on this tier.
     * The user's own avatar ([isSelf]) is always eligible regardless of tier or distance.
     * Applies [hysteresisMeters] when [currentlyMorphed] is `true` to prevent oscillation near the
     * distance cutoff.
     */
    fun allowsAvatarVertexMorphAtDistance(
        distanceMeters: Float,
        isSelf: Boolean = false,
        currentlyMorphed: Boolean = false,
        maxDistanceMeters: Float = avatarMorphMaxDistanceMeters,
        hysteresisMeters: Float = DEFAULT_AVATAR_MORPH_DISTANCE_HYSTERESIS_METERS,
    ): Boolean = Companion.allowsAvatarVertexMorphAtDistance(
        distanceMeters = distanceMeters,
        isSelf = isSelf,
        currentlyMorphed = currentlyMorphed,
        maxDistanceMeters = maxDistanceMeters,
        hysteresisMeters = hysteresisMeters,
    )

    /**
     * Returns whether the Filament material identified by [name] is enabled on this tier.
     *
     * On [DeviceTier.CONSTRAINED], optional post-FX (`aurora_sky`, `god_rays`), local reflection
     * probe GGX prefiltering (`probe_ggx_prefilter`), dedicated planar mirrors (`prim_mirror`),
     * directional shadow-receiving water (`water_lit`), lit translucent blending
     * (`prim_lit_blend`), and two-pass blend materials (`prim_blend_2pass`, `prim_lit_blend_2pass`)
     * are disabled, while `beacon`, `weather_precip`, and remaining core world materials remain
     * enabled.
     */
    fun isMaterialEnabled(name: String): Boolean = when (name) {
        MATERIAL_AURORA_SKY,
        MATERIAL_GOD_RAYS,
        -> !capOptionalPostFx

        MATERIAL_PROBE_GGX_PREFILTER -> allowLocalProbeCapture

        MATERIAL_PRIM_MIRROR -> allowPlanarMirrors

        MATERIAL_WATER_LIT -> tier != DeviceTier.CONSTRAINED

        MATERIAL_PRIM_BLEND_2PASS -> allowTwoPassBlend

        MATERIAL_PRIM_LIT_BLEND -> allowLitBlend

        MATERIAL_PRIM_LIT_BLEND_2PASS -> allowLitBlend && allowTwoPassBlend

        MATERIAL_PRIM_LIT_EXT,
        MATERIAL_PRIM_LIT_EXT_MASK,
        MATERIAL_PRIM_LIT_EXT_PROBE,
        MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
        MATERIAL_PRIM_LIT_EXT_PROJ,
        MATERIAL_PRIM_LIT_EXT_PROJ_MASK,
        MATERIAL_PRIM_LIT_EXT_FL2,
        MATERIAL_PRIM_LIT_EXT_FL2_MASK,
        MATERIAL_PRIM_LIT_EXT_FL3,
        MATERIAL_PRIM_LIT_EXT_FL3_MASK,
        -> allowExtendedPbr

        MATERIAL_PRIM_LIT_EXT_BLEND,
        MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
        MATERIAL_PRIM_LIT_EXT_PROJ_BLEND,
        MATERIAL_PRIM_LIT_EXT_FL2_BLEND,
        MATERIAL_PRIM_LIT_EXT_FL3_BLEND,
        -> allowLitBlend && allowExtendedPbr

        MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
        MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
        MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
        MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS,
        MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS,
        -> allowLitBlend && allowTwoPassBlend && allowExtendedPbr

        MATERIAL_PRIM_LIT_REFRACT,
        MATERIAL_PRIM_LIT_REFRACT_THIN,
        MATERIAL_PRIM_LIT_REFRACT_FL2,
        MATERIAL_PRIM_LIT_REFRACT_THIN_FL2,
        -> allowScreenSpaceRefraction

        MATERIAL_AVATAR_SKIN_SSS,
        MATERIAL_AVATAR_SKIN_SSS_MASK,
        -> allowAvatarSkinSubsurface

        else -> true
    }

    /**
     * Returns the ordered subset of [optionalNames] enabled on this tier.
     */
    fun filterOptionalMaterialNames(optionalNames: List<String>): List<String> = optionalNames.filter(::isMaterialEnabled)

    /**
     * Returns the ordered subset of [materialNames] eligible for background shader variant warmup
     * on this tier, omitting disabled tier materials and skipping two-pass blend variants when
     * [allowTwoPassBlend] is `false`.
     */
    fun filterWarmupMaterialNames(
        materialNames: List<String>,
        allowTwoPassBlend: Boolean = true,
    ): List<String> = materialNames.filter { name ->
        isMaterialEnabled(name) && (allowTwoPassBlend || !isTwoPassBlendMaterial(name))
    }

    /**
     * Returns the ordered subset of [candidateNames] that are enabled on this tier and not yet
     * present in [loadedNames]. Used when upgrading to a higher [DeviceTier] at runtime.
     */
    fun missingEnabledMaterials(
        candidateNames: List<String>,
        loadedNames: Set<String>,
    ): List<String> = candidateNames.filter { name ->
        isMaterialEnabled(name) && name !in loadedNames
    }

    companion object {
        const val CONSTRAINED_DYNAMIC_RES_MAX_SCALE: Float = 0.80f
        const val CONSTRAINED_DYNAMIC_RES_MIN_SCALE: Float = 0.55f
        const val STANDARD_DYNAMIC_RES_MAX_SCALE: Float = 1.0f
        const val STANDARD_DYNAMIC_RES_MIN_SCALE: Float = 0.70f

        const val CONSTRAINED_MAX_SUN_CASCADES: Int = 1
        const val STANDARD_MAX_SUN_CASCADES: Int = 4

        const val CONSTRAINED_MAX_SHADOW_MAP_SIZE: Int = 1024
        const val STANDARD_MAX_SHADOW_MAP_SIZE: Int = 2048

        const val CONSTRAINED_MAX_POINT_LIGHT_SHADOWS: Int = 0
        const val STANDARD_MAX_POINT_LIGHT_SHADOWS: Int = 1
        const val HIGH_END_MAX_POINT_LIGHT_SHADOWS: Int = 2

        const val CONSTRAINED_MAX_POINT_SHADOW_MAP_SIZE: Int = 0
        const val STANDARD_MAX_POINT_SHADOW_MAP_SIZE: Int = POINT_SHADOW_MAP_SIZE_MIN
        const val HIGH_END_MAX_POINT_SHADOW_MAP_SIZE: Int = POINT_SHADOW_MAP_SIZE_MAX

        const val CONSTRAINED_MAX_LOCAL_PROBE_CUBEMAP_SIZE: Int = 0
        const val STANDARD_MAX_LOCAL_PROBE_CUBEMAP_SIZE: Int = 128
        const val HIGH_END_MAX_LOCAL_PROBE_CUBEMAP_SIZE: Int = 256

        const val CONSTRAINED_SKY_CUBEMAP_SIZE: Int = 32
        const val STANDARD_SKY_CUBEMAP_SIZE: Int = 64

        const val CONSTRAINED_MAX_UNLIT_INSTANCES: Int = 256
        const val CONSTRAINED_MAX_LIT_INSTANCES: Int = 256
        const val CONSTRAINED_MAX_LIT_MASKED_INSTANCES: Int = 128
        const val CONSTRAINED_MAX_LIT_BLEND_INSTANCES: Int = 0
        const val CONSTRAINED_MAX_MIRROR_INSTANCES: Int = 0
        const val CONSTRAINED_MAX_LIT_REFRACT_INSTANCES: Int = 0
        const val CONSTRAINED_MAX_AVATAR_SKIN_SSS_INSTANCES: Int = 0
        const val CONSTRAINED_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES: Int = 0

        const val STANDARD_MAX_UNLIT_INSTANCES: Int = 512
        const val STANDARD_MAX_LIT_INSTANCES: Int = 512
        const val STANDARD_MAX_LIT_MASKED_INSTANCES: Int = 256
        const val STANDARD_MAX_LIT_BLEND_INSTANCES: Int = 256
        const val STANDARD_MAX_MIRROR_INSTANCES: Int = 32
        const val STANDARD_MAX_LIT_REFRACT_INSTANCES: Int = 128
        const val STANDARD_MAX_AVATAR_SKIN_SSS_INSTANCES: Int = 128
        const val STANDARD_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES: Int = 64

        const val CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION: Int = 256
        const val STANDARD_TERRAIN_PBR_ARRAY_DIMENSION: Int = 512

        const val CONSTRAINED_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES: Int = 4
        const val STANDARD_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES: Int = 8

        const val CONSTRAINED_MAX_MEDIA_TEXTURE_DIMENSION: Int = 256
        const val STANDARD_MAX_MEDIA_TEXTURE_DIMENSION: Int = 1024
        const val HIGH_END_MAX_MEDIA_TEXTURE_DIMENSION: Int = 2048

        const val CONSTRAINED_SECONDARY_MAP_DIMENSION_DIVISOR: Int = 2
        const val CONSTRAINED_SECONDARY_MAP_MAX_DIMENSION: Int = 256
        const val CONSTRAINED_SECONDARY_MAP_MAX_DISTANCE_METERS: Float = 24f

        const val STANDARD_SECONDARY_MAP_DIMENSION_DIVISOR: Int = 1
        const val UNRESTRICTED_SECONDARY_MAP_MAX_DIMENSION: Int = Int.MAX_VALUE
        const val UNRESTRICTED_SECONDARY_MAP_DISTANCE_METERS: Float = Float.POSITIVE_INFINITY
        const val MIN_SECONDARY_MAP_DIMENSION: Int = 64
        const val DEFAULT_SECONDARY_MAP_DISTANCE_HYSTERESIS_METERS: Float = 4f

        const val CONSTRAINED_MAX_CATEGORY_BEACONS: Int = 16
        const val STANDARD_MAX_CATEGORY_BEACONS: Int = BeaconClassifier.DEFAULT_MAX_BEACONS

        const val UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS: Int = Int.MAX_VALUE
        const val UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH: Int = Int.MAX_VALUE
        const val UNRESTRICTED_MIN_WORLD_GEOMETRY_SHARE: Float = 0f

        const val CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS: Int = 8
        const val CONSTRAINED_MAX_ACTIVE_WORLD_ANIMESH: Int = 6
        const val CONSTRAINED_MIN_WORLD_GEOMETRY_SHARE: Float = 0.40f

        const val CONSERVE_MAX_NON_IMPOSTOR_AVATARS: Int = 12
        const val PROTECT_AVATARS_CONSERVE_MAX_NON_IMPOSTOR_AVATARS: Int = 20
        const val CONSERVE_MAX_ACTIVE_WORLD_ANIMESH: Int = 8
        const val PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH: Int = 16
        const val CONSERVE_MIN_WORLD_GEOMETRY_SHARE: Float = 0.35f
        const val PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE: Float = 0.15f
        const val PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE: Float = 0.55f

        const val MIN_SCALED_NON_IMPOSTOR_AVATARS: Int = 2
        const val MIN_SCALED_ACTIVE_WORLD_ANIMESH: Int = 2

        const val UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY: Int = 0
        const val CONSTRAINED_EXEMPT_MAX_AVATAR_COMPLEXITY: Int = 100_000
        const val MIN_CONSTRAINED_EXEMPT_MAX_AVATAR_COMPLEXITY: Int = 70_000
        const val CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY: Int = 150_000
        const val PROTECT_AVATARS_CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY: Int = 250_000

        const val UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS: Int = Int.MAX_VALUE
        const val CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS: Int = 4
        const val CONSERVE_MAX_MORPHED_REMOTE_AVATARS: Int = 6
        const val PROTECT_AVATARS_CONSERVE_MAX_MORPHED_REMOTE_AVATARS: Int = 12
        const val MIN_SCALED_MORPHED_REMOTE_AVATARS: Int = 1

        const val UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS: Float = Float.POSITIVE_INFINITY
        const val CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS: Float = 20f
        const val CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS: Float = 24f
        const val PROTECT_AVATARS_CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS: Float = 40f
        const val DEFAULT_AVATAR_MORPH_DISTANCE_HYSTERESIS_METERS: Float = 4f

        const val UNRESTRICTED_MAX_AVATAR_LOD_FACTOR: Float = 4.0f
        const val CONSTRAINED_MAX_AVATAR_LOD_FACTOR: Float = 1.5f
        const val CONSERVE_MAX_AVATAR_LOD_FACTOR: Float = 1.25f
        const val PROTECT_AVATARS_CONSERVE_MAX_AVATAR_LOD_FACTOR: Float = 3.0f

        const val UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR: Int = Int.MAX_VALUE
        const val CONSTRAINED_MAX_ATTACHMENTS_PER_AVATAR: Int = 16
        const val CONSERVE_MAX_ATTACHMENTS_PER_AVATAR: Int = 12
        const val PROTECT_AVATARS_CONSERVE_MAX_ATTACHMENTS_PER_AVATAR: Int = 24
        const val MIN_SCALED_ATTACHMENTS_PER_AVATAR: Int = 4

        fun allowsAvatarVertexMorphAtDistance(
            distanceMeters: Float,
            isSelf: Boolean = false,
            currentlyMorphed: Boolean = false,
            maxDistanceMeters: Float = UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
            hysteresisMeters: Float = DEFAULT_AVATAR_MORPH_DISTANCE_HYSTERESIS_METERS,
        ): Boolean {
            if (isSelf) return true
            if (!maxDistanceMeters.isFinite()) return true
            if (!distanceMeters.isFinite()) return false
            val safeHysteresis = if (currentlyMorphed) hysteresisMeters.coerceAtLeast(0f) else 0f
            return distanceMeters <= maxDistanceMeters + safeHysteresis
        }

        private fun resolveScaledCrowdCap(
            baseCap: Int,
            scale: Float,
            ceiling: Int,
            minCap: Int,
            unrestrictedValue: Int,
        ): Int {
            val safeCeiling = if (ceiling <= 0) unrestrictedValue else ceiling
            val baseRestricted = baseCap in 1 until unrestrictedValue
            if (!baseRestricted) {
                return safeCeiling
            }
            val safeScale = if (scale.isFinite()) scale.coerceIn(0.1f, 1.0f) else 1.0f
            val scaled = if (safeScale >= 0.999f) {
                baseCap
            } else {
                val floor = minOf(baseCap, minCap.coerceAtLeast(1))
                (baseCap * safeScale).roundToInt().coerceAtLeast(floor)
            }
            return minOf(scaled, safeCeiling)
        }

        const val MATERIAL_AURORA_SKY: String = "aurora_sky"
        const val MATERIAL_GOD_RAYS: String = "god_rays"
        const val MATERIAL_PROBE_GGX_PREFILTER: String = "probe_ggx_prefilter"
        const val MATERIAL_PRIM_MIRROR: String = "prim_mirror"
        const val MATERIAL_WATER_LIT: String = "water_lit"
        const val MATERIAL_PRIM_BLEND_2PASS: String = "prim_blend_2pass"
        const val MATERIAL_PRIM_LIT_BLEND: String = "prim_lit_blend"
        const val MATERIAL_PRIM_LIT_BLEND_2PASS: String = "prim_lit_blend_2pass"
        const val MATERIAL_PRIM_LIT_EXT: String = "prim_lit_ext"
        const val MATERIAL_PRIM_LIT_EXT_MASK: String = "prim_lit_ext_mask"
        const val MATERIAL_PRIM_LIT_EXT_BLEND: String = "prim_lit_ext_blend"
        const val MATERIAL_PRIM_LIT_EXT_BLEND_2PASS: String = "prim_lit_ext_blend_2pass"
        const val MATERIAL_PRIM_LIT_EXT_PROBE: String = "prim_lit_ext_probe"
        const val MATERIAL_PRIM_LIT_EXT_PROBE_MASK: String = "prim_lit_ext_probe_mask"
        const val MATERIAL_PRIM_LIT_EXT_PROBE_BLEND: String = "prim_lit_ext_probe_blend"
        const val MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS: String = "prim_lit_ext_probe_blend_2pass"
        const val MATERIAL_PRIM_LIT_EXT_PROJ: String = "prim_lit_ext_proj"
        const val MATERIAL_PRIM_LIT_EXT_PROJ_MASK: String = "prim_lit_ext_proj_mask"
        const val MATERIAL_PRIM_LIT_EXT_PROJ_BLEND: String = "prim_lit_ext_proj_blend"
        const val MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS: String = "prim_lit_ext_proj_blend_2pass"
        const val MATERIAL_PRIM_LIT_EXT_FL2: String = "prim_lit_ext_fl2"
        const val MATERIAL_PRIM_LIT_EXT_FL2_MASK: String = "prim_lit_ext_fl2_mask"
        const val MATERIAL_PRIM_LIT_EXT_FL2_BLEND: String = "prim_lit_ext_fl2_blend"
        const val MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS: String = "prim_lit_ext_fl2_blend_2pass"
        const val MATERIAL_PRIM_LIT_EXT_FL3: String = "prim_lit_ext_fl3"
        const val MATERIAL_PRIM_LIT_EXT_FL3_MASK: String = "prim_lit_ext_fl3_mask"
        const val MATERIAL_PRIM_LIT_EXT_FL3_BLEND: String = "prim_lit_ext_fl3_blend"
        const val MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS: String = "prim_lit_ext_fl3_blend_2pass"
        const val MATERIAL_PRIM_LIT_REFRACT: String = "prim_lit_refract"
        const val MATERIAL_PRIM_LIT_REFRACT_THIN: String = "prim_lit_refract_thin"
        const val MATERIAL_PRIM_LIT_REFRACT_FL2: String = "prim_lit_refract_fl2"
        const val MATERIAL_PRIM_LIT_REFRACT_THIN_FL2: String = "prim_lit_refract_thin_fl2"
        const val MATERIAL_AVATAR_SKIN_SSS: String = "avatar_skin_sss"
        const val MATERIAL_AVATAR_SKIN_SSS_MASK: String = "avatar_skin_sss_mask"

        fun isTwoPassBlendMaterial(name: String): Boolean = name == MATERIAL_PRIM_BLEND_2PASS ||
            name == MATERIAL_PRIM_LIT_BLEND_2PASS ||
            name == MATERIAL_PRIM_LIT_EXT_BLEND_2PASS ||
            name == MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS ||
            name == MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS ||
            name == MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS ||
            name == MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS

        val CONSTRAINED: RenderTierPolicy = RenderTierPolicy(
            tier = DeviceTier.CONSTRAINED,
            dynamicResMaxScale = CONSTRAINED_DYNAMIC_RES_MAX_SCALE,
            dynamicResMinScale = CONSTRAINED_DYNAMIC_RES_MIN_SCALE,
            allowHighQualityUpscaling = false,
            forceDynamicResolution = true,
            dithering = FilamentDithering.NONE,
            maxSunShadowCascades = CONSTRAINED_MAX_SUN_CASCADES,
            maxShadowMapSize = CONSTRAINED_MAX_SHADOW_MAP_SIZE,
            maxPointLightShadows = CONSTRAINED_MAX_POINT_LIGHT_SHADOWS,
            maxPointShadowMapSize = CONSTRAINED_MAX_POINT_SHADOW_MAP_SIZE,
            maxShadowType = FilamentShadowType.PCF,
            hdrColorBufferQuality = FilamentQualityLevel.MEDIUM,
            allowWaterRefraction = false,
            allowStereoPreview = false,
            skyCubemapSize = CONSTRAINED_SKY_CUBEMAP_SIZE,
            allowHeavyPostAndAa = false,
            capOptionalPostFx = true,
            maxUnlitMaterialInstances = CONSTRAINED_MAX_UNLIT_INSTANCES,
            maxLitMaterialInstances = CONSTRAINED_MAX_LIT_INSTANCES,
            maxLitMaskedMaterialInstances = CONSTRAINED_MAX_LIT_MASKED_INSTANCES,
            maxLitBlendMaterialInstances = CONSTRAINED_MAX_LIT_BLEND_INSTANCES,
            maxMirrorMaterialInstances = CONSTRAINED_MAX_MIRROR_INSTANCES,
            allowLitBlend = false,
            allowTwoPassBlend = false,
            allowScreenSpaceRefraction = false,
            allowExtendedPbr = false,
            maxLitRefractMaterialInstances = CONSTRAINED_MAX_LIT_REFRACT_INSTANCES,
            allowAvatarSkinSubsurface = false,
            maxAvatarSkinSssMaterialInstances = CONSTRAINED_MAX_AVATAR_SKIN_SSS_INSTANCES,
            maxAvatarSkinSssMaskMaterialInstances = CONSTRAINED_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES,
            terrainPbrArrayDimension = CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
            maxTerrainPbrSliceCacheEntries = CONSTRAINED_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES,
            maxMediaTextureDimension = CONSTRAINED_MAX_MEDIA_TEXTURE_DIMENSION,
            allowSecondaryMaterialMaps = true,
            secondaryMapDimensionDivisor = CONSTRAINED_SECONDARY_MAP_DIMENSION_DIVISOR,
            secondaryMapMaxDimension = CONSTRAINED_SECONDARY_MAP_MAX_DIMENSION,
            secondaryMapMaxDistanceMeters = CONSTRAINED_SECONDARY_MAP_MAX_DISTANCE_METERS,
            maxCategoryBeacons = CONSTRAINED_MAX_CATEGORY_BEACONS,
            maxNonImpostorAvatars = CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS,
            maxActiveWorldAnimesh = CONSTRAINED_MAX_ACTIVE_WORLD_ANIMESH,
            minWorldGeometryShare = CONSTRAINED_MIN_WORLD_GEOMETRY_SHARE,
            exemptMaxAvatarComplexity = CONSTRAINED_EXEMPT_MAX_AVATAR_COMPLEXITY,
            maxMorphedRemoteAvatars = CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS,
            avatarMorphMaxDistanceMeters = CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
            maxAvatarLodFactor = CONSTRAINED_MAX_AVATAR_LOD_FACTOR,
            maxAttachmentsPerAvatar = CONSTRAINED_MAX_ATTACHMENTS_PER_AVATAR,
        )

        val STANDARD: RenderTierPolicy = RenderTierPolicy(
            tier = DeviceTier.STANDARD,
            dynamicResMaxScale = STANDARD_DYNAMIC_RES_MAX_SCALE,
            dynamicResMinScale = STANDARD_DYNAMIC_RES_MIN_SCALE,
            allowHighQualityUpscaling = true,
            forceDynamicResolution = false,
            dithering = FilamentDithering.TEMPORAL,
            maxSunShadowCascades = STANDARD_MAX_SUN_CASCADES,
            maxShadowMapSize = STANDARD_MAX_SHADOW_MAP_SIZE,
            maxPointLightShadows = STANDARD_MAX_POINT_LIGHT_SHADOWS,
            maxPointShadowMapSize = STANDARD_MAX_POINT_SHADOW_MAP_SIZE,
            maxShadowType = FilamentShadowType.PCF,
            hdrColorBufferQuality = FilamentQualityLevel.HIGH,
            allowWaterRefraction = true,
            allowStereoPreview = true,
            skyCubemapSize = STANDARD_SKY_CUBEMAP_SIZE,
            allowHeavyPostAndAa = true,
            capOptionalPostFx = false,
            maxUnlitMaterialInstances = STANDARD_MAX_UNLIT_INSTANCES,
            maxLitMaterialInstances = STANDARD_MAX_LIT_INSTANCES,
            maxLitMaskedMaterialInstances = STANDARD_MAX_LIT_MASKED_INSTANCES,
            maxLitBlendMaterialInstances = STANDARD_MAX_LIT_BLEND_INSTANCES,
            maxMirrorMaterialInstances = STANDARD_MAX_MIRROR_INSTANCES,
            allowLitBlend = true,
            allowTwoPassBlend = true,
            allowScreenSpaceRefraction = true,
            allowExtendedPbr = true,
            maxLitRefractMaterialInstances = STANDARD_MAX_LIT_REFRACT_INSTANCES,
            allowAvatarSkinSubsurface = true,
            maxAvatarSkinSssMaterialInstances = STANDARD_MAX_AVATAR_SKIN_SSS_INSTANCES,
            maxAvatarSkinSssMaskMaterialInstances = STANDARD_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES,
            terrainPbrArrayDimension = STANDARD_TERRAIN_PBR_ARRAY_DIMENSION,
            maxTerrainPbrSliceCacheEntries = STANDARD_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES,
            maxMediaTextureDimension = STANDARD_MAX_MEDIA_TEXTURE_DIMENSION,
            allowSecondaryMaterialMaps = true,
            secondaryMapDimensionDivisor = STANDARD_SECONDARY_MAP_DIMENSION_DIVISOR,
            secondaryMapMaxDimension = UNRESTRICTED_SECONDARY_MAP_MAX_DIMENSION,
            secondaryMapMaxDistanceMeters = UNRESTRICTED_SECONDARY_MAP_DISTANCE_METERS,
            maxCategoryBeacons = STANDARD_MAX_CATEGORY_BEACONS,
        )

        val HIGH_END: RenderTierPolicy = STANDARD.copy(
            tier = DeviceTier.HIGH_END,
            maxPointLightShadows = HIGH_END_MAX_POINT_LIGHT_SHADOWS,
            maxPointShadowMapSize = HIGH_END_MAX_POINT_SHADOW_MAP_SIZE,
            maxShadowType = FilamentShadowType.PCSS,
            maxLocalProbeCubemapSize = HIGH_END_MAX_LOCAL_PROBE_CUBEMAP_SIZE,
            maxMediaTextureDimension = HIGH_END_MAX_MEDIA_TEXTURE_DIMENSION,
        )

        fun forTier(tier: DeviceTier): RenderTierPolicy = when (tier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED
            DeviceTier.STANDARD -> STANDARD
            DeviceTier.HIGH_END -> HIGH_END
        }
    }
}
