package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpDockSlot
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1440dp-h900dp")
class DesktopFloatersHostTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host = ViewerHost(app)
        host.updateLayoutViewport(1440, 900)
    }

    @After
    fun tearDown() {
        host.close()
    }

    @Test
    fun rendersFiveSimultaneousFloatersOverLiveWorldBaseLayer() {
        host.floatLayoutPanel("chat", LpRect(16, 520, 440, 300))
        host.floatLayoutPanel("radar", LpRect(1080, 16, 340, 360))
        host.floatLayoutPanel("friends", LpRect(16, 16, 340, 360))
        host.floatLayoutPanel("inventory", LpRect(980, 420, 420, 420))
        host.floatLayoutPanel("map", LpRect(480, 40, 440, 360))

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
    fun resolveDesktopScreenModeClassifiesBaseModalAndFloaters() {
        assertEquals(DesktopScreenMode.BASE_WORLD, resolveDesktopScreenMode("world_3d"))
        assertEquals(DesktopScreenMode.MODAL_OVERLAY, resolveDesktopScreenMode("login"))
        assertEquals(DesktopScreenMode.FLOATER, resolveDesktopScreenMode("chat"))
        assertEquals(DesktopScreenMode.FLOATER, resolveDesktopScreenMode("inventory"))

        val clamped = resolveDesktopFloaterRect(
            panelId = "chat",
            panelState = host.layoutState.value.panels["chat"]!!,
            viewport = LpViewport(1440, 900),
            packKey = "polished",
        )
        assertTrue(clamped.widthDp >= 216)
        assertTrue(clamped.heightDp >= 96)
        assertTrue(clamped.xDp + clamped.widthDp <= 1440)
        assertTrue(clamped.yDp + clamped.heightDp <= 900)
    }

    @Test
    fun floaterWindowFrameDesktopFloaterFrameAndOverlayModalExposePaneTraversalHeadingAndDistinctShadeSemantics() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val expandedLabel = app.getString(R.string.a11y_state_expanded)
        val collapsedLabel = app.getString(R.string.a11y_state_collapsed)
        val loginPaneTitle = app.getString(R.string.desktop_overlay_login_pane_title)
        val peopleTitle = app.getString(R.string.tab_people)
        host.floatLayoutPanel("friends", LpRect(40, 40, 340, 280))
        val keyboardController = FloaterKeyboardController(
            DesktopWorkspaceBounds(widthDp = 1440f, heightDp = 900f, taskbarHeightDp = 48f),
        )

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
                    DesktopFloaterFrame(
                        id = "kb_preview",
                        title = "Keyboard Preview",
                        controller = keyboardController,
                        initialXDp = 500f,
                        initialYDp = 60f,
                        initialWidthDp = 280f,
                        initialHeightDp = 180f,
                    ) {
                        Text("Keyboard body")
                    }
                    DesktopOverlayModalContainer(paneTitle = loginPaneTitle) {
                        Text("Login form")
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

        // DesktopFloaterFrame exposes PaneTitle and IsTraversalGroup = true.
        val kbFrameConfig = composeRule.onNodeWithTag("desktop_floater_frame_kb_preview").fetchSemanticsNode().config
        assertEquals("Keyboard Preview", kbFrameConfig.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals(true, kbFrameConfig.getOrNull(SemanticsProperties.IsTraversalGroup))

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

        // Reset restores default desktop placement while keeping popover open until Done.
        composeRule.onNodeWithTag("floater_geometry_reset_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_friends").assertIsDisplayed()
        val afterReset = host.layoutState.value.panels["friends"]!!.floatRectDp!!
        val expectedDefault = resolveDesktopFloaterRect(
            panelId = "friends",
            panelState = host.layoutState.value.panels["friends"]!!.copy(floatRectDp = null),
            viewport = LpViewport(1440, 900),
            packKey = host.layoutState.value.packKey,
        )
        assertEquals(expectedDefault, afterReset)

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
}
