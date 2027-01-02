package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.CoreTrace
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import java.util.UUID

internal fun <T : Any> SharedTextureCacheCoordinator<T>.updateMediaFrameImpl(
    id: UUID,
    frameData: MediaFrame,
    backgroundColorArgb: Int,
    clearFirst: Boolean,
): Boolean {
    if (id == FaceAppearance.NULL_ID) return false
    if (!frameData.isValid) return false
    val maxDim = backend.maxMediaDimension().coerceIn(1, ObjectMediaPlayback.MAX_TEXTURE_SIZE)
    val targetW = frameData.textureWidth.coerceIn(1, maxDim)
    val targetH = frameData.textureHeight.coerceIn(1, maxDim)
    val targetColorSpaces = activeMediaColorSpaces()
    val size = mediaSizes[id]
    val mediaKey = SharedTextureCacheCoordinator.LruEntryKey.Media(id)
    val hadExisting = hasAnyMediaResident(id)
    val needsRecreate =
        size == null ||
            size.first != targetW ||
            size.second != targetH ||
            clearFirst ||
            targetColorSpaces.any { cs ->
                val existing = mediaTextures[SharedTextureCacheCoordinator.MediaTextureKey(id, cs)]
                existing == null || backend.mediaTextureExceedsCap(existing)
            }
    if (needsRecreate) {
        var oldTotalBytes = 0L
        for (cs in TextureColorSpace.entries) {
            oldTotalBytes += mediaBytes[SharedTextureCacheCoordinator.MediaTextureKey(id, cs)] ?: 0L
        }
        val estimatedNewTotalBytes = targetW.toLong() * targetH.toLong() * 4L * targetColorSpaces.size
        if (hadExisting) {
            // Protect the entry being replaced from self-eviction during budget enforcement.
            lru.recordTouch(mediaKey)
        }
        evictFor((estimatedNewTotalBytes - oldTotalBytes).coerceAtLeast(0L), protectedMediaId = id)
        val created = ArrayList<Pair<SharedTextureCacheCoordinator.MediaTextureKey, T>>(targetColorSpaces.size)
        try {
            for (cs in targetColorSpaces) {
                val replacement = backend.createMediaTexture(
                    targetW,
                    targetH,
                    backgroundColorArgb,
                    cs,
                )
                if (!backend.isValid(replacement)) {
                    for ((_, sibling) in created) {
                        backend.destroyOnTeardown(sibling)
                    }
                    return false
                }
                created += SharedTextureCacheCoordinator.MediaTextureKey(id, cs) to replacement
            }
        } catch (err: Throwable) {
            for ((_, sibling) in created) {
                backend.destroyOnTeardown(sibling)
            }
            throw err
        }
        var newTotalBytes = 0L
        val variantBytes = LongArray(created.size)
        for (i in created.indices) {
            val bytes = backend.estimateMediaBytes(
                created[i].second,
                targetW,
                targetH,
            ).coerceAtLeast(0L)
            variantBytes[i] = bytes
            newTotalBytes += bytes
        }
        if (newTotalBytes > estimatedNewTotalBytes) {
            evictFor(newTotalBytes - estimatedNewTotalBytes, protectedMediaId = id)
        }
        for (i in created.indices) {
            val (key, replacement) = created[i]
            val bytes = variantBytes[i]
            mediaTextures[key]?.let { existing ->
                backend.destroyReplacedMedia(id, existing, replacement)
            }
            val prevBytes = mediaBytes.remove(key) ?: 0L
            mediaBytesUsed = (mediaBytesUsed - prevBytes + bytes).coerceAtLeast(0L)
            adjustResidentBytes(id, bytes - prevBytes)
            mediaTextures[key] = replacement
            val _ = residentMediaKeys.add(key)
            mediaBytes[key] = bytes
        }
        val _ = residentFullIds.add(id)
        refreshResidentHasAlpha(id)
        mediaSizes[id] = targetW to targetH
        updateResidentInfo(
            id = id,
            width = targetW,
            height = targetH,
            targetMaxDimension = maxOf(targetW, targetH),
            isPreviewMip = false,
        )
        if (hadExisting) {
            lru.recordResize(mediaKey, newTotalBytes)
        } else {
            lru.recordInsert(mediaKey, newTotalBytes, markUsedThisFrame = true)
            invalidateFrameActiveTextureIds()
        }
    } else {
        lru.recordTouch(mediaKey)
        evictFor(0L, protectedMediaId = id)
    }
    for (cs in targetColorSpaces) {
        val tex = mediaTextures[SharedTextureCacheCoordinator.MediaTextureKey(id, cs)] ?: return false
        CoreTrace.section("Linkpoint.GpuMediaUpload") {
            backend.uploadMediaSubRect(tex, frameData)
        }
    }
    mediaLastUsed[id] = clockMs()
    return true
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.pruneMediaTexturesImpl(
    nowMs: Long,
    forceAll: Boolean = false,
    protectedIds: Set<UUID>? = null,
) {
    val stale: Collection<UUID> = if (forceAll) {
        if (mediaTextures.isEmpty()) return
        val allIds = mediaTextures.keys.mapTo(LinkedHashSet()) { it.id }
        if (protectedIds.isNullOrEmpty()) {
            allIds
        } else {
            allIds.filter { it !in protectedIds }
        }
    } else {
        if (mediaLastUsed.isEmpty()) return
        var candidates: MutableList<UUID>? = null
        for ((id, lastUsedMs) in mediaLastUsed) {
            if ((protectedIds == null || id !in protectedIds) &&
                nowMs - lastUsedMs > ObjectMediaPlayback.MAX_INACTIVE_MS
            ) {
                if (candidates == null) candidates = ArrayList()
                candidates += id
            }
        }
        candidates ?: return
    }
    val activeIds = if (!forceAll && protectedIds == null) resolveFrameActiveTextureIds(nowMs) else null
    for (id in stale) {
        if (activeIds != null && id in activeIds) {
            mediaLastUsed[id] = nowMs
            continue
        }
        evictMediaInternal(id, removeFromLru = true)
    }
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.evictOversizedMediaTexturesImpl() {
    if (mediaTextures.isEmpty()) return
    var oversized: MutableSet<UUID>? = null
    for ((key, texture) in mediaTextures) {
        if (backend.mediaTextureExceedsCap(texture)) {
            if (oversized == null) oversized = LinkedHashSet()
            val _ = oversized.add(key.id)
        }
    }
    if (oversized == null) return
    for (id in oversized) {
        evictMediaInternal(id, removeFromLru = true)
    }
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.evictMediaInternal(
    id: UUID,
    removeFromLru: Boolean,
) {
    if (removeFromLru) {
        lru.remove(SharedTextureCacheCoordinator.LruEntryKey.Media(id))
    }
    for (cs in TextureColorSpace.entries) {
        val key = SharedTextureCacheCoordinator.MediaTextureKey(id, cs)
        val removed = mediaTextures.remove(key)
        val _ = residentMediaKeys.remove(key)
        val freedBytes = mediaBytes.remove(key) ?: 0L
        mediaBytesUsed = (mediaBytesUsed - freedBytes).coerceAtLeast(0L)
        adjustResidentBytes(id, -freedBytes)
        if (removed != null) {
            backend.destroyPrunedMedia(id, removed)
            recordGpuEviction(freedBytes)
        }
    }
    if (!hasAnyFullNonMediaResident(id)) {
        val _ = residentFullIds.remove(id)
    }
    val _ = mediaSizes.remove(id)
    val _ = mediaLastUsed.remove(id)
    refreshResidentHasAlpha(id)
    clearFrameEvictionExhausted()
}
