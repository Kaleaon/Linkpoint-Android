package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.InventoryCreationKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.tools.GestureAsset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class CreationDestinationValidatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `all creation and upload handlers reject RLVa-locked destinations before network or synthetic writes`() = runBlocking {
        val createPackets = MutableStateFlow<List<Int>>(emptyList())
        val uploadPostUrls = CopyOnWriteArrayList<String>()

        val rlvRootId = UUID(0, 7101)
        val lockedParentId = UUID(0, 7102)
        val lockedFolderId = UUID(0, 7103)
        val unlockedFolderId = UUID(0, 7104)
        val landmarksFolderId = UUID(0, 7105)
        val favoritesFolderId = UUID(0, 7106)

        val landmarksSymlinkId = UUID(1, 7105)
        val favoritesSymlinkId = UUID(1, 7106)
        val texturesSymlinkId = UUID(1, 7107)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedParentId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedFolderId, lockedParentId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedFolderId, MockGrid.INV_ROOT, "Unlocked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(landmarksFolderId, MockGrid.INV_ROOT, "Landmarks", typeDefault = ViewerSession.FT_LANDMARK),
                MockGrid.MockInventoryFolderSpec(favoritesFolderId, MockGrid.INV_ROOT, "Favorites", typeDefault = ViewerSession.FT_FAVORITES),
            )
            // Folder symlinks inside #RLV/Outfits/Locked pointing to default system folders so we can
            // verify default-folder and Favorites-folder RLVa lock enforcement as well.
            extraFolderItems[lockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = landmarksSymlinkId,
                    parentId = lockedFolderId,
                    name = "LandmarksAlias",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 0,
                    assetId = landmarksFolderId,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = favoritesSymlinkId,
                    parentId = lockedFolderId,
                    name = "FavoritesAlias",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 0,
                    assetId = favoritesFolderId,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = texturesSymlinkId,
                    parentId = lockedFolderId,
                    name = "TexturesAlias",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 0,
                    assetId = MockGrid.INV_TEXTURES,
                ),
            )
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.CreateInventoryItem || pkt.messageId == Msg.CreateLandmarkForEvent) {
                    createPackets.update { it + pkt.messageId }
                }
            }
        }.start().use { grid ->
            val baseHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val trackingHttp = object : Http by baseHttp {
                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    if (
                        url.contains("NewFileAgentInventory") ||
                        url.contains("MeshUploadFlag") ||
                        url.contains("UpdateMaterialAgentInventory") ||
                        url.contains("UpdateGestureAgentInventory")
                    ) {
                        uploadPostUrls += url
                    }
                    return baseHttp.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
                }
            }
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(trackingHttp, scope)
            val notices = mutableListOf<ViewerNotice>()
            val noticeJob = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { notices += it }
            }
            try {
                val login = LoginClient.login(
                    baseHttp,
                    LoginRequest(
                        Grid("mock", "Mock", grid.loginUrl),
                        "Test Resident",
                        "pw",
                        deviceId = "creation-dest-validator-test",
                    ),
                )
                session.connect(login)
                session.setRlvaEnabled(true)

                // Hydrate #RLV and the locked folder so folder symlinks are indexed by rlvSharedFolderIndex.
                session.fetchInventoryFolder(rlvRootId, force = true)
                session.fetchInventoryFolder(lockedParentId, force = true)
                session.fetchInventoryFolder(lockedFolderId, force = true)
                session.fetchInventoryFolder(unlockedFolderId, force = true)

                // Advertise upload/material capabilities so blocked calls would otherwise attempt HTTP/UDP.
                val baseCaps = session._capabilities.value
                session._capabilities.value = baseCaps + mapOf(
                    "NewFileAgentInventory" to "http://127.0.0.1:9/cap/NewFileAgentInventory",
                    "MeshUploadFlag" to "http://127.0.0.1:9/cap/MeshUploadFlag",
                    "UpdateMaterialAgentInventory" to "http://127.0.0.1:9/cap/UpdateMaterialAgentInventory",
                    "UpdateGestureAgentInventory" to "http://127.0.0.1:9/cap/UpdateGestureAgentInventory",
                )

                val collarId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@detachall:Outfits/Locked=n")

                suspend fun assertRlvaBlocked(expectedPathFragment: String, block: suspend () -> Unit) {
                    val noticeCountBefore = notices.size
                    try {
                        block()
                        fail("Expected InventoryGuardException for locked path $expectedPathFragment")
                    } catch (e: InventoryGuardException) {
                        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
                        assertTrue(
                            "Expected exception message to reference $expectedPathFragment, got: ${e.message}",
                            e.message.orEmpty().contains(expectedPathFragment),
                        )
                    }
                    val newErrors = notices.drop(noticeCountBefore).filterIsInstance<ViewerNotice.Error>()
                    assertTrue(
                        "Expected ViewerNotice.Error with RlvaInventoryRestricted referencing $expectedPathFragment, got $newErrors",
                        newErrors.any {
                            it.typedReason == SessionNoticeReason.RlvaInventoryRestricted &&
                                it.text.contains(expectedPathFragment)
                        },
                    )
                }

                // 1. Gesture creation in locked #RLV folder
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.createGestureAsync(lockedFolderId, "Locked Gesture", GestureAsset())
                }

                // 2. PBR material creation in locked #RLV folder (also verified when capability is missing:
                //    validator must run before requireUpdateMaterialCapability)
                session._capabilities.value = session._capabilities.value - "UpdateMaterialAgentInventory"
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.createMaterialAsync(lockedFolderId, "Locked Material", GltfMaterial())
                }
                session._capabilities.value = session._capabilities.value + (
                    "UpdateMaterialAgentInventory" to "http://127.0.0.1:9/cap/UpdateMaterialAgentInventory"
                    )

                // 3. Landmark creation: explicit locked #RLV folder
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.createLandmarkHere(customName = "Locked Explicit LM", targetFolderId = lockedFolderId)
                }

                // 4. Landmark creation: default Landmarks folder (locked via #RLV/Outfits/Locked/LandmarksAlias)
                assertRlvaBlocked("#RLV/Outfits/Locked/LandmarksAlias") {
                    val _ = session.createLandmarkHere(customName = "Locked Default LM")
                }

                // 5. Landmark creation: unlocked target folder + addToFavorites when Favorites is locked
                assertRlvaBlocked("#RLV/Outfits/Locked/FavoritesAlias") {
                    val _ = session.createLandmarkHere(
                        customName = "Locked Fav LM",
                        addToFavorites = true,
                        targetFolderId = unlockedFolderId,
                    )
                }
                assertTrue(
                    "No synthetic landmark should be added to unlocked target when Favorites is locked",
                    session.inventory.value.items[unlockedFolderId].orEmpty().isEmpty(),
                )
                assertTrue(
                    "No synthetic landmark should be added to Favorites when Favorites is locked",
                    session.inventory.value.items[favoritesFolderId].orEmpty().isEmpty(),
                )
                assertTrue(
                    "No pending creations should be registered for blocked landmarks",
                    session.pendingCreations.isEmpty(),
                )

                // 6. Asset upload quote: explicit locked #RLV folder via NewFileAgentInventory
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.requestAssetUploadQuote(
                        assetType = "texture",
                        inventoryType = "texture",
                        assetTypeCode = 0,
                        invTypeCode = 0,
                        typeDefaultFolder = 0,
                        name = "Locked Texture",
                        targetFolderId = lockedFolderId,
                    )
                }

                // 7. Asset upload quote: explicit locked #RLV folder via MeshUploadFlag fallback
                session._capabilities.value = session._capabilities.value - "NewFileAgentInventory"
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.requestAssetUploadQuote(
                        assetType = "mesh",
                        inventoryType = "object",
                        assetTypeCode = 49,
                        invTypeCode = 6,
                        typeDefaultFolder = 6,
                        name = "Locked Mesh",
                        targetFolderId = lockedFolderId,
                    )
                }
                session._capabilities.value = session._capabilities.value + (
                    "NewFileAgentInventory" to "http://127.0.0.1:9/cap/NewFileAgentInventory"
                    )

                // 8. Asset upload quote: default Textures folder locked via #RLV symlink
                assertRlvaBlocked("#RLV/Outfits/Locked/TexturesAlias") {
                    val _ = session.requestAssetUploadQuote(
                        assetType = "texture",
                        inventoryType = "texture",
                        assetTypeCode = 0,
                        invTypeCode = 0,
                        typeDefaultFolder = 0,
                        name = "Default Folder Locked Texture",
                    )
                }

                // 9. Notecard, script, and wearable creation in locked #RLV folder
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.createNotecardAsync(lockedFolderId, "Locked Note")
                }
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.createScriptAsync(lockedFolderId, "Locked Script")
                }
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.createWearableAsync(WearableType.SHIRT, folderId = lockedFolderId, name = "Locked Shirt")
                }

                // 10. Event landmark creation: explicit locked #RLV folder and symlink-locked default Landmarks folder
                assertRlvaBlocked("#RLV/Outfits/Locked") {
                    val _ = session.createLandmarkForEvent(
                        eventId = 4242L,
                        name = "Locked Explicit Event LM",
                        targetFolderId = lockedFolderId,
                    )
                }
                assertRlvaBlocked("#RLV/Outfits/Locked/LandmarksAlias") {
                    val _ = session.createLandmarkForEvent(
                        eventId = 4243L,
                        name = "Locked Default Event LM",
                    )
                }

                // Verify zero network traffic and zero synthetic pending creations across all blocked calls
                assertTrue(
                    "Expected zero CreateInventoryItem or CreateLandmarkForEvent packets for blocked calls, saw ${createPackets.value}",
                    createPackets.value.isEmpty(),
                )
                assertTrue(
                    "Expected zero upload/authoring HTTP POSTs for blocked calls, saw $uploadPostUrls",
                    uploadPostUrls.isEmpty(),
                )
                assertTrue(
                    "Expected zero pending creations after all blocked calls, saw ${session.pendingCreations}",
                    session.pendingCreations.isEmpty(),
                )

                // 11. Control: creating landmarks in an unlocked personal folder succeeds while RLVa lock is active
                val createdLmId = session.createLandmarkHere(
                    customName = "Unlocked Spot",
                    addToFavorites = false,
                    targetFolderId = unlockedFolderId,
                )
                assertNotNull("Unlocked personal folder should allow landmark creation", createdLmId)
                assertTrue(
                    "Expected synthetic landmark in unlocked folder",
                    session.inventory.value.items[unlockedFolderId].orEmpty().any { it.name == "Unlocked Spot" },
                )
                assertTrue(
                    "Unlocked personal folder should allow event landmark creation",
                    session.createLandmarkForEvent(
                        eventId = 4244L,
                        name = "Unlocked Event Spot",
                        targetFolderId = unlockedFolderId,
                    ),
                )
                val observedPackets = withTimeout(5_000L) {
                    createPackets.first { Msg.CreateLandmarkForEvent in it }
                }
                assertTrue(
                    "Expected CreateLandmarkForEvent packet for unlocked folder",
                    Msg.CreateLandmarkForEvent in observedPackets,
                )
            } finally {
                noticeJob.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `createLandmarkForEvent rejects Library Trash and Current Outfit without sending packets`() = runBlocking {
        val landmarkPackets = MutableStateFlow<List<Int>>(emptyList())
        val unlockedFolderId = UUID(0, 7201)
        val libraryRootId = UUID(0, 7202)
        val libraryChildId = UUID(0, 7203)
        val trashFolderId = UUID(0, 7204)
        val cofFolderId = UUID(0, 7205)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(unlockedFolderId, MockGrid.INV_ROOT, "Event Landmarks", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(trashFolderId, MockGrid.INV_ROOT, "Trash", typeDefault = 14),
                MockGrid.MockInventoryFolderSpec(cofFolderId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = ViewerSession.FT_CURRENT_OUTFIT),
            )
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.CreateLandmarkForEvent) {
                    landmarkPackets.update { it + pkt.messageId }
                }
            }
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = mutableListOf<ViewerNotice>()
            val noticeJob = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { notices += it }
            }
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(
                        Grid("mock", "Mock", grid.loginUrl),
                        "Test Resident",
                        "pw",
                        deviceId = "creation-dest-event-protected-test",
                    ),
                )
                session.connect(login)

                // Seed a Library root + child folder in inventory state so Library rejection is exercised.
                session._inventory.update { inv ->
                    inv.copy(
                        libraryRootId = libraryRootId,
                        folders = inv.folders + mapOf(
                            libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                            libraryChildId to InventoryFolder(libraryChildId, libraryRootId, "Library Landmarks", ViewerSession.FT_LANDMARK, 1),
                        ),
                    )
                }

                // Invalid eventId still returns false without throwing even when targeting a protected folder.
                assertFalse(session.createLandmarkForEvent(0L, "Invalid Event", trashFolderId))

                fun assertProtectedBlocked(expectedReason: SessionNoticeReason, expectedMessage: String, folderId: UUID) {
                    val noticeCountBefore = notices.size
                    try {
                        val _ = session.createLandmarkForEvent(5150L, "Blocked Event", folderId)
                        fail("Expected IllegalArgumentException for folder $folderId")
                    } catch (e: IllegalArgumentException) {
                        assertEquals(expectedMessage, e.message)
                    }
                    val newErrors = notices.drop(noticeCountBefore).filterIsInstance<ViewerNotice.Error>()
                    assertTrue(
                        "Expected ViewerNotice.Error with reason $expectedReason, got $newErrors",
                        newErrors.any { it.typedReason == expectedReason && it.text == expectedMessage },
                    )
                }

                assertProtectedBlocked(
                    expectedReason = SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.LANDMARK),
                    expectedMessage = "Cannot save landmarks inside the Library.",
                    folderId = libraryChildId,
                )
                assertProtectedBlocked(
                    expectedReason = SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.LANDMARK),
                    expectedMessage = "Cannot save landmarks inside Trash.",
                    folderId = trashFolderId,
                )
                assertProtectedBlocked(
                    expectedReason = SessionNoticeReason.CannotCreateInCurrentOutfit,
                    expectedMessage = "Cannot save landmarks inside Current Outfit.",
                    folderId = cofFolderId,
                )

                assertTrue(
                    "Expected zero CreateLandmarkForEvent packets for protected destinations, saw ${landmarkPackets.value}",
                    landmarkPackets.value.isEmpty(),
                )

                // Control: unlocked personal folder succeeds and sends CreateLandmarkForEvent.
                assertTrue(session.createLandmarkForEvent(5151L, "Allowed Event", unlockedFolderId))
                val observed = withTimeout(5_000L) {
                    landmarkPackets.first { it.isNotEmpty() }
                }
                assertEquals(listOf(Msg.CreateLandmarkForEvent), observed)
            } finally {
                noticeJob.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }
}
