package app.linkpoint.viewer

import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnBlockedSlot
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnRevertFailureReason
import app.linkpoint.core.TryOnRevertResult
import app.linkpoint.core.TryOnUnresolvedItem
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.InventoryUndoCommand
import app.linkpoint.viewer.ui.OutfitActionFeedback
import app.linkpoint.viewer.ui.UiText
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
    val lastNotice: UiText? = null,
    val lastNoticeIsError: Boolean = false,
)

/**
 * Post-session filing or cleanup handoff emitted after [TryOnSandboxController.keepAndFile] or
 * a full [TryOnSandboxController.revert] so residents can organize kept folders or trash rejected
 * demo folders with one-tap undo.
 */
sealed class TryOnPostSessionHandoff {
    abstract val demoName: String
    abstract val folderIds: List<UUID>
    abstract val errorMessage: UiText?

    /** Prompts the resident to choose a wardrobe destination folder for kept [folderIds]. */
    data class KeepAndFile(
        override val demoName: String,
        override val folderIds: List<UUID>,
        override val errorMessage: UiText? = null,
    ) : TryOnPostSessionHandoff()

    /** Non-blocking prompt after a full revert offering to move rejected [folderIds] to Trash. */
    data class RevertTrashPrompt(
        override val demoName: String,
        override val folderIds: List<UUID>,
        override val errorMessage: UiText? = null,
    ) : TryOnPostSessionHandoff()

    /** Brief reversible confirmation after filing or trashing try-on folders with one-tap undo. */
    data class ActionCompleted(
        override val demoName: String,
        override val folderIds: List<UUID>,
        val summary: UiText,
        val undoCommand: InventoryUndoCommand?,
        override val errorMessage: UiText? = null,
    ) : TryOnPostSessionHandoff()
}

/** Narrow session boundary used by [TryOnSandboxController] for JVM unit testing. */
interface TryOnSandboxGateway {
    fun isCrowdDietActive(): Boolean = false
    fun crowdDietActiveNotice(): String = ViewerHostStringKey.TRY_ON_NOTICE_CROWD_DIET_ACTIVE.fallbackText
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
class TryOnSandboxController(
    private val gateway: TryOnSandboxGateway,
) {
    private val mutex = Mutex()
    private val _session = MutableStateFlow<TryOnSessionState?>(null)
    val session: StateFlow<TryOnSessionState?> = _session.asStateFlow()
    private val _handoff = MutableStateFlow<TryOnPostSessionHandoff?>(null)
    val handoff: StateFlow<TryOnPostSessionHandoff?> = _handoff.asStateFlow()

    /**
     * Start a new try-on session (capturing the pre-mutation baseline) or chain onto an existing
     * session (preserving the original baseline) and invoke [wearAction].
     */
    suspend fun tryOnFolder(
        folderId: UUID,
        demoName: String,
        wearAction: suspend () -> OutfitActionResult,
    ): OutfitActionResult = mutex.withLock {
        if (gateway.isCrowdDietActive()) {
            return@withLock OutfitActionResult.Failed(gateway.crowdDietActiveNotice())
        }
        val cleanName = demoName.ifBlank { "Demo" }
        _handoff.value = null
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
                    lastNotice = result.toTryOnNoticeUiText(),
                    lastNoticeIsError = true,
                )
            } else if (diff.hasChanges) {
                _session.value = initialSession.copy(
                    diff = diff,
                    lastNotice = result.toTryOnNoticeUiText(),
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
        _handoff.value = null
    }

    /**
     * Keep the currently worn demo items, clear the active try-on snapshot, and expose a
     * [TryOnPostSessionHandoff.KeepAndFile] handoff for the tracked [TryOnSessionState.triedFolderIds].
     */
    fun keepAndFile() {
        val current = _session.value ?: return
        _session.value = null
        _handoff.value = if (current.triedFolderIds.isNotEmpty()) {
            TryOnPostSessionHandoff.KeepAndFile(
                demoName = current.activeDemoName,
                folderIds = current.triedFolderIds,
            )
        } else {
            null
        }
    }

    /** Surface a reversible completion notice (e.g. after filing or trashing try-on folders). */
    fun showHandoffResult(
        demoName: String,
        folderIds: List<UUID>,
        summary: UiText,
        undoCommand: InventoryUndoCommand?,
        errorMessage: UiText? = null,
    ) {
        _handoff.value = TryOnPostSessionHandoff.ActionCompleted(
            demoName = demoName,
            folderIds = folderIds,
            summary = summary,
            undoCommand = undoCommand,
            errorMessage = errorMessage,
        )
    }

    /** Keep the active handoff open and surface an error notice without dismissing it. */
    fun showHandoffError(errorMessage: UiText) {
        val current = _handoff.value ?: return
        _handoff.value = when (current) {
            is TryOnPostSessionHandoff.KeepAndFile -> current.copy(errorMessage = errorMessage)
            is TryOnPostSessionHandoff.RevertTrashPrompt -> current.copy(errorMessage = errorMessage)
            is TryOnPostSessionHandoff.ActionCompleted -> current.copy(errorMessage = errorMessage)
        }
    }

    /** Dismiss any post-session filing or trash-demo handoff prompt. */
    fun dismissHandoff() {
        _handoff.value = null
    }

    /** Clear in-memory try-on state on disconnect/logout. */
    fun clear() {
        _session.value = null
        _handoff.value = null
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
                result.failureReason != null || !result.failureMessage.isNullOrBlank() -> {
                    _session.value = current.copy(
                        isReverting = false,
                        diff = gateway.computeDiff(current.baseline),
                        lastNotice = result.toRevertFailureNoticeUiText(),
                        lastNoticeIsError = true,
                    )
                }

                result.blockedSlots.isNotEmpty() ||
                    result.unresolvedItems.isNotEmpty() ||
                    result.skippedAttachmentIds.isNotEmpty() ||
                    result.skippedWearableIds.isNotEmpty() -> {
                    _session.value = current.copy(
                        isReverting = false,
                        diff = gateway.computeDiff(current.baseline),
                        lastNotice = formatPartialRevertNotice(
                            blockedSlots = result.blockedSlots,
                            unresolvedItems = result.unresolvedItems,
                            attachmentLimitMessage = result.attachmentLimitMessage,
                            wearableLimitMessage = result.wearableLimitMessage,
                        ),
                        lastNoticeIsError = true,
                    )
                }

                else -> {
                    _session.value = null
                    _handoff.value = if (current.triedFolderIds.isNotEmpty()) {
                        TryOnPostSessionHandoff.RevertTrashPrompt(
                            demoName = current.activeDemoName,
                            folderIds = current.triedFolderIds,
                        )
                    } else {
                        null
                    }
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
    suspend fun toggleAttachmentDiff(entry: TryOnAttachmentDiffEntry): OutfitActionResult {
        if (_session.value?.isReverting == true) return OutfitActionResult.NotWorn()
        return mutex.withLock {
            val current = _session.value ?: return@withLock OutfitActionResult.NotWorn()
            if (current.isReverting) return@withLock OutfitActionResult.NotWorn()
            val activeDiff = gateway.computeDiff(current.baseline)
            if (activeDiff.attachmentDiffs.none { it.matchesDiffEntry(entry) }) {
                if (activeDiff != current.diff) {
                    _session.value = current.copy(diff = activeDiff)
                }
                return@withLock OutfitActionResult.NotWorn()
            }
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
                lastNotice = if (!result.isSuccess) result.toTryOnNoticeUiText() else null,
                lastNoticeIsError = !result.isSuccess,
            )
            result
        }
    }

    /** Per-item remove/restore toggle for a wearable/alpha row in the Try-On Diff Sheet. */
    suspend fun toggleWearableDiff(entry: TryOnWearableDiffEntry): OutfitActionResult {
        if (_session.value?.isReverting == true) return OutfitActionResult.NotWorn()
        return mutex.withLock {
            val current = _session.value ?: return@withLock OutfitActionResult.NotWorn()
            if (current.isReverting) return@withLock OutfitActionResult.NotWorn()
            val activeDiff = gateway.computeDiff(current.baseline)
            if (activeDiff.wearableDiffs.none { it.matchesDiffEntry(entry) }) {
                if (activeDiff != current.diff) {
                    _session.value = current.copy(diff = activeDiff)
                }
                return@withLock OutfitActionResult.NotWorn()
            }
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
                lastNotice = if (!result.isSuccess) result.toTryOnNoticeUiText() else null,
                lastNoticeIsError = !result.isSuccess,
            )
            result
        }
    }

    private fun TryOnAttachmentDiffEntry.matchesDiffEntry(other: TryOnAttachmentDiffEntry): Boolean = pointId == other.pointId &&
        kind == other.kind &&
        addedItemId == other.addedItemId &&
        displacedItemId == other.displacedItemId

    private fun TryOnWearableDiffEntry.matchesDiffEntry(other: TryOnWearableDiffEntry): Boolean = slot == other.slot &&
        kind == other.kind &&
        itemId == other.itemId &&
        previousItemId == other.previousItemId

    private fun OutfitActionResult.toTryOnNoticeUiText(): UiText = when (this) {
        is OutfitActionResult.MandatoryBodyPart -> wearableType?.let { wt ->
            UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_MANDATORY_BODY_PART),
                UiText.StringResource(ViewerHostBridge.wearableTypeLabelRes(wt)),
            )
        } ?: UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_MANDATORY_BODY_PART_GENERIC))

        else -> when (
            val feedback = InventoryActionLogic.resolveOutfitActionResult(this) { ok ->
                OutfitActionFeedback.Text(ok.detail?.takeIf { it.isNotBlank() }.orEmpty())
            }
        ) {
            is OutfitActionFeedback.Resource -> UiText.StringResource(feedback.resId, feedback.formatArgs)
            is OutfitActionFeedback.Text -> UiText.DynamicString(feedback.message)
        }
    }

    private fun TryOnRevertResult.toRevertFailureNoticeUiText(): UiText = when (failureReason) {
        TryOnRevertFailureReason.NOT_CONNECTED -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_REVERT_NOT_CONNECTED),
        )

        TryOnRevertFailureReason.COF_SYNC_FAILED -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_REVERT_COF_SYNC_FAILED),
        )

        null -> failureMessage?.takeIf { it.isNotBlank() }?.let(UiText::DynamicString)
            ?: UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED))
    }

    private fun formatPartialRevertNotice(
        blockedSlots: List<TryOnBlockedSlot>,
        unresolvedItems: List<TryOnUnresolvedItem>,
        attachmentLimitMessage: String? = null,
        wearableLimitMessage: String? = null,
    ): UiText {
        val notices = ArrayList<UiText>(4)
        if (blockedSlots.isNotEmpty()) {
            notices += formatBlockedRevertNotice(blockedSlots)
        }
        if (unresolvedItems.isNotEmpty()) {
            notices += formatUnresolvedRevertNotice(unresolvedItems)
        }
        attachmentLimitMessage?.takeIf { it.isNotBlank() }?.let {
            notices += UiText.DynamicString(it)
        }
        wearableLimitMessage?.takeIf { it.isNotBlank() }?.let {
            notices += UiText.DynamicString(it)
        }
        return when (notices.size) {
            0 -> UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED))

            1 -> notices.single()

            else -> notices.reduce { acc, next ->
                UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_PARTIAL_REVERT_PAIR),
                    acc,
                    next,
                )
            }
        }
    }

    private fun formatBlockedRevertNotice(blockedSlots: List<TryOnBlockedSlot>): UiText {
        val slotLabels: List<UiText> = blockedSlots.map { slot ->
            val wearableType = slot.wearableType
            val pointId = slot.pointId
            when {
                wearableType != null -> UiText.StringResource(ViewerHostBridge.wearableTypeLabelRes(wearableType))
                pointId != null -> ViewerHostBridge.attachmentPointLabelUiText(pointId)
                else -> UiText.DynamicString(slot.slotLabel)
            }
        }.distinct()
        val joinedSlots = slotLabels.reduce { acc, item ->
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_SLOT_LIST_PAIR), acc, item)
        }
        return UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_RLVA_BLOCKED_REVERT), joinedSlots)
    }

    private fun formatUnresolvedRevertNotice(unresolvedItems: List<TryOnUnresolvedItem>): UiText {
        val itemLabels: List<UiText> = unresolvedItems
            .map { UiText.DynamicString(it.label) }
            .distinct()
        val joinedItems = itemLabels.reduce { acc, item ->
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_SLOT_LIST_PAIR), acc, item)
        }
        return UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_UNRESOLVED_REVERT), joinedItems)
    }
}
