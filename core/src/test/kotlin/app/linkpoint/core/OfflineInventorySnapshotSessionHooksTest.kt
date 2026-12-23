package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class OfflineInventorySnapshotSessionHooksTest {

    private class FailingHttp : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = error("Unexpected network GET while offline: $url")

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = error("Unexpected network POST while offline: $url")
    }

    @Test
    fun fetchNotecardByAssetIdReadsCachedBytesWhenDisconnectedAndInvokesHook() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-nc-cache-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cache = DiskByteCache(dir, initialMaxBytes = 4L * 1024L * 1024L)
            val assetId = UUID.randomUUID()
            val body = "Welcome to Caledon! secondlife://Caledon/128/128/24"
            val rawNotecard = (
                "Linden text version 2\n{\nLLEmbeddedItems version 1\n{\ncount 0\n}\n" +
                    "Text length ${body.toByteArray(Charsets.UTF_8).size}\n$body}\n"
                ).toByteArray(Charsets.UTF_8)
            cache.put("notecard_$assetId", rawNotecard)

            val cachedEvents = mutableListOf<UUID>()
            val session = ViewerSession(
                http = FailingHttp(),
                scope = scope,
                assetDiskCache = cache,
                logoutTimeoutMs = 100L,
                onNotecardCached = { cachedEvents += it },
            )

            val parsed = session.fetchNotecardByAssetId(assetId)
            assertEquals(body, parsed.bodyText)
            assertEquals(listOf(assetId), cachedEvents)

            val (readText, slurls) = session.readNotecard(assetId)
            assertEquals(body, readText)
            assertEquals(1, slurls.size)
            assertEquals("Caledon", slurls.first().region)
            assertEquals(listOf(assetId, assetId), cachedEvents)
        } finally {
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun resetSessionStateInvokesOnBeforeInventoryResetBeforeClearingInventory() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val capturedSnapshots = mutableListOf<InventoryState>()
            val session = ViewerSession(
                http = FailingHttp(),
                scope = scope,
                logoutTimeoutMs = 100L,
                onBeforeInventoryReset = { capturedSnapshots += it },
            )
            val rootId = UUID.randomUUID()
            val folderId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val populated = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    folderId to InventoryFolder(folderId, rootId, "Notecards", 7, 1),
                ),
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(
                            id = itemId,
                            parentId = folderId,
                            name = "Gallery Rules",
                            assetType = 7,
                            invType = 7,
                            description = "Opening night guide",
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                ),
                loaded = setOf(rootId, folderId),
            )
            session._inventory.value = populated

            // Switching grid while disconnected triggers resetSessionState().
            session.setActiveGrid(Grid.ADITI)

            assertEquals(1, capturedSnapshots.size)
            assertEquals(populated.folders.size, capturedSnapshots.first().folders.size)
            assertEquals(1, capturedSnapshots.first().items[folderId]?.size)
            assertTrue(session.inventory.value.folders.isEmpty())
            assertTrue(session.inventory.value.items.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
