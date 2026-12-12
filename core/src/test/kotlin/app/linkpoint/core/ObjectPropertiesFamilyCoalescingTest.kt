package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Verifies O(1) mutable backing updates, coalesced StateFlow snapshot publication,
 * batched `UUIDNameRequest` / `UUIDGroupNameRequest` dispatch, clean teardown cancellation,
 * and 1,500-reply JVM latency for `Incoming.ObjectPropertiesFamily`.
 */
class ObjectPropertiesFamilyCoalescingTest {

    private val noopHttp = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)

    private suspend fun <T> eventually(timeoutMs: Long = 5_000, what: String, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(20)
        }
        throw AssertionError("timed out waiting for $what")
    }

    private fun fakeLogin(sim: FakeSim): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        inventoryRootId = null,
        inventorySkeleton = emptyList(),
        buddies = emptyList(),
        activeGestures = emptyList(),
        mapServerUrl = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun familyReply(
        index: Int,
        objectId: UUID = UUID(0x2000L, index.toLong()),
        ownerId: UUID = UUID(0x3000L, index.toLong()),
        groupId: UUID = UUID(0L, 0L),
        name: String = "  Object #$index  ",
        description: String = "Description #$index",
    ): Incoming.ObjectPropertiesFamily = Incoming.ObjectPropertiesFamily(
        requestFlags = 0L,
        objectId = objectId,
        ownerId = ownerId,
        groupId = groupId,
        name = name,
        description = description,
        baseMask = 0x7FFFFFFFL,
        ownerMask = 0x7FFFFFFFL,
        groupMask = 0x7FFFFFFFL,
        everyoneMask = 0x7FFFFFFFL,
        nextOwnerMask = 0x7FFFFFFFL,
        saleType = 0,
        salePrice = 0,
        lastOwnerId = UUID(0L, 0L),
    )

    @Test
    fun knownNameIsImmediateWhileStateFlowsCoalesceUntilFlush() = runBlocking<Unit> {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                // Use a long flush window so StateFlow publication stays deterministically pending until manual flush.
                val session = ViewerSession(
                    http = noopHttp,
                    scope = scope,
                    objectMetadataFlushWindowMs = 5_000L,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(fakeLogin(sim))
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val baselineNameReqCount = sim.received.count { it == Msg.UUIDNameRequest }
                val baselineGroupNameReqCount = sim.received.count { it == Msg.UUIDGroupNameRequest }

                val ownerReplies = (1..19).map { familyReply(it) }
                val groupObjId = UUID(0x2000L, 999L)
                val groupId = UUID(0x4000L, 999L)
                val groupReply = familyReply(
                    index = 999,
                    objectId = groupObjId,
                    ownerId = UUID(0L, 0L),
                    groupId = groupId,
                    name = "Guild Kiosk",
                    description = "Group owned",
                )

                for (reply in ownerReplies) {
                    session.handleObjectPropertiesFamily(reply)
                }
                session.handleObjectPropertiesFamily(groupReply)

                // Immediate availability via knownName() and objectPropertiesFor().
                for (reply in ownerReplies) {
                    assertEquals(reply.name.trim(), session.knownName(reply.objectId))
                    assertEquals(reply.name, session.objectPropertiesFor(0L, reply.objectId)?.name)
                }
                assertEquals("Guild Kiosk", session.knownName(groupObjId))

                // StateFlows remain coalesced (unpublished) before the flush window elapses.
                assertTrue(
                    "objectProperties StateFlow should remain empty before flush",
                    session.objectProperties.value.isEmpty(),
                )
                assertFalse(
                    "knownNames StateFlow should not yet contain coalesced object names before flush",
                    session.knownNames.value.containsKey(ownerReplies.first().objectId),
                )
                assertTrue(
                    "objectOwners StateFlow should remain empty before flush",
                    session.objectOwners.value.isEmpty(),
                )
                assertTrue(
                    "groupOwnedObjects StateFlow should remain empty before flush",
                    session.groupOwnedObjects.value.isEmpty(),
                )
                assertEquals(
                    "Owner UUIDNameRequest packets should be buffered until flush",
                    baselineNameReqCount,
                    sim.received.count { it == Msg.UUIDNameRequest },
                )

                // Deterministic flush publishes all snapshots and batches name requests.
                session.flushPendingObjectMetadata()

                assertEquals(20, session.objectProperties.value.size)
                assertEquals(20, session.objectOwners.value.size)
                assertTrue(session.groupOwnedObjects.value.contains(groupObjId))
                for (reply in ownerReplies) {
                    assertEquals(reply.name.trim(), session.knownNames.value[reply.objectId])
                    assertEquals(reply.ownerId, session.objectOwners.value[reply.objectId])
                }
                assertEquals("Guild Kiosk", session.knownNames.value[groupObjId])
                assertEquals(groupId, session.objectOwners.value[groupObjId])

                // 19 distinct owners must be batched into a single UUIDNameRequest packet (chunked by 50).
                val nameReqPackets = eventually(what = "batched UUIDNameRequest") {
                    val count = sim.received.count { it == Msg.UUIDNameRequest } - baselineNameReqCount
                    if (count >= 1) count else null
                }
                assertEquals("19 distinct owners should be sent in 1 batched UUIDNameRequest", 1, nameReqPackets)

                val groupReqPackets = eventually(what = "batched UUIDGroupNameRequest") {
                    val count = sim.received.count { it == Msg.UUIDGroupNameRequest } - baselineGroupNameReqCount
                    if (count >= 1) count else null
                }
                assertEquals("1 group owner should be sent in 1 UUIDGroupNameRequest", 1, groupReqPackets)

                // Verify the batched UUIDNameRequest actually carries all 19 owner UUIDs.
                val requestedOwners = sim.packets
                    .filter { it.first == Msg.UUIDNameRequest }
                    .drop(baselineNameReqCount)
                    .flatMap { (_, body) ->
                        val r = WireReader(body)
                        val n = r.u8()
                        List(n) { r.uuid() }
                    }
                    .toSet()
                assertEquals(ownerReplies.map { it.ownerId }.toSet(), requestedOwners)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun automaticCoalescedFlushPublishesAndBatchesAcrossDefaultWindow() = runBlocking<Unit> {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(http = noopHttp, scope = scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(fakeLogin(sim))
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val baselineNameReqCount = sim.received.count { it == Msg.UUIDNameRequest }

                val replies = (1..120).map { familyReply(it) }
                for (reply in replies) {
                    session.handleObjectPropertiesFamily(reply)
                }

                // Wait for the automatic 75 ms coalescing window to publish all 120 replies.
                eventually(what = "automatic coalesced metadata flush") {
                    if (session.objectProperties.value.size == 120 &&
                        session.objectOwners.value.size == 120 &&
                        session.knownNames.value.containsKey(replies.last().objectId)
                    ) {
                        true
                    } else {
                        null
                    }
                }

                // 120 distinct owners chunked by 50 -> 3 UDP packets (not 120).
                val sentNameRequests = eventually(what = "batched UUIDNameRequest packets") {
                    val count = sim.received.count { it == Msg.UUIDNameRequest } - baselineNameReqCount
                    if (count >= 3) count else null
                }
                assertEquals("120 owners should batch into 3 UUIDNameRequest packets (50+50+20)", 3, sentNameRequests)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun logoutAndTeardownCancelPendingFlushWithoutLeakingStaleState() = runBlocking<Unit> {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(
                    http = noopHttp,
                    scope = scope,
                    objectMetadataFlushWindowMs = 150L,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(fakeLogin(sim))
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val replies = (1..10).map { familyReply(it) }
                for (reply in replies) {
                    session.handleObjectPropertiesFamily(reply)
                }
                assertEquals("Object #1", session.knownName(replies.first().objectId))
                assertTrue(session.objectProperties.value.isEmpty())

                session.logout()
                assertEquals(ConnectionState.DISCONNECTED, session.state.value)
                assertTrue(session.objectProperties.value.isEmpty())
                assertTrue(session.knownNames.value.isEmpty())
                assertTrue(session.objectOwners.value.isEmpty())
                assertTrue(session.groupOwnedObjects.value.isEmpty())
                assertNull(session.knownName(replies.first().objectId))

                // Wait well past the scheduled 150 ms window and verify no stale flush fires after teardown.
                delay(250L)
                assertTrue("Stale flush must not repopulate objectProperties after teardown", session.objectProperties.value.isEmpty())
                assertTrue("Stale flush must not repopulate knownNames after teardown", session.knownNames.value.isEmpty())
                assertTrue("Stale flush must not repopulate objectOwners after teardown", session.objectOwners.value.isEmpty())
                assertNull(session.knownName(replies.first().objectId))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun benchmark1500ObjectPropertiesFamilyRepliesMedianUnder15Ms() = runBlocking<Unit> {
        val replies = List(1_500) { i -> familyReply(i + 1) }

        fun runSinglePass(): Double {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(
                    http = noopHttp,
                    scope = scope,
                    objectMetadataFlushWindowMs = 75L,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
                val startNs = System.nanoTime()
                for (reply in replies) {
                    session.handleObjectPropertiesFamily(reply)
                }
                session.flushPendingObjectMetadata()
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                assertEquals(1_500, session.objectProperties.value.size)
                assertEquals(1_500, session.objectOwners.value.size)
                assertEquals(1_500, session.knownNames.value.size)
                return elapsedMs
            } finally {
                scope.cancel()
            }
        }

        // Warmup JIT
        repeat(3) { runSinglePass() }

        val samplesMs = List(9) { runSinglePass() }.sorted()
        val medianMs = samplesMs[samplesMs.size / 2]
        println("ObjectPropertiesFamily 1,500-reply benchmark median: %.3f ms (samples: %s)".format(
            medianMs,
            samplesMs.joinToString(", ") { "%.3f".format(it) },
        ))
        assertTrue(
            "Expected 1,500 ObjectPropertiesFamily replies median < 15.0 ms, was %.3f ms".format(medianMs),
            medianMs < 15.0,
        )
    }
}
