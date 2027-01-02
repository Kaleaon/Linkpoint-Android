package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests for inline Linden Foliage rezzing in [BuildStudioCreateTab]
 * and read-only foliage inspection in [BuildStudioShapeTab].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioFoliageComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun createTabRezzesSelectedTreeAndRandomGrassAndRemembersPerModeSpecies() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val selection = FoliageRezzerSelectionState()
        val statuses = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = backend,
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        foliageSelection = selection,
                        onStatus = { msg, err -> statuses.add(msg to err) },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.CREATE_FOLIAGE))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Verify 48dp minimum touch targets, radio group semantics, and default Oak selection
        val hasSelectableGroupAncestor = hasAnyAncestor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup),
        )
        val _ = composeRule.onNodeWithTag("build_foliage_mode_tree")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(hasSelectableGroupAncestor)
        val _ = composeRule.onNodeWithTag("build_foliage_mode_grass")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(hasSelectableGroupAncestor)
        val _ = composeRule.onNodeWithTag("build_foliage_species_dropdown")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Oak", substring = true)
        val _ = composeRule.onNodeWithTag("build_rez_tree")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        val _ = composeRule.onNodeWithTag("build_rez_foliage_random")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
        composeRule.waitForIdle()

        val rezzedOak = state.primarySelectedPrim()!!
        assertEquals(PCode.TREE, rezzedOak.pcode)
        assertEquals(1, rezzedOak.treeSpecies)
        assertTrue(
            "Expected status confirmation with Oak, got $statuses",
            statuses.any { !it.second && it.first.contains("Oak") },
        )

        // Pick Palm 1 (speciesId = 3) for trees, then switch to Grass and pick Random
        val _ = composeRule.onNodeWithTag("build_foliage_species_dropdown").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_foliage_species_option_3").performClick()
        composeRule.waitForIdle()
        assertEquals(3, selection.selectedTreeSpeciesId)

        val _ = composeRule.onNodeWithTag("build_foliage_mode_grass").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_foliage_species_dropdown").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_foliage_species_option_random").performClick()
        composeRule.waitForIdle()
        assertEquals(null, selection.selectedGrassSpeciesId)

        // Rez Random Grass via primary Rez Grass button
        val _ = composeRule.onNodeWithTag("build_rez_grass")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val rezzedGrass = state.primarySelectedPrim()!!
        assertEquals(PCode.GRASS, rezzedGrass.pcode)
        assertTrue("Expected grass species in 0..5, got ${rezzedGrass.treeSpecies}", rezzedGrass.treeSpecies in 0..5)

        // Switching back to Tree remembers Palm 1
        val _ = composeRule.onNodeWithTag("build_foliage_mode_tree").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_foliage_species_dropdown")
            .performScrollTo()
            .assertTextContains("Palm 1", substring = true)
    }

    @Test
    fun createTabDisablesFoliageRezButtonsWhenRlvaBlocksRez() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = backend,
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = false,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.CREATE_FOLIAGE))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_rez_tree").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_rez_foliage_random").performScrollTo().assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("build_foliage_mode_grass").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_rez_grass").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_rez_foliage_random").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun shapeTabShowsReadOnlyFoliageCardForTreeAndHidesGeometricPrimControls() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val oakTree = SimObject(
            localId = 501L,
            fullId = UUID.randomUUID(),
            pcode = PCode.TREE,
            treeSpecies = 1,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = oakTree,
                        shapeParams = PrimParams(),
                        onShapeParamsChange = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_shape_foliage_info_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_shape_foliage_kind").assertTextContains("Linden Tree", substring = true)
        val _ = composeRule.onNodeWithTag("build_shape_foliage_species").assertTextContains("Oak", substring = true)
        val _ = composeRule.onNodeWithTag("build_shape_foliage_canopy").assertTextContains("Deciduous", substring = true)

        composeRule.onNodeWithTag("build_copy_shape").assertDoesNotExist()
        composeRule.onNodeWithTag("build_paste_shape").assertDoesNotExist()
        composeRule.onNodeWithTag("build_prim_preset_box").assertDoesNotExist()
        composeRule.onNodeWithTag("build_prim_preset_sculpted").assertDoesNotExist()
        composeRule.onNodeWithTag("build_shape_slider_hollow").assertDoesNotExist()
        composeRule.onNodeWithTag("build_apply_shape").assertDoesNotExist()
    }

    @Test
    fun shapeTabShowsReadOnlyFoliageCardForGrassAndHidesGeometricPrimControls() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val grassPatch = SimObject(
            localId = 502L,
            fullId = UUID.randomUUID(),
            pcode = PCode.GRASS,
            treeSpecies = 5,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = grassPatch,
                        shapeParams = PrimParams(),
                        onShapeParamsChange = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_shape_foliage_info_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_shape_foliage_kind").assertTextContains("Linden Grass", substring = true)
        val _ = composeRule.onNodeWithTag("build_shape_foliage_species").assertTextContains("Undergrowth 1", substring = true)
        val _ = composeRule.onNodeWithTag("build_shape_foliage_canopy").assertTextContains("Ground Cover", substring = true)

        composeRule.onNodeWithTag("build_prim_preset_box").assertDoesNotExist()
        composeRule.onNodeWithTag("build_apply_shape").assertDoesNotExist()
    }

    @Test
    fun foliageModeRadioChipsStayUnclippedAndAccessibleAt200PercentFontScale() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val selection = FoliageRezzerSelectionState()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            BuildStudioFoliageSection(
                                backend = backend,
                                canRez = true,
                                selection = selection,
                                onStatus = { _, _ -> },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hasSelectableGroupAncestor = hasAnyAncestor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup),
        )
        val treeBounds = composeRule.onNodeWithTag("build_foliage_mode_tree")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(hasSelectableGroupAncestor)
            .getUnclippedBoundsInRoot()
        val grassBounds = composeRule.onNodeWithTag("build_foliage_mode_grass")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(hasSelectableGroupAncestor)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Tree chip width > 0 at 200% font scale, got $treeBounds",
            treeBounds.right > treeBounds.left,
        )
        assertTrue(
            "Expected Grass chip width > 0 at 200% font scale, got $grassBounds",
            grassBounds.right > grassBounds.left,
        )
        val sideBySide = grassBounds.left >= treeBounds.right - 1.dp
        val stacked = grassBounds.top >= treeBounds.bottom - 1.dp
        assertTrue(
            "Expected Tree and Grass chips not to overlap at 200% font scale (tree=$treeBounds, grass=$grassBounds)",
            sideBySide || stacked,
        )
    }
}
