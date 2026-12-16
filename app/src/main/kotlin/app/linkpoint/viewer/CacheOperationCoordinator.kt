package app.linkpoint.viewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * UI-observable lifecycle for long-running disk cache operations (clearing buckets/grids,
 * relocating cache storage, or running manual maintenance sweeps).
 */
sealed interface CacheOperationState {
    data object Idle : CacheOperationState

    data class Running(
        val label: String,
    ) : CacheOperationState

    data class Succeeded(
        val message: String,
    ) : CacheOperationState

    data class Failed(
        val message: String,
    ) : CacheOperationState
}

/**
 * Coordinates cache mutation operations with a non-queueing [Mutex] (`tryLock()`) so concurrent
 * taps cannot queue duplicate disk I/O while an operation is already running.
 */
internal class CacheOperationCoordinator(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<CacheOperationState>(CacheOperationState.Idle)
    val state: StateFlow<CacheOperationState> = _state.asStateFlow()

    /**
     * Synchronously attempts to acquire the non-queueing mutex and transition to [CacheOperationState.Running].
     * Callers that receive `true` MUST launch a coroutine executing [runAcquired] and pass its [Job]
     * to [bindCompletion].
     */
    fun tryBegin(runningLabel: String): Boolean {
        if (!scope.isActive) return false
        if (!mutex.tryLock()) return false
        _state.value = CacheOperationState.Running(runningLabel)
        return true
    }

    /** Executes [block] under an already-acquired lock and updates [state] to Succeeded, Failed, or Idle. */
    suspend fun runAcquired(
        failureFallback: String,
        block: suspend () -> String,
    ) {
        try {
            val successMessage = block()
            _state.value = CacheOperationState.Succeeded(successMessage)
        } catch (e: CancellationException) {
            _state.value = CacheOperationState.Idle
            throw e
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: failureFallback
            _state.value = CacheOperationState.Failed(detail)
        }
    }

    /** Releases the mutex when [job] completes, resetting stale Running state to Idle on cancellation. */
    fun bindCompletion(job: kotlinx.coroutines.Job) {
        val _ = job.invokeOnCompletion { cause ->
            if (cause is CancellationException && _state.value is CacheOperationState.Running) {
                _state.value = CacheOperationState.Idle
            }
            mutex.unlock()
        }
    }

    /**
     * Attempts to start a guarded cache operation on [ioDispatcher].
     *
     * Returns `true` if the operation acquired the mutex and was launched, or `false` if another
     * cache operation is already running (or [scope] is no longer active).
     */
    fun launchGuarded(
        runningLabel: String,
        failureFallback: String,
        block: suspend () -> String,
    ): Boolean {
        if (!tryBegin(runningLabel)) return false
        val job = try {
            scope.launch(ioDispatcher) {
                runAcquired(failureFallback = failureFallback, block = block)
            }
        } catch (t: Throwable) {
            _state.value = CacheOperationState.Idle
            mutex.unlock()
            throw t
        }
        bindCompletion(job)
        return true
    }

    internal fun setStateForTest(next: CacheOperationState) {
        _state.value = next
    }
}
