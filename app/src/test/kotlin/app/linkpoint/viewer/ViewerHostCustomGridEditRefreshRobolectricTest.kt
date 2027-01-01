package app.linkpoint.viewer

import android.content.Context
import androidx.appsearch.app.GenericDocument
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsBlobNamespace
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.addPendingGridStoragePurge
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadPendingGridStoragePurges
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.removePendingGridStoragePurge
import app.linkpoint.viewer.data.saveContacts
import app.linkpoint.viewer.data.setTosAccepted
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.data.updateCustomGrid
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchSessionBackend
import app.linkpoint.viewer.search.AppSearchStorageKind
import app.linkpoint.viewer.search.LandmarkIndexEntry
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.net.InetSocketAddress
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostCustomGridEditRefreshRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class SimpleInMemorySearchBackend(
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.PLATFORM,
    ) : AppSearchSessionBackend {
        private val store = LinkedHashMap<Pair<String, String>, GenericDocument>()

        @Volatile
        private var removeByNamespacesPause: Pair<CountDownLatch, CountDownLatch>? = null

        fun armPauseOnNextRemoveByNamespaces(): Pair<CountDownLatch, CountDownLatch> {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            removeByNamespacesPause = entered to release
            return entered to release
        }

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
            val pause = removeByNamespacesPause
            if (pause != null) {
                removeByNamespacesPause = null
                pause.first.countDown()
                val _ = pause.second.await(10, TimeUnit.SECONDS)
            }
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
                .filter { it.namespace in nsFilter }
                .filter { doc ->
                    if (q.isEmpty()) return@filter true
                    doc.propertyNames.any { prop ->
                        doc.getPropertyString(prop)?.lowercase(Locale.ROOT)?.contains(q) == true
                    }
                }
                .take(limit)
                .toList()
        }

        override fun close() = Unit
    }

    private fun awaitActiveGridCacheKey(host: ViewerHost, expectedKey: String) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.activeGridCacheKey.first { it == expectedKey }
            }
        }
    }

    private fun awaitGridCacheIdleBlocking(host: ViewerHost) {
        runBlocking {
            withTimeout(10_000L) {
                host.awaitGridCacheIdle()
            }
        }
    }

    private fun startGridInfoServer(gridName: String, welcomeUrl: String): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = """
                <gridinfo>
                    <gridname>$gridName</gridname>
                    <login>http://127.0.0.1:${server.address.port}/</login>
                    <welcome>$welcomeUrl</welcome>
                </gridinfo>
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        return server
    }

    private fun buildReminder(id: String, gridScope: String, nowMs: Long): ScheduledEventReminder = ScheduledEventReminder(
        id = id,
        title = "Event $id",
        regionName = "Welcome",
        localX = 128,
        localY = 128,
        localZ = 25,
        slurl = "secondlife://Welcome/128/128/25",
        startTimeUtcMs = nowMs + 2L * 60L * 60_000L,
        endTimeUtcMs = nowMs + 3L * 60L * 60_000L,
        leadTimeMinutes = 15,
        triggerAtUtcMs = nowMs + 105L * 60_000L,
        gridScope = gridScope,
    )

    @Test
    fun refreshCustomGridUpdatesMetadataInPlaceWithoutWipingSavedAccountsOrCredentials() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val revision = AtomicInteger(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val rev = revision.get()
            val body = """
                <gridinfo>
                    <gridname>Wolf Territories</gridname>
                    <gridnick>wolf</gridnick>
                    <login>http://127.0.0.1:${server.address.port}/</login>
                    <welcome>https://wolfterritories.example/welcome-v$rev</welcome>
                    <destinations>https://wolfterritories.example/destinations-v$rev</destinations>
                    <register>https://wolfterritories.example/register-v$rev</register>
                    <password>https://wolfterritories.example/password-v$rev</password>
                    <help>https://wolfterritories.example/help-v$rev</help>
                </gridinfo>
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/"
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = baseUrl,
                        customLabel = "Wolf Territories",
                        allowCleartextCaps = true,
                        allowInsecureTls = true,
                    )
                }
            }
            val account = SavedAccountProfile(
                gridKey = added.key,
                gridLabel = added.label,
                residentName = "Alice Wolf",
            )
            val _ = prefs.upsertSavedAccount(account)
            host.savedAccounts.value = prefs.loadSavedAccounts()
            val mfaKey = AccountKey.mfaStorageKey(added.key, account.residentName)
            val pwdKey = AccountKey.passwordStorageKey(added.key, account.residentName)
            prefs.sp.edit()
                .putString(mfaKey, "mfa-token-1")
                .putString(pwdKey, "pwd-cipher-1")
                .apply()
            prefs.setTosAccepted(added.key, true)

            assertEquals("https://wolfterritories.example/welcome-v1", added.splashUrl)

            revision.set(2)
            val refreshed = runBlocking {
                withTimeout(10_000L) {
                    host.refreshCustomGrid(existingKey = added.key)
                }
            }

            assertEquals(added.key, refreshed.key)
            assertEquals("https://wolfterritories.example/welcome-v2", refreshed.splashUrl)
            assertEquals("https://wolfterritories.example/destinations-v2", refreshed.destinationsUrl)
            assertEquals("https://wolfterritories.example/register-v2", refreshed.registerUrl)
            assertEquals("https://wolfterritories.example/password-v2", refreshed.passwordUrl)
            assertEquals("https://wolfterritories.example/help-v2", refreshed.helpUrl)
            assertTrue(refreshed.allowCleartextCaps)
            assertTrue(refreshed.allowInsecureTls)
            assertEquals(refreshed, host.activeGrid.value)

            // Saved accounts, credentials, MFA tokens, and ToS remain completely intact.
            assertEquals(listOf(account), prefs.loadSavedAccounts())
            assertEquals("mfa-token-1", prefs.sp.getString(mfaKey, null))
            assertEquals("pwd-cipher-1", prefs.sp.getString(pwdKey, null))
            assertTrue(prefs.tosAccepted(added.key))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun refreshCustomGridFailsWithoutAlteringSavedStateWhenGridInfoUnreachable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val savedGrid = Grid(
                key = "custom-unreachable-test",
                label = "Unreachable Grid",
                loginUrl = "http://127.0.0.1:${server.address.port}/",
                splashUrl = "https://existing.example/welcome",
                helpUrl = "https://existing.example/help",
                allowCleartextCaps = true,
            )
            val _ = prefs.addCustomGrid(savedGrid)
            host.customGrids.value = prefs.loadCustomGrids()

            val failure = runCatching {
                runBlocking {
                    withTimeout(10_000L) {
                        host.refreshCustomGrid(existingKey = savedGrid.key)
                    }
                }
            }.exceptionOrNull()

            assertTrue("Expected failure when /get_grid_info returns 404", failure is IllegalStateException)
            val persisted = prefs.loadCustomGrids().first { it.key == savedGrid.key }
            assertEquals(savedGrid, persisted)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun updateCustomGridChangesEndpointCacheNamespaceWhileKeepingAccountsBoundToGridKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val server1 = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server1.createContext("/get_grid_info") { exchange ->
            val body = """
                <gridinfo>
                    <gridname>Endpoint One</gridname>
                    <login>http://127.0.0.1:${server1.address.port}/</login>
                    <welcome>https://one.example/welcome</welcome>
                </gridinfo>
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val server2 = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server2.createContext("/get_grid_info") { exchange ->
            val body = """
                <gridinfo>
                    <gridname>Endpoint Two</gridname>
                    <login>http://127.0.0.1:${server2.address.port}/</login>
                    <welcome>https://two.example/welcome</welcome>
                </gridinfo>
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server1.start()
        server2.start()
        try {
            val initial = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Migrating Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldCacheKey = GridCacheKey.fromGrid(initial)
            awaitActiveGridCacheKey(host, oldCacheKey)

            val account = SavedAccountProfile(
                gridKey = initial.key,
                gridLabel = initial.label,
                residentName = "Bob Migrator",
            )
            val _ = prefs.upsertSavedAccount(account)
            host.savedAccounts.value = prefs.loadSavedAccounts()

            val updated = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = initial.key,
                        rawUri = "http://127.0.0.1:${server2.address.port}/",
                        customLabel = "Migrating Grid v2",
                        allowCleartextCaps = true,
                        allowInsecureTls = true,
                    )
                }
            }
            val newCacheKey = GridCacheKey.fromGrid(updated)
            assertNotEquals(oldCacheKey, newCacheKey)
            awaitActiveGridCacheKey(host, newCacheKey)

            assertEquals(initial.key, updated.key)
            assertEquals("Migrating Grid v2", updated.label)
            assertEquals("https://two.example/welcome", updated.splashUrl)
            assertTrue(updated.allowCleartextCaps)
            assertTrue(updated.allowInsecureTls)
            assertEquals(newCacheKey, prefs.activeGridCacheKey)
            assertEquals(newCacheKey, host.activeGridCacheKey.value)
            assertEquals(listOf(account), prefs.loadSavedAccounts())
            assertEquals(initial.key, prefs.loadSavedAccounts().single().gridKey)
        } finally {
            server1.stop(0)
            server2.stop(0)
        }
    }

    @Test
    fun updateAndRefreshRejectPresetGrids() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val agniUpdateErr = runCatching {
            runBlocking {
                host.updateCustomGrid(
                    existingKey = Grid.AGNI.key,
                    rawUri = Grid.AGNI.loginUrl,
                    customLabel = "Tampered Agni",
                )
            }
        }.exceptionOrNull()
        assertTrue(agniUpdateErr is IllegalArgumentException)

        val aditiRefreshErr = runCatching {
            runBlocking {
                host.refreshCustomGrid(existingKey = Grid.ADITI.key)
            }
        }.exceptionOrNull()
        assertTrue(aditiRefreshErr is IllegalArgumentException)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun updateCustomGridPurgesOldGridCacheKeyStorageWhilePreservingCredentialsAndLegacyChatLogs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = SimpleInMemorySearchBackend()
        val testSearchManager = AppSearchIndexManager(
            context = app,
            // In-memory backend has no Binder or network suspension. Its work can
            // run eagerly on the test scheduler while the real grid HTTP jobs complete.
            ioDispatcher = UnconfinedTestDispatcher(),
            backendFactory = { searchBackend },
        )
        val fakeWebView = FakeWebViewProfileBackend(multiProfileSupported = true)
        host.appSearchIndexManager = testSearchManager
        host.webViewStorage.backend = fakeWebView

        val server1 = startGridInfoServer("Old Endpoint", "https://old.example/welcome")
        val server2 = startGridInfoServer("New Endpoint", "https://new.example/welcome")
        try {
            val initial = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Migrating Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldCacheKey = GridCacheKey.fromGrid(initial)
            awaitActiveGridCacheKey(host, oldCacheKey)
            awaitGridCacheIdleBlocking(host)

            val account = SavedAccountProfile(
                gridKey = initial.key,
                gridLabel = initial.label,
                residentName = "Alice Migrator",
            )
            val _ = prefs.upsertSavedAccount(account)
            host.savedAccounts.value = prefs.loadSavedAccounts()
            val pwdKey = AccountKey.passwordStorageKey(initial.key, account.residentName)
            val mfaKey = AccountKey.mfaStorageKey(initial.key, account.residentName)
            prefs.sp.edit {
                putString(pwdKey, "encrypted-pwd")
                putString(mfaKey, "encrypted-mfa")
            }
            prefs.setTosAccepted(initial.key, true)

            val oldAccountScope = prefs.canonicalAccountScope(initial.key, account.residentName)
            val legacyAccountKey = "${initial.key}_${account.residentName}"
            val agniCacheKey = GridCacheKey.fromGrid(Grid.AGNI)
            val agniAccountScope = prefs.canonicalAccountScope(Grid.AGNI.key, account.residentName)

            // Seed disk cache, WebView profile, AppSearch, filesDir stores, and event reminders.
            val oldCacheFile = File(host.caches.gridDirectory(oldCacheKey).apply { mkdirs() }, "orphaned.dat")
            oldCacheFile.writeBytes(ByteArray(64) { 3 })
            val oldWebViewProfile = GridWebViewStorageManager.profileNameForGridKey(oldCacheKey)
            val _ = fakeWebView.profiles.add(oldWebViewProfile)

            runBlocking {
                assertTrue(
                    testSearchManager.syncLandmarks(
                        oldAccountScope,
                        listOf(LandmarkIndexEntry(id = "lm_old", name = "Old Landmark", regionName = "OldRegion", x = 128, y = 128, z = 25)),
                    ),
                )
                assertTrue(
                    testSearchManager.syncLandmarks(
                        agniAccountScope,
                        listOf(LandmarkIndexEntry(id = "lm_agni", name = "Agni Landmark", regionName = "Ahern", x = 128, y = 128, z = 25)),
                    ),
                )
            }

            val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
            assertTrue(host.notecardDraftStore.save(oldAccountScope, draftKey, NotecardDraft(draftKey, "Old", "body", 10L)))
            assertTrue(host.notecardDraftStore.save(agniAccountScope, draftKey, NotecardDraft(draftKey, "Agni", "body", 20L)))
            val nowMs = System.currentTimeMillis()
            host.chatLogStore.append(
                oldAccountScope,
                ChatLogRecord(nowMs, "local", "Local", "Alice", "old grid message", outgoing = false),
            )
            host.chatLogStore.append(
                legacyAccountKey,
                ChatLogRecord(nowMs, "local", "Local", "Alice", "legacy grid key message", outgoing = false),
            )

            val oldReminder = buildReminder("rem_old_update", oldCacheKey, nowMs)
            val agniReminder = buildReminder("rem_agni_update", agniCacheKey, nowMs)
            val _ = EventReminderScheduler.scheduleReminder(app, oldReminder, nowMs = nowMs)
            val _ = EventReminderScheduler.scheduleReminder(app, agniReminder, nowMs = nowMs)

            val updated = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = initial.key,
                        rawUri = "http://127.0.0.1:${server2.address.port}/",
                        customLabel = "Migrating Grid v2",
                        allowCleartextCaps = true,
                    )
                }
            }
            val newCacheKey = GridCacheKey.fromGrid(updated)
            assertNotEquals(oldCacheKey, newCacheKey)
            awaitActiveGridCacheKey(host, newCacheKey)
            awaitGridCacheIdleBlocking(host)

            // Old GridCacheKey storage, WebView profile, AppSearch docs, filesDir stores, and reminders are purged.
            assertFalse("Old disk cache file must be purged", oldCacheFile.exists())
            assertTrue("Old WebView profile must be deleted", oldWebViewProfile in fakeWebView.deletedProfiles)
            assertFalse("Old WebView profile must no longer exist", oldWebViewProfile in fakeWebView.profiles)
            runBlocking {
                assertTrue(
                    "Old AppSearch docs must be purged",
                    testSearchManager.search("", accountScope = oldAccountScope).isEmpty(),
                )
                assertEquals(
                    "Agni AppSearch docs must remain intact",
                    1,
                    testSearchManager.search("", accountScope = agniAccountScope).size,
                )
            }
            assertFalse("Old notecard draft must be purged", host.notecardDraftStore.exists(oldAccountScope, draftKey))
            assertTrue("Agni notecard draft must remain intact", host.notecardDraftStore.exists(agniAccountScope, draftKey))
            assertTrue("Old GridCacheKey chat logs must be purged", host.chatLogStore.loadAll(oldAccountScope).isEmpty())
            assertTrue(
                "Legacy existingGrid.key chat logs must be preserved when legacyGridKey = null",
                host.chatLogStore.loadAll(legacyAccountKey).isNotEmpty(),
            )
            assertFalse(
                "Old GridCacheKey reminder must be cancelled",
                EventReminderStore.loadAll(app).any { it.id == oldReminder.id },
            )
            assertTrue(
                "Agni reminder must remain scheduled",
                EventReminderStore.loadAll(app).any { it.id == agniReminder.id },
            )

            // Saved accounts, credentials, MFA tokens, and ToS flags remain intact.
            assertEquals(listOf(account), prefs.loadSavedAccounts())
            assertEquals("encrypted-pwd", prefs.sp.getString(pwdKey, null))
            assertEquals("encrypted-mfa", prefs.sp.getString(mfaKey, null))
            assertTrue(prefs.tosAccepted(initial.key))
        } finally {
            server1.stop(0)
            server2.stop(0)
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun refreshCustomGridWithChangedUrlPurgesOldGridCacheKeyStorage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = SimpleInMemorySearchBackend()
        val testSearchManager = AppSearchIndexManager(
            context = app,
            // In-memory backend has no Binder or network suspension. Its work can
            // run eagerly on the test scheduler while the real grid HTTP jobs complete.
            ioDispatcher = UnconfinedTestDispatcher(),
            backendFactory = { searchBackend },
        )
        val fakeWebView = FakeWebViewProfileBackend(multiProfileSupported = true)
        host.appSearchIndexManager = testSearchManager
        host.webViewStorage.backend = fakeWebView

        val server1 = startGridInfoServer("Refresh Old", "https://refresh-old.example/welcome")
        val server2 = startGridInfoServer("Refresh New", "https://refresh-new.example/welcome")
        try {
            val initial = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Refreshing Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldCacheKey = GridCacheKey.fromGrid(initial)
            awaitActiveGridCacheKey(host, oldCacheKey)
            awaitGridCacheIdleBlocking(host)

            val oldAccountScope = prefs.canonicalAccountScope(initial.key, "Bob Refresher")
            val oldCacheFile = File(host.caches.gridDirectory(oldCacheKey).apply { mkdirs() }, "stale-refresh.dat")
            oldCacheFile.writeBytes(ByteArray(32) { 5 })
            val oldWebViewProfile = GridWebViewStorageManager.profileNameForGridKey(oldCacheKey)
            val _ = fakeWebView.profiles.add(oldWebViewProfile)
            runBlocking {
                assertTrue(
                    testSearchManager.syncLandmarks(
                        oldAccountScope,
                        listOf(LandmarkIndexEntry(id = "lm_refresh", name = "Old Refresh Landmark", regionName = "OldRefresh", x = 128, y = 128, z = 25)),
                    ),
                )
            }
            val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
            assertTrue(host.notecardDraftStore.save(oldAccountScope, draftKey, NotecardDraft(draftKey, "Old", "body", 10L)))
            val nowMs = System.currentTimeMillis()
            val oldReminder = buildReminder("rem_old_refresh", oldCacheKey, nowMs)
            val _ = EventReminderScheduler.scheduleReminder(app, oldReminder, nowMs = nowMs)

            val refreshed = runBlocking {
                withTimeout(10_000L) {
                    host.refreshCustomGrid(
                        existingKey = initial.key,
                        rawUri = "http://127.0.0.1:${server2.address.port}/",
                    )
                }
            }
            val newCacheKey = GridCacheKey.fromGrid(refreshed)
            assertNotEquals(oldCacheKey, newCacheKey)
            awaitActiveGridCacheKey(host, newCacheKey)
            awaitGridCacheIdleBlocking(host)

            assertFalse("Old disk cache file must be purged on refreshCustomGrid URL change", oldCacheFile.exists())
            assertTrue("Old WebView profile must be deleted on refreshCustomGrid URL change", oldWebViewProfile in fakeWebView.deletedProfiles)
            runBlocking {
                assertTrue(
                    "Old AppSearch docs must be purged on refreshCustomGrid URL change",
                    testSearchManager.search("", accountScope = oldAccountScope).isEmpty(),
                )
            }
            assertFalse("Old notecard draft must be purged on refreshCustomGrid URL change", host.notecardDraftStore.exists(oldAccountScope, draftKey))
            assertFalse(
                "Old reminder must be cancelled on refreshCustomGrid URL change",
                EventReminderStore.loadAll(app).any { it.id == oldReminder.id },
            )
        } finally {
            server1.stop(0)
            server2.stop(0)
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    @Test
    fun updateCustomGridSkipsPurgeWhenOldCacheKeyUnchangedOrSharedWithPresetGrid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        val originalWebView = host.webViewStorage.backend
        val fakeWebView = FakeWebViewProfileBackend(multiProfileSupported = true)
        host.webViewStorage.backend = fakeWebView

        val server1 = startGridInfoServer("Same URL Grid", "https://same.example/welcome")
        val server2 = startGridInfoServer("Moved Alias Target", "https://moved.example/welcome")
        try {
            // 1. Same-URL edit skips purging oldCacheKey storage and reminders.
            val sameUrlGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Same URL Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val sameCacheKey = GridCacheKey.fromGrid(sameUrlGrid)
            awaitActiveGridCacheKey(host, sameCacheKey)
            awaitGridCacheIdleBlocking(host)

            val sameAccountScope = prefs.canonicalAccountScope(sameUrlGrid.key, "Same User")
            val sameCacheFile = File(host.caches.gridDirectory(sameCacheKey).apply { mkdirs() }, "keep.dat")
            sameCacheFile.writeBytes(ByteArray(16) { 1 })
            val sameWebViewProfile = GridWebViewStorageManager.profileNameForGridKey(sameCacheKey)
            val _ = fakeWebView.profiles.add(sameWebViewProfile)
            val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
            assertTrue(host.notecardDraftStore.save(sameAccountScope, draftKey, NotecardDraft(draftKey, "Keep", "body", 10L)))
            val nowMs = System.currentTimeMillis()
            val sameReminder = buildReminder("rem_same_url", sameCacheKey, nowMs)
            val _ = EventReminderScheduler.scheduleReminder(app, sameReminder, nowMs = nowMs)

            val _ = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = sameUrlGrid.key,
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Same URL Grid Renamed",
                        allowCleartextCaps = true,
                    )
                }
            }
            awaitGridCacheIdleBlocking(host)

            assertTrue("Same-URL edit must preserve disk cache file", sameCacheFile.exists())
            assertTrue("Same-URL edit must preserve WebView profile", sameWebViewProfile in fakeWebView.profiles)
            assertFalse("Same-URL edit must not delete WebView profile", sameWebViewProfile in fakeWebView.deletedProfiles)
            assertTrue("Same-URL edit must preserve notecard draft", host.notecardDraftStore.exists(sameAccountScope, draftKey))
            assertTrue("Same-URL edit must preserve scheduled reminder", EventReminderStore.loadAll(app).any { it.id == sameReminder.id })

            // 2. Editing an alias grid whose oldCacheKey is shared with Grid.LOCAL skips purging Grid.LOCAL storage.
            val localAlias = Grid(
                key = "custom-local-shared",
                label = "Local Alias",
                loginUrl = Grid.LOCAL.loginUrl,
                allowCleartextCaps = true,
            )
            val _ = prefs.addCustomGrid(localAlias)
            host.customGrids.value = prefs.loadCustomGrids()
            val localCacheKey = GridCacheKey.fromGrid(Grid.LOCAL)
            assertEquals(localCacheKey, GridCacheKey.fromGrid(localAlias))

            val localAccountScope = prefs.canonicalAccountScope(Grid.LOCAL.key, "Local User")
            val localCacheFile = File(host.caches.gridDirectory(localCacheKey).apply { mkdirs() }, "local-keep.dat")
            localCacheFile.writeBytes(ByteArray(16) { 2 })
            val localWebViewProfile = GridWebViewStorageManager.profileNameForGridKey(localCacheKey)
            val _ = fakeWebView.profiles.add(localWebViewProfile)
            assertTrue(host.notecardDraftStore.save(localAccountScope, draftKey, NotecardDraft(draftKey, "Local", "body", 20L)))
            val localReminder = buildReminder("rem_local_shared", localCacheKey, nowMs)
            val _ = EventReminderScheduler.scheduleReminder(app, localReminder, nowMs = nowMs)

            val _ = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = localAlias.key,
                        rawUri = "http://127.0.0.1:${server2.address.port}/",
                        customLabel = "Moved Local Alias",
                        allowCleartextCaps = true,
                    )
                }
            }
            awaitGridCacheIdleBlocking(host)

            assertTrue("Shared Grid.LOCAL disk cache must remain intact", localCacheFile.exists())
            assertTrue("Shared Grid.LOCAL WebView profile must remain intact", localWebViewProfile in fakeWebView.profiles)
            assertFalse("Shared Grid.LOCAL WebView profile must not be deleted", localWebViewProfile in fakeWebView.deletedProfiles)
            assertTrue("Shared Grid.LOCAL notecard draft must remain intact", host.notecardDraftStore.exists(localAccountScope, draftKey))
            assertTrue(
                "Shared Grid.LOCAL reminder must remain scheduled",
                EventReminderStore.loadAll(app).any { it.id == localReminder.id },
            )
        } finally {
            server1.stop(0)
            server2.stop(0)
            host.webViewStorage.backend = originalWebView
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun updateCustomGridPurgesOldGridStorageWhileCompanionSessionIsActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = SimpleInMemorySearchBackend()
        val testSearchManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = UnconfinedTestDispatcher(),
            backendFactory = { searchBackend },
        )
        val fakeWebView = FakeWebViewProfileBackend(multiProfileSupported = true)
        host.appSearchIndexManager = testSearchManager
        host.webViewStorage.backend = fakeWebView

        val holdLatch = CountDownLatch(1)
        val holdServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        holdServer.createContext("/") { exchange ->
            val _ = holdLatch.await(15, TimeUnit.SECONDS)
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        holdServer.start()

        val server1 = startGridInfoServer("Companion Old Endpoint", "https://companion-old.example/welcome")
        val server2 = startGridInfoServer("Companion New Endpoint", "https://companion-new.example/welcome")
        try {
            val initial = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Companion Migrating Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldCacheKey = GridCacheKey.fromGrid(initial)
            awaitActiveGridCacheKey(host, oldCacheKey)
            awaitGridCacheIdleBlocking(host)

            val companionGrid = Grid(
                key = "custom-companion-purge-test",
                label = "Companion Purge Hold Grid",
                loginUrl = "http://127.0.0.1:${holdServer.address.port}/",
                allowCleartextCaps = true,
            )
            val companionProfile = SavedAccountProfile(
                gridKey = companionGrid.key,
                gridLabel = companionGrid.label,
                residentName = "Companion Purge Alt",
                startLocation = "last",
            )
            val started = host.companionSessionManager.startCompanion(
                profile = companionProfile,
                grid = companionGrid,
                password = "companion-password",
                mfaHash = "",
                tosAccepted = true,
            )
            assertTrue("Expected companion alt to start", started is CompanionStartResult.Started)
            assertTrue(host.companionSessionManager.hasActiveCompanionSessions())
            assertTrue(host.isAnySessionActiveOrReconnecting())
            assertFalse(host.isPrimarySessionActiveOrReconnecting())

            val oldAccountScope = prefs.canonicalAccountScope(initial.key, "Alice Companion")
            val oldCacheFile = File(host.caches.gridDirectory(oldCacheKey).apply { mkdirs() }, "orphaned-companion.dat")
            oldCacheFile.writeBytes(ByteArray(64) { 7 })
            val oldWebViewProfile = GridWebViewStorageManager.profileNameForGridKey(oldCacheKey)
            val _ = fakeWebView.profiles.add(oldWebViewProfile)
            runBlocking {
                assertTrue(
                    testSearchManager.syncLandmarks(
                        oldAccountScope,
                        listOf(LandmarkIndexEntry(id = "lm_comp_old", name = "Old Companion Landmark", regionName = "OldRegion", x = 128, y = 128, z = 25)),
                    ),
                )
            }
            val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
            assertTrue(host.notecardDraftStore.save(oldAccountScope, draftKey, NotecardDraft(draftKey, "Old", "body", 10L)))
            val nowMs = System.currentTimeMillis()
            host.chatLogStore.append(
                oldAccountScope,
                ChatLogRecord(nowMs, "local", "Local", "Alice", "old companion grid message", outgoing = false),
            )
            val oldReminder = buildReminder("rem_old_companion_update", oldCacheKey, nowMs)
            val _ = EventReminderScheduler.scheduleReminder(app, oldReminder, nowMs = nowMs)

            val updated = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = initial.key,
                        rawUri = "http://127.0.0.1:${server2.address.port}/",
                        customLabel = "Companion Migrating Grid v2",
                        allowCleartextCaps = true,
                    )
                }
            }
            val newCacheKey = GridCacheKey.fromGrid(updated)
            assertNotEquals(oldCacheKey, newCacheKey)
            awaitActiveGridCacheKey(host, newCacheKey)
            awaitGridCacheIdleBlocking(host)

            assertEquals(newCacheKey, prefs.activeGridCacheKey)
            assertEquals(newCacheKey, host.activeGridCacheKey.value)
            assertEquals(newCacheKey, host.caches.activeGridKey())
            assertFalse("Old disk cache file must be purged while companion alt runs", oldCacheFile.exists())
            assertTrue("Old WebView profile must be deleted while companion alt runs", oldWebViewProfile in fakeWebView.deletedProfiles)
            assertFalse("Old WebView profile must no longer exist", oldWebViewProfile in fakeWebView.profiles)
            runBlocking {
                assertTrue(
                    "Old AppSearch docs must be purged while companion alt runs",
                    testSearchManager.search("", accountScope = oldAccountScope).isEmpty(),
                )
            }
            assertFalse("Old notecard draft must be purged while companion alt runs", host.notecardDraftStore.exists(oldAccountScope, draftKey))
            assertTrue("Old GridCacheKey chat logs must be purged while companion alt runs", host.chatLogStore.loadAll(oldAccountScope).isEmpty())
            assertFalse(
                "Old GridCacheKey reminder must be cancelled while companion alt runs",
                EventReminderStore.loadAll(app).any { it.id == oldReminder.id },
            )
            assertTrue(
                "Companion alt must remain active for ViewerService keepalive",
                host.companionSessionManager.hasActiveCompanionSessions(),
            )
            assertTrue(host.isAnySessionActiveOrReconnecting())
            assertFalse(host.isPrimarySessionActiveOrReconnecting())
        } finally {
            holdLatch.countDown()
            runBlocking { host.companionSessionManager.disconnectAll() }
            holdServer.stop(0)
            server1.stop(0)
            server2.stop(0)
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    private fun autoReconnectController(host: ViewerHost): AutoReconnectController {
        val field = ViewerHost::class.java.getDeclaredField("autoReconnectController")
        field.isAccessible = true
        return field.get(host) as AutoReconnectController
    }

    private fun setRetainedGrid(host: ViewerHost, grid: Grid?) {
        val field = ViewerHost::class.java.getDeclaredField("retainedGrid")
        field.isAccessible = true
        field.set(host, grid)
    }

    @Test
    fun activeAndReconnectingPrimarySessionBlocksUrlChangeButAllowsLabelAndInactiveEdits() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val serverActiveV1 = startGridInfoServer("Active Grid V1", "https://active-v1.example/welcome")
        val serverActiveV2 = startGridInfoServer("Active Grid V2", "https://active-v2.example/welcome")
        val serverInactiveV1 = startGridInfoServer("Inactive Grid V1", "https://inactive-v1.example/welcome")
        val serverInactiveV2 = startGridInfoServer("Inactive Grid V2", "https://inactive-v2.example/welcome")
        val controller = autoReconnectController(host)
        try {
            val inactiveGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${serverInactiveV1.address.port}/",
                        customLabel = "Inactive Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val activeGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${serverActiveV1.address.port}/",
                        customLabel = "Active Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val activeOldCacheKey = GridCacheKey.fromGrid(activeGrid)
            val inactiveOldCacheKey = GridCacheKey.fromGrid(inactiveGrid)
            awaitActiveGridCacheKey(host, activeOldCacheKey)
            awaitGridCacheIdleBlocking(host)

            val scopedPrefKey = "recent_teleports_$activeOldCacheKey"
            prefs.sp.edit { putString(scopedPrefKey, "sentinel-teleport") }

            // 1. Active primary session (login in progress with retainedGrid).
            setRetainedGrid(host, activeGrid)
            host.loginUi.value = LoginUi.Working
            assertTrue(host.isPrimarySessionActiveOrReconnecting())

            val updateBlocked = runCatching {
                runBlocking {
                    withTimeout(10_000L) {
                        host.updateCustomGrid(
                            existingKey = activeGrid.key,
                            rawUri = "http://127.0.0.1:${serverActiveV2.address.port}/",
                            customLabel = "Active Grid Moved",
                            allowCleartextCaps = true,
                        )
                    }
                }
            }.exceptionOrNull()
            assertTrue(
                "updateCustomGrid must throw IllegalStateException during active primary session",
                updateBlocked is IllegalStateException,
            )
            assertEquals(
                "custom_grids loginUrl must remain unchanged after blocked update",
                activeGrid.loginUrl,
                prefs.loadCustomGrids().first { it.key == activeGrid.key }.loginUrl,
            )
            assertEquals(
                "oldScope preference must not be purged after blocked update",
                "sentinel-teleport",
                prefs.sp.getString(scopedPrefKey, null),
            )

            val refreshBlocked = runCatching {
                runBlocking {
                    withTimeout(10_000L) {
                        host.refreshCustomGrid(
                            existingKey = activeGrid.key,
                            rawUri = "http://127.0.0.1:${serverActiveV2.address.port}/",
                            customLabel = "Active Grid Refreshed",
                            allowCleartextCaps = true,
                        )
                    }
                }
            }.exceptionOrNull()
            assertTrue(
                "refreshCustomGrid must throw IllegalStateException during active primary session",
                refreshBlocked is IllegalStateException,
            )
            assertEquals(
                "oldScope preference must remain intact after blocked refresh",
                "sentinel-teleport",
                prefs.sp.getString(scopedPrefKey, null),
            )

            // Label-only edit on the active grid must remain allowed.
            val renamedActive = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = activeGrid.key,
                        rawUri = activeGrid.loginUrl,
                        customLabel = "Active Grid Renamed",
                        allowCleartextCaps = true,
                    )
                }
            }
            assertEquals("Active Grid Renamed", renamedActive.label)
            assertEquals(activeGrid.loginUrl, renamedActive.loginUrl)

            // URL edit on an inactive custom grid must remain allowed while primary session is active.
            val movedInactive = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = inactiveGrid.key,
                        rawUri = "http://127.0.0.1:${serverInactiveV2.address.port}/",
                        customLabel = "Inactive Grid Moved",
                        allowCleartextCaps = true,
                    )
                }
            }
            assertNotEquals(inactiveOldCacheKey, GridCacheKey.fromGrid(movedInactive))
            awaitGridCacheIdleBlocking(host)

            // 2. Auto-reconnect backoff (loginUi is Idle, autoReconnectState.isActive is true).
            host.loginUi.value = LoginUi.Idle
            controller.start(
                shouldContinue = { true },
                attemptReconnect = { ReconnectAttemptResult.RETRY },
            )
            runBlocking {
                withTimeout(5_000L) {
                    val _ = host.autoReconnectState.first { it.isActive }
                }
            }
            assertTrue(host.isPrimarySessionActiveOrReconnecting())

            val reconnectBlocked = runCatching {
                runBlocking {
                    withTimeout(10_000L) {
                        host.updateCustomGrid(
                            existingKey = activeGrid.key,
                            rawUri = "http://127.0.0.1:${serverActiveV2.address.port}/",
                            customLabel = "Active Grid During Backoff",
                            allowCleartextCaps = true,
                        )
                    }
                }
            }.exceptionOrNull()
            assertTrue(
                "updateCustomGrid must throw IllegalStateException during auto-reconnect backoff",
                reconnectBlocked is IllegalStateException,
            )
            assertEquals(
                "oldScope preference must remain intact during auto-reconnect backoff",
                "sentinel-teleport",
                prefs.sp.getString(scopedPrefKey, null),
            )
        } finally {
            controller.cancel()
            host.loginUi.value = LoginUi.Idle
            setRetainedGrid(host, null)
            serverActiveV1.stop(0)
            serverActiveV2.stop(0)
            serverInactiveV1.stop(0)
            serverInactiveV2.stop(0)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun deferredGridStoragePurgesDrainOnLogoutCancelAutoReconnectLeaveWorldAndStartupAndSkipReaddedGrid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = SimpleInMemorySearchBackend()
        val testSearchManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = UnconfinedTestDispatcher(),
            backendFactory = { searchBackend },
        )
        val fakeWebView = FakeWebViewProfileBackend(multiProfileSupported = true)
        host.appSearchIndexManager = testSearchManager
        host.webViewStorage.backend = fakeWebView

        val controller = autoReconnectController(host)
        val server1 = startGridInfoServer("Deferred Old 1", "https://deferred-old-1.example/welcome")
        val server2 = startGridInfoServer("Deferred New 1", "https://deferred-new-1.example/welcome")
        val server3 = startGridInfoServer("Deferred Old 2", "https://deferred-old-2.example/welcome")
        val server4 = startGridInfoServer("Deferred New 2", "https://deferred-new-2.example/welcome")
        var restartedHost: ViewerHost? = null
        try {
            // --- Scenario A: Queued during active primary session, drained by logout() ---
            val gridA = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Deferred Logout Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldKeyA = GridCacheKey.fromGrid(gridA)
            awaitActiveGridCacheKey(host, oldKeyA)
            awaitGridCacheIdleBlocking(host)

            val accountScopeA = prefs.canonicalAccountScope(gridA.key, "Alice Deferred")
            val cacheFileA = File(host.caches.gridDirectory(oldKeyA).apply { mkdirs() }, "orphaned-logout.dat")
            cacheFileA.writeBytes(ByteArray(32) { 1 })
            val webViewProfileA = GridWebViewStorageManager.profileNameForGridKey(oldKeyA)
            val _ = fakeWebView.profiles.add(webViewProfileA)
            runBlocking {
                assertTrue(
                    testSearchManager.syncLandmarks(
                        accountScopeA,
                        listOf(LandmarkIndexEntry(id = "lm_def_a", name = "Old A", regionName = "RegionA", x = 10, y = 10, z = 20)),
                    ),
                )
            }
            val draftKeyA = NotecardDraftKey.Edit(UUID.randomUUID())
            assertTrue(host.notecardDraftStore.save(accountScopeA, draftKeyA, NotecardDraft(draftKeyA, "A", "body", 1L)))
            host.chatLogStore.append(
                accountScopeA,
                ChatLogRecord(System.currentTimeMillis(), "local", "Local", "Alice", "old A msg", outgoing = false),
            )

            setRetainedGrid(host, gridA)
            host.loginUi.value = LoginUi.Working
            val updatedGridA = gridA.copy(loginUrl = "http://127.0.0.1:${server2.address.port}/")
            val newKeyA = GridCacheKey.fromGrid(updatedGridA)
            val updatedListA = prefs.updateCustomGrid(gridA.key, updatedGridA)
            val _ = host.finishCustomGridUpdate(gridA, updatedGridA, updatedListA)
            awaitGridCacheIdleBlocking(host)

            assertTrue(
                "oldKeyA must be persisted in pending purge queue while session is active",
                oldKeyA in prefs.loadPendingGridStoragePurges(),
            )
            assertTrue("oldKeyA cache file must still exist before disconnect", cacheFileA.exists())

            host.logout()
            awaitActiveGridCacheKey(host, newKeyA)
            awaitGridCacheIdleBlocking(host)

            assertFalse("oldKeyA must be removed from pending purges after logout()", oldKeyA in prefs.loadPendingGridStoragePurges())
            assertFalse("oldKeyA disk cache must be purged after logout()", cacheFileA.exists())
            assertTrue("oldKeyA WebView profile must be deleted after logout()", webViewProfileA in fakeWebView.deletedProfiles)
            runBlocking {
                assertTrue(
                    "oldKeyA AppSearch docs must be purged after logout()",
                    testSearchManager.search("", accountScope = accountScopeA).isEmpty(),
                )
            }
            assertFalse("oldKeyA notecard draft must be purged after logout()", host.notecardDraftStore.exists(accountScopeA, draftKeyA))
            assertTrue("oldKeyA chat logs must be purged after logout()", host.chatLogStore.loadAll(accountScopeA).isEmpty())

            // --- Scenario B: Queued during auto-reconnect, drained by cancelAutoReconnect() ---
            val gridB = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server3.address.port}/",
                        customLabel = "Deferred Reconnect Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldKeyB = GridCacheKey.fromGrid(gridB)
            awaitActiveGridCacheKey(host, oldKeyB)
            awaitGridCacheIdleBlocking(host)

            val cacheFileB = File(host.caches.gridDirectory(oldKeyB).apply { mkdirs() }, "orphaned-reconnect.dat")
            cacheFileB.writeBytes(ByteArray(32) { 2 })

            setRetainedGrid(host, gridB)
            controller.start(
                shouldContinue = { true },
                attemptReconnect = { ReconnectAttemptResult.RETRY },
            )
            runBlocking {
                withTimeout(5_000L) {
                    val _ = host.autoReconnectState.first { it.isActive }
                }
            }
            val updatedGridB = gridB.copy(loginUrl = "http://127.0.0.1:${server4.address.port}/")
            val newKeyB = GridCacheKey.fromGrid(updatedGridB)
            val updatedListB = prefs.updateCustomGrid(gridB.key, updatedGridB)
            val _ = host.finishCustomGridUpdate(gridB, updatedGridB, updatedListB)
            awaitGridCacheIdleBlocking(host)
            assertTrue("oldKeyB must be queued during auto-reconnect", oldKeyB in prefs.loadPendingGridStoragePurges())

            host.cancelAutoReconnect()
            runBlocking {
                withTimeout(5_000L) {
                    val _ = host.autoReconnectState.first { !it.isActive }
                }
            }
            awaitActiveGridCacheKey(host, newKeyB)
            awaitGridCacheIdleBlocking(host)

            assertFalse("oldKeyB must be drained after cancelAutoReconnect()", oldKeyB in prefs.loadPendingGridStoragePurges())
            assertFalse("oldKeyB disk cache must be purged after cancelAutoReconnect()", cacheFileB.exists())

            // --- Scenario C: Queued while in local world, drained by leaveWorld() ---
            val staleWorldKey = "custom-stale-leaveworld-key"
            val staleWorldFile = File(host.caches.gridDirectory(staleWorldKey).apply { mkdirs() }, "orphaned-world.dat")
            staleWorldFile.writeBytes(ByteArray(32) { 3 })
            prefs.addPendingGridStoragePurge(staleWorldKey)

            host.enterWorld(Grid.MY_WORLD, displayName = "Explorer")
            awaitGridCacheIdleBlocking(host)
            assertTrue("staleWorldKey must remain queued while in local world", staleWorldKey in prefs.loadPendingGridStoragePurges())

            host.leaveWorld()
            awaitGridCacheIdleBlocking(host)
            assertFalse("staleWorldKey must be drained after leaveWorld()", staleWorldKey in prefs.loadPendingGridStoragePurges())
            assertFalse("staleWorldKey disk cache must be purged after leaveWorld()", staleWorldFile.exists())

            // --- Scenario D: Re-added custom grid with same oldCacheKey must skip purge & clear queue ---
            val readdedKey = GridCacheKey.fromGrid(updatedGridB)
            val readdedFile = File(host.caches.gridDirectory(readdedKey).apply { mkdirs() }, "readded-keep.dat")
            readdedFile.writeBytes(ByteArray(32) { 4 })
            prefs.addPendingGridStoragePurge(readdedKey)
            runBlocking {
                withTimeout(10_000L) {
                    host.activateGrid(Grid.AGNI.key)
                }
            }
            awaitGridCacheIdleBlocking(host)
            assertFalse("readdedKey must be removed from pending queue", readdedKey in prefs.loadPendingGridStoragePurges())
            assertTrue("readdedKey disk cache must NOT be purged when still used by a custom grid", readdedFile.exists())

            // --- Scenario E: Host startup drains leftover pending purges ---
            val startupStaleKey = "custom-stale-startup-key"
            val startupStaleFile = File(host.caches.gridDirectory(startupStaleKey).apply { mkdirs() }, "orphaned-startup.dat")
            startupStaleFile.writeBytes(ByteArray(32) { 5 })
            prefs.addPendingGridStoragePurge(startupStaleKey)
            assertTrue(startupStaleKey in prefs.loadPendingGridStoragePurges())

            restartedHost = ViewerHost(app)
            awaitGridCacheIdleBlocking(restartedHost)
            assertFalse("startupStaleKey must be drained on host startup", startupStaleKey in prefs.loadPendingGridStoragePurges())
            assertFalse("startupStaleKey disk cache must be purged on host startup", startupStaleFile.exists())
        } finally {
            restartedHost?.close()
            controller.cancel()
            host.loginUi.value = LoginUi.Idle
            setRetainedGrid(host, null)
            prefs.removePendingGridStoragePurge("custom-stale-leaveworld-key")
            prefs.removePendingGridStoragePurge("custom-stale-startup-key")
            server1.stop(0)
            server2.stop(0)
            server3.stop(0)
            server4.stop(0)
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    @Test
    fun deleteCustomGridThrowsWhilePrimarySessionActiveOrReconnectingAndPreservesStorage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        val controller = autoReconnectController(host)
        val server = startGridInfoServer("Primary Guard Grid", "https://primary-guard.example/welcome")
        try {
            val grid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server.address.port}/",
                        customLabel = "Primary Guard Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val gridCacheKey = GridCacheKey.fromGrid(grid)
            awaitActiveGridCacheKey(host, gridCacheKey)
            awaitGridCacheIdleBlocking(host)

            val cacheFile = File(host.caches.gridDirectory(gridCacheKey).apply { mkdirs() }, "primary-guard.dat")
            cacheFile.writeBytes(ByteArray(32) { 9 })

            setRetainedGrid(host, grid)
            host.loginUi.value = LoginUi.Working
            val activeFailure = runCatching { host.deleteCustomGrid(grid.key) }.exceptionOrNull()
            assertTrue(
                "deleteCustomGrid must reject deletion while primary login is active",
                activeFailure is IllegalStateException,
            )
            assertTrue(
                "Rejected deletion must keep custom grid in prefs",
                prefs.loadCustomGrids().any { it.key == grid.key },
            )
            assertEquals(gridCacheKey, host.caches.activeGridKey())
            assertTrue("Rejected deletion must keep disk cache intact", cacheFile.exists())

            host.loginUi.value = LoginUi.Idle
            controller.start(
                shouldContinue = { true },
                attemptReconnect = { ReconnectAttemptResult.RETRY },
            )
            runBlocking {
                withTimeout(5_000L) {
                    val _ = host.autoReconnectState.first { it.isActive }
                }
            }
            val reconnectFailure = runCatching { host.deleteCustomGrid(grid.key) }.exceptionOrNull()
            assertTrue(
                "deleteCustomGrid must reject deletion while primary auto-reconnect is active",
                reconnectFailure is IllegalStateException,
            )
            assertTrue(
                "Rejected deletion during reconnect must keep custom grid in prefs",
                prefs.loadCustomGrids().any { it.key == grid.key },
            )
            assertTrue("Rejected deletion during reconnect must keep disk cache intact", cacheFile.exists())

            host.cancelAutoReconnect()
            runBlocking {
                withTimeout(5_000L) {
                    val _ = host.autoReconnectState.first { !it.isActive }
                }
            }
            setRetainedGrid(host, null)

            host.deleteCustomGrid(grid.key)
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.AGNI))
            awaitGridCacheIdleBlocking(host)
            assertFalse(
                "Disconnected deletion must remove custom grid from prefs",
                prefs.loadCustomGrids().any { it.key == grid.key },
            )
            assertFalse("Disconnected deletion must purge disk cache", cacheFile.exists())
        } finally {
            controller.cancel()
            host.loginUi.value = LoginUi.Idle
            setRetainedGrid(host, null)
            server.stop(0)
        }
    }

    @Test
    fun deleteCustomGridAndUrlUpdateThrowWhileCompanionSessionUsesSameGrid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val holdLatch = CountDownLatch(1)
        val holdServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        holdServer.createContext("/") { exchange ->
            val _ = holdLatch.await(15, TimeUnit.SECONDS)
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        holdServer.start()

        val otherServer = startGridInfoServer("Companion Blocked New URL", "https://companion-blocked-new.example/welcome")
        var gridCacheKey = ""
        try {
            val companionGrid = Grid(
                key = "custom-companion-guarded",
                label = "Companion Guarded Grid",
                loginUrl = "http://127.0.0.1:${holdServer.address.port}/",
                allowCleartextCaps = true,
            )
            host.customGrids.value = prefs.addCustomGrid(companionGrid)
            gridCacheKey = GridCacheKey.fromGrid(companionGrid)
            val cacheFile = File(host.caches.gridDirectory(gridCacheKey).apply { mkdirs() }, "companion-guarded.dat")
            cacheFile.writeBytes(ByteArray(32) { 11 })

            val profile = SavedAccountProfile(
                gridKey = companionGrid.key,
                gridLabel = companionGrid.label,
                residentName = "Guarded Companion Alt",
                startLocation = "last",
            )
            val started = host.companionSessionManager.startCompanion(
                profile = profile,
                grid = companionGrid,
                password = "companion-password",
                mfaHash = "",
                tosAccepted = true,
            )
            assertTrue("Expected companion alt to start", started is CompanionStartResult.Started)
            assertTrue(
                "Companion manager must report active session for custom grid",
                host.companionSessionManager.hasActiveOrReconnectingSessionForGrid(companionGrid.key, gridCacheKey),
            )
            assertFalse(host.isPrimarySessionActiveOrReconnecting())

            val deleteError = runCatching { host.deleteCustomGrid(companionGrid.key) }.exceptionOrNull()
            assertTrue(
                "deleteCustomGrid must reject deletion while companion session uses the grid",
                deleteError is IllegalStateException,
            )
            assertTrue(
                "Custom grid must remain in prefs after companion-guarded rejection",
                prefs.loadCustomGrids().any { it.key == companionGrid.key },
            )
            assertTrue("Disk cache must remain intact after companion-guarded rejection", cacheFile.exists())

            val updateError = runCatching {
                runBlocking {
                    withTimeout(10_000L) {
                        host.updateCustomGrid(
                            existingKey = companionGrid.key,
                            rawUri = "http://127.0.0.1:${otherServer.address.port}/",
                            customLabel = "Companion Guarded Grid v2",
                            allowCleartextCaps = true,
                        )
                    }
                }
            }.exceptionOrNull()
            assertTrue(
                "updateCustomGrid must reject URL change while companion session uses the grid",
                updateError is IllegalStateException,
            )
            assertTrue("Disk cache must remain intact after blocked URL update", cacheFile.exists())

            holdLatch.countDown()
            runBlocking {
                withTimeout(10_000L) {
                    host.companionSessionManager.disconnectAll()
                }
            }
            assertFalse(
                "Companion manager must report inactive after disconnectAll",
                host.companionSessionManager.hasActiveOrReconnectingSessionForGrid(companionGrid.key, gridCacheKey),
            )

            host.deleteCustomGrid(companionGrid.key)
            awaitGridCacheIdleBlocking(host)
            assertFalse(
                "Custom grid must be removed after companion disconnects",
                prefs.loadCustomGrids().any { it.key == companionGrid.key },
            )
            assertFalse("Disk cache must be purged after companion disconnects", cacheFile.exists())

            // Verify drainPendingGridStoragePurgesLocked skips a queued cache key held by an active companion
            // even when the grid is no longer in prefs.loadCustomGrids(), then drains once the companion stops.
            val holdLatch2 = CountDownLatch(1)
            val holdServer2 = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            holdServer2.createContext("/") { exchange ->
                val _ = holdLatch2.await(15, TimeUnit.SECONDS)
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
            }
            holdServer2.start()
            val orphanCompanionGrid = Grid(
                key = "custom-companion-orphan-drain",
                label = "Orphan Companion Drain Grid",
                loginUrl = "http://127.0.0.1:${holdServer2.address.port}/",
                allowCleartextCaps = true,
            )
            val orphanCacheKey = GridCacheKey.fromGrid(orphanCompanionGrid)
            try {
                val orphanCacheFile = File(host.caches.gridDirectory(orphanCacheKey).apply { mkdirs() }, "orphan-companion.dat")
                orphanCacheFile.writeBytes(ByteArray(32) { 12 })
                val orphanStarted = host.companionSessionManager.startCompanion(
                    profile = SavedAccountProfile(
                        gridKey = orphanCompanionGrid.key,
                        gridLabel = orphanCompanionGrid.label,
                        residentName = "Orphan Companion Alt",
                        startLocation = "last",
                    ),
                    grid = orphanCompanionGrid,
                    password = "companion-password",
                    mfaHash = "",
                    tosAccepted = true,
                )
                assertTrue("Expected orphan companion alt to start", orphanStarted is CompanionStartResult.Started)
                prefs.addPendingGridStoragePurge(orphanCacheKey)

                runBlocking {
                    withTimeout(10_000L) {
                        host.switchActiveGridCache(Grid.AGNI)
                    }
                }
                assertTrue(
                    "Pending purge for active companion cache key must remain queued",
                    orphanCacheKey in prefs.loadPendingGridStoragePurges(),
                )
                assertTrue("Active companion disk cache must not be purged during drain", orphanCacheFile.exists())

                holdLatch2.countDown()
                runBlocking {
                    withTimeout(10_000L) {
                        host.companionSessionManager.disconnectAll()
                    }
                }
                runBlocking {
                    withTimeout(10_000L) {
                        host.switchActiveGridCache(Grid.AGNI)
                    }
                }
                assertFalse(
                    "Pending purge must drain after companion disconnects",
                    orphanCacheKey in prefs.loadPendingGridStoragePurges(),
                )
                assertFalse("Orphan companion disk cache must be purged after disconnect", orphanCacheFile.exists())
            } finally {
                holdLatch2.countDown()
                runBlocking {
                    withTimeout(10_000L) {
                        host.companionSessionManager.disconnectAll()
                    }
                }
                prefs.removePendingGridStoragePurge(orphanCacheKey)
                holdServer2.stop(0)
            }
        } finally {
            holdLatch.countDown()
            runBlocking {
                withTimeout(10_000L) {
                    host.companionSessionManager.disconnectAll()
                }
            }
            if (gridCacheKey.isNotEmpty()) {
                prefs.removePendingGridStoragePurge(gridCacheKey)
            }
            holdServer.stop(0)
            otherServer.stop(0)
        }
    }

    @Test
    fun deferredGridStoragePurgesDrainDuringLoginAndDeleteCustomGridCacheSwitches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        val server = startGridInfoServer("Delete Drain Grid", "https://delete-drain.example/welcome")
        val staleLoginKey = "custom-stale-login-drain-key"
        val staleSameGridKey = "custom-stale-same-grid-drain-key"
        val staleDeleteKey = "custom-stale-delete-drain-key"
        try {
            // 1. Direct switchActiveGridCache (used by login()) drains pending purges on both switch and early-return paths.
            val staleLoginFile = File(host.caches.gridDirectory(staleLoginKey).apply { mkdirs() }, "orphaned-login.dat")
            staleLoginFile.writeBytes(ByteArray(32) { 6 })
            prefs.addPendingGridStoragePurge(staleLoginKey)

            runBlocking {
                withTimeout(10_000L) {
                    host.switchActiveGridCache(Grid.ADITI)
                }
            }
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.ADITI))
            assertFalse("staleLoginKey must be drained during login cache switch", staleLoginKey in prefs.loadPendingGridStoragePurges())
            assertFalse("staleLoginKey disk cache must be purged during login cache switch", staleLoginFile.exists())

            val staleSameGridFile = File(host.caches.gridDirectory(staleSameGridKey).apply { mkdirs() }, "orphaned-same-grid.dat")
            staleSameGridFile.writeBytes(ByteArray(32) { 7 })
            prefs.addPendingGridStoragePurge(staleSameGridKey)

            runBlocking {
                withTimeout(10_000L) {
                    host.switchActiveGridCache(Grid.ADITI)
                }
            }
            assertFalse(
                "staleSameGridKey must be drained on early-return switchActiveGridCache path",
                staleSameGridKey in prefs.loadPendingGridStoragePurges(),
            )
            assertFalse("staleSameGridKey disk cache must be purged on early-return path", staleSameGridFile.exists())

            // 2. deleteCustomGrid() cache switch to Grid.AGNI drains unrelated pending purges.
            val customGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server.address.port}/",
                        customLabel = "Delete Drain Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val customCacheKey = GridCacheKey.fromGrid(customGrid)
            awaitActiveGridCacheKey(host, customCacheKey)
            awaitGridCacheIdleBlocking(host)

            val staleDeleteFile = File(host.caches.gridDirectory(staleDeleteKey).apply { mkdirs() }, "orphaned-delete.dat")
            staleDeleteFile.writeBytes(ByteArray(32) { 8 })
            prefs.addPendingGridStoragePurge(staleDeleteKey)

            host.deleteCustomGrid(customGrid.key)
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.AGNI))
            awaitGridCacheIdleBlocking(host)

            assertFalse(
                "staleDeleteKey must be drained when deleteCustomGrid switches cache to AGNI",
                staleDeleteKey in prefs.loadPendingGridStoragePurges(),
            )
            assertFalse("staleDeleteKey disk cache must be purged during deleteCustomGrid", staleDeleteFile.exists())
        } finally {
            prefs.removePendingGridStoragePurge(staleLoginKey)
            prefs.removePendingGridStoragePurge(staleSameGridKey)
            prefs.removePendingGridStoragePurge(staleDeleteKey)
            server.stop(0)
        }
    }

    @Test
    fun probeCustomGridInfoIsReadOnlyAndEnforcesCleartextPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        val initialGrids = prefs.loadCustomGrids()
        val initialActiveGridKey = host.activeGrid.value.key

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = """
                <gridinfo>
                    <gridnick>kitely</gridnick>
                    <gridname>Kitely Local</gridname>
                    <login>http://127.0.0.1:${server.address.port}/</login>
                    <welcome>https://kitely.example/welcome</welcome>
                    <register>https://kitely.example/register</register>
                    <help>https://kitely.example/help</help>
                    <password>https://kitely.example/password</password>
                    <economy>https://kitely.example/market</economy>
                </gridinfo>
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val probed = runBlocking {
                withTimeout(10_000L) {
                    host.probeCustomGridInfo(
                        rawUri = "http://127.0.0.1:${server.address.port}/",
                        allowCleartextCaps = true,
                    )
                }
            }
            assertEquals("kitely", probed.gridNick)
            assertEquals("Kitely Local", probed.gridName)
            assertEquals("http://127.0.0.1:${server.address.port}/", probed.loginUrl)
            assertEquals("https://kitely.example/welcome", probed.splashUrl)
            assertEquals("https://kitely.example/register", probed.registerUrl)
            assertEquals("https://kitely.example/help", probed.helpUrl)
            assertEquals("https://kitely.example/password", probed.passwordUrl)
            assertEquals("https://kitely.example/market", probed.economyUrl)

            // Strictly read-only: must not persist custom grids or alter active grid selection.
            assertEquals(initialGrids, prefs.loadCustomGrids())
            assertEquals(initialGrids, host.customGrids.value)
            assertEquals(initialActiveGridKey, host.activeGrid.value.key)

            // Non-loopback cleartext HTTP without opt-in is rejected before network I/O.
            val cleartextErr = runCatching {
                runBlocking {
                    host.probeCustomGridInfo(
                        rawUri = "http://grid.remote.example:8002/",
                        allowCleartextCaps = false,
                    )
                }
            }.exceptionOrNull()
            assertTrue("Expected cleartext remote URI to be rejected", cleartextErr is IllegalArgumentException)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun probeCustomGridInfoThrowsWhenGridInfoEndpointUnavailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        val initialGrids = prefs.loadCustomGrids()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val err = runCatching {
                runBlocking {
                    withTimeout(10_000L) {
                        host.probeCustomGridInfo(
                            rawUri = "http://127.0.0.1:${server.address.port}/",
                            allowCleartextCaps = true,
                        )
                    }
                }
            }.exceptionOrNull()
            assertTrue("Expected IllegalStateException when /get_grid_info returns 404", err is IllegalStateException)
            assertEquals(initialGrids, prefs.loadCustomGrids())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun deferredGridStoragePurgeDrainClearsGridScopedPrefsAndBlobsWhilePreservingOtherGrids() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val server1 = startGridInfoServer("Deferred Prefs Old", "https://deferred-prefs-old.example/welcome")
        val server2 = startGridInfoServer("Deferred Prefs New", "https://deferred-prefs-new.example/welcome")
        try {
            val initial = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Deferred Prefs Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldCacheKey = GridCacheKey.fromGrid(initial)
            val agniCacheKey = GridCacheKey.fromGrid(Grid.AGNI)
            val oldAccountScope = prefs.canonicalAccountScope(initial.key, "Alice DeferredPrefs")
            awaitActiveGridCacheKey(host, oldCacheKey)
            awaitGridCacheIdleBlocking(host)

            // Defer the purge while a primary session is active.
            setRetainedGrid(host, initial)
            host.loginUi.value = LoginUi.Working
            val updatedGrid = initial.copy(loginUrl = "http://127.0.0.1:${server2.address.port}/")
            val newCacheKey = GridCacheKey.fromGrid(updatedGrid)
            val updatedList = prefs.updateCustomGrid(initial.key, updatedGrid)
            val _ = host.finishCustomGridUpdate(initial, updatedGrid, updatedList)
            awaitGridCacheIdleBlocking(host)
            assertTrue(
                "oldCacheKey must be queued in pendingGridStoragePurges while session is active",
                oldCacheKey in prefs.loadPendingGridStoragePurges(),
            )

            // Write grid-scoped SharedPreferences and PrefsBlobStore entries AFTER purge deferral
            // (simulating writes that occur before the active session disconnects).
            val oldScopedPrefKey = "recent_teleports_$oldCacheKey"
            val agniScopedPrefKey = "recent_teleports_$agniCacheKey"
            val oldAccountPrefKey = "${Prefs.KEY_RLVA_ENABLED_V1_PREFIX}$oldAccountScope"
            prefs.sp.edit {
                putString(oldScopedPrefKey, "OldRegion")
                putBoolean(oldAccountPrefKey, true)
                putString(agniScopedPrefKey, "Ahern")
            }
            val sampleContact = Contact(
                id = "00000000-0000-0000-0000-000000000099",
                name = "Deferred Contact",
                note = "written before disconnect",
                savedAt = 10L,
                updatedAt = 20L,
            )
            prefs.saveContacts(listOf(sampleContact), gridScope = oldCacheKey)
            prefs.saveContacts(listOf(sampleContact), gridScope = agniCacheKey)
            assertTrue(prefs.blobStore.isFileBacked)
            assertTrue(prefs.blobStore.hasEntry(PrefsBlobNamespace.CONTACTS, oldCacheKey))
            assertTrue(prefs.blobStore.hasEntry(PrefsBlobNamespace.CONTACTS, agniCacheKey))

            // Disconnect and drain pending purges.
            host.logout()
            awaitActiveGridCacheKey(host, newCacheKey)
            awaitGridCacheIdleBlocking(host)

            assertFalse("oldCacheKey must be drained after logout()", oldCacheKey in prefs.loadPendingGridStoragePurges())
            assertFalse(
                "Grid-scoped SharedPreferences key written after deferral must be removed on drain",
                prefs.sp.contains(oldScopedPrefKey),
            )
            assertFalse(
                "Account-scoped SharedPreferences key for purged grid must be removed on drain",
                prefs.sp.contains(oldAccountPrefKey),
            )
            assertFalse(
                "PrefsBlobStore entry written after deferral must be removed on drain",
                prefs.blobStore.hasEntry(PrefsBlobNamespace.CONTACTS, oldCacheKey),
            )
            assertEquals(
                "Other grid SharedPreferences must remain intact",
                "Ahern",
                prefs.sp.getString(agniScopedPrefKey, null),
            )
            assertTrue(
                "Other grid PrefsBlobStore entries must remain intact",
                prefs.blobStore.hasEntry(PrefsBlobNamespace.CONTACTS, agniCacheKey),
            )
        } finally {
            host.loginUi.value = LoginUi.Idle
            setRetainedGrid(host, null)
            server1.stop(0)
            server2.stop(0)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun updateCustomGridCoordinatesPurgeThroughCacheOperationCoordinator() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = SimpleInMemorySearchBackend()
        val testSearchManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = UnconfinedTestDispatcher(),
            backendFactory = { searchBackend },
        )
        val fakeWebView = FakeWebViewProfileBackend(multiProfileSupported = true)
        host.appSearchIndexManager = testSearchManager
        host.webViewStorage.backend = fakeWebView

        val server1 = startGridInfoServer("Coord Old Endpoint", "https://coord-old.example/welcome")
        val server2 = startGridInfoServer("Coord New Endpoint", "https://coord-new.example/welcome")
        try {
            val initial = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Coordinated Edit Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val oldCacheKey = GridCacheKey.fromGrid(initial)
            awaitActiveGridCacheKey(host, oldCacheKey)
            awaitGridCacheIdleBlocking(host)

            val oldAccountScope = prefs.canonicalAccountScope(initial.key, "Alice Coord")
            runBlocking {
                assertTrue(
                    testSearchManager.syncLandmarks(
                        oldAccountScope,
                        listOf(LandmarkIndexEntry(id = "lm_coord", name = "Coord Landmark", regionName = "CoordSim", x = 64, y = 64, z = 25)),
                    ),
                )
            }

            val (purgeEntered, releasePurge) = searchBackend.armPauseOnNextRemoveByNamespaces()
            val updated = runBlocking {
                withTimeout(10_000L) {
                    host.updateCustomGrid(
                        existingKey = initial.key,
                        rawUri = "http://127.0.0.1:${server2.address.port}/",
                        customLabel = "Coordinated Edit Grid v2",
                        allowCleartextCaps = true,
                    )
                }
            }
            val newCacheKey = GridCacheKey.fromGrid(updated)
            assertNotEquals(oldCacheKey, newCacheKey)

            try {
                assertTrue(
                    "URL edit purge must enter AppSearch removeByNamespaces for $oldCacheKey",
                    purgeEntered.await(10, TimeUnit.SECONDS),
                )
                assertTrue(
                    "cacheOperationCoordinator.state must enter Running during URL edit purge",
                    host.cacheOperationCoordinator.state.value is CacheOperationState.Running,
                )
                assertFalse(
                    "Concurrent cache operation must be rejected while URL edit purge is running",
                    host.cacheOperationCoordinator.tryBegin("Concurrent clear"),
                )
            } finally {
                releasePurge.countDown()
            }

            awaitActiveGridCacheKey(host, newCacheKey)
            awaitGridCacheIdleBlocking(host)
            runBlocking {
                withTimeout(10_000L) {
                    val _ = host.cacheOperationCoordinator.state.first { it !is CacheOperationState.Running }
                }
            }
            assertTrue(
                "cacheOperationCoordinator.state must transition to Succeeded after URL edit purge completes",
                host.cacheOperationCoordinator.state.value is CacheOperationState.Succeeded,
            )
            runBlocking {
                assertTrue(
                    "Old AppSearch docs must be purged after coordinated URL edit",
                    testSearchManager.search("", accountScope = oldAccountScope).isEmpty(),
                )
            }
        } finally {
            server1.stop(0)
            server2.stop(0)
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    @Test
    fun finishCustomGridUpdateEnqueuesPendingPurgeWhenCacheOperationCoordinatorIsBusy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val server1 = startGridInfoServer("Busy Coord Old", "https://busy-old.example/welcome")
        val server2 = startGridInfoServer("Busy Coord New", "https://busy-new.example/welcome")
        var oldCacheKey = ""
        try {
            val initial = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server1.address.port}/",
                        customLabel = "Busy Coordinator Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            oldCacheKey = GridCacheKey.fromGrid(initial)
            awaitActiveGridCacheKey(host, oldCacheKey)
            awaitGridCacheIdleBlocking(host)

            val oldCacheFile = File(host.caches.gridDirectory(oldCacheKey).apply { mkdirs() }, "busy-deferred.dat")
            oldCacheFile.writeBytes(ByteArray(32) { 4 })

            // Hold cacheOperationCoordinator busy before finishCustomGridUpdateImpl runs.
            assertTrue(
                "Expected to acquire cacheOperationCoordinator for busy simulation",
                host.cacheOperationCoordinator.tryBegin("Simulated busy cache operation"),
            )
            try {
                val updatedGrid = initial.copy(loginUrl = "http://127.0.0.1:${server2.address.port}/")
                val updatedList = prefs.updateCustomGrid(initial.key, updatedGrid)
                val _ = host.finishCustomGridUpdate(initial, updatedGrid, updatedList)

                assertTrue(
                    "oldCacheKey must be enqueued in pendingGridStoragePurges when coordinator is busy",
                    oldCacheKey in prefs.loadPendingGridStoragePurges(),
                )
                assertTrue("Old disk cache must remain untouched while coordinator is busy", oldCacheFile.exists())
                assertTrue(
                    "Existing Running state must remain undisturbed",
                    host.cacheOperationCoordinator.state.value is CacheOperationState.Running,
                )
            } finally {
                host.cacheOperationCoordinator.abortBegin()
            }

            // Seed a late pref & blob for oldCacheKey to confirm the subsequent drain sweeps everything.
            val latePrefKey = "recent_teleports_$oldCacheKey"
            prefs.sp.edit { putString(latePrefKey, "BusyOldRegion") }
            prefs.saveContacts(
                listOf(
                    Contact(
                        id = "00000000-0000-0000-0000-000000000077",
                        name = "Busy Contact",
                        note = "late",
                        savedAt = 1L,
                        updatedAt = 2L,
                    ),
                ),
                gridScope = oldCacheKey,
            )
            assertTrue(prefs.blobStore.hasEntry(PrefsBlobNamespace.CONTACTS, oldCacheKey))

            // Next grid switch drains the queued purge.
            runBlocking {
                withTimeout(10_000L) {
                    host.switchActiveGridCache(Grid.AGNI)
                }
            }
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.AGNI))
            awaitGridCacheIdleBlocking(host)

            assertFalse("oldCacheKey must be removed from pendingGridStoragePurges after drain", oldCacheKey in prefs.loadPendingGridStoragePurges())
            assertFalse("Old disk cache must be purged on next drain", oldCacheFile.exists())
            assertFalse("Old grid-scoped SharedPreferences key must be purged on next drain", prefs.sp.contains(latePrefKey))
            assertFalse("Old PrefsBlobStore entry must be purged on next drain", prefs.blobStore.hasEntry(PrefsBlobNamespace.CONTACTS, oldCacheKey))
        } finally {
            host.cacheOperationCoordinator.abortBegin()
            if (oldCacheKey.isNotEmpty()) {
                prefs.removePendingGridStoragePurge(oldCacheKey)
            }
            server1.stop(0)
            server2.stop(0)
        }
    }
}
