package app.linkpoint.core

import app.linkpoint.core.ViewerSession.AppearanceSlotInvalidation
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import kotlinx.coroutines.flow.update
import java.util.UUID

internal fun ViewerSession.activeAvatarHoverZ(
    appearance: app.linkpoint.core.scene.AvatarAppearanceState? = scene.avatarAppearance(selfId),
): Float = run {
    clampAvatarHoverZ(localHoverHeightOverride ?: appearance?.hoverHeight?.z ?: 0f)
}

internal fun ViewerSession.selfAvatarBoundingSize(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 = run {
    resolveAvatarBoundingSize(visualParams) { selfId?.let { scene.findByFullId(it) }?.scale }
}

private fun ViewerSession.updateAppearanceDirtyStateLocked(next: AppearanceDirtyState) {
    appearanceDirtyState = next
    _dirtyAppearanceLayers.value = next.layers
    _dirtyAppearanceSlots.value = next.slots
    _appearanceEditingDirty.value = next.layers.isNotEmpty() || next.allSlotsLegacy
}

/** Synchronize the active dirty wearable layers from the Appearance Editor draft controller. */
internal fun ViewerSession.setDirtyAppearanceLayersImpl(layers: Set<Pair<WearableType, UUID?>>) {
    synchronized(appearanceDirtyLock) {
        updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = layers.toSet(), allSlotsLegacy = false))
    }
}

/**
 * Compatibility bridge for callers that do not specify wearable slots.
 * Setting `dirty = true` guards all incoming visual params until cleared or a wearable save succeeds;
 * setting `dirty = false` clears all dirty wearable slots.
 */
internal fun ViewerSession.setAppearanceEditingDirtyImpl(dirty: Boolean) {
    synchronized(appearanceDirtyLock) {
        if (dirty) {
            updateAppearanceDirtyStateLocked(appearanceDirtyState.copy(allSlotsLegacy = true))
        } else {
            updateAppearanceDirtyStateLocked(AppearanceDirtyState())
        }
    }
}

private fun ViewerSession.shouldClearDirtyLayer(
    entry: Pair<WearableType, UUID?>,
    slots: Set<WearableType>,
    itemIds: Set<UUID>,
): Boolean {
    val (slot, itemId) = entry
    if (slot !in slots) return false
    if (itemIds.isEmpty() || !slot.allowsMultipleLayers) return true
    return itemId == null || itemId in itemIds
}

internal fun ViewerSession.clearDirtyAppearanceSlot(
    slot: WearableType,
    itemIds: Set<UUID> = emptySet(),
) {
    val slots = setOf(slot)
    val normalizedItemIds = itemIds.toSet()
    synchronized(appearanceDirtyLock) {
        val nextLayers = appearanceDirtyState.layers.filterNotTo(LinkedHashSet()) { entry ->
            shouldClearDirtyLayer(entry, slots, normalizedItemIds)
        }
        updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = nextLayers, allSlotsLegacy = false))
    }
}

internal fun ViewerSession.clearDirtyAppearanceSlots(
    slots: Set<WearableType>,
    itemIds: Set<UUID> = emptySet(),
) {
    if (slots.isEmpty()) return
    val normalizedSlots = slots.toSet()
    val normalizedItemIds = itemIds.toSet()
    synchronized(appearanceDirtyLock) {
        val nextLayers = appearanceDirtyState.layers.filterNotTo(LinkedHashSet()) { entry ->
            shouldClearDirtyLayer(entry, normalizedSlots, normalizedItemIds)
        }
        updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = nextLayers, allSlotsLegacy = false))
    }
    val _ = _appearanceDraftSlotInvalidations.tryEmit(
        AppearanceSlotInvalidation(
            slots = normalizedSlots,
            itemIds = normalizedItemIds,
        ),
    )
}

internal fun ViewerSession.resetAppearanceEditingDirty() {
    synchronized(appearanceDirtyLock) {
        updateAppearanceDirtyStateLocked(AppearanceDirtyState())
    }
    _appearanceDraftResetRevision.update { it + 1L }
}

/**
 * Atomically commit a local wearable mutation under [WornWearablesStore]'s lock and apply
 * [invalidationPolicy] immediately after the lock is released whenever the mutation commits.
 */
internal fun <T> ViewerSession.commitWearableMutation(
    invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
    transform: (
        current: Map<WearableType, List<WornWearable>>,
        syncedFromServer: Boolean,
    ) -> WornWearablesStore.MutationDecision<T>,
): T = wornWearablesStore.commitMutation(
    invalidationPolicy = invalidationPolicy,
    transmit = ::sendWornWearablesLocked,
    onResetAllDirty = ::resetAppearanceEditingDirty,
    onClearDirtySlots = ::clearDirtyAppearanceSlots,
    transform = transform,
)

/**
 * Unconditionally transform and transmit the latest committed wearable snapshot via
 * [commitWearableMutation], applying [invalidationPolicy] after releasing the wearable store lock.
 */
internal fun ViewerSession.commitWearableUpdateAndTransmit(
    invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
    transform: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
): Map<WearableType, List<WornWearable>> = run {
    commitWearableMutation(
        invalidationPolicy = invalidationPolicy,
    ) { current, _ ->
        val next = transform(current)
        if (WornWearablesStore.countWornWearables(next) > WearableType.MAX_WORN_WEARABLES) {
            WornWearablesStore.MutationDecision(nextWearables = current, result = current, commit = false, transmit = false)
        } else {
            WornWearablesStore.MutationDecision(nextWearables = next, result = next, commit = true, transmit = true)
        }
    }
}
