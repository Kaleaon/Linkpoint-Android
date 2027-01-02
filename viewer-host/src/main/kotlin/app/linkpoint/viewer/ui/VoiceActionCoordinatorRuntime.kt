package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.voice.VoiceActionResult
import app.linkpoint.core.voice.VoiceFailure
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Independent concurrency groups for network-backed voice actions so overlapping signaling
 * requests are blocked within a group while unrelated controls remain responsive.
 *
 * Local-only audio toggles (`setMicrophoneMuted`, `setPeerMuted`) intentionally bypass this
 * coordinator so they are never blocked by network signaling busy state.
 */
enum class VoiceActionGroup {
    CALL_SIGNALING,
    CHANNEL_SWITCH_OR_REJOIN,
    MODERATION,
}

/**
 * Snapshot of an action group's [AsyncActionFeedback] along with an optional [scopeKey]
 * (e.g. `"im:<uuid>"`, `"group:<uuid>"`, `"incoming"`) so surfaces sharing the
 * [VoiceActionGroup.CALL_SIGNALING] lock can render scoped banners without leaking errors
 * into unrelated chat threads.
 */
data class VoiceActionGroupState(
    val feedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    val scopeKey: String? = null,
    val lastFailure: VoiceFailure? = null,
) {
    val isBusy: Boolean get() = feedback is AsyncActionFeedback.Running

    fun feedbackForScope(expectedScopeKey: String?): AsyncActionFeedback = when {
        expectedScopeKey == null -> feedback
        scopeKey == expectedScopeKey -> feedback
        else -> AsyncActionFeedback.Idle
    }
}

/**
 * Shared coordinator for voice call signaling, channel switching / microphone rejoin, and
 * spatial voice moderation across [VoiceCockpitPill], [VoiceControlsSheet], [ChatVoiceBar],
 * [IncomingVoiceCallBanner], [ChatScreen], and [WorldScreen].
 */
class VoiceActionCoordinator {
    private val lock = Any()
    private val inFlightGroups = mutableSetOf<VoiceActionGroup>()
    private var generation: Long = 0L

    private val states: Map<VoiceActionGroup, MutableStateFlow<VoiceActionGroupState>> =
        VoiceActionGroup.entries.associateWith { MutableStateFlow(VoiceActionGroupState()) }

    val callState: StateFlow<VoiceActionGroupState> =
        states.getValue(VoiceActionGroup.CALL_SIGNALING).asStateFlow()

    val channelState: StateFlow<VoiceActionGroupState> =
        states.getValue(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN).asStateFlow()

    val moderationState: StateFlow<VoiceActionGroupState> =
        states.getValue(VoiceActionGroup.MODERATION).asStateFlow()

    fun stateFor(group: VoiceActionGroup): StateFlow<VoiceActionGroupState> = states.getValue(group).asStateFlow()

    fun isBusy(group: VoiceActionGroup): Boolean = synchronized(lock) {
        group in inFlightGroups
    }

    /** Dismiss a non-running feedback banner for [group] (optionally restricted to [scopeKey]). */
    fun dismiss(group: VoiceActionGroup, scopeKey: String? = null) {
        val flow = states.getValue(group)
        synchronized(lock) {
            if (group in inFlightGroups) return
            val current = flow.value
            if (scopeKey == null || current.scopeKey == scopeKey) {
                flow.value = VoiceActionGroupState()
            }
        }
    }

    /**
     * Clears all group states and busy locks on session teardown, disconnect, grid switch, or
     * cache clear. In-flight actions started before this call are ignored when they later finish.
     */
    fun reset() {
        synchronized(lock) {
            generation += 1L
            inFlightGroups.clear()
            for (flow in states.values) {
                flow.value = VoiceActionGroupState()
            }
        }
    }

    /**
     * Synchronously acquires the busy lock for [group] and launches [action] in [scope].
     *
     * Returns `null` without launching if an action in [group] is already in flight, ensuring
     * rapid repeated taps on the same frame issue at most one signaling request.
     */
    fun tryLaunch(
        scope: CoroutineScope,
        group: VoiceActionGroup,
        runningLabel: String? = null,
        scopeKey: String? = null,
        formatFailure: (VoiceFailure) -> String,
        action: suspend () -> VoiceActionResult,
    ): Job? {
        val flow = states.getValue(group)
        val acquiredGeneration: Long? = synchronized(lock) {
            if (inFlightGroups.add(group)) {
                flow.value = VoiceActionGroupState(
                    feedback = AsyncActionFeedback.Running(runningLabel),
                    scopeKey = scopeKey,
                )
                generation
            } else {
                null
            }
        }
        if (acquiredGeneration == null) return null
        return try {
            scope.launch {
                executeAcquired(
                    group = group,
                    scopeKey = scopeKey,
                    expectedGeneration = acquiredGeneration,
                    formatFailure = formatFailure,
                    action = action,
                )
            }
        } catch (t: Throwable) {
            release(group, expectedGeneration = acquiredGeneration, resetToIdle = true)
            throw t
        }
    }

    /**
     * Suspending counterpart of [tryLaunch] for direct coroutine callers and tests.
     *
     * Returns `null` if [group] is already busy; otherwise returns the [VoiceActionResult].
     */
    suspend fun runAction(
        group: VoiceActionGroup,
        runningLabel: String? = null,
        scopeKey: String? = null,
        formatFailure: (VoiceFailure) -> String,
        action: suspend () -> VoiceActionResult,
    ): VoiceActionResult? {
        val flow = states.getValue(group)
        val acquiredGeneration: Long? = synchronized(lock) {
            if (inFlightGroups.add(group)) {
                flow.value = VoiceActionGroupState(
                    feedback = AsyncActionFeedback.Running(runningLabel),
                    scopeKey = scopeKey,
                )
                generation
            } else {
                null
            }
        }
        if (acquiredGeneration == null) return null
        return executeAcquired(
            group = group,
            scopeKey = scopeKey,
            expectedGeneration = acquiredGeneration,
            formatFailure = formatFailure,
            action = action,
        )
    }

    private suspend fun executeAcquired(
        group: VoiceActionGroup,
        scopeKey: String?,
        expectedGeneration: Long,
        formatFailure: (VoiceFailure) -> String,
        action: suspend () -> VoiceActionResult,
    ): VoiceActionResult = try {
        val result = action()
        when (result) {
            is VoiceActionResult.Success -> {
                updateStateIfCurrent(
                    group = group,
                    expectedGeneration = expectedGeneration,
                    state = VoiceActionGroupState(
                        feedback = AsyncActionFeedback.Idle,
                        scopeKey = scopeKey,
                    ),
                )
            }

            is VoiceActionResult.Failure -> {
                val message = formatFailure(result.reason)
                updateStateIfCurrent(
                    group = group,
                    expectedGeneration = expectedGeneration,
                    state = VoiceActionGroupState(
                        feedback = AsyncActionFeedback.Error(message),
                        scopeKey = scopeKey,
                        lastFailure = result.reason,
                    ),
                )
            }
        }
        result
    } catch (e: CancellationException) {
        updateStateIfCurrent(
            group = group,
            expectedGeneration = expectedGeneration,
            state = VoiceActionGroupState(),
        )
        throw e
    } catch (_: Exception) {
        val failure = VoiceFailure.SignalingError()
        val message = formatFailure(failure)
        updateStateIfCurrent(
            group = group,
            expectedGeneration = expectedGeneration,
            state = VoiceActionGroupState(
                feedback = AsyncActionFeedback.Error(message),
                scopeKey = scopeKey,
                lastFailure = failure,
            ),
        )
        VoiceActionResult.Failure(failure)
    } finally {
        release(group, expectedGeneration = expectedGeneration, resetToIdle = false)
    }

    private fun updateStateIfCurrent(
        group: VoiceActionGroup,
        expectedGeneration: Long,
        state: VoiceActionGroupState,
    ) {
        synchronized(lock) {
            if (generation == expectedGeneration) {
                states.getValue(group).value = state
            }
        }
    }

    private fun release(
        group: VoiceActionGroup,
        expectedGeneration: Long,
        resetToIdle: Boolean,
    ) {
        synchronized(lock) {
            if (generation != expectedGeneration) return
            val _ = inFlightGroups.remove(group)
            if (resetToIdle) {
                states.getValue(group).value = VoiceActionGroupState()
            }
        }
    }
}

/**
 * Formats a typed [VoiceFailure] into a localized, actionable message stating what failed
 * and how the resident can recover, falling back to [fallbackMessage] when no more specific
 * cause applies.
 */
fun formatVoiceFailure(
    context: Context,
    failure: VoiceFailure,
    fallbackMessage: String,
    isCallAction: Boolean = false,
): String = when (failure) {
    is VoiceFailure.MissingCapability -> when (failure.capability) {
        "ChatSessionRequest" -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_MISSING_CALL_CAPABILITY))
        "SpatialVoiceModerationRequest" -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_MISSING_MODERATION_CAPABILITY))
        else -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_MISSING_VOICE_CAPABILITY))
    }

    is VoiceFailure.SignalingError -> {
        val code = failure.httpCode
        if (code != null) {
            context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_SIGNALING_HTTP), code)
        } else {
            context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_SIGNALING_NETWORK))
        }
    }

    is VoiceFailure.NoActiveSession -> {
        if (isCallAction) {
            context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_NO_ACTIVE_CALL))
        } else {
            context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_NO_ACTIVE_SESSION))
        }
    }

    is VoiceFailure.MissingVoiceEngine -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_MISSING_ENGINE))

    is VoiceFailure.ListenOnlyFallback -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_LISTEN_ONLY_FALLBACK))

    is VoiceFailure.RlvaRestricted -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ERROR_RLVA_RESTRICTED))
}.ifBlank { fallbackMessage }
