package app.linkpoint.viewer.appfunctions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.linkpoint.viewer.AsyncBroadcastReceiverRunner
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opt-in explicit BroadcastReceiver bridge for API 29-35 automation apps (Tasker, MacroDroid, ADB).
 *
 * Security invariants:
 * - Disabled by default (`Prefs.externalRoutineIntentEnabled == false`).
 * - Requires a user-generated per-install trigger token stored in Android Keystore-encrypted
 *   preferences (`EXTRA_TRIGGER_TOKEN`).
 * - Delegates directly to [AppFunctionsDispatcher.dispatchExternalRoutineIntent], enforcing
 *   `McpPolicyController.killSwitchEngaged`, `QuickRoutineRunner.isToolAllowedInRoutine`, and
 *   audit logging without starting `McpBridgeService` or auto-logging in saved accounts.
 * - Complements (and never replaces) `LinkpointAppFunctionService` on API 36+.
 */
class ExternalRoutineTriggerReceiver constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val timeoutMs: Long,
    private val beginAsync: (ExternalRoutineTriggerReceiver) -> PendingResultHandle?,
    private val workHandler: suspend (Context, Intent) -> AppFunctionDispatchResult,
) : BroadcastReceiver() {

    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        timeoutMs = DEFAULT_TIMEOUT_MS,
        beginAsync = { receiver ->
            val pendingResult: PendingResult? = receiver.goAsync()
            pendingResult?.let { pending ->
                object : PendingResultHandle {
                    override fun setResult(code: Int, data: String?) {
                        pending.resultCode = code
                        pending.resultData = data
                    }

                    override fun finish() {
                        pending.finish()
                    }
                }
            }
        },
        workHandler = { context, intent -> handleIntent(context, intent) },
    )

    interface PendingResultHandle {
        fun setResult(code: Int, data: String?)

        fun finish()
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != ACTION_RUN_ROUTINE) return
        val appContext = context.applicationContext ?: context
        val localizedContext = LocalizedContextProvider.wrap(appContext)
        val pendingHandle = beginAsync(this)
        runner.launchManaged(
            dispatcher = ioDispatcher,
            finishPendingResult = pendingHandle?.let { handle -> { handle.finish() } },
            onUnhandledError = {
                pendingHandle?.setResult(
                    RESULT_CODE_ERROR,
                    resolveUnexpectedErrorMessage(localizedContext),
                )
            },
        ) {
            // Launch handleIntent() on the runner's detached scope rather than as a child of
            // withTimeoutOrNull so bounding the goAsync() wait to 8s does not
            // cancel McpPolicyController mid-approval-wait (45s-450s).
            val workDeferred = CompletableDeferred<Result<AppFunctionDispatchResult>>()
            val _ = runner.launchDetached(ioDispatcher) {
                val outcome = try {
                    Result.success(workHandler(appContext, intent))
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                val _ = workDeferred.complete(outcome)
            }
            val outcome = withTimeoutOrNull(timeoutMs) {
                workDeferred.await()
            }
            if (pendingHandle != null) {
                when {
                    outcome == null -> {
                        pendingHandle.setResult(
                            RESULT_CODE_ERROR,
                            resolveTimeoutMessage(localizedContext),
                        )
                    }

                    outcome.isSuccess -> {
                        applyBroadcastResult(pendingHandle, localizedContext, outcome.getOrThrow())
                    }

                    else -> {
                        val error = outcome.exceptionOrNull()
                        val _ = runCatching {
                            Log.w(
                                "ExternalRoutineTrigger",
                                "External routine trigger failed (${error?.let { it::class.java.simpleName } ?: "unknown"}): ${error?.message}",
                                error,
                            )
                        }
                        val message = runCatching {
                            AppFunctionDispatchResult.Error(
                                kind = AppFunctionErrorKind.APP_ERROR,
                                reason = AppFunctionErrorReason.Unexpected(detail = null),
                            ).formatMessage(localizedContext)
                        }.getOrElse {
                            resolveUnexpectedErrorMessage(localizedContext)
                        }
                        pendingHandle.setResult(RESULT_CODE_ERROR, message)
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_RUN_ROUTINE: String = "app.linkpoint.viewer.action.RUN_ROUTINE"
        const val EXTRA_ROUTINE_ID: String = "routine_id"
        const val EXTRA_ROUTINE_NAME: String = "routine_name"
        const val EXTRA_TRIGGER_TOKEN: String = "trigger_token"
        const val EXTRA_CALLER_LABEL: String = "caller_label"

        const val RESULT_CODE_OK: Int = 0
        const val RESULT_CODE_DISABLED: Int = 1
        const val RESULT_CODE_DENIED: Int = 2
        const val RESULT_CODE_INVALID_ARGUMENT: Int = 3
        const val RESULT_CODE_ERROR: Int = 4

        const val DEFAULT_TIMEOUT_MS: Long = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS
        const val RESULT_DATA_TIMEOUT: String =
            "Routine execution exceeded broadcast wait timeout and continues in background."
        const val RESULT_DATA_UNEXPECTED_ERROR: String =
            "Unexpected error while handling external routine broadcast."

        fun resolveTimeoutMessage(context: Context): String = runCatching {
            ViewerHostBridge.getString(
                context,
                ViewerHostStringKey.APP_FUNCTIONS_ERROR_EXTERNAL_ROUTINE_TIMEOUT,
            )
        }.getOrDefault(RESULT_DATA_TIMEOUT)

        fun resolveUnexpectedErrorMessage(context: Context): String = runCatching {
            ViewerHostBridge.getString(
                context,
                ViewerHostStringKey.APP_FUNCTIONS_ERROR_EXTERNAL_ROUTINE_UNEXPECTED,
            )
        }.getOrDefault(RESULT_DATA_UNEXPECTED_ERROR)

        private val runner = AsyncBroadcastReceiverRunner()

        suspend fun awaitPendingWorkForTesting() {
            runner.awaitPendingWorkForTesting()
        }

        suspend fun handleIntent(
            context: Context,
            intent: Intent,
            execContextOverride: AppFunctionsExecutionContext? = null,
        ): AppFunctionDispatchResult {
            if (intent.action != ACTION_RUN_ROUTINE) {
                return AppFunctionDispatchResult.Error(
                    kind = AppFunctionErrorKind.INVALID_ARGUMENT,
                    reason = AppFunctionErrorReason.UnknownFunction(intent.action.orEmpty()),
                )
            }
            val execContext = execContextOverride ?: AppFunctionsDispatcher.resolveExecutionContext(context)
                ?: return AppFunctionDispatchResult.Error(
                    kind = AppFunctionErrorKind.APP_ERROR,
                    reason = AppFunctionErrorReason.RuntimeUnavailable,
                )
            val routineId = intent.getStringExtra(EXTRA_ROUTINE_ID)
            val routineName = intent.getStringExtra(EXTRA_ROUTINE_NAME)
            val triggerToken = intent.getStringExtra(EXTRA_TRIGGER_TOKEN)
            val callerLabel = intent.getStringExtra(EXTRA_CALLER_LABEL).orEmpty()
            return AppFunctionsDispatcher.dispatchExternalRoutineIntent(
                routineId = routineId,
                routineName = routineName,
                triggerToken = triggerToken,
                callingSource = callerLabel,
                execContext = execContext,
            )
        }

        private fun applyBroadcastResult(
            pendingHandle: PendingResultHandle,
            context: Context,
            result: AppFunctionDispatchResult,
        ) {
            when (result) {
                is AppFunctionDispatchResult.Success -> {
                    pendingHandle.setResult(RESULT_CODE_OK, result.executionResult.text)
                }

                is AppFunctionDispatchResult.Error -> {
                    val code = when (result.kind) {
                        AppFunctionErrorKind.DISABLED -> RESULT_CODE_DISABLED

                        AppFunctionErrorKind.DENIED -> RESULT_CODE_DENIED

                        AppFunctionErrorKind.INVALID_ARGUMENT,
                        AppFunctionErrorKind.FUNCTION_NOT_FOUND,
                        -> RESULT_CODE_INVALID_ARGUMENT

                        AppFunctionErrorKind.SYSTEM_ERROR,
                        AppFunctionErrorKind.APP_ERROR,
                        -> RESULT_CODE_ERROR
                    }
                    pendingHandle.setResult(code, result.formatMessage(context))
                }
            }
        }
    }
}
