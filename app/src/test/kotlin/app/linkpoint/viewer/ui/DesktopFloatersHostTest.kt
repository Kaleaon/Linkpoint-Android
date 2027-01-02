package app.linkpoint.viewer.ui

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostSettingsBackupController
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.layoutPackOverrides
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpDockSlot
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LcarsDecorativeLabelKey
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.Win95TitlebarGradientColors
import app.linkpoint.viewer.ui.components.buildFloaterMoveCustomActions
import app.linkpoint.viewer.ui.components.buildFloaterResizeCustomActions
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.resolveStargateTacticalFrameColors
import app.linkpoint.viewer.ui.components.resolveWin95TitlebarGradientColors
import app.linkpoint.viewer.ui.components.stepDesktopFloaterRect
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1440dp-h900dp-land")
class DesktopFloatersHostTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host = ViewerHost(app)
        host.updateLayoutViewport(1440, 900)
    }

    @After
    fun tearDown() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
        host.close()
    }

    @Test
    fun rendersFiveSimultaneousFloatersOverLiveWorldBaseLayer() {
        host.floatLayoutPanel("chat", LpRect(16, 460, 440, 300))
        host.floatLayoutPanel("radar", LpRect(920, 16, 340, 340))
        host.floatLayoutPanel("friends", LpRect(16, 16, 340, 340))
        host.floatLayoutPanel("inventory", LpRect(840, 380, 420, 380))
        host.floatLayoutPanel("map", LpRect(440, 40, 400, 340))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        composeRule.onNodeWithTag("fake_world_viewport").assertIsDisplayed()
        for (panelId in listOf("chat", "radar", "friends", "inventory", "map")) {
            composeRule.onNodeWithTag("desktop_floater_$panelId").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()
        }
    }

    @Test
    fun titlebarDragFocusShadeMinimiseCloseAndModalOverlayWorkEndToEnd() {
        host.floatLayoutPanel("friends", LpRect(40, 40, 320, 280))
        host.floatLayoutPanel("radar", LpRect(360, 80, 320, 280))
        var modalOpen by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    activeModalTitle = if (modalOpen) "Login" else null,
                    onDismissModal = { modalOpen = false },
                    modalContent = if (modalOpen) {
                        { Text(text = "modal", modifier = Modifier.testTag("fake_login_modal_body")) }
                    } else {
                        null
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        // Clicking an obscured floater's titlebar raises its stackIndex above radar.
        val radarStackBefore = host.layoutState.value.panels["radar"]!!.stackIndex
        composeRule.onNodeWithTag("floater_titlebar_friends").performClick()
        composeRule.waitForIdle()
        val friendsStackAfter = host.layoutState.value.panels["friends"]!!.stackIndex
        assertTrue("Focusing friends must raise it above radar", friendsStackAfter > radarStackBefore)

        // Dragging titlebar updates floatRectDp and clamps inside viewport.
        val beforeRect = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        composeRule.onNodeWithTag("floater_titlebar_friends").performTouchInput {
            swipe(
                start = Offset(left + 32f, centerY),
                end = Offset(left + 152f, centerY + 60f),
                durationMillis = 150L,
            )
        }
        composeRule.waitForIdle()
        val afterRect = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertEquals(LpDockSlot.FLOATING, host.layoutState.value.panels["friends"]?.slot)
        assertTrue("Dragging titlebar should move xDp", afterRect.xDp > beforeRect.xDp)
        assertTrue(afterRect.xDp + afterRect.widthDp <= 1440)
        assertTrue(afterRect.yDp + afterRect.heightDp <= 900)

        // Shade collapses body to header strip; clicking again restores body.
        composeRule.onNodeWithTag("floater_shade_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_friends").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_shade_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_friends").assertIsDisplayed()

        // Minimise hides floater off-canvas and exposes restore chip in tray.
        composeRule.onNodeWithTag("floater_minimise_radar").performClick()
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["radar"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_radar").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_restore_radar").assertIsDisplayed()

        // Restoring from tray brings radar back.
        composeRule.onNodeWithTag("desktop_restore_radar").performClick()
        composeRule.waitForIdle()
        assertFalse(host.layoutState.value.panels["radar"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()

        // Close removes radar from open panels.
        composeRule.onNodeWithTag("floater_close_radar").performClick()
        composeRule.waitForIdle()
        assertFalse(host.layoutState.value.panels["radar"]?.open == true)
        composeRule.onNodeWithTag("desktop_floater_radar").assertDoesNotExist()

        // Modal overlay screen renders centered above desktop workspace.
        composeRule.runOnIdle { modalOpen = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("fake_login_modal_body").assertIsDisplayed()
        composeRule.runOnIdle { modalOpen = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertDoesNotExist()
    }

    @Test
    fun showMinimisedTrayFalseHidesMinimisedTrayWhilePreservingMinimisedState() {
        host.floatLayoutPanel("radar", LpRect(360, 80, 320, 280))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    showMinimisedTray = false,
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()

        // Minimising radar hides the floater window and suppresses the floating restore tray.
        composeRule.onNodeWithTag("floater_minimise_radar").performClick()
        composeRule.waitForIdle()

        assertTrue(host.layoutState.value.panels["radar"]?.open == true)
        assertTrue(host.layoutState.value.panels["radar"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_radar").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_minimised_tray").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_restore_radar").assertDoesNotExist()

        // Restoring via ViewerHost (as DesktopTaskbar does) brings radar back on canvas.
        composeRule.runOnIdle { host.unminimiseLayoutPanel("radar") }
        composeRule.waitForIdle()
        assertFalse(host.layoutState.value.panels["radar"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_minimised_tray").assertDoesNotExist()
    }

    @Test
    fun resolveDesktopScreenModeClassifiesBaseModalAndFloaters() {
        assertEquals(DesktopScreenMode.BASE_WORLD, resolveDesktopScreenMode("world_3d"))
        assertEquals(DesktopScreenMode.MODAL_OVERLAY, resolveDesktopScreenMode("login"))
        assertEquals(DesktopScreenMode.FLOATER, resolveDesktopScreenMode("chat"))
        assertEquals(DesktopScreenMode.FLOATER, resolveDesktopScreenMode("inventory"))

        val clamped = resolveDesktopFloaterRect(
            panelId = "chat",
            panelState = host.layoutState.value.panels["chat"]!!,
            viewport = LpViewport(1280, 800),
            packKey = "polished",
        )
        assertTrue(clamped.widthDp >= 216)
        assertTrue(clamped.heightDp >= 96)
        assertTrue(clamped.xDp + clamped.widthDp <= 1280)
        assertTrue(clamped.yDp + clamped.heightDp <= 800)
    }

    @Test
    fun floaterWindowFrameAndOverlayModalExposePaneTraversalHeadingAndDistinctShadeSemantics() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val expandedLabel = app.getString(R.string.a11y_state_expanded)
        val collapsedLabel = app.getString(R.string.a11y_state_collapsed)
        val loginPaneTitle = app.getString(R.string.desktop_overlay_login_pane_title)
        val peopleTitle = app.getString(R.string.tab_people)
        host.floatLayoutPanel("friends", LpRect(40, 40, 340, 280))
        var showModal by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(Modifier.fillMaxSize()) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = false,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ -> },
                        panelContentOverride = { panelId ->
                            Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                        },
                    )
                    if (showModal) {
                        DesktopOverlayModalContainer(paneTitle = loginPaneTitle) {
                            Text("Login form")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // FloaterWindowFrame outer container exposes PaneTitle and IsTraversalGroup = true.
        val floaterConfig = composeRule.onNodeWithTag("desktop_floater_friends").fetchSemanticsNode().config
        assertEquals(peopleTitle, floaterConfig.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals(true, floaterConfig.getOrNull(SemanticsProperties.IsTraversalGroup))

        // FloaterWindowFrame title exposes Heading.
        val titleConfig = composeRule.onNodeWithTag("floater_title_friends").fetchSemanticsNode().config
        assertNotNull(titleConfig.getOrNull(SemanticsProperties.Heading))

        // Shade button exposes distinct contentDescription and localized Expanded/Collapsed stateDescription.
        val shadeNodeBefore = composeRule.onNodeWithTag("floater_shade_friends").fetchSemanticsNode().config
        val shadeCdBefore = shadeNodeBefore.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        val shadeStateBefore = shadeNodeBefore.getOrNull(SemanticsProperties.StateDescription)
        assertEquals(app.getString(R.string.desktop_floater_shade_cd, peopleTitle), shadeCdBefore)
        assertEquals(expandedLabel, shadeStateBefore)
        assertNotEquals(shadeCdBefore, shadeStateBefore)

        composeRule.onNodeWithTag("floater_shade_friends").performClick()
        composeRule.waitForIdle()

        val shadeNodeAfter = composeRule.onNodeWithTag("floater_shade_friends").fetchSemanticsNode().config
        val shadeCdAfter = shadeNodeAfter.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        val shadeStateAfter = shadeNodeAfter.getOrNull(SemanticsProperties.StateDescription)
        assertEquals(app.getString(R.string.desktop_floater_unshade_cd, peopleTitle), shadeCdAfter)
        assertEquals(collapsedLabel, shadeStateAfter)
        assertNotEquals(shadeCdAfter, shadeStateAfter)

        // Mount overlay modal after interacting with the floater underneath so its Surface does not intercept clicks.
        showModal = true
        composeRule.waitForIdle()

        // DesktopOverlayModalContainer exposes localized PaneTitle and IsTraversalGroup = true.
        val modalConfig = composeRule.onNodeWithTag("desktop_login_modal_container").fetchSemanticsNode().config
        assertEquals(loginPaneTitle, modalConfig.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals(true, modalConfig.getOrNull(SemanticsProperties.IsTraversalGroup))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun singlePointerGeometryPopoverMovesResizesClampsResetsAndDismissesWithoutDrag() {
        host.floatLayoutPanel("friends", LpRect(40, 40, 340, 280))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        composeRule.waitForIdle()

        // Open anchored geometry popover via single tap on title bar trigger.
        composeRule.onNodeWithTag("floater_geometry_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertIsDisplayed()

        // Popover exposes overlay pane semantics and heading.
        val popoverConfig = composeRule.onNodeWithTag("floater_geometry_popover_friends").fetchSemanticsNode().config
        assertNotNull(popoverConfig.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals(true, popoverConfig.getOrNull(SemanticsProperties.IsTraversalGroup))
        val popoverTitleConfig = composeRule.onNodeWithTag("floater_geometry_popover_title_friends")
            .fetchSemanticsNode().config
        assertNotNull(popoverTitleConfig.getOrNull(SemanticsProperties.Heading))

        // Repeated single-pointer taps stay open and update floatRectDp cleanly.
        val initial = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        composeRule.onNodeWithTag("floater_move_right_friends").performClick()
        composeRule.onNodeWithTag("floater_move_down_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertIsDisplayed()
        val afterMove = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertTrue("Move right should increase xDp", afterMove.xDp > initial.xDp)
        assertTrue("Move down should increase yDp", afterMove.yDp > initial.yDp)

        composeRule.onNodeWithTag("floater_move_left_friends").performClick()
        composeRule.onNodeWithTag("floater_move_up_friends").performClick()
        composeRule.waitForIdle()
        val afterMoveBack = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertEquals(initial.xDp, afterMoveBack.xDp)
        assertEquals(initial.yDp, afterMoveBack.yDp)

        composeRule.onNodeWithTag("floater_resize_wider_friends").performClick()
        composeRule.onNodeWithTag("floater_resize_taller_friends").performClick()
        composeRule.waitForIdle()
        val afterGrow = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertTrue("Wider should increase widthDp", afterGrow.widthDp > initial.widthDp)
        assertTrue("Taller should increase heightDp", afterGrow.heightDp > initial.heightDp)

        composeRule.onNodeWithTag("floater_resize_narrower_friends").performClick()
        composeRule.onNodeWithTag("floater_resize_shorter_friends").performClick()
        composeRule.waitForIdle()
        val afterShrink = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertEquals(initial.widthDp, afterShrink.widthDp)
        assertEquals(initial.heightDp, afterShrink.heightDp)

        // Clamping inside viewport when moving far past left/top edge.
        repeat(6) {
            composeRule.onNodeWithTag("floater_move_left_friends").performClick()
            composeRule.onNodeWithTag("floater_move_up_friends").performClick()
        }
        composeRule.waitForIdle()
        val clampedEdge = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertTrue(clampedEdge.xDp >= 0)
        assertTrue(clampedEdge.yDp >= 0)
        assertTrue(clampedEdge.widthDp >= LayoutPackStateController.MIN_FLOATER_WIDTH_DP)
        assertTrue(clampedEdge.heightDp >= LayoutPackStateController.MIN_FLOATER_HEIGHT_DP)

        // Reset clears floatRectDp to null and restores default desktop placement while keeping popover open until Done.
        composeRule.onNodeWithTag("floater_geometry_reset_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertIsDisplayed()
        assertNull(host.layoutState.value.panels["friends"]!!.floatRectDp)
        val expectedDefault = resolveDesktopFloaterRect(
            panelId = "friends",
            panelState = host.layoutState.value.panels["friends"]!!,
            viewport = LpViewport(1440, 900),
            packKey = host.layoutState.value.packKey,
        )
        val resetBounds = composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot()
        assertEquals(expectedDefault.xDp.toFloat(), resetBounds.left.value, 2f)
        assertEquals(expectedDefault.yDp.toFloat(), resetBounds.top.value, 2f)
        assertEquals(expectedDefault.widthDp.toFloat(), resetBounds.width.value, 2f)
        assertEquals(expectedDefault.heightDp.toFloat(), resetBounds.height.value, 2f)

        // Done dismisses the popover.
        composeRule.onNodeWithTag("floater_geometry_done_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertDoesNotExist()

        // Reopen and dismiss via Escape key.
        composeRule.onNodeWithTag("floater_geometry_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertDoesNotExist()
    }

    @Test
    fun talkBackCustomActionsMoveAndResizeFloaterWithinViewportBounds() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host.floatLayoutPanel("friends", LpRect(120, 120, 340, 280))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val initial = host.layoutState.value.panels["friends"]!!.floatRectDp!!

        // Invoke TalkBack customActions on title bar.
        val titlebarActions = composeRule.onNodeWithTag("floater_titlebar_friends")
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)
        assertNotNull("Title bar must expose customActions", titlebarActions)
        val moveRightAction = titlebarActions!!.first { it.label == app.getString(R.string.desktop_floater_move_right_cd) }
        val moveDownAction = titlebarActions.first { it.label == app.getString(R.string.desktop_floater_move_down_cd) }
        composeRule.runOnIdle { assertTrue(moveRightAction.action()) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertTrue(moveDownAction.action()) }
        composeRule.waitForIdle()
        val afterMove = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertTrue(afterMove.xDp > initial.xDp)
        assertTrue(afterMove.yDp > initial.yDp)
        assertTrue(afterMove.xDp + afterMove.widthDp <= 1440)
        assertTrue(afterMove.yDp + afterMove.heightDp <= 900)

        // Invoke TalkBack customActions on resize handle.
        val resizeActions = composeRule.onNodeWithTag("floater_resize_friends")
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)
        assertNotNull("Resize handle must expose customActions", resizeActions)
        val widerAction = resizeActions!!.first { it.label == app.getString(R.string.desktop_floater_resize_wider_cd) }
        val tallerAction = resizeActions.first { it.label == app.getString(R.string.desktop_floater_resize_taller_cd) }
        composeRule.runOnIdle { assertTrue(widerAction.action()) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertTrue(tallerAction.action()) }
        composeRule.waitForIdle()
        val afterResize = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertTrue(afterResize.widthDp > afterMove.widthDp)
        assertTrue(afterResize.heightDp > afterMove.heightDp)
        assertTrue(afterResize.xDp + afterResize.widthDp <= 1440)
        assertTrue(afterResize.yDp + afterResize.heightDp <= 900)
    }

    @Test
    fun win95RetroOsAppliesBevelChrome32DpTitlebarActiveInactiveTransitionsAnd28DpCaptionButtons() {
        host.floatLayoutPanel("friends", LpRect(40, 40, 340, 280))
        host.floatLayoutPanel("radar", LpRect(420, 40, 340, 280))
        var activeChrome: ResolvedFloaterChrome? = null
        var inactiveChrome: ResolvedFloaterChrome? = null
        var activeGradient: Win95TitlebarGradientColors? = null
        var inactiveGradient: Win95TitlebarGradientColors? = null
        var expectedShadedOuterHeightDp = 0.dp
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("retro_os"),
                layout = LayoutPacks.byKey("win95"),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val active = look.resolveFloaterChrome(isActive = true, isShaded = false)
                val inactive = look.resolveFloaterChrome(isActive = false, isShaded = false)
                activeChrome = active
                inactiveChrome = inactive
                expectedShadedOuterHeightDp = resolveShadedFloaterOuterHeightDp(
                    look = look,
                    layout = LocalLinkpointLayout.current,
                )
                activeGradient = resolveWin95TitlebarGradientColors(
                    colorScheme = cs,
                    highContrast = look.highContrast,
                    startColor = active.titleBarBackground,
                    preferredContent = active.titleBarForeground,
                )
                inactiveGradient = resolveWin95TitlebarGradientColors(
                    colorScheme = cs,
                    highContrast = look.highContrast,
                    startColor = inactive.titleBarBackground,
                    preferredContent = inactive.titleBarForeground,
                )
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        val resolvedActive = activeChrome!!
        val resolvedInactive = inactiveChrome!!
        assertEquals(32.dp, resolvedActive.titleBarHeight)
        assertTrue(resolvedActive.isBevelFrame)
        assertEquals(RectangleShape, resolvedActive.shape)
        assertNull(resolvedActive.border)
        assertEquals(0.dp, resolvedActive.elevation)
        assertEquals(FloaterActionButtonStyle.BEVEL, resolvedActive.actionButtonStyle)
        assertEquals(28.dp, resolvedActive.actionButtonSize)
        assertTrue(resolvedActive.actionButtonUseBevel)
        assertNotEquals(resolvedActive.titleBarBackground, resolvedInactive.titleBarBackground)

        // Titlebar preserves 48dp minimum touch-target height while keeping the 32dp chrome token.
        val friendsTitlebarBounds = composeRule.onNodeWithTag("floater_titlebar_friends").getUnclippedBoundsInRoot()
        assertEquals(maxOf(resolvedActive.titleBarHeight.value, 48f), friendsTitlebarBounds.height.value, 1f)

        // Caption buttons draw 28dp beveled visual chrome while keeping >= 48dp horizontal hit target.
        for (action in listOf("geometry", "shade", "minimise", "close")) {
            val chromeBounds = composeRule
                .onNodeWithTag("floater_${action}_chrome_friends", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertEquals(28f, chromeBounds.width.value, 1f)
            assertEquals(28f, chromeBounds.height.value, 1f)
            val hitBounds = composeRule.onNodeWithTag("floater_${action}_friends").getUnclippedBoundsInRoot()
            assertTrue("Caption button $action must preserve >= 48dp hit target width", hitBounds.width.value >= 47.5f)
            assertTrue("Caption button $action must preserve >= 48dp hit target height", hitBounds.height.value >= 47.5f)
        }

        // Initially radar is focused (active) and friends is inactive; their titlebars paint
        // horizontal Win95 gradients from start to end.
        val resolvedActiveGradient = activeGradient!!
        val resolvedInactiveGradient = inactiveGradient!!
        fun assertTitlebarGradient(
            label: String,
            panelId: String,
            expected: Win95TitlebarGradientColors,
        ) {
            val bmp = captureNodeBitmap(rootView, "floater_titlebar_$panelId")
            val sampleY = 2.coerceAtMost(bmp.height - 1)
            val leftX = 1.coerceAtMost(bmp.width - 1)
            val midX = bmp.width / 3
            val rightX = (bmp.width - 2).coerceAtLeast(leftX)
            val maxX = (bmp.width - 1).coerceAtLeast(1).toFloat()
            assertColorClose(
                "$label left stop must match Win95 gradient start",
                expected.start,
                Color(bmp.getPixel(leftX, sampleY)),
                tolerance = 0.03f,
            )
            assertColorClose(
                "$label mid stop must match interpolated Win95 gradient",
                lerp(expected.start, expected.end, midX / maxX),
                Color(bmp.getPixel(midX, sampleY)),
                tolerance = 0.03f,
            )
            assertColorClose(
                "$label right stop must match Win95 gradient end",
                expected.end,
                Color(bmp.getPixel(rightX, sampleY)),
                tolerance = 0.03f,
            )
        }

        assertTitlebarGradient("Inactive Win95 titlebar (friends before focus)", "friends", resolvedInactiveGradient)
        assertTitlebarGradient("Active Win95 titlebar (radar before focus)", "radar", resolvedActiveGradient)

        // Focusing friends transitions friends to active gradient and radar to inactive gradient.
        composeRule.onNodeWithTag("floater_titlebar_friends").performClick()
        composeRule.waitForIdle()
        assertTitlebarGradient("Focused Win95 titlebar (friends after focus)", "friends", resolvedActiveGradient)
        assertTitlebarGradient("Unfocused Win95 titlebar (radar after focus)", "radar", resolvedInactiveGradient)

        // Shading collapses the floater height to the titlebar height (>= 48dp minimum touch target) plus sharp bevel insets.
        composeRule.onNodeWithTag("floater_shade_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_friends").assertDoesNotExist()
        val shadedTitlebarBounds = composeRule.onNodeWithTag("floater_titlebar_friends").getUnclippedBoundsInRoot()
        assertEquals(maxOf(resolvedActive.titleBarHeight.value, 48f), shadedTitlebarBounds.height.value, 1f)
        val shadedBounds = composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot()
        assertEquals(expectedShadedOuterHeightDp.value, shadedBounds.height.value, 1f)
    }

    @Test
    fun lcarsElbowBadgeAndLiveLayoutPackSwitchingUpdateFloaterChromeImmediately() {
        host.floatLayoutPanel("friends", LpRect(40, 40, 360, 280))
        host.floatLayoutPanel("radar", LpRect(440, 40, 360, 280))
        var activeLayoutKey by mutableStateOf("lcars")
        var activePaletteKey by mutableStateOf("ink")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = LayoutPacks.byKey(activeLayoutKey),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        // LCARS displays elbow badges ("LCARS" on active radar, "SYS" on inactive friends) and 24dp pill buttons.
        val radarBadgeNode = composeRule.onNodeWithTag("floater_elbow_badge_radar").assertIsDisplayed().fetchSemanticsNode()
        assertEquals("LCARS", radarBadgeNode.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(radarBadgeNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        val friendsBadgeNode = composeRule.onNodeWithTag("floater_elbow_badge_friends").assertIsDisplayed().fetchSemanticsNode()
        assertEquals("SYS", friendsBadgeNode.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(friendsBadgeNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        val lcarsBtnBounds = composeRule
            .onNodeWithTag("floater_close_chrome_radar", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(24f, lcarsBtnBounds.width.value, 1f)
        assertEquals(24f, lcarsBtnBounds.height.value, 1f)

        // Clicking friends swaps elbow badge active/inactive labels.
        composeRule.onNodeWithTag("floater_titlebar_friends").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "LCARS",
            composeRule.onNodeWithTag("floater_elbow_badge_friends").fetchSemanticsNode().config.getOrNull(LcarsDecorativeLabelKey),
        )
        assertEquals(
            "SYS",
            composeRule.onNodeWithTag("floater_elbow_badge_radar").fetchSemanticsNode().config.getOrNull(LcarsDecorativeLabelKey),
        )

        // Switching to Win95 + retro_os live removes elbow badges and updates caption buttons to 28dp.
        composeRule.runOnIdle {
            activePaletteKey = "retro_os"
            activeLayoutKey = "win95"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_elbow_badge_friends").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_badge_radar").assertDoesNotExist()
        val win95BtnBounds = composeRule
            .onNodeWithTag("floater_close_chrome_friends", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(28f, win95BtnBounds.width.value, 1f)
        assertEquals(28f, win95BtnBounds.height.value, 1f)
    }

    @Test
    fun allFloaterFocusableRegionsFocusWithoutLayoutShift() {
        host.floatLayoutPanel("friends", LpRect(40, 40, 360, 280))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("retro_os"),
                layout = LayoutPacks.byKey("win95"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        val focusableTags = listOf(
            "desktop_floater_friends",
            "floater_titlebar_friends",
            "floater_geometry_friends",
            "floater_shade_friends",
            "floater_minimise_friends",
            "floater_close_friends",
            "floater_resize_friends",
        )
        for (tag in focusableTags) {
            val node = composeRule.onNodeWithTag(tag)
            val boundsBefore = node.getUnclippedBoundsInRoot()
            node.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            node.assertIsFocused()
            val boundsAfter = node.getUnclippedBoundsInRoot()
            assertEquals("Focusing $tag must not shift layout bounds", boundsBefore, boundsAfter)
        }
    }

    @Test
    fun stargateCommandFloatersResolveCutCornersAndRenderExpandedAndShadedTacticalFrames() {
        host.floatLayoutPanel("friends", LpRect(40, 40, 360, 280))
        host.floatLayoutPanel("radar", LpRect(440, 40, 360, 280))
        var expandedChrome: ResolvedFloaterChrome? = null
        var shadedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("stargate"),
            ) {
                val look = LocalLinkpointLook.current
                expandedChrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                shadedChrome = look.resolveFloaterChrome(isActive = true, isShaded = true)
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        val resolvedExpanded = expandedChrome!!
        val resolvedShaded = shadedChrome!!
        assertEquals(CutCornerShape(6.dp), resolvedExpanded.shape)
        assertEquals(CutCornerShape(4.dp), resolvedShaded.shape)
        assertEquals(CutCornerShape(4.dp), resolvedExpanded.actionButtonShape)
        assertEquals(CutCornerShape(4.dp), resolvedShaded.actionButtonShape)
        assertTrue(resolvedExpanded.isStargateTacticalFrame)
        assertTrue(resolvedShaded.isStargateTacticalFrame)
        assertFalse(resolvedExpanded.isSweepDesk)
        assertFalse(resolvedExpanded.elbowBadge.visible)

        // Expanded Stargate floaters render titlebar, body, resize handle, and no LCARS elbow badge.
        composeRule.onNodeWithTag("desktop_floater_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_body_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_resize_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_elbow_badge_friends").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_badge_radar").assertDoesNotExist()

        // Caption buttons draw 24dp chamfered visual chrome while keeping >= 48dp horizontal hit target.
        for (action in listOf("shade", "minimise", "close")) {
            val chromeBounds = composeRule
                .onNodeWithTag("floater_${action}_chrome_friends", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertEquals(24f, chromeBounds.width.value, 1f)
            assertEquals(24f, chromeBounds.height.value, 1f)
            val hitBounds = composeRule.onNodeWithTag("floater_${action}_friends").getUnclippedBoundsInRoot()
            assertTrue("Stargate caption button $action must preserve >= 48dp width", hitBounds.width.value >= 47.5f)
        }
        val expandedBoundsBeforeFocus = composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("desktop_floater_friends").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_friends").assertIsFocused()
        assertEquals(
            expandedBoundsBeforeFocus,
            composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot(),
        )

        // Shading collapses friends to titleBarHeight while keeping chamfered caption buttons usable.
        composeRule.onNodeWithTag("floater_shade_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_friends").assertDoesNotExist()
        val shadedBounds = composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot()
        assertEquals(maxOf(resolvedShaded.titleBarHeight.value, 48f), shadedBounds.height.value, 1f)
        assertEquals(360f, shadedBounds.width.value, 1f)

        // Unshading restores body and resize handle cleanly.
        composeRule.onNodeWithTag("floater_shade_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_resize_friends").assertIsDisplayed()
    }

    @Test
    fun allTwentyCanonicalFloatersMapToDistinctDedicatedTargetsAndRenderDedicatedScreens() {
        val canonicalPanels = LpLayoutModel.REGISTRY.filter { !it.bridgeExtra && it.id != "world_3d" }
        assertEquals(20, canonicalPanels.size)

        val resolvedTargets = canonicalPanels.associate { def ->
            def.id to resolveDesktopFloaterContentTarget(def.id)
        }
        for ((panelId, target) in resolvedTargets) {
            assertNotEquals(
                "Canonical floater '$panelId' must not fall back to MoreScreen",
                DesktopFloaterContentTarget.MORE_FALLBACK,
                target,
            )
        }
        assertEquals(
            "All 20 canonical floaters must resolve to distinct dedicated targets",
            20,
            resolvedTargets.values.toSet().size,
        )
        assertEquals(DesktopFloaterContentTarget.SETTINGS, resolvedTargets["settings"])
        assertEquals(DesktopFloaterContentTarget.PROFILE, resolvedTargets["profile"])
        assertEquals(DesktopFloaterContentTarget.TELEPORT, resolvedTargets["teleport"])
        assertEquals(DesktopFloaterContentTarget.CACHE, resolvedTargets["cache"])
        assertEquals(DesktopFloaterContentTarget.DIAGNOSTICS, resolvedTargets["diagnostics"])
        assertEquals(DesktopFloaterContentTarget.OFFLINE_GRID, resolvedTargets["offline_grid"])
        assertEquals(DesktopFloaterContentTarget.GRID_CONSOLE, resolvedTargets["grid_console"])
        assertEquals(DesktopFloaterContentTarget.GROUPS, resolvedTargets["groups"])
        assertEquals(DesktopFloaterContentTarget.NOTICES, resolvedTargets["notices"])
        assertNotEquals(resolvedTargets["friends"], resolvedTargets["groups"])
        assertNotEquals(resolvedTargets["friends"], resolvedTargets["notices"])

        val newlyWiredPanels = listOf(
            "settings",
            "profile",
            "teleport",
            "cache",
            "diagnostics",
            "offline_grid",
            "grid_console",
            "groups",
            "notices",
        )
        var activePanelId by mutableStateOf(newlyWiredPanels.first())
        host.floatLayoutPanel(activePanelId, LpRect(40, 40, 520, 420))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                )
            }
        }

        for (panelId in newlyWiredPanels) {
            composeRule.runOnIdle {
                if (activePanelId != panelId) {
                    host.closeLayoutPanel(activePanelId)
                    activePanelId = panelId
                    host.floatLayoutPanel(panelId, LpRect(40, 40, 520, 420))
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_floater_$panelId").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()
            when (panelId) {
                "cache" -> composeRule.onNodeWithTag("cache_screen").assertExists()
                "notices" -> composeRule.onNodeWithTag("notices_screen").assertExists()
                else -> Unit
            }
        }
    }

    @Test
    fun togglingEightPreviouslyUnmountingFloatersAndMenuActionsKeepsWorldDestinationAndHostMounted() {
        val unmountingFloaters = listOf(
            "groups",
            "notices",
            "search",
            "settings",
            "cache",
            "diagnostics",
            "offline_grid",
            "grid_console",
        )
        var currentDestination by mutableStateOf(NavDestination.WORLD)
        val nonDesktopSelections = mutableListOf<NavDestination>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                if (currentDestination == NavDestination.WORLD) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                        },
                        panelContentOverride = { panelId ->
                            Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        composeRule.onNodeWithTag("fake_world_viewport").assertIsDisplayed()

        for (floaterId in unmountingFloaters) {
            composeRule.runOnIdle {
                toggleDesktopFloaterInWorkspace(
                    floaterId = floaterId,
                    host = host,
                    isDesktopFloatersMode = true,
                    onPinWorldDestination = { currentDestination = NavDestination.WORLD },
                    onSelectDestination = { currentDestination = it },
                )
            }
            composeRule.waitForIdle()
            assertEquals("Opening '$floaterId' must keep WORLD destination", NavDestination.WORLD, currentDestination)
            assertNull("Opening '$floaterId' must not request tab navigation", host.pendingTabNavigation.value)
            assertNull("Opening '$floaterId' must not request More navigation", host.pendingMoreNavigation.value)
            composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
            composeRule.onNodeWithTag("fake_world_viewport").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_floater_$floaterId").assertIsDisplayed()
            assertEquals(floaterId, resolveFocusedDesktopFloaterId(host.layoutState.value))

            // Close it back down via toggle without unmounting host.
            composeRule.runOnIdle {
                toggleDesktopFloaterInWorkspace(
                    floaterId = floaterId,
                    host = host,
                    isDesktopFloatersMode = true,
                    onPinWorldDestination = { currentDestination = NavDestination.WORLD },
                    onSelectDestination = { currentDestination = it },
                )
            }
            composeRule.waitForIdle()
            assertFalse("Closing '$floaterId' via toggle must close the panel", host.layoutState.value.panels[floaterId]?.open == true)
            composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        }

        val menuActionToFloater = listOf(
            DesktopMenuAction.OpenPreferences to "settings",
            DesktopMenuAction.OpenDiagnostics to "diagnostics",
            DesktopMenuAction.OpenCache to "cache",
            DesktopMenuAction.OpenMyProfile to "profile",
            DesktopMenuAction.OpenPlaces to "teleport",
            DesktopMenuAction.OpenAreaSearch to "objects",
        )
        for ((action, expectedFloaterId) in menuActionToFloater) {
            composeRule.runOnIdle {
                executeDesktopMenuAction(
                    action = action,
                    host = host,
                    session = host.session,
                    onOpenAppearance = {},
                    onSelectDestination = { currentDestination = it },
                    onToggleFloater = {},
                    isDesktopFloatersMode = true,
                    onOpenFloater = { id ->
                        openDesktopFloaterInWorkspace(
                            floaterId = id,
                            host = host,
                            onPinWorldDestination = { currentDestination = NavDestination.WORLD },
                        )
                    },
                )
            }
            composeRule.waitForIdle()
            assertEquals("Menu action $action must keep WORLD destination", NavDestination.WORLD, currentDestination)
            assertNull("Menu action $action must not request tab navigation", host.pendingTabNavigation.value)
            assertNull("Menu action $action must not request More navigation", host.pendingMoreNavigation.value)
            composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_floater_$expectedFloaterId").assertIsDisplayed()
            assertEquals(expectedFloaterId, resolveFocusedDesktopFloaterId(host.layoutState.value))
        }

        // Preserve non-desktop routing when DESKTOP_FLOATERS mode is inactive.
        composeRule.runOnIdle {
            host.closeLayoutPanel("diagnostics")
            executeDesktopMenuAction(
                action = DesktopMenuAction.OpenDiagnostics,
                host = host,
                session = host.session,
                onOpenAppearance = {},
                onSelectDestination = { nonDesktopSelections += it },
                onToggleFloater = {},
                isDesktopFloatersMode = false,
            )
        }
        composeRule.waitForIdle()
        assertEquals("MORE", host.pendingTabNavigation.value?.second)
        assertEquals("DIAGNOSTICS", host.pendingMoreNavigation.value?.second)
        assertTrue(nonDesktopSelections.isEmpty())
    }

    @Test
    fun titlebarClicksAndTaskbarPillsSynchronizeFocusAndMinimiseBidirectionally() {
        host.closeLayoutPanel("radar")
        host.closeLayoutPanel("friends")
        host.floatLayoutPanel("friends", LpRect(40, 40, 320, 260))
        host.floatLayoutPanel("radar", LpRect(420, 60, 320, 260))
        var currentDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                val layoutState by host.layoutState.collectAsStateWithLifecycle()
                val floaters = remember(layoutState) {
                    buildDesktopFloatersFromLayout(layoutState = layoutState)
                }
                val chromeState = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 0",
                    isWide = true,
                    isCompactHeight = false,
                    snack = remember { SnackbarHostState() },
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = currentDestination,
                    onSelectDestination = { currentDestination = it },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        floaters = floaters,
                        onFloaterPillClick = { floaterId ->
                            clickDesktopFloaterPillInWorkspace(
                                floaterId = floaterId,
                                host = host,
                                isDesktopFloatersMode = true,
                                onPinWorldDestination = { currentDestination = NavDestination.WORLD },
                                onSelectDestination = { currentDestination = it },
                            )
                        },
                    ),
                    splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                )
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                            },
                            panelContentOverride = { panelId ->
                                Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                            },
                        )
                    }
                    DesktopTaskbar(state = chromeState)
                }
            }
        }
        composeRule.waitForIdle()

        // Radar was floated last, so its taskbar pill is active and friends is unfocused.
        assertEquals("radar", resolveFocusedDesktopFloaterId(host.layoutState.value))
        composeRule.onNodeWithTag("desktop_floater_pill_radar_active").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused").assertIsDisplayed()

        // Clicking background floater titlebar (friends) raises stackIndex and activates its taskbar pill.
        val radarStackBefore = host.layoutState.value.panels["radar"]!!.stackIndex
        composeRule.onNodeWithTag("floater_titlebar_friends").performClick()
        composeRule.waitForIdle()
        val friendsStackAfterTitlebarClick = host.layoutState.value.panels["friends"]!!.stackIndex
        assertTrue(friendsStackAfterTitlebarClick > radarStackBefore)
        assertEquals("friends", resolveFocusedDesktopFloaterId(host.layoutState.value))
        composeRule.onNodeWithTag("desktop_floater_pill_friends_active").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_pill_radar_unfocused").assertIsDisplayed()

        // Clicking unfocused taskbar pill (radar) raises radar's stackIndex above friends and activates its pill.
        composeRule.onNodeWithTag("desktop_floater_pill_radar_unfocused").performClick()
        composeRule.waitForIdle()
        val radarStackAfterPillClick = host.layoutState.value.panels["radar"]!!.stackIndex
        assertTrue(radarStackAfterPillClick > friendsStackAfterTitlebarClick)
        assertEquals("radar", resolveFocusedDesktopFloaterId(host.layoutState.value))
        assertEquals(NavDestination.WORLD, currentDestination)
        composeRule.onNodeWithTag("desktop_floater_pill_radar_active").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused").assertIsDisplayed()

        // Clicking the already-focused taskbar pill (radar) minimizes radar.
        composeRule.onNodeWithTag("desktop_floater_pill_radar_active").performClick()
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["radar"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_radar").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed()
        assertEquals("friends", resolveFocusedDesktopFloaterId(host.layoutState.value))
        composeRule.onNodeWithTag("desktop_floater_pill_friends_active").assertIsDisplayed()

        // Clicking the minimized taskbar pill restores radar and raises it back to active focus.
        composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        composeRule.waitForIdle()
        assertFalse(host.layoutState.value.panels["radar"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
        assertEquals("radar", resolveFocusedDesktopFloaterId(host.layoutState.value))
        composeRule.onNodeWithTag("desktop_floater_pill_radar_active").assertIsDisplayed()
    }

    @Test
    fun desktopFloatersMode_keepsVoiceSheetOpenAndAvoidsDockedSplitRoutingForVoiceAreaSearchAndQuickMenu() {
        val splitMode = resolveSplitCockpitMode(
            availWidthDp = 1600f,
            posture = WindowPostureState.FLAT,
            availHeightDp = 900f,
            desktopFloatersEnabled = true,
        )
        assertEquals(SplitCockpitMode.DESKTOP_FLOATERS, splitMode)
        val isSplitCockpitDocked = splitMode.isDockedSplitCockpit
        assertFalse(
            "DESKTOP_FLOATERS mode must not mark docked split cockpit active",
            isSplitCockpitDocked,
        )

        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val dockedPaneRequests = mutableListOf<SplitCockpitPane>()
        val moreDestinations = mutableListOf<String>()
        lateinit var worldState: WorldScreenState

        val voiceStateField = VoiceController::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val voiceStateFlow = voiceStateField.get(host.session.voice) as MutableStateFlow<VoiceSessionState>
        voiceStateFlow.value = VoiceSessionState.FAILED

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    worldState = rememberDesktopTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                        isSplitCockpitDocked = isSplitCockpitDocked,
                        onOpenDockedPane = { pane -> dockedPaneRequests += pane },
                        onOpenMoreDestination = { dest -> moreDestinations += dest },
                    )
                    val metrics = remember { createDesktopTestWorldHudMetrics() }
                    Box(Modifier.fillMaxSize()) {
                        with(worldState) {
                            WorldToolAndSessionEffects()
                            WorldInputHandlerEffects()
                            WorldHudTopEssentialsChips(metrics = metrics)
                            WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // 1. VoiceCockpitPill mixer button opens VOICE_MIXER and VoiceControlsSheet stays open without docked routing.
            val _ = composeRule.onNodeWithTag("voice_mixer_open").performClick()
            composeRule.waitForIdle()
            assertEquals(ActiveWorldTool.VOICE_MIXER, worldState.activeTool)
            assertTrue("VoiceCockpitPill must not route to docked split pane", dockedPaneRequests.isEmpty())
            val _ = composeRule.onNodeWithTag("voice_join_button").assertIsDisplayed()

            // 2. Dismiss Voice sheet and trigger WorldAction.OPEN_QUICK_MENU via gamepad Start button.
            composeRule.runOnIdle {
                worldState.activeTool = ActiveWorldTool.NONE
                host.worldInput.worldActive = true
                host.worldInput.viewportFocused = true
                host.worldInput.overlayOpen = false
                assertFalse(host.worldInput.textInputFocused)
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                val handled = host.worldInput.onKeyEvent(
                    KeyEvent(
                        0L,
                        0L,
                        KeyEvent.ACTION_DOWN,
                        KeyEvent.KEYCODE_BUTTON_START,
                        0,
                        0,
                        0,
                        0,
                        0,
                        InputDevice.SOURCE_GAMEPAD,
                    ),
                )
                assertTrue("Gamepad Start key must dispatch OPEN_QUICK_MENU", handled)
            }
            composeRule.waitForIdle()
            assertEquals(ActiveWorldTool.TOOLS_MENU, worldState.activeTool)
            assertTrue("OPEN_QUICK_MENU must not route to docked split pane", dockedPaneRequests.isEmpty())

            // 3. Clicking HUD Area Search routes to MORE AREA_SEARCH instead of docked SplitCockpitPane.OBJECTS.
            val _ = composeRule.onNodeWithTag("world_area_search_chip")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertEquals(ActiveWorldTool.NONE, worldState.activeTool)
            assertEquals(listOf("AREA_SEARCH"), moreDestinations)
            assertTrue("HUD Area Search must not route to docked split pane", dockedPaneRequests.isEmpty())
        } finally {
            voiceStateFlow.value = VoiceSessionState.IDLE
        }
    }

    @Test
    fun mainInDesktopFloatersMode_mountsDesktopFloatersHostWithoutDockedSplitCockpit() {
        host.setDesktopFloatersEnabled(true)
        val _ = host.requestAppNavigation(tab = "WORLD")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertIsDisplayed()
        composeRule.onNodeWithTag("split_cockpit_pane").assertDoesNotExist()
    }

    @Test
    fun desktopFloaters_moreMenuActionsAndStartButtonUseModalOverlayAndRecoverWorld() {
        var currentDestination by mutableStateOf(NavDestination.WORLD)
        var moreModalOpen by mutableStateOf(false)
        val dismissedPendingIds = mutableListOf<Long>()
        val recordedAudio = mutableListOf<UiInteractionSound>()
        val recordedHaptics = mutableListOf<HapticEffect>()

        val dismissMoreModal: () -> Unit = {
            moreModalOpen = false
            host.pendingMoreNavigation.value?.let {
                dismissedPendingIds += it.first
                host.consumeMoreNavigation(it.first)
            }
            host.reportMoreSubscreen(null)
        }
        val openMoreModal: (String?) -> Unit = { moreScreen ->
            currentDestination = NavDestination.WORLD
            moreModalOpen = true
            if (moreScreen.isNullOrBlank()) {
                val _ = host.requestAppNavigation(clearMoreScreen = true)
            } else {
                val _ = host.requestAppNavigation(moreScreen = moreScreen)
            }
        }
        val openFloater: (String) -> Unit = { floaterId ->
            if (moreModalOpen) {
                dismissMoreModal()
            }
            openDesktopFloaterInWorkspace(
                floaterId = floaterId,
                host = host,
                onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            )
        }
        val selectDestination: (NavDestination) -> Unit = { tapped ->
            handleDesktopFloatersDestinationSelection(
                tapped = tapped,
                currentDestination = currentDestination,
                isMoreModalOpen = moreModalOpen,
                performUiAudio = { recordedAudio += it },
                performHaptic = { recordedHaptics += it },
                onPinWorldDestination = { currentDestination = NavDestination.WORLD },
                onOpenFloater = openFloater,
                onOpenMoreHubModal = { openMoreModal(null) },
                onDismissMoreModal = dismissMoreModal,
            )
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { recordedAudio += it }) {
                    if (currentDestination == NavDestination.WORLD) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                            },
                            activeModalTitle = if (moreModalOpen) "More" else null,
                            onDismissModal = if (moreModalOpen) dismissMoreModal else null,
                            modalContent = if (moreModalOpen) {
                                {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = NavDestination.WORLD,
                                        onReturnToDestination = { dismissMoreModal() },
                                    )
                                }
                            } else {
                                null
                            },
                            panelContentOverride = { panelId ->
                                Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()

        // 0. Tapping WORLD while already on WORLD with no modal open is a silent no-op.
        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle { selectDestination(NavDestination.WORLD) }
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, currentDestination)
        assertFalse(moreModalOpen)
        assertEquals(emptyList<UiInteractionSound>(), recordedAudio)
        assertEquals(emptyList<HapticEffect>(), recordedHaptics)

        // 1. Start button (NavDestination.MORE) opens the More hub modal while keeping WORLD active,
        //    emitting SELECTION_TICK from Root and DRAWER_OPEN once from ThemedDialog (no TAB_SWITCH).
        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle { selectDestination(NavDestination.MORE) }
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, currentDestination)
        assertTrue(moreModalOpen)
        assertNull(host.pendingTabNavigation.value)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), recordedAudio)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), recordedHaptics)
        composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertIsDisplayed()
        assertNull(host.activeMoreSubscreen.value)

        // 2. Opening UploadAsset while the Start hub modal is open replaces the modal route cleanly.
        composeRule.runOnIdle {
            executeDesktopMenuAction(
                action = DesktopMenuAction.UploadAsset,
                host = host,
                session = host.session,
                onOpenAppearance = {},
                onSelectDestination = selectDestination,
                onToggleFloater = {},
                isDesktopFloatersMode = true,
                onOpenFloater = openFloater,
                onOpenMoreModal = openMoreModal,
            )
        }
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, currentDestination)
        assertTrue(moreModalOpen)
        assertNull(host.pendingTabNavigation.value)
        assertEquals("ASSET_UPLOAD", host.activeMoreSubscreen.value)
        composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("more_return_tab_chip").assertIsDisplayed()

        // Clicking Return to World dismisses the modal without unmounting DesktopFloatersHost.
        composeRule.onNodeWithTag("more_return_tab_chip").performClick()
        composeRule.waitForIdle()
        assertFalse(moreModalOpen)
        assertEquals(NavDestination.WORLD, currentDestination)
        assertNull(host.pendingMoreNavigation.value)
        assertNull(host.activeMoreSubscreen.value)
        composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()

        // 3. All four More-backed menu actions open the modal overlay without leaving WORLD.
        val modalMenuActions = listOf(
            DesktopMenuAction.UploadAsset to "ASSET_UPLOAD",
            DesktopMenuAction.OpenAbout to "HELP_GRID_STATUS",
            DesktopMenuAction.OpenGestures to "GESTURES",
            DesktopMenuAction.ShowKeyboardShortcuts to "CONTROLS",
        )
        for ((action, expectedMoreScreen) in modalMenuActions) {
            composeRule.runOnIdle {
                executeDesktopMenuAction(
                    action = action,
                    host = host,
                    session = host.session,
                    onOpenAppearance = {},
                    onSelectDestination = selectDestination,
                    onToggleFloater = {},
                    isDesktopFloatersMode = true,
                    onOpenFloater = openFloater,
                    onOpenMoreModal = openMoreModal,
                )
            }
            composeRule.waitForIdle()
            assertEquals("Menu action $action must keep WORLD active", NavDestination.WORLD, currentDestination)
            assertTrue("Menu action $action must open desktop More modal", moreModalOpen)
            assertNull("Menu action $action must not request tab navigation", host.pendingTabNavigation.value)
            assertEquals("Menu action $action must route More modal to $expectedMoreScreen", expectedMoreScreen, host.activeMoreSubscreen.value)
            composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        }

        // Dismissing while a pending More request is queued clears pendingMoreNavigation cleanly.
        composeRule.runOnIdle {
            val _ = host.requestAppNavigation(moreScreen = "GESTURES")
            dismissMoreModal()
        }
        composeRule.waitForIdle()
        assertFalse(moreModalOpen)
        assertNull(host.pendingMoreNavigation.value)
        assertTrue(dismissedPendingIds.isNotEmpty())

        // 4. Start button toggles the modal closed when clicked a second time with DRAWER_CLOSE.
        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle { selectDestination(NavDestination.MORE) }
        composeRule.waitForIdle()
        assertTrue(moreModalOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), recordedAudio)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), recordedHaptics)

        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle { selectDestination(NavDestination.MORE) }
        composeRule.waitForIdle()
        assertFalse(moreModalOpen)
        assertEquals(NavDestination.WORLD, currentDestination)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), recordedAudio)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), recordedHaptics)

        // 4b. Tapping WORLD while More modal is open closes the modal with DRAWER_CLOSE + SELECTION_TICK.
        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle { selectDestination(NavDestination.MORE) }
        composeRule.waitForIdle()
        assertTrue(moreModalOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), recordedAudio)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), recordedHaptics)

        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle { selectDestination(NavDestination.WORLD) }
        composeRule.waitForIdle()
        assertFalse(moreModalOpen)
        assertEquals(NavDestination.WORLD, currentDestination)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), recordedAudio)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), recordedHaptics)

        // 4c. Tapping WORLD from a non-WORLD destination with no modal open recovers WORLD with TAB_SWITCH.
        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle {
            currentDestination = NavDestination.MAP
            selectDestination(NavDestination.WORLD)
        }
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, currentDestination)
        assertFalse(moreModalOpen)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), recordedAudio)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), recordedHaptics)

        // 4d. Tapping a floater destination with no modal open emits TAB_SWITCH + SELECTION_TICK once.
        recordedAudio.clear()
        recordedHaptics.clear()
        composeRule.runOnIdle { selectDestination(NavDestination.CHAT) }
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, currentDestination)
        assertFalse(moreModalOpen)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), recordedAudio)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), recordedHaptics)
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()

        // 5. handleDesktopFloatersDestinationSelection recovers to WORLD from non-WORLD destinations
        //    and dismisses any open More modal when opening a floater, emitting TAB_SWITCH + SELECTION_TICK.
        val recoveryCases = listOf(
            Triple(NavDestination.MORE, NavDestination.OUTFITS, "outfits"),
            Triple(NavDestination.MAP, NavDestination.MAP, "map"),
            Triple(NavDestination.PARCEL, NavDestination.PARCEL, "parcel"),
        )
        for ((strandedFrom, tapped, expectedFloaterId) in recoveryCases) {
            recordedAudio.clear()
            recordedHaptics.clear()
            composeRule.runOnIdle {
                currentDestination = strandedFrom
                moreModalOpen = true
                selectDestination(tapped)
            }
            composeRule.waitForIdle()
            assertEquals("Selecting $tapped from $strandedFrom must recover WORLD", NavDestination.WORLD, currentDestination)
            assertFalse("Selecting $tapped must close desktop More modal", moreModalOpen)
            assertEquals("Selecting $tapped must emit TAB_SWITCH once", listOf(UiInteractionSound.TAB_SWITCH), recordedAudio)
            assertEquals("Selecting $tapped must emit SELECTION_TICK once", listOf(HapticEffect.SELECTION_TICK), recordedHaptics)
            composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_floater_$expectedFloaterId").assertIsDisplayed()
        }

        // 6. Verify More-screen to floater panel ID mapping used by WorldScreen.onOpenMoreDestination.
        assertEquals("settings", resolveDesktopFloaterPanelIdForMoreScreen("SETTINGS"))
        assertEquals("cache", resolveDesktopFloaterPanelIdForMoreScreen("CACHE"))
        assertEquals("diagnostics", resolveDesktopFloaterPanelIdForMoreScreen("DIAGNOSTICS"))
        assertEquals("objects", resolveDesktopFloaterPanelIdForMoreScreen("AREA_SEARCH"))
        assertEquals("parcel", resolveDesktopFloaterPanelIdForMoreScreen("PARCEL"))
        assertEquals("inventory", resolveDesktopFloaterPanelIdForMoreScreen("INVENTORY"))
        assertEquals("groups", resolveDesktopFloaterPanelIdForMoreScreen("GROUPS"))
        assertNull(resolveDesktopFloaterPanelIdForMoreScreen("ASSET_UPLOAD"))
        assertNull(resolveDesktopFloaterPanelIdForMoreScreen("HELP_GRID_STATUS"))
        assertNull(resolveDesktopFloaterPanelIdForMoreScreen("GESTURES"))
        assertNull(resolveDesktopFloaterPanelIdForMoreScreen("CONTROLS"))
        assertNull(resolveDesktopFloaterPanelIdForMoreScreen("MCP_AGENT"))
        assertNull(resolveDesktopFloaterPanelIdForMoreScreen("ASSET_BLACKLIST"))
    }

    @Test
    fun desktopFloatersModeKeepsVoiceControlsOpenAndAvoidsDockedSplitRoutingForHudActions() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val desktopWindowClass = classifyLinkpointWindowClass(widthDp = 1440f, heightDp = 900f)
        val splitMode = resolveSplitCockpitMode(
            windowClass = desktopWindowClass,
            desktopFloatersEnabled = true,
            containerWidthDp = 1440f,
        )
        assertEquals(SplitCockpitMode.DESKTOP_FLOATERS, splitMode)
        assertFalse(splitMode.isDockedSplitCockpit)

        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val dockedPaneCalls = mutableListOf<SplitCockpitPane>()
        val moreDestinationCalls = mutableListOf<String>()
        lateinit var worldState: WorldScreenState
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                worldState = rememberDesktopTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                    isSplitCockpitDocked = splitMode.isDockedSplitCockpit,
                    onOpenDockedPane = { pane -> dockedPaneCalls += pane },
                    onOpenMoreDestination = { dest -> moreDestinationCalls += dest },
                )
                val metrics = remember { createDesktopTestWorldHudLayoutMetrics() }
                Box(Modifier.fillMaxSize()) {
                    with(worldState) {
                        WorldToolAndSessionEffects()
                        WorldInputHandlerEffects()
                        WorldHudTopEssentialsChips(metrics = metrics)
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Clicking VoiceCockpitPill's mixer control opens VOICE_MIXER and renders VoiceControlsSheet without docked pane routing.
        composeRule.onNodeWithTag("voice_mixer_open").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.VOICE_MIXER, worldState.activeTool)
        composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()
        assertTrue(dockedPaneCalls.isEmpty())

        // 2. Dismissing and reopening VOICE_MIXER directly (as World -> Voice does) keeps VoiceControlsSheet open.
        composeRule.runOnIdle {
            worldState.activeTool = ActiveWorldTool.NONE
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice_controls_sheet").assertDoesNotExist()

        composeRule.runOnIdle {
            worldState.activeTool = ActiveWorldTool.VOICE_MIXER
        }
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.VOICE_MIXER, worldState.activeTool)
        composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()
        assertTrue(dockedPaneCalls.isEmpty())

        // 3. HUD Menu Area Search routes to More AREA_SEARCH instead of docked SplitCockpitPane.OBJECTS.
        composeRule.runOnIdle {
            worldState.activeTool = ActiveWorldTool.TOOLS_MENU
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_area_search_chip").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf("AREA_SEARCH"), moreDestinationCalls)
        assertTrue(dockedPaneCalls.isEmpty())
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)

        // 4. OPEN_QUICK_MENU toggles ActiveWorldTool.TOOLS_MENU instead of docked SplitCockpitPane.SEARCH.
        composeRule.runOnIdle {
            host.worldInput.worldActive = true
            host.worldInput.viewportFocused = true
            host.worldInput.overlayOpen = false
            assertFalse(host.worldInput.textInputFocused)
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_START,
                    down = true,
                    isGamepad = true,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.TOOLS_MENU, worldState.activeTool)
        assertTrue(dockedPaneCalls.isEmpty())
    }

    @Test
    fun desktopFloatersModeRoutesVoiceEntryPointsAndPendingNavigationToVoiceFloater() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val dockedPaneCalls = mutableListOf<SplitCockpitPane>()
        val openedFloaters = mutableListOf<String>()
        val toggledFloaters = mutableListOf<String>()
        val isDesktopFloatersActiveState = mutableStateOf(true)
        val isSplitCockpitDockedState = mutableStateOf(false)
        lateinit var worldState: WorldScreenState
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                worldState = rememberDesktopTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                    isSplitCockpitDocked = isSplitCockpitDockedState.value,
                    onOpenDockedPane = { pane -> dockedPaneCalls += pane },
                    onOpenMoreDestination = {},
                    isDesktopFloatersActive = isDesktopFloatersActiveState.value,
                    onOpenDesktopFloater = { id -> openedFloaters += id },
                    onToggleDesktopFloater = { id -> toggledFloaters += id },
                )
                val metrics = remember { createDesktopTestWorldHudLayoutMetrics() }
                Box(Modifier.fillMaxSize()) {
                    with(worldState) {
                        WorldToolAndSessionEffects()
                        WorldInputHandlerEffects()
                        WorldHudTopEssentialsChips(metrics = metrics)
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. VoiceCockpitPill toggles the "voice" floater without opening a VOICE_MIXER modal sheet.
        val _ = composeRule.onNodeWithTag("voice_mixer_open").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("voice"), toggledFloaters)
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)
        assertTrue(dockedPaneCalls.isEmpty())
        composeRule.onNodeWithTag("voice_controls_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("world_active_tool_sheet").assertDoesNotExist()

        // 2. host.openVoiceCallUi() (pendingWorldToolNavigation = "VOICE_MIXER") opens the "voice" floater and consumes navigation.
        composeRule.runOnIdle {
            host.openVoiceCallUi()
        }
        composeRule.waitForIdle()
        assertEquals(listOf("voice"), openedFloaters)
        assertNull(host.pendingWorldToolNavigation.value)
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)
        composeRule.onNodeWithTag("voice_controls_sheet").assertDoesNotExist()

        // 3. Unified voice open helper (used by listen-only TOGGLE_VOICE_MUTE) opens the "voice" floater in desktop floaters mode.
        composeRule.runOnIdle {
            worldState.openOrToggleVoiceControls(toggle = false)
        }
        composeRule.waitForIdle()
        assertEquals(listOf("voice", "voice"), openedFloaters)
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)

        // 4. Switching into desktop floaters mode clears any open VOICE_MIXER modal tool state.
        composeRule.runOnIdle {
            isDesktopFloatersActiveState.value = false
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            worldState.openOrToggleVoiceControls(toggle = false)
        }
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.VOICE_MIXER, worldState.activeTool)
        val _ = composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()

        composeRule.runOnIdle {
            isDesktopFloatersActiveState.value = true
        }
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)
        composeRule.onNodeWithTag("voice_controls_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("world_active_tool_sheet").assertDoesNotExist()

        // 5. Split-cockpit docked mode routes voice entry points to the unified SplitCockpitPane.SOUND pane.
        composeRule.runOnIdle {
            isDesktopFloatersActiveState.value = false
            isSplitCockpitDockedState.value = true
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            worldState.openOrToggleVoiceControls(toggle = true)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(SplitCockpitPane.SOUND), dockedPaneCalls)
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)
    }

    @Test
    fun safeAreaCutoutAndCaptionInsetsClampFloatersAndMinimisedTrayWhileWorldStaysFullBleed() {
        host.floatLayoutPanel("friends", LpRect(0, 0, 340, 260))
        host.floatLayoutPanel("radar", LpRect(1200, 0, 340, 260))
        host.floatLayoutPanel("chat", LpRect(0, 700, 440, 260))
        host.floatLayoutPanel("inventory", LpRect(200, 200, 340, 260))
        host.minimiseLayoutPanel("inventory")
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val captionTopDp = 36f
        val navBottomDp = 48f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 32f

        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
                captionTop = (captionTopDp * density).roundToInt(),
                cutoutLeft = (cutoutLeftDp * density).roundToInt(),
                cutoutRight = (cutoutRightDp * density).roundToInt(),
            )
        }
        composeRule.waitForIdle()

        val hostBounds = composeRule.onNodeWithTag("desktop_floaters_host").getUnclippedBoundsInRoot()
        val worldBounds = composeRule.onNodeWithTag("desktop_world_base_layer").getUnclippedBoundsInRoot()
        assertEquals(hostBounds.left.value, worldBounds.left.value, 1f)
        assertEquals(hostBounds.top.value, worldBounds.top.value, 1f)
        assertEquals(hostBounds.right.value, worldBounds.right.value, 1f)
        assertEquals(hostBounds.bottom.value, worldBounds.bottom.value, 1f)

        val safeLeft = hostBounds.left.value + cutoutLeftDp
        val safeTop = hostBounds.top.value + captionTopDp
        val safeRight = hostBounds.right.value - cutoutRightDp
        val safeBottom = hostBounds.bottom.value - navBottomDp

        for (panelId in listOf("friends", "radar", "chat")) {
            val bounds = composeRule.onNodeWithTag("desktop_floater_$panelId").getUnclippedBoundsInRoot()
            assertTrue("$panelId left ${bounds.left} must clear cutout $safeLeft", bounds.left.value >= safeLeft - 1f)
            assertTrue("$panelId top ${bounds.top} must clear caption $safeTop", bounds.top.value >= safeTop - 1f)
            assertTrue("$panelId right ${bounds.right} must clear cutout $safeRight", bounds.right.value <= safeRight + 1f)
            assertTrue("$panelId bottom ${bounds.bottom} must clear nav bar $safeBottom", bounds.bottom.value <= safeBottom + 1f)
        }

        val trayBounds = composeRule.onNodeWithTag("desktop_minimised_tray").getUnclippedBoundsInRoot()
        assertTrue("Minimised tray left ${trayBounds.left} must clear cutout", trayBounds.left.value >= safeLeft - 1f)
        assertTrue("Minimised tray right ${trayBounds.right} must clear cutout", trayBounds.right.value <= safeRight + 1f)
        assertTrue("Minimised tray bottom ${trayBounds.bottom} must clear nav bar $safeBottom", trayBounds.bottom.value <= safeBottom + 1f)

        // Dragging titlebar past top-left safe boundary stays clamped inside safe area.
        composeRule.onNodeWithTag("floater_titlebar_friends").performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX - 200f, centerY - 200f),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()
        val draggedFriends = composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot()
        assertTrue("Dragged floater left must stay >= $safeLeft", draggedFriends.left.value >= safeLeft - 1f)
        assertTrue("Dragged floater top must stay >= $safeTop", draggedFriends.top.value >= safeTop - 1f)

        // Resizing corner handle past bottom-right safe boundary stays clamped inside safe area.
        composeRule.onNodeWithTag("floater_resize_radar").performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX + 300f, centerY + 700f),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()
        val resizedRadar = composeRule.onNodeWithTag("desktop_floater_radar").getUnclippedBoundsInRoot()
        assertTrue("Resized floater right must stay <= $safeRight", resizedRadar.right.value <= safeRight + 1f)
        assertTrue("Resized floater bottom must stay <= $safeBottom", resizedRadar.bottom.value <= safeBottom + 1f)

        // Geometry popover step actions cannot move or expand a floater behind system chrome.
        composeRule.onNodeWithTag("floater_geometry_friends").performClick()
        composeRule.waitForIdle()
        repeat(4) {
            composeRule.onNodeWithTag("floater_move_left_friends").performClick()
            composeRule.onNodeWithTag("floater_move_up_friends").performClick()
        }
        composeRule.waitForIdle()
        val popoverFriends = composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot()
        assertTrue("Popover move left must stay >= $safeLeft", popoverFriends.left.value >= safeLeft - 1f)
        assertTrue("Popover move up must stay >= $safeTop", popoverFriends.top.value >= safeTop - 1f)
    }

    @Test
    fun shellOverlayInsetsMergeWithoutDoubleCountingInLtr() {
        assertShellOverlayInsetsMerging(LayoutDirection.Ltr)
    }

    @Test
    fun shellOverlayInsetsMergeWithoutDoubleCountingInRtl() {
        assertShellOverlayInsetsMerging(LayoutDirection.Rtl)
    }

    private fun assertShellOverlayInsetsMerging(direction: LayoutDirection) {
        host.floatLayoutPanel("friends", LpRect(0, 0, 320, 240))
        host.floatLayoutPanel("radar", LpRect(1200, 0, 320, 240))
        host.floatLayoutPanel("chat", LpRect(0, 700, 400, 240))
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalShellOverlayInsets provides PaddingValues(
                    start = 72.dp,
                    top = 64.dp,
                    bottom = 56.dp,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                        },
                        panelContentOverride = { panelId ->
                            Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                        },
                    )
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 48f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 20f

        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
                cutoutLeft = (cutoutLeftDp * density).roundToInt(),
                cutoutRight = (cutoutRightDp * density).roundToInt(),
            )
        }
        composeRule.waitForIdle()

        val hostBounds = composeRule.onNodeWithTag("desktop_floaters_host").getUnclippedBoundsInRoot()
        val overlayBounds = composeRule.onNodeWithTag("desktop_floaters_safe_overlay").getUnclippedBoundsInRoot()
        val expectedLeft = if (direction == LayoutDirection.Ltr) 72f else cutoutLeftDp
        val expectedRight = if (direction == LayoutDirection.Ltr) cutoutRightDp else 72f

        // Covered edges use LocalShellOverlayInsets without double-counting system bars; uncovered edges use cutouts.
        assertEquals(hostBounds.left.value + expectedLeft, overlayBounds.left.value, 1.5f)
        assertEquals(hostBounds.top.value + 64f, overlayBounds.top.value, 1.5f)
        assertEquals(hostBounds.right.value - expectedRight, overlayBounds.right.value, 1.5f)
        assertEquals(hostBounds.bottom.value - 56f, overlayBounds.bottom.value, 1.5f)

        // Opening IME overrides the smaller 56dp bottom shell overlay without stacking 56 + 280.
        val imeBottomDp = 280f
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
                cutoutLeft = (cutoutLeftDp * density).roundToInt(),
                cutoutRight = (cutoutRightDp * density).roundToInt(),
                imeBottom = (imeBottomDp * density).roundToInt(),
            )
        }
        composeRule.waitForIdle()

        val overlayWithIme = composeRule.onNodeWithTag("desktop_floaters_safe_overlay").getUnclippedBoundsInRoot()
        assertEquals(hostBounds.bottom.value - imeBottomDp, overlayWithIme.bottom.value, 1.5f)
    }

    @Test
    fun imeInsetsLiftFloatersAndTrayTransientlyWithoutOverwritingSavedFloatRect() {
        host.floatLayoutPanel("chat", LpRect(16, 420, 440, 300))
        host.floatLayoutPanel("radar", LpRect(200, 120, 320, 240))
        host.minimiseLayoutPanel("radar")
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 48f
        val imeBottomDp = 300f

        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
            )
        }
        composeRule.waitForIdle()

        val hostBounds = composeRule.onNodeWithTag("desktop_floaters_host").getUnclippedBoundsInRoot()
        val savedRectBeforeIme = host.layoutState.value.panels["chat"]!!.floatRectDp!!
        val chatBoundsBeforeIme = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
        assertTrue(chatBoundsBeforeIme.bottom.value <= hostBounds.bottom.value - navBottomDp + 1f)

        // Open soft keyboard: floater and minimized tray lift above IME without stacking navBottom + imeBottom.
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
                imeBottom = (imeBottomDp * density).roundToInt(),
            )
        }
        composeRule.waitForIdle()

        val expectedImeTop = hostBounds.bottom.value - imeBottomDp
        val chatBoundsWithIme = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
        val trayBoundsWithIme = composeRule.onNodeWithTag("desktop_minimised_tray").getUnclippedBoundsInRoot()
        assertTrue("Chat floater bottom ${chatBoundsWithIme.bottom} must clear IME $expectedImeTop", chatBoundsWithIme.bottom.value <= expectedImeTop + 1f)
        assertTrue(
            "Chat floater must not double-pad nav bar + IME",
            chatBoundsWithIme.bottom.value > expectedImeTop - navBottomDp + 4f,
        )
        assertTrue("Minimised tray bottom ${trayBoundsWithIme.bottom} must clear IME $expectedImeTop", trayBoundsWithIme.bottom.value <= expectedImeTop + 1f)
        assertEquals(
            "Opening IME must not overwrite persisted floatRectDp",
            savedRectBeforeIme,
            host.layoutState.value.panels["chat"]!!.floatRectDp,
        )

        // Close soft keyboard: chat floater returns to its exact pre-IME position and size.
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        val chatBoundsAfterImeClose = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
        assertEquals(chatBoundsBeforeIme.top.value, chatBoundsAfterImeClose.top.value, 1.5f)
        assertEquals(chatBoundsBeforeIme.bottom.value, chatBoundsAfterImeClose.bottom.value, 1.5f)
        assertEquals(savedRectBeforeIme, host.layoutState.value.panels["chat"]!!.floatRectDp)
    }

    @Test
    fun desktopOverlayModalContainerClearsSafeAreaCutoutCaptionAndImeWithoutStackingNavBar() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopOverlayModalContainer {
                    Box(Modifier.fillMaxSize().testTag("fake_modal_inner_content"))
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val captionTopDp = 36f
        val navBottomDp = 48f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 32f
        val imeBottomDp = 300f

        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
                captionTop = (captionTopDp * density).roundToInt(),
                cutoutLeft = (cutoutLeftDp * density).roundToInt(),
                cutoutRight = (cutoutRightDp * density).roundToInt(),
            )
        }
        composeRule.waitForIdle()

        val backdropBounds = composeRule.onNodeWithTag("desktop_login_modal_backdrop").getUnclippedBoundsInRoot()
        val modalBounds = composeRule.onNodeWithTag("desktop_login_modal_container").getUnclippedBoundsInRoot()
        assertTrue(modalBounds.left.value >= backdropBounds.left.value + cutoutLeftDp + 24f - 1.5f)
        assertTrue(modalBounds.top.value >= backdropBounds.top.value + captionTopDp + 24f - 1.5f)
        assertTrue(modalBounds.right.value <= backdropBounds.right.value - cutoutRightDp - 24f + 1.5f)
        assertTrue(modalBounds.bottom.value <= backdropBounds.bottom.value - navBottomDp - 24f + 1.5f)

        // Open IME: modal clears IME + 24dp margin without stacking navBottom + imeBottom.
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).roundToInt(),
                navBottom = (navBottomDp * density).roundToInt(),
                captionTop = (captionTopDp * density).roundToInt(),
                cutoutLeft = (cutoutLeftDp * density).roundToInt(),
                cutoutRight = (cutoutRightDp * density).roundToInt(),
                imeBottom = (imeBottomDp * density).roundToInt(),
            )
        }
        composeRule.waitForIdle()

        val modalBoundsWithIme = composeRule.onNodeWithTag("desktop_login_modal_container").getUnclippedBoundsInRoot()
        val expectedMaxBottom = backdropBounds.bottom.value - imeBottomDp - 24f
        val expectedAvailableHeight = backdropBounds.height.value - captionTopDp - imeBottomDp - 48f
        assertTrue("Modal bottom ${modalBoundsWithIme.bottom} must clear IME + 24dp ($expectedMaxBottom)", modalBoundsWithIme.bottom.value <= expectedMaxBottom + 1.5f)
        assertEquals(
            "Modal height must reflect union(safeArea, IME) without stacking nav bar",
            expectedAvailableHeight,
            modalBoundsWithIme.height.value,
            2f,
        )
    }

    private fun dispatchWindowInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        captionTop: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, captionTop, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceState(
        voice: VoiceController,
        state: VoiceSessionState,
    ) {
        val field = VoiceController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(voice) as MutableStateFlow<VoiceSessionState>).value = state
    }

    @Composable
    private fun rememberDesktopTestWorldScreenState(
        app: LinkpointApp,
        host: ViewerHost,
        renderer: WorldRenderEngine,
        isSplitCockpitDocked: Boolean,
        onOpenDockedPane: (SplitCockpitPane) -> Unit,
        onOpenMoreDestination: (String) -> Unit,
        isDesktopFloatersActive: Boolean = false,
        onOpenDesktopFloater: ((String) -> Unit)? = null,
        onToggleDesktopFloater: ((String) -> Unit)? = null,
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
        val state = remember(renderer, host) {
            WorldScreenState(
                host = host,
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
        state.isSplitCockpitDocked = isSplitCockpitDocked
        state.isDesktopFloatersActive = isDesktopFloatersActive
        state.onOpenDockedPane = onOpenDockedPane
        state.onOpenMoreDestination = onOpenMoreDestination
        state.onOpenDesktopFloater = onOpenDesktopFloater
        state.onToggleDesktopFloater = onToggleDesktopFloater
        return state
    }

    private fun createDesktopTestWorldHudMetrics(): WorldHudLayoutMetrics {
        val viewportWidth = 1280.dp
        val viewportHeight = 800.dp
        val bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT)
        val dockedHostLayout = computeDockedToolHostLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 56.dp,
        )
        val minimapClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = viewportWidth,
            viewportMaxHeightDp = viewportHeight,
            hudTopClearance = 56.dp,
            hudBottomClearance = 96.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 112.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 112.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = false,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
        )
        return WorldHudLayoutMetrics(
            maxWidth = viewportWidth,
            maxHeight = viewportHeight,
            isCompactPane = false,
            isCompactHeight = false,
            isTabletViewport = true,
            isNarrowActionStack = false,
            isCompactMinimap = false,
            isCompactChatBar = false,
            viewportMaxHeight = viewportHeight,
            joystickDiameter = 112.dp,
            dpadButtonSize = 48.dp,
            movementButtonSize = 48.dp,
            movementSpacing = 6.dp,
            topEssentialsChipMinHeight = 48.dp,
            topEssentialsSpacing = 6.dp,
            actionChipMinHeight = 48.dp,
            actionSpacing = 6.dp,
            chatBarMaxWidth = 420.dp,
            chatBarMinHeight = 48.dp,
            minimapScale = 1f,
            bottomSlots = bottomSlots,
            pick = null,
            banner = null,
            extraHudPadH = 0.dp,
            extraHudPadTop = 0.dp,
            extraHudPadBottom = 0.dp,
            dockedViewportHostActive = false,
            dockedHostLayout = dockedHostLayout,
            dockedTrailingDrawerActive = false,
            trailingDrawerClearance = 0.dp,
            topStartAvailableWidth = 480.dp,
            chatBarVisible = true,
            hudBottomClearance = 96.dp,
            bottomCenterClearance = 96.dp,
            anyBottomSheetExpanded = false,
            protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
            imeBottomInsetDp = 0.dp,
            minimapClearance = minimapClearance,
            resolved2dClusterPlacements = emptyMap(),
        )
    }

    private fun createDesktopTestWorldHudLayoutMetrics(): WorldHudLayoutMetrics = WorldHudLayoutMetrics(
        maxWidth = 1440.dp,
        maxHeight = 900.dp,
        isCompactPane = false,
        isCompactHeight = false,
        isTabletViewport = true,
        isNarrowActionStack = false,
        isCompactMinimap = false,
        isCompactChatBar = false,
        viewportMaxHeight = 900.dp,
        joystickDiameter = 120.dp,
        dpadButtonSize = 48.dp,
        movementButtonSize = 48.dp,
        movementSpacing = 8.dp,
        topEssentialsChipMinHeight = 48.dp,
        topEssentialsSpacing = 8.dp,
        actionChipMinHeight = 48.dp,
        actionSpacing = 8.dp,
        chatBarMaxWidth = 560.dp,
        chatBarMinHeight = 48.dp,
        minimapScale = 1f,
        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
        pick = null,
        banner = null,
        extraHudPadH = 0.dp,
        extraHudPadTop = 0.dp,
        extraHudPadBottom = 0.dp,
        dockedViewportHostActive = false,
        dockedHostLayout = computeDockedToolHostLayout(
            viewportWidthDp = 1440.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 56.dp,
        ),
        dockedTrailingDrawerActive = false,
        trailingDrawerClearance = 0.dp,
        topStartAvailableWidth = 1440.dp,
        chatBarVisible = false,
        hudBottomClearance = 0.dp,
        bottomCenterClearance = 0.dp,
        anyBottomSheetExpanded = false,
        protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
        imeBottomInsetDp = 0.dp,
        minimapClearance = WorldMinimapAndBannerClearance(
            minimapTopClearance = 56.dp,
            bottomReservedForMinimap = 0.dp,
            minimapBudget = WorldMinimapBudget(
                widthDp = 160.dp,
                canvasSizeDp = 144.dp,
                totalHeightDp = 180.dp,
                collapsedToPill = false,
            ),
            topBannerLayout = TopBannerSlotLayout(
                maxWidthDp = 420.dp,
                endPaddingDp = 12.dp,
            ),
        ),
        resolved2dClusterPlacements = emptyMap(),
    )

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

    private fun assertColorClose(
        message: String,
        expected: Color,
        actual: Color,
        tolerance: Float = 0.03f,
    ) {
        val dr = abs(expected.red - actual.red)
        val dg = abs(expected.green - actual.green)
        val db = abs(expected.blue - actual.blue)
        assertTrue(
            "$message: expected=$expected actual=$actual (dr=$dr dg=$dg db=$db)",
            dr <= tolerance && dg <= tolerance && db <= tolerance,
        )
    }

    @Test
    fun lcarsCompactFloaterAt216dpUsesOverflowMenuEndToEnd() {
        host.floatLayoutPanel("friends", LpRect(40, 40, 216, 260))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithTag("floater_title_friends")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected LCARS title width >= 52dp at 216dp, got ${titleBounds.width}",
            titleBounds.width >= 52.dp,
        )
        composeRule.onNodeWithTag("floater_elbow_badge_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_overflow_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_close_friends").assertIsDisplayed()

        // Open overflow menu -> Geometry popover -> Done restores focus
        composeRule.onNodeWithTag("floater_overflow_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_geometry_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_geometry_done_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_overflow_friends").assertIsFocused()

        // Open overflow menu -> Shade collapses body
        composeRule.onNodeWithTag("floater_overflow_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_shade_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_friends").assertDoesNotExist()

        // Open overflow menu -> Minimise hides floater and exposes restore chip
        composeRule.onNodeWithTag("floater_overflow_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_minimise_friends").performClick()
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["friends"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_friends").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_restore_friends").assertIsDisplayed()
    }

    @Test
    fun shadedFloaterKeyboardAndAccessibilityMoveAndResizePreserveShadedVerticalClamping() {
        val viewport = LpViewport(1280, 800)
        val atUnshadedCeiling = LpRect(xDp = 40, yDp = 360, widthDp = 420, heightDp = 440)

        // Arrow-key move while shaded advances past the unshaded ceiling (800 - 440 = 360).
        var keyResult: LpRect? = null
        val downEvent = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN),
        )
        val handledMove = handleFloaterKeyEvent(
            event = downEvent,
            rect = atUnshadedCeiling,
            viewport = viewport,
            canClose = true,
            isCaptured = true,
            shaded = true,
            headerHeightDp = 26,
            onRectChange = { keyResult = it },
            onClose = {},
        )
        assertTrue(handledMove)
        assertEquals(LpRect(xDp = 40, yDp = 376, widthDp = 420, heightDp = 440), keyResult)

        // Shift+Down and Shift+Up keep the shaded titlebar anchored while updating stored heightDp.
        val lowerShaded = LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440)
        var resizeTallerResult: LpRect? = null
        val shiftDownEvent = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, 0, KeyEvent.META_SHIFT_ON),
        )
        val handledResizeTaller = handleFloaterKeyEvent(
            event = shiftDownEvent,
            rect = lowerShaded,
            viewport = viewport,
            canClose = true,
            isCaptured = true,
            shaded = true,
            headerHeightDp = 26,
            onRectChange = { resizeTallerResult = it },
            onClose = {},
        )
        assertTrue(handledResizeTaller)
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 456), resizeTallerResult)

        var resizeShorterResult: LpRect? = null
        val shiftUpEvent = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, 0, KeyEvent.META_SHIFT_ON),
        )
        val handledResizeShorter = handleFloaterKeyEvent(
            event = shiftUpEvent,
            rect = lowerShaded,
            viewport = viewport,
            canClose = true,
            isCaptured = true,
            shaded = true,
            headerHeightDp = 26,
            onRectChange = { resizeShorterResult = it },
            onClose = {},
        )
        assertTrue(handledResizeShorter)
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 424), resizeShorterResult)

        // Accessibility step moves shaded floater into lower workspace and keeps yDp anchored on height resize.
        val steppedDown = stepDesktopFloaterRect(
            rect = atUnshadedCeiling,
            viewport = viewport,
            deltaYDp = 24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 384, widthDp = 420, heightDp = 440), steppedDown)

        val steppedTaller = stepDesktopFloaterRect(
            rect = lowerShaded,
            viewport = viewport,
            deltaHeightDp = 24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 464), steppedTaller)

        val steppedShorter = stepDesktopFloaterRect(
            rect = lowerShaded,
            viewport = viewport,
            deltaHeightDp = -24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 416), steppedShorter)

        // TalkBack custom move actions honor shaded state.
        var customActionRect: LpRect? = null
        val moveActions = buildFloaterMoveCustomActions(
            moveLeftLabel = "Left",
            moveRightLabel = "Right",
            moveUpLabel = "Up",
            moveDownLabel = "Down",
            currentRect = { atUnshadedCeiling },
            currentViewport = { viewport },
            currentShaded = { true },
            currentHeaderHeightDp = { 26 },
            onFocus = {},
            onRectChange = { customActionRect = it },
        )
        assertTrue(moveActions.first { it.label == "Down" }.action())
        assertEquals(LpRect(xDp = 40, yDp = 384, widthDp = 420, heightDp = 440), customActionRect)
    }

    @Test
    fun shadedFloaterGeometryPopoverMovesIntoLowerWorkspaceAndUnshadeReclamps() {
        host.floatLayoutPanel("inventory", LpRect(100, 460, 420, 440))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Shade inventory at the unshaded vertical ceiling (900 - 440 = 460).
        composeRule.onNodeWithTag("floater_shade_inventory").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_inventory").assertDoesNotExist()

        // Move down twice via the accessible geometry popover into the lower workspace.
        composeRule.onNodeWithTag("floater_geometry_inventory").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_move_down_inventory").performClick()
        composeRule.onNodeWithTag("floater_move_down_inventory").performClick()
        composeRule.waitForIdle()

        val shadedRect = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertTrue("Shaded floater should move past unshaded ceiling 460dp, got ${shadedRect.yDp}", shadedRect.yDp > 460)
        assertEquals("Stored unshaded height must be preserved", 440, shadedRect.heightDp)

        composeRule.onNodeWithTag("floater_geometry_done_inventory").performClick()
        composeRule.waitForIdle()

        // Unshading shifts the window upward so the full 440dp window fits inside the 900dp viewport.
        composeRule.onNodeWithTag("floater_shade_inventory").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()
        val unshadedRect = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals(460, unshadedRect.yDp)
        assertEquals(440, unshadedRect.heightDp)
    }

    @Test
    fun titlebarDragDefersPreferencePersistenceUntilGestureEndsOrCancels() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val countingSp = CountingLayoutOverridesSharedPreferences(
            app.getSharedPreferences("titlebar_drag_persistence_test", android.content.Context.MODE_PRIVATE),
        )
        countingSp.edit().clear().apply()
        val countingHost = ViewerHost(app, prefs = Prefs(countingSp))
        try {
            val packKey = countingHost.layoutState.value.packKey
            countingHost.updateLayoutViewport(1440, 900)
            countingHost.floatLayoutPanel("friends", LpRect(40, 40, 340, 280))

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = countingHost,
                        mountWorldViewport = false,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ -> },
                        panelContentOverride = { panelId ->
                            Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                        },
                    )
                }
            }
            composeRule.waitForIdle()
            countingSp.resetCounts()

            val initialRect = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            composeRule.onNodeWithTag("floater_titlebar_friends").performTouchInput {
                down(Offset(left + 32f, centerY))
                moveBy(Offset(36f, 0f))
                advanceEventTime(16L)
                moveBy(Offset(40f, 20f))
                advanceEventTime(16L)
                moveBy(Offset(40f, 20f))
            }
            composeRule.waitForIdle()

            val midDragRect = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertTrue("Titlebar drag should update live layoutState xDp mid-drag", midDragRect.xDp > initialRect.xDp)
            assertTrue("Titlebar drag should update live layoutState yDp mid-drag", midDragRect.yDp > initialRect.yDp)
            assertEquals("No layout override reads should occur during titlebar drag", 0, countingSp.readCount)
            assertEquals("No layout override writes should occur during titlebar drag", 0, countingSp.writeCount)

            composeRule.onNodeWithTag("floater_titlebar_friends").performTouchInput {
                up()
            }
            composeRule.waitForIdle()

            val afterUpRect = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertEquals("Completed titlebar drag should persist layout overrides once", 1, countingSp.writeCount)
            assertEquals(
                afterUpRect.xDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"],
            )
            assertEquals(
                afterUpRect.yDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatYdp"],
            )

            // Cancelled drag also defers writes mid-drag and flushes once on cancel.
            countingSp.resetCounts()
            composeRule.onNodeWithTag("floater_titlebar_friends").performTouchInput {
                down(Offset(left + 32f, centerY))
                moveBy(Offset(36f, 0f))
                advanceEventTime(16L)
                moveBy(Offset(36f, 16f))
            }
            composeRule.waitForIdle()
            val midCancelRect = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertTrue("Cancelled drag should still update live xDp mid-drag", midCancelRect.xDp > afterUpRect.xDp)
            assertEquals(0, countingSp.writeCount)

            composeRule.onNodeWithTag("floater_titlebar_friends").performTouchInput {
                cancel()
            }
            composeRule.waitForIdle()
            assertEquals("Cancelled titlebar drag should persist layout overrides once", 1, countingSp.writeCount)
            assertEquals(
                midCancelRect.xDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"],
            )
        } finally {
            countingHost.close()
        }
    }

    @Test
    fun cornerResizeDefersPreferencePersistenceUntilGestureEndsOrCancels() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val countingSp = CountingLayoutOverridesSharedPreferences(
            app.getSharedPreferences("corner_resize_persistence_test", android.content.Context.MODE_PRIVATE),
        )
        countingSp.edit().clear().apply()
        val countingHost = ViewerHost(app, prefs = Prefs(countingSp))
        try {
            val packKey = countingHost.layoutState.value.packKey
            countingHost.updateLayoutViewport(1440, 900)
            countingHost.floatLayoutPanel("friends", LpRect(40, 40, 340, 280))

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = countingHost,
                        mountWorldViewport = false,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ -> },
                        panelContentOverride = { panelId ->
                            Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                        },
                    )
                }
            }
            composeRule.waitForIdle()
            countingSp.resetCounts()

            val initialRect = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            composeRule.onNodeWithTag("floater_resize_friends").performTouchInput {
                down(center)
                moveBy(Offset(32f, 24f))
                advanceEventTime(16L)
                moveBy(Offset(32f, 24f))
            }
            composeRule.waitForIdle()

            val midResizeRect = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertTrue("Corner resize should update live widthDp mid-drag", midResizeRect.widthDp > initialRect.widthDp)
            assertTrue("Corner resize should update live heightDp mid-drag", midResizeRect.heightDp > initialRect.heightDp)
            assertEquals("No layout override reads should occur during corner resize", 0, countingSp.readCount)
            assertEquals("No layout override writes should occur during corner resize", 0, countingSp.writeCount)

            composeRule.onNodeWithTag("floater_resize_friends").performTouchInput {
                up()
            }
            composeRule.waitForIdle()

            val afterUpRect = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertEquals("Completed corner resize should persist layout overrides once", 1, countingSp.writeCount)
            assertEquals(
                afterUpRect.widthDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatWidthDp"],
            )
            assertEquals(
                afterUpRect.heightDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatHeightDp"],
            )

            // Cancelled resize also flushes once.
            countingSp.resetCounts()
            composeRule.onNodeWithTag("floater_resize_friends").performTouchInput {
                down(center)
                moveBy(Offset(28f, 20f))
                advanceEventTime(16L)
                moveBy(Offset(28f, 20f))
            }
            composeRule.waitForIdle()
            val midCancelResize = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertTrue(midCancelResize.widthDp > afterUpRect.widthDp)
            assertEquals(0, countingSp.writeCount)

            composeRule.onNodeWithTag("floater_resize_friends").performTouchInput {
                cancel()
            }
            composeRule.waitForIdle()
            assertEquals("Cancelled corner resize should persist layout overrides once", 1, countingSp.writeCount)
            assertEquals(
                midCancelResize.widthDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatWidthDp"],
            )
        } finally {
            countingHost.close()
        }
    }

    @Test
    fun disposingHostAndClosingViewerHostFlushPendingTransientLayoutState() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val countingSp = CountingLayoutOverridesSharedPreferences(
            app.getSharedPreferences("dispose_flush_persistence_test", android.content.Context.MODE_PRIVATE),
        )
        countingSp.edit().clear().apply()
        val countingHost = ViewerHost(app, prefs = Prefs(countingSp))
        var hostMounted by mutableStateOf(true)
        try {
            val packKey = countingHost.layoutState.value.packKey
            countingHost.updateLayoutViewport(1440, 900)
            countingHost.floatLayoutPanel("friends", LpRect(40, 40, 340, 280))

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    if (hostMounted) {
                        DesktopFloatersHost(
                            host = countingHost,
                            mountWorldViewport = false,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ -> },
                            panelContentOverride = { panelId ->
                                Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            countingSp.resetCounts()

            // Unmounting DesktopFloatersHost flushes pending transient state via DisposableEffect.
            composeRule.runOnIdle {
                countingHost.floatLayoutPanel("friends", LpRect(180, 120, 360, 290), persist = false)
            }
            assertEquals(0, countingSp.writeCount)
            composeRule.runOnIdle { hostMounted = false }
            composeRule.waitForIdle()
            assertEquals(1, countingSp.writeCount)
            assertEquals(
                "180",
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"],
            )

            // ViewerHost.close() flushes pending transient state when host is closed directly.
            countingSp.resetCounts()
            countingHost.floatLayoutPanel("friends", LpRect(240, 160, 360, 290), persist = false)
            assertEquals(0, countingSp.writeCount)
            countingHost.close()
            assertEquals(1, countingSp.writeCount)
            assertEquals(
                "240",
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"],
            )
        } finally {
            countingHost.close()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun discreteFloaterGeometryActionsPersistImmediately() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val countingSp = CountingLayoutOverridesSharedPreferences(
            app.getSharedPreferences("discrete_floater_persistence_test", android.content.Context.MODE_PRIVATE),
        )
        countingSp.edit().clear().apply()
        val countingHost = ViewerHost(app, prefs = Prefs(countingSp))
        try {
            val packKey = countingHost.layoutState.value.packKey
            countingHost.updateLayoutViewport(1440, 900)
            countingHost.floatLayoutPanel("friends", LpRect(120, 120, 340, 280))

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = countingHost,
                        mountWorldViewport = false,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ -> },
                        panelContentOverride = { panelId ->
                            Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // 1. Accessibility custom action persists immediately.
            countingSp.resetCounts()
            val titlebarActions = composeRule.onNodeWithTag("floater_titlebar_friends")
                .fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)!!
            val moveRightAction = titlebarActions.first {
                it.label == app.getString(R.string.desktop_floater_move_right_cd)
            }
            composeRule.runOnIdle { assertTrue(moveRightAction.action()) }
            composeRule.waitForIdle()
            val afterA11y = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertEquals("TalkBack move action must persist immediately", 1, countingSp.writeCount)
            assertEquals(
                afterA11y.xDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"],
            )

            // 2. Geometry popover move action persists immediately.
            composeRule.onNodeWithTag("floater_geometry_friends").performClick()
            composeRule.waitForIdle()
            countingSp.resetCounts()
            composeRule.onNodeWithTag("floater_move_right_friends").performClick()
            composeRule.waitForIdle()
            val afterPopoverMove = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertEquals("Geometry popover move must persist immediately", 1, countingSp.writeCount)
            assertEquals(
                afterPopoverMove.xDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"],
            )

            // 3. Reset action clears floatRectDp to null and persists immediately.
            countingSp.resetCounts()
            composeRule.onNodeWithTag("floater_geometry_reset_friends").performClick()
            composeRule.waitForIdle()
            assertNull(countingHost.layoutState.value.panels["friends"]!!.floatRectDp)
            assertEquals("Geometry reset must persist immediately", 1, countingSp.writeCount)
            assertNull(Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"])
            assertNull(Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatYdp"])
            assertNull(Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatWidthDp"])
            assertNull(Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatHeightDp"])
            val expectedResetRect = resolveDesktopFloaterRect(
                panelId = "friends",
                panelState = countingHost.layoutState.value.panels["friends"]!!,
                viewport = LpViewport(1440, 900),
                packKey = packKey,
            )
            composeRule.onNodeWithTag("floater_geometry_done_friends").performClick()
            composeRule.waitForIdle()

            // 4. Keyboard move (D-pad capture on titlebar + ArrowRight) persists immediately.
            composeRule.onNodeWithTag("floater_titlebar_friends").performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("floater_titlebar_friends").performKeyInput {
                pressKey(Key.DirectionCenter)
            }
            composeRule.waitForIdle()
            countingSp.resetCounts()
            composeRule.onNodeWithTag("floater_titlebar_friends").performKeyInput {
                pressKey(Key.DirectionRight)
            }
            composeRule.waitForIdle()
            val afterKeyMove = countingHost.layoutState.value.panels["friends"]!!.floatRectDp!!
            assertTrue("Keyboard arrow move should advance xDp", afterKeyMove.xDp > expectedResetRect.xDp)
            assertEquals("Keyboard move must persist immediately", 1, countingSp.writeCount)
            assertEquals(
                afterKeyMove.xDp.toString(),
                Prefs(countingSp).layoutPackOverrides["layout.pack.$packKey.panel.friends.floatXdp"],
            )
        } finally {
            countingHost.close()
        }
    }

    @Test
    fun secondaryInventoryFloaterMinimizesRestoresArbitratesFocusAndSyncsCoordinatorViaTaskbar() {
        host.closeLayoutPanel("radar")
        host.closeLayoutPanel("friends")
        host.closeLayoutPanel("chat")
        host.closeLayoutPanel("inventory")
        host.floatLayoutPanel("chat", LpRect(40, 40, 340, 260))
        host.floatLayoutPanel("inventory", LpRect(400, 40, 360, 280))
        val secondaryId = host.openNewInventoryWindow()
        assertEquals("inventory#2", secondaryId)
        val _ = host.inventoryPaneCoordinator.onPaneMounted("inventory", "Inventory")
        val _ = host.inventoryPaneCoordinator.onPaneMounted("inventory#2", "Inventory #2")
        var currentDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                val layoutState by host.layoutState.collectAsStateWithLifecycle()
                val floaters = remember(layoutState) {
                    buildDesktopFloatersFromLayout(layoutState = layoutState)
                }
                val chromeState = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 0",
                    isWide = true,
                    isCompactHeight = false,
                    snack = remember { SnackbarHostState() },
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = currentDestination,
                    onSelectDestination = { currentDestination = it },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        floaters = floaters,
                        onFloaterPillClick = { floaterId ->
                            clickDesktopFloaterPillInWorkspace(
                                floaterId = floaterId,
                                host = host,
                                isDesktopFloatersMode = true,
                                onPinWorldDestination = { currentDestination = NavDestination.WORLD },
                                onSelectDestination = { currentDestination = it },
                            )
                        },
                    ),
                    splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                )
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            showMinimisedTray = false,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                            },
                            panelContentOverride = { panelId ->
                                Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                            },
                        )
                    }
                    DesktopTaskbar(state = chromeState)
                }
            }
        }
        composeRule.waitForIdle()

        // inventory#2 was opened last, so it is focused and has a localized "Inventory #2" pill.
        assertEquals("inventory#2", resolveFocusedDesktopFloaterId(host.layoutState.value))
        composeRule.onNodeWithTag("desktop_floater_inventory#2").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_active")
            .assertIsDisplayed()
            .assertTextEquals("Inventory #2")
        composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").assertIsDisplayed()

        // Clicking the underlying chat pill while inventory#2 is focused raises chat instead of minimizing it.
        composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").performClick()
        composeRule.waitForIdle()
        assertFalse(host.layoutState.value.panels["chat"]?.minimised == true)
        assertEquals("chat", resolveFocusedDesktopFloaterId(host.layoutState.value))
        composeRule.onNodeWithTag("desktop_floater_pill_chat_active").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_unfocused").assertIsDisplayed()

        // Clicking unfocused inventory#2 pill raises inventory#2 and marks it focused in inventoryPaneCoordinator.
        val inv1OrderBefore = host.inventoryPaneCoordinator.paneState("inventory").lastFocusedOrder
        composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_unfocused").performClick()
        composeRule.waitForIdle()
        assertEquals("inventory#2", resolveFocusedDesktopFloaterId(host.layoutState.value))
        val inv2OrderAfterFocus = host.inventoryPaneCoordinator.paneState("inventory#2").lastFocusedOrder
        assertTrue(inv2OrderAfterFocus > inv1OrderBefore)
        composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_active").assertIsDisplayed()

        // Minimizing inventory#2 hides the window and switches its taskbar pill to minimized (no tray fallback).
        composeRule.onNodeWithTag("floater_minimise_inventory#2").performClick()
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["inventory#2"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_inventory#2").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_minimised_tray").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_minimized")
            .assertIsDisplayed()
            .assertTextEquals("Inventory #2")
        assertEquals("chat", resolveFocusedDesktopFloaterId(host.layoutState.value))

        // Clicking the minimized taskbar pill restores inventory#2 in place without leaking an inventory slot.
        composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_minimized").performClick()
        composeRule.waitForIdle()
        assertFalse(host.layoutState.value.panels["inventory#2"]?.minimised == true)
        composeRule.onNodeWithTag("desktop_floater_inventory#2").assertIsDisplayed()
        assertEquals("inventory#2", resolveFocusedDesktopFloaterId(host.layoutState.value))
        assertEquals(listOf("inventory", "inventory#2"), LpLayoutModel.openInventoryFloaterIds(host.layoutState.value))
        assertTrue(host.inventoryPaneCoordinator.paneState("inventory#2").lastFocusedOrder > inv2OrderAfterFocus)
        composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_active").assertIsDisplayed()

        // Keyboard cycling from inventory#2 wraps to chat, then inventory, then back to inventory#2.
        val nextAfterInv2 = resolveNextDesktopFloaterToFocus(host.layoutState.value, focusedFloaterId = null, reverse = false)
        assertEquals("chat", nextAfterInv2)
        val prevBeforeInv2 = resolveNextDesktopFloaterToFocus(host.layoutState.value, focusedFloaterId = null, reverse = true)
        assertEquals("inventory", prevBeforeInv2)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun ctrlTabAndShiftTabTransferComposeFocusSoEscapeClosesRaisedFloater() {
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
            }
        }
        host.floatLayoutPanel("chat", LpRect(24, 420, 380, 300))
        host.floatLayoutPanel("inventory", LpRect(440, 420, 380, 300))
        host.floatLayoutPanel("radar", LpRect(860, 40, 340, 300))
        host.focusLayoutPanel("chat")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Focus Chat first via pointer click.
        composeRule.onNodeWithTag("fake_panel_content_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsFocused()

        // Simulate Ctrl+Tab forward cycling (resolveNextDesktopFloaterToFocus + host.focusLayoutPanel).
        val forwardTarget = resolveNextDesktopFloaterToFocus(
            layoutState = host.layoutState.value,
            focusedFloaterId = null,
            reverse = false,
        )
        assertNotNull(forwardTarget)
        assertNotEquals("chat", forwardTarget)
        composeRule.runOnIdle {
            host.focusLayoutPanel(forwardTarget!!)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_$forwardTarget").assertIsFocused()
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsNotFocused()

        // Simulate Ctrl+Shift+Tab reverse cycling to another floater, then forward back to inventory.
        val reverseTarget = resolveNextDesktopFloaterToFocus(
            layoutState = host.layoutState.value,
            focusedFloaterId = null,
            reverse = true,
        )
        assertNotNull(reverseTarget)
        assertNotEquals(forwardTarget, reverseTarget)
        composeRule.runOnIdle {
            host.focusLayoutPanel(reverseTarget!!)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_$reverseTarget").assertIsFocused()
        composeRule.onNodeWithTag("desktop_floater_$forwardTarget").assertIsNotFocused()

        // Raise inventory via cycling and verify Escape closes inventory instead of occluded chat.
        composeRule.runOnIdle {
            host.focusLayoutPanel("inventory")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsFocused()
        composeRule.onNodeWithTag("desktop_floater_inventory").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse("Escape must close the raised inventory floater", host.layoutState.value.panels["inventory"]?.open == true)
        assertTrue("Occluded chat floater must remain open", host.layoutState.value.panels["chat"]?.open == true)
    }

    @Test
    fun taskbarPillMenuActionMinimisedTrayAndSecondaryInventoryTransferComposeFocus() {
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
            }
        }
        host.floatLayoutPanel("chat", LpRect(24, 420, 360, 260))
        host.floatLayoutPanel("friends", LpRect(420, 420, 360, 260))
        host.floatLayoutPanel("radar", LpRect(840, 40, 340, 260))
        host.minimiseLayoutPanel("radar")
        var currentDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                val layoutState by host.layoutState.collectAsStateWithLifecycle()
                val floaters = remember(layoutState) {
                    buildDesktopFloatersFromLayout(layoutState = layoutState)
                }
                val chromeState = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 0",
                    isWide = true,
                    isCompactHeight = false,
                    snack = remember { SnackbarHostState() },
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = currentDestination,
                    onSelectDestination = { currentDestination = it },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        floaters = floaters,
                        onFloaterPillClick = { floaterId ->
                            clickDesktopFloaterPillInWorkspace(
                                floaterId = floaterId,
                                host = host,
                                isDesktopFloatersMode = true,
                                onPinWorldDestination = { currentDestination = NavDestination.WORLD },
                                onSelectDestination = { currentDestination = it },
                            )
                        },
                    ),
                    splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                )
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            showMinimisedTray = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                            },
                            panelContentOverride = { panelId ->
                                Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                            },
                        )
                    }
                    DesktopTaskbar(state = chromeState)
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Clicking an unfocused taskbar pill raises chat and moves Compose focus to chat.
        composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsFocused()

        // 2. Opening a new floater via menu action transfers Compose focus to the newly opened map floater.
        composeRule.runOnIdle {
            openDesktopFloaterInWorkspace(
                floaterId = "map",
                host = host,
                onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_map").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_map").assertIsFocused()
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsNotFocused()

        // 3. Restoring a minimized floater via the minimized tray chip transfers Compose focus to radar.
        composeRule.onNodeWithTag("desktop_restore_radar").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsFocused()

        // 4. Opening a secondary inventory window transfers Compose focus to inventory#2.
        var secondaryId: String? = null
        composeRule.runOnIdle {
            host.floatLayoutPanel("inventory", LpRect(40, 40, 360, 260))
            secondaryId = host.openNewInventoryWindow()
        }
        composeRule.waitForIdle()
        assertEquals("inventory#2", secondaryId)
        composeRule.onNodeWithTag("desktop_floater_inventory#2").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_inventory#2").assertIsFocused()
    }

    @Test
    fun clickingWorldBaseLayerClearsFocusWithoutRecaptureAndPreservesChildInputFocus() {
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
            }
        }
        host.floatLayoutPanel("chat", LpRect(24, 420, 380, 300))
        host.floatLayoutPanel("radar", LpRect(880, 420, 340, 300))

        var desktopFloaterFocused by mutableStateOf(false)
        var returnFocusCount by mutableIntStateOf(0)
        var textValue by mutableStateOf("")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Column(Modifier.fillMaxSize()) {
                            BasicTextField(
                                value = textValue,
                                onValueChange = { textValue = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("floater_input_$panelId"),
                            )
                        }
                    },
                    onDesktopFloaterFocusChanged = { desktopFloaterFocused = it },
                    onReturnFocusToViewport = { returnFocusCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        // Initial composition does not steal focus from the 3D viewport.
        assertFalse("Initial layout restore must not steal focus from viewport", desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsNotFocused()

        // Clicking a child text field inside chat keeps focus on that child input.
        composeRule.onNodeWithTag("floater_input_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(desktopFloaterFocused)
        composeRule.onNodeWithTag("floater_input_chat").assertIsFocused()

        // Clicking the 3D world base layer clears floater focus and does not recapture it.
        val returnCountBefore = returnFocusCount
        composeRule.onNodeWithTag("desktop_world_base_layer").performTouchInput {
            click(Offset(x = width * 0.5f, y = height * 0.2f))
        }
        composeRule.waitForIdle()
        assertFalse("World click must clear floater focus", desktopFloaterFocused)
        assertTrue("World click must invoke onReturnFocusToViewport", returnFocusCount > returnCountBefore)
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsNotFocused()
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsNotFocused()
    }

    @Test
    fun modalOverlayAndZenModePreventStackChangesFromStealingComposeFocus() {
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
            }
        }
        host.floatLayoutPanel("chat", LpRect(24, 420, 360, 260))
        host.floatLayoutPanel("radar", LpRect(840, 420, 340, 260))

        var modalOpen by mutableStateOf(false)
        var desktopFloaterFocused by mutableStateOf(false)
        var returnFocusCount by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    activeModalTitle = if (modalOpen) "Settings" else null,
                    onDismissModal = if (modalOpen) {
                        { modalOpen = false }
                    } else {
                        null
                    },
                    modalContent = if (modalOpen) {
                        { Text("Modal Body", modifier = Modifier.testTag("modal_focus_guard_body")) }
                    } else {
                        null
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                    onDesktopFloaterFocusChanged = { desktopFloaterFocused = it },
                    onReturnFocusToViewport = { returnFocusCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        // Open modal overlay, then change floater stack order while modal is active.
        composeRule.runOnIdle { modalOpen = true }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            host.focusLayoutPanel("chat")
            host.floatLayoutPanel("friends", LpRect(420, 40, 320, 240))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsNotFocused()
        composeRule.onNodeWithTag("desktop_floater_friends").assertIsNotFocused()

        // Dismiss modal overlay: stack changes during modal must not steal focus into friends afterward.
        val returnCountBeforeModalDismiss = returnFocusCount
        composeRule.runOnIdle { modalOpen = false }
        composeRule.waitForIdle()
        assertFalse("Dismissing modal must not leave floater focused", desktopFloaterFocused)
        assertTrue("Dismissing modal must return focus to viewport", returnFocusCount > returnCountBeforeModalDismiss)
        composeRule.onNodeWithTag("desktop_floater_friends").assertIsNotFocused()

        // Enter Zen mode and mutate stack order; floaters must stay hidden and unfocused.
        composeRule.runOnIdle {
            val _ = host.layoutPackController.setZen(true)
            host.focusLayoutPanel("radar")
        }
        composeRule.waitForIdle()
        assertTrue("Expected Zen mode to be active", host.layoutState.value.zen)
        assertFalse("Zen mode must not report floater focus", desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_radar").assertDoesNotExist()
    }

    @Test
    fun shadedFloaterWidthAndHeightResizePreserveBottomParkedY() {
        val viewport = LpViewport(1280, 800)
        val lowerShaded = LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440)

        // Shift+Right (width-only keyboard resize) keeps shaded vertical clamping so yDp stays 700.
        var keyWiderResult: LpRect? = null
        val shiftRightEvent = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 0, KeyEvent.META_SHIFT_ON),
        )
        assertTrue(
            handleFloaterKeyEvent(
                event = shiftRightEvent,
                rect = lowerShaded,
                viewport = viewport,
                canClose = true,
                isCaptured = true,
                shaded = true,
                headerHeightDp = 26,
                onRectChange = { keyWiderResult = it },
                onClose = {},
            ),
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 436, heightDp = 440), keyWiderResult)

        // Shift+Left (width-only keyboard resize) also keeps yDp unchanged.
        var keyNarrowerResult: LpRect? = null
        val shiftLeftEvent = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 0, KeyEvent.META_SHIFT_ON),
        )
        assertTrue(
            handleFloaterKeyEvent(
                event = shiftLeftEvent,
                rect = lowerShaded,
                viewport = viewport,
                canClose = true,
                isCaptured = true,
                shaded = true,
                headerHeightDp = 26,
                onRectChange = { keyNarrowerResult = it },
                onClose = {},
            ),
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 404, heightDp = 440), keyNarrowerResult)

        // Shift+Down and Shift+Up (height keyboard resizes) also keep yDp anchored while updating heightDp.
        var keyTallerResult: LpRect? = null
        val shiftDownEvent = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, 0, KeyEvent.META_SHIFT_ON),
        )
        assertTrue(
            handleFloaterKeyEvent(
                event = shiftDownEvent,
                rect = lowerShaded,
                viewport = viewport,
                canClose = true,
                isCaptured = true,
                shaded = true,
                headerHeightDp = 26,
                onRectChange = { keyTallerResult = it },
                onClose = {},
            ),
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 456), keyTallerResult)

        var keyShorterResult: LpRect? = null
        val shiftUpEvent = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, 0, KeyEvent.META_SHIFT_ON),
        )
        assertTrue(
            handleFloaterKeyEvent(
                event = shiftUpEvent,
                rect = lowerShaded,
                viewport = viewport,
                canClose = true,
                isCaptured = true,
                shaded = true,
                headerHeightDp = 26,
                onRectChange = { keyShorterResult = it },
                onClose = {},
            ),
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 424), keyShorterResult)

        // stepDesktopFloaterRect preserves yDp for both width and height resizes while shaded.
        val steppedWider = stepDesktopFloaterRect(
            rect = lowerShaded,
            viewport = viewport,
            deltaWidthDp = 24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 444, heightDp = 440), steppedWider)

        val steppedTaller = stepDesktopFloaterRect(
            rect = lowerShaded,
            viewport = viewport,
            deltaHeightDp = 24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 464), steppedTaller)

        val steppedShorter = stepDesktopFloaterRect(
            rect = lowerShaded,
            viewport = viewport,
            deltaHeightDp = -24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 416), steppedShorter)

        // TalkBack resize custom actions preserve yDp for Wider, Taller, and Shorter while updating heightDp.
        var customResizeResult: LpRect? = null
        val resizeActions = buildFloaterResizeCustomActions(
            widerLabel = "Wider",
            narrowerLabel = "Narrower",
            tallerLabel = "Taller",
            shorterLabel = "Shorter",
            currentRect = { lowerShaded },
            currentViewport = { viewport },
            currentShaded = { true },
            currentHeaderHeightDp = { 26 },
            onFocus = {},
            onRectChange = { customResizeResult = it },
        )
        assertTrue(resizeActions.first { it.label == "Wider" }.action())
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 444, heightDp = 440), customResizeResult)

        assertTrue(resizeActions.first { it.label == "Taller" }.action())
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 464), customResizeResult)

        assertTrue(resizeActions.first { it.label == "Shorter" }.action())
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 416), customResizeResult)
    }

    @Test
    fun shadedFloaterHeightResizeDefersFullHeightVerticalClampingUntilUnshade() {
        val viewport = LpViewport(1280, 800)
        var overrides: Map<String, String> = emptyMap()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { overrides },
            saveOverrides = { overrides = it },
            initialViewport = viewport,
        )
        val _ = controller.floatPanel("inventory", LpRect(xDp = 40, yDp = 360, widthDp = 420, heightDp = 440))
        assertTrue(controller.togglePanelShaded("inventory"))

        // Park the shaded titlebar near the bottom edge of the viewport.
        val parkedRect = LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440)
        val _ = controller.floatPanel("inventory", parkedRect, headerHeightDp = 26)
        assertEquals(parkedRect, controller.layoutState.value.panels["inventory"]?.floatRectDp)

        // Increase height while shaded via stepDesktopFloaterRect: yDp remains 700 while heightDp becomes 464.
        val tallerShaded = stepDesktopFloaterRect(
            rect = parkedRect,
            viewport = viewport,
            deltaHeightDp = 24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 464), tallerShaded)
        val _ = controller.floatPanel("inventory", tallerShaded, headerHeightDp = 26)
        assertEquals(tallerShaded, controller.layoutState.value.panels["inventory"]?.floatRectDp)

        // Unshading clamps yDp against the updated expanded height (800 - 464 = 336).
        assertFalse(controller.togglePanelShaded("inventory"))
        assertEquals(
            LpRect(xDp = 40, yDp = 800 - 464, widthDp = 420, heightDp = 464),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )
    }

    @Test
    fun resizeFloaterRectAnchorsOppositeEdgesAtMinimumAndViewportBounds() {
        val viewport = LpViewport(1280, 800)
        val start = LpRect(xDp = 200, yDp = 150, widthDp = 300, heightDp = 200)

        // West shrink past MIN_FLOATER_WIDTH_DP keeps right edge at 500.
        val shrunkLeft = resizeFloaterRect(start, FloaterResizeEdge.LEFT, dxDp = 250, dyDp = 0, viewport = viewport)
        assertEquals(LayoutPackStateController.MIN_FLOATER_WIDTH_DP, shrunkLeft.widthDp)
        assertEquals(500, shrunkLeft.xDp + shrunkLeft.widthDp)

        // West expand past left viewport edge keeps right edge at 500.
        val expandedLeft = resizeFloaterRect(start, FloaterResizeEdge.LEFT, dxDp = -300, dyDp = 0, viewport = viewport)
        assertEquals(0, expandedLeft.xDp)
        assertEquals(500, expandedLeft.widthDp)

        // North shrink past MIN_FLOATER_HEIGHT_DP keeps bottom edge at 350.
        val shrunkTop = resizeFloaterRect(start, FloaterResizeEdge.TOP, dxDp = 0, dyDp = 250, viewport = viewport)
        assertEquals(LayoutPackStateController.MIN_FLOATER_HEIGHT_DP, shrunkTop.heightDp)
        assertEquals(350, shrunkTop.yDp + shrunkTop.heightDp)

        // North expand past top viewport edge keeps bottom edge at 350.
        val expandedTop = resizeFloaterRect(start, FloaterResizeEdge.TOP, dxDp = 0, dyDp = -300, viewport = viewport)
        assertEquals(0, expandedTop.yDp)
        assertEquals(350, expandedTop.heightDp)

        // East expand past right viewport edge anchors xDp at 200.
        val expandedRight = resizeFloaterRect(start, FloaterResizeEdge.RIGHT, dxDp = 2000, dyDp = 0, viewport = viewport)
        assertEquals(200, expandedRight.xDp)
        assertEquals(1080, expandedRight.widthDp)

        // South expand past bottom viewport edge anchors yDp at 150.
        val expandedBottom = resizeFloaterRect(start, FloaterResizeEdge.BOTTOM, dxDp = 0, dyDp = 2000, viewport = viewport)
        assertEquals(150, expandedBottom.yDp)
        assertEquals(650, expandedBottom.heightDp)
    }

    @Test
    fun reselectingCurrentLayoutKeepsOpenSecondaryInventoryPaneStateAndShade() {
        host.setLayoutPanelVisible(LpLayoutModel.INVENTORY_PANEL_ID, true)
        val secondaryId = requireNotNull(host.openNewInventoryWindow())
        assertEquals("inventory#2", secondaryId)
        val _ = host.inventoryPaneCoordinator.onPaneMounted(secondaryId, "Secondary inventory")
        val _ = host.inventoryPaneCoordinator.updatePane(secondaryId) { pane ->
            pane.copy(filterQuery = "example-filter")
        }
        host.toggleLayoutPanelShaded(secondaryId)
        val stateBefore = host.layoutState.value
        val paneBefore = host.inventoryPaneCoordinator.paneState(secondaryId)

        host.setLayout(host.layout.value)

        assertEquals(stateBefore, host.layoutState.value)
        assertTrue(secondaryId in host.layoutPackController.shadedPanels.value)
        assertTrue(secondaryId in host.inventoryPaneCoordinator.mountedInstances.value)
        assertEquals(paneBefore, host.inventoryPaneCoordinator.paneState(secondaryId))
    }

    @Test
    fun setLayoutAndReloadPreferencesFromStoreDisposeSecondaryInventoryPanesWhilePreservingPrimary() {
        val primaryFolderId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val secondaryFolderId = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val primaryItemId = UUID.fromString("00000000-0000-4000-8000-000000000303")
        val secondaryItemId = UUID.fromString("00000000-0000-4000-8000-000000000404")

        // Open primary and secondary inventory windows and populate distinct pane states.
        host.setLayoutPanelVisible(LpLayoutModel.INVENTORY_PANEL_ID, true)
        assertEquals("inventory#2", host.openNewInventoryWindow())

        val _ = host.inventoryPaneCoordinator.onPaneMounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, "Inventory")
        val _ = host.inventoryPaneCoordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(
                path = listOf(primaryFolderId),
                currentFolderId = primaryFolderId,
                filterQuery = "primary-filter",
                selectedIds = setOf(primaryItemId),
            )
        }
        val _ = host.inventoryPaneCoordinator.onPaneMounted("inventory#2", "Inventory #2")
        val _ = host.inventoryPaneCoordinator.updatePane("inventory#2") {
            it.copy(
                path = listOf(secondaryFolderId),
                currentFolderId = secondaryFolderId,
                filterQuery = "secondary-filter",
                selectedIds = setOf(secondaryItemId),
            )
        }

        // 1. Switching layout packs via ViewerHost.setLayout disposes inventory#2 while keeping primary intact.
        host.setLayout(LayoutPacks.LCARS.key)

        assertFalse(host.inventoryPaneCoordinator.panes.value.containsKey("inventory#2"))
        assertFalse(host.inventoryPaneCoordinator.mountedInstances.value.contains("inventory#2"))
        val resetSecondaryAfterSwitch = host.inventoryPaneCoordinator.paneState("inventory#2")
        assertTrue(resetSecondaryAfterSwitch.path.isEmpty())
        assertEquals("", resetSecondaryAfterSwitch.filterQuery)
        assertTrue(resetSecondaryAfterSwitch.selectedIds.isEmpty())

        val primaryAfterSwitch = host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID)
        assertEquals(listOf(primaryFolderId), primaryAfterSwitch.path)
        assertEquals("primary-filter", primaryAfterSwitch.filterQuery)
        assertEquals(setOf(primaryItemId), primaryAfterSwitch.selectedIds)

        // 2. Re-open inventory#2 with custom state, then restore/reload preferences via ViewerHostSettingsBackupController.
        host.setLayoutPanelVisible(LpLayoutModel.INVENTORY_PANEL_ID, true)
        assertEquals("inventory#2", host.openNewInventoryWindow())
        val _ = host.inventoryPaneCoordinator.onPaneMounted("inventory#2", "Inventory #2")
        val _ = host.inventoryPaneCoordinator.updatePane("inventory#2") {
            it.copy(
                path = listOf(secondaryFolderId),
                currentFolderId = secondaryFolderId,
                filterQuery = "backup-filter",
                selectedIds = setOf(secondaryItemId),
            )
        }

        ViewerHostSettingsBackupController(host).reloadPreferencesFromStore()

        assertFalse(host.inventoryPaneCoordinator.panes.value.containsKey("inventory#2"))
        assertFalse(host.inventoryPaneCoordinator.mountedInstances.value.contains("inventory#2"))
        val resetSecondaryAfterReload = host.inventoryPaneCoordinator.paneState("inventory#2")
        assertTrue(resetSecondaryAfterReload.path.isEmpty())
        assertEquals("", resetSecondaryAfterReload.filterQuery)
        assertTrue(resetSecondaryAfterReload.selectedIds.isEmpty())

        val primaryAfterReload = host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID)
        assertEquals(listOf(primaryFolderId), primaryAfterReload.path)
        assertEquals("primary-filter", primaryAfterReload.filterQuery)
        assertEquals(setOf(primaryItemId), primaryAfterReload.selectedIds)
    }

    @Test
    fun mainInDesktopFloatersMode_routesChatDeepLinksAndChatTabTargetToChatFloaterAndExitsZen() {
        host.setDesktopFloatersEnabled(true)
        val _ = host.requestAppNavigation(tab = "WORLD")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()

        // 1. imTarget exits Zen mode and opens the chat floater while staying on WORLD.
        composeRule.runOnIdle {
            host.closeLayoutPanel("chat")
            val _ = host.requestAppNavigation(zenMode = true)
        }
        composeRule.waitForIdle()
        assertTrue(host.zenModeActive.value)

        composeRule.runOnIdle {
            host.imTarget.value = UUID.randomUUID() to "Alice Resident"
        }
        composeRule.waitForIdle()
        assertFalse("imTarget must exit Zen mode in desktop floaters mode", host.zenModeActive.value)
        assertTrue(host.layoutState.value.panels["chat"]?.open == true)
        assertFalse(host.layoutState.value.panels["chat"]?.minimised == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()

        // 2. groupTarget re-opens chat floater and exits Zen mode without leaving WORLD.
        composeRule.runOnIdle {
            host.closeLayoutPanel("chat")
            val _ = host.requestAppNavigation(zenMode = true)
        }
        composeRule.waitForIdle()
        assertTrue(host.zenModeActive.value)

        composeRule.runOnIdle {
            host.groupTarget.value = UUID.randomUUID() to "Builders Group"
        }
        composeRule.waitForIdle()
        assertFalse("groupTarget must exit Zen mode in desktop floaters mode", host.zenModeActive.value)
        assertTrue(host.layoutState.value.panels["chat"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()

        // 3. conferenceTarget re-opens chat floater and exits Zen mode without leaving WORLD.
        composeRule.runOnIdle {
            host.closeLayoutPanel("chat")
            val _ = host.requestAppNavigation(zenMode = true)
        }
        composeRule.waitForIdle()
        assertTrue(host.zenModeActive.value)

        composeRule.runOnIdle {
            host.conferenceTarget.value = UUID.randomUUID() to "Ad-Hoc Conference"
        }
        composeRule.waitForIdle()
        assertFalse("conferenceTarget must exit Zen mode in desktop floaters mode", host.zenModeActive.value)
        assertTrue(host.layoutState.value.panels["chat"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()

        // 4. chatTabTarget opens chat floater and exits Zen mode without leaving WORLD.
        composeRule.runOnIdle {
            host.closeLayoutPanel("chat")
            val _ = host.requestAppNavigation(zenMode = true)
        }
        composeRule.waitForIdle()
        assertTrue(host.zenModeActive.value)

        composeRule.runOnIdle {
            host.chatTabTarget.value = 1L to 0
        }
        composeRule.waitForIdle()
        assertFalse("chatTabTarget must exit Zen mode in desktop floaters mode", host.zenModeActive.value)
        assertTrue(host.layoutState.value.panels["chat"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
    }

    @Test
    fun mainInDesktopFloatersMode_routesProfileMapInventoryPeopleAndMoreModalWithoutUnmountingHost() {
        host.setDesktopFloatersEnabled(true)
        val _ = host.requestAppNavigation(tab = "WORLD")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()

        // 1. openProfile opens the profile floater, consumes pendingMoreNavigation, and keeps WORLD mounted.
        composeRule.runOnIdle {
            host.openProfile(UUID.randomUUID(), "Bob Resident")
        }
        composeRule.waitForIdle()
        assertNull("openProfile must consume pendingTabNavigation", host.pendingTabNavigation.value)
        assertNull("openProfile must consume pendingMoreNavigation", host.pendingMoreNavigation.value)
        assertTrue(host.layoutState.value.panels["profile"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_profile").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertDoesNotExist()

        // Opening Start hub (MORE with no subscreen) afterward must open the hub, not stale PROFILE.
        composeRule.runOnIdle {
            val _ = host.requestAppNavigation(tab = "MORE")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertIsDisplayed()
        assertNull("Start hub must not show stale PROFILE subscreen", host.activeMoreSubscreen.value)

        // 2. Non-floater More subscreen opens inside the desktop More modal overlay without leaving WORLD.
        composeRule.runOnIdle {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        }
        composeRule.waitForIdle()
        assertNull(host.pendingTabNavigation.value)
        assertEquals("ASSET_UPLOAD", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertIsDisplayed()

        // 3. openLocationOnMap opens the map floater and dismisses the More modal while keeping WORLD mounted.
        composeRule.runOnIdle {
            host.openLocationOnMap(SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25))
        }
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["map"]?.open == true)
        composeRule.onNodeWithTag("desktop_modal_overlay_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_map").assertIsDisplayed()

        // 4. pendingMapRegionQuery opens the map floater via RootPendingNavigationEffects.
        composeRule.runOnIdle {
            host.closeLayoutPanel("map")
            host.pendingMapRegionQuery.value = "Morris"
        }
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["map"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_map").assertIsDisplayed()

        // 5. pendingOpenLinkManager opens the inventory floater via RootPendingNavigationEffects.
        composeRule.runOnIdle {
            host.closeLayoutPanel("inventory")
            host.pendingOpenLinkManager.value = LinkManagerLaunchRequest()
        }
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["inventory"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()

        // 6. Command Palette / tab requests for FRIENDS and RADAR open matching floaters and preserve NEARBY tab.
        composeRule.runOnIdle {
            host.peopleHubTab.value = PeopleHubTab.FRIENDS
            val _ = host.requestAppNavigation(tab = "FRIENDS")
        }
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["friends"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floater_friends").assertIsDisplayed()

        composeRule.runOnIdle {
            val _ = host.requestAppNavigation(tab = "RADAR")
        }
        composeRule.waitForIdle()
        assertEquals(PeopleHubTab.NEARBY, host.peopleHubTab.value)
        assertTrue(host.layoutState.value.panels["radar"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun mainInDesktopFloatersMode_startsOnWorldMountsHostAndSupportsImmediateCtrlTabCycling() {
        host.setDesktopFloatersEnabled(true)
        host.closeLayoutPanel("chat")
        host.floatLayoutPanel("friends", LpRect(16, 420, 360, 280))
        host.floatLayoutPanel("radar", LpRect(900, 24, 340, 320))

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("WORLD", host.activeAppTab.value)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_friends").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()

        val initialTopId = host.layoutState.value.panels.entries
            .filter { it.value.open && !it.value.minimised }
            .maxByOrNull { it.value.stackIndex }
            ?.key
        assertNotNull(initialTopId)

        val _ = composeRule.onNodeWithTag("desktop_floaters_host").performKeyInput {
            withKeyDown(Key.CtrlLeft) {
                pressKey(Key.Tab)
            }
        }
        composeRule.waitForIdle()

        val afterCtrlTabTopId = host.layoutState.value.panels.entries
            .filter { it.value.open && !it.value.minimised }
            .maxByOrNull { it.value.stackIndex }
            ?.key
        assertNotNull(afterCtrlTabTopId)
        assertNotEquals("Ctrl+Tab must immediately cycle active desktop floater after startup", initialTopId, afterCtrlTabTopId)

        val _ = composeRule.onNodeWithTag("desktop_floaters_host").performKeyInput {
            withKeyDown(Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) {
                    pressKey(Key.Tab)
                }
            }
        }
        composeRule.waitForIdle()

        val afterShiftCtrlTabTopId = host.layoutState.value.panels.entries
            .filter { it.value.open && !it.value.minimised }
            .maxByOrNull { it.value.stackIndex }
            ?.key
        assertEquals("Ctrl+Shift+Tab must cycle back to previous floater", initialTopId, afterShiftCtrlTabTopId)
    }

    @Test
    fun mainTransitionIntoDesktopFloatersMode_pinsWorldOutsidePocketMode() {
        host.setDesktopFloatersEnabled(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("CHAT", host.activeAppTab.value)
        composeRule.onNodeWithTag("desktop_floaters_host").assertDoesNotExist()

        // Enabling Desktop Floaters while pocket mode is active must not mount DesktopFloatersHost or switch to WORLD.
        composeRule.runOnIdle {
            host.setPocketModeEnabled(true)
            host.setDesktopFloatersEnabled(true)
        }
        composeRule.waitForIdle()
        assertEquals("CHAT", host.activeAppTab.value)
        composeRule.onNodeWithTag("desktop_floaters_host").assertDoesNotExist()

        // Exiting pocket mode enters Desktop Floaters mode and pins WORLD.
        composeRule.runOnIdle {
            host.setPocketModeEnabled(false)
        }
        composeRule.waitForIdle()
        assertEquals("WORLD", host.activeAppTab.value)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
    }

    @Test
    fun mainInDesktopFloatersMode_preservesExplicitDebugTabLaunchIntent() {
        host.setDesktopFloatersEnabled(true)
        host.debugTab.value = "CHAT"

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("CHAT", host.activeAppTab.value)
        composeRule.onNodeWithTag("desktop_floaters_host").assertDoesNotExist()
    }

    @Test
    fun mainInDesktopFloatersMode_routesSettingsAndErrorRecoveryCallbacksWithoutUnmountingHost() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host.setDesktopFloatersEnabled(true)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("winamp"),
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.RECONNECTING,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals("WORLD", host.activeAppTab.value)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()

        // 1. TeleportModalSheet.onOpenMaturitySettings floats settings without unmounting DesktopFloatersHost.
        composeRule.runOnIdle {
            host.closeLayoutPanel("settings")
            host.openSettingsRequested.value = false
            val attempt = host.session.startTeleportSession("Adult Sandbox")
            host.session.failTeleportSession(
                reason = "Maturity rating restricts teleport",
                reasonCode = TeleportMessages.CODE_MATURITY_RESTRICTED,
                attemptId = attempt.attemptId,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_maturity_settings").performClick()
        composeRule.waitForIdle()
        assertEquals("WORLD", host.activeAppTab.value)
        assertFalse(host.openSettingsRequested.value)
        assertTrue(host.layoutState.value.panels["settings"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()

        // 2. RootNotificationDrawerHost.onOpenSettings floats settings without unmounting DesktopFloatersHost.
        composeRule.runOnIdle {
            host.closeLayoutPanel("settings")
            host.openSettingsRequested.value = false
            host.openNotificationDrawer()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notification_drawer_more_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notification_drawer_settings")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("WORLD", host.activeAppTab.value)
        assertFalse(host.openSettingsRequested.value)
        assertTrue(host.layoutState.value.panels["settings"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()

        // 3. ShellChromeState.onOpenSettings (reachable via Win95ClassicShell header) floats settings.
        composeRule.runOnIdle {
            host.closeLayoutPanel("settings")
            host.openSettingsRequested.value = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_settings_button").performClick()
        composeRule.waitForIdle()
        assertEquals("WORLD", host.activeAppTab.value)
        assertFalse(host.openSettingsRequested.value)
        assertTrue(host.layoutState.value.panels["settings"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()

        // 4. ErrorRecoveryModal.onNavigateFallback (Safe Home when not connected) floats chat without unmounting host.
        composeRule.runOnIdle {
            host.closeLayoutPanel("chat")
            runBlocking {
                host.errorRecoveryManager.setOnlineStatus(true)
                host.errorRecoveryManager.enqueueRetry(
                    category = "network",
                    code = "NET_TEST_FALLBACK",
                    description = "Simulated fallback failure",
                    maxRetries = 1,
                    reportErrorOnFailure = true,
                ) {
                    throw IOException("simulated failure")
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_error_recovery_safe_home)).performClick()
        composeRule.waitForIdle()
        assertEquals("WORLD", host.activeAppTab.value)
        assertTrue(host.layoutState.value.panels["chat"]?.open == true)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
    }

    @Test
    fun firstOpenOfClosedDesktopFloatersUsesNonOverlappingQuadrantsAndSecondaryOffset() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Open inventory via openDesktopFloaterInWorkspace and map via toggleDesktopFloaterInWorkspace.
        composeRule.runOnIdle {
            openDesktopFloaterInWorkspace(
                floaterId = "inventory",
                host = host,
                onPinWorldDestination = {},
            )
            toggleDesktopFloaterInWorkspace(
                floaterId = "map",
                host = host,
                isDesktopFloatersMode = true,
                onPinWorldDestination = {},
                onSelectDestination = {},
            )
        }
        composeRule.waitForIdle()

        assertNull(host.layoutState.value.panels["inventory"]?.floatRectDp)
        assertNull(host.layoutState.value.panels["map"]?.floatRectDp)

        val friendsBounds = composeRule.onNodeWithTag("desktop_floater_friends").getUnclippedBoundsInRoot()
        val inventoryBounds = composeRule.onNodeWithTag("desktop_floater_inventory").getUnclippedBoundsInRoot()
        val mapBounds = composeRule.onNodeWithTag("desktop_floater_map").getUnclippedBoundsInRoot()

        // Friends sits top-left (16, 16, 340x420); inventory sits bottom-right (1004, 424, 420x440);
        // map sits top-center (490, 40, 460x400) — none overlap friends.
        assertEquals(16f, friendsBounds.left.value, 2f)
        assertEquals(16f, friendsBounds.top.value, 2f)
        assertEquals(1004f, inventoryBounds.left.value, 2f)
        assertEquals(424f, inventoryBounds.top.value, 2f)
        assertEquals(420f, inventoryBounds.width.value, 2f)
        assertEquals(440f, inventoryBounds.height.value, 2f)
        assertEquals(490f, mapBounds.left.value, 2f)
        assertEquals(40f, mapBounds.top.value, 2f)
        assertEquals(460f, mapBounds.width.value, 2f)
        assertEquals(400f, mapBounds.height.value, 2f)
        assertTrue("Inventory must not overlap friends", inventoryBounds.left.value >= friendsBounds.right.value)
        assertTrue("Map must not overlap friends", mapBounds.left.value >= friendsBounds.right.value)

        // Closing inventory and reopening via clickDesktopFloaterPillInWorkspace still keeps floatRectDp null.
        composeRule.runOnIdle {
            host.closeLayoutPanel("inventory")
            clickDesktopFloaterPillInWorkspace(
                floaterId = "inventory",
                host = host,
                isDesktopFloatersMode = true,
                onPinWorldDestination = {},
                onSelectDestination = {},
            )
        }
        composeRule.waitForIdle()
        assertNull(host.layoutState.value.panels["inventory"]?.floatRectDp)

        // Spawning a secondary inventory window also keeps floatRectDp null and renders offset from primary.
        composeRule.runOnIdle {
            assertEquals("inventory#2", host.openNewInventoryWindow())
        }
        composeRule.waitForIdle()
        assertNull(host.layoutState.value.panels["inventory#2"]?.floatRectDp)
        val secondaryInvBounds = composeRule.onNodeWithTag("desktop_floater_inventory#2").getUnclippedBoundsInRoot()
        assertTrue(
            "Secondary inventory floater should render to the left of primary inventory",
            secondaryInvBounds.left.value < inventoryBounds.left.value,
        )
    }

    @Test
    fun toggleDesktopFloaterMinimisesAndRestoresNonClosableChatFloater() {
        val initialRect = LpRect(xDp = 120, yDp = 90, widthDp = 440, heightDp = 320)
        host.floatLayoutPanel("chat", initialRect)
        var currentDestination = NavDestination.WORLD

        // Open, non-minimised chat (canClose = false, canMinimise = true) minimises on toggle.
        toggleDesktopFloaterInWorkspace(
            floaterId = "chat",
            host = host,
            isDesktopFloatersMode = true,
            onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            onSelectDestination = { currentDestination = it },
        )
        val minimisedChat = checkNotNull(host.layoutState.value.panels["chat"])
        assertTrue("Chat must stay open (permanent chrome) when minimised", minimisedChat.open)
        assertTrue("Toggling open chat in Desktop Floaters mode must minimise it", minimisedChat.minimised)
        assertEquals(initialRect, minimisedChat.floatRectDp)
        val minimisedEntry = buildDesktopFloatersFromLayout(host.layoutState.value).first { it.id == "chat" }
        assertFalse("Minimised chat must clear its View menu checkmark", minimisedEntry.isVisibleInViewMenu)

        // Toggling minimised chat restores and focuses it at its previous floating rectangle.
        toggleDesktopFloaterInWorkspace(
            floaterId = "chat",
            host = host,
            isDesktopFloatersMode = true,
            onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            onSelectDestination = { currentDestination = it },
        )
        val restoredChat = checkNotNull(host.layoutState.value.panels["chat"])
        assertTrue(restoredChat.open)
        assertFalse("Second toggle must restore minimised chat", restoredChat.minimised)
        assertEquals(initialRect, restoredChat.floatRectDp)
        assertEquals("chat", resolveFocusedDesktopFloaterId(host.layoutState.value))
        assertEquals(NavDestination.WORLD, currentDestination)
        val restoredEntry = buildDesktopFloatersFromLayout(host.layoutState.value).first { it.id == "chat" }
        assertTrue("Restored chat must check its View menu item", restoredEntry.isVisibleInViewMenu)

        // Outside Desktop Floaters mode, toggling open chat also falls back to minimise and restores on next toggle.
        toggleDesktopFloaterInWorkspace(
            floaterId = "chat",
            host = host,
            isDesktopFloatersMode = false,
            onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            onSelectDestination = { currentDestination = it },
        )
        val dockedMinimisedChat = checkNotNull(host.layoutState.value.panels["chat"])
        assertTrue(dockedMinimisedChat.open)
        assertTrue(dockedMinimisedChat.minimised)

        toggleDesktopFloaterInWorkspace(
            floaterId = "chat",
            host = host,
            isDesktopFloatersMode = false,
            onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            onSelectDestination = { currentDestination = it },
        )
        val dockedRestoredChat = checkNotNull(host.layoutState.value.panels["chat"])
        assertTrue(dockedRestoredChat.open)
        assertFalse(dockedRestoredChat.minimised)
        assertEquals(NavDestination.CHAT, currentDestination)
    }

    @Test
    fun clickDesktopFloaterPillMinimisesAndRestoresDockedPanel() {
        var currentDestination = NavDestination.WORLD
        host.focusLayoutPanel("chat")

        // Clicking the focused docked chat pill minimises it while keeping it open.
        clickDesktopFloaterPillInWorkspace(
            floaterId = "chat",
            host = host,
            isDesktopFloatersMode = false,
            onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            onSelectDestination = { currentDestination = it },
        )
        val dockedMinimisedChat = checkNotNull(host.layoutState.value.panels["chat"])
        assertTrue(dockedMinimisedChat.open)
        assertTrue("Clicking focused docked pill must minimise chat", dockedMinimisedChat.minimised)
        assertEquals(NavDestination.WORLD, currentDestination)

        // Clicking the minimised docked chat pill restores it, focuses it, and selects CHAT.
        clickDesktopFloaterPillInWorkspace(
            floaterId = "chat",
            host = host,
            isDesktopFloatersMode = false,
            onPinWorldDestination = { currentDestination = NavDestination.WORLD },
            onSelectDestination = { currentDestination = it },
        )
        val dockedRestoredChat = checkNotNull(host.layoutState.value.panels["chat"])
        assertTrue(dockedRestoredChat.open)
        assertFalse("Clicking minimised docked pill must restore chat", dockedRestoredChat.minimised)
        assertEquals("chat", resolveFocusedDesktopFloaterId(host.layoutState.value))
        assertEquals(NavDestination.CHAT, currentDestination)
    }

    @Test
    fun handleFloaterKeyEventEscapeMinimisesNonClosableMinimisableAndIgnoresUndismissibleOrCaptured() {
        val viewport = LpViewport(widthDp = 1280, heightDp = 800)
        val rect = LpRect(xDp = 40, yDp = 40, widthDp = 420, heightDp = 300)
        val escapeDown = androidx.compose.ui.input.key.KeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE),
        )

        var closeCount = 0
        var minimiseCount = 0
        assertTrue(
            handleFloaterKeyEvent(
                event = escapeDown,
                rect = rect,
                viewport = viewport,
                canClose = false,
                canMinimise = true,
                isCaptured = false,
                onRectChange = {},
                onClose = { closeCount++ },
                onMinimise = { minimiseCount++ },
            ),
        )
        assertEquals(0, closeCount)
        assertEquals(1, minimiseCount)

        // Undismissible panel (canClose = false, canMinimise = false) leaves Escape unhandled.
        assertFalse(
            handleFloaterKeyEvent(
                event = escapeDown,
                rect = rect,
                viewport = viewport,
                canClose = false,
                canMinimise = false,
                isCaptured = false,
                onRectChange = {},
                onClose = { closeCount++ },
                onMinimise = { minimiseCount++ },
            ),
        )
        assertEquals(0, closeCount)
        assertEquals(1, minimiseCount)

        // Captured keyboard move/resize mode leaves Escape unhandled so capture mode exits cleanly.
        assertFalse(
            handleFloaterKeyEvent(
                event = escapeDown,
                rect = rect,
                viewport = viewport,
                canClose = false,
                canMinimise = true,
                isCaptured = true,
                onRectChange = {},
                onClose = { closeCount++ },
                onMinimise = { minimiseCount++ },
            ),
        )
        assertEquals(0, closeCount)
        assertEquals(1, minimiseCount)

        // Closable panel still prefers onClose over onMinimise.
        assertTrue(
            handleFloaterKeyEvent(
                event = escapeDown,
                rect = rect,
                viewport = viewport,
                canClose = true,
                canMinimise = true,
                isCaptured = false,
                onRectChange = {},
                onClose = { closeCount++ },
                onMinimise = { minimiseCount++ },
            ),
        )
        assertEquals(1, closeCount)
        assertEquals(1, minimiseCount)
    }

    @Test
    fun geometryPopoverResetWindowUnshadesAndExpandsControllerBackedFloater() {
        host.floatLayoutPanel("inventory", LpRect(120, 760, 420, 360))
        host.toggleLayoutPanelShaded("inventory")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(host.layoutState.value.panels["inventory"]?.shaded == true)
        composeRule.onNodeWithTag("floater_body_inventory").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floater_geometry_inventory").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_reset_inventory").performClick()
        composeRule.waitForIdle()

        assertFalse(host.layoutState.value.panels["inventory"]?.shaded == true)
        assertFalse("inventory" in host.shadedLayoutPanels.value)
        assertNull(host.layoutState.value.panels["inventory"]?.floatRectDp)
        val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()
    }

    @Test
    fun shouldHoistDesktopDockedToolAndBridgeLifecycleRespectModeZenAndClear() {
        assertTrue(
            shouldHoistDesktopDockedTool(
                hasOverlayBridge = true,
                isDesktopFloatersActive = true,
                dockedTrailingDrawerActive = true,
                zenMode = false,
            ),
        )
        assertFalse(
            shouldHoistDesktopDockedTool(
                hasOverlayBridge = false,
                isDesktopFloatersActive = true,
                dockedTrailingDrawerActive = true,
                zenMode = false,
            ),
        )
        assertFalse(
            shouldHoistDesktopDockedTool(
                hasOverlayBridge = true,
                isDesktopFloatersActive = false,
                dockedTrailingDrawerActive = true,
                zenMode = false,
            ),
        )
        assertFalse(
            shouldHoistDesktopDockedTool(
                hasOverlayBridge = true,
                isDesktopFloatersActive = true,
                dockedTrailingDrawerActive = false,
                zenMode = false,
            ),
        )
        assertFalse(
            shouldHoistDesktopDockedTool(
                hasOverlayBridge = true,
                isDesktopFloatersActive = true,
                dockedTrailingDrawerActive = true,
                zenMode = true,
            ),
        )

        val bridge = DesktopDockedToolOverlayBridge()
        assertFalse(bridge.visible)
        assertNull(bridge.drawerBounds)
        assertNull(bridge.content)

        val bounds = DesktopDockedToolDrawerBounds(
            topPaddingDp = 66.dp,
            endPaddingDp = 12.dp,
            bottomPaddingDp = 12.dp,
            startPaddingDp = 0.dp,
            widthDp = 340.dp,
            maxHeightDp = 760.dp,
        )
        bridge.drawerBounds = bounds
        bridge.content = { Text("tool") }
        bridge.visible = true
        assertTrue(bridge.visible)
        assertEquals(bounds, bridge.drawerBounds)
        assertNotNull(bridge.content)

        bridge.clear()
        assertFalse(bridge.visible)
        assertNull(bridge.drawerBounds)
        assertNull(bridge.content)

        host.floatLayoutPanel("inventory", LpRect(900, 40, 420, 440))
        assertTrue(
            hasVisibleDesktopFloaters(
                layoutState = host.layoutState.value,
                desktopFloatersActive = true,
                hud2dEditLayoutMode = false,
            ),
        )
        assertFalse(
            hasVisibleDesktopFloaters(
                layoutState = host.layoutState.value,
                desktopFloatersActive = true,
                hud2dEditLayoutMode = true,
            ),
        )
    }

    @Test
    fun hud2dEditLayoutModeSuspendsFloatersWithoutMutatingLayoutStateAndRestoresExactGeometry() {
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
            }
        }
        host.floatLayoutPanel("chat", LpRect(16, 520, 440, 300))
        host.floatLayoutPanel("inventory", LpRect(960, 40, 420, 440))
        host.floatLayoutPanel("settings", LpRect(320, 60, 520, 460))
        host.minimiseLayoutPanel("chat")
        host.focusLayoutPanel("settings")

        val snapshotBefore = host.layoutState.value.panels
        var hud2dEditMode by mutableStateOf(false)
        var latestFloaterFocused = false
        var returnFocusCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    hud2dEditLayoutMode = hud2dEditMode,
                    onDesktopFloaterFocusChanged = { latestFloaterFocused = it },
                    onReturnFocusToViewport = { returnFocusCount++ },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floaters_safe_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_restore_chat").assertIsDisplayed()

        // Focus settings floater, then enter 2D HUD edit mode.
        composeRule.onNodeWithTag("floater_titlebar_settings").performClick()
        composeRule.waitForIdle()
        assertTrue("Settings floater should hold focus before entering 2D HUD edit", latestFloaterFocused)
        val snapshotAfterFocus = host.layoutState.value.panels

        composeRule.runOnIdle { hud2dEditMode = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_floaters_safe_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_restore_chat").assertDoesNotExist()
        assertFalse("Floater focus must be released in 2D HUD edit mode", latestFloaterFocused)
        assertTrue("Entering 2D HUD edit mode should return focus to viewport", returnFocusCount >= 1)
        assertEquals(
            "Entering 2D HUD edit mode must not mutate LpLayoutState.panels",
            snapshotAfterFocus,
            host.layoutState.value.panels,
        )

        // Exit 2D HUD edit mode and confirm exact geometry, stack order, and minimised state are intact.
        composeRule.runOnIdle { hud2dEditMode = false }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_floaters_safe_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_restore_chat").assertIsDisplayed()
        assertEquals(snapshotBefore.keys, host.layoutState.value.panels.keys)
        assertEquals(snapshotAfterFocus["inventory"]?.floatRectDp, host.layoutState.value.panels["inventory"]?.floatRectDp)
        assertEquals(snapshotAfterFocus["settings"]?.floatRectDp, host.layoutState.value.panels["settings"]?.floatRectDp)
        assertEquals(snapshotAfterFocus["inventory"]?.stackIndex, host.layoutState.value.panels["inventory"]?.stackIndex)
        assertEquals(snapshotAfterFocus["settings"]?.stackIndex, host.layoutState.value.panels["settings"]?.stackIndex)
        assertEquals(true, host.layoutState.value.panels["chat"]?.minimised)
    }

    @Test
    fun hoistedDockedToolDismissalRestoresFocusToTopVisibleFloaterOrViewport() {
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
                if (host.layoutState.value.panels[panelDef.id]?.open == true) {
                    host.minimiseLayoutPanel(panelDef.id)
                }
            }
        }
        host.floatLayoutPanel("inventory", LpRect(960, 40, 420, 440))

        var hoistedToolVisible by mutableStateOf(true)
        var returnFocusCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    desktopDockedToolOverlay = {
                        if (hoistedToolVisible) {
                            BasicTextField(
                                value = "tool",
                                onValueChange = {},
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("hoisted_tool_focus_input"),
                            )
                        }
                    },
                    hasHoistedDockedTool = hoistedToolVisible,
                    onReturnFocusToViewport = { returnFocusCount++ },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hoisted_tool_focus_input").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hoisted_tool_focus_input").assertIsFocused()

        // Closing hoisted docked tool with a visible floater returns focus to that top floater.
        composeRule.runOnIdle { hoistedToolVisible = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsFocused()

        // Reopen hoisted docked tool, close all floaters, then dismiss tool -> returns focus to viewport.
        composeRule.runOnIdle {
            host.closeLayoutPanel("inventory")
            hoistedToolVisible = true
        }
        composeRule.waitForIdle()
        val returnFocusBefore = returnFocusCount
        composeRule.runOnIdle { hoistedToolVisible = false }
        composeRule.waitForIdle()
        assertTrue(
            "Closing hoisted docked tool with no visible floaters must return focus to viewport",
            returnFocusCount > returnFocusBefore,
        )
    }

    @Test
    fun executeDesktopMenuAction_dispatchesAvatarRecoveryCommandsOnlyWhenConnected() {
        assertNull(host.pendingSkeletonReset.value)
        executeDesktopMenuAction(
            action = DesktopMenuAction.ResetSkeleton,
            host = host,
            session = host.session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertNull(
            "ResetSkeleton must not trigger while disconnected",
            host.pendingSkeletonReset.value,
        )
        val rebakeRequestsBeforeDisconnected = host.session.chat.value.count {
            it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
        }
        assertEquals(AppearanceSyncState.Idle, host.session.appearanceSyncState.value)
        executeDesktopMenuAction(
            action = DesktopMenuAction.ForceAppearanceRebake,
            host = host,
            session = host.session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals(
            "ForceAppearanceRebake must not invoke rebakeAvatarTextures() while disconnected",
            AppearanceSyncState.Idle,
            host.session.appearanceSyncState.value,
        )
        assertEquals(
            "ForceAppearanceRebake must not emit a rebake system chat entry while disconnected",
            rebakeRequestsBeforeDisconnected,
            host.session.chat.value.count {
                it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
            },
        )

        val dir = java.nio.file.Files.createTempDirectory("desktop-avatar-recovery-test").toFile()
        val sessionScope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined,
        )
        try {
            val http = app.linkpoint.core.net.UrlConnectionHttp(
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            val localSession = app.linkpoint.core.ViewerSession(
                http = http,
                scope = sessionScope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            app.linkpoint.core.sim.LocalGridServer(
                dir.resolve("residents.properties"),
                "127.0.0.1",
                httpPort = 0,
                udpPort = 0,
            ).use { server ->
                server.start()
                val grid = app.linkpoint.core.login.Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                kotlinx.coroutines.runBlocking {
                    val login = app.linkpoint.core.login.LoginClient.login(
                        http,
                        app.linkpoint.core.login.LoginRequest(
                            grid,
                            "Desktop Avatar Recovery",
                            "local",
                            deviceId = "dev-desktop-avatar-recovery",
                        ),
                    )
                    localSession.connect(login)
                    try {
                        assertEquals(ConnectionState.CONNECTED, localSession.state.value)
                        executeDesktopMenuAction(
                            action = DesktopMenuAction.ResetSkeleton,
                            host = host,
                            session = localSession,
                            onOpenAppearance = {},
                            onSelectDestination = {},
                            onToggleFloater = {},
                        )
                        assertNotNull(
                            "ResetSkeleton must invoke host.requestAvatarSkeletonReset() when connected",
                            host.pendingSkeletonReset.value,
                        )

                        val rebakeRequestsBeforeConnected = localSession.chat.value.count {
                            it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
                        }
                        val connectedRebakeFeedback = mutableListOf<String>()
                        executeDesktopMenuAction(
                            action = DesktopMenuAction.ForceAppearanceRebake,
                            host = host,
                            session = localSession,
                            onOpenAppearance = {},
                            onSelectDestination = {},
                            onToggleFloater = {},
                            onActionFeedback = { connectedRebakeFeedback += it },
                        )
                        assertTrue(
                            "ForceAppearanceRebake must not report an unexpected error while connected: $connectedRebakeFeedback",
                            connectedRebakeFeedback.isEmpty(),
                        )
                        assertEquals(
                            "ForceAppearanceRebake must dispatch rebakeAvatarTextures() and emit a rebake system chat entry when connected",
                            rebakeRequestsBeforeConnected + 1,
                            localSession.chat.value.count {
                                it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
                            },
                        )
                    } finally {
                        localSession.logout()
                    }
                }
            }
        } finally {
            sessionScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun stargateDesktopOverlayModalDrawsTacticalBracketsAndChevronNotchesWithOverlaySemantics() {
        var hostView: View? = null
        var density: Density? = null
        var expectedBracketColor: Color? = null
        var expectedContainerColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                hostView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                expectedContainerColor = look.panelSurface
                expectedBracketColor = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = look.panelSurface,
                    colorScheme = cs,
                    highContrast = look.highContrast,
                ).topBorderColor

                DesktopOverlayModalContainer(paneTitle = "Login") {
                    Text("Stargate login modal")
                }
            }
        }
        composeRule.waitForIdle()

        val modalNode = composeRule.onNodeWithTag("desktop_login_modal_container")
        val _ = modalNode.assertIsDisplayed()
        val modalConfig = modalNode.fetchSemanticsNode().config
        assertEquals("Login", modalConfig.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals(true, modalConfig.getOrNull(SemanticsProperties.IsTraversalGroup))

        val view = requireNotNull(hostView)
        val currentDensity = requireNotNull(density)
        val expectedBracket = requireNotNull(expectedBracketColor)
        val expectedContainer = requireNotNull(expectedContainerColor)

        val bitmap = createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val bounds = modalNode.fetchSemanticsNode().boundsInRoot
        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val chamferPx = with(currentDensity) { LayoutPacks.STARGATE.cornerLarge.toPx() }
        val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
        val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
        val topEdgeY = (bounds.top + halfPx).toInt()
        val centerX = ((bounds.left + bounds.right) * 0.5f).roundToInt()

        val sampledBracket = Color(bitmap.getPixel(bracketX, topEdgeY))
        val sampledTopCenter = Color(bitmap.getPixel(centerX, topEdgeY))
        assertEquals(
            "Stargate DesktopOverlayModalContainer must draw contrast-clamped tactical top bracket",
            expectedBracket.toArgb(),
            sampledBracket.toArgb(),
        )
        assertNotEquals(
            "Stargate DesktopOverlayModalContainer with showTacticalChevronNotches=true must draw top-center chevron accent",
            expectedContainer.toArgb(),
            sampledTopCenter.toArgb(),
        )
    }
}

private class CountingLayoutOverridesSharedPreferences(
    private val delegate: SharedPreferences,
) : SharedPreferences by delegate {
    var readCount: Int = 0
        private set
    var writeCount: Int = 0
        private set

    fun resetCounts() {
        readCount = 0
        writeCount = 0
    }

    override fun getString(key: String?, defValue: String?): String? {
        if (key == LAYOUT_OVERRIDES_KEY) {
            readCount += 1
        }
        return delegate.getString(key, defValue)
    }

    override fun edit(): SharedPreferences.Editor {
        val editor = delegate.edit()
        return object : SharedPreferences.Editor by editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key == LAYOUT_OVERRIDES_KEY) {
                    writeCount += 1
                }
                editor.putString(key, value)
                return this
            }
        }
    }

    private companion object {
        const val LAYOUT_OVERRIDES_KEY = "layout_pack_overrides_v1"
    }
}
