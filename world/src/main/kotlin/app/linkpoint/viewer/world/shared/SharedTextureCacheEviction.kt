package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.LocalTextureRegistry
import java.util.UUID

internal fun <T : Any> SharedTextureCacheCoordinator<T>.handleLruEvictionImpl(
    victim: SharedTextureCacheCoordinator.LruEntryKey,
) {
    when (victim) {
        is SharedTextureCacheCoordinator.LruEntryKey.Asset -> {
            val key = victim.key
            val removed = textures.remove(key)
            val _ = assetHasAlpha.remove(key)
            val freedBytes = assetBytes.remove(key) ?: 0L
            adjustResidentBytes(key.id, -freedBytes)
            if (removed != null) {
                backend.destroyEvictedTexture(key.id, removed)
                recordGpuEviction(freedBytes)
            }
            val _ = residentFullKeys.remove(key)
            if (!hasAnyMediaResident(key.id) && !hasAnyFullNonMediaResident(key.id)) {
                val _ = residentFullIds.remove(key.id)
            }
            if (!hasAnyNonMediaResident(key.id)) {
                val _ = queuedHints.remove(key.id)
            }
            refreshResidentHasAlpha(key.id)
            clearFrameEvictionExhausted()
        }

        is SharedTextureCacheCoordinator.LruEntryKey.Media -> {
            evictMediaInternal(victim.id, removeFromLru = false)
        }
    }
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.trimMemoryImpl(
    tier: MemoryTrimTier,
    protectActiveFrame: Boolean = true,
) {
    invalidateFrameActiveTextureIds()
    try {
        val safeBudget = budgetBytes.coerceAtLeast(0L)
        val targetBytes = when (tier) {
            MemoryTrimTier.MODERATE -> (safeBudget / 4L) * 3L
            MemoryTrimTier.NORMAL -> safeBudget / 2L
            MemoryTrimTier.AGGRESSIVE -> 0L
        }
        val allowEvictUsedThisFrame = tier == MemoryTrimTier.AGGRESSIVE && !protectActiveFrame
        val nowMs = clockMs()
        fun resolveActiveIds(): Set<UUID>? = if (protectActiveFrame && !allowEvictUsedThisFrame) {
            resolveFrameActiveTextureIds(nowMs)
        } else {
            null
        }
        if (tier == MemoryTrimTier.AGGRESSIVE) {
            if (mediaTextures.isNotEmpty()) {
                if (allowEvictUsedThisFrame) {
                    pruneMediaTextures(nowMs = nowMs, forceAll = true, protectedIds = null)
                } else {
                    val resolvedActiveIds = resolveActiveIds()
                    if (resolvedActiveIds != null) {
                        pruneMediaTextures(nowMs = nowMs, forceAll = true, protectedIds = resolvedActiveIds)
                    } else {
                        pruneMediaTextures(nowMs = nowMs, forceAll = false)
                    }
                }
            }
        } else {
            pruneMediaTextures(nowMs = nowMs, forceAll = false)
        }
        if (lru.bytesUsed > targetBytes) {
            val resolvedActiveIds = resolveActiveIds()
            val isProtected: ((SharedTextureCacheCoordinator.LruEntryKey) -> Boolean)? =
                resolvedActiveIds?.takeIf { it.isNotEmpty() }?.let { ids -> { key -> isActiveFrameProtected(key, ids) } }
            lru.evictToBudget(
                targetBytes = targetBytes,
                allowEvictUsedThisFrame = allowEvictUsedThisFrame,
                isProtected = isProtected,
                onEvict = ::handleLruEvictionImpl,
            )
            if (tier != MemoryTrimTier.AGGRESSIVE && resolvedActiveIds != null && lru.bytesUsed > targetBytes) {
                evictMediaToBudgetImpl(
                    targetTotalBytes = targetBytes,
                    incomingBytes = 0L,
                    activeIds = resolvedActiveIds,
                )
            }
        }
    } finally {
        invalidateFrameActiveTextureIds()
    }
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.evictInactiveOnRegionChangeImpl() {
    invalidateFrameActiveTextureIds()
    try {
        val nowMs = clockMs()
        val activeIds = resolveFrameActiveTextureIds(nowMs)
        if (mediaTextures.isNotEmpty()) {
            if (activeIds != null) {
                pruneMediaTextures(nowMs = nowMs, forceAll = true, protectedIds = activeIds)
            } else {
                pruneMediaTextures(nowMs = nowMs, forceAll = false)
            }
        }
        if (lru.bytesUsed > 0L) {
            val isProtected: ((SharedTextureCacheCoordinator.LruEntryKey) -> Boolean)? =
                activeIds?.takeIf { it.isNotEmpty() }?.let { ids -> { key -> isActiveFrameProtected(key, ids) } }
            lru.evictInactiveForRegionChange(
                isProtected = isProtected,
                onEvict = ::handleLruEvictionImpl,
            )
        }
    } finally {
        invalidateFrameActiveTextureIds()
    }
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.evictForImpl(
    incomingBytes: Long,
    protectedMediaId: UUID? = null,
) {
    if (lru.bytesUsed + incomingBytes <= budgetBytes) return
    val nowMs = clockMs()
    if (incomingBytes == 0L &&
        frameEvictionExhausted &&
        (frameEvictionExhaustedProtectedMediaId == null || frameEvictionExhaustedProtectedMediaId == protectedMediaId)
    ) {
        val exhaustionFresh = frameEvictionExhaustedAtMs != Long.MIN_VALUE &&
            kotlin.math.abs(nowMs - frameEvictionExhaustedAtMs) < SharedTextureCacheCoordinator.ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS
        val activeCacheFresh = !cachedFrameActiveTextureIdsValid ||
            kotlin.math.abs(nowMs - cachedFrameActiveTextureIdsAtMs) < SharedTextureCacheCoordinator.ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS
        if (exhaustionFresh && activeCacheFresh) {
            return
        }
        invalidateFrameActiveTextureIds()
    }
    val activeIds = resolveFrameActiveTextureIds(nowMs)
    val isProtected: ((SharedTextureCacheCoordinator.LruEntryKey) -> Boolean)? =
        if (activeIds.isNullOrEmpty() && protectedMediaId == null) {
            null
        } else {
            { key ->
                (activeIds != null && isActiveFrameProtected(key, activeIds)) ||
                    (protectedMediaId != null && key is SharedTextureCacheCoordinator.LruEntryKey.Media && key.id == protectedMediaId)
            }
        }
    evictionLruScanCountForTest++
    lru.evictFor(incomingBytes, budgetBytes, isProtected = isProtected, onEvict = ::handleLruEvictionImpl)
    if (activeIds != null && lru.bytesUsed + incomingBytes > budgetBytes) {
        evictMediaToBudgetImpl(
            targetTotalBytes = budgetBytes,
            incomingBytes = incomingBytes,
            activeIds = activeIds,
            protectedMediaId = protectedMediaId,
        )
    }
    if (lru.bytesUsed > budgetBytes) {
        frameEvictionExhausted = true
        frameEvictionExhaustedAtMs = nowMs
        frameEvictionExhaustedProtectedMediaId =
            if (activeIds != null &&
                protectedMediaId != null &&
                protectedMediaId !in activeIds &&
                hasAnyMediaResident(protectedMediaId)
            ) {
                protectedMediaId
            } else {
                null
            }
    } else {
        clearFrameEvictionExhausted()
    }
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.evictMediaToBudgetImpl(
    targetTotalBytes: Long,
    incomingBytes: Long,
    activeIds: Set<UUID>?,
    protectedMediaId: UUID? = null,
) {
    if (lru.bytesUsed + incomingBytes <= targetTotalBytes) return
    if (mediaTextures.isEmpty()) return
    val candidates = mediaTextures.keys
        .mapTo(LinkedHashSet()) { it.id }
        .asSequence()
        .filter { id ->
            id != protectedMediaId &&
                (activeIds == null || id !in activeIds) &&
                !lru.isUsedThisFrame(SharedTextureCacheCoordinator.LruEntryKey.Media(id))
        }
        .sortedBy { id -> mediaLastUsed[id] ?: Long.MIN_VALUE }
        .toList()
    for (id in candidates) {
        if (lru.bytesUsed + incomingBytes <= targetTotalBytes) break
        evictMediaInternal(id, removeFromLru = true)
    }
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.evictTextureImpl(id: UUID): Boolean {
    val matchingKeys = textures.keys.filter { it.id == id }
    val _ = queuedHints.remove(id)
    if (LocalTextureRegistry.isLocalTextureId(id)) {
        fetcher.evictLocalPrepared(id)
    }
    if (matchingKeys.isEmpty()) return false
    for (key in matchingKeys) {
        evictResident(key)
    }
    return true
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.evictLocalTexturesImpl(): Int {
    val localKeys = textures.keys.filter { LocalTextureRegistry.isLocalTextureId(it.id) }
    val localHintIds = queuedHints.keys.filter { LocalTextureRegistry.isLocalTextureId(it) }
    for (id in localHintIds) {
        val _ = queuedHints.remove(id)
    }
    for (key in localKeys) {
        evictResident(key)
    }
    fetcher.evictAllLocalPrepared()
    return localKeys.size
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.flushCachedTexturesImpl() {
    loadQueue.clear()
    queuedHints.clear()
    clearReadyEvents()
    clearFailedEvents()
    val evicted = textures.entries.toList()
    textures.clear()
    assetHasAlpha.clear()
    residentFullKeys.clear()
    val it = residentFullIds.iterator()
    while (it.hasNext()) {
        if (!hasAnyMediaResident(it.next())) {
            it.remove()
        }
    }
    for ((key, _) in evicted) {
        val freedBytes = assetBytes.remove(key) ?: lru.bytesOf(SharedTextureCacheCoordinator.LruEntryKey.Asset(key))
        adjustResidentBytes(key.id, -freedBytes)
        lru.remove(SharedTextureCacheCoordinator.LruEntryKey.Asset(key))
        refreshResidentHasAlpha(key.id)
        recordGpuEviction(freedBytes)
    }
    for ((key, texture) in evicted) {
        backend.destroyEvictedTexture(key.id, texture)
    }
    clearFrameEvictionExhausted()
}

internal fun <T : Any> SharedTextureCacheCoordinator<T>.teardownImpl(destroyBackendResources: Boolean) {
    synchronized(completionEventLock) {
        destroyed = true
    }
    fetcher.removeCompletionListener(fetcherCompletionListener)
    collectActiveTextureIds = null
    collectActiveTextureIdsInto = null
    invalidateFrameActiveTextureIds()
    activeTextureIdsScratch.clear()
    clearReadyEvents()
    clearFailedEvents()
    loadQueue.clear()
    queuedHints.clear()
    if (destroyBackendResources) {
        for (t in textures.values) backend.destroyOnTeardown(t)
    }
    textures.clear()
    assetBytes.clear()
    assetHasAlpha.clear()
    residentBytesById.clear()
    residentHasAlphaById.clear()
    residentInfoById.clear()
    residentFullKeys.clear()
    residentFullIds.clear()
    lru.clear()
    if (destroyBackendResources) {
        for (t in mediaTextures.values) backend.destroyOnTeardown(t)
    }
    mediaTextures.clear()
    residentMediaKeys.clear()
    mediaSizes.clear()
    mediaBytes.clear()
    mediaLastUsed.clear()
    mediaBytesUsed = 0L
}
