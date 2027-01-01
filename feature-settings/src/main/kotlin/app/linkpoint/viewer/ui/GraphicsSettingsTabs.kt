package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BOUNCE_LIGHT_STRONG
import app.linkpoint.core.scene.BOUNCE_LIGHT_TINT
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.clampBounceLightLevel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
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
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SavedGraphicsPreset
import app.linkpoint.viewer.world.SavedGraphicsPresetCodec
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.xr.OpenXrSessionManager
import app.linkpoint.viewer.xr.XrRuntimeKind
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
internal fun GraphicsSavedPresetsSection(
    host: ViewerHost,
    state: GraphicsSettingsState,
    savedPresets: List<SavedGraphicsPreset>,
    activeSavedPreset: SavedGraphicsPreset?,
    panelAccent: Color,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_SAVED_PRESETS)

    ThemedAccordionSection(
        title = viewerStringResource(
            "settings_graphics_section_saved_presets",
            "Saved Graphics Presets (%1\$d/%2\$d)",
            savedPresets.size,
            SavedGraphicsPresetCodec.MAX_SAVED_PRESETS,
        ),
        expanded = expanded,
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_SAVED_PRESETS) },
        activeCount = savedPresets.size,
        hasActiveOverride = savedPresets.isNotEmpty(),
        modifier = Modifier.testTag("settings_graphics_accordion_saved_presets"),
        headerAccessory = {
            ThemedChip(
                label = viewerStringResource("settings_graphics_settings_save", "Save"),
                icon = LinkpointIcons.World.BookmarkAdd,
                accent = cs.secondary,
                onClick = {
                    state.newPresetName = activeSavedPreset?.name ?: ""
                    state.showSavePresetDialog = true
                },
                modifier = Modifier.testTag("settings_graphics_save_preset"),
            )
        },
    ) {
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
                            modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.microSpacing),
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
                                onClick = { state.pendingDeletePresetName = preset.name },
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
    }
}

@Composable
internal fun GraphicsGeneralTabSection(
    host: ViewerHost,
    drawDistanceMeters: Float,
    maxDrawnObjects: Int,
    exactPreset: GraphicsPreset?,
    sliderLevel: Int,
    runtimePolicy: GraphicsRuntimePolicyState,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val cs = MaterialTheme.colorScheme
    val telemetryVerbosity by host.telemetryVerbosity.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val renderEngineBackend by host.renderEngineBackend.collectAsStateWithLifecycle()
    val filamentGraphicsApi by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val pbrMaterialsEnabled by host.pbrMaterialsEnabled.collectAsStateWithLifecycle()
    val progressiveDrawDistanceEnabled by host.progressiveDrawDistanceEnabled.collectAsStateWithLifecycle()
    val progressiveDrawDistanceIntervalSeconds by host.progressiveDrawDistanceIntervalSeconds.collectAsStateWithLifecycle()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val predictivePreloading by host.predictiveTexturePreloading.collectAsStateWithLifecycle()
    val predictiveTelemetry by host.predictivePreloadTelemetry.collectAsStateWithLifecycle()
    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()

    val controlCap = runtimePolicy.capabilities
    val backendCap = controlCap.backend
    val activeGovernorBudget = runtimePolicy.governorBudget

    val previewPreset = exactPreset ?: GraphicsPreset.byLevel(sliderLevel)
    val renderEngineOverrideCount = (if (renderEngineBackend != RenderEngineBackend.FILAMENT) 1 else 0) +
        (if (filamentGraphicsApi != FilamentGraphicsApi.AUTO) 1 else 0) +
        (if (!controlCap.effectivePbrMaterialsChecked(pbrMaterialsEnabled)) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_section_render_engine", "3D Render Engine"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_GENERAL_RENDER_ENGINE),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_GENERAL_RENDER_ENGINE) },
        activeCount = renderEngineOverrideCount,
        hasActiveOverride = renderEngineOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_render_engine"),
    ) {
        TelemetryVerbositySettingsCard(
            telemetryVerbosity = telemetryVerbosity,
            drawDistanceMeters = drawDistanceMeters,
            previewPreset = previewPreset,
            frameRateCap = frameRateCap,
            onSelectVerbosity = host::setTelemetryVerbosity,
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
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
    }

    val drawDistanceOverrideCount = (if (progressiveDrawDistanceEnabled) 1 else 0) +
        (if (controlCap.effectiveDynamicResolutionChecked(dynamicResolution)) 1 else 0) +
        (if (!controlCap.effectivePredictivePreloadChecked(predictivePreloading)) 1 else 0) +
        (if (!keepWorldInBackground) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_draw_distance_label", "Draw Distance"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_GENERAL_DRAW_DISTANCE),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_GENERAL_DRAW_DISTANCE) },
        activeCount = drawDistanceOverrideCount,
        hasActiveOverride = drawDistanceOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_draw_distance"),
    ) {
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
}

@Composable
internal fun GraphicsMeshAvatarsTabSection(
    host: ViewerHost,
    lodFactor: Float,
    deviceTier: DeviceTier,
    runtimePolicy: GraphicsRuntimePolicyState,
    onOpenAvatarRenderSettings: () -> Unit,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val maxArc by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val ignoreFovZoomForLods by host.ignoreFovZoomForLods.collectAsStateWithLifecycle()
    val maxNonImpostorAvatars by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
    val avatarLodFactor by host.avatarLodFactor.collectAsStateWithLifecycle()
    val avatarPbrMaterialsMode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val avatarDrawDistanceMeters by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
    val maxAttachmentsPerAvatar by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
    val avatarPhysicsDetail by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val alwaysShowFriends by host.alwaysShowFriends.collectAsStateWithLifecycle()
    val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()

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

    val lodComplexityOverrideCount = if (ignoreFovZoomForLods) 1 else 0
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_lod_factor_label", "Object & Mesh Detail (LOD Factor)"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_MESH_LOD_COMPLEXITY),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_MESH_LOD_COMPLEXITY) },
        activeCount = lodComplexityOverrideCount,
        hasActiveOverride = lodComplexityOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_mesh_lod"),
    ) {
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
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_graphics_ignore_fov_zoom_for_lods_title),
            summary = stringResource(FeatureSettingsR.string.settings_graphics_ignore_fov_zoom_for_lods_summary),
            checked = ignoreFovZoomForLods,
            onCheckedChange = { host.setIgnoreFovZoomForLods(it) },
            modifier = Modifier.testTag("settings_ignore_fov_zoom_for_lods_switch"),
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
    }

    val avatarQualityOverrideCount = (if (renderFriendsOnly) 1 else 0) +
        (if (alwaysShowFriends) 1 else 0) +
        avatarOverrides.size
    ThemedAccordionSection(
        title = viewerStringResource("avatar_render_settings_open_button", "Avatar Render Settings"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_MESH_AVATAR_QUALITY),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_MESH_AVATAR_QUALITY) },
        activeCount = avatarQualityOverrideCount,
        hasActiveOverride = avatarQualityOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_avatar_quality"),
    ) {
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
    }

    val streamingSkinningOverrideCount = (if (!gpuSkinning) 1 else 0) +
        (if (!auroraSettings.progressiveAvatarStreaming) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_hw_bone_skinning", "Hardware Bone Skinning (GPU)"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_MESH_STREAMING_SKINNING),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_MESH_STREAMING_SKINNING) },
        activeCount = streamingSkinningOverrideCount,
        hasActiveOverride = streamingSkinningOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_streaming_skinning"),
    ) {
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
}

@Composable
private fun LocalAndAttachedLightsBlock(
    renderAttachedLights: Boolean,
    maxLocalLights: Int,
    onRenderAttachedLightsChange: (Boolean) -> Unit,
    onMaxLocalLightsChange: (Int) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val clampedMaxLocalLights = RenderSettingBounds.clampMaxLocalLights(maxLocalLights)
    val autoLabel = viewerStringResource("settings_graphics_max_local_lights_auto", "Auto")
    val offLabel = viewerStringResource("settings_graphics_max_local_lights_off", "Off (0)")
    val maxLabel = LocaleFormatters.formatInteger(RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_local_attached_lights_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedSectionTitle(
                    title = viewerStringResource(
                        "settings_graphics_local_attached_lights_title",
                        "Local & Attached Lights",
                    ),
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = viewerStringResource(
                        "settings_graphics_local_attached_lights_synced",
                        "Synced with Quick Prefs & Phototools",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("settings_local_attached_lights_synced_caption"),
                )
            }
            ThemedSwitchRow(
                title = viewerStringResource(
                    "settings_graphics_render_attached_lights_title",
                    "Attached Lights (Face Lights)",
                ),
                summary = viewerStringResource(
                    "settings_graphics_render_attached_lights_summary",
                    "Render lights worn on avatars, such as face lights and handheld lamps. HUD lights are always excluded.",
                ),
                checked = renderAttachedLights,
                onCheckedChange = onRenderAttachedLightsChange,
                modifier = Modifier.testTag("settings_render_attached_lights_toggle"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedLabeledSlider(
                label = viewerStringResource(
                    "settings_graphics_max_local_lights_label",
                    "Max Local Lights",
                ),
                summary = viewerStringResource(
                    "settings_graphics_max_local_lights_summary",
                    "Cap nearby world lights. Set to Off (0) to disable world point/spot lights while keeping Phototools Studio Light active.",
                ),
                value = clampedMaxLocalLights.toFloat(),
                onValueChange = { onMaxLocalLightsChange(it.roundToInt()) },
                valueRange = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO.toFloat()..RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS.toFloat(),
                steps = RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS - RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO - 1,
                unit = SliderValueUnit.INTEGER,
                valueFormatter = { v ->
                    when (val mapped = RenderSettingBounds.clampMaxLocalLights(v.roundToInt())) {
                        RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO -> autoLabel
                        RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> offLabel
                        else -> LocaleFormatters.formatInteger(mapped)
                    }
                },
                titleAccessory = {
                    ThemedChip(
                        selected = clampedMaxLocalLights == RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
                        onClick = { onMaxLocalLightsChange(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO) },
                        label = { Text(autoLabel) },
                        modifier = Modifier.testTag("settings_max_local_lights_auto_chip"),
                    )
                },
                sliderModifier = Modifier.testTag("settings_max_local_lights_slider"),
            )
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = autoLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = offLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = maxLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun GraphicsLightingTabSection(
    host: ViewerHost,
    runtimePolicy: GraphicsRuntimePolicyState,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val cs = MaterialTheme.colorScheme
    val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    val renderAttachedLights by host.renderAttachedLights.collectAsStateWithLifecycle()
    val maxLocalLights by host.maxLocalLights.collectAsStateWithLifecycle()
    val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    val bounceLightLevel by host.bounceLightLevel.collectAsStateWithLifecycle()
    val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()

    val controlCap = runtimePolicy.capabilities
    val backendCap = controlCap.backend
    val effectiveShadowDetail = controlCap.effectiveShadowDetail(shadowDetail)
    val windowSize = LocalWindowInfo.current.containerSize
    val displayMetrics = LocalContext.current.resources.displayMetrics
    val viewportWidthPx = if (windowSize.width > 0) windowSize.width else displayMetrics.widthPixels
    val viewportHeightPx = if (windowSize.height > 0) windowSize.height else displayMetrics.heightPixels
    val initialGpuOverloaded = remember(host) { host.latestWorldStats.value.gpuOverloaded == true }
    val gpuOverloadedFlow = remember(host) {
        host.latestWorldStats
            .map { it.gpuOverloaded == true }
            .distinctUntilChanged()
    }
    val gpuOverloaded by gpuOverloadedFlow.collectAsStateWithLifecycle(initialValue = initialGpuOverloaded)

    backendCap.statusLine?.let { statusText ->
        ThemedInlineStatusBanner(
            message = statusText,
            tone = StatusBadgeTone.PRIMARY,
            icon = null,
            textStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.testTag("settings_lighting_gles_status"),
        )
    }

    val skyShadowsOverrideCount = (if (!renderAttachedLights) 1 else 0) +
        (if (RenderSettingBounds.clampMaxLocalLights(maxLocalLights) != RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_local_attached_lights_title", "Local & Attached Lights"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_SKY_SHADOWS),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_SKY_SHADOWS) },
        activeCount = skyShadowsOverrideCount,
        hasActiveOverride = skyShadowsOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_sky_shadows"),
    ) {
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
        LocalAndAttachedLightsBlock(
            renderAttachedLights = renderAttachedLights,
            maxLocalLights = maxLocalLights,
            onRenderAttachedLightsChange = host::setRenderAttachedLights,
            onMaxLocalLightsChange = host::setMaxLocalLights,
        )
        ShadowDetailSettingsBlock(
            backendCap = backendCap,
            controlCap = controlCap,
            effectiveShadowDetail = effectiveShadowDetail,
            shadowScale = shadowScale,
            onSelectShadowDetail = { host.setShadowDetail(it) },
            onShadowScaleChange = { host.setShadowResolutionScale(it) },
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            gpuOverloaded = gpuOverloaded,
        )
        GraphicsLightingPromotedControls(
            host = host,
            controlCap = controlCap,
            effectiveShadowDetail = effectiveShadowDetail,
        )
    }

    val postProcessingOverrideCount = (if (controlCap.effectiveGlowBloomChecked(glowOn)) 1 else 0) +
        (if (clampBounceLightLevel(bounceLightLevel) != BOUNCE_LIGHT_OFF) 1 else 0) +
        (if (controlCap.effectiveAdaptiveExposureChecked(adaptiveExposure)) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_bounce_light_title", "Interior Bounce Tint"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_POST_PROCESSING),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_POST_PROCESSING) },
        activeCount = postProcessingOverrideCount,
        hasActiveOverride = postProcessingOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_post_processing"),
    ) {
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
    }

    val effectiveAaMode = controlCap.effectiveAntiAliasingMode(antiAliasingMode)
    val effectiveSsao = controlCap.effectiveSsaoQuality(ssaoQuality)
    val effectiveSsr = controlCap.effectiveSsrChecked(ssrEnabled, skyIbl)
    val aaSsaoSsrOverrideCount = (if (effectiveAaMode != AntiAliasingMode.NONE) 1 else 0) +
        (if (effectiveSsao != SsaoQuality.OFF) 1 else 0) +
        (if (effectiveSsr) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_aa_title", "Anti-Aliasing"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR) },
        activeCount = aaSsaoSsrOverrideCount,
        hasActiveOverride = aaSsaoSsrOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_aa_ssao_ssr"),
    ) {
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
            checked = effectiveSsr,
            enabled = controlCap.isSsrEnabled(skyIbl),
            onCheckedChange = { host.setSsrEnabled(it) },
            titleAccessory = ssrBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_ssr_toggle"),
        )
    }

    val godRaysChecked = controlCap.effectiveGodRaysChecked(auroraSettings.godRaysEnabled)
    val skyAuroraChecked = controlCap.effectiveSkyAuroraChecked(auroraSettings.skyAuroraEnabled)
    val auroraOverrideCount = (if (godRaysChecked) 1 else 0) + (if (skyAuroraChecked) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_section_aurora_shaders", "Aurora Atmosphere & Shaders"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS) },
        activeCount = auroraOverrideCount,
        hasActiveOverride = auroraOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_aurora_shaders"),
    ) {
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
}

@Composable
internal fun GraphicsHardwareTabSection(
    host: ViewerHost,
    runtimePolicy: GraphicsRuntimePolicyState,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    val maxTextureDimension by host.maxTextureDimension.collectAsStateWithLifecycle()
    val stereoPreview by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    val xrIpdMm by host.xrIpdMm.collectAsStateWithLifecycle()
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsStateWithLifecycle()
    val xrStatus = remember(ctx) { OpenXrSessionManager(ctx).status.value }
    val controlCap = runtimePolicy.capabilities

    val textureBadgeLabel = controlCap.textureResolutionBadgeKey?.localizedLabel()
    val effectiveTextureDimension = controlCap.effectiveMaxTextureDimension(maxTextureDimension)
    val memoryOverrideCount = if (effectiveTextureDimension != 1024) 1 else 0
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_max_texture_res_title", "Maximum Texture Resolution"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_HARDWARE_MEMORY_TEXTURES),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_HARDWARE_MEMORY_TEXTURES) },
        activeCount = memoryOverrideCount,
        hasActiveOverride = memoryOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_memory_textures"),
    ) {
        ThemedLabeledSlider(
            label = viewerStringResource("settings_graphics_vram_budget_label", "GPU Texture Memory (VRAM Budget)"),
            summary = viewerStringResource("settings_graphics_vram_budget_summary", "Caps decoded GPU texture memory with LRU eviction for smooth mobile performance"),
            value = vramBudgetMb.toFloat(),
            onValueChange = { host.setVramBudgetMb(it.toInt()) },
            valueRange = 64f..1024f,
            unit = SliderValueUnit.MEGABYTES,
            sliderModifier = Modifier.testTag("settings_vram_slider"),
        )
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
    }

    val effectiveStereoPreview = controlCap.effectiveStereoPreviewChecked(stereoPreview)
    val openXrOverrideCount = (if (effectiveStereoPreview) 1 else 0) + (if (xrHeadTracking) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_openxr_stereo", "OpenXR / Stereo Dual-Eye Mode"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_HARDWARE_OPENXR_STEREO),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_HARDWARE_OPENXR_STEREO) },
        activeCount = openXrOverrideCount,
        hasActiveOverride = openXrOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_openxr_stereo"),
    ) {
        val xrRuntimeLabel = if (xrStatus.runtimeKind == XrRuntimeKind.OPENXR_PACKAGE) {
            stringResource(
                xrStatus.runtimeKind.labelRes,
                xrStatus.runtimePackage ?: xrStatus.runtimeName,
            )
        } else {
            stringResource(xrStatus.runtimeKind.labelRes)
        }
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

@Composable
internal fun GraphicsSavePresetDialog(
    host: ViewerHost,
    state: GraphicsSettingsState,
) {
    val layout = LocalLinkpointLayout.current
    val sanitized = SavedGraphicsPresetCodec.sanitizeName(state.newPresetName)
    ThemedDialog(
        title = viewerStringResource("settings_graphics_settings_save_graphics_preset", "Save Graphics Preset"),
        onDismissRequest = { state.showSavePresetDialog = false },
        confirmButton = {
            ThemedButton(
                onClick = {
                    if (host.saveGraphicsPreset(sanitized)) {
                        state.showSavePresetDialog = false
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
                onClick = { state.showSavePresetDialog = false },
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
            value = state.newPresetName,
            onValueChange = { state.newPresetName = it.take(SavedGraphicsPresetCodec.MAX_PRESET_NAME_LENGTH) },
            label = { Text(viewerStringResource("settings_graphics_settings_preset_name_e_g_clubbing", "Preset name (e.g. Clubbing, Photo)")) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_save_preset_input"),
        )
    }
}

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
