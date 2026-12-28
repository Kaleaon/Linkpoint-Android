package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.scene.WaterPrimSettings
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseEngine
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.LslClientBridgeController
import app.linkpoint.core.tools.LureReplyEvent
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaAuditEntry
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.core.tools.SlurlDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import app.linkpoint.core.parcel.ParcelOverlayGrid as ParcelOverlayRenderGrid

interface ViewerSessionSocialApi {
    /** Current Firestorm-compatible outbound chat pipeline toggles (MU* poses, OOC auto-close, 1,023-byte splitting). */
    val chatOutboundOptions: ChatOutboundOptions

    /** Reactive power profile derived from [agentPaused] for coordinating background throttling and loops. */
    val powerProfile: StateFlow<BackgroundPowerProfile>
    val serverDmSyncEnabled: StateFlow<Boolean>

    // Lock ordering invariant: always acquire `serverDmCacheLock` before `serverDmJobLock`
    // (never acquire `serverDmCacheLock` while holding `serverDmJobLock`).
    val serverDmHistory: StateFlow<Map<UUID, List<ServerDmMessage>>>
    val serverDmHasMore: StateFlow<Map<UUID, Boolean>>
    val serverDmLoadingPeers: StateFlow<Set<UUID>>
    val chat: StateFlow<List<ChatEntry>>

    /** Session-scoped unread chat counts derived from per-channel message ID read cursors. */
    val chatUnreadState: StateFlow<ChatUnreadState>

    /** Unread incoming local chat / object IM / system lines since the resident last viewed Local chat. */
    val unreadLocalChat: StateFlow<Int>

    /** Per-group unread incoming group chat counts keyed by group UUID. */
    val unreadGroupCounts: StateFlow<Map<UUID, Int>>

    /** Per-conference unread incoming chat counts keyed by conference session UUID. */
    val unreadConferenceCounts: StateFlow<Map<UUID, Int>>

    /** Total unread incoming group notices across all groups. */
    val unreadNoticeCount: StateFlow<Int>

    /** Per-group unread incoming group notice counts keyed by group UUID. */
    val unreadGroupNoticeCounts: StateFlow<Map<UUID, Int>>
    val friends: StateFlow<List<Friend>>
    val outgoingFriendRequests: StateFlow<Set<UUID>>

    /** Live enter/leave transitions for nearby avatars across chat range, draw distance, and region. */
    val radarPresenceEvents: SharedFlow<RadarPresenceEvent>

    /** Incoming `ACCEPT_LURE` and `DENY_LURE` responses to outgoing teleport offers. */
    val lureReplyEvents: SharedFlow<LureReplyEvent>

    /** Bounded, newest-first list of residents recently encountered via chat, IM, or radar presence. */
    val recentPeople: StateFlow<List<RecentPerson>>
    val balance: StateFlow<Int?>

    /** Monotonically incremented each time a successful `MoneyBalanceReply` arrives, even if [balance] is unchanged. */
    val balanceReplySequence: StateFlow<Long>

    /** Configured `PayPriceReply` states received from the simulator, keyed by object UUID. */
    val payPrices: StateFlow<Map<UUID, ObjectPayPrice>>

    /** Session-scoped history of confirmed outgoing L$ payments and simulator `MoneyBalanceReply` notices, newest first. */
    val paymentNotices: StateFlow<List<PaymentNotice>>

    /** Reactive snapshot of learned resident and object names (`GetDisplayNames` / `UUIDNameReply` / `ObjectPropertiesFamily`). */
    val knownNames: StateFlow<Map<UUID, String>>

    /** Reactive snapshot of learned group names (`UUIDGroupNameReply` / `GroupProfileReply` / `AgentGroupDataUpdate`). */
    val knownGroupNames: StateFlow<Map<UUID, String>>

    /** Active resident name formatting preference reflected in [knownNames]. */
    val displayNameFormat: StateFlow<DisplayNameFormat>

    /** Server-synced account maturity state initialized from login and updated via capabilities. */
    val accountMaturity: StateFlow<AccountMaturityState>

    /** True when the current region advertises the `SetDisplayName` capability. */
    val canSetDisplayName: Boolean

    /** True when the current region advertises the `GetDisplayNames` capability. */
    val hasDisplayNamesCap: Boolean
    val groupOwnedObjects: StateFlow<Set<UUID>>
    val notices: SharedFlow<ViewerNotice>
    val groups: StateFlow<List<GroupInfo>>

    /** Per-group chat session history keyed by group UUID, isolated from 1-to-1 resident IMs in [chat]. */
    val groupChat: StateFlow<Map<UUID, List<GroupChatEntry>>>

    /** Lazily started group chat sessions currently active (bounded by [MAX_ACTIVE_GROUP_SESSIONS]). */
    val activeGroupSessions: StateFlow<Set<UUID>>

    /** Live group chat session participants keyed by group UUID, populated from `ChatterBoxSessionAgentListUpdates`. */
    val groupSessionRosters: StateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>

    /** Active ad-hoc conference sessions keyed by conference session UUID, isolated from formal [groups]. */
    val conferenceSessions: StateFlow<Map<UUID, ConferenceSession>>

    /** Per-conference chat history keyed by conference session UUID. */
    val conferenceChat: StateFlow<Map<UUID, List<ConferenceChatEntry>>>

    /** Received group notices (`IM_GROUP_NOTICE`, dialog = 32), newest first. */
    val groupNotices: StateFlow<List<GroupNotice>>

    /** Bounded session-scoped history of accepted and declined teleport lures for IM transcripts. */
    val resolvedLures: StateFlow<List<ResolvedLure>>

    /** Script dialogs (llDialog / llTextBox) waiting for an answer, oldest first; the UI shows the first. Unanswered ones past the cap drop off the front, as in React-Linkpoint's queue. */
    val dialogs: StateFlow<List<ScriptDialog>>

    /** Bounded per-session history of answered, replied, dismissed, and superseded script dialogs, newest first. */
    val dialogHistory: StateFlow<List<ScriptDialogHistoryEntry>>

    /** Live state of the script dialog macro recorder. */
    val scriptDialogRecording: StateFlow<ScriptDialogRecordingState>

    /** Live state of the sequential script dialog macro replay controller. */
    val scriptDialogMacroReplay: StateFlow<ScriptDialogMacroReplayState>

    /** Recent simulator `MeanCollisionAlert` (Low 136) bump/push/object collision events, bounded by [MAX_MEAN_COLLISIONS]. */
    val meanCollisions: StateFlow<List<MeanCollisionEvent>>

    /** Unified persistent Notification Center feed (alerts, links, offers, dialogs, script permissions), newest first. */
    val notifications: StateFlow<List<NotificationRecord>>

    /** Live event stream of newly arrived simulator alerts and scripted web links (never replayed from stored history). */
    val liveNotifications: SharedFlow<NotificationRecord>

    /** Count of unread notifications in [notifications], always atomically consistent with [notifications]. */
    val unreadNotificationCount: StateFlow<Int>

    /** Current outgoing typing animation and indicator preferences (all enabled by default). */
    val typingSettings: OutgoingTypingSettings

    /** Full grid-synchronised mute / block list entries (residents, objects, groups, legacy by-name). */
    val muteList: StateFlow<List<MuteEntry>>

    /** Blocked / muted resident and object UUIDs. */
    val mutedIds: StateFlow<Set<UUID>>

    /** Resident presence state (`ONLINE` / `AWAY` / `BUSY`) and customizable auto-response settings. */
    val presenceConfig: StateFlow<PresenceConfig>

    /** True when the current [PresenceStatus.AWAY] state was entered automatically due to inactivity. */
    val autoAwayActive: StateFlow<Boolean>

    /** Starred/VIP friend UUIDs allowed to break through Do Not Disturb alerts and optionally skip Busy auto-replies. */
    val vipFriendIds: StateFlow<Set<UUID>>

    /** Reactive Lovense bridge status for Settings/HUD. */
    val lovenseStatus: StateFlow<LovenseStatusSnapshot>

    /** Live Second Life / OpenSim Grid Directory search state and results. */
    val gridSearch: StateFlow<GridSearchState>
    val activeGroupId: StateFlow<UUID?>
    val groupProfiles: StateFlow<Map<UUID, GroupProfile>>

    /** Per-group role titles available to the resident (`GroupTitlesReply`, Low 376). */
    val groupTitles: StateFlow<Map<UUID, List<GroupTitle>>>

    /** Per-group role definitions (`GroupRoleDataReply`, Low 372). */
    val groupRoles: StateFlow<Map<UUID, List<GroupRoleData>>>

    /** Per-group incrementally assembled member roster (`GroupMembersReply`, Low 367). */
    val groupMembers: StateFlow<Map<UUID, GroupMembersState>>

    /** Per-group ban list state fetched from the `GroupBanList` capability. */
    val groupBanLists: StateFlow<Map<UUID, GroupBanListState>>

    /** Per-group role assignments keyed as `groupId -> (memberId -> setOf(roleId))`. */
    val groupRoleMembers: StateFlow<Map<UUID, Map<UUID, Set<UUID>>>>

    /** Per-group owned parcel list and total land-in-use state (`PlacesReply`, Low 30). */
    val groupParcels: StateFlow<Map<UUID, GroupParcelsState>>

    /** Per-group L$ accounting state (planning summary, details, and sales transactions). */
    val groupAccounting: StateFlow<Map<UUID, GroupAccountingState>>

    /** Per-group archived notice summaries returned by `GroupNoticesListReply` (Low 59). */
    val groupNoticeSummaries: StateFlow<Map<UUID, List<GroupNoticeSummary>>>

    /** Progress and completion timestamp for cross-group notice digest refresh. */
    val groupNoticeDigestRefresh: StateFlow<GroupNoticeDigestRefreshState>
    val receivedGroupNotices: StateFlow<List<GroupNoticeMessage>>

    /** True when the active session holds valid HTTPS OpenID web profile credentials for Profile Feed uploads. */
    val hasProfileFeedSupport: StateFlow<Boolean>

    /** World map simulator metadata keyed by `(gridX, gridY)` from `MapBlockReply` and current region handshakes. */
    val mapBlocks: StateFlow<Map<Pair<Int, Int>, MapBlockInfo>>

    /**
     * Wall-clock time the held [mapBlocks] were last refreshed by a
     * `MapBlockReply`, or 0 when nothing has been fetched this
     * session. Destination health verdicts must decay to unknown
     * once this is stale; never fabricate freshness.
     */
    val mapBlocksFetchedAtMs: StateFlow<Long>

    /** True while a chunked `MapBlockRequest` batch is awaiting simulator replies. */
    val mapBlocksLoading: StateFlow<Boolean>

    /** Live friend map tracking state from `FindAgent` (Low 256), or null when no friend is tracked. */
    val trackedFriendLocation: StateFlow<TrackedFriendLocation?>

    /** Bounded per-friend live location cache populated by `FindAgent` (Low 256) replies. */
    val friendLocations: StateFlow<Map<UUID, TrackedFriendLocation>>

    /**
     * Group session IDs whose startup has completed on the current connection/region (via
     * `ChatSessionRequest` success, `ChatterBoxSessionStartReply` / `ChatterBoxSessionEventReply`,
     * or UDP `SESSION_GROUP_START` fallback). Cleared on disconnect, logout, and region teardown.
     */
    val readyGroupSessions: StateFlow<Set<UUID>>

    /**
     * Monotonic count of group-session start attempts whose completion has been fully
     * processed: `ChatSessionRequest` success, failure with UDP fallback, stale-epoch /
     * disconnected discard, or synchronous UDP `SESSION_GROUP_START` fallback. Lets an
     * observer barrier on "the in-flight start attempt finished being handled" before
     * asserting on [readyGroupSessions], instead of racing the completion coroutine.
     */
    val groupSessionStartSettledCount: StateFlow<Long>

    /** Per-grid capability URLs, SimulatorFeatures, server limits, and platform-separated feature flags. */
    val gridCapabilityProfile: StateFlow<GridCapabilityProfile>

    /** Observable count of [hydrateChatHistory] invocations on this session instance. */
    val chatHistoryHydrationInvocationsFlow: StateFlow<Int>

    /** Observable count of [hydrateGroupChatHistory] invocations on this session instance. */
    val groupChatHistoryHydrationInvocationsFlow: StateFlow<Int>

    /** Number of [hydrateChatHistory] invocations observed on this session instance. */
    val chatHistoryHydrationInvocations: Int

    /** Number of [hydrateGroupChatHistory] invocations observed on this session instance. */
    val groupChatHistoryHydrationInvocations: Int

    /** Updates the live outbound chat pipeline toggles used by [sendChat], [sendInstantMessage], [sendGroupChat], and [sendConferenceChat]. */
    fun updateChatOutboundOptions(options: ChatOutboundOptions)
    fun hydrateRecentPeople(entries: List<RecentPerson>)

    /** Clears all tracked recent residents from in-memory session state. */
    fun clearRecentPeople()
    fun postErrorNotice(
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
        expectedUserError: Boolean = true,
        reasonCode: String? = null,
    )
    fun updateTypingSettings(settings: OutgoingTypingSettings)

    /** Updates the active set of starred/VIP friend UUIDs for presence auto-reply exemptions. */
    fun setVipFriendIds(ids: Set<UUID>)
    fun configureLovense(config: LovenseConfig)

    /** Returns `true` if [groupId] has completed session startup on the current circuit. */
    fun isGroupSessionReady(groupId: UUID): Boolean
    fun setActiveGrid(grid: Grid)
    fun setServerDmSyncEnabled(enabled: Boolean)
    fun ensureServerDmThreadLoaded(residentId: UUID)
    fun requestOlderServerDmPage(residentId: UUID)
    fun sendFriendRequest(toId: UUID, message: String = "Would you like to be my friend?")
    fun removeFriend(friendId: UUID)
    fun grantFriendRights(friendId: UUID, rightsMask: Int)
    fun findFriendOnMap(friendId: UUID)

    /** Clear any active friend beacon / tracking state on the world map. */
    fun clearTrackedFriendLocation()
    fun requestFriendLocations(candidateIds: Collection<UUID>): Int
    fun setDisplayNameFormat(format: DisplayNameFormat)
    suspend fun setDisplayName(newDisplayName: String): SetDisplayNameResult
    fun isLocalGroupModerator(groupId: UUID): Boolean
    suspend fun setGroupParticipantMute(
        groupId: UUID,
        targetAgentId: UUID,
        muteText: Boolean,
        muteVoice: Boolean,
    ): GroupModerationResult
    fun sendChat(text: String, chatType: Int = 1, channel: Int = 0)
    fun setLocalChatTyping(typing: Boolean)
    fun searchDirectory(
        tab: GridSearchTab,
        query: String,
        includeGeneral: Boolean = true,
        includeModerate: Boolean = true,
        includeAdult: Boolean = false,
        placeCategory: Int = GridSearchDirectory.PLACE_CATEGORY_ANY,
        classifiedCategory: Long = GridSearchDirectory.CLASSIFIED_CATEGORY_ANY,
        regionFilter: String = "",
        queryStart: Int = 0,
    )
    fun searchDirectory(
        tab: GridSearchTab,
        query: String,
        filter: GridSearchFilter,
        queryStart: Int = filter.queryStart,
        regionFilter: String = "",
    )

    /** Directory people search (resident picker). */
    fun searchPeople(query: String)
    fun clearGridSearch()
    suspend fun requestObjectPayPrice(
        objectId: UUID,
        knownOwnerId: UUID? = null,
        timeoutMs: Long = 4_000,
    ): ObjectPayPrice?
    fun submitConfirmedPayment(
        targetId: UUID,
        targetName: String,
        amount: Int,
        isResident: Boolean,
        ownerName: String? = null,
        description: String = "",
        usingCustomInput: Boolean = false,
    ): PaymentSubmissionResult
    fun payObject(targetId: UUID, amount: Int, isResident: Boolean = false, description: String = "")
    fun updateAgentLanguage(language: String, isPublic: Boolean)
    suspend fun updateAccountMaturity(target: MaturityRating): Result<MaturityRating>
    fun activateGroup(groupId: UUID?): Boolean
    fun requestGroupProfile(groupId: UUID)
    suspend fun requestGroupProfileAsync(groupId: UUID): GroupProfile?
    suspend fun joinGroup(groupId: UUID): Boolean
    fun requestGroupNotices(groupId: UUID)
    fun refreshGroupNoticeDigest(throttleMs: Long = ViewerSession.UDP_BULK_THROTTLE_MS): Boolean
    fun cancelGroupNoticeDigestRefresh()
    fun requestGroupNoticeBody(noticeId: UUID)
    fun leaveGroup(groupId: UUID)
    fun setGroupAcceptNotices(groupId: UUID, acceptNotices: Boolean, listInProfile: Boolean)
    fun requestGroupTitles(groupId: UUID)
    fun updateGroupTitle(groupId: UUID, roleId: UUID)
    fun sendGroupNotice(
        groupId: UUID,
        subject: String,
        body: String,
        attachment: InventoryItem? = null,
    )
    fun requestGroupMembers(groupId: UUID)
    fun requestGroupRoles(groupId: UUID)
    fun inviteGroupMember(groupId: UUID, inviteeId: UUID, roleId: UUID = Messages.NULL_UUID)
    suspend fun ejectGroupMember(groupId: UUID, ejecteeId: UUID): Boolean

    /** Returns `true` when the current region advertises the `GroupBanList` capability. */
    fun hasGroupBanListCap(): Boolean

    /** Fetch the ban list for [groupId] via the `GroupBanList` capability. */
    suspend fun fetchGroupBanList(groupId: UUID): GroupBanListState
    suspend fun banGroupMembers(
        groupId: UUID,
        agentIds: List<UUID>,
        protectedOwnerIds: Set<UUID> = emptySet(),
    ): Boolean

    /** Unban one or more residents from [groupId] via `GroupBanList`. */
    suspend fun unbanGroupMembers(groupId: UUID, agentIds: List<UUID>): Boolean

    /** Request role-to-member mappings for [groupId] (`GroupRoleMembersRequest`, Low 373). */
    fun requestGroupRoleMembers(groupId: UUID)
    fun createGroupRole(
        groupId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
    ): UUID
    fun updateGroupRole(
        groupId: UUID,
        roleId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
        updateType: GroupRoleUpdateType = GroupRoleUpdateType.UPDATE_ALL,
    )
    fun deleteGroupRole(
        groupId: UUID,
        roleId: UUID,
        ownerRoleId: UUID = Messages.NULL_UUID,
    ): Boolean

    /** Update group charter, insignia, fee, and enrollment flags (`UpdateGroupInfo`, Low 341). */
    fun updateGroupInfo(update: GroupInfoUpdate)
    suspend fun createGroup(
        name: String,
        charter: String = "",
        showInList: Boolean = true,
        insigniaId: UUID = Messages.NULL_UUID,
        membershipFee: Int = 0,
        openEnrollment: Boolean = false,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ): CreateGroupResult

    /** Request group-owned parcels via `PlacesQuery` (Low 29, `DFQ_GROUP_OWNED = 0x10`). */
    fun requestGroupParcels(groupId: UUID): UUID
    fun recordGroupParcelsError(
        groupId: UUID,
        message: String,
    )
    fun setGroupContribution(
        groupId: UUID,
        contribution: Int,
    ): GroupContributionResult
    fun recordGroupAccountingError(
        groupId: UUID,
        subView: GroupAccountingSubView,
        message: String,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int? = null,
    )
    fun requestGroupAccountSummary(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID?
    fun requestGroupAccountDetails(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID?
    fun requestGroupAccountTransactions(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID?
    fun setPresence(status: PresenceStatus)
    fun setPresenceFromOsDnd(status: PresenceStatus)
    fun updatePresenceConfig(config: PresenceConfig)
    fun markNotificationRead(id: String)
    fun markAllNotificationsRead()
    fun dismissNotification(id: String)
    fun clearReadNotifications()
    fun restoreClearedNotifications(removed: List<NotificationRecord>)
    fun scriptDialogRefId(dialog: ScriptDialog): String
    fun isMuted(id: UUID?, name: String = "", propertyFlag: Long = 0L): Boolean
    fun muteEntity(
        id: UUID,
        name: String,
        isObject: Boolean = false,
        flags: Long = MuteFlags.DEFAULT,
        muteType: MuteType? = null,
    )
    fun muteByName(name: String)
    fun unmuteEntity(id: UUID, name: String = "")

    /** Unblock a [MuteEntry] directly from the Blocked list manager. */
    fun unmuteEntry(entry: MuteEntry)

    /** True when the active session has valid OpenID web profile credentials for Profile Feed uploads. */
    fun hasProfileFeedSupport(): Boolean
    fun deedObjectToGroup(localId: Long, groupId: UUID)
    fun updateOwnProfile(
        about: String,
        profileUrl: String,
        imageId: UUID?,
        flAbout: String = "",
        flImageId: UUID? = null,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    )
    suspend fun requestAvatarPicks(avatarId: UUID): List<AvatarPickSummary>
    suspend fun requestPickDetail(avatarId: UUID, pickId: UUID): AvatarPickDetail?
    fun savePick(
        name: String,
        description: String,
        pickId: UUID = UUID.randomUUID(),
        posGlobal: Triple<Double, Double, Double>? = null,
        parcelId: UUID? = null,
        snapshotId: UUID? = null,
    ): UUID
    fun deletePick(pickId: UUID)
    suspend fun requestAvatarClassifieds(avatarId: UUID): List<AvatarClassifiedSummary>
    suspend fun requestClassifiedDetail(classifiedId: UUID): AvatarClassifiedDetail?
    fun requestMapBlocks(minX: Int, maxX: Int, minY: Int, maxY: Int)
    fun requestMapBlocksForViewport(
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        centerX: Float = (minX + maxX) / 2f,
        centerY: Float = (minY + maxY) / 2f,
        forceRefresh: Boolean = false,
    ): Int
    suspend fun searchRegionsByName(query: String, timeoutMs: Long = 8_000L): List<MapBlockInfo>
    fun saveClassified(
        name: String,
        description: String,
        classifiedId: UUID = UUID.randomUUID(),
        priceForListing: Int = 50,
        category: Long = 1L,
        classifiedFlags: Int = 0,
        posGlobal: Triple<Double, Double, Double>? = null,
        parcelId: UUID? = null,
        snapshotId: UUID? = null,
    ): UUID
    fun deleteClassified(classifiedId: UUID)
    fun deedCurrentParcelToGroup(groupId: UUID)
    fun sendInstantMessage(toId: UUID, text: String, peerName: String? = null)
    fun setImTyping(toId: UUID, typing: Boolean)
    fun markLocalChatRead()
    fun markGroupChatRead(groupId: UUID)
    fun markAllGroupChatsRead()
    fun markConferenceRead(conferenceSessionId: UUID)
    fun markGroupNoticesRead(groupId: UUID? = null)

    /** Recomputes reactive unread chat counters (e.g. after per-group mute rules change). */
    fun refreshChatUnreadState()
    fun startGroupSession(groupId: UUID)
    fun sendGroupChat(groupId: UUID, text: String)
    fun leaveGroupSession(groupId: UUID)
    fun startConferenceSession(
        participantIds: Collection<UUID>,
        title: String? = null,
        initialMessage: String = "",
    ): UUID?
    fun sendConferenceChat(conferenceSessionId: UUID, text: String)
    fun acceptConferenceInvitation(invitation: PendingOffer.ConferenceInvitation)
    fun declineConferenceInvitation(invitation: PendingOffer.ConferenceInvitation)
    fun leaveConferenceSession(conferenceSessionId: UUID)
    suspend fun inviteToConferenceSession(
        conferenceSessionId: UUID,
        participantIds: Collection<UUID>,
    ): ChatSessionRequestResult
    suspend fun requestProfile(avatarId: UUID): AvatarProfile?
    fun answerDialog(dialog: ScriptDialog, buttonIndex: Int): Boolean
    fun answerDialogText(dialog: ScriptDialog, text: String): Boolean
    fun dismissDialog(dialog: ScriptDialog)

    /**
     * Reopens a previously archived [ScriptDialogHistoryEntry] at the front of the active dialog
     * queue so the resident can inspect its original prompt and resend a choice on the captured
     * channel. Returns false if the object or owner is muted.
     */
    fun reopenDialogFromHistory(entry: ScriptDialogHistoryEntry): Boolean

    /**
     * Sends a button reply directly for a [ScriptDialogHistoryEntry] without requiring it to be
     * queued in [dialogs]. Never sends when disconnected or while the object/owner is muted.
     */
    fun answerHistoryDialog(entry: ScriptDialogHistoryEntry, buttonIndex: Int): Boolean

    /**
     * Sends a text-box reply directly for a [ScriptDialogHistoryEntry] without requiring it to be
     * queued in [dialogs]. Never sends when disconnected or while the object/owner is muted.
     */
    fun answerHistoryDialogText(entry: ScriptDialogHistoryEntry, text: String): Boolean
    fun startScriptDialogMacroRecording(dialog: ScriptDialog)
    fun cancelScriptDialogMacroRecording()
    fun finishScriptDialogMacroRecording(name: String): ScriptDialogMacroEngine.RecordedMacroDraft?
    fun startScriptDialogMacroReplay(
        macroName: String,
        steps: List<ScriptDialogMacroStep>,
        activeDialog: ScriptDialog,
    )
    fun cancelScriptDialogMacroReplay()
    fun clearScriptDialogMacroReplayStatus()

    /** The simulator's name for an object or agent id, if one has been learned this session (object names arrive via properties). */
    fun knownName(id: UUID): String?

    /** The simulator's name for a group UUID, if one has been learned this session. */
    fun knownGroupName(id: UUID): String?
    fun requestGroupNames(ids: Collection<UUID>)

    /** Request group names for a batch of group UUIDs via `UUIDGroupNameRequest` without blocking. */
    fun requestGroupNamesForUi(ids: Collection<UUID>)
    fun flushPendingGroupRosters()
    fun refreshBalance()

    /** True when the current region advertises `SendUserReportWithScreenshot` for screenshot-backed abuse reports. */
    fun hasAbuseReportScreenshotCapability(): Boolean
    suspend fun submitAbuseReport(request: AbuseReportRequest): AbuseReportResult
    fun hydrateChatHistory(entries: List<ChatEntry>)
    fun hydrateGroupChatHistory(byGroup: Map<UUID, List<GroupChatEntry>>)
    fun clearHistoricalChat()
    fun clearRetainedChat()
}
