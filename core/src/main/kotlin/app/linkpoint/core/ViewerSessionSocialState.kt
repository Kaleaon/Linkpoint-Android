package app.linkpoint.core

import app.linkpoint.core.group.GroupAdminController
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.inventory.DirectDeliveryTransport
import app.linkpoint.core.login.WebProfileCredentials
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.WaterPrimSettings
import app.linkpoint.core.scene.WaterPrimTracker
import app.linkpoint.core.tools.PresenceAutoReplyPolicy
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceInactivityTracker
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Cohesive internal social state holder owned by [ViewerSession]. */
internal class ViewerSessionSocialState(
    private val session: ViewerSession,
    initialDisplayNameFormat: DisplayNameFormat,
    initialTypingSettings: OutgoingTypingSettings,
) {
    val chatBudgetLock = Any()
    var pauseTimerJob: Job? = null
    val _powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
    val _maxBandwidthKbps = MutableStateFlow(Messages.DEFAULT_MAX_BANDWIDTH_KBPS)
    val circuitTimeoutSignal = kotlinx.coroutines.channels.Channel<Circuit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    val capsJobLock = Any()

    /** Server-side 1-to-1 DM history (SL 26.5) is fetched once per login when enabled. */
    val serverDmFetched = java.util.concurrent.atomic.AtomicBoolean(false)
    val _serverDmSyncEnabled = MutableStateFlow(true)
    val serverDmCacheLock = Any()
    val serverDmHistoryBacking = LinkedHashMap<UUID, List<ServerDmMessage>>()
    val _serverDmHistory = MutableStateFlow<Map<UUID, List<ServerDmMessage>>>(emptyMap())
    val serverDmCursors = java.util.concurrent.ConcurrentHashMap<UUID, String>()
    val serverDmTerminalPeers = java.util.Collections.synchronizedSet(HashSet<UUID>())
    val serverDmRlvaSkippedPeers = java.util.Collections.synchronizedSet(HashSet<UUID>())
    val serverDmInitialPrefetchHadRlvaSkips = AtomicBoolean(false)
    val _serverDmHasMore = MutableStateFlow<Map<UUID, Boolean>>(emptyMap())
    val _serverDmLoadingPeers = MutableStateFlow<Set<UUID>>(emptySet())
    val serverDmJobLock = Any()
    var serverDmHistoryJob: Job? = null
    val serverDmPageJobs = java.util.concurrent.ConcurrentHashMap<UUID, Job>()
    val transportRecoveryJobLock = Any()

    /** Maximum time to wait for a departed child circuit send queue to drain during simulator entry finalization. */
    var childCircuitFlushTimeoutMs: Long = DEFAULT_CHILD_CIRCUIT_FLUSH_TIMEOUT_MS
    val _chat = MutableStateFlow<List<ChatEntry>>(emptyList())
    var localChatReadCursorId: Long = 0L
    val imReadCursorIds = HashMap<UUID, Long>()
    val groupChatReadCursorIds = HashMap<UUID, Long>()
    val conferenceReadCursorIds = HashMap<UUID, Long>()
    val unreadImCountsBacking = LinkedHashMap<UUID, Int>()
    val unreadGroupCountsBacking = LinkedHashMap<UUID, Int>()
    val unreadConferenceCountsBacking = LinkedHashMap<UUID, Int>()
    val _unreadLocalChat = MutableStateFlow(0)
    val _unreadImCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())
    val _unreadGroupCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())
    val _unreadConferenceCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())
    val _unreadNoticeCount = MutableStateFlow(0)
    val _unreadGroupNoticeCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())
    val _friends = MutableStateFlow<List<Friend>>(emptyList())
    val _outgoingFriendRequests = MutableStateFlow<Set<UUID>>(emptySet())
    val radarPresenceTracker = RadarPresenceTracker()
    val _radarPresenceEvents = MutableSharedFlow<RadarPresenceEvent>(extraBufferCapacity = 64)
    val avatarAgeDaysCache = SynchronizedLruMap<UUID, Int>(session.tierDefaults.avatarAgeDaysCacheCap)
    val avatarAgeRequestLock = Any()
    val avatarAgePendingQueue = ArrayDeque<UUID>()
    val avatarAgeRequestedIds = SynchronizedLruSet<UUID>(session.tierDefaults.avatarAgeRequestedIdsCap)
    var avatarAgeRequestJob: Job? = null

    @Volatile var youngAvatarAlertEnabled: Boolean = false

    @Volatile var youngAvatarAlertMaxDays: Int = 7
    val recentPeopleTracker = RecentPeopleTracker { session._region.value?.name to session._parcel.value?.name }
    val _recentPeople = MutableStateFlow<List<RecentPerson>>(emptyList())
    val _balance = MutableStateFlow<Int?>(null)
    val _balanceReplySequence = MutableStateFlow(0L)
    val payPricesLock = Any()
    val _payPrices = MutableStateFlow<Map<UUID, ObjectPayPrice>>(emptyMap())
    val _paymentNotices = MutableStateFlow<List<PaymentNotice>>(emptyList())
    val _knownNames = MutableStateFlow<Map<UUID, String>>(emptyMap())
    val _knownGroupNames = MutableStateFlow<Map<UUID, String>>(emptyMap())
    val maturityUpdateMutex = kotlinx.coroutines.sync.Mutex()
    val userInfoUpdateMutex = kotlinx.coroutines.sync.Mutex()

    @Volatile var userInfoReplyWait: CompletableDeferred<Incoming.UserInfoReply>? = null

    @Volatile var setDisplayNameWait: CompletableDeferred<SetDisplayNameResult>? = null
    val _groupOwnedObjects = MutableStateFlow<Set<UUID>>(emptySet())
    val _notices = MutableSharedFlow<ViewerNotice>(extraBufferCapacity = 32)
    val rlvaNoticeDedupeLock = Any()
    var rlvaNoticeDedupeDepth: Int = 0
    val rlvaNoticeDedupeEmitted = HashSet<SessionNoticeReason>()
    var directDeliveryTransportOverride: DirectDeliveryTransport? = null
    val activeUdpImages = ConcurrentHashMap<UUID, PendingUdpImage>()
    val _groups = MutableStateFlow<List<GroupInfo>>(emptyList())
    val _groupChat = MutableStateFlow<Map<UUID, List<GroupChatEntry>>>(emptyMap())
    val _activeGroupSessions = MutableStateFlow<Set<UUID>>(emptySet())
    val groupSessionRosterLock = Any()
    val _groupSessionRosters = MutableStateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>(emptyMap())
    val _conferenceSessions = MutableStateFlow<Map<UUID, ConferenceSession>>(emptyMap())
    val _conferenceChat = MutableStateFlow<Map<UUID, List<ConferenceChatEntry>>>(emptyMap())
    val _groupNotices = MutableStateFlow<List<GroupNotice>>(emptyList())
    val _dialogs = MutableStateFlow<List<ScriptDialog>>(emptyList())
    val dialogHistoryBuffer = ScriptDialogHistoryBuffer()
    val _dialogHistory = MutableStateFlow<List<ScriptDialogHistoryEntry>>(emptyList())
    val _scriptDialogRecording = MutableStateFlow<ScriptDialogRecordingState>(ScriptDialogRecordingState.Idle)
    val _scriptDialogMacroReplay = MutableStateFlow<ScriptDialogMacroReplayState>(ScriptDialogMacroReplayState.Idle)
    val scriptDialogMacroTimeoutLock = Any()
    var scriptDialogMacroTimeoutJob: Job? = null
    val _scriptPermissions = MutableStateFlow<List<ScriptPermissionPrompt>>(emptyList())
    val scriptDebugStore = ScriptDebugStore()
    val overheadChatBuffer = OverheadChatBuffer()
    val agentExperiencesMutex = kotlinx.coroutines.sync.Mutex()
    val regionExperiencesMutex = kotlinx.coroutines.sync.Mutex()
    val groupExperiencesMutex = kotlinx.coroutines.sync.Mutex()
    val _meanCollisions = MutableStateFlow<List<MeanCollisionEvent>>(emptyList())
    val meanCollisionCooldowns = SynchronizedLruMap<Pair<UUID, Int>, Long>(session.tierDefaults.meanCollisionCooldownsCap)
    val notificationsLock = Any()

    @Volatile
    var notificationsAgentId: UUID? = null
    val _notifications = MutableStateFlow<List<NotificationRecord>>(emptyList())
    val _liveNotifications = MutableSharedFlow<NotificationRecord>(extraBufferCapacity = 64)
    val _muteList = MutableStateFlow<List<MuteEntry>>(emptyList())
    val _mutedIds = MutableStateFlow<Set<UUID>>(emptySet())

    @Volatile var muteListSyncedFromServer = false
    val _presenceConfig = MutableStateFlow(PresenceConfig())
    val presenceAutoReplyPolicy = PresenceAutoReplyPolicy()
    val presenceInactivityLock = Any()
    var presenceInactivityJob: Job? = null
    val presenceInactivityWake = Channel<Unit>(Channel.CONFLATED)
    val _presenceInactivityMonitorWakeCount = MutableStateFlow(0L)
    val presenceInactivityMonitorWakeCount: StateFlow<Long> = _presenceInactivityMonitorWakeCount
    val _vipFriendIds = MutableStateFlow<Set<UUID>>(emptySet())
    val pendingOwnerNameRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    val pendingGroupNameRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    val objectPropertiesDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    val knownNamesDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    val objectOwnersDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    val groupOwnedObjectsDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    val _gridSearch = MutableStateFlow(GridSearchState())
    val _parcelBannedList = MutableStateFlow<List<ParcelAccessEntry>>(emptyList())
    val _activeGroupId = MutableStateFlow<UUID?>(null)
    val groupProfilesLock = Any()
    val _groupProfiles = MutableStateFlow<Map<UUID, GroupProfile>>(emptyMap())
    val groupTitlesLock = Any()
    val _groupTitles = MutableStateFlow<Map<UUID, List<GroupTitle>>>(emptyMap())
    val _groupRoles = MutableStateFlow<Map<UUID, List<GroupRoleData>>>(emptyMap())
    val _groupMembers = MutableStateFlow<Map<UUID, GroupMembersState>>(emptyMap())
    val groupAdmin: GroupAdminController by lazy { session.createGroupAdmin() }
    val groupNoticeSummariesLock = Any()
    val _groupNoticeSummaries = MutableStateFlow<Map<UUID, List<GroupNoticeSummary>>>(emptyMap())
    val groupNoticeDigestJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    val _groupNoticeDigestRefresh = MutableStateFlow(GroupNoticeDigestRefreshState())
    val _receivedGroupNotices = MutableStateFlow<List<GroupNoticeMessage>>(emptyList())

    @Volatile var webProfileCredentials: WebProfileCredentials? = null

    @Volatile var webProfileCookie: String? = null
    val _hasProfileFeedSupport = MutableStateFlow(false)
    val _mapBlocks = MutableStateFlow<Map<Pair<Int, Int>, MapBlockInfo>>(emptyMap())
    val _mapBlocksFetchedAtMs = MutableStateFlow(0L)
    val _mapBlocksLoading = MutableStateFlow(false)
    val mapBlocksDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    val _trackedFriendLocation = MutableStateFlow<TrackedFriendLocation?>(null)
    val friendLocationsLock = Any()
    val friendLocationsBacking = LinkedHashMap<UUID, TrackedFriendLocation>(64, 0.75f, true)
    val friendLocationLastQueriedMs = LinkedHashMap<UUID, Long>(64, 0.75f, true)
    val _friendLocations = MutableStateFlow<Map<UUID, TrackedFriendLocation>>(emptyMap())
    var maxFriendLocationCacheEntries: Int = ViewerSession.MAX_FRIEND_LOCATION_CACHE_ENTRIES

    @Volatile var activeSearchQueryId: UUID? = null
    val profileWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Incoming.AvatarProperties>>()
    val payPriceWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<ObjectPayPrice>>()
    val picksWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<List<AvatarPickSummary>>>()
    val pickDetailWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<AvatarPickDetail>>()
    val classifiedsWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<List<AvatarClassifiedSummary>>>()
    val classifiedDetailWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<AvatarClassifiedDetail>>()
    val joinGroupWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Boolean>>()
    val groupProfileWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<GroupProfile>>()
    val groupTitlesWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<List<GroupTitle>>>()
    var rlvaGroupTitlesTimeoutMs: Long = 8_000L
    val ejectGroupWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Boolean>>()
    val activeMemberRequests = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    val memberBuffers = java.util.concurrent.ConcurrentHashMap<UUID, MemberRosterBuffer>()
    val dirtyMemberGroups = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    val memberRosterFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    val memberRosterFlushLock = Any()
    val memberRosterPublishLock = Any()
    var memberRosterFlushJob: Job? = null
    val dirtyRoleGroups = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    val roleRosterFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    val roleRosterFlushLock = Any()
    val roleRosterPublishLock = Any()
    var roleRosterFlushJob: Job? = null
    var udpLinkReplyTimeoutMs: Long = 3_000L
    val _viewerTime = MutableStateFlow<ViewerTime?>(null)
    val _simTelemetry = MutableStateFlow(SimTelemetry())

    @Volatile var lastSimTelemetryEmitAtMs: Long = 0L
    val _readyGroupSessions = MutableStateFlow<Set<UUID>>(emptySet())
    val _groupSessionStartSettledCount = MutableStateFlow(0L)
    val _gridCapabilityProfile = MutableStateFlow(session.capabilitySeparator.activeProfile())

    /**
     * Killer Frost water prims (studio-plan/water-prims-format.md): parsed
     * description settings per marked object full id. The renderer reads the
     * face 0 colour/alpha live from the [SimObject] itself, so only the
     * settings are stored here.
     */
    val waterPrimTracker = WaterPrimTracker()
    val _waterPrims = MutableStateFlow<Map<UUID, WaterPrimSettings>>(emptyMap())
    val startedGroupSessions = java.util.concurrent.ConcurrentHashMap<UUID, GroupSessionTransport>()
    val groupSessionEpoch = AtomicLong(0L)
    val groupNoticeDigestConnectionGeneration = AtomicLong(0L)
    val groupSessionOrder = LinkedHashSet<UUID>()

    @Volatile var pendingGroupRejoinIds: List<UUID> = emptyList()
    val mapSearchLock = Any()

    @Volatile var activeRegionSearch: RegionNameSearchWait? = null

    @Volatile var pendingMapNameTarget: String? = null

    @Volatile var mapBlockRequestActiveUntilMs: Long = 0L

    @Volatile var loginTimestampSecBacking: Long? = null
    var gridSearchTimeoutMs: Long = 8_000L
    val touchGrabLock = Any()
    val _chatHistoryHydrationInvocations = MutableStateFlow(0)
    val _groupChatHistoryHydrationInvocations = MutableStateFlow(0)
    val seenOfflineImKeys = SynchronizedLruSet<String>(session.tierDefaults.seenOfflineImKeysCap)
    val _chatUnreadState = MutableStateFlow(ChatUnreadState())
    val payPricesBacking = SynchronizedLruMap<UUID, ObjectPayPrice>(session.tierDefaults.payPricesCacheCap)
    val _displayNameFormat = MutableStateFlow(initialDisplayNameFormat)
    val groupSessionRostersBacking =
        SynchronizedLruMap<UUID, Map<UUID, GroupSessionParticipant>>(session.tierDefaults.groupSessionRosterGroupsCap)
    val scriptDialogMacroEngine = ScriptDialogMacroEngine(clock = { session.clock() })
    val _scriptDebugState = MutableStateFlow(ScriptDebugState())

    @Volatile
    var typingSettingsBacking: OutgoingTypingSettings = initialTypingSettings
    val presenceInactivityTracker = PresenceInactivityTracker(initialActivityMs = session.monotonicClock())
    val groupProfilesBacking = SynchronizedLruMap<UUID, GroupProfile>(session.tierDefaults.groupProfilesCacheCap)
    val groupTitlesBacking = SynchronizedLruMap<UUID, List<GroupTitle>>(session.tierDefaults.groupTitlesCacheCap)
    val groupRolesBacking = SynchronizedLruMap<UUID, List<GroupRoleData>>(session.tierDefaults.groupRosterCacheGroupsCap)
    val groupMembersBacking = SynchronizedLruMap<UUID, GroupMembersState>(session.tierDefaults.groupRosterCacheGroupsCap)
    val groupNoticeSummariesBacking =
        SynchronizedLruMap<UUID, List<GroupNoticeSummary>>(session.tierDefaults.groupNoticeSummariesCacheCap)
    val names = SynchronizedLruMap<UUID, String>(session.tierDefaults.knownNamesCacheCap)
    val requestedNames = SynchronizedLruSet<UUID>(session.tierDefaults.requestedNamesCacheCap)
    val groupNames = SynchronizedLruMap<UUID, String>(session.tierDefaults.groupNamesCacheCap)
    val requestedGroupNames = SynchronizedLruSet<UUID>(session.tierDefaults.requestedGroupNamesCacheCap)
    val displayNameCache: DisplayNameCache by lazy { session.createDisplayNameCache() }
    val groupLandAccounting: GroupLandAccountingController by lazy { session.createGroupLandAccounting() }
}

internal val ViewerSession.chatBudgetLock get() = socialState.chatBudgetLock
internal var ViewerSession.pauseTimerJob: Job?
    get() = socialState.pauseTimerJob
    set(value) {
        socialState.pauseTimerJob = value
    }
internal val ViewerSession._powerProfile get() = socialState._powerProfile
internal val ViewerSession._maxBandwidthKbps get() = socialState._maxBandwidthKbps
internal val ViewerSession.circuitTimeoutSignal get() = socialState.circuitTimeoutSignal
internal val ViewerSession.capsJobLock get() = socialState.capsJobLock
internal val ViewerSession.serverDmFetched get() = socialState.serverDmFetched
internal val ViewerSession._serverDmSyncEnabled get() = socialState._serverDmSyncEnabled
internal val ViewerSession.serverDmCacheLock get() = socialState.serverDmCacheLock
internal val ViewerSession.serverDmHistoryBacking get() = socialState.serverDmHistoryBacking
internal val ViewerSession._serverDmHistory get() = socialState._serverDmHistory
internal val ViewerSession.serverDmCursors get() = socialState.serverDmCursors
internal val ViewerSession.serverDmTerminalPeers get() = socialState.serverDmTerminalPeers
internal val ViewerSession.serverDmRlvaSkippedPeers get() = socialState.serverDmRlvaSkippedPeers
internal val ViewerSession.serverDmInitialPrefetchHadRlvaSkips get() = socialState.serverDmInitialPrefetchHadRlvaSkips
internal val ViewerSession._serverDmHasMore get() = socialState._serverDmHasMore
internal val ViewerSession._serverDmLoadingPeers get() = socialState._serverDmLoadingPeers
internal val ViewerSession.serverDmJobLock get() = socialState.serverDmJobLock
internal var ViewerSession.serverDmHistoryJob: Job?
    get() = socialState.serverDmHistoryJob
    set(value) {
        socialState.serverDmHistoryJob = value
    }
internal val ViewerSession.serverDmPageJobs get() = socialState.serverDmPageJobs
internal val ViewerSession.transportRecoveryJobLock get() = socialState.transportRecoveryJobLock
internal var ViewerSession.childCircuitFlushTimeoutMs: Long
    get() = socialState.childCircuitFlushTimeoutMs
    set(value) {
        socialState.childCircuitFlushTimeoutMs = value
    }
internal var ViewerSession.localChatReadCursorId: Long
    get() = socialState.localChatReadCursorId
    set(value) {
        socialState.localChatReadCursorId = value
    }
internal val ViewerSession.imReadCursorIds get() = socialState.imReadCursorIds
internal val ViewerSession.groupChatReadCursorIds get() = socialState.groupChatReadCursorIds
internal val ViewerSession.conferenceReadCursorIds get() = socialState.conferenceReadCursorIds
internal val ViewerSession.unreadImCountsBacking get() = socialState.unreadImCountsBacking
internal val ViewerSession.unreadGroupCountsBacking get() = socialState.unreadGroupCountsBacking
internal val ViewerSession.unreadConferenceCountsBacking get() = socialState.unreadConferenceCountsBacking
internal val ViewerSession._unreadLocalChat get() = socialState._unreadLocalChat
internal val ViewerSession._unreadImCounts get() = socialState._unreadImCounts
internal val ViewerSession._unreadGroupCounts get() = socialState._unreadGroupCounts
internal val ViewerSession._unreadConferenceCounts get() = socialState._unreadConferenceCounts
internal val ViewerSession.radarPresenceTracker get() = socialState.radarPresenceTracker
internal val ViewerSession._radarPresenceEvents get() = socialState._radarPresenceEvents
internal val ViewerSession.avatarAgeDaysCache get() = socialState.avatarAgeDaysCache
internal val ViewerSession.avatarAgeRequestLock get() = socialState.avatarAgeRequestLock
internal val ViewerSession.avatarAgePendingQueue get() = socialState.avatarAgePendingQueue
internal val ViewerSession.avatarAgeRequestedIds get() = socialState.avatarAgeRequestedIds
internal var ViewerSession.avatarAgeRequestJob: Job?
    get() = socialState.avatarAgeRequestJob
    set(value) {
        socialState.avatarAgeRequestJob = value
    }
internal var ViewerSession.youngAvatarAlertEnabled: Boolean
    get() = socialState.youngAvatarAlertEnabled
    set(value) {
        socialState.youngAvatarAlertEnabled = value
    }
internal var ViewerSession.youngAvatarAlertMaxDays: Int
    get() = socialState.youngAvatarAlertMaxDays
    set(value) {
        socialState.youngAvatarAlertMaxDays = value
    }
internal val ViewerSession.recentPeopleTracker get() = socialState.recentPeopleTracker
internal val ViewerSession._recentPeople get() = socialState._recentPeople
internal val ViewerSession._balanceReplySequence get() = socialState._balanceReplySequence
internal val ViewerSession.payPricesLock get() = socialState.payPricesLock
internal val ViewerSession._payPrices get() = socialState._payPrices
internal val ViewerSession._knownGroupNames get() = socialState._knownGroupNames
internal val ViewerSession.maturityUpdateMutex get() = socialState.maturityUpdateMutex
internal val ViewerSession.userInfoUpdateMutex get() = socialState.userInfoUpdateMutex
internal var ViewerSession.userInfoReplyWait: CompletableDeferred<Incoming.UserInfoReply>?
    get() = socialState.userInfoReplyWait
    set(value) {
        socialState.userInfoReplyWait = value
    }
internal var ViewerSession.setDisplayNameWait: CompletableDeferred<SetDisplayNameResult>?
    get() = socialState.setDisplayNameWait
    set(value) {
        socialState.setDisplayNameWait = value
    }
internal val ViewerSession._groupOwnedObjects get() = socialState._groupOwnedObjects
internal var ViewerSession.directDeliveryTransportOverride: DirectDeliveryTransport?
    get() = socialState.directDeliveryTransportOverride
    set(value) {
        socialState.directDeliveryTransportOverride = value
    }
internal val ViewerSession.activeUdpImages get() = socialState.activeUdpImages
internal val ViewerSession.groupSessionRosterLock get() = socialState.groupSessionRosterLock
internal val ViewerSession.dialogHistoryBuffer get() = socialState.dialogHistoryBuffer
internal val ViewerSession._scriptDialogMacroReplay get() = socialState._scriptDialogMacroReplay
internal val ViewerSession.scriptDialogMacroTimeoutLock get() = socialState.scriptDialogMacroTimeoutLock
internal var ViewerSession.scriptDialogMacroTimeoutJob: Job?
    get() = socialState.scriptDialogMacroTimeoutJob
    set(value) {
        socialState.scriptDialogMacroTimeoutJob = value
    }
internal val ViewerSession._scriptPermissions get() = socialState._scriptPermissions
internal val ViewerSession.scriptDebugStore get() = socialState.scriptDebugStore
internal val ViewerSession.overheadChatBuffer get() = socialState.overheadChatBuffer
internal val ViewerSession.agentExperiencesMutex get() = socialState.agentExperiencesMutex
internal val ViewerSession.regionExperiencesMutex get() = socialState.regionExperiencesMutex
internal val ViewerSession.groupExperiencesMutex get() = socialState.groupExperiencesMutex
internal val ViewerSession.meanCollisionCooldowns get() = socialState.meanCollisionCooldowns
internal val ViewerSession.notificationsLock get() = socialState.notificationsLock
internal var ViewerSession.notificationsAgentId: UUID?
    get() = socialState.notificationsAgentId
    set(value) {
        socialState.notificationsAgentId = value
    }
internal var ViewerSession.muteListSyncedFromServer: Boolean
    get() = socialState.muteListSyncedFromServer
    set(value) {
        socialState.muteListSyncedFromServer = value
    }
internal val ViewerSession.presenceAutoReplyPolicy get() = socialState.presenceAutoReplyPolicy
internal val ViewerSession.presenceInactivityLock get() = socialState.presenceInactivityLock
internal var ViewerSession.presenceInactivityJob: Job?
    get() = socialState.presenceInactivityJob
    set(value) {
        socialState.presenceInactivityJob = value
    }
internal val ViewerSession.presenceInactivityWake get() = socialState.presenceInactivityWake
internal val ViewerSession._presenceInactivityMonitorWakeCount get() = socialState._presenceInactivityMonitorWakeCount
internal val ViewerSession.presenceInactivityMonitorWakeCount get() = socialState.presenceInactivityMonitorWakeCount
internal val ViewerSession._vipFriendIds get() = socialState._vipFriendIds
internal val ViewerSession.pendingOwnerNameRequests get() = socialState.pendingOwnerNameRequests
internal val ViewerSession.pendingGroupNameRequests get() = socialState.pendingGroupNameRequests
internal val ViewerSession.objectPropertiesDirty get() = socialState.objectPropertiesDirty
internal val ViewerSession.knownNamesDirty get() = socialState.knownNamesDirty
internal val ViewerSession.objectOwnersDirty get() = socialState.objectOwnersDirty
internal val ViewerSession.groupOwnedObjectsDirty get() = socialState.groupOwnedObjectsDirty
internal val ViewerSession._parcelBannedList get() = socialState._parcelBannedList
internal val ViewerSession.groupProfilesLock get() = socialState.groupProfilesLock
internal val ViewerSession.groupTitlesLock get() = socialState.groupTitlesLock
internal val ViewerSession.groupAdmin get() = socialState.groupAdmin
internal val ViewerSession.groupNoticeSummariesLock get() = socialState.groupNoticeSummariesLock
internal val ViewerSession.groupNoticeDigestJob get() = socialState.groupNoticeDigestJob
internal val ViewerSession._receivedGroupNotices get() = socialState._receivedGroupNotices
internal var ViewerSession.webProfileCredentials: WebProfileCredentials?
    get() = socialState.webProfileCredentials
    set(value) {
        socialState.webProfileCredentials = value
    }
internal var ViewerSession.webProfileCookie: String?
    get() = socialState.webProfileCookie
    set(value) {
        socialState.webProfileCookie = value
    }
internal val ViewerSession._hasProfileFeedSupport get() = socialState._hasProfileFeedSupport
internal val ViewerSession._mapBlocksFetchedAtMs get() = socialState._mapBlocksFetchedAtMs
internal val ViewerSession._mapBlocksLoading get() = socialState._mapBlocksLoading
internal val ViewerSession.mapBlocksDirty get() = socialState.mapBlocksDirty
internal val ViewerSession.friendLocationsLock get() = socialState.friendLocationsLock
internal val ViewerSession.friendLocationsBacking get() = socialState.friendLocationsBacking
internal val ViewerSession.friendLocationLastQueriedMs get() = socialState.friendLocationLastQueriedMs
internal var ViewerSession.maxFriendLocationCacheEntries: Int
    get() = socialState.maxFriendLocationCacheEntries
    set(value) {
        socialState.maxFriendLocationCacheEntries = value
    }
internal var ViewerSession.activeSearchQueryId: UUID?
    get() = socialState.activeSearchQueryId
    set(value) {
        socialState.activeSearchQueryId = value
    }
internal val ViewerSession.profileWaits get() = socialState.profileWaits
internal val ViewerSession.payPriceWaits get() = socialState.payPriceWaits
internal val ViewerSession.picksWaits get() = socialState.picksWaits
internal val ViewerSession.pickDetailWaits get() = socialState.pickDetailWaits
internal val ViewerSession.classifiedsWaits get() = socialState.classifiedsWaits
internal val ViewerSession.classifiedDetailWaits get() = socialState.classifiedDetailWaits
internal val ViewerSession.joinGroupWaits get() = socialState.joinGroupWaits
internal val ViewerSession.groupProfileWaits get() = socialState.groupProfileWaits
internal val ViewerSession.groupTitlesWaits get() = socialState.groupTitlesWaits
internal var ViewerSession.rlvaGroupTitlesTimeoutMs: Long
    get() = socialState.rlvaGroupTitlesTimeoutMs
    set(value) {
        socialState.rlvaGroupTitlesTimeoutMs = value
    }
internal val ViewerSession.ejectGroupWaits get() = socialState.ejectGroupWaits
internal val ViewerSession.activeMemberRequests get() = socialState.activeMemberRequests
internal val ViewerSession.memberBuffers get() = socialState.memberBuffers
internal val ViewerSession.dirtyMemberGroups get() = socialState.dirtyMemberGroups
internal val ViewerSession.memberRosterFlushScheduled get() = socialState.memberRosterFlushScheduled
internal val ViewerSession.memberRosterFlushLock get() = socialState.memberRosterFlushLock
internal val ViewerSession.memberRosterPublishLock get() = socialState.memberRosterPublishLock
internal var ViewerSession.memberRosterFlushJob: Job?
    get() = socialState.memberRosterFlushJob
    set(value) {
        socialState.memberRosterFlushJob = value
    }
internal val ViewerSession.dirtyRoleGroups get() = socialState.dirtyRoleGroups
internal val ViewerSession.roleRosterFlushScheduled get() = socialState.roleRosterFlushScheduled
internal val ViewerSession.roleRosterFlushLock get() = socialState.roleRosterFlushLock
internal val ViewerSession.roleRosterPublishLock get() = socialState.roleRosterPublishLock
internal var ViewerSession.roleRosterFlushJob: Job?
    get() = socialState.roleRosterFlushJob
    set(value) {
        socialState.roleRosterFlushJob = value
    }
internal var ViewerSession.udpLinkReplyTimeoutMs: Long
    get() = socialState.udpLinkReplyTimeoutMs
    set(value) {
        socialState.udpLinkReplyTimeoutMs = value
    }
internal var ViewerSession.lastSimTelemetryEmitAtMs: Long
    get() = socialState.lastSimTelemetryEmitAtMs
    set(value) {
        socialState.lastSimTelemetryEmitAtMs = value
    }
internal val ViewerSession._readyGroupSessions get() = socialState._readyGroupSessions
internal val ViewerSession._groupSessionStartSettledCount get() = socialState._groupSessionStartSettledCount
internal val ViewerSession.waterPrimTracker get() = socialState.waterPrimTracker
internal val ViewerSession.startedGroupSessions get() = socialState.startedGroupSessions
internal val ViewerSession.groupSessionEpoch get() = socialState.groupSessionEpoch
internal val ViewerSession.groupNoticeDigestConnectionGeneration get() = socialState.groupNoticeDigestConnectionGeneration
internal val ViewerSession.groupSessionOrder get() = socialState.groupSessionOrder
internal var ViewerSession.pendingGroupRejoinIds: List<UUID>
    get() = socialState.pendingGroupRejoinIds
    set(value) {
        socialState.pendingGroupRejoinIds = value
    }
internal val ViewerSession.mapSearchLock get() = socialState.mapSearchLock
internal var ViewerSession.activeRegionSearch: RegionNameSearchWait?
    get() = socialState.activeRegionSearch
    set(value) {
        socialState.activeRegionSearch = value
    }
internal var ViewerSession.pendingMapNameTarget: String?
    get() = socialState.pendingMapNameTarget
    set(value) {
        socialState.pendingMapNameTarget = value
    }
internal var ViewerSession.mapBlockRequestActiveUntilMs: Long
    get() = socialState.mapBlockRequestActiveUntilMs
    set(value) {
        socialState.mapBlockRequestActiveUntilMs = value
    }
internal var ViewerSession.loginTimestampSecBacking: Long?
    get() = socialState.loginTimestampSecBacking
    set(value) {
        socialState.loginTimestampSecBacking = value
    }
internal var ViewerSession.gridSearchTimeoutMs: Long
    get() = socialState.gridSearchTimeoutMs
    set(value) {
        socialState.gridSearchTimeoutMs = value
    }
internal val ViewerSession.touchGrabLock get() = socialState.touchGrabLock
internal val ViewerSession._chatHistoryHydrationInvocations get() = socialState._chatHistoryHydrationInvocations
internal val ViewerSession._groupChatHistoryHydrationInvocations get() = socialState._groupChatHistoryHydrationInvocations
internal val ViewerSession.seenOfflineImKeys get() = socialState.seenOfflineImKeys
internal val ViewerSession.payPricesBacking get() = socialState.payPricesBacking
internal val ViewerSession._displayNameFormat get() = socialState._displayNameFormat
internal val ViewerSession.groupSessionRostersBacking get() = socialState.groupSessionRostersBacking
internal val ViewerSession.scriptDialogMacroEngine get() = socialState.scriptDialogMacroEngine
internal val ViewerSession._scriptDebugState get() = socialState._scriptDebugState
internal var ViewerSession.typingSettingsBacking: OutgoingTypingSettings
    get() = socialState.typingSettingsBacking
    set(value) {
        socialState.typingSettingsBacking = value
    }
internal val ViewerSession.presenceInactivityTracker get() = socialState.presenceInactivityTracker
internal val ViewerSession.groupProfilesBacking get() = socialState.groupProfilesBacking
internal val ViewerSession.groupTitlesBacking get() = socialState.groupTitlesBacking
internal val ViewerSession.groupRolesBacking get() = socialState.groupRolesBacking
internal val ViewerSession.groupMembersBacking get() = socialState.groupMembersBacking
internal val ViewerSession.groupNoticeSummariesBacking get() = socialState.groupNoticeSummariesBacking
internal val ViewerSession.names get() = socialState.names
internal val ViewerSession.requestedNames get() = socialState.requestedNames
internal val ViewerSession.groupNames get() = socialState.groupNames
internal val ViewerSession.requestedGroupNames get() = socialState.requestedGroupNames
internal val ViewerSession.displayNameCache get() = socialState.displayNameCache
internal val ViewerSession.groupLandAccounting get() = socialState.groupLandAccounting
