package app.linkpoint.core.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** User's decision on a pending live Agent Action Approval Card. */
enum class McpApprovalChoice {
    APPROVE_ONCE,
    APPROVE_FOR_SESSION,
    DENY,
}

/** Final audited disposition recorded in the live MCP Audit Trail. */
enum class McpAuditDecision(val label: String) {
    ALLOWED("Allowed"),
    APPROVED_ONCE("Approved Once"),
    APPROVED_SESSION("Approved (Session)"),
    DENIED_BY_POLICY("Blocked (Off)"),
    DENIED_BY_USER("Denied"),
    TIMED_OUT("Timed Out"),
    KILLED("Kill Switch"),
    ERROR("Error"),
}

/** Live pending confirmation displayed in the 3D HUD & Agent Control Center. */
data class McpPendingApproval(
    val id: String,
    val clientName: String,
    val toolName: String,
    val toolTitle: String,
    val category: McpToolCategory,
    val argumentsSummary: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val canApproveForSession: Boolean,
)

/** Immutable ring-buffer entry for the live MCP Audit Log (never stores Bearer tokens). */
data class McpAuditEntry(
    val id: String,
    val timestampMs: Long,
    val clientName: String,
    val action: String,
    val summary: String,
    val decision: McpAuditDecision,
    val note: String = "",
)

/**
 * Governance, synchronous human-in-the-loop confirmation queue, and Emergency Kill Switch
 * controller for Linkpoint's MCP Server.
 */
class McpPolicyController(
    private val approvalTimeoutMs: Long = DEFAULT_APPROVAL_TIMEOUT_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val permissionsMap = ConcurrentHashMap<String, McpToolPermission>().apply {
        for (tool in McpCatalog.TOOLS) {
            put(tool.name, tool.defaultPermission)
        }
    }
    private val sessionApprovedTools = ConcurrentHashMap.newKeySet<String>()
    private val pendingDeferreds = ConcurrentHashMap<String, CompletableDeferred<McpApprovalChoice>>()

    private val _permissions = MutableStateFlow<Map<String, McpToolPermission>>(permissionsMap.toMap())
    val permissions: StateFlow<Map<String, McpToolPermission>> = _permissions.asStateFlow()

    private val _pendingApprovals = MutableStateFlow<List<McpPendingApproval>>(emptyList())
    val pendingApprovals: StateFlow<List<McpPendingApproval>> = _pendingApprovals.asStateFlow()

    private val _auditLog = MutableStateFlow<List<McpAuditEntry>>(emptyList())
    val auditLog: StateFlow<List<McpAuditEntry>> = _auditLog.asStateFlow()

    private val _killSwitchEngaged = MutableStateFlow(false)
    val killSwitchEngaged: StateFlow<Boolean> = _killSwitchEngaged.asStateFlow()

    fun permissionFor(toolName: String): McpToolPermission = permissionsMap[toolName] ?: McpToolPermission.OFF

    /**
     * Update a tool's permission level. Tools with [McpToolDefinition.requireConfirmationFloor]
     * can never be elevated above [McpToolPermission.ASK].
     */
    fun setPermission(toolName: String, requested: McpToolPermission) {
        val def = McpCatalog.TOOLS_BY_NAME[toolName] ?: return
        val effective = if (def.requireConfirmationFloor && requested == McpToolPermission.ALLOW) {
            McpToolPermission.ASK
        } else {
            requested
        }
        permissionsMap[toolName] = effective
        if (effective != McpToolPermission.ALLOW) {
            sessionApprovedTools.remove(toolName)
        }
        _permissions.value = permissionsMap.toMap()
    }

    /** Apply a curated one-tap governance preset (honoring all confirmation floors). */
    fun applyPermissionProfile(profile: McpPermissionProfile) {
        sessionApprovedTools.clear()
        for (tool in McpCatalog.TOOLS) {
            val next = when (profile) {
                McpPermissionProfile.SAFE_DEFAULT -> tool.defaultPermission

                McpPermissionProfile.INTERACTIVE_ASK -> when {
                    tool.category == McpToolCategory.READ_ONLY || tool.name == "stop_movement" -> McpToolPermission.ALLOW
                    tool.requireConfirmationFloor -> McpToolPermission.OFF
                    else -> McpToolPermission.ASK
                }

                McpPermissionProfile.FULL_APP_TEST -> when {
                    tool.requireConfirmationFloor -> McpToolPermission.ASK
                    else -> McpToolPermission.ALLOW
                }
            }
            permissionsMap[tool.name] = next
        }
        _permissions.value = permissionsMap.toMap()
        recordAudit(
            clientName = "User",
            action = "PROFILE_${profile.name}",
            summary = "Applied permission profile: ${profile.label}",
            decision = McpAuditDecision.ALLOWED,
        )
    }

    /** Load persisted permission overrides safely (enforcing confirmation floors). */
    fun applyPersistedPermissions(saved: Map<String, String>) {
        for ((name, value) in saved) {
            val parsed = runCatching { McpToolPermission.valueOf(value) }.getOrNull() ?: continue
            setPermission(name, parsed)
        }
    }

    /** Reset permissions to catalog defaults and apply [saved] overrides (used after settings import/reset). */
    fun reloadPersistedPermissions(saved: Map<String, String>) {
        sessionApprovedTools.clear()
        for (tool in McpCatalog.TOOLS) {
            permissionsMap[tool.name] = tool.defaultPermission
        }
        applyPersistedPermissions(saved)
        _permissions.value = permissionsMap.toMap()
    }

    fun exportPermissions(): Map<String, String> = permissionsMap.mapValues { it.value.name }

    /** Resolve a live approval card from the 3D HUD or Agent Control Center. */
    fun resolveApproval(requestId: String, choice: McpApprovalChoice): Boolean {
        val deferred = pendingDeferreds.remove(requestId) ?: return false
        _pendingApprovals.value = _pendingApprovals.value.filterNot { it.id == requestId }
        return deferred.complete(choice)
    }

    /**
     * Emergency Kill Switch:
     * - Engages global kill latch blocking all subsequent tool & resource actions
     * - Cancels every pending approval prompt immediately
     * - Clears session-level approvals and disarms mutating tools back to ASK/OFF
     * - Invokes [onStopAvatar] to halt active autopilot and avatar movement
     */
    fun triggerKillSwitch(source: String = "User", onStopAvatar: (() -> Unit)? = null) {
        _killSwitchEngaged.value = true
        sessionApprovedTools.clear()

        // Cancel all pending confirmations immediately
        val pendingIds = pendingDeferreds.keys.toList()
        for (id in pendingIds) {
            pendingDeferreds.remove(id)?.complete(McpApprovalChoice.DENY)
        }
        _pendingApprovals.value = emptyList()

        // Disarm mutating tools back to ASK (or OFF for WORLD_BUILD)
        for (tool in McpCatalog.TOOLS) {
            if (tool.category != McpToolCategory.READ_ONLY && tool.name != "stop_movement") {
                permissionsMap[tool.name] = if (tool.requireConfirmationFloor) {
                    McpToolPermission.OFF
                } else {
                    McpToolPermission.ASK
                }
            }
        }
        _permissions.value = permissionsMap.toMap()

        onStopAvatar?.invoke()
        recordAudit(
            clientName = source,
            action = "EMERGENCY_KILL_SWITCH",
            summary = "Halted agent actions & avatar movement",
            decision = McpAuditDecision.KILLED,
        )
    }

    /** Re-arm MCP tools after the user intentionally clears the Kill Switch. */
    fun resetKillSwitch() {
        if (_killSwitchEngaged.value) {
            _killSwitchEngaged.value = false
            recordAudit(
                clientName = "User",
                action = "REARM_MCP",
                summary = "Emergency Kill Switch reset",
                decision = McpAuditDecision.ALLOWED,
            )
        }
    }

    fun clearAuditLog() {
        _auditLog.value = emptyList()
    }

    /** Record an explicit governance or local-routine lifecycle event in the live audit trail. */
    fun recordAuditEvent(
        clientName: String,
        action: String,
        summary: String,
        decision: McpAuditDecision,
        note: String = "",
    ) {
        recordAudit(
            clientName = clientName,
            action = action,
            summary = summary,
            decision = decision,
            note = note,
        )
    }

    /** Authorize and execute an MCP `tools/call` invocation with synchronous confirmation if required. */
    suspend fun authorizeAndExecuteTool(
        clientName: String,
        toolName: String,
        arguments: JsonObject,
        bridge: McpSessionBridge,
        userInitiated: Boolean = false,
    ): McpExecutionResult {
        val summary = summarizeArguments(arguments)
        val def = McpCatalog.TOOLS_BY_NAME[toolName]
            ?: return McpExecutionResult(isError = true, text = "Unknown tool: $toolName").also {
                recordAudit(clientName, toolName, summary, McpAuditDecision.ERROR, "Unknown tool")
            }

        if (_killSwitchEngaged.value) {
            recordAudit(clientName, toolName, summary, McpAuditDecision.KILLED, "Kill Switch active")
            return McpExecutionResult(
                isError = true,
                text = "Blocked: Linkpoint Emergency Kill Switch is engaged. Ask the user to re-arm MCP in the Agent Control Center.",
            )
        }

        val perm = permissionFor(toolName)
        if (perm == McpToolPermission.OFF) {
            recordAudit(clientName, toolName, summary, McpAuditDecision.DENIED_BY_POLICY, "Tool set to OFF")
            return McpExecutionResult(
                isError = true,
                text = "Permission denied: tool '$toolName' is disabled (OFF) by the user.",
            )
        }

        val effectiveAutoAllow = (perm == McpToolPermission.ALLOW && !def.requireConfirmationFloor) ||
            (!def.requireConfirmationFloor && toolName in sessionApprovedTools)

        val decisionForAudit: McpAuditDecision
        if (effectiveAutoAllow) {
            decisionForAudit = McpAuditDecision.ALLOWED
        } else if (userInitiated && !def.requireConfirmationFloor) {
            // The user directly tapped a curated on-device Quick Routine for a safe, non-floor tool.
            decisionForAudit = McpAuditDecision.APPROVED_ONCE
        } else {
            val reqId = UUID.randomUUID().toString().take(12)
            val now = clock()
            val pending = McpPendingApproval(
                id = reqId,
                clientName = clientName,
                toolName = toolName,
                toolTitle = def.title,
                category = def.category,
                argumentsSummary = summary,
                createdAtMs = now,
                expiresAtMs = now + approvalTimeoutMs,
                canApproveForSession = !def.requireConfirmationFloor,
            )
            val deferred = CompletableDeferred<McpApprovalChoice>()
            pendingDeferreds[reqId] = deferred
            _pendingApprovals.value = _pendingApprovals.value + pending

            val choice = withTimeoutOrNull(approvalTimeoutMs) { deferred.await() }
            pendingDeferreds.remove(reqId)
            _pendingApprovals.value = _pendingApprovals.value.filterNot { it.id == reqId }

            if (_killSwitchEngaged.value) {
                recordAudit(clientName, toolName, summary, McpAuditDecision.KILLED, "Cancelled by Kill Switch")
                return McpExecutionResult(isError = true, text = "Cancelled: Emergency Kill Switch was triggered.")
            }

            when (choice) {
                null -> {
                    recordAudit(clientName, toolName, summary, McpAuditDecision.TIMED_OUT, "No user response")
                    return McpExecutionResult(
                        isError = true,
                        text = "Approval timed out after ${approvalTimeoutMs / 1000}s; action safely denied.",
                    )
                }

                McpApprovalChoice.DENY -> {
                    recordAudit(clientName, toolName, summary, McpAuditDecision.DENIED_BY_USER, "User denied")
                    return McpExecutionResult(isError = true, text = "Action denied by user.")
                }

                McpApprovalChoice.APPROVE_FOR_SESSION -> {
                    if (!def.requireConfirmationFloor) {
                        sessionApprovedTools += toolName
                    }
                    decisionForAudit = McpAuditDecision.APPROVED_SESSION
                }

                McpApprovalChoice.APPROVE_ONCE -> {
                    decisionForAudit = McpAuditDecision.APPROVED_ONCE
                }
            }
        }

        val result = try {
            bridge.executeTool(toolName, arguments)
        } catch (e: Exception) {
            McpExecutionResult(isError = true, text = "Tool execution failed: ${e.message ?: e.javaClass.simpleName}")
        }
        recordAudit(
            clientName = clientName,
            action = toolName,
            summary = summary,
            decision = if (result.isError) McpAuditDecision.ERROR else decisionForAudit,
            note = result.text.take(120),
        )
        return result
    }

    /** Authorize and execute an MCP `resources/read` request. */
    suspend fun authorizeAndReadResource(
        clientName: String,
        uri: String,
        bridge: McpSessionBridge,
    ): McpExecutionResult {
        if (_killSwitchEngaged.value) {
            recordAudit(clientName, "read:$uri", uri, McpAuditDecision.KILLED, "Kill Switch active")
            return McpExecutionResult(isError = true, text = "Blocked: Emergency Kill Switch is engaged.")
        }
        val result = try {
            bridge.readResource(uri)
        } catch (e: Exception) {
            McpExecutionResult(isError = true, text = "Resource read failed: ${e.message ?: e.javaClass.simpleName}")
        }
        recordAudit(
            clientName = clientName,
            action = "read:$uri",
            summary = uri,
            decision = if (result.isError) McpAuditDecision.ERROR else McpAuditDecision.ALLOWED,
        )
        return result
    }

    private fun summarizeArguments(args: JsonObject): String {
        if (args.isEmpty()) return "(no arguments)"
        return args.entries.joinToString(", ") { (k, v) ->
            // Redact password/token fields from audit logs ([REDACTED] is the house form, cf. BugReportModels sanitizer)
            val valueStr = if (k.contains("password", ignoreCase = true) || k.contains("token", ignoreCase = true)) {
                "[REDACTED]"
            } else {
                v.toString().take(48)
            }
            "$k=$valueStr"
        }.take(160)
    }

    private fun recordAudit(
        clientName: String,
        action: String,
        summary: String,
        decision: McpAuditDecision,
        note: String = "",
    ) {
        val entry = McpAuditEntry(
            id = UUID.randomUUID().toString().take(10),
            timestampMs = clock(),
            clientName = clientName.take(64),
            action = action,
            summary = summary.take(160),
            decision = decision,
            note = note.take(120),
        )
        _auditLog.value = (listOf(entry) + _auditLog.value).take(MAX_AUDIT_ENTRIES)
    }

    companion object {
        const val DEFAULT_APPROVAL_TIMEOUT_MS = 45_000L
        const val MAX_AUDIT_ENTRIES = 100
    }
}
