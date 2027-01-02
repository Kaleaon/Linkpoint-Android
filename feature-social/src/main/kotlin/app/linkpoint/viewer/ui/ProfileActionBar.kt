package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun ProfileActionBar(
    isOwnProfile: Boolean,
    canShareProfile: Boolean,
    isConnected: Boolean,
    isOnline: Boolean,
    isBlocked: Boolean,
    friendRecord: Friend?,
    isFriendOfferSent: Boolean,
    canLocateFriend: Boolean,
    canInventoryShare: Boolean,
    overflowExpanded: Boolean,
    onEditProfile: () -> Unit,
    onSendIm: () -> Unit,
    onOfferTeleport: () -> Unit,
    onToggleOverflow: () -> Unit,
    onDismissOverflow: () -> Unit,
    onAddFriend: () -> Unit,
    onOpenFriendControls: () -> Unit,
    onFindOnMap: () -> Unit,
    onPayResident: () -> Unit,
    onRequestTeleport: () -> Unit,
    onInventoryShare: () -> Unit,
    onInviteToGroup: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenClassifieds: () -> Unit,
    onOpenNotes: () -> Unit,
    onShareProfile: () -> Unit,
    onReceiveLinden: () -> Unit,
    onCopyName: () -> Unit,
    onReportResident: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val stateTokens = rememberThemedControlStateTokens()
    val offerTpUnavailable = !isConnected || !isOnline
    val offerTpUnavailableState = stringResource(FeatureSocialR.string.profile_offer_tp_unavailable_state)
    val mutedOfferTpColors = ButtonDefaults.outlinedButtonColors(
        containerColor = stateTokens.buttonOutlinedDisabledContainerColor,
        contentColor = stateTokens.buttonOutlinedDisabledContentColor,
        disabledContainerColor = stateTokens.buttonOutlinedDisabledContainerColor,
        disabledContentColor = stateTokens.buttonOutlinedDisabledContentColor,
    )
    val mutedOfferTpBorder = look.borderStroke(color = stateTokens.buttonOutlinedDisabledBorderColor)
    val primaryActions = if (isOwnProfile) {
        listOf(
            AdaptiveCardButtonAction(
                label = stringResource(FeatureSocialR.string.profile_open_editor),
                icon = LinkpointIcons.Action.Edit,
                variant = ThemedButtonVariant.OUTLINED,
                onClick = onEditProfile,
                testTag = "profile_open_editor_btn",
            ),
        )
    } else {
        listOf(
            AdaptiveCardButtonAction(
                label = stringResource(FeatureSocialR.string.social_profile_action_im),
                icon = LinkpointIcons.Comms.ChatThread,
                enabled = canShareProfile,
                variant = ThemedButtonVariant.PRIMARY,
                onClick = onSendIm,
                testTag = "profile_im_btn",
            ),
            AdaptiveCardButtonAction(
                label = stringResource(UiComponentsR.string.social_profile_extras_offer_tp),
                icon = LinkpointIcons.World.TeleportTakeoff,
                enabled = canShareProfile,
                variant = ThemedButtonVariant.OUTLINED,
                border = if (offerTpUnavailable && canShareProfile) mutedOfferTpBorder else null,
                colors = if (offerTpUnavailable && canShareProfile) mutedOfferTpColors else null,
                stateDescription = if (offerTpUnavailable && canShareProfile) offerTpUnavailableState else null,
                onClick = onOfferTeleport,
                testTag = "profile_offer_tp_btn",
            ),
        )
    }

    val overflowControl: @Composable () -> Unit = {
        Box {
            ThemedIconButton(
                onClick = onToggleOverflow,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("profile_overflow_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = stringResource(FeatureSocialR.string.social_profile_more_actions_cd),
                )
            }

            ThemedDropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = onDismissOverflow,
            ) {
                if (!isOwnProfile) {
                    if (friendRecord == null) {
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (isFriendOfferSent) {
                                            FeatureSocialR.string.commerce_grid_search_badge_offered
                                        } else {
                                            UiComponentsR.string.social_profile_extras_add_friend
                                        },
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.AddFriend, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected && canShareProfile && !isFriendOfferSent,
                            onClick = onAddFriend,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_add_friend"),
                        )
                    } else {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.social_profile_friend_controls)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.ManageAccounts, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = onOpenFriendControls,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_friend_controls"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.social_profile_find_on_map)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected && canLocateFriend,
                            onClick = onFindOnMap,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_find_on_map"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(UiComponentsR.string.social_people_pay_l)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.World.PayLinden, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = canShareProfile,
                        onClick = onPayResident,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_pay"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureSocialR.string.social_profile_request_tp)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.Comms.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = isConnected && canShareProfile,
                        onClick = onRequestTeleport,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_request_tp"),
                    )
                    if (canInventoryShare) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.inventory_share_action_short)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected,
                            onClick = onInventoryShare,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_inventory_share"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.social_profile_invite_to_group)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected,
                            onClick = onInviteToGroup,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_invite_group"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (isBlocked) UiComponentsR.string.chat_action_unblock else UiComponentsR.string.shell_more_block,
                                ),
                            )
                        },
                        leadingIcon = {
                            Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = isConnected && canShareProfile,
                        onClick = onToggleMute,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_mute"),
                    )
                }
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureSocialR.string.social_profile_tab_classifieds)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Comms.GroupNotice, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canShareProfile,
                    onClick = onOpenClassifieds,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_classifieds"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureSocialR.string.social_profile_tab_notes)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.RenameAnnotate, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canShareProfile,
                    onClick = onOpenNotes,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_notes"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureSocialR.string.social_profile_share_profile)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canShareProfile,
                    onClick = onShareProfile,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_share"),
                )
                if (isOwnProfile) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureSocialR.string.qr_pass_mode_request_linden)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.World.Currency, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = canShareProfile,
                        onClick = onReceiveLinden,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_receive_linden"),
                    )
                }
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureSocialR.string.social_profile_copy_name)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    onClick = onCopyName,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_copy_name"),
                )
                if (!isOwnProfile) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(UiComponentsR.string.report_abuse_title)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.Status.ReportAbuse, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = canShareProfile,
                        onClick = onReportResident,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_report"),
                    )
                }
            }
        }
    }

    val fontScale = currentEffectiveFontScale()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_action_bar"),
    ) {
        val stackOverflowBelow = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT &&
            fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
        if (stackOverflowBelow) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                AdaptiveCardActionBar(
                    actions = primaryActions,
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.listSpacing,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    overflowControl()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalAlignment = Alignment.Top,
            ) {
                AdaptiveCardActionBar(
                    actions = primaryActions,
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.listSpacing,
                    modifier = Modifier.weight(1f),
                )
                overflowControl()
            }
        }
    }
}
