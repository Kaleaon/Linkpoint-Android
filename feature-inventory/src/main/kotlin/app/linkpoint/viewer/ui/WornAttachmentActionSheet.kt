package app.linkpoint.viewer.ui

import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.host.R as ViewerHostR
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WornAttachmentActionSheet(
    entry: MergedWornAttachment,
    slotLabel: String,
    fallbackSlotLabel: String,
    liveLocalId: Long?,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    onDismiss: () -> Unit,
    onTouch: (Long) -> Unit,
    onEditInBuildStudio: (Long) -> Unit,
    onAttachTo: (InventoryItem) -> Unit,
    onFindOriginal: (UUID) -> Unit,
    onTakeOff: () -> Unit,
    onDrop: (() -> Unit)? = null,
    rlvaAllowsRez: Boolean = true,
    attachToBlockReason: String? = null,
) {
    val subtitle = if (slotLabel != fallbackSlotLabel) {
        stringResource(InventoryR.string.outfits_worn_attachment_sheet_subtitle, slotLabel)
    } else {
        slotLabel
    }
    val canMutate = isConnected && !isOutfitMutationBusy
    val canActInScene = canMutate && liveLocalId != null
    val canDrop = canActInScene && rlvaAllowsRez
    val sceneUnavailableText = stringResource(InventoryR.string.outfits_worn_attachment_scene_unavailable)
    val touchLabel = stringResource(InventoryR.string.outfits_worn_attachment_touch)
    val editLabel = stringResource(InventoryR.string.outfits_worn_attachment_edit)
    val attachToLabel = stringResource(InventoryR.string.outfits_worn_attachment_attach_to)
    val findOriginalLabel = stringResource(UiComponentsR.string.inventory_action_find_original)
    val takeOffLabel = stringResource(InventoryR.string.social_info_take_off)
    val revealItemId = resolveWornAttachmentRevealItemId(entry)
    val inventoryItem = entry.inventoryItem
    val canDetach = canMutate && (entry.detachItemId != null || liveLocalId != null || entry.localId != null)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = entry.name,
        subtitle = subtitle,
        modifier = Modifier.testTag("worn_attachment_action_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
        ) {
            SafeListItem(
                enabled = canActInScene,
                headlineContent = { Text(touchLabel) },
                supportingContent = {
                    Text(
                        if (liveLocalId != null) {
                            stringResource(InventoryR.string.outfits_worn_attachment_touch_desc)
                        } else {
                            sceneUnavailableText
                        },
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = LinkpointIcons.Action.TouchInteract,
                        contentDescription = null,
                        tint = if (canActInScene) contentCs.primary else LocalContentColor.current,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(touchLabel, entry.name)
                    }
                    .testTag("worn_attachment_action_touch"),
                role = Role.Button,
                onClick = {
                    liveLocalId?.let(onTouch)
                },
            )
            SafeListItem(
                enabled = canActInScene,
                headlineContent = { Text(editLabel) },
                supportingContent = {
                    Text(
                        if (liveLocalId != null) {
                            stringResource(InventoryR.string.outfits_worn_attachment_edit_desc)
                        } else {
                            sceneUnavailableText
                        },
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = LinkpointIcons.System.Sliders,
                        contentDescription = null,
                        tint = if (canActInScene) contentCs.primary else LocalContentColor.current,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(editLabel, entry.name)
                    }
                    .testTag("worn_attachment_action_edit"),
                role = Role.Button,
                onClick = {
                    liveLocalId?.let(onEditInBuildStudio)
                },
            )
            if (inventoryItem != null) {
                val canAttachTo = canMutate && attachToBlockReason == null
                SafeListItem(
                    enabled = canAttachTo,
                    headlineContent = { Text(attachToLabel) },
                    supportingContent = {
                        Text(
                            attachToBlockReason
                                ?: stringResource(InventoryR.string.outfits_worn_attachment_attach_to_desc),
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            tint = if (!canMutate) LocalContentColor.current else contentCs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                AccessibleControlsDefaults.formatEntityActionLabel(attachToLabel, entry.name)
                        }
                        .testTag("worn_attachment_action_attach_to"),
                    role = Role.Button,
                    onClick = {
                        onAttachTo(inventoryItem)
                    },
                )
            }
            if (revealItemId != null) {
                SafeListItem(
                    headlineContent = { Text(findOriginalLabel) },
                    supportingContent = {
                        Text(stringResource(InventoryR.string.outfits_worn_attachment_find_original_desc))
                    },
                    leadingContent = {
                        Icon(
                            imageVector = LinkpointIcons.World.TargetCrosshair,
                            contentDescription = null,
                            tint = contentCs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                AccessibleControlsDefaults.formatEntityActionLabel(findOriginalLabel, entry.name)
                        }
                        .testTag("cof_find_original_${entry.testTagId}"),
                    role = Role.Button,
                    onClick = {
                        onFindOriginal(revealItemId)
                    },
                )
            }
            if (onDrop != null && !entry.isTemporary) {
                val dropLabel = stringResource(UiComponentsR.string.world_hud_action_drop)
                SafeListItem(
                    enabled = canDrop,
                    headlineContent = { Text(dropLabel) },
                    supportingContent = {
                        Text(
                            when {
                                !rlvaAllowsRez -> stringResource(ViewerHostR.string.core_notice_rlva_rez_restricted)
                                liveLocalId != null -> stringResource(InventoryR.string.world_action_drop_desc)
                                else -> sceneUnavailableText
                            },
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ArrowDownward,
                            contentDescription = null,
                            tint = if (canDrop) contentCs.primary else LocalContentColor.current,
                        )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(dropLabel, entry.name)
                        }
                        .testTag("worn_attachment_action_drop"),
                    role = Role.Button,
                    onClick = onDrop,
                )
            }
            SafeListItem(
                enabled = canDetach,
                headlineContent = {
                    Text(
                        text = takeOffLabel,
                        color = if (canDetach) contentCs.error else LocalContentColor.current,
                    )
                },
                supportingContent = {
                    Text(stringResource(InventoryR.string.outfits_worn_attachment_take_off_desc))
                },
                leadingContent = {
                    Icon(
                        imageVector = LinkpointIcons.Action.RemoveCircle,
                        contentDescription = null,
                        tint = if (canDetach) contentCs.error else LocalContentColor.current,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(takeOffLabel, entry.name)
                    }
                    .testTag("worn_attachment_action_take_off"),
                role = Role.Button,
                onClick = onTakeOff,
            )
        }
    }
}
