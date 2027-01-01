package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkeuomorphMigratedSelectorsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun lightPalette() = Palettes.ALL.first { it.light }

    private fun collectRoundedBevels(node: SemanticsNode): List<RoundedTactileBevelElement> {
        val out = mutableListOf<RoundedTactileBevelElement>()
        fun walk(current: SemanticsNode) {
            current.layoutInfo.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    if (element is RoundedTactileBevelElement) {
                        out += element
                    }
                }
            }
        }
        walk(node)
        if (out.isEmpty()) {
            node.parent?.let(::walk)
        }
        return out
    }

    private fun collectDescendantRoundedBevels(
        descendantTag: String,
        ancestorTag: String,
    ): List<RoundedTactileBevelElement> {
        val ancestorLayout = composeRule
            .onNodeWithTag(ancestorTag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
        val descendantLayout = composeRule
            .onNodeWithTag(descendantTag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
        val rounded = mutableListOf<RoundedTactileBevelElement>()
        var current: LayoutInfo? = descendantLayout
        while (current != null) {
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    if (element is RoundedTactileBevelElement) {
                        rounded += element
                    }
                }
            }
            if (current == ancestorLayout) break
            current = current.parentInfo
        }
        return rounded
    }

    @Test
    fun visualComfortPresetSelectorUsesRecessedTrackAndDepressedActiveSegmentInSkeuomorph() {
        var mode by mutableStateOf(VisualComfortMode.COMFORT)

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                VisualComfortPresetSelector(
                    selectedMode = mode,
                    onSelectMode = { mode = it },
                )
            }
        }
        composeRule.waitForIdle()

        val outerNode = composeRule.onNodeWithTag("visual_comfort_preset_selector", useUnmergedTree = true).fetchSemanticsNode()
        val outerBevels = collectRoundedBevels(outerNode)
        assertTrue("Expected sunken outer track bevel on visual_comfort_preset_selector", outerBevels.any { !it.raised })

        val comfortNode = composeRule.onNodeWithTag("visual_comfort_preset_comfort").fetchSemanticsNode()
        val offNode = composeRule.onNodeWithTag("visual_comfort_preset_off").fetchSemanticsNode()
        assertEquals(Role.RadioButton, comfortNode.config[SemanticsProperties.Role])
        assertTrue("Selected comfort segment must be depressed", collectRoundedBevels(comfortNode).any { !it.raised })
        assertTrue("Unselected off segment must be raised", collectRoundedBevels(offNode).any { it.raised })

        val _ = composeRule.onNodeWithTag("visual_comfort_preset_strict")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(VisualComfortMode.STRICT, mode)
        val strictNode = composeRule.onNodeWithTag("visual_comfort_preset_strict").fetchSemanticsNode()
        val comfortAfter = composeRule.onNodeWithTag("visual_comfort_preset_comfort").fetchSemanticsNode()
        assertTrue("Newly selected strict segment must be depressed", collectRoundedBevels(strictNode).any { !it.raised })
        assertTrue("Previously selected comfort segment must be raised", collectRoundedBevels(comfortAfter).any { it.raised })
    }

    @Test
    fun contactSheetGridSelectorRowUsesRecessedTrackAndDepressedActiveSegmentInSkeuomorph() {
        var preset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ContactSheetGridSelectorRow(
                    selectedPreset = preset,
                    enabled = true,
                    onSelectPreset = { preset = it },
                )
            }
        }
        composeRule.waitForIdle()

        val outerNode = composeRule.onNodeWithTag("contact_sheet_grid_selector", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("Expected sunken outer track bevel on contact_sheet_grid_selector", collectRoundedBevels(outerNode).any { !it.raised })

        val activeNode = composeRule.onNodeWithTag("contact_sheet_grid_lookbook_4").fetchSemanticsNode()
        val inactiveNode = composeRule.onNodeWithTag("contact_sheet_grid_vendor_6").fetchSemanticsNode()
        assertTrue("Selected turnaround preset must be depressed", collectRoundedBevels(activeNode).any { !it.raised })
        assertTrue("Unselected turnaround preset must be raised", collectRoundedBevels(inactiveNode).any { it.raised })
    }

    @Test
    fun inventorySmartCollectionsStripChipsDepressWhenSelectedAndSupportLongClick() {
        val starter = InventorySmartCollectionStore.STARTER_PRESETS.first()
        val custom = InventorySmartCollection(
            id = "custom_favorites",
            name = "Favorites",
            isStarter = false,
        )
        var activeId by mutableStateOf<String?>(starter.id)
        var enabled by mutableStateOf(true)
        val managed = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                InventorySmartCollectionsStrip(
                    presets = listOf(starter, custom),
                    activePresetId = activeId,
                    enabled = enabled,
                    onTogglePreset = { preset ->
                        activeId = if (activeId == preset.id) null else preset.id
                    },
                    onManagePreset = { managed += it.id },
                )
            }
        }
        composeRule.waitForIdle()

        val starterNode = composeRule.onNodeWithTag("inventory_smart_collection_chip_${starter.id}").fetchSemanticsNode()
        val customNode = composeRule.onNodeWithTag("inventory_smart_collection_chip_${custom.id}").fetchSemanticsNode()
        assertTrue("Selected starter chip must be depressed", collectRoundedBevels(starterNode).any { !it.raised && it.enabled })
        assertTrue("Unselected custom chip must be raised", collectRoundedBevels(customNode).any { it.raised && it.enabled })

        val _ = composeRule.onNodeWithTag("inventory_smart_collection_chip_${custom.id}")
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(listOf(custom.id), managed)

        val _ = composeRule.onNodeWithTag("inventory_smart_collection_chip_${custom.id}").performClick()
        composeRule.waitForIdle()
        assertEquals(custom.id, activeId)
        val customSelectedNode = composeRule.onNodeWithTag("inventory_smart_collection_chip_${custom.id}").fetchSemanticsNode()
        assertTrue("Selected custom chip must be depressed", collectRoundedBevels(customSelectedNode).any { !it.raised })

        composeRule.runOnUiThread { enabled = false }
        composeRule.waitForIdle()
        val disabledNode = composeRule.onNodeWithTag("inventory_smart_collection_chip_${custom.id}").fetchSemanticsNode()
        assertTrue("Disabled chip must forward enabled = false to bevel", collectRoundedBevels(disabledNode).any { !it.enabled })
    }

    @Test
    fun themedChipWithLongClickSupportsAssistAndFilterModesInSkeuomorph() {
        var clicked = 0
        var longClicked = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ThemedChip(
                    onClick = { clicked++ },
                    onLongClick = { longClicked++ },
                    onClickLabel = "Activate",
                    onLongClickLabel = "Manage",
                    label = { Text("Action") },
                    modifier = Modifier.testTag("assist_long_click_chip"),
                )
            }
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("assist_long_click_chip")
        val _ = node.assertIsDisplayed().performClick()
        val _ = node.performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertEquals(1, clicked)
        assertEquals(1, longClicked)
        assertTrue("Unselected assist chip must attach raised bevel", collectRoundedBevels(node.fetchSemanticsNode()).any { it.raised })
    }

    @Test
    fun themedDropdownMenuItemAttachesRecessedBevelWhenSelectedInSkeuomorph() {
        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Column(modifier = Modifier.selectableGroup()) {
                    ThemedDropdownMenuItem(
                        text = { Text("Search") },
                        onClick = {},
                        selected = true,
                        sound = UiInteractionSound.TAB_SWITCH,
                        modifier = Modifier.testTag("overflow_item_selected"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text("Sound") },
                        onClick = {},
                        selected = false,
                        sound = UiInteractionSound.TAB_SWITCH,
                        modifier = Modifier.testTag("overflow_item_unselected"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val selectedNode = composeRule.onNodeWithTag("overflow_item_selected").fetchSemanticsNode()
        val unselectedNode = composeRule.onNodeWithTag("overflow_item_unselected").fetchSemanticsNode()
        assertTrue("Selected dropdown item must attach recessed bevel", collectRoundedBevels(selectedNode).any { !it.raised })
        assertTrue("Unselected idle dropdown item must not attach recessed bevel", collectRoundedBevels(unselectedNode).isEmpty())
    }

    @Test
    fun mapSearchResultRowAndThemedRadioRowRenderSkinRadioIndicatorAndTrailingContent() {
        val block = MapBlockInfo(
            x = 1000,
            y = 1000,
            name = "Ahern",
            access = 13,
            regionFlags = 0,
            waterHeight = 20,
            agents = 18,
            mapImageId = java.util.UUID(0L, 0L),
        )
        var selected by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Column(modifier = Modifier.selectableGroup()) {
                    MapSearchResultRow(
                        block = block,
                        isSelected = selected,
                        minHeight = 48.dp,
                        trailingSpacing = 6.dp,
                        showDivider = false,
                        onClick = { selected = !selected },
                    )
                    ThemedRadioRow(
                        title = "Trailing Slot",
                        selected = false,
                        onClick = {},
                        trailingContent = {
                            Text(
                                text = "Badge",
                                modifier = Modifier.testTag("radio_trailing_badge"),
                            )
                        },
                        modifier = Modifier.testTag("radio_with_trailing"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_search_result_1000_1000")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("map_search_result_health_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasTestTag("skin_radio_skeuomorph") and hasAnyAncestor(hasTestTag("map_search_result_1000_1000")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("radio_with_trailing")
            .assertIsDisplayed()
            .assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("radio_trailing_badge", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun languagePickerRendersSkinRadioIndicatorInSkeuomorph() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                LanguagePickerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("language_option_system")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        val _ = composeRule.onNode(
            hasTestTag("skin_radio_skeuomorph") and hasAnyAncestor(hasTestTag("language_option_system")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun clickableThemedSurfaceDepressesBevelWhenSelectedInSkeuomorph() {
        var isSelected by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ThemedSurface(
                    onClick = { isSelected = !isSelected },
                    selected = isSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("selectable_surface_tab"),
                ) {
                    Text(
                        text = "Alt Tab",
                        modifier = Modifier.testTag("selectable_surface_tab_label"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val selectedBevels = collectDescendantRoundedBevels(
            descendantTag = "selectable_surface_tab_label",
            ancestorTag = "selectable_surface_tab",
        )
        assertTrue("Selected clickable ThemedSurface must attach one bevel", selectedBevels.size == 1)
        assertFalse("Selected clickable ThemedSurface must be depressed (raised = false)", selectedBevels.single().raised)

        val _ = composeRule.onNodeWithTag("selectable_surface_tab").performClick()
        composeRule.waitForIdle()

        val unselectedBevels = collectDescendantRoundedBevels(
            descendantTag = "selectable_surface_tab_label",
            ancestorTag = "selectable_surface_tab",
        )
        assertTrue("Unselected clickable ThemedSurface must attach one bevel", unselectedBevels.size == 1)
        assertTrue("Unselected clickable ThemedSurface must be raised (raised = true)", unselectedBevels.single().raised)
    }
}
