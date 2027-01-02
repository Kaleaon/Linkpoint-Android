package app.linkpoint.core.sim

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitObject
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

class LocalGridLinksetSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun takeCopyAndTakeDeduplicatedLinksetPreservesAllFieldsOnNormalRezAndRestore(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-linkset-take-rez").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val observerSession = createTestViewerSession(http, scope)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val observerLogin = LoginClient.login(http, LoginRequest(grid, "Observer Linkset", "local", deviceId = "obs-ls"))
            observerSession.connect(observerLogin)
            assertEquals(ConnectionState.CONNECTED, observerSession.state.value)

            val builderLogin = LoginClient.login(http, LoginRequest(grid, "Builder Linkset", "local", deviceId = "bld-ls"))
            val builderAgentId = UUID.fromString(builderLogin.agentId)
            val builderSessionId = UUID.fromString(builderLogin.sessionId)
            val objectsFolderId = builderLogin.inventorySkeleton.first { it.typeDefault == 6 }.id

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(builderLogin.circuitCode, builderSessionId, builderAgentId))
            val _ = sendUdp(Messages.completeAgentMovement(builderAgentId, builderSessionId, builderLogin.circuitCode))

            val originalLinkset = buildRichThreePrimLinkset(
                baseLocalId = 500L,
                rootName = "Studio Sofa",
                rootPos = Vec3(140f, 145f, LocalGridServer.TERRAIN_HEIGHT + 2.5f),
                ownerId = builderAgentId,
            )
            server.replaceSceneObjects(originalLinkset)
            val origRoot = originalLinkset[0]
            val origChild1 = originalLinkset[1]
            val origChild2 = originalLinkset[2]

            // 1. DEST_TAKE_COPY leaves all 3 prims in world and creates 1 inventory item backed by the full snapshot.
            val takeCopyTx = UUID.randomUUID()
            val takeCopySeq = sendUdp(
                Messages.deRezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localIds = listOf(origRoot.localId),
                    destination = Messages.DEST_TAKE_COPY,
                    destFolderId = objectsFolderId,
                    transactionId = takeCopyTx,
                ),
            )
            var takeCopyAcked = false
            var takeCopyDeRezAck = false
            var takeCopyItems: List<InventoryItem>? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && takeCopySeq in parsePacketAcks(body)) takeCopyAcked = true
                if (msgId == Msg.DeRezAck) {
                    val ack = Messages.parse(msgId, body) as Incoming.DeRezAck
                    if (ack.transactionId == takeCopyTx && ack.success) takeCopyDeRezAck = true
                }
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == takeCopyTx) takeCopyItems = bulk.items
                }
                takeCopyAcked && takeCopyDeRezAck && takeCopyItems != null
            }
            assertTrue("Expected PacketAck and DeRezAck for take copy", takeCopyAcked && takeCopyDeRezAck)
            assertEquals("Expected single inventory item for 3-prim linkset", 1, takeCopyItems?.size)
            assertEquals(
                setOf(origRoot.localId, origChild1.localId, origChild2.localId),
                server.sceneObjectsSnapshot().map { it.localId }.toSet(),
            )

            // 2. DEST_TAKE_TO_INVENTORY with both root and child IDs deduplicates to 1 item and kills all 3 prims.
            val takeTx = UUID.randomUUID()
            val takeSeq = sendUdp(
                Messages.deRezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localIds = listOf(origRoot.localId, origChild1.localId, origChild2.localId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objectsFolderId,
                    transactionId = takeTx,
                ),
            )
            var takeAcked = false
            val killedIds = HashSet<Long>()
            var takenItems: List<InventoryItem>? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && takeSeq in parsePacketAcks(body)) takeAcked = true
                if (msgId == Msg.KillObject) killedIds += parseKillObjectIds(body)
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == takeTx) takenItems = bulk.items
                }
                takeAcked &&
                    takenItems != null &&
                    killedIds.containsAll(listOf(origRoot.localId, origChild1.localId, origChild2.localId))
            }
            assertTrue("Expected PacketAck for take", takeAcked)
            assertEquals("Expected deduplicated single inventory item", 1, takenItems?.size)
            assertTrue(
                "Expected KillObject for root and all linked children, got $killedIds",
                killedIds.containsAll(listOf(origRoot.localId, origChild1.localId, origChild2.localId)),
            )
            assertTrue("Expected zero orphaned prims in sceneObjects", server.sceneObjectsSnapshot().isEmpty())

            // 3. Normal RezObject (restoreSavedTransform = false) spawns full 3-prim linkset at rayEnd with all fields intact.
            val takenItem = takenItems!!.single()
            val rezTargetPos = Vec3(112f, 118f, LocalGridServer.TERRAIN_HEIGHT + 4.0f)
            val rezSeq = sendUdp(
                Messages.rezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    itemId = takenItem.id,
                    folderId = takenItem.parentId,
                    assetId = takenItem.assetId ?: UUID(0, 0),
                    invType = takenItem.invType,
                    assetType = takenItem.assetType,
                    rayStart = Vec3(110f, 115f, LocalGridServer.SPAWN_Z),
                    rayEnd = rezTargetPos,
                    name = takenItem.name,
                    description = takenItem.description,
                ),
            )
            var rezAcked = false
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && rezSeq in parsePacketAcks(body)) rezAcked = true
                rezAcked && server.sceneObjectsSnapshot().size == 3
            }
            assertTrue("Expected PacketAck for RezObject", rezAcked)

            val rezzedPrims = server.sceneObjectsSnapshot()
            assertEquals("Expected 3 prims rezzed", 3, rezzedPrims.size)
            val rezzedRoot = rezzedPrims.first { it.parentId == 0L }
            val rezzedChildren = rezzedPrims.filter { it.parentId == rezzedRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, rezzedChildren.size)

            // Fresh IDs allocated, root placed at requested ray-end position, rotation & scale preserved.
            assertNotEquals(origRoot.localId, rezzedRoot.localId)
            assertNotEquals(origRoot.fullId, rezzedRoot.fullId)
            assertEquals(rezTargetPos.x, rezzedRoot.x, 0.01f)
            assertEquals(rezTargetPos.y, rezzedRoot.y, 0.01f)
            assertEquals(rezTargetPos.z, rezzedRoot.z, 0.01f)
            assertLinksetPrimFieldsPreserved(origRoot, rezzedRoot)
            assertLinksetPrimFieldsPreserved(origChild1, rezzedChildren[0])
            assertLinksetPrimFieldsPreserved(origChild2, rezzedChildren[1])
            assertEquals(rezzedRoot.localId, rezzedChildren[0].parentId)
            assertEquals(rezzedRoot.localId, rezzedChildren[1].parentId)

            // Task inventory parentId remapped to each prim's new fullId.
            assertEquals(rezzedRoot.fullId, rezzedRoot.taskInventory.single().parentId)
            assertEquals(rezzedChildren[0].fullId, rezzedChildren[0].taskInventory.single().parentId)

            // Observer peer received ObjectUpdate broadcasts for root and all linked children.
            val _ = observerSession.scene.awaitObject(rezzedRoot.localId, timeoutMs = 3_000L)
            val _ = observerSession.scene.awaitObject(rezzedChildren[0].localId, timeoutMs = 3_000L)
            val _ = observerSession.scene.awaitObject(rezzedChildren[1].localId, timeoutMs = 3_000L)

            // 4. RezRestoreToWorld (restoreSavedTransform = true) restores the full linkset at saved root coordinates.
            server.replaceSceneObjects(emptyList())
            val restoreSeq = sendUdp(
                Messages.rezRestoreToWorld(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    itemId = takenItem.id,
                    folderId = takenItem.parentId,
                    assetId = takenItem.assetId ?: UUID(0, 0),
                    invType = takenItem.invType,
                    assetType = takenItem.assetType,
                    name = takenItem.name,
                    description = takenItem.description,
                ),
            )
            var restoreAcked = false
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && restoreSeq in parsePacketAcks(body)) restoreAcked = true
                restoreAcked && server.sceneObjectsSnapshot().size == 3
            }
            assertTrue("Expected PacketAck for RezRestoreToWorld", restoreAcked)
            val restoredPrims = server.sceneObjectsSnapshot()
            assertEquals(3, restoredPrims.size)
            val restoredRoot = restoredPrims.first { it.parentId == 0L }
            val restoredChildren = restoredPrims.filter { it.parentId == restoredRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, restoredChildren.size)
            assertEquals(origRoot.x, restoredRoot.x, 0.01f)
            assertEquals(origRoot.y, restoredRoot.y, 0.01f)
            assertEquals(origRoot.z, restoredRoot.z, 0.01f)
            assertLinksetPrimFieldsPreserved(origRoot, restoredRoot)
            assertLinksetPrimFieldsPreserved(origChild1, restoredChildren[0])
            assertLinksetPrimFieldsPreserved(origChild2, restoredChildren[1])
        } finally {
            socket.close()
            val _ = runCatching { observerSession.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun copyInventoryItemPreservesAssetIdSnapshotAndRezzesDistinctLinksetCopy(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-linkset-copy").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Copy Tester", "local", deviceId = "copy-ls"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val objectsFolderId = login.inventorySkeleton.first { it.typeDefault == 6 }.id

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            val originalLinkset = buildRichThreePrimLinkset(
                baseLocalId = 600L,
                rootName = "Gallery Bench",
                rootPos = Vec3(132f, 136f, LocalGridServer.TERRAIN_HEIGHT + 1.5f),
                ownerId = agentId,
            )
            server.replaceSceneObjects(originalLinkset)

            // Take the 3-prim linkset into inventory.
            val takeTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(originalLinkset[0].localId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objectsFolderId,
                    transactionId = takeTx,
                ),
            )
            var takenItem: InventoryItem? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == takeTx) takenItem = bulk.items.singleOrNull()
                }
                takenItem != null && server.sceneObjectsSnapshot().isEmpty()
            }
            val originalItem = requireNotNull(takenItem)

            // Copy the inventory item via CopyInventoryItem (backed by AccountInventory.copyItem).
            val copySeq = sendUdp(
                Messages.copyInventoryItem(
                    agentId = agentId,
                    sessionId = sessionId,
                    oldItemId = originalItem.id,
                    newFolderId = objectsFolderId,
                    newName = "Gallery Bench Copy",
                    callbackId = 77L,
                ),
            )
            var copyAcked = false
            var copiedItem: InventoryItem? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && copySeq in parsePacketAcks(body)) copyAcked = true
                if (msgId == Msg.UpdateCreateInventoryItem) {
                    val created = Messages.parse(msgId, body) as Incoming.UpdateCreateInventoryItem
                    if (created.simApproved) {
                        copiedItem = created.items.firstOrNull { it.name == "Gallery Bench Copy" }
                    }
                }
                copyAcked && copiedItem != null
            }
            val copy = requireNotNull(copiedItem)
            assertNotEquals("Copy must have a distinct item ID", originalItem.id, copy.id)
            assertEquals("Copy must preserve assetId for snapshot lookup", originalItem.assetId, copy.assetId)

            // Rez both the original and the copy at distinct positions.
            val posA = Vec3(120f, 120f, LocalGridServer.TERRAIN_HEIGHT + 2f)
            val posB = Vec3(150f, 150f, LocalGridServer.TERRAIN_HEIGHT + 2f)
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = originalItem.id,
                    folderId = originalItem.parentId,
                    assetId = originalItem.assetId ?: UUID(0, 0),
                    invType = originalItem.invType,
                    assetType = originalItem.assetType,
                    rayStart = Vec3(120f, 118f, LocalGridServer.SPAWN_Z),
                    rayEnd = posA,
                    name = originalItem.name,
                    description = originalItem.description,
                ),
            )
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = copy.id,
                    folderId = copy.parentId,
                    assetId = copy.assetId ?: UUID(0, 0),
                    invType = copy.invType,
                    assetType = copy.assetType,
                    rayStart = Vec3(150f, 148f, LocalGridServer.SPAWN_Z),
                    rayEnd = posB,
                    name = copy.name,
                    description = copy.description,
                ),
            )
            val _ = receiveUntil(socket) { _, _ -> server.sceneObjectsSnapshot().size == 6 }

            val allPrims = server.sceneObjectsSnapshot()
            assertEquals("Expected 6 prims across both rezzed linksets", 6, allPrims.size)
            assertEquals("All 6 prims must have unique localIds", 6, allPrims.map { it.localId }.toSet().size)
            assertEquals("All 6 prims must have unique fullIds", 6, allPrims.map { it.fullId }.toSet().size)

            val rootA = allPrims.first { it.parentId == 0L && it.name == "Gallery Bench" }
            val rootB = allPrims.first { it.parentId == 0L && it.name == "Gallery Bench Copy" }
            val childrenA = allPrims.filter { it.parentId == rootA.localId }.sortedBy { it.linkOrder }
            val childrenB = allPrims.filter { it.parentId == rootB.localId }.sortedBy { it.linkOrder }
            assertEquals(2, childrenA.size)
            assertEquals(2, childrenB.size)

            assertEquals(posA.x, rootA.x, 0.01f)
            assertEquals(posB.x, rootB.x, 0.01f)
            assertLinksetPrimFieldsPreserved(originalLinkset[0], rootB)
            assertLinksetPrimFieldsPreserved(originalLinkset[1], childrenB[0])
            assertLinksetPrimFieldsPreserved(originalLinkset[2], childrenB[1])
            assertEquals(rootB.fullId, rootB.taskInventory.single().parentId)
            assertEquals(childrenB[0].fullId, childrenB[0].taskInventory.single().parentId)
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun deRezTrashAndReturnRemoveFullLinksetAndUnseatPeerSeatedOnChild(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-linkset-trash-return").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Seat Tester", "local", deviceId = "seat-ls"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val trashFolderId = login.inventorySkeleton.first { it.typeDefault == 14 }.id
            val lostAndFoundFolderId = login.inventorySkeleton.first { it.typeDefault == 16 }.id

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            val linkset1 = buildRichThreePrimLinkset(
                baseLocalId = 700L,
                rootName = "Trashable Chair",
                rootPos = Vec3(128f, 128f, LocalGridServer.TERRAIN_HEIGHT + 1.0f),
                ownerId = agentId,
            )
            val linkset2 = buildRichThreePrimLinkset(
                baseLocalId = 800L,
                rootName = "Returnable Desk",
                rootPos = Vec3(136f, 136f, LocalGridServer.TERRAIN_HEIGHT + 1.0f),
                ownerId = agentId,
            )
            server.replaceSceneObjects(linkset1 + linkset2)

            // Sit the peer on linkset1's first child prim.
            val sitChild = linkset1[1]
            val _ = sendUdp(Messages.agentRequestSit(agentId, sessionId, sitChild.fullId))
            val sitConfirmSeq = sendUdp(Messages.agentSit(agentId, sessionId))
            var sitAcked = false
            var sawSitAnimation = false
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && sitConfirmSeq in parsePacketAcks(body)) sitAcked = true
                if (msgId == Msg.AvatarAnimation) {
                    val anim = Messages.parse(msgId, body) as Incoming.AvatarAnimation
                    if (anim.avatarId == agentId && AvatarAnimations.PRIM_SIT_ID in anim.animations) {
                        sawSitAnimation = true
                    }
                }
                sitAcked && sawSitAnimation
            }
            assertTrue("Expected PacketAck and PRIM_SIT_ID animation for AgentSit on child prim", sitAcked && sawSitAnimation)

            // 1. DEST_TRASH on linkset1 root removes all 3 prims, kills all 3 localIds, puts 1 item in Trash, and unseats peer.
            val trashTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(linkset1[0].localId),
                    destination = Messages.DEST_TRASH,
                    destFolderId = trashFolderId,
                    transactionId = trashTx,
                ),
            )
            val trashKilled = HashSet<Long>()
            var trashedItem: InventoryItem? = null
            var sawUnseatedAnimation = false
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.KillObject) trashKilled += parseKillObjectIds(body)
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == trashTx) trashedItem = bulk.items.singleOrNull()
                }
                if (msgId == Msg.AvatarAnimation) {
                    val anim = Messages.parse(msgId, body) as Incoming.AvatarAnimation
                    if (anim.avatarId == agentId && AvatarAnimations.PRIM_SIT_ID !in anim.animations) {
                        sawUnseatedAnimation = true
                    }
                }
                trashedItem != null &&
                    sawUnseatedAnimation &&
                    trashKilled.containsAll(linkset1.map { it.localId })
            }
            assertEquals(trashFolderId, trashedItem?.parentId)
            assertTrue("Expected peer seated on child prim to be unseated", sawUnseatedAnimation)
            assertTrue("Expected KillObject for all 3 trashed prims", trashKilled.containsAll(linkset1.map { it.localId }))
            assertEquals(linkset2.map { it.localId }.toSet(), server.sceneObjectsSnapshot().map { it.localId }.toSet())

            // 2. DEST_RETURN_TO_OWNER invoked with a child localId removes all 3 prims of linkset2 and puts 1 item in Lost & Found.
            val returnTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(linkset2[2].localId),
                    destination = Messages.DEST_RETURN_TO_OWNER,
                    destFolderId = Messages.NULL_UUID,
                    transactionId = returnTx,
                ),
            )
            val returnKilled = HashSet<Long>()
            var returnedItem: InventoryItem? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.KillObject) returnKilled += parseKillObjectIds(body)
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == returnTx) returnedItem = bulk.items.singleOrNull()
                }
                returnedItem != null && returnKilled.containsAll(linkset2.map { it.localId })
            }
            assertEquals(lostAndFoundFolderId, returnedItem?.parentId)
            assertTrue("Expected KillObject for all 3 returned prims", returnKilled.containsAll(linkset2.map { it.localId }))
            assertTrue("Expected empty scene after returning linkset2", server.sceneObjectsSnapshot().isEmpty())
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun iarImportedMultiPrimObjectResolvesLazilyFromXmlOnRezAndRestore(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-iar-lazy-rez").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Iar Builder", "local", deviceId = "iar-rez"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            val savedRootPos = Vec3(142.5f, 151.25f, LocalGridServer.TERRAIN_HEIGHT + 3.75f)
            val originalLinkset = buildRichThreePrimLinkset(
                baseLocalId = 900L,
                rootName = "IAR Studio Sofa",
                rootPos = savedRootPos,
                ownerId = agentId,
            )
            val origRoot = originalLinkset[0]
            val origChild1 = originalLinkset[1]
            val origChild2 = originalLinkset[2]
            val objectXmlBytes = LocalGridOarCodec.serializeSceneObjectGroup(origRoot, listOf(origChild1, origChild2))
                .toByteArray(Charsets.UTF_8)

            val folderId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val objectAssetId = UUID.randomUUID()
            val iarOut = ByteArrayOutputStream()
            val _ = LocalGridIarCodec.writeIar(
                folders = listOf(
                    IarArchiveFolder(id = folderId, parentId = null, name = "Furniture", path = "inventory/Furniture"),
                ),
                items = listOf(
                    IarArchiveItem(
                        id = itemId,
                        parentFolderId = folderId,
                        name = "IAR Studio Sofa",
                        description = "Imported from OpenSim IAR",
                        assetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                        invType = 6,
                        assetId = objectAssetId,
                        creatorId = agentId,
                        ownerMask = InventoryPermissions.PERM_CMT,
                        nextOwnerMask = InventoryPermissions.PERM_CMT,
                    ),
                ),
                assets = listOf(
                    IarArchiveAsset(
                        assetId = objectAssetId,
                        assetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                        path = "assets/${objectAssetId}_object.xml",
                        data = objectXmlBytes,
                    ),
                ),
                output = iarOut,
            )

            val summary = server.importIar(ByteArrayInputStream(iarOut.toByteArray()))
            assertEquals(1, summary.importedItemCount)
            assertEquals(1, summary.importedAssetCount)
            // Lazy parsing: importing IAR must not eagerly populate the snapshot cache.
            assertEquals(0, server.savedLinksetSnapshotCount)

            server.replaceSceneObjects(emptyList())
            val rezPos = Vec3(115f, 121f, LocalGridServer.TERRAIN_HEIGHT + 2.0f)
            val rezSeq = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = itemId,
                    folderId = folderId,
                    assetId = objectAssetId,
                    invType = 6,
                    assetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                    rayStart = Vec3(113f, 119f, LocalGridServer.SPAWN_Z),
                    rayEnd = rezPos,
                    name = "IAR Studio Sofa",
                    description = "Imported from OpenSim IAR",
                ),
            )
            var rezAcked = false
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && rezSeq in parsePacketAcks(body)) rezAcked = true
                rezAcked && server.sceneObjectsSnapshot().size == 3
            }
            assertTrue("Expected PacketAck for IAR RezObject", rezAcked)
            assertEquals("Expected parsed snapshot to be cached after first rez", 1, server.savedLinksetSnapshotCount)

            val rezzedPrims = server.sceneObjectsSnapshot()
            assertEquals(3, rezzedPrims.size)
            val rezzedRoot = rezzedPrims.first { it.parentId == 0L }
            val rezzedChildren = rezzedPrims.filter { it.parentId == rezzedRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, rezzedChildren.size)
            assertEquals(rezPos.x, rezzedRoot.x, 0.01f)
            assertEquals(rezPos.y, rezzedRoot.y, 0.01f)
            assertEquals(rezPos.z, rezzedRoot.z, 0.01f)
            assertXmlRoundTripPrimFieldsPreserved(origRoot, rezzedRoot, isRoot = true)
            assertEquals(origChild1.x, rezzedChildren[0].x, 0.01f)
            assertEquals(origChild1.y, rezzedChildren[0].y, 0.01f)
            assertEquals(origChild1.z, rezzedChildren[0].z, 0.01f)
            assertXmlRoundTripPrimFieldsPreserved(origChild1, rezzedChildren[0], isRoot = false)
            assertEquals(origChild2.x, rezzedChildren[1].x, 0.01f)
            assertEquals(origChild2.y, rezzedChildren[1].y, 0.01f)
            assertEquals(origChild2.z, rezzedChildren[1].z, 0.01f)
            assertXmlRoundTripPrimFieldsPreserved(origChild2, rezzedChildren[1], isRoot = false)
            assertEquals(rezzedRoot.fullId, rezzedRoot.taskInventory.single().parentId)
            assertEquals(rezzedChildren[0].fullId, rezzedChildren[0].taskInventory.single().parentId)

            // Evict cache and verify RezRestoreToWorld (restoreSavedTransform = true) restores saved XML root coordinates.
            server.clearSavedLinksetSnapshots()
            assertEquals(0, server.savedLinksetSnapshotCount)
            server.replaceSceneObjects(emptyList())
            val restoreSeq = sendUdp(
                Messages.rezRestoreToWorld(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = itemId,
                    folderId = folderId,
                    assetId = objectAssetId,
                    invType = 6,
                    assetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                    name = "IAR Studio Sofa",
                    description = "Imported from OpenSim IAR",
                ),
            )
            var restoreAcked = false
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.PacketAck && restoreSeq in parsePacketAcks(body)) restoreAcked = true
                restoreAcked && server.sceneObjectsSnapshot().size == 3
            }
            assertTrue("Expected PacketAck for IAR RezRestoreToWorld", restoreAcked)
            val restoredPrims = server.sceneObjectsSnapshot()
            assertEquals(3, restoredPrims.size)
            val restoredRoot = restoredPrims.first { it.parentId == 0L }
            val restoredChildren = restoredPrims.filter { it.parentId == restoredRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(savedRootPos.x, restoredRoot.x, 0.01f)
            assertEquals(savedRootPos.y, restoredRoot.y, 0.01f)
            assertEquals(savedRootPos.z, restoredRoot.z, 0.01f)
            assertXmlRoundTripPrimFieldsPreserved(origRoot, restoredRoot, isRoot = true)
            assertXmlRoundTripPrimFieldsPreserved(origChild1, restoredChildren[0], isRoot = false)
            assertXmlRoundTripPrimFieldsPreserved(origChild2, restoredChildren[1], isRoot = false)
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun cacheEvictionBeyond256SnapshotsRecoversBothIarAndDeRezzedObjectsFromXmlStore(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-lru-eviction-rez").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Eviction Tester", "local", deviceId = "lru-rez"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val objectsFolderId = login.inventorySkeleton.first { it.typeDefault == 6 }.id

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            // 1. Import an IAR multi-prim object.
            val iarLinkset = buildRichThreePrimLinkset(
                baseLocalId = 1000L,
                rootName = "Evicted IAR Object",
                rootPos = Vec3(130f, 130f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                ownerId = agentId,
            )
            val iarFolderId = UUID.randomUUID()
            val iarItemId = UUID.randomUUID()
            val iarAssetId = UUID.randomUUID()
            val iarOut = ByteArrayOutputStream()
            val _ = LocalGridIarCodec.writeIar(
                folders = listOf(IarArchiveFolder(iarFolderId, null, "Archive", "inventory/Archive")),
                items = listOf(
                    IarArchiveItem(
                        id = iarItemId,
                        parentFolderId = iarFolderId,
                        name = "Evicted IAR Object",
                        assetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                        invType = 6,
                        assetId = iarAssetId,
                        ownerMask = InventoryPermissions.PERM_CMT,
                        nextOwnerMask = InventoryPermissions.PERM_CMT,
                    ),
                ),
                assets = listOf(
                    IarArchiveAsset(
                        assetId = iarAssetId,
                        assetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                        path = "assets/${iarAssetId}_object.xml",
                        data = LocalGridOarCodec.serializeSceneObjectGroup(iarLinkset[0], iarLinkset.drop(1))
                            .toByteArray(Charsets.UTF_8),
                    ),
                ),
                output = iarOut,
            )
            val _ = server.importIar(ByteArrayInputStream(iarOut.toByteArray()))

            // 2. De-rez a second rich multi-prim linkset into inventory; verify XML is persisted in importedAssets.
            val deRezzedLinkset = buildRichThreePrimLinkset(
                baseLocalId = 1100L,
                rootName = "Evicted DeRezzed Object",
                rootPos = Vec3(144f, 148f, LocalGridServer.TERRAIN_HEIGHT + 3f),
                ownerId = agentId,
            )
            server.replaceSceneObjects(deRezzedLinkset)
            val takeTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(deRezzedLinkset[0].localId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objectsFolderId,
                    transactionId = takeTx,
                ),
            )
            var takenItem: InventoryItem? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == takeTx) takenItem = bulk.items.singleOrNull()
                }
                takenItem != null && server.sceneObjectsSnapshot().isEmpty()
            }
            val deRezzedItem = requireNotNull(takenItem)
            assertNotNull(
                "Expected de-rezzed linkset XML to be stored in importedAssets",
                server.importedAssetBytes(requireNotNull(deRezzedItem.assetId)),
            )

            // 3. Fill and overflow the 256-entry LRU snapshot cache with 270 distinct filler objects.
            val fillerCount = LocalGridServer.MAX_SAVED_PRIM_SNAPSHOTS + 14
            val fillers = (0 until fillerCount).map { idx ->
                LocalScenePrim(
                    localId = 2000L + idx,
                    name = "Filler $idx",
                    x = 128f,
                    y = 128f,
                    z = LocalGridServer.TERRAIN_HEIGHT + 1f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                )
            }
            server.replaceSceneObjects(fillers)
            for (batch in fillers.chunked(140)) {
                val batchTx = UUID.randomUUID()
                val _ = sendUdp(
                    Messages.deRezObject(
                        agentId = agentId,
                        sessionId = sessionId,
                        localIds = batch.map { it.localId },
                        destination = Messages.DEST_TAKE_COPY,
                        destFolderId = objectsFolderId,
                        transactionId = batchTx,
                    ),
                )
                var batchAcked = false
                val _ = receiveUntil(socket) { msgId, body ->
                    if (msgId == Msg.DeRezAck) {
                        val ack = Messages.parse(msgId, body) as Incoming.DeRezAck
                        if (ack.transactionId == batchTx && ack.success) batchAcked = true
                    }
                    batchAcked
                }
                assertTrue("Expected DeRezAck for filler batch", batchAcked)
            }
            assertEquals(LocalGridServer.MAX_SAVED_PRIM_SNAPSHOTS, server.savedLinksetSnapshotCount)

            // 4. Rez both the evicted de-rezzed object and the IAR object; both must recover full linksets from XML.
            server.replaceSceneObjects(emptyList())
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = deRezzedItem.id,
                    folderId = deRezzedItem.parentId,
                    assetId = requireNotNull(deRezzedItem.assetId),
                    invType = deRezzedItem.invType,
                    assetType = deRezzedItem.assetType,
                    rayStart = Vec3(120f, 120f, LocalGridServer.SPAWN_Z),
                    rayEnd = Vec3(122f, 124f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                    name = deRezzedItem.name,
                    description = deRezzedItem.description,
                ),
            )
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = iarItemId,
                    folderId = iarFolderId,
                    assetId = iarAssetId,
                    invType = 6,
                    assetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                    rayStart = Vec3(135f, 135f, LocalGridServer.SPAWN_Z),
                    rayEnd = Vec3(138f, 140f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                    name = "Evicted IAR Object",
                    description = "",
                ),
            )
            val _ = receiveUntil(socket) { _, _ -> server.sceneObjectsSnapshot().size == 6 }

            val allPrims = server.sceneObjectsSnapshot()
            assertEquals("Expected 6 prims across both recovered linksets", 6, allPrims.size)
            val recoveredDeRezRoot = allPrims.first { it.parentId == 0L && it.name == "Evicted DeRezzed Object" }
            val recoveredDeRezChildren = allPrims.filter { it.parentId == recoveredDeRezRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, recoveredDeRezChildren.size)
            assertXmlRoundTripPrimFieldsPreserved(deRezzedLinkset[0], recoveredDeRezRoot, isRoot = true)
            assertXmlRoundTripPrimFieldsPreserved(deRezzedLinkset[1], recoveredDeRezChildren[0], isRoot = false)
            assertXmlRoundTripPrimFieldsPreserved(deRezzedLinkset[2], recoveredDeRezChildren[1], isRoot = false)

            val recoveredIarRoot = allPrims.first { it.parentId == 0L && it.name == "Evicted IAR Object" }
            val recoveredIarChildren = allPrims.filter { it.parentId == recoveredIarRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, recoveredIarChildren.size)
            assertXmlRoundTripPrimFieldsPreserved(iarLinkset[0], recoveredIarRoot, isRoot = true)
            assertXmlRoundTripPrimFieldsPreserved(iarLinkset[1], recoveredIarChildren[0], isRoot = false)
            assertXmlRoundTripPrimFieldsPreserved(iarLinkset[2], recoveredIarChildren[1], isRoot = false)
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun customMaxSavedLinksetSnapshotsEnforcesLruCapAndRecoversEvictedFromXml(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-custom-cap-rez").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            config = LocalGridServerConfig(maxSavedLinksetSnapshots = 3),
        ).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Cap Tester", "local", deviceId = "custom-cap"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val objectsFolderId = login.inventorySkeleton.first { it.typeDefault == 6 }.id

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            val firstLinkset = buildRichThreePrimLinkset(
                baseLocalId = 3000L,
                rootName = "Custom Cap Evicted Linkset",
                rootPos = Vec3(132f, 134f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                ownerId = agentId,
            )
            server.replaceSceneObjects(firstLinkset)
            val firstTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(firstLinkset[0].localId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objectsFolderId,
                    transactionId = firstTx,
                ),
            )
            var takenFirst: InventoryItem? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == firstTx) takenFirst = bulk.items.singleOrNull()
                }
                takenFirst != null && server.sceneObjectsSnapshot().isEmpty()
            }
            val firstItem = requireNotNull(takenFirst)
            assertEquals(1, server.savedLinksetSnapshotCount)

            val fillers = (0 until 4).map { idx ->
                LocalScenePrim(
                    localId = 3100L + idx,
                    name = "Cap Filler $idx",
                    x = 128f,
                    y = 128f,
                    z = LocalGridServer.TERRAIN_HEIGHT + 1f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                )
            }
            server.replaceSceneObjects(fillers)
            val fillerTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = fillers.map { it.localId },
                    destination = Messages.DEST_TAKE_COPY,
                    destFolderId = objectsFolderId,
                    transactionId = fillerTx,
                ),
            )
            var fillerAcked = false
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.DeRezAck) {
                    val ack = Messages.parse(msgId, body) as Incoming.DeRezAck
                    if (ack.transactionId == fillerTx && ack.success) fillerAcked = true
                }
                fillerAcked
            }
            assertTrue("Expected DeRezAck for filler batch", fillerAcked)
            assertEquals(3, server.savedLinksetSnapshotCount)

            server.replaceSceneObjects(emptyList())
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = firstItem.id,
                    folderId = firstItem.parentId,
                    assetId = requireNotNull(firstItem.assetId),
                    invType = firstItem.invType,
                    assetType = firstItem.assetType,
                    rayStart = Vec3(120f, 120f, LocalGridServer.SPAWN_Z),
                    rayEnd = Vec3(124f, 126f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                    name = firstItem.name,
                    description = firstItem.description,
                ),
            )
            val _ = receiveUntil(socket) { _, _ -> server.sceneObjectsSnapshot().size == 3 }
            val recovered = server.sceneObjectsSnapshot()
            assertEquals(3, recovered.size)
            val recoveredRoot = recovered.first { it.parentId == 0L }
            val recoveredChildren = recovered.filter { it.parentId == recoveredRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, recoveredChildren.size)
            assertXmlRoundTripPrimFieldsPreserved(firstLinkset[0], recoveredRoot, isRoot = true)
            assertXmlRoundTripPrimFieldsPreserved(firstLinkset[1], recoveredChildren[0], isRoot = false)
            assertXmlRoundTripPrimFieldsPreserved(firstLinkset[2], recoveredChildren[1], isRoot = false)
            assertEquals(3, server.savedLinksetSnapshotCount)
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun trimMemoryEvictsXmlBackedSnapshotsByTierAndRecoversFromXml(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-trim-snapshots").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Trim Snapshots", "local", deviceId = "trim-snap"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val objectsFolderId = login.inventorySkeleton.first { it.typeDefault == 6 }.id

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            val linksets = (0 until 4).map { idx ->
                buildRichThreePrimLinkset(
                    baseLocalId = 4000L + idx * 10L,
                    rootName = "Trim Linkset $idx",
                    rootPos = Vec3(128f + idx, 130f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                    ownerId = agentId,
                )
            }
            val takenItems = ArrayList<InventoryItem>(linksets.size)
            for (linkset in linksets) {
                server.replaceSceneObjects(linkset)
                val tx = UUID.randomUUID()
                val _ = sendUdp(
                    Messages.deRezObject(
                        agentId = agentId,
                        sessionId = sessionId,
                        localIds = listOf(linkset[0].localId),
                        destination = Messages.DEST_TAKE_TO_INVENTORY,
                        destFolderId = objectsFolderId,
                        transactionId = tx,
                    ),
                )
                var taken: InventoryItem? = null
                val _ = receiveUntil(socket) { msgId, body ->
                    if (msgId == Msg.BulkUpdateInventory) {
                        val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                        if (bulk.transactionId == tx) taken = bulk.items.singleOrNull()
                    }
                    taken != null && server.sceneObjectsSnapshot().isEmpty()
                }
                takenItems += requireNotNull(taken)
            }
            assertEquals(4, server.savedLinksetSnapshotCount)

            server.trimMemory(MemoryTrimTier.MODERATE)
            assertEquals("MODERATE trim must preserve cached snapshots", 4, server.savedLinksetSnapshotCount)

            server.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals("NORMAL trim must evict oldest half of XML-backed snapshots", 2, server.savedLinksetSnapshotCount)

            // Rezzing the oldest evicted linkset recovers its full 3-prim graph from XML and repopulates the cache.
            server.replaceSceneObjects(emptyList())
            val oldestItem = takenItems[0]
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = oldestItem.id,
                    folderId = oldestItem.parentId,
                    assetId = requireNotNull(oldestItem.assetId),
                    invType = oldestItem.invType,
                    assetType = oldestItem.assetType,
                    rayStart = Vec3(120f, 120f, LocalGridServer.SPAWN_Z),
                    rayEnd = Vec3(125f, 125f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                    name = oldestItem.name,
                    description = oldestItem.description,
                ),
            )
            val _ = receiveUntil(socket) { _, _ -> server.sceneObjectsSnapshot().size == 3 }
            val recoveredNormal = server.sceneObjectsSnapshot()
            assertEquals(3, recoveredNormal.size)
            val normalRoot = recoveredNormal.first { it.parentId == 0L }
            val normalChildren = recoveredNormal.filter { it.parentId == normalRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, normalChildren.size)
            assertXmlRoundTripPrimFieldsPreserved(linksets[0][0], normalRoot, isRoot = true)
            assertXmlRoundTripPrimFieldsPreserved(linksets[0][1], normalChildren[0], isRoot = false)
            assertXmlRoundTripPrimFieldsPreserved(linksets[0][2], normalChildren[1], isRoot = false)
            assertEquals(3, server.savedLinksetSnapshotCount)

            server.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals("AGGRESSIVE trim must evict all XML-backed snapshots", 0, server.savedLinksetSnapshotCount)

            // Rezzing after AGGRESSIVE trim recovers full linkset from XML.
            server.replaceSceneObjects(emptyList())
            val newestItem = takenItems[3]
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = newestItem.id,
                    folderId = newestItem.parentId,
                    assetId = requireNotNull(newestItem.assetId),
                    invType = newestItem.invType,
                    assetType = newestItem.assetType,
                    rayStart = Vec3(120f, 120f, LocalGridServer.SPAWN_Z),
                    rayEnd = Vec3(129f, 129f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                    name = newestItem.name,
                    description = newestItem.description,
                ),
            )
            val _ = receiveUntil(socket) { _, _ -> server.sceneObjectsSnapshot().size == 3 }
            val recoveredAggressive = server.sceneObjectsSnapshot()
            assertEquals(3, recoveredAggressive.size)
            val aggRoot = recoveredAggressive.first { it.parentId == 0L }
            val aggChildren = recoveredAggressive.filter { it.parentId == aggRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, aggChildren.size)
            assertXmlRoundTripPrimFieldsPreserved(linksets[3][0], aggRoot, isRoot = true)
            assertXmlRoundTripPrimFieldsPreserved(linksets[3][1], aggChildren[0], isRoot = false)
            assertXmlRoundTripPrimFieldsPreserved(linksets[3][2], aggChildren[1], isRoot = false)
            assertEquals(1, server.savedLinksetSnapshotCount)
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun trimMemoryPreservesUnbackedSnapshotsSkippedByImportedAssetBudget(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-trim-unbacked").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            config = LocalGridServerConfig(maxImportedAssetCount = 1),
        ).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Unbacked Tester", "local", deviceId = "unbacked"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val objectsFolderId = login.inventorySkeleton.first { it.typeDefault == 6 }.id

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            // 1. De-rez first linkset: admitted into importedAssets (fills maxImportedAssetCount = 1).
            val backedLinkset = buildRichThreePrimLinkset(
                baseLocalId = 5000L,
                rootName = "XML Backed Linkset",
                rootPos = Vec3(132f, 132f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                ownerId = agentId,
            )
            server.replaceSceneObjects(backedLinkset)
            val backedTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(backedLinkset[0].localId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objectsFolderId,
                    transactionId = backedTx,
                ),
            )
            var backedTaken: InventoryItem? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == backedTx) backedTaken = bulk.items.singleOrNull()
                }
                backedTaken != null && server.sceneObjectsSnapshot().isEmpty()
            }
            val backedItem = requireNotNull(backedTaken)
            assertNotNull(server.importedAssetBytes(requireNotNull(backedItem.assetId)))
            assertEquals(1, server.importedAssetCount)

            // 2. De-rez second linkset: skipped by putRecordsWithinBudget, so only in savedLinksetSnapshotsByAssetId.
            val unbackedLinkset = buildRichThreePrimLinkset(
                baseLocalId = 5100L,
                rootName = "Unbacked Budget Linkset",
                rootPos = Vec3(140f, 140f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                ownerId = agentId,
            )
            server.replaceSceneObjects(unbackedLinkset)
            val unbackedTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(unbackedLinkset[0].localId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objectsFolderId,
                    transactionId = unbackedTx,
                ),
            )
            var unbackedTaken: InventoryItem? = null
            val _ = receiveUntil(socket) { msgId, body ->
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == unbackedTx) unbackedTaken = bulk.items.singleOrNull()
                }
                unbackedTaken != null && server.sceneObjectsSnapshot().isEmpty()
            }
            val unbackedItem = requireNotNull(unbackedTaken)
            assertNull(
                "Expected second linkset XML to be skipped when importedAssets is at maxImportedAssetCount",
                server.importedAssetBytes(requireNotNull(unbackedItem.assetId)),
            )
            assertEquals(1, server.importedAssetCount)
            assertEquals(2, server.savedLinksetSnapshotCount)

            // NORMAL trim evicts the XML-backed entry while keeping the unbacked snapshot.
            server.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(1, server.savedLinksetSnapshotCount)

            // AGGRESSIVE trim also preserves the unbacked snapshot.
            server.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(1, server.savedLinksetSnapshotCount)

            // Rez the unbacked linkset and verify its full 3-prim graph was preserved rather than falling back to a cube.
            server.replaceSceneObjects(emptyList())
            val _ = sendUdp(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = unbackedItem.id,
                    folderId = unbackedItem.parentId,
                    assetId = requireNotNull(unbackedItem.assetId),
                    invType = unbackedItem.invType,
                    assetType = unbackedItem.assetType,
                    rayStart = Vec3(120f, 120f, LocalGridServer.SPAWN_Z),
                    rayEnd = Vec3(136f, 136f, LocalGridServer.TERRAIN_HEIGHT + 2f),
                    name = unbackedItem.name,
                    description = unbackedItem.description,
                ),
            )
            val _ = receiveUntil(socket) { _, _ -> server.sceneObjectsSnapshot().size == 3 }
            val rezzedUnbacked = server.sceneObjectsSnapshot()
            assertEquals(3, rezzedUnbacked.size)
            val unbackedRoot = rezzedUnbacked.first { it.parentId == 0L }
            val unbackedChildren = rezzedUnbacked.filter { it.parentId == unbackedRoot.localId }.sortedBy { it.linkOrder }
            assertEquals(2, unbackedChildren.size)
            assertXmlRoundTripPrimFieldsPreserved(unbackedLinkset[0], unbackedRoot, isRoot = true)
            assertXmlRoundTripPrimFieldsPreserved(unbackedLinkset[1], unbackedChildren[0], isRoot = false)
            assertXmlRoundTripPrimFieldsPreserved(unbackedLinkset[2], unbackedChildren[1], isRoot = false)
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun missingMalformedXxeAndOversizedObjectXmlFallBackToDefaultCubeWithWarning(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-malformed-xml-rez").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        val warnings = CopyOnWriteArrayList<String>()
        val logger = Logger.getLogger("LocalGridServer")
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level == Level.WARNING) {
                    warnings += record.message.orEmpty()
                }
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        logger.addHandler(handler)
        try {
            // Verify prim-count safety bound matches OAR limits.
            val oversizedLinkset = buildRichThreePrimLinkset(
                baseLocalId = 1200L,
                rootName = "Oversized",
                rootPos = Vec3(128f, 128f, LocalGridServer.TERRAIN_HEIGHT + 1f),
                ownerId = UUID.randomUUID(),
            )
            val oversizedXml = LocalGridOarCodec.serializeSceneObjectGroup(oversizedLinkset[0], oversizedLinkset.drop(1))
                .toByteArray(Charsets.UTF_8)
            val limitEx = assertThrows(OarLimitExceededException::class.java) {
                val _ = LocalGridOarCodec.parseSceneObjectGroupXml(oversizedXml, fallbackName = "Oversized", maxPrims = 2)
            }
            assertEquals(OarLimitType.MAX_PRIMS, limitEx.limitType)

            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Fallback Tester", "local", deviceId = "fallback-rez"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)

            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)
            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
            val _ = sendUdp(Messages.completeAgentMovement(agentId, sessionId, login.circuitCode))

            val folderId = UUID.randomUUID()
            val missingItemId = UUID.randomUUID()
            val missingAssetId = UUID.randomUUID()
            val corruptItemId = UUID.randomUUID()
            val corruptAssetId = UUID.randomUUID()
            val xxeItemId = UUID.randomUUID()
            val xxeAssetId = UUID.randomUUID()
            val emptyGroupItemId = UUID.randomUUID()
            val emptyGroupAssetId = UUID.randomUUID()

            val xxePayload = """
                <?xml version="1.0" encoding="utf-8"?>
                <!DOCTYPE foo [<!ENTITY xxe "pwned">]>
                <SceneObjectGroup><RootPart><SceneObjectPart><Name>&xxe;</Name></SceneObjectPart></RootPart></SceneObjectGroup>
            """.trimIndent().toByteArray(Charsets.UTF_8)

            val iarOut = ByteArrayOutputStream()
            val _ = LocalGridIarCodec.writeIar(
                folders = listOf(IarArchiveFolder(folderId, null, "Broken", "inventory/Broken")),
                items = listOf(
                    IarArchiveItem(missingItemId, folderId, "Missing Object", assetType = 6, invType = 6, assetId = missingAssetId),
                    IarArchiveItem(corruptItemId, folderId, "Corrupt Object", assetType = 6, invType = 6, assetId = corruptAssetId),
                    IarArchiveItem(xxeItemId, folderId, "XXE Object", assetType = 6, invType = 6, assetId = xxeAssetId),
                    IarArchiveItem(emptyGroupItemId, folderId, "Empty Group Object", assetType = 6, invType = 6, assetId = emptyGroupAssetId),
                ),
                assets = listOf(
                    IarArchiveAsset(corruptAssetId, 6, "assets/${corruptAssetId}_object.xml", "<<<not valid xml>>>".toByteArray(Charsets.UTF_8)),
                    IarArchiveAsset(xxeAssetId, 6, "assets/${xxeAssetId}_object.xml", xxePayload),
                    IarArchiveAsset(emptyGroupAssetId, 6, "assets/${emptyGroupAssetId}_object.xml", "<SceneObjectGroup />".toByteArray(Charsets.UTF_8)),
                ),
                output = iarOut,
            )
            val _ = server.importIar(ByteArrayInputStream(iarOut.toByteArray()))

            val cases = listOf(
                Triple(missingItemId, missingAssetId, "Missing Object"),
                Triple(corruptItemId, corruptAssetId, "Corrupt Object"),
                Triple(xxeItemId, xxeAssetId, "XXE Object"),
                Triple(emptyGroupItemId, emptyGroupAssetId, "Empty Group Object"),
            )
            for ((itemId, assetId, name) in cases) {
                server.replaceSceneObjects(emptyList())
                val rezSeq = sendUdp(
                    Messages.rezObject(
                        agentId = agentId,
                        sessionId = sessionId,
                        itemId = itemId,
                        folderId = folderId,
                        assetId = assetId,
                        invType = 6,
                        assetType = 6,
                        rayStart = Vec3(128f, 126f, LocalGridServer.SPAWN_Z),
                        rayEnd = Vec3(128f, 128f, LocalGridServer.TERRAIN_HEIGHT + 1f),
                        name = name,
                        description = "",
                    ),
                )
                var acked = false
                val _ = receiveUntil(socket) { msgId, body ->
                    if (msgId == Msg.PacketAck && rezSeq in parsePacketAcks(body)) acked = true
                    acked && server.sceneObjectsSnapshot().size == 1
                }
                assertTrue("Expected PacketAck for fallback rez of '$name'", acked)
                val spawned = server.sceneObjectsSnapshot().single()
                assertEquals(name, spawned.name)
                assertEquals(0.5f, spawned.sx, 0.001f)
                assertEquals(0.5f, spawned.sy, 0.001f)
                assertEquals(0.5f, spawned.sz, 0.001f)
            }
            assertEquals("Failed parses must not populate snapshot cache", 0, server.savedLinksetSnapshotCount)
            assertTrue(
                "Expected at least 4 diagnostic warnings, got ${warnings.size}: $warnings",
                warnings.size >= 4,
            )
        } finally {
            logger.removeHandler(handler)
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    private fun buildRichThreePrimLinkset(
        baseLocalId: Long,
        rootName: String,
        rootPos: Vec3,
        ownerId: UUID,
    ): List<LocalScenePrim> {
        val rootFullId = UUID.randomUUID()
        val child1FullId = UUID.randomUUID()
        val child2FullId = UUID.randomUUID()

        val rootTextureId = UUID.randomUUID()
        val childTextureId = UUID.randomUUID()
        val materialId = UUID.randomUUID()
        val normalMapId = UUID.randomUUID()
        val sculptAssetId = UUID.randomUUID()
        val meshAssetId = UUID.randomUUID()
        val particleTexId = UUID.randomUUID()

        val rootTaskItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = rootFullId,
            assetId = UUID.randomUUID(),
            name = "Root Script",
            description = "Main controller script",
            assetType = 10,
            invType = 10,
            flags = 0L,
            ownerMask = InventoryPermissions.PERM_CMT,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
            ownerId = ownerId,
            creatorId = ownerId,
        )
        val childTaskItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = child1FullId,
            assetId = UUID.randomUUID(),
            name = "Child Notecard",
            description = "Child config",
            assetType = 7,
            invType = 7,
            flags = 0L,
            ownerMask = InventoryPermissions.PERM_CMT,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
            ownerId = ownerId,
            creatorId = ownerId,
        )

        val root = LocalScenePrim(
            localId = baseLocalId,
            name = rootName,
            x = rootPos.x,
            y = rootPos.y,
            z = rootPos.z,
            sx = 2.4f,
            sy = 1.2f,
            sz = 0.9f,
            fullId = rootFullId,
            parentId = 0L,
            linkOrder = 1,
            rotation = Quat(0f, 0f, 0.38268343f, 0.9238795f),
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0x10,
                pathBegin = 0.1f,
                pathEnd = 0.9f,
                profileHollow = 0.25f,
                twist = 0.5f,
            ),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = rootTextureId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = mapOf(
                    0 to FaceAppearance(
                        textureId = childTextureId,
                        color = floatArrayOf(0.8f, 0.9f, 1f, 1f),
                        repeatU = 2f,
                        repeatV = 2f,
                        glow = 0.1f,
                    ),
                ),
            ),
            materialIds = listOf(materialId),
            light = LightParams(
                colorR = 1.0f,
                colorG = 0.85f,
                colorB = 0.6f,
                intensity = 0.9f,
                radius = 8.0f,
                falloff = 0.5f,
                cutoff = 0.1f,
            ),
            physicsData = ObjectPhysicsData(
                physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
                density = 1200f,
                friction = 0.7f,
                restitution = 0.3f,
                gravityMultiplier = 1.0f,
            ),
            particles = ParticleParams(
                partFlags = 0x01L,
                pattern = 2,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0.1f,
                outerAngle = 0.4f,
                burstRate = 0.25f,
                burstRadius = 0.5f,
                burstSpeedMin = 0.2f,
                burstSpeedMax = 0.8f,
                burstPartCount = 4,
                angularVelocity = Vec3(0f, 0f, 0.1f),
                partAcceleration = Vec3(0f, 0f, 0.2f),
                textureId = particleTexId,
                targetId = Messages.NULL_UUID,
                dataFlags = 0x03L,
                partMaxAge = 3.0f,
                startColor = floatArrayOf(1f, 0.5f, 0.2f, 1f),
                endColor = floatArrayOf(1f, 1f, 1f, 0f),
                startScaleX = 0.2f,
                startScaleY = 0.2f,
                endScaleX = 0.5f,
                endScaleY = 0.5f,
            ),
            physicalMaterial = PhysicalMaterial.METAL,
            clickAction = ClickAction.SIT,
            text = "Hover label",
            textColor = 0xFF00FF88.toInt(),
            inspectInfo = ObjectInspectInfo(
                objectId = rootFullId,
                name = rootName,
                description = "Custom linkset description",
                creatorId = ownerId,
                ownerId = ownerId,
                baseMask = InventoryPermissions.PERM_CMT,
                ownerMask = InventoryPermissions.PERM_CMT,
                nextOwnerMask = InventoryPermissions.PERM_CMT,
            ),
            taskInventory = listOf(rootTaskItem),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(metallicFactor = 0.8f, roughnessFactor = 0.25f),
            ),
            faceLegacyMaterials = mapOf(
                1 to LegacyMaterial(
                    diffuseAlphaMode = LegacyAlphaMode.MASK,
                    alphaMaskCutoff = 128,
                    normMap = normalMapId,
                ),
            ),
        )

        val child1 = LocalScenePrim(
            localId = baseLocalId + 1L,
            name = "$rootName Cushion",
            x = 0.5f,
            y = 0.0f,
            z = 0.35f,
            sx = 0.8f,
            sy = 0.7f,
            sz = 0.25f,
            fullId = child1FullId,
            parentId = baseLocalId,
            linkOrder = 2,
            rotation = Quat(0f, 0.1f, 0f, 0.9949874f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 0, profileHollow = 0.15f),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = childTextureId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
            sculpt = SculptInfo(assetId = sculptAssetId, type = 1),
            flexible = FlexibleParams(softness = 3, gravity = 0.4f, drag = 1.5f, wind = 0.6f, tension = 1.2f),
            taskInventory = listOf(childTaskItem),
            inspectInfo = ObjectInspectInfo(objectId = child1FullId, name = "$rootName Cushion", ownerId = ownerId),
        )

        val child2 = LocalScenePrim(
            localId = baseLocalId + 2L,
            name = "$rootName Mesh Armrest",
            x = -0.9f,
            y = 0.0f,
            z = 0.2f,
            sx = 0.3f,
            sy = 1.1f,
            sz = 0.6f,
            fullId = child2FullId,
            parentId = baseLocalId,
            linkOrder = 3,
            sculpt = SculptInfo(assetId = meshAssetId, type = 5),
            materialIds = listOf(materialId),
            faceMaterialOverrides = mapOf(0 to MaterialOverride(roughnessFactor = 0.4f)),
        )

        return listOf(root, child1, child2)
    }

    private fun assertLinksetPrimFieldsPreserved(expected: LocalScenePrim, actual: LocalScenePrim) {
        assertEquals(expected.sx, actual.sx, 0.001f)
        assertEquals(expected.sy, actual.sy, 0.001f)
        assertEquals(expected.sz, actual.sz, 0.001f)
        assertEquals(expected.rotation, actual.rotation)
        assertEquals(expected.linkOrder, actual.linkOrder)
        assertEquals(expected.params, actual.params)
        assertEquals(expected.textures, actual.textures)
        assertEquals(expected.materialIds, actual.materialIds)
        assertEquals(expected.light, actual.light)
        assertEquals(expected.flexible, actual.flexible)
        assertEquals(expected.physicsData, actual.physicsData)
        assertEquals(expected.sculpt, actual.sculpt)
        assertEquals(expected.particles?.pattern, actual.particles?.pattern)
        assertEquals(expected.particles?.textureId, actual.particles?.textureId)
        assertEquals(expected.physicalMaterial, actual.physicalMaterial)
        assertEquals(expected.clickAction, actual.clickAction)
        assertEquals(expected.text, actual.text)
        assertEquals(expected.textColor, actual.textColor)
        assertEquals(expected.faceMaterialOverrides, actual.faceMaterialOverrides)
        assertEquals(expected.faceLegacyMaterials, actual.faceLegacyMaterials)
        assertEquals(expected.taskInventory.size, actual.taskInventory.size)
        for (i in expected.taskInventory.indices) {
            assertEquals(expected.taskInventory[i].name, actual.taskInventory[i].name)
            assertEquals(expected.taskInventory[i].assetId, actual.taskInventory[i].assetId)
            assertEquals(expected.taskInventory[i].itemId, actual.taskInventory[i].itemId)
        }
    }

    private fun assertXmlRoundTripPrimFieldsPreserved(
        expected: LocalScenePrim,
        actual: LocalScenePrim,
        isRoot: Boolean,
    ) {
        assertEquals(expected.sx, actual.sx, 0.001f)
        assertEquals(expected.sy, actual.sy, 0.001f)
        assertEquals(expected.sz, actual.sz, 0.001f)
        assertEquals(expected.rotation.x, actual.rotation.x, 1e-4f)
        assertEquals(expected.rotation.y, actual.rotation.y, 1e-4f)
        assertEquals(expected.rotation.z, actual.rotation.z, 1e-4f)
        assertEquals(expected.rotation.w, actual.rotation.w, 1e-4f)
        if (!isRoot) {
            assertEquals(expected.linkOrder, actual.linkOrder)
        }
        assertEquals(expected.params.pathCurve, actual.params.pathCurve)
        assertEquals(expected.params.profileCurve, actual.params.profileCurve)
        assertEquals(expected.params.pathBegin, actual.params.pathBegin, 1e-4f)
        assertEquals(expected.params.pathEnd, actual.params.pathEnd, 1e-4f)
        assertEquals(expected.params.profileHollow, actual.params.profileHollow, 1e-4f)
        assertEquals(expected.params.twist, actual.params.twist, 0.01f)
        assertEquals(expected.textures?.default?.textureId, actual.textures?.default?.textureId)
        assertEquals(expected.textures?.explicitFaces, actual.textures?.explicitFaces)
        expected.textures?.explicitFaces?.forEach { faceIdx ->
            assertEquals(expected.textures.face(faceIdx).textureId, actual.textures?.face(faceIdx)?.textureId)
        }
        assertEquals(expected.materialIds, actual.materialIds)
        assertEquals(expected.light != null, actual.light != null)
        if (expected.light != null && actual.light != null) {
            assertEquals(expected.light.radius, actual.light.radius, 0.01f)
            assertEquals(expected.light.intensity, actual.light.intensity, 0.02f)
        }
        assertEquals(expected.flexible != null, actual.flexible != null)
        if (expected.flexible != null && actual.flexible != null) {
            assertEquals(expected.flexible.softness, actual.flexible.softness)
            assertEquals(expected.flexible.gravity, actual.flexible.gravity, 0.05f)
        }
        assertEquals(expected.physicsData, actual.physicsData)
        assertEquals(expected.sculpt, actual.sculpt)
        assertEquals(expected.particles?.pattern, actual.particles?.pattern)
        assertEquals(expected.particles?.textureId, actual.particles?.textureId)
        assertEquals(expected.physicalMaterial, actual.physicalMaterial)
        assertEquals(expected.clickAction, actual.clickAction)
        assertEquals(expected.text, actual.text)
        assertEquals(expected.textColor, actual.textColor)
        assertEquals(expected.faceMaterialOverrides, actual.faceMaterialOverrides)
        assertEquals(expected.faceLegacyMaterials, actual.faceLegacyMaterials)
        assertEquals(expected.taskInventory.size, actual.taskInventory.size)
        for (i in expected.taskInventory.indices) {
            assertEquals(expected.taskInventory[i].name, actual.taskInventory[i].name)
            assertEquals(expected.taskInventory[i].assetId, actual.taskInventory[i].assetId)
            assertEquals(expected.taskInventory[i].itemId, actual.taskInventory[i].itemId)
        }
    }

    private fun receiveUntil(
        socket: DatagramSocket,
        timeoutMs: Long = 3_000L,
        predicate: (Int, ByteArray) -> Boolean,
    ): Boolean {
        val buf = ByteArray(4_096)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val dp = DatagramPacket(buf, buf.size)
            try {
                socket.receive(dp)
            } catch (_: SocketTimeoutException) {
                return false
            }
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (predicate(pkt.messageId, pkt.body)) return true
        }
        return false
    }

    private fun parsePacketAcks(body: ByteArray): Set<Int> {
        val r = WireReader(body)
        val count = if (r.remaining >= 1) r.u8() else 0
        val result = HashSet<Int>(count)
        repeat(count) {
            if (r.remaining >= 4) {
                val _ = result.add(r.u32().toInt())
            }
        }
        return result
    }

    private fun parseKillObjectIds(body: ByteArray): Set<Long> {
        val r = WireReader(body)
        val count = if (r.remaining >= 1) r.u8() else 0
        val result = HashSet<Long>(count)
        repeat(count) {
            if (r.remaining >= 4) {
                val _ = result.add(r.u32())
            }
        }
        return result
    }
}
