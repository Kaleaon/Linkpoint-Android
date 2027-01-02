package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TagAndSmartCollectionAccessibilityComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun inventorySmartCollectionsStrip_exposesSelectableGroupRadioRoleAndCustomManageButtonAt320dp200Percent() {
        val starterPreset = InventorySmartCollectionStore.STARTER_PRESETS.first()
        val customPreset = InventorySmartCollection(
            id = "custom_rp_outfits",
            name = "RP Outfits",
            isStarter = false,
        )
        val managedIds = mutableListOf<String>()
        val toggledIds = mutableListOf<String>()

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(320.dp)) {
                        InventorySmartCollectionsStrip(
                            presets = listOf(starterPreset, customPreset),
                            activePresetId = starterPreset.id,
                            enabled = true,
                            onTogglePreset = {
                                val _ = toggledIds.add(it.id)
                            },
                            onManagePreset = {
                                val _ = managedIds.add(it.id)
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val stripNode = composeRule.onNodeWithTag("inventory_smart_collections_strip").fetchSemanticsNode()
        assertTrue(SemanticsProperties.SelectableGroup in stripNode.config)

        val starterNode = composeRule.onNodeWithTag("inventory_smart_collection_chip_${starterPreset.id}").fetchSemanticsNode()
        assertEquals(Role.RadioButton, starterNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(true, starterNode.config.getOrNull(SemanticsProperties.Selected))

        // Starter preset must not render a manage button
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("inventory_smart_collection_manage_${starterPreset.id}")
                .fetchSemanticsNodes().size,
        )

        // Custom preset renders a 48dp x 48dp keyboard-focusable manage button
        val manageButton = composeRule.onNodeWithTag("inventory_smart_collection_manage_${customPreset.id}")
        val _ = manageButton.assertIsDisplayed()
        val _ = manageButton.assertWidthIsAtLeast(48.dp)
        val _ = manageButton.assertHeightIsAtLeast(48.dp)
        val _ = manageButton.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(customPreset.id), managedIds)
    }

    @Test
    fun saveSmartCollectionDialog_atLimitShowsAssertiveBannerAndFieldErrorSemantics() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                SaveSmartCollectionDialog(
                    userPresetCount = InventorySmartCollectionStore.MAX_USER_PRESETS,
                    onSave = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val bannerNode = composeRule.onNodeWithTag("inventory_save_smart_collection_limit_banner").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Assertive, bannerNode.config.getOrNull(SemanticsProperties.LiveRegion))

        val inputNode = composeRule.onNodeWithTag("inventory_save_smart_collection_name_input").fetchSemanticsNode()
        assertNotNull(inputNode.config.getOrNull(SemanticsProperties.Error))
    }

    @Test
    fun inventoryItemTagEditorDialog_exposesSelectableGroupPoliteStatusImeDoneAndButtonRemovableChips() {
        val target = InventoryTarget.Item(
            item = InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-000000000777"),
                parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
                name = "Cyber Coat",
                assetType = InventoryActionLogic.ASSET_CLOTHING,
                invType = InventoryActionLogic.ASSET_CLOTHING,
                description = "",
                assetId = UUID.fromString("00000000-0000-4000-8000-000000000778"),
            ),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                InventoryItemTagEditorDialog(
                    target = target,
                    initialEntry = InventoryItemTagEntry(tags = listOf("mesh"), colorLabel = InventoryColorLabel.BLUE),
                    suggestedTags = emptyList(),
                    onSave = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val colorGroupNode = composeRule.onNodeWithTag("inventory_tag_editor_color_group").fetchSemanticsNode()
        assertTrue(SemanticsProperties.SelectableGroup in colorGroupNode.config)
        val blueChipNode = composeRule.onNodeWithTag("inventory_tag_editor_color_blue").fetchSemanticsNode()
        assertEquals(Role.RadioButton, blueChipNode.config.getOrNull(SemanticsProperties.Role))

        val countNode = composeRule.onNodeWithTag("inventory_tag_editor_count").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, countNode.config.getOrNull(SemanticsProperties.LiveRegion))

        val meshChip = composeRule.onNodeWithTag("inventory_tag_editor_chip_mesh")
        val meshNode = meshChip.fetchSemanticsNode()
        assertEquals(Role.Button, meshNode.config.getOrNull(SemanticsProperties.Role))
        assertFalse(SemanticsProperties.Selected in meshNode.config)
        assertNull(meshNode.config.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals("Remove tag mesh", meshNode.config.getOrNull(SemanticsActions.OnClick)?.label)

        // IME Done adds a new tag
        val input = composeRule.onNodeWithTag("inventory_tag_editor_input")
        input.performTextInput("cyber")
        input.performImeAction()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_tag_editor_chip_cyber").assertIsDisplayed()

        // Clicking removable chip removes it
        val _ = meshChip.performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("inventory_tag_editor_chip_mesh").fetchSemanticsNodes().size)
    }

    @Test
    fun outfitTagFilterRowAndBadges_exposeSelectableGroupRadioRoleAndPluralOverflowDescription() {
        val tags = listOf(
            OutfitTag(OutfitTagFacet.BODY, "Maitreya"),
            OutfitTag(OutfitTagFacet.HEAD, "Lelutka"),
            OutfitTag(OutfitTagFacet.BRAND, "Addams"),
            OutfitTag(OutfitTagFacet.STYLE, "Formal"),
            OutfitTag(OutfitTagFacet.STYLE, "Gala"),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.width(360.dp)) {
                    OutfitTagFilterChipsRow(
                        availableTags = tags.take(2),
                        selectedTag = tags.first(),
                        onSelectTag = {},
                        testTagPrefix = "test_outfits",
                    )
                    OutfitTagBadgesRow(
                        tags = tags,
                        maxVisible = 3,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val filterGroupNode = composeRule.onNodeWithTag("test_outfits_tag_filter_row").fetchSemanticsNode()
        assertTrue(SemanticsProperties.SelectableGroup in filterGroupNode.config)
        val selectedChipNode = composeRule
            .onNodeWithTag("test_outfits_tag_chip_${tags.first().canonicalKey}")
            .fetchSemanticsNode()
        assertEquals(Role.RadioButton, selectedChipNode.config.getOrNull(SemanticsProperties.Role))

        val _ = composeRule.onNodeWithContentDescription("2 more tags").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+2", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun outfitTagEditorDialog_exposesFacetGroupLabelLiveRegionsImeDoneAndRemovableButtonChips() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OutfitTagEditorDialog(
                    outfitName = "Evening Look",
                    initialTags = emptyList(),
                    onSave = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Tag category").assertIsDisplayed()
        val facetGroupNode = composeRule.onNodeWithTag("outfit_tag_facet_group").fetchSemanticsNode()
        assertTrue(SemanticsProperties.SelectableGroup in facetGroupNode.config)
        val bodyFacetNode = composeRule.onNodeWithTag("outfit_tag_facet_body").fetchSemanticsNode()
        assertEquals(Role.RadioButton, bodyFacetNode.config.getOrNull(SemanticsProperties.Role))

        val countNode = composeRule.onNodeWithTag("outfit_tag_editor_count").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, countNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val emptyNode = composeRule.onNodeWithTag("outfit_tag_editor_empty").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, emptyNode.config.getOrNull(SemanticsProperties.LiveRegion))

        // IME Done adds a valid draft tag
        val input = composeRule.onNodeWithTag("outfit_tag_editor_input")
        input.performTextInput("Maitreya")
        input.performImeAction()
        composeRule.waitForIdle()

        val addedChip = composeRule.onNodeWithTag("outfit_tag_editor_item_body:maitreya")
        val _ = addedChip.assertIsDisplayed()
        val addedNode = addedChip.fetchSemanticsNode()
        assertEquals(Role.Button, addedNode.config.getOrNull(SemanticsProperties.Role))
        assertFalse(SemanticsProperties.Selected in addedNode.config)
        assertNull(addedNode.config.getOrNull(SemanticsProperties.ToggleableState))

        // Clicking removable chip removes the tag and returns to polite empty state
        val _ = addedChip.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfit_tag_editor_empty").assertIsDisplayed()
    }
}
