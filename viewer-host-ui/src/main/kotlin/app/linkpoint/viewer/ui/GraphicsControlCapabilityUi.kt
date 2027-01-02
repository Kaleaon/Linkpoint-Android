package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.maxAllowedTextureDimension
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import app.linkpoint.viewer.world.shared.BudgetTier
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun rememberRenderBackendLabels(): RenderBackendLabels = RenderBackendLabels(
    sunMoonSummaryEs2 = stringResource(UiComponentsR.string.settings_graphics_backend_sun_moon_summary_es2),
    sunMoonSummaryGles = stringResource(UiComponentsR.string.settings_graphics_backend_sun_moon_summary_gles),
    sunMoonSummaryFilament = stringResource(UiComponentsR.string.settings_graphics_backend_sun_moon_summary_filament),
    projectorsSummaryEs2 = stringResource(UiComponentsR.string.settings_graphics_backend_sun_moon_summary_es2),
    projectorsSummaryGles = stringResource(UiComponentsR.string.settings_graphics_backend_projectors_summary_gles),
    projectorsSummaryFilament = stringResource(UiComponentsR.string.settings_graphics_backend_projectors_summary_filament),
    statusLine = stringResource(UiComponentsR.string.settings_graphics_backend_status_line),
    statusSuffixEs2 = stringResource(UiComponentsR.string.settings_graphics_backend_status_suffix_es2),
    statusSuffixGles = stringResource(UiComponentsR.string.settings_graphics_backend_status_suffix_gles),
    dynamicResolutionUnsupported = stringResource(UiComponentsR.string.settings_graphics_backend_dynamic_res_unsupported),
    dynamicSkyIblUnsupported = stringResource(UiComponentsR.string.settings_graphics_backend_dynamic_sky_ibl_unsupported),
    phototoolsNoticeEs2 = stringResource(UiComponentsR.string.settings_graphics_backend_phototools_notice_es2),
    phototoolsNoticeGles = stringResource(UiComponentsR.string.settings_graphics_backend_phototools_notice_gles),
    filamentOnlyBadge = stringResource(UiComponentsR.string.settings_graphics_badge_filament_only),
    gpuSkinningActiveSummaryFilament = stringResource(UiComponentsR.string.settings_graphics_backend_gpu_skinning_active_filament),
    gpuSkinningActiveSummaryGles = stringResource(UiComponentsR.string.settings_graphics_backend_gpu_skinning_active_gles),
    gpuSkinningUnsupportedEs2 = stringResource(UiComponentsR.string.settings_graphics_backend_gpu_skinning_unsupported_es2),
    gpuSkinningUnsupportedDriver = stringResource(UiComponentsR.string.settings_graphics_backend_gpu_skinning_unsupported_driver),
    gpuSkinningCpuFallbackBadge = stringResource(UiComponentsR.string.settings_graphics_badge_cpu_fallback),
)

fun resolveDetectedTierLabelRes(
    tier: DeviceTier,
    isLowRamDevice: Boolean,
): Int = when (tier) {
    DeviceTier.CONSTRAINED -> if (isLowRamDevice) {
        ViewerResourceBridge.stringResByName("settings_graphics_tier_low_ram", "Low-RAM")
    } else {
        ViewerResourceBridge.stringResByName("settings_graphics_tier_budget", "Budget")
    }

    DeviceTier.STANDARD -> ViewerResourceBridge.stringResByName("settings_graphics_tier_mid_range", "Mid-Range")

    DeviceTier.HIGH_END -> ViewerResourceBridge.stringResByName("settings_graphics_tier_high_end", "High-End")
}

@Composable
fun GraphicsCapabilityBadgeKey.localizedLabel(): String = when (this) {
    GraphicsCapabilityBadgeKey.ES_3_0_PLUS -> "ES 3.0+"

    GraphicsCapabilityBadgeKey.FILAMENT_ONLY -> stringResource(UiComponentsR.string.settings_graphics_badge_filament_only)

    GraphicsCapabilityBadgeKey.BATTERY_SAVER -> viewerStringResource("settings_graphics_badge_battery_saver", "Battery Saver")

    GraphicsCapabilityBadgeKey.OS_POWER_SAVER -> stringResource(UiComponentsR.string.settings_graphics_power_os_saver)

    GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY -> viewerStringResource(
        "settings_graphics_game_mode_badge",
        "Game Mode: %1\$s",
        viewerStringResource("settings_graphics_game_mode_battery", "Battery"),
    )

    GraphicsCapabilityBadgeKey.LOW_BATTERY -> stringResource(UiComponentsR.string.settings_graphics_badge_low_battery)

    GraphicsCapabilityBadgeKey.THERMAL_THROTTLING -> stringResource(UiComponentsR.string.settings_graphics_badge_thermal_limit)

    GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE -> stringResource(UiComponentsR.string.settings_graphics_badge_thermal_pre_throttle)

    GraphicsCapabilityBadgeKey.CONSTRAINED_TIER -> stringResource(UiComponentsR.string.settings_graphics_badge_constrained_tier)

    GraphicsCapabilityBadgeKey.HIGH_END_TIER -> stringResource(UiComponentsR.string.settings_graphics_badge_high_end_tier)

    GraphicsCapabilityBadgeKey.HARDWARE_LIMIT -> stringResource(UiComponentsR.string.settings_graphics_badge_hardware_limit)

    GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2 -> viewerStringResource("settings_graphics_badge_vulkan_below_1_2", "Vulkan < 1.2")

    GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED -> stringResource(UiComponentsR.string.settings_graphics_badge_governor_balanced)

    GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE -> stringResource(UiComponentsR.string.settings_graphics_badge_governor_conserve)
}

@StringRes
fun GovernorDegradationPriority.labelRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> UiComponentsR.string.settings_graphics_governor_priority_balanced
    GovernorDegradationPriority.PROTECT_AVATARS -> UiComponentsR.string.settings_graphics_governor_priority_protect_avatars
    GovernorDegradationPriority.PROTECT_WORLD -> UiComponentsR.string.settings_graphics_governor_priority_protect_world
}

@StringRes
fun GovernorDegradationPriority.summaryRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> UiComponentsR.string.settings_graphics_governor_priority_summary_balanced
    GovernorDegradationPriority.PROTECT_AVATARS -> UiComponentsR.string.settings_graphics_governor_priority_summary_protect_avatars
    GovernorDegradationPriority.PROTECT_WORLD -> UiComponentsR.string.settings_graphics_governor_priority_summary_protect_world
}

@Composable
fun BackendCapabilityBadge(
    label: String,
    modifier: Modifier = Modifier,
    mergeSemantics: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val surfaceModifier = if (mergeSemantics) {
        modifier.semantics(mergeDescendants = true) {}
    } else {
        modifier
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = cs.surfaceVariant,
        contentColor = cs.onSurfaceVariant,
        modifier = surfaceModifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = density.compactSpacing, vertical = 2.dp),
        )
    }
}

@StringRes
fun FrameRateCap.labelRes(): Int = when (this) {
    FrameRateCap.AUTO -> ViewerResourceBridge.stringResByName("frame_rate_cap_auto", "Auto")
    FrameRateCap.FPS_24 -> ViewerResourceBridge.stringResByName("frame_rate_cap_24", "24 FPS")
    FrameRateCap.FPS_30 -> ViewerResourceBridge.stringResByName("frame_rate_cap_30", "30 FPS")
    FrameRateCap.FPS_45 -> ViewerResourceBridge.stringResByName("frame_rate_cap_45", "45 FPS")
    FrameRateCap.FPS_60 -> ViewerResourceBridge.stringResByName("frame_rate_cap_60", "60 FPS")
}

/**
 * Resolved avatar quality state for settings UIs, combining [SharedAvatarQualityPolicy.resolve]
 * with the requested avatar LOD and effective world draw distance so controls can display
 * accurate governor badges, active readouts, and ceiling summaries without mutating preferences.
 */
data class AvatarQualityUiState(
    val resolution: AvatarQualityResolution,
    val requestedAvatarLodFactor: Float,
    val effectiveWorldDrawDistanceMeters: Float,
    val worldDrawDistanceScaledDown: Boolean,
)

@Composable
fun rememberActiveGovernorBudgetTier(host: ViewerHost): AdaptiveFrameGovernor.BudgetTier? {
    val initialTier = remember(host) {
        resolveActiveGovernorBudgetTier(host.latestWorldStats.value)
    }
    val tierFlow = remember(host) {
        host.latestWorldStats
            .map(::resolveActiveGovernorBudgetTier)
            .distinctUntilChanged()
    }
    val activeGovernorTier by tierFlow.collectAsStateWithLifecycle(initialValue = initialTier)
    return activeGovernorTier
}

/**
 * Unified Compose snapshot combining [GraphicsControlCapabilities], live [VSyncDecision],
 * [AdaptiveFrameGovernor.BudgetSnapshot], and [DisplayPowerTelemetry] so Quick-Prefs and
 * Graphics Settings compute runtime limits from one shared policy.
 */
data class GraphicsRuntimePolicyState(
    val capabilities: GraphicsControlCapabilities,
    val displayTelemetry: DisplayPowerTelemetry,
    val vsyncDecision: VSyncDecision,
    val governorBudget: AdaptiveFrameGovernor.BudgetSnapshot,
    val frameRateCapBadgeKey: GraphicsCapabilityBadgeKey?,
    val effectsBudget: EffectsBudgetControlState = capabilities.resolveEffectsBudgetControlState(
        requestedTier = EffectsBudgetTier.DEFAULT,
        localLightScale = governorBudget.localLightScale,
    ),
    val localLights: LocalLightsControlState = capabilities.resolveLocalLightsControlState(
        effectsBudgetTier = EffectsBudgetTier.DEFAULT,
        userMaxLocalLights = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
        localLightScale = governorBudget.localLightScale,
    ),
)

@Composable
fun rememberGraphicsControlCapabilities(host: ViewerHost): GraphicsControlCapabilities {
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val displayTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val activeGovernorTier = rememberActiveGovernorBudgetTier(host)
    val backendLabels = rememberRenderBackendLabels()
    val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaver,
        telemetry = displayTelemetry,
    )
    val thermalProtectionActive = displayTelemetry.powerState.isThermalProtectionActive
    val thermalPreThrottle = displayTelemetry.powerState.isThermalPreThrottle
    val osPowerSaveMode = displayTelemetry.powerState.osPowerSaveMode
    val gameModeBattery = displayTelemetry.powerState.isGameModeBattery
    val lowBatteryActive = displayTelemetry.powerState.isLowUnpluggedBattery
    val maxAllowedTextureDimension = host.maxAllowedTextureDimension
    val maxAllowedVramBudgetMb by host.maxAllowedVramBudgetMb.collectAsStateWithLifecycle()
    return remember(
        renderBackendStatus,
        deviceTier,
        effectiveBatterySaver,
        thermalProtectionActive,
        thermalPreThrottle,
        activeGovernorTier,
        osPowerSaveMode,
        gameModeBattery,
        lowBatteryActive,
        maxAllowedTextureDimension,
        maxAllowedVramBudgetMb,
        backendLabels,
    ) {
        resolveGraphicsControlCapabilities(
            status = renderBackendStatus,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            labels = backendLabels,
            thermalProtectionActive = thermalProtectionActive,
            thermalPreThrottle = thermalPreThrottle,
            governorBudgetTier = activeGovernorTier,
            osPowerSaveMode = osPowerSaveMode,
            gameModeBattery = gameModeBattery,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
            maxAllowedVramBudgetMb = maxAllowedVramBudgetMb,
            lowBatteryActive = lowBatteryActive,
        )
    }
}

@Composable
fun rememberActiveGovernorBudgetSnapshot(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
): AdaptiveFrameGovernor.BudgetSnapshot {
    val governorDegradationPriority by host.governorDegradationPriority.collectAsStateWithLifecycle()
    return remember(
        controlCap.governorBudgetTier,
        controlCap.tierPolicy.tier,
        governorDegradationPriority,
    ) {
        AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = controlCap.governorBudgetTier ?: AdaptiveFrameGovernor.BudgetTier.FULL,
            deviceTier = controlCap.tierPolicy.tier,
            degradationPriority = governorDegradationPriority,
        )
    }
}

@Composable
fun rememberAvatarQualityUiState(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
): AvatarQualityUiState {
    val worldLodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val avatarLodFactor by host.avatarLodFactor.collectAsStateWithLifecycle()
    val worldPbrMaterialsEnabled by host.pbrMaterialsEnabled.collectAsStateWithLifecycle()
    val avatarPbrMaterialsMode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val worldDrawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val avatarDrawDistanceMeters by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
    val maxAttachmentsPerAvatar by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaMaxAvatarDistanceMeters = remember(rlvaEnabled, rlvaRestrictions) {
        if (rlvaEnabled) host.session.rlva.maxAvatarVisibleDistanceMeters() else null
    }
    return remember(
        controlCap.tierPolicy,
        controlCap.batterySaverEnabled,
        controlCap.thermalProtectionActive,
        controlCap.pbrAutoDisabledForVulkan,
        budget,
        worldLodFactor,
        avatarLodFactor,
        worldPbrMaterialsEnabled,
        avatarPbrMaterialsMode,
        worldDrawDistanceMeters,
        avatarDrawDistanceMeters,
        rlvaMaxAvatarDistanceMeters,
        maxAttachmentsPerAvatar,
    ) {
        val effectiveWorldDrawDistance = controlCap.effectiveDrawDistanceMeters(
            rawDrawDistanceMeters = worldDrawDistanceMeters,
            drawDistanceScale = budget.drawDistanceScale,
        )
        val clampedUserAvatarLod = RenderSettingBounds.clampAvatarLodFactor(avatarLodFactor)
        val requestedAvatarLod = if (clampedUserAvatarLod <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
            RenderSettingBounds.clampLodFactor(worldLodFactor)
        } else {
            clampedUserAvatarLod
        }
        val resolution = SharedAvatarQualityPolicy.resolve(
            tierPolicy = controlCap.tierPolicy,
            budget = budget,
            worldLodFactor = worldLodFactor,
            userAvatarLodFactor = avatarLodFactor,
            worldPbrMaterialsEnabled = worldPbrMaterialsEnabled,
            userAvatarPbrMaterialsMode = avatarPbrMaterialsMode,
            worldDrawDistanceMeters = worldDrawDistanceMeters,
            userAvatarDrawDistanceMeters = avatarDrawDistanceMeters,
            rlvaMaxAvatarDistanceMeters = rlvaMaxAvatarDistanceMeters,
            userMaxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            batterySaverEnabled = controlCap.batterySaverEnabled,
            thermalProtectionActive = controlCap.thermalProtectionActive,
            pbrAutoDisabledForVulkan = controlCap.pbrAutoDisabledForVulkan,
        )
        AvatarQualityUiState(
            resolution = resolution,
            requestedAvatarLodFactor = requestedAvatarLod,
            effectiveWorldDrawDistanceMeters = effectiveWorldDrawDistance,
            worldDrawDistanceScaledDown = effectiveWorldDrawDistance < worldDrawDistanceMeters - 0.5f,
        )
    }
}

@Composable
fun rememberGraphicsRuntimePolicyState(host: ViewerHost): GraphicsRuntimePolicyState {
    val capabilities = rememberGraphicsControlCapabilities(host)
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val displayTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val governorDegradationPriority by host.governorDegradationPriority.collectAsStateWithLifecycle()
    val effectsBudgetTier by host.effectsBudgetTier.collectAsStateWithLifecycle()
    val maxLocalLights by host.maxLocalLights.collectAsStateWithLifecycle()
    val effectivePowerState = remember(displayTelemetry.powerState, batterySaver) {
        if (batterySaver && !displayTelemetry.powerState.appBatterySaver) {
            displayTelemetry.powerState.copy(appBatterySaver = true)
        } else {
            displayTelemetry.powerState
        }
    }
    val vsyncDecision = remember(
        vsyncMode,
        frameRateCap,
        displayTelemetry.refreshRateHz,
        effectivePowerState,
        deviceTier,
    ) {
        AdaptiveVSyncController().resolve(
            mode = vsyncMode,
            displayRefreshHz = displayTelemetry.refreshRateHz,
            power = effectivePowerState,
            userFrameRateCap = frameRateCap,
            deviceTier = deviceTier,
        )
    }
    val governorBudget = remember(
        capabilities.governorBudgetTier,
        deviceTier,
        governorDegradationPriority,
    ) {
        AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = capabilities.governorBudgetTier ?: BudgetTier.FULL,
            deviceTier = deviceTier,
            degradationPriority = governorDegradationPriority,
        )
    }
    val frameRateCapBadgeKey = remember(capabilities, frameRateCap) {
        capabilities.frameRateCapBadgeKey(frameRateCap)
    }
    val effectsBudget = remember(capabilities, effectsBudgetTier, governorBudget.localLightScale) {
        capabilities.resolveEffectsBudgetControlState(
            requestedTier = effectsBudgetTier,
            localLightScale = governorBudget.localLightScale,
        )
    }
    val localLights = remember(capabilities, effectsBudgetTier, maxLocalLights, governorBudget.localLightScale) {
        capabilities.resolveLocalLightsControlState(
            effectsBudgetTier = effectsBudgetTier,
            userMaxLocalLights = maxLocalLights,
            localLightScale = governorBudget.localLightScale,
        )
    }
    return remember(
        capabilities,
        displayTelemetry,
        vsyncDecision,
        governorBudget,
        frameRateCapBadgeKey,
        effectsBudget,
        localLights,
    ) {
        GraphicsRuntimePolicyState(
            capabilities = capabilities,
            displayTelemetry = displayTelemetry,
            vsyncDecision = vsyncDecision,
            governorBudget = governorBudget,
            frameRateCapBadgeKey = frameRateCapBadgeKey,
            effectsBudget = effectsBudget,
            localLights = localLights,
        )
    }
}

@Composable
fun textureResolutionSummaryText(
    summaryKey: TextureResolutionSummaryKey,
    maxAllowedDimension: Int,
): String = when (summaryKey) {
    TextureResolutionSummaryKey.CONSTRAINED_TIER -> stringResource(UiComponentsR.string.settings_graphics_max_texture_res_summary_constrained, maxAllowedDimension)
    TextureResolutionSummaryKey.HARDWARE_LIMIT -> stringResource(UiComponentsR.string.settings_graphics_max_texture_res_summary_hardware, maxAllowedDimension)
    TextureResolutionSummaryKey.UNRESTRICTED -> stringResource(UiComponentsR.string.settings_graphics_max_texture_res_summary)
}

@StringRes
fun effectsBudgetTierLabelRes(tier: EffectsBudgetTier): Int = when (tier) {
    EffectsBudgetTier.LOW -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_low", "Low")
    EffectsBudgetTier.MEDIUM -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_medium", "Med")
    EffectsBudgetTier.HIGH -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_high", "High")
    EffectsBudgetTier.ULTRA -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_ultra", "Ultra")
}

@Composable
fun effectsBudgetSummaryText(state: EffectsBudgetControlState): String {
    val tierLabel = stringResource(effectsBudgetTierLabelRes(state.effectiveTier))
    return when (state.summaryKey) {
        EffectsBudgetSummaryKey.BATTERY_SAVER -> pluralStringResource(
            UiComponentsR.plurals.settings_graphics_effects_budget_summary_battery_saver,
            state.effectiveMaxLocalLights,
            tierLabel,
            state.effectiveMaxLocalLights,
        )

        EffectsBudgetSummaryKey.THERMAL_THROTTLING -> pluralStringResource(
            UiComponentsR.plurals.settings_graphics_effects_budget_summary_thermal,
            state.effectiveMaxLocalLights,
            tierLabel,
            state.effectiveMaxLocalLights,
        )

        EffectsBudgetSummaryKey.CONSTRAINED_TIER -> pluralStringResource(
            UiComponentsR.plurals.settings_graphics_effects_budget_summary_constrained,
            state.effectiveMaxLocalLights,
            tierLabel,
            state.effectiveMaxLocalLights,
        )

        EffectsBudgetSummaryKey.GOVERNOR_CONSERVE -> pluralStringResource(
            UiComponentsR.plurals.settings_graphics_effects_budget_summary_governor_conserve,
            state.effectiveMaxLocalLights,
            tierLabel,
            state.effectiveMaxLocalLights,
        )

        EffectsBudgetSummaryKey.GOVERNOR_BALANCED -> pluralStringResource(
            UiComponentsR.plurals.settings_graphics_effects_budget_summary_governor_balanced,
            state.effectiveMaxLocalLights,
            tierLabel,
            state.effectiveMaxLocalLights,
        )

        EffectsBudgetSummaryKey.GLES_LIGHT_CAP -> pluralStringResource(
            UiComponentsR.plurals.settings_graphics_effects_budget_summary_gles,
            state.effectiveMaxLocalLights,
            tierLabel,
            state.effectiveMaxLocalLights,
        )

        EffectsBudgetSummaryKey.UNRESTRICTED -> viewerStringResource(
            "settings_graphics_effects_budget_summary",
            "Controls particle density, volumetric effects, and water ripples subject to device limits.",
        )
    }
}

@Composable
fun vramBudgetSummaryText(
    summaryKey: VramBudgetSummaryKey,
    maxAllowedVramMb: Int,
): String = when (summaryKey) {
    VramBudgetSummaryKey.CONSTRAINED_TIER -> stringResource(UiComponentsR.string.settings_graphics_vram_budget_summary_constrained, maxAllowedVramMb)

    VramBudgetSummaryKey.HARDWARE_LIMIT -> stringResource(UiComponentsR.string.settings_graphics_vram_budget_summary_hardware, maxAllowedVramMb)

    VramBudgetSummaryKey.UNRESTRICTED -> viewerStringResource(
        "settings_graphics_vram_budget_summary",
        "Caps decoded GPU texture memory with LRU eviction for smooth mobile performance",
    )
}

@Composable
fun batterySaverQuickPrefsSummaryText(summaryKey: BatterySaverSummaryKey): String? = when (summaryKey) {
    BatterySaverSummaryKey.OS_POWER_SAVER -> stringResource(UiComponentsR.string.settings_graphics_battery_saver_summary_os_saver)

    BatterySaverSummaryKey.GAME_MODE_BATTERY -> stringResource(UiComponentsR.string.settings_graphics_battery_saver_summary_game_mode)

    BatterySaverSummaryKey.APP_ENABLED,
    BatterySaverSummaryKey.OFF,
    -> null
}

@Composable
fun formatPowerTelemetryLabel(
    displayTelemetry: DisplayPowerTelemetry,
    thermalProtectionActive: Boolean,
): String {
    val hzDisplayLabel = stringResource(UiComponentsR.string.settings_graphics_power_hz_display, displayTelemetry.refreshRateHz.roundToInt())
    val chargingLabel = stringResource(UiComponentsR.string.settings_graphics_power_charging)
    val batteryPercentLabel = stringResource(UiComponentsR.string.settings_graphics_power_battery_percent, displayTelemetry.powerState.batteryPercent)
    val osPowerSaverLabel = stringResource(UiComponentsR.string.settings_graphics_power_os_saver)
    val thermalLimitLabel = stringResource(UiComponentsR.string.settings_graphics_power_thermal_limit)
    return buildString {
        append(hzDisplayLabel)
        append(" · ")
        append(if (displayTelemetry.powerState.isCharging) chargingLabel else batteryPercentLabel)
        if (displayTelemetry.powerState.osPowerSaveMode) append(" · ").append(osPowerSaverLabel)
        if (thermalProtectionActive) append(" · ").append(thermalLimitLabel)
    }
}

@Composable
fun formatVSyncBadgeLabel(decision: VSyncDecision): String {
    val vsyncBadgeKindLabel = stringResource(decision.statusBadgeKind.labelRes)
    val vsyncBadgeSuffixRes = decision.statusBadgeSuffix.labelRes
    return if (vsyncBadgeSuffixRes == null) {
        viewerStringResource(
            "settings_graphics_vsync_badge",
            "%1\$s %2\$dHz",
            vsyncBadgeKindLabel,
            decision.statusBadgeHz,
        )
    } else {
        viewerStringResource(
            "settings_graphics_vsync_badge_suffixed",
            "%1\$s %2\$dHz (%3\$s)",
            vsyncBadgeKindLabel,
            decision.statusBadgeHz,
            stringResource(vsyncBadgeSuffixRes),
        )
    }
}

@Composable
fun formatVSyncLiveTargetCompactText(
    decision: VSyncDecision,
    displayTelemetry: DisplayPowerTelemetry,
    thermalProtectionActive: Boolean,
): String = stringResource(
    UiComponentsR.string.settings_graphics_vsync_live_target_compact,
    formatVSyncBadgeLabel(decision),
    formatPowerTelemetryLabel(
        displayTelemetry = displayTelemetry,
        thermalProtectionActive = thermalProtectionActive,
    ),
)

@Composable
fun pbrMaterialsSummaryText(
    summaryKey: PbrMaterialsSummaryKey,
    vulkanVersionLabel: String,
): String = when (summaryKey) {
    PbrMaterialsSummaryKey.VULKAN_BELOW_1_2 -> stringResource(UiComponentsR.string.settings_graphics_pbr_materials_summary_vulkan_below_1_2, vulkanVersionLabel)
    PbrMaterialsSummaryKey.CONSTRAINED_TIER -> stringResource(UiComponentsR.string.settings_graphics_pbr_materials_summary_constrained)
    PbrMaterialsSummaryKey.ENABLED -> stringResource(UiComponentsR.string.settings_graphics_pbr_materials_summary_on)
    PbrMaterialsSummaryKey.DISABLED -> stringResource(UiComponentsR.string.settings_graphics_pbr_materials_summary_off)
}

@Composable
fun avatarPbrSummaryText(summaryKey: AvatarPbrSummaryKey): String = when (summaryKey) {
    AvatarPbrSummaryKey.VULKAN_BELOW_1_2 -> viewerStringResource(
        "settings_graphics_avatar_pbr_mode_summary_vulkan_below_1_2",
        "Auto-disabled on Vulkan drivers below 1.2 — avatar attachments use legacy Blinn-Phong materials.",
    )

    AvatarPbrSummaryKey.CONSTRAINED_TIER -> stringResource(UiComponentsR.string.settings_graphics_avatar_pbr_mode_summary_constrained)

    AvatarPbrSummaryKey.SAFETY_CEILING -> stringResource(UiComponentsR.string.settings_graphics_avatar_pbr_mode_summary_ceiling)

    AvatarPbrSummaryKey.AVAILABLE -> stringResource(UiComponentsR.string.settings_graphics_avatar_pbr_mode_summary)
}

@Composable
fun dynamicResolutionSummaryText(
    summaryKey: DynamicResolutionSummaryKey,
    backendCap: RenderBackendCapabilities,
    controlCap: GraphicsControlCapabilities,
): String? = when (summaryKey) {
    DynamicResolutionSummaryKey.UNSUPPORTED_ES2 -> backendCap.dynamicResolutionUnsupportedSummary
    DynamicResolutionSummaryKey.BATTERY_SAVER -> stringResource(UiComponentsR.string.settings_graphics_dynamic_res_summary_battery_saver)
    DynamicResolutionSummaryKey.THERMAL_THROTTLING -> stringResource(UiComponentsR.string.settings_graphics_dynamic_res_summary_thermal)
    DynamicResolutionSummaryKey.THERMAL_PRE_THROTTLE -> stringResource(UiComponentsR.string.settings_graphics_dynamic_res_summary_thermal_pre_throttle, controlCap.dynamicResolutionMaxScalePercent)
    DynamicResolutionSummaryKey.CONSTRAINED_TIER -> stringResource(UiComponentsR.string.settings_graphics_dynamic_res_summary_constrained, controlCap.dynamicResolutionMinScalePercent, controlCap.dynamicResolutionMaxScalePercent)
    DynamicResolutionSummaryKey.ENABLED -> stringResource(UiComponentsR.string.settings_graphics_dynamic_res_summary_on)
    DynamicResolutionSummaryKey.DISABLED -> stringResource(UiComponentsR.string.settings_graphics_dynamic_res_summary_off)
}

@Composable
fun anisotropySummaryText(summaryKey: AnisotropySummaryKey): String = when (summaryKey) {
    AnisotropySummaryKey.BATTERY_SAVER -> stringResource(UiComponentsR.string.settings_graphics_anisotropy_summary_battery_saver)

    AnisotropySummaryKey.THERMAL_THROTTLING -> stringResource(UiComponentsR.string.settings_graphics_anisotropy_summary_thermal)

    AnisotropySummaryKey.THERMAL_PRE_THROTTLE -> stringResource(UiComponentsR.string.settings_graphics_anisotropy_summary_thermal_pre_throttle)

    AnisotropySummaryKey.CONSTRAINED_TIER -> stringResource(UiComponentsR.string.settings_graphics_anisotropy_summary_constrained)

    AnisotropySummaryKey.GOVERNOR_CONSERVE -> stringResource(UiComponentsR.string.settings_graphics_anisotropy_summary_governor_conserve)

    AnisotropySummaryKey.AVAILABLE -> viewerStringResource(
        "settings_graphics_anisotropy_summary",
        "Sharpens textures viewed at oblique angles; higher levels cost more GPU bandwidth.",
    )
}

@StringRes
fun glowBloomSummaryRes(summaryKey: GlowBloomSummaryKey): Int = when (summaryKey) {
    GlowBloomSummaryKey.UNSUPPORTED_ES2 -> UiComponentsR.string.settings_graphics_glow_summary_es2

    GlowBloomSummaryKey.BATTERY_SAVER -> UiComponentsR.string.settings_graphics_glow_summary_battery_saver

    GlowBloomSummaryKey.THERMAL_THROTTLING,
    GlowBloomSummaryKey.THERMAL_PRE_THROTTLE,
    -> UiComponentsR.string.settings_graphics_glow_summary_thermal

    GlowBloomSummaryKey.CONSTRAINED_TIER -> UiComponentsR.string.settings_graphics_glow_summary_constrained

    GlowBloomSummaryKey.GOVERNOR_CONSERVE -> UiComponentsR.string.settings_graphics_glow_summary_governor_conserve

    GlowBloomSummaryKey.ENABLED -> UiComponentsR.string.settings_graphics_glow_summary_on

    GlowBloomSummaryKey.DISABLED -> UiComponentsR.string.settings_graphics_glow_summary_off
}

@StringRes
fun adaptiveExposureSummaryRes(summaryKey: AdaptiveExposureSummaryKey): Int = when (summaryKey) {
    AdaptiveExposureSummaryKey.UNSUPPORTED_ES2 -> UiComponentsR.string.settings_graphics_adaptive_exposure_summary_es2

    AdaptiveExposureSummaryKey.BATTERY_SAVER -> UiComponentsR.string.settings_graphics_adaptive_exposure_summary_battery_saver

    AdaptiveExposureSummaryKey.THERMAL_THROTTLING,
    AdaptiveExposureSummaryKey.THERMAL_PRE_THROTTLE,
    -> UiComponentsR.string.settings_graphics_adaptive_exposure_summary_thermal

    AdaptiveExposureSummaryKey.CONSTRAINED_TIER -> UiComponentsR.string.settings_graphics_adaptive_exposure_summary_constrained

    AdaptiveExposureSummaryKey.GOVERNOR_CONSERVE -> UiComponentsR.string.settings_graphics_adaptive_exposure_summary_governor_conserve

    AdaptiveExposureSummaryKey.ENABLED -> UiComponentsR.string.settings_graphics_adaptive_exposure_summary_on

    AdaptiveExposureSummaryKey.DISABLED -> UiComponentsR.string.settings_graphics_adaptive_exposure_summary_off
}

@StringRes
fun antiAliasingSummaryRes(summaryKey: AntiAliasingSummaryKey): Int = when (summaryKey) {
    AntiAliasingSummaryKey.GLES -> UiComponentsR.string.settings_graphics_aa_summary_gles
    AntiAliasingSummaryKey.GLES3_DEPTH_POSTFX_FALLBACK -> UiComponentsR.string.settings_graphics_aa_summary_gles3_depth_fallback
    AntiAliasingSummaryKey.BATTERY_SAVER -> UiComponentsR.string.settings_graphics_aa_summary_battery_saver
    AntiAliasingSummaryKey.THERMAL_THROTTLING -> UiComponentsR.string.settings_graphics_aa_summary_thermal
    AntiAliasingSummaryKey.CONSTRAINED_TIER -> UiComponentsR.string.settings_graphics_aa_summary_constrained
    AntiAliasingSummaryKey.GOVERNOR_CONSERVE -> UiComponentsR.string.settings_graphics_aa_summary_governor_conserve
    AntiAliasingSummaryKey.AVAILABLE -> UiComponentsR.string.settings_graphics_aa_summary
}

@StringRes
fun ssaoSummaryRes(summaryKey: SsaoSummaryKey): Int = when (summaryKey) {
    SsaoSummaryKey.UNSUPPORTED_ES2 -> UiComponentsR.string.settings_graphics_ssao_summary_gles
    SsaoSummaryKey.BATTERY_SAVER -> UiComponentsR.string.settings_graphics_ssao_summary_battery_saver
    SsaoSummaryKey.THERMAL_THROTTLING -> UiComponentsR.string.settings_graphics_ssao_summary_thermal
    SsaoSummaryKey.CONSTRAINED_TIER -> UiComponentsR.string.settings_graphics_ssao_summary_constrained
    SsaoSummaryKey.GOVERNOR_CONSERVE -> UiComponentsR.string.settings_graphics_ssao_summary_governor_conserve
    SsaoSummaryKey.AVAILABLE -> UiComponentsR.string.settings_graphics_ssao_summary
}

@StringRes
fun ssrSummaryRes(summaryKey: SsrSummaryKey): Int = when (summaryKey) {
    SsrSummaryKey.UNSUPPORTED_ES2 -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_gles", "Screen-space reflections require OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)")
    SsrSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_battery_saver", "Paused while Battery Saver is active to protect frame pacing")
    SsrSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_thermal", "Paused while thermal protection is active to keep device temperatures safe")
    SsrSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_constrained", "Disabled on constrained devices to keep GPU frame times within budget")
    SsrSummaryKey.GOVERNOR_CONSERVE -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_governor_conserve", "Paused while the frame governor is in Conserve mode to protect frame pacing")
    SsrSummaryKey.NEEDS_IBL -> UiComponentsR.string.settings_graphics_ssr_summary_needs_ibl
    SsrSummaryKey.ENABLED -> UiComponentsR.string.settings_graphics_ssr_summary_on
    SsrSummaryKey.DISABLED -> UiComponentsR.string.settings_graphics_ssr_summary_off
}

@StringRes
fun godRaysSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary_battery_saver", "Paused while Battery Saver is active to protect battery life")

    OptionalPostFxSummaryKey.THERMAL_THROTTLING,
    OptionalPostFxSummaryKey.THERMAL_PRE_THROTTLE,
    -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary_thermal", "Paused while thermal protection is active to reduce GPU heat")

    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary_constrained", "Disabled on constrained devices while optional post-FX are capped off")

    OptionalPostFxSummaryKey.GOVERNOR_CONSERVE -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary_governor_conserve", "Paused while the frame governor is in Conserve mode to protect frame pacing")

    OptionalPostFxSummaryKey.AVAILABLE -> UiComponentsR.string.settings_graphics_god_rays_summary
}

@StringRes
fun skyAuroraSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary_battery_saver", "Paused while Battery Saver is active to protect battery life")

    OptionalPostFxSummaryKey.THERMAL_THROTTLING,
    OptionalPostFxSummaryKey.THERMAL_PRE_THROTTLE,
    -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary_thermal", "Paused while thermal protection is active to reduce GPU heat")

    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary_constrained", "Disabled on constrained devices while optional post-FX are capped off")

    OptionalPostFxSummaryKey.GOVERNOR_CONSERVE -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary_governor_conserve", "Paused while the frame governor is in Conserve mode to protect frame pacing")

    OptionalPostFxSummaryKey.AVAILABLE -> UiComponentsR.string.settings_graphics_sky_aurora_summary
}

@StringRes
fun bloomStrengthSummaryRes(summaryKey: BloomStrengthSummaryKey): Int = when (summaryKey) {
    BloomStrengthSummaryKey.UNSUPPORTED_ES2 -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_es2", "Requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)")

    BloomStrengthSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_battery_saver", "Paused while Battery Saver is active")

    BloomStrengthSummaryKey.THERMAL_THROTTLING,
    BloomStrengthSummaryKey.THERMAL_PRE_THROTTLE,
    -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_thermal", "Paused while thermal protection is active")

    BloomStrengthSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_constrained", "Disabled on constrained devices while bloom is capped off")

    BloomStrengthSummaryKey.GOVERNOR_CONSERVE -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_governor_conserve", "Paused while the frame governor is in Conserve mode")

    BloomStrengthSummaryKey.ENABLED -> UiComponentsR.string.settings_graphics_bloom_strength_summary_on

    BloomStrengthSummaryKey.NEEDS_GLOW -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_needs_glow", "Enable Glow / Bloom above to apply bloom strength")
}
