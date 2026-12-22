package app.linkpoint.core.image

import app.linkpoint.core.scene.FaceAppearance
import kotlinx.coroutines.Deferred
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Evict specific server texture [ids] from all in-memory decoded/raw/failure caches,
 * cancel any in-flight fetch/decode jobs for those IDs, and delete their raw (`tex_<uuid>`)
 * and compressed disk-cache entries so the next render re-fetches fresh bytes.
 *
 * Skips [FaceAppearance.NULL_ID] and synthetic [LocalTextureRegistry] UUIDs.
 * Returns the number of unique valid texture IDs targeted for eviction.
 */
fun TextureFetcher.evictTextures(ids: Collection<UUID>): Int {
    if (ids.isEmpty()) return 0
    val sanitized = LinkedHashSet<UUID>(ids.size)
    for (id in ids) {
        if (id == FaceAppearance.NULL_ID || LocalTextureRegistry.isLocalTextureId(id)) continue
        val _ = sanitized.add(id)
    }
    if (sanitized.isEmpty()) return 0

    val jobsToCancel = ArrayList<Deferred<*>>()
    val diskKeysToRemove = HashSet<String>(sanitized.size * 4)
    val profile = activeCompressionProfile
    val candidateDims = LinkedHashSet<Int>(8).apply {
        val _ = add(maxDimension.coerceAtLeast(1))
        val _ = add(64)
        val _ = add(128)
        val _ = add(256)
        val _ = add(512)
        val _ = add(1024)
        val _ = add(2048)
    }

    for (id in sanitized) {
        for (usage in TextureUsage.entries) {
            val key = TextureFetcher.UsageCacheKey(id, usage)
            fullCache.remove(key)?.let { d ->
                if (!d.isCompleted) jobsToCancel.add(d)
            }
            mipCache.remove(key)?.let { d ->
                if (!d.isCompleted) jobsToCancel.add(d)
            }
            untrackFullDecoded(key)
            untrackMipDecoded(key)
            fullFailures.remove(key)
            mipFailures.remove(key)
            val requestedDim = synchronized(requestedTargetsLock) { requestedTargets.remove(key) }
            if (requestedDim != null) {
                val _ = candidateDims.add(requestedDim)
            }
        }
        inFlightRaw.remove(id)?.let { d ->
            if (!d.isCompleted) jobsToCancel.add(d)
        }
        synchronized(rawMemLock) {
            val _ = rawMemLru.remove(id)
        }
        val _ = diskKeysToRemove.add(cacheKeyFor(id))
        compressedDiskKeysByTexture.remove(id)?.let { tracked ->
            val _ = diskKeysToRemove.addAll(tracked)
        }
        if (diskCache != null) {
            for (usage in TextureUsage.entries) {
                if (!profile.isEnabled && !usage.isTangentNormalMap) continue
                for (dim in candidateDims) {
                    val _ = diskKeysToRemove.add(formatCompressedCacheKey(id, dim, isPreview = false, profile = profile, usage = usage))
                    val _ = diskKeysToRemove.add(formatCompressedCacheKey(id, dim, isPreview = true, profile = profile, usage = usage))
                }
            }
        }
    }

    for (job in jobsToCancel) {
        if (!job.isCompleted) job.cancel()
    }
    if (diskKeysToRemove.isNotEmpty()) {
        val _ = diskCache?.removeKeys(diskKeysToRemove)
    }
    return sanitized.size
}

internal fun TextureFetcher.formatAndTrackCompressedCacheKey(
    id: UUID,
    targetMaxDimension: Int,
    isPreview: Boolean,
    profile: TextureCompressionProfile,
    usage: TextureUsage = TextureUsage.LINEAR_DATA,
): String {
    val key = formatCompressedCacheKey(id, targetMaxDimension, isPreview, profile, usage)
    if (diskCache != null) {
        val _ = compressedDiskKeysByTexture.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }.add(key)
    }
    return key
}

internal fun formatCompressedCacheKey(
    id: UUID,
    targetMaxDimension: Int,
    isPreview: Boolean,
    profile: TextureCompressionProfile,
    usage: TextureUsage,
): String {
    val kind = if (isPreview) "texcm" else "texc"
    return "${kind}_${CompressedTextureCacheCodec.CACHE_VERSION_TAG}_${usage.cacheTag}_${id}_${targetMaxDimension}_${profile.cacheKeySuffix}"
}
