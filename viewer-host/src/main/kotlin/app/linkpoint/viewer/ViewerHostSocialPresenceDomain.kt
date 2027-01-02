package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.griefGuard
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.FriendPresenceProfile
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.audio.CommuteBriefingController
import app.linkpoint.viewer.audio.CommuteBriefingStrings
import app.linkpoint.viewer.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

interface ViewerHostSocialPresenceDomain {
    val canShowNearby: StateFlow<Boolean>
    val visibleNearby: StateFlow<List<NearbyAvatar>>
    val visibleRecentPeople: StateFlow<List<RecentPerson>>
    val groupChatSilence: StateFlow<GroupChatSilenceState>
    val groupNotificationRules: StateFlow<GroupNotificationRulesState>
    fun isGroupMuted(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean
    fun groupSilenceRule(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): GroupSilenceRule?
    fun groupNotificationRule(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): GroupNotificationRule
    fun isGroupUntilRelogSnoozed(groupId: UUID): Boolean
    val contacts: MutableStateFlow<List<Contact>>
    val chatAiDigestEnabled: MutableStateFlow<Boolean>
    val chatAiDigestUnreadThreshold: MutableStateFlow<Int>
    val commuteBriefingController: CommuteBriefingController
    val groupNoticeDigestCacheStore: app.linkpoint.viewer.data.GroupNoticeDigestCacheStore
    val groupTitleRegionRuleStore: app.linkpoint.viewer.data.GroupTitleRegionRuleStore
    val groupTitleRegionCoordinator: GroupTitleRegionCoordinator
    val cachedGroupNoticeDigest: StateFlow<GroupNoticeDigestSnapshot?>
    val digestReadNoticeIds: StateFlow<Set<UUID>>
    val digestAttachmentStates: StateFlow<Map<UUID, NoticeAttachmentState>>
    val loadedDigestAccountScope: String?
    var offlineOutboxStore: app.linkpoint.viewer.data.OfflineOutboxStore
    var offlineOutboxGatewayOverride: OfflineOutboxSyncGateway?
    val pendingOutboxItems: MutableStateFlow<List<OfflineOutboxItem>>
    val outboxSyncing: MutableStateFlow<Boolean>
    val outboxSyncNotice: MutableStateFlow<String?>
    val contactSetState: MutableStateFlow<ContactSetState>
    val vipFriendIds: MutableStateFlow<Set<UUID>>
    val roleplayPersonaAccountScope: StateFlow<RoleplayPersonaSessionScope?>
    val roleplayPersonas: StateFlow<List<RoleplayPersona>>
    val activeRoleplayPersonaId: StateFlow<String?>
    val roleplayOocMode: StateFlow<Boolean>
    val roleplayOocStyle: StateFlow<OocBracketStyle>
    val roleplaySwitchStatus: StateFlow<String?>
    val showAvatarNameplates: MutableStateFlow<Boolean>
    val alwaysShowFriends: MutableStateFlow<Boolean>
    val assetBlacklist: StateFlow<AssetBlacklistSnapshot>
    val antiSpamEnabled: MutableStateFlow<Boolean>
    val antiSpamEventThreshold: MutableStateFlow<Int>
    val antiSpamWindowSeconds: MutableStateFlow<Int>
    val antiSpamNewlineCap: MutableStateFlow<Int>
    val antiSpamIncludeOwnObjects: MutableStateFlow<Boolean>
    val friendPresenceLocalChat: MutableStateFlow<Boolean>
    val friendPresenceHistoryEnabled: MutableStateFlow<Boolean>
    val friendAvailabilityStore: FriendAvailabilityStore
    val friendAvailabilityRevision: StateFlow<Long>
    val chatAutoCloseOoc: MutableStateFlow<Boolean>
    val compactGroupsSlot: MutableStateFlow<String>
    val groupTarget: MutableStateFlow<Pair<UUID, String>?>
    val conferenceTarget: MutableStateFlow<Pair<UUID, String>?>
    val groupNoticeTarget: MutableStateFlow<UUID?>
    val groupInspectorState: MutableStateFlow<UriGroupInspectorState?>
    val pendingUnsupportedUriNotice: MutableStateFlow<String?>
    val mcpTokensMutex: Mutex
    val pendingGroupLandNavigation: MutableStateFlow<Pair<Long, UUID>?>
    val pendingGroupNoticesNavigation: MutableStateFlow<Pair<Long, UUID>?>
    fun dismissDisconnectNotice()
    fun seedLoadedGroupNoticeDigestForTest(
        accountScope: String,
        snapshot: GroupNoticeDigestSnapshot?,
        readNoticeIds: Set<UUID> = snapshot?.readNoticeUuidSet().orEmpty(),
        attachmentStates: Map<UUID, NoticeAttachmentState> = snapshot?.attachmentStateMap().orEmpty(),
    )
    suspend fun loadGroupNoticeDigestForAccount(accountScope: String)
    fun isDigestSnapshotCurrent(snapshot: GroupNoticeDigestSnapshot?): Boolean
    fun isDigestNoticeActionAllowed(groupId: UUID, noticeId: UUID): Boolean
    fun currentDigestAttachmentNotice(notice: GroupNotice): GroupNotice?
    fun markDigestNoticeRead(noticeId: UUID)
    fun recordDigestAttachmentState(noticeId: UUID, state: NoticeAttachmentState)
    fun locateFriendOnMap(friendId: UUID)
    fun routePendingShareToGroup(
        groupId: UUID,
        groupName: String,
    )
    fun enqueueGroupChat(
        groupId: UUID,
        text: String,
        groupName: String? = null,
    ): QueuedChatMessage?
    fun enqueueConferenceChat(
        sessionId: UUID,
        text: String,
        conferenceTitle: String? = null,
    ): QueuedChatMessage?
    fun openGroupInspector(groupId: UUID)
    fun dismissGroupInspector()
    fun consumeUnsupportedUriNotice()
    fun toggleMasterMute()
    fun setCompactGroupsSlot(slotKey: String)
    fun setShowAvatarNameplates(enabled: Boolean)
    fun setAlwaysShowFriends(enabled: Boolean)
    fun removeFromAssetBlacklist(id: UUID): Boolean
    fun restoreBlacklistEntry(
        entry: AssetBlacklistEntry,
        isPermanent: Boolean,
    ): Boolean
    fun setFriendPresenceLocalChat(on: Boolean)
    fun setPlayTypingAnimation(on: Boolean)
    fun setSendLocalTypingIndicators(on: Boolean)
    fun setSendImTypingIndicators(on: Boolean)
    fun syncTypingSettingsToSession()
    fun setChatAutoCloseOoc(on: Boolean)
    fun setRoleplayOocMode(enabled: Boolean)
    fun setRoleplayOocStyle(style: OocBracketStyle)
    fun loadRoleplayPersonasForAvatar(avatarId: UUID)
    fun saveRoleplayPersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope? = roleplayPersonaAccountScope.value)
    fun deleteRoleplayPersona(personaId: String, expected: RoleplayPersonaSessionScope? = roleplayPersonaAccountScope.value)
    fun activateRoleplayPersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope? = roleplayPersonaAccountScope.value)
    fun saveContact(c: Contact)
    fun deleteContact(id: String)
    fun setPresenceStatus(status: PresenceStatus)
    fun reloadVipFriendIds()
    fun setVipFriend(friendId: UUID, isVip: Boolean)
    fun toggleVipFriend(friendId: UUID)
    fun setAutoResponseEnabled(enabled: Boolean)
    fun reloadContactSets()
    fun resolveContactSet(
        residentId: UUID?,
        isBlocked: Boolean = false,
    ): ResolvedContactSetInfo
    fun createContactSet(
        name: String,
        colorArgb: Long = ContactSets.DEFAULT_COLOR_ARGB,
        notifyPresence: Boolean = true,
        sortByOnline: Boolean = true,
        memberIds: Collection<UUID> = emptyList(),
    )
    fun updateContactSet(
        setId: String,
        name: String,
        colorArgb: Long,
        notifyPresence: Boolean,
        sortByOnline: Boolean,
    )
    fun deleteContactSet(setId: String)
    fun setContactSetMembership(
        setId: String,
        residentId: UUID,
        isMember: Boolean,
    )
    fun setContactSetMembers(
        setId: String,
        memberIds: Collection<UUID>,
    )
    fun setContactAlias(
        residentId: UUID,
        alias: String?,
    )
    fun setChatAiDigestEnabled(enabled: Boolean)
    fun setChatAiDigestUnreadThreshold(threshold: Int)
    fun silenceGroup(
        groupId: UUID,
        duration: GroupSilenceDuration,
        nowMs: Long = System.currentTimeMillis(),
    )
    fun unmuteGroup(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    )
    fun updateGroupNotificationRule(
        groupId: UUID,
        rule: GroupNotificationRule,
        nowMs: Long = System.currentTimeMillis(),
    )
    fun clearUntilRelogGroupSnoozes()
    fun reloadPersistedGroupChatSilence(
        gridScope: String,
        clearUntilRelog: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    )
    fun blacklistAnimationSource(
        sourceObjectId: UUID,
        sourceName: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean
    fun recordPerformancePaymentNoticesForTesting(notices: List<PaymentNotice>)
    fun clearConnectedOutboxUiState()
    fun loadPendingOutboxOnConnect(accountScope: String)
    fun discardPendingOutboxItem(itemId: String)
    fun updatePendingOutboxImReply(itemId: String, newBody: String): OfflineOutboxResult<OfflineOutboxItem>
    fun updatePendingOutboxNotecard(
        itemId: String,
        title: String,
        description: String,
        bodyText: String,
    ): OfflineOutboxResult<OfflineOutboxItem>
    fun updatePendingOutboxOutfitMode(itemId: String, replace: Boolean): OfflineOutboxResult<OfflineOutboxItem>
    fun updatePendingOutboxStudioBuild(
        itemId: String,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        targetRegionName: String? = null,
        updateTargetRegion: Boolean = false,
        allowInPlaceUpdates: Boolean? = null,
    ): OfflineOutboxResult<OfflineOutboxItem>
    fun syncApprovedOutboxItems(
        approvedIds: Set<String>,
        onComplete: ((OfflineOutboxSyncReport) -> Unit)? = null,
    )
    fun dismissTryOnNotice()
    fun setFriendPresenceHistoryEnabled(on: Boolean)
    fun clearFriendPresenceHistory()
    fun loadFriendAvailabilityForGrid(gridScope: String = ""): Map<UUID, FriendPresenceProfile>
    fun recordFriendPresenceOnline(
        gridScope: String,
        friendIds: Collection<UUID>,
        timestampMs: Long = System.currentTimeMillis(),
    )
}

internal class ViewerHostSocialPresenceDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostSocialPresenceDomain {
    private val host: ViewerHost get() = runtime.host
    private val app get() = runtime.app
    private val assetBlacklistStore get() = runtime.assetBlacklistStore
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private var groupNoticeDigestCacheStoreRef get() = runtime.groupNoticeDigestCacheStoreRef
        set(value) {
            runtime.groupNoticeDigestCacheStoreRef = value
        }
    private var offlineOutboxStoreRef get() = runtime.offlineOutboxStoreRef
        set(value) {
            runtime.offlineOutboxStoreRef = value
        }
    private val persistenceIoDispatcher get() = runtime.persistenceIoDispatcher
    private val playTypingAnimation get() = runtime.playTypingAnimation
    private val prefs get() = runtime.prefs
    private val roleplayController get() = runtime.roleplayController
    private val scope get() = runtime.scope
    private val sendImTypingIndicators get() = runtime.sendImTypingIndicators
    private val sendLocalTypingIndicators get() = runtime.sendLocalTypingIndicators
    private val session get() = runtime.session
    private val spokenReadout get() = runtime.spokenReadout
    internal val groupChatSilenceLock = Any()

    internal val _groupNotificationRules = MutableStateFlow(
        GroupNotificationRulesState(persisted = prefs.loadGroupNotificationRules()),
    )

    internal val _groupChatSilence = MutableStateFlow(
        _groupNotificationRules.value.toLegacySilenceState(),
    )

    private val rlvaPolicyScope by lazy {
        CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined)
    }

    /**
     * Reactive RLVa `@shownearby` permission for user-facing, search, MCP, and companion surfaces.
     */
    override val canShowNearby: StateFlow<Boolean> by lazy {
        combine(
            host.rlvaEnabled,
            session.rlvaRestrictions,
        ) { rlvaOn, _ ->
            RlvaNearbyFilter.canShowNearby(rlvaEnabled = rlvaOn, rlva = session.rlva)
        }.stateIn(
            scope = rlvaPolicyScope,
            started = SharingStarted.Eagerly,
            initialValue = RlvaNearbyFilter.canShowNearby(
                rlvaEnabled = host.rlvaEnabled.value,
                rlva = session.rlva,
            ),
        )
    }

    /**
     * Policy-filtered nearby avatar list for UI, search, MCP, and companion consumers.
     * Raw [app.linkpoint.core.ViewerSession.nearby] stays intact for protocol and rendering state.
     */
    override val visibleNearby: StateFlow<List<NearbyAvatar>> by lazy {
        combine(
            session.nearby,
            canShowNearby,
        ) { nearby, allowed ->
            RlvaNearbyFilter.filter(nearby = nearby, canShowNearby = allowed)
        }.stateIn(
            scope = rlvaPolicyScope,
            started = SharingStarted.Eagerly,
            initialValue = RlvaNearbyFilter.filter(
                nearby = session.nearby.value,
                canShowNearby = canShowNearby.value,
            ),
        )
    }

    /**
     * Policy-filtered and redacted recent residents list for UI, search, and hub badge consumers.
     * Raw [app.linkpoint.core.ViewerSession.recentPeople] stays intact so lifting RLVa restrictions
     * or disabling Privacy Shield restores full history cleanly.
     */
    override val visibleRecentPeople: StateFlow<List<RecentPerson>> by lazy {
        combine(
            session.recentPeople,
            host.rlvaEnabled,
            session.rlvaRestrictions,
            host.privacyShieldState,
        ) { recent, rlvaOn, _, shield ->
            RlvaPrivacyRedactor.redactRecentPeople(
                people = recent,
                policy = RlvaPrivacyRedactor.resolve(rlvaEnabled = rlvaOn, rlva = session.rlva),
                privacyShieldActive = shield.isActive,
                selfId = session.selfId,
            )
        }.stateIn(
            scope = rlvaPolicyScope,
            started = SharingStarted.Eagerly,
            initialValue = RlvaPrivacyRedactor.redactRecentPeople(
                people = session.recentPeople.value,
                policy = RlvaPrivacyRedactor.resolve(
                    rlvaEnabled = host.rlvaEnabled.value,
                    rlva = session.rlva,
                ),
                privacyShieldActive = host.privacyShieldState.value.isActive,
                selfId = session.selfId,
            ),
        )
    }

    /** Single reactive source of truth for per-group chat mute and timed snooze rules. */
    override val groupChatSilence: StateFlow<GroupChatSilenceState> = _groupChatSilence.asStateFlow()

    /** Single reactive source of truth for structured per-group notification rules. */
    override val groupNotificationRules: StateFlow<GroupNotificationRulesState> = _groupNotificationRules.asStateFlow()

    /** Evaluates whether [groupId] is silenced at [nowMs], lazily pruning expired timed snoozes. */
    override fun isGroupMuted(
        groupId: UUID,
        nowMs: Long,
    ): Boolean = with(host) {
        groupSilenceRule(groupId, nowMs) != null
    }

    /** Returns the active [GroupSilenceRule] for [groupId] at [nowMs], lazily pruning expired timed snoozes. */
    override fun groupSilenceRule(
        groupId: UUID,
        nowMs: Long,
    ): GroupSilenceRule? {
        with(host) {
            val snapshot = _groupNotificationRules.value
            if (!snapshot.hasExpiredSnoozes(nowMs)) {
                return snapshot.activeSilenceRuleFor(groupId, nowMs)
            }
            val pruned = synchronized(groupChatSilenceLock) {
                val current = _groupNotificationRules.value
                if (!current.hasExpiredSnoozes(nowMs)) {
                    current
                } else {
                    val next = current.pruneExpired(nowMs)
                    prefs.saveGroupNotificationRules(next.persisted, nowMs = nowMs)
                    _groupNotificationRules.value = next
                    _groupChatSilence.value = next.toLegacySilenceState(nowMs)
                    next
                }
            }
            return pruned.activeSilenceRuleFor(groupId, nowMs)
        }
    }

    override fun groupNotificationRule(
        groupId: UUID,
        nowMs: Long,
    ): GroupNotificationRule {
        with(host) {
            val snapshot = _groupNotificationRules.value
            if (!snapshot.hasExpiredSnoozes(nowMs)) {
                return snapshot.ruleFor(groupId)
            }
            val pruned = synchronized(groupChatSilenceLock) {
                val current = _groupNotificationRules.value
                if (!current.hasExpiredSnoozes(nowMs)) {
                    current
                } else {
                    val next = current.pruneExpired(nowMs)
                    prefs.saveGroupNotificationRules(next.persisted, nowMs = nowMs)
                    _groupNotificationRules.value = next
                    _groupChatSilence.value = next.toLegacySilenceState(nowMs)
                    next
                }
            }
            return pruned.ruleFor(groupId)
        }
    }

    override fun isGroupUntilRelogSnoozed(groupId: UUID): Boolean = groupId in _groupNotificationRules.value.untilRelog

    override val contacts = MutableStateFlow(prefs.loadContacts())

    override val chatAiDigestEnabled = MutableStateFlow(prefs.chatAiDigestEnabled)

    override val chatAiDigestUnreadThreshold = MutableStateFlow(prefs.chatAiDigestUnreadThreshold)

    override val commuteBriefingController = CommuteBriefingController(
        digestStatesProvider = { with(host) { chatIntelligenceController.digestStates.value } },
        spokenReadout = spokenReadout,
        isPrivacyShieldActive = { with(host) { privacyShieldState.value.isActive } },
        isHideLocationActive = { with(host) { privacyShieldState.value.effectiveHideLocation(rlvaEnabled.value && !session.rlva.canShowLocation()) } },
        stringsProvider = { with(host) { CommuteBriefingStrings.fromContext(app) } },
        sessionEpochProvider = { with(host) { chatIntelligenceController.sessionEpoch.value } },
        isHideNamesActive = { with(host) { rlvaEnabled.value && !session.rlva.canShowNames() } },
    )

    override val groupNoticeDigestCacheStore = GroupNoticeDigestCacheStore(
        rootDir = File(app.filesDir, GroupNoticeDigestCacheStore.DIRECTORY_NAME),
    ).also { groupNoticeDigestCacheStoreRef = it }

    override val groupTitleRegionRuleStore = GroupTitleRegionRuleStore(
        context = app,
        maxTotalBytes = prefs.deviceTierDefaults.groupTitleRegionRulesMaxBytes,
    ).also {
        runtime.groupTitleRegionRuleStoreRef = it
    }

    override val groupTitleRegionCoordinator = GroupTitleRegionCoordinator(
        store = groupTitleRegionRuleStore,
        canSetGroupProvider = { with(host) { !rlvaEnabled.value || session.rlva.canSetGroup() } },
        activeGroupIdProvider = { session.activeGroupId.value },
        groupTitlesProvider = { session.groupTitles.value },
        activateGroupAction = { groupId -> session.activateGroup(groupId) },
        updateGroupTitleAction = { groupId, roleId -> session.updateGroupTitle(groupId, roleId) },
        scope = scope,
        ioDispatcher = persistenceIoDispatcher,
    )

    internal val groupNoticeDigestMemoryLock = Any()
    private var digestScopeGeneration = 0L

    @Volatile
    internal var loadedDigestConnection: ViewerHost.DigestConnectionScope? = null
        private set

    internal fun currentDigestConnectionScope(): ViewerHost.DigestConnectionScope? = with(host) {
        synchronized(groupNoticeDigestMemoryLock) {
            if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) return@synchronized null
            val token = session.groupNoticeDigestConnectionToken() ?: return@synchronized null
            val agent = session.selfId ?: return@synchronized null
            val grid = activeSessionGridKey.trim()
            val name = activeSessionResidentName.trim()
            if (grid.isEmpty() || name.isEmpty() || session.groupNoticeDigestConnectionToken() != token) return@synchronized null
            ViewerHost.DigestConnectionScope(prefs.canonicalAccountScope(grid, name), agent, token, digestScopeGeneration)
        }
    }

    private val _cachedGroupNoticeDigest = MutableStateFlow<GroupNoticeDigestSnapshot?>(null)

    override val cachedGroupNoticeDigest: StateFlow<GroupNoticeDigestSnapshot?> = _cachedGroupNoticeDigest.asStateFlow()

    private val _digestReadNoticeIds = MutableStateFlow<Set<UUID>>(emptySet())

    override val digestReadNoticeIds: StateFlow<Set<UUID>> = _digestReadNoticeIds.asStateFlow()

    internal val _digestAttachmentStates = MutableStateFlow<Map<UUID, NoticeAttachmentState>>(emptyMap())

    override val digestAttachmentStates: StateFlow<Map<UUID, NoticeAttachmentState>> = _digestAttachmentStates.asStateFlow()

    @Volatile
    override var loadedDigestAccountScope: String? = null
        internal set

    override var offlineOutboxStore = OfflineOutboxStore(
        rootDir = File(app.filesDir, "offline_outbox"),
        maxCachedPeersPerAccount = prefs.deviceTierDefaults.offlineOutboxMaxCachedPeersPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.offlineOutboxMaxBytes,
        maxStagedBuildBytes = prefs.deviceTierDefaults.offlineOutboxStagedBuildsMaxBytes,
    ).also { offlineOutboxStoreRef = it }
        set(value) {
            field = value
            offlineOutboxStoreRef = value
        }

    override var offlineOutboxGatewayOverride: OfflineOutboxSyncGateway? = null

    override val pendingOutboxItems = MutableStateFlow<List<OfflineOutboxItem>>(emptyList())

    override val outboxSyncing = MutableStateFlow(false)

    override val outboxSyncNotice = MutableStateFlow<String?>(null)

    internal var outboxLoadJob: Job? = null

    internal var outboxSyncJob: Job? = null

    override val contactSetState = MutableStateFlow(prefs.loadContactSets(runtime.activeAccountKey()))

    override val vipFriendIds = MutableStateFlow(prefs.loadVipFriendIds(runtime.activeAccountKey()))

    override val roleplayPersonaAccountScope: StateFlow<RoleplayPersonaSessionScope?> = roleplayController.accountScope

    override val roleplayPersonas: StateFlow<List<RoleplayPersona>> = roleplayController.roleplayPersonas

    override val activeRoleplayPersonaId: StateFlow<String?> = roleplayController.activeRoleplayPersonaId

    override val roleplayOocMode: StateFlow<Boolean> = roleplayController.roleplayOocMode

    override val roleplayOocStyle: StateFlow<OocBracketStyle> = roleplayController.roleplayOocStyle

    override val roleplaySwitchStatus: StateFlow<String?> = roleplayController.roleplaySwitchStatus

    internal val groupChatHydratedForSession = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Projected nearby avatar nameplate overlay toggle (default on, gated by RLVa). */
    override val showAvatarNameplates = MutableStateFlow(prefs.showAvatarNameplates)

    internal val avatarNameplateSettingsState = ViewerHostNameplateSettingsState(prefs)

    /** Always render friends in full detail even above the global ARC ceiling (default false). */
    override val alwaysShowFriends = MutableStateFlow(prefs.alwaysShowFriends)

    /** Reactive Asset Blacklist snapshot observed by Filament/GLES renderers and AssetBlacklistScreen. */
    override val assetBlacklist: StateFlow<AssetBlacklistSnapshot> = assetBlacklistStore.state

    /** Reactive communication anti-spam preferences synchronized with [griefGuard]. */
    override val antiSpamEnabled = MutableStateFlow(prefs.antiSpamEnabled)

    override val antiSpamEventThreshold = MutableStateFlow(prefs.antiSpamEventThreshold)

    override val antiSpamWindowSeconds = MutableStateFlow(prefs.antiSpamWindowSeconds)

    override val antiSpamNewlineCap = MutableStateFlow(prefs.antiSpamNewlineCap)

    override val antiSpamIncludeOwnObjects = MutableStateFlow(prefs.antiSpamIncludeOwnObjects)

    override val friendPresenceLocalChat = MutableStateFlow(prefs.friendPresenceLocalChat)

    override val friendPresenceHistoryEnabled = MutableStateFlow(prefs.friendPresenceHistoryEnabled)

    override val friendAvailabilityStore = FriendAvailabilityStore(app)

    private val _friendAvailabilityRevision = MutableStateFlow(0L)
    override val friendAvailabilityRevision: StateFlow<Long> = _friendAvailabilityRevision.asStateFlow()

    /** Firestorm-compatible OOC delimiter auto-closing (`((` -> `))`, `[[` -> `]]`) toggle (default on). */
    override val chatAutoCloseOoc = MutableStateFlow(prefs.chatAutoCloseOoc)

    /** Optional compact bottom-bar slot replaced by Groups ("" = default 6-item compact bar). */
    override val compactGroupsSlot = MutableStateFlow(prefs.compactGroupsSlot)

    /** Set when the resident opens a group chat from Groups; the chat screen switches to Groups and starts the session. */
    override val groupTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Set when the resident starts or opens an ad-hoc conference; ChatScreen opens it in Messages. */
    override val conferenceTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** One-shot request to expand the notices panel for a group opened via a group notice notification. */
    override val groupNoticeTarget = MutableStateFlow<UUID?>(null)

    /** In-app group profile inspector opened via a `secondlife:///app/group/<uuid>/about` URI. */
    override val groupInspectorState = MutableStateFlow<UriGroupInspectorState?>(null)

    /** Transient command token for an unsupported `secondlife:///app/<command>` URI notice. */
    override val pendingUnsupportedUriNotice = MutableStateFlow<String?>(null)

    internal var groupInspectorJob: kotlinx.coroutines.Job? = null

    override val mcpTokensMutex = Mutex()

    override val pendingGroupLandNavigation = MutableStateFlow<Pair<Long, UUID>?>(null)

    override val pendingGroupNoticesNavigation = MutableStateFlow<Pair<Long, UUID>?>(null)

    override fun dismissDisconnectNotice() = with(host) {
        dismissDisconnectNoticeImpl()
    }

    private val groupNoticeDigestJobsLock = Any()

    private val pendingGroupNoticeDigestJobsByAccount = HashMap<String, MutableSet<Job>>()

    private fun trackGroupNoticeDigestWriteJob(
        accountScope: String,
        expectedEpoch: GroupNoticeDigestCacheStore.WriteEpoch? = null,
        block: suspend (GroupNoticeDigestCacheStore.WriteEpoch) -> Unit,
    ): Job {
        with(host) {
            val normalizedScope = accountScope.trim()
            val epoch = expectedEpoch ?: groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
            val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                block(epoch)
            }
            synchronized(groupNoticeDigestJobsLock) {
                val _ = pendingGroupNoticeDigestJobsByAccount
                    .getOrPut(normalizedScope) { LinkedHashSet() }
                    .add(job)
            }
            val _ = job.invokeOnCompletion {
                synchronized(groupNoticeDigestJobsLock) {
                    val jobs = pendingGroupNoticeDigestJobsByAccount[normalizedScope]
                    if (jobs != null) {
                        val _ = jobs.remove(job)
                        if (jobs.isEmpty()) {
                            val _ = pendingGroupNoticeDigestJobsByAccount.remove(normalizedScope)
                        }
                    }
                }
            }
            val _ = job.start()
            return job
        }
    }

    internal fun cancelPendingGroupNoticeDigestWritesForAccount(accountScope: String) {
        with(host) {
            val normalizedScope = accountScope.trim()
            if (normalizedScope.isEmpty()) return
            val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
                pendingGroupNoticeDigestJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun cancelPendingGroupNoticeDigestWritesForGrid(gridCacheKey: String) {
        with(host) {
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
                val matchingScopes = pendingGroupNoticeDigestJobsByAccount.keys.filter { scopeKey ->
                    GroupNoticeDigestCacheStore.matchesGrid(scopeKey, safeGrid)
                }
                val collected = ArrayList<Job>()
                for (scopeKey in matchingScopes) {
                    pendingGroupNoticeDigestJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
                }
                collected
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun cancelAllPendingGroupNoticeDigestWrites() {
        with(host) {
            val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
                val collected = ArrayList<Job>()
                for (jobs in pendingGroupNoticeDigestJobsByAccount.values) {
                    collected.addAll(jobs)
                }
                pendingGroupNoticeDigestJobsByAccount.clear()
                collected
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun clearInMemoryGroupNoticeDigest() {
        with(host) {
            synchronized(groupNoticeDigestMemoryLock) {
                digestScopeGeneration++
                this@ViewerHostSocialPresenceDomainImpl.loadedDigestAccountScope = null
                this@ViewerHostSocialPresenceDomainImpl.loadedDigestConnection = null
                _cachedGroupNoticeDigest.value = null
                _digestReadNoticeIds.value = emptySet()
                _digestAttachmentStates.value = emptyMap()
            }
        }
    }

    internal fun clearInMemoryGroupNoticeDigestIfGridMatches(gridCacheKey: String) {
        with(host) {
            synchronized(groupNoticeDigestMemoryLock) {
                val loadedScope = loadedDigestAccountScope ?: return
                if (GroupNoticeDigestCacheStore.matchesGrid(loadedScope, gridCacheKey)) {
                    clearInMemoryGroupNoticeDigest()
                }
            }
        }
    }

    internal fun clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope: String) {
        with(host) {
            val normalizedScope = accountScope.trim()
            synchronized(groupNoticeDigestMemoryLock) {
                if (normalizedScope.isNotEmpty() && loadedDigestAccountScope == normalizedScope) {
                    clearInMemoryGroupNoticeDigest()
                }
            }
        }
    }

    override fun seedLoadedGroupNoticeDigestForTest(
        accountScope: String,
        snapshot: GroupNoticeDigestSnapshot?,
        readNoticeIds: Set<UUID>,
        attachmentStates: Map<UUID, NoticeAttachmentState>,
    ) {
        with(host) {
            synchronized(groupNoticeDigestMemoryLock) {
                this@ViewerHostSocialPresenceDomainImpl.loadedDigestAccountScope = accountScope.trim().takeIf { it.isNotEmpty() }
                this@ViewerHostSocialPresenceDomainImpl.loadedDigestConnection = currentDigestConnectionScope()?.takeIf { it.account == loadedDigestAccountScope }
                _cachedGroupNoticeDigest.value = snapshot
                _digestReadNoticeIds.value = readNoticeIds
                _digestAttachmentStates.value = attachmentStates
            }
        }
    }

    override suspend fun loadGroupNoticeDigestForAccount(accountScope: String) {
        with(host) {
            val normalizedScope = accountScope.trim()
            val connection = synchronized(groupNoticeDigestMemoryLock) {
                val current = currentDigestConnectionScope()
                if (current?.account != normalizedScope) return
                if (loadedDigestConnection != current) clearInMemoryGroupNoticeDigest()
                currentDigestConnectionScope() ?: return
            }
            val loadEpoch = groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
            val snapshot = withContext(Dispatchers.IO) {
                groupNoticeDigestCacheStore.loadDigest(normalizedScope)
            }
            val _ = groupNoticeDigestCacheStore.publishIfEpochCurrent(normalizedScope, loadEpoch) {
                synchronized(groupNoticeDigestMemoryLock) {
                    if (currentDigestConnectionScope() != connection) return@synchronized
                    this@ViewerHostSocialPresenceDomainImpl.loadedDigestAccountScope = normalizedScope
                    this@ViewerHostSocialPresenceDomainImpl.loadedDigestConnection = connection
                    val visible = filterDigestSnapshotForMembership(snapshot)
                    _cachedGroupNoticeDigest.value = visible
                    if (visible != null) {
                        _digestReadNoticeIds.update { cur -> cur + visible.readNoticeUuidSet() }
                        _digestAttachmentStates.update { cur ->
                            val merged = LinkedHashMap(visible.attachmentStateMap())
                            merged.putAll(cur)
                            merged
                        }
                    }
                }
            }
        }
    }

    private fun filterDigestSnapshotForMembership(snapshot: GroupNoticeDigestSnapshot?): GroupNoticeDigestSnapshot? = with(host) {
        snapshot?.forEligibleGroups(session.groups.value.filter { it.acceptNotices }.mapTo(HashSet()) { it.id })
    }

    override fun isDigestSnapshotCurrent(snapshot: GroupNoticeDigestSnapshot?): Boolean = synchronized(groupNoticeDigestMemoryLock) {
        val connection = currentDigestConnectionScope() ?: return@synchronized false
        loadedDigestConnection == connection && _cachedGroupNoticeDigest.value === snapshot
    }

    override fun isDigestNoticeActionAllowed(groupId: UUID, noticeId: UUID): Boolean = with(host) {
        synchronized(groupNoticeDigestMemoryLock) {
            val connection = currentDigestConnectionScope() ?: return@synchronized false
            if (loadedDigestConnection != connection || session.groups.value.none { it.id == groupId && it.acceptNotices }) {
                return@synchronized false
            }
            session.groupNotices.value.any { it.id == noticeId && it.groupId == groupId } ||
                session.groupNoticeSummaries.value[groupId].orEmpty().any { it.noticeId == noticeId } ||
                _cachedGroupNoticeDigest.value?.notices.orEmpty().any {
                    it.noticeId == noticeId.toString() && it.groupId == groupId.toString()
                }
        }
    }

    override fun currentDigestAttachmentNotice(notice: GroupNotice): GroupNotice? = with(host) {
        synchronized(groupNoticeDigestMemoryLock) {
            if (!isDigestNoticeActionAllowed(notice.groupId, notice.id)) return@synchronized null
            // The digest may copy a live row to decorate its group name. Always use the
            // current raw live offer, not that presentation copy, for the protocol action.
            session.groupNotices.value.firstOrNull {
                it.attachmentState == NoticeAttachmentState.AVAILABLE &&
                    it.copy(groupName = notice.groupName) == notice
            }
        }
    }

    override fun markDigestNoticeRead(noticeId: UUID) {
        with(host) {
            synchronized(groupNoticeDigestMemoryLock) {
                val accountScope = currentDigestConnectionScope()?.account ?: return
                if (loadedDigestConnection != currentDigestConnectionScope()) return
                val added = _digestReadNoticeIds.value.none { it == noticeId }
                if (added) {
                    _digestReadNoticeIds.update { it + noticeId }
                }
                val _ = persistGroupNoticeDigestAsync(accountScope = accountScope)
            }
        }
    }

    override fun recordDigestAttachmentState(noticeId: UUID, state: NoticeAttachmentState) {
        with(host) {
            synchronized(groupNoticeDigestMemoryLock) {
                if (state == NoticeAttachmentState.AVAILABLE) return
                val accountScope = currentDigestConnectionScope()?.account ?: return
                if (loadedDigestConnection != currentDigestConnectionScope()) return
                _digestAttachmentStates.update { it + (noticeId to state) }
                val _ = persistGroupNoticeDigestAsync(accountScope = accountScope)
            }
        }
    }

    internal fun persistGroupNoticeDigestAsync(
        accountScope: String?,
        lastRefreshedAtMs: Long?,
        expectedEpoch: GroupNoticeDigestCacheStore.WriteEpoch?,
        delayMs: Long,
    ): Job? {
        with(host) {
            val normalizedScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val connection = synchronized(groupNoticeDigestMemoryLock) {
                val current = currentDigestConnectionScope()
                if (current != null) {
                    if (normalizedScope != current.account || loadedDigestConnection != current) return null
                } else if (loadedDigestAccountScope != normalizedScope) {
                    return null
                }
                current
            }
            val capturedEpoch = expectedEpoch ?: groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
            val eligibleIds = session.groups.value.filter { it.acceptNotices }.mapTo(HashSet()) { it.id }
            val live = session.groupNotices.value.filter { it.groupId in eligibleIds }
            val summaries = session.groupNoticeSummaries.value.filterKeys { it in eligibleIds }
            val groupNames = buildMap {
                session.knownGroupNames.value.forEach { (id, name) ->
                    if (name.isNotBlank() && name != "—") put(id, name)
                }
                session.groups.value.forEach { g ->
                    if (g.name.isNotBlank() && g.name != "—") put(g.id, g.name)
                }
            }
            val readIds = _digestReadNoticeIds.value
            val attachmentStates = _digestAttachmentStates.value
            return trackGroupNoticeDigestWriteJob(normalizedScope, capturedEpoch) { epoch ->
                if (delayMs > 0L) {
                    delay(delayMs)
                }
                if (!currentCoroutineContext().isActive) return@trackGroupNoticeDigestWriteJob
                if (session.state.value != ConnectionState.CONNECTED) return@trackGroupNoticeDigestWriteJob
                if (connection != null && currentDigestConnectionScope() != connection) return@trackGroupNoticeDigestWriteJob
                if (resolveActiveAccountScopeOrNull()?.trim() != normalizedScope) return@trackGroupNoticeDigestWriteJob
                if (groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope) != epoch) {
                    return@trackGroupNoticeDigestWriteJob
                }
                val saved = groupNoticeDigestCacheStore.saveDigest(
                    accountScope = normalizedScope,
                    liveNotices = live,
                    archivedByGroup = summaries,
                    groupNames = groupNames,
                    readNoticeIds = readIds,
                    attachmentStates = attachmentStates,
                    lastRefreshedAtMs = lastRefreshedAtMs,
                    expectedEpoch = epoch,
                )
                if (saved && currentCoroutineContext().isActive) {
                    val snapshot = groupNoticeDigestCacheStore.loadDigest(normalizedScope)
                    val context = currentCoroutineContext()
                    val _ = groupNoticeDigestCacheStore.publishIfEpochCurrent(normalizedScope, epoch) {
                        synchronized(groupNoticeDigestMemoryLock) {
                            if (context.isActive &&
                                session.state.value == ConnectionState.CONNECTED &&
                                resolveActiveAccountScopeOrNull()?.trim() == normalizedScope &&
                                loadedDigestAccountScope == normalizedScope &&
                                (connection == null || loadedDigestConnection == connection)
                            ) {
                                _cachedGroupNoticeDigest.value = filterDigestSnapshotForMembership(snapshot)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Persists incoming group notices to the chat log store (always active when chat logging is
     * enabled, regardless of foreground or Do Not Disturb state) and forwards them to
     * [backgroundNotifications].
     */
    internal fun startGroupNoticeChatLoggingBridge() = with(host) {
        startGroupNoticeChatLogging()
    }

    private fun startGroupNoticeChatLogging() {
        with(host) {
            val _ = scope.launch(persistenceIoDispatcher) {
                val seenNoticeIds = HashSet<UUID>()
                var firstEmission = true
                session.groupNotices.collect { notices ->
                    firstEmission = persistGroupNoticesBatch(
                        notices = notices,
                        seenNoticeIds = seenNoticeIds,
                        firstEmission = firstEmission,
                        chatLogsEnabled = chatLogsEnabled.value,
                        resolveConnectedScope = ::connectedPersistenceScope,
                        isScopeActive = ::isPersistenceScopeActive,
                        chatLogStore = chatLogStore,
                        onIncomingGroupNotice = backgroundNotifications::onIncomingGroupNotice,
                        restoredNoticeIds = session.reconnectRestoreWatermark.value.restoredNoticeIds,
                    )
                }
            }
        }
    }

    /** Query [friendId]'s live global position (`FindAgent`) and switch to the Map tab. */
    override fun locateFriendOnMap(friendId: UUID) {
        with(host) {
            try {
                session.findFriendOnMap(friendId)
            } catch (_: IllegalStateException) {
                // Session disconnected while tapping Locate on Map; still switch to Map tab.
            }
            requestAppNavigation(tab = "MAP")
        }
    }

    override fun routePendingShareToGroup(
        groupId: UUID,
        groupName: String,
    ) = with(host) {
        routePendingShareToGroupImpl(groupId = groupId, groupName = groupName)
    }

    /** Enqueues a group chat message into [outboundChatQueue] while reconnecting. */
    override fun enqueueGroupChat(
        groupId: UUID,
        text: String,
        groupName: String?,
    ): QueuedChatMessage? = with(host) {
        enqueueGroupChatImpl(
            groupId = groupId,
            text = text,
            groupName = groupName,
        )
    }

    /** Enqueues an ad-hoc conference chat message into [outboundChatQueue] while reconnecting. */
    override fun enqueueConferenceChat(
        sessionId: UUID,
        text: String,
        conferenceTitle: String?,
    ): QueuedChatMessage? = with(host) {
        enqueueConferenceChatImpl(
            sessionId = sessionId,
            text = text,
            conferenceTitle = conferenceTitle,
        )
    }

    override fun openGroupInspector(groupId: UUID) = with(host) {
        openGroupInspectorImpl(groupId)
    }

    override fun dismissGroupInspector() {
        with(host) {
            groupInspectorJob?.cancel()
            groupInspectorState.value = null
        }
    }

    override fun consumeUnsupportedUriNotice() {
        with(host) {
            pendingUnsupportedUriNotice.value = null
        }
    }

    override fun toggleMasterMute() {
        with(host) {
            setAudio { it.copy(masterMuted = !it.masterMuted) }
        }
    }

    override fun setCompactGroupsSlot(slotKey: String) {
        with(host) {
            val normalized = slotKey.trim().uppercase()
            prefs.compactGroupsSlot = normalized
            compactGroupsSlot.value = normalized
        }
    }

    override fun setShowAvatarNameplates(enabled: Boolean) = with(host) {
        setShowAvatarNameplatesEnabled(enabled)
    }

    override fun setAlwaysShowFriends(enabled: Boolean) {
        with(host) {
            prefs.alwaysShowFriends = enabled
            alwaysShowFriends.value = prefs.alwaysShowFriends
        }
    }

    /** Remove an entry from either temporary or permanent blacklist so it restores on the next render frame. */
    override fun removeFromAssetBlacklist(id: UUID): Boolean {
        with(host) {
            val removed = assetBlacklistStore.remove(id)
            if (removed) {
                griefGuard.markSessionExempt(id)
                prefs.saveAssetBlacklist(
                    activeAccountKey(),
                    assetBlacklistStore.state.value.permanentEntries,
                    legacyActiveAccountKey(),
                )
            }
            return removed
        }
    }

    /**
     * Re-adds a previously removed temporary or permanent [entry] (for example from an Undo
     * snackbar), persisting permanent blacklist updates and revoking any session exemption.
     */
    override fun restoreBlacklistEntry(
        entry: AssetBlacklistEntry,
        isPermanent: Boolean,
    ): Boolean {
        with(host) {
            val selfId = session.selfId
            if (!AssetBlacklistStore.isValidTarget(entry.id, selfId)) return false
            val added = if (isPermanent) {
                assetBlacklistStore.addPermanent(entry = entry, selfAvatarId = selfId)
            } else {
                assetBlacklistStore.addTemporary(entry = entry, selfAvatarId = selfId)
            }
            if (added) {
                val _ = griefGuard.revokeSessionExempt(entry.id)
                if (isPermanent) {
                    prefs.saveAssetBlacklist(
                        activeAccountKey(),
                        assetBlacklistStore.state.value.permanentEntries,
                        legacyActiveAccountKey(),
                    )
                }
            }
            return added
        }
    }

    override fun setFriendPresenceLocalChat(on: Boolean) {
        with(host) {
            prefs.friendPresenceLocalChat = on
            friendPresenceLocalChat.value = on
        }
    }

    override fun setFriendPresenceHistoryEnabled(on: Boolean) {
        with(host) {
            prefs.friendPresenceHistoryEnabled = on
            friendPresenceHistoryEnabled.value = on
            if (!on) {
                friendAvailabilityStore.clearAll()
                _friendAvailabilityRevision.update { it + 1L }
            }
        }
    }

    override fun clearFriendPresenceHistory() {
        friendAvailabilityStore.clearAll()
        _friendAvailabilityRevision.update { it + 1L }
    }

    override fun loadFriendAvailabilityForGrid(gridScope: String): Map<UUID, FriendPresenceProfile> {
        if (!friendPresenceHistoryEnabled.value) return emptyMap()
        val effectiveScope = gridScope.trim().ifEmpty { host.activeGridCacheKey.value }
        return friendAvailabilityStore.loadForGrid(effectiveScope)
    }

    override fun recordFriendPresenceOnline(
        gridScope: String,
        friendIds: Collection<UUID>,
        timestampMs: Long,
    ) {
        if (!friendPresenceHistoryEnabled.value || friendIds.isEmpty()) return
        val _ = friendAvailabilityStore.recordOnlineTransitions(
            gridScope = gridScope,
            friendIds = friendIds,
            timestampMs = timestampMs,
        )
        _friendAvailabilityRevision.update { it + 1L }
    }

    override fun setPlayTypingAnimation(on: Boolean) {
        with(host) {
            prefs.playTypingAnimation = on
            playTypingAnimation.value = on
            syncTypingSettingsToSession()
        }
    }

    override fun setSendLocalTypingIndicators(on: Boolean) {
        with(host) {
            prefs.sendLocalTypingIndicators = on
            sendLocalTypingIndicators.value = on
            syncTypingSettingsToSession()
        }
    }

    override fun setSendImTypingIndicators(on: Boolean) {
        with(host) {
            prefs.sendImTypingIndicators = on
            sendImTypingIndicators.value = on
            syncTypingSettingsToSession()
        }
    }

    override fun syncTypingSettingsToSession() {
        with(host) {
            session.updateTypingSettings(
                playTypingAnimation = playTypingAnimation.value,
                sendLocalTypingIndicators = sendLocalTypingIndicators.value,
                sendImTypingIndicators = sendImTypingIndicators.value,
            )
        }
    }

    override fun setChatAutoCloseOoc(on: Boolean) {
        with(host) {
            prefs.chatAutoCloseOoc = on
            chatAutoCloseOoc.value = on
            syncChatOutboundOptionsToSession()
        }
    }

    override fun setRoleplayOocMode(enabled: Boolean) {
        with(host) {
            roleplayController.setOocMode(enabled)
        }
    }

    override fun setRoleplayOocStyle(style: OocBracketStyle) {
        with(host) {
            roleplayController.setOocStyle(style)
        }
    }

    override fun loadRoleplayPersonasForAvatar(avatarId: UUID) {
        with(host) {
            roleplayController.loadPersonasForAvatar(avatarId)
        }
    }

    override fun saveRoleplayPersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope?) {
        with(host) {
            roleplayController.savePersona(persona, expected)
        }
    }

    override fun deleteRoleplayPersona(personaId: String, expected: RoleplayPersonaSessionScope?) {
        with(host) {
            roleplayController.deletePersona(personaId, expected)
        }
    }

    override fun activateRoleplayPersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope?) {
        with(host) {
            val _ = roleplayController.activatePersona(persona, expected)
        }
    }

    override fun saveContact(c: Contact) {
        with(host) {
            val list = contacts.value.filterNot { it.id == c.id } + c
            contacts.value = list
            prefs.saveContacts(list)
        }
    }

    override fun deleteContact(id: String) {
        with(host) {
            val list = contacts.value.filterNot { it.id == id }
            contacts.value = list
            prefs.saveContacts(list)
        }
    }

    // ---- Presence (Online / Away / Busy & Auto-Response) ---------------------------------------
    override fun setPresenceStatus(status: PresenceStatus) = with(host) {
        setPresenceStatusImpl(status)
    }

    override fun reloadVipFriendIds() = with(host) {
        reloadVipFriendIdsImpl()
    }

    override fun setVipFriend(friendId: UUID, isVip: Boolean) = with(host) {
        setVipFriendImpl(friendId, isVip)
    }

    override fun toggleVipFriend(friendId: UUID) = with(host) {
        toggleVipFriendImpl(friendId)
    }

    /** Re-reads presence auto-reply defaults from [prefs] after an in-app or system locale change. */
    internal fun refreshPresenceConfigForLocale(refreshContext: Context) = with(host) {
        refreshPresenceConfigForLocaleImpl(refreshContext)
    }

    override fun setAutoResponseEnabled(enabled: Boolean) = with(host) {
        setAutoResponseEnabledImpl(enabled)
    }

    internal fun updateFriendTeleportPolicy(
        autoAcceptFriendTp: Boolean,
        busyExemptFriendsFromTpDecline: Boolean,
    ) = with(host) {
        updateFriendTeleportPolicyImpl(autoAcceptFriendTp, busyExemptFriendsFromTpDecline)
    }

    internal fun updatePresenceSettings(
        awayMessage: String,
        busyMessage: String,
        busyAutoDeclineTp: Boolean,
        busyAutoDeclineInventory: Boolean,
        autoAwayTimeoutSeconds: Int,
        autoAwayOnBackground: Boolean,
        autoResponseEnabled: Boolean,
        autoResponseMessage: String,
        autoResponseNonFriendsEnabled: Boolean,
        autoResponseNonFriendsMessage: String,
        autoResponseMutedEnabled: Boolean,
        autoResponseMutedMessage: String,
        autoAcceptFriendTp: Boolean,
        busyExemptFriendsFromTpDecline: Boolean,
        syncAndroidDndToBusy: Boolean,
        vipFriendsSkipAutoReply: Boolean,
    ) = with(host) {
        updatePresenceSettingsImpl(awayMessage, busyMessage, busyAutoDeclineTp, busyAutoDeclineInventory, autoAwayTimeoutSeconds, autoAwayOnBackground, autoResponseEnabled, autoResponseMessage, autoResponseNonFriendsEnabled, autoResponseNonFriendsMessage, autoResponseMutedEnabled, autoResponseMutedMessage, autoAcceptFriendTp, busyExemptFriendsFromTpDecline, syncAndroidDndToBusy, vipFriendsSkipAutoReply)
    }

    override fun reloadContactSets() = with(host) {
        reloadContactSetsImpl()
    }

    /** Shared cross-surface resolver for Contact Set colors, badges, aliases, and presence alert rules. */
    override fun resolveContactSet(
        residentId: UUID?,
        isBlocked: Boolean,
    ): ResolvedContactSetInfo = with(host) {
        resolveContactSetImpl(residentId, isBlocked)
    }

    internal fun updateContactSetsState(transform: (ContactSetState) -> ContactSetState) = with(host) {
        updateContactSetsStateImpl(transform)
    }

    override fun createContactSet(
        name: String,
        colorArgb: Long,
        notifyPresence: Boolean,
        sortByOnline: Boolean,
        memberIds: Collection<UUID>,
    ) = with(host) {
        createContactSetImpl(name, colorArgb, notifyPresence, sortByOnline, memberIds)
    }

    override fun updateContactSet(
        setId: String,
        name: String,
        colorArgb: Long,
        notifyPresence: Boolean,
        sortByOnline: Boolean,
    ) = with(host) {
        updateContactSetImpl(setId, name, colorArgb, notifyPresence, sortByOnline)
    }

    override fun deleteContactSet(setId: String) = with(host) {
        deleteContactSetImpl(setId)
    }

    override fun setContactSetMembership(
        setId: String,
        residentId: UUID,
        isMember: Boolean,
    ) = with(host) {
        setContactSetMembershipImpl(setId, residentId, isMember)
    }

    override fun setContactSetMembers(
        setId: String,
        memberIds: Collection<UUID>,
    ) = with(host) {
        setContactSetMembersImpl(setId, memberIds)
    }

    override fun setContactAlias(
        residentId: UUID,
        alias: String?,
    ) = with(host) {
        setContactAliasImpl(residentId, alias)
    }

    // ---- On-Device AI Catch-Up Digests & Smart Replies -----------------------------------------
    override fun setChatAiDigestEnabled(enabled: Boolean) = with(host) {
        setChatAiDigestEnabledImpl(enabled)
    }

    override fun setChatAiDigestUnreadThreshold(threshold: Int) = with(host) {
        setChatAiDigestUnreadThresholdImpl(threshold)
    }

    /** Silence group chat alerts, notifications, and unread badges for [groupId] with [duration]. */
    override fun silenceGroup(
        groupId: UUID,
        duration: GroupSilenceDuration,
        nowMs: Long,
    ) = with(host) {
        silenceGroupImpl(groupId, duration, nowMs)
    }

    /** Immediately restore foreground sounds, background notifications, and unread badges for [groupId]. */
    override fun unmuteGroup(
        groupId: UUID,
        nowMs: Long,
    ) = with(host) {
        unmuteGroupImpl(groupId, nowMs)
    }

    override fun updateGroupNotificationRule(
        groupId: UUID,
        rule: GroupNotificationRule,
        nowMs: Long,
    ) = with(host) {
        updateGroupNotificationRuleImpl(groupId, rule, nowMs)
    }

    override fun clearUntilRelogGroupSnoozes() = with(host) {
        clearUntilRelogGroupSnoozesImpl()
    }

    override fun reloadPersistedGroupChatSilence(
        gridScope: String,
        clearUntilRelog: Boolean,
        nowMs: Long,
    ) = with(host) {
        reloadPersistedGroupChatSilenceImpl(gridScope, clearUntilRelog, nowMs)
    }

    /**
     * Permanently blacklist an offending animation source object (or avatar) in [AssetBlacklistStore].
     */
    override fun blacklistAnimationSource(
        sourceObjectId: UUID,
        sourceName: String,
        type: AssetBlacklistType,
    ): Boolean = with(host) {
        derenderPermanent(sourceObjectId, sourceName, type)
    }

    @androidx.annotation.VisibleForTesting
    override fun recordPerformancePaymentNoticesForTesting(notices: List<PaymentNotice>) = with(host) {
        performanceDeckController.onSessionPaymentNoticesChanged(activeAccountKey(), notices)
    }

    override fun clearConnectedOutboxUiState() = with(host) {
        clearConnectedOutboxUiStateImpl()
    }

    override fun loadPendingOutboxOnConnect(accountScope: String) = with(host) {
        loadPendingOutboxOnConnectImpl(accountScope)
    }

    override fun discardPendingOutboxItem(itemId: String) = with(host) {
        discardPendingOutboxItemImpl(itemId)
    }

    override fun updatePendingOutboxImReply(itemId: String, newBody: String): OfflineOutboxResult<OfflineOutboxItem> = with(host) {
        updatePendingOutboxImReplyImpl(itemId, newBody)
    }

    override fun updatePendingOutboxNotecard(
        itemId: String,
        title: String,
        description: String,
        bodyText: String,
    ): OfflineOutboxResult<OfflineOutboxItem> = with(host) {
        updatePendingOutboxNotecardImpl(itemId, title, description, bodyText)
    }

    override fun updatePendingOutboxOutfitMode(itemId: String, replace: Boolean): OfflineOutboxResult<OfflineOutboxItem> = with(host) {
        updatePendingOutboxOutfitModeImpl(itemId, replace)
    }

    override fun updatePendingOutboxStudioBuild(
        itemId: String,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        targetRegionName: String?,
        updateTargetRegion: Boolean,
        allowInPlaceUpdates: Boolean?,
    ): OfflineOutboxResult<OfflineOutboxItem> = with(host) {
        updatePendingOutboxStudioBuildImpl(
            itemId = itemId,
            uploadBundledAssets = uploadBundledAssets,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
            conflictResolution = conflictResolution,
            targetRegionName = targetRegionName,
            updateTargetRegion = updateTargetRegion,
            allowInPlaceUpdates = allowInPlaceUpdates,
        )
    }

    override fun syncApprovedOutboxItems(
        approvedIds: Set<String>,
        onComplete: ((OfflineOutboxSyncReport) -> Unit)?,
    ) = with(host) {
        syncApprovedOutboxItemsImpl(approvedIds, onComplete)
    }

    /** Dismiss any transient notice banner on the active try-on session. */
    override fun dismissTryOnNotice() = with(host) {
        dismissTryOnNoticeImpl()
    }
}
