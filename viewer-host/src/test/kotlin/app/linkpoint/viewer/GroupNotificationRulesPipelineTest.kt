package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.audio.SpokenAlertEvent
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
        val posted = ArrayList<UnreadConversationSnapshot>()
        val cancelled = ArrayList<Int>()

        override fun ensureChannelsRegistered() = Unit

        override fun postConversation(
            snapshot: UnreadConversationSnapshot,
            onlyAlertOnce: Boolean,
            silent: Boolean,
        ) {
            val _ = posted.add(snapshot)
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
        val scheduledJob = manager.pendingGroupDigestFlushJobs[groupId]
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))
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
        val scheduledJob = manager.pendingGroupDigestFlushJobs[groupId]
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))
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
        val scheduledJob = manager.pendingGroupDigestFlushJobs[groupId]
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))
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
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))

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
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))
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
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))

        // Transient reconnect suppresses posting when the digest window elapses without dropping the bucket.
        sessionState.value = ConnectionState.RECONNECTING
        currentNowMs += 16L * 60_000L
        advanceTimeBy(16L * 60_000L)
        runCurrent()

        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))

        // CONNECTING also defers without posting or dropping the bucket.
        sessionState.value = ConnectionState.CONNECTING
        manager.flushPendingGroupDigests(nowMs = currentNowMs)
        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))

        // Transitioning back to CONNECTED triggers a flush of the deferred bucket.
        sessionState.value = ConnectionState.CONNECTED
        runCurrent()

        assertEquals(1, poster.posted.size)
        assertEquals("Deferred during reconnect", poster.posted.single().messages.single().text)
        assertFalse(manager.pendingGroupDigests.containsKey(groupId))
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
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))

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
        assertTrue(manager.pendingGroupDigests.containsKey(groupId))

        notifyGroupChat.value = false
        currentNowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs = currentNowMs)

        assertTrue(poster.posted.isEmpty())
        assertTrue(manager.pendingGroupDigests.isEmpty())

        notifyGroupChat.value = true
        manager.flushPendingGroupDigests(nowMs = currentNowMs + 60_000L)
        assertTrue(poster.posted.isEmpty())
    }
}
