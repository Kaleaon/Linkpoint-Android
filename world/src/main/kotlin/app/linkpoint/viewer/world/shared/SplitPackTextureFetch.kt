package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureData
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import java.util.UUID

/**
 * Fetches two uncompressed source textures concurrently inside a [coroutineScope] while holding
 * the caller's single worker permit.
 *
 * - When [firstId] and [secondId] are identical, issues a single [fetchUncompressed] call and
 *   reuses the decoded [TextureData] for both slots.
 * - When either fetch completes with `null`, cancels the sibling fetch immediately and returns
 *   `null` once structured cancellation finishes.
 * - Propagates cancellation cleanly when the parent packing job is cancelled.
 */
internal suspend fun fetchTexturePairConcurrently(
    firstId: UUID,
    secondId: UUID,
    targetMaxDimension: Int,
    fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
): Pair<TextureData, TextureData>? {
    if (firstId == secondId) {
        val data = fetchUncompressed(firstId, targetMaxDimension) ?: return null
        return data to data
    }
    return coroutineScope {
        val firstDeferred = async { fetchUncompressed(firstId, targetMaxDimension) }
        val secondDeferred = async { fetchUncompressed(secondId, targetMaxDimension) }
        val (firstCompleted, firstValue) = select {
            firstDeferred.onAwait { true to it }
            secondDeferred.onAwait { false to it }
        }
        if (firstValue == null) {
            if (firstCompleted) {
                secondDeferred.cancel()
            } else {
                firstDeferred.cancel()
            }
            return@coroutineScope null
        }
        val otherValue = if (firstCompleted) {
            secondDeferred.await()
        } else {
            firstDeferred.await()
        } ?: return@coroutineScope null
        if (firstCompleted) {
            firstValue to otherValue
        } else {
            otherValue to firstValue
        }
    }
}
