package app.linkpoint.viewer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.world.CapturedSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
class McpSubCapabilityPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private var registeredActivity: Activity? = null

    @After
    fun tearDown() {
        registeredActivity?.let { McpUiAutomation.unregister(it) }
        registeredActivity = null
    }

    private fun newBridgeWithHost(): Pair<ViewerHost, McpSessionBridgeImpl> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val rawPrefs = app.getSharedPreferences("mcp_sub_capability_policy_test_prefs", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(rawPrefs, alias = "mcp_sub_capability_policy_test_key") { key }
        val prefs = Prefs(sp = rawPrefs, secrets = store)
        prefs.mcpEnabled = false
        val host = ViewerHost(app, prefs)
        return host to McpSessionBridgeImpl(host)
    }

    private fun registerTestActivityWithText(label: String): Activity = runBlocking(Dispatchers.Main) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val container = FrameLayout(activity)
        val textView = TextView(activity).apply {
            text = label
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.viewIdResourceName = "linkpoint_policy_tag"
                }
            }
        }
        container.addView(textView)
        activity.setContentView(container)
        McpUiAutomation.register(activity)
        registeredActivity = activity
        activity
    }

    @Test
    @LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
    fun assertAppStateBlocksUiTextAndTestTagWhenGetUiTreeIsOffOrAsk() {
        val (host, bridge) = newBridgeWithHost()
        val _ = registerTestActivityWithText("Linkpoint Policy Sentinel")

        for (permission in listOf(McpToolPermission.OFF, McpToolPermission.ASK)) {
            host.mcpPolicy.setPermission("get_ui_tree", permission)

            val textResult = runBlocking {
                bridge.executeTool(
                    "assert_app_state",
                    buildJsonObject { put("expectedUiText", "Linkpoint Policy Sentinel") },
                )
            }
            assertTrue("Expected isError=true when get_ui_tree=$permission", textResult.isError)
            val textJson = Json.parseToJsonElement(textResult.text).jsonObject
            assertFalse(textJson["passed"]!!.jsonPrimitive.boolean)
            val textActual = textJson["actual"]!!.jsonObject
            assertFalse("uiTextFound must be omitted when blocked", textActual.containsKey("uiTextFound"))
            assertFalse("uiTestTagFound must be omitted when blocked", textActual.containsKey("uiTestTagFound"))
            val textFailures = textJson["failures"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(
                "Expected failure mentioning get_ui_tree and ${permission.name}, got $textFailures",
                textFailures.any { it.contains("get_ui_tree") && it.contains(permission.name) },
            )

            val tagResult = runBlocking {
                bridge.executeTool(
                    "assert_app_state",
                    buildJsonObject { put("expectedUiTestTag", "linkpoint_policy_tag") },
                )
            }
            assertTrue("Expected isError=true for testTag when get_ui_tree=$permission", tagResult.isError)
            val tagJson = Json.parseToJsonElement(tagResult.text).jsonObject
            assertFalse(tagJson["passed"]!!.jsonPrimitive.boolean)
            val tagActual = tagJson["actual"]!!.jsonObject
            assertFalse("uiTextFound must be omitted when blocked", tagActual.containsKey("uiTextFound"))
            assertFalse("uiTestTagFound must be omitted when blocked", tagActual.containsKey("uiTestTagFound"))
            val tagFailures = tagJson["failures"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(
                "Expected failure mentioning get_ui_tree and ${permission.name}, got $tagFailures",
                tagFailures.any { it.contains("get_ui_tree") && it.contains(permission.name) },
            )
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
    fun assertAppStateSucceedsForUiTextAndTestTagWhenGetUiTreeIsAllow() {
        val (host, bridge) = newBridgeWithHost()
        val _ = registerTestActivityWithText("Linkpoint Policy Sentinel")
        host.mcpPolicy.setPermission("get_ui_tree", McpToolPermission.ALLOW)

        val result = runBlocking {
            bridge.executeTool(
                "assert_app_state",
                buildJsonObject {
                    put("expectedUiText", "Linkpoint Policy Sentinel")
                    put("expectedUiTestTag", "linkpoint_policy_tag")
                },
            )
        }
        assertFalse("Expected assert_app_state to succeed when get_ui_tree=ALLOW: ${result.text}", result.isError)
        val json = Json.parseToJsonElement(result.text).jsonObject
        assertTrue(json["passed"]!!.jsonPrimitive.boolean)
        val actual = json["actual"]!!.jsonObject
        assertTrue(actual["uiTextFound"]!!.jsonPrimitive.boolean)
        assertTrue(actual["uiTestTagFound"]!!.jsonPrimitive.boolean)
        assertTrue(json["failures"]!!.jsonArray.isEmpty())
    }

    @Test
    fun assertAppStatePreservesNonUiAssertionsWhenGetUiTreeIsRestricted() {
        val (host, bridge) = newBridgeWithHost()
        val currentState = host.session.state.value.name
        val currentTab = host.activeAppTab.value

        for (permission in listOf(McpToolPermission.OFF, McpToolPermission.ASK)) {
            host.mcpPolicy.setPermission("get_ui_tree", permission)

            val result = runBlocking {
                bridge.executeTool(
                    "assert_app_state",
                    buildJsonObject {
                        put("expectedConnectionState", currentState)
                        put("expectedTab", currentTab)
                    },
                )
            }
            assertFalse(
                "Non-UI assertions should pass when get_ui_tree=$permission: ${result.text}",
                result.isError,
            )
            val json = Json.parseToJsonElement(result.text).jsonObject
            assertTrue(json["passed"]!!.jsonPrimitive.boolean)
            assertTrue(json["failures"]!!.jsonArray.isEmpty())
        }
    }

    @Test
    fun diagnosticsBundleOmitsViewportWhenCaptureViewportAndSceneIsOffOrAsk() {
        val (host, bridge) = newBridgeWithHost()
        var hookCalls = 0
        host.activeWorldCaptureHook = { _, _, _ ->
            hookCalls += 1
            ViewerHost.CapturedWorldSceneBundle(
                sceneObjectCount = 12,
                sceneDrawnCount = 8,
                snapshot = CapturedSnapshot(
                    jpegBytes = byteArrayOf(1, 2, 3, 4),
                    width = 640,
                    height = 480,
                    thumbnailDataUri = "data:image/jpeg;base64,AQIDBA==",
                ),
            )
        }

        for (permission in listOf(McpToolPermission.OFF, McpToolPermission.ASK)) {
            host.mcpPolicy.setPermission("capture_ui", McpToolPermission.ASK)
            host.mcpPolicy.setPermission("get_ui_tree", McpToolPermission.OFF)
            host.mcpPolicy.setPermission("capture_viewport_and_scene", permission)

            val result = runBlocking {
                bridge.executeTool(
                    "get_diagnostics_bundle",
                    buildJsonObject {
                        put("includeUiCapture", true)
                        put("includeViewport", true)
                        put("includeTree", false)
                    },
                )
            }
            assertFalse(result.isError)
            assertEquals("Viewport capture hook must not run when permission=$permission", 0, hookCalls)
            assertNull("imageBase64 must be null when UI and viewport captures are blocked", result.imageBase64)
            assertNull("imageMimeType must be null when no image is attached", result.imageMimeType)

            val json = Json.parseToJsonElement(result.text).jsonObject
            assertFalse("viewport object must be omitted when blocked", json.containsKey("viewport"))
            val viewportError = json["viewportError"]?.jsonPrimitive?.content
            assertNotNull("Expected viewportError when permission=$permission", viewportError)
            assertTrue(
                "Expected viewportError to mention capture_viewport_and_scene and ${permission.name}, got: $viewportError",
                viewportError!!.contains("capture_viewport_and_scene") && viewportError.contains(permission.name),
            )
            assertEquals("none", json["attachedImage"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun diagnosticsBundleCapturesViewportWhenCaptureViewportAndSceneIsAllow() {
        val (host, bridge) = newBridgeWithHost()
        var hookCalls = 0
        host.activeWorldCaptureHook = { _, _, _ ->
            hookCalls += 1
            ViewerHost.CapturedWorldSceneBundle(
                sceneObjectCount = 12,
                sceneDrawnCount = 8,
                snapshot = CapturedSnapshot(
                    jpegBytes = byteArrayOf(1, 2, 3, 4),
                    width = 640,
                    height = 480,
                    thumbnailDataUri = "data:image/jpeg;base64,AQIDBA==",
                ),
            )
        }
        host.mcpPolicy.setPermission("capture_viewport_and_scene", McpToolPermission.ALLOW)

        val result = runBlocking {
            bridge.executeTool(
                "get_diagnostics_bundle",
                buildJsonObject {
                    put("includeUiCapture", false)
                    put("includeViewport", true)
                    put("includeTree", false)
                },
            )
        }
        assertFalse(result.isError)
        assertEquals(1, hookCalls)
        assertNotNull(result.imageBase64)
        assertEquals("image/jpeg", result.imageMimeType)

        val json = Json.parseToJsonElement(result.text).jsonObject
        assertFalse("viewportError must be absent when allowed", json.containsKey("viewportError"))
        val viewport = json["viewport"]!!.jsonObject
        assertEquals(12, viewport["sceneObjectCount"]!!.jsonPrimitive.int)
        assertEquals(8, viewport["sceneDrawnCount"]!!.jsonPrimitive.int)
        assertTrue(viewport["hasViewportImage"]!!.jsonPrimitive.boolean)
        assertEquals(640, viewport["imageWidthPx"]!!.jsonPrimitive.int)
        assertEquals(480, viewport["imageHeightPx"]!!.jsonPrimitive.int)
        assertEquals("viewport", json["attachedImage"]?.jsonPrimitive?.content)
    }
}
