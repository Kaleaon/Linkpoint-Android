package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.GestureAuthoringError
import app.linkpoint.core.tools.GestureAuthoringIoException
import app.linkpoint.core.tools.GestureAuthoringValidationException
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.core.tools.GestureStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class GestureAuthoringSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val gesturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000021")
    private val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val trashSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000114")
    private val currentOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val currentOutfitSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000146")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
    private val libraryGesturesId = UUID.fromString("00000000-0000-4000-8000-000000000098")

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 95,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Gesture",
        lastName = "Author",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(gesturesFolderId, rootId, "Gestures", 21, 1),
            InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            InventoryFolder(trashSubfolderId, trashFolderId, "Old Gestures", -1, 1),
            InventoryFolder(currentOutfitFolderId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(currentOutfitSubfolderId, currentOutfitFolderId, "Nested Outfit Gestures", -1, 1),
        ),
        libraryRootId = libraryRootId.toString(),
        librarySkeleton = listOf(
            InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
            InventoryFolder(libraryGesturesId, libraryRootId, "Gestures", 21, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun createGestureAsyncSendsCreateInventoryItemUploadsAndActivatesWithImmediateTriggerRefresh() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val cacheDir = File.createTempFile("gesture-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)

        val createdItemId = UUID.randomUUID()
        val uploadedAssetId = UUID.randomUUID()
        val updatedAssetId = UUID.randomUUID()
        val uploadedItemIds = mutableListOf<UUID>()
        val uploadedPayloads = mutableListOf<ByteArray>()
        val nextAssetRef = AtomicReference(uploadedAssetId)
        val blockedAssetId = UUID.randomUUID()
        val blockedFetchStarted = CompletableDeferred<Unit>()
        val releaseBlockedFetch = CompletableDeferred<Unit>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "UpdateGestureAgentInventory" to "https://sim.test/update-gesture",
                            "ViewerAsset" to "https://sim.test/asset",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to gesturesFolderId,
                                "owner_id" to sim.agent,
                                "version" to 2,
                                "descendents" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to createdItemId,
                                        "parent_id" to gesturesFolderId,
                                        "name" to "Wave Hello",
                                        "type" to 21,
                                        "inv_type" to 20,
                                        "desc" to "Friendly wave",
                                        "asset_id" to UUID(0, 0),
                                        "permissions" to mapOf(
                                            "base_mask" to 0x7FFFFFFFL,
                                            "owner_mask" to 0x7FFFFFFFL,
                                            "next_owner_mask" to 0x7FFFFFFFL,
                                            "group_mask" to 0L,
                                            "everyone_mask" to 0L,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                "https://sim.test/update-gesture" -> {
                    val map = Llsd.parseXml(body ?: ByteArray(0)).asLlsdMap().orEmpty()
                    val itemId = map["item_id"] as UUID
                    uploadedItemIds += itemId
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to "https://sim.test/upload-gesture")).toByteArray(),
                    )
                }

                "https://sim.test/asset?gesture_id=$blockedAssetId" -> {
                    blockedFetchStarted.complete(Unit)
                    releaseBlockedFetch.await()
                    HttpResponse(200, GestureEngine.serializeAsset(GestureAsset(trigger = "/stale")))
                }

                "https://sim.test/upload-gesture" -> {
                    uploadedPayloads += (body ?: ByteArray(0))
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "new_asset" to nextAssetRef.get(),
                            ),
                        ).toByteArray(),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(
            http = http,
            scope = scope,
            assetDiskCache = diskCache,
        )
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateGestureAgentInventory cap") {
                "UpdateGestureAgentInventory" in it
            }

            val animId = UUID.randomUUID()
            val draft = GestureAsset(
                version = 2,
                key = GestureEngine.KEY_F2,
                mask = GestureEngine.MASK_CONTROL,
                trigger = "/wave",
                replaceWith = "waves hello",
                steps = listOf(
                    GestureStep.Animation("wave_anim", animId, stop = false),
                    GestureStep.Chat("Hello!"),
                ),
            )

            val createTask = async {
                session.createGestureAsync(
                    folderId = gesturesFolderId,
                    name = "Wave Hello",
                    asset = draft,
                    description = "Friendly wave",
                    activate = true,
                )
            }

            val pkt = sim.awaitPacket(Msg.CreateInventoryItem, timeoutMs = 3_000L)
            val r = WireReader(pkt)
            assertEquals(sim.agent, r.uuid()) // agentId
            val _ = r.uuid() // sessionId
            val _ = r.u32() // callbackId
            assertEquals(gesturesFolderId, r.uuid()) // folderId
            val _ = r.uuid() // transactionId
            val _ = r.u32() // nextOwnerMask
            assertEquals(21, r.s8()) // assetType = AT_GESTURE
            assertEquals(20, r.s8()) // invType = IT_GESTURE
            assertEquals(0, r.u8()) // wearableType
            assertEquals("Wave Hello", r.str1())
            assertEquals("Friendly wave", r.str1())

            val savedItem = createTask.await()
            assertEquals(createdItemId, savedItem.id)
            assertEquals(uploadedAssetId, savedItem.assetId)
            assertEquals(listOf(createdItemId), uploadedItemIds)
            assertEquals(1, uploadedPayloads.size)
            assertEquals(draft, GestureEngine.parseAsset(uploadedPayloads[0]))

            // Verify inventory state and disk cache updated
            val invItem = session.inventory.value.findItem(createdItemId)
            assertNotNull(invItem)
            assertEquals(uploadedAssetId, invItem!!.assetId)
            assertNotNull(diskCache.get("gesture_$uploadedAssetId"))

            // Verify active gestures refreshed immediately
            val active = session.activeGestures.value.firstOrNull { it.itemId == createdItemId }
            assertNotNull(active)
            assertEquals("/wave", active!!.trigger)
            assertEquals("waves hello", active.replaceWith)
            assertEquals(draft.steps, active.steps)
            assertEquals(GestureEngine.KEY_F2, active.key)
            assertEquals(GestureEngine.MASK_CONTROL, active.mask)
            assertTrue(active.loaded)

            // Now edit the active gesture and verify _activeGestures refreshes immediately
            nextAssetRef.set(updatedAssetId)
            val edited = draft.copy(
                key = GestureEngine.KEY_F5,
                mask = GestureEngine.MASK_SHIFT,
                trigger = "/hey",
                replaceWith = "greets warmly",
                steps = listOf(GestureStep.Chat("Hey there!")),
            )
            val newAsset = session.saveGestureAsset(savedItem, edited)
            assertEquals(updatedAssetId, newAsset)

            val refreshedActive = session.activeGestures.value.firstOrNull { it.itemId == createdItemId }
            assertNotNull(refreshedActive)
            assertEquals(updatedAssetId, refreshedActive!!.assetId)
            assertEquals("/hey", refreshedActive.trigger)
            assertEquals("greets warmly", refreshedActive.replaceWith)
            assertEquals(edited.steps, refreshedActive.steps)
            assertEquals(GestureEngine.KEY_F5, refreshedActive.key)
            assertEquals(GestureEngine.MASK_SHIFT, refreshedActive.mask)

            // Verify fetchAndParseGestureAsset / loadGestureAsset preserves key and mask on activation
            session.deactivateGesture(createdItemId)
            session.activateGesture(savedItem.copy(assetId = updatedAssetId))
            val _ =
                session.activeGestures.awaitState(
                    timeoutMs = 3_000L,
                    what = "hydrated active gesture",
                ) { list -> list.any { it.itemId == createdItemId && it.loaded } }
            val hydrated = session.activeGestures.value.firstOrNull { it.itemId == createdItemId }
            assertNotNull(hydrated)
            assertTrue(hydrated!!.loaded)
            assertEquals(GestureEngine.KEY_F5, hydrated.key)
            assertEquals(GestureEngine.MASK_SHIFT, hydrated.mask)

            // Keep an older asset request in flight while replacing the same active item.
            // The new asset must hydrate without waiting for the old request to finish.
            session.deactivateGesture(createdItemId)
            session.activateGesture(savedItem.copy(assetId = blockedAssetId))
            try {
                withTimeout(3_000L) { blockedFetchStarted.await() }
                session.deactivateGesture(createdItemId)
                session.activateGesture(savedItem.copy(assetId = updatedAssetId))
                val _ = session.activeGestures.awaitState(
                    timeoutMs = 3_000L,
                    what = "edited gesture while older asset fetch is blocked",
                ) { list -> list.any { it.itemId == createdItemId && it.assetId == updatedAssetId && it.loaded } }
                val current = session.activeGestures.value.single { it.itemId == createdItemId }
                assertEquals("/hey", current.trigger)
                assertEquals(edited.steps, current.steps)
            } finally {
                releaseBlockedFetch.complete(Unit)
            }

            // Verify matchChatTrigger matches the new trigger right away
            val match = GestureEngine.matchChatTrigger("/hey friend", session.activeGestures.value)
            assertNotNull(match)
            assertEquals(createdItemId, match!!.first.itemId)
            assertEquals("greets warmly friend", match.second)
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun saveGestureAssetBlocksLibraryAndNoModifyGestures() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("UpdateGestureAgentInventory" to "https://sim.test/update-gesture")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = scope)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateGestureAgentInventory cap") {
                "UpdateGestureAgentInventory" in it
            }

            val libraryGesture = InventoryItem(
                id = UUID.randomUUID(),
                parentId = libraryGesturesId,
                name = "Library Wave",
                assetType = 21,
                invType = 20,
                description = "",
                assetId = UUID.randomUUID(),
            )
            try {
                val _ = session.saveGestureAsset(libraryGesture, GestureAsset(trigger = "/lib"))
                fail("Expected Library gesture save to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.LIBRARY_GESTURE_READ_ONLY, e.error)
                assertTrue(e.message.orEmpty().contains("Library", ignoreCase = true))
            }

            val noModGesture = InventoryItem(
                id = UUID.randomUUID(),
                parentId = gesturesFolderId,
                name = "NoMod Wave",
                assetType = 21,
                invType = 20,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryPermissions.PERM_COPY, // no PERM_MODIFY
            )
            try {
                val _ = session.saveGestureAsset(noModGesture, GestureAsset(trigger = "/nomod"))
                fail("Expected no-modify gesture save to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.NO_MODIFY_PERMISSION, e.error)
                assertEquals("NoMod Wave", e.itemName)
                assertTrue(e.message.orEmpty().contains("modify", ignoreCase = true))
            }

            // Missing capability returns typed CAPABILITY_UNAVAILABLE IOException
            val modGesture = noModGesture.copy(ownerMask = InventoryPermissions.PERM_ALL)
            try {
                val _ = session.createGestureAsync(libraryGesturesId, "Lib Create")
                fail("Expected Library folder gesture creation to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.LIBRARY_FOLDER_READ_ONLY, e.error)
            }

            // HTTP 404 from step 1 returns typed UPDATE_REQUEST_HTTP_ERROR
            try {
                val _ = session.saveGestureAsset(modGesture, GestureAsset(trigger = "/http404"))
                fail("Expected HTTP 404 update request failure")
            } catch (e: GestureAuthoringIoException) {
                assertEquals(GestureAuthoringError.UPDATE_REQUEST_HTTP_ERROR, e.error)
                assertEquals(404, e.httpStatus)
            }
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun createGestureAsyncHonorsInjectableUdpTimeoutAndPollOverrides() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val fetchCount = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    fetchCount.incrementAndGet()
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to gesturesFolderId,
                                "owner_id" to sim.agent,
                                "version" to 1,
                                "descendents" to 0,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = scope).apply {
            udpInventoryCreateTimeoutMs = 40L
            udpInventoryFallbackPollAttempts = 2
            udpInventoryFallbackPollDelayMs = 15L
        }
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 cap") {
                "FetchInventoryDescendents2" in it
            }

            try {
                withTimeout(1_000L) {
                    val _ = session.createGestureAsync(
                        folderId = gesturesFolderId,
                        name = "Timeout Wave",
                    )
                }
                fail("Expected GestureAuthoringIoException on gesture creation timeout")
            } catch (e: GestureAuthoringIoException) {
                assertEquals(GestureAuthoringError.CREATE_TIMEOUT, e.error)
                assertEquals("Timeout Wave", e.itemName)
                assertTrue(e.message.orEmpty().contains("Timed out"))
            }

            assertEquals(2, fetchCount.get())
            assertTrue(session.inventory.value.items[gesturesFolderId].orEmpty().isEmpty())
            assertTrue(session.pendingCreations.isEmpty())
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun saveGestureAssetRejectsNullUuidNewAssetWithoutMutatingCacheInventoryOrActiveGestures() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File.createTempFile("gesture-nil-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)
        val itemId = UUID.randomUUID()
        val originalAssetId = UUID.randomUUID()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("UpdateGestureAgentInventory" to "https://sim.test/update-gesture")).toByteArray(),
                )

                "https://sim.test/update-gesture" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("uploader" to "https://sim.test/upload-gesture")).toByteArray(),
                )

                "https://sim.test/upload-gesture" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "new_asset" to Messages.NULL_UUID,
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = scope, assetDiskCache = diskCache)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateGestureAgentInventory cap") {
                "UpdateGestureAgentInventory" in it
            }
            val item = InventoryItem(
                id = itemId,
                parentId = gesturesFolderId,
                name = "Existing Wave",
                assetType = 21,
                invType = 20,
                description = "",
                assetId = originalAssetId,
                ownerMask = InventoryPermissions.PERM_ALL,
            )
            session.updateInventoryState { st, _ ->
                st.copy(items = st.items + (gesturesFolderId to listOf(item)))
            }
            session._activeGestures.value = listOf(
                ActiveGesture(
                    itemId = itemId,
                    assetId = originalAssetId,
                    name = "Existing Wave",
                    trigger = "/old",
                    replaceWith = "old",
                    loaded = true,
                ),
            )

            try {
                val _ = session.saveGestureAsset(item, GestureAsset(trigger = "/new", replaceWith = "new"))
                fail("Expected saveGestureAsset to reject Messages.NULL_UUID new_asset")
            } catch (e: GestureAuthoringIoException) {
                assertEquals(GestureAuthoringError.INVALID_ASSET_ID, e.error)
            }

            assertNull(diskCache.get("gesture_${Messages.NULL_UUID}"))
            assertEquals(originalAssetId, session.inventory.value.findItem(itemId)?.assetId)
            val active = session.activeGestures.value.single { it.itemId == itemId }
            assertEquals(originalAssetId, active.assetId)
            assertEquals("/old", active.trigger)
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
            dispatcher.close()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun reactivateWithNewerAssetWhileOlderFetchInFlightStillHydrates() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File.createTempFile("gesture-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)
        val itemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val newAssetId = UUID.randomUUID()
        val oldFetchStarted = CountDownLatch(1)
        val releaseOldFetch = CountDownLatch(1)
        diskCache.put(
            "gesture_$newAssetId",
            GestureEngine.serializeAsset(
                GestureAsset(
                    trigger = "/new",
                    replaceWith = "new wave",
                    steps = listOf(GestureStep.Chat("New!")),
                ),
            ),
        )
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                )

                url == "https://sim.test/asset?gesture_id=$oldAssetId" -> {
                    oldFetchStarted.countDown()
                    val _ = releaseOldFetch.await(10, TimeUnit.SECONDS)
                    HttpResponse(404, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = scope, assetDiskCache = diskCache)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "ViewerAsset cap") {
                "ViewerAsset" in it
            }
            val item = InventoryItem(
                id = itemId,
                parentId = gesturesFolderId,
                name = "Wave Hello",
                assetType = 21,
                invType = 20,
                description = "",
                assetId = oldAssetId,
                ownerMask = InventoryPermissions.PERM_ALL,
            )
            session.updateInventoryState { st, _ ->
                st.copy(items = st.items + (gesturesFolderId to listOf(item)))
            }

            // First activation's fetch blocks in flight holding the claim.
            session.activateGesture(item)
            assertTrue(oldFetchStarted.await(10, TimeUnit.SECONDS))

            // Edit lands a newer asset; deactivate + reactivate while the
            // older fetch still holds the per-item claim, so activation
            // itself cannot launch the hydration load.
            val updatedItem = item.copy(assetId = newAssetId)
            session.updateInventoryState { st, _ ->
                st.copy(items = st.items + (gesturesFolderId to listOf(updatedItem)))
            }
            session.deactivateGesture(itemId)
            session.activateGesture(updatedItem)
            val pending = session.activeGestures.value.single { it.itemId == itemId }
            assertEquals(newAssetId, pending.assetId)
            assertTrue(!pending.loaded)

            // Older fetch finishing must re-drive hydration of the newer
            // asset instead of leaving the entry unloaded forever.
            releaseOldFetch.countDown()
            val _ =
                session.activeGestures.awaitState(
                    timeoutMs = 10_000L,
                    what = "hydrated reactivated gesture",
                ) { list ->
                    list.any { it.itemId == itemId && it.assetId == newAssetId && it.loaded }
                }
            val hydrated = session.activeGestures.value.single { it.itemId == itemId }
            assertEquals("/new", hydrated.trigger)
            assertEquals("new wave", hydrated.replaceWith)
        } finally {
            releaseOldFetch.countDown()
            session.logout()
            sim.close()
            scope.cancel()
            dispatcher.close()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun saveGestureAssetAndCreateGestureAsyncEnforceBrokenLinkLibraryWrapperAndTrashGuards() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("UpdateGestureAgentInventory" to "https://sim.test/update-gesture")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = scope)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateGestureAgentInventory cap") {
                "UpdateGestureAgentInventory" in it
            }

            val personalGesture = InventoryItem(
                id = UUID.randomUUID(),
                parentId = gesturesFolderId,
                name = "Personal Wave",
                assetType = 21,
                invType = 20,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryPermissions.PERM_ALL,
            )
            val libraryWrapperLink = InventoryItem(
                id = UUID.randomUUID(),
                parentId = libraryGesturesId,
                name = "Library Wrapper Link",
                assetType = ViewerSession.AT_LINK,
                invType = 20,
                description = "",
                assetId = personalGesture.id,
            )
            val trashedGesture = InventoryItem(
                id = UUID.randomUUID(),
                parentId = trashSubfolderId,
                name = "Trashed Wave",
                assetType = 21,
                invType = 20,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryPermissions.PERM_ALL,
            )
            val linkToTrashedGesture = InventoryItem(
                id = UUID.randomUUID(),
                parentId = gesturesFolderId,
                name = "Link To Trashed Wave",
                assetType = ViewerSession.AT_LINK,
                invType = 20,
                description = "",
                assetId = trashedGesture.id,
            )
            val brokenLink = InventoryItem(
                id = UUID.randomUUID(),
                parentId = gesturesFolderId,
                name = "Broken Link",
                assetType = ViewerSession.AT_LINK,
                invType = 20,
                description = "",
                assetId = UUID.randomUUID(),
            )
            session.updateInventoryState { st, _ ->
                st.copy(
                    items = st.items +
                        (gesturesFolderId to listOf(personalGesture, linkToTrashedGesture, brokenLink)) +
                        (libraryGesturesId to listOf(libraryWrapperLink)) +
                        (trashSubfolderId to listOf(trashedGesture)),
                )
            }

            try {
                val _ = session.saveGestureAsset(brokenLink, GestureAsset(trigger = "/broken"))
                fail("Expected broken link save to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.LINK_TARGET_NOT_LOADED, e.error)
            }

            try {
                val _ = session.saveGestureAsset(libraryWrapperLink, GestureAsset(trigger = "/libwrap"))
                fail("Expected library wrapper link save to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.LIBRARY_GESTURE_READ_ONLY, e.error)
            }

            try {
                val _ = session.saveGestureAsset(trashedGesture, GestureAsset(trigger = "/trash"))
                fail("Expected trashed gesture save to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.GESTURE_IN_TRASH, e.error)
            }

            try {
                val _ = session.saveGestureAsset(linkToTrashedGesture, GestureAsset(trigger = "/trashtarget"))
                fail("Expected link targeting trashed gesture save to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.GESTURE_IN_TRASH, e.error)
            }

            try {
                val _ = session.createGestureAsync(trashFolderId, "In Trash Root")
                fail("Expected createGestureAsync in Trash root to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.TRASH_FOLDER_READ_ONLY, e.error)
            }

            try {
                val _ = session.createGestureAsync(trashSubfolderId, "In Trash Subfolder")
                fail("Expected createGestureAsync in Trash subfolder to be blocked")
            } catch (e: GestureAuthoringValidationException) {
                assertEquals(GestureAuthoringError.TRASH_FOLDER_READ_ONLY, e.error)
            }

            val cofNotices = mutableListOf<ViewerNotice>()
            val cofNoticeJob = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { cofNotices += it }
            }
            try {
                for (blockedFolder in listOf(currentOutfitFolderId, currentOutfitSubfolderId)) {
                    try {
                        val _ = session.createGestureAsync(blockedFolder, "In Current Outfit")
                        fail("Expected createGestureAsync in $blockedFolder to be blocked")
                    } catch (e: GestureAuthoringValidationException) {
                        assertEquals(GestureAuthoringError.CURRENT_OUTFIT_FOLDER_READ_ONLY, e.error)
                        assertTrue(e.message.orEmpty().contains("Current Outfit", ignoreCase = true))
                    }
                }
                assertEquals(
                    listOf(
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                    ),
                    cofNotices.filterIsInstance<ViewerNotice.Error>().map { it.typedReason },
                )
                assertTrue(
                    "Blocked Current Outfit gesture creations must not send CreateInventoryItem",
                    sim.received.none { it == Msg.CreateInventoryItem },
                )
            } finally {
                cofNoticeJob.cancel()
            }
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun createAndSaveGestureAssetPersistStringEncodedNewAssetUuid() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File.createTempFile("gesture-str-uuid-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)
        val createdItemId = UUID.randomUUID()
        val firstAssetId = UUID.randomUUID()
        val secondAssetId = UUID.randomUUID()
        val nextAssetXml = AtomicReference(
            "<llsd><map><key>state</key><string>complete</string>" +
                "<key>new_asset</key><string> $firstAssetId </string></map></llsd>",
        )

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "UpdateGestureAgentInventory" to "https://sim.test/update-gesture",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to gesturesFolderId,
                                    "owner_id" to sim.agent,
                                    "version" to 2,
                                    "descendents" to 1,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to createdItemId,
                                            "parent_id" to gesturesFolderId,
                                            "name" to "OpenSim Wave",
                                            "type" to ViewerSession.AT_GESTURE,
                                            "inv_type" to 20,
                                            "desc" to "String UUID gesture",
                                            "asset_id" to UUID(0, 0),
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFFL,
                                                "owner_mask" to 0x7FFFFFFFL,
                                                "next_owner_mask" to 0x7FFFFFFFL,
                                                "group_mask" to 0L,
                                                "everyone_mask" to 0L,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/update-gesture" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("uploader" to "https://sim.test/upload-gesture")).toByteArray(),
                )

                "https://sim.test/upload-gesture" -> HttpResponse(
                    200,
                    nextAssetXml.get().toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(http = http, scope = scope, assetDiskCache = diskCache)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateGestureAgentInventory cap") {
                "UpdateGestureAgentInventory" in it
            }

            val initialDraft = GestureAsset(
                trigger = "/oswave",
                replaceWith = "waves",
                steps = listOf(GestureStep.Chat("Hello from OpenSim")),
            )
            val createdItem = session.createGestureAsync(
                folderId = gesturesFolderId,
                name = "OpenSim Wave",
                asset = initialDraft,
                description = "String UUID gesture",
                activate = true,
            )

            assertEquals(createdItemId, createdItem.id)
            assertEquals(firstAssetId, createdItem.assetId)
            assertEquals(createdItem.withRecomputedCrc32().crc32, createdItem.crc32)
            assertNotNull(diskCache.get("gesture_$firstAssetId"))
            assertEquals(firstAssetId, session.inventory.value.findItem(createdItemId)?.assetId)
            val activeAfterCreate = session.activeGestures.value.single { it.itemId == createdItemId }
            assertEquals(firstAssetId, activeAfterCreate.assetId)
            assertEquals("/oswave", activeAfterCreate.trigger)

            // Now update the gesture with another <string>-encoded UUID and verify disk cache,
            // inventory CRC32, and active gesture state all advance to the new asset ID.
            val prevCrc = createdItem.crc32
            nextAssetXml.set(
                "<llsd><map><key>state</key><string>complete</string>" +
                    "<key>new_asset</key><string>$secondAssetId</string></map></llsd>",
            )
            val updatedDraft = initialDraft.copy(trigger = "/oswave2", replaceWith = "waves again")
            val updatedAssetId = session.saveGestureAsset(createdItem, updatedDraft)
            assertEquals(secondAssetId, updatedAssetId)
            assertNotNull(diskCache.get("gesture_$secondAssetId"))
            val updatedInvItem = session.inventory.value.findItem(createdItemId)
            assertNotNull(updatedInvItem)
            assertEquals(secondAssetId, updatedInvItem!!.assetId)
            assertEquals(updatedInvItem.withRecomputedCrc32().crc32, updatedInvItem.crc32)
            assertTrue("CRC32 should change when assetId changes", updatedInvItem.crc32 != prevCrc)
            val activeAfterSave = session.activeGestures.value.single { it.itemId == createdItemId }
            assertEquals(secondAssetId, activeAfterSave.assetId)
            assertEquals("/oswave2", activeAfterSave.trigger)

            // Absent new_asset remains non-fatal when state is complete.
            nextAssetXml.set("<llsd><map><key>state</key><string>complete</string></map></llsd>")
            val absentAssetId = session.saveGestureAsset(
                updatedInvItem,
                updatedDraft.copy(trigger = "/oswave3"),
            )
            assertNull(absentAssetId)
            assertEquals(secondAssetId, session.inventory.value.findItem(createdItemId)?.assetId)
            assertEquals("/oswave3", session.activeGestures.value.single { it.itemId == createdItemId }.trigger)
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
            dispatcher.close()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun saveGestureAssetRejectsStringNullUuidAndMalformedStringWithoutMutatingState() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File.createTempFile("gesture-bad-str-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)
        val itemId = UUID.randomUUID()
        val originalAssetId = UUID.randomUUID()
        val uploadResponseXml = AtomicReference(
            "<llsd><map><key>state</key><string>complete</string>" +
                "<key>new_asset</key><string>${Messages.NULL_UUID}</string></map></llsd>",
        )

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("UpdateGestureAgentInventory" to "https://sim.test/update-gesture")).toByteArray(),
                )

                "https://sim.test/update-gesture" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("uploader" to "https://sim.test/upload-gesture")).toByteArray(),
                )

                "https://sim.test/upload-gesture" -> HttpResponse(
                    200,
                    uploadResponseXml.get().toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(http = http, scope = scope, assetDiskCache = diskCache)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateGestureAgentInventory cap") {
                "UpdateGestureAgentInventory" in it
            }
            val item = InventoryItem(
                id = itemId,
                parentId = gesturesFolderId,
                name = "Existing Wave",
                assetType = ViewerSession.AT_GESTURE,
                invType = 20,
                description = "",
                assetId = originalAssetId,
                ownerMask = InventoryPermissions.PERM_ALL,
            )
            session.updateInventoryState { st, _ ->
                st.copy(items = st.items + (gesturesFolderId to listOf(item)))
            }
            session._activeGestures.value = listOf(
                ActiveGesture(
                    itemId = itemId,
                    assetId = originalAssetId,
                    name = "Existing Wave",
                    trigger = "/old",
                    replaceWith = "old",
                    loaded = true,
                ),
            )

            for (badValue in listOf(Messages.NULL_UUID.toString(), "not-a-valid-uuid")) {
                uploadResponseXml.set(
                    "<llsd><map><key>state</key><string>complete</string>" +
                        "<key>new_asset</key><string>$badValue</string></map></llsd>",
                )
                try {
                    val _ = session.saveGestureAsset(item, GestureAsset(trigger = "/new", replaceWith = "new"))
                    fail("Expected saveGestureAsset to reject new_asset='$badValue'")
                } catch (e: GestureAuthoringIoException) {
                    assertEquals(GestureAuthoringError.INVALID_ASSET_ID, e.error)
                }

                assertNull(diskCache.get("gesture_$badValue"))
                assertNull(diskCache.get("gesture_${Messages.NULL_UUID}"))
                assertEquals(originalAssetId, session.inventory.value.findItem(itemId)?.assetId)
                val active = session.activeGestures.value.single { it.itemId == itemId }
                assertEquals(originalAssetId, active.assetId)
                assertEquals("/old", active.trigger)
            }
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
            dispatcher.close()
            val _ = cacheDir.deleteRecursively()
        }
    }
}
