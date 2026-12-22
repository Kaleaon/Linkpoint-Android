package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

internal data class InventoryTextureProjection(
    val textures: List<InventoryItem> = emptyList(),
    val nameByAssetId: Map<UUID, String> = emptyMap(),
)

internal fun projectInventoryTextures(
    items: Map<UUID, List<InventoryItem>>,
    locale: Locale = Locale.getDefault(),
): InventoryTextureProjection {
    if (items.isEmpty()) return InventoryTextureProjection()
    val seen = HashSet<UUID>()
    val textures = ArrayList<InventoryItem>()
    for (folderItems in items.values) {
        for (item in folderItems) {
            val assetId = item.assetId ?: continue
            if (item.assetType == 0 && seen.add(assetId)) {
                textures.add(item)
            }
        }
    }
    textures.sortWith(InventoryActionLogic.itemNameComparator(locale = locale))
    val nameByAssetId = HashMap<UUID, String>((textures.size * 4) / 3 + 1)
    for (item in textures) {
        val assetId = item.assetId ?: continue
        nameByAssetId[assetId] = item.name
    }
    return InventoryTextureProjection(
        textures = textures,
        nameByAssetId = nameByAssetId,
    )
}

internal suspend fun projectInventoryTexturesOffMainThread(
    items: Map<UUID, List<InventoryItem>>,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
): InventoryTextureProjection = withContext(dispatcher) {
    projectInventoryTextures(items, locale = locale)
}
