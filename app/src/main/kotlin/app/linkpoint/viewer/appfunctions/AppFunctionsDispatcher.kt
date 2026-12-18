package app.linkpoint.viewer.appfunctions

import android.content.Context
import app.linkpoint.core.mcp.McpAppFunctionsSchema
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.McpRuntime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Platform-agnostic error categories mapped to `AppFunctionException` error codes on API 36+. */
internal enum class AppFunctionErrorKind {
    DISABLED,
    DENIED,
    FUNCTION_NOT_FOUND,
    INVALID_ARGUMENT,
    APP_ERROR,
}

/** Result of dispatching a single AppFunction request through Linkpoint's MCP governance layer. */
internal sealed interface AppFunctionDispatchResult {
    data class Success(val executionResult: McpExecutionResult) : AppFunctionDispatchResult
    data class Error(val kind: AppFunctionErrorKind, val message: String) : AppFunctionDispatchResult
}

/** Runtime dependencies resolved for an in-process AppFunction invocation. */
internal data class AppFunctionsExecutionContext(
    val policyController: McpPolicyController,
    val sessionBridge: McpSessionBridge,
    val quickRoutineRunner: QuickRoutineRunner?,
    val routinesProvider: () -> List<QuickRoutine>,
    val isAppFunctionsEnabled: () -> Boolean,
)

/**
 * API-agnostic execution dispatcher bridging Android 17 platform AppFunctions to
 * [McpPolicyController], [McpSessionBridge], and [QuickRoutineRunner].
 *
 * Guarantees:
 * - Never starts `McpBridgeService`, opens local HTTP sockets, or auto-logs in saved accounts.
 * - Never exposes or executes `WORLD_BUILD`, `requireConfirmationFloor`, or `run_app_test_suite`.
 * - Enforces master toggle, Emergency Kill Switch, per-tool `OFF`/`ASK`/`ALLOW` permissions,
 *   synchronous user approval prompts (`userInitiated = false`), and RLVa locks in
 *   [McpSessionBridge].
 */
internal object AppFunctionsDispatcher {

    fun resolveExecutionContext(context: Context): AppFunctionsExecutionContext? {
        var policy = McpRuntime.policyController
        var bridge = McpRuntime.sessionBridge
        if (policy == null || bridge == null) {
            // Cold-start initialization: lazily construct ViewerHost (which populates McpRuntime
            // and loads persisted MCP permissions, without starting McpBridgeService or logging in).
            val app = context.applicationContext as? LinkpointApp
            if (app != null) {
                val _ = app.host
                policy = McpRuntime.policyController
                bridge = McpRuntime.sessionBridge
            }
        }
        val resolvedPolicy = policy ?: return null
        val resolvedBridge = bridge ?: return null
        return AppFunctionsExecutionContext(
            policyController = resolvedPolicy,
            sessionBridge = resolvedBridge,
            quickRoutineRunner = McpRuntime.quickRoutineRunner,
            routinesProvider = McpRuntime.routinesProvider,
            isAppFunctionsEnabled = McpRuntime.appFunctionsEnabledProvider,
        )
    }

    suspend fun dispatch(
        functionIdentifier: String,
        arguments: JsonObject,
        callingPackage: String,
        execContext: AppFunctionsExecutionContext,
    ): AppFunctionDispatchResult {
        if (!execContext.isAppFunctionsEnabled()) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DISABLED,
                message = "On-device AppFunctions are disabled in Linkpoint's Agent Control Center.",
            )
        }

        val toolName = McpAppFunctionsSchema.toolNameFromFunctionId(functionIdentifier)
            ?: return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.FUNCTION_NOT_FOUND,
                message = "Unknown or disallowed AppFunction: '$functionIdentifier'.",
            )

        val clientName = buildClientName(callingPackage)

        if (toolName == McpAppFunctionsSchema.RUN_QUICK_ROUTINE_TOOL_NAME) {
            return dispatchQuickRoutine(
                arguments = arguments,
                clientName = clientName,
                execContext = execContext,
            )
        }

        val policy = execContext.policyController
        val wasKillSwitchEngaged = policy.killSwitchEngaged.value
        val permissionBefore = policy.permissionFor(toolName)

        // Always route through McpPolicyController with userInitiated = false so ASK tools
        // still trigger synchronous user approval prompts and audit logging.
        val result = policy.authorizeAndExecuteTool(
            clientName = clientName,
            toolName = toolName,
            arguments = arguments,
            bridge = execContext.sessionBridge,
            userInitiated = false,
        )

        if (!result.isError) {
            return AppFunctionDispatchResult.Success(result)
        }

        val errorKind = when {
            wasKillSwitchEngaged ||
                policy.killSwitchEngaged.value ||
                permissionBefore == McpToolPermission.OFF ||
                isPolicyDeniedMessage(result.text) -> AppFunctionErrorKind.DENIED

            result.text.startsWith("Unknown tool:", ignoreCase = true) -> AppFunctionErrorKind.FUNCTION_NOT_FOUND

            else -> AppFunctionErrorKind.APP_ERROR
        }
        return AppFunctionDispatchResult.Error(errorKind, result.text)
    }

    private suspend fun dispatchQuickRoutine(
        arguments: JsonObject,
        clientName: String,
        execContext: AppFunctionsExecutionContext,
    ): AppFunctionDispatchResult {
        val policy = execContext.policyController
        if (policy.killSwitchEngaged.value) {
            policy.recordAuditEvent(
                clientName = clientName,
                action = McpAppFunctionsSchema.RUN_QUICK_ROUTINE_TOOL_NAME,
                summary = "Blocked by Emergency Kill Switch",
                decision = McpAuditDecision.KILLED,
                note = QuickRoutineRunner.KILL_SWITCH_REASON,
            )
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                message = "Blocked: Linkpoint Emergency Kill Switch is engaged.",
            )
        }

        val runner = execContext.quickRoutineRunner
            ?: return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.APP_ERROR,
                message = "QuickRoutineRunner is not initialized.",
            )

        val routineId = (arguments["routineId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val routineName = (arguments["routineName"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val routines = execContext.routinesProvider()

        if (routineId.isEmpty() && routineName.isEmpty()) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.INVALID_ARGUMENT,
                message = "Provide 'routineId' or 'routineName'. Available routines: ${
                    routines.joinToString(", ") { "${it.id} (${it.name})" }
                }",
            )
        }

        val matched = matchRoutine(routines, routineId, routineName)
            ?: return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.INVALID_ARGUMENT,
                message = "No saved Quick Routine matched id='$routineId' name='$routineName'. Available routines: ${
                    routines.joinToString(", ") { "${it.id} (${it.name})" }
                }",
            )

        val disallowedStep = matched.steps.firstOrNull { step ->
            !McpAppFunctionsSchema.isToolExposedToAppFunctions(step.toolName)
        }
        if (disallowedStep != null) {
            policy.recordAuditEvent(
                clientName = clientName,
                action = McpAppFunctionsSchema.RUN_QUICK_ROUTINE_TOOL_NAME,
                summary = "Blocked disallowed step '${disallowedStep.toolName}' in routine '${matched.name}'",
                decision = McpAuditDecision.DENIED_BY_POLICY,
                note = "Tool is not exposed to AppFunctions",
            )
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                message = "Blocked: Quick Routine '${matched.name}' contains tool '${disallowedStep.toolName}' which is not permitted via AppFunctions.",
            )
        }

        val status = runner.run(
            routine = matched,
            triggerSource = clientName,
            userInitiated = false,
            clientNameOverride = clientName,
        )
        return when (status) {
            is QuickRoutineStatus.Completed -> {
                val payload = buildJsonObject {
                    put("status", "completed")
                    put("routineId", status.routineId)
                    put("routineName", status.routineName)
                    put("stepsExecuted", status.stepsExecuted)
                    put("summary", status.summary)
                }
                AppFunctionDispatchResult.Success(McpExecutionResult(text = payload.toString()))
            }

            is QuickRoutineStatus.Cancelled -> {
                val kind = if (policy.killSwitchEngaged.value || status.reason == QuickRoutineRunner.KILL_SWITCH_REASON) {
                    AppFunctionErrorKind.DENIED
                } else {
                    AppFunctionErrorKind.APP_ERROR
                }
                AppFunctionDispatchResult.Error(
                    kind = kind,
                    message = "Routine '${status.routineName}' cancelled (${status.completedSteps}/${status.totalSteps} steps): ${status.reason}",
                )
            }

            is QuickRoutineStatus.Failed -> {
                val kind = if (isPolicyDeniedMessage(status.errorMessage)) {
                    AppFunctionErrorKind.DENIED
                } else {
                    AppFunctionErrorKind.APP_ERROR
                }
                AppFunctionDispatchResult.Error(
                    kind = kind,
                    message = "Routine '${status.routineName}' failed at step ${status.failedStepIndex}/${status.totalSteps} (${status.failedToolName}): ${status.errorMessage}",
                )
            }

            is QuickRoutineStatus.Running -> AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.APP_ERROR,
                message = "Another Quick Routine ('${status.routineName}') is already running.",
            )

            QuickRoutineStatus.Idle -> {
                val payload = buildJsonObject {
                    put("status", "idle")
                    put("availableRoutines", buildJsonArray { routines.forEach { add(JsonPrimitive(it.id)) } })
                }
                AppFunctionDispatchResult.Success(McpExecutionResult(text = payload.toString()))
            }
        }
    }

    private fun isPolicyDeniedMessage(message: String): Boolean = message.startsWith("Permission denied:", ignoreCase = true) ||
        message.startsWith("Blocked:", ignoreCase = true) ||
        message.startsWith("Denied", ignoreCase = true) ||
        message.startsWith("Action denied", ignoreCase = true) ||
        message.startsWith("Approval timed out", ignoreCase = true)

    internal fun matchRoutine(
        routines: List<QuickRoutine>,
        routineId: String,
        routineName: String,
    ): QuickRoutine? {
        if (routineId.isNotEmpty()) {
            routines.firstOrNull { it.id.equals(routineId, ignoreCase = true) }?.let { return it }
        }
        if (routineName.isNotEmpty()) {
            routines.firstOrNull { it.name.equals(routineName, ignoreCase = true) }?.let { return it }
            routines.firstOrNull { it.id.equals(routineName, ignoreCase = true) }?.let { return it }
        }
        return null
    }

    internal fun buildClientName(callingPackage: String): String {
        val cleaned = callingPackage.trim()
        return if (cleaned.isEmpty()) "AppFunctions" else "AppFunctions ($cleaned)"
    }

    internal fun schemaForFunctionId(functionIdentifier: String): JsonObject? {
        val toolName = McpAppFunctionsSchema.toolNameFromFunctionId(functionIdentifier) ?: return null
        return McpCatalog.TOOLS_BY_NAME[toolName]?.inputSchema
    }
}
