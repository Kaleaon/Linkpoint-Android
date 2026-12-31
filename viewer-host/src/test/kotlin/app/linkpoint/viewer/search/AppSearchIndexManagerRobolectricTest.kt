package app.linkpoint.viewer.search

import android.content.Context
import android.os.Build
import androidx.appsearch.app.AppSearchSchema
import androidx.appsearch.app.GenericDocument
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.TestViewerHostApp
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.CachedOutfitMetadataCodec
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.ui.OfflineCompanionHubLogic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class AppSearchIndexManagerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class InMemoryAppSearchBackend(
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.PLATFORM,
    ) : AppSearchSessionBackend {
        val store: LinkedHashMap<Pair<String, String>, GenericDocument> = LinkedHashMap()

        override suspend fun putDocuments(documents: List<Any>) {
            for (doc in documents) {
                val generic = GenericDocument.fromDocumentClass(doc)
                store[generic.namespace to generic.id] = generic
            }
        }

        override suspend fun removeByIds(namespace: String, ids: Set<String>) {
            for (id in ids) {
                val _ = store.remove(namespace to id)
            }
        }

        override suspend fun removeByNamespaces(namespaces: List<String>) {
            val target = namespaces.toSet()
            val _ = store.entries.removeIf { it.key.first in target }
        }

        override suspend fun removeAll() {
            store.clear()
        }

        override suspend fun queryDocumentIds(namespace: String): Set<String> = store.keys
            .asSequence()
            .filter { it.first == namespace }
            .map { it.second }
            .toSet()

        override suspend fun search(
            query: String,
            namespaces: List<String>,
            limit: Int,
        ): List<GenericDocument> {
            val q = query.trim().lowercase(Locale.ROOT)
            val nsFilter = namespaces.toSet()
            return store.values
                .asSequence()
                .filter { nsFilter.isEmpty() || it.namespace in nsFilter }
                .filter { doc ->
                    if (q.isEmpty()) {
                        true
                    } else {
                        doc.propertyNames.any { prop ->
                            val singleMatch = doc.getPropertyString(prop)?.lowercase(Locale.ROOT)?.contains(q) == true
                            val arrayMatch = doc.getPropertyStringArray(prop)
                                ?.any { it.lowercase(Locale.ROOT).contains(q) } == true
                            singleMatch || arrayMatch
                        }
                    }
                }
                .take(limit)
                .toList()
        }

        override fun close() {
            store.clear()
        }
    }

    @Test
    fun compilerGeneratedSchemasEnableSystemDisplayAndExcludeSecretsAndChatBodies() {
        val request = AppSearchSchemaConfig.buildSetSchemaRequest(displayBySystem = true)
        val schemaByType = request.schemas.associateBy { it.schemaType }
        assertTrue(AppSearchNamespaces.SCHEMA_LANDMARK in schemaByType)
        assertTrue(AppSearchNamespaces.SCHEMA_FRIEND in schemaByType)
        assertTrue(AppSearchNamespaces.SCHEMA_OUTFIT in schemaByType)

        assertTrue(
            "All Linkpoint AppSearch schemas must be displayed by Android system search on API 31+",
            request.schemasNotDisplayedBySystem.isEmpty(),
        )

        val forbiddenProps = setOf("password", "token", "mfa", "secret", "messageBody", "chatBody", "body")
        for ((type, schema) in schemaByType) {
            val propNames = schema.properties.map { it.name }.toSet()
            for (forbidden in forbiddenProps) {
                assertFalse(
                    "Schema $type must never index sensitive property '$forbidden'",
                    forbidden in propNames,
                )
            }
        }
    }

    @Test
    fun apiBelow31AndPlatformStorageFailureReturnUnavailableNeverLocal() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestViewerHostApp>()

        val api29Manager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            sdkIntProvider = { Build.VERSION_CODES.Q },
        )
        val api29Kind = api29Manager.initialize()
        assertEquals(AppSearchStorageKind.UNAVAILABLE, api29Kind)
        assertNotEquals(AppSearchStorageKind.LOCAL, api29Kind)
        assertEquals(AppSearchStorageKind.UNAVAILABLE, api29Manager.activeStorageKind)
        api29Manager.close()

        // In Robolectric at API 35, PlatformStorage is unavailable and must degrade to UNAVAILABLE, never LOCAL.
        val api35Manager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )
        val api35Kind = api35Manager.initialize()
        assertEquals(AppSearchStorageKind.UNAVAILABLE, api35Kind)
        assertNotEquals(AppSearchStorageKind.LOCAL, api35Kind)
        api35Manager.close()

        val failingPlatformManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            backendFactory = { error("PlatformStorage unavailable") },
        )
        val failingKind = failingPlatformManager.initialize()
        assertEquals(AppSearchStorageKind.UNAVAILABLE, failingKind)
        assertNotEquals(AppSearchStorageKind.LOCAL, failingKind)
        failingPlatformManager.close()
    }

    @Test
    fun landmarkAndFriendCapsPrioritizeFavoritesAndOnlineOrAliasedFriends() = runBlocking {
        val backend = InMemoryAppSearchBackend(AppSearchStorageKind.PLATFORM)
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
            initialMaxLandmarks = 3,
            initialMaxFriends = 3,
        )

        // 1. OfflineCompanionHubLogic.buildIndexableLandmarks caps entries and prioritizes favorites over recent teleports.
        val favItems = (1..2).map { idx ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Fav Inv $idx",
                assetId = UUID.randomUUID(),
                assetType = 3,
                invType = 3,
                description = "",
            )
        }
        val cachedFavs = listOf(
            CachedFavoriteLandmark(name = "Cached Fav", regionName = "Ahern", x = 128, y = 128, z = 25),
        )
        val recents = (1..5).map { idx ->
            TeleportHistoryEntry(
                regionName = "Recent $idx",
                regionHandle = idx.toLong(),
                x = 64f,
                y = 64f,
                z = 22f,
                timestampMs = idx.toLong() * 1000L,
            )
        }
        val cappedLandmarks = OfflineCompanionHubLogic.buildIndexableLandmarks(
            favoriteItems = favItems,
            cachedFavorites = cachedFavs,
            recentTeleports = recents,
            maxEntries = 4,
        )
        assertEquals(4, cappedLandmarks.size)
        assertEquals(3, cappedLandmarks.count { it.isFavorite })
        assertTrue(cappedLandmarks.take(3).all { it.isFavorite })
        assertFalse(cappedLandmarks.last().isFavorite)

        // 2. AppSearchIndexManager.buildLandmarkDocuments and syncLandmarks enforce maxLandmarks and put favorites first.
        val mixedLandmarks = listOf(
            LandmarkIndexEntry(id = "recent_1", name = "Recent 1", regionName = "R1", x = 1, y = 1, z = 1, isFavorite = false),
            LandmarkIndexEntry(id = "recent_2", name = "Recent 2", regionName = "R2", x = 2, y = 2, z = 2, isFavorite = false),
            LandmarkIndexEntry(id = "fav_1", name = "Fav 1", regionName = "F1", x = 3, y = 3, z = 3, isFavorite = true),
            LandmarkIndexEntry(id = "fav_2", name = "Fav 2", regionName = "F2", x = 4, y = 4, z = 4, isFavorite = true),
        )
        assertTrue(manager.syncLandmarks("agni_cap", mixedLandmarks))
        val indexedLandmarks = manager.search("", accountScope = "agni_cap", limit = 20)
            .filter { it.schemaType == AppSearchNamespaces.SCHEMA_LANDMARK }
        assertEquals(3, indexedLandmarks.size)
        val indexedLandmarkIds = indexedLandmarks.map { it.id }.toSet()
        assertTrue("fav_1" in indexedLandmarkIds)
        assertTrue("fav_2" in indexedLandmarkIds)
        assertTrue("recent_1" in indexedLandmarkIds)
        assertFalse("recent_2" in indexedLandmarkIds)

        // 3. AppSearchIndexManager.buildFriendDocuments and syncFriends prioritize online and aliased friends ahead of offline.
        val offlinePlain1 = UUID.randomUUID()
        val offlinePlain2 = UUID.randomUUID()
        val offlineAliased = UUID.randomUUID()
        val onlinePlain = UUID.randomUUID()
        val onlineAliased = UUID.randomUUID()
        val friends = listOf(
            FriendIndexEntry(agentId = offlinePlain1, displayName = "Offline One", online = false, hasAlias = false),
            FriendIndexEntry(agentId = offlinePlain2, displayName = "Offline Two", online = false, hasAlias = false),
            FriendIndexEntry(agentId = offlineAliased, displayName = "Bestie", online = false, hasAlias = true),
            FriendIndexEntry(agentId = onlinePlain, displayName = "Online Plain", online = true, hasAlias = false),
            FriendIndexEntry(agentId = onlineAliased, displayName = "Online Bestie", online = true, hasAlias = true),
        )
        assertTrue(manager.syncFriends("agni_cap", friends))
        val indexedFriends = manager.search("", accountScope = "agni_cap", limit = 20)
            .filter { it.schemaType == AppSearchNamespaces.SCHEMA_FRIEND }
        assertEquals(3, indexedFriends.size)
        val indexedFriendIds = indexedFriends.map { it.id }.toSet()
        assertTrue(onlineAliased.toString() in indexedFriendIds)
        assertTrue(onlinePlain.toString() in indexedFriendIds)
        assertTrue(offlineAliased.toString() in indexedFriendIds)
        assertFalse(offlinePlain1.toString() in indexedFriendIds)
        assertFalse(offlinePlain2.toString() in indexedFriendIds)
    }

    @Test
    fun legacyLocalStorageHelpersReportAndReclaimLeftoverIcingFiles() {
        val tempRoot = File(System.getProperty("java.io.tmpdir"), "appsearch_legacy_${UUID.randomUUID()}")
        val legacyDir = File(tempRoot, AppSearchIndexManager.LEGACY_LOCAL_STORAGE_DIR_NAME)
        val nestedDir = File(legacyDir, "icing/document_store")
        try {
            assertEquals(0L, AppSearchIndexManager.legacyLocalStorageBytes(legacyDir))
            val _ = nestedDir.mkdirs()
            File(nestedDir, "index.bin").writeBytes(ByteArray(2_048) { 0x11 })
            File(legacyDir, "schema.pb").writeBytes(ByteArray(512) { 0x22 })

            assertEquals(2_560L, AppSearchIndexManager.legacyLocalStorageBytes(legacyDir))
            val purged = AppSearchIndexManager.reclaimLegacyLocalStorageBytes(legacyDir, 1_024L)
            assertEquals(2, purged.filesRemoved)
            assertEquals(2_560L, purged.bytesFreed)
            assertEquals(0L, AppSearchIndexManager.legacyLocalStorageBytes(legacyDir))
            assertFalse(legacyDir.exists())
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }

    @Test
    fun syncsLandmarksFriendsAndCappedOutfitsWithIncrementalRemovalAndAccountIsolation() = runBlocking {
        val backend = InMemoryAppSearchBackend(AppSearchStorageKind.PLATFORM)
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
        )

        val accountA = "agni_alice"
        val accountB = "agni_bob"

        // 1. Sync landmarks built via OfflineCompanionHubLogic
        val favAssetId = UUID.randomUUID()
        val landmarksA = OfflineCompanionHubLogic.buildIndexableLandmarks(
            favoriteItems = listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Coral Bay",
                    assetId = favAssetId,
                    assetType = 3,
                    invType = 3,
                    description = "",
                ),
            ),
            cachedFavorites = listOf(
                CachedFavoriteLandmark(name = "Coral Bay", regionName = "Coral", x = 128, y = 64, z = 25),
                CachedFavoriteLandmark(name = "Sky Studio", regionName = "Ahern", x = 100, y = 100, z = 500),
            ),
            recentTeleports = listOf(
                TeleportHistoryEntry(regionName = "Sandbox Cordova", regionHandle = 0L, x = 64f, y = 64f, z = 22f, timestampMs = 1000L),
            ),
        )
        assertTrue(manager.syncLandmarks(accountA, landmarksA))
        assertEquals(3, manager.search("", accountScope = accountA).count { it.schemaType == AppSearchNamespaces.SCHEMA_LANDMARK })

        // 2. Sync friends for Account A and Account B
        val friend1 = UUID.randomUUID()
        val friend2 = UUID.randomUUID()
        val friendB = UUID.randomUUID()
        assertTrue(
            manager.syncFriends(
                accountA,
                listOf(
                    FriendIndexEntry(agentId = friend1, displayName = "Maya Resident", online = true),
                    FriendIndexEntry(agentId = friend2, displayName = "Kai Linden", online = false),
                ),
            ),
        )
        assertTrue(
            manager.syncFriends(
                accountB,
                listOf(
                    FriendIndexEntry(agentId = friendB, displayName = "Bob Friend", online = true),
                ),
            ),
        )

        // Incremental friend removal: removing friend2 purges only friend2 from Account A
        assertTrue(
            manager.syncFriends(
                accountA,
                listOf(FriendIndexEntry(agentId = friend1, displayName = "Maya Resident", online = false)),
            ),
        )
        val friendsA = manager.search("", accountScope = accountA)
            .filter { it.schemaType == AppSearchNamespaces.SCHEMA_FRIEND }
        assertEquals(1, friendsA.size)
        assertEquals(friend1.toString(), friendsA.single().id)
        assertFalse(friendsA.single().getPropertyBoolean("online"))

        // 3. Sync > 128 outfits and verify MAX_CACHED_OUTFITS cap (128)
        val manyOutfits = (1..150).map { idx ->
            OutfitIndexEntry(
                folderId = UUID.randomUUID(),
                name = "Outfit $idx",
                itemCount = idx,
                pinned = idx <= 3,
            )
        }
        assertTrue(manager.syncOutfits(accountA, manyOutfits))
        val indexedOutfits = manager.search("", accountScope = accountA, limit = 200)
            .filter { it.schemaType == AppSearchNamespaces.SCHEMA_OUTFIT }
        assertEquals(CachedOutfitMetadataCodec.MAX_CACHED_OUTFITS, indexedOutfits.size)

        // 4. Sign-out purge on Account A removes all of Account A's docs but keeps Account B intact
        assertTrue(manager.clearAccount(accountA))
        assertTrue(manager.search("", accountScope = accountA).isEmpty())
        val remainingB = manager.search("", accountScope = accountB)
        assertEquals(1, remainingB.size)
        assertEquals("Bob Friend", remainingB.single().getPropertyString("displayName"))

        // 5. Privacy toggle off clears all accounts immediately
        assertTrue(manager.clearAll())
        assertTrue(manager.search("").isEmpty())
    }

    @Test
    fun clearGridRemovesAllDocumentTypesForMultipleAccountsAndHandlesUnderscoresInGridCacheKey() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestViewerHostApp>()
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val backend = InMemoryAppSearchBackend(AppSearchStorageKind.PLATFORM)
        val manager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
        )

        val underscoreGridKey = GridCacheKey.fromIdentity("custom_grid", "https://my_grid.example.com:8002/")
        assertTrue(
            "Expected underscore in custom GridCacheKey, got $underscoreGridKey",
            underscoreGridKey.contains('_'),
        )
        val shorterPrefixGridKey = "my_grid"
        val agniGridKey = "agni"

        val customAlice = "${underscoreGridKey}_${AccountKey.of(underscoreGridKey, "Alice Resident")}"
        val customBob = "${underscoreGridKey}_${AccountKey.of(underscoreGridKey, "Bob Resident")}"
        val shorterPrefixAccount = "${shorterPrefixGridKey}_${AccountKey.of(shorterPrefixGridKey, "Carol Resident")}"
        val agniAccount = "${agniGridKey}_${AccountKey.of(agniGridKey, "Dave Resident")}"

        for (scope in listOf(customAlice, customBob, shorterPrefixAccount, agniAccount)) {
            assertTrue(
                manager.syncLandmarks(
                    scope,
                    listOf(
                        LandmarkIndexEntry(
                            id = "lm_$scope",
                            name = "Home $scope",
                            regionName = "Region",
                            x = 128,
                            y = 128,
                            z = 25,
                        ),
                    ),
                ),
            )
            assertTrue(
                manager.syncFriends(
                    scope,
                    listOf(
                        FriendIndexEntry(
                            agentId = UUID.randomUUID(),
                            displayName = "Friend $scope",
                            online = true,
                        ),
                    ),
                ),
            )
            assertTrue(
                manager.syncOutfits(
                    scope,
                    listOf(
                        OutfitIndexEntry(
                            folderId = UUID.randomUUID(),
                            name = "Outfit $scope",
                            itemCount = 4,
                            pinned = true,
                        ),
                    ),
                ),
            )
        }

        // Restart manager with same Context + backend to verify persisted scope registry drives clearGrid.
        val restartedManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
        )

        assertTrue(restartedManager.clearGrid(underscoreGridKey))

        assertTrue("Alice docs on target grid must be purged", restartedManager.search("", accountScope = customAlice).isEmpty())
        assertTrue("Bob docs on target grid must be purged", restartedManager.search("", accountScope = customBob).isEmpty())
        assertEquals(
            "Shorter-prefix grid docs must be preserved",
            3,
            restartedManager.search("", accountScope = shorterPrefixAccount).size,
        )
        assertEquals(
            "Agni grid docs must be preserved",
            3,
            restartedManager.search("", accountScope = agniAccount).size,
        )
    }

    @Test
    fun clearGridPurgesPreExistingLegacyDocumentsBeforeScopeRegistryWasPopulated() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestViewerHostApp>()
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val backend = InMemoryAppSearchBackend(AppSearchStorageKind.PLATFORM)
        val legacyGridKey = GridCacheKey.fromIdentity("legacy_grid", "https://legacy_host.example.com:9000/")
        val legacyScope = "${legacyGridKey}_${AccountKey.of(legacyGridKey, "Legacy Resident")}"
        val otherScope = "agni_${AccountKey.of("agni", "Other Resident")}"

        // Populate backend directly without going through AppSearchIndexManager so the scope registry is empty.
        for (scope in listOf(legacyScope, otherScope)) {
            backend.putDocuments(
                AppSearchIndexManager.buildLandmarkDocuments(
                    AppSearchNamespaces.landmarkNamespace(scope),
                    listOf(LandmarkIndexEntry(id = "lm_$scope", name = "Plaza", regionName = "Main", x = 64, y = 64, z = 22)),
                ),
            )
            backend.putDocuments(
                AppSearchIndexManager.buildFriendDocuments(
                    AppSearchNamespaces.friendNamespace(scope),
                    listOf(FriendIndexEntry(agentId = UUID.randomUUID(), displayName = "Old Friend", online = false)),
                ),
            )
            backend.putDocuments(
                AppSearchIndexManager.buildOutfitDocuments(
                    AppSearchNamespaces.outfitNamespace(scope),
                    listOf(OutfitIndexEntry(folderId = UUID.randomUUID(), name = "Old Outfit", itemCount = 3, pinned = false)),
                ),
            )
        }

        val manager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
        )

        assertTrue(manager.clearGrid(legacyGridKey))
        assertTrue("Legacy target grid docs must be purged", manager.search("", accountScope = legacyScope).isEmpty())
        assertEquals("Other grid legacy docs must remain intact", 3, manager.search("", accountScope = otherScope).size)

        // Subsequent clearGrid for the other grid succeeds using the scope discovered during the initial scan.
        assertTrue(manager.clearGrid("agni"))
        assertTrue("Other grid docs must be purged on subsequent clearGrid", manager.search("", accountScope = otherScope).isEmpty())
    }

    @Test
    fun outfitAppSearchSchemaAndDocumentsIndexNormalizedTagsAndSupportPrefixSearch() = runBlocking {
        val request = AppSearchSchemaConfig.buildSetSchemaRequest(displayBySystem = true)
        assertTrue("SetSchemaRequest must retain forceOverride=true", request.isForceOverride)
        val outfitSchema = request.schemas.first { it.schemaType == AppSearchNamespaces.SCHEMA_OUTFIT }
        val tagsProperty = outfitSchema.properties
            .filterIsInstance<AppSearchSchema.StringPropertyConfig>()
            .firstOrNull { it.name == "tags" }
        assertTrue("LinkpointOutfit schema must expose an indexed 'tags' property", tagsProperty != null)
        assertEquals(
            AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_PREFIXES,
            tagsProperty!!.indexingType,
        )

        val backend = InMemoryAppSearchBackend(AppSearchStorageKind.PLATFORM)
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
        )

        val outfitA = UUID.randomUUID()
        val outfitB = UUID.randomUUID()
        val longTag = "SuperLongBrandTagNameExceeding32Chars"
        val excessTags = (1..20).map { "Tag$it" }
        assertTrue(
            manager.syncOutfits(
                accountScope = "agni_tags",
                outfits = listOf(
                    OutfitIndexEntry(
                        folderId = outfitA,
                        name = "Club Look",
                        itemCount = 8,
                        pinned = true,
                        tags = listOf("Maitreya", "  maitreya  ", longTag) + excessTags,
                    ),
                    OutfitIndexEntry(
                        folderId = outfitB,
                        name = "Beach Look",
                        itemCount = 4,
                        pinned = false,
                        tags = listOf("Legacy", "Swimwear"),
                    ),
                ),
            ),
        )

        val maitreyaHits = manager.search("mait", accountScope = "agni_tags", limit = 10)
            .filter { it.schemaType == AppSearchNamespaces.SCHEMA_OUTFIT }
        assertEquals(1, maitreyaHits.size)
        assertEquals(outfitA.toString(), maitreyaHits.single().id)

        val storedTags = maitreyaHits.single().getPropertyStringArray("tags")?.toList().orEmpty()
        assertEquals(OutfitTag.MAX_TAGS_PER_OUTFIT, storedTags.size)
        assertEquals("Maitreya", storedTags.first())
        assertEquals(longTag.take(OutfitTag.MAX_TAG_LENGTH), storedTags[1])

        val legacyHits = manager.search("swim", accountScope = "agni_tags", limit = 10)
            .filter { it.schemaType == AppSearchNamespaces.SCHEMA_OUTFIT }
        assertEquals(1, legacyHits.size)
        assertEquals(outfitB.toString(), legacyHits.single().id)
    }

    private class InstrumentedAppSearchBackend(
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.PLATFORM,
    ) : AppSearchSessionBackend {
        private val storeLock = Any()
        val store: LinkedHashMap<Pair<String, String>, GenericDocument> = LinkedHashMap()

        val queryDocumentIdsCalls = AtomicInteger(0)
        val putDocumentsCalls = AtomicInteger(0)
        val putDocumentBatches = CopyOnWriteArrayList<List<GenericDocument>>()
        val removeByIdsCalls = AtomicInteger(0)
        val removeByNamespacesCalls = AtomicInteger(0)
        val removeAllCalls = AtomicInteger(0)
        val searchCalls = AtomicInteger(0)
        val closeCalls = AtomicInteger(0)

        val closed = AtomicBoolean(false)
        val postCloseInvocations = AtomicInteger(0)

        @Volatile
        var failNextPutDocuments: Boolean = false

        @Volatile
        var failNextRemoveByIds: Boolean = false

        @Volatile
        var pausePutForNamespace: String? = null

        @Volatile
        var putEntered: CompletableDeferred<Unit>? = null

        @Volatile
        var putRelease: CompletableDeferred<Unit>? = null

        private fun checkNotClosed() {
            if (closed.get()) {
                val _ = postCloseInvocations.incrementAndGet()
            }
        }

        fun resetCounters() {
            queryDocumentIdsCalls.set(0)
            putDocumentsCalls.set(0)
            putDocumentBatches.clear()
            removeByIdsCalls.set(0)
            removeByNamespacesCalls.set(0)
            removeAllCalls.set(0)
            searchCalls.set(0)
        }

        override suspend fun putDocuments(documents: List<Any>) {
            checkNotClosed()
            val generics = documents.map { GenericDocument.fromDocumentClass(it) }
            val targetNs = pausePutForNamespace
            if (targetNs != null && generics.any { it.namespace == targetNs }) {
                val _ = putEntered?.complete(Unit)
                putRelease?.await()
            }
            checkNotClosed()
            val _ = putDocumentsCalls.incrementAndGet()
            val _ = putDocumentBatches.add(generics)
            if (failNextPutDocuments) {
                failNextPutDocuments = false
                error("Simulated transient putDocuments failure")
            }
            synchronized(storeLock) {
                for (generic in generics) {
                    store[generic.namespace to generic.id] = generic
                }
            }
        }

        override suspend fun removeByIds(namespace: String, ids: Set<String>) {
            checkNotClosed()
            val _ = removeByIdsCalls.incrementAndGet()
            if (failNextRemoveByIds) {
                failNextRemoveByIds = false
                error("Simulated transient removeByIds failure")
            }
            synchronized(storeLock) {
                for (id in ids) {
                    val _ = store.remove(namespace to id)
                }
            }
        }

        override suspend fun removeByNamespaces(namespaces: List<String>) {
            checkNotClosed()
            val _ = removeByNamespacesCalls.incrementAndGet()
            val target = namespaces.toSet()
            synchronized(storeLock) {
                val _ = store.entries.removeIf { it.key.first in target }
            }
        }

        override suspend fun removeAll() {
            checkNotClosed()
            val _ = removeAllCalls.incrementAndGet()
            synchronized(storeLock) {
                store.clear()
            }
        }

        override suspend fun queryDocumentIds(namespace: String): Set<String> {
            checkNotClosed()
            val _ = queryDocumentIdsCalls.incrementAndGet()
            return synchronized(storeLock) {
                store.keys
                    .asSequence()
                    .filter { it.first == namespace }
                    .map { it.second }
                    .toSet()
            }
        }

        override suspend fun search(
            query: String,
            namespaces: List<String>,
            limit: Int,
        ): List<GenericDocument> {
            checkNotClosed()
            val _ = searchCalls.incrementAndGet()
            val q = query.trim().lowercase(Locale.ROOT)
            val nsFilter = namespaces.toSet()
            val snapshot = synchronized(storeLock) { store.values.toList() }
            return snapshot
                .asSequence()
                .filter { nsFilter.isEmpty() || it.namespace in nsFilter }
                .filter { doc ->
                    if (q.isEmpty()) {
                        true
                    } else {
                        doc.propertyNames.any { prop ->
                            val singleMatch = doc.getPropertyString(prop)?.lowercase(Locale.ROOT)?.contains(q) == true
                            val arrayMatch = doc.getPropertyStringArray(prop)
                                ?.any { it.lowercase(Locale.ROOT).contains(q) } == true
                            singleMatch || arrayMatch
                        }
                    }
                }
                .take(limit)
                .toList()
        }

        override fun close() {
            closed.set(true)
            val _ = closeCalls.incrementAndGet()
            synchronized(storeLock) {
                store.clear()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun togglingOneFriendOnlineOutOf512SkipsQueryDocumentIdsAndWritesOnlyOneDocument() = runTest {
        val backend = InstrumentedAppSearchBackend()
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            backendFactory = { backend },
            initialMaxLandmarks = 256,
            initialMaxFriends = 512,
        )

        val accountScope = "agni_delta_512"
        val friends = (0 until 512).map { idx ->
            FriendIndexEntry(
                agentId = UUID(0L, idx.toLong() + 1L),
                displayName = "Resident $idx",
                online = idx % 2 == 0,
            )
        }

        // Cold sync: scans once and writes all 512 friends.
        assertTrue(manager.syncFriends(accountScope, friends))
        assertEquals(1, backend.queryDocumentIdsCalls.get())
        assertEquals(1, backend.putDocumentsCalls.get())
        assertEquals(512, backend.putDocumentBatches.single().size)

        backend.resetCounters()

        // Toggle 1 friend's online flag: warm sync performs 0 queryDocumentIds and writes exactly 1 doc.
        val toggledTarget = friends[17]
        val updatedFriends = friends.mapIndexed { idx, entry ->
            if (idx == 17) entry.copy(online = !entry.online) else entry
        }
        assertTrue(manager.syncFriends(accountScope, updatedFriends))
        assertEquals("Warm sync must skip queryDocumentIds", 0, backend.queryDocumentIdsCalls.get())
        assertEquals("Warm sync with no removals must skip removeByIds", 0, backend.removeByIdsCalls.get())
        assertEquals("Warm sync must call putDocuments once", 1, backend.putDocumentsCalls.get())
        assertEquals("Warm sync must write exactly 1 modified friend document", 1, backend.putDocumentBatches.single().size)
        val writtenDoc = backend.putDocumentBatches.single().single()
        assertEquals(toggledTarget.agentId.toString(), writtenDoc.id)
        assertEquals(!toggledTarget.online, writtenDoc.getPropertyBoolean("online"))

        // Repeat identical sync: 0 backend calls.
        backend.resetCounters()
        assertTrue(manager.syncFriends(accountScope, updatedFriends))
        assertEquals(0, backend.queryDocumentIdsCalls.get())
        assertEquals(0, backend.removeByIdsCalls.get())
        assertEquals(0, backend.putDocumentsCalls.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun searchAndDistinctNamespaceSyncsMakeProgressWhileFriendSyncIsPausedInBinderIo() = runTest {
        val backend = InstrumentedAppSearchBackend()
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            backendFactory = { backend },
        )
        val accountScope = "agni_concurrent"

        // Seed an initial landmark so search has a hit.
        assertTrue(
            manager.syncLandmarks(
                accountScope,
                listOf(
                    LandmarkIndexEntry(
                        id = "lm_seed",
                        name = "Crystal Plaza",
                        regionName = "Ahern",
                        x = 128,
                        y = 128,
                        z = 25,
                    ),
                ),
            ),
        )

        val friendNs = AppSearchNamespaces.friendNamespace(accountScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        backend.pausePutForNamespace = friendNs
        backend.putEntered = entered
        backend.putRelease = release

        val friendId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val friendSyncJob = launch {
            assertTrue(
                manager.syncFriends(
                    accountScope,
                    listOf(FriendIndexEntry(agentId = friendId, displayName = "Paused Friend", online = true)),
                ),
            )
        }

        // Wait until syncFriends is suspended inside putDocuments on friend_<scope>.
        withTimeout(5_000L) { entered.await() }

        // Concurrent search and syncOutfits must complete without waiting for syncFriends.
        val searchHits = withTimeout(5_000L) {
            manager.search("crystal", accountScope = accountScope)
        }
        assertEquals(1, searchHits.size)
        assertEquals("lm_seed", searchHits.single().id)

        val outfitSynced = withTimeout(5_000L) {
            manager.syncOutfits(
                accountScope,
                listOf(OutfitIndexEntry(folderId = outfitId, name = "Concurrent Look", itemCount = 6, pinned = true)),
            )
        }
        assertTrue("syncOutfits on distinct namespace must complete while syncFriends is paused", outfitSynced)
        assertFalse("syncFriends should still be suspended while latch is held", friendSyncJob.isCompleted)

        // Release friend sync and verify both documents are indexed.
        val _ = release.complete(Unit)
        withTimeout(5_000L) { friendSyncJob.join() }

        val allDocs = manager.search("", accountScope = accountScope, limit = 20)
        assertEquals(3, allDocs.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun closeDrainsInFlightCallsPreventsPostCloseBackendAccessAndPurgesInvalidateSnapshots() = runTest {
        val backends = CopyOnWriteArrayList<InstrumentedAppSearchBackend>()
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            backendFactory = {
                InstrumentedAppSearchBackend().also { backends.add(it) }
            },
        )
        val gridKey = GridCacheKey.fromIdentity("delta_grid", "https://delta.example.com:8002/")
        val accountScope = "${gridKey}_${AccountKey.of(gridKey, "Lifecycle Resident")}"
        val friendId = UUID.randomUUID()
        val friendEntry = FriendIndexEntry(agentId = friendId, displayName = "Drained Friend", online = true)

        // 1. Seed warm snapshot on backend #1.
        assertTrue(manager.syncFriends(accountScope, listOf(friendEntry)))
        val firstBackend = backends.single()
        firstBackend.resetCounters()

        // 2. Start an in-flight syncFriends paused in putDocuments, then invoke close() concurrently.
        val friendNs = AppSearchNamespaces.friendNamespace(accountScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        firstBackend.pausePutForNamespace = friendNs
        firstBackend.putEntered = entered
        firstBackend.putRelease = release

        val oldGeneration = manager.currentCloseGeneration
        val inFlightSync = async {
            manager.syncFriends(accountScope, listOf(friendEntry.copy(online = false)), oldGeneration)
        }
        withTimeout(5_000L) { entered.await() }

        val closeJob = launch {
            manager.close()
        }

        // Wait until close() has bumped closeGeneration, verifying close() has NOT closed backend while in-flight op is active.
        withTimeout(5_000L) {
            while (manager.currentCloseGeneration == oldGeneration) {
                kotlinx.coroutines.yield()
            }
        }
        assertFalse("backend.close() must wait for in-flight operation to drain", firstBackend.closed.get())

        // Stale-generation operation scheduled before close() must not invoke backend methods.
        assertFalse(manager.syncFriends(accountScope, listOf(friendEntry), oldGeneration))

        // Release in-flight op; close() should drain and close backend #1 with 0 post-close invocations.
        val _ = release.complete(Unit)
        assertTrue(withTimeout(5_000L) { inFlightSync.await() })
        withTimeout(5_000L) { closeJob.join() }

        assertTrue("backend.close() must have completed after drain", firstBackend.closed.get())
        assertEquals(1, firstBackend.closeCalls.get())
        assertEquals("No backend method may be invoked after backend.close()", 0, firstBackend.postCloseInvocations.get())

        // 3. Reopening after close() must treat namespaces as cold (queryDocumentIds called) and re-index.
        assertTrue(manager.syncFriends(accountScope, listOf(friendEntry)))
        val secondBackend = backends.last()
        assertEquals(1, secondBackend.queryDocumentIdsCalls.get())
        assertEquals(1, secondBackend.putDocumentsCalls.get())

        // 4. clearAccount invalidates snapshots so next sync reconciles cold.
        assertTrue(manager.clearAccount(accountScope))
        secondBackend.resetCounters()
        assertTrue(manager.syncFriends(accountScope, listOf(friendEntry)))
        assertEquals("clearAccount must invalidate namespace snapshot", 1, secondBackend.queryDocumentIdsCalls.get())
        assertEquals(1, secondBackend.putDocumentsCalls.get())

        // 5. clearGrid invalidates snapshots so next sync reconciles cold.
        assertTrue(manager.clearGrid(gridKey))
        secondBackend.resetCounters()
        assertTrue(manager.syncFriends(accountScope, listOf(friendEntry)))
        assertEquals("clearGrid must invalidate namespace snapshot", 1, secondBackend.queryDocumentIdsCalls.get())
        assertEquals(1, secondBackend.putDocumentsCalls.get())

        // 6. clearAll invalidates snapshots so next sync reconciles cold.
        assertTrue(manager.clearAll())
        secondBackend.resetCounters()
        assertTrue(manager.syncFriends(accountScope, listOf(friendEntry)))
        assertEquals("clearAll must invalidate namespace snapshot", 1, secondBackend.queryDocumentIdsCalls.get())
        assertEquals(1, secondBackend.putDocumentsCalls.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun transientPutOrRemoveErrorInvalidatesSnapshotSoNextSyncReconciles() = runTest {
        val backend = InstrumentedAppSearchBackend()
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            backendFactory = { backend },
        )
        val accountScope = "agni_recovery"
        val friendA = UUID.randomUUID()
        val friendB = UUID.randomUUID()

        // Cold initial sync with A and B.
        assertTrue(
            manager.syncFriends(
                accountScope,
                listOf(
                    FriendIndexEntry(agentId = friendA, displayName = "Alice", online = true),
                    FriendIndexEntry(agentId = friendB, displayName = "Bob", online = false),
                ),
            ),
        )
        backend.resetCounters()

        // 1. Transient putDocuments failure on warm update for Bob.
        backend.failNextPutDocuments = true
        assertTrue(
            manager.syncFriends(
                accountScope,
                listOf(
                    FriendIndexEntry(agentId = friendA, displayName = "Alice", online = true),
                    FriendIndexEntry(agentId = friendB, displayName = "Bob", online = true),
                ),
            ),
        )
        // Bob is still offline in backend because putDocuments threw.
        val bobAfterFail = manager.search("Bob", accountScope = accountScope).single()
        assertFalse(bobAfterFail.getPropertyBoolean("online"))

        // Next sync must run cold (queryDocumentIds == 1) and reconcile Bob to online=true.
        backend.resetCounters()
        assertTrue(
            manager.syncFriends(
                accountScope,
                listOf(
                    FriendIndexEntry(agentId = friendA, displayName = "Alice", online = true),
                    FriendIndexEntry(agentId = friendB, displayName = "Bob", online = true),
                ),
            ),
        )
        assertEquals("Failed putDocuments must invalidate snapshot", 1, backend.queryDocumentIdsCalls.get())
        assertTrue(manager.search("Bob", accountScope = accountScope).single().getPropertyBoolean("online"))

        // 2. Transient removeByIds failure when removing Bob on warm sync.
        backend.resetCounters()
        backend.failNextRemoveByIds = true
        assertTrue(
            manager.syncFriends(
                accountScope,
                listOf(FriendIndexEntry(agentId = friendA, displayName = "Alice", online = true)),
            ),
        )
        // Bob is still present because removeByIds threw.
        assertEquals(2, manager.search("", accountScope = accountScope).size)

        // Next sync must run cold (queryDocumentIds == 1) and remove stale Bob.
        backend.resetCounters()
        assertTrue(
            manager.syncFriends(
                accountScope,
                listOf(FriendIndexEntry(agentId = friendA, displayName = "Alice", online = true)),
            ),
        )
        assertEquals("Failed removeByIds must invalidate snapshot", 1, backend.queryDocumentIdsCalls.get())
        assertEquals(1, backend.removeByIdsCalls.get())
        val remaining = manager.search("", accountScope = accountScope)
        assertEquals(1, remaining.size)
        assertEquals(friendA.toString(), remaining.single().id)
    }
}
