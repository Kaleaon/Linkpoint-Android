package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class WearablesSyncWaitAndNoticeContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000110")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
    private val outfitsId = UUID.fromString("00000000-0000-4000-8000-000000000148")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000114")

    private fun noopHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(500, ByteArray(0))
    }

    private fun buildLogin(
        sim: FakeSim,
        extraFolders: List<InventoryFolder> = emptyList(),
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 202,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Sync",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(outfitsId, rootId, "My Outfits", 48, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ) + extraFolders,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Suppress("UNCHECKED_CAST")
    private fun inventoryFlowOf(session: ViewerSession): MutableStateFlow<InventoryState> {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<InventoryState>
    }

    @Test
    fun awaitWearablesSyncedReturnsFalseImmediatelyWhenDisconnected() = runTest {
        val session = createTestViewerSession(noopHttp(), backgroundScope)
        val synced = session.awaitWearablesSynced(timeoutMs = 5_000L)
        assertFalse("Disconnected session must not hang waiting for wearables sync", synced)
    }

    @Test
    fun awaitWearablesSyncedCompletesWhenServerWearablesUpdateArrives() = runBlocking {
        val sim = FakeSim()
        val sessionScope = CoroutineScope(SupervisorJob())
        val session = createTestViewerSession(noopHttp(), sessionScope)
        try {
            session.connect(buildLogin(sim))
            assertFalse(session.wornWearablesStore.isSyncedFromServer)

            val waiter = async(start = CoroutineStart.UNDISPATCHED) {
                session.awaitWearablesSynced(timeoutMs = 3_000L)
            }
            assertFalse("Waiter must remain suspended before AgentWearablesUpdate arrives", waiter.isCompleted)

            val _ = session.wornWearablesStore.applyServerUpdate(
                serialNum = 1L,
                isCircuitConnected = true,
            ) {
                mapOf(
                    WearableType.SHAPE to listOf(
                        WornWearable(
                            wearableType = WearableType.SHAPE,
                            itemId = UUID.randomUUID(),
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                )
            }
            assertTrue("awaitWearablesSynced must return true once wearablesSynced flips true", waiter.await())
            assertTrue("Subsequent awaitWearablesSynced must return true immediately", session.awaitWearablesSynced(timeoutMs = 0L))
        } finally {
            session.logout()
            sessionScope.cancel()
            sim.close()
        }
    }

    @Test
    fun awaitWearablesSyncedReturnsFalseOnTimeoutWhenNoUpdateArrives() = runBlocking {
        val sim = FakeSim()
        val sessionScope = CoroutineScope(SupervisorJob())
        val session = createTestViewerSession(noopHttp(), sessionScope)
        try {
            session.connect(buildLogin(sim))
            assertFalse(session.wornWearablesStore.isSyncedFromServer)

            val synced = session.awaitWearablesSynced(timeoutMs = 80L)
            assertFalse("awaitWearablesSynced must time out cleanly when no update arrives", synced)
        } finally {
            session.logout()
            sessionScope.cancel()
            sim.close()
        }
    }

    @Test
    fun wearOutfitFolderResultMarksNoticeAlreadyEmittedAccurately() = runBlocking {
        val emptyFolderId = UUID.randomUUID()
        val nonWearableFolderId = UUID.randomUUID()
        val wearableFolderId = UUID.randomUUID()
        val trashedOutfitId = UUID.randomUUID()
        val sim = FakeSim()
        val sessionScope = CoroutineScope(SupervisorJob())
        val session = createTestViewerSession(noopHttp(), sessionScope)
        try {
            // Disconnected NotConnected already emits ViewerNotice.Error.
            val disconnectedRes = session.wearOutfitFolderResult(emptyFolderId, replace = true)
            assertEquals(OutfitActionResult.NotConnected, disconnectedRes)
            assertTrue(disconnectedRes.noticeAlreadyEmitted)

            session.connect(
                buildLogin(
                    sim,
                    extraFolders = listOf(
                        InventoryFolder(emptyFolderId, outfitsId, "Empty Outfit", 47, 1),
                        InventoryFolder(nonWearableFolderId, outfitsId, "Notes Only", 47, 1),
                        InventoryFolder(wearableFolderId, outfitsId, "Unsynced Outfit", 47, 1),
                        InventoryFolder(trashedOutfitId, trashId, "Trashed Outfit", 47, 1),
                    ),
                ),
            )
            val noteItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = nonWearableFolderId,
                name = "ReadMe",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val shirtItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = wearableFolderId,
                name = "Jacket",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
                flags = WearableType.JACKET.code,
            )
            val invFlow = inventoryFlowOf(session)
            invFlow.value = invFlow.value.copy(
                items = invFlow.value.items +
                    (cofId to emptyList()) +
                    (emptyFolderId to emptyList()) +
                    (nonWearableFolderId to listOf(noteItem)) +
                    (wearableFolderId to listOf(shirtItem)) +
                    (trashedOutfitId to listOf(shirtItem.copy(parentId = trashedOutfitId))),
                loaded = invFlow.value.loaded + cofId + emptyFolderId + nonWearableFolderId + wearableFolderId + trashedOutfitId,
            )

            // Unnotified failures must report noticeAlreadyEmitted = false.
            val emptyRes = session.wearOutfitFolderResult(emptyFolderId, replace = true)
            assertTrue(emptyRes is OutfitActionResult.Failed)
            assertFalse("Empty folder failure does not emit a session notice", emptyRes.noticeAlreadyEmitted)

            val nonWearableRes = session.wearOutfitFolderResult(nonWearableFolderId, replace = true)
            assertTrue(nonWearableRes is OutfitActionResult.Failed)
            assertFalse("Non-wearable folder failure does not emit a session notice", nonWearableRes.noticeAlreadyEmitted)

            val unsyncedRes = session.wearOutfitFolderResult(wearableFolderId, replace = true)
            assertTrue(unsyncedRes is OutfitActionResult.Failed)
            assertFalse("Unsynced wearables failure does not emit a session notice", unsyncedRes.noticeAlreadyEmitted)

            // Session-notified failures must report noticeAlreadyEmitted = true while preserving toString().
            val cofRes = session.wearOutfitFolderResult(cofId, replace = true)
            assertTrue(cofRes is OutfitActionResult.Failed)
            assertTrue("COF rejection emits a session notice", cofRes.noticeAlreadyEmitted)
            assertEquals("Failed(reason=${(cofRes as OutfitActionResult.Failed).reason})", cofRes.toString())

            val trashRes = session.wearOutfitFolderResult(trashedOutfitId, replace = true)
            assertTrue(trashRes is OutfitActionResult.Failed)
            assertTrue("Trash rejection emits a session notice", trashRes.noticeAlreadyEmitted)

            session.setRlvaEnabled(true)
            session.rlva.processCommand(UUID.randomUUID(), "Collar", "@addoutfit=n")
            val rlvaRes = session.wearOutfitFolderResult(emptyFolderId, replace = false)
            assertTrue(rlvaRes is OutfitActionResult.BlockedByRlva)
            assertTrue("RLVa rejection emits a session notice", rlvaRes.noticeAlreadyEmitted)
            assertEquals("BlockedByRlva(reason=${(rlvaRes as OutfitActionResult.BlockedByRlva).reason})", rlvaRes.toString())
        } finally {
            session.logout()
            sessionScope.cancel()
            sim.close()
        }
    }

    @Test
    fun postErrorNoticeEmitsExpectedUserErrorOntoSessionNotices() = runTest {
        val session = createTestViewerSession(noopHttp(), backgroundScope)
        val received = async(start = CoroutineStart.UNDISPATCHED) {
            session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
        }
        session.postErrorNotice("Outfit folder is empty")
        val notice = received.await()
        assertEquals("Outfit folder is empty", notice.text)
        assertEquals(SessionNoticeReason.Generic("Outfit folder is empty"), notice.typedReason)
        assertTrue(notice.expectedUserError)
    }
}
