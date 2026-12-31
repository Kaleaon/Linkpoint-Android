package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.tools.SlurlParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Lifecycle state of a landlord's tracked tenant lease at a given timestamp. */
enum class TenantLeaseStatus {
    ACTIVE,
    EXPIRING_SOON,
    GRACE_PERIOD,
    OVERDUE,
}

/**
 * Persisted landlord-side tenant lease record scoped per grid and per account.
 *
 * Tracks the tenant resident identity, parcel metadata, rent amount, billing cycle,
 * paid-through timestamp, grace period, optional prim cap, and last reconciled payment time.
 */
data class TenantLeaseRecord(
    val id: String,
    val tenantId: UUID? = null,
    val tenantName: String,
    val parcelId: UUID? = null,
    val parcelName: String = "",
    val regionName: String = "",
    val localX: Int = SlurlParser.DEFAULT_X,
    val localY: Int = SlurlParser.DEFAULT_Y,
    val localZ: Int = SlurlParser.DEFAULT_Z,
    val slurl: String = "",
    val rentAmountLinden: Int,
    val billingCycleDays: Int = DEFAULT_CYCLE_DAYS,
    val paidThroughUtcMs: Long,
    val gracePeriodDays: Int = DEFAULT_GRACE_PERIOD_DAYS,
    val primCap: Int? = null,
    val lastPaymentUtcMs: Long? = null,
    val leadTimesMinutes: List<Int> = RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES,
    val gridScope: String = "",
    val notes: String = "",
    val createdAtUtcMs: Long = 0L,
    val updatedAtUtcMs: Long = 0L,
) {
    /** Billing cycle length in milliseconds, clamped to at least 1 day. */
    val cycleDurationMs: Long
        get() = billingCycleDays.coerceAtLeast(1) * RentLeaseRecord.MS_PER_DAY

    /** Grace period duration in milliseconds, clamped to at least 0 days. */
    val gracePeriodMs: Long
        get() = gracePeriodDays.coerceAtLeast(0) * RentLeaseRecord.MS_PER_DAY

    /** UTC timestamp at which the grace period ends after [paidThroughUtcMs]. */
    val graceExpiryUtcMs: Long
        get() = paidThroughUtcMs + gracePeriodMs

    /** Evaluates the current lease status at [nowMs]. */
    fun statusAt(nowMs: Long): TenantLeaseStatus = when {
        nowMs <= paidThroughUtcMs -> if (paidThroughUtcMs - nowMs <= EXPIRING_SOON_WINDOW_MS) {
            TenantLeaseStatus.EXPIRING_SOON
        } else {
            TenantLeaseStatus.ACTIVE
        }

        gracePeriodDays > 0 && nowMs <= graceExpiryUtcMs -> TenantLeaseStatus.GRACE_PERIOD

        else -> TenantLeaseStatus.OVERDUE
    }

    /** Normalized lead times in descending order (e.g., 2880, 1440, 120). */
    fun normalizedLeadTimesMinutes(): List<Int> = leadTimesMinutes
        .map { it.coerceAtLeast(1) }
        .distinct()
        .sortedDescending()
        .ifEmpty { RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES }

    /** Human-readable tenant display name with fallback. */
    fun displayTenantName(): String = tenantName.trim().ifBlank { "Tenant" }

    /** Human-readable parcel display title preferring parcel name, then region. */
    fun displayParcelTitle(): String = parcelName.trim()
        .ifBlank { regionName.trim() }
        .ifBlank { "Parcel" }

    companion object {
        const val DEFAULT_CYCLE_DAYS = 7
        const val DEFAULT_GRACE_PERIOD_DAYS = 3
        const val EXPIRING_SOON_WINDOW_MS = 24L * 60L * 60_000L
    }
}

/**
 * Zero-permission, app-private per-account landlord tenant lease store (`filesDir/tenant_leases/`).
 *
 * Isolates tenant lease records strictly under `tenant_leases/<gridCacheKey>/<accountHash>/tenants.json`
 * matching the canonical scoping and atomic temp-file rename pattern of [RentLeaseStore],
 * [LindenLedgerStore], and [ChatLogStore] so multi-account landlords never mix records across
 * accounts or grids.
 */
class TenantLeaseStore(
    private val rootDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    @Serializable
    private data class TenantLeaseDto(
        val id: String = "",
        val tenantId: String? = null,
        val tenantName: String = "",
        val parcelId: String? = null,
        val parcelName: String = "",
        val regionName: String = "",
        val localX: Int = SlurlParser.DEFAULT_X,
        val localY: Int = SlurlParser.DEFAULT_Y,
        val localZ: Int = SlurlParser.DEFAULT_Z,
        val slurl: String = "",
        val rentAmountLinden: Int = 0,
        val billingCycleDays: Int = TenantLeaseRecord.DEFAULT_CYCLE_DAYS,
        val paidThroughUtcMs: Long = 0L,
        val gracePeriodDays: Int = TenantLeaseRecord.DEFAULT_GRACE_PERIOD_DAYS,
        val primCap: Int? = null,
        val lastPaymentUtcMs: Long? = null,
        val leadTimesMinutes: List<Int> = RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES,
        val gridScope: String = "",
        val notes: String = "",
        val createdAtUtcMs: Long = 0L,
        val updatedAtUtcMs: Long = 0L,
    )

    @Serializable
    private data class TenantLeaseFilePayload(
        val version: Int = 1,
        val tenants: List<TenantLeaseDto> = emptyList(),
    )

    /** Total bytes currently occupied by all `tenants.json` files across canonical and legacy accounts. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid tenant lease bytes across canonical `<rootDir>/<gridCacheKey>/<accountHash>/tenants.json` dirs. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(rootDir, targetFileName = TENANTS_FILENAME)
    }

    /** Total bytes stored under non-canonical flat `<rootDir>/<accountDir>/tenants.json` directories. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0L
        val children = rootDir.listFiles() ?: return@synchronized 0L
        var total = 0L
        for (child in children) {
            if (!child.isDirectory) continue
            val file = tenantFile(child)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    fun loadAll(accountKey: String): List<TenantLeaseRecord> = synchronized(lock) {
        loadAllLocked(dirForAccount(accountKey))
    }

    /** Loads all persisted tenant leases across canonical grid folders and legacy flat folders. */
    fun loadAllPersisted(): List<TenantLeaseRecord> = synchronized(lock) {
        collectAllAccountDirsLocked()
            .flatMap(::loadAllLocked)
            .sortedWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
    }

    fun upsert(
        accountKey: String,
        lease: TenantLeaseRecord,
    ): List<TenantLeaseRecord> = synchronized(lock) {
        val accountDir = dirForAccount(accountKey)
        val current = loadAllLocked(accountDir)
        val updated = (current.filterNot { it.id == lease.id } + lease)
            .sortedWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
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
     * inactive account tenant lease files first and protecting [activeAccountScope] until
     * inactive scopes are exhausted.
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
    ): List<TenantLeaseRecord> = synchronized(lock) {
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

    private fun tenantFile(accountDir: File): File = File(accountDir, TENANTS_FILENAME)

    private fun collectAllAccountDirsLocked(): List<File> {
        if (!rootDir.isDirectory) return emptyList()
        val children = rootDir.listFiles() ?: return emptyList()
        val out = ArrayList<File>()
        for (child in children) {
            if (!child.isDirectory) continue
            if (tenantFile(child).isFile) {
                val _ = out.add(child)
            }
            val grandChildren = child.listFiles() ?: continue
            for (grandChild in grandChildren) {
                if (grandChild.isDirectory && tenantFile(grandChild).isFile) {
                    val _ = out.add(grandChild)
                }
            }
        }
        return out
    }

    private fun totalBytesOnDiskLocked(): Long = collectAllAccountDirsLocked().sumOf { dir ->
        val file = tenantFile(dir)
        if (file.isFile) file.length().coerceAtLeast(0L) else 0L
    }

    private fun loadAllLocked(accountDir: File): List<TenantLeaseRecord> {
        val file = tenantFile(accountDir)
        if (!file.isFile) return emptyList()
        val payload = runCatching {
            storeJson.decodeFromString(TenantLeaseFilePayload.serializer(), file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return emptyList()
        return payload.tenants.mapNotNull(::fromDto)
            .sortedWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
    }

    private fun writeAllLocked(
        accountDir: File,
        tenants: List<TenantLeaseRecord>,
    ) {
        val _ = accountDir.mkdirs()
        val target = tenantFile(accountDir)
        val tmp = File(accountDir, "$TENANTS_FILENAME.tmp")
        val encoded = storeJson.encodeToString(
            TenantLeaseFilePayload.serializer(),
            TenantLeaseFilePayload(version = 1, tenants = tenants.map(::toDto)),
        )
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            val _ = tmp.copyTo(target, overwrite = true)
            val _ = tmp.delete()
        }
    }

    private fun toDto(record: TenantLeaseRecord): TenantLeaseDto = TenantLeaseDto(
        id = record.id,
        tenantId = record.tenantId
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            ?.toString(),
        tenantName = record.tenantName,
        parcelId = record.parcelId
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            ?.toString(),
        parcelName = record.parcelName,
        regionName = record.regionName,
        localX = record.localX,
        localY = record.localY,
        localZ = record.localZ,
        slurl = record.slurl,
        rentAmountLinden = record.rentAmountLinden.coerceAtLeast(1),
        billingCycleDays = record.billingCycleDays.coerceAtLeast(1),
        paidThroughUtcMs = record.paidThroughUtcMs,
        gracePeriodDays = record.gracePeriodDays.coerceAtLeast(0),
        primCap = record.primCap?.takeIf { it > 0 },
        lastPaymentUtcMs = record.lastPaymentUtcMs?.takeIf { it > 0L },
        leadTimesMinutes = record.normalizedLeadTimesMinutes(),
        gridScope = record.gridScope,
        notes = record.notes,
        createdAtUtcMs = record.createdAtUtcMs,
        updatedAtUtcMs = record.updatedAtUtcMs,
    )

    private fun fromDto(dto: TenantLeaseDto): TenantLeaseRecord? {
        val id = dto.id.trim()
        if (id.isEmpty() || dto.paidThroughUtcMs <= 0L) return null
        val parsedTenantId = parseNonZeroUuid(dto.tenantId)
        val parsedParcelId = parseNonZeroUuid(dto.parcelId)
        return TenantLeaseRecord(
            id = id,
            tenantId = parsedTenantId,
            tenantName = dto.tenantName.trim(),
            parcelId = parsedParcelId,
            parcelName = dto.parcelName.trim(),
            regionName = dto.regionName.trim(),
            localX = dto.localX.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
            localY = dto.localY.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
            localZ = dto.localZ.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z),
            slurl = dto.slurl.trim(),
            rentAmountLinden = dto.rentAmountLinden.coerceAtLeast(1),
            billingCycleDays = dto.billingCycleDays.coerceAtLeast(1),
            paidThroughUtcMs = dto.paidThroughUtcMs,
            gracePeriodDays = dto.gracePeriodDays.coerceAtLeast(0),
            primCap = dto.primCap?.takeIf { it > 0 },
            lastPaymentUtcMs = dto.lastPaymentUtcMs?.takeIf { it > 0L },
            leadTimesMinutes = dto.leadTimesMinutes
                .map { it.coerceAtLeast(1) }
                .distinct()
                .sortedDescending()
                .ifEmpty { RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES },
            gridScope = dto.gridScope.trim(),
            notes = dto.notes.trim(),
            createdAtUtcMs = dto.createdAtUtcMs.coerceAtLeast(0L),
            updatedAtUtcMs = dto.updatedAtUtcMs.coerceAtLeast(0L),
        )
    }

    private fun parseNonZeroUuid(raw: String?): UUID? = raw?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
        runCatching { UUID.fromString(value) }.getOrNull()
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
    }

    companion object {
        const val DIRECTORY_NAME = "tenant_leases"
        internal const val TENANTS_FILENAME = "tenants.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 1L * 1024L * 1024L

        private val storeJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    }
}
