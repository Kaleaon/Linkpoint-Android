package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RecentPeopleTrackerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val kiraId = UUID.fromString("00000000-0000-0000-0000-000000000011")
    private val daxId = UUID.fromString("00000000-0000-0000-0000-000000000012")
    private val soraId = UUID.fromString("00000000-0000-0000-0000-000000000013")

    @Test
    fun deduplicatesResidentsAndUpdatesLatestSourceAndTimestamp() {
        val tracker = RecentPeopleTracker()
        val first = tracker.recordNearby(
            nearby = listOf(NearbyAvatar(kiraId, "Kira Vance", 10, 10, 25, 5.0)),
            timestampMs = 1_000L,
            selfId = selfId,
        )
        assertEquals(1, first?.size)
        assertEquals(RecentInteractionSource.NEARBY, first?.first()?.source)
        assertEquals(1_000L, first?.first()?.lastSeenAtMs)

        val afterChat = tracker.recordChatEntry(
            entry = ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = kiraId,
                fromName = "Kira Vance",
                text = "Hello!",
                timestampMs = 2_000L,
            ),
            selfId = selfId,
        )
        assertEquals(1, afterChat?.size)
        assertEquals(RecentInteractionSource.LOCAL_CHAT, afterChat?.first()?.source)
        assertEquals(2_000L, afterChat?.first()?.lastSeenAtMs)

        // Routine nearby tick must not overwrite richer LOCAL_CHAT source
        val afterRoutineTick = tracker.recordNearby(
            nearby = listOf(NearbyAvatar(kiraId, "Kira Vance", 11, 10, 25, 5.2)),
            timestampMs = 3_000L,
            selfId = selfId,
        )
        assertNull(afterRoutineTick)
        assertEquals(RecentInteractionSource.LOCAL_CHAT, tracker.snapshot().first().source)
    }

    @Test
    fun excludesSelfNullUuidObjectChatSystemAndHistoricalEntries() {
        val tracker = RecentPeopleTracker()

        assertNull(tracker.record(selfId, "Me", RecentInteractionSource.LOCAL_CHAT, 1_000L, selfId))
        assertNull(tracker.record(Messages.NULL_UUID, "Null", RecentInteractionSource.LOCAL_CHAT, 1_000L, selfId))
        assertNull(
            tracker.recordChatEntry(
                ChatEntry(1L, ChatKind.OBJECT_IM, daxId, "Tip Jar", "Thanks!", timestampMs = 1_000L),
                selfId = selfId,
            ),
        )
        assertNull(
            tracker.recordChatEntry(
                ChatEntry(2L, ChatKind.SYSTEM, null, "System", "Connected", timestampMs = 1_000L),
                selfId = selfId,
            ),
        )
        assertNull(
            tracker.recordChatEntry(
                ChatEntry(3L, ChatKind.LOCAL, selfId, "Me", "Hi", outgoing = true, timestampMs = 1_000L),
                selfId = selfId,
            ),
        )
        assertNull(
            tracker.recordChatEntry(
                ChatEntry(4L, ChatKind.IM, soraId, "Sora Lin", "Old msg", isHistorical = true, timestampMs = 1_000L),
                selfId = selfId,
            ),
        )
        assertTrue(tracker.snapshot().isEmpty())
    }

    @Test
    fun recordsOutgoingImUsingPeerNameRatherThanSelfName() {
        val tracker = RecentPeopleTracker()
        val updated = tracker.recordChatEntry(
            entry = ChatEntry(
                id = 10L,
                kind = ChatKind.IM,
                fromId = soraId,
                fromName = "My Own Name",
                text = "Hey Sora!",
                sessionId = Messages.imSessionId(selfId, soraId),
                outgoing = true,
                timestampMs = 5_000L,
                peerName = "Sora Lin",
            ),
            selfId = selfId,
        )
        assertNotNull(updated)
        assertEquals(1, updated!!.size)
        assertEquals(soraId, updated[0].id)
        assertEquals("Sora Lin", updated[0].name)
        assertEquals(RecentInteractionSource.IM, updated[0].source)
    }

    @Test
    fun tracksRadarLeaveTransitionToLeftRegionWhilePreservingChatSource() {
        val tracker = RecentPeopleTracker()
        val _ = tracker.recordNearby(
            nearby = listOf(
                NearbyAvatar(daxId, "Dax Thorne", 10, 10, 25, 8.0),
                NearbyAvatar(kiraId, "Kira Vance", 12, 10, 25, 6.0),
            ),
            timestampMs = 1_000L,
            selfId = selfId,
        )
        val _ = tracker.recordChatEntry(
            entry = ChatEntry(1L, ChatKind.LOCAL, kiraId, "Kira Vance", "Bye!", timestampMs = 2_000L),
            selfId = selfId,
        )

        val afterLeave = tracker.recordRadarPresenceEvents(
            events = listOf(
                RadarPresenceEvent(daxId, "Dax Thorne", RadarPresenceZone.REGION, RadarPresenceTransition.LEAVE, 8.0, 3_000L),
                RadarPresenceEvent(kiraId, "Kira Vance", RadarPresenceZone.REGION, RadarPresenceTransition.LEAVE, 6.0, 4_000L),
            ),
            selfId = selfId,
        )
        assertNotNull(afterLeave)
        val byId = afterLeave!!.associateBy { it.id }
        assertEquals(RecentInteractionSource.LEFT_REGION, byId[daxId]?.source)
        assertEquals(3_000L, byId[daxId]?.lastSeenAtMs)
        assertEquals(RecentInteractionSource.LOCAL_CHAT, byId[kiraId]?.source)
        assertEquals(4_000L, byId[kiraId]?.lastSeenAtMs)
    }

    @Test
    fun evictsOldestEntriesWhenExceedingCap() {
        val tracker = RecentPeopleTracker(maxEntries = RecentPeopleTracker.MAX_ENTRIES)
        for (i in 1..205) {
            val id = UUID(0L, i.toLong() + 100L)
            val _ = tracker.record(id, "Resident $i", RecentInteractionSource.NEARBY, i.toLong() * 1000L, selfId)
        }
        val snapshot = tracker.snapshot()
        assertEquals(RecentPeopleTracker.MAX_ENTRIES, snapshot.size)
        assertEquals(205_000L, snapshot.first().lastSeenAtMs)
        assertEquals(6_000L, snapshot.last().lastSeenAtMs)
        assertTrue(snapshot.none { it.lastSeenAtMs <= 5_000L })
    }

    @Test
    fun updatesStoredDisplayNamesWhenKnownNamesChange() {
        val tracker = RecentPeopleTracker()
        val _ = tracker.record(kiraId, null, RecentInteractionSource.NEARBY, 1_000L, selfId)
        assertNull(tracker.snapshot().first().name)

        val updated = tracker.updateKnownNames(mapOf(kiraId to "Kira Vance (kira.vance)"))
        assertNotNull(updated)
        assertEquals("Kira Vance (kira.vance)", updated!!.first().name)
        assertNull(tracker.updateKnownNames(mapOf(kiraId to "Kira Vance (kira.vance)")))
    }

    @Test
    fun codecRoundTripsDeduplicatesAndEnforcesCap() {
        val entries = (1..210).map { i ->
            RecentPerson(
                id = UUID(0L, i.toLong() + 1000L),
                name = "Resident $i",
                source = RecentInteractionSource.entries[i % RecentInteractionSource.entries.size],
                lastSeenAtMs = i.toLong() * 100L,
            )
        }
        val encoded = RecentPeopleCodec.encode(entries)
        val decoded = RecentPeopleCodec.decode(encoded)
        assertEquals(RecentPeopleTracker.MAX_ENTRIES, decoded.size)
        assertEquals(21_000L, decoded.first().lastSeenAtMs)
        assertEquals(1_100L, decoded.last().lastSeenAtMs)

        // Malformed JSON returns empty list safely
        assertTrue(RecentPeopleCodec.decode("{not-json").isEmpty())
    }

    @Test
    fun viewerSessionTracksChatAndClearsRecentPeople() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stubHttp = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(200, ByteArray(0))

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(200, ByteArray(0))
        }
        try {
            val session = createTestViewerSession(http = stubHttp, scope = scope, clock = { 10_000L })
            session.addChat(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = kiraId,
                    fromName = "Kira Vance",
                    text = "Hello region",
                    timestampMs = 10_000L,
                ),
            )
            assertEquals(1, session.recentPeople.value.size)
            assertEquals("Kira Vance", session.recentPeople.value.first().name)
            assertEquals(RecentInteractionSource.LOCAL_CHAT, session.recentPeople.value.first().source)

            session.clearRecentPeople()
            assertTrue(session.recentPeople.value.isEmpty())

            session.hydrateRecentPeople(
                listOf(
                    RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.LEFT_REGION, 9_000L),
                    RecentPerson(soraId, "Sora Lin", RecentInteractionSource.IM, 12_000L),
                ),
            )
            assertEquals(listOf(soraId, daxId), session.recentPeople.value.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerSessionSetActiveGridClearsRecentPeopleWhenDisconnectedOrSwitchingGrid() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stubHttp = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(200, ByteArray(0))

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(200, ByteArray(0))
        }
        try {
            val session = createTestViewerSession(http = stubHttp, scope = scope, clock = { 10_000L })
            session.setActiveGrid(Grid.AGNI)
            session.addChat(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = kiraId,
                    fromName = "Kira Vance",
                    text = "Hello Agni",
                    timestampMs = 10_000L,
                ),
            )
            assertEquals(listOf(kiraId), session.recentPeople.value.map { it.id })

            // Disconnected grid switch invokes resetSessionState() and clears recentPeople
            session.setActiveGrid(Grid.OSGRID)
            assertTrue(session.recentPeople.value.isEmpty())

            // Same-grid setActiveGrid while connected preserves current-grid recentPeople
            session._state.value = ConnectionState.CONNECTED
            session.addChat(
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.LOCAL,
                    fromId = daxId,
                    fromName = "Dax Thorne",
                    text = "Hello OSgrid",
                    timestampMs = 20_000L,
                ),
            )
            assertEquals(listOf(daxId), session.recentPeople.value.map { it.id })
            session.setActiveGrid(Grid.OSGRID)
            assertEquals(listOf(daxId), session.recentPeople.value.map { it.id })

            // Switching to a different grid key while connected clears recentPeople
            session.setActiveGrid(Grid.AGNI)
            assertTrue(session.recentPeople.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerSessionTeardownClearsRecentPeople() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stubHttp = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(200, ByteArray(0))

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(200, ByteArray(0))
        }
        try {
            val session = createTestViewerSession(http = stubHttp, scope = scope, clock = { 10_000L })
            session._state.value = ConnectionState.CONNECTED
            session.hydrateRecentPeople(
                listOf(
                    RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 10_000L),
                    RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, 12_000L),
                ),
            )
            assertEquals(2, session.recentPeople.value.size)

            runBlocking { session.cancelConnection() }

            assertEquals(ConnectionState.DISCONNECTED, session.state.value)
            assertTrue(session.recentPeople.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun codecDeserializesLegacyEntriesWithoutLocationOrEncounterFields() {
        val legacyJson = """
            [
              {
                "id": "$kiraId",
                "name": "Kira Vance",
                "source": "LOCAL_CHAT",
                "lastSeenAtMs": 50000
              },
              {
                "id": "$daxId",
                "name": "Dax Thorne",
                "source": "NEARBY",
                "lastSeenAtMs": 40000,
                "lastRegionName": "  Ahern  ",
                "lastParcelName": "  Welcome Hub  ",
                "firstSeenAtMs": 10000,
                "encounterCount": 4
              }
            ]
        """.trimIndent()

        val decoded = RecentPeopleCodec.decode(legacyJson)
        assertEquals(2, decoded.size)

        val kira = decoded.first { it.id == kiraId }
        assertNull(kira.lastRegionName)
        assertNull(kira.lastParcelName)
        assertEquals(50_000L, kira.firstSeenAtMs)
        assertEquals(1, kira.encounterCount)

        val dax = decoded.first { it.id == daxId }
        assertEquals("Ahern", dax.lastRegionName)
        assertEquals("Welcome Hub", dax.lastParcelName)
        assertEquals(10_000L, dax.firstSeenAtMs)
        assertEquals(4, dax.encounterCount)

        val roundTripped = RecentPeopleCodec.decode(RecentPeopleCodec.encode(decoded))
        assertEquals(decoded, roundTripped)
    }

    @Test
    fun encounterCountDebouncesWithinCooldownAndIncrementsOnCooldownOrRegionChange() {
        val cooldownMs = 30 * 60_000L
        val tracker = RecentPeopleTracker(encounterCooldownMs = cooldownMs)

        // Initial nearby encounter in Sandbox / Plaza
        val first = tracker.recordNearby(
            nearby = listOf(NearbyAvatar(kiraId, "Kira Vance", 10, 10, 25, 5.0)),
            timestampMs = 1_000L,
            selfId = selfId,
            regionName = "Sandbox",
            parcelName = "Central Plaza",
        )
        assertNotNull(first)
        assertEquals(1, first!!.single().encounterCount)
        assertEquals(1_000L, first.single().firstSeenAtMs)
        assertEquals("Sandbox", first.single().lastRegionName)
        assertEquals("Central Plaza", first.single().lastParcelName)

        // Chat 2 minutes later in same region -> within cooldown, encounterCount stays 1
        val withinCooldown = tracker.recordChatEntry(
            entry = ChatEntry(1L, ChatKind.LOCAL, kiraId, "Kira Vance", "Hi!", timestampMs = 121_000L),
            selfId = selfId,
            regionName = "Sandbox",
            parcelName = "Central Plaza",
        )
        assertNotNull(withinCooldown)
        assertEquals(1, withinCooldown!!.single().encounterCount)
        assertEquals(1_000L, withinCooldown.single().firstSeenAtMs)

        // Region LEAVE event after cooldown must NOT increment encounterCount
        val afterLeave = tracker.recordRadarPresenceEvents(
            events = listOf(
                RadarPresenceEvent(
                    kiraId,
                    "Kira Vance",
                    RadarPresenceZone.REGION,
                    RadarPresenceTransition.LEAVE,
                    5.0,
                    121_000L + cooldownMs + 1_000L,
                ),
            ),
            selfId = selfId,
            regionName = "Sandbox",
            parcelName = "Central Plaza",
        )
        assertNotNull(afterLeave)
        assertEquals(1, afterLeave!!.single().encounterCount)

        // New encounter after cooldown elapses -> increments to 2
        val afterCooldownTs = afterLeave.single().lastSeenAtMs + cooldownMs
        val afterCooldown = tracker.recordNearby(
            nearby = listOf(NearbyAvatar(kiraId, "Kira Vance", 10, 10, 25, 5.0)),
            timestampMs = afterCooldownTs,
            selfId = selfId,
            regionName = "Sandbox",
            parcelName = "North Deck",
        )
        assertNotNull(afterCooldown)
        assertEquals(2, afterCooldown!!.single().encounterCount)
        assertEquals("North Deck", afterCooldown.single().lastParcelName)

        // Encounter in a different region within cooldown -> increments to 3
        val differentRegion = tracker.recordNearby(
            nearby = listOf(NearbyAvatar(kiraId, "Kira Vance", 20, 20, 25, 8.0)),
            timestampMs = afterCooldownTs + 60_000L,
            selfId = selfId,
            regionName = "Ahern",
            parcelName = "Welcome Area",
        )
        assertNotNull(differentRegion)
        assertEquals(3, differentRegion!!.single().encounterCount)
        assertEquals("Ahern", differentRegion.single().lastRegionName)
        assertEquals("Welcome Area", differentRegion.single().lastParcelName)
        assertEquals(1_000L, differentRegion.single().firstSeenAtMs)
    }
}
