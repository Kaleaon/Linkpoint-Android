package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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
    val currentRegion by host.session.region.collectAsStateWithLifecycle()
    val titleRegionRules by host.groupTitleRegionCoordinator.rules.collectAsStateWithLifecycle()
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
    HydrateMissingGroupProfilesEffect(
        groups = groups,
        profiles = profiles,
        isConnected = isConnected,
        sessionKey = host.session,
    ) { groupId ->
        host.session.requestGroupProfile(groupId)
    }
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
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val titleUpdateFailedMsg = stringResource(FeatureSocialR.string.group_title_update_failed)
    val prefUpdateFailedMsg = stringResource(FeatureSocialR.string.group_preference_update_failed)
    val roleTitleLoadFailedMsg = stringResource(FeatureSocialR.string.group_role_title_load_failed)
    val roleTitleLoadTimeoutMsg = stringResource(FeatureSocialR.string.group_role_title_load_timeout)
    val rolesLoadFailedMsg = stringResource(FeatureSocialR.string.group_roles_load_failed)
    val rolesLoadTimeoutMsg = stringResource(FeatureSocialR.string.group_roles_load_timeout)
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
                        modifier = Modifier
                            .fillMaxSize()
                            .shellOverlayBottomPadding()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LinkpointStateBlock(
                            message = stringResource(FeatureSocialR.string.social_groups_grid_sent_no_groups),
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
                            Text(stringResource(FeatureSocialR.string.group_action_create_group))
                        }
                    }
                }
                if (modals.showCreateGroup) {
                    CreateGroupDialog(host = host, onDismiss = { modals.showCreateGroup = false })
                }
            } else {
                val current = selectedGroup?.let { sel -> groups.firstOrNull { it.id == sel.id } }

                if (activeSubView == "titles") {
                    GroupsTitlesSubView(
                        host = host,
                        groups = groups,
                        activeGroupId = activeGroupId,
                        profiles = profiles,
                        titlesMap = titlesMap,
                        currentRegionName = currentRegion?.name,
                        rules = titleRegionRules,
                        isConnected = isConnected,
                        titleUpdateFailedMsg = titleUpdateFailedMsg,
                        runGroupInlineSessionAction = ::runGroupInlineSessionAction,
                        onSetAutoSwitchEnabled = host.groupTitleRegionCoordinator::setAutoSwitchEnabled,
                        onAssignRegion = host.groupTitleRegionCoordinator::assignRegion,
                        onClearRegion = host.groupTitleRegionCoordinator::clearRegion,
                        onToggleDefault = host.groupTitleRegionCoordinator::toggleDefaultAssignment,
                    )
                } else if (activeSubView == "roles") {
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
                        onSwitchTitle = {
                            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "titles")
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

data class BulkMemberActionRequest(
    val group: GroupInfo,
    val memberIds: List<UUID>,
    val skippedProtectedCount: Int,
    val onCompleted: () -> Unit,
)

class GroupsModalState {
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

fun resolveGroupMemberTargetNames(knownName: String?): Pair<String, String> {
    val normalized = knownName?.ifBlank { null }
    val displayName = normalized ?: "—"
    val profileNameArg = normalized.orEmpty()
    return displayName to profileNameArg
}
