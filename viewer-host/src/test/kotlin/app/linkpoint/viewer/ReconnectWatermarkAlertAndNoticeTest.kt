package app.linkpoint.viewer

import app.linkpoint.core.ReconnectRestoreWatermark
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.viewer.audio.SpokenAlertEvent
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.ChatLogRecord
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectWatermarkAlertAndNoticeTest {

    private fun imEntry(
        id: Long,
        peerId: UUID,
        text: String,
    ) = ChatEntry(
        id = id,
        kind = ChatKind.IM,
        fromId = peerId,
        fromName = "Alice",
        text = text,
        sessionId = peerId,
        timestampMs = 1_700_000_000_000L + kotlin.math.abs(id),
        isHistorical = false,
    )

    private fun groupEntry(
        id: Long,
        groupId: UUID,
        senderId: UUID,
        text: String,
    ) = GroupChatEntry(
        id = id,
        groupId = groupId,
        fromId = senderId,
        fromName = "Bob",
        text = text,
        timestampMs = 1_700_000_000_000L + kotlin.math.abs(id),
        isHistorical = false,
    )

    private fun conferenceEntry(
        id: Long,
        sessionId: UUID,
        senderId: UUID,
        text: String,
    ) = ConferenceChatEntry(
        id = id,
        sessionId = sessionId,
        fromId = senderId,
        fromName = "Carol",
        text = text,
        timestampMs = 1_700_000_000_000L + kotlin.math.abs(id),
    )

    private fun groupNotice(
        id: UUID,
        groupId: UUID,
        subject: String,
        body: String = "Details",
    ) = GroupNotice(
        id = id,
        groupId = groupId,
        groupName = "Builders",
        senderName = "Dana",
        subject = subject,
        body = body,
        timestampMs = 1_700_000_000_000L,
    )

    @Test
    fun foregroundAlertRouterSuppressesRestoredSnapshotEntriesAndAlertsOnNewMessages() = runTest {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        val restoredNoticeId = UUID.randomUUID()
        val freshNoticeId = UUID.randomUUID()

        val chatFlow = MutableStateFlow<List<ChatEntry>>(emptyList())
        val groupChatFlow = MutableStateFlow<Map<UUID, List<GroupChatEntry>>>(emptyMap())
        val conferenceChatFlow = MutableStateFlow<Map<UUID, List<ConferenceChatEntry>>>(emptyMap())
        val groupNoticesFlow = MutableStateFlow<List<GroupNotice>>(emptyList())
        val watermarkFlow = MutableStateFlow(ReconnectRestoreWatermark.EMPTY)

        val sounded = mutableListOf<UiSoundEffect>()
        val spoken = mutableListOf<SpokenAlertEvent>()

        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = chatFlow,
            groupChat = groupChatFlow,
            conferenceChat = conferenceChatFlow,
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = groupNoticesFlow,
            playSound = { effect, _, _, _, _, _ -> val _ = sounded.add(effect) },
            onSpokenAlert = { event -> val _ = spoken.add(event) },
            reconnectRestoreWatermark = watermarkFlow,
        )
        router.start()
        runCurrent()
        assertTrue(sounded.isEmpty())
        assertTrue(spoken.isEmpty())

        // 1. Pre-disconnect live traffic alerts normally.
        val initialIm = imEntry(10L, peerId, "Pre-disconnect IM")
        val initialGroup = groupEntry(20L, groupId, peerId, "Pre-disconnect group")
        val initialConf = conferenceEntry(30L, confId, peerId, "Pre-disconnect conf")
        val initialNotice = groupNotice(restoredNoticeId, groupId, "Pre-disconnect notice")

        chatFlow.value = listOf(initialIm)
        groupChatFlow.value = mapOf(groupId to listOf(initialGroup))
        conferenceChatFlow.value = mapOf(confId to listOf(initialConf))
        groupNoticesFlow.value = listOf(initialNotice)
        runCurrent()
        assertEquals(4, sounded.size)
        assertEquals(3, spoken.size)

        // 2. Transient disconnect clears all flows and resets watermark.
        sounded.clear()
        spoken.clear()
        watermarkFlow.value = ReconnectRestoreWatermark.EMPTY
        chatFlow.value = emptyList()
        groupChatFlow.value = emptyMap()
        conferenceChatFlow.value = emptyMap()
        groupNoticesFlow.value = emptyList()
        runCurrent()

        // 3. Reconnect publishes watermark BEFORE re-emitting restored snapshot flows.
        watermarkFlow.value = ReconnectRestoreWatermark(
            maxChatId = initialIm.id,
            maxGroupChatIds = mapOf(groupId to initialGroup.id),
            maxConferenceChatIds = mapOf(confId to initialConf.id),
            restoredNoticeIds = setOf(restoredNoticeId),
        )
        chatFlow.value = listOf(initialIm)
        groupChatFlow.value = mapOf(groupId to listOf(initialGroup))
        conferenceChatFlow.value = mapOf(confId to listOf(initialConf))
        groupNoticesFlow.value = listOf(initialNotice)
        runCurrent()

        assertTrue("Restored entries must not replay foreground chimes: $sounded", sounded.isEmpty())
        assertTrue("Restored entries must not replay spoken alerts: $spoken", spoken.isEmpty())

        // 4. Subsequent new items still fire chimes and spoken alerts normally.
        val freshIm = imEntry(11L, peerId, "Post-reconnect IM")
        val freshGroup = groupEntry(21L, groupId, peerId, "Post-reconnect group")
        val freshConf = conferenceEntry(31L, confId, peerId, "Post-reconnect conf")
        val freshNotice = groupNotice(freshNoticeId, groupId, "Post-reconnect notice")

        chatFlow.value = listOf(initialIm, freshIm)
        groupChatFlow.value = mapOf(groupId to listOf(initialGroup, freshGroup))
        conferenceChatFlow.value = mapOf(confId to listOf(initialConf, freshConf))
        groupNoticesFlow.value = listOf(freshNotice, initialNotice)
        runCurrent()

        assertEquals(
            listOf(
                UiSoundEffect.IM_RECEIVED,
                UiSoundEffect.IM_RECEIVED,
                UiSoundEffect.IM_RECEIVED,
                UiSoundEffect.GROUP_NOTICE,
            ),
            sounded,
        )
        assertEquals(3, spoken.size)
        assertEquals(freshIm.id, (spoken[0] as SpokenAlertEvent.Chat).entry.id)
        assertEquals(freshGroup.id, (spoken[1] as SpokenAlertEvent.GroupChat).entry.id)
        assertEquals(freshConf.id, (spoken[2] as SpokenAlertEvent.ConferenceChat).entry.id)
    }

    @Test
    fun foregroundAlertRouterConflatedReconnectEmissionAlertsOnlyForFreshEntries() = runTest {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        val restoredNoticeId = UUID.randomUUID()
        val freshNoticeId = UUID.randomUUID()

        val chatFlow = MutableStateFlow<List<ChatEntry>>(emptyList())
        val groupChatFlow = MutableStateFlow<Map<UUID, List<GroupChatEntry>>>(emptyMap())
        val conferenceChatFlow = MutableStateFlow<Map<UUID, List<ConferenceChatEntry>>>(emptyMap())
        val groupNoticesFlow = MutableStateFlow<List<GroupNotice>>(emptyList())
        val watermarkFlow = MutableStateFlow(ReconnectRestoreWatermark.EMPTY)

        val sounded = mutableListOf<UiSoundEffect>()
        val spoken = mutableListOf<SpokenAlertEvent>()

        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = chatFlow,
            groupChat = groupChatFlow,
            conferenceChat = conferenceChatFlow,
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = groupNoticesFlow,
            playSound = { effect, _, _, _, _, _ -> val _ = sounded.add(effect) },
            onSpokenAlert = { event -> val _ = spoken.add(event) },
            reconnectRestoreWatermark = watermarkFlow,
        )
        router.start()
        runCurrent()

        val restoredIm = imEntry(50L, peerId, "Restored IM")
        val freshIm = imEntry(51L, peerId, "Fresh IM")
        val restoredGroup = groupEntry(60L, groupId, peerId, "Restored group")
        val freshGroup = groupEntry(61L, groupId, peerId, "Fresh group")
        val restoredConf = conferenceEntry(70L, confId, peerId, "Restored conf")
        val freshConf = conferenceEntry(71L, confId, peerId, "Fresh conf")
        val restoredNotice = groupNotice(restoredNoticeId, groupId, "Restored notice")
        val freshNotice = groupNotice(freshNoticeId, groupId, "Fresh notice")

        watermarkFlow.value = ReconnectRestoreWatermark(
            maxChatId = restoredIm.id,
            maxGroupChatIds = mapOf(groupId to restoredGroup.id),
            maxConferenceChatIds = mapOf(confId to restoredConf.id),
            restoredNoticeIds = setOf(restoredNoticeId),
        )
        chatFlow.value = listOf(restoredIm, freshIm)
        groupChatFlow.value = mapOf(groupId to listOf(restoredGroup, freshGroup))
        conferenceChatFlow.value = mapOf(confId to listOf(restoredConf, freshConf))
        groupNoticesFlow.value = listOf(freshNotice, restoredNotice)
        runCurrent()

        assertEquals(4, sounded.size)
        assertEquals(3, spoken.size)
        assertEquals(freshIm.id, (spoken[0] as SpokenAlertEvent.Chat).entry.id)
        assertEquals(freshGroup.id, (spoken[1] as SpokenAlertEvent.GroupChat).entry.id)
        assertEquals(freshConf.id, (spoken[2] as SpokenAlertEvent.ConferenceChat).entry.id)
    }

    @Test
    fun emptyWatermarkDoesNotMaskValidNonReconnectMessagesOrFreshSessionLogin() = runTest {
        val peerId = UUID.randomUUID()
        val chatFlow = MutableStateFlow<List<ChatEntry>>(emptyList())
        val watermarkFlow = MutableStateFlow(ReconnectRestoreWatermark.EMPTY)
        val sounded = mutableListOf<UiSoundEffect>()

        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = chatFlow,
            groupChat = MutableStateFlow(emptyMap()),
            conferenceChat = MutableStateFlow(emptyMap()),
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = MutableStateFlow(emptyList()),
            playSound = { effect, _, _, _, _, _ -> val _ = sounded.add(effect) },
            reconnectRestoreWatermark = watermarkFlow,
        )
        router.start()
        runCurrent()

        // Non-reconnect message with id = -1L (live, isHistorical = false) must not be masked by EMPTY.maxChatId (-1L).
        chatFlow.value = listOf(imEntry(-1L, peerId, "Edge id message"))
        runCurrent()
        assertEquals(1, sounded.size)

        // Simulate disconnect + fresh login where watermark resets to EMPTY and message IDs restart at 1L.
        sounded.clear()
        watermarkFlow.value = ReconnectRestoreWatermark(maxChatId = 100L)
        chatFlow.value = emptyList()
        runCurrent()

        watermarkFlow.value = ReconnectRestoreWatermark.EMPTY
        chatFlow.value = listOf(imEntry(1L, peerId, "Fresh session IM"))
        runCurrent()
        assertEquals(listOf(UiSoundEffect.IM_RECEIVED), sounded)
    }

    @Test
    fun groupNoticeChatLoggingSkipsRestoredNoticesAndLogsAndForwardsNewNotices() = runTest {
        val groupId = UUID.randomUUID()
        val restoredNoticeId = UUID.randomUUID()
        val conflatedFreshNoticeId = UUID.randomUUID()
        val subsequentFreshNoticeId = UUID.randomUUID()

        val groupNoticesFlow = MutableStateFlow<List<GroupNotice>>(emptyList())
        val watermarkFlow = MutableStateFlow(ReconnectRestoreWatermark.EMPTY)
        val loggedRecords = mutableListOf<ChatLogRecord>()
        val backgroundForwarded = mutableListOf<UUID>()

        val _ = backgroundScope.launch {
            collectGroupNoticeChatLogging(
                groupNotices = groupNoticesFlow,
                reconnectRestoreWatermark = watermarkFlow,
                chatLogsEnabled = { true },
                activeAccountKey = { "agni:alice" },
                legacyActiveAccountKey = { null },
                appendChatLog = { _, record, _ -> val _ = loggedRecords.add(record) },
                onIncomingGroupNotice = { notice -> val _ = backgroundForwarded.add(notice.id) },
            )
        }
        runCurrent()

        // 1. Pre-disconnect notice is logged and forwarded once.
        val restoredNotice = groupNotice(restoredNoticeId, groupId, "Restored subject", "Restored body")
        groupNoticesFlow.value = listOf(restoredNotice)
        runCurrent()
        assertEquals(1, loggedRecords.size)
        assertEquals(listOf(restoredNoticeId), backgroundForwarded)

        // 2. Disconnect clears flow and resets watermark.
        loggedRecords.clear()
        backgroundForwarded.clear()
        watermarkFlow.value = ReconnectRestoreWatermark.EMPTY
        groupNoticesFlow.value = emptyList()
        runCurrent()

        // 3. Reconnect restores snapshot notice with watermark -> zero duplicate logs or notifications.
        watermarkFlow.value = ReconnectRestoreWatermark(restoredNoticeIds = setOf(restoredNoticeId))
        groupNoticesFlow.value = listOf(restoredNotice)
        runCurrent()
        assertTrue("Restored notice must not append duplicate chat logs", loggedRecords.isEmpty())
        assertTrue("Restored notice must not trigger duplicate background notifications", backgroundForwarded.isEmpty())

        // 4. Conflated reconnect emission containing both restored and live notice only logs/forwards live notice.
        groupNoticesFlow.value = emptyList()
        runCurrent()
        val conflatedFreshNotice = groupNotice(conflatedFreshNoticeId, groupId, "Live during restore", "Fresh body")
        groupNoticesFlow.value = listOf(conflatedFreshNotice, restoredNotice)
        runCurrent()
        assertEquals(1, loggedRecords.size)
        assertEquals("[Notice] Live during restore — Fresh body", loggedRecords.single().message)
        assertEquals(listOf(conflatedFreshNoticeId), backgroundForwarded)

        // 5. Subsequent post-reconnect notice logs and forwards normally.
        val subsequentNotice = groupNotice(subsequentFreshNoticeId, groupId, "After reconnect", "Later body")
        groupNoticesFlow.value = listOf(subsequentNotice, conflatedFreshNotice, restoredNotice)
        runCurrent()
        assertEquals(2, loggedRecords.size)
        assertEquals(listOf(conflatedFreshNoticeId, subsequentFreshNoticeId), backgroundForwarded)
    }
}
