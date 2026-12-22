package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpDockSlot
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
