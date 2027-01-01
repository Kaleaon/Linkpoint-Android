package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.ActiveRackFocusPull
import app.linkpoint.core.scene.CameraRailEasing
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.core.scene.RackFocusDirection
import app.linkpoint.viewer.host.ViewerResourceBridge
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
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import kotlinx.coroutines.flow.StateFlow
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private fun dofFocusModeLabelRes(mode: DofFocusMode): Int = when (mode) {
    DofFocusMode.AUTO -> ViewerResourceBridge.stringResByName("world_phototools_dof_mode_auto", "Auto")
    DofFocusMode.LOCKED -> FeatureWorldToolsR.string.world_phototools_dof_mode_locked
    DofFocusMode.MANUAL -> ViewerResourceBridge.stringResByName("world_phototools_dof_mode_manual", "Manual")
    DofFocusMode.TRACK_SUBJECT -> FeatureWorldToolsR.string.world_phototools_dof_mode_track_subject
}

private val PrimaryDofFocusModes = listOf(
    DofFocusMode.AUTO,
    DofFocusMode.LOCKED,
    DofFocusMode.MANUAL,
)

private fun nextRackFocusEasing(current: CameraRailEasing): CameraRailEasing = when (current) {
    CameraRailEasing.EASE_IN_OUT -> CameraRailEasing.LINEAR
    CameraRailEasing.LINEAR -> CameraRailEasing.EASE_IN
    CameraRailEasing.EASE_IN -> CameraRailEasing.EASE_OUT
    CameraRailEasing.EASE_OUT -> CameraRailEasing.EASE_IN_OUT
}

@Composable
fun PhototoolsDofControls(
    cinematicLook: CinematicLookSettings,
    liveDofFocusDistanceMeters: Float?,
    liveDofFocusDistanceMetersFlow: StateFlow<Float>?,
    enabled: Boolean,
    onUpdateLook: (CinematicLookSettings) -> Unit,
    tapFocusPickMode: Boolean = false,
    onToggleTapFocusPickMode: (Boolean) -> Unit = {},
    onSelectTapFocusCaptureSlot: (DofTapFocusCaptureSlot) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val tracksLiveFlow = cinematicLook.dofFocusMode == DofFocusMode.AUTO ||
        cinematicLook.dofFocusMode == DofFocusMode.TRACK_SUBJECT ||
        cinematicLook.dofRackFocus.activePull != null
    val effectiveLiveDofFocusDistanceMeters = if (
        tracksLiveFlow &&
        liveDofFocusDistanceMetersFlow != null
    ) {
        liveDofFocusDistanceMetersFlow.collectAsStateWithLifecycle().value
    } else {
        liveDofFocusDistanceMeters
    }
    val resolvedDisplayDistance = when (cinematicLook.dofFocusMode) {
        DofFocusMode.AUTO, DofFocusMode.TRACK_SUBJECT ->
            (effectiveLiveDofFocusDistanceMeters ?: cinematicLook.dofFocusDistanceMeters)
                .coerceIn(CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS, CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS)

        DofFocusMode.LOCKED, DofFocusMode.MANUAL ->
            cinematicLook.dofFocusDistanceMeters
                .coerceIn(CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS, CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS)
    }

    val selectedPrimaryMode = when (cinematicLook.dofFocusMode) {
        DofFocusMode.AUTO -> DofFocusMode.AUTO
        DofFocusMode.LOCKED, DofFocusMode.TRACK_SUBJECT -> DofFocusMode.LOCKED
        DofFocusMode.MANUAL -> DofFocusMode.MANUAL
    }
    val dofModeOptions = PrimaryDofFocusModes.map { mode ->
        ThemedSegmentedOption(
            value = mode,
            label = stringResource(dofFocusModeLabelRes(mode)),
            enabled = enabled,
            testTag = "phototools_dof_mode_${mode.name.lowercase()}",
        )
    }
    ThemedSegmentedSelector(
        options = dofModeOptions,
        selectedValue = selectedPrimaryMode,
        onSelect = { mode ->
            val next = when (mode) {
                DofFocusMode.AUTO -> cinematicLook.copy(
                    dofFocusMode = DofFocusMode.AUTO,
                    dofTapFocusTarget = cinematicLook.dofTapFocusTarget?.copy(trackSubject = false),
                    dofRackFocus = cinematicLook.dofRackFocus.copy(activePull = null),
                )

                DofFocusMode.LOCKED, DofFocusMode.TRACK_SUBJECT -> cinematicLook.copy(
                    dofFocusMode = DofFocusMode.LOCKED,
                    dofFocusDistanceMeters = resolvedDisplayDistance,
                    dofTapFocusTarget = cinematicLook.dofTapFocusTarget?.copy(trackSubject = false),
                    dofRackFocus = cinematicLook.dofRackFocus.copy(activePull = null),
                )

                DofFocusMode.MANUAL -> cinematicLook.copy(
                    dofFocusMode = DofFocusMode.MANUAL,
                    dofFocusDistanceMeters = resolvedDisplayDistance,
                    dofTapFocusTarget = cinematicLook.dofTapFocusTarget?.copy(trackSubject = false),
                    dofRackFocus = cinematicLook.dofRackFocus.copy(activePull = null),
                )
            }
            onUpdateLook(next)
        },
        role = Role.RadioButton,
        fillMaxWidth = true,
        scrollable = false,
        compact = true,
        minTouchTargetHeight = densityTokens.minTouchTarget,
        containerTestTag = "phototools_dof_mode_selector",
    )

    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val isFrostedDofSurface = (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED) &&
        glassEnabled &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED

    val isLocked = cinematicLook.dofFocusMode == DofFocusMode.LOCKED ||
        cinematicLook.dofFocusMode == DofFocusMode.TRACK_SUBJECT
    val statusLabelRes = when (cinematicLook.dofFocusMode) {
        DofFocusMode.AUTO -> ViewerResourceBridge.stringResByName("world_phototools_dof_target_distance", "Target Distance")
        DofFocusMode.LOCKED -> ViewerResourceBridge.stringResByName("world_phototools_dof_locked_focus", "Locked Focus")
        DofFocusMode.TRACK_SUBJECT -> FeatureWorldToolsR.string.world_phototools_dof_mode_track_subject
        DofFocusMode.MANUAL -> FeatureWorldToolsR.string.world_phototools_focus_distance_label
    }
    ThemedAccordionBodyContainer(
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        enabled = enabled,
        boxedContentPadding = PaddingValues(
            horizontal = densityTokens.screenPadding,
            vertical = densityTokens.compactSpacing,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("phototools_dof_status_row"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing, Alignment.CenterVertically),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(statusLabelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = resolveFrostedSecondaryInk(
                        isFrosted = isFrostedDofSurface,
                        look = look,
                        fallback = contentCs.onSurfaceVariant,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("phototools_dof_status_label"),
                )
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_phototools_dof_distance_meters", "%1\$.1f m"), resolvedDisplayDistance),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = resolveFrostedPrimaryInk(
                        isFrosted = isFrostedDofSurface,
                        look = look,
                        fallback = contentCs.onSurface,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("phototools_dof_distance_readout"),
                )
            }
            ThemedButton(
                onClick = {
                    val nextActive = !tapFocusPickMode
                    onSelectTapFocusCaptureSlot(DofTapFocusCaptureSlot.ACTIVE)
                    onToggleTapFocusPickMode(nextActive)
                },
                enabled = enabled,
                variant = if (tapFocusPickMode) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                    .semantics { selected = tapFocusPickMode }
                    .testTag("phototools_dof_tap_focus_toggle"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.TouchInteract,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(densityTokens.microSpacing))
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_phototools_dof_tap_focus),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val lockStateDescription = stringResource(
                if (isLocked) {
                    FeatureWorldToolsR.string.world_phototools_dof_mode_locked
                } else {
                    ViewerResourceBridge.stringResByName("world_phototools_dof_mode_auto", "Auto")
                },
            )
            ThemedButton(
                onClick = {
                    val next = if (isLocked) {
                        cinematicLook.copy(
                            dofFocusMode = DofFocusMode.AUTO,
                            dofTapFocusTarget = cinematicLook.dofTapFocusTarget?.copy(trackSubject = false),
                            dofRackFocus = cinematicLook.dofRackFocus.copy(activePull = null),
                        )
                    } else {
                        cinematicLook.copy(
                            dofFocusMode = DofFocusMode.LOCKED,
                            dofFocusDistanceMeters = resolvedDisplayDistance,
                            dofRackFocus = cinematicLook.dofRackFocus.copy(activePull = null),
                        )
                    }
                    onUpdateLook(next)
                },
                enabled = enabled,
                variant = if (isLocked) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                    .semantics { stateDescription = lockStateDescription }
                    .testTag("phototools_dof_lock_toggle"),
            ) {
                Icon(
                    imageVector = if (isLocked) LinkpointIcons.System.Unlocked else LinkpointIcons.System.Locked,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(densityTokens.microSpacing))
                Text(
                    text = stringResource(
                        if (isLocked) {
                            FeatureWorldToolsR.string.world_phototools_dof_unlock_focus
                        } else {
                            FeatureWorldToolsR.string.world_phototools_dof_lock_focus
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
            label = stringResource(FeatureWorldToolsR.string.world_phototools_focus_distance_label),
            value = cinematicLook.dofFocusDistanceMeters.coerceIn(
                CinematicLook.TAP_FOCUS_MIN_DISTANCE_METERS,
                CinematicLook.TAP_FOCUS_MAX_DISTANCE_METERS,
            ),
            onValueChange = {
                onUpdateLook(
                    cinematicLook.copy(
                        dofFocusDistanceMeters = it,
                        dofRackFocus = cinematicLook.dofRackFocus.copy(activePull = null),
                    ),
                )
            },
            valueRange = CinematicLook.TAP_FOCUS_MIN_DISTANCE_METERS..CinematicLook.TAP_FOCUS_MAX_DISTANCE_METERS,
            enabled = enabled,
            unit = SliderValueUnit.METERS,
            sliderModifier = Modifier.testTag("phototools_dof_focus"),
        )
    }

    // Rack Focus Pull controller card (Set A / Set B, duration, easing, Pull A -> B / B -> A).
    val rack = cinematicLook.dofRackFocus
    val durationTemplate = stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_duration_seconds)
    ThemedAccordionBodyContainer(
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        enabled = enabled,
        boxedContentPadding = PaddingValues(
            horizontal = densityTokens.screenPadding,
            vertical = densityTokens.cardPadding,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("phototools_dof_rack_card"),
    ) { contentPadding ->
        val frostedCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedAdaptiveKeyValueRow(
                labelWeight = 0.6f,
                valueWeight = 0.4f,
                rowVerticalAlignment = Alignment.CenterVertically,
                stackWidthThreshold = 260.dp,
                label = { labelModifier ->
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = resolveFrostedPrimaryInk(
                            isFrosted = isFrostedDofSurface,
                            look = look,
                            fallback = frostedCs.onSurface,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_ab_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = resolveFrostedSecondaryInk(
                            isFrosted = isFrostedDofSurface,
                            look = look,
                            fallback = frostedCs.onSurfaceVariant,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = valueModifier,
                    )
                },
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                val pointA = rack.pointADistanceMeters
                val pointALabel = if (pointA != null) {
                    stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_set_a_value, pointA)
                } else {
                    stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_set_a)
                }
                ThemedButton(
                    onClick = {
                        val clamped = CinematicLook.clampTapFocusDistance(resolvedDisplayDistance)
                        onUpdateLook(
                            cinematicLook.copy(
                                dofRackFocus = rack.copy(
                                    pointADistanceMeters = clamped,
                                    pointAScreenNormX = cinematicLook.dofTapFocusTarget?.screenNormX ?: rack.pointAScreenNormX,
                                    pointAScreenNormY = cinematicLook.dofTapFocusTarget?.screenNormY ?: rack.pointAScreenNormY,
                                    activePull = null,
                                ),
                            ),
                        )
                        if (tapFocusPickMode) {
                            onSelectTapFocusCaptureSlot(DofTapFocusCaptureSlot.POINT_A)
                        }
                    },
                    enabled = enabled,
                    variant = if (pointA != null) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                    selected = pointA != null,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                        .testTag("phototools_dof_rack_set_a"),
                ) {
                    Text(
                        text = pointALabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val pointB = rack.pointBDistanceMeters
                val pointBLabel = if (pointB != null) {
                    stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_set_b_value, pointB)
                } else {
                    stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_set_b)
                }
                ThemedButton(
                    onClick = {
                        val clamped = CinematicLook.clampTapFocusDistance(resolvedDisplayDistance)
                        onUpdateLook(
                            cinematicLook.copy(
                                dofRackFocus = rack.copy(
                                    pointBDistanceMeters = clamped,
                                    pointBScreenNormX = cinematicLook.dofTapFocusTarget?.screenNormX ?: rack.pointBScreenNormX,
                                    pointBScreenNormY = cinematicLook.dofTapFocusTarget?.screenNormY ?: rack.pointBScreenNormY,
                                    activePull = null,
                                ),
                            ),
                        )
                        if (tapFocusPickMode) {
                            onSelectTapFocusCaptureSlot(DofTapFocusCaptureSlot.POINT_B)
                        }
                    },
                    enabled = enabled,
                    variant = if (pointB != null) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                    selected = pointB != null,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                        .testTag("phototools_dof_rack_set_b"),
                ) {
                    Text(
                        text = pointBLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    ThemedLabeledSlider(
                        label = stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_duration_label),
                        value = rack.durationSeconds.coerceIn(
                            CinematicLook.MIN_RACK_FOCUS_DURATION_SECONDS,
                            CinematicLook.MAX_RACK_FOCUS_DURATION_SECONDS,
                        ),
                        onValueChange = { dur ->
                            onUpdateLook(
                                cinematicLook.copy(
                                    dofRackFocus = rack.copy(durationSeconds = dur),
                                ),
                            )
                        },
                        valueRange = CinematicLook.MIN_RACK_FOCUS_DURATION_SECONDS..CinematicLook.MAX_RACK_FOCUS_DURATION_SECONDS,
                        enabled = enabled,
                        valueFormatter = { v -> LocaleFormatters.formatDecimal(v, decimals = 1, template = durationTemplate) },
                        sliderModifier = Modifier.testTag("phototools_dof_rack_duration"),
                    )
                }
                val easingCd = stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_easing_cd, rack.easing.label)
                ThemedButton(
                    onClick = {
                        onUpdateLook(
                            cinematicLook.copy(
                                dofRackFocus = rack.copy(easing = nextRackFocusEasing(rack.easing)),
                            ),
                        )
                    },
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                        .semantics { contentDescription = easingCd }
                        .testTag("phototools_dof_rack_easing"),
                ) {
                    Text(
                        text = rack.easing.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val nextDir = rack.nextDirection
            val pullLabelRes = if (nextDir == RackFocusDirection.A_TO_B) {
                FeatureWorldToolsR.string.world_phototools_dof_rack_pull_a_to_b
            } else {
                FeatureWorldToolsR.string.world_phototools_dof_rack_pull_b_to_a
            }
            ThemedButton(
                onClick = {
                    val a = rack.pointADistanceMeters ?: return@ThemedButton
                    val b = rack.pointBDistanceMeters ?: return@ThemedButton
                    val (fromM, toM) = if (nextDir == RackFocusDirection.A_TO_B) a to b else b to a
                    val pull = ActiveRackFocusPull(
                        fromMeters = fromM,
                        toMeters = toM,
                        durationSeconds = rack.durationSeconds,
                        easing = rack.easing,
                        startTimeNanos = System.nanoTime(),
                        direction = nextDir,
                    )
                    onUpdateLook(
                        cinematicLook.copy(
                            dofFocusMode = DofFocusMode.LOCKED,
                            dofFocusDistanceMeters = toM,
                            dofRackFocus = rack.copy(
                                activePull = pull,
                                lastDirection = nextDir,
                            ),
                        ),
                    )
                },
                enabled = enabled && rack.canPull,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                    .testTag("phototools_dof_rack_pull_button"),
            ) {
                Text(
                    text = stringResource(pullLabelRes),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    val fStopUnitTemplate = stringResource(ViewerResourceBridge.stringResByName("world_phototools_unit_fstop", "f/%1\$s"))
    ThemedLabeledSlider(
        label = stringResource(FeatureWorldToolsR.string.world_phototools_aperture_label),
        value = cinematicLook.dofApertureFStop,
        onValueChange = { onUpdateLook(cinematicLook.copy(dofApertureFStop = it)) },
        valueRange = 1.4f..11f,
        enabled = enabled,
        valueFormatter = { v -> LocaleFormatters.formatDecimal(v, decimals = 1, template = fStopUnitTemplate) },
        sliderModifier = Modifier.testTag("phototools_dof_aperture"),
    )
}
