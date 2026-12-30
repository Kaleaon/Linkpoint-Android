package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.util.LocaleCollation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlin.math.min

/**
 * Optional local color label assigned to an inventory item or folder.
 *
 * Always paired with a localized text label in UI surfaces so accessibility never relies on color
 * alone.
 */
enum class InventoryColorLabel(
    val wireKey: String,
    val argb: Long,
) {
    RED("red", 0xFFD94A4A),
    ORANGE("orange", 0xFFE68A2E),
    YELLOW("yellow", 0xFFD4B22A),
    GREEN("green", 0xFF3FA35B),
    BLUE("blue", 0xFF3E82D9),
    PURPLE("purple", 0xFF8C5AD9),
    PINK("pink", 0xFFD95A9C),
    GRAY("gray", 0xFF7A838C),
    ;

    companion object {
        private val byKey = entries.associateBy { it.wireKey }

        fun fromWireKey(raw: String?): InventoryColorLabel? {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return byKey[normalized]
                ?: entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
        }
    }
}

/**
 * Local-only tag and optional color label assignment for a single inventory item or folder UUID.
 */
data class InventoryItemTagEntry(
    val tags: List<String> = emptyList(),
    val colorLabel: InventoryColorLabel? = null,
) {
    val isEmpty: Boolean
        get() = tags.isEmpty() && colorLabel == null

    /** Case-insensitive check whether this entry carries [tag]. */
    fun hasTag(tag: String): Boolean {
        val needle = normalizeTag(tag) ?: return false
        return tags.any { it.equals(needle, ignoreCase = true) }
    }

    /** Returns a normalized copy enforcing [MAX_TAGS_PER_ITEM] and [MAX_TAG_LENGTH]. */
    fun normalized(): InventoryItemTagEntry = copy(tags = normalizeTagList(tags))

    companion object {
        const val MAX_TAGS_PER_ITEM = 8
        const val MAX_TAG_LENGTH = OutfitTag.MAX_TAG_LENGTH
        private val WHITESPACE_RUN = Regex("""\s+""")

        /**
         * Normalizes a single tag string using the same rules as [OutfitTag.normalize]: strips
         * CR/LF, trims, collapses internal whitespace runs, caps length to [MAX_TAG_LENGTH] (32),
         * and returns `null` if blank.
         */
        fun normalizeTag(raw: String): String? {
            val cleaned = raw
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim()
                .replace(WHITESPACE_RUN, " ")
                .take(MAX_TAG_LENGTH)
                .trim()
            return cleaned.takeIf { it.isNotEmpty() }
        }

        /**
         * Normalizes, deduplicates case-insensitively (`Locale.ROOT`), and caps [tags] to
         * [MAX_TAGS_PER_ITEM] (8).
         */
        fun normalizeTagList(tags: Collection<String>): List<String> {
            if (tags.isEmpty()) return emptyList()
            val out = ArrayList<String>(min(tags.size, MAX_TAGS_PER_ITEM))
            val seen = HashSet<String>()
            for (raw in tags) {
                if (out.size >= MAX_TAGS_PER_ITEM) break
                val normalized = normalizeTag(raw) ?: continue
                if (seen.add(normalized.lowercase(Locale.ROOT))) {
                    out += normalized
                }
            }
            return out
        }
    }
}

/** Persisted snapshot of all local inventory item/folder tags for one account+grid scope. */
data class InventoryItemTagSnapshot(
    val entries: Map<UUID, InventoryItemTagEntry> = emptyMap(),
) {
    /** Collects distinct normalized tags across all tagged items/folders, sorted alphabetically. */
    fun distinctTags(): List<String> {
        if (entries.isEmpty()) return emptyList()
        val seen = LinkedHashMap<String, String>()
        for (entry in entries.values) {
            for (tag in entry.tags) {
                val normalized = InventoryItemTagEntry.normalizeTag(tag) ?: continue
                seen.putIfAbsent(normalized.lowercase(Locale.ROOT), normalized)
            }
        }
        val collator = LocaleCollation.stringComparator()
        return seen.values.sortedWith(collator)
    }

    /** Collects distinct assigned color labels in enum order. */
    fun distinctColorLabels(): List<InventoryColorLabel> {
        if (entries.isEmpty()) return emptyList()
        val present = entries.values.mapNotNullTo(HashSet()) { it.colorLabel }
        return InventoryColorLabel.entries.filter { it in present }
    }
}

@Serializable
private data class WireItemTagEntry(
    val tags: List<String> = emptyList(),
    val colorLabel: String? = null,
)

@Serializable
private data class WireItemTagSnapshot(
    val version: Int = CURRENT_VERSION,
    val entries: Map<String, WireItemTagEntry> = emptyMap(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

/**
 * File-backed JSON persistence store mapping inventory item and folder UUIDs to local normalized
 * tags (max 8 per item, 32 chars each) and an optional [InventoryColorLabel].
 *
 * Partitioned per account and grid scope under
 * `<storageDir>/<gridCacheKey>/<accountHash>/item_tags.json` with lazy orphan pruning when items
 * or folders are permanently deleted, and zero AISv3/UDP server mutations.
 */
open class InventoryItemTagStore(
    private val storageDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    /** Loads all local tag entries for canonical [accountScope]. */
    open fun load(accountScope: String): InventoryItemTagSnapshot = synchronized(lock) {
        val target = fileForAccount(accountScope) ?: return InventoryItemTagSnapshot()
        if (!target.isFile) return InventoryItemTagSnapshot()
        val raw = runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
            ?: return InventoryItemTagSnapshot()
        decode(raw) ?: InventoryItemTagSnapshot()
    }

    /** Loads all local tag entries partitioned by explicit [accountId] and [gridScope]. */
    fun load(accountId: String, gridScope: String): InventoryItemTagSnapshot = load(composeScope(accountId = accountId, gridScope = gridScope))

    /** Saves all local tag entries for canonical [accountScope], dropping empty entries. */
    open fun save(accountScope: String, snapshot: InventoryItemTagSnapshot) {
        synchronized(lock) {
            val target = fileForAccount(accountScope) ?: return
            val sanitized = sanitizeSnapshot(snapshot)
            if (sanitized.entries.isEmpty()) {
                if (target.exists()) {
                    val _ = target.delete()
                    AccountGridStorageHelper.pruneEmptyParents(storageDir, target.parentFile)
                }
                return
            }
            val encoded = encode(sanitized).toByteArray(Charsets.UTF_8)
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

    /** Saves all local tag entries partitioned by explicit [accountId] and [gridScope]. */
    fun save(accountId: String, gridScope: String, snapshot: InventoryItemTagSnapshot) {
        save(composeScope(accountId = accountId, gridScope = gridScope), snapshot)
    }

    /**
     * Updates tags and optional [colorLabel] for [targetId] in [accountScope].
     * When both normalized [tags] are empty and [colorLabel] is `null`, removes [targetId].
     */
    fun setEntry(
        accountScope: String,
        targetId: UUID,
        tags: List<String>,
        colorLabel: InventoryColorLabel?,
    ): InventoryItemTagSnapshot = synchronized(lock) {
        val current = load(accountScope)
        val normalized = InventoryItemTagEntry(tags = tags, colorLabel = colorLabel).normalized()
        val mutable = LinkedHashMap(current.entries)
        if (normalized.isEmpty) {
            if (mutable.remove(targetId) == null) return current
        } else {
            mutable[targetId] = normalized
        }
        val next = InventoryItemTagSnapshot(entries = mutable)
        save(accountScope, next)
        next
    }

    /** Updates tags and optional [colorLabel] partitioned by explicit [accountId] and [gridScope]. */
    fun setEntry(
        accountId: String,
        gridScope: String,
        targetId: UUID,
        tags: List<String>,
        colorLabel: InventoryColorLabel?,
    ): InventoryItemTagSnapshot = setEntry(
        accountScope = composeScope(accountId = accountId, gridScope = gridScope),
        targetId = targetId,
        tags = tags,
        colorLabel = colorLabel,
    )

    /**
     * Lazily prunes tag entries for permanently deleted item/folder UUIDs.
     * No-op if none of [deletedIds] had stored tags.
     */
    fun pruneOrphans(
        accountScope: String,
        deletedIds: Collection<UUID>,
    ): InventoryItemTagSnapshot = synchronized(lock) {
        if (deletedIds.isEmpty()) return load(accountScope)
        val current = load(accountScope)
        if (current.entries.isEmpty()) return current
        val toRemove = deletedIds.toSet()
        val mutable = LinkedHashMap(current.entries)
        var removed = false
        for (id in toRemove) {
            if (mutable.remove(id) != null) {
                removed = true
            }
        }
        if (!removed) return current
        val next = InventoryItemTagSnapshot(entries = mutable)
        save(accountScope, next)
        next
    }

    /** Lazily prunes tag entries for permanently deleted UUIDs partitioned by [accountId] and [gridScope]. */
    fun pruneOrphans(
        accountId: String,
        gridScope: String,
        deletedIds: Collection<UUID>,
    ): InventoryItemTagSnapshot = pruneOrphans(
        accountScope = composeScope(accountId = accountId, gridScope = gridScope),
        deletedIds = deletedIds,
    )

    /** Deletes persisted tags for [accountScope], pruning empty parent directories. */
    open fun clearAccount(accountScope: String) {
        val target = fileForAccount(accountScope) ?: return
        synchronized(lock) {
            val accountDir = target.parentFile
            if (accountDir != null && accountDir != storageDir && accountDir.exists()) {
                val _ = AccountGridStorageHelper.clearAccountDir(storageDir, accountDir, pruneEmptyParents = true)
            } else if (target.exists()) {
                val _ = target.delete()
            }
        }
    }

    /** Deletes all tags stored under `<storageDir>/<safeGrid>/`. */
    open fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(storageDir, gridCacheKey, rejectBlank = true)
        }
    }

    /** Deletes all persisted tags across every grid. */
    fun clearAllGrids() {
        synchronized(lock) {
            if (!storageDir.isDirectory) return
            val children = storageDir.listFiles() ?: return
            for (child in children) {
                val _ = child.deleteRecursively()
            }
        }
    }

    /** Per-grid bytes across canonical `<storageDir>/<gridCacheKey>/<accountHash>/item_tags.json` files. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        perGridBytesOnDiskLocked()
    }

    /** Total bytes occupied by non-canonical fallback directories and stray files under `<storageDir>`. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        sharedLegacyBytesOnDiskLocked()
    }

    /** Total bytes occupied by all persisted item tag files across canonical and fallback locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDiskLocked().values.sum() + sharedLegacyBytesOnDiskLocked()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account item-tag files first and protecting [activeAccountScope] until inactive
     * scopes are exhausted.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = storageDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let { fileForAccount(it)?.parentFile },
                allowProtectedFallback = true,
            )
        }
    }

    internal fun fileForAccount(accountScope: String): File? = AccountGridStorageHelper.resolveAccountKey(storageDir, accountScope)?.let {
        File(it.dir, TAGS_FILENAME)
    }

    private fun perGridBytesOnDiskLocked(): Map<String, Long> = AccountGridStorageHelper.perCanonicalGridBytesOnDisk(
        rootDir = storageDir,
        targetFileName = TAGS_FILENAME,
    )

    private fun sharedLegacyBytesOnDiskLocked(): Long = AccountGridStorageHelper.sharedLegacyBytesOnDisk(storageDir)

    companion object {
        const val DIRECTORY_NAME = "inventory_item_tags"
        const val TAGS_FILENAME = "item_tags.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** Composes a canonical `<safeGrid>_<64-hex-sha256>` scope from explicit [accountId] and [gridScope]. */
        fun composeScope(accountId: String, gridScope: String): String {
            val cleanAccount = accountId.trim().lowercase(Locale.ROOT)
            if (cleanAccount.isEmpty()) return ""
            val safeGrid = GridCacheKey.sanitize(gridScope)
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(cleanAccount.toByteArray(Charsets.UTF_8))
                .toHexString()
            return "${safeGrid}_$hash"
        }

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

        fun sanitizeSnapshot(snapshot: InventoryItemTagSnapshot): InventoryItemTagSnapshot {
            if (snapshot.entries.isEmpty()) return InventoryItemTagSnapshot()
            val cleaned = LinkedHashMap<UUID, InventoryItemTagEntry>(snapshot.entries.size)
            for ((id, entry) in snapshot.entries) {
                val normalized = entry.normalized()
                if (!normalized.isEmpty) {
                    cleaned[id] = normalized
                }
            }
            return InventoryItemTagSnapshot(entries = cleaned)
        }

        fun encode(snapshot: InventoryItemTagSnapshot): String {
            val sanitized = sanitizeSnapshot(snapshot)
            val wireEntries = LinkedHashMap<String, WireItemTagEntry>(sanitized.entries.size)
            for ((id, entry) in sanitized.entries) {
                wireEntries[id.toString()] = WireItemTagEntry(
                    tags = entry.tags,
                    colorLabel = entry.colorLabel?.wireKey,
                )
            }
            return json.encodeToString(
                WireItemTagSnapshot.serializer(),
                WireItemTagSnapshot(entries = wireEntries),
            )
        }

        fun decode(raw: String): InventoryItemTagSnapshot? = runCatching {
            val wire = json.decodeFromString(WireItemTagSnapshot.serializer(), raw)
            val out = LinkedHashMap<UUID, InventoryItemTagEntry>(wire.entries.size)
            for ((rawId, wireEntry) in wire.entries) {
                val id = runCatching { UUID.fromString(rawId) }.getOrNull() ?: continue
                val normalized = InventoryItemTagEntry(
                    tags = wireEntry.tags,
                    colorLabel = InventoryColorLabel.fromWireKey(wireEntry.colorLabel),
                ).normalized()
                if (!normalized.isEmpty) {
                    out[id] = normalized
                }
            }
            InventoryItemTagSnapshot(entries = out)
        }.getOrNull()
    }
}
