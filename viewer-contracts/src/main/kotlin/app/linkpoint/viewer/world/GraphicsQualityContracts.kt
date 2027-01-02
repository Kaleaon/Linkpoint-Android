package app.linkpoint.viewer.world

import androidx.annotation.StringRes
import app.linkpoint.core.EffectsQualityTier
import app.linkpoint.core.scene.GovernorDegradationPriority
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs

/**
 * Anti-aliasing mode for Filament's 3D viewport (`View.antiAliasing`,
 * `View.temporalAntiAliasingOptions`, and `View.multiSampleAntiAliasingOptions`).
 */
enum class AntiAliasingMode(
    val key: String,
    val label: String,
    val shortLabel: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val shortLabelRes: Int,
) {
    NONE(
        key = "none",
        label = "Off",
        shortLabel = "Off",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_NONE),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_NONE_SHORT_LABEL),
    ),
    FXAA(
        key = "fxaa",
        label = "FXAA",
        shortLabel = "FXAA",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_FXAA),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_FXAA_SHORT_LABEL),
    ),
    TAA(
        key = "taa",
        label = "TAA",
        shortLabel = "TAA",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_TAA),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_TAA_SHORT_LABEL),
    ),
    MSAA_4X(
        key = "msaa_4x",
        label = "MSAA 4x",
        shortLabel = "MSAA 4x",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_MSAA_4X),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_MSAA_4X_SHORT_LABEL),
    ),
    ;

    companion object {
        val DEFAULT: AntiAliasingMode = FXAA

        fun byKey(key: String?): AntiAliasingMode = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Screen-Space Ambient Occlusion (SSAO) quality tier mapped to Filament's
 * `View.AmbientOcclusionOptions`.
 */
enum class SsaoQuality(
    val key: String,
    val label: String,
    val shortLabel: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val shortLabelRes: Int,
) {
    OFF(
        key = "off",
        label = "Off",
        shortLabel = "Off",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_OFF),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_OFF_SHORT_LABEL),
    ),
    LOW(
        key = "low",
        label = "Low",
        shortLabel = "Low",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_LOW),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_LOW_SHORT_LABEL),
    ),
    MEDIUM(
        key = "medium",
        label = "Medium",
        shortLabel = "Med",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_MEDIUM),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_MEDIUM_SHORT_LABEL),
    ),
    HIGH(
        key = "high",
        label = "High",
        shortLabel = "High",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_HIGH),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SSAO_QUALITY_HIGH_SHORT_LABEL),
    ),
    ;

    companion object {
        val DEFAULT: SsaoQuality = MEDIUM

        fun byKey(key: String?): SsaoQuality = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Explicit user-selectable effects budget tier controlling local light, particle, and weather
 * drop ceilings shared across Filament and OpenGL ES (capped by device tier, thermal throttling,
 * Battery Saver, and AdaptiveFrameGovernor).
 */
enum class EffectsBudgetTier(
    val key: String,
    val label: String,
    val shortLabel: String,
    val maxFilamentLocalLights: Int,
    val maxGlesLocalLights: Int,
    val maxParticles: Int,
    val maxWeatherDrops: Int,
) {
    LOW(
        key = "low",
        label = "Low",
        shortLabel = "Low",
        maxFilamentLocalLights = 6,
        maxGlesLocalLights = 4,
        maxParticles = 256,
        maxWeatherDrops = 256,
    ),
    MEDIUM(
        key = "medium",
        label = "Medium",
        shortLabel = "Med",
        maxFilamentLocalLights = 16,
        maxGlesLocalLights = 12,
        maxParticles = 1024,
        maxWeatherDrops = 640,
    ),
    HIGH(
        key = "high",
        label = "High",
        shortLabel = "High",
        maxFilamentLocalLights = 20,
        maxGlesLocalLights = 16,
        maxParticles = 1280,
        maxWeatherDrops = 768,
    ),
    ULTRA(
        key = "ultra",
        label = "Ultra",
        shortLabel = "Ultra",
        maxFilamentLocalLights = 24,
        maxGlesLocalLights = 24,
        maxParticles = 1536,
        maxWeatherDrops = 1024,
    ),
    ;

    fun toCoreQualityTier(): EffectsQualityTier = when (this) {
        LOW -> EffectsQualityTier.LOW
        MEDIUM -> EffectsQualityTier.MEDIUM
        HIGH -> EffectsQualityTier.HIGH
        ULTRA -> EffectsQualityTier.ULTRA
    }

    companion object {
        val DEFAULT: EffectsBudgetTier = MEDIUM

        fun byKey(key: String?): EffectsBudgetTier = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT

        fun forPresetLevel(level: Int): EffectsBudgetTier = when (level.coerceIn(0, 6)) {
            0 -> LOW
            1, 2 -> MEDIUM
            3 -> HIGH
            else -> ULTRA
        }
    }
}

/**
 * Per-avatar PBR material policy controlling glTF 2.0 PBR and secondary material maps on
 * avatar body attachments independently of world prims and terrain.
 */
enum class AvatarPbrMaterialsMode(
    val key: String,
    val label: String,
    val shortLabel: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val shortLabelRes: Int,
) {
    MATCH_WORLD(
        key = "match_world",
        label = "Match World",
        shortLabel = "Match",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_MATCH_WORLD),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_MATCH_WORLD_SHORT_LABEL),
    ),
    FULL(
        key = "full",
        label = "Full PBR",
        shortLabel = "Full",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_FULL),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_FULL_SHORT_LABEL),
    ),
    BASE_COLOR_ONLY(
        key = "base_color_only",
        label = "Base Color Only",
        shortLabel = "Base",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_BASE_COLOR_ONLY),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_BASE_COLOR_ONLY_SHORT_LABEL),
    ),
    OFF(
        key = "off",
        label = "Off",
        shortLabel = "Off",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_OFF),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_OFF_SHORT_LABEL),
    ),
    ;

    companion object {
        val DEFAULT: AvatarPbrMaterialsMode = MATCH_WORLD

        fun byKey(key: String?): AvatarPbrMaterialsMode = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Pure clamping bounds and defaults for user-configurable 3D graphics settings, shared between
 * `:viewer-data` (`Prefs`), `:viewer-contracts` (`GraphicsQualitySnapshot`), and `:world`.
 */
object RenderSettingBounds {
    const val MIN_BASE_PRESET_LEVEL: Int = 0
    const val MAX_BASE_PRESET_LEVEL: Int = 6
    const val DEFAULT_BASE_PRESET_LEVEL: Int = 2

    const val MIN_ANISOTROPY_LEVEL: Float = 0f
    const val MAX_ANISOTROPY_LEVEL: Float = 8f
    const val DEFAULT_ANISOTROPY_LEVEL: Float = 4f
    val ANISOTROPY_LEVEL_TIERS: List<Float> = listOf(0f, 2f, 4f, 8f)

    const val MIN_DRAW_DISTANCE_METERS: Float = 32f
    const val MAX_DRAW_DISTANCE_METERS: Float = 512f
    const val DEFAULT_DRAW_DISTANCE_METERS: Float = 128f
    const val MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS: Float = 64f

    const val PROGRESSIVE_DRAW_DISTANCE_START_METERS: Float = 32f
    const val MIN_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS: Int = 5
    const val MAX_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS: Int = 30
    const val DEFAULT_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS: Int = 20

    const val MIN_DRAWN_OBJECTS: Int = 300
    const val MAX_DRAWN_OBJECTS: Int = 2500
    const val DEFAULT_DRAWN_OBJECTS: Int = 1000
    const val MIN_EFFECTIVE_DRAWN_OBJECTS_FLOOR: Int = 150

    const val MIN_LOD_FACTOR: Float = 0.5f
    const val MAX_LOD_FACTOR: Float = 4.0f
    const val DEFAULT_LOD_FACTOR: Float = 1.25f
    const val MIN_EFFECTIVE_LOD_FACTOR_FLOOR: Float = 0.25f

    const val MIN_AVATAR_PHYSICS_DETAIL: Float = 0.0f
    const val MAX_AVATAR_PHYSICS_DETAIL: Float = 1.0f
    const val DEFAULT_AVATAR_PHYSICS_DETAIL: Float = 0.75f

    const val MAX_AVATAR_COMPLEXITY_UNLIMITED: Int = 0
    const val MIN_MAX_AVATAR_COMPLEXITY: Int = 15_000
    const val MAX_MAX_AVATAR_COMPLEXITY: Int = 350_000

    const val MAX_NON_IMPOSTOR_AVATARS_AUTO: Int = -1
    const val MAX_NON_IMPOSTOR_AVATARS_UNLIMITED: Int = 0
    const val MIN_MAX_NON_IMPOSTOR_AVATARS: Int = 1
    const val MAX_MAX_NON_IMPOSTOR_AVATARS: Int = 65

    const val AVATAR_LOD_FACTOR_MATCH_WORLD: Float = 0f
    const val MIN_AVATAR_LOD_FACTOR: Float = 0.5f
    const val MAX_AVATAR_LOD_FACTOR: Float = 4.0f
    const val DEFAULT_AVATAR_LOD_FACTOR: Float = AVATAR_LOD_FACTOR_MATCH_WORLD

    const val AVATAR_DRAW_DISTANCE_MATCH_WORLD: Float = 0f
    const val MIN_AVATAR_DRAW_DISTANCE_METERS: Float = 16f
    const val MAX_AVATAR_DRAW_DISTANCE_METERS: Float = 512f
    const val DEFAULT_AVATAR_DRAW_DISTANCE_METERS: Float = AVATAR_DRAW_DISTANCE_MATCH_WORLD

    const val MAX_ATTACHMENTS_PER_AVATAR_AUTO: Int = -1
    const val MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED: Int = 0
    const val MIN_MAX_ATTACHMENTS_PER_AVATAR: Int = 1
    const val MAX_MAX_ATTACHMENTS_PER_AVATAR: Int = 64

    const val DEFAULT_RENDER_ATTACHED_LIGHTS: Boolean = true
    const val MAX_LOCAL_LIGHTS_AUTO: Int = -1
    const val MAX_LOCAL_LIGHTS_OFF: Int = 0
    const val MIN_ACTIVE_LOCAL_LIGHTS: Int = 1
    const val MIN_MAX_LOCAL_LIGHTS: Int = 0
    const val MAX_MAX_LOCAL_LIGHTS: Int = 24
    const val HARD_THROTTLE_LOCAL_LIGHT_SCALE: Float = 0.25f

    val TEXTURE_RESOLUTION_TIERS: List<Int> = listOf(128, 256, 512, 1024)
    const val DEFAULT_MAX_TEXTURE_DIMENSION: Int = 512

    fun clampBasePresetLevel(level: Int): Int = level.coerceIn(MIN_BASE_PRESET_LEVEL, MAX_BASE_PRESET_LEVEL)

    fun clampAnisotropyLevel(level: Float): Float = if (level.isNaN()) {
        MIN_ANISOTROPY_LEVEL
    } else {
        level.coerceIn(MIN_ANISOTROPY_LEVEL, MAX_ANISOTROPY_LEVEL)
    }

    fun defaultAnisotropyForPresetLevel(level: Int): Float = when (clampBasePresetLevel(level)) {
        0 -> 0f
        1 -> 2f
        2, 3 -> 4f
        else -> 8f
    }

    fun defaultTerrainTriplanarForPresetLevel(level: Int): Boolean = clampBasePresetLevel(level) >= 4

    fun defaultVolumetricCloudsForPresetLevel(level: Int): Boolean = clampBasePresetLevel(level) >= 4

    fun defaultSoftShadowPcssForPresetLevel(level: Int): Boolean = clampBasePresetLevel(level) >= 5

    // Legacy saved-preset reconstruction defaults, mirroring the GraphicsPreset ladder
    // in :world (levels 2+ use the enum defaults for the avatar/PBR fields below).
    fun defaultPbrMaterialsForPresetLevel(level: Int): Boolean = clampBasePresetLevel(level) >= 1

    fun defaultAvatarPhysicsDetailForPresetLevel(level: Int): Float = when (clampBasePresetLevel(level)) {
        0 -> 0.0f
        1 -> 0.25f
        2 -> 0.50f
        3 -> 0.75f
        else -> 1.0f
    }

    fun defaultAvatarLodFactorForPresetLevel(level: Int): Float = when (clampBasePresetLevel(level)) {
        0 -> 0.75f
        1 -> 1.0f
        else -> DEFAULT_AVATAR_LOD_FACTOR
    }

    fun defaultAvatarPbrMaterialsModeForPresetLevel(level: Int): AvatarPbrMaterialsMode = when (clampBasePresetLevel(level)) {
        0 -> AvatarPbrMaterialsMode.OFF
        1 -> AvatarPbrMaterialsMode.BASE_COLOR_ONLY
        else -> AvatarPbrMaterialsMode.DEFAULT
    }

    fun defaultAvatarDrawDistanceForPresetLevel(level: Int): Float = when (clampBasePresetLevel(level)) {
        0 -> 48f
        1 -> 64f
        else -> DEFAULT_AVATAR_DRAW_DISTANCE_METERS
    }

    fun defaultMaxAttachmentsPerAvatarForPresetLevel(level: Int): Int = when (clampBasePresetLevel(level)) {
        0 -> 12
        1 -> 20
        else -> MAX_ATTACHMENTS_PER_AVATAR_AUTO
    }

    fun presetLevelForKey(key: String?): Int = when (key?.lowercase()) {
        "low" -> 0
        "low_mid" -> 1
        "mid", "balanced" -> 2
        "mid_high" -> 3
        "high" -> 4
        "high_ultra" -> 5
        "ultra" -> 6
        else -> DEFAULT_BASE_PRESET_LEVEL
    }

    fun clampDrawDistance(meters: Float): Float = meters.coerceIn(MIN_DRAW_DISTANCE_METERS, MAX_DRAW_DISTANCE_METERS)

    fun clampProgressiveDrawDistanceIntervalSeconds(seconds: Int): Int = seconds.coerceIn(
        MIN_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
        MAX_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
    )

    fun clampMaxObjects(count: Int): Int = count.coerceIn(MIN_DRAWN_OBJECTS, MAX_DRAWN_OBJECTS)

    fun clampLodFactor(factor: Float): Float = factor.coerceIn(MIN_LOD_FACTOR, MAX_LOD_FACTOR)

    fun clampAvatarLodFactor(factor: Float): Float = if (!factor.isFinite() || factor <= AVATAR_LOD_FACTOR_MATCH_WORLD) {
        AVATAR_LOD_FACTOR_MATCH_WORLD
    } else {
        factor.coerceIn(MIN_AVATAR_LOD_FACTOR, MAX_AVATAR_LOD_FACTOR)
    }

    fun clampAvatarDrawDistance(meters: Float): Float = if (!meters.isFinite() || meters <= AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
        AVATAR_DRAW_DISTANCE_MATCH_WORLD
    } else {
        meters.coerceIn(MIN_AVATAR_DRAW_DISTANCE_METERS, MAX_AVATAR_DRAW_DISTANCE_METERS)
    }

    fun clampMaxAttachmentsPerAvatar(limit: Int): Int = when {
        limit <= MAX_ATTACHMENTS_PER_AVATAR_AUTO -> MAX_ATTACHMENTS_PER_AVATAR_AUTO
        limit == MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED
        else -> limit.coerceIn(MIN_MAX_ATTACHMENTS_PER_AVATAR, MAX_MAX_ATTACHMENTS_PER_AVATAR)
    }

    fun clampMaxLocalLights(limit: Int): Int = when {
        limit <= MAX_LOCAL_LIGHTS_AUTO -> MAX_LOCAL_LIGHTS_AUTO
        else -> limit.coerceIn(MIN_MAX_LOCAL_LIGHTS, MAX_MAX_LOCAL_LIGHTS)
    }

    fun clampAvatarPhysicsDetail(detail: Float): Float = if (detail.isFinite()) {
        detail.coerceIn(MIN_AVATAR_PHYSICS_DETAIL, MAX_AVATAR_PHYSICS_DETAIL)
    } else {
        DEFAULT_AVATAR_PHYSICS_DETAIL
    }

    fun clampMaxAvatarComplexity(limit: Int): Int = if (limit <= MAX_AVATAR_COMPLEXITY_UNLIMITED) {
        MAX_AVATAR_COMPLEXITY_UNLIMITED
    } else {
        limit.coerceIn(MIN_MAX_AVATAR_COMPLEXITY, MAX_MAX_AVATAR_COMPLEXITY)
    }

    fun clampMaxNonImpostorAvatars(limit: Int): Int = when {
        limit <= MAX_NON_IMPOSTOR_AVATARS_AUTO -> MAX_NON_IMPOSTOR_AVATARS_AUTO
        limit == MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> MAX_NON_IMPOSTOR_AVATARS_UNLIMITED
        else -> limit.coerceIn(MIN_MAX_NON_IMPOSTOR_AVATARS, MAX_MAX_NON_IMPOSTOR_AVATARS)
    }

    fun clampMaxTextureDimension(dimension: Int): Int = when {
        dimension <= 128 -> 128
        dimension <= 256 -> 256
        dimension <= 512 -> 512
        else -> 1024
    }
}

/** Clamps a requested texture dimension to the nearest supported power-of-two tier (`128..1024`). */
fun clampMaxTextureDimension(dimension: Int): Int = RenderSettingBounds.clampMaxTextureDimension(dimension)

/**
 * Domain scope controlling which fields of a [GraphicsQualitySnapshot] are applied or compared
 * during preset switching and preset matching.
 *
 * - [ALL]: Applies or compares all 35 fields (26 world/rendering fields, 8 avatar fields, and
 *   `governorDegradationPriority`).
 * - [WORLD_ONLY]: Applies or compares the 26 world/rendering fields while preserving the 8 avatar
 *   fields (`gpuSkinningEnabled`, `maxAvatarComplexity`, `maxNonImpostorAvatars`,
 *   `avatarPhysicsDetail`, `avatarLodFactor`, `avatarPbrMaterialsMode`,
 *   `avatarDrawDistanceMeters`, `maxAttachmentsPerAvatar`) and `governorDegradationPriority`.
 * - [AVATAR_ONLY]: Applies or compares only the 8 avatar fields, leaving world fields and
 *   `governorDegradationPriority` unchanged.
 */
enum class GraphicsPresetApplyScope {
    ALL,
    WORLD_ONLY,
    AVATAR_ONLY,
}

/**
 * Complete snapshot of all Second Life–style 3D graphics settings for preset matching,
 * user-saved custom presets (Firestorm / SL Viewer parity), and live diagnostics.
 */
data class GraphicsQualitySnapshot(
    val drawDistanceMeters: Float,
    val maxDrawnObjects: Int,
    val lodFactor: Float,
    val dynamicResolutionEnabled: Boolean,
    val shadowDetail: Int,
    val shadowResolutionScale: Float,
    val glowOn: Boolean,
    val bounceLightLevel: Int = 0,
    val adaptiveExposure: Boolean = false,
    val dynamicSkyIbl: Boolean,
    val gpuSkinningEnabled: Boolean,
    val vramBudgetMb: Int,
    val maxAvatarComplexity: Int,
    val antiAliasingMode: AntiAliasingMode = AntiAliasingMode.DEFAULT,
    val ssaoQuality: SsaoQuality = SsaoQuality.DEFAULT,
    val ssrEnabled: Boolean = false,
    val maxTextureDimension: Int = RenderSettingBounds.DEFAULT_MAX_TEXTURE_DIMENSION,
    val keepWorldSceneInBackground: Boolean = true,
    val predictiveTexturePreloading: Boolean = true,
    val auroraGodRaysEnabled: Boolean = true,
    val auroraSkyEnabled: Boolean = true,
    val pbrMaterialsEnabled: Boolean = true,
    val avatarPhysicsDetail: Float = RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL,
    val maxNonImpostorAvatars: Int = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
    val basePresetLevel: Int = RenderSettingBounds.DEFAULT_BASE_PRESET_LEVEL,
    val anisotropyLevel: Float = RenderSettingBounds.DEFAULT_ANISOTROPY_LEVEL,
    val terrainTriplanarEnabled: Boolean = false,
    val volumetricCloudsEnabled: Boolean = false,
    val softShadowPcssEnabled: Boolean = false,
    val effectsBudgetTier: EffectsBudgetTier = EffectsBudgetTier.DEFAULT,
    val avatarLodFactor: Float = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR,
    val avatarPbrMaterialsMode: AvatarPbrMaterialsMode = AvatarPbrMaterialsMode.DEFAULT,
    val avatarDrawDistanceMeters: Float = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS,
    val maxAttachmentsPerAvatar: Int = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
    val governorDegradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.DEFAULT,
) {
    fun clamped(): GraphicsQualitySnapshot = copy(
        drawDistanceMeters = RenderSettingBounds.clampDrawDistance(drawDistanceMeters),
        maxDrawnObjects = RenderSettingBounds.clampMaxObjects(maxDrawnObjects),
        lodFactor = RenderSettingBounds.clampLodFactor(lodFactor),
        shadowDetail = shadowDetail.coerceIn(0, 2),
        shadowResolutionScale = shadowResolutionScale.coerceIn(0.5f, 1.5f),
        bounceLightLevel = bounceLightLevel.coerceIn(0, 2),
        vramBudgetMb = vramBudgetMb.coerceIn(64, 1024),
        maxAvatarComplexity = RenderSettingBounds.clampMaxAvatarComplexity(maxAvatarComplexity),
        maxTextureDimension = RenderSettingBounds.clampMaxTextureDimension(maxTextureDimension),
        avatarPhysicsDetail = RenderSettingBounds.clampAvatarPhysicsDetail(avatarPhysicsDetail),
        maxNonImpostorAvatars = RenderSettingBounds.clampMaxNonImpostorAvatars(maxNonImpostorAvatars),
        basePresetLevel = RenderSettingBounds.clampBasePresetLevel(basePresetLevel),
        anisotropyLevel = RenderSettingBounds.clampAnisotropyLevel(anisotropyLevel),
        avatarLodFactor = RenderSettingBounds.clampAvatarLodFactor(avatarLodFactor),
        avatarDrawDistanceMeters = RenderSettingBounds.clampAvatarDrawDistance(avatarDrawDistanceMeters),
        maxAttachmentsPerAvatar = RenderSettingBounds.clampMaxAttachmentsPerAvatar(maxAttachmentsPerAvatar),
    )

    fun approxEqualsWorld(
        other: GraphicsQualitySnapshot,
        excludeAntiAliasing: Boolean = false,
        maxAllowedTextureDimension: Int? = null,
    ): Boolean {
        val effectiveMaxTextureDimension = maxAllowedTextureDimension?.let {
            minOf(maxTextureDimension, it)
        } ?: maxTextureDimension
        val otherEffectiveMaxTextureDimension = maxAllowedTextureDimension?.let {
            minOf(other.maxTextureDimension, it)
        } ?: other.maxTextureDimension
        return abs(drawDistanceMeters - other.drawDistanceMeters) < 1f &&
            maxDrawnObjects == other.maxDrawnObjects &&
            abs(lodFactor - other.lodFactor) < 0.05f &&
            dynamicResolutionEnabled == other.dynamicResolutionEnabled &&
            shadowDetail == other.shadowDetail &&
            abs(shadowResolutionScale - other.shadowResolutionScale) < 0.05f &&
            glowOn == other.glowOn &&
            bounceLightLevel == other.bounceLightLevel &&
            adaptiveExposure == other.adaptiveExposure &&
            dynamicSkyIbl == other.dynamicSkyIbl &&
            vramBudgetMb == other.vramBudgetMb &&
            (excludeAntiAliasing || antiAliasingMode == other.antiAliasingMode) &&
            ssaoQuality == other.ssaoQuality &&
            ssrEnabled == other.ssrEnabled &&
            effectiveMaxTextureDimension == otherEffectiveMaxTextureDimension &&
            keepWorldSceneInBackground == other.keepWorldSceneInBackground &&
            predictiveTexturePreloading == other.predictiveTexturePreloading &&
            auroraGodRaysEnabled == other.auroraGodRaysEnabled &&
            auroraSkyEnabled == other.auroraSkyEnabled &&
            pbrMaterialsEnabled == other.pbrMaterialsEnabled &&
            basePresetLevel == other.basePresetLevel &&
            abs(anisotropyLevel - other.anisotropyLevel) < 0.1f &&
            terrainTriplanarEnabled == other.terrainTriplanarEnabled &&
            volumetricCloudsEnabled == other.volumetricCloudsEnabled &&
            softShadowPcssEnabled == other.softShadowPcssEnabled &&
            effectsBudgetTier == other.effectsBudgetTier
    }

    fun approxEqualsAvatar(other: GraphicsQualitySnapshot): Boolean = gpuSkinningEnabled == other.gpuSkinningEnabled &&
        maxAvatarComplexity == other.maxAvatarComplexity &&
        abs(avatarPhysicsDetail - other.avatarPhysicsDetail) < 0.02f &&
        maxNonImpostorAvatars == other.maxNonImpostorAvatars &&
        (
            (avatarLodFactor <= 0f && other.avatarLodFactor <= 0f) ||
                (avatarLodFactor > 0f && other.avatarLodFactor > 0f && abs(avatarLodFactor - other.avatarLodFactor) < 0.05f)
            ) &&
        avatarPbrMaterialsMode == other.avatarPbrMaterialsMode &&
        (
            (avatarDrawDistanceMeters <= 0f && other.avatarDrawDistanceMeters <= 0f) ||
                (
                    avatarDrawDistanceMeters > 0f &&
                        other.avatarDrawDistanceMeters > 0f &&
                        abs(avatarDrawDistanceMeters - other.avatarDrawDistanceMeters) < 1f
                    )
            ) &&
        maxAttachmentsPerAvatar == other.maxAttachmentsPerAvatar

    fun approxEquals(
        other: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
        excludeAntiAliasing: Boolean = false,
        maxAllowedTextureDimension: Int? = null,
    ): Boolean = when (scope) {
        GraphicsPresetApplyScope.ALL ->
            approxEqualsWorld(
                other,
                excludeAntiAliasing = excludeAntiAliasing,
                maxAllowedTextureDimension = maxAllowedTextureDimension,
            ) && approxEqualsAvatar(other) &&
                governorDegradationPriority == other.governorDegradationPriority

        GraphicsPresetApplyScope.WORLD_ONLY -> approxEqualsWorld(
            other,
            excludeAntiAliasing = excludeAntiAliasing,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )

        GraphicsPresetApplyScope.AVATAR_ONLY -> approxEqualsAvatar(other)
    }
}

/**
 * A user-saved named graphics preset (e.g., "Clubbing", "Photography", "Sailing"),
 * mirroring Second Life / Firestorm's Save/Load Graphics Preset workflow.
 */
data class SavedGraphicsPreset(
    val name: String,
    val snapshot: GraphicsQualitySnapshot,
)

/** Pure JSON codec for persisting user-saved graphics presets in SharedPreferences. */
object SavedGraphicsPresetCodec {
    const val MAX_SAVED_PRESETS = 12
    const val MAX_PRESET_NAME_LENGTH = 32

    private val presetCodecJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private data class LegacyTierAnchor(
        val level: Int,
        val draw: Float,
        val objs: Int,
        val lod: Float,
        val dynRes: Boolean,
        val shadows: Int,
        val glow: Boolean,
        val skyIbl: Boolean,
        val aa: AntiAliasingMode,
        val ssao: SsaoQuality,
        val ssr: Boolean,
        val maxTexDim: Int,
    )

    private val legacyTierAnchors: List<LegacyTierAnchor> = listOf(
        LegacyTierAnchor(0, 64f, 350, 0.75f, true, 0, false, false, AntiAliasingMode.NONE, SsaoQuality.OFF, false, 256),
        LegacyTierAnchor(1, 96f, 750, 1.0f, true, 0, false, true, AntiAliasingMode.FXAA, SsaoQuality.LOW, false, 512),
        LegacyTierAnchor(2, 128f, 1000, 1.25f, true, 1, true, true, AntiAliasingMode.FXAA, SsaoQuality.MEDIUM, false, 512),
        LegacyTierAnchor(3, 160f, 1300, 1.5f, true, 1, true, true, AntiAliasingMode.FXAA, SsaoQuality.MEDIUM, false, 512),
        LegacyTierAnchor(4, 224f, 1600, 2.0f, false, 2, true, true, AntiAliasingMode.TAA, SsaoQuality.HIGH, true, 1024),
        LegacyTierAnchor(5, 320f, 2000, 2.5f, false, 2, true, true, AntiAliasingMode.TAA, SsaoQuality.HIGH, true, 1024),
        LegacyTierAnchor(6, 512f, 2500, 4.0f, false, 2, true, true, AntiAliasingMode.TAA, SsaoQuality.HIGH, true, 1024),
    )

    private fun inferLegacyBasePresetLevel(
        draw: Float,
        objs: Int,
        lod: Float,
        dynRes: Boolean,
        shadows: Int,
        glow: Boolean,
        skyIbl: Boolean,
        aa: AntiAliasingMode,
        ssao: SsaoQuality,
        ssr: Boolean,
        maxTexDim: Int,
    ): Int {
        var bestLevel = RenderSettingBounds.DEFAULT_BASE_PRESET_LEVEL
        var bestScore = Float.MAX_VALUE
        for (a in legacyTierAnchors) {
            val score =
                abs(a.draw - draw) / 64f +
                    abs(a.objs - objs) / 400f +
                    abs(a.lod - lod) * 1.2f +
                    abs(a.shadows - shadows) * 1.6f +
                    (if (a.skyIbl == skyIbl) 0f else 1.2f) +
                    (if (a.glow == glow) 0f else 0.8f) +
                    (if (a.dynRes == dynRes) 0f else 0.6f) +
                    (if (a.aa == aa) 0f else 0.5f) +
                    abs(a.ssao.ordinal - ssao.ordinal) * 0.4f +
                    (if (a.ssr == ssr) 0f else 0.6f) +
                    (if (a.maxTexDim == maxTexDim) 0f else 0.5f)
            if (score < bestScore) {
                bestScore = score
                bestLevel = a.level
            }
        }
        return bestLevel
    }

    fun sanitizeName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ").take(MAX_PRESET_NAME_LENGTH)

    fun encode(presets: List<SavedGraphicsPreset>): String {
        val array = buildJsonArray {
            for (preset in presets.take(MAX_SAVED_PRESETS)) {
                val s = preset.snapshot.clamped()
                add(
                    buildJsonObject {
                        put("name", sanitizeName(preset.name))
                        put("draw", s.drawDistanceMeters.toDouble())
                        put("objs", s.maxDrawnObjects)
                        put("lod", s.lodFactor.toDouble())
                        put("dynRes", s.dynamicResolutionEnabled)
                        put("shadows", s.shadowDetail)
                        put("shadowScale", s.shadowResolutionScale.toDouble())
                        put("glow", s.glowOn)
                        put("bounce", s.bounceLightLevel)
                        put("adaptExp", s.adaptiveExposure)
                        put("skyIbl", s.dynamicSkyIbl)
                        put("gpuSkin", s.gpuSkinningEnabled)
                        put("vram", s.vramBudgetMb)
                        put("arc", s.maxAvatarComplexity)
                        put("aa", s.antiAliasingMode.key)
                        put("ssao", s.ssaoQuality.key)
                        put("ssr", s.ssrEnabled)
                        put("maxTexDim", s.maxTextureDimension)
                        put("bgScene", s.keepWorldSceneInBackground)
                        put("preloadTex", s.predictiveTexturePreloading)
                        put("auroraGodRays", s.auroraGodRaysEnabled)
                        put("auroraSky", s.auroraSkyEnabled)
                        put("pbrMaterials", s.pbrMaterialsEnabled)
                        put("avatarPhysics", s.avatarPhysicsDetail.toDouble())
                        put("maxNonImpostorAvatars", s.maxNonImpostorAvatars)
                        put("basePreset", s.basePresetLevel)
                        put("aniso", s.anisotropyLevel.toDouble())
                        put("triplanar", s.terrainTriplanarEnabled)
                        put("volClouds", s.volumetricCloudsEnabled)
                        put("pcss", s.softShadowPcssEnabled)
                        put("fxBudget", s.effectsBudgetTier.key)
                        put("avatarLod", s.avatarLodFactor.toDouble())
                        put("avatarPbr", s.avatarPbrMaterialsMode.key)
                        put("avatarDraw", s.avatarDrawDistanceMeters.toDouble())
                        put("maxAttachmentsPerAvatar", s.maxAttachmentsPerAvatar)
                        put("governorPriority", s.governorDegradationPriority.key)
                    },
                )
            }
        }
        return presetCodecJson.encodeToString(JsonArray.serializer(), array)
    }

    fun decode(raw: String?): List<SavedGraphicsPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = presetCodecJson.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            val out = ArrayList<SavedGraphicsPreset>(arr.size)
            for (elem in arr) {
                if (elem !is JsonObject) continue
                val preset = runCatching { decodePresetObject(elem) }.getOrNull() ?: continue
                out += preset
            }
            out.take(MAX_SAVED_PRESETS)
        }.getOrDefault(emptyList())
    }

    private fun decodePresetObject(obj: JsonObject): SavedGraphicsPreset? {
        val rawName = obj.strictString("name", "")
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return null
        val draw = obj.strictDouble("draw", RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS.toDouble())
        val objs = obj.strictInt("objs", RenderSettingBounds.DEFAULT_DRAWN_OBJECTS)
        val lod = obj.strictDouble("lod", RenderSettingBounds.DEFAULT_LOD_FACTOR.toDouble())
        val dynRes = obj.strictBoolean("dynRes", true)
        val shadows = obj.strictInt("shadows", 1)
        val shadowScale = obj.strictDouble("shadowScale", 1.0)
        val glow = obj.strictBoolean("glow", true)
        val bounce = obj.strictInt("bounce", 0)
        val adaptExp = obj.strictBoolean("adaptExp", false)
        val skyIbl = obj.strictBoolean("skyIbl", true)
        val gpuSkin = obj.strictBoolean("gpuSkin", true)
        val vram = obj.strictInt("vram", 256)
        val arc = obj.strictInt("arc", 120_000)
        val aa = obj.strictString("aa", AntiAliasingMode.DEFAULT.key)
        val ssao = obj.strictString("ssao", SsaoQuality.DEFAULT.key)
        val ssr = obj.strictBoolean("ssr", false)
        val maxTexDim = obj.strictInt("maxTexDim", RenderSettingBounds.DEFAULT_MAX_TEXTURE_DIMENSION)
        val bgScene = obj.strictBoolean("bgScene", true)
        val preloadTex = obj.strictBoolean("preloadTex", true)
        val auroraGodRays = obj.strictBoolean("auroraGodRays", true)
        val auroraSky = obj.strictBoolean("auroraSky", true)
        val pbrMaterials = obj.strictNullableBoolean("pbrMaterials")
        val avatarPhysics = obj.strictNullableDouble("avatarPhysics")
        val maxNonImpostorAvatars = obj.strictInt("maxNonImpostorAvatars", RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO)
        val basePreset = obj.strictNullableInt("basePreset")
        val aniso = obj.strictNullableDouble("aniso")
        val triplanar = obj.strictNullableBoolean("triplanar")
        val volClouds = obj.strictNullableBoolean("volClouds")
        val pcss = obj.strictNullableBoolean("pcss")
        val fxBudget = obj.strictNullableString("fxBudget")
        val avatarLod = obj.strictNullableDouble("avatarLod")
        val avatarPbr = obj.strictNullableString("avatarPbr")
        val avatarDraw = obj.strictNullableDouble("avatarDraw")
        val maxAttachmentsPerAvatar = obj.strictNullableInt("maxAttachmentsPerAvatar")
        val governorPriority = obj.strictNullableString("governorPriority")

        val aaMode = AntiAliasingMode.byKey(aa)
        val ssaoQual = SsaoQuality.byKey(ssao)
        val clampedTexDim = RenderSettingBounds.clampMaxTextureDimension(maxTexDim)
        val resolvedBasePreset = basePreset?.let { RenderSettingBounds.clampBasePresetLevel(it) }
            ?: inferLegacyBasePresetLevel(
                draw = RenderSettingBounds.clampDrawDistance(draw.toFloat()),
                objs = RenderSettingBounds.clampMaxObjects(objs),
                lod = RenderSettingBounds.clampLodFactor(lod.toFloat()),
                dynRes = dynRes,
                shadows = shadows.coerceIn(0, 2),
                glow = glow,
                skyIbl = skyIbl,
                aa = aaMode,
                ssao = ssaoQual,
                ssr = ssr,
                maxTexDim = clampedTexDim,
            )
        val resolvedAnisotropy = aniso?.toFloat()
            ?: RenderSettingBounds.defaultAnisotropyForPresetLevel(resolvedBasePreset)
        val resolvedTriplanar = triplanar
            ?: RenderSettingBounds.defaultTerrainTriplanarForPresetLevel(resolvedBasePreset)
        val resolvedVolClouds = volClouds
            ?: RenderSettingBounds.defaultVolumetricCloudsForPresetLevel(resolvedBasePreset)
        val resolvedPcss = pcss
            ?: RenderSettingBounds.defaultSoftShadowPcssForPresetLevel(resolvedBasePreset)
        val resolvedEffectsBudget = fxBudget?.let { EffectsBudgetTier.byKey(it) }
            ?: EffectsBudgetTier.forPresetLevel(resolvedBasePreset)
        // Fields added after the legacy format: when absent, reconstruct the inferred
        // tier's values (same pattern as anisotropy/triplanar/clouds/PCSS above) so a
        // legacy Low preset still matches GraphicsPreset.LOW exactly.
        val resolvedPbrMaterials = pbrMaterials
            ?: RenderSettingBounds.defaultPbrMaterialsForPresetLevel(resolvedBasePreset)
        val resolvedAvatarPhysics = avatarPhysics?.toFloat()
            ?: RenderSettingBounds.defaultAvatarPhysicsDetailForPresetLevel(resolvedBasePreset)
        val resolvedAvatarLod = avatarLod?.toFloat()
            ?: RenderSettingBounds.defaultAvatarLodFactorForPresetLevel(resolvedBasePreset)
        val resolvedAvatarPbr = avatarPbr?.let { AvatarPbrMaterialsMode.byKey(it) }
            ?: RenderSettingBounds.defaultAvatarPbrMaterialsModeForPresetLevel(resolvedBasePreset)
        val resolvedAvatarDraw = avatarDraw?.toFloat()
            ?: RenderSettingBounds.defaultAvatarDrawDistanceForPresetLevel(resolvedBasePreset)
        val resolvedMaxAttachments = maxAttachmentsPerAvatar
            ?: RenderSettingBounds.defaultMaxAttachmentsPerAvatarForPresetLevel(resolvedBasePreset)
        val resolvedGovernorPriority = governorPriority?.let { GovernorDegradationPriority.byKey(it) }
            ?: GovernorDegradationPriority.DEFAULT
        val snap = GraphicsQualitySnapshot(
            drawDistanceMeters = draw.toFloat(),
            maxDrawnObjects = objs,
            lodFactor = lod.toFloat(),
            dynamicResolutionEnabled = dynRes,
            shadowDetail = shadows,
            shadowResolutionScale = shadowScale.toFloat(),
            glowOn = glow,
            bounceLightLevel = bounce,
            adaptiveExposure = adaptExp,
            dynamicSkyIbl = skyIbl,
            gpuSkinningEnabled = gpuSkin,
            vramBudgetMb = vram,
            maxAvatarComplexity = arc,
            antiAliasingMode = aaMode,
            ssaoQuality = ssaoQual,
            ssrEnabled = ssr,
            maxTextureDimension = clampedTexDim,
            keepWorldSceneInBackground = bgScene,
            predictiveTexturePreloading = preloadTex,
            auroraGodRaysEnabled = auroraGodRays,
            auroraSkyEnabled = auroraSky,
            pbrMaterialsEnabled = resolvedPbrMaterials,
            avatarPhysicsDetail = resolvedAvatarPhysics,
            maxNonImpostorAvatars = maxNonImpostorAvatars,
            basePresetLevel = resolvedBasePreset,
            anisotropyLevel = resolvedAnisotropy,
            terrainTriplanarEnabled = resolvedTriplanar,
            volumetricCloudsEnabled = resolvedVolClouds,
            softShadowPcssEnabled = resolvedPcss,
            effectsBudgetTier = resolvedEffectsBudget,
            avatarLodFactor = resolvedAvatarLod,
            avatarPbrMaterialsMode = resolvedAvatarPbr,
            avatarDrawDistanceMeters = resolvedAvatarDraw,
            maxAttachmentsPerAvatar = resolvedMaxAttachments,
            governorDegradationPriority = resolvedGovernorPriority,
        ).clamped()
        return SavedGraphicsPreset(name = name, snapshot = snap)
    }

    private fun JsonObject.strictString(key: String, default: String): String {
        val elem = this[key] ?: return default
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected string for $key")
        if (!prim.isString) throw IllegalArgumentException("Expected string for $key")
        return prim.content
    }

    private fun JsonObject.strictNullableString(key: String): String? {
        val elem = this[key] ?: return null
        if (elem is JsonNull) return null
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable string for $key")
        if (!prim.isString) throw IllegalArgumentException("Expected nullable string for $key")
        return prim.content
    }

    private fun JsonObject.strictInt(key: String, default: Int): Int {
        val elem = this[key] ?: return default
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected int for $key")
        if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected int for $key")
        return prim.intOrNull ?: throw IllegalArgumentException("Expected int for $key")
    }

    private fun JsonObject.strictNullableInt(key: String): Int? {
        val elem = this[key] ?: return null
        if (elem is JsonNull) return null
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable int for $key")
        if (prim.isString) throw IllegalArgumentException("Expected nullable int for $key")
        return prim.intOrNull ?: throw IllegalArgumentException("Expected nullable int for $key")
    }

    private fun JsonObject.strictDouble(key: String, default: Double): Double {
        val elem = this[key] ?: return default
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected double for $key")
        if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected double for $key")
        return prim.doubleOrNull ?: throw IllegalArgumentException("Expected double for $key")
    }

    private fun JsonObject.strictNullableDouble(key: String): Double? {
        val elem = this[key] ?: return null
        if (elem is JsonNull) return null
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable double for $key")
        if (prim.isString) throw IllegalArgumentException("Expected nullable double for $key")
        return prim.doubleOrNull ?: throw IllegalArgumentException("Expected nullable double for $key")
    }

    private fun JsonObject.strictBoolean(key: String, default: Boolean): Boolean {
        val elem = this[key] ?: return default
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected boolean for $key")
        if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected boolean for $key")
        return prim.booleanOrNull ?: throw IllegalArgumentException("Expected boolean for $key")
    }

    private fun JsonObject.strictNullableBoolean(key: String): Boolean? {
        val elem = this[key] ?: return null
        if (elem is JsonNull) return null
        val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable boolean for $key")
        if (prim.isString) throw IllegalArgumentException("Expected nullable boolean for $key")
        return prim.booleanOrNull ?: throw IllegalArgumentException("Expected nullable boolean for $key")
    }
}
