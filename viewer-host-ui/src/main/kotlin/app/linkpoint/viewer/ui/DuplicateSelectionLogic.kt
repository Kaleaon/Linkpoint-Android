package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.DuplicateAssetGroup
import java.util.UUID

fun sanitizeDuplicateSelection(
    groups: List<DuplicateAssetGroup>,
    selectedIds: Set<UUID>,
): Set<UUID> {
    if (selectedIds.isEmpty()) return emptySet()
    val sanitized = LinkedHashSet<UUID>(selectedIds.size)
    for (group in groups) {
        val groupSelected = ArrayList<UUID>()
        var hasUnselectedCopy = false
        for (copy in group.copies) {
            val isSelected = !copy.isLockedFromTrash && copy.item.id in selectedIds
            if (isSelected) {
                val _ = groupSelected.add(copy.item.id)
            } else {
                hasUnselectedCopy = true
            }
        }
        if (groupSelected.isEmpty()) continue
        if (!hasUnselectedCopy) {
            val keepId = group.copies.firstOrNull { it.item.id == group.recommendedKeepItemId }?.item?.id
                ?: group.copies.first().item.id
            for (id in groupSelected) {
                if (id != keepId) {
                    val _ = sanitized.add(id)
                }
            }
        } else {
            val _ = sanitized.addAll(groupSelected)
        }
    }
    return sanitized
}

fun filterDuplicateSelectionWithSurvivingCopies(
    groups: List<DuplicateAssetGroup>,
    selectedIds: Set<UUID>,
): Set<UUID> {
    if (selectedIds.isEmpty()) return emptySet()
    val filtered = LinkedHashSet<UUID>(selectedIds.size)
    for (group in groups) {
        val hasSurvivingCopy = group.copies.any { it.item.id !in selectedIds }
        if (!hasSurvivingCopy) continue
        for (copy in group.copies) {
            if (!copy.isLockedFromTrash && copy.item.id in selectedIds) {
                val _ = filtered.add(copy.item.id)
            }
        }
    }
    return filtered
}

fun buildDuplicateRetargetBatches(
    inv: InventoryState,
    groups: List<DuplicateAssetGroup>,
    selectedIds: Set<UUID>,
): List<DuplicateLinkRetargetBatch> {
    if (selectedIds.isEmpty()) return emptyList()
    val batches = ArrayList<DuplicateLinkRetargetBatch>()
    for (group in groups) {
        val selectedCopies = group.copies.filter { it.item.id in selectedIds && it.retargetableLinks.isNotEmpty() }
        if (selectedCopies.isEmpty()) continue
        val unselectedCopies = group.copies.filter { it.item.id !in selectedIds && !it.item.isLink }
        val keepCopy = unselectedCopies.firstOrNull { it.item.id == group.recommendedKeepItemId }?.item
            ?: unselectedCopies.firstOrNull()?.item
            ?: continue
        val linksToRetarget = ArrayList<InventoryItem>()
        for (copy in selectedCopies) {
            val _ = linksToRetarget.addAll(copy.retargetableLinks)
        }
        if (linksToRetarget.isNotEmpty()) {
            val _ = batches.add(
                DuplicateLinkRetargetBatch(
                    links = linksToRetarget.distinctBy { it.id },
                    replacementTarget = keepCopy,
                ),
            )
        }
    }
    return batches
}
