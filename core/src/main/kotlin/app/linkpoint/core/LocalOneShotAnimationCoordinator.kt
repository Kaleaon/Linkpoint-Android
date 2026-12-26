package app.linkpoint.core

import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.KeyframeAnim
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToLong

/**
 * Session-owned lifecycle coordinator that automatically stops finished non-looping (one-shot)
 * local avatar animations on the simulator.
 *
 * Tracks active `(UUID, AnimSequenceID)` pairs reported in `Incoming.AvatarAnimation` for the
 * local avatar, resolves clip metadata through the shared [app.linkpoint.core.scene.AnimFetcher],
 * schedules a coroutine timer for `!anim.loop` clips with a positive [KeyframeAnim.safeDuration],
 * and invokes [onStopAnimation] at most once per `(UUID, AnimSequenceID)` when playback finishes.
 */
internal class LocalOneShotAnimationCoordinator(
    private val scope: CoroutineScope,
    private val resolveAnim: suspend (UUID) -> KeyframeAnim?,
    private val onStopAnimation: (UUID) -> Unit,
    private val isBuiltInAnimation: (UUID) -> Boolean = AvatarAnimations::isBuiltIn,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {
    private data class TrackedEntry(
        val sequenceId: Int,
        var stopSent: Boolean = false,
        var job: Job? = null,
    )

    private val lock = Any()
    private val tracked = HashMap<UUID, TrackedEntry>()
    private var generation: Long = 0L

    /**
     * Reconcile the coordinator against the latest local avatar `(UUID, AnimSequenceID)` list from
     * `Incoming.AvatarAnimation`.
     */
    fun onLocalAnimationsUpdated(animationSequences: List<Pair<UUID, Int>>) {
        val incoming = HashMap<UUID, Int>(animationSequences.size)
        for ((id, seqId) in animationSequences) {
            if (id == Messages.NULL_UUID || isBuiltInAnimation(id)) continue
            val prev = incoming[id]
            if (prev == null || seqId > prev) {
                incoming[id] = seqId
            }
        }

        val jobsToCancel = mutableListOf<Job>()
        val jobsToStart = mutableListOf<Job>()

        synchronized(lock) {
            val currentGen = generation
            val iter = tracked.entries.iterator()
            while (iter.hasNext()) {
                val (id, entry) = iter.next()
                if (id !in incoming) {
                    entry.job?.let(jobsToCancel::add)
                    iter.remove()
                }
            }

            for ((id, seqId) in incoming) {
                val existing = tracked[id]
                if (existing == null) {
                    val entry = TrackedEntry(sequenceId = seqId)
                    val job = createStopJobLocked(id, seqId, currentGen)
                    entry.job = job
                    tracked[id] = entry
                    jobsToStart.add(job)
                } else if (seqId > existing.sequenceId) {
                    existing.job?.let(jobsToCancel::add)
                    val entry = TrackedEntry(sequenceId = seqId)
                    val job = createStopJobLocked(id, seqId, currentGen)
                    entry.job = job
                    tracked[id] = entry
                    jobsToStart.add(job)
                }
            }
        }

        for (job in jobsToCancel) {
            job.cancel()
        }
        for (job in jobsToStart) {
            val _ = job.start()
        }
    }

    /**
     * Cancel all pending timers and clear tracked animation state (e.g. on disconnect, logout,
     * or region transition) without sending stop packets.
     */
    fun reset() {
        val jobsToCancel = synchronized(lock) {
            generation += 1L
            val jobs = tracked.values.mapNotNull { it.job }
            tracked.clear()
            jobs
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun activePendingTimerCountForTest(): Int = synchronized(lock) {
        tracked.values.count { it.job?.isActive == true }
    }

    private fun createStopJobLocked(animId: UUID, seqId: Int, expectedGen: Long): Job = scope.launch(start = CoroutineStart.LAZY) {
        val anim = try {
            resolveAnim(animId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (anim == null || anim.loop) {
            clearJobIfCurrent(animId, seqId, expectedGen)
            return@launch
        }
        val safeDurSec = anim.safeDuration()
        if (safeDurSec <= 0f) {
            clearJobIfCurrent(animId, seqId, expectedGen)
            return@launch
        }
        val delayMs = (safeDurSec.toDouble() * 1000.0).roundToLong().coerceAtLeast(1L)
        delayFn(delayMs)

        val shouldStop = synchronized(lock) {
            if (generation != expectedGen) return@synchronized false
            val current = tracked[animId] ?: return@synchronized false
            if (current.sequenceId != seqId || current.stopSent) return@synchronized false
            current.stopSent = true
            current.job = null
            true
        }
        if (shouldStop) {
            onStopAnimation(animId)
        }
    }

    private fun clearJobIfCurrent(animId: UUID, seqId: Int, expectedGen: Long) {
        synchronized(lock) {
            if (generation != expectedGen) return
            val current = tracked[animId] ?: return
            if (current.sequenceId == seqId) {
                current.job = null
            }
        }
    }
}
