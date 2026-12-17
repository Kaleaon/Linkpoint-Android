package app.linkpoint.viewer.appfunctions

import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpAppFunctionsSchema
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.viewer.McpRuntime
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class AppFunctionsBridgeTest {

    private class RecordingBridge(
        private val handler: (String, JsonObject) -> McpExecutionResult = { tool, args ->
            McpExecutionResult(text = """{"tool":"$tool","args":$args}""")
        },
    ) : McpSessionBridge {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var killSwitchCalls = 0

        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
            calls += toolName to arguments
            return handler(toolName, arguments)
        }

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = """{"uri":"$uri"}""")

        override fun onKillSwitchTriggered() {
            killSwitchCalls += 1
        }
    }

    private class FakeBackend(
        override val isSupported: Boolean = true,
    ) : AppFunctionStateBackend {
        val states = LinkedHashMap<String, Boolean>()
        var updateCalls = 0

        override fun setFunctionEnabled(functionId: String, enabled: Boolean) {
            states[functionId] = enabled
            updateCalls += 1
        }
    }

    @Test
    fun generatedAppFunctionsXmlAssetIsPackagedAndValid() {
        val app = RuntimeEnvironment.getApplication()
        val xmlBytes = app.assets.open(McpAppFunctionsSchema.ASSET_FILE_NAME).use { it.readBytes() }
        val xml = xmlBytes.toString(Charsets.UTF_8)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(xmlBytes.inputStream())
        doc.documentElement.normalize()

        assertEquals("appfunctions", doc.documentElement.tagName)
        val nodes = doc.getElementsByTagName("appfunction")
        val ids = (0 until nodes.length).map { idx ->
            (nodes.item(idx) as Element).getElementsByTagName("id").item(0).textContent
        }

        assertEquals(McpAppFunctionsSchema.allFunctionIds().size, ids.size)
        assertTrue(McpAppFunctionsSchema.functionIdForTool("get_avatar_status") in ids)
        assertTrue(McpAppFunctionsSchema.RUN_QUICK_ROUTINE_FUNCTION_ID in ids)
        assertFalse(xml.contains("rez_prim"))
        assertFalse(xml.contains("rename_object"))
        assertFalse(xml.contains("run_app_test_suite"))
    }

    @Test
    fun marshalerCoercesTypedParametersAndUnwrapsSingleElementArrays() {
        val weatherSchema = McpCatalog.TOOLS_BY_NAME.getValue("set_weather").inputSchema
        val weatherJson = AppFunctionsMarshaler.mapToJsonObject(
            rawParams = mapOf(
                "preset" to arrayOf("light_rain"),
                "intensity" to doubleArrayOf(0.75),
            ),
            inputSchema = weatherSchema,
        )
        assertEquals("light_rain", weatherJson["preset"]?.jsonPrimitive?.content)
        assertEquals(0.75, weatherJson["intensity"]?.jsonPrimitive?.doubleOrNull ?: 0.0, 0.0001)

        val chatSchema = McpCatalog.TOOLS_BY_NAME.getValue("get_recent_chat").inputSchema
        val chatJson = AppFunctionsMarshaler.mapToJsonObject(
            rawParams = mapOf("limit" to "15"),
            inputSchema = chatSchema,
        )
        assertEquals(15, chatJson["limit"]?.jsonPrimitive?.intOrNull)

        val diagSchema = McpCatalog.TOOLS_BY_NAME.getValue("get_app_diagnostics").inputSchema
        val diagJson = AppFunctionsMarshaler.mapToJsonObject(
            rawParams = mapOf(
                "includeBreadcrumbs" to "true",
                "includeMeshScan" to booleanArrayOf(false),
            ),
            inputSchema = diagSchema,
        )
        assertEquals(true, diagJson["includeBreadcrumbs"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(false, diagJson["includeMeshScan"]?.jsonPrimitive?.booleanOrNull)
    }

    @Test
    fun safeToolExecutesThroughPolicyAndBridgeWhileMcpBridgeServiceStaysStopped() = runTest {
        McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val execContext = AppFunctionsExecutionContext(
            policyController = policy,
            sessionBridge = bridge,
            quickRoutineRunner = QuickRoutineRunner(policy, bridge),
            routinesProvider = { BuiltInRoutines.ALL },
            isAppFunctionsEnabled = { true },
        )

        val result = AppFunctionsDispatcher.dispatch(
            functionIdentifier = McpAppFunctionsSchema.functionIdForTool("get_avatar_status"),
            arguments = buildJsonObject {},
            callingPackage = "com.google.android.googlequicksearchbox",
            execContext = execContext,
        )

        assertTrue(result is AppFunctionDispatchResult.Success)
        assertEquals(listOf("get_avatar_status"), bridge.calls.map { it.first })
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        val audit = policy.auditLog.value.firstOrNull()
        assertNotNull(audit)
        assertEquals(McpAuditDecision.ALLOWED, audit?.decision)
        assertEquals("AppFunctions (com.google.android.googlequicksearchbox)", audit?.clientName)
    }

    @Test
    fun offToolAndKillSwitchUpdateSyncBackendAndReturnPolicyDenied() = runTest {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val backend = FakeBackend(isSupported = true)
        val syncController = AppFunctionsSyncController(backend = backend, initialMasterEnabled = true)

        val initial = syncController.sync(
            masterEnabled = true,
            permissions = policy.permissions.value,
            killSwitchEngaged = false,
            forcePushAll = true,
        )
        assertEquals(McpAppFunctionsSchema.allFunctionIds().size, initial.enabledFunctionCount)

        // Setting a tool to OFF updates AppFunctionManager enabled state to disabled
        policy.setPermission("get_recent_chat", McpToolPermission.OFF)
        val afterOff = syncController.sync(
            masterEnabled = true,
            permissions = policy.permissions.value,
            killSwitchEngaged = false,
        )
        assertEquals(initial.enabledFunctionCount - 1, afterOff.enabledFunctionCount)
        assertEquals(false, backend.states[McpAppFunctionsSchema.functionIdForTool("get_recent_chat")])

        val execContext = AppFunctionsExecutionContext(
            policyController = policy,
            sessionBridge = bridge,
            quickRoutineRunner = QuickRoutineRunner(policy, bridge),
            routinesProvider = { BuiltInRoutines.ALL },
            isAppFunctionsEnabled = { true },
        )

        val offResult = AppFunctionsDispatcher.dispatch(
            functionIdentifier = McpAppFunctionsSchema.functionIdForTool("get_recent_chat"),
            arguments = buildJsonObject {},
            callingPackage = "com.android.agent",
            execContext = execContext,
        )
        assertTrue(offResult is AppFunctionDispatchResult.Error)
        assertEquals(AppFunctionErrorKind.DENIED, (offResult as AppFunctionDispatchResult.Error).kind)
        assertTrue(bridge.calls.isEmpty())

        // Engaging Kill Switch disables ALL functions and blocks invocations
        policy.triggerKillSwitch("Test") { bridge.onKillSwitchTriggered() }
        val afterKill = syncController.sync(
            masterEnabled = true,
            permissions = policy.permissions.value,
            killSwitchEngaged = policy.killSwitchEngaged.value,
        )
        assertEquals(0, afterKill.enabledFunctionCount)
        assertTrue(backend.states.values.all { !it })

        val killResult = AppFunctionsDispatcher.dispatch(
            functionIdentifier = McpAppFunctionsSchema.functionIdForTool("get_avatar_status"),
            arguments = buildJsonObject {},
            callingPackage = "com.android.agent",
            execContext = execContext,
        )
        assertTrue(killResult is AppFunctionDispatchResult.Error)
        assertEquals(AppFunctionErrorKind.DENIED, (killResult as AppFunctionDispatchResult.Error).kind)
        assertTrue(bridge.calls.isEmpty())
    }

    @Test
    fun masterToggleDisabledBlocksAllInvocationsAndExcludedToolsAreRejected() = runTest {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()

        val disabledContext = AppFunctionsExecutionContext(
            policyController = policy,
            sessionBridge = bridge,
            quickRoutineRunner = QuickRoutineRunner(policy, bridge),
            routinesProvider = { BuiltInRoutines.ALL },
            isAppFunctionsEnabled = { false },
        )
        val disabledResult = AppFunctionsDispatcher.dispatch(
            functionIdentifier = McpAppFunctionsSchema.functionIdForTool("get_avatar_status"),
            arguments = buildJsonObject {},
            callingPackage = "com.android.agent",
            execContext = disabledContext,
        )
        assertTrue(disabledResult is AppFunctionDispatchResult.Error)
        assertEquals(AppFunctionErrorKind.DISABLED, (disabledResult as AppFunctionDispatchResult.Error).kind)

        val enabledContext = disabledContext.copy(isAppFunctionsEnabled = { true })
        for (forbidden in listOf("rez_prim", "rename_object", "run_app_test_suite")) {
            val res = AppFunctionsDispatcher.dispatch(
                functionIdentifier = McpAppFunctionsSchema.functionIdForTool(forbidden),
                arguments = buildJsonObject {},
                callingPackage = "com.android.agent",
                execContext = enabledContext,
            )
            assertTrue("Expected error for forbidden tool $forbidden", res is AppFunctionDispatchResult.Error)
            assertEquals(
                AppFunctionErrorKind.FUNCTION_NOT_FOUND,
                (res as AppFunctionDispatchResult.Error).kind,
            )
        }
        assertTrue(bridge.calls.isEmpty())
    }

    @Test
    fun runQuickRoutineExecutesSavedRoutineByNameThroughQuickRoutineRunner() = runTest {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy, bridge)
        val customRoutine = QuickRoutine(
            id = "sunset_photo",
            name = "Sunset Photo",
            summary = "Set clear weather and check status",
            icon = QuickRoutineIcon.PHOTO_CAMERA,
            steps = listOf(
                QuickRoutineStep(
                    label = "Clear Weather",
                    toolName = "set_weather",
                    arguments = buildJsonObject { put("preset", "clear") },
                ),
                QuickRoutineStep(
                    label = "Avatar Status",
                    toolName = "get_avatar_status",
                ),
            ),
            isBuiltIn = false,
        )
        val execContext = AppFunctionsExecutionContext(
            policyController = policy,
            sessionBridge = bridge,
            quickRoutineRunner = runner,
            routinesProvider = { BuiltInRoutines.ALL + customRoutine },
            isAppFunctionsEnabled = { true },
        )

        val result = AppFunctionsDispatcher.dispatch(
            functionIdentifier = McpAppFunctionsSchema.RUN_QUICK_ROUTINE_FUNCTION_ID,
            arguments = buildJsonObject { put("routineName", "sunset photo") },
            callingPackage = "com.android.agent",
            execContext = execContext,
        )

        assertTrue(result is AppFunctionDispatchResult.Success)
        assertEquals(listOf("set_weather", "get_avatar_status"), bridge.calls.map { it.first })
        val payload = Json.parseToJsonElement((result as AppFunctionDispatchResult.Success).executionResult.text).jsonObject
        assertEquals("completed", payload["status"]?.jsonPrimitive?.content)
        assertEquals("sunset_photo", payload["routineId"]?.jsonPrimitive?.content)
        assertEquals(2, payload["stepsExecuted"]?.jsonPrimitive?.intOrNull)
    }

    @Test
    fun coldStartDisconnectedInvocationReturnsClearStatusWithoutStartingMcpBridgeService() = runTest {
        val app = RuntimeEnvironment.getApplication()
        McpRuntime.policyController = null
        McpRuntime.sessionBridge = null
        McpRuntime.updateStatus(McpRuntimeStatus.Stopped)

        val execContext = AppFunctionsDispatcher.resolveExecutionContext(app)
        assertNotNull("Expected cold-start resolution to initialize ViewerHost/McpRuntime", execContext)

        val result = AppFunctionsDispatcher.dispatch(
            functionIdentifier = McpAppFunctionsSchema.functionIdForTool("get_avatar_status"),
            arguments = buildJsonObject {},
            callingPackage = "com.google.android.googlequicksearchbox",
            execContext = execContext!!,
        )

        assertTrue("Expected disconnected status response, got $result", result is AppFunctionDispatchResult.Success)
        val text = (result as AppFunctionDispatchResult.Success).executionResult.text
        assertTrue("Expected DISCONNECTED in status JSON: $text", text.contains("DISCONNECTED", ignoreCase = true))
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
    }

    @Test
    fun platformBackendIsSafeNoOpBelowApi36() {
        val app = RuntimeEnvironment.getApplication()
        val backend = PlatformAppFunctionStateBackend(app)
        assertFalse("Robolectric SDK 35 must report platform AppFunctions unsupported", backend.isSupported)
        // Must not throw NoClassDefFoundError or VerifyError on pre-API-36 devices.
        backend.setFunctionEnabled(McpAppFunctionsSchema.functionIdForTool("get_avatar_status"), true)
        backend.setFunctionEnabled(McpAppFunctionsSchema.RUN_QUICK_ROUTINE_FUNCTION_ID, false)
    }
}
