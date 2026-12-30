package app.linkpoint.viewer.ui

import java.util.UUID

enum class PlacesTab {
    FAVORITES,
    LANDMARKS,
    HISTORY,
    DESTINATIONS,
    ITINERARIES,
    TRACKER,
}

object PlacesFavoriteReorderLogic {
    fun reorderFavoriteIds(
        currentIds: List<UUID>,
        itemId: UUID,
        delta: Int,
    ): List<UUID> {
        if (currentIds.size < 2 || delta == 0) return currentIds
        val index = currentIds.indexOf(itemId)
        if (index < 0) return currentIds
        val target = (index + delta).coerceIn(0, currentIds.lastIndex)
        if (target == index) return currentIds
        val mutable = currentIds.toMutableList()
        val moved = mutable.removeAt(index)
        mutable.add(target, moved)
        return mutable
    }
}
