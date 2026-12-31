package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Coordinates launcher, AppSearch, and Event-Ready Kit `EquipOutfit` execution for [ViewerHost].
 *
 * Responsibilities:
 * - For post-login shortcuts (`awaitWearablesSync = true`), waits up to [syncTimeoutMs] for
 *   initial server `AgentWearablesUpdate` sync before invoking [wearOutfitFolder].
 * - Enforces RLVa `@showinv=n` via [canOpenInventory] right before invoking [wearOutfitFolder]
 *   (including after post-login wearables sync completes), surfacing [formatInventoryLockedNotice]
 *   through [postErrorNotice] without equipping the outfit.
 * - Tracks the active shortcut equip job and cancels it cleanly when a newer `EquipOutfit`
 *   shortcut supersedes it or when [cancelPending] is invoked (e.g. on disconnect).
 * - Formats failed [OutfitActionResult] outcomes via [formatOutcome] and surfaces them through
 *   [postErrorNotice] unless [OutfitActionResult.noticeAlreadyEmitted] is already true.
 */
class ShortcutOutfitEquipCoordinator(
    private val scope: CoroutineScope,
    private val isConnected: () -> Boolean,
    private val awaitWearablesSynced: suspend (timeoutMs: Long) -> Boolean,
    private val wearOutfitFolder: suspend (folderId: UUID, replace: Boolean) -> OutfitActionResult,
    private val formatOutcome: (OutfitActionResult) -> FormattedOutfitActionOutcome,
    private val postErrorNotice: (String) -> Unit,
    private val syncTimeoutMs: Long = ViewerSession.DEFAULT_WEARABLES_SYNC_TIMEOUT_MS,
    private val canOpenInventory: () -> Boolean = { true },
    private val formatInventoryLockedNotice: () -> String = {
        ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE.fallbackText
    },
) {
    private val jobLock = Any()
    private var activeJob: Job? = null

    /** Returns true while a shortcut equip (or its pre-equip wearables sync wait) is in flight. */
    val isActive: Boolean
        get() = synchronized(jobLock) { activeJob?.isActive == true }

    /**
     * Launches an outfit equip for [folderId], canceling any previously pending shortcut equip job.
     */
    fun launchEquip(
        folderId: UUID,
        awaitWearablesSync: Boolean,
    ): Job {
        val nextJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (awaitWearablesSync) {
                    val _ = awaitWearablesSynced(syncTimeoutMs)
                    coroutineContext.ensureActive()
                    if (!isConnected()) return@launch
                }
                if (!canOpenInventory()) {
                    val lockedNotice = formatInventoryLockedNotice()
                    if (lockedNotice.isNotBlank()) {
                        postErrorNotice(lockedNotice)
                    }
                    return@launch
                }
                val result = wearOutfitFolder(folderId, true)
                coroutineContext.ensureActive()
                if (!result.isSuccess && !result.noticeAlreadyEmitted) {
                    val outcome = formatOutcome(result)
                    if (outcome.isError && outcome.message.isNotBlank()) {
                        postErrorNotice(outcome.message)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
        val previousJob = synchronized(jobLock) {
            val prev = activeJob
            activeJob = nextJob
            prev
        }
        previousJob?.cancel()
        val _ = nextJob.invokeOnCompletion {
            synchronized(jobLock) {
                if (activeJob === nextJob) {
                    activeJob = null
                }
            }
        }
        val _ = nextJob.start()
        return nextJob
    }

    /** Cancels and clears any pending shortcut equip job. */
    fun cancelPending() {
        val toCancel = synchronized(jobLock) {
            val existing = activeJob
            activeJob = null
            existing
        }
        toCancel?.cancel()
    }
}
