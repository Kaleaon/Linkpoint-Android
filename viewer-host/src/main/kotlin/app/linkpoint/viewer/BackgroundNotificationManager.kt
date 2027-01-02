package app.linkpoint.viewer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.provider.Settings
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.OutboundChatFlushReport
import app.linkpoint.core.ReconnectRestoreWatermark
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.notifications.DirectReplyRequest
import app.linkpoint.viewer.notifications.DirectReplyTarget
import app.linkpoint.viewer.notifications.MarkAsReadRequest
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/** Deep-link target destinations encoded into background notification [PendingIntent]s. */
enum class NotificationDestination(val wireValue: String) {
    PRIVATE_IM("private_im"),
    CONFERENCE_CHAT("conference_chat"),
    GROUP_CHAT("group_chat"),
    LOCAL_CHAT("local_chat"),
    WORLD_ALERTS("world_alerts"),
    MCP_CONTROL_CENTER("mcp_control_center"),
    ALT_MONITOR("alt_monitor"),
    TRANSACTIONS("transactions"),
    ;

    companion object {
        fun fromWireValue(raw: String?): NotificationDestination? = entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) }
    }
}

/**
 * Deterministic, collision-free notification ID allocator.
 *
 * Reserves fixed IDs for the group summary, local chat, and world alerts well above
 * [ViewerService]'s ongoing foreground notification ID (`1`), and assigns monotonically
 * increasing slot IDs per stable conversation key for private IMs and group chats.
 */
class NotificationIdAllocator {
    private val dynamicIds = LinkedHashMap<String, Int>()
    private var nextDynamicId = DYNAMIC_START_ID

    @Synchronized
    fun idFor(conversationKey: String): Int = when (conversationKey) {
        KEY_SUMMARY -> SUMMARY_NOTIFICATION_ID
        KEY_LOCAL_CHAT -> LOCAL_CHAT_NOTIFICATION_ID
        KEY_WORLD_ALERTS -> WORLD_ALERTS_NOTIFICATION_ID
        KEY_INVENTORY_OFFERS -> INVENTORY_OFFERS_NOTIFICATION_ID
        KEY_LINDEN_SALES -> LINDEN_SALES_NOTIFICATION_ID
        KEY_RADAR_ALERTS -> RADAR_ALERTS_NOTIFICATION_ID
        else -> dynamicIds.getOrPut(conversationKey) { nextDynamicId++ }
    }

    @Synchronized
    fun assignedIdFor(conversationKey: String): Int? = when (conversationKey) {
        KEY_SUMMARY -> SUMMARY_NOTIFICATION_ID
        KEY_LOCAL_CHAT -> LOCAL_CHAT_NOTIFICATION_ID
        KEY_WORLD_ALERTS -> WORLD_ALERTS_NOTIFICATION_ID
        KEY_INVENTORY_OFFERS -> INVENTORY_OFFERS_NOTIFICATION_ID
        KEY_LINDEN_SALES -> LINDEN_SALES_NOTIFICATION_ID
        KEY_RADAR_ALERTS -> RADAR_ALERTS_NOTIFICATION_ID
        else -> dynamicIds[conversationKey]
    }

    @Synchronized
    fun allAssignedIds(): Set<Int> = buildSet {
        add(SUMMARY_NOTIFICATION_ID)
        add(LOCAL_CHAT_NOTIFICATION_ID)
        add(WORLD_ALERTS_NOTIFICATION_ID)
        add(INVENTORY_OFFERS_NOTIFICATION_ID)
        add(LINDEN_SALES_NOTIFICATION_ID)
        add(RADAR_ALERTS_NOTIFICATION_ID)
        addAll(dynamicIds.values)
    }

    @Synchronized
    fun allAssignedIdsExcludingPrefix(excludedPrefix: String): Set<Int> = buildSet {
        add(LOCAL_CHAT_NOTIFICATION_ID)
        add(WORLD_ALERTS_NOTIFICATION_ID)
        add(INVENTORY_OFFERS_NOTIFICATION_ID)
        add(LINDEN_SALES_NOTIFICATION_ID)
        add(RADAR_ALERTS_NOTIFICATION_ID)
        for ((key, id) in dynamicIds) {
            if (!key.startsWith(excludedPrefix)) {
                add(id)
            }
        }
    }

    companion object {
        /** Ongoing [ViewerService] notification ID; never allocated or cancelled here. */
        const val FOREGROUND_SERVICE_NOTIFICATION_ID = 1
        const val SUMMARY_NOTIFICATION_ID = 2000
        const val LOCAL_CHAT_NOTIFICATION_ID = 2001
        const val WORLD_ALERTS_NOTIFICATION_ID = 2002
        const val INVENTORY_OFFERS_NOTIFICATION_ID = 2003
        const val RADAR_ALERTS_NOTIFICATION_ID = 2004
        const val MCP_APPROVAL_NOTIFICATION_ID = 2005
        const val LINDEN_SALES_NOTIFICATION_ID = 2006
        const val DYNAMIC_START_ID = 2100

        const val KEY_SUMMARY = "__summary__"
        const val KEY_LOCAL_CHAT = "local_chat"
        const val KEY_WORLD_ALERTS = "world_alerts"
        const val KEY_INVENTORY_OFFERS = "inventory_offers"
        const val KEY_LINDEN_SALES = "linden_sales"
        const val KEY_RADAR_ALERTS = "radar_alerts"
    }
}

/** Single unread entry retained in an [UnreadConversationSnapshot]. */
data class UnreadLine(
    val text: String,
    val timestampMs: Long,
    val entryKey: String? = null,
    val senderName: String? = null,
    val outgoing: Boolean = false,
    val queued: Boolean = false,
    val queuedClientId: String? = null,
)

/** Immutable snapshot of a conversation's unread state ready for `InboxStyle` or `MessagingStyle` rendering. */
data class UnreadConversationSnapshot(
    val conversationKey: String,
    val notificationId: Int,
    val baseChannel: BackgroundNotificationChannel,
    val deliveryChannel: BackgroundNotificationChannel = baseChannel,
    val title: String,
    val deepLink: NotificationDeepLink,
    val totalUnreadCount: Int,
    val inboxLines: List<String>,
    val latestLine: String,
    val latestTimestampMs: Long,
    val messages: List<UnreadLine> = emptyList(),
    val replyPeerId: UUID? = null,
    val replySessionId: UUID? = null,
    val suppressBubbleNotification: Boolean = false,
    val catchUpSummary: app.linkpoint.core.chat.NotificationCatchUpSummary? = null,
    val burstMessageCount: Int = messages.size,
    val allowReply: Boolean = true,
    val accountScope: String? = null,
)

/** Specification for an account-scoped Android `NotificationChannelGroup` and its high-signal channels. */
data class AccountNotificationGroupSpec(
    val accountScope: String,
    val displayName: String,
    val toneUri: String? = null,
    val useDistinctGroup: Boolean = true,
    val channelRevisions: Map<BackgroundNotificationChannel, Int> = emptyMap(),
)

/** Immutable snapshot of the grouped summary card across all active background conversations. */
data class UnreadSummarySnapshot(
    val notificationId: Int,
    val channel: BackgroundNotificationChannel,
    val totalUnreadCount: Int,
    val conversationCount: Int,
    val inboxLines: List<String>,
    val deepLink: NotificationDeepLink,
)

/**
 * Redacts an [UnreadSummarySnapshot] for Privacy Shield by replacing every inbox line with
 * [redactedBody] and scrubbing any resident/group display name from [UnreadSummarySnapshot.deepLink]
 * while preserving unread counts and routing metadata.
 */
internal fun redactSummarySnapshotForPrivacyShield(
    snapshot: UnreadSummarySnapshot,
    redactedBody: String,
): UnreadSummarySnapshot = snapshot.copy(
    inboxLines = snapshot.inboxLines.map { redactedBody },
    deepLink = if (snapshot.deepLink.displayName != null) {
        snapshot.deepLink.copy(displayName = null)
    } else {
        snapshot.deepLink
    },
)

/** Immutable specification for publishing an Android 11+ Conversation Shortcut and floating chat bubble. */
data class ConversationBubbleSpec(
    val shortcutId: String,
    val displayTitle: String,
    val isGroup: Boolean,
    val deepLink: NotificationDeepLink,
    val desiredHeightDp: Int = ConversationBubblePolicy.DEFAULT_DESIRED_HEIGHT_DP,
)

/** Platform abstraction for registering channels and posting/cancelling notifications (testable on JVM). */
interface BackgroundNotificationPoster {
    fun ensureChannelsRegistered()
    fun ensureChannelsRegistered(contextOverride: Context) {
        ensureChannelsRegistered()
    }
    fun rotateChannel(
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
    ) = Unit
    fun syncAccountNotificationGroups(specs: List<AccountNotificationGroupSpec>) = Unit
    fun rotateAccountChannel(
        accountScope: String,
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
        displayName: String,
    ) = Unit
    fun retireAccountChannels(accountScope: String) = Unit
    fun currentChannelSoundMatches(
        channel: BackgroundNotificationChannel,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean = true
    fun currentAccountChannelSoundMatches(
        accountScope: String,
        channel: BackgroundNotificationChannel,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean = true
    fun canChannelBypassDnd(channel: BackgroundNotificationChannel): Boolean = false
    fun canChannelBypassDnd(
        channel: BackgroundNotificationChannel,
        accountScope: String?,
    ): Boolean = canChannelBypassDnd(channel)
    fun postConversation(
        snapshot: UnreadConversationSnapshot,
        onlyAlertOnce: Boolean = false,
        silent: Boolean = false,
    )
    fun postSummary(snapshot: UnreadSummarySnapshot)
    fun cancel(notificationId: Int)
    fun activeBubbleNotificationIds(): Set<Int> = emptySet()
    fun cancelUnredactedStandaloneDirectReplies(activeConversationIds: Set<Int>) = Unit
    fun postDirectReplySent(request: DirectReplyRequest, senderName: String, timestampMs: Long) = Unit
    fun postDirectReplyQueued(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long,
        snapshot: UnreadConversationSnapshot? = null,
    ) = Unit
    fun postDirectReplyDisconnected(request: DirectReplyRequest) = Unit
    fun postDirectReplyStaleSession(request: DirectReplyRequest) = Unit
    fun postDirectReplyBlocked(request: DirectReplyRequest) = Unit
}

/**
 * Coordinates Lumiya-style channel-separated background notifications, `InboxStyle` unread
 * aggregation, group summaries, deep-link intents, and automatic cancellation.
 */
class BackgroundNotificationManager constructor(
    internal val session: ViewerSession,
    internal val scope: CoroutineScope,
    internal val appInForeground: StateFlow<Boolean>,
    internal val notifyPrivateIm: StateFlow<Boolean>,
    internal val notifyGroupChat: StateFlow<Boolean>,
    internal val notifyLocalChat: StateFlow<Boolean>,
    internal val notifyWorldAlerts: StateFlow<Boolean>,
    internal val poster: BackgroundNotificationPoster,
    val store: UnreadNotificationStore = UnreadNotificationStore(),
    internal val clock: () -> Long = { System.currentTimeMillis() },
    internal val groupChatFlow: StateFlow<Map<UUID, List<GroupChatEntry>>> = session.groupChat,
    internal val groupNoticesFlow: StateFlow<List<GroupNotice>> = session.groupNotices,
    internal val stringsProvider: () -> BackgroundNotificationStrings = { BackgroundNotificationStrings() },
    internal val conferenceChatFlow: StateFlow<Map<UUID, List<ConferenceChatEntry>>> = session.conferenceChat,
    internal val notifyInventoryOffers: StateFlow<Boolean> = MutableStateFlow(true),
    internal val offersFlow: StateFlow<List<PendingOffer>> = session.offers,
    internal val alertCooldownMs: Long = DEFAULT_ALERT_COOLDOWN_MS,
    internal val notifyChatBubbles: StateFlow<Boolean> = MutableStateFlow(true),
    internal val notifyRadarAlerts: StateFlow<Boolean> = MutableStateFlow(false),
    internal val keywordMatcherProvider: () -> KeywordAlertMatcher? = { null },
    internal val mutedIdsProvider: () -> Set<UUID> = { session.mutedIds.value },
    internal val sessionStateFlow: StateFlow<ConnectionState> = session.state,
    internal val scriptTeleportRequestsFlow: kotlinx.coroutines.flow.SharedFlow<app.linkpoint.core.model.ScriptTeleportRequestEvent> =
        session.scriptTeleportRequests,
    internal val experiencePermissionsFlow: StateFlow<List<ExperiencePermissionPrompt>> =
        session.experiencePermissions,
    internal val isGroupMuted: (UUID) -> Boolean = { false },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val ioDispatcherProvider: (() -> CoroutineDispatcher)? = null,
    internal val isPrivacyShieldActive: () -> Boolean = { false },
    internal val canShowNames: () -> Boolean = { true },
    internal val canSendIm: (UUID?) -> Boolean = { true },
    internal val canReceiveIm: (UUID?) -> Boolean = { true },
    internal val canShowLocation: () -> Boolean = { true },
    internal val chatFlow: StateFlow<List<ChatEntry>> = session.chat,
    internal val reconnectRestoreWatermarkFlow: StateFlow<ReconnectRestoreWatermark> =
        session.reconnectRestoreWatermark,
    private val beforeInitialChannelRegistration: (() -> Unit)? = null,
    internal val notifyVipFriendIm: StateFlow<Boolean> = MutableStateFlow(true),
    internal val isVipFriend: (UUID) -> Boolean = { false },
    internal val companionFilterPolicy: CompanionAlertFilterResolver = object : CompanionAlertFilterResolver {
        override fun isDoNotDisturb(accountScope: String): Boolean = session.doNotDisturb.value

        override fun mutedIds(accountScope: String): Set<UUID> = mutedIdsProvider()

        override fun isVipFriend(accountScope: String, senderId: UUID): Boolean = isVipFriend(senderId)

        override fun isGroupMuted(accountScope: String, groupId: UUID, nowMs: Long): Boolean = isGroupMuted(groupId)

        override fun keywordMatcher(accountScope: String): KeywordAlertMatcher? = keywordMatcherProvider()
    },
    internal val paymentNoticesFlow: StateFlow<List<PaymentNotice>> = session.paymentNotices,
    internal val notifyLindenSales: StateFlow<Boolean> = MutableStateFlow(true),
    internal val lindenSalesMinThresholdProvider: () -> Int = { 0 },
    internal val groupNotificationRuleProvider: (UUID) -> GroupNotificationRule = { GroupNotificationRule() },
    internal val isGroupUntilRelogSnoozed: (UUID) -> Boolean = { false },
    internal val localTimeProvider: (Long) -> LocalWallClockTime = { LocalWallClockTime.fromEpochMs(it) },
    internal val selfNameProvider: () -> String? = { session.selfName },
    internal val activeAccountScopeProvider: () -> String? = { null },
    internal val companionNotificationScopeResolver: (String) -> String = { it },
) {
    constructor(
        context: Context,
        session: ViewerSession,
        scope: CoroutineScope,
        appInForeground: StateFlow<Boolean>,
        notifyPrivateIm: StateFlow<Boolean>,
        notifyGroupChat: StateFlow<Boolean>,
        notifyLocalChat: StateFlow<Boolean>,
        notifyInventoryOffers: StateFlow<Boolean>,
        notifyWorldAlerts: StateFlow<Boolean>,
        channelConfigProvider: (BackgroundNotificationChannel) -> BackgroundNotificationChannelConfig = {
            BackgroundNotificationChannelConfig()
        },
        notifyChatBubbles: StateFlow<Boolean> = MutableStateFlow(true),
        notifyRadarAlerts: StateFlow<Boolean> = MutableStateFlow(false),
        keywordMatcherProvider: () -> KeywordAlertMatcher? = { null },
        sessionScopeProvider: () -> ChatSessionScope? = { null },
        isRadarImportanceMigrated: () -> Boolean = { true },
        markRadarImportanceMigrated: () -> Unit = {},
        onChannelRevisionUpdated: (BackgroundNotificationChannel, Int) -> Unit = { _, _ -> },
        onDndOverrideLost: (Set<String>) -> Unit = { lost ->
            val _ = runCatching {
                val _ = NotificationChannelRotationCoordinator.mergeDndOverrideLostChannelIds(
                    prefs = Prefs(context.applicationContext),
                    newlyLostChannelIds = lost,
                )
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }
        },
        isGroupMuted: (UUID) -> Boolean = { false },
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ioDispatcherProvider: (() -> CoroutineDispatcher)? = null,
        isPrivacyShieldActive: () -> Boolean = { false },
        canShowNames: () -> Boolean = { true },
        canSendIm: (UUID?) -> Boolean = { true },
        canReceiveIm: (UUID?) -> Boolean = { true },
        canShowLocation: () -> Boolean = { true },
        beforeInitialChannelRegistration: (() -> Unit)? = null,
        notifyVipFriendIm: StateFlow<Boolean> = MutableStateFlow(true),
        isVipFriend: (UUID) -> Boolean = { false },
        companionFilterPolicy: CompanionAlertFilterResolver = object : CompanionAlertFilterResolver {
            override fun isDoNotDisturb(accountScope: String): Boolean = session.doNotDisturb.value

            override fun mutedIds(accountScope: String): Set<UUID> = session.mutedIds.value

            override fun isVipFriend(accountScope: String, senderId: UUID): Boolean = isVipFriend(senderId)

            override fun isGroupMuted(accountScope: String, groupId: UUID, nowMs: Long): Boolean = isGroupMuted(groupId)

            override fun keywordMatcher(accountScope: String): KeywordAlertMatcher? = keywordMatcherProvider()
        },
        notifyLindenSales: StateFlow<Boolean> = MutableStateFlow(true),
        lindenSalesMinThresholdProvider: () -> Int = { 0 },
        groupNotificationRuleProvider: (UUID) -> GroupNotificationRule = { GroupNotificationRule() },
        isGroupUntilRelogSnoozed: (UUID) -> Boolean = { false },
        localTimeProvider: (Long) -> LocalWallClockTime = { LocalWallClockTime.fromEpochMs(it) },
        selfNameProvider: () -> String? = { session.selfName },
        activeAccountScopeProvider: () -> String? = { null },
        companionNotificationScopeResolver: (String) -> String = { it },
    ) : this(
        session = session,
        scope = scope,
        appInForeground = appInForeground,
        notifyPrivateIm = notifyPrivateIm,
        notifyGroupChat = notifyGroupChat,
        notifyLocalChat = notifyLocalChat,
        notifyWorldAlerts = notifyWorldAlerts,
        poster = AndroidBackgroundNotificationPoster(
            context = context.applicationContext,
            channelConfigProvider = channelConfigProvider,
            isChatBubblesEnabled = { notifyChatBubbles.value },
            sessionScopeProvider = sessionScopeProvider,
            isRadarImportanceMigrated = isRadarImportanceMigrated,
            markRadarImportanceMigrated = markRadarImportanceMigrated,
            onChannelRevisionUpdated = onChannelRevisionUpdated,
            onDndOverrideLost = onDndOverrideLost,
            isPrivacyShieldActive = isPrivacyShieldActive,
            canSendIm = canSendIm,
            activeAccountScopeProvider = activeAccountScopeProvider,
        ),
        stringsProvider = { BackgroundNotificationStrings.fromContext(LocalizedContextProvider.wrap(context.applicationContext)) },
        notifyInventoryOffers = notifyInventoryOffers,
        notifyChatBubbles = notifyChatBubbles,
        notifyRadarAlerts = notifyRadarAlerts,
        keywordMatcherProvider = keywordMatcherProvider,
        isGroupMuted = isGroupMuted,
        ioDispatcher = ioDispatcher,
        ioDispatcherProvider = ioDispatcherProvider,
        isPrivacyShieldActive = isPrivacyShieldActive,
        canShowNames = canShowNames,
        canSendIm = canSendIm,
        canReceiveIm = canReceiveIm,
        canShowLocation = canShowLocation,
        beforeInitialChannelRegistration = beforeInitialChannelRegistration,
        notifyVipFriendIm = notifyVipFriendIm,
        isVipFriend = isVipFriend,
        companionFilterPolicy = companionFilterPolicy,
        notifyLindenSales = notifyLindenSales,
        lindenSalesMinThresholdProvider = lindenSalesMinThresholdProvider,
        groupNotificationRuleProvider = groupNotificationRuleProvider,
        isGroupUntilRelogSnoozed = isGroupUntilRelogSnoozed,
        localTimeProvider = localTimeProvider,
        selfNameProvider = selfNameProvider,
        activeAccountScopeProvider = activeAccountScopeProvider,
        companionNotificationScopeResolver = companionNotificationScopeResolver,
    )

    private data class TrackedQueuedDirectReply(
        val clientId: String,
        val request: DirectReplyRequest,
        val senderName: String,
        val enqueuedAtMs: Long,
    )

    internal data class PendingGroupDigestKey(
        val accountScope: String?,
        val groupId: UUID,
    ) {
        val isCompanion: Boolean
            get() = accountScope != null

        fun conversationKey(): String = if (accountScope != null) {
            companionGroupNoticeKey(accountScope, groupId)
        } else {
            groupChatKey(groupId)
        }

        companion object {
            fun primary(groupId: UUID): PendingGroupDigestKey = PendingGroupDigestKey(
                accountScope = null,
                groupId = groupId,
            )

            fun companion(
                accountScope: String,
                groupId: UUID,
            ): PendingGroupDigestKey = PendingGroupDigestKey(
                accountScope = accountScope,
                groupId = groupId,
            )
        }
    }

    internal data class PendingGroupDigestEntry(
        val groupId: UUID,
        val cleanGroup: String,
        val senderName: String?,
        val lineText: String,
        val timestampMs: Long,
        val deepLink: NotificationDeepLink,
        val entryKey: String? = null,
        val allowReply: Boolean = true,
        val isOpenInBubble: Boolean = false,
        val accountScope: String? = null,
    ) {
        val digestKey: PendingGroupDigestKey
            get() = PendingGroupDigestKey(accountScope = accountScope, groupId = groupId)
    }

    internal data class PendingGroupDigestBucket(
        val firstQueuedAtMs: Long,
        val entries: MutableList<PendingGroupDigestEntry> = ArrayList(),
    )

    internal val pendingGroupDigestsLock = Any()
    internal val pendingGroupDigests = LinkedHashMap<PendingGroupDigestKey, PendingGroupDigestBucket>()
    internal val pendingGroupDigestFlushJobs = HashMap<PendingGroupDigestKey, Job>()

    internal val seenWorldAlertKeys = LinkedHashSet<String>()
    internal val lastAlertTimeByConversation = HashMap<String, Long>()
    private val openBubbleConversationsByToken = LinkedHashMap<Any, String>()
    private val trackedQueuedReplies = LinkedHashMap<String, TrackedQueuedDirectReply>()

    @Volatile
    private var started = false

    @Volatile
    private var initialChannelRegistrationJob: Job? = null
    internal val notificationIpcQueue = SerializedNotificationIpcQueue(
        scope = scope,
        ioDispatcher = ioDispatcher,
        ioDispatcherProvider = ioDispatcherProvider,
    )
    private val foregroundCleanup = ForegroundNotificationCleanupCoordinator(
        ipcQueue = notificationIpcQueue,
        poster = poster,
        store = store,
        openBubbleConversationKeys = ::openBubbleConversationKeys,
        seenWorldAlertKeys = seenWorldAlertKeys,
        lastAlertTimeByConversation = lastAlertTimeByConversation,
        syncSummary = ::syncSummaryNow,
    )

    suspend fun awaitInitialChannelRegistration() {
        initialChannelRegistrationJob?.join()
    }

    suspend fun awaitPendingIpc() = notificationIpcQueue.awaitIdle()

    suspend fun awaitForegroundCleanup() = foregroundCleanup.await()

    suspend fun awaitPendingForegroundCleanup() = foregroundCleanup.await()

    fun ensureChannelsRegistered() {
        poster.ensureChannelsRegistered()
    }

    fun ensureChannelsRegistered(contextOverride: Context) {
        poster.ensureChannelsRegistered(contextOverride)
    }

    /**
     * Rotates the Android `NotificationChannel` for [channel] from [previousRevision] to
     * [newRevision] with [toneUri] so API 26+ devices immediately adopt the new custom tone.
     */
    fun rotateChannelTone(
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
    ) {
        poster.rotateChannel(
            channel = channel,
            previousRevision = previousRevision,
            newRevision = newRevision,
            toneUri = toneUri,
        )
    }

    /** Synchronizes per-account Android `NotificationChannelGroup`s and scoped high-signal channels. */
    fun syncAccountNotificationGroups(specs: List<AccountNotificationGroupSpec>) {
        poster.syncAccountNotificationGroups(specs)
    }

    /** Rotates a single account-scoped high-signal channel to [newRevision] with [toneUri]. */
    fun rotateAccountChannelTone(
        accountScope: String,
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
        displayName: String,
    ) {
        poster.rotateAccountChannel(
            accountScope = accountScope,
            channel = channel,
            previousRevision = previousRevision,
            newRevision = newRevision,
            toneUri = toneUri,
            displayName = displayName,
        )
    }

    /** Retires the Android `NotificationChannelGroup` and scoped channels for a removed account. */
    fun retireAccountNotificationGroup(accountScope: String) {
        poster.retireAccountChannels(accountScope)
    }

    /**
     * Returns `true` when the active Android `NotificationChannel` for [channel] at [revision]
     * already matches the expected sound for [expectedToneUri] (or when OS channel inspection
     * is unavailable).
     */
    fun currentChannelSoundMatches(
        channel: BackgroundNotificationChannel,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean = poster.currentChannelSoundMatches(
        channel = channel,
        revision = revision,
        expectedToneUri = expectedToneUri,
    )

    /**
     * Returns `true` when the active account-scoped Android `NotificationChannel` for [channel]
     * under [accountScope] at [revision] already matches the expected sound for [expectedToneUri]
     * (or when OS channel inspection is unavailable).
     */
    fun currentAccountChannelSoundMatches(
        accountScope: String,
        channel: BackgroundNotificationChannel,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean = poster.currentAccountChannelSoundMatches(
        accountScope = accountScope,
        channel = channel,
        revision = revision,
        expectedToneUri = expectedToneUri,
    )

    /**
     * Returns `true` when Android's live `NotificationChannel` for [channel] (resolved to the
     * active account delivery channel when [accountScope] has a distinct notification group)
     * currently has Do Not Disturb override enabled (`NotificationChannel.canBypassDnd()`).
     */
    fun canChannelBypassDnd(
        channel: BackgroundNotificationChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
        accountScope: String? = activeAccountScopeProvider(),
    ): Boolean = if (accountScope != null) {
        poster.canChannelBypassDnd(channel, accountScope)
    } else {
        poster.canChannelBypassDnd(channel)
    }

    fun isChatBubblesEnabled(): Boolean = notifyChatBubbles.value

    fun start() {
        if (started) return
        started = true
        initialChannelRegistrationJob = scope.launch(ioDispatcher) {
            beforeInitialChannelRegistration?.invoke()
            poster.ensureChannelsRegistered()
        }
        observeChat()
        observeConferenceChat()
        observeGroupChat()
        observeGroupNotices()
        observeOffers()
        observePaymentNotices()
        observeDialogs()
        observeScriptPermissions()
        observeExperiencePermissions()
        observeScriptTeleportRequests()
        observeNotifications()
        observeLogoutForTrackedReplies()
    }

    /**
     * Registers or updates the conversation key currently visible in a [BubbleChatActivity] window
     * using an instance-scoped [token] so multiple bubble windows never overwrite each other.
     */
    fun registerOpenBubbleConversation(token: Any, conversationKey: String) {
        synchronized(openBubbleConversationsByToken) {
            val _ = openBubbleConversationsByToken.put(token, conversationKey)
        }
        if (store.markConversationRead(conversationKey)) {
            notificationIpcQueue.enqueue {
                syncSummaryNow()
            }
        }
    }

    /** Unregisters the active bubble conversation for [token] when its window stops or switches away. */
    fun unregisterOpenBubbleConversation(token: Any) {
        synchronized(openBubbleConversationsByToken) {
            val _ = openBubbleConversationsByToken.remove(token)
        }
    }

    /** Returns `true` when [conversationKey] is actively visible in at least one open bubble window. */
    fun isConversationOpenInBubble(conversationKey: String): Boolean = synchronized(openBubbleConversationsByToken) {
        openBubbleConversationsByToken.values.contains(conversationKey)
    }

    fun openBubbleConversationKeys(): Set<String> = synchronized(openBubbleConversationsByToken) {
        openBubbleConversationsByToken.values.toSet()
    }

    /** Called when [MainActivity.onStart] brings Linkpoint back to the foreground. */
    fun onAppForegrounded() {
        flushOverdueOpenBubbleGroupDigests(clock())
        clearPrimaryPendingGroupDigests()
        foregroundCleanup.schedule()
    }

    /** Called when Linkpoint moves to the background so deferred companion digests flush or reschedule. */
    fun onAppBackgrounded() {
        flushPendingGroupDigests()
    }

    /**
     * Silently refreshes active background notifications and the grouped summary when Privacy
     * Shield activates so any pre-shield plaintext cards in the Android shade are overwritten
     * with redacted copies without re-alerting. When Privacy Shield turns off, already-redacted
     * shade cards remain redacted instead of re-exposing prior plaintext.
     */
    fun onPrivacyShieldStateChanged(active: Boolean) {
        if (!active) return
        notificationIpcQueue.enqueue {
            if (!isPrivacyShieldActive()) return@enqueue
            val snapshots = store.activeConversations()
            // Standalone direct-reply results have no store snapshot to repost. Cancel only
            // marked unredacted results, preserving normal tracked conversation refreshes.
            poster.cancelUnredactedStandaloneDirectReplies(snapshots.mapTo(HashSet()) { it.notificationId })
            if (snapshots.isEmpty()) return@enqueue
            for (snapshot in snapshots) {
                poster.postConversation(snapshot, onlyAlertOnce = true, silent = true)
            }
            syncSummary()
        }
    }

    /**
     * Clears primary-session background notifications while preserving companion alt unread
     * conversations, deduplication keys, alert cooldowns, and [ViewerService] ID `1`.
     */
    fun cancelPrimaryBackgroundNotifications(clearPendingReplies: Boolean = true) {
        foregroundCleanup.cancel()
        clearPrimaryPendingGroupDigests()
        val idsToCancel = store.clearConversationsExcludingPrefix(COMPANION_KEY_PREFIX)
            .filter {
                it != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID &&
                    it != NotificationIdAllocator.SUMMARY_NOTIFICATION_ID
            }
        synchronized(seenWorldAlertKeys) {
            val _ = seenWorldAlertKeys.removeAll { !it.startsWith(COMPANION_KEY_PREFIX) }
        }
        synchronized(lastAlertTimeByConversation) {
            val _ = lastAlertTimeByConversation.keys.removeAll { !it.startsWith(COMPANION_KEY_PREFIX) }
        }
        if (clearPendingReplies) {
            clearTrackedDirectReplies()
        }
        notificationIpcQueue.enqueue {
            for (id in idsToCancel) {
                poster.cancel(id)
            }
            syncSummaryNow()
        }
    }

    /** Called on logout, disconnect, or account switch. Never cancels [ViewerService] ID `1`. */
    fun cancelAllBackgroundNotifications(clearPendingReplies: Boolean = true) {
        foregroundCleanup.cancel()
        clearAllPendingGroupDigests()
        val idsToCancel = store.clearAll()
            .filter { it != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID }
        synchronized(seenWorldAlertKeys) {
            seenWorldAlertKeys.clear()
        }
        synchronized(lastAlertTimeByConversation) {
            lastAlertTimeByConversation.clear()
        }
        if (clearPendingReplies) {
            clearTrackedDirectReplies()
        }
        if (idsToCancel.isNotEmpty()) {
            notificationIpcQueue.enqueue {
                for (id in idsToCancel) {
                    poster.cancel(id)
                }
            }
        }
    }

    fun clearPrivateIm(targetId: UUID) {
        clearConversation(privateImKey(targetId))
    }

    fun clearConferenceChat(sessionId: UUID) {
        clearConversation(conferenceChatKey(sessionId))
    }

    fun clearGroupChat(groupId: UUID) {
        clearPendingGroupDigest(PendingGroupDigestKey.primary(groupId))
        clearConversation(groupChatKey(groupId))
    }

    internal fun clearPendingGroupDigest(groupId: UUID) {
        clearPendingGroupDigest(PendingGroupDigestKey.primary(groupId))
    }

    internal fun clearPendingGroupDigest(key: PendingGroupDigestKey) {
        synchronized(pendingGroupDigestsLock) {
            val _ = pendingGroupDigests.remove(key)
            pendingGroupDigestFlushJobs.remove(key)?.cancel()
        }
    }

    internal fun clearPrimaryPendingGroupDigests() {
        synchronized(pendingGroupDigestsLock) {
            val primaryKeys = pendingGroupDigests.keys.filter { !it.isCompanion }
            for (key in primaryKeys) {
                val _ = pendingGroupDigests.remove(key)
            }
            val primaryJobKeys = pendingGroupDigestFlushJobs.keys.filter { !it.isCompanion }
            for (key in primaryJobKeys) {
                pendingGroupDigestFlushJobs.remove(key)?.cancel()
            }
        }
    }

    internal fun clearPendingCompanionGroupDigests(accountScope: String) {
        synchronized(pendingGroupDigestsLock) {
            val companionKeys = pendingGroupDigests.keys.filter { it.accountScope == accountScope }
            for (key in companionKeys) {
                val _ = pendingGroupDigests.remove(key)
            }
            val companionJobKeys = pendingGroupDigestFlushJobs.keys.filter { it.accountScope == accountScope }
            for (key in companionJobKeys) {
                pendingGroupDigestFlushJobs.remove(key)?.cancel()
            }
        }
    }

    internal fun clearAllPendingGroupDigests() {
        synchronized(pendingGroupDigestsLock) {
            pendingGroupDigests.clear()
            for (job in pendingGroupDigestFlushJobs.values) {
                job.cancel()
            }
            pendingGroupDigestFlushJobs.clear()
        }
    }

    internal fun enqueueGroupDigestEntry(
        entry: PendingGroupDigestEntry,
        rule: GroupNotificationRule,
        nowMs: Long,
    ) {
        val key = entry.digestKey
        val firstQueuedAtMs = synchronized(pendingGroupDigestsLock) {
            val bucket = pendingGroupDigests.getOrPut(key) {
                PendingGroupDigestBucket(firstQueuedAtMs = nowMs)
            }
            val _ = bucket.entries.add(entry)
            bucket.firstQueuedAtMs
        }
        val delayMs = GroupNotificationPolicyEvaluator.computeNextDigestFlushDelayMs(
            rule = rule,
            firstQueuedAtMs = firstQueuedAtMs,
            nowMs = nowMs,
            localTime = localTimeProvider(nowMs),
        )
        if (delayMs <= 0L) {
            flushPendingGroupDigest(key, nowMs)
        } else {
            scheduleGroupDigestFlush(key, delayMs)
        }
    }

    private fun scheduleGroupDigestFlush(key: PendingGroupDigestKey, delayMs: Long) {
        synchronized(pendingGroupDigestsLock) {
            val existing = pendingGroupDigestFlushJobs[key]
            if (existing != null && existing.isActive) return
            pendingGroupDigestFlushJobs[key] = scope.launch {
                delay(delayMs)
                flushPendingGroupDigest(key, clock())
            }
        }
    }

    /**
     * Flushes all pending batched group digests whose digest interval and quiet-hours window
     * have elapsed by [nowMs]. Uses no wake locks; called by scheduled coroutine timers or
     * subsequent eligible events.
     */
    fun flushPendingGroupDigests(nowMs: Long = clock()) {
        val _ = flushPendingGroupDigestsInternal(nowMs)
    }

    /**
     * Flushes all due batched group digests and suspends until [notificationIpcQueue] finishes
     * posting them when at least one bucket drained. Safe to call under bounded wake locks
     * (keepalive heartbeats and Doze exit recovery); performs only a fast lock check and skips
     * [awaitPendingIpc] when no bucket drains.
     */
    suspend fun flushPendingGroupDigestsAndAwaitIpc(nowMs: Long = clock()) {
        if (flushPendingGroupDigestsInternal(nowMs)) {
            awaitPendingIpc()
        }
    }

    private fun flushOverdueOpenBubbleGroupDigests(nowMs: Long) {
        val keys = synchronized(pendingGroupDigestsLock) {
            if (pendingGroupDigests.isEmpty()) return
            pendingGroupDigests.keys.toList()
        }
        for (key in keys) {
            if (isConversationOpenInBubble(key.conversationKey())) {
                val _ = flushPendingGroupDigestInternal(
                    key = key,
                    nowMs = nowMs,
                    allowForegroundOpenBubble = true,
                    rescheduleIfNotDue = false,
                )
            }
        }
    }

    private fun flushPendingGroupDigestsInternal(nowMs: Long): Boolean {
        val keys = synchronized(pendingGroupDigestsLock) {
            if (pendingGroupDigests.isEmpty()) return false
            pendingGroupDigests.keys.toList()
        }
        var anyDrained = false
        for (key in keys) {
            if (flushPendingGroupDigestInternal(key, nowMs)) {
                anyDrained = true
            }
        }
        return anyDrained
    }

    internal fun flushPendingGroupDigest(groupId: UUID, nowMs: Long = clock()) {
        val _ = flushPendingGroupDigestInternal(PendingGroupDigestKey.primary(groupId), nowMs)
    }

    internal fun flushPendingGroupDigest(key: PendingGroupDigestKey, nowMs: Long = clock()) {
        val _ = flushPendingGroupDigestInternal(key, nowMs)
    }

    private fun flushPendingGroupDigestInternal(
        key: PendingGroupDigestKey,
        nowMs: Long,
        allowForegroundOpenBubble: Boolean = false,
        rescheduleIfNotDue: Boolean = true,
    ): Boolean {
        val accountScope = key.accountScope
        val groupId = key.groupId
        if (accountScope == null) {
            when (sessionStateFlow.value) {
                ConnectionState.DISCONNECTED,
                ConnectionState.LOGGING_OUT,
                -> {
                    clearPendingGroupDigest(key)
                    return false
                }

                ConnectionState.CONNECTING,
                ConnectionState.RECONNECTING,
                -> return false

                ConnectionState.CONNECTED -> Unit
            }
        }
        val convoKey = key.conversationKey()
        val currentlyOpenInBubble = isConversationOpenInBubble(convoKey)
        val blockedByForeground = appInForeground.value && !(allowForegroundOpenBubble && currentlyOpenInBubble)
        val doNotDisturb = if (accountScope != null) {
            companionFilterPolicy.isDoNotDisturb(accountScope)
        } else {
            session.doNotDisturb.value
        }
        if (doNotDisturb || !notifyGroupChat.value) {
            clearPendingGroupDigest(key)
            return false
        }
        if (blockedByForeground) {
            if (accountScope == null) {
                clearPendingGroupDigest(key)
            }
            return false
        }
        val rule = if (accountScope != null) {
            companionFilterPolicy.groupNotificationRule(accountScope, groupId, nowMs)
        } else {
            groupNotificationRuleProvider(groupId)
        }
        val isMutedOrSnoozed = if (accountScope != null) {
            companionFilterPolicy.isGroupMuted(accountScope, groupId, nowMs) ||
                groupId in companionFilterPolicy.mutedIds(accountScope) ||
                companionFilterPolicy.isGroupUntilRelogSnoozed(accountScope, groupId) ||
                rule.isSnoozedAt(nowMs) ||
                rule.deliveryMode == GroupNotificationDeliveryMode.MUTED
        } else {
            isGroupMuted(groupId) ||
                groupId in mutedIdsProvider() ||
                isGroupUntilRelogSnoozed(groupId) ||
                rule.isSnoozedAt(nowMs) ||
                rule.deliveryMode == GroupNotificationDeliveryMode.MUTED
        }
        if (isMutedOrSnoozed) {
            clearPendingGroupDigest(key)
            return false
        }
        val drained: List<PendingGroupDigestEntry> = synchronized(pendingGroupDigestsLock) {
            val bucket = pendingGroupDigests[key] ?: return false
            val remainingDelay = GroupNotificationPolicyEvaluator.computeNextDigestFlushDelayMs(
                rule = rule,
                firstQueuedAtMs = bucket.firstQueuedAtMs,
                nowMs = nowMs,
                localTime = localTimeProvider(nowMs),
            )
            if (remainingDelay > 0L) {
                if (rescheduleIfNotDue) {
                    pendingGroupDigestFlushJobs.remove(key)?.cancel()
                    pendingGroupDigestFlushJobs[key] = scope.launch {
                        delay(remainingDelay)
                        flushPendingGroupDigest(key, clock())
                    }
                }
                return false
            }
            val _ = pendingGroupDigests.remove(key)
            pendingGroupDigestFlushJobs.remove(key)?.cancel()
            bucket.entries.toList()
        }
        if (drained.isEmpty()) return false
        val resolvedAccountScope = accountScope?.let(companionNotificationScopeResolver) ?: activeAccountScopeProvider()
        var latestSnapshot: UnreadConversationSnapshot? = null
        var anyOpenInBubble = currentlyOpenInBubble
        for (item in drained) {
            if (item.isOpenInBubble) anyOpenInBubble = true
            val snapshot = store.appendMessage(
                conversationKey = convoKey,
                baseChannel = BackgroundNotificationChannel.GROUP_CHAT,
                deliveryChannel = BackgroundNotificationChannel.GROUP_CHAT,
                title = item.cleanGroup,
                lineText = item.lineText,
                timestampMs = item.timestampMs,
                deepLink = item.deepLink,
                entryKey = item.entryKey,
                senderName = item.senderName,
                countAsUnread = !(item.isOpenInBubble || currentlyOpenInBubble),
                accountScope = resolvedAccountScope,
            )
            if (snapshot != null) {
                latestSnapshot = snapshot
            }
        }
        val finalSnapshot = latestSnapshot ?: return false
        val lastItem = drained.last()
        val postSnapshot = finalSnapshot.copy(
            suppressBubbleNotification = anyOpenInBubble || finalSnapshot.suppressBubbleNotification,
            allowReply = if (accountScope != null) false else lastItem.allowReply,
        )
        postIncomingConversation(
            snapshot = postSnapshot,
            bypassCooldown = true,
            suppressForOpenBubble = anyOpenInBubble,
        )
        syncSummary()
        return true
    }

    fun clearLocalChat() {
        clearConversation(NotificationIdAllocator.KEY_LOCAL_CHAT)
    }

    fun clearWorldAlerts() {
        clearConversation(NotificationIdAllocator.KEY_WORLD_ALERTS)
    }

    fun clearInventoryOffers() {
        clearConversation(NotificationIdAllocator.KEY_INVENTORY_OFFERS)
    }

    fun clearLindenSales() {
        clearConversation(NotificationIdAllocator.KEY_LINDEN_SALES)
    }

    fun clearRadarAlerts() {
        clearConversation(NotificationIdAllocator.KEY_RADAR_ALERTS)
    }

    fun clearConversation(conversationKey: String) {
        clearAlertCooldown(conversationKey)
        val removedId = store.clearConversation(conversationKey) ?: return
        notificationIpcQueue.enqueue {
            if (removedId != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) {
                poster.cancel(removedId)
            }
            syncSummaryNow()
        }
    }

    /**
     * Clears the tracked conversation for a mark-as-read notification broadcast and cancels its
     * notification card, falling back to cancelling [MarkAsReadRequest.notificationId] if the
     * conversation was not tracked in the in-memory unread store.
     */
    fun onDirectReplyMarkedRead(request: MarkAsReadRequest) {
        val key = findConversationKey(request.target, request.notificationId)
        val hadTracked = key != null && store.snapshotFor(key) != null
        if (key != null && hadTracked) {
            clearConversation(key)
        } else if (request.notificationId != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) {
            val notificationId = request.notificationId
            notificationIpcQueue.enqueue {
                poster.cancel(notificationId)
            }
        }
    }

    /**
     * Records an outgoing inline direct reply in the tracked conversation (without inflating unread
     * counts) and re-posts the notification immediately to clear Android's inline reply spinner.
     * Returns `true` if a tracked conversation was updated, `false` otherwise.
     */
    fun onDirectReplySent(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long = clock(),
    ): Boolean {
        val key = findConversationKey(request.target, request.notificationId) ?: return false
        val updated = store.recordOutgoingReply(
            conversationKey = key,
            senderName = senderName,
            text = request.replyText,
            timestampMs = timestampMs,
        ) ?: return false
        notificationIpcQueue.enqueue {
            poster.postConversation(updated, onlyAlertOnce = true)
            syncSummaryNow()
        }
        return true
    }

    /** Clears all tracked queued direct replies silently without posting disconnected error alerts (e.g. on logout). */
    fun clearTrackedDirectReplies() {
        synchronized(trackedQueuedReplies) {
            trackedQueuedReplies.clear()
        }
    }

    /**
     * Atomically extracts tracked direct replies matching [clientIds] (drained from
     * `ViewerHost.outboundChatQueue`), executes [cleanup] (such as clearing all existing
     * background notifications), and then posts disconnected failure alerts for each extracted
     * reply so the alerts are not immediately cancelled by [cleanup].
     */
    fun failTrackedDirectRepliesAfter(
        clientIds: Collection<String>,
        cleanup: () -> Unit,
    ) {
        val failed = synchronized(trackedQueuedReplies) {
            val matched = mutableListOf<TrackedQueuedDirectReply>()
            for (id in clientIds) {
                trackedQueuedReplies.remove(id)?.let { matched += it }
            }
            matched
        }
        cleanup()
        for (entry in failed) {
            onDirectReplyDisconnected(entry.request)
        }
    }

    /**
     * Reconciles an [OutboundChatFlushReport] from `ViewerHost.flushOutboundChatQueueOnConnect`
     * against notification-originated queued replies:
     * - [OutboundChatFlushReport.sentIds]: updates the queued line to sent and refreshes the notification.
     * - [OutboundChatFlushReport.failedIds] / [OutboundChatFlushReport.expiredIds]: posts a disconnected failure alert.
     * - [OutboundChatFlushReport.discardedScopeMismatchIds]: posts a stale-session alert.
     */
    fun onOutboundChatFlushed(
        report: OutboundChatFlushReport,
        timestampMs: Long = clock(),
    ) {
        val sentEntries = removeTrackedReplies(report.sentIds)
        val failedEntries = removeTrackedReplies(report.failedIds) + removeTrackedReplies(report.expiredIds)
        val staleEntries = removeTrackedReplies(report.discardedScopeMismatchIds)
        val _ = removeTrackedReplies(report.discardedRegionMismatchIds)

        for (entry in sentEntries) {
            val key = findConversationKey(entry.request.target)
            val updated = key?.let { store.markQueuedOutgoingReplySent(it, entry.clientId, timestampMs) }
                ?: key?.let {
                    store.recordOutgoingReply(
                        conversationKey = it,
                        senderName = entry.senderName,
                        text = entry.request.replyText,
                        timestampMs = timestampMs,
                    )
                }
            if (updated != null) {
                notificationIpcQueue.enqueue {
                    poster.postConversation(updated, onlyAlertOnce = true)
                    syncSummaryNow()
                }
            } else if (!appInForeground.value) {
                notificationIpcQueue.enqueue {
                    poster.postDirectReplySent(
                        request = entry.request,
                        senderName = entry.senderName,
                        timestampMs = timestampMs,
                    )
                }
            }
        }

        for (entry in failedEntries) {
            removeQueuedLineFromStore(entry.request.target, entry.clientId, repostIfRemaining = false)
            onDirectReplyDisconnected(entry.request)
        }

        for (entry in staleEntries) {
            removeQueuedLineFromStore(entry.request.target, entry.clientId, repostIfRemaining = false)
            onDirectReplyStaleSession(entry.request)
        }
    }

    /**
     * Called when a queued entry in `ViewerHost.outboundChatQueue` is cancelled by the user
     * (e.g. tapping cancel in `ChatScreen`). Removes pending notification tracking cleanly so no
     * false failure alert appears later.
     */
    fun onQueuedDirectReplyCancelled(clientId: String) {
        val removed = synchronized(trackedQueuedReplies) {
            trackedQueuedReplies.remove(clientId)
        } ?: return
        removeQueuedLineFromStore(removed.request.target, clientId, repostIfRemaining = true)
    }

    /**
     * Called when scheduled TTL pruning removes expired entries from `ViewerHost.outboundChatQueue`.
     * Posts a disconnected failure alert for each notification-originated reply that expired.
     */
    fun onQueuedDirectRepliesExpired(clientIds: Collection<String>) {
        val expired = removeTrackedReplies(clientIds)
        for (entry in expired) {
            removeQueuedLineFromStore(entry.request.target, entry.clientId, repostIfRemaining = false)
            onDirectReplyDisconnected(entry.request)
        }
    }

    fun trackedQueuedReplyCount(): Int = synchronized(trackedQueuedReplies) {
        trackedQueuedReplies.size
    }

    private fun removeTrackedReplies(clientIds: Collection<String>): List<TrackedQueuedDirectReply> {
        if (clientIds.isEmpty()) return emptyList()
        return synchronized(trackedQueuedReplies) {
            val matched = mutableListOf<TrackedQueuedDirectReply>()
            for (id in clientIds) {
                trackedQueuedReplies.remove(id)?.let { matched += it }
            }
            matched
        }
    }

    private fun removeQueuedLineFromStore(
        target: DirectReplyTarget,
        clientId: String,
        repostIfRemaining: Boolean,
    ) {
        val key = findConversationKey(target) ?: return
        val (cancelledId, remainingSnapshot) = store.removeQueuedOutgoingReply(key, clientId)
        if (cancelledId != null) {
            notificationIpcQueue.enqueue {
                if (repostIfRemaining && cancelledId != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) {
                    poster.cancel(cancelledId)
                }
                syncSummaryNow()
            }
        } else if (remainingSnapshot != null) {
            notificationIpcQueue.enqueue {
                if (repostIfRemaining) {
                    poster.postConversation(remainingSnapshot, onlyAlertOnce = true)
                }
                syncSummaryNow()
            }
        }
    }

    private fun findConversationKey(
        target: DirectReplyTarget,
        notificationId: Int? = null,
    ): String? {
        if (notificationId == NotificationIdAllocator.LINDEN_SALES_NOTIFICATION_ID &&
            store.snapshotFor(NotificationIdAllocator.KEY_LINDEN_SALES) != null
        ) {
            return NotificationIdAllocator.KEY_LINDEN_SALES
        }
        val primary = target.toConversationKey()
        if (primary != null && store.snapshotFor(primary) != null) return primary
        if (target is DirectReplyTarget.PrivateIm && target.sessionId != null) {
            val sessionKey = privateImKey(target.sessionId)
            if (store.snapshotFor(sessionKey) != null) return sessionKey
        }
        if (target is DirectReplyTarget.PrivateIm && target.peerId != null) {
            val salesSnapshot = store.snapshotFor(NotificationIdAllocator.KEY_LINDEN_SALES)
            if (salesSnapshot != null && salesSnapshot.replyPeerId == target.peerId) {
                return NotificationIdAllocator.KEY_LINDEN_SALES
            }
        }
        return primary
    }

    /**
     * Registers a notification-originated entry queued in `ViewerHost.outboundChatQueue`, appends
     * it to the conversation snapshot with queued status (preserving prior unread history), and
     * re-posts the notification silently so Android clears the inline reply spinner.
     */
    fun onDirectReplyQueued(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long = clock(),
        clientId: String? = null,
    ) {
        if (clientId != null) {
            synchronized(trackedQueuedReplies) {
                trackedQueuedReplies[clientId] = TrackedQueuedDirectReply(
                    clientId = clientId,
                    request = request,
                    senderName = senderName,
                    enqueuedAtMs = timestampMs,
                )
            }
        }
        val key = findConversationKey(request.target, request.notificationId)
        val updatedSnapshot = if (key != null) {
            store.recordOutgoingReply(
                conversationKey = key,
                senderName = senderName,
                text = request.replyText,
                timestampMs = timestampMs,
                queued = true,
                queuedClientId = clientId,
            )
        } else {
            null
        }
        notificationIpcQueue.enqueue {
            if (key != null) {
                syncSummaryNow()
            }
            poster.postDirectReplyQueued(
                request = request,
                senderName = senderName,
                timestampMs = timestampMs,
                snapshot = updatedSnapshot,
            )
        }
    }

    /** Posts a concise failure notification with a tap-to-reconnect deep link when a reply cannot be sent. */
    fun onDirectReplyDisconnected(request: DirectReplyRequest) {
        notificationIpcQueue.enqueue {
            poster.postDirectReplyDisconnected(request)
        }
    }

    /** Posts a concise error notification when a reply targets a previous grid or account session. */
    fun onDirectReplyStaleSession(request: DirectReplyRequest) {
        notificationIpcQueue.enqueue {
            poster.postDirectReplyStaleSession(request)
        }
    }

    /** Posts a concise error notification when Privacy Shield or an RLVa rule blocks a reply. */
    fun onDirectReplyBlocked(request: DirectReplyRequest) {
        notificationIpcQueue.enqueue {
            poster.postDirectReplyBlocked(request)
        }
    }

    fun onIncomingChatEntry(entry: ChatEntry) = onIncomingChatEntryImpl(entry)

    fun onIncomingConferenceMessage(sessionId: UUID, title: String, entry: ConferenceChatEntry) = onIncomingConferenceMessageImpl(sessionId, title, entry)

    fun onIncomingGroupMessage(groupId: UUID, groupName: String, entry: GroupChatEntry) = onIncomingGroupMessageImpl(groupId, groupName, entry)

    fun onIncomingGroupNotice(notice: GroupNotice) = onIncomingGroupNoticeImpl(notice)

    fun onNewInventoryOffer(alertKey: String, summaryLine: String, timestampMs: Long = clock()) = onNewInventoryOfferImpl(alertKey, summaryLine, timestampMs)

    fun onIncomingPaymentNotice(notice: PaymentNotice) {
        val snapshot = appendPrimaryPaymentNotice(notice) ?: return
        postIncomingConversation(snapshot = snapshot)
        syncSummary()
    }

    fun onNewWorldAlert(alertKey: String, summaryLine: String, timestampMs: Long = clock()) = onNewWorldAlertImpl(alertKey, summaryLine, timestampMs)

    fun onRadarPresenceAlert(alertKey: String, summaryLine: String, timestampMs: Long = clock()) = onRadarPresenceAlertImpl(alertKey, summaryLine, timestampMs)

    fun onCompanionIncomingIm(
        accountScope: String,
        companionResidentName: String,
        entry: ChatEntry,
    ) = onCompanionIncomingImImpl(accountScope, companionResidentName, entry)

    fun onCompanionGroupNotice(
        accountScope: String,
        companionResidentName: String,
        notice: GroupNotice,
    ) = onCompanionGroupNoticeImpl(accountScope, companionResidentName, notice)

    fun onCompanionInventoryOffer(
        accountScope: String,
        companionResidentName: String,
        offer: PendingOffer.InventoryOffer,
        timestampMs: Long = clock(),
    ) = onCompanionInventoryOfferImpl(accountScope, companionResidentName, offer, timestampMs)

    fun onCompanionPaymentNotice(
        accountScope: String,
        companionResidentName: String,
        notice: PaymentNotice,
    ) = onCompanionPaymentNoticeImpl(accountScope, companionResidentName, notice)

    fun onCompanionDisconnectAlert(
        accountScope: String,
        companionResidentName: String,
        reason: CompanionDisconnectReason,
        detail: String? = null,
    ) = onCompanionDisconnectAlertImpl(accountScope, companionResidentName, reason, detail)

    fun clearCompanionNotifications(accountScope: String) = clearCompanionNotificationsImpl(accountScope)

    fun onWorldAlertResolved(alertKey: String) = onWorldAlertResolvedImpl(alertKey)

    private fun observePaymentNotices() = launchPaymentNoticeObserver(scope, paymentNoticesFlow, ::onIncomingPaymentNotice)

    companion object {
        const val GROUP_KEY_MESSAGES = "linkpoint_messages"
        const val DEFAULT_ALERT_COOLDOWN_MS = 5_000L

        /** Legacy camelCase channel IDs from the retired parallel chat notification manager. */
        val RETIRED_LEGACY_CHANNEL_IDS: List<String> = listOf(
            "localChat",
            "groupChat",
            "privateIM",
        )

        /** Legacy unversioned snake_case channel IDs replaced by versioned `*_vN` channels. */
        val LEGACY_UNVERSIONED_CHANNEL_IDS: List<String> = listOf(
            "private_im",
            "group_chat",
            "local_chat",
            "inventory_offers",
            "world_alerts",
        )

        /** All retired legacy channel IDs deleted once on startup so Android Settings shows only 5 channels. */
        val LEGACY_CHANNEL_IDS: List<String> = RETIRED_LEGACY_CHANNEL_IDS + LEGACY_UNVERSIONED_CHANNEL_IDS

        const val COMPANION_KEY_PREFIX = "companion:"

        fun privateImKey(targetId: UUID): String = "im:$targetId"
        fun conferenceChatKey(sessionId: UUID): String = "conference:$sessionId"
        fun groupChatKey(groupId: UUID): String = "group:$groupId"
        fun companionPrefix(accountScope: String): String = "$COMPANION_KEY_PREFIX$accountScope:"
        fun companionImKey(accountScope: String, targetId: UUID): String = "companion:$accountScope:im:$targetId"
        fun companionImNameKey(accountScope: String, senderName: String): String = "companion:$accountScope:im:name:${senderName.lowercase(Locale.ROOT)}"
        fun companionGroupNoticeKey(accountScope: String, groupId: UUID): String = "companion:$accountScope:group:$groupId"
        fun companionInventoryOfferKey(accountScope: String): String = "companion:$accountScope:inventory_offers"
        fun companionPaymentKey(accountScope: String): String = "companion:$accountScope:payments"
        fun companionStatusKey(accountScope: String): String = "companion:$accountScope:status"

        fun prefixCompanionTitle(companionResidentName: String, title: String): String {
            val cleanResident = companionResidentName.trim()
            if (cleanResident.isEmpty()) return title
            return "[$cleanResident] $title"
        }
        fun conversationKeyFor(deepLink: NotificationDeepLink?): String? {
            val targetId = deepLink?.targetId ?: return null
            return when (deepLink.destination) {
                NotificationDestination.PRIVATE_IM -> privateImKey(targetId)
                NotificationDestination.GROUP_CHAT -> groupChatKey(targetId)
                NotificationDestination.CONFERENCE_CHAT -> conferenceChatKey(targetId)
                else -> null
            }
        }
        fun groupNoticeKey(notice: GroupNotice): String = "notice:${notice.id}"

        fun formatGroupNoticeLine(
            notice: GroupNotice,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String = buildString {
            val subject = notice.subject.trim()
            val body = notice.body.trim().replace('\n', ' ')
            if (subject.isNotEmpty()) append(strings.groupNoticeSubject(subject))
            if (body.isNotEmpty()) {
                if (isNotEmpty()) append(" — ")
                append(body)
            }
            if (isEmpty()) append(strings.groupNoticeEmpty)
        }

        fun offerAlertKey(offer: PendingOffer): String = "offer:${offer.id}"

        fun paymentNoticeAlertKey(notice: PaymentNotice): String = primaryPaymentNoticeAlertKey(notice)

        fun dialogAlertKey(dialog: ScriptDialog): String = "dlg:${dialog.objectId}:${dialog.channel}:${dialog.receivedAt}"

        fun permissionAlertKey(prompt: ScriptPermissionPrompt): String = "perm:${prompt.taskId}:${prompt.itemId}:${prompt.questions}"

        fun experiencePermissionAlertKey(prompt: ExperiencePermissionPrompt): String = "exp_perm:${prompt.experienceId}"

        fun recordAlertKey(record: NotificationRecord): String = when (record.kind) {
            NotificationKind.OFFER -> "offer:${record.referenceId ?: record.id}"

            NotificationKind.SCRIPT_DIALOG -> record.referenceId ?: "notif:${record.id}"

            NotificationKind.SCRIPT_PERMISSION,
            NotificationKind.EXPERIENCE_PERMISSION,
            -> record.referenceId ?: "notif:${record.id}"

            NotificationKind.GROUP_NOTICE -> "notice:${record.referenceId ?: record.id}"

            NotificationKind.SIMULATOR_ALERT,
            NotificationKind.WEB_LINK,
            -> "notif:${record.id}"

            NotificationKind.MISSED_VOICE_CALL -> "missed_call:${record.referenceId ?: record.id}"

            NotificationKind.FRIEND_PRESENCE -> "friend_presence:${record.senderId ?: record.id}"
        }

        fun formatOfferLine(
            offer: PendingOffer,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
            canShowNames: Boolean = true,
            canShowLocation: Boolean = true,
        ): String = formatBackgroundOfferLine(
            offer = offer,
            strings = strings,
            canShowNames = canShowNames,
            canShowLocation = canShowLocation,
        )

        fun formatPaymentNoticeLine(
            notice: PaymentNotice,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
            canShowNames: Boolean = true,
        ): String = formatBackgroundPaymentNoticeLine(notice = notice, strings = strings, canShowNames = canShowNames)

        fun formatDialogLine(
            dialog: ScriptDialog,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String {
            val obj = dialog.objectName.ifBlank { strings.fallbackScriptedObject }
            val msg = dialog.message.trim().replace('\n', ' ').ifBlank { strings.dialogMessageFallback }
            return "$obj: $msg"
        }

        fun formatPermissionLine(
            prompt: ScriptPermissionPrompt,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String {
            val obj = prompt.objectName.ifBlank { strings.fallbackScriptedObject }
            val perms = prompt.permissionLabels.joinToString(", ").ifBlank { strings.permissionFallback }
            return if (prompt.isDebitRequest) {
                strings.permissionDebit(obj, perms)
            } else {
                strings.permissionRequest(obj, perms)
            }
        }

        fun formatExperiencePermissionLine(
            prompt: ExperiencePermissionPrompt,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String {
            val title = prompt.displayTitle.trim().ifBlank { strings.fallbackScriptedObject }
            val detail = prompt.displayDescription.trim().replace('\n', ' ').ifBlank { strings.permissionFallback }
            return strings.permissionRequest(title, detail)
        }

        fun formatNotificationRecordLine(
            record: NotificationRecord,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
            canShowNames: Boolean = true,
            canShowLocation: Boolean = true,
        ): String = PrivacyShieldPolicy.formatNotificationRecordLine(
            record = record,
            hideNames = !canShowNames,
            hideLocation = !canShowLocation,
            anonymousResidentLabel = strings.fallbackResident,
            worldAlertFallback = strings.worldAlertFallback,
            lureFallback = strings.offerLureFallback,
            teleportRequestFallback = strings.offerTeleportRequestFallback,
        )

        fun formatScriptTeleportRequestLine(
            request: app.linkpoint.core.model.ScriptTeleportRequestEvent,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
            locale: Locale = Locale.getDefault(),
            canShowLocation: Boolean = true,
        ): String {
            val obj = request.objectName.trim().ifBlank { strings.fallbackScriptedObject }
            if (!canShowLocation) {
                return strings.offerTeleportRequest(obj, strings.offerTeleportRequestFallback)
            }
            val sim = request.simName.trim().ifBlank { "—" }
            return "${LocaleFormatters.isolateBidi(obj, locale)} ${LocaleFormatters.directionalArrow(locale)} ${LocaleFormatters.isolateBidi(sim, locale)} (${request.x}, ${request.y}, ${request.z})"
        }

        /**
         * Builds an Android intent that opens system notification settings for [channel] at
         * [revision], targeting the account-scoped channel ID when [accountScope] is non-blank
         * and [channel] is account-scoped.
         */
        fun buildChannelSettingsIntent(
            packageName: String,
            channel: BackgroundNotificationChannel,
            revision: Int = 1,
            accountScope: String? = null,
        ): Intent {
            val cleanScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
            val targetChannelId = if (cleanScope != null && channel.isAccountScopedHighSignal) {
                channel.accountScopedChannelId(cleanScope, revision)
            } else {
                channel.versionedChannelId(revision)
            }
            return Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, targetChannelId)
            }
        }
    }
}

/**
 * Registers the five canonical [BackgroundNotificationChannel] entries and deletes retired
 * legacy channel IDs (`localChat`, `groupChat`, `privateIM`) so Android system settings show
 * only the consolidated channels.
 */
fun registerBackgroundChannels(
    createChannel: (BackgroundNotificationChannel) -> Unit,
    deleteLegacyChannel: (String) -> Unit,
) {
    for (ch in BackgroundNotificationChannel.entries) {
        createChannel(ch)
    }
    for (legacyId in BackgroundNotificationManager.RETIRED_LEGACY_CHANNEL_IDS) {
        deleteLegacyChannel(legacyId)
    }
}

fun registerChannelsAndDeleteLegacy(
    deleteChannel: (String) -> Unit,
    createChannel: (BackgroundNotificationChannel, String, String?) -> Unit,
    configProvider: (BackgroundNotificationChannel) -> BackgroundNotificationChannelConfig = {
        BackgroundNotificationChannelConfig()
    },
) {
    for (legacyId in BackgroundNotificationManager.LEGACY_CHANNEL_IDS) {
        try {
            deleteChannel(legacyId)
        } catch (_: Exception) {
            // Ignore OEM NotificationManager failures when cleaning up orphaned legacy channels.
        }
    }
    for (ch in BackgroundNotificationChannel.entries) {
        val cfg = configProvider(ch)
        createChannel(ch, ch.versionedChannelId(cfg.normalizedRevision), cfg.toneUri)
    }
}

/**
 * Normalizes a persisted or picker-supplied notification tone URI into its canonical tri-state
 * representation: `null` for blank or the system default notification URI,
 * [Prefs.NOTIFICATION_TONE_SILENT] for silent, or a trimmed custom URI.
 */
fun normalizeNotificationToneUri(
    toneUri: String?,
    systemDefaultUri: String? = runCatching {
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.toString()
    }.getOrNull(),
): String? {
    val normalized = Prefs.normalizeNotificationToneUri(toneUri) ?: return null
    if (Prefs.isSilentNotificationTone(normalized)) return Prefs.NOTIFICATION_TONE_SILENT
    val normalizedDefault = systemDefaultUri?.trim()?.takeIf { it.isNotEmpty() }
    if (normalizedDefault != null && normalized == normalizedDefault) return null
    return normalized
}

/**
 * Rotates a category's Android `NotificationChannel` to [nextRevision] with [toneUri], creating
 * the new versioned channel before deleting the prior channel ID so no gap exists without a valid
 * channel on API 26+ devices. Returns the newly registered versioned channel ID.
 */
fun rotateVersionedChannel(
    channel: BackgroundNotificationChannel,
    previousRevision: Int,
    nextRevision: Int,
    toneUri: String?,
    deleteChannel: (String) -> Unit,
    createChannel: (BackgroundNotificationChannel, String, String?) -> Unit,
): String {
    val priorId = channel.versionedChannelId(previousRevision)
    val nextId = channel.versionedChannelId(nextRevision)
    createChannel(channel, nextId, toneUri)
    if (priorId != nextId) {
        try {
            deleteChannel(priorId)
        } catch (_: Exception) {
            // Ignore OEM NotificationManager failures when deleting prior channel revision.
        }
    }
    return nextId
}

fun AlertBackgroundChannel.toNotificationChannel(): BackgroundNotificationChannel = when (this) {
    AlertBackgroundChannel.PRIVATE_IM -> BackgroundNotificationChannel.PRIVATE_IM
    AlertBackgroundChannel.VIP_FRIEND_IM -> BackgroundNotificationChannel.VIP_FRIEND_IM
    AlertBackgroundChannel.GROUP_CHAT -> BackgroundNotificationChannel.GROUP_CHAT
    AlertBackgroundChannel.LOCAL_CHAT -> BackgroundNotificationChannel.LOCAL_CHAT
    AlertBackgroundChannel.INVENTORY_OFFERS -> BackgroundNotificationChannel.INVENTORY_OFFERS
    AlertBackgroundChannel.LINDEN_SALES -> BackgroundNotificationChannel.LINDEN_SALES
    AlertBackgroundChannel.WORLD_ALERTS -> BackgroundNotificationChannel.WORLD_ALERTS
    AlertBackgroundChannel.RADAR_ALERTS -> BackgroundNotificationChannel.RADAR_ALERTS
    AlertBackgroundChannel.KEYWORD_ALERTS -> BackgroundNotificationChannel.KEYWORD_ALERTS
    AlertBackgroundChannel.MCP_APPROVALS -> BackgroundNotificationChannel.MCP_APPROVALS
}
