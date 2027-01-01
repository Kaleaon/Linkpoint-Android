package app.linkpoint.core.sim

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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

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
