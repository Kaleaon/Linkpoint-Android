package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.webkit.WebView
import androidx.appsearch.app.GenericDocument
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.LindenLedgerRecord
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.WebViewProfileBackend
import app.linkpoint.viewer.data.savePassword
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchNamespaces
import app.linkpoint.viewer.search.AppSearchSessionBackend
import app.linkpoint.viewer.search.AppSearchStorageKind
import app.linkpoint.viewer.search.LandmarkIndexEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostClearHistoryRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("clear_history_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_clear_history_$name") { key }
        return ViewerHost(
            app,
            Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets),
        ).also { createdHosts += it }
    }

    private class RecordingWebViewBackend(
        private val multiProfile: Boolean = true,
        private val existingProfiles: MutableList<String> = mutableListOf(),
        private val onClearProfile: ((String) -> Unit)? = null,
    ) : WebViewProfileBackend {
        val clearedProfiles = mutableListOf<String>()
        val deletedProfiles = mutableListOf<String>()
        var defaultClearCalls = 0

        override fun isMultiProfileSupported(): Boolean = multiProfile

        override fun setProfile(webView: WebView, profileName: String) = Unit

        override fun getAllProfileNames(): List<String> = existingProfiles.toList()

        override fun clearProfileData(profileName: String) {
            onClearProfile?.invoke(profileName)
            val _ = clearedProfiles.add(profileName)
        }

        override fun deleteProfile(profileName: String): Boolean {
            val _ = deletedProfiles.add(profileName)
            val _ = existingProfiles.remove(profileName)
            return true
        }

        override fun clearDefaultProfileData() {
            defaultClearCalls++
        }

        override fun clearWebViewHttpCache(webView: WebView) = Unit
    }

    private class FakeAppSearchBackend(
        var failRemoveByNamespaces: Boolean = false,
        var failRemoveAll: Boolean = false,
    ) : AppSearchSessionBackend {
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.LOCAL
        val docsByNamespace = LinkedHashMap<String, LinkedHashSet<String>>()

        override suspend fun putDocuments(documents: List<Any>) {
            for (doc in documents) {
                val ns = doc.javaClass.getMethod("getNamespace").invoke(doc) as String
                val id = doc.javaClass.getMethod("getId").invoke(doc) as String
                val _ = docsByNamespace.getOrPut(ns) { LinkedHashSet() }.add(id)
            }
        }

        override suspend fun removeByIds(namespace: String, ids: Set<String>) {
            val _ = docsByNamespace[namespace]?.removeAll(ids)
        }

        override suspend fun removeByNamespaces(namespaces: List<String>) {
            if (failRemoveByNamespaces) {
                throw IllegalStateException("Simulated AppSearch removeByNamespaces failure")
            }
            for (ns in namespaces) {
                val _ = docsByNamespace.remove(ns)
            }
        }

        override suspend fun removeAll() {
            if (failRemoveAll) {
                throw IllegalStateException("Simulated AppSearch removeAll failure")
            }
            docsByNamespace.clear()
        }

        override suspend fun queryDocumentIds(namespace: String): Set<String> = docsByNamespace[namespace]?.toSet() ?: emptySet()

        override suspend fun search(query: String, namespaces: List<String>, limit: Int): List<GenericDocument> = emptyList()

        override fun close() = Unit
    }

    @Test
    fun clearWebViewStoragePreserves3dAssetCachesForActiveAndAllGrids() = runBlocking {
        withTimeout(15_000L) {
            val host = createHost("webview_preserves_3d")
            val activeKey = GridCacheKey.sanitize(host.activeGridCacheKey.value)
            val activeProfile = "grid_$activeKey"
            val otherProfile = "grid_osgrid"
            val backend = RecordingWebViewBackend(
                multiProfile = true,
                existingProfiles = mutableListOf(activeProfile, otherProfile),
            )
            host.webViewStorage.backend = backend

            val textureKey = "tex_${UUID.randomUUID()}"
            val meshKey = "mesh_${UUID.randomUUID()}"
            val texturePayload = ByteArray(2048) { 0x4A }
            val meshPayload = ByteArray(4096) { 0x5B }
            host.caches.textures.put(textureKey, texturePayload)
            host.caches.meshesAssets.put(meshKey, meshPayload)

            host.clearActiveGridWebViewStorage()

            assertTrue("Expected active grid profile to be cleared", activeProfile in backend.clearedProfiles)
            assertTrue("Expected inactive grid profile to remain untouched", otherProfile !in backend.clearedProfiles)
            assertNotNull("Texture cache must remain intact", host.caches.textures.get(textureKey))
            assertNotNull("Mesh cache must remain intact", host.caches.meshesAssets.get(meshKey))

            host.clearAllGridsWebViewStorage()

            assertTrue("Expected all-grids clear to purge other profile", otherProfile in backend.clearedProfiles)
            assertTrue("Expected default profile clear on all-grids clear", backend.defaultClearCalls >= 1)
            assertNotNull("Texture cache must remain intact after all-grids WebView clear", host.caches.textures.get(textureKey))
            assertNotNull("Mesh cache must remain intact after all-grids WebView clear", host.caches.meshesAssets.get(meshKey))
        }
    }

    @Test
    fun clearSelectedHistoryPartialSelectionOnlyWipesCheckedCategories() = runBlocking {
        withTimeout(15_000L) {
            val host = createHost("partial_selection")
            val activeKey = GridCacheKey.sanitize(host.activeGridCacheKey.value)
            val otherGridKey = if (activeKey == Grid.OSGRID.key) Grid.ADITI.key else Grid.OSGRID.key

            val backend = RecordingWebViewBackend(
                multiProfile = true,
                existingProfiles = mutableListOf("grid_$activeKey", "grid_$otherGridKey"),
            )
            host.webViewStorage.backend = backend

            val activeTp = listOf(TeleportHistoryEntry(regionName = "Ahern", regionHandle = 1L, x = 128f, y = 128f, z = 25f, timestampMs = 1_000L))
            val otherTp = listOf(TeleportHistoryEntry(regionName = "Wright Plaza", regionHandle = 2L, x = 128f, y = 128f, z = 25f, timestampMs = 2_000L))
            host.prefs.saveRecentTeleportLocations(host.prefs.gridKey, activeTp)
            host.recentTeleportLocations.value = activeTp
            host.prefs.saveRecentTeleportLocations(otherGridKey, otherTp)

            val accountKey = host.activeAccountKey()
            host.chatLogStore.append(
                accountKey,
                ChatLogRecord(
                    timestampMs = 1_000L,
                    channelKey = "local",
                    channelLabel = "Local",
                    senderName = "Tester",
                    message = "hello world",
                    outgoing = false,
                ),
            )
            val _ = host.lindenLedgerStore.upsert(
                accountKey,
                LindenLedgerRecord(
                    recordKey = "tx-1",
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = UUID.randomUUID(),
                    targetName = "DJ",
                    isResident = true,
                    amount = 25,
                    description = "Tip jar",
                    balanceAfter = 100,
                    timestampMs = 1_000L,
                ),
            )
            host.prefs.savePassword(activeKey, "Test Resident", "secret123")
            host.savedPasswordCount.value = host.prefs.savedPasswordCount()

            val result = host.clearSelectedHistory(
                ClearHistoryRequest(
                    scope = ClearHistoryScope.ACTIVE_GRID,
                    categories = setOf(
                        ClearHistoryCategory.TELEPORT_HISTORY,
                        ClearHistoryCategory.WEB_MEDIA_COOKIES,
                    ),
                ),
            )

            assertEquals(
                setOf(ClearHistoryCategory.TELEPORT_HISTORY, ClearHistoryCategory.WEB_MEDIA_COOKIES),
                result.clearedCategories,
            )
            assertTrue(host.recentTeleportLocations.value.isEmpty())
            assertEquals(1, host.prefs.loadRecentTeleportLocations(otherGridKey).size)
            assertTrue("grid_$activeKey" in backend.clearedProfiles)
            assertTrue("grid_$otherGridKey" !in backend.clearedProfiles)

            // Unchecked categories must remain intact.
            assertEquals(1, host.loadChatLogWindow(limit = 10).totalStoredCount)
            assertEquals(1, host.lindenLedgerStore.loadAll(accountKey).size)
            assertEquals(1, host.savedPasswordCount.value)
        }
    }

    @Test
    fun clearSelectedHistoryAllGridsClearsCrossGridAndSelectedAccountStores() = runBlocking {
        withTimeout(15_000L) {
            val host = createHost("all_grids_clear")
            val activeKey = GridCacheKey.sanitize(host.activeGridCacheKey.value)
            val otherGridKey = if (activeKey == Grid.OSGRID.key) Grid.ADITI.key else Grid.OSGRID.key

            val fakeSearch = FakeAppSearchBackend()
            host.appSearchIndexManager = AppSearchIndexManager(
                context = ApplicationProvider.getApplicationContext(),
                backendFactory = { fakeSearch },
            )
            val hashA = "a".repeat(64)
            val hashB = "b".repeat(64)
            val scopeActive = "${activeKey}_$hashA"
            val scopeOther = "${otherGridKey}_$hashB"
            val _ = host.appSearchIndexManager.syncLandmarks(
                accountScope = scopeActive,
                landmarks = listOf(LandmarkIndexEntry("lm-1", "Home", "Ahern", 128, 128, 25)),
            )
            val _ = host.appSearchIndexManager.syncLandmarks(
                accountScope = scopeOther,
                landmarks = listOf(LandmarkIndexEntry("lm-2", "Plaza", "Wright", 128, 128, 25)),
            )
            assertEquals(1, host.appSearchIndexManager.indexedDocumentCount(activeKey))
            assertEquals(2, host.appSearchIndexManager.indexedDocumentCount(null))

            val activeTp = listOf(TeleportHistoryEntry(regionName = "Ahern", regionHandle = 1L, x = 128f, y = 128f, z = 25f, timestampMs = 1_000L))
            val otherTp = listOf(TeleportHistoryEntry(regionName = "Wright Plaza", regionHandle = 2L, x = 128f, y = 128f, z = 25f, timestampMs = 2_000L))
            host.prefs.saveRecentTeleportLocations(host.prefs.gridKey, activeTp)
            host.recentTeleportLocations.value = activeTp
            host.prefs.saveRecentTeleportLocations(otherGridKey, otherTp)

            val accountKey = host.activeAccountKey()
            host.chatLogStore.append(
                accountKey,
                ChatLogRecord(
                    timestampMs = 1_000L,
                    channelKey = "local",
                    channelLabel = "Local",
                    senderName = "Tester",
                    message = "hello",
                    outgoing = false,
                ),
            )
            val _ = host.lindenLedgerStore.upsert(
                accountKey,
                LindenLedgerRecord(
                    recordKey = "tx-1",
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = UUID.randomUUID(),
                    targetName = "Merchant",
                    isResident = true,
                    amount = 50,
                    description = "Shop",
                    balanceAfter = 200,
                    timestampMs = 1_000L,
                ),
            )
            host.lindenLedger.bindAccount(accountKey)
            host.prefs.savePassword(activeKey, "Test Resident", "secret123")
            host.savedPasswordCount.value = host.prefs.savedPasswordCount()

            val allCategories = setOf(
                ClearHistoryCategory.TELEPORT_HISTORY,
                ClearHistoryCategory.SYSTEM_SEARCH_INDEX,
                ClearHistoryCategory.CHAT_IM_LOGS,
                ClearHistoryCategory.LINDEN_TRANSACTIONS,
                ClearHistoryCategory.SAVED_PASSWORDS,
            )
            val result = host.clearSelectedHistory(
                ClearHistoryRequest(
                    scope = ClearHistoryScope.ALL_GRIDS,
                    categories = allCategories,
                ),
            )

            assertEquals(allCategories, result.clearedCategories)
            assertTrue(host.recentTeleportLocations.value.isEmpty())
            assertEquals(0, host.prefs.countAllRecentTeleportLocations())
            assertEquals(0, host.appSearchIndexManager.indexedDocumentCount(null))
            assertTrue(fakeSearch.docsByNamespace.isEmpty())
            assertEquals(0, host.loadChatLogWindow(limit = 10).totalStoredCount)
            assertTrue(host.lindenLedgerStore.loadAll(accountKey).isEmpty())
            assertTrue(host.lindenLedger.ledgerEntries.value.isEmpty())
            assertEquals(0, host.savedPasswordCount.value)
            assertEquals(
                AppSearchNamespaces.landmarkNamespace(scopeActive).startsWith("landmark_"),
                true,
            )
            assertTrue(result.failedCategories.isEmpty())
        }
    }

    @Test
    fun clearSelectedHistoryRecordsAppSearchFalseReturnInFailedCategoriesAndContinues() = runBlocking {
        withTimeout(15_000L) {
            val host = createHost("appsearch_false_return")
            val activeKey = GridCacheKey.sanitize(host.activeGridCacheKey.value)

            val fakeSearch = FakeAppSearchBackend(
                failRemoveByNamespaces = true,
                failRemoveAll = true,
            )
            host.appSearchIndexManager = AppSearchIndexManager(
                context = ApplicationProvider.getApplicationContext(),
                backendFactory = { fakeSearch },
            )
            val scopeActive = "${activeKey}_${"a".repeat(64)}"
            val _ = host.appSearchIndexManager.syncLandmarks(
                accountScope = scopeActive,
                landmarks = listOf(LandmarkIndexEntry("lm-1", "Home", "Ahern", 128, 128, 25)),
            )
            assertEquals(1, host.appSearchIndexManager.indexedDocumentCount(activeKey))

            val activeTp = listOf(
                TeleportHistoryEntry(regionName = "Ahern", regionHandle = 1L, x = 128f, y = 128f, z = 25f, timestampMs = 1_000L),
            )
            host.prefs.saveRecentTeleportLocations(host.prefs.gridKey, activeTp)
            host.recentTeleportLocations.value = activeTp

            val activeGridResult = host.clearSelectedHistory(
                ClearHistoryRequest(
                    scope = ClearHistoryScope.ACTIVE_GRID,
                    categories = setOf(
                        ClearHistoryCategory.TELEPORT_HISTORY,
                        ClearHistoryCategory.SYSTEM_SEARCH_INDEX,
                    ),
                ),
            )

            assertEquals(setOf(ClearHistoryCategory.TELEPORT_HISTORY), activeGridResult.clearedCategories)
            assertEquals(setOf(ClearHistoryCategory.SYSTEM_SEARCH_INDEX), activeGridResult.failedCategories)
            assertTrue(host.recentTeleportLocations.value.isEmpty())
            assertEquals(1, host.appSearchIndexManager.indexedDocumentCount(activeKey))

            val allGridsResult = host.clearSelectedHistory(
                ClearHistoryRequest(
                    scope = ClearHistoryScope.ALL_GRIDS,
                    categories = setOf(ClearHistoryCategory.SYSTEM_SEARCH_INDEX),
                ),
            )

            assertTrue(allGridsResult.clearedCategories.isEmpty())
            assertEquals(setOf(ClearHistoryCategory.SYSTEM_SEARCH_INDEX), allGridsResult.failedCategories)
            assertEquals(1, host.appSearchIndexManager.indexedDocumentCount(null))
        }
    }

    @Test
    fun clearSelectedHistoryCatchesCategoryExceptionRecordsFailureAndContinuesRemaining() = runBlocking {
        withTimeout(15_000L) {
            val host = createHost("category_exception_continues")
            val activeKey = GridCacheKey.sanitize(host.activeGridCacheKey.value)

            host.webViewStorage.backend = RecordingWebViewBackend(
                multiProfile = true,
                existingProfiles = mutableListOf("grid_$activeKey"),
                onClearProfile = { throw IllegalStateException("WebView profile locked") },
            )
            val activeTp = listOf(
                TeleportHistoryEntry(regionName = "Ahern", regionHandle = 1L, x = 128f, y = 128f, z = 25f, timestampMs = 1_000L),
            )
            host.prefs.saveRecentTeleportLocations(host.prefs.gridKey, activeTp)
            host.recentTeleportLocations.value = activeTp
            host.prefs.savePassword(activeKey, "Test Resident", "secret123")
            host.savedPasswordCount.value = host.prefs.savedPasswordCount()

            val result = host.clearSelectedHistory(
                ClearHistoryRequest(
                    scope = ClearHistoryScope.ACTIVE_GRID,
                    categories = setOf(
                        ClearHistoryCategory.TELEPORT_HISTORY,
                        ClearHistoryCategory.WEB_MEDIA_COOKIES,
                        ClearHistoryCategory.SAVED_PASSWORDS,
                    ),
                ),
            )

            assertEquals(
                setOf(ClearHistoryCategory.TELEPORT_HISTORY, ClearHistoryCategory.SAVED_PASSWORDS),
                result.clearedCategories,
            )
            assertEquals(setOf(ClearHistoryCategory.WEB_MEDIA_COOKIES), result.failedCategories)
            assertTrue(host.recentTeleportLocations.value.isEmpty())
            assertEquals(0, host.savedPasswordCount.value)
        }
    }

    @Test
    fun clearSelectedHistoryRethrowsCancellationExceptionWithoutClearingRemainingCategories() = runBlocking {
        withTimeout(15_000L) {
            val host = createHost("cancellation_rethrow")
            val activeKey = GridCacheKey.sanitize(host.activeGridCacheKey.value)

            host.webViewStorage.backend = RecordingWebViewBackend(
                multiProfile = true,
                existingProfiles = mutableListOf("grid_$activeKey"),
                onClearProfile = { throw CancellationException("Cancelled mid-clear") },
            )
            host.prefs.savePassword(activeKey, "Test Resident", "secret123")
            host.savedPasswordCount.value = host.prefs.savedPasswordCount()

            var caughtCancellation = false
            try {
                val _ = host.clearSelectedHistory(
                    ClearHistoryRequest(
                        scope = ClearHistoryScope.ACTIVE_GRID,
                        categories = setOf(
                            ClearHistoryCategory.WEB_MEDIA_COOKIES,
                            ClearHistoryCategory.SAVED_PASSWORDS,
                        ),
                    ),
                )
                fail("Expected CancellationException to be rethrown")
            } catch (_: CancellationException) {
                caughtCancellation = true
            }

            assertTrue(caughtCancellation)
            assertFalse(host.savedPasswordCount.value == 0)
        }
    }
}
