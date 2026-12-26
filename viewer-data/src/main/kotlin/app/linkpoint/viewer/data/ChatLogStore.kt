package app.linkpoint.viewer.data

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.withLock

/** A single persisted local chat, direct IM, or group chat transcript line. */
data class ChatLogRecord(
    val timestampMs: Long,
    val channelKey: String,
    val channelLabel: String,
    val senderName: String,
    val message: String,
    val outgoing: Boolean,
)

/**
 * Bounded display window returned by [ChatLogStore.loadWindow] so UI sheets can render
 * recent matching entries, channel filter chips, and total counts without retaining the
 * entire transcript history in Compose state.
 */
data class ChatLogWindow(
    val records: List<ChatLogRecord>,
    val totalStoredCount: Int,
    val totalMatchingCount: Int,
    val channels: List<Pair<String, String>>,
    val hasMore: Boolean,
)

/**
 * Zero-permission, app-private per-account chat & IM transcript store (`filesDir/chat_logs/`).
 * Stores UTF-8 tab-delimited lines across append-only, size-bounded rolling segment files under
 * `chat_logs/<gridCacheKey>/<accountHash>/` (or legacy flat `chat_logs/<account>/`) so appends
 * never rewrite existing transcripts, per-grid purges stay isolated, and hydration, search, and
 * export stream with bounded heap usage. Legacy monolithic `transcript.log` files are read
 * seamlessly as the oldest segment and pruned or cleared alongside numbered segments.
 */
class ChatLogStore(
    private val rootDir: File,
    maxLogBytes: Long = DEFAULT_MAX_LOG_BYTES,
    maxSegmentBytes: Long = DEFAULT_SEGMENT_BYTES,
    maxGlobalLogBytes: Long = DEFAULT_GLOBAL_MAX_LOG_BYTES,
) {
    private val effectiveMaxLogBytes = AtomicLong(maxLogBytes.coerceAtLeast(0L))
    private val effectiveMaxGlobalLogBytes = AtomicLong(maxGlobalLogBytes.coerceAtLeast(0L))
    private val effectiveMaxSegmentBytes: Long = maxSegmentBytes.coerceAtLeast(1L)
    private val storeLock = ReentrantReadWriteLock()
    private val accountLocks = ConcurrentHashMap<String, ReentrantLock>()
    private val activeSegments = ConcurrentHashMap<String, File>()
    private val activeSummaries = ConcurrentHashMap<String, MutableSegmentSummary>()
    private val sealedSummaries = ConcurrentHashMap<String, SegmentSummary>()
    private val loadedIndexDirs: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val accountStates = ConcurrentHashMap<String, AccountStorageState>()
    private val totalBytesCounter = AtomicLong(0L)

    @Volatile
    private var storageSeeded: Boolean = false
    private val seedLock = Any()

    private val globalPruneRequested = AtomicBoolean(false)
    private val globalPruneRunning = AtomicBoolean(false)
    private val globalPruneIdleLock = ReentrantLock()
    private val globalPruneIdleCondition = globalPruneIdleLock.newCondition()
    private val lastProtectedAccountDirPath = AtomicReference<String?>(null)
    private val globalPruneExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ChatLogStore-GlobalPrune").apply { isDaemon = true }
        }

    val diskSegmentReadCount = AtomicLong(0L)
    internal val storageDiscoveryWalkCount = AtomicLong(0L)

    @Volatile
    internal var onBeforeAccountPruneForTesting: ((File) -> Unit)? = null

    val maxLogBytes: Long get() = effectiveMaxLogBytes.get()
    val maxGlobalLogBytes: Long get() = effectiveMaxGlobalLogBytes.get()

    private val _appendCount = MutableStateFlow(0L)
    val appendCount: StateFlow<Long> = _appendCount.asStateFlow()

    /**
     * Update the per-account and global rolling transcript byte ceilings in place and prune all
     * canonical `<grid>/<accountHash>` and legacy account directories under [rootDir] whose
     * older segments exceed the lowered caps.
     */
    fun updateMaxLogBytes(
        newMaxLogBytes: Long,
        newMaxGlobalLogBytes: Long = effectiveMaxGlobalLogBytes.get(),
    ) {
        val clamped = newMaxLogBytes.coerceAtLeast(0L)
        val clampedGlobal = newMaxGlobalLogBytes.coerceAtLeast(0L)
        val previous = effectiveMaxLogBytes.getAndSet(clamped)
        val previousGlobal = effectiveMaxGlobalLogBytes.getAndSet(clampedGlobal)
        if (clamped < previous) {
            val accountDirs = storeLock.readLock().withLock {
                ensureStorageAccountingSeeded()
                accountStates.values.map { it.accountDir }
            }
            for (accountDir in accountDirs) {
                storeLock.readLock().withLock {
                    lockForAccount(accountDir.path).withLock {
                        if (!accountDir.isDirectory) return@withLock
                        onBeforeAccountPruneForTesting?.invoke(accountDir)
                        val activeSegment = resolveActiveSegmentLocked(accountDir) ?: return@withLock
                        if (pruneOldSegmentsLocked(accountDir, activeSegment)) {
                            rewriteSegmentIndexLocked(accountDir, activeSegment)
                        }
                    }
                }
            }
        }
        if (clamped < previous || clampedGlobal < previousGlobal) {
            enforceGlobalCap(protectedAccountDirPath = null)
        }
    }

    fun append(
        accountKey: String,
        record: ChatLogRecord,
        legacyAccountKey: String? = null,
    ) {
        val cleanMsg = record.message.trim()
        if (cleanMsg.isEmpty()) return
        val cleanRecord = record.copy(message = cleanMsg)
        val lineBytes = "${encodeRecord(cleanRecord)}\n".toByteArray(Charsets.UTF_8)
        migrateLegacyIfNeeded(accountKey, legacyAccountKey)
        val accountDir = dirForAccount(accountKey)
        val cacheKey = accountDir.path
        var rotated = false
        storeLock.readLock().withLock {
            lockForAccount(cacheKey).withLock {
                ensureAccountStateRegisteredLocked(accountDir)
                val _ = accountDir.mkdirs()

                var sealedPrevious: Pair<File, SegmentSummary>? = null
                var active = activeSegments[cacheKey]?.takeIf { it.exists() && it.parentFile == accountDir }
                if (active == null) {
                    val existingSegments = numberedSegments(accountDir)
                    active = existingSegments.lastOrNull()
                    if (active == null) {
                        active = segmentFile(accountDir, 1L)
                        rotated = true
                    }
                }
                if (active.exists() && active.length() > 0L && active.length() + lineBytes.size > effectiveMaxSegmentBytes) {
                    val prevSummary = activeSummaries.remove(active.path)?.toImmutable(
                        fileSizeBytes = active.length(),
                        lastModifiedMs = active.lastModified(),
                    )
                    if (prevSummary != null) {
                        sealedSummaries[active.path] = prevSummary
                        sealedPrevious = active to prevSummary
                    }
                    val nextId = (parseSegmentId(active.name) ?: 0L) + 1L
                    active = segmentFile(accountDir, nextId)
                    rotated = true
                }
                activeSegments[cacheKey] = active

                val createdNewFile = !active.exists()
                val preWriteLength = if (createdNewFile) 0L else active.length()
                val activeSummary =
                    if (preWriteLength == 0L) {
                        MutableSegmentSummary().also { activeSummaries[active.path] = it }
                    } else {
                        activeSummaries[active.path]?.takeIf { it.fileSizeBytes == preWriteLength }
                    }

                FileOutputStream(active, true).use { out ->
                    out.write(lineBytes)
                }

                val postWriteLength = active.length()
                val postWriteMtime = active.lastModified()
                if (activeSummary != null) {
                    activeSummary.record(cleanRecord, postWriteLength, postWriteMtime)
                }

                val bytesAdded = (postWriteLength - preWriteLength).coerceAtLeast(0L)
                recordAccountAppendLocked(
                    accountDir = accountDir,
                    bytesAdded = bytesAdded,
                    activeSegmentName = active.name,
                    segmentCountDelta = if (createdNewFile) 1 else 0,
                )

                if (sealedPrevious != null) {
                    appendSegmentIndexEntryLocked(accountDir, sealedPrevious.first.name, sealedPrevious.second)
                }

                if (rotated) {
                    val pruned = pruneOldSegmentsLocked(accountDir, active)
                    if (pruned) {
                        rewriteSegmentIndexLocked(accountDir, active)
                    }
                }
            }
        }
        _appendCount.update { it + 1L }
        if (rotated) {
            val globalCap = effectiveMaxGlobalLogBytes.get()
            if (globalCap > 0L && (!storageSeeded || totalBytesCounter.get() > globalCap)) {
                scheduleGlobalCapEnforcement(protectedAccountDirPath = cacheKey)
            }
        }
    }

    fun loadAll(
        accountKey: String,
        legacyAccountKey: String? = null,
    ): List<ChatLogRecord> {
        val snapshots = snapshotAccountFiles(accountKey, legacyAccountKey)
        if (snapshots.isEmpty()) return emptyList()
        val records = ArrayList<ChatLogRecord>()
        for (snapshot in snapshots) {
            val summaryBuilder = if (!snapshot.isActive && snapshot.cachedSummary == null) MutableSegmentSummary() else null
            val readOk =
                readSnapshotLines(snapshot) { line ->
                    val rec = decodeRecord(line) ?: return@readSnapshotLines
                    records.add(rec)
                    summaryBuilder?.record(rec, snapshot.length, snapshot.lastModifiedMs)
                }
            if (readOk && summaryBuilder != null) {
                sealedSummaries[snapshot.file.path] = summaryBuilder.toImmutable(snapshot.length, snapshot.lastModifiedMs)
            }
        }
        return records
    }

    /**
     * Streams the active account's transcript segments (newest segment first) into bounded
     * per-channel [ArrayDeque] buffers without calling [loadAll], returning recent records
     * grouped by `channelKey` in chronological order within each channel.
     *
     * Retains at most [maxPerChannel] recent lines per channel and at most [maxThreads] most
     * recently active non-local conversation threads (plus [CHANNEL_LOCAL] when present).
     */
    fun loadRecentByChannel(
        accountKey: String,
        maxPerChannel: Int = DEFAULT_HYDRATION_MAX_PER_CHANNEL,
        maxThreads: Int = DEFAULT_HYDRATION_MAX_THREADS,
        legacyAccountKey: String? = null,
    ): Map<String, List<ChatLogRecord>> {
        if (maxPerChannel <= 0 || maxThreads <= 0) return emptyMap()
        val snapshots = snapshotAccountFiles(accountKey, legacyAccountKey)
        if (snapshots.isEmpty()) return emptyMap()

        val accumulated = LinkedHashMap<String, ArrayDeque<ChatLogRecord>>()
        val lastTimestamp = HashMap<String, Long>()

        for (snapshot in snapshots.asReversed()) {
            val segPerChannel = HashMap<String, ArrayDeque<ChatLogRecord>>()
            val summaryBuilder = if (!snapshot.isActive && snapshot.cachedSummary == null) MutableSegmentSummary() else null
            val readOk =
                readSnapshotLines(snapshot) { line ->
                    val record = decodeRecord(line) ?: return@readSnapshotLines
                    summaryBuilder?.record(record, snapshot.length, snapshot.lastModifiedMs)
                    val key = record.channelKey
                    if (key.isBlank()) return@readSnapshotLines
                    val prevTs = lastTimestamp[key] ?: Long.MIN_VALUE
                    if (record.timestampMs >= prevTs) {
                        lastTimestamp[key] = record.timestampMs
                    }
                    val alreadyHave = accumulated[key]?.size ?: 0
                    val needed = maxPerChannel - alreadyHave
                    if (needed <= 0) return@readSnapshotLines
                    val deque = segPerChannel.getOrPut(key) { ArrayDeque(minOf(needed, 16)) }
                    if (deque.size >= needed) {
                        val _ = deque.removeFirst()
                    }
                    deque.addLast(record)
                }
            if (readOk && summaryBuilder != null) {
                sealedSummaries[snapshot.file.path] = summaryBuilder.toImmutable(snapshot.length, snapshot.lastModifiedMs)
            }

            for ((key, segDeque) in segPerChannel) {
                val existing = accumulated[key]
                if (existing == null) {
                    accumulated[key] = segDeque
                } else {
                    val merged = ArrayDeque<ChatLogRecord>(segDeque.size + existing.size)
                    merged.addAll(segDeque)
                    merged.addAll(existing)
                    accumulated[key] = merged
                }
            }

            if (hasFullHydrationWindow(accumulated, lastTimestamp, maxPerChannel, maxThreads)) {
                break
            }
        }

        if (accumulated.isEmpty()) return emptyMap()

        val result = LinkedHashMap<String, List<ChatLogRecord>>()
        accumulated[CHANNEL_LOCAL]?.let { localRecords ->
            if (localRecords.isNotEmpty()) {
                result[CHANNEL_LOCAL] = localRecords.toList()
            }
        }

        val recentThreadKeys = accumulated.keys
            .asSequence()
            .filter { it != CHANNEL_LOCAL }
            .sortedByDescending { lastTimestamp[it] ?: Long.MIN_VALUE }
            .take(maxThreads)

        for (key in recentThreadKeys) {
            val records = accumulated[key] ?: continue
            if (records.isNotEmpty()) {
                result[key] = records.toList()
            }
        }
        return result
    }

    /**
     * Streams segments newest-first to produce a bounded newest-first display window, channel
     * index, and total counts without loading all decoded records into memory at once and without
     * scanning older segments once the requested display window is satisfied.
     */
    fun loadWindow(
        accountKey: String,
        query: String = "",
        channelKey: String = CHANNEL_ALL,
        limit: Int = DEFAULT_DISPLAY_WINDOW,
        legacyAccountKey: String? = null,
        icOnly: Boolean = false,
        startTimestampMs: Long? = null,
        endTimestampMs: Long? = null,
    ): ChatLogWindow {
        val effectiveLimit = limit.coerceAtLeast(0)
        val snapshots = snapshotAccountFiles(accountKey, legacyAccountKey)
        if (snapshots.isEmpty()) {
            return ChatLogWindow(
                records = emptyList(),
                totalStoredCount = 0,
                totalMatchingCount = 0,
                channels = listOf(CHANNEL_ALL to "All"),
                hasMore = false,
            )
        }

        val normalizedQuery = query.trim().lowercase(Locale.US)
        val isUnfilteredQuery = normalizedQuery.isEmpty() &&
            !icOnly &&
            startTimestampMs == null &&
            endTimestampMs == null
        val collected = ArrayList<ChatLogRecord>(minOf(effectiveLimit, 64))
        val channelMap = LinkedHashMap<String, String>()
        channelMap[CHANNEL_ALL] = "All"
        var totalStoredCount = 0
        var totalMatchingCount = 0
        var hasMoreMatches = false
        val newlyComputedSealed = ArrayList<Pair<File, SegmentSummary>>()

        for (snapshot in snapshots.asReversed()) {
            val summary = snapshot.cachedSummary

            if (summary != null) {
                val channelMatches =
                    if (channelKey == CHANNEL_ALL) {
                        summary.recordCount
                    } else {
                        summary.channelCounts[channelKey] ?: 0
                    }

                // When the display window is already satisfied (or the segment has no records for
                // the selected channel), aggregate counts & channels from cached metadata without
                // opening or reading the segment file on disk.
                val skipDiskRead =
                    when {
                        channelMatches == 0 -> true
                        isUnfilteredQuery && collected.size >= effectiveLimit -> true
                        !isUnfilteredQuery && collected.size >= effectiveLimit && hasMoreMatches -> true
                        else -> false
                    }

                if (skipDiskRead) {
                    totalStoredCount += summary.recordCount
                    if (isUnfilteredQuery) {
                        totalMatchingCount += channelMatches
                        if (totalMatchingCount > collected.size) {
                            hasMoreMatches = true
                        }
                    }
                    for ((key, label) in summary.channelLabels) {
                        if (key.isNotBlank() && key !in channelMap) {
                            channelMap[key] = label.ifBlank { key }
                        }
                    }
                    continue
                }
            } else if (!isUnfilteredQuery && collected.size >= effectiveLimit && hasMoreMatches) {
                // Bounded filtered search already has `effectiveLimit` records and confirmed more
                // exist; avoid scanning uncached older segments.
                continue
            }

            val remaining = (effectiveLimit - collected.size).coerceAtLeast(0)
            val segMatched = if (remaining > 0) ArrayDeque<ChatLogRecord>(minOf(remaining, 64)) else null
            val summaryBuilder = if (summary == null) MutableSegmentSummary() else null
            var segStoredCount = 0
            var segMatchCount = 0

            val readOk =
                readSnapshotLines(snapshot) { line ->
                    val rec = decodeRecord(line) ?: return@readSnapshotLines
                    segStoredCount++
                    summaryBuilder?.record(rec, snapshot.length, snapshot.lastModifiedMs)
                    if (rec.channelKey.isNotBlank() && rec.channelKey !in channelMap) {
                        channelMap[rec.channelKey] = rec.channelLabel.ifBlank { rec.channelKey }
                    }
                    if (matchesRecord(rec, normalizedQuery, channelKey, icOnly, startTimestampMs, endTimestampMs)) {
                        segMatchCount++
                        if (segMatched != null) {
                            if (segMatched.size >= remaining) {
                                val _ = segMatched.removeFirst()
                            }
                            segMatched.addLast(rec)
                        }
                    }
                }

            if (!readOk) continue

            totalStoredCount += segStoredCount
            totalMatchingCount += segMatchCount
            if (segMatched != null && segMatched.isNotEmpty()) {
                for (i in segMatched.size - 1 downTo 0) {
                    collected.add(segMatched[i])
                }
            }
            if (totalMatchingCount > collected.size) {
                hasMoreMatches = true
            }

            if (summaryBuilder != null) {
                val computed = summaryBuilder.toImmutable(snapshot.length, snapshot.lastModifiedMs)
                if (!snapshot.isActive) {
                    sealedSummaries[snapshot.file.path] = computed
                    newlyComputedSealed.add(snapshot.file to computed)
                }
            }
        }

        if (newlyComputedSealed.isNotEmpty()) {
            val accountDir = snapshots.first().file.parentFile
            if (accountDir != null) {
                persistSealedSummaries(accountDir, newlyComputedSealed)
            }
        }

        return ChatLogWindow(
            records = collected,
            totalStoredCount = totalStoredCount,
            totalMatchingCount = totalMatchingCount,
            channels = channelMap.entries.map { it.key to it.value },
            hasMore = hasMoreMatches || totalMatchingCount > collected.size,
        )
    }

    /**
     * Streams matching transcript records directly to [output] as UTF-8 plain text in a single pass
     * over the snapshotted log segments without holding the store lock during disk reads or output
     * writes and without materializing large exports in memory. Does not close [output].
     *
     * @return number of exported transcript entries.
     */
    fun exportPlainText(
        accountKey: String,
        output: OutputStream,
        accountLabel: String,
        query: String = "",
        channelKey: String = CHANNEL_ALL,
        channelLabel: String = "All Channels",
        legacyAccountKey: String? = null,
        icOnly: Boolean = false,
        startTimestampMs: Long? = null,
        endTimestampMs: Long? = null,
    ): Int {
        val snapshots = snapshotAccountFiles(accountKey, legacyAccountKey)
        val normalizedQuery = query.trim().lowercase(Locale.US)
        val headerScopeLabel = if (icOnly) "$channelLabel · IC Only" else channelLabel
        var matchCount = 0

        if (snapshots.isEmpty()) {
            val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
            writer.write("# Linkpoint Chat Log — $accountLabel ($headerScopeLabel)")
            writer.newLine()
            writer.write("# Entries: 0")
            writer.newLine()
            writer.newLine()
            writer.flush()
            return 0
        }

        val lineSepBytes = System.lineSeparator().toByteArray(Charsets.UTF_8)
        ExportBodySpool(EXPORT_SPOOL_MEMORY_LIMIT_BYTES).use { spool ->
            for (snapshot in snapshots) {
                val summary = snapshot.cachedSummary
                if (channelKey != CHANNEL_ALL && summary != null && (summary.channelCounts[channelKey] ?: 0) == 0) {
                    continue
                }
                val summaryBuilder = if (!snapshot.isActive && summary == null) MutableSegmentSummary() else null
                val readOk =
                    readSnapshotLines(snapshot) { line ->
                        val rec = decodeRecord(line) ?: return@readSnapshotLines
                        summaryBuilder?.record(rec, snapshot.length, snapshot.lastModifiedMs)
                        if (matchesRecord(rec, normalizedQuery, channelKey, icOnly, startTimestampMs, endTimestampMs)) {
                            matchCount++
                            spool.writeLine(formatRecordLine(rec).toByteArray(Charsets.UTF_8), lineSepBytes)
                        }
                    }
                if (readOk && summaryBuilder != null) {
                    sealedSummaries[snapshot.file.path] = summaryBuilder.toImmutable(snapshot.length, snapshot.lastModifiedMs)
                }
            }

            val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
            writer.write("# Linkpoint Chat Log — $accountLabel ($headerScopeLabel)")
            writer.newLine()
            writer.write("# Entries: $matchCount")
            writer.newLine()
            writer.newLine()
            writer.flush()
            spool.copyTo(output)
            output.flush()
        }
        return matchCount
    }

    fun clear(
        accountKey: String,
        legacyAccountKey: String? = null,
    ) {
        val accountDir = dirForAccount(accountKey)
        clearSingleAccountDir(accountDir)
        if (!legacyAccountKey.isNullOrBlank()) {
            val legacyDir = legacyDirForAccount(legacyAccountKey)
            if (legacyDir != accountDir) {
                clearSingleAccountDir(legacyDir)
            }
        }
    }

    /**
     * Deletes all persisted chat transcripts belonging to a deleted grid, covering both the
     * canonical `chat_logs/<gridCacheKey>/` hierarchy and any legacy flat `chat_logs/<grid>_*`
     * directories.
     */
    fun clearGrid(gridCacheKey: String, legacyGridKey: String? = null) {
        if (gridCacheKey.isBlank()) return
        storeLock.writeLock().withLock {
            val safeCanonical = GridCacheKey.sanitize(gridCacheKey)
            val canonicalDir = File(rootDir, safeCanonical)
            if (canonicalDir.exists() && canonicalDir.parentFile == rootDir) {
                val canonicalPrefix = canonicalDir.path
                evictCachesForPrefixLocked(canonicalPrefix)
                evictAccountStatesForPrefixWriteLocked(canonicalPrefix)
                val _ = canonicalDir.deleteRecursively()
            }
            val prefixes = buildSet {
                add("${safeCanonical}_")
                val cleanLegacy = legacyGridKey?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanLegacy != null) {
                    add("${sanitizeKey(cleanLegacy)}_")
                }
            }
            rootDir.listFiles()?.forEach { child ->
                if (child.isDirectory &&
                    orderedLogFiles(child).isNotEmpty() &&
                    prefixes.any { child.name.startsWith(it) }
                ) {
                    evictCachesForPrefixLocked(child.path)
                    evictAccountStatesForPrefixWriteLocked(child.path)
                    val _ = child.deleteRecursively()
                }
            }
        }
    }

    /** Total bytes currently stored on disk across all segments and legacy logs for [accountKey]. */
    fun totalBytesOnDisk(accountKey: String): Long = storeLock.readLock().withLock {
        ensureStorageAccountingSeeded()
        accountStates[dirForAccount(accountKey).path]?.totalBytes ?: 0L
    }

    /** Total bytes currently stored on disk across all canonical and legacy account directories. */
    fun totalBytesOnDisk(): Long = storeLock.readLock().withLock {
        ensureStorageAccountingSeeded()
        totalBytesCounter.get().coerceAtLeast(0L)
    }

    /**
     * Total bytes stored under legacy flat `chat_logs/<account>/` directories that cannot be
     * attributed to a canonical `<gridCacheKey>` parent directory.
     */
    fun sharedLegacyBytesOnDisk(): Long = storeLock.readLock().withLock {
        ensureStorageAccountingSeeded()
        var sum = 0L
        for (state in accountStates.values) {
            if (state.gridKey == null) {
                sum += state.totalBytes
            }
        }
        sum
    }

    /** Per-grid chat transcript bytes across canonical `chat_logs/<gridCacheKey>/<accountHash>/` dirs. */
    fun perGridBytesOnDisk(): Map<String, Long> = storeLock.readLock().withLock {
        ensureStorageAccountingSeeded()
        val byGrid = LinkedHashMap<String, Long>()
        for (state in accountStates.values) {
            val gridKey = state.gridKey ?: continue
            val bytes = state.totalBytes
            if (bytes > 0L) {
                byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + bytes
            }
        }
        byGrid
    }

    /**
     * Reclaims up to [bytesToFree] bytes by deleting older non-active segment files, prioritizing
     * inactive accounts first and never deleting any account's latest active segment.
     */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return reclaimOlderSegments(bytesToFree = bytesToFree, protectedAccountDirPath = null)
    }

    fun logFilesForAccount(accountKey: String): List<File> = storeLock.readLock().withLock {
        val accountDir = dirForAccount(accountKey)
        lockForAccount(accountDir.path).withLock {
            orderedLogFiles(accountDir)
        }
    }

    fun fileForAccount(accountKey: String): File = legacyFile(dirForAccount(accountKey))

    fun migrateLegacyAccountIfNeeded(accountKey: String, legacyAccountKey: String?) {
        migrateLegacyIfNeeded(accountKey, legacyAccountKey)
    }

    private fun lockForAccount(accountDirPath: String): ReentrantLock = accountLocks.computeIfAbsent(accountDirPath) { ReentrantLock() }

    private fun clearSingleAccountDir(accountDir: File) {
        storeLock.readLock().withLock {
            lockForAccount(accountDir.path).withLock {
                ensureAccountStateRegisteredLocked(accountDir)
                clearAccountDirLocked(accountDir)
            }
        }
    }

    private fun dirForAccount(accountKey: String): File {
        val parsed = parseCanonicalAccountScope(accountKey)
        if (parsed != null) {
            val (gridScope, accountHash) = parsed
            return File(File(rootDir, gridScope), accountHash)
        }
        return File(rootDir, sanitizeKey(accountKey))
    }

    private fun legacyDirForAccount(legacyAccountKey: String): File = File(rootDir, sanitizeKey(legacyAccountKey))

    private fun gridKeyForAccountDir(accountDir: File): String? {
        val parent = accountDir.parentFile ?: return null
        return when {
            parent == rootDir -> null
            parent.parentFile == rootDir -> GridCacheKey.sanitize(parent.name)
            else -> null
        }
    }

    private fun clearAccountDirLocked(accountDir: File) {
        evictCachesForPrefixLocked(accountDir.path)
        for (file in orderedLogFiles(accountDir)) {
            if (file.exists()) {
                val _ = file.delete()
            }
        }
        val idxFile = indexFile(accountDir)
        if (idxFile.exists()) {
            val _ = idxFile.delete()
        }
        pruneEmptyParents(accountDir)
        // Clear allows segment numbering to restart. Invalidate old reclamation snapshots
        // even if a deletion fails, and account for any file that remains on disk.
        refreshAccountStateLocked(accountDir, invalidatePruneGeneration = true)
    }

    private fun migrateLegacyIfNeeded(accountKey: String, legacyAccountKey: String?) {
        if (legacyAccountKey.isNullOrBlank()) return
        val canonicalDir = dirForAccount(accountKey)
        val legacyDir = legacyDirForAccount(legacyAccountKey)
        if (legacyDir == canonicalDir || !legacyDir.isDirectory) return
        storeLock.writeLock().withLock {
            if (!legacyDir.isDirectory) return
            val legacyFiles = orderedLogFiles(legacyDir)
            if (legacyFiles.isEmpty()) return
            if (orderedLogFiles(canonicalDir).isNotEmpty()) return
            ensureAccountStateRegisteredLocked(legacyDir)
            ensureAccountStateRegisteredLocked(canonicalDir)
            val _ = canonicalDir.mkdirs()
            for (src in legacyFiles) {
                val dest = File(canonicalDir, src.name)
                val moved = src.renameTo(dest)
                if (!moved) {
                    try {
                        val _ = src.copyTo(dest, overwrite = false)
                        val _ = src.delete()
                    } catch (_: Exception) {
                        // Best-effort migration; leave legacy file intact if copy fails.
                    }
                }
            }
            val legacyIdx = indexFile(legacyDir)
            if (legacyIdx.exists()) {
                val _ = legacyIdx.delete()
            }
            evictCachesForPrefixLocked(legacyDir.path)
            evictCachesForPrefixLocked(canonicalDir.path)
            pruneEmptyParents(legacyDir)
            refreshAccountStateLocked(legacyDir, invalidatePruneGeneration = true)
            refreshAccountStateLocked(canonicalDir, invalidatePruneGeneration = true)
        }
    }

    private fun pruneEmptyParents(dir: File?) {
        var current = dir
        while (current != null && current != rootDir) {
            val children = current.listFiles()
            if (children == null || children.isNotEmpty()) break
            if (!current.delete()) break
            current = current.parentFile
        }
    }

    private fun legacyFile(accountDir: File): File = File(accountDir, LEGACY_FILENAME)

    private fun segmentFile(accountDir: File, id: Long): File = File(accountDir, String.format(Locale.US, "segment-%012d.log", id))

    private fun numberedSegments(accountDir: File): List<File> {
        val listed = accountDir.listFiles() ?: return emptyList()
        return listed
            .mapNotNull { file ->
                if (!file.isFile) return@mapNotNull null
                val id = parseSegmentId(file.name) ?: return@mapNotNull null
                id to file
            }.sortedBy { it.first }
            .map { it.second }
    }

    private fun orderedLogFiles(accountDir: File): List<File> {
        if (!accountDir.isDirectory) return emptyList()
        val files = ArrayList<File>()
        val legacy = legacyFile(accountDir)
        if (legacy.isFile) {
            files.add(legacy)
        }
        files.addAll(numberedSegments(accountDir))
        return files
    }

    private data class AccountDirEntry(
        val accountDir: File,
        val gridKey: String?,
    )

    private data class AccountStorageState(
        val accountDir: File,
        val gridKey: String?,
        val totalBytes: Long,
        val activeSegmentName: String?,
        val segmentCount: Int,
        val activeAccount: Boolean,
        // Stable across append/rotation/prune accounting updates, new after clear or migration.
        val pruneGeneration: Any = Any(),
    )

    private data class TrimmableSegment(
        val accountDir: File,
        val file: File,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val isActiveAccount: Boolean,
        val pruneGeneration: Any,
    )

    private fun ensureStorageAccountingSeeded() {
        if (storageSeeded) return
        synchronized(seedLock) {
            if (storageSeeded) return
            for (entry in discoverAllAccountDirsOnDisk()) {
                val path = entry.accountDir.path
                if (accountStates.containsKey(path)) continue
                val files = orderedLogFiles(entry.accountDir)
                val bytes = files.sumOf { it.length().coerceAtLeast(0L) }
                val state = AccountStorageState(
                    accountDir = entry.accountDir,
                    gridKey = entry.gridKey,
                    totalBytes = bytes,
                    activeSegmentName = files.lastOrNull()?.name,
                    segmentCount = files.size,
                    activeAccount = activeSegments.containsKey(path),
                )
                val prev = accountStates.putIfAbsent(path, state)
                if (prev == null && bytes > 0L) {
                    val _ = totalBytesCounter.addAndGet(bytes)
                }
            }
            storageSeeded = true
        }
    }

    private fun ensureAccountStateRegisteredLocked(accountDir: File) {
        val path = accountDir.path
        if (accountStates.containsKey(path)) return
        val files = orderedLogFiles(accountDir)
        val bytes = files.sumOf { it.length().coerceAtLeast(0L) }
        val state = AccountStorageState(
            accountDir = accountDir,
            gridKey = gridKeyForAccountDir(accountDir),
            totalBytes = bytes,
            activeSegmentName = files.lastOrNull()?.name,
            segmentCount = files.size,
            activeAccount = activeSegments.containsKey(path),
        )
        val prev = accountStates.putIfAbsent(path, state)
        if (prev == null && bytes > 0L) {
            val _ = totalBytesCounter.addAndGet(bytes)
        }
    }

    private fun recordAccountAppendLocked(
        accountDir: File,
        bytesAdded: Long,
        activeSegmentName: String,
        segmentCountDelta: Int,
    ) {
        val path = accountDir.path
        val prev = accountStates[path]
        val newTotal = ((prev?.totalBytes ?: 0L) + bytesAdded).coerceAtLeast(0L)
        val newSegCount = ((prev?.segmentCount ?: 0) + segmentCountDelta).coerceAtLeast(1)
        val next = AccountStorageState(
            accountDir = accountDir,
            gridKey = prev?.gridKey ?: gridKeyForAccountDir(accountDir),
            totalBytes = newTotal,
            activeSegmentName = activeSegmentName,
            segmentCount = newSegCount,
            activeAccount = true,
            pruneGeneration = prev?.pruneGeneration ?: Any(),
        )
        val old = accountStates.put(path, next)
        val delta = newTotal - (old?.totalBytes ?: 0L)
        if (delta != 0L) {
            val _ = totalBytesCounter.addAndGet(delta)
        }
    }

    private fun updateAccountStateLocked(
        accountDir: File,
        totalBytes: Long,
        activeSegmentName: String?,
        segmentCount: Int,
        activeAccount: Boolean,
        invalidatePruneGeneration: Boolean = false,
    ) {
        val path = accountDir.path
        val clampedBytes = totalBytes.coerceAtLeast(0L)
        val clampedCount = segmentCount.coerceAtLeast(0)
        if (storageSeeded && clampedBytes == 0L && clampedCount == 0) {
            val removed = accountStates.remove(path)
            if (removed != null && removed.totalBytes > 0L) {
                val _ = totalBytesCounter.addAndGet(-removed.totalBytes)
            }
            return
        }
        val next = AccountStorageState(
            accountDir = accountDir,
            gridKey = gridKeyForAccountDir(accountDir),
            totalBytes = clampedBytes,
            activeSegmentName = activeSegmentName,
            segmentCount = clampedCount,
            activeAccount = activeAccount,
            pruneGeneration = if (invalidatePruneGeneration) Any() else accountStates[path]?.pruneGeneration ?: Any(),
        )
        val prev = accountStates.put(path, next)
        val delta = clampedBytes - (prev?.totalBytes ?: 0L)
        if (delta != 0L) {
            val _ = totalBytesCounter.addAndGet(delta)
        }
    }

    private fun refreshAccountStateLocked(
        accountDir: File,
        invalidatePruneGeneration: Boolean = false,
    ) {
        val files = orderedLogFiles(accountDir)
        val bytes = files.sumOf { it.length().coerceAtLeast(0L) }
        updateAccountStateLocked(
            accountDir = accountDir,
            totalBytes = bytes,
            activeSegmentName = files.lastOrNull()?.name,
            segmentCount = files.size,
            activeAccount = activeSegments.containsKey(accountDir.path),
            invalidatePruneGeneration = invalidatePruneGeneration,
        )
    }

    private fun evictAccountStatesForPrefixWriteLocked(prefixPath: String) {
        val childPrefix = "$prefixPath${File.separator}"
        val keysToRemove = accountStates.keys.filter { it == prefixPath || it.startsWith(childPrefix) }
        for (key in keysToRemove) {
            val removed = accountStates.remove(key)
            if (removed != null && removed.totalBytes > 0L) {
                val _ = totalBytesCounter.addAndGet(-removed.totalBytes)
            }
            val _ = accountLocks.remove(key)
        }
    }

    private fun discoverAllAccountDirsOnDisk(): List<AccountDirEntry> {
        val _ = storageDiscoveryWalkCount.incrementAndGet()
        if (!rootDir.isDirectory) return emptyList()
        val children = rootDir.listFiles() ?: return emptyList()
        val out = ArrayList<AccountDirEntry>()
        for (child in children) {
            if (!child.isDirectory) continue
            if (orderedLogFiles(child).isNotEmpty()) {
                out.add(AccountDirEntry(accountDir = child, gridKey = null))
            }
            val grandChildren = child.listFiles() ?: continue
            val gridKey = GridCacheKey.sanitize(child.name)
            for (grandChild in grandChildren) {
                if (grandChild.isDirectory && orderedLogFiles(grandChild).isNotEmpty()) {
                    out.add(AccountDirEntry(accountDir = grandChild, gridKey = gridKey))
                }
            }
        }
        return out
    }

    private fun resolveActiveSegmentLocked(
        accountDir: File,
        files: List<File> = orderedLogFiles(accountDir),
    ): File? {
        if (files.isEmpty()) return null
        val tracked = activeSegments[accountDir.path]
        if (tracked != null && tracked.isFile && tracked.parentFile == accountDir) {
            return tracked
        }
        return files.last()
    }

    private fun scheduleGlobalCapEnforcement(protectedAccountDirPath: String) {
        lastProtectedAccountDirPath.set(protectedAccountDirPath)
        globalPruneRequested.set(true)
        if (globalPruneRunning.compareAndSet(false, true)) {
            globalPruneExecutor.execute { runGlobalPruneLoop() }
        }
    }

    internal fun awaitGlobalPruneIdleForTesting(timeoutMs: Long = 5_000L): Boolean {
        var remainingNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(0L))
        globalPruneIdleLock.withLock {
            while (globalPruneRunning.get() || globalPruneRequested.get()) {
                if (remainingNanos <= 0L) return false
                remainingNanos = globalPruneIdleCondition.awaitNanos(remainingNanos)
            }
            return true
        }
    }

    private fun runGlobalPruneLoop() {
        try {
            while (globalPruneRequested.getAndSet(false)) {
                val protectedPath = lastProtectedAccountDirPath.get()
                val _ = runCatching {
                    enforceGlobalCap(protectedAccountDirPath = protectedPath)
                }
            }
        } finally {
            globalPruneRunning.set(false)
            if (globalPruneRequested.get() && globalPruneRunning.compareAndSet(false, true)) {
                globalPruneExecutor.execute { runGlobalPruneLoop() }
            } else {
                globalPruneIdleLock.withLock {
                    globalPruneIdleCondition.signalAll()
                }
            }
        }
    }

    private fun enforceGlobalCap(protectedAccountDirPath: String?) {
        val globalCap = effectiveMaxGlobalLogBytes.get()
        if (globalCap <= 0L) return
        val totalBytes = storeLock.readLock().withLock {
            ensureStorageAccountingSeeded()
            totalBytesCounter.get()
        }
        val overflow = (totalBytes - globalCap).coerceAtLeast(0L)
        if (overflow <= 0L) return
        val _ = reclaimOlderSegments(bytesToFree = overflow, protectedAccountDirPath = protectedAccountDirPath)
    }

    private fun reclaimOlderSegments(
        bytesToFree: Long,
        protectedAccountDirPath: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val inactiveAccountDirs = ArrayList<File>()
        val activeAccountDirs = ArrayList<File>()
        storeLock.readLock().withLock {
            ensureStorageAccountingSeeded()
            for (state in accountStates.values) {
                if (state.segmentCount <= 1) continue
                val path = state.accountDir.path
                val isActiveAccount = activeSegments.containsKey(path) ||
                    (protectedAccountDirPath != null && path == protectedAccountDirPath)
                if (isActiveAccount) {
                    activeAccountDirs.add(state.accountDir)
                } else {
                    inactiveAccountDirs.add(state.accountDir)
                }
            }
        }
        if (inactiveAccountDirs.isEmpty() && activeAccountDirs.isEmpty()) return PurgeResult()

        val candidates = ArrayList<TrimmableSegment>()
        var inactiveCandidateBytes = 0L
        fun collectCandidates(dirs: List<File>, isActiveFallback: Boolean) {
            for (accountDir in dirs) {
                storeLock.readLock().withLock {
                    lockForAccount(accountDir.path).withLock {
                        if (!accountDir.isDirectory) return@withLock
                        val files = orderedLogFiles(accountDir)
                        if (files.size <= 1) return@withLock
                        ensureAccountStateRegisteredLocked(accountDir)
                        val generation = accountStates[accountDir.path]?.pruneGeneration ?: return@withLock
                        val activeSegment = resolveActiveSegmentLocked(accountDir, files) ?: files.last()
                        val isActiveAccount = isActiveFallback ||
                            activeSegments.containsKey(accountDir.path) ||
                            (protectedAccountDirPath != null && accountDir.path == protectedAccountDirPath)
                        for (file in files) {
                            if (file == activeSegment) continue
                            val size = file.length().coerceAtLeast(0L)
                            candidates.add(
                                TrimmableSegment(
                                    accountDir = accountDir,
                                    file = file,
                                    sizeBytes = size,
                                    lastModifiedMs = file.lastModified(),
                                    isActiveAccount = isActiveAccount,
                                    pruneGeneration = generation,
                                ),
                            )
                            if (!isActiveAccount) {
                                inactiveCandidateBytes += size
                            }
                        }
                    }
                }
            }
        }
        collectCandidates(inactiveAccountDirs, isActiveFallback = false)
        if (inactiveCandidateBytes < bytesToFree && activeAccountDirs.isNotEmpty()) {
            collectCandidates(activeAccountDirs, isActiveFallback = true)
        }
        if (candidates.isEmpty()) return PurgeResult()
        candidates.sortWith(
            compareBy<TrimmableSegment> { it.isActiveAccount }
                .thenBy { it.lastModifiedMs }
                .thenBy { it.file.absolutePath },
        )

        var filesRemoved = 0
        var bytesFreed = 0L
        var idx = 0
        while (idx < candidates.size && bytesFreed < bytesToFree) {
            val victimDir = candidates[idx].accountDir
            var runEnd = idx + 1
            while (runEnd < candidates.size && candidates[runEnd].accountDir == victimDir) {
                runEnd++
            }
            storeLock.readLock().withLock {
                lockForAccount(victimDir.path).withLock {
                    if (!victimDir.isDirectory) return@withLock
                    onBeforeAccountPruneForTesting?.invoke(victimDir)
                    val activeSegment = resolveActiveSegmentLocked(victimDir)
                    var deletedInAccount = false
                    var i = idx
                    while (i < runEnd && bytesFreed < bytesToFree) {
                        val candidate = candidates[i]
                        i++
                        // A clear/recreate or migration may reuse a segment filename while
                        // the sweep is between collection and deletion. Never evict new data
                        // based on that stale path, even with identical size/timestamp.
                        if (accountStates[victimDir.path]?.pruneGeneration !== candidate.pruneGeneration ||
                            candidate.file == activeSegment ||
                            !candidate.file.isFile ||
                            candidate.file.lastModified() != candidate.lastModifiedMs ||
                            candidate.file.length().coerceAtLeast(0L) != candidate.sizeBytes
                        ) {
                            continue
                        }
                        val actualSize = candidate.sizeBytes
                        if (runCatching { candidate.file.delete() }.getOrDefault(false)) {
                            val _ = sealedSummaries.remove(candidate.file.path)
                            val _ = activeSummaries.remove(candidate.file.path)
                            filesRemoved++
                            bytesFreed += actualSize
                            deletedInAccount = true
                        }
                    }
                    if (deletedInAccount) {
                        val remainingFiles = orderedLogFiles(victimDir)
                        val remainingBytes = remainingFiles.sumOf { it.length().coerceAtLeast(0L) }
                        val newActive = resolveActiveSegmentLocked(victimDir, remainingFiles)
                        updateAccountStateLocked(
                            accountDir = victimDir,
                            totalBytes = remainingBytes,
                            activeSegmentName = newActive?.name,
                            segmentCount = remainingFiles.size,
                            activeAccount = activeSegments.containsKey(victimDir.path),
                        )
                        rewriteSegmentIndexLocked(victimDir, newActive, remainingFiles)
                    }
                }
            }
            idx = runEnd
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun pruneOldSegmentsLocked(accountDir: File, activeSegment: File): Boolean {
        val files = orderedLogFiles(accountDir)
        if (files.size <= 1) return false
        var totalBytes = files.sumOf { it.length().coerceAtLeast(0L) }
        var remaining = files.size
        var prunedAny = false
        val maxBytes = effectiveMaxLogBytes.get()
        for (file in files) {
            if (remaining <= 1 || totalBytes <= maxBytes) break
            if (file == activeSegment) continue
            val len = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                val _ = sealedSummaries.remove(file.path)
                val _ = activeSummaries.remove(file.path)
                totalBytes -= len
                remaining--
                prunedAny = true
            }
        }
        if (prunedAny) {
            updateAccountStateLocked(
                accountDir = accountDir,
                totalBytes = totalBytes.coerceAtLeast(0L),
                activeSegmentName = activeSegment.name,
                segmentCount = remaining,
                activeAccount = activeSegments.containsKey(accountDir.path),
            )
        }
        return prunedAny
    }

    private data class SegmentSummary(
        val fileSizeBytes: Long,
        val lastModifiedMs: Long,
        val recordCount: Int,
        val channelCounts: Map<String, Int>,
        val channelLabels: Map<String, String>,
    )

    private class MutableSegmentSummary {
        var fileSizeBytes: Long = 0L
        var lastModifiedMs: Long = 0L
        var recordCount: Int = 0
        val channelCounts = HashMap<String, Int>()
        val channelLabels = LinkedHashMap<String, String>()

        fun record(record: ChatLogRecord, newSizeBytes: Long, newLastModifiedMs: Long) {
            recordCount++
            val key = record.channelKey
            if (key.isNotBlank()) {
                channelCounts[key] = (channelCounts[key] ?: 0) + 1
                if (key !in channelLabels) {
                    channelLabels[key] = record.channelLabel.ifBlank { key }
                }
            }
            fileSizeBytes = newSizeBytes
            lastModifiedMs = newLastModifiedMs
        }

        fun toImmutable(fileSizeBytes: Long, lastModifiedMs: Long): SegmentSummary = SegmentSummary(
            fileSizeBytes = fileSizeBytes,
            lastModifiedMs = lastModifiedMs,
            recordCount = recordCount,
            channelCounts = HashMap(channelCounts),
            channelLabels = LinkedHashMap(channelLabels),
        )
    }

    private data class SegmentSnapshot(
        val file: File,
        val length: Long,
        val lastModifiedMs: Long,
        val isActive: Boolean,
        val cachedSummary: SegmentSummary?,
    )

    private fun indexFile(accountDir: File): File = File(accountDir, SEGMENT_INDEX_FILENAME)

    private fun evictCachesForPrefixLocked(prefixPath: String) {
        val childPrefix = "$prefixPath${File.separator}"
        val _ = activeSegments.keys.removeAll { it == prefixPath || it.startsWith(childPrefix) }
        val _ = activeSummaries.keys.removeAll { it == prefixPath || it.startsWith(childPrefix) }
        val _ = loadedIndexDirs.removeAll { it == prefixPath || it.startsWith(childPrefix) }
        for (key in sealedSummaries.keys) {
            if (key == prefixPath || key.startsWith(childPrefix)) {
                val _ = sealedSummaries.remove(key)
            }
        }
    }

    private fun ensureSegmentIndexLoadedLocked(accountDir: File) {
        if (!loadedIndexDirs.add(accountDir.path)) return
        val idxFile = indexFile(accountDir)
        if (!idxFile.isFile) return
        val _ = runCatching {
            idxFile.bufferedReader(Charsets.UTF_8).useLines { seq ->
                for (line in seq) {
                    val parsed = decodeSegmentIndexLine(line) ?: continue
                    val targetFile = File(accountDir, parsed.first)
                    sealedSummaries[targetFile.path] = parsed.second
                }
            }
        }
    }

    private fun appendSegmentIndexEntryLocked(
        accountDir: File,
        fileName: String,
        summary: SegmentSummary,
    ) {
        val idxFile = indexFile(accountDir)
        val lineBytes = "${encodeSegmentIndexLine(fileName, summary)}\n".toByteArray(Charsets.UTF_8)
        val _ = runCatching {
            FileOutputStream(idxFile, true).use { out ->
                out.write(lineBytes)
            }
        }
    }

    private fun rewriteSegmentIndexLocked(
        accountDir: File,
        activeSegment: File?,
        files: List<File> = orderedLogFiles(accountDir),
    ) {
        val idxFile = indexFile(accountDir)
        val entries = ArrayList<Pair<String, SegmentSummary>>()
        for (file in files) {
            if (file == activeSegment) continue
            val summary = sealedSummaries[file.path] ?: continue
            if (summary.fileSizeBytes == file.length() && summary.lastModifiedMs == file.lastModified()) {
                entries.add(file.name to summary)
            }
        }
        if (entries.isEmpty()) {
            if (idxFile.exists()) {
                val _ = idxFile.delete()
            }
            return
        }
        val _ = runCatching {
            val tmpFile = File(accountDir, "$SEGMENT_INDEX_FILENAME.tmp")
            BufferedWriter(OutputStreamWriter(FileOutputStream(tmpFile, false), Charsets.UTF_8)).use { writer ->
                for ((name, summary) in entries) {
                    writer.write(encodeSegmentIndexLine(name, summary))
                    writer.newLine()
                }
            }
            if (!tmpFile.renameTo(idxFile)) {
                val _ = tmpFile.copyTo(idxFile, overwrite = true)
                val _ = tmpFile.delete()
            }
        }
    }

    private fun persistSealedSummaries(
        accountDir: File,
        entries: List<Pair<File, SegmentSummary>>,
    ) {
        storeLock.readLock().withLock {
            lockForAccount(accountDir.path).withLock {
                if (!accountDir.isDirectory) return
                val active = activeSegments[accountDir.path]
                for ((file, summary) in entries) {
                    if (file == active || !file.isFile) continue
                    if (file.length() == summary.fileSizeBytes && file.lastModified() == summary.lastModifiedMs) {
                        appendSegmentIndexEntryLocked(accountDir, file.name, summary)
                    }
                }
            }
        }
    }

    private fun snapshotAccountFiles(
        accountKey: String,
        legacyAccountKey: String?,
    ): List<SegmentSnapshot> {
        migrateLegacyIfNeeded(accountKey, legacyAccountKey)
        val accountDir = dirForAccount(accountKey)
        return storeLock.readLock().withLock {
            lockForAccount(accountDir.path).withLock {
                val files = orderedLogFiles(accountDir)
                if (files.isEmpty()) return emptyList()
                ensureSegmentIndexLoadedLocked(accountDir)
                val trackedActive = activeSegments[accountDir.path]
                val activeFile = trackedActive?.takeIf { it.isFile && it.parentFile == accountDir } ?: files.last()
                files.map { file ->
                    val len = file.length().coerceAtLeast(0L)
                    val mtime = file.lastModified()
                    val isActive = file == activeFile
                    val summary =
                        if (isActive) {
                            activeSummaries[file.path]
                                ?.takeIf { it.fileSizeBytes == len && it.lastModifiedMs == mtime }
                                ?.toImmutable(len, mtime)
                        } else {
                            sealedSummaries[file.path]
                                ?.takeIf { it.fileSizeBytes == len && it.lastModifiedMs == mtime }
                        }
                    SegmentSnapshot(
                        file = file,
                        length = len,
                        lastModifiedMs = mtime,
                        isActive = isActive,
                        cachedSummary = summary,
                    )
                }
            }
        }
    }

    private inline fun readSnapshotLines(
        snapshot: SegmentSnapshot,
        onLine: (String) -> Unit,
    ): Boolean {
        if (snapshot.length <= 0L) return true
        val _ = diskSegmentReadCount.incrementAndGet()
        return runCatching {
            BufferedReader(
                InputStreamReader(
                    BufferedInputStream(BoundedInputStream(FileInputStream(snapshot.file), snapshot.length)),
                    Charsets.UTF_8,
                ),
            ).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    onLine(line)
                }
            }
        }.isSuccess
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val byteRead = delegate.read()
            if (byteRead != -1) {
                remaining--
            }
            return byteRead
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val count = delegate.read(b, off, toRead)
            if (count > 0) {
                remaining -= count.toLong()
            }
            return count
        }

        override fun close() {
            delegate.close()
        }
    }

    private class ExportBodySpool(
        private val memoryLimitBytes: Int,
    ) : Closeable {
        private var memBuffer: ByteArrayOutputStream? = ByteArrayOutputStream(minOf(memoryLimitBytes, 4096))
        private var spillFile: File? = null
        private var spillOut: OutputStream? = null

        fun writeLine(lineBytes: ByteArray, lineSepBytes: ByteArray) {
            val mem = memBuffer
            if (mem != null) {
                if (mem.size() + lineBytes.size + lineSepBytes.size <= memoryLimitBytes) {
                    mem.write(lineBytes)
                    mem.write(lineSepBytes)
                    return
                }
                val tmp = Files.createTempFile("linkpoint_chat_export_", ".tmp").toFile()
                val fileOut = FileOutputStream(tmp).buffered()
                mem.writeTo(fileOut)
                memBuffer = null
                spillFile = tmp
                spillOut = fileOut
            }
            val out = spillOut ?: return
            out.write(lineBytes)
            out.write(lineSepBytes)
        }

        fun copyTo(target: OutputStream) {
            val mem = memBuffer
            if (mem != null) {
                mem.writeTo(target)
                return
            }
            spillOut?.flush()
            spillOut?.close()
            spillOut = null
            val tmp = spillFile ?: return
            FileInputStream(tmp).use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    target.write(buf, 0, n)
                }
            }
        }

        override fun close() {
            val _ = runCatching { spillOut?.close() }
            spillOut = null
            memBuffer = null
            val tmp = spillFile
            spillFile = null
            if (tmp != null && tmp.exists()) {
                val _ = tmp.delete()
            }
        }
    }

    private fun hasFullHydrationWindow(
        accumulated: Map<String, ArrayDeque<ChatLogRecord>>,
        lastTimestamp: Map<String, Long>,
        maxPerChannel: Int,
        maxThreads: Int,
    ): Boolean {
        if ((accumulated[CHANNEL_LOCAL]?.size ?: 0) < maxPerChannel) return false
        val topThreads = accumulated.keys
            .asSequence()
            .filter { it != CHANNEL_LOCAL }
            .sortedByDescending { lastTimestamp[it] ?: Long.MIN_VALUE }
            .take(maxThreads)
            .toList()
        if (topThreads.size < maxThreads) return false
        return topThreads.all { (accumulated[it]?.size ?: 0) >= maxPerChannel }
    }

    companion object {
        const val CHANNEL_ALL = "all"
        const val CHANNEL_LOCAL = "local"
        const val DEFAULT_HYDRATION_MAX_PER_CHANNEL = 50
        const val DEFAULT_HYDRATION_MAX_THREADS = 20
        const val DEFAULT_DISPLAY_WINDOW = 500
        const val CONSTRAINED_DISPLAY_WINDOW = 200
        const val DEFAULT_MAX_LOG_BYTES = DeviceTierDefaults.DEFAULT_CHAT_LOG_MAX_BYTES
        const val DEFAULT_GLOBAL_MAX_LOG_BYTES = DeviceTierDefaults.DEFAULT_CHAT_LOG_GLOBAL_MAX_BYTES
        const val DEFAULT_SEGMENT_BYTES = 256L * 1024L
        const val LEGACY_FILENAME = "transcript.log"
        private const val SEGMENT_INDEX_FILENAME = "segments.idx"
        private const val EXPORT_SPOOL_MEMORY_LIMIT_BYTES = 64 * 1024
        private val SEGMENT_FILE_REGEX = Regex("^segment-(\\d+)\\.log$")
        private val exportTimeFmt: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

        private fun parseSegmentId(name: String): Long? = SEGMENT_FILE_REGEX.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()

        private fun encodeSegmentIndexLine(fileName: String, summary: SegmentSummary): String = buildString {
            append(esc(fileName))
            append('\t')
            append(summary.fileSizeBytes)
            append('\t')
            append(summary.lastModifiedMs)
            append('\t')
            append(summary.recordCount)
            for ((key, label) in summary.channelLabels) {
                val count = summary.channelCounts[key] ?: 0
                append('\t')
                append(esc(key))
                append('\t')
                append(count)
                append('\t')
                append(esc(label))
            }
        }

        private fun decodeSegmentIndexLine(line: String): Pair<String, SegmentSummary>? {
            if (line.isBlank()) return null
            val parts = line.split('\t')
            if (parts.size < 4 || (parts.size - 4) % 3 != 0) return null
            val fileName = unesc(parts[0])
            if (fileName.isBlank()) return null
            val sizeBytes = parts[1].toLongOrNull() ?: return null
            val lastModMs = parts[2].toLongOrNull() ?: return null
            val recordCount = parts[3].toIntOrNull() ?: return null
            val channelCounts = HashMap<String, Int>()
            val channelLabels = LinkedHashMap<String, String>()
            var idx = 4
            while (idx + 2 < parts.size) {
                val key = unesc(parts[idx])
                val count = parts[idx + 1].toIntOrNull() ?: return null
                val label = unesc(parts[idx + 2])
                if (key.isNotBlank()) {
                    channelCounts[key] = count
                    channelLabels[key] = label.ifBlank { key }
                }
                idx += 3
            }
            return fileName to SegmentSummary(
                fileSizeBytes = sizeBytes,
                lastModifiedMs = lastModMs,
                recordCount = recordCount,
                channelCounts = channelCounts,
                channelLabels = channelLabels,
            )
        }

        fun sanitizeKey(raw: String): String = raw.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }

        /**
         * Splits a canonical `<gridCacheKey>_<64-hex-sha256>` account scope into
         * `(gridCacheKey, accountHash)`, or returns `null` if [accountKey] is not in canonical form.
         */
        fun parseCanonicalAccountScope(accountKey: String): Pair<String, String>? = GridCacheKey.parseCanonicalAccountScope(accountKey)

        private fun esc(s: String): String = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

        private fun unesc(s: String): String {
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        '\\' -> sb.append('\\')
                        't' -> sb.append('\t')
                        'n' -> sb.append('\n')
                        else -> sb.append(s[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(ch)
                    i++
                }
            }
            return sb.toString()
        }

        fun encodeRecord(r: ChatLogRecord): String = "${r.timestampMs}\t${esc(r.channelKey)}\t${esc(r.channelLabel)}\t${esc(r.senderName)}\t${if (r.outgoing) "1" else "0"}\t${esc(r.message)}"

        fun decodeRecord(line: String): ChatLogRecord? {
            if (line.isBlank()) return null
            val parts = line.split('\t')
            if (parts.size < 6) return null
            val ts = parts[0].toLongOrNull() ?: return null
            return ChatLogRecord(
                timestampMs = ts,
                channelKey = unesc(parts[1]),
                channelLabel = unesc(parts[2]),
                senderName = unesc(parts[3]),
                outgoing = parts[4] == "1",
                message = unesc(parts[5]),
            )
        }

        /**
         * Returns `true` when [message] is an out-of-character line wrapped in `(( ... ))` or
         * `[[ ... ]]` delimiters, used to exclude OOC lines when IC-only filtering is active.
         */
        fun isOocMessage(message: String): Boolean {
            val trimmed = message.trim()
            if (trimmed.length < 4) return false
            return (trimmed.startsWith("((") && trimmed.endsWith("))")) ||
                (trimmed.startsWith("[[") && trimmed.endsWith("]]"))
        }

        private fun matchesRecord(
            rec: ChatLogRecord,
            normalizedQuery: String,
            channelKey: String,
            icOnly: Boolean = false,
            startTimestampMs: Long? = null,
            endTimestampMs: Long? = null,
        ): Boolean {
            val channelOk = channelKey == CHANNEL_ALL || rec.channelKey == channelKey
            if (!channelOk) return false
            if (startTimestampMs != null && rec.timestampMs < startTimestampMs) return false
            if (endTimestampMs != null && rec.timestampMs > endTimestampMs) return false
            if (icOnly && isOocMessage(rec.message)) return false
            if (normalizedQuery.isEmpty()) return true
            return rec.message.lowercase(Locale.US).contains(normalizedQuery) ||
                rec.senderName.lowercase(Locale.US).contains(normalizedQuery) ||
                rec.channelLabel.lowercase(Locale.US).contains(normalizedQuery)
        }

        /** Ordered list of distinct channels (`channelKey to displayLabel`) present in [records]. */
        fun channels(records: List<ChatLogRecord>): List<Pair<String, String>> {
            val map = LinkedHashMap<String, String>()
            map[CHANNEL_ALL] = "All"
            for (r in records) {
                if (r.channelKey.isNotBlank()) {
                    map[r.channelKey] = r.channelLabel.ifBlank { r.channelKey }
                }
            }
            return map.entries.map { it.key to it.value }
        }

        /** Pure case-insensitive search, channel, IC-only, and timestamp filter over loaded [records]. */
        fun filter(
            records: List<ChatLogRecord>,
            query: String,
            channelKey: String = CHANNEL_ALL,
            icOnly: Boolean = false,
            startTimestampMs: Long? = null,
            endTimestampMs: Long? = null,
        ): List<ChatLogRecord> {
            val q = query.trim().lowercase(Locale.US)
            return records.filter { rec ->
                matchesRecord(rec, q, channelKey, icOnly, startTimestampMs, endTimestampMs)
            }
        }

        private fun formatRecordLine(r: ChatLogRecord): String {
            val ts =
                Instant.ofEpochMilli(r.timestampMs)
                    .atZone(ZoneId.systemDefault())
                    .format(exportTimeFmt)
            val dir = if (r.outgoing) "You" else r.senderName.ifBlank { "Unknown" }
            return "[$ts] [${r.channelLabel}] $dir: ${r.message}"
        }

        /** Format filtered chat log records as a clean UTF-8 plain-text transcript for export/sharing. */
        fun formatPlainTextExport(
            records: List<ChatLogRecord>,
            accountLabel: String,
            channelLabel: String = "All Channels",
        ): String = buildString {
            appendLine("# Linkpoint Chat Log — $accountLabel ($channelLabel)")
            appendLine("# Entries: ${records.size}")
            appendLine()
            for (r in records) {
                appendLine(formatRecordLine(r))
            }
        }
    }
}
