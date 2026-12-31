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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BOUNCE_LIGHT_STRONG
import app.linkpoint.core.scene.BOUNCE_LIGHT_TINT
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.clampBounceLightLevel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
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
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SavedGraphicsPresetCodec
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.xr.OpenXrSessionManager
import app.linkpoint.viewer.xr.XrRuntimeKind
import kotlin.math.roundToInt

private enum class GraphicsSettingsTab(val label: String, @param:StringRes val labelRes: Int) {
    GENERAL("General", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_general", "General")),
    MESH_AVATARS("Mesh & Avatars", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_mesh_avatars", "Mesh & Avatars")),
    LIGHTING("Lighting & Shadows", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_lighting", "Lighting & Shadows")),
    HARDWARE("Hardware & XR", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_hardware", "Hardware & XR")),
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
    viewerPluralStringResource(
        "settings_graphics_predictive_preload_stats_suffix",
        " · %1\$d preview mip preloaded, %2\$d upgraded",
        " · %1\$d preview mips preloaded, %2\$d upgraded",
        totalMipsDecoded.toInt(),
        totalMipsDecoded,
        totalMipsUpgraded,
    )
} else {
    ""
}

@Composable
fun GraphicsSettingsPanel(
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
    val progressiveDrawDistanceEnabled by host.progressiveDrawDistanceEnabled.collectAsStateWithLifecycle()
    val progressiveDrawDistanceIntervalSeconds by host.progressiveDrawDistanceIntervalSeconds.collectAsStateWithLifecycle()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val governorDegradationPriority by host.governorDegradationPriority.collectAsStateWithLifecycle()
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
    val avatarLodFactor by host.avatarLodFactor.collectAsStateWithLifecycle()
    val avatarPbrMaterialsMode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val avatarDrawDistanceMeters by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
    val maxAttachmentsPerAvatar by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
    val avatarPhysicsDetail by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
    val savedPresets by host.savedGraphicsPresets.collectAsStateWithLifecycle()
    val stereoPreview by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    val xrIpdMm by host.xrIpdMm.collectAsStateWithLifecycle()
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsStateWithLifecycle()
    val xrStatus = remember(ctx) { OpenXrSessionManager(ctx).status.value }
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val displayTelemetry = runtimePolicy.displayTelemetry
    val previewVSyncDecision = runtimePolicy.vsyncDecision

    var selectedTab by rememberSaveable { mutableStateOf(GraphicsSettingsTab.GENERAL) }
    var preserveAvatarSettings by rememberSaveable { mutableStateOf(true) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    val deviceHardwareProfile by host.deviceHardwareProfile.collectAsStateWithLifecycle()
    val controlCap = runtimePolicy.capabilities
    val effectiveBatterySaver = controlCap.batterySaverEnabled
    val thermalProtectionActive = controlCap.thermalProtectionActive
    val activeGovernorBudget = runtimePolicy.governorBudget
    val avatarQualityState = rememberAvatarQualityUiState(
        host = host,
        controlCap = controlCap,
        budget = activeGovernorBudget,
    )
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

    val snapshot by host.graphicsQualitySnapshot.collectAsStateWithLifecycle()

    val exactPreset = remember(snapshot, backendCap.isGlesActive) {
        WorldRenderOptimization.matchingPreset(snapshot, excludeAntiAliasing = backendCap.isGlesActive)
    }
    val worldPreset = remember(snapshot, backendCap.isGlesActive) {
        WorldRenderOptimization.matchingPreset(
            snapshot,
            scope = GraphicsPresetApplyScope.WORLD_ONLY,
            excludeAntiAliasing = backendCap.isGlesActive,
        )
    }
    val presetApplyScope = if (preserveAvatarSettings) {
        GraphicsPresetApplyScope.WORLD_ONLY
    } else {
        GraphicsPresetApplyScope.ALL
    }
    val sliderLevel = remember(snapshot, presetApplyScope, backendCap.isGlesActive) {
        WorldRenderOptimization.nearestPresetLevel(
            snapshot,
            scope = presetApplyScope,
            excludeAntiAliasing = backendCap.isGlesActive,
        )
    }
    val activeSavedPreset = remember(snapshot, savedPresets, backendCap.isGlesActive) {
        savedPresets.firstOrNull {
            it.snapshot.approxEquals(snapshot, excludeAntiAliasing = backendCap.isGlesActive)
        }
    }
    val statusLabel = when {
        activeSavedPreset != null -> viewerStringResource("settings_graphics_status_preset", "Preset: %1\$s", activeSavedPreset.name)
        exactPreset != null -> stringResource(exactPreset.labelRes)
        else -> viewerStringResource("settings_graphics_status_custom", "Custom (~%1\$s)", stringResource(GraphicsPreset.byLevel(sliderLevel).labelRes))
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.GRAPHICS, presetGroup, cs, lp)
    val performHaptic = app.linkpoint.viewer.ui.components.rememberHapticPerformer()

    val batterySuffix = if (effectiveBatterySaver) viewerStringResource("settings_graphics_battery_saver_suffix", " · Battery Saver (30 FPS)") else ""

    ThemedToolPanel(
        title = viewerStringResource("settings_graphics_panel_title", "Graphics & Quality"),
        subtitle = viewerPluralStringResource(
            "settings_graphics_panel_subtitle", "%1\$s · %2\$dm draw · %3\$d obj · %4\$sx LOD%5\$s", "%1\$s · %2\$dm draw · %3\$d objs · %4\$sx LOD%5\$s",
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
                    contentDescription = viewerStringResource(
                        "settings_graphics_settings_reset_graphics_to_recommended_cd",
                        "Reset graphics quality to recommended %1\$s preset",
                        stringResource(recommendedPreset.labelRes),
                    ),
                )
            }
        },
    ) {
        // ---- 0. Mobile Power Efficiency & Adaptive V-Sync ----
        val batterySaverBadgeLabel = controlCap.batterySaverBadgeKey?.localizedLabel()
        val batterySaverSystemSummary = batterySaverQuickPrefsSummaryText(
            controlCap.batterySaverSummaryKey(batterySaver),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_badge_battery_saver", "Battery Saver"),
            summary = batterySaverSystemSummary ?: if (batterySaver) {
                viewerStringResource("settings_graphics_battery_saver_summary_active", "Active — 3D resolution reduced (50%–72% scale) and framerate capped at 30 FPS to extend mobile battery life")
            } else {
                viewerStringResource("settings_graphics_battery_saver_summary_off", "Off — reduces 3D render resolution and caps framerate to 30 FPS for mobile power efficiency")
            },
            checked = controlCap.effectiveBatterySaverChecked(batterySaver),
            enabled = controlCap.isBatterySaverControlEnabled,
            onCheckedChange = { host.setBatterySaverEnabled(it) },
            titleAccessory = batterySaverBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_battery_saver_toggle"),
        )

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(viewerStringResource("settings_graphics_section_vsync", "V-Sync & Frame Pacing"))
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
            val powerLabel = formatPowerTelemetryLabel(
                displayTelemetry = displayTelemetry,
                thermalProtectionActive = thermalProtectionActive,
            )
            val gameModeLabelRes = when (displayTelemetry.powerState.gameMode) {
                AndroidGameMode.STANDARD -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_standard", "Standard")
                AndroidGameMode.PERFORMANCE -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_performance", "Performance")
                AndroidGameMode.BATTERY -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_battery", "Battery")
                AndroidGameMode.CUSTOM -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_custom", "Custom")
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
                        text = viewerStringResource("settings_graphics_game_mode_badge", "Game Mode: %1\$s", gameModeName),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg,
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                    )
                }
            }
            val vsyncBadgeLabel = formatVSyncBadgeLabel(previewVSyncDecision)
            Text(
                text = viewerStringResource("settings_graphics_settings_live_target", "%1\$s. Live target: %2\$s (%3\$s).", stringResource(vsyncMode.summaryRes), vsyncBadgeLabel, powerLabel),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_vsync_live_summary"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            val frameRateCapBadgeLabel = runtimePolicy.frameRateCapBadgeKey?.localizedLabel()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
            ) {
                ThemedSectionTitle(
                    title = viewerStringResource("frame_rate_cap_title", "Frame Rate Cap"),
                    modifier = Modifier.weight(1f, fill = false),
                )
                frameRateCapBadgeLabel?.let { badgeLabel ->
                    BackendCapabilityBadge(
                        label = badgeLabel,
                        modifier = Modifier.testTag("settings_frame_rate_cap_badge"),
                        mergeSemantics = true,
                    )
                }
            }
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
                text = viewerStringResource("frame_rate_cap_summary", "Caps viewport FPS independently of Battery Saver without reducing render resolution or visual effects. Lower power limits still take priority."),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_frame_rate_cap_summary"),
            )
            Text(
                text = formatVSyncLiveTargetCompactText(
                    decision = previewVSyncDecision,
                    displayTelemetry = displayTelemetry,
                    thermalProtectionActive = thermalProtectionActive,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_frame_rate_cap_live_summary"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(viewerStringResource("settings_graphics_governor_priority_title", "Load Priority"))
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
        ThemedSectionTitle(viewerStringResource("settings_graphics_section_quality_speed", "Quality and Speed (Low to Ultra)"))
        Text(
            text = viewerStringResource(
                "settings_graphics_settings_detected_tier",
                "Detected device tier: %1\$s · Recommended: %2\$s",
                detectedTierLabel,
                stringResource(recommendedPreset.labelRes),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_graphics_detected_tier"),
        )

        GraphicsQualityMasterSlider(
            exactPreset = if (preserveAvatarSettings) worldPreset else exactPreset,
            sliderLevel = sliderLevel,
            onApplyPreset = { preset -> host.applyGraphicsPreset(preset, scope = presetApplyScope) },
        )

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (preset in GraphicsPreset.entries) {
                val chipSelected = if (preserveAvatarSettings) {
                    worldPreset == preset
                } else {
                    exactPreset == preset
                }
                ThemedChip(
                    label = stringResource(preset.shortLabelRes),
                    selected = chipSelected,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.applyGraphicsPreset(preset, scope = presetApplyScope) },
                    modifier = Modifier.testTag("settings_graphics_preset_${preset.key}"),
                )
            }
        }

        if (worldPreset != null && exactPreset == null) {
            Text(
                text = viewerStringResource(
                    "settings_graphics_avatar_differs_from_tier",
                    "Avatar settings differ from %1\$s tier.",
                    stringResource(worldPreset.labelRes),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_graphics_avatar_differs_notice"),
            )
        }

        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_preserve_avatar_title", "Keep custom avatar settings"),
            summary = stringResource(
                if (preserveAvatarSettings) {
                    ViewerResourceBridge.stringResByName("settings_graphics_preserve_avatar_summary_on", "Preset slider and chips update world quality only, keeping avatar complexity, impostor limit, physics, and GPU skinning.")
                } else {
                    ViewerResourceBridge.stringResByName("settings_graphics_preserve_avatar_summary_off", "Preset slider and chips apply all world and avatar settings together.")
                },
            ),
            checked = preserveAvatarSettings,
            onCheckedChange = { preserveAvatarSettings = it },
            modifier = Modifier.testTag("settings_graphics_preserve_avatar_toggle"),
        )

        // ---- 2. Saved Custom Graphics Presets (SL / Firestorm parity) ----
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(
                title = viewerStringResource(
                    "settings_graphics_section_saved_presets",
                    "Saved Graphics Presets (%1\$d/%2\$d)",
                    savedPresets.size,
                    SavedGraphicsPresetCodec.MAX_SAVED_PRESETS,
                ),
                modifier = Modifier.weight(1f),
            )
            ThemedChip(
                label = viewerStringResource("settings_graphics_settings_save", "Save"),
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
                text = viewerStringResource("settings_graphics_settings_save_custom_graphics_profiles_e", "Save custom graphics profiles (e.g. Clubbing, Sailing, Photography) to switch in one tap."),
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
                        borderColor = if (isCurrent) panelAccent else null,
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.microSpacing),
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
                                    contentDescription = viewerStringResource("settings_graphics_delete_preset_cd", "Delete saved preset %1\$s", preset.name),
                                    tint = contentCs.onSurfaceVariant,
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
        ThemedSectionTitle(viewerStringResource("settings_graphics_section_custom", "Custom Graphics Settings"))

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
                ThemedSectionTitle(viewerStringResource("settings_graphics_section_render_engine", "3D Render Engine"))
                Text(
                    text = viewerStringResource("settings_graphics_settings_switch_between_filament_pbr_and", "Switch between Filament PBR and Linkpoint's Lumiya-inspired OpenGL ES 3.0 engine (with automatic ES 2.0 fallback)."),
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
                        ThemedSectionTitle(viewerStringResource("filament_api_section_title", "Filament Graphics API"))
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
                    title = viewerStringResource("settings_graphics_pbr_materials_title", "PBR Materials & Terrain"),
                    summary = pbrMaterialsSummaryText(
                        summaryKey = controlCap.pbrMaterialsSummaryKey(pbrMaterialsEnabled),
                        vulkanVersionLabel = renderBackendStatus.vulkanCapability.versionLabel,
                    ),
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
                    viewerStringResource(
                        "settings_graphics_slider_effective_value",
                        "%1\$s (active %2\$s)",
                        AccessibleControlsDefaults.formatSliderValue(drawDistanceMeters, SliderValueUnit.METERS),
                        AccessibleControlsDefaults.formatSliderValue(effectiveDrawDistance, SliderValueUnit.METERS),
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_draw_distance_label", "Draw Distance"),
                    summary = viewerStringResource("settings_graphics_draw_distance_summary", "Visibility horizon for prims, meshes, and residents (32m–512m, SL standard)"),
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
                ThemedSwitchRow(
                    title = viewerStringResource(
                        "settings_graphics_progressive_draw_distance_title",
                        "Progressive Draw Distance",
                    ),
                    summary = viewerStringResource(
                        "settings_graphics_progressive_draw_distance_summary",
                        "Start at 32m on login or teleport and double toward target draw distance",
                    ),
                    checked = progressiveDrawDistanceEnabled,
                    onCheckedChange = { host.setProgressiveDrawDistanceEnabled(it) },
                    modifier = Modifier.testTag("settings_progressive_draw_distance_toggle"),
                )
                if (progressiveDrawDistanceEnabled) {
                    val stepIntervalFormattedValue = viewerStringResource(
                        "settings_graphics_progressive_draw_distance_interval_value",
                        "%1\$ds",
                        progressiveDrawDistanceIntervalSeconds,
                    )
                    ThemedLabeledSlider(
                        label = viewerStringResource(
                            "settings_graphics_progressive_draw_distance_interval_label",
                            "Step Interval",
                        ),
                        summary = viewerStringResource(
                            "settings_graphics_progressive_draw_distance_interval_summary",
                            "Time between each draw distance doubling step (5s–30s)",
                        ),
                        value = progressiveDrawDistanceIntervalSeconds.toFloat(),
                        onValueChange = { host.setProgressiveDrawDistanceIntervalSeconds(it.roundToInt()) },
                        valueRange = RenderSettingBounds.MIN_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS.toFloat()..RenderSettingBounds.MAX_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS.toFloat(),
                        steps = RenderSettingBounds.MAX_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS -
                            RenderSettingBounds.MIN_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS - 1,
                        unit = SliderValueUnit.INTEGER,
                        valueFormatter = { stepIntervalFormattedValue },
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.cardPadding),
                        sliderModifier = Modifier.testTag("settings_progressive_draw_distance_interval_slider"),
                    )
                }
                val effectiveMaxObjects = WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
                    userMaxDrawnObjects = maxDrawnObjects,
                    drawnObjectsScale = activeGovernorBudget.drawnObjectsScale,
                )
                val maxObjectsScaledDown = effectiveMaxObjects < maxDrawnObjects
                val maxObjectsBadgeLabel = controlCap.sliderGovernorBadgeKey(maxObjectsScaledDown)?.localizedLabel()
                val maxObjectsEffectiveLabel = if (maxObjectsBadgeLabel != null) {
                    viewerStringResource(
                        "settings_graphics_slider_effective_value",
                        "%1\$s (active %2\$s)",
                        AccessibleControlsDefaults.formatSliderValue(maxDrawnObjects.toFloat(), SliderValueUnit.INTEGER),
                        AccessibleControlsDefaults.formatSliderValue(effectiveMaxObjects.toFloat(), SliderValueUnit.INTEGER),
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_max_objects_label", "Max Rendered Objects"),
                    summary = viewerStringResource("settings_graphics_max_objects_summary", "Caps simultaneous visible objects closest to the camera to prevent CPU/GPU stalls"),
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
                    title = viewerStringResource("settings_graphics_dynamic_res_scaling", "Dynamic resolution scaling"),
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
                    title = viewerStringResource("settings_graphics_predictive_preload", "Predictive Texture Preloading"),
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
                    title = viewerStringResource("settings_graphics_keep_world_bg", "Keep 3D World Ready in Background"),
                    summary = if (keepWorldInBackground) {
                        viewerStringResource("settings_graphics_keep_world_bg_summary_active", "Active — pauses GPU drawing when swapping to IMs, Chat, Map, or More without rebuilding the 3D scene")
                    } else {
                        viewerStringResource("settings_graphics_keep_world_bg_summary_off", "Off — destroys and rebuilds the 3D view every time you leave the World tab (saves RAM on low-memory devices)")
                    },
                    checked = keepWorldInBackground,
                    onCheckedChange = { host.setKeepWorldSceneInBackground(it) },
                    modifier = Modifier.testTag("settings_keep_world_background_toggle"),
                )
                GraphicsGeneralPromotedControls(
                    host = host,
                    controlCap = controlCap,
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
                    viewerStringResource(
                        "settings_graphics_slider_effective_value",
                        "%1\$s (active %2\$s)",
                        AccessibleControlsDefaults.formatSliderValue(lodFactor, SliderValueUnit.MULTIPLIER),
                        AccessibleControlsDefaults.formatSliderValue(effectiveLod, SliderValueUnit.MULTIPLIER),
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_lod_factor_label", "Object & Mesh Detail (LOD Factor)"),
                    summary = viewerStringResource("settings_graphics_lod_factor_summary", "Matches RenderVolumeLODFactor (0.5x–4.0x). Higher keeps distant mesh detail; lower boosts FPS"),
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
                val clampedMaxArc = RenderSettingBounds.clampMaxAvatarComplexity(maxArc)
                val maxArcUnlimitedLabel = viewerStringResource(
                    "settings_graphics_max_non_impostor_avatars_unlimited",
                    "Unlimited",
                )
                val effectiveMaxArc = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
                    userMaxAvatarComplexity = clampedMaxArc,
                    avatarComplexityScale = activeGovernorBudget.avatarComplexityScale,
                    deviceTier = deviceTier,
                )
                val maxArcScaledDown = (clampedMaxArc > 0 && effectiveMaxArc in 1 until clampedMaxArc) ||
                    (clampedMaxArc <= 0 && effectiveMaxArc > 0)
                val maxArcBadgeLabel = controlCap.sliderGovernorBadgeKey(maxArcScaledDown)?.localizedLabel()
                val maxArcEffectiveLabel = if (maxArcBadgeLabel != null) {
                    viewerStringResource(
                        "settings_graphics_slider_effective_value",
                        "%1\$s (active %2\$s)",
                        formatMaxAvatarComplexityLabel(clampedMaxArc, maxArcUnlimitedLabel),
                        formatMaxAvatarComplexityLabel(effectiveMaxArc, maxArcUnlimitedLabel),
                    )
                } else {
                    null
                }
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_max_arc_label", "Max Avatar Complexity (ARC)"),
                    summary = viewerStringResource("settings_graphics_max_arc_summary", "Residents exceeding this score render as tinted JellyDoll silhouettes to protect framerate"),
                    value = maxAvatarComplexityToSliderValue(clampedMaxArc),
                    onValueChange = { host.setMaxAvatarComplexity(sliderValueToMaxAvatarComplexity(it)) },
                    valueRange = MAX_AVATAR_COMPLEXITY_SLIDER_MIN..MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                    unit = SliderValueUnit.INTEGER,
                    valueFormatter = { sliderValue ->
                        val mapped = sliderValueToMaxAvatarComplexity(sliderValue)
                        if (mapped == clampedMaxArc && maxArcEffectiveLabel != null) {
                            maxArcEffectiveLabel
                        } else {
                            formatMaxAvatarComplexityLabel(mapped, maxArcUnlimitedLabel)
                        }
                    },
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
                val avatarQuality = avatarQualityState.resolution
                val avatarQualitySafetyCeilingActive = deviceTier == DeviceTier.CONSTRAINED ||
                    thermalProtectionActive ||
                    effectiveBatterySaver ||
                    activeGovernorBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL ||
                    avatarQuality.lodClampedBySafetyCeiling ||
                    avatarQuality.secondaryMapsClampedBySafetyCeiling ||
                    avatarQuality.attachmentsClampedBySafetyCeiling
                AvatarQualityBudgetControls(
                    avatarLodFactor = avatarLodFactor,
                    onAvatarLodFactorChange = host::setAvatarLodFactor,
                    avatarPbrMaterialsMode = avatarPbrMaterialsMode,
                    onAvatarPbrMaterialsModeChange = host::setAvatarPbrMaterialsMode,
                    avatarDrawDistanceMeters = avatarDrawDistanceMeters,
                    onAvatarDrawDistanceMetersChange = host::setAvatarDrawDistanceMeters,
                    maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                    onMaxAttachmentsPerAvatarChange = host::setMaxAttachmentsPerAvatar,
                    safetyCeilingActive = avatarQualitySafetyCeilingActive,
                    testTagPrefix = "settings",
                    avatarQuality = avatarQuality,
                    requestedAvatarLodFactor = avatarQualityState.requestedAvatarLodFactor,
                    effectiveWorldDrawDistanceMeters = avatarQualityState.effectiveWorldDrawDistanceMeters,
                    worldDrawDistanceScaledDown = avatarQualityState.worldDrawDistanceScaledDown,
                    governorBadgeLabel = controlCap.governorBadgeKey?.localizedLabel(),
                    pbrAutoDisabledForVulkan = controlCap.pbrAutoDisabledForVulkan,
                    pbrMaterialsBadgeKey = controlCap.pbrMaterialsBadgeKey,
                )
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_avatar_physics_label", "Avatar Physics"),
                    summary = when {
                        avatarPhysicsDetail <= 0f -> viewerStringResource("settings_graphics_avatar_physics_summary_off", "Disabled (0%) — static collision volumes.")

                        thermalProtectionActive || effectiveBatterySaver ->
                            viewerStringResource("settings_graphics_avatar_physics_summary_scaled", "Active — automatically scaled down under battery saver or thermal limits.")

                        else -> viewerStringResource("settings_graphics_avatar_physics_summary", "Real-time bounce and sway simulation for avatar physics wearables (breast, belly, butt).")
                    },
                    value = avatarPhysicsDetail,
                    onValueChange = { host.setAvatarPhysicsDetail(it) },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    sliderModifier = Modifier.testTag("settings_avatar_physics_slider"),
                )
                ThemedSwitchRow(
                    title = viewerStringResource("avatar_render_settings_show_friends_only_title", "Show Friends Only"),
                    summary = viewerStringResource("avatar_render_settings_show_friends_only_summary", "Hide non-friend avatars and their attachments while keeping self, friends, and the world visible."),
                    checked = renderFriendsOnly,
                    onCheckedChange = host::setRenderFriendsOnly,
                    modifier = Modifier.testTag("settings_show_friends_only_toggle"),
                )
                val friendsSummary = if (maxArc > 0) {
                    val arcLabel = "${(maxArc / 1_000f).roundToInt()}k"
                    viewerStringResource(
                        "avatar_render_settings_always_show_friends_summary",
                        "Prioritize friends in full detail above the %1\$s ARC limit, within active device crowd and safety limits",
                        arcLabel,
                    )
                } else {
                    viewerStringResource("avatar_render_settings_always_show_friends_summary_unlimited", "Prioritize friends in full detail when the global ARC limit is active, within active device crowd and safety limits")
                }
                ThemedSwitchRow(
                    title = viewerStringResource("avatar_render_settings_always_show_friends_title", "Always show Friends normally"),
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
                            viewerStringResource(
                                "avatar_render_settings_open_button_with_count",
                                "Avatar Render Settings (%1\$d)",
                                avatarOverrides.size,
                            )
                        } else {
                            viewerStringResource("avatar_render_settings_open_button", "Avatar Render Settings")
                        },
                    )
                }
                ThemedSwitchRow(
                    title = viewerStringResource("settings_graphics_hw_bone_skinning", "Hardware Bone Skinning (GPU)"),
                    summary = if (gpuSkinning) {
                        viewerStringResource("settings_graphics_hw_bone_skinning_summary_active", "Rigged avatars & Animesh skin on GPU via Filament's core prim materials")
                    } else {
                        viewerStringResource("settings_graphics_hw_bone_skinning_summary_off", "Off — CPU vertex skinning fallback for all rigged meshes")
                    },
                    checked = gpuSkinning,
                    onCheckedChange = { host.setGpuSkinningEnabled(it) },
                    modifier = Modifier.testTag("settings_gpu_skinning_toggle"),
                )
                ThemedSwitchRow(
                    title = viewerStringResource("settings_graphics_progressive_avatar_title", "Progressive Avatar Load-In"),
                    summary = viewerStringResource("settings_graphics_progressive_avatar_summary", "Streams your avatar, nearby residents, and worn attachments ahead of world scenery"),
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
                    ThemedInlineStatusBanner(
                        message = statusText,
                        tone = StatusBadgeTone.PRIMARY,
                        icon = null,
                        textStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        modifier = Modifier.testTag("settings_lighting_gles_status"),
                    )
                }
                ThemedSwitchRow(
                    title = viewerStringResource("settings_graphics_atmospheric_sky", "Atmospheric / Dynamic Sky Lighting"),
                    summary = when {
                        !backendCap.dynamicSkyIblEnabled -> backendCap.dynamicSkyIblUnsupportedSummary
                        skyIbl -> viewerStringResource("settings_graphics_atmospheric_sky_summary_active", "Sky, reflections and IBL lighting follow the region's EEP day cycle")
                        else -> viewerStringResource("settings_graphics_atmospheric_sky_summary_off", "Off — flat sky and legacy ambient lighting")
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
                GraphicsLightingPromotedControls(
                    host = host,
                    controlCap = controlCap,
                    effectiveShadowDetail = effectiveShadowDetail,
                )
                val glowBadgeLabel = controlCap.glowBloomBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = viewerStringResource("settings_graphics_glow_bloom", "Glow / Bloom"),
                    summary = stringResource(glowBloomSummaryRes(controlCap.glowBloomSummaryKey(glowOn))),
                    checked = controlCap.effectiveGlowBloomChecked(glowOn),
                    enabled = controlCap.glowBloomEnabled,
                    onCheckedChange = { host.setGlowOn(it) },
                    titleAccessory = glowBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_glow_toggle"),
                )
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    ThemedSectionTitle(viewerStringResource("settings_graphics_bounce_light_title", "Interior Bounce Tint"))
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(
                                value = BOUNCE_LIGHT_OFF,
                                label = viewerStringResource("settings_graphics_bounce_light_off", "Off"),
                                testTag = "settings_bounce_light_$BOUNCE_LIGHT_OFF",
                            ),
                            ThemedSegmentedOption(
                                value = BOUNCE_LIGHT_TINT,
                                label = viewerStringResource("settings_graphics_bounce_light_tint", "Subtle"),
                                testTag = "settings_bounce_light_$BOUNCE_LIGHT_TINT",
                            ),
                            ThemedSegmentedOption(
                                value = BOUNCE_LIGHT_STRONG,
                                label = viewerStringResource("settings_graphics_bounce_light_strong", "Strong"),
                                testTag = "settings_bounce_light_$BOUNCE_LIGHT_STRONG",
                            ),
                        ),
                        selectedValue = clampBounceLightLevel(bounceLightLevel),
                        onSelect = host::setBounceLightLevel,
                        role = Role.RadioButton,
                        compact = true,
                    )
                    Text(
                        text = viewerStringResource("settings_graphics_bounce_light_summary", "Adds a sky and sun ambient tint to soften dark shadows indoors"),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                val adaptiveExposureBadgeLabel = controlCap.adaptiveExposureBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = viewerStringResource("settings_graphics_adaptive_exposure_title", "Adaptive Exposure"),
                    summary = stringResource(
                        adaptiveExposureSummaryRes(controlCap.adaptiveExposureSummaryKey(adaptiveExposure)),
                    ),
                    checked = controlCap.effectiveAdaptiveExposureChecked(adaptiveExposure),
                    enabled = controlCap.adaptiveExposureEnabled,
                    onCheckedChange = host::setAdaptiveExposure,
                    titleAccessory = adaptiveExposureBadgeLabel?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_adaptive_exposure_toggle"),
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ThemedSectionTitle(viewerStringResource("settings_graphics_aa_title", "Anti-Aliasing"))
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
                        ThemedSectionTitle(viewerStringResource("settings_graphics_ssao_title", "Ambient Occlusion (SSAO)"))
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
                    title = viewerStringResource("settings_graphics_ssr_title", "Screen-Space Reflections (SSR)"),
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
                ThemedSectionTitle(viewerStringResource("settings_graphics_section_aurora_shaders", "Aurora Atmosphere & Shaders"))
                val godRaysChecked = controlCap.effectiveGodRaysChecked(auroraSettings.godRaysEnabled)
                val godRaysBadgeLabel = controlCap.godRaysBadgeKey?.localizedLabel()
                ThemedSwitchRow(
                    title = viewerStringResource("settings_graphics_god_rays", "Sun & Moon God Rays"),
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
                        label = viewerStringResource("settings_graphics_god_rays_intensity_label", "God-Ray Intensity"),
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
                    title = viewerStringResource("settings_graphics_sky_aurora", "Night & Twilight Sky Aurora"),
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
                        label = viewerStringResource("settings_graphics_sky_aurora_intensity_label", "Sky Aurora Intensity"),
                        value = auroraSettings.skyAuroraIntensity,
                        onValueChange = host.auroraWeather::setAuroraSkyIntensity,
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        sliderModifier = Modifier.testTag("settings_sky_aurora_intensity"),
                    )
                }
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_fog_density_label", "Atmospheric Fog Density"),
                    summary = viewerStringResource("settings_graphics_fog_density_summary", "Scales height-aware atmospheric haze and directional sun inscatter"),
                    value = auroraSettings.fogDensityMultiplier,
                    onValueChange = host::setAuroraFogDensityMultiplier,
                    valueRange = 0f..2f,
                    unit = SliderValueUnit.MULTIPLIER,
                    sliderModifier = Modifier.testTag("settings_fog_density_slider"),
                )
                val bloomStrengthBadgeLabel = controlCap.bloomStrengthBadgeKey?.localizedLabel()
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_bloom_strength_label", "Bloom Glow Strength"),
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
                    label = viewerStringResource("settings_graphics_vram_budget_label", "GPU Texture Memory (VRAM Budget)"),
                    summary = viewerStringResource("settings_graphics_vram_budget_summary", "Caps decoded GPU texture memory with LRU eviction for smooth mobile performance"),
                    value = vramBudgetMb.toFloat(),
                    onValueChange = { host.setVramBudgetMb(it.toInt()) },
                    valueRange = 64f..1024f,
                    unit = SliderValueUnit.MEGABYTES,
                    sliderModifier = Modifier.testTag("settings_vram_slider"),
                )
                val textureBadgeLabel = controlCap.textureResolutionBadgeKey?.localizedLabel()
                val effectiveTextureDimension = controlCap.effectiveMaxTextureDimension(maxTextureDimension)
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        ThemedSectionTitle(
                            title = viewerStringResource("settings_graphics_max_texture_res_title", "Maximum Texture Resolution"),
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        textureBadgeLabel?.let { badgeLabel ->
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("settings_max_texture_res_badge"),
                            )
                        }
                    }
                    ThemedSegmentedSelector(
                        options = WorldRenderOptimization.TEXTURE_RESOLUTION_TIERS.map { dim ->
                            ThemedSegmentedOption(
                                value = dim,
                                label = "${dim}px",
                                enabled = controlCap.isTextureDimensionEnabled(dim),
                                testTag = "settings_max_texture_dim_$dim",
                            )
                        },
                        selectedValue = effectiveTextureDimension,
                        onSelect = { host.setMaxTextureDimension(it) },
                        role = Role.RadioButton,
                        compact = true,
                    )
                    Text(
                        text = textureResolutionSummaryText(
                            summaryKey = controlCap.textureResolutionSummaryKey,
                            maxAllowedDimension = controlCap.maxAllowedTextureDimension,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_max_texture_res_summary"),
                    )
                }
                GraphicsHardwarePromotedControls(
                    host = host,
                    controlCap = controlCap,
                )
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
                    title = viewerStringResource("settings_graphics_openxr_stereo", "OpenXR / Stereo Dual-Eye Mode"),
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
                        label = viewerStringResource("settings_graphics_ipd_label", "Interpupillary Distance (IPD)"),
                        value = xrIpdMm,
                        onValueChange = { host.setXrIpdMm(it) },
                        valueRange = 55f..74f,
                        unit = SliderValueUnit.MILLIMETERS,
                        sliderModifier = Modifier.testTag("settings_xr_ipd_slider"),
                    )
                    ThemedSwitchRow(
                        title = viewerStringResource("settings_graphics_imu_head_tracking", "Hardware IMU Head Tracking"),
                        summary = if (xrStatus.hasRotationSensor) {
                            viewerStringResource("settings_graphics_imu_head_tracking_summary_available", "Uses device rotation sensor to steer stereo view")
                        } else {
                            viewerStringResource("settings_graphics_imu_head_tracking_summary_unavailable", "No rotation-vector sensor detected on this device")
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
            Text(viewerStringResource("settings_graphics_settings_reset_graphics_to_recommended", "Reset Graphics to Recommended (%1\$s)", stringResource(recommendedPreset.labelRes)))
        }
    }

    if (showSavePresetDialog) {
        val sanitized = SavedGraphicsPresetCodec.sanitizeName(newPresetName)
        ThemedDialog(
            title = viewerStringResource("settings_graphics_settings_save_graphics_preset", "Save Graphics Preset"),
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
                    Text(viewerStringResource("settings_graphics_settings_save", "Save"))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showSavePresetDialog = false },
                    modifier = Modifier.testTag("settings_save_preset_cancel"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(viewerStringResource("settings_cache_settings_cancel", "Cancel"))
                }
            },
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Text(
                text = viewerStringResource("settings_graphics_settings_store_your_current_draw_distance", "Store your current Draw Distance, LOD, Shadows, Glow, Sky, VRAM, and ARC as a reusable preset."),
                style = MaterialTheme.typography.bodySmall,
                color = frostedCs.onSurfaceVariant,
            )
            ThemedTextField(
                value = newPresetName,
                onValueChange = { newPresetName = it.take(SavedGraphicsPresetCodec.MAX_PRESET_NAME_LENGTH) },
                label = { Text(viewerStringResource("settings_graphics_settings_preset_name_e_g_clubbing", "Preset name (e.g. Clubbing, Photo)")) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_save_preset_input"),
            )
        }
    }
}

@Composable
private fun predictivePreloadSummaryText(
    summaryKey: PredictivePreloadSummaryKey,
    totalMipsDecoded: Long,
    totalMipsUpgraded: Long,
): String = when (summaryKey) {
    PredictivePreloadSummaryKey.BATTERY_SAVER -> viewerStringResource("settings_graphics_predictive_preload_summary_battery_saver", "Paused while Battery Saver is active to reduce background texture uploads")

    PredictivePreloadSummaryKey.THERMAL_THROTTLING -> viewerStringResource("settings_graphics_predictive_preload_summary_thermal", "Paused while thermal protection is active to reduce background texture uploads")

    PredictivePreloadSummaryKey.CONSTRAINED_TIER -> viewerStringResource("settings_graphics_predictive_preload_summary_constrained", "Disabled on constrained devices to keep background texture uploads within budget")

    PredictivePreloadSummaryKey.ENABLED -> {
        val statsSuffix = predictivePreloadStatsSuffix(totalMipsDecoded, totalMipsUpgraded)
        viewerStringResource("settings_graphics_predictive_preload_summary_active", "Active — preloads low-res mipmaps (32–128px) in the expanded frustum before objects enter view%1\$s", statsSuffix)
    }

    PredictivePreloadSummaryKey.DISABLED -> viewerStringResource("settings_graphics_predictive_preload_summary_off", "Off — textures load only after objects enter the active viewport")
}

@Composable
private fun stereoPreviewSummaryText(
    summaryKey: StereoPreviewSummaryKey,
    xrRuntimeLabel: String,
    xrIpdMm: Float,
): String = when (summaryKey) {
    StereoPreviewSummaryKey.BATTERY_SAVER -> viewerStringResource("settings_graphics_openxr_stereo_summary_battery_saver", "Paused while Battery Saver is active to avoid dual-eye GPU load")

    StereoPreviewSummaryKey.THERMAL_THROTTLING -> viewerStringResource("settings_graphics_openxr_stereo_summary_thermal", "Paused while thermal protection is active to reduce GPU heat")

    StereoPreviewSummaryKey.CONSTRAINED_TIER -> viewerStringResource("settings_graphics_openxr_stereo_summary_constrained", "Disabled on constrained devices to avoid dual-eye GPU load")

    StereoPreviewSummaryKey.ENABLED -> viewerStringResource(
        "settings_graphics_openxr_stereo_summary_active",
        "Runtime: %1\$s · Active (%2\$s mm IPD)",
        xrRuntimeLabel,
        LocaleFormatters.formatDecimal(xrIpdMm, decimals = 0),
    )

    StereoPreviewSummaryKey.DISABLED -> viewerStringResource(
        "settings_graphics_openxr_stereo_summary_off",
        "Runtime: %1\$s · Off",
        xrRuntimeLabel,
    )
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
                viewerStringResource("settings_graphics_avatar_silhouette_title", "Avatar Loading Silhouette"),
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
                title = viewerStringResource("settings_graphics_avatar_silhouette_fresnel_title", "Fresnel Reveal"),
                summary = viewerStringResource("settings_graphics_avatar_silhouette_fresnel_summary", "Glowing 3D rim outline with a smooth feet-up reveal sweep once loaded"),
                selected = selectedMode == app.linkpoint.core.env.AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                onClick = { onSelectMode(app.linkpoint.core.env.AvatarLoadingSilhouetteMode.FRESNEL_REVEAL) },
                modifier = Modifier.testTag(
                    "settings_avatar_silhouette_${app.linkpoint.core.env.AvatarLoadingSilhouetteMode.FRESNEL_REVEAL.prefKey}",
                ),
            )
            ThemedRadioRow(
                title = viewerStringResource("settings_graphics_avatar_silhouette_simple_title", "Simple Silhouette"),
                summary = viewerStringResource("settings_graphics_avatar_silhouette_simple_summary", "Lightweight flat translucent silhouette without Fresnel or reveal sweep"),
                selected = selectedMode == app.linkpoint.core.env.AvatarLoadingSilhouetteMode.SIMPLE_SILHOUETTE,
                onClick = { onSelectMode(app.linkpoint.core.env.AvatarLoadingSilhouetteMode.SIMPLE_SILHOUETTE) },
                modifier = Modifier.testTag(
                    "settings_avatar_silhouette_${app.linkpoint.core.env.AvatarLoadingSilhouetteMode.SIMPLE_SILHOUETTE.prefKey}",
                ),
            )
            ThemedRadioRow(
                title = viewerStringResource("settings_graphics_avatar_silhouette_off_title", "Off"),
                summary = viewerStringResource("settings_graphics_avatar_silhouette_off_summary", "Show avatar parts and attachments directly as they arrive"),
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
fun TelemetryPreviewTile(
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
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.withTelemetryTabularMono(),
                fontWeight = FontWeight.Medium,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
