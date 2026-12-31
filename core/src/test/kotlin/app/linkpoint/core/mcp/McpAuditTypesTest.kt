package app.linkpoint.core.mcp

import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class McpAuditTypesTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun policyControllerRecordsTypedActorsAndEventsWithRedaction() = runTest {
        val policy = McpPolicyController()
        val bridge = object : McpSessionBridge {
            override suspend fun executeTool(
                toolName: String,
                arguments: JsonObject,
            ): McpExecutionResult = McpExecutionResult(isError = false, text = "ok:$toolName")

            override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{\"uri\":\"$uri\"}")

            override fun onKillSwitchTriggered() = Unit
        }

        policy.applyPermissionProfile(McpPermissionProfile.INTERACTIVE_ASK)
        val profileEntry = policy.auditLog.value.first()
        assertEquals(McpAuditActor.User, profileEntry.actor)
        assertEquals(McpAuditEvent.PermissionProfileApplied(McpPermissionProfile.INTERACTIVE_ASK), profileEntry.event)
        assertEquals("PROFILE_INTERACTIVE_ASK", profileEntry.action)
        assertTrue(profileEntry.summary.contains(McpPermissionProfile.INTERACTIVE_ASK.label))

        policy.triggerKillSwitch(McpKillSwitchSource.WORLD_HUD)
        val killEntry = policy.auditLog.value.first()
        assertEquals(McpAuditActor.KillSwitch(McpKillSwitchSource.WORLD_HUD), killEntry.actor)
        assertEquals(McpAuditEvent.KillSwitchEngaged(McpKillSwitchSource.WORLD_HUD), killEntry.event)
        assertEquals(McpAuditDecision.KILLED, killEntry.decision)
        assertEquals("World HUD", killEntry.clientName)
        assertEquals("EMERGENCY_KILL_SWITCH", killEntry.action)

        policy.resetKillSwitch()
        val resetEntry = policy.auditLog.value.first()
        assertEquals(McpAuditActor.User, resetEntry.actor)
        assertEquals(McpAuditEvent.KillSwitchReset, resetEntry.event)
        assertEquals("REARM_MCP", resetEntry.action)

        // Tool call with empty arguments stores empty argumentsSummary and exposes English fallback.
        val emptyArgsResult = policy.authorizeAndExecuteTool(
            clientName = "Claude Desktop",
            toolName = "get_recent_chat",
            arguments = JsonObject(emptyMap()),
            bridge = bridge,
        )
        assertFalse(emptyArgsResult.isError)
        val emptyArgsEntry = policy.auditLog.value.first()
        assertEquals(McpAuditActor.ExternalClient("Claude Desktop"), emptyArgsEntry.actor)
        val toolEvent = emptyArgsEntry.event as McpAuditEvent.ToolCall
        assertEquals("get_recent_chat", toolEvent.toolName)
        assertEquals("", toolEvent.argumentsSummary)
        assertEquals(McpAuditEvent.NO_ARGUMENTS_ENGLISH, emptyArgsEntry.summary)

        // Sensitive arguments remain redacted in typed audit events.
        val sensitiveResult = policy.authorizeAndExecuteTool(
            clientName = "Claude Desktop",
            toolName = "unknown_secret_tool",
            arguments = JsonObject(
                mapOf(
                    "password" to JsonPrimitive("hunter2"),
                    "header" to JsonPrimitive("Bearer top-secret-token-value"),
                ),
            ),
            bridge = bridge,
        )
        assertTrue(sensitiveResult.isError)
        val redactedEntry = policy.auditLog.value.first()
        val unknownEvent = redactedEntry.event as McpAuditEvent.UnknownTool
        assertFalse(unknownEvent.argumentsSummary.contains("hunter2"))
        assertFalse(unknownEvent.argumentsSummary.contains("top-secret-token-value"))
        assertTrue(unknownEvent.argumentsSummary.contains("[REDACTED]"))
    }

    @Test
    fun fromClientNameClassifiesInternalActorsAndPreservesExternalClients() {
        assertEquals(McpAuditActor.User, McpAuditActor.fromClientName("User"))
        assertEquals(McpAuditActor.QuickRoutine, McpAuditActor.fromClientName(QuickRoutineRunner.DEFAULT_CLIENT_NAME))
        assertEquals(McpAuditActor.AutoRule, McpAuditActor.fromClientName(AutomationRuleEngine.AUTOMATION_CLIENT_NAME))
        assertEquals(McpAuditActor.CommandPalette, McpAuditActor.fromClientName(CommandPaletteRegistry.CLIENT_NAME))
        assertEquals(McpAuditActor.AppFunctions(), McpAuditActor.fromClientName("AppFunctions"))
        assertEquals(
            McpAuditActor.AppFunctions("com.example.assistant"),
            McpAuditActor.fromClientName("AppFunctions (com.example.assistant)"),
        )
        assertEquals(
            McpAuditActor.ExternalIntent("com.example.nfc"),
            McpAuditActor.fromClientName("External Intent (com.example.nfc)"),
        )
        assertEquals(
            McpAuditActor.RoutineTrigger(McpRoutineTriggerSource.VOICE_ASSISTANT),
            McpAuditActor.fromClientName("Voice Assistant"),
        )
        assertEquals(
            McpAuditActor.ExternalClient("Cursor MCP"),
            McpAuditActor.fromClientName("Cursor MCP"),
        )
    }
}
