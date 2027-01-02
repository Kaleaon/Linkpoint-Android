package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.TeleportRallyMember
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun TeleportRallyDetailContent(
    rally: TeleportRallyState,
    isConnected: Boolean,
    onResendPending: () -> Unit,
    onStartConference: () -> Unit,
    onDismissRally: () -> Unit,
    onCloseSheet: () -> Unit,
    modifier: Modifier = Modifier,
    showTitleHeader: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
    val spacing = look.densityTokens.listSpacing
    val heading = rally.title.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_rally_card_title", "Teleport Rally")) }
    val pendingIds = rally.pendingOrDeclinedOnlineIds
    val canConference = isConnected && rally.conferenceEligibleIds.size >= 2

    val groupedSections: List<Pair<TeleportRallyMemberStatus, List<TeleportRallyMember>>> = listOf(
        TeleportRallyMemberStatus.ARRIVED,
        TeleportRallyMemberStatus.ACCEPTED,
        TeleportRallyMemberStatus.INVITED,
        TeleportRallyMemberStatus.QUEUED,
        TeleportRallyMemberStatus.DECLINED,
        TeleportRallyMemberStatus.OFFLINE_SLURL_SENT,
    ).mapNotNull { status ->
        val matching = rally.members.filter { it.status == status }
        if (matching.isEmpty()) null else status to matching
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = density.sectionSpacing, vertical = density.cardPadding)
            .testTag("teleport_rally_detail_sheet"),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        if (showTitleHeader) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Text(
                    text = heading,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading(),
                )
                ThemedIconButton(
                    onClick = {
                        emitModalCloseAudio?.invoke()
                        onCloseSheet()
                    },
                    modifier = Modifier.testTag("teleport_rally_sheet_close_btn"),
                    // ui-audio-quiet: onClick emits modal close transition audio via emitModalCloseAudio
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(UiComponentsR.string.social_rally_action_close_details),
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveSheetListHeight(
                    columnScope = this,
                    phoneMaxHeight = 360.dp,
                    phoneMinHeight = 72.dp,
                    useWeightOnBottomSheet = true,
                )
                .testTag("teleport_rally_member_list"),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            if (rally.hostRegionName.isNotBlank()) {
                item(key = "rally_region_label") {
                    Text(
                        text = stringResource(UiComponentsR.string.social_rally_sheet_region_label, rally.hostRegionName),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            if (rally.inviteMessage.isNotBlank()) {
                item(key = "rally_invite_message") {
                    Text(
                        text = stringResource(UiComponentsR.string.social_rally_sheet_message_label, rally.inviteMessage),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            item(key = "rally_action_bar") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    ThemedChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("social_rally_action_resend", "Resend")),
                        icon = LinkpointIcons.Action.Refresh,
                        enabled = isConnected && pendingIds.isNotEmpty(),
                        onClick = onResendPending,
                        modifier = Modifier.testTag("teleport_rally_sheet_resend_btn"),
                    )
                    ThemedChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("social_rally_action_conference", "Conference")),
                        icon = LinkpointIcons.Avatar.NearbyGroup,
                        enabled = canConference,
                        onClick = onStartConference,
                        modifier = Modifier.testTag("teleport_rally_sheet_conference_btn"),
                    )
                    ThemedChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("social_rally_action_dismiss", "Dismiss")),
                        icon = LinkpointIcons.Action.Close,
                        onClick = onDismissRally,
                        modifier = Modifier.testTag("teleport_rally_sheet_dismiss_btn"),
                    )
                }
            }
            item(key = "rally_header_divider") {
                ThemedHorizontalDivider()
            }
            groupedSections.forEach { (status, members) ->
                item(key = "header_${status.name}") {
                    Text(
                        text = "${rallyStatusLabel(status)} (${members.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = rallyStatusTint(status),
                        modifier = Modifier
                            .padding(top = density.microSpacing)
                            .linkpointHeading()
                            .testTag("teleport_rally_group_${status.name.lowercase()}"),
                    )
                }
                items(members, key = { it.agentId }) { member ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = density.microSpacing)
                            .testTagForPersonId("teleport_rally_member", member.agentId),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = member.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            member.replyMessage?.takeIf { it.isNotBlank() }?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            text = rallyStatusLabel(member.status),
                            style = MaterialTheme.typography.labelSmall,
                            color = rallyStatusTint(member.status),
                        )
                    }
                }
            }
        }
    }
}
