package app.linkpoint.viewer.data

import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import java.util.Locale
import java.util.UUID

/**
 * Group of two or more saved outfit folders under `My Outfits` whose loaded link sets resolve to
 * the exact same set of target UUIDs.
 */
data class DuplicateOutfitGroup(
    val folders: List<InventoryFolder>,
    val targetItemCount: Int,
)

/**
 * Saved outfit folder flagged as unworn for at least [WardrobeHygieneScanner.DEFAULT_UNWORN_DAYS]
 * days (or never worn since wear tracking began).
 */
data class UnwornOutfitEntry(
    val folder: InventoryFolder,
    val wearCount: Int,
    val lastWornAtMs: Long?,
    val daysSinceWorn: Int?,
)

/**
 * Aggregated wardrobe hygiene audit snapshot for `My Outfits`.
 */
data class WardrobeHygieneReport(
    val brokenLinks: List<BrokenLinkEntry> = emptyList(),
    val emptyFolders: List<InventoryFolder> = emptyList(),
    val duplicateGroups: List<DuplicateOutfitGroup> = emptyList(),
    val unwornOutfits: List<UnwornOutfitEntry> = emptyList(),
    val isCrawlComplete: Boolean = false,
    val relativePathsByFolderId: Map<UUID, String> = emptyMap(),
) {
    /** Count of issues that can be safely auto-cleaned with confirmation (broken links + empty folders). */
    val actionableIssueCount: Int
        get() = brokenLinks.size + emptyFolders.size

    /** Total audit findings across all four hygiene categories. */
    val totalIssueCount: Int
        get() = brokenLinks.size + emptyFolders.size + duplicateGroups.size + unwornOutfits.size

    /**
     * Formats an outfit folder label with its category breadcrumb prefix when nested
     * (e.g. `Formal / Evening / Midnight Gown`), or returns [InventoryFolder.name] unchanged
     * for direct children of `My Outfits`.
     */
    fun displayLabel(folder: InventoryFolder): String = WardrobeHygieneScanner.formatDisplayLabel(folder, relativePathsByFolderId[folder.id])
}

/**
 * Pure, off-main-thread wardrobe audit scanner for `My Outfits`.
 *
 * Reuses [InventoryLinkScanner.findBrokenLinks] with [BrokenLinkScope.MY_OUTFITS] and guards
 * broken-link detection on [isCrawlComplete] so unloaded folders never trigger false positives.
 */
object WardrobeHygieneScanner {
    const val DEFAULT_UNWORN_DAYS = 90
    private const val MILLIS_PER_DAY = 86_400_000L

    fun formatDisplayLabel(
        folder: InventoryFolder,
        relativePath: String?,
    ): String {
        val trimmedPath = relativePath?.trim().orEmpty()
        return if (trimmedPath.isEmpty()) {
            folder.name
        } else {
            "$trimmedPath / ${folder.name}"
        }
    }

    fun scan(
        state: InventoryState,
        isCrawlComplete: Boolean,
        wearHistoryByFolder: Map<UUID, OutfitWearHistory> = emptyMap(),
        activeBaseOutfitId: UUID? = null,
        nowMs: Long = System.currentTimeMillis(),
        unwornThresholdDays: Int = DEFAULT_UNWORN_DAYS,
    ): WardrobeHygieneReport {
        val myOutfitsId = state.personalSystemFolderId(InventoryLinkScanner.FOLDER_TYPE_MY_OUTFITS)
            ?: return WardrobeHygieneReport(isCrawlComplete = isCrawlComplete)

        val brokenLinks = InventoryLinkScanner.findBrokenLinks(
            state = state,
            scope = BrokenLinkScope.MY_OUTFITS,
            isCrawlComplete = isCrawlComplete,
        )

        val outfitsTree = state.collectPersonalOutfitsTree(myOutfitsId)
        val outfitFolders = outfitsTree.wearableOutfitFolders
            .filterNot { folder -> state.isFolderInTrash(folder.id) }
        val relativePathsByFolderId = LinkedHashMap<UUID, String>()
        for (folder in outfitFolders) {
            val path = outfitsTree.relativePathsByFolderId[folder.id]?.trim()
            if (!path.isNullOrEmpty()) {
                relativePathsByFolderId[folder.id] = path
            }
        }

        val emptyFolders = ArrayList<InventoryFolder>()
        val foldersBySignature = LinkedHashMap<Set<UUID>, MutableList<InventoryFolder>>()
        val unwornOutfits = ArrayList<UnwornOutfitEntry>()
        val thresholdMs = unwornThresholdDays.coerceAtLeast(1) * MILLIS_PER_DAY

        for (folder in outfitFolders) {
            val isLoaded = folder.id in state.loaded
            val items = state.items[folder.id].orEmpty()
            val childFolders = state.children(folder.id)

            if (isLoaded && folder.id != activeBaseOutfitId && items.isEmpty() && childFolders.isEmpty()) {
                emptyFolders += folder
            }

            if (isLoaded) {
                val targetSignature = buildNormalizedOutfitSignature(state, items)
                if (targetSignature.isNotEmpty()) {
                    foldersBySignature.getOrPut(targetSignature) { ArrayList() } += folder
                }
            }

            if (folder.id != activeBaseOutfitId) {
                val history = wearHistoryByFolder[folder.id]
                val lastWornAtMs = history?.lastWornAtMs?.takeIf { it > 0L }
                val wearCount = history?.wearCount ?: 0
                val isUnworn = if (lastWornAtMs == null) {
                    true
                } else {
                    (nowMs - lastWornAtMs) >= thresholdMs
                }
                if (isUnworn) {
                    val daysSinceWorn = lastWornAtMs?.let { ts ->
                        ((nowMs - ts).coerceAtLeast(0L) / MILLIS_PER_DAY).toInt()
                    }
                    unwornOutfits += UnwornOutfitEntry(
                        folder = folder,
                        wearCount = wearCount,
                        lastWornAtMs = lastWornAtMs,
                        daysSinceWorn = daysSinceWorn,
                    )
                }
            }
        }

        fun sortKey(folder: InventoryFolder): String = formatDisplayLabel(folder, relativePathsByFolderId[folder.id]).lowercase(Locale.ROOT)

        val folderComparator = compareBy<InventoryFolder> { sortKey(it) }
            .thenBy { it.id.toString() }

        emptyFolders.sortWith(folderComparator)

        val duplicateGroups = foldersBySignature.entries
            .asSequence()
            .filter { it.value.size >= 2 }
            .map { (signature, groupFolders) ->
                DuplicateOutfitGroup(
                    folders = groupFolders.sortedWith(folderComparator),
                    targetItemCount = signature.size,
                )
            }
            .sortedWith(
                compareBy<DuplicateOutfitGroup> { sortKey(it.folders.first()) }
                    .thenBy { it.folders.first().id.toString() },
            )
            .toList()

        unwornOutfits.sortWith(
            compareByDescending<UnwornOutfitEntry> { it.lastWornAtMs == null }
                .thenBy { it.lastWornAtMs ?: 0L }
                .thenBy { sortKey(it.folder) }
                .thenBy { it.folder.id.toString() },
        )

        return WardrobeHygieneReport(
            brokenLinks = brokenLinks,
            emptyFolders = emptyFolders,
            duplicateGroups = duplicateGroups,
            unwornOutfits = unwornOutfits,
            isCrawlComplete = isCrawlComplete,
            relativePathsByFolderId = relativePathsByFolderId.toMap(),
        )
    }

    private fun buildNormalizedOutfitSignature(
        state: InventoryState,
        items: List<app.linkpoint.core.model.InventoryItem>,
    ): Set<UUID> {
        if (items.isEmpty()) return emptySet()
        val out = LinkedHashSet<UUID>(items.size)
        for (item in items) {
            if (item.assetType == InventoryLinkScanner.ASSET_LINK_FOLDER) continue
            val targetId = if (item.assetType == InventoryLinkScanner.ASSET_LINK) {
                state.linkTargetId(item)
            } else {
                item.id
            }
            out += targetId
        }
        return out
    }
}
