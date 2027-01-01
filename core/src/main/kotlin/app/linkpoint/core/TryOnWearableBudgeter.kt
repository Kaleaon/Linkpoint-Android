package app.linkpoint.core

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import java.util.UUID

/** Unlocked, resolved wearable slot restoration candidate for try-on revert budgeting. */
internal data class TryOnWearableSlotCandidate(
    val slot: WearableType,
    val currentLayers: List<WornWearable>,
    val baselineLayers: List<WornWearable>,
    val resolvedItemsById: Map<UUID, InventoryItem>,
) {
    val deltaCount: Int
        get() = baselineLayers.size - currentLayers.size
}

/**
 * Deterministic preflight capacity budget result for try-on wearable restorations evaluated
 * against Second Life's hard per-avatar wearable limit ([WearableType.MAX_WORN_WEARABLES]).
 */
internal data class TryOnWearableBudgetResult(
    val desiredWearables: Map<WearableType, List<WornWearable>>,
    val restoredSlots: Set<WearableType>,
    val removedTargetIds: Set<UUID>,
    val itemsToLink: List<InventoryItem>,
    val skippedWearableIds: Set<UUID>,
    val maxWearables: Int = WearableType.MAX_WORN_WEARABLES,
) {
    val limitExceeded: Boolean
        get() = skippedWearableIds.isNotEmpty()
}

/**
 * Preflight wearable capacity budgeter for try-on reverts, mirroring [BatchAttachmentBudgeter].
 *
 * Reserves slots for fixed wearables (unchanged, RLVa-blocked, and unresolved) first, then admits
 * unlocked baseline restorations that reduce or preserve total count before admitting
 * net-increasing restorations up to [WearableType.MAX_WORN_WEARABLES].
 */
internal object TryOnWearableBudgeter {
    fun budget(
        fixedWearables: Map<WearableType, List<WornWearable>>,
        candidates: List<TryOnWearableSlotCandidate>,
        maxWearables: Int = WearableType.MAX_WORN_WEARABLES,
    ): TryOnWearableBudgetResult {
        val desiredWearables = LinkedHashMap<WearableType, List<WornWearable>>()
        var reservedCount = 0
        for ((slot, layers) in fixedWearables) {
            if (layers.isNotEmpty()) {
                desiredWearables[slot] = layers.toList()
                reservedCount += layers.size
            }
        }

        var remainingBudget = (maxWearables - reservedCount).coerceAtLeast(0)
        val restoredSlots = LinkedHashSet<WearableType>()
        val removedTargetIds = LinkedHashSet<UUID>()
        val itemsToLink = ArrayList<InventoryItem>()
        val skippedWearableIds = LinkedHashSet<UUID>()

        val (reducingOrPreserving, netIncreasing) = candidates
            .sortedBy { it.slot.code }
            .partition { it.deltaCount <= 0 }

        fun processCandidate(candidate: TryOnWearableSlotCandidate) {
            val slot = candidate.slot
            val curLayers = candidate.currentLayers
            val curIds = curLayers.map { it.itemId }
            val baseLayers = candidate.baselineLayers

            val admittedLayers = if (baseLayers.isEmpty() || remainingBudget <= 0) {
                emptyList()
            } else {
                baseLayers.take(remainingBudget)
            }
            val skippedLayers = if (admittedLayers.size < baseLayers.size) {
                baseLayers.subList(admittedLayers.size, baseLayers.size)
            } else {
                emptyList()
            }
            remainingBudget = (remainingBudget - admittedLayers.size).coerceAtLeast(0)

            for (skipped in skippedLayers) {
                if (skipped.itemId != Messages.NULL_UUID) {
                    val _ = skippedWearableIds.add(skipped.itemId)
                }
            }

            if (admittedLayers.isNotEmpty()) {
                desiredWearables[slot] = admittedLayers
            }

            val admittedIds = admittedLayers.map { it.itemId }
            val slotChanged = admittedIds != curIds
            if (slotChanged) {
                val _ = restoredSlots.add(slot)
                for (admitted in admittedLayers) {
                    candidate.resolvedItemsById[admitted.itemId]?.let { itemsToLink += it }
                }
                for (cur in curLayers) {
                    if (cur.itemId !in admittedIds) {
                        val _ = removedTargetIds.add(cur.itemId)
                    }
                }
            }
        }

        for (candidate in reducingOrPreserving) {
            processCandidate(candidate)
        }
        for (candidate in netIncreasing) {
            processCandidate(candidate)
        }

        return TryOnWearableBudgetResult(
            desiredWearables = desiredWearables,
            restoredSlots = restoredSlots,
            removedTargetIds = removedTargetIds,
            itemsToLink = itemsToLink,
            skippedWearableIds = skippedWearableIds,
            maxWearables = maxWearables,
        )
    }
}

/**
 * Emit a single [SessionNoticeReason.MaxWornWearablesExceeded] notice when a try-on revert skips
 * one or more baseline wearable layers at the 60-wearable cap.
 */
internal fun ViewerSession.emitTryOnWearableLimitNotice(
    budget: TryOnWearableBudgetResult,
): String {
    val skippedCount = budget.skippedWearableIds.size
    val msg = "Cannot wear more than ${budget.maxWearables} wearables at once. " +
        "Skipped $skippedCount wearable${if (skippedCount == 1) "" else "s"}."
    val _ = _notices.tryEmit(
        ViewerNotice.Error(
            text = msg,
            typedReason = SessionNoticeReason.MaxWornWearablesExceeded(budget.maxWearables),
            expectedUserError = true,
        ),
    )
    return msg
}
