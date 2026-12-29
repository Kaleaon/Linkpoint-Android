package app.linkpoint.viewer.world

import androidx.annotation.StringRes
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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
    const val MIN_DRAW_DISTANCE_METERS: Float = 32f
    const val MAX_DRAW_DISTANCE_METERS: Float = 512f
    const val DEFAULT_DRAW_DISTANCE_METERS: Float = 128f

    const val MIN_DRAWN_OBJECTS: Int = 300
    const val MAX_DRAWN_OBJECTS: Int = 2500
    const val DEFAULT_DRAWN_OBJECTS: Int = 1000

    const val MIN_LOD_FACTOR: Float = 0.5f
    const val MAX_LOD_FACTOR: Float = 4.0f
    const val DEFAULT_LOD_FACTOR: Float = 1.25f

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

    val TEXTURE_RESOLUTION_TIERS: List<Int> = listOf(128, 256, 512, 1024)
    const val DEFAULT_MAX_TEXTURE_DIMENSION: Int = 512

    fun clampDrawDistance(meters: Float): Float = meters.coerceIn(MIN_DRAW_DISTANCE_METERS, MAX_DRAW_DISTANCE_METERS)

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
 * - [ALL]: Applies or compares all 24 world and avatar fields.
 * - [WORLD_ONLY]: Applies or compares the 20 world/rendering fields while preserving the 4 avatar
 *   fields (`gpuSkinningEnabled`, `maxAvatarComplexity`, `maxNonImpostorAvatars`,
 *   `avatarPhysicsDetail`).
 * - [AVATAR_ONLY]: Applies or compares only the 4 avatar fields.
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
    val avatarLodFactor: Float = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR,
    val avatarPbrMaterialsMode: AvatarPbrMaterialsMode = AvatarPbrMaterialsMode.DEFAULT,
    val avatarDrawDistanceMeters: Float = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS,
    val maxAttachmentsPerAvatar: Int = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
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
        avatarLodFactor = RenderSettingBounds.clampAvatarLodFactor(avatarLodFactor),
        avatarDrawDistanceMeters = RenderSettingBounds.clampAvatarDrawDistance(avatarDrawDistanceMeters),
        maxAttachmentsPerAvatar = RenderSettingBounds.clampMaxAttachmentsPerAvatar(maxAttachmentsPerAvatar),
    )

    fun approxEqualsWorld(other: GraphicsQualitySnapshot): Boolean = abs(drawDistanceMeters - other.drawDistanceMeters) < 1f &&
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
        antiAliasingMode == other.antiAliasingMode &&
        ssaoQuality == other.ssaoQuality &&
        ssrEnabled == other.ssrEnabled &&
        maxTextureDimension == other.maxTextureDimension &&
        keepWorldSceneInBackground == other.keepWorldSceneInBackground &&
        predictiveTexturePreloading == other.predictiveTexturePreloading &&
        auroraGodRaysEnabled == other.auroraGodRaysEnabled &&
        auroraSkyEnabled == other.auroraSkyEnabled &&
        pbrMaterialsEnabled == other.pbrMaterialsEnabled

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
    ): Boolean = when (scope) {
        GraphicsPresetApplyScope.ALL -> approxEqualsWorld(other) && approxEqualsAvatar(other)
        GraphicsPresetApplyScope.WORLD_ONLY -> approxEqualsWorld(other)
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

    @Serializable
    private data class SavedGraphicsPresetDto(
        val name: String = "",
        val draw: Double = RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS.toDouble(),
        val objs: Int = RenderSettingBounds.DEFAULT_DRAWN_OBJECTS,
        val lod: Double = RenderSettingBounds.DEFAULT_LOD_FACTOR.toDouble(),
        val dynRes: Boolean = true,
        val shadows: Int = 1,
        val shadowScale: Double = 1.0,
        val glow: Boolean = true,
        val bounce: Int = 0,
        val adaptExp: Boolean = false,
        val skyIbl: Boolean = true,
        val gpuSkin: Boolean = true,
        val vram: Int = 256,
        val arc: Int = 120_000,
        val aa: String = AntiAliasingMode.DEFAULT.key,
        val ssao: String = SsaoQuality.DEFAULT.key,
        val ssr: Boolean = false,
        val maxTexDim: Int = RenderSettingBounds.DEFAULT_MAX_TEXTURE_DIMENSION,
        val bgScene: Boolean = true,
        val preloadTex: Boolean = true,
        val auroraGodRays: Boolean = true,
        val auroraSky: Boolean = true,
        val pbrMaterials: Boolean = true,
        val avatarPhysics: Double = RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL.toDouble(),
        val maxNonImpostorAvatars: Int = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
        val avatarLod: Double = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR.toDouble(),
        val avatarPbr: String = AvatarPbrMaterialsMode.DEFAULT.key,
        val avatarDraw: Double = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS.toDouble(),
        val maxAttachmentsPerAvatar: Int = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
    )

    fun sanitizeName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ").take(MAX_PRESET_NAME_LENGTH)

    fun encode(presets: List<SavedGraphicsPreset>): String {
        val dtos = presets.take(MAX_SAVED_PRESETS).map { preset ->
            val s = preset.snapshot.clamped()
            SavedGraphicsPresetDto(
                name = sanitizeName(preset.name),
                draw = s.drawDistanceMeters.toDouble(),
                objs = s.maxDrawnObjects,
                lod = s.lodFactor.toDouble(),
                dynRes = s.dynamicResolutionEnabled,
                shadows = s.shadowDetail,
                shadowScale = s.shadowResolutionScale.toDouble(),
                glow = s.glowOn,
                bounce = s.bounceLightLevel,
                adaptExp = s.adaptiveExposure,
                skyIbl = s.dynamicSkyIbl,
                gpuSkin = s.gpuSkinningEnabled,
                vram = s.vramBudgetMb,
                arc = s.maxAvatarComplexity,
                aa = s.antiAliasingMode.key,
                ssao = s.ssaoQuality.key,
                ssr = s.ssrEnabled,
                maxTexDim = s.maxTextureDimension,
                bgScene = s.keepWorldSceneInBackground,
                preloadTex = s.predictiveTexturePreloading,
                auroraGodRays = s.auroraGodRaysEnabled,
                auroraSky = s.auroraSkyEnabled,
                pbrMaterials = s.pbrMaterialsEnabled,
                avatarPhysics = s.avatarPhysicsDetail.toDouble(),
                maxNonImpostorAvatars = s.maxNonImpostorAvatars,
                avatarLod = s.avatarLodFactor.toDouble(),
                avatarPbr = s.avatarPbrMaterialsMode.key,
                avatarDraw = s.avatarDrawDistanceMeters.toDouble(),
                maxAttachmentsPerAvatar = s.maxAttachmentsPerAvatar,
            )
        }
        return presetCodecJson.encodeToString(ListSerializer(SavedGraphicsPresetDto.serializer()), dtos)
    }

    fun decode(raw: String?): List<SavedGraphicsPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = presetCodecJson.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            val out = ArrayList<SavedGraphicsPreset>(arr.size)
            for (elem in arr) {
                if (elem !is JsonObject) continue
                val dto = runCatching {
                    presetCodecJson.decodeFromJsonElement(SavedGraphicsPresetDto.serializer(), elem)
                }.getOrNull() ?: continue
                val name = sanitizeName(dto.name)
                if (name.isEmpty()) continue
                val snap = GraphicsQualitySnapshot(
                    drawDistanceMeters = dto.draw.toFloat(),
                    maxDrawnObjects = dto.objs,
                    lodFactor = dto.lod.toFloat(),
                    dynamicResolutionEnabled = dto.dynRes,
                    shadowDetail = dto.shadows,
                    shadowResolutionScale = dto.shadowScale.toFloat(),
                    glowOn = dto.glow,
                    bounceLightLevel = dto.bounce,
                    adaptiveExposure = dto.adaptExp,
                    dynamicSkyIbl = dto.skyIbl,
                    gpuSkinningEnabled = dto.gpuSkin,
                    vramBudgetMb = dto.vram,
                    maxAvatarComplexity = dto.arc,
                    antiAliasingMode = AntiAliasingMode.byKey(dto.aa),
                    ssaoQuality = SsaoQuality.byKey(dto.ssao),
                    ssrEnabled = dto.ssr,
                    maxTextureDimension = dto.maxTexDim,
                    keepWorldSceneInBackground = dto.bgScene,
                    predictiveTexturePreloading = dto.preloadTex,
                    auroraGodRaysEnabled = dto.auroraGodRays,
                    auroraSkyEnabled = dto.auroraSky,
                    pbrMaterialsEnabled = dto.pbrMaterials,
                    avatarPhysicsDetail = dto.avatarPhysics.toFloat(),
                    maxNonImpostorAvatars = dto.maxNonImpostorAvatars,
                    avatarLodFactor = dto.avatarLod.toFloat(),
                    avatarPbrMaterialsMode = AvatarPbrMaterialsMode.byKey(dto.avatarPbr),
                    avatarDrawDistanceMeters = dto.avatarDraw.toFloat(),
                    maxAttachmentsPerAvatar = dto.maxAttachmentsPerAvatar,
                ).clamped()
                out += SavedGraphicsPreset(name = name, snapshot = snap)
            }
            out.take(MAX_SAVED_PRESETS)
        }.getOrDefault(emptyList())
    }
}
