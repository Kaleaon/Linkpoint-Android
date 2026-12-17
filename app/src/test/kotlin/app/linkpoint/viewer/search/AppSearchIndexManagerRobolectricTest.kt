package app.linkpoint.viewer.search

import android.os.Build
import androidx.appsearch.app.GenericDocument
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.CachedOutfitMetadataCodec
import app.linkpoint.viewer.ui.OfflineCompanionHubLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class AppSearchIndexManagerRobolectricTest {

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
                            doc.getPropertyString(prop)?.lowercase(Locale.ROOT)?.contains(q) == true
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
    fun platformAndLocalFallbackInitializeCleanlyWithoutCrashingAcrossApiLevels() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        val api29Manager = AppSearchIndexManager(
            context = app,
            ioDispatcher = Dispatchers.IO,
            sdkIntProvider = { Build.VERSION_CODES.Q },
        )
        val api29Kind = api29Manager.initialize()
        assertTrue(
            "API < 31 must never select PLATFORM storage (got $api29Kind)",
            api29Kind != AppSearchStorageKind.PLATFORM,
        )
        api29Manager.close()

        val api35Manager = AppSearchIndexManager(
            context = app,
            ioDispatcher = Dispatchers.IO,
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )
        val api35Kind = api35Manager.initialize()
        assertTrue(
            "API 35 initialization must return a valid storage kind without crashing",
            api35Kind in AppSearchStorageKind.entries,
        )
        api35Manager.close()
    }

    @Test
    fun syncsLandmarksFriendsAndCappedOutfitsWithIncrementalRemovalAndAccountIsolation() = runBlocking {
        val backend = InMemoryAppSearchBackend(AppSearchStorageKind.PLATFORM)
        val manager = AppSearchIndexManager(
            context = null,
            ioDispatcher = Dispatchers.IO,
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
}
