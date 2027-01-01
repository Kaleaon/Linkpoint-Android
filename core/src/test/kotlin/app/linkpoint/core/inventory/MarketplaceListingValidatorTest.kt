package app.linkpoint.core.inventory

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class MarketplaceListingValidatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val mktRootId = UUID.fromString("00000000-0000-4000-8000-000000000053")
    private val listingId = UUID.fromString("00000000-0000-4000-8000-000000000100")
    private val versionId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val stockId = UUID.fromString("00000000-0000-4000-8000-000000000102")

    private fun testItem(
        name: String,
        parentId: UUID,
        canCopy: Boolean = true,
        canTransfer: Boolean = true,
        assetType: Int = 6,
    ): InventoryItem {
        var mask = InventoryPermissions.PERM_MODIFY
        if (canCopy) mask = mask or InventoryPermissions.PERM_COPY
        if (canTransfer) mask = mask or InventoryPermissions.PERM_TRANSFER
        return InventoryItem(
            id = UUID.randomUUID(),
            parentId = parentId,
            name = name,
            assetType = assetType,
            invType = assetType,
            description = "",
            assetId = null,
            ownerMask = mask,
        )
    }

    @Test
    fun `validates unlimited copyable listing without errors or warnings`() = runTest {
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingId to InventoryFolder(listingId, mktRootId, "Cyber Jacket", -1, 1),
                versionId to InventoryFolder(versionId, listingId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
            ),
            items = mapOf(
                versionId to listOf(
                    testItem("Jacket Mesh", versionId, canCopy = true, canTransfer = true),
                    testItem("HUD Controller", versionId, canCopy = true, canTransfer = true),
                ),
            ),
            loaded = setOf(rootId, mktRootId, listingId, versionId),
        )

        val report = MarketplaceListingValidator.validate(
            listingFolderId = listingId,
            inventoryState = { state },
            fetchInventoryFolder = { _, _ -> },
        )

        assertFalse(report.hasErrors)
        assertFalse(report.hasWarnings)
        assertTrue(report.canCreateListing)
        assertEquals(2, report.totalItemCount)
        assertNull(report.stockFolderId)
        assertTrue(report.findings.any { it.code == MarketplaceValidationCode.VERSION_FOLDER_READY && it.severity == MarketplaceValidationSeverity.PASS })
        assertTrue(report.findings.any { it.code == MarketplaceValidationCode.TRANSFER_PERMISSIONS_VALID && it.severity == MarketplaceValidationSeverity.PASS })
    }

    @Test
    fun `validates finite no-copy stock listing and reports stock count`() = runTest {
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingId to InventoryFolder(listingId, mktRootId, "Neon Katana", -1, 1),
                versionId to InventoryFolder(versionId, listingId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                stockId to InventoryFolder(stockId, versionId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1),
            ),
            items = mapOf(
                stockId to listOf(
                    testItem("Katana #1", stockId, canCopy = false, canTransfer = true),
                    testItem("Katana #2", stockId, canCopy = false, canTransfer = true),
                ),
            ),
            loaded = setOf(rootId, mktRootId, listingId, versionId, stockId),
        )

        val report = MarketplaceListingValidator.validate(
            listingFolderId = listingId,
            inventoryState = { state },
            fetchInventoryFolder = { _, _ -> },
        )

        assertFalse(report.hasErrors)
        assertFalse(report.hasWarnings)
        assertTrue(report.canCreateListing)
        assertEquals(stockId, report.stockFolderId)
        assertEquals(2, report.stockItemCount)
        assertTrue(report.findings.any { it.code == MarketplaceValidationCode.NO_COPY_STOCK_READY && it.count == 2 })
    }

    @Test
    fun `flags missing version folder as blocking error`() = runTest {
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingId to InventoryFolder(listingId, mktRootId, "Empty Listing", -1, 0),
            ),
            loaded = setOf(rootId, mktRootId, listingId),
        )

        val report = MarketplaceListingValidator.validate(
            listingFolderId = listingId,
            inventoryState = { state },
            fetchInventoryFolder = { _, _ -> },
        )

        assertTrue(report.hasErrors)
        assertFalse(report.canCreateListing)
        assertEquals(0, report.versionFolderCount)
        assertTrue(report.findings.any { it.code == MarketplaceValidationCode.MISSING_VERSION_FOLDER && it.severity == MarketplaceValidationSeverity.ERROR })
    }

    @Test
    fun `flags non-transferable items, forbidden inventory links, and misplaced no-copy items`() = runTest {
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingId to InventoryFolder(listingId, mktRootId, "Broken Pack", -1, 1),
                versionId to InventoryFolder(versionId, listingId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
            ),
            items = mapOf(
                versionId to listOf(
                    testItem("NoTrans Sword", versionId, canCopy = true, canTransfer = false),
                    testItem("NoCopy Dress", versionId, canCopy = false, canTransfer = true),
                    testItem("Shortcut Link", versionId, canCopy = true, canTransfer = true, assetType = 24),
                ),
            ),
            loaded = setOf(rootId, mktRootId, listingId, versionId),
        )

        val report = MarketplaceListingValidator.validate(
            listingFolderId = listingId,
            inventoryState = { state },
            fetchInventoryFolder = { _, _ -> },
        )

        assertTrue(report.hasErrors)
        assertFalse(report.canCreateListing)
        val nonTrans = report.findings.first { it.code == MarketplaceValidationCode.NON_TRANSFERABLE_ITEMS }
        assertEquals(MarketplaceValidationSeverity.ERROR, nonTrans.severity)
        assertEquals(1, nonTrans.count)
        assertEquals(listOf("NoTrans Sword"), nonTrans.sampleNames)

        val misplacedNoCopy = report.findings.first { it.code == MarketplaceValidationCode.MISPLACED_NO_COPY_ITEMS }
        assertEquals(MarketplaceValidationSeverity.ERROR, misplacedNoCopy.severity)
        assertEquals(1, misplacedNoCopy.count)
        assertEquals(listOf("NoCopy Dress"), misplacedNoCopy.sampleNames)

        val links = report.findings.first { it.code == MarketplaceValidationCode.FORBIDDEN_INVENTORY_LINKS }
        assertEquals(MarketplaceValidationSeverity.ERROR, links.severity)
        assertEquals(1, links.count)
        assertEquals(listOf("Shortcut Link"), links.sampleNames)
    }

    @Test
    fun `flags invalid stock folder placement directly under listing folder or nested too deep`() = runTest {
        val nestedDirId = UUID.randomUUID()
        val deepStockId = UUID.randomUUID()
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingId to InventoryFolder(listingId, mktRootId, "Bad Stock Layout", -1, 1),
                versionId to InventoryFolder(versionId, listingId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                nestedDirId to InventoryFolder(nestedDirId, versionId, "Subfolder", -1, 1),
                deepStockId to InventoryFolder(deepStockId, nestedDirId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1),
            ),
            items = mapOf(
                deepStockId to listOf(testItem("Deep Item", deepStockId, canCopy = false, canTransfer = true)),
            ),
            loaded = setOf(rootId, mktRootId, listingId, versionId, nestedDirId, deepStockId),
        )

        val report = MarketplaceListingValidator.validate(
            listingFolderId = listingId,
            inventoryState = { state },
            fetchInventoryFolder = { _, _ -> },
        )

        assertTrue(report.hasErrors)
        assertTrue(report.findings.any { it.code == MarketplaceValidationCode.INVALID_STOCK_FOLDER_PLACEMENT })
        assertTrue(report.findings.any { it.code == MarketplaceValidationCode.MISPLACED_NO_COPY_ITEMS })
    }

    @Test
    fun `fetches unloaded listing, version, and stock folders recursively and respects maxDepth`() = runTest {
        val fetched = mutableListOf<UUID>()
        val sub1 = UUID.randomUUID()
        val sub2 = UUID.randomUUID()
        var currentState = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingId to InventoryFolder(listingId, mktRootId, "Lazy Listing", -1, 1),
            ),
            loaded = setOf(rootId, mktRootId),
        )

        val report = MarketplaceListingValidator.validate(
            listingFolderId = listingId,
            inventoryState = { currentState },
            fetchInventoryFolder = { folderId, _ ->
                fetched += folderId
                currentState = when (folderId) {
                    listingId -> currentState.copy(
                        folders = currentState.folders + (versionId to InventoryFolder(versionId, listingId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1)),
                        loaded = currentState.loaded + listingId,
                    )

                    versionId -> currentState.copy(
                        folders = currentState.folders + (sub1 to InventoryFolder(sub1, versionId, "Level1", -1, 1)),
                        items = currentState.items + (versionId to listOf(testItem("Base Item", versionId))),
                        loaded = currentState.loaded + versionId,
                    )

                    sub1 -> currentState.copy(
                        folders = currentState.folders + (sub2 to InventoryFolder(sub2, sub1, "Level2", -1, 1)),
                        loaded = currentState.loaded + sub1,
                    )

                    else -> currentState.copy(loaded = currentState.loaded + folderId)
                }
            },
            maxDepth = 1,
        )

        assertEquals(listOf(listingId, versionId, sub1), fetched)
        assertFalse(report.hasErrors)
        assertTrue(report.hasWarnings)
        assertTrue(report.findings.any { it.code == MarketplaceValidationCode.MAX_DEPTH_EXCEEDED && it.count == 1 })
    }

    @Test
    fun `rethrows CancellationException during folder fetch`() = runTest {
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingId to InventoryFolder(listingId, mktRootId, "Cancel Listing", -1, 1),
            ),
            loaded = setOf(rootId, mktRootId),
        )

        try {
            val _ = MarketplaceListingValidator.validate(
                listingFolderId = listingId,
                inventoryState = { state },
                fetchInventoryFolder = { _, _ -> throw CancellationException("cancelled") },
            )
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }
    }
}
