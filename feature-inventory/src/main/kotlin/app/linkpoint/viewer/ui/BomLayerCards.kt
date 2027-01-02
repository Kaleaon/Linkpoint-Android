package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTintedBadge
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun BomChannelInspectorCard(
    diag: BomChannelDiagnostic,
    onSketchChannel: (() -> Unit)? = null,
    onClearLocalPreview: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        borderColor = cs.primary,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(diag.spec.labelRes()),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(
                        if (diag.isHiddenClassic) {
                            FeatureInventoryR.string.bom_layer_channel_mesh_active
                        } else {
                            FeatureInventoryR.string.bom_layer_channel_no_mesh_bound
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (diag.isHiddenClassic) contentCs.primary else contentCs.onSurfaceVariant,
                )
            }
            if (diag.hasLocalPreview) {
                Text(
                    text = stringResource(FeatureInventoryR.string.bom_layer_channel_local_preview_active),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.primary,
                    modifier = Modifier.testTag("bom_channel_local_preview_badge"),
                )
            }
            Text(
                text = diag.resolvedTextureId?.let {
                    stringResource(FeatureInventoryR.string.bom_layer_channel_baked_texture, it.toString().take(8))
                } ?: stringResource(FeatureInventoryR.string.bom_layer_channel_baked_texture_pending),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
            val stackText = if (diag.contributingLayers.isEmpty()) {
                stringResource(FeatureInventoryR.string.bom_layer_channel_composite_none)
            } else {
                stringResource(
                    FeatureInventoryR.string.bom_layer_channel_composite_stack,
                    diag.contributingLayers.joinToString(" ${LocaleFormatters.directionalArrow()} ") { layer ->
                        layer.name.ifBlank { context.getString(layer.wearableType.labelRes()) }
                    },
                )
            }
            Text(
                text = stackText,
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurface,
            )
            if (onSketchChannel != null || (diag.hasLocalPreview && onClearLocalPreview != null)) {
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                ) {
                    if (onSketchChannel != null) {
                        ThemedChip(
                            label = stringResource(
                                FeatureInventoryR.string.bom_layer_sketch_channel_action,
                                stringResource(diag.spec.shortLabelRes()),
                            ),
                            icon = LinkpointIcons.Action.Brush,
                            onClick = onSketchChannel,
                            modifier = Modifier.testTag("bom_channel_sketch_button"),
                        )
                    }
                    if (diag.hasLocalPreview && onClearLocalPreview != null) {
                        ThemedChip(
                            label = stringResource(FeatureInventoryR.string.bom_layer_channel_clear_local_preview),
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
fun WearableSlotStackCard(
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
        slot.isBodyPart && stack.targetBakeLabels.isEmpty() -> stringResource(ViewerResourceBridge.stringResByName("bom_layer_slot_required_body_part", "Required base body part"))

        stack.targetBakeLabels.isEmpty() -> stringResource(slot.category.labelRes())

        else -> stringResource(
            FeatureInventoryR.string.bom_layer_slot_category_bakes,
            stringResource(slot.category.labelRes()),
            stack.targetBakeLabels.joinToString(", "),
        )
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                        ThemedTintedBadge(
                            text = pluralStringResource(FeatureInventoryR.plurals.bom_layer_count, stack.layers.size, stack.layers.size),
                            tintColor = categoryAccent,
                            tintAlpha = 0.16f,
                            horizontalPadding = LocalLinkpointDensity.current.compactSpacing,
                        )
                    }
                    Text(
                        text = channelCaption,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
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
                            LinkpointIcons.Action.ClearList,
                            contentDescription = stringResource(FeatureInventoryR.string.bom_layer_clear_slot_cd, stringResource(slot.labelRes())),
                            tint = contentCs.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                ThemedChip(
                    label = stringResource(
                        if (stack.allowsStacking) FeatureInventoryR.string.bom_layer_action_layer else FeatureInventoryR.string.bom_layer_action_swap,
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
                    containerColor = contentCs.surfaceContainer,
                    modifier = Modifier.testTag("bom_layer_row_${layer.itemId}"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = contentCs.surfaceContainerHighest,
                            useDefaultBorder = false,
                            allowBorderlessInBrutalist = false,
                        ) {
                            Text(
                                text = when {
                                    stack.layers.size <= 1 -> stringResource(FeatureInventoryR.string.bom_layer_order_single)
                                    idx == 0 -> stringResource(FeatureInventoryR.string.bom_layer_order_base)
                                    idx == stack.layers.lastIndex -> stringResource(FeatureInventoryR.string.bom_layer_order_top, "#${idx + 1}")
                                    else -> "#${idx + 1}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
                            )
                        }
                        Text(
                            text = layer.name.ifBlank { stringResource(slot.labelRes()) },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(horizontal = LocalLinkpointDensity.current.microSpacing),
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
                                    LinkpointIcons.Nav.ArrowDownward,
                                    contentDescription = stringResource(FeatureInventoryR.string.bom_layer_move_down_cd, layer.name),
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
                                    LinkpointIcons.Nav.ArrowUpward,
                                    contentDescription = stringResource(FeatureInventoryR.string.bom_layer_move_up_cd, layer.name),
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
                                    LinkpointIcons.Action.RemoveCircle,
                                    contentDescription = stringResource(FeatureInventoryR.string.bom_layer_take_off_cd, layer.name),
                                    tint = contentCs.error,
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
fun AttachmentSummaryRow(
    summary: WornAttachmentSummary,
    onDetach: () -> Unit,
    detachEnabled: Boolean = true,
    detachBlockReason: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val detachLabel = stringResource(ViewerResourceBridge.stringResByName("bom_layer_detach", "Detach"))
    val effectiveDetachEnabled = detachEnabled && detachBlockReason == null
    val detachAccessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        if (detachBlockReason != null) "$detachLabel ($detachBlockReason)" else detachLabel,
        summary.name,
    )
    val baseSubtitle = if (summary.isHud) {
        stringResource(ViewerResourceBridge.stringResByName("bom_layer_attachment_subtitle_hud", "%1\$s · HUD"), summary.attachmentPointLabel)
    } else {
        summary.attachmentPointLabel
    }
    val subtitle = if (summary.bomChannelsBound.isNotEmpty()) {
        stringResource(
            ViewerResourceBridge.stringResByName("bom_layer_attachment_subtitle_bom", "%1\$s · BoM: %2\$s"),
            baseSubtitle,
            summary.bomChannelsBound.joinToString(", "),
        )
    } else {
        baseSubtitle
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                    color = if (summary.bomChannelsBound.isNotEmpty()) contentCs.primary else contentCs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detachBlockReason != null) {
                    val detachTagSuffix = summary.detachItemId?.toString() ?: summary.key
                    Text(
                        text = detachBlockReason,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("bom_detach_lock_$detachTagSuffix"),
                    )
                }
            }
            if (summary.detachItemId != null || summary.localId != null) {
                val detachTagSuffix = summary.detachItemId?.toString() ?: summary.key
                ThemedChip(
                    label = detachLabel,
                    icon = LinkpointIcons.Action.RemoveCircle,
                    enabled = effectiveDetachEnabled,
                    accessibilityLabel = detachAccessibilityLabel,
                    onClick = onDetach,
                    modifier = Modifier.testTag("bom_detach_$detachTagSuffix"),
                )
            }
        }
    }
}
