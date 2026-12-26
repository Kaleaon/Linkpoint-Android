package app.linkpoint.core

import java.util.UUID

/** Target descriptor for a single non-HUD attachment scheduled to be shed by Crowd Diet. */
data class CrowdDietDetachTarget(
    val itemId: UUID?,
    val localId: Long? = null,
    val pointId: Int = 0,
    val pointLabel: String = "",
    val name: String = "",
)

/** Outcome of a serialized Crowd Diet batch-shed operation under [ViewerSession.withOutfitMutationLock]. */
data class CrowdDietDetachBatchResult(
    val detachedItemIds: Set<UUID> = emptySet(),
    val detachedLocalIds: Set<Long> = emptySet(),
    val blockedSlots: List<TryOnBlockedSlot> = emptyList(),
    val failureMessage: String? = null,
    val failureReason: TryOnRevertFailureReason? = null,
) {
    val detachedCount: Int
        get() = detachedItemIds.size + detachedLocalIds.size
}
