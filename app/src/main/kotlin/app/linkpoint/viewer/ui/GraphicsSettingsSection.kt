package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SavedGraphicsPresetCodec
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.VulkanAutoSelectionReason
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.xr.OpenXrSessionManager
import app.linkpoint.viewer.xr.XrRuntimeKind
import kotlin.math.roundToInt

private enum class GraphicsSettingsTab(val label: String, @param:StringRes val labelRes: Int) {
    GENERAL("General", labelRes = R.string.enum_graphics_settings_tab_general),
    MESH_AVATARS("Mesh & Avatars", labelRes = R.string.enum_graphics_settings_tab_mesh_avatars),
    LIGHTING("Lighting & Shadows", labelRes = R.string.enum_graphics_settings_tab_lighting),
    HARDWARE("Hardware & XR", labelRes = R.string.enum_graphics_settings_tab_hardware),
}

@Composable
internal fun rememberRenderBackendLabels(): RenderBackendLabels = RenderBackendLabels(
    sunMoonSummaryEs2 = stringResource(R.string.settings_graphics_backend_sun_moon_summary_es2),
    sunMoonSummaryGles = stringResource(R.string.settings_graphics_backend_sun_moon_summary_gles),
    sunMoonSummaryFilament = stringResource(R.string.settings_graphics_backend_sun_moon_summary_filament),
    projectorsSummaryEs2 = stringResource(R.string.settings_graphics_backend_sun_moon_summary_es2),
    projectorsSummaryGles = stringResource(R.string.settings_graphics_backend_projectors_summary_gles),
    projectorsSummaryFilament = stringResource(R.string.settings_graphics_backend_projectors_summary_filament),
    statusLine = stringResource(R.string.settings_graphics_backend_status_line),
    statusSuffixEs2 = stringResource(R.string.settings_graphics_backend_status_suffix_es2),
    statusSuffixGles = stringResource(R.string.settings_graphics_backend_status_suffix_gles),
    dynamicResolutionUnsupported = stringResource(R.string.settings_graphics_backend_dynamic_res_unsupported),
    dynamicSkyIblUnsupported = stringResource(R.string.settings_graphics_backend_dynamic_sky_ibl_unsupported),
    phototoolsNoticeEs2 = stringResource(R.string.settings_graphics_backend_phototools_notice_es2),
    phototoolsNoticeGles = stringResource(R.string.settings_graphics_backend_phototools_notice_gles),
    filamentOnlyBadge = stringResource(R.string.settings_graphics_badge_filament_only),
)

internal fun resolveDetectedTierLabelRes(
    tier: DeviceTier,
    isLowRamDevice: Boolean,
): Int = when (tier) {
    DeviceTier.CONSTRAINED -> if (isLowRamDevice) {
        R.string.settings_graphics_tier_low_ram
    } else {
        R.string.settings_graphics_tier_budget
    }

    DeviceTier.STANDARD -> R.string.settings_graphics_tier_mid_range

    DeviceTier.HIGH_END -> R.string.settings_graphics_tier_high_end
}

@Composable
internal fun GraphicsCapabilityBadgeKey.localizedLabel(): String = when (this) {
    GraphicsCapabilityBadgeKey.ES_3_0_PLUS -> "ES 3.0+"
    GraphicsCapabilityBadgeKey.FILAMENT_ONLY -> stringResource(R.string.settings_graphics_badge_filament_only)
    GraphicsCapabilityBadgeKey.BATTERY_SAVER -> stringResource(R.string.settings_graphics_badge_battery_saver)
    GraphicsCapabilityBadgeKey.THERMAL_THROTTLING -> stringResource(R.string.settings_graphics_badge_thermal_limit)
    GraphicsCapabilityBadgeKey.CONSTRAINED_TIER -> stringResource(R.string.settings_graphics_badge_constrained_tier)
    GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2 -> stringResource(R.string.settings_graphics_badge_vulkan_below_1_2)
    GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED -> stringResource(R.string.settings_graphics_badge_governor_balanced)
    GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE -> stringResource(R.string.settings_graphics_badge_governor_conserve)
}

@StringRes
private fun GovernorDegradationPriority.labelRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> R.string.settings_graphics_governor_priority_balanced
    GovernorDegradationPriority.PROTECT_AVATARS -> R.string.settings_graphics_governor_priority_protect_avatars
    GovernorDegradationPriority.PROTECT_WORLD -> R.string.settings_graphics_governor_priority_protect_world
}

@StringRes
private fun GovernorDegradationPriority.summaryRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> R.string.settings_graphics_governor_priority_summary_balanced
    GovernorDegradationPriority.PROTECT_AVATARS -> R.string.settings_graphics_governor_priority_summary_protect_avatars
    GovernorDegradationPriority.PROTECT_WORLD -> R.string.settings_graphics_governor_priority_summary_protect_world
}

@Composable
internal fun BackendCapabilityBadge(
    label: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = MaterialTheme.shapes.extraSmall,
        containerColor = cs.surfaceVariant,
        contentColor = cs.onSurfaceVariant,
        borderColor = cs.outlineVariant,
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * Second Life–style Preferences → Graphics panel with:
 * - 7-step **Quality and Speed** slider (`Low` → `Ultra`) + quick-jump tier chips
 * - User-saved named **Graphics Presets** (Save / Load / Delete / Reset to Mid)
 * - Categorized custom tuning (**General**, **Mesh & Avatars**, **Lighting & Shadows**, **Hardware & XR**)
 * Styled automatically for the active Layout Pack and Palette Preset Group.
 */
@Composable
private fun predictivePreloadStatsSuffix(totalMipsDecoded: Long, totalMipsUpgraded: Long): String = if (totalMipsDecoded > 0L || totalMipsUpgraded > 0L) {
    pluralStringResource(
        R.plurals.settings_graphics_predictive_preload_stats_suffix,
        totalMipsDecoded.toInt(),
        totalMipsDecoded,
        totalMipsUpgraded,
    )
} else {
    ""
}

@Composable
internal fun GraphicsSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    onOpenAvatarRenderSettings: () -> Unit = {},
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current

    val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val alwaysShowFriends by host.alwaysShowFriends.collectAsStateWithLifecycle()
    val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    val pbrMaterialsEnabled by host.pbrMaterialsEnabled.collectAsStateWithLifecycle()
    val bounceLightLevel by host.bounceLightLevel.collectAsStateWithLifecycle()
    val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val governorDegradationPriority by host.governorDegradationPriority.collectAsStateWithLifecycle()
    val latestWorldStats by host.latestWorldStats.collectAsStateWithLifecycle()
    val predictivePreloading by host.predictiveTexturePreloading.collectAsStateWithLifecycle()
    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    val renderEngineBackend by host.renderEngineBackend.collectAsStateWithLifecycle()
    val telemetryVerbosity by host.telemetryVerbosity.collectAsStateWithLifecycle()
    val filamentGraphicsApi by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val predictiveTelemetry by host.predictivePreloadTelemetry.collectAsStateWithLifecycle()
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    val maxTextureDimension by host.maxTextureDimension.collectAsStateWithLifecycle()
    val maxArc by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val maxNonImpostorAvatars by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
    val avatarPhysicsDetail by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
    val savedPresets by host.savedGraphicsPresets.collectAsStateWithLifecycle()
    val stereoPreview by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    val xrIpdMm by host.xrIpdMm.collectAsStateWithLifecycle()
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsStateWithLifecycle()
    val xrStatus = remember(ctx) { OpenXrSessionManager(ctx).status.value }
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val displayTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val previewVSyncDecision = remember(vsyncMode, frameRateCap, displayTelemetry, deviceTier) {
        AdaptiveVSyncController().resolve(
            mode = vsyncMode,
            displayRefreshHz = displayTelemetry.refreshRateHz,
            power = displayTelemetry.powerState,
            userFrameRateCap = frameRateCap,
            deviceTier = deviceTier,
        )
    }

    var selectedTab by rememberSaveable { mutableStateOf(GraphicsSettingsTab.GENERAL) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    val deviceHardwareProfile by host.deviceHardwareProfile.collectAsStateWithLifecycle()
    val backendLabels = rememberRenderBackendLabels()
    val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaver,
        telemetry = displayTelemetry,
    )
    val thermalProtectionActive = displayTelemetry.powerState.isThermalProtectionActive
    val activeGovernorTier = remember(latestWorldStats) {
        resolveActiveGovernorBudgetTier(latestWorldStats)
    }
    val controlCap = remember(
        renderBackendStatus,
        deviceTier,
        effectiveBatterySaver,
        thermalProtectionActive,
        activeGovernorTier,
        backendLabels,
    ) {
        resolveGraphicsControlCapabilities(
            status = renderBackendStatus,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            labels = backendLabels,
            thermalProtectionActive = thermalProtectionActive,
            governorBudgetTier = activeGovernorTier,
        )
    }
    val activeGovernorBudget = remember(
        controlCap.governorBudgetTier,
        deviceTier,
        governorDegradationPriority,
    ) {
        AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = controlCap.governorBudgetTier ?: AdaptiveFrameGovernor.BudgetTier.FULL,
            deviceTier = deviceTier,
            degradationPriority = governorDegradationPriority,
        )
    }
    val activeCrowdBudget = remember(
        controlCap.tierPolicy,
        activeGovernorBudget,
        maxNonImpostorAvatars,
    ) {
        SharedCrowdBudgetPolicy.resolve(
            tierPolicy = controlCap.tierPolicy,
            budget = activeGovernorBudget,
            userMaxNonImpostorAvatars = maxNonImpostorAvatars,
        )
    }
    val backendCap = controlCap.backend
    val recommendedPreset = remember(deviceTier) {
        GraphicsPreset.byKey(DeviceTierDefaults.forTier(deviceTier).recommendedGraphicsPresetKey)
    }
    val detectedTierLabel = stringResource(
        resolveDetectedTierLabelRes(
            tier = deviceTier,
            isLowRamDevice = deviceHardwareProfile.isLowRamDevice,
        ),
    )

    val snapshot = remember(
        drawDistanceMeters,
        maxDrawnObjects,
        lodFactor,
        dynamicResolution,
        shadowDetail,
        shadowScale,
        glowOn,
        bounceLightLevel,
        adaptiveExposure,
        skyIbl,
        gpuSkinning,
        vramBudgetMb,
        maxTextureDimension,
        maxArc,
        maxNonImpostorAvatars,
        avatarPhysicsDetail,
        antiAliasingMode,
        ssaoQuality,
        ssrEnabled,
        keepWorldInBackground,
        predictivePreloading,
        auroraSettings.godRaysEnabled,
        auroraSettings.skyAuroraEnabled,
        pbrMaterialsEnabled,
    ) {
        GraphicsQualitySnapshot(
            drawDistanceMeters = drawDistanceMeters,
            maxDrawnObjects = maxDrawnObjects,
            lodFactor = lodFactor,
            dynamicResolutionEnabled = dynamicResolution,
            shadowDetail = shadowDetail,
            shadowResolutionScale = shadowScale,
            glowOn = glowOn,
            bounceLightLevel = bounceLightLevel,
            adaptiveExposure = adaptiveExposure,
            dynamicSkyIbl = skyIbl,
            gpuSkinningEnabled = gpuSkinning,
            vramBudgetMb = vramBudgetMb,
            maxAvatarComplexity = maxArc,
            maxNonImpostorAvatars = maxNonImpostorAvatars,
            avatarPhysicsDetail = avatarPhysicsDetail,
            antiAliasingMode = antiAliasingMode,
            ssaoQuality = ssaoQuality,
            ssrEnabled = ssrEnabled,
            maxTextureDimension = maxTextureDimension,
            keepWorldSceneInBackground = keepWorldInBackground,
            predictiveTexturePreloading = predictivePreloading,
            auroraGodRaysEnabled = auroraSettings.godRaysEnabled,
            auroraSkyEnabled = auroraSettings.skyAuroraEnabled,
            pbrMaterialsEnabled = pbrMaterialsEnabled,
        )
    }

    val exactPreset = remember(snapshot) { WorldRenderOptimization.matchingPreset(snapshot) }
    val sliderLevel = remember(snapshot) { WorldRenderOptimization.nearestPresetLevel(snapshot) }
    val activeSavedPreset = remember(snapshot, savedPresets) {
        savedPresets.firstOrNull { it.snapshot.approxEquals(snapshot) }
    }
    val statusLabel = when {
        activeSavedPreset != null -> stringResource(R.string.settings_graphics_status_preset, activeSavedPreset.name)
        exactPreset != null -> stringResource(exactPreset.labelRes)
        else -> stringResource(R.string.settings_graphics_status_custom, stringResource(GraphicsPreset.byLevel(sliderLevel).labelRes))
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.GRAPHICS, presetGroup, cs, lp)
    val performHaptic = app.linkpoint.viewer.ui.components.rememberHapticPerformer()

    val batterySuffix = if (effectiveBatterySaver) stringResource(R.string.settings_graphics_battery_saver_suffix) else ""

    ThemedToolPanel(
        title = stringResource(R.string.settings_graphics_panel_title),
        subtitle = pluralStringResource(
            R.plurals.settings_graphics_panel_subtitle,
            maxDrawnObjects,
            statusLabel,
            drawDistanceMeters.roundToInt(),
            maxDrawnObjects,
            LocaleFormatters.formatDecimal(lodFactor, decimals = 2),
            batterySuffix,
        ),
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        headerActions = {
            ThemedIconButton(
                onClick = {
                    performHaptic(app.linkpoint.viewer.ui.components.HapticEffect.CONFIRM)
                    host.resetGraphicsToRecommended()
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("settings_graphics_reset"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Restart,
                    contentDescription = stringResource(
                        R.string.settings_graphics_settings_reset_graphics_to_recommended_cd,
                        stringResource(recommendedPreset.labelRes),
                    ),
                )
            }
        },
    ) {
        // ---- 0. Mobile Power Efficiency & Adaptive V-Sync ----
        ThemedSwitchRow(
            title = stringResource(R.string.settings_graphics_badge_battery_saver),
            summary = if (batterySaver) {
                stringResource(R.string.settings_graphics_battery_saver_summary_active)
            } else {
                stringResource(R.string.settings_graphics_battery_saver_summary_off)
            },
            checked = batterySaver,
            onCheckedChange = { host.setBatterySaverEnabled(it) },
            modifier = Modifier.testTag("settings_battery_saver_toggle"),
        )

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(stringResource(R.string.settings_graphics_section_vsync))
            ThemedSegmentedSelector(
                options = VSyncMode.entries.map { mode ->
                    ThemedSegmentedOption(
                        value = mode,
                        label = stringResource(mode.shortLabelRes),
                        testTag = "settings_vsync_${mode.key}",
                    )
                },
                selectedValue = vsyncMode,
                onSelect = { host.setVSyncMode(it) },
                role = Role.RadioButton,
                compact = true,
            )
            val hzDisplayLabel = stringResource(
                R.string.settings_graphics_power_hz_display,
                displayTelemetry.refreshRateHz.roundToInt(),
            )
            val chargingLabel = stringResource(R.string.settings_graphics_power_charging)
            val batteryPercentLabel = stringResource(
                R.string.settings_graphics_power_battery_percent,
                displayTelemetry.powerState.batteryPercent,
            )
            val osPowerSaverLabel = stringResource(R.string.settings_graphics_power_os_saver)
            val thermalLimitLabel = stringResource(R.string.settings_graphics_power_thermal_limit)
            val powerLabel = buildString {
                append(hzDisplayLabel)
                append(" · ")
                append(if (displayTelemetry.powerState.isCharging) chargingLabel else batteryPercentLabel)
                if (displayTelemetry.powerState.osPowerSaveMode) append(" · ").append(osPowerSaverLabel)
                if (displayTelemetry.powerState.thermalThrottling) append(" · ").append(thermalLimitLabel)
            }
            val gameModeLabelRes = when (displayTelemetry.powerState.gameMode) {
                AndroidGameMode.STANDARD -> R.string.settings_graphics_game_mode_standard
                AndroidGameMode.PERFORMANCE -> R.string.settings_graphics_game_mode_performance
                AndroidGameMode.BATTERY -> R.string.settings_graphics_game_mode_battery
                AndroidGameMode.CUSTOM -> R.string.settings_graphics_game_mode_custom
                AndroidGameMode.UNSUPPORTED -> null
            }
            if (gameModeLabelRes != null) {
                val gameModeName = stringResource(gameModeLabelRes)
                val badgeBg = when (displayTelemetry.powerState.gameMode) {
                    AndroidGameMode.PERFORMANCE -> cs.primaryContainer
                    AndroidGameMode.BATTERY -> cs.tertiaryContainer
                    else -> cs.secondaryContainer
                }
                val badgeFg = when (displayTelemetry.powerState.gameMode) {
                    AndroidGameMode.PERFORMANCE -> cs.onPrimaryContainer
                    AndroidGameMode.BATTERY -> cs.onTertiaryContainer
                    else -> cs.onSecondaryContainer
                }
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = badgeBg,
                    contentColor = badgeFg,
                    useDefaultBorder = false,
                    modifier = Modifier.testTag("settings_game_mode_badge"),
                ) {
                    Text(
                        text = stringResource(R.string.settings_graphics_game_mode_badge, gameModeName),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }
            val vsyncBadgeKindLabel = stringResource(previewVSyncDecision.statusBadgeKind.labelRes)
            val vsyncBadgeSuffixRes = previewVSyncDecision.statusBadgeSuffix.labelRes
            val vsyncBadgeLabel = if (vsyncBadgeSuffixRes == null) {
                stringResource(
                    R.string.settings_graphics_vsync_badge,
                    vsyncBadgeKindLabel,
                    previewVSyncDecision.statusBadgeHz,
                )
            } else {
                stringResource(
                    R.string.settings_graphics_vsync_badge_suffixed,
                    vsyncBadgeKindLabel,
                    previewVSyncDecision.statusBadgeHz,
                    stringResource(vsyncBadgeSuffixRes),
                )
            }
            Text(
                text = stringResource(R.string.settings_graphics_settings_live_target, stringResource(vsyncMode.summaryRes), vsyncBadgeLabel, powerLabel),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_vsync_live_summary"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(stringResource(R.string.frame_rate_cap_title))
            ThemedSegmentedSelector(
                options = FrameRateCap.entries.map { cap ->
                    ThemedSegmentedOption(
                        value = cap,
                        label = stringResource(cap.labelRes()),
                        testTag = "settings_frame_rate_cap_${cap.key}",
                    )
                },
                selectedValue = frameRateCap,
                onSelect = { host.setFrameRateCap(it) },
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = stringResource(R.string.frame_rate_cap_summary),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_frame_rate_cap_summary"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(stringResource(R.string.settings_graphics_governor_priority_title))
            ThemedSegmentedSelector(
                options = GovernorDegradationPriority.entries.map { priority ->
                    ThemedSegmentedOption(
                        value = priority,
                        label = stringResource(priority.labelRes()),
                        testTag = "settings_governor_priority_${priority.key}",
                    )
                },
                selectedValue = governorDegradationPriority,
                onSelect = { host.setGovernorDegradationPriority(it) },
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = stringResource(governorDegradationPriority.summaryRes()),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_governor_priority_summary"),
            )
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        // ---- 1. Second Life 7-step Quality & Speed Master Slider ----
        ThemedSectionTitle(stringResource(R.string.settings_graphics_section_quality_speed))
        Text(
            text = stringResource(
                R.string.settings_graphics_settings_detected_tier,
                detectedTierLabel,
                stringResource(recommendedPreset.labelRes),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_graphics_detected_tier"),
        )

        GraphicsQualityMasterSlider(
            exactPreset = exactPreset,
            sliderLevel = sliderLevel,
            onApplyPreset = host::applyGraphicsPreset,
        )

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (preset in GraphicsPreset.entries) {
                ThemedChip(
                    label = stringResource(preset.shortLabelRes),
                    selected = exactPreset == preset,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.applyGraphicsPreset(preset) },
                    modifier = Modifier.testTag("settings_graphics_preset_${preset.key}"),
                )
            }
        }

        // ---- 2. Saved Custom Graphics Presets (SL / Firestorm parity) ----
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(
                title = stringResource(
                    R.string.settings_graphics_section_saved_presets,
                    savedPresets.size,
                    SavedGraphicsPresetCodec.MAX_SAVED_PRESETS,
                ),
                modifier = Modifier.weight(1f),
            )
            ThemedChip(
                label = stringResource(R.string.settings_graphics_settings_save),
                icon = LinkpointIcons.World.BookmarkAdd,
                accent = cs.secondary,
                onClick = {
                    newPresetName = activeSavedPreset?.name ?: ""
                    showSavePresetDialog = true
                },
                modifier = Modifier.testTag("settings_graphics_save_preset"),
            )
        }

        if (savedPresets.isEmpty()) {
            Text(
                text = stringResource(R.string.settings_graphics_settings_save_custom_graphics_profiles_e),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        } else {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (preset in savedPresets) {
                    val isCurrent = activeSavedPreset?.name.equals(preset.name, ignoreCase = true)
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = SettingsThemeStyle.badgeShape(layout),
                        containerColor = if (isCurrent) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow,
                        borderColor = if (isCurrent) panelAccent else cs.outlineVariant,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 4.dp),
                        ) {
                            ThemedChip(
                                label = preset.name,
                                selected = isCurrent,
                                role = Role.RadioButton,
                                accent = panelAccent,
                                onClick = { host.applyGraphicsSnapshot(preset.snapshot) },
                                modifier = Modifier.testTag("settings_saved_preset_${preset.name.lowercase().replace(' ', '_')}"),
                            )
                            ThemedIconButton(
                                onClick = { host.deleteSavedGraphicsPreset(preset.name) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("settings_delete_preset_${preset.name.lowercase().replace(' ', '_')}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(R.string.settings_graphics_delete_preset_cd, preset.name),
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- 3. Categorized Custom Graphics Tuning Tabs ----
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSectionTitle(stringResource(R.string.settings_graphics_section_custom))

        ThemedSegmentedSelector(
            options = GraphicsSettingsTab.entries.map { tab ->
                ThemedSegmentedOption(
                    value = tab,
                    label = stringResource(tab.labelRes),
                    testTag = "settings_graphics_tab_${tab.name.lowercase()}",
                )
            },
            selectedValue = selectedTab,
            onSelect = { selectedTab = it },
            role = Role.Tab,
            compact = true,
        )

        Spacer(Modifier.height(2.dp))

        when (selectedTab) {
            GraphicsSettingsTab.GENERAL -> {
                val previewPreset = exactPreset ?: GraphicsPreset.byLevel(sliderLevel)
                TelemetryVerbositySettingsCard(
                    telemetryVerbosity = telemetryVerbosity,
                    drawDistanceMeters = drawDistanceMeters,
                    previewPreset = previewPreset,
                    frameRateCap = frameRateCap,
                    onSelectVerbosity = host::setTelemetryVerbosity,
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                ThemedSectionTitle(stringResource(R.string.settings_graphics_section_render_engine))
                Text(
                    text = stringResource(R.string.settings_graphics_settings_switch_between_filament_pbr_and),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    for (engine in RenderEngineBackend.entries) {
                        ThemedRadioRow(
                            title = stringResource(engine.displayNameRes),
                            summary = stringResource(engine.subtitleRes),
                            selected = renderEngineBackend == engine,
                            onClick = { host.setRenderEngineBackend(engine) },
                            modifier = Modifier.testTag("settings_render_engine_${engine.key}"),
                        )
                    }
                }
                if (renderEngineBackend == RenderEngineBackend.FILAMENT) {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                        ThemedSectionTitle(stringResource(R.string.filament_api_section_title))
                        ThemedSegmentedSelector(
                            options = FilamentGraphicsApi.entries.map { api ->
                                ThemedSegmentedOption(
                                    value = api,
                                    label = stringResource(api.displayNameRes),
                                    testTag = "settings_filament_api_${api.key}",
                                )
                            },
                            selectedValue = filamentGraphicsApi,
                            onSelect = { host.setFilamentGraphicsApi(it) },
                            role = Role.RadioButton,
                            compact = true,
                        )
                        Text(
                            text = stringResource(filamentGraphicsApi.subtitleRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("settings_filament_api_summary"),
                        )
                    }
                }
                RenderEngineStatusCard(
                    renderBackendStatus = renderBackendStatus,
                    onRetryRenderer = { host.retryFilamentOrVulkanRenderer() },
                    onDismissNotice = { host.dismissPersistedRenderFallbackNotice() },
                )
                val pbrBadgeLabel = controlCap.pbrMaterialsBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_pbr_materials_title),
                    summary = when (controlCap.pbrMaterialsSummaryKey(pbrMaterialsEnabled)) {
                        PbrMaterialsSummaryKey.VULKAN_BELOW_1_2 -> stringResource(
                            R.string.settings_graphics_pbr_materials_summary_vulkan_below_1_2,
                            renderBackendStatus.vulkanCapability.versionLabel,
                        )

                        PbrMaterialsSummaryKey.ENABLED -> stringResource(
                            R.string.settings_graphics_pbr_materials_summary_on,
                        )

                        PbrMaterialsSummaryKey.DISABLED -> stringResource(
                            R.string.settings_graphics_pbr_materials_summary_off,
                        )
                    },
                    checked = controlCap.effectivePbrMaterialsChecked(pbrMaterialsEnabled),
                    enabled = controlCap.pbrMaterialsControlEnabled,
                    onCheckedChange = { host.setPbrMaterialsEnabled(it) },
                    titleAccessory = pbrBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_pbr_materials_toggle"),
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                val effectiveDrawDistance = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
                    userDrawDistanceMeters = drawDistanceMeters,
                    drawDistanceScale = activeGovernorBudget.drawDistanceScale,
                )
                val drawDistanceScaledDown = effectiveDrawDistance < drawDistanceMeters - 0.5f
                val drawDistanceBadgeLabel = controlCap.sliderGovernorBadgeKey(drawDistanceScaledDown)?.localizedLabel()
                val drawDistanceEffectiveLabel = if (drawDistanceBadgeLabel != null) {
                    stringResource(
                        R.string.settings_graphics_slider_effective_value,
                        AccessibleControlsDefaults.formatSliderValue(drawDistanceMeters, SliderValueUnit.METERS),
                        AccessibleControlsDefaults.formatSliderValue(effectiveDrawDistance, SliderValueUnit.METERS),
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_draw_distance_label),
                    summary = stringResource(R.string.settings_graphics_draw_distance_summary),
                    value = drawDistanceMeters,
                    onValueChange = { host.setDrawDistanceMeters(it) },
                    valueRange = WorldRenderOptimization.MIN_DRAW_DISTANCE_METERS..WorldRenderOptimization.MAX_DRAW_DISTANCE_METERS,
                    unit = SliderValueUnit.METERS,
                    valueFormatter = drawDistanceEffectiveLabel?.let { label -> { label } },
                    titleAccessory = drawDistanceBadgeLabel?.let { badgeLabel ->
                        {
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("settings_draw_distance_governor_badge"),
                            )
                        }
                    },
                    sliderModifier = Modifier.testTag("settings_draw_distance_slider"),
                )
                val effectiveMaxObjects = WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
                    userMaxDrawnObjects = maxDrawnObjects,
                    drawnObjectsScale = activeGovernorBudget.drawnObjectsScale,
                )
                val maxObjectsScaledDown = effectiveMaxObjects < maxDrawnObjects
                val maxObjectsBadgeLabel = controlCap.sliderGovernorBadgeKey(maxObjectsScaledDown)?.localizedLabel()
                val maxObjectsEffectiveLabel = if (maxObjectsBadgeLabel != null) {
                    stringResource(
                        R.string.settings_graphics_slider_effective_value,
                        AccessibleControlsDefaults.formatSliderValue(maxDrawnObjects.toFloat(), SliderValueUnit.INTEGER),
                        AccessibleControlsDefaults.formatSliderValue(effectiveMaxObjects.toFloat(), SliderValueUnit.INTEGER),
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_max_objects_label),
                    summary = stringResource(R.string.settings_graphics_max_objects_summary),
                    value = maxDrawnObjects.toFloat(),
                    onValueChange = { host.setMaxDrawnObjects(it.roundToInt()) },
                    valueRange = WorldRenderOptimization.MIN_DRAWN_OBJECTS.toFloat()..WorldRenderOptimization.MAX_DRAWN_OBJECTS.toFloat(),
                    unit = SliderValueUnit.INTEGER,
                    valueFormatter = maxObjectsEffectiveLabel?.let { label -> { label } },
                    titleAccessory = maxObjectsBadgeLabel?.let { badgeLabel ->
                        {
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("settings_max_objects_governor_badge"),
                            )
                        }
                    },
                    sliderModifier = Modifier.testTag("settings_max_objects_slider"),
                )
                val dynamicResBadgeLabel = backendCap.dynamicResolutionBadge
                    ?: controlCap.dynamicResolutionBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_dynamic_res_scaling),
                    summary = dynamicResolutionSummaryText(
                        summaryKey = controlCap.dynamicResolutionSummaryKey(dynamicResolution),
                        backendCap = backendCap,
                        controlCap = controlCap,
                    ),
                    checked = controlCap.effectiveDynamicResolutionChecked(dynamicResolution),
                    enabled = backendCap.dynamicResolutionEnabled && controlCap.dynamicResolutionEnabled,
                    onCheckedChange = { host.setDynamicResolutionEnabled(it) },
                    titleAccessory = dynamicResBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_dynamic_res_toggle"),
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_predictive_preload),
                    summary = predictivePreloadSummaryText(
                        summaryKey = controlCap.predictivePreloadSummaryKey(predictivePreloading),
                        totalMipsDecoded = predictiveTelemetry.totalMipsDecoded,
                        totalMipsUpgraded = predictiveTelemetry.totalMipsUpgraded,
                    ),
                    checked = controlCap.effectivePredictivePreloadChecked(predictivePreloading),
                    enabled = controlCap.predictivePreloadEnabled,
                    onCheckedChange = { host.setPredictiveTexturePreloading(it) },
                    titleAccessory = controlCap.predictivePreloadBadgeKey?.localizedLabel()?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_predictive_preload_toggle"),
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_keep_world_bg),
                    summary = if (keepWorldInBackground) {
                        stringResource(R.string.settings_graphics_keep_world_bg_summary_active)
                    } else {
                        stringResource(R.string.settings_graphics_keep_world_bg_summary_off)
                    },
                    checked = keepWorldInBackground,
                    onCheckedChange = { host.setKeepWorldSceneInBackground(it) },
                    modifier = Modifier.testTag("settings_keep_world_background_toggle"),
                )
            }

            GraphicsSettingsTab.MESH_AVATARS -> {
                val effectiveLod = WorldRenderOptimization.resolveEffectiveLodFactor(
                    userLodFactor = lodFactor,
                    lodScaleMultiplier = activeGovernorBudget.lodScaleMultiplier,
                )
                val lodScaledDown = effectiveLod < lodFactor - 0.01f
                val lodBadgeLabel = controlCap.sliderGovernorBadgeKey(lodScaledDown)?.localizedLabel()
                val lodEffectiveLabel = if (lodBadgeLabel != null) {
                    stringResource(
                        R.string.settings_graphics_slider_effective_value,
                        AccessibleControlsDefaults.formatSliderValue(lodFactor, SliderValueUnit.MULTIPLIER),
                        AccessibleControlsDefaults.formatSliderValue(effectiveLod, SliderValueUnit.MULTIPLIER),
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_lod_factor_label),
                    summary = stringResource(R.string.settings_graphics_lod_factor_summary),
                    value = lodFactor,
                    onValueChange = { host.setLodFactor(it) },
                    valueRange = WorldRenderOptimization.MIN_LOD_FACTOR..WorldRenderOptimization.MAX_LOD_FACTOR,
                    unit = SliderValueUnit.MULTIPLIER,
                    valueFormatter = lodEffectiveLabel?.let { label -> { label } },
                    titleAccessory = lodBadgeLabel?.let { badgeLabel ->
                        {
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("settings_lod_factor_governor_badge"),
                            )
                        }
                    },
                    sliderModifier = Modifier.testTag("settings_lod_factor_slider"),
                )
                val effectiveMaxArc = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
                    userMaxAvatarComplexity = maxArc,
                    avatarComplexityScale = activeGovernorBudget.avatarComplexityScale,
                    deviceTier = deviceTier,
                )
                val maxArcScaledDown = (maxArc > 0 && effectiveMaxArc in 1 until maxArc) ||
                    (maxArc <= 0 && effectiveMaxArc > 0)
                val maxArcBadgeLabel = controlCap.sliderGovernorBadgeKey(maxArcScaledDown)?.localizedLabel()
                val maxArcEffectiveLabel = if (maxArcBadgeLabel != null) {
                    stringResource(
                        R.string.settings_graphics_slider_effective_value,
                        "$maxArc ARC",
                        "$effectiveMaxArc ARC",
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_max_arc_label),
                    summary = stringResource(R.string.settings_graphics_max_arc_summary),
                    value = maxArc.toFloat(),
                    onValueChange = { host.setMaxAvatarComplexity(it.toInt()) },
                    valueRange = 20_000f..350_000f,
                    unit = SliderValueUnit.INTEGER,
                    valueFormatter = { maxArcEffectiveLabel ?: "${it.roundToInt()} ARC" },
                    titleAccessory = maxArcBadgeLabel?.let { badgeLabel ->
                        {
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("settings_arc_governor_badge"),
                            )
                        }
                    },
                    sliderModifier = Modifier.testTag("settings_arc_slider"),
                )
                val effectiveMaxNonImpostors = activeCrowdBudget.maxNonImpostorAvatars
                val maxNonImpostorsCapped = effectiveMaxNonImpostors in 1 until RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS &&
                    (maxNonImpostorAvatars <= 0 || effectiveMaxNonImpostors < maxNonImpostorAvatars)
                val maxNonImpostorsBadgeLabel = controlCap.sliderGovernorBadgeKey(maxNonImpostorsCapped)?.localizedLabel()
                MaxNonImpostorAvatarsSliderCard(
                    maxNonImpostorAvatars = maxNonImpostorAvatars,
                    onMaxNonImpostorAvatarsChange = host::setMaxNonImpostorAvatars,
                    safetyCeilingActive = deviceTier == DeviceTier.CONSTRAINED ||
                        thermalProtectionActive ||
                        effectiveBatterySaver ||
                        maxNonImpostorsCapped,
                    sliderTestTag = "settings_max_non_impostor_avatars_slider",
                    effectiveMaxNonImpostorAvatars = effectiveMaxNonImpostors.takeIf { maxNonImpostorsCapped },
                    governorBadgeLabel = maxNonImpostorsBadgeLabel,
                    badgeTestTag = "settings_max_non_impostor_avatars_governor_badge",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_avatar_physics_label),
                    summary = when {
                        avatarPhysicsDetail <= 0f -> stringResource(R.string.settings_graphics_avatar_physics_summary_off)

                        thermalProtectionActive || effectiveBatterySaver ->
                            stringResource(R.string.settings_graphics_avatar_physics_summary_scaled)

                        else -> stringResource(R.string.settings_graphics_avatar_physics_summary)
                    },
                    value = avatarPhysicsDetail,
                    onValueChange = { host.setAvatarPhysicsDetail(it) },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    sliderModifier = Modifier.testTag("settings_avatar_physics_slider"),
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.avatar_render_settings_show_friends_only_title),
                    summary = stringResource(R.string.avatar_render_settings_show_friends_only_summary),
                    checked = renderFriendsOnly,
                    onCheckedChange = host::setRenderFriendsOnly,
                    modifier = Modifier.testTag("settings_show_friends_only_toggle"),
                )
                val friendsSummary = if (maxArc > 0) {
                    val arcLabel = "${(maxArc / 1_000f).roundToInt()}k"
                    stringResource(
                        R.string.avatar_render_settings_always_show_friends_summary,
                        arcLabel,
                    )
                } else {
                    stringResource(R.string.avatar_render_settings_always_show_friends_summary_unlimited)
                }
                ThemedSwitchRow(
                    title = stringResource(R.string.avatar_render_settings_always_show_friends_title),
                    summary = friendsSummary,
                    checked = alwaysShowFriends,
                    onCheckedChange = host::setAlwaysShowFriends,
                    modifier = Modifier.testTag("settings_always_show_friends_toggle"),
                )
                ThemedButton(
                    onClick = onOpenAvatarRenderSettings,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_avatar_render_settings_button"),
                ) {
                    Text(
                        if (avatarOverrides.isNotEmpty()) {
                            stringResource(
                                R.string.avatar_render_settings_open_button_with_count,
                                avatarOverrides.size,
                            )
                        } else {
                            stringResource(R.string.avatar_render_settings_open_button)
                        },
                    )
                }
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_hw_bone_skinning),
                    summary = if (gpuSkinning) {
                        stringResource(R.string.settings_graphics_hw_bone_skinning_summary_active)
                    } else {
                        stringResource(R.string.settings_graphics_hw_bone_skinning_summary_off)
                    },
                    checked = gpuSkinning,
                    onCheckedChange = { host.setGpuSkinningEnabled(it) },
                    modifier = Modifier.testTag("settings_gpu_skinning_toggle"),
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_progressive_avatar_title),
                    summary = stringResource(R.string.settings_graphics_progressive_avatar_summary),
                    checked = auroraSettings.progressiveAvatarStreaming,
                    onCheckedChange = host::setAuroraProgressiveAvatarStreaming,
                    modifier = Modifier.testTag("settings_progressive_avatar_toggle"),
                )
                AvatarLoadingSilhouetteSection(
                    selectedMode = auroraSettings.avatarLoadingSilhouetteMode,
                    onSelectMode = host::setAuroraAvatarLoadingSilhouetteMode,
                )
            }

            GraphicsSettingsTab.LIGHTING -> {
                val effectiveShadowDetail = controlCap.effectiveShadowDetail(shadowDetail)
                backendCap.statusLine?.let { statusText ->
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceVariant.copy(alpha = 0.55f),
                        contentColor = cs.primary,
                        borderColor = cs.outlineVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_lighting_gles_status"),
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        )
                    }
                }
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_atmospheric_sky),
                    summary = when {
                        !backendCap.dynamicSkyIblEnabled -> backendCap.dynamicSkyIblUnsupportedSummary
                        skyIbl -> stringResource(R.string.settings_graphics_atmospheric_sky_summary_active)
                        else -> stringResource(R.string.settings_graphics_atmospheric_sky_summary_off)
                    },
                    checked = if (backendCap.dynamicSkyIblEnabled) skyIbl else false,
                    enabled = backendCap.dynamicSkyIblEnabled,
                    onCheckedChange = { host.setDynamicSkyIbl(it) },
                    titleAccessory = backendCap.dynamicSkyIblBadge?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_sky_ibl_toggle"),
                )
                ShadowDetailSettingsBlock(
                    backendCap = backendCap,
                    controlCap = controlCap,
                    effectiveShadowDetail = effectiveShadowDetail,
                    shadowScale = shadowScale,
                    onSelectShadowDetail = { host.setShadowDetail(it) },
                    onShadowScaleChange = { host.setShadowResolutionScale(it) },
                )
                val glowBadgeLabel = controlCap.glowBloomBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_glow_bloom),
                    summary = stringResource(glowBloomSummaryRes(controlCap.glowBloomSummaryKey(glowOn))),
                    checked = controlCap.effectiveGlowBloomChecked(glowOn),
                    enabled = controlCap.glowBloomEnabled,
                    onCheckedChange = { host.setGlowOn(it) },
                    titleAccessory = glowBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_glow_toggle"),
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ThemedSectionTitle(stringResource(R.string.settings_graphics_aa_title))
                        controlCap.antiAliasingBadgeKey?.let { badgeKey ->
                            BackendCapabilityBadge(badgeKey.localizedLabel())
                        }
                    }
                    val effectiveAaMode = controlCap.effectiveAntiAliasingMode(antiAliasingMode)
                    ThemedSegmentedSelector(
                        options = AntiAliasingMode.entries.map { mode ->
                            ThemedSegmentedOption(
                                value = mode,
                                label = stringResource(mode.shortLabelRes),
                                enabled = controlCap.isAntiAliasingModeEnabled(mode),
                                testTag = "settings_aa_${mode.key}",
                            )
                        },
                        selectedValue = effectiveAaMode,
                        onSelect = { host.setAntiAliasingMode(it) },
                        role = Role.RadioButton,
                        compact = true,
                    )
                    Text(
                        text = stringResource(antiAliasingSummaryRes(controlCap.antiAliasingSummaryKey)),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ThemedSectionTitle(stringResource(R.string.settings_graphics_ssao_title))
                        controlCap.ssaoBadgeKey?.let { badgeKey ->
                            BackendCapabilityBadge(badgeKey.localizedLabel())
                        }
                    }
                    val effectiveSsao = controlCap.effectiveSsaoQuality(ssaoQuality)
                    ThemedSegmentedSelector(
                        options = SsaoQuality.entries.map { quality ->
                            ThemedSegmentedOption(
                                value = quality,
                                label = stringResource(quality.shortLabelRes),
                                enabled = controlCap.ssaoEnabled,
                                testTag = "settings_ssao_${quality.key}",
                            )
                        },
                        selectedValue = effectiveSsao,
                        onSelect = { host.setSsaoQuality(it) },
                        role = Role.RadioButton,
                        compact = true,
                    )
                    Text(
                        text = stringResource(ssaoSummaryRes(controlCap.ssaoSummaryKey)),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                val ssrBadgeLabel = controlCap.ssrBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_ssr_title),
                    summary = stringResource(ssrSummaryRes(controlCap.ssrSummaryKey(ssrEnabled, skyIbl))),
                    checked = controlCap.effectiveSsrChecked(ssrEnabled, skyIbl),
                    enabled = controlCap.isSsrEnabled(skyIbl),
                    onCheckedChange = { host.setSsrEnabled(it) },
                    titleAccessory = ssrBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_ssr_toggle"),
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                ThemedSectionTitle(stringResource(R.string.settings_graphics_section_aurora_shaders))
                val godRaysChecked = controlCap.effectiveGodRaysChecked(auroraSettings.godRaysEnabled)
                val godRaysBadgeLabel = controlCap.godRaysBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_god_rays),
                    summary = stringResource(godRaysSummaryRes(controlCap.godRaysSummaryKey)),
                    checked = godRaysChecked,
                    enabled = controlCap.godRaysEnabled,
                    onCheckedChange = host::setAuroraGodRaysEnabled,
                    titleAccessory = godRaysBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_god_rays_toggle"),
                )
                if (godRaysChecked) {
                    ThemedLabeledSlider(
                        label = stringResource(R.string.settings_graphics_god_rays_intensity_label),
                        value = auroraSettings.godRaysIntensity,
                        onValueChange = host::setAuroraGodRaysIntensity,
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        sliderModifier = Modifier.testTag("settings_god_rays_intensity"),
                    )
                }
                val skyAuroraChecked = controlCap.effectiveSkyAuroraChecked(auroraSettings.skyAuroraEnabled)
                val skyAuroraBadgeLabel = controlCap.skyAuroraBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_sky_aurora),
                    summary = stringResource(skyAuroraSummaryRes(controlCap.skyAuroraSummaryKey)),
                    checked = skyAuroraChecked,
                    enabled = controlCap.skyAuroraEnabled,
                    onCheckedChange = host.auroraWeather::setAuroraSkyEnabled,
                    titleAccessory = skyAuroraBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_sky_aurora_toggle"),
                )
                if (skyAuroraChecked) {
                    ThemedLabeledSlider(
                        label = stringResource(R.string.settings_graphics_sky_aurora_intensity_label),
                        value = auroraSettings.skyAuroraIntensity,
                        onValueChange = host.auroraWeather::setAuroraSkyIntensity,
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        sliderModifier = Modifier.testTag("settings_sky_aurora_intensity"),
                    )
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_fog_density_label),
                    summary = stringResource(R.string.settings_graphics_fog_density_summary),
                    value = auroraSettings.fogDensityMultiplier,
                    onValueChange = host::setAuroraFogDensityMultiplier,
                    valueRange = 0f..2f,
                    unit = SliderValueUnit.MULTIPLIER,
                    sliderModifier = Modifier.testTag("settings_fog_density_slider"),
                )
                val bloomStrengthBadgeLabel = controlCap.bloomStrengthBadgeKey?.localizedLabel()
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_bloom_strength_label),
                    summary = stringResource(bloomStrengthSummaryRes(controlCap.bloomStrengthSummaryKey(glowOn))),
                    value = auroraSettings.bloomStrength,
                    onValueChange = host::setAuroraBloomStrength,
                    valueRange = 0f..1.5f,
                    enabled = controlCap.isBloomStrengthEnabled(glowOn),
                    unit = SliderValueUnit.MULTIPLIER,
                    sliderModifier = Modifier.testTag("settings_bloom_strength_slider"),
                    titleAccessory = bloomStrengthBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                )
            }

            GraphicsSettingsTab.HARDWARE -> {
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_vram_budget_label),
                    summary = stringResource(R.string.settings_graphics_vram_budget_summary),
                    value = vramBudgetMb.toFloat(),
                    onValueChange = { host.setVramBudgetMb(it.toInt()) },
                    valueRange = 64f..1024f,
                    unit = SliderValueUnit.MEGABYTES,
                    sliderModifier = Modifier.testTag("settings_vram_slider"),
                )
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    ThemedSectionTitle(stringResource(R.string.settings_graphics_max_texture_res_title))
                    ThemedSegmentedSelector(
                        options = WorldRenderOptimization.TEXTURE_RESOLUTION_TIERS.map { dim ->
                            ThemedSegmentedOption(
                                value = dim,
                                label = "${dim}px",
                                testTag = "settings_max_texture_dim_$dim",
                            )
                        },
                        selectedValue = maxTextureDimension,
                        onSelect = { host.setMaxTextureDimension(it) },
                        role = Role.RadioButton,
                        compact = true,
                    )
                    Text(
                        text = stringResource(R.string.settings_graphics_max_texture_res_summary),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                val xrRuntimeLabel = if (xrStatus.runtimeKind == XrRuntimeKind.OPENXR_PACKAGE) {
                    stringResource(
                        xrStatus.runtimeKind.labelRes,
                        xrStatus.runtimePackage ?: xrStatus.runtimeName,
                    )
                } else {
                    stringResource(xrStatus.runtimeKind.labelRes)
                }
                val effectiveStereoPreview = controlCap.effectiveStereoPreviewChecked(stereoPreview)
                val stereoBadgeLabel = controlCap.stereoPreviewBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_graphics_openxr_stereo),
                    summary = stereoPreviewSummaryText(
                        summaryKey = controlCap.stereoPreviewSummaryKey(stereoPreview),
                        xrRuntimeLabel = xrRuntimeLabel,
                        xrIpdMm = xrIpdMm,
                    ),
                    checked = effectiveStereoPreview,
                    enabled = controlCap.stereoPreviewEnabled,
                    onCheckedChange = { host.setStereoPreviewEnabled(it) },
                    titleAccessory = stereoBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_stereo_toggle"),
                )
                if (effectiveStereoPreview) {
                    ThemedLabeledSlider(
                        label = stringResource(R.string.settings_graphics_ipd_label),
                        value = xrIpdMm,
                        onValueChange = { host.setXrIpdMm(it) },
                        valueRange = 55f..74f,
                        unit = SliderValueUnit.MILLIMETERS,
                        sliderModifier = Modifier.testTag("settings_xr_ipd_slider"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.settings_graphics_imu_head_tracking),
                        summary = if (xrStatus.hasRotationSensor) {
                            stringResource(R.string.settings_graphics_imu_head_tracking_summary_available)
                        } else {
                            stringResource(R.string.settings_graphics_imu_head_tracking_summary_unavailable)
                        },
                        checked = xrHeadTracking,
                        onCheckedChange = { host.setXrHeadTrackingEnabled(it) },
                        enabled = xrStatus.hasRotationSensor,
                        modifier = Modifier.testTag("settings_xr_headtrack_toggle"),
                    )
                }
            }
        }

        ThemedButton(
            onClick = { host.resetGraphicsToRecommended() },
            shape = SettingsThemeStyle.buttonShape(layout),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_graphics_reset_button"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(R.string.settings_graphics_settings_reset_graphics_to_recommended, stringResource(recommendedPreset.labelRes)))
        }
    }

    if (showSavePresetDialog) {
        val sanitized = SavedGraphicsPresetCodec.sanitizeName(newPresetName)
        ThemedDialog(
            title = stringResource(R.string.settings_graphics_settings_save_graphics_preset),
            onDismissRequest = { showSavePresetDialog = false },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        if (host.saveGraphicsPreset(sanitized)) {
                            showSavePresetDialog = false
                        }
                    },
                    enabled = sanitized.isNotEmpty(),
                    shape = SettingsThemeStyle.buttonShape(layout),
                    modifier = Modifier.testTag("settings_save_preset_confirm"),
                ) {
                    Text(stringResource(R.string.settings_graphics_settings_save))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showSavePresetDialog = false },
                    modifier = Modifier.testTag("settings_save_preset_cancel"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
                }
            },
        ) {
            Text(
                text = stringResource(R.string.settings_graphics_settings_store_your_current_draw_distance),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            ThemedTextField(
                value = newPresetName,
                onValueChange = { newPresetName = it.take(SavedGraphicsPresetCodec.MAX_PRESET_NAME_LENGTH) },
                label = { Text(stringResource(R.string.settings_graphics_settings_preset_name_e_g_clubbing)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_save_preset_input"),
            )
        }
    }
}

@Composable
private fun RenderEngineStatusCard(
    renderBackendStatus: RenderBackendStatus,
    onRetryRenderer: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val hasRendererExplanation = renderBackendStatus.fallbackOccurred ||
        renderBackendStatus.autoSelectionReason != null ||
        renderBackendStatus.isRequestedDifferentFromActive
    val fallbackColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = if (hasRendererExplanation) {
            fallbackColors.container
        } else {
            cs.surfaceVariant.copy(alpha = 0.55f)
        },
        contentColor = if (hasRendererExplanation) {
            fallbackColors.content
        } else {
            cs.onSurfaceVariant
        },
        borderColor = if (hasRendererExplanation) {
            cs.tertiary
        } else {
            cs.outlineVariant
        },
        modifier = Modifier
            .fillMaxWidth()
            .linkpointPoliteStatus(mergeDescendants = true)
            .testTag("settings_render_engine_status"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val activeBackendLabel = if (renderBackendStatus.activeBackend == RenderEngineBackend.FILAMENT) {
                renderBackendStatus.activeGraphicsApiLabel
            } else {
                stringResource(renderBackendStatus.activeBackend.displayNameRes)
            }
            val requestedBackendLabel = if (renderBackendStatus.requestedBackend == RenderEngineBackend.FILAMENT) {
                renderBackendStatus.requestedGraphicsApiLabel
            } else {
                stringResource(renderBackendStatus.requestedBackend.displayNameRes)
            }
            Text(
                text = stringResource(
                    R.string.render_engine_status_gpu,
                    renderBackendStatus.detectedGpuLabel,
                    activeBackendLabel,
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(
                    R.string.render_engine_status_requested_active,
                    requestedBackendLabel,
                    activeBackendLabel,
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("settings_render_engine_requested_active"),
            )
            val fallbackReason = renderBackendStatus.fallbackReason
            val autoSelectionReason = renderBackendStatus.autoSelectionReason
            val isVulkanAutoLatched = autoSelectionReason == VulkanAutoSelectionReason.RuntimeCrashLatched ||
                autoSelectionReason is VulkanAutoSelectionReason.InitFailureLatched
            val reasonText = when {
                isVulkanAutoLatched ->
                    autoSelectionReason.formatLocalized()

                renderBackendStatus.fallbackOccurred && fallbackReason != null ->
                    fallbackReason.formatLocalized()

                autoSelectionReason != null ->
                    autoSelectionReason.formatLocalized()

                else -> null
            }
            if (reasonText != null) {
                Text(
                    text = reasonText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("settings_render_engine_reason"),
                )
            }
            val canRetryRenderer = renderBackendStatus.crashRecoveryReverted ||
                isVulkanAutoLatched ||
                (renderBackendStatus.fallbackOccurred && renderBackendStatus.activeBackend == RenderEngineBackend.OPENGL_ES)
            val canDismissNotice = renderBackendStatus.crashRecoveryReverted ||
                (renderBackendStatus.fallbackOccurred && !renderBackendStatus.noticeDismissed)
            if (canRetryRenderer || canDismissNotice) {
                ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                    if (canRetryRenderer) {
                        val retryLabelRes = if (
                            isVulkanAutoLatched ||
                            (renderBackendStatus.crashRecoveryReverted && renderBackendStatus.requestedFilamentApi == FilamentGraphicsApi.VULKAN)
                        ) {
                            R.string.render_fallback_retry_vulkan
                        } else {
                            R.string.render_fallback_retry_filament
                        }
                        ThemedButton(
                            onClick = onRetryRenderer,
                            shape = SettingsThemeStyle.buttonShape(layout),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_render_engine_retry_button"),
                        ) {
                            Text(stringResource(retryLabelRes))
                        }
                    }
                    if (canDismissNotice) {
                        ThemedButton(
                            onClick = onDismissNotice,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_render_engine_dismiss_notice_button"),
                        ) {
                            Text(stringResource(R.string.render_fallback_dismiss_action))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun dynamicResolutionSummaryText(
    summaryKey: DynamicResolutionSummaryKey,
    backendCap: RenderBackendCapabilities,
    controlCap: GraphicsControlCapabilities,
): String? = when (summaryKey) {
    DynamicResolutionSummaryKey.UNSUPPORTED_ES2 -> backendCap.dynamicResolutionUnsupportedSummary

    DynamicResolutionSummaryKey.BATTERY_SAVER -> stringResource(R.string.settings_graphics_dynamic_res_summary_battery_saver)

    DynamicResolutionSummaryKey.THERMAL_THROTTLING -> stringResource(R.string.settings_graphics_dynamic_res_summary_thermal)

    DynamicResolutionSummaryKey.CONSTRAINED_TIER -> stringResource(
        R.string.settings_graphics_dynamic_res_summary_constrained,
        controlCap.dynamicResolutionMinScalePercent,
        controlCap.dynamicResolutionMaxScalePercent,
    )

    DynamicResolutionSummaryKey.ENABLED -> stringResource(R.string.settings_graphics_dynamic_res_summary_on)

    DynamicResolutionSummaryKey.DISABLED -> stringResource(R.string.settings_graphics_dynamic_res_summary_off)
}

@StringRes
private fun glowBloomSummaryRes(summaryKey: GlowBloomSummaryKey): Int = when (summaryKey) {
    GlowBloomSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_glow_summary_battery_saver
    GlowBloomSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_glow_summary_thermal
    GlowBloomSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_glow_summary_constrained
    GlowBloomSummaryKey.ENABLED -> R.string.settings_graphics_glow_summary_on
    GlowBloomSummaryKey.DISABLED -> R.string.settings_graphics_glow_summary_off
}

@StringRes
private fun antiAliasingSummaryRes(summaryKey: AntiAliasingSummaryKey): Int = when (summaryKey) {
    AntiAliasingSummaryKey.GLES -> R.string.settings_graphics_aa_summary_gles
    AntiAliasingSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_aa_summary_battery_saver
    AntiAliasingSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_aa_summary_thermal
    AntiAliasingSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_aa_summary_constrained
    AntiAliasingSummaryKey.AVAILABLE -> R.string.settings_graphics_aa_summary
}

@StringRes
private fun ssaoSummaryRes(summaryKey: SsaoSummaryKey): Int = when (summaryKey) {
    SsaoSummaryKey.UNSUPPORTED_ES2 -> R.string.settings_graphics_ssao_summary_gles
    SsaoSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_ssao_summary_battery_saver
    SsaoSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_ssao_summary_thermal
    SsaoSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_ssao_summary_constrained
    SsaoSummaryKey.AVAILABLE -> R.string.settings_graphics_ssao_summary
}

@StringRes
private fun ssrSummaryRes(summaryKey: SsrSummaryKey): Int = when (summaryKey) {
    SsrSummaryKey.UNSUPPORTED_ES2 -> R.string.settings_graphics_ssr_summary_gles
    SsrSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_ssr_summary_battery_saver
    SsrSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_ssr_summary_thermal
    SsrSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_ssr_summary_constrained
    SsrSummaryKey.NEEDS_IBL -> R.string.settings_graphics_ssr_summary_needs_ibl
    SsrSummaryKey.ENABLED -> R.string.settings_graphics_ssr_summary_on
    SsrSummaryKey.DISABLED -> R.string.settings_graphics_ssr_summary_off
}

@StringRes
private fun godRaysSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_god_rays_summary_battery_saver
    OptionalPostFxSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_god_rays_summary_thermal
    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_god_rays_summary_constrained
    OptionalPostFxSummaryKey.AVAILABLE -> R.string.settings_graphics_god_rays_summary
}

@StringRes
private fun skyAuroraSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_sky_aurora_summary_battery_saver
    OptionalPostFxSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_sky_aurora_summary_thermal
    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_sky_aurora_summary_constrained
    OptionalPostFxSummaryKey.AVAILABLE -> R.string.settings_graphics_sky_aurora_summary
}

@StringRes
private fun bloomStrengthSummaryRes(summaryKey: BloomStrengthSummaryKey): Int = when (summaryKey) {
    BloomStrengthSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_bloom_strength_summary_battery_saver
    BloomStrengthSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_bloom_strength_summary_thermal
    BloomStrengthSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_bloom_strength_summary_constrained
    BloomStrengthSummaryKey.ENABLED -> R.string.settings_graphics_bloom_strength_summary_on
    BloomStrengthSummaryKey.NEEDS_GLOW -> R.string.settings_graphics_bloom_strength_summary_needs_glow
}

@Composable
private fun predictivePreloadSummaryText(
    summaryKey: PredictivePreloadSummaryKey,
    totalMipsDecoded: Long,
    totalMipsUpgraded: Long,
): String = when (summaryKey) {
    PredictivePreloadSummaryKey.BATTERY_SAVER -> stringResource(
        R.string.settings_graphics_predictive_preload_summary_battery_saver,
    )

    PredictivePreloadSummaryKey.THERMAL_THROTTLING -> stringResource(
        R.string.settings_graphics_predictive_preload_summary_thermal,
    )

    PredictivePreloadSummaryKey.CONSTRAINED_TIER -> stringResource(
        R.string.settings_graphics_predictive_preload_summary_constrained,
    )

    PredictivePreloadSummaryKey.ENABLED -> {
        val statsSuffix = predictivePreloadStatsSuffix(totalMipsDecoded, totalMipsUpgraded)
        stringResource(R.string.settings_graphics_predictive_preload_summary_active, statsSuffix)
    }

    PredictivePreloadSummaryKey.DISABLED -> stringResource(
        R.string.settings_graphics_predictive_preload_summary_off,
    )
}

@Composable
private fun stereoPreviewSummaryText(
    summaryKey: StereoPreviewSummaryKey,
    xrRuntimeLabel: String,
    xrIpdMm: Float,
): String = when (summaryKey) {
    StereoPreviewSummaryKey.BATTERY_SAVER -> stringResource(
        R.string.settings_graphics_openxr_stereo_summary_battery_saver,
    )

    StereoPreviewSummaryKey.THERMAL_THROTTLING -> stringResource(
        R.string.settings_graphics_openxr_stereo_summary_thermal,
    )

    StereoPreviewSummaryKey.CONSTRAINED_TIER -> stringResource(
        R.string.settings_graphics_openxr_stereo_summary_constrained,
    )

    StereoPreviewSummaryKey.ENABLED -> stringResource(
        R.string.settings_graphics_openxr_stereo_summary_active,
        xrRuntimeLabel,
        LocaleFormatters.formatDecimal(xrIpdMm, decimals = 0),
    )

    StereoPreviewSummaryKey.DISABLED -> stringResource(
        R.string.settings_graphics_openxr_stereo_summary_off,
        xrRuntimeLabel,
    )
}

@Composable
private fun ShadowDetailSettingsBlock(
    backendCap: RenderBackendCapabilities,
    controlCap: GraphicsControlCapabilities,
    effectiveShadowDetail: Int,
    shadowScale: Float,
    onSelectShadowDetail: (Int) -> Unit,
    onShadowScaleChange: (Float) -> Unit,
) {
    val layout = LocalLinkpointLayout.current
    val sunMoonSummary = when (controlCap.sunMoonShadowSummaryKey) {
        SunMoonShadowSummaryKey.UNSUPPORTED_ES2,
        SunMoonShadowSummaryKey.AVAILABLE,
        -> backendCap.sunMoonSummary

        SunMoonShadowSummaryKey.BATTERY_SAVER -> stringResource(
            R.string.settings_graphics_shadow_sun_moon_summary_battery_saver,
        )

        SunMoonShadowSummaryKey.THERMAL_THROTTLING -> stringResource(
            R.string.settings_graphics_shadow_sun_moon_summary_thermal,
        )

        SunMoonShadowSummaryKey.CONSTRAINED_TIER -> stringResource(
            if (controlCap.sunMoonShadowEnabled) {
                R.string.settings_graphics_shadow_sun_moon_summary_constrained_filament
            } else {
                R.string.settings_graphics_shadow_sun_moon_summary_constrained
            },
        )
    }
    val projectorsSummary = when (controlCap.projectorsShadowSummaryKey) {
        ProjectorsShadowSummaryKey.UNSUPPORTED_ES2,
        ProjectorsShadowSummaryKey.AVAILABLE,
        -> backendCap.projectorsSummary

        ProjectorsShadowSummaryKey.BATTERY_SAVER -> stringResource(
            R.string.settings_graphics_shadow_projectors_summary_battery_saver,
        )

        ProjectorsShadowSummaryKey.THERMAL_THROTTLING -> stringResource(
            R.string.settings_graphics_shadow_projectors_summary_thermal,
        )

        ProjectorsShadowSummaryKey.CONSTRAINED_TIER -> stringResource(
            R.string.settings_graphics_shadow_projectors_summary_constrained,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
        Text(
            text = SettingsThemeStyle.formatTitle(
                stringResource(R.string.settings_graphics_shadows_title),
                layout,
            ),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val shadowOptions = listOf(
                Triple(
                    0,
                    stringResource(R.string.settings_graphics_shadow_option_none),
                    stringResource(R.string.settings_graphics_shadow_option_none_summary),
                ),
                Triple(1, stringResource(R.string.settings_graphics_shadow_option_sun_moon), sunMoonSummary),
                Triple(
                    2,
                    stringResource(R.string.settings_graphics_shadow_option_sun_moon_projectors),
                    projectorsSummary,
                ),
            )
            for ((v, label, note) in shadowOptions) {
                val optionEnabled = when (v) {
                    0 -> true
                    1 -> controlCap.sunMoonShadowEnabled
                    else -> controlCap.projectorsShadowEnabled
                }
                val badge = when (v) {
                    1 -> controlCap.sunMoonShadowBadgeKey?.localizedLabel()
                    2 -> controlCap.projectorsShadowBadgeKey?.localizedLabel()
                    else -> null
                }
                ThemedRadioRow(
                    title = label,
                    summary = note,
                    selected = effectiveShadowDetail == v,
                    enabled = optionEnabled,
                    onClick = { onSelectShadowDetail(v) },
                    titleAccessory = badge?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_shadow_detail_$v"),
                )
            }
        }
        if (effectiveShadowDetail >= 1 && controlCap.sunMoonShadowEnabled) {
            Spacer(Modifier.height(4.dp))
            ThemedLabeledSlider(
                label = stringResource(R.string.settings_graphics_shadow_scale_label),
                value = shadowScale,
                onValueChange = onShadowScaleChange,
                valueRange = 0.5f..1.5f,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("settings_shadow_scale_slider"),
            )
        }
    }
}

@Composable
private fun AvatarLoadingSilhouetteSection(
    selectedMode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode,
    onSelectMode: (app.linkpoint.core.env.AvatarLoadingSilhouetteMode) -> Unit,
) {
    val layout = LocalLinkpointLayout.current
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
        Text(
            text = SettingsThemeStyle.formatTitle(
                stringResource(R.string.settings_graphics_avatar_silhouette_title),
                layout,
            ),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedRadioRow(
                title = stringResource(R.string.settings_graphics_avatar_silhouette_fresnel_title),
                summary = stringResource(R.string.settings_graphics_avatar_silhouette_fresnel_summary),
                selected = selectedMode == app.linkpoint.core.env.AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                onClick = { onSelectMode(app.linkpoint.core.env.AvatarLoadingSilhouetteMode.FRESNEL_REVEAL) },
                modifier = Modifier.testTag(
                    "settings_avatar_silhouette_${app.linkpoint.core.env.AvatarLoadingSilhouetteMode.FRESNEL_REVEAL.prefKey}",
                ),
            )
            ThemedRadioRow(
                title = stringResource(R.string.settings_graphics_avatar_silhouette_simple_title),
                summary = stringResource(R.string.settings_graphics_avatar_silhouette_simple_summary),
                selected = selectedMode == app.linkpoint.core.env.AvatarLoadingSilhouetteMode.SIMPLE_SILHOUETTE,
                onClick = { onSelectMode(app.linkpoint.core.env.AvatarLoadingSilhouetteMode.SIMPLE_SILHOUETTE) },
                modifier = Modifier.testTag(
                    "settings_avatar_silhouette_${app.linkpoint.core.env.AvatarLoadingSilhouetteMode.SIMPLE_SILHOUETTE.prefKey}",
                ),
            )
            ThemedRadioRow(
                title = stringResource(R.string.settings_graphics_avatar_silhouette_off_title),
                summary = stringResource(R.string.settings_graphics_avatar_silhouette_off_summary),
                selected = selectedMode == app.linkpoint.core.env.AvatarLoadingSilhouetteMode.OFF,
                onClick = { onSelectMode(app.linkpoint.core.env.AvatarLoadingSilhouetteMode.OFF) },
                modifier = Modifier.testTag(
                    "settings_avatar_silhouette_${app.linkpoint.core.env.AvatarLoadingSilhouetteMode.OFF.prefKey}",
                ),
            )
        }
    }
}

@Composable
internal fun TelemetryVerbositySettingsCard(
    telemetryVerbosity: TelemetryVerbosity,
    drawDistanceMeters: Float,
    previewPreset: GraphicsPreset,
    frameRateCap: FrameRateCap,
    onSelectVerbosity: (TelemetryVerbosity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val roundedDistance = drawDistanceMeters.roundToInt()

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.panelShape,
        containerColor = cs.surfaceContainer,
        contentColor = cs.onSurface,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_telemetry_verbosity_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                ThemedSectionTitle(stringResource(R.string.settings_graphics_telemetry_verbosity_title))
                Text(
                    text = stringResource(R.string.settings_graphics_telemetry_verbosity_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedRadioRow(
                    title = stringResource(R.string.settings_graphics_telemetry_verbosity_simple_title),
                    summary = stringResource(R.string.settings_graphics_telemetry_verbosity_simple_summary),
                    selected = isSimple,
                    onClick = { onSelectVerbosity(TelemetryVerbosity.SIMPLE) },
                    modifier = Modifier.testTag("settings_telemetry_verbosity_simple"),
                )
                ThemedRadioRow(
                    title = stringResource(R.string.settings_graphics_telemetry_verbosity_advanced_title),
                    summary = stringResource(R.string.settings_graphics_telemetry_verbosity_advanced_summary),
                    selected = !isSimple,
                    onClick = { onSelectVerbosity(TelemetryVerbosity.ADVANCED) },
                    modifier = Modifier.testTag("settings_telemetry_verbosity_advanced"),
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_telemetry_verbosity_preview"),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(R.string.settings_graphics_telemetry_verbosity_preview_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )

                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.panelShape,
                    containerColor = cs.surfaceContainerLowest,
                    contentColor = cs.onSurface,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_graphics_telemetry_verbosity_preview_region),
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isSimple) {
                                stringResource(
                                    R.string.settings_graphics_telemetry_verbosity_preview_simple,
                                    roundedDistance,
                                )
                            } else {
                                stringResource(
                                    R.string.settings_graphics_telemetry_verbosity_preview_advanced,
                                    roundedDistance,
                                )
                            },
                            style = MaterialTheme.typography.bodySmall.withTelemetryTabularMono(),
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("settings_telemetry_verbosity_preview_line"),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    TelemetryPreviewTile(
                        label = stringResource(
                            if (isSimple) {
                                R.string.world_inline_gfx_draw_label_simple
                            } else {
                                R.string.world_inline_gfx_draw_label
                            },
                        ),
                        value = "$roundedDistance m",
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_telemetry_preview_tile_distance"),
                    )
                    TelemetryPreviewTile(
                        label = stringResource(
                            if (isSimple) {
                                R.string.world_inline_gfx_quality_label_simple
                            } else {
                                R.string.world_inline_gfx_quality_label
                            },
                        ),
                        value = stringResource(previewPreset.shortLabelRes),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_telemetry_preview_tile_quality"),
                    )
                    TelemetryPreviewTile(
                        label = stringResource(
                            if (isSimple) {
                                R.string.world_inline_gfx_fps_label_simple
                            } else {
                                R.string.world_inline_gfx_fps_label
                            },
                        ),
                        value = stringResource(frameRateCap.labelRes()),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_telemetry_preview_tile_fps"),
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryPreviewTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = cs.surfaceContainerLow,
        contentColor = cs.onSurface,
        borderColor = cs.outlineVariant,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.withTelemetryTabularMono(),
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GraphicsQualityMasterSlider(
    exactPreset: GraphicsPreset?,
    sliderLevel: Int,
    onApplyPreset: (GraphicsPreset) -> Unit,
) {
    val presetLabels = GraphicsPreset.entries.associateWith { stringResource(it.labelRes) }
    val customPresetPrefix = stringResource(R.string.settings_graphics_status_custom, "%1\$s")
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_graphics_perf_vs_quality_label),
        summary = exactPreset?.let { stringResource(it.summaryRes) }
            ?: stringResource(R.string.settings_graphics_perf_vs_quality_custom_summary),
        value = sliderLevel.toFloat(),
        onValueChange = { raw ->
            onApplyPreset(GraphicsPreset.byLevel(raw.roundToInt()))
        },
        valueRange = 0f..GraphicsPreset.entries.lastIndex.toFloat(),
        steps = GraphicsPreset.entries.size - 2,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v ->
            val p = GraphicsPreset.byLevel(v.roundToInt())
            val pLabel = presetLabels[p] ?: p.label
            if (exactPreset == null) customPresetPrefix.format(pLabel) else pLabel
        },
        sliderModifier = Modifier.testTag("settings_graphics_quality_slider"),
    )
}

@androidx.annotation.StringRes
internal fun FrameRateCap.labelRes(): Int = when (this) {
    FrameRateCap.AUTO -> R.string.frame_rate_cap_auto
    FrameRateCap.FPS_24 -> R.string.frame_rate_cap_24
    FrameRateCap.FPS_30 -> R.string.frame_rate_cap_30
    FrameRateCap.FPS_45 -> R.string.frame_rate_cap_45
    FrameRateCap.FPS_60 -> R.string.frame_rate_cap_60
}
