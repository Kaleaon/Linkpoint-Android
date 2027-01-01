package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.isLocalGroupModerator
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.ChatAnnouncementLabels
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.formatBadgeCount
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

fun recordSentAndClearDraft(
    host: ViewerHost,
    key: ChatDraftKey,
    outgoingText: String,
) {
    host.chatSentHistory.record(key, outgoingText)
    host.chatDrafts.clear(key)
}

fun resolveTranslatedOutgoingPayload(
    outgoingText: String,
    currentDraftText: String,
    replyTranslateEnabled: Boolean,
    outgoingPreview: OutgoingTranslationPreviewState,
): String = if (
    replyTranslateEnabled &&
    (outgoingText == currentDraftText || outgoingPreview.sourceText == outgoingText.trim()) &&
    !outgoingPreview.isExcluded &&
    !outgoingPreview.translatedText.isNullOrBlank()
) {
    outgoingPreview.translatedText ?: outgoingText
} else {
    outgoingText
}

@Composable
fun GroupThreadSwitcherStrip(
    displayedGroups: List<GroupInfo>,
    openGroupId: UUID?,
    activeSessions: Set<UUID>,
    unreadGroups: Map<UUID, Int>,
    unreadGroupNotices: Map<UUID, Int>,
    onSelectGroup: (GroupInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        modifier = modifier.fillMaxWidth(),
    ) {
        val activeGroupIndex = openGroupId?.let { activeId ->
            displayedGroups.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
        }
        val partitionedGroups = partitionImSwitcherIndices(
            totalCount = displayedGroups.size,
            activeIndex = activeGroupIndex,
        )
        val groupOptions = partitionedGroups.inline.map { groupIndex ->
            val g = displayedGroups[groupIndex]
            val unreadCount = (unreadGroups[g.id] ?: 0) + (unreadGroupNotices[g.id] ?: 0)
            val unreadCd = if (unreadCount > 0) {
                pluralStringResource(ViewerResourceBridge.pluralResByName("notif_unread_messages_count", "%1\$d unread message", "%1\$d unread messages"), unreadCount, unreadCount)
            } else {
                null
            }
            ThemedSegmentedOption<UUID?>(
                value = g.id,
                label = g.name.ifBlank { "—" },
                icon = if (g.id in activeSessions) LinkpointIcons.Avatar.NearbyGroup else null,
                badgeCount = unreadCount,
                badgeContentDescription = unreadCd,
                badgeTag = if (unreadCount > 0) groupIdTestTag("group_thread_chip_unread", g.id) else null,
                testTag = groupIdTestTag("group_thread_chip", g.id),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                .testTag("group_thread_switcher_strip"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
        ) {
            ThemedSegmentedSelector(
                options = groupOptions,
                selectedValue = openGroupId,
                onSelect = { selectedId ->
                    if (selectedId != null) {
                        displayedGroups.firstOrNull { it.id == selectedId }?.let(onSelectGroup)
                    }
                },
                scrollable = false,
                wrapContentRows = true,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            if (partitionedGroups.overflow.isNotEmpty()) {
                val overflowActions = partitionedGroups.overflow.map { groupIndex ->
                    val g = displayedGroups[groupIndex]
                    val unreadCount = (unreadGroups[g.id] ?: 0) + (unreadGroupNotices[g.id] ?: 0)
                    val baseName = g.name.ifBlank { "—" }
                    val badgeLabel = formatBadgeCount(unreadCount)
                    val overflowLabel = if (badgeLabel != null) {
                        "${LocaleFormatters.isolateBidi(baseName)} ($badgeLabel)"
                    } else {
                        baseName
                    }
                    OverflowMenuAction(
                        label = overflowLabel,
                        icon = if (g.id in activeSessions) LinkpointIcons.Avatar.NearbyGroup else null,
                        testTag = groupIdTestTag("group_thread_overflow", g.id),
                        onClick = { onSelectGroup(g) },
                    )
                }
                ThemedOverflowActionMenu(
                    actions = overflowActions,
                    contentDescription = stringResource(
                        FeatureSocialR.string.chat_group_switcher_more_cd,
                        overflowActions.size,
                    ),
                    triggerTestTag = "group_thread_switcher_overflow_button",
                    menuTestTag = "group_thread_switcher_overflow_menu",
                )
            }
        }
    }
    ThemedHorizontalDivider()
}

@Composable
fun GroupHeaderRosterToggle(
    groupId: UUID,
    rostersFlow: StateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>,
    isOpen: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val groupRosters by rostersFlow.collectAsStateWithLifecycle()
    val liveParticipantCount = groupRosters[groupId]?.size ?: 0
    val countBadgeText = formatBadgeCount(liveParticipantCount)
    val toggleContentDescription = if (liveParticipantCount > 0) {
        pluralStringResource(
            FeatureSocialR.plurals.social_chat_group_roster_toggle_cd,
            liveParticipantCount,
            liveParticipantCount,
        )
    } else {
        stringResource(ViewerResourceBridge.stringResByName("social_chat_roster", "Roster"))
    }
    val toggleStateDescription = stringResource(
        if (isOpen) ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded") else ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"),
    )
    ThemedChip(
        label = stringResource(ViewerResourceBridge.stringResByName("social_chat_roster", "Roster")),
        icon = LinkpointIcons.Avatar.NearbyGroup,
        selected = isOpen,
        role = Role.Button,
        contentDescription = toggleContentDescription,
        stateDescription = toggleStateDescription,
        onClick = onToggle,
        trailingContent = if (countBadgeText != null) {
            {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = countBadgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 1.dp)
                            .testTag("group_roster_count_badge"),
                    )
                }
            }
        } else {
            null
        },
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("group_roster_toggle"),
    )
}

@Composable
fun GroupChatLiveRegionAnnouncer(
    groupChat: Map<UUID, List<GroupChatEntry>>,
    groups: List<GroupInfo>,
    mutedIds: Set<UUID>,
    chatAnnounceLabels: ChatAnnouncementLabels,
) {
    val groupCoalescer = remember(chatAnnounceLabels) { ChatAnnouncementCoalescer(labels = chatAnnounceLabels) }
    var groupLiveAnnouncement by remember { mutableStateOf("") }
    var groupPendingVersion by remember { mutableIntStateOf(0) }
    val groupNames = remember(groups) { groups.associate { it.id to it.name } }

    LaunchedEffect(groupChat, groupNames, mutedIds) {
        if (groupCoalescer.ingestGroupChat(groupChat, groupNames, mutedIds)) {
            val now = System.currentTimeMillis()
            val immediate = groupCoalescer.flush(now)
            if (immediate != null) {
                groupLiveAnnouncement = immediate
            } else {
                groupPendingVersion++
            }
        }
    }

    LaunchedEffect(groupPendingVersion) {
        if (groupCoalescer.hasPending) {
            val waitMs = groupCoalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            groupCoalescer.flush(System.currentTimeMillis(), force = true)?.let {
                groupLiveAnnouncement = it
            }
        }
    }

    if (groupLiveAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(groupLiveAnnouncement)
                .testTag("group_chat_live_region"),
        )
    }
}

@Composable
fun LiveGroupRosterPanel(
    host: ViewerHost,
    groupId: UUID,
    groupName: String,
    lines: List<GroupChatEntry>,
    mutedIds: Set<UUID>,
    onClose: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onToggleBlock: (UUID, String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val fallbackError = stringResource(FeatureSocialR.string.social_chat_group_roster_moderation_failed)
    val ejectFailedCopy = stringResource(ViewerResourceBridge.stringResByName("group_eject_failed", "Could not eject member from group."))
    var pendingMuteOverrides by remember(groupId) { mutableStateOf<Map<UUID, Pair<Boolean, Boolean>>>(emptyMap()) }
    var pendingEjectIds by remember(groupId) { mutableStateOf<Set<UUID>>(emptySet()) }
    var confirmEjectTarget by remember(groupId) { mutableStateOf<Pair<UUID, String>?>(null) }
    var moderationError by remember(groupId) { mutableStateOf<String?>(null) }
    var ejectStatus by remember(groupId) { mutableStateOf<String?>(null) }

    val groups by host.session.groups.collectAsStateWithLifecycle()
    val groupProfiles by host.session.groupProfiles.collectAsStateWithLifecycle()
    val groupRosters by host.session.groupSessionRosters.collectAsStateWithLifecycle()
    val liveRoster = remember(groupRosters, groupId) { groupRosters[groupId].orEmpty() }
    val canModerate = remember(groupId, host.session.selfId, groups, liveRoster) {
        isLocalGroupModerator(
            groupId = groupId,
            selfId = host.session.selfId,
            groups = groups,
            liveRoster = liveRoster,
        )
    }
    val canEject = remember(groupId, groups, groupProfiles) {
        val currentGroup = groups.firstOrNull { it.id == groupId }
        val profile = groupProfiles[groupId]
        val effectivePowers = (currentGroup?.groupPowers ?: 0L) or (profile?.powersMask ?: 0L)
        GroupPowers.hasPower(effectivePowers, GroupPowers.MEMBER_EJECT)
    }

    LaunchedEffect(groupId) {
        if (host.session.groupProfiles.value[groupId] == null) {
            val _ = runCatching { host.session.requestGroupProfile(groupId) }
        }
        val cachedMembers = host.session.groupMembers.value[groupId]
        if (cachedMembers == null || (cachedMembers.members.isEmpty() && !cachedMembers.loading && !cachedMembers.complete)) {
            val _ = runCatching { host.session.requestGroupMembers(groupId) }
        }
    }

    GroupRosterStateCollector(
        lines = lines,
        friendsFlow = host.session.friends,
        nearbyFlow = host.visibleNearby,
        contactsFlow = host.contacts,
        mutedIds = mutedIds,
        selfId = host.session.selfId,
        liveParticipants = liveRoster,
        knownNamesFlow = host.session.knownNames,
        groupId = groupId,
        groupMembersFlow = host.session.groupMembers,
        voiceParticipantsFlow = host.session.voice.participants,
        isSpatialVoiceFlow = host.session.voice.isSpatialChannel,
    ) { rosterParticipants ->
        GroupRosterPanel(
            groupName = groupName,
            participants = rosterParticipants,
            onClose = onClose,
            onOpenProfile = onOpenProfile,
            onToggleBlock = onToggleBlock,
            canModerate = canModerate,
            pendingMuteOverrides = pendingMuteOverrides,
            moderationError = moderationError,
            onDismissError = { moderationError = null },
            moderationStatus = ejectStatus,
            onDismissStatus = { ejectStatus = null },
            onToggleGroupMute = { targetId, nextTextMuted, nextVoiceMuted ->
                moderationError = null
                ejectStatus = null
                pendingMuteOverrides = pendingMuteOverrides + (targetId to (nextTextMuted to nextVoiceMuted))
                scope.launch {
                    val result = host.session.setGroupParticipantMute(
                        groupId = groupId,
                        targetAgentId = targetId,
                        muteText = nextTextMuted,
                        muteVoice = nextVoiceMuted,
                    )
                    pendingMuteOverrides = pendingMuteOverrides - targetId
                    if (!result.ok) {
                        result.diagnosticDetail?.let { detail ->
                            val _ = android.util.Log.w("GroupModeration", "Group mute rejected by simulator: $detail")
                        }
                        moderationError = result.failureReason?.formatLocalized(context) ?: fallbackError
                    }
                }
            },
            canEject = canEject,
            pendingEjectIds = pendingEjectIds,
            onRequestEject = { targetId, targetName ->
                confirmEjectTarget = targetId to targetName
            },
            modifier = modifier,
        )
    }

    confirmEjectTarget?.let { (targetId, targetName) ->
        ThemedDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("group_eject_confirm_title", "Eject %1\$s?"), LocaleFormatters.isolateBidi(targetName)),
            onDismissRequest = { confirmEjectTarget = null },
            confirmButton = {
                val contentCs = MaterialTheme.colorScheme
                ThemedButton(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = contentCs.error,
                        contentColor = contentCs.onError,
                    ),
                    modifier = Modifier.testTag("group_roster_eject_confirm"),
                    onClick = {
                        confirmEjectTarget = null
                        moderationError = null
                        ejectStatus = null
                        pendingEjectIds = pendingEjectIds + targetId
                        scope.launch {
                            try {
                                val ok = runCatchingCancellable {
                                    host.session.ejectGroupMember(groupId, targetId)
                                }.getOrDefault(false)
                                if (!ok) {
                                    moderationError = ejectFailedCopy
                                } else {
                                    ejectStatus = context.getString(
                                        FeatureSocialR.string.group_eject_succeeded,
                                        LocaleFormatters.isolateBidi(targetName),
                                    )
                                }
                            } finally {
                                pendingEjectIds = pendingEjectIds - targetId
                            }
                        }
                    },
                ) { Text(stringResource(ViewerResourceBridge.stringResByName("group_eject_confirm_action", "Eject Member"))) }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { confirmEjectTarget = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.testTag("group_roster_eject_cancel"),
                ) { Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel"))) }
            },
        ) {
            Text(
                stringResource(
                    ViewerResourceBridge.stringResByName("group_eject_confirm_body", "This will remove %1\$s from %2\$s immediately."),
                    LocaleFormatters.isolateBidi(targetName),
                    LocaleFormatters.isolateBidi(groupName),
                ),
            )
        }
    }
}

@Composable
fun GroupRosterStateCollector(
    lines: List<GroupChatEntry>,
    friendsFlow: StateFlow<List<Friend>>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    contactsFlow: StateFlow<List<Contact>>,
    mutedIds: Set<UUID>,
    selfId: UUID?,
    onComposed: (() -> Unit)? = null,
    liveParticipants: Map<UUID, GroupSessionParticipant> = emptyMap(),
    knownNamesFlow: StateFlow<Map<UUID, String>>? = null,
    groupId: UUID? = null,
    groupMembersFlow: StateFlow<Map<UUID, GroupMembersState>>? = null,
    voiceParticipantsFlow: StateFlow<Map<UUID, VoiceParticipant>>? = null,
    isSpatialVoiceFlow: StateFlow<Boolean>? = null,
    residentFallbackLabel: String? = null,
    content: @Composable (List<GroupRosterParticipant>) -> Unit,
) {
    onComposed?.invoke()
    val friends by friendsFlow.collectAsStateWithLifecycle()
    val nearby by nearbyFlow.collectAsStateWithLifecycle()
    val contacts by contactsFlow.collectAsStateWithLifecycle()
    val knownNames = knownNamesFlow?.collectAsStateWithLifecycle()?.value.orEmpty()
    val groupMembersMap = groupMembersFlow?.collectAsStateWithLifecycle()?.value.orEmpty()
    val rawVoiceParticipants = voiceParticipantsFlow?.collectAsStateWithLifecycle()?.value.orEmpty()
    val isSpatialVoice = isSpatialVoiceFlow?.collectAsStateWithLifecycle()?.value ?: false
    val groupMembers = remember(groupId, groupMembersMap) {
        groupId?.let { groupMembersMap[it]?.members }.orEmpty()
    }
    val voiceParticipants = remember(isSpatialVoice, rawVoiceParticipants) {
        if (isSpatialVoice) emptyMap() else rawVoiceParticipants
    }
    val defaultLocale = Locale.getDefault()
    val hideNames = LocalDisplayPrivacyPolicy.current.hideNames
    val residentFallback = residentFallbackLabel
        ?: stringResource(ViewerResourceBridge.stringResByName("social_people_resident_fallback", "Resident"))
    val rosterParticipants = remember(
        lines,
        friends,
        nearby,
        contacts,
        mutedIds,
        selfId,
        liveParticipants,
        knownNames,
        groupMembers,
        voiceParticipants,
        defaultLocale,
        residentFallback,
        hideNames,
    ) {
        buildGroupRosterParticipants(
            lines = lines,
            friends = friends,
            nearby = nearby,
            contacts = contacts,
            mutedIds = mutedIds,
            selfId = selfId,
            liveParticipants = liveParticipants,
            knownNames = knownNames,
            locale = defaultLocale,
            groupMembers = groupMembers,
            voiceParticipants = voiceParticipants,
            residentFallback = residentFallback,
            hideNames = hideNames,
        )
    }
    content(rosterParticipants)
}

@Composable
fun GroupRosterModerationBanners(
    moderationError: String?,
    onDismissError: (() -> Unit)?,
    moderationStatus: String?,
    onDismissStatus: (() -> Unit)?,
) {
    if (!moderationError.isNullOrBlank()) {
        ThemedInlineStatusBanner(
            message = moderationError,
            tone = StatusBadgeTone.ERROR,
            trailingAction = onDismissError?.let { dismiss ->
                {
                    ThemedIconButton(
                        onClick = dismiss,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("group_roster_error_dismiss"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_chat_group_roster_dismiss_error_cd", "Dismiss error")),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            modifier = Modifier.testTag("group_roster_error_banner"),
        )
    }

    // Mirror c1170 / iOS s2101: eject outcome is dynamic —
    // failure stays on the assertive error banner above,
    // success lands here as a neutral polite status with
    // no bottom action and explicit bodySmall (footnote
    // analog); tag matches the iOS identifier.
    if (!moderationStatus.isNullOrBlank()) {
        ThemedInlineStatusBanner(
            message = moderationStatus,
            tone = StatusBadgeTone.NEUTRAL,
            textStyle = MaterialTheme.typography.bodySmall,
            trailingAction = onDismissStatus?.let { dismiss ->
                {
                    ThemedIconButton(
                        onClick = dismiss,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("group_roster_status_dismiss"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureSocialR.string.social_chat_group_roster_dismiss_status_cd),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            modifier = Modifier.testTag("group_roster_eject_status_banner"),
        )
    }
}
