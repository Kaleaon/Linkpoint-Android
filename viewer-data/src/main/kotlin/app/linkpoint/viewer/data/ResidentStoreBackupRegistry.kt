package app.linkpoint.viewer.data

import java.io.File
import java.nio.file.Files

/**
 * Four user-facing groups for Linkpoint resident data stores under `filesDir`.
 */
enum class ResidentStoreGroup(
    val wireKey: String,
) {
    CHAT_SOCIAL("chat_social"),
    ECONOMY_MERCHANT("economy_merchant"),
    WARDROBE_INVENTORY("wardrobe_inventory"),
    WORLD_SCRIPTING("world_scripting"),
    ;

    companion object {
        private val byWireKeyMap = entries.associateBy { it.wireKey }

        fun fromWireKey(wireKey: String?): ResidentStoreGroup? = wireKey?.let { byWireKeyMap[it] }
    }
}

/** Filesystem shape of an allowlisted resident store under `filesDir`. */
enum class ResidentStoreKind {
    DIRECTORY,
    SINGLE_FILE,
}

/**
 * Explicit allowlist entry for a single user-authored resident data store under `filesDir`.
 *
 * @property id Stable identifier for diagnostics and testing.
 * @property relativePath Top-level directory or filename relative to `Context.getFilesDir()`.
 * @property group User-facing backup group shown in Export/Restore vault sheets.
 * @property kind Whether [relativePath] is a directory tree or a single file.
 * @property autoBackupPriority Lower values are packed first into Android Auto Backup's 20 MiB budget.
 * @property autoBackupCappedSegments When `true`, Auto Backup packs newest files first and drops older
 *   segments once the byte budget is reached.
 */
data class ResidentStoreSpec(
    val id: String,
    val relativePath: String,
    val group: ResidentStoreGroup,
    val kind: ResidentStoreKind,
    val autoBackupPriority: Int,
    val autoBackupCappedSegments: Boolean = false,
)

/**
 * Explicit allowlist of all 21 user-authored `filesDir` resident data stores (22 filesystem roots,
 * as `StreamLibraryStore.kt` owns both `stream_library.json` and `track_journal/`) eligible for
 * encrypted `.lpvault` export/restore and bounded Android Auto Backup.
 *
 * Security invariant: `linkpoint.xml`, Keystore blobs, MFA device hashes, MCP tokens,
 * `OfflineOutboxStore` (`offline_outbox`, `offline_outbox_builds`), `prefs_blobs`, diagnostics
 * (`bug_reports`), and volatile caches (`group_notice_digest`, `offline_inventory_snapshot`,
 * `studio_local_assets`, `studio_build_sync`, `local-grid`, MLKit/AppSearch caches) are strictly
 * excluded and rejected fail-closed.
 */
object ResidentStoreBackupRegistry {
    /** Canonical archive prefix for resident store payloads inside `.lpvault` and Auto Backup ZIPs. */
    const val ARCHIVE_STORES_PREFIX: String = "stores/"

    val ALLOWLISTED_STORES: List<ResidentStoreSpec> = listOf(
        // Chat & Social Logs (4 stores)
        ResidentStoreSpec(
            id = "chat_logs",
            relativePath = "chat_logs",
            group = ResidentStoreGroup.CHAT_SOCIAL,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 100,
            autoBackupCappedSegments = true,
        ),
        ResidentStoreSpec(
            id = "notecard_drafts",
            relativePath = "notecard_drafts",
            group = ResidentStoreGroup.CHAT_SOCIAL,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 20,
        ),
        ResidentStoreSpec(
            id = "group_notice_composer",
            relativePath = GroupNoticeComposerStore.DIRECTORY_NAME,
            group = ResidentStoreGroup.CHAT_SOCIAL,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 20,
        ),
        ResidentStoreSpec(
            id = "group_title_region_rules",
            relativePath = "group_title_region_rules",
            group = ResidentStoreGroup.CHAT_SOCIAL,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 10,
        ),
        // Economy & Ledgers (4 stores)
        ResidentStoreSpec(
            id = "linden_ledger",
            relativePath = "linden_ledger",
            group = ResidentStoreGroup.ECONOMY_MERCHANT,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 10,
        ),
        ResidentStoreSpec(
            id = "rent_leases",
            relativePath = RentLeaseStore.DIRECTORY_NAME,
            group = ResidentStoreGroup.ECONOMY_MERCHANT,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 10,
        ),
        ResidentStoreSpec(
            id = "tenant_leases",
            relativePath = TenantLeaseStore.DIRECTORY_NAME,
            group = ResidentStoreGroup.ECONOMY_MERCHANT,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 10,
        ),
        ResidentStoreSpec(
            id = "merchant_reply_templates",
            relativePath = MerchantReplyTemplateStore.ROOT_DIR_NAME,
            group = ResidentStoreGroup.ECONOMY_MERCHANT,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 10,
        ),
        // Wardrobe & Lookbooks (5 stores)
        ResidentStoreSpec(
            id = "outfit_lookbook",
            relativePath = "outfit_lookbook",
            group = ResidentStoreGroup.WARDROBE_INVENTORY,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 30,
        ),
        ResidentStoreSpec(
            id = "shopping_wishlists",
            relativePath = "shopping_wishlists",
            group = ResidentStoreGroup.WARDROBE_INVENTORY,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "inventory_item_tags",
            relativePath = InventoryItemTagStore.DIRECTORY_NAME,
            group = ResidentStoreGroup.WARDROBE_INVENTORY,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "inventory_smart_collections",
            relativePath = InventorySmartCollectionStore.DIRECTORY_NAME,
            group = ResidentStoreGroup.WARDROBE_INVENTORY,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "gesture_soundboard",
            relativePath = "gesture_soundboard",
            group = ResidentStoreGroup.WARDROBE_INVENTORY,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        // World & Scripts (8 stores across 9 paths: StreamLibraryStore owns stream_library.json + track_journal)
        ResidentStoreSpec(
            id = "script_revisions",
            relativePath = ScriptRevisionStore.DIRECTORY_NAME,
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 25,
        ),
        ResidentStoreSpec(
            id = "script_dialog_shortcuts",
            relativePath = "script_dialog_shortcuts",
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "spatial_pins",
            relativePath = "spatial_pins",
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "stream_library",
            relativePath = "stream_library.json",
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.SINGLE_FILE,
            autoBackupPriority = 10,
        ),
        ResidentStoreSpec(
            id = "track_journal",
            relativePath = TrackJournalStore.ROOT_DIR_NAME,
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 40,
        ),
        ResidentStoreSpec(
            id = "performance_deck",
            relativePath = PerformanceDeckStore.ROOT_DIR_NAME,
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "hop_itineraries",
            relativePath = "hop_itineraries",
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "hypergrid_passport",
            relativePath = "hypergrid_passport",
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
        ResidentStoreSpec(
            id = "region_tracker",
            relativePath = "region_tracker",
            group = ResidentStoreGroup.WORLD_SCRIPTING,
            kind = ResidentStoreKind.DIRECTORY,
            autoBackupPriority = 15,
        ),
    )

    /** Top-level paths under `filesDir` or `shared_prefs` that must NEVER be exported or restored. */
    val FORBIDDEN_TOP_LEVEL_NAMES: Set<String> = setOf(
        "linkpoint.xml",
        "locale_prefs.xml",
        "offline_outbox",
        "offline_outbox_builds",
        Prefs.BLOB_STORE_DIR_NAME,
        "bug_reports",
        GroupNoticeDigestCacheStore.DIRECTORY_NAME,
        "offline_inventory_snapshot",
        "studio_local_assets",
        "studio_build_sync",
        "local-grid",
        "com.google.mlkit.translate.models",
        "appsearch",
        LinkpointBackupAgent.STAGED_BACKUP_FILE_NAME,
        LinkpointBackupAgent.STAGED_RESIDENT_STORES_FILE_NAME,
    )

    private val byRelativePath: Map<String, ResidentStoreSpec> =
        ALLOWLISTED_STORES.associateBy { it.relativePath }

    /** Returns all allowlisted stores belonging to [groups], ordered deterministically. */
    fun storesForGroups(groups: Set<ResidentStoreGroup>): List<ResidentStoreSpec> = ALLOWLISTED_STORES.filter { it.group in groups }

    /** Returns all allowlisted stores ordered for bounded Android Auto Backup packing. */
    fun storesInAutoBackupOrder(): List<ResidentStoreSpec> = ALLOWLISTED_STORES.sortedWith(compareBy<ResidentStoreSpec> { it.autoBackupPriority }.thenBy { it.relativePath })

    /** Returns `true` if [name] is explicitly forbidden from resident store backup/restore. */
    fun isForbiddenTopLevel(name: String): Boolean = name in FORBIDDEN_TOP_LEVEL_NAMES

    /**
     * Validates a ZIP entry path under [ARCHIVE_STORES_PREFIX] and returns the matching
     * [ResidentStoreSpec] alongside its validated relative path under `filesDir`, or `null` if
     * the entry is unsafe (traversal, absolute path, backslash, null byte) or not allowlisted.
     */
    fun resolveArchiveStoreEntry(entryName: String): Pair<ResidentStoreSpec, String>? {
        if (!entryName.startsWith(ARCHIVE_STORES_PREFIX)) return null
        val relPath = entryName.removePrefix(ARCHIVE_STORES_PREFIX)
        if (!isSafeRelativePath(relPath)) return null
        val segments = relPath.split('/')
        val topLevel = segments.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        if (isForbiddenTopLevel(topLevel)) return null
        val spec = byRelativePath[topLevel] ?: return null
        return when (spec.kind) {
            ResidentStoreKind.SINGLE_FILE -> {
                if (segments.size == 1 && relPath == spec.relativePath) spec to relPath else null
            }

            ResidentStoreKind.DIRECTORY -> {
                if (segments.size >= 2) spec to relPath else null
            }
        }
    }

    /** Returns `true` if [relativePath] is a clean, non-empty, forward-slash relative path without traversal. */
    fun isSafeRelativePath(relativePath: String): Boolean {
        if (relativePath.isEmpty()) return false
        if (relativePath.startsWith('/') || relativePath.endsWith('/')) return false
        if ('\\' in relativePath || '\u0000' in relativePath) return false
        val segments = relativePath.split('/')
        for (segment in segments) {
            if (segment.isEmpty() || segment == "." || segment == "..") return false
        }
        return true
    }

    /**
     * Measures current on-disk byte usage for each [ResidentStoreGroup] under [filesDir],
     * skipping symlinks and temporary `.tmp` files.
     */
    fun measureGroupBytes(filesDir: File): Map<ResidentStoreGroup, Long> {
        val totals = LinkedHashMap<ResidentStoreGroup, Long>(ResidentStoreGroup.entries.size)
        for (group in ResidentStoreGroup.entries) {
            totals[group] = 0L
        }
        for (spec in ALLOWLISTED_STORES) {
            val target = File(filesDir, spec.relativePath)
            val bytes = measureFileOrDirBytes(target)
            totals[spec.group] = (totals[spec.group] ?: 0L) + bytes
        }
        return totals
    }

    private fun measureFileOrDirBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (isSymbolicLink(file)) return 0L
        if (file.isFile) {
            if (file.name.endsWith(".tmp")) return 0L
            return file.length().coerceAtLeast(0L)
        }
        if (!file.isDirectory) return 0L
        var total = 0L
        val children = file.listFiles() ?: return 0L
        for (child in children) {
            total += measureFileOrDirBytes(child)
        }
        return total
    }

    internal fun isSymbolicLink(file: File): Boolean = runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)
}
