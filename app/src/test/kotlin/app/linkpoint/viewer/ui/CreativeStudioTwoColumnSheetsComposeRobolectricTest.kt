package app.linkpoint.viewer.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class CreativeStudioTwoColumnSheetsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun mountAppearanceSheet(widthDp: Float, heightDp: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = widthDp, heightDp = heightDp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    AppearanceBottomSheet(host = app.host, onDismiss = {})
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun appearanceSheetAt840dpUsesTwoColumnsAndPinsLivePreviewAcrossTabs() {
        mountAppearanceSheet(widthDp = 840f, heightDp = 768f)

        // CUSTOMIZE tab stays aligned with twoColumn == true
        val _ = composeRule.onNodeWithTag("theme_studio_two_column_layout").assertIsDisplayed()

        // PALETTES tab renders side-by-side panes and keeps preview pinned while scrolling pack list
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_palettes_two_column_layout").assertIsDisplayed()
        val previewBoundsBefore = composeRule.onNodeWithTag("appearance_palettes_preview_pane").getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("appearance_palettes_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected palettes preview pane left of list pane, got preview=$previewBoundsBefore list=$listBounds",
            previewBoundsBefore.right <= listBounds.left + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("colour_presets_expand_all_toggle"))
        composeRule.waitForIdle()
        val previewBoundsAfter = composeRule.onNodeWithTag("appearance_palettes_preview_pane").getUnclippedBoundsInRoot()
        assertEquals(previewBoundsBefore.top.value, previewBoundsAfter.top.value, 1f)

        // LAYOUTS tab renders side-by-side panes with pinned preview
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_layouts_two_column_layout").assertIsDisplayed()
        val layoutsPreviewBounds = composeRule.onNodeWithTag("appearance_layouts_preview_pane").getUnclippedBoundsInRoot()
        val layoutsListBounds = composeRule.onNodeWithTag("appearance_layouts_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected layouts preview pane left of list pane, got preview=$layoutsPreviewBounds list=$layoutsListBounds",
            layoutsPreviewBounds.right <= layoutsListBounds.left + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun appearanceSheetAt1024dpUsesTwoColumnsAcrossFullCenteredModal() {
        mountAppearanceSheet(widthDp = 1024f, heightDp = 768f)

        val _ = composeRule.onNodeWithTag("theme_studio_two_column_layout").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val twoColBounds = composeRule.onNodeWithTag("appearance_palettes_two_column_layout").getUnclippedBoundsInRoot()
        assertTrue("Expected 1024dp palettes two-column workspace >= 760dp, got ${twoColBounds.width}", twoColBounds.width >= 760.dp)

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val layoutsBounds = composeRule.onNodeWithTag("appearance_layouts_two_column_layout").getUnclippedBoundsInRoot()
        assertTrue("Expected 1024dp layouts two-column workspace >= 760dp, got ${layoutsBounds.width}", layoutsBounds.width >= 760.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun appearanceSheetAt412dpStaysSingleColumn() {
        mountAppearanceSheet(widthDp = 412f, heightDp = 915f)
        composeRule.onNodeWithTag("theme_studio_two_column_layout").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_palettes_two_column_layout").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("appearance_palettes_list").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_layouts_two_column_layout").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("appearance_layouts_list").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun appearanceSheetAt720dpStaysSingleColumn() {
        mountAppearanceSheet(widthDp = 720f, heightDp = 900f)
        composeRule.onNodeWithTag("theme_studio_two_column_layout").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_palettes_two_column_layout").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_layouts_two_column_layout").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun routineBuilderSheetAt840dpRendersSideBySideAcrossFullWidth() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 840f, heightDp = 768f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RoutineBuilderSheet(
                        initialRoutine = BuiltInRoutines.ALL.first(),
                        availableAoSetNames = listOf("Default AO"),
                        availableOutfits = emptyList(),
                        availableLandmarks = emptyList(),
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val twoColBounds = composeRule.onNodeWithTag("routine_builder_two_column_layout").getUnclippedBoundsInRoot()
        val composerBounds = composeRule.onNodeWithTag("routine_builder_composer_pane").getUnclippedBoundsInRoot()
        val stepsBounds = composeRule.onNodeWithTag("routine_builder_steps_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected composer pane left of steps pane, got composer=$composerBounds steps=$stepsBounds",
            composerBounds.right <= stepsBounds.left + 1.dp,
        )
        assertTrue("Expected full-width 840dp routine workspace >= 560dp, got ${twoColBounds.width}", twoColBounds.width >= 560.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun routineBuilderSheetAt1024dpSpansFullCenteredModalWidth() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1024f, heightDp = 768f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RoutineBuilderSheet(
                        initialRoutine = BuiltInRoutines.ALL.first(),
                        availableAoSetNames = listOf("Default AO"),
                        availableOutfits = emptyList(),
                        availableLandmarks = emptyList(),
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val twoColBounds = composeRule.onNodeWithTag("routine_builder_two_column_layout").getUnclippedBoundsInRoot()
        assertTrue("Expected full-width 1024dp routine workspace >= 760dp, got ${twoColBounds.width}", twoColBounds.width >= 760.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun routineBuilderSheetAt412dpStaysSingleColumn() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 412f, heightDp = 915f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RoutineBuilderSheet(
                        initialRoutine = BuiltInRoutines.ALL.first(),
                        availableAoSetNames = listOf("Default AO"),
                        availableOutfits = emptyList(),
                        availableLandmarks = emptyList(),
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("routine_builder_two_column_layout").assertDoesNotExist()
        val composerBounds = composeRule.onNodeWithTag("routine_builder_composer_pane").getUnclippedBoundsInRoot()
        val stepsBounds = composeRule.onNodeWithTag("routine_builder_steps_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected stacked layout at 412dp, got composer=$composerBounds steps=$stepsBounds",
            composerBounds.bottom <= stepsBounds.top + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun ruleEditorSheetAt840dpRendersSideBySideAcrossFullWidth() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 840f, heightDp = 768f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    AutomationRuleEditorSheet(
                        initialRule = null,
                        allRoutines = BuiltInRoutines.ALL,
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val twoColBounds = composeRule.onNodeWithTag("rule_editor_two_column_layout").getUnclippedBoundsInRoot()
        val triggerBounds = composeRule.onNodeWithTag("rule_editor_trigger_pane").getUnclippedBoundsInRoot()
        val settingsBounds = composeRule.onNodeWithTag("rule_editor_settings_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected trigger pane left of settings pane, got trigger=$triggerBounds settings=$settingsBounds",
            triggerBounds.right <= settingsBounds.left + 1.dp,
        )
        assertTrue("Expected full-width 840dp rule workspace >= 560dp, got ${twoColBounds.width}", twoColBounds.width >= 560.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun ruleEditorSheetAt1024dpSpansFullCenteredModalWidth() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1024f, heightDp = 768f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    AutomationRuleEditorSheet(
                        initialRule = null,
                        allRoutines = BuiltInRoutines.ALL,
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val twoColBounds = composeRule.onNodeWithTag("rule_editor_two_column_layout").getUnclippedBoundsInRoot()
        assertTrue("Expected full-width 1024dp rule workspace >= 760dp, got ${twoColBounds.width}", twoColBounds.width >= 760.dp)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun ruleEditorSheetAt720dpStaysSingleColumn() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 720f, heightDp = 900f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    AutomationRuleEditorSheet(
                        initialRule = null,
                        allRoutines = BuiltInRoutines.ALL,
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rule_editor_two_column_layout").assertDoesNotExist()
        val triggerBounds = composeRule.onNodeWithTag("rule_editor_trigger_pane").getUnclippedBoundsInRoot()
        val settingsBounds = composeRule.onNodeWithTag("rule_editor_settings_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected stacked layout at 720dp, got trigger=$triggerBounds settings=$settingsBounds",
            triggerBounds.bottom <= settingsBounds.top + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun areaSearchBuildStudioAt1024dpPairsSelectionPaneWithInspectorAcrossFullWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val firstObj = SimObject(
            localId = 101L,
            fullId = UUID.fromString("00000000-0000-4000-8000-000000000101"),
            position = Vec3(128f, 128f, 25f),
        )
        val secondObj = SimObject(
            localId = 202L,
            fullId = UUID.fromString("00000000-0000-4000-8000-000000000202"),
            position = Vec3(132f, 126f, 25f),
        )
        app.host.session.scene.putForTest(firstObj)
        app.host.session.scene.putForTest(secondObj)
        var selectedIds by mutableStateOf(listOf(101L, 202L))

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1024f, heightDp = 768f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Build Studio",
                        delegateHeaderFocus = true,
                        compactHeightScrollAdaptive = false,
                        modifier = Modifier.testTag("area_search_build_studio_sheet"),
                        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                    ) {
                        AreaSearchBuildStudioWorkspace(
                            host = app.host,
                            selectedLocalIds = selectedIds,
                            onSelectPrimaryLocalId = { nextId ->
                                selectedIds = listOf(nextId) + selectedIds.filterNot { it == nextId }
                            },
                            onLinkSelected = {},
                            onClearMultiSelect = { selectedIds = selectedIds.take(1) },
                            onClose = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val twoColBounds = composeRule.onNodeWithTag("area_search_build_studio_two_column_layout").getUnclippedBoundsInRoot()
        val selectionBounds = composeRule.onNodeWithTag("area_search_build_studio_selection_pane").getUnclippedBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("build_studio_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected selection pane left of inspector pane, got selection=$selectionBounds inspector=$inspectorBounds",
            selectionBounds.right <= inspectorBounds.left + 1.dp,
        )
        assertTrue("Expected full-width 1024dp build studio workspace >= 760dp, got ${twoColBounds.width}", twoColBounds.width >= 760.dp)

        // Switching primary selection from the leading selection pane updates selectedIds order
        val _ = composeRule.onNodeWithTag("area_search_build_studio_selection_item_202").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(202L, 101L), selectedIds)
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun areaSearchBuildStudioAt840dpPairsSelectionPaneWithInspectorAcrossFullWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val firstObj = SimObject(
            localId = 401L,
            fullId = UUID.fromString("00000000-0000-4000-8000-000000000401"),
            position = Vec3(128f, 128f, 25f),
        )
        app.host.session.scene.putForTest(firstObj)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 840f, heightDp = 768f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Build Studio",
                        delegateHeaderFocus = true,
                        compactHeightScrollAdaptive = false,
                        modifier = Modifier.testTag("area_search_build_studio_sheet"),
                        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                    ) {
                        AreaSearchBuildStudioWorkspace(
                            host = app.host,
                            selectedLocalIds = listOf(401L),
                            onSelectPrimaryLocalId = {},
                            onLinkSelected = {},
                            onClearMultiSelect = {},
                            onClose = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val twoColBounds = composeRule.onNodeWithTag("area_search_build_studio_two_column_layout").getUnclippedBoundsInRoot()
        val selectionBounds = composeRule.onNodeWithTag("area_search_build_studio_selection_pane").getUnclippedBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("build_studio_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected selection pane left of inspector pane at 840dp, got selection=$selectionBounds inspector=$inspectorBounds",
            selectionBounds.right <= inspectorBounds.left + 1.dp,
        )
        assertTrue("Expected full-width 840dp build studio workspace >= 560dp, got ${twoColBounds.width}", twoColBounds.width >= 560.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun areaSearchBuildStudioAt412dpStaysSingleColumn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val firstObj = SimObject(
            localId = 303L,
            fullId = UUID.fromString("00000000-0000-4000-8000-000000000303"),
            position = Vec3(128f, 128f, 25f),
        )
        app.host.session.scene.putForTest(firstObj)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 412f, heightDp = 915f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Build Studio",
                        delegateHeaderFocus = true,
                        compactHeightScrollAdaptive = false,
                        modifier = Modifier.testTag("area_search_build_studio_sheet"),
                        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                    ) {
                        AreaSearchBuildStudioWorkspace(
                            host = app.host,
                            selectedLocalIds = listOf(303L),
                            onSelectPrimaryLocalId = {},
                            onLinkSelected = {},
                            onClearMultiSelect = {},
                            onClose = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("area_search_build_studio_two_column_layout").assertDoesNotExist()
        composeRule.onNodeWithTag("area_search_build_studio_selection_pane").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_studio_sheet").assertIsDisplayed()
    }
}
