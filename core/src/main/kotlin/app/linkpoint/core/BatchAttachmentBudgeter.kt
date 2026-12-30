package app.linkpoint.core

import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Messages
import java.util.UUID

/**
 * Deterministic preflight capacity budget result for a batch of candidate attachments
 * evaluated against Second Life's hard per-avatar attachment limit ([AttachmentOccupancySnapshot.MAX_ATTACHMENTS]).
 */
internal data class BatchAttachmentBudgetResult<T>(
    val admitted: List<T>,
    val skipped: List<T>,
    val initialWornCount: Int,
    val projectedWornCount: Int,
    val maxAttachments: Int = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
) {
    /** True when one or more candidate attachments were skipped because of [maxAttachments]. */
    val limitExceeded: Boolean get() = skipped.isNotEmpty()

    /** Number of candidate attachments skipped due to the attachment cap. */
    val skippedCount: Int get() = skipped.size
}

/**
 * Shared preflight attachment capacity budgeter used by full outfit wear, folder outfit wear,
 * and RLVa shared-folder attach flows before packet transmission and COF sync.
 */
internal object BatchAttachmentBudgeter {

    /**
     * Evaluate [candidates] in order against [occupancy] and [maxAttachments], admitting all
     * already-worn items (0 slot cost) and as many unworn items as fit within [maxAttachments]
     * after accounting for any point replacements returned by [replacePointOf].
     */
    fun <T> budget(
        candidates: List<T>,
        occupancy: AttachmentOccupancySnapshot,
        canonicalIdOf: (T) -> UUID,
        allIdsOf: (T) -> Set<UUID> = { setOf(canonicalIdOf(it)) },
        replacePointOf: (T) -> Int? = { null },
        replaceExcludeIdsForPoint: (Int) -> Set<UUID> = { emptySet() },
        maxAttachments: Int = occupancy.maxAttachments,
    ): BatchAttachmentBudgetResult<T> {
        if (candidates.isEmpty()) {
            return BatchAttachmentBudgetResult(
                admitted = emptyList(),
                skipped = emptyList(),
                initialWornCount = occupancy.totalWorn,
                projectedWornCount = occupancy.totalWorn,
                maxAttachments = maxAttachments,
            )
        }

        val activeWornIds = LinkedHashSet<UUID>()
        val activeByPoint = HashMap<Int, MutableSet<UUID>>()
        for (slot in occupancy.slots) {
            if (slot.items.isNotEmpty()) {
                val pointIds = LinkedHashSet<UUID>(slot.items.size)
                for (entry in slot.items) {
                    if (entry.itemId != Messages.NULL_UUID) {
                        pointIds += entry.itemId
                        activeWornIds += entry.itemId
                    }
                }
                if (pointIds.isNotEmpty()) {
                    activeByPoint[slot.pointId] = pointIds
                }
            }
        }
        for (entry in occupancy.unknownPointItems) {
            if (entry.itemId != Messages.NULL_UUID) {
                activeWornIds += entry.itemId
            }
        }

        var currentWornCount = occupancy.totalWorn
        val clearedPoints = HashSet<Int>()
        val admitted = ArrayList<T>(candidates.size)
        val skipped = ArrayList<T>()

        for (candidate in candidates) {
            val canonicalId = canonicalIdOf(candidate)
            val candidateIds = allIdsOf(candidate)
            val isAlreadyWorn = (canonicalId != Messages.NULL_UUID && canonicalId in activeWornIds) ||
                candidateIds.any { it != Messages.NULL_UUID && it in activeWornIds }

            val replacePoint = replacePointOf(candidate)?.takeIf { it > 0 && it !in clearedPoints }
            val displacedIds = if (replacePoint != null) {
                val onPoint = activeByPoint[replacePoint].orEmpty()
                if (onPoint.isEmpty()) {
                    emptySet()
                } else {
                    val excludeIds = LinkedHashSet<UUID>(replaceExcludeIdsForPoint(replacePoint).size + candidateIds.size + 1)
                    excludeIds += replaceExcludeIdsForPoint(replacePoint)
                    excludeIds += candidateIds
                    if (canonicalId != Messages.NULL_UUID) {
                        excludeIds += canonicalId
                    }
                    onPoint.filterNotTo(LinkedHashSet()) { it in excludeIds }
                }
            } else {
                emptySet()
            }

            val nextWornCount = (currentWornCount - displacedIds.size + if (isAlreadyWorn) 0 else 1).coerceAtLeast(0)
            if (!isAlreadyWorn && nextWornCount > maxAttachments) {
                skipped += candidate
                continue
            }

            admitted += candidate
            if (replacePoint != null) {
                clearedPoints += replacePoint
                if (displacedIds.isNotEmpty()) {
                    activeByPoint[replacePoint]?.minusAssign(displacedIds)
                    activeWornIds -= displacedIds
                }
            }
            if (!isAlreadyWorn) {
                if (canonicalId != Messages.NULL_UUID) {
                    activeWornIds += canonicalId
                    if (replacePoint != null) {
                        activeByPoint.getOrPut(replacePoint) { LinkedHashSet() } += canonicalId
                    }
                }
            } else if (replacePoint != null && canonicalId != Messages.NULL_UUID) {
                for ((pt, ids) in activeByPoint) {
                    if (pt != replacePoint) {
                        ids -= canonicalId
                    }
                }
                activeByPoint.getOrPut(replacePoint) { LinkedHashSet() } += canonicalId
            }
            currentWornCount = nextWornCount
        }

        return BatchAttachmentBudgetResult(
            admitted = admitted,
            skipped = skipped,
            initialWornCount = occupancy.totalWorn,
            projectedWornCount = currentWornCount,
            maxAttachments = maxAttachments,
        )
    }
}

/**
 * Emit a single [SessionNoticeReason.AttachmentLimitReached] notice when a batch wear or
 * RLVa shared-folder attach truncates one or more attachments at the 38-item cap.
 */
internal fun ViewerSession.emitBatchAttachmentLimitNotice(
    budget: BatchAttachmentBudgetResult<*>,
): String {
    val currentCount = budget.projectedWornCount
    val skippedCount = budget.skippedCount
    val msg = if (budget.admitted.isEmpty()) {
        "Attachment limit reached ($currentCount / ${budget.maxAttachments}). Detach an item before adding more attachments."
    } else {
        "Attachment limit reached ($currentCount / ${budget.maxAttachments}). Skipped $skippedCount attachment${if (skippedCount == 1) "" else "s"}."
    }
    val _ = _notices.tryEmit(
        ViewerNotice.Error(
            text = msg,
            typedReason = SessionNoticeReason.AttachmentLimitReached(
                currentCount = currentCount,
                maxCount = budget.maxAttachments,
            ),
            expectedUserError = true,
        ),
    )
    return msg
}
