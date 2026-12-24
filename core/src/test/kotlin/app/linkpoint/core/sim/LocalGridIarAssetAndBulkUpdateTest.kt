package app.linkpoint.core.sim

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID

class LocalGridIarAssetAndBulkUpdateTest {
    @Test
    fun `bulkUpdateInventory and bulkUpdateInventoryChunks round-trip without truncating datagrams`() {
        val agentId = UUID.randomUUID()
        val transactionId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val folders = (1..12).map { index ->
            InventoryFolder(
                id = UUID.randomUUID(),
                parentId = rootId,
                name = "Imported Folder $index",
                typeDefault = -1,
                version = 2,
            )
        }
        val items = (1..20).map { index ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folders[index % folders.size].id,
                name = "Imported Item $index",
                assetType = 7,
                invType = 7,
                description = "Detailed item description #$index for UDP chunking validation",
                assetId = UUID.randomUUID(),
                flags = 0x10,
                creatorId = UUID.randomUUID(),
                ownerId = agentId,
                groupId = UUID.randomUUID(),
                groupOwned = index % 2 == 0,
                baseMask = InventoryPermissions.PERM_CMT or InventoryPermissions.PERM_EXPORT,
                ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
                groupMask = InventoryPermissions.PERM_COPY,
                everyoneMask = InventoryPermissions.PERM_TRANSFER,
                nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
                saleType = 2,
                salePrice = 150,
                creationDate = 1_700_000_000 + index,
            )
        }

        val maxDatagramBytes = 1_200
        val chunks = Messages.bulkUpdateInventoryChunks(
            agentId = agentId,
            transactionId = transactionId,
            folders = folders,
            items = items,
            maxDatagramBytes = maxDatagramBytes,
        )
        assertTrue("Expected multiple UDP chunks for 12 folders + 20 items, got ${chunks.size}", chunks.size > 1)

        val decodedFolders = ArrayList<InventoryFolder>()
        val decodedItems = ArrayList<InventoryItem>()
        for ((seq, chunk) in chunks.withIndex()) {
            assertEquals(Msg.BulkUpdateInventory, chunk.id)
            assertTrue(chunk.reliable)
            val wire = PacketCodec.encode(seq + 1, PacketFlags.RELIABLE, chunk.id, chunk.body)
            assertTrue("Encoded datagram ${wire.size} exceeded $maxDatagramBytes", wire.size <= maxDatagramBytes)
            assertTrue("Encoded datagram ${wire.size} exceeded MAX_UDP_DATAGRAM_BYTES", wire.size <= LocalGridServer.MAX_UDP_DATAGRAM_BYTES)
            val decoded = Messages.parse(chunk.id, chunk.body) as Incoming.BulkUpdateInventory
            assertEquals(agentId, decoded.agentId)
            assertEquals(transactionId, decoded.transactionId)
            decodedFolders += decoded.folders
            decodedItems += decoded.items
        }

        assertEquals(folders.map { it.id }, decodedFolders.map { it.id })
        assertEquals(folders.map { it.name }, decodedFolders.map { it.name })
        assertEquals(items.map { it.id }, decodedItems.map { it.id })
        for (i in items.indices) {
            val expected = items[i]
            val actual = decodedItems[i]
            assertEquals(expected.parentId, actual.parentId)
            assertEquals(expected.name, actual.name)
            assertEquals(expected.description, actual.description)
            assertEquals(expected.assetId, actual.assetId)
            assertEquals(expected.creatorId, actual.creatorId)
            assertEquals(expected.ownerId, actual.ownerId)
            assertEquals(expected.groupId, actual.groupId)
            assertEquals(expected.groupOwned, actual.groupOwned)
            assertEquals(expected.baseMask, actual.baseMask)
            assertEquals(expected.ownerMask, actual.ownerMask)
            assertEquals(expected.groupMask, actual.groupMask)
            assertEquals(expected.everyoneMask, actual.everyoneMask)
            assertEquals(expected.nextOwnerMask, actual.nextOwnerMask)
            assertEquals(expected.saleType, actual.saleType)
            assertEquals(expected.salePrice, actual.salePrice)
            assertEquals(expected.creationDate, actual.creationDate)
        }
    }

    @Test
    fun `LocalGridServer serves imported IAR assets over HTTP capabilities with Range support and permissions`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-iar-http").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "iar-http-test"))
            val agentId = UUID.fromString(login.agentId)
            val rootFolderId = UUID.fromString(requireNotNull(login.inventoryRootId))

            val seedResponse = http.post(
                login.seedCapability,
                Llsd.toXml(
                    listOf(
                        "ViewerAsset",
                        "GetTexture",
                        "GetMesh",
                        "GetMesh2",
                        "FetchInventoryDescendents2",
                        "FetchInventory2",
                    ),
                ).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
            )
            assertEquals(200, seedResponse.status)
            val caps = Llsd.parseXml(seedResponse.body).asLlsdMap()!!
            val viewerAssetUrl = caps["ViewerAsset"] as String
            val getTextureUrl = caps["GetTexture"] as String
            val getMeshUrl = caps["GetMesh"] as String
            val getMesh2Url = caps["GetMesh2"] as String
            val fetchDescUrl = caps["FetchInventoryDescendents2"] as String
            val fetchItemsUrl = caps["FetchInventory2"] as String
            assertTrue(viewerAssetUrl.startsWith("http://127.0.0.1:${server.endpoint.httpPort}/asset/"))
            assertTrue(getTextureUrl.startsWith("http://127.0.0.1:${server.endpoint.httpPort}/asset/"))
            assertTrue(getMeshUrl.startsWith("http://127.0.0.1:${server.endpoint.httpPort}/asset/"))
            assertTrue(getMesh2Url.startsWith("http://127.0.0.1:${server.endpoint.httpPort}/asset/"))

            val folderId = UUID.randomUUID()
            val textureAssetId = UUID.randomUUID()
            val meshAssetId = UUID.randomUUID()
            val notecardAssetId = UUID.randomUUID()
            val scriptAssetId = UUID.randomUUID()
            val wearableAssetId = UUID.randomUUID()
            val creatorId = UUID.randomUUID()

            val textureBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20, 0x0D, 0x0A, 0x87.toByte(), 0x0A)
            val meshBytes = ByteArray(64) { (it * 3 + 7).toByte() }
            val notecardBytes = "Linden text version 2\nHello from IAR notecard\n".toByteArray(Charsets.UTF_8)
            val scriptBytes = "default { state_entry() { llSay(0, \"Hi\"); } }".toByteArray(Charsets.UTF_8)
            val wearableBytes = "LLWearable version 22\nShirt\n".toByteArray(Charsets.UTF_8)

            val customBaseMask = InventoryPermissions.PERM_CMT or InventoryPermissions.PERM_EXPORT
            val customOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY
            val customGroupMask = InventoryPermissions.PERM_COPY
            val customEveryoneMask = InventoryPermissions.PERM_MOVE
            val customNextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER

            val textureItemId = UUID.randomUUID()
            val meshItemId = UUID.randomUUID()
            val notecardItemId = UUID.randomUUID()
            val scriptItemId = UUID.randomUUID()
            val wearableItemId = UUID.randomUUID()

            val iarOut = ByteArrayOutputStream()
            val _ = LocalGridIarCodec.writeIar(
                folders = listOf(
                    IarArchiveFolder(id = folderId, parentId = null, name = "Creator Pack", path = "inventory/Creator Pack"),
                ),
                items = listOf(
                    IarArchiveItem(
                        id = textureItemId,
                        parentFolderId = folderId,
                        name = "Pack Texture",
                        assetType = 0,
                        invType = 0,
                        assetId = textureAssetId,
                        creatorId = creatorId,
                        baseMask = customBaseMask,
                        ownerMask = customOwnerMask,
                        groupMask = customGroupMask,
                        everyoneMask = customEveryoneMask,
                        nextOwnerMask = customNextOwnerMask,
                    ),
                    IarArchiveItem(
                        id = meshItemId,
                        parentFolderId = folderId,
                        name = "Pack Mesh",
                        assetType = 49,
                        invType = 49,
                        assetId = meshAssetId,
                    ),
                    IarArchiveItem(
                        id = notecardItemId,
                        parentFolderId = folderId,
                        name = "Pack Note",
                        assetType = 7,
                        invType = 7,
                        assetId = notecardAssetId,
                    ),
                    IarArchiveItem(
                        id = scriptItemId,
                        parentFolderId = folderId,
                        name = "Pack Script",
                        assetType = 10,
                        invType = 10,
                        assetId = scriptAssetId,
                    ),
                    IarArchiveItem(
                        id = wearableItemId,
                        parentFolderId = folderId,
                        name = "Pack Shirt",
                        assetType = 5,
                        invType = 18,
                        assetId = wearableAssetId,
                    ),
                ),
                assets = listOf(
                    IarArchiveAsset(textureAssetId, 0, "assets/${textureAssetId}_texture.jp2", textureBytes),
                    IarArchiveAsset(meshAssetId, 49, "assets/${meshAssetId}_mesh.llmesh", meshBytes),
                    IarArchiveAsset(notecardAssetId, 7, "assets/${notecardAssetId}_notecard.txt", notecardBytes),
                    IarArchiveAsset(scriptAssetId, 10, "assets/${scriptAssetId}_script.lsl", scriptBytes),
                    IarArchiveAsset(wearableAssetId, 5, "assets/${wearableAssetId}_clothing.txt", wearableBytes),
                ),
                output = iarOut,
            )

            val summary = server.importIar(ByteArrayInputStream(iarOut.toByteArray()))
            assertEquals(1, summary.importedFolderCount)
            assertEquals(5, summary.importedItemCount)
            assertEquals(5, summary.importedAssetCount)

            // 1. Full 200 GET across GetTexture, GetMesh, GetMesh2, and ViewerAsset.
            val texResp = http.get("$getTextureUrl?texture_id=$textureAssetId")
            assertEquals(200, texResp.status)
            assertEquals("bytes", texResp.header("Accept-Ranges"))
            assertArrayEquals(textureBytes, texResp.body)

            val meshResp = http.get("$getMeshUrl?mesh_id=$meshAssetId")
            assertEquals(200, meshResp.status)
            assertEquals("bytes", meshResp.header("Accept-Ranges"))
            assertArrayEquals(meshBytes, meshResp.body)

            val mesh2Resp = http.get("$getMesh2Url?mesh_id=$meshAssetId")
            assertEquals(200, mesh2Resp.status)
            assertArrayEquals(meshBytes, mesh2Resp.body)

            val noteResp = http.get("$viewerAssetUrl?notecard_id=$notecardAssetId")
            assertEquals(200, noteResp.status)
            assertArrayEquals(notecardBytes, noteResp.body)

            val scriptResp = http.get("$viewerAssetUrl?lsltext_id=$scriptAssetId")
            assertEquals(200, scriptResp.status)
            assertArrayEquals(scriptBytes, scriptResp.body)

            val wearableResp = http.get("$viewerAssetUrl?clothing_id=$wearableAssetId")
            assertEquals(200, wearableResp.status)
            assertArrayEquals(wearableBytes, wearableResp.body)

            // 2. HTTP 206 Range requests (exact slice, clamped end beyond EOF, open-ended, suffix).
            val sliceResp = http.get("$getMesh2Url?mesh_id=$meshAssetId", mapOf("Range" to "bytes=10-25"))
            assertEquals(206, sliceResp.status)
            assertEquals("bytes", sliceResp.header("Accept-Ranges"))
            assertEquals("bytes 10-25/${meshBytes.size}", sliceResp.header("Content-Range"))
            assertArrayEquals(meshBytes.copyOfRange(10, 26), sliceResp.body)

            val clampedResp = http.get("$getMesh2Url?mesh_id=$meshAssetId", mapOf("Range" to "bytes=0-4095"))
            assertEquals(206, clampedResp.status)
            assertEquals("bytes 0-${meshBytes.size - 1}/${meshBytes.size}", clampedResp.header("Content-Range"))
            assertArrayEquals(meshBytes, clampedResp.body)

            val openEndedResp = http.get("$getTextureUrl?texture_id=$textureAssetId", mapOf("Range" to "bytes=4-"))
            assertEquals(206, openEndedResp.status)
            assertEquals("bytes 4-${textureBytes.size - 1}/${textureBytes.size}", openEndedResp.header("Content-Range"))
            assertArrayEquals(textureBytes.copyOfRange(4, textureBytes.size), openEndedResp.body)

            val suffixResp = http.get("$getTextureUrl?texture_id=$textureAssetId", mapOf("Range" to "bytes=-4"))
            assertEquals(206, suffixResp.status)
            assertEquals("bytes ${textureBytes.size - 4}-${textureBytes.size - 1}/${textureBytes.size}", suffixResp.header("Content-Range"))
            assertArrayEquals(textureBytes.copyOfRange(textureBytes.size - 4, textureBytes.size), suffixResp.body)

            // 3. Error statuses: 403 invalid token, 404 missing asset, 416 out-of-bounds range.
            val forbiddenResp = http.get("http://127.0.0.1:${server.endpoint.httpPort}/asset/invalidtoken?texture_id=$textureAssetId")
            assertEquals(403, forbiddenResp.status)

            val notFoundResp = http.get("$viewerAssetUrl?asset_id=${UUID.randomUUID()}")
            assertEquals(404, notFoundResp.status)

            val badRangeResp = http.get("$getMesh2Url?mesh_id=$meshAssetId", mapOf("Range" to "bytes=500-600"))
            assertEquals(416, badRangeResp.status)
            assertEquals("bytes */${meshBytes.size}", badRangeResp.header("Content-Range"))

            val invertedRangeResp = http.get("$getMesh2Url?mesh_id=$meshAssetId", mapOf("Range" to "bytes=20-10"))
            assertEquals(416, invertedRangeResp.status)

            // 4. FetchInventoryDescendents2 and FetchInventory2 include exact permissions map + bumped versions.
            val descResp = http.post(
                fetchDescUrl,
                Llsd.toXml(
                    mapOf(
                        "folders" to listOf(
                            mapOf("folder_id" to rootFolderId, "owner_id" to agentId),
                            mapOf("folder_id" to folderId, "owner_id" to agentId),
                        ),
                    ),
                ).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
            )
            assertEquals(200, descResp.status)
            val descFolders = Llsd.parseXml(descResp.body).asLlsdMap()!!["folders"].asLlsdList()!!
            val rootDesc = descFolders.first { it.asLlsdMap()!!["folder_id"] == rootFolderId }.asLlsdMap()!!
            assertTrue("Expected inventory root version > 1", (rootDesc["version"] as Number).toInt() > 1)
            val importRootCategory = rootDesc["categories"].asLlsdList()!!
                .mapNotNull { it.asLlsdMap() }
                .first { it["name"] == "Imported IAR" }
            assertTrue("Expected Imported IAR version > 1", (importRootCategory["version"] as Number).toInt() > 1)

            val packDesc = descFolders.first { it.asLlsdMap()!!["folder_id"] == folderId }.asLlsdMap()!!
            assertTrue("Expected updated parent folder version > 1", (packDesc["version"] as Number).toInt() > 1)
            val packItemMap = packDesc["items"].asLlsdList()!!
                .mapNotNull { it.asLlsdMap() }
                .first { it["item_id"] == textureItemId }
            val descPerms = packItemMap["permissions"].asLlsdMap()
            assertNotNull("FetchInventoryDescendents2 must include permissions map", descPerms)
            assertEquals(creatorId, descPerms!!["creator_id"])
            assertEquals(agentId, descPerms["owner_id"])
            assertEquals(customBaseMask, (descPerms["base_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customOwnerMask, (descPerms["owner_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customGroupMask, (descPerms["group_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customEveryoneMask, (descPerms["everyone_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customNextOwnerMask, (descPerms["next_owner_mask"] as Number).toLong() and 0xFFFFFFFFL)

            val itemsResp = http.post(
                fetchItemsUrl,
                Llsd.toXml(
                    mapOf(
                        "items" to listOf(mapOf("item_id" to textureItemId, "owner_id" to agentId)),
                    ),
                ).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
            )
            assertEquals(200, itemsResp.status)
            val fetchedItem = Llsd.parseXml(itemsResp.body).asLlsdMap()!!["items"].asLlsdList()!!.single().asLlsdMap()!!
            val itemPerms = fetchedItem["permissions"].asLlsdMap()
            assertNotNull("FetchInventory2 must include permissions map", itemPerms)
            assertEquals(creatorId, itemPerms!!["creator_id"])
            assertEquals(agentId, itemPerms["owner_id"])
            assertEquals(customBaseMask, (itemPerms["base_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customOwnerMask, (itemPerms["owner_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customGroupMask, (itemPerms["group_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customEveryoneMask, (itemPerms["everyone_mask"] as Number).toLong() and 0xFFFFFFFFL)
            assertEquals(customNextOwnerMask, (itemPerms["next_owner_mask"] as Number).toLong() and 0xFFFFFFFFL)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun `connected ViewerSession receives imported IAR folders and items via BulkUpdateInventory without relogging`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-iar-live-push").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val session = createTestViewerSession(http, scope)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "iar-live-push"))
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val parentFolderId = UUID.randomUUID()
            val childFolderId = UUID.randomUUID()
            val notecardAssetId = UUID.randomUUID()
            val notecardItemId = UUID.randomUUID()
            val extraItems = (1..12).map { idx ->
                val assetId = UUID.randomUUID()
                IarArchiveItem(
                    id = UUID.randomUUID(),
                    parentFolderId = childFolderId,
                    name = "Chunked Asset Item $idx",
                    description = "Item $idx delivered via chunked BulkUpdateInventory",
                    assetType = 7,
                    invType = 7,
                    assetId = assetId,
                    baseMask = InventoryPermissions.PERM_CMT,
                    ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
                    groupMask = 0L,
                    everyoneMask = 0L,
                    nextOwnerMask = InventoryPermissions.PERM_TRANSFER,
                )
            }
            val iarOut = ByteArrayOutputStream()
            val _ = LocalGridIarCodec.writeIar(
                folders = listOf(
                    IarArchiveFolder(id = parentFolderId, parentId = null, name = "Live Wardrobe", path = "inventory/Live Wardrobe"),
                    IarArchiveFolder(id = childFolderId, parentId = parentFolderId, name = "Live Notes", path = "inventory/Live Wardrobe/Live Notes"),
                ),
                items = listOf(
                    IarArchiveItem(
                        id = notecardItemId,
                        parentFolderId = childFolderId,
                        name = "Live Welcome Note",
                        description = "Pushed live over UDP",
                        assetType = 7,
                        invType = 7,
                        assetId = notecardAssetId,
                        baseMask = InventoryPermissions.PERM_CMT,
                        ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
                        groupMask = InventoryPermissions.PERM_COPY,
                        everyoneMask = 0L,
                        nextOwnerMask = InventoryPermissions.PERM_TRANSFER,
                    ),
                ) + extraItems,
                assets = listOf(
                    IarArchiveAsset(
                        assetId = notecardAssetId,
                        assetType = 7,
                        path = "assets/${notecardAssetId}_notecard.txt",
                        data = "Live pushed content".toByteArray(Charsets.UTF_8),
                    ),
                ),
                output = iarOut,
            )

            val _ = server.importIar(ByteArrayInputStream(iarOut.toByteArray()))

            val expectedItemCount = 1 + extraItems.size
            val updatedInventory = withTimeout(5_000L) {
                session.inventory.first { inv ->
                    inv.folders.containsKey(parentFolderId) &&
                        inv.folders.containsKey(childFolderId) &&
                        (inv.items[childFolderId]?.size ?: 0) >= expectedItemCount
                }
            }

            assertTrue(updatedInventory.folders.values.any { it.name == "Imported IAR" })
            assertEquals("Live Wardrobe", updatedInventory.folders[parentFolderId]?.name)
            assertEquals(parentFolderId, updatedInventory.folders[childFolderId]?.parentId)

            val deliveredNote = updatedInventory.items[childFolderId]?.firstOrNull { it.id == notecardItemId }
            assertNotNull("Expected live notecard item in ViewerSession inventory", deliveredNote)
            assertEquals(notecardAssetId, deliveredNote!!.assetId)
            assertEquals(InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER, deliveredNote.ownerMask)
            assertEquals(InventoryPermissions.PERM_COPY, deliveredNote.groupMask)
            assertEquals(InventoryPermissions.PERM_TRANSFER, deliveredNote.nextOwnerMask)
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun `LocalGridServer enforces maxImportedAssetBytes via LRU eviction, promotes on reads, trims by tier, and clears on close`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-iar-lru").toFile()
        val budgetBytes = 400L
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            config = LocalGridServerConfig(maxImportedAssetBytes = budgetBytes),
        ).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "iar-lru-test"))
            val seedResponse = http.post(
                login.seedCapability,
                Llsd.toXml(listOf("ViewerAsset")).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
            )
            assertEquals(200, seedResponse.status)
            val viewerAssetUrl = Llsd.parseXml(seedResponse.body).asLlsdMap()!!["ViewerAsset"] as String

            fun makeParsed(vararg entries: Pair<UUID, ByteArray>): IarInspectResult {
                val rootId = UUID.randomUUID()
                val folderId = UUID.randomUUID()
                val assets = LinkedHashMap<UUID, IarArchiveAsset>()
                val items = entries.mapIndexed { idx, (assetId, bytes) ->
                    assets[assetId] = IarArchiveAsset(
                        assetId = assetId,
                        assetType = 7,
                        path = "assets/${assetId}_notecard.txt",
                        data = bytes,
                    )
                    IarArchiveItem(
                        id = UUID.randomUUID(),
                        parentFolderId = folderId,
                        name = "Asset $idx",
                        assetType = 7,
                        invType = 7,
                        assetId = assetId,
                    )
                }
                return IarInspectResult(
                    majorVersion = 0,
                    minorVersion = 3,
                    creatorName = "Ada",
                    createdAtEpochSec = 1_700_000_000L,
                    rootFolderId = rootId,
                    folders = listOf(IarArchiveFolder(folderId, rootId, "LRU Pack", "inventory/LRU Pack")),
                    items = items,
                    assets = assets,
                    assetEntryCount = assets.size,
                )
            }

            val assetA = UUID.randomUUID()
            val assetB = UUID.randomUUID()
            val assetC = UUID.randomUUID()
            val assetD = UUID.randomUUID()
            val assetE = UUID.randomUUID()
            val bytesA = ByteArray(100) { 0x11 }
            val bytesB = ByteArray(100) { 0x22 }
            val bytesC = ByteArray(100) { 0x33 }
            val bytesD = ByteArray(100) { 0x44 }
            val bytesE = ByteArray(100) { 0x55 }

            // Fill budget exactly: A, B, C, D -> 400 / 400 bytes.
            val _ = server.importParsedIar(
                makeParsed(assetA to bytesA, assetB to bytesB, assetC to bytesC, assetD to bytesD),
            )
            assertEquals(400L, server.importedAssetBytesTotal)
            assertEquals(4, server.importedAssetCount)

            // Promote A via HTTP GET and B via importedAssetBytes lookup -> LRU order is now C, D, A, B.
            val httpA = http.get("$viewerAssetUrl?asset_id=$assetA")
            assertEquals(200, httpA.status)
            assertArrayEquals(bytesA, httpA.body)
            assertArrayEquals(bytesB, server.importedAssetBytes(assetB))

            // Importing E (100 bytes) must evict C (least recently used), keeping D, A, B, E.
            val _ = server.importParsedIar(makeParsed(assetE to bytesE))
            assertEquals(400L, server.importedAssetBytesTotal)
            assertNull("Expected oldest unaccessed asset C to be evicted", server.importedAssetBytes(assetC))
            assertEquals(404, http.get("$viewerAssetUrl?asset_id=$assetC").status)
            assertNotNull(server.importedAssetBytes(assetD))
            assertNotNull(server.importedAssetBytes(assetA))
            assertNotNull(server.importedAssetBytes(assetB))
            assertNotNull(server.importedAssetBytes(assetE))
            // Current LRU order after lookups above: D, A, B, E.

            // Oversized single asset (> budgetBytes) is not retained and leaves existing cache intact.
            val oversizedId = UUID.randomUUID()
            val _ = server.importParsedIar(makeParsed(oversizedId to ByteArray(500) { 0x77 }))
            assertNull(server.importedAssetBytes(oversizedId))
            assertTrue(server.importedAssetBytesTotal <= budgetBytes)

            // MODERATE trim evicts to 50% of budget (200 bytes): drops D and A, keeps B and E.
            server.trimMemory(MemoryTrimTier.MODERATE)
            assertEquals(200L, server.importedAssetBytesTotal)
            assertNull(server.importedAssetBytes(assetD))
            assertNull(server.importedAssetBytes(assetA))
            assertNotNull(server.importedAssetBytes(assetB))
            assertNotNull(server.importedAssetBytes(assetE))

            // NORMAL trim evicts to 25% of budget (100 bytes): drops B, keeps E.
            server.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(100L, server.importedAssetBytesTotal)
            assertNull(server.importedAssetBytes(assetB))
            assertNotNull(server.importedAssetBytes(assetE))

            // AGGRESSIVE trim clears all retained imported assets.
            server.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0L, server.importedAssetBytesTotal)
            assertEquals(0, server.importedAssetCount)
            assertNull(server.importedAssetBytes(assetE))

            // Re-import an asset and verify close() clears all retained payloads.
            val _ = server.importParsedIar(makeParsed(assetA to bytesA))
            assertEquals(100L, server.importedAssetBytesTotal)
            server.close()
            assertEquals(0L, server.importedAssetBytesTotal)
            assertEquals(0, server.importedAssetCount)
            assertNull(server.importedAssetBytes(assetA))
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }
}
