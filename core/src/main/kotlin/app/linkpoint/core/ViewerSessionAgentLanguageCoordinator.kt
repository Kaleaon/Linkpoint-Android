package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

/**
 * Serializes `UpdateAgentLanguage` capability POSTs for a [ViewerSession] so at most one POST is
 * in flight and at most one latest pending choice is queued behind it.
 */
internal class ViewerSessionAgentLanguageCoordinator(
    private val session: ViewerSession,
) {
    private data class AgentLanguageRequest(
        val generation: Long,
        val capUrl: String,
        val payload: ByteArray,
    )

    private val lock = Any()
    private var pending: AgentLanguageRequest? = null

    @Volatile
    var activeJob: Job? = null
        private set

    fun updateAgentLanguage(language: String, isPublic: Boolean) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            val normalizedLanguage = language.trim()
            if (normalizedLanguage.isEmpty()) return
            val generation = capsGeneration.get()
            val capUrl = _capabilities.value["UpdateAgentLanguage"]?.takeIf { it.isNotBlank() } ?: return
            val payload = Llsd.toXml(
                mapOf(
                    "language" to normalizedLanguage,
                    "language_is_public" to isPublic,
                ),
            ).toByteArray()
            synchronized(lock) {
                if (_state.value != ConnectionState.CONNECTED || capsGeneration.get() != generation) return
                pending = AgentLanguageRequest(generation, capUrl, payload)
                if (activeJob != null) return
                // One in-flight POST and one latest pending choice. Cancelling a transmitted
                // public=true cannot retract it; wait for the response before sending false.
                val worker = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    val self = currentCoroutineContext()[Job]
                    try {
                        while (true) {
                            val next = synchronized(lock) {
                                if (activeJob !== self) return@launch
                                val request = pending
                                pending = null
                                if (request == null) activeJob = null
                                request
                            } ?: break
                            if (_state.value != ConnectionState.CONNECTED ||
                                capsGeneration.get() != next.generation ||
                                _capabilities.value["UpdateAgentLanguage"] != next.capUrl
                            ) {
                                continue
                            }
                            try {
                                val _ = http.post(
                                    url = next.capUrl,
                                    body = next.payload,
                                    contentType = "application/llsd+xml",
                                    headers = mapOf("Accept" to "application/llsd+xml"),
                                    timeoutMs = 15_000,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Best effort; a newer pending choice still gets its chance to sync.
                            }
                        }
                    } finally {
                        synchronized(lock) {
                            if (activeJob === self) activeJob = null
                        }
                    }
                }
                activeJob = worker
                val _ = worker.start()
            }
        }
    }

    fun cancel() {
        synchronized(lock) {
            pending = null
            activeJob?.cancel()
            activeJob = null
        }
    }
}
