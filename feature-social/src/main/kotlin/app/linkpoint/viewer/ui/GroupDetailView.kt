package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.group.GroupMemberInactivity
import app.linkpoint.core.group.GroupMemberInactivityFilter
import app.linkpoint.core.group.GroupMemberSortMode
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupBanListState
import app.linkpoint.core.model.GroupExperiencesState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedScreenHeader
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun GroupDetailView(
    host: ViewerHost,
    current: GroupInfo,
    activeGroupId: UUID?,
    profiles: Map<UUID, GroupProfile>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    rolesMap: Map<UUID, List<GroupRoleData>>,
    roleMembersMap: Map<UUID, Map<UUID, Set<UUID>>>,
    membersMap: Map<UUID, GroupMembersState>,
    banListsMap: Map<UUID, GroupBanListState>,
    parcelsMap: Map<UUID, GroupParcelsState>,
    accountingMap: Map<UUID, GroupAccountingState>,
    knownNames: Map<UUID, String>,
    friendIds: Set<UUID>,
    noticesMap: Map<UUID, List<GroupNoticeSummary>>,
    liveNotices: List<GroupNotice>,
    isConnected: Boolean,
    disconnectedMsg: String,
    titleUpdateFailedMsg: String,
    prefUpdateFailedMsg: String,
    roleTitleLoadFailedMsg: String,
    roleTitleLoadTimeoutMsg: String,
    rolesLoadFailedMsg: String,
    rolesLoadTimeoutMsg: String,
    runGroupInlineSessionAction: (String, () -> Unit) -> Unit,
    showMemberSnackbar: (String) -> Unit,
    uiScope: CoroutineScope,
    ctx: android.content.Context,
    modals: GroupsModalState,
    initialTab: GroupDetailTab = GroupDetailTab.OVERVIEW,
    onBack: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val profile = profiles[current.id]
    val groupTitles = titlesMap[current.id].orEmpty()
    val groupRoles = rolesMap[current.id].orEmpty()
    val membersState = membersMap[current.id] ?: GroupMembersState(groupId = current.id)
    val archivedNotices = noticesMap[current.id].orEmpty()
    val groupLiveNotices = liveNotices.filter { it.groupId == current.id }
    val isActive = current.id == activeGroupId
    val effectivePowers = current.groupPowers or (profile?.powersMask ?: 0L)
    val canSendNotices = GroupPowers.hasPower(effectivePowers, GroupPowers.NOTICES_SEND)
    val canInvite = GroupPowers.hasPower(effectivePowers, GroupPowers.MEMBER_INVITE)
    val canEject = GroupPowers.hasPower(effectivePowers, GroupPowers.MEMBER_EJECT)
    val canBanAccess = GroupPowers.hasPower(effectivePowers, GroupPowers.GROUP_BAN_ACCESS)
    val canViewAccounting = GroupPowers.hasPower(effectivePowers, GroupPowers.GP_ACCOUNTING_ACCOUNTABLE)
    val canChangeIdentity = GroupPowers.hasPower(effectivePowers, GroupPowers.GROUP_CHANGE_IDENTITY)
    val canManageMemberRoles = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_ASSIGN_MEMBER) ||
        GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_REMOVE_MEMBER)
    val ownerRoleId = profile?.ownerRole ?: Messages.NULL_UUID
    val banListState = banListsMap[current.id] ?: GroupBanListState(
        groupId = current.id,
        capAvailable = host.session.hasGroupBanListCap(),
    )
    val parcelsState = parcelsMap[current.id] ?: GroupParcelsState(groupId = current.id)
    val accountingState = accountingMap[current.id] ?: GroupAccountingState(groupId = current.id)
    val groupExperiencesMap by host.session.groupExperiences.collectAsStateWithLifecycle()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val groupExperiencesState = groupExperiencesMap[current.id] ?: GroupExperiencesState(
        groupId = current.id,
        capabilitiesAvailable = !capabilities["GroupExperiences"].isNullOrBlank(),
    )
    val totalContributedTier = remember(membersState) {
        if (membersState.complete) {
            membersState.totalContribution ?: membersState.members.sumOf { it.contribution }
        } else {
            null
        }
    }
    val teleportFailedMsg = stringResource(FeatureSocialR.string.group_land_teleport_failed)
    val landOfflineMsg = stringResource(FeatureSocialR.string.group_land_offline_error)
    var accountingSubView by remember(current.id) { mutableStateOf(GroupAccountingSubView.PLANNING) }
    var accountingInterval by remember(current.id) { mutableIntStateOf(0) }
    var landTeleportError by remember(current.id) { mutableStateOf<String?>(null) }
    var showGroupPassSheet by remember(current.id) { mutableStateOf(false) }
    val sharePassLabel = stringResource(FeatureSocialR.string.qr_action_share_pass)
    val copiedLinkMsg = stringResource(FeatureSocialR.string.qr_copied_notice)
    val launchGroupQrScanner = FeatureSocialHostBridge.modals.rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            val _ = host.handleScannedPairingPayload(payload)
        },
        onScanError = { message ->
            showMemberSnackbar(message)
        },
    )
    val sessionActions = remember(host, current.id, canViewAccounting, landOfflineMsg) {
        GroupDetailSessionActions(
            host = host,
            groupId = current.id,
            canViewAccounting = canViewAccounting,
            landOfflineMsg = landOfflineMsg,
        )
    }
    val unbanFailedMsg = stringResource(FeatureSocialR.string.group_unban_failed)
    val activeRoleTitle = groupTitles.firstOrNull { it.selected }?.title?.ifBlank { null }
        ?: profile?.memberTitle?.ifBlank { null }
        ?: stringResource(FeatureSocialR.string.group_membership_default_title)
    val totalRolesCount = maxOf(profile?.roleCount ?: 0, groupRoles.size)
    val totalMembersCount = maxOf(profile?.memberCount ?: 0, membersState.totalCount)

    var activeTab by remember(current.id, initialTab) { mutableStateOf(initialTab) }
    var memberSearch by remember(current.id) { mutableStateOf("") }
    var selectedRoleFilter by remember(current.id) { mutableStateOf<String?>(null) }
    var roleFilterExpanded by remember(current.id) { mutableStateOf(false) }
    var inactivityFilter by remember(current.id) { mutableStateOf(GroupMemberInactivityFilter.ALL) }
    var memberSortMode by remember(current.id) { mutableStateOf(GroupMemberSortMode.DEFAULT) }
    var selectionMode by remember(current.id) { mutableStateOf(false) }
    var selectedMemberIds by remember(current.id) { mutableStateOf<Set<UUID>>(emptySet()) }
    var skippedProtectedCount by remember(current.id) { mutableIntStateOf(0) }
    var banSelectionMode by remember(current.id) { mutableStateOf(false) }
    var selectedBanIds by remember(current.id) { mutableStateOf<Set<UUID>>(emptySet()) }
    var visibleMemberLimit by remember(current.id) { mutableIntStateOf(20) }
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val accountScope = remember(host, current.id, activeGridCacheKey, isConnected) {
        FeatureSocialHostBridge.modals.resolveScheduledNoticeAccountScope(host)
    }
    val scheduledNotices = rememberGroupDetailScheduledNotices(
        host = host,
        groupId = current.id,
        accountScope = accountScope,
    )
    GroupDetailTabSelectionResetEffect(
        activeTab = activeTab,
        onClearMemberSelection = {
            selectionMode = false
            selectedMemberIds = emptySet()
            skippedProtectedCount = 0
        },
        onClearBanSelection = {
            banSelectionMode = false
            selectedBanIds = emptySet()
        },
    )
    var noticeSearch by remember(current.id) { mutableStateOf("") }
    var noticeAttachmentsOnly by remember(current.id) { mutableStateOf(false) }
    var noticeSortMode by remember(current.id) { mutableStateOf(GroupNoticeSortMode.DATE_DESC) }
    var noticeSortMenuExpanded by remember(current.id) { mutableStateOf(false) }
    var expandedNoticeId by remember(current.id) { mutableStateOf<UUID?>(null) }
    var loadingNoticeId by remember(current.id) { mutableStateOf<UUID?>(null) }
    var noticeLoadError by remember(current.id) { mutableStateOf<Pair<UUID, String>?>(null) }
    var noticeLoadAttempt by remember(current.id) { mutableIntStateOf(0) }
    var noticesRefreshing by remember(current.id) { mutableStateOf(false) }
    var noticeRefreshNonce by remember(current.id) { mutableIntStateOf(0) }
    val noticeLoadFailedMsg = stringResource(FeatureSocialR.string.group_notice_load_failed)
    val noticeLoadTimeoutMsg = stringResource(FeatureSocialR.string.group_notice_load_timeout)
    fun requestNoticeBodySafe(noticeId: UUID) {
        noticeLoadError = null
        loadingNoticeId = noticeId
        noticeLoadAttempt++
        val error = sessionActions.requestNoticeBody(
            noticeId = noticeId,
            disconnectedMsg = disconnectedMsg,
            ctx = ctx,
            noticeLoadFailedMsg = noticeLoadFailedMsg,
        )
        if (error != null) {
            loadingNoticeId = null
            noticeLoadError = noticeId to error
        }
    }
    val (groupTitlesLoader, groupRolesLoader) = rememberGroupDetailInlineLoaders(
        host = host,
        groupId = current.id,
        hasTitles = groupTitles.isNotEmpty(),
        hasRoles = groupRoles.isNotEmpty(),
        isRolesTabActive = activeTab == GroupDetailTab.ROLES,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        roleTitleLoadTimeoutMsg = roleTitleLoadTimeoutMsg,
        roleTitleLoadFailedMsg = roleTitleLoadFailedMsg,
        rolesLoadTimeoutMsg = rolesLoadTimeoutMsg,
        rolesLoadFailedMsg = rolesLoadFailedMsg,
    )
    val liveNoticesById = remember(groupLiveNotices) { groupLiveNotices.associateBy { it.id } }
    val topLiveNotices = remember(groupLiveNotices, expandedNoticeId) {
        val expanded = expandedNoticeId
        if (expanded == null) groupLiveNotices else groupLiveNotices.filterNot { it.id == expanded }
    }
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val filteredArchivedNotices = remember(
        archivedNotices,
        noticeSearch,
        noticeAttachmentsOnly,
        noticeSortMode,
        activeLocaleTags,
        defaultLocale,
    ) {
        GroupNoticeSortFilter.filterAndSort(
            notices = archivedNotices,
            query = noticeSearch,
            attachmentsOnly = noticeAttachmentsOnly,
            sortMode = noticeSortMode,
            locale = defaultLocale,
        )
    }
    val canBulkTriage = canManageMemberRoles || canEject || (canBanAccess && banListState.capAvailable)
    val memberProjection = rememberGroupDetailMemberProjection(
        activeTab = activeTab,
        members = membersState.members,
        knownNames = knownNames,
        memberSearch = memberSearch,
        selectedRoleFilter = selectedRoleFilter,
        inactivityFilter = inactivityFilter,
        memberSortMode = memberSortMode,
        selfAgentId = host.session.selfId,
        selectedMemberIds = selectedMemberIds,
        visibleMemberLimit = visibleMemberLimit,
    )
    val filteredMembers = memberProjection.filteredMembers
    val eligibleFilteredIds = memberProjection.eligibleFilteredIds
    val protectedFilteredCount = memberProjection.protectedFilteredCount
    val allEligibleSelected = memberProjection.allEligibleSelected
    val displayedMembers = memberProjection.displayedMembers
    val missingDisplayedMemberIds = memberProjection.missingDisplayedMemberIds

    GroupDetailDataEffects(
        host = host,
        groupId = current.id,
        activeTab = activeTab,
        isConnected = isConnected,
        membersState = membersState,
        groupRoles = groupRoles,
        canManageMemberRoles = canManageMemberRoles,
        canBanAccess = canBanAccess,
        missingDisplayedMemberIds = missingDisplayedMemberIds,
        liveNoticesById = liveNoticesById,
        loadingNoticeId = loadingNoticeId,
        onLoadingNoticeIdChange = { loadingNoticeId = it },
        noticeLoadError = noticeLoadError,
        onNoticeLoadErrorChange = { noticeLoadError = it },
        noticeLoadAttempt = noticeLoadAttempt,
        noticeLoadTimeoutMsg = noticeLoadTimeoutMsg,
        noticeRefreshNonce = noticeRefreshNonce,
        onNoticesRefreshingChange = { noticesRefreshing = it },
        accountingSubView = accountingSubView,
        accountingInterval = accountingInterval,
        onClearLandTeleportError = { landTeleportError = null },
        requestGroupParcelsSafe = sessionActions::requestGroupParcelsSafe,
        requestGroupAccountingSafe = sessionActions::requestGroupAccountingSafe,
        modals = modals,
    )

    PredictiveBackContentHost(
        enabled = true,
        onBack = { onBack() },
        modifier = Modifier.fillMaxSize(),
    ) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            widthPolicy = PanelContentWidthPolicy.READING,
            contentPadding = PaddingValues(),
            contentModifier = Modifier.testTag("group_detail_content"),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val canSetGroup = rememberRlvaCanSetGroup(host)
                val showBulkMembersBar = activeTab == GroupDetailTab.MEMBERS && selectionMode && canBulkTriage
                val foldBottomActionsIntoList = !showBulkMembersBar &&
                    shouldFoldGroupDetailBottomActionsIntoList(
                        availableHeight = maxHeight,
                        effectiveFontScale = currentEffectiveFontScale(),
                    )
                val bottomActionsBar: @Composable () -> Unit = {
                    GroupDetailBottomActionsBar(
                        host = host,
                        current = current,
                        isActive = isActive,
                        canSetGroup = canSetGroup,
                        foldBottomActionsIntoList = foldBottomActionsIntoList,
                    )
                }
                val shellHeaderController = LocalShellSubscreenHeaderController.current
                val groupHeaderTitle = current.name.ifBlank { "—" }
                val groupHeaderSubtitle = rememberGroupHeaderSubtitle(profile)
                val groupBackCd = stringResource(FeatureSocialR.string.group_back_cd)
                val groupScanPassCd = stringResource(FeatureSocialR.string.qr_action_scan_pass)
                GroupDetailShellHeaderEffect(
                    shellHeaderController = shellHeaderController,
                    groupHeaderTitle = groupHeaderTitle,
                    groupHeaderSubtitle = groupHeaderSubtitle,
                    groupBackCd = groupBackCd,
                    sharePassLabel = sharePassLabel,
                    groupScanPassCd = groupScanPassCd,
                    onBack = onBack,
                    onShowGroupPassSheet = { showGroupPassSheet = true },
                    onLaunchQrScanner = launchGroupQrScanner,
                )
                val inlineHeaderContent: @Composable () -> Unit = {
                    GroupDetailInlineHeader(
                        groupHeaderTitle = groupHeaderTitle,
                        groupHeaderSubtitle = groupHeaderSubtitle,
                        groupBackCd = groupBackCd,
                        sharePassLabel = sharePassLabel,
                        groupScanPassCd = groupScanPassCd,
                        onBack = onBack,
                        onShowGroupPassSheet = { showGroupPassSheet = true },
                        onLaunchQrScanner = launchGroupQrScanner,
                    )
                }
                Column(modifier = Modifier.fillMaxSize().testTag("group_detail_view")) {
                    if (shellHeaderController == null && !foldBottomActionsIntoList) {
                        inlineHeaderContent()
                    }

                    GroupDetailTabBar(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                    )

                    GroupDetailTabList(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                        host = host,
                        current = current,
                        profile = profile,
                        groupTitles = groupTitles,
                        groupRoles = groupRoles,
                        roleMembersMap = roleMembersMap,
                        membersState = membersState,
                        banListState = banListState,
                        parcelsState = parcelsState,
                        accountingState = accountingState,
                        groupExperiencesState = groupExperiencesState,
                        knownNames = knownNames,
                        friendIds = friendIds,
                        archivedNotices = archivedNotices,
                        filteredArchivedNotices = filteredArchivedNotices,
                        liveNoticesById = liveNoticesById,
                        topLiveNotices = topLiveNotices,
                        scheduledNotices = scheduledNotices,
                        accountScope = accountScope,
                        groupTitlesLoader = groupTitlesLoader,
                        groupRolesLoader = groupRolesLoader,
                        activeRoleTitle = activeRoleTitle,
                        totalMembersCount = totalMembersCount,
                        totalRolesCount = totalRolesCount,
                        totalContributedTier = totalContributedTier,
                        effectivePowers = effectivePowers,
                        ownerRoleId = ownerRoleId,
                        isActive = isActive,
                        isConnected = isConnected,
                        canSetGroup = canSetGroup,
                        canChangeIdentity = canChangeIdentity,
                        canSendNotices = canSendNotices,
                        canInvite = canInvite,
                        canEject = canEject,
                        canBanAccess = canBanAccess,
                        canManageMemberRoles = canManageMemberRoles,
                        canViewAccounting = canViewAccounting,
                        canBulkTriage = canBulkTriage,
                        titleUpdateFailedMsg = titleUpdateFailedMsg,
                        prefUpdateFailedMsg = prefUpdateFailedMsg,
                        disconnectedMsg = disconnectedMsg,
                        unbanFailedMsg = unbanFailedMsg,
                        teleportFailedMsg = teleportFailedMsg,
                        landOfflineMsg = landOfflineMsg,
                        runGroupInlineSessionAction = runGroupInlineSessionAction,
                        showMemberSnackbar = showMemberSnackbar,
                        requestNoticeBodySafe = ::requestNoticeBodySafe,
                        requestGroupParcelsSafe = sessionActions::requestGroupParcelsSafe,
                        requestGroupAccountingSafe = sessionActions::requestGroupAccountingSafe,
                        noticeSearch = noticeSearch,
                        onNoticeSearchChange = { noticeSearch = it },
                        noticeAttachmentsOnly = noticeAttachmentsOnly,
                        onNoticeAttachmentsOnlyChange = { noticeAttachmentsOnly = it },
                        noticeSortMode = noticeSortMode,
                        onNoticeSortModeChange = { noticeSortMode = it },
                        noticeSortMenuExpanded = noticeSortMenuExpanded,
                        onNoticeSortMenuExpandedChange = { noticeSortMenuExpanded = it },
                        noticesRefreshing = noticesRefreshing,
                        onRefreshNotices = { noticeRefreshNonce += 1 },
                        expandedNoticeId = expandedNoticeId,
                        onExpandedNoticeIdChange = { expandedNoticeId = it },
                        loadingNoticeId = loadingNoticeId,
                        onLoadingNoticeIdChange = { loadingNoticeId = it },
                        noticeLoadError = noticeLoadError,
                        onNoticeLoadErrorChange = { noticeLoadError = it },
                        memberSearch = memberSearch,
                        onMemberSearchChange = { memberSearch = it },
                        selectedRoleFilter = selectedRoleFilter,
                        onSelectedRoleFilterChange = { selectedRoleFilter = it },
                        roleFilterExpanded = roleFilterExpanded,
                        onRoleFilterExpandedChange = { roleFilterExpanded = it },
                        inactivityFilter = inactivityFilter,
                        onInactivityFilterChange = { next ->
                            inactivityFilter = next
                            skippedProtectedCount = 0
                        },
                        memberSortMode = memberSortMode,
                        onMemberSortModeChange = { memberSortMode = it },
                        selectionMode = selectionMode,
                        onToggleSelectionMode = {
                            selectionMode = !selectionMode
                            if (!selectionMode) {
                                selectedMemberIds = emptySet()
                                skippedProtectedCount = 0
                            }
                        },
                        selectedMemberIds = selectedMemberIds,
                        onToggleMemberSelected = { agentId ->
                            selectedMemberIds = if (agentId in selectedMemberIds) {
                                selectedMemberIds - agentId
                            } else {
                                selectedMemberIds + agentId
                            }
                        },
                        eligibleFilteredIds = eligibleFilteredIds,
                        allEligibleSelected = allEligibleSelected,
                        onToggleSelectAllVisible = {
                            if (allEligibleSelected) {
                                selectedMemberIds = selectedMemberIds - eligibleFilteredIds
                                skippedProtectedCount = 0
                            } else {
                                selectedMemberIds = selectedMemberIds + eligibleFilteredIds
                                skippedProtectedCount = protectedFilteredCount
                            }
                        },
                        skippedProtectedCount = skippedProtectedCount,
                        visibleMemberLimit = visibleMemberLimit,
                        onVisibleMemberLimitChange = { visibleMemberLimit = it },
                        filteredMembers = filteredMembers,
                        displayedMembers = displayedMembers,
                        banSelectionMode = banSelectionMode,
                        onToggleBanSelectionMode = {
                            banSelectionMode = !banSelectionMode
                            if (!banSelectionMode) selectedBanIds = emptySet()
                        },
                        selectedBanIds = selectedBanIds,
                        onToggleBanSelected = { agentId ->
                            selectedBanIds = if (agentId in selectedBanIds) {
                                selectedBanIds - agentId
                            } else {
                                selectedBanIds + agentId
                            }
                        },
                        onClearBanSelection = {
                            banSelectionMode = false
                            selectedBanIds = emptySet()
                        },
                        accountingSubView = accountingSubView,
                        onAccountingSubViewChange = { accountingSubView = it },
                        accountingInterval = accountingInterval,
                        onAccountingIntervalChange = { accountingInterval = it },
                        landTeleportError = landTeleportError,
                        onLandTeleportErrorChange = { landTeleportError = it },
                        shellHeaderController = shellHeaderController,
                        foldBottomActionsIntoList = foldBottomActionsIntoList,
                        inlineHeaderContent = inlineHeaderContent,
                        bottomActionsBar = bottomActionsBar,
                        modals = modals,
                        uiScope = uiScope,
                        ctx = ctx,
                        cs = cs,
                    )

                    if (showBulkMembersBar) {
                        GroupDetailBulkMembersBar(
                            host = host,
                            current = current,
                            groupRoles = groupRoles,
                            selectedMemberIds = selectedMemberIds,
                            skippedProtectedCount = skippedProtectedCount,
                            canManageMemberRoles = canManageMemberRoles,
                            canEject = canEject,
                            canBan = canBanAccess && banListState.capAvailable,
                            isConnected = isConnected,
                            modals = modals,
                            onClearSelection = {
                                selectedMemberIds = emptySet()
                                skippedProtectedCount = 0
                                selectionMode = false
                            },
                        )
                    } else if (!foldBottomActionsIntoList) {
                        bottomActionsBar()
                    }
                }
            }
        }
    }

    GroupDetailPassSheetHost(
        show = showGroupPassSheet,
        groupId = current.id,
        groupName = current.name,
        ctx = ctx,
        sharePassLabel = sharePassLabel,
        copiedLinkMsg = copiedLinkMsg,
        showMemberSnackbar = showMemberSnackbar,
        onDismiss = { showGroupPassSheet = false },
        onScanQrClick = {
            showGroupPassSheet = false
            launchGroupQrScanner()
        },
    )
}

@Composable
private fun rememberGroupDetailScheduledNotices(
    host: ViewerHost,
    groupId: UUID,
    accountScope: String,
): List<ScheduledGroupNotice> {
    val composerStore = remember(host) { host.groupNoticeComposerStore }
    val composerRevision by composerStore.revision.collectAsStateWithLifecycle()
    val scheduledNotices by produceState(
        initialValue = emptyList<ScheduledGroupNotice>(),
        key1 = accountScope,
        key2 = groupId,
        key3 = composerRevision,
    ) {
        value = withContext(GroupNoticeComposerIo.dispatcher) {
            composerStore.loadScheduledNotices(accountScope, groupId)
        }
    }
    return scheduledNotices
}

@Composable
private fun rememberGroupHeaderSubtitle(profile: GroupProfile?): String = if (profile != null) {
    stringResource(
        FeatureSocialR.string.group_meta_summary,
        pluralStringResource(FeatureSocialR.plurals.group_member_count, profile.memberCount, profile.memberCount),
        pluralStringResource(FeatureSocialR.plurals.group_role_count_badge, profile.roleCount, profile.roleCount),
        stringResource(
            if (profile.openEnrollment) {
                FeatureSocialR.string.group_enrollment_open
            } else {
                FeatureSocialR.string.group_enrollment_invite_only
            },
        ),
    )
} else {
    stringResource(FeatureSocialR.string.group_fetching_profile)
}

@Composable
private fun GroupDetailPassSheetHost(
    show: Boolean,
    groupId: UUID,
    groupName: String,
    ctx: android.content.Context,
    sharePassLabel: String,
    copiedLinkMsg: String,
    showMemberSnackbar: (String) -> Unit,
    onDismiss: () -> Unit,
    onScanQrClick: () -> Unit,
) {
    if (show && groupId != Messages.NULL_UUID) {
        FeatureSocialHostBridge.modals.GroupPassSheet(
            groupId = groupId,
            groupName = groupName,
            onCopyPayload = { payload ->
                val copied = copyTextToClipboard(ctx, sharePassLabel, payload)
                if (copied) {
                    showMemberSnackbar(copiedLinkMsg)
                }
            },
            onDismiss = onDismiss,
            onScanQrClick = onScanQrClick,
        )
    }
}

private class GroupDetailSessionActions(
    private val host: ViewerHost,
    private val groupId: UUID,
    private val canViewAccounting: Boolean,
    private val landOfflineMsg: String,
) {
    fun requestGroupParcelsSafe() {
        val _ = runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = landOfflineMsg,
            onDisconnected = { msg -> host.session.recordGroupParcelsError(groupId, msg) },
        ) {
            val _ = host.session.requestGroupParcels(groupId)
        }
    }

    fun requestGroupAccountingSafe(
        subView: GroupAccountingSubView,
        interval: Int,
    ) {
        if (!canViewAccounting) return
        val _ = runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = landOfflineMsg,
            onDisconnected = { msg ->
                host.session.recordGroupAccountingError(
                    groupId = groupId,
                    subView = subView,
                    message = msg,
                    currentInterval = interval,
                )
            },
        ) {
            when (subView) {
                GroupAccountingSubView.PLANNING -> {
                    val _ = host.session.requestGroupAccountSummary(
                        groupId = groupId,
                        currentInterval = interval,
                    )
                }

                GroupAccountingSubView.DETAILS -> {
                    val _ = host.session.requestGroupAccountDetails(
                        groupId = groupId,
                        currentInterval = interval,
                    )
                }

                GroupAccountingSubView.SALES -> {
                    val _ = host.session.requestGroupAccountTransactions(
                        groupId = groupId,
                        currentInterval = interval,
                    )
                }
            }
        }
    }

    fun requestNoticeBody(
        noticeId: UUID,
        disconnectedMsg: String,
        ctx: android.content.Context,
        noticeLoadFailedMsg: String,
    ): String? {
        var errorMsg: String? = null
        val dispatched = try {
            runConnectedSessionAction(
                session = host.session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { errorMsg = it },
            ) {
                host.session.requestGroupNoticeBody(noticeId)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorMsg = e.toUserFacingError(ctx, fallbackMessage = noticeLoadFailedMsg)
            false
        }
        return if (dispatched) null else (errorMsg ?: noticeLoadFailedMsg)
    }
}

private data class GroupDetailMemberProjection(
    val filteredMembers: List<app.linkpoint.core.model.GroupMember>,
    val eligibleFilteredIds: Set<UUID>,
    val protectedFilteredCount: Int,
    val allEligibleSelected: Boolean,
    val displayedMembers: List<app.linkpoint.core.model.GroupMember>,
    val missingDisplayedMemberIds: List<UUID>,
)

@Composable
private fun rememberGroupDetailMemberProjection(
    activeTab: GroupDetailTab,
    members: List<app.linkpoint.core.model.GroupMember>,
    knownNames: Map<UUID, String>,
    memberSearch: String,
    selectedRoleFilter: String?,
    inactivityFilter: GroupMemberInactivityFilter,
    memberSortMode: GroupMemberSortMode,
    selfAgentId: UUID?,
    selectedMemberIds: Set<UUID>,
    visibleMemberLimit: Int,
): GroupDetailMemberProjection {
    val filteredMembers = remember(
        members,
        knownNames,
        memberSearch,
        selectedRoleFilter,
        inactivityFilter,
        memberSortMode,
    ) {
        GroupMemberInactivity.filterAndSort(
            members = members,
            knownNames = knownNames,
            query = memberSearch,
            selectedRoleFilter = selectedRoleFilter,
            inactivityFilter = inactivityFilter,
            sortMode = memberSortMode,
        )
    }
    val eligibleFilteredIds = remember(filteredMembers, selfAgentId) {
        filteredMembers
            .asSequence()
            .filter { !it.isOwner && it.agentId != selfAgentId }
            .map { it.agentId }
            .toSet()
    }
    val protectedFilteredCount = remember(filteredMembers, selfAgentId) {
        filteredMembers.count { it.isOwner || it.agentId == selfAgentId }
    }
    val allEligibleSelected = eligibleFilteredIds.isNotEmpty() && eligibleFilteredIds.all { it in selectedMemberIds }
    val displayedMembers = remember(filteredMembers, visibleMemberLimit) {
        filteredMembers.take(visibleMemberLimit)
    }
    val missingDisplayedMemberIds = remember(activeTab, displayedMembers, knownNames) {
        if (activeTab != GroupDetailTab.MEMBERS) {
            emptyList()
        } else {
            displayedMembers
                .asSequence()
                .map { it.agentId }
                .filter { it != Messages.NULL_UUID && !knownNames.containsKey(it) }
                .toList()
        }
    }
    return GroupDetailMemberProjection(
        filteredMembers = filteredMembers,
        eligibleFilteredIds = eligibleFilteredIds,
        protectedFilteredCount = protectedFilteredCount,
        allEligibleSelected = allEligibleSelected,
        displayedMembers = displayedMembers,
        missingDisplayedMemberIds = missingDisplayedMemberIds,
    )
}

@Composable
private fun GroupDetailBottomActionsBar(
    host: ViewerHost,
    current: GroupInfo,
    isActive: Boolean,
    canSetGroup: Boolean,
    foldBottomActionsIntoList: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider()
    AdaptiveCompactActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainer)
            .then(if (foldBottomActionsIntoList) Modifier else Modifier.shellOverlayBottomPadding())
            .padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
        spacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        primaryAction = { actionModifier ->
            CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                ThemedButton(
                    onClick = { host.groupTarget.value = current.id to current.name },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = actionModifier.testTag("group_open_chat_${current.id}"),
                ) {
                    Icon(LinkpointIcons.Comms.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureSocialR.string.group_action_group_chat))
                }
            }
        },
        secondaryAction = { actionModifier ->
            CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                ThemedButton(
                    enabled = canSetGroup,
                    onClick = { val _ = host.session.activateGroup(if (isActive) null else current.id) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = actionModifier.testTag("group_activate_tag"),
                ) {
                    Icon(
                        when {
                            !canSetGroup -> LinkpointIcons.System.Locked
                            isActive -> LinkpointIcons.Inventory.LabelOff
                            else -> LinkpointIcons.Avatar.Badge
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(
                        stringResource(
                            if (isActive) FeatureSocialR.string.group_action_clear_tag else FeatureSocialR.string.group_action_activate_tag,
                        ),
                    )
                }
            }
        },
    )
}

@Composable
private fun GroupDetailShellHeaderEffect(
    shellHeaderController: ShellSubscreenHeaderController?,
    groupHeaderTitle: String,
    groupHeaderSubtitle: String,
    groupBackCd: String,
    sharePassLabel: String,
    groupScanPassCd: String,
    onBack: () -> Unit,
    onShowGroupPassSheet: () -> Unit,
    onLaunchQrScanner: () -> Unit,
) {
    val currentOnBack by rememberUpdatedState(onBack)
    val currentLaunchScanner by rememberUpdatedState(onLaunchQrScanner)
    DisposableEffect(shellHeaderController, groupHeaderTitle, groupHeaderSubtitle, groupBackCd, sharePassLabel, groupScanPassCd) {
        shellHeaderController?.set(
            "group_detail",
            ShellSubscreenHeader(
                title = groupHeaderTitle,
                subtitle = groupHeaderSubtitle,
                onBack = { currentOnBack() },
                backContentDescription = groupBackCd,
                backButtonTestTag = "more_back_button",
                extraActions = {
                    ThemedIconButton(
                        onClick = onShowGroupPassSheet,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("group_share_pass_btn"),
                        // ui-audio-quiet: opens group pass sheet which emits DRAWER_OPEN
                        playInteractionSound = false,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.QrCode,
                            contentDescription = sharePassLabel,
                        )
                    }
                    ThemedIconButton(
                        onClick = { currentLaunchScanner() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("group_scan_pass_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.QrScan,
                            contentDescription = groupScanPassCd,
                        )
                    }
                },
            ),
        )
        onDispose {
            shellHeaderController?.set("group_detail", null)
        }
    }
}

@Composable
private fun GroupDetailInlineHeader(
    groupHeaderTitle: String,
    groupHeaderSubtitle: String,
    groupBackCd: String,
    sharePassLabel: String,
    groupScanPassCd: String,
    onBack: () -> Unit,
    onShowGroupPassSheet: () -> Unit,
    onLaunchQrScanner: () -> Unit,
) {
    ThemedScreenHeader(
        title = groupHeaderTitle,
        subtitle = groupHeaderSubtitle,
        onBack = onBack,
        backContentDescription = groupBackCd,
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
            vertical = LocalLinkpointDensity.current.compactSpacing,
        ),
        applyDefaultContentPadding = false,
        minHeight = 48.dp,
        compactOnNarrowOrLargeFont = false,
        trailingActions = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThemedIconButton(
                    onClick = onShowGroupPassSheet,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("group_share_pass_btn"),
                    // ui-audio-quiet: opens group pass sheet which emits DRAWER_OPEN
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.QrCode,
                        contentDescription = sharePassLabel,
                    )
                }
                ThemedIconButton(
                    onClick = onLaunchQrScanner,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("group_scan_pass_btn"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.QrScan,
                        contentDescription = groupScanPassCd,
                    )
                }
            }
        },
    )
}

@Composable
private fun GroupDetailTabBar(
    activeTab: GroupDetailTab,
    onSelectTab: (GroupDetailTab) -> Unit,
) {
    val groupDetailTabs = listOf(
        SubViewEntry("overview", stringResource(FeatureSocialR.string.social_group_tab_overview)),
        SubViewEntry("notices", stringResource(FeatureSocialR.string.social_group_tab_notices)),
        SubViewEntry("members", stringResource(FeatureSocialR.string.social_group_tab_members)),
        SubViewEntry("roles", stringResource(FeatureSocialR.string.social_group_tab_roles)),
        SubViewEntry("bans", stringResource(FeatureSocialR.string.social_group_tab_bans)),
        SubViewEntry("land_and_money", stringResource(FeatureSocialR.string.social_group_tab_land_and_money)),
        SubViewEntry("experiences", stringResource(FeatureSocialR.string.social_group_tab_experiences)),
    )
    ThemedSegmentedSubViewBar(
        entries = groupDetailTabs,
        selectedId = activeTab.name.lowercase(),
        onSelect = { selectedId ->
            GroupDetailTab.entries
                .firstOrNull { it.name.equals(selectedId, ignoreCase = true) }
                ?.let(onSelectTab)
        },
        hideOnLcars = false,
        scrollable = true,
        labelProvider = { entry ->
            when (entry.id) {
                "overview" -> stringResource(FeatureSocialR.string.group_tab_overview)
                "notices" -> stringResource(FeatureSocialR.string.group_tab_notices)
                "members" -> stringResource(FeatureSocialR.string.group_tab_members)
                "roles" -> stringResource(FeatureSocialR.string.group_tab_roles)
                "bans" -> stringResource(FeatureSocialR.string.group_tab_bans)
                "land_and_money" -> stringResource(FeatureSocialR.string.group_tab_land_and_money)
                else -> stringResource(FeatureSocialR.string.group_tab_experiences)
            }
        },
        testTagProvider = { entry ->
            when (entry.id) {
                "overview" -> "group_tab_overview"
                "notices" -> "group_tab_notices"
                "members" -> "group_tab_members"
                "roles" -> "group_tab_roles"
                "bans" -> "group_tab_bans"
                "land_and_money" -> "group_tab_land_and_money"
                else -> "group_tab_experiences"
            }
        },
    )
}

@Composable
private fun ColumnScope.GroupDetailTabList(
    activeTab: GroupDetailTab,
    onSelectTab: (GroupDetailTab) -> Unit,
    host: ViewerHost,
    current: GroupInfo,
    profile: GroupProfile?,
    groupTitles: List<GroupTitle>,
    groupRoles: List<GroupRoleData>,
    roleMembersMap: Map<UUID, Map<UUID, Set<UUID>>>,
    membersState: GroupMembersState,
    banListState: GroupBanListState,
    parcelsState: GroupParcelsState,
    accountingState: GroupAccountingState,
    groupExperiencesState: GroupExperiencesState,
    knownNames: Map<UUID, String>,
    friendIds: Set<UUID>,
    archivedNotices: List<GroupNoticeSummary>,
    filteredArchivedNotices: List<GroupNoticeSummary>,
    liveNoticesById: Map<UUID, GroupNotice>,
    topLiveNotices: List<GroupNotice>,
    scheduledNotices: List<ScheduledGroupNotice>,
    accountScope: String,
    groupTitlesLoader: GroupInlineLoaderController,
    groupRolesLoader: GroupInlineLoaderController,
    activeRoleTitle: String,
    totalMembersCount: Int,
    totalRolesCount: Int,
    totalContributedTier: Int?,
    effectivePowers: Long,
    ownerRoleId: UUID,
    isActive: Boolean,
    isConnected: Boolean,
    canSetGroup: Boolean,
    canChangeIdentity: Boolean,
    canSendNotices: Boolean,
    canInvite: Boolean,
    canEject: Boolean,
    canBanAccess: Boolean,
    canManageMemberRoles: Boolean,
    canViewAccounting: Boolean,
    canBulkTriage: Boolean,
    titleUpdateFailedMsg: String,
    prefUpdateFailedMsg: String,
    disconnectedMsg: String,
    unbanFailedMsg: String,
    teleportFailedMsg: String,
    landOfflineMsg: String,
    runGroupInlineSessionAction: (String, () -> Unit) -> Unit,
    showMemberSnackbar: (String) -> Unit,
    requestNoticeBodySafe: (UUID) -> Unit,
    requestGroupParcelsSafe: () -> Unit,
    requestGroupAccountingSafe: (GroupAccountingSubView, Int) -> Unit,
    noticeSearch: String,
    onNoticeSearchChange: (String) -> Unit,
    noticeAttachmentsOnly: Boolean,
    onNoticeAttachmentsOnlyChange: (Boolean) -> Unit,
    noticeSortMode: GroupNoticeSortMode,
    onNoticeSortModeChange: (GroupNoticeSortMode) -> Unit,
    noticeSortMenuExpanded: Boolean,
    onNoticeSortMenuExpandedChange: (Boolean) -> Unit,
    noticesRefreshing: Boolean,
    onRefreshNotices: () -> Unit,
    expandedNoticeId: UUID?,
    onExpandedNoticeIdChange: (UUID?) -> Unit,
    loadingNoticeId: UUID?,
    onLoadingNoticeIdChange: (UUID?) -> Unit,
    noticeLoadError: Pair<UUID, String>?,
    onNoticeLoadErrorChange: (Pair<UUID, String>?) -> Unit,
    memberSearch: String,
    onMemberSearchChange: (String) -> Unit,
    selectedRoleFilter: String?,
    onSelectedRoleFilterChange: (String?) -> Unit,
    roleFilterExpanded: Boolean,
    onRoleFilterExpandedChange: (Boolean) -> Unit,
    inactivityFilter: GroupMemberInactivityFilter,
    onInactivityFilterChange: (GroupMemberInactivityFilter) -> Unit,
    memberSortMode: GroupMemberSortMode,
    onMemberSortModeChange: (GroupMemberSortMode) -> Unit,
    selectionMode: Boolean,
    onToggleSelectionMode: () -> Unit,
    selectedMemberIds: Set<UUID>,
    onToggleMemberSelected: (UUID) -> Unit,
    eligibleFilteredIds: Set<UUID>,
    allEligibleSelected: Boolean,
    onToggleSelectAllVisible: () -> Unit,
    skippedProtectedCount: Int,
    visibleMemberLimit: Int,
    onVisibleMemberLimitChange: (Int) -> Unit,
    filteredMembers: List<app.linkpoint.core.model.GroupMember>,
    displayedMembers: List<app.linkpoint.core.model.GroupMember>,
    banSelectionMode: Boolean,
    onToggleBanSelectionMode: () -> Unit,
    selectedBanIds: Set<UUID>,
    onToggleBanSelected: (UUID) -> Unit,
    onClearBanSelection: () -> Unit,
    accountingSubView: GroupAccountingSubView,
    onAccountingSubViewChange: (GroupAccountingSubView) -> Unit,
    accountingInterval: Int,
    onAccountingIntervalChange: (Int) -> Unit,
    landTeleportError: String?,
    onLandTeleportErrorChange: (String?) -> Unit,
    shellHeaderController: ShellSubscreenHeaderController?,
    foldBottomActionsIntoList: Boolean,
    inlineHeaderContent: @Composable () -> Unit,
    bottomActionsBar: @Composable () -> Unit,
    modals: GroupsModalState,
    uiScope: CoroutineScope,
    ctx: android.content.Context,
    cs: androidx.compose.material3.ColorScheme,
) {
    val detailLook = LocalLinkpointLook.current
    val inlineHeaderExtraBottomSpace = (detailLook.densityTokens.listSpacing - detailLook.cardStackSpacing).coerceAtLeast(0.dp)
    LazyColumn(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .testTag("group_detail_list"),
        contentPadding = if (foldBottomActionsIntoList) {
            detailLook.densityTokens.screenContentPadding.withShellOverlayBottom()
        } else {
            detailLook.densityTokens.screenContentPadding
        },
        verticalArrangement = Arrangement.spacedBy(detailLook.cardStackSpacing),
    ) {
        if (shellHeaderController == null && foldBottomActionsIntoList) {
            item(key = "group_detail_inline_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = inlineHeaderExtraBottomSpace),
                ) {
                    inlineHeaderContent()
                }
            }
        }
        when (activeTab) {
            GroupDetailTab.OVERVIEW -> groupDetailOverviewItems(
                host = host, current = current, profile = profile,
                groupTitles = groupTitles, groupRoles = groupRoles,
                groupTitlesLoader = groupTitlesLoader,
                activeRoleTitle = activeRoleTitle,
                totalMembersCount = totalMembersCount,
                totalRolesCount = totalRolesCount, totalContributedTier = totalContributedTier,
                isActive = isActive, canSetGroup = canSetGroup,
                canChangeIdentity = canChangeIdentity,
                canSendNotices = canSendNotices, canInvite = canInvite,
                titleUpdateFailedMsg = titleUpdateFailedMsg,
                prefUpdateFailedMsg = prefUpdateFailedMsg,
                runGroupInlineSessionAction = runGroupInlineSessionAction,
                modals = modals, cs = cs,
            )

            GroupDetailTab.NOTICES -> groupDetailNoticesItems(
                host = host, current = current, canSendNotices = canSendNotices,
                isConnected = isConnected,
                scheduledNotices = scheduledNotices,
                onSendScheduledNoticeNow = { notice ->
                    uiScope.launch {
                        val result = withContext(GroupNoticeComposerIo.dispatcher) {
                            FeatureSocialHostBridge.modals.sendScheduledGroupNoticeNow(
                                context = ctx,
                                host = host,
                                notice = notice,
                            )
                        }
                        val err = result.exceptionOrNull()?.toUserFacingError(
                            ctx,
                            fallbackResId = FeatureSocialR.string.group_scheduled_notice_status_failed,
                        )
                        if (result.isFailure) {
                            showMemberSnackbar(err ?: ctx.getString(FeatureSocialR.string.group_scheduled_notice_status_failed))
                        } else {
                            showMemberSnackbar(ctx.getString(FeatureSocialR.string.group_scheduled_notice_sent_snackbar))
                        }
                    }
                },
                onCancelScheduledNotice = { notice ->
                    host.scope.launch(GroupNoticeComposerIo.dispatcher) {
                        FeatureSocialHostBridge.modals.cancelAndDeleteScheduledGroupNotice(
                            context = ctx,
                            accountScope = accountScope,
                            noticeId = notice.id,
                        )
                    }
                },
                noticeSearch = noticeSearch, onNoticeSearchChange = onNoticeSearchChange,
                noticeAttachmentsOnly = noticeAttachmentsOnly,
                onNoticeAttachmentsOnlyChange = onNoticeAttachmentsOnlyChange,
                noticeSortMode = noticeSortMode, onNoticeSortModeChange = onNoticeSortModeChange,
                noticeSortMenuExpanded = noticeSortMenuExpanded,
                onNoticeSortMenuExpandedChange = onNoticeSortMenuExpandedChange,
                noticesRefreshing = noticesRefreshing,
                onRefreshNotices = onRefreshNotices,
                topLiveNotices = topLiveNotices,
                archivedNotices = archivedNotices,
                filteredArchivedNotices = filteredArchivedNotices,
                liveNoticesById = liveNoticesById,
                expandedNoticeId = expandedNoticeId,
                onExpandedNoticeIdChange = onExpandedNoticeIdChange,
                loadingNoticeId = loadingNoticeId,
                onLoadingNoticeIdChange = onLoadingNoticeIdChange,
                noticeLoadError = noticeLoadError,
                onNoticeLoadErrorChange = onNoticeLoadErrorChange,
                requestNoticeBodySafe = requestNoticeBodySafe,
                modals = modals, uiScope = uiScope, cs = cs,
            )

            GroupDetailTab.MEMBERS -> groupDetailMembersItems(
                host = host, current = current, membersState = membersState,
                groupRoles = groupRoles, knownNames = knownNames, friendIds = friendIds,
                activeRoleTitle = activeRoleTitle, totalRolesCount = totalRolesCount,
                totalMembersCount = totalMembersCount, canSendNotices = canSendNotices,
                banListState = banListState,
                isConnected = isConnected, canInvite = canInvite, canEject = canEject,
                canBanAccess = canBanAccess, canManageMemberRoles = canManageMemberRoles,
                scheduledNotices = scheduledNotices,
                onManageScheduledNotices = { onSelectTab(GroupDetailTab.NOTICES) },
                memberSearch = memberSearch, onMemberSearchChange = onMemberSearchChange,
                selectedRoleFilter = selectedRoleFilter,
                onSelectedRoleFilterChange = onSelectedRoleFilterChange,
                roleFilterExpanded = roleFilterExpanded,
                onRoleFilterExpandedChange = onRoleFilterExpandedChange,
                inactivityFilter = inactivityFilter,
                onInactivityFilterChange = onInactivityFilterChange,
                memberSortMode = memberSortMode,
                onMemberSortModeChange = onMemberSortModeChange,
                canBulkTriage = canBulkTriage,
                selectionMode = selectionMode,
                onToggleSelectionMode = onToggleSelectionMode,
                selectedMemberIds = selectedMemberIds,
                onToggleMemberSelected = onToggleMemberSelected,
                eligibleVisibleCount = eligibleFilteredIds.size,
                allEligibleSelected = allEligibleSelected,
                onToggleSelectAllVisible = onToggleSelectAllVisible,
                skippedProtectedCount = skippedProtectedCount,
                visibleMemberLimit = visibleMemberLimit,
                onVisibleMemberLimitChange = onVisibleMemberLimitChange,
                filteredMembers = filteredMembers, displayedMembers = displayedMembers,
                disconnectedMsg = disconnectedMsg, showMemberSnackbar = showMemberSnackbar,
                modals = modals, ctx = ctx, cs = cs,
            )

            GroupDetailTab.ROLES, GroupDetailTab.BANS, GroupDetailTab.LAND_AND_MONEY ->
                groupDetailAdminTabItems(
                    activeTab = activeTab, host = host, current = current,
                    groupRoles = groupRoles, roleMembersMap = roleMembersMap,
                    effectivePowers = effectivePowers, ownerRoleId = ownerRoleId,
                    banListState = banListState, canBanAccess = canBanAccess,
                    knownNames = knownNames, unbanFailedMsg = unbanFailedMsg,
                    banSelectionMode = banSelectionMode,
                    onToggleBanSelectionMode = onToggleBanSelectionMode,
                    selectedBanIds = selectedBanIds,
                    onToggleBanSelected = onToggleBanSelected,
                    onClearBanSelection = onClearBanSelection,
                    parcelsState = parcelsState, accountingState = accountingState,
                    totalContributedTier = totalContributedTier,
                    canViewAccounting = canViewAccounting,
                    accountingSubView = accountingSubView,
                    onAccountingSubViewChange = onAccountingSubViewChange,
                    accountingInterval = accountingInterval,
                    onAccountingIntervalChange = onAccountingIntervalChange,
                    landTeleportError = landTeleportError,
                    onLandTeleportErrorChange = onLandTeleportErrorChange,
                    teleportFailedMsg = teleportFailedMsg,
                    landOfflineMsg = landOfflineMsg,
                    isConnected = isConnected, uiScope = uiScope, modals = modals,
                    requestGroupParcelsSafe = requestGroupParcelsSafe,
                    requestGroupAccountingSafe = requestGroupAccountingSafe,
                    rolesLoadState = groupRolesLoader.state,
                    onRetryRoles = groupRolesLoader.retry,
                )

            GroupDetailTab.EXPERIENCES -> groupDetailExperiencesItems(
                state = groupExperiencesState,
                isConnected = isConnected,
                onRefresh = {
                    val _ = uiScope.launch {
                        val _ = host.session.refreshGroupExperiences(current.id, force = true)
                    }
                },
                onOpenExperience = { experienceId ->
                    host.openExperienceInspector(experienceId)
                },
            )
        }
        if (foldBottomActionsIntoList) {
            item(key = "group_detail_actions_footer") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    bottomActionsBar()
                }
            }
        }
    }
}

@Composable
private fun GroupDetailDataEffects(
    host: ViewerHost,
    groupId: UUID,
    activeTab: GroupDetailTab,
    isConnected: Boolean,
    membersState: GroupMembersState,
    groupRoles: List<GroupRoleData>,
    canManageMemberRoles: Boolean,
    canBanAccess: Boolean,
    missingDisplayedMemberIds: List<UUID>,
    liveNoticesById: Map<UUID, GroupNotice>,
    loadingNoticeId: UUID?,
    onLoadingNoticeIdChange: (UUID?) -> Unit,
    noticeLoadError: Pair<UUID, String>?,
    onNoticeLoadErrorChange: (Pair<UUID, String>?) -> Unit,
    noticeLoadAttempt: Int,
    noticeLoadTimeoutMsg: String,
    noticeRefreshNonce: Int,
    onNoticesRefreshingChange: (Boolean) -> Unit,
    accountingSubView: GroupAccountingSubView,
    accountingInterval: Int,
    onClearLandTeleportError: () -> Unit,
    requestGroupParcelsSafe: () -> Unit,
    requestGroupAccountingSafe: (GroupAccountingSubView, Int) -> Unit,
    modals: GroupsModalState,
) {
    LaunchedEffect(missingDisplayedMemberIds, isConnected) {
        if (isConnected && missingDisplayedMemberIds.isNotEmpty()) {
            host.session.requestNames(missingDisplayedMemberIds)
        }
    }

    LaunchedEffect(groupId) {
        host.session.markGroupNoticesRead(groupId)
        val _ = runCatching {
            host.session.requestGroupProfile(groupId)
            host.session.requestGroupNotices(groupId)
        }
    }

    LaunchedEffect(loadingNoticeId, noticeLoadError, liveNoticesById) {
        val target = loadingNoticeId
        if (target != null && liveNoticesById.containsKey(target)) {
            onLoadingNoticeIdChange(null)
        }
        val failedTarget = noticeLoadError?.first
        if (failedTarget != null && liveNoticesById.containsKey(failedTarget)) {
            onNoticeLoadErrorChange(null)
        }
    }

    LaunchedEffect(loadingNoticeId, noticeLoadAttempt) {
        val target = loadingNoticeId ?: return@LaunchedEffect
        delay(GROUP_INLINE_LOAD_TIMEOUT_MS)
        if (loadingNoticeId == target && !liveNoticesById.containsKey(target)) {
            onLoadingNoticeIdChange(null)
            onNoticeLoadErrorChange(target to noticeLoadTimeoutMsg)
        }
    }

    LaunchedEffect(groupId, noticeRefreshNonce) {
        if (noticeRefreshNonce > 0) {
            onNoticesRefreshingChange(true)
            try {
                host.session.requestGroupNotices(groupId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Disconnected or failed request; clear refresh indicator after brief feedback.
            }
            delay(600L)
            onNoticesRefreshingChange(false)
        }
    }

    LaunchedEffect(groupId, activeTab) {
        when (activeTab) {
            GroupDetailTab.MEMBERS -> {
                val _ = runCatching {
                    if (membersState.members.isEmpty() && !membersState.loading) {
                        host.session.requestGroupMembers(groupId)
                    }
                    if (groupRoles.isEmpty()) {
                        host.session.requestGroupRoles(groupId)
                    }
                    if (canManageMemberRoles) {
                        host.session.requestGroupRoleMembers(groupId)
                    }
                }
            }

            GroupDetailTab.ROLES -> Unit

            GroupDetailTab.BANS -> {
                if (canBanAccess) {
                    modals.banActionError = null
                    val _ = host.session.fetchGroupBanList(groupId)
                }
            }

            GroupDetailTab.LAND_AND_MONEY -> {
                onClearLandTeleportError()
                requestGroupParcelsSafe()
                if (membersState.members.isEmpty() && !membersState.loading) {
                    val _ = runConnectedSessionAction(host.session) {
                        host.session.requestGroupMembers(groupId)
                    }
                }
                requestGroupAccountingSafe(accountingSubView, accountingInterval)
            }

            GroupDetailTab.EXPERIENCES -> Unit

            else -> Unit
        }
    }

    LaunchedEffect(groupId, activeTab, isConnected) {
        if (activeTab == GroupDetailTab.EXPERIENCES && isConnected) {
            val _ = host.session.refreshGroupExperiences(groupId, force = false)
        }
    }
}

@Composable
private fun GroupDetailBulkMembersBar(
    host: ViewerHost,
    current: GroupInfo,
    groupRoles: List<GroupRoleData>,
    selectedMemberIds: Set<UUID>,
    skippedProtectedCount: Int,
    canManageMemberRoles: Boolean,
    canEject: Boolean,
    canBan: Boolean,
    isConnected: Boolean,
    modals: GroupsModalState,
    onClearSelection: () -> Unit,
) {
    GroupMembersBulkActionBar(
        selectedCount = selectedMemberIds.size,
        canManageRoles = canManageMemberRoles,
        canEject = canEject,
        canBan = canBan,
        isConnected = isConnected,
        applyOverlayBottomPadding = true,
        onBulkRoles = {
            val _ = runCatching {
                if (groupRoles.isEmpty()) host.session.requestGroupRoles(current.id)
                host.session.requestGroupRoleMembers(current.id)
            }
            modals.bulkAssignRolesTarget = BulkMemberActionRequest(
                group = current,
                memberIds = selectedMemberIds.toList(),
                skippedProtectedCount = skippedProtectedCount,
                onCompleted = onClearSelection,
            )
        },
        onBulkEject = {
            modals.confirmBulkEject = BulkMemberActionRequest(
                group = current,
                memberIds = selectedMemberIds.toList(),
                skippedProtectedCount = skippedProtectedCount,
                onCompleted = onClearSelection,
            )
        },
        onBulkBan = {
            modals.confirmBulkBan = BulkMemberActionRequest(
                group = current,
                memberIds = selectedMemberIds.toList(),
                skippedProtectedCount = skippedProtectedCount,
                onCompleted = onClearSelection,
            )
        },
    )
}

@Composable
private fun GroupDetailTabSelectionResetEffect(
    activeTab: GroupDetailTab,
    onClearMemberSelection: () -> Unit,
    onClearBanSelection: () -> Unit,
) {
    LaunchedEffect(activeTab) {
        if (activeTab != GroupDetailTab.MEMBERS) {
            onClearMemberSelection()
        }
        if (activeTab != GroupDetailTab.BANS) {
            onClearBanSelection()
        }
    }
}

@Composable
private fun rememberGroupDetailInlineLoaders(
    host: ViewerHost,
    groupId: UUID,
    hasTitles: Boolean,
    hasRoles: Boolean,
    isRolesTabActive: Boolean,
    isConnected: Boolean,
    disconnectedMsg: String,
    roleTitleLoadTimeoutMsg: String,
    roleTitleLoadFailedMsg: String,
    rolesLoadTimeoutMsg: String,
    rolesLoadFailedMsg: String,
): Pair<GroupInlineLoaderController, GroupInlineLoaderController> {
    val groupTitlesLoader = rememberGroupInlineLoader(
        groupId = groupId,
        hasData = hasTitles,
        isConnected = isConnected,
        session = host.session,
        disconnectedMessage = disconnectedMsg,
        timeoutMessage = roleTitleLoadTimeoutMsg,
        failureMessage = roleTitleLoadFailedMsg,
        request = { targetId -> host.session.requestGroupTitles(targetId) },
    )
    val groupRolesLoader = rememberGroupInlineLoader(
        groupId = groupId,
        hasData = hasRoles,
        isConnected = isConnected,
        session = host.session,
        disconnectedMessage = disconnectedMsg,
        timeoutMessage = rolesLoadTimeoutMsg,
        failureMessage = rolesLoadFailedMsg,
        enabled = isRolesTabActive,
        request = { targetId ->
            host.session.requestGroupRoles(targetId)
            host.session.requestGroupRoleMembers(targetId)
        },
    )
    return groupTitlesLoader to groupRolesLoader
}
