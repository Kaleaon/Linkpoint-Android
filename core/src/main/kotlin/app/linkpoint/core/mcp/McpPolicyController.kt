package app.linkpoint.core.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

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
    val extensionsUsed: Int = 0,
    val maxExtensions: Int = McpPolicyController.MAX_APPROVAL_EXTENSIONS,
    val sessionEpoch: Long = 0L,
) {
    val canExtend: Boolean
        get() = extensionsUsed < maxExtensions
}

/** Immutable ring-buffer entry for the live MCP Audit Log (never stores Bearer tokens). */
data class McpAuditEntry(
    val id: String,
    val timestampMs: Long,
    val actor: McpAuditActor,
    val event: McpAuditEvent,
    val decision: McpAuditDecision,
) {
    /** English diagnostic client/actor label for breadcrumbs and headless JVM tests. */
    val clientName: String
        get() = actor.englishDiagnosticLabel.take(64)

    /** Machine-readable action identifier for diagnostics and headless JVM tests. */
    val action: String
        get() = event.actionCode

    /** English diagnostic summary for breadcrumbs and headless JVM tests. */
    val summary: String
        get() = event.englishSummary.take(160)

    /** English diagnostic note for breadcrumbs and headless JVM tests. */
    val note: String
        get() = event.englishNote.take(120)
}

/**
 * Governance, synchronous human-in-the-loop confirmation queue, and Emergency Kill Switch
 * controller for Linkpoint's MCP Server.
 */
class McpPolicyController(
    approvalTimeoutMs: Long = DEFAULT_APPROVAL_TIMEOUT_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val extensionIncrementMs: Long = APPROVAL_EXTENSION_INCREMENT_MS,
    private val maxApprovalExtensions: Int = MAX_APPROVAL_EXTENSIONS,
) {
    private class PendingApprovalEntry(
        val deferred: CompletableDeferred<McpApprovalChoice>,
        val sessionEpoch: Long,
        @Volatile var expiresAtMs: Long,
        @Volatile var extensionsUsed: Int = 0,
        @Volatile var timedOut: Boolean = false,
        @Volatile var cancelledReason: String? = null,
        @Volatile var resolvedChoice: McpApprovalChoice? = null,
    )

    private val sessionResetLock = Any()
    private val sessionEpochCounter = AtomicLong(0L)
    private val _sessionEpoch = MutableStateFlow(0L)
    val sessionEpoch: StateFlow<Long> = _sessionEpoch.asStateFlow()

    private val permissionsMap = ConcurrentHashMap<String, McpToolPermission>().apply {
        for (tool in McpCatalog.TOOLS) {
            put(tool.name, tool.defaultPermission)
        }
    }
    private val sessionApprovedTools = ConcurrentHashMap.newKeySet<String>()
    private val pendingEntries = ConcurrentHashMap<String, PendingApprovalEntry>()

    private val _approvalTimeoutMs = MutableStateFlow(approvalTimeoutMs.coerceAtLeast(1L))
    val approvalTimeoutMs: StateFlow<Long> = _approvalTimeoutMs.asStateFlow()

    private val _permissions = MutableStateFlow<Map<String, McpToolPermission>>(permissionsMap.toMap())
    val permissions: StateFlow<Map<String, McpToolPermission>> = _permissions.asStateFlow()

    private val _pendingApprovals = MutableStateFlow<List<McpPendingApproval>>(emptyList())
    val pendingApprovals: StateFlow<List<McpPendingApproval>> = _pendingApprovals.asStateFlow()

    private val _auditLog = MutableStateFlow<List<McpAuditEntry>>(emptyList())
    val auditLog: StateFlow<List<McpAuditEntry>> = _auditLog.asStateFlow()

    private val _killSwitchEngaged = MutableStateFlow(false)
    val killSwitchEngaged: StateFlow<Boolean> = _killSwitchEngaged.asStateFlow()

    /**
     * True only while the user-selected [McpPermissionProfile.FULL_CONTROL] profile is active.
     * This is the sole state that lets confirmation-floor (world-building) tools auto-allow;
     * it is set exclusively by [applyPermissionProfile] with FULL_CONTROL and cleared by any
     * other profile, any manual [setPermission] change, persisted-permission (re)loads,
     * [resetSessionState], and the Emergency Kill Switch. It is never persisted, so a restart
     * or settings import can never silently restore Full Control.
     */
    private val _fullControlActive = MutableStateFlow(false)
    val fullControlActive: StateFlow<Boolean> = _fullControlActive.asStateFlow()

    fun currentSessionEpoch(): Long = sessionEpochCounter.get()

    /**
     * Reset transient session-scoped MCP governance state on session boundaries
     * (logout, account switch, grid switch, or disconnect):
     * - Advances the monotonic session epoch so stale approvals and in-flight calls fail closed
     * - Clears session-level tool approvals ([sessionApprovedTools])
     * - Cancels all pending approval prompts immediately with a non-execution error
     * - Clears the in-memory audit log when [clearAuditLog] is true
     * - Ends Full Control ([fullControlActive] = false, confirmation-floor tools clamped back
     *   to ASK): fail closed across an account/grid switch, so blanket auto-approval granted
     *   for one session never carries into another. The user re-selects the profile to re-arm it.
     *
     * Preserves persistent user configuration: [permissions] (subject to the floor clamp above),
     * [approvalTimeoutMs], and [killSwitchEngaged].
     */
    fun resetSessionState(reason: String, clearAuditLog: Boolean = true) {
        synchronized(sessionResetLock) {
            val nextEpoch = sessionEpochCounter.incrementAndGet()
            _sessionEpoch.value = nextEpoch
            sessionApprovedTools.clear()
            clearFullControl()
        }

        val pendingIds = pendingEntries.keys.toList()
        for (id in pendingIds) {
            pendingEntries.remove(id)?.let { entry ->
                synchronized(entry) {
                    if (entry.cancelledReason == null && entry.resolvedChoice == null && !entry.timedOut) {
                        entry.cancelledReason = reason
                    }
                    val _ = entry.deferred.complete(McpApprovalChoice.DENY)
                }
            }
        }
        _pendingApprovals.value = emptyList()

        if (clearAuditLog) {
            _auditLog.value = emptyList()
        }
    }

    /**
     * Effective permission for [toolName]. While Full Control is active every catalog tool
     * reads [McpToolPermission.ALLOW], including confirmation-floor tools; unknown tools stay
     * OFF. Outside Full Control a stored ALLOW on a confirmation-floor tool is clamped to ASK,
     * so the floor can never auto-allow from persisted or stale state alone.
     */
    fun permissionFor(toolName: String): McpToolPermission {
        val def = McpCatalog.TOOLS_BY_NAME[toolName] ?: return McpToolPermission.OFF
        if (_fullControlActive.value) return McpToolPermission.ALLOW
        val stored = permissionsMap[toolName] ?: McpToolPermission.OFF
        return if (def.requireConfirmationFloor && stored == McpToolPermission.ALLOW) {
            McpToolPermission.ASK
        } else {
            stored
        }
    }

    /** Returns `true` iff [toolName] currently has an active session-level approval (read-only). */
    fun isToolSessionApproved(toolName: String): Boolean {
        val def = McpCatalog.TOOLS_BY_NAME[toolName] ?: return false
        return !def.requireConfirmationFloor && toolName in sessionApprovedTools
    }

    /**
     * End Full Control and clamp any confirmation-floor tool stored as ALLOW back to ASK,
     * publishing the clamped [permissions] snapshot. No-op when Full Control is not active.
     */
    private fun clearFullControl() {
        if (!_fullControlActive.value) return
        _fullControlActive.value = false
        for (tool in McpCatalog.TOOLS) {
            if (tool.requireConfirmationFloor && permissionsMap[tool.name] == McpToolPermission.ALLOW) {
                permissionsMap[tool.name] = McpToolPermission.ASK
            }
        }
        _permissions.value = permissionsMap.toMap()
    }

    /**
     * Update a tool's permission level. Any manual change ends Full Control first (the user is
     * taking back per-tool governance), and tools with
     * [McpToolDefinition.requireConfirmationFloor] can never be elevated above
     * [McpToolPermission.ASK] by a manual change.
     */
    fun setPermission(toolName: String, requested: McpToolPermission) {
        clearFullControl()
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

    /**
     * Apply a curated one-tap governance preset. Every profile honors confirmation floors
     * except [McpPermissionProfile.FULL_CONTROL], which the user explicitly selects to allow
     * every tool (including world-building) without per-action confirmation; it is also the
     * only path that sets [fullControlActive]. Applying any other profile ends Full Control.
     * Token authentication, the Emergency Kill Switch, and audit logging still apply under
     * Full Control, and the application itself is audited below.
     */
    fun applyPermissionProfile(profile: McpPermissionProfile) {
        sessionApprovedTools.clear()
        if (profile != McpPermissionProfile.FULL_CONTROL) {
            // End Full Control before rewriting the map so no instant pairs the new
            // permissions with the old blanket auto-approval.
            _fullControlActive.value = false
        }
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

                McpPermissionProfile.FULL_CONTROL -> McpToolPermission.ALLOW
            }
            permissionsMap[tool.name] = next
        }
        _fullControlActive.value = profile == McpPermissionProfile.FULL_CONTROL
        _permissions.value = permissionsMap.toMap()
        recordAudit(
            actor = McpAuditActor.User,
            event = McpAuditEvent.PermissionProfileApplied(profile),
            decision = McpAuditDecision.ALLOWED,
        )
    }

    /**
     * Load persisted permission overrides safely (enforcing confirmation floors). Persisted
     * state can never restore Full Control: loading ends it, and a persisted ALLOW on a
     * confirmation-floor tool (e.g. exported while Full Control was active) clamps to ASK.
     */
    fun applyPersistedPermissions(saved: Map<String, String>) {
        clearFullControl()
        for ((name, value) in saved) {
            val parsed = runCatching { McpToolPermission.valueOf(value) }.getOrNull() ?: continue
            setPermission(name, parsed)
        }
    }

    /**
     * Reset permissions to catalog defaults and apply [saved] overrides (used after settings
     * import/reset). Always ends Full Control, even when [saved] is empty.
     */
    fun reloadPersistedPermissions(saved: Map<String, String>) {
        clearFullControl()
        sessionApprovedTools.clear()
        for (tool in McpCatalog.TOOLS) {
            permissionsMap[tool.name] = tool.defaultPermission
        }
        applyPersistedPermissions(saved)
        _permissions.value = permissionsMap.toMap()
    }

    fun exportPermissions(): Map<String, String> = permissionsMap.mapValues { it.value.name }

    fun setApprovalTimeoutMs(timeoutMs: Long) {
        _approvalTimeoutMs.value = timeoutMs.coerceIn(MIN_APPROVAL_TIMEOUT_MS, MAX_APPROVAL_TIMEOUT_MS)
    }

    /**
     * Extend a live approval card's deadline by [extensionIncrementMs] (45 seconds by default),
     * up to [maxApprovalExtensions] (at least 10) extensions per request (WCAG 2.2 SC 2.2.1 SCR1).
     */
    fun extendApproval(requestId: String, expectedSessionEpoch: Long? = null): Boolean {
        val currentEpoch = sessionEpochCounter.get()
        if (expectedSessionEpoch != null && expectedSessionEpoch != currentEpoch) return false
        val entry = pendingEntries[requestId] ?: return false
        val updated = synchronized(entry) {
            val activeEpoch = sessionEpochCounter.get()
            if (entry.sessionEpoch != activeEpoch) return false
            if (expectedSessionEpoch != null && entry.sessionEpoch != expectedSessionEpoch) return false
            if (entry.timedOut || entry.cancelledReason != null || entry.deferred.isCompleted) return false
            if (entry.extensionsUsed >= maxApprovalExtensions) return false
            if (entry.expiresAtMs <= clock()) return false
            entry.extensionsUsed += 1
            entry.expiresAtMs += extensionIncrementMs
            entry.expiresAtMs to entry.extensionsUsed
        }
        _pendingApprovals.update { list ->
            list.map { item ->
                if (item.id == requestId) {
                    item.copy(
                        expiresAtMs = updated.first,
                        extensionsUsed = updated.second,
                    )
                } else {
                    item
                }
            }
        }
        return true
    }

    /** Resolve a live approval card from the 3D HUD or Agent Control Center. */
    fun resolveApproval(
        requestId: String,
        choice: McpApprovalChoice,
        expectedSessionEpoch: Long? = null,
    ): Boolean {
        val currentEpoch = sessionEpochCounter.get()
        if (expectedSessionEpoch != null && expectedSessionEpoch != currentEpoch) return false
        val entry = pendingEntries[requestId] ?: return false
        val completed = synchronized(entry) {
            val activeEpoch = sessionEpochCounter.get()
            if (entry.sessionEpoch != activeEpoch) {
                false
            } else if (expectedSessionEpoch != null && entry.sessionEpoch != expectedSessionEpoch) {
                false
            } else if (entry.timedOut || entry.cancelledReason != null) {
                false
            } else {
                val ok = entry.deferred.complete(choice)
                if (ok) entry.resolvedChoice = choice
                ok
            }
        }
        if (completed || entry.sessionEpoch != sessionEpochCounter.get()) {
            val _ = pendingEntries.remove(requestId, entry)
            _pendingApprovals.update { list -> list.filterNot { it.id == requestId } }
        }
        return completed
    }

    /**
     * Emergency Kill Switch:
     * - Engages global kill latch blocking all subsequent tool & resource actions
     * - Cancels every pending approval prompt immediately
     * - Clears session-level approvals and disarms mutating tools back to ASK/OFF
     * - Ends Full Control, so re-arming the Kill Switch never silently restores blanket
     *   auto-approval; the user must re-select the Full Control profile
     * - Invokes [onStopAvatar] to halt active autopilot and avatar movement
     */
    fun triggerKillSwitch(
        source: McpKillSwitchSource = McpKillSwitchSource.USER,
        onStopAvatar: (() -> Unit)? = null,
    ) {
        _killSwitchEngaged.value = true
        _fullControlActive.value = false
        sessionApprovedTools.clear()

        // Cancel all pending confirmations immediately
        val pendingIds = pendingEntries.keys.toList()
        for (id in pendingIds) {
            pendingEntries.remove(id)?.let { entry ->
                synchronized(entry) {
                    if (entry.deferred.complete(McpApprovalChoice.DENY)) {
                        entry.resolvedChoice = McpApprovalChoice.DENY
                    }
                }
            }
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
            actor = McpAuditActor.KillSwitch(source),
            event = McpAuditEvent.KillSwitchEngaged(source),
            decision = McpAuditDecision.KILLED,
        )
    }

    /** Re-arm MCP tools after the user intentionally clears the Kill Switch. */
    fun resetKillSwitch() {
        if (_killSwitchEngaged.value) {
            _killSwitchEngaged.value = false
            recordAudit(
                actor = McpAuditActor.User,
                event = McpAuditEvent.KillSwitchReset,
                decision = McpAuditDecision.ALLOWED,
            )
        }
    }

    fun clearAuditLog() {
        _auditLog.value = emptyList()
    }

    /** Record an explicit governance or local-routine lifecycle event in the live audit trail. */
    fun recordAuditEvent(
        actor: McpAuditActor,
        event: McpAuditEvent,
        decision: McpAuditDecision,
    ) {
        recordAudit(
            actor = actor,
            event = event,
            decision = decision,
        )
    }

    private sealed interface AuthorizationOutcome {
        data class Permitted(val decision: McpAuditDecision) : AuthorizationOutcome

        data class Rejected(val result: McpExecutionResult) : AuthorizationOutcome
    }

    /** Authorize and execute an MCP `tools/call` invocation with synchronous confirmation if required. */
    suspend fun authorizeAndExecuteTool(
        clientName: String,
        toolName: String,
        arguments: JsonObject,
        bridge: McpSessionBridge,
        userInitiated: Boolean = false,
    ): McpExecutionResult {
        val requestEpoch = sessionEpochCounter.get()
        val actor = McpAuditActor.fromClientName(clientName)
        val argumentsSummary = summarizeArguments(arguments)
        val pendingSummary = argumentsSummary.ifEmpty { McpAuditEvent.NO_ARGUMENTS_ENGLISH }
        val def = McpCatalog.TOOLS_BY_NAME[toolName]
            ?: return McpExecutionResult(isError = true, text = "Unknown tool: $toolName").also {
                recordAudit(
                    actor = actor,
                    event = McpAuditEvent.UnknownTool(toolName = toolName, argumentsSummary = argumentsSummary),
                    decision = McpAuditDecision.ERROR,
                )
            }

        val outcome = authorizeToolAccess(
            clientName = clientName,
            actor = actor,
            def = def,
            pendingSummary = pendingSummary,
            pendingTitle = def.title,
            offDenialText = "Permission denied: tool '$toolName' is disabled (OFF) by the user.",
            requestEpoch = requestEpoch,
            userInitiated = userInitiated,
            rejectionEvent = { note ->
                McpAuditEvent.ToolCall(
                    toolName = toolName,
                    argumentsSummary = argumentsSummary,
                    rejectionReason = note,
                )
            },
        )
        val decisionForAudit = when (outcome) {
            is AuthorizationOutcome.Rejected -> return outcome.result
            is AuthorizationOutcome.Permitted -> outcome.decision
        }

        val result = try {
            bridge.executeTool(toolName, arguments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            McpExecutionResult(isError = true, text = "Tool execution failed: ${e.message ?: e.javaClass.simpleName}")
        }
        if (sessionEpochCounter.get() == requestEpoch) {
            recordAudit(
                actor = actor,
                event = McpAuditEvent.ToolCall(
                    toolName = toolName,
                    argumentsSummary = argumentsSummary,
                    resultPreview = result.text.take(120),
                ),
                decision = if (result.isError) McpAuditDecision.ERROR else decisionForAudit,
            )
        }
        return result
    }

    /** Authorize and execute an MCP `resources/read` request with full governing-tool policy parity. */
    suspend fun authorizeAndReadResource(
        clientName: String,
        uri: String,
        bridge: McpSessionBridge,
    ): McpExecutionResult {
        val requestEpoch = sessionEpochCounter.get()
        val actor = McpAuditActor.fromClientName(clientName)
        val resource = McpCatalog.RESOURCES_BY_URI[uri]
            ?: return McpExecutionResult(isError = true, text = "Unknown resource URI: $uri").also {
                recordAudit(
                    actor = actor,
                    event = McpAuditEvent.ResourceRead(
                        uri = uri,
                        rejectionReason = McpToolAuditNote.UNKNOWN_RESOURCE_URI,
                    ),
                    decision = McpAuditDecision.ERROR,
                )
            }
        val governingTool = McpCatalog.TOOLS_BY_NAME[resource.governingToolName]
            ?: return McpExecutionResult(
                isError = true,
                text = "Permission denied: unknown governing tool '${resource.governingToolName}' for resource '$uri'.",
            ).also {
                recordAudit(
                    actor = actor,
                    event = McpAuditEvent.ResourceRead(
                        uri = uri,
                        rejectionReason = McpToolAuditNote.UNKNOWN_GOVERNING_TOOL,
                    ),
                    decision = McpAuditDecision.DENIED_BY_POLICY,
                )
            }

        val outcome = authorizeToolAccess(
            clientName = clientName,
            actor = actor,
            def = governingTool,
            pendingSummary = uri,
            pendingTitle = resource.name,
            offDenialText = "Permission denied: resource '$uri' requires tool '${governingTool.name}', which is disabled (OFF) by the user.",
            requestEpoch = requestEpoch,
            userInitiated = false,
            rejectionEvent = { note ->
                McpAuditEvent.ResourceRead(uri = uri, rejectionReason = note)
            },
        )
        val decisionForAudit = when (outcome) {
            is AuthorizationOutcome.Rejected -> return outcome.result
            is AuthorizationOutcome.Permitted -> outcome.decision
        }

        val result = try {
            bridge.readResource(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            McpExecutionResult(isError = true, text = "Resource read failed: ${e.message ?: e.javaClass.simpleName}")
        }
        if (sessionEpochCounter.get() == requestEpoch) {
            recordAudit(
                actor = actor,
                event = McpAuditEvent.ResourceRead(
                    uri = uri,
                    resultPreview = result.text.take(120),
                ),
                decision = if (result.isError) McpAuditDecision.ERROR else decisionForAudit,
            )
        }
        return result
    }

    private suspend fun authorizeToolAccess(
        clientName: String,
        actor: McpAuditActor,
        def: McpToolDefinition,
        pendingSummary: String,
        pendingTitle: String,
        offDenialText: String,
        requestEpoch: Long,
        userInitiated: Boolean,
        rejectionEvent: (McpToolAuditNote) -> McpAuditEvent,
    ): AuthorizationOutcome {
        val toolName = def.name

        if (_killSwitchEngaged.value) {
            recordAudit(actor, rejectionEvent(McpToolAuditNote.KILL_SWITCH_ACTIVE), McpAuditDecision.KILLED)
            return AuthorizationOutcome.Rejected(
                McpExecutionResult(
                    isError = true,
                    text = "Blocked: Linkpoint Emergency Kill Switch is engaged. Ask the user to re-arm MCP in the Agent Control Center.",
                ),
            )
        }

        val perm = permissionFor(toolName)
        if (perm == McpToolPermission.OFF) {
            recordAudit(actor, rejectionEvent(McpToolAuditNote.TOOL_SET_TO_OFF), McpAuditDecision.DENIED_BY_POLICY)
            return AuthorizationOutcome.Rejected(
                McpExecutionResult(
                    isError = true,
                    text = offDenialText,
                ),
            )
        }

        // Confirmation-floor tools auto-allow ONLY while Full Control is active (the Kill
        // Switch check above runs first and blocks even then). Session approvals and
        // user-initiated routines never bypass the floor.
        val effectiveAutoAllow = (
            perm == McpToolPermission.ALLOW &&
                (!def.requireConfirmationFloor || _fullControlActive.value)
            ) ||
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
            val initialTimeoutMs = _approvalTimeoutMs.value
            val initialExpiresAtMs = now + initialTimeoutMs
            val pending = McpPendingApproval(
                id = reqId,
                clientName = clientName,
                toolName = toolName,
                toolTitle = pendingTitle,
                category = def.category,
                argumentsSummary = pendingSummary,
                createdAtMs = now,
                expiresAtMs = initialExpiresAtMs,
                canApproveForSession = !def.requireConfirmationFloor,
                extensionsUsed = 0,
                maxExtensions = maxApprovalExtensions,
                sessionEpoch = requestEpoch,
            )
            val deferred = CompletableDeferred<McpApprovalChoice>()
            val entry = PendingApprovalEntry(
                deferred = deferred,
                sessionEpoch = requestEpoch,
                expiresAtMs = initialExpiresAtMs,
            )
            pendingEntries[reqId] = entry
            _pendingApprovals.update { it + pending }

            if (sessionEpochCounter.get() != requestEpoch) {
                val _ = pendingEntries.remove(reqId, entry)
                _pendingApprovals.update { list -> list.filterNot { it.id == reqId } }
                return AuthorizationOutcome.Rejected(
                    McpExecutionResult(
                        isError = true,
                        text = "Cancelled: session changed; action was not executed.",
                    ),
                )
            }

            var choice: McpApprovalChoice? = null
            while (true) {
                val (deadlineSnapshot, remainingMs) = synchronized(entry) {
                    if (entry.cancelledReason != null || sessionEpochCounter.get() != requestEpoch) {
                        return@synchronized entry.expiresAtMs to -1L
                    }
                    val existing = entry.resolvedChoice
                    if (existing != null) {
                        choice = existing
                        return@synchronized entry.expiresAtMs to -1L
                    }
                    val rem = entry.expiresAtMs - clock()
                    if (rem <= 0L) {
                        entry.timedOut = true
                        pendingEntries.remove(reqId)
                    }
                    entry.expiresAtMs to rem
                }
                if (choice != null || remainingMs <= 0L) {
                    break
                }
                val awaited = withTimeoutOrNull(remainingMs) { deferred.await() }
                if (awaited != null) {
                    choice = awaited
                    break
                }
                val extendedDuringWait = synchronized(entry) {
                    if (entry.cancelledReason != null || sessionEpochCounter.get() != requestEpoch) {
                        false
                    } else {
                        val existing = entry.resolvedChoice
                        if (existing != null) {
                            choice = existing
                            false
                        } else if (entry.expiresAtMs > deadlineSnapshot) {
                            true
                        } else {
                            entry.timedOut = true
                            pendingEntries.remove(reqId)
                            false
                        }
                    }
                }
                if (choice != null || !extendedDuringWait) {
                    break
                }
            }
            val _ = pendingEntries.remove(reqId, entry)
            _pendingApprovals.update { list -> list.filterNot { it.id == reqId } }

            val cancelReason = entry.cancelledReason
            if (cancelReason != null || sessionEpochCounter.get() != requestEpoch) {
                val reasonDetail = cancelReason?.takeIf { it.isNotBlank() } ?: "session reset"
                return AuthorizationOutcome.Rejected(
                    McpExecutionResult(
                        isError = true,
                        text = "Cancelled: session changed ($reasonDetail); action was not executed.",
                    ),
                )
            }

            if (_killSwitchEngaged.value) {
                recordAudit(actor, rejectionEvent(McpToolAuditNote.CANCELLED_BY_KILL_SWITCH), McpAuditDecision.KILLED)
                return AuthorizationOutcome.Rejected(
                    McpExecutionResult(isError = true, text = "Cancelled: Emergency Kill Switch was triggered."),
                )
            }

            when (choice) {
                null -> {
                    val elapsedSec = ((clock() - now).coerceAtLeast(initialTimeoutMs) / 1000L)
                    recordAudit(actor, rejectionEvent(McpToolAuditNote.NO_USER_RESPONSE), McpAuditDecision.TIMED_OUT)
                    return AuthorizationOutcome.Rejected(
                        McpExecutionResult(
                            isError = true,
                            text = "Approval timed out after ${elapsedSec}s; action safely denied.",
                        ),
                    )
                }

                McpApprovalChoice.DENY -> {
                    recordAudit(actor, rejectionEvent(McpToolAuditNote.USER_DENIED), McpAuditDecision.DENIED_BY_USER)
                    return AuthorizationOutcome.Rejected(
                        McpExecutionResult(isError = true, text = "Action denied by user."),
                    )
                }

                McpApprovalChoice.APPROVE_FOR_SESSION -> {
                    if (!def.requireConfirmationFloor) {
                        synchronized(sessionResetLock) {
                            if (sessionEpochCounter.get() != requestEpoch) {
                                return AuthorizationOutcome.Rejected(
                                    McpExecutionResult(
                                        isError = true,
                                        text = "Cancelled: session changed; action was not executed.",
                                    ),
                                )
                            }
                            sessionApprovedTools += toolName
                        }
                    }
                    decisionForAudit = McpAuditDecision.APPROVED_SESSION
                }

                McpApprovalChoice.APPROVE_ONCE -> {
                    decisionForAudit = McpAuditDecision.APPROVED_ONCE
                }
            }
        }

        if (sessionEpochCounter.get() != requestEpoch) {
            return AuthorizationOutcome.Rejected(
                McpExecutionResult(
                    isError = true,
                    text = "Cancelled: session changed; action was not executed.",
                ),
            )
        }

        // Fail closed if governance changed between authorization and execution: a Kill
        // Switch engagement blocks everything, and a confirmation-floor tool that was
        // auto-allowed solely by Full Control must not run if Full Control just ended
        // (an explicitly approved floor tool still runs on its approval).
        if (_killSwitchEngaged.value) {
            recordAudit(actor, rejectionEvent(McpToolAuditNote.KILL_SWITCH_ACTIVE), McpAuditDecision.KILLED)
            return AuthorizationOutcome.Rejected(
                McpExecutionResult(
                    isError = true,
                    text = "Blocked: Linkpoint Emergency Kill Switch is engaged. Ask the user to re-arm MCP in the Agent Control Center.",
                ),
            )
        }
        if (def.requireConfirmationFloor &&
            decisionForAudit == McpAuditDecision.ALLOWED &&
            !_fullControlActive.value
        ) {
            recordAudit(actor, rejectionEvent(McpToolAuditNote.FULL_CONTROL_ENDED), McpAuditDecision.DENIED_BY_POLICY)
            return AuthorizationOutcome.Rejected(
                McpExecutionResult(
                    isError = true,
                    text = "Cancelled: Full Control ended before execution; action was not executed.",
                ),
            )
        }

        return AuthorizationOutcome.Permitted(decisionForAudit)
    }

    private fun summarizeArguments(args: JsonObject): String {
        if (args.isEmpty()) return ""
        return args.entries.joinToString(", ") { (k, v) ->
            // Redact password/token fields from audit logs ([REDACTED] is the house form, cf. BugReportModels sanitizer)
            val rawValue = v.toString()
            val valueStr = if (
                k.contains("password", ignoreCase = true) ||
                k.contains("token", ignoreCase = true) ||
                rawValue.contains("Bearer ", ignoreCase = true)
            ) {
                "[REDACTED]"
            } else {
                rawValue.take(48)
            }
            "$k=$valueStr"
        }.take(160)
    }

    private fun recordAudit(
        actor: McpAuditActor,
        event: McpAuditEvent,
        decision: McpAuditDecision,
    ) {
        val entry = McpAuditEntry(
            id = UUID.randomUUID().toString().take(10),
            timestampMs = clock(),
            actor = actor,
            event = event,
            decision = decision,
        )
        _auditLog.value = (listOf(entry) + _auditLog.value).take(MAX_AUDIT_ENTRIES)
    }

    companion object {
        const val DEFAULT_APPROVAL_TIMEOUT_MS = 45_000L
        const val MIN_APPROVAL_TIMEOUT_MS = 45_000L
        const val MAX_APPROVAL_TIMEOUT_MS = 450_000L
        const val APPROVAL_EXTENSION_INCREMENT_MS = 45_000L
        const val MAX_APPROVAL_EXTENSIONS = 10
        val APPROVAL_TIMEOUT_PRESETS_MS: List<Long> = listOf(45_000L, 90_000L, 180_000L, 450_000L)
        const val MAX_AUDIT_ENTRIES = 100
    }
}
