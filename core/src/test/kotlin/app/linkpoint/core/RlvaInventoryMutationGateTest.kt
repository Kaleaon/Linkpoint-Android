package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkReplacementBatch
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

class RlvaInventoryMutationGateTest {

    private class RecordingUdpSender : UdpInventoryPacketSender {
        val calls = ArrayList<String>()
        val createdLinks = ArrayList<Triple<UUID, String, String>>()

        override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
            val _ = calls.add("createFolder:$parentId")
        }

        override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
            val _ = calls.add("updateFolder:$folderId")
        }

        override fun moveFolder(folderId: UUID, targetFolderId: UUID) {
            val _ = calls.add("moveFolder:$folderId->$targetFolderId")
        }

        override fun removeFolder(folderId: UUID) {
            val _ = calls.add("removeFolder:$folderId")
        }

        override fun purgeFolder(folderId: UUID) {
            val _ = calls.add("purgeFolder:$folderId")
        }

        override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) {
            val _ = calls.add("moveItem:$itemId->$targetFolderId")
        }

        override suspend fun copyItem(itemId: UUID, targetFolderId: UUID, newName: String, oldAgentId: UUID?): String? {
            val _ = calls.add("copyItem:$itemId->$targetFolderId")
            return null
        }

        override fun updateItem(item: InventoryItem) {
            val _ = calls.add("updateItem:${item.id}")
        }

        override fun removeItem(itemId: UUID) {
            val _ = calls.add("removeItem:$itemId")
        }

        override suspend fun linkItem(folderId: UUID, targetId: UUID, assetType: Int, invType: Int, name: String, description: String): String? {
            val _ = calls.add("linkItem:$folderId->$targetId")
            val _ = createdLinks.add(Triple(folderId, name, description))
            return null
        }
    }

    @Test
    fun `direct InventoryRepository mutation calls are blocked by RlvaInventoryMutationGate and exempt COF`() = runBlocking {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val parentId = UUID(0, 3)
        val lockedId = UUID(0, 4)
        val unlockedId = UUID(0, 5)
        val cofId = UUID(0, 6)

        val lockedItemId = UUID(1, 1)
        val unlockedItemId = UUID(1, 2)
        val cofLinkId = UUID(1, 3)

        val lockedItem = InventoryItem(
            id = lockedItemId,
            parentId = lockedId,
            name = "Collar",
            assetType = 6,
            invType = 6,
            description = "Locked collar",
            assetId = UUID(2, 1),
        )
        val unlockedItem = InventoryItem(
            id = unlockedItemId,
            parentId = unlockedId,
            name = "Hat",
            assetType = 6,
            invType = 6,
            description = "Unlocked hat",
            assetId = UUID(2, 2),
        )
        val cofLink = InventoryItem(
            id = cofLinkId,
            parentId = cofId,
            name = "Collar",
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            description = "",
            assetId = lockedItemId,
        )

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                parentId to InventoryFolder(parentId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                lockedId to InventoryFolder(lockedId, parentId, "Locked", typeDefault = -1, version = 1),
                unlockedId to InventoryFolder(unlockedId, rlvRootId, "Unlocked", typeDefault = -1, version = 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = ViewerSession.FT_CURRENT_OUTFIT, version = 1),
            ),
            items = mapOf(
                lockedId to listOf(lockedItem),
                unlockedId to listOf(unlockedItem),
                cofId to listOf(cofLink),
            ),
            loaded = setOf(rootId, rlvRootId, parentId, lockedId, unlockedId, cofId),
        )

        val rlva = RlvaEngine(enabled = true)
        val controllerId = UUID.randomUUID()
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Locked=n,unsharedwear=n,unsharedunwear=n")

        val sender = RecordingUdpSender()
        val blockedReasons = ArrayList<InventoryRlvaGuard.Decision.Blocked>()
        val gate = RlvaInventoryMutationGate(
            guard = InventoryRlvaGuard(rlva),
            inventoryProvider = { inv },
            onBlocked = { blockedReasons += it },
        )
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = UdpInventoryDataSource(packetSender = sender),
            mutationGate = gate,
        )

        // All six direct repository mutation entry points must be blocked before hitting UDP.
        assertGuardBlocks("purgeFolder on locked folder") {
            repo.purgeFolder(lockedId.toString())
        }
        assertGuardBlocks("purgeFolder on ancestor of locked folder") {
            repo.purgeFolder(parentId.toString())
        }
        assertGuardBlocks("deleteFolder on locked folder") {
            repo.deleteFolder(lockedId.toString(), parentId.toString())
        }
        assertGuardBlocks("renameItem in locked folder") {
            repo.renameItem(lockedItemId.toString(), lockedId.toString(), "Renamed")
        }
        assertGuardBlocks("updateItemPropertiesWithVersions rename in locked folder") {
            repo.updateItemPropertiesWithVersions(
                lockedItem.copy(name = "Renamed"),
                InventoryItemPropertiesUpdate(name = "Renamed"),
            )
        }
        assertGuardBlocks("createLinksWithVersions into locked folder") {
            repo.createLinksWithVersions(
                lockedId.toString(),
                listOf(AisLinkRequest(targetId = unlockedItemId.toString(), name = "Hat")),
            )
        }
        assertGuardBlocks("deleteItemsWithVersions in locked folder") {
            repo.deleteItemsWithVersions(
                listOf(lockedItemId.toString()),
                parentFolderId = lockedId.toString(),
            )
        }
        assertTrue("No UDP packets should have been sent for blocked mutations: ${sender.calls}", sender.calls.isEmpty())
        assertEquals(7, blockedReasons.size)

        // Non-rename property edit on a locked item is allowed.
        val _ = repo.updateItemPropertiesWithVersions(
            lockedItem.copy(description = "Updated note"),
            InventoryItemPropertiesUpdate(description = "Updated note"),
        )
        assertEquals(1, sender.calls.size)
        assertTrue(sender.calls[0].startsWith("updateItem:"))

        // Internal COF link mutations are exempt even under @unsharedwear=n/@unsharedunwear=n.
        val _ = repo.createLinksWithVersions(
            cofId.toString(),
            listOf(AisLinkRequest(targetId = lockedItemId.toString(), name = "Collar")),
        )
        val _ = repo.deleteItemsWithVersions(
            listOf(cofLinkId.toString()),
            parentFolderId = cofId.toString(),
        )
        assertTrue(sender.calls.any { it == "linkItem:$cofId->$lockedItemId" })
        assertTrue(sender.calls.any { it == "removeItem:$cofLinkId" })

        // Disabling RLVa turns the gate into a strict no-op.
        rlva.enabled = false
        val _ = repo.purgeFolder(lockedId.toString())
        assertTrue(sender.calls.any { it == "purgeFolder:$lockedId" })
    }

    @Test
    fun `folder purge and deleteInventoryFolderResult block locked RLV folders before sending purge or delete`() = runBlocking {
        val rlvRootId = UUID(0, 701)
        val parentId = UUID(0, 702)
        val lockedId = UUID(0, 703)
        val lockedItemId = UUID(10, 701)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(parentId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, parentId, "Locked", typeDefault = -1),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = lockedItemId,
                    parentId = lockedId,
                    name = "Restraint",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 701),
                ),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-purge-delete-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(lockedId, force = true)
                session.fetchInventoryFolder(parentId, force = true)

                val sender = RecordingUdpSender()
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = null,
                        udpDataSource = UdpInventoryDataSource(packetSender = sender),
                        mutationGate = session.createInventoryMutationGate(),
                    ),
                )

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Locked=n")

                // 1. purgeInventoryFolderInternal on locked folder throws InventoryGuardException with 0 server calls.
                assertGuardBlocks("purgeInventoryFolderInternal on locked folder") {
                    session.purgeInventoryFolderInternal(lockedId, WornItemBlockedAction.EMPTY)
                }
                // 2. purgeInventoryFolderInternal on ancestor of locked folder also blocks.
                assertGuardBlocks("purgeInventoryFolderInternal on ancestor folder") {
                    session.purgeInventoryFolderInternal(parentId, WornItemBlockedAction.EMPTY)
                }
                // 3. deleteInventoryFolderResult fails before purge and sends 0 purge/delete calls.
                val deleteLockedRes = session.deleteInventoryFolderResult(lockedId)
                assertTrue("Expected Failed result, got $deleteLockedRes", deleteLockedRes is OutfitActionResult.Failed)
                val deleteAncestorRes = session.deleteInventoryFolderResult(parentId)
                assertTrue("Expected Failed result, got $deleteAncestorRes", deleteAncestorRes is OutfitActionResult.Failed)

                yield()
                assertTrue("No purge/delete packets may be sent: ${sender.calls}", sender.calls.isEmpty())
                assertTrue(
                    "Local locked folder items must stay intact",
                    session.inventory.value.items[lockedId].orEmpty().any { it.id == lockedItemId },
                )
                assertTrue(
                    "Expected RlvaInventoryRestricted notice, got ${notices.value}",
                    notices.value.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaInventoryRestricted },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `bulk link replace and delete skip locked RLV links, emit notice, and process unlocked links`() = runBlocking {
        val rlvRootId = UUID(0, 711)
        val lockedId = UUID(0, 712)
        val unlockedId = UUID(0, 713)
        val clothingId = UUID(0, 714)

        val oldTargetId = UUID(10, 711)
        val newTargetId = UUID(10, 712)
        val lockedLinkId = UUID(10, 713)
        val unlockedLinkId = UUID(10, 714)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, rlvRootId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedId, MockGrid.INV_ROOT, "SavedOutfit", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Targets", typeDefault = -1),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(oldTargetId, clothingId, "Old Shirt", assetType = 5, invType = 18, assetId = UUID(11, 711)),
                MockGrid.MockInventoryItemSpec(newTargetId, clothingId, "New Shirt", assetType = 5, invType = 18, assetId = UUID(11, 712)),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedLinkId, lockedId, "Old Shirt", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
            )
            extraFolderItems[unlockedId] = listOf(
                MockGrid.MockInventoryItemSpec(unlockedLinkId, unlockedId, "Old Shirt", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-link-bulk-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(clothingId, force = true)
                session.fetchInventoryFolder(lockedId, force = true)
                session.fetchInventoryFolder(unlockedId, force = true)

                val sender = RecordingUdpSender()
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = null,
                        udpDataSource = UdpInventoryDataSource(packetSender = sender),
                        mutationGate = session.createInventoryMutationGate(),
                    ),
                )

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Locked=n")

                val lockedLink = session.inventory.value.findItem(lockedLinkId)!!
                val unlockedLink = session.inventory.value.findItem(unlockedLinkId)!!
                val newTarget = session.inventory.value.findItem(newTargetId)!!

                // 1. Bulk link replace skips lockedLink and processes unlockedLink.
                val replaceResult = session.replaceInventoryLinkBatchesAsync(
                    batches = listOf(
                        LinkReplacementBatch(
                            links = listOf(lockedLink, unlockedLink),
                            replacementTarget = newTarget,
                        ),
                    ),
                )
                assertEquals("replaceResult=$replaceResult, calls=${sender.calls}", 1, replaceResult.succeededCount)
                assertEquals(1, replaceResult.skippedCount)
                assertEquals(0, replaceResult.failedCount)
                assertEquals(setOf(unlockedId), replaceResult.affectedFolderIds)
                assertFalse("Locked folder must not receive link create", sender.calls.any { it.contains(lockedId.toString()) })
                assertFalse("Locked link must not be deleted", sender.calls.any { it == "removeItem:$lockedLinkId" })
                assertTrue("Unlocked folder should receive link create", sender.calls.any { it == "linkItem:$unlockedId->$newTargetId" })
                assertTrue("Unlocked link should be deleted", sender.calls.any { it == "removeItem:$unlockedLinkId" })

                sender.calls.clear()

                // 2. Bulk link delete skips lockedLink and deletes unlockedLink.
                val deleteResult = session.deleteInventoryLinksAsync(listOf(lockedLink, unlockedLink))
                yield()
                assertEquals(1, deleteResult.succeededCount)
                assertEquals(1, deleteResult.skippedCount)
                assertEquals(0, deleteResult.failedCount)
                assertEquals(setOf(unlockedId), deleteResult.affectedFolderIds)
                assertFalse("Locked link must not be deleted", sender.calls.any { it == "removeItem:$lockedLinkId" })
                assertTrue("Unlocked link should be deleted", sender.calls.any { it == "removeItem:$unlockedLinkId" })
                assertTrue(
                    "Expected RlvaInventoryRestricted notice for skipped locked links, got ${notices.value}",
                    notices.value.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaInventoryRestricted },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `item property rename, notecard copy, creation handlers, and no-copy shares enforce RLVa guards`() = runBlocking {
        val sentPackets = MutableStateFlow<List<Int>>(emptyList())
        val rlvRootId = UUID(0, 721)
        val lockedId = UUID(0, 722)
        val unlockedId = UUID(0, 723)
        val recipientId = UUID(99, 721)

        val lockedNoCopyItemId = UUID(10, 721)
        val lockedCopyableItemId = UUID(10, 722)
        val unlockedCopyableItemId = UUID(10, 723)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, rlvRootId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedId, rlvRootId, "Unlocked", typeDefault = -1),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = lockedNoCopyItemId,
                    parentId = lockedId,
                    name = "NoCopy Restraint",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 721),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = lockedCopyableItemId,
                    parentId = lockedId,
                    name = "Copyable Badge",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 722),
                ),
            )
            extraFolderItems[unlockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = unlockedCopyableItemId,
                    parentId = unlockedId,
                    name = "Copyable Note",
                    assetType = 7,
                    invType = 7,
                    assetId = UUID(11, 723),
                ),
            )
            onUdpPacket = { pkt ->
                if (
                    pkt.messageId == Msg.CopyInventoryFromNotecard ||
                    pkt.messageId == Msg.CreateInventoryItem ||
                    pkt.messageId == Msg.ImprovedInstantMessage
                ) {
                    sentPackets.update { it + pkt.messageId }
                }
            }
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-props-create-share-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(lockedId, force = true)
                session.fetchInventoryFolder(unlockedId, force = true)

                // Set explicit permissions: no-copy + transfer on lockedNoCopyItemId, copy + transfer on lockedCopyableItemId.
                session.updateInventoryState { st, _ ->
                    val updatedLocked = st.items[lockedId].orEmpty().map { item ->
                        when (item.id) {
                            lockedNoCopyItemId -> item.copy(
                                ownerMask = InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY,
                            )

                            lockedCopyableItemId -> item.copy(
                                ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY,
                            )

                            else -> item
                        }
                    }
                    st.copy(items = st.items + (lockedId to updatedLocked))
                }

                val sender = RecordingUdpSender()
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = null,
                        udpDataSource = UdpInventoryDataSource(packetSender = sender),
                        mutationGate = session.createInventoryMutationGate(),
                    ),
                )

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Locked=n")

                // 1. updateInventoryItemPropertiesAsync with a changed name on a locked item throws InventoryGuardException.
                assertGuardBlocks("updateInventoryItemPropertiesAsync rename in locked folder") {
                    val _ = session.updateInventoryItemPropertiesAsync(
                        lockedNoCopyItemId,
                        InventoryItemPropertiesUpdate(name = "Sneaky Rename"),
                    )
                }
                assertTrue("No updateItem packet should be sent for blocked rename", sender.calls.isEmpty())

                // 2. createNotecardAsync, createScriptAsync, and createWearableAsync reject locked #RLV destinations.
                assertGuardBlocks("createNotecardAsync into locked #RLV folder") {
                    val _ = session.createNotecardAsync(folderId = lockedId, name = "Note")
                }
                assertGuardBlocks("createScriptAsync into locked #RLV folder") {
                    val _ = session.createScriptAsync(folderId = lockedId, name = "Script")
                }
                assertGuardBlocks("createWearableAsync into locked #RLV folder") {
                    val _ = session.createWearableAsync(wearableType = WearableType.SHIRT, folderId = lockedId, name = "Shirt")
                }

                // 3. copyInventoryFromNotecardAsync rejects locked #RLV destination and @viewnote=n.
                val embedded = NotecardEmbeddedItem(
                    extCharIndex = 0,
                    itemId = UUID(20, 1),
                    name = "Embedded Gift",
                    assetType = 6,
                    invType = 6,
                )
                assertGuardBlocks("copyInventoryFromNotecardAsync into locked #RLV folder") {
                    val _ = session.copyInventoryFromNotecardAsync(
                        notecardItemId = unlockedCopyableItemId,
                        embeddedItem = embedded,
                        targetFolderId = lockedId,
                    )
                }

                val _ = session.rlva.processCommand(controllerId, "Collar", "@viewnote=n")
                try {
                    val _ = session.copyInventoryFromNotecardAsync(
                        notecardItemId = unlockedCopyableItemId,
                        embeddedItem = embedded,
                        targetFolderId = unlockedId,
                    )
                    fail("Expected copyInventoryFromNotecardAsync to fail under @viewnote=n")
                } catch (_: IllegalStateException) {
                    // Expected from requireRlvaCanViewNote()
                }
                yield()
                assertTrue(
                    "Expected RlvaViewNoteRestricted notice, got ${notices.value}",
                    notices.value.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaViewNoteRestricted },
                )
                val _ = session.rlva.processCommand(controllerId, "Collar", "@viewnote=y")

                // 4. Sharing a no-copy item or a folder containing a no-copy item inside a locked #RLV folder is blocked.
                assertGuardBlocks("shareInventoryItem on no-copy item in locked folder") {
                    val _ = session.shareInventoryItem(lockedNoCopyItemId, recipientId, "Friend")
                }
                assertGuardBlocks("shareInventoryFolder on locked folder containing no-copy item") {
                    val _ = session.shareInventoryFolder(lockedId, recipientId, "Friend")
                }
                assertGuardBlocks("shareInventoryFolderAsync on locked folder containing no-copy item") {
                    val _ = session.shareInventoryFolderAsync(lockedId, recipientId, "Friend")
                }
                assertTrue(
                    "No creation, notecard-copy, or IM inventory offer packets should have been sent: ${sentPackets.value}",
                    sentPackets.value.isEmpty(),
                )

                // 5. Copyable item inside a locked #RLV folder remains shareable when @share is allowed.
                val offerId = session.shareInventoryItem(lockedCopyableItemId, recipientId, "Friend")
                assertTrue(offerId != UUID(0, 0))
                assertTrue(
                    "Expected copyable item share to send ImprovedInstantMessage",
                    sentPackets.value.contains(Msg.ImprovedInstantMessage),
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `bulk link replace and delete pre-filter worn and RLVa items and use resolved replacement target`() = runBlocking {
        val rlvRootId = UUID(0, 740)
        val lockedId = UUID(0, 741)
        val unlockedId = UUID(0, 742)
        val protectedId = UUID(0, 743)
        val clothingId = UUID(0, 744)

        val oldTargetId = UUID(10, 740)
        val newTargetId = UUID(10, 741)
        val wornLinkId = UUID(10, 742)
        val lockedLinkId = UUID(10, 743)
        val protectedLinkId = UUID(10, 744)
        val unlockedLinkId = UUID(10, 745)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, rlvRootId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedId, rlvRootId, "Unlocked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(protectedId, MockGrid.INV_ROOT, "Protected Vault", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(oldTargetId, clothingId, "Old Shirt", assetType = 5, invType = 18),
                MockGrid.MockInventoryItemSpec(
                    id = newTargetId,
                    parentId = clothingId,
                    name = "Live New Shirt",
                    assetType = 5,
                    invType = 18,
                ),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedLinkId, lockedId, "Locked Shirt Link", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
            )
            extraFolderItems[protectedId] = listOf(
                MockGrid.MockInventoryItemSpec(protectedLinkId, protectedId, "Protected Shirt Link", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
            )
            extraFolderItems[unlockedId] = listOf(
                MockGrid.MockInventoryItemSpec(wornLinkId, unlockedId, "Worn Shirt Link", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
                MockGrid.MockInventoryItemSpec(unlockedLinkId, unlockedId, "Mutable Shirt Link", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "bulk-link-guards-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(clothingId, force = true)
                session.fetchInventoryFolder(lockedId, force = true)
                session.fetchInventoryFolder(protectedId, force = true)
                session.fetchInventoryFolder(unlockedId, force = true)
                session.setUserProtectedFolderIds(setOf(protectedId))
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, wornLinkId, UUID.randomUUID())),
                    ),
                )

                val sender = RecordingUdpSender()
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = null,
                        udpDataSource = UdpInventoryDataSource(packetSender = sender),
                        mutationGate = session.createInventoryMutationGate(),
                    ),
                )

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Locked=n")

                val oldTarget = session.inventory.value.findItem(oldTargetId)!!
                val liveTarget = session.inventory.value.findItem(newTargetId)!!
                val staleTarget = liveTarget.copy(name = "Stale Shirt Name", description = "Stale description")
                val wornLink = session.inventory.value.findItem(wornLinkId)!!
                val lockedLink = session.inventory.value.findItem(lockedLinkId)!!
                val protectedLink = session.inventory.value.findItem(protectedLinkId)!!
                val unlockedLink = session.inventory.value.findItem(unlockedLinkId)!!

                // 1. Replace skips worn, RLVa-locked, and user-protected links, and uses live resolved target metadata.
                val replaceResult = session.replaceInventoryLinksAsync(
                    links = listOf(wornLink, lockedLink, protectedLink, unlockedLink),
                    replacementTarget = staleTarget,
                )
                yield()
                assertEquals(1, replaceResult.succeededCount)
                assertEquals(3, replaceResult.skippedCount)
                assertEquals(0, replaceResult.failedCount)
                assertEquals(setOf(unlockedId), replaceResult.affectedFolderIds)
                assertEquals(listOf(Triple(unlockedId, "Live New Shirt", liveTarget.description)), sender.createdLinks)
                assertEquals(listOf("linkItem:$unlockedId->$newTargetId", "removeItem:$unlockedLinkId"), sender.calls)

                sender.calls.clear()
                sender.createdLinks.clear()

                // 2. Delete skips worn, RLVa-locked, user-protected, and non-link items.
                val deleteResult = session.deleteInventoryLinksAsync(
                    listOf(wornLink, lockedLink, protectedLink, oldTarget, unlockedLink),
                )
                yield()
                assertEquals(1, deleteResult.succeededCount)
                assertEquals(4, deleteResult.skippedCount)
                assertEquals(0, deleteResult.failedCount)
                assertEquals(setOf(unlockedId), deleteResult.affectedFolderIds)
                assertEquals(listOf("removeItem:$unlockedLinkId"), sender.calls)
                assertTrue(
                    "Expected RlvaInventoryRestricted notice, got ${notices.value}",
                    notices.value.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaInventoryRestricted },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private suspend fun assertGuardBlocks(
        label: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
            fail("Expected InventoryGuardException for $label")
        } catch (e: InventoryGuardException) {
            assertEquals("Expected RlvaInventoryRestricted for $label", SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
        }
    }
}
