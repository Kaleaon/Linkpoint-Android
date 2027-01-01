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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.groups.ViewerHostScheduledNoticeAdapter
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.qr.GroupPassSheet
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

@Composable
internal fun GroupDetailView(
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
    val teleportFailedMsg = stringResource(R.string.group_land_teleport_failed)
    val landOfflineMsg = stringResource(R.string.group_land_offline_error)
    var accountingSubView by remember(current.id) { mutableStateOf(GroupAccountingSubView.PLANNING) }
    var accountingInterval by remember(current.id) { mutableIntStateOf(0) }
    var landTeleportError by remember(current.id) { mutableStateOf<String?>(null) }
    var showGroupPassSheet by remember(current.id) { mutableStateOf(false) }
    val sharePassLabel = stringResource(R.string.qr_action_share_pass)
    val copiedLinkMsg = stringResource(R.string.qr_copied_notice)
    val launchGroupQrScanner = rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            val _ = host.handleScannedPairingPayload(payload)
        },
        onScanError = { message ->
            showMemberSnackbar(message)
        },
    )
    fun requestGroupParcelsSafe() {
        val _ = runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = landOfflineMsg,
            onDisconnected = { msg -> host.session.recordGroupParcelsError(current.id, msg) },
        ) {
            val _ = host.session.requestGroupParcels(current.id)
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
                    groupId = current.id,
                    subView = subView,
                    message = msg,
                    currentInterval = interval,
                )
            },
        ) {
            when (subView) {
                GroupAccountingSubView.PLANNING -> {
                    val _ = host.session.requestGroupAccountSummary(
                        groupId = current.id,
                        currentInterval = interval,
                    )
                }

                GroupAccountingSubView.DETAILS -> {
                    val _ = host.session.requestGroupAccountDetails(
                        groupId = current.id,
                        currentInterval = interval,
                    )
                }

                GroupAccountingSubView.SALES -> {
                    val _ = host.session.requestGroupAccountTransactions(
                        groupId = current.id,
                        currentInterval = interval,
                    )
                }
            }
        }
    }
    val unbanFailedMsg = stringResource(R.string.group_unban_failed)
    val activeRoleTitle = groupTitles.firstOrNull { it.selected }?.title?.ifBlank { null }
        ?: profile?.memberTitle?.ifBlank { null }
        ?: stringResource(R.string.group_membership_default_title)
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
        ScheduledGroupNoticeCoordinator.resolveAccountScope(host)
    }
    val composerStore = remember(host) { host.groupNoticeComposerStore }
    val composerRevision by composerStore.revision.collectAsStateWithLifecycle()
    val scheduledNotices by produceState(
        initialValue = emptyList<ScheduledGroupNotice>(),
        key1 = accountScope,
        key2 = current.id,
        key3 = composerRevision,
    ) {
        value = withContext(GroupNoticeComposerIo.dispatcher) {
            composerStore.loadScheduledNotices(accountScope, current.id)
        }
    }
    LaunchedEffect(activeTab) {
        if (activeTab != GroupDetailTab.MEMBERS) {
            selectionMode = false
            selectedMemberIds = emptySet()
            skippedProtectedCount = 0
        }
        if (activeTab != GroupDetailTab.BANS) {
            banSelectionMode = false
            selectedBanIds = emptySet()
        }
    }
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
    val noticeLoadFailedMsg = stringResource(R.string.group_notice_load_failed)
    val noticeLoadTimeoutMsg = stringResource(R.string.group_notice_load_timeout)
    fun requestNoticeBodySafe(noticeId: UUID) {
        noticeLoadError = null
        loadingNoticeId = noticeId
        noticeLoadAttempt++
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
        if (!dispatched) {
            loadingNoticeId = null
            noticeLoadError = noticeId to (errorMsg ?: noticeLoadFailedMsg)
        }
    }
    val groupTitlesLoader = rememberGroupInlineLoader(
        groupId = current.id,
        hasData = groupTitles.isNotEmpty(),
        isConnected = isConnected,
        session = host.session,
        disconnectedMessage = disconnectedMsg,
        timeoutMessage = roleTitleLoadTimeoutMsg,
        failureMessage = roleTitleLoadFailedMsg,
        request = { targetId -> host.session.requestGroupTitles(targetId) },
    )
    val groupRolesLoader = rememberGroupInlineLoader(
        groupId = current.id,
        hasData = groupRoles.isNotEmpty(),
        isConnected = isConnected,
        session = host.session,
        disconnectedMessage = disconnectedMsg,
        timeoutMessage = rolesLoadTimeoutMsg,
        failureMessage = rolesLoadFailedMsg,
        enabled = activeTab == GroupDetailTab.ROLES,
        request = { targetId ->
            host.session.requestGroupRoles(targetId)
            host.session.requestGroupRoleMembers(targetId)
        },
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
    val filteredMembers = remember(
        membersState.members,
        knownNames,
        memberSearch,
        selectedRoleFilter,
        inactivityFilter,
        memberSortMode,
    ) {
        GroupMemberInactivity.filterAndSort(
            members = membersState.members,
            knownNames = knownNames,
            query = memberSearch,
            selectedRoleFilter = selectedRoleFilter,
            inactivityFilter = inactivityFilter,
            sortMode = memberSortMode,
        )
    }
    val canBulkTriage = canManageMemberRoles || canEject || (canBanAccess && banListState.capAvailable)
    val selfAgentId = host.session.selfId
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

    LaunchedEffect(missingDisplayedMemberIds, isConnected) {
        if (isConnected && missingDisplayedMemberIds.isNotEmpty()) {
            host.session.requestNames(missingDisplayedMemberIds)
        }
    }

    LaunchedEffect(current.id) {
        host.session.markGroupNoticesRead(current.id)
        val _ = runCatching {
            host.session.requestGroupProfile(current.id)
            host.session.requestGroupNotices(current.id)
        }
    }

    LaunchedEffect(loadingNoticeId, noticeLoadError, liveNoticesById) {
        val target = loadingNoticeId
        if (target != null && liveNoticesById.containsKey(target)) {
            loadingNoticeId = null
        }
        val failedTarget = noticeLoadError?.first
        if (failedTarget != null && liveNoticesById.containsKey(failedTarget)) {
            noticeLoadError = null
        }
    }

    LaunchedEffect(loadingNoticeId, noticeLoadAttempt) {
        val target = loadingNoticeId ?: return@LaunchedEffect
        delay(GROUP_INLINE_LOAD_TIMEOUT_MS)
        if (loadingNoticeId == target && !liveNoticesById.containsKey(target)) {
            loadingNoticeId = null
            noticeLoadError = target to noticeLoadTimeoutMsg
        }
    }

    LaunchedEffect(current.id, noticeRefreshNonce) {
        if (noticeRefreshNonce > 0) {
            noticesRefreshing = true
            try {
                host.session.requestGroupNotices(current.id)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Disconnected or failed request; clear refresh indicator after brief feedback.
            }
            delay(600L)
            noticesRefreshing = false
        }
    }

    LaunchedEffect(current.id, activeTab) {
        when (activeTab) {
            GroupDetailTab.MEMBERS -> {
                val _ = runCatching {
                    if (membersState.members.isEmpty() && !membersState.loading) {
                        host.session.requestGroupMembers(current.id)
                    }
                    if (groupRoles.isEmpty()) {
                        host.session.requestGroupRoles(current.id)
                    }
                    if (canManageMemberRoles) {
                        host.session.requestGroupRoleMembers(current.id)
                    }
                }
            }

            GroupDetailTab.ROLES -> Unit

            GroupDetailTab.BANS -> {
                if (canBanAccess) {
                    modals.banActionError = null
                    val _ = host.session.fetchGroupBanList(current.id)
                }
            }

            GroupDetailTab.LAND_AND_MONEY -> {
                landTeleportError = null
                requestGroupParcelsSafe()
                if (membersState.members.isEmpty() && !membersState.loading) {
                    val _ = runConnectedSessionAction(host.session) {
                        host.session.requestGroupMembers(current.id)
                    }
                }
                requestGroupAccountingSafe(accountingSubView, accountingInterval)
            }

            GroupDetailTab.EXPERIENCES -> Unit

            else -> Unit
        }
    }

    LaunchedEffect(current.id, activeTab, isConnected) {
        if (activeTab == GroupDetailTab.EXPERIENCES && isConnected) {
            val _ = host.session.refreshGroupExperiences(current.id, force = false)
        }
    }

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
                                    Text(stringResource(R.string.group_action_group_chat))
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
                                            if (isActive) R.string.group_action_clear_tag else R.string.group_action_activate_tag,
                                        ),
                                    )
                                }
                            }
                        },
                    )
                }
                val shellHeaderController = LocalShellSubscreenHeaderController.current
                val groupHeaderTitle = current.name.ifBlank { "—" }
                val groupHeaderSubtitle = if (profile != null) {
                    stringResource(
                        R.string.group_meta_summary,
                        pluralStringResource(R.plurals.group_member_count, profile.memberCount, profile.memberCount),
                        pluralStringResource(R.plurals.group_role_count_badge, profile.roleCount, profile.roleCount),
                        stringResource(
                            if (profile.openEnrollment) {
                                R.string.group_enrollment_open
                            } else {
                                R.string.group_enrollment_invite_only
                            },
                        ),
                    )
                } else {
                    stringResource(R.string.group_fetching_profile)
                }
                val groupBackCd = stringResource(R.string.group_back_cd)
                val groupScanPassCd = stringResource(R.string.qr_action_scan_pass)
                val currentOnBack by rememberUpdatedState(onBack)
                val currentLaunchScanner by rememberUpdatedState(launchGroupQrScanner)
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
                                    onClick = { showGroupPassSheet = true },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("group_share_pass_btn"),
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
                val inlineHeaderContent: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainer)
                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedIconButton(
                            onClick = { onBack() },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                LinkpointIcons.Nav.Back,
                                contentDescription = groupBackCd,
                            )
                        }
                        Column(modifier = Modifier.weight(1f).padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding)) {
                            val detailHeaderIsEditorial = LocalLinkpointLook.current.look.head == HeadStyle.EDITORIAL
                            val detailHeaderTitleStyle = if (detailHeaderIsEditorial) {
                                LayoutPacks.editorialMastheadTitleStyle(LocalLinkpointLayout.current, MaterialTheme.typography)
                            } else {
                                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = groupHeaderTitle,
                                style = detailHeaderTitleStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = groupHeaderSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ThemedIconButton(
                            onClick = { showGroupPassSheet = true },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("group_share_pass_btn"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.QrCode,
                                contentDescription = sharePassLabel,
                            )
                        }
                        ThemedIconButton(
                            onClick = launchGroupQrScanner,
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
                }
                Column(modifier = Modifier.fillMaxSize().testTag("group_detail_view")) {
                    if (shellHeaderController == null && !foldBottomActionsIntoList) {
                        inlineHeaderContent()
                    }

                    val groupDetailTabs = listOf(
                        SubViewEntry("overview", stringResource(R.string.social_group_tab_overview)),
                        SubViewEntry("notices", stringResource(R.string.social_group_tab_notices)),
                        SubViewEntry("members", stringResource(R.string.social_group_tab_members)),
                        SubViewEntry("roles", stringResource(R.string.social_group_tab_roles)),
                        SubViewEntry("bans", stringResource(R.string.social_group_tab_bans)),
                        SubViewEntry("land_and_money", stringResource(R.string.social_group_tab_land_and_money)),
                        SubViewEntry("experiences", stringResource(R.string.social_group_tab_experiences)),
                    )
                    ThemedSegmentedSubViewBar(
                        entries = groupDetailTabs,
                        selectedId = activeTab.name.lowercase(),
                        onSelect = { selectedId ->
                            GroupDetailTab.entries
                                .firstOrNull { it.name.equals(selectedId, ignoreCase = true) }
                                ?.let { activeTab = it }
                        },
                        hideOnLcars = false,
                        scrollable = true,
                        labelProvider = { entry ->
                            when (entry.id) {
                                "overview" -> stringResource(R.string.group_tab_overview)
                                "notices" -> stringResource(R.string.group_tab_notices)
                                "members" -> stringResource(R.string.group_tab_members)
                                "roles" -> stringResource(R.string.group_tab_roles)
                                "bans" -> stringResource(R.string.group_tab_bans)
                                "land_and_money" -> stringResource(R.string.group_tab_land_and_money)
                                else -> stringResource(R.string.group_tab_experiences)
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
                                            ScheduledGroupNoticeCoordinator.sendScheduledNoticeNow(
                                                context = ctx,
                                                notice = notice,
                                                session = ViewerHostScheduledNoticeAdapter(host),
                                            )
                                        }
                                        val err = result.exceptionOrNull()?.toUserFacingError(
                                            ctx,
                                            fallbackResId = R.string.group_scheduled_notice_status_failed,
                                        )
                                        if (result.isFailure) {
                                            showMemberSnackbar(err ?: ctx.getString(R.string.group_scheduled_notice_status_failed))
                                        } else {
                                            showMemberSnackbar(ctx.getString(R.string.group_scheduled_notice_sent_snackbar))
                                        }
                                    }
                                },
                                onCancelScheduledNotice = { notice ->
                                    host.scope.launch(GroupNoticeComposerIo.dispatcher) {
                                        val _ = ScheduledGroupNoticeCoordinator.cancelAndDeleteNotice(
                                            context = ctx,
                                            accountScope = accountScope,
                                            noticeId = notice.id,
                                        )
                                    }
                                },
                                noticeSearch = noticeSearch, onNoticeSearchChange = { noticeSearch = it },
                                noticeAttachmentsOnly = noticeAttachmentsOnly,
                                onNoticeAttachmentsOnlyChange = { noticeAttachmentsOnly = it },
                                noticeSortMode = noticeSortMode, onNoticeSortModeChange = { noticeSortMode = it },
                                noticeSortMenuExpanded = noticeSortMenuExpanded,
                                onNoticeSortMenuExpandedChange = { noticeSortMenuExpanded = it },
                                noticesRefreshing = noticesRefreshing,
                                onRefreshNotices = { noticeRefreshNonce += 1 },
                                topLiveNotices = topLiveNotices,
                                archivedNotices = archivedNotices,
                                filteredArchivedNotices = filteredArchivedNotices,
                                liveNoticesById = liveNoticesById,
                                expandedNoticeId = expandedNoticeId,
                                onExpandedNoticeIdChange = { expandedNoticeId = it },
                                loadingNoticeId = loadingNoticeId,
                                onLoadingNoticeIdChange = { loadingNoticeId = it },
                                noticeLoadError = noticeLoadError,
                                onNoticeLoadErrorChange = { noticeLoadError = it },
                                requestNoticeBodySafe = ::requestNoticeBodySafe,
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
                                onManageScheduledNotices = { activeTab = GroupDetailTab.NOTICES },
                                memberSearch = memberSearch, onMemberSearchChange = { memberSearch = it },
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
                                canBulkTriage = canBulkTriage,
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
                                eligibleVisibleCount = eligibleFilteredIds.size,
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
                                    parcelsState = parcelsState, accountingState = accountingState,
                                    totalContributedTier = totalContributedTier,
                                    canViewAccounting = canViewAccounting,
                                    accountingSubView = accountingSubView,
                                    onAccountingSubViewChange = { accountingSubView = it },
                                    accountingInterval = accountingInterval,
                                    onAccountingIntervalChange = { accountingInterval = it },
                                    landTeleportError = landTeleportError,
                                    onLandTeleportErrorChange = { landTeleportError = it },
                                    teleportFailedMsg = teleportFailedMsg,
                                    landOfflineMsg = landOfflineMsg,
                                    isConnected = isConnected, uiScope = uiScope, modals = modals,
                                    requestGroupParcelsSafe = ::requestGroupParcelsSafe,
                                    requestGroupAccountingSafe = ::requestGroupAccountingSafe,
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

                    if (showBulkMembersBar) {
                        val clearSelection = {
                            selectedMemberIds = emptySet()
                            skippedProtectedCount = 0
                            selectionMode = false
                        }
                        GroupMembersBulkActionBar(
                            selectedCount = selectedMemberIds.size,
                            canManageRoles = canManageMemberRoles,
                            canEject = canEject,
                            canBan = canBanAccess && banListState.capAvailable,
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
                                    onCompleted = clearSelection,
                                )
                            },
                            onBulkEject = {
                                modals.confirmBulkEject = BulkMemberActionRequest(
                                    group = current,
                                    memberIds = selectedMemberIds.toList(),
                                    skippedProtectedCount = skippedProtectedCount,
                                    onCompleted = clearSelection,
                                )
                            },
                            onBulkBan = {
                                modals.confirmBulkBan = BulkMemberActionRequest(
                                    group = current,
                                    memberIds = selectedMemberIds.toList(),
                                    skippedProtectedCount = skippedProtectedCount,
                                    onCompleted = clearSelection,
                                )
                            },
                        )
                    } else if (!foldBottomActionsIntoList) {
                        bottomActionsBar()
                    }
                }
            }
        }
    }

    if (showGroupPassSheet && current.id != Messages.NULL_UUID) {
        GroupPassSheet(
            groupId = current.id,
            groupName = current.name,
            onCopyPayload = { payload ->
                val copied = copyTextToClipboard(ctx, sharePassLabel, payload)
                if (copied) {
                    showMemberSnackbar(copiedLinkMsg)
                }
            },
            onDismiss = { showGroupPassSheet = false },
            onScanQrClick = {
                showGroupPassSheet = false
                launchGroupQrScanner()
            },
        )
    }
}
