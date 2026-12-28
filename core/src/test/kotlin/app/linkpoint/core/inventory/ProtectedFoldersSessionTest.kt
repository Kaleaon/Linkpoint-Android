package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class ProtectedFoldersSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val bodyPartsId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val lostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val parentCustomId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val protectedChildId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")
    private val siblingCustomId = UUID.fromString("00000000-0000-4000-8000-0000000000cc")
    private val trashedCustomId = UUID.fromString("00000000-0000-4000-8000-0000000000dd")
    private val createdSubfolderId = UUID.fromString("00000000-0000-4000-8000-0000000000ee")

    private fun sampleFolders(): List<InventoryFolder> = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
        InventoryFolder(trashId, rootId, "Trash", 14, 1),
        InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1),
        InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
        InventoryFolder(parentCustomId, bodyPartsId, "Wardrobe", -1, 1),
        InventoryFolder(protectedChildId, parentCustomId, "Mesh Bodies (No-Copy)", -1, 1),
        InventoryFolder(siblingCustomId, rootId, "Temp Stuff", -1, 1),
        InventoryFolder(trashedCustomId, trashId, "Old Folder", -1, 1),
    )

    @Test
    fun inventoryState_distinguishesSystemUserAndDescendantProtection() {
        val state = InventoryState(
            rootId = rootId,
            folders = sampleFolders().associateBy { it.id },
            userProtectedFolderIds = setOf(protectedChildId, bodyPartsId),
        )

        assertTrue(state.isSystemProtectedFolder(rootId))
        assertTrue(state.isSystemProtectedFolder(bodyPartsId))
        assertFalse(state.isUserProtectedFolder(bodyPartsId))

        assertFalse(state.isSystemProtectedFolder(protectedChildId))
        assertTrue(state.isUserProtectedFolder(protectedChildId))
        assertTrue(state.isProtectedFolder(protectedChildId))

        assertFalse(state.isUserProtectedFolder(parentCustomId))
        assertTrue(state.hasProtectedDescendant(parentCustomId))
        assertEquals(protectedChildId, state.firstProtectedDescendant(parentCustomId)?.id)

        assertFalse(state.hasProtectedDescendant(siblingCustomId))
        assertNull(state.firstProtectedDescendant(siblingCustomId))

        assertTrue(state.canToggleUserProtection(protectedChildId))
        assertTrue(state.canToggleUserProtection(siblingCustomId))
        assertFalse(state.canToggleUserProtection(rootId))
        assertFalse(state.canToggleUserProtection(bodyPartsId))
        assertFalse(state.canToggleUserProtection(trashId))
        assertFalse(state.canToggleUserProtection(lostAndFoundId))
        assertFalse(state.canToggleUserProtection(currentOutfitId))
        assertFalse(state.canToggleUserProtection(trashedCustomId))
    }

    @Test
    fun viewerSession_rejectsMutationsOnProtectedFoldersAndAncestors_butAllowsSubfolderCreation(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                override suspend fun request(
                    method: String,
                    url: String,
                    body: ByteArray?,
                    contentType: String?,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == "https://sim.test/seed" -> {
                        val caps = mapOf("InventoryAPIv3" to "https://sim.test/ais")
                        HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                    }

                    url.startsWith("https://sim.test/ais") && method == "POST" -> {
                        val respXml = Llsd.toXml(
                            mapOf(
                                "category_id" to protectedChildId,
                                "_embedded" to mapOf(
                                    "categories" to mapOf(
                                        createdSubfolderId.toString() to mapOf(
                                            "category_id" to createdSubfolderId,
                                            "name" to "Subfolder",
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(200, Llsd.toXml(mapOf("status" to "ok")).toByteArray(Charsets.UTF_8))
                }
            }

            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val noticeJob = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { notices.add(it) }
            }

            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 99,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.test/seed",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootId.toString(),
                    inventorySkeleton = sampleFolders(),
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it.containsKey("InventoryAPIv3") }

                session.setUserProtectedFolderIds(setOf(protectedChildId))
                assertTrue(session.inventory.value.isUserProtectedFolder(protectedChildId))

                // Direct protected folder: rename, move, trash, remove, purge must all fail with typed notice
                val renameErr = runCatching { session.renameInventoryFolderAsync(protectedChildId, "Renamed") }.exceptionOrNull()
                assertTrue(renameErr is IllegalArgumentException)
                assertTrue(
                    notices.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.UserFolderProtected("Mesh Bodies (No-Copy)") },
                )

                val moveErr = runCatching { session.moveInventoryFolderAsync(protectedChildId, siblingCustomId) }.exceptionOrNull()
                assertTrue(moveErr is IllegalArgumentException)

                val trashErr = runCatching { session.trashInventoryFolderAsync(protectedChildId) }.exceptionOrNull()
                assertTrue(trashErr is IllegalArgumentException)

                val deleteErr = runCatching { session.removeInventoryFolderAsync(protectedChildId) }.exceptionOrNull()
                assertTrue(deleteErr is IllegalArgumentException)

                val purgeErr = runCatching { session.purgeInventoryFolderAsync(protectedChildId) }.exceptionOrNull()
                assertTrue(purgeErr is IllegalArgumentException)
                assertTrue(
                    notices.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.UserFolderCannotEmpty("Mesh Bodies (No-Copy)") },
                )

                // Ancestor folder containing protected subfolder: trash and purge must fail with ancestor notice
                val ancestorTrashErr = runCatching { session.trashInventoryFolderAsync(parentCustomId) }.exceptionOrNull()
                assertTrue(ancestorTrashErr is IllegalArgumentException)
                assertTrue(
                    notices.any {
                        (it as? ViewerNotice.Error)?.typedReason ==
                            SessionNoticeReason.AncestorContainsProtectedFolder("Wardrobe", "Mesh Bodies (No-Copy)")
                    },
                )

                val ancestorPurgeErr = runCatching { session.purgeInventoryFolderAsync(parentCustomId) }.exceptionOrNull()
                assertTrue(ancestorPurgeErr is IllegalArgumentException)

                // Bulk trash must reject both directly protected and ancestor folders
                val bulkDirect = session.trashInventoryTargetsBulkAsync(
                    folderIds = listOf(protectedChildId),
                    itemIds = emptyList(),
                )
                assertEquals(0, bulkDirect.succeeded)
                assertEquals(1, bulkDirect.failed)

                val bulkAncestor = session.trashInventoryTargetsBulkAsync(
                    folderIds = listOf(parentCustomId),
                    itemIds = emptyList(),
                )
                assertEquals(0, bulkAncestor.succeeded)
                assertEquals(1, bulkAncestor.failed)

                // Creating a subfolder inside a protected folder MUST still be allowed
                val createdId = session.createInventoryFolderAsync(protectedChildId, "Subfolder")
                assertEquals(createdSubfolderId, createdId)
                assertTrue(createdId in session.inventory.value.folders)

                // Logging out clears user-protected folder state so it never leaks across accounts
                session.logout()
                assertTrue(session.inventory.value.userProtectedFolderIds.isEmpty())
            } finally {
                noticeJob.cancel()
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }
}
