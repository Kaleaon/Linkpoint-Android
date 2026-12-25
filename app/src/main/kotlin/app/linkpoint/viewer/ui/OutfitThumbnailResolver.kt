package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.data.OutfitColorPalette
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitThumbnailProvenance
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Shared provenance-aware outfit thumbnail resolver used by [OutfitLookbookThumbnailBox] and
 * [ChangeThumbnailSheet].
 *
 * Resolution rules:
 * 1. When [remoteTextureId] is non-null, non-nil, and not a BoM sentinel
 *    (`IMG_USE_BAKED_*` names no thumbnail texture; blank/invisible stay real):
 *    - If the sidecar marks a [OutfitThumbnailProvenance.LocalOverride] matching [remoteTextureId],
 *      returns the local WebP bitmap without triggering a remote texture fetch.
 *    - If the sidecar marks a [OutfitThumbnailProvenance.Synced] cache matching [remoteTextureId],
 *      returns the cached WebP bitmap without triggering a remote texture fetch.
 *    - Otherwise fetches [remoteTextureId] via [fetchRemoteTexture], saves it as
 *      [OutfitThumbnailProvenance.Synced], and returns it (falling back to any existing disk cache
 *      when offline / unavailable).
 * 2. When [remoteTextureId] is null, nil, or a BoM sentinel:
 *    - If the sidecar marks a [OutfitThumbnailProvenance.Synced] cache, deletes the stale WebP and
 *      sidecar from disk and returns `null` so the fallback icon renders.
 *    - If the sidecar marks a [OutfitThumbnailProvenance.LocalOverride] or is absent (legacy
 *      sidecar-less local preview), loads and returns the local WebP bitmap.
 */
internal suspend fun resolveOutfitThumbnailBitmap(
    store: OutfitLookbookStore,
    accountScope: String,
    folderId: UUID,
    remoteTextureId: UUID?,
    fetchRemoteTexture: suspend (UUID) -> TextureData?,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    fallbackName: String? = null,
    onDominantColorsIndexed: ((List<Int>) -> Unit)? = null,
): Bitmap? {
    suspend fun ensureDominantColorsIndexed(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        val existing = withContext(ioDispatcher) {
            store.loadOutfitDominantColors(accountScope)[folderId]
        }
        if (!existing.isNullOrEmpty()) return
        val extracted = withContext(decodeDispatcher) {
            if (!bitmap.isRecycled) OutfitColorPalette.extractDominantSwatches(bitmap) else emptyList()
        }
        if (extracted.isNotEmpty()) {
            val saved = withContext(ioDispatcher) {
                store.saveOutfitDominantColors(
                    accountScope = accountScope,
                    folderId = folderId,
                    colors = extracted,
                    fallbackName = fallbackName,
                )
            }
            if (saved.isNotEmpty()) {
                onDominantColorsIndexed?.invoke(saved)
            }
        }
    }

    val normalizedRemoteId = remoteTextureId?.takeUnless {
        it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
    }
    val provenance = withContext(ioDispatcher) {
        store.loadThumbnailProvenance(accountScope, folderId)
    }

    if (normalizedRemoteId != null) {
        val useCachedDiskBitmap = when (provenance) {
            is OutfitThumbnailProvenance.LocalOverride ->
                provenance.overriddenRemoteAssetId == normalizedRemoteId

            is OutfitThumbnailProvenance.Synced ->
                provenance.assetId == normalizedRemoteId

            null -> false
        }
        if (useCachedDiskBitmap) {
            val cachedBitmap = withContext(ioDispatcher) {
                store.loadThumbnailBitmap(accountScope, folderId)
            }
            if (cachedBitmap != null && !cachedBitmap.isRecycled) {
                ensureDominantColorsIndexed(cachedBitmap)
                return cachedBitmap
            }
        }

        val decoded = fetchRemoteTexture(normalizedRemoteId)
        if (decoded != null) {
            val bounded = withContext(decodeDispatcher) {
                decoded.toBoundedThumbnailBitmap()
            }
            if (bounded != null && !bounded.isRecycled) {
                val indexedColors = withContext(ioDispatcher) {
                    val savedOk = store.saveSyncedThumbnail(
                        accountScope = accountScope,
                        folderId = folderId,
                        assetId = normalizedRemoteId,
                        source = bounded,
                        fallbackName = fallbackName,
                    )
                    if (savedOk) store.loadOutfitDominantColors(accountScope)[folderId].orEmpty() else emptyList()
                }
                if (indexedColors.isNotEmpty()) {
                    onDominantColorsIndexed?.invoke(indexedColors)
                }
                return bounded
            }
        }

        val fallbackBitmap = withContext(ioDispatcher) {
            store.loadThumbnailBitmap(accountScope, folderId)
        }
        ensureDominantColorsIndexed(fallbackBitmap)
        return fallbackBitmap
    }

    if (provenance is OutfitThumbnailProvenance.Synced) {
        withContext(ioDispatcher) {
            val _ = store.deleteThumbnail(accountScope, folderId)
        }
        return null
    }

    val localBitmap = withContext(ioDispatcher) {
        store.loadThumbnailBitmap(accountScope, folderId)
    }
    ensureDominantColorsIndexed(localBitmap)
    return localBitmap
}
