package app.linkpoint.core

import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Thread-safe tracker for the active legacy UDP appearance bake job, its forced-rebake /
 * wearable-save metadata, and any unsolicited legacy sync deferred while a wearable-save bake
 * is in flight.
 */
internal class LegacyBakeTracker {
    /** Metadata recorded while a tracked legacy UDP bake job is active. */
    class ActiveBakeContext(
        val job: Job,
        val forcedRebakeIndices: Set<Int>,
        val isWearableSave: Boolean,
        val visualParamsOverride: ByteArray? = null,
        val parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
        val bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
        val successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
        val persistedAfterUpload: Boolean = false,
        val terminalState: Deferred<AppearanceSyncState?> = CompletableDeferred(null),
    )

    /** Unsolicited legacy sync deferred until an active wearable-save bake completes. */
    data class DeferredLegacySync(
        val isRebake: Boolean,
        val forcedRebakeIndices: Set<Int>,
    )

    /** Atomic scheduling outcome returned by [scheduleOrDefer]. */
    sealed interface ScheduleOutcome {
        /** An active wearable-save bake is running; this unsolicited sync was queued for after it finishes. */
        data object Deferred : ScheduleOutcome

        /** No wearables are worn and no forced upload is needed; cancel [previousJob] and send plain appearance. */
        data class EmptyFastPath(val previousJob: Job?) : ScheduleOutcome

        /** Cancel [previousJob] (if any) and start [newJob]. */
        data class Start(val previousJob: Job?, val newJob: Job) : ScheduleOutcome
    }

    /** Outcome returned by [complete] when a tracked legacy bake finishes or is cancelled. */
    data class CompletionResult(
        val clearedSelf: Boolean,
        val hasOtherActiveBake: Boolean,
        val deferredSync: DeferredLegacySync?,
    )

    private val lock = Any()
    private var active: ActiveBakeContext? = null
    private var deferredRebake: Boolean = false
    private var deferredForcedIndices: LinkedHashSet<Int>? = null

    /** Returns the currently tracked legacy bake job, or `null` if none is active. */
    fun currentJob(): Job? = synchronized(lock) { active?.job }

    /** Returns the currently tracked legacy bake metadata, or `null` if none is active. */
    fun currentContext(): ActiveBakeContext? = synchronized(lock) { active }

    /**
     * Atomically evaluate a legacy sync request against any active bake, either deferring it
     * behind an in-flight wearable save, merging active forced layer indices into a replacement
     * bake, or taking the empty-wearables fast path.
     */
    fun scheduleOrDefer(
        isRebake: Boolean,
        forcedRebakeIndices: Set<Int>,
        allowEmptyFastPath: Boolean,
        hasUploadCap: Boolean,
        hasPopulatedAppearance: Boolean = false,
        deferDuringWearableSave: Boolean = true,
        createBake: (effectiveForcedIndices: Set<Int>) -> ActiveBakeContext,
    ): ScheduleOutcome = synchronized(lock) {
        val current = active?.takeIf { !it.job.isCompleted && !it.job.isCancelled }
        if (current != null && current.isWearableSave && deferDuringWearableSave) {
            deferredRebake = deferredRebake || isRebake
            val bucket = deferredForcedIndices ?: LinkedHashSet<Int>().also { deferredForcedIndices = it }
            val _ = bucket.addAll(forcedRebakeIndices)
            return@synchronized ScheduleOutcome.Deferred
        }
        val effectiveForced = if (current != null && current.forcedRebakeIndices.isNotEmpty()) {
            LinkedHashSet<Int>(current.forcedRebakeIndices.size + forcedRebakeIndices.size).apply {
                val _ = addAll(current.forcedRebakeIndices)
                val _ = addAll(forcedRebakeIndices)
            }
        } else {
            forcedRebakeIndices
        }
        if (allowEmptyFastPath && hasPopulatedAppearance && (effectiveForced.isEmpty() || !hasUploadCap)) {
            val previous = active?.job
            active = null
            return@synchronized ScheduleOutcome.EmptyFastPath(previous)
        }
        val previous = active?.job
        val next = createBake(effectiveForced)
        active = next
        ScheduleOutcome.Start(previousJob = previous, newJob = next.job)
    }

    /**
     * Atomically install an explicit legacy bake context (such as a wearable save) and return any
     * superseded job so the caller can cancel it outside [lock].
     */
    fun installExplicit(context: ActiveBakeContext): Job? = synchronized(lock) {
        val previous = active?.job
        active = context
        if (context.isWearableSave) {
            deferredRebake = false
            deferredForcedIndices = null
        }
        previous
    }

    /**
     * Clear [selfJob] if it is still the active bake, returning any deferred unsolicited sync when
     * the bake finished without cancellation.
     */
    fun complete(selfJob: Job?, wasCancelled: Boolean): CompletionResult = synchronized(lock) {
        val clearedSelf = selfJob != null && active?.job === selfJob
        if (clearedSelf) {
            active = null
        }
        val deferred = if (clearedSelf && !wasCancelled && (deferredRebake || deferredForcedIndices != null)) {
            val sync = DeferredLegacySync(
                isRebake = deferredRebake,
                forcedRebakeIndices = deferredForcedIndices?.toSet().orEmpty(),
            )
            deferredRebake = false
            deferredForcedIndices = null
            sync
        } else {
            if (clearedSelf && wasCancelled) {
                deferredRebake = false
                deferredForcedIndices = null
            }
            null
        }
        CompletionResult(
            clearedSelf = clearedSelf,
            hasOtherActiveBake = active != null,
            deferredSync = deferred,
        )
    }

    /**
     * Clear any active legacy bake and discard any deferred unsolicited sync (used on disconnect,
     * region change, COF deferral, or explicit appearance save handoff).
     */
    fun clearAndTakeJob(): Job? = synchronized(lock) {
        val previous = active?.job
        active = null
        deferredRebake = false
        deferredForcedIndices = null
        previous
    }

    /**
     * Build a [CoroutineStart.LAZY] tracked legacy bake job and its [ActiveBakeContext], wired to
     * update sync state, clear itself via [complete], and dispatch any deferred unsolicited sync.
     */
    fun createTrackedBakeContext(
        scope: CoroutineScope,
        legacyBakeMutex: Mutex,
        forcedRebakeIndices: Set<Int>,
        visualParamsOverride: ByteArray? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
        bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
        successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
        persistedAfterUpload: Boolean = false,
        onState: (AppearanceSyncState) -> Unit,
        hasActiveSaveJob: () -> Boolean,
        shouldRetrySupersession: () -> Boolean = { false },
        maxSupersessionRetries: Int = DEFAULT_MAX_SUPERSESSION_RETRIES,
        runBake: suspend () -> Unit,
        onDeferredSync: (DeferredLegacySync) -> Unit,
    ): ActiveBakeContext {
        val isWearableSave = persistedAfterUpload || visualParamsOverride != null || parsedWearablesSeed.isNotEmpty()
        val terminalStateDeferred = CompletableDeferred<AppearanceSyncState?>()
        val job = scope.launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            var terminalState: AppearanceSyncState? = null
            var wasCancelled = false
            try {
                legacyBakeMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    onState(AppearanceSyncState.Baking(bakingStage))
                    val retryLimit = maxSupersessionRetries.coerceAtLeast(0)
                    var supersessionRetries = 0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        try {
                            runBake()
                            val succeeded = AppearanceSyncState.Succeeded(successOutcome)
                            terminalState = succeeded
                            onState(succeeded)
                            break
                        } catch (e: CancellationException) {
                            wasCancelled = true
                            throw e
                        } catch (e: LegacyBakeSupersededException) {
                            currentCoroutineContext().ensureActive()
                            if (!shouldRetrySupersession()) {
                                wasCancelled = true
                                throw CancellationException("Legacy appearance bake superseded", e)
                            }
                            if (supersessionRetries < retryLimit) {
                                supersessionRetries++
                                continue
                            }
                            val failed = AppearanceSyncState.Failed(
                                failureReason = AppearanceSyncFailureReason.LegacyBakeFailed(
                                    detail = null,
                                ),
                                retryable = true,
                                persisted = persistedAfterUpload,
                            )
                            terminalState = failed
                            onState(failed)
                            break
                        } catch (e: Exception) {
                            val failed = AppearanceSyncState.Failed(
                                failureReason = AppearanceSyncFailureReason.LegacyBakeFailed(
                                    detail = e.message?.takeIf { it.isNotBlank() },
                                ),
                                retryable = true,
                                persisted = persistedAfterUpload,
                            )
                            terminalState = failed
                            onState(failed)
                            break
                        }
                    }
                }
            } catch (e: CancellationException) {
                wasCancelled = true
                throw e
            } finally {
                val _ = terminalStateDeferred.complete(terminalState)
                val completion = complete(selfJob, wasCancelled)
                if (terminalState == null && (completion.clearedSelf || !completion.hasOtherActiveBake) && !hasActiveSaveJob()) {
                    onState(AppearanceSyncState.Idle)
                }
                completion.deferredSync?.let(onDeferredSync)
            }
        }
        val _ = job.invokeOnCompletion {
            val _ = terminalStateDeferred.complete(null)
        }
        return ActiveBakeContext(
            job = job,
            forcedRebakeIndices = forcedRebakeIndices,
            isWearableSave = isWearableSave,
            visualParamsOverride = visualParamsOverride,
            parsedWearablesSeed = parsedWearablesSeed,
            bakingStage = bakingStage,
            successOutcome = successOutcome,
            persistedAfterUpload = persistedAfterUpload,
            terminalState = terminalStateDeferred,
        )
    }

    companion object {
        const val DEFAULT_MAX_SUPERSESSION_RETRIES: Int = 2
    }
}
