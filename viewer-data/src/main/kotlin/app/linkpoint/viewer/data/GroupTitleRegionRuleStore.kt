package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID

/** Target `(groupId, roleId)` pair for a group title auto-switch assignment. */
data class GroupTitleAssignment(
    val groupId: UUID,
    val roleId: UUID,
)

/** Per-region group title auto-switch rule keyed by [normalizedRegionName]. */
data class GroupTitleRegionRule(
    val normalizedRegionName: String,
    val displayRegionName: String,
    val groupId: UUID,
    val roleId: UUID,
) {
    fun toAssignment(): GroupTitleAssignment = GroupTitleAssignment(
        groupId = groupId,
        roleId = roleId,
    )
}

/** Persisted per-account/per-grid snapshot of group title region auto-switch rules. */
data class GroupTitleRegionRulesSnapshot(
    val autoSwitchEnabled: Boolean = true,
    val defaultAssignment: GroupTitleAssignment? = null,
    val regionRules: Map<String, GroupTitleRegionRule> = emptyMap(),
) {
    fun isDefaultEmpty(): Boolean = autoSwitchEnabled && defaultAssignment == null && regionRules.isEmpty()
}

/**
 * Pure state-transition reducer and rule resolver for [GroupTitleRegionRulesSnapshot], shared
 * across [GroupTitleRegionRuleStore] and [app.linkpoint.viewer.GroupTitleRegionCoordinator].
 */
object GroupTitleRegionRuleReducer {
    const val MAX_REGION_RULES: Int = 200
    const val MAX_REGION_NAME_LENGTH: Int = 128

    /** Canonical case-insensitive key for matching region names across teleports and crossings. */
    fun normalizeRegionName(regionName: String): String = regionName
        .trim()
        .take(MAX_REGION_NAME_LENGTH)
        .lowercase(Locale.ROOT)

    fun setAutoSwitchEnabled(
        snapshot: GroupTitleRegionRulesSnapshot,
        enabled: Boolean,
    ): GroupTitleRegionRulesSnapshot = if (snapshot.autoSwitchEnabled == enabled) {
        snapshot
    } else {
        snapshot.copy(autoSwitchEnabled = enabled)
    }

    fun assignRegion(
        snapshot: GroupTitleRegionRulesSnapshot,
        regionName: String,
        groupId: UUID,
        roleId: UUID,
    ): GroupTitleRegionRulesSnapshot {
        val display = regionName.trim().take(MAX_REGION_NAME_LENGTH)
        val normalized = normalizeRegionName(display)
        if (normalized.isEmpty()) return snapshot
        val existing = snapshot.regionRules[normalized]
        if (
            existing != null &&
            existing.groupId == groupId &&
            existing.roleId == roleId &&
            existing.displayRegionName == display
        ) {
            return snapshot
        }
        val nextRules = LinkedHashMap(snapshot.regionRules)
        if (!nextRules.containsKey(normalized) && nextRules.size >= MAX_REGION_RULES) {
            val oldestKey = nextRules.keys.firstOrNull()
            if (oldestKey != null) {
                val _ = nextRules.remove(oldestKey)
            }
        }
        nextRules[normalized] = GroupTitleRegionRule(
            normalizedRegionName = normalized,
            displayRegionName = display,
            groupId = groupId,
            roleId = roleId,
        )
        return snapshot.copy(regionRules = nextRules)
    }

    fun clearRegion(
        snapshot: GroupTitleRegionRulesSnapshot,
        regionName: String,
    ): GroupTitleRegionRulesSnapshot {
        val normalized = normalizeRegionName(regionName)
        if (normalized.isEmpty() || !snapshot.regionRules.containsKey(normalized)) return snapshot
        val nextRules = LinkedHashMap(snapshot.regionRules)
        val _ = nextRules.remove(normalized)
        return snapshot.copy(regionRules = nextRules)
    }

    fun setDefault(
        snapshot: GroupTitleRegionRulesSnapshot,
        assignment: GroupTitleAssignment?,
    ): GroupTitleRegionRulesSnapshot = if (snapshot.defaultAssignment == assignment) {
        snapshot
    } else {
        snapshot.copy(defaultAssignment = assignment)
    }

    fun toggleDefault(
        snapshot: GroupTitleRegionRulesSnapshot,
        groupId: UUID,
        roleId: UUID,
    ): GroupTitleRegionRulesSnapshot {
        val target = GroupTitleAssignment(groupId = groupId, roleId = roleId)
        val next = if (snapshot.defaultAssignment == target) null else target
        return setDefault(snapshot, next)
    }

    /**
     * Resolves the target group and role title for [regionName], or `null` when auto-switch is
     * disabled or neither a region rule nor a default fallback is configured.
     */
    fun resolveForRegion(
        snapshot: GroupTitleRegionRulesSnapshot,
        regionName: String,
    ): GroupTitleAssignment? {
        if (!snapshot.autoSwitchEnabled) return null
        val normalized = normalizeRegionName(regionName)
        if (normalized.isNotEmpty()) {
            snapshot.regionRules[normalized]?.let { return it.toAssignment() }
        }
        return snapshot.defaultAssignment
    }
}

/**
 * Account- and grid-scoped persistent store for per-region group title auto-switch rules.
 *
 * Files are written atomically under `<storageDir>/<gridCacheKey>/<accountHash>/group_title_region_rules.json`
 * via [AccountGridStorageHelper].
 */
open class GroupTitleRegionRuleStore(
    private val storageDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    constructor(context: Context, maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES) : this(
        storageDir = File(context.filesDir, DIRECTORY_NAME),
        maxTotalBytes = maxTotalBytes,
    )

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(MIN_MAX_TOTAL_BYTES)
    private val lock = Any()

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    /**
     * Updates the global byte cap in place and immediately evicts oldest account directories
     * across all grids if total usage exceeds [maxTotalBytes].
     */
    open fun updateLimits(maxTotalBytes: Long) {
        synchronized(lock) {
            effectiveMaxTotalBytes = maxTotalBytes.coerceAtLeast(MIN_MAX_TOTAL_BYTES)
            val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                rootDir = storageDir,
                maxTotalBytes = effectiveMaxTotalBytes,
                allowProtectedEviction = true,
            )
        }
    }

    open fun load(accountScope: String): GroupTitleRegionRulesSnapshot = synchronized(lock) {
        val target = fileForAccount(accountScope) ?: return GroupTitleRegionRulesSnapshot()
        if (!target.isFile) return GroupTitleRegionRulesSnapshot()
        val raw = runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
            ?: return GroupTitleRegionRulesSnapshot()
        return decode(raw) ?: GroupTitleRegionRulesSnapshot()
    }

    open fun save(accountScope: String, snapshot: GroupTitleRegionRulesSnapshot) {
        synchronized(lock) {
            val target = fileForAccount(accountScope) ?: return
            if (snapshot.isDefaultEmpty()) {
                if (target.exists()) {
                    val _ = target.delete()
                    AccountGridStorageHelper.pruneEmptyParents(storageDir, target.parentFile)
                }
                return
            }
            val encoded = encode(snapshot).toByteArray(Charsets.UTF_8)
            val wrote = AccountGridStorageHelper.writeAtomically(
                target = target,
                bytes = encoded,
                fallbackToDirectWrite = true,
            )
            if (wrote) {
                val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                    rootDir = storageDir,
                    maxTotalBytes = effectiveMaxTotalBytes,
                    protectedDir = target.parentFile,
                    allowProtectedEviction = false,
                )
            }
        }
    }

    /** Deletes persisted rules for [accountScope] and prunes empty parent directories. */
    open fun clearAccount(accountScope: String) {
        val resolved = AccountGridStorageHelper.resolveAccountKey(storageDir, accountScope) ?: return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearAccountDir(
                rootDir = storageDir,
                accountDir = resolved.dir,
                pruneEmptyParents = true,
            )
        }
    }

    /** Deletes all rules stored under `<storageDir>/<safeGrid>/`. */
    open fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(
                rootDir = storageDir,
                gridCacheKey = gridCacheKey,
                rejectBlank = true,
            )
        }
    }

    /** Per-grid bytes across canonical `<storageDir>/<gridCacheKey>/<accountHash>/group_title_region_rules.json` files. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(
            rootDir = storageDir,
            targetFileName = RULES_FILENAME,
        )
    }

    /** Total bytes occupied by non-canonical fallback directories and stray files under [storageDir]. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        AccountGridStorageHelper.sharedLegacyBytesOnDisk(storageDir)
    }

    /** Total bytes occupied by all persisted rule files across canonical and fallback locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDisk().values.sum() + sharedLegacyBytesOnDisk()
    }

    /** Reclaims at least [bytesToFree] bytes, prioritizing inactive account scopes. */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = storageDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope
                    ?.takeIf { it.isNotBlank() }
                    ?.let { AccountGridStorageHelper.resolveAccountKey(storageDir, it)?.dir },
                allowProtectedFallback = true,
            )
        }
    }

    internal fun fileForAccount(accountScope: String): File? = AccountGridStorageHelper
        .resolveAccountKey(storageDir, accountScope)
        ?.let { File(it.dir, RULES_FILENAME) }

    @Serializable
    private data class AssignmentDto(
        val groupId: String,
        val roleId: String,
    )

    @Serializable
    private data class RegionRuleDto(
        val regionName: String,
        val groupId: String,
        val roleId: String,
    )

    @Serializable
    private data class SnapshotDto(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val autoSwitchEnabled: Boolean = true,
        val defaultAssignment: AssignmentDto? = null,
        val regionRules: List<RegionRuleDto> = emptyList(),
    )

    companion object {
        private const val DIRECTORY_NAME = "group_title_region_rules"
        const val RULES_FILENAME = "group_title_region_rules.json"
        const val MIN_MAX_TOTAL_BYTES: Long = 16L * 1024L
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L
        const val CURRENT_SCHEMA_VERSION: Int = 1

        /** Returns true if [accountScope] belongs to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            if (accountScope.isBlank() || gridCacheKey.isBlank()) return false
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val canonical = ChatLogStore.parseCanonicalAccountScope(accountScope)
            if (canonical != null) {
                return canonical.first == safeGrid
            }
            val trimmed = accountScope.trim()
            return trimmed.startsWith("${safeGrid}_", ignoreCase = true) ||
                trimmed.startsWith("$safeGrid:", ignoreCase = true)
        }

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
            prettyPrint = true
        }

        fun encode(snapshot: GroupTitleRegionRulesSnapshot): String {
            val dto = SnapshotDto(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                autoSwitchEnabled = snapshot.autoSwitchEnabled,
                defaultAssignment = snapshot.defaultAssignment?.let {
                    AssignmentDto(
                        groupId = it.groupId.toString(),
                        roleId = it.roleId.toString(),
                    )
                },
                regionRules = snapshot.regionRules.values
                    .take(GroupTitleRegionRuleReducer.MAX_REGION_RULES)
                    .map { rule ->
                        RegionRuleDto(
                            regionName = rule.displayRegionName,
                            groupId = rule.groupId.toString(),
                            roleId = rule.roleId.toString(),
                        )
                    },
            )
            return json.encodeToString(SnapshotDto.serializer(), dto)
        }

        fun decode(raw: String): GroupTitleRegionRulesSnapshot? {
            val dto = runCatching { json.decodeFromString(SnapshotDto.serializer(), raw) }.getOrNull()
                ?: return null
            if (dto.schemaVersion != CURRENT_SCHEMA_VERSION) return null
            val defaultAssignment = dto.defaultAssignment?.let { parseAssignment(it.groupId, it.roleId) }
            val rules = LinkedHashMap<String, GroupTitleRegionRule>()
            for (item in dto.regionRules) {
                val display = item.regionName.trim().take(GroupTitleRegionRuleReducer.MAX_REGION_NAME_LENGTH)
                val normalized = GroupTitleRegionRuleReducer.normalizeRegionName(display)
                if (normalized.isEmpty()) continue
                val parsed = parseAssignment(item.groupId, item.roleId) ?: continue
                rules[normalized] = GroupTitleRegionRule(
                    normalizedRegionName = normalized,
                    displayRegionName = display,
                    groupId = parsed.groupId,
                    roleId = parsed.roleId,
                )
                if (rules.size >= GroupTitleRegionRuleReducer.MAX_REGION_RULES) break
            }
            return GroupTitleRegionRulesSnapshot(
                autoSwitchEnabled = dto.autoSwitchEnabled,
                defaultAssignment = defaultAssignment,
                regionRules = rules,
            )
        }

        private fun parseAssignment(groupIdRaw: String, roleIdRaw: String): GroupTitleAssignment? {
            val groupId = runCatching { UUID.fromString(groupIdRaw.trim()) }.getOrNull() ?: return null
            val roleId = runCatching { UUID.fromString(roleIdRaw.trim()) }.getOrNull() ?: return null
            return GroupTitleAssignment(groupId = groupId, roleId = roleId)
        }
    }
}
