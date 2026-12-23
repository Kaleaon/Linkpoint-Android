package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.SavedAccountProfile
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostCustomGridEditRefreshRobolectricTest {

    private fun awaitActiveGridCacheKey(host: ViewerHost, expectedKey: String) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.activeGridCacheKey.first { it == expectedKey }
            }
        }
    }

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
}
