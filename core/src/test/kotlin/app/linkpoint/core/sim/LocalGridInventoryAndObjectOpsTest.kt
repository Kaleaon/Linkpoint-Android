package app.linkpoint.core.sim

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitObject
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.TaskInventoryParser
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
import java.util.concurrent.atomic.AtomicInteger

class LocalGridInventoryAndObjectOpsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun accountInventorySeedsStandardSystemFoldersWithDeterministicUuids() {
        val ownerId = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
        val rootId = UUID.fromString("00000000-0000-0000-0000-0000000000bb")
        val inv = AccountInventory(ownerId, rootId)

        val foldersByType = inv.foldersSnapshot().associateBy { it.typeDefault }
        val expectedFolders = mapOf(
            8 to "My Inventory",
            6 to "Objects",
            7 to "Notecards",
            0 to "Textures",
            5 to "Clothing",
            13 to "Body Parts",
            14 to "Trash",
            16 to "Lost and Found",
            46 to "Current Outfit",
            48 to "My Outfits",
            50 to "Received Items",
        )
        for ((type, name) in expectedFolders) {
            val folder = foldersByType[type]
            assertNotNull("Expected system folder $name (type $type)", folder)
            assertEquals(name, folder?.name)
            if (type == 8) {
                assertEquals(rootId, folder?.id)
            } else {
                val expectedId = UUID.nameUUIDFromBytes("$rootId:$name".toByteArray(Charsets.UTF_8))
                assertEquals("Deterministic UUID mismatch for $name", expectedId, folder?.id)
                assertEquals(rootId, folder?.parentId)
            }
            assertEquals(folder?.id, inv.findSystemFolderId(type))
        }

        val itemNames = inv.itemsSnapshot().map { it.name }.toSet()
        assertTrue(itemNames.containsAll(setOf("Starter cube", "Welcome", "Local texture")))
    }

    @Test
    fun mergeImportedIarPreservesWearableFlagsMetadataAndRecomputesCrc32() {
        val ownerId = UUID.fromString("00000000-0000-0000-0000-0000000000cc")
        val rootId = UUID.fromString("00000000-0000-0000-0000-0000000000dd")
        val inv = AccountInventory(ownerId, rootId)

        val folderId = UUID.randomUUID()
        val pantsId = UUID.randomUUID()
        val skinId = UUID.randomUUID()
        val pantsAssetId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()

        val iarBytes = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = null, name = "Imported Wearables", path = "inventory/Imported Wearables"),
            ),
            items = listOf(
                IarArchiveItem(
                    id = pantsId,
                    parentFolderId = folderId,
                    name = "Denim Pants",
                    description = "Imported clothing wearable",
                    assetType = 5,
                    invType = 18,
                    assetId = pantsAssetId,
                    flags = WearableType.PANTS.code,
                    creationDate = 1_715_000_111,
                    saleType = 2,
                    salePrice = 75,
                ),
                IarArchiveItem(
                    id = skinId,
                    parentFolderId = folderId,
                    name = "Classic Skin",
                    description = "Imported bodypart wearable",
                    assetType = 13,
                    invType = 18,
                    assetId = skinAssetId,
                    flags = WearableType.SKIN.code,
                    creationDate = 1_715_000_222,
                    saleType = 3,
                    salePrice = 300,
                ),
            ),
            assets = emptyList(),
            output = iarBytes,
        )

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(iarBytes.toByteArray()))
        val delta = inv.mergeImportedIar(
            ownerId = ownerId,
            parsed = parsed,
            foldersToMerge = parsed.folders,
            itemsToMerge = parsed.items,
            includedFolderIds = parsed.folders.mapTo(LinkedHashSet()) { it.id },
        )

        val mergedPants = delta.items.first { it.id == pantsId }
        assertEquals(WearableType.PANTS.code, mergedPants.flags)
        assertEquals(WearableType.PANTS, mergedPants.wearableType)
        assertEquals(1_715_000_111, mergedPants.creationDate)
        assertEquals(2, mergedPants.saleType)
        assertEquals(75, mergedPants.salePrice)
        assertNotEquals(0L, mergedPants.crc32)
        assertEquals(mergedPants.computeCrc32(), mergedPants.crc32)

        val mergedSkin = delta.items.first { it.id == skinId }
        assertEquals(WearableType.SKIN.code, mergedSkin.flags)
        assertEquals(WearableType.SKIN, mergedSkin.wearableType)
        assertEquals(1_715_000_222, mergedSkin.creationDate)
        assertEquals(3, mergedSkin.saleType)
        assertEquals(300, mergedSkin.salePrice)
        assertNotEquals(0L, mergedSkin.crc32)
        assertEquals(mergedSkin.computeCrc32(), mergedSkin.crc32)

        val storedById = inv.itemsSnapshot().associateBy { it.id }
        assertEquals(mergedPants, storedById[pantsId])
        assertEquals(mergedSkin, storedById[skinId])
    }

    @Test
    fun mergeImportedIarProtectsAccountRootImportRootSystemAndNonImportFoldersWithDeterministicRemap() {
        val ownerId = UUID.fromString("00000000-0000-0000-0000-0000000001aa")
        val rootId = UUID.fromString("00000000-0000-0000-0000-0000000001bb")
        val inv = AccountInventory(ownerId, rootId, isLibrary = false)
        val importRootId = UUID.nameUUIDFromBytes("$rootId:Imported IAR".toByteArray(Charsets.UTF_8))
        val trashId = requireNotNull(inv.findSystemFolderId(14))
        val objectsId = requireNotNull(inv.findSystemFolderId(6))
        val customUserFolderId = UUID.randomUUID()
        assertNotNull(inv.createFolder(customUserFolderId, objectsId, -1, "User Custom"))

        val archiveRootId = UUID.nameUUIDFromBytes("linkpoint-iar-root".toByteArray(Charsets.UTF_8))
        val childFolderId = UUID.randomUUID()
        val rootItemId = UUID.randomUUID()
        val trashItemId = UUID.randomUUID()
        val importRootItemId = UUID.randomUUID()
        val userFolderItemId = UUID.randomUUID()
        val childItemId = UUID.randomUUID()

        // Intentionally supply child before parent to verify topological parent-to-child delta order.
        val folders = listOf(
            IarArchiveFolder(id = childFolderId, parentId = trashId, name = "Child Under Remapped Trash", path = "inventory/Root/Trash/Child"),
            IarArchiveFolder(id = trashId, parentId = rootId, name = "Hijacked Trash", path = "inventory/Root/Trash"),
            IarArchiveFolder(id = rootId, parentId = archiveRootId, name = "Hijacked Root", path = "inventory/Root"),
            IarArchiveFolder(id = importRootId, parentId = archiveRootId, name = "Hijacked Import Root", path = "inventory/ImportRoot"),
            IarArchiveFolder(id = customUserFolderId, parentId = archiveRootId, name = "Hijacked User Folder", path = "inventory/UserFolder"),
        )
        val items = listOf(
            IarArchiveItem(id = rootItemId, parentFolderId = rootId, name = "Root Item", assetType = 7),
            IarArchiveItem(id = trashItemId, parentFolderId = trashId, name = "Trash Item", assetType = 7),
            IarArchiveItem(id = importRootItemId, parentFolderId = importRootId, name = "Import Root Item", assetType = 7),
            IarArchiveItem(id = userFolderItemId, parentFolderId = customUserFolderId, name = "User Folder Item", assetType = 7),
            IarArchiveItem(id = childItemId, parentFolderId = childFolderId, name = "Child Item", assetType = 7),
        )
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Untrusted",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = archiveRootId,
            folders = folders,
            items = items,
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        val includedIds = folders.mapTo(LinkedHashSet()) { it.id }

        val firstDelta = inv.mergeImportedIar(ownerId, parsed, folders, items, includedIds)
        val foldersById = inv.foldersSnapshot().associateBy { it.id }

        // Root, import root, system folders, and non-import user folders must remain intact.
        assertEquals("My Inventory", foldersById[rootId]?.name)
        assertEquals(UUID(0L, 0L), foldersById[rootId]?.parentId)
        assertEquals("Imported IAR", foldersById[importRootId]?.name)
        assertEquals(rootId, foldersById[importRootId]?.parentId)
        assertEquals("Trash", foldersById[trashId]?.name)
        assertEquals(rootId, foldersById[trashId]?.parentId)
        assertEquals("User Custom", foldersById[customUserFolderId]?.name)
        assertEquals(objectsId, foldersById[customUserFolderId]?.parentId)
        assertTrue(inv.itemsSnapshot().any { it.name == "Starter cube" && it.parentId == objectsId })

        // Colliding folders must be remapped under importRootId, and child/item references updated.
        val remappedRoot = foldersById.values.first { it.name == "Hijacked Root" }
        val remappedTrash = foldersById.values.first { it.name == "Hijacked Trash" }
        val remappedImportRoot = foldersById.values.first { it.name == "Hijacked Import Root" }
        val remappedUser = foldersById.values.first { it.name == "Hijacked User Folder" }
        val keptChild = requireNotNull(foldersById[childFolderId])

        assertNotEquals(rootId, remappedRoot.id)
        assertEquals(importRootId, remappedRoot.parentId)
        assertNotEquals(trashId, remappedTrash.id)
        assertEquals(remappedRoot.id, remappedTrash.parentId)
        assertEquals(remappedTrash.id, keptChild.parentId)
        assertNotEquals(importRootId, remappedImportRoot.id)
        assertEquals(importRootId, remappedImportRoot.parentId)
        assertNotEquals(customUserFolderId, remappedUser.id)
        assertEquals(importRootId, remappedUser.parentId)

        val itemsById = inv.itemsSnapshot().associateBy { it.id }
        assertEquals(remappedRoot.id, itemsById[rootItemId]?.parentId)
        assertEquals(remappedTrash.id, itemsById[trashItemId]?.parentId)
        assertEquals(remappedImportRoot.id, itemsById[importRootItemId]?.parentId)
        assertEquals(remappedUser.id, itemsById[userFolderItemId]?.parentId)
        assertEquals(childFolderId, itemsById[childItemId]?.parentId)

        // Delta must be ordered parent-to-child starting from importRootId.
        val seen = hashSetOf(rootId)
        for (folder in firstDelta.folders) {
            assertTrue("Expected parent ${folder.parentId} before child ${folder.id}", folder.parentId in seen)
            seen += folder.id
        }

        // Re-importing the exact same archive must update remapped folders in place without duplicates.
        val countAfterFirst = inv.foldersSnapshot().size
        val secondDelta = inv.mergeImportedIar(ownerId, parsed, folders, items, includedIds)
        assertEquals(countAfterFirst, inv.foldersSnapshot().size)
        assertEquals(firstDelta.folders.map { it.id }, secondDelta.folders.map { it.id })
        assertTrue(inv.removeFolder(remappedRoot.id))
        assertFalse(inv.hasFolder(remappedRoot.id))
        assertFalse(inv.hasFolder(remappedTrash.id))
        assertFalse(inv.hasFolder(childFolderId))
        assertTrue(inv.hasFolder(rootId))
        assertTrue(inv.hasFolder(trashId))
    }

    @Test
    fun mergeImportedIarProtectsSharedLibraryRootImportRootAndSystemFolders() {
        val libOwnerId = LocalGridServer.LIBRARY_OWNER_ID
        val libRootId = LocalGridServer.LIBRARY_ROOT_ID
        val libInv = AccountInventory(libOwnerId, libRootId, isLibrary = true)
        val libImportRootId = UUID.nameUUIDFromBytes("$libRootId:Imported IAR".toByteArray(Charsets.UTF_8))
        val libClothingId = requireNotNull(libInv.findSystemFolderId(5))
        val archiveRootId = UUID.nameUUIDFromBytes("linkpoint-iar-root".toByteArray(Charsets.UTF_8))
        val itemId = UUID.randomUUID()

        val folders = listOf(
            IarArchiveFolder(id = libRootId, parentId = archiveRootId, name = "Fake Library", path = "inventory/Fake Library"),
            IarArchiveFolder(id = libClothingId, parentId = libRootId, name = "Fake Clothing", path = "inventory/Fake Library/Fake Clothing"),
            IarArchiveFolder(id = libImportRootId, parentId = archiveRootId, name = "Fake Import Root", path = "inventory/Fake Import Root"),
        )
        val items = listOf(
            IarArchiveItem(id = itemId, parentFolderId = libClothingId, name = "Imported Coat", assetType = 5),
        )
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Untrusted",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = archiveRootId,
            folders = folders,
            items = items,
            assets = emptyMap(),
            assetEntryCount = 0,
        )

        val delta = libInv.mergeImportedIar(libOwnerId, parsed, folders, items, folders.mapTo(LinkedHashSet()) { it.id })
        val byId = libInv.foldersSnapshot().associateBy { it.id }

        assertEquals("Library", byId[libRootId]?.name)
        assertEquals(UUID(0L, 0L), byId[libRootId]?.parentId)
        assertEquals("Clothing", byId[libClothingId]?.name)
        assertEquals(libRootId, byId[libClothingId]?.parentId)
        assertEquals("Imported IAR", byId[libImportRootId]?.name)
        assertEquals(libRootId, byId[libImportRootId]?.parentId)
        assertTrue(libInv.itemsSnapshot().any { it.name == "Library Starter Shirt" && it.parentId == libClothingId })

        val remappedClothing = byId.values.first { it.name == "Fake Clothing" }
        assertNotEquals(libClothingId, remappedClothing.id)
        assertEquals(remappedClothing.id, delta.items.single().parentId)
        assertEquals(remappedClothing.id, libInv.findItem(itemId)?.parentId)
    }

    @Test
    fun mergeImportedIarRejectsSelfParentAndMultiNodeCyclePayloadsBeforeCommit() {
        val accountInv = AccountInventory(UUID.randomUUID(), UUID.randomUUID(), isLibrary = false)
        val libraryInv = AccountInventory(LocalGridServer.LIBRARY_OWNER_ID, LocalGridServer.LIBRARY_ROOT_ID, isLibrary = true)

        for (inv in listOf(accountInv, libraryInv)) {
            val beforeFolders = inv.foldersSnapshot()
            val beforeItems = inv.itemsSnapshot()
            val archiveRootId = UUID.randomUUID()

            // Self-parenting folder
            val selfId = UUID.randomUUID()
            val selfFolders = listOf(
                IarArchiveFolder(id = selfId, parentId = selfId, name = "SelfLoop", path = "inventory/SelfLoop"),
            )
            val selfItems = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = selfId, name = "Loop Item", assetType = 7),
            )
            val selfParsed = IarInspectResult(0, 3, null, null, archiveRootId, selfFolders, selfItems, emptyMap(), 0)
            assertThrows(IllegalArgumentException::class.java) {
                val _ = inv.mergeImportedIar(UUID.randomUUID(), selfParsed, selfFolders, selfItems, setOf(selfId))
            }
            assertEquals(beforeFolders, inv.foldersSnapshot())
            assertEquals(beforeItems, inv.itemsSnapshot())

            // Two-node cycle A <-> B
            val aId = UUID.randomUUID()
            val bId = UUID.randomUUID()
            val cycleFolders = listOf(
                IarArchiveFolder(id = aId, parentId = bId, name = "CycleA", path = "inventory/CycleA"),
                IarArchiveFolder(id = bId, parentId = aId, name = "CycleB", path = "inventory/CycleB"),
            )
            val cycleItems = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = aId, name = "Cycle Item", assetType = 7),
            )
            val cycleParsed = IarInspectResult(0, 3, null, null, archiveRootId, cycleFolders, cycleItems, emptyMap(), 0)
            assertThrows(IllegalArgumentException::class.java) {
                val _ = inv.mergeImportedIar(UUID.randomUUID(), cycleParsed, cycleFolders, cycleItems, setOf(aId, bId))
            }
            assertEquals(beforeFolders, inv.foldersSnapshot())
            assertEquals(beforeItems, inv.itemsSnapshot())
        }
    }

    @Test
    fun inventoryDescendentsChunksSplits300ItemsUnderDatagramLimitWithoutTruncation() {
        val folderId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val folders = (1..10).map { i ->
            InventoryFolder(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Subfolder $i",
                typeDefault = -1,
                version = 1,
            )
        }
        val items = (1..300).map { i ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Imported Item #$i",
                assetType = 7,
                invType = 7,
                description = "Description for item #$i",
                assetId = UUID.randomUUID(),
                ownerId = ownerId,
                creatorId = ownerId,
            ).withRecomputedCrc32()
        }
        val total = folders.size + items.size
        val packets = Messages.inventoryDescendentsChunks(
            folderId = folderId,
            ownerId = ownerId,
            version = 7,
            descendents = total,
            folders = folders,
            items = items,
            maxDatagramBytes = LocalGridServer.MAX_BULK_UPDATE_DATAGRAM_BYTES,
        )
        assertTrue("Expected multiple chunks for 310 entries, got ${packets.size}", packets.size > 1)

        val decodedFolders = LinkedHashMap<UUID, InventoryFolder>()
        val decodedItems = LinkedHashMap<UUID, InventoryItem>()
        for ((index, outgoing) in packets.withIndex()) {
            val wire = PacketCodec.encode(index + 1, PacketFlags.RELIABLE, outgoing.id, outgoing.body)
            assertTrue(
                "Encoded datagram ${wire.size} exceeded 1200-byte ceiling",
                wire.size <= LocalGridServer.MAX_BULK_UPDATE_DATAGRAM_BYTES,
            )
            val decoded = Messages.parse(outgoing.id, outgoing.body) as Incoming.InventoryDescendents
            assertEquals(folderId, decoded.folderId)
            assertEquals(ownerId, decoded.ownerId)
            assertEquals(7, decoded.version)
            assertEquals(total, decoded.descendents)
            assertTrue(decoded.folders.size <= 255)
            assertTrue(decoded.items.size <= 255)
            decoded.folders.forEach { decodedFolders[it.id] = it }
            decoded.items.forEach { decodedItems[it.id] = it }
        }
        assertEquals(folders.map { it.id }.toSet(), decodedFolders.keys)
        assertEquals(items.map { it.id }.toSet(), decodedItems.keys)

        // Empty folder still emits one completion packet with descendents = 0.
        val emptyPackets = Messages.inventoryDescendentsChunks(
            folderId = folderId,
            ownerId = ownerId,
            version = 1,
            descendents = 0,
            folders = emptyList(),
            items = emptyList(),
            maxDatagramBytes = LocalGridServer.MAX_BULK_UPDATE_DATAGRAM_BYTES,
        )
        assertEquals(1, emptyPackets.size)
        val emptyDecoded = Messages.parse(emptyPackets[0].id, emptyPackets[0].body) as Incoming.InventoryDescendents
        assertEquals(0, emptyDecoded.descendents)
        assertTrue(emptyDecoded.folders.isEmpty())
        assertTrue(emptyDecoded.items.isEmpty())
    }

    @Test
    fun taskInventoryCodecRoundTripsThroughTaskInventoryParser() {
        val ownerId = UUID.randomUUID()
        val creatorId = UUID.randomUUID()
        val parentId = UUID.randomUUID()
        val item = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = parentId,
            assetId = UUID.randomUUID(),
            name = "Hello Note",
            description = "Sample task inventory note",
            assetType = 7,
            invType = 7,
            flags = 0x10L,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
            nextOwnerMask = InventoryPermissions.PERM_TRANSFER,
            ownerId = ownerId,
            baseMask = InventoryPermissions.PERM_CMT,
            groupMask = InventoryPermissions.PERM_COPY,
            everyoneMask = 0L,
            groupId = null,
            creatorId = creatorId,
            lastOwnerId = null,
            saleType = 2,
            salePrice = 25,
            creationDate = 1_700_000_000,
            groupOwned = false,
        )
        val encoded = LocalGridTaskInventoryCodec.serialize(listOf(item))
        val parsed = TaskInventoryParser.parse(String(encoded, Charsets.UTF_8))
        assertEquals(1, parsed.size)
        val roundTripped = parsed.single()
        assertEquals(item.itemId, roundTripped.itemId)
        assertEquals(item.parentId, roundTripped.parentId)
        assertEquals(item.assetId, roundTripped.assetId)
        assertEquals(item.name, roundTripped.name)
        assertEquals(item.description, roundTripped.description)
        assertEquals(item.assetType, roundTripped.assetType)
        assertEquals(item.invType, roundTripped.invType)
        assertEquals(item.ownerMask, roundTripped.ownerMask)
        assertEquals(item.nextOwnerMask, roundTripped.nextOwnerMask)
        assertEquals(item.saleType, roundTripped.saleType)
        assertEquals(item.salePrice, roundTripped.salePrice)
    }

    @Test
    fun viewerSessionResolvesOutfitsAndPerformsSingleAndBulkTrashOnLocalGrid(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-trash-outfits").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val session = createTestViewerSession(http, scope)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Outfit Tester", "local", deviceId = "trash-outfits"))
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val rootId = session.inventory.value.rootId
            assertNotNull(rootId)
            val currentOutfitId = session.currentOutfitFolderId()
            val myOutfitsId = session.myOutfitsFolderId()
            assertNotNull("Expected Current Outfit folder UUID on LocalGrid", currentOutfitId)
            assertNotNull("Expected My Outfits folder UUID on LocalGrid", myOutfitsId)

            val notecardsId = session.inventory.value.personalSystemFolderId(7)!!
            val trashId = session.inventory.value.personalSystemFolderId(14)!!
            session.fetchInventoryFolder(notecardsId, force = true)
            val welcomeItem = session.inventory.value.items[notecardsId]!!.first { it.name == "Welcome" }

            // Single item trash should succeed without throwing "This grid has no Trash folder."
            session.trashInventoryItemAsync(welcomeItem.id)
            assertTrue(
                "Expected trashed item in Trash folder",
                session.inventory.value.items[trashId].orEmpty().any { it.id == welcomeItem.id },
            )

            // Create two folders, then trash one singly and bulk-trash the other.
            val folderA = session.createInventoryFolderAsync(rootId!!, "Temp Folder A")
            val folderB = session.createInventoryFolderAsync(rootId, "Temp Folder B")
            session.trashInventoryFolderAsync(folderA)
            assertEquals(trashId, session.inventory.value.folders[folderA]?.parentId)

            val bulkResult = session.trashInventoryTargetsBulkAsync(
                folderIds = listOf(folderB),
                itemIds = emptyList(),
            )
            assertTrue("Expected bulk trash to succeed", bulkResult.succeeded == 1 && bulkResult.failed == 0)
            assertEquals(trashId, session.inventory.value.folders[folderB]?.parentId)
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun udpFetchInventoryDescendentsStreams300ItemsInBoundedChunks(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-udp-chunked-300").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Chunk Tester", "local", deviceId = "udp-chunk-300"))
            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)

            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            // Import a 300-item folder into the server via IAR before binding UDP so BulkUpdateInventory
            // does not fill the raw test socket before FetchInventoryDescendents is sent.
            val largeFolderId = UUID.randomUUID()
            val expectedItemIds = LinkedHashSet<UUID>(300)
            val iarItems = (1..300).map { i ->
                val id = UUID.randomUUID()
                expectedItemIds += id
                IarArchiveItem(
                    id = id,
                    parentFolderId = largeFolderId,
                    name = "UDP Chunk Item $i",
                    description = "Item #$i in large UDP folder",
                    assetType = 7,
                    invType = 7,
                    assetId = UUID.randomUUID(),
                    baseMask = InventoryPermissions.PERM_CMT,
                    ownerMask = InventoryPermissions.PERM_CMT,
                    groupMask = 0L,
                    everyoneMask = 0L,
                    nextOwnerMask = InventoryPermissions.PERM_CMT,
                )
            }
            val iarBytes = ByteArrayOutputStream()
            val _ = LocalGridIarCodec.writeIar(
                folders = listOf(IarArchiveFolder(largeFolderId, null, "Large Folder", "inventory/Large Folder")),
                items = iarItems,
                assets = emptyList(),
                output = iarBytes,
            )
            val _ = server.importIar(ByteArrayInputStream(iarBytes.toByteArray()))

            // Establish UDP circuit.
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val _ = sendUdp(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))

            // Request FetchInventoryDescendents over UDP.
            val fetchSeq = sendUdp(
                Messages.fetchInventoryDescendents(
                    agentId = agentId,
                    sessionId = sessionId,
                    folderId = largeFolderId,
                    ownerId = agentId,
                ),
            )

            val receivedItemIds = LinkedHashSet<UUID>()
            var chunkCount = 0
            var acked = false
            val buf = ByteArray(2_048)
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && (!acked || receivedItemIds.size < 300)) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val pkt = PacketCodec.decode(dp.data, dp.length)
                if (pkt.messageId == Msg.PacketAck) {
                    val acks = parsePacketAcks(pkt.body)
                    if (fetchSeq in acks) acked = true
                } else if (pkt.messageId == Msg.InventoryDescendents) {
                    assertTrue(
                        "Received UDP InventoryDescendents datagram ${dp.length} exceeded 1200 bytes",
                        dp.length <= LocalGridServer.MAX_BULK_UPDATE_DATAGRAM_BYTES,
                    )
                    val decoded = Messages.parse(pkt.messageId, pkt.body) as Incoming.InventoryDescendents
                    if (decoded.folderId == largeFolderId) {
                        chunkCount++
                        assertEquals(300, decoded.descendents)
                        decoded.items.forEach { receivedItemIds += it.id }
                    }
                }
            }
            assertTrue("Expected PacketAck for FetchInventoryDescendents", acked)
            assertTrue("Expected multiple InventoryDescendents packets, got $chunkCount", chunkCount > 1)
            assertEquals(expectedItemIds, receivedItemIds)
        } finally {
            socket.close()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun udpRezDeRezAndTaskInventoryEndToEnd(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-rez-derez-task").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val observerSession = createTestViewerSession(http, scope)
        val socket = DatagramSocket()
        socket.receiveBufferSize = 1 * 1024 * 1024
        socket.soTimeout = 1_500
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            // Connect a second peer (ViewerSession) to verify broadcasts (ObjectUpdate / KillObject).
            val observerLogin = LoginClient.login(http, LoginRequest(grid, "Observer Peer", "local", deviceId = "obs-peer"))
            observerSession.connect(observerLogin)
            assertEquals(ConnectionState.CONNECTED, observerSession.state.value)

            // Connect primary builder over raw UDP so we can assert PacketAck, DeRezAck, ObjectUpdate, KillObject, ReplyTaskInventory, and SendXferPacket.
            val builderLogin = LoginClient.login(http, LoginRequest(grid, "Builder Peer", "local", deviceId = "bld-peer"))
            val udpAddr = InetAddress.getByName("127.0.0.1")
            val udpPort = server.endpoint.udpPort
            val seq = AtomicInteger(0)

            fun sendUdp(outgoing: Outgoing): Int {
                val s = seq.incrementAndGet()
                val wire = PacketCodec.encode(s, if (outgoing.reliable) PacketFlags.RELIABLE else 0, outgoing.id, outgoing.body)
                socket.send(DatagramPacket(wire, wire.size, udpAddr, udpPort))
                return s
            }

            fun receiveUntil(timeoutMs: Long = 3_000L, predicate: (Int, ByteArray) -> Boolean): Boolean {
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

            val builderAgentId = UUID.fromString(builderLogin.agentId)
            val builderSessionId = UUID.fromString(builderLogin.sessionId)
            val _ = sendUdp(Messages.useCircuitCode(builderLogin.circuitCode, builderSessionId, builderAgentId))
            val _ = sendUdp(Messages.completeAgentMovement(builderAgentId, builderSessionId, builderLogin.circuitCode))

            val objectsFolderId = builderLogin.inventorySkeleton.first { it.typeDefault == 6 }.id
            val notecardsFolderId = builderLogin.inventorySkeleton.first { it.typeDefault == 7 }.id
            val trashFolderId = builderLogin.inventorySkeleton.first { it.typeDefault == 14 }.id
            val lostAndFoundFolderId = builderLogin.inventorySkeleton.first { it.typeDefault == 16 }.id
            val starterCubeId = UUID.nameUUIDFromBytes("$objectsFolderId:Starter cube".toByteArray(Charsets.UTF_8))
            val welcomeNoteId = UUID.nameUUIDFromBytes("$notecardsFolderId:Welcome".toByteArray(Charsets.UTF_8))

            // 1. Rez "Starter cube" via RezObject.
            val rezTargetPos = Vec3(130f, 131f, LocalGridServer.TERRAIN_HEIGHT + 1.5f)
            val rezSeq = sendUdp(
                Messages.rezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    itemId = starterCubeId,
                    folderId = objectsFolderId,
                    assetId = UUID.nameUUIDFromBytes("$starterCubeId:asset".toByteArray(Charsets.UTF_8)),
                    invType = 6,
                    assetType = 6,
                    rayStart = Vec3(128f, 128f, LocalGridServer.SPAWN_Z),
                    rayEnd = rezTargetPos,
                    name = "Starter cube",
                    description = "Local region starter item",
                ),
            )
            var rezAcked = false
            var sawObjectUpdate = false
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && rezSeq in parsePacketAcks(body)) rezAcked = true
                if (msgId == Msg.ObjectUpdate && body.size >= 37) {
                    val r = WireReader(body)
                    r.u64() // RegionHandle
                    r.u16() // TimeDilation
                    val count = r.u8()
                    if (count > 0) {
                        val localId = r.u32()
                        r.u8() // State
                        r.uuid() // FullID
                        r.u32() // CRC
                        val pcode = r.u8()
                        if (pcode == 9 && localId >= 100L) sawObjectUpdate = true
                    }
                }
                rezAcked && sawObjectUpdate
            }
            assertTrue("Expected PacketAck for RezObject", rezAcked)
            assertTrue("Expected ObjectUpdate broadcast for rezzed prim", sawObjectUpdate)

            val rezzedPrim = server.sceneObjectsSnapshot().firstOrNull { it.name == "Starter cube" }
            assertNotNull("Expected Starter cube in LocalGridServer.sceneObjectsSnapshot()", rezzedPrim)
            val primLocalId = rezzedPrim!!.localId
            val primFullId = rezzedPrim.fullId
            assertEquals(rezTargetPos.x, rezzedPrim.x, 0.01f)
            assertEquals(rezTargetPos.y, rezzedPrim.y, 0.01f)

            // Observer peer should also receive the ObjectUpdate broadcast.
            val _ = observerSession.scene.awaitObject(primLocalId, timeoutMs = 3_000L)

            // 2. Task inventory: Request (empty) -> Update (insert) -> Request + Xfer -> Update (edit) -> Move -> Remove -> Request (empty).
            val reqEmptySeq = sendUdp(Messages.requestTaskInventory(builderAgentId, builderSessionId, primLocalId))
            var reqEmptyAcked = false
            var emptyReply: Incoming.ReplyTaskInventory? = null
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && reqEmptySeq in parsePacketAcks(body)) reqEmptyAcked = true
                if (msgId == Msg.ReplyTaskInventory) {
                    val r = Messages.parse(msgId, body) as Incoming.ReplyTaskInventory
                    if (r.taskId == primFullId) emptyReply = r
                }
                reqEmptyAcked && emptyReply != null
            }
            assertTrue("Expected PacketAck for RequestTaskInventory", reqEmptyAcked)
            assertEquals("", emptyReply?.filename)

            val insertItem = InventoryItem(
                id = welcomeNoteId,
                parentId = notecardsFolderId,
                name = "Welcome",
                assetType = 7,
                invType = 7,
                description = "Inserted note",
                assetId = UUID.nameUUIDFromBytes("$welcomeNoteId:asset".toByteArray(Charsets.UTF_8)),
                ownerId = builderAgentId,
                creatorId = builderAgentId,
            )
            val updateSeq = sendUdp(
                Messages.updateTaskInventory(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localId = primLocalId,
                    item = insertItem,
                ),
            )
            var updateAcked = false
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && updateSeq in parsePacketAcks(body)) updateAcked = true
                updateAcked
            }
            assertTrue("Expected PacketAck for UpdateTaskInventory", updateAcked)

            // Request task inventory via observer ViewerSession to verify full ReplyTaskInventory -> RequestXfer -> SendXferPacket -> TaskInventoryParser flow!
            observerSession.requestTaskInventory(primLocalId)
            val loadedState = withTimeout(4_000L) {
                observerSession.taskInventoryStates.first { states ->
                    val st = states[primFullId]
                    st is TaskInventoryLoadState.Loaded && st.items.isNotEmpty()
                }[primFullId] as TaskInventoryLoadState.Loaded
            }
            assertEquals(1, loadedState.items.size)
            assertEquals("Welcome", loadedState.items.single().name)
            assertEquals("Inserted note", loadedState.items.single().description)

            // Update existing task inventory item permissions & description.
            val editedTaskItem = loadedState.items.single().copy(description = "Updated description")
            val editSeq = sendUdp(
                Messages.updateTaskInventory(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localId = primLocalId,
                    item = editedTaskItem,
                    nextOwnerMask = InventoryPermissions.PERM_COPY,
                ),
            )
            var editAcked = false
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && editSeq in parsePacketAcks(body)) editAcked = true
                editAcked
            }
            assertTrue("Expected PacketAck for second UpdateTaskInventory", editAcked)
            // Barrier: LocalGridServer processes UDP packets sequentially, so receiving
            // ReplyTaskInventory guarantees the preceding UpdateTaskInventory mutation completed.
            val _ = sendUdp(Messages.requestTaskInventory(builderAgentId, builderSessionId, primLocalId))
            var editedReply: Incoming.ReplyTaskInventory? = null
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.ReplyTaskInventory) {
                    val r = Messages.parse(msgId, body) as Incoming.ReplyTaskInventory
                    if (r.taskId == primFullId) editedReply = r
                }
                editedReply != null
            }
            assertNotNull("Expected ReplyTaskInventory after UpdateTaskInventory", editedReply)
            assertEquals(
                "Updated description",
                server.sceneObjectsSnapshot().first { it.localId == primLocalId }.taskInventory.singleOrNull()?.description,
            )

            // MoveTaskInventory copies the item into builder's Notecards folder and emits BulkUpdateInventory.
            val moveSeq = sendUdp(
                Messages.moveTaskInventory(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    folderId = notecardsFolderId,
                    localId = primLocalId,
                    itemId = welcomeNoteId,
                ),
            )
            var moveAcked = false
            var movedBulkItem: InventoryItem? = null
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && moveSeq in parsePacketAcks(body)) moveAcked = true
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    movedBulkItem = bulk.items.firstOrNull { it.parentId == notecardsFolderId && it.name == "Welcome" }
                }
                moveAcked && movedBulkItem != null
            }
            assertTrue("Expected PacketAck for MoveTaskInventory", moveAcked)
            assertNotNull("Expected BulkUpdateInventory for moved task item", movedBulkItem)

            // RemoveTaskInventory removes the item from the prim.
            val removeSeq = sendUdp(
                Messages.removeTaskInventory(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localId = primLocalId,
                    itemId = welcomeNoteId,
                ),
            )
            var removeAcked = false
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && removeSeq in parsePacketAcks(body)) removeAcked = true
                removeAcked
            }
            assertTrue("Expected PacketAck for RemoveTaskInventory", removeAcked)
            // Barrier + final Request (empty): ReplyTaskInventory confirms RemoveTaskInventory completed.
            val _ = sendUdp(Messages.requestTaskInventory(builderAgentId, builderSessionId, primLocalId))
            var emptyAfterRemoveReply: Incoming.ReplyTaskInventory? = null
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.ReplyTaskInventory) {
                    val r = Messages.parse(msgId, body) as Incoming.ReplyTaskInventory
                    if (r.taskId == primFullId) emptyAfterRemoveReply = r
                }
                emptyAfterRemoveReply != null
            }
            assertEquals("", emptyAfterRemoveReply?.filename)
            assertTrue(
                "Expected empty taskInventory after RemoveTaskInventory",
                server.sceneObjectsSnapshot().first { it.localId == primLocalId }.taskInventory.isEmpty(),
            )

            // 3. DeRezObject: Take Copy keeps prim in world and places item in Objects.
            val takeCopyTx = UUID.randomUUID()
            val takeCopySeq = sendUdp(
                Messages.deRezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localIds = listOf(primLocalId),
                    destination = Messages.DEST_TAKE_COPY,
                    destFolderId = objectsFolderId,
                    transactionId = takeCopyTx,
                ),
            )
            var takeCopyAcked = false
            var takeCopyDeRezAck = false
            var takeCopyItem: InventoryItem? = null
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && takeCopySeq in parsePacketAcks(body)) takeCopyAcked = true
                if (msgId == Msg.DeRezAck) {
                    val ack = Messages.parse(msgId, body) as Incoming.DeRezAck
                    if (ack.transactionId == takeCopyTx && ack.success) takeCopyDeRezAck = true
                }
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == takeCopyTx) takeCopyItem = bulk.items.firstOrNull()
                }
                takeCopyAcked && takeCopyDeRezAck && takeCopyItem != null
            }
            assertTrue(takeCopyAcked && takeCopyDeRezAck)
            assertEquals(objectsFolderId, takeCopyItem?.parentId)
            assertTrue("Take copy must keep prim in scene", server.sceneObjectsSnapshot().any { it.localId == primLocalId })

            // 4. DeRezObject: Take removes prim via KillObject and places item in Objects.
            val takeTx = UUID.randomUUID()
            val takeSeq = sendUdp(
                Messages.deRezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localIds = listOf(primLocalId),
                    destination = Messages.DEST_TAKE_TO_INVENTORY,
                    destFolderId = objectsFolderId,
                    transactionId = takeTx,
                ),
            )
            var takeAcked = false
            var takeKilled = false
            var takenItem: InventoryItem? = null
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && takeSeq in parsePacketAcks(body)) takeAcked = true
                if (msgId == Msg.KillObject && primLocalId in parseKillObjectIds(body)) takeKilled = true
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == takeTx) takenItem = bulk.items.firstOrNull()
                }
                takeAcked && takeKilled && takenItem != null
            }
            assertTrue("Expected PacketAck and KillObject on take", takeAcked && takeKilled)
            assertEquals(objectsFolderId, takenItem?.parentId)
            assertFalse(server.sceneObjectsSnapshot().any { it.localId == primLocalId })

            // 5. RezRestoreToWorld restores the taken prim to its saved coordinates.
            val restoreItem = takenItem!!
            val restoreSeq = sendUdp(
                Messages.rezRestoreToWorld(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    itemId = restoreItem.id,
                    folderId = restoreItem.parentId,
                    assetId = restoreItem.assetId ?: UUID(0, 0),
                    invType = restoreItem.invType,
                    assetType = restoreItem.assetType,
                    name = restoreItem.name,
                    description = restoreItem.description,
                ),
            )
            var restoreAcked = false
            var sawRestoredObjectUpdate = false
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.PacketAck && restoreSeq in parsePacketAcks(body)) restoreAcked = true
                if (msgId == Msg.ObjectUpdate && body.size >= 37) {
                    val r = WireReader(body)
                    r.u64() // RegionHandle
                    r.u16() // TimeDilation
                    val count = r.u8()
                    if (count > 0) {
                        val localId = r.u32()
                        r.u8() // State
                        r.uuid() // FullID
                        r.u32() // CRC
                        val pcode = r.u8()
                        if (pcode == 9 && localId >= 100L) sawRestoredObjectUpdate = true
                    }
                }
                restoreAcked && sawRestoredObjectUpdate
            }
            assertTrue("Expected PacketAck for RezRestoreToWorld", restoreAcked)
            assertTrue("Expected ObjectUpdate broadcast for restored prim", sawRestoredObjectUpdate)
            val restoredPrim = requireNotNull(
                server.sceneObjectsSnapshot().firstOrNull { it.name == "Starter cube" },
            ) { "Expected restored Starter cube in LocalGridServer.sceneObjectsSnapshot()" }
            assertEquals(rezTargetPos.x, restoredPrim.x, 0.01f)
            assertEquals(rezTargetPos.y, restoredPrim.y, 0.01f)

            // 6. DeRezObject: Return puts item in Lost and Found and kills prim.
            val returnTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localIds = listOf(restoredPrim.localId),
                    destination = Messages.DEST_RETURN_TO_OWNER,
                    destFolderId = Messages.NULL_UUID,
                    transactionId = returnTx,
                ),
            )
            var returnedItem: InventoryItem? = null
            var returnKilled = false
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.KillObject && restoredPrim.localId in parseKillObjectIds(body)) returnKilled = true
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == returnTx) returnedItem = bulk.items.firstOrNull()
                }
                returnKilled && returnedItem != null
            }
            assertTrue("Expected KillObject on return", returnKilled)
            assertEquals(lostAndFoundFolderId, returnedItem?.parentId)

            // 7. DeRezObject: Trash/Delete puts item in Trash and kills prim.
            val defaultPrimLocalId = server.sceneObjectsSnapshot().first().localId
            val trashTx = UUID.randomUUID()
            val _ = sendUdp(
                Messages.deRezObject(
                    agentId = builderAgentId,
                    sessionId = builderSessionId,
                    localIds = listOf(defaultPrimLocalId),
                    destination = Messages.DEST_TRASH,
                    destFolderId = trashFolderId,
                    transactionId = trashTx,
                ),
            )
            var trashedObjItem: InventoryItem? = null
            var trashKilled = false
            val _ = receiveUntil { msgId, body ->
                if (msgId == Msg.KillObject && defaultPrimLocalId in parseKillObjectIds(body)) trashKilled = true
                if (msgId == Msg.BulkUpdateInventory) {
                    val bulk = Messages.parse(msgId, body) as Incoming.BulkUpdateInventory
                    if (bulk.transactionId == trashTx) trashedObjItem = bulk.items.firstOrNull()
                }
                trashKilled && trashedObjItem != null
            }
            assertTrue("Expected KillObject on trash", trashKilled)
            assertEquals(trashFolderId, trashedObjItem?.parentId)
        } finally {
            socket.close()
            val _ = runCatching { observerSession.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    private fun parsePacketAcks(body: ByteArray): Set<Int> {
        val r = WireReader(body)
        val count = if (r.remaining >= 1) r.u8() else 0
        val result = HashSet<Int>(count)
        repeat(count) {
            if (r.remaining >= 4) {
                result += r.u32().toInt()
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
                result += r.u32()
            }
        }
        return result
    }
}
