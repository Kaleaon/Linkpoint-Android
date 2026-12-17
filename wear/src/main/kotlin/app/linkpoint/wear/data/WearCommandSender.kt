package app.linkpoint.wear.data

import android.content.Context
import android.util.Log
import app.linkpoint.core.wear.WearCommand
import com.google.android.gms.wearable.Wearable

/**
 * Sends [WearCommand] messages from the Wear OS watch to all connected phone nodes over
 * the Wearable `MessageClient`.
 */
object WearCommandSender {
    private const val TAG = "LinkpointWearCmd"

    internal var dispatcher: (Context, WearCommand) -> Unit = ::sendViaPlayServices

    fun send(context: Context, command: WearCommand) {
        dispatcher(context, command)
    }

    internal fun resetForTesting() {
        dispatcher = ::sendViaPlayServices
    }

    private fun sendViaPlayServices(context: Context, command: WearCommand) {
        val appContext = context.applicationContext ?: context
        val (path, payload) = command.toPathAndPayload()
        val _ = runCatching {
            val messageClient = Wearable.getMessageClient(appContext)
            val _ = Wearable.getNodeClient(appContext)
                .connectedNodes
                .addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        val _ = messageClient
                            .sendMessage(node.id, path, payload)
                            .addOnFailureListener { error ->
                                val _ = runCatching {
                                    Log.d(TAG, "Failed to send $path to ${node.id}: ${error.message}")
                                }
                            }
                    }
                }
                .addOnFailureListener { error ->
                    val _ = runCatching {
                        Log.d(TAG, "Failed to query connected nodes: ${error.message}")
                    }
                }
        }
    }
}
