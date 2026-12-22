package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewportGizmoOverlaySemanticsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(
        SemanticsProperties.Role,
        role,
    )

    private fun hasLiveRegion(mode: LiveRegionMode): SemanticsMatcher = SemanticsMatcher.expectValue(
        SemanticsProperties.LiveRegion,
        mode,
    )

    private fun hasStateDescription(expected: String): SemanticsMatcher = SemanticsMatcher.expectValue(
        SemanticsProperties.StateDescription,
        expected,
    )

    private fun isInSelectableGroup(): SemanticsMatcher = hasAnyAncestor(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup),
    )

    @Test
    fun deltaBadgeExposesPoliteLiveRegionInBuildAndPoserModes() {
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                pivotScreenX = 180f,
                pivotScreenY = 240f,
                deltaLabel = "+0.25m X",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                Box(modifier = Modifier.size(400.dp, 700.dp)) {
                    ViewportGizmoOverlay(
                        stateFlow = stateFlow,
                        visible = true,
                        onModeChange = {},
                        onCoordFrameToggle = {},
                        onSnapToggle = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("viewport_gizmo_delta_badge")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertTextEquals("+0.25m X")

        // Poser mode hides the mode bar, while keeping the polite live region on the delta badge.
        stateFlow.value = stateFlow.value.copy(
            isPoserMode = true,
            deltaLabel = "+15.0° Pitch",
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("viewport_gizmo_mode_bar")
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("viewport_gizmo_delta_badge")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertTextEquals("+15.0° Pitch")
    }

    @Test
    fun modeBarExposesRadioGroupFrameButtonAndSnapSwitchSemantics() {
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                snapEnabled = false,
            ),
        )
        val modeChanges = mutableListOf<GizmoMode>()
        var frameToggles = 0
        var snapToggles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                Box(modifier = Modifier.size(400.dp, 700.dp)) {
                    ViewportGizmoOverlay(
                        stateFlow = stateFlow,
                        visible = true,
                        onModeChange = { modeChanges += it },
                        onCoordFrameToggle = { frameToggles++ },
                        onSnapToggle = { snapToggles++ },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("viewport_gizmo_mode_group")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val _ = composeRule.onNodeWithTag("gizmo_mode_translate")
            .assert(hasRole(Role.RadioButton))
            .assert(isInSelectableGroup())
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("gizmo_mode_rotate")
            .assert(hasRole(Role.RadioButton))
            .assert(isInSelectableGroup())
            .assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("gizmo_mode_scale")
            .assert(hasRole(Role.RadioButton))
            .assert(isInSelectableGroup())
            .assertIsNotSelected()

        // Frame chip is a button outside the radio group with accurate World stateDescription and no Selected flag.
        val _ = composeRule.onNodeWithTag("gizmo_frame_toggle")
            .assert(hasRole(Role.Button))
            .assert(!isInSelectableGroup())
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertContentDescriptionEquals("Coordinate frame")
            .assert(hasStateDescription("World"))

        // Snap chip is a switch outside the radio group using ToggleableState instead of Selected.
        val _ = composeRule.onNodeWithTag("gizmo_snap_toggle")
            .assert(hasRole(Role.Switch))
            .assert(!isInSelectableGroup())
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assertIsOff()
            .assertTextEquals("Snap")

        // Verify state updates and click callbacks.
        val _ = composeRule.onNodeWithTag("gizmo_mode_rotate").performClick()
        val _ = composeRule.onNodeWithTag("gizmo_frame_toggle").performClick()
        val _ = composeRule.onNodeWithTag("gizmo_snap_toggle").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(GizmoMode.ROTATE), modeChanges)
        assertEquals(1, frameToggles)
        assertEquals(1, snapToggles)

        stateFlow.value = stateFlow.value.copy(
            mode = GizmoMode.ROTATE,
            coordFrame = GizmoCoordFrame.LOCAL,
            snapEnabled = true,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gizmo_mode_translate").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("gizmo_mode_rotate").assertIsSelected()
        val _ = composeRule.onNodeWithTag("gizmo_frame_toggle")
            .assert(hasRole(Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assertContentDescriptionEquals("Coordinate frame")
            .assert(hasStateDescription("Local"))
        val _ = composeRule.onNodeWithTag("gizmo_snap_toggle")
            .assert(hasRole(Role.Switch))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assertIsOn()
    }
}
