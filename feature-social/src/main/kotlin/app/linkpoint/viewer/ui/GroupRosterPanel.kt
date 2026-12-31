package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

enum class GroupRosterFilter {
    ALL,
    MODERATORS,
    MUTED,
}

data class GroupRosterParticipant(
    val id: UUID,
    val name: String,
    val isOnline: Boolean,
    val isNearby: Boolean,
    val isFriend: Boolean,
    val isSavedContact: Boolean,
    val isBlocked: Boolean,
    val isSelf: Boolean,
    val messageCount: Int,
    val isModerator: Boolean = false,
    val isTextMuted: Boolean = false,
    val isVoiceMuted: Boolean = false,
    val isLiveSessionMember: Boolean = false,
    val roleTitle: String? = null,
    val isOwner: Boolean = false,
    val isVoiceSpeaking: Boolean = false,
)

/**
 * Derives the active Group Participant Roster by merging live simulator session participants
 * (`ChatterBoxSessionAgentListUpdates`) with recent group speakers, enriched with friends,
 * nearby radar avatars, saved contacts, resolved names, personal mute list, group member
 * role/owner metadata, and active voice channel speaking state.
 */
fun buildGroupRosterParticipants(
    lines: List<GroupChatEntry>,
    friends: List<Friend>,
    nearby: List<NearbyAvatar>,
    contacts: List<Contact>,
    mutedIds: Set<UUID>,
    selfId: UUID?,
    liveParticipants: Map<UUID, GroupSessionParticipant> = emptyMap(),
    knownNames: Map<UUID, String> = emptyMap(),
    locale: Locale = Locale.getDefault(),
    context: android.content.Context? = null,
    groupMembers: List<GroupMember> = emptyList(),
    voiceParticipants: Map<UUID, VoiceParticipant> = emptyMap(),
    residentFallback: String = "Resident",
    hideNames: Boolean = false,
): List<GroupRosterParticipant> {
    val friendById = friends.associateBy { it.id }
    val nearbyById = nearby.associateBy { it.id }
    val memberById = groupMembers.associateBy { it.agentId }
    val contactIds = contacts.mapTo(HashSet()) { it.id }
    val counts = LinkedHashMap<UUID, Int>()
    val names = LinkedHashMap<UUID, String>()

    for (entry in lines) {
        val speakerId = entry.fromId?.takeUnless { it == Messages.NULL_UUID } ?: continue
        counts[speakerId] = (counts[speakerId] ?: 0) + 1
        val trimmed = entry.fromName.trim()
        if (trimmed.isNotEmpty() && trimmed != "—" && !names.containsKey(speakerId)) {
            names[speakerId] = trimmed
        }
    }

    val allIds = LinkedHashSet<UUID>(liveParticipants.size + counts.size)
    for (id in liveParticipants.keys) {
        if (id != Messages.NULL_UUID) {
            val _ = allIds.add(id)
        }
    }
    for (id in counts.keys) {
        val _ = allIds.add(id)
    }

    val resolvedFallback = context?.getString(ViewerResourceBridge.stringResByName("social_people_resident_fallback", "Resident"))
        ?: residentFallback

    return allIds.map { id ->
        val live = liveParticipants[id]
        val isLive = live != null
        val friend = friendById[id]
        val nearbyAvatar = nearbyById[id]
        val member = memberById[id]
        val isSelf = id == selfId
        val isNearby = !hideNames && nearbyAvatar != null
        val rawName = live?.name?.takeIf { it.isNotBlank() && it != "—" }
            ?: names[id]
            ?: knownNames[id]?.takeIf { it.isNotBlank() && it != "—" }
            ?: friend?.name?.takeIf { it.isNotBlank() }
            ?: nearbyAvatar?.name?.takeIf { it.isNotBlank() }
        val resolvedName = NearbyChatNamePolicy.displaySender(
            name = rawName,
            senderId = id,
            selfId = selfId,
            isObject = false,
            canShowNames = !hideNames,
            localizedFallback = resolvedFallback,
        )
        GroupRosterParticipant(
            id = id,
            name = resolvedName,
            isOnline = isLive || friend?.online == true || isNearby || isSelf,
            isNearby = isNearby,
            isFriend = friend != null,
            isSavedContact = id.toString() in contactIds,
            isBlocked = id in mutedIds,
            isSelf = isSelf,
            messageCount = counts[id] ?: 0,
            isModerator = live?.isModerator == true,
            isTextMuted = live?.isTextMuted == true,
            isVoiceMuted = live?.isVoiceMuted == true,
            isLiveSessionMember = isLive,
            roleTitle = member?.title?.trim()?.takeIf { it.isNotEmpty() && it != "—" },
            isOwner = member?.isOwner == true,
            isVoiceSpeaking = voiceParticipants[id]?.speaking == true,
        )
    }.sortedWith(
        compareByDescending<GroupRosterParticipant> { it.isModerator }
            .thenByDescending { it.isOnline }
            .thenByDescending { it.isNearby }
            .thenBy(LocaleFormatters.stringComparator(locale = locale)) { it.name }
            .thenBy { it.id },
    )
}

@Composable
fun GroupRosterPanel(
    groupName: String,
    participants: List<GroupRosterParticipant>,
    onClose: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onToggleBlock: (UUID, String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    canModerate: Boolean = false,
    pendingMuteOverrides: Map<UUID, Pair<Boolean, Boolean>> = emptyMap(),
    moderationError: String? = null,
    onDismissError: (() -> Unit)? = null,
    moderationStatus: String? = null,
    onDismissStatus: (() -> Unit)? = null,
    onToggleGroupMute: ((UUID, Boolean, Boolean) -> Unit)? = null,
    canEject: Boolean = false,
    pendingEjectIds: Set<UUID> = emptySet(),
    onRequestEject: ((UUID, String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val okColor = lp.ok
    val warnColor = lp.warn
    var selectedFilter by remember { mutableStateOf(GroupRosterFilter.ALL) }

    val selectedStateDesc = stringResource(FeatureSocialR.string.social_chat_group_roster_filter_selected)
    val notSelectedStateDesc = stringResource(FeatureSocialR.string.social_chat_group_roster_filter_not_selected)
    val stateMutedLabel = stringResource(FeatureSocialR.string.social_chat_group_roster_state_muted)
    val stateUnmutedLabel = stringResource(FeatureSocialR.string.social_chat_group_roster_state_unmuted)
    val stateUpdatingLabel = stringResource(FeatureSocialR.string.social_chat_group_roster_state_updating)
    val statusModerator = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_status_moderator", "Moderator"))
    val statusTextMuted = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_status_text_muted", "Text muted"))
    val statusVoiceMuted = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_status_voice_muted", "Voice muted"))
    val statusYou = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_status_you", "You"))
    val statusSilent = stringResource(FeatureSocialR.string.social_chat_group_roster_status_silent)
    val statusNearby = stringResource(FeatureSocialR.string.social_chat_group_roster_status_nearby)
    val statusOnline = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_status_online", "Online"))
    val statusFriend = stringResource(FeatureSocialR.string.social_chat_group_roster_status_friend)
    val statusContact = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_status_contact", "Contact"))
    val statusBlockedPersonally = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_status_blocked_personally", "Blocked personally"))
    val statusActive = stringResource(FeatureSocialR.string.social_chat_group_roster_status_active)
    val openProfileLabel = stringResource(FeatureSocialR.string.social_chat_open_profile)
    val blockPersonallyLabel = stringResource(FeatureSocialR.string.social_chat_group_roster_block_personally)
    val unblockPersonallyLabel = stringResource(FeatureSocialR.string.social_chat_group_roster_unblock_personally)
    val ejectMemberLabel = stringResource(ViewerResourceBridge.stringResByName("group_eject_confirm_action", "Eject Member"))
    val ownerBadgeLabel = stringResource(ViewerResourceBridge.stringResByName("group_member_owner_badge", "Owner"))
    val speakingBadgeLabel = stringResource(FeatureSocialR.string.social_voice_badge_speaking)

    val filteredParticipants = remember(participants, selectedFilter, pendingMuteOverrides) {
        when (selectedFilter) {
            GroupRosterFilter.ALL -> participants

            GroupRosterFilter.MODERATORS -> participants.filter { it.isModerator }

            GroupRosterFilter.MUTED -> participants.filter { p ->
                val pending = pendingMuteOverrides[p.id]
                val effectiveTextMuted = pending?.first ?: p.isTextMuted
                val effectiveVoiceMuted = pending?.second ?: p.isVoiceMuted
                effectiveTextMuted || effectiveVoiceMuted
            }
        }
    }

    val hasModerationBanner = !moderationError.isNullOrBlank() || !moderationStatus.isNullOrBlank()
    ThemedToolPanel(
        title = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster", "Group Roster")),
        subtitle = pluralStringResource(FeatureSocialR.plurals.social_chat_group_roster_subtitle, participants.size, groupName, participants.size),
        onClose = onClose,
        weightBody = true,
        compactBodyHeaderReserve = if (hasModerationBanner) 240.dp else 160.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("group_roster_sheet"),
    ) {
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!isUnifiedScroll) Modifier.weight(1f, fill = false) else Modifier),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
            ) {
                val allSelected = selectedFilter == GroupRosterFilter.ALL
                ThemedChip(
                    selected = allSelected,
                    onClick = { selectedFilter = GroupRosterFilter.ALL },
                    label = { Text(stringResource(FeatureSocialR.string.social_chat_group_roster_filter_all)) },
                    modifier = Modifier
                        .semantics {
                            stateDescription = if (allSelected) selectedStateDesc else notSelectedStateDesc
                        }
                        .testTag("group_roster_filter_all"),
                )
                val moderatorsSelected = selectedFilter == GroupRosterFilter.MODERATORS
                ThemedChip(
                    selected = moderatorsSelected,
                    onClick = { selectedFilter = GroupRosterFilter.MODERATORS },
                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_filter_moderators", "Moderators"))) },
                    modifier = Modifier
                        .semantics {
                            stateDescription = if (moderatorsSelected) selectedStateDesc else notSelectedStateDesc
                        }
                        .testTag("group_roster_filter_moderators"),
                )
                val mutedSelected = selectedFilter == GroupRosterFilter.MUTED
                ThemedChip(
                    selected = mutedSelected,
                    onClick = { selectedFilter = GroupRosterFilter.MUTED },
                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_filter_muted", "Muted"))) },
                    modifier = Modifier
                        .semantics {
                            stateDescription = if (mutedSelected) selectedStateDesc else notSelectedStateDesc
                        }
                        .testTag("group_roster_filter_muted"),
                )
            }

            GroupRosterModerationBanners(
                moderationError = moderationError,
                onDismissError = onDismissError,
                moderationStatus = moderationStatus,
                onDismissStatus = onDismissStatus,
            )

            if (filteredParticipants.isEmpty()) {
                val emptyText = when (selectedFilter) {
                    GroupRosterFilter.ALL -> stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_empty", "No active speakers in this group session yet."))
                    GroupRosterFilter.MODERATORS -> stringResource(FeatureSocialR.string.social_chat_group_roster_empty_moderators)
                    GroupRosterFilter.MUTED -> stringResource(FeatureSocialR.string.social_chat_group_roster_empty_muted)
                }
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("group_roster_empty_state"),
                )
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (!isUnifiedScroll) Modifier.weight(1f, fill = false) else Modifier),
                ) {
                    val stackRowActions = shouldStackCompactRosterActions(
                        containerWidth = maxWidth,
                        canModerate = canModerate,
                        effectiveFontScale = currentEffectiveFontScale(),
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveViewportMaxHeight(
                                viewportFraction = 0.55f,
                                fallbackMaxHeight = 360.dp,
                            )
                            .testTag("group_roster_list"),
                    ) {
                        items(filteredParticipants, key = { it.id }) { p ->
                            val pending = pendingMuteOverrides[p.id]
                            val isPending = pending != null
                            val effectiveTextMuted = pending?.first ?: p.isTextMuted
                            val effectiveVoiceMuted = pending?.second ?: p.isVoiceMuted

                            val statusParts = buildList {
                                if (p.isModerator) add(statusModerator)
                                if (effectiveTextMuted) add(statusTextMuted)
                                if (effectiveVoiceMuted) add(statusVoiceMuted)
                                if (p.isSelf) add(statusYou)
                                if (
                                    p.isLiveSessionMember &&
                                    p.messageCount == 0 &&
                                    !p.isModerator &&
                                    !effectiveTextMuted &&
                                    !effectiveVoiceMuted &&
                                    !p.isSelf
                                ) {
                                    add(statusSilent)
                                }
                                if (p.isNearby) {
                                    add(statusNearby)
                                } else if (p.isOnline) {
                                    add(statusOnline)
                                }
                                if (p.isFriend) add(statusFriend)
                                if (p.isSavedContact && !p.isFriend) add(statusContact)
                                if (p.isBlocked) add(statusBlockedPersonally)
                            }
                            val subtitleText = statusParts.ifEmpty { listOf(statusActive) }.joinToString(" · ")
                            val participantActions: @Composable () -> Unit = {
                                ThemedFlowActionRow(
                                    horizontalSpacing = 0.dp,
                                    verticalSpacing = LocalLinkpointDensity.current.microSpacing,
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                    fillMaxWidth = false,
                                ) {
                                    if (p.isSelf) {
                                        ThemedIconButton(
                                            onClick = { onOpenProfile(p.id, p.name) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTagForPersonId("group_roster_profile", p.id),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Avatar.Profile,
                                                contentDescription = stringResource(
                                                    FeatureSocialR.string.social_chat_group_roster_open_profile_cd,
                                                    p.name,
                                                ),
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    } else if ((canModerate && onToggleGroupMute != null) || (canEject && onRequestEject != null)) {
                                        if (canModerate && onToggleGroupMute != null) {
                                            val textMuteCd = stringResource(
                                                if (effectiveTextMuted) {
                                                    FeatureSocialR.string.social_chat_group_roster_unmute_text_cd
                                                } else {
                                                    FeatureSocialR.string.social_chat_group_roster_mute_text_cd
                                                },
                                                p.name,
                                            )
                                            val textMuteState = when {
                                                isPending -> stateUpdatingLabel
                                                effectiveTextMuted -> stateMutedLabel
                                                else -> stateUnmutedLabel
                                            }
                                            ThemedIconButton(
                                                onClick = {
                                                    onToggleGroupMute(p.id, !effectiveTextMuted, effectiveVoiceMuted)
                                                },
                                                enabled = !isPending,
                                                colors = if (effectiveTextMuted) {
                                                    IconButtonDefaults.iconButtonColors(
                                                        containerColor = MaterialTheme.colorScheme.themedSurfaceTint(warnColor, alpha = 0.16f),
                                                        contentColor = warnColor,
                                                    )
                                                } else {
                                                    IconButtonDefaults.iconButtonColors(
                                                        contentColor = cs.onSurfaceVariant,
                                                    )
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .semantics { stateDescription = textMuteState }
                                                    .testTagForPersonId("group_roster_mute_text", p.id),
                                            ) {
                                                Icon(
                                                    imageVector = if (effectiveTextMuted) {
                                                        LinkpointIcons.Comms.NotificationsMuted
                                                    } else {
                                                        LinkpointIcons.Comms.Chat
                                                    },
                                                    contentDescription = textMuteCd,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }

                                            val voiceMuteCd = stringResource(
                                                if (effectiveVoiceMuted) {
                                                    FeatureSocialR.string.social_chat_group_roster_unmute_voice_cd
                                                } else {
                                                    FeatureSocialR.string.social_chat_group_roster_mute_voice_cd
                                                },
                                                p.name,
                                            )
                                            val voiceMuteState = when {
                                                isPending -> stateUpdatingLabel
                                                effectiveVoiceMuted -> stateMutedLabel
                                                else -> stateUnmutedLabel
                                            }
                                            ThemedIconButton(
                                                onClick = {
                                                    onToggleGroupMute(p.id, effectiveTextMuted, !effectiveVoiceMuted)
                                                },
                                                enabled = !isPending,
                                                colors = if (effectiveVoiceMuted) {
                                                    IconButtonDefaults.iconButtonColors(
                                                        containerColor = MaterialTheme.colorScheme.themedSurfaceTint(warnColor, alpha = 0.16f),
                                                        contentColor = warnColor,
                                                    )
                                                } else {
                                                    IconButtonDefaults.iconButtonColors(
                                                        contentColor = cs.onSurfaceVariant,
                                                    )
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .semantics { stateDescription = voiceMuteState }
                                                    .testTagForPersonId("group_roster_mute_voice", p.id),
                                            ) {
                                                Icon(
                                                    imageVector = if (effectiveVoiceMuted) {
                                                        LinkpointIcons.Media.VoiceMicOff
                                                    } else {
                                                        LinkpointIcons.Media.VoiceMic
                                                    },
                                                    contentDescription = voiceMuteCd,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }

                                        val profileActionTag = personIdTestTag("group_roster_profile", p.id)
                                        val blockActionTag = personIdTestTag("group_roster_block", p.id)
                                        val menuActions = buildList {
                                            add(
                                                OverflowMenuAction(
                                                    label = openProfileLabel,
                                                    icon = LinkpointIcons.Avatar.Profile,
                                                    testTag = profileActionTag,
                                                    onClick = { onOpenProfile(p.id, p.name) },
                                                ),
                                            )
                                            add(
                                                OverflowMenuAction(
                                                    label = if (p.isBlocked) unblockPersonallyLabel else blockPersonallyLabel,
                                                    icon = LinkpointIcons.Action.BlockBan,
                                                    destructive = !p.isBlocked,
                                                    testTag = blockActionTag,
                                                    onClick = { onToggleBlock(p.id, p.name, p.isBlocked) },
                                                ),
                                            )
                                            if (canEject && onRequestEject != null && !p.isOwner) {
                                                val ejectActionTag = personIdTestTag("group_roster_eject", p.id)
                                                add(
                                                    OverflowMenuAction(
                                                        label = ejectMemberLabel,
                                                        icon = LinkpointIcons.Avatar.RemoveBlock,
                                                        enabled = p.id !in pendingEjectIds,
                                                        destructive = true,
                                                        testTag = ejectActionTag,
                                                        onClick = { onRequestEject(p.id, p.name) },
                                                    ),
                                                )
                                            }
                                        }

                                        ThemedOverflowActionMenu(
                                            actions = menuActions,
                                            contentDescription = stringResource(
                                                FeatureSocialR.string.social_chat_group_roster_more_options_cd,
                                                p.name,
                                            ),
                                            iconTint = cs.onSurfaceVariant,
                                            triggerTestTag = personIdTestTag("group_roster_more", p.id),
                                            menuTestTag = personIdTestTag("group_roster_more_menu", p.id),
                                        )
                                    } else {
                                        ThemedIconButton(
                                            onClick = { onOpenProfile(p.id, p.name) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTagForPersonId("group_roster_profile", p.id),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Avatar.Profile,
                                                contentDescription = stringResource(
                                                    FeatureSocialR.string.social_chat_group_roster_open_profile_cd,
                                                    p.name,
                                                ),
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        ThemedIconButton(
                                            onClick = { onToggleBlock(p.id, p.name, p.isBlocked) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTagForPersonId("group_roster_block", p.id),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.BlockBan,
                                                contentDescription = stringResource(
                                                    if (p.isBlocked) {
                                                        FeatureSocialR.string.social_chat_group_roster_unblock_personally_cd
                                                    } else {
                                                        FeatureSocialR.string.social_chat_group_roster_block_personally_cd
                                                    },
                                                    p.name,
                                                ),
                                                tint = if (p.isBlocked) cs.primary else cs.error,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            SafeListItem(
                                leadingContent = {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                            .background(if (p.isOnline) okColor else cs.outlineVariant),
                                    )
                                },
                                headlineContent = {
                                    val roleBadgeLabel = p.roleTitle?.trim()?.takeIf { it.isNotEmpty() }
                                        ?: if (p.isOwner) ownerBadgeLabel else null
                                    ThemedFlowActionRow(
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 4.dp,
                                        itemVerticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = p.name,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (roleBadgeLabel != null) {
                                            ThemedStatusBadge(
                                                label = roleBadgeLabel,
                                                tone = if (p.isOwner) {
                                                    StatusBadgeTone.PRIMARY
                                                } else {
                                                    StatusBadgeTone.NEUTRAL
                                                },
                                                modifier = Modifier.testTagForPersonId("group_roster_role", p.id),
                                            )
                                        }
                                        if (p.isVoiceSpeaking) {
                                            ThemedStatusBadge(
                                                label = speakingBadgeLabel,
                                                icon = LinkpointIcons.Media.VoiceMic,
                                                tone = StatusBadgeTone.POSITIVE,
                                                modifier = Modifier.testTagForPersonId("group_roster_voice", p.id),
                                            )
                                        }
                                    }
                                },
                                supportingContent = {
                                    Text(
                                        text = subtitleText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingContent = if (stackRowActions) null else participantActions,
                                bottomContent = if (stackRowActions) {
                                    {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp),
                                            contentAlignment = Alignment.CenterEnd,
                                        ) {
                                            participantActions()
                                        }
                                    }
                                } else {
                                    null
                                },
                                modifier = Modifier.testTagForPersonId("group_roster_row", p.id),
                            )
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }
                }
            }
        }
    }
}
