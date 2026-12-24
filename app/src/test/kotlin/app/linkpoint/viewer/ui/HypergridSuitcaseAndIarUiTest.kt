package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import app.linkpoint.viewer.LocalGridServerNotRunningException
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    fun hypergridHopWarningCardShowsUnresolvedLinkStatusWithoutCopyButton() {
        val suitcaseId = UUID.randomUUID()
        val unresolvedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Unloaded Travel Coat",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val audit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = listOf(
                HypergridAuditFinding(
                    cofEntry = unresolvedLink,
                    resolvedItem = unresolvedLink,
                    issues = setOf(HypergridAuditIssue.UNRESOLVED_LINK),
                    canCopyToSuitcase = false,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HypergridHopWarningCard(
                    audit = audit,
                    copyingToSuitcase = false,
                    suitcaseCopyNotice = null,
                    onCopyEligibleToSuitcase = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("hypergrid_hop_warning_card").assertExists()
        val _ = composeRule.onNodeWithText("Unloaded Travel Coat").assertExists()
        val _ = composeRule.onNodeWithText("Unresolved outfit link (target not loaded)").assertExists()
        composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_button").assertDoesNotExist()
    }

    @Test
    fun hypergridHopWarningCardDisablesRetriesWhileRunningAndUpdatesAfterRemediation() {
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
        val initialAudit = HypergridOutfitAuditResult(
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
        val clearedAudit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = emptyList(),
        )
        val auditState = androidx.compose.runtime.mutableStateOf(initialAudit)
        val runningState = androidx.compose.runtime.mutableStateOf(true)
        val noticeState = androidx.compose.runtime.mutableStateOf<String?>(null)
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val audit = auditState.value
                if (audit.hasWarnings) {
                    HypergridHopWarningCard(
                        audit = audit,
                        copyingToSuitcase = runningState.value,
                        suitcaseCopyNotice = noticeState.value,
                        onCopyEligibleToSuitcase = { clicks++ },
                    )
                }
            }
        }

        // Disabled while running -> click does not fire callback.
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_button").performClick()
        assertEquals(0, clicks)

        // Partial notice renders when remediation reports failures.
        runningState.value = false
        noticeState.value = "Moved 1 to My Suitcase; 1 failed or locked"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_notice").assertExists()
        val _ = composeRule.onNodeWithText("Moved 1 to My Suitcase; 1 failed or locked").assertExists()

        // Warning card clears when audit has no more findings.
        auditState.value = clearedAudit
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hypergrid_hop_warning_card").assertDoesNotExist()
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

    @Test
    fun offlineGridIarPanelDisablesImportAndShowsNoticeWhenServerStopped() {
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
        var imported = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanelContent(
                    inspectedFileName = "creator-kit.iar",
                    inspectedIar = parsed,
                    selectedFolderIds = setOf(folderId),
                    iarWorking = false,
                    iarNotice = null,
                    serverRunning = false,
                    onToggleFolder = {},
                    onInspectIarClick = {},
                    onImportSelectedClick = { imported = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_grid_iar_server_required_notice").assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").performClick()
        assertFalse(imported)
    }

    @Test
    fun offlineGridIarPanelShowsServerRequiredNoticeForNonHostingStatuses() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanel(localStatus = LocalGridStatus.Starting)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_grid_iar_server_required_notice").assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
    }

    @Test
    fun offlineGridIarPanelHidesServerRequiredNoticeWhenHosting() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanel(
                    localStatus = LocalGridStatus.Hosting(
                        loginUrl = "http://127.0.0.1:19000/login",
                        shareable = false,
                        inviteCode = null,
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("offline_grid_iar_server_required_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
    }

    @Test
    fun formatIarImportErrorMapsServerNotRunningExceptionToLocalizedMessage() {
        val context = RuntimeEnvironment.getApplication()
        val expectedDetail = context.getString(R.string.offline_grid_iar_server_required)
        val expectedMessage = context.getString(R.string.offline_grid_iar_import_failed, expectedDetail)

        assertEquals(
            expectedMessage,
            formatIarImportError(context, LocalGridServerNotRunningException()),
        )
        assertEquals(
            expectedMessage,
            formatIarImportError(context, RuntimeException("wrapper", LocalGridServerNotRunningException())),
        )
    }
}
