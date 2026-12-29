package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.StudioLightPlacement
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedPrimaryInk
import app.linkpoint.viewer.theme.resolveFrostedSecondaryInk
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughPolicy
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.SsaoQuality
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

@Composable
internal fun PhototoolsLookTabContent(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
    backendCapability: PhototoolsBackendCapability,
    offscreenPostEnabled: Boolean,
    liveSplitAvailability: LiveSplitWipeAvailability,
    lookPresetName: String,
    onLookPresetNameChange: (String) -> Unit,
    studioLightThermalCapActive: Boolean,
    liveDofFocusDistanceMeters: Float?,
    liveDofFocusDistanceMetersFlow: StateFlow<Float>?,
    cameraPassthroughState: CameraPassthroughState,
    cameraPassthroughNotice: String?,
    onSelectStudioBackdrop: ((StudioBackdropMode) -> Unit)?,
    onToggleCameraPassthroughLens: () -> Unit,
    onRecenterCameraPassthrough: () -> Unit,
    onToggleLiveLightMatch: () -> Unit,
    onResetArCoreAnchor: () -> Unit,
    expandedAccordions: Set<String> = emptySet(),
    onToggleAccordion: (String) -> Unit = {},
) {
    val cinematicLook by host.cinematicLook.collectAsStateWithLifecycle()
    val savedLookPresets by host.savedLookPresets.collectAsStateWithLifecycle()
    val dynamicSkyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    val backendCap = controlCap.backend
    val cs = MaterialTheme.colorScheme
    val currentFilterLabel = stringResource(cinematicLook.lookFilter.labelRes())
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
                title = stringResource(R.string.world_phototools_cinematic_look_studio),
                modifier = Modifier.weight(1f, fill = false),
            )
            backendCap.cinematicLookBadge?.let { BackendCapabilityBadge(it) }
        }
        PhototoolsLookCompareBarHost(
            host = host,
            backendCapability = backendCapability,
            liveSplitAvailability = liveSplitAvailability,
            currentFilterLabel = currentFilterLabel,
        )
    }
    if (!offscreenPostEnabled) {
        val disabledReason =
            when (backendCapability.mode) {
                PhototoolsCapabilityMode.BATTERY_SAVER -> {
                    stringResource(R.string.phototools_offscreen_disabled_battery_saver)
                }

                PhototoolsCapabilityMode.THERMAL_THROTTLING -> {
                    stringResource(R.string.phototools_offscreen_disabled_thermal)
                }

                else -> {
                    stringResource(R.string.phototools_offscreen_disabled_es2)
                }
            }
        Text(
            text = disabledReason,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("phototools_offscreen_disabled_note"),
        )
    }
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .themedEnabledState(offscreenPostEnabled),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (filter in PhotoLookFilter.entries) {
                ThemedChip(
                    selected = cinematicLook.lookFilter == filter,
                    enabled = offscreenPostEnabled,
                    onClick = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(lookFilter = filter)) },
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
        title = stringResource(R.string.world_phototools_accordion_color_grading),
        expanded = "look_grading" in expandedAccordions,
        onToggle = { onToggleAccordion("look_grading") },
        hasActiveOverride = gradingOverride,
        activeBadgeTestTag = "phototools_accordion_active_look_grading",
        modifier = Modifier.testTag("phototools_accordion_look_grading"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .themedEnabledState(offscreenPostEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (tm in ToneMapperCurve.entries) {
                    ThemedChip(
                        selected = cinematicLook.toneMapper == tm,
                        enabled = offscreenPostEnabled,
                        onClick = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(toneMapper = tm)) },
                        label = { Text(stringResource(R.string.world_phototools_tone, stringResource(tm.labelRes()))) },
                        modifier = Modifier.testTag("phototools_tone_${tm.name.lowercase()}"),
                    )
                }
            }
            val evUnitTemplate = stringResource(R.string.world_phototools_unit_ev)
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_exposure_label),
                value = cinematicLook.exposureEv,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(exposureEv = it)) },
                valueRange = -2.0f..2.0f,
                enabled = offscreenPostEnabled,
                valueFormatter = { v -> LocaleFormatters.formatSignedDecimal(v, decimals = 2, template = evUnitTemplate) },
                sliderModifier = Modifier.testTag("phototools_exposure"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_contrast_label),
                value = cinematicLook.contrast,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(contrast = it)) },
                valueRange = 0.5f..1.6f,
                enabled = offscreenPostEnabled,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_contrast"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_saturation_label),
                value = cinematicLook.saturation,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(saturation = it)) },
                valueRange = 0f..1.8f,
                enabled = offscreenPostEnabled,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_saturation"),
            )
            Text(
                text = stringResource(R.string.world_phototools_white_balance),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_temperature),
                value = cinematicLook.temperature,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(temperature = it)) },
                valueRange = -1f..1f,
                enabled = offscreenPostEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_temperature"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_tint),
                value = cinematicLook.tint,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(tint = it)) },
                valueRange = -1f..1f,
                enabled = offscreenPostEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_tint"),
            )
            Text(
                text = stringResource(R.string.world_phototools_three_way_color_grading),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_shadows),
                value = cinematicLook.shadowsBalance,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(shadowsBalance = it)) },
                valueRange = -1f..1f,
                enabled = offscreenPostEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_shadows"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_midtones),
                value = cinematicLook.midtonesBalance,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(midtonesBalance = it)) },
                valueRange = -1f..1f,
                enabled = offscreenPostEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_midtones"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_highlights),
                value = cinematicLook.highlightsBalance,
                onValueChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(highlightsBalance = it)) },
                valueRange = -1f..1f,
                enabled = offscreenPostEnabled,
                valueFormatter = { v -> formatSignedPercent(v) },
                sliderModifier = Modifier.testTag("phototools_highlights"),
            )
        }
        Text(
            text = stringResource(R.string.world_phototools_saved_looks),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = lookPresetName,
                onValueChange = { onLookPresetNameChange(it.take(SavedLookPreset.MAX_NAME_LENGTH)) },
                label = { Text(stringResource(R.string.world_phototools_look_name)) },
                singleLine = true,
                modifier =
                Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("phototools_look_name_input"),
            )
            ThemedButton(
                onClick = {
                    host.auroraWeather.saveCurrentLookPreset(lookPresetName)
                    onLookPresetNameChange("")
                },
                enabled = lookPresetName.isNotBlank(),
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("phototools_save_look_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.world_phototools_save_look))
            }
        }
        for (preset in savedLookPresets) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedChip(
                    label = preset.name,
                    selected = cinematicLook == preset.settings,
                    onClick = { host.auroraWeather.applySavedLookPreset(preset) },
                    modifier =
                    Modifier
                        .weight(1f)
                        .testTag("phototools_saved_look_${preset.id}"),
                )
                ThemedEntityIconButton(
                    actionLabel = stringResource(R.string.world_phototools_delete_look),
                    entityName = preset.name,
                    icon = LinkpointIcons.Action.Trash,
                    iconSize = 18.dp,
                    onClick = { host.auroraWeather.deleteSavedLookPreset(preset.id) },
                    modifier = Modifier.testTag("phototools_delete_look_${preset.id}"),
                )
            }
        }
    }
    ThemedAccordionSection(
        title = stringResource(R.string.world_phototools_dof_bokeh_title),
        expanded = "look_dof" in expandedAccordions,
        onToggle = { onToggleAccordion("look_dof") },
        hasActiveOverride = cinematicLook.dofEnabled,
        activeBadgeTestTag = "phototools_accordion_active_look_dof",
        modifier = Modifier.testTag("phototools_accordion_look_dof"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .themedEnabledState(offscreenPostEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.world_phototools_dof_bokeh_title),
                summary = stringResource(R.string.phototools_dof_summary),
                checked = cinematicLook.dofEnabled,
                enabled = offscreenPostEnabled,
                onCheckedChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(dofEnabled = it)) },
                modifier = Modifier.testTag("phototools_dof_switch"),
            )
            if (cinematicLook.dofEnabled) {
                PhototoolsDofControls(
                    cinematicLook = cinematicLook,
                    liveDofFocusDistanceMeters = liveDofFocusDistanceMeters,
                    liveDofFocusDistanceMetersFlow = liveDofFocusDistanceMetersFlow,
                    enabled = offscreenPostEnabled,
                    onUpdateLook = { host.auroraWeather.updateCinematicLook(it) },
                )
            }
        }
    }
    ThemedAccordionSection(
        title = stringResource(R.string.world_phototools_vignette_title),
        expanded = "look_vignette" in expandedAccordions,
        onToggle = { onToggleAccordion("look_vignette") },
        hasActiveOverride = cinematicLook.vignetteEnabled,
        activeBadgeTestTag = "phototools_accordion_active_look_vignette",
        modifier = Modifier.testTag("phototools_accordion_look_vignette"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .themedEnabledState(offscreenPostEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            PhototoolsLensVignetteControls(cinematicLook, offscreenPostEnabled, host.auroraWeather::updateCinematicLook)
        }
    }
    ThemedAccordionSection(
        title = stringResource(R.string.world_phototools_studio_portrait_backdrop),
        expanded = "look_studio" in expandedAccordions,
        onToggle = { onToggleAccordion("look_studio") },
        hasActiveOverride =
        cinematicLook.isolateSelfOnly ||
            cinematicLook.studioBackdrop != StudioBackdropMode.WORLD ||
            cinematicLook.studioLight.enabled,
        activeBadgeTestTag = "phototools_accordion_active_look_studio",
        modifier = Modifier.testTag("phototools_accordion_look_studio"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("phototools_studio_portrait_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.world_phototools_isolate_self_title),
                summary = stringResource(R.string.world_phototools_isolate_self_summary),
                checked = cinematicLook.isolateSelfOnly,
                onCheckedChange = { host.auroraWeather.updateCinematicLook(cinematicLook.copy(isolateSelfOnly = it)) },
                modifier = Modifier.testTag("phototools_isolate_self"),
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (backdrop in StudioBackdropMode.entries) {
                    ThemedChip(
                        selected = cinematicLook.studioBackdrop == backdrop,
                        onClick = {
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
                        R.string.world_phototools_passthrough_switch_camera_front
                    } else {
                        R.string.world_phototools_passthrough_switch_camera_rear
                    }
                    ThemedChip(
                        label = stringResource(lensLabelRes),
                        onClick = onToggleCameraPassthroughLens,
                        modifier = Modifier.testTag("phototools_passthrough_switch_camera"),
                    )
                    if (cameraPassthroughState.isArCoreActive) {
                        ThemedChip(
                            label = stringResource(R.string.world_phototools_arcore_reset_anchor),
                            onClick = onResetArCoreAnchor,
                            modifier = Modifier.testTag("phototools_arcore_reset_anchor"),
                        )
                    } else {
                        ThemedChip(
                            label = stringResource(R.string.world_phototools_passthrough_recenter),
                            onClick = onRecenterCameraPassthrough,
                            modifier = Modifier.testTag("phototools_passthrough_recenter"),
                        )
                    }
                }
                if (cameraPassthroughState.isArCoreActive) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.world_phototools_arcore_live_light_match),
                        summary = stringResource(R.string.world_phototools_arcore_live_light_match_summary),
                        checked = cameraPassthroughState.liveLightMatchEnabled,
                        onCheckedChange = { onToggleLiveLightMatch() },
                        modifier = Modifier.testTag("phototools_arcore_live_light_match"),
                    )
                }
                Text(
                    text = stringResource(
                        if (cameraPassthroughState.isArCoreActive) {
                            R.string.world_phototools_arcore_hint
                        } else {
                            R.string.world_phototools_passthrough_hint
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("phototools_passthrough_hint"),
                )
            }
            if (!cameraPassthroughNotice.isNullOrBlank()) {
                Text(
                    text = cameraPassthroughNotice,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    modifier = Modifier.testTag("phototools_passthrough_notice"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(R.string.world_phototools_studio_light_title),
                summary = stringResource(R.string.world_phototools_studio_light_summary),
                checked = cinematicLook.studioLight.enabled,
                onCheckedChange = {
                    host.auroraWeather.updateCinematicLook(
                        cinematicLook.copy(
                            studioLight = cinematicLook.studioLight.copy(enabled = it),
                        ),
                    )
                },
                modifier = Modifier.testTag("phototools_studio_light"),
            )
            if (cinematicLook.studioLight.enabled) {
                ThemedFlowActionRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    for (placement in StudioLightPlacement.entries) {
                        ThemedChip(
                            selected = cinematicLook.studioLight.placement == placement,
                            onClick = {
                                host.auroraWeather.updateCinematicLook(
                                    cinematicLook.copy(
                                        studioLight = cinematicLook.studioLight.copy(
                                            placement = placement,
                                        ),
                                    ),
                                )
                            },
                            label = { Text(stringResource(studioLightPlacementLabelRes(placement))) },
                            modifier = Modifier.testTag(
                                "phototools_studio_light_${placement.name.lowercase()}",
                            ),
                        )
                    }
                }
                val candelaUnitTemplate = stringResource(R.string.world_phototools_unit_candela)
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_phototools_studio_light_intensity),
                    value = cinematicLook.studioLight.intensityCandela,
                    onValueChange = {
                        host.auroraWeather.updateCinematicLook(
                            cinematicLook.copy(
                                studioLight = cinematicLook.studioLight.copy(
                                    intensityCandela = it,
                                ),
                            ),
                        )
                    },
                    valueRange = 0f..240f,
                    valueFormatter = { v -> LocaleFormatters.formatDecimal(v, decimals = 0, template = candelaUnitTemplate) },
                    sliderModifier = Modifier.testTag("phototools_studio_light_intensity"),
                )
                if (
                    shouldShowStudioLightThermalCapNotice(
                        studioLightEnabled = cinematicLook.studioLight.enabled,
                        thermalCapActive = studioLightThermalCapActive,
                    )
                ) {
                    Text(
                        text = stringResource(
                            R.string.world_phototools_studio_light_thermal_cap,
                            StudioLightState.THERMAL_CAP_CANDELA.toInt(),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag(
                            "phototools_studio_light_thermal_cap",
                        ),
                    )
                }
                val kelvinUnitTemplate = stringResource(R.string.world_phototools_unit_kelvin)
                ThemedLabeledSlider(
                    label = stringResource(
                        R.string.world_phototools_studio_light_color_temperature,
                    ),
                    value = cinematicLook.studioLight.colorTemperatureKelvin,
                    onValueChange = {
                        host.auroraWeather.updateCinematicLook(
                            cinematicLook.copy(
                                studioLight = cinematicLook.studioLight.copy(
                                    colorTemperatureKelvin = it,
                                ),
                            ),
                        )
                    },
                    valueRange = 2200f..7500f,
                    valueFormatter = { v -> LocaleFormatters.formatDecimal(v, decimals = 0, template = kelvinUnitTemplate) },
                    sliderModifier = Modifier.testTag("phototools_studio_light_temperature"),
                )
            }
        }
    }
    ThemedAccordionSection(
        title = stringResource(R.string.world_phototools_quality_overrides),
        expanded = "look_quality" in expandedAccordions,
        onToggle = { onToggleAccordion("look_quality") },
        hasActiveOverride =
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
        controlCap.phototoolsQualityNoteKey?.let { noteKey ->
            Text(
                text = stringResource(
                    when (noteKey) {
                        PhototoolsQualityNoteKey.UNSUPPORTED_ES2 -> R.string.world_phototools_quality_es2_note
                        PhototoolsQualityNoteKey.GLES -> R.string.world_phototools_quality_gles_note
                        PhototoolsQualityNoteKey.BATTERY_SAVER -> R.string.world_phototools_quality_battery_saver_note
                        PhototoolsQualityNoteKey.THERMAL_THROTTLING -> R.string.world_phototools_quality_thermal_note
                        PhototoolsQualityNoteKey.CONSTRAINED_TIER -> R.string.settings_graphics_phototools_quality_constrained_note
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_quality_overrides_note"),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(controlCap.postProcessingQualityEnabled),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.world_phototools_quality_aa_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                val effectiveAaMode = controlCap.effectiveAntiAliasingMode(antiAliasingMode)
                for (mode in AntiAliasingMode.entries) {
                    ThemedChip(
                        selected = effectiveAaMode == mode,
                        enabled = controlCap.isAntiAliasingModeEnabled(mode),
                        onClick = { host.setAntiAliasingMode(mode) },
                        label = { Text(stringResource(mode.shortLabelRes)) },
                        modifier = Modifier.testTag("phototools_aa_${mode.key}"),
                    )
                }
            }
            Text(
                text = stringResource(R.string.world_phototools_quality_ssao_label),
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
                title = stringResource(R.string.world_phototools_quality_ssr_title),
                summary = stringResource(
                    when (controlCap.ssrSummaryKey(ssrEnabled, dynamicSkyIbl)) {
                        SsrSummaryKey.UNSUPPORTED_ES2 -> R.string.settings_graphics_ssr_summary_gles

                        SsrSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_ssr_summary_battery_saver

                        SsrSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_ssr_summary_thermal

                        SsrSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_ssr_summary_constrained

                        SsrSummaryKey.NEEDS_IBL -> R.string.world_phototools_quality_ssr_summary

                        SsrSummaryKey.ENABLED,
                        SsrSummaryKey.DISABLED,
                        -> R.string.world_phototools_quality_ssr_summary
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

private fun dofFocusModeLabelRes(mode: DofFocusMode): Int = when (mode) {
    DofFocusMode.AUTO -> R.string.world_phototools_dof_mode_auto
    DofFocusMode.LOCKED -> R.string.world_phototools_dof_mode_locked
    DofFocusMode.MANUAL -> R.string.world_phototools_dof_mode_manual
}

@Composable
internal fun PhototoolsDofControls(
    cinematicLook: CinematicLookSettings,
    liveDofFocusDistanceMeters: Float?,
    liveDofFocusDistanceMetersFlow: StateFlow<Float>?,
    enabled: Boolean,
    onUpdateLook: (CinematicLookSettings) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val effectiveLiveDofFocusDistanceMeters = if (
        cinematicLook.dofFocusMode == DofFocusMode.AUTO &&
        liveDofFocusDistanceMetersFlow != null
    ) {
        liveDofFocusDistanceMetersFlow.collectAsStateWithLifecycle().value
    } else {
        liveDofFocusDistanceMeters
    }
    val resolvedDisplayDistance = when (cinematicLook.dofFocusMode) {
        DofFocusMode.AUTO -> (effectiveLiveDofFocusDistanceMeters ?: cinematicLook.dofFocusDistanceMeters)
            .coerceIn(CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS, CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS)

        DofFocusMode.LOCKED, DofFocusMode.MANUAL ->
            cinematicLook.dofFocusDistanceMeters
                .coerceIn(CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS, CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS)
    }

    val dofModeOptions = DofFocusMode.entries.map { mode ->
        ThemedSegmentedOption(
            value = mode,
            label = stringResource(dofFocusModeLabelRes(mode)),
            enabled = enabled,
            testTag = "phototools_dof_mode_${mode.name.lowercase()}",
        )
    }
    ThemedSegmentedSelector(
        options = dofModeOptions,
        selectedValue = cinematicLook.dofFocusMode,
        onSelect = { mode ->
            val next = when (mode) {
                DofFocusMode.AUTO -> cinematicLook.copy(dofFocusMode = DofFocusMode.AUTO)

                DofFocusMode.LOCKED -> cinematicLook.copy(
                    dofFocusMode = DofFocusMode.LOCKED,
                    dofFocusDistanceMeters = resolvedDisplayDistance,
                )

                DofFocusMode.MANUAL -> cinematicLook.copy(
                    dofFocusMode = DofFocusMode.MANUAL,
                    dofFocusDistanceMeters = resolvedDisplayDistance,
                )
            }
            onUpdateLook(next)
        },
        role = Role.RadioButton,
        fillMaxWidth = true,
        scrollable = false,
        compact = true,
        minTouchTargetHeight = 48.dp,
        containerTestTag = "phototools_dof_mode_selector",
    )

    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val isFrostedDofSurface = (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED) &&
        glassEnabled &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED

    val isLocked = cinematicLook.dofFocusMode == DofFocusMode.LOCKED
    val statusLabelRes = when (cinematicLook.dofFocusMode) {
        DofFocusMode.AUTO -> R.string.world_phototools_dof_target_distance
        DofFocusMode.LOCKED -> R.string.world_phototools_dof_locked_focus
        DofFocusMode.MANUAL -> R.string.world_phototools_focus_distance_label
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        border = resolvePhototoolsDofStatusRowBorder(look, cs.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("phototools_dof_status_row"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(statusLabelRes),
                style = MaterialTheme.typography.bodyMedium,
                color = resolveFrostedSecondaryInk(
                    isFrosted = isFrostedDofSurface,
                    look = look,
                    fallback = cs.onSurfaceVariant,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("phototools_dof_status_label"),
            )
            Text(
                text = stringResource(R.string.world_phototools_dof_distance_meters, resolvedDisplayDistance),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = resolveFrostedPrimaryInk(
                    isFrosted = isFrostedDofSurface,
                    look = look,
                    fallback = cs.onSurface,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("phototools_dof_distance_readout"),
            )
            val lockStateDescription = stringResource(
                if (isLocked) {
                    R.string.world_phototools_dof_mode_locked
                } else {
                    R.string.world_phototools_dof_mode_auto
                },
            )
            ThemedButton(
                onClick = {
                    val next = if (isLocked) {
                        cinematicLook.copy(dofFocusMode = DofFocusMode.AUTO)
                    } else {
                        cinematicLook.copy(
                            dofFocusMode = DofFocusMode.LOCKED,
                            dofFocusDistanceMeters = resolvedDisplayDistance,
                        )
                    }
                    onUpdateLook(next)
                },
                enabled = enabled,
                variant = if (isLocked) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { stateDescription = lockStateDescription }
                    .testTag("phototools_dof_lock_toggle"),
            ) {
                Icon(
                    imageVector = if (isLocked) LinkpointIcons.System.Unlocked else LinkpointIcons.System.Locked,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(
                        if (isLocked) {
                            R.string.world_phototools_dof_unlock_focus
                        } else {
                            R.string.world_phototools_dof_lock_focus
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (cinematicLook.dofFocusMode == DofFocusMode.MANUAL) {
        ThemedLabeledSlider(
            label = stringResource(R.string.world_phototools_focus_distance_label),
            value = cinematicLook.dofFocusDistanceMeters.coerceIn(0.8f, 40f),
            onValueChange = { onUpdateLook(cinematicLook.copy(dofFocusDistanceMeters = it)) },
            valueRange = 0.8f..40f,
            enabled = enabled,
            unit = SliderValueUnit.METERS,
            sliderModifier = Modifier.testTag("phototools_dof_focus"),
        )
    }

    val fStopUnitTemplate = stringResource(R.string.world_phototools_unit_fstop)
    ThemedLabeledSlider(
        label = stringResource(R.string.world_phototools_aperture_label),
        value = cinematicLook.dofApertureFStop,
        onValueChange = { onUpdateLook(cinematicLook.copy(dofApertureFStop = it)) },
        valueRange = 1.4f..11f,
        enabled = enabled,
        valueFormatter = { v -> LocaleFormatters.formatDecimal(v, decimals = 1, template = fStopUnitTemplate) },
        sliderModifier = Modifier.testTag("phototools_dof_aperture"),
    )
}

@Composable
internal fun PhototoolsLensVignetteControls(
    cinematicLook: CinematicLookSettings,
    offscreenPostEnabled: Boolean,
    onUpdateCinematicLook: (CinematicLookSettings) -> Unit,
) {
    ThemedSwitchRow(
        title = stringResource(R.string.world_phototools_vignette_title),
        summary = stringResource(R.string.world_phototools_vignette_summary),
        checked = cinematicLook.vignetteEnabled,
        enabled = offscreenPostEnabled,
        onCheckedChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteEnabled = it)) },
        modifier = Modifier.testTag("phototools_vignette_switch"),
    )
    if (cinematicLook.vignetteEnabled) {
        ThemedLabeledSlider(
            label = stringResource(R.string.world_phototools_vignette_midpoint),
            value = cinematicLook.vignetteMidPoint,
            onValueChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteMidPoint = it)) },
            valueRange = 0.0f..1.0f,
            enabled = offscreenPostEnabled,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_vignette_midpoint"),
        )
        ThemedLabeledSlider(
            label = stringResource(R.string.world_phototools_vignette_roundness),
            value = cinematicLook.vignetteRoundness,
            onValueChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteRoundness = it)) },
            valueRange = 0.0f..1.0f,
            enabled = offscreenPostEnabled,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_vignette_roundness"),
        )
        ThemedLabeledSlider(
            label = stringResource(R.string.world_phototools_vignette_feather),
            value = cinematicLook.vignetteFeather,
            onValueChange = { onUpdateCinematicLook(cinematicLook.copy(vignetteFeather = it)) },
            valueRange = 0.05f..1.0f,
            enabled = offscreenPostEnabled,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_vignette_feather"),
        )
    }
}
