package app.linkpoint.core.model

import app.linkpoint.core.net.GridPlatform
import java.util.UUID

/** Compliance issue detected on a worn item prior to a Hypergrid cross-grid teleport. */
enum class HypergridAuditIssue {
    /** The worn item's target resides outside OpenSim's `My Suitcase` (`FT_SUITCASE = 100`) subtree. */
    OUTSIDE_SUITCASE,

    /** The worn item lacks OpenSim `PERM_EXPORT` (`0x00000800L`) and may not travel across grids. */
    MISSING_EXPORT_PERMISSION,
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
