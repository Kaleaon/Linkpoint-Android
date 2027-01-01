package app.linkpoint.core.inventory

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.UUID

/** Severity level for a Second Life Marketplace listing compliance finding. */
enum class MarketplaceValidationSeverity {
    PASS,
    WARNING,
    ERROR,
}

/** Machine-readable finding codes mapped to localized UI copy in the presentation layer. */
enum class MarketplaceValidationCode {
    LISTING_FOLDER_MISSING,
    MISSING_VERSION_FOLDER,
    VERSION_FOLDER_READY,
    MULTIPLE_VERSION_FOLDERS,
    EMPTY_VERSION_FOLDER,
    TRANSFER_PERMISSIONS_VALID,
    NON_TRANSFERABLE_ITEMS,
    FORBIDDEN_INVENTORY_LINKS,
    INVALID_STOCK_FOLDER_PLACEMENT,
    MISPLACED_NO_COPY_ITEMS,
    NO_COPY_STOCK_READY,
    EMPTY_STOCK_FOLDER,
    MAX_DEPTH_EXCEEDED,
    FOLDER_FETCH_FAILED,
}

/** Itemized compliance finding for a Marketplace listing folder check. */
data class MarketplaceValidationFinding(
    val code: MarketplaceValidationCode,
    val severity: MarketplaceValidationSeverity,
    val count: Int = 0,
    val secondaryCount: Int = 0,
    val sampleNames: List<String> = emptyList(),
)

/** Result of running recursive SLM compliance validation on a listing folder. */
data class MarketplaceValidationReport(
    val listingFolderId: UUID,
    val listingFolderName: String,
    val versionFolderId: UUID?,
    val versionFolderCount: Int,
    val stockFolderId: UUID?,
    val stockItemCount: Int?,
    val totalItemCount: Int,
    val findings: List<MarketplaceValidationFinding>,
) {
    val hasErrors: Boolean
        get() = findings.any { it.severity == MarketplaceValidationSeverity.ERROR }

    val hasWarnings: Boolean
        get() = findings.any { it.severity == MarketplaceValidationSeverity.WARNING }

    val canCreateListing: Boolean
        get() = !hasErrors
}

/**
 * Recursive Second Life Marketplace (SLM) listing folder compliance validator.
 *
 * Loads unloaded listing, version, stock, and nested subfolders via [fetchInventoryFolder] with
 * bounded traversal depth and coroutine cancellation checks, then verifies SLM Direct Delivery
 * rules matching Firestorm's `Check Listing` workflow.
 */
object MarketplaceListingValidator {
    const val DEFAULT_MAX_DEPTH: Int = 10
    private const val MAX_SAMPLE_NAMES: Int = 3

    suspend fun validate(
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
        inventoryState: () -> InventoryState,
        fetchInventoryFolder: suspend (UUID, Boolean) -> Unit,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): MarketplaceValidationReport = withContext(dispatcher) {
        require(maxDepth >= 1) { "maxDepth must be at least 1, got $maxDepth" }
        currentCoroutineContext().ensureActive()

        var fetchFailures = 0
        suspend fun ensureFolderLoaded(folderId: UUID): Boolean {
            currentCoroutineContext().ensureActive()
            if (folderId in inventoryState().loaded) return true
            return try {
                fetchInventoryFolder(folderId, false)
                currentCoroutineContext().ensureActive()
                folderId in inventoryState().loaded
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fetchFailures++
                false
            }
        }

        val listingLoaded = ensureFolderLoaded(listingFolderId)
        val initialInv = inventoryState()
        val listingFolder = initialInv.folders[listingFolderId]
        if (listingFolder == null) {
            return@withContext MarketplaceValidationReport(
                listingFolderId = listingFolderId,
                listingFolderName = "",
                versionFolderId = versionFolderId,
                versionFolderCount = 0,
                stockFolderId = null,
                stockItemCount = null,
                totalItemCount = 0,
                findings = listOf(
                    MarketplaceValidationFinding(
                        code = MarketplaceValidationCode.LISTING_FOLDER_MISSING,
                        severity = MarketplaceValidationSeverity.ERROR,
                    ),
                ),
            )
        }

        val findings = ArrayList<MarketplaceValidationFinding>()
        if (!listingLoaded) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.FOLDER_FETCH_FAILED,
                severity = MarketplaceValidationSeverity.ERROR,
                count = 1,
            )
        }

        val listingChildren = directChildFolders(initialInv, listingFolderId)
        val topLevelStockFolders = listingChildren.filter { it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK }
        val versionFolders = listingChildren.filter {
            it.typeDefault == ViewerSession.FT_MARKETPLACE_VERSION || it.typeDefault == -1
        }

        if (topLevelStockFolders.isNotEmpty()) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.INVALID_STOCK_FOLDER_PLACEMENT,
                severity = MarketplaceValidationSeverity.ERROR,
                count = topLevelStockFolders.size,
                sampleNames = topLevelStockFolders.map { it.name }.take(MAX_SAMPLE_NAMES),
            )
        }

        if (versionFolders.isEmpty()) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.MISSING_VERSION_FOLDER,
                severity = MarketplaceValidationSeverity.ERROR,
            )
            return@withContext MarketplaceValidationReport(
                listingFolderId = listingFolderId,
                listingFolderName = listingFolder.name,
                versionFolderId = null,
                versionFolderCount = 0,
                stockFolderId = null,
                stockItemCount = null,
                totalItemCount = 0,
                findings = findings,
            )
        }

        val activeVersionFolder = versionFolderId?.let { explicitId ->
            versionFolders.firstOrNull { it.id == explicitId }
        } ?: versionFolders.firstOrNull {
            it.typeDefault == ViewerSession.FT_MARKETPLACE_VERSION
        } ?: versionFolders.first()

        var totalItemCount = 0
        val nonTransferableNames = ArrayList<String>()
        val forbiddenLinkNames = ArrayList<String>()
        val misplacedNoCopyNames = ArrayList<String>()
        val invalidStockPlacementNames = ArrayList<String>()
        var validStockFolderId: UUID? = null
        var stockItemCount: Int? = null
        var maxDepthHit = false
        val visited = HashSet<UUID>()

        suspend fun traverse(
            folderId: UUID,
            depth: Int,
            insideValidStock: Boolean,
        ) {
            currentCoroutineContext().ensureActive()
            if (!visited.add(folderId)) return
            val _ = ensureFolderLoaded(folderId)
            val inv = inventoryState()

            val items = inv.items[folderId].orEmpty()
            for (item in items) {
                if (item.isLink) {
                    forbiddenLinkNames += item.name
                } else {
                    totalItemCount++
                    if (!item.canOwnerTransfer) {
                        nonTransferableNames += item.name
                    }
                    if (!item.canCopy && !insideValidStock) {
                        misplacedNoCopyNames += item.name
                    }
                }
            }
            if (insideValidStock) {
                stockItemCount = (stockItemCount ?: 0) + items.count { !it.isLink }
            }

            val children = directChildFolders(inv, folderId)
            if (children.isEmpty()) return

            if (insideValidStock) {
                // SLM stock folders must contain items directly, not nested subfolders.
                invalidStockPlacementNames += children.map { it.name }
            }

            if (depth >= maxDepth) {
                maxDepthHit = true
                return
            }

            for (child in children) {
                val isStockFolder = child.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK
                val childIsValidStock = if (isStockFolder) {
                    if (depth == 0 && !insideValidStock && validStockFolderId == null) {
                        validStockFolderId = child.id
                        stockItemCount = 0
                        true
                    } else {
                        invalidStockPlacementNames += child.name
                        false
                    }
                } else {
                    false
                }
                traverse(
                    folderId = child.id,
                    depth = depth + 1,
                    insideValidStock = childIsValidStock,
                )
            }
        }

        traverse(
            folderId = activeVersionFolder.id,
            depth = 0,
            insideValidStock = false,
        )

        if (totalItemCount == 0) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.EMPTY_VERSION_FOLDER,
                severity = MarketplaceValidationSeverity.ERROR,
            )
        } else {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.VERSION_FOLDER_READY,
                severity = MarketplaceValidationSeverity.PASS,
                count = versionFolders.size,
                secondaryCount = totalItemCount,
            )
        }

        if (versionFolders.size > 1) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.MULTIPLE_VERSION_FOLDERS,
                severity = MarketplaceValidationSeverity.WARNING,
                count = versionFolders.size,
            )
        }

        if (nonTransferableNames.isNotEmpty()) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.NON_TRANSFERABLE_ITEMS,
                severity = MarketplaceValidationSeverity.ERROR,
                count = nonTransferableNames.size,
                sampleNames = nonTransferableNames.take(MAX_SAMPLE_NAMES),
            )
        } else if (totalItemCount > 0) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.TRANSFER_PERMISSIONS_VALID,
                severity = MarketplaceValidationSeverity.PASS,
                count = totalItemCount,
            )
        }

        if (forbiddenLinkNames.isNotEmpty()) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.FORBIDDEN_INVENTORY_LINKS,
                severity = MarketplaceValidationSeverity.ERROR,
                count = forbiddenLinkNames.size,
                sampleNames = forbiddenLinkNames.take(MAX_SAMPLE_NAMES),
            )
        }

        if (invalidStockPlacementNames.isNotEmpty()) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.INVALID_STOCK_FOLDER_PLACEMENT,
                severity = MarketplaceValidationSeverity.ERROR,
                count = invalidStockPlacementNames.size,
                sampleNames = invalidStockPlacementNames.take(MAX_SAMPLE_NAMES),
            )
        }

        if (misplacedNoCopyNames.isNotEmpty()) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.MISPLACED_NO_COPY_ITEMS,
                severity = MarketplaceValidationSeverity.ERROR,
                count = misplacedNoCopyNames.size,
                sampleNames = misplacedNoCopyNames.take(MAX_SAMPLE_NAMES),
            )
        }

        if (validStockFolderId != null) {
            val count = stockItemCount ?: 0
            if (count == 0) {
                findings += MarketplaceValidationFinding(
                    code = MarketplaceValidationCode.EMPTY_STOCK_FOLDER,
                    severity = MarketplaceValidationSeverity.WARNING,
                )
            } else {
                findings += MarketplaceValidationFinding(
                    code = MarketplaceValidationCode.NO_COPY_STOCK_READY,
                    severity = MarketplaceValidationSeverity.PASS,
                    count = count,
                )
            }
        }

        if (maxDepthHit) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.MAX_DEPTH_EXCEEDED,
                severity = MarketplaceValidationSeverity.WARNING,
                count = maxDepth,
            )
        }

        if (fetchFailures > 0 && listingLoaded) {
            findings += MarketplaceValidationFinding(
                code = MarketplaceValidationCode.FOLDER_FETCH_FAILED,
                severity = MarketplaceValidationSeverity.WARNING,
                count = fetchFailures,
            )
        }

        MarketplaceValidationReport(
            listingFolderId = listingFolderId,
            listingFolderName = listingFolder.name,
            versionFolderId = activeVersionFolder.id,
            versionFolderCount = versionFolders.size,
            stockFolderId = validStockFolderId,
            stockItemCount = stockItemCount,
            totalItemCount = totalItemCount,
            findings = findings,
        )
    }

    private fun directChildFolders(
        inv: InventoryState,
        parentId: UUID,
    ): List<InventoryFolder> = inv.folders.values.filter { it.parentId == parentId }
}
