package app.linkpoint.viewer

import app.linkpoint.core.net.NetworkMonitor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * Bounded exponential backoff with randomized jitter (3s base, doubling up to 60s, +/-20% jitter
 * across 10 attempts) and immediate wake on connectivity restoration or network handover.
 */
internal object ReconnectBackoff {
    const val MAX_ATTEMPTS = 10
    const val BASE_DELAY_MS = 3_000L
    const val MAX_DELAY_MS = 60_000L
    const val JITTER_FRACTION = 0.20

    fun computeDelayMs(attempt: Int, randomUnit: Double = Random.nextDouble()): Long {
        val safeAttempt = attempt.coerceIn(0, 20)
        val raw = BASE_DELAY_MS * (1L shl safeAttempt)
        val capped = raw.coerceAtMost(MAX_DELAY_MS)
        val clampedUnit = randomUnit.coerceIn(0.0, 1.0)
        val factor = (1.0 - JITTER_FRACTION) + (2.0 * JITTER_FRACTION * clampedUnit)
        return (capped * factor).toLong().coerceAtLeast(1L)
    }

    /**
     * Suspends for up to [delayMs], returning early if [wakeSignal] emits or
     * [networkMonitor.networkGeneration] advances while online.
     *
     * @return `true` if woken early by connectivity recovery/handover, `false` if the delay elapsed.
     */
    suspend fun awaitBackoffOrWake(
        delayMs: Long,
        networkMonitor: NetworkMonitor,
        wakeSignal: Flow<Unit>,
    ): Boolean {
        if (delayMs <= 0L) return false
        val startGen = networkMonitor.networkGeneration.value
        val woken = withTimeoutOrNull(delayMs) {
            merge(
                wakeSignal,
                networkMonitor.networkGeneration
                    .filter { it > startGen && networkMonitor.isOnline.value }
                    .map { Unit },
            ).first()
            true
        }
        return woken == true
    }
}
