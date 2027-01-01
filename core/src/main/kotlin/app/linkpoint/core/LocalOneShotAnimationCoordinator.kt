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
 * Auto-stop only explicitly viewer-started non-looping clips, acknowledged by the next
 * complete, sequenced self AvatarAnimation packet. Incomplete packets, missing sequence IDs,
 * and unrequested sequence changes fail closed even when external animation sources are active.
 */
internal class LocalOneShotAnimationCoordinator(
    private val scope: CoroutineScope,
    private val resolveAnim: suspend (UUID) -> KeyframeAnim?,
    private val isBuiltInAnimation: (UUID) -> Boolean = AvatarAnimations::isBuiltIn,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {
    private data class Authorization(
        val previousSequence: Int?,
        val stop: (UUID) -> Unit,
    )

    private class TrackedEntry(
        val sequenceId: Int,
        val authorization: Authorization,
        var stopSent: Boolean = false,
        var job: Job? = null,
    )

    private val lock = Any()
    private val reported = HashMap<UUID, Int>()
    private val pending = HashMap<UUID, Authorization>()
    private val tracked = HashMap<UUID, TrackedEntry>()

    /**
     * Serialize a local command with acknowledgement/expiry. Only explicit one-shot-eligible
     * starts may acquire authorization; ordinary AO/presence and explicit stops revoke it.
     * The callback must itself validate and use the captured simulator identity.
     */
    fun sendLocalCommands(
        updates: List<Pair<UUID, Boolean>>,
        autoStopOneShots: Boolean,
        send: () -> Boolean,
        stop: (UUID) -> Unit,
    ) {
        synchronized(lock) {
            val candidates = HashMap<UUID, Authorization>()
            for ((id, start) in updates.toMap()) {
                val previous = reported[id]
                val old = tracked.remove(id)
                old?.job?.cancel()
                val oldPending = pending.remove(id)
                if (oldPending == null && autoStopOneShots && start && id != Messages.NULL_UUID && !isBuiltInAnimation(id) &&
                    (previous == null || (old != null && old.sequenceId == previous && !old.stopSent))
                ) {
                    candidates[id] = Authorization(previousSequence = previous, stop = stop)
                }
            }
            if (send()) pending.putAll(candidates)
        }
    }

    /** Only the next complete, sequenced acknowledgement can consume a local authorization. */
    fun onLocalAnimationsUpdated(
        animationSequences: List<Pair<UUID, Int>>,
        packetValid: Boolean,
        packetCurrent: () -> Boolean = { true },
    ) {
        val incoming = HashMap<UUID, Int>(animationSequences.size)
        for ((id, seqId) in animationSequences) {
            if (id == Messages.NULL_UUID || isBuiltInAnimation(id)) continue
            val prev = incoming[id]
            if (prev == null || seqId > prev) incoming[id] = seqId
        }

        synchronized(lock) {
            if (!packetCurrent()) return
            reported.clear()
            reported.putAll(incoming)
            if (!packetValid) {
                pending.clear()
                tracked.values.forEach { it.job?.cancel() }
                tracked.clear()
                return
            }

            val iter = tracked.entries.iterator()
            while (iter.hasNext()) {
                val (id, entry) = iter.next()
                if (incoming[id] != entry.sequenceId) {
                    entry.job?.cancel()
                    iter.remove()
                }
            }

            // Consume every pending local start on this acknowledgement, including
            // missing/unchanged IDs. A later unrelated scripted start cannot claim it.
            val acknowledgements = pending.toMap()
            pending.clear()
            for ((id, authorization) in acknowledgements) {
                val seqId = incoming[id] ?: continue
                val previous = authorization.previousSequence
                if (previous != null && seqId <= previous) continue
                val entry = TrackedEntry(sequenceId = seqId, authorization = authorization)
                val job = createStopJobLocked(id, entry)
                entry.job = job
                tracked[id] = entry
                val _ = job.start()
            }
        }
    }

    /** Cancel all pending timers and authorizations without sending stop packets. */
    fun reset(onReset: () -> Unit = {}) {
        synchronized(lock) {
            pending.clear()
            reported.clear()
            tracked.values.forEach { it.job?.cancel() }
            tracked.clear()
            onReset()
        }
    }

    internal fun activePendingTimerCountForTest(): Int = synchronized(lock) {
        tracked.values.count { it.job?.isActive == true }
    }

    private fun createStopJobLocked(animId: UUID, expected: TrackedEntry): Job = scope.launch(start = CoroutineStart.LAZY) {
        val anim = try {
            resolveAnim(animId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (anim == null || anim.loop) {
            clearJobIfCurrent(animId, expected)
            return@launch
        }
        val safeDurSec = anim.safeDuration()
        if (safeDurSec <= 0f) {
            clearJobIfCurrent(animId, expected)
            return@launch
        }
        val delayMs = (safeDurSec.toDouble() * 1000.0).roundToLong().coerceAtLeast(1L)
        delayFn(delayMs)

        synchronized(lock) {
            // Object identity prevents ABA if an old timer survives cancellation and
            // the same UUID/sequence is removed then freshly authorized.
            if (tracked[animId] !== expected || expected.stopSent || reported[animId] != expected.sequenceId) {
                return@synchronized
            }
            expected.stopSent = true
            expected.job = null
            // Linearize dispatch with reset, new acknowledgement, or explicit commands.
            expected.authorization.stop(animId)
        }
    }

    private fun clearJobIfCurrent(animId: UUID, expected: TrackedEntry) {
        synchronized(lock) {
            if (tracked[animId] === expected) expected.job = null
        }
    }
}
