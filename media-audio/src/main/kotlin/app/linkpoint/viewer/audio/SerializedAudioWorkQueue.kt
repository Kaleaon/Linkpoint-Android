package app.linkpoint.viewer.audio

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Serialized FIFO background work queue for UI audio controllers.
 *
 * Guarantees strict FIFO execution order and mutual exclusion across queued play, stop, release,
 * and focus-abandon operations even when backed by a multi-threaded dispatcher such as
 * `Dispatchers.IO`. When [dispatcher] is an explicit dispatcher (production `Dispatchers.IO` or an
 * injected test dispatcher), tasks always dispatch asynchronously (`CoroutineStart.DEFAULT`) so no
 * `AudioManager`, `BroadcastReceiver`, `SoundPool`, or `Ringtone` IPC executes on the caller
 * thread.
 */
internal class SerializedAudioWorkQueue(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineContext,
    private val runUndispatchedWhenEmpty: Boolean = false,
) {
    private val lock = Any()
    private val pendingTasks = ArrayDeque<() -> Unit>()
    private var draining = false

    fun enqueue(
        allowAfterScopeCancel: Boolean = false,
        task: () -> Unit,
    ) {
        if (!allowAfterScopeCancel && !scope.isActive) return
        val shouldLaunch = synchronized(lock) {
            pendingTasks.addLast(task)
            if (draining) {
                false
            } else {
                draining = true
                true
            }
        }
        if (!shouldLaunch) return
        val startMode = if (runUndispatchedWhenEmpty && dispatcher === EmptyCoroutineContext) {
            CoroutineStart.UNDISPATCHED
        } else {
            CoroutineStart.DEFAULT
        }
        val useCallerScope = scope.isActive
        val targetScope = if (useCallerScope) {
            scope
        } else {
            CoroutineScope(dispatcher + NonCancellable)
        }
        val launchContext = if (useCallerScope) {
            dispatcher + NonCancellable
        } else {
            EmptyCoroutineContext
        }
        val _ = targetScope.launch(context = launchContext, start = startMode) {
            drain()
        }
    }

    private fun drain() {
        var exitedCleanly = false
        try {
            while (true) {
                val next = synchronized(lock) {
                    if (pendingTasks.isEmpty()) {
                        draining = false
                        exitedCleanly = true
                        null
                    } else {
                        pendingTasks.removeFirst()
                    }
                } ?: return
                try {
                    next()
                } catch (t: Throwable) {
                    if (t is Error) throw t
                    val _ = runCatching {
                        Log.w(TAG, "Serialized audio worker task failed: ${t.message}")
                    }
                }
            }
        } finally {
            if (!exitedCleanly) {
                val hasMore = synchronized(lock) {
                    if (pendingTasks.isEmpty()) {
                        draining = false
                        false
                    } else {
                        true
                    }
                }
                if (hasMore) {
                    val _ = CoroutineScope(dispatcher + NonCancellable).launch {
                        drain()
                    }
                }
            }
        }
    }

    private companion object {
        private const val TAG = "SerializedAudioWorkQueue"
    }
}
