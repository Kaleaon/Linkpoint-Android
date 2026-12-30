package app.linkpoint.core.tools

import java.util.UUID

/** Supported beat intervals for beat-locked dance transitions. */
enum class DanceBarInterval(val beats: Int) {
    BEATS_4(4),
    BEATS_8(8),
    BEATS_16(16),
    BEATS_32(32),
    ;

    val barCount: Int
        get() = (beats / 4).coerceAtLeast(1)

    companion object {
        fun fromBeats(beats: Int): DanceBarInterval = entries.firstOrNull { it.beats == beats } ?: BEATS_8
    }
}

/** Single queued dance animation inside the Dance Deck. */
data class DanceQueueItem(
    val itemId: UUID,
    val assetId: UUID,
    val name: String,
)

/** Immutable UI/runtime snapshot of the Dance Deck. */
data class DanceDeckState(
    val queue: List<DanceQueueItem> = emptyList(),
    val activeIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val barInterval: DanceBarInterval = DanceBarInterval.BEATS_8,
    val beatsElapsedInCycle: Int = 0,
    val activePlayingAssetId: UUID? = null,
    val activePlayingName: String? = null,
) {
    val isActivelyTrackingBeats: Boolean
        get() = isPlaying && !isPaused

    val beatsRemainingUntilSwitch: Int
        get() = if (!isPlaying || queue.size <= 1) {
            0
        } else {
            (barInterval.beats - beatsElapsedInCycle).coerceIn(1, barInterval.beats)
        }
}

/** Result of a Dance Deck state mutation or beat tick, including `AgentAnimation` deltas. */
data class DanceTransition(
    val state: DanceDeckState,
    val animationUpdates: List<Pair<UUID, Boolean>> = emptyList(),
    val switchedDance: Boolean = false,
)

/**
 * Pure-Kotlin beat-locked Dance Deck state machine.
 *
 * Manages a queue of dance animations, bar-locked beat transitions (4, 8, 16, or 32 beats),
 * play/pause/resume transport, and synchronized dance jumps for group sessions.
 */
class DanceDeckController {
    private var state = DanceDeckState()

    fun currentState(): DanceDeckState = state

    fun addDance(item: DanceQueueItem): DanceTransition {
        if (state.queue.any { it.assetId == item.assetId }) {
            return DanceTransition(state = state)
        }
        val updatedQueue = state.queue + item
        state = state.copy(queue = updatedQueue)
        return DanceTransition(state = state)
    }

    fun removeDance(assetId: UUID): DanceTransition {
        val currentQueue = state.queue
        val removeIdx = currentQueue.indexOfFirst { it.assetId == assetId }
        if (removeIdx < 0) return DanceTransition(state = state)

        val updatedQueue = currentQueue.filterNot { it.assetId == assetId }
        val updates = mutableListOf<Pair<UUID, Boolean>>()
        val wasPlayingRemoved = state.activePlayingAssetId == assetId

        if (wasPlayingRemoved) {
            updates += assetId to false
        }

        if (updatedQueue.isEmpty()) {
            state = state.copy(
                queue = emptyList(),
                activeIndex = -1,
                isPlaying = false,
                isPaused = false,
                beatsElapsedInCycle = 0,
                activePlayingAssetId = null,
                activePlayingName = null,
            )
            return DanceTransition(state = state, animationUpdates = updates, switchedDance = wasPlayingRemoved)
        }

        val newActiveIndex = when {
            state.activeIndex < 0 -> -1
            removeIdx < state.activeIndex -> state.activeIndex - 1
            removeIdx == state.activeIndex -> removeIdx.coerceAtMost(updatedQueue.lastIndex)
            else -> state.activeIndex
        }

        if (wasPlayingRemoved && state.isPlaying && !state.isPaused && newActiveIndex in updatedQueue.indices) {
            val next = updatedQueue[newActiveIndex]
            updates += next.assetId to true
            state = state.copy(
                queue = updatedQueue,
                activeIndex = newActiveIndex,
                beatsElapsedInCycle = 0,
                activePlayingAssetId = next.assetId,
                activePlayingName = next.name,
            )
        } else {
            state = state.copy(
                queue = updatedQueue,
                activeIndex = newActiveIndex,
                activePlayingAssetId = if (wasPlayingRemoved) null else state.activePlayingAssetId,
                activePlayingName = if (wasPlayingRemoved) null else state.activePlayingName,
            )
        }
        return DanceTransition(state = state, animationUpdates = updates, switchedDance = wasPlayingRemoved)
    }

    fun moveDance(fromIndex: Int, toIndex: Int): DanceTransition {
        val current = state.queue
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) {
            return DanceTransition(state = state)
        }
        val activeAsset = state.activePlayingAssetId
        val mutable = current.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        val newActiveIndex = if (activeAsset != null) {
            mutable.indexOfFirst { it.assetId == activeAsset }
        } else {
            state.activeIndex
        }
        state = state.copy(queue = mutable, activeIndex = newActiveIndex)
        return DanceTransition(state = state)
    }

    fun setBarInterval(interval: DanceBarInterval): DanceTransition {
        val clampedElapsed = state.beatsElapsedInCycle % interval.beats
        state = state.copy(barInterval = interval, beatsElapsedInCycle = clampedElapsed)
        return DanceTransition(state = state)
    }

    fun start(): DanceTransition {
        if (state.queue.isEmpty()) {
            state = state.copy(isPlaying = true, isPaused = false, beatsElapsedInCycle = 0)
            return DanceTransition(state = state)
        }
        val targetIndex = if (state.activeIndex in state.queue.indices) state.activeIndex else 0
        val target = state.queue[targetIndex]
        val updates = mutableListOf<Pair<UUID, Boolean>>()
        val previous = state.activePlayingAssetId
        if (previous != null && previous != target.assetId) {
            updates += previous to false
        }
        if (previous != target.assetId) {
            updates += target.assetId to true
        }
        state = state.copy(
            activeIndex = targetIndex,
            isPlaying = true,
            isPaused = false,
            beatsElapsedInCycle = 0,
            activePlayingAssetId = target.assetId,
            activePlayingName = target.name,
        )
        return DanceTransition(state = state, animationUpdates = updates, switchedDance = previous != target.assetId)
    }

    fun pause(): DanceTransition {
        if (!state.isPlaying || state.isPaused) return DanceTransition(state = state)
        state = state.copy(isPaused = true)
        return DanceTransition(state = state)
    }

    fun resume(): DanceTransition {
        if (!state.isPlaying) return start()
        if (!state.isPaused) return DanceTransition(state = state)
        state = state.copy(isPaused = false)
        return DanceTransition(state = state)
    }

    fun stop(): DanceTransition {
        val updates = mutableListOf<Pair<UUID, Boolean>>()
        state.activePlayingAssetId?.let { updates += it to false }
        state = state.copy(
            isPlaying = false,
            isPaused = false,
            beatsElapsedInCycle = 0,
            activePlayingAssetId = null,
            activePlayingName = null,
        )
        return DanceTransition(state = state, animationUpdates = updates, switchedDance = updates.isNotEmpty())
    }

    /**
     * Deterministically resets the Dance Deck to its empty default state, clearing the queue,
     * playback flags, active animation fields, bar interval, and beat counters.
     */
    fun reset(): DanceTransition {
        val updates = mutableListOf<Pair<UUID, Boolean>>()
        state.activePlayingAssetId?.let { updates += it to false }
        state = DanceDeckState()
        return DanceTransition(state = state, animationUpdates = updates, switchedDance = updates.isNotEmpty())
    }

    fun selectDanceNow(assetId: UUID): DanceTransition {
        val idx = state.queue.indexOfFirst { it.assetId == assetId }
        if (idx < 0) return DanceTransition(state = state)
        val target = state.queue[idx]
        val updates = mutableListOf<Pair<UUID, Boolean>>()
        val previous = state.activePlayingAssetId
        if (previous != null && previous != target.assetId) {
            updates += previous to false
        }
        if (previous != target.assetId) {
            updates += target.assetId to true
        }
        state = state.copy(
            activeIndex = idx,
            isPlaying = true,
            isPaused = false,
            beatsElapsedInCycle = 0,
            activePlayingAssetId = target.assetId,
            activePlayingName = target.name,
        )
        return DanceTransition(state = state, animationUpdates = updates, switchedDance = previous != target.assetId)
    }

    /**
     * Advances beat-locked dance cycling by one beat tick.
     * Transitions cleanly on the configured [DanceBarInterval] boundary.
     */
    fun onBeatTick(): DanceTransition {
        if (!state.isPlaying || state.isPaused || state.queue.isEmpty()) {
            return DanceTransition(state = state)
        }

        // If playing was enabled before a dance was active, start index 0 on the next beat.
        if (state.activePlayingAssetId == null || state.activeIndex !in state.queue.indices) {
            return start()
        }

        val nextElapsed = state.beatsElapsedInCycle + 1
        if (nextElapsed < state.barInterval.beats) {
            state = state.copy(beatsElapsedInCycle = nextElapsed)
            return DanceTransition(state = state)
        }

        // Reached the target bar boundary -> advance to next queued dance.
        if (state.queue.size <= 1) {
            state = state.copy(beatsElapsedInCycle = 0)
            return DanceTransition(state = state)
        }

        val nextIndex = (state.activeIndex + 1) % state.queue.size
        val next = state.queue[nextIndex]
        val previous = state.activePlayingAssetId
        val updates = mutableListOf<Pair<UUID, Boolean>>()
        if (previous != null && previous != next.assetId) {
            updates += previous to false
        }
        if (previous != next.assetId) {
            updates += next.assetId to true
        }
        state = state.copy(
            activeIndex = nextIndex,
            beatsElapsedInCycle = 0,
            activePlayingAssetId = next.assetId,
            activePlayingName = next.name,
        )
        return DanceTransition(state = state, animationUpdates = updates, switchedDance = previous != next.assetId)
    }

    /**
     * Applies a group-synchronized dance transition from a [SyncedGroupDanceCoordinator].
     *
     * Prefers matching [targetAssetId] in the local queue; falls back to wrapping [targetIndex]
     * against the local queue so partners with different dance libraries still switch on the same beat.
     */
    fun applySyncedTransition(
        targetAssetId: UUID?,
        targetIndex: Int,
        interval: DanceBarInterval,
    ): DanceTransition {
        if (state.queue.isEmpty()) {
            state = state.copy(barInterval = interval, beatsElapsedInCycle = 0)
            return DanceTransition(state = state)
        }
        val matchedIndex = targetAssetId?.let { id ->
            state.queue.indexOfFirst { it.assetId == id }.takeIf { it >= 0 }
        } ?: ((targetIndex % state.queue.size) + state.queue.size) % state.queue.size

        val target = state.queue[matchedIndex]
        val previous = state.activePlayingAssetId
        val updates = mutableListOf<Pair<UUID, Boolean>>()
        if (previous != null && previous != target.assetId) {
            updates += previous to false
        }
        if (previous != target.assetId) {
            updates += target.assetId to true
        }
        state = state.copy(
            activeIndex = matchedIndex,
            isPlaying = true,
            isPaused = false,
            barInterval = interval,
            beatsElapsedInCycle = 0,
            activePlayingAssetId = target.assetId,
            activePlayingName = target.name,
        )
        return DanceTransition(state = state, animationUpdates = updates, switchedDance = previous != target.assetId)
    }
}
