package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun WornAttachmentRowCard(
    entry: MergedWornAttachment,
    resolvedSlotLabel: String,
    matchedComplexity: AttachmentComplexity?,
    maxAvatarComplexity: Int,
    isHud: Boolean = false,
    liveLocalId: Long? = null,
    canTouch: Boolean = false,
    touchBlockReason: String? = null,
    onTouch: (Long) -> Unit = {},
    canDetach: Boolean,
    detachBlockReason: String? = null,
    onDetach: () -> Unit,
    onOpenActions: () -> Unit,
    isSelected: Boolean = false,
    onSelect: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val attachmentActionsLabel = stringResource(FeatureInventoryR.string.outfits_attachment_actions_cd)
    val touchLabel = stringResource(FeatureInventoryR.string.outfits_worn_attachment_touch)
    val detachLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_detach", "Detach"))
    val showInlineTouch = isHud && liveLocalId != null
    val effectiveCanTouch = canTouch && touchBlockReason == null
    val effectiveCanDetach = canDetach && detachBlockReason == null
    val touchAccessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        if (touchBlockReason != null) "$touchLabel ($touchBlockReason)" else touchLabel,
        entry.name,
    )
    val detachAccessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        if (detachBlockReason != null) "$detachLabel ($detachBlockReason)" else detachLabel,
        entry.name,
    )
    val rowActionLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        attachmentActionsLabel,
        entry.name,
    )
    ThemedSurface(
        onClick = onSelect ?: onOpenActions,
        selected = isSelected,
        role = ThemedSurfaceRole.TILE,
        containerColor = if (isSelected) cs.secondaryContainer else cs.surfaceContainerLow,
        modifier = Modifier
            .semantics {
                role = Role.Button
                onClick(label = rowActionLabel, action = null)
            }
            .testTag("cof_attachment_row_${entry.testTagId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = entry.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isHud) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = contentCs.secondaryContainer,
                                modifier = Modifier.testTag("cof_attachment_hud_badge_${entry.testTagId}"),
                            ) {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_hud_badge", "HUD")),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = contentCs.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = resolvedSlotLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("cof_attachment_slot_${entry.testTagId}"),
                    )
                    if (detachBlockReason != null) {
                        Text(
                            text = detachBlockReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("cof_attachment_detach_lock_${entry.testTagId}"),
                        )
                    }
                    if (showInlineTouch && touchBlockReason != null && touchBlockReason != detachBlockReason) {
                        Text(
                            text = touchBlockReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("cof_attachment_touch_lock_${entry.testTagId}"),
                        )
                    }
                }
                if (matchedComplexity != null) {
                    val isHeavy = isHeavyAttachmentComplexity(
                        score = matchedComplexity.score,
                        maxAvatarComplexity = maxAvatarComplexity,
                    )
                    Text(
                        text = stringResource(
                            ViewerResourceBridge.stringResByName("outfits_arc_item_badge", "ARC %1\$s"),
                            formatArcInteger(matchedComplexity.score),
                        ),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = if (isHeavy) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isHeavy) contentCs.secondary else contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("cof_attachment_arc_${entry.testTagId}"),
                    )
                }
                if (!showInlineTouch) {
                    ThemedChip(
                        label = detachLabel,
                        icon = LinkpointIcons.Action.Decrease,
                        enabled = effectiveCanDetach,
                        accessibilityLabel = detachAccessibilityLabel,
                        onClick = onDetach,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cof_detach_${entry.testTagId}"),
                    )
                }
                ThemedEntityIconButton(
                    icon = LinkpointIcons.Action.MoreVertical,
                    actionLabel = attachmentActionsLabel,
                    entityName = entry.name,
                    iconSize = 20.dp,
                    onClick = onOpenActions,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("cof_attachment_more_${entry.testTagId}"),
                )
            }
            if (showInlineTouch) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    ThemedChip(
                        label = touchLabel,
                        icon = LinkpointIcons.Avatar.GestureHand,
                        active = true,
                        enabled = effectiveCanTouch,
                        accessibilityLabel = touchAccessibilityLabel,
                        onClick = { onTouch(liveLocalId) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cof_attachment_touch_${entry.testTagId}"),
                    )
                    ThemedChip(
                        label = detachLabel,
                        icon = LinkpointIcons.Action.Decrease,
                        enabled = effectiveCanDetach,
                        accessibilityLabel = detachAccessibilityLabel,
                        onClick = onDetach,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cof_detach_${entry.testTagId}"),
                    )
                }
            }
        }
    }
}
