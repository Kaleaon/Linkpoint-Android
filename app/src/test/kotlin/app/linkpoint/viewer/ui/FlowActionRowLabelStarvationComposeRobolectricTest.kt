package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.ProceduralArrayMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose regression tests at `w320dp-h533dp` (1.0x and 2.0x font scale)
 * verifying that Build Studio Array steppers and [GroupMembersBulkActionBar] never starve adjacent
 * labels to `0.dp` or overflow the 320dp viewport bounds.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h533dp")
class FlowActionRowLabelStarvationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun buildStudioArrayStepperLabelsRenderWithPositiveWidthIn320dpViewportAt1xAnd2xFontScale() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        var currentFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("array_viewport"),
                    ) {
                        OfflineBuildStudioArrayTabHost(
                            backend = backend,
                            selectedPrim = state.scene.snapshot().firstOrNull(),
                            onUpdateArrayGhostPreview = {},
                            onStatus = { _, _ -> },
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }

        val steppersByMode: Map<ProceduralArrayMode, List<String>> = linkedMapOf(
            ProceduralArrayMode.LINEAR to listOf(
                "build_array_count",
                "build_array_offset_x",
                "build_array_offset_y",
                "build_array_offset_z",
                "build_array_rot_z",
            ),
            ProceduralArrayMode.GRID to listOf(
                "build_array_grid_x",
                "build_array_grid_y",
                "build_array_spacing_x",
                "build_array_spacing_y",
            ),
            ProceduralArrayMode.RADIAL to listOf(
                "build_array_count",
                "build_array_radius",
                "build_array_arc_angle",
            ),
            ProceduralArrayMode.SPIRAL_STAIRCASE to listOf(
                "build_array_count",
                "build_array_radius",
                "build_array_spiral_rise",
                "build_array_spiral_sweep",
            ),
            ProceduralArrayMode.ARCH to listOf(
                "build_array_count",
                "build_array_radius",
                "build_array_arch_span",
            ),
        )

        for (scale in listOf(1.0f, 2.0f)) {
            currentFontScale = scale
            composeRule.waitForIdle()
            val viewportBounds = composeRule.onNodeWithTag("array_viewport").getUnclippedBoundsInRoot()

            for ((mode, prefixes) in steppersByMode) {
                val modeTag = "build_array_mode_${mode.name.lowercase()}"
                val _ = composeRule.onNodeWithTag(modeTag).performScrollTo().performClick()
                composeRule.waitForIdle()

                for (prefix in prefixes) {
                    val labelTag = "${prefix}_label"
                    val labelNode = composeRule.onNodeWithTag(labelTag)
                    val _ = labelNode.performScrollTo().assertIsDisplayed()
                    val labelBounds = labelNode.getUnclippedBoundsInRoot()
                    assertTrue(
                        "$labelTag (${mode.name}, ${scale}x) must have positive width, got ${labelBounds.width}",
                        labelBounds.width > 0.dp,
                    )
                    assertWithinHorizontalBounds("$labelTag (${mode.name}, ${scale}x)", labelBounds, viewportBounds)

                    for (buttonSuffix in listOf("_dec", "_inc")) {
                        val btnTag = "$prefix$buttonSuffix"
                        val btnNode = composeRule.onNodeWithTag(btnTag)
                        val _ = btnNode.performScrollTo()
                            .assertIsDisplayed()
                            .assertWidthIsAtLeast(48.dp)
                            .assertHeightIsAtLeast(48.dp)
                        assertWithinHorizontalBounds("$btnTag (${mode.name}, ${scale}x)", btnNode.getUnclippedBoundsInRoot(), viewportBounds)
                    }

                    val valueTag = "${prefix}_value"
                    val valueNode = composeRule.onNodeWithTag(valueTag)
                    val _ = valueNode.performScrollTo().assertIsDisplayed()
                    assertWithinHorizontalBounds("$valueTag (${mode.name}, ${scale}x)", valueNode.getUnclippedBoundsInRoot(), viewportBounds)
                }
            }
        }
    }

    @Test
    fun groupMembersBulkActionBarRendersCountAndActionsIn320dpViewportAt1xAnd2xFontScale() {
        var currentFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("bulk_bar_viewport"),
                    ) {
                        GroupMembersBulkActionBar(
                            selectedCount = 3,
                            canManageRoles = true,
                            canEject = true,
                            canBan = true,
                            isConnected = true,
                            applyOverlayBottomPadding = false,
                            onBulkRoles = {},
                            onBulkEject = {},
                            onBulkBan = {},
                        )
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 2.0f)) {
            currentFontScale = scale
            composeRule.waitForIdle()

            val viewportBounds = composeRule.onNodeWithTag("bulk_bar_viewport").getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("group_members_bulk_action_bar").assertIsDisplayed()

            val labelNode = composeRule.onNodeWithTag("group_members_selected_count_label")
            val _ = labelNode.assertIsDisplayed()
            val labelBounds = labelNode.getUnclippedBoundsInRoot()
            assertTrue(
                "group_members_selected_count_label (${scale}x) must have positive width, got ${labelBounds.width}",
                labelBounds.width > 0.dp,
            )
            assertWithinHorizontalBounds("group_members_selected_count_label (${scale}x)", labelBounds, viewportBounds)

            for (btnTag in listOf(
                "group_members_bulk_roles_btn",
                "group_members_bulk_eject_btn",
                "group_members_bulk_ban_btn",
            )) {
                val btnNode = composeRule.onNodeWithTag(btnTag)
                val _ = btnNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                val btnBounds = btnNode.getUnclippedBoundsInRoot()
                assertWithinHorizontalBounds("$btnTag (${scale}x)", btnBounds, viewportBounds)
                assertNoOverlap("group_members_selected_count_label (${scale}x)", labelBounds, "$btnTag (${scale}x)", btnBounds)
            }
        }
    }

    @Config(qualifiers = "w600dp-h900dp-port")
    @Test
    fun wideViewportInlineModePreservesPositiveLabelWidthWithoutOverlap() {
        var showGroupBar by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(540.dp)
                        .testTag("wide_viewport"),
                ) {
                    if (showGroupBar) {
                        GroupMembersBulkActionBar(
                            selectedCount = 5,
                            canManageRoles = true,
                            canEject = true,
                            canBan = true,
                            isConnected = true,
                            applyOverlayBottomPadding = false,
                            onBulkRoles = {},
                            onBulkEject = {},
                            onBulkBan = {},
                        )
                    } else {
                        val state = OfflineBuildStudioState()
                        OfflineBuildStudioArrayTabHost(
                            backend = OfflineSceneBuildBackend(state),
                            selectedPrim = state.scene.snapshot().firstOrNull(),
                            onUpdateArrayGhostPreview = {},
                            onStatus = { _, _ -> },
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val stepperLabel = composeRule.onNodeWithTag("build_array_count_label").performScrollTo().assertIsDisplayed()
        val stepperDec = composeRule.onNodeWithTag("build_array_count_dec").performScrollTo().assertIsDisplayed()
        val stepperLabelBounds = stepperLabel.getUnclippedBoundsInRoot()
        val stepperDecBounds = stepperDec.getUnclippedBoundsInRoot()
        assertTrue("Inline stepper label must have positive width", stepperLabelBounds.width > 0.dp)
        assertTrue(
            "Inline stepper label ($stepperLabelBounds) should sit to the left of decrease button ($stepperDecBounds)",
            stepperLabelBounds.right <= stepperDecBounds.left + 1.dp,
        )
        assertNoOverlap("build_array_count_label", stepperLabelBounds, "build_array_count_dec", stepperDecBounds)

        showGroupBar = true
        composeRule.waitForIdle()
        val countLabel = composeRule.onNodeWithTag("group_members_selected_count_label").assertIsDisplayed()
        val rolesBtn = composeRule.onNodeWithTag("group_members_bulk_roles_btn").assertIsDisplayed()
        val countBounds = countLabel.getUnclippedBoundsInRoot()
        val rolesBounds = rolesBtn.getUnclippedBoundsInRoot()
        assertTrue("Inline group selected count label must have positive width", countBounds.width > 0.dp)
        assertTrue(
            "Inline group selected count ($countBounds) should sit to the left of Roles button ($rolesBounds)",
            countBounds.right <= rolesBounds.left + 1.dp,
        )
        assertNoOverlap("group_members_selected_count_label", countBounds, "group_members_bulk_roles_btn", rolesBounds)
    }

    private fun assertWithinHorizontalBounds(tag: String, nodeBounds: DpRect, viewportBounds: DpRect) {
        val tolerance = 1.dp
        assertTrue(
            "$tag left (${nodeBounds.left}) must be >= viewport left (${viewportBounds.left})",
            nodeBounds.left >= viewportBounds.left - tolerance,
        )
        assertTrue(
            "$tag right (${nodeBounds.right}) must be <= viewport right (${viewportBounds.right})",
            nodeBounds.right <= viewportBounds.right + tolerance,
        )
    }

    private fun assertNoOverlap(labelA: String, a: DpRect, labelB: String, b: DpRect) {
        val tolerance = 1.dp
        val horizontalOverlap = a.left + tolerance < b.right && b.left + tolerance < a.right
        val verticalOverlap = a.top + tolerance < b.bottom && b.top + tolerance < a.bottom
        assertTrue(
            "$labelA ($a) must not overlap $labelB ($b)",
            !(horizontalOverlap && verticalOverlap),
        )
    }
}
