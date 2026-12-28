package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.audio.UiSoundUuidValidator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale
import java.util.UUID

/** Pure-Kotlin filtering and locale-aware sorting for [UiSoundInventoryPickerDialog]. */
internal object UiSoundInventoryPickerLogic {
    fun collectSoundItems(
        items: Map<UUID, List<InventoryItem>>,
        query: String,
        locale: Locale,
    ): List<InventoryItem> {
        val trimmed = query.trim()
        val collator = Collator.getInstance(locale)
        return items.values.asSequence()
            .flatten()
            .filter { item ->
                val assetId = item.assetId
                item.assetType == InventoryActionLogic.ASSET_SOUND &&
                    assetId != null &&
                    UiSoundUuidValidator.isValidSoundUuid(assetId)
            }
            .filter { item ->
                trimmed.isEmpty() ||
                    item.name.contains(trimmed, ignoreCase = true) ||
                    item.description.contains(trimmed, ignoreCase = true) ||
                    item.assetId.toString().contains(trimmed, ignoreCase = true)
            }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
            .toList()
    }

    suspend fun collectSoundItemsOffMainThread(
        items: Map<UUID, List<InventoryItem>>,
        query: String,
        locale: Locale,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): List<InventoryItem> = withContext(dispatcher) {
        collectSoundItems(
            items = items,
            query = query,
            locale = locale,
        )
    }
}
