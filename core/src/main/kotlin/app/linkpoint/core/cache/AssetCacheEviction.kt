package app.linkpoint.core.cache

import java.io.File
import java.io.IOException
import kotlin.math.roundToLong

internal data class InactiveGridSummary(
    val bytesUsed: Long,
    val populatedCount: Int,
    val entries: List<GridCacheSummary> = emptyList(),
)

internal data class InactiveEvictionUnit(
    val gridKey: String,
    val gridDir: File,
    val target: File,
    val isAtomicDir: Boolean,
    val purgePriority: Int,
    val lastModifiedMs: Long,
    val sizeBytes: Long,
    val fileCount: Int,
)

internal data class InactiveScanRequest(
    val gridsRoot: File,
    val activeGridKey: String,
    val topologyGeneration: Long,
    val cachedSummary: InactiveGridSummary?,
)

internal fun AssetCacheManager.autoPurgeIfNeededInternal(
    nowMs: Long = System.currentTimeMillis(),
    forceSweep: Boolean = false,
    shouldAbort: () -> Boolean = { false },
): AutoPurgeSummary = synchronized(purgeLock) {
    val startGeneration = mutationGeneration.get()
    val effectiveAbort: () -> Boolean = { shouldAbort() || mutationGeneration.get() != startGeneration }
    if (effectiveAbort()) {
        return AutoPurgeSummary(diskPressureActive = diskPressureState)
    }
    val (currentPolicy, initialRootDir) = synchronized(lock) { policy to rootDir }
    val freeDisk = queryFreeDiskBytes(initialRootDir)
    if (effectiveAbort()) {
        val (currentRootDir, currentMinFreeDiskBytes) = synchronized(lock) { rootDir to policy.minFreeDiskBytes }
        val currentPressure = updateDiskPressureState(queryFreeDiskBytes(currentRootDir), currentMinFreeDiskBytes)
        return AutoPurgeSummary(diskPressureActive = currentPressure)
    }
    val diskPressure = updateDiskPressureState(freeDisk, currentPolicy.minFreeDiskBytes)
    if (!currentPolicy.autoPurgeEnabled && !forceSweep) {
        return AutoPurgeSummary(diskPressureActive = diskPressure)
    }

    var reclaimed = PurgeResult()
    var reason = PurgeReason.NONE

    // 1. Stale age sweep: evict untouched assets older than maxAssetAgeMs (inactive grids first, then active buckets).
    if (currentPolicy.maxAssetAgeMs > 0L && !effectiveAbort()) {
        val cutoff = nowMs - currentPolicy.maxAssetAgeMs
        if (cutoff > 0L) {
            reclaimed += purgeStaleInactiveGrids(cutoff, effectiveAbort)
            for (managed in allManagedDiskCaches()) {
                if (effectiveAbort()) break
                reclaimed += synchronized(mutationLock) {
                    if (effectiveAbort()) {
                        PurgeResult()
                    } else {
                        managed.cache.purgeOlderThan(cutoff)
                    }
                }
            }
            if (!effectiveAbort()) {
                reclaimed += purgeExternalBucketsOlderThan(cutoff, effectiveAbort)
            }
            if (reclaimed.filesRemoved > 0) {
                reason = PurgeReason.STALE_AGE
            }
        }
    }

    // 2. Low free disk space threshold: reclaim enough bytes to restore minFreeDiskBytes + 15% buffer.
    if (!effectiveAbort()) {
        val afterAgeRootDir = synchronized(lock) { rootDir }
        val afterAgeFreeDisk = queryFreeDiskBytes(afterAgeRootDir)
        val liveFreeDisk = if (afterAgeRootDir.absolutePath == initialRootDir.absolutePath) {
            maxOf(afterAgeFreeDisk, freeDisk + reclaimed.bytesFreed)
        } else {
            afterAgeFreeDisk
        }
        if (currentPolicy.minFreeDiskBytes > 0L && liveFreeDisk < currentPolicy.minFreeDiskBytes && !effectiveAbort()) {
            val safetyHeadroom = safetyHeadroomBytes(currentPolicy.minFreeDiskBytes)
            val bytesNeeded = (currentPolicy.minFreeDiskBytes + safetyHeadroom - liveFreeDisk).coerceAtLeast(0L)
            val freedForDisk = reclaimBytesTiered(
                bytesToFree = bytesNeeded,
                shouldAbort = effectiveAbort,
                allowPreservedEviction = true,
            )
            reclaimed += freedForDisk
            if (freedForDisk.filesRemoved > 0) {
                reason = PurgeReason.LOW_DISK_SPACE
            }
        }
    }

    // 3. Global multi-grid cache budget high-water mark: when total usage across all grids reaches
    //    highWaterRatio (or forceSweep), trim oldest expendable assets down to lowWaterRatio.
    if (!effectiveAbort()) {
        val currentTotalLimit = synchronized(lock) { totalLimitBytes }
        val totalUsedNow = allGridsTotalBytesUsed(effectiveAbort)
        val highWaterBytes = (currentTotalLimit.toDouble() * currentPolicy.highWaterRatio.toDouble()).roundToLong()
        val lowWaterBytes = (currentTotalLimit.toDouble() * currentPolicy.lowWaterRatio.toDouble()).roundToLong()
        if (!effectiveAbort() && currentTotalLimit > 0L && (totalUsedNow > highWaterBytes || (forceSweep && totalUsedNow > lowWaterBytes))) {
            val overflow = (totalUsedNow - lowWaterBytes).coerceAtLeast(0L)
            val freedForBudget = reclaimBytesTiered(
                bytesToFree = overflow,
                shouldAbort = effectiveAbort,
                allowPreservedEviction = false,
            )
            reclaimed += freedForBudget
            if (freedForBudget.filesRemoved > 0 && reason != PurgeReason.LOW_DISK_SPACE) {
                reason = if (forceSweep && totalUsedNow <= highWaterBytes) {
                    PurgeReason.MANUAL_MAINTENANCE
                } else {
                    PurgeReason.CACHE_HIGH_WATER
                }
            }
        }
    }

    val (finalRootDir, finalMinFreeDiskBytes) = synchronized(lock) {
        if (reclaimed.filesRemoved > 0) {
            totalAutoPurgedFiles += reclaimed.filesRemoved
            totalAutoPurgedBytes += reclaimed.bytesFreed
            lastAutoPurgeMs = nowMs
            lastPurgeReason = reason
        }
        rootDir to policy.minFreeDiskBytes
    }

    val finalFreeDisk = queryFreeDiskBytes(finalRootDir)
    val finalFree = if (!effectiveAbort() && finalRootDir.absolutePath == initialRootDir.absolutePath) {
        maxOf(finalFreeDisk, freeDisk + reclaimed.bytesFreed)
    } else {
        finalFreeDisk
    }
    val finalPressure = updateDiskPressureState(finalFree, finalMinFreeDiskBytes)
    AutoPurgeSummary(
        filesRemoved = reclaimed.filesRemoved,
        bytesFreed = reclaimed.bytesFreed,
        reason = reason,
        timestampMs = if (reclaimed.filesRemoved > 0) nowMs else 0L,
        diskPressureActive = finalPressure,
    )
}

private fun safetyHeadroomBytes(minFreeDiskBytes: Long): Long = (minFreeDiskBytes / 6L).coerceAtMost(128L * AssetCacheManager.BYTES_PER_MIB)

internal fun AssetCacheManager.updateDiskPressureState(freeDiskBytes: Long, minFreeDiskBytes: Long): Boolean = synchronized(lock) {
    val next = if (minFreeDiskBytes <= 0L) {
        false
    } else if (diskPressureState) {
        freeDiskBytes < minFreeDiskBytes + safetyHeadroomBytes(minFreeDiskBytes)
    } else {
        freeDiskBytes < minFreeDiskBytes
    }
    diskPressureState = next
    next
}

internal fun AssetCacheManager.enforceGlobalBudgetInternal() {
    synchronized(purgeLock) {
        val startGeneration = mutationGeneration.get()
        val shouldAbort: () -> Boolean = { mutationGeneration.get() != startGeneration }
        val (limits, currentTotalLimit) = synchronized(lock) {
            computeBucketLimitsLocked() to totalLimitBytes
        }
        applyBucketLimits(limits)
        if (shouldAbort()) return
        val overflow = (allGridsTotalBytesUsed(shouldAbort) - currentTotalLimit).coerceAtLeast(0L)
        if (overflow <= 0L || shouldAbort()) return
        val _ = reclaimBytesTiered(
            bytesToFree = overflow,
            shouldAbort = shouldAbort,
            allowPreservedEviction = false,
        )
    }
}

internal fun AssetCacheManager.reclaimBytesInternal(
    bytesToFree: Long,
    shouldAbort: () -> Boolean = { false },
): PurgeResult = synchronized(purgeLock) {
    val startGeneration = mutationGeneration.get()
    val effectiveAbort: () -> Boolean = { shouldAbort() || mutationGeneration.get() != startGeneration }
    if (bytesToFree <= 0L || effectiveAbort()) return@synchronized PurgeResult()
    val freed = reclaimBytesTiered(
        bytesToFree = bytesToFree,
        shouldAbort = effectiveAbort,
        allowPreservedEviction = false,
    )
    if (freed.filesRemoved > 0) {
        synchronized(lock) {
            totalAutoPurgedFiles += freed.filesRemoved
            totalAutoPurgedBytes += freed.bytesFreed
            lastAutoPurgeMs = System.currentTimeMillis()
            lastPurgeReason = PurgeReason.LOW_DISK_SPACE
        }
    }
    freed
}

private fun AssetCacheManager.reclaimBytesTiered(
    bytesToFree: Long,
    shouldAbort: () -> Boolean = { false },
    allowPreservedEviction: Boolean = false,
): PurgeResult {
    if (bytesToFree <= 0L || shouldAbort()) return PurgeResult()
    var remaining = bytesToFree
    var total = PurgeResult()

    // Tier 1: Reclaim oldest assets from inactive grids in (CacheBucket.purgePriority, lastModified) order
    // (treating auxiliary journaled dirs as atomic units) before touching the active grid.
    val tier1 = purgeInactiveGrids(remaining, shouldAbort)
    total += tier1
    remaining = (remaining - tier1.bytesFreed).coerceAtLeast(0L)

    // Tier 2a: Reclaim from expendable non-bucket external storage contributors
    // (CLEARED_ON_GRID_CLEAR and CLEARED_ON_ALL_GRIDS_CLEAR) in contributor purgePriority order, off lock.
    if (remaining > 0L && !shouldAbort()) {
        val tier2a = reclaimExternalStorageContributors(
            bytesToFree = remaining,
            shouldAbort = shouldAbort,
            preservedOnly = false,
        )
        total += tier2a
        remaining = (remaining - tier2a.bytesFreed).coerceAtLeast(0L)
    }

    // Tier 2b: Reclaim from active-grid external caches (downloads_http, downloads_coil, streaming)
    // in CacheBucket.purgePriority order.
    if (remaining > 0L && !shouldAbort()) {
        val tier2b = reclaimExternalBuckets(remaining, shouldAbort)
        total += tier2b
        remaining = (remaining - tier2b.bytesFreed).coerceAtLeast(0L)
    }

    // Tier 3: Reclaim from active-grid managed DiskByteCache buckets only when Tier 1 and Tier 2
    // cannot satisfy the target byte reduction.
    if (remaining > 0L && !shouldAbort()) {
        val tier3 = purgeOldestAcrossBuckets(remaining, shouldAbort)
        total += tier3
        remaining = (remaining - tier3.bytesFreed).coerceAtLeast(0L)
    }

    // Tier 4: Emergency last-resort reclamation of PRESERVED_ON_MANUAL_CLEAR contributors in
    // contributor purgePriority order, gated strictly to LOW_DISK_SPACE emergencies.
    if (allowPreservedEviction && remaining > 0L && !shouldAbort()) {
        total += reclaimExternalStorageContributors(
            bytesToFree = remaining,
            shouldAbort = shouldAbort,
            preservedOnly = true,
        )
    }
    return total
}

private fun AssetCacheManager.reclaimExternalStorageContributors(
    bytesToFree: Long,
    shouldAbort: () -> Boolean = { false },
    preservedOnly: Boolean,
): PurgeResult {
    if (bytesToFree <= 0L || externalStorageContributors.isEmpty() || shouldAbort()) return PurgeResult()
    var remaining = bytesToFree
    var total = PurgeResult()
    val matchingContributors = externalStorageContributors
        .filter { contributor ->
            val isPreserved = contributor.clearLifecycle == ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR
            if (preservedOnly) isPreserved else !isPreserved
        }
        .sortedBy { it.purgePriority }
    for (contributor in matchingContributors) {
        if (remaining <= 0L || shouldAbort()) break
        val reclaimable = contributor.reclaimPolicy as? ExternalStorageReclaimPolicy.Reclaimable ?: continue
        val res = runCatching { reclaimable.reclaimer(remaining) }.getOrDefault(PurgeResult())
        if (res.filesRemoved > 0 || res.bytesFreed > 0L) {
            total += res
            remaining = (remaining - res.bytesFreed).coerceAtLeast(0L)
        }
    }
    return total
}

internal fun AssetCacheManager.externalContributorsBytesUsedOffLock(): Long {
    if (externalStorageContributors.isEmpty()) return 0L
    var sum = 0L
    for (contributor in externalStorageContributors) {
        val contributorSnapshot = runCatching { contributor.readSnapshot() }
            .getOrDefault(ExternalStorageSnapshot())
        sum += contributorSnapshot.sharedBytes.coerceAtLeast(0L)
        for (bytes in contributorSnapshot.perGridBytes.values) {
            sum += bytes.coerceAtLeast(0L)
        }
    }
    return sum
}

private fun AssetCacheManager.reclaimExternalBuckets(
    bytesToFree: Long,
    shouldAbort: () -> Boolean = { false },
): PurgeResult {
    if (bytesToFree <= 0L || shouldAbort()) return PurgeResult()
    var remaining = bytesToFree
    var total = PurgeResult()
    for (bucket in CacheBucket.entries.sortedBy { it.purgePriority }) {
        if (remaining <= 0L || shouldAbort()) break
        val res = synchronized(mutationLock) {
            if (shouldAbort()) {
                PurgeResult()
            } else {
                runCatching { externalReclaimer(bucket, remaining) }.getOrDefault(PurgeResult())
            }
        }
        if (res.filesRemoved > 0 || res.bytesFreed > 0L) {
            total += res
            remaining = (remaining - res.bytesFreed).coerceAtLeast(0L)
        }
    }
    return total
}

private fun AssetCacheManager.purgeExternalBucketsOlderThan(
    cutoffEpochMs: Long,
    shouldAbort: () -> Boolean = { false },
): PurgeResult {
    if (cutoffEpochMs <= 0L || shouldAbort()) return PurgeResult()
    var total = PurgeResult()
    for (bucket in CacheBucket.entries.sortedBy { it.purgePriority }) {
        if (shouldAbort()) break
        val res = synchronized(mutationLock) {
            if (shouldAbort()) {
                PurgeResult()
            } else {
                runCatching { externalAgePurger(bucket, cutoffEpochMs) }.getOrDefault(PurgeResult())
            }
        }
        if (res.filesRemoved > 0 || res.bytesFreed > 0L) {
            total += res
        }
    }
    return total
}

private fun AssetCacheManager.purgeStaleInactiveGrids(
    cutoffEpochMs: Long,
    shouldAbort: () -> Boolean = { false },
): PurgeResult {
    if (cutoffEpochMs <= 0L || shouldAbort()) return PurgeResult()
    val (gridsRoot, currentActiveKey) = synchronized(lock) {
        File(baseRootDir, AssetCacheManager.GRIDS_DIR_NAME) to activeGridKey
    }
    val units = collectInactiveEvictionUnits(gridsRoot, currentActiveKey, shouldAbort)
    if (units.isEmpty() || shouldAbort()) return PurgeResult()

    var total = PurgeResult()
    val skippedGrids = HashSet<String>()
    val touchedGrids = LinkedHashMap<String, File>()
    for (unit in units) {
        if (shouldAbort()) break
        if (unit.lastModifiedMs >= cutoffEpochMs) continue
        val deleted = deleteInactiveUnit(
            unit = unit,
            gridsRoot = gridsRoot,
            skippedGrids = skippedGrids,
            shouldAbort = shouldAbort,
            maxLastModifiedExclusiveMs = cutoffEpochMs,
        )
        if (deleted.filesRemoved > 0) {
            total += deleted
            touchedGrids[unit.gridKey] = unit.gridDir
        }
    }
    if (touchedGrids.isNotEmpty()) {
        if (!shouldAbort()) {
            cleanupEmptyInactiveGridDirs(touchedGrids, gridsRoot, skippedGrids, shouldAbort)
        }
        synchronized(lock) {
            invalidateInactiveGridSummaryLocked()
        }
    }
    return total
}

private fun AssetCacheManager.purgeInactiveGrids(
    bytesToFree: Long,
    shouldAbort: () -> Boolean = { false },
): PurgeResult {
    if (bytesToFree <= 0L || shouldAbort()) return PurgeResult()
    val (gridsRoot, currentActiveKey) = synchronized(lock) {
        File(baseRootDir, AssetCacheManager.GRIDS_DIR_NAME) to activeGridKey
    }
    val units = collectInactiveEvictionUnits(gridsRoot, currentActiveKey, shouldAbort)
    if (units.isEmpty() || shouldAbort()) return PurgeResult()

    val ordered = units.sortedWith(
        compareBy<InactiveEvictionUnit>({ it.purgePriority }, { it.lastModifiedMs }, { it.target.path }),
    )
    var remaining = bytesToFree
    var total = PurgeResult()
    val skippedGrids = HashSet<String>()
    val touchedGrids = LinkedHashMap<String, File>()
    for (unit in ordered) {
        if (remaining <= 0L || shouldAbort()) break
        val deleted = deleteInactiveUnit(unit, gridsRoot, skippedGrids, shouldAbort)
        if (deleted.filesRemoved > 0) {
            total += deleted
            touchedGrids[unit.gridKey] = unit.gridDir
            remaining = (remaining - deleted.bytesFreed).coerceAtLeast(0L)
        }
    }
    if (touchedGrids.isNotEmpty()) {
        if (!shouldAbort()) {
            cleanupEmptyInactiveGridDirs(touchedGrids, gridsRoot, skippedGrids, shouldAbort)
        }
        synchronized(lock) {
            invalidateInactiveGridSummaryLocked()
        }
    }
    return total
}

private fun AssetCacheManager.isGridStillInactive(gridKey: String, expectedGridsRoot: File): Boolean = synchronized(lock) {
    activeGridKey != gridKey && File(baseRootDir, AssetCacheManager.GRIDS_DIR_NAME).absolutePath == expectedGridsRoot.absolutePath
}

internal fun AssetCacheManager.collectInactiveEvictionUnits(
    gridsRoot: File,
    currentActiveKey: String,
    shouldAbort: () -> Boolean = { false },
): List<InactiveEvictionUnit> {
    beforeCollectInactiveUnitsHook?.invoke()
    if (shouldAbort()) return emptyList()
    val gridDirs = runCatching { gridsRoot.listFiles() }.getOrNull() ?: return emptyList()
    val units = ArrayList<InactiveEvictionUnit>()
    for (gridDir in gridDirs) {
        if (shouldAbort()) return emptyList()
        if (!gridDir.isDirectory || gridDir.name == currentActiveKey) continue
        val gridKey = gridDir.name
        if (!isGridStillInactive(gridKey, gridsRoot)) continue
        val children = runCatching { gridDir.listFiles() }.getOrNull() ?: continue
        val gridUnits = ArrayList<InactiveEvictionUnit>()
        var gridBecameActive = false
        for (child in children) {
            if (shouldAbort()) return emptyList()
            if (!isGridStillInactive(gridKey, gridsRoot)) {
                gridBecameActive = true
                break
            }
            val atomicPriority = AssetCacheManager.ATOMIC_AUXILIARY_DIRS[child.name]
            if (child.isDirectory && atomicPriority != null) {
                var fileCount = 0
                var totalBytes = 0L
                var newestMtime = Long.MIN_VALUE
                for (f in child.walkTopDown().onFail { _, _ -> }) {
                    if (shouldAbort()) return emptyList()
                    if (!isGridStillInactive(gridKey, gridsRoot)) {
                        gridBecameActive = true
                        break
                    }
                    if (!f.isFile) continue
                    onCollectInactiveFileHook?.invoke(gridKey, f)
                    if (shouldAbort()) return emptyList()
                    if (!isGridStillInactive(gridKey, gridsRoot)) {
                        gridBecameActive = true
                        break
                    }
                    val sizeBytes = runCatching { f.length() }.getOrDefault(-1L)
                    val mtime = runCatching { f.lastModified() }.getOrDefault(0L)
                    if (sizeBytes < 0L || (sizeBytes == 0L && mtime == 0L && !f.exists())) continue
                    fileCount++
                    totalBytes += sizeBytes
                    if (mtime > newestMtime) newestMtime = mtime
                }
                if (gridBecameActive) break
                if (fileCount > 0) {
                    gridUnits += InactiveEvictionUnit(
                        gridKey = gridKey,
                        gridDir = gridDir,
                        target = child,
                        isAtomicDir = true,
                        purgePriority = atomicPriority,
                        lastModifiedMs = newestMtime,
                        sizeBytes = totalBytes,
                        fileCount = fileCount,
                    )
                }
            } else if (child.isDirectory) {
                val priority = AssetCacheManager.MANAGED_INACTIVE_DIRS[child.name] ?: AssetCacheManager.UNKNOWN_INACTIVE_PURGE_PRIORITY
                for (f in child.walkTopDown().onFail { _, _ -> }) {
                    if (shouldAbort()) return emptyList()
                    if (!isGridStillInactive(gridKey, gridsRoot)) {
                        gridBecameActive = true
                        break
                    }
                    if (!f.isFile) continue
                    onCollectInactiveFileHook?.invoke(gridKey, f)
                    if (shouldAbort()) return emptyList()
                    if (!isGridStillInactive(gridKey, gridsRoot)) {
                        gridBecameActive = true
                        break
                    }
                    val sizeBytes = runCatching { f.length() }.getOrDefault(-1L)
                    val mtime = runCatching { f.lastModified() }.getOrDefault(0L)
                    if (sizeBytes < 0L || (sizeBytes == 0L && mtime == 0L && !f.exists())) continue
                    gridUnits += InactiveEvictionUnit(
                        gridKey = gridKey,
                        gridDir = gridDir,
                        target = f,
                        isAtomicDir = false,
                        purgePriority = priority,
                        lastModifiedMs = mtime,
                        sizeBytes = sizeBytes,
                        fileCount = 1,
                    )
                }
                if (gridBecameActive) break
            } else if (child.isFile) {
                onCollectInactiveFileHook?.invoke(gridKey, child)
                if (shouldAbort()) return emptyList()
                if (!isGridStillInactive(gridKey, gridsRoot)) {
                    gridBecameActive = true
                    break
                }
                val sizeBytes = runCatching { child.length() }.getOrDefault(-1L)
                val mtime = runCatching { child.lastModified() }.getOrDefault(0L)
                if (sizeBytes < 0L || (sizeBytes == 0L && mtime == 0L && !child.exists())) continue
                gridUnits += InactiveEvictionUnit(
                    gridKey = gridKey,
                    gridDir = gridDir,
                    target = child,
                    isAtomicDir = false,
                    purgePriority = AssetCacheManager.UNKNOWN_INACTIVE_PURGE_PRIORITY,
                    lastModifiedMs = mtime,
                    sizeBytes = sizeBytes,
                    fileCount = 1,
                )
            }
        }
        if (!gridBecameActive && !shouldAbort() && isGridStillInactive(gridKey, gridsRoot)) {
            units += gridUnits
        }
    }
    return units
}

private fun AssetCacheManager.deleteInactiveUnit(
    unit: InactiveEvictionUnit,
    gridsRoot: File,
    skippedGrids: MutableSet<String>,
    shouldAbort: () -> Boolean = { false },
    maxLastModifiedExclusiveMs: Long? = null,
): PurgeResult {
    if (unit.gridKey in skippedGrids || shouldAbort()) return PurgeResult()
    beforeInactiveGridDeleteHook?.invoke(unit.gridKey, unit.target)
    return synchronized(mutationLock) {
        if (shouldAbort()) return@synchronized PurgeResult()
        if (!isGridStillInactive(unit.gridKey, gridsRoot)) {
            skippedGrids.add(unit.gridKey)
            return@synchronized PurgeResult()
        }
        if (maxLastModifiedExclusiveMs != null && !isUnitOlderThanCutoff(unit, maxLastModifiedExclusiveMs)) {
            return@synchronized PurgeResult()
        }
        if (unit.isAtomicDir && unit.target.name == CacheBucket.STREAMING.dirName) {
            notifyStreamingDirDeleted(unit.target)
        }
        val deleted = if (unit.isAtomicDir) {
            runCatching { unit.target.deleteRecursively() }.getOrDefault(false) || !unit.target.exists()
        } else {
            runCatching { unit.target.delete() }.getOrDefault(false)
        }
        if (deleted) {
            PurgeResult(filesRemoved = unit.fileCount, bytesFreed = unit.sizeBytes)
        } else {
            PurgeResult()
        }
    }
}

private fun isUnitOlderThanCutoff(unit: InactiveEvictionUnit, cutoffEpochMs: Long): Boolean {
    if (!unit.isAtomicDir) {
        if (!unit.target.isFile) return false
        val currentMtime = runCatching { unit.target.lastModified() }.getOrElse { return false }
        if (currentMtime == 0L && !unit.target.exists()) return false
        return currentMtime < cutoffEpochMs
    }
    if (!unit.target.isDirectory) return false
    var sawFile = false
    var newestMtime = Long.MIN_VALUE
    var walkFailed = false
    for (f in unit.target.walkTopDown().onFail { _, _ -> walkFailed = true }) {
        if (walkFailed) return false
        if (!f.isFile) continue
        val mtime = runCatching { f.lastModified() }.getOrElse { return false }
        if (mtime == 0L && !f.exists()) continue
        sawFile = true
        if (mtime >= cutoffEpochMs) return false
        if (mtime > newestMtime) newestMtime = mtime
    }
    return !walkFailed && sawFile && newestMtime < cutoffEpochMs
}

private fun AssetCacheManager.cleanupEmptyInactiveGridDirs(
    touchedGrids: Map<String, File>,
    gridsRoot: File,
    skippedGrids: Set<String>,
    shouldAbort: () -> Boolean = { false },
) {
    for ((gridKey, gridDir) in touchedGrids) {
        if (shouldAbort()) return
        if (gridKey in skippedGrids) continue
        if (!gridDir.exists() || !isGridStillInactive(gridKey, gridsRoot)) continue
        for (dir in gridDir.walkBottomUp().onFail { _, _ -> }) {
            if (shouldAbort()) return
            if (!isGridStillInactive(gridKey, gridsRoot)) break
            if (!dir.isDirectory) continue
            val entries = runCatching { dir.listFiles() }.getOrNull() ?: continue
            if (entries.isNotEmpty()) continue
            synchronized(mutationLock) {
                if (shouldAbort() || !isGridStillInactive(gridKey, gridsRoot)) return@synchronized
                val currentEntries = runCatching { dir.listFiles() }.getOrNull()
                if (dir.isDirectory && currentEntries != null && currentEntries.isEmpty()) {
                    val _ = runCatching { dir.delete() }
                }
            }
        }
    }
}

private fun AssetCacheManager.purgeOldestAcrossBuckets(
    bytesToFree: Long,
    shouldAbort: () -> Boolean = { false },
): PurgeResult {
    if (bytesToFree <= 0L || shouldAbort()) return PurgeResult()
    var remaining = bytesToFree
    var total = PurgeResult()
    // Reclaim lower-priority buckets (downloads, map_tiles, sounds) first, protecting hot avatar glTF & textures longest.
    val ordered = allManagedDiskCaches().sortedBy { it.bucket.purgePriority }
    for (managed in ordered) {
        if (remaining <= 0L || shouldAbort()) break
        val res = synchronized(mutationLock) {
            if (shouldAbort()) return@synchronized PurgeResult()
            val used = managed.cache.bytesUsed()
            if (used <= 0L) return@synchronized PurgeResult()
            val take = minOf(used, remaining)
            managed.cache.evictOldest(take)
        }
        total += res
        remaining = (remaining - res.bytesFreed).coerceAtLeast(0L)
    }
    return total
}

internal fun AssetCacheManager.totalBytesUsedOffLock(): Long = CacheBucket.entries.sumOf { b ->
    val diskUsed = diskCachesFor(b).sumOf { it.bytesUsed() }
    val ext = externalBytesProvider(b).coerceAtLeast(0L)
    diskUsed + ext
}

internal fun AssetCacheManager.gridDirectoryLocked(sanitizedKey: String): File = File(File(baseRootDir, AssetCacheManager.GRIDS_DIR_NAME), sanitizedKey)

internal fun AssetCacheManager.invalidateInactiveGridSummaryLocked() {
    gridTopologyGeneration++
    cachedInactiveGridSummary = null
}

internal fun AssetCacheManager.resolveInactiveGridSummary(
    gridsRoot: File,
    currentActiveGridKey: String,
    topologyGeneration: Long,
    cachedSummary: InactiveGridSummary?,
    shouldAbort: () -> Boolean = { false },
): InactiveGridSummary {
    if (cachedSummary != null) return cachedSummary
    val scanned = scanInactiveGrids(gridsRoot, currentActiveGridKey, shouldAbort)
    if (!shouldAbort()) {
        synchronized(lock) {
            if (gridTopologyGeneration == topologyGeneration) {
                cachedInactiveGridSummary = scanned
            }
        }
    }
    return scanned
}

private fun AssetCacheManager.scanInactiveGrids(
    gridsRoot: File,
    currentActiveGridKey: String,
    shouldAbort: () -> Boolean = { false },
): InactiveGridSummary {
    if (shouldAbort()) return InactiveGridSummary(bytesUsed = 0L, populatedCount = 0)
    val children = gridsRoot.listFiles() ?: return InactiveGridSummary(bytesUsed = 0L, populatedCount = 0)
    var totalBytes = 0L
    val entries = mutableListOf<GridCacheSummary>()
    val sizeProvider = inactiveGridDirectorySizeProvider
    for (child in children) {
        if (shouldAbort()) return InactiveGridSummary(bytesUsed = 0L, populatedCount = 0)
        if (!child.isDirectory || child.name == currentActiveGridKey) continue
        val size = sizeProvider(child).coerceAtLeast(0L)
        if (size > 0L) {
            totalBytes += size
            entries += GridCacheSummary(
                gridKey = child.name,
                bytesUsed = size,
                isActive = false,
            )
        }
    }
    entries.sortWith(compareByDescending<GridCacheSummary> { it.bytesUsed }.thenBy { it.gridKey })
    return InactiveGridSummary(
        bytesUsed = totalBytes,
        populatedCount = entries.size,
        entries = entries,
    )
}

internal fun AssetCacheManager.deleteTreeChecked(target: File): Boolean = try {
    deleteTreeAction(target) || !target.exists()
} catch (_: Exception) {
    false
}

internal fun AssetCacheManager.clearActiveGridBucketsOffLock() {
    val errors = mutableListOf<String>()
    for (managed in allManagedDiskCaches()) {
        try {
            managed.cache.clear()
        } catch (e: IOException) {
            errors += e.message ?: "Failed to clear ${managed.label} cache"
        }
    }
    for (b in CacheBucket.entries) {
        try {
            externalClearer(b)
        } catch (e: Exception) {
            errors += e.message?.takeIf { it.isNotBlank() } ?: "Failed to clear external ${b.label} cache"
        }
    }
    val limits = synchronized(lock) { computeBucketLimitsLocked() }
    applyBucketLimits(limits)
    if (errors.isNotEmpty()) {
        throw IOException("Failed to clear ${errors.size} cache bucket(s): ${errors.first()}")
    }
}

internal fun AssetCacheManager.cleanupLegacyUnnamespacedOffLock(baseRoot: File): Int {
    var failures = 0
    for (name in AssetCacheManager.LEGACY_UNNAMESPACED_DIRS) {
        val legacy = File(baseRoot, name)
        if (legacy.exists()) {
            if (name == CacheBucket.STREAMING.dirName) {
                notifyStreamingDirDeleted(legacy)
            }
            if (!deleteTreeChecked(legacy)) {
                failures++
            }
        }
    }
    return failures
}

internal fun AssetCacheManager.notifyStreamingDirsUnderBaseRoot(baseRoot: File) {
    val gridsRoot = File(baseRoot, AssetCacheManager.GRIDS_DIR_NAME)
    gridsRoot.listFiles()?.forEach { gridDir ->
        if (gridDir.isDirectory) {
            notifyStreamingDirDeleted(File(gridDir, CacheBucket.STREAMING.dirName))
        }
    }
    notifyStreamingDirDeleted(File(baseRoot, CacheBucket.STREAMING.dirName))
}

internal fun AssetCacheManager.notifyStreamingDirDeleted(dir: File) {
    if (dir.isDirectory) {
        val _ = runCatching { onStreamingDirDeleted(dir) }
    }
}

internal fun directorySizeBytes(dir: File): Long {
    if (!dir.exists()) return 0L
    var total = 0L
    dir.walkTopDown().forEach { f ->
        if (f.isFile) total += f.length().coerceAtLeast(0L)
    }
    return total
}

internal fun AssetCacheManager.queryFreeDiskBytes(targetDir: File): Long = runCatching { freeSpaceProvider(targetDir).coerceAtLeast(0L) }.getOrDefault(0L)
