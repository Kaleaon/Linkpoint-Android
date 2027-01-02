package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.HypergridAuditFinding
import app.linkpoint.core.model.HypergridAuditIssue
import app.linkpoint.core.model.HypergridSuitcaseAudit
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class HypergridSuitcaseRemediationSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val events = CopyOnWriteArrayList<String>()
        val attachmentEvents = TestSignal()
        val rezzedAttachments = CopyOnWriteArrayList<Pair<UUID, Int>>()
        val detachedAttachments = CopyOnWriteArrayList<UUID>()

        @Volatile var running = true
        private var seq = 0

        @Volatile private var client: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(8192)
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
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64((1000L * 256L shl 32) or (1000L * 256L))
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.RezSingleAttachmentFromInv -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val itemId = r.uuid()
                        val _ = r.uuid() // OwnerID
                        val attachPt = r.u8()
                        val _ = rezzedAttachments.add(itemId to attachPt)
                        val _ = events.add("attach:$itemId:$attachPt")
                        attachmentEvents.signal()
                    }

                    Msg.DetachAttachmentIntoInv -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // AgentID
                        val itemId = r.uuid()
                        val _ = detachedAttachments.add(itemId)
                        val _ = events.add("detach:$itemId")
                        attachmentEvents.signal()
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun send(msg: Outgoing, zero: Boolean = false) {
            val dst = client ?: return
            val s = ++seq
            val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
            val raw = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, msg.id, msg.body)
            } else {
                PacketCodec.encode(s, flags, msg.id, msg.body)
            }
            socket.send(DatagramPacket(raw, raw.size, dst))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(1000)
        }
    }

    private class RecordingAis(
        private val onCopyItem: suspend (itemId: String, targetFolderId: String, newName: String) -> String = { _, _, _ ->
            UUID.randomUUID().toString()
        },
        private val onCreateLink: suspend (folderId: String, targetId: String, description: String) -> Unit = { _, _, _ -> },
    ) : AisOperations {
        val copiedItems = CopyOnWriteArrayList<Triple<String, String, String>>()
        val createdLinks = CopyOnWriteArrayList<Triple<String, String, String>>()
        val deletedItems = CopyOnWriteArrayList<String>()

        override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = UUID.randomUUID().toString()
        override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
        override suspend fun deleteFolder(folderId: String): Boolean = true
        override suspend fun purgeFolder(folderId: String): Boolean = true
        override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
        override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
            val _ = copiedItems.add(Triple(itemId, targetFolderId, newName))
            return onCopyItem(itemId, targetFolderId, newName)
        }
        override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
        override suspend fun deleteItem(itemId: String): Boolean {
            val _ = deletedItems.add(itemId)
            return true
        }
        override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
        override suspend fun createLink(
            folderId: String,
            targetId: String,
            assetType: Int,
            invType: Int,
            name: String,
            description: String,
        ): String {
            val _ = createdLinks.add(Triple(folderId, targetId, description))
            onCreateLink(folderId, targetId, description)
            return UUID.randomUUID().toString()
        }

        override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { link ->
            createLink(folderId, link.targetId, link.assetType, link.invType, link.name, link.description)
        }
    }

    private fun stubHttp(
        fetchItemResponses: Map<UUID, InventoryItem> = emptyMap(),
    ): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            if (url.endsWith("/seed")) {
                val xml = Llsd.toXml(
                    mapOf(
                        "InventoryAPIv3" to "https://sim.test/ais",
                        "FetchInventory2" to "https://sim.test/fetch_inventory2",
                    ),
                )
                return HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
            }
            if (url == "https://sim.test/fetch_inventory2") {
                val parsed = Llsd.parseXml(body.toString(Charsets.UTF_8)) as? Map<*, *>
                val requested = (parsed?.get("items") as? List<*>).orEmpty()
                val returnedItems = requested.mapNotNull { entry ->
                    val map = entry as? Map<*, *> ?: return@mapNotNull null
                    val idStr = map["item_id"]?.toString() ?: return@mapNotNull null
                    val id = runCatching { UUID.fromString(idStr) }.getOrNull() ?: return@mapNotNull null
                    val item = fetchItemResponses[id] ?: return@mapNotNull null
                    mapOf(
                        "item_id" to item.id.toString(),
                        "parent_id" to item.parentId.toString(),
                        "name" to item.name,
                        "desc" to item.description,
                        "type" to item.assetType,
                        "inv_type" to item.invType,
                        "asset_id" to (item.assetId ?: Messages.NULL_UUID).toString(),
                        "flags" to item.flags,
                        "permissions" to mapOf(
                            "owner_mask" to item.ownerMask,
                            "base_mask" to item.baseMask,
                            "group_mask" to item.groupMask,
                            "everyone_mask" to item.everyoneMask,
                            "next_owner_mask" to item.nextOwnerMask,
                        ),
                    )
                }
                val xml = Llsd.toXml(mapOf("items" to returnedItems))
                return HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
            }
            return HttpResponse(404, ByteArray(0))
        }
    }

    private fun injectRepository(session: ViewerSession, ais: RecordingAis) {
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun copyItem(
                itemId: UUID,
                targetFolderId: UUID,
                newName: String,
                oldAgentId: UUID?,
            ): String = ais.copyItem(itemId.toString(), targetFolderId.toString(), newName)
        }
        val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource(packetSender = udpSender))
        val repoField = ViewerSession::class.java.getDeclaredField("cachedInventoryRepo").apply { isAccessible = true }
        val urlField = ViewerSession::class.java.getDeclaredField("cachedInventoryAisUrl").apply { isAccessible = true }
        repoField.set(session, repo)
        urlField.set(session, "https://sim.test/ais")
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(session: ViewerSession, state: InventoryState) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOpenSimPlatform(session: ViewerSession) {
        val field = ViewerSession::class.java.getDeclaredField("_gridCapabilityProfile").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<GridCapabilityProfile>).value =
            GridCapabilityProfile(platform = GridPlatform.OPENSIM)
    }

    private suspend fun connectOpenSimSession(
        sim: FakeSim,
        scope: CoroutineScope,
        rootId: UUID,
        cofId: UUID,
        suitcaseId: UUID,
        wardrobeId: UUID,
        fetchItemResponses: Map<UUID, InventoryItem> = emptyMap(),
    ): ViewerSession {
        val session = createTestViewerSession(stubHttp(fetchItemResponses), scope)
        val login = LoginResult(
            agentId = sim.agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = "",
            circuitCode = 42,
            simIp = "127.0.0.1",
            simPort = sim.socket.localPort,
            seedCapability = "https://sim.test/seed",
            firstName = "Ava",
            lastName = "Hypergrid",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = rootId.toString(),
            libraryRootId = null,
            libraryOwnerId = null,
            mfaHash = null,
            raw = emptyMap(),
            inventorySkeleton = listOf(
                InventoryFolder(rootId, null, "My Inventory", 8, 1),
                InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
            ),
            librarySkeleton = emptyList(),
        )
        session.connect(login)
        withTimeout(5_000L) {
            session.state.first { it == ConnectionState.CONNECTED }
            session.capabilities.first { "InventoryAPIv3" in it }
        }
        setOpenSimPlatform(session)
        return session
    }

    @Test
    fun `prefetchUnresolvedCurrentOutfitLinksAsync fetches missing suitcase targets and clears warning`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val suitcaseJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "HG Travel Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val cofLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = suitcaseJacket.name,
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "",
            assetId = suitcaseJacket.id,
        )

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
                fetchItemResponses = mapOf(suitcaseJacket.id to suitcaseJacket),
            )
            try {
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            cofId to listOf(cofLink),
                        ),
                        loaded = setOf(cofId),
                    ),
                )

                val beforeAudit = HypergridSuitcaseAudit.auditCurrentOutfit(
                    inventory = session.inventory.value,
                    targetGridHost = "hg.osgrid.org:80",
                    gridPlatform = GridPlatform.OPENSIM,
                )
                assertEquals(1, beforeAudit.unresolvedLinks.size)
                assertEquals(setOf(HypergridAuditIssue.UNRESOLVED_LINK), beforeAudit.findings.single().issues)
                assertFalse(beforeAudit.findings.single().canCopyToSuitcase)

                val resolvedCount = session.prefetchUnresolvedCurrentOutfitLinksAsync()
                assertEquals(1, resolvedCount)

                val afterAudit = HypergridSuitcaseAudit.auditCurrentOutfit(
                    inventory = session.inventory.value,
                    targetGridHost = "hg.osgrid.org:80",
                    gridPlatform = GridPlatform.OPENSIM,
                )
                assertFalse(afterAudit.hasWarnings)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCurrentOutfitForHypergridAsync replaces wearables and attachments in place and clears audit`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val outerSuitcaseJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Outer Suitcase Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val innerWardrobeJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Inner Wardrobe Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )

        val innerJacketLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = innerWardrobeJacket.name,
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "@1300",
            assetId = innerWardrobeJacket.id,
        )
        val outerJacketLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = outerSuitcaseJacket.name,
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "@1301",
            assetId = outerSuitcaseJacket.id,
        )
        val bootsLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = wardrobeBoots.name,
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.id,
        )

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                val ais = RecordingAis()
                injectRepository(session, ais)
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to listOf(outerSuitcaseJacket),
                            wardrobeId to listOf(innerWardrobeJacket, wardrobeBoots),
                            cofId to listOf(innerJacketLink, outerJacketLink, bootsLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.JACKET to listOf(
                            WornWearable(WearableType.JACKET, innerWardrobeJacket.id, innerWardrobeJacket.assetId!!, innerWardrobeJacket.name),
                            WornWearable(WearableType.JACKET, outerSuitcaseJacket.id, outerSuitcaseJacket.assetId!!, outerSuitcaseJacket.name),
                        ),
                    ),
                    syncedFromServer = true,
                )
                // Seed known attachment point (Right Foot = 8) for wardrobeBoots.
                session.attachmentStateReconciler.recordAttach(
                    itemIds = setOf(wardrobeBoots.id),
                    attachmentPt = 8,
                )

                val result = session.remediateCurrentOutfitForHypergridAsync("hg.osgrid.org:80")
                assertEquals(2, result.remediatedCount)
                assertEquals(0, result.failedCount)
                assertEquals(0, result.skippedRlvaCount)

                // Multi-layer jacket order preserved: copied inner jacket is still at index 0, outer at index 1.
                val jacketsAfter = session.wornWearables.value[WearableType.JACKET].orEmpty()
                assertEquals(2, jacketsAfter.size)
                assertEquals(outerSuitcaseJacket.id, jacketsAfter[1].itemId)
                assertTrue(session.inventory.value.isItemInSuitcase(session.inventory.value.findItem(jacketsAfter[0].itemId)!!))

                // Attachment copy attached to original point (8 | 0x80) BEFORE detaching old item.
                val copiedBootsId = result.itemResults.first { it.sourceItemId == wardrobeBoots.id }.copiedItemId!!
                val expectedWirePt = 8 or Messages.ATTACHMENT_ADD_FLAG
                // The client sending a UDP packet is not proof the simulator has received it.
                sim.attachmentEvents.awaitCondition(what = "remediated attachment packets") {
                    "attach:$copiedBootsId:$expectedWirePt" in sim.events &&
                        "detach:${wardrobeBoots.id}" in sim.events
                }
                val attachIdx = sim.events.indexOf("attach:$copiedBootsId:$expectedWirePt")
                val detachIdx = sim.events.indexOf("detach:${wardrobeBoots.id}")
                assertTrue("Expected attach before detach, got ${sim.events}", attachIdx >= 0 && detachIdx > attachIdx)

                // Re-auditing Current Outfit returns zero OUTSIDE_SUITCASE warnings.
                val postAudit = HypergridSuitcaseAudit.auditCurrentOutfit(
                    inventory = session.inventory.value,
                    targetGridHost = "hg.osgrid.org:80",
                    gridPlatform = GridPlatform.OPENSIM,
                )
                assertFalse("Expected no warnings after remediation, got ${postAudit.findings}", postAudit.hasWarnings)

                // Repeated remediation creates zero duplicate copies in My Suitcase.
                val copiesBeforeSecondRun = ais.copiedItems.size
                val secondResult = session.remediateCurrentOutfitForHypergridAsync("hg.osgrid.org:80")
                assertEquals(0, secondResult.remediatedCount)
                assertEquals(0, secondResult.failedCount)
                assertEquals(copiesBeforeSecondRun, ais.copiedItems.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCurrentOutfitForHypergridAsync isolates copy failures and skips RLVa locked items without detaching`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val failingItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Flaky Hat",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val succeedingItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Good Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val rlvaLockedJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "RLVa Locked Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )

        fun linkTo(item: InventoryItem) = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = item.name,
            assetType = ViewerSession.AT_LINK,
            invType = item.invType,
            description = "",
            assetId = item.id,
        )

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                val ais = RecordingAis(
                    onCopyItem = { itemId, _, _ ->
                        if (itemId == failingItem.id.toString()) {
                            throw IOException("Simulated server copy failure")
                        }
                        UUID.randomUUID().toString()
                    },
                )
                injectRepository(session, ais)
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            wardrobeId to listOf(failingItem, succeedingItem, rlvaLockedJacket),
                            cofId to listOf(linkTo(failingItem), linkTo(succeedingItem), linkTo(rlvaLockedJacket)),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(
                            WornWearable(WearableType.SHIRT, succeedingItem.id, succeedingItem.assetId!!, succeedingItem.name),
                        ),
                        WearableType.JACKET to listOf(
                            WornWearable(WearableType.JACKET, rlvaLockedJacket.id, rlvaLockedJacket.assetId!!, rlvaLockedJacket.name),
                        ),
                    ),
                    syncedFromServer = true,
                )
                // Lock jacket removal via RLVa.
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "HUD", "@remoutfit:jacket=n")

                val result = session.remediateCurrentOutfitForHypergridAsync("hg.osgrid.org:80")
                assertEquals(1, result.remediatedCount)
                assertEquals(1, result.failedCount)
                assertEquals(1, result.skippedRlvaCount)

                // Failing attachment was never detached.
                assertFalse(failingItem.id in sim.detachedAttachments)
                // RLVa-locked jacket was never copied to My Suitcase.
                assertFalse(ais.copiedItems.any { it.first == rlvaLockedJacket.id.toString() })
                // Succeeding shirt was remediated and is now in My Suitcase.
                val wornShirtId = session.wornWearables.value[WearableType.SHIRT].orEmpty().single().itemId
                assertTrue(session.inventory.value.isItemInSuitcase(session.inventory.value.findItem(wornShirtId)!!))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun simAgentWearablesUpdate(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        wearables: List<WornWearable>,
    ): Outgoing {
        val w = WireWriter().uuid(agentId).uuid(sessionId).u32(serialNum).u8(wearables.size)
        for (entry in wearables) {
            w.uuid(entry.itemId).uuid(entry.assetId).u8(entry.wearableType.code and 0xFF)
        }
        return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true)
    }

    @Test
    fun `remediateCurrentOutfitForHypergridAsync reconciles deferred AgentWearablesUpdate layer order on completion`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val innerWardrobeJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Inner Wardrobe Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val outerSuitcaseJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Outer Suitcase Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val innerSuitcaseShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Inner Suitcase Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val outerSuitcaseShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Outer Suitcase Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )

        val innerJacketLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = innerWardrobeJacket.name,
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "@1300",
            assetId = innerWardrobeJacket.id,
        )
        val outerJacketLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = outerSuitcaseJacket.name,
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "@1301",
            assetId = outerSuitcaseJacket.id,
        )
        val innerShirtLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = innerSuitcaseShirt.name,
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "@400",
            assetId = innerSuitcaseShirt.id,
        )
        val outerShirtLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = outerSuitcaseShirt.name,
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "@401",
            assetId = outerSuitcaseShirt.id,
        )

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                var injectedConcurrentUpdate = false
                val ais = RecordingAis(
                    onCreateLink = { _, _, _ ->
                        if (!injectedConcurrentUpdate) {
                            injectedConcurrentUpdate = true
                            // While remediation holds a pendingLayerOrderMutations token, an inbound
                            // AgentWearablesUpdate arrives with SHIRT layers reversed relative to COF
                            // (@400 inner, @401 outer). Reconciliation must be skipped mid-flight and
                            // then executed as soon as the remediation token is released.
                            assertTrue(
                                "Expected remediation to hold pendingLayerOrderMutations token during COF link sync",
                                session.pendingLayerOrderMutations.isNotEmpty(),
                            )
                            sim.send(
                                simAgentWearablesUpdate(
                                    agentId = sim.agent,
                                    sessionId = UUID.randomUUID(),
                                    serialNum = 2L,
                                    wearables = listOf(
                                        WornWearable(WearableType.JACKET, innerWardrobeJacket.id, innerWardrobeJacket.assetId!!, innerWardrobeJacket.name),
                                        WornWearable(WearableType.JACKET, outerSuitcaseJacket.id, outerSuitcaseJacket.assetId!!, outerSuitcaseJacket.name),
                                        WornWearable(WearableType.SHIRT, outerSuitcaseShirt.id, outerSuitcaseShirt.assetId!!, outerSuitcaseShirt.name),
                                        WornWearable(WearableType.SHIRT, innerSuitcaseShirt.id, innerSuitcaseShirt.assetId!!, innerSuitcaseShirt.name),
                                    ),
                                ),
                            )
                            val _ = session.wornWearables.awaitState(what = "unreconciled reversed shirt order while token is held") { worn ->
                                worn[WearableType.SHIRT]?.map { it.itemId } == listOf(outerSuitcaseShirt.id, innerSuitcaseShirt.id)
                            }
                        }
                    },
                )
                injectRepository(session, ais)
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to listOf(outerSuitcaseJacket, innerSuitcaseShirt, outerSuitcaseShirt),
                            wardrobeId to listOf(innerWardrobeJacket),
                            cofId to listOf(innerJacketLink, outerJacketLink, innerShirtLink, outerShirtLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.JACKET to listOf(
                            WornWearable(WearableType.JACKET, innerWardrobeJacket.id, innerWardrobeJacket.assetId!!, innerWardrobeJacket.name),
                            WornWearable(WearableType.JACKET, outerSuitcaseJacket.id, outerSuitcaseJacket.assetId!!, outerSuitcaseJacket.name),
                        ),
                        WearableType.SHIRT to listOf(
                            WornWearable(WearableType.SHIRT, innerSuitcaseShirt.id, innerSuitcaseShirt.assetId!!, innerSuitcaseShirt.name),
                            WornWearable(WearableType.SHIRT, outerSuitcaseShirt.id, outerSuitcaseShirt.assetId!!, outerSuitcaseShirt.name),
                        ),
                    ),
                    syncedFromServer = true,
                )

                val result = session.remediateCurrentOutfitForHypergridAsync("hg.osgrid.org:80")
                assertEquals(1, result.remediatedCount)
                assertEquals(0, result.failedCount)
                assertTrue("Expected concurrent AgentWearablesUpdate to be injected", injectedConcurrentUpdate)
                assertTrue("Expected pendingLayerOrderMutations to be empty after remediation", session.pendingLayerOrderMutations.isEmpty())

                // Immediately after remediation returns, releaseWearableLayerOrderMutation must have
                // reconciled the deferred SHIRT order back to COF @400 -> @401.
                assertEquals(
                    listOf(innerSuitcaseShirt.id, outerSuitcaseShirt.id),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
                val copiedJacketId = result.itemResults.single().copiedItemId!!
                assertEquals(
                    listOf(copiedJacketId, outerSuitcaseJacket.id),
                    session.wornWearables.value[WearableType.JACKET].orEmpty().map { it.itemId },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCurrentOutfitForHypergridAsync detaches first at 38-attachment cap without displacing stacked items`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val stackedSuitcaseAnklet = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Suitcase Anklet",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        // 36 additional suitcase attachments + stackedSuitcaseAnklet + wardrobeBoots = 38 total worn.
        val fillerSuitcaseAttachments = (1..36).map { index ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = suitcaseId,
                name = "Suitcase Attachment $index",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
                baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            )
        }
        fun linkTo(item: InventoryItem) = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = item.name,
            assetType = ViewerSession.AT_LINK,
            invType = item.invType,
            description = "",
            assetId = item.id,
        )

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                val ais = RecordingAis()
                injectRepository(session, ais)
                val allSuitcaseItems = listOf(stackedSuitcaseAnklet) + fillerSuitcaseAttachments
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to allSuitcaseItems,
                            wardrobeId to listOf(wardrobeBoots),
                            cofId to (allSuitcaseItems + wardrobeBoots).map(::linkTo),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                // Seed live SimObjects for all 38 attachments, with wardrobeBoots and stackedSuitcaseAnklet stacked on point 8.
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = wardrobeBoots.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(wardrobeBoots.id), attachmentPt = 8)
                session.scene.putForTest(
                    SimObject(
                        localId = 201L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = stackedSuitcaseAnklet.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(stackedSuitcaseAnklet.id), attachmentPt = 8)
                fillerSuitcaseAttachments.forEachIndexed { idx, item ->
                    val pt = (idx % 30) + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pt,
                            attachItemId = item.id,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(itemIds = setOf(item.id), attachmentPt = pt)
                }

                assertEquals(AttachmentOccupancySnapshot.MAX_ATTACHMENTS, session.attachmentOccupancySnapshot().totalWorn)

                val result = session.remediateCurrentOutfitForHypergridAsync("hg.osgrid.org:80")
                assertEquals(1, result.remediatedCount)
                assertEquals(0, result.failedCount)
                assertEquals(0, result.skippedRlvaCount)

                val copiedBootsId = result.itemResults.single().copiedItemId!!
                val expectedWirePt = 8 or Messages.ATTACHMENT_ADD_FLAG
                sim.attachmentEvents.awaitCondition(what = "cap-mode detach-before-attach packets") {
                    "detach:${wardrobeBoots.id}" in sim.events &&
                        "attach:$copiedBootsId:$expectedWirePt" in sim.events
                }
                val detachIdx = sim.events.indexOf("detach:${wardrobeBoots.id}")
                val attachIdx = sim.events.indexOf("attach:$copiedBootsId:$expectedWirePt")
                assertTrue("Expected detach before attach at cap, got ${sim.events}", detachIdx >= 0 && attachIdx > detachIdx)

                // Stacked attachment on the same point was never displaced.
                assertFalse(stackedSuitcaseAnklet.id in sim.detachedAttachments)
                // Occupancy excludes the recently detached live SimObject and includes both stacked anklet and copied boots.
                val postOccupancy = session.attachmentOccupancySnapshot()
                assertEquals(AttachmentOccupancySnapshot.MAX_ATTACHMENTS, postOccupancy.totalWorn)
                val point8Ids = postOccupancy.slotsByPointId[8]!!.items.map { it.itemId }.toSet()
                assertTrue(stackedSuitcaseAnklet.id in point8Ids)
                assertTrue(copiedBootsId in point8Ids)
                assertFalse(wardrobeBoots.id in point8Ids)

                val postAudit = HypergridSuitcaseAudit.auditCurrentOutfit(
                    inventory = session.inventory.value,
                    targetGridHost = "hg.osgrid.org:80",
                    gridPlatform = GridPlatform.OPENSIM,
                )
                assertFalse("Expected no warnings after cap-mode remediation, got ${postAudit.findings}", postAudit.hasWarnings)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCopiedAttachmentInPlace rolls back original attachment on cap-mode attach failure and surfaces typed error`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val unsupportedCopiedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Corrupted Copy",
            assetType = 7, // Notecard: cannot be attached
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val bootsLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = wardrobeBoots.name,
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.id,
        )
        val fillerAttachments = (1..37).map { index ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = suitcaseId,
                name = "Filler Attachment $index",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.randomUUID(),
            )
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to (fillerAttachments + unsupportedCopiedItem),
                            wardrobeId to listOf(wardrobeBoots),
                            cofId to listOf(bootsLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = wardrobeBoots.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(wardrobeBoots.id), attachmentPt = 8)
                fillerAttachments.forEachIndexed { idx, item ->
                    val pt = (idx % 30) + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pt,
                            attachItemId = item.id,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(itemIds = setOf(item.id), attachmentPt = pt)
                }
                assertEquals(AttachmentOccupancySnapshot.MAX_ATTACHMENTS, session.attachmentOccupancySnapshot().totalWorn)

                val finding = HypergridAuditFinding(
                    cofEntry = bootsLink,
                    resolvedItem = wardrobeBoots,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                )
                val itemResult = session.remediateCopiedAttachmentInPlace(
                    finding = finding,
                    originalPointId = 8,
                    originalPointName = "Right Foot",
                    copiedItem = unsupportedCopiedItem,
                )

                assertFalse(itemResult.succeeded)
                assertFalse(itemResult.skippedByRlva)
                assertEquals("\"Corrupted Copy\" cannot be attached.", itemResult.errorMessage)

                val expectedWirePt = 8 or Messages.ATTACHMENT_ADD_FLAG
                sim.attachmentEvents.awaitCondition(what = "cap-mode rollback re-attach packet") {
                    "detach:${wardrobeBoots.id}" in sim.events &&
                        "attach:${wardrobeBoots.id}:$expectedWirePt" in sim.events
                }
                val detachIdx = sim.events.indexOf("detach:${wardrobeBoots.id}")
                val rollbackAttachIdx = sim.events.indexOf("attach:${wardrobeBoots.id}:$expectedWirePt")
                assertTrue("Expected rollback re-attach after detach, got ${sim.events}", detachIdx >= 0 && rollbackAttachIdx > detachIdx)
                assertTrue(sim.rezzedAttachments.none { it.first == unsupportedCopiedItem.id })
                assertEquals(AttachmentOccupancySnapshot.MAX_ATTACHMENTS, session.attachmentOccupancySnapshot().totalWorn)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCopiedAttachmentInPlace stops without attaching when cap-mode detach is blocked by RLVa`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Locked Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val copiedBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Locked Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.assetId,
        )
        val bootsLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = wardrobeBoots.name,
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.id,
        )
        val fillerAttachments = (1..37).map { index ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = suitcaseId,
                name = "Filler Attachment $index",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.randomUUID(),
            )
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to (fillerAttachments + copiedBoots),
                            wardrobeId to listOf(wardrobeBoots),
                            cofId to listOf(bootsLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = wardrobeBoots.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(wardrobeBoots.id), attachmentPt = 8)
                fillerAttachments.forEachIndexed { idx, item ->
                    val pt = (idx % 30) + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pt,
                            attachItemId = item.id,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(itemIds = setOf(item.id), attachmentPt = pt)
                }

                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "HUD", "@detach:right foot=n")

                val finding = HypergridAuditFinding(
                    cofEntry = bootsLink,
                    resolvedItem = wardrobeBoots,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                )
                val itemResult = session.remediateCopiedAttachmentInPlace(
                    finding = finding,
                    originalPointId = 8,
                    originalPointName = "Right Foot",
                    copiedItem = copiedBoots,
                )

                assertFalse(itemResult.succeeded)
                assertTrue(itemResult.skippedByRlva)
                assertTrue("Expected RLVa error message, got ${itemResult.errorMessage}", !itemResult.errorMessage.isNullOrBlank())
                assertTrue(sim.rezzedAttachments.isEmpty())
                assertTrue(sim.detachedAttachments.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCopiedAttachmentInPlace propagates AttachmentLimitReached text from toUserMessage`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Overflow Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val copiedBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Overflow Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.assetId,
        )
        val bootsLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = wardrobeBoots.name,
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.id,
        )
        val fillerAttachments = (1..37).map { index ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = suitcaseId,
                name = "Filler Attachment $index",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.randomUUID(),
            )
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to (fillerAttachments + copiedBoots),
                            wardrobeId to listOf(wardrobeBoots),
                            cofId to listOf(bootsLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = wardrobeBoots.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(wardrobeBoots.id), attachmentPt = 8)
                fillerAttachments.forEachIndexed { idx, item ->
                    val pt = (idx % 30) + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pt,
                            attachItemId = item.id,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(itemIds = setOf(item.id), attachmentPt = pt)
                }
                // Add one temporary attachment (39 total worn), so even after detaching wardrobeBoots,
                // totalWorn remains 38 and attachInventoryItemResultInternal returns AttachmentLimitReached.
                session.scene.putForTest(
                    SimObject(
                        localId = 400L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1,
                        attachItemId = null,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                assertEquals(39, session.attachmentOccupancySnapshot().totalWorn)

                val finding = HypergridAuditFinding(
                    cofEntry = bootsLink,
                    resolvedItem = wardrobeBoots,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                )
                val itemResult = session.remediateCopiedAttachmentInPlace(
                    finding = finding,
                    originalPointId = 8,
                    originalPointName = "Right Foot",
                    copiedItem = copiedBoots,
                )

                assertFalse(itemResult.succeeded)
                assertFalse(itemResult.skippedByRlva)
                assertEquals(
                    "Attachment limit reached (38 / 38). Detach an item before adding \"Overflow Boots\".",
                    itemResult.errorMessage,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCopiedAttachmentInPlace rolls back attached copy when below-cap detach fails without COF sync`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Self-Locked Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val copiedBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Self-Locked Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.assetId,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val bootsLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = wardrobeBoots.name,
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.id,
        )

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                val ais = RecordingAis()
                injectRepository(session, ais)
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to listOf(copiedBoots),
                            wardrobeId to listOf(wardrobeBoots),
                            cofId to listOf(bootsLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )

                val selfLocalId = 100L
                val bootsObjId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = bootsObjId,
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = wardrobeBoots.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(wardrobeBoots.id), attachmentPt = 8)
                assertEquals(1, session.attachmentOccupancySnapshot().totalWorn)

                // Lock only the original attachment object so the below-cap detach fails while rollback detach of copiedBoots succeeds.
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(bootsObjId, wardrobeBoots.name, "@detach=n")

                val finding = HypergridAuditFinding(
                    cofEntry = bootsLink,
                    resolvedItem = wardrobeBoots,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                )
                val itemResult = session.remediateCopiedAttachmentInPlace(
                    finding = finding,
                    originalPointId = 8,
                    originalPointName = "Right Foot",
                    copiedItem = copiedBoots,
                )

                assertFalse(itemResult.succeeded)
                assertTrue(itemResult.skippedByRlva)
                assertTrue("Expected RLVa error message, got ${itemResult.errorMessage}", !itemResult.errorMessage.isNullOrBlank())

                val expectedWirePt = 8 or Messages.ATTACHMENT_ADD_FLAG
                sim.attachmentEvents.awaitCondition(what = "below-cap rollback detach packet") {
                    "attach:${copiedBoots.id}:$expectedWirePt" in sim.events &&
                        "detach:${copiedBoots.id}" in sim.events
                }
                val attachIdx = sim.events.indexOf("attach:${copiedBoots.id}:$expectedWirePt")
                val rollbackDetachIdx = sim.events.indexOf("detach:${copiedBoots.id}")
                assertTrue("Expected rollback detach after attach, got ${sim.events}", attachIdx >= 0 && rollbackDetachIdx > attachIdx)
                assertFalse(wardrobeBoots.id in sim.detachedAttachments)

                // Flush any queued COF mutations and verify no COF links were created or deleted.
                session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) { Unit }
                assertTrue("Expected no COF links created on rollback, got ${ais.createdLinks}", ais.createdLinks.isEmpty())
                assertTrue("Expected no COF links deleted on rollback, got ${ais.deletedItems}", ais.deletedItems.isEmpty())

                val occupancy = session.attachmentOccupancySnapshot()
                assertEquals(1, occupancy.totalWorn)
                val wornIds = occupancy.slotsByPointId[8]?.items.orEmpty().map { it.itemId }.toSet()
                assertTrue(wardrobeBoots.id in wornIds)
                assertFalse(copiedBoots.id in wornIds)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCopiedAttachmentInPlace performs a single COF sync per remediated attachment`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Single Sync Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val copiedBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Single Sync Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.assetId,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val bootsLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = wardrobeBoots.name,
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.id,
        )

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                val ais = RecordingAis()
                injectRepository(session, ais)
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to listOf(copiedBoots),
                            wardrobeId to listOf(wardrobeBoots),
                            cofId to listOf(bootsLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = wardrobeBoots.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(wardrobeBoots.id), attachmentPt = 8)

                val finding = HypergridAuditFinding(
                    cofEntry = bootsLink,
                    resolvedItem = wardrobeBoots,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                )
                val itemResult = session.remediateCopiedAttachmentInPlace(
                    finding = finding,
                    originalPointId = 8,
                    originalPointName = "Right Foot",
                    copiedItem = copiedBoots,
                )

                assertTrue(itemResult.succeeded)
                // Flush the COF mutation queue to ensure no duplicate background sync was enqueued by attach.
                session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) { Unit }
                val linksForCopied = ais.createdLinks.filter { (_, targetId, _) -> targetId == copiedBoots.id.toString() }
                assertEquals(
                    "Expected exactly one COF link created for remediated attachment, got ${ais.createdLinks}",
                    1,
                    linksForCopied.size,
                )
                assertEquals(listOf(bootsLink.id.toString()), ais.deletedItems)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `remediateCopiedAttachmentInPlace cap-mode rollback does not enqueue extra COF sync`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val wardrobeBoots = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Cap Rollback Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val unsupportedCopiedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Corrupted Copy",
            assetType = 7, // Notecard: cannot be attached
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val bootsLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = wardrobeBoots.name,
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = wardrobeBoots.id,
        )
        val fillerAttachments = (1..37).map { index ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = suitcaseId,
                name = "Filler Attachment $index",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.randomUUID(),
            )
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        FakeSim().use { sim ->
            val session = connectOpenSimSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                suitcaseId = suitcaseId,
                wardrobeId = wardrobeId,
            )
            try {
                val ais = RecordingAis()
                injectRepository(session, ais)
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = mapOf(
                            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                            wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
                        ),
                        items = mapOf(
                            suitcaseId to (fillerAttachments + unsupportedCopiedItem),
                            wardrobeId to listOf(wardrobeBoots),
                            cofId to listOf(bootsLink),
                        ),
                        loaded = setOf(cofId, suitcaseId, wardrobeId),
                    ),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 8,
                        attachItemId = wardrobeBoots.id,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(itemIds = setOf(wardrobeBoots.id), attachmentPt = 8)
                fillerAttachments.forEachIndexed { idx, item ->
                    val pt = (idx % 30) + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pt,
                            attachItemId = item.id,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(itemIds = setOf(item.id), attachmentPt = pt)
                }
                assertEquals(AttachmentOccupancySnapshot.MAX_ATTACHMENTS, session.attachmentOccupancySnapshot().totalWorn)

                val finding = HypergridAuditFinding(
                    cofEntry = bootsLink,
                    resolvedItem = wardrobeBoots,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                )
                val itemResult = session.remediateCopiedAttachmentInPlace(
                    finding = finding,
                    originalPointId = 8,
                    originalPointName = "Right Foot",
                    copiedItem = unsupportedCopiedItem,
                )

                assertFalse(itemResult.succeeded)
                val expectedWirePt = 8 or Messages.ATTACHMENT_ADD_FLAG
                sim.attachmentEvents.awaitCondition(what = "cap-mode rollback re-attach packet") {
                    "detach:${wardrobeBoots.id}" in sim.events &&
                        "attach:${wardrobeBoots.id}:$expectedWirePt" in sim.events
                }

                // Flush the COF mutation queue and verify cap-mode rollback did not create or delete any COF links.
                session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) { Unit }
                assertTrue("Expected no COF links created during cap-mode rollback, got ${ais.createdLinks}", ais.createdLinks.isEmpty())
                assertTrue("Expected no COF links deleted during cap-mode rollback, got ${ais.deletedItems}", ais.deletedItems.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
