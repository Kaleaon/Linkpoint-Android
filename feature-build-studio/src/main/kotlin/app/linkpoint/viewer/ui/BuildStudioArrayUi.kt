package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.ProceduralArrayConfig
import app.linkpoint.core.scene.ProceduralArrayMode
import app.linkpoint.core.scene.ProceduralArrayPreflightBlocker
import app.linkpoint.core.scene.ProceduralArrayPreflightResult
import app.linkpoint.core.scene.ProceduralArraySolution
import app.linkpoint.core.scene.ProceduralArraySourceMode
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Single reversible batch-creation record for live Build Studio undo.
 * One Undo action deletes all [createdLocalIds] created by a procedural array generation.
 */
data class BuildBatchCreationEntry(
    val createdLocalIds: List<Long>,
    val mode: ProceduralArrayMode,
    val wasLinked: Boolean,
)

/**
 * Bounded pure-Kotlin undo stack for live procedural array batch creations.
 */
class BuildBatchCreationHistory(
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
) {
    private val undoStack = ArrayDeque<BuildBatchCreationEntry>()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val depth: Int
        get() = undoStack.size

    fun record(entry: BuildBatchCreationEntry) {
        if (entry.createdLocalIds.isEmpty()) return
        undoStack.addLast(entry)
        while (undoStack.size > maxDepth) {
            val _ = undoStack.removeFirst()
        }
    }

    fun undo(): BuildBatchCreationEntry? = if (undoStack.isEmpty()) null else undoStack.removeLast()

    fun clear() {
        undoStack.clear()
    }

    companion object {
        const val DEFAULT_MAX_DEPTH: Int = 20
    }
}

@Composable
fun BuildStudioArrayTab(
    config: ProceduralArrayConfig,
    onConfigChange: (ProceduralArrayConfig) -> Unit,
    sourceMode: ProceduralArraySourceMode,
    onSourceModeChange: (ProceduralArraySourceMode) -> Unit,
    selectedPreset: PrimPreset,
    onSelectedPresetChange: (PrimPreset) -> Unit,
    hasSelectedPrim: Boolean,
    autoLink: Boolean,
    onAutoLinkChange: (Boolean) -> Unit,
    solution: ProceduralArraySolution,
    preflight: ProceduralArrayPreflightResult,
    isGenerating: Boolean,
    progress: ProceduralArrayCreateProgress?,
    partialCreatedLocalIds: List<Long>,
    onGenerate: () -> Unit,
    onCancelGenerate: () -> Unit,
    onCleanupPartial: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val cardPad = look.densityTokens.cardPadding

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("build_array_tab_root"),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        // 1. Mode chips (Linear, Grid, Radial, Spiral, Arch)
        ThemedSectionTitle(viewerStringResource("world_build_array_mode_section", "Array Mode"))
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("build_array_mode_row"),
        ) {
            for (mode in ProceduralArrayMode.entries) {
                ThemedChip(
                    label = stringResource(mode.labelRes()),
                    selected = config.mode == mode,
                    enabled = !isGenerating,
                    role = Role.Tab,
                    onClick = { onConfigChange(config.copy(mode = mode)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_array_mode_${mode.name.lowercase()}"),
                )
            }
        }

        // 2. Source selector (Selected Prim vs Preset)
        ThemedSectionTitle(viewerStringResource("world_build_array_source_section", "Source"))
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("build_array_source_row"),
        ) {
            ThemedChip(
                label = viewerStringResource("world_build_array_source_selected", "From Selected Prim"),
                selected = sourceMode == ProceduralArraySourceMode.SELECTED_PRIM && hasSelectedPrim,
                enabled = hasSelectedPrim && !isGenerating,
                role = Role.Tab,
                onClick = { onSourceModeChange(ProceduralArraySourceMode.SELECTED_PRIM) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_array_source_selected"),
            )
            ThemedChip(
                label = viewerStringResource("world_build_array_source_preset", "From Preset"),
                selected = sourceMode == ProceduralArraySourceMode.PRESET || !hasSelectedPrim,
                enabled = !isGenerating,
                role = Role.Tab,
                onClick = { onSourceModeChange(ProceduralArraySourceMode.PRESET) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_array_source_preset"),
            )
        }

        if (sourceMode == ProceduralArraySourceMode.PRESET || !hasSelectedPrim) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("build_array_preset_row"),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                for (preset in PrimPreset.entries) {
                    ThemedChip(
                        label = stringResource(preset.labelRes()),
                        selected = selectedPreset == preset,
                        enabled = !isGenerating,
                        role = Role.Tab,
                        onClick = { onSelectedPresetChange(preset) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_array_preset_${preset.name.lowercase()}"),
                    )
                }
            }
        }

        // 3. Mode-specific parametric controls
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            contentPadding = PaddingValues(cardPad),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                when (config.mode) {
                    ProceduralArrayMode.LINEAR -> {
                        ArrayIntStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_count", "Count"),
                            value = config.count,
                            range = 1..LinksetRules.MAX_LINKSET_PRIMS,
                            enabled = !isGenerating,
                            tagPrefix = "build_array_count",
                            onValueChange = { onConfigChange(config.copy(count = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_offset_x", "Offset X"),
                            value = config.linearStep.x,
                            range = -20f..20f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_offset_x",
                            onValueChange = {
                                onConfigChange(config.copy(linearStep = config.linearStep.copy(x = it)))
                            },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_offset_y", "Offset Y"),
                            value = config.linearStep.y,
                            range = -20f..20f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_offset_y",
                            onValueChange = {
                                onConfigChange(config.copy(linearStep = config.linearStep.copy(y = it)))
                            },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_offset_z", "Offset Z"),
                            value = config.linearStep.z,
                            range = -20f..20f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_offset_z",
                            onValueChange = {
                                onConfigChange(config.copy(linearStep = config.linearStep.copy(z = it)))
                            },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_rot_step_z", "Rotation Step Z"),
                            value = config.linearRotationStepDeg.z,
                            range = -180f..180f,
                            step = 5f,
                            decimals = 0,
                            unitSuffix = viewerStringResource("world_build_array_unit_degrees", "°"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_rot_z",
                            onValueChange = {
                                onConfigChange(
                                    config.copy(
                                        linearRotationStepDeg = config.linearRotationStepDeg.copy(z = it),
                                    ),
                                )
                            },
                        )
                    }

                    ProceduralArrayMode.GRID -> {
                        ArrayIntStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_grid_x", "Columns (X)"),
                            value = config.gridColumns,
                            range = 1..32,
                            enabled = !isGenerating,
                            tagPrefix = "build_array_grid_x",
                            onValueChange = { onConfigChange(config.copy(gridColumns = it)) },
                        )
                        ArrayIntStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_grid_y", "Rows (Y)"),
                            value = config.gridRows,
                            range = 1..32,
                            enabled = !isGenerating,
                            tagPrefix = "build_array_grid_y",
                            onValueChange = { onConfigChange(config.copy(gridRows = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_spacing_x", "Spacing X"),
                            value = config.gridSpacingX,
                            range = 0.1f..20f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_spacing_x",
                            onValueChange = { onConfigChange(config.copy(gridSpacingX = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_spacing_y", "Spacing Y"),
                            value = config.gridSpacingY,
                            range = 0.1f..20f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_spacing_y",
                            onValueChange = { onConfigChange(config.copy(gridSpacingY = it)) },
                        )
                    }

                    ProceduralArrayMode.RADIAL -> {
                        ArrayIntStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_count", "Count"),
                            value = config.count,
                            range = 1..LinksetRules.MAX_LINKSET_PRIMS,
                            enabled = !isGenerating,
                            tagPrefix = "build_array_count",
                            onValueChange = { onConfigChange(config.copy(count = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_radius", "Radius"),
                            value = config.radius,
                            range = 0.2f..27f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_radius",
                            onValueChange = { onConfigChange(config.copy(radius = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_arc_angle", "Arc Angle"),
                            value = config.arcAngleDeg,
                            range = 15f..360f,
                            step = 15f,
                            decimals = 0,
                            unitSuffix = viewerStringResource("world_build_array_unit_degrees", "°"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_arc_angle",
                            onValueChange = { onConfigChange(config.copy(arcAngleDeg = it)) },
                        )
                        ArrayAnglePresetRow(
                            presets = RADIAL_ANGLE_PRESETS,
                            selectedAngleDeg = config.arcAngleDeg,
                            enabled = !isGenerating,
                            onSelectAngle = { onConfigChange(config.copy(arcAngleDeg = it)) },
                        )
                        ThemedSwitchRow(
                            title = viewerStringResource("world_build_array_align_tangent", "Align to Tangent"),
                            checked = config.faceCenter,
                            onCheckedChange = { onConfigChange(config.copy(faceCenter = it)) },
                            enabled = !isGenerating,
                            modifier = Modifier.testTag("build_array_align_tangent"),
                        )
                    }

                    ProceduralArrayMode.SPIRAL_STAIRCASE -> {
                        ArrayIntStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_steps", "Steps"),
                            value = config.count,
                            range = 1..LinksetRules.MAX_LINKSET_PRIMS,
                            enabled = !isGenerating,
                            tagPrefix = "build_array_count",
                            onValueChange = { onConfigChange(config.copy(count = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_radius", "Radius"),
                            value = config.radius,
                            range = 0.2f..27f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_radius",
                            onValueChange = { onConfigChange(config.copy(radius = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_rise_per_step", "Rise per Step"),
                            value = config.spiralStepRise,
                            range = -5f..5f,
                            step = 0.05f,
                            decimals = 2,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_spiral_rise",
                            onValueChange = { onConfigChange(config.copy(spiralStepRise = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_total_sweep", "Total Sweep"),
                            value = config.spiralStepAngleDeg,
                            range = -90f..90f,
                            step = 5f,
                            decimals = 1,
                            unitSuffix = viewerStringResource("world_build_array_unit_degrees", "°"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_spiral_sweep",
                            onValueChange = { onConfigChange(config.copy(spiralStepAngleDeg = it)) },
                        )
                        ThemedSwitchRow(
                            title = viewerStringResource("world_build_array_align_tangent", "Align to Tangent"),
                            checked = config.faceCenter,
                            onCheckedChange = { onConfigChange(config.copy(faceCenter = it)) },
                            enabled = !isGenerating,
                            modifier = Modifier.testTag("build_array_align_tangent"),
                        )
                    }

                    ProceduralArrayMode.ARCH -> {
                        ArrayIntStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_voussoirs", "Segments"),
                            value = config.count,
                            range = 1..LinksetRules.MAX_LINKSET_PRIMS,
                            enabled = !isGenerating,
                            tagPrefix = "build_array_count",
                            onValueChange = { onConfigChange(config.copy(count = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_radius", "Radius"),
                            value = config.radius,
                            range = 0.2f..27f,
                            step = 0.25f,
                            unitSuffix = viewerStringResource("world_build_array_unit_meters", "m"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_radius",
                            onValueChange = { onConfigChange(config.copy(radius = it)) },
                        )
                        ArrayFloatStepperSliderRow(
                            label = viewerStringResource("world_build_array_param_span_angle", "Span Angle"),
                            value = config.arcAngleDeg,
                            range = 30f..270f,
                            step = 15f,
                            decimals = 0,
                            unitSuffix = viewerStringResource("world_build_array_unit_degrees", "°"),
                            enabled = !isGenerating,
                            tagPrefix = "build_array_arch_span",
                            onValueChange = { onConfigChange(config.copy(arcAngleDeg = it)) },
                        )
                        ArrayAnglePresetRow(
                            presets = ARCH_ANGLE_PRESETS,
                            selectedAngleDeg = config.arcAngleDeg,
                            enabled = !isGenerating,
                            onSelectAngle = { onConfigChange(config.copy(arcAngleDeg = it)) },
                        )
                        ThemedSwitchRow(
                            title = viewerStringResource("world_build_array_align_curve", "Align to Curve"),
                            checked = config.faceCenter,
                            onCheckedChange = { onConfigChange(config.copy(faceCenter = it)) },
                            enabled = !isGenerating,
                            modifier = Modifier.testTag("build_array_align_tangent"),
                        )
                    }
                }
            }
        }

        // 4. Auto-link & Preflight summary card
        val spanFormatted = formatArrayDecimal(solution.maxSpanMeters, decimals = 1)
        val preflightStateText = when {
            !preflight.canGenerate -> viewerStringResource("world_build_array_preflight_blocked", "Blocked")
            preflight.exceedsLinkDistance -> viewerStringResource("world_build_array_preflight_unlinked", "Unlinked")
            else -> viewerStringResource("world_build_array_preflight_ready", "Ready")
        }
        val preflightSummary = viewerPluralStringResource(
            "world_build_array_preflight_summary",
            "%1\$d / %2\$d prim · %3\$s m max span · %4\$s",
            "%1\$d / %2\$d prims · %3\$s m max span · %4\$s",
            solution.primCount,
            solution.primCount,
            LinksetRules.MAX_LINKSET_PRIMS,
            spanFormatted,
            preflightStateText,
        )

        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            contentPadding = PaddingValues(cardPad),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_array_preflight_card"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedSwitchRow(
                    title = viewerStringResource("world_build_array_auto_link_title", "Auto-link generated prims"),
                    summary = preflightSummary,
                    checked = autoLink && !preflight.exceedsLinkDistance,
                    onCheckedChange = onAutoLinkChange,
                    enabled = !isGenerating && !preflight.exceedsLinkDistance,
                    modifier = Modifier.testTag("build_array_auto_link_switch"),
                )
                val remainingParcelPrims = preflight.remainingParcelPrims
                if (remainingParcelPrims != null) {
                    Text(
                        text = viewerPluralStringResource(
                            "world_build_array_parcel_capacity",
                            "Parcel capacity remaining: %1\$d prim",
                            "Parcel capacity remaining: %1\$d prims",
                            remainingParcelPrims,
                            remainingParcelPrims,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("build_array_parcel_capacity"),
                    )
                }
            }
        }

        // 5. Preflight warning / blocker banners
        if (preflight.exceedsLinkDistance && preflight.canGenerate) {
            ThemedInlineStatusBanner(
                message = viewerStringResource(
                    "world_build_array_warning_span_unlinked",
                    "Span (%1\$s m) exceeds %2\$s m link limit — prims will be generated unlinked.",
                    spanFormatted,
                    formatArrayDecimal(LinksetRules.MAX_LINK_DISTANCE_METERS, decimals = 0),
                ),
                tone = StatusBadgeTone.WARNING,
                modifier = Modifier.testTag("build_array_span_warning_banner"),
            )
        }
        for (blocker in preflight.blockers) {
            ThemedInlineStatusBanner(
                message = blocker.toLocalizedMessage(),
                tone = StatusBadgeTone.ERROR,
                modifier = Modifier.testTag("build_array_blocker_${blocker.tagSuffix()}"),
            )
        }

        // 6. Partial cleanup banner if a previous live generation was cancelled mid-rez
        if (!isGenerating && partialCreatedLocalIds.isNotEmpty()) {
            ThemedInlineStatusBanner(
                message = viewerPluralStringResource(
                    "world_build_array_partial_cleanup_message",
                    "Generation stopped after %1\$d prim was created.",
                    "Generation stopped after %1\$d prims were created.",
                    partialCreatedLocalIds.size,
                    partialCreatedLocalIds.size,
                ),
                tone = StatusBadgeTone.WARNING,
                modifier = Modifier.testTag("build_array_partial_cleanup_banner"),
                bottomAction = {
                    ThemedButton(
                        onClick = onCleanupPartial,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_array_cleanup_partial_btn"),
                    ) {
                        Text(
                            viewerPluralStringResource(
                                "world_build_array_cleanup_partial_action",
                                "Delete %1\$d Partial Prim",
                                "Delete %1\$d Partial Prims",
                                partialCreatedLocalIds.size,
                                partialCreatedLocalIds.size,
                            ),
                        )
                    }
                },
            )
        }

        // 7. Primary Generate / Cancel CTA
        if (isGenerating) {
            val progressText = when (progress?.phase) {
                ProceduralArrayCreatePhase.LINKING -> viewerStringResource("world_build_array_progress_linking", "Linking generated prims…")

                else -> viewerStringResource(
                    "world_build_array_progress_creating",
                    "Generating %1\$d / %2\$d…",
                    progress?.createdCount ?: 0,
                    progress?.totalCount ?: solution.primCount,
                )
            }
            ThemedInlineStatusBanner(
                message = progressText,
                tone = StatusBadgeTone.PRIMARY,
                modifier = Modifier.testTag("build_array_progress_banner"),
            )
            ThemedButton(
                onClick = onCancelGenerate,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_array_cancel_btn"),
            ) {
                Text(viewerStringResource("world_build_array_cancel_action", "Cancel"))
            }
        } else {
            ThemedButton(
                onClick = onGenerate,
                enabled = preflight.canGenerate,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_array_generate_btn"),
            ) {
                Text(
                    viewerPluralStringResource(
                        "world_build_array_generate_action",
                        "Generate %1\$d Prim",
                        "Generate %1\$d Prims",
                        solution.primCount,
                        solution.primCount,
                    ),
                )
            }
        }
    }
}

@Composable
private fun ArrayAnglePresetRow(
    presets: List<Float>,
    selectedAngleDeg: Float,
    enabled: Boolean,
    onSelectAngle: (Float) -> Unit,
) {
    val unitDeg = viewerStringResource("world_build_array_unit_degrees", "°")
    ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
        for (angle in presets) {
            val label = "${formatArrayDecimal(angle, decimals = 0)}$unitDeg"
            ThemedChip(
                label = label,
                selected = abs(selectedAngleDeg - angle) < 0.5f,
                enabled = enabled,
                role = Role.Tab,
                onClick = { onSelectAngle(angle) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_array_angle_${angle.roundToInt()}"),
            )
        }
    }
}

private val ARRAY_STEPPER_INLINE_MIN_WIDTH = 360.dp
private const val ARRAY_STEPPER_STACK_FONT_SCALE = 1.3f

@Composable
private fun ArrayStepperHeaderRow(
    label: String,
    tagPrefix: String,
    spacing: Dp,
    controls: @Composable FlowRowScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val fontScale = currentEffectiveFontScale()

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackControls = maxWidth < ARRAY_STEPPER_INLINE_MIN_WIDTH ||
            fontScale >= ARRAY_STEPPER_STACK_FONT_SCALE
        if (stackControls) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("${tagPrefix}_label"),
                )
                ThemedFlowActionRow(
                    horizontalSpacing = spacing,
                    verticalSpacing = spacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    fillMaxWidth = true,
                    content = controls,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_label"),
                )
                ThemedFlowActionRow(
                    horizontalSpacing = spacing,
                    verticalSpacing = spacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    fillMaxWidth = false,
                    content = controls,
                )
            }
        }
    }
}

@Composable
private fun ArrayIntStepperSliderRow(
    label: String,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    tagPrefix: String,
    onValueChange: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val decreaseCd = viewerStringResource("world_build_array_stepper_decrease_cd", "Decrease %1\$s", label)
    val increaseCd = viewerStringResource("world_build_array_stepper_increase_cd", "Increase %1\$s", label)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        ArrayStepperHeaderRow(
            label = label,
            tagPrefix = tagPrefix,
            spacing = spacing,
        ) {
            ThemedButton(
                onClick = { onValueChange((value - 1).coerceIn(range.first, range.last)) },
                enabled = enabled && value > range.first,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = decreaseCd }
                    .testTag("${tagPrefix}_dec"),
            ) {
                Text("−")
            }
            Text(
                text = formatArrayDecimal(value.toFloat(), decimals = 0),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
                modifier = Modifier.testTag("${tagPrefix}_value"),
            )
            ThemedButton(
                onClick = { onValueChange((value + 1).coerceIn(range.first, range.last)) },
                enabled = enabled && value < range.last,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = increaseCd }
                    .testTag("${tagPrefix}_inc"),
            ) {
                Text("+")
            }
        }
        ThemedSlider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(range.first, range.last)) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = label
                    stateDescription = formatArrayDecimal(value.toFloat(), decimals = 0)
                }
                .testTag("${tagPrefix}_slider"),
        )
    }
}

@Composable
private fun ArrayFloatStepperSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    unitSuffix: String,
    enabled: Boolean,
    tagPrefix: String,
    decimals: Int = 2,
    onValueChange: (Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val decreaseCd = viewerStringResource("world_build_array_stepper_decrease_cd", "Decrease %1\$s", label)
    val increaseCd = viewerStringResource("world_build_array_stepper_increase_cd", "Increase %1\$s", label)
    val formatted = "${formatArrayDecimal(value, decimals = decimals)}$unitSuffix"

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        ArrayStepperHeaderRow(
            label = label,
            tagPrefix = tagPrefix,
            spacing = spacing,
        ) {
            ThemedButton(
                onClick = {
                    val next = ((value - step) / step).roundToInt() * step
                    onValueChange(next.coerceIn(range.start, range.endInclusive))
                },
                enabled = enabled && value > range.start + 1e-4f,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = decreaseCd }
                    .testTag("${tagPrefix}_dec"),
            ) {
                Text("−")
            }
            Text(
                text = formatted,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
                modifier = Modifier.testTag("${tagPrefix}_value"),
            )
            ThemedButton(
                onClick = {
                    val next = ((value + step) / step).roundToInt() * step
                    onValueChange(next.coerceIn(range.start, range.endInclusive))
                },
                enabled = enabled && value < range.endInclusive - 1e-4f,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = increaseCd }
                    .testTag("${tagPrefix}_inc"),
            ) {
                Text("+")
            }
        }
        ThemedSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = { raw ->
                val snapped = (raw / step).roundToInt() * step
                onValueChange(snapped.coerceIn(range.start, range.endInclusive))
            },
            valueRange = range,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = label
                    stateDescription = formatted
                }
                .testTag("${tagPrefix}_slider"),
        )
    }
}

private fun ProceduralArrayMode.labelRes(): Int = when (this) {
    ProceduralArrayMode.LINEAR -> ViewerResourceBridge.stringResByName("world_build_array_mode_linear", "Linear")
    ProceduralArrayMode.GRID -> ViewerResourceBridge.stringResByName("world_build_array_mode_grid", "Grid")
    ProceduralArrayMode.RADIAL -> ViewerResourceBridge.stringResByName("world_build_array_mode_radial", "Radial")
    ProceduralArrayMode.SPIRAL_STAIRCASE -> ViewerResourceBridge.stringResByName("world_build_array_mode_spiral", "Spiral")
    ProceduralArrayMode.ARCH -> ViewerResourceBridge.stringResByName("world_build_array_mode_arch", "Arch")
}

@Composable
private fun ProceduralArrayPreflightBlocker.toLocalizedMessage(): String = when (this) {
    ProceduralArrayPreflightBlocker.NotConnected ->
        viewerStringResource("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected.")

    ProceduralArrayPreflightBlocker.RlvaRezRestricted ->
        viewerStringResource(ViewerHostStringKey.CORE_NOTICE_RLVA_REZ_RESTRICTED)

    ProceduralArrayPreflightBlocker.SourceObjectLockedOrNoModify ->
        viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object.")

    ProceduralArrayPreflightBlocker.EmptyArray ->
        viewerStringResource("world_build_array_blocker_invalid_count", "Array must contain at least 1 prim.")

    is ProceduralArrayPreflightBlocker.LinksetPrimLimitExceeded ->
        viewerPluralStringResource("world_build_array_blocker_too_many_prims", "Requested %1\$d prim exceeds the %2\$d prim limit.", "Requested %1\$d prims exceeds the %2\$d prim limit.", primCount, primCount, maxPrims)

    is ProceduralArrayPreflightBlocker.InsufficientParcelCapacity ->
        viewerPluralStringResource("world_build_array_blocker_parcel_capacity", "Requested %1\$d prim exceeds the %2\$d remaining parcel prims.", "Requested %1\$d prims exceeds the %2\$d remaining parcel prims.", required, required, available)

    ProceduralArrayPreflightBlocker.ParcelCreateDenied ->
        viewerStringResource("world_build_array_blocker_parcel_forbids", "This parcel does not allow creating objects.")
}

private fun ProceduralArrayPreflightBlocker.tagSuffix(): String = when (this) {
    ProceduralArrayPreflightBlocker.NotConnected -> "disconnected"
    ProceduralArrayPreflightBlocker.RlvaRezRestricted -> "rlva"
    ProceduralArrayPreflightBlocker.SourceObjectLockedOrNoModify -> "source_locked"
    ProceduralArrayPreflightBlocker.EmptyArray -> "invalid_count"
    is ProceduralArrayPreflightBlocker.LinksetPrimLimitExceeded -> "too_many_prims"
    is ProceduralArrayPreflightBlocker.InsufficientParcelCapacity -> "parcel_capacity"
    ProceduralArrayPreflightBlocker.ParcelCreateDenied -> "parcel_forbids"
}

private fun formatArrayDecimal(value: Float, decimals: Int): String = String.format(Locale.getDefault(), "%.${decimals}f", value)

private val RADIAL_ANGLE_PRESETS = listOf(90f, 180f, 270f, 360f)
private val ARCH_ANGLE_PRESETS = listOf(90f, 180f, 270f)
