package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveInputActionRow
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughPolicy
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BudgetTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun PhototoolsLookTabContent(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
    backendCapability: PhototoolsBackendCapability,
    offscreenPostEnabled: Boolean,
    governorBudget: AdaptiveFrameGovernor.BudgetSnapshot = AdaptiveFrameGovernor.previewBudgetSnapshot(
        tier = controlCap.governorBudgetTier ?: BudgetTier.FULL,
        deviceTier = controlCap.tierPolicy.tier,
    ),
    envLockedByRlva: Boolean = false,
    liveSplitAvailability: LiveSplitWipeAvailability,
    lookPresetName: String,
    onLookPresetNameChange: (String) -> Unit,
    studioLightThermalCapActive: Boolean,
    liveDofFocusDistanceMeters: Float?,
    liveDofFocusDistanceMetersFlow: StateFlow<Float>?,
    tapFocusPickMode: Boolean = false,
    onToggleTapFocusPickMode: (Boolean) -> Unit = {},
    onSelectTapFocusCaptureSlot: (DofTapFocusCaptureSlot) -> Unit = {},
    cameraPassthroughState: CameraPassthroughState,
    cameraPassthroughNotice: String?,
    onSelectStudioBackdrop: ((StudioBackdropMode) -> Unit)?,
    onToggleCameraPassthroughLens: () -> Unit,
    onRecenterCameraPassthrough: () -> Unit,
    onToggleLiveLightMatch: () -> Unit,
    onResetArCoreAnchor: () -> Unit,
    expandedAccordions: Set<String> = emptySet(),
    onToggleAccordion: (String) -> Unit = {},
    snackbarHostState: SnackbarHostState? = LocalSnackbarHostState.current,
    snackbarScope: CoroutineScope = rememberCoroutineScope(),
    onRequestDeleteSavedLook: (SavedLookPreset) -> Unit = { host.auroraWeather.deleteSavedLookPreset(it.id) },
) {
    val cinematicLook by host.cinematicLook.collectAsStateWithLifecycle()
    val savedLookPresets by host.savedLookPresets.collectAsStateWithLifecycle()
    val dynamicSkyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    val renderAttachedLights by host.renderAttachedLights.collectAsStateWithLifecycle()
    val maxLocalLights by host.maxLocalLights.collectAsStateWithLifecycle()
    val effectsBudgetTier by host.effectsBudgetTier.collectAsStateWithLifecycle()
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    val backendCap = controlCap.backend
    val cs = MaterialTheme.colorScheme
    val currentFilterLabel = stringResource(cinematicLook.lookFilter.labelRes())
    val colorGradingControlsEnabled = backendCapability.colorGradingEnabled && !envLockedByRlva
    val optionalPostFxControlsEnabled = backendCapability.optionalPostFxEnabled && offscreenPostEnabled && !envLockedByRlva
    val studioControlsEnabled = !envLockedByRlva
    val conserveBadgeLabel = if (backendCapability.mode == PhototoolsCapabilityMode.GOVERNOR_CONSERVE) {
        GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE.localizedLabel()
    } else {
        null
    }
    PhototoolsLookTabHeader(
        host = host,
        backendCapability = backendCapability,
        liveSplitAvailability = liveSplitAvailability,
        currentFilterLabel = currentFilterLabel,
        statusBadgeLabel = conserveBadgeLabel ?: backendCap.cinematicLookBadge,
        envLockedByRlva = envLockedByRlva,
        offscreenPostEnabled = offscreenPostEnabled,
        snackbarHostState = snackbarHostState,
        snackbarScope = snackbarScope,
    )
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .themedEnabledState(colorGradingControlsEnabled),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (filter in PhotoLookFilter.entries) {
                ThemedChip(
                    selected = cinematicLook.lookFilter == filter,
                    enabled = colorGradingControlsEnabled,
                    onClick = {
                        if (colorGradingControlsEnabled) {
                            host.auroraWeather.updateCinematicLook(cinematicLook.copy(lookFilter = filter))
                        }
                    },
                    label = { Text(stringResource(filter.labelRes())) },
                    modifier = Modifier.testTag("phototools_look_${filter.name.lowercase()}"),
                )
            }
        }
    }
    val defaultLook = CinematicLookSettings.DEFAULT
    val gradingOverride =
        cinematicLook.toneMapper != defaultLook.toneMapper ||
            cinematicLook.exposureEv != defaultLook.exposureEv ||
            cinematicLook.contrast != defaultLook.contrast ||
            cinematicLook.saturation != defaultLook.saturation ||
            cinematicLook.temperature != defaultLook.temperature ||
            cinematicLook.tint != defaultLook.tint ||
            cinematicLook.shadowsBalance != defaultLook.shadowsBalance ||
            cinematicLook.midtonesBalance != defaultLook.midtonesBalance ||
            cinematicLook.highlightsBalance != defaultLook.highlightsBalance
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_accordion_color_grading),
        expanded = "look_grading" in expandedAccordions,
        onToggle = { onToggleAccordion("look_grading") },
        hasActiveOverride = gradingOverride,
        activeBadgeTestTag = "phototools_accordion_active_look_grading",
        headerAccessory = if (conserveBadgeLabel != null && !backendCapability.colorGradingEnabled) {
            {
                BackendCapabilityBadge(
                    label = conserveBadgeLabel,
                    modifier = Modifier.testTag("phototools_grading_conserve_badge"),
                )
            }
        } else {
            null
        },
        modifier = Modifier.testTag("phototools_accordion_look_grading"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .themedEnabledState(colorGradingControlsEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (tm in ToneMapperCurve.entries) {
                    ThemedChip(
                        selected = cinematicLook.toneMapper == tm,
                        enabled = colorGradingControlsEnabled,
                        onClick = {
                            if (colorGradingControlsEnabled) {
                                host.auroraWeather.updateCinematicLook(cinematicLook.copy(toneMapper = tm))
                            }
                        },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_phototools_tone, stringResource(tm.labelRes()))) },
                        modifier = Modifier.testTag("phototools_tone_${tm.name.lowercase()}"),
                    )
                }
            }
            val evUnitTemplate = stringResource(FeatureWorldToolsR.string.world_phototools_unit_ev)
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_exposure_label),
                value = cinematicLook.exposureEv,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(exposureEv = it))
                    }
                },
                valueRange = -2.0f..2.0f,
                enabled = colorGradingControlsEnabled,
                valueFormatter = { v -> LocaleFormatters.formatSignedDecimal(v, decimals = 2, template = evUnitTemplate) },
                sliderModifier = Modifier.testTag("phototools_exposure"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_contrast_label),
                value = cinematicLook.contrast,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(contrast = it))
                    }
                },
                valueRange = 0.5f..1.6f,
                enabled = colorGradingControlsEnabled,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_contrast"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_saturation_label),
                value = cinematicLook.saturation,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(saturation = it))
                    }
                },
                valueRange = 0f..1.8f,
                enabled = colorGradingControlsEnabled,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_saturation"),
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_phototools_white_balance),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_temperature),
                value = cinematicLook.temperature,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(temperature = it))
                    }
                },
                valueRange = -1f..1f,
                enabled = colorGradingControlsEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_temperature"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_tint),
                value = cinematicLook.tint,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(tint = it))
                    }
                },
                valueRange = -1f..1f,
                enabled = colorGradingControlsEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_tint"),
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_phototools_three_way_color_grading),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_shadows),
                value = cinematicLook.shadowsBalance,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(shadowsBalance = it))
                    }
                },
                valueRange = -1f..1f,
                enabled = colorGradingControlsEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_shadows"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_midtones),
                value = cinematicLook.midtonesBalance,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(midtonesBalance = it))
                    }
                },
                valueRange = -1f..1f,
                enabled = colorGradingControlsEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_midtones"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_highlights),
                value = cinematicLook.highlightsBalance,
                onValueChange = {
                    if (colorGradingControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(highlightsBalance = it))
                    }
                },
                valueRange = -1f..1f,
                enabled = colorGradingControlsEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_highlights"),
            )
        }
        Text(
            text = stringResource(FeatureWorldToolsR.string.world_phototools_saved_looks),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        AdaptiveInputActionRow(
            input = { fieldModifier ->
                ThemedTextField(
                    value = lookPresetName,
                    onValueChange = { onLookPresetNameChange(it.take(SavedLookPreset.MAX_NAME_LENGTH)) },
                    label = { Text(stringResource(FeatureWorldToolsR.string.world_phototools_look_name)) },
                    singleLine = true,
                    modifier = fieldModifier
                        .worldTextInputFocus(host.worldInput)
                        .testTag("phototools_look_name_input"),
                )
            },
            action = { buttonModifier ->
                ThemedButton(
                    onClick = {
                        host.auroraWeather.saveCurrentLookPreset(lookPresetName)
                        onLookPresetNameChange("")
                    },
                    enabled = lookPresetName.isNotBlank(),
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_save_look_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_phototools_save_look))
                }
            },
        )
        for (preset in savedLookPresets) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedChip(
                    label = preset.name,
                    selected = cinematicLook == preset.settings,
                    enabled = optionalPostFxControlsEnabled,
                    onClick = {
                        if (optionalPostFxControlsEnabled) {
                            host.auroraWeather.applySavedLookPreset(preset)
                        }
                    },
                    modifier =
                    Modifier
                        .weight(1f)
                        .testTag("phototools_saved_look_${preset.id}"),
                )
                ThemedEntityIconButton(
                    actionLabel = stringResource(FeatureWorldToolsR.string.world_phototools_delete_look),
                    entityName = preset.name,
                    icon = LinkpointIcons.Action.Trash,
                    iconSize = 18.dp,
                    onClick = { onRequestDeleteSavedLook(preset) },
                    modifier = Modifier.testTag("phototools_delete_look_${preset.id}"),
                )
            }
        }
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_dof_bokeh_title),
        expanded = "look_dof" in expandedAccordions,
        onToggle = { onToggleAccordion("look_dof") },
        hasActiveOverride = cinematicLook.dofEnabled,
        activeBadgeTestTag = "phototools_accordion_active_look_dof",
        headerAccessory = conserveBadgeLabel?.let { label ->
            {
                BackendCapabilityBadge(
                    label = label,
                    modifier = Modifier.testTag("phototools_dof_conserve_badge"),
                )
            }
        },
        modifier = Modifier.testTag("phototools_accordion_look_dof"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .themedEnabledState(optionalPostFxControlsEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.world_phototools_dof_bokeh_title),
                summary = stringResource(FeatureWorldToolsR.string.phototools_dof_summary),
                checked = cinematicLook.dofEnabled,
                enabled = optionalPostFxControlsEnabled,
                onCheckedChange = {
                    if (optionalPostFxControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(dofEnabled = it))
                    }
                },
                modifier = Modifier.testTag("phototools_dof_switch"),
            )
            if (cinematicLook.dofEnabled) {
                PhototoolsDofControls(
                    cinematicLook = cinematicLook,
                    liveDofFocusDistanceMeters = liveDofFocusDistanceMeters,
                    liveDofFocusDistanceMetersFlow = liveDofFocusDistanceMetersFlow,
                    enabled = optionalPostFxControlsEnabled,
                    onUpdateLook = {
                        if (optionalPostFxControlsEnabled) {
                            host.auroraWeather.updateCinematicLook(it)
                        }
                    },
                    tapFocusPickMode = tapFocusPickMode,
                    onToggleTapFocusPickMode = onToggleTapFocusPickMode,
                    onSelectTapFocusCaptureSlot = onSelectTapFocusCaptureSlot,
                )
            }
        }
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_vignette_title),
        expanded = "look_vignette" in expandedAccordions,
        onToggle = { onToggleAccordion("look_vignette") },
        hasActiveOverride = cinematicLook.vignetteEnabled,
        activeBadgeTestTag = "phototools_accordion_active_look_vignette",
        headerAccessory = conserveBadgeLabel?.let { label ->
            {
                BackendCapabilityBadge(
                    label = label,
                    modifier = Modifier.testTag("phototools_vignette_conserve_badge"),
                )
            }
        },
        modifier = Modifier.testTag("phototools_accordion_look_vignette"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .themedEnabledState(optionalPostFxControlsEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            PhototoolsLensVignetteControls(
                cinematicLook = cinematicLook,
                offscreenPostEnabled = optionalPostFxControlsEnabled,
                onUpdateCinematicLook = {
                    if (optionalPostFxControlsEnabled) {
                        host.auroraWeather.updateCinematicLook(it)
                    }
                },
            )
        }
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_studio_portrait_backdrop),
        expanded = "look_studio" in expandedAccordions,
        onToggle = { onToggleAccordion("look_studio") },
        hasActiveOverride =
        cinematicLook.isolateSelfOnly ||
            cinematicLook.studioBackdrop != StudioBackdropMode.WORLD ||
            cinematicLook.studioLight.enabled ||
            !renderAttachedLights ||
            maxLocalLights != RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
        activeBadgeTestTag = "phototools_accordion_active_look_studio",
        modifier = Modifier.testTag("phototools_accordion_look_studio"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(studioControlsEnabled)
                .testTag("phototools_studio_portrait_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.world_phototools_isolate_self_title),
                summary = stringResource(FeatureWorldToolsR.string.world_phototools_isolate_self_summary),
                checked = cinematicLook.isolateSelfOnly,
                enabled = studioControlsEnabled,
                onCheckedChange = {
                    if (!envLockedByRlva) {
                        host.auroraWeather.updateCinematicLook(cinematicLook.copy(isolateSelfOnly = it))
                    }
                },
                modifier = Modifier.testTag("phototools_isolate_self"),
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (backdrop in StudioBackdropMode.entries) {
                    ThemedChip(
                        selected = cinematicLook.studioBackdrop == backdrop,
                        enabled = studioControlsEnabled,
                        onClick = {
                            if (envLockedByRlva) return@ThemedChip
                            if (onSelectStudioBackdrop != null) {
                                onSelectStudioBackdrop(backdrop)
                            } else {
                                host.auroraWeather.updateCinematicLook(
                                    CameraPassthroughPolicy.resolveBackdropSelection(
                                        current = cinematicLook,
                                        backdrop = backdrop,
                                        hasExplicitObjectIsolation = host.renderDebugFilter.value.isolatedLocalId != null,
                                    ),
                                )
                            }
                        },
                        label = { Text(stringResource(backdrop.labelRes())) },
                        modifier = Modifier.testTag("phototools_backdrop_${backdrop.name.lowercase()}"),
                    )
                }
            }
            if (cameraPassthroughState.active) {
                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                    val lensLabelRes = if (cameraPassthroughState.lens == CameraPassthroughLens.FRONT) {
                        FeatureWorldToolsR.string.world_phototools_passthrough_switch_camera_front
                    } else {
                        FeatureWorldToolsR.string.world_phototools_passthrough_switch_camera_rear
                    }
                    ThemedChip(
                        label = stringResource(lensLabelRes),
                        enabled = studioControlsEnabled,
                        onClick = { if (!envLockedByRlva) onToggleCameraPassthroughLens() },
                        modifier = Modifier.testTag("phototools_passthrough_switch_camera"),
                    )
                    if (cameraPassthroughState.isArCoreActive) {
                        ThemedChip(
                            label = stringResource(FeatureWorldToolsR.string.world_phototools_arcore_reset_anchor),
                            enabled = studioControlsEnabled,
                            onClick = { if (!envLockedByRlva) onResetArCoreAnchor() },
                            modifier = Modifier.testTag("phototools_arcore_reset_anchor"),
                        )
                    } else {
                        ThemedChip(
                            label = stringResource(FeatureWorldToolsR.string.world_phototools_passthrough_recenter),
                            enabled = studioControlsEnabled,
                            onClick = { if (!envLockedByRlva) onRecenterCameraPassthrough() },
                            modifier = Modifier.testTag("phototools_passthrough_recenter"),
                        )
                    }
                }
                if (cameraPassthroughState.isArCoreActive) {
                    ThemedSwitchRow(
                        title = stringResource(FeatureWorldToolsR.string.world_phototools_arcore_live_light_match),
                        summary = stringResource(FeatureWorldToolsR.string.world_phototools_arcore_live_light_match_summary),
                        checked = cameraPassthroughState.liveLightMatchEnabled,
                        enabled = studioControlsEnabled,
                        onCheckedChange = { if (!envLockedByRlva) onToggleLiveLightMatch() },
                        modifier = Modifier.testTag("phototools_arcore_live_light_match"),
                    )
                }
                Text(
                    text = stringResource(
                        if (cameraPassthroughState.isArCoreActive) {
                            FeatureWorldToolsR.string.world_phototools_arcore_hint
                        } else {
                            FeatureWorldToolsR.string.world_phototools_passthrough_hint
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("phototools_passthrough_hint"),
                )
            }
            if (!cameraPassthroughNotice.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = cameraPassthroughNotice,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("phototools_passthrough_notice"),
                )
            }
            PhototoolsStudioLightRigSection(
                studioLight = cinematicLook.studioLight,
                thermalCapActive = studioLightThermalCapActive,
                enabled = studioControlsEnabled,
                onStudioLightChange = { updatedRig ->
                    if (!envLockedByRlva) {
                        host.auroraWeather.updateCinematicLook(
                            cinematicLook.copy(studioLight = updatedRig),
                        )
                    }
                },
            )
            PhototoolsSceneLightsSection(
                renderAttachedLights = renderAttachedLights,
                maxLocalLights = maxLocalLights,
                effectsBudgetTier = effectsBudgetTier,
                controlCap = controlCap,
                governorBudget = governorBudget,
                onRenderAttachedLightsChange = host::setRenderAttachedLights,
                onMaxLocalLightsChange = host::setMaxLocalLights,
            )
        }
    }
    PhototoolsQualityOverridesAccordion(
        host = host,
        drawDistanceMeters = drawDistanceMeters,
        lodFactor = lodFactor,
        antiAliasingMode = antiAliasingMode,
        ssaoQuality = ssaoQuality,
        ssrEnabled = ssrEnabled,
        dynamicSkyIbl = dynamicSkyIbl,
        dofEnabled = cinematicLook.dofEnabled,
        controlCap = controlCap,
        governorBudget = governorBudget,
        expanded = "look_quality" in expandedAccordions,
        onToggle = { onToggleAccordion("look_quality") },
    )
}

@Composable
private fun PhototoolsLookTabHeader(
    host: ViewerHost,
    backendCapability: PhototoolsBackendCapability,
    liveSplitAvailability: LiveSplitWipeAvailability,
    currentFilterLabel: String,
    statusBadgeLabel: String?,
    envLockedByRlva: Boolean,
    offscreenPostEnabled: Boolean,
    snackbarHostState: SnackbarHostState?,
    snackbarScope: CoroutineScope,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(
                title = stringResource(FeatureWorldToolsR.string.world_phototools_cinematic_look_studio),
                modifier = Modifier.weight(1f, fill = false),
            )
            statusBadgeLabel?.let {
                BackendCapabilityBadge(
                    label = it,
                    modifier = Modifier.testTag("phototools_look_status_badge"),
                )
            }
        }
        FeatureWorldToolsHostBridge.modals.PhototoolsLookCompareBarHost(
            host = host,
            backendCapability = backendCapability,
            liveSplitAvailability = liveSplitAvailability,
            currentFilterLabel = currentFilterLabel,
            snackbarHostState = snackbarHostState,
            snackbarScope = snackbarScope,
        )
    }
    if (envLockedByRlva) {
        ThemedInlineStatusBanner(
            message = stringResource(UiComponentsR.string.world_phototools_sky_env_locked_rlva),
            tone = StatusBadgeTone.WARNING,
            icon = LinkpointIcons.Status.Info,
            modifier = Modifier.testTag("phototools_look_rlva_env_locked"),
        )
    }
    if (!backendCapability.colorGradingEnabled || !backendCapability.optionalPostFxEnabled || !offscreenPostEnabled) {
        Text(
            text = phototoolsOffscreenDisabledNotice(backendCapability),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("phototools_offscreen_disabled_note"),
        )
    }
}

@Composable
private fun PhototoolsSceneLightsSection(
    renderAttachedLights: Boolean,
    maxLocalLights: Int,
    effectsBudgetTier: EffectsBudgetTier,
    controlCap: GraphicsControlCapabilities,
    governorBudget: AdaptiveFrameGovernor.BudgetSnapshot,
    onRenderAttachedLightsChange: (Boolean) -> Unit,
    onMaxLocalLightsChange: (Int) -> Unit,
) {
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_phototools_scene_lights_title))
    ThemedSwitchRow(
        title = stringResource(FeatureWorldToolsR.string.settings_graphics_render_attached_lights_title),
        summary = stringResource(FeatureWorldToolsR.string.settings_graphics_render_attached_lights_summary),
        checked = renderAttachedLights,
        onCheckedChange = onRenderAttachedLightsChange,
        modifier = Modifier.testTag("phototools_render_attached_lights_toggle"),
    )
    val clampedMaxLocalLights = RenderSettingBounds.clampMaxLocalLights(maxLocalLights)
    val autoLabel = stringResource(FeatureWorldToolsR.string.settings_graphics_max_local_lights_auto)
    val offLabel = stringResource(FeatureWorldToolsR.string.settings_graphics_max_local_lights_off)
    val localLightsState = controlCap.resolveLocalLightsControlState(
        effectsBudgetTier = effectsBudgetTier,
        userMaxLocalLights = clampedMaxLocalLights,
        localLightScale = governorBudget.localLightScale,
    )
    val currentMaxLocalLightsTargetLabel = when (clampedMaxLocalLights) {
        RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO -> autoLabel
        RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> offLabel
        else -> LocaleFormatters.formatInteger(clampedMaxLocalLights)
    }
    val maxLocalLightsBadgeLabel = localLightsState.badgeKey?.localizedLabel()
    val maxLocalLightsEffectiveLabel = if (localLightsState.isCapped) {
        stringResource(
            UiComponentsR.string.settings_graphics_slider_effective_value,
            currentMaxLocalLightsTargetLabel,
            LocaleFormatters.formatInteger(localLightsState.effectiveMaxLocalLights),
        )
    } else {
        null
    }
    ThemedLabeledSlider(
        label = stringResource(FeatureWorldToolsR.string.settings_graphics_max_local_lights_label),
        summary = stringResource(FeatureWorldToolsR.string.settings_graphics_max_local_lights_summary),
        value = clampedMaxLocalLights.toFloat(),
        onValueChange = { onMaxLocalLightsChange(it.roundToInt()) },
        valueRange = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO.toFloat()..RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS.toFloat(),
        steps = RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS - RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO - 1,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v ->
            val mapped = RenderSettingBounds.clampMaxLocalLights(v.roundToInt())
            if (mapped == clampedMaxLocalLights && maxLocalLightsEffectiveLabel != null) {
                maxLocalLightsEffectiveLabel
            } else {
                when (mapped) {
                    RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO -> autoLabel
                    RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> offLabel
                    else -> LocaleFormatters.formatInteger(mapped)
                }
            }
        },
        titleAccessory = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                maxLocalLightsBadgeLabel?.let { badgeLabel ->
                    BackendCapabilityBadge(
                        label = badgeLabel,
                        mergeSemantics = true,
                        modifier = Modifier.testTag("phototools_max_local_lights_cap_badge"),
                    )
                }
                ThemedChip(
                    selected = clampedMaxLocalLights == RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
                    onClick = { onMaxLocalLightsChange(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO) },
                    label = { Text(autoLabel) },
                    modifier = Modifier.testTag("phototools_max_local_lights_auto_chip"),
                )
            }
        },
        sliderModifier = Modifier.testTag("phototools_max_local_lights_slider"),
    )
}

@Composable
private fun PhototoolsQualityOverridesAccordion(
    host: ViewerHost,
    drawDistanceMeters: Float,
    lodFactor: Float,
    antiAliasingMode: AntiAliasingMode,
    ssaoQuality: SsaoQuality,
    ssrEnabled: Boolean,
    dynamicSkyIbl: Boolean,
    dofEnabled: Boolean,
    controlCap: GraphicsControlCapabilities,
    governorBudget: AdaptiveFrameGovernor.BudgetSnapshot,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val clampedDrawDistance = drawDistanceMeters.coerceIn(
        RenderSettingBounds.MIN_DRAW_DISTANCE_METERS,
        RenderSettingBounds.MAX_DRAW_DISTANCE_METERS,
    )
    val clampedLodFactor = lodFactor.coerceIn(
        RenderSettingBounds.MIN_LOD_FACTOR,
        RenderSettingBounds.MAX_LOD_FACTOR,
    )
    val drawDistanceOverridden = abs(clampedDrawDistance - RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS) > 0.5f
    val lodFactorOverridden = abs(clampedLodFactor - RenderSettingBounds.DEFAULT_LOD_FACTOR) > 0.01f
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_quality_overrides),
        expanded = expanded,
        onToggle = onToggle,
        hasActiveOverride =
        drawDistanceOverridden ||
            lodFactorOverridden ||
            antiAliasingMode != AntiAliasingMode.DEFAULT ||
            ssaoQuality != SsaoQuality.DEFAULT ||
            ssrEnabled,
        activeBadgeTestTag = "phototools_accordion_active_look_quality",
        headerAccessory =
        controlCap.ssaoBadgeKey?.let { badgeKey ->
            { BackendCapabilityBadge(badgeKey.localizedLabel()) }
        },
        modifier = Modifier.testTag("phototools_accordion_look_quality"),
    ) {
        val resetLabel = stringResource(FeatureWorldToolsR.string.world_quick_prefs_edit_reset)
        val effectiveDrawDistance = controlCap.effectiveDrawDistanceMeters(
            rawDrawDistanceMeters = clampedDrawDistance,
            drawDistanceScale = governorBudget.drawDistanceScale,
        )
        val drawDistanceScaledDown = effectiveDrawDistance < clampedDrawDistance - 0.5f
        val drawDistanceBadgeLabel = controlCap.sliderGovernorBadgeKey(drawDistanceScaledDown)?.localizedLabel()
        val drawDistanceEffectiveLabel = if (drawDistanceScaledDown) {
            stringResource(
                UiComponentsR.string.settings_graphics_slider_effective_value,
                "${LocaleFormatters.formatInteger(clampedDrawDistance.roundToInt())} m",
                "${LocaleFormatters.formatInteger(effectiveDrawDistance.roundToInt())} m",
            )
        } else {
            null
        }
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.settings_graphics_draw_distance_label),
            value = clampedDrawDistance,
            onValueChange = { raw ->
                val snapped = (
                    (raw / PHOTOTOOLS_DRAW_DISTANCE_STEP_METERS).roundToInt() *
                        PHOTOTOOLS_DRAW_DISTANCE_STEP_METERS
                    )
                    .coerceIn(
                        RenderSettingBounds.MIN_DRAW_DISTANCE_METERS,
                        RenderSettingBounds.MAX_DRAW_DISTANCE_METERS,
                    )
                host.setDrawDistanceMeters(snapped)
            },
            valueRange = RenderSettingBounds.MIN_DRAW_DISTANCE_METERS..RenderSettingBounds.MAX_DRAW_DISTANCE_METERS,
            steps = PHOTOTOOLS_DRAW_DISTANCE_STEPS,
            unit = SliderValueUnit.METERS,
            valueFormatter = { v ->
                if (drawDistanceEffectiveLabel != null && abs(v - clampedDrawDistance) < 0.5f) {
                    drawDistanceEffectiveLabel
                } else {
                    "${LocaleFormatters.formatInteger(v.roundToInt())} m"
                }
            },
            titleAccessory = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    drawDistanceBadgeLabel?.let { badgeLabel ->
                        BackendCapabilityBadge(
                            label = badgeLabel,
                            mergeSemantics = true,
                            modifier = Modifier.testTag("phototools_draw_distance_governor_badge"),
                        )
                    }
                    ThemedActionChip(
                        onClick = { host.setDrawDistanceMeters(RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS) },
                        label = { Text(resetLabel) },
                        modifier = Modifier.testTag("phototools_draw_distance_reset"),
                    )
                }
            },
            sliderModifier = Modifier.testTag("phototools_draw_distance_slider"),
        )
        val effectiveLodFactor = controlCap.effectiveLodFactor(
            rawLodFactor = clampedLodFactor,
            lodScaleMultiplier = governorBudget.lodScaleMultiplier,
        )
        val lodScaledDown = effectiveLodFactor < clampedLodFactor - 0.01f
        val lodBadgeLabel = controlCap.sliderGovernorBadgeKey(lodScaledDown)?.localizedLabel()
        val lodEffectiveLabel = if (lodScaledDown) {
            stringResource(
                UiComponentsR.string.settings_graphics_slider_effective_value,
                LocaleFormatters.formatMultiplier(clampedLodFactor),
                LocaleFormatters.formatMultiplier(effectiveLodFactor),
            )
        } else {
            null
        }
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_quick_prefs_catalog_item_mesh_lod_factor),
            value = clampedLodFactor,
            onValueChange = { raw ->
                val snapped = ((raw / PHOTOTOOLS_LOD_FACTOR_STEP).roundToInt() * PHOTOTOOLS_LOD_FACTOR_STEP)
                    .coerceIn(RenderSettingBounds.MIN_LOD_FACTOR, RenderSettingBounds.MAX_LOD_FACTOR)
                host.setLodFactor(snapped)
            },
            valueRange = RenderSettingBounds.MIN_LOD_FACTOR..RenderSettingBounds.MAX_LOD_FACTOR,
            steps = PHOTOTOOLS_LOD_FACTOR_STEPS,
            unit = SliderValueUnit.MULTIPLIER,
            valueFormatter = { v ->
                if (lodEffectiveLabel != null && abs(v - clampedLodFactor) < 0.01f) {
                    lodEffectiveLabel
                } else {
                    LocaleFormatters.formatMultiplier(v)
                }
            },
            titleAccessory = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    lodBadgeLabel?.let { badgeLabel ->
                        BackendCapabilityBadge(
                            label = badgeLabel,
                            mergeSemantics = true,
                            modifier = Modifier.testTag("phototools_lod_factor_governor_badge"),
                        )
                    }
                    ThemedActionChip(
                        onClick = { host.setLodFactor(RenderSettingBounds.DEFAULT_LOD_FACTOR) },
                        label = { Text(resetLabel) },
                        modifier = Modifier.testTag("phototools_lod_factor_reset"),
                    )
                }
            },
            sliderModifier = Modifier.testTag("phototools_lod_factor_slider"),
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        controlCap.phototoolsQualityNoteKey?.let { noteKey ->
            Text(
                text = stringResource(
                    when (noteKey) {
                        PhototoolsQualityNoteKey.UNSUPPORTED_ES2 -> FeatureWorldToolsR.string.world_phototools_quality_es2_note
                        PhototoolsQualityNoteKey.GLES -> FeatureWorldToolsR.string.world_phototools_quality_gles_note
                        PhototoolsQualityNoteKey.BATTERY_SAVER -> FeatureWorldToolsR.string.world_phototools_quality_battery_saver_note
                        PhototoolsQualityNoteKey.THERMAL_THROTTLING -> FeatureWorldToolsR.string.world_phototools_quality_thermal_note
                        PhototoolsQualityNoteKey.CONSTRAINED_TIER -> FeatureWorldToolsR.string.settings_graphics_phototools_quality_constrained_note
                        PhototoolsQualityNoteKey.GOVERNOR_CONSERVE -> FeatureWorldToolsR.string.world_phototools_quality_governor_conserve_note
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_quality_overrides_note"),
            )
        }
        val depthPostFxActive = controlCap.isGles3DepthPostFxActive(
            ssaoQuality = ssaoQuality,
            ssrEnabled = ssrEnabled,
            dynamicSkyIbl = dynamicSkyIbl,
            dofEnabled = dofEnabled,
        )
        val aaSummaryKey = controlCap.antiAliasingSummaryKey(depthPostFxActive)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_phototools_quality_aa_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                val spatialUpscalingActive = controlCap.isFilamentSpatialUpscalingActive(dynamicResolution)
                val effectiveAaMode = controlCap.effectiveAntiAliasingMode(
                    rawMode = antiAliasingMode,
                    spatialUpscalingActive = spatialUpscalingActive,
                    depthPostFxActive = depthPostFxActive,
                )
                for (mode in AntiAliasingMode.entries) {
                    ThemedChip(
                        selected = effectiveAaMode == mode,
                        enabled = controlCap.isAntiAliasingModeEnabled(
                            mode = mode,
                            spatialUpscalingActive = spatialUpscalingActive,
                            depthPostFxActive = depthPostFxActive,
                        ),
                        onClick = { host.setAntiAliasingMode(mode) },
                        label = { Text(stringResource(mode.shortLabelRes)) },
                        modifier = Modifier.testTag("phototools_aa_${mode.key}"),
                    )
                }
            }
            if (aaSummaryKey == AntiAliasingSummaryKey.GLES3_DEPTH_POSTFX_FALLBACK) {
                Text(
                    text = stringResource(antiAliasingSummaryRes(aaSummaryKey)),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("phototools_aa_gles3_depth_fallback_note"),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(controlCap.postProcessingQualityEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_phototools_quality_ssao_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                val effectiveSsao = controlCap.effectiveSsaoQuality(ssaoQuality)
                for (quality in SsaoQuality.entries) {
                    ThemedChip(
                        selected = effectiveSsao == quality,
                        enabled = controlCap.ssaoEnabled,
                        onClick = { host.setSsaoQuality(quality) },
                        label = { Text(stringResource(quality.shortLabelRes)) },
                        modifier = Modifier.testTag("phototools_ssao_${quality.key}"),
                    )
                }
            }
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.world_phototools_quality_ssr_title),
                summary = stringResource(
                    when (controlCap.ssrSummaryKey(ssrEnabled, dynamicSkyIbl)) {
                        SsrSummaryKey.UNSUPPORTED_ES2 -> FeatureWorldToolsR.string.settings_graphics_ssr_summary_gles

                        SsrSummaryKey.BATTERY_SAVER -> FeatureWorldToolsR.string.settings_graphics_ssr_summary_battery_saver

                        SsrSummaryKey.THERMAL_THROTTLING -> FeatureWorldToolsR.string.settings_graphics_ssr_summary_thermal

                        SsrSummaryKey.CONSTRAINED_TIER -> FeatureWorldToolsR.string.settings_graphics_ssr_summary_constrained

                        SsrSummaryKey.GOVERNOR_CONSERVE -> FeatureWorldToolsR.string.settings_graphics_ssr_summary_governor_conserve

                        SsrSummaryKey.NEEDS_IBL -> FeatureWorldToolsR.string.world_phototools_quality_ssr_summary

                        SsrSummaryKey.ENABLED,
                        SsrSummaryKey.DISABLED,
                        -> FeatureWorldToolsR.string.world_phototools_quality_ssr_summary
                    },
                ),
                checked = controlCap.effectiveSsrChecked(ssrEnabled, dynamicSkyIbl),
                enabled = controlCap.isSsrEnabled(dynamicSkyIbl),
                onCheckedChange = { host.setSsrEnabled(it) },
                modifier = Modifier.testTag("phototools_ssr_switch"),
            )
        }
    }
}

private const val PHOTOTOOLS_DRAW_DISTANCE_STEP_METERS: Float = 8f
private val PHOTOTOOLS_DRAW_DISTANCE_STEPS: Int =
    (
        (RenderSettingBounds.MAX_DRAW_DISTANCE_METERS - RenderSettingBounds.MIN_DRAW_DISTANCE_METERS) /
            PHOTOTOOLS_DRAW_DISTANCE_STEP_METERS
        ).roundToInt() - 1
private const val PHOTOTOOLS_LOD_FACTOR_STEP: Float = 0.25f
private val PHOTOTOOLS_LOD_FACTOR_STEPS: Int =
    (
        (RenderSettingBounds.MAX_LOD_FACTOR - RenderSettingBounds.MIN_LOD_FACTOR) /
            PHOTOTOOLS_LOD_FACTOR_STEP
        ).roundToInt() - 1

@Composable
private fun phototoolsOffscreenDisabledNotice(backendCapability: PhototoolsBackendCapability): String = when (backendCapability.mode) {
    PhototoolsCapabilityMode.BATTERY_SAVER -> {
        stringResource(FeatureWorldToolsR.string.phototools_offscreen_disabled_battery_saver)
    }

    PhototoolsCapabilityMode.THERMAL_THROTTLING -> {
        stringResource(FeatureWorldToolsR.string.phototools_offscreen_disabled_thermal)
    }

    PhototoolsCapabilityMode.THERMAL_PRE_THROTTLE -> {
        stringResource(FeatureWorldToolsR.string.phototools_offscreen_disabled_thermal_pre_throttle)
    }

    PhototoolsCapabilityMode.CONSTRAINED_TIER -> {
        stringResource(FeatureWorldToolsR.string.phototools_offscreen_disabled_constrained)
    }

    PhototoolsCapabilityMode.GOVERNOR_CONSERVE -> {
        if (backendCapability.colorGradingEnabled) {
            stringResource(FeatureWorldToolsR.string.phototools_offscreen_disabled_governor_conserve_filament)
        } else {
            stringResource(FeatureWorldToolsR.string.phototools_offscreen_disabled_governor_conserve_gles)
        }
    }

    PhototoolsCapabilityMode.GLES2_DIRECT,
    PhototoolsCapabilityMode.FILAMENT_FULL,
    PhototoolsCapabilityMode.GLES3_FULL,
    -> {
        stringResource(FeatureWorldToolsR.string.phototools_offscreen_disabled_es2)
    }
}

@Composable
fun PhototoolsLensVignetteControls(
    cinematicLook: CinematicLookSettings,
    offscreenPostEnabled: Boolean,
    onUpdateCinematicLook: (CinematicLookSettings) -> Unit,
) {
    ThemedSwitchRow(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_vignette_title),
        summary = stringResource(FeatureWorldToolsR.string.world_phototools_vignette_summary),
        checked = cinematicLook.vignetteEnabled,
        enabled = offscreenPostEnabled,
        onCheckedChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteEnabled = it)) },
        modifier = Modifier.testTag("phototools_vignette_switch"),
    )
    if (cinematicLook.vignetteEnabled) {
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_vignette_midpoint),
            value = cinematicLook.vignetteMidPoint,
            onValueChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteMidPoint = it)) },
            valueRange = 0.0f..1.0f,
            enabled = offscreenPostEnabled,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_vignette_midpoint"),
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_vignette_roundness),
            value = cinematicLook.vignetteRoundness,
            onValueChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteRoundness = it)) },
            valueRange = 0.0f..1.0f,
            enabled = offscreenPostEnabled,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_vignette_roundness"),
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_vignette_feather),
            value = cinematicLook.vignetteFeather,
            onValueChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteFeather = it)) },
            valueRange = 0.05f..1.0f,
            enabled = offscreenPostEnabled,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_vignette_feather"),
        )
    }
}
