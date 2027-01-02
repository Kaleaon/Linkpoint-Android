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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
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
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioBulkContentPermissionsSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val _ = composeRule.onNodeWithTag("bulk_content_progress")
            .assertIsDisplayed()
            .assertTextContains("Updating 6 of 9 matching items · 1 skipped", substring = true)
        val _ = composeRule.onNodeWithTag("bulk_content_progress_text", useUnmergedTree = true)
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

    @Test
    fun exposesHeadingsSelectionRolesAndNextOwnerTraversalGroup() {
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
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val headingMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        for (heading in listOf("Scope", "Asset Types", "Permissions", "Next Owner")) {
            val _ = composeRule.onNode(hasText(heading) and headingMatcher).assertExists()
        }

        // Scope group exposes SelectableGroup and RadioButton roles
        val _ = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            .assertExists()
        val radioRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val _ = composeRule.onNodeWithTag("bulk_content_scope_selected_prim").assert(radioRole)
        val _ = composeRule.onNodeWithTag("bulk_content_scope_entire_linkset").assert(radioRole)

        // Asset Types chips expose Checkbox role and ToggleableState
        val checkboxRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        val _ = composeRule.onNodeWithTag("bulk_content_asset_script")
            .assert(checkboxRole)
            .assertIsOn()
        val _ = composeRule.onNodeWithTag("bulk_content_asset_object")
            .performScrollTo()
            .assert(checkboxRole)
            .assertIsOff()
            .performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_asset_object").assertIsOn()

        // Next Owner section groups heading + switches with isTraversalGroup = true
        val _ = composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true) and
                hasAnyChild(hasText("Next Owner") and headingMatcher) and
                hasAnyChild(hasTestTag("bulk_content_perm_next_modify")) and
                hasAnyChild(hasTestTag("bulk_content_perm_next_copy")) and
                hasAnyChild(hasTestTag("bulk_content_perm_next_transfer")),
        ).assertExists()
    }

    @Test
    fun exposesLiveRegionsAndInlineEmptyAssetTypeError() {
        var canMutate by mutableStateOf(true)
        var applying by mutableStateOf(false)
        var progress by mutableStateOf<BulkContentPermissionsProgress?>(null)
        var result by mutableStateOf<BulkContentPermissionsResult?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioBulkContentPermissionsSheet(
                    objectName = "Vendor Booth",
                    totalLinksetPrims = 4,
                    modifiableLinksetPrimCount = 4,
                    canMutate = canMutate,
                    applying = applying,
                    progress = progress,
                    result = result,
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val politeLive = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val assertiveLive = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive)

        // Interactive empty selection shows assertive inline error
        composeRule.onNodeWithTag("bulk_content_asset_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("bulk_content_asset_clear").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("bulk_content_asset_error")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(assertiveLive)
            .assertTextContains("Select at least one asset type to apply permissions.", substring = true)

        // Read-only state hides empty-selection error and marks read-only banner as polite live region
        canMutate = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bulk_content_asset_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("bulk_content_readonly_banner")
            .assertExists()
            .assert(politeLive)

        // Applying state hides empty-selection error and marks progress as polite live region
        canMutate = true
        applying = true
        progress = BulkContentPermissionsProgress(
            processedPrims = 1,
            totalPrims = 4,
            processedItems = 2,
            totalMatchingItems = 5,
            updatedItems = 2,
            skippedItems = 0,
            failedItems = 0,
            fetchingInventories = false,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bulk_content_asset_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("bulk_content_progress")
            .assertIsDisplayed()
            .assert(politeLive)

        // Successful result uses polite live region
        applying = false
        result = BulkContentPermissionsResult(
            traversedPrims = 4,
            skippedPrims = 0,
            updatedItems = 5,
            skippedItems = 0,
            failedItems = 0,
            cancelled = false,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bulk_content_result_summary")
            .assertIsDisplayed()
            .assert(politeLive)

        // Cancelled result without failures uses polite live region
        result = BulkContentPermissionsResult(
            traversedPrims = 2,
            skippedPrims = 0,
            updatedItems = 2,
            skippedItems = 1,
            failedItems = 0,
            cancelled = true,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bulk_content_result_summary")
            .assertIsDisplayed()
            .assert(politeLive)

        // Result with failures uses assertive live region
        result = BulkContentPermissionsResult(
            traversedPrims = 4,
            skippedPrims = 0,
            updatedItems = 3,
            skippedItems = 1,
            failedItems = 1,
            cancelled = false,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bulk_content_result_summary")
            .assertIsDisplayed()
            .assert(assertiveLive)
    }

    @Test
    fun hostEmitsCancelledStatusOnCancelAndSuppressesStatusOnDispose() {
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 777L, fullId = objId)
        val info = ObjectInspectInfo(
            objectId = objId,
            name = "Vendor Booth",
            ownerId = null,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val delegate = OfflineSceneBuildBackend(OfflineBuildStudioState())
        val suspendingBackend = object : BuildMutationBackend by delegate {
            override suspend fun bulkUpdateTaskInventoryPermissions(
                selectedLocalId: Long,
                includeLinkset: Boolean,
                assetTypes: Set<Int>,
                desiredNextOwnerMask: Long,
                shareWithGroup: Boolean,
                allowEveryoneCopy: Boolean,
                onProgress: (BulkContentPermissionsProgress) -> Unit,
                onError: (String) -> Unit,
            ): BulkContentPermissionsResult? {
                onProgress(
                    BulkContentPermissionsProgress(
                        processedPrims = 1,
                        totalPrims = 2,
                        processedItems = 3,
                        totalMatchingItems = 6,
                        updatedItems = 2,
                        skippedItems = 1,
                        failedItems = 0,
                        fetchingInventories = false,
                    ),
                )
                awaitCancellation()
            }
        }
        val statuses = mutableListOf<Pair<String, Boolean>>()
        var showHost by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showHost) {
                    BuildStudioBulkContentPermissionsHost(
                        backend = suspendingBackend,
                        selectedObject = selected,
                        linksetMembers = listOf(selected),
                        inspectInfo = info,
                        propsMap = mapOf(objId to info),
                        canMutate = true,
                        readOnlyMessage = "Read only",
                        onDismiss = {},
                        onStatus = { message, isError -> statuses += message to isError },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Start batch and cancel via Cancel button -> onStatus must receive cancelled summary
        val _ = composeRule.onNodeWithTag("bulk_content_apply").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bulk_content_cancel").performClick()
        composeRule.waitForIdle()

        assertEquals(1, statuses.size)
        assertTrue(
            "Expected cancelled summary in onStatus, got: ${statuses.first().first}",
            statuses.first().first.contains("Cancelled · Updated 2 · Skipped 1 · Failed 0"),
        )
        assertFalse(statuses.first().second)

        // Start batch again and dispose host -> onStatus must NOT emit stale cancellation status
        statuses.clear()
        val _ = composeRule.onNodeWithTag("bulk_content_apply").performClick()
        composeRule.waitForIdle()
        showHost = false
        composeRule.waitForIdle()

        assertTrue(
            "Disposed host must not emit cancellation onStatus, got: $statuses",
            statuses.isEmpty(),
        )
    }

    @Test
    fun portrait320dpAt2xFontScaleReflowsAssetTypesHeaderWithoutOverlapOrClipping() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-port")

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
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("build_bulk_content_permissions_sheet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val headingNode = composeRule.onNode(
            hasText("Asset Types") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
        )
        val titleBounds = headingNode
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val allBounds = composeRule.onNodeWithTag("bulk_content_asset_all")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val clearBounds = composeRule.onNodeWithTag("bulk_content_asset_clear")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "All button must stack beneath Asset Types heading at 320dp (allTop=${allBounds.top}, titleBottom=${titleBounds.bottom})",
            allBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Clear button must stack beneath Asset Types heading at 320dp (clearTop=${clearBounds.top}, titleBottom=${titleBounds.bottom})",
            clearBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "All button must stay within sheet width (allRight=${allBounds.right}, sheetRight=${sheetBounds.right})",
            allBounds.right <= sheetBounds.right + 1.dp,
        )
        assertTrue(
            "Clear button must stay within sheet width (clearRight=${clearBounds.right}, sheetRight=${sheetBounds.right})",
            clearBounds.right <= sheetBounds.right + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("bulk_content_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("bulk_content_apply")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun skippedPrimsWithZeroFailuresShowsWarningSummaryAndAssertiveLiveRegion() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioBulkContentPermissionsSheet(
                    objectName = "Vendor Booth",
                    totalLinksetPrims = 4,
                    modifiableLinksetPrimCount = 2,
                    canMutate = true,
                    applying = false,
                    progress = null,
                    result = BulkContentPermissionsResult(
                        traversedPrims = 2,
                        skippedPrims = 2,
                        updatedItems = 5,
                        skippedItems = 1,
                        failedItems = 0,
                        cancelled = false,
                    ),
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val assertiveLive = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive)
        val _ = composeRule.onNodeWithTag("bulk_content_result_summary")
            .assertIsDisplayed()
            .assert(assertiveLive)
            .assertTextContains("Updated 5 · Skipped 1 · Failed 0 · Skipped prims 2", substring = true)
    }

    @Test
    fun hostExcludesUninspectedPrimsFromModifiableCountAndReportsSkippedPrimsInStatus() {
        val ownerId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val uninspectedChildId = UUID.randomUUID()
        val root = SimObject(localId = 801L, fullId = rootId, parentId = 0L)
        val uninspectedChild = SimObject(localId = 802L, fullId = uninspectedChildId, parentId = 801L)
        val rootInfo = ObjectInspectInfo(
            objectId = rootId,
            name = "Vendor Booth",
            ownerId = ownerId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val delegate = OfflineSceneBuildBackend(OfflineBuildStudioState())
        val liveLikeBackend = object : BuildMutationBackend by delegate {
            override val isLiveSession: Boolean = true
            override val selfId: UUID = ownerId
            override fun inspectInfoFor(localId: Long): ObjectInspectInfo? = if (localId == root.localId) rootInfo else null

            override suspend fun bulkUpdateTaskInventoryPermissions(
                selectedLocalId: Long,
                includeLinkset: Boolean,
                assetTypes: Set<Int>,
                desiredNextOwnerMask: Long,
                shareWithGroup: Boolean,
                allowEveryoneCopy: Boolean,
                onProgress: (BulkContentPermissionsProgress) -> Unit,
                onError: (String) -> Unit,
            ): BulkContentPermissionsResult = BulkContentPermissionsResult(
                traversedPrims = 1,
                skippedPrims = 1,
                updatedItems = 3,
                skippedItems = 0,
                failedItems = 0,
                cancelled = false,
            )
        }
        val statuses = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioBulkContentPermissionsHost(
                    backend = liveLikeBackend,
                    selectedObject = root,
                    linksetMembers = listOf(root, uninspectedChild),
                    inspectInfo = rootInfo,
                    propsMap = mapOf(rootId to rootInfo),
                    canMutate = true,
                    readOnlyMessage = "Read only",
                    onDismiss = {},
                    onStatus = { message, isError -> statuses += message to isError },
                )
            }
        }
        composeRule.waitForIdle()

        // Uninspected child prim must not be counted as modifiable before its properties load
        val _ = composeRule.onNodeWithTag("bulk_content_header_subtitle")
            .assertTextContains("Vendor Booth · 1 modifiable prim", substring = true)

        // Applying and receiving skippedPrims > 0 with failedItems == 0 must report alert status + skipped prims
        val _ = composeRule.onNodeWithTag("bulk_content_apply").performClick()
        composeRule.waitForIdle()

        assertEquals(1, statuses.size)
        assertTrue(
            "Expected skipped prims in onStatus, got: ${statuses.first().first}",
            statuses.first().first.contains("Updated 3 · Skipped 0 · Failed 0 · Skipped prims 1"),
        )
        assertTrue(
            "Skipped prims must flag onStatus as alert/error even when failedItems == 0",
            statuses.first().second,
        )
        val _ = composeRule.onNodeWithTag("bulk_content_result_summary")
            .assertIsDisplayed()
            .assertTextContains("Updated 3 · Skipped 0 · Failed 0 · Skipped prims 1", substring = true)
    }
}
