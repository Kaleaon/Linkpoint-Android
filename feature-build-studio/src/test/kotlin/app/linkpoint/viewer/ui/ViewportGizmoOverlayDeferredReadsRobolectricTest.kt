package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.MeasurePinId
import app.linkpoint.viewer.world.shared.ProjectedAvatarSilhouette
import app.linkpoint.viewer.world.shared.ProjectedAxisHandle
import app.linkpoint.viewer.world.shared.ProjectedClearanceSpan
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedHiddenSelectionOutline
import app.linkpoint.viewer.world.shared.ProjectedJointPin
import app.linkpoint.viewer.world.shared.ProjectedLightRadiusSphere
import app.linkpoint.viewer.world.shared.ProjectedMeasurePin
import app.linkpoint.viewer.world.shared.ProjectedMeasureRuler
import app.linkpoint.viewer.world.shared.ProjectedMeasureState
import app.linkpoint.viewer.world.shared.ProjectedRingContour
import app.linkpoint.viewer.world.shared.ProjectedTerrainBrushRing
import app.linkpoint.viewer.world.shared.ProjectedWireframeEdge
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewportGizmoOverlayDeferredReadsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun buildStudioModeDoesNotRecomposeAcross30CoordinateUpdatesAndUpdatesOnStructuralChange() {
        val metrics = ViewportGizmoCompositionMetrics()
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                snapEnabled = false,
                pivotScreenX = 140f,
                pivotScreenY = 260f,
                deltaLabel = "+0.25m X",
                handles = listOf(
                    ProjectedAxisHandle(
                        axis = GizmoAxis.X,
                        originX = 140f,
                        originY = 260f,
                        tipX = 210f,
                        tipY = 260f,
                        worldAxisDir = Vec3(1f, 0f, 0f),
                        worldTangentRef = Vec3(0f, 1f, 0f),
                        depth = 5f,
                    ),
                ),
                lightRadiusSpheres = listOf(
                    ProjectedLightRadiusSphere(
                        localId = 42L,
                        centerWorld = Vec3(10f, 10f, 20f),
                        radiusMeters = 6.5f,
                        colorR = 1f,
                        colorG = 0.8f,
                        colorB = 0.4f,
                        intensity = 1f,
                        rings = listOf(ProjectedRingContour(points = listOf(100f to 200f, 160f to 220f))),
                        labelScreenX = 160f,
                        labelScreenY = 220f,
                    ),
                ),
                hiddenSelectionOutlines = listOf(
                    ProjectedHiddenSelectionOutline(
                        localId = 7L,
                        edges = listOf(ProjectedWireframeEdge(110f, 210f, 170f, 250f)),
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalViewportGizmoCompositionMetrics provides metrics) {
                    Box(modifier = Modifier.size(412.dp, 844.dp)) {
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
        }

        composeRule.waitForIdle()
        val initialCompositions = metrics.overlayCompositions
        val initialDeltaBounds = composeRule.onNodeWithTag("viewport_gizmo_delta_badge").getUnclippedBoundsInRoot()
        val initialLightBounds = composeRule.onNodeWithTag("viewport_gizmo_light_radius_badge_42").getUnclippedBoundsInRoot()

        repeat(30) { frame ->
            val dx = (frame + 1) * 4f
            val dy = (frame + 1) * 3f
            stateFlow.value = stateFlow.value.copy(
                pivotScreenX = 140f + dx,
                pivotScreenY = 260f + dy,
                hoveredHandle = if (frame % 2 == 0) GizmoHandleId.Axis(GizmoAxis.X) else null,
                handles = listOf(
                    ProjectedAxisHandle(
                        axis = GizmoAxis.X,
                        originX = 140f + dx,
                        originY = 260f + dy,
                        tipX = 210f + dx,
                        tipY = 260f + dy,
                        worldAxisDir = Vec3(1f, 0f, 0f),
                        worldTangentRef = Vec3(0f, 1f, 0f),
                        depth = 5f,
                    ),
                ),
                lightRadiusSpheres = listOf(
                    stateFlow.value.lightRadiusSpheres.first().copy(
                        rings = listOf(
                            ProjectedRingContour(points = listOf((100f + dx) to (200f + dy), (160f + dx) to (220f + dy))),
                        ),
                        labelScreenX = 160f + dx,
                        labelScreenY = 220f + dy,
                    ),
                ),
                hiddenSelectionOutlines = listOf(
                    ProjectedHiddenSelectionOutline(
                        localId = 7L,
                        edges = listOf(ProjectedWireframeEdge(110f + dx, 210f + dy, 170f + dx, 250f + dy)),
                    ),
                ),
            )
            composeRule.waitForIdle()
        }

        assertEquals(
            "Build Studio gizmo overlay must not recompose across 30 coordinate-only updates",
            0,
            metrics.overlayCompositions - initialCompositions,
        )
        val movedDeltaBounds = composeRule.onNodeWithTag("viewport_gizmo_delta_badge").getUnclippedBoundsInRoot()
        val movedLightBounds = composeRule.onNodeWithTag("viewport_gizmo_light_radius_badge_42").getUnclippedBoundsInRoot()
        assertNotEquals(initialDeltaBounds.left, movedDeltaBounds.left)
        assertNotEquals(initialLightBounds.left, movedLightBounds.left)

        // Structural change (mode switch + delta label update) updates UI and semantics immediately.
        stateFlow.value = stateFlow.value.copy(
            mode = GizmoMode.ROTATE,
            deltaLabel = "+15.0° Y",
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gizmo_mode_rotate").assertIsSelected()
        val _ = composeRule.onNodeWithTag("viewport_gizmo_delta_badge")
            .assertIsDisplayed()
            .assertTextEquals("+15.0° Y")
    }

    @Test
    fun poserModeDoesNotRecomposeAcross30CoordinateUpdates() {
        val metrics = ViewportGizmoCompositionMetrics()
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = true,
                pivotScreenX = 180f,
                pivotScreenY = 300f,
                deltaLabel = "+12.0° Pitch",
                jointPins = listOf(
                    ProjectedJointPin(
                        boneName = "mHead",
                        displayName = "Head",
                        screenX = 180f,
                        screenY = 240f,
                        depth = 4f,
                        selected = true,
                        hasOverride = true,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalViewportGizmoCompositionMetrics provides metrics) {
                    Box(modifier = Modifier.size(412.dp, 844.dp)) {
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
        }

        composeRule.waitForIdle()
        val initialCompositions = metrics.overlayCompositions

        repeat(30) { frame ->
            val dx = (frame + 1) * 3f
            val dy = (frame + 1) * 2f
            stateFlow.value = stateFlow.value.copy(
                pivotScreenX = 180f + dx,
                pivotScreenY = 300f + dy,
                jointPins = listOf(
                    ProjectedJointPin(
                        boneName = "mHead",
                        displayName = "Head",
                        screenX = 180f + dx,
                        screenY = 240f + dy,
                        depth = 4f,
                        selected = true,
                        hasOverride = true,
                    ),
                ),
            )
            composeRule.waitForIdle()
        }

        assertEquals(
            "Poser gizmo overlay must not recompose across 30 coordinate-only updates",
            0,
            metrics.overlayCompositions - initialCompositions,
        )
    }

    @Test
    fun measureModeDoesNotRecomposeAcross30CoordinateUpdates() {
        val metrics = ViewportGizmoCompositionMetrics()
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                mode = GizmoMode.MEASURE,
                measureState = ProjectedMeasureState(
                    ruler = ProjectedMeasureRuler(
                        pointA = ProjectedMeasurePin(MeasurePinId.POINT_A, Vec3.ZERO, 100f, 300f, 4f),
                        pointB = ProjectedMeasurePin(MeasurePinId.POINT_B, Vec3(2f, 0f, 0f), 220f, 300f, 4f),
                        hasSegment = true,
                        midpointScreenX = 160f,
                        midpointScreenY = 300f,
                        totalMeters = 2.0f,
                        deltaX = 2.0f,
                        deltaY = 0f,
                        deltaZ = 0f,
                    ),
                    clearanceSpans = listOf(
                        ProjectedClearanceSpan(
                            fromLocalId = 1L,
                            toLocalId = 2L,
                            axis = GizmoAxis.Z,
                            gapMeters = 2.15f,
                            startWorld = Vec3.ZERO,
                            endWorld = Vec3(0f, 0f, 2.15f),
                            startScreenX = 140f,
                            startScreenY = 400f,
                            endScreenX = 140f,
                            endScreenY = 240f,
                            midpointScreenX = 140f,
                            midpointScreenY = 320f,
                        ),
                    ),
                    avatarSilhouette = ProjectedAvatarSilhouette(
                        anchorWorld = Vec3.ZERO,
                        heightMeters = 1.85f,
                        shoulderWidthMeters = 0.45f,
                        footScreenX = 200f,
                        footScreenY = 420f,
                        headScreenX = 200f,
                        headScreenY = 260f,
                        shoulderLeftScreenX = 185f,
                        shoulderLeftScreenY = 295f,
                        shoulderRightScreenX = 215f,
                        shoulderRightScreenY = 295f,
                        hipLeftScreenX = 190f,
                        hipLeftScreenY = 350f,
                        hipRightScreenX = 210f,
                        hipRightScreenY = 350f,
                        screenHeightPx = 160f,
                        clearanceInsufficient = false,
                    ),
                    showAvatarSilhouette = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalViewportGizmoCompositionMetrics provides metrics) {
                    Box(modifier = Modifier.size(412.dp, 844.dp)) {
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
        }

        composeRule.waitForIdle()
        val initialCompositions = metrics.overlayCompositions
        val initialMeasureBounds = composeRule.onNodeWithTag("viewport_gizmo_measure_badge").getUnclippedBoundsInRoot()

        repeat(30) { frame ->
            val dx = (frame + 1) * 3f
            val dy = (frame + 1) * 2f
            val currentMeasure = stateFlow.value.measureState!!
            val currentRuler = currentMeasure.ruler!!
            val currentSpan = currentMeasure.clearanceSpans.first()
            val currentAvatar = currentMeasure.avatarSilhouette!!
            stateFlow.value = stateFlow.value.copy(
                measureState = currentMeasure.copy(
                    ruler = currentRuler.copy(
                        pointA = currentRuler.pointA!!.copy(screenX = 100f + dx, screenY = 300f + dy),
                        pointB = currentRuler.pointB!!.copy(screenX = 220f + dx, screenY = 300f + dy),
                        midpointScreenX = 160f + dx,
                        midpointScreenY = 300f + dy,
                    ),
                    clearanceSpans = listOf(
                        currentSpan.copy(
                            startScreenX = 140f + dx,
                            startScreenY = 400f + dy,
                            endScreenX = 140f + dx,
                            endScreenY = 240f + dy,
                            midpointScreenX = 140f + dx,
                            midpointScreenY = 320f + dy,
                        ),
                    ),
                    avatarSilhouette = currentAvatar.copy(
                        footScreenX = 200f + dx,
                        footScreenY = 420f + dy,
                        headScreenX = 200f + dx,
                        headScreenY = 260f + dy,
                    ),
                ),
            )
            composeRule.waitForIdle()
        }

        assertEquals(
            "Measure gizmo overlay must not recompose across 30 coordinate-only updates",
            0,
            metrics.overlayCompositions - initialCompositions,
        )
        val movedMeasureBounds = composeRule.onNodeWithTag("viewport_gizmo_measure_badge").getUnclippedBoundsInRoot()
        assertNotEquals(initialMeasureBounds.left, movedMeasureBounds.left)
    }

    @Test
    fun terrainSculptModeDoesNotRecomposeAcross30CoordinateUpdates() {
        val metrics = ViewportGizmoCompositionMetrics()
        val stateFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                terrainBrush = ProjectedTerrainBrushRing(
                    centerWorld = Vec3(128f, 128f, 22.5f),
                    centerScreenX = 160f,
                    centerScreenY = 360f,
                    radiusMeters = 4.0f,
                    outerRingPoints = listOf(120f to 360f, 200f to 360f, 160f to 320f),
                    innerRingPoints = listOf(140f to 360f, 180f to 360f, 160f to 340f),
                    actionLabel = "Raise",
                    isActiveStroke = false,
                    isSampleMode = false,
                    isBlocked = false,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalViewportGizmoCompositionMetrics provides metrics) {
                    Box(modifier = Modifier.size(412.dp, 844.dp)) {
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
        }

        composeRule.waitForIdle()
        val initialCompositions = metrics.overlayCompositions
        val initialBrushBounds = composeRule.onNodeWithTag("viewport_terrain_brush_badge").getUnclippedBoundsInRoot()

        repeat(30) { frame ->
            val dx = (frame + 1) * 4f
            val dy = (frame + 1) * 2f
            val currentBrush = stateFlow.value.terrainBrush!!
            stateFlow.value = stateFlow.value.copy(
                terrainBrush = currentBrush.copy(
                    centerWorld = Vec3(128f + dx * 0.1f, 128f + dy * 0.1f, 22.5f + frame * 0.2f),
                    centerScreenX = 160f + dx,
                    centerScreenY = 360f + dy,
                    outerRingPoints = listOf((120f + dx) to (360f + dy), (200f + dx) to (360f + dy), (160f + dx) to (320f + dy)),
                    innerRingPoints = listOf((140f + dx) to (360f + dy), (180f + dx) to (360f + dy), (160f + dx) to (340f + dy)),
                    isActiveStroke = frame % 2 == 0,
                ),
            )
            composeRule.waitForIdle()
        }

        assertEquals(
            "Terrain Sculpt gizmo overlay must not recompose across 30 coordinate-only updates",
            0,
            metrics.overlayCompositions - initialCompositions,
        )
        val movedBrushBounds = composeRule.onNodeWithTag("viewport_terrain_brush_badge").getUnclippedBoundsInRoot()
        assertNotEquals(initialBrushBounds.left, movedBrushBounds.left)
    }
}
