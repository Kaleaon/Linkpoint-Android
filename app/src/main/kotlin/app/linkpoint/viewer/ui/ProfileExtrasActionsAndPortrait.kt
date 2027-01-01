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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.UUID

@Composable
internal fun ProfileExtrasDialogState.QuickActionsBar(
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
    // Resident quick actions bar (desktop parity: IM, Pay L$, Offer TP, Add Friend, Block/Unblock)
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedFlowActionRow {
        if (!isOwnProfile && showSocialQuickActions) {
            onSendIm?.let { imAction ->
                ThemedButton(
                    onClick = imAction,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_im_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Comms.ChatThread, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_action_im))
                }
            }
            onPayResident?.let { payAction ->
                ThemedButton(
                    onClick = payAction,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_pay_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.World.PayLinden, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.social_people_pay_l))
                }
            }
            if (id != Messages.NULL_UUID) {
                ThemedButton(
                    enabled = isConnected,
                    onClick = { host.openInventorySharePicker(id, resolvedTitle) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_share_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.inventory_share_action_short))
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
                Text(stringResource(R.string.social_profile_extras_offer_tp))
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    pendingTeleportPrompt = PendingTeleportPrompt(
                        targetId = id,
                        recipientName = resolvedTitle,
                        mode = TeleportMessageMode.REQUEST,
                        isFriend = friendRecord != null,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_request_tp_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Comms.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.social_profile_request_tp))
            }
            if (id != Messages.NULL_UUID) {
                ThemedButton(
                    enabled = isConnected,
                    onClick = { showGroupInviteDialog = true },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_invite_group_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Avatar.GroupAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_invite_to_group))
                }
                ThemedButton(
                    enabled = isConnected,
                    onClick = {
                        val res = runCatching { host.session.offerCallingCard(id) }
                        if (res.isSuccess) {
                            setStatus(context.getString(R.string.social_profile_status_calling_card_offered, resolvedTitle))
                        } else {
                            setStatus(
                                res.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_offer_calling_card),
                                isError = true,
                            )
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_offer_calling_card_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Avatar.ContactCard, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_offer_calling_card))
                }
            }
            if (friendRecord == null) {
                ProfileAddFriendActionButton(
                    host = host,
                    id = id,
                    isConnected = isConnected,
                    isFriendOfferSent = isFriendOfferSent,
                    resolvedTitle = resolvedTitle,
                    setStatus = { msg, err -> setStatus(msg, isError = err) },
                )
            } else {
                ThemedButton(
                    enabled = isConnected && canLocateFriendOnMap(friendRecord, host.session.selfId),
                    onClick = {
                        onDismiss()
                        host.locateFriendOnMap(friendRecord.id)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_find_on_map_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_find_on_map))
                }
                ThemedButton(
                    onClick = { showFriendControlsDialog = true },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_friend_controls_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Avatar.ManageAccounts, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_friend_controls))
                }
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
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
                                    R.string.social_profile_status_unblocked_resident
                                } else {
                                    R.string.social_profile_status_blocked_resident
                                },
                                resolvedTitle,
                            ),
                        )
                    } else {
                        setStatus(
                            res.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_update_block_status),
                            isError = true,
                        )
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_block_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(
                    stringResource(
                        if (isBlocked) {
                            R.string.chat_action_unblock
                        } else {
                            R.string.shell_more_block
                        },
                    ),
                )
            }
            ThemedButton(
                onClick = {
                    host.openAbuseReport(
                        ViewerHost.AbuseReportTarget(
                            abuserId = id,
                            abuserName = resolvedTitle,
                        ),
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_report_abuse_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Status.ReportAbuse, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.report_abuse_title))
            }
        }
        ThemedButton(
            onClick = onDismiss,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_close_btn"),
            variant = ThemedButtonVariant.TEXT,
        ) { Text(stringResource(R.string.social_info_close)) }
    }
}

@Composable
internal fun ProfilePortraitEditCard(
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
                        text = stringResource(R.string.social_profile_portrait_not_set),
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
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(pickTag),
                    ) {
                        Text(
                            text = stringResource(R.string.social_profile_portrait_change),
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
                                text = stringResource(R.string.social_profile_portrait_clear),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
