package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.scaledAvatarSize
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun ImComposeResidentCard(
    item: ImComposeResidentItem,
    tab: ImComposeTab,
    friendActionState: ImComposeFriendActionState,
    highlightImAction: Boolean,
    onOpenIm: () -> Unit,
    onAddFriend: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val shapes = resolveImComposeResidentShapeTokens(look)
    val distanceLabel = remember(item.distanceMeters) {
        formatImComposeDistancePill(item.distanceMeters)
    }
    val subtitle = when {
        item.isDirectUuid -> stringResource(FeatureSocialR.string.chat_im_compose_uuid_source)

        tab == ImComposeTab.FRIENDS -> when (item.online) {
            true -> stringResource(FeatureSocialR.string.chat_im_compose_meta_friend_online)
            false -> stringResource(FeatureSocialR.string.chat_im_compose_meta_friend_offline)
            null -> stringResource(ViewerResourceBridge.stringResByName("social_people_badge_friend", "Friend"))
        }

        tab == ImComposeTab.NEARBY -> if (item.isFriend) {
            stringResource(FeatureSocialR.string.chat_im_compose_meta_friend_nearby)
        } else {
            stringResource(FeatureSocialR.string.chat_im_compose_meta_nearby_resident)
        }

        else -> when (item.online) {
            true -> stringResource(ViewerResourceBridge.stringResByName("presence_status_online", "Online"))
            false -> stringResource(ViewerResourceBridge.stringResByName("presence_status_offline", "Offline"))
            null -> stringResource(ViewerResourceBridge.stringResByName("social_people_status_unknown", "Status unknown"))
        }
    }
    val showStatusDot = !item.isDirectUuid && (tab == ImComposeTab.FRIENDS || item.online != null)
    val isOnline = item.online == true
    val showMonogram = item.isFriend || tab == ImComposeTab.FRIENDS
    val monogram = remember(item.name) { residentMonogramInitials(item.name) }
    val imActionLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_action_im", "IM"))
    val imActionCd = stringResource(FeatureSocialR.string.chat_im_compose_action_im_cd, item.name)
    val addActionLabel = stringResource(FeatureSocialR.string.chat_im_compose_action_add)
    val addActionCd = stringResource(FeatureSocialR.string.chat_im_compose_action_add_cd, item.name)
    val pendingLabel = stringResource(FeatureSocialR.string.chat_im_compose_action_pending)
    val pendingCd = stringResource(FeatureSocialR.string.chat_im_compose_action_pending_cd, item.name)
    val offeredLabel = stringResource(FeatureSocialR.string.chat_im_compose_action_offered)
    val friendBadgeLabel = stringResource(FeatureSocialR.string.chat_im_compose_action_friend)

    ThemedClickableSurface(
        onClick = onOpenIm,
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        color = cs.surfaceContainerLow,
        border = look.cardBorder,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTagForPersonId("im_compose_resident_row", item.agentId),
    ) {
        val contentCs = MaterialTheme.colorScheme
        AdaptiveContentActionRow(
            modifier = Modifier.padding(horizontal = look.densityTokens.cardPadding, vertical = look.densityTokens.rowVerticalPadding),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
            content = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val avatarSize = scaledAvatarSize(40.dp)
                    Box(
                        modifier = Modifier.defaultMinSize(minWidth = avatarSize, minHeight = avatarSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        val avatarBorder = look.cardBorder
                        ThemedInitialsBadge(
                            text = if (showMonogram) monogram else "",
                            baseSize = 40.dp,
                            containerColor = contentCs.surfaceContainerHigh,
                            contentColor = if (isOnline) contentCs.onSurface else contentCs.onSurfaceVariant,
                            modifier = Modifier.testTagForPersonId("im_compose_avatar", item.agentId),
                            shape = shapes.avatarShape,
                            textStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            border = avatarBorder,
                            fallbackContent = {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.Profile,
                                    contentDescription = null,
                                    tint = contentCs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                        )
                        if (showStatusDot) {
                            val dotCd = stringResource(
                                if (isOnline) ViewerResourceBridge.stringResByName("presence_status_online", "Online") else ViewerResourceBridge.stringResByName("presence_status_offline", "Offline"),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(11.dp)
                                    .clip(shapes.statusDotShape)
                                    .background(if (isOnline) lp.ok else contentCs.outline)
                                    .themedBorder(
                                        color = contentCs.surfaceContainerLow,
                                        width = LocalLinkpointLook.current.emphasisBorderWidth(2.dp),
                                        shape = shapes.statusDotShape,
                                        enforceContrast = false,
                                        allowOnRetroBevel = true,
                                        allowOnTonal = true,
                                    )
                                    .semantics { contentDescription = dotCd }
                                    .testTagForPersonId(
                                        if (isOnline) "im_compose_online_dot" else "im_compose_offline_dot",
                                        item.agentId,
                                    ),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            actions = {
                if (distanceLabel != null) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = contentCs.surfaceContainer,
                        contentPadding = PaddingValues(horizontal = look.densityTokens.textButtonHorizontalPadding, vertical = look.densityTokens.microSpacing),
                        modifier = Modifier.testTagForPersonId("im_compose_distance_pill", item.agentId),
                    ) {
                        Text(
                            text = distanceLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                when (friendActionState) {
                    ImComposeFriendActionState.FRIEND -> {
                        ThemedStatusBadge(
                            label = friendBadgeLabel,
                            tone = StatusBadgeTone.POSITIVE,
                            stateDescriptionText = friendBadgeLabel,
                            modifier = Modifier.testTagForPersonId("im_compose_friend_badge", item.agentId),
                        )
                    }

                    ImComposeFriendActionState.PENDING -> {
                        Box(
                            modifier = Modifier
                                .clip(look.badgeShape)
                                .background(contentCs.surfaceContainerHigh)
                                .padding(horizontal = look.densityTokens.textButtonHorizontalPadding, vertical = look.densityTokens.microSpacing)
                                .semantics { contentDescription = pendingCd }
                                .testTagForPersonId("im_compose_pending_badge", item.agentId),
                        ) {
                            Text(
                                text = pendingLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    ImComposeFriendActionState.OFFERED -> {
                        ThemedStatusBadge(
                            label = offeredLabel,
                            tone = StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = offeredLabel,
                            modifier = Modifier.testTagForPersonId("im_compose_offered_badge", item.agentId),
                        )
                    }

                    ImComposeFriendActionState.ADD -> {
                        ThemedButton(
                            onClick = onAddFriend,
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = look.densityTokens.listSpacing, vertical = 0.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = addActionCd }
                                .testTagForPersonId("im_compose_add_friend_button", item.agentId),
                        ) {
                            Text(
                                text = addActionLabel,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    ImComposeFriendActionState.NONE -> Unit
                }

                ThemedButton(
                    onClick = onOpenIm,
                    variant = if (highlightImAction) {
                        ThemedButtonVariant.PRIMARY
                    } else {
                        ThemedButtonVariant.OUTLINED
                    },
                    contentPadding = PaddingValues(horizontal = look.densityTokens.cardPadding, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = imActionCd }
                        .testTagForPersonId("im_compose_im_button", item.agentId),
                ) {
                    Text(
                        text = imActionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
        )
    }
}
