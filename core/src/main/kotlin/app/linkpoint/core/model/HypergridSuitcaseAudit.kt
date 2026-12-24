package app.linkpoint.core.model

import app.linkpoint.core.net.GridPlatform
import java.util.UUID

/** Compliance issue detected on a worn item prior to a Hypergrid cross-grid teleport. */
enum class HypergridAuditIssue {
    /** The worn item's target resides outside OpenSim's `My Suitcase` (`FT_SUITCASE = 100`) subtree. */
    OUTSIDE_SUITCASE,

    /** The worn item lacks OpenSim `PERM_EXPORT` (`0x00000800L`) and may not travel across grids. */
    MISSING_EXPORT_PERMISSION,

    /** The `Current Outfit` link target is not loaded yet or still resolves inside `Current Outfit`. */
    UNRESOLVED_LINK,
}

/** Single non-compliant worn item surfaced by [HypergridSuitcaseAudit.auditCurrentOutfit]. */
data class HypergridAuditFinding(
    val cofEntry: InventoryItem,
    val resolvedItem: InventoryItem,
    val issues: Set<HypergridAuditIssue>,
    val canCopyToSuitcase: Boolean,
) {
    val displayName: String get() = resolvedItem.name.ifBlank { cofEntry.name }
}

/** Result of auditing `Current Outfit` before executing a cross-grid `hop://` teleport. */
data class HypergridOutfitAuditResult(
    val targetGridHost: String,
    val suitcaseFolderId: UUID?,
    val auditedItemCount: Int,
    val findings: List<HypergridAuditFinding>,
) {
    val hasWarnings: Boolean get() = findings.isNotEmpty()

    val eligibleForSuitcaseCopy: List<HypergridAuditFinding>
        get() = findings.filter { it.canCopyToSuitcase }

    val unresolvedLinks: List<HypergridAuditFinding>
        get() = findings.filter { HypergridAuditIssue.UNRESOLVED_LINK in it.issues }
}

/** Per-item outcome for Hypergrid Suitcase remediation. */
data class HypergridSuitcaseRemediationItemResult(
    val sourceItemId: UUID,
    val displayName: String,
    val copiedItemId: UUID? = null,
    val succeeded: Boolean,
    val skippedByRlva: Boolean = false,
    val errorMessage: String? = null,
)

/** Aggregate outcome of copying eligible worn items into `My Suitcase` and re-wearing them in place. */
data class HypergridSuitcaseRemediationResult(
    val suitcaseFolderId: UUID?,
    val remediatedCount: Int,
    val failedCount: Int,
    val skippedRlvaCount: Int = 0,
    val itemResults: List<HypergridSuitcaseRemediationItemResult> = emptyList(),
) {
    val totalUnremediatedCount: Int get() = failedCount + skippedRlvaCount
}

/**
 * Pure-JVM pre-hop outfit auditor for OpenSim Hypergrid teleports.
 *
 * Inspects worn items in `Current Outfit` (`FT_CURRENT_OUTFIT = 46`) against `My Suitcase`
 * (`FT_SUITCASE = 100`) ancestry and OpenSim `PERM_EXPORT` (`0x00000800L`). On Second Life
 * grids (where Hypergrid is unsupported), returns an empty result with no warnings.
 */
object HypergridSuitcaseAudit {
    private const val AT_LINK_FOLDER = 25

    fun auditCurrentOutfit(
        inventory: InventoryState,
        targetGridHost: String,
        gridPlatform: GridPlatform,
    ): HypergridOutfitAuditResult {
        val isOpenSim = gridPlatform == GridPlatform.OPENSIM || gridPlatform == GridPlatform.LOCAL
        if (!isOpenSim) {
            return HypergridOutfitAuditResult(
                targetGridHost = targetGridHost,
                suitcaseFolderId = null,
                auditedItemCount = 0,
                findings = emptyList(),
            )
        }

        val suitcaseId = inventory.suitcaseFolderId()
        val cofId = inventory.currentOutfitFolderId()
            ?: return HypergridOutfitAuditResult(
                targetGridHost = targetGridHost,
                suitcaseFolderId = suitcaseId,
                auditedItemCount = 0,
                findings = emptyList(),
            )

        val cofItems = inventory.items[cofId].orEmpty()
        val seenResolvedIds = LinkedHashSet<UUID>()
        val findings = ArrayList<HypergridAuditFinding>()
        var auditedCount = 0

        for (entry in cofItems) {
            if (entry.assetType == AT_LINK_FOLDER) continue
            val resolved = inventory.resolveItem(entry)
            if (!seenResolvedIds.add(resolved.id)) continue
            auditedCount++

            if (resolved.isLink || inventory.isItemInCurrentOutfit(resolved)) {
                findings += HypergridAuditFinding(
                    cofEntry = entry,
                    resolvedItem = resolved,
                    issues = setOf(HypergridAuditIssue.UNRESOLVED_LINK),
                    canCopyToSuitcase = false,
                )
                continue
            }

            val issues = LinkedHashSet<HypergridAuditIssue>()
            val inSuitcase = inventory.isItemInSuitcase(resolved)
            val hasExport = ObjectPermissionsLogic.hasExportFlag(resolved.ownerMask) ||
                ObjectPermissionsLogic.hasExportFlag(resolved.baseMask) ||
                ObjectPermissionsLogic.hasExportFlag(resolved.everyoneMask)

            if (!inSuitcase) {
                val _ = issues.add(HypergridAuditIssue.OUTSIDE_SUITCASE)
            }
            if (!hasExport) {
                val _ = issues.add(HypergridAuditIssue.MISSING_EXPORT_PERMISSION)
            }

            if (issues.isNotEmpty()) {
                val canCopyToSuitcase = suitcaseId != null &&
                    HypergridAuditIssue.OUTSIDE_SUITCASE in issues &&
                    hasExport &&
                    resolved.canOwnerCopy &&
                    !resolved.isLink &&
                    !inventory.isItemInCurrentOutfit(resolved) &&
                    !inventory.isItemInTrash(resolved) &&
                    !inventory.isLibraryItem(resolved)
                findings += HypergridAuditFinding(
                    cofEntry = entry,
                    resolvedItem = resolved,
                    issues = issues,
                    canCopyToSuitcase = canCopyToSuitcase,
                )
            }
        }

        return HypergridOutfitAuditResult(
            targetGridHost = targetGridHost,
            suitcaseFolderId = suitcaseId,
            auditedItemCount = auditedCount,
            findings = findings,
        )
    }
}
