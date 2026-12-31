package app.linkpoint.core

import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.InventoryMutationGate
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
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaInventoryMutationGateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

                // 1. purgeInventoryFolderAsync and purgeInventoryFolderInternal on locked folder throw InventoryGuardException with 0 server calls.
                try {
                    session.purgeInventoryFolderAsync(lockedId)
                    fail("Expected InventoryGuardException for purgeInventoryFolderAsync on locked folder")
                } catch (e: InventoryGuardException) {
                    assertEquals(SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
                    assertTrue("Expected 'emptied' verb in message: ${e.message}", e.message.orEmpty().contains("emptied"))
                }
                try {
                    session.purgeInventoryFolderInternal(lockedId, WornItemBlockedAction.DELETE)
                    fail("Expected InventoryGuardException for purgeInventoryFolderInternal(DELETE) on locked folder")
                } catch (e: InventoryGuardException) {
                    assertEquals(SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
                    assertTrue("Expected 'deleted' verb in message: ${e.message}", e.message.orEmpty().contains("deleted"))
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
                val _ = sentPackets.awaitState(what = "copyable item share ImprovedInstantMessage") {
                    it.contains(Msg.ImprovedInstantMessage)
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `updateCurrentOutfitInPlace blocks locked RLV folders and cross-boundary links before network mutations`() = runBlocking {
        val rlvRootId = UUID(0, 731)
        val lockedOutfitId = UUID(0, 732)
        val unlockedRlvOutfitId = UUID(0, 733)
        val clothingId = UUID(0, 734)
        val cofId = UUID(0, 735)

        val outsideShirtId = UUID(10, 731)
        val rlvHatId = UUID(10, 732)
        val staleLockedLinkId = UUID(10, 733)
        val staleUnlockedLinkId = UUID(10, 734)
        val cofShirtLinkId = UUID(10, 735)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedOutfitId, rlvRootId, "LockedOutfit", typeDefault = 47),
                MockGrid.MockInventoryFolderSpec(unlockedRlvOutfitId, rlvRootId, "UnlockedOutfit", typeDefault = 47),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = ViewerSession.FT_CURRENT_OUTFIT),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(outsideShirtId, clothingId, "Outside Shirt", assetType = 5, invType = 18, assetId = UUID(11, 731)),
            )
            extraFolderItems[unlockedRlvOutfitId] = listOf(
                MockGrid.MockInventoryItemSpec(rlvHatId, unlockedRlvOutfitId, "RLV Hat", assetType = 6, invType = 6, assetId = UUID(11, 732)),
                MockGrid.MockInventoryItemSpec(staleUnlockedLinkId, unlockedRlvOutfitId, "Stale Link", assetType = ViewerSession.AT_LINK, invType = 18, assetId = rlvHatId),
            )
            extraFolderItems[lockedOutfitId] = listOf(
                MockGrid.MockInventoryItemSpec(staleLockedLinkId, lockedOutfitId, "Old Shirt", assetType = ViewerSession.AT_LINK, invType = 18, assetId = outsideShirtId),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(cofShirtLinkId, cofId, "Outside Shirt", assetType = ViewerSession.AT_LINK, invType = 18, assetId = outsideShirtId),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-update-outfit-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(clothingId, force = true)
                session.fetchInventoryFolder(cofId, force = true)
                session.fetchInventoryFolder(unlockedRlvOutfitId, force = true)
                // Intentionally leave lockedOutfitId unloaded first to verify pre-fetch block.

                val sender = RecordingUdpSender()
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = null,
                        udpDataSource = UdpInventoryDataSource(packetSender = sender),
                        mutationGate = InventoryMutationGate.AllowAll,
                    ),
                )

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:LockedOutfit=n")

                // 1. Locked #RLV outfit folder is blocked before fetching or mutating.
                val lockedRes = session.updateCurrentOutfitInPlace(lockedOutfitId)
                assertTrue("Expected Failed result for locked #RLV outfit, got $lockedRes", lockedRes is OutfitActionResult.Failed)
                assertFalse("Locked outfit folder should not have been fetched", lockedOutfitId in session.inventory.value.loaded)
                assertTrue("Expected zero UDP mutation calls: ${sender.calls}", sender.calls.isEmpty())

                // 2. Unlocked #RLV outfit folder with @unsharedwear=n blocks cross-boundary link from outside #RLV.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@unsharedwear=n")
                val crossBoundaryWearRes = session.updateCurrentOutfitInPlace(unlockedRlvOutfitId)
                assertTrue(
                    "Expected Failed result under @unsharedwear=n, got $crossBoundaryWearRes",
                    crossBoundaryWearRes is OutfitActionResult.Failed,
                )
                assertTrue("Expected zero UDP mutation calls under @unsharedwear=n: ${sender.calls}", sender.calls.isEmpty())

                // 3. Same check under @unsharedunwear=n.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@unsharedwear=y,unsharedunwear=n")
                val crossBoundaryUnwearRes = session.updateCurrentOutfitInPlace(unlockedRlvOutfitId)
                assertTrue(
                    "Expected Failed result under @unsharedunwear=n, got $crossBoundaryUnwearRes",
                    crossBoundaryUnwearRes is OutfitActionResult.Failed,
                )
                assertTrue("Expected zero UDP mutation calls under @unsharedunwear=n: ${sender.calls}", sender.calls.isEmpty())

                yield()
                assertTrue(
                    "Expected RlvaInventoryRestricted notice, got ${notices.value}",
                    notices.value.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaInventoryRestricted },
                )

                // 4. Disabling RLVa makes the guard a strict no-op and allows the update.
                session.setRlvaEnabled(false)
                session.fetchInventoryFolder(lockedOutfitId, force = true)
                val disabledRes = session.updateCurrentOutfitInPlace(lockedOutfitId)
                assertTrue(
                    "Expected updateCurrentOutfitInPlace to proceed when RLVa is disabled, got $disabledRes",
                    disabledRes is OutfitActionResult.Success,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `createInventoryLinksBatched and saveCurrentOutfitResult block locked RLV targets and cross-boundary links before repository calls`() = runBlocking {
        val rlvRootId = UUID(0, 741)
        val lockedId = UUID(0, 742)
        val unlockedRlvId = UUID(0, 743)
        val outsideFolderId = UUID(0, 744)
        val myOutfitsId = UUID(0, 745)
        val cofId = UUID(0, 746)

        val rlvItemId = UUID(10, 741)
        val outsideItemId = UUID(10, 742)
        val cofRlvLinkId = UUID(10, 743)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, rlvRootId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedRlvId, rlvRootId, "Unlocked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outsideFolderId, MockGrid.INV_ROOT, "Outside", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(myOutfitsId, MockGrid.INV_ROOT, "My Outfits", typeDefault = 48),
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = ViewerSession.FT_CURRENT_OUTFIT),
            )
            extraFolderItems[unlockedRlvId] = listOf(
                MockGrid.MockInventoryItemSpec(rlvItemId, unlockedRlvId, "RLV Collar", assetType = 6, invType = 6, assetId = UUID(11, 741)),
            )
            extraFolderItems[outsideFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(outsideItemId, outsideFolderId, "Outside Hat", assetType = 6, invType = 6, assetId = UUID(11, 742)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(cofRlvLinkId, cofId, "RLV Collar", assetType = ViewerSession.AT_LINK, invType = 6, assetId = rlvItemId),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-batched-links-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(unlockedRlvId, force = true)
                session.fetchInventoryFolder(outsideFolderId, force = true)
                session.fetchInventoryFolder(cofId, force = true)

                val sender = RecordingUdpSender()
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = null,
                        udpDataSource = UdpInventoryDataSource(packetSender = sender),
                        mutationGate = InventoryMutationGate.AllowAll,
                    ),
                )

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Locked=n,unsharedwear=n")

                // 1. Locked #RLV destination folder is blocked before repo.createLinksWithVersions.
                assertGuardBlocks("createInventoryLinksBatched into locked #RLV folder") {
                    val _ = session.createInventoryLinksBatched(
                        folderId = lockedId,
                        links = listOf(AisLinkRequest(targetId = rlvItemId.toString(), name = "RLV Collar")),
                    )
                }

                // 2. Multi-chunk batch where a later link crosses the #RLV boundary is blocked before ANY chunk executes.
                val multiChunkLinks = buildList {
                    repeat(AisClient.MAX_LINKS_PER_BATCH) { idx ->
                        add(AisLinkRequest(targetId = rlvItemId.toString(), name = "RLV Collar $idx"))
                    }
                    add(AisLinkRequest(targetId = outsideItemId.toString(), name = "Outside Hat"))
                }
                assertGuardBlocks("createInventoryLinksBatched multi-chunk cross-boundary batch") {
                    val _ = session.createInventoryLinksBatched(
                        folderId = unlockedRlvId,
                        links = multiChunkLinks,
                    )
                }
                assertTrue("No link creation packets should have been sent: ${sender.calls}", sender.calls.isEmpty())

                // 3. saveCurrentOutfitResult linking a worn #RLV item into My Outfits (outside #RLV) under @unsharedwear=n fails and rolls back.
                val saveRes = session.saveCurrentOutfitResult("Cross Boundary Save")
                assertTrue("Expected SaveOutfitResult.Failed, got $saveRes", saveRes is SaveOutfitResult.Failed)
                val failedSave = saveRes as SaveOutfitResult.Failed
                assertEquals(SessionNoticeReason.RlvaInventoryRestricted, failedSave.failureReason)
                assertTrue("Expected empty outfit folder to be rolled back", failedSave.rolledBack)
                assertFalse("No linkItem packets should have been sent: ${sender.calls}", sender.calls.any { it.startsWith("linkItem:") })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `bulk link replace skips cross-boundary RLV links under unsharedwear while replacing unlocked links`() = runBlocking {
        val rlvRootId = UUID(0, 751)
        val unlockedRlvId = UUID(0, 752)
        val unlockedOutsideId = UUID(0, 753)
        val targetsId = UUID(0, 754)

        val oldTargetId = UUID(10, 751)
        val newOutsideTargetId = UUID(10, 752)
        val rlvLinkId = UUID(10, 753)
        val outsideLinkId = UUID(10, 754)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedRlvId, rlvRootId, "UnlockedRlv", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedOutsideId, MockGrid.INV_ROOT, "OutsideOutfit", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(targetsId, MockGrid.INV_ROOT, "Targets", typeDefault = -1),
            )
            extraFolderItems[targetsId] = listOf(
                MockGrid.MockInventoryItemSpec(oldTargetId, targetsId, "Old Shirt", assetType = 5, invType = 18, assetId = UUID(11, 751)),
                MockGrid.MockInventoryItemSpec(newOutsideTargetId, targetsId, "New Outside Shirt", assetType = 5, invType = 18, assetId = UUID(11, 752)),
            )
            extraFolderItems[unlockedRlvId] = listOf(
                MockGrid.MockInventoryItemSpec(rlvLinkId, unlockedRlvId, "Old Shirt", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
            )
            extraFolderItems[unlockedOutsideId] = listOf(
                MockGrid.MockInventoryItemSpec(outsideLinkId, unlockedOutsideId, "Old Shirt", assetType = ViewerSession.AT_LINK, invType = 18, assetId = oldTargetId),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-link-cross-boundary-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(targetsId, force = true)
                session.fetchInventoryFolder(unlockedRlvId, force = true)
                session.fetchInventoryFolder(unlockedOutsideId, force = true)

                val sender = RecordingUdpSender()
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = null,
                        udpDataSource = UdpInventoryDataSource(packetSender = sender),
                        mutationGate = session.createInventoryMutationGate(),
                    ),
                )

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@unsharedwear=n")

                val rlvLink = session.inventory.value.findItem(rlvLinkId)!!
                val outsideLink = session.inventory.value.findItem(outsideLinkId)!!
                val newOutsideTarget = session.inventory.value.findItem(newOutsideTargetId)!!

                val result = session.replaceInventoryLinksAsync(
                    links = listOf(rlvLink, outsideLink),
                    replacementTarget = newOutsideTarget,
                )
                assertEquals(1, result.succeededCount)
                assertEquals(1, result.skippedCount)
                assertEquals(0, result.failedCount)
                assertEquals(setOf(unlockedOutsideId), result.affectedFolderIds)
                assertFalse("RLV folder must not be touched", sender.calls.any { it.contains(unlockedRlvId.toString()) })
                assertFalse("RLV link must not be deleted", sender.calls.any { it == "removeItem:$rlvLinkId" })
                assertTrue("Outside folder should receive replacement link", sender.calls.any { it == "linkItem:$unlockedOutsideId->$newOutsideTargetId" })
                assertTrue("Outside link should be deleted", sender.calls.any { it == "removeItem:$outsideLinkId" })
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

    @Test
    fun `rez and restore-to-world block no-copy items in locked RLV folders without sending UDP packets`() = runBlocking {
        val sentPackets = MutableStateFlow<List<Int>>(emptyList())
        val rlvRootId = UUID(0, 761)
        val lockedId = UUID(0, 762)
        val unlockedRlvId = UUID(0, 763)
        val objectsId = UUID(0, 764)
        val externalTargetId = UUID(0, 765)

        val lockedNoCopyId = UUID(10, 761)
        val lockedCopyableId = UUID(10, 762)
        val unlockedNoCopyId = UUID(10, 763)
        val shortcutToLockedNoCopyId = UUID(10, 764)
        val symlinkedNoCopyId = UUID(10, 765)
        val folderSymlinkId = UUID(10, 766)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, rlvRootId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedRlvId, rlvRootId, "Unlocked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(objectsId, MockGrid.INV_ROOT, "Objects", typeDefault = 6),
                MockGrid.MockInventoryFolderSpec(externalTargetId, MockGrid.INV_ROOT, "ExternalTarget", typeDefault = -1),
            )
            extraFolderItems[rlvRootId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = folderSymlinkId,
                    parentId = rlvRootId,
                    name = "LinkedLocked",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 0,
                    assetId = externalTargetId,
                ),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = lockedNoCopyId,
                    parentId = lockedId,
                    name = "Locked NoCopy Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 761),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = lockedCopyableId,
                    parentId = lockedId,
                    name = "Locked Copyable Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 762),
                ),
            )
            extraFolderItems[unlockedRlvId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = unlockedNoCopyId,
                    parentId = unlockedRlvId,
                    name = "Unlocked NoCopy Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 763),
                ),
            )
            extraFolderItems[objectsId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shortcutToLockedNoCopyId,
                    parentId = objectsId,
                    name = "Shortcut To Locked Box",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    assetId = lockedNoCopyId,
                ),
            )
            extraFolderItems[externalTargetId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = symlinkedNoCopyId,
                    parentId = externalTargetId,
                    name = "Symlinked NoCopy Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 765),
                ),
            )
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.RezObject || pkt.messageId == Msg.RezRestoreToWorld) {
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
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-rez-restore-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId, force = true)
                session.fetchInventoryFolder(lockedId, force = true)
                session.fetchInventoryFolder(unlockedRlvId, force = true)
                session.fetchInventoryFolder(objectsId, force = true)
                session.fetchInventoryFolder(externalTargetId, force = true)

                val noCopyMask = InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                val copyMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                session.updateInventoryState { st, _ ->
                    val updatedLocked = st.items[lockedId].orEmpty().map { item ->
                        when (item.id) {
                            lockedNoCopyId -> item.copy(ownerMask = noCopyMask)
                            lockedCopyableId -> item.copy(ownerMask = copyMask)
                            else -> item
                        }
                    }
                    val updatedUnlocked = st.items[unlockedRlvId].orEmpty().map { item ->
                        if (item.id == unlockedNoCopyId) item.copy(ownerMask = noCopyMask) else item
                    }
                    val updatedExternal = st.items[externalTargetId].orEmpty().map { item ->
                        if (item.id == symlinkedNoCopyId) item.copy(ownerMask = noCopyMask) else item
                    }
                    st.copy(
                        items = st.items +
                            (lockedId to updatedLocked) +
                            (unlockedRlvId to updatedUnlocked) +
                            (externalTargetId to updatedExternal),
                    )
                }

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Locked=n,detach:LinkedLocked=n")

                val lockedNoCopy = session.inventory.value.findItem(lockedNoCopyId)!!
                val lockedCopyable = session.inventory.value.findItem(lockedCopyableId)!!
                val unlockedNoCopy = session.inventory.value.findItem(unlockedNoCopyId)!!
                val shortcutToLockedNoCopy = session.inventory.value.findItem(shortcutToLockedNoCopyId)!!
                val symlinkedNoCopy = session.inventory.value.findItem(symlinkedNoCopyId)!!

                // 1. Direct rezInventoryItemResult, AT_LINK shortcut, and AT_LINK_FOLDER-linked no-copy items are blocked.
                val directRezRes = session.rezInventoryItemResult(lockedNoCopy)
                assertTrue("Expected BlockedByRlva for locked no-copy rez, got $directRezRes", directRezRes is OutfitActionResult.BlockedByRlva)
                val shortcutRezRes = session.rezInventoryItemResult(shortcutToLockedNoCopy)
                assertTrue("Expected BlockedByRlva for AT_LINK to locked no-copy rez, got $shortcutRezRes", shortcutRezRes is OutfitActionResult.BlockedByRlva)
                val symlinkedRezRes = session.rezInventoryItemResult(symlinkedNoCopy)
                assertTrue("Expected BlockedByRlva for AT_LINK_FOLDER locked no-copy rez, got $symlinkedRezRes", symlinkedRezRes is OutfitActionResult.BlockedByRlva)

                // 2. Throwing rezInventoryItem also blocks without sending RezObject.
                try {
                    val _ = session.rezInventoryItem(lockedNoCopy)
                    fail("Expected IllegalArgumentException for locked no-copy rezInventoryItem")
                } catch (e: IllegalArgumentException) {
                    assertTrue("Expected 'rezzed' in error message: ${e.message}", e.message.orEmpty().contains("rezzed"))
                }

                // 3. Single restoreInventoryItemToWorldResult blocks even with allowNoCopyOverride = true.
                val restoreSingleRes = session.restoreInventoryItemToWorldResult(lockedNoCopy, allowNoCopyOverride = true)
                assertTrue("Expected BlockedByRlva for restore-to-world, got $restoreSingleRes", restoreSingleRes is OutfitActionResult.BlockedByRlva)

                yield()
                assertTrue("No RezObject or RezRestoreToWorld packets may be sent for blocked items: ${sentPackets.value}", sentPackets.value.isEmpty())
                assertTrue(
                    "Expected RlvaInventoryRestricted notice, got ${notices.value}",
                    notices.value.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaInventoryRestricted },
                )

                // 4. Batch restoreInventoryItemsToWorldResult blocks locked no-copy item as BlockedByRlva while unlocked and copyable items proceed.
                val batchRes = session.restoreInventoryItemsToWorldResult(
                    items = listOf(lockedNoCopy, lockedCopyable, unlockedNoCopy),
                    allowNoCopyOverride = true,
                )
                assertEquals(2, batchRes.succeeded)
                assertEquals(1, batchRes.failed)
                assertEquals(setOf(lockedNoCopyId), batchRes.failedIds)
                assertEquals(1, batchRes.outfitFailures.size)
                assertTrue(
                    "Expected BlockedByRlva failure in batch result, got ${batchRes.outfitFailures}",
                    batchRes.outfitFailures.single() is OutfitActionResult.BlockedByRlva,
                )
                val _ = withTimeout(2_000L) {
                    sentPackets.first { pkts -> pkts.count { it == Msg.RezRestoreToWorld } == 2 }
                }

                // 5. Copyable item in locked #RLV folder still rezzes normally.
                val copyableRezRes = session.rezInventoryItemResult(lockedCopyable)
                assertTrue("Expected Success for copyable item in locked folder, got $copyableRezRes", copyableRezRes is OutfitActionResult.Success)
                val _ = withTimeout(2_000L) {
                    sentPackets.first { pkts -> pkts.count { it == Msg.RezObject } == 1 }
                }

                // 6. Disabling RLVa allows rezzing the previously locked no-copy item.
                session.setRlvaEnabled(false)
                val disabledRezRes = session.rezInventoryItemResult(lockedNoCopy)
                assertTrue("Expected Success when RLVa is disabled, got $disabledRezRes", disabledRezRes is OutfitActionResult.Success)
                val _ = withTimeout(2_000L) {
                    sentPackets.first { pkts -> pkts.count { it == Msg.RezObject } == 2 }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `copyInventoryToTask blocks no-copy items in direct and symlinked locked RLV folders without sending UDP packets or refreshing source folders`() = runBlocking {
        val sentPackets = MutableStateFlow<List<Int>>(emptyList())
        val rlvRootId = UUID(0, 771)
        val lockedId = UUID(0, 772)
        val unlockedRlvId = UUID(0, 773)
        val externalTargetId = UUID(0, 774)

        val lockedNoCopyId = UUID(10, 771)
        val lockedCopyableId = UUID(10, 772)
        val unlockedNoCopyId = UUID(10, 773)
        val symlinkedNoCopyId = UUID(10, 774)
        val folderSymlinkId = UUID(10, 775)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, rlvRootId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedRlvId, rlvRootId, "Unlocked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(externalTargetId, MockGrid.INV_ROOT, "ExternalTarget", typeDefault = -1),
            )
            extraFolderItems[rlvRootId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = folderSymlinkId,
                    parentId = rlvRootId,
                    name = "LinkedLocked",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 0,
                    assetId = externalTargetId,
                ),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = lockedNoCopyId,
                    parentId = lockedId,
                    name = "Locked NoCopy Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 771),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = lockedCopyableId,
                    parentId = lockedId,
                    name = "Locked Copyable Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 772),
                ),
            )
            extraFolderItems[unlockedRlvId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = unlockedNoCopyId,
                    parentId = unlockedRlvId,
                    name = "Unlocked NoCopy Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 773),
                ),
            )
            extraFolderItems[externalTargetId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = symlinkedNoCopyId,
                    parentId = externalTargetId,
                    name = "Symlinked NoCopy Box",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 774),
                ),
            )
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.UpdateTaskInventory) {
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
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-task-drop-test"),
                )
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId, force = true)
                session.fetchInventoryFolder(lockedId, force = true)
                session.fetchInventoryFolder(unlockedRlvId, force = true)
                session.fetchInventoryFolder(externalTargetId, force = true)

                val selfId = session.selfId!!
                val primId = UUID(99, 771)
                val primLocalId = 9771L
                session.scene.putForTest(SimObject(localId = primLocalId, fullId = primId, ownerId = selfId))
                session.objectPropertiesBacking[primId] = ObjectPropertiesInfo(
                    objectId = primId,
                    name = "Owned Prim",
                    ownerId = selfId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val noCopyMask = InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                val copyMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                session.updateInventoryState { st, _ ->
                    val updatedLocked = st.items[lockedId].orEmpty().map { item ->
                        when (item.id) {
                            lockedNoCopyId -> item.copy(ownerMask = noCopyMask)
                            lockedCopyableId -> item.copy(ownerMask = copyMask)
                            else -> item
                        }
                    }
                    val updatedUnlocked = st.items[unlockedRlvId].orEmpty().map { item ->
                        if (item.id == unlockedNoCopyId) item.copy(ownerMask = noCopyMask) else item
                    }
                    val updatedExternal = st.items[externalTargetId].orEmpty().map { item ->
                        if (item.id == symlinkedNoCopyId) item.copy(ownerMask = noCopyMask) else item
                    }
                    st.copy(
                        items = st.items +
                            (lockedId to updatedLocked) +
                            (unlockedRlvId to updatedUnlocked) +
                            (externalTargetId to updatedExternal),
                    )
                }

                // Lock folders without activating @edit=n or @rez=n.
                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Locked=n,detach:LinkedLocked=n")

                val lockedNoCopy = session.inventory.value.findItem(lockedNoCopyId)!!
                val lockedCopyable = session.inventory.value.findItem(lockedCopyableId)!!
                val unlockedNoCopy = session.inventory.value.findItem(unlockedNoCopyId)!!
                val symlinkedNoCopy = session.inventory.value.findItem(symlinkedNoCopyId)!!

                // 1. Direct InventoryRlvaGuard.canDropItemToTask decisions.
                val directDecision = session.inventoryRlvaGuard.canDropItemToTask(session.inventory.value, lockedNoCopyId, lockedNoCopy)
                assertTrue("Expected Blocked for direct locked no-copy item, got $directDecision", directDecision is InventoryRlvaGuard.Decision.Blocked)
                assertTrue(
                    "Expected 'added to an object' in reason: ${(directDecision as InventoryRlvaGuard.Decision.Blocked).reason}",
                    directDecision.reason.contains("added to an object"),
                )
                val symlinkDecision = session.inventoryRlvaGuard.canDropItemToTask(session.inventory.value, symlinkedNoCopyId, symlinkedNoCopy)
                assertTrue("Expected Blocked for symlinked locked no-copy item, got $symlinkDecision", symlinkDecision is InventoryRlvaGuard.Decision.Blocked)
                assertTrue(session.inventoryRlvaGuard.canDropItemToTask(session.inventory.value, lockedCopyableId, lockedCopyable).isAllowed)
                assertTrue(session.inventoryRlvaGuard.canDropItemToTask(session.inventory.value, unlockedNoCopyId, unlockedNoCopy).isAllowed)

                // 2. Direct and AT_LINK_FOLDER-symlinked locked no-copy drops throw InventoryGuardException and send zero packets.
                try {
                    session.copyInventoryToTask(primLocalId, lockedNoCopy)
                    fail("Expected InventoryGuardException for direct locked no-copy task drop")
                } catch (e: InventoryGuardException) {
                    assertEquals(SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
                    assertTrue("Expected 'added to an object' in message: ${e.message}", e.message.orEmpty().contains("added to an object"))
                }
                try {
                    session.copyInventoryToTask(primLocalId, symlinkedNoCopy)
                    fail("Expected InventoryGuardException for symlinked locked no-copy task drop")
                } catch (e: InventoryGuardException) {
                    assertEquals(SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
                    assertTrue("Expected 'added to an object' in message: ${e.message}", e.message.orEmpty().contains("added to an object"))
                }

                yield()
                assertTrue("No UpdateTaskInventory packets may be sent for blocked drops: ${sentPackets.value}", sentPackets.value.isEmpty())
                assertTrue("Blocked direct folder must not be marked stale", lockedId in session.inventory.value.loaded)
                assertTrue("Blocked symlinked folder must not be marked stale", externalTargetId in session.inventory.value.loaded)
                assertTrue("No source folder refresh job may be scheduled for blocked drops", session.taskDropFolderRefreshJobs.isEmpty())
                val restrictedNotices = notices.value
                    .filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason == SessionNoticeReason.RlvaInventoryRestricted }
                assertEquals("Expected two RlvaInventoryRestricted notices", 2, restrictedNotices.size)

                // 3. Copyable item in locked #RLV folder and no-copy item in unlocked #RLV folder still drop normally.
                session.copyInventoryToTask(primLocalId, lockedCopyable)
                session.copyInventoryToTask(primLocalId, unlockedNoCopy)
                val _ = withTimeout(2_000L) {
                    sentPackets.first { pkts -> pkts.count { it == Msg.UpdateTaskInventory } == 2 }
                }

                // 4. Disabling RLVa allows dropping the previously locked no-copy item.
                session.setRlvaEnabled(false)
                session.copyInventoryToTask(primLocalId, lockedNoCopy)
                val _ = withTimeout(2_000L) {
                    sentPackets.first { pkts -> pkts.count { it == Msg.UpdateTaskInventory } == 3 }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun rezAndRestoreEnforceProtectedFolderAndActivelyWornNoCopyGuardsAcrossAllEntryPoints() = runBlocking {
        val protectedVaultId = UUID(0, 910)
        val objectsId = UUID(0, 911)

        val protectedNoCopyId = UUID(0, 921)
        val protectedCopyableId = UUID(0, 922)
        val linkToProtectedNoCopyId = UUID(0, 923)
        val wornNoCopyId = UUID(0, 924)
        val wornCopyableId = UUID(0, 925)
        val linkToWornNoCopyId = UUID(0, 926)
        val sentPackets = MutableStateFlow<List<Int>>(emptyList())

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(protectedVaultId, MockGrid.INV_ROOT, "Vault", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(objectsId, MockGrid.INV_ROOT, "ExtraObjects", typeDefault = -1),
            )
            extraFolderItems[protectedVaultId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = protectedNoCopyId,
                    parentId = protectedVaultId,
                    name = "Protected Relic",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(13, 921),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = protectedCopyableId,
                    parentId = protectedVaultId,
                    name = "Protected Copyable Crate",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(13, 922),
                ),
            )
            extraFolderItems[objectsId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = linkToProtectedNoCopyId,
                    parentId = objectsId,
                    name = "Link To Protected Relic",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    assetId = protectedNoCopyId,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = wornNoCopyId,
                    parentId = objectsId,
                    name = "Worn NoCopy HUD",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(13, 924),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = wornCopyableId,
                    parentId = objectsId,
                    name = "Worn Copyable HUD",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(13, 925),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = linkToWornNoCopyId,
                    parentId = objectsId,
                    name = "Link To Worn HUD",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    assetId = wornNoCopyId,
                ),
            )
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.RezObject || pkt.messageId == Msg.RezRestoreToWorld) {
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
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rez-departure-guards-test"),
                )
                session.connect(login)
                session.fetchInventoryFolder(protectedVaultId, force = true)
                session.fetchInventoryFolder(objectsId, force = true)
                session.setUserProtectedFolderIds(setOf(protectedVaultId))

                val noCopyMask = InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                val copyMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                session.updateInventoryState { st, _ ->
                    st.copy(
                        items = st.items +
                            (
                                protectedVaultId to st.items[protectedVaultId].orEmpty().map { item ->
                                    when (item.id) {
                                        protectedNoCopyId -> item.copy(ownerMask = noCopyMask)
                                        protectedCopyableId -> item.copy(ownerMask = copyMask)
                                        else -> item
                                    }
                                }
                                ) +
                            (
                                objectsId to st.items[objectsId].orEmpty().map { item ->
                                    when (item.id) {
                                        wornNoCopyId -> item.copy(ownerMask = noCopyMask)
                                        wornCopyableId -> item.copy(ownerMask = copyMask)
                                        else -> item
                                    }
                                }
                                ),
                    )
                }
                session.attachmentStateReconciler.recordAttach(
                    listOf(wornNoCopyId, wornCopyableId),
                    attachmentPt = 2,
                )

                val protectedNoCopy = session.inventory.value.findItem(protectedNoCopyId)!!
                val protectedCopyable = session.inventory.value.findItem(protectedCopyableId)!!
                val linkToProtectedNoCopy = session.inventory.value.findItem(linkToProtectedNoCopyId)!!
                val wornNoCopy = session.inventory.value.findItem(wornNoCopyId)!!
                val wornCopyable = session.inventory.value.findItem(wornCopyableId)!!
                val linkToWornNoCopy = session.inventory.value.findItem(linkToWornNoCopyId)!!

                // 1. rezInventoryItemResult blocks direct and linked protected/worn no-copy items
                assertTrue(session.rezInventoryItemResult(protectedNoCopy) is OutfitActionResult.Failed)
                assertTrue(session.rezInventoryItemResult(linkToProtectedNoCopy) is OutfitActionResult.Failed)
                assertTrue(session.rezInventoryItemResult(wornNoCopy) is OutfitActionResult.Failed)
                assertTrue(session.rezInventoryItemResult(linkToWornNoCopy) is OutfitActionResult.Failed)

                // 2. rezInventoryItem throws without sending RezObject
                for (blockedItem in listOf(protectedNoCopy, wornNoCopy)) {
                    try {
                        val _ = session.rezInventoryItem(blockedItem)
                        fail("Expected IllegalArgumentException for ${blockedItem.name}")
                    } catch (_: IllegalArgumentException) {
                        // expected
                    }
                }

                // 3. restoreInventoryItemToWorldResult blocks even with allowNoCopyOverride = true
                assertTrue(
                    session.restoreInventoryItemToWorldResult(protectedNoCopy, allowNoCopyOverride = true) is OutfitActionResult.Failed,
                )
                assertTrue(
                    session.restoreInventoryItemToWorldResult(wornNoCopy, allowNoCopyOverride = true) is OutfitActionResult.Failed,
                )

                yield()
                assertTrue(
                    "No RezObject or RezRestoreToWorld packets may be sent for blocked items: ${sentPackets.value}",
                    sentPackets.value.isEmpty(),
                )
                assertTrue(
                    "Expected ItemInsideProtectedFolder notice, got ${notices.value}",
                    notices.value.any {
                        (it as? ViewerNotice.Error)?.typedReason ==
                            SessionNoticeReason.ItemInsideProtectedFolder("Protected Relic", "Vault")
                    },
                )
                assertTrue(
                    "Expected WornItemCannotRez notice, got ${notices.value}",
                    notices.value.any {
                        (it as? ViewerNotice.Error)?.typedReason ==
                            SessionNoticeReason.WornItemCannotRez("Worn NoCopy HUD")
                    },
                )

                // 4. Batch restoreInventoryItemsToWorldResult skips blocked items cleanly while restoring copyable items
                val batchRes = session.restoreInventoryItemsToWorldResult(
                    items = listOf(protectedNoCopy, protectedCopyable, wornNoCopy, wornCopyable),
                    allowNoCopyOverride = true,
                )
                assertEquals(2, batchRes.succeeded)
                assertEquals(2, batchRes.failed)
                assertEquals(setOf(protectedNoCopyId, wornNoCopyId), batchRes.failedIds)
                assertEquals(2, batchRes.outfitFailures.size)
                assertTrue(batchRes.outfitFailures.all { it is OutfitActionResult.Failed })
                val _ = withTimeout(2_000L) {
                    sentPackets.first { pkts -> pkts.count { it == Msg.RezRestoreToWorld } == 2 }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `direct InventoryRepository thumbnail mutations are blocked by RlvaInventoryMutationGate and exempt COF`() = runBlocking {
        val rootId = UUID(0, 801)
        val rlvRootId = UUID(0, 802)
        val parentId = UUID(0, 803)
        val lockedId = UUID(0, 804)
        val unlockedId = UUID(0, 805)
        val cofId = UUID(0, 806)

        val lockedItemId = UUID(1, 801)
        val unlockedItemId = UUID(1, 802)
        val cofLinkId = UUID(1, 803)
        val thumbId = UUID(2, 801)

        val lockedItem = InventoryItem(
            id = lockedItemId,
            parentId = lockedId,
            name = "Collar",
            assetType = 6,
            invType = 6,
            description = "Locked collar",
            assetId = UUID(3, 801),
        )
        val unlockedItem = InventoryItem(
            id = unlockedItemId,
            parentId = unlockedId,
            name = "Hat",
            assetType = 6,
            invType = 6,
            description = "Unlocked hat",
            assetId = UUID(3, 802),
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
        val _ = rlva.processCommand(UUID.randomUUID(), "Collar", "@detach:Outfits/Locked=n")

        val aisCalls = ArrayList<String>()
        val aisStub = object : app.linkpoint.core.inventory.AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateCategoryThumbnailWithVersions(
                folderId: String,
                thumbnailId: UUID?,
            ): app.linkpoint.core.inventory.AisMutationResult<String> {
                val _ = aisCalls.add("cat:$folderId")
                return app.linkpoint.core.inventory.AisMutationResult(value = folderId, categoryVersions = emptyMap(), usedAis = true)
            }
            override suspend fun updateItemThumbnailWithVersions(
                itemId: String,
                thumbnailId: UUID?,
            ): app.linkpoint.core.inventory.AisMutationResult<String> {
                val _ = aisCalls.add("item:$itemId")
                return app.linkpoint.core.inventory.AisMutationResult(value = itemId, categoryVersions = emptyMap(), usedAis = true)
            }
        }

        val blockedReasons = ArrayList<InventoryRlvaGuard.Decision.Blocked>()
        val gate = RlvaInventoryMutationGate(
            guard = InventoryRlvaGuard(rlva),
            inventoryProvider = { inv },
            onBlocked = { blockedReasons += it },
        )
        val repo = InventoryRepository(
            aisClient = aisStub,
            udpDataSource = UdpInventoryDataSource(packetSender = RecordingUdpSender()),
            mutationGate = gate,
        )

        assertGuardBlocks("updateCategoryThumbnail on locked folder") {
            val _ = repo.updateCategoryThumbnail(lockedId.toString(), thumbId)
        }
        assertGuardBlocks("updateCategoryThumbnail on ancestor of locked folder") {
            val _ = repo.updateCategoryThumbnail(parentId.toString(), thumbId)
        }
        assertGuardBlocks("updateItemThumbnail on locked item") {
            val _ = repo.updateItemThumbnail(lockedItemId.toString(), thumbId)
        }
        assertTrue("No AISv3 thumbnail calls should be dispatched when blocked: $aisCalls", aisCalls.isEmpty())
        assertEquals(3, blockedReasons.size)

        // Unlocked and COF targets proceed.
        assertTrue(repo.updateCategoryThumbnail(unlockedId.toString(), thumbId).usedAis)
        assertTrue(repo.updateItemThumbnail(unlockedItemId.toString(), thumbId).usedAis)
        assertTrue(repo.updateCategoryThumbnail(cofId.toString(), thumbId).usedAis)
        assertTrue(repo.updateItemThumbnail(cofLinkId.toString(), thumbId).usedAis)
        assertEquals(
            listOf("cat:$unlockedId", "item:$unlockedItemId", "cat:$cofId", "item:$cofLinkId"),
            aisCalls,
        )

        // Disabling RLVa turns thumbnail gate checks into a no-op.
        rlva.enabled = false
        assertTrue(repo.updateCategoryThumbnail(lockedId.toString(), thumbId).usedAis)
        assertTrue(repo.updateItemThumbnail(lockedItemId.toString(), thumbId).usedAis)
        assertTrue("cat:$lockedId" in aisCalls)
        assertTrue("item:$lockedItemId" in aisCalls)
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
