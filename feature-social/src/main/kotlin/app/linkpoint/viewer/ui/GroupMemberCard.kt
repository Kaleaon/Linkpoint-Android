package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.themedInteractiveState
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun GroupMemberCard(
    agentId: UUID,
    displayName: String,
    subtitle: String,
    isSelf: Boolean,
    isFriend: Boolean,
    isConnected: Boolean,
    canAssignRoles: Boolean,
    canEject: Boolean,
    canBan: Boolean,
    onOpenProfile: () -> Unit,
    onSendIm: () -> Unit,
    onOfferTeleport: () -> Unit,
    onAddFriend: () -> Unit,
    onAssignRoles: () -> Unit,
    onEject: () -> Unit,
    onBan: () -> Unit,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    isProtected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    if (selectionMode) {
        if (isProtected) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 64.dp)
                    .testTag("group_member_protected_$agentId"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.listSpacing,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = stringResource(FeatureSocialR.string.group_member_protected_label),
                            tint = contentCs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = LocalLinkpoint.current.mutedOnSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(FeatureSocialR.string.group_member_protected_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
            return
        }
        val selectionInteractionSource = remember { MutableInteractionSource() }
        val cardShape = LocalLinkpointLook.current.cardShape
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 64.dp)
                .themedInteractiveState(
                    interactionSource = selectionInteractionSource,
                    shape = cardShape,
                )
                .audioToggleable(
                    value = isSelected,
                    interactionSource = selectionInteractionSource,
                    indication = LocalIndication.current,
                    role = Role.Checkbox,
                    onValueChange = { onToggleSelect?.invoke() },
                )
                .testTag("group_member_card_$agentId"),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedCheckbox(
                    checked = isSelected,
                    onCheckedChange = null,
                    modifier = Modifier.testTag("group_member_checkbox_$agentId"),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = frostedCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }
    var menuExpanded by remember { mutableStateOf(false) }
    val hasOfficerActions = canAssignRoles || canEject || canBan
    val initials = remember(displayName) {
        val parts = displayName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        when {
            parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
            parts.size == 1 && parts[0] != "—" -> parts[0].take(2).uppercase()
            else -> "?"
        }
    }
    ThemedCard(
        onClick = onOpenProfile,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("group_member_card_$agentId"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            ThemedInitialsBadge(
                text = initials,
                baseSize = 40.dp,
                containerColor = innerCs.secondaryContainer,
                contentColor = innerCs.onSecondaryContainer,
                shape = LocalLinkpointLook.current.badgeShape,
                textStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = innerCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                ThemedIconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("group_member_menu_btn_$agentId"),
                ) {
                    Icon(
                        LinkpointIcons.Action.MoreVertical,
                        contentDescription = stringResource(FeatureSocialR.string.group_member_actions_cd),
                    )
                }
                ThemedDropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureSocialR.string.group_member_action_view_profile)) },
                        onClick = {
                            menuExpanded = false
                            onOpenProfile()
                        },
                        modifier = Modifier.testTag("group_member_action_view_profile_$agentId"),
                    )
                    if (!isSelf) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.group_member_action_send_im)) },
                            onClick = {
                                menuExpanded = false
                                onSendIm()
                            },
                            modifier = Modifier.testTag("group_member_action_send_im_$agentId"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(ViewerResourceBridge.stringResByName("social_people_offer_teleport", "Offer Teleport"))) },
                            enabled = isConnected,
                            onClick = {
                                menuExpanded = false
                                onOfferTeleport()
                            },
                            modifier = Modifier.testTag("group_member_action_offer_teleport_$agentId"),
                        )
                        if (!isFriend) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(ViewerResourceBridge.stringResByName("social_profile_extras_add_friend", "Add Friend"))) },
                                enabled = isConnected,
                                onClick = {
                                    menuExpanded = false
                                    onAddFriend()
                                },
                                modifier = Modifier.testTag("group_member_action_add_friend_$agentId"),
                            )
                        }
                    }
                    if (hasOfficerActions) {
                        ThemedHorizontalDivider(
                            modifier = Modifier.testTag("group_member_menu_divider_$agentId"),
                        )
                    }
                    if (canAssignRoles) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.group_action_assign_roles)) },
                            onClick = {
                                menuExpanded = false
                                onAssignRoles()
                            },
                            modifier = Modifier.testTag("group_member_action_assign_roles_$agentId"),
                        )
                    }
                    if (canEject) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_action_eject", "Eject")), color = innerCs.error) },
                            onClick = {
                                menuExpanded = false
                                onEject()
                            },
                            modifier = Modifier.testTag("group_member_action_eject_$agentId"),
                        )
                    }
                    if (canBan) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_action_ban", "Ban")), color = innerCs.error) },
                            onClick = {
                                menuExpanded = false
                                onBan()
                            },
                            modifier = Modifier.testTag("group_member_action_ban_$agentId"),
                        )
                    }
                }
            }
        }
    }
}
