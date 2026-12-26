package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WornAttachmentActionSheet(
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
    attachToBlockReason: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val subtitle = if (slotLabel != fallbackSlotLabel) {
        stringResource(R.string.outfits_worn_attachment_sheet_subtitle, slotLabel)
    } else {
        slotLabel
    }
    val canMutate = isConnected && !isOutfitMutationBusy
    val canActInScene = canMutate && liveLocalId != null
    val sceneUnavailableText = stringResource(R.string.outfits_worn_attachment_scene_unavailable)
    val touchLabel = stringResource(R.string.outfits_worn_attachment_touch)
    val editLabel = stringResource(R.string.outfits_worn_attachment_edit)
    val attachToLabel = stringResource(R.string.outfits_worn_attachment_attach_to)
    val findOriginalLabel = stringResource(R.string.inventory_action_find_original)
    val takeOffLabel = stringResource(R.string.social_info_take_off)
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
        ) {
            SafeListItem(
                headlineContent = { Text(touchLabel) },
                supportingContent = {
                    Text(
                        if (liveLocalId != null) {
                            stringResource(R.string.outfits_worn_attachment_touch_desc)
                        } else {
                            sceneUnavailableText
                        },
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = null,
                        tint = if (canActInScene) cs.primary else cs.onSurfaceVariant,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canActInScene)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(touchLabel, entry.name)
                    }
                    .audioClickable(enabled = canActInScene, role = Role.Button) {
                        liveLocalId?.let(onTouch)
                    }
                    .testTag("worn_attachment_action_touch"),
            )
            SafeListItem(
                headlineContent = { Text(editLabel) },
                supportingContent = {
                    Text(
                        if (liveLocalId != null) {
                            stringResource(R.string.outfits_worn_attachment_edit_desc)
                        } else {
                            sceneUnavailableText
                        },
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = LinkpointIcons.System.Sliders,
                        contentDescription = null,
                        tint = if (canActInScene) cs.primary else cs.onSurfaceVariant,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canActInScene)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(editLabel, entry.name)
                    }
                    .audioClickable(enabled = canActInScene, role = Role.Button) {
                        liveLocalId?.let(onEditInBuildStudio)
                    }
                    .testTag("worn_attachment_action_edit"),
            )
            if (inventoryItem != null) {
                val canAttachTo = canMutate && attachToBlockReason == null
                SafeListItem(
                    headlineContent = { Text(attachToLabel) },
                    supportingContent = {
                        Text(
                            attachToBlockReason
                                ?: stringResource(R.string.outfits_worn_attachment_attach_to_desc),
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(canAttachTo)
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                AccessibleControlsDefaults.formatEntityActionLabel(attachToLabel, entry.name)
                        }
                        .audioClickable(enabled = canAttachTo, role = Role.Button) {
                            onAttachTo(inventoryItem)
                        }
                        .testTag("worn_attachment_action_attach_to"),
                )
            }
            if (revealItemId != null) {
                SafeListItem(
                    headlineContent = { Text(findOriginalLabel) },
                    supportingContent = {
                        Text(stringResource(R.string.outfits_worn_attachment_find_original_desc))
                    },
                    leadingContent = {
                        Icon(
                            imageVector = LinkpointIcons.World.TargetCrosshair,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                AccessibleControlsDefaults.formatEntityActionLabel(findOriginalLabel, entry.name)
                        }
                        .audioClickable(role = Role.Button) {
                            onFindOriginal(revealItemId)
                        }
                        .testTag("cof_find_original_${entry.testTagId}"),
                )
            }
            if (onDrop != null && !entry.isTemporary) {
                val dropLabel = stringResource(R.string.world_hud_action_drop)
                SafeListItem(
                    headlineContent = { Text(dropLabel) },
                    supportingContent = {
                        Text(
                            if (liveLocalId != null) {
                                stringResource(R.string.world_action_drop_desc)
                            } else {
                                sceneUnavailableText
                            },
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.ArrowDownward,
                            contentDescription = null,
                            tint = if (canActInScene) cs.primary else cs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(canActInScene)
                        .semantics(mergeDescendants = true) {
                            contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(dropLabel, entry.name)
                        }
                        .audioClickable(enabled = canActInScene, role = Role.Button, onClick = onDrop)
                        .testTag("worn_attachment_action_drop"),
                )
            }
            SafeListItem(
                headlineContent = {
                    Text(
                        text = takeOffLabel,
                        color = if (canDetach) cs.error else cs.onSurfaceVariant,
                    )
                },
                supportingContent = {
                    Text(stringResource(R.string.outfits_worn_attachment_take_off_desc))
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Filled.RemoveCircleOutline,
                        contentDescription = null,
                        tint = if (canDetach) cs.error else cs.onSurfaceVariant,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canDetach)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(takeOffLabel, entry.name)
                    }
                    .audioClickable(enabled = canDetach, role = Role.Button, onClick = onTakeOff)
                    .testTag("worn_attachment_action_take_off"),
            )
        }
    }
}
