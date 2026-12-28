package app.linkpoint.viewer.diagnostics

import android.util.Log
import androidx.core.content.FileProvider
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import java.io.File
import java.io.FileOutputStream

internal fun AutoBugReporter.persistAndPublish(
    incoming: BugReport,
    syncToDisk: Boolean,
): BugReport {
    val saved: BugReport
    val evicted = ArrayList<BugReport>()
    synchronized(storeLock) {
        val existingList = _reports.value.toMutableList()
        val matchIdx =
            existingList.indexOfFirst {
                it.fingerprint == incoming.fingerprint && it.status != BugReportStatus.DISMISSED
            }
        saved =
            if (matchIdx >= 0 && incoming.severity != BugReportSeverity.USER_FEEDBACK) {
                val prev = existingList[matchIdx]
                val hasIncomingSnap = incoming.snapshotFileName != null || incoming.snapshotThumbnailDataUri != null
                // Per-incident dedupe: a repeat of an already-uploaded fingerprint
                // inside the window stays SENT (count rides the next upload)
                // instead of re-uploading per occurrence — one caps incident
                // filed 9 reports / 5 issues. Crashes always re-queue.
                val withinDedupeWindow =
                    prev.status == BugReportStatus.SENT &&
                        prev.lastUploadedAtMs > 0L &&
                        incoming.timestampMs - prev.lastUploadedAtMs < AutoBugReporter.REPEAT_UPLOAD_WINDOW_MS &&
                        !isCrashSeverity(incoming.severity)
                prev
                    .copy(
                        timestampMs = incoming.timestampMs,
                        occurrenceCount = prev.occurrenceCount + 1,
                        message =
                        if (incoming.message.length > prev.message.length &&
                            incoming.threadName == "native/system"
                        ) {
                            incoming.message
                        } else {
                            prev.message
                        },
                        stackTrace =
                        if (prev.stackTrace.isBlank() && incoming.stackTrace.isNotBlank()) {
                            incoming.stackTrace
                        } else {
                            prev.stackTrace
                        },
                        breadcrumbs = incoming.breadcrumbs,
                        materialStatuses = incoming.materialStatuses,
                        telemetryLines = incoming.telemetryLines,
                        status = if (withinDedupeWindow) BugReportStatus.SENT else BugReportStatus.PENDING,
                        uploadRejectedAppVersion = null,
                        reviewed = if (isCrashSeverity(incoming.severity)) false else prev.reviewed,
                        sceneReportMarkdown = incoming.sceneReportMarkdown.ifBlank { prev.sceneReportMarkdown },
                        sceneReportJson = incoming.sceneReportJson.ifBlank { prev.sceneReportJson },
                        sceneObjectCount =
                        if (incoming.sceneReportMarkdown.isNotBlank()) {
                            incoming.sceneObjectCount
                        } else {
                            prev.sceneObjectCount
                        },
                        sceneDrawnCount =
                        if (incoming.sceneReportMarkdown.isNotBlank()) {
                            incoming.sceneDrawnCount
                        } else {
                            prev.sceneDrawnCount
                        },
                        snapshotFileName =
                        if (hasIncomingSnap) incoming.snapshotFileName else prev.snapshotFileName,
                        snapshotWidthPx = if (hasIncomingSnap) incoming.snapshotWidthPx else prev.snapshotWidthPx,
                        snapshotHeightPx =
                        if (hasIncomingSnap) incoming.snapshotHeightPx else prev.snapshotHeightPx,
                        snapshotMimeType =
                        if (hasIncomingSnap) incoming.snapshotMimeType else prev.snapshotMimeType,
                        snapshotThumbnailDataUri =
                        if (hasIncomingSnap) {
                            incoming.snapshotThumbnailDataUri
                        } else {
                            prev.snapshotThumbnailDataUri
                        },
                    ).also { existingList[matchIdx] = it }
            } else {
                existingList.add(0, incoming)
                incoming
            }

        existingList.sortByDescending { it.timestampMs }
        while (existingList.size > AutoBugReporter.MAX_STORED_REPORTS) {
            val removed = existingList.removeAt(existingList.lastIndex)
            if (syncToDisk) {
                deleteReportFilesLocked(removed)
            } else {
                evicted += removed
            }
        }
        _reports.value = existingList
        val unacknowledgedCrash = isUnacknowledgedCrash(saved)
        if (unacknowledgedCrash) {
            publishPendingCrashPromptLocked(saved)
        }
        if (syncToDisk) {
            writeReportFile(saved, forceSync = true)
            enforceReportsDirByteCapLocked(forceSync = true)
            if (unacknowledgedCrash) {
                prefs.setUnacknowledgedCrashIdSync(saved.id)
            }
        } else if (unacknowledgedCrash) {
            prefs.setUnacknowledgedCrashId(saved.id)
        }
    }

    if (syncToDisk) {
        persistSessionContextSync()
    } else {
        enqueueDiskWork {
            evicted.forEach { deleteReportFilesLocked(it) }
            writeReportFile(saved, forceSync = false)
            synchronized(storeLock) {
                enforceReportsDirByteCapLocked(forceSync = false)
            }
            if (autoSaveToDownloadsEnabled.value) {
                autoSaveReportToDownloadsAsync(saved)
            }
            if (shouldAutoUpload()) {
                uploadPendingReportsAsync("capture")
            }
        }
    }
    // NOTE: When syncToDisk == true (fatal UncaughtExceptionHandler on the dying thread),
    // NEVER flush over the network here.
    return saved
}

internal fun AutoBugReporter.writeReportFile(
    report: BugReport,
    forceSync: Boolean = false,
) {
    try {
        reportsDir.mkdirs()
        val clean = BugReportSanitizer.sanitizeReport(report)
        val bytes = BugReportFormatter.toJson(clean).toByteArray(Charsets.UTF_8)
        val target = File(reportsDir, "${clean.id}.json")
        val tmp = File(reportsDir, "${clean.id}.json.tmp")
        writeBytesDurably(tmp, bytes, forceSync)
        if (!tmp.renameTo(target)) {
            writeBytesDurably(target, bytes, forceSync)
            tmp.delete()
        }
    } catch (t: Throwable) {
        Log.e(AutoBugReporter.TAG, "Failed writing bug report ${report.id}", t)
    }
}

internal fun AutoBugReporter.writeBytesDurably(
    file: File,
    bytes: ByteArray,
    forceSync: Boolean,
) {
    FileOutputStream(file).use { fos ->
        fos.write(bytes)
        fos.flush()
        if (forceSync) {
            val _ = runCatching { fos.fd.sync() }
        }
    }
}

/** Updates the bug reports directory byte cap in place and enforces it if lowered. */
internal fun AutoBugReporter.updateMaxReportsDirBytesImpl(newMaxBytes: Long) {
    val clamped = newMaxBytes.coerceAtLeast(0L)
    val shouldEnforce = synchronized(storeLock) {
        val previous = effectiveMaxReportsDirBytes
        effectiveMaxReportsDirBytes = clamped
        clamped < previous
    }
    if (shouldEnforce) {
        ensureLoadedFromDisk()
        synchronized(storeLock) {
            enforceReportsDirByteCapLocked(forceSync = false)
        }
    }
}

/** Total bytes currently stored on disk under [reportsDir] (including staged undo files). */
internal fun AutoBugReporter.totalReportsDirBytesImpl(): Long {
    if (!reportsDir.isDirectory) return 0L
    val directBytes =
        reportsDir.listFiles()?.sumOf { if (it.isFile) it.length().coerceAtLeast(0L) else 0L } ?: 0L
    val stagedBytes =
        if (undoStagingRootDir.isDirectory) {
            undoStagingRootDir.walkTopDown().sumOf { if (it.isFile) it.length().coerceAtLeast(0L) else 0L }
        } else {
            0L
        }
    return directBytes + stagedBytes
}

/**
 * Reclaims up to [bytesToFree] bytes from [reportsDir] during low-disk sweeps.
 * Preserves staged undo files and deletes orphaned `.snapshot.jpg` files,
 * reviewed/sent/dismissed non-crash reports, and `.snapshot.jpg` attachments while preserving
 * unacknowledged crash reports, `.pre_ui_crash`, and at least one latest report.
 */
internal fun AutoBugReporter.reclaimBytesImpl(bytesToFree: Long): PurgeResult {
    if (bytesToFree <= 0L || !reportsDir.isDirectory) return PurgeResult()
    ensureLoadedFromDisk()
    return synchronized(storeLock) {
        val current = _reports.value.toMutableList()
        current.sortByDescending { it.timestampMs }

        var filesRemoved = 0
        var bytesFreed = 0L
        var changed = false

        // 1. Reclaim orphaned .snapshot.jpg files not referenced by any tracked report.
        val referencedNames = HashSet<String>(current.size * 2)
        for (report in current) {
            referencedNames += "${report.id}.json"
            referencedNames += "${report.id}.snapshot.jpg"
            report.snapshotFileName?.let { referencedNames += it }
        }
        for (file in reportsDir.listFiles().orEmpty()) {
            if (bytesFreed >= bytesToFree) break
            if (!file.isFile || file.name == AutoBugReporter.PRE_UI_CRASH_MARKER_NAME) continue
            if (file.name.endsWith(".snapshot.jpg") && file.name !in referencedNames) {
                val len = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += len
                }
            }
        }

        // 2. Evict oldest reviewed, sent, or dismissed non-crash reports while preserving at least
        //    the latest report (index 0) and all unacknowledged crash reports.
        while (bytesFreed < bytesToFree && current.size > 1) {
            var victimIdx = -1
            for (i in current.lastIndex downTo 1) {
                val candidate = current[i]
                if (isReclaimableNonCrashReport(candidate)) {
                    victimIdx = i
                    break
                }
            }
            if (victimIdx < 0) break
            val removed = current.removeAt(victimIdx)
            val deleted = deleteReportFilesCountingLocked(removed)
            filesRemoved += deleted.filesRemoved
            bytesFreed += deleted.bytesFreed
            changed = true
        }

        // 3. Drop oldest .snapshot.jpg attachments while keeping report JSON metadata intact.
        while (bytesFreed < bytesToFree) {
            val snapIdx = current.indexOfLast { r ->
                r.snapshotFileName != null || File(reportsDir, "${r.id}.snapshot.jpg").isFile
            }
            if (snapIdx < 0) break
            val target = current[snapIdx]
            val snapDeleted = deleteSnapshotFilesCountingLocked(target)
            val updated = target.copy(
                snapshotFileName = null,
                snapshotWidthPx = 0,
                snapshotHeightPx = 0,
                snapshotMimeType = null,
            )
            current[snapIdx] = updated
            writeReportFile(updated, forceSync = false)
            filesRemoved += snapDeleted.filesRemoved
            bytesFreed += snapDeleted.bytesFreed
            changed = true
        }

        if (changed) {
            _reports.value = current
            val pending = selectPendingCrash(current, preferredId = _pendingCrashPrompt.value?.id ?: prefs.unacknowledgedCrashId)
            publishPendingCrashPromptLocked(pending)
            prefs.setUnacknowledgedCrashId(pending?.id)
        }
        PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }
}

internal fun AutoBugReporter.isReclaimableNonCrashReport(report: BugReport): Boolean = !isCrashSeverity(report.severity) &&
    (report.reviewed || report.status == BugReportStatus.SENT || report.status == BugReportStatus.DISMISSED)

internal fun AutoBugReporter.deleteSnapshotFilesCountingLocked(report: BugReport): PurgeResult {
    var filesRemoved = 0
    var bytesFreed = 0L
    val seenPaths = HashSet<String>(2)
    val candidates = buildList {
        add(File(reportsDir, "${report.id}.snapshot.jpg"))
        report.snapshotFileName?.let { safeName ->
            val snapFile = File(reportsDir, safeName)
            if (snapFile.parentFile?.absolutePath == reportsDir.absolutePath) {
                add(snapFile)
            }
        }
    }
    for (file in candidates) {
        if (!seenPaths.add(file.absolutePath)) continue
        if (!file.isFile || file.name == AutoBugReporter.PRE_UI_CRASH_MARKER_NAME) continue
        val len = file.length().coerceAtLeast(0L)
        if (runCatching { file.delete() }.getOrDefault(false)) {
            filesRemoved++
            bytesFreed += len
        }
    }
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}

internal fun AutoBugReporter.deleteReportFilesCountingLocked(report: BugReport): PurgeResult {
    var filesRemoved = 0
    var bytesFreed = 0L
    val jsonFile = File(reportsDir, "${report.id}.json")
    if (jsonFile.isFile) {
        val len = jsonFile.length().coerceAtLeast(0L)
        if (runCatching { jsonFile.delete() }.getOrDefault(false)) {
            filesRemoved++
            bytesFreed += len
        }
    }
    val snapDeleted = deleteSnapshotFilesCountingLocked(report)
    return PurgeResult(
        filesRemoved = filesRemoved + snapDeleted.filesRemoved,
        bytesFreed = bytesFreed + snapDeleted.bytesFreed,
    )
}

internal fun AutoBugReporter.enforceReportsDirByteCapLocked(forceSync: Boolean) {
    val capBytes = effectiveMaxReportsDirBytes
    if (capBytes <= 0L || !reportsDir.isDirectory) return
    val current = _reports.value.toMutableList()
    current.sortByDescending { it.timestampMs }

    val referencedNames = HashSet<String>(current.size * 2)
    for (report in current) {
        referencedNames += "${report.id}.json"
        referencedNames += "${report.id}.snapshot.jpg"
        report.snapshotFileName?.let { referencedNames += it }
    }
    for (file in reportsDir.listFiles().orEmpty()) {
        if (!file.isFile) continue
        if (file.name.endsWith(".snapshot.jpg") && file.name !in referencedNames) {
            val _ = runCatching { file.delete() }
        }
    }

    fun totalDirBytes(): Long = reportsDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    var totalBytes = totalDirBytes()
    if (totalBytes <= capBytes) return

    var changed = false

    // 1. Evict oldest non-unacknowledged-crash reports first.
    while (totalBytes > capBytes) {
        val victimIdx = current.indexOfLast { !isUnacknowledgedCrash(it) }
        if (victimIdx < 0) break
        val removed = current.removeAt(victimIdx)
        deleteReportFilesLocked(removed)
        changed = true
        totalBytes = totalDirBytes()
    }

    // 2. Drop oldest .snapshot.jpg attachments before deleting unacknowledged crash metadata.
    while (totalBytes > capBytes) {
        val snapIdx = current.indexOfLast { r ->
            r.snapshotFileName != null || File(reportsDir, "${r.id}.snapshot.jpg").isFile
        }
        if (snapIdx < 0) break
        val target = current[snapIdx]
        val _ = File(reportsDir, "${target.id}.snapshot.jpg").delete()
        target.snapshotFileName?.let { safeName ->
            val snapFile = File(reportsDir, safeName)
            if (snapFile.parentFile?.absolutePath == reportsDir.absolutePath) {
                val _ = snapFile.delete()
            }
        }
        val updated = target.copy(
            snapshotFileName = null,
            snapshotWidthPx = 0,
            snapshotHeightPx = 0,
            snapshotMimeType = null,
        )
        current[snapIdx] = updated
        writeReportFile(updated, forceSync = forceSync)
        changed = true
        totalBytes = totalDirBytes()
    }

    // 3. Last resort: if still over cap after all snapshots are gone, evict oldest crash reports.
    while (totalBytes > capBytes && current.size > 1) {
        val removed = current.removeAt(current.lastIndex)
        deleteReportFilesLocked(removed)
        changed = true
        totalBytes = totalDirBytes()
    }

    if (changed) {
        _reports.value = current
        val pending = selectPendingCrash(current, preferredId = _pendingCrashPrompt.value?.id ?: prefs.unacknowledgedCrashId)
        publishPendingCrashPromptLocked(pending)
        if (forceSync) {
            prefs.setUnacknowledgedCrashIdSync(pending?.id)
        } else {
            prefs.setUnacknowledgedCrashId(pending?.id)
        }
    }
}

internal fun AutoBugReporter.ensureLoadedFromDisk() {
    if (diskLoaded.get()) return
    synchronized(diskLoadLock) {
        if (diskLoaded.get()) return
        val _ = reportsDir.mkdirs()
        loadFromDisk()
        diskLoaded.set(true)
    }
}

internal fun AutoBugReporter.loadFromDisk() {
    diskLoadCount.incrementAndGet()
    val loaded =
        reportsDir
            .listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { f -> runCatching { BugReportFormatter.fromJson(f.readText()) }.getOrNull() }
            ?.sortedByDescending { it.timestampMs }
            .orEmpty()
    synchronized(storeLock) {
        val merged =
            (_reports.value + loaded)
                .distinctBy { it.id }
                .sortedByDescending { it.timestampMs }
        _reports.value = merged
        val pending = selectPendingCrash(merged, preferredId = prefs.unacknowledgedCrashId)
        publishPendingCrashPromptLocked(pending)
        prefs.setUnacknowledgedCrashId(pending?.id)
        enforceReportsDirByteCapLocked(forceSync = false)
    }
}

internal fun AutoBugReporter.selectPendingCrash(
    reports: List<BugReport>,
    preferredId: String?,
): BugReport? {
    if (!preferredId.isNullOrBlank()) {
        reports.firstOrNull { it.id == preferredId && isUnacknowledgedCrash(it) }?.let { return it }
    }
    return reports.firstOrNull { isUnacknowledgedCrash(it) }
}

internal fun AutoBugReporter.isUnacknowledgedCrash(report: BugReport): Boolean = isCrashSeverity(report.severity) &&
    !report.reviewed &&
    report.status != BugReportStatus.DISMISSED &&
    report.status != BugReportStatus.SENT

internal fun AutoBugReporter.isCrashSeverity(s: BugReportSeverity): Boolean = s == BugReportSeverity.FATAL_CRASH || s == BugReportSeverity.NATIVE_OR_ANR

/** Returns the total bytes currently occupied by regular files in `cacheDir/shared`. */
internal fun sharedExportsBytesUsedImpl(sharedDir: File): Long {
    if (!sharedDir.isDirectory) return 0L
    var total = 0L
    for (file in sharedDir.listFiles().orEmpty()) {
        if (file.isFile) {
            total += file.length().coerceAtLeast(0L)
        }
    }
    return total
}

/**
 * Deletes files in `cacheDir/shared` older than [maxAgeMs] so FileProvider exports do not
 * accumulate indefinitely while still giving external share targets time to read active URIs.
 */
internal fun sweepExpiredSharedExportsImpl(
    sharedDir: File,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = AutoBugReporter.SHARED_EXPORT_TTL_MS,
): Int {
    if (!sharedDir.isDirectory) return 0
    var deleted = 0
    for (file in sharedDir.listFiles().orEmpty()) {
        if (!file.isFile) continue
        val ageMs = nowMs - file.lastModified()
        if (ageMs > maxAgeMs && runCatching { file.delete() }.getOrDefault(false)) {
            deleted++
        }
    }
    return deleted
}

/**
 * Reclaims up to [bytesToFree] bytes from `cacheDir/shared`: deletes expired exports
 * (`age > [maxAgeMs]`) oldest-first, then deletes remaining exports outside
 * [activeGraceMs] unless [bypassGraceWindow] is true (manual cache clear).
 */
internal fun reclaimSharedExportsImpl(
    sharedDir: File,
    bytesToFree: Long,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = AutoBugReporter.SHARED_EXPORT_TTL_MS,
    activeGraceMs: Long = AutoBugReporter.SHARED_EXPORT_ACTIVE_GRACE_MS,
    bypassGraceWindow: Boolean = false,
): PurgeResult {
    if (bytesToFree <= 0L || !sharedDir.isDirectory) return PurgeResult()
    val files = sharedDir.listFiles()
        .orEmpty()
        .filter { it.isFile }
        .sortedBy { it.lastModified() }
    var filesRemoved = 0
    var bytesFreed = 0L
    val remaining = ArrayList<File>()
    for (file in files) {
        val ageMs = nowMs - file.lastModified()
        if (ageMs > maxAgeMs) {
            if (bytesFreed < bytesToFree) {
                val size = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += size
                }
            }
        } else {
            val _ = remaining.add(file)
        }
    }
    if (bytesFreed < bytesToFree) {
        for (file in remaining) {
            if (bytesFreed >= bytesToFree) break
            val ageMs = nowMs - file.lastModified()
            if (!bypassGraceWindow && ageMs <= activeGraceMs) continue
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
            }
        }
    }
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}
