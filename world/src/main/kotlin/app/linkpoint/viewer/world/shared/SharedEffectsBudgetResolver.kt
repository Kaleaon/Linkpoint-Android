package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.ThermalPressure
import app.linkpoint.viewer.world.WeatherRenderer
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlin.math.roundToInt

/**
 * Resolved per-frame light, particle, weather, and diagnostic beacon budgets shared by both Filament
 * ([app.linkpoint.viewer.world.WorldRenderer]) and OpenGL ES
 * ([app.linkpoint.viewer.world.gles.GlesWorldRenderer]).
 */
data class ResolvedEffectsBudget(
    val maxFilamentLocalLights: Int,
    val maxGlesLocalLights: Int,
    val maxLightRangeMeters: Float,
    val allowProjectorPrefetch: Boolean,
    val maxParticles: Int,
    val particleStepDivisor: Int,
    val maxWeatherDrops: Int,
    val allowWeather: Boolean,
    val allowWeatherShelterQuery: Boolean,
    val weatherShelterCheckIntervalNs: Long,
    val flexiStepDivisor: Int = SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR,
    val maxFlexiDistanceMeters: Float = SharedFlexiblePrimPolicy.MAX_FLEXI_DISTANCE_METERS,
    val maxFlexiUpdatesPerFrame: Int = SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME,
    val maxCategoryBeacons: Int = BeaconClassifier.DEFAULT_MAX_BEACONS,
    val categoryBeaconRefreshIntervalNs: Long = SharedEffectsBudgetResolver.DEFAULT_CATEGORY_BEACON_REFRESH_INTERVAL_NS,
    val worldLabelUpdateIntervalNs: Long = WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS,
    val maxVisibleWorldLabels: Int = WorldLabelProjector.MAX_VISIBLE_LABELS,
    val maxVisibleScriptErrorBadges: Int = WorldLabelProjector.MAX_VISIBLE_SCRIPT_ERROR_BADGES,
    val maxWorldLabelDistanceMeters: Float = WorldLabelProjector.MAX_DISTANCE_METERS,
    val worldLabelPositionThresholdPx: Float = WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX,
    val textureAnimStepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
    val hudTextureAnimStepDivisor: Int = SharedTextureAnimPolicy.HUD_FULL_STEP_DIVISOR,
    val maxTextureAnimDistanceMeters: Float = Float.POSITIVE_INFINITY,
    val maxFilamentStudioLocalLights: Int = maxFilamentLocalLights,
    val maxGlesStudioLocalLights: Int = maxGlesLocalLights,
)

/**
 * Pure-Kotlin budget resolver that unifies [GraphicsPreset] ceilings, [DeviceTier] /
 * [DeviceTierDefaults] / [RenderTierPolicy] hardware ceilings, `drawDistanceMeters`,
 * [AdaptiveFrameGovernor.BudgetSnapshot], and immediate Battery Saver / thermal throttling overrides.
 */
object SharedEffectsBudgetResolver {
    const val DEFAULT_LIGHT_FAR_CLIP_METERS = 256f
    const val DEFAULT_WEATHER_SHELTER_CHECK_INTERVAL_NS = 350_000_000L
    const val DEFAULT_CATEGORY_BEACON_REFRESH_INTERVAL_NS = 250_000_000L
    const val MIN_LOCAL_LIGHTS = RenderSettingBounds.MIN_ACTIVE_LOCAL_LIGHTS
    const val MIN_CATEGORY_BEACONS = 4
    const val MIN_VISIBLE_WORLD_LABELS = 8
    const val MIN_VISIBLE_SCRIPT_ERROR_BADGES = 4
    const val MIN_WORLD_LABEL_DISTANCE_METERS = 16f
    const val MIN_FLEXI_DISTANCE_METERS = 16f
    const val CONSTRAINED_BASE_FLEXI_DISTANCE_METERS = 32f
    const val STANDARD_BALANCED_MAX_FLEXI_UPDATES = 48
    const val STANDARD_CONSERVE_MAX_FLEXI_UPDATES = 24
    const val STANDARD_HARD_THROTTLE_MAX_FLEXI_UPDATES = 12
    const val CONSTRAINED_FULL_MAX_FLEXI_UPDATES = 24
    const val CONSTRAINED_BALANCED_MAX_FLEXI_UPDATES = 16
    const val CONSTRAINED_CONSERVE_MAX_FLEXI_UPDATES = 8
    const val CONSTRAINED_HARD_THROTTLE_MAX_FLEXI_UPDATES = 4
    private const val BALANCED_FLEXI_DISTANCE_SCALE = 0.75f
    private const val CONSERVE_FLEXI_DISTANCE_SCALE = 0.5f
    private const val CONSERVE_LOCAL_LIGHT_SCALE = RenderSettingBounds.HARD_THROTTLE_LOCAL_LIGHT_SCALE
    private const val CONSERVE_MAX_PARTICLES = 384
    private const val CONSERVE_PARTICLE_STEP_DIVISOR = 3
    private const val CONSERVE_WEATHER_SHELTER_INTERVAL_SCALE = 4.0f
    private const val BALANCED_CATEGORY_BEACON_SCALE = 0.5f
    private const val CONSERVE_CATEGORY_BEACON_SCALE = 0.25f
    private const val CONSTRAINED_BEACON_INTERVAL_SCALE = 2L
    private const val BALANCED_BEACON_INTERVAL_SCALE = 2L
    private const val CONSERVE_BEACON_INTERVAL_SCALE = 4L
    private const val CONSTRAINED_BASE_WORLD_LABELS = 24
    private const val CONSTRAINED_BASE_SCRIPT_ERROR_BADGES = 12
    private const val CONSTRAINED_BASE_WORLD_LABEL_DISTANCE_METERS = 32f
    private const val CONSTRAINED_WORLD_LABEL_INTERVAL_SCALE = 2L
    private const val BALANCED_WORLD_LABEL_INTERVAL_SCALE = 2L
    private const val CONSERVE_WORLD_LABEL_INTERVAL_SCALE = 4L
    private const val BALANCED_WORLD_LABEL_CAP_SCALE = 0.75f
    private const val CONSERVE_WORLD_LABEL_CAP_SCALE = 0.5f
    private const val CONSTRAINED_WORLD_LABEL_THRESHOLD_SCALE = 1.5f
    private const val BALANCED_WORLD_LABEL_THRESHOLD_SCALE = 2.0f
    private const val CONSERVE_WORLD_LABEL_THRESHOLD_SCALE = 3.0f

    fun resolve(
        preset: GraphicsPreset,
        deviceTier: DeviceTier,
        drawDistanceMeters: Float,
        governorBudget: AdaptiveFrameGovernor.BudgetSnapshot,
        batterySaverEnabled: Boolean = false,
        thermalPressure: ThermalPressure = ThermalPressure.NONE,
        lightFarClipMeters: Float = DEFAULT_LIGHT_FAR_CLIP_METERS,
        baseWeatherShelterCheckIntervalNs: Long = DEFAULT_WEATHER_SHELTER_CHECK_INTERVAL_NS,
        baseCategoryBeaconRefreshIntervalNs: Long = DEFAULT_CATEGORY_BEACON_REFRESH_INTERVAL_NS,
        effectsBudgetTier: EffectsBudgetTier? = null,
        userMaxLocalLights: Int = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
    ): ResolvedEffectsBudget {
        val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
        val tierPolicy = RenderTierPolicy.forTier(deviceTier)
        val applyTierCeiling = deviceTier == DeviceTier.CONSTRAINED

        val requestedFilamentLights = effectsBudgetTier?.maxFilamentLocalLights ?: preset.maxFilamentLocalLights
        val requestedGlesLights = effectsBudgetTier?.maxGlesLocalLights ?: preset.maxGlesLocalLights
        val requestedParticles = effectsBudgetTier?.maxParticles ?: preset.maxParticles
        val requestedWeatherDrops = effectsBudgetTier?.maxWeatherDrops ?: preset.maxWeatherDrops

        val baseFilamentLights = if (applyTierCeiling) {
            minOf(requestedFilamentLights, tierDefaults.maxFilamentLocalLights)
        } else {
            requestedFilamentLights
        }
        val baseGlesLights = if (applyTierCeiling) {
            minOf(requestedGlesLights, tierDefaults.maxGlesLocalLights)
        } else {
            requestedGlesLights
        }
        val baseParticles = if (applyTierCeiling) {
            minOf(requestedParticles, tierDefaults.maxParticles)
        } else {
            requestedParticles
        }
        val baseWeatherDrops = if (applyTierCeiling) {
            minOf(requestedWeatherDrops, tierDefaults.maxWeatherDrops)
        } else {
            requestedWeatherDrops
        }

        val hardThrottle = batterySaverEnabled || thermalPressure == ThermalPressure.THROTTLING
        val effectiveLocalLightScale = if (hardThrottle) {
            minOf(governorBudget.localLightScale, CONSERVE_LOCAL_LIGHT_SCALE)
        } else {
            governorBudget.localLightScale
        }.coerceIn(0f, 1f)

        val effectiveWeatherDropScale = if (hardThrottle) {
            0f
        } else {
            governorBudget.weatherDropScale
        }.coerceIn(0f, 1f)

        val effectiveGovernorParticles = if (hardThrottle) {
            minOf(governorBudget.maxParticles, CONSERVE_MAX_PARTICLES)
        } else {
            governorBudget.maxParticles
        }.coerceAtLeast(0)

        val effectiveParticleStepDivisor = if (hardThrottle) {
            maxOf(governorBudget.particleStepDivisor, CONSERVE_PARTICLE_STEP_DIVISOR)
        } else {
            governorBudget.particleStepDivisor
        }.coerceAtLeast(1)

        val effectiveShelterIntervalScale = if (hardThrottle) {
            maxOf(governorBudget.weatherShelterCheckIntervalScale, CONSERVE_WEATHER_SHELTER_INTERVAL_SCALE)
        } else {
            governorBudget.weatherShelterCheckIntervalScale
        }.coerceAtLeast(1f)

        val clampedUserMaxLocalLights = RenderSettingBounds.clampMaxLocalLights(userMaxLocalLights)
        val hardwareFilamentLocalLights = if (baseFilamentLights <= 0) {
            0
        } else {
            (baseFilamentLights * effectiveLocalLightScale)
                .roundToInt()
                .coerceIn(MIN_LOCAL_LIGHTS, LocalLightBudgeter.DEFAULT_FILAMENT_MAX_LOCAL_LIGHTS)
        }
        val hardwareGlesLocalLights = if (baseGlesLights <= 0) {
            0
        } else {
            (baseGlesLights * effectiveLocalLightScale)
                .roundToInt()
                .coerceIn(MIN_LOCAL_LIGHTS, LocalLightBudgeter.DEFAULT_GLES_MAX_LOCAL_LIGHTS)
        }
        val maxFilamentLocalLights = when {
            clampedUserMaxLocalLights == RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> 0
            clampedUserMaxLocalLights > 0 -> minOf(hardwareFilamentLocalLights, clampedUserMaxLocalLights)
            else -> hardwareFilamentLocalLights
        }
        val maxGlesLocalLights = when {
            clampedUserMaxLocalLights == RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> 0
            clampedUserMaxLocalLights > 0 -> minOf(hardwareGlesLocalLights, clampedUserMaxLocalLights)
            else -> hardwareGlesLocalLights
        }

        val clampedDrawDistance = WorldRenderOptimization.clampDrawDistance(drawDistanceMeters)
        val effectiveDrawDistance = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
            userDrawDistanceMeters = clampedDrawDistance,
            drawDistanceScale = governorBudget.drawDistanceScale,
            deviceTier = deviceTier,
        )
        val maxLightRangeMeters = effectiveDrawDistance
            .coerceAtMost(clampedDrawDistance)
            .coerceAtMost(lightFarClipMeters.coerceAtLeast(1f))

        val allowProjectorPrefetch = !hardThrottle && governorBudget.allowProjectorPrefetch

        val maxParticles = minOf(baseParticles, effectiveGovernorParticles).coerceAtLeast(0)

        val maxWeatherDrops = if (effectiveWeatherDropScale <= 0f || baseWeatherDrops <= 0) {
            0
        } else {
            (baseWeatherDrops * effectiveWeatherDropScale)
                .roundToInt()
                .coerceIn(1, WeatherRenderer.DROP_COUNT)
        }
        val allowWeather = !hardThrottle && maxWeatherDrops > 0
        val allowWeatherShelterQuery = allowWeather
        val weatherShelterCheckIntervalNs =
            (baseWeatherShelterCheckIntervalNs.coerceAtLeast(1L) * effectiveShelterIntervalScale).toLong()

        val effectiveFlexiStepDivisor = maxOf(
            governorBudget.flexiStepDivisor.coerceAtLeast(1),
            SharedFlexiblePrimPolicy.resolveStepDivisor(
                tier = governorBudget.tier,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = thermalPressure,
                deviceTier = deviceTier,
            ),
        )
        val baseFlexiDistanceMeters = if (applyTierCeiling) {
            CONSTRAINED_BASE_FLEXI_DISTANCE_METERS
        } else {
            SharedFlexiblePrimPolicy.MAX_FLEXI_DISTANCE_METERS
        }
        val flexiDistanceScale = when {
            hardThrottle || governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ->
                CONSERVE_FLEXI_DISTANCE_SCALE

            governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ->
                BALANCED_FLEXI_DISTANCE_SCALE

            else -> 1.0f
        }
        val maxFlexiDistanceMeters = (baseFlexiDistanceMeters * flexiDistanceScale)
            .coerceIn(MIN_FLEXI_DISTANCE_METERS, SharedFlexiblePrimPolicy.MAX_FLEXI_DISTANCE_METERS)
            .coerceAtMost(effectiveDrawDistance)
        val maxFlexiUpdatesPerFrame = if (applyTierCeiling) {
            when {
                hardThrottle -> CONSTRAINED_HARD_THROTTLE_MAX_FLEXI_UPDATES
                governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> CONSTRAINED_CONSERVE_MAX_FLEXI_UPDATES
                governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> CONSTRAINED_BALANCED_MAX_FLEXI_UPDATES
                else -> CONSTRAINED_FULL_MAX_FLEXI_UPDATES
            }
        } else {
            when {
                hardThrottle -> STANDARD_HARD_THROTTLE_MAX_FLEXI_UPDATES
                governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> STANDARD_CONSERVE_MAX_FLEXI_UPDATES
                governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> STANDARD_BALANCED_MAX_FLEXI_UPDATES
                else -> SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME
            }
        }

        val beaconScale = when {
            hardThrottle || governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ->
                CONSERVE_CATEGORY_BEACON_SCALE

            governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ->
                BALANCED_CATEGORY_BEACON_SCALE

            else -> 1.0f
        }
        val maxCategoryBeacons = (tierPolicy.maxCategoryBeacons * beaconScale)
            .roundToInt()
            .coerceIn(MIN_CATEGORY_BEACONS, tierPolicy.maxCategoryBeacons)

        val tierIntervalScale = if (applyTierCeiling) CONSTRAINED_BEACON_INTERVAL_SCALE else 1L
        val loadIntervalScale = when {
            hardThrottle || governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ->
                CONSERVE_BEACON_INTERVAL_SCALE

            governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ->
                BALANCED_BEACON_INTERVAL_SCALE

            else -> 1L
        }
        val categoryBeaconRefreshIntervalNs =
            baseCategoryBeaconRefreshIntervalNs.coerceAtLeast(1L) * tierIntervalScale * loadIntervalScale

        val baseWorldLabels = if (applyTierCeiling) {
            CONSTRAINED_BASE_WORLD_LABELS
        } else {
            WorldLabelProjector.MAX_VISIBLE_LABELS
        }
        val baseScriptErrorBadges = if (applyTierCeiling) {
            CONSTRAINED_BASE_SCRIPT_ERROR_BADGES
        } else {
            WorldLabelProjector.MAX_VISIBLE_SCRIPT_ERROR_BADGES
        }
        val baseWorldLabelDistanceMeters = if (applyTierCeiling) {
            CONSTRAINED_BASE_WORLD_LABEL_DISTANCE_METERS
        } else {
            WorldLabelProjector.MAX_DISTANCE_METERS
        }
        val worldLabelCapScale = when {
            hardThrottle || governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ->
                CONSERVE_WORLD_LABEL_CAP_SCALE

            governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ->
                BALANCED_WORLD_LABEL_CAP_SCALE

            else -> 1.0f
        }
        val worldLabelTierIntervalScale = if (applyTierCeiling) CONSTRAINED_WORLD_LABEL_INTERVAL_SCALE else 1L
        val worldLabelLoadIntervalScale = when {
            hardThrottle || governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ->
                CONSERVE_WORLD_LABEL_INTERVAL_SCALE

            governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ->
                BALANCED_WORLD_LABEL_INTERVAL_SCALE

            else -> 1L
        }
        val worldLabelUpdateIntervalNs =
            WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS * worldLabelTierIntervalScale * worldLabelLoadIntervalScale
        val maxVisibleWorldLabels = (baseWorldLabels * worldLabelCapScale)
            .roundToInt()
            .coerceIn(MIN_VISIBLE_WORLD_LABELS, WorldLabelProjector.MAX_VISIBLE_LABELS)
        val maxVisibleScriptErrorBadges = (baseScriptErrorBadges * worldLabelCapScale)
            .roundToInt()
            .coerceIn(MIN_VISIBLE_SCRIPT_ERROR_BADGES, WorldLabelProjector.MAX_VISIBLE_SCRIPT_ERROR_BADGES)
        val maxWorldLabelDistanceMeters = (baseWorldLabelDistanceMeters * worldLabelCapScale)
            .coerceIn(MIN_WORLD_LABEL_DISTANCE_METERS, WorldLabelProjector.MAX_DISTANCE_METERS)
            .coerceAtMost(effectiveDrawDistance)
        val worldLabelTierThresholdScale = if (applyTierCeiling) CONSTRAINED_WORLD_LABEL_THRESHOLD_SCALE else 1.0f
        val worldLabelLoadThresholdScale = when {
            hardThrottle || governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ->
                CONSERVE_WORLD_LABEL_THRESHOLD_SCALE

            governorBudget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED ->
                BALANCED_WORLD_LABEL_THRESHOLD_SCALE

            else -> 1.0f
        }
        val worldLabelPositionThresholdPx =
            WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX * worldLabelTierThresholdScale * worldLabelLoadThresholdScale

        val textureAnimStepDivisor = SharedTextureAnimPolicy.resolveWorldStepDivisor(
            tier = governorBudget.tier,
            batterySaverEnabled = batterySaverEnabled,
            thermalPressure = thermalPressure,
            deviceTier = deviceTier,
        )
        val hudTextureAnimStepDivisor = SharedTextureAnimPolicy.resolveHudStepDivisor(
            tier = governorBudget.tier,
            batterySaverEnabled = batterySaverEnabled,
            thermalPressure = thermalPressure,
            deviceTier = deviceTier,
        )
        val maxTextureAnimDistanceMeters = SharedTextureAnimPolicy.resolveMaxDistanceMeters(
            effectiveDrawDistanceMeters = effectiveDrawDistance,
            tier = governorBudget.tier,
            batterySaverEnabled = batterySaverEnabled,
            thermalPressure = thermalPressure,
            deviceTier = deviceTier,
        )

        return ResolvedEffectsBudget(
            maxFilamentLocalLights = maxFilamentLocalLights,
            maxGlesLocalLights = maxGlesLocalLights,
            maxLightRangeMeters = maxLightRangeMeters,
            allowProjectorPrefetch = allowProjectorPrefetch,
            maxParticles = maxParticles,
            particleStepDivisor = effectiveParticleStepDivisor,
            maxWeatherDrops = maxWeatherDrops,
            allowWeather = allowWeather,
            allowWeatherShelterQuery = allowWeatherShelterQuery,
            weatherShelterCheckIntervalNs = weatherShelterCheckIntervalNs,
            flexiStepDivisor = effectiveFlexiStepDivisor,
            maxFlexiDistanceMeters = maxFlexiDistanceMeters,
            maxFlexiUpdatesPerFrame = maxFlexiUpdatesPerFrame,
            maxCategoryBeacons = maxCategoryBeacons,
            categoryBeaconRefreshIntervalNs = categoryBeaconRefreshIntervalNs,
            worldLabelUpdateIntervalNs = worldLabelUpdateIntervalNs,
            maxVisibleWorldLabels = maxVisibleWorldLabels,
            maxVisibleScriptErrorBadges = maxVisibleScriptErrorBadges,
            maxWorldLabelDistanceMeters = maxWorldLabelDistanceMeters,
            worldLabelPositionThresholdPx = worldLabelPositionThresholdPx,
            textureAnimStepDivisor = textureAnimStepDivisor,
            hudTextureAnimStepDivisor = hudTextureAnimStepDivisor,
            maxTextureAnimDistanceMeters = maxTextureAnimDistanceMeters,
            maxFilamentStudioLocalLights = hardwareFilamentLocalLights,
            maxGlesStudioLocalLights = hardwareGlesLocalLights,
        )
    }
}
