package app.linkpoint.wear.data

import android.content.Context
import android.util.Log
import app.linkpoint.core.wear.WearCommand
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/** Typed failure category for Watch-to-phone command delivery. */
enum class WearCommandFailureReason {
    NODE_QUERY_FAILED,
    SEND_FAILED,
    CANCELED,
    UNEXPECTED,
}

/**
 * Watch-side transport outcome when dispatching a [WearCommand] to the paired phone.
 */
sealed interface WearCommandResult {
    /** At least one connected phone node accepted the Wearable `MessageClient` payload. */
    data object Sent : WearCommandResult

    /** `NodeClient.connectedNodes` returned no reachable phone nodes. */
    data object NoConnectedPhone : WearCommandResult

    /** `NodeClient` or `MessageClient` failed or was canceled before delivery. */
    data class Failed(val reason: WearCommandFailureReason = WearCommandFailureReason.UNEXPECTED) : WearCommandResult
}

/**
 * Sends [WearCommand] messages from the Wear OS watch to all connected phone nodes over
 * the Wearable `MessageClient` and reports structured [WearCommandResult] outcomes.
 */
object WearCommandSender {
    private const val TAG = "LinkpointWearCmd"
    private val directExecutor = Executor { runnable -> runnable.run() }

    internal var connectedNodesTaskProvider: (Context) -> Task<List<Node>> = { context ->
        Wearable.getNodeClient(context).connectedNodes
    }

    internal var sendMessageTaskProvider: (Context, String, String, ByteArray) -> Task<Int> =
        { context, nodeId, path, payload ->
            Wearable.getMessageClient(context).sendMessage(nodeId, path, payload)
        }

    internal var dispatcher: (Context, WearCommand, (WearCommandResult) -> Unit) -> Unit =
        ::sendViaPlayServices

    fun sendAsync(
        context: Context,
        command: WearCommand,
        onResult: (WearCommandResult) -> Unit,
    ) {
        dispatcher(context, command, onResult)
    }

    suspend fun send(context: Context, command: WearCommand): WearCommandResult = suspendCancellableCoroutine { continuation ->
        sendAsync(context, command) { result ->
            if (continuation.isActive) {
                continuation.resume(result)
            }
        }
    }

    internal fun resetForTesting() {
        connectedNodesTaskProvider = { context ->
            Wearable.getNodeClient(context).connectedNodes
        }
        sendMessageTaskProvider = { context, nodeId, path, payload ->
            Wearable.getMessageClient(context).sendMessage(nodeId, path, payload)
        }
        dispatcher = ::sendViaPlayServices
    }

    private fun sendViaPlayServices(
        context: Context,
        command: WearCommand,
        onResult: (WearCommandResult) -> Unit,
    ) {
        val appContext = context.applicationContext ?: context
        val (path, payload) = command.toPathAndPayload()
        val delivered = AtomicBoolean(false)

        fun complete(result: WearCommandResult) {
            if (delivered.compareAndSet(false, true)) {
                onResult(result)
            }
        }

        val nodesTask = runCatching { connectedNodesTaskProvider(appContext) }
            .getOrElse { error ->
                val _ = runCatching { Log.d(TAG, "Failed to query connected nodes: ${error.message}") }
                complete(WearCommandResult.Failed(WearCommandFailureReason.NODE_QUERY_FAILED))
                return
            }

        val _ = nodesTask
            .addOnSuccessListener(directExecutor) { nodes ->
                if (nodes.isEmpty()) {
                    val _ = runCatching { Log.d(TAG, "No connected phone nodes for $path") }
                    complete(WearCommandResult.NoConnectedPhone)
                    return@addOnSuccessListener
                }

                val remaining = AtomicInteger(nodes.size)
                val anySucceeded = AtomicBoolean(false)
                val firstFailure = AtomicReference<WearCommandFailureReason?>(null)

                fun onNodeComplete(succeeded: Boolean, failureReason: WearCommandFailureReason?) {
                    if (succeeded) {
                        anySucceeded.set(true)
                    } else if (failureReason != null) {
                        val _ = firstFailure.compareAndSet(null, failureReason)
                    }
                    if (remaining.decrementAndGet() == 0) {
                        val outcome = if (anySucceeded.get()) {
                            WearCommandResult.Sent
                        } else {
                            WearCommandResult.Failed(firstFailure.get() ?: WearCommandFailureReason.SEND_FAILED)
                        }
                        complete(outcome)
                    }
                }

                for (node in nodes) {
                    val sendTask = runCatching {
                        sendMessageTaskProvider(appContext, node.id, path, payload)
                    }.getOrElse { error ->
                        val _ = runCatching { Log.d(TAG, "Failed to send $path to ${node.id}: ${error.message}") }
                        onNodeComplete(succeeded = false, failureReason = WearCommandFailureReason.SEND_FAILED)
                        continue
                    }

                    val _ = sendTask
                        .addOnSuccessListener(directExecutor) {
                            onNodeComplete(succeeded = true, failureReason = null)
                        }
                        .addOnFailureListener(directExecutor) { error ->
                            val _ = runCatching { Log.d(TAG, "Failed to send $path to ${node.id}: ${error.message}") }
                            onNodeComplete(succeeded = false, failureReason = WearCommandFailureReason.SEND_FAILED)
                        }
                        .addOnCanceledListener(directExecutor) {
                            val _ = runCatching { Log.d(TAG, "Canceled sending $path to ${node.id}") }
                            onNodeComplete(succeeded = false, failureReason = WearCommandFailureReason.CANCELED)
                        }
                }
            }
            .addOnFailureListener(directExecutor) { error ->
                val _ = runCatching { Log.d(TAG, "Failed to query connected nodes: ${error.message}") }
                complete(WearCommandResult.Failed(WearCommandFailureReason.NODE_QUERY_FAILED))
            }
            .addOnCanceledListener(directExecutor) {
                val _ = runCatching { Log.d(TAG, "Canceled querying connected nodes") }
                complete(WearCommandResult.Failed(WearCommandFailureReason.CANCELED))
            }
    }
}
