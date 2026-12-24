package app.linkpoint.viewer

import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnRevertResult
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Live UI state for an active in-memory try-on sandbox session. */
data class TryOnSessionState(
    val activeDemoName: String,
    val triedFolderIds: List<UUID>,
    val baseline: TryOnOutfitSnapshot,
    val diff: TryOnOutfitDiff,
    val isReverting: Boolean = false,
    val lastNotice: String? = null,
    val lastNoticeIsError: Boolean = false,
)

/** Narrow session boundary used by [TryOnSandboxController] for JVM unit testing. */
internal interface TryOnSandboxGateway {
    fun captureSnapshot(): TryOnOutfitSnapshot
    fun computeDiff(baseline: TryOnOutfitSnapshot): TryOnOutfitDiff
    suspend fun revertToSnapshot(snapshot: TryOnOutfitSnapshot): TryOnRevertResult
    suspend fun restoreWearableSlotOrder(snapshot: TryOnOutfitSnapshot, slot: WearableType): OutfitActionResult
    fun detachAttachment(itemId: UUID, pointName: String): OutfitActionResult
    suspend fun validateRestoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult = OutfitActionResult.Success()
    suspend fun restoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult
    fun takeOffWearable(itemId: UUID): OutfitActionResult
    suspend fun restoreWearable(itemId: UUID, slot: WearableType): OutfitActionResult
}

/**
 * In-memory coordinator for the Try-On Sandbox.
 *
 * Captures a single baseline snapshot before the first try-on mutation and preserves that
 * original baseline across chained demo folders until the resident taps Keep or Revert.
 * Never creates temporary inventory folders or links.
 */
internal class TryOnSandboxController(
    private val gateway: TryOnSandboxGateway,
) {
    private val mutex = Mutex()
    private val _session = MutableStateFlow<TryOnSessionState?>(null)
    val session: StateFlow<TryOnSessionState?> = _session.asStateFlow()

    /**
     * Start a new try-on session (capturing the pre-mutation baseline) or chain onto an existing
     * session (preserving the original baseline) and invoke [wearAction].
     */
    suspend fun tryOnFolder(
        folderId: UUID,
        demoName: String,
        wearAction: suspend () -> OutfitActionResult,
    ): OutfitActionResult = mutex.withLock {
        val cleanName = demoName.ifBlank { "Demo" }
        val existing = _session.value
        val baseline = existing?.baseline ?: gateway.captureSnapshot()
        val updatedFolderIds = if (existing != null) {
            if (folderId in existing.triedFolderIds) existing.triedFolderIds else existing.triedFolderIds + folderId
        } else {
            listOf(folderId)
        }
        val initialSession = existing ?: TryOnSessionState(
            activeDemoName = cleanName,
            triedFolderIds = updatedFolderIds,
            baseline = baseline,
            diff = gateway.computeDiff(baseline),
            isReverting = false,
            lastNotice = null,
            lastNoticeIsError = false,
        )
        if (existing == null) {
            _session.value = initialSession
        }
        val result = try {
            wearAction()
        } catch (t: Throwable) {
            val diffAfter = runCatching { gateway.computeDiff(baseline) }.getOrElse { initialSession.diff }
            if (existing == null && !diffAfter.hasChanges) {
                if (_session.value?.baseline == baseline) {
                    _session.value = null
                }
            } else {
                val active = _session.value
                if (active != null && active.baseline == baseline) {
                    _session.value = active.copy(diff = diffAfter)
                }
            }
            throw t
        }
        if (result is OutfitActionResult.Success) {
            val diff = gateway.computeDiff(baseline)
            _session.value = TryOnSessionState(
                activeDemoName = cleanName,
                triedFolderIds = updatedFolderIds,
                baseline = baseline,
                diff = diff,
                isReverting = false,
                lastNotice = null,
                lastNoticeIsError = false,
            )
        } else {
            val diff = gateway.computeDiff(baseline)
            if (existing != null) {
                _session.value = existing.copy(
                    diff = diff,
                    lastNotice = result.toUserMessage(),
                    lastNoticeIsError = true,
                )
            } else if (diff.hasChanges) {
                _session.value = initialSession.copy(
                    diff = diff,
                    lastNotice = result.toUserMessage(),
                    lastNoticeIsError = true,
                )
            } else if (_session.value?.baseline == baseline) {
                _session.value = null
            }
        }
        result
    }

    /** Recompute the reactive slot-level diff against the active baseline snapshot. */
    fun refreshDiff() {
        val current = _session.value ?: return
        val updatedDiff = gateway.computeDiff(current.baseline)
        if (updatedDiff != current.diff) {
            _session.value = current.copy(diff = updatedDiff)
        }
    }

    /** Dismiss the Try-On Bar and clear the in-memory snapshot without altering worn items. */
    fun keep() {
        _session.value = null
    }

    /** Clear in-memory try-on state on disconnect/logout. */
    fun clear() {
        _session.value = null
    }

    /** Dismiss any transient RLVa or action notice on the active try-on session. */
    fun clearNotice() {
        val current = _session.value ?: return
        if (current.lastNotice != null) {
            _session.value = current.copy(lastNotice = null, lastNoticeIsError = false)
        }
    }

    /**
     * Revert the resident's appearance back to the original pre-shopping baseline.
     *
     * On a full revert (no RLVa-blocked slots), clears the active try-on session. On a partial
     * revert where RLVa blocked one or more slots, keeps the session active with an updated diff
     * and a clear notice naming every blocked slot.
     */
    suspend fun revert(): TryOnRevertResult = mutex.withLock {
        val current = _session.value ?: return@withLock TryOnRevertResult()
        _session.value = current.copy(isReverting = true, lastNotice = null, lastNoticeIsError = false)
        var completed = false
        try {
            val result = gateway.revertToSnapshot(current.baseline)
            completed = true
            when {
                result.failureMessage != null -> {
                    _session.value = current.copy(
                        isReverting = false,
                        diff = gateway.computeDiff(current.baseline),
                        lastNotice = result.failureMessage,
                        lastNoticeIsError = true,
                    )
                }

                result.blockedSlots.isNotEmpty() || result.unresolvedItems.isNotEmpty() -> {
                    val noticeParts = ArrayList<String>(2)
                    if (result.blockedSlots.isNotEmpty()) {
                        val blockedNames = result.blockedSlots.map { it.slotLabel }.distinct().joinToString(", ")
                        val _ = noticeParts.add("RLVa blocked revert for: $blockedNames")
                    }
                    if (result.unresolvedItems.isNotEmpty()) {
                        val unresolvedNames = result.unresolvedItems.map { it.label }.distinct().joinToString(", ")
                        val _ = noticeParts.add("Could not restore missing baseline items: $unresolvedNames")
                    }
                    _session.value = current.copy(
                        isReverting = false,
                        diff = gateway.computeDiff(current.baseline),
                        lastNotice = noticeParts.joinToString(". "),
                        lastNoticeIsError = true,
                    )
                }

                else -> {
                    _session.value = null
                }
            }
            result
        } finally {
            if (!completed) {
                val latest = _session.value
                if (latest != null && latest.isReverting) {
                    _session.value = latest.copy(
                        isReverting = false,
                        diff = runCatching { gateway.computeDiff(latest.baseline) }.getOrElse { latest.diff },
                    )
                }
            }
        }
    }

    /** Per-item remove/restore toggle for an attachment row in the Try-On Diff Sheet. */
    suspend fun toggleAttachmentDiff(entry: TryOnAttachmentDiffEntry): OutfitActionResult = mutex.withLock {
        val current = _session.value ?: return@withLock OutfitActionResult.NotWorn()
        val result = when (entry.kind) {
            TryOnAttachmentDiffKind.ADDED -> {
                val id = entry.addedItemId ?: return@withLock OutfitActionResult.NotWorn()
                gateway.detachAttachment(id, entry.pointLabel.lowercase())
            }

            TryOnAttachmentDiffKind.DISPLACED -> {
                val addedId = entry.addedItemId
                val displacedId = entry.displacedItemId
                val validateRes = if (displacedId != null) {
                    gateway.validateRestoreAttachment(displacedId, entry.pointId)
                } else {
                    OutfitActionResult.Success()
                }
                if (!validateRes.isSuccess) {
                    validateRes
                } else {
                    val detachRes = if (addedId != null) {
                        gateway.detachAttachment(addedId, entry.pointLabel.lowercase())
                    } else {
                        OutfitActionResult.Success()
                    }
                    if (!detachRes.isSuccess) {
                        detachRes
                    } else if (displacedId != null) {
                        gateway.restoreAttachment(displacedId, entry.pointId)
                    } else {
                        detachRes
                    }
                }
            }

            TryOnAttachmentDiffKind.REMOVED -> {
                val id = entry.displacedItemId ?: return@withLock OutfitActionResult.NotWorn()
                gateway.restoreAttachment(id, entry.pointId)
            }
        }
        val updatedDiff = gateway.computeDiff(current.baseline)
        _session.value = current.copy(
            diff = updatedDiff,
            lastNotice = if (!result.isSuccess) result.toUserMessage() else null,
            lastNoticeIsError = !result.isSuccess,
        )
        result
    }

    /** Per-item remove/restore toggle for a wearable/alpha row in the Try-On Diff Sheet. */
    suspend fun toggleWearableDiff(entry: TryOnWearableDiffEntry): OutfitActionResult = mutex.withLock {
        val current = _session.value ?: return@withLock OutfitActionResult.NotWorn()
        val result = when (entry.kind) {
            TryOnWearableDiffKind.ADDED -> gateway.takeOffWearable(entry.itemId)

            TryOnWearableDiffKind.REMOVED -> gateway.restoreWearable(entry.itemId, entry.slot)

            TryOnWearableDiffKind.REPLACED -> {
                val prevId = entry.previousItemId ?: return@withLock OutfitActionResult.NotWorn()
                gateway.restoreWearable(prevId, entry.slot)
            }

            TryOnWearableDiffKind.LAYER_REORDERED -> gateway.restoreWearableSlotOrder(current.baseline, entry.slot)
        }
        val updatedDiff = gateway.computeDiff(current.baseline)
        _session.value = current.copy(
            diff = updatedDiff,
            lastNotice = if (!result.isSuccess) result.toUserMessage() else null,
            lastNoticeIsError = !result.isSuccess,
        )
        result
    }
}
