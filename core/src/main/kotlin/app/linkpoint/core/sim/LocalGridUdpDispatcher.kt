package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.net.MapItemType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal class LocalGridUdpDispatcher(
    private val clock: () -> Long,
    private val peerByCircuit: ConcurrentHashMap<Int, LocalGridPeer>,
    private val peerByAgent: ConcurrentHashMap<UUID, LocalGridPeer>,
    private val capabilityOwners: ConcurrentHashMap<String, LocalGridCapabilityOwner>,
    private val libraryInventory: AccountInventory,
    private val sceneColliders: () -> List<LocalSimPhysics.PrimCollider>,
    private val physicsLoop: LocalGridPhysicsLoop,
    private val sceneBridge: LocalGridSceneBridge,
    private val sendPacket: (LocalGridPeer, Outgoing) -> Unit,
) {
    private fun verifiedPeer(
        remote: InetSocketAddress,
        agent: UUID,
        session: UUID,
        circuitCode: Int? = null,
    ): LocalGridPeer? = peerByAgent[agent]?.takeIf {
        it.session == session &&
            (circuitCode == null || it.circuitCode == circuitCode) &&
            it.remote.port != 0 &&
            it.remote.address == remote.address &&
            it.remote.port == remote.port
    }

    fun handlePacket(id: Int, body: ByteArray, packetSequence: Int, reliable: Boolean, remote: InetSocketAddress) {
        val peer = when (id) {
            Msg.UseCircuitCode -> {
                val r = WireReader(body)
                val code = r.u32().toInt()
                val session = r.uuid()
                val agent = r.uuid()
                peerByCircuit[code]?.takeIf {
                    it.account.id == agent &&
                        it.session == session &&
                        it.remote.address == remote.address &&
                        (it.remote.port == 0 || it.remote.port == remote.port)
                }?.let { existing ->
                    if (existing.remote.port == 0) {
                        existing.remote = remote
                        peerByCircuit[code] = existing
                        peerByAgent[agent] = existing
                        physicsLoop.updatePhysicsSchedule()
                    }
                    existing
                }
            }

            Msg.CompleteAgentMovement -> {
                val r = WireReader(body)
                val agent = r.uuid()
                val session = r.uuid()
                val code = r.u32().toInt()
                verifiedPeer(remote, agent, session, code)
            }

            Msg.RegionHandshakeReply,
            Msg.ChatFromViewer,
            Msg.AgentUpdate,
            Msg.SetAlwaysRun,
            Msg.AgentRequestSit,
            Msg.AgentSit,
            Msg.MapBlockRequest,
            Msg.MapNameRequest,
            Msg.MapItemRequest,
            Msg.TeleportLocationRequest,
            Msg.TeleportLandmarkRequest,
            Msg.CreateInventoryFolder,
            Msg.UpdateInventoryFolder,
            Msg.MoveInventoryFolder,
            Msg.RemoveInventoryFolder,
            Msg.PurgeInventoryDescendents,
            Msg.CreateInventoryItem,
            Msg.MoveInventoryItem,
            Msg.UpdateInventoryItem,
            Msg.CopyInventoryItem,
            Msg.RemoveInventoryItem,
            Msg.LinkInventoryItem,
            Msg.FetchInventoryDescendents,
            Msg.RezObject,
            Msg.RezRestoreToWorld,
            Msg.DeRezObject,
            Msg.RequestTaskInventory,
            Msg.MoveTaskInventory,
            Msg.UpdateTaskInventory,
            Msg.RemoveTaskInventory,
            Msg.LogoutRequest,
            -> {
                if (body.size < 32) {
                    null
                } else {
                    val r = WireReader(body)
                    val agent = r.uuid()
                    val session = r.uuid()
                    verifiedPeer(remote, agent, session)
                }
            }

            Msg.StartPingCheck,
            Msg.RequestXfer,
            Msg.ConfirmXferPacket,
            -> peerByAgent.values.firstOrNull {
                it.remote.port != 0 && it.remote.address == remote.address && it.remote.port == remote.port
            }

            else -> null
        } ?: return

        if (reliable) {
            sendPacket(peer, Outgoing(Msg.PacketAck, WireWriter().u8(1).u32(packetSequence.toLong() and 0xFFFFFFFFL).toByteArray(), false))
        }
        when (id) {
            Msg.CompleteAgentMovement -> {
                val state = synchronized(peer) {
                    if (!peer.movementCompleted) {
                        val spawn = defaultLocalGridSpawnState()
                        peer.movementCompleted = true
                        peer.physics = spawn
                        peer.input = LocalSimPhysics.AvatarControlInput()
                        peer.pendingSitTargetId = null
                        peer.yawTracker.resetForSpawn()
                        spawn
                    } else {
                        peer.physics
                    }
                }
                physicsLoop.sendInitialRegion(peer, state)
                val selfUpdate = physicsLoop.avatarUpdate(peer, state)
                val selfAnim = physicsLoop.avatarAnimation(peer.account.id, localGridAnimationsFor(state))
                sendPacket(peer, selfAnim)
                peerByAgent.values.filter { it.account.id != peer.account.id }.forEach { visitor ->
                    val visitorState = synchronized(visitor) { visitor.physics }
                    sendPacket(visitor, selfUpdate)
                    sendPacket(visitor, selfAnim)
                    sendPacket(peer, physicsLoop.avatarUpdate(visitor, visitorState))
                    sendPacket(peer, physicsLoop.avatarAnimation(visitor.account.id, localGridAnimationsFor(visitorState)))
                }
                // Stream terrain patches after handshake, avatar, and visitor animation packets so a burst
                // of 256 unreliable LayerData datagrams cannot overflow the client's UDP receive buffer
                // and drop critical initial visitor state.
                physicsLoop.sendInitialTerrain(peer)
            }

            Msg.RegionHandshakeReply -> Unit

            Msg.ChatFromViewer -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val text = r.str2().take(1024)
                r.u8()
                r.s32()
                val pos = synchronized(peer) { peer.physics }
                val message = Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1(peer.account.first).uuid(peer.account.id).uuid(peer.account.id)
                        .u8(1).u8(1).u8(1).vec3(pos.x, pos.y, pos.z).str2(text).toByteArray(),
                    false,
                )
                peerByAgent.values.forEach { sendPacket(it, message) }
            }

            Msg.AgentUpdate -> physicsLoop.latchAgentUpdate(peer, body)

            Msg.StartPingCheck -> if (body.isNotEmpty()) sendPacket(peer, Messages.completePingCheck(body[0].toInt() and 0xFF))

            Msg.SetAlwaysRun -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val alwaysRun = r.bool()
                synchronized(peer) {
                    peer.input = peer.input.copy(alwaysRun = alwaysRun)
                }
            }

            Msg.AgentRequestSit -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val targetId = r.uuid()
                val off = r.vec3()
                val prim = physicsLoop.resolveSitTarget(targetId)
                val avatarYaw = synchronized(peer) {
                    if (prim != null) {
                        peer.pendingSitTargetId = targetId
                        peer.pendingSitOffsetX = off[0]
                        peer.pendingSitOffsetY = off[1]
                        peer.pendingSitOffsetZ = off[2]
                    } else {
                        peer.pendingSitTargetId = null
                    }
                    peer.physics.yaw
                }
                sendPacket(peer, physicsLoop.avatarSitResponse(prim, targetId, off[0], off[1], off[2], avatarYaw))
            }

            Msg.AgentSit -> {
                val seatedState = synchronized(peer) {
                    val prim = physicsLoop.resolveSitTarget(peer.pendingSitTargetId) ?: return@synchronized null
                    val next = LocalSimPhysics.sitOnPrim(
                        state = peer.physics,
                        prim = prim,
                        offsetX = peer.pendingSitOffsetX,
                        offsetY = peer.pendingSitOffsetY,
                        offsetZ = peer.pendingSitOffsetZ,
                    )
                    peer.physics = next
                    peer.yawTracker.resetForSit()
                    peer.input = peer.input.copy(controlFlags = 0L, clientDrivenYaw = false)
                    next
                } ?: return
                val update = physicsLoop.avatarUpdate(peer, seatedState)
                val sitAnim = physicsLoop.avatarAnimation(peer.account.id, listOf(AvatarAnimations.PRIM_SIT_ID))
                peerByAgent.values.forEach { recipient ->
                    sendPacket(recipient, update)
                    sendPacket(recipient, sitAnim)
                }
            }

            Msg.MapBlockRequest -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val flags = r.u32()
                r.u32()
                r.bool()
                val minX = r.u16()
                val maxX = r.u16()
                val minY = r.u16()
                val maxY = r.u16()
                val includeLocal = LocalGridServer.REGION_X in minX..maxX && LocalGridServer.REGION_Y in minY..maxY
                sendMapBlockReply(peer, flags, includeLocal)
            }

            Msg.MapNameRequest -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val flags = r.u32()
                r.u32()
                r.bool()
                val query = r.str1().trim()
                val matches = query.isNotEmpty() && LocalGridServer.REGION_NAME.contains(query, ignoreCase = true)
                sendMapBlockReply(peer, flags, matches, sendNotFoundSentinel = !matches)
            }

            Msg.MapItemRequest -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val flags = r.u32()
                r.u32()
                r.bool()
                val itemType = r.u32().toInt()
                val requestedHandle = r.u64()
                sendMapItemReply(peer, flags, itemType, requestedHandle)
            }

            Msg.TeleportLocationRequest -> handleTeleportLocationRequest(peer, body)

            Msg.TeleportLandmarkRequest -> handleTeleportLandmarkRequest(peer, body)

            Msg.CreateInventoryFolder -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid() // AgentID, SessionID
                val folderId = r.uuid()
                val parentId = r.uuid()
                val type = r.s8()
                val name = r.str1()
                peer.account.inventory.createFolder(
                    folderId = folderId,
                    parentId = parentId,
                    typeDefault = type,
                    name = name,
                )
            }

            Msg.UpdateInventoryFolder -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val count = r.u8()
                val inv = peer.account.inventory
                repeat(count) {
                    val folderId = r.uuid()
                    val parentId = r.uuid()
                    val type = r.s8()
                    val name = r.str1()
                    inv.updateFolder(
                        folderId = folderId,
                        parentId = parentId,
                        typeDefault = type,
                        name = name,
                    )
                }
            }

            Msg.MoveInventoryFolder -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                r.bool() // Stamp
                val count = r.u8()
                val inv = peer.account.inventory
                repeat(count) {
                    val folderId = r.uuid()
                    val newParentId = r.uuid()
                    inv.moveFolder(folderId = folderId, newParentId = newParentId)
                }
            }

            Msg.RemoveInventoryFolder -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val count = r.u8()
                val inv = peer.account.inventory
                repeat(count) {
                    val folderId = r.uuid()
                    inv.removeFolder(folderId)
                }
            }

            Msg.PurgeInventoryDescendents -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val folderId = r.uuid()
                peer.account.inventory.purgeDescendents(folderId)
            }

            Msg.CreateInventoryItem -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid() // AgentID, SessionID
                val callbackId: Long
                val folderId: UUID
                val transactionId: UUID
                val nextOwnerMask: Long
                val assetType: Int
                val invType: Int
                val wearableType: Int
                val name: String
                val description: String
                try {
                    callbackId = r.u32()
                    folderId = r.uuid()
                    transactionId = r.uuid()
                    nextOwnerMask = r.u32()
                    assetType = r.s8()
                    invType = r.s8()
                    wearableType = r.u8()
                    name = r.str1()
                    description = r.str1()
                } catch (_: IllegalArgumentException) {
                    return
                }
                val created = peer.account.inventory.createItem(
                    folderId = folderId,
                    assetType = assetType,
                    invType = invType,
                    wearableType = wearableType,
                    nextOwnerMask = nextOwnerMask,
                    name = name,
                    description = description,
                    creationDate = (clock() / 1000L).toInt(),
                )
                if (created != null) {
                    sendPacket(
                        peer,
                        Messages.updateCreateInventoryItem(
                            agentId = peer.account.id,
                            simApproved = true,
                            transactionId = transactionId,
                            items = listOf(created),
                            callbackIds = listOf(callbackId),
                        ),
                    )
                } else {
                    sendPacket(
                        peer,
                        Messages.updateCreateInventoryItem(
                            agentId = peer.account.id,
                            simApproved = false,
                            transactionId = transactionId,
                            items = listOf(
                                rejectedInventoryItem(
                                    ownerId = peer.account.id,
                                    parentId = folderId,
                                    assetType = assetType,
                                    invType = invType,
                                ),
                            ),
                            callbackIds = listOf(callbackId),
                        ),
                    )
                }
            }

            Msg.MoveInventoryItem -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                r.bool() // Stamp
                val count = r.u8()
                val inv = peer.account.inventory
                repeat(count) {
                    val itemId = r.uuid()
                    val newFolderId = r.uuid()
                    val newName = r.str1()
                    inv.moveItem(itemId = itemId, newFolderId = newFolderId, newName = newName)
                }
            }

            Msg.UpdateInventoryItem -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid() // AgentID, SessionID
                val headerTransactionId = try {
                    r.uuid()
                } catch (_: IllegalArgumentException) {
                    return
                }
                val count = if (r.remaining >= 1) r.u8() else 0
                val inv = peer.account.inventory
                val replies = ArrayList<Outgoing>(count)
                for (i in 0 until count) {
                    val itemId: UUID
                    val parentId: UUID
                    val callbackId: Long
                    val groupId: UUID
                    val baseMask: Long
                    val ownerMask: Long
                    val groupMask: Long
                    val everyoneMask: Long
                    val nextOwnerMask: Long
                    val groupOwned: Boolean
                    val itemTransactionId: UUID
                    val assetType: Int
                    val invType: Int
                    val flags: Int
                    val saleType: Int
                    val salePrice: Int
                    val name: String
                    val description: String
                    val creationDate: Int
                    try {
                        itemId = r.uuid()
                        parentId = r.uuid()
                        callbackId = r.u32()
                        r.uuid() // CreatorID
                        r.uuid() // OwnerID
                        groupId = r.uuid()
                        baseMask = r.u32()
                        ownerMask = r.u32()
                        groupMask = r.u32()
                        everyoneMask = r.u32()
                        nextOwnerMask = r.u32()
                        groupOwned = r.bool()
                        itemTransactionId = r.uuid()
                        assetType = r.s8()
                        invType = r.s8()
                        flags = r.u32().toInt()
                        saleType = r.u8()
                        salePrice = r.s32()
                        name = r.str1()
                        description = r.str1()
                        creationDate = r.s32()
                        r.u32() // CRC
                    } catch (_: IllegalArgumentException) {
                        break
                    }
                    val effectiveTxId = if (itemTransactionId != Messages.NULL_UUID) {
                        itemTransactionId
                    } else {
                        headerTransactionId
                    }
                    val updatedItem = inv.updateItem(
                        itemId = itemId,
                        ownerId = peer.account.id,
                        parentId = parentId,
                        name = name,
                        description = description,
                        groupId = groupId,
                        groupOwned = groupOwned,
                        baseMask = baseMask,
                        ownerMask = ownerMask,
                        groupMask = groupMask,
                        everyoneMask = everyoneMask,
                        nextOwnerMask = nextOwnerMask,
                        flags = flags,
                        saleType = saleType,
                        salePrice = salePrice,
                        creationDate = creationDate,
                    )
                    if (updatedItem != null) {
                        replies += Messages.updateCreateInventoryItem(
                            agentId = peer.account.id,
                            simApproved = true,
                            transactionId = effectiveTxId,
                            items = listOf(updatedItem),
                            callbackIds = listOf(callbackId),
                        )
                    } else {
                        replies += Messages.updateCreateInventoryItem(
                            agentId = peer.account.id,
                            simApproved = false,
                            transactionId = effectiveTxId,
                            items = listOf(
                                rejectedInventoryItem(
                                    ownerId = peer.account.id,
                                    parentId = parentId,
                                    itemId = itemId,
                                    assetType = assetType,
                                    invType = invType,
                                ),
                            ),
                            callbackIds = listOf(callbackId),
                        )
                    }
                }
                for (reply in replies) {
                    sendPacket(peer, reply)
                }
            }

            Msg.CopyInventoryItem -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val count = if (r.remaining >= 1) r.u8() else 0
                val inv = peer.account.inventory
                for (i in 0 until count) {
                    val callbackId: Long
                    val oldAgentId: UUID
                    val oldItemId: UUID
                    val newFolderId: UUID
                    val newName: String
                    try {
                        callbackId = r.u32()
                        oldAgentId = r.uuid()
                        oldItemId = r.uuid()
                        newFolderId = r.uuid()
                        newName = r.str1()
                    } catch (_: IllegalArgumentException) {
                        break
                    }
                    val existing = when (oldAgentId) {
                        LocalGridServer.LIBRARY_OWNER_ID -> libraryInventory.findItem(oldItemId)
                        peer.account.id, Messages.NULL_UUID -> inv.findItem(oldItemId)
                        else -> null
                    }
                    val copiedItem = existing?.let {
                        inv.copyItem(
                            sourceItem = it,
                            newFolderId = newFolderId,
                            newName = newName,
                            ownerId = peer.account.id,
                        )
                    }
                    if (copiedItem != null) {
                        sendPacket(
                            peer,
                            Messages.updateCreateInventoryItem(
                                agentId = peer.account.id,
                                simApproved = true,
                                transactionId = Messages.NULL_UUID,
                                items = listOf(copiedItem),
                                callbackIds = listOf(callbackId),
                            ),
                        )
                    } else {
                        sendPacket(
                            peer,
                            Messages.updateCreateInventoryItem(
                                agentId = peer.account.id,
                                simApproved = false,
                                transactionId = Messages.NULL_UUID,
                                items = listOf(
                                    rejectedInventoryItem(
                                        ownerId = peer.account.id,
                                        parentId = newFolderId,
                                    ),
                                ),
                                callbackIds = listOf(callbackId),
                            ),
                        )
                    }
                }
            }

            Msg.RemoveInventoryItem -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val count = r.u8()
                val inv = peer.account.inventory
                repeat(count) {
                    val itemId = r.uuid()
                    inv.removeItem(itemId)
                }
            }

            Msg.LinkInventoryItem -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val callbackId: Long
                val folderId: UUID
                val transactionId: UUID
                val oldItemId: UUID
                val assetType: Int
                val invType: Int
                val name: String
                val desc: String
                try {
                    callbackId = r.u32()
                    folderId = r.uuid()
                    transactionId = r.uuid()
                    oldItemId = r.uuid()
                    assetType = r.s8()
                    invType = r.s8()
                    name = r.str1()
                    desc = r.str1()
                } catch (_: IllegalArgumentException) {
                    return
                }
                val isFolderLink = assetType == 25
                val targetExistsInLibrary = if (isFolderLink) {
                    libraryInventory.hasFolder(oldItemId)
                } else {
                    libraryInventory.hasItem(oldItemId)
                }
                val createdLink = peer.account.inventory.linkItem(
                    folderId = folderId,
                    targetId = oldItemId,
                    assetType = assetType,
                    invType = invType,
                    name = name,
                    description = desc,
                    ownerId = peer.account.id,
                    targetExistsExternally = targetExistsInLibrary,
                )
                if (createdLink != null) {
                    sendPacket(
                        peer,
                        Messages.updateCreateInventoryItem(
                            agentId = peer.account.id,
                            simApproved = true,
                            transactionId = transactionId,
                            items = listOf(createdLink),
                            callbackIds = listOf(callbackId),
                        ),
                    )
                } else {
                    sendPacket(
                        peer,
                        Messages.updateCreateInventoryItem(
                            agentId = peer.account.id,
                            simApproved = false,
                            transactionId = transactionId,
                            items = listOf(
                                rejectedInventoryItem(
                                    ownerId = peer.account.id,
                                    parentId = folderId,
                                    assetType = assetType,
                                    invType = invType,
                                ),
                            ),
                            callbackIds = listOf(callbackId),
                        ),
                    )
                }
            }

            Msg.FetchInventoryDescendents -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val folderId = r.uuid()
                val ownerId = r.uuid()
                r.s32() // SortOrder
                val fetchFolders = r.bool()
                val fetchItems = r.bool()
                val inv = if (ownerId == LocalGridServer.LIBRARY_OWNER_ID) libraryInventory else peer.account.inventory
                val snapshot = inv.fetchDescendents(
                    folderId = folderId,
                    fetchFolders = fetchFolders,
                    fetchItems = fetchItems,
                )
                val version = snapshot?.folder?.version ?: 1
                val childFolders = snapshot?.folders ?: emptyList()
                val childItems = snapshot?.items ?: emptyList()
                val maxDatagramBytes = minOf(
                    LocalGridServer.MAX_UDP_DATAGRAM_BYTES,
                    LocalGridServer.MAX_BULK_UPDATE_DATAGRAM_BYTES,
                )
                val packets = Messages.inventoryDescendentsChunks(
                    folderId = folderId,
                    ownerId = ownerId,
                    version = version,
                    descendents = childFolders.size + childItems.size,
                    folders = childFolders,
                    items = childItems,
                    maxDatagramBytes = maxDatagramBytes,
                )
                for (packet in packets) {
                    sendPacket(peer, packet)
                }
            }

            Msg.RezObject -> handleRezObject(peer, body)

            Msg.RezRestoreToWorld -> handleRezRestoreToWorld(peer, body)

            Msg.DeRezObject -> handleDeRezObject(peer, body)

            Msg.RequestTaskInventory -> handleRequestTaskInventory(peer, body)

            Msg.RequestXfer -> handleRequestXfer(peer, body)

            Msg.ConfirmXferPacket -> Unit

            Msg.UpdateTaskInventory -> handleUpdateTaskInventory(peer, body)

            Msg.MoveTaskInventory -> handleMoveTaskInventory(peer, body)

            Msg.RemoveTaskInventory -> handleRemoveTaskInventory(body)

            Msg.LogoutRequest -> {
                peerByAgent.remove(peer.account.id)
                peerByCircuit.remove(peer.circuitCode)
                capabilityOwners.remove(peer.capabilityToken)
                physicsLoop.updatePhysicsSchedule()
                sendPacket(peer, Outgoing(Msg.LogoutReply, WireWriter().uuid(peer.account.id).uuid(peer.session).u8(1).uuid(UUID(0, 0)).toByteArray(), true))
            }
        }
    }

    private fun rejectedInventoryItem(
        ownerId: UUID,
        parentId: UUID,
        itemId: UUID = Messages.NULL_UUID,
        assetType: Int = 0,
        invType: Int = 0,
    ): InventoryItem = InventoryItem(
        id = itemId,
        parentId = parentId,
        name = "",
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = null,
        ownerId = ownerId,
        creatorId = ownerId,
    )

    private fun sendMapBlockReply(
        peer: LocalGridPeer,
        flags: Long,
        includeLocal: Boolean,
        sendNotFoundSentinel: Boolean = false,
    ) {
        val w = WireWriter().uuid(peer.account.id).u32(flags)
        when {
            includeLocal -> {
                w.u8(1)
                    .u16(LocalGridServer.REGION_X)
                    .u16(LocalGridServer.REGION_Y)
                    .str1(LocalGridServer.REGION_NAME)
                    .u8(13) // General
                    .u32(0)
                    .u8(LocalGridServer.WATER_HEIGHT.toInt())
                    .u8(peerByAgent.size.coerceAtMost(255))
                    .uuid(UUID(0, 0))
            }

            sendNotFoundSentinel -> {
                w.u8(1)
                    .u16(0)
                    .u16(0)
                    .str1("")
                    .u8(255)
                    .u32(0)
                    .u8(0)
                    .u8(0)
                    .uuid(UUID(0, 0))
            }

            else -> w.u8(0)
        }
        sendPacket(peer, Outgoing(Msg.MapBlockReply, w.toByteArray(), true))
    }

    private fun sendMapItemReply(
        peer: LocalGridPeer,
        flags: Long,
        itemType: Int,
        requestedHandle: Long,
    ) {
        val w = WireWriter()
            .uuid(peer.account.id)
            .u32(flags)
            .u32(itemType.toLong() and 0xFFFFFFFFL)
        if (requestedHandle != LocalGridServer.LOCAL_REGION_HANDLE) {
            w.u8(0)
            sendPacket(peer, Outgoing(Msg.MapItemReply, w.toByteArray(), true))
            return
        }
        val baseGlobalX = LocalGridServer.REGION_X.toLong() * 256L
        val baseGlobalY = LocalGridServer.REGION_Y.toLong() * 256L
        when (itemType) {
            MapItemType.AGENT_LOCATIONS -> {
                val peers = peerByAgent.values.take(255)
                w.u8(peers.size)
                for (p in peers) {
                    val pos = synchronized(p) { p.physics }
                    val gx = baseGlobalX + pos.x.toLong().coerceIn(0L, 255L)
                    val gy = baseGlobalY + pos.y.toLong().coerceIn(0L, 255L)
                    w.u32(gx).u32(gy).uuid(p.account.id).s32(1).s32(0).str1("")
                }
            }

            MapItemType.INFOHUB -> {
                w.u8(1)
                w.u32(baseGlobalX + 128L)
                    .u32(baseGlobalY + 128L)
                    .uuid(UUID(0L, 1L))
                    .s32(0)
                    .s32(0)
                    .str1("${LocalGridServer.REGION_NAME} Infohub")
            }

            MapItemType.LAND_FOR_SALE -> {
                w.u8(1)
                w.u32(baseGlobalX + 96L)
                    .u32(baseGlobalY + 160L)
                    .uuid(UUID(0L, 2L))
                    .s32(512)
                    .s32(1500)
                    .str1("${LocalGridServer.REGION_NAME} Parcel for Sale")
            }

            else -> w.u8(0)
        }
        sendPacket(peer, Outgoing(Msg.MapItemReply, w.toByteArray(), true))
    }

    private fun handleTeleportLocationRequest(peer: LocalGridPeer, body: ByteArray) {
        // AgentID (16) + SessionID (16) + RegionHandle (8) + Position (12) + LookAt (12) = 64 bytes
        if (body.size < 64) {
            sendTeleportFailed(peer, TeleportMessages.CODE_INVALID_TELEPORT)
            return
        }
        val r = WireReader(body)
        r.uuid()
        r.uuid()
        val regionHandle = r.u64()
        val position = r.vec3()
        val lookAt = r.vec3()
        if (position.any { !it.isFinite() } || lookAt.any { !it.isFinite() }) {
            sendTeleportFailed(peer, TeleportMessages.CODE_INVALID_TELEPORT)
            return
        }
        if (regionHandle != LocalGridServer.LOCAL_REGION_HANDLE) {
            sendTeleportFailed(peer, TeleportMessages.CODE_NO_HOST)
            return
        }
        teleportPeerLocally(peer, position[0], position[1], position[2], lookAt)
    }

    private fun handleTeleportLandmarkRequest(peer: LocalGridPeer, body: ByteArray) {
        // AgentID (16) + SessionID (16) + LandmarkID (16) = 48 bytes
        if (body.size < 48) {
            sendTeleportFailed(peer, TeleportMessages.CODE_INVALID_TELEPORT)
            return
        }
        val r = WireReader(body)
        r.uuid()
        r.uuid()
        val landmarkId = r.uuid()
        if (landmarkId == Messages.NULL_UUID) {
            val spawn = defaultLocalGridSpawnState()
            teleportPeerLocally(peer, spawn.x, spawn.y, spawn.z, floatArrayOf(1f, 0f, 0f))
        } else {
            sendTeleportFailed(peer, TeleportMessages.CODE_LANDMARK_NOT_FOUND)
        }
    }

    private fun resolveLandingPosition(
        reqX: Float,
        reqY: Float,
        reqZ: Float,
        colliders: List<LocalSimPhysics.PrimCollider>,
    ): FloatArray {
        val minZ = LocalGridServer.TERRAIN_HEIGHT + LocalSimPhysics.STANDING_HALF_HEIGHT
        val clampedX = reqX.coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX)
        val clampedY = reqY.coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX)
        val clampedZ = reqZ.coerceIn(minZ, LocalSimPhysics.MAX_ALTITUDE)
        if (!LocalSimPhysics.intersectsAnyCollider(clampedX, clampedY, clampedZ, LocalSimPhysics.STANDING_HALF_HEIGHT, colliders)) {
            return floatArrayOf(clampedX, clampedY, clampedZ)
        }

        val halfH = LocalSimPhysics.STANDING_HALF_HEIGHT
        val radius = LocalSimPhysics.AVATAR_RADIUS
        val clearance = 0.05f
        val blocking = LocalSimPhysics.firstIntersectingCollider(clampedX, clampedY, clampedZ, halfH, colliders)
        if (blocking != null) {
            val candidates = ArrayList<FloatArray>(6)
            val mtv = blocking.horizontalMtv(clampedX, clampedY, clampedX, clampedY, clampedZ, halfH)
            if (mtv != null) {
                val mtvLen = hypot(mtv.x, mtv.y)
                if (mtvLen > 1e-6f) {
                    val pushScale = (mtvLen + clearance) / mtvLen
                    candidates.add(
                        floatArrayOf(
                            (clampedX + mtv.x * pushScale).coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX),
                            (clampedY + mtv.y * pushScale).coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX),
                            clampedZ,
                        ),
                    )
                }
            }
            val blockingTop = blocking.footprintSurfaceBounds(clampedX, clampedY)?.highestTopZ ?: blocking.maxZ
            candidates.add(
                floatArrayOf((blocking.minX - radius - clearance).coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX), clampedY, clampedZ),
            )
            candidates.add(
                floatArrayOf((blocking.maxX + radius + clearance).coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX), clampedY, clampedZ),
            )
            candidates.add(
                floatArrayOf(clampedX, (blocking.minY - radius - clearance).coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX), clampedZ),
            )
            candidates.add(
                floatArrayOf(clampedX, (blocking.maxY + radius + clearance).coerceIn(LocalSimPhysics.REGION_MIN, LocalSimPhysics.REGION_MAX), clampedZ),
            )
            candidates.add(
                floatArrayOf(clampedX, clampedY, (blockingTop + halfH).coerceIn(minZ, LocalSimPhysics.MAX_ALTITUDE)),
            )
            val best = candidates
                .filter { !LocalSimPhysics.intersectsAnyCollider(it[0], it[1], it[2], halfH, colliders) }
                .minByOrNull { c ->
                    val dx = c[0] - clampedX
                    val dy = c[1] - clampedY
                    val dz = c[2] - clampedZ
                    dx * dx + dy * dy + dz * dz
                }
            if (best != null) return best
        }

        // Fallback for clustered colliders: rise above the highest horizontally overlapping collider.
        val highestTop = LocalSimPhysics.highestTopSurface(clampedX, clampedY, LocalGridServer.TERRAIN_HEIGHT, colliders)
        val raisedZ = (highestTop + halfH).coerceIn(minZ, LocalSimPhysics.MAX_ALTITUDE)
        if (!LocalSimPhysics.intersectsAnyCollider(clampedX, clampedY, raisedZ, halfH, colliders)) {
            return floatArrayOf(clampedX, clampedY, raisedZ)
        }
        return floatArrayOf(LocalGridServer.SPAWN_X, LocalGridServer.SPAWN_Y, LocalGridServer.SPAWN_Z)
    }

    private fun teleportPeerLocally(
        peer: LocalGridPeer,
        reqX: Float,
        reqY: Float,
        reqZ: Float,
        lookAt: FloatArray,
    ) {
        val colliders = sceneColliders()
        val landing = resolveLandingPosition(reqX, reqY, reqZ, colliders)
        val x = landing[0]
        val y = landing[1]
        val z = landing[2]
        val supportHeight = LocalSimPhysics.computeSupportHeight(
            x = x,
            y = y,
            currentZ = z,
            currentHalfH = LocalSimPhysics.STANDING_HALF_HEIGHT,
            terrainHeight = LocalGridServer.TERRAIN_HEIGHT,
            colliders = colliders,
            allowRampStepUp = false,
        )
        val grounded = z <= supportHeight + LocalSimPhysics.STANDING_HALF_HEIGHT + 0.01f
        val lookHorizSq = lookAt[0] * lookAt[0] + lookAt[1] * lookAt[1]
        val parsedYaw = if (lookHorizSq > 1e-6f) Messages.wrapAngle(atan2(lookAt[1], lookAt[0])) else null

        val (arrivedState, sitAnimsChangedTo, resolvedLookAt) = synchronized(peer) {
            val prev = peer.physics
            val targetYaw = parsedYaw ?: prev.yaw
            val next = LocalSimPhysics.AvatarPhysicsState(
                x = x,
                y = y,
                z = z,
                vx = 0f,
                vy = 0f,
                vz = 0f,
                yaw = targetYaw,
                angularVelZ = 0f,
                flying = false,
                grounded = grounded,
                crouching = false,
                seatedOnLocalId = 0L,
                sittingOnGround = false,
                standX = x,
                standY = y,
                standZ = z,
                sitLocalX = 0f,
                sitLocalY = 0f,
                sitLocalZ = 0f,
                sitLocalRotation = Quat.IDENTITY,
                supportHeight = supportHeight,
            )
            peer.physics = next
            peer.input = peer.input.copy(controlFlags = 0L, clientDrivenYaw = false)
            peer.pendingSitTargetId = null
            peer.yawTracker.resetForTeleport(targetYaw)
            val prevAnims = localGridAnimationsFor(prev)
            val nextAnims = localGridAnimationsFor(next)
            val animsChanged = if (nextAnims != prevAnims) nextAnims else null
            val outLookAt = if (parsedYaw != null) {
                lookAt
            } else {
                floatArrayOf(cos(targetYaw), sin(targetYaw), 0f)
            }
            Triple(next, animsChanged, outLookAt)
        }

        val update = physicsLoop.avatarUpdate(peer, arrivedState)
        val animUpdate = sitAnimsChangedTo?.let { physicsLoop.avatarAnimation(peer.account.id, it) }
        for (recipient in peerByAgent.values) {
            sendPacket(recipient, update)
            if (animUpdate != null) {
                sendPacket(recipient, animUpdate)
            }
        }
        sendPacket(
            peer,
            Outgoing(
                Msg.TeleportLocal,
                WireWriter()
                    .uuid(peer.account.id)
                    .u32(0L)
                    .vec3(arrivedState.x, arrivedState.y, arrivedState.z)
                    .vec3(resolvedLookAt[0], resolvedLookAt[1], resolvedLookAt[2])
                    .u32(0L)
                    .toByteArray(),
                true,
            ),
        )
    }

    private fun sendTeleportFailed(peer: LocalGridPeer, reasonCode: String) {
        sendPacket(
            peer,
            Outgoing(
                Msg.TeleportFailed,
                WireWriter()
                    .uuid(peer.account.id)
                    .str1(reasonCode)
                    .u8(0)
                    .toByteArray(),
                true,
            ),
        )
    }

    private data class ParsedInventoryData(
        val itemId: UUID,
        val folderId: UUID,
        val creatorId: UUID,
        val ownerId: UUID,
        val groupId: UUID,
        val baseMask: Long,
        val ownerMask: Long,
        val groupMask: Long,
        val everyoneMask: Long,
        val nextOwnerMask: Long,
        val groupOwned: Boolean,
        val transactionId: UUID,
        val assetType: Int,
        val invType: Int,
        val flags: Long,
        val saleType: Int,
        val salePrice: Int,
        val name: String,
        val description: String,
        val creationDate: Int,
    )

    private fun readInventoryData(r: WireReader): ParsedInventoryData {
        val itemId = r.uuid()
        val folderId = r.uuid()
        val creatorId = r.uuid()
        val ownerId = r.uuid()
        val groupId = r.uuid()
        val baseMask = r.u32()
        val ownerMask = r.u32()
        val groupMask = r.u32()
        val everyoneMask = r.u32()
        val nextOwnerMask = r.u32()
        val groupOwned = r.bool()
        val transactionId = r.uuid()
        val assetType = r.s8()
        val invType = r.s8()
        val flags = r.u32()
        val saleType = r.u8()
        val salePrice = r.s32()
        val name = r.str1()
        val description = r.str1()
        val creationDate = r.s32()
        r.u32() // CRC
        return ParsedInventoryData(
            itemId = itemId,
            folderId = folderId,
            creatorId = creatorId,
            ownerId = ownerId,
            groupId = groupId,
            baseMask = baseMask,
            ownerMask = ownerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            nextOwnerMask = nextOwnerMask,
            groupOwned = groupOwned,
            transactionId = transactionId,
            assetType = assetType,
            invType = invType,
            flags = flags,
            saleType = saleType,
            salePrice = salePrice,
            name = name,
            description = description,
            creationDate = creationDate,
        )
    }

    private fun handleRezObject(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        val rayEnd: FloatArray
        val removeItem: Boolean
        val invData: ParsedInventoryData
        try {
            r.uuid() // AgentID
            r.uuid() // SessionID
            r.uuid() // GroupID
            r.uuid() // FromTaskID
            r.u8() // BypassRaycast
            r.vec3() // RayStart
            rayEnd = r.vec3()
            r.uuid() // RayTargetID
            r.u8() // RayEndIsIntersection
            r.u8() // RezSelected
            removeItem = r.u8() != 0
            r.u32() // ItemFlags
            r.u32() // GroupMask
            r.u32() // EveryoneMask
            r.u32() // NextOwnerMask
            invData = readInventoryData(r)
        } catch (_: IllegalArgumentException) {
            return
        }
        val item = peer.account.inventory.findItem(invData.itemId)
            ?: libraryInventory.findItem(invData.itemId)
            ?: return
        val result = sceneBridge.rezInventoryObject(
            peer = peer,
            item = item,
            position = Vec3(rayEnd[0], rayEnd[1], rayEnd[2]),
            restoreSavedTransform = false,
            removeItemFromInventory = removeItem,
        )
        result.removedInventoryItemId?.let { removedId ->
            sendPacket(peer, Messages.removeInventoryItem(peer.account.id, peer.session, removedId))
        }
    }

    private fun handleRezRestoreToWorld(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        val invData = try {
            r.uuid() // AgentID
            r.uuid() // SessionID
            readInventoryData(r)
        } catch (_: IllegalArgumentException) {
            return
        }
        val item = peer.account.inventory.findItem(invData.itemId)
            ?: libraryInventory.findItem(invData.itemId)
            ?: return
        val result = sceneBridge.rezInventoryObject(
            peer = peer,
            item = item,
            position = null,
            restoreSavedTransform = true,
            removeItemFromInventory = false,
        )
        result.removedInventoryItemId?.let { removedId ->
            sendPacket(peer, Messages.removeInventoryItem(peer.account.id, peer.session, removedId))
        }
    }

    private fun handleDeRezObject(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        val destination: Int
        val destFolderId: UUID
        val transactionId: UUID
        val localIds: List<Long>
        try {
            r.uuid() // AgentID
            r.uuid() // SessionID
            r.uuid() // GroupID
            destination = r.u8()
            destFolderId = r.uuid()
            transactionId = r.uuid()
            r.u8() // PacketCount
            r.u8() // PacketNumber
            val count = r.u8()
            localIds = List(count) { r.u32() }
        } catch (_: IllegalArgumentException) {
            return
        }
        val result = sceneBridge.deRezObjects(
            peer = peer,
            localIds = localIds,
            destination = destination,
            destFolderId = destFolderId,
            transactionId = transactionId,
        )
        if (result.createdItems.isNotEmpty()) {
            val maxDatagramBytes = minOf(
                LocalGridServer.MAX_UDP_DATAGRAM_BYTES,
                LocalGridServer.MAX_BULK_UPDATE_DATAGRAM_BYTES,
            )
            val packets = Messages.bulkUpdateInventoryChunks(
                agentId = peer.account.id,
                transactionId = transactionId,
                folders = emptyList(),
                items = result.createdItems,
                maxDatagramBytes = maxDatagramBytes,
            )
            for (packet in packets) {
                sendPacket(peer, packet)
            }
        }
        sendPacket(
            peer,
            Outgoing(
                Msg.DeRezAck,
                WireWriter().uuid(transactionId).bool(result.success).toByteArray(),
                true,
            ),
        )
    }

    private fun handleRequestTaskInventory(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        val localId = try {
            r.uuid() // AgentID
            r.uuid() // SessionID
            r.u32()
        } catch (_: IllegalArgumentException) {
            return
        }
        val reply = sceneBridge.requestTaskInventory(localId) ?: return
        sendPacket(
            peer,
            Outgoing(
                Msg.ReplyTaskInventory,
                WireWriter().uuid(reply.taskId).s16(reply.serial).str1(reply.filename).toByteArray(),
                true,
            ),
        )
    }

    private fun handleRequestXfer(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        val xferId: Long
        val filename: String
        val deleteOnCompletion: Boolean
        try {
            xferId = r.u64()
            filename = r.str1()
            r.u8() // FilePath
            deleteOnCompletion = r.bool()
            r.bool() // UseBigPackets
            r.uuid() // VFileID
            r.s16() // VFileType
        } catch (_: IllegalArgumentException) {
            return
        }
        val payload = sceneBridge.takeTaskXferPayload(filename, deleteOnCompletion)
        if (payload == null) {
            sendPacket(peer, Messages.abortXfer(xferId, -1))
            return
        }
        if (payload.isEmpty()) {
            sendPacket(
                peer,
                Messages.sendXferPacket(
                    xferId = xferId,
                    packetNum = 0,
                    payload = ByteArray(0),
                    isLast = true,
                    totalSizePrefix = 0,
                ),
            )
            return
        }
        var offset = 0
        var packetNum = 0
        while (offset < payload.size) {
            val end = minOf(offset + XFER_CHUNK_BYTES, payload.size)
            val chunk = payload.copyOfRange(offset, end)
            val isLast = end >= payload.size
            sendPacket(
                peer,
                Messages.sendXferPacket(
                    xferId = xferId,
                    packetNum = packetNum,
                    payload = chunk,
                    isLast = isLast,
                    totalSizePrefix = if (packetNum == 0) payload.size else null,
                ),
            )
            offset = end
            packetNum++
        }
    }

    private fun handleUpdateTaskInventory(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        val localId: Long
        val invData: ParsedInventoryData
        try {
            r.uuid() // AgentID
            r.uuid() // SessionID
            localId = r.u32()
            r.u8() // Key
            invData = readInventoryData(r)
        } catch (_: IllegalArgumentException) {
            return
        }
        val taskItem = TaskInventoryItem(
            itemId = invData.itemId,
            parentId = invData.folderId,
            assetId = null,
            name = invData.name.ifBlank { "Unnamed Item" },
            description = invData.description,
            assetType = invData.assetType,
            invType = invData.invType,
            flags = invData.flags,
            ownerMask = invData.ownerMask,
            nextOwnerMask = invData.nextOwnerMask,
            ownerId = invData.ownerId.takeIf { it != Messages.NULL_UUID },
            baseMask = invData.baseMask,
            groupMask = invData.groupMask,
            everyoneMask = invData.everyoneMask,
            groupId = invData.groupId.takeIf { it != Messages.NULL_UUID },
            creatorId = invData.creatorId.takeIf { it != Messages.NULL_UUID },
            saleType = invData.saleType,
            salePrice = invData.salePrice,
            creationDate = invData.creationDate,
            groupOwned = invData.groupOwned,
        )
        val _ = sceneBridge.updateTaskInventory(peer, localId, taskItem)
    }

    private fun handleMoveTaskInventory(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        val folderId: UUID
        val localId: Long
        val itemId: UUID
        try {
            r.uuid() // AgentID
            r.uuid() // SessionID
            folderId = r.uuid()
            localId = r.u32()
            itemId = r.uuid()
        } catch (_: IllegalArgumentException) {
            return
        }
        val created = sceneBridge.moveTaskInventory(peer, localId, itemId, folderId) ?: return
        val maxDatagramBytes = minOf(
            LocalGridServer.MAX_UDP_DATAGRAM_BYTES,
            LocalGridServer.MAX_BULK_UPDATE_DATAGRAM_BYTES,
        )
        val packets = Messages.bulkUpdateInventoryChunks(
            agentId = peer.account.id,
            transactionId = UUID.randomUUID(),
            folders = emptyList(),
            items = listOf(created),
            maxDatagramBytes = maxDatagramBytes,
        )
        for (packet in packets) {
            sendPacket(peer, packet)
        }
    }

    private fun handleRemoveTaskInventory(body: ByteArray) {
        val r = WireReader(body)
        val localId: Long
        val itemId: UUID
        try {
            r.uuid() // AgentID
            r.uuid() // SessionID
            localId = r.u32()
            itemId = r.uuid()
        } catch (_: IllegalArgumentException) {
            return
        }
        val _ = sceneBridge.removeTaskInventory(localId, itemId)
    }

    companion object {
        private const val XFER_CHUNK_BYTES = 1_000
    }
}
