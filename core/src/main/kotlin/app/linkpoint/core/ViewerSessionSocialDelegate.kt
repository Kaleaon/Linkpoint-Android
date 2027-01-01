package app.linkpoint.core

import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.commerce.CurrencyPurchaseResult
import app.linkpoint.core.commerce.CurrencyQuoteResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LureReplyEvent
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionSocialDelegate(
    private val runtime: ViewerSessionDelegateRuntime,
) : ViewerSessionSocialApi {
    private inline val session: ViewerSession
        get() = runtime.session

    override val chatOutboundOptions: ChatOutboundOptions get() = with(session) { chatOutboundOptionsBacking }
    override val powerProfile: StateFlow<BackgroundPowerProfile> get() = with(session) { _powerProfile }
    override val serverDmSyncEnabled: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _serverDmSyncEnabled.asStateFlow() } }
    override val serverDmHistory: StateFlow<Map<UUID, List<ServerDmMessage>>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _serverDmHistory.asStateFlow() } }
    override val serverDmHasMore: StateFlow<Map<UUID, Boolean>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _serverDmHasMore.asStateFlow() } }
    override val serverDmLoadingPeers: StateFlow<Set<UUID>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _serverDmLoadingPeers.asStateFlow() } }
    override val chat: StateFlow<List<ChatEntry>> get() = with(session) { _chat }
    override val chatUnreadState: StateFlow<ChatUnreadState> get() = with(session) { _chatUnreadState }
    override val unreadLocalChat: StateFlow<Int> get() = with(session) { _unreadLocalChat }
    override val unreadGroupCounts: StateFlow<Map<UUID, Int>> get() = with(session) { _unreadGroupCounts }
    override val unreadConferenceCounts: StateFlow<Map<UUID, Int>> get() = with(session) { _unreadConferenceCounts }
    override val unreadNoticeCount: StateFlow<Int> get() = with(session) { _unreadNoticeCount }
    override val unreadGroupNoticeCounts: StateFlow<Map<UUID, Int>> get() = with(session) { _unreadGroupNoticeCounts }
    override val friends: StateFlow<List<Friend>> get() = with(session) { _friends }
    override val outgoingFriendRequests: StateFlow<Set<UUID>> get() = with(session) { _outgoingFriendRequests }
    override val radarPresenceEvents: SharedFlow<RadarPresenceEvent> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _radarPresenceEvents.asSharedFlow() } }
    override fun setYoungAvatarAlertConfig(enabled: Boolean, maxDays: Int) = with(session) {
        setYoungAvatarAlertConfigImpl(enabled, maxDays)
    }
    override val lureReplyEvents: SharedFlow<LureReplyEvent> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _lureReplyEvents.asSharedFlow() } }
    override val recentPeople: StateFlow<List<RecentPerson>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _recentPeople.asStateFlow() } }
    override val balance: StateFlow<Int?> get() = with(session) { _balance }
    override val balanceReplySequence: StateFlow<Long> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _balanceReplySequence.asStateFlow() } }
    override val payPrices: StateFlow<Map<UUID, ObjectPayPrice>> get() = with(session) { _payPrices }
    override val paymentNotices: StateFlow<List<PaymentNotice>> get() = with(session) { _paymentNotices }
    override val knownNames: StateFlow<Map<UUID, String>> get() = with(session) { _knownNames }
    override val knownGroupNames: StateFlow<Map<UUID, String>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _knownGroupNames.asStateFlow() } }
    override val displayNameFormat: StateFlow<DisplayNameFormat> get() = with(session) { _displayNameFormat }
    override val accountMaturity: StateFlow<AccountMaturityState> get() = with(session) { _accountMaturity }
    override val userInfo: StateFlow<UserInfoState> get() = with(session) { _userInfo }
    override val canSetDisplayName: Boolean get() = with(session) { _capabilities.value.containsKey("SetDisplayName") }
    override val hasDisplayNamesCap: Boolean get() = with(session) { _capabilities.value.containsKey("GetDisplayNames") }
    override val groupOwnedObjects: StateFlow<Set<UUID>> get() = with(session) { _groupOwnedObjects }
    override val notices: SharedFlow<ViewerNotice> get() = with(session) { _notices }
    override val groups: StateFlow<List<GroupInfo>> get() = with(session) { _groups }
    override val groupChat: StateFlow<Map<UUID, List<GroupChatEntry>>> get() = with(session) { _groupChat }
    override val activeGroupSessions: StateFlow<Set<UUID>> get() = with(session) { _activeGroupSessions }
    override val groupSessionRosters: StateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>> get() = with(session) { _groupSessionRosters }
    override val conferenceSessions: StateFlow<Map<UUID, ConferenceSession>> get() = with(session) { _conferenceSessions }
    override val conferenceChat: StateFlow<Map<UUID, List<ConferenceChatEntry>>> get() = with(session) { _conferenceChat }
    override val groupNotices: StateFlow<List<GroupNotice>> get() = with(session) { _groupNotices }
    override val resolvedLures: StateFlow<List<ResolvedLure>> get() = with(session) { _resolvedLures }
    override val dialogs: StateFlow<List<ScriptDialog>> get() = with(session) { _dialogs }
    override val dialogHistory: StateFlow<List<ScriptDialogHistoryEntry>> get() = with(session) { _dialogHistory }
    override val scriptDialogRecording: StateFlow<ScriptDialogRecordingState> get() = with(session) { _scriptDialogRecording }
    override val scriptDialogMacroReplay: StateFlow<ScriptDialogMacroReplayState> get() = with(session) { _scriptDialogMacroReplay }
    override val meanCollisions: StateFlow<List<MeanCollisionEvent>> get() = with(session) { _meanCollisions }
    override val notifications: StateFlow<List<NotificationRecord>> get() = with(session) { _notifications }
    override val liveNotifications: SharedFlow<NotificationRecord> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _liveNotifications.asSharedFlow() } }
    override val unreadNotificationCount: StateFlow<Int> get() = with(session) { createUnreadNotificationCountFlow() }
    override val typingSettings: OutgoingTypingSettings get() = with(session) { typingSettingsBacking }
    override val muteList: StateFlow<List<MuteEntry>> get() = with(session) { _muteList }
    override val mutedIds: StateFlow<Set<UUID>> get() = with(session) { _mutedIds }
    override val presenceConfig: StateFlow<PresenceConfig> get() = with(session) { _presenceConfig }
    override val autoAwayActive: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _autoAwayActive.asStateFlow() } }
    override val vipFriendIds: StateFlow<Set<UUID>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _vipFriendIds.asStateFlow() } }
    override val lovenseStatus: StateFlow<LovenseStatusSnapshot> get() = with(session) { lovense.status }
    override val gridSearch: StateFlow<GridSearchState> get() = with(session) { _gridSearch }
    override val activeGroupId: StateFlow<UUID?> get() = with(session) { _activeGroupId }
    override val groupProfiles: StateFlow<Map<UUID, GroupProfile>> get() = with(session) { _groupProfiles }
    override val groupTitles: StateFlow<Map<UUID, List<GroupTitle>>> get() = with(session) { _groupTitles }
    override val groupRoles: StateFlow<Map<UUID, List<GroupRoleData>>> get() = with(session) { _groupRoles }
    override val groupMembers: StateFlow<Map<UUID, GroupMembersState>> get() = with(session) { _groupMembers }
    override val groupBanLists: StateFlow<Map<UUID, GroupBanListState>> get() = with(session) { groupAdmin.groupBanLists }
    override val groupRoleMembers: StateFlow<Map<UUID, Map<UUID, Set<UUID>>>> get() = with(session) { groupAdmin.groupRoleMembers }
    override val groupParcels: StateFlow<Map<UUID, GroupParcelsState>> get() = with(session) { groupLandAccounting.groupParcels }
    override val groupAccounting: StateFlow<Map<UUID, GroupAccountingState>> get() = with(session) { groupLandAccounting.groupAccounting }
    override val groupNoticeSummaries: StateFlow<Map<UUID, List<GroupNoticeSummary>>> get() = with(session) { _groupNoticeSummaries }
    override val groupNoticeDigestRefresh: StateFlow<GroupNoticeDigestRefreshState> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _groupNoticeDigestRefresh.asStateFlow() } }
    override val receivedGroupNotices: StateFlow<List<GroupNoticeMessage>> get() = with(session) { _receivedGroupNotices }
    override val hasProfileFeedSupport: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _hasProfileFeedSupport.asStateFlow() } }
    override val mapBlocks: StateFlow<Map<Pair<Int, Int>, MapBlockInfo>> get() = with(session) { _mapBlocks }
    override val mapBlocksFetchedAtMs: StateFlow<Long> get() = with(session) { _mapBlocksFetchedAtMs }
    override val mapBlocksLoading: StateFlow<Boolean> get() = with(session) { _mapBlocksLoading }
    override val trackedFriendLocation: StateFlow<TrackedFriendLocation?> get() = with(session) { _trackedFriendLocation }
    override val friendLocations: StateFlow<Map<UUID, TrackedFriendLocation>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _friendLocations.asStateFlow() } }
    override val readyGroupSessions: StateFlow<Set<UUID>> get() = with(session) { _readyGroupSessions }
    override val groupSessionStartSettledCount: StateFlow<Long> get() = with(session) { _groupSessionStartSettledCount }
    override val gridCapabilityProfile: StateFlow<GridCapabilityProfile> get() = with(session) { _gridCapabilityProfile }
    override val chatHistoryHydrationInvocationsFlow: StateFlow<Int> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _chatHistoryHydrationInvocations.asStateFlow() } }
    override val groupChatHistoryHydrationInvocationsFlow: StateFlow<Int> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _groupChatHistoryHydrationInvocations.asStateFlow() } }
    override val chatHistoryHydrationInvocations: Int get() = with(session) { _chatHistoryHydrationInvocations.value }
    override val groupChatHistoryHydrationInvocations: Int get() = with(session) { _groupChatHistoryHydrationInvocations.value }
    override fun updateChatOutboundOptions(options: ChatOutboundOptions) = with(session) { updateChatOutboundOptionsImpl(options) }
    override fun hydrateRecentPeople(entries: List<RecentPerson>) = with(session) { hydrateRecentPeopleImpl(entries) }
    override fun clearRecentPeople() = with(session) { clearRecentPeopleImpl() }
    override fun postErrorNotice(
        message: String,
        typedReason: SessionNoticeReason,
        expectedUserError: Boolean,
        reasonCode: String?,
    ) = with(session) { postErrorNoticeImpl(message, typedReason, expectedUserError, reasonCode) }
    override fun updateTypingSettings(settings: OutgoingTypingSettings) = with(session) { updateTypingSettingsImpl(settings) }
    override fun setVipFriendIds(ids: Set<UUID>) = with(session) { setVipFriendIdsImpl(ids) }
    override fun configureLovense(config: LovenseConfig) = with(session) { configureLovenseImpl(config) }
    override fun isGroupSessionReady(groupId: UUID): Boolean = with(session) { groupId in _readyGroupSessions.value }
    override fun setActiveGrid(grid: Grid) = with(session) { setActiveGridImpl(grid) }
    override fun setServerDmSyncEnabled(enabled: Boolean) = with(session) { setServerDmSyncEnabledImpl(enabled) }
    override fun ensureServerDmThreadLoaded(residentId: UUID) = with(session) { ensureServerDmThreadLoadedImpl(residentId) }
    override fun requestOlderServerDmPage(residentId: UUID) = with(session) { requestOlderServerDmPageImpl(residentId) }
    override fun sendFriendRequest(toId: UUID, message: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        sendFriendRequestImpl(toId, message)
    }
    override fun offerCallingCard(toId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        offerCallingCardImpl(toId)
    }
    override fun removeFriend(friendId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        removeFriendImpl(friendId)
    }
    override fun grantFriendRights(friendId: UUID, rightsMask: Int) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        grantFriendRightsImpl(friendId, rightsMask)
    }
    override fun findFriendOnMap(friendId: UUID) = with(session) { findFriendOnMapImpl(friendId) }
    override fun clearTrackedFriendLocation() = with(session) { clearTrackedFriendLocationImpl() }
    override fun requestFriendLocations(candidateIds: Collection<UUID>): Int = with(session) { requestFriendLocationsImpl(candidateIds) }
    override fun setDisplayNameFormat(format: DisplayNameFormat) = with(session) { setDisplayNameFormatImpl(format) }
    override suspend fun setDisplayName(newDisplayName: String): SetDisplayNameResult = with(session) { setDisplayNameImpl(newDisplayName) }
    override fun isLocalGroupModerator(groupId: UUID): Boolean = with(session) { isLocalGroupModeratorImpl(groupId) }
    override suspend fun setGroupParticipantMute(
        groupId: UUID,
        targetAgentId: UUID,
        muteText: Boolean,
        muteVoice: Boolean,
    ): GroupModerationResult = with(session) { setGroupParticipantMuteImpl(groupId, targetAgentId, muteText, muteVoice) }
    override fun sendChat(text: String, chatType: Int, channel: Int) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.LOCAL_CHAT)) return@with
        sendChatImpl(text, chatType, channel)
    }
    override fun setLocalChatTyping(typing: Boolean) = with(session) {
        if (typing && _guestHandoffActive.value) return@with
        setLocalChatTypingImpl(typing)
    }
    override fun searchDirectory(
        tab: GridSearchTab,
        query: String,
        includeGeneral: Boolean,
        includeModerate: Boolean,
        includeAdult: Boolean,
        placeCategory: Int,
        classifiedCategory: Long,
        regionFilter: String,
        queryStart: Int,
    ) = with(session) {
        directorySearchHandler.searchDirectory(
            tab = tab,
            query = query,
            includeGeneral = includeGeneral,
            includeModerate = includeModerate,
            includeAdult = includeAdult,
            placeCategory = placeCategory,
            classifiedCategory = classifiedCategory,
            regionFilter = regionFilter,
            queryStart = queryStart,
        )
    }
    override fun searchDirectory(
        tab: GridSearchTab,
        query: String,
        filter: GridSearchFilter,
        queryStart: Int,
        regionFilter: String,
    ) = with(session) {
        directorySearchHandler.searchDirectory(
            tab = tab,
            query = query,
            filter = filter,
            queryStart = queryStart,
            regionFilter = regionFilter,
        )
    }
    override fun searchPeople(query: String) = with(session) { searchPeopleImpl(query) }
    override fun clearGridSearch() = with(session) { directorySearchHandler.clearGridSearch() }
    override suspend fun requestObjectPayPrice(
        objectId: UUID,
        knownOwnerId: UUID?,
        timeoutMs: Long,
    ): ObjectPayPrice? = with(session) { requestObjectPayPriceImpl(objectId, knownOwnerId, timeoutMs) }
    override fun submitConfirmedPayment(
        targetId: UUID,
        targetName: String,
        amount: Int,
        isResident: Boolean,
        ownerName: String?,
        description: String,
        usingCustomInput: Boolean,
    ): PaymentSubmissionResult = with(session) { submitConfirmedPaymentImpl(targetId, targetName, amount, isResident, ownerName, description, usingCustomInput) }
    override fun payObject(targetId: UUID, amount: Int, isResident: Boolean, description: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.PAYMENT)) return@with
        payObjectImpl(targetId, amount, isResident, description)
    }
    override fun updateAgentLanguage(language: String, isPublic: Boolean) = with(session) { updateAgentLanguageImpl(language, isPublic) }
    override suspend fun updateAccountMaturity(target: MaturityRating): Result<MaturityRating> = with(session) { updateAccountMaturityImpl(target) }
    override fun requestUserInfo() = with(session) { requestUserInfoImpl() }
    override suspend fun updateUserInfo(
        imViaEmail: Boolean?,
        onlyFriendsOnline: Boolean?,
        timeoutMs: Long,
    ): Result<UserInfoState> = with(session) {
        updateUserInfoImpl(
            imViaEmail = imViaEmail,
            onlyFriendsOnline = onlyFriendsOnline,
            timeoutMs = timeoutMs,
        )
    }
    override fun activateGroup(groupId: UUID?): Boolean = with(session) { activateGroupImpl(groupId) }
    override fun requestGroupProfile(groupId: UUID) = with(session) { requestGroupProfileImpl(groupId) }
    override suspend fun requestGroupProfileAsync(groupId: UUID): GroupProfile? = with(session) { requestGroupProfileAsyncImpl(groupId) }
    override suspend fun joinGroup(groupId: UUID): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with false
        joinGroupImpl(groupId)
    }
    override fun requestGroupNotices(groupId: UUID) = with(session) { requestGroupNoticesImpl(groupId) }
    override fun refreshGroupNoticeDigest(throttleMs: Long): Boolean = with(session) { refreshGroupNoticeDigestImpl(throttleMs) }
    override fun cancelGroupNoticeDigestRefresh() = with(session) { cancelGroupNoticeDigestRefreshImpl() }
    override fun requestGroupNoticeBody(noticeId: UUID) = with(session) { requestGroupNoticeBodyImpl(noticeId) }
    override fun leaveGroup(groupId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        leaveGroupImpl(groupId)
    }
    override fun setGroupAcceptNotices(groupId: UUID, acceptNotices: Boolean, listInProfile: Boolean) = with(session) { setGroupAcceptNoticesImpl(groupId, acceptNotices, listInProfile) }
    override fun requestGroupTitles(groupId: UUID) = with(session) { requestGroupTitlesImpl(groupId) }
    override fun updateGroupTitle(groupId: UUID, roleId: UUID) = with(session) { updateGroupTitleImpl(groupId, roleId) }
    override fun sendGroupNotice(
        groupId: UUID,
        subject: String,
        body: String,
        attachment: InventoryItem?,
    ) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        sendGroupNoticeImpl(groupId, subject, body, attachment)
    }
    override fun requestGroupMembers(groupId: UUID) = with(session) { requestGroupMembersImpl(groupId) }
    override fun requestGroupRoles(groupId: UUID) = with(session) { requestGroupRolesImpl(groupId) }
    override fun inviteGroupMember(groupId: UUID, inviteeId: UUID, roleId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        inviteGroupMemberImpl(groupId, inviteeId, roleId)
    }
    override suspend fun ejectGroupMember(groupId: UUID, ejecteeId: UUID): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with false
        ejectGroupMemberImpl(groupId, ejecteeId)
    }
    override suspend fun ejectGroupMembers(
        groupId: UUID,
        ejecteeIds: List<UUID>,
        protectedOwnerIds: Set<UUID>,
    ): BatchEjectResult = with(session) { ejectGroupMembersImpl(groupId, ejecteeIds, protectedOwnerIds) }
    override fun hasGroupBanListCap(): Boolean = with(session) { groupAdmin.hasGroupBanListCap() }
    override suspend fun fetchGroupBanList(groupId: UUID): GroupBanListState = with(session) { groupAdmin.fetchGroupBanList(groupId) }
    override suspend fun banGroupMembers(
        groupId: UUID,
        agentIds: List<UUID>,
        protectedOwnerIds: Set<UUID>,
    ): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with false
        banGroupMembersImpl(groupId, agentIds, protectedOwnerIds)
    }
    override suspend fun unbanGroupMembers(groupId: UUID, agentIds: List<UUID>): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with false
        groupAdmin.unbanGroupMembers(groupId, agentIds)
    }
    override fun requestGroupRoleMembers(groupId: UUID) = with(session) { groupAdmin.requestGroupRoleMembers(groupId) }
    override fun createGroupRole(
        groupId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
    ): UUID = with(session) { createGroupRoleImpl(groupId, name, title, description, powers) }
    override fun updateGroupRole(
        groupId: UUID,
        roleId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
        updateType: GroupRoleUpdateType,
    ) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        updateGroupRoleImpl(groupId, roleId, name, title, description, powers, updateType)
    }
    override fun deleteGroupRole(
        groupId: UUID,
        roleId: UUID,
        ownerRoleId: UUID,
    ): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with false
        deleteGroupRoleImpl(groupId, roleId, ownerRoleId)
    }
    override fun updateGroupInfo(update: GroupInfoUpdate) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        groupAdmin.updateGroupInfo(update)
    }
    override suspend fun createGroup(
        name: String,
        charter: String,
        showInList: Boolean,
        insigniaId: UUID,
        membershipFee: Int,
        openEnrollment: Boolean,
        allowPublish: Boolean,
        maturePublish: Boolean,
    ): CreateGroupResult = with(session) { createGroupImpl(name, charter, showInList, insigniaId, membershipFee, openEnrollment, allowPublish, maturePublish) }
    override fun requestGroupParcels(groupId: UUID): UUID = with(session) { groupLandAccounting.requestGroupParcels(groupId) }
    override fun recordGroupParcelsError(
        groupId: UUID,
        message: String,
    ) = with(session) { recordGroupParcelsErrorImpl(groupId, message) }
    override fun setGroupContribution(
        groupId: UUID,
        contribution: Int,
    ): GroupContributionResult = with(session) { setGroupContributionImpl(groupId, contribution) }
    override fun recordGroupAccountingError(
        groupId: UUID,
        subView: GroupAccountingSubView,
        message: String,
        intervalDays: Int,
        currentInterval: Int?,
    ) = with(session) { recordGroupAccountingErrorImpl(groupId, subView, message, intervalDays, currentInterval) }
    override fun requestGroupAccountSummary(
        groupId: UUID,
        intervalDays: Int,
        currentInterval: Int,
    ): UUID? = with(session) { requestGroupAccountSummaryImpl(groupId, intervalDays, currentInterval) }
    override fun requestGroupAccountDetails(
        groupId: UUID,
        intervalDays: Int,
        currentInterval: Int,
    ): UUID? = with(session) { requestGroupAccountDetailsImpl(groupId, intervalDays, currentInterval) }
    override fun requestGroupAccountTransactions(
        groupId: UUID,
        intervalDays: Int,
        currentInterval: Int,
    ): UUID? = with(session) { requestGroupAccountTransactionsImpl(groupId, intervalDays, currentInterval) }
    override fun setPresence(status: PresenceStatus) = with(session) { setPresenceImpl(status) }
    override fun setPresenceFromOsDnd(status: PresenceStatus) = with(session) { setPresenceFromOsDndImpl(status) }
    override fun updatePresenceConfig(config: PresenceConfig) = with(session) { updatePresenceConfigImpl(config) }
    override fun markNotificationRead(id: String) = with(session) { markNotificationReadImpl(id) }
    override fun markAllNotificationsRead() = with(session) { markAllNotificationsReadImpl() }
    override fun dismissNotification(id: String) = with(session) { dismissNotificationImpl(id) }
    override fun clearReadNotifications() = with(session) { clearReadNotificationsImpl() }
    override fun restoreClearedNotifications(removed: List<NotificationRecord>) = with(session) { restoreClearedNotificationsImpl(removed) }
    override fun scriptDialogRefId(dialog: ScriptDialog): String = with(session) { "dlg:${dialog.objectId}:${dialog.channel}:${dialog.receivedAt}" }
    override fun isMuted(id: UUID?, name: String, propertyFlag: Long): Boolean = with(session) { isMutedImpl(id, name, propertyFlag) }
    override fun muteEntity(
        id: UUID,
        name: String,
        isObject: Boolean,
        flags: Long,
        muteType: MuteType?,
    ) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        muteEntityImpl(id, name, isObject, flags, muteType)
    }
    override fun muteByName(name: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        muteByNameImpl(name)
    }
    override fun unmuteEntity(id: UUID, name: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        unmuteEntityImpl(id, name)
    }
    override fun unmuteEntry(entry: MuteEntry) = with(session) { unmuteEntity(entry.id, entry.name) }
    override fun hasProfileFeedSupport(): Boolean = with(session) { _state.value == ConnectionState.CONNECTED && webProfileCredentials != null }
    override fun deedObjectToGroup(localId: Long, groupId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        deedObjectToGroupImpl(localId, groupId)
    }
    override fun updateOwnProfile(
        about: String,
        profileUrl: String,
        imageId: UUID?,
        flAbout: String,
        flImageId: UUID?,
        allowPublish: Boolean,
        maturePublish: Boolean,
    ) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.SOCIAL_MUTATION)) return@with
        updateOwnProfileImpl(about, profileUrl, imageId, flAbout, flImageId, allowPublish, maturePublish)
    }
    override suspend fun requestAvatarPicks(avatarId: UUID): List<AvatarPickSummary> = with(session) { requestAvatarPicksImpl(avatarId) }
    override suspend fun requestPickDetail(avatarId: UUID, pickId: UUID): AvatarPickDetail? = with(session) { requestPickDetailImpl(avatarId, pickId) }
    override fun savePick(
        name: String,
        description: String,
        pickId: UUID,
        posGlobal: Triple<Double, Double, Double>?,
        parcelId: UUID?,
        snapshotId: UUID?,
    ): UUID = with(session) { savePickImpl(name, description, pickId, posGlobal, parcelId, snapshotId) }
    override fun deletePick(pickId: UUID) = with(session) { deletePickImpl(pickId) }
    override suspend fun requestAvatarClassifieds(avatarId: UUID): List<AvatarClassifiedSummary> = with(session) { requestAvatarClassifiedsImpl(avatarId) }
    override suspend fun requestClassifiedDetail(classifiedId: UUID): AvatarClassifiedDetail? = with(session) { requestClassifiedDetailImpl(classifiedId) }
    override fun requestMapBlocks(minX: Int, maxX: Int, minY: Int, maxY: Int) = with(session) { requestMapBlocksImpl(minX, maxX, minY, maxY) }
    override fun requestMapBlocksForViewport(
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        centerX: Float,
        centerY: Float,
        forceRefresh: Boolean,
    ): Int = with(session) { requestMapBlocksForViewportImpl(minX, maxX, minY, maxY, centerX, centerY, forceRefresh) }
    override suspend fun searchRegionsByName(query: String, timeoutMs: Long): List<MapBlockInfo> = with(session) { searchRegionsByNameImpl(query, timeoutMs) }
    override suspend fun queryTrackedRegionByNameIfIdle(regionName: String, timeoutMs: Long): RegionTrackerLookupResult = with(session) { queryTrackedRegionByNameIfIdleImpl(regionName, timeoutMs) }
    override fun saveClassified(
        name: String,
        description: String,
        classifiedId: UUID,
        priceForListing: Int,
        category: Long,
        classifiedFlags: Int,
        posGlobal: Triple<Double, Double, Double>?,
        parcelId: UUID?,
        snapshotId: UUID?,
    ): UUID = with(session) { saveClassifiedImpl(name, description, classifiedId, priceForListing, category, classifiedFlags, posGlobal, parcelId, snapshotId) }
    override fun deleteClassified(classifiedId: UUID) = with(session) { deleteClassifiedImpl(classifiedId) }
    override fun deedCurrentParcelToGroup(groupId: UUID) = with(session) { deedCurrentParcelToGroupImpl(groupId) }
    override fun sendInstantMessage(toId: UUID, text: String, peerName: String?) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INSTANT_MESSAGE)) return@with
        sendInstantMessageImpl(toId, text, peerName)
    }
    override fun setImTyping(toId: UUID, typing: Boolean) = with(session) {
        if (typing && _guestHandoffActive.value) return@with
        setImTypingImpl(toId, typing)
    }
    override fun markLocalChatRead() = with(session) { markLocalChatReadImpl() }
    override fun markGroupChatRead(groupId: UUID) = with(session) { markGroupChatReadImpl(groupId) }
    override fun markAllGroupChatsRead() = with(session) { markAllGroupChatsReadImpl() }
    override fun markConferenceRead(conferenceSessionId: UUID) = with(session) { markConferenceReadImpl(conferenceSessionId) }
    override fun markGroupNoticesRead(groupId: UUID?) = with(session) { markGroupNoticesReadImpl(groupId) }
    override fun refreshChatUnreadState() = with(session) { refreshChatUnreadStateImpl() }
    override fun startGroupSession(groupId: UUID) = with(session) { startGroupSessionImpl(groupId) }
    override fun sendGroupChat(groupId: UUID, text: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.GROUP_CHAT)) return@with
        sendGroupChatImpl(groupId, text)
    }
    override fun leaveGroupSession(groupId: UUID) = with(session) { leaveGroupSessionImpl(groupId) }
    override fun startConferenceSession(
        participantIds: Collection<UUID>,
        title: String?,
        initialMessage: String,
    ): UUID? = with(session) { startConferenceSessionImpl(participantIds, title, initialMessage) }
    override fun sendConferenceChat(conferenceSessionId: UUID, text: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.CONFERENCE_CHAT)) return@with
        sendConferenceChatImpl(conferenceSessionId, text)
    }
    override fun acceptConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) = with(session) { acceptConferenceInvitationImpl(invitation) }
    override fun declineConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) = with(session) { declineConferenceInvitationImpl(invitation) }
    override fun leaveConferenceSession(conferenceSessionId: UUID) = with(session) { leaveConferenceSessionImpl(conferenceSessionId) }
    override suspend fun inviteToConferenceSession(
        conferenceSessionId: UUID,
        participantIds: Collection<UUID>,
    ): ChatSessionRequestResult = with(session) { inviteToConferenceSessionImpl(conferenceSessionId, participantIds) }
    override suspend fun requestProfile(avatarId: UUID): AvatarProfile? = with(session) { requestProfileImpl(avatarId) }
    override fun answerDialog(dialog: ScriptDialog, buttonIndex: Int): Boolean = with(session) { answerDialogImpl(dialog, buttonIndex) }
    override fun answerDialogText(dialog: ScriptDialog, text: String): Boolean = with(session) { answerDialogTextImpl(dialog, text) }
    override fun dismissDialog(dialog: ScriptDialog) = with(session) { dismissDialogImpl(dialog) }
    override fun reopenDialogFromHistory(entry: ScriptDialogHistoryEntry): Boolean = with(session) { reopenDialogFromHistoryInternal(entry) }
    override fun answerHistoryDialog(entry: ScriptDialogHistoryEntry, buttonIndex: Int): Boolean = with(session) { answerDialogImpl(entry.toScriptDialog(reopenedFromHistory = true), buttonIndex, recordInMacro = false) }
    override fun answerHistoryDialogText(entry: ScriptDialogHistoryEntry, text: String): Boolean = with(session) { answerDialogTextImpl(entry.toScriptDialog(reopenedFromHistory = true), text, recordInMacro = false) }
    override fun startScriptDialogMacroRecording(dialog: ScriptDialog) = with(session) { startScriptDialogMacroRecordingInternal(dialog) }
    override fun cancelScriptDialogMacroRecording() = with(session) { cancelScriptDialogMacroRecordingInternal() }
    override fun finishScriptDialogMacroRecording(name: String): ScriptDialogMacroEngine.RecordedMacroDraft? = with(session) { finishScriptDialogMacroRecordingInternal(name) }
    override fun startScriptDialogMacroReplay(
        macroName: String,
        steps: List<ScriptDialogMacroStep>,
        activeDialog: ScriptDialog,
    ) = with(session) { startScriptDialogMacroReplayInternal(macroName, steps, activeDialog) }
    override fun cancelScriptDialogMacroReplay() = with(session) { cancelScriptDialogMacroReplayInternal() }
    override fun clearScriptDialogMacroReplayStatus() = with(session) { clearScriptDialogMacroReplayStatusInternal() }
    override fun knownName(id: UUID): String? = with(session) { names[id] }
    override fun knownGroupName(id: UUID): String? = with(session) {
        resolveGroupNameOrNull(id)
            ?: _groupProfiles.value[id]?.name?.takeIf { it.isNotBlank() && it != "—" }
    }
    override fun requestGroupNames(ids: Collection<UUID>) = with(session) { requestGroupNamesImpl(ids) }
    override fun requestGroupNamesForUi(ids: Collection<UUID>) = with(session) { requestGroupNamesForUiImpl(ids) }
    override fun flushPendingGroupRosters() = with(session) { flushPendingGroupRostersImpl() }
    override fun refreshBalance() = with(session) { refreshBalanceImpl() }
    override suspend fun getCurrencyQuote(
        helperUri: String,
        currencyBuy: Int,
        allowCleartext: Boolean,
    ): CurrencyQuoteResult = with(session) {
        getCurrencyQuoteImpl(
            helperUri = helperUri,
            currencyBuy = currencyBuy,
            allowCleartext = allowCleartext,
        )
    }
    override suspend fun buyCurrency(
        helperUri: String,
        currencyBuy: Int,
        estimatedCostCents: Int,
        allowCleartext: Boolean,
    ): CurrencyPurchaseResult = with(session) {
        buyCurrencyImpl(
            helperUri = helperUri,
            currencyBuy = currencyBuy,
            estimatedCostCents = estimatedCostCents,
            allowCleartext = allowCleartext,
        )
    }
    override fun hasAbuseReportScreenshotCapability(): Boolean = with(session) {
        _state.value == ConnectionState.CONNECTED &&
            !_capabilities.value["SendUserReportWithScreenshot"].isNullOrBlank()
    }
    override suspend fun submitAbuseReport(request: AbuseReportRequest): AbuseReportResult = with(session) { submitAbuseReportImpl(request) }
    override fun hydrateChatHistory(entries: List<ChatEntry>) = with(session) { hydrateChatHistoryImpl(entries) }
    override fun hydrateGroupChatHistory(byGroup: Map<UUID, List<GroupChatEntry>>) = with(session) { hydrateGroupChatHistoryImpl(byGroup) }
    override fun clearHistoricalChat() = with(session) { clearHistoricalChatImpl() }
    override fun clearRetainedChat() = with(session) { clearRetainedChatImpl() }
}
