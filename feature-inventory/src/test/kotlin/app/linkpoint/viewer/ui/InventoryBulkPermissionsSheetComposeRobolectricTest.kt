package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class InventoryBulkPermissionsSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleItem(
        name: String,
        assetType: Int,
        invType: Int = assetType,
    ): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = UUID.randomUUID(),
        name = name,
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = UUID.randomUUID(),
    )

    @Test
    fun assetTypeFilterAndNextOwnerCopyOrTransferInvariantWorkAndEmitFilteredApplyRequest() {
        val coat = sampleItem("Autumn Coat", InventoryActionLogic.ASSET_CLOTHING, invType = 18)
        val box = sampleItem("Gift Box", InventoryActionLogic.ASSET_OBJECT, invType = 6)
        val script = sampleItem("HUD Script", InventoryActionLogic.ASSET_SCRIPT, invType = 10)
        val resolution = BulkPermissionsResolution(
            selectedFolderCount = 2,
            eligibleFolderIds = listOf(UUID.randomUUID(), UUID.randomUUID()),
            editableItems = listOf(coat, box, script),
            skippedReadOnlyCount = 1,
            hasUnloadedSubtree = false,
        )

        var capturedRequest: BulkPermissionsApplyRequest? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryBulkPermissionsSheet(
                    resolution = resolution,
                    loadingSubtrees = false,
                    subtreeLoadError = null,
                    applying = false,
                    applyProgress = null,
                    onApply = { capturedRequest = it },
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }

        // Verify sheet summary, minimum 48dp touch targets, and initial "Apply to 3 items"
        composeRule.onNodeWithTag("inventory_bulk_permissions_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_bulk_permissions_summary")
            .assertTextContains("2 folders, 4 items found", substring = true)
            .assertTextContains("1 read-only skipped", substring = true)
        composeRule.onNodeWithTag("inventory_bulk_perms_chip_all").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_bulk_permissions_cancel").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_bulk_permissions_apply")
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .assertTextContains("Apply to 3 items", substring = true)

        // Filter to Clothing + Objects (2 items)
        composeRule.onNodeWithTag("inventory_bulk_perms_chip_clothing").performScrollTo().performClick()
        composeRule.onNodeWithTag("inventory_bulk_perms_chip_objects").performScrollTo().performClick()
        composeRule.onNodeWithTag("inventory_bulk_permissions_apply")
            .assertTextContains("Apply to 2 items", substring = true)

        // Initial Next Owner is Copy=ON, Modify=ON, Transfer=OFF.
        // Turning Copy OFF must automatically turn Transfer ON to satisfy Copy-or-Transfer invariant.
        composeRule.onNodeWithTag("inventory_bulk_perms_next_copy").performScrollTo().assertIsOn().performClick()
        composeRule.onNodeWithTag("inventory_bulk_perms_next_copy").assertIsOff()
        composeRule.onNodeWithTag("inventory_bulk_perms_next_transfer").performScrollTo().assertIsOn()

        // Enable Share with Group
        composeRule.onNodeWithTag("inventory_bulk_perms_group_copy").performScrollTo().assertIsOff().performClick()
        composeRule.onNodeWithTag("inventory_bulk_perms_group_copy").assertIsOn()

        // Tap Apply and verify filtered IDs + masks
        composeRule.onNodeWithTag("inventory_bulk_permissions_apply").performClick()

        val req = capturedRequest
        assertNotNull("Apply must emit BulkPermissionsApplyRequest", req)
        assertEquals(listOf(coat.id, box.id), req!!.itemIds)
        assertEquals(InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER, req.nextOwnerMask)
        assertEquals(InventoryPermissions.PERM_COPY, req.groupMask)
        assertEquals(0L, req.everyoneMask)
        assertEquals(InventoryPermissions.PERM_COPY, req.groupEditableBits)
        assertEquals(InventoryPermissions.PERM_COPY, req.everyoneEditableBits)
    }

    @Test
    fun loadingAndApplyingStatesDisplayProgressAndSupportCancel() {
        val coat = sampleItem("Autumn Coat", InventoryActionLogic.ASSET_CLOTHING, invType = 18)
        val resolution = BulkPermissionsResolution(
            selectedFolderCount = 1,
            eligibleFolderIds = listOf(UUID.randomUUID()),
            editableItems = listOf(coat),
            skippedReadOnlyCount = 0,
            hasUnloadedSubtree = false,
        )
        var cancelApplyCalled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryBulkPermissionsSheet(
                    resolution = resolution,
                    loadingSubtrees = false,
                    subtreeLoadError = null,
                    applying = true,
                    applyProgress = 3 to 10,
                    onApply = {},
                    onCancelApply = { cancelApplyCalled = true },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("inventory_bulk_permissions_progress").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_bulk_permissions_apply").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_bulk_permissions_cancel").assertIsEnabled().performClick()

        assertTrue("Tapping Cancel while applying must invoke onCancelApply", cancelApplyCalled)
    }

    @Test
    fun applyStaysDisabledWhenSubtreeLoadErrorIsPresent() {
        val coat = sampleItem("Autumn Coat", InventoryActionLogic.ASSET_CLOTHING, invType = 18)
        val resolution = BulkPermissionsResolution(
            selectedFolderCount = 1,
            eligibleFolderIds = listOf(UUID.randomUUID()),
            editableItems = listOf(coat),
            skippedReadOnlyCount = 0,
            hasUnloadedSubtree = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryBulkPermissionsSheet(
                    resolution = resolution,
                    loadingSubtrees = false,
                    subtreeLoadError = "Could not load all subfolders.",
                    applying = false,
                    applyProgress = null,
                    onRetrySubtreeLoad = {},
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("inventory_bulk_permissions_subtree_error").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_bulk_permissions_retry").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_bulk_permissions_apply").assertIsNotEnabled()
    }

    @Test
    fun applyStaysDisabledWhenResolutionHasUnloadedSubtree() {
        val coat = sampleItem("Autumn Coat", InventoryActionLogic.ASSET_CLOTHING, invType = 18)
        val resolution = BulkPermissionsResolution(
            selectedFolderCount = 1,
            eligibleFolderIds = listOf(UUID.randomUUID()),
            editableItems = listOf(coat),
            skippedReadOnlyCount = 0,
            hasUnloadedSubtree = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryBulkPermissionsSheet(
                    resolution = resolution,
                    loadingSubtrees = false,
                    subtreeLoadError = null,
                    applying = false,
                    applyProgress = null,
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("inventory_bulk_permissions_apply").assertIsNotEnabled()
    }
}
