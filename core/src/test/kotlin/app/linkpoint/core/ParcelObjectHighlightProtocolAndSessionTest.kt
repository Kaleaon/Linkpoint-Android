package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectHighlightState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Packet
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelObjectHighlightProtocolAndSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val agentId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val sessionId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val ownerA = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val ownerB = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")

    @Test
    fun parcelSelectObjectsEncodesOwnerGroupOtherAndListModes() {
        val modes = listOf(
            ParcelObjectHighlightState.RETURN_TYPE_OWNER to emptyList(),
            ParcelObjectHighlightState.RETURN_TYPE_GROUP to emptyList(),
            ParcelObjectHighlightState.RETURN_TYPE_OTHER to emptyList(),
            ParcelObjectHighlightState.RETURN_TYPE_LIST to listOf(ownerA, ownerB),
        )
        for ((returnType, owners) in modes) {
            val msg = Messages.parcelSelectObjects(
                agentId = agentId,
                sessionId = sessionId,
                localId = 42,
                returnType = returnType,
                ownerIds = owners,
            )
            assertEquals(Msg.ParcelSelectObjects, msg.id)
            assertTrue(msg.reliable)
            assertTrue(msg.zeroCoded)

            val r = WireReader(msg.body)
            assertEquals(agentId, r.uuid())
            assertEquals(sessionId, r.uuid())
            assertEquals(42, r.s32())
            assertEquals(returnType, r.u32())
            assertEquals(owners.size, r.u8())
            for (expectedOwner in owners) {
                assertEquals(expectedOwner, r.uuid())
            }
            assertEquals(0, r.remaining)
        }
    }

    @Test
    fun forceObjectSelectDecodesResetTrueAndFalse() {
        val resetBody = WireWriter()
            .bool(true)
            .u8(2)
            .u32(1001L)
            .u32(2002L)
            .toByteArray()
        val decodedReset = Messages.parse(Msg.ForceObjectSelect, resetBody) as Incoming.ForceObjectSelect
        assertTrue(decodedReset.resetList)
        assertEquals(listOf(1001L, 2002L), decodedReset.localIds)

        val appendBody = WireWriter()
            .bool(false)
            .u8(3)
            .u32(3003L)
            .u32(4004L)
            .u32(0xFFFFFFFFL)
            .toByteArray()
        val decodedAppend = Messages.parse(Msg.ForceObjectSelect, appendBody) as Incoming.ForceObjectSelect
        assertFalse(decodedAppend.resetList)
        assertEquals(listOf(3003L, 4004L, 0xFFFFFFFFL), decodedAppend.localIds)
    }

    @Test
    fun viewerSessionRejectsUnauthorizedSelectParcelObjects() {
        val scope = liveIoTestScope()
        try {
            val session = createTestViewerSession(UrlConnectionHttp(), scope)
            assertFalse(session.selectParcelObjects(ParcelObjectHighlightState.RETURN_TYPE_OTHER))
            assertFalse(session.parcelObjectHighlight.value.active)
            assertTrue(session.parcelHighlightedLocalIds.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sessionSelectMergesIncrementalForceObjectSelectAndClearsOnClearReturnAndDisconnect() = runBlocking {
        val received = MutableSharedFlow<Packet>(replay = 64, extraBufferCapacity = 64)
        val scope = liveIoTestScope()
        MockGrid().start().use { grid ->
            grid.onUdpPacket = { pkt -> val _ = received.tryEmit(pkt) }
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val result = LoginClient.login(http, LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test User", "pw", deviceId = "t"))
            val session = createTestViewerSession(http = http, scope = scope)
            try {
                session.connect(result)
                val _ = session.state.awaitFirst(what = "connected state") { it == ConnectionState.CONNECTED }

                // Seed owned parcel so canManageParcel is true.
                session._parcel.value = ParcelInfo(
                    localId = 17,
                    name = "Test Parcel",
                    description = "",
                    areaSqm = 512,
                    ownerId = session.selfId,
                    maxPrims = 117,
                    totalPrims = 10,
                    musicUrl = "",
                    mediaUrl = "",
                )

                assertTrue(
                    session.selectParcelObjects(
                        ParcelObjectHighlightState.RETURN_TYPE_LIST,
                        listOf(ownerA),
                    ),
                )
                val selectPkt = received.awaitFirst(what = "ParcelSelectObjects packet") {
                    it.messageId == Msg.ParcelSelectObjects
                }
                val r = WireReader(selectPkt.body)
                val _ = r.uuid() // AgentID
                val _ = r.uuid() // SessionID
                assertEquals(17, r.s32())
                assertEquals(ParcelObjectHighlightState.RETURN_TYPE_LIST, r.u32())
                assertEquals(1, r.u8())
                assertEquals(ownerA, r.uuid())

                assertTrue(session.parcelObjectHighlight.value.active)
                assertEquals(setOf(ownerA), session.parcelObjectHighlight.value.ownerIds)

                // Batch 1: ResetList = true
                grid.sendPacket(
                    Msg.ForceObjectSelect,
                    WireWriter().bool(true).u8(2).u32(101L).u32(102L).toByteArray(),
                )
                val firstIds = session.parcelHighlightedLocalIds.awaitFirst(what = "initial ForceObjectSelect") {
                    it == setOf(101L, 102L)
                }
                assertEquals(setOf(101L, 102L), firstIds)

                // Batch 2: ResetList = false (incremental merge)
                grid.sendPacket(
                    Msg.ForceObjectSelect,
                    WireWriter().bool(false).u8(2).u32(103L).u32(104L).toByteArray(),
                )
                val mergedIds = session.parcelHighlightedLocalIds.awaitFirst(what = "merged ForceObjectSelect") {
                    it == setOf(101L, 102L, 103L, 104L)
                }
                assertEquals(setOf(101L, 102L, 103L, 104L), mergedIds)
                assertEquals(mergedIds, session.parcelObjectHighlight.value.localIds)

                // Batch 3: ResetList = true replaces previous set
                grid.sendPacket(
                    Msg.ForceObjectSelect,
                    WireWriter().bool(true).u8(1).u32(205L).toByteArray(),
                )
                val replacedIds = session.parcelHighlightedLocalIds.awaitFirst(what = "replaced ForceObjectSelect") {
                    it == setOf(205L)
                }
                assertEquals(setOf(205L), replacedIds)

                // Manual clear resets both StateFlows
                session.clearParcelObjectHighlight()
                assertTrue(session.parcelHighlightedLocalIds.value.isEmpty())
                assertFalse(session.parcelObjectHighlight.value.active)

                // Re-highlight then verify returnParcelObjects clears highlight
                assertTrue(session.selectParcelObjects(ParcelObjectHighlightState.RETURN_TYPE_OTHER))
                grid.sendPacket(
                    Msg.ForceObjectSelect,
                    WireWriter().bool(true).u8(1).u32(309L).toByteArray(),
                )
                val _ = session.parcelHighlightedLocalIds.awaitFirst(what = "re-highlighted before return") {
                    it == setOf(309L)
                }
                assertTrue(session.returnParcelObjects(ParcelObjectHighlightState.RETURN_TYPE_OTHER))
                assertTrue(session.parcelHighlightedLocalIds.value.isEmpty())
                assertFalse(session.parcelObjectHighlight.value.active)

                // Re-highlight then verify logout/disconnect clears state
                assertTrue(session.selectParcelObjects(ParcelObjectHighlightState.RETURN_TYPE_GROUP))
                grid.sendPacket(
                    Msg.ForceObjectSelect,
                    WireWriter().bool(true).u8(1).u32(412L).toByteArray(),
                )
                val _ = session.parcelHighlightedLocalIds.awaitFirst(what = "re-highlighted before logout") {
                    it == setOf(412L)
                }
                session.logout()
                assertTrue(session.parcelHighlightedLocalIds.value.isEmpty())
                assertFalse(session.parcelObjectHighlight.value.active)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
