package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Single persisted L$ ledger record with a stable [recordKey] so `SENT` -> `CONFIRMED` / `FAILED`
 * updates reconcile in place without creating duplicate rows across sessions.
 */
data class LindenLedgerRecord(
    val recordKey: String,
    val direction: PaymentDirection,
    val status: PaymentStatus,
    val targetId: UUID?,
    val targetName: String,
    val isResident: Boolean,
    val ownerName: String? = null,
    val amount: Int,
    val description: String = "",
    val simulatorMessage: String = "",
    val balanceAfter: Int? = null,
    val timestampMs: Long,
) {
    fun toPaymentNotice(displayId: Long): PaymentNotice = PaymentNotice(
        id = displayId,
        direction = direction,
        status = status,
        targetId = targetId,
        targetName = targetName,
        isResident = isResident,
        ownerName = ownerName,
        amount = amount,
        description = description,
        simulatorMessage = simulatorMessage,
        balanceAfter = balanceAfter,
        timestampMs = timestampMs,
    )

    companion object {
        fun fromPaymentNotice(
            recordKey: String,
            notice: PaymentNotice,
        ): LindenLedgerRecord = LindenLedgerRecord(
            recordKey = recordKey,
            direction = notice.direction,
            status = notice.status,
            targetId = notice.targetId,
            targetName = notice.targetName,
            isResident = notice.isResident,
            ownerName = notice.ownerName,
            amount = notice.amount,
            description = notice.description,
            simulatorMessage = notice.simulatorMessage,
            balanceAfter = notice.balanceAfter,
            timestampMs = notice.timestampMs,
        )
    }
}

/**
 * Zero-permission, app-private per-account L$ transaction ledger store (`filesDir/linden_ledger/`).
 *
 * Isolates financial history strictly under `linden_ledger/<gridCacheKey>/<accountHash>/ledger.tsv`
 * following the canonical scoping pattern of [ChatLogStore]. Reconciles `SENT` -> `CONFIRMED` /
 * `FAILED` transitions in place by [LindenLedgerRecord.recordKey], writes atomically via temp file
 * rename, bounds retained record count to keep startup fast, and exports UTF-8 RFC-4180 CSV.
 */
class LindenLedgerStore(
    private val rootDir: File,
    maxRecords: Int = DEFAULT_MAX_RECORDS,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    @Volatile
    private var effectiveMaxRecords: Int = maxRecords.coerceAtLeast(1)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    internal val maxRecords: Int get() = effectiveMaxRecords
    internal val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    /**
     * Updates the per-account record limit and global byte cap in place and immediately trims
     * excess oldest records across all stored accounts.
     */
    fun updateLimits(
        maxRecords: Int,
        maxTotalBytes: Long,
    ) {
        val clampedRecords = maxRecords.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(0L)
        synchronized(lock) {
            effectiveMaxRecords = clampedRecords
            effectiveMaxTotalBytes = clampedBytes
            for (accountDir in collectAllAccountDirsLocked()) {
                val existing = loadAllLocked(accountDir)
                if (existing.size > clampedRecords) {
                    writeAllLocked(accountDir, existing.take(clampedRecords))
                }
            }
            enforceGlobalByteCapLocked()
        }
    }

    /** Total bytes currently occupied by all `ledger.tsv` files across canonical and legacy accounts. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid ledger bytes across canonical `<rootDir>/<gridCacheKey>/<accountHash>/ledger.tsv` dirs. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized emptyMap()
        val children = rootDir.listFiles() ?: return@synchronized emptyMap()
        val byGrid = LinkedHashMap<String, Long>()
        for (child in children) {
            if (!child.isDirectory) continue
            val grandChildren = child.listFiles() ?: continue
            val gridKey = GridCacheKey.sanitize(child.name)
            var gridBytes = 0L
            for (grandChild in grandChildren) {
                if (!grandChild.isDirectory) continue
                val file = ledgerFile(grandChild)
                if (file.isFile) {
                    gridBytes += file.length().coerceAtLeast(0L)
                }
            }
            if (gridBytes > 0L) {
                byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + gridBytes
            }
        }
        byGrid
    }

    /** Total bytes stored under non-canonical flat `<rootDir>/<accountDir>/ledger.tsv` directories. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0L
        val children = rootDir.listFiles() ?: return@synchronized 0L
        var total = 0L
        for (child in children) {
            if (!child.isDirectory) continue
            val file = ledgerFile(child)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /** Reclaims up to [bytesToFree] bytes by dropping oldest ledger rows across all accounts. */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            reclaimOldestRecordsLocked(bytesToFree)
        }
    }

    fun loadAll(accountKey: String): List<LindenLedgerRecord> = synchronized(lock) {
        loadAllLocked(dirForAccount(accountKey))
    }

    fun upsert(
        accountKey: String,
        record: LindenLedgerRecord,
    ): List<LindenLedgerRecord> = upsertAll(accountKey, listOf(record))

    fun upsertAll(
        accountKey: String,
        records: List<LindenLedgerRecord>,
    ): List<LindenLedgerRecord> {
        if (records.isEmpty()) return loadAll(accountKey)
        return synchronized(lock) {
            val accountDir = dirForAccount(accountKey)
            val existing = loadAllLocked(accountDir)
            val merged = LinkedHashMap<String, LindenLedgerRecord>(existing.size + records.size)
            for (item in existing) {
                merged[item.recordKey] = item
            }
            for (item in records) {
                merged[item.recordKey] = item
            }
            val ordered = merged.values
                .sortedWith(compareByDescending<LindenLedgerRecord> { it.timestampMs }.thenByDescending { it.recordKey })
                .take(effectiveMaxRecords)
            writeAllLocked(accountDir, ordered)
            enforceGlobalByteCapLocked()
            loadAllLocked(accountDir)
        }
    }

    fun clear(accountKey: String) {
        synchronized(lock) {
            val accountDir = dirForAccount(accountKey)
            if (accountDir.exists()) {
                val _ = accountDir.deleteRecursively()
                pruneEmptyParents(accountDir.parentFile)
            }
        }
    }

    fun clearGrid(gridCacheKey: String) {
        // Blank is "no grid named", not the default grid: sanitize("")
        // resolves to DEFAULT, whose directory holds real accounts'
        // history. Mirrors ChatLogStore.clearGrid's blank guard.
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            val gridDir = File(rootDir, safeGrid)
            if (gridDir.exists()) {
                val _ = gridDir.deleteRecursively()
            }
        }
    }

    internal fun dirForAccount(accountKey: String): File {
        val canonical = ChatLogStore.parseCanonicalAccountScope(accountKey)
        return if (canonical != null) {
            File(File(rootDir, canonical.first), canonical.second)
        } else {
            File(rootDir, sanitizeKey(accountKey))
        }
    }

    private fun ledgerFile(accountDir: File): File = File(accountDir, LEDGER_FILENAME)

    private fun loadAllLocked(accountDir: File): List<LindenLedgerRecord> {
        val file = ledgerFile(accountDir)
        if (!file.isFile) return emptyList()
        val records = ArrayList<LindenLedgerRecord>()
        val _ = runCatching {
            file.bufferedReader(Charsets.UTF_8).useLines { seq ->
                for (line in seq) {
                    decodeRecord(line)?.let { records.add(it) }
                }
            }
        }
        return records.sortedWith(
            compareByDescending<LindenLedgerRecord> { it.timestampMs }.thenByDescending { it.recordKey },
        )
    }

    private fun writeAllLocked(
        accountDir: File,
        records: List<LindenLedgerRecord>,
    ) {
        val _ = accountDir.mkdirs()
        val target = ledgerFile(accountDir)
        val tmp = File(accountDir, "$LEDGER_FILENAME.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
            for (record in records) {
                writer.write(encodeRecord(record))
                writer.newLine()
            }
        }
        if (!tmp.renameTo(target)) {
            val _ = tmp.copyTo(target, overwrite = true)
            val _ = tmp.delete()
        }
    }

    private fun collectAllAccountDirsLocked(): List<File> {
        if (!rootDir.isDirectory) return emptyList()
        val children = rootDir.listFiles() ?: return emptyList()
        val out = ArrayList<File>()
        for (child in children) {
            if (!child.isDirectory) continue
            if (ledgerFile(child).isFile) {
                val _ = out.add(child)
            }
            val grandChildren = child.listFiles() ?: continue
            for (grandChild in grandChildren) {
                if (grandChild.isDirectory && ledgerFile(grandChild).isFile) {
                    val _ = out.add(grandChild)
                }
            }
        }
        return out
    }

    private fun totalBytesOnDiskLocked(): Long = collectAllAccountDirsLocked().sumOf { dir ->
        val file = ledgerFile(dir)
        if (file.isFile) file.length().coerceAtLeast(0L) else 0L
    }

    private fun enforceGlobalByteCapLocked() {
        val budget = effectiveMaxTotalBytes
        if (budget <= 0L) return
        while (true) {
            val overflow = totalBytesOnDiskLocked() - budget
            if (overflow <= 0L) break
            val res = reclaimOldestRecordsLocked(overflow)
            if (res.bytesFreed <= 0L) break
        }
    }

    private fun reclaimOldestRecordsLocked(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val accountDirs = collectAllAccountDirsLocked()
        if (accountDirs.isEmpty()) return PurgeResult()

        val beforeSizes = HashMap<File, Long>(accountDirs.size)
        val remainingByDir = LinkedHashMap<File, MutableList<LindenLedgerRecord>>(accountDirs.size)
        val allRows = ArrayList<Pair<File, LindenLedgerRecord>>()
        for (dir in accountDirs) {
            val file = ledgerFile(dir)
            beforeSizes[dir] = file.length().coerceAtLeast(0L)
            val rows = loadAllLocked(dir).toMutableList()
            remainingByDir[dir] = rows
            for (row in rows) {
                val _ = allRows.add(dir to row)
            }
        }
        if (allRows.isEmpty()) return PurgeResult()

        allRows.sortWith(
            compareBy<Pair<File, LindenLedgerRecord>> { it.second.timestampMs }
                .thenBy { it.second.recordKey }
                .thenBy { it.first.absolutePath },
        )

        val touchedDirs = LinkedHashSet<File>()
        var estimatedFreed = 0L
        for ((dir, record) in allRows) {
            if (estimatedFreed >= bytesToFree) break
            val list = remainingByDir[dir] ?: continue
            val idx = list.indexOfFirst { it.recordKey == record.recordKey }
            if (idx >= 0) {
                val _ = list.removeAt(idx)
                val _ = touchedDirs.add(dir)
                estimatedFreed += encodeRecord(record).toByteArray(Charsets.UTF_8).size.toLong() + 1L
            }
        }

        var filesRemoved = 0
        var actualBytesFreed = 0L
        for (dir in touchedDirs) {
            val before = beforeSizes[dir] ?: 0L
            val remaining = remainingByDir[dir].orEmpty()
            val target = ledgerFile(dir)
            if (remaining.isEmpty()) {
                val _ = runCatching { target.delete() }
                pruneEmptyParents(dir)
            } else {
                writeAllLocked(dir, remaining)
            }
            val after = if (target.isFile) target.length().coerceAtLeast(0L) else 0L
            val freed = (before - after).coerceAtLeast(0L)
            if (freed > 0L) {
                actualBytesFreed += freed
                filesRemoved++
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = actualBytesFreed)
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

    companion object {
        const val DEFAULT_MAX_RECORDS = 5_000
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 8L * 1024L * 1024L
        internal const val LEDGER_FILENAME = "ledger.tsv"
        const val CSV_HEADER = "timestamp,direction,status,counterparty,owner,amount,balance_after,description"

        private val csvTimeFmt: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

        fun sanitizeKey(raw: String): String = raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }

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

        fun encodeRecord(r: LindenLedgerRecord): String = listOf(
            esc(r.recordKey),
            r.timestampMs.toString(),
            r.direction.name,
            r.status.name,
            r.targetId?.toString().orEmpty(),
            esc(r.targetName),
            if (r.isResident) "1" else "0",
            esc(r.ownerName.orEmpty()),
            r.amount.toString(),
            r.balanceAfter?.toString().orEmpty(),
            esc(r.description),
            esc(r.simulatorMessage),
        ).joinToString("\t")

        fun decodeRecord(line: String): LindenLedgerRecord? {
            if (line.isBlank()) return null
            val parts = line.split('\t')
            if (parts.size < 12) return null
            val key = unesc(parts[0])
            if (key.isBlank()) return null
            val timestampMs = parts[1].toLongOrNull() ?: return null
            val direction = runCatching { PaymentDirection.valueOf(parts[2]) }.getOrNull() ?: return null
            val status = runCatching { PaymentStatus.valueOf(parts[3]) }.getOrNull() ?: return null
            val targetId = parts[4].takeIf { it.isNotBlank() }?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            val targetName = unesc(parts[5])
            val isResident = parts[6] == "1"
            val ownerName = unesc(parts[7]).takeIf { it.isNotBlank() }
            val amount = parts[8].toIntOrNull() ?: return null
            val balanceAfter = parts[9].takeIf { it.isNotBlank() }?.toIntOrNull()
            val description = unesc(parts[10])
            val simulatorMessage = unesc(parts[11])
            return LindenLedgerRecord(
                recordKey = key,
                direction = direction,
                status = status,
                targetId = targetId,
                targetName = targetName,
                isResident = isResident,
                ownerName = ownerName,
                amount = amount,
                description = description,
                simulatorMessage = simulatorMessage,
                balanceAfter = balanceAfter,
                timestampMs = timestampMs,
            )
        }

        private fun isFormulaPrefix(value: String): Boolean {
            if (value.startsWith('\t')) return true
            val firstNonWhitespace = value.firstOrNull { !it.isWhitespace() } ?: return false
            return firstNonWhitespace == '=' ||
                firstNonWhitespace == '+' ||
                firstNonWhitespace == '-' ||
                firstNonWhitespace == '@'
        }

        private fun csvCell(raw: String): String {
            val cleaned = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
            val safe = if (isFormulaPrefix(cleaned)) "'$cleaned" else cleaned
            val needsQuote = safe.contains(',') || safe.contains('"') || safe.contains('\n')
            return if (needsQuote) {
                "\"${safe.replace("\"", "\"\"")}\""
            } else {
                safe
            }
        }

        /** Formats [notices] as a valid UTF-8 RFC-4180 CSV document. */
        fun formatCsv(
            notices: List<PaymentNotice>,
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): String = buildString {
            appendLine(CSV_HEADER)
            for (notice in notices) {
                val ts = Instant.ofEpochMilli(notice.timestampMs)
                    .atZone(zoneId)
                    .format(csvTimeFmt)
                val detail = notice.description.ifBlank { notice.simulatorMessage }
                val row = listOf(
                    csvCell(ts),
                    csvCell(notice.direction.name),
                    csvCell(notice.status.name),
                    csvCell(notice.targetName.ifBlank { "—" }),
                    csvCell(notice.ownerName.orEmpty()),
                    notice.amount.toString(),
                    notice.balanceAfter?.toString().orEmpty(),
                    csvCell(detail),
                ).joinToString(",")
                appendLine(row)
            }
        }

        /** Streams UTF-8 CSV rows directly to [output] and returns the number of exported records. */
        fun exportCsv(
            notices: List<PaymentNotice>,
            output: OutputStream,
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): Int {
            val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
            writer.write(formatCsv(notices, zoneId))
            writer.flush()
            return notices.size
        }
    }
}
