package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.blurHappySize
import app.linkpoint.core.scene.quantizeSunShadowMapSize
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.BudgetTier
import app.linkpoint.viewer.world.shared.DeviceMemoryProfile
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import kotlin.math.roundToInt

/**
 * Pure-Kotlin badge identifiers for disabled or policy-locked graphics controls.
 * Mapped to localized string resources at the Compose UI boundary.
 */
enum class GraphicsCapabilityBadgeKey {
    ES_3_0_PLUS,
    FILAMENT_ONLY,
    BATTERY_SAVER,
    OS_POWER_SAVER,
    GAME_MODE_BATTERY,
    LOW_BATTERY,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    HIGH_END_TIER,
    HARDWARE_LIMIT,
    VULKAN_BELOW_1_2,
    GOVERNOR_BALANCED,
    GOVERNOR_CONSERVE,
}

enum class TextureResolutionSummaryKey {
    CONSTRAINED_TIER,
    HARDWARE_LIMIT,
    UNRESTRICTED,
}

enum class VramBudgetSummaryKey {
    CONSTRAINED_TIER,
    HARDWARE_LIMIT,
    UNRESTRICTED,
}

enum class BatterySaverSummaryKey {
    OS_POWER_SAVER,
    GAME_MODE_BATTERY,
    APP_ENABLED,
    OFF,
}

enum class PbrMaterialsSummaryKey {
    VULKAN_BELOW_1_2,
    CONSTRAINED_TIER,
    ENABLED,
    DISABLED,
}

enum class AvatarPbrSummaryKey {
    VULKAN_BELOW_1_2,
    CONSTRAINED_TIER,
    SAFETY_CEILING,
    AVAILABLE,
}

enum class DynamicResolutionSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    ENABLED,
    DISABLED,
}

enum class GlowBloomSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    ENABLED,
    DISABLED,
}

enum class AdaptiveExposureSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    ENABLED,
    DISABLED,
}

enum class BloomStrengthSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    NEEDS_GLOW,
    ENABLED,
}

enum class AnisotropySummaryKey {
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    AVAILABLE,
}

enum class AntiAliasingSummaryKey {
    GLES,
    GLES3_DEPTH_POSTFX_FALLBACK,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    AVAILABLE,
}

enum class SsaoSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    AVAILABLE,
}

enum class SsrSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    NEEDS_IBL,
    ENABLED,
    DISABLED,
}

enum class OptionalPostFxSummaryKey {
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    AVAILABLE,
}

enum class AuroraWeatherSummaryKey {
    BATTERY_SAVER,
    OS_POWER_SAVER,
    GAME_MODE_BATTERY,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    AVAILABLE,
}

enum class PredictivePreloadSummaryKey {
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    ENABLED,
    DISABLED,
}

enum class StereoPreviewSummaryKey {
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    ENABLED,
    DISABLED,
}

enum class SunMoonShadowSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    AVAILABLE,
}

enum class ProjectorsShadowSummaryKey {
    UNSUPPORTED_ES2,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    AVAILABLE,
}

enum class PhototoolsPostFxNoticeKey {
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
}

enum class PhototoolsQualityNoteKey {
    UNSUPPORTED_ES2,
    GLES,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
}

enum class ShadowResolutionCapReason {
    BATTERY_SAVER,
    THERMAL_OR_GPU_LIMIT,
    CONSTRAINED_TIER,
    DETAIL_LEVEL_CAP,
}

data class ShadowResolutionState(
    val requestedScale: Float,
    val maxShadowMapSize: Int,
    val effectiveShadowMapSize: Int?,
    val isCapped: Boolean,
    val capReason: ShadowResolutionCapReason,
)

enum class EffectsBudgetSummaryKey {
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
    GOVERNOR_BALANCED,
    GLES_LIGHT_CAP,
    UNRESTRICTED,
}

data class LocalLightsControlState(
    val requestedMaxLocalLights: Int,
    val hardwareLocalLightsCeiling: Int,
    val effectiveMaxLocalLights: Int,
    val isCapped: Boolean,
    val badgeKey: GraphicsCapabilityBadgeKey?,
)

data class EffectsBudgetControlState(
    val requestedTier: EffectsBudgetTier,
    val maxAllowedTier: EffectsBudgetTier,
    val effectiveTier: EffectsBudgetTier,
    val effectiveMaxLocalLights: Int,
    val isTierCapped: Boolean,
    val badgeKey: GraphicsCapabilityBadgeKey?,
    val summaryKey: EffectsBudgetSummaryKey,
)

data class AvatarPbrControlState(
    val requestedMode: AvatarPbrMaterialsMode,
    val pbrControlEnabled: Boolean,
    val isSecondaryMapsClamped: Boolean,
    val badgeKey: GraphicsCapabilityBadgeKey?,
    val summaryKey: AvatarPbrSummaryKey,
) {
    fun isModeEnabled(mode: AvatarPbrMaterialsMode): Boolean = pbrControlEnabled || mode == AvatarPbrMaterialsMode.OFF
}

/**
 * Pure-Kotlin policy-driven capability model unifying backend, [RenderTierPolicy],
 * Battery Saver, and thermal protection gating across [GraphicsSettingsPanel] and [PhototoolsDrawer].
 *
 * Computes effective enabled/checked/selected states, badges, and summary keys without
 * mutating stored user preferences so settings restore cleanly if conditions change.
 */
data class GraphicsControlCapabilities(
    val backend: RenderBackendCapabilities,
    val tierPolicy: RenderTierPolicy,
    val batterySaverEnabled: Boolean,
    val thermalProtectionActive: Boolean = false,
    val thermalPreThrottle: Boolean = false,
    val dynamicResolutionEnabled: Boolean,
    val dynamicResolutionLockedOn: Boolean,
    val dynamicResolutionBadgeKey: GraphicsCapabilityBadgeKey?,
    val dynamicResolutionMinScalePercent: Int,
    val dynamicResolutionMaxScalePercent: Int,
    val predictivePreloadEnabled: Boolean,
    val predictivePreloadBadgeKey: GraphicsCapabilityBadgeKey?,
    val sunMoonShadowEnabled: Boolean,
    val projectorsShadowEnabled: Boolean,
    val sunMoonShadowBadgeKey: GraphicsCapabilityBadgeKey?,
    val projectorsShadowBadgeKey: GraphicsCapabilityBadgeKey?,
    val sunMoonShadowSummaryKey: SunMoonShadowSummaryKey,
    val projectorsShadowSummaryKey: ProjectorsShadowSummaryKey,
    val optionalPostFxEnabled: Boolean,
    val optionalPostFxBadgeKey: GraphicsCapabilityBadgeKey?,
    val glowBloomEnabled: Boolean,
    val glowBloomBadgeKey: GraphicsCapabilityBadgeKey?,
    val bloomStrengthBadgeKey: GraphicsCapabilityBadgeKey?,
    val filamentBloomOptionsBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val godRaysEnabled: Boolean,
    val godRaysBadgeKey: GraphicsCapabilityBadgeKey?,
    val godRaysSummaryKey: OptionalPostFxSummaryKey,
    val skyAuroraEnabled: Boolean,
    val skyAuroraBadgeKey: GraphicsCapabilityBadgeKey?,
    val skyAuroraSummaryKey: OptionalPostFxSummaryKey,
    val auroraWeatherEnabled: Boolean = true,
    val auroraWeatherBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val auroraWeatherSummaryKey: AuroraWeatherSummaryKey = AuroraWeatherSummaryKey.AVAILABLE,
    val auroraWeatherMaxDrops: Int = DeviceTierDefaults.forTier(tierPolicy.tier).maxWeatherDrops,
    val filamentQualityEnabled: Boolean,
    val postProcessingQualityEnabled: Boolean = !backend.isGles2Only,
    val heavyPostAndAaEnabled: Boolean,
    val antiAliasingBadgeKey: GraphicsCapabilityBadgeKey?,
    val antiAliasingSummaryKey: AntiAliasingSummaryKey,
    val ssaoEnabled: Boolean,
    val ssaoBadgeKey: GraphicsCapabilityBadgeKey?,
    val ssaoSummaryKey: SsaoSummaryKey,
    val ssrBadgeKey: GraphicsCapabilityBadgeKey?,
    val phototoolsPostFxNoticeKey: PhototoolsPostFxNoticeKey?,
    val phototoolsQualityNoteKey: PhototoolsQualityNoteKey?,
    val pbrAutoDisabledForVulkan: Boolean = false,
    val pbrMaterialsControlEnabled: Boolean = !pbrAutoDisabledForVulkan && tierPolicy.tier != DeviceTier.CONSTRAINED,
    val pbrMaterialsBadgeKey: GraphicsCapabilityBadgeKey? = when {
        pbrAutoDisabledForVulkan -> GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2
        tierPolicy.tier == DeviceTier.CONSTRAINED -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        else -> null
    },
    val stereoPreviewEnabled: Boolean = true,
    val stereoPreviewBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val anisotropyEnabled: Boolean = true,
    val anisotropyMaxLevel: Float = RenderSettingBounds.MAX_ANISOTROPY_LEVEL,
    val anisotropyBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val anisotropySummaryKey: AnisotropySummaryKey = AnisotropySummaryKey.AVAILABLE,
    val terrainTriplanarEnabled: Boolean = true,
    val terrainTriplanarBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val volumetricCloudsEnabled: Boolean = true,
    val volumetricCloudsBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val softShadowPcssEnabled: Boolean = true,
    val softShadowPcssBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val effectsBudgetBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val adaptiveExposureEnabled: Boolean = !backend.isGles2Only && optionalPostFxEnabled,
    val adaptiveExposureBadgeKey: GraphicsCapabilityBadgeKey? = if (backend.isGles2Only) {
        GraphicsCapabilityBadgeKey.ES_3_0_PLUS
    } else {
        optionalPostFxBadgeKey
    },
    val governorBudgetTier: BudgetTier? = null,
    val governorBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val maxAllowedTextureDimension: Int = TextureFetcher.MAX_SUPPORTED_DIMENSION,
    val textureResolutionBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val textureResolutionSummaryKey: TextureResolutionSummaryKey = TextureResolutionSummaryKey.UNRESTRICTED,
    val maxAllowedVramBudgetMb: Int = RenderMemoryBudget.MAX_VRAM_BUDGET_MB,
    val vramBudgetBadgeKey: GraphicsCapabilityBadgeKey? = null,
    val vramBudgetSummaryKey: VramBudgetSummaryKey = VramBudgetSummaryKey.UNRESTRICTED,
    val osPowerSaveMode: Boolean = false,
    val gameModeBattery: Boolean = false,
    val batterySaverEnforcedBySystem: Boolean = osPowerSaveMode || gameModeBattery,
    val batterySaverBadgeKey: GraphicsCapabilityBadgeKey? = when {
        osPowerSaveMode -> GraphicsCapabilityBadgeKey.OS_POWER_SAVER
        gameModeBattery -> GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY
        else -> null
    },
    val lowBatteryActive: Boolean = false,
) {
    /**
     * Returns the active governor or constrained-tier badge key for a graphics slider when its
     * effective runtime value is scaled down below the user's saved target value, or `null` when
     * unaffected.
     */
    fun sliderGovernorBadgeKey(isScaledDown: Boolean): GraphicsCapabilityBadgeKey? {
        if (!isScaledDown) return null
        return governorBadgeKey ?: GraphicsCapabilityBadgeKey.CONSTRAINED_TIER.takeIf {
            tierPolicy.tier == DeviceTier.CONSTRAINED
        }
    }

    fun isTextureDimensionEnabled(dimension: Int): Boolean = dimension <= maxAllowedTextureDimension

    fun effectiveMaxTextureDimension(rawDimension: Int): Int = rawDimension.coerceAtMost(maxAllowedTextureDimension)

    fun effectiveVramBudgetMb(rawVramBudgetMb: Int): Int = rawVramBudgetMb
        .coerceIn(RenderMemoryBudget.MIN_VRAM_BUDGET_MB, RenderMemoryBudget.MAX_VRAM_BUDGET_MB)
        .coerceAtMost(maxAllowedVramBudgetMb)

    val maxAllowedEffectsBudgetTier: EffectsBudgetTier
        get() = when {
            batterySaverEnabled ||
                thermalProtectionActive ||
                tierPolicy.tier == DeviceTier.CONSTRAINED ||
                governorBudgetTier == BudgetTier.CONSERVE -> EffectsBudgetTier.LOW

            governorBudgetTier == BudgetTier.BALANCED -> EffectsBudgetTier.MEDIUM

            else -> EffectsBudgetTier.ULTRA
        }

    fun isEffectsBudgetTierEnabled(tier: EffectsBudgetTier): Boolean = tier.ordinal <= maxAllowedEffectsBudgetTier.ordinal

    fun effectiveEffectsBudgetTier(rawTier: EffectsBudgetTier): EffectsBudgetTier = if (rawTier.ordinal > maxAllowedEffectsBudgetTier.ordinal) {
        maxAllowedEffectsBudgetTier
    } else {
        rawTier
    }

    private fun defaultLocalLightScale(): Float = when (governorBudgetTier) {
        BudgetTier.CONSERVE -> RenderSettingBounds.HARD_THROTTLE_LOCAL_LIGHT_SCALE
        BudgetTier.BALANCED -> 0.5f
        BudgetTier.FULL, null -> 1.0f
    }

    /**
     * Resolves the active local-light hardware ceiling and effective light cap for [effectsBudgetTier]
     * and [userMaxLocalLights], matching `SharedEffectsBudgetResolver.resolve` across constrained
     * device tier, Battery Saver, thermal throttling, governor scale, and Filament vs OpenGL ES.
     */
    fun resolveLocalLightsControlState(
        effectsBudgetTier: EffectsBudgetTier,
        userMaxLocalLights: Int,
        localLightScale: Float = defaultLocalLightScale(),
    ): LocalLightsControlState {
        val tierDefaults = DeviceTierDefaults.forTier(tierPolicy.tier)
        val applyTierCeiling = tierPolicy.tier == DeviceTier.CONSTRAINED
        val requestedTierLights = if (backend.isGlesActive) {
            effectsBudgetTier.maxGlesLocalLights
        } else {
            effectsBudgetTier.maxFilamentLocalLights
        }
        val tierLimitLights = if (backend.isGlesActive) {
            tierDefaults.maxGlesLocalLights
        } else {
            tierDefaults.maxFilamentLocalLights
        }
        val baseLights = if (applyTierCeiling) {
            minOf(requestedTierLights, tierLimitLights)
        } else {
            requestedTierLights
        }
        val safeScale = if (localLightScale.isNaN()) 1.0f else localLightScale
        val hardThrottle = batterySaverEnabled || thermalProtectionActive
        val effectiveScale = if (hardThrottle) {
            minOf(safeScale, RenderSettingBounds.HARD_THROTTLE_LOCAL_LIGHT_SCALE)
        } else {
            safeScale
        }.coerceIn(0f, 1f)
        val hardwareCeiling = if (baseLights <= 0) {
            0
        } else {
            (baseLights * effectiveScale)
                .roundToInt()
                .coerceIn(
                    RenderSettingBounds.MIN_ACTIVE_LOCAL_LIGHTS,
                    RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS,
                )
        }
        val clampedUser = RenderSettingBounds.clampMaxLocalLights(userMaxLocalLights)
        val effectiveLights = when {
            clampedUser == RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> 0
            clampedUser > 0 -> minOf(hardwareCeiling, clampedUser)
            else -> hardwareCeiling
        }
        val glesLowerThanFilament = backend.isGlesActive &&
            effectsBudgetTier.maxGlesLocalLights < effectsBudgetTier.maxFilamentLocalLights
        val reducedByRuntimePolicy = hardThrottle ||
            effectiveScale < 0.999f ||
            (applyTierCeiling && tierLimitLights < requestedTierLights) ||
            glesLowerThanFilament
        val isCapped = when {
            clampedUser == RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> false
            clampedUser > 0 -> effectiveLights < clampedUser
            else -> reducedByRuntimePolicy
        }
        val badgeKey = if (!isCapped) {
            null
        } else {
            when {
                batterySaverEnabled -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
                thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
                governorBadgeKey != null && effectiveScale < 0.999f -> governorBadgeKey
                applyTierCeiling -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
                glesLowerThanFilament -> GraphicsCapabilityBadgeKey.HARDWARE_LIMIT
                else -> null
            }
        }
        return LocalLightsControlState(
            requestedMaxLocalLights = clampedUser,
            hardwareLocalLightsCeiling = hardwareCeiling,
            effectiveMaxLocalLights = effectiveLights,
            isCapped = isCapped,
            badgeKey = badgeKey,
        )
    }

    /**
     * Resolves the effective [EffectsBudgetTier], active local-light ceiling, badge, and summary
     * key for [requestedTier] without mutating saved user preferences.
     */
    fun resolveEffectsBudgetControlState(
        requestedTier: EffectsBudgetTier,
        localLightScale: Float = defaultLocalLightScale(),
    ): EffectsBudgetControlState {
        val maxTier = maxAllowedEffectsBudgetTier
        val effectiveTier = effectiveEffectsBudgetTier(requestedTier)
        val lightsState = resolveLocalLightsControlState(
            effectsBudgetTier = requestedTier,
            userMaxLocalLights = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
            localLightScale = localLightScale,
        )
        val glesLightCapActive = backend.isGlesActive &&
            requestedTier.maxGlesLocalLights < requestedTier.maxFilamentLocalLights
        val summaryKey = when {
            batterySaverEnabled -> EffectsBudgetSummaryKey.BATTERY_SAVER
            thermalProtectionActive -> EffectsBudgetSummaryKey.THERMAL_THROTTLING
            tierPolicy.tier == DeviceTier.CONSTRAINED -> EffectsBudgetSummaryKey.CONSTRAINED_TIER
            governorBudgetTier == BudgetTier.CONSERVE -> EffectsBudgetSummaryKey.GOVERNOR_CONSERVE
            governorBudgetTier == BudgetTier.BALANCED -> EffectsBudgetSummaryKey.GOVERNOR_BALANCED
            glesLightCapActive -> EffectsBudgetSummaryKey.GLES_LIGHT_CAP
            else -> EffectsBudgetSummaryKey.UNRESTRICTED
        }
        return EffectsBudgetControlState(
            requestedTier = requestedTier,
            maxAllowedTier = maxTier,
            effectiveTier = effectiveTier,
            effectiveMaxLocalLights = lightsState.effectiveMaxLocalLights,
            isTierCapped = effectiveTier != requestedTier,
            badgeKey = effectsBudgetBadgeKey,
            summaryKey = summaryKey,
        )
    }

    fun effectiveBatterySaverChecked(rawEnabled: Boolean): Boolean = batterySaverEnabled || rawEnabled

    val isBatterySaverControlEnabled: Boolean
        get() = !batterySaverEnforcedBySystem

    fun batterySaverSummaryKey(rawEnabled: Boolean): BatterySaverSummaryKey = when {
        osPowerSaveMode -> BatterySaverSummaryKey.OS_POWER_SAVER
        gameModeBattery -> BatterySaverSummaryKey.GAME_MODE_BATTERY
        batterySaverEnabled || rawEnabled -> BatterySaverSummaryKey.APP_ENABLED
        else -> BatterySaverSummaryKey.OFF
    }

    fun effectiveDrawDistanceMeters(
        rawDrawDistanceMeters: Float,
        drawDistanceScale: Float = 1f,
    ): Float {
        val clampedUser = RenderSettingBounds.clampDrawDistance(rawDrawDistanceMeters)
        val tierCapped = if (tierPolicy.tier == DeviceTier.CONSTRAINED) {
            minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.drawDistanceMeters)
        } else {
            clampedUser
        }
        val safeScale = if (drawDistanceScale.isNaN()) {
            1.0f
        } else {
            drawDistanceScale.coerceIn(0.1f, 1.0f)
        }
        if (safeScale >= 0.999f) return tierCapped
        val floor = minOf(tierCapped, RenderSettingBounds.MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS)
        return (tierCapped * safeScale).coerceAtLeast(floor)
    }

    fun effectiveMaxDrawnObjects(
        rawMaxDrawnObjects: Int,
        drawnObjectsScale: Float = 1f,
    ): Int {
        val clampedUser = RenderSettingBounds.clampMaxObjects(rawMaxDrawnObjects)
        val tierCapped = if (tierPolicy.tier == DeviceTier.CONSTRAINED) {
            minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.maxDrawnObjects)
        } else {
            clampedUser
        }
        val safeScale = if (drawnObjectsScale.isNaN()) {
            1.0f
        } else {
            drawnObjectsScale.coerceIn(0.1f, 1.0f)
        }
        if (safeScale >= 0.999f) return tierCapped
        val floor = minOf(tierCapped, RenderSettingBounds.MIN_EFFECTIVE_DRAWN_OBJECTS_FLOOR)
        return (tierCapped * safeScale).roundToInt().coerceAtLeast(floor)
    }

    fun effectiveLodFactor(
        rawLodFactor: Float,
        lodScaleMultiplier: Float = 1f,
    ): Float {
        val clampedUser = RenderSettingBounds.clampLodFactor(rawLodFactor)
        val tierCapped = if (tierPolicy.tier == DeviceTier.CONSTRAINED) {
            minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.lodFactor)
        } else {
            clampedUser
        }
        val safeScale = if (lodScaleMultiplier.isNaN()) {
            1.0f
        } else {
            lodScaleMultiplier.coerceIn(0.1f, 1.0f)
        }
        if (safeScale >= 0.999f) return tierCapped
        return (tierCapped * safeScale).coerceAtLeast(RenderSettingBounds.MIN_EFFECTIVE_LOD_FACTOR_FLOOR)
    }

    fun effectiveMaxAvatarComplexity(
        rawMaxAvatarComplexity: Int,
        avatarComplexityScale: Float = 1f,
    ): Int {
        if (rawMaxAvatarComplexity <= 0 && tierPolicy.tier != DeviceTier.CONSTRAINED) return 0
        val tierCapped = if (rawMaxAvatarComplexity <= 0) {
            DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity
        } else {
            val clampedUser = rawMaxAvatarComplexity.coerceIn(
                AvatarComplexity.MIN_COMPLEXITY_LIMIT,
                AvatarComplexity.MAX_COMPLEXITY_LIMIT,
            )
            if (tierPolicy.tier == DeviceTier.CONSTRAINED) {
                minOf(clampedUser, DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity)
            } else {
                clampedUser
            }
        }
        val safeScale = if (avatarComplexityScale.isNaN()) {
            1.0f
        } else {
            avatarComplexityScale.coerceIn(0.1f, 1.0f)
        }
        if (safeScale >= 0.999f) return tierCapped
        return (tierCapped * safeScale)
            .roundToInt()
            .coerceAtLeast(AvatarComplexity.MIN_COMPLEXITY_LIMIT)
    }

    fun isMaxAvatarComplexityCapped(
        rawMaxAvatarComplexity: Int,
        effectiveMaxAvatarComplexity: Int,
    ): Boolean = (rawMaxAvatarComplexity > 0 && effectiveMaxAvatarComplexity in 1 until rawMaxAvatarComplexity) ||
        (rawMaxAvatarComplexity <= 0 && effectiveMaxAvatarComplexity > 0)

    fun frameRateCapBadgeKey(userFrameRateCap: FrameRateCap): GraphicsCapabilityBadgeKey? = when {
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING

        osPowerSaveMode -> GraphicsCapabilityBadgeKey.OS_POWER_SAVER

        gameModeBattery -> GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY

        batterySaverEnabled -> GraphicsCapabilityBadgeKey.BATTERY_SAVER

        lowBatteryActive -> GraphicsCapabilityBadgeKey.LOW_BATTERY

        tierPolicy.tier == DeviceTier.CONSTRAINED && userFrameRateCap == FrameRateCap.AUTO ->
            GraphicsCapabilityBadgeKey.CONSTRAINED_TIER

        else -> null
    }
    fun effectivePbrMaterialsChecked(rawEnabled: Boolean): Boolean = pbrMaterialsControlEnabled && rawEnabled

    fun pbrMaterialsSummaryKey(rawEnabled: Boolean): PbrMaterialsSummaryKey = when {
        pbrAutoDisabledForVulkan -> PbrMaterialsSummaryKey.VULKAN_BELOW_1_2
        tierPolicy.tier == DeviceTier.CONSTRAINED -> PbrMaterialsSummaryKey.CONSTRAINED_TIER
        rawEnabled -> PbrMaterialsSummaryKey.ENABLED
        else -> PbrMaterialsSummaryKey.DISABLED
    }

    /**
     * Resolves avatar PBR chip enablement, badge key, summary key, and secondary-map safety clamp
     * state without mutating stored user preferences. [AvatarPbrControlState.isSecondaryMapsClamped]
     * is always `false` when PBR is disabled by Vulkan < 1.2 or [DeviceTier.CONSTRAINED].
     */
    fun resolveAvatarPbrControlState(
        requestedMode: AvatarPbrMaterialsMode,
        secondaryMapsClampedBySafetyCeiling: Boolean = false,
        safetyCeilingActive: Boolean = false,
    ): AvatarPbrControlState {
        val pbrEnabled = pbrMaterialsControlEnabled
        val isSecondaryMapsClamped = pbrEnabled && secondaryMapsClampedBySafetyCeiling
        val badgeKey = when {
            !pbrEnabled -> pbrMaterialsBadgeKey
            isSecondaryMapsClamped -> sliderGovernorBadgeKey(true)
            else -> null
        }
        val summaryKey = when {
            pbrAutoDisabledForVulkan -> AvatarPbrSummaryKey.VULKAN_BELOW_1_2

            tierPolicy.tier == DeviceTier.CONSTRAINED -> AvatarPbrSummaryKey.CONSTRAINED_TIER

            isSecondaryMapsClamped ||
                (
                    safetyCeilingActive &&
                        (
                            requestedMode == AvatarPbrMaterialsMode.MATCH_WORLD ||
                                requestedMode == AvatarPbrMaterialsMode.FULL
                            )
                    ) -> AvatarPbrSummaryKey.SAFETY_CEILING

            else -> AvatarPbrSummaryKey.AVAILABLE
        }
        return AvatarPbrControlState(
            requestedMode = requestedMode,
            pbrControlEnabled = pbrEnabled,
            isSecondaryMapsClamped = isSecondaryMapsClamped,
            badgeKey = badgeKey,
            summaryKey = summaryKey,
        )
    }
    fun effectiveDynamicResolutionChecked(rawEnabled: Boolean): Boolean = when {
        !backend.dynamicResolutionEnabled -> false
        dynamicResolutionLockedOn -> true
        else -> rawEnabled
    }

    fun dynamicResolutionSummaryKey(rawEnabled: Boolean): DynamicResolutionSummaryKey = when {
        !backend.dynamicResolutionEnabled -> DynamicResolutionSummaryKey.UNSUPPORTED_ES2
        batterySaverEnabled -> DynamicResolutionSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> DynamicResolutionSummaryKey.THERMAL_THROTTLING
        tierPolicy.forceDynamicResolution -> DynamicResolutionSummaryKey.CONSTRAINED_TIER
        thermalPreThrottle -> DynamicResolutionSummaryKey.THERMAL_PRE_THROTTLE
        rawEnabled -> DynamicResolutionSummaryKey.ENABLED
        else -> DynamicResolutionSummaryKey.DISABLED
    }

    fun isAnisotropyLevelEnabled(level: Float): Boolean = anisotropyEnabled && level <= anisotropyMaxLevel

    fun effectiveAnisotropyLevel(rawLevel: Float): Float {
        if (!anisotropyEnabled) return RenderSettingBounds.MIN_ANISOTROPY_LEVEL
        val clamped = RenderSettingBounds.clampAnisotropyLevel(rawLevel).coerceAtMost(anisotropyMaxLevel)
        return RenderSettingBounds.ANISOTROPY_LEVEL_TIERS.minBy { kotlin.math.abs(it - clamped) }
    }

    fun effectivePredictivePreloadChecked(rawEnabled: Boolean): Boolean = predictivePreloadEnabled && rawEnabled

    fun predictivePreloadSummaryKey(rawEnabled: Boolean): PredictivePreloadSummaryKey = when {
        batterySaverEnabled -> PredictivePreloadSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> PredictivePreloadSummaryKey.THERMAL_THROTTLING
        tierPolicy.tier == DeviceTier.CONSTRAINED -> PredictivePreloadSummaryKey.CONSTRAINED_TIER
        governorBudgetTier == BudgetTier.CONSERVE -> PredictivePreloadSummaryKey.GOVERNOR_CONSERVE
        rawEnabled -> PredictivePreloadSummaryKey.ENABLED
        else -> PredictivePreloadSummaryKey.DISABLED
    }

    fun effectiveStereoPreviewChecked(rawEnabled: Boolean): Boolean = stereoPreviewEnabled && rawEnabled

    fun stereoPreviewSummaryKey(rawEnabled: Boolean): StereoPreviewSummaryKey = when {
        batterySaverEnabled -> StereoPreviewSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> StereoPreviewSummaryKey.THERMAL_THROTTLING
        !tierPolicy.allowStereoPreview -> StereoPreviewSummaryKey.CONSTRAINED_TIER
        governorBudgetTier == BudgetTier.CONSERVE -> StereoPreviewSummaryKey.GOVERNOR_CONSERVE
        rawEnabled -> StereoPreviewSummaryKey.ENABLED
        else -> StereoPreviewSummaryKey.DISABLED
    }

    fun effectiveShadowDetail(rawDetail: Int): Int = when {
        !sunMoonShadowEnabled -> 0
        !projectorsShadowEnabled && rawDetail >= 2 -> 1
        else -> rawDetail.coerceIn(0, 2)
    }

    /**
     * Resolves the runtime shadow-map ceiling and effective pixel size for [shadowDetail] and
     * [shadowScale] on a viewport of [viewportWidth] × [viewportHeight] pixels, matching
     * [FilamentRenderPolicy.resolveShadowMapMaxSize], `WorldRendererEnvironmentDelegate`
     * (Filament), and `resolveGlesSunShadowMapSize` (OpenGL ES).
     */
    fun resolveShadowResolution(
        shadowDetail: Int,
        shadowScale: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        gpuOverloaded: Boolean = false,
    ): ShadowResolutionState {
        val effectiveGpuOverloaded = gpuOverloaded || thermalProtectionActive
        val rawMaxSize = FilamentRenderPolicy.resolveShadowMapMaxSize(
            shadowDetail = shadowDetail,
            gpuOverloaded = effectiveGpuOverloaded,
            batterySaver = batterySaverEnabled,
            deviceTier = tierPolicy.tier,
        )
        val maxShadowMapSize = if (backend.isGlesActive) {
            rawMaxSize.coerceAtLeast(256)
        } else {
            rawMaxSize.coerceAtLeast(512)
        }
        val capReason = when {
            batterySaverEnabled -> ShadowResolutionCapReason.BATTERY_SAVER
            effectiveGpuOverloaded -> ShadowResolutionCapReason.THERMAL_OR_GPU_LIMIT
            tierPolicy.tier == DeviceTier.CONSTRAINED -> ShadowResolutionCapReason.CONSTRAINED_TIER
            else -> ShadowResolutionCapReason.DETAIL_LEVEL_CAP
        }
        val safeScale = if (shadowScale.isFinite()) {
            shadowScale.coerceIn(0.5f, 1.5f)
        } else {
            1.0f
        }
        val longestEdge = maxOf(viewportWidth, viewportHeight)
        if (longestEdge <= 0) {
            return ShadowResolutionState(
                requestedScale = safeScale,
                maxShadowMapSize = maxShadowMapSize,
                effectiveShadowMapSize = null,
                isCapped = false,
                capReason = capReason,
            )
        }
        val (scaledSize, effectiveSize) = if (backend.isGlesActive) {
            val baseDim = longestEdge.coerceIn(minOf(512, maxShadowMapSize), maxShadowMapSize)
            val scaled = blurHappySize(baseDim, safeScale)
            scaled to scaled.coerceIn(256, maxShadowMapSize)
        } else {
            val scaled = blurHappySize(longestEdge, safeScale)
            scaled to quantizeSunShadowMapSize(scaled, maxShadowMapSize)
        }
        return ShadowResolutionState(
            requestedScale = safeScale,
            maxShadowMapSize = maxShadowMapSize,
            effectiveShadowMapSize = effectiveSize,
            isCapped = scaledSize > maxShadowMapSize,
            capReason = capReason,
        )
    }

    fun effectiveGlowBloomChecked(rawGlowOn: Boolean): Boolean = glowBloomEnabled && rawGlowOn

    fun glowBloomSummaryKey(rawGlowOn: Boolean): GlowBloomSummaryKey = when {
        backend.isGles2Only -> GlowBloomSummaryKey.UNSUPPORTED_ES2
        batterySaverEnabled -> GlowBloomSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> GlowBloomSummaryKey.THERMAL_THROTTLING
        tierPolicy.capOptionalPostFx -> GlowBloomSummaryKey.CONSTRAINED_TIER
        governorBudgetTier == BudgetTier.CONSERVE -> GlowBloomSummaryKey.GOVERNOR_CONSERVE
        thermalPreThrottle -> GlowBloomSummaryKey.THERMAL_PRE_THROTTLE
        rawGlowOn -> GlowBloomSummaryKey.ENABLED
        else -> GlowBloomSummaryKey.DISABLED
    }

    fun effectiveAdaptiveExposureChecked(rawEnabled: Boolean): Boolean = adaptiveExposureEnabled && rawEnabled

    fun adaptiveExposureSummaryKey(rawEnabled: Boolean): AdaptiveExposureSummaryKey = when {
        backend.isGles2Only -> AdaptiveExposureSummaryKey.UNSUPPORTED_ES2
        batterySaverEnabled -> AdaptiveExposureSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> AdaptiveExposureSummaryKey.THERMAL_THROTTLING
        tierPolicy.capOptionalPostFx -> AdaptiveExposureSummaryKey.CONSTRAINED_TIER
        governorBudgetTier == BudgetTier.CONSERVE -> AdaptiveExposureSummaryKey.GOVERNOR_CONSERVE
        thermalPreThrottle -> AdaptiveExposureSummaryKey.THERMAL_PRE_THROTTLE
        rawEnabled -> AdaptiveExposureSummaryKey.ENABLED
        else -> AdaptiveExposureSummaryKey.DISABLED
    }

    fun isBloomStrengthEnabled(rawGlowOn: Boolean): Boolean = glowBloomEnabled && rawGlowOn

    fun isFilamentBloomOptionsEnabled(rawGlowOn: Boolean): Boolean = postProcessingQualityEnabled && isBloomStrengthEnabled(rawGlowOn)

    fun effectiveBloomLensFlareChecked(rawGlowOn: Boolean, rawLensFlare: Boolean): Boolean = isFilamentBloomOptionsEnabled(rawGlowOn) && rawLensFlare

    fun bloomStrengthSummaryKey(rawGlowOn: Boolean): BloomStrengthSummaryKey = when {
        backend.isGles2Only -> BloomStrengthSummaryKey.UNSUPPORTED_ES2
        batterySaverEnabled -> BloomStrengthSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> BloomStrengthSummaryKey.THERMAL_THROTTLING
        tierPolicy.capOptionalPostFx -> BloomStrengthSummaryKey.CONSTRAINED_TIER
        governorBudgetTier == BudgetTier.CONSERVE -> BloomStrengthSummaryKey.GOVERNOR_CONSERVE
        thermalPreThrottle -> BloomStrengthSummaryKey.THERMAL_PRE_THROTTLE
        rawGlowOn -> BloomStrengthSummaryKey.ENABLED
        else -> BloomStrengthSummaryKey.NEEDS_GLOW
    }

    fun effectiveGodRaysChecked(rawEnabled: Boolean): Boolean = godRaysEnabled && rawEnabled

    fun effectiveSkyAuroraChecked(rawEnabled: Boolean): Boolean = skyAuroraEnabled && rawEnabled

    fun isGles3DepthPostFxActive(
        ssaoQuality: SsaoQuality,
        ssrEnabled: Boolean,
        dynamicSkyIbl: Boolean,
        dofEnabled: Boolean,
    ): Boolean = !filamentQualityEnabled &&
        !backend.isGles2Only &&
        (
            effectiveSsaoQuality(ssaoQuality) != SsaoQuality.OFF ||
                effectiveSsrChecked(ssrEnabled, dynamicSkyIbl) ||
                (optionalPostFxEnabled && dofEnabled)
            )

    /**
     * Returns `true` when Filament's spatial upscaler (SGSR 1.0 / FSR1) is active for
     * [dynamicResolutionEnabled] under the current device tier, power, and governor policy,
     * matching `WorldRenderOptimization.resolveRenderResolutionProfile`.
     *
     * When active, Filament suppresses FXAA to prevent spatial-upscaler edge ringing and keeps
     * single-sample rendering (`msaaSampleCount = 1`).
     */
    fun isFilamentSpatialUpscalingActive(dynamicResolutionEnabled: Boolean): Boolean {
        if (!filamentQualityEnabled) return false
        if (batterySaverEnabled || thermalProtectionActive) return false
        if (!tierPolicy.allowHighQualityUpscaling) return false
        if (governorBudgetTier == BudgetTier.CONSERVE) return false
        return effectiveDynamicResolutionChecked(dynamicResolutionEnabled) ||
            governorBudgetTier == BudgetTier.BALANCED
    }

    fun isAntiAliasingModeEnabled(
        mode: AntiAliasingMode,
        spatialUpscalingActive: Boolean = false,
        depthPostFxActive: Boolean = false,
    ): Boolean = when {
        filamentQualityEnabled -> when (mode) {
            AntiAliasingMode.TAA,
            AntiAliasingMode.MSAA_4X,
            -> heavyPostAndAaEnabled

            AntiAliasingMode.FXAA -> !spatialUpscalingActive

            AntiAliasingMode.NONE -> true
        }

        backend.isGles2Only -> when (mode) {
            AntiAliasingMode.NONE -> true

            AntiAliasingMode.MSAA_4X ->
                !batterySaverEnabled &&
                    !thermalProtectionActive &&
                    tierPolicy.tier != DeviceTier.CONSTRAINED &&
                    governorBudgetTier != BudgetTier.CONSERVE

            AntiAliasingMode.FXAA,
            AntiAliasingMode.TAA,
            -> false
        }

        else -> when (mode) {
            AntiAliasingMode.NONE -> true

            AntiAliasingMode.FXAA ->
                !batterySaverEnabled &&
                    !thermalProtectionActive &&
                    !tierPolicy.capOptionalPostFx &&
                    governorBudgetTier != BudgetTier.CONSERVE

            AntiAliasingMode.MSAA_4X -> heavyPostAndAaEnabled && !depthPostFxActive

            AntiAliasingMode.TAA -> false
        }
    }

    fun effectiveAntiAliasingMode(
        rawMode: AntiAliasingMode,
        spatialUpscalingActive: Boolean = false,
        depthPostFxActive: Boolean = false,
    ): AntiAliasingMode = when {
        !filamentQualityEnabled &&
            !backend.isGles2Only &&
            (rawMode == AntiAliasingMode.TAA || (rawMode == AntiAliasingMode.MSAA_4X && depthPostFxActive)) ->
            if (
                isAntiAliasingModeEnabled(
                    AntiAliasingMode.FXAA,
                    spatialUpscalingActive = spatialUpscalingActive,
                    depthPostFxActive = depthPostFxActive,
                )
            ) {
                AntiAliasingMode.FXAA
            } else {
                AntiAliasingMode.NONE
            }

        !isAntiAliasingModeEnabled(
            rawMode,
            spatialUpscalingActive = spatialUpscalingActive,
            depthPostFxActive = depthPostFxActive,
        ) -> AntiAliasingMode.NONE

        else -> rawMode
    }

    fun antiAliasingSummaryKey(depthPostFxActive: Boolean): AntiAliasingSummaryKey = when {
        depthPostFxActive &&
            !filamentQualityEnabled &&
            !backend.isGles2Only &&
            antiAliasingSummaryKey == AntiAliasingSummaryKey.GLES ->
            AntiAliasingSummaryKey.GLES3_DEPTH_POSTFX_FALLBACK

        else -> antiAliasingSummaryKey
    }

    fun effectiveSsaoQuality(rawQuality: SsaoQuality): SsaoQuality = if (ssaoEnabled) {
        rawQuality
    } else {
        SsaoQuality.OFF
    }

    fun isSsrEnabled(dynamicSkyIbl: Boolean): Boolean = heavyPostAndAaEnabled && dynamicSkyIbl

    fun effectiveSsrChecked(rawSsrEnabled: Boolean, dynamicSkyIbl: Boolean): Boolean = isSsrEnabled(dynamicSkyIbl) && rawSsrEnabled

    fun effectiveTerrainTriplanarChecked(rawEnabled: Boolean): Boolean = terrainTriplanarEnabled && rawEnabled

    fun effectiveVolumetricCloudsChecked(rawEnabled: Boolean): Boolean = volumetricCloudsEnabled && rawEnabled

    fun isSoftShadowPcssEnabled(effectiveShadowDetail: Int): Boolean = softShadowPcssEnabled && effectiveShadowDetail >= 1

    fun effectiveSoftShadowPcssChecked(rawEnabled: Boolean, effectiveShadowDetail: Int): Boolean = isSoftShadowPcssEnabled(effectiveShadowDetail) && rawEnabled

    fun ssrSummaryKey(rawSsrEnabled: Boolean, dynamicSkyIbl: Boolean): SsrSummaryKey = when {
        !postProcessingQualityEnabled -> SsrSummaryKey.UNSUPPORTED_ES2
        batterySaverEnabled -> SsrSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> SsrSummaryKey.THERMAL_THROTTLING
        !tierPolicy.allowHeavyPostAndAa -> SsrSummaryKey.CONSTRAINED_TIER
        governorBudgetTier == BudgetTier.CONSERVE -> SsrSummaryKey.GOVERNOR_CONSERVE
        !dynamicSkyIbl -> SsrSummaryKey.NEEDS_IBL
        rawSsrEnabled -> SsrSummaryKey.ENABLED
        else -> SsrSummaryKey.DISABLED
    }
}

/**
 * Parse a serialized [BudgetTier] name from [WorldStats.thermalGovernor]
 * or [WorldStats.budgetTier], returning `null` when unmeasured or unrecognized.
 */
fun parseGovernorBudgetTier(rawTier: String?): BudgetTier? {
    val trimmed = rawTier?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return BudgetTier.entries.firstOrNull {
        it.name.equals(trimmed, ignoreCase = true)
    }
}

/**
 * Resolve the live [BudgetTier] from [WorldStats], preferring
 * [WorldStats.thermalGovernor] and falling back to [WorldStats.budgetTier].
 */
fun resolveActiveGovernorBudgetTier(stats: WorldStats): BudgetTier? = parseGovernorBudgetTier(stats.thermalGovernor?.budgetTier ?: stats.budgetTier)

/**
 * Resolve all graphics and Phototools control gates from [RenderBackendStatus], [DeviceTier],
 * [batterySaverEnabled], [thermalProtectionActive], and live [governorBudgetTier] using
 * [RenderTierPolicy.forTier] as the single source of truth.
 */
fun resolveGraphicsControlCapabilities(
    status: RenderBackendStatus,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    batterySaverEnabled: Boolean = false,
    labels: RenderBackendLabels = RenderBackendLabels(),
    thermalProtectionActive: Boolean = false,
    thermalPreThrottle: Boolean = false,
    governorBudgetTier: BudgetTier? = null,
    osPowerSaveMode: Boolean = false,
    gameModeBattery: Boolean = false,
    maxAllowedTextureDimension: Int = TextureMemoryTier.fromDeviceTier(deviceTier).maxAllowedDimension,
    maxAllowedVramBudgetMb: Int = RenderMemoryBudget.effectiveVramBudgetMb(
        requestedMb = RenderMemoryBudget.MAX_VRAM_BUDGET_MB,
        memoryProfile = DeviceMemoryProfile(
            totalPhysicalRamBytes = (RenderMemoryBudget.RAM_CLASS_6GB_MAX_MB + 1L) * RenderMemoryBudget.BYTES_PER_MIB,
            isLowRamDevice = false,
            maxJavaHeapBytes = MemoryBudgetProfile.HIGH_END_HEAP_THRESHOLD_BYTES,
        ),
        deviceTier = deviceTier,
    ),
    lowBatteryActive: Boolean = false,
): GraphicsControlCapabilities {
    val backend = resolveRenderBackendCapabilities(status, labels)
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val isConstrainedTier = tierPolicy.tier == DeviceTier.CONSTRAINED
    val effectiveBatterySaver = batterySaverEnabled || osPowerSaveMode || gameModeBattery
    val effectiveThermalPreThrottle = thermalPreThrottle && !thermalProtectionActive
    val effectiveGovernorTier = when {
        effectiveBatterySaver || thermalProtectionActive -> BudgetTier.CONSERVE
        else -> governorBudgetTier
    }
    val governorConserveActive = effectiveGovernorTier == BudgetTier.CONSERVE
    val resolvedMaxTextureDim = maxAllowedTextureDimension.coerceIn(
        TextureFetcher.MIN_PRELOAD_MIP_DIM,
        TextureFetcher.MAX_SUPPORTED_DIMENSION,
    )
    val textureCappedByConstrainedTier = isConstrainedTier &&
        resolvedMaxTextureDim < TextureFetcher.MAX_SUPPORTED_DIMENSION
    val textureCappedByHardware = !textureCappedByConstrainedTier &&
        resolvedMaxTextureDim < TextureFetcher.MAX_SUPPORTED_DIMENSION
    val textureResolutionBadgeKey = when {
        textureCappedByConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        textureCappedByHardware -> GraphicsCapabilityBadgeKey.HARDWARE_LIMIT
        else -> null
    }
    val textureResolutionSummaryKey = when {
        textureCappedByConstrainedTier -> TextureResolutionSummaryKey.CONSTRAINED_TIER
        textureCappedByHardware -> TextureResolutionSummaryKey.HARDWARE_LIMIT
        else -> TextureResolutionSummaryKey.UNRESTRICTED
    }
    val resolvedMaxVramMb = maxAllowedVramBudgetMb.coerceIn(
        RenderMemoryBudget.MIN_VRAM_BUDGET_MB,
        RenderMemoryBudget.MAX_VRAM_BUDGET_MB,
    )
    val vramCappedByConstrainedTier = isConstrainedTier &&
        resolvedMaxVramMb < RenderMemoryBudget.MAX_VRAM_BUDGET_MB
    val vramCappedByHardware = !vramCappedByConstrainedTier &&
        resolvedMaxVramMb < RenderMemoryBudget.MAX_VRAM_BUDGET_MB
    val vramBudgetBadgeKey = when {
        vramCappedByConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        vramCappedByHardware -> GraphicsCapabilityBadgeKey.HARDWARE_LIMIT
        else -> null
    }
    val vramBudgetSummaryKey = when {
        vramCappedByConstrainedTier -> VramBudgetSummaryKey.CONSTRAINED_TIER
        vramCappedByHardware -> VramBudgetSummaryKey.HARDWARE_LIMIT
        else -> VramBudgetSummaryKey.UNRESTRICTED
    }
    val batterySaverEnforcedBySystem = osPowerSaveMode || gameModeBattery
    val batterySaverBadgeKey = when {
        osPowerSaveMode -> GraphicsCapabilityBadgeKey.OS_POWER_SAVER
        gameModeBattery -> GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY
        else -> null
    }

    val dynamicResolutionLockedOn = backend.dynamicResolutionEnabled &&
        (effectiveBatterySaver || thermalProtectionActive || tierPolicy.forceDynamicResolution || effectiveThermalPreThrottle)
    val dynamicResolutionEnabled = backend.dynamicResolutionEnabled && !dynamicResolutionLockedOn
    val dynamicResolutionBadgeKey = when {
        !backend.dynamicResolutionEnabled -> GraphicsCapabilityBadgeKey.ES_3_0_PLUS
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        tierPolicy.forceDynamicResolution -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        effectiveThermalPreThrottle -> GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE
        else -> null
    }
    val dynamicResolutionMaxScalePercent = if (effectiveThermalPreThrottle) {
        minOf((tierPolicy.dynamicResMaxScale * 100f).roundToInt(), 90)
    } else {
        (tierPolicy.dynamicResMaxScale * 100f).roundToInt()
    }

    val predictivePreloadEnabled = !effectiveBatterySaver &&
        !thermalProtectionActive &&
        !isConstrainedTier &&
        !governorConserveActive
    val predictivePreloadBadgeKey = when {
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }

    val stereoPreviewEnabled = !effectiveBatterySaver &&
        !thermalProtectionActive &&
        tierPolicy.allowStereoPreview &&
        !governorConserveActive
    val stereoPreviewBadgeKey = when {
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        !tierPolicy.allowStereoPreview -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }

    val sunMoonDisabledByPolicy = effectiveBatterySaver ||
        thermalProtectionActive ||
        governorConserveActive
    val sunMoonShadowEnabled = backend.sunMoonEnabled && !sunMoonDisabledByPolicy
    val sunMoonShadowBadgeKey = when {
        !backend.sunMoonEnabled -> GraphicsCapabilityBadgeKey.ES_3_0_PLUS
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }
    val sunMoonShadowSummaryKey = when {
        !backend.sunMoonEnabled -> SunMoonShadowSummaryKey.UNSUPPORTED_ES2
        effectiveBatterySaver -> SunMoonShadowSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> SunMoonShadowSummaryKey.THERMAL_THROTTLING
        isConstrainedTier -> SunMoonShadowSummaryKey.CONSTRAINED_TIER
        governorConserveActive -> SunMoonShadowSummaryKey.GOVERNOR_CONSERVE
        else -> SunMoonShadowSummaryKey.AVAILABLE
    }

    val projectorsShadowEnabled = backend.projectorsEnabled &&
        !effectiveBatterySaver &&
        !thermalProtectionActive &&
        !isConstrainedTier &&
        !governorConserveActive
    val projectorsShadowBadgeKey = when {
        !backend.projectorsEnabled -> GraphicsCapabilityBadgeKey.ES_3_0_PLUS
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }
    val projectorsShadowSummaryKey = when {
        !backend.projectorsEnabled -> ProjectorsShadowSummaryKey.UNSUPPORTED_ES2
        effectiveBatterySaver -> ProjectorsShadowSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> ProjectorsShadowSummaryKey.THERMAL_THROTTLING
        isConstrainedTier -> ProjectorsShadowSummaryKey.CONSTRAINED_TIER
        governorConserveActive -> ProjectorsShadowSummaryKey.GOVERNOR_CONSERVE
        else -> ProjectorsShadowSummaryKey.AVAILABLE
    }

    val optionalPostFxEnabled = !effectiveBatterySaver &&
        !thermalProtectionActive &&
        !tierPolicy.capOptionalPostFx &&
        !governorConserveActive &&
        !effectiveThermalPreThrottle
    val optionalPostFxBadgeKey = when {
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        tierPolicy.capOptionalPostFx -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        effectiveThermalPreThrottle -> GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE
        else -> null
    }
    val optionalPostFxSummaryKey = when {
        effectiveBatterySaver -> OptionalPostFxSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> OptionalPostFxSummaryKey.THERMAL_THROTTLING
        tierPolicy.capOptionalPostFx -> OptionalPostFxSummaryKey.CONSTRAINED_TIER
        governorConserveActive -> OptionalPostFxSummaryKey.GOVERNOR_CONSERVE
        effectiveThermalPreThrottle -> OptionalPostFxSummaryKey.THERMAL_PRE_THROTTLE
        else -> OptionalPostFxSummaryKey.AVAILABLE
    }
    val phototoolsPostFxNoticeKey = when {
        effectiveBatterySaver -> PhototoolsPostFxNoticeKey.BATTERY_SAVER
        thermalProtectionActive -> PhototoolsPostFxNoticeKey.THERMAL_THROTTLING
        tierPolicy.capOptionalPostFx -> PhototoolsPostFxNoticeKey.CONSTRAINED_TIER
        governorConserveActive -> PhototoolsPostFxNoticeKey.GOVERNOR_CONSERVE
        effectiveThermalPreThrottle -> PhototoolsPostFxNoticeKey.THERMAL_PRE_THROTTLE
        else -> null
    }

    val auroraWeatherEnabled = !effectiveBatterySaver && !thermalProtectionActive && !governorConserveActive
    val auroraWeatherBadgeKey = when {
        osPowerSaveMode -> GraphicsCapabilityBadgeKey.OS_POWER_SAVER
        gameModeBattery -> GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }
    val auroraWeatherSummaryKey = when {
        osPowerSaveMode -> AuroraWeatherSummaryKey.OS_POWER_SAVER
        gameModeBattery -> AuroraWeatherSummaryKey.GAME_MODE_BATTERY
        effectiveBatterySaver -> AuroraWeatherSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> AuroraWeatherSummaryKey.THERMAL_THROTTLING
        isConstrainedTier -> AuroraWeatherSummaryKey.CONSTRAINED_TIER
        governorConserveActive -> AuroraWeatherSummaryKey.GOVERNOR_CONSERVE
        else -> AuroraWeatherSummaryKey.AVAILABLE
    }
    val auroraWeatherMaxDrops = DeviceTierDefaults.forTier(deviceTier).maxWeatherDrops

    val filamentQualityEnabled = !backend.isGlesActive
    val postProcessingQualityEnabled = !backend.isGles2Only
    val glowBloomEnabled = postProcessingQualityEnabled && optionalPostFxEnabled
    val glowBloomBadgeKey = if (!postProcessingQualityEnabled) {
        GraphicsCapabilityBadgeKey.ES_3_0_PLUS
    } else {
        optionalPostFxBadgeKey
    }
    val filamentBloomOptionsBadgeKey = when {
        !postProcessingQualityEnabled -> GraphicsCapabilityBadgeKey.ES_3_0_PLUS
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        tierPolicy.capOptionalPostFx -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        effectiveThermalPreThrottle -> GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE
        else -> null
    }
    val heavyPostAndAaEnabled = postProcessingQualityEnabled &&
        !effectiveBatterySaver &&
        !thermalProtectionActive &&
        tierPolicy.allowHeavyPostAndAa &&
        !governorConserveActive
    val antiAliasingBadgeKey = when {
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        !tierPolicy.allowHeavyPostAndAa -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }
    val heavyPostBadgeKey = when {
        !postProcessingQualityEnabled -> GraphicsCapabilityBadgeKey.ES_3_0_PLUS
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        !tierPolicy.allowHeavyPostAndAa -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }
    val antiAliasingSummaryKey = when {
        effectiveBatterySaver -> AntiAliasingSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> AntiAliasingSummaryKey.THERMAL_THROTTLING
        !tierPolicy.allowHeavyPostAndAa -> AntiAliasingSummaryKey.CONSTRAINED_TIER
        governorConserveActive -> AntiAliasingSummaryKey.GOVERNOR_CONSERVE
        !filamentQualityEnabled -> AntiAliasingSummaryKey.GLES
        else -> AntiAliasingSummaryKey.AVAILABLE
    }
    val ssaoSummaryKey = when {
        !postProcessingQualityEnabled -> SsaoSummaryKey.UNSUPPORTED_ES2
        effectiveBatterySaver -> SsaoSummaryKey.BATTERY_SAVER
        thermalProtectionActive -> SsaoSummaryKey.THERMAL_THROTTLING
        !tierPolicy.allowHeavyPostAndAa -> SsaoSummaryKey.CONSTRAINED_TIER
        governorConserveActive -> SsaoSummaryKey.GOVERNOR_CONSERVE
        else -> SsaoSummaryKey.AVAILABLE
    }
    val phototoolsQualityNoteKey = when {
        !postProcessingQualityEnabled -> PhototoolsQualityNoteKey.UNSUPPORTED_ES2
        effectiveBatterySaver -> PhototoolsQualityNoteKey.BATTERY_SAVER
        thermalProtectionActive -> PhototoolsQualityNoteKey.THERMAL_THROTTLING
        !tierPolicy.allowHeavyPostAndAa -> PhototoolsQualityNoteKey.CONSTRAINED_TIER
        governorConserveActive -> PhototoolsQualityNoteKey.GOVERNOR_CONSERVE
        !filamentQualityEnabled -> PhototoolsQualityNoteKey.GLES
        else -> null
    }

    val anisotropyEnabled = !effectiveBatterySaver &&
        !thermalProtectionActive &&
        !isConstrainedTier &&
        !governorConserveActive
    val anisotropyMaxLevel = when {
        !anisotropyEnabled -> RenderSettingBounds.MIN_ANISOTROPY_LEVEL
        effectiveThermalPreThrottle -> 4f
        else -> RenderSettingBounds.MAX_ANISOTROPY_LEVEL
    }
    val anisotropyBadgeKey = when {
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        effectiveThermalPreThrottle -> GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE
        else -> null
    }
    val anisotropySummaryKey = when {
        effectiveBatterySaver -> AnisotropySummaryKey.BATTERY_SAVER
        thermalProtectionActive -> AnisotropySummaryKey.THERMAL_THROTTLING
        isConstrainedTier -> AnisotropySummaryKey.CONSTRAINED_TIER
        governorConserveActive -> AnisotropySummaryKey.GOVERNOR_CONSERVE
        effectiveThermalPreThrottle -> AnisotropySummaryKey.THERMAL_PRE_THROTTLE
        else -> AnisotropySummaryKey.AVAILABLE
    }
    val terrainTriplanarEnabled = backend.sunMoonEnabled &&
        !effectiveBatterySaver &&
        !thermalProtectionActive &&
        !isConstrainedTier &&
        !governorConserveActive
    val terrainTriplanarBadgeKey = when {
        !backend.sunMoonEnabled -> GraphicsCapabilityBadgeKey.ES_3_0_PLUS
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }
    val filamentHeavyFeatureEnabled = filamentQualityEnabled &&
        !effectiveBatterySaver &&
        !thermalProtectionActive &&
        tierPolicy.allowHeavyPostAndAa &&
        !governorConserveActive
    val volumetricCloudsEnabled = filamentHeavyFeatureEnabled
    val volumetricCloudsBadgeKey = when {
        !filamentQualityEnabled -> GraphicsCapabilityBadgeKey.FILAMENT_ONLY
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        !tierPolicy.allowHeavyPostAndAa -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        else -> null
    }
    val softShadowPcssEnabled = filamentHeavyFeatureEnabled &&
        tierPolicy.maxShadowType == app.linkpoint.core.scene.FilamentShadowType.PCSS
    val softShadowPcssBadgeKey = when {
        !filamentQualityEnabled -> GraphicsCapabilityBadgeKey.FILAMENT_ONLY

        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER

        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING

        !tierPolicy.allowHeavyPostAndAa -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER

        tierPolicy.maxShadowType != app.linkpoint.core.scene.FilamentShadowType.PCSS ->
            GraphicsCapabilityBadgeKey.HIGH_END_TIER

        governorConserveActive -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE

        else -> null
    }
    val effectsBudgetBadgeKey = when {
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        effectiveGovernorTier == BudgetTier.CONSERVE -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        effectiveGovernorTier == BudgetTier.BALANCED -> GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED
        else -> null
    }

    val adaptiveExposureEnabled = FilamentRenderPolicy.resolveAdaptiveExposureEnabled(
        requestedEnabled = true,
        es3Supported = !backend.isGles2Only,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = thermalProtectionActive,
        capOptionalPostFx = tierPolicy.capOptionalPostFx,
        allowOptionalPostFx = !governorConserveActive && !effectiveThermalPreThrottle,
    )
    val adaptiveExposureBadgeKey = if (backend.isGles2Only) {
        GraphicsCapabilityBadgeKey.ES_3_0_PLUS
    } else {
        optionalPostFxBadgeKey
    }

    val governorBadgeKey = when {
        effectiveBatterySaver -> GraphicsCapabilityBadgeKey.BATTERY_SAVER
        thermalProtectionActive -> GraphicsCapabilityBadgeKey.THERMAL_THROTTLING
        effectiveGovernorTier == BudgetTier.CONSERVE -> GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE
        effectiveGovernorTier == BudgetTier.BALANCED -> GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED
        else -> null
    }

    val pbrMaterialsControlEnabled = !status.pbrAutoDisabledForVulkan && !isConstrainedTier
    val pbrMaterialsBadgeKey = when {
        status.pbrAutoDisabledForVulkan -> GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2
        isConstrainedTier -> GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        else -> null
    }

    return GraphicsControlCapabilities(
        backend = backend,
        tierPolicy = tierPolicy,
        batterySaverEnabled = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
        thermalPreThrottle = effectiveThermalPreThrottle,
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        dynamicResolutionLockedOn = dynamicResolutionLockedOn,
        dynamicResolutionBadgeKey = dynamicResolutionBadgeKey,
        dynamicResolutionMinScalePercent = (tierPolicy.dynamicResMinScale * 100f).roundToInt(),
        dynamicResolutionMaxScalePercent = dynamicResolutionMaxScalePercent,
        predictivePreloadEnabled = predictivePreloadEnabled,
        predictivePreloadBadgeKey = predictivePreloadBadgeKey,
        sunMoonShadowEnabled = sunMoonShadowEnabled,
        projectorsShadowEnabled = projectorsShadowEnabled,
        sunMoonShadowBadgeKey = sunMoonShadowBadgeKey,
        projectorsShadowBadgeKey = projectorsShadowBadgeKey,
        sunMoonShadowSummaryKey = sunMoonShadowSummaryKey,
        projectorsShadowSummaryKey = projectorsShadowSummaryKey,
        optionalPostFxEnabled = optionalPostFxEnabled,
        optionalPostFxBadgeKey = optionalPostFxBadgeKey,
        glowBloomEnabled = glowBloomEnabled,
        glowBloomBadgeKey = glowBloomBadgeKey,
        bloomStrengthBadgeKey = glowBloomBadgeKey,
        filamentBloomOptionsBadgeKey = filamentBloomOptionsBadgeKey,
        godRaysEnabled = optionalPostFxEnabled,
        godRaysBadgeKey = optionalPostFxBadgeKey,
        godRaysSummaryKey = optionalPostFxSummaryKey,
        skyAuroraEnabled = optionalPostFxEnabled,
        skyAuroraBadgeKey = optionalPostFxBadgeKey,
        skyAuroraSummaryKey = optionalPostFxSummaryKey,
        auroraWeatherEnabled = auroraWeatherEnabled,
        auroraWeatherBadgeKey = auroraWeatherBadgeKey,
        auroraWeatherSummaryKey = auroraWeatherSummaryKey,
        auroraWeatherMaxDrops = auroraWeatherMaxDrops,
        filamentQualityEnabled = filamentQualityEnabled,
        postProcessingQualityEnabled = postProcessingQualityEnabled,
        heavyPostAndAaEnabled = heavyPostAndAaEnabled,
        antiAliasingBadgeKey = antiAliasingBadgeKey,
        antiAliasingSummaryKey = antiAliasingSummaryKey,
        ssaoEnabled = heavyPostAndAaEnabled,
        ssaoBadgeKey = heavyPostBadgeKey,
        ssaoSummaryKey = ssaoSummaryKey,
        ssrBadgeKey = heavyPostBadgeKey,
        phototoolsPostFxNoticeKey = phototoolsPostFxNoticeKey,
        phototoolsQualityNoteKey = phototoolsQualityNoteKey,
        pbrAutoDisabledForVulkan = status.pbrAutoDisabledForVulkan,
        pbrMaterialsControlEnabled = pbrMaterialsControlEnabled,
        pbrMaterialsBadgeKey = pbrMaterialsBadgeKey,
        stereoPreviewEnabled = stereoPreviewEnabled,
        stereoPreviewBadgeKey = stereoPreviewBadgeKey,
        anisotropyEnabled = anisotropyEnabled,
        anisotropyMaxLevel = anisotropyMaxLevel,
        anisotropyBadgeKey = anisotropyBadgeKey,
        anisotropySummaryKey = anisotropySummaryKey,
        terrainTriplanarEnabled = terrainTriplanarEnabled,
        terrainTriplanarBadgeKey = terrainTriplanarBadgeKey,
        volumetricCloudsEnabled = volumetricCloudsEnabled,
        volumetricCloudsBadgeKey = volumetricCloudsBadgeKey,
        softShadowPcssEnabled = softShadowPcssEnabled,
        softShadowPcssBadgeKey = softShadowPcssBadgeKey,
        effectsBudgetBadgeKey = effectsBudgetBadgeKey,
        adaptiveExposureEnabled = adaptiveExposureEnabled,
        adaptiveExposureBadgeKey = adaptiveExposureBadgeKey,
        governorBudgetTier = effectiveGovernorTier,
        governorBadgeKey = governorBadgeKey,
        maxAllowedTextureDimension = resolvedMaxTextureDim,
        textureResolutionBadgeKey = textureResolutionBadgeKey,
        textureResolutionSummaryKey = textureResolutionSummaryKey,
        maxAllowedVramBudgetMb = resolvedMaxVramMb,
        vramBudgetBadgeKey = vramBudgetBadgeKey,
        vramBudgetSummaryKey = vramBudgetSummaryKey,
        osPowerSaveMode = osPowerSaveMode,
        gameModeBattery = gameModeBattery,
        batterySaverEnforcedBySystem = batterySaverEnforcedBySystem,
        batterySaverBadgeKey = batterySaverBadgeKey,
        lowBatteryActive = lowBatteryActive,
    )
}
