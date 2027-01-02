package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.resolveBevel3DColors
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt
import android.view.KeyEvent as AndroidKeyEvent

@RunWith(RobolectricTestRunner::class)
class DesktopCameraHudComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudControlsUpdateCameraRigAndToggleViaTaskbar() {
        val rig = CameraRig()
        rig.resetToDefault(0f)
        val initialYaw = rig.yaw
        val initialPitch = rig.pitch
        var camMode by mutableStateOf(rig.mode)
        var hudVisible by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(Modifier.fillMaxSize()) {
                    if (hudVisible) {
                        DesktopCameraHud(
                            camMode = camMode,
                            onAction = { action ->
                                applyDesktopCameraHudAction(rig, action, avatarYawRadians = 0f)
                                camMode = rig.mode
                            },
                            onClose = { hudVisible = false },
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                    DesktopCameraHudTaskbarToggle(
                        visible = hudVisible,
                        onToggle = { hudVisible = !hudVisible },
                        modifier = Modifier.align(Alignment.BottomStart),
                    )
                }
            }
        }

        val controlTags = listOf(
            "desktop_camera_hud_close",
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
            "desktop_taskbar_cam_hud_toggle",
        )
        for (tag in controlTags) {
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").assertTextEquals("ORB")
        composeRule.onNodeWithTag("desktop_camera_hud_orbit_up").performClick()
        assertTrue(abs(rig.pitch - initialPitch) > 0.01f)

        composeRule.onNodeWithTag("desktop_camera_hud_orbit_left").performClick()
        assertTrue(abs(rig.yaw - initialYaw) > 0.01f)

        composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").assertTextEquals("LOOK")

        composeRule.onNodeWithTag("desktop_camera_hud_reset").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(initialYaw, rig.yaw, 0.001f)
        assertEquals(initialPitch, rig.pitch, 0.001f)

        // Close via HUD close button, reopen via taskbar CAM HUD toggle
        composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()

        composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudRendersAcrossShadowPoliciesAndLayoutPacks() {
        val packs = listOf(
            LayoutPacks.WIN95,
            LayoutPacks.SWISS,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.POLISHED,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.STARGATE,
        )
        var currentPack by mutableStateOf(packs.first())
        var closeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = { closeCount++ },
                )
            }
        }

        for ((index, pack) in packs.withIndex()) {
            composeRule.runOnIdle { currentPack = pack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_close")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals("Close button must remain clickable for ${pack.key}", index + 1, closeCount)

            if (pack == LayoutPacks.MAC_AQUA) {
                val _ = composeRule.onNodeWithTag("desktop_camera_hud_close_orb", useUnmergedTree = true)
                    .assertIsDisplayed()
                composeRule.onNodeWithTag("mac_aqua_traffic_lights", useUnmergedTree = true)
                    .assertDoesNotExist()
            } else {
                composeRule.onNodeWithTag("desktop_camera_hud_close_orb", useUnmergedTree = true)
                    .assertDoesNotExist()
                composeRule.onNodeWithTag("mac_aqua_traffic_lights", useUnmergedTree = true)
                    .assertDoesNotExist()
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudPlacementHasZeroOverlapWithBottomClusterAndChatBarOn840And940Widths() {
        var viewportWidth by mutableStateOf(840.dp)
        var viewportHeight by mutableStateOf(480.dp)
        var imeVisible by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                val hudTopClearance = computeHudTopClearance(0.dp)
                val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
                val chatBarMaxWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                )
                val placement = computeDesktopCameraHudPlacement(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBottomEndClusterHeight = 48.dp,
                    fallbackBottomEndClusterHeight = 48.dp,
                    measuredBottomEndClusterWidth = 174.dp,
                    fallbackBottomEndClusterWidth = 174.dp,
                )
                Box(Modifier.size(viewportWidth, viewportHeight)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 6.dp)
                            .width(chatBarMaxWidth)
                            .height(48.dp)
                            .testTag("test_world_chat_bar"),
                    )
                    if (!imeVisible) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = hudBottomClearance)
                                .size(174.dp, 48.dp)
                                .testTag("test_bottom_end_cluster"),
                        )
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = placement.panelEndPaddingDp,
                                    bottom = placement.panelBottomPaddingDp,
                                ),
                        )
                        DesktopCameraHudTaskbarToggle(
                            visible = true,
                            onToggle = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = placement.taskbarEndPaddingDp,
                                    bottom = placement.taskbarBottomPaddingDp,
                                ),
                        )
                    }
                }
            }
        }

        for ((w, h) in listOf(840.dp to 480.dp, 940.dp to 600.dp)) {
            composeRule.runOnIdle {
                viewportWidth = w
                viewportHeight = h
            }
            composeRule.waitForIdle()

            val panelBounds = composeRule.onNodeWithTag("desktop_camera_hud").getUnclippedBoundsInRoot()
            val toggleBounds = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
            val clusterBounds = composeRule.onNodeWithTag("test_bottom_end_cluster").getUnclippedBoundsInRoot()
            val chatBounds = composeRule.onNodeWithTag("test_world_chat_bar").getUnclippedBoundsInRoot()

            assertTrue(
                "DesktopCameraHud must sit above bottom-end cluster with >= 8dp gutter on ${w}x$h",
                clusterBounds.top - panelBounds.bottom >= 7.5.dp,
            )
            assertTrue(
                "Taskbar toggle must fit within reserved width on ${w}x$h (was ${toggleBounds.width})",
                toggleBounds.width <= DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH,
            )
            assertTrue(
                "WorldChatBar and taskbar toggle must keep >= 8dp horizontal separation on ${w}x$h " +
                    "(chatRight=${chatBounds.right}, toggleLeft=${toggleBounds.left})",
                toggleBounds.left - chatBounds.right >= 7.5.dp,
            )
            assertTrue(
                "DesktopCameraHud height should remain >= 172dp (was ${panelBounds.height})",
                panelBounds.height >= DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT - 1.dp,
            )
        }

        // Opening IME removes both DesktopCameraHud and DesktopCameraHudTaskbarToggle from composition
        composeRule.runOnIdle { imeVisible = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudPlacementHasZeroOverlapAt140ScaleOn840And940Widths() {
        val desktopScale = 1.40f
        val fallback = resolveDesktopCameraHudScaledFallbackDimensions(desktopScale)
        var viewportWidth by mutableStateOf(840.dp)
        var viewportHeight by mutableStateOf(480.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                val hudTopClearance = computeHudTopClearance(0.dp)
                val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
                val chatBarMaxWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                    desktopCameraHudScale = desktopScale,
                )
                val placement = computeDesktopCameraHudPlacement(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBottomEndClusterHeight = 48.dp,
                    fallbackBottomEndClusterHeight = 48.dp,
                    measuredBottomEndClusterWidth = 174.dp,
                    fallbackBottomEndClusterWidth = 174.dp,
                    panelWidthDp = fallback.panelWidthDp,
                    panelHeightDp = fallback.panelHeightDp,
                    taskbarHeightDp = fallback.taskbarToggleHeightDp,
                )
                Box(Modifier.size(viewportWidth, viewportHeight)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 6.dp)
                            .width(chatBarMaxWidth)
                            .height(48.dp)
                            .testTag("test_world_chat_bar"),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = hudBottomClearance)
                            .size(174.dp, 48.dp)
                            .testTag("test_bottom_end_cluster"),
                    )
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                        maxWidthDp = placement.maxPanelWidthDp,
                        hudScale = desktopScale,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = placement.panelEndPaddingDp,
                                bottom = placement.panelBottomPaddingDp,
                            ),
                    )
                    DesktopCameraHudTaskbarToggle(
                        visible = true,
                        onToggle = {},
                        hudScale = desktopScale,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = placement.taskbarEndPaddingDp,
                                bottom = placement.taskbarBottomPaddingDp,
                            ),
                    )
                }
            }
        }

        for ((w, h) in listOf(840.dp to 480.dp, 940.dp to 600.dp)) {
            composeRule.runOnIdle {
                viewportWidth = w
                viewportHeight = h
            }
            composeRule.waitForIdle()

            val panelBounds = composeRule.onNodeWithTag("desktop_camera_hud").getUnclippedBoundsInRoot()
            val toggleBounds = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
            val clusterBounds = composeRule.onNodeWithTag("test_bottom_end_cluster").getUnclippedBoundsInRoot()
            val chatBounds = composeRule.onNodeWithTag("test_world_chat_bar").getUnclippedBoundsInRoot()

            assertTrue(
                "1.40x taskbar toggle must fit within scaled reserved width on ${w}x$h " +
                    "(was ${toggleBounds.width}, reserved=${fallback.taskbarToggleReservedWidthDp})",
                toggleBounds.width <= fallback.taskbarToggleReservedWidthDp + 0.5.dp,
            )
            assertTrue(
                "WorldChatBar and 1.40x taskbar toggle must keep >= 8dp horizontal separation on ${w}x$h " +
                    "(chatRight=${chatBounds.right}, toggleLeft=${toggleBounds.left})",
                toggleBounds.left - chatBounds.right >= 7.5.dp,
            )
            assertTrue(
                "1.40x DesktopCameraHud must not overlap taskbar toggle on ${w}x$h " +
                    "(panel=$panelBounds, toggle=$toggleBounds)",
                toggleBounds.top - panelBounds.bottom >= 7.5.dp ||
                    toggleBounds.left - panelBounds.right >= 7.5.dp,
            )
            assertTrue(
                "1.40x DesktopCameraHud must not overlap bottom-end cluster on ${w}x$h " +
                    "(panel=$panelBounds, cluster=$clusterBounds)",
                clusterBounds.top - panelBounds.bottom >= 7.5.dp ||
                    clusterBounds.left - panelBounds.right >= 7.5.dp,
            )
            assertTrue(
                "1.40x DesktopCameraHud must not overlap chat bar on ${w}x$h " +
                    "(panel=$panelBounds, chat=$chatBounds)",
                chatBounds.top - panelBounds.bottom >= 7.5.dp ||
                    panelBounds.left - chatBounds.right >= 7.5.dp ||
                    chatBounds.left - panelBounds.right >= 7.5.dp,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudOmitsFlatBorderUnderBevelAndTaskbarToggleRendersCleanSingleBevel() {
        val palette = Palettes.byKey("retro_os")
        val win95Cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Lp = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val expectedBevel = resolveBevel3DColors(
            isLight = win95Lp.isLight,
            specularHighlight = win95Lp.specularHighlight,
            surfaceBright = win95Cs.surfaceBright,
            scrim = win95Cs.scrim,
        )

        // Contract: ShadowPolicy.BEVEL and borderless CardStyle.TONAL omit flat BorderStroke; other non-bevel packs retain it.
        assertNull(
            "WIN95 ShadowPolicy.BEVEL must omit flat BorderStroke on DesktopCameraHud",
            resolveDesktopCameraHudBorder(LayoutPacks.WIN95.cameraHud, LayoutPacks.WIN95, win95Cs.outlineVariant),
        )
        assertNull(
            "M3_EXPRESSIVE borderless CardStyle.TONAL must omit flat BorderStroke on DesktopCameraHud",
            resolveDesktopCameraHudBorder(LayoutPacks.M3_EXPRESSIVE.cameraHud, LayoutPacks.M3_EXPRESSIVE, win95Cs.outlineVariant),
        )
        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.SWISS, LayoutPacks.CYBERPUNK)) {
            assertNotNull(
                "${pack.key} must retain BorderStroke on DesktopCameraHud",
                resolveDesktopCameraHudBorder(pack.cameraHud, pack, win95Cs.outlineVariant),
            )
        }

        var hudVisible by mutableStateOf(false)
        lateinit var rootView: View
        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.WIN95) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            modifier = Modifier.align(Alignment.TopStart),
                        )
                        DesktopCameraHudTaskbarToggle(
                            visible = hudVisible,
                            onToggle = { hudVisible = !hudVisible },
                            modifier = Modifier.align(Alignment.BottomStart),
                        )
                    }
                }
            }
        }

        val hudBitmap = captureNodeBitmap(rootView, "desktop_camera_hud")
        val expectedHudLight = expectedBevel.outerLight.compositeOver(win95Cs.surfaceContainerHigh)
        val expectedHudDark = expectedBevel.outerDark.compositeOver(win95Cs.surfaceContainerHigh)
        val hudMidX = hudBitmap.width / 2
        val topPixel = Color(hudBitmap.getPixel(hudMidX, 0))
        val bottomPixel = Color(hudBitmap.getPixel(hudMidX, hudBitmap.height - 1))
        assertTrue(
            "DesktopCameraHud top bevel must match unobstructed highlight (expected=$expectedHudLight actual=$topPixel)",
            abs(expectedHudLight.red - topPixel.red) <= 0.04f &&
                abs(expectedHudLight.green - topPixel.green) <= 0.04f &&
                abs(expectedHudLight.blue - topPixel.blue) <= 0.04f,
        )
        assertTrue(
            "DesktopCameraHud bottom bevel must match unobstructed shadow (expected=$expectedHudDark actual=$bottomPixel)",
            abs(expectedHudDark.red - bottomPixel.red) <= 0.04f &&
                abs(expectedHudDark.green - bottomPixel.green) <= 0.04f &&
                abs(expectedHudDark.blue - bottomPixel.blue) <= 0.04f,
        )

        // Taskbar toggle: raised when visible=false, cleanly inverts to sunken when visible=true.
        val raisedToggleBitmap = captureNodeBitmap(rootView, "desktop_taskbar_cam_hud_toggle")
        val toggleMidX = raisedToggleBitmap.width / 2
        val raisedTopLum = ColorContrast.relativeLuminance(Color(raisedToggleBitmap.getPixel(toggleMidX, 0)))
        val raisedBottomLum = ColorContrast.relativeLuminance(
            Color(raisedToggleBitmap.getPixel(toggleMidX, raisedToggleBitmap.height - 1)),
        )
        assertTrue(
            "Unselected taskbar toggle must render raised bevel (top=$raisedTopLum > bottom=$raisedBottomLum)",
            raisedTopLum > raisedBottomLum,
        )

        composeRule.runOnIdle { hudVisible = true }
        val sunkenToggleBitmap = captureNodeBitmap(rootView, "desktop_taskbar_cam_hud_toggle")
        val sunkenTopLum = ColorContrast.relativeLuminance(Color(sunkenToggleBitmap.getPixel(toggleMidX, 0)))
        val sunkenBottomLum = ColorContrast.relativeLuminance(
            Color(sunkenToggleBitmap.getPixel(toggleMidX, sunkenToggleBitmap.height - 1)),
        )
        assertTrue(
            "Selected taskbar toggle must invert to sunken bevel (bottom=$sunkenBottomLum > top=$sunkenTopLum)",
            sunkenBottomLum > sunkenTopLum,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun brutalistDesktopCameraHudUsesMonospaceZeroTrackingUppercaseHeader() {
        var currentPack by mutableStateOf(LayoutPacks.BRUTALIST)
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = currentPack) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = { closeClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithTag("desktop_camera_hud_title").assertIsDisplayed()
        val _ = titleNode.assertTextEquals("CAMERA CONTROLS")
        val brutalistStyle = readTextStyle(titleNode, "Brutalist Camera HUD title")
        assertEquals(
            "Brutalist Camera HUD header must use PackFontRegistry.MONOSPACE",
            PackFontRegistry.MONOSPACE,
            brutalistStyle.fontFamily,
        )
        assertEquals(
            "Brutalist Camera HUD header must use LayoutPacks.BRUTALIST.displayFontFamily",
            LayoutPacks.BRUTALIST.displayFontFamily,
            brutalistStyle.fontFamily,
        )
        assertEquals(
            "Brutalist Camera HUD header must use 0.sp letter spacing",
            0.sp,
            brutalistStyle.letterSpacing,
        )

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_close")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)

        // Switching to Polished updates fontFamily and letterSpacing to Polished tokens
        composeRule.runOnIdle { currentPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val polishedStyle = readTextStyle(
            composeRule.onNodeWithTag("desktop_camera_hud_title").assertIsDisplayed(),
            "Polished Camera HUD title",
        )
        assertEquals(LayoutPacks.POLISHED.displayFontFamily, polishedStyle.fontFamily)
        assertEquals(LayoutPacks.POLISHED.headerLetterSpacing.sp, polishedStyle.letterSpacing)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldScreenHudTestHost_gatesFloatingCamHudToggleByHasDesktopTaskbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalVisible = host.desktopCameraHudVisible.value
        var hasDesktopTaskbar by mutableStateOf(false)

        try {
            host.setDesktopCameraHudVisible(false)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                            hasDesktopTaskbar = hasDesktopTaskbar,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Wide-tablet viewport without DesktopTaskbar retains the floating CAM HUD toggle
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            assertTrue(host.desktopCameraHudVisible.value)
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()

            // When DesktopTaskbar is active, the floating toggle is suppressed while the HUD stays visible
            composeRule.runOnIdle { hasDesktopTaskbar = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()

            // Closing DesktopCameraHud via its own close button updates ViewerHost state
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
            composeRule.waitForIdle()
            assertFalse(host.desktopCameraHudVisible.value)
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
        } finally {
            host.setDesktopCameraHudVisible(originalVisible)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun artDecoCameraHudAndTaskbarToggleResolveZeroDpSharpButtonShapesAcrossAll64Palettes() {
        val artDecoPack = LayoutPacks.RULE_RAIL
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, artDecoPack)
            val extra = buildLinkpointExtraColors(palette, artDecoPack, scheme)
            val resolved = LookResolver.resolve(artDecoPack, scheme, extra, palette.effects, palette.desktopAdaptation)
            assertEquals(
                "${palette.key} + RULE_RAIL must resolve 0.dp cameraHud.buttonRadius",
                0.dp,
                resolved.desktopAdaptation.cameraHud.buttonRadius,
            )
            assertEquals(
                "${palette.key} + RULE_RAIL must resolve sharp 0.dp Camera HUD button shape",
                RoundedCornerShape(0.dp),
                resolveDesktopCameraHudButtonShape(artDecoPack, resolved.desktopAdaptation.cameraHud),
            )
        }

        // Preserve chamfer handling for CardStyle.CHAMFER packs (e.g. Stargate)
        val stargateShape = resolveDesktopCameraHudButtonShape(
            LayoutPacks.STARGATE,
            LayoutPacks.STARGATE.desktopAdaptation.cameraHud,
        )
        assertTrue(
            "Chamfer layout must preserve CutCornerShape for Camera HUD buttons",
            stargateShape is CutCornerShape,
        )
        // LookResolver.resolveDesktopCameraHudChrome resolves panelShape and buttonShape to
        // CutCornerShape when isChamfer = true, while defaulting to RoundedCornerShape when omitted.
        val stargateHudChrome = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation,
            isChamfer = true,
        )
        assertEquals(
            "Stargate Camera HUD panelRadius must resolve to 6.dp",
            6.dp,
            stargateHudChrome.panelRadius,
        )
        assertEquals(
            "Stargate Camera HUD panelShape must resolve to CutCornerShape(6.dp) for chamfer packs",
            CutCornerShape(6.dp),
            stargateHudChrome.panelShape,
        )
        assertEquals(
            "Stargate Camera HUD buttonShape must resolve to CutCornerShape(4.dp) for chamfer packs",
            CutCornerShape(4.dp),
            stargateHudChrome.buttonShape,
        )
        val defaultNonChamferHudChrome = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation,
        )
        assertEquals(
            "Default non-chamfer resolveDesktopCameraHudChrome must retain RoundedCornerShape(6.dp)",
            RoundedCornerShape(6.dp),
            defaultNonChamferHudChrome.panelShape,
        )

        val palettesToRender = listOf(
            Palettes.byKey("deco"),
            Palettes.byKey("ink"),
            Palettes.byKey("aero"),
        )
        var currentPalette by mutableStateOf(palettesToRender.first())
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(palette = currentPalette, layout = artDecoPack) {
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.fillMaxSize()) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                    DesktopCameraHudTaskbarToggle(
                        visible = true,
                        onToggle = {},
                        modifier = Modifier.align(Alignment.BottomStart),
                    )
                }
            }
        }

        val controlTags = listOf(
            "desktop_camera_hud_close",
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
            "desktop_taskbar_cam_hud_toggle",
        )
        for (palette in palettesToRender) {
            composeRule.runOnIdle { currentPalette = palette }
            composeRule.waitForIdle()
            val look = requireNotNull(capturedLook)
            assertEquals(0.dp, look.desktopAdaptation.cameraHud.buttonRadius)
            assertEquals(
                RoundedCornerShape(0.dp),
                resolveDesktopCameraHudButtonShape(artDecoPack, look.desktopAdaptation.cameraHud),
            )
            for (tag in controlTags) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudReportsMeasuredDimensionsUnderLargeFontScale() {
        var measuredWidthPx = 0
        var measuredHeightPx = 0
        var measuredTaskbarWidthPx = 0
        var measuredTaskbarHeightPx = 0
        var densityScale = 1f

        composeRule.setContent {
            val baseDensity = androidx.compose.ui.platform.LocalDensity.current
            densityScale = baseDensity.density
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                    density = baseDensity.density,
                    fontScale = 1.6f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(Modifier.size(840.dp, 480.dp)) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            modifier = Modifier.align(Alignment.BottomEnd),
                            onSizeMeasured = { w, h ->
                                measuredWidthPx = w
                                measuredHeightPx = h
                            },
                        )
                        DesktopCameraHudTaskbarToggle(
                            visible = true,
                            onToggle = {},
                            modifier = Modifier.align(Alignment.BottomStart),
                            onSizeMeasured = { w, h ->
                                measuredTaskbarWidthPx = w
                                measuredTaskbarHeightPx = h
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val measuredWidthDp = measuredWidthPx / densityScale
        val measuredHeightDp = measuredHeightPx / densityScale
        assertTrue(
            "Expected measured DesktopCameraHud width >= ${DESKTOP_CAMERA_HUD_WIDTH.value}dp, got ${measuredWidthDp}dp",
            measuredWidthDp >= DESKTOP_CAMERA_HUD_WIDTH.value,
        )
        assertTrue(
            "Expected positive measured DesktopCameraHud height, got ${measuredHeightDp}dp",
            measuredHeightDp > 0f,
        )
        assertTrue("Expected positive taskbar toggle width, got $measuredTaskbarWidthPx", measuredTaskbarWidthPx > 0)
        assertTrue("Expected positive taskbar toggle height, got $measuredTaskbarHeightPx", measuredTaskbarHeightPx > 0)
    }

    private fun readTextStyle(
        node: SemanticsNodeInteraction,
        label: String,
    ): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        return results.first().layoutInput.style
    }

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun desktopTaskbarToggleAndThemedHudIconButtonRenderWithBackingInMetroAndLiquidGlass() {
        var currentPack by mutableStateOf(LayoutPacks.METRO)
        var glassEnabled by mutableStateOf(true)
        var hudVisible by mutableStateOf(false)
        var iconActive by mutableStateOf(false)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(
                        modifier = Modifier
                            .size(320.dp, 240.dp)
                            .background(Color.Magenta),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            DesktopCameraHudTaskbarToggle(
                                visible = hudVisible,
                                onToggle = { hudVisible = !hudVisible },
                            )
                            ThemedHudIconButton(
                                onClick = { iconActive = !iconActive },
                                active = iconActive,
                                modifier = Modifier.testTag("test_themed_hud_icon_button"),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "Add")
                            }
                        }
                    }
                }
            }
        }

        // Metro (chip-disabled pack): both floating controls must paint non-transparent backing over Magenta.
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("test_themed_hud_icon_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val metroChipBitmap = captureNodeBitmap(rootView, "desktop_taskbar_cam_hud_toggle")
        val chipSamplePixel = Color(metroChipBitmap.getPixel(metroChipBitmap.width / 2, 2))
        assertTrue(
            "Metro DesktopCameraHudTaskbarToggle must paint opaque/high-alpha backing instead of transparent backdrop (pixel=$chipSamplePixel)",
            abs(chipSamplePixel.red - Color.Magenta.red) > 0.1f ||
                abs(chipSamplePixel.green - Color.Magenta.green) > 0.1f ||
                abs(chipSamplePixel.blue - Color.Magenta.blue) > 0.1f,
        )

        val metroIconBitmap = captureNodeBitmap(rootView, "test_themed_hud_icon_button")
        val iconSamplePixel = Color(metroIconBitmap.getPixel(metroIconBitmap.width / 2, 2))
        assertTrue(
            "Metro ThemedHudIconButton must paint opaque/high-alpha backing instead of transparent backdrop (pixel=$iconSamplePixel)",
            abs(iconSamplePixel.red - Color.Magenta.red) > 0.1f ||
                abs(iconSamplePixel.green - Color.Magenta.green) > 0.1f ||
                abs(iconSamplePixel.blue - Color.Magenta.blue) > 0.1f,
        )

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        val _ = composeRule.onNodeWithTag("test_themed_hud_icon_button").performClick()
        composeRule.waitForIdle()
        assertTrue(hudVisible)
        assertTrue(iconActive)

        // Liquid Glass with active glass and disabled-glass fallback.
        composeRule.runOnIdle {
            currentPack = LayoutPacks.LIQUID_GLASS
            glassEnabled = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("test_themed_hud_icon_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(!hudVisible)
        assertTrue(!iconActive)

        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_themed_hud_icon_button").assertIsDisplayed()
    }

    @Test
    fun desktopCameraHudClose_emitsDrawerCloseAcrossAll21LayoutPacks() {
        val packs = LayoutPacks.ALL
        assertEquals("Expected all 21 canonical layout packs", 21, packs.size)
        var currentPack by mutableStateOf(packs.first())
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var closeClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = { closeClicks++ },
                    )
                }
            }
        }

        for ((index, pack) in packs.withIndex()) {
            capturedSounds.clear()
            composeRule.runOnIdle { currentPack = pack }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("desktop_camera_hud_close")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertEquals("Close callback must fire for ${pack.key}", index + 1, closeClicks)
            assertEquals(
                "Camera HUD close must emit a single DRAWER_CLOSE cue for ${pack.key}",
                listOf(UiInteractionSound.DRAWER_CLOSE),
                capturedSounds,
            )
        }
    }

    @Test
    fun desktopCameraHudTaskbarToggle_emitsDrawerOpenAndCloseCues() {
        val packs = listOf(LayoutPacks.MAC_AQUA, LayoutPacks.POLISHED, LayoutPacks.WIN95)
        var currentPack by mutableStateOf(packs.first())
        var hudVisible by mutableStateOf(false)
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                    DesktopCameraHudTaskbarToggle(
                        visible = hudVisible,
                        onToggle = { hudVisible = !hudVisible },
                    )
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnIdle {
                currentPack = pack
                hudVisible = false
            }
            composeRule.waitForIdle()

            capturedSounds.clear()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertTrue("Expected toggle to open Camera HUD for ${pack.key}", hudVisible)
            assertEquals(
                "Opening floating CAM HUD toggle must emit a single DRAWER_OPEN cue for ${pack.key}",
                listOf(UiInteractionSound.DRAWER_OPEN),
                capturedSounds,
            )

            capturedSounds.clear()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertFalse("Expected toggle to close Camera HUD for ${pack.key}", hudVisible)
            assertEquals(
                "Closing floating CAM HUD toggle must emit a single DRAWER_CLOSE cue for ${pack.key}",
                listOf(UiInteractionSound.DRAWER_CLOSE),
                capturedSounds,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopTaskbarCamHudToggle_emitsDrawerOpenAndCloseCues() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val packs = listOf(LayoutPacks.MAC_AQUA, LayoutPacks.POLISHED, LayoutPacks.WIN95)
        var currentPack by mutableStateOf(packs.first())
        var camHudActive by mutableStateOf(false)
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopTaskbar(
                            state = ShellChromeState(
                                title = "Ahern",
                                subtitle = "Resident",
                                balance = "L$ 2,500",
                                isWide = true,
                                isCompactHeight = false,
                                snack = remember { SnackbarHostState() },
                                host = host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = LocalLinkpointLayout.current,
                                look = LocalLinkpointLook.current,
                                telemetry = ShellTelemetrySummary(
                                    fps = 60,
                                    simStatus = "SIM OK",
                                    regionName = "Ahern",
                                    regionMaturity = "G",
                                    connectionState = ConnectionState.CONNECTED,
                                ),
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    camHudActive = camHudActive,
                                    onToggleCamHud = { camHudActive = !camHudActive },
                                ),
                                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                            ),
                        )
                    }
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnIdle {
                currentPack = pack
                camHudActive = false
            }
            composeRule.waitForIdle()

            capturedSounds.clear()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertTrue("Expected taskbar CAM HUD toggle to activate for ${pack.key}", camHudActive)
            assertEquals(
                "Activating taskbar CAM HUD button must emit a single DRAWER_OPEN cue for ${pack.key}",
                listOf(UiInteractionSound.DRAWER_OPEN),
                capturedSounds,
            )

            capturedSounds.clear()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertFalse("Expected taskbar CAM HUD toggle to deactivate for ${pack.key}", camHudActive)
            assertEquals(
                "Deactivating taskbar CAM HUD button must emit a single DRAWER_CLOSE cue for ${pack.key}",
                listOf(UiInteractionSound.DRAWER_CLOSE),
                capturedSounds,
            )
        }
    }

    @Test
    fun themedIconButton_respectsCustomSoundAndPlayInteractionSoundFalse() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var customClicks = 0
        var silencedClicks = 0
        var defaultClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Column {
                        ThemedIconButton(
                            onClick = { customClicks++ },
                            sound = UiInteractionSound.DRAWER_CLOSE,
                            modifier = Modifier.testTag("test_icon_button_custom_sound"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Custom sound")
                        }
                        ThemedIconButton(
                            onClick = { silencedClicks++ },
                            playInteractionSound = false,
                            sound = UiInteractionSound.DRAWER_CLOSE,
                            modifier = Modifier.testTag("test_icon_button_silenced"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Silenced sound")
                        }
                        ThemedIconButton(
                            onClick = { defaultClicks++ },
                            modifier = Modifier.testTag("test_icon_button_default_sound"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Default sound")
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("test_icon_button_custom_sound").performClick()
        composeRule.waitForIdle()
        assertEquals(1, customClicks)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("test_icon_button_silenced").performClick()
        composeRule.waitForIdle()
        assertEquals(1, silencedClicks)
        assertTrue("playInteractionSound = false must silence custom sound", capturedSounds.isEmpty())

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("test_icon_button_default_sound").performClick()
        composeRule.waitForIdle()
        assertEquals(1, defaultClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun cyberpunkAndStargateCameraHudResolveMatchingChamferPanelAndButtonShapes() {
        val chamferConfigs = listOf(
            LayoutPacks.CYBERPUNK to Palettes.byKey("vaporwave"),
            LayoutPacks.STARGATE to Palettes.byKey("stargate_sg1"),
        )
        var currentIndex by mutableIntStateOf(0)
        var capturedLook: ResolvedLook? = null
        val receivedActions = mutableListOf<DesktopCameraHudAction>()
        var toggleClicks = 0

        composeRule.setContent {
            val (pack, palette) = chamferConfigs[currentIndex]
            LinkpointTheme(palette = palette, layout = pack) {
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.fillMaxSize()) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = { receivedActions += it },
                        onClose = {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                    DesktopCameraHudTaskbarToggle(
                        visible = true,
                        onToggle = { toggleClicks++ },
                        modifier = Modifier.align(Alignment.BottomStart),
                    )
                }
            }
        }

        chamferConfigs.forEachIndexed { index, (pack, _) ->
            composeRule.runOnIdle { currentIndex = index }
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = look.desktopAdaptation,
                isSharpBevel = false,
                flatOverlayChrome = look.flatOverlayChrome,
                isChamfer = look.look.card == app.linkpoint.viewer.theme.CardStyle.CHAMFER,
                chamferMode = look.chamferMode,
            )
            val expectedPanelShape = if (pack == LayoutPacks.CYBERPUNK) cyberpunkChamferShape(6.dp) else CutCornerShape(6.dp)
            val expectedButtonShape = if (pack == LayoutPacks.CYBERPUNK) cyberpunkChamferShape(4.dp) else CutCornerShape(4.dp)
            assertEquals("${pack.key} Camera HUD panelRadius must be 6.dp", 6.dp, hudChrome.panelRadius)
            assertEquals("${pack.key} Camera HUD buttonRadius must be 4.dp", 4.dp, hudChrome.buttonRadius)
            assertEquals("${pack.key} Camera HUD panelShape mismatch", expectedPanelShape, hudChrome.panelShape)
            assertEquals("${pack.key} Camera HUD buttonShape mismatch", expectedButtonShape, hudChrome.buttonShape)
            assertEquals(
                "${pack.key} resolveDesktopCameraHudButtonShape must match hudChrome.buttonShape",
                hudChrome.buttonShape,
                resolveDesktopCameraHudButtonShape(pack, look.desktopAdaptation.cameraHud),
            )

            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_reset")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
        }

        assertEquals(
            listOf(DesktopCameraHudAction.RESET, DesktopCameraHudAction.RESET),
            receivedActions,
        )
        assertEquals(2, toggleClicks)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHud_resolvesChamferedPanelAndButtonShapesForStargateAndCyberpunk() {
        val stargateHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.STARGATE),
            isChamfer = LayoutPacks.STARGATE.look.card == CardStyle.CHAMFER,
            chamferMode = LayoutPacks.STARGATE.chamferMode,
        )
        assertEquals(CutCornerShape(6.dp), stargateHud.panelShape)
        assertEquals(CutCornerShape(4.dp), stargateHud.buttonShape)

        val cyberpunkHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = CanonicalLayoutPacks.CYBERPUNK.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(CanonicalLayoutPacks.CYBERPUNK),
            isChamfer = CanonicalLayoutPacks.CYBERPUNK.look.card == CardStyle.CHAMFER,
            chamferMode = CanonicalLayoutPacks.CYBERPUNK.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(10.dp), cyberpunkHud.panelShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkHud.buttonShape)

        val win95Hud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.WIN95.desktopAdaptation,
            isSharpBevel = true,
            isChamfer = LayoutPacks.WIN95.look.card == CardStyle.CHAMFER,
        )
        assertEquals(RectangleShape, win95Hud.panelShape)
        assertEquals(RectangleShape, win95Hud.buttonShape)

        val polishedHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.POLISHED.desktopAdaptation,
            isSharpBevel = false,
            isChamfer = LayoutPacks.POLISHED.look.card == CardStyle.CHAMFER,
        )
        assertTrue(polishedHud.panelShape is RoundedCornerShape)
        assertTrue(polishedHud.buttonShape is RoundedCornerShape)

        val packs = listOf(
            LayoutPacks.STARGATE,
            CanonicalLayoutPacks.CYBERPUNK,
            LayoutPacks.WIN95,
            LayoutPacks.POLISHED,
        )
        var currentPack by mutableStateOf(packs.first())
        var actionCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = { actionCount++ },
                    onClose = {},
                )
            }
        }

        for ((index, pack) in packs.withIndex()) {
            composeRule.runOnIdle { currentPack = pack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_up")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals("Camera HUD orbit button must remain interactive for ${pack.key}", index + 1, actionCount)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldViewportRetainsFloatingToggleWithoutDesktopTaskbarAndHidesItWhenTaskbarIsActive() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val previousCamHudVisible = host.desktopCameraHudVisible.value
        host.setDesktopCameraHudVisible(false)
        var hasDesktopTaskbar by mutableStateOf(false)
        try {
            composeRule.setContent {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    WorldScreenHudTestHost(
                        host = host,
                        selection = selection,
                        hasDesktopTaskbar = hasDesktopTaskbar,
                    )
                }
            }
            composeRule.waitForIdle()

            // Wide tablet (1024x768dp) without DesktopTaskbar keeps the floating toggle and toggles DesktopCameraHud.
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertTrue(host.desktopCameraHudVisible.value)
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()

            // When DesktopTaskbar is active, WorldViewportAndOverlayHost suppresses its floating toggle
            // while keeping DesktopCameraHud mounted.
            composeRule.runOnIdle { hasDesktopTaskbar = true }
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(0)
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        } finally {
            host.setDesktopCameraHudVisible(previousCamHudVisible)
        }
    }

    @Test
    fun skeuomorphCameraHudAndToggleUseRoundedTactileBevelsWhileWin95AndWinampStaySharp() {
        var activePack by mutableStateOf(LayoutPacks.SKEUOMORPH)
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                capturedLook = LocalLinkpointLook.current
                Column {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                    )
                    DesktopCameraHudTaskbarToggle(
                        visible = false,
                        onToggle = {},
                    )
                }
            }
        }

        // Skeuomorph: rounded panel & button bevels matching resolved desktopAdaptation.cameraHud + positive shadow, no Bevel3DFrameElement
        composeRule.waitForIdle()
        val skeuoLook = requireNotNull(capturedLook)
        val skeuoDefaultChrome = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.SKEUOMORPH.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH),
            isChamfer = LayoutPacks.SKEUOMORPH.look.card == CardStyle.CHAMFER,
        )
        assertEquals(RoundedCornerShape(10.dp), skeuoDefaultChrome.panelShape)
        assertEquals(RoundedCornerShape(8.dp), skeuoDefaultChrome.buttonShape)
        assertTrue("SKEUOMORPH Camera HUD shadowElevation must be positive", skeuoDefaultChrome.shadowElevation > 0.dp)

        val skeuoResolvedChrome = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = skeuoLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH),
            flatOverlayChrome = skeuoLook.flatOverlayChrome,
            isChamfer = skeuoLook.look.card == CardStyle.CHAMFER,
        )
        assertTrue("SKEUOMORPH resolved panelRadius must be positive", skeuoResolvedChrome.panelRadius > 0.dp)
        assertTrue("SKEUOMORPH resolved buttonRadius must be positive", skeuoResolvedChrome.buttonRadius > 0.dp)
        assertTrue("SKEUOMORPH resolved panelShape must be RoundedCornerShape", skeuoResolvedChrome.panelShape is RoundedCornerShape)
        assertTrue("SKEUOMORPH resolved buttonShape must be RoundedCornerShape", skeuoResolvedChrome.buttonShape is RoundedCornerShape)
        assertTrue("SKEUOMORPH resolved shadowElevation must be positive", skeuoResolvedChrome.shadowElevation > 0.dp)

        val skeuoPanelModifiers = composeRule
            .onNodeWithTag("desktop_camera_hud", useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier }
        assertTrue(
            "SKEUOMORPH Camera HUD panel must not install sharp Bevel3DFrameElement",
            skeuoPanelModifiers.none { it is Bevel3DFrameElement },
        )
        val skeuoPanelBevel = skeuoPanelModifiers.filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(skeuoResolvedChrome.panelRadius, skeuoPanelBevel.cornerRadius)
        assertEquals(SurfaceCornerRadii.all(skeuoResolvedChrome.panelRadius), skeuoPanelBevel.cornerRadii)

        val skeuoToggleModifiers = composeRule
            .onNodeWithTag("desktop_taskbar_cam_hud_toggle", useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier }
        assertTrue(
            "SKEUOMORPH taskbar toggle must not install sharp Bevel3DFrameElement",
            skeuoToggleModifiers.none { it is Bevel3DFrameElement },
        )
        val skeuoToggleBevel = skeuoToggleModifiers.filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(skeuoResolvedChrome.buttonRadius, skeuoToggleBevel.cornerRadius)
        assertEquals(SurfaceCornerRadii.all(skeuoResolvedChrome.buttonRadius), skeuoToggleBevel.cornerRadii)

        // WIN95 and WINAMP: sharp RectangleShape and Bevel3DFrameElement without RoundedTactileBevelElement
        for (sharpPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnIdle { activePack = sharpPack }
            composeRule.waitForIdle()

            val sharpChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = sharpPack.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(sharpPack),
                isChamfer = sharpPack.look.card == CardStyle.CHAMFER,
            )
            assertEquals("${sharpPack.key} panelShape must be RectangleShape", RectangleShape, sharpChrome.panelShape)
            assertEquals("${sharpPack.key} buttonShape must be RectangleShape", RectangleShape, sharpChrome.buttonShape)
            assertEquals("${sharpPack.key} shadowElevation must be 0.dp", 0.dp, sharpChrome.shadowElevation)

            val sharpPanelModifiers = composeRule
                .onNodeWithTag("desktop_camera_hud", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            assertTrue(
                "${sharpPack.key} Camera HUD panel must install Bevel3DFrameElement",
                sharpPanelModifiers.any { it is Bevel3DFrameElement },
            )
            assertTrue(
                "${sharpPack.key} Camera HUD panel must not install RoundedTactileBevelElement",
                sharpPanelModifiers.none { it is RoundedTactileBevelElement },
            )

            val sharpToggleModifiers = composeRule
                .onNodeWithTag("desktop_taskbar_cam_hud_toggle", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            assertTrue(
                "${sharpPack.key} taskbar toggle must not install RoundedTactileBevelElement",
                sharpToggleModifiers.none { it is RoundedTactileBevelElement },
            )
        }
    }

    @Test
    fun desktopCameraHud_zeroesSurfaceShadowElevationForNonBevelThemesAndPreservesBevelFallback() {
        var activePack by mutableStateOf(LayoutPacks.POLISHED)
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                capturedLook = LocalLinkpointLook.current
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val polishedLook = requireNotNull(capturedLook)
        val polishedChrome = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = polishedLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.POLISHED),
            flatOverlayChrome = polishedLook.flatOverlayChrome,
            isChamfer = polishedLook.look.card == CardStyle.CHAMFER,
        )
        assertTrue(
            "POLISHED Camera HUD must preserve positive shadowElevation token for contract compatibility",
            polishedChrome.shadowElevation > 0.dp,
        )
        assertTrue(
            "POLISHED Camera HUD must have enabled desktopShadow spec",
            polishedChrome.shadow.enabled && polishedChrome.shadow.blurRadius > 0.dp,
        )

        val polishedModifiers = composeRule
            .onNodeWithTag("desktop_camera_hud", useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier }
        val polishedElevations = extractModifierShadowElevations(polishedModifiers)
        assertTrue(
            "Non-bevel DesktopCameraHud must pass shadowElevationOverride = 0.dp so desktopShadow is not doubled, got $polishedElevations",
            polishedElevations.none { it > 0f },
        )

        // Sharp-bevel themes (WIN95 and WINAMP) keep Material shadowElevation at 0.dp so blurred
        // Material elevation does not stack with the 2.dp hard-offset Modifier.desktopShadow.
        for (sharpPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnIdle { activePack = sharpPack }
            composeRule.waitForIdle()

            val sharpModifiers = composeRule
                .onNodeWithTag("desktop_camera_hud", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            val sharpElevations = extractModifierShadowElevations(sharpModifiers)
            assertTrue(
                "Sharp-bevel DesktopCameraHud (${sharpPack.key}) must keep Material shadowElevation at 0.dp, got $sharpElevations",
                sharpElevations.none { it > 0f },
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHud_rendersHardOffsetDesktopShadowForWin95AndWinampAndSuppressesWhenFlat() {
        var activePack by mutableStateOf(LayoutPacks.WIN95)
        var flatOverlayChrome by mutableStateOf(false)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    val baseLook = LocalLinkpointLook.current
                    val effectiveLook = if (flatOverlayChrome) {
                        baseLook.copy(flatOverlayChrome = true)
                    } else {
                        baseLook
                    }
                    CompositionLocalProvider(LocalLinkpointLook provides effectiveLook) {
                        Box(
                            modifier = Modifier
                                .size(480.dp)
                                .background(Color.White)
                                .testTag("camera_hud_shadow_canvas"),
                            contentAlignment = Alignment.Center,
                        ) {
                            DesktopCameraHud(
                                camMode = CameraMode.ORBIT,
                                onAction = {},
                                onClose = {},
                            )
                        }
                    }
                }
            }
        }

        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val expectedChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = pack.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(pack),
                flatOverlayChrome = false,
                isChamfer = pack.look.card == CardStyle.CHAMFER,
            )
            assertTrue(
                "${pack.key} cameraHud shadow must be enabled with 2.dp hard-offset and 0.dp blur",
                expectedChrome.shadow.enabled &&
                    expectedChrome.shadow.offsetX == 2.dp &&
                    expectedChrome.shadow.offsetY == 2.dp &&
                    expectedChrome.shadow.blurRadius == 0.dp &&
                    expectedChrome.shadow.color.alpha > 0f,
            )
            assertEquals(
                "${pack.key} LookResolver cameraHud shadowElevation must remain 0.dp for sharp-bevel",
                0.dp,
                expectedChrome.shadowElevation,
            )

            composeRule.runOnIdle {
                activePack = pack
                flatOverlayChrome = false
            }
            composeRule.waitForIdle()

            val rootView = requireNotNull(hostView)
            val canvasBounds = composeRule.onNodeWithTag("camera_hud_shadow_canvas").fetchSemanticsNode().boundsInRoot
            val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud").fetchSemanticsNode().boundsInRoot
            val relLeft = (hudBounds.left - canvasBounds.left).roundToInt()
            val relTop = (hudBounds.top - canvasBounds.top).roundToInt()
            val relRight = (hudBounds.right - canvasBounds.left).roundToInt()
            val relBottom = (hudBounds.bottom - canvasBounds.top).roundToInt()
            val midX = (relLeft + relRight) / 2
            val midY = (relTop + relBottom) / 2

            val expectedShadowColor = expectedChrome.shadow.color.compositeOver(Color.White)
            val shadowBitmap = captureNodeBitmap(rootView, "camera_hud_shadow_canvas")

            val bottomShadowPixel = Color(shadowBitmap.getPixel(midX, relBottom + 1))
            val rightShadowPixel = Color(shadowBitmap.getPixel(relRight + 1, midY))
            val pastBottomEdgePixel = Color(shadowBitmap.getPixel(midX, relBottom + 4))
            val pastRightEdgePixel = Color(shadowBitmap.getPixel(relRight + 4, midY))
            val topOppositePixel = Color(shadowBitmap.getPixel(midX, relTop - 2))
            val leftOppositePixel = Color(shadowBitmap.getPixel(relLeft - 2, midY))

            assertTrue(
                "${pack.key} Camera HUD must render 2.dp hard-offset shadow below bottom bevel edge (expected ~$expectedShadowColor, got $bottomShadowPixel)",
                abs(bottomShadowPixel.red - expectedShadowColor.red) < 0.08f &&
                    abs(bottomShadowPixel.green - expectedShadowColor.green) < 0.08f &&
                    abs(bottomShadowPixel.blue - expectedShadowColor.blue) < 0.08f,
            )
            assertTrue(
                "${pack.key} Camera HUD must render 2.dp hard-offset shadow outside right bevel edge (expected ~$expectedShadowColor, got $rightShadowPixel)",
                abs(rightShadowPixel.red - expectedShadowColor.red) < 0.08f &&
                    abs(rightShadowPixel.green - expectedShadowColor.green) < 0.08f &&
                    abs(rightShadowPixel.blue - expectedShadowColor.blue) < 0.08f,
            )
            assertEquals(
                "${pack.key} hard-offset shadow must not blur past 2.dp bottom edge",
                Color.White,
                pastBottomEdgePixel,
            )
            assertEquals(
                "${pack.key} hard-offset shadow must not blur past 2.dp right edge",
                Color.White,
                pastRightEdgePixel,
            )
            assertEquals(
                "${pack.key} top edge opposite positive shadow offset must remain white",
                Color.White,
                topOppositePixel,
            )
            assertEquals(
                "${pack.key} left edge opposite positive shadow offset must remain white",
                Color.White,
                leftOppositePixel,
            )

            // Under flatOverlayChrome = true, the 2.dp hard-offset shadow must disappear.
            composeRule.runOnIdle { flatOverlayChrome = true }
            composeRule.waitForIdle()
            val flatBitmap = captureNodeBitmap(rootView, "camera_hud_shadow_canvas")
            assertEquals(
                "${pack.key} flatOverlayChrome must suppress bottom hard-offset shadow",
                Color.White,
                Color(flatBitmap.getPixel(midX, relBottom + 1)),
            )
            assertEquals(
                "${pack.key} flatOverlayChrome must suppress right hard-offset shadow",
                Color.White,
                Color(flatBitmap.getPixel(relRight + 1, midY)),
            )
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopCameraHudAndTaskbarToggleConsumePointerAndScrollEventsWithoutBlockingControlsOrViewport() {
        var leakedScrolls = 0
        var leakedPresses = 0
        var leakedMoves = 0
        var leakedReleases = 0
        val receivedActions = mutableListOf<DesktopCameraHudAction>()
        var closeCount = 0
        var toggleCount = 0
        var hudVisible by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    if (event.changes.any { !it.isConsumed }) {
                                        when (event.type) {
                                            PointerEventType.Scroll -> leakedScrolls++
                                            PointerEventType.Press -> leakedPresses++
                                            PointerEventType.Move -> leakedMoves++
                                            PointerEventType.Release -> leakedReleases++
                                        }
                                    }
                                }
                            }
                        },
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .size(120.dp)
                            .testTag("open_viewport_area"),
                    )
                    if (hudVisible) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = { receivedActions += it },
                            onClose = {
                                closeCount++
                                hudVisible = false
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 24.dp, bottom = 24.dp),
                        )
                    }
                    DesktopCameraHudTaskbarToggle(
                        visible = hudVisible,
                        onToggle = {
                            toggleCount++
                            hudVisible = !hudVisible
                        },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 24.dp, bottom = 24.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Mouse-wheel scroll over HUD title and HUD button must not leak to the viewport.
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_title").performMouseInput {
            moveTo(center)
            scroll(delta = 2f)
        }
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_up").performMouseInput {
            moveTo(center)
            scroll(delta = -2f)
        }
        composeRule.waitForIdle()
        assertEquals("Scroll over DesktopCameraHud must not leak", 0, leakedScrolls)

        // Clicking non-interactive HUD title and dragging across the HUD must not leak.
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_title").performTouchInput {
            click(center)
        }
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_title").performTouchInput {
            down(center)
            moveBy(Offset(24f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Press over DesktopCameraHud must not leak", 0, leakedPresses)
        assertEquals("Move/drag over DesktopCameraHud must not leak", 0, leakedMoves)
        assertEquals("Release over DesktopCameraHud must not leak", 0, leakedReleases)

        // HUD controls remain interactive without leaking pointer events.
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_up").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopCameraHudAction.ORBIT_UP), receivedActions)
        assertEquals("Button click press must not leak", 0, leakedPresses)
        assertEquals("Button click release must not leak", 0, leakedReleases)

        // Mouse-wheel scroll and drag over taskbar toggle must not leak.
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performMouseInput {
            moveTo(center)
            scroll(delta = 3f)
        }
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performTouchInput {
            down(center)
            moveBy(Offset(24f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Scroll over taskbar toggle must not leak", 0, leakedScrolls)
        assertEquals("Press over taskbar toggle must not leak", 0, leakedPresses)
        assertEquals("Move/drag over taskbar toggle must not leak", 0, leakedMoves)
        assertEquals("Release over taskbar toggle must not leak", 0, leakedReleases)

        // Close button hides HUD and taskbar toggle reopens it without leaking.
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeCount)
        composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
        assertEquals("Close click must not leak press", 0, leakedPresses)
        assertEquals("Close click must not leak release", 0, leakedReleases)

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggleCount)
        val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        assertEquals("Taskbar toggle click must not leak press", 0, leakedPresses)
        assertEquals("Taskbar toggle click must not leak release", 0, leakedReleases)

        // Open viewport area outside the HUD and taskbar toggle must pass events through unconsumed.
        val _ = composeRule.onNodeWithTag("open_viewport_area").performMouseInput {
            moveTo(center)
            scroll(delta = 1f)
        }
        val _ = composeRule.onNodeWithTag("open_viewport_area").performTouchInput {
            down(center)
            moveBy(Offset(24f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Scroll on open viewport must pass through unconsumed", leakedScrolls > 0)
        assertTrue("Press on open viewport must pass through unconsumed", leakedPresses > 0)
        assertTrue("Move on open viewport must pass through unconsumed", leakedMoves > 0)
        assertTrue("Release on open viewport must pass through unconsumed", leakedReleases > 0)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudAndTaskbarToggleScaleWithActionClusterScaleAndPreserveTouchTargets() {
        var hudScale by mutableFloatStateOf(1.0f)
        val maxWidthCap = 300.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(modifier = Modifier.size(width = 840.dp, height = 480.dp)) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                        maxWidthDp = maxWidthCap,
                        hudScale = hudScale,
                    )
                    DesktopCameraHudTaskbarToggle(
                        visible = true,
                        onToggle = {},
                        modifier = Modifier.align(Alignment.BottomStart),
                        hudScale = hudScale,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val hudBounds100 = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().getUnclippedBoundsInRoot()
        val toggleBounds100 = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(DESKTOP_CAMERA_HUD_WIDTH.value, hudBounds100.width.value, 1.5f)

        composeRule.runOnIdle { hudScale = 0.75f }
        composeRule.waitForIdle()
        val hudBounds075 = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().getUnclippedBoundsInRoot()
        val toggleBounds075 = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 0.75x DesktopCameraHud width (${hudBounds075.width}) to shrink below 1.0x (${hudBounds100.width})",
            hudBounds075.width < hudBounds100.width - 1.dp,
        )
        val interactiveTags = listOf(
            "desktop_camera_hud_close",
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
            "desktop_taskbar_cam_hud_toggle",
        )
        for (tag in interactiveTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        assertTrue("Taskbar toggle at 0.75x must keep >= 48dp height", toggleBounds075.height >= 47.5.dp)

        composeRule.runOnIdle { hudScale = 1.40f }
        composeRule.waitForIdle()
        val hudBounds140 = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().getUnclippedBoundsInRoot()
        val toggleBounds140 = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 1.40x DesktopCameraHud width (${hudBounds140.width}) to grow above 1.0x (${hudBounds100.width})",
            hudBounds140.width > hudBounds100.width + 1.dp,
        )
        assertTrue(
            "Expected 1.40x DesktopCameraHud height (${hudBounds140.height}) to grow above 1.0x (${hudBounds100.height})",
            hudBounds140.height > hudBounds100.height + 1.dp,
        )
        assertTrue(
            "Expected 1.40x DesktopCameraHud width (${hudBounds140.width}) to respect maxWidthDp ($maxWidthCap)",
            hudBounds140.width <= maxWidthCap + 1.dp,
        )
        assertTrue(
            "Expected 1.40x DesktopCameraHudTaskbarToggle height (${toggleBounds140.height}) to grow above 1.0x (${toggleBounds100.height})",
            toggleBounds140.height > toggleBounds100.height + 1.dp,
        )
        assertTrue(
            "Expected 1.40x DesktopCameraHudTaskbarToggle width (${toggleBounds140.width}) to grow above 1.0x (${toggleBounds100.width})",
            toggleBounds140.width > toggleBounds100.width + 1.dp,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudExposesOverlayPaneTraversalAndDismissesOnEscape() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedTitle = context.getString(R.string.desktop_camera_hud_title)
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var hudVisible by mutableStateOf(true)
        var closeCount = 0
        var parentEscapeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                    parentEscapeCount++
                                    true
                                } else {
                                    false
                                }
                            },
                    ) {
                        if (hudVisible) {
                            DesktopCameraHud(
                                camMode = CameraMode.ORBIT,
                                onAction = {},
                                onClose = {
                                    closeCount++
                                    hudVisible = false
                                },
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher("paneTitle == '$expectedTitle' and isTraversalGroup == true") { node ->
                    node.config.getOrNull(SemanticsProperties.PaneTitle) == expectedTitle &&
                        node.config.getOrNull(SemanticsProperties.IsTraversalGroup) == true
                },
            )

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_up")
            .performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused()
            .performKeyInput {
                pressKey(Key.Escape)
            }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
        assertEquals(1, closeCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)
        assertEquals(0, parentEscapeCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudIgnoresNonEscapeKeysAndEscapeKeyUp() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var closeCount = 0
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = { closeCount++ },
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_up")
            .performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused()
            .performKeyInput {
                pressKey(Key.DirectionRight)
                pressKey(Key.Tab)
                pressKey(Key.Back)
            }
        composeRule.runOnIdle {
            val _ = requireNotNull(hostView).dispatchKeyEvent(
                AndroidKeyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_ESCAPE),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        assertEquals(0, closeCount)
        assertTrue("Expected no audio feedback for non-Escape keys or Escape KeyUp, got $capturedSounds", capturedSounds.isEmpty())

        // Verify a full Escape KeyDown + KeyUp press while still mounted only fires onClose once (ignoring KeyUp).
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_up")
            .performKeyInput {
                pressKey(Key.Escape)
            }
        composeRule.waitForIdle()

        assertEquals(1, closeCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun hoistedDesktopCameraHudRendersAndDeliversClicksAboveBottomRightInventoryFloater() {
        assertTrue(shouldHoistDesktopCameraHud(hasOverlayBridge = true, isDesktopFloatersActive = true, hud2dEditLayoutMode = false))
        assertFalse(shouldHoistDesktopCameraHud(hasOverlayBridge = true, isDesktopFloatersActive = true, hud2dEditLayoutMode = true))
        assertFalse(shouldHoistDesktopCameraHud(hasOverlayBridge = true, isDesktopFloatersActive = false, hud2dEditLayoutMode = false))
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val prevCamHud = host.desktopCameraHudVisible.value
        val prevZen = host.layoutState.value.zen
        host.setDesktopCameraHudVisible(false)
        val _ = host.layoutPackController.setZen(false)
        host.floatLayoutPanel("inventory")
        val engine = FakeWorldRenderEngine().apply { cameraRig.resetToDefault(0f) }
        val initYaw = engine.cameraRig.yaw
        val initPitch = engine.cameraRig.pitch
        var invClicks = 0
        var modalOpen by mutableStateOf(false)
        try {
            composeRule.setContent {
                HoistedDesktopCameraHudTestHarness(
                    host = host,
                    engine = engine,
                    modalOpen = modalOpen,
                    onDismissModal = { modalOpen = false },
                    onInventoryBodyClick = { invClicks++ },
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithTag("desktop_camera_hud").assertCountEquals(0)
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithTag("desktop_camera_hud").assertCountEquals(1)
            val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().getUnclippedBoundsInRoot()
            val invBounds = composeRule.onNodeWithTag("desktop_floater_inventory").getUnclippedBoundsInRoot()
            assertTrue(hudBounds.right > invBounds.left && hudBounds.bottom > invBounds.top)
            for (tag in listOf("desktop_camera_hud_orbit_up", "desktop_camera_hud_orbit_left", "desktop_camera_hud_mode_toggle")) {
                val _ = composeRule.onNodeWithTag(tag).performClick()
            }
            composeRule.waitForIdle()
            assertTrue(abs(engine.cameraRig.pitch - initPitch) > 0.01f)
            assertTrue(abs(engine.cameraRig.yaw - initYaw) > 0.01f)
            assertEquals(CameraMode.MOUSELOOK, engine.cameraRig.mode)
            assertEquals(0, invClicks)
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_reset").performClick()
            composeRule.waitForIdle()
            assertEquals(CameraMode.ORBIT, engine.cameraRig.mode)
            composeRule.runOnIdle {
                val _ = host.layoutPackController.setZen(true)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithTag("desktop_camera_hud").assertCountEquals(0)
            composeRule.runOnIdle {
                val _ = host.layoutPackController.setZen(false)
                modalOpen = true
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertIsDisplayed()
            composeRule.runOnIdle { modalOpen = false }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
            composeRule.waitForIdle()
            assertFalse(host.desktopCameraHudVisible.value)
            val _ = composeRule.onAllNodesWithTag("desktop_camera_hud").assertCountEquals(0)
        } finally {
            host.closeLayoutPanel("inventory")
            val _ = host.layoutPackController.setZen(prevZen)
            host.setDesktopCameraHudVisible(prevCamHud)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudScalesHeaderModeTextAndGridIconsAt075x100xAnd140x() {
        var currentScale by mutableFloatStateOf(0.75f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(Modifier.fillMaxSize()) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                        hudScale = currentScale,
                    )
                }
            }
        }

        fun readFontSize(tag: String): Float {
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            return results.first().layoutInput.style.fontSize.value
        }

        val gridIconTags = listOf(
            "desktop_camera_hud_orbit_up_icon",
            "desktop_camera_hud_orbit_down_icon",
            "desktop_camera_hud_orbit_left_icon",
            "desktop_camera_hud_reset_icon",
            "desktop_camera_hud_orbit_right_icon",
        )

        composeRule.waitForIdle()
        val title075 = readFontSize("desktop_camera_hud_title")
        val mode075 = readFontSize("desktop_camera_hud_mode_toggle")
        val icons075 = gridIconTags.associateWith {
            composeRule.onNodeWithTag(it, useUnmergedTree = true).getUnclippedBoundsInRoot().width
        }
        val resetBtn075 = composeRule.onNodeWithTag("desktop_camera_hud_reset").getUnclippedBoundsInRoot()
        assertTrue("0.75x reset button must preserve 48dp floor", resetBtn075.height >= 48.dp)

        currentScale = 1.0f
        composeRule.waitForIdle()
        val title100 = readFontSize("desktop_camera_hud_title")
        val mode100 = readFontSize("desktop_camera_hud_mode_toggle")
        val icons100 = gridIconTags.associateWith {
            composeRule.onNodeWithTag(it, useUnmergedTree = true).getUnclippedBoundsInRoot().width
        }

        currentScale = 1.40f
        composeRule.waitForIdle()
        val title140 = readFontSize("desktop_camera_hud_title")
        val mode140 = readFontSize("desktop_camera_hud_mode_toggle")
        val icons140 = gridIconTags.associateWith {
            composeRule.onNodeWithTag(it, useUnmergedTree = true).getUnclippedBoundsInRoot().width
        }
        val resetBtn140 = composeRule.onNodeWithTag("desktop_camera_hud_reset").getUnclippedBoundsInRoot()

        assertTrue("1.40x reset button (${resetBtn140.height}) must scale above 66dp", resetBtn140.height >= 66.dp)
        assertTrue("Title fontSize must scale from 0.75x ($title075) to 1.0x ($title100)", title075 < title100)
        assertTrue("Title fontSize must scale from 1.0x ($title100) to 1.40x ($title140)", title100 < title140)
        assertTrue("Mode toggle fontSize must scale from 0.75x ($mode075) to 1.0x ($mode100)", mode075 < mode100)
        assertTrue("Mode toggle fontSize must scale from 1.0x ($mode100) to 1.40x ($mode140)", mode100 < mode140)
        for (tag in gridIconTags) {
            assertTrue(
                "$tag width must scale from 0.75x (${icons075[tag]}) to 1.0x (${icons100[tag]})",
                icons075.getValue(tag) < icons100.getValue(tag),
            )
            assertTrue(
                "$tag width must scale from 1.0x (${icons100[tag]}) to 1.40x (${icons140[tag]})",
                icons100.getValue(tag) < icons140.getValue(tag),
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudRendersStargateChevronAccentAndDividerOnlyForStargatePack() {
        // Deterministic chevron active index mapping across all CameraMode entries
        val mappedIndices = CameraMode.entries.associateWith { resolveStargateCameraHudChevronActiveIndex(it) }
        assertEquals(CameraMode.entries.size, mappedIndices.values.toSet().size)
        for ((mode, index) in mappedIndices) {
            assertTrue("Chevron index for $mode must be in 0..6, got $index", index in 0..6)
        }

        // Verify WCAG AA non-text contrast across Stargate palettes (dark, light, high-contrast)
        val stargatePalettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.byKey("stargate_sg1"),
            Palettes.byKey("stargate_destiny"),
            Palettes.ALL.first { it.light },
        )
        for (palette in stargatePalettes) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, extra, palette.effects, palette.desktopAdaptation)
            val tactical = stargateTacticalColors(
                colorScheme = cs,
                surfaceBackground = look.viewportOverlaySurface,
                highContrast = look.highContrast,
            )
            val bg = look.viewportOverlaySurface.copy(alpha = 1f)
            assertTrue(
                "Stargate divider contrast for ${palette.key} must satisfy WCAG AA chrome (>= 3.0)",
                ColorContrast.contrastRatio(tactical.divider, bg) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate active chevron contrast for ${palette.key} must satisfy WCAG AA chrome (>= 3.0)",
                ColorContrast.contrastRatio(tactical.chevronActive, bg) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        var currentPack by mutableStateOf(LayoutPacks.STARGATE)
        var currentPalette by mutableStateOf(Palettes.byKey("stargate_atlantis"))
        var currentMode by mutableStateOf(CameraMode.ORBIT)

        composeRule.setContent {
            LinkpointTheme(palette = currentPalette, layout = currentPack) {
                DesktopCameraHud(
                    camMode = currentMode,
                    onAction = {},
                    onClose = {},
                )
            }
        }

        for (palette in stargatePalettes) {
            composeRule.runOnUiThread { currentPalette = palette }
            composeRule.waitForIdle()

            val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val chevronNode = composeRule.onNodeWithTag("desktop_camera_hud_stargate_chevron_accent", useUnmergedTree = true)
                .assertIsDisplayed()
            val chevronBounds = chevronNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Chevron accent height must stay compact (~4.dp) for ${palette.key}, got ${chevronBounds.height}",
                chevronBounds.height in 3.dp..5.dp,
            )
            assertTrue(
                "Chevron accent must stay within HUD width bounds for ${palette.key}",
                chevronBounds.left >= hudBounds.left && chevronBounds.right <= hudBounds.right,
            )
            assertNull(
                "Chevron accent must remain purely decorative with no TalkBack contentDescription",
                chevronNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
            )
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_stargate_divider")
                .assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_camera_hud_header_divider")
                .assertDoesNotExist()
        }

        // Switching camera mode keeps chevron accent and divider displayed
        composeRule.runOnUiThread { currentMode = CameraMode.MOUSELOOK }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_stargate_chevron_accent", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_stargate_divider")
            .assertIsDisplayed()

        // Non-Stargate packs must omit Stargate chevron accent and divider
        val nonStargatePacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.POLISHED,
            LayoutPacks.LCARS,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.WIN95,
            LayoutPacks.CYBERPUNK,
        )
        for (pack in nonStargatePacks) {
            composeRule.runOnUiThread { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_camera_hud_stargate_chevron_accent", useUnmergedTree = true)
                .assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_camera_hud_stargate_divider")
                .assertDoesNotExist()
        }
    }

    @Test
    fun desktopCameraHudEmitsSwissGridHairlineDividerInStandardAndHighContrast() {
        var currentPack by mutableStateOf(LayoutPacks.SWISS)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = currentPack,
                highContrastOverride = highContrast,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val stdDividerBounds = composeRule.onNodeWithTag("desktop_camera_hud_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Standard Swiss Grid Camera HUD divider must render at 1.dp",
            1f,
            stdDividerBounds.height.value,
            0.25f,
        )
        composeRule.onNodeWithTag("desktop_camera_hud_header_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_camera_hud_stargate_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_camera_hud_art_deco_divider").assertDoesNotExist()

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcDividerBounds = composeRule.onNodeWithTag("desktop_camera_hud_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "High Contrast Swiss Grid Camera HUD divider must render at 2.dp",
            2f,
            hcDividerBounds.height.value,
            0.25f,
        )

        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.MAC_AQUA, LayoutPacks.STARGATE, LayoutPacks.RULE_RAIL)) {
            composeRule.runOnIdle {
                currentPack = pack
                highContrast = false
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_camera_hud_swiss_divider").assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudOrbitalHudRendersBeaconAndAccentBorderAcrossGlassAndHighContrastModes() {
        var currentPack by mutableStateOf(LayoutPacks.ORBITAL)
        var currentPaletteKey by mutableStateOf("orbital_dark")
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var capturedColorScheme by mutableStateOf<ColorScheme?>(null)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentPack,
                glassEffectsEnabled = glassEnabled,
                highContrastOverride = highContrast,
            ) {
                capturedColorScheme = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }

        val orbitalModes = listOf(
            Triple("frosted", true, false),
            Triple("glass-off", false, false),
            Triple("high-contrast", true, true),
        )
        for ((modeLabel, modeGlass, modeHighContrast) in orbitalModes) {
            composeRule.runOnIdle {
                currentPack = LayoutPacks.ORBITAL
                currentPaletteKey = "orbital_dark"
                glassEnabled = modeGlass
                highContrast = modeHighContrast
            }
            composeRule.waitForIdle()

            val cs = requireNotNull(capturedColorScheme)
            val look = requireNotNull(capturedLook)
            val expectedColor = resolveOrbitalCapsuleBorderColor(cs, highContrast = look.highContrast)
            val expectedStroke = look.borderStroke(
                color = expectedColor,
                width = resolveHighContrastShellRuleWidth(
                    layoutBorderWidth = LayoutPacks.ORBITAL.borderWidth,
                    controlBorderWidth = look.controlBorderWidth,
                ),
            )

            val beaconNode = composeRule.onNodeWithTag("desktop_camera_hud_orbital_beacon", useUnmergedTree = true)
                .assertIsDisplayed()
            val beaconBounds = beaconNode.getUnclippedBoundsInRoot()
            assertEquals("ORBITAL_HUD ($modeLabel) beacon width must be 8.dp", 8f, beaconBounds.width.value, 0.5f)
            assertEquals("ORBITAL_HUD ($modeLabel) beacon height must be 8.dp", 8f, beaconBounds.height.value, 0.5f)
            assertNull(
                "ORBITAL_HUD ($modeLabel) beacon must remain purely decorative with no TalkBack contentDescription",
                beaconNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
            )

            val hudNode = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().fetchSemanticsNode()
            val observedBorders = hudNode.observedBorders()

            if (modeGlass && !modeHighContrast) {
                assertTrue(
                    "ORBITAL_HUD ($modeLabel) must avoid double border by suppressing Surface BorderModifierNodeElement under frosted glass",
                    observedBorders.isEmpty(),
                )
                val hudGlass = hudNode.layoutInfo.getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<ThemedLiquidGlassElement>()
                    .single()
                assertTrue("ORBITAL_HUD ($modeLabel) frosted rim must be enabled", hudGlass.drawRim)
                assertEquals("ORBITAL_HUD ($modeLabel) frosted rim border color", expectedColor, hudGlass.borderColor)
                assertEquals("ORBITAL_HUD ($modeLabel) frosted rim border width", expectedStroke.width, hudGlass.rimWidth)
            } else {
                val surfaceBorder = observedBorders.singleOrNull()
                assertNotNull("ORBITAL_HUD ($modeLabel) must render Surface BorderModifierNodeElement", surfaceBorder)
                assertEquals("ORBITAL_HUD ($modeLabel) Surface border color", expectedColor, surfaceBorder?.color)
                assertEquals("ORBITAL_HUD ($modeLabel) Surface border width", expectedStroke.width, surfaceBorder?.width)
            }
        }

        // LIQUID_GLASS must omit Orbital beacon and retain generic frosted glass rim without accent borderColor override
        composeRule.runOnIdle {
            currentPack = LayoutPacks.LIQUID_GLASS
            currentPaletteKey = "liquid_glass"
            glassEnabled = true
            highContrast = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_camera_hud_orbital_beacon", useUnmergedTree = true).assertDoesNotExist()
        val liquidHudNode = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().fetchSemanticsNode()
        assertTrue(
            "LIQUID_GLASS camera HUD must not render Orbital Surface border under frosted glass",
            liquidHudNode.observedBorders().isEmpty(),
        )
        val liquidGlass = liquidHudNode.layoutInfo.getModifierInfo()
            .map { it.modifier }
            .filterIsInstance<ThemedLiquidGlassElement>()
            .single()
        assertTrue("LIQUID_GLASS camera HUD must retain generic frosted rim", liquidGlass.drawRim)
        assertNull("LIQUID_GLASS camera HUD must not override frosted rim with Orbital accent color", liquidGlass.borderColor)

        // Other non-Orbital packs must also omit the Orbital beacon
        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.LCARS, LayoutPacks.MAC_AQUA, LayoutPacks.WIN95, LayoutPacks.STARGATE)) {
            composeRule.runOnIdle {
                currentPack = pack
                currentPaletteKey = Palettes.ALL.first().key
                glassEnabled = true
                highContrast = false
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_camera_hud_orbital_beacon", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudRenders3x3SpatialCrossAboveFullWidthUnclippedModeToggle() {
        var camMode by mutableStateOf(CameraMode.ORBIT)
        var hudScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                DesktopCameraHud(
                    camMode = camMode,
                    onAction = {},
                    onClose = {},
                    hudScale = hudScale,
                )
            }
        }

        for (scale in listOf(0.75f, 1.0f, 1.40f)) {
            composeRule.runOnIdle { hudScale = scale }
            composeRule.waitForIdle()

            val up = composeRule.onNodeWithTag("desktop_camera_hud_orbit_up").assertIsDisplayed().getUnclippedBoundsInRoot()
            val down = composeRule.onNodeWithTag("desktop_camera_hud_orbit_down").assertIsDisplayed().getUnclippedBoundsInRoot()
            val left = composeRule.onNodeWithTag("desktop_camera_hud_orbit_left").assertIsDisplayed().getUnclippedBoundsInRoot()
            val reset = composeRule.onNodeWithTag("desktop_camera_hud_reset").assertIsDisplayed().getUnclippedBoundsInRoot()
            val right = composeRule.onNodeWithTag("desktop_camera_hud_orbit_right").assertIsDisplayed().getUnclippedBoundsInRoot()
            val modeToggle = composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertTrue("Scale $scale: Orbit Up must be above Reset View", up.bottom <= reset.top)
            assertTrue("Scale $scale: Orbit Down must be below Reset View", down.top >= reset.bottom)
            assertTrue("Scale $scale: Orbit Left must be left of Reset View", left.right <= reset.left)
            assertTrue("Scale $scale: Orbit Right must be right of Reset View", right.left >= reset.right)
            assertEquals("Scale $scale: Orbit Up and Reset View must share column", reset.left.value, up.left.value, 1f)
            assertEquals("Scale $scale: Orbit Down and Reset View must share column", reset.left.value, down.left.value, 1f)
            assertEquals("Scale $scale: Orbit Left and Reset View must share row", reset.top.value, left.top.value, 1f)
            assertEquals("Scale $scale: Orbit Right and Reset View must share row", reset.top.value, right.top.value, 1f)

            // Mode toggle sits below Orbit Down and spans the full 3-column pad width.
            assertTrue("Scale $scale: Mode toggle must sit below Orbit Down", modeToggle.top >= down.bottom)
            assertEquals("Scale $scale: Mode toggle left edge must match Orbit Left", left.left.value, modeToggle.left.value, 1.5f)
            assertEquals("Scale $scale: Mode toggle right edge must match Orbit Right", right.right.value, modeToggle.right.value, 1.5f)

            // Verify neither ORB nor LOOK overflows/ellipsizes.
            for (mode in listOf(CameraMode.ORBIT, CameraMode.MOUSELOOK)) {
                composeRule.runOnIdle { camMode = mode }
                composeRule.waitForIdle()
                val textLayouts = mutableListOf<TextLayoutResult>()
                val _ = composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle")
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                        val _ = action(textLayouts)
                    }
                assertTrue("Scale $scale mode $mode must produce text layout", textLayouts.isNotEmpty())
                val layoutResult = textLayouts.first()
                assertEquals("Scale $scale mode $mode must render on a single line", 1, layoutResult.lineCount)
                assertFalse(
                    "Scale $scale mode $mode label must not ellipsize " +
                        "(size=${layoutResult.size}, constraints=${layoutResult.layoutInput.constraints}, btnBounds=$modeToggle)",
                    layoutResult.isLineEllipsized(0),
                )
                assertFalse(
                    "Scale $scale mode $mode label must not overflow height " +
                        "(size=${layoutResult.size}, constraints=${layoutResult.layoutInput.constraints}, btnBounds=$modeToggle)",
                    layoutResult.didOverflowHeight,
                )
                assertTrue(
                    "Scale $scale mode $mode label (${layoutResult.size.width}px) must fit within available width (${layoutResult.layoutInput.constraints.maxWidth}px)",
                    layoutResult.size.width <= layoutResult.layoutInput.constraints.maxWidth,
                )
            }
        }
    }

    private fun extractModifierShadowElevations(modifiers: List<Modifier>): List<Float> = modifiers.mapNotNull { modifier ->
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name == "shadowElevation" &&
                    (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
            }
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Float
            }
    }
}
