package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.audioClickable
import java.util.UUID

internal enum class PeopleSearchRelationship {
    SELF,
    FRIEND,
    OFFERED,
    NONE,
}

internal fun resolvePeopleSearchRelationship(
    agentId: UUID,
    selfId: UUID?,
    friendIds: Set<UUID>,
    outgoingFriendRequests: Set<UUID>,
): PeopleSearchRelationship = when {
    selfId != null && agentId == selfId -> PeopleSearchRelationship.SELF
    agentId in friendIds -> PeopleSearchRelationship.FRIEND
    agentId in outgoingFriendRequests -> PeopleSearchRelationship.OFFERED
    else -> PeopleSearchRelationship.NONE
}

internal fun residentAvatarMonogram(fullName: String): String {
    val parts = fullName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return ""
    val first = parts.first().firstOrNull()?.uppercaseChar()?.toString().orEmpty()
    val second = parts.getOrNull(1)?.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
    return (first + second).take(2)
}

@Composable
internal fun PeopleSearchResultsList(
    host: ViewerHost,
    results: List<DirPeopleResult>,
    isConnected: Boolean,
    profileLabel: String,
    disconnectedMsg: String,
    onStatusUpdate: (String?, Boolean) -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
) {
    val ctx = LocalContext.current
    val myFriends by host.session.friends.collectAsStateWithLifecycle()
    val outgoingFriendRequests by host.session.outgoingFriendRequests.collectAsStateWithLifecycle()
    val friendIds = remember(myFriends) { myFriends.mapTo(HashSet()) { it.id } }
    val onlineStatusLabel = stringResource(R.string.presence_status_online)
    val offlineHiddenStatusLabel = stringResource(R.string.commerce_grid_search_status_offline_hidden)
    val friendBadgeLabel = stringResource(R.string.social_people_badge_friend)
    val offeredBadgeLabel = stringResource(R.string.commerce_grid_search_badge_offered)
    val addFriendLabel = stringResource(R.string.social_people_add_friend)
    val imLabel = stringResource(R.string.social_profile_action_im)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(results, key = { it.agentId }) { person ->
            val relationship = resolvePeopleSearchRelationship(
                agentId = person.agentId,
                selfId = host.session.selfId,
                friendIds = friendIds,
                outgoingFriendRequests = outgoingFriendRequests,
            )
            PeopleSearchResultRow(
                person = person,
                relationship = relationship,
                isConnected = isConnected,
                statusLabel = if (person.online) onlineStatusLabel else offlineHiddenStatusLabel,
                friendBadgeLabel = friendBadgeLabel,
                offeredBadgeLabel = offeredBadgeLabel,
                addFriendLabel = addFriendLabel,
                imLabel = imLabel,
                profileLabel = profileLabel,
                onAddFriend = {
                    if (person.agentId != host.session.selfId) {
                        onStatusUpdate(null, true)
                        val dispatched = runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { onStatusUpdate(it, true) },
                        ) {
                            host.session.sendFriendRequest(person.agentId)
                        }
                        if (dispatched) {
                            onStatusUpdate(
                                ctx.getString(
                                    R.string.group_member_friend_request_sent,
                                    LocaleFormatters.isolateBidi(person.fullName),
                                ),
                                false,
                            )
                        }
                    }
                },
                onOpenIm = {
                    host.imTarget.value = person.agentId to person.fullName.ifBlank { "—" }
                },
                onOpenProfile = {
                    onOpenProfile(person.agentId, person.fullName)
                },
            )
        }
    }
}

@Composable
internal fun PeopleSearchResultRow(
    person: DirPeopleResult,
    relationship: PeopleSearchRelationship,
    isConnected: Boolean,
    statusLabel: String,
    friendBadgeLabel: String,
    offeredBadgeLabel: String,
    addFriendLabel: String,
    imLabel: String,
    profileLabel: String,
    onAddFriend: () -> Unit,
    onOpenIm: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val monogram = remember(person.fullName) { residentAvatarMonogram(person.fullName) }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .audioClickable(
                role = Role.Button,
                onClick = onOpenProfile,
            )
            .testTag("grid_search_people_row_${person.agentId}"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(look.badgeShape)
                        .background(cs.primaryContainer)
                        .testTag("grid_search_people_avatar_${person.agentId}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (monogram.isNotEmpty()) {
                        Text(
                            text = monogram,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onPrimaryContainer,
                            maxLines = 1,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = null,
                            tint = cs.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = person.fullName,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (person.online) lp.ok else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when (relationship) {
                    PeopleSearchRelationship.FRIEND -> {
                        ThemedStatusBadge(
                            label = friendBadgeLabel,
                            icon = Icons.Filled.Check,
                            tone = StatusBadgeTone.POSITIVE,
                            stateDescriptionText = friendBadgeLabel,
                            modifier = Modifier.testTag("grid_search_people_relationship_${person.agentId}"),
                        )
                    }

                    PeopleSearchRelationship.OFFERED -> {
                        ThemedStatusBadge(
                            label = offeredBadgeLabel,
                            icon = Icons.Filled.Schedule,
                            tone = StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = offeredBadgeLabel,
                            modifier = Modifier.testTag("grid_search_people_relationship_${person.agentId}"),
                        )
                    }

                    PeopleSearchRelationship.SELF,
                    PeopleSearchRelationship.NONE,
                    -> Unit
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
            ) {
                if (relationship == PeopleSearchRelationship.NONE) {
                    ThemedEntityActionButton(
                        actionLabel = addFriendLabel,
                        entityName = person.fullName,
                        onClick = onAddFriend,
                        style = EntityActionButtonStyle.FILLED,
                        icon = Icons.Filled.PersonAdd,
                        enabled = isConnected,
                        modifier = Modifier.testTag("grid_search_people_add_friend_${person.agentId}"),
                    )
                }
                if (relationship != PeopleSearchRelationship.SELF) {
                    ThemedEntityActionButton(
                        actionLabel = imLabel,
                        entityName = person.fullName,
                        onClick = onOpenIm,
                        style = EntityActionButtonStyle.TONAL,
                        icon = Icons.AutoMirrored.Filled.Chat,
                        modifier = Modifier.testTag("grid_search_people_im_${person.agentId}"),
                    )
                }
                ThemedEntityActionButton(
                    actionLabel = profileLabel,
                    entityName = person.fullName,
                    onClick = onOpenProfile,
                    style = EntityActionButtonStyle.OUTLINED,
                    icon = Icons.Filled.Person,
                    modifier = Modifier.testTag("grid_search_people_profile_${person.agentId}"),
                )
            }
        }
    }
}
