package app.linkpoint.viewer

import android.content.Intent
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * Cohesive feature controller for Local & Internet MCP Server control, safety policy,
 * token rotation, and Quick Routines, delegated from [ViewerHost].
 */
internal class ViewerHostMcpController(
    private val host: ViewerHost,
) {
    fun setMcpServerEnabled(enabled: Boolean) {
        host.prefs.mcpEnabled = enabled
        val scopeMode = host.mcpAccessScope.value
        val intent = Intent(host.app, McpBridgeService::class.java)
            .putExtra(McpBridgeService.EXTRA_ENABLED, enabled)
            .putExtra(McpBridgeService.EXTRA_SCOPE, scopeMode.name)
            .putExtra(
                McpBridgeService.EXTRA_LAN_ENABLED,
                scopeMode == McpAccessScope.LAN || scopeMode == McpAccessScope.REMOTE_PUBLIC,
            )
            .putExtra(McpBridgeService.EXTRA_PUBLIC_URL, host.mcpPublicEndpointUrl.value)
            .putExtra(McpBridgeService.EXTRA_RELAY_URL, host.mcpRelayUrl.value)
            .putExtra(McpBridgeService.EXTRA_PORT, host.mcpPort.value)
        if (enabled) {
            host.ensureMcpTokensLoadedAsync()
            try {
                host.app.startForegroundService(intent)
            } catch (e: Exception) {
                host.prefs.mcpEnabled = false
                McpRuntime.updateStatus(
                    McpRuntimeStatus.Failed(e.message ?: "Could not start MCP foreground service"),
                )
            }
        } else {
            host.app.stopService(Intent(host.app, McpBridgeService::class.java))
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
            McpRuntime.updateRelayState(McpRelayConnectionState())
        }
    }

    fun setMcpAccessScope(scopeMode: McpAccessScope) {
        host.prefs.mcpAccessScope = scopeMode
        host.mcpAccessScope.value = scopeMode
        host.mcpLanEnabled.value =
            scopeMode == McpAccessScope.LAN || scopeMode == McpAccessScope.REMOTE_PUBLIC
        if (host.mcpStatus.value is McpRuntimeStatus.Running) {
            setMcpServerEnabled(true)
        }
    }

    fun setMcpLanEnabled(lan: Boolean) {
        setMcpAccessScope(if (lan) McpAccessScope.LAN else McpAccessScope.LOOPBACK)
    }

    fun setMcpPublicEndpointUrl(url: String) {
        val cleaned = url.trim()
        host.prefs.mcpPublicEndpointUrl = cleaned
        host.mcpPublicEndpointUrl.value = host.prefs.mcpPublicEndpointUrl
        if (host.mcpStatus.value is McpRuntimeStatus.Running &&
            host.mcpAccessScope.value == McpAccessScope.REMOTE_PUBLIC
        ) {
            setMcpServerEnabled(true)
        }
    }

    fun setMcpRelayUrl(url: String) {
        val cleaned = url.trim()
        host.prefs.mcpRelayUrl = cleaned
        host.mcpRelayUrl.value = host.prefs.mcpRelayUrl
        if (host.mcpStatus.value is McpRuntimeStatus.Running &&
            host.mcpAccessScope.value == McpAccessScope.INTERNET_RELAY
        ) {
            setMcpServerEnabled(true)
        }
    }

    fun setMcpPort(port: Int) {
        val clamped = port.coerceIn(1024, 65535)
        host.prefs.mcpPort = clamped
        host.mcpPort.value = clamped
        if (host.mcpStatus.value is McpRuntimeStatus.Running) {
            setMcpServerEnabled(true)
        }
    }

    fun rotateMcpBearerToken() {
        val _ = host.scope.launch(Dispatchers.IO) {
            host.mcpTokensMutex.withLock {
                val next = host.prefs.rotateMcpBearerToken()
                host.mcpBearerToken.value = next
            }
            if (host.mcpStatus.value is McpRuntimeStatus.Running) {
                setMcpServerEnabled(true)
            }
        }
    }

    fun rotateMcpRelayToken() {
        val _ = host.scope.launch(Dispatchers.IO) {
            host.mcpTokensMutex.withLock {
                val next = host.prefs.rotateMcpRelayToken()
                host.mcpRelayToken.value = next
            }
            if (host.mcpStatus.value is McpRuntimeStatus.Running &&
                host.mcpAccessScope.value == McpAccessScope.INTERNET_RELAY
            ) {
                setMcpServerEnabled(true)
            }
        }
    }

    fun setMcpToolPermission(toolName: String, perm: McpToolPermission) {
        host.mcpPolicy.setPermission(toolName, perm)
        host.prefs.saveMcpToolPermissions(host.mcpPolicy.exportPermissions())
    }

    fun applyMcpPermissionProfile(profile: McpPermissionProfile) {
        host.mcpPolicy.applyPermissionProfile(profile)
        host.prefs.saveMcpToolPermissions(host.mcpPolicy.exportPermissions())
    }

    fun resolveMcpApproval(requestId: String, choice: McpApprovalChoice) {
        val _ = host.mcpPolicy.resolveApproval(requestId, choice)
    }

    fun extendMcpApproval(requestId: String) {
        val _ = host.mcpPolicy.extendApproval(requestId)
    }

    fun setMcpApprovalTimeoutMs(timeoutMs: Long) {
        host.mcpPolicy.setApprovalTimeoutMs(timeoutMs)
        host.prefs.mcpApprovalTimeoutMs = host.mcpPolicy.approvalTimeoutMs.value
    }

    fun triggerMcpKillSwitch(source: String = "HUD") {
        host.quickRoutineRunner.onKillSwitchTriggered()
        host.mcpPolicy.triggerKillSwitch(source) { host.mcpBridge.onKillSwitchTriggered() }
    }

    suspend fun executeLocalMcpTool(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
        clientName: String = QuickRoutineRunner.DEFAULT_CLIENT_NAME,
    ): McpExecutionResult = host.mcpPolicy.authorizeAndExecuteTool(
        clientName = clientName,
        toolName = toolName,
        arguments = arguments,
        bridge = host.mcpBridge,
        userInitiated = true,
    )

    fun startQuickRoutine(routine: QuickRoutine) {
        val started = host.quickRoutineRunner.start(routine, host.scope)
        if (!started) {
            host.bugReporter.recordBreadcrumb(
                "mcp",
                "Ignored Quick Routine '${routine.id}' because another routine is active",
            )
        }
    }

    fun stopQuickRoutine() {
        host.quickRoutineRunner.stop()
    }

    fun dismissQuickRoutineStatus() {
        host.quickRoutineRunner.dismissStatus()
    }

    fun resetMcpKillSwitch() {
        host.mcpPolicy.resetKillSwitch()
    }

    fun clearMcpAuditLog() {
        host.mcpPolicy.clearAuditLog()
    }
}
