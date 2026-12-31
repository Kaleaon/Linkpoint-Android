package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.BodyShapeStudioSheet
import app.linkpoint.viewer.ui.BuildStudioSheet
import app.linkpoint.viewer.ui.EepEditorDialog
import app.linkpoint.viewer.ui.LayoutInvariantChecker
import app.linkpoint.viewer.ui.OutfitLookbookSheet
import app.linkpoint.viewer.ui.PhototoolsDrawer
import app.linkpoint.viewer.ui.PoserDrawer
import app.linkpoint.viewer.ui.QuickPrefsDrawer
import app.linkpoint.viewer.ui.WorldAoDrawer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose tests for [ThemedToolPanelCollapseButton] and the world tool
 * panels that delegate to it, verifying preserved test tags, >= 48dp touch targets, localized
 * expand/collapse content descriptions, and toggle callbacks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedToolPanelCollapseButtonRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun collapseButtonTogglesPanelBodyTouchTargetAndContentDescription() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapseLabel = app.getString(R.string.world_tool_dock_collapse)
        val expandLabel = app.getString(R.string.world_tool_dock_expand)
        val expandedState = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedState = app.getString(UiComponentsR.string.a11y_state_collapsed)
        var collapsed by mutableStateOf(false)
        var toggleCount = 0
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    ThemedToolPanel(
                        title = "Sample Tool",
                        showBody = !collapsed,
                        headerActions = {
                            ThemedToolPanelCollapseButton(
                                collapsed = collapsed,
                                onToggle = {
                                    toggleCount++
                                    collapsed = !collapsed
                                },
                                testTag = "sample_collapse_toggle",
                            )
                        },
                    ) {
                        Text(
                            text = "Tool body",
                            modifier = Modifier.testTag("sample_panel_body"),
                        )
                    }
                }
            }
        }

        val toggleButton = composeRule.onNodeWithTag("sample_collapse_toggle")
        val _ = toggleButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals(collapseLabel)
        assertEquals(
            expandedState,
            toggleButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = composeRule.onNodeWithTag("sample_panel_body").assertIsDisplayed()

        val _ = toggleButton.performClick()
        composeRule.waitForIdle()

        assertEquals(1, toggleCount)
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)
        val _ = toggleButton.assertContentDescriptionEquals(expandLabel)
        assertEquals(
            collapsedState,
            toggleButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        composeRule.onNodeWithTag("sample_panel_body").assertDoesNotExist()

        captured.clear()
        val _ = toggleButton.performClick()
        composeRule.waitForIdle()

        assertEquals(2, toggleCount)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)
        val _ = toggleButton.assertContentDescriptionEquals(collapseLabel)
        assertEquals(
            expandedState,
            toggleButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = composeRule.onNodeWithTag("sample_panel_body").assertIsDisplayed()
    }

    @Test
    fun collapseButtonSuppressesAudioWhenPlayInteractionSoundIsFalse() {
        var collapsed by mutableStateOf(false)
        var toggleCount = 0
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    ThemedToolPanelCollapseButton(
                        collapsed = collapsed,
                        onToggle = {
                            toggleCount++
                            collapsed = !collapsed
                        },
                        testTag = "silent_collapse_toggle",
                        playInteractionSound = false,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("silent_collapse_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggleCount)
        assertEquals(emptyList<UiInteractionSound>(), captured)
    }

    @Test
    fun buildStudioSheetPreservesCollapseButtonTagTouchTargetAndToggle() {
        assertPanelCollapseContract(tag = "build_studio_collapse_toggle") { app, collapsed, onToggle ->
            BuildStudioSheet(
                host = app.host,
                selectedObject = null,
                onClose = {},
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    @Test
    fun quickPrefsDrawerPreservesCollapseButtonTagTouchTargetAndToggle() {
        assertPanelCollapseContract(tag = "quick_prefs_collapse_toggle") { app, collapsed, onToggle ->
            QuickPrefsDrawer(
                host = app.host,
                onClose = {},
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    @Test
    fun poserDrawerPreservesCollapseButtonTagTouchTargetAndToggle() {
        assertPanelCollapseContract(tag = "poser_collapse_toggle") { app, collapsed, onToggle ->
            PoserDrawer(
                host = app.host,
                onClose = {},
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    @Test
    fun phototoolsDrawerPreservesCollapseButtonTagTouchTargetAndToggle() {
        assertPanelCollapseContract(tag = "phototools_collapse_toggle") { app, collapsed, onToggle ->
            PhototoolsDrawer(
                host = app.host,
                cameraRig = null,
                onClose = {},
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    @Test
    fun worldAoDrawerPreservesCollapseButtonTagTouchTargetAndToggle() {
        assertPanelCollapseContract(tag = "ao_collapse_toggle") { app, collapsed, onToggle ->
            WorldAoDrawer(
                host = app.host,
                onClose = {},
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    @Test
    fun bodyShapeStudioSheetPreservesCollapseButtonTagStateAndToggle() {
        assertPanelCollapseContract(
            tag = "shape_sheet_toggle",
            expandLabelRes = UiComponentsR.string.settings_outfits_appearance_expand_sheet,
            collapseLabelRes = UiComponentsR.string.settings_outfits_appearance_collapse_sheet,
        ) { app, collapsed, onToggle ->
            BodyShapeStudioSheet(
                host = app.host,
                onClose = {},
                embeddedInSheet = true,
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    @Test
    fun eepEditorDialogPreservesCollapseButtonTagStateAndToggle() {
        assertPanelCollapseContract(
            tag = "eep_peek_toggle",
            expandLabelRes = WorldToolsR.string.world_eep_editor_peek_expand,
            collapseLabelRes = WorldToolsR.string.world_eep_editor_peek_collapse,
        ) { app, collapsed, onToggle ->
            EepEditorDialog(
                host = app.host,
                onDismiss = {},
                embeddedInSheet = true,
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    @Test
    fun outfitLookbookSheetPreservesCollapseButtonTagStateAndToggle() {
        assertPanelCollapseContract(tag = "outfit_lookbook_collapse_toggle") { app, collapsed, onToggle ->
            OutfitLookbookSheet(
                host = app.host,
                onClose = {},
                embeddedInSheet = true,
                collapsedOverride = collapsed,
                onToggleCollapsedOverride = onToggle,
            )
        }
    }

    private fun assertPanelCollapseContract(
        tag: String,
        expandLabelRes: Int = R.string.world_tool_dock_expand,
        collapseLabelRes: Int = R.string.world_tool_dock_collapse,
        content: @androidx.compose.runtime.Composable (
            app: TestLinkpointApp,
            collapsed: Boolean,
            onToggle: () -> Unit,
        ) -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapseLabel = app.getString(collapseLabelRes)
        val expandLabel = app.getString(expandLabelRes)
        val expandedState = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedState = app.getString(UiComponentsR.string.a11y_state_collapsed)
        var collapsed by mutableStateOf(false)
        var toggleCount = 0
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    content(app, collapsed) {
                        toggleCount++
                        collapsed = !collapsed
                    }
                }
            }
        }

        val toggleButton = composeRule.onNodeWithTag(tag)
        val _ = toggleButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals(collapseLabel)
        assertEquals(
            expandedState,
            toggleButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        captured.clear()
        val _ = toggleButton.performClick()
        composeRule.waitForIdle()

        assertEquals(1, toggleCount)
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)
        val _ = toggleButton.assertContentDescriptionEquals(expandLabel)
        assertEquals(
            collapsedState,
            toggleButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        captured.clear()
        val _ = toggleButton.performClick()
        composeRule.waitForIdle()

        assertEquals(2, toggleCount)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)
        val _ = toggleButton.assertContentDescriptionEquals(collapseLabel)
        assertEquals(
            expandedState,
            toggleButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun narrowPanelHeaderBelow360dpReflowsActionsToSecondRowWithoutMidWordWrap() {
        var actionClicks = 0
        var headerToggles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    ThemedToolPanel(
                        title = "Places",
                        subtitle = "2 Favorites · 2 Landmarks",
                        onClose = {},
                        closeTestTag = "narrow_panel_close",
                        collapsible = true,
                        expanded = true,
                        onToggleExpanded = { headerToggles++ },
                        collapseToggleTestTag = "narrow_panel_header_toggle",
                        headerActions = {
                            ThemedIconButton(
                                onClick = { actionClicks++ },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("narrow_action_add"),
                            ) {
                                Icon(Icons.Filled.AddLocationAlt, contentDescription = "Add")
                            }
                            ThemedIconButton(
                                onClick = {},
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("narrow_action_qr"),
                            ) {
                                Icon(Icons.Filled.QrCode2, contentDescription = "QR")
                            }
                            ThemedToolPanelCollapseButton(
                                collapsed = false,
                                onToggle = {},
                                testTag = "narrow_action_collapse",
                            )
                        },
                    ) {
                        Text("Panel body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithText("Places", useUnmergedTree = true)
        val subtitleNode = composeRule.onNodeWithText("2 Favorites · 2 Landmarks", useUnmergedTree = true)
        val closeBounds = composeRule.onNodeWithTag("narrow_panel_close", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val addActionBounds = composeRule.onNodeWithTag("narrow_action_add")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("narrow_action_qr")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("narrow_action_collapse")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        assertTrue(
            "Expected headerActions on second row below close button at 320dp " +
                "(closeBottom=${closeBounds.bottom}, actionTop=${addActionBounds.top})",
            addActionBounds.top >= closeBounds.bottom - 1.dp,
        )

        for (labelNode in listOf(titleNode, subtitleNode)) {
            val results = mutableListOf<TextLayoutResult>()
            val action = labelNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue("Expected GetTextLayoutResult action on header text", action?.invoke(results) == true)
            for (layout in results) {
                assertNull(
                    "Expected no mid-word wrap in '${layout.layoutInput.text.text}' at 320dp",
                    LayoutInvariantChecker.findMidWordWrapToken(layout),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("narrow_action_add").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected header action click to fire", 1, actionClicks)
        assertEquals("Tapping headerActions must not toggle collapsible header row", 0, headerToggles)
    }

    @Test
    fun standardPanelHeaderAt380dpKeepsActionsInlineWithCloseButton() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(380.dp)) {
                    ThemedToolPanel(
                        title = "Places",
                        subtitle = "2 Favorites · 2 Landmarks",
                        onClose = {},
                        closeTestTag = "wide_panel_close",
                        headerActions = {
                            ThemedToolPanelCollapseButton(
                                collapsed = false,
                                onToggle = {},
                                testTag = "wide_action_collapse",
                            )
                        },
                    ) {
                        Text("Panel body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithTag("wide_panel_close", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val actionBounds = composeRule.onNodeWithTag("wide_action_collapse")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected headerActions inline with close button at 380dp " +
                "(close=$closeBounds, action=$actionBounds)",
            actionBounds.top < closeBounds.bottom && closeBounds.top < actionBounds.bottom,
        )
    }
}
