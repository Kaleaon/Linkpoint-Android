package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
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

            val cachedEvents = mutableListOf<CachedNotecardEvent>()
            val session = ViewerSession(
                http = FailingHttp(),
                scope = scope,
                assetDiskCache = cache,
                logoutTimeoutMs = 100L,
                onNotecardCached = { cachedEvents += it },
            )

            val parsed = session.fetchNotecardByAssetId(assetId)
            assertEquals(body, parsed.bodyText)
            assertEquals(listOf(assetId), cachedEvents.map { it.assetId })
            assertTrue(cachedEvents.all { it.fromLocalCache })

            val (readText, slurls) = session.readNotecard(assetId)
            assertEquals(body, readText)
            assertEquals(1, slurls.size)
            assertEquals("Caledon", slurls.first().region)
            assertEquals(listOf(assetId, assetId), cachedEvents.map { it.assetId })
            assertTrue(cachedEvents.all { it.fromLocalCache })
        } finally {
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun resetSessionStateInvokesOnBeforeInventoryResetBeforeClearingInventory() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val capturedSnapshots = mutableListOf<InventoryResetSnapshot>()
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
            assertEquals(populated.folders.size, capturedSnapshots.first().inventory.folders.size)
            assertEquals(1, capturedSnapshots.first().inventory.items[folderId]?.size)
            assertNull(capturedSnapshots.first().originScope)
            assertTrue(session.inventory.value.folders.isEmpty())
            assertTrue(session.inventory.value.items.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private fun setConnectedSessionCaps(session: ViewerSession, capsMap: Map<String, String>) {
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.randomUUID())

        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (capsField.get(session) as MutableStateFlow<Map<String, String>>).value = capsMap
    }

    @Test
    fun saveNotecardTextInvokesOnNotecardCachedAfterUpdatingInventory() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-nc-save-hook-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cache = DiskByteCache(dir, initialMaxBytes = 4L * 1024L * 1024L)
            val rootId = UUID.randomUUID()
            val folderId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val oldAssetId = UUID.randomUUID()
            val newAssetId = UUID.randomUUID()
            val step1Url = "https://sim.example.org/notecard/step1"
            val uploaderUrl = "https://sim.example.org/notecard/upload"

            val http = object : Http {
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
                ): HttpResponse = when (url) {
                    step1Url -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "upload", "uploader" to uploaderUrl)).toByteArray(Charsets.UTF_8),
                    )

                    uploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(Charsets.UTF_8),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val cachedEvents = mutableListOf<CachedNotecardEvent>()
            val observedInventoryAssetsAtHookTime = mutableListOf<UUID?>()
            lateinit var session: ViewerSession
            session = ViewerSession(
                http = http,
                scope = scope,
                assetDiskCache = cache,
                logoutTimeoutMs = 100L,
                onNotecardCached = { event ->
                    cachedEvents += event
                    observedInventoryAssetsAtHookTime += session.inventory.value.findItem(itemId)?.assetId
                },
            )
            setConnectedSessionCaps(session, mapOf("UpdateNotecardAgentInventory" to step1Url))

            val item = InventoryItem(
                id = itemId,
                parentId = folderId,
                name = "Gallery Rules",
                assetType = 7,
                invType = 7,
                description = "Opening night guide",
                assetId = oldAssetId,
                baseMask = 0x7FFFFFFFL,
                ownerMask = 0x7FFFFFFFL,
                nextOwnerMask = 0x7FFFFFFFL,
            )
            session._inventory.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    folderId to InventoryFolder(folderId, rootId, "Notecards", 7, 1),
                ),
                items = mapOf(folderId to listOf(item)),
                loaded = setOf(rootId, folderId),
            )

            val savedAssetId = session.saveNotecardText(
                item = item,
                plainText = "Updated gallery rules",
                preserveExistingEmbeddedItems = false,
            )

            assertEquals(newAssetId, savedAssetId)
            assertEquals(listOf(newAssetId), cachedEvents.map { it.assetId })
            assertFalse(cachedEvents.first().fromLocalCache)
            assertEquals(listOf<UUID?>(newAssetId), observedInventoryAssetsAtHookTime)
            assertNotNull(cache.get("notecard_$newAssetId"))
        } finally {
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun saveNotecardTextDoesNotInvokeOnNotecardCachedWhenNewAssetIsNilOrUploadFails() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-nc-save-nohook-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cache = DiskByteCache(dir, initialMaxBytes = 4L * 1024L * 1024L)
            val rootId = UUID.randomUUID()
            val folderId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val oldAssetId = UUID.randomUUID()
            val step1Url = "https://sim.example.org/notecard/step1"
            val uploaderUrl = "https://sim.example.org/notecard/upload"
            var failStep2 = false

            val http = object : Http {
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
                ): HttpResponse = when (url) {
                    step1Url -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "upload", "uploader" to uploaderUrl)).toByteArray(Charsets.UTF_8),
                    )

                    uploaderUrl -> if (failStep2) {
                        HttpResponse(500, ByteArray(0))
                    } else {
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to Messages.NULL_UUID)).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val cachedEvents = mutableListOf<CachedNotecardEvent>()
            val session = ViewerSession(
                http = http,
                scope = scope,
                assetDiskCache = cache,
                logoutTimeoutMs = 100L,
                onNotecardCached = { cachedEvents += it },
            )
            setConnectedSessionCaps(session, mapOf("UpdateNotecardAgentInventory" to step1Url))

            val item = InventoryItem(
                id = itemId,
                parentId = folderId,
                name = "Draft Note",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = oldAssetId,
                baseMask = 0x7FFFFFFFL,
                ownerMask = 0x7FFFFFFFL,
                nextOwnerMask = 0x7FFFFFFFL,
            )
            session._inventory.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    folderId to InventoryFolder(folderId, rootId, "Notecards", 7, 1),
                ),
                items = mapOf(folderId to listOf(item)),
                loaded = setOf(rootId, folderId),
            )

            val nilResult = session.saveNotecardText(
                item = item,
                plainText = "Nil asset response",
                preserveExistingEmbeddedItems = false,
            )
            assertNull(nilResult)
            assertTrue("onNotecardCached must not run when new_asset is nil", cachedEvents.isEmpty())

            failStep2 = true
            try {
                val _ = session.saveNotecardText(
                    item = item,
                    plainText = "Failing upload",
                    preserveExistingEmbeddedItems = false,
                )
                fail("Expected IOException when upload returns HTTP 500")
            } catch (_: IOException) {
                // Expected.
            }
            assertTrue("onNotecardCached must not run when upload throws", cachedEvents.isEmpty())
        } finally {
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun resetSessionStatePassesPinnedOriginScopeBeforeClearingSessionIdentity() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val capturedEvents = mutableListOf<InventoryResetSnapshot>()
            val session = ViewerSession(
                http = FailingHttp(),
                scope = scope,
                logoutTimeoutMs = 100L,
                onBeforeInventoryReset = { capturedEvents += it },
            )
            val agentId = UUID.randomUUID()
            val origin = SessionInventoryScope(
                gridKey = Grid.AGNI.key,
                residentName = "Alice Agni",
                agentId = agentId,
                connectionGeneration = 7L,
            )
            session.inventoryOriginScope = origin
            session.agentIdBacking = agentId
            val rootId = UUID.randomUUID()
            session._inventory.value = InventoryState(
                rootId = rootId,
                folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                loaded = setOf(rootId),
            )

            session.setActiveGrid(Grid.ADITI)

            assertEquals(1, capturedEvents.size)
            assertEquals(origin, capturedEvents.first().originScope)
            assertNull(session.inventoryOriginScope)
            assertTrue(session.inventory.value.folders.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun inFlightReadAndFetchNotecardDropCachePutAndCallbackAfterSessionChange() = runBlocking {
        val dirA = Files.createTempDirectory("linkpoint-nc-inflight-a").toFile()
        val dirB = Files.createTempDirectory("linkpoint-nc-inflight-b").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cache = DiskByteCache(dirA, initialMaxBytes = 4L * 1024L * 1024L)
            val assetA = UUID.randomUUID()
            val assetB = UUID.randomUUID()
            val body = "In-flight notecard body"
            val rawNotecard = (
                "Linden text version 2\n{\nLLEmbeddedItems version 1\n{\ncount 0\n}\n" +
                    "Text length ${body.toByteArray(Charsets.UTF_8).size}\n$body}\n"
                ).toByteArray(Charsets.UTF_8)

            lateinit var session: ViewerSession
            var onGetIntercept: (() -> Unit)? = null
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    onGetIntercept?.invoke()
                    return HttpResponse(200, rawNotecard)
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val cachedEvents = mutableListOf<CachedNotecardEvent>()
            session = ViewerSession(
                http = http,
                scope = scope,
                assetDiskCache = cache,
                logoutTimeoutMs = 100L,
                onNotecardCached = { cachedEvents += it },
            )
            val agentId = UUID.randomUUID()
            session.agentIdBacking = agentId
            session.inventoryOriginScope = SessionInventoryScope(
                gridKey = Grid.AGNI.key,
                residentName = "Alice Agni",
                agentId = agentId,
                connectionGeneration = session.groupNoticeDigestConnectionGeneration.get(),
            )
            setConnectedSessionCaps(session, mapOf("ViewerAsset" to "https://sim.example.org/viewer-asset"))

            // Case 1: Session disconnects & increments connection generation mid-readNotecard.
            onGetIntercept = {
                val _ = session.groupNoticeDigestConnectionGeneration.incrementAndGet()
                session._state.value = ConnectionState.DISCONNECTED
            }
            val (readText, _) = session.readNotecard(assetA)
            assertEquals(body, readText)
            assertNull("Stale in-flight readNotecard must not populate disk cache", cache.get("notecard_$assetA"))
            assertTrue("Stale in-flight readNotecard must not invoke onNotecardCached", cachedEvents.isEmpty())

            // Case 2: Disk cache directory retargets (grid switch) mid-fetchNotecardByAssetId.
            setConnectedSessionCaps(session, mapOf("ViewerAsset" to "https://sim.example.org/viewer-asset"))
            onGetIntercept = {
                cache.switchDirectory(dirB)
            }
            val parsed = session.fetchNotecardByAssetId(assetB)
            assertEquals(body, parsed.bodyText)
            assertNull("Stale in-flight fetchNotecard must not populate retargeted disk cache", cache.get("notecard_$assetB"))
            assertTrue("Stale in-flight fetchNotecard must not invoke onNotecardCached", cachedEvents.isEmpty())
        } finally {
            scope.cancel()
            val _ = dirA.deleteRecursively()
            val _ = dirB.deleteRecursively()
        }
    }

    @Test
    fun inFlightSaveNotecardDropsCachePutInventoryUpdateAndCallbackAfterDisconnect() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-nc-upload-inflight").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cache = DiskByteCache(dir, initialMaxBytes = 4L * 1024L * 1024L)
            val rootId = UUID.randomUUID()
            val folderId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val oldAssetId = UUID.randomUUID()
            val newAssetId = UUID.randomUUID()
            val step1Url = "https://sim.example.org/notecard/step1"
            val uploaderUrl = "https://sim.example.org/notecard/upload"

            lateinit var session: ViewerSession
            val http = object : Http {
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
                ): HttpResponse = when (url) {
                    step1Url -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "upload", "uploader" to uploaderUrl)).toByteArray(Charsets.UTF_8),
                    )

                    uploaderUrl -> {
                        val _ = session.groupNoticeDigestConnectionGeneration.incrementAndGet()
                        session._state.value = ConnectionState.DISCONNECTED
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val cachedEvents = mutableListOf<CachedNotecardEvent>()
            session = ViewerSession(
                http = http,
                scope = scope,
                assetDiskCache = cache,
                logoutTimeoutMs = 100L,
                onNotecardCached = { cachedEvents += it },
            )
            val agentId = UUID.randomUUID()
            session.agentIdBacking = agentId
            session.inventoryOriginScope = SessionInventoryScope(
                gridKey = Grid.AGNI.key,
                residentName = "Alice Agni",
                agentId = agentId,
                connectionGeneration = session.groupNoticeDigestConnectionGeneration.get(),
            )
            setConnectedSessionCaps(session, mapOf("UpdateNotecardAgentInventory" to step1Url))

            val item = InventoryItem(
                id = itemId,
                parentId = folderId,
                name = "Upload Note",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = oldAssetId,
                baseMask = 0x7FFFFFFFL,
                ownerMask = 0x7FFFFFFFL,
                nextOwnerMask = 0x7FFFFFFFL,
            )
            session._inventory.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    folderId to InventoryFolder(folderId, rootId, "Notecards", 7, 1),
                ),
                items = mapOf(folderId to listOf(item)),
                loaded = setOf(rootId, folderId),
            )

            val savedAssetId = session.saveNotecardText(
                item = item,
                plainText = "Uploaded after disconnect",
                preserveExistingEmbeddedItems = false,
            )

            assertEquals(newAssetId, savedAssetId)
            assertNull("Stale in-flight upload must not populate disk cache", cache.get("notecard_$newAssetId"))
            assertEquals(oldAssetId, session.inventory.value.findItem(itemId)?.assetId)
            assertTrue("Stale in-flight upload must not invoke onNotecardCached", cachedEvents.isEmpty())
        } finally {
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }
}
