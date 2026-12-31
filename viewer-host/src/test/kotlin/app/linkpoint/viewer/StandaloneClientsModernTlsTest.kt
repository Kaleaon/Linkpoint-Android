package app.linkpoint.viewer

import android.content.SharedPreferences
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.diagnostics.createAutoBugReportUploadHttpClient
import app.linkpoint.viewer.update.UpdateChecker
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.net.InetSocketAddress
import java.net.UnknownServiceException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class StandaloneClientsModernTlsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun updateCheckerEnforcesModernTlsWhenRequireHttpsIsTrue() {
        val defaultChecker = UpdateChecker(versionName = "2.0.0")
        assertEquals(
            "Default UpdateChecker must enforce ConnectionSpec.MODERN_TLS",
            listOf(ConnectionSpec.MODERN_TLS),
            defaultChecker.policyClient.connectionSpecs,
        )

        val customClient = OkHttpClient()
        val customChecker = UpdateChecker(
            client = customClient,
            versionName = "2.0.0",
            requireHttps = true,
        )
        assertEquals(
            "UpdateChecker with custom OkHttpClient must still enforce ConnectionSpec.MODERN_TLS when requireHttps is true",
            listOf(ConnectionSpec.MODERN_TLS),
            customChecker.policyClient.connectionSpecs,
        )

        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/latest") { ex ->
            val _ = hits.incrementAndGet()
            val body = "{}".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val strictLocalChecker = UpdateChecker(
                versionName = "2.0.0",
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                requireHttps = true,
            )
            assertEquals(listOf(ConnectionSpec.MODERN_TLS), strictLocalChecker.policyClient.connectionSpecs)
            assertThrows(UnknownServiceException::class.java) {
                strictLocalChecker.policyClient.newCall(
                    Request.Builder().url("http://127.0.0.1:${server.address.port}/latest").build(),
                ).execute().use {
                    fail("UpdateChecker.policyClient must reject cleartext http:// when requireHttps is true")
                }
            }
            assertEquals("Cleartext request must be blocked before contacting server", 0, hits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun updateCheckerAllowsLoopbackCleartextWhenRequireHttpsIsFalse() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/latest") { ex ->
            val body = """{"tag_name":"v2.0.0.999","name":"Linkpoint 2.0.897","assets":[]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val checker = UpdateChecker(
                latestUrl = "http://127.0.0.1:${server.address.port}/latest",
                versionName = "2.0.0",
                ioDispatcher = Dispatchers.Unconfined,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                allowedApiHosts = setOf("127.0.0.1"),
                requireHttps = false,
            )
            assertTrue(
                "UpdateChecker with requireHttps=false must retain CLEARTEXT support for local tests",
                ConnectionSpec.CLEARTEXT in checker.policyClient.connectionSpecs,
            )
            val release = checker.fetchLatest()
            assertNotNull("Expected local loopback fetchLatest() to succeed when requireHttps=false", release)
            assertEquals("v2.0.0.999", release?.tag)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun autoBugReporterEnforcesModernTlsForPublicEndpointsAndPreservesAllowLocal() {
        val publicClient = createAutoBugReportUploadHttpClient(EndpointPolicy.PUBLIC_ONLY)
        assertEquals(
            "AutoBugReporter upload client must enforce ConnectionSpec.MODERN_TLS under PUBLIC_ONLY",
            listOf(ConnectionSpec.MODERN_TLS),
            publicClient.connectionSpecs,
        )
        assertThrows(UnknownServiceException::class.java) {
            publicClient.newCall(
                Request.Builder()
                    .url("http://93.184.216.34/ingest")
                    .post("{}".toRequestBody("application/json".toMediaType()))
                    .build(),
            ).execute().use {
                fail("PUBLIC_ONLY AutoBugReporter client must reject cleartext http:// requests")
            }
        }

        val reportsDir = Files.createTempDirectory("linkpoint-autobug-tls-test").toFile()
        try {
            val reporter = AutoBugReporter(
                context = null,
                prefs = Prefs(EmptySharedPreferences()),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            )
            assertEquals(
                "AutoBugReporter.uploadHttpClient must enforce ConnectionSpec.MODERN_TLS under PUBLIC_ONLY",
                listOf(ConnectionSpec.MODERN_TLS),
                reporter.uploadHttpClient.connectionSpecs,
            )
        } finally {
            val _ = reportsDir.deleteRecursively()
        }

        val localClient = createAutoBugReportUploadHttpClient(EndpointPolicy.ALLOW_LOCAL)
        assertTrue(
            "ALLOW_LOCAL AutoBugReporter client must retain CLEARTEXT support for loopback tests",
            ConnectionSpec.CLEARTEXT in localClient.connectionSpecs,
        )

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ingest") { ex ->
            val body = """{"ok":true}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            localClient.newCall(
                Request.Builder()
                    .url("http://127.0.0.1:${server.address.port}/ingest")
                    .post("{}".toRequestBody("application/json".toMediaType()))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun mcpRelayClientEnforcesModernTlsForPublicEndpointsAndPreservesAllowLocal() {
        for (tier in DeviceTier.entries) {
            val publicClient = McpOkHttpRelayClient.defaultClient(
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
                deviceTier = tier,
            )
            assertEquals(
                "McpOkHttpRelayClient.defaultClient(PUBLIC_ONLY, $tier) must enforce ConnectionSpec.MODERN_TLS",
                listOf(ConnectionSpec.MODERN_TLS),
                publicClient.connectionSpecs,
            )
        }

        val publicClient = McpOkHttpRelayClient.defaultClient(EndpointPolicy.PUBLIC_ONLY)
        assertThrows(UnknownServiceException::class.java) {
            publicClient.newCall(
                Request.Builder().url("http://93.184.216.34/relay").build(),
            ).execute().use {
                fail("PUBLIC_ONLY McpOkHttpRelayClient must reject cleartext http:// requests")
            }
        }

        val policy = McpPolicyController()
        val bridge = object : McpSessionBridge {
            override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult = McpExecutionResult(text = "{}")

            override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")

            override fun onKillSwitchTriggered() = Unit
        }
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayToken = McpLocalServer.generateBearerToken()
        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { mcpServer ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp",
                relayRegistrationToken = relayToken,
                mcpServer = mcpServer,
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
                onStateChanged = {},
            ).use { relayClient ->
                val ownedClient = requireNotNull(relayClient.ownedHttpClient)
                assertEquals(
                    "McpOkHttpRelayClient.ownedHttpClient must enforce ConnectionSpec.MODERN_TLS under PUBLIC_ONLY",
                    listOf(ConnectionSpec.MODERN_TLS),
                    ownedClient.connectionSpecs,
                )
            }
        }

        val localClient = McpOkHttpRelayClient.defaultClient(EndpointPolicy.ALLOW_LOCAL)
        assertTrue(
            "ALLOW_LOCAL McpOkHttpRelayClient must retain CLEARTEXT support for local relays",
            ConnectionSpec.CLEARTEXT in localClient.connectionSpecs,
        )

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/keepalive") { ex ->
            val body = "ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            localClient.newCall(
                Request.Builder().url("http://127.0.0.1:${server.address.port}/keepalive").build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("ok", resp.body.string())
            }
        } finally {
            server.stop(0)
        }
    }

    private class EmptySharedPreferences : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = mutableMapOf<String, Any>()
        override fun getString(key: String?, defValue: String?): String? = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
        override fun contains(key: String?): Boolean = false
        override fun edit(): SharedPreferences.Editor = NoOpEditor
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private object NoOpEditor : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = this
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
            override fun remove(key: String?): SharedPreferences.Editor = this
            override fun clear(): SharedPreferences.Editor = this
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
    }
}
