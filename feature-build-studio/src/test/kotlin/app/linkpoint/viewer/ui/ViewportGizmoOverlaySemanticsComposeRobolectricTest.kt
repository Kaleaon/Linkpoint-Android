package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.MeasurePinId
import app.linkpoint.viewer.world.shared.ProjectedAvatarSilhouette
import app.linkpoint.viewer.world.shared.ProjectedClearanceSpan
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedMeasurePin
import app.linkpoint.viewer.world.shared.ProjectedMeasureRuler
import app.linkpoint.viewer.world.shared.ProjectedMeasureState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ViewportGizmoOverlaySemanticsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        stateFlow.value = stateFlow.value.copy(
            coordFrame = GizmoCoordFrame.REFERENCE,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gizmo_frame_toggle")
            .assert(hasRole(Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assertContentDescriptionEquals("Coordinate frame")
            .assert(hasStateDescription("Reference"))
    }

    @Test
    fun measureModeChipControlsAndLiveRegionBadgesExposeSemantics() {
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
        var resetClicks = 0
        var swapClicks = 0
        var avatarToggles = 0
        var heightCycles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                Box(modifier = Modifier.size(400.dp, 700.dp)) {
                    ViewportGizmoOverlay(
                        stateFlow = stateFlow,
                        visible = true,
                        onModeChange = { modeChanges += it },
                        onCoordFrameToggle = {},
                        onSnapToggle = {},
                        onMeasureReset = { resetClicks++ },
                        onMeasureSwapPins = { swapClicks++ },
                        onMeasureAvatarSilhouetteToggle = { avatarToggles++ },
                        onMeasureAvatarHeightCycle = { heightCycles++ },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("gizmo_mode_measure")
            .assert(hasRole(Role.RadioButton))
            .assert(isInSelectableGroup())
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(GizmoMode.MEASURE), modeChanges)

        stateFlow.value = ProjectedGizmoState(
            active = true,
            isPoserMode = false,
            mode = GizmoMode.MEASURE,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            measureState = ProjectedMeasureState(
                ruler = ProjectedMeasureRuler(
                    pointA = ProjectedMeasurePin(
                        pin = MeasurePinId.POINT_A,
                        worldPoint = Vec3(0f, 0f, 0f),
                        screenX = 120f,
                        screenY = 360f,
                        depth = 5f,
                    ),
                    pointB = ProjectedMeasurePin(
                        pin = MeasurePinId.POINT_B,
                        worldPoint = Vec3(1.5f, 2.0f, 0f),
                        screenX = 280f,
                        screenY = 360f,
                        depth = 5f,
                    ),
                    hasSegment = true,
                    totalMeters = 2.5f,
                    deltaX = 1.5f,
                    deltaY = 2.0f,
                    deltaZ = 0f,
                    midpointScreenX = 200f,
                    midpointScreenY = 360f,
                ),
                clearanceSpans = listOf(
                    ProjectedClearanceSpan(
                        fromLocalId = 1L,
                        toLocalId = 2L,
                        axis = GizmoAxis.Z,
                        gapMeters = 1.85f,
                        startWorld = Vec3(0f, 0f, 0f),
                        endWorld = Vec3(0f, 0f, 1.85f),
                        startScreenX = 140f,
                        startScreenY = 260f,
                        endScreenX = 260f,
                        endScreenY = 260f,
                        midpointScreenX = 200f,
                        midpointScreenY = 260f,
                    ),
                ),
                avatarSilhouette = ProjectedAvatarSilhouette(
                    anchorWorld = Vec3(0f, 0f, 0f),
                    heightMeters = 2.0f,
                    shoulderWidthMeters = 0.48f,
                    footScreenX = 120f,
                    footScreenY = 360f,
                    headScreenX = 120f,
                    headScreenY = 210f,
                    shoulderLeftScreenX = 100f,
                    shoulderLeftScreenY = 240f,
                    shoulderRightScreenX = 140f,
                    shoulderRightScreenY = 240f,
                    hipLeftScreenX = 106f,
                    hipLeftScreenY = 285f,
                    hipRightScreenX = 134f,
                    hipRightScreenY = 285f,
                    screenHeightPx = 150f,
                    clearanceInsufficient = true,
                    measuredVerticalClearanceMeters = 1.85f,
                ),
                showAvatarSilhouette = true,
                avatarHeightMeters = 2.0f,
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gizmo_mode_measure")
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("gizmo_measure_avatar_toggle")
            .assert(hasRole(Role.Switch))
            .assertIsOn()
            .performClick()
        val _ = composeRule.onNodeWithTag("gizmo_measure_avatar_height")
            .assert(hasRole(Role.Button))
            .performClick()
        val _ = composeRule.onNodeWithTag("gizmo_measure_swap")
            .assert(hasRole(Role.Button))
            .performClick()
        val _ = composeRule.onNodeWithTag("gizmo_measure_reset")
            .assert(hasRole(Role.Button))
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, avatarToggles)
        assertEquals(1, heightCycles)
        assertEquals(1, swapClicks)
        assertEquals(1, resetClicks)

        val _ = composeRule.onNodeWithTag("viewport_gizmo_measure_badge")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithTag("viewport_gizmo_clearance_badge_0")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithTag("viewport_gizmo_avatar_badge")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
    }

    @Test
    fun modeBarClearsOrbitalCanopyAndParcelAudioBarOnIntersectingWidths() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                pivotScreenX = 480f,
                pivotScreenY = 300f,
            ),
        )
        val clearance = ShellTopLeadingClearance(
            heightDp = 128.dp,
            occupiedWidthDp = 446.dp,
            contentStartOffsetDp = 74.dp,
            includesTopSafeArea = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalShellTopLeadingClearance provides clearance) {
                    Box(modifier = Modifier.size(960.dp, 600.dp)) {
                        ViewportGizmoOverlay(
                            stateFlow = stateFlow,
                            visible = true,
                            safeDrawingInsets = WindowInsets(top = 24.dp),
                            topHudClearance = 66.dp,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("viewport_gizmo_mode_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected intersecting viewport_gizmo_mode_bar top (${bounds.top}) to clear ParcelAudioBar bottom (128.dp)",
            bounds.top.value >= 128f,
        )
    }

    @Test
    fun modeBarKeepsBaselineTopClearanceWhenNonIntersectingOnWideViewport() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                pivotScreenX = 640f,
                pivotScreenY = 400f,
            ),
        )
        val clearance = ShellTopLeadingClearance(
            heightDp = 128.dp,
            occupiedWidthDp = 360.dp,
            contentStartOffsetDp = 74.dp,
            includesTopSafeArea = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalShellTopLeadingClearance provides clearance) {
                    Box(modifier = Modifier.size(1280.dp, 800.dp)) {
                        ViewportGizmoOverlay(
                            stateFlow = stateFlow,
                            visible = true,
                            safeDrawingInsets = WindowInsets(top = 24.dp),
                            topHudClearance = 66.dp,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("viewport_gizmo_mode_bar").getUnclippedBoundsInRoot()
        assertEquals(
            "Expected non-intersecting viewport_gizmo_mode_bar to stay at 24dp status + 66dp baseline = 90dp",
            90f,
            bounds.top.value,
            2f,
        )
    }
}
