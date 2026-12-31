package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.WardrobeHygieneReport
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedToolPanel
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
class LcarsDrawerChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun notificationCenterDrawerInLcarsRendersToolPanelSpineHeaderFocusAndActions() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var fullScreenClicks = 0
        var settingsClicks = 0
        var dismissClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(Modifier.fillMaxSize()) {
                    NotificationCenterDrawer(
                        host = host,
                        onDismiss = { dismissClicks++ },
                        onOpenFullScreen = { fullScreenClicks++ },
                        onOpenNotificationSettings = { settingsClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val drawerBounds = composeRule.onNodeWithTag("notification_center_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()

        // In LCARS, ThemedToolPanel(embeddedInSheet = true) renders PanelSpineContainer with
        // LcarsPanelSpine on the leading edge, offsetting tool_panel_chrome_header from the
        // drawer's leading edge by at least LcarsChromeTokens.Default.wideSpineWidth.
        val leadingOffset = headerBounds.left - drawerBounds.left
        assertTrue(
            "Expected LCARS panel spine leading offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )

        // Accessible header focus: LocalPanelHeaderFocusRequester is provided so the header title
        // node inside tool_panel_chrome_header is marked as a heading and focusable.
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("tool_panel_chrome_header")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Focused),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        // Full-screen action works.
        val _ = composeRule.onNodeWithTag("notification_drawer_open_full_screen")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, fullScreenClicks)

        // Settings action via overflow menu works when both actions are present.
        val _ = composeRule.onNodeWithTag("notification_drawer_more_button")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notification_drawer_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_drawer_settings")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, settingsClicks)

        // Close action works.
        val _ = composeRule.onNodeWithTag("notification_drawer_close")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, dismissClicks)
    }

    @Test
    fun notificationCenterDrawerRendersDirectSettingsButtonWhenFullScreenOmitted() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var settingsClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(Modifier.fillMaxSize()) {
                    NotificationCenterDrawer(
                        host = host,
                        onDismiss = {},
                        onOpenFullScreen = null,
                        onOpenNotificationSettings = { settingsClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notification_drawer_settings")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, settingsClicks)
    }

    @Test
    fun placesDrawerModalOverlayUsesLcarsCapWhenDockedAndRectangleWhenFullWidth() {
        var isFullWidth by mutableStateOf(false)
        var capturedFocusRequester: Any? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawerModalOverlay(
                        placesTitle = "Places",
                        isFullWidth = isFullWidth,
                        onDismiss = {},
                    ) {
                        capturedFocusRequester = LocalPanelHeaderFocusRequester.current
                        Text("Places Body", modifier = Modifier.testTag("places_test_body"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull("PlacesDrawerModalOverlay must provide LocalPanelHeaderFocusRequester", capturedFocusRequester)
        val dockedNode = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val dockedModifiers = dockedNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }.joinToString("\n")
        val expectedLcarsShape = CanonicalLayoutPacks.LCARS.startDockedDrawerShape() as RoundedCornerShape
        assertEquals(LcarsChromeTokens.Default.sheetLeadingEdgeShape, expectedLcarsShape)
        assertTrue(
            "Expected docked places_drawer to apply LCARS asymmetric 24dp/10dp cap shape, got:\n$dockedModifiers",
            dockedModifiers.contains(expectedLcarsShape.toString()),
        )

        composeRule.runOnIdle { isFullWidth = true }
        composeRule.waitForIdle()

        val fullWidthNode = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val fullWidthModifiers = fullWidthNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }.joinToString("\n")
        assertTrue(
            "Expected full-width places_drawer to apply RectangleShape, got:\n$fullWidthModifiers",
            fullWidthModifiers.contains(RectangleShape.toString()),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun untitledBottomSheetInLcarsOffsetsContentByPanelSpineOnPhone() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Untitled Sheet",
                ) {
                    Text(
                        text = "Untitled Sheet Body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("untitled_sheet_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("untitled_sheet_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()

        val leadingOffset = bodyBounds.left - sheetBounds.left
        assertTrue(
            "Expected untitled sheet LCARS spine offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun untitledBottomSheetInLcarsOffsetsContentByPanelSpineOnWideTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Untitled Wide Sheet",
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Text(
                        text = "Untitled Wide Body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("untitled_wide_sheet_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_centered_modal", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("untitled_wide_sheet_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()

        val leadingOffset = bodyBounds.left - sheetBounds.left
        assertTrue(
            "Expected wide untitled sheet LCARS spine offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun untitledTrailingSideSheetInLcarsOffsetsContentByPanelSpineOnWideTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Untitled Trailing Sheet",
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                ) {
                    Text(
                        text = "Untitled Trailing Body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("untitled_trailing_sheet_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("untitled_trailing_sheet_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()

        val leadingOffset = bodyBounds.left - sheetBounds.left
        assertTrue(
            "Expected trailing side sheet LCARS spine offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun untitledBottomSheetWithNestedThemedToolPanelRendersSingleSpineOffset() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Nested Detail Sheet",
                ) {
                    ThemedToolPanel(
                        title = "Nested Detail",
                        embeddedInSheet = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Nested Body",
                            modifier = Modifier.testTag("nested_tool_panel_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()

        val leadingOffset = headerBounds.left - sheetBounds.left
        assertTrue(
            "Expected single LCARS spine offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )
        assertTrue(
            "Expected no duplicate stacked LCARS spine (< ${LcarsChromeTokens.Default.wideSpineWidth * 2}), got $leadingOffset",
            leadingOffset < LcarsChromeTokens.Default.wideSpineWidth * 2,
        )
    }

    @Test
    fun wardrobeHygieneDrawerInLcarsRendersPanelSpineAndPreservesTags() {
        var closeClicks = 0
        val report = WardrobeHygieneReport(
            emptyFolders = listOf(
                InventoryFolder(
                    id = UUID.fromString("10000000-0000-4000-8000-000000000091"),
                    parentId = UUID.fromString("00000000-0000-4000-8000-000000000091"),
                    name = "Empty Outfit",
                    typeDefault = -1,
                    version = 1,
                ),
            ),
            isCrawlComplete = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(Modifier.fillMaxSize()) {
                    WardrobeHygieneDrawer(
                        report = report,
                        isConnected = true,
                        isCleaning = false,
                        onClose = { closeClicks++ },
                        onConfirmCleanBrokenLinks = {},
                        onConfirmDeleteEmptyFolders = {},
                        onConfirmCleanAll = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val drawerBounds = composeRule.onNodeWithTag("wardrobe_hygiene_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_issue_badge", useUnmergedTree = true)
            .assertIsDisplayed()

        val leadingOffset = headerBounds.left - drawerBounds.left
        assertTrue(
            "Expected WardrobeHygieneDrawer LCARS spine offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )

        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_close")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun materialEditorDialogInLcarsRendersPanelSpineOnTablet() {
        val materialItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000092"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000092"),
            name = "LCARS Panel Material",
            assetType = InventoryActionLogic.ASSET_MATERIAL,
            invType = 26,
            description = "Test material",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000092"),
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = MaterialEditorDraft(),
                    baselineDraft = MaterialEditorDraft(),
                    onDraftChange = {},
                    readOnlyReason = null,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = emptyMap(),
                    onBrowseTexture = {},
                    onSave = {},
                    onSaveAs = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("material_editor_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("material_editor_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val _ = composeRule.onNodeWithTag("material_editor_title", useUnmergedTree = true)
            .assertIsDisplayed()

        val leadingOffset = contentBounds.left - dialogBounds.left
        assertTrue(
            "Expected MaterialEditorDialog LCARS spine offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun autoReplaceSettingsDialogHostInLcarsRendersPanelSpineOnTablet() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                AutoReplaceSettingsDialogHost(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val frameBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("auto_replace_top_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()

        val leadingOffset = topBarBounds.left - frameBounds.left
        assertTrue(
            "Expected AutoReplaceSettingsDialogHost LCARS spine offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )
    }
}
