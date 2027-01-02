package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.SitTargetAvatarHeight
import app.linkpoint.core.scene.SitTargetMode
import app.linkpoint.core.scene.SitTargetPosture
import app.linkpoint.core.scene.SitTargetScriptOptions
import app.linkpoint.core.scene.SitTargetSeatConfig
import app.linkpoint.core.scene.SitTargetSolver
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/** Step granularity for Sit Target offset (meters) and rotation (degrees) adjustments. */
enum class SitTargetStepPrecision(
    val offsetStepMeters: Float,
    val rotationStepDeg: Float,
) {
    FINE(offsetStepMeters = 0.01f, rotationStepDeg = 1f),
    COARSE(offsetStepMeters = 0.05f, rotationStepDeg = 15f),
}

@Composable
fun BuildStudioSitTargetTab(
    mode: SitTargetMode,
    onModeChange: (SitTargetMode) -> Unit,
    seats: List<SitTargetSeatConfig>,
    activeSeatLocalId: Long,
    onSelectSeatLocalId: (Long) -> Unit,
    activeSeat: SitTargetSeatConfig,
    onUpdateActiveSeat: (SitTargetSeatConfig) -> Unit,
    avatarHeight: SitTargetAvatarHeight,
    onAvatarHeightChange: (SitTargetAvatarHeight) -> Unit,
    precision: SitTargetStepPrecision,
    onPrecisionChange: (SitTargetStepPrecision) -> Unit,
    scriptOptions: SitTargetScriptOptions,
    onScriptOptionsChange: (SitTargetScriptOptions) -> Unit,
    generatedLsl: String,
    deploying: Boolean,
    canDeploy: Boolean,
    onSnapToTop: () -> Unit,
    onCopyLsl: () -> Unit,
    onDeployScript: () -> Unit,
    modifier: Modifier = Modifier,
    host: ViewerHost? = null,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val listSpacing = density.listSpacing
    val cs = MaterialTheme.colorScheme
    var scriptOptionsExpanded by rememberSaveable { mutableStateOf(false) }

    val resolvedOffset = SitTargetSolver.resolveEnabledOffset(activeSeat.offset)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("build_sit_target_tab"),
        verticalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        // 1) Two-Option Segmented Mode Control: Single Prim / Linkset Seats
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = SitTargetMode.SINGLE_PRIM,
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_mode_single),
                    testTag = "sit_target_mode_single_prim",
                ),
                ThemedSegmentedOption(
                    value = SitTargetMode.LINKSET_SEATS,
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_mode_linkset),
                    testTag = "sit_target_mode_linkset_seats",
                ),
            ),
            selectedValue = mode,
            onSelect = onModeChange,
            rowTestTag = "sit_target_mode_selector",
        )

        // 1b) Linkset Seat Selector (shown in Linkset Seats mode)
        if (mode == SitTargetMode.LINKSET_SEATS) {
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sit_target_linkset_card"),
            ) {
                val cardCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    Text(
                        text = stringResource(
                            BuildStudioR.string.world_build_studio_sit_target_linkset_seats_title,
                            seats.size,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cardCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_sit_target_linkset_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cardCs.onSurfaceVariant,
                    )
                    LinkpointHorizontalScrollStrip(
                        horizontalArrangement = Arrangement.spacedBy(listSpacing),
                        modifier = Modifier.testTag("sit_target_linkset_seat_strip"),
                    ) {
                        for (seat in seats) {
                            val seatSelected = seat.primLocalId == activeSeatLocalId
                            val seatStateLabel = if (seat.enabled) {
                                stringResource(BuildStudioR.string.world_build_studio_sit_target_linkset_seat_badge)
                            } else {
                                stringResource(BuildStudioR.string.world_build_studio_sit_target_linkset_seat_cleared)
                            }
                            val displayName = seat.primName.ifBlank { "Prim #${seat.primLocalId}" }
                            ThemedChip(
                                selected = seatSelected,
                                onClick = { onSelectSeatLocalId(seat.primLocalId) },
                                label = "${stringResource(
                                    BuildStudioR.string.world_build_studio_sit_target_linkset_seat_label,
                                    seat.linkNumber,
                                    displayName,
                                )} · $seatStateLabel",
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("sit_target_link_seat_${seat.linkNumber}"),
                            )
                        }
                    }
                }
            }
        }

        // 2) Posture Presets & Avatar Height Card
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sit_target_posture_height_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                LinkpointHorizontalScrollStrip(
                    horizontalArrangement = Arrangement.spacedBy(listSpacing),
                    modifier = Modifier.testTag("sit_target_posture_strip"),
                ) {
                    for (posture in SitTargetPosture.entries) {
                        ThemedChip(
                            selected = activeSeat.posture == posture,
                            onClick = { onUpdateActiveSeat(activeSeat.copy(posture = posture)) },
                            label = sitTargetPostureLabel(posture),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sit_target_posture_${posture.name.lowercase()}"),
                        )
                    }
                }

                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = SitTargetAvatarHeight.SHORT,
                            label = stringResource(BuildStudioR.string.world_build_studio_sit_target_height_short),
                            testTag = "sit_target_height_short",
                        ),
                        ThemedSegmentedOption(
                            value = SitTargetAvatarHeight.AVERAGE,
                            label = stringResource(BuildStudioR.string.world_build_studio_sit_target_height_average),
                            testTag = "sit_target_height_average",
                        ),
                        ThemedSegmentedOption(
                            value = SitTargetAvatarHeight.TALL,
                            label = stringResource(BuildStudioR.string.world_build_studio_sit_target_height_tall),
                            testTag = "sit_target_height_tall",
                        ),
                    ),
                    selectedValue = avatarHeight,
                    onSelect = onAvatarHeightChange,
                    compact = true,
                    rowTestTag = "sit_target_height_selector",
                )
            }
        }

        // 3) Transform Card: Position Offset (m) + Snap to Top + Fine/Coarse + Rotation (deg)
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sit_target_transform_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_sit_target_offset_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedButton(
                        onClick = onSnapToTop,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sit_target_snap_to_top_button"),
                    ) {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_sit_target_snap_to_top),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = SitTargetStepPrecision.FINE,
                            label = stringResource(BuildStudioR.string.world_build_studio_sit_target_precision_fine),
                            testTag = "sit_target_precision_fine",
                        ),
                        ThemedSegmentedOption(
                            value = SitTargetStepPrecision.COARSE,
                            label = stringResource(BuildStudioR.string.world_build_studio_sit_target_precision_coarse),
                            testTag = "sit_target_precision_coarse",
                        ),
                    ),
                    selectedValue = precision,
                    onSelect = onPrecisionChange,
                    compact = true,
                    rowTestTag = "sit_target_precision_selector",
                )

                if (activeSeat.enabled && resolvedOffset.zeroVectorSubstituted) {
                    ThemedInlineStatusBanner(
                        message = stringResource(BuildStudioR.string.world_build_studio_sit_target_zero_vector_notice),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sit_target_zero_vector_notice"),
                    )
                }

                SitTargetAxisControl(
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_offset_x),
                    value = activeSeat.offset.x,
                    sliderRange = -2.0f..2.0f,
                    clampRange = -SitTargetSeatConfig.MAX_OFFSET_METERS..SitTargetSeatConfig.MAX_OFFSET_METERS,
                    step = precision.offsetStepMeters,
                    formatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    onValueChange = { next ->
                        onUpdateActiveSeat(activeSeat.copy(offset = activeSeat.offset.copy(x = next)).clamped())
                    },
                    tagPrefix = "sit_target_offset_x",
                )
                SitTargetAxisControl(
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_offset_y),
                    value = activeSeat.offset.y,
                    sliderRange = -2.0f..2.0f,
                    clampRange = -SitTargetSeatConfig.MAX_OFFSET_METERS..SitTargetSeatConfig.MAX_OFFSET_METERS,
                    step = precision.offsetStepMeters,
                    formatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    onValueChange = { next ->
                        onUpdateActiveSeat(activeSeat.copy(offset = activeSeat.offset.copy(y = next)).clamped())
                    },
                    tagPrefix = "sit_target_offset_y",
                )
                SitTargetAxisControl(
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_offset_z),
                    value = activeSeat.offset.z,
                    sliderRange = -2.0f..2.0f,
                    clampRange = -SitTargetSeatConfig.MAX_OFFSET_METERS..SitTargetSeatConfig.MAX_OFFSET_METERS,
                    step = precision.offsetStepMeters,
                    formatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    onValueChange = { next ->
                        onUpdateActiveSeat(activeSeat.copy(offset = activeSeat.offset.copy(z = next)).clamped())
                    },
                    tagPrefix = "sit_target_offset_z",
                )

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                SitTargetAxisControl(
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_yaw),
                    value = activeSeat.yawDeg,
                    sliderRange = 0f..360f,
                    clampRange = 0f..360f,
                    step = precision.rotationStepDeg,
                    formatter = { "${it.roundToInt()} deg" },
                    onValueChange = { next ->
                        onUpdateActiveSeat(activeSeat.copy(yawDeg = next).clamped())
                    },
                    tagPrefix = "sit_target_yaw",
                )
                SitTargetAxisControl(
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_pitch),
                    value = activeSeat.pitchDeg,
                    sliderRange = -180f..180f,
                    clampRange = -180f..180f,
                    step = precision.rotationStepDeg,
                    formatter = { "${it.roundToInt()} deg" },
                    onValueChange = { next ->
                        onUpdateActiveSeat(activeSeat.copy(pitchDeg = next).clamped())
                    },
                    tagPrefix = "sit_target_pitch",
                )
                SitTargetAxisControl(
                    label = stringResource(BuildStudioR.string.world_build_studio_sit_target_roll),
                    value = activeSeat.rollDeg,
                    sliderRange = -180f..180f,
                    clampRange = -180f..180f,
                    step = precision.rotationStepDeg,
                    formatter = { "${it.roundToInt()} deg" },
                    onValueChange = { next ->
                        onUpdateActiveSeat(activeSeat.copy(rollDeg = next).clamped())
                    },
                    tagPrefix = "sit_target_roll",
                )
            }
        }

        // 4) Collapsible Script & Pie-Menu Options + LSL Preview
        ThemedAccordionSection(
            title = stringResource(BuildStudioR.string.world_build_studio_sit_target_script_options_title),
            expanded = scriptOptionsExpanded,
            onToggle = { scriptOptionsExpanded = !scriptOptionsExpanded },
            containerModifier = Modifier.testTag("sit_target_section_script_options"),
            modifier = Modifier.testTag("sit_target_section_script_options_header"),
        ) {
            ThemedAccordionBodyContainer { contentPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(contentPadding),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_studio_sit_target_enabled),
                        summary = if (!activeSeat.enabled) {
                            stringResource(BuildStudioR.string.world_build_studio_sit_target_clear_seat)
                        } else {
                            null
                        },
                        checked = activeSeat.enabled,
                        onCheckedChange = { enabled ->
                            onUpdateActiveSeat(activeSeat.copy(enabled = enabled))
                        },
                        modifier = Modifier.testTag("sit_target_enabled_switch"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_studio_sit_target_click_action_sit),
                        checked = scriptOptions.setClickActionSit,
                        onCheckedChange = { enabled ->
                            onScriptOptionsChange(scriptOptions.copy(setClickActionSit = enabled))
                        },
                        modifier = Modifier.testTag("sit_target_click_action_switch"),
                    )
                    ThemedTextField(
                        value = scriptOptions.sitText,
                        onValueChange = { text ->
                            onScriptOptionsChange(scriptOptions.copy(sitText = text.take(24)))
                        },
                        label = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_sit_target_sit_text_label))
                        },
                        placeholder = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_sit_target_sit_text_placeholder))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                            .testTag("sit_target_sit_text_input"),
                    )
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_sit_target_lsl_preview_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    val monoFont = LocalLinkpointLook.current.monoFontFamily
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainerLowest,
                        useDefaultBorder = false,
                        allowBorderlessInBrutalist = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sit_target_lsl_preview"),
                    ) {
                        SelectionContainer {
                            Text(
                                text = generatedLsl,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = monoFont),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(density.compactSpacing),
                            )
                        }
                    }
                }
            }
        }

        // 5) Bottom Action Row: Copy LSL & Deploy Script
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sit_target_action_bar"),
        ) {
            ThemedButton(
                onClick = onCopyLsl,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sit_target_copy_lsl_button"),
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_sit_target_copy_lsl),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                enabled = !deploying && canDeploy,
                onClick = onDeployScript,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sit_target_deploy_script_button"),
            ) {
                Text(
                    text = stringResource(
                        if (deploying) {
                            BuildStudioR.string.world_build_studio_sit_target_deploying
                        } else {
                            BuildStudioR.string.world_build_studio_sit_target_deploy_script
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SitTargetAxisControl(
    label: String,
    value: Float,
    sliderRange: ClosedFloatingPointRange<Float>,
    clampRange: ClosedFloatingPointRange<Float>,
    step: Float,
    formatter: (Float) -> String,
    onValueChange: (Float) -> Unit,
    tagPrefix: String,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val decCd = stringResource(BuildStudioR.string.world_build_studio_sit_target_step_decrease_cd, label)
    val incCd = stringResource(BuildStudioR.string.world_build_studio_sit_target_step_increase_cd, label)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedLabeledSlider(
                label = label,
                value = value.coerceIn(sliderRange.start, sliderRange.endInclusive),
                onValueChange = { raw ->
                    val snapped = (raw / step).roundToInt() * step
                    onValueChange(snapped.coerceIn(clampRange.start, clampRange.endInclusive))
                },
                valueRange = sliderRange,
                valueFormatter = { formatter(value) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("${tagPrefix}_slider"),
            )
            ThemedIconButton(
                onClick = {
                    val next = ((value - step) / step).roundToInt() * step
                    onValueChange(next.coerceIn(clampRange.start, clampRange.endInclusive))
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${tagPrefix}_dec"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Decrease,
                    contentDescription = decCd,
                )
            }
            ThemedIconButton(
                onClick = {
                    val next = ((value + step) / step).roundToInt() * step
                    onValueChange(next.coerceIn(clampRange.start, clampRange.endInclusive))
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${tagPrefix}_inc"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = incCd,
                )
            }
        }
    }
}

@Composable
private fun sitTargetPostureLabel(posture: SitTargetPosture): String = when (posture) {
    SitTargetPosture.CHAIR -> stringResource(BuildStudioR.string.world_build_studio_sit_target_posture_chair)
    SitTargetPosture.LOUNGE -> stringResource(BuildStudioR.string.world_build_studio_sit_target_posture_lounge)
    SitTargetPosture.BARSTOOL -> stringResource(BuildStudioR.string.world_build_studio_sit_target_posture_barstool)
    SitTargetPosture.DRIVER -> stringResource(BuildStudioR.string.world_build_studio_sit_target_posture_driver)
    SitTargetPosture.FLOOR -> stringResource(BuildStudioR.string.world_build_studio_sit_target_posture_floor)
}
