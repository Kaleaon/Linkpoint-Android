package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.scene.AvatarAppearanceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Coordinates local avatar hover-height synchronization across region handoffs,
 * capability settlement, and legacy non-SSA fallback so that:
 * - Region transitions (`enterSimulator`) and disconnects cancel any in-flight
 *   `hoverPreferencesJob` and invalidate stale continuations via [regionGeneration].
 * - Grid sync awaits [ViewerSession.awaitSettledCapabilities] for `AgentPreferences`
 *   before falling back to legacy UDP `AgentSetAppearance`.
 * - Legacy non-SSA fallback waits until self `AvatarAppearance` is populated rather
 *   than transmitting `VisualParams.defaultParams()` or `IMG_DEFAULT_AVATAR` on a
 *   cleared scene.
 */
internal class ViewerSessionHoverHeightSync(
    private val session: ViewerSession,
) {
    private val _regionGeneration = MutableStateFlow(0L)

    /** Monotonically incremented on every region transition start and disconnect. */
    val regionGeneration: StateFlow<Long> = _regionGeneration.asStateFlow()

    /** Cancel in-flight hover sync and clear stale hover override state when leaving a region. */
    fun onRegionTransitionStarting() {
        cancelAndResetHoverState()
    }

    /** Cancel in-flight hover sync and clear hover override state on session disconnect. */
    fun onDisconnected() {
        cancelAndResetHoverState()
    }

    /**
     * Immediately apply a quick hover-height adjustment (in meters, clamped to `[-2.00, +2.00]`)
     * to the local avatar in the scene and optionally sync it to the grid:
     * - When the `AgentPreferences` capability is advertised (once capabilities settle), posts
     *   `hover_height` verbatim to that capability URL without sending `AgentSetAppearance`.
     * - When `AgentPreferences` is absent after capabilities settle (legacy non-SSA region),
     *   sends `AgentSetAppearance` only once self appearance is populated, deferring until
     *   self appearance arrives so default shape/textures are never transmitted.
     */
    fun setLocalHoverHeight(zMeters: Float, syncToGrid: Boolean = true) {
        with(session) {
            val clamped = clampAvatarHoverZ(zMeters)
            synchronized(hoverOverrideLock) {
                localHoverHeightOverride = clamped
                localHoverHeightOverrideSetAtMs = hoverClockMs()
            }
            val myId = selfId ?: return
            scene.setAvatarHoverHeight(myId, clamped)
            if (!syncToGrid || _state.value != ConnectionState.CONNECTED) return
            val expectedCircuit = circuit ?: return
            val expectedGeneration = _regionGeneration.value

            val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                val selfJob = coroutineContext[Job]
                try {
                    syncHoverHeightToGrid(
                        myId = myId,
                        clamped = clamped,
                        expectedGeneration = expectedGeneration,
                        expectedCircuit = expectedCircuit,
                    )
                } finally {
                    synchronized(hoverOverrideLock) {
                        if (hoverPreferencesJob === selfJob) {
                            hoverPreferencesJob = null
                        }
                    }
                }
            }
            val (accepted, previousJob) = synchronized(hoverOverrideLock) {
                if (_regionGeneration.value != expectedGeneration ||
                    _state.value != ConnectionState.CONNECTED ||
                    circuit !== expectedCircuit
                ) {
                    false to null
                } else {
                    val prev = hoverPreferencesJob
                    hoverPreferencesJob = job
                    true to prev
                }
            }
            previousJob?.cancel()
            if (!accepted) {
                job.cancel()
                return
            }
            val _ = job.start()
        }
    }

    private fun cancelAndResetHoverState() {
        val jobToCancel = synchronized(session.hoverOverrideLock) {
            _regionGeneration.update { it + 1L }
            session.localHoverHeightOverride = null
            session.localHoverHeightOverrideSetAtMs = 0L
            session.hoverPreferencesJob.also { session.hoverPreferencesJob = null }
        }
        jobToCancel?.cancel()
        session._authoritativeSelfHoverHeight.value = null
    }

    private suspend fun syncHoverHeightToGrid(
        myId: UUID,
        clamped: Float,
        expectedGeneration: Long,
        expectedCircuit: Circuit,
    ) {
        if (!isStillCurrent(expectedGeneration, expectedCircuit)) return

        val caps = session.awaitSettledCapabilities(listOf("AgentPreferences"))
        if (!isStillCurrent(expectedGeneration, expectedCircuit)) return

        val capUrl = caps["AgentPreferences"]?.takeIf { it.isNotBlank() }
        if (capUrl != null) {
            val payload = Llsd.toXml(mapOf("hover_height" to clamped.toDouble())).toByteArray()
            try {
                val _ = session.http.post(
                    url = capUrl,
                    body = payload,
                    contentType = "application/llsd+xml",
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort AgentPreferences sync; local scene hover offset remains active.
            }
            return
        }

        if (!isSelfAppearancePopulatedForLegacyHover(session.scene.avatarAppearance(myId))) {
            val populated = awaitPopulatedSelfAppearance(
                myId = myId,
                expectedGeneration = expectedGeneration,
                expectedCircuit = expectedCircuit,
            )
            if (!populated) return
        }

        if (!isStillCurrent(expectedGeneration, expectedCircuit)) return
        session.sendAgentSetAppearance()
    }

    private suspend fun awaitPopulatedSelfAppearance(
        myId: UUID,
        expectedGeneration: Long,
        expectedCircuit: Circuit,
    ): Boolean {
        val ready = combine(
            session.scene.observeAvatarAppearance(myId),
            session.state,
            _regionGeneration,
        ) { appearance, connState, generation ->
            when {
                connState != ConnectionState.CONNECTED ||
                    generation != expectedGeneration ||
                    session.circuit !== expectedCircuit -> false

                isSelfAppearancePopulatedForLegacyHover(appearance) -> true

                else -> null
            }
        }.first { it != null }
        return ready == true
    }

    private fun isStillCurrent(expectedGeneration: Long, expectedCircuit: Circuit): Boolean = session._state.value == ConnectionState.CONNECTED &&
        _regionGeneration.value == expectedGeneration &&
        session.circuit === expectedCircuit

    internal companion object {
        /**
         * Returns true only when [appearance] contains populated persisted visual params so
         * legacy `AgentSetAppearance` never transmits `VisualParams.defaultParams()` or
         * `IMG_DEFAULT_AVATAR` for a cleared or hover-only scene entry.
         */
        fun isSelfAppearancePopulatedForLegacyHover(appearance: AvatarAppearanceState?): Boolean = appearance != null && appearance.persistedVisualParams.isNotEmpty()
    }
}
