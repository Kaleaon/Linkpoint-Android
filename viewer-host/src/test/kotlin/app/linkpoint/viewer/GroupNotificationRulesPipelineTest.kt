package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.audio.SpokenAlertEvent
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.LocalWallClockTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class GroupNotificationRulesPipelineTest {

    private val managedScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDown() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    private class RecordingPoster : BackgroundNotificationPoster {
        data class PostedCall(
            val snapshot: UnreadConversationSnapshot,
            val onlyAlertOnce: Boolean,
            val silent: Boolean,
        )

        val posted = ArrayList<UnreadConversationSnapshot>()
        val postedCalls = ArrayList<PostedCall>()
        val cancelled = ArrayList<Int>()

        override fun ensureChannelsRegistered() = Unit

        override fun postConversation(
            snapshot: UnreadConversationSnapshot,
            onlyAlertOnce: Boolean,
            silent: Boolean,
        ) {
            val _ = posted.add(snapshot)
            val _ = postedCalls.add(PostedCall(snapshot, onlyAlertOnce, silent))
        }

        override fun postSummary(snapshot: UnreadSummarySnapshot) = Unit

        override fun cancel(notificationId: Int) {
            val _ = cancelled.add(notificationId)
        }
    }

    private fun entry(
        id: Long,
        groupId: UUID,
        fromName: String,
        text: String,
        timestampMs: Long,
    ): GroupChatEntry = GroupChatEntry(
        id = id,
        groupId = groupId,
        fromId = UUID.randomUUID(),
        fromName = fromName,
        text = text,
        outgoing = false,
        timestampMs = timestampMs,
    )

    private fun newManager(
        poster: RecordingPoster,
        rules: Map<UUID, GroupNotificationRule>,
        nowMs: () -> Long,
        localTime: () -> LocalWallClockTime,
        selfName: String = "Alex Resident",
        globalKeywords: KeywordAlertMatcher? = null,
        sessionStateFlow: MutableStateFlow<ConnectionState> = MutableStateFlow(ConnectionState.CONNECTED),
        notifyGroupChat: MutableStateFlow<Boolean> = MutableStateFlow(true),
        appInForeground: MutableStateFlow<Boolean> = MutableStateFlow(false),
        scope: CoroutineScope? = null,
    ): BackgroundNotificationManager {
        val managerScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also {
            val _ = managedScopes.add(it)
        }
        return BackgroundNotificationManager(
            session = ViewerSession(UrlConnectionHttp(), managerScope),
            scope = managerScope,
            appInForeground = appInForeground,
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = notifyGroupChat,
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = nowMs,
            sessionStateFlow = sessionStateFlow,
            ioDispatcher = Dispatchers.Unconfined,
            keywordMatcherProvider = { globalKeywords },
            groupNotificationRuleProvider = { gid: UUID -> rules[gid] ?: GroupNotificationRule() },
            localTimeProvider = { _ -> localTime() },
            selfNameProvider = { selfName },
        )
    }

    @Test
    fun backgroundManagerBatchesDigestMessagesAndFlushesSingleSummary() {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
        )

        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Alice", "First update", currentNowMs))
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(2L, groupId, "Bob", "Second update", currentNowMs + 5_000L))
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(3L, groupId, "Cara", "Third update", currentNowMs + 10_000L))

        // No immediate notifications posted while batching.
        assertTrue(poster.posted.isEmpty())

        // Advance past the 15-minute digest interval and flush.
        currentNowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)

        assertEquals(1, poster.posted.size)
        val snapshot = poster.posted.single()
        assertEquals("Builders Guild", snapshot.title)
        assertEquals(3, snapshot.messages.size)
        assertEquals("First update", snapshot.messages[0].text)
        assertEquals("Third update", snapshot.messages[2].text)

        // Second flush without new messages is a no-op.
        manager.flushPendingGroupDigests(nowMs = currentNowMs + 60_000L)
        assertEquals(1, poster.posted.size)
    }

    @Test
    fun backgroundManagerDefersQuietHoursAllowsBreakthroughAndSuppressesSpam() {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        var wallClock = LocalWallClockTime(minuteOfDay = 23 * 60, dayOfWeek = 1) // Mon 23:00
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
                quietHours = AutomationScheduleWindow(
                    startMinuteOfDay = 22 * 60,
                    endMinuteOfDay = 7 * 60,
                    daysOfWeek = setOf(1, 2, 3, 4, 5),
                ),
                allowMentionsDuringQuietHours = true,
                negativeKeywords = "giveaway",
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { wallClock },
            selfName = "Alex Resident",
        )

        // Spam keyword is dropped completely (never queued, never posted).
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Bot", "Free giveaway now!", currentNowMs))
        assertTrue(poster.posted.isEmpty())

        // Routine message during quiet hours is deferred, not posted immediately.
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(2L, groupId, "Alice", "Goodnight everyone", currentNowMs + 1_000L))
        assertTrue(poster.posted.isEmpty())

        // Explicit avatar mention breaks through quiet hours immediately.
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(3L, groupId, "Bob", "Hey Alex, server restart!", currentNowMs + 2_000L))
        assertEquals(1, poster.posted.size)
        assertEquals("Hey Alex, server restart!", poster.posted.single().messages.last().text)

        // Move past quiet hours end (Tue 07:05) and flush deferred routine message.
        wallClock = LocalWallClockTime(minuteOfDay = 7 * 60 + 5, dayOfWeek = 2)
        currentNowMs += 8L * 60L * 60_000L + 5L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)

        assertEquals(2, poster.posted.size)
        assertTrue(poster.posted.last().messages.any { it.text == "Goodnight everyone" })
        assertTrue(poster.posted.last().messages.none { it.text.contains("giveaway") })
    }

    @Test
    fun foregroundRouterSuppressesChimesAndSpokenAlertsConsistentlyWithPolicy() = runTest {
        val groupId = UUID.randomUUID()
        val groupChat = MutableStateFlow<Map<UUID, List<GroupChatEntry>>>(emptyMap())
        val playedEffects = ArrayList<UiSoundEffect>()
        val spokenEvents = ArrayList<SpokenAlertEvent>()

        val rule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
            positiveKeywords = "deploy",
            negativeKeywords = "raffle",
        )

        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = MutableStateFlow(emptyList()),
            groupChat = groupChat,
            conferenceChat = MutableStateFlow(emptyMap()),
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = MutableStateFlow(emptyList()),
            radarPresenceEvents = MutableSharedFlow(extraBufferCapacity = 4),
            shouldPlayRadarPresenceSound = { false },
            scriptTeleportRequests = MutableSharedFlow(extraBufferCapacity = 4),
            playSound = { effect, _, _, _, _, _ -> val _ = playedEffects.add(effect) },
            onSpokenAlert = { event -> val _ = spokenEvents.add(event) },
            groupNotificationRuleProvider = { gid: UUID -> if (gid == groupId) rule else GroupNotificationRule() },
            localTimeProvider = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            selfNameProvider = { "Alex Resident" },
        )
        router.start()
        runCurrent()

        val e1 = entry(1L, groupId, "Alice", "routine chatter", 1_700_000_000_000L)
        val e2 = entry(2L, groupId, "Alice", "deploy raffle promo", 1_700_000_001_000L)
        val e3 = entry(3L, groupId, "Alice", "deploy starting in 5m", 1_700_000_002_000L)

        // 1. Routine chatter suppressed in MENTIONS_AND_KEYWORDS mode.
        groupChat.value = mapOf(groupId to listOf(e1))
        runCurrent()
        assertTrue(playedEffects.isEmpty())
        assertTrue(spokenEvents.isEmpty())

        // 2. Negative keyword suppresses even when watched keyword is present.
        groupChat.value = mapOf(groupId to listOf(e1, e2))
        runCurrent()
        assertTrue(playedEffects.isEmpty())
        assertTrue(spokenEvents.isEmpty())

        // 3. Clean watched keyword match triggers both critical chime and spoken readout.
        groupChat.value = mapOf(groupId to listOf(e1, e2, e3))
        runCurrent()
        assertEquals(listOf(UiSoundEffect.KEYWORD_ALERT), playedEffects)
        assertEquals(1, spokenEvents.size)
        assertTrue(spokenEvents.single() is SpokenAlertEvent.GroupChat)
    }

    @Test
    fun foregroundRouterEscalatesCriticalGroupNoticesAndSuppressesRoutineAndNegativeKeywordNotices() = runTest {
        val groupId = UUID.randomUUID()
        val groupNotices = MutableStateFlow<List<GroupNotice>>(emptyList())
        data class DispatchedAudio(
            val effect: UiSoundEffect,
            val channel: AlertBackgroundChannel?,
            val bucket: UiSoundCooldownBucket,
        )
        val dispatched = ArrayList<DispatchedAudio>()

        val rule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
            positiveKeywords = "deploy",
            negativeKeywords = "raffle",
        )

        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = MutableStateFlow(emptyList()),
            groupChat = MutableStateFlow(emptyMap()),
            conferenceChat = MutableStateFlow(emptyMap()),
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = groupNotices,
            radarPresenceEvents = MutableSharedFlow(extraBufferCapacity = 4),
            shouldPlayRadarPresenceSound = { false },
            scriptTeleportRequests = MutableSharedFlow(extraBufferCapacity = 4),
            playSound = { effect, _, _, _, channel, bucket ->
                val _ = dispatched.add(DispatchedAudio(effect, channel, bucket))
            },
            groupNotificationRuleProvider = { gid: UUID -> if (gid == groupId) rule else GroupNotificationRule() },
            localTimeProvider = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            selfNameProvider = { "Alex Resident" },
        )
        router.start()
        runCurrent()

        val routine = GroupNotice(
            id = UUID.randomUUID(),
            groupId = groupId,
            groupName = "Builders Guild",
            senderName = "Officer",
            subject = "Weekly Update",
            body = "Nothing urgent today",
            timestampMs = 1_700_000_000_000L,
        )
        val negative = GroupNotice(
            id = UUID.randomUUID(),
            groupId = groupId,
            groupName = "Builders Guild",
            senderName = "Officer",
            subject = "Deploy Raffle",
            body = "Enter our giveaway raffle",
            timestampMs = 1_700_000_001_000L,
        )
        val keywordMatch = GroupNotice(
            id = UUID.randomUUID(),
            groupId = groupId,
            groupName = "Builders Guild",
            senderName = "Officer",
            subject = "Urgent Deploy",
            body = "Region restart in 5m",
            timestampMs = 1_700_000_002_000L,
        )
        val mentionMatch = GroupNotice(
            id = UUID.randomUUID(),
            groupId = groupId,
            groupName = "Builders Guild",
            senderName = "Officer",
            subject = "Maintenance",
            body = "Hey Alex, please review build",
            timestampMs = 1_700_000_003_000L,
        )

        // 1. Routine notice is suppressed in MENTIONS_AND_KEYWORDS mode.
        groupNotices.value = listOf(routine)
        runCurrent()
        assertTrue(dispatched.isEmpty())

        // 2. Negative keyword suppresses even when a positive keyword is present.
        groupNotices.value = listOf(routine, negative)
        runCurrent()
        assertTrue(dispatched.isEmpty())

        // 3. Watched keyword notice escalates to KEYWORD_ALERT on KEYWORD_ALERTS with KEYWORD_ALERT cooldown.
        groupNotices.value = listOf(routine, negative, keywordMatch)
        runCurrent()
        assertEquals(
            listOf(
                DispatchedAudio(
                    effect = UiSoundEffect.KEYWORD_ALERT,
                    channel = AlertBackgroundChannel.KEYWORD_ALERTS,
                    bucket = UiSoundCooldownBucket.KEYWORD_ALERT,
                ),
            ),
            dispatched,
        )

        // 4. Avatar mention notice also escalates to KEYWORD_ALERT.
        groupNotices.value = listOf(routine, negative, keywordMatch, mentionMatch)
        runCurrent()
        assertEquals(2, dispatched.size)
        assertEquals(
            DispatchedAudio(
                effect = UiSoundEffect.KEYWORD_ALERT,
                channel = AlertBackgroundChannel.KEYWORD_ALERTS,
                bucket = UiSoundCooldownBucket.KEYWORD_ALERT,
            ),
            dispatched.last(),
        )
    }

    @Test
    fun backgroundManagerRoutesCriticalGroupNoticeToKeywordAlertsBypassingCooldownAndPreservesDigestQueueing() {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
                positiveKeywords = "deploy",
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
        )

        // 1. Routine group notice in BATCHED_DIGEST mode queues without immediate post.
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Builders Guild",
                senderName = "Alice",
                subject = "Weekly Notes",
                body = "Routine summary",
                timestampMs = currentNowMs,
            ),
        )
        assertTrue(poster.posted.isEmpty())

        // 2. Critical group notice posts immediately on KEYWORD_ALERTS and bypasses cooldown.
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Builders Guild",
                senderName = "Officer",
                subject = "Deploy Now",
                body = "Server update starting",
                timestampMs = currentNowMs + 500L,
            ),
        )
        assertEquals(1, poster.postedCalls.size)
        val firstCritical = poster.postedCalls.single()
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, firstCritical.snapshot.deliveryChannel)
        assertEquals(false, firstCritical.silent)

        // 3. A second critical group notice immediately after still bypasses notification cooldown.
        currentNowMs += 500L
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Builders Guild",
                senderName = "Officer",
                subject = "Deploy Complete",
                body = "Verify services",
                timestampMs = currentNowMs,
            ),
        )
        assertEquals(2, poster.postedCalls.size)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postedCalls.last().snapshot.deliveryChannel)
        assertEquals(false, poster.postedCalls.last().silent)

        // 4. Advancing past the digest interval still flushes the queued routine notice.
        currentNowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)
        assertEquals(3, poster.posted.size)
        assertTrue(poster.posted.last().messages.any { it.text.contains("Weekly Notes") })
    }

    @Test
    fun cancelPrimaryBackgroundNotificationsCancelsPendingGroupDigestsAndTimers() = runTest {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            scope = backgroundScope,
        )

        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Alice", "Queued before disconnect", currentNowMs))
        val digestKey = BackgroundNotificationManager.PendingGroupDigestKey.primary(groupId)
        val scheduledJob = manager.pendingGroupDigestFlushJobs[digestKey]
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))
        assertTrue(scheduledJob != null && scheduledJob.isActive)

        manager.cancelPrimaryBackgroundNotifications()

        assertTrue(manager.pendingGroupDigests.isEmpty())
        assertTrue(manager.pendingGroupDigestFlushJobs.isEmpty())
        assertTrue(scheduledJob!!.isCancelled)

        // Advancing past the digest interval must not post a stale card.
        currentNowMs += 16L * 60_000L
        advanceTimeBy(16L * 60_000L)
        runCurrent()
        manager.flushPendingGroupDigests(nowMs = currentNowMs)
        assertTrue(poster.posted.isEmpty())
    }

    @Test
    fun cancelAllBackgroundNotificationsCancelsPendingGroupDigestsAndTimers() = runTest {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            scope = backgroundScope,
        )

        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Alice", "Queued before account switch", currentNowMs))
        val digestKey = BackgroundNotificationManager.PendingGroupDigestKey.primary(groupId)
        val scheduledJob = manager.pendingGroupDigestFlushJobs[digestKey]
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))
        assertTrue(scheduledJob != null && scheduledJob.isActive)

        manager.cancelAllBackgroundNotifications()

        assertTrue(manager.pendingGroupDigests.isEmpty())
        assertTrue(manager.pendingGroupDigestFlushJobs.isEmpty())
        assertTrue(scheduledJob!!.isCancelled)

        currentNowMs += 16L * 60_000L
        advanceTimeBy(16L * 60_000L)
        runCurrent()
        manager.flushPendingGroupDigests(nowMs = currentNowMs)
        assertTrue(poster.posted.isEmpty())
    }

    @Test
    fun logoutTransitionClearsPendingGroupDigestsViaObserver() = runTest {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val sessionState = MutableStateFlow(ConnectionState.CONNECTED)
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            sessionStateFlow = sessionState,
            scope = backgroundScope,
        )
        manager.start()
        runCurrent()

        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Alice", "Queued before logout", currentNowMs))
        val digestKey = BackgroundNotificationManager.PendingGroupDigestKey.primary(groupId)
        val scheduledJob = manager.pendingGroupDigestFlushJobs[digestKey]
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))
        assertTrue(scheduledJob != null && scheduledJob.isActive)

        sessionState.value = ConnectionState.LOGGING_OUT
        runCurrent()

        assertTrue(manager.pendingGroupDigests.isEmpty())
        assertTrue(manager.pendingGroupDigestFlushJobs.isEmpty())
        assertTrue(scheduledJob!!.isCancelled)

        // Even if the session later reconnects and time advances, nothing stale is posted.
        sessionState.value = ConnectionState.CONNECTED
        currentNowMs += 16L * 60_000L
        advanceTimeBy(16L * 60_000L)
        runCurrent()
        assertTrue(poster.posted.isEmpty())
    }

    @Test
    fun flushPendingGroupDigestClearsBucketWhenDisconnectedOrLoggingOut() {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val sessionState = MutableStateFlow(ConnectionState.CONNECTED)
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            sessionStateFlow = sessionState,
        )

        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Alice", "Queued while connected", currentNowMs))
        val digestKey = BackgroundNotificationManager.PendingGroupDigestKey.primary(groupId)
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))

        sessionState.value = ConnectionState.DISCONNECTED
        currentNowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)

        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.isEmpty())

        // Reconnecting later must not revive the cleared bucket.
        sessionState.value = ConnectionState.CONNECTED
        manager.flushPendingGroupDigests(nowMs = currentNowMs + 60_000L)
        assertTrue(poster.posted.isEmpty())

        // Same cleanup guarantee when flushing directly under LOGGING_OUT.
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(2L, groupId, "Bob", "Queued before logging out", currentNowMs))
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))
        sessionState.value = ConnectionState.LOGGING_OUT
        currentNowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)

        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.isEmpty())
    }

    @Test
    fun flushPendingGroupDigestDefersWhileReconnectingOrConnectingAndFlushesOnConnected() = runTest {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val sessionState = MutableStateFlow(ConnectionState.CONNECTED)
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            sessionStateFlow = sessionState,
            scope = backgroundScope,
        )
        manager.start()
        runCurrent()

        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Alice", "Deferred during reconnect", currentNowMs))
        val digestKey = BackgroundNotificationManager.PendingGroupDigestKey.primary(groupId)
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))

        // Transient reconnect suppresses posting when the digest window elapses without dropping the bucket.
        sessionState.value = ConnectionState.RECONNECTING
        currentNowMs += 16L * 60_000L
        advanceTimeBy(16L * 60_000L)
        runCurrent()

        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))

        // CONNECTING also defers without posting or dropping the bucket.
        sessionState.value = ConnectionState.CONNECTING
        manager.flushPendingGroupDigests(nowMs = currentNowMs)
        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))

        // Transitioning back to CONNECTED triggers a flush of the deferred bucket.
        sessionState.value = ConnectionState.CONNECTED
        runCurrent()

        assertEquals(1, poster.posted.size)
        assertEquals("Deferred during reconnect", poster.posted.single().messages.single().text)
        assertFalse(manager.pendingGroupDigests.containsKey(digestKey))
    }

    @Test
    fun flushPendingGroupDigestClearsBucketUnderDoNotDisturbOrDisabledGroupNotifications() {
        val groupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val notifyGroupChat = MutableStateFlow(true)
        val rules = mapOf(
            groupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            notifyGroupChat = notifyGroupChat,
        )

        // 1. Do Not Disturb clears the pending bucket so turning DND off later does not post stale entries.
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(1L, groupId, "Alice", "Suppressed by DND", currentNowMs))
        val digestKey = BackgroundNotificationManager.PendingGroupDigestKey.primary(groupId)
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))

        manager.session.setDoNotDisturb(true)
        currentNowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)

        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.isEmpty())

        manager.session.setDoNotDisturb(false)
        manager.flushPendingGroupDigests(nowMs = currentNowMs + 60_000L)
        assertTrue(poster.posted.isEmpty())

        // 2. Disabling group chat notifications clears the pending bucket as well.
        manager.onIncomingGroupMessage(groupId, "Builders Guild", entry(2L, groupId, "Bob", "Suppressed by toggle", currentNowMs))
        assertTrue(manager.pendingGroupDigests.containsKey(digestKey))

        notifyGroupChat.value = false
        currentNowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)

        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.isEmpty())

        notifyGroupChat.value = true
        manager.flushPendingGroupDigests(nowMs = currentNowMs + 60_000L)
        assertTrue(poster.posted.isEmpty())
    }

    @Test
    fun flushPendingGroupDigestsAndAwaitIpcFlushesOverdueDigestsUnderDozeClockDriftAndCancelsStaleTimers() = runTest {
        val digestGroupId = UUID.randomUUID()
        val quietGroupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        var wallClock = LocalWallClockTime(minuteOfDay = 23 * 60, dayOfWeek = 1) // Mon 23:00
        val rules = mapOf(
            digestGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
            quietGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
                quietHours = AutomationScheduleWindow(
                    startMinuteOfDay = 22 * 60,
                    endMinuteOfDay = 7 * 60,
                    daysOfWeek = setOf(1, 2, 3, 4, 5),
                ),
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { wallClock },
            scope = backgroundScope,
        )

        manager.onIncomingGroupMessage(digestGroupId, "Builders Guild", entry(1L, digestGroupId, "Alice", "Digest while dozing", currentNowMs))
        manager.onIncomingGroupMessage(quietGroupId, "Night Owls", entry(2L, quietGroupId, "Bob", "Quiet-hours deferred", currentNowMs + 1_000L))
        runCurrent()

        assertTrue(poster.posted.isEmpty())
        val digestTimerJob = requireNotNull(
            manager.pendingGroupDigestFlushJobs[BackgroundNotificationManager.PendingGroupDigestKey.primary(digestGroupId)],
        )
        val quietTimerJob = requireNotNull(
            manager.pendingGroupDigestFlushJobs[BackgroundNotificationManager.PendingGroupDigestKey.primary(quietGroupId)],
        )
        assertTrue(digestTimerJob.isActive)
        assertTrue(quietTimerJob.isActive)

        // Simulate Doze clock drift: wall-clock advances 8h05m past both windows while coroutine
        // virtual time (CLOCK_MONOTONIC) stays frozen at 0ms.
        wallClock = LocalWallClockTime(minuteOfDay = 7 * 60 + 5, dayOfWeek = 2)
        currentNowMs += 8L * 60L * 60_000L + 5L * 60_000L

        manager.flushPendingGroupDigestsAndAwaitIpc(nowMs = currentNowMs)

        assertEquals(2, poster.posted.size)
        assertTrue(poster.posted.any { it.title == "Builders Guild" && it.messages.single().text == "Digest while dozing" })
        assertTrue(poster.posted.any { it.title == "Night Owls" && it.messages.single().text == "Quiet-hours deferred" })
        assertTrue("Expected external flush to cancel stale digest timer job", digestTimerJob.isCancelled)
        assertTrue("Expected external flush to cancel stale quiet-hours timer job", quietTimerJob.isCancelled)
        assertTrue(manager.pendingGroupDigests.isEmpty())
        assertTrue(manager.pendingGroupDigestFlushJobs.isEmpty())

        // Subsequent keepalive tick with empty queue is a fast no-op.
        manager.flushPendingGroupDigestsAndAwaitIpc(nowMs = currentNowMs + 25_000L)
        assertEquals(2, poster.posted.size)
    }

    @Test
    fun onAppForegroundedFlushesOverdueOpenBubbleDigestSilentlyAndClearsNonBubbleDigestQuietly() = runTest {
        val openBubbleGroupId = UUID.randomUUID()
        val nonBubbleGroupId = UUID.randomUUID()
        val poster = RecordingPoster()
        var currentNowMs = 1_700_000_000_000L
        val appInForeground = MutableStateFlow(false)
        val rules = mapOf(
            openBubbleGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
            nonBubbleGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
        )
        val manager = newManager(
            poster = poster,
            rules = rules,
            nowMs = { currentNowMs },
            localTime = { LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) },
            appInForeground = appInForeground,
            scope = backgroundScope,
        )
        val bubbleToken = Any()
        manager.registerOpenBubbleConversation(bubbleToken, BackgroundNotificationManager.groupChatKey(openBubbleGroupId))

        manager.onIncomingGroupMessage(openBubbleGroupId, "Bubble Guild", entry(1L, openBubbleGroupId, "Alice", "Overdue bubble digest", currentNowMs))
        manager.onIncomingGroupMessage(nonBubbleGroupId, "Shade Guild", entry(2L, nonBubbleGroupId, "Bob", "Overdue shade digest", currentNowMs + 1_000L))
        runCurrent()

        assertTrue(poster.posted.isEmpty())
        val openBubbleTimerJob = requireNotNull(
            manager.pendingGroupDigestFlushJobs[BackgroundNotificationManager.PendingGroupDigestKey.primary(openBubbleGroupId)],
        )
        val nonBubbleTimerJob = requireNotNull(
            manager.pendingGroupDigestFlushJobs[BackgroundNotificationManager.PendingGroupDigestKey.primary(nonBubbleGroupId)],
        )

        // Advance wall-clock past the 15m digest window without advancing coroutine virtual time,
        // then bring the app to the foreground (matching ViewerHostRuntime.onAppForegroundChanged).
        currentNowMs += 16L * 60_000L
        appInForeground.value = true
        manager.onAppForegrounded()
        manager.awaitPendingIpc()

        assertEquals(1, poster.postedCalls.size)
        val postedCall = poster.postedCalls.single()
        assertEquals("Bubble Guild", postedCall.snapshot.title)
        assertEquals("Overdue bubble digest", postedCall.snapshot.messages.single().text)
        assertTrue("Open-bubble digest must flush silently", postedCall.silent)
        assertTrue("Open-bubble digest must set onlyAlertOnce", postedCall.onlyAlertOnce)
        assertTrue("Open-bubble digest must suppress bubble re-alert", postedCall.snapshot.suppressBubbleNotification)
        assertEquals(0, postedCall.snapshot.totalUnreadCount)
        assertFalse(
            "Foreground cleanup must preserve the open-bubble notification",
            postedCall.snapshot.notificationId in poster.cancelled,
        )
        assertTrue(openBubbleTimerJob.isCancelled)
        assertTrue(nonBubbleTimerJob.isCancelled)
        assertTrue(manager.pendingGroupDigests.isEmpty())
        assertTrue(manager.pendingGroupDigestFlushJobs.isEmpty())
    }
}
