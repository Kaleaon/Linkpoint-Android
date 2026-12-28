package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.MarqueeSelectionRect
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildMarqueeAndCopySelectionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun createTabShowsBoxSelectAndCopySelectionControlsWith48DpTargetsAndRlvaGate() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)
        var boxSelectToggled = false
        var copySelectionToggled = false
        var keepToolToggled = false
        var centerCopyToggled = false
        var rotateCopyToggled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = backend,
                        selectedObject = prim,
                        isConnected = true,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = listOf(prim.localId),
                        rootLocalId = prim.localId,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        selectionModes = BuildStudioSelectionModes(
                            boxSelectEnabled = false,
                            onToggleBoxSelect = { boxSelectToggled = it },
                            copySelectionEnabled = true,
                            copySelectionKeepTool = false,
                            copySelectionCenterCopy = true,
                            copySelectionRotateCopy = true,
                            onToggleCopySelection = { copySelectionToggled = true },
                            onToggleCopySelectionKeepTool = { keepToolToggled = it },
                            onToggleCopySelectionCenterCopy = { centerCopyToggled = true },
                            onToggleCopySelectionRotateCopy = { rotateCopyToggled = true },
                        ),
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val boxChip = composeRule.onNodeWithTag("build_box_select_toggle")
        boxChip.performScrollTo().assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        boxChip.performClick()
        assertTrue(boxSelectToggled)

        val copyChip = composeRule.onNodeWithTag("build_copy_selection_toggle")
        copyChip.performScrollTo().assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        copyChip.performClick()
        assertTrue(copySelectionToggled)

        val keepChip = composeRule.onNodeWithTag("build_copy_keep_tool_toggle")
        keepChip.performScrollTo().assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        keepChip.performClick()
        assertTrue(keepToolToggled)

        val centerChip = composeRule.onNodeWithTag("build_copy_center_toggle")
        centerChip.performScrollTo().assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        centerChip.performClick()
        assertTrue(centerCopyToggled)

        val rotateChip = composeRule.onNodeWithTag("build_copy_rotate_toggle")
        rotateChip.performScrollTo().assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        rotateChip.performClick()
        assertTrue(rotateCopyToggled)
    }

    @Test
    fun createTabDisablesCopySelectionWhenRlvaBlocksRez() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val selected = SimObject(localId = 55L, fullId = UUID.randomUUID())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = backend,
                        selectedObject = selected,
                        isConnected = true,
                        rlvaAllowsRez = false,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = listOf(55L),
                        rootLocalId = 55L,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        selectionModes = BuildStudioSelectionModes(copySelectionEnabled = false),
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("build_box_select_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()

        composeRule.onNodeWithTag("build_copy_selection_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun buildMarqueeOverlayRendersMarqueeRectAndStatusPill() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildMarqueeOverlay(
                    marqueeRect = MarqueeSelectionRect(startX = 40f, startY = 60f, endX = 240f, endY = 260f),
                    boxSelectEnabled = true,
                    copySelectionEnabled = false,
                    selectedCount = 3,
                )
            }
        }

        composeRule.onNodeWithTag("build_marquee_selection_box").assertIsDisplayed()
        composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed()
    }
}
