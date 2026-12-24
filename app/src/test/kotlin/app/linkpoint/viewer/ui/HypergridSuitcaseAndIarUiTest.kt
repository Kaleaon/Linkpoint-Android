package app.linkpoint.viewer.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.HypergridAuditFinding
import app.linkpoint.core.model.HypergridAuditIssue
import app.linkpoint.core.model.HypergridOutfitAuditResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.sim.IarArchiveFolder
import app.linkpoint.core.sim.IarArchiveItem
import app.linkpoint.core.sim.IarInspectResult
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class HypergridSuitcaseAndIarUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun folderRowShowsSuitcaseBadgeOnOpenSimAndHidesOnSecondLife() {
        val rootId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val suitcase = InventoryFolder(
            id = suitcaseId,
            parentId = rootId,
            name = "My Suitcase",
            typeDefault = ViewerSession.FT_SUITCASE,
            version = 1,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                suitcaseId to suitcase,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FolderRow(
                    folder = suitcase,
                    inv = inv,
                    showLocation = false,
                    isOpenSimGrid = true,
                    onOpen = {},
                    onOpenActions = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag(
            "inventory_suitcase_badge_$suitcaseId",
            useUnmergedTree = true,
        ).assertExists()
    }

    @Test
    fun folderRowHidesSuitcaseBadgeOnSecondLifeGrid() {
        val rootId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val suitcase = InventoryFolder(
            id = suitcaseId,
            parentId = rootId,
            name = "My Suitcase",
            typeDefault = ViewerSession.FT_SUITCASE,
            version = 1,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                suitcaseId to suitcase,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FolderRow(
                    folder = suitcase,
                    inv = inv,
                    showLocation = false,
                    isOpenSimGrid = false,
                    onOpen = {},
                    onOpenActions = {},
                )
            }
        }

        composeRule.onNodeWithTag(
            "inventory_suitcase_badge_$suitcaseId",
            useUnmergedTree = true,
        ).assertDoesNotExist()
    }

    @Test
    fun hypergridHopWarningCardDisplaysFlaggedItemsAndInvokesCopyEligible() {
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val audit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = listOf(
                HypergridAuditFinding(
                    cofEntry = item,
                    resolvedItem = item,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                ),
            ),
        )
        var copyClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HypergridHopWarningCard(
                    audit = audit,
                    copyingToSuitcase = false,
                    suitcaseCopyNotice = null,
                    onCopyEligibleToSuitcase = { copyClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("hypergrid_hop_warning_card").assertExists()
        val _ = composeRule.onNodeWithText("Exportable Boots").assertExists()
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_button").performClick()
        assertEquals(1, copyClicks)
    }

    @Test
    fun offlineGridIarPanelRendersFoldersAndInvokesImport() {
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = rootId, name = "Travel Outfits", path = "inventory/Travel Outfits"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "Space Coat", assetType = 5),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        var toggledId: UUID? = null
        var imported = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanelContent(
                    inspectedFileName = "creator-kit.iar",
                    inspectedIar = parsed,
                    selectedFolderIds = setOf(folderId),
                    iarWorking = false,
                    iarNotice = null,
                    onToggleFolder = { toggledId = it },
                    onInspectIarClick = {},
                    onImportSelectedClick = { imported = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertExists()
        val _ = composeRule.onNodeWithText("Travel Outfits").assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_folder_$folderId").performClick()
        assertEquals(folderId, toggledId)
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").performClick()
        assertTrue(imported)
    }
}
