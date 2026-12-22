package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TeleportRallyMember
import app.linkpoint.core.model.TeleportRallyMemberStatus
import app.linkpoint.core.model.TeleportRallyState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton

/**
 * Compact live status card displayed in [FriendsScreen] while a batch teleport rally is active.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TeleportRallyStatusCard(
    rally: TeleportRallyState,
    isConnected: Boolean,
    onExpandDetails: () -> Unit,
    onResendPending: () -> Unit,
    onStartConference: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val heading = rally.title.ifBlank { stringResource(R.string.social_rally_card_title) }
    val pendingIds = rally.pendingOrDeclinedOnlineIds
    val canConference = isConnected && rally.conferenceEligibleIds.size >= 2

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("teleport_rally_status_card"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Icon(
                    imageVector = Icons.Filled.Place,
                    contentDescription = null,
                    tint = cs.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = heading,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (rally.hostRegionName.isNotBlank()) {
                        Text(
                            text = rally.hostRegionName,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (rally.onlineTotalCount > 0) {
                    Text(
                        text = stringResource(
                            R.string.social_rally_progress_summary,
                            rally.arrivedCount,
                            rally.onlineTotalCount,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier.testTag("teleport_rally_progress_text"),
                    )
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("teleport_rally_dismiss_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.social_rally_action_dismiss),
                    )
                }
            }

            if (rally.onlineTotalCount > 0) {
                val fraction = (rally.progressPercent / 100f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(look.tileShape)
                        .background(cs.surfaceVariant),
                ) {
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(6.dp)
                                .clip(look.tileShape)
                                .background(cs.primary),
                        )
                    }
                }
            }

            if (rally.offlineSlurlSentCount > 0) {
                Text(
                    text = pluralStringResource(
                        R.plurals.social_rally_offline_sent_badge,
                        rally.offlineSlurlSentCount,
                        rally.offlineSlurlSentCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("teleport_rally_offline_badge"),
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.social_rally_action_details),
                    icon = Icons.Filled.ExpandMore,
                    onClick = onExpandDetails,
                    modifier = Modifier.testTag("teleport_rally_details_btn"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.social_rally_action_resend),
                    icon = Icons.Filled.Refresh,
                    enabled = isConnected && pendingIds.isNotEmpty(),
                    onClick = onResendPending,
                    modifier = Modifier.testTag("teleport_rally_resend_btn"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.social_rally_action_conference),
                    icon = Icons.Filled.Groups,
                    enabled = canConference,
                    onClick = onStartConference,
                    modifier = Modifier.testTag("teleport_rally_conference_btn"),
                )
            }
        }
    }
}

/**
 * Expandable modal bottom sheet listing grouped teleport rally participants and quick actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TeleportRallyDetailSheet(
    rally: TeleportRallyState,
    isConnected: Boolean,
    onResendPending: () -> Unit,
    onStartConference: () -> Unit,
    onDismissRally: () -> Unit,
    onCloseSheet: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onCloseSheet,
        paneTitleText = rally.title.ifBlank { stringResource(R.string.social_rally_card_title) },
        sheetState = sheetState,
    ) {
        TeleportRallyDetailContent(
            rally = rally,
            isConnected = isConnected,
            onResendPending = onResendPending,
            onStartConference = onStartConference,
            onDismissRally = {
                onDismissRally()
                onCloseSheet()
            },
            onCloseSheet = onCloseSheet,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TeleportRallyDetailContent(
    rally: TeleportRallyState,
    isConnected: Boolean,
    onResendPending: () -> Unit,
    onStartConference: () -> Unit,
    onDismissRally: () -> Unit,
    onCloseSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val heading = rally.title.ifBlank { stringResource(R.string.social_rally_card_title) }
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
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("teleport_rally_detail_sheet"),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Text(
                text = heading,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            ThemedIconButton(
                onClick = onCloseSheet,
                modifier = Modifier.testTag("teleport_rally_sheet_close_btn"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.social_rally_action_dismiss),
                )
            }
        }

        if (rally.hostRegionName.isNotBlank()) {
            Text(
                text = stringResource(R.string.social_rally_sheet_region_label, rally.hostRegionName),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        if (rally.inviteMessage.isNotBlank()) {
            Text(
                text = stringResource(R.string.social_rally_sheet_message_label, rally.inviteMessage),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            ThemedHudChip(
                label = stringResource(R.string.social_rally_action_resend),
                icon = Icons.Filled.Refresh,
                enabled = isConnected && pendingIds.isNotEmpty(),
                onClick = onResendPending,
                modifier = Modifier.testTag("teleport_rally_sheet_resend_btn"),
            )
            ThemedHudChip(
                label = stringResource(R.string.social_rally_action_conference),
                icon = Icons.Filled.Groups,
                enabled = canConference,
                onClick = onStartConference,
                modifier = Modifier.testTag("teleport_rally_sheet_conference_btn"),
            )
            ThemedHudChip(
                label = stringResource(R.string.social_rally_action_dismiss),
                icon = Icons.Filled.Close,
                onClick = onDismissRally,
                modifier = Modifier.testTag("teleport_rally_sheet_dismiss_btn"),
            )
        }

        ThemedHorizontalDivider()

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .testTag("teleport_rally_member_list"),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            groupedSections.forEach { (status, members) ->
                item(key = "header_${status.name}") {
                    Text(
                        text = "${rallyStatusLabel(status)} (${members.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = rallyStatusTint(status),
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .testTag("teleport_rally_group_${status.name.lowercase()}"),
                    )
                }
                items(members, key = { it.agentId }) { member ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("teleport_rally_member_${member.agentId}"),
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

@Composable
private fun rallyStatusLabel(status: TeleportRallyMemberStatus): String = when (status) {
    TeleportRallyMemberStatus.QUEUED -> stringResource(R.string.social_rally_status_queued)
    TeleportRallyMemberStatus.INVITED -> stringResource(R.string.social_rally_status_invited)
    TeleportRallyMemberStatus.ACCEPTED -> stringResource(R.string.social_rally_status_accepted)
    TeleportRallyMemberStatus.ARRIVED -> stringResource(R.string.social_rally_status_arrived)
    TeleportRallyMemberStatus.DECLINED -> stringResource(R.string.social_rally_status_declined)
    TeleportRallyMemberStatus.OFFLINE_SLURL_SENT -> stringResource(R.string.social_rally_status_offline_slurl_sent)
}

@Composable
private fun rallyStatusTint(status: TeleportRallyMemberStatus): Color {
    val cs = MaterialTheme.colorScheme
    return when (status) {
        TeleportRallyMemberStatus.ARRIVED -> cs.primary

        TeleportRallyMemberStatus.ACCEPTED -> cs.secondary

        TeleportRallyMemberStatus.DECLINED -> cs.error

        TeleportRallyMemberStatus.QUEUED,
        TeleportRallyMemberStatus.INVITED,
        TeleportRallyMemberStatus.OFFLINE_SLURL_SENT,
        -> cs.onSurfaceVariant
    }
}
