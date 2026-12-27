package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Verifies [ViewerSession.handleObjectProperties] overwrites cached `touchName` and `sitName`
 * directly (so `llSetTouchText("")` and `llSetSitText("")` clear stale labels) while
 * [ViewerSession.handleObjectPropertiesFamily] continues to preserve cached labels.
 */
class ObjectPropertiesMergeTest {

    private val noopHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)

    private fun withSession(block: (ViewerSession) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = createTestViewerSession(http = noopHttp, scope = scope)
            block(session)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun emptyTouchNameAndSitNameClearCachedLabelsWhilePreservingOtherFallbacks() = withSession { session ->
        val objectId = UUID(0x1000L, 1L)
        val ownerId = UUID(0x2000L, 1L)
        val creatorId = UUID(0x3000L, 1L)
        val groupId = UUID(0x4000L, 1L)
        val lastOwnerId = UUID(0x5000L, 1L)

        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        creatorId = creatorId,
                        ownerId = ownerId,
                        groupId = groupId,
                        lastOwnerId = lastOwnerId,
                        baseMask = 0x11L,
                        ownerMask = 0x22L,
                        groupMask = 0x33L,
                        everyoneMask = 0x44L,
                        nextOwnerMask = 0x55L,
                        saleType = 1,
                        salePrice = 25,
                        name = "Custom Console",
                        description = "Interactive terminal",
                        touchName = "Activate",
                        sitName = "Operate",
                    ),
                ),
            ),
        )

        val initial = session.objectProperties.value[objectId]
        assertNotNull(initial)
        assertEquals("Activate", initial!!.touchName)
        assertEquals("Operate", initial.sitName)

        // Incoming ObjectProperties with empty touchName/sitName (e.g. after llSetTouchText("") / llSetSitText("")).
        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        creatorId = null,
                        ownerId = null,
                        groupId = null,
                        lastOwnerId = null,
                        baseMask = 0L,
                        ownerMask = 0L,
                        groupMask = 0L,
                        everyoneMask = 0L,
                        nextOwnerMask = 0L,
                        saleType = 0,
                        salePrice = 0,
                        name = "",
                        description = "",
                        touchName = "",
                        sitName = "",
                    ),
                ),
            ),
        )

        val cleared = session.objectProperties.value[objectId]
        assertNotNull(cleared)
        assertEquals("", cleared!!.touchName)
        assertEquals("", cleared.sitName)
        assertEquals("", session.objectPropertiesFor(0L, objectId)?.touchName)
        assertEquals("", session.objectPropertiesFor(0L, objectId)?.sitName)
        // Other fields still retain fallback behavior.
        assertEquals("Custom Console", cleared.name)
        assertEquals("Interactive terminal", cleared.description)
        assertEquals(ownerId, cleared.ownerId)
        assertEquals(creatorId, cleared.creatorId)
        assertEquals(groupId, cleared.groupId)
        assertEquals(lastOwnerId, cleared.lastOwnerId)
        assertEquals(0x11L, cleared.baseMask)
        assertEquals(0x22L, cleared.ownerMask)
        assertEquals(0x33L, cleared.groupMask)
        assertEquals(0x44L, cleared.everyoneMask)
        assertEquals(0x55L, cleared.nextOwnerMask)
    }

    @Test
    fun touchNameAndSitNameUpdateIndependentlyAndAcceptWhitespaceOverwrite() = withSession { session ->
        val objectId = UUID(0x1000L, 2L)

        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        name = "Bench",
                        touchName = "Ring Bell",
                        sitName = "Relax",
                    ),
                ),
            ),
        )

        // Clear only touchName; keep sitName non-empty.
        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        name = "Bench",
                        touchName = "",
                        sitName = "Relax",
                    ),
                ),
            ),
        )
        assertEquals("", session.objectProperties.value[objectId]?.touchName)
        assertEquals("Relax", session.objectProperties.value[objectId]?.sitName)

        // Restore touchName and clear only sitName.
        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        name = "Bench",
                        touchName = "Knock",
                        sitName = "",
                    ),
                ),
            ),
        )
        assertEquals("Knock", session.objectProperties.value[objectId]?.touchName)
        assertEquals("", session.objectProperties.value[objectId]?.sitName)

        // Whitespace-only values overwrite directly without falling back to prior labels.
        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        name = "Bench",
                        touchName = "   ",
                        sitName = "  ",
                    ),
                ),
            ),
        )
        assertEquals("   ", session.objectProperties.value[objectId]?.touchName)
        assertEquals("  ", session.objectProperties.value[objectId]?.sitName)
    }

    @Test
    fun followUpObjectPropertiesFamilyPreservesNonEmptyTouchAndSitNames() = withSession { session ->
        val objectId = UUID(0x1000L, 3L)
        val ownerId = UUID(0x2000L, 3L)

        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        ownerId = ownerId,
                        name = "Portal",
                        description = "Old desc",
                        touchName = "Teleport",
                        sitName = "Ride",
                    ),
                ),
            ),
        )

        // ObjectPropertiesFamily omits touchName and sitName on the wire and must preserve cached values.
        session.handleObjectPropertiesFamily(
            Incoming.ObjectPropertiesFamily(
                requestFlags = 0L,
                objectId = objectId,
                ownerId = ownerId,
                groupId = UUID(0L, 0L),
                name = "Portal Updated",
                description = "New desc",
                baseMask = 0x7FFFFFFFL,
                ownerMask = 0x7FFFFFFFL,
                groupMask = 0x7FFFFFFFL,
                everyoneMask = 0x7FFFFFFFL,
                nextOwnerMask = 0x7FFFFFFFL,
                saleType = 0,
                salePrice = 0,
                lastOwnerId = UUID(0L, 0L),
            ),
        )
        session.flushPendingObjectMetadata()

        val updated = session.objectProperties.value[objectId]
        assertNotNull(updated)
        assertEquals("Portal Updated", updated!!.name)
        assertEquals("New desc", updated.description)
        assertEquals("Teleport", updated.touchName)
        assertEquals("Ride", updated.sitName)
    }

    @Test
    fun creationDatePreservesNonZeroValueAcrossMergesAndFamilyUpdates() = withSession { session ->
        val objectId = UUID(0x1000L, 4L)
        val ownerId = UUID(0x2000L, 4L)
        val initialCreationUs = 1_741_910_400_000_000L
        val updatedCreationUs = 1_742_000_000_000_000L

        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        ownerId = ownerId,
                        name = "Oak Chair",
                        creationDate = initialCreationUs,
                    ),
                ),
            ),
        )
        assertEquals(initialCreationUs, session.objectProperties.value[objectId]?.creationDate)

        // Follow-up ObjectProperties with creationDate = 0L preserves existing non-zero timestamp.
        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        ownerId = ownerId,
                        name = "Oak Chair",
                        creationDate = 0L,
                    ),
                ),
            ),
        )
        assertEquals(initialCreationUs, session.objectProperties.value[objectId]?.creationDate)

        // Follow-up ObjectPropertiesFamily also preserves cached creationDate.
        session.handleObjectPropertiesFamily(
            Incoming.ObjectPropertiesFamily(
                requestFlags = 0L,
                objectId = objectId,
                ownerId = ownerId,
                groupId = UUID(0L, 0L),
                name = "Oak Chair",
                description = "Frame",
                baseMask = 0x7FFFFFFFL,
                ownerMask = 0x7FFFFFFFL,
                groupMask = 0x7FFFFFFFL,
                everyoneMask = 0x7FFFFFFFL,
                nextOwnerMask = 0x7FFFFFFFL,
                saleType = 0,
                salePrice = 0,
                lastOwnerId = UUID(0L, 0L),
            ),
        )
        session.flushPendingObjectMetadata()
        assertEquals(initialCreationUs, session.objectProperties.value[objectId]?.creationDate)

        // Follow-up ObjectProperties with a newer non-zero creationDate updates the stored value.
        session.handleObjectProperties(
            Incoming.ObjectProperties(
                listOf(
                    ObjectInspectInfo(
                        objectId = objectId,
                        ownerId = ownerId,
                        name = "Oak Chair",
                        creationDate = updatedCreationUs,
                    ),
                ),
            ),
        )
        assertEquals(updatedCreationUs, session.objectProperties.value[objectId]?.creationDate)
    }

    @Test
    fun renameObjectSeedsBaselineObjectPropertiesAndPreservesSimulatorFieldsOnArrival() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sinkSocket = DatagramSocket(0)
        var circuit: Circuit? = null
        try {
            val session = createTestViewerSession(http = noopHttp, scope = scope)
            circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress("127.0.0.1", sinkSocket.localPort),
                resendIntervalMs = 60_000L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ).also { it.start() }
            session.circuit = circuit
            session.agentIdBacking = UUID(0x10L, 1L)
            session.sessionIdBacking = UUID(0x20L, 1L)
            session._state.value = ConnectionState.CONNECTED

            val localId = 4242L
            val fullId = UUID(0x9000L, 4242L)
            session.scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                ),
            )
            assertNull(session.objectProperties.value[fullId])

            // Renaming a newly rezzed prim before ObjectProperties arrives seeds a baseline entry.
            session.renameObject(localId, "Studio Pillar", "North arch support")
            val seeded = session.objectProperties.value[fullId]
            assertNotNull(seeded)
            assertEquals("Studio Pillar", seeded!!.name)
            assertEquals("North arch support", seeded.description)
            assertNull(seeded.ownerId)
            assertEquals(0L, seeded.ownerMask)

            // Subsequent simulator ObjectProperties fills in authoritative ownership/permission fields.
            val ownerId = UUID(0x7000L, 1L)
            val creatorId = UUID(0x7000L, 2L)
            session.handleObjectProperties(
                Incoming.ObjectProperties(
                    listOf(
                        ObjectInspectInfo(
                            objectId = fullId,
                            creatorId = creatorId,
                            ownerId = ownerId,
                            baseMask = 0x7FFFFFFFL,
                            ownerMask = 0x7FFFFFFFL,
                            name = "Studio Pillar",
                            description = "North arch support",
                            creationDate = 1_700_000_000_000_000L,
                        ),
                    ),
                ),
            )
            val afterSim = session.objectProperties.value[fullId]!!
            assertEquals(ownerId, afterSim.ownerId)
            assertEquals(creatorId, afterSim.creatorId)
            assertEquals(0x7FFFFFFFL, afterSim.ownerMask)
            assertEquals(1_700_000_000_000_000L, afterSim.creationDate)

            // A subsequent rename updates name/description while preserving unrelated simulator fields.
            session.renameObject(localId, "Studio Pillar B", "South arch support")
            val afterSecondRename = session.objectProperties.value[fullId]!!
            assertEquals("Studio Pillar B", afterSecondRename.name)
            assertEquals("South arch support", afterSecondRename.description)
            assertEquals(ownerId, afterSecondRename.ownerId)
            assertEquals(creatorId, afterSecondRename.creatorId)
            assertEquals(0x7FFFFFFFL, afterSecondRename.ownerMask)
            assertEquals(1_700_000_000_000_000L, afterSecondRename.creationDate)
        } finally {
            circuit?.close()
            sinkSocket.close()
            scope.cancel()
        }
    }
}
