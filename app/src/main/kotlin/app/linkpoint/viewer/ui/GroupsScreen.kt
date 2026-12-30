package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GroupChatSilenceState
import app.linkpoint.viewer.data.GroupNoticeDraft
import app.linkpoint.viewer.data.GroupNoticeTemplate
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.data.GroupSilenceRule
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDateTimePickerRow
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.nextHalfHourLocalDateTime
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.UUID

@Composable
fun GroupsScreen(
    host: ViewerHost,
    showSubViewFilterBar: Boolean = false,
    initialSelectedGroupId: UUID? = null,
) {
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val activeSessions by host.session.activeGroupSessions.collectAsStateWithLifecycle()
    val groupChat by host.session.groupChat.collectAsStateWithLifecycle()
    val liveNotices by host.session.groupNotices.collectAsStateWithLifecycle()
    val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
    val unreadGroupNotices by host.session.unreadGroupNoticeCounts.collectAsStateWithLifecycle()
    val activeGroupId by host.session.activeGroupId.collectAsStateWithLifecycle()
    val profiles by host.session.groupProfiles.collectAsStateWithLifecycle()
    val titlesMap by host.session.groupTitles.collectAsStateWithLifecycle()
    val rolesMap by host.session.groupRoles.collectAsStateWithLifecycle()
    val roleMembersMap by host.session.groupRoleMembers.collectAsStateWithLifecycle()
    val membersMap by host.session.groupMembers.collectAsStateWithLifecycle()
    val banListsMap by host.session.groupBanLists.collectAsStateWithLifecycle()
    val parcelsMap by host.session.groupParcels.collectAsStateWithLifecycle()
    val accountingMap by host.session.groupAccounting.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val friendIds = remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
    val noticesMap by host.session.groupNoticeSummaries.collectAsStateWithLifecycle()
    val knownGroupNames by host.session.knownGroupNames.collectAsStateWithLifecycle()
    val digestRefreshState by host.session.groupNoticeDigestRefresh.collectAsStateWithLifecycle()
    val cachedDigest by host.cachedGroupNoticeDigest.collectAsStateWithLifecycle()
    val digestReadNoticeIds by host.digestReadNoticeIds.collectAsStateWithLifecycle()
    val digestAttachmentStates by host.digestAttachmentStates.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_GROUPS] ?: "groups"
    val mergedDigestNotices = remember(
        liveNotices,
        noticesMap,
        cachedDigest,
        groups,
        knownGroupNames,
        digestReadNoticeIds,
        digestAttachmentStates,
        isConnected,
    ) {
        if (!isConnected) return@remember emptyList()
        val groupNameLookup = buildMap {
            knownGroupNames.forEach { (id, name) ->
                if (name.isNotBlank() && name != "—") put(id, name)
            }
            groups.forEach { g ->
                if (g.name.isNotBlank() && g.name != "—") put(g.id, g.name)
            }
        }
        GroupNoticeSortFilter.mergeDigest(
            liveNotices = liveNotices,
            archivedByGroup = noticesMap,
            cachedNotices = cachedDigest?.takeIf(host::isDigestSnapshotCurrent)?.notices.orEmpty(),
            groupNames = groupNameLookup,
            readNoticeIds = digestReadNoticeIds,
            attachmentStates = digestAttachmentStates,
        ).filter { item -> groups.any { it.id == item.groupId && it.acceptNotices } }
    }
    var selectedGroup by remember(initialSelectedGroupId) {
        mutableStateOf(
            initialSelectedGroupId?.let { id -> groups.firstOrNull { it.id == id } },
        )
    }
    // The remember above captures groups at first composition: a pre-load
    // initial id with an empty list would leave the selection null forever.
    // Seed once when the group arrives; any user-driven assignment marks
    // the seed consumed so it never overrides a choice or re-seeds on back.
    var initialSeedConsumed by remember(initialSelectedGroupId) { mutableStateOf(false) }
    LaunchedEffect(initialSelectedGroupId, groups) {
        if (!initialSeedConsumed && selectedGroup == null) {
            initialSelectedGroupId?.let { id -> groups.firstOrNull { it.id == id } }
                ?.let {
                    selectedGroup = it
                    initialSeedConsumed = true
                }
        }
    }
    var rolesGroupId by remember(activeGroupId) { mutableStateOf(activeGroupId) }
    val initialGroupTab = rememberPendingGroupLandTab(host, groups, activeSubView, selectedGroup) {
        selectedGroup = it
        initialSeedConsumed = true
    }
    var groupSearchQuery by rememberSaveable { mutableStateOf("") }
    var groupSortMode by rememberSaveable { mutableStateOf(GroupListSortMode.ALPHABETICAL) }
    val modals = remember { GroupsModalState() }
    val uiScope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val ctx = LocalContext.current
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val titleUpdateFailedMsg = stringResource(R.string.group_title_update_failed)
    val prefUpdateFailedMsg = stringResource(R.string.group_preference_update_failed)
    val roleTitleLoadFailedMsg = stringResource(R.string.group_role_title_load_failed)
    val roleTitleLoadTimeoutMsg = stringResource(R.string.group_role_title_load_timeout)
    val rolesLoadFailedMsg = stringResource(R.string.group_roles_load_failed)
    val rolesLoadTimeoutMsg = stringResource(R.string.group_roles_load_timeout)
    val showMemberSnackbar: (String) -> Unit = { message ->
        val _ = uiScope.launch {
            val _ = hostSnack?.showSnackbar(message)
        }
    }
    fun runGroupInlineSessionAction(
        failureFallback: String,
        action: () -> Unit,
    ) {
        val _ = runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = showMemberSnackbar,
        ) {
            val _ = runCatching(action).onFailure { err ->
                if (err is CancellationException || err is IllegalStateException) {
                    throw err
                }
                val msg = err.toUserFacingError(ctx, fallbackMessage = failureFallback)
                showMemberSnackbar(msg)
            }
        }
    }
    val cs = MaterialTheme.colorScheme

    Column(Modifier.fillMaxSize()) {
        if (showSubViewFilterBar) {
            ResponsiveReadingChromeContainer {
                PeopleSubScreenFilterStrip(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_GROUPS,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (activeSubView == "notices") {
                GroupsNoticesDigestSubView(
                    host = host,
                    groups = groups,
                    mergedNotices = mergedDigestNotices,
                    refreshState = digestRefreshState,
                    cachedLastRefreshedAtMs = cachedDigest?.takeIf(host::isDigestSnapshotCurrent)?.lastRefreshedAtMs,
                    isConnected = isConnected,
                    disconnectedMsg = disconnectedMsg,
                    uiScope = uiScope,
                )
            } else if (groups.isEmpty() && liveNotices.isEmpty()) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    maxWidth = 760.dp,
                    contentModifier = Modifier.testTag("groups_screen_content"),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LinkpointStateBlock(
                            message = stringResource(R.string.social_groups_grid_sent_no_groups),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ThemedButton(
                            onClick = { modals.showCreateGroup = true },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_create_button"),
                        ) {
                            Icon(LinkpointIcons.Action.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                            Text(stringResource(R.string.group_action_create_group))
                        }
                    }
                }
                if (modals.showCreateGroup) {
                    CreateGroupDialog(host = host, onDismiss = { modals.showCreateGroup = false })
                }
            } else {
                val current = selectedGroup?.let { sel -> groups.firstOrNull { it.id == sel.id } }

                if (activeSubView == "roles") {
                    GroupsRolesSubView(
                        host = host,
                        groups = groups,
                        activeGroupId = activeGroupId,
                        current = current,
                        rolesGroupId = rolesGroupId,
                        titlesMap = titlesMap,
                        rolesMap = rolesMap,
                        profiles = profiles,
                        isConnected = isConnected,
                        disconnectedMsg = disconnectedMsg,
                        titleUpdateFailedMsg = titleUpdateFailedMsg,
                        roleTitleLoadFailedMsg = roleTitleLoadFailedMsg,
                        roleTitleLoadTimeoutMsg = roleTitleLoadTimeoutMsg,
                        rolesLoadFailedMsg = rolesLoadFailedMsg,
                        rolesLoadTimeoutMsg = rolesLoadTimeoutMsg,
                        runGroupInlineSessionAction = ::runGroupInlineSessionAction,
                        onSelectRolesGroupId = { rolesGroupId = it },
                        onBackToGroups = {
                            initialSeedConsumed = true
                            selectedGroup = null
                            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")
                        },
                    )
                } else if (current != null) {
                    GroupDetailView(
                        host = host,
                        current = current,
                        activeGroupId = activeGroupId,
                        profiles = profiles,
                        titlesMap = titlesMap,
                        rolesMap = rolesMap,
                        roleMembersMap = roleMembersMap,
                        membersMap = membersMap,
                        banListsMap = banListsMap,
                        parcelsMap = parcelsMap,
                        accountingMap = accountingMap,
                        knownNames = knownNames,
                        friendIds = friendIds,
                        noticesMap = noticesMap,
                        liveNotices = liveNotices,
                        isConnected = isConnected,
                        disconnectedMsg = disconnectedMsg,
                        titleUpdateFailedMsg = titleUpdateFailedMsg,
                        prefUpdateFailedMsg = prefUpdateFailedMsg,
                        roleTitleLoadFailedMsg = roleTitleLoadFailedMsg,
                        roleTitleLoadTimeoutMsg = roleTitleLoadTimeoutMsg,
                        rolesLoadFailedMsg = rolesLoadFailedMsg,
                        rolesLoadTimeoutMsg = rolesLoadTimeoutMsg,
                        runGroupInlineSessionAction = ::runGroupInlineSessionAction,
                        showMemberSnackbar = showMemberSnackbar,
                        uiScope = uiScope,
                        ctx = ctx,
                        modals = modals,
                        initialTab = initialGroupTab,
                        onBack = {
                            initialSeedConsumed = true
                            selectedGroup = null
                        },
                    )
                } else {
                    GroupsListAndNoticesView(
                        host = host,
                        groups = groups,
                        activeSessions = activeSessions,
                        groupChat = groupChat,
                        liveNotices = liveNotices,
                        chatUnread = chatUnread,
                        unreadGroupNotices = unreadGroupNotices,
                        activeGroupId = activeGroupId,
                        profiles = profiles,
                        titlesMap = titlesMap,
                        groupSearchQuery = groupSearchQuery,
                        onGroupSearchQueryChange = { groupSearchQuery = it },
                        groupSortMode = groupSortMode,
                        onGroupSortModeChange = { groupSortMode = it },
                        onSelectGroup = {
                            initialSeedConsumed = true
                            selectedGroup = it
                        },
                        onOpenGroupRoles = { group ->
                            rolesGroupId = group.id
                            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "roles")
                        },
                        digestTotalCount = mergedDigestNotices.size,
                        digestUnreadCount = mergedDigestNotices.count { !it.isRead },
                        digestAttachmentCount = mergedDigestNotices.count { it.hasAttachment },
                        onOpenNoticesDigest = {
                            initialSeedConsumed = true
                            selectedGroup = null
                            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "notices")
                        },
                        prefUpdateFailedMsg = prefUpdateFailedMsg,
                        runGroupInlineSessionAction = ::runGroupInlineSessionAction,
                        modals = modals,
                    )
                }

                GroupsDialogsHost(
                    host = host,
                    profiles = profiles,
                    rolesMap = rolesMap,
                    roleMembersMap = roleMembersMap,
                    membersMap = membersMap,
                    knownNames = knownNames,
                    isConnected = isConnected,
                    disconnectedMsg = disconnectedMsg,
                    uiScope = uiScope,
                    modals = modals,
                    onClearSelectedGroup = {
                        initialSeedConsumed = true
                        selectedGroup = null
                    },
                )
            }
        }
    }
}

internal data class BulkMemberActionRequest(
    val group: GroupInfo,
    val memberIds: List<UUID>,
    val skippedProtectedCount: Int,
    val onCompleted: () -> Unit,
)

internal class GroupsModalState {
    var confirmLeave by mutableStateOf<GroupInfo?>(null)
    var showPostNoticeFor by mutableStateOf<GroupInfo?>(null)
    var showInviteFor by mutableStateOf<GroupInfo?>(null)
    var confirmEject by mutableStateOf<Pair<GroupInfo, GroupMember>?>(null)
    var confirmBulkEject by mutableStateOf<BulkMemberActionRequest?>(null)
    var confirmBulkBan by mutableStateOf<BulkMemberActionRequest?>(null)
    var bulkAssignRolesTarget by mutableStateOf<BulkMemberActionRequest?>(null)
    var ejectError by mutableStateOf<String?>(null)
    var banActionError by mutableStateOf<String?>(null)
    var showCreateGroup by mutableStateOf(false)
    var showEditInfoFor by mutableStateOf<GroupInfo?>(null)
    var roleEditorState by mutableStateOf<Pair<GroupInfo, GroupRoleData?>?>(null)
    var confirmDeleteRole by mutableStateOf<Pair<GroupInfo, GroupRoleData>?>(null)
    var assignRolesTarget by mutableStateOf<Pair<GroupInfo, GroupMember>?>(null)
    var showAddBanFor by mutableStateOf<GroupInfo?>(null)
    var confirmBanTarget by mutableStateOf<Triple<GroupInfo, UUID, String>?>(null)
    var pendingTeleportOffer by mutableStateOf<Pair<PendingTeleportPrompt, (String) -> Unit>?>(null)
}

@Composable
internal fun GroupChatSilencePreferenceRow(
    groupName: String,
    activeRule: GroupSilenceRule?,
    nowMs: Long,
    onSilence: (GroupSilenceDuration) -> Unit,
    onUnmute: () -> Unit,
    notificationRule: GroupNotificationRule = GroupNotificationRule(),
    onSaveRule: ((GroupNotificationRule) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    var showRulesSheet by remember { mutableStateOf(false) }
    val statusText = when (activeRule) {
        null -> when (notificationRule.deliveryMode) {
            GroupNotificationDeliveryMode.ALL -> {
                val quietWindow = notificationRule.quietHours
                if (quietWindow != null) {
                    stringResource(
                        R.string.group_notif_rules_status_quiet,
                        formatQuietHoursRange(quietWindow),
                    )
                } else {
                    stringResource(R.string.group_pref_mute_status_active)
                }
            }

            GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS ->
                stringResource(R.string.group_notif_mode_mentions_title)

            GroupNotificationDeliveryMode.BATCHED_DIGEST ->
                stringResource(R.string.group_notif_mode_digest_title)

            GroupNotificationDeliveryMode.MUTED ->
                stringResource(R.string.group_pref_mute_status_indefinite)
        }

        GroupSilenceRule.Indefinite -> stringResource(R.string.group_pref_mute_status_indefinite)

        GroupSilenceRule.UntilRelog -> stringResource(R.string.group_pref_mute_status_until_relog)

        is GroupSilenceRule.SnoozedUntil -> {
            val mins = GroupChatSilenceState.remainingMinutes(activeRule.expiresAtMs, nowMs)
            pluralStringResource(R.plurals.group_pref_mute_status_snoozed, mins, mins)
        }
    }
    val hasCustomRule = activeRule != null || !notificationRule.isDefault()
    val rowCd = stringResource(R.string.group_pref_mute_chat_cd, LocaleFormatters.isolateBidi(groupName))
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .audioClickable(role = Role.Button) { menuExpanded = true }
                .semantics(mergeDescendants = true) { contentDescription = "$rowCd, $statusText" }
                .padding(vertical = 6.dp)
                .testTag("group_pref_mute_selector"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                Text(
                    text = stringResource(R.string.group_pref_mute_chat),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasCustomRule) cs.primary else cs.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (activeRule != null) LinkpointIcons.Comms.NotificationsMuted else LinkpointIcons.Comms.Notifications,
                contentDescription = null,
                tint = if (hasCustomRule) cs.primary else cs.onSurfaceVariant,
            )
        }
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            if (onSaveRule != null) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.group_notif_rules_title)) },
                    onClick = {
                        menuExpanded = false
                        showRulesSheet = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_pref_notification_rules_option"),
                )
            }
            if (activeRule != null) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.group_mute_option_unmute)) },
                    onClick = {
                        menuExpanded = false
                        onUnmute()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_pref_mute_option_unmute"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_15m)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.FIFTEEN_MINUTES)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_15m"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_1h)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.ONE_HOUR)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_1h"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_until_relog)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.UNTIL_RELOG)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_until_relog"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_indefinite)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.INDEFINITE)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_indefinite"),
            )
        }
    }
    if (showRulesSheet && onSaveRule != null) {
        GroupNotificationRulesSheet(
            groupName = groupName,
            initialRule = notificationRule,
            activeSilenceRule = activeRule,
            onSaveRule = onSaveRule,
            onQuickSnooze = onSilence,
            onUnmute = onUnmute,
            onDismiss = { showRulesSheet = false },
        )
    }
}

internal fun resolveGroupMemberTargetNames(knownName: String?): Pair<String, String> {
    val normalized = knownName?.ifBlank { null }
    val displayName = normalized ?: "—"
    val profileNameArg = normalized.orEmpty()
    return displayName to profileNameArg
}

@Composable
internal fun GroupMemberCard(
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
                            contentDescription = stringResource(R.string.group_member_protected_label),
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
                        text = stringResource(R.string.group_member_protected_label),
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
                        contentDescription = stringResource(R.string.group_member_actions_cd),
                    )
                }
                ThemedDropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.group_member_action_view_profile)) },
                        onClick = {
                            menuExpanded = false
                            onOpenProfile()
                        },
                        modifier = Modifier.testTag("group_member_action_view_profile_$agentId"),
                    )
                    if (!isSelf) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_member_action_send_im)) },
                            onClick = {
                                menuExpanded = false
                                onSendIm()
                            },
                            modifier = Modifier.testTag("group_member_action_send_im_$agentId"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_people_offer_teleport)) },
                            enabled = isConnected,
                            onClick = {
                                menuExpanded = false
                                onOfferTeleport()
                            },
                            modifier = Modifier.testTag("group_member_action_offer_teleport_$agentId"),
                        )
                        if (!isFriend) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.social_profile_extras_add_friend)) },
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
                            text = { Text(stringResource(R.string.group_action_assign_roles)) },
                            onClick = {
                                menuExpanded = false
                                onAssignRoles()
                            },
                            modifier = Modifier.testTag("group_member_action_assign_roles_$agentId"),
                        )
                    }
                    if (canEject) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_action_eject), color = innerCs.error) },
                            onClick = {
                                menuExpanded = false
                                onEject()
                            },
                            modifier = Modifier.testTag("group_member_action_eject_$agentId"),
                        )
                    }
                    if (canBan) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_action_ban), color = innerCs.error) },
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

@Composable
internal fun PostGroupNoticeDialog(
    host: ViewerHost,
    group: GroupInfo,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShare()
    }
    val isConnected = connectionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val accountScope = remember(host, activeGridCacheKey, connectionState) {
        ScheduledGroupNoticeCoordinator.resolveAccountScope(host)
    }
    val composerStore = remember(host) { host.groupNoticeComposerStore }
    val storeRevision by composerStore.revision.collectAsStateWithLifecycle()
    val initialDraft = remember(group.id, accountScope) {
        composerStore.loadDraft(accountScope, group.id)
    }
    val templates = remember(group.id, accountScope, storeRevision) {
        composerStore.loadTemplates(accountScope, group.id)
    }
    PostGroupNoticeDialogContent(
        inv = inv,
        isConnected = isConnected,
        rlvaAllowsShare = rlvaAllowsShare,
        initialDraft = initialDraft,
        templates = templates,
        onSaveDraft = { subject, body, attachmentItemId, attachmentName ->
            val _ = composerStore.saveDraft(
                accountScope = accountScope,
                groupId = group.id,
                subject = subject,
                body = body,
                attachmentItemId = attachmentItemId,
                attachmentName = attachmentName,
            )
        },
        onClearDraft = {
            composerStore.clearDraft(accountScope, group.id)
        },
        onSaveTemplate = { name, subject, body, attachmentItemId, attachmentName ->
            val _ = composerStore.saveTemplate(
                accountScope = accountScope,
                groupId = group.id,
                name = name,
                subject = subject,
                body = body,
                attachmentItemId = attachmentItemId,
                attachmentName = attachmentName,
            )
        },
        onDeleteTemplate = { templateId ->
            val _ = composerStore.deleteTemplate(accountScope, group.id, templateId)
        },
        onScheduleNotice = { subject, body, attachment, scheduledAtMs ->
            runCatching {
                val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
                    context = ctx,
                    accountScope = accountScope,
                    groupId = group.id,
                    groupName = group.name,
                    subject = subject,
                    body = body,
                    attachmentItemId = attachment?.id?.toString(),
                    attachmentName = attachment?.name,
                    scheduledAtMs = scheduledAtMs,
                )
                composerStore.clearDraft(accountScope, group.id)
            }
        },
        onSendNotice = { subject, body, attachment ->
            var disconnectedError: String? = null
            val dispatched = try {
                runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { disconnectedError = it },
                ) {
                    host.session.sendGroupNotice(
                        groupId = group.id,
                        subject = subject,
                        body = body,
                        attachment = attachment,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                return@PostGroupNoticeDialogContent Result.failure(e)
            }
            if (dispatched) {
                composerStore.clearDraft(accountScope, group.id)
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(disconnectedError ?: disconnectedMsg))
            }
        },
        onDismiss = onDismiss,
        inputModifier = Modifier.worldTextInputFocus(host.worldInput),
        attachmentPickerSheet = { onSelectItem, onDismissPicker ->
            GroupNoticeAttachmentPickerSheet(
                host = host,
                onSelectItem = onSelectItem,
                onDismiss = onDismissPicker,
            )
        },
    )
}

@Composable
internal fun PostGroupNoticeDialogContent(
    inv: InventoryState,
    onSendNotice: (subject: String, body: String, attachment: InventoryItem?) -> Result<Unit>,
    onDismiss: () -> Unit,
    attachmentPickerSheet: @Composable (
        onSelectItem: (InventoryItem) -> Unit,
        onDismissPicker: () -> Unit,
    ) -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    isConnected: Boolean = true,
    rlvaAllowsShare: Boolean = true,
    initialDraft: GroupNoticeDraft? = null,
    templates: List<GroupNoticeTemplate> = emptyList(),
    onSaveDraft: ((subject: String, body: String, attachmentItemId: String?, attachmentName: String?) -> Unit)? = null,
    onClearDraft: (() -> Unit)? = null,
    onSaveTemplate: ((name: String, subject: String, body: String, attachmentItemId: String?, attachmentName: String?) -> Unit)? = null,
    onDeleteTemplate: ((templateId: String) -> Unit)? = null,
    onScheduleNotice: ((subject: String, body: String, attachment: InventoryItem?, scheduledAtMs: Long) -> Result<Unit>)? = null,
) {
    val hasAttachableItems = remember(inv.rootId, inv.folders, inv.items) {
        inv.rootId != null || inv.folders.isNotEmpty() || inv.items.any { (_, folderItems) -> folderItems.isNotEmpty() }
    }
    var subject by rememberSaveable { mutableStateOf(initialDraft?.subject.orEmpty()) }
    var body by rememberSaveable { mutableStateOf(initialDraft?.body.orEmpty()) }
    var selectedItemId by rememberSaveable { mutableStateOf(initialDraft?.attachmentItemId) }
    var persistedAttachmentName by rememberSaveable { mutableStateOf(initialDraft?.attachmentName) }
    var fallbackSelectedItem by remember { mutableStateOf<InventoryItem?>(null) }
    val selectedItem = remember(selectedItemId, inv.items, fallbackSelectedItem) {
        val parsedId = selectedItemId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return@remember null
        inv.findItem(parsedId)
            ?: fallbackSelectedItem?.takeIf { it.id == parsedId }
    }
    var pickerExpanded by remember { mutableStateOf(false) }
    var templatesMenuExpanded by remember { mutableStateOf(false) }
    var scheduleEnabled by rememberSaveable { mutableStateOf(false) }
    var scheduledDateTime by remember { mutableStateOf(nextHalfHourLocalDateTime()) }
    var templateSavedNotice by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val hasUnsavedDraft = subject.isNotEmpty() || body.isNotEmpty() || selectedItemId != null
    val autoPersistDrafts = onSaveDraft != null
    val emptySubjectMsg = stringResource(R.string.group_post_notice_empty_subject)
    val sendFailedMsg = stringResource(R.string.group_post_notice_send_failed)
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val rlvaShareBlockedMsg = stringResource(R.string.core_notice_rlva_share_restricted)
    val attachmentPermsErrorMsg = stringResource(R.string.group_notice_attachment_requires_copy_transfer)
    val schedulePastErrorMsg = stringResource(R.string.group_notice_schedule_must_be_future)
    val ctx = LocalContext.current

    LaunchedEffect(subject, body, selectedItemId, selectedItem?.name, persistedAttachmentName, autoPersistDrafts) {
        if (autoPersistDrafts) {
            onSaveDraft.invoke(
                subject,
                body,
                selectedItemId,
                selectedItem?.name ?: persistedAttachmentName,
            )
        }
    }

    fun dismissSavingDraftIfEnabled() {
        if (autoPersistDrafts) {
            onSaveDraft.invoke(
                subject,
                body,
                selectedItemId,
                selectedItem?.name ?: persistedAttachmentName,
            )
            onDismiss()
        } else if (hasUnsavedDraft) {
            showDiscardConfirm = true
        } else {
            onDismiss()
        }
    }

    ThemedDialog(
        title = stringResource(R.string.group_post_notice_title),
        onDismissRequest = { dismissSavingDraftIfEnabled() },
        canDismiss = autoPersistDrafts || !hasUnsavedDraft,
        onDismissBlocked = { showDiscardConfirm = true },
        scrollableBody = false,
        modifier = modifier,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmedSubject = subject.trim()
                    if (trimmedSubject.isEmpty()) {
                        validationError = emptySubjectMsg
                    } else if (selectedItem != null && !rlvaAllowsShare) {
                        validationError = rlvaShareBlockedMsg
                    } else if (selectedItem != null && (selectedItem.isLink || !selectedItem.canOwnerCopy || !selectedItem.canOwnerTransfer)) {
                        validationError = attachmentPermsErrorMsg
                    } else if (scheduleEnabled && onScheduleNotice != null) {
                        val targetEpochMs = scheduledDateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        if (targetEpochMs <= System.currentTimeMillis()) {
                            validationError = schedulePastErrorMsg
                        } else {
                            validationError = null
                            onScheduleNotice(subject, body, selectedItem, targetEpochMs).fold(
                                onSuccess = { onDismiss() },
                                onFailure = { error ->
                                    validationError = error.toUserFacingError(ctx, fallbackMessage = sendFailedMsg)
                                },
                            )
                        }
                    } else if (!isConnected) {
                        // Preserve the draft and surface the reconnecting copy directly;
                        // routing it through Result/toUserFacingError classified the
                        // localized message as a generic send failure.
                        validationError = disconnectedMsg
                    } else {
                        validationError = null
                        onSendNotice(subject, body, selectedItem).fold(
                            onSuccess = { onDismiss() },
                            onFailure = { error ->
                                validationError = if (error.message == disconnectedMsg) {
                                    disconnectedMsg
                                } else {
                                    error.toUserFacingError(ctx, fallbackMessage = sendFailedMsg)
                                }
                            },
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_post_notice_send"),
            ) {
                Text(
                    stringResource(
                        if (scheduleEnabled && onScheduleNotice != null) {
                            R.string.group_notice_schedule_action
                        } else {
                            R.string.group_post_notice_send
                        },
                    ),
                )
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = { dismissSavingDraftIfEnabled() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_post_notice_cancel"),
            ) {
                Text(
                    stringResource(
                        if (autoPersistDrafts && hasUnsavedDraft) {
                            R.string.group_notice_close_save_draft
                        } else {
                            R.string.action_cancel
                        },
                    ),
                )
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected && !scheduleEnabled) {
                SimulatorReconnectingBanner(testTag = "group_post_notice_reconnecting_banner")
            }
            if (onSaveTemplate != null || onClearDraft != null) {
                ThemedFlowActionRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    if (onSaveTemplate != null) {
                        Box {
                            ThemedChip(
                                selected = false,
                                onClick = { templatesMenuExpanded = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.World.Bookmark,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        stringResource(
                                            R.string.group_notice_templates_label,
                                            templates.size,
                                        ),
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("group_post_notice_templates_btn"),
                            )
                            ThemedDropdownMenu(
                                expanded = templatesMenuExpanded,
                                onDismissRequest = { templatesMenuExpanded = false },
                            ) {
                                if (templates.isEmpty()) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(R.string.group_notice_templates_empty)) },
                                        enabled = false,
                                        onClick = { templatesMenuExpanded = false },
                                    )
                                } else {
                                    templates.forEach { tpl ->
                                        ThemedDropdownMenuItem(
                                            text = { Text(tpl.name) },
                                            onClick = {
                                                subject = tpl.subject
                                                body = tpl.body
                                                selectedItemId = tpl.attachmentItemId
                                                persistedAttachmentName = tpl.attachmentName
                                                fallbackSelectedItem = null
                                                validationError = null
                                                templatesMenuExpanded = false
                                            },
                                            modifier = Modifier.testTag("group_notice_template_item_${tpl.id}"),
                                        )
                                        if (onDeleteTemplate != null) {
                                            ThemedDropdownMenuItem(
                                                text = {
                                                    Text(
                                                        stringResource(R.string.group_notice_template_delete, tpl.name),
                                                        color = contentCs.error,
                                                    )
                                                },
                                                onClick = {
                                                    onDeleteTemplate(tpl.id)
                                                    templatesMenuExpanded = false
                                                },
                                                modifier = Modifier.testTag("group_notice_template_delete_${tpl.id}"),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        ThemedButton(
                            onClick = {
                                if (subject.trim().isEmpty()) {
                                    validationError = emptySubjectMsg
                                } else {
                                    onSaveTemplate(
                                        subject.trim(),
                                        subject,
                                        body,
                                        selectedItemId,
                                        selectedItem?.name ?: persistedAttachmentName,
                                    )
                                    templateSavedNotice = true
                                    validationError = null
                                }
                            },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_save_template"),
                        ) {
                            Text(stringResource(R.string.group_notice_save_template))
                        }
                    }
                    if (onClearDraft != null && hasUnsavedDraft) {
                        ThemedButton(
                            onClick = {
                                subject = ""
                                body = ""
                                selectedItemId = null
                                persistedAttachmentName = null
                                fallbackSelectedItem = null
                                validationError = null
                                templateSavedNotice = false
                                onClearDraft()
                            },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_clear_draft"),
                        ) {
                            Text(stringResource(R.string.group_notice_clear_draft))
                        }
                    }
                }
            }
            if (templateSavedNotice) {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.group_notice_template_saved),
                    tone = StatusBadgeTone.PRIMARY,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_post_notice_template_saved"),
                )
            }
            ThemedTextField(
                value = subject,
                onValueChange = {
                    subject = it
                    validationError = null
                    templateSavedNotice = false
                },
                label = { Text(stringResource(R.string.group_post_notice_subject)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(inputModifier)
                    .testTag("group_post_notice_subject"),
            )
            ThemedTextField(
                value = body,
                onValueChange = {
                    body = it
                    validationError = null
                    templateSavedNotice = false
                },
                label = { Text(stringResource(R.string.group_post_notice_body)) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(inputModifier)
                    .testTag("group_post_notice_body"),
            )
            if (onScheduleNotice != null) {
                ThemedFlowActionRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    ThemedChip(
                        selected = !scheduleEnabled,
                        onClick = {
                            scheduleEnabled = false
                            validationError = null
                        },
                        label = { Text(stringResource(R.string.group_notice_delivery_now)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_post_notice_mode_now"),
                    )
                    ThemedChip(
                        selected = scheduleEnabled,
                        onClick = {
                            scheduleEnabled = true
                            validationError = null
                        },
                        label = { Text(stringResource(R.string.group_notice_delivery_schedule)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_post_notice_mode_schedule"),
                    )
                }
                if (scheduleEnabled) {
                    ThemedDateTimePickerRow(
                        dateTime = scheduledDateTime,
                        onDateTimeChange = {
                            scheduledDateTime = it
                            validationError = null
                        },
                        dateTestTag = "group_post_notice_schedule_date",
                        timeTestTag = "group_post_notice_schedule_time",
                    )
                    Text(
                        text = stringResource(R.string.group_notice_schedule_offline_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = stringResource(R.string.group_post_notice_attachment_label),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )
            AdaptiveContentActionRow(
                modifier = Modifier.fillMaxWidth(),
                content = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        selectedItem?.let { item ->
                            Icon(
                                imageVector = sharePickerIconForAssetType(item.assetType),
                                contentDescription = null,
                                tint = contentCs.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = selectedItem?.name
                                ?: persistedAttachmentName
                                ?: stringResource(R.string.group_post_notice_attachment_none),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .testTag("group_post_notice_attachment_name"),
                        )
                    }
                },
                actions = {
                    if (selectedItem != null || !selectedItemId.isNullOrBlank()) {
                        ThemedButton(
                            onClick = {
                                selectedItemId = null
                                persistedAttachmentName = null
                                fallbackSelectedItem = null
                                validationError = null
                            },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_clear_attachment"),
                        ) {
                            Text(stringResource(R.string.group_post_notice_clear_attachment))
                        }
                    }
                    ThemedButton(
                        onClick = { pickerExpanded = true },
                        enabled = hasAttachableItems && rlvaAllowsShare,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_post_notice_pick_attachment"),
                    ) {
                        Icon(LinkpointIcons.Comms.Attach, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(R.string.group_post_notice_pick_attachment))
                    }
                },
            )
            if (!rlvaAllowsShare) {
                ThemedInlineStatusBanner(
                    message = rlvaShareBlockedMsg,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_post_notice_rlva_share_notice"),
                )
            } else if (!hasAttachableItems) {
                Text(
                    text = stringResource(R.string.group_post_notice_no_items),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            if (validationError != null) {
                ThemedInlineStatusBanner(
                    message = validationError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_post_notice_error"),
                )
            }
        }
    }

    if (pickerExpanded) {
        attachmentPickerSheet(
            { item ->
                selectedItemId = item.id.toString()
                persistedAttachmentName = item.name
                fallbackSelectedItem = item
                validationError = null
                pickerExpanded = false
            },
            { pickerExpanded = false },
        )
    }

    if (showDiscardConfirm) {
        app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_post_notice_discard_confirm",
            keepEditingTestTag = "group_post_notice_discard_keep_editing",
        )
    }
}

@Composable
internal fun InviteGroupMemberDialog(
    host: ViewerHost,
    group: GroupInfo,
    roles: List<GroupRoleData>,
    onDismiss: () -> Unit,
) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    var searchQuery by remember { mutableStateOf("") }
    var selectedInvitee by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var selectedRoleId by remember { mutableStateOf(Messages.NULL_UUID) }
    var roleMenuExpanded by remember { mutableStateOf(false) }
    var submitError by remember { mutableStateOf<String?>(null) }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val inviteFailedMsg = stringResource(R.string.group_invite_failed)
    val ctx = LocalContext.current

    val candidates = remember(friends, nearby, gridSearch.people, searchQuery) {
        val map = LinkedHashMap<UUID, String>()
        gridSearch.people.forEach { p ->
            val fullName = listOf(p.firstName, p.lastName).filter { it.isNotBlank() }.joinToString(" ")
            if (fullName.isNotBlank()) map[p.agentId] = fullName
        }
        friends.forEach { f ->
            val name = f.name?.ifBlank { null } ?: return@forEach
            map.putIfAbsent(f.id, name)
        }
        nearby.forEach { av ->
            val name = av.name?.ifBlank { null } ?: return@forEach
            map.putIfAbsent(av.id, name)
        }
        val q = searchQuery.trim().lowercase()
        map.entries
            .filter { q.isEmpty() || it.value.lowercase().contains(q) }
            .map { it.key to it.value }
            .take(30)
    }

    val selectedRoleLabel = roles.firstOrNull { it.roleId == selectedRoleId }?.name?.ifBlank { null }
        ?: stringResource(R.string.group_invite_role_everyone)

    ThemedDialog(
        title = stringResource(R.string.group_invite_title),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                enabled = selectedInvitee != null,
                onClick = {
                    val target = selectedInvitee ?: return@ThemedButton
                    submitError = null
                    val succeeded = try {
                        runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { submitError = it },
                        ) {
                            host.session.inviteGroupMember(
                                groupId = group.id,
                                inviteeId = target.first,
                                roleId = selectedRoleId,
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        submitError = e.toUserFacingError(ctx, fallbackMessage = inviteFailedMsg)
                        false
                    }
                    if (succeeded) {
                        onDismiss()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_invite_send_button"),
            ) { Text(stringResource(R.string.group_invite_send)) }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_invite_reconnecting_banner")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        submitError = null
                    },
                    label = { Text(stringResource(R.string.group_invite_search_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("group_invite_search_input"),
                )
                ThemedButton(
                    onClick = {
                        if (searchQuery.trim().length >= 2) {
                            submitError = null
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { submitError = it },
                            ) {
                                host.session.searchPeople(searchQuery.trim())
                            }
                        }
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.group_invite_search_action))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.group_invite_role_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                Box {
                    ThemedButton(onClick = { roleMenuExpanded = true }, variant = ThemedButtonVariant.OUTLINED) {
                        Text(selectedRoleLabel)
                    }
                    ThemedDropdownMenu(
                        expanded = roleMenuExpanded,
                        onDismissRequest = { roleMenuExpanded = false },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_invite_role_everyone)) },
                            onClick = {
                                selectedRoleId = Messages.NULL_UUID
                                roleMenuExpanded = false
                            },
                        )
                        roles.filter { it.roleId != Messages.NULL_UUID }.forEach { role ->
                            ThemedDropdownMenuItem(
                                text = { Text(role.name.ifBlank { role.title }) },
                                onClick = {
                                    selectedRoleId = role.roleId
                                    roleMenuExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.group_invite_candidates_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
                ) {
                    candidates.forEach { (id, name) ->
                        val isSelected = selectedInvitee?.first == id
                        val candidateInteractionSource = remember { MutableInteractionSource() }
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = if (isSelected) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY) else contentCs.surfaceContainerLow,
                            borderColor = if (isSelected) contentCs.primary else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_invite_candidate_$id")
                                .themedInteractiveState(
                                    interactionSource = candidateInteractionSource,
                                    shape = MaterialTheme.shapes.small,
                                )
                                .audioSelectable(
                                    selected = isSelected,
                                    interactionSource = candidateInteractionSource,
                                    indication = LocalIndication.current,
                                    role = Role.RadioButton,
                                    onClick = {
                                        selectedInvitee = id to name
                                        submitError = null
                                    },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
            if (submitError != null) {
                // Mirror c1175 / iOS s2109: group invite
                // error migrates to ThemedInline banner --
                // ERROR tone (assertive by default,
                // explicit here), explicit bodySmall
                // (footnote analog), no bottom/trailing
                // action, testTag kept. Success dismisses
                // the dialog, so no neutral status arm.
                ThemedInlineStatusBanner(
                    message = submitError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_invite_error"),
                )
            }
        }
    }
}
