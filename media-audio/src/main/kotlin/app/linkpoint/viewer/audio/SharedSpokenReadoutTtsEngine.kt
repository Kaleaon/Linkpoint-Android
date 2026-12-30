package app.linkpoint.viewer.audio

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates a single rebindable [SpokenReadoutTtsEngine] across multiple isolated client handles
 * (such as [SpokenReadoutCoordinator] and [DocumentAudioReaderController]).
 *
 * - Each client receives an isolated handle via [createClient] whose [SpokenReadoutTtsEngine.stop]
 *   and [SpokenReadoutTtsEngine.stopUtterance] calls are scoped strictly to that client's active
 *   utterance so one controller cannot stop or clear callbacks belonging to another controller.
 * - Soft [SpokenReadoutTtsEngine.unbind] releases the underlying service binding only when no
 *   client is actively speaking or initializing, and notifies all registered clients via their
 *   unbound listeners so their cached engine status resets to
 *   [SpokenReadoutEngineStatus.UNINITIALIZED] for clean re-initialization on the next playback
 *   request.
 * - Client handle [SpokenReadoutTtsEngine.shutdown] releases only that client's handle without
 *   terminally shutting down the shared delegate; host teardown invokes [shutdown] once after all
 *   controllers have released their handles.
 */
class SharedSpokenReadoutTtsEngine(
    val delegate: SpokenReadoutTtsEngine,
) {
    private val lock = Any()
    private val clients = LinkedHashSet<ClientHandle>()
    private var activeSpeakerClient: ClientHandle? = null
    private var activeUtteranceId: String? = null
    private var terminalShutdown = false

    val isShutDown: Boolean
        get() = synchronized(lock) { terminalShutdown }

    /** Creates an isolated [SpokenReadoutTtsEngine] handle backed by this shared engine. */
    fun createClient(): SpokenReadoutTtsEngine {
        val handle = ClientHandle()
        synchronized(lock) {
            if (!terminalShutdown) {
                val _ = clients.add(handle)
            } else {
                handle.markReleasedLocked()
            }
        }
        return handle
    }

    /**
     * Terminally shuts down the shared delegate engine once during host teardown. Idempotent.
     */
    fun shutdown() {
        val shouldShutdownDelegate: Boolean
        synchronized(lock) {
            if (terminalShutdown) return
            terminalShutdown = true
            shouldShutdownDelegate = true
            activeSpeakerClient = null
            activeUtteranceId = null
            for (client in clients) {
                client.markReleasedLocked()
            }
            clients.clear()
        }
        if (shouldShutdownDelegate) {
            delegate.shutdown()
        }
    }

    private fun clearActiveUtterance(
        client: ClientHandle,
        utteranceId: String,
    ) {
        synchronized(lock) {
            if (client.activeUtteranceId == utteranceId) {
                client.activeUtteranceId = null
            }
            if (activeSpeakerClient === client && activeUtteranceId == utteranceId) {
                activeSpeakerClient = null
                activeUtteranceId = null
            }
        }
    }

    private inner class ClientHandle : SpokenReadoutTtsEngine {
        var activeUtteranceId: String? = null
        var pendingInitCount: Int = 0
        private var clientReleased = false
        private var onUnboundListener: (() -> Unit)? = null

        fun markReleasedLocked() {
            clientReleased = true
            activeUtteranceId = null
            pendingInitCount = 0
            onUnboundListener = null
        }

        fun snapshotUnboundListenerLocked(): (() -> Unit)? = if (clientReleased) null else onUnboundListener

        override fun setOnUnboundListener(listener: (() -> Unit)?) {
            synchronized(lock) {
                if (terminalShutdown || clientReleased) {
                    onUnboundListener = null
                } else {
                    onUnboundListener = listener
                }
            }
        }

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            val blocked = synchronized(lock) {
                if (terminalShutdown || clientReleased) {
                    true
                } else {
                    pendingInitCount++
                    false
                }
            }
            if (blocked) {
                onReady(SpokenReadoutEngineStatus.UNAVAILABLE)
                return
            }

            val completed = AtomicBoolean(false)
            fun completeOnce() {
                if (!completed.compareAndSet(false, true)) return
                synchronized(lock) {
                    if (pendingInitCount > 0) {
                        pendingInitCount--
                    }
                }
            }

            val wrappedOnReady: (SpokenReadoutEngineStatus) -> Unit = { status ->
                completeOnce()
                onReady(status)
            }

            try {
                delegate.initialize(wrappedOnReady)
            } catch (t: Throwable) {
                completeOnce()
                throw t
            }
        }

        override fun isLanguageAvailable(localeTag: String): Boolean {
            val blocked = synchronized(lock) { terminalShutdown || clientReleased }
            if (blocked) return false
            return delegate.isLanguageAvailable(localeTag)
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? {
            val blocked = synchronized(lock) { terminalShutdown || clientReleased }
            if (blocked) return null
            return delegate.refreshLocale(locale)
        }

        override fun speak(
            utteranceId: String,
            text: String,
            localeTag: String?,
            volume: Float,
            speechRate: Float,
            onDone: (String) -> Unit,
            onError: (String, Int) -> Unit,
        ): Boolean {
            synchronized(lock) {
                if (terminalShutdown || clientReleased) return false
                val previousSpeaker = activeSpeakerClient
                if (previousSpeaker != null && previousSpeaker !== this) {
                    previousSpeaker.activeUtteranceId = null
                }
                this.activeUtteranceId = utteranceId
                activeSpeakerClient = this
                this@SharedSpokenReadoutTtsEngine.activeUtteranceId = utteranceId
            }

            val wrappedOnDone: (String) -> Unit = { id ->
                clearActiveUtterance(client = this, utteranceId = id)
                onDone(id)
            }
            val wrappedOnError: (String, Int) -> Unit = { id, errorCode ->
                clearActiveUtterance(client = this, utteranceId = id)
                onError(id, errorCode)
            }

            val started = delegate.speak(
                utteranceId = utteranceId,
                text = text,
                localeTag = localeTag,
                volume = volume,
                speechRate = speechRate,
                onDone = wrappedOnDone,
                onError = wrappedOnError,
            )
            if (!started) {
                clearActiveUtterance(client = this, utteranceId = utteranceId)
            }
            return started
        }

        override fun stop() {
            val utteranceToStop = synchronized(lock) {
                val ownUtterance = this.activeUtteranceId ?: return
                this.activeUtteranceId = null
                if (activeSpeakerClient === this && this@SharedSpokenReadoutTtsEngine.activeUtteranceId == ownUtterance) {
                    activeSpeakerClient = null
                    this@SharedSpokenReadoutTtsEngine.activeUtteranceId = null
                    ownUtterance
                } else {
                    null
                }
            }
            if (utteranceToStop != null) {
                delegate.stopUtterance(utteranceToStop)
            }
        }

        override fun stopUtterance(utteranceId: String) {
            val shouldStopDelegate = synchronized(lock) {
                if (this.activeUtteranceId != utteranceId) return
                this.activeUtteranceId = null
                if (activeSpeakerClient === this && this@SharedSpokenReadoutTtsEngine.activeUtteranceId == utteranceId) {
                    activeSpeakerClient = null
                    this@SharedSpokenReadoutTtsEngine.activeUtteranceId = null
                    true
                } else {
                    false
                }
            }
            if (shouldStopDelegate) {
                delegate.stopUtterance(utteranceId)
            }
        }

        override fun unbind(): Boolean {
            val listeners: List<() -> Unit>
            synchronized(lock) {
                if (terminalShutdown || clientReleased) return false
                if (activeSpeakerClient != null || clients.any { it.activeUtteranceId != null || it.pendingInitCount > 0 }) {
                    return false
                }
                listeners = clients.mapNotNull { it.snapshotUnboundListenerLocked() }
            }
            val unbound = delegate.unbind()
            if (unbound) {
                for (listener in listeners) {
                    listener()
                }
            }
            return unbound
        }

        override fun shutdown() {
            val utteranceToStop = synchronized(lock) {
                if (clientReleased) return
                val ownUtterance = this.activeUtteranceId
                val wasActiveSpeaker = ownUtterance != null &&
                    activeSpeakerClient === this &&
                    this@SharedSpokenReadoutTtsEngine.activeUtteranceId == ownUtterance
                if (wasActiveSpeaker) {
                    activeSpeakerClient = null
                    this@SharedSpokenReadoutTtsEngine.activeUtteranceId = null
                }
                markReleasedLocked()
                val _ = clients.remove(this)
                if (wasActiveSpeaker) ownUtterance else null
            }
            if (utteranceToStop != null) {
                delegate.stopUtterance(utteranceToStop)
            }
        }
    }
}
