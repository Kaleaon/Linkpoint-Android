package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.tools.SlurlParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Persisted Second Life rental lease record scoped per grid and per account.
 *
 * Stores rent box identity, parcel SLURL, billing cycle duration, expiry UTC timestamp,
 * and multi-stage reminder lead-time preferences (defaulting to 48h, 24h, and 2h before expiry).
 */
data class RentLeaseRecord(
    val id: String,
    val rentBoxId: UUID? = null,
    val rentBoxName: String,
    val ownerName: String? = null,
    val parcelName: String = "",
    val regionName: String = "",
    val localX: Int = SlurlParser.DEFAULT_X,
    val localY: Int = SlurlParser.DEFAULT_Y,
    val localZ: Int = SlurlParser.DEFAULT_Z,
    val slurl: String = "",
    val cycleDurationDays: Int = DEFAULT_CYCLE_DAYS,
    val expiryTimeUtcMs: Long,
    val amountLinden: Int? = null,
    val leadTimesMinutes: List<Int> = DEFAULT_LEAD_TIMES_MINUTES,
    val autoRenewRollover: Boolean = true,
    val gridScope: String = "",
    val notes: String = "",
    val createdAtUtcMs: Long = 0L,
    val updatedAtUtcMs: Long = 0L,
) {
    /** Billing cycle length in milliseconds, clamped to at least 1 day. */
    val cycleDurationMs: Long
        get() = cycleDurationDays.coerceAtLeast(1) * MS_PER_DAY

    /** Normalized lead times in descending order (e.g., 2880, 1440, 120). */
    fun normalizedLeadTimesMinutes(): List<Int> = leadTimesMinutes
        .map { it.coerceAtLeast(1) }
        .distinct()
        .sortedDescending()
        .ifEmpty { DEFAULT_LEAD_TIMES_MINUTES }

    /** Human-readable display title preferring rent box name, then parcel name, then region. */
    fun displayTitle(): String = rentBoxName.trim()
        .ifBlank { parcelName.trim() }
        .ifBlank { regionName.trim() }
        .ifBlank { "Rent Lease" }

    companion object {
        const val DEFAULT_CYCLE_DAYS = 7
        const val MS_PER_DAY = 24L * 60L * 60_000L
        val DEFAULT_LEAD_TIMES_MINUTES: List<Int> = listOf(48 * 60, 24 * 60, 2 * 60)
    }
}

/**
 * Zero-permission, app-private per-account rent lease store (`filesDir/rent_leases/`).
 *
 * Isolates lease records strictly under `rent_leases/<gridCacheKey>/<accountHash>/leases.json`
 * matching the canonical scoping and atomic temp-file rename pattern of [LindenLedgerStore]
 * and [ChatLogStore] so accounts never leak lease data across profiles or grids.
 */
class RentLeaseStore(
    private val rootDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    @Serializable
    private data class RentLeaseDto(
        val id: String = "",
        val rentBoxId: String? = null,
        val rentBoxName: String = "",
        val ownerName: String? = null,
        val parcelName: String = "",
        val regionName: String = "",
        val localX: Int = SlurlParser.DEFAULT_X,
        val localY: Int = SlurlParser.DEFAULT_Y,
        val localZ: Int = SlurlParser.DEFAULT_Z,
        val slurl: String = "",
        val cycleDurationDays: Int = RentLeaseRecord.DEFAULT_CYCLE_DAYS,
        val expiryTimeUtcMs: Long = 0L,
        val amountLinden: Int? = null,
        val leadTimesMinutes: List<Int> = RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES,
        val autoRenewRollover: Boolean = true,
        val gridScope: String = "",
        val notes: String = "",
        val createdAtUtcMs: Long = 0L,
        val updatedAtUtcMs: Long = 0L,
    )

    @Serializable
    private data class LeaseFilePayload(
        val version: Int = 1,
        val leases: List<RentLeaseDto> = emptyList(),
    )

    /** Total bytes currently occupied by all `leases.json` files across canonical and legacy accounts. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid lease bytes across canonical `<rootDir>/<gridCacheKey>/<accountHash>/leases.json` dirs. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(rootDir, targetFileName = LEASES_FILENAME)
    }

    /** Total bytes stored under non-canonical flat `<rootDir>/<accountDir>/leases.json` directories. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0L
        val children = rootDir.listFiles() ?: return@synchronized 0L
        var total = 0L
        for (child in children) {
            if (!child.isDirectory) continue
            val file = leaseFile(child)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    fun loadAll(accountKey: String): List<RentLeaseRecord> = synchronized(lock) {
        loadAllLocked(dirForAccount(accountKey))
    }

    /** Loads all persisted rent leases across canonical grid folders and legacy flat folders. */
    fun loadAllPersisted(): List<RentLeaseRecord> = synchronized(lock) {
        collectAllAccountDirsLocked()
            .flatMap(::loadAllLocked)
            .sortedWith(compareBy<RentLeaseRecord> { it.expiryTimeUtcMs }.thenBy { it.id })
    }

    fun upsert(
        accountKey: String,
        lease: RentLeaseRecord,
    ): List<RentLeaseRecord> = synchronized(lock) {
        val accountDir = dirForAccount(accountKey)
        val current = loadAllLocked(accountDir)
        val updated = (current.filterNot { it.id == lease.id } + lease)
            .sortedWith(compareBy<RentLeaseRecord> { it.expiryTimeUtcMs }.thenBy { it.id })
        writeAllLocked(accountDir, updated)
        val _ = AccountGridStorageHelper.enforceGlobalByteCap(
            rootDir = rootDir,
            maxTotalBytes = effectiveMaxTotalBytes,
            protectedDir = accountDir,
            allowProtectedEviction = false,
        )
        updated
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account lease files first and protecting [activeAccountScope] until inactive
     * scopes are exhausted.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = rootDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let(::dirForAccount),
                allowProtectedFallback = true,
            )
        }
    }

    fun delete(
        accountKey: String,
        leaseId: String,
    ): List<RentLeaseRecord> = synchronized(lock) {
        val accountDir = dirForAccount(accountKey)
        val current = loadAllLocked(accountDir)
        val updated = current.filterNot { it.id == leaseId }
        if (updated.size != current.size) {
            writeAllLocked(accountDir, updated)
        }
        updated
    }

    fun clear(accountKey: String) {
        synchronized(lock) {
            val accountDir = dirForAccount(accountKey)
            val _ = AccountGridStorageHelper.clearAccountDir(rootDir, accountDir, pruneEmptyParents = true)
        }
    }

    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(rootDir, gridCacheKey, rejectBlank = true)
        }
    }

    fun dirForAccount(accountKey: String): File {
        val canonical = ChatLogStore.parseCanonicalAccountScope(accountKey)
        return if (canonical != null) {
            File(File(rootDir, canonical.first), canonical.second)
        } else {
            File(rootDir, LindenLedgerStore.sanitizeKey(accountKey))
        }
    }

    private fun leaseFile(accountDir: File): File = File(accountDir, LEASES_FILENAME)

    private fun collectAllAccountDirsLocked(): List<File> {
        if (!rootDir.isDirectory) return emptyList()
        val children = rootDir.listFiles() ?: return emptyList()
        val out = ArrayList<File>()
        for (child in children) {
            if (!child.isDirectory) continue
            if (leaseFile(child).isFile) {
                val _ = out.add(child)
            }
            val grandChildren = child.listFiles() ?: continue
            for (grandChild in grandChildren) {
                if (grandChild.isDirectory && leaseFile(grandChild).isFile) {
                    val _ = out.add(grandChild)
                }
            }
        }
        return out
    }

    private fun totalBytesOnDiskLocked(): Long = collectAllAccountDirsLocked().sumOf { dir ->
        val file = leaseFile(dir)
        if (file.isFile) file.length().coerceAtLeast(0L) else 0L
    }

    private fun loadAllLocked(accountDir: File): List<RentLeaseRecord> {
        val file = leaseFile(accountDir)
        if (!file.isFile) return emptyList()
        val payload = runCatching {
            storeJson.decodeFromString(LeaseFilePayload.serializer(), file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return emptyList()
        return payload.leases.mapNotNull(::fromDto)
            .sortedWith(compareBy<RentLeaseRecord> { it.expiryTimeUtcMs }.thenBy { it.id })
    }

    private fun writeAllLocked(
        accountDir: File,
        leases: List<RentLeaseRecord>,
    ) {
        val _ = accountDir.mkdirs()
        val target = leaseFile(accountDir)
        val tmp = File(accountDir, "$LEASES_FILENAME.tmp")
        val encoded = storeJson.encodeToString(
            LeaseFilePayload.serializer(),
            LeaseFilePayload(version = 1, leases = leases.map(::toDto)),
        )
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            val _ = tmp.copyTo(target, overwrite = true)
            val _ = tmp.delete()
        }
    }

    private fun toDto(record: RentLeaseRecord): RentLeaseDto = RentLeaseDto(
        id = record.id,
        rentBoxId = record.rentBoxId
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            ?.toString(),
        rentBoxName = record.rentBoxName,
        ownerName = record.ownerName,
        parcelName = record.parcelName,
        regionName = record.regionName,
        localX = record.localX,
        localY = record.localY,
        localZ = record.localZ,
        slurl = record.slurl,
        cycleDurationDays = record.cycleDurationDays.coerceAtLeast(1),
        expiryTimeUtcMs = record.expiryTimeUtcMs,
        amountLinden = record.amountLinden,
        leadTimesMinutes = record.normalizedLeadTimesMinutes(),
        autoRenewRollover = record.autoRenewRollover,
        gridScope = record.gridScope,
        notes = record.notes,
        createdAtUtcMs = record.createdAtUtcMs,
        updatedAtUtcMs = record.updatedAtUtcMs,
    )

    private fun fromDto(dto: RentLeaseDto): RentLeaseRecord? {
        val id = dto.id.trim()
        if (id.isEmpty() || dto.expiryTimeUtcMs <= 0L) return null
        val parsedBoxId = dto.rentBoxId?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { UUID.fromString(raw) }.getOrNull()
                ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        }
        return RentLeaseRecord(
            id = id,
            rentBoxId = parsedBoxId,
            rentBoxName = dto.rentBoxName.trim(),
            ownerName = dto.ownerName?.trim()?.takeIf { it.isNotEmpty() },
            parcelName = dto.parcelName.trim(),
            regionName = dto.regionName.trim(),
            localX = dto.localX.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
            localY = dto.localY.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
            localZ = dto.localZ.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z),
            slurl = dto.slurl.trim(),
            cycleDurationDays = dto.cycleDurationDays.coerceAtLeast(1),
            expiryTimeUtcMs = dto.expiryTimeUtcMs,
            amountLinden = dto.amountLinden?.takeIf { it > 0 },
            leadTimesMinutes = dto.leadTimesMinutes
                .map { it.coerceAtLeast(1) }
                .distinct()
                .sortedDescending()
                .ifEmpty { RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES },
            autoRenewRollover = dto.autoRenewRollover,
            gridScope = dto.gridScope.trim(),
            notes = dto.notes.trim(),
            createdAtUtcMs = dto.createdAtUtcMs.coerceAtLeast(0L),
            updatedAtUtcMs = dto.updatedAtUtcMs.coerceAtLeast(0L),
        )
    }

    companion object {
        const val DIRECTORY_NAME = "rent_leases"
        internal const val LEASES_FILENAME = "leases.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 1L * 1024L * 1024L

        private val storeJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    }
}
