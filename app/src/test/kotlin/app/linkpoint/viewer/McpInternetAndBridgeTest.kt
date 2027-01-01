package app.linkpoint.viewer

import android.app.Application
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.savePassword
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private class McpTestSharedPreferences(
    private val mainThread: Thread? = null,
) : SharedPreferences {
    private val map = ConcurrentHashMap<String, Any>()
    val getAllCalls = AtomicInteger(0)
    val mainThreadGetAllCalls = AtomicInteger(0)

    override fun getAll(): MutableMap<String, *> {
        getAllCalls.incrementAndGet()
        if (mainThread != null && Thread.currentThread() === mainThread) {
            mainThreadGetAllCalls.incrementAndGet()
        }
        return LinkedHashMap(map)
    }

    override fun getString(key: String?, defValue: String?): String? = (key?.let { map[it] } as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (key?.let { map[it] } as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (key?.let { map[it] } as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (key?.let { map[it] } as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (key?.let { map[it] } as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (key?.let { map[it] } as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = key != null && map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val updates = LinkedHashMap<String, Any>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) {
                removals += key
            } else {
                removals -= key
                updates[key] = value
            }
        }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                removals += key
            } else {
                removals -= key
                updates[key] = values.toSet()
            }
        }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key
            updates[key] = value
        }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key
            updates[key] = value
        }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key
            updates[key] = value
        }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key
            updates[key] = value
        }
        override fun remove(key: String): SharedPreferences.Editor = apply {
            updates.remove(key)
            removals += key
        }
        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            updates.clear()
            removals.clear()
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) map.clear()
            removals.forEach { map.remove(it) }
            map.putAll(updates)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

@RunWith(RobolectricTestRunner::class)
class McpInternetAndBridgeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `Prefs migrates legacy mcpLanEnabled flag and stores internet endpoint URLs safely`() {
        val rawPrefs = McpTestSharedPreferences()
        rawPrefs.edit().putBoolean("mcp_lan_enabled", true).commit()

        val prefs = Prefs(rawPrefs)
        assertEquals(McpAccessScope.LAN, prefs.mcpAccessScope)

        prefs.mcpAccessScope = McpAccessScope.INTERNET_RELAY
        assertEquals(McpAccessScope.INTERNET_RELAY, prefs.mcpAccessScope)
        assertFalse(prefs.mcpLanEnabled)

        prefs.mcpAccessScope = McpAccessScope.REMOTE_PUBLIC
        assertEquals(McpAccessScope.REMOTE_PUBLIC, prefs.mcpAccessScope)
        assertTrue(prefs.mcpLanEnabled)

        prefs.mcpPublicEndpointUrl = "  https://linkpoint.example.com/mcp  "
        assertEquals("https://linkpoint.example.com/mcp", prefs.mcpPublicEndpointUrl)

        prefs.mcpRelayUrl = "  wss://relay.example.com/ws  "
        assertEquals("wss://relay.example.com/ws", prefs.mcpRelayUrl)
    }

    @Test
    fun `Prefs generates and rotates mcpRelayToken independently from mcpBearerToken`() {
        val prefs = Prefs(McpTestSharedPreferences())
        val bearer = prefs.mcpBearerToken
        val relay = prefs.mcpRelayToken

        assertTrue(bearer.length >= 16)
        assertTrue(relay.length >= 16)
        assertFalse("Relay registration token must differ from local MCP Bearer token", bearer == relay)

        val rotatedRelay = prefs.rotateMcpRelayToken()
        assertTrue(rotatedRelay.length >= 16)
        assertFalse(rotatedRelay == relay)
        assertFalse(rotatedRelay == bearer)
    }

    @Test
    fun `McpCatalog exposes full app control and testing tools and resources`() {
        val toolNames = McpCatalog.TOOLS.map { it.name }.toSet()
        assertTrue("get_app_state" in toolNames)
        assertTrue("get_app_diagnostics" in toolNames)
        assertTrue("list_saved_accounts" in toolNames)
        assertTrue("navigate_app" in toolNames)
        assertTrue("manage_session" in toolNames)
        assertTrue("configure_viewer_settings" in toolNames)
        assertTrue("capture_viewport_and_scene" in toolNames)
        assertTrue("run_app_test_suite" in toolNames)
        assertTrue("assert_app_state" in toolNames)
        assertTrue("control_movement" in toolNames)
        assertTrue("teleport_history_action" in toolNames)
        assertTrue("send_social_message" in toolNames)
        assertTrue("wear_or_detach_inventory" in toolNames)

        val resourceUris = McpCatalog.RESOURCES.map { it.uri }.toSet()
        assertTrue("linkpoint://app/state" in resourceUris)
        assertTrue("linkpoint://app/diagnostics" in resourceUris)
        assertTrue("linkpoint://app/render-stats" in resourceUris)
    }

    @Test
    fun `McpBridgeService binds REMOTE_PUBLIC to 127_0_0_1 and LAN strictly to Wi-Fi IPv4`() {
        val remoteBind = McpBridgeService.resolveBindAndAdvertisedHost(McpAccessScope.REMOTE_PUBLIC) {
            "192.168.1.42"
        }
        assertEquals("127.0.0.1" to "127.0.0.1", remoteBind)

        val loopbackBind = McpBridgeService.resolveBindAndAdvertisedHost(McpAccessScope.LOOPBACK) {
            "192.168.1.42"
        }
        assertEquals("127.0.0.1" to "127.0.0.1", loopbackBind)

        val relayBind = McpBridgeService.resolveBindAndAdvertisedHost(McpAccessScope.INTERNET_RELAY) {
            "192.168.1.42"
        }
        assertEquals("127.0.0.1" to "127.0.0.1", relayBind)

        val lanBind = McpBridgeService.resolveBindAndAdvertisedHost(McpAccessScope.LAN) {
            "192.168.1.42"
        }
        assertEquals("192.168.1.42" to "192.168.1.42", lanBind)

        // Fails closed when no Wi-Fi IPv4 is available
        var failedClosed = false
        try {
            McpBridgeService.resolveBindAndAdvertisedHost(McpAccessScope.LAN) { null }
        } catch (_: IllegalStateException) {
            failedClosed = true
        }
        assertTrue("LAN mode must fail closed when no Wi-Fi IPv4 is available", failedClosed)

        // Wi-Fi interface selection ignores cellular, VPN, loopback, and public IPs
        val ignoredNonWifi = McpBridgeService.selectWifiIpv4Address(
            listOf(
                "rmnet0" to "10.24.0.8",
                "tun0" to "10.8.0.2",
                "lo" to "127.0.0.1",
                "wlan0" to "8.8.8.8",
            ),
        )
        assertEquals(null, ignoredNonWifi)

        val pickedWifi = McpBridgeService.selectWifiIpv4Address(
            listOf(
                "rmnet0" to "10.24.0.8",
                "wlan0" to "192.168.4.15",
            ),
        )
        assertEquals("192.168.4.15", pickedWifi)
    }

    @Test
    fun `ViewerHost startup performs zero main-thread Keystore or sp_all operations when mcpEnabled is false`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mainThread = Thread.currentThread()
        val rawPrefs = McpTestSharedPreferences(mainThread = mainThread)
        val validKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        // Seed two saved passwords and pre-existing encrypted MCP tokens using a separate store.
        val seedStore = SecretStore(rawPrefs, alias = "test_startup") { validKey }
        val seedPrefs = Prefs(sp = rawPrefs, secrets = seedStore)
        seedPrefs.savePassword(Grid.AGNI.key, "Alice Resident", "s3cret-1")
        seedPrefs.savePassword(Grid.AGNI.key, "Bob Resident", "s3cret-2")
        val seededBearer = seedPrefs.mcpBearerToken
        val seededRelay = seedPrefs.mcpRelayToken
        seedPrefs.mcpEnabled = false

        // Reset counters before constructing ViewerHost on the main thread.
        rawPrefs.getAllCalls.set(0)
        rawPrefs.mainThreadGetAllCalls.set(0)
        val keyLoads = AtomicInteger(0)
        val mainThreadKeyLoads = AtomicInteger(0)
        val startupStore = SecretStore(rawPrefs, alias = "test_startup") {
            keyLoads.incrementAndGet()
            if (Thread.currentThread() === mainThread) {
                mainThreadKeyLoads.incrementAndGet()
            }
            validKey
        }
        val prefs = Prefs(sp = rawPrefs, secrets = startupStore)

        val host = ViewerHost(app, prefs)

        // Construction on main thread must perform 0 Keystore IPCs and 0 sp.all scans.
        assertEquals(0, mainThreadKeyLoads.get())
        assertEquals(0, rawPrefs.mainThreadGetAllCalls.get())
        assertEquals(0, keyLoads.get())
        assertEquals("", host.mcpBearerToken.value)
        assertEquals("", host.mcpRelayToken.value)

        // savedPasswordCount hydrates asynchronously on a real IO dispatcher without touching the main thread.
        val _ = runBlocking {
            host.savedPasswordCount.awaitState(timeoutMs = 5_000L, what = "savedPasswordCount hydration") { it == 2 }
        }
        assertEquals(0, rawPrefs.mainThreadGetAllCalls.get())
        assertTrue(rawPrefs.getAllCalls.get() >= 1)
        assertEquals("Keystore must remain untouched while mcpEnabled is false", 0, keyLoads.get())

        // McpAppTestRunner hydrates tokens on demand before validating bearer token entropy.
        val report = runBlocking { McpAppTestRunner.run(host, suite = "security") }
        val bearerCase = report.results.first { it.name == "bearer_token_entropy" }
        assertEquals(McpTestStatus.PASS, bearerCase.status)
        assertEquals(seededBearer, host.mcpBearerToken.value)
        assertEquals(seededRelay, host.mcpRelayToken.value)
        assertEquals("Cached Keystore key must be loaded only once for both token reads", 1, keyLoads.get())
        assertEquals(0, mainThreadKeyLoads.get())

        // Token rotation runs off the main thread and is not overwritten by subsequent ensureMcpTokensLoaded().
        host.rotateMcpBearerToken()
        val rotatedBearer = runBlocking {
            host.mcpBearerToken.awaitState(timeoutMs = 5_000L, what = "rotated MCP bearer token") {
                it.isNotEmpty() && it != seededBearer
            }
        }
        host.rotateMcpRelayToken()
        val rotatedRelay = runBlocking {
            host.mcpRelayToken.awaitState(timeoutMs = 5_000L, what = "rotated MCP relay token") {
                it.isNotEmpty() && it != seededRelay
            }
        }
        assertNotEquals(rotatedBearer, rotatedRelay)

        runBlocking { host.ensureMcpTokensLoaded() }
        assertEquals(rotatedBearer, host.mcpBearerToken.value)
        assertEquals(rotatedRelay, host.mcpRelayToken.value)
        assertEquals(0, mainThreadKeyLoads.get())
    }

    @Test
    fun `ViewerHost hydrates MCP tokens asynchronously on IO when mcpEnabled is true`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mainThread = Thread.currentThread()
        val rawPrefs = McpTestSharedPreferences(mainThread = mainThread)
        val validKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val keyLoads = AtomicInteger(0)
        val mainThreadKeyLoads = AtomicInteger(0)
        val store = SecretStore(rawPrefs, alias = "test_mcp_enabled") {
            keyLoads.incrementAndGet()
            if (Thread.currentThread() === mainThread) {
                mainThreadKeyLoads.incrementAndGet()
            }
            validKey
        }
        val prefs = Prefs(sp = rawPrefs, secrets = store)
        prefs.mcpEnabled = true

        val host = ViewerHost(app, prefs)
        assertEquals(0, mainThreadKeyLoads.get())

        runBlocking {
            val _ = host.mcpBearerToken.awaitState(timeoutMs = 5_000L, what = "MCP bearer token hydration") { it.length >= 22 }
            val _ = host.mcpRelayToken.awaitState(timeoutMs = 5_000L, what = "MCP relay token hydration") { it.length >= 22 }
        }
        assertNotEquals(host.mcpBearerToken.value, host.mcpRelayToken.value)
        assertEquals(0, mainThreadKeyLoads.get())
        assertEquals(1, keyLoads.get())
    }

    @Test
    fun `configure_viewer_settings accepts every documented graphicsPreset including recommended and case variants`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(McpTestSharedPreferences()))
        val bridge = McpSessionBridgeImpl(host)

        val expectedRecommended = host.recommendedGraphicsPreset
        val documentedCases = listOf(
            "low" to GraphicsPreset.LOW,
            "LOW" to GraphicsPreset.LOW,
            "medium" to GraphicsPreset.MID,
            "MEDIUM" to GraphicsPreset.MID,
            "Mid" to GraphicsPreset.MID,
            "high" to GraphicsPreset.HIGH,
            "HIGH" to GraphicsPreset.HIGH,
            "ultra" to GraphicsPreset.ULTRA,
            "ULTRA" to GraphicsPreset.ULTRA,
            "recommended" to expectedRecommended,
            "RECOMMENDED" to expectedRecommended,
            "Recommended" to expectedRecommended,
        )

        runBlocking {
            for ((input, expectedPreset) in documentedCases) {
                val res = bridge.executeTool(
                    "configure_viewer_settings",
                    buildJsonObject { put("graphicsPreset", input) },
                )
                assertFalse("Expected graphicsPreset='$input' to succeed, got: ${res.text}", res.isError)
                assertTrue(
                    "Expected response for '$input' to name resolved preset '${expectedPreset.label}', got: ${res.text}",
                    res.text.contains("graphicsPreset=${expectedPreset.label}"),
                )
                assertEquals(
                    "Applied draw distance should match ${expectedPreset.name} for input '$input'",
                    expectedPreset.drawDistanceMeters,
                    host.drawDistanceMeters.value,
                )
            }

            val unknown = bridge.executeTool(
                "configure_viewer_settings",
                buildJsonObject { put("graphicsPreset", "potato") },
            )
            assertTrue("Unknown graphicsPreset must return isError=true", unknown.isError)
            assertTrue(unknown.text.contains("recommended"))
        }
    }

    @Test
    fun `requestAppNavigation defers active route writes until Compose consumes stamp and reports route`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(McpTestSharedPreferences()))

        val stamp = host.requestAppNavigation(
            tab = "PEOPLE",
            moreScreen = "SETTINGS",
            worldTool = "VOICE_MIXER",
            zenMode = true,
            startupOverlay = "DIAGNOSTICS",
        )
        assertTrue("Expected positive monotonic stamp, got $stamp", stamp > 0L)

        // Active flows must remain unchanged until Compose consumes the request and reports back.
        assertEquals("CHAT", host.activeAppTab.value)
        assertEquals(null, host.activeMoreSubscreen.value)
        assertEquals("NONE", host.activeWorldToolName.value)
        assertFalse(host.zenModeActive.value)
        assertEquals("NONE", host.activeStartupOverlay.value)

        // Pending flows hold the generated stamp and normalized targets.
        assertEquals(stamp to "PEOPLE", host.pendingTabNavigation.value)
        assertEquals(stamp to "SETTINGS", host.pendingMoreNavigation.value)
        assertEquals(stamp to "VOICE_MIXER", host.pendingWorldToolNavigation.value)
        assertEquals(stamp to true, host.pendingZenModeRequest.value)
        assertEquals(stamp to "DIAGNOSTICS", host.pendingStartupOverlayNavigation.value)

        // Stale reports for previous routes must not overwrite or consume pending requests.
        host.reportAppTab("CHAT")
        host.reportMoreSubscreen(null)
        assertEquals(stamp to "PEOPLE", host.pendingTabNavigation.value)
        assertEquals(stamp to "SETTINGS", host.pendingMoreNavigation.value)

        // Simulate Compose consuming each stamp and reporting the rendered routes.
        host.consumeTabNavigation(stamp)
        host.reportAppTab("PEOPLE")
        host.consumeMoreNavigation(stamp)
        host.reportMoreSubscreen("SETTINGS")
        host.consumeWorldToolNavigation(stamp)
        host.reportWorldTool("VOICE_MIXER")
        host.consumeZenModeRequest(stamp)
        host.reportZenMode(true)
        host.consumeStartupOverlayNavigation(stamp)
        host.reportStartupOverlay("DIAGNOSTICS")

        assertEquals(null, host.pendingTabNavigation.value)
        assertEquals(null, host.pendingMoreNavigation.value)
        assertEquals(null, host.pendingWorldToolNavigation.value)
        assertEquals(null, host.pendingZenModeRequest.value)
        assertEquals(null, host.pendingStartupOverlayNavigation.value)
        assertEquals("PEOPLE", host.activeAppTab.value)
        assertEquals("SETTINGS", host.activeMoreSubscreen.value)
        assertEquals("VOICE_MIXER", host.activeWorldToolName.value)
        assertTrue(host.zenModeActive.value)
        assertEquals("DIAGNOSTICS", host.activeStartupOverlay.value)
    }

    @Test
    fun `navigate_app reports settled=false when Compose has not consumed the request including already-active route`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(McpTestSharedPreferences()))
        val bridge = McpSessionBridgeImpl(host)

        runBlocking {
            // Even requesting the already-active tab (CHAT) must report settled=false when unconsumed.
            val sameTabRes = bridge.executeTool("navigate_app", buildJsonObject { put("tab", "CHAT") })
            assertFalse("navigate_app(CHAT) failed: ${sameTabRes.text}", sameTabRes.isError)
            val sameTabJson = Json.parseToJsonElement(sameTabRes.text).jsonObject
            assertFalse(
                "Unconsumed request for already-active tab must report settled=false",
                sameTabJson["settled"]!!.jsonPrimitive.boolean,
            )
            assertEquals("CHAT", host.pendingTabNavigation.value?.second)

            // Requesting new routes without Compose leaves active flows unchanged and reports settled=false.
            val unconsumedRes = bridge.executeTool(
                "navigate_app",
                buildJsonObject {
                    put("tab", "MORE")
                    put("moreScreen", "SETTINGS")
                    put("worldTool", "VOICE_MIXER")
                    put("zenMode", true)
                    put("startupOverlay", "DIAGNOSTICS")
                },
            )
            assertFalse("navigate_app failed: ${unconsumedRes.text}", unconsumedRes.isError)
            val unconsumedJson = Json.parseToJsonElement(unconsumedRes.text).jsonObject
            assertFalse(
                "Unconsumed navigation request must report settled=false",
                unconsumedJson["settled"]!!.jsonPrimitive.boolean,
            )
            assertEquals("CHAT", unconsumedJson["activeTab"]?.jsonPrimitive?.content)
            assertEquals("NONE", unconsumedJson["activeMoreScreen"]?.jsonPrimitive?.content)
            assertEquals("NONE", unconsumedJson["activeWorldTool"]?.jsonPrimitive?.content)
            assertFalse(unconsumedJson["zenMode"]!!.jsonPrimitive.boolean)
            assertEquals("NONE", unconsumedJson["startupOverlay"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `navigate_app waits for Compose stamp consumption and reports settled=true across tabs, more screens, tools, zen, and overlays`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(McpTestSharedPreferences()))
        val bridge = McpSessionBridgeImpl(host)

        runBlocking {
            // Simulate Compose LaunchedEffect consumers acknowledging stamps and reporting routes.
            val tabCollector = launch {
                host.pendingTabNavigation.collect { req ->
                    if (req != null) {
                        host.consumeTabNavigation(req.first)
                        host.reportAppTab(req.second)
                        if (req.second != "MORE") {
                            host.reportMoreSubscreen(null)
                        }
                    }
                }
            }
            val moreCollector = launch {
                host.pendingMoreNavigation.collect { req ->
                    if (req != null) {
                        host.consumeMoreNavigation(req.first)
                        host.reportMoreSubscreen(req.second)
                    }
                }
            }
            val toolCollector = launch {
                host.pendingWorldToolNavigation.collect { req ->
                    if (req != null) {
                        host.consumeWorldToolNavigation(req.first)
                        host.reportWorldTool(req.second)
                    }
                }
            }
            val zenCollector = launch {
                host.pendingZenModeRequest.collect { req ->
                    if (req != null) {
                        host.consumeZenModeRequest(req.first)
                        host.reportZenMode(req.second)
                    }
                }
            }
            val overlayCollector = launch {
                host.pendingStartupOverlayNavigation.collect { req ->
                    if (req != null) {
                        host.consumeStartupOverlayNavigation(req.first)
                        host.reportStartupOverlay(req.second)
                    }
                }
            }

            try {
                val tabSequence = listOf("CHAT", "PEOPLE", "RADAR", "MAP", "WORLD", "MORE")
                for (tab in tabSequence) {
                    val nav = bridge.executeTool("navigate_app", buildJsonObject { put("tab", tab) })
                    assertFalse("navigate_app($tab) failed: ${nav.text}", nav.isError)
                    val navJson = Json.parseToJsonElement(nav.text).jsonObject
                    assertTrue("navigate_app($tab) should settle once consumed", navJson["settled"]!!.jsonPrimitive.boolean)
                    assertEquals(tab, navJson["activeTab"]?.jsonPrimitive?.content)

                    val state = bridge.executeTool("get_app_state", buildJsonObject {})
                    val stateJson = Json.parseToJsonElement(state.text).jsonObject
                    assertEquals(tab, stateJson["activeTab"]?.jsonPrimitive?.content)
                    if (tab != "MORE") {
                        assertEquals("NONE", stateJson["activeMoreScreen"]?.jsonPrimitive?.content)
                    }
                }

                for (moreScreen in listOf("MCP_AGENT", "SETTINGS", "DIAGNOSTICS", "MCP_AGENT")) {
                    val nav = bridge.executeTool(
                        "navigate_app",
                        buildJsonObject {
                            put("tab", "MORE")
                            put("moreScreen", moreScreen)
                        },
                    )
                    assertFalse("navigate_app(MORE, $moreScreen) failed: ${nav.text}", nav.isError)
                    val navJson = Json.parseToJsonElement(nav.text).jsonObject
                    assertTrue("navigate_app(MORE, $moreScreen) should settle", navJson["settled"]!!.jsonPrimitive.boolean)
                    assertEquals("MORE", navJson["activeTab"]?.jsonPrimitive?.content)
                    assertEquals(moreScreen, navJson["activeMoreScreen"]?.jsonPrimitive?.content)
                }

                // Leaving MORE clears activeMoreScreen when Compose reports the new non-MORE tab.
                val backToRadar = bridge.executeTool("navigate_app", buildJsonObject { put("tab", "RADAR") })
                assertFalse(backToRadar.isError)
                assertTrue(Json.parseToJsonElement(backToRadar.text).jsonObject["settled"]!!.jsonPrimitive.boolean)
                val afterRadar = Json.parseToJsonElement(bridge.executeTool("get_app_state", buildJsonObject {}).text).jsonObject
                assertEquals("RADAR", afterRadar["activeTab"]?.jsonPrimitive?.content)
                assertEquals("NONE", afterRadar["activeMoreScreen"]?.jsonPrimitive?.content)

                // World tool, zen mode, and startup overlay settle once consumed.
                val extraNav = bridge.executeTool(
                    "navigate_app",
                    buildJsonObject {
                        put("worldTool", "VOICE_MIXER")
                        put("zenMode", true)
                        put("startupOverlay", "DIAGNOSTICS")
                    },
                )
                assertFalse(extraNav.isError)
                val extraJson = Json.parseToJsonElement(extraNav.text).jsonObject
                assertTrue(extraJson["settled"]!!.jsonPrimitive.boolean)
                assertEquals("VOICE_MIXER", extraJson["activeWorldTool"]?.jsonPrimitive?.content)
                assertTrue(extraJson["zenMode"]!!.jsonPrimitive.boolean)
                assertEquals("DIAGNOSTICS", extraJson["startupOverlay"]?.jsonPrimitive?.content)

                // Diagnostics breadcrumbs must record every reported navigation including RADAR and MCP_AGENT.
                val breadcrumbs = host.bugReporter.recentBreadcrumbs(50).map { it.message }
                assertTrue(
                    "Expected RADAR breadcrumb in $breadcrumbs",
                    breadcrumbs.any { it.contains("Screen: RADAR") },
                )
                assertTrue(
                    "Expected MCP_AGENT breadcrumb in $breadcrumbs",
                    breadcrumbs.any { it.contains("Screen: MCP_AGENT") },
                )
            } finally {
                tabCollector.cancel()
                moreCollector.cancel()
                toolCollector.cancel()
                zenCollector.cancel()
                overlayCollector.cancel()
                coroutineContext.cancelChildren()
            }
        }
    }

    @Test
    fun `search_scene_objects with empty query lists loaded root objects up to limit in a populated scene`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(McpTestSharedPreferences()))
        val bridge = McpSessionBridgeImpl(host)

        // Populate scene with 25 root objects including objects > 64m away from default avatar position (128, 128, 30)
        // and blank hover text to verify fallback naming.
        for (i in 1..25) {
            val objId = UUID(0L, i.toLong())
            val zOffset = if (i <= 5) 2f * i else 80f + i * 5f
            host.session.scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = 1000L + i,
                            fullId = objId,
                            position = Vec3(128f, 128f, 30f + zOffset),
                            text = if (i == 1) {
                                "Cafe Table"
                            } else if (i == 2) {
                                "   "
                            } else {
                                ""
                            },
                        ),
                    ),
                ),
            )
        }

        runBlocking {
            val emptyQueryRes = bridge.executeTool(
                "search_scene_objects",
                buildJsonObject {
                    put("query", "")
                    put("limit", 20)
                },
            )
            assertFalse("Empty query search_scene_objects should succeed", emptyQueryRes.isError)
            val emptyJson = Json.parseToJsonElement(emptyQueryRes.text).jsonObject
            assertEquals(20, emptyJson["count"]?.jsonPrimitive?.int)
            val objects = emptyJson["objects"]!!.jsonArray
            assertEquals(20, objects.size)
            assertEquals("Cafe Table", objects[0].jsonObject["name"]?.jsonPrimitive?.content)
            assertEquals("Object #1002", objects[1].jsonObject["name"]?.jsonPrimitive?.content)

            // Explicit maxDistanceMeters still filters by radius.
            val nearOnlyRes = bridge.executeTool(
                "search_scene_objects",
                buildJsonObject {
                    put("query", "")
                    put("maxDistanceMeters", 20.0)
                    put("limit", 20)
                },
            )
            val nearJson = Json.parseToJsonElement(nearOnlyRes.text).jsonObject
            assertEquals(5, nearJson["count"]?.jsonPrimitive?.int)

            // Non-empty query filters by name substring.
            val namedRes = bridge.executeTool(
                "search_scene_objects",
                buildJsonObject {
                    put("query", "cafe")
                    put("limit", 10)
                },
            )
            val namedJson = Json.parseToJsonElement(namedRes.text).jsonObject
            assertEquals(1, namedJson["count"]?.jsonPrimitive?.int)
        }
    }

    @Test
    fun `ui_interact rejects mutating actions while MCP approvals are pending and resumes after resolution`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(McpTestSharedPreferences()))
        val bridge = McpSessionBridgeImpl(host)
        host.setMcpToolPermission("get_app_state", McpToolPermission.ASK)

        runBlocking {
            val blockedActions = listOf(
                "tap",
                "long_press",
                "double_tap",
                "text",
                "type_text",
                "swipe",
                "scroll",
                "back",
                "focus",
                "key",
            )

            // 1. Pending approval blocks every mutating ui_interact action and resumes once denied.
            val denyJob = launch(liveIoTestDispatcher()) {
                val _ = host.mcpPolicy.authorizeAndExecuteTool(
                    clientName = "TestAgent",
                    toolName = "get_app_state",
                    arguments = buildJsonObject {},
                    bridge = bridge,
                )
            }
            val pendingForDeny = host.mcpPolicy.pendingApprovals.awaitState(
                timeoutMs = 5_000L,
                what = "pending MCP approval for deny check",
            ) { it.isNotEmpty() }.first()

            for (action in blockedActions) {
                val blocked = bridge.executeTool(
                    "ui_interact",
                    buildJsonObject { put("action", action) },
                )
                assertTrue("Expected ui_interact '$action' to be blocked while approval is pending", blocked.isError)
                assertTrue(
                    "Expected pending-approval policy error for '$action', got: ${blocked.text}",
                    blocked.text.contains("approval", ignoreCase = true) &&
                        blocked.text.contains("human interaction", ignoreCase = true),
                )
            }

            // Read-only wait_for is not rejected by the pending-approval gate.
            val waitForWhilePending = bridge.executeTool(
                "ui_interact",
                buildJsonObject { put("action", "wait_for") },
            )
            assertFalse(
                "wait_for should not hit the pending-approval policy error, got: ${waitForWhilePending.text}",
                waitForWhilePending.text.contains("human interaction", ignoreCase = true),
            )

            host.resolveMcpApproval(pendingForDeny.id, McpApprovalChoice.DENY)
            val _ = host.mcpPolicy.pendingApprovals.awaitState(
                timeoutMs = 5_000L,
                what = "pending MCP approvals cleared after deny",
            ) { it.isEmpty() }
            denyJob.join()

            val afterDeny = bridge.executeTool(
                "ui_interact",
                buildJsonObject { put("action", "text") },
            )
            assertFalse(
                "ui_interact should resume after approval is denied, got: ${afterDeny.text}",
                afterDeny.text.contains("human interaction", ignoreCase = true),
            )
            assertTrue(
                "Expected post-deny ui_interact to reach McpUiAutomation validation, got: ${afterDeny.text}",
                afterDeny.text.contains("requires a 'value' argument", ignoreCase = true),
            )

            // 2. Resolving via APPROVE_ONCE also clears the pending-approval gate.
            val approveJob = launch(liveIoTestDispatcher()) {
                val _ = host.mcpPolicy.authorizeAndExecuteTool(
                    clientName = "TestAgent",
                    toolName = "get_app_state",
                    arguments = buildJsonObject {},
                    bridge = bridge,
                )
            }
            val pendingForApprove = host.mcpPolicy.pendingApprovals.awaitState(
                timeoutMs = 5_000L,
                what = "pending MCP approval for approve check",
            ) { it.isNotEmpty() }.first()

            val blockedDuringSecond = bridge.executeTool(
                "ui_interact",
                buildJsonObject { put("action", "tap") },
            )
            assertTrue(blockedDuringSecond.isError)
            assertTrue(blockedDuringSecond.text.contains("human interaction", ignoreCase = true))

            host.resolveMcpApproval(pendingForApprove.id, McpApprovalChoice.APPROVE_ONCE)
            val _ = host.mcpPolicy.pendingApprovals.awaitState(
                timeoutMs = 5_000L,
                what = "pending MCP approvals cleared after approve",
            ) { it.isEmpty() }
            approveJob.join()

            val afterApprove = bridge.executeTool(
                "ui_interact",
                buildJsonObject { put("action", "focus") },
            )
            assertFalse(
                "ui_interact should resume after approval is resolved, got: ${afterApprove.text}",
                afterApprove.text.contains("human interaction", ignoreCase = true),
            )
            assertTrue(
                "Expected post-approve ui_interact to reach McpUiAutomation validation, got: ${afterApprove.text}",
                afterApprove.text.contains("focus requires one of", ignoreCase = true),
            )

            // Defense-in-depth: even when no approval is pending, mcp_approve_* tags stay blocked.
            val protectedTagTap = bridge.executeTool(
                "ui_interact",
                buildJsonObject {
                    put("action", "tap")
                    put("testTag", "mcp_approve_once_button")
                },
            )
            assertFalse(
                "Expected defense-in-depth refusal for mcp_approve_once_button, got: ${protectedTagTap.text}",
                protectedTagTap.text.contains("human interaction", ignoreCase = true),
            )
            assertTrue(
                "Expected protected MCP approval control refusal, got: ${protectedTagTap.text}",
                protectedTagTap.text.contains("protected MCP approval control", ignoreCase = true),
            )
        }
    }

    @Test
    fun `incompleteTransformGroups flags only partially provided axis groups`() {
        // Omitted groups (0 axes) are preserved; complete groups (3 axes) are fine,
        // including a single complete group such as position-only.
        assertEquals(emptyList<String>(), incompleteTransformGroups(0, 0, 0))
        assertEquals(emptyList<String>(), incompleteTransformGroups(3, 0, 0))
        assertEquals(emptyList<String>(), incompleteTransformGroups(0, 3, 3))
        assertEquals(emptyList<String>(), incompleteTransformGroups(3, 3, 3))

        // Partial groups need current values from the scene snapshot.
        assertEquals(listOf("position (x/y/z)"), incompleteTransformGroups(1, 0, 0))
        assertEquals(listOf("position (x/y/z)"), incompleteTransformGroups(2, 3, 3))
        assertEquals(listOf("rotation (rotationX/Y/Z)"), incompleteTransformGroups(3, 2, 0))
        assertEquals(listOf("scale (scaleX/Y/Z)"), incompleteTransformGroups(0, 0, 1))
        assertEquals(
            listOf("position (x/y/z)", "rotation (rotationX/Y/Z)", "scale (scaleX/Y/Z)"),
            incompleteTransformGroups(1, 2, 1),
        )
    }

    @Test
    fun `configure_viewer_settings applies pocketModeEnabled, frameRateCap, and cellularDataSaverPreset and rejects unknown keys`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(McpTestSharedPreferences()))
        val bridge = McpSessionBridgeImpl(host)

        runBlocking {
            val applyResult = bridge.executeTool(
                "configure_viewer_settings",
                buildJsonObject {
                    put("pocketModeEnabled", true)
                    put("frameRateCap", "30")
                    put("cellularDataSaverPreset", "strict")
                },
            )
            assertFalse("Expected valid endurance settings to succeed, got: ${applyResult.text}", applyResult.isError)
            assertTrue(host.pocketModeEnabled.value)
            assertEquals(FrameRateCap.FPS_30, host.frameRateCap.value)
            assertEquals(CellularDataSaverPreset.STRICT, host.cellularDataSaverPreset.value)

            val restoreResult = bridge.executeTool(
                "configure_viewer_settings",
                buildJsonObject {
                    put("pocketModeEnabled", false)
                    put("frameRateCap", "auto")
                    put("cellularDataSaverPreset", "balanced")
                },
            )
            assertFalse("Expected restore settings to succeed, got: ${restoreResult.text}", restoreResult.isError)
            assertFalse(host.pocketModeEnabled.value)
            assertEquals(FrameRateCap.AUTO, host.frameRateCap.value)
            assertEquals(CellularDataSaverPreset.BALANCED, host.cellularDataSaverPreset.value)

            val badFps = bridge.executeTool(
                "configure_viewer_settings",
                buildJsonObject { put("frameRateCap", "120") },
            )
            assertTrue("Unknown frameRateCap must return isError=true", badFps.isError)
            assertEquals(FrameRateCap.AUTO, host.frameRateCap.value)

            val badDataSaver = bridge.executeTool(
                "configure_viewer_settings",
                buildJsonObject { put("cellularDataSaverPreset", "turbo") },
            )
            assertTrue("Unknown cellularDataSaverPreset must return isError=true", badDataSaver.isError)
            assertEquals(CellularDataSaverPreset.BALANCED, host.cellularDataSaverPreset.value)
        }
    }
}
