package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val PROFILE_QUICK_ACTIONS_MAX_PRIMARY = 2
val PROFILE_QUICK_ACTIONS_VISIBLE_PRIMARY = listOf("im", "offerTeleport")
val PROFILE_QUICK_ACTIONS_VISIBLE_CHROME = listOf("close", "overflowMenu")
val PROFILE_QUICK_ACTIONS_OVERFLOW_ACTIONS = listOf(
    "pay",
    "inventoryShare",
    "requestTeleport",
    "inviteToGroup",
    "offerCallingCard",
    "addFriend",
    "findOnMap",
    "friendControls",
)
val PROFILE_QUICK_ACTIONS_MODERATION_OVERFLOW = listOf("blockToggle", "reportAbuse")

@Composable
fun ProfileExtrasDialogState.QuickActionsBar(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    showSocialQuickActions: Boolean,
    isConnected: Boolean,
    isBlocked: Boolean,
    friendRecord: Friend?,
    isFriendOfferSent: Boolean,
    resolvedTitle: String,
    onSendIm: (() -> Unit)?,
    onPayResident: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var overflowExpanded by remember(id) { mutableStateOf(false) }

    // Resident quick actions bar (declutter-contracts.v1.json profileQuickActions:
    // at most 2 primary resident actions visible alongside Close and one overflow menu).
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedFlowActionRow {
        if (!isOwnProfile && showSocialQuickActions) {
            onSendIm?.let { imAction ->
                ThemedButton(
                    onClick = imAction,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_im_btn"),
                    variant = ThemedButtonVariant.PRIMARY,
                ) {
                    Icon(LinkpointIcons.Comms.ChatThread, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureSocialR.string.social_profile_action_im))
                }
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    pendingTeleportPrompt = PendingTeleportPrompt(
                        targetId = id,
                        recipientName = resolvedTitle,
                        mode = TeleportMessageMode.OFFER,
                        isFriend = friendRecord != null,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_offer_tp_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.World.TeleportTakeoff, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(UiComponentsR.string.social_profile_extras_offer_tp))
            }
            Box {
                ThemedIconButton(
                    onClick = { overflowExpanded = true },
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
                    onDismissRequest = { overflowExpanded = false },
                    modifier = Modifier.testTag("profile_overflow_menu"),
                ) {
                    onPayResident?.let { payAction ->
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(UiComponentsR.string.social_people_pay_l)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.World.PayLinden, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                overflowExpanded = false
                                payAction()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_pay_btn"),
                        )
                    }
                    if (id != Messages.NULL_UUID) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.inventory_share_action_short)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected,
                            onClick = {
                                overflowExpanded = false
                                host.openInventorySharePicker(id, resolvedTitle)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_share_btn"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureSocialR.string.social_profile_request_tp)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.Comms.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = isConnected,
                        onClick = {
                            overflowExpanded = false
                            pendingTeleportPrompt = PendingTeleportPrompt(
                                targetId = id,
                                recipientName = resolvedTitle,
                                mode = TeleportMessageMode.REQUEST,
                                isFriend = friendRecord != null,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_request_tp_btn"),
                    )
                    if (id != Messages.NULL_UUID) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.social_profile_invite_to_group)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected,
                            onClick = {
                                overflowExpanded = false
                                showGroupInviteDialog = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_invite_group_btn"),
                            playInteractionSound = false,
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.social_profile_offer_calling_card)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.ContactCard, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected,
                            onClick = {
                                overflowExpanded = false
                                val res = runCatching { host.session.offerCallingCard(id) }
                                if (res.isSuccess) {
                                    setStatus(context.getString(FeatureSocialR.string.social_profile_status_calling_card_offered, resolvedTitle))
                                } else {
                                    setStatus(
                                        res.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_offer_calling_card),
                                        isError = true,
                                    )
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_offer_calling_card_btn"),
                        )
                    }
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
                                Icon(
                                    if (isFriendOfferSent) LinkpointIcons.Status.PresenceAway else LinkpointIcons.Avatar.AddFriend,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            enabled = isConnected && !isFriendOfferSent,
                            onClick = {
                                overflowExpanded = false
                                val res = runCatching { host.session.sendFriendRequest(id) }
                                if (res.isSuccess) {
                                    setStatus(
                                        context.getString(FeatureSocialR.string.social_profile_status_sent_friend_request, resolvedTitle),
                                        isError = false,
                                    )
                                } else {
                                    setStatus(
                                        res.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_send_friend_request),
                                        isError = true,
                                    )
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_add_friend_btn"),
                        )
                    } else {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.social_profile_find_on_map)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected && canLocateFriendOnMap(friendRecord, host.session.selfId),
                            onClick = {
                                overflowExpanded = false
                                onDismiss()
                                host.locateFriendOnMap(friendRecord.id)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_find_on_map_btn"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.social_profile_friend_controls)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.ManageAccounts, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                overflowExpanded = false
                                showFriendControlsDialog = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_friend_controls_btn"),
                            playInteractionSound = false,
                        )
                    }
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    ThemedDropdownMenuItem(
                        text = {
                            val menuCs = MaterialTheme.colorScheme
                            Text(
                                text = stringResource(
                                    if (isBlocked) {
                                        UiComponentsR.string.chat_action_unblock
                                    } else {
                                        UiComponentsR.string.shell_more_block
                                    },
                                ),
                                color = if (isBlocked) menuCs.onSurface else menuCs.error,
                            )
                        },
                        leadingIcon = {
                            val menuCs = MaterialTheme.colorScheme
                            Icon(
                                LinkpointIcons.Action.BlockBan,
                                contentDescription = null,
                                tint = if (isBlocked) menuCs.onSurfaceVariant else menuCs.error,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        enabled = isConnected,
                        onClick = {
                            overflowExpanded = false
                            val res = runCatching {
                                if (isBlocked) {
                                    host.session.unmuteEntity(id, resolvedTitle)
                                } else {
                                    host.session.muteEntity(id, resolvedTitle, isObject = false)
                                }
                            }
                            if (res.isSuccess) {
                                setStatus(
                                    context.getString(
                                        if (isBlocked) {
                                            FeatureSocialR.string.social_profile_status_unblocked_resident
                                        } else {
                                            FeatureSocialR.string.social_profile_status_blocked_resident
                                        },
                                        resolvedTitle,
                                    ),
                                )
                            } else {
                                setStatus(
                                    res.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_update_block_status),
                                    isError = true,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_block_btn"),
                    )
                    ThemedDropdownMenuItem(
                        text = {
                            val menuCs = MaterialTheme.colorScheme
                            Text(
                                text = stringResource(UiComponentsR.string.report_abuse_title),
                                color = menuCs.error,
                            )
                        },
                        leadingIcon = {
                            val menuCs = MaterialTheme.colorScheme
                            Icon(
                                LinkpointIcons.Status.ReportAbuse,
                                contentDescription = null,
                                tint = menuCs.error,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            overflowExpanded = false
                            host.openAbuseReport(
                                ViewerHost.AbuseReportTarget(
                                    abuserId = id,
                                    abuserName = resolvedTitle,
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_report_abuse_btn"),
                    )
                }
            }
        }
        ThemedButton(
            onClick = onDismiss,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_close_btn"),
            variant = ThemedButtonVariant.TEXT,
        ) { Text(stringResource(UiComponentsR.string.social_info_close)) }
    }
}

@Composable
fun ProfilePortraitEditCard(
    host: ViewerHost,
    title: String,
    textureId: UUID?,
    pickTag: String,
    clearTag: String,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.listSpacing),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProfileTexturePreview(
                host = host,
                textureId = textureId,
                contentDescription = title,
                isAvatarPortrait = true,
                previewSize = 64.dp,
                modifier = Modifier.size(64.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                if (textureId == null) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_profile_portrait_not_set),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                ThemedFlowActionRow(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onPick,
                        variant = ThemedButtonVariant.TONAL,
                        contentPadding = PaddingValues(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(pickTag),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_profile_portrait_change),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    if (textureId != null) {
                        ThemedButton(
                            onClick = onClear,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(clearTag),
                        ) {
                            Text(
                                text = stringResource(FeatureSocialR.string.social_profile_portrait_clear),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
