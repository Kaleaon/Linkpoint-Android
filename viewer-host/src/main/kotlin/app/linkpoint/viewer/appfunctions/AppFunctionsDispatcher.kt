package app.linkpoint.viewer.appfunctions

import android.content.Context
import app.linkpoint.core.mcp.McpAppFunctionsSchema
import app.linkpoint.core.mcp.McpAuditActor
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpAuditEvent
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.McpRuntime
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.isGuestHandoffActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.security.MessageDigest

/** Platform-agnostic error categories mapped to `AppFunctionException` error codes on API 36+. */
enum class AppFunctionErrorKind {
    DISABLED,
    DENIED,
    FUNCTION_NOT_FOUND,
    INVALID_ARGUMENT,
    SYSTEM_ERROR,
    APP_ERROR,
}

/**
 * Typed, localizable error reasons emitted by [AppFunctionsDispatcher] and
 * [LinkpointAppFunctionService]. Call [formatLocalized] with a localized [Context]
 * to render user-facing error text.
 */
sealed interface AppFunctionErrorReason {
    data object Disabled : AppFunctionErrorReason
    data object ExternalIntentDisabled : AppFunctionErrorReason
    data object InvalidTriggerToken : AppFunctionErrorReason
    data class UnknownFunction(val functionIdentifier: String) : AppFunctionErrorReason
    data object KillSwitchEngaged : AppFunctionErrorReason
    data object RunnerUninitialized : AppFunctionErrorReason
    data class MissingRoutineSelector(val availableRoutines: String) : AppFunctionErrorReason
    data class RoutineNotFound(
        val routineId: String,
        val routineName: String,
        val availableRoutines: String,
    ) : AppFunctionErrorReason
    data class DisallowedRoutineTool(val routineName: String, val toolName: String) : AppFunctionErrorReason
    data class RoutineCancelled(
        val routineName: String,
        val completedSteps: Int,
        val totalSteps: Int,
        val reason: String,
    ) : AppFunctionErrorReason
    data class RoutineFailed(
        val routineName: String,
        val failedStepIndex: Int,
        val totalSteps: Int,
        val failedToolName: String,
        val errorMessage: String,
    ) : AppFunctionErrorReason
    data class RoutineAlreadyRunning(val routineName: String) : AppFunctionErrorReason
    data class ToolDisabled(val toolName: String) : AppFunctionErrorReason
    data class RawToolError(val message: String) : AppFunctionErrorReason
    data object RuntimeUnavailable : AppFunctionErrorReason
    data object Cancelled : AppFunctionErrorReason
    data class Unexpected(val detail: String?) : AppFunctionErrorReason

    fun formatLocalized(context: Context): String = when (this) {
        Disabled -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_DISABLED))

        ExternalIntentDisabled -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.EXTERNAL_ROUTINE_INTENT_ERROR_DISABLED))

        InvalidTriggerToken -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.EXTERNAL_ROUTINE_INTENT_ERROR_INVALID_TOKEN))

        is UnknownFunction -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_UNKNOWN_FUNCTION), functionIdentifier)

        KillSwitchEngaged -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_KILL_SWITCH_ENGAGED))

        RunnerUninitialized -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_RUNNER_UNINITIALIZED))

        is MissingRoutineSelector -> context.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_MISSING_ROUTINE_SELECTOR),
            availableRoutines,
        )

        is RoutineNotFound -> context.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_ROUTINE_NOT_FOUND),
            routineId,
            routineName,
            availableRoutines,
        )

        is DisallowedRoutineTool -> context.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_DISALLOWED_ROUTINE_TOOL),
            routineName,
            toolName,
        )

        is RoutineCancelled -> context.resources.getQuantityString(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.APP_FUNCTIONS_ERROR_ROUTINE_CANCELLED),
            totalSteps,
            routineName,
            completedSteps,
            totalSteps,
            reason,
        )

        is RoutineFailed -> context.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_ROUTINE_FAILED),
            routineName,
            failedStepIndex,
            totalSteps,
            failedToolName,
            errorMessage,
        )

        is RoutineAlreadyRunning -> context.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_ROUTINE_ALREADY_RUNNING),
            routineName,
        )

        is ToolDisabled -> context.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_TOOL_DISABLED),
            toolName,
        )

        is RawToolError -> message

        RuntimeUnavailable -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_RUNTIME_UNAVAILABLE))

        Cancelled -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_CANCELLED))

        is Unexpected -> detail?.takeIf { it.isNotBlank() } ?: context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_FUNCTIONS_ERROR_UNEXPECTED))
    }
}

/** Result of dispatching a single AppFunction request through Linkpoint's MCP governance layer. */
sealed interface AppFunctionDispatchResult {
    data class Success(val executionResult: McpExecutionResult) : AppFunctionDispatchResult
    data class Error(
        val kind: AppFunctionErrorKind,
        val reason: AppFunctionErrorReason,
    ) : AppFunctionDispatchResult {
        fun formatMessage(context: Context): String = reason.formatLocalized(context)
    }
}

/** Runtime dependencies resolved for an in-process AppFunction invocation. */
data class AppFunctionsExecutionContext(
    val policyController: McpPolicyController,
    val sessionBridge: McpSessionBridge,
    val quickRoutineRunner: QuickRoutineRunner?,
    val routinesProvider: () -> List<QuickRoutine>,
    val isAppFunctionsEnabled: () -> Boolean,
    val isExternalRoutineIntentEnabled: () -> Boolean = { false },
    val externalRoutineTriggerToken: () -> String = { "" },
    val isGuestHandoffActive: () -> Boolean = { false },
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
object AppFunctionsDispatcher {

    private const val COLD_STATUS_TOOL_NAME = "get_avatar_status"
    private const val GUEST_HANDOFF_DENIED_MESSAGE = "Blocked while Guest Handoff Mode is active."

    /**
     * Lightweight preflight validation that checks the AppFunctions master toggle and function ID
     * without triggering cold [app.linkpoint.viewer.ViewerHost] initialization.
     */
    fun preflightValidate(
        context: Context,
        functionIdentifier: String,
    ): AppFunctionDispatchResult.Error? {
        if (ViewerHostBridge.hostOrNull(context)?.isGuestHandoffActive == true) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                reason = AppFunctionErrorReason.RawToolError(GUEST_HANDOFF_DENIED_MESSAGE),
            )
        }
        if (!isAppFunctionsEnabledForPreflight(context)) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DISABLED,
                reason = AppFunctionErrorReason.Disabled,
            )
        }
        if (McpAppFunctionsSchema.toolNameFromFunctionId(functionIdentifier) == null) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.FUNCTION_NOT_FOUND,
                reason = AppFunctionErrorReason.UnknownFunction(functionIdentifier),
            )
        }
        return null
    }

    private fun isAppFunctionsEnabledForPreflight(context: Context): Boolean {
        if (McpRuntime.policyController != null && McpRuntime.sessionBridge != null) {
            return McpRuntime.appFunctionsEnabledProvider()
        }
        return ViewerHostBridge.hostOrNull(context)?.prefs?.mcpAppFunctionsEnabled ?: Prefs(context).mcpAppFunctionsEnabled
    }

    fun resolveExecutionContext(context: Context): AppFunctionsExecutionContext? {
        var policy = McpRuntime.policyController
        var bridge = McpRuntime.sessionBridge
        if (policy == null || bridge == null) {
            // Never force cold ViewerHost initialization from AppFunctions; only reuse an
            // already-initialized host if present.
            val host = ViewerHostBridge.hostOrNull(context)
            if (host != null) {
                policy = policy ?: McpRuntime.policyController ?: host.mcpPolicy
                bridge = bridge ?: McpRuntime.sessionBridge ?: host.mcpBridge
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
            isExternalRoutineIntentEnabled = McpRuntime.externalRoutineIntentEnabledProvider,
            externalRoutineTriggerToken = McpRuntime.externalRoutineTriggerTokenProvider,
            isGuestHandoffActive = { ViewerHostBridge.hostOrNull(context)?.isGuestHandoffActive == true },
        )
    }

    /**
     * Dispatches an opt-in explicit external routine intent (`app.linkpoint.viewer.action.RUN_ROUTINE`)
     * for API 29-35 automation apps (Tasker, MacroDroid, ADB).
     *
     * Requires both explicit user opt-in and a matching per-install encrypted trigger token before
     * delegating to [dispatchQuickRoutine]. Never starts `McpBridgeService` or auto-logins.
     */
    suspend fun dispatchExternalRoutineIntent(
        routineId: String?,
        routineName: String?,
        triggerToken: String?,
        callingSource: String,
        execContext: AppFunctionsExecutionContext,
    ): AppFunctionDispatchResult {
        val policy = execContext.policyController
        val actor = McpAuditActor.ExternalIntent(callingSource.trim().take(64))
        val clientName = buildExternalIntentClientName(callingSource)
        if (execContext.isGuestHandoffActive()) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                reason = AppFunctionErrorReason.RawToolError(GUEST_HANDOFF_DENIED_MESSAGE),
            )
        }
        if (!execContext.isExternalRoutineIntentEnabled()) {
            policy.recordAuditEvent(
                actor = actor,
                event = McpAuditEvent.ExternalRoutineIntentDisabled,
                decision = McpAuditDecision.DENIED_BY_POLICY,
            )
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DISABLED,
                reason = AppFunctionErrorReason.ExternalIntentDisabled,
            )
        }

        val expectedToken = execContext.externalRoutineTriggerToken().trim()
        val suppliedToken = triggerToken?.trim().orEmpty()
        val tokenValid = expectedToken.length >= MIN_TRIGGER_TOKEN_LENGTH &&
            suppliedToken.isNotEmpty() &&
            MessageDigest.isEqual(
                expectedToken.toByteArray(Charsets.UTF_8),
                suppliedToken.toByteArray(Charsets.UTF_8),
            )
        if (!tokenValid) {
            policy.recordAuditEvent(
                actor = actor,
                event = McpAuditEvent.ExternalRoutineIntentInvalidToken,
                decision = McpAuditDecision.DENIED_BY_POLICY,
            )
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                reason = AppFunctionErrorReason.InvalidTriggerToken,
            )
        }

        val arguments = buildJsonObject {
            val cleanId = routineId?.trim().orEmpty()
            val cleanName = routineName?.trim().orEmpty()
            if (cleanId.isNotEmpty()) put("routineId", cleanId)
            if (cleanName.isNotEmpty()) put("routineName", cleanName)
        }
        return dispatchQuickRoutine(
            arguments = arguments,
            clientName = clientName,
            execContext = execContext,
        )
    }

    /**
     * Handles AppFunctions invocations on a cold process where neither [McpRuntime] nor
     * [LinkpointApp.hostOrNull] is initialized:
     * - Rejects disabled AppFunctions and unknown/excluded function IDs immediately.
     * - Serves a `DISCONNECTED` status payload for `get_avatar_status` when persisted permissions
     *   allow it, returns `DENIED` when set to `OFF`, and fails closed with `RuntimeUnavailable`
     *   when set to `ASK` or for any other session-dependent tool.
     */
    fun dispatchCold(
        context: Context,
        functionIdentifier: String,
    ): AppFunctionDispatchResult {
        preflightValidate(context, functionIdentifier)?.let { return it }

        val toolName = McpAppFunctionsSchema.toolNameFromFunctionId(functionIdentifier)
            ?: return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.FUNCTION_NOT_FOUND,
                reason = AppFunctionErrorReason.UnknownFunction(functionIdentifier),
            )

        if (toolName != COLD_STATUS_TOOL_NAME) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.SYSTEM_ERROR,
                reason = AppFunctionErrorReason.RuntimeUnavailable,
            )
        }

        val prefs = ViewerHostBridge.hostOrNull(context)?.prefs ?: Prefs(context)
        val defaultPermission = McpCatalog.TOOLS_BY_NAME[COLD_STATUS_TOOL_NAME]?.defaultPermission
            ?: McpToolPermission.ALLOW
        val savedPermission = prefs.loadMcpToolPermissions()[COLD_STATUS_TOOL_NAME]?.let { raw ->
            runCatching { McpToolPermission.valueOf(raw) }.getOrNull()
        }
        val effectivePermission = savedPermission ?: defaultPermission

        return when (effectivePermission) {
            McpToolPermission.OFF -> AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                reason = AppFunctionErrorReason.ToolDisabled(COLD_STATUS_TOOL_NAME),
            )

            McpToolPermission.ASK -> AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.SYSTEM_ERROR,
                reason = AppFunctionErrorReason.RuntimeUnavailable,
            )

            McpToolPermission.ALLOW -> AppFunctionDispatchResult.Success(
                McpExecutionResult(text = buildColdDisconnectedStatusJson(prefs)),
            )
        }
    }

    private fun buildColdDisconnectedStatusJson(prefs: Prefs): String = buildJsonObject {
        put("connectionState", ConnectionState.DISCONNECTED.name)
        put("regionName", "—")
        put("rlvaEnabled", prefs.rlvaEnabled)
        put("rlvaRestrictionCount", 0)
        put("autopilotActive", false)
        put("poserEnabled", false)
    }.toString()

    suspend fun dispatch(
        functionIdentifier: String,
        arguments: JsonObject,
        callingPackage: String,
        execContext: AppFunctionsExecutionContext,
    ): AppFunctionDispatchResult {
        if (execContext.isGuestHandoffActive()) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                reason = AppFunctionErrorReason.RawToolError(GUEST_HANDOFF_DENIED_MESSAGE),
            )
        }
        if (!execContext.isAppFunctionsEnabled()) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DISABLED,
                reason = AppFunctionErrorReason.Disabled,
            )
        }

        val toolName = McpAppFunctionsSchema.toolNameFromFunctionId(functionIdentifier)
            ?: return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.FUNCTION_NOT_FOUND,
                reason = AppFunctionErrorReason.UnknownFunction(functionIdentifier),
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
        return AppFunctionDispatchResult.Error(
            kind = errorKind,
            reason = AppFunctionErrorReason.RawToolError(result.text),
        )
    }

    private suspend fun dispatchQuickRoutine(
        arguments: JsonObject,
        clientName: String,
        execContext: AppFunctionsExecutionContext,
    ): AppFunctionDispatchResult {
        val policy = execContext.policyController
        val actor = McpAuditActor.fromClientName(clientName)
        if (policy.killSwitchEngaged.value) {
            policy.recordAuditEvent(
                actor = actor,
                event = McpAuditEvent.AppFunctionRoutineBlockedByKillSwitch,
                decision = McpAuditDecision.KILLED,
            )
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                reason = AppFunctionErrorReason.KillSwitchEngaged,
            )
        }

        val runner = execContext.quickRoutineRunner
            ?: return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.APP_ERROR,
                reason = AppFunctionErrorReason.RunnerUninitialized,
            )

        val routineId = (arguments["routineId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val routineName = (arguments["routineName"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val routines = execContext.routinesProvider()

        if (routineId.isEmpty() && routineName.isEmpty()) {
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.INVALID_ARGUMENT,
                reason = AppFunctionErrorReason.MissingRoutineSelector(
                    availableRoutines = routines.joinToString(", ") { "${it.id} (${it.name})" },
                ),
            )
        }

        val matched = matchRoutine(routines, routineId, routineName)
            ?: return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.INVALID_ARGUMENT,
                reason = AppFunctionErrorReason.RoutineNotFound(
                    routineId = routineId,
                    routineName = routineName,
                    availableRoutines = routines.joinToString(", ") { "${it.id} (${it.name})" },
                ),
            )

        val disallowedStep = matched.steps.firstOrNull { step ->
            !QuickRoutineRunner.isToolAllowedInRoutine(step.toolName) ||
                !McpAppFunctionsSchema.isToolExposedToAppFunctions(step.toolName)
        }
        if (disallowedStep != null) {
            policy.recordAuditEvent(
                actor = actor,
                event = McpAuditEvent.AppFunctionRoutineDisallowedTool(
                    routineName = matched.name,
                    toolName = disallowedStep.toolName,
                ),
                decision = McpAuditDecision.DENIED_BY_POLICY,
            )
            return AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.DENIED,
                reason = AppFunctionErrorReason.DisallowedRoutineTool(
                    routineName = matched.name,
                    toolName = disallowedStep.toolName,
                ),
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
                    reason = AppFunctionErrorReason.RoutineCancelled(
                        routineName = status.routineName,
                        completedSteps = status.completedSteps,
                        totalSteps = status.totalSteps,
                        reason = status.reason,
                    ),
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
                    reason = AppFunctionErrorReason.RoutineFailed(
                        routineName = status.routineName,
                        failedStepIndex = status.failedStepIndex,
                        totalSteps = status.totalSteps,
                        failedToolName = status.failedToolName,
                        errorMessage = status.errorMessage,
                    ),
                )
            }

            is QuickRoutineStatus.Running -> AppFunctionDispatchResult.Error(
                kind = AppFunctionErrorKind.APP_ERROR,
                reason = AppFunctionErrorReason.RoutineAlreadyRunning(status.routineName),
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

    fun matchRoutine(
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

    fun buildClientName(callingPackage: String): String {
        val cleaned = callingPackage.trim()
        return if (cleaned.isEmpty()) "AppFunctions" else "AppFunctions ($cleaned)"
    }

    fun buildExternalIntentClientName(callingSource: String): String {
        val cleaned = callingSource.trim().take(64)
        return if (cleaned.isEmpty()) "External Intent" else "External Intent ($cleaned)"
    }

    private const val MIN_TRIGGER_TOKEN_LENGTH: Int = 16

    fun schemaForFunctionId(functionIdentifier: String): JsonObject? {
        val toolName = McpAppFunctionsSchema.toolNameFromFunctionId(functionIdentifier) ?: return null
        return McpCatalog.TOOLS_BY_NAME[toolName]?.inputSchema
    }
}
