package app.linkpoint.viewer.appfunctions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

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
class ExternalRoutineTriggerReceiver internal constructor(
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

    internal interface PendingResultHandle {
        fun setResult(code: Int, data: String?)

        fun finish()
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != ACTION_RUN_ROUTINE) return
        val appContext = context.applicationContext ?: context
        val pendingHandle = beginAsync(this)
        val finished = AtomicBoolean(false)
        fun finishOnce() {
            if (finished.compareAndSet(false, true)) {
                pendingHandle?.finish()
            }
        }

        var receiverJob: Job? = null
        try {
            // LAZY so the job is registered in activeJobs (and its removal
            // handler installed) before it can run: launching first left a
            // window where awaitPendingWorkForTesting could observe an
            // empty list while work was already in flight, and where a
            // fast completion raced registration.
            val job = receiverScope.launch(ioDispatcher, CoroutineStart.LAZY) {
                try {
                    // Launch handleIntent() on receiverScope rather than as a child of
                    // withTimeoutOrNull so bounding the goAsync() wait to 8s does not
                    // cancel McpPolicyController mid-approval-wait (45s-450s).
                    val workDeferred = CompletableDeferred<Result<AppFunctionDispatchResult>>()
                    val _ = receiverScope.launch(ioDispatcher) {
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
                                pendingHandle.setResult(RESULT_CODE_ERROR, RESULT_DATA_TIMEOUT)
                            }

                            outcome.isSuccess -> {
                                applyBroadcastResult(pendingHandle, appContext, outcome.getOrThrow())
                            }

                            else -> {
                                val error = outcome.exceptionOrNull()
                                val message = runCatching {
                                    AppFunctionDispatchResult.Error(
                                        kind = AppFunctionErrorKind.APP_ERROR,
                                        reason = AppFunctionErrorReason.Unexpected(error?.message),
                                    ).formatMessage(appContext)
                                }.getOrDefault(RESULT_DATA_UNEXPECTED_ERROR)
                                pendingHandle.setResult(RESULT_CODE_ERROR, message)
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // Prevent uncaught exceptions from crashing the process;
                    // pendingResult.finish() still runs in finally below.
                    try {
                        pendingHandle?.setResult(RESULT_CODE_ERROR, RESULT_DATA_UNEXPECTED_ERROR)
                    } catch (_: Throwable) {
                        // Ignore secondary failure while setting fallback error result.
                    }
                } finally {
                    finishOnce()
                }
            }
            receiverJob = job
            val _ = activeJobs.add(job)
            val _ = job.invokeOnCompletion {
                val _ = activeJobs.remove(job)
            }
            val _ = job.start()
        } catch (_: Throwable) {
            receiverJob?.let {
                val _ = activeJobs.remove(it)
                it.cancel()
            }
            try {
                pendingHandle?.setResult(RESULT_CODE_ERROR, RESULT_DATA_UNEXPECTED_ERROR)
            } catch (_: Throwable) {
                // Ignore secondary failure while setting fallback error result.
            } finally {
                finishOnce()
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

        internal const val DEFAULT_TIMEOUT_MS: Long = 8_000L
        internal const val RESULT_DATA_TIMEOUT: String =
            "Routine execution exceeded broadcast wait timeout and continues in background."
        internal const val RESULT_DATA_UNEXPECTED_ERROR: String =
            "Unexpected error while handling external routine broadcast."

        private val receiverExceptionHandler = CoroutineExceptionHandler { _, _ ->
            // Contain uncaught dispatcher/launch failures on receiverScope so they never crash the process.
        }
        private val receiverScope = CoroutineScope(SupervisorJob() + receiverExceptionHandler)
        private val activeJobs = CopyOnWriteArrayList<Job>()

        internal suspend fun awaitPendingWorkForTesting() {
            while (true) {
                // Snapshot through the CopyOnWriteArrayList iterator, which
                // traverses the array as of iterator creation. Kotlin's
                // Collection.toList() instead sizes the list and then reads
                // elementAt(0) for the single-element case, so a job
                // completing (and removing itself) between the size check
                // and the read throws ArrayIndexOutOfBoundsException.
                val snapshot = buildList { for (job in activeJobs) add(job) }
                if (snapshot.isEmpty()) return
                for (job in snapshot) {
                    job.join()
                }
            }
        }

        internal suspend fun handleIntent(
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
