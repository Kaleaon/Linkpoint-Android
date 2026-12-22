package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive

internal const val METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS =
    CellularDataSaverPolicy.DEFAULT_FOREGROUND_POLL_INTERVAL_MS
internal const val METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS =
    CellularDataSaverPolicy.DEFAULT_BACKGROUND_POLL_INTERVAL_MS

private data class MeteredTrafficPollState(
    val isMetered: Boolean,
    val isSessionActive: Boolean,
    val isForeground: Boolean,
    val pollIntervalMs: Long?,
)

/**
 * Event-driven scheduler for periodic metered [MeteredSessionTrafficTracker] sampling.
 * Suspends with zero wakeups when unmetered, disconnected, or backgrounded without a cellular
 * data budget. Samples once on every metered state transition so cumulative byte deltas stay
 * accurate when entering background, returning to foreground, or disconnecting.
 */
internal suspend fun runMeteredTrafficPollingScheduler(
    isMetered: StateFlow<Boolean>,
    connectionState: StateFlow<ConnectionState>,
    appInForeground: StateFlow<Boolean>,
    budgetMb: StateFlow<Int>,
    foregroundIntervalMs: Long = METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS,
    backgroundIntervalMs: Long = METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS,
    onSample: () -> Unit,
) {
    combine(
        isMetered,
        connectionState,
        appInForeground,
        budgetMb,
    ) { metered, connState, foreground, budget ->
        val sessionActive = isEffectiveSessionActive(connState)
        MeteredTrafficPollState(
            isMetered = metered,
            isSessionActive = sessionActive,
            isForeground = foreground,
            pollIntervalMs = CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = metered,
                isSessionActive = sessionActive,
                isForeground = foreground,
                budgetMb = budget,
                foregroundIntervalMs = foregroundIntervalMs,
                backgroundIntervalMs = backgroundIntervalMs,
            ),
        )
    }
        .distinctUntilChanged()
        .collectLatest { state ->
            if (!state.isMetered) return@collectLatest
            onSample()
            val intervalMs = state.pollIntervalMs ?: return@collectLatest
            while (currentCoroutineContext().isActive) {
                delay(intervalMs)
                onSample()
            }
        }
}
