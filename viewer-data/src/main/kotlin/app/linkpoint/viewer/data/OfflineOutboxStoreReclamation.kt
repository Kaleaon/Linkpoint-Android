package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import java.io.File
import javax.crypto.SecretKey

internal fun accountEnvelopeBytesLocked(dir: File): Long {
    if (!dir.isDirectory) return 0L
    var total = 0L
    val outboxFile = File(dir, OfflineOutboxStore.OUTBOX_FILE_NAME)
    if (outboxFile.isFile) {
        total += outboxFile.length().coerceAtLeast(0L)
    }
    val peersFile = File(dir, OfflineOutboxStore.PEERS_FILE_NAME)
    if (peersFile.isFile) {
        total += peersFile.length().coerceAtLeast(0L)
    }
    return total
}

internal fun accountStagedBuildBytesLocked(dir: File): Long {
    val buildsDir = File(dir, OfflineOutboxStore.BUILDS_DIR_NAME)
    if (!buildsDir.isDirectory) return 0L
    var total = 0L
    buildsDir.listFiles()?.forEach { file ->
        if (file.isFile) {
            total += file.length().coerceAtLeast(0L)
        }
    }
    return total
}

internal fun accountDirBytesLocked(dir: File): Long = accountEnvelopeBytesLocked(dir) + accountStagedBuildBytesLocked(dir)

internal fun OfflineOutboxStore.totalEnvelopeBytesOnDiskLocked(): Long {
    if (!rootDir.isDirectory) return 0L
    return rootDir.listFiles()?.filter { it.isDirectory }?.sumOf(::accountEnvelopeBytesLocked) ?: 0L
}

internal fun OfflineOutboxStore.totalStagedBuildBytesOnDiskLocked(): Long {
    if (!rootDir.isDirectory) return 0L
    return rootDir.listFiles()?.filter { it.isDirectory }?.sumOf(::accountStagedBuildBytesLocked) ?: 0L
}

internal fun OfflineOutboxStore.totalBytesOnDiskLocked(): Long {
    if (!rootDir.isDirectory) return 0L
    return rootDir.listFiles()?.filter { it.isDirectory }?.sumOf(::accountDirBytesLocked) ?: 0L
}

internal fun OfflineOutboxStore.enforceGlobalByteCap(protectedScope: String?, protectedItemId: String? = null) {
    if (maxTotalBytes <= 0L && maxStagedBuildBytes <= 0L) return
    synchronized(peerIoLock) {
        synchronized(lock) {
            enforceGlobalByteCapLocked(protectedScope = protectedScope, protectedItemId = protectedItemId)
        }
    }
}

internal fun OfflineOutboxStore.enforceGlobalByteCapLocked(protectedScope: String?, protectedItemId: String? = null) {
    val nowMs = clockMs()
    val envelopeBudget = maxTotalBytes
    if (envelopeBudget > 0L) {
        val envelopeOverflow = totalEnvelopeBytesOnDiskLocked() - envelopeBudget
        if (envelopeOverflow > 0L) {
            val _ = reclaimEnvelopeBytesLocked(
                bytesToFree = envelopeOverflow,
                nowMs = nowMs,
                protectedScope = protectedScope,
            )
        }
    }
    val stagedBuildBudget = maxStagedBuildBytes
    if (stagedBuildBudget > 0L) {
        val stagedOverflow = totalStagedBuildBytesOnDiskLocked() - stagedBuildBudget
        if (stagedOverflow > 0L) {
            val _ = reclaimStagedBuildBytesLocked(
                bytesToFree = stagedOverflow,
                nowMs = nowMs,
                protectedItemId = protectedItemId,
            )
        }
    }
}

internal fun OfflineOutboxStore.reclaimBytesLocked(
    bytesToFree: Long,
    nowMs: Long,
    protectedScope: String?,
): PurgeResult {
    if (bytesToFree <= 0L) return PurgeResult()
    var filesRemoved = 0
    var bytesFreed = 0L

    // Phase 0: Sweep unreferenced orphan staged .pfs / .tmp files first.
    val orphanResult = sweepOrphanedStagedBuildsLocked(bytesToFree = bytesToFree)
    filesRemoved += orphanResult.filesRemoved
    bytesFreed += orphanResult.bytesFreed
    if (bytesFreed >= bytesToFree) {
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    val envelopeResult = reclaimEnvelopeBytesLocked(
        bytesToFree = bytesToFree - bytesFreed,
        nowMs = nowMs,
        protectedScope = protectedScope,
    )
    filesRemoved += envelopeResult.filesRemoved
    bytesFreed += envelopeResult.bytesFreed
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}

internal fun OfflineOutboxStore.reclaimEnvelopeBytesLocked(
    bytesToFree: Long,
    nowMs: Long,
    protectedScope: String?,
): PurgeResult {
    if (bytesToFree <= 0L || !rootDir.isDirectory) return PurgeResult()
    var filesRemoved = 0
    var bytesFreed = 0L

    // Phase 1: Reclaim cached IM peer directories (peers.enc), oldest modified first.
    val peerFiles = ArrayList<Pair<String, File>>()
    rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
        val peersFile = File(dir, OfflineOutboxStore.PEERS_FILE_NAME)
        if (peersFile.isFile) {
            val _ = peerFiles.add(dir.name to peersFile)
        }
    }
    peerFiles.sortWith(compareBy<Pair<String, File>> { it.second.lastModified() }.thenBy { it.second.absolutePath })
    for ((scope, file) in peerFiles) {
        if (bytesFreed >= bytesToFree) break
        val size = file.length().coerceAtLeast(0L)
        if (runCatching { file.delete() }.getOrDefault(false)) {
            synchronized(peerLock) {
                val _ = peerCache.remove(scope)
                val _ = dirtyPeerScopes.remove(scope)
                peerScopeGenerations[scope] = (peerScopeGenerations[scope] ?: 0L) + 1L
            }
            pruneEmptyAccountDirLocked(scope, file.parentFile)
            filesRemoved++
            bytesFreed += size
        }
    }

    if (bytesFreed >= bytesToFree) {
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    // Phase 2: Reclaim expired stale outbox items (>= STALE_ITEM_AGE_MS), oldest createdAtMs first.
    val staleResult = reclaimOutboxItemsLocked(
        bytesNeeded = bytesToFree - bytesFreed,
        onlyStale = true,
        onlyStudioBuilds = false,
        nowMs = nowMs,
        protectedScope = null,
        protectedItemId = null,
    )
    filesRemoved += staleResult.filesRemoved
    bytesFreed += staleResult.bytesFreed

    if (bytesFreed >= bytesToFree) {
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    // Phase 3: Last resort — only if peers.enc and stale entries did not satisfy the target,
    // evict oldest remaining pending outbox items.
    val freshResult = reclaimOutboxItemsLocked(
        bytesNeeded = bytesToFree - bytesFreed,
        onlyStale = false,
        onlyStudioBuilds = false,
        nowMs = nowMs,
        protectedScope = protectedScope,
        protectedItemId = null,
    )
    filesRemoved += freshResult.filesRemoved
    bytesFreed += freshResult.bytesFreed
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}

internal fun OfflineOutboxStore.reclaimStagedBuildBytesLocked(
    bytesToFree: Long,
    nowMs: Long,
    protectedItemId: String?,
): PurgeResult {
    if (bytesToFree <= 0L) return PurgeResult()
    var filesRemoved = 0
    var bytesFreed = 0L

    val orphanResult = sweepOrphanedStagedBuildsLocked(bytesToFree = bytesToFree)
    filesRemoved += orphanResult.filesRemoved
    bytesFreed += orphanResult.bytesFreed
    if (bytesFreed >= bytesToFree) {
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    val staleBuilds = reclaimOutboxItemsLocked(
        bytesNeeded = bytesToFree - bytesFreed,
        onlyStale = true,
        onlyStudioBuilds = true,
        nowMs = nowMs,
        protectedScope = null,
        protectedItemId = null,
    )
    filesRemoved += staleBuilds.filesRemoved
    bytesFreed += staleBuilds.bytesFreed
    if (bytesFreed >= bytesToFree) {
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    val freshBuilds = reclaimOutboxItemsLocked(
        bytesNeeded = bytesToFree - bytesFreed,
        onlyStale = false,
        onlyStudioBuilds = true,
        nowMs = nowMs,
        protectedScope = null,
        protectedItemId = protectedItemId,
    )
    filesRemoved += freshBuilds.filesRemoved
    bytesFreed += freshBuilds.bytesFreed
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}

internal fun OfflineOutboxStore.sweepOrphanedStagedBuildsLocked(bytesToFree: Long): PurgeResult {
    if (bytesToFree <= 0L) return PurgeResult()
    val referencedCanonicalPaths = HashSet<String>()
    val unreadableScopes = HashSet<String>()
    if (rootDir.isDirectory) {
        rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val scope = dir.name
            val state = getOrReadOutboxStateLocked(scope)
            if (state != null) {
                for (item in state.items) {
                    val build = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: continue
                    OfflineOutboxStore.canonicalPathOrNull(build.pfsFilePath)?.let { path ->
                        val _ = referencedCanonicalPaths.add(path)
                    }
                }
            } else {
                val _ = unreadableScopes.add(scope)
            }
        }
    }

    val orphanCandidates = ArrayList<Pair<String?, File>>()
    if (rootDir.isDirectory) {
        rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val scope = dir.name
            if (scope in unreadableScopes) return@forEach
            val buildsDir = File(dir, OfflineOutboxStore.BUILDS_DIR_NAME)
            if (!buildsDir.isDirectory) return@forEach
            buildsDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return@forEach
                if (canonical !in referencedCanonicalPaths && canonical !in activeStagingPaths) {
                    val _ = orphanCandidates.add(scope to file)
                }
            }
        }
    }

    // Only sweep legacy offline_outbox_builds/ when every account envelope was readable so
    // an unreadable outbox.enc never loses a referenced legacy build archive.
    val legacyDir = legacyBuildsDir
    if (unreadableScopes.isEmpty() && legacyDir != null && legacyDir.isDirectory) {
        legacyDir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                child.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return@forEach
                    if (canonical !in referencedCanonicalPaths && canonical !in activeStagingPaths) {
                        val _ = orphanCandidates.add(null to file)
                    }
                }
            } else if (child.isFile) {
                val canonical = runCatching { child.canonicalPath }.getOrNull() ?: return@forEach
                if (canonical !in referencedCanonicalPaths && canonical !in activeStagingPaths) {
                    val _ = orphanCandidates.add(null to child)
                }
            }
        }
    }

    orphanCandidates.sortWith(
        compareBy<Pair<String?, File>> { it.second.lastModified() }.thenBy { it.second.absolutePath },
    )

    var filesRemoved = 0
    var bytesFreed = 0L
    for ((scope, file) in orphanCandidates) {
        if (bytesFreed >= bytesToFree) break
        val size = file.length().coerceAtLeast(0L)
        if (runCatching { file.delete() }.getOrDefault(false)) {
            filesRemoved++
            bytesFreed += size
            if (scope != null) {
                pruneEmptyBuildsAndAccountDirLocked(scope)
            } else {
                pruneEmptyLegacyDirLocked(file.parentFile)
            }
        }
    }
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}

internal fun OfflineOutboxStore.reclaimOutboxItemsLocked(
    bytesNeeded: Long,
    onlyStale: Boolean,
    onlyStudioBuilds: Boolean,
    nowMs: Long,
    protectedScope: String?,
    protectedItemId: String?,
): PurgeResult {
    if (bytesNeeded <= 0L || !rootDir.isDirectory) return PurgeResult()
    val scopeItems = LinkedHashMap<String, MutableList<OfflineOutboxItem>>()
    val scopeVerifiedKeys = HashMap<String, SecretKey?>()
    val candidates = ArrayList<Pair<String, OfflineOutboxItem>>()
    rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
        val scope = dir.name
        if (protectedScope != null && scope == protectedScope) return@forEach
        val file = File(dir, OfflineOutboxStore.OUTBOX_FILE_NAME)
        if (!file.isFile) return@forEach
        val state = getOrReadOutboxStateLocked(scope) ?: return@forEach
        val loaded = state.items
        if (loaded.isEmpty()) return@forEach
        val mutable = loaded.toMutableList()
        scopeItems[scope] = mutable
        scopeVerifiedKeys[scope] = state.verifiedKey
        for (item in loaded) {
            if (isBusyForSync(item)) continue
            if (protectedItemId != null && item.id == protectedItemId) continue
            if (onlyStudioBuilds && item.payload !is OfflineOutboxPayload.DeferredStudioBuildSync) continue
            if (!onlyStale || item.isStale(nowMs)) {
                val _ = candidates.add(scope to item)
            }
        }
    }
    if (candidates.isEmpty()) return PurgeResult()

    candidates.sortWith(
        compareBy<Pair<String, OfflineOutboxItem>> { it.second.createdAtMs }
            .thenBy { it.second.id }
            .thenBy { it.first },
    )

    var filesRemoved = 0
    var bytesFreed = 0L
    var anyMutated = false
    for ((scope, item) in candidates) {
        if (bytesFreed >= bytesNeeded) break
        val list = scopeItems[scope] ?: continue
        val idx = list.indexOfFirst { it.id == item.id }
        if (idx < 0) continue
        val outboxFile = outboxFileLocked(scope)
        val beforeBytes = if (outboxFile.isFile) outboxFile.length().coerceAtLeast(0L) else 0L
        val _ = list.removeAt(idx)
        val persisted = if (list.isEmpty()) {
            runCatching { outboxFile.delete() }.getOrDefault(false).also { deleted ->
                if (deleted) {
                    val _ = outboxCache.remove(scope)
                    val _ = scopeVerifiedKeys.remove(scope)
                }
            }
        } else {
            writeOutboxEnvelopeLocked(scope, list, verifiedKey = scopeVerifiedKeys[scope]).also { written ->
                if (written) {
                    scopeVerifiedKeys[scope] = outboxCache[scope]?.verifiedKey
                } else {
                    val _ = scopeVerifiedKeys.remove(scope)
                }
            }
        }
        if (!persisted) {
            list.add(idx, item)
            continue
        }
        anyMutated = true
        val buildPayload = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync
        val buildBytesFreed = if (buildPayload != null) {
            deleteManagedBuildFileIfUnreferencedLocked(scope, buildPayload.pfsFilePath, list)
        } else {
            0L
        }
        if (list.isEmpty()) {
            pruneEmptyAccountDirLocked(scope, outboxFile.parentFile)
        }
        val afterBytes = if (outboxFile.isFile) outboxFile.length().coerceAtLeast(0L) else 0L
        val envelopeFreed = (beforeBytes - afterBytes).coerceAtLeast(0L)
        if (onlyStudioBuilds) {
            if (buildBytesFreed > 0L) {
                bytesFreed += buildBytesFreed
                filesRemoved++
            }
        } else {
            val totalFreed = envelopeFreed + buildBytesFreed
            if (totalFreed > 0L) {
                bytesFreed += totalFreed
                if (envelopeFreed > 0L) filesRemoved++
                if (buildBytesFreed > 0L) filesRemoved++
            }
        }
    }
    if (anyMutated) {
        bumpRevision()
    }
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}
