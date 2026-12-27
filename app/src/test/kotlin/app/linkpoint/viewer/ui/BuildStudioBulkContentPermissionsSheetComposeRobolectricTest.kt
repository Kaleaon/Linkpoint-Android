package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.BulkContentAssetType
import app.linkpoint.core.model.BulkContentPermissionScope
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildStudioBulkContentPermissionsSheetComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun opensFromBuildStudioPermissionsTabAndBuildStudioContentsTab() {
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 501L, fullId = objId)
        val info = ObjectInspectInfo(
            objectId = objId,
            name = "Vendor Booth",
            ownerId = null,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val script = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Main.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )
        val backend = OfflineSceneBuildBackend(OfflineBuildStudioState())
        var openedFromPerms = false
        var openedFromContents = false
        var showSheet by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioPermissionsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = info,
                        groups = emptyList(),
                        knownNames = emptyMap(),
                        isConnected = true,
                        onOpenBulkContentPermissions = {
                            openedFromPerms = true
                            showSheet = true
                        },
                        onStatus = { _, _ -> },
                    )
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = info,
                        items = listOf(script),
                        loadState = TaskInventoryLoadState.Loaded(listOf(script)),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        onOpenBulkContentPermissions = {
                            openedFromContents = true
                            showSheet = true
                        },
                    )
                }
                if (showSheet) {
                    BuildStudioBulkContentPermissionsSheet(
                        objectName = "Vendor Booth",
                        totalLinksetPrims = 4,
                        modifiableLinksetPrimCount = 4,
                        canMutate = true,
                        applying = false,
                        progress = null,
                        result = null,
                        onApply = {},
                        onCancelApply = {},
                        onDismiss = { showSheet = false },
                    )
                }
            }
        }

        // Open from BuildStudioPermissionsTab
        val _ = composeRule.onNodeWithTag("build_perm_adjust_content_permissions")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(openedFromPerms)
        val _ = composeRule.onNodeWithTag("build_bulk_content_permissions_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_content_close").performClick()

        // Open from BuildStudioContentsTab preflight strip
        val _ = composeRule.onNodeWithTag("contents_preflight_bulk_perms")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(openedFromContents)
        val _ = composeRule.onNodeWithTag("build_bulk_content_permissions_sheet").assertIsDisplayed()
    }

    @Test
    fun enforcesCopyOrTransferFairUseDisablesApplyWhenNoAssetTypeSelectedAndEmitsRequest() {
        var captured: BuildStudioBulkContentPermissionsRequest? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioBulkContentPermissionsSheet(
                    objectName = "Vendor Booth",
                    totalLinksetPrims = 4,
                    modifiableLinksetPrimCount = 4,
                    canMutate = true,
                    applying = false,
                    progress = null,
                    result = null,
                    onApply = { captured = it },
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("build_bulk_content_permissions_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_content_header_subtitle")
            .assertTextContains("Vendor Booth · 4 modifiable prims", substring = true)
        val _ = composeRule.onNodeWithTag("bulk_content_apply").assertHeightIsAtLeast(48.dp).assertIsEnabled()
        val _ = composeRule.onNodeWithTag("bulk_content_cancel").assertHeightIsAtLeast(48.dp)

        // Verify all 11 Firestorm asset-type chips exist
        for (type in BulkContentAssetType.entries) {
            val _ = composeRule.onNodeWithTag("bulk_content_asset_${type.name.lowercase()}").assertExists()
        }

        // Clearing all asset types disables Apply
        val _ = composeRule.onNodeWithTag("bulk_content_asset_clear").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_apply").assertIsNotEnabled()

        // Selecting All re-enables Apply
        val _ = composeRule.onNodeWithTag("bulk_content_asset_all").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_apply").assertIsEnabled()

        // Clear and select only Script + Settings
        val _ = composeRule.onNodeWithTag("bulk_content_asset_clear").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_asset_script").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_asset_settings").performScrollTo().performClick()

        // Toggle scope to Selected Prim and back to Entire Linkset
        val _ = composeRule.onNodeWithTag("bulk_content_scope_selected_prim").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_scope_entire_linkset").performScrollTo().performClick()

        // Default Next Owner is Copy=ON, Transfer=OFF. Turning Copy OFF must automatically turn Transfer ON.
        val _ = composeRule.onNodeWithTag("bulk_content_perm_next_copy").performScrollTo().assertIsOn().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_perm_next_copy").assertIsOff()
        val _ = composeRule.onNodeWithTag("bulk_content_perm_next_transfer").performScrollTo().assertIsOn()

        // Enable Share with group and Allow anyone to copy
        val _ = composeRule.onNodeWithTag("bulk_content_perm_group_share").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_perm_everyone_copy").performScrollTo().performClick()

        val _ = composeRule.onNodeWithTag("bulk_content_apply").performClick()

        val req = captured
        assertNotNull("Apply must emit BuildStudioBulkContentPermissionsRequest", req)
        assertEquals(BulkContentPermissionScope.ENTIRE_LINKSET, req!!.scope)
        assertEquals(setOf(BulkContentAssetType.SCRIPT, BulkContentAssetType.SETTINGS), req.assetTypes)
        assertTrue(req.shareWithGroup)
        assertTrue(req.allowEveryoneCopy)
        assertEquals(ObjectPermissionsLogic.PERM_TRANSFER, req.nextOwnerMask)
    }

    @Test
    fun displaysReadOnlyStateLiveProgressCancelAndFinalCountsSummary() {
        var canMutate by mutableStateOf(false)
        var applying by mutableStateOf(false)
        var progress by mutableStateOf<BulkContentPermissionsProgress?>(null)
        var result by mutableStateOf<BulkContentPermissionsResult?>(null)
        var cancelCalled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioBulkContentPermissionsSheet(
                    objectName = "Vendor Booth",
                    totalLinksetPrims = 4,
                    modifiableLinksetPrimCount = 0,
                    canMutate = canMutate,
                    applying = applying,
                    progress = progress,
                    result = result,
                    onApply = {},
                    onCancelApply = { cancelCalled = true },
                    onDismiss = {},
                )
            }
        }

        // Read-only state disables Apply and shows read-only banner
        val _ = composeRule.onNodeWithTag("bulk_content_readonly_banner").assertExists()
        val _ = composeRule.onNodeWithTag("bulk_content_apply").assertIsNotEnabled()

        // Transition to active progress state
        canMutate = true
        applying = true
        progress = BulkContentPermissionsProgress(
            processedPrims = 4,
            totalPrims = 4,
            processedItems = 6,
            totalMatchingItems = 9,
            updatedItems = 5,
            skippedItems = 1,
            failedItems = 0,
            fetchingInventories = false,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bulk_content_progress").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_content_progress_text")
            .assertTextContains("Updating 6 of 9 matching items · 1 skipped", substring = true)
        val _ = composeRule.onNodeWithTag("bulk_content_apply").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("bulk_content_cancel").assertIsEnabled().performClick()
        assertTrue("Cancel while applying must call onCancelApply", cancelCalled)

        // Transition to final summary state
        applying = false
        result = BulkContentPermissionsResult(
            traversedPrims = 4,
            skippedPrims = 1,
            updatedItems = 7,
            skippedItems = 2,
            failedItems = 1,
            cancelled = false,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bulk_content_result_summary")
            .assertIsDisplayed()
            .assertTextContains("Updated 7 · Skipped 2 · Failed 1", substring = true)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscape2xFontScaleUnpinsChromeAndKeepsSwitchesAndFooterReachable() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    BuildStudioBulkContentPermissionsSheet(
                        objectName = "Vendor Booth",
                        totalLinksetPrims = 4,
                        modifiableLinksetPrimCount = 4,
                        canMutate = true,
                        applying = false,
                        progress = null,
                        result = null,
                        onApply = {},
                        onCancelApply = {},
                        onDismiss = {},
                        modifier = Modifier.heightIn(max = 260.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_bulk_content_permissions_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_content_header_subtitle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_content_perm_next_copy").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_content_cancel")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("bulk_content_apply")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun closeButtonIsDisabledWhileApplying() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioBulkContentPermissionsSheet(
                    objectName = "Vendor Booth",
                    totalLinksetPrims = 4,
                    modifiableLinksetPrimCount = 4,
                    canMutate = true,
                    applying = true,
                    progress = null,
                    result = null,
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bulk_content_close").assertIsNotEnabled()
    }
}
