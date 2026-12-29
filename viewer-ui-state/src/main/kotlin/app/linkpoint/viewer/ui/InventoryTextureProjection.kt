package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

data class InventoryTextureProjection(
    val textures: List<InventoryItem> = emptyList(),
    val nameByAssetId: Map<UUID, String> = emptyMap(),
)

fun projectInventoryTextures(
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
    val nameComparator = LocaleFormatters.stringComparator(locale = locale)
    textures.sortWith { a, b ->
        val cmp = nameComparator.compare(a.name, b.name)
        if (cmp != 0) cmp else a.id.compareTo(b.id)
    }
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

suspend fun projectInventoryTexturesOffMainThread(
    items: Map<UUID, List<InventoryItem>>,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
): InventoryTextureProjection = withContext(dispatcher) {
    projectInventoryTextures(items, locale = locale)
}
