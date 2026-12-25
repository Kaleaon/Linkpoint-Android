package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.WearableCategory
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.UUID

@Composable
internal fun BomChannelInspectorCard(
    diag: BomChannelDiagnostic,
    onSketchChannel: (() -> Unit)? = null,
    onClearLocalPreview: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        borderColor = cs.primary.copy(alpha = 0.45f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(diag.spec.labelRes()),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(
                        if (diag.isHiddenClassic) {
                            R.string.bom_layer_channel_mesh_active
                        } else {
                            R.string.bom_layer_channel_no_mesh_bound
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (diag.isHiddenClassic) cs.primary else cs.onSurfaceVariant,
                )
            }
            if (diag.hasLocalPreview) {
                Text(
                    text = stringResource(R.string.bom_layer_channel_local_preview_active),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.testTag("bom_channel_local_preview_badge"),
                )
            }
            Text(
                text = diag.resolvedTextureId?.let {
                    stringResource(R.string.bom_layer_channel_baked_texture, it.toString().take(8))
                } ?: stringResource(R.string.bom_layer_channel_baked_texture_pending),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            val stackText = if (diag.contributingLayers.isEmpty()) {
                stringResource(R.string.bom_layer_channel_composite_none)
            } else {
                stringResource(
                    R.string.bom_layer_channel_composite_stack,
                    diag.contributingLayers.joinToString(" ${LocaleFormatters.directionalArrow()} ") { layer ->
                        layer.name.ifBlank { context.getString(layer.wearableType.labelRes()) }
                    },
                )
            }
            Text(
                text = stackText,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurface,
            )
            if (onSketchChannel != null || (diag.hasLocalPreview && onClearLocalPreview != null)) {
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                ) {
                    if (onSketchChannel != null) {
                        ThemedHudChip(
                            label = stringResource(
                                R.string.bom_layer_sketch_channel_action,
                                stringResource(diag.spec.shortLabelRes()),
                            ),
                            icon = Icons.Filled.Brush,
                            onClick = onSketchChannel,
                            modifier = Modifier.testTag("bom_channel_sketch_button"),
                        )
                    }
                    if (diag.hasLocalPreview && onClearLocalPreview != null) {
                        ThemedHudChip(
                            label = stringResource(R.string.bom_layer_channel_clear_local_preview),
                            icon = LinkpointIcons.Action.Close,
                            onClick = onClearLocalPreview,
                            modifier = Modifier.testTag("bom_channel_clear_preview_button"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun WearableSlotStackCard(
    stack: WearableSlotStack,
    onAddLayer: () -> Unit,
    onClearSlot: () -> Unit,
    onMoveLayer: (UUID, Int) -> Unit,
    onRemoveLayer: (WornWearable) -> Unit,
    actionsEnabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val slot = stack.wearableType
    val categoryAccent = when (slot.category) {
        WearableCategory.BOM_COMPOSITE -> cs.primary
        WearableCategory.CLOTHING -> cs.secondary
        WearableCategory.BODY_PART -> cs.tertiary
    }
    val channelCaption = when {
        slot.isBodyPart && stack.targetBakeLabels.isEmpty() -> stringResource(R.string.bom_layer_slot_required_body_part)

        stack.targetBakeLabels.isEmpty() -> stringResource(slot.category.labelRes())

        else -> stringResource(
            R.string.bom_layer_slot_category_bakes,
            stringResource(slot.category.labelRes()),
            stack.targetBakeLabels.joinToString(", "),
        )
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = stringResource(slot.labelRes()),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = MaterialTheme.shapes.extraSmall,
                            containerColor = categoryAccent.copy(alpha = 0.16f),
                            useDefaultBorder = false,
                        ) {
                            Text(
                                text = pluralStringResource(R.plurals.bom_layer_count, stack.layers.size, stack.layers.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = categoryAccent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = channelCaption,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (stack.allowsStacking && stack.layers.size > 1) {
                    ThemedIconButton(
                        onClick = onClearSlot,
                        enabled = actionsEnabled,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("bom_clear_slot_${slot.rlvaName}"),
                    ) {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = stringResource(R.string.bom_layer_clear_slot_cd, stringResource(slot.labelRes())),
                            tint = cs.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                ThemedHudChip(
                    label = stringResource(
                        if (stack.allowsStacking) R.string.bom_layer_action_layer else R.string.bom_layer_action_swap,
                    ),
                    icon = LinkpointIcons.Action.Add,
                    enabled = actionsEnabled,
                    onClick = onAddLayer,
                    modifier = Modifier.testTag("bom_add_slot_${slot.rlvaName}"),
                )
            }

            stack.layers.forEachIndexed { idx, layer ->
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = MaterialTheme.shapes.extraSmall,
                    containerColor = cs.surfaceContainer,
                    borderColor = cs.outlineVariant,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = MaterialTheme.shapes.extraSmall,
                            containerColor = cs.surfaceContainerHighest,
                            useDefaultBorder = false,
                        ) {
                            Text(
                                text = when {
                                    stack.layers.size <= 1 -> stringResource(R.string.bom_layer_order_single)
                                    idx == 0 -> stringResource(R.string.bom_layer_order_base)
                                    idx == stack.layers.lastIndex -> stringResource(R.string.bom_layer_order_top, "#${idx + 1}")
                                    else -> "#${idx + 1}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                        }
                        Text(
                            text = layer.name.ifBlank { stringResource(slot.labelRes()) },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        if (stack.allowsStacking && stack.layers.size > 1) {
                            ThemedIconButton(
                                onClick = { onMoveLayer(layer.itemId, -1) },
                                enabled = actionsEnabled && idx > 0,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("bom_layer_down_${layer.itemId}"),
                            ) {
                                Icon(
                                    Icons.Filled.ArrowDownward,
                                    contentDescription = stringResource(R.string.bom_layer_move_down_cd, layer.name),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            ThemedIconButton(
                                onClick = { onMoveLayer(layer.itemId, 1) },
                                enabled = actionsEnabled && idx < stack.layers.lastIndex,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("bom_layer_up_${layer.itemId}"),
                            ) {
                                Icon(
                                    Icons.Filled.ArrowUpward,
                                    contentDescription = stringResource(R.string.bom_layer_move_up_cd, layer.name),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (!layer.isMandatoryBodyPart) {
                            ThemedIconButton(
                                onClick = { onRemoveLayer(layer) },
                                enabled = actionsEnabled,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("bom_layer_remove_${layer.itemId}"),
                            ) {
                                Icon(
                                    Icons.Filled.RemoveCircleOutline,
                                    contentDescription = stringResource(R.string.bom_layer_take_off_cd, layer.name),
                                    tint = cs.error,
                                    modifier = Modifier.size(18.dp),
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
internal fun AttachmentSummaryRow(
    summary: WornAttachmentSummary,
    onDetach: () -> Unit,
    detachEnabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val baseSubtitle = if (summary.isHud) {
        stringResource(R.string.bom_layer_attachment_subtitle_hud, summary.attachmentPointLabel)
    } else {
        summary.attachmentPointLabel
    }
    val subtitle = if (summary.bomChannelsBound.isNotEmpty()) {
        stringResource(
            R.string.bom_layer_attachment_subtitle_bom,
            baseSubtitle,
            summary.bomChannelsBound.joinToString(", "),
        )
    } else {
        baseSubtitle
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = summary.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (summary.bomChannelsBound.isNotEmpty()) cs.primary else cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (summary.detachItemId != null || summary.localId != null) {
                val detachTagSuffix = summary.detachItemId?.toString() ?: summary.key
                ThemedHudChip(
                    label = stringResource(R.string.bom_layer_detach),
                    icon = Icons.Filled.RemoveCircleOutline,
                    enabled = detachEnabled,
                    onClick = onDetach,
                    modifier = Modifier.testTag("bom_detach_$detachTagSuffix"),
                )
            }
        }
    }
}
