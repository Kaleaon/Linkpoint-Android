package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/** Atomic multi-object position change recorded for one-tap batch Undo / Redo. */
data class BuildBatchPositionTransition(
    val label: String,
    val beforePositions: Map<Long, Vec3>,
    val afterPositions: Map<Long, Vec3>,
)

/**
 * Bounded pure-Kotlin undo/redo stack for multi-object batch position edits (e.g. Build Studio Align).
 * Stores explicit before/after root position maps per transition so changing selections across
 * multiple alignments never corrupts unrelated objects.
 */
class BuildBatchPositionHistory(
    private val maxCapacity: Int = DEFAULT_CAPACITY,
) {
    init {
        require(maxCapacity >= 1) { "maxCapacity must be >= 1, was $maxCapacity" }
    }

    private val entries = ArrayDeque<BuildBatchPositionTransition>(maxCapacity)
    private var cursor: Int = -1

    val canUndo: Boolean
        get() = cursor >= 0

    val canRedo: Boolean
        get() = cursor + 1 < entries.size

    val current: BuildBatchPositionTransition?
        get() = entries.getOrNull(cursor)

    val nextRedo: BuildBatchPositionTransition?
        get() = entries.getOrNull(cursor + 1)

    fun record(transition: BuildBatchPositionTransition) {
        if (transition.afterPositions.isEmpty() || transition.beforePositions == transition.afterPositions) {
            return
        }
        while (entries.size - 1 > cursor) {
            val _ = entries.removeLast()
        }
        entries.addLast(transition)
        cursor = entries.size - 1
        while (entries.size > maxCapacity) {
            val _ = entries.removeFirst()
            cursor = (cursor - 1).coerceAtLeast(0)
        }
    }

    fun undo(): BuildBatchPositionTransition? {
        if (!canUndo) return null
        val transition = entries[cursor]
        cursor -= 1
        return transition
    }

    fun redo(): BuildBatchPositionTransition? {
        if (!canRedo) return null
        cursor += 1
        return entries[cursor]
    }

    companion object {
        const val DEFAULT_CAPACITY = 50
    }
}

@Composable
fun BuildStudioAlignTab(
    promotedRoots: List<SimObject>,
    anchorRootId: Long?,
    isConnected: Boolean,
    onExecuteAlign: (mode: AlignMode, axis: AlignAxis, edge: AlignEdge, anchorToRoot: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val cs = MaterialTheme.colorScheme
    var selectedMode by rememberSaveable { mutableStateOf(AlignMode.FLUSH) }
    var selectedAxis by rememberSaveable { mutableStateOf(AlignAxis.X) }
    var lastEdge by rememberSaveable { mutableStateOf(AlignEdge.MAX) }
    var anchorToRoot by rememberSaveable { mutableStateOf(false) }

    val hasMultipleLinksets = promotedRoots.size >= 2
    val canDistribute = promotedRoots.size >= 3
    val canExecuteEdgeAction = isConnected && hasMultipleLinksets
    val canExecuteDistribute = isConnected && canDistribute

    val density = LocalLinkpointLook.current.densityTokens
    val alignExpanded = sectionState.isExpanded(BuildStudioSectionIds.ALIGN_CONTROLS)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_align_controls),
        expanded = alignExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.ALIGN_CONTROLS) },
        containerModifier = modifier.fillMaxWidth().testTag("build_align_tab"),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.ALIGN_CONTROLS)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            if (!hasMultipleLinksets) {
                ThemedAccordionBodyContainer(
                    containerColor = cs.surfaceContainerLow,
                    boxedContentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    modifier = Modifier.fillMaxWidth().testTag("build_align_single_guidance"),
                ) { contentPadding ->
                    val contentCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(contentPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Info,
                            contentDescription = null,
                            tint = contentCs.primary,
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_align_select_two_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else if (selectedMode == AlignMode.DISTRIBUTE && !canDistribute) {
                ThemedAccordionBodyContainer(
                    containerColor = cs.surfaceContainerLow,
                    boxedContentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    modifier = Modifier.fillMaxWidth().testTag("build_align_distribute_hint"),
                ) { contentPadding ->
                    val frostedCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(contentPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Info,
                            contentDescription = null,
                            tint = frostedCs.primary,
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_align_select_three_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 1. Alignment Mode
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_align_mode_section))
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = AlignMode.FLUSH,
                            label = stringResource(BuildStudioR.string.world_build_align_mode_flush),
                            testTag = "build_align_mode_flush",
                        ),
                        ThemedSegmentedOption(
                            value = AlignMode.STACK,
                            label = stringResource(BuildStudioR.string.world_build_align_mode_stack),
                            testTag = "build_align_mode_stack",
                        ),
                        ThemedSegmentedOption(
                            value = AlignMode.DISTRIBUTE,
                            label = stringResource(BuildStudioR.string.world_build_align_mode_distribute),
                            testTag = "build_align_mode_distribute",
                        ),
                    ),
                    selectedValue = selectedMode,
                    onSelect = { selectedMode = it },
                    compact = true,
                )
            }

            // 2. World Axis
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_align_axis_section))
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = AlignAxis.X,
                            label = "X",
                            leadingIndicatorColor = cs.error,
                            testTag = "build_align_axis_x",
                        ),
                        ThemedSegmentedOption(
                            value = AlignAxis.Y,
                            label = "Y",
                            leadingIndicatorColor = cs.primary,
                            testTag = "build_align_axis_y",
                        ),
                        ThemedSegmentedOption(
                            value = AlignAxis.Z,
                            label = "Z",
                            leadingIndicatorColor = cs.tertiary,
                            testTag = "build_align_axis_z",
                        ),
                    ),
                    selectedValue = selectedAxis,
                    onSelect = { selectedAxis = it },
                    role = Role.RadioButton,
                    fillMaxWidth = true,
                    compact = true,
                )
            }

            // 3. Align Edge or Distribute Action
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                ThemedSectionTitle(
                    stringResource(
                        if (selectedMode == AlignMode.DISTRIBUTE) {
                            BuildStudioR.string.world_build_align_distribute_section
                        } else {
                            BuildStudioR.string.world_build_align_edge_section
                        },
                    ),
                )
                if (selectedMode == AlignMode.DISTRIBUTE) {
                    ThemedButton(
                        enabled = canExecuteDistribute,
                        onClick = {
                            onExecuteAlign(AlignMode.DISTRIBUTE, selectedAxis, AlignEdge.CENTER, false)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .testTag("build_align_distribute_apply"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_align_distribute_action))
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        AlignEdgeActionButton(
                            label = stringResource(BuildStudioR.string.world_build_align_edge_min),
                            icon = LinkpointIcons.Layout.AlignHorizontalLeft,
                            highlighted = lastEdge == AlignEdge.MIN,
                            enabled = canExecuteEdgeAction,
                            onClick = {
                                lastEdge = AlignEdge.MIN
                                onExecuteAlign(selectedMode, selectedAxis, AlignEdge.MIN, anchorToRoot)
                            },
                            modifier = Modifier.weight(1f).testTag("build_align_edge_min"),
                        )
                        AlignEdgeActionButton(
                            label = stringResource(BuildStudioR.string.world_build_align_edge_center),
                            icon = LinkpointIcons.Layout.AlignHorizontalCenter,
                            highlighted = lastEdge == AlignEdge.CENTER,
                            enabled = canExecuteEdgeAction,
                            onClick = {
                                lastEdge = AlignEdge.CENTER
                                onExecuteAlign(selectedMode, selectedAxis, AlignEdge.CENTER, anchorToRoot)
                            },
                            modifier = Modifier.weight(1f).testTag("build_align_edge_center"),
                        )
                        AlignEdgeActionButton(
                            label = stringResource(BuildStudioR.string.world_build_align_edge_max),
                            icon = LinkpointIcons.Layout.AlignHorizontalRight,
                            highlighted = lastEdge == AlignEdge.MAX,
                            enabled = canExecuteEdgeAction,
                            onClick = {
                                lastEdge = AlignEdge.MAX
                                onExecuteAlign(selectedMode, selectedAxis, AlignEdge.MAX, anchorToRoot)
                            },
                            modifier = Modifier.weight(1f).testTag("build_align_edge_max"),
                        )
                    }
                }
            }

            // 4. Anchor Switch Row
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedSwitchRow(
                    title = anchorRootId?.let { id ->
                        stringResource(BuildStudioR.string.world_build_align_anchor_to_root, id)
                    } ?: stringResource(BuildStudioR.string.world_build_align_anchor_to_root_generic),
                    checked = anchorToRoot,
                    enabled = hasMultipleLinksets && selectedMode != AlignMode.DISTRIBUTE,
                    onCheckedChange = { anchorToRoot = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                            ),
                        )
                        .testTag("build_align_anchor_switch"),
                )
            }
        }
    }
}

@Composable
private fun AlignEdgeActionButton(
    label: String,
    icon: ImageVector,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val stateTokens = rememberThemedControlStateTokens()
    val containerColor = when {
        !enabled -> stateTokens.chipDisabledContainerColor
        highlighted -> cs.primaryContainer
        else -> cs.surfaceContainerHigh
    }
    val contentColor = when {
        !enabled -> stateTokens.chipDisabledContentColor
        highlighted -> cs.onPrimaryContainer
        else -> cs.onSurfaceVariant
    }
    val border = when {
        !enabled -> look.borderStroke(
            color = stateTokens.chipDisabledBorderColor,
            enforceContrast = false,
        )

        highlighted -> null

        else -> look.borderStroke()
    }
    ThemedClickableSurface(
        onClick = onClick,
        enabled = enabled,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        modifier = modifier
            .defaultMinSize(minHeight = 52.dp)
            .semantics { selected = highlighted && enabled },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterVertically),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (highlighted && enabled) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

fun resolveAlignAnchorRootId(
    promotedRoots: List<SimObject>,
    fallbackRootId: Long?,
): Long? = promotedRoots.lastOrNull()?.localId ?: fallbackRootId

fun formatAlignAxisDescriptor(
    resources: Resources,
    mode: AlignMode,
    axis: AlignAxis,
    edge: AlignEdge,
): String = when (mode) {
    AlignMode.DISTRIBUTE -> axis.name

    AlignMode.FLUSH, AlignMode.STACK -> {
        val sign = when (edge) {
            AlignEdge.MIN -> "-"
            AlignEdge.CENTER -> ""
            AlignEdge.MAX -> "+"
        }
        val edgeName = when (edge) {
            AlignEdge.MIN -> resources.getString(BuildStudioR.string.world_build_align_edge_min)
            AlignEdge.CENTER -> resources.getString(BuildStudioR.string.world_build_align_edge_center)
            AlignEdge.MAX -> resources.getString(BuildStudioR.string.world_build_align_edge_max)
        }
        "$sign${axis.name} $edgeName"
    }
}

fun formatAlignResultMessage(
    resources: Resources,
    mode: AlignMode,
    movedCount: Int,
    skippedCount: Int,
    axisDescriptor: String,
): String = when (mode) {
    AlignMode.FLUSH -> if (skippedCount > 0) {
        resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_align_result_flush_skipped", "Aligned %1\$d linkset to %2\$s · Skipped %3\$d locked", "Aligned %1\$d linksets to %2\$s · Skipped %3\$d locked"),
            movedCount,
            movedCount,
            axisDescriptor,
            skippedCount,
        )
    } else {
        resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_align_result_flush", "Aligned %1\$d linkset to %2\$s · Tap Undo to revert", "Aligned %1\$d linksets to %2\$s · Tap Undo to revert"),
            movedCount,
            movedCount,
            axisDescriptor,
        )
    }

    AlignMode.STACK -> if (skippedCount > 0) {
        resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_align_result_stack_skipped", "Stacked %1\$d linkset along %2\$s · Skipped %3\$d locked", "Stacked %1\$d linksets along %2\$s · Skipped %3\$d locked"),
            movedCount,
            movedCount,
            axisDescriptor,
            skippedCount,
        )
    } else {
        resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_align_result_stack", "Stacked %1\$d linkset along %2\$s · Tap Undo to revert", "Stacked %1\$d linksets along %2\$s · Tap Undo to revert"),
            movedCount,
            movedCount,
            axisDescriptor,
        )
    }

    AlignMode.DISTRIBUTE -> if (skippedCount > 0) {
        resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_align_result_distribute_skipped", "Distributed %1\$d linkset along %2\$s · Skipped %3\$d locked", "Distributed %1\$d linksets along %2\$s · Skipped %3\$d locked"),
            movedCount,
            movedCount,
            axisDescriptor,
            skippedCount,
        )
    } else {
        resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_align_result_distribute", "Distributed %1\$d linkset along %2\$s · Tap Undo to revert", "Distributed %1\$d linksets along %2\$s · Tap Undo to revert"),
            movedCount,
            movedCount,
            axisDescriptor,
        )
    }
}
