package app.linkpoint.core.scene

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.net.FailureTombstone
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal fun MeshSliceDownloader.failureHelper(id: UUID): Throwable? {
    val now = clock()
    synchronized(failureLock) {
        explicitCooldowns[id]?.let { cd ->
            return if (now < cd.untilMs) cd.tombstone.toThrowable() else null
        }
    }
    return failures.get(id)
}

/** Returns an active cooling-down failure for [id] unless [forceRetry] is true. */
internal fun MeshSliceDownloader.activeFailureForRequestHelper(id: UUID, forceRetry: Boolean): Throwable? {
    if (forceRetry) {
        clearFailure(id)
        return null
    }
    val now = clock()
    synchronized(failureLock) {
        explicitCooldowns[id]?.let { cd ->
            if (now < cd.untilMs) {
                return cd.tombstone.toThrowable()
            }
            val _ = explicitCooldowns.remove(id)
            failures.remove(id)
            return null
        }
    }
    return failures.get(id)
}

internal fun MeshSliceDownloader.clearFailure(id: UUID) {
    synchronized(failureLock) {
        val _ = explicitCooldowns.remove(id)
        failures.remove(id)
    }
}

internal fun MeshSliceDownloader.recordFailure(id: UUID, err: Throwable, retryAfterDelayMs: Long?, reqGen: Long) {
    if (generation.get() != reqGen) return
    val unwrapped = if (err is MeshSliceDownloader.RetryAfterFailureException) err.causeError else err
    if (!FailureTombstone.isCacheable(unwrapped)) return
    val tombstone = FailureTombstone.from(unwrapped) ?: return
    synchronized(failureLock) {
        if (generation.get() != reqGen) return
        val _ = failures.record(id, unwrapped)
        if (retryAfterDelayMs != null) {
            explicitCooldowns[id] = MeshSliceDownloader.ExplicitCooldown(
                tombstone = tombstone,
                untilMs = clock() + retryAfterDelayMs,
            )
        } else {
            val _ = explicitCooldowns.remove(id)
        }
    }
}

/**
 * Pure RAM-only check for [MeshFetcher.peek] and [MeshFetcher.peekNonBlocking].
 * Never performs disk I/O or network requests.
 */
internal fun MeshSliceDownloader.peekReadyPayloadHelper(id: UUID, preferredLod: String): MeshSlicePayload? {
    ramOpaque[id]?.let { raw ->
        touchRamKey(MeshSliceDownloader.opaqueRamKey(id))
        return MeshSlicePayload.OpaqueFullBody(raw)
    }
    val cachedHeader = ramHeaders[id] ?: return null
    val order = cachedHeader.header.lodFallbackOrder(preferredLod)
    for (lod in order) {
        val lodBytes = ramSlices[id to lod] ?: continue
        val skinBytes = if (cachedHeader.header.skinRange != null) {
            ramSlices[id to MeshSliceDownloader.SKIN_SLICE_NAME] ?: continue
        } else {
            null
        }
        touchRamKey(MeshSliceDownloader.headerRamKey(id))
        touchRamKey(MeshSliceDownloader.sliceRamKey(id, lod))
        if (skinBytes != null) touchRamKey(MeshSliceDownloader.sliceRamKey(id, MeshSliceDownloader.SKIN_SLICE_NAME))
        return MeshSlicePayload.Sliced(
            header = cachedHeader.header,
            rawHeaderBytes = cachedHeader.rawBytes,
            resolvedLod = lod,
            lodBytes = lodBytes,
            skinBytes = skinBytes,
            headerFromDisk = false,
            lodFromDisk = false,
            skinFromDisk = false,
            expectedDirGen = null,
        )
    }
    return null
}

/** Returns UUIDs currently having a complete RAM header (or opaque body) for [MeshFetcher.loadedMeshes]. */
internal fun MeshSliceDownloader.completedRamIdsHelper(): Set<UUID> {
    val ids = LinkedHashSet<UUID>(ramHeaders.size + ramOpaque.size)
    ids.addAll(ramHeaders.keys)
    ids.addAll(ramOpaque.keys)
    // The null UUID names no mesh; never surface a poisoned RAM
    // entry for it to snapshot consumers.
    ids.removeIf { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
    return ids
}

/**
 * Persists validated LOD (and optional valid skin) slices to [DiskByteCache] AFTER [LlMesh.decodeSlice]
 * succeeds so corrupted bytes can never poison the disk cache.
 */
internal suspend fun MeshSliceDownloader.persistValidatedSlicesHelper(
    id: UUID,
    payload: MeshSlicePayload.Sliced,
    persistSkin: Boolean,
) {
    val dc = diskCache?.takeIf { it.enabled } ?: return
    val dirGen = payload.expectedDirGen
    withContext(ioDispatcher) {
        if (!payload.lodFromDisk && payload.lodBytes.isNotEmpty()) {
            dc.put(MeshSliceDownloader.lodSliceDiskKey(id, payload.resolvedLod), payload.lodBytes, expectedDirGeneration = dirGen)
        }
        if (persistSkin && !payload.skinFromDisk && payload.skinBytes != null && payload.skinBytes.isNotEmpty()) {
            dc.put(MeshSliceDownloader.skinSliceDiskKey(id), payload.skinBytes, expectedDirGeneration = dirGen)
        }
    }
}

/**
 * Evicts corrupted RAM and disk slice (and optionally header) entries synchronously before a
 * single network recovery refetch.
 */
internal suspend fun MeshSliceDownloader.evictCorruptedSlicesHelper(
    id: UUID,
    lod: String,
    evictHeader: Boolean,
    evictSkin: Boolean,
    expectedDirGeneration: Long? = null,
) {
    removeRamSlice(id, lod)
    if (evictSkin) removeRamSlice(id, MeshSliceDownloader.SKIN_SLICE_NAME)
    if (evictHeader) {
        removeRamKey(MeshSliceDownloader.headerRamKey(id))
        ramHeaders.remove(id)
    }
    removeRamKey(MeshSliceDownloader.opaqueRamKey(id))
    ramOpaque.remove(id)

    val dc = diskCache?.takeIf { it.enabled } ?: return
    val dirGen = expectedDirGeneration ?: dc.dirGeneration()
    val keys = ArrayList<String>(3)
    keys += MeshSliceDownloader.lodSliceDiskKey(id, lod)
    if (evictSkin) keys += MeshSliceDownloader.skinSliceDiskKey(id)
    if (evictHeader) keys += MeshSliceDownloader.headerDiskKey(id)
    withContext(ioDispatcher) {
        val _ = runCatching { dc.removeKeys(keys, expectedDirGeneration = dirGen) }
    }
}

/** Non-suspending eviction used after a non-recoverable decode failure. */
internal fun MeshSliceDownloader.evictAsyncHelper(
    id: UUID,
    lod: String? = null,
    expectedDirGeneration: Long? = null,
) {
    if (lod != null) {
        removeRamSlice(id, lod)
    } else {
        for (l in LlMesh.LODS) removeRamSlice(id, l)
        removeRamSlice(id, MeshSliceDownloader.SKIN_SLICE_NAME)
        removeRamKey(MeshSliceDownloader.headerRamKey(id))
        ramHeaders.remove(id)
    }
    removeRamKey(MeshSliceDownloader.opaqueRamKey(id))
    ramOpaque.remove(id)

    val dc = diskCache?.takeIf { it.enabled } ?: return
    val dirGen = expectedDirGeneration ?: dc.dirGeneration()
    val keys = if (lod != null) {
        listOf(MeshSliceDownloader.lodSliceDiskKey(id, lod), MeshSliceDownloader.legacyDiskKey(id))
    } else {
        buildList {
            add(MeshSliceDownloader.headerDiskKey(id))
            for (l in LlMesh.LODS) add(MeshSliceDownloader.lodSliceDiskKey(id, l))
            add(MeshSliceDownloader.skinSliceDiskKey(id))
            add(MeshSliceDownloader.legacyDiskKey(id))
        }
    }
    scope.launch(ioDispatcher) {
        val _ = runCatching { dc.removeKeys(keys, expectedDirGeneration = dirGen) }
    }
}

internal fun MeshSliceDownloader.updateLimitsHelper(
    maxConcurrent: Int = this.maxConcurrent,
    maxPriorityConcurrent: Int = this.maxPriorityConcurrent,
    maxResponseBytes: Int = this.maxResponseBytes,
) {
    downloadGate.updateLimit(
        newLimit = maxConcurrent.coerceAtLeast(1),
        newReservedHighPriorityPermits = maxPriorityConcurrent.coerceAtLeast(1),
    )
    _maxResponseBytes = maxResponseBytes.coerceAtLeast(1)
}

internal fun MeshSliceDownloader.updateMaxCachedBytesHelper(newMaxCachedBytes: Long) {
    val clamped = newMaxCachedBytes.coerceAtLeast(0L)
    maxCachedBytes = clamped
    synchronized(failureLock) {
        failures.clear()
        explicitCooldowns.clear()
    }
    if (clamped >= Long.MAX_VALUE) return
    val evicted = ArrayList<String>()
    synchronized(ramLruLock) {
        if (ramLruBytes > clamped) {
            val it = ramLru.entries.iterator()
            while (ramLruBytes > clamped && it.hasNext()) {
                val entry = it.next()
                ramLruBytes = (ramLruBytes - entry.value).coerceAtLeast(0L)
                evicted += entry.key
                it.remove()
            }
        }
    }
    evictRamKeys(evicted)
}

internal fun MeshSliceDownloader.trimMemoryHelper(tier: MemoryTrimTier) {
    when (tier) {
        MemoryTrimTier.MODERATE -> return

        MemoryTrimTier.NORMAL -> {
            val limit = maxCachedBytes
            if (limit >= Long.MAX_VALUE) return
            val targetBytes = limit / 2L
            val evicted = ArrayList<String>()
            synchronized(ramLruLock) {
                if (ramLruBytes > targetBytes) {
                    val it = ramLru.entries.iterator()
                    while (ramLruBytes > targetBytes && it.hasNext()) {
                        val entry = it.next()
                        ramLruBytes = (ramLruBytes - entry.value).coerceAtLeast(0L)
                        evicted += entry.key
                        it.remove()
                    }
                }
            }
            evictRamKeys(evicted)
        }

        MemoryTrimTier.AGGRESSIVE -> {
            val allKeys = ArrayList<String>()
            synchronized(ramLruLock) {
                allKeys.addAll(ramLru.keys)
                ramLru.clear()
                ramLruBytes = 0L
            }
            evictRamKeys(allKeys)
            ramHeaders.clear()
            ramSlices.clear()
            ramOpaque.clear()
            synchronized(failureLock) {
                failures.clear()
                explicitCooldowns.clear()
            }
        }
    }
}

internal fun MeshSliceDownloader.clearHelper() {
    synchronized(ramLruLock) {
        val _ = generation.incrementAndGet()
        ramLru.clear()
        ramLruBytes = 0L
        ramHeaders.clear()
        ramSlices.clear()
        ramOpaque.clear()
    }
    synchronized(failureLock) {
        failures.clear()
        explicitCooldowns.clear()
    }
    val headerJobs = ArrayList(inFlightHeaders.values)
    inFlightHeaders.clear()
    val sliceJobs = ArrayList(inFlightSlices.values)
    inFlightSlices.clear()
    val physicsJobs = ArrayList(inFlightPhysicsSlices.values)
    inFlightPhysicsSlices.clear()
    for (entry in headerJobs) {
        if (!entry.deferred.isCompleted) entry.deferred.cancel()
    }
    for (entry in sliceJobs) {
        if (!entry.deferred.isCompleted) entry.deferred.cancel()
    }
    for (d in physicsJobs) {
        if (!d.isCompleted) d.cancel()
    }
}

internal fun MeshSliceDownloader.putRamHeader(id: UUID, header: LlMesh.Header, rawBytes: ByteArray, reqGen: Long) {
    val key = MeshSliceDownloader.headerRamKey(id)
    val evicted = synchronized(ramLruLock) {
        if (generation.get() != reqGen) return
        ramHeaders[id] = MeshSliceDownloader.CachedHeader(header, rawBytes)
        trackRamBytesLocked(key, rawBytes.size.toLong())
    }
    evictRamKeys(evicted)
}

internal fun MeshSliceDownloader.putRamSlice(id: UUID, sliceName: String, bytes: ByteArray, reqGen: Long) {
    val key = MeshSliceDownloader.sliceRamKey(id, sliceName)
    val evicted = synchronized(ramLruLock) {
        if (generation.get() != reqGen) return
        ramSlices[id to sliceName] = bytes
        trackRamBytesLocked(key, bytes.size.toLong())
    }
    evictRamKeys(evicted)
}

internal fun MeshSliceDownloader.putRamOpaque(id: UUID, bytes: ByteArray, reqGen: Long) {
    val key = MeshSliceDownloader.opaqueRamKey(id)
    val evicted = synchronized(ramLruLock) {
        if (generation.get() != reqGen) return
        ramOpaque[id] = bytes
        trackRamBytesLocked(key, bytes.size.toLong())
    }
    evictRamKeys(evicted)
}

internal fun MeshSliceDownloader.touchRamKey(key: String) {
    if (maxCachedBytes >= Long.MAX_VALUE) return
    synchronized(ramLruLock) {
        val _ = ramLru[key]
    }
}

internal fun MeshSliceDownloader.removeRamKey(key: String) {
    synchronized(ramLruLock) {
        ramLru.remove(key)?.let { prev ->
            ramLruBytes = (ramLruBytes - prev).coerceAtLeast(0L)
        }
    }
}

internal fun MeshSliceDownloader.removeRamSlice(id: UUID, sliceName: String) {
    synchronized(ramLruLock) {
        ramLru.remove(MeshSliceDownloader.sliceRamKey(id, sliceName))?.let { prev ->
            ramLruBytes = (ramLruBytes - prev).coerceAtLeast(0L)
        }
        ramSlices.remove(id to sliceName)
    }
}

internal fun MeshSliceDownloader.trackRamBytesLocked(key: String, bytes: Long): List<String> {
    val limit = maxCachedBytes
    if (limit >= Long.MAX_VALUE) return emptyList()
    val clamped = bytes.coerceAtLeast(0L)
    val evicted = ArrayList<String>()
    ramLru.remove(key)?.let { prev ->
        ramLruBytes = (ramLruBytes - prev).coerceAtLeast(0L)
    }
    ramLru[key] = clamped
    ramLruBytes += clamped
    if (ramLruBytes > limit) {
        val it = ramLru.entries.iterator()
        while (ramLruBytes > limit && it.hasNext()) {
            val entry = it.next()
            if (entry.key == key) continue
            ramLruBytes = (ramLruBytes - entry.value).coerceAtLeast(0L)
            evicted += entry.key
            it.remove()
        }
    }
    return evicted
}

internal fun MeshSliceDownloader.evictRamKeys(keys: List<String>) {
    for (k in keys) {
        when {
            k.startsWith("hdr:") -> {
                val id = runCatching { UUID.fromString(k.removePrefix("hdr:")) }.getOrNull()
                if (id != null) ramHeaders.remove(id)
            }

            k.startsWith("slice:") -> {
                val rest = k.removePrefix("slice:")
                val sep = rest.indexOf(':')
                if (sep > 0) {
                    val id = runCatching { UUID.fromString(rest.substring(0, sep)) }.getOrNull()
                    val sliceName = rest.substring(sep + 1)
                    if (id != null) ramSlices.remove(id to sliceName)
                }
            }

            k.startsWith("opaque:") -> {
                val id = runCatching { UUID.fromString(k.removePrefix("opaque:")) }.getOrNull()
                if (id != null) ramOpaque.remove(id)
            }
        }
    }
}
