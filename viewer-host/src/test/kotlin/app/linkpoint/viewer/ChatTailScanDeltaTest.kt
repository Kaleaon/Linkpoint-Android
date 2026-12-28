package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class ChatTailScanDeltaTest {

    /**
     * Random-access list wrapper that counts every element read via [get] so tests can
     * deterministically prove O(1) tail-scan complexity independent of CPU clock noise.
     */
    private class CountingList<T>(private val delegate: List<T>) : AbstractList<T>() {
        var getCount: Long = 0L
            private set

        override val size: Int
            get() = delegate.size

        override fun get(index: Int): T {
            getCount++
            return delegate[index]
        }

        override fun equals(other: Any?): Boolean = if (other is CountingList<*>) delegate == other.delegate else delegate == other

        override fun hashCode(): Int = delegate.hashCode()
    }

    private fun chatEntry(
        id: Long,
        kind: ChatKind = ChatKind.LOCAL,
        fromId: UUID? = UUID(1L, id),
        fromName: String = "Resident $id",
        text: String = "Message $id",
        isHistorical: Boolean = id < 0L,
        sessionId: UUID? = if (kind == ChatKind.IM) fromId else null,
    ) = ChatEntry(
        id = id,
        kind = kind,
        fromId = fromId,
        fromName = fromName,
        text = text,
        sessionId = sessionId,
        timestampMs = 1_700_000_000_000L + kotlin.math.abs(id),
        isHistorical = isHistorical,
    )

    private fun groupEntry(
        id: Long,
        groupId: UUID,
        fromId: UUID? = UUID(2L, id),
        isHistorical: Boolean = id < 0L,
    ) = GroupChatEntry(
        id = id,
        groupId = groupId,
        fromId = fromId,
        fromName = "Member $id",
        text = "Group msg $id",
        timestampMs = 1_700_000_000_000L + kotlin.math.abs(id),
        isHistorical = isHistorical,
    )

    private fun conferenceEntry(
        id: Long,
        sessionId: UUID,
        fromId: UUID? = UUID(3L, id),
    ) = ConferenceChatEntry(
        id = id,
        sessionId = sessionId,
        fromId = fromId,
        fromName = "Caller $id",
        text = "Conf msg $id",
        timestampMs = 1_700_000_000_000L + id,
    )

    @Test
    fun latestLiveIdHelpersHandleEmptyHistoricalOnlyMixedAndLiveLists() {
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()

        assertNull(emptyList<ChatEntry>().latestLiveChatId())
        assertNull(emptyList<GroupChatEntry>().latestLiveGroupChatId())
        assertNull(emptyList<ConferenceChatEntry>().latestConferenceChatId())

        val histChats = listOf(chatEntry(-3L), chatEntry(-2L), chatEntry(-1L))
        assertNull(histChats.latestLiveChatId())

        val mixedChats = histChats + listOf(chatEntry(1L), chatEntry(5L))
        assertEquals(5L, mixedChats.latestLiveChatId())

        val histGroups = listOf(groupEntry(-2L, groupId), groupEntry(-1L, groupId))
        assertNull(histGroups.latestLiveGroupChatId())

        val mixedGroups = histGroups + listOf(groupEntry(10L, groupId), groupEntry(14L, groupId))
        assertEquals(14L, mixedGroups.latestLiveGroupChatId())

        val confs = listOf(conferenceEntry(4L, confId), conferenceEntry(9L, confId))
        assertEquals(9L, confs.latestConferenceChatId())
    }

    @Test
    fun forEachNewLiveChatEntryHandlesEmptyHistoricalMixedBurstsAndUnchanged() {
        val seen = mutableListOf<Long>()

        // Empty list leaves watermark unchanged.
        assertEquals(-1L, emptyList<ChatEntry>().forEachNewLiveChatEntry(-1L) { val _ = seen.add(it.id) })
        assertTrue(seen.isEmpty())

        // Historical-only list leaves watermark unchanged and emits nothing.
        val histOnly = listOf(chatEntry(-3L), chatEntry(-2L), chatEntry(-1L))
        assertEquals(-1L, histOnly.forEachNewLiveChatEntry(-1L) { val _ = seen.add(it.id) })
        assertTrue(seen.isEmpty())

        // Mixed historical + multi-message live burst emits live entries in ascending order.
        val mixedBurst = histOnly + listOf(chatEntry(1L), chatEntry(2L), chatEntry(3L))
        val watermark1 = mixedBurst.forEachNewLiveChatEntry(-1L) { val _ = seen.add(it.id) }
        assertEquals(3L, watermark1)
        assertEquals(listOf(1L, 2L, 3L), seen)

        // Unchanged list emits nothing and keeps watermark.
        seen.clear()
        assertEquals(3L, mixedBurst.forEachNewLiveChatEntry(watermark1) { val _ = seen.add(it.id) })
        assertTrue(seen.isEmpty())

        // Follow-up burst emits only entries strictly after watermark in ascending order.
        val afterBurst = mixedBurst + listOf(chatEntry(4L), chatEntry(5L))
        val watermark2 = afterBurst.forEachNewLiveChatEntry(watermark1) { val _ = seen.add(it.id) }
        assertEquals(5L, watermark2)
        assertEquals(listOf(4L, 5L), seen)
    }

    @Test
    fun forEachNewLiveGroupAndConferenceHelpersEmitAscendingDeltas() {
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()

        val groupSeen = mutableListOf<Long>()
        val groupList = listOf(
            groupEntry(-2L, groupId),
            groupEntry(-1L, groupId),
            groupEntry(1L, groupId),
            groupEntry(2L, groupId),
            groupEntry(3L, groupId),
        )
        assertEquals(3L, groupList.forEachNewLiveGroupChatEntry(1L) { val _ = groupSeen.add(it.id) })
        assertEquals(listOf(2L, 3L), groupSeen)

        val confSeen = mutableListOf<Long>()
        val confList = listOf(
            conferenceEntry(1L, confId),
            conferenceEntry(2L, confId),
            conferenceEntry(3L, confId),
        )
        assertEquals(3L, confList.forEachNewConferenceChatEntry(1L) { val _ = confSeen.add(it.id) })
        assertEquals(listOf(2L, 3L), confSeen)
    }

    @Test
    fun localChatTailScanVisitsRemainConstantPerMessageOver1000Entries() {
        val retained = ArrayList<ChatEntry>(1_000)
        // Prepend 100 historical entries to verify historical prefix is never scanned on live appends.
        for (i in -100L..-1L) {
            val _ = retained.add(chatEntry(i))
        }
        var lastSeenId = -1L
        var totalVisits = 0L
        var maxVisitsPerMessage = 0L
        var deliveredCount = 0

        for (seq in 1L..1_000L) {
            if (retained.size >= 1_000) {
                val _ = retained.removeAt(0)
            }
            val _ = retained.add(chatEntry(seq))
            val counting = CountingList(retained)
            lastSeenId = counting.forEachNewLiveChatEntry(lastSeenId) {
                deliveredCount++
            }
            totalVisits += counting.getCount
            if (counting.getCount > maxVisitsPerMessage) {
                maxVisitsPerMessage = counting.getCount
            }
        }

        assertEquals(1_000, deliveredCount)
        assertEquals(1_000L, lastSeenId)
        // Each single-message append reads tail (1) + boundary (1) + dispatch tail (1) = 3 reads max.
        assertTrue(
            "Expected O(1) visits per local message (<= 3), got max=$maxVisitsPerMessage",
            maxVisitsPerMessage <= 3L,
        )
        assertTrue(
            "Expected linear total visits over 1,000 messages (<= 3,000), got total=$totalVisits",
            totalVisits <= 3_000L,
        )
    }

    @Test
    fun groupChatTailScanVisitsRemainConstantPerMessageOver4000EntriesAcross16Groups() {
        val groupCount = 16
        val perGroup = 250
        val groupIds = List(groupCount) { idx -> UUID(10L, idx.toLong() + 1L) }
        val buckets = groupIds.associateWith { ArrayList<GroupChatEntry>(perGroup) }
        val lastIdsByGroup = HashMap<UUID, Long>()
        var totalVisits = 0L
        var maxVisitsPerMessage = 0L
        var deliveredCount = 0
        var seq = 1L

        for (round in 0 until perGroup) {
            for (g in 0 until groupCount) {
                val targetGroup = groupIds[g]
                val _ = buckets.getValue(targetGroup).add(groupEntry(seq, targetGroup))
                var emissionVisits = 0L
                for ((gid, list) in buckets) {
                    val counting = CountingList(list)
                    val prev = lastIdsByGroup[gid] ?: -1L
                    val updated = counting.forEachNewLiveGroupChatEntry(prev) {
                        deliveredCount++
                    }
                    if (updated != -1L) {
                        lastIdsByGroup[gid] = updated
                    }
                    emissionVisits += counting.getCount
                }
                totalVisits += emissionVisits
                if (emissionVisits > maxVisitsPerMessage) {
                    maxVisitsPerMessage = emissionVisits
                }
                seq++
            }
        }

        assertEquals(4_000, deliveredCount)
        // Each emission checks at most 1 tail element per unchanged group (<= 15) + <= 3 for the updated group.
        assertTrue(
            "Expected O(G) visits per group message (<= 19), got max=$maxVisitsPerMessage",
            maxVisitsPerMessage <= 19L,
        )
        assertTrue(
            "Expected linear total visits over 4,000 group messages (<= 76,000), got total=$totalVisits",
            totalVisits <= 76_000L,
        )
    }

    @Test
    fun quickReplyToastWiringUsesTailScanWithoutRescanningHistory() {
        val peerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val groupId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val chatFlow = MutableStateFlow<List<ChatEntry>>(
            listOf(chatEntry(-2L, kind = ChatKind.IM, fromId = peerId), chatEntry(1L, kind = ChatKind.IM, fromId = peerId)),
        )
        val groupChatFlow = MutableStateFlow<Map<UUID, List<GroupChatEntry>>>(
            mapOf(groupId to listOf(groupEntry(-1L, groupId), groupEntry(1L, groupId))),
        )
        val conferenceChatFlow = MutableStateFlow<Map<UUID, List<ConferenceChatEntry>>>(emptyMap())
        val controller = QuickReplyToastController()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val wiring = QuickReplyToastWiring(
                scope = scope,
                controller = controller,
                chat = chatFlow,
                groupChat = groupChatFlow,
                conferenceChat = conferenceChatFlow,
                connectionState = MutableStateFlow(ConnectionState.CONNECTED),
                fallbacksProvider = { QuickReplyToastFallbacks("Resident", "Group", "Conference", "Member") },
                selfIdProvider = { null },
                appInForeground = { true },
                doNotDisturb = { false },
                notificationsEnabled = { true },
                mutedIds = { emptySet() },
                isGroupMuted = { false },
                openConversationKey = { null },
                openBubbleConversationKeys = { emptySet() },
                isPrivacyShieldActive = { false },
                canShowNames = { true },
                groupNameProvider = { "Builders" },
                conferenceTitleProvider = { "Call" },
                clock = { 100_000L },
            )
            wiring.start()

            // First emission seeds watermarks without showing toasts.
            assertTrue(controller.items.value.isEmpty())

            // Historical-only update does not show toasts.
            chatFlow.value = listOf(chatEntry(-3L, kind = ChatKind.IM, fromId = peerId), chatEntry(-2L, kind = ChatKind.IM, fromId = peerId))
            assertTrue(controller.items.value.isEmpty())

            // Empty list resets watermark so a fresh id = 1L triggers a toast.
            chatFlow.value = emptyList()
            chatFlow.value = listOf(chatEntry(1L, kind = ChatKind.IM, fromId = peerId, text = "after reset"))
            assertEquals(1, controller.items.value.size)

            // Append 500 entries and verify a single new emission visits O(1) elements.
            val largeHistory = ArrayList<ChatEntry>(501)
            for (i in 1L..500L) {
                val _ = largeHistory.add(chatEntry(i, kind = ChatKind.LOCAL))
            }
            chatFlow.value = CountingList(largeHistory.toList())

            val withOneNew = CountingList(largeHistory + chatEntry(501L, kind = ChatKind.IM, fromId = peerId, text = "tail im"))
            chatFlow.value = withOneNew
            assertTrue("Expected O(1) tail visits on 501-entry chat, got ${withOneNew.getCount}", withOneNew.getCount <= 4L)
            assertTrue(controller.items.value.any { it.latestText.contains("tail im") })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun foregroundAlertRouterUsesTailScanAndPreservesMutedGroupWatermark() = runTest {
        val groupId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val chatFlow = MutableStateFlow<List<ChatEntry>>(listOf(chatEntry(-1L), chatEntry(5L, kind = ChatKind.IM, fromId = peerId)))
        val groupChatFlow = MutableStateFlow<Map<UUID, List<GroupChatEntry>>>(
            mapOf(groupId to CountingList(listOf(groupEntry(-1L, groupId), groupEntry(10L, groupId)))),
        )
        var muted = true
        val soundedCount = ArrayList<String>()

        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = chatFlow,
            groupChat = groupChatFlow,
            conferenceChat = MutableStateFlow(emptyMap()),
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = MutableStateFlow(emptyList()),
            radarPresenceEvents = MutableSharedFlow(extraBufferCapacity = 4),
            shouldPlayRadarPresenceSound = { false },
            scriptTeleportRequests = MutableSharedFlow(extraBufferCapacity = 4),
            playSound = { effect, _, _, _, _, _ -> val _ = soundedCount.add(effect.name) },
            isGroupMuted = { muted },
        )
        router.start()
        runCurrent()
        assertTrue(soundedCount.isEmpty())

        // While muted, group message 11 advances watermark without playing sound.
        groupChatFlow.value = mapOf(groupId to CountingList(listOf(groupEntry(-1L, groupId), groupEntry(10L, groupId), groupEntry(11L, groupId))))
        runCurrent()
        assertTrue(soundedCount.isEmpty())

        // Unmuting does not replay message 11; only new message 12 sounds.
        muted = false
        val countingGroup = CountingList(
            List(200) { idx -> groupEntry(idx.toLong() + 1L, groupId) }.filter { it.id <= 12L },
        )
        groupChatFlow.value = mapOf(groupId to countingGroup)
        runCurrent()
        assertEquals(1, soundedCount.size)
        assertTrue("Expected O(1) visits on group alert, got ${countingGroup.getCount}", countingGroup.getCount <= 4L)
    }

    @Test
    fun chatLogsEnabledToggleAdvancesWatermarkInO1AndResumesWithoutBackfill() {
        var chatLogsEnabled = false
        var lastRecordedChatId = Long.MIN_VALUE
        val recordedIds = mutableListOf<Long>()

        fun onChatEmission(entries: List<ChatEntry>) {
            if (!chatLogsEnabled) {
                entries.latestLiveChatId()?.let {
                    lastRecordedChatId = maxOf(lastRecordedChatId, it)
                }
                return
            }
            lastRecordedChatId = entries.forEachNewLiveChatEntry(lastRecordedChatId) { e ->
                if (e.kind != ChatKind.SYSTEM) {
                    val _ = recordedIds.add(e.id)
                }
            }
        }

        val initial = CountingList(listOf(chatEntry(-2L), chatEntry(-1L), chatEntry(1L), chatEntry(2L), chatEntry(3L)))
        onChatEmission(initial)
        assertEquals(1L, initial.getCount)
        assertEquals(3L, lastRecordedChatId)
        assertTrue(recordedIds.isEmpty())

        // Re-enable logging and emit burst (4L, 5L); entries 1..3 must not be backfilled.
        chatLogsEnabled = true
        val afterToggle = CountingList(initial + listOf(chatEntry(4L), chatEntry(5L)))
        onChatEmission(afterToggle)
        assertEquals(listOf(4L, 5L), recordedIds)
        assertEquals(5L, lastRecordedChatId)
        assertTrue("Expected tail-only visits on 2-message burst (<= 5), got ${afterToggle.getCount}", afterToggle.getCount <= 5L)
    }

    @Test
    fun companionSessionManagerScansHistoricalPrefixOnceAndLiveTailInO1() = runTest(UnconfinedTestDispatcher()) {
        val profile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Aria.Trader",
            startLocation = "last",
        )
        val sessions = LinkedHashMap<String, ViewerSession>()
        val incomingIms = mutableListOf<ChatEntry>()
        val manager = CompanionSessionManager(
            parentScope = backgroundScope,
            activePrimaryAccountScope = { "secondlife|primary.resident" },
            endpointPolicyForGrid = { EndpointPolicy.forGrid(allowsLocal = false) },
            sessionFactory = { _, accountScope, policy, sessionScope ->
                val session = CompanionSessionManager.createHeadlessCompanionSession(
                    http = UrlConnectionHttp(endpointPolicy = policy),
                    eventQueueHttp = UrlConnectionHttp(endpointPolicy = policy),
                    scope = sessionScope,
                    endpointPolicy = policy,
                )
                sessions[accountScope] = session
                session
            },
            loginAction = { _, _, _, _, _ -> awaitCancellation() },
            listener = object : CompanionEventListener {
                override fun onCompanionIncomingIm(accountScope: String, residentName: String, entry: ChatEntry) {
                    val _ = incomingIms.add(entry)
                }
            },
            clock = { 1_700_000_000_000L },
        )

        val scope = profile.normalizedIdentity()
        val _ = manager.startCompanion(profile, Grid.AGNI, "secret", "", true)
        val session = requireNotNull(sessions[scope])

        @Suppress("UNCHECKED_CAST")
        fun emitChat(list: List<ChatEntry>) {
            val field = ViewerSession::class.java.getDeclaredField("_chat")
            field.isAccessible = true
            (field.get(session) as MutableStateFlow<List<ChatEntry>>).value = list
        }

        val peerId = UUID.randomUUID()
        // 1. Hydrate 100 historical entries (99 local + 1 historical IM).
        val historical = ArrayList<ChatEntry>(100)
        for (i in -100L..-2L) {
            val _ = historical.add(chatEntry(i, kind = ChatKind.LOCAL))
        }
        val _ = historical.add(chatEntry(-1L, kind = ChatKind.IM, fromId = peerId, text = "historical im"))
        emitChat(CountingList(historical.toList()))

        // Historical IM is recorded in inbox without unread increment or incoming listener notification.
        val afterHydration = manager.companionAlts.value.single { it.accountScope == scope }
        assertEquals(1, afterHydration.items.size)
        assertEquals(0, afterHydration.unreadCount)
        assertTrue(incomingIms.isEmpty())

        // 2. Append a live LOCAL chat message: historical prefix is NOT rescanned.
        val withLocal = CountingList(historical + chatEntry(1L, kind = ChatKind.LOCAL, text = "local chat"))
        emitChat(withLocal)
        assertTrue(
            "Expected O(1) visits when appending live local chat after hydration, got ${withLocal.getCount}",
            withLocal.getCount <= 10L,
        )
        assertTrue(incomingIms.isEmpty())

        // 3. Append a live IM: only tail is scanned, IM is delivered and increments unreadCount.
        val liveIm = chatEntry(2L, kind = ChatKind.IM, fromId = peerId, text = "live im")
        val withLiveIm = CountingList(historical + listOf(chatEntry(1L, kind = ChatKind.LOCAL), liveIm))
        emitChat(withLiveIm)
        assertTrue(
            "Expected O(1) visits when appending live IM, got ${withLiveIm.getCount}",
            withLiveIm.getCount <= 10L,
        )
        assertEquals(listOf(liveIm), incomingIms)
        val afterLiveIm = manager.companionAlts.value.single { it.accountScope == scope }
        assertEquals(2, afterLiveIm.items.size)
        assertEquals(1, afterLiveIm.unreadCount)

        // 4. Single front eviction of oldest historical entry stays O(1) without rescanning history.
        val afterEviction = CountingList(
            historical.drop(1) + listOf(
                chatEntry(1L, kind = ChatKind.LOCAL),
                liveIm,
                chatEntry(6L, kind = ChatKind.LOCAL),
            ),
        )
        emitChat(afterEviction)
        assertTrue(
            "Expected O(1) visits on single front historical eviction, got ${afterEviction.getCount}",
            afterEviction.getCount <= 12L,
        )

        // 5. Re-hydration adding a new historical IM at index 0 is detected and recorded without duplicating old IMs.
        val extraHistoricalIm = chatEntry(-101L, kind = ChatKind.IM, fromId = peerId, text = "older historical im")
        emitChat(listOf(extraHistoricalIm) + historical + listOf(chatEntry(1L, kind = ChatKind.LOCAL), liveIm, chatEntry(6L, kind = ChatKind.LOCAL)))
        val afterRehydration = manager.companionAlts.value.single { it.accountScope == scope }
        assertEquals(3, afterRehydration.items.size)
        assertEquals(1, afterRehydration.unreadCount)
        assertEquals(listOf(liveIm), incomingIms)

        // 6. IDs are allocated before append: a coalesced flow update may arrive out of order.
        // Exact ID dedup (rather than a numeric watermark) must still deliver all new IMs.
        val early = chatEntry(7L, kind = ChatKind.IM, fromId = peerId, text = "first appended")
        val late = chatEntry(2_000L, kind = ChatKind.IM, fromId = peerId, text = "last appended")
        val delayed = chatEntry(4L, kind = ChatKind.IM, fromId = peerId, text = "delayed smaller ID")
        emitChat(listOf(extraHistoricalIm) + historical + listOf(chatEntry(1L), liveIm, chatEntry(6L), early, delayed, late))
        assertEquals(listOf(liveIm, early, delayed, late), incomingIms)

        manager.disconnectAll()
    }

    @Test
    fun tailScanMatchesLegacyResultsWithBoundedVisitsForLocal1000AndGroup4000() {
        // 1. 1,000 local chat messages (capped at 1,000 retained entries).
        val localEntries = ArrayList<ChatEntry>(1_000)
        var legacyLocalSum = 0L
        var legacyLocalLastId = -1L
        val legacyLocalReads = CountingList(localEntries)
        for (seq in 1L..1_000L) {
            val _ = localEntries.add(chatEntry(seq))
            val live = legacyLocalReads.filterNot { it.isHistorical }
            val fresh = live.filter { it.id > legacyLocalLastId }
            live.maxOfOrNull { it.id }?.let { legacyLocalLastId = maxOf(legacyLocalLastId, it) }
            for (entry in fresh) {
                legacyLocalSum += entry.id
            }
        }

        val tailLocalEntries = ArrayList<ChatEntry>(1_000)
        var tailLocalSum = 0L
        var tailLocalLastId = -1L
        val tailLocalReads = CountingList(tailLocalEntries)
        for (seq in 1L..1_000L) {
            val _ = tailLocalEntries.add(chatEntry(seq))
            tailLocalLastId = tailLocalReads.forEachNewLiveChatEntry(tailLocalLastId) { entry ->
                tailLocalSum += entry.id
            }
        }

        assertEquals(legacyLocalSum, tailLocalSum)
        assertEquals(1_000L, tailLocalLastId)

        // 2. 4,000 group chat messages across 16 groups (250 entries per group).
        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }
        val legacyBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val legacyGroupLast = HashMap<UUID, Long>()
        var legacyGroupSum = 0L
        var seq = 1L
        val legacyGroupReads = legacyBuckets.mapValues { (_, entries) -> CountingList(entries) }
        for (round in 0 until 250) {
            for (g in 0 until 16) {
                val target = groupIds[g]
                val _ = legacyBuckets.getValue(target).add(groupEntry(seq++, target))
                for ((gid, list) in legacyGroupReads) {
                    val live = list.filterNot { it.isHistorical }
                    if (live.isEmpty()) continue
                    val prev = legacyGroupLast[gid] ?: -1L
                    val fresh = live.filter { it.id > prev }
                    legacyGroupLast[gid] = maxOf(prev, live.maxOf { it.id })
                    for (entry in fresh) {
                        legacyGroupSum += entry.id
                    }
                }
            }
        }

        val tailBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val tailGroupLast = HashMap<UUID, Long>()
        var tailGroupSum = 0L
        seq = 1L
        val tailGroupReads = tailBuckets.mapValues { (_, entries) -> CountingList(entries) }
        for (round in 0 until 250) {
            for (g in 0 until 16) {
                val target = groupIds[g]
                val _ = tailBuckets.getValue(target).add(groupEntry(seq++, target))
                for ((gid, list) in tailGroupReads) {
                    if (list.latestLiveGroupChatId() == null) continue
                    val prev = tailGroupLast[gid] ?: -1L
                    tailGroupLast[gid] = list.forEachNewLiveGroupChatEntry(prev) { entry ->
                        tailGroupSum += entry.id
                    }
                }
            }
        }

        assertEquals(legacyGroupSum, tailGroupSum)
        assertEquals(legacyGroupLast, tailGroupLast)
        assertEquals(1_000L * 1_001L / 2L, tailLocalSum)
        assertEquals(4_000L * 4_001L / 2L, tailGroupSum)

        // Each local append touches at most the tail, previous boundary and emitted entry.
        assertTrue("Local tail reads=${tailLocalReads.getCount}", tailLocalReads.getCount <= 3_000L)
        assertTrue(tailLocalReads.getCount < legacyLocalReads.getCount)

        // Each group pass costs at most one latest-ID and one tail check per group, plus
        // two reads for the newly appended entry and its previous boundary.
        val tailGroupVisits = tailGroupReads.values.sumOf { it.getCount }
        val legacyGroupVisits = legacyGroupReads.values.sumOf { it.getCount }
        assertTrue("Group tail reads=$tailGroupVisits", tailGroupVisits <= 4_000L * (16L * 2L + 2L))
        assertTrue(tailGroupVisits < legacyGroupVisits)
    }
}
