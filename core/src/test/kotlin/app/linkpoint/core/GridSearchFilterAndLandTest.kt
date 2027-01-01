package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.GridSearchEventDateMode
import app.linkpoint.core.model.GridSearchFilter
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class GridSearchFilterAndLandTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeDirSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agentId: UUID = UUID.randomUUID()
        val sessionId: UUID = UUID.randomUUID()

        data class CapturedLandQuery(
            val queryId: UUID,
            val queryFlags: Long,
            val searchType: Long,
            val price: Int,
            val area: Int,
            val queryStart: Int,
        )

        data class CapturedPlacesQuery(
            val queryId: UUID,
            val queryText: String,
            val queryFlags: Long,
            val category: Int,
            val queryStart: Int,
        )

        data class CapturedEventsQuery(
            val queryId: UUID,
            val queryText: String,
            val queryFlags: Long,
            val queryStart: Int,
        )

        data class CapturedClassifiedQuery(
            val queryId: UUID,
            val queryText: String,
            val queryFlags: Long,
            val category: Long,
            val queryStart: Int,
        )

        val landQueries = CopyOnWriteArrayList<CapturedLandQuery>()
        val placesQueries = CopyOnWriteArrayList<CapturedPlacesQuery>()
        val eventsQueries = CopyOnWriteArrayList<CapturedEventsQuery>()
        val classifiedQueries = CopyOnWriteArrayList<CapturedClassifiedQuery>()
        val querySignal = TestSignal()

        @Volatile var running = true
        private var seq = 0
        private var client: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                val r = WireReader(p.body)
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agentId).uuid(sessionId)
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64((1000L * 256L shl 32) or (1000L * 256L))
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agentId).uuid(sessionId).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.DirLandQuery -> {
                        r.uuid() // AgentID
                        r.uuid() // SessionID
                        val qid = r.uuid()
                        val flags = r.u32()
                        val searchType = r.u32()
                        val price = r.s32()
                        val area = r.s32()
                        val queryStart = r.s32()
                        landQueries += CapturedLandQuery(qid, flags, searchType, price, area, queryStart)

                        val replyBody = if (queryStart == 0) {
                            WireWriter()
                                .uuid(agentId)
                                .uuid(qid)
                                .u8(2) // 1 real parcel + 1 continuation sentinel
                                .uuid(UUID.nameUUIDFromBytes("page1-parcel".toByteArray()))
                                .str1("Sunset Bay Waterfront")
                                .bool(false)
                                .bool(true)
                                .s32(4200)
                                .s32(1024)
                                .uuid(Messages.NULL_UUID)
                                .str1("")
                                .bool(false)
                                .bool(false)
                                .s32(0)
                                .s32(0)
                                .toByteArray()
                        } else {
                            WireWriter()
                                .uuid(agentId)
                                .uuid(qid)
                                .u8(1) // final page, no sentinel
                                .uuid(UUID.nameUUIDFromBytes("page2-parcel".toByteArray()))
                                .str1("Harbor View Flat Grass")
                                .bool(false)
                                .bool(true)
                                .s32(4800)
                                .s32(1536)
                                .toByteArray()
                        }
                        send(Outgoing(Msg.DirLandReply, replyBody, true), zero = true)
                    }

                    Msg.DirPlacesQuery -> {
                        r.uuid()
                        r.uuid()
                        val qid = r.uuid()
                        val text = r.str1()
                        val flags = r.u32()
                        val catByte = r.u8().toByte().toInt()
                        r.str1() // simName
                        val start = r.s32()
                        placesQueries += CapturedPlacesQuery(qid, text, flags, catByte, start)
                        querySignal.signal()
                    }

                    Msg.DirFindQuery -> {
                        r.uuid()
                        r.uuid()
                        val qid = r.uuid()
                        val text = r.str1()
                        val flags = r.u32()
                        val start = r.s32()
                        eventsQueries += CapturedEventsQuery(qid, text, flags, start)
                        querySignal.signal()
                    }

                    Msg.DirClassifiedQuery -> {
                        r.uuid()
                        r.uuid()
                        val qid = r.uuid()
                        val text = r.str1()
                        val flags = r.u32()
                        val cat = r.u32()
                        val start = r.s32()
                        classifiedQueries += CapturedClassifiedQuery(qid, text, flags, cat, start)
                        querySignal.signal()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun send(out: Outgoing, zero: Boolean = false) {
            val dest = client ?: return
            val flags = (if (out.reliable) PacketFlags.RELIABLE else 0) or (if (zero) PacketFlags.ZEROCODE else 0)
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(++seq, flags, out.id, out.body)
            } else {
                PacketCodec.encode(++seq, flags, out.id, out.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, dest))
        }

        fun loginResult(): LoginResult = LoginResult(
            agentId = agentId.toString(),
            sessionId = sessionId.toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 12345,
            simIp = "127.0.0.1",
            simPort = socket.localPort,
            seedCapability = "",
            regionX = 1000 * 256,
            regionY = 1000 * 256,
            firstName = "Test",
            lastName = "Resident",
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    @Test
    fun dirLandQueryEncodesCanonicalWireFields() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val queryId = UUID.randomUUID()
        val filter = GridSearchFilter(
            includeGeneral = true,
            includeModerate = true,
            includeAdult = false,
            landType = GridSearchLandType.MAINLAND,
            maxPrice = 5000,
            minArea = 1024,
            sortOrder = GridSearchSortOrder.PRICE_ASC,
            queryStart = 100,
        )

        val outgoing = Messages.dirLandQuery(
            agentId = agentId,
            sessionId = sessionId,
            queryId = queryId,
            queryFlags = filter.landQueryFlags(),
            searchType = filter.landType.searchType,
            price = filter.maxPrice ?: 0,
            area = filter.minArea ?: 0,
            queryStart = filter.queryStart,
        )

        assertEquals(Msg.DirLandQuery, outgoing.id)
        assertTrue(outgoing.reliable)
        assertTrue(outgoing.zeroCoded)

        val r = WireReader(outgoing.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(queryId, r.uuid())
        val expectedFlags = GridSearchSortOrder.PRICE_ASC.queryFlags or
            GridSearchFilter.DFQ_INC_PG or
            GridSearchFilter.DFQ_INC_MATURE or
            GridSearchFilter.DFQ_LIMIT_BY_PRICE or
            GridSearchFilter.DFQ_LIMIT_BY_AREA
        assertEquals(expectedFlags, r.u32())
        assertEquals(GridSearchLandType.MAINLAND.searchType, r.u32())
        assertEquals(5000, r.s32())
        assertEquals(1024, r.s32())
        assertEquals(100, r.s32())
    }

    @Test
    fun dirLandReplyParsesResultsAndContinuationSentinel() {
        val agentId = UUID.randomUUID()
        val queryId = UUID.randomUUID()
        val parcel1 = UUID.randomUUID()
        val parcel2 = UUID.randomUUID()

        val bodyWithMore = WireWriter()
            .uuid(agentId)
            .uuid(queryId)
            .u8(3)
            .uuid(parcel1).str1("Sunset Bay").bool(false).bool(true).s32(4200).s32(1024)
            .uuid(parcel2).str1("Auction Lot").bool(true).bool(false).s32(1500).s32(512)
            .uuid(Messages.NULL_UUID).str1("").bool(false).bool(false).s32(0).s32(0)
            .toByteArray()

        val parsed = Messages.parse(Msg.DirLandReply, bodyWithMore) as Incoming.DirLandReply
        assertEquals(queryId, parsed.queryId)
        assertTrue("Trailing NULL_UUID after results must signal hasMore", parsed.hasMore)
        assertEquals(2, parsed.results.size)
        assertEquals(parcel1, parsed.results[0].parcelId)
        assertEquals("Sunset Bay", parsed.results[0].name)
        assertFalse(parsed.results[0].auction)
        assertTrue(parsed.results[0].forSale)
        assertEquals(4200, parsed.results[0].salePrice)
        assertEquals(1024, parsed.results[0].actualArea)
        assertTrue(parsed.results[1].auction)
        assertFalse(parsed.results[1].forSale)

        // Single NULL_UUID row with no results represents "none found" (not a continuation).
        val emptySentinelBody = WireWriter()
            .uuid(agentId)
            .uuid(queryId)
            .u8(1)
            .uuid(Messages.NULL_UUID).str1("").bool(false).bool(false).s32(0).s32(0)
            .toByteArray()
        val parsedEmpty = Messages.parse(Msg.DirLandReply, emptySentinelBody) as Incoming.DirLandReply
        assertTrue(parsedEmpty.results.isEmpty())
        assertFalse("Empty result sentinel must not set hasMore", parsedEmpty.hasMore)
    }

    @Test
    fun gridSearchFilterMaturityBitmasksAndGuardrail() {
        val defaultFilter = GridSearchFilter()
        assertEquals(
            GridSearchFilter.DFQ_INC_PG or GridSearchFilter.DFQ_INC_MATURE,
            defaultFilter.directoryMaturityFlags(),
        )
        assertEquals(
            GridSearchFilter.CLASSIFIED_QUERY_INC_PG or GridSearchFilter.CLASSIFIED_QUERY_INC_MATURE,
            defaultFilter.classifiedMaturityFlags(),
        )

        val adultOnly = defaultFilter.withMaturity(general = false, moderate = false, adult = true)
        assertEquals(GridSearchFilter.DFQ_INC_ADULT, adultOnly.directoryMaturityFlags())
        assertEquals(GridSearchFilter.CLASSIFIED_QUERY_INC_ADULT, adultOnly.classifiedMaturityFlags())

        // Disabling all three must automatically re-enable General.
        val allOff = defaultFilter.withMaturity(general = false, moderate = false, adult = false)
        assertTrue(allOff.includeGeneral)
        assertFalse(allOff.includeModerate)
        assertFalse(allOff.includeAdult)
        assertEquals(GridSearchFilter.DFQ_INC_PG, allOff.directoryMaturityFlags())
        assertEquals(GridSearchFilter.CLASSIFIED_QUERY_INC_PG, allOff.classifiedMaturityFlags())

        // Active filter badge count matches Land Sales mockup: Mainland + MaxPrice + MinArea = 3.
        val landFilter = GridSearchFilter(
            landType = GridSearchLandType.MAINLAND,
            maxPrice = 5000,
            minArea = 1024,
        )
        assertEquals(3, landFilter.activeFilterCount(GridSearchTab.LAND_SALES))
        assertEquals("u|20|jazz", GridSearchFilter(eventCategory = 20).formattedEventQueryText("  jazz  "))
        assertEquals(0, defaultFilter.activeFilterCount(GridSearchTab.EVENTS))
        assertEquals(
            1,
            GridSearchFilter(eventDateMode = GridSearchEventDateMode.BY_DATE).activeFilterCount(GridSearchTab.EVENTS),
        )
        assertEquals(
            2,
            GridSearchFilter(
                eventCategory = 20,
                eventDateMode = GridSearchEventDateMode.BY_DATE,
                eventDayOffset = 1,
            ).activeFilterCount(GridSearchTab.EVENTS),
        )

        // Places default sort (DEFAULT and DWELL_DESC) must not inflate Places or Land Sales counts.
        assertEquals(0, GridSearchFilter(sortOrder = GridSearchSortOrder.DEFAULT).activeFilterCount(GridSearchTab.PLACES))
        assertEquals(0, GridSearchFilter(sortOrder = GridSearchSortOrder.DWELL_DESC).activeFilterCount(GridSearchTab.PLACES))
        assertEquals(1, GridSearchFilter(sortOrder = GridSearchSortOrder.NAME_ASC).activeFilterCount(GridSearchTab.PLACES))
        assertEquals(0, GridSearchFilter(sortOrder = GridSearchSortOrder.DWELL_DESC).activeFilterCount(GridSearchTab.LAND_SALES))
        assertEquals(1, GridSearchFilter(sortOrder = GridSearchSortOrder.PRICE_ASC).activeFilterCount(GridSearchTab.LAND_SALES))

        // Places NAME_ASC must emit DFQ_PLACES | DFQ_NAME_SORT | DFQ_SORT_ASC | maturity flags.
        val placesNameSort = GridSearchFilter(sortOrder = GridSearchSortOrder.NAME_ASC)
        assertEquals(
            GridSearchFilter.DFQ_PLACES or
                GridSearchFilter.DFQ_NAME_SORT or
                GridSearchFilter.DFQ_SORT_ASC or
                GridSearchFilter.DFQ_INC_PG or
                GridSearchFilter.DFQ_INC_MATURE,
            placesNameSort.placesQueryFlags(),
        )
    }

    @Test
    fun eventDateModeFormatsUpcomingAndSignedDayOffsetsWithClamping() {
        val upcoming = GridSearchFilter(
            eventCategory = 20,
            eventDateMode = GridSearchEventDateMode.UPCOMING,
            eventDayOffset = 1,
        )
        assertEquals("u|20|jazz", upcoming.formattedEventQueryText("  jazz  "))

        val yesterday = GridSearchFilter(
            eventCategory = 20,
            eventDateMode = GridSearchEventDateMode.BY_DATE,
            eventDayOffset = -1,
        )
        assertEquals("-1|20|jazz", yesterday.formattedEventQueryText("jazz"))

        val today = GridSearchFilter(
            eventCategory = 0,
            eventDateMode = GridSearchEventDateMode.BY_DATE,
            eventDayOffset = 0,
        )
        assertEquals("0|0|", today.formattedEventQueryText("   "))

        val tomorrow = GridSearchFilter(
            eventCategory = 20,
            eventDateMode = GridSearchEventDateMode.BY_DATE,
            eventDayOffset = 1,
        )
        assertEquals("1|20|jazz", tomorrow.formattedEventQueryText("jazz"))

        val tooFarBack = GridSearchFilter(
            eventCategory = 20,
            eventDateMode = GridSearchEventDateMode.BY_DATE,
            eventDayOffset = -9999,
        )
        assertEquals(GridSearchFilter.EVENT_DAY_OFFSET_MIN, tooFarBack.normalized().eventDayOffset)
        assertEquals("${GridSearchFilter.EVENT_DAY_OFFSET_MIN}|20|jazz", tooFarBack.formattedEventQueryText("jazz"))

        val tooFarForward = GridSearchFilter(
            eventCategory = 20,
            eventDateMode = GridSearchEventDateMode.BY_DATE,
            eventDayOffset = 9999,
        )
        assertEquals(GridSearchFilter.EVENT_DAY_OFFSET_MAX, tooFarForward.normalized().eventDayOffset)
        assertEquals("${GridSearchFilter.EVENT_DAY_OFFSET_MAX}|20|jazz", tooFarForward.formattedEventQueryText("jazz"))
    }

    @Test
    fun viewerSessionDispatchesFiltersCategoriesAndPageOffsets() = runBlocking {
        FakeDirSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(
                    UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
                    scope,
                )
                session.connect(sim.loginResult())

                val landFilter = GridSearchFilter(
                    includeGeneral = true,
                    includeModerate = true,
                    includeAdult = false,
                    landType = GridSearchLandType.MAINLAND,
                    maxPrice = 5000,
                    minArea = 1024,
                )
                session.searchDirectory(GridSearchTab.LAND_SALES, "", filter = landFilter, queryStart = 0)

                // Wait for page 1 DirLandReply
                val _ =
                    session.gridSearch.awaitState(what = "page 1 DirLandReply") {
                        it.landSales.isNotEmpty()
                    }
                assertEquals(1, sim.landQueries.size)
                assertEquals(0, sim.landQueries[0].queryStart)
                assertEquals(GridSearchLandType.MAINLAND.searchType, sim.landQueries[0].searchType)
                assertEquals(5000, sim.landQueries[0].price)
                assertEquals(1024, sim.landQueries[0].area)
                assertEquals(1, session.gridSearch.value.landSales.size)
                assertEquals("Sunset Bay Waterfront", session.gridSearch.value.landSales[0].name)
                assertTrue(session.gridSearch.value.hasMorePages)

                // Page 2 replaces page 1 results and clears hasMorePages when reply has no sentinel.
                session.searchDirectory(GridSearchTab.LAND_SALES, "", filter = landFilter, queryStart = 100)
                val _ =
                    session.gridSearch.awaitState(what = "page 2 DirLandReply") {
                        it.landSales.firstOrNull()?.name == "Harbor View Flat Grass"
                    }
                assertEquals(2, sim.landQueries.size)
                assertEquals(100, sim.landQueries[1].queryStart)
                assertEquals(1, session.gridSearch.value.landSales.size)
                assertEquals("Harbor View Flat Grass", session.gridSearch.value.landSales[0].name)
                assertFalse(session.gridSearch.value.hasMorePages)

                // Places with category + Adult maturity
                val placesFilter = GridSearchFilter(includeGeneral = true, includeModerate = true, includeAdult = true, placeCategory = 11)
                session.searchDirectory(GridSearchTab.PLACES, "mall", filter = placesFilter, queryStart = 0)

                // Events with Live Music (20) + Adult maturity + page offset
                val eventsFilter = GridSearchFilter(includeGeneral = false, includeModerate = false, includeAdult = true, eventCategory = 20)
                session.searchDirectory(GridSearchTab.EVENTS, "rock", filter = eventsFilter, queryStart = 100)

                // Events in By Date mode (+1 / Tomorrow) with Live Music (20)
                val byDateEventsFilter = GridSearchFilter(
                    includeGeneral = true,
                    includeModerate = true,
                    includeAdult = false,
                    eventCategory = 20,
                    eventDateMode = GridSearchEventDateMode.BY_DATE,
                    eventDayOffset = 1,
                )
                session.searchDirectory(GridSearchTab.EVENTS, "jazz", filter = byDateEventsFilter, queryStart = 0)

                // Classifieds with Land Rental (2) + Adult maturity
                val classifiedFilter = GridSearchFilter(includeGeneral = true, includeModerate = false, includeAdult = true, classifiedCategory = 2)
                session.searchDirectory(GridSearchTab.CLASSIFIEDS, "beach", filter = classifiedFilter, queryStart = 0)

                sim.querySignal.awaitCondition(what = "places, events, and classified queries") {
                    sim.placesQueries.isNotEmpty() &&
                        sim.eventsQueries.size >= 2 &&
                        sim.classifiedQueries.isNotEmpty()
                }

                assertEquals(11, sim.placesQueries[0].category)
                assertTrue((sim.placesQueries[0].queryFlags and GridSearchFilter.DFQ_INC_ADULT) != 0L)

                assertEquals("u|20|rock", sim.eventsQueries[0].queryText)
                assertEquals(100, sim.eventsQueries[0].queryStart)
                assertTrue((sim.eventsQueries[0].queryFlags and GridSearchFilter.DFQ_INC_ADULT) != 0L)

                assertEquals("1|20|jazz", sim.eventsQueries[1].queryText)
                assertEquals(0, sim.eventsQueries[1].queryStart)
                assertTrue((sim.eventsQueries[1].queryFlags and GridSearchFilter.DFQ_DATE_EVENTS) != 0L)

                assertEquals(2L, sim.classifiedQueries[0].category)
                assertEquals(
                    GridSearchFilter.CLASSIFIED_QUERY_INC_PG or GridSearchFilter.CLASSIFIED_QUERY_INC_ADULT,
                    sim.classifiedQueries[0].queryFlags,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
