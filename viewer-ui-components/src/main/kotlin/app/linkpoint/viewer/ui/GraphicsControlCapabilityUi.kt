package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import app.linkpoint.viewer.world.shared.BudgetTier
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

@Composable
fun rememberRenderBackendLabels(): RenderBackendLabels = RenderBackendLabels(
    sunMoonSummaryEs2 = viewerStringResource("settings_graphics_backend_sun_moon_summary_es2", "Requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)"),
    sunMoonSummaryGles = viewerStringResource("settings_graphics_backend_sun_moon_summary_gles", "Single-map PCF directional Sun/Moon shadows on OpenGL ES 3.0"),
    sunMoonSummaryFilament = viewerStringResource("settings_graphics_backend_sun_moon_summary_filament", "4-cascade PCF directional Sun/Moon shadow maps"),
    projectorsSummaryEs2 = viewerStringResource("settings_graphics_backend_sun_moon_summary_es2", "Requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)"),
    projectorsSummaryGles = viewerStringResource("settings_graphics_backend_projectors_summary_gles", "Single-map PCF directional + spot projector shadows on OpenGL ES 3.0"),
    projectorsSummaryFilament = viewerStringResource("settings_graphics_backend_projectors_summary_filament", "Directional CSM + contact shadows + spot projectors"),
    statusLine = viewerStringResource("settings_graphics_backend_status_line", "Detected GPU: %1\$s · Active: %2\$s · %3\$s"),
    statusSuffixEs2 = viewerStringResource("settings_graphics_backend_status_suffix_es2", "OpenGL ES 2.0 fallback (shadows off)"),
    statusSuffixGles = viewerStringResource("settings_graphics_backend_status_suffix_gles", "glTF 2.0 PBR active"),
    dynamicResolutionUnsupported = viewerStringResource("settings_graphics_backend_dynamic_res_unsupported", "Dynamic resolution scaling requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)"),
    dynamicSkyIblUnsupported = viewerStringResource("settings_graphics_backend_dynamic_sky_ibl_unsupported", "Dynamic sky image-based lighting (IBL) requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)"),
    phototoolsNoticeEs2 = viewerStringResource("settings_graphics_backend_phototools_notice_es2", "OpenGL ES 2.0 active · Dynamic resolution, spot projectors, Sky IBL, and post-FX require ES 3.0+; anti-aliasing requires Filament PBR"),
    phototoolsNoticeGles = viewerStringResource("settings_graphics_backend_phototools_notice_gles", "OpenGL ES active · Anti-aliasing requires Filament PBR"),
    filamentOnlyBadge = viewerStringResource("settings_graphics_badge_filament_only", "Filament only"),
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

    GraphicsCapabilityBadgeKey.FILAMENT_ONLY -> viewerStringResource("settings_graphics_badge_filament_only", "Filament only")

    GraphicsCapabilityBadgeKey.BATTERY_SAVER -> viewerStringResource("settings_graphics_badge_battery_saver", "Battery Saver")

    GraphicsCapabilityBadgeKey.OS_POWER_SAVER -> viewerStringResource("settings_graphics_power_os_saver", "OS Power Saver")

    GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY -> viewerStringResource(
        "settings_graphics_game_mode_badge",
        "Game Mode: %1\$s",
        viewerStringResource("settings_graphics_game_mode_battery", "Battery"),
    )

    GraphicsCapabilityBadgeKey.THERMAL_THROTTLING -> viewerStringResource("settings_graphics_badge_thermal_limit", "Thermal limit")

    GraphicsCapabilityBadgeKey.CONSTRAINED_TIER -> viewerStringResource("settings_graphics_badge_constrained_tier", "Constrained tier")

    GraphicsCapabilityBadgeKey.HIGH_END_TIER -> viewerStringResource("settings_graphics_badge_high_end_tier", "High-End tier")

    GraphicsCapabilityBadgeKey.HARDWARE_LIMIT -> viewerStringResource("settings_graphics_badge_hardware_limit", "Hardware limit")

    GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2 -> viewerStringResource("settings_graphics_badge_vulkan_below_1_2", "Vulkan < 1.2")

    GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED -> viewerStringResource("settings_graphics_badge_governor_balanced", "Governor: Balanced")

    GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE -> viewerStringResource("settings_graphics_badge_governor_conserve", "Governor: Conserve")
}

@StringRes
fun GovernorDegradationPriority.labelRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> ViewerResourceBridge.stringResByName("settings_graphics_governor_priority_balanced", "Balanced")
    GovernorDegradationPriority.PROTECT_AVATARS -> ViewerResourceBridge.stringResByName("settings_graphics_governor_priority_protect_avatars", "Protect avatars")
    GovernorDegradationPriority.PROTECT_WORLD -> ViewerResourceBridge.stringResByName("settings_graphics_governor_priority_protect_world", "Protect world")
}

@StringRes
fun GovernorDegradationPriority.summaryRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> ViewerResourceBridge.stringResByName("settings_graphics_governor_priority_summary_balanced", "Steps down world detail and avatar budgets together under frame-time load. Battery Saver and thermal limits always enforce safety caps.")
    GovernorDegradationPriority.PROTECT_AVATARS -> ViewerResourceBridge.stringResByName("settings_graphics_governor_priority_summary_protect_avatars", "Trims draw distance, world LOD, and background geometry first to keep nearby avatars sharp under load. Battery Saver and thermal limits still enforce safety caps.")
    GovernorDegradationPriority.PROTECT_WORLD -> ViewerResourceBridge.stringResByName("settings_graphics_governor_priority_summary_protect_world", "Preserves draw distance and world geometry longer by trimming avatar budgets first under load. Battery Saver and thermal limits still enforce safety caps.")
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
    val osPowerSaveMode = displayTelemetry.powerState.osPowerSaveMode
    val gameModeBattery = displayTelemetry.powerState.isGameModeBattery
    val maxAllowedTextureDimension = minOf(
        TextureFetcher.MAX_SUPPORTED_DIMENSION,
        TextureMemoryTier.fromDeviceTier(deviceTier).maxAllowedDimension,
        host.textureMemoryTier.maxAllowedDimension,
        host.textures.tierMaxDimension,
        host.textures.hardwareMaxDimension,
    )
    return remember(
        renderBackendStatus,
        deviceTier,
        effectiveBatterySaver,
        thermalProtectionActive,
        activeGovernorTier,
        osPowerSaveMode,
        gameModeBattery,
        maxAllowedTextureDimension,
        backendLabels,
    ) {
        resolveGraphicsControlCapabilities(
            status = renderBackendStatus,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            labels = backendLabels,
            thermalProtectionActive = thermalProtectionActive,
            governorBudgetTier = activeGovernorTier,
            osPowerSaveMode = osPowerSaveMode,
            gameModeBattery = gameModeBattery,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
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
        val effectiveWorldDrawDistance = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
            userDrawDistanceMeters = worldDrawDistanceMeters,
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
            worldDrawDistanceMeters = effectiveWorldDrawDistance,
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
    return remember(
        capabilities,
        displayTelemetry,
        vsyncDecision,
        governorBudget,
        frameRateCapBadgeKey,
    ) {
        GraphicsRuntimePolicyState(
            capabilities = capabilities,
            displayTelemetry = displayTelemetry,
            vsyncDecision = vsyncDecision,
            governorBudget = governorBudget,
            frameRateCapBadgeKey = frameRateCapBadgeKey,
        )
    }
}

@Composable
fun textureResolutionSummaryText(
    summaryKey: TextureResolutionSummaryKey,
    maxAllowedDimension: Int,
): String = when (summaryKey) {
    TextureResolutionSummaryKey.CONSTRAINED_TIER -> viewerStringResource(
        "settings_graphics_max_texture_res_summary_constrained",
        "Capped at %1\$dpx on constrained devices to keep texture memory safe. Saved preference is preserved.",
        maxAllowedDimension,
    )

    TextureResolutionSummaryKey.HARDWARE_LIMIT -> viewerStringResource(
        "settings_graphics_max_texture_res_summary_hardware",
        "Capped at %1\$dpx by GPU hardware limits. Saved preference is preserved.",
        maxAllowedDimension,
    )

    TextureResolutionSummaryKey.UNRESTRICTED -> viewerStringResource(
        "settings_graphics_max_texture_res_summary",
        "Caps decoded world and avatar texture size (clamped to GPU hardware limits) to balance sharpness and memory",
    )
}

@Composable
fun batterySaverQuickPrefsSummaryText(summaryKey: BatterySaverSummaryKey): String? = when (summaryKey) {
    BatterySaverSummaryKey.OS_POWER_SAVER -> viewerStringResource(
        "settings_graphics_battery_saver_summary_os_saver",
        "Managed by system power saver",
    )

    BatterySaverSummaryKey.GAME_MODE_BATTERY -> viewerStringResource(
        "settings_graphics_battery_saver_summary_game_mode",
        "Managed by Android Game Mode (Battery)",
    )

    BatterySaverSummaryKey.APP_ENABLED,
    BatterySaverSummaryKey.OFF,
    -> null
}

@Composable
fun formatPowerTelemetryLabel(
    displayTelemetry: DisplayPowerTelemetry,
    thermalProtectionActive: Boolean,
): String {
    val hzDisplayLabel = viewerStringResource(
        "settings_graphics_power_hz_display",
        "%1\$d Hz display",
        displayTelemetry.refreshRateHz.roundToInt(),
    )
    val chargingLabel = viewerStringResource("settings_graphics_power_charging", "Charging")
    val batteryPercentLabel = viewerStringResource(
        "settings_graphics_power_battery_percent",
        "%1\$d%% battery",
        displayTelemetry.powerState.batteryPercent,
    )
    val osPowerSaverLabel = viewerStringResource("settings_graphics_power_os_saver", "OS Power Saver")
    val thermalLimitLabel = viewerStringResource("settings_graphics_power_thermal_limit", "Thermal limit")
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
): String = viewerStringResource(
    "settings_graphics_vsync_live_target_compact",
    "Live target: %1\$s (%2\$s)",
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
    PbrMaterialsSummaryKey.VULKAN_BELOW_1_2 -> viewerStringResource(
        "settings_graphics_pbr_materials_summary_vulkan_below_1_2",
        "Auto-disabled on %1\$s (requires Vulkan 1.2+) — using standard non-PBR materials and terrain",
        vulkanVersionLabel,
    )

    PbrMaterialsSummaryKey.ENABLED -> viewerStringResource("settings_graphics_pbr_materials_summary_on", "Active — renders glTF 2.0 PBR materials and PBR terrain layers")

    PbrMaterialsSummaryKey.DISABLED -> viewerStringResource("settings_graphics_pbr_materials_summary_off", "Off — uses standard legacy diffuse materials and terrain")
}

@Composable
fun dynamicResolutionSummaryText(
    summaryKey: DynamicResolutionSummaryKey,
    backendCap: RenderBackendCapabilities,
    controlCap: GraphicsControlCapabilities,
): String? = when (summaryKey) {
    DynamicResolutionSummaryKey.UNSUPPORTED_ES2 -> backendCap.dynamicResolutionUnsupportedSummary

    DynamicResolutionSummaryKey.BATTERY_SAVER -> viewerStringResource("settings_graphics_dynamic_res_summary_battery_saver", "Managed by Battery Saver — 3D render scale capped at 50%–72% and 30 FPS")

    DynamicResolutionSummaryKey.THERMAL_THROTTLING -> viewerStringResource("settings_graphics_dynamic_res_summary_thermal", "Managed by thermal protection — 3D render scale reduced to keep device temperatures safe")

    DynamicResolutionSummaryKey.CONSTRAINED_TIER -> viewerStringResource(
        "settings_graphics_dynamic_res_summary_constrained",
        "Locked on (%1\$d%%–%2\$d%% render scale) on budget and low-RAM devices to keep framerates smooth",
        controlCap.dynamicResolutionMinScalePercent,
        controlCap.dynamicResolutionMaxScalePercent,
    )

    DynamicResolutionSummaryKey.ENABLED -> viewerStringResource("settings_graphics_dynamic_res_summary_on", "Automatically adjusts GPU render scale under heavy scenes to hold smooth FPS")

    DynamicResolutionSummaryKey.DISABLED -> viewerStringResource("settings_graphics_dynamic_res_summary_off", "Off — always renders at native viewport resolution")
}

@StringRes
fun glowBloomSummaryRes(summaryKey: GlowBloomSummaryKey): Int = when (summaryKey) {
    GlowBloomSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_glow_summary_battery_saver", "Paused while Battery Saver is active to protect battery life")
    GlowBloomSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_glow_summary_thermal", "Paused while thermal protection is active to reduce GPU heat")
    GlowBloomSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_glow_summary_constrained", "Disabled on constrained devices to keep GPU fill-rate within budget")
    GlowBloomSummaryKey.ENABLED -> ViewerResourceBridge.stringResByName("settings_graphics_glow_summary_on", "Glowing faces bloom — bright emissives soften into the scene")
    GlowBloomSummaryKey.DISABLED -> ViewerResourceBridge.stringResByName("settings_graphics_glow_summary_off", "Off — disables bloom post-processing pass")
}

@StringRes
fun adaptiveExposureSummaryRes(summaryKey: AdaptiveExposureSummaryKey): Int = when (summaryKey) {
    AdaptiveExposureSummaryKey.UNSUPPORTED_ES2 -> ViewerResourceBridge.stringResByName("settings_graphics_adaptive_exposure_summary_es2", "Requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)")
    AdaptiveExposureSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_adaptive_exposure_summary_battery_saver", "Paused while Battery Saver is active to protect battery life")
    AdaptiveExposureSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_adaptive_exposure_summary_thermal", "Paused while thermal protection is active to reduce GPU heat")
    AdaptiveExposureSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_adaptive_exposure_summary_constrained", "Disabled on constrained devices while optional post-FX are capped off")
    AdaptiveExposureSummaryKey.ENABLED -> ViewerResourceBridge.stringResByName("settings_graphics_adaptive_exposure_summary_on", "Smoothly adapts camera exposure between bright exteriors and shaded interiors")
    AdaptiveExposureSummaryKey.DISABLED -> ViewerResourceBridge.stringResByName("settings_graphics_adaptive_exposure_summary_off", "Off — keeps camera exposure fixed to the current environment")
}

@StringRes
fun antiAliasingSummaryRes(summaryKey: AntiAliasingSummaryKey): Int = when (summaryKey) {
    AntiAliasingSummaryKey.GLES -> ViewerResourceBridge.stringResByName("settings_graphics_aa_summary_gles", "Anti-aliasing modes require the Filament PBR engine")
    AntiAliasingSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_aa_summary_battery_saver", "TAA and MSAA paused while Battery Saver is active")
    AntiAliasingSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_aa_summary_thermal", "TAA and MSAA paused while thermal protection is active")
    AntiAliasingSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_aa_summary_constrained", "TAA and 4x MSAA are disabled on constrained devices; None and FXAA remain available")
    AntiAliasingSummaryKey.AVAILABLE -> ViewerResourceBridge.stringResByName("settings_graphics_aa_summary", "Smooths jagged edges using FXAA, temporal TAA, or 4x MSAA on Filament")
}

@StringRes
fun ssaoSummaryRes(summaryKey: SsaoSummaryKey): Int = when (summaryKey) {
    SsaoSummaryKey.UNSUPPORTED_ES2 -> ViewerResourceBridge.stringResByName("settings_graphics_ssao_summary_gles", "Screen-space ambient occlusion requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)")
    SsaoSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_ssao_summary_battery_saver", "Paused while Battery Saver is active to protect frame pacing")
    SsaoSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_ssao_summary_thermal", "Paused while thermal protection is active to keep device temperatures safe")
    SsaoSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_ssao_summary_constrained", "Disabled on constrained devices to keep GPU frame times within budget")
    SsaoSummaryKey.AVAILABLE -> ViewerResourceBridge.stringResByName("settings_graphics_ssao_summary", "Adds soft contact shading in corners and crevices (half-res on Low/Med, full-res on High)")
}

@StringRes
fun ssrSummaryRes(summaryKey: SsrSummaryKey): Int = when (summaryKey) {
    SsrSummaryKey.UNSUPPORTED_ES2 -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_gles", "Screen-space reflections require OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)")
    SsrSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_battery_saver", "Paused while Battery Saver is active to protect frame pacing")
    SsrSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_thermal", "Paused while thermal protection is active to keep device temperatures safe")
    SsrSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_constrained", "Disabled on constrained devices to keep GPU frame times within budget")
    SsrSummaryKey.NEEDS_IBL -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_needs_ibl", "Enable Atmospheric / Dynamic Sky Lighting above to activate SSR")
    SsrSummaryKey.ENABLED -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_on", "Active — reflects nearby surfaces over glossy PBR floors and water")
    SsrSummaryKey.DISABLED -> ViewerResourceBridge.stringResByName("settings_graphics_ssr_summary_off", "Off — uses sky IBL reflections only (faster on mobile GPUs)")
}

@StringRes
fun godRaysSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary_battery_saver", "Paused while Battery Saver is active to protect battery life")
    OptionalPostFxSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary_thermal", "Paused while thermal protection is active to reduce GPU heat")
    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary_constrained", "Disabled on constrained devices while optional post-FX are capped off")
    OptionalPostFxSummaryKey.AVAILABLE -> ViewerResourceBridge.stringResByName("settings_graphics_god_rays_summary", "Crepuscular radial light shafts around the sun and moon in OpenGL ES and Filament")
}

@StringRes
fun skyAuroraSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary_battery_saver", "Paused while Battery Saver is active to protect battery life")
    OptionalPostFxSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary_thermal", "Paused while thermal protection is active to reduce GPU heat")
    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary_constrained", "Disabled on constrained devices while optional post-FX are capped off")
    OptionalPostFxSummaryKey.AVAILABLE -> ViewerResourceBridge.stringResByName("settings_graphics_sky_aurora_summary", "Animated northern lights curtains across night and twilight skies")
}

@StringRes
fun bloomStrengthSummaryRes(summaryKey: BloomStrengthSummaryKey): Int = when (summaryKey) {
    BloomStrengthSummaryKey.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_battery_saver", "Paused while Battery Saver is active")
    BloomStrengthSummaryKey.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_thermal", "Paused while thermal protection is active")
    BloomStrengthSummaryKey.CONSTRAINED_TIER -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_constrained", "Disabled on constrained devices while bloom is capped off")
    BloomStrengthSummaryKey.ENABLED -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_on", "Adjusts bloom intensity across OpenGL ES & Filament")
    BloomStrengthSummaryKey.NEEDS_GLOW -> ViewerResourceBridge.stringResByName("settings_graphics_bloom_strength_summary_needs_glow", "Enable Glow / Bloom above to apply bloom strength")
}
