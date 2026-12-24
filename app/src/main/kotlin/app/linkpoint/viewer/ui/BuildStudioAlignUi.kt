package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AlignHorizontalLeft
import androidx.compose.material.icons.automirrored.filled.AlignHorizontalRight
import androidx.compose.material.icons.filled.AlignHorizontalCenter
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens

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
internal fun BuildStudioAlignTab(
    promotedRoots: List<SimObject>,
    anchorRootId: Long?,
    isConnected: Boolean,
    onExecuteAlign: (mode: AlignMode, axis: AlignAxis, edge: AlignEdge, anchorToRoot: Boolean) -> Unit,
    modifier: Modifier = Modifier,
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
    Column(
        modifier = modifier.fillMaxWidth().testTag("build_align_tab"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        if (!hasMultipleLinksets) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                borderColor = cs.outlineVariant,
                modifier = Modifier.fillMaxWidth().testTag("build_align_single_guidance"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Info,
                        contentDescription = null,
                        tint = cs.primary,
                    )
                    Text(
                        text = stringResource(R.string.world_build_align_select_two_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else if (selectedMode == AlignMode.DISTRIBUTE && !canDistribute) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                borderColor = cs.outlineVariant,
                modifier = Modifier.fillMaxWidth().testTag("build_align_distribute_hint"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Info,
                        contentDescription = null,
                        tint = cs.primary,
                    )
                    Text(
                        text = stringResource(R.string.world_build_align_select_three_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 1. Alignment Mode
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            ThemedSectionTitle(stringResource(R.string.world_build_align_mode_section))
            Row(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                AlignModeChip(
                    label = stringResource(R.string.world_build_align_mode_flush),
                    selected = selectedMode == AlignMode.FLUSH,
                    onClick = { selectedMode = AlignMode.FLUSH },
                    modifier = Modifier.weight(1f).testTag("build_align_mode_flush"),
                )
                AlignModeChip(
                    label = stringResource(R.string.world_build_align_mode_stack),
                    selected = selectedMode == AlignMode.STACK,
                    onClick = { selectedMode = AlignMode.STACK },
                    modifier = Modifier.weight(1f).testTag("build_align_mode_stack"),
                )
                AlignModeChip(
                    label = stringResource(R.string.world_build_align_mode_distribute),
                    selected = selectedMode == AlignMode.DISTRIBUTE,
                    onClick = { selectedMode = AlignMode.DISTRIBUTE },
                    modifier = Modifier.weight(1f).testTag("build_align_mode_distribute"),
                )
            }
        }

        // 2. World Axis
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(stringResource(R.string.world_build_align_axis_section))
            Row(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                AlignAxisButton(
                    label = "X",
                    dotColor = cs.error,
                    selected = selectedAxis == AlignAxis.X,
                    onClick = { selectedAxis = AlignAxis.X },
                    modifier = Modifier.weight(1f).testTag("build_align_axis_x"),
                )
                AlignAxisButton(
                    label = "Y",
                    dotColor = cs.primary,
                    selected = selectedAxis == AlignAxis.Y,
                    onClick = { selectedAxis = AlignAxis.Y },
                    modifier = Modifier.weight(1f).testTag("build_align_axis_y"),
                )
                AlignAxisButton(
                    label = "Z",
                    dotColor = cs.tertiary,
                    selected = selectedAxis == AlignAxis.Z,
                    onClick = { selectedAxis = AlignAxis.Z },
                    modifier = Modifier.weight(1f).testTag("build_align_axis_z"),
                )
            }
        }

        // 3. Align Edge or Distribute Action
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(
                stringResource(
                    if (selectedMode == AlignMode.DISTRIBUTE) {
                        R.string.world_build_align_distribute_section
                    } else {
                        R.string.world_build_align_edge_section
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
                    Text(stringResource(R.string.world_build_align_distribute_action))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    AlignEdgeActionButton(
                        label = stringResource(R.string.world_build_align_edge_min),
                        icon = Icons.AutoMirrored.Filled.AlignHorizontalLeft,
                        highlighted = lastEdge == AlignEdge.MIN,
                        enabled = canExecuteEdgeAction,
                        onClick = {
                            lastEdge = AlignEdge.MIN
                            onExecuteAlign(selectedMode, selectedAxis, AlignEdge.MIN, anchorToRoot)
                        },
                        modifier = Modifier.weight(1f).testTag("build_align_edge_min"),
                    )
                    AlignEdgeActionButton(
                        label = stringResource(R.string.world_build_align_edge_center),
                        icon = Icons.Filled.AlignHorizontalCenter,
                        highlighted = lastEdge == AlignEdge.CENTER,
                        enabled = canExecuteEdgeAction,
                        onClick = {
                            lastEdge = AlignEdge.CENTER
                            onExecuteAlign(selectedMode, selectedAxis, AlignEdge.CENTER, anchorToRoot)
                        },
                        modifier = Modifier.weight(1f).testTag("build_align_edge_center"),
                    )
                    AlignEdgeActionButton(
                        label = stringResource(R.string.world_build_align_edge_max),
                        icon = Icons.AutoMirrored.Filled.AlignHorizontalRight,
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
            shape = MaterialTheme.shapes.medium,
            useDefaultBorder = false,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = anchorRootId?.let { id ->
                    stringResource(R.string.world_build_align_anchor_to_root, id)
                } ?: stringResource(R.string.world_build_align_anchor_to_root_generic),
                checked = anchorToRoot,
                enabled = hasMultipleLinksets && selectedMode != AlignMode.DISTRIBUTE,
                onCheckedChange = { anchorToRoot = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding)
                    .testTag("build_align_anchor_switch"),
            )
        }
    }
}

@Composable
private fun AlignModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val chipShape = look.badgeShape
    val containerColor = if (selected) cs.subtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerHigh
    val contentColor = if (selected) cs.primary else cs.onSurfaceVariant
    val borderColor = if (selected) cs.primaryContainer else cs.outlineVariant
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = containerColor,
        contentColor = contentColor,
        shape = chipShape,
        border = look.borderStroke(color = borderColor, width = 1.dp, containerColor = containerColor),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(chipShape)
            .audioSelectable(
                selected = selected,
                role = Role.Tab,
                sound = UiInteractionSound.TAB_SWITCH,
                onClick = onClick,
            ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AlignAxisButton(
    label: String,
    dotColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val borderColor = if (selected) dotColor else cs.outlineVariant
    val borderWidth = if (selected) 2.dp else 1.dp
    val contentColor = if (selected) cs.onSurface else cs.onSurfaceVariant
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerHigh,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.medium,
        border = look.borderStroke(color = borderColor, width = borderWidth),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .audioSelectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterHorizontally),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
            width = 1.dp,
            enforceContrast = false,
        )

        highlighted -> null

        else -> look.borderStroke(color = cs.outlineVariant, width = 1.dp)
    }
    ThemedClickableSurface(
        onClick = onClick,
        enabled = enabled,
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.medium,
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

internal fun resolveAlignAnchorRootId(
    promotedRoots: List<SimObject>,
    fallbackRootId: Long?,
): Long? = promotedRoots.lastOrNull()?.localId ?: fallbackRootId

internal fun formatAlignAxisDescriptor(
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
            AlignEdge.MIN -> resources.getString(R.string.world_build_align_edge_min)
            AlignEdge.CENTER -> resources.getString(R.string.world_build_align_edge_center)
            AlignEdge.MAX -> resources.getString(R.string.world_build_align_edge_max)
        }
        "$sign${axis.name} $edgeName"
    }
}

internal fun formatAlignResultMessage(
    resources: Resources,
    mode: AlignMode,
    movedCount: Int,
    skippedCount: Int,
    axisDescriptor: String,
): String = when (mode) {
    AlignMode.FLUSH -> if (skippedCount > 0) {
        resources.getQuantityString(
            R.plurals.world_build_align_result_flush_skipped,
            movedCount,
            movedCount,
            axisDescriptor,
            skippedCount,
        )
    } else {
        resources.getQuantityString(
            R.plurals.world_build_align_result_flush,
            movedCount,
            movedCount,
            axisDescriptor,
        )
    }

    AlignMode.STACK -> if (skippedCount > 0) {
        resources.getQuantityString(
            R.plurals.world_build_align_result_stack_skipped,
            movedCount,
            movedCount,
            axisDescriptor,
            skippedCount,
        )
    } else {
        resources.getQuantityString(
            R.plurals.world_build_align_result_stack,
            movedCount,
            movedCount,
            axisDescriptor,
        )
    }

    AlignMode.DISTRIBUTE -> if (skippedCount > 0) {
        resources.getQuantityString(
            R.plurals.world_build_align_result_distribute_skipped,
            movedCount,
            movedCount,
            axisDescriptor,
            skippedCount,
        )
    } else {
        resources.getQuantityString(
            R.plurals.world_build_align_result_distribute,
            movedCount,
            movedCount,
            axisDescriptor,
        )
    }
}
