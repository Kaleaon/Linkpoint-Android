package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.core.net.DiagnosticError
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.LCARS_PANEL_SPINE_TAG
import app.linkpoint.viewer.ui.components.LcarsPanelSpineTopSweepBarHeightKey
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID
import kotlin.math.PI

@RunWith(RobolectricTestRunner::class)
class SoundRadarOverlayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun radarOverlayPassesTouchesThroughToUnderlyingViewportAndRespectsClearances() {
        var viewportClicks = 0
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = (PI / 2.0).toFloat(),
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 8f,
                    intensity = 0.8f,
                    label = "Alice",
                ),
                SoundRadarBlip(
                    id = "sound:2",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = -(PI / 3.0).toFloat(),
                    distanceMeters = 5f,
                    intensity = 0.6f,
                    label = "Fountain",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("underlying_viewport")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                        extraHudPadH = 12.dp,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val canvasNode = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        val canvasBounds = canvasNode.getUnclippedBoundsInRoot()

        assertTrue("Ring stays below top HUD clearance", canvasBounds.top >= 80.dp)
        assertTrue("Ring stays above bottom HUD clearance", canvasBounds.bottom <= 680.dp)
        assertTrue("Ring width is positive", canvasBounds.width >= 112.dp)
        assertTrue("Ring height matches width", canvasBounds.height == canvasBounds.width)

        // Clicking directly over the radar overlay must pass straight through to the 3D viewport
        val _ = composeRule.onNodeWithTag("underlying_viewport").performClick()
        assertEquals(1, viewportClicks)
    }

    @Test
    fun radarOverlayHidesCompletelyWhenVisibleIsFalse() {
        val blipsFlow = MutableStateFlow(emptyList<SoundRadarBlip>())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundRadarOverlay(
                    blipsFlow = blipsFlow,
                    visible = false,
                    hudTopClearance = 72.dp,
                    hudBottomClearance = 96.dp,
                )
            }
        }

        composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun azimuthToCanvasDegreesMapsFrontToTopAndRightToThreeOClock() {
        assertEquals(-90f, soundRadarAzimuthToCanvasDeg(0f), 1e-3f)
        assertEquals(0f, soundRadarAzimuthToCanvasDeg((PI / 2.0).toFloat()), 1e-3f)
        assertEquals(-180f, soundRadarAzimuthToCanvasDeg((-PI / 2.0).toFloat()), 1e-3f)
        assertEquals(90f, soundRadarAzimuthToCanvasDeg(PI.toFloat()), 1e-3f)
    }

    @Test
    fun modeSelectorRendersAccessibleChipsAndUpdatesSelectedMode() {
        var selected = SoundRadarMode.AUTO_WHEN_MUTED
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundRadarModeSelector(
                    selectedMode = selected,
                    onSelectMode = { selected = it },
                    tagPrefix = "test_radar_mode",
                    showSummary = true,
                )
            }
        }

        val offChip = composeRule.onNodeWithTag("test_radar_mode_off")
        val autoChip = composeRule.onNodeWithTag("test_radar_mode_auto")
        val alwaysChip = composeRule.onNodeWithTag("test_radar_mode_always")

        val _ = offChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = autoChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = alwaysChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val _ = alwaysChip.performClick()
        assertEquals(SoundRadarMode.ALWAYS_ON, selected)

        val _ = offChip.performClick()
        assertEquals(SoundRadarMode.OFF, selected)
    }

    @Test
    fun radarOverlayRendersActiveBlipsAndElevationChevronsInStandardAndVoidThemes() {
        var standardClicks = 0
        var voidClicks = 0
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:above",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.05f,
                    label = "Quiet Speaker Above",
                ),
                SoundRadarBlip(
                    id = "avatar:below",
                    kind = SoundRadarBlipKind.AVATAR_SOUND,
                    azimuthRad = (PI / 2.0).toFloat(),
                    elevationRad = -(PI / 3.0).toFloat(),
                    distanceMeters = 4f,
                    intensity = 0.9f,
                    label = "Footsteps Below",
                ),
                SoundRadarBlip(
                    id = "object:above",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = (-PI / 2.0).toFloat(),
                    elevationRad = (PI / 4.0).toFloat(),
                    distanceMeters = 10f,
                    intensity = 0.5f,
                    label = "Chime Above",
                ),
            ),
        )

        composeRule.setContent {
            Column {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.size(360.dp, 360.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("standard_viewport")
                                .clickable { standardClicks++ },
                        )
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 32.dp,
                            hudBottomClearance = 32.dp,
                        )
                    }
                }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                    Box(modifier = Modifier.size(360.dp, 360.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("void_viewport")
                                .clickable { voidClicks++ },
                        )
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 32.dp,
                            hudBottomClearance = 32.dp,
                        )
                    }
                }
            }
        }

        val canvases = composeRule.onAllNodesWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
        val _ = canvases.assertCountEquals(2)
        val _ = canvases[0].assertIsDisplayed()
        val _ = canvases[1].assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("standard_viewport").performClick()
        val _ = composeRule.onNodeWithTag("void_viewport").performClick()
        assertEquals(1, standardClicks)
        assertEquals(1, voidClicks)
    }

    @Test
    fun radarOverlayLandscapeAtMaxPaddingDoesNotDoubleApplyInsetsWithOrWithoutDockedDrawer() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        val containerWidth = 800.dp
        val containerHeight = 360.dp
        val hudTopClearance = 80.dp
        val hudBottomClearance = 104.dp
        val extraHudPadH = 24.dp // 30% max padding (0.30f * 80dp)
        var trailingDrawerClearance by mutableStateOf(0.dp)
        val blipsFlow = MutableStateFlow(emptyList<SoundRadarBlip>())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(containerWidth, containerHeight)) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = hudTopClearance,
                        hudBottomClearance = hudBottomClearance,
                        extraHudPadH = extraHudPadH,
                        trailingDrawerClearance = trailingDrawerClearance,
                    )
                }
            }
        }

        // Without a docked drawer: end inset preserves 8.dp + extraHudPadH (32.dp)
        val noDrawerBounds = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        assertEquals(8f + 24f, noDrawerBounds.left.value, 0.5f)
        assertEquals(hudTopClearance.value, noDrawerBounds.top.value, 0.5f)
        assertEquals(hudBottomClearance.value, (containerHeight - noDrawerBounds.bottom).value, 0.5f)
        assertEquals(
            maxOf(8.dp + extraHudPadH, 0.dp).value,
            (containerWidth - noDrawerBounds.right).value,
            0.5f,
        )

        // With a docked drawer: end inset uses trailingDrawerClearance directly without re-adding 8.dp + extraHudPadH
        composeRule.runOnIdle { trailingDrawerClearance = 280.dp }
        composeRule.waitForIdle()
        val dockedDrawerBounds = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        assertEquals(8f + 24f, dockedDrawerBounds.left.value, 0.5f)
        assertEquals(hudTopClearance.value, dockedDrawerBounds.top.value, 0.5f)
        assertEquals(hudBottomClearance.value, (containerHeight - dockedDrawerBounds.bottom).value, 0.5f)
        assertEquals(
            maxOf(8.dp + extraHudPadH, 280.dp).value,
            (containerWidth - dockedDrawerBounds.right).value,
            0.5f,
        )
    }

    @Test
    fun radarOverlayRendersCyberpunkOctagonalReticlePreservingPassthroughClearancesAndFootprint() {
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var viewportClicks = 0
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:cyberpunk",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "Netrunner",
                ),
                SoundRadarBlip(
                    id = "object:cyberpunk",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = (PI / 4.0).toFloat(),
                    elevationRad = -(PI / 3.0).toFloat(),
                    distanceMeters = 10f,
                    intensity = 0.55f,
                    label = "Drone",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("cyberpunk_underlying_viewport")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                        extraHudPadH = 12.dp,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val cyberpunkBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Cyberpunk ring stays below top HUD clearance", cyberpunkBounds.top >= 80.dp)
        assertTrue("Cyberpunk ring stays above bottom HUD clearance", cyberpunkBounds.bottom <= 680.dp)
        assertTrue("Cyberpunk ring width is positive", cyberpunkBounds.width >= 112.dp)
        assertEquals("Cyberpunk ring stays square", cyberpunkBounds.width, cyberpunkBounds.height)

        val _ = composeRule.onNodeWithTag("cyberpunk_underlying_viewport").performClick()
        assertEquals("Cyberpunk radar overlay must remain touch-passthrough", 1, viewportClicks)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals("Outer radar footprint width must match across packs", defaultBounds.width, cyberpunkBounds.width)
        assertEquals("Outer radar footprint height must match across packs", defaultBounds.height, cyberpunkBounds.height)
    }

    @Test
    fun radarOverlayRendersArtDecoSteppedReticlePreservingPassthroughClearancesAndFootprint() {
        var layout by mutableStateOf(LayoutPacks.RULE_RAIL)
        var viewportClicks = 0
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:deco",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "Gatsby",
                ),
                SoundRadarBlip(
                    id = "object:deco",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = (PI / 4.0).toFloat(),
                    elevationRad = -(PI / 3.0).toFloat(),
                    distanceMeters = 10f,
                    intensity = 0.55f,
                    label = "Gramophone",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("deco"), layout = layout) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("art_deco_underlying_viewport")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                        extraHudPadH = 12.dp,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val artDecoBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Art Deco ring stays below top HUD clearance", artDecoBounds.top >= 80.dp)
        assertTrue("Art Deco ring stays above bottom HUD clearance", artDecoBounds.bottom <= 680.dp)
        assertTrue("Art Deco ring width is positive", artDecoBounds.width >= 112.dp)
        assertEquals("Art Deco ring stays square", artDecoBounds.width, artDecoBounds.height)

        val _ = composeRule.onNodeWithTag("art_deco_underlying_viewport").performClick()
        assertEquals("Art Deco radar overlay must remain touch-passthrough", 1, viewportClicks)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals("Outer radar footprint width must match across packs", defaultBounds.width, artDecoBounds.width)
        assertEquals("Outer radar footprint height must match across packs", defaultBounds.height, artDecoBounds.height)
    }

    @Test
    fun radarOverlaySuppressesRingAndPillsInEditArImeAndModalModesWhileKeepingActiveObstacleStatePassthrough() {
        var viewportClicks = 0
        var hud2dEditLayoutMode by mutableStateOf(false)
        var showArPassthroughHud by mutableStateOf(false)
        var imeVisible by mutableStateOf(false)
        var anyNonEditOverlayOpen by mutableStateOf(false)
        val speakerId = java.util.UUID.randomUUID()
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:$speakerId",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = (-PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 9f,
                    intensity = 0.9f,
                    label = "Morgan",
                    sourceId = speakerId,
                    captionText = "Meet by the fountain!",
                    captionTimestampMs = 10_000L,
                    captionIsLive = true,
                ),
            ),
        )
        val activeObstacles = listOf(
            HudRect(left = 12f, top = 210f, right = 152f, bottom = 340f), // Movement Pad
            HudRect(left = 630f, top = 70f, right = 790f, bottom = 210f), // Minimap
        )

        composeRule.setContent {
            val suppressed = resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = false,
                showArPassthroughHud = showArPassthroughHud,
                imeVisible = imeVisible,
                anyNonEditOverlayOpen = anyNonEditOverlayOpen,
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(800.dp, 360.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("obstacle_radar_viewport")
                            .clickable { viewportClicks++ },
                    )
                    if (!showArPassthroughHud) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = !suppressed,
                            hudTopClearance = 66.dp,
                            hudBottomClearance = 70.dp,
                            showRadarRing = true,
                            showEdgeVoiceCaptionPills = true,
                            obstacleRects = activeObstacles,
                            editPreviewMode = hud2dEditLayoutMode,
                        )
                    }
                }
            }
        }

        // Active state renders both ring and pills canvas and remains touch-passthrough.
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("obstacle_radar_viewport").performClick()
        assertEquals(1, viewportClicks)

        // 2D HUD edit mode with no non-edit overlay keeps a live preview and renders preview lanes.
        composeRule.runOnIdle { hud2dEditLayoutMode = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("obstacle_radar_viewport").performClick()
        assertEquals(2, viewportClicks)

        // Opening a non-edit modal overlay during 2D HUD edit mode suppresses the preview.
        composeRule.runOnIdle { anyNonEditOverlayOpen = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertDoesNotExist()

        // AR passthrough suppresses both canvases.
        composeRule.runOnIdle {
            anyNonEditOverlayOpen = false
            hud2dEditLayoutMode = false
            showArPassthroughHud = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertDoesNotExist()

        // IME visible suppresses both canvases.
        composeRule.runOnIdle {
            showArPassthroughHud = false
            imeVisible = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertDoesNotExist()

        // Open modal overlay suppresses both canvases.
        composeRule.runOnIdle {
            imeVisible = false
            anyNonEditOverlayOpen = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertDoesNotExist()

        // Returning to 3D viewport restores both canvases and touch-passthrough.
        composeRule.runOnIdle { anyNonEditOverlayOpen = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("obstacle_radar_viewport").performClick()
        assertEquals(3, viewportClicks)
    }

    @Test
    fun worldScreenStateRendersSoundRadarEditPreviewAndSuppressesOnConcurrentModals() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var worldState: WorldScreenState
        var dockedViewportHostActive by mutableStateOf(false)
        var showArPassthroughHud by mutableStateOf(false)
        var layoutEditorClicks = 0
        var blipActions = 0
        val sourceId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001")
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "sound:edit_preview",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 5f,
                    intensity = 0.85f,
                    label = "Ambient Fountain",
                    sourceId = sourceId,
                    mixerSourceKey = sourceId,
                ),
            ),
        )
        var observedRadarSuppressed = true
        var observedSoundRadarVisible = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                worldState = rememberTestWorldScreenState(app = app, renderer = renderer)
                val radarSuppressed = resolveSoundRadarOverlaySuppressed(
                    zenMode = worldState.zenMode,
                    capturing360 = worldState.capturing360,
                    dockedViewportHostActive = dockedViewportHostActive,
                    showArPassthroughHud = showArPassthroughHud,
                    imeVisible = worldState.imeVisible,
                    anyNonEditOverlayOpen = worldState.anyNon2dEditOverlayOpen,
                )
                val soundRadarVisible = !radarSuppressed &&
                    (
                        worldState.audioSettings.isSoundRadarActive ||
                            worldState.effectiveShowEdgeVoiceCaptionPills ||
                            (worldState.hud2dEditLayoutMode && worldState.hudVisibility.showSoundRadar)
                        )
                observedRadarSuppressed = radarSuppressed
                observedSoundRadarVisible = soundRadarVisible

                Box(modifier = Modifier.size(800.dp, 360.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("hud_2d_edit_layout_surface")
                            .clickable { layoutEditorClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = soundRadarVisible,
                        hudTopClearance = 66.dp,
                        hudBottomClearance = 70.dp,
                        showRadarRing = worldState.audioSettings.isSoundRadarActive ||
                            (worldState.hud2dEditLayoutMode && worldState.hudVisibility.showSoundRadar),
                        showEdgeVoiceCaptionPills = worldState.effectiveShowEdgeVoiceCaptionPills,
                        editPreviewMode = worldState.hud2dEditLayoutMode,
                        onOpenMixer = { blipActions++ },
                    )
                }
            }
        }

        // Entering 2D HUD edit mode with showSoundRadar enabled and no other blocking overlay
        // keeps anyOverlayOpen == true for input/focus suppression while keeping the preview visible.
        composeRule.runOnUiThread {
            worldState.hudVisibility = HudClusterVisibilitySettings.DEFAULT.copy(
                soundRadarMode = SoundRadarMode.ALWAYS_ON,
            )
            worldState.hud2dEditLayoutMode = true
        }
        composeRule.waitForIdle()
        assertTrue("anyOverlayOpen must remain true during 2D HUD edit mode", worldState.anyOverlayOpen)
        assertFalse("anyNon2dEditOverlayOpen must remain false when only 2D HUD edit mode is active", worldState.anyNon2dEditOverlayOpen)
        assertFalse("radarSuppressed must be false in clean 2D HUD edit mode", observedRadarSuppressed)
        assertTrue("soundRadarVisible must be true in clean 2D HUD edit mode", observedSoundRadarVisible)
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag("sound_radar_blip_hit_$sourceId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("hud_2d_edit_layout_surface").performClick()
        assertEquals("Touch events must pass through edit preview to the layout editor", 1, layoutEditorClicks)
        assertEquals("Preview blips must remain non-interactive", 0, blipActions)

        // Concurrent HUD menu suppresses the radar preview while keeping 2D edit mode active.
        composeRule.runOnUiThread { worldState.hudMenuOpen = true }
        composeRule.waitForIdle()
        assertTrue(worldState.anyOverlayOpen)
        assertTrue(worldState.anyNon2dEditOverlayOpen)
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)
        composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertDoesNotExist()

        // Concurrent activeError suppresses the radar preview.
        composeRule.runOnUiThread {
            worldState.hudMenuOpen = false
            worldState.activeError = DiagnosticError(
                code = "TELEPORT_FAILED",
                category = "teleport",
                message = "Region offline",
                attempts = 3,
            )
        }
        composeRule.waitForIdle()
        assertTrue(worldState.anyOverlayOpen)
        assertTrue(worldState.anyNon2dEditOverlayOpen)
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)
        composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertDoesNotExist()

        // Concurrent pendingTeleportPrompt suppresses the radar preview.
        composeRule.runOnUiThread {
            worldState.activeError = null
            worldState.pendingTeleportPrompt = SlurlDestination(region = "Sandbox", x = 128, y = 128, z = 25)
        }
        composeRule.waitForIdle()
        assertTrue(worldState.anyOverlayOpen)
        assertTrue(worldState.anyNon2dEditOverlayOpen)
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)
        composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertDoesNotExist()

        // Closing the modal restores the live preview while 2D edit mode remains active.
        composeRule.runOnUiThread { worldState.pendingTeleportPrompt = null }
        composeRule.waitForIdle()
        assertTrue(worldState.anyOverlayOpen)
        assertFalse(worldState.anyNon2dEditOverlayOpen)
        assertFalse(observedRadarSuppressed)
        assertTrue(observedSoundRadarVisible)
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()

        // Zen mode, 360 capture, docked viewport host, AR passthrough, and IME still suppress in 2D edit mode.
        composeRule.runOnUiThread { worldState.zenMode = true }
        composeRule.waitForIdle()
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)

        composeRule.runOnUiThread {
            worldState.zenMode = false
            worldState.capturing360 = true
        }
        composeRule.waitForIdle()
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)

        composeRule.runOnUiThread {
            worldState.capturing360 = false
            dockedViewportHostActive = true
        }
        composeRule.waitForIdle()
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)

        composeRule.runOnUiThread {
            dockedViewportHostActive = false
            showArPassthroughHud = true
        }
        composeRule.waitForIdle()
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)

        composeRule.runOnUiThread {
            showArPassthroughHud = false
            worldState.imeVisible = true
        }
        composeRule.waitForIdle()
        assertTrue(observedRadarSuppressed)
        assertFalse(observedSoundRadarVisible)

        composeRule.runOnUiThread { worldState.imeVisible = false }
        composeRule.waitForIdle()
        assertFalse(observedRadarSuppressed)
        assertTrue(observedSoundRadarVisible)
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun hitTestSoundRadarBlipMatchesNearestInteractiveSoundBlipWithinRadiusAndReturnsNullOutside() {
        val boomboxId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000011")
        val fountainId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000022")
        val voiceId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000033")
        val blips = listOf(
            SoundRadarBlip(
                id = "sound:boombox",
                kind = SoundRadarBlipKind.OBJECT_SOUND,
                azimuthRad = 0f, // top of ring (-90 deg)
                elevationRad = 0f,
                distanceMeters = 3.2f,
                intensity = 0.9f,
                label = "Gesture Boombox",
                sourceId = boomboxId,
                mixerSourceKey = boomboxId,
                looping = true,
            ),
            SoundRadarBlip(
                id = "sound:fountain",
                kind = SoundRadarBlipKind.OBJECT_SOUND,
                azimuthRad = (PI / 2.0).toFloat(), // right of ring (0 deg)
                elevationRad = 0f,
                distanceMeters = 8.0f,
                intensity = 0.4f,
                label = "Fountain Ambience",
                sourceId = fountainId,
                mixerSourceKey = fountainId,
                looping = true,
            ),
            SoundRadarBlip(
                id = "voice:alice",
                kind = SoundRadarBlipKind.VOICE,
                azimuthRad = PI.toFloat(), // bottom of ring (+90 deg)
                elevationRad = 0f,
                distanceMeters = 4.0f,
                intensity = 0.95f,
                label = "Alice",
                sourceId = voiceId,
            ),
        )
        val ringCenter = Offset(150f, 150f)
        val ringRadius = 100f
        val hitRadius = 24f

        // Direct hit on top blip (150, 50)
        val topHit = hitTestSoundRadarBlip(Offset(150f, 52f), blips, ringCenter, ringRadius, hitRadius)
        assertEquals("sound:boombox", topHit?.id)

        // Offset hit within radius of right blip (250, 150)
        val rightHit = hitTestSoundRadarBlip(Offset(238f, 160f), blips, ringCenter, ringRadius, hitRadius)
        assertEquals("sound:fountain", rightHit?.id)

        // Tap at ring center misses all perimeter blips -> null for 3D viewport pass-through
        assertNull(hitTestSoundRadarBlip(ringCenter, blips, ringCenter, ringRadius, hitRadius))

        // Voice blip is not a 3D sound mixer target -> null
        assertNull(hitTestSoundRadarBlip(Offset(150f, 250f), blips, ringCenter, ringRadius, hitRadius))
    }

    @Test
    fun tappingRadarBlipOpensQuickMutePopoverWhileNonBlipTapsPassThroughToViewport() {
        val boomboxId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000099")
        var viewportClicks = 0
        var openMixerCalls = 0
        val overridesFlow = MutableStateFlow(SoundSourceOverrides())
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "sound:boombox",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 3.2f,
                    intensity = 0.85f,
                    label = "Gesture Boombox",
                    sourceId = boomboxId,
                    mixerSourceKey = boomboxId,
                    looping = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("interactive_viewport")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                        sourceOverridesFlow = overridesFlow,
                        onSetSourceGain = { key, gain ->
                            overridesFlow.value = overridesFlow.value.copy(
                                gains = overridesFlow.value.gains + (key to gain),
                                muted = overridesFlow.value.muted - key,
                            )
                        },
                        onToggleSessionMute = { key ->
                            val nextMuted = if (key in overridesFlow.value.muted) {
                                overridesFlow.value.muted - key
                            } else {
                                overridesFlow.value.muted + key
                            }
                            overridesFlow.value = overridesFlow.value.copy(muted = nextMuted)
                        },
                        onOpenMixer = { openMixerCalls++ },
                    )
                }
            }
        }

        // Tapping the center of the viewport passes through when no popover is open.
        val _ = composeRule.onNodeWithTag("interactive_viewport").performClick()
        assertEquals(1, viewportClicks)
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()

        // Tapping the 48dp blip hit target opens the quick-mute popover.
        val blipTarget = composeRule.onNodeWithTag("sound_radar_blip_hit_$boomboxId")
        val _ = blipTarget.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = blipTarget.performClick()

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Gesture Boombox").assertIsDisplayed()
        val muteBtn = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG)
        val openMixerBtn = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG)
        val closeBtn = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_CLOSE_TEST_TAG)
        val _ = muteBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = openMixerBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = closeBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        // 1-tap Mute Session toggles session mute override locally.
        val _ = muteBtn.performClick()
        assertTrue(overridesFlow.value.isMuted(boomboxId))

        // Tapping Open Mixer invokes callback and dismisses popover.
        val _ = openMixerBtn.performClick()
        assertEquals(1, openMixerCalls)
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()

        // Re-open and verify outside tap dismisses popover.
        val _ = blipTarget.performClick()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_DISMISS_TEST_TAG).performTouchInput { click(Offset(2f, 2f)) }
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun quickMuteDismissesWhenSelectedSourceDisappearsAndDoesNotReviveOnReplacement() {
        val oldSource = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000099")
        val newSource = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000099")
        val original = SoundRadarBlip(
            id = "sound:reused",
            kind = SoundRadarBlipKind.OBJECT_SOUND,
            azimuthRad = 0f,
            elevationRad = 0f,
            distanceMeters = 4f,
            intensity = 0.8f,
            label = "Previous source",
            sourceId = oldSource,
            mixerSourceKey = oldSource,
        )
        val blipsFlow = MutableStateFlow(listOf(original))
        val actions = mutableListOf<UUID>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                        onToggleSessionMute = { actions += it },
                    )
                }
            }
        }
        val _ = composeRule.onNodeWithTag("sound_radar_blip_hit_$oldSource").performClick()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()

        // A reused display identifier with a different mixer identity cannot inherit selection.
        composeRule.runOnIdle {
            blipsFlow.value = listOf(original.copy(sourceId = newSource, mixerSourceKey = newSource, label = "Replacement"))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("sound_radar_blip_hit_$newSource").performClick()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()

        // Disconnect/region transitions publish an empty list.
        composeRule.runOnIdle { blipsFlow.value = emptyList() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        composeRule.runOnIdle { blipsFlow.value = listOf(original.copy(sourceId = newSource, mixerSourceKey = newSource)) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        assertTrue(actions.isEmpty())
    }

    @Test
    fun editPreviewLanesResolveSharpZeroCornerOneDpStrokeInBrutalistAndRoundedInDefault() {
        var layout by mutableStateOf(LayoutPacks.BRUTALIST)
        var observedLook: ResolvedLook? = null
        val blipsFlow = MutableStateFlow(emptyList<SoundRadarBlip>())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
            ) {
                observedLook = LocalLinkpointLook.current
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                        editPreviewMode = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()
        val brutalistStyle = resolveSoundRadarEditPreviewLaneStyle(requireNotNull(observedLook))
        assertEquals(0.dp, brutalistStyle.cornerRadius)
        assertEquals(1.dp, brutalistStyle.strokeWidth)

        composeRule.runOnUiThread {
            layout = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()
        val defaultStyle = resolveSoundRadarEditPreviewLaneStyle(requireNotNull(observedLook))
        assertEquals(10.dp, defaultStyle.cornerRadius)
        assertEquals(1.5.dp, defaultStyle.strokeWidth)

        composeRule.runOnUiThread {
            layout = LayoutPacks.CYBERPUNK
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()
        val cyberpunkStyle = resolveSoundRadarEditPreviewLaneStyle(requireNotNull(observedLook))
        assertEquals(0.dp, cyberpunkStyle.cornerRadius)
        assertEquals(requireNotNull(observedLook).hudOverlayBorderWidth, cyberpunkStyle.strokeWidth)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun quickMutePopoverHostsModalFocusRestoresBlipFocusAndClosesOnEscapeOrRightSoftKey() {
        val boomboxId = UUID.fromString("aaaaaaaa-0000-4000-8000-0000000000aa")
        val softKeyHost = SoftKeyHost()
        var chatSoftKeyInvocations = 0
        val overridesFlow = MutableStateFlow(SoundSourceOverrides())
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "sound:boombox_focus",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 4.5f,
                    intensity = 0.8f,
                    label = "DJ Boombox",
                    sourceId = boomboxId,
                    mixerSourceKey = boomboxId,
                    looping = true,
                ),
            ),
        )
        val keypadState = KeypadModeState(
            hasNoTouchscreen = true,
            hasDpadNavigation = true,
            has12KeyKeyboard = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides keypadState,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RegisterSoftKeys(
                        right = SoftKeyAction(
                            label = "Chat",
                            sound = null,
                            onInvoke = { chatSoftKeyInvocations++ },
                        ),
                    )
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 80.dp,
                            hudBottomClearance = 120.dp,
                            sourceOverridesFlow = overridesFlow,
                            onSetSourceGain = { key, gain ->
                                overridesFlow.value = overridesFlow.value.copy(
                                    gains = overridesFlow.value.gains + (key to gain),
                                    muted = overridesFlow.value.muted - key,
                                )
                            },
                            onToggleSessionMute = { key ->
                                val nextMuted = if (key in overridesFlow.value.muted) {
                                    overridesFlow.value.muted - key
                                } else {
                                    overridesFlow.value.muted + key
                                }
                                overridesFlow.value = overridesFlow.value.copy(muted = nextMuted)
                            },
                            onOpenMixer = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Focus the interactive radar blip and open the quick-mute popover.
        val blipTarget = composeRule.onNodeWithTag("sound_radar_blip_hit_$boomboxId")
        val _ = blipTarget.assert(isFocusable())
        val _ = blipTarget.requestFocus()
        composeRule.waitForIdle()
        val _ = blipTarget.assertIsFocused()

        val _ = blipTarget.performClick()
        composeRule.waitForIdle()

        // Popover renders inside AccessibleModalOverlayHost with paneTitle, focusable heading, and Close right soft key.
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_DISMISS_TEST_TAG)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        val _ = composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "DJ Boombox"),
        ).assertIsDisplayed()
        val titleHeading = composeRule.onNodeWithText("DJ Boombox")
        val _ = titleHeading.assertIsDisplayed().assert(isHeading()).assertIsFocused()
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextContains("Close")

        // Tapping empty space inside the popover card must not dismiss it.
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).performTouchInput { click(Offset(2f, 2f)) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()

        // Right soft key closes the popover without invoking background Chat and restores focus to the triggering blip.
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        assertEquals(0, chatSoftKeyInvocations)
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        val _ = blipTarget.assertIsFocused()

        // Re-open and verify hardware Escape dismisses the popover and restores focus to the triggering blip.
        val _ = blipTarget.performClick()
        composeRule.waitForIdle()
        val _ = titleHeading.assertIsDisplayed().assertIsFocused()
        val _ = titleHeading.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        val _ = blipTarget.assertIsFocused()
    }

    @Test
    fun macAquaCaptionPillsMeetWcagContrastAcrossAllPalettesAndGlassModes() {
        val aquaPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
        }
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", aquaPacks.isNotEmpty())
        val failures = mutableListOf<String>()

        for (pack in aquaPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${pack.key}/${palette.key}(glass=$glassEnabled)"
                    val pillColors = resolveSoundRadarCaptionPillContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        glassEnabled = glassEnabled,
                    )
                    if (!glassEnabled && pillColors.fill.alpha != 1f) {
                        failures += "$tag: expected opaque alpha 1.0f, got ${pillColors.fill.alpha}"
                    }
                    val porcelainHighlight = if (extra.isLight) cs.surfaceContainerLowest else extra.specularHighlight
                    val gel = resolveMacAquaGelStyle(
                        containerColor = pillColors.fill,
                        primary = cs.primary,
                        scrim = cs.scrim,
                        specularHighlight = extra.specularHighlight,
                        foreground = cs.onSurface,
                        alternateForeground = cs.onPrimaryContainer,
                        minContrastRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                    val envelope = resolveMacAquaPorcelainEnvelope(
                        fill = pillColors.fill,
                        highlight = porcelainHighlight,
                        shadow = cs.scrim,
                        specularPeak = gel.specularPeakSurface,
                        isLight = extra.isLight,
                        glassEnabled = glassEnabled,
                    )
                    for ((idx, bg) in envelope.withIndex()) {
                        val liveRatio = ColorContrast.contrastRatio(pillColors.borderLive, bg)
                        if (liveRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/env[$idx]: borderLive=${"%.2f".format(liveRatio)}:1 < 3.0:1"
                        }
                        val recentRatio = ColorContrast.contrastRatio(pillColors.borderRecent, bg)
                        if (recentRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/env[$idx]: borderRecent=${"%.2f".format(recentRatio)}:1 < 3.0:1"
                        }
                        val speakerRatio = ColorContrast.contrastRatio(pillColors.speakerText, bg)
                        if (speakerRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/env[$idx]: speakerText=${"%.2f".format(speakerRatio)}:1 < 4.5:1"
                        }
                        val distanceRatio = ColorContrast.contrastRatio(pillColors.distanceText, bg)
                        if (distanceRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/env[$idx]: distanceText=${"%.2f".format(distanceRatio)}:1 < 4.5:1"
                        }
                        val captionRatio = ColorContrast.contrastRatio(pillColors.captionText, bg)
                        if (captionRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/env[$idx]: captionText=${"%.2f".format(captionRatio)}:1 < 4.5:1"
                        }
                        val chevronRatio = ColorContrast.contrastRatio(pillColors.chevron, bg)
                        if (chevronRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/env[$idx]: chevron=${"%.2f".format(chevronRatio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua sound radar caption pill contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun terminalAndPipBoyCaptionPillsPreservePrimaryWireframeRecentBorderAcrossModes() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        val failures = mutableListOf<String>()
        var distinctFromOutlineCount = 0

        for (pack in terminalPacks) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    assertTrue("${pack.key} must resolve as command prompt chrome", look.isCommandPromptChrome)
                    val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                    val rawTerminalBorder = (look.viewportOverlayBorder?.brush as? SolidColor)?.value ?: look.controlBorder

                    for (glassEnabled in listOf(true, false)) {
                        val tag = "${pack.key}/${palette.key}(hc=$highContrast,glass=$glassEnabled)"
                        val pillColors = resolveSoundRadarCaptionPillContrastColors(
                            colorScheme = cs,
                            extra = extra,
                            look = look,
                            glassEnabled = glassEnabled,
                            highContrast = highContrast,
                        )
                        val backgrounds = if (pillColors.fill.alpha >= 1f) {
                            listOf(pillColors.fill.copy(alpha = 1f))
                        } else {
                            listOf(
                                ColorContrast.compositeOver(pillColors.fill, ColorContrast.BLACK),
                                ColorContrast.compositeOver(pillColors.fill, ColorContrast.WHITE),
                            )
                        }
                        val expectedRecent = ColorContrast.ensureMinContrastAgainstAll(
                            fg = rawTerminalBorder,
                            backgrounds = backgrounds,
                            minRatio = expectedFloor,
                        )
                        if (pillColors.borderRecent != expectedRecent) {
                            failures += "$tag: expected wireframe borderRecent $expectedRecent, got ${pillColors.borderRecent}"
                        }
                        for ((idx, bg) in backgrounds.withIndex()) {
                            val recentRatio = ColorContrast.contrastRatio(pillColors.borderRecent, bg)
                            if (recentRatio < expectedFloor - 0.01) {
                                failures += "$tag/bg[$idx]: borderRecent=${"%.2f".format(recentRatio)}:1 < ${"%.2f".format(expectedFloor)}:1"
                            }
                        }
                        val outlineRecent = ColorContrast.ensureMinContrastAgainstAll(
                            fg = cs.outline,
                            backgrounds = backgrounds,
                            minRatio = expectedFloor,
                        )
                        if (pillColors.borderRecent != outlineRecent) {
                            distinctFromOutlineCount++
                        }
                    }
                }
            }
        }

        // Edge cases: null or non-SolidColor viewportOverlayBorder must fall back to look.controlBorder.
        val terminalPalette = Palettes.byKey("terminal_green")
        val terminalCs = buildLinkpointColorScheme(terminalPalette, LayoutPacks.TERMINAL, highContrast = true)
        val terminalExtra = buildLinkpointExtraColors(terminalPalette, LayoutPacks.TERMINAL, terminalCs, highContrast = true)
        val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra, highContrast = true)
        val nullBorderLook = terminalLook.copy(viewportOverlayBorder = null)
        val gradientBorderLook = terminalLook.copy(
            viewportOverlayBorder = BorderStroke(
                1.dp,
                Brush.linearGradient(listOf(terminalCs.primary, terminalCs.secondary)),
            ),
        )
        for (fallbackLook in listOf(nullBorderLook, gradientBorderLook)) {
            val pill = resolveSoundRadarCaptionPillContrastColors(
                colorScheme = terminalCs,
                extra = terminalExtra,
                look = fallbackLook,
                glassEnabled = false,
                highContrast = true,
            )
            val expectedFallback = ColorContrast.ensureMinContrastAgainstAll(
                fg = fallbackLook.controlBorder,
                backgrounds = listOf(pill.fill.copy(alpha = 1f)),
                minRatio = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            assertEquals(expectedFallback, pill.borderRecent)
        }

        // Non-terminal packs continue resolving borderRecent from colorScheme.outline.
        val defaultPalette = Palettes.ALL.first()
        val defaultCs = buildLinkpointColorScheme(defaultPalette, LayoutPacks.DEFAULT, highContrast = true)
        val defaultExtra = buildLinkpointExtraColors(defaultPalette, LayoutPacks.DEFAULT, defaultCs, highContrast = true)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra, highContrast = true)
        val defaultPill = resolveSoundRadarCaptionPillContrastColors(
            colorScheme = defaultCs,
            extra = defaultExtra,
            look = defaultLook,
            glassEnabled = false,
            highContrast = true,
        )
        val expectedDefaultRecent = ColorContrast.ensureMinContrastAgainstAll(
            fg = defaultCs.outline,
            backgrounds = listOf(defaultPill.fill.copy(alpha = 1f)),
            minRatio = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )
        assertEquals(expectedDefaultRecent, defaultPill.borderRecent)

        assertTrue(
            "Expected Terminal/Pip-Boy recent pill borders to differ from colorScheme.outline",
            distinctFromOutlineCount > 0,
        )
        assertTrue(
            "Terminal/Pip-Boy Sound Radar recent border failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun macAquaSoundRadarRendersCaptionPillsWithGlassEnabledAndDisabled() {
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:aqua-live",
                    kind = SoundRadarBlipKind.VOICE,
                    sourceId = UUID.randomUUID(),
                    azimuthRad = (PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 9f,
                    intensity = 0.9f,
                    label = "Aqua Speaker",
                    captionText = "Testing Mac OS Aqua porcelain caption pill",
                    captionIsLive = true,
                    captionTimestampMs = 1_000L,
                ),
                SoundRadarBlip(
                    id = "voice:aqua-recent",
                    kind = SoundRadarBlipKind.VOICE,
                    sourceId = UUID.randomUUID(),
                    azimuthRad = -(PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 14f,
                    intensity = 0.4f,
                    label = "Recent Speaker",
                    captionText = "Recent caption over 3D viewport",
                    captionIsLive = false,
                    captionTimestampMs = 900L,
                ),
            ),
        )
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 80.dp,
                            hudBottomClearance = 120.dp,
                            extraHudPadH = 12.dp,
                            showEdgeVoiceCaptionPills = true,
                            allowVoiceSpeakerNames = true,
                            allowVoiceCaptions = true,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()

        glassEnabled = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun quickMutePopoverEmitsSingleSemanticAudioCuePerAction() {
        val boomboxId = UUID.fromString("aaaaaaaa-0000-4000-8000-0000000000bb")
        val captured = mutableListOf<UiInteractionSound>()
        var openMixerCalls = 0
        var provideOpenMixer by mutableStateOf(true)
        val overridesFlow = MutableStateFlow(SoundSourceOverrides())
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "sound:boombox_audio",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 3.5f,
                    intensity = 0.85f,
                    label = "Audio Boombox",
                    sourceId = boomboxId,
                    mixerSourceKey = boomboxId,
                    looping = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 80.dp,
                            hudBottomClearance = 120.dp,
                            sourceOverridesFlow = overridesFlow,
                            onSetSourceGain = { key, gain ->
                                overridesFlow.value = overridesFlow.value.copy(
                                    gains = overridesFlow.value.gains + (key to gain),
                                    muted = overridesFlow.value.muted - key,
                                )
                            },
                            onToggleSessionMute = { key ->
                                val nextMuted = if (key in overridesFlow.value.muted) {
                                    overridesFlow.value.muted - key
                                } else {
                                    overridesFlow.value.muted + key
                                }
                                overridesFlow.value = overridesFlow.value.copy(muted = nextMuted)
                            },
                            onOpenMixer = if (provideOpenMixer) {
                                { openMixerCalls++ }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val blipTarget = composeRule.onNodeWithTag("sound_radar_blip_hit_$boomboxId")

        // 1. Tapping a radar blip emits only DRAWER_OPEN (no BUTTON_TAP).
        captured.clear()
        val _ = blipTarget.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // 2. Tapping Mute Session emits TOGGLE_OFF, and tapping Unmute emits TOGGLE_ON.
        val muteBtn = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG)
        captured.clear()
        val _ = muteBtn.performClick()
        composeRule.waitForIdle()
        assertTrue(overridesFlow.value.isMuted(boomboxId))
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

        captured.clear()
        val _ = muteBtn.performClick()
        composeRule.waitForIdle()
        assertTrue(!overridesFlow.value.isMuted(boomboxId))
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)

        // 3. Tapping popover Close emits only DRAWER_CLOSE (no BUTTON_TAP).
        captured.clear()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_CLOSE_TEST_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)

        // 4. Tapping Open Mixer with a non-null callback clears the popover quietly so only the mixer sheet plays DRAWER_OPEN.
        captured.clear()
        val _ = blipTarget.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(1, openMixerCalls)
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // 5. Tapping Open Mixer when onOpenMixer is null falls back to dismissOverlay and emits DRAWER_CLOSE.
        composeRule.runOnUiThread { provideOpenMixer = false }
        composeRule.waitForIdle()
        captured.clear()
        val _ = blipTarget.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)

        // 6. Tapping backdrop scrim still emits DRAWER_CLOSE.
        captured.clear()
        val _ = blipTarget.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_DISMISS_TEST_TAG)
            .performTouchInput { click(Offset(2f, 2f)) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @Test
    fun quickMutePopoverInLcarsRendersToolPanelSpineHeaderFocusAndCloseTarget() {
        val boomboxId = UUID.fromString("33333333-0000-4000-8000-000000000077")
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "obj:$boomboxId",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    sourceId = boomboxId,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 5f,
                    intensity = 0.85f,
                    label = "Bridge Alarm",
                    looping = true,
                ),
            ),
        )
        val overridesFlow = MutableStateFlow(SoundSourceOverrides())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(modifier = Modifier.fillMaxSize()) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 40.dp,
                        hudBottomClearance = 40.dp,
                        showRadarRing = true,
                        showEdgeVoiceCaptionPills = false,
                        sourceOverridesFlow = overridesFlow,
                        onSetSourceGain = { _, _ -> },
                        onToggleSessionMute = { _ -> },
                        onOpenMixer = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_radar_blip_hit_$boomboxId").performClick()
        composeRule.waitForIdle()

        val popoverBounds = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val spineInteraction = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        val topSweepBarHeight = spineInteraction.fetchSemanticsNode().config
            .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
        assertNotNull("Expected LCARS panel spine to report header height for top sweep bar", topSweepBarHeight)
        assertTrue(
            "Expected positive LCARS top sweep bar height, got $topSweepBarHeight",
            topSweepBarHeight!! > 0.dp,
        )

        val headerBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val leadingOffset = headerBounds.left - popoverBounds.left
        assertTrue(
            "Expected LCARS panel spine leading offset >= ${LcarsChromeTokens.Default.wideSpineWidth - 1.dp}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )

        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("tool_panel_chrome_header")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Focused),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        val closeBtn = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_CLOSE_TEST_TAG)
        val _ = closeBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = closeBtn.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun radarOverlayShrinksRingAboveLiftedBottomCenterObstacleAndPreservesOneHandedClearance() {
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:left",
                    kind = SoundRadarBlipKind.VOICE,
                    sourceId = UUID.randomUUID(),
                    azimuthRad = -(PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "Left Speaker",
                    captionText = "One-handed left voice caption",
                    captionIsLive = true,
                    captionTimestampMs = 1_000L,
                ),
                SoundRadarBlip(
                    id = "voice:right",
                    kind = SoundRadarBlipKind.VOICE,
                    sourceId = UUID.randomUUID(),
                    azimuthRad = (PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "Right Speaker",
                    captionText = "One-handed right voice caption",
                    captionIsLive = true,
                    captionTimestampMs = 1_000L,
                ),
            ),
        )
        var activeObstacles by mutableStateOf<List<HudRect>>(emptyList())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 66.dp,
                        hudBottomClearance = 78.dp,
                        showRadarRing = true,
                        showEdgeVoiceCaptionPills = true,
                        allowVoiceSpeakerNames = true,
                        allowVoiceCaptions = true,
                        obstacleRects = activeObstacles,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val unobstructedCanvasBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        // Apply a lifted bottom-center WorldInlineSubViewOverlay obstacle well above overlay bottom - 8dp.
        val liftedInlineStrip = HudRect(left = 24f, top = 560f, right = 387f, bottom = 616f)
        val inlineObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            inlineSubViewBounds = liftedInlineStrip,
        )
        composeRule.runOnUiThread { activeObstacles = inlineObstacles }
        composeRule.waitForIdle()

        val clearedCanvasBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Radar ring bottom (${clearedCanvasBounds.bottom}) must stay above lifted inline strip top (560.dp)",
            clearedCanvasBounds.bottom <= 560.dp,
        )
        assertTrue(
            "Radar ring must shift upward from unobstructed bottom (${unobstructedCanvasBounds.bottom}) to clear lifted strip",
            clearedCanvasBounds.bottom < unobstructedCanvasBounds.bottom,
        )

        // Switch to one-handed mode obstacles including MINIMAP and PERF_LAG and verify overlay stays displayed.
        val oneHanded = WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            layoutSettings = app.linkpoint.viewer.data.HudOverlayLayoutSettings(
                oneHandedMode = app.linkpoint.viewer.data.OneHandedHudMode.RIGHT_THUMB,
            ),
        )
        val oneHandedObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            effectiveOneHandedMode = app.linkpoint.viewer.data.OneHandedHudMode.RIGHT_THUMB,
            minimapBounds = HudRect(left = 261f, top = 74f, right = 401f, bottom = 214f),
            perfLagVisible = true,
            perfLagSizeDp = 156f to 64f,
            perfLagTopOffsetDp = 8f,
            oneHandedGeometry = oneHanded,
        )
        composeRule.runOnUiThread { activeObstacles = oneHandedObstacles }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun resolveSoundRadarCaptionTextStylesClampsToTerminalMetadataFloorAndScalesNormally() {
        val terminalPack = LayoutPacks.TERMINAL
        val terminalMinMetadataDp = LpLayoutModel.geometryFor(terminalPack.key).minMetadataDp
        assertEquals(12, terminalMinMetadataDp)
        val terminalTypography = LayoutPacks.typographyFor(terminalPack)

        // At minimum cluster scale (0.75f), Terminal clamps all three styles to >= 12.sp
        // and preserves proportional line heights without shrinking below the floor.
        val terminalMinScaled = resolveSoundRadarCaptionTextStyles(
            typography = terminalTypography,
            scale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            minMetadataDp = terminalMinMetadataDp,
        )
        assertEquals(12f, terminalMinScaled.speaker.fontSize.value, 1e-3f)
        assertEquals(12f, terminalMinScaled.distance.fontSize.value, 1e-3f)
        assertEquals(12f, terminalMinScaled.caption.fontSize.value, 1e-3f)
        assertEquals(terminalTypography.labelSmall.lineHeight.value, terminalMinScaled.speaker.lineHeight.value, 1e-3f)
        assertEquals(terminalTypography.labelSmall.lineHeight.value, terminalMinScaled.distance.lineHeight.value, 1e-3f)
        assertEquals(terminalTypography.bodySmall.lineHeight.value, terminalMinScaled.caption.lineHeight.value, 1e-3f)
        assertEquals(FontWeight.SemiBold, terminalMinScaled.speaker.fontWeight)
        assertEquals("tnum", terminalMinScaled.distance.fontFeatureSettings)

        // At maximum cluster scale (1.40f), Terminal scales up normally above 12.sp.
        val terminalMaxScaled = resolveSoundRadarCaptionTextStyles(
            typography = terminalTypography,
            scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            minMetadataDp = terminalMinMetadataDp,
        )
        assertEquals(
            terminalTypography.labelSmall.fontSize.value * HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            terminalMaxScaled.speaker.fontSize.value,
            1e-3f,
        )
        assertEquals(
            terminalTypography.labelSmall.fontSize.value * HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            terminalMaxScaled.distance.fontSize.value,
            1e-3f,
        )
        assertEquals(
            terminalTypography.bodySmall.fontSize.value * HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            terminalMaxScaled.caption.fontSize.value,
            1e-3f,
        )
        assertTrue(terminalMaxScaled.speaker.fontSize.value > 12f)
        assertTrue(terminalMaxScaled.distance.fontSize.value > 12f)
        assertTrue(terminalMaxScaled.caption.fontSize.value > 12f)

        // Layout packs with minMetadataDp = 0 preserve existing un-clamped scaled sizes.
        val defaultPack = LayoutPacks.DEFAULT
        val defaultMinMetadataDp = LpLayoutModel.geometryFor(defaultPack.key).minMetadataDp
        assertEquals(0, defaultMinMetadataDp)
        val defaultTypography = LayoutPacks.typographyFor(defaultPack)
        val defaultMinScaled = resolveSoundRadarCaptionTextStyles(
            typography = defaultTypography,
            scale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            minMetadataDp = defaultMinMetadataDp,
        )
        assertEquals(
            defaultTypography.labelSmall.fontSize.value * HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            defaultMinScaled.speaker.fontSize.value,
            1e-3f,
        )
        assertEquals(
            defaultTypography.labelSmall.fontSize.value * HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            defaultMinScaled.distance.fontSize.value,
            1e-3f,
        )
        assertEquals(
            defaultTypography.bodySmall.fontSize.value * HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            defaultMinScaled.caption.fontSize.value,
            1e-3f,
        )
        assertTrue(defaultMinScaled.speaker.fontSize.value < 12f)

        // Non-sp and TextUnit.Unspecified fontSize/lineHeight pass through unchanged.
        val nonSpTypography = Typography(
            labelSmall = TextStyle(fontSize = TextUnit.Unspecified, lineHeight = 1.4.em),
            bodySmall = TextStyle(fontSize = 1.em, lineHeight = TextUnit.Unspecified),
        )
        val nonSpResolved = resolveSoundRadarCaptionTextStyles(
            typography = nonSpTypography,
            scale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            minMetadataDp = terminalMinMetadataDp,
        )
        assertEquals(TextUnit.Unspecified, nonSpResolved.speaker.fontSize)
        assertTrue(nonSpResolved.speaker.lineHeight.isEm)
        assertTrue(nonSpResolved.caption.fontSize.isEm)
        assertEquals(TextUnit.Unspecified, nonSpResolved.caption.lineHeight)
    }

    @Test
    fun soundRadarOverlayUpdatesClampedCaptionPillsWhenSwitchingBetweenTerminalAndDefaultAtMinAndMaxScale() {
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:terminal-floor",
                    kind = SoundRadarBlipKind.VOICE,
                    sourceId = UUID.randomUUID(),
                    azimuthRad = (PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 7f,
                    intensity = 0.9f,
                    label = "Terminal Speaker",
                    captionText = "Verifying 12sp metadata floor at minimum HUD scale",
                    captionIsLive = true,
                    captionTimestampMs = 1_000L,
                ),
            ),
        )
        var layout by mutableStateOf(LayoutPacks.TERMINAL)
        var scale by mutableStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
            ) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                        showEdgeVoiceCaptionPills = true,
                        allowVoiceSpeakerNames = true,
                        allowVoiceCaptions = true,
                        scale = scale,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()

        // Scale up to 1.40f in Terminal.
        composeRule.runOnUiThread { scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()

        // Switch back to min scale and change layout pack to DEFAULT (minMetadataDp = 0).
        composeRule.runOnUiThread {
            scale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE
            layout = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, app.host) {
            WorldScreenState(
                host = app.host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        return state
    }
}
