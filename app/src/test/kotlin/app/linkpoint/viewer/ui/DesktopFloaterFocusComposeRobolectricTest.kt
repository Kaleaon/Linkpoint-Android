package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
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
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1440dp-h900dp-land")
class DesktopFloaterFocusComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host = ViewerHost(app)
        host.updateLayoutViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
            }
        }
    }

    @After
    fun tearDown() {
        host.close()
    }

    @Test
    fun resolveViewportHoldsFocusYieldsWhenDesktopFloaterFocused() {
        assertTrue(
            resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
                desktopFloaterFocused = false,
            ),
        )
        assertFalse(
            resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
                desktopFloaterFocused = true,
            ),
        )
        assertFalse(
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
                desktopFloaterFocused = true,
            ),
        )
        assertTrue(
            resolveWorldInputOverlaySuppressed(
                anyOverlayOpen = true,
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
            ),
        )
    }

    @Test
    fun worldInputSuppressesKeyboardGamepadAndGesturesWhenFloaterOrModalFocused() {
        val input = WorldInputController()
        input.worldActive = true
        input.viewportFocused = true
        input.overlayOpen = false
        assertFalse(input.textInputFocused)

        var gestureTriggerCount = 0
        val waveGesture = ActiveGesture(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Wave",
            trigger = "/wave",
            key = 2, // F2
            mask = 0,
        )

        // While viewport holds focus, W drives forward movement and gesture hotkeys trigger.
        assertTrue(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)))
        assertTrue("Expected forward movement while viewport focused", input.axes.value.moveForward > 0.5f)

        // Focusing a desktop floater clears viewportFocused and immediately halts held movement.
        input.viewportFocused = false
        assertEquals(0f, input.axes.value.moveForward, 0.001f)

        val suppressedKeys = listOf(
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_F,
            KeyEvent.KEYCODE_C,
            KeyEvent.KEYCODE_E,
            KeyEvent.KEYCODE_M,
            KeyEvent.KEYCODE_R,
        )
        for (keyCode in suppressedKeys) {
            assertFalse(
                "Key $keyCode must not be intercepted while desktop floater holds focus",
                input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode)),
            )
        }
        assertFalse(
            "Gesture hotkey must not trigger while desktop floater holds focus",
            input.tryConsumeGestureHotkey(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_F2),
                activeGestures = listOf(waveGesture),
                onTriggered = { gestureTriggerCount++ },
            ),
        )
        assertEquals(0, gestureTriggerCount)
        assertFalse(
            "Gamepad sticks must not move avatar while desktop floater holds focus",
            input.dispatchMotionDirect(rawLeftX = 0f, rawLeftY = -1f, rawRightX = 0.8f, rawRightY = 0f),
        )
        assertEquals(0f, input.axes.value.moveForward, 0.001f)
        assertEquals(0f, input.axes.value.turnYaw, 0.001f)

        // Clicking back into the 3D world restores keyboard and gamepad controls.
        input.viewportFocused = true
        assertTrue(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)))
        assertTrue(input.axes.value.moveForward > 0.5f)
        assertTrue(input.dispatchMotionDirect(rawLeftX = 0f, rawLeftY = -1f, rawRightX = 0f, rawRightY = 0f))

        // Opening a desktop modal dialog sets overlayOpen = true and immediately clears held axes.
        input.overlayOpen = true
        assertEquals(0f, input.axes.value.moveForward, 0.001f)
        assertFalse(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)))
        assertFalse(input.dispatchMotionDirect(rawLeftX = 0f, rawLeftY = -1f, rawRightX = 0f, rawRightY = 0f))
    }

    @Test
    fun clickingNonTextFloaterTransfersFocusAndClickingWorldRestoresViewportFocus() {
        host.floatLayoutPanel("chat", LpRect(xDp = 24, yDp = 420, widthDp = 420, heightDp = 320))
        host.floatLayoutPanel("radar", LpRect(xDp = 960, yDp = 40, widthDp = 340, heightDp = 320))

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
                    panelContentOverride = { panelId ->
                        Box(Modifier.fillMaxSize().testTag("test_floater_content_$panelId")) {
                            Text(text = "Panel $panelId")
                        }
                    },
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                    onReturnFocusToViewport = {
                        returnFocusCount++
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertFalse("Initially no floater should hold Compose focus", desktopFloaterFocused)

        // Clicking a non-text area of Chat transfers Compose focus to the Chat floater.
        composeRule.onNodeWithTag("test_floater_content_chat").performClick()
        composeRule.waitForIdle()

        assertTrue("Expected desktopFloaterFocused to be true after clicking Chat floater", desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsFocused()

        // Clicking the visible 3D world canvas (center-top gap between Chat and Radar) restores viewport focus.
        composeRule.onNodeWithTag("desktop_world_base_layer").performTouchInput {
            click(Offset(x = width * 0.5f, y = height * 0.25f))
        }
        composeRule.waitForIdle()

        assertFalse("Clicking 3D viewport must clear desktopFloaterFocused", desktopFloaterFocused)
        assertTrue("Clicking 3D viewport must invoke onReturnFocusToViewport", returnFocusCount >= 1)
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsNotFocused()
        // Both floaters remain open and visible while navigating the 3D world.
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
    }

    @Test
    fun escapeClosesFocusedFloaterAndTransfersFocusToNextTopFloaterThenViewport() {
        // Chat is defaultOpen=true and non-closeable; minimise it so only radar and friends are visible floaters.
        host.minimiseLayoutPanel("chat")
        host.floatLayoutPanel("radar", LpRect(xDp = 960, yDp = 40, widthDp = 340, heightDp = 320))
        host.floatLayoutPanel("friends", LpRect(xDp = 24, yDp = 420, widthDp = 420, heightDp = 320))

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
                    panelContentOverride = { panelId ->
                        Box(Modifier.fillMaxSize().testTag("test_floater_content_$panelId")) {
                            Text(text = "Panel $panelId")
                        }
                    },
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                    onReturnFocusToViewport = {
                        returnFocusCount++
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_floater_content_friends").performClick()
        composeRule.waitForIdle()
        assertTrue(desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_friends").assertIsFocused()

        // Pressing Escape on focused closeable Friends floater closes it and focuses Radar.
        composeRule.onNodeWithTag("desktop_floater_friends").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertFalse("Friends floater should be closed after Escape", host.layoutState.value.panels["friends"]?.open == true)
        assertTrue("Radar should remain open", host.layoutState.value.panels["radar"]?.open == true)
        assertTrue("Focus should transfer to remaining top floater", desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsFocused()

        // Pressing Escape on the last remaining floater closes it and returns focus to viewport.
        composeRule.onNodeWithTag("desktop_floater_radar").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertFalse("Radar floater should be closed after Escape", host.layoutState.value.panels["radar"]?.open == true)
        assertFalse("Closing last focused floater must clear desktopFloaterFocused", desktopFloaterFocused)
        assertTrue("Closing last focused floater must invoke onReturnFocusToViewport", returnFocusCount >= 1)
    }

    @Test
    fun floaterFocusDoesNotStealFocusFromChildTextField() {
        host.floatLayoutPanel("chat", LpRect(xDp = 24, yDp = 420, widthDp = 420, heightDp = 320))

        var desktopFloaterFocused by mutableStateOf(false)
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
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floater_input_chat").performClick()
        composeRule.waitForIdle()

        assertTrue("Focused child text field must report desktopFloaterFocused = true", desktopFloaterFocused)
        composeRule.onNodeWithTag("floater_input_chat").assertIsFocused()

        composeRule.onNodeWithTag("floater_input_chat").performTextInput("hello")
        composeRule.waitForIdle()
        assertEquals("hello", textValue)

        // Clicking the text field again must not steal focus back to the outer frame.
        composeRule.onNodeWithTag("floater_input_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_input_chat").assertIsFocused()
    }

    @Test
    fun desktopModalOverlaySuppressesWorldInputAndRestoresOnDismiss() {
        var modalOpen by mutableStateOf(false)
        var desktopFloaterFocused by mutableStateOf(false)
        var desktopModalOverlayOpen by mutableStateOf(false)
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
                    activeModalTitle = if (modalOpen) "More" else null,
                    onDismissModal = if (modalOpen) {
                        { modalOpen = false }
                    } else {
                        null
                    },
                    modalContent = if (modalOpen) {
                        { Text("Desktop Modal Body", modifier = Modifier.testTag("desktop_modal_body")) }
                    } else {
                        null
                    },
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                    onDesktopModalOverlayOpenChanged = { open ->
                        desktopModalOverlayOpen = open
                    },
                    onReturnFocusToViewport = {
                        returnFocusCount++
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertFalse(desktopModalOverlayOpen)
        assertFalse(desktopFloaterFocused)

        modalOpen = true
        composeRule.waitForIdle()

        assertTrue("Opening desktop modal must report desktopModalOverlayOpen = true", desktopModalOverlayOpen)
        assertTrue("Opening desktop modal must report desktopFloaterFocused = true", desktopFloaterFocused)

        modalOpen = false
        composeRule.waitForIdle()

        assertFalse("Dismissing desktop modal must report desktopModalOverlayOpen = false", desktopModalOverlayOpen)
        assertFalse("Dismissing desktop modal must clear desktopFloaterFocused", desktopFloaterFocused)
        assertTrue("Dismissing desktop modal must restore viewport focus", returnFocusCount >= 1)
    }

    @Test
    fun minimizingAndShadingFocusedFloaterAvoidsStaleFocusState() {
        host.floatLayoutPanel("chat", LpRect(xDp = 24, yDp = 420, widthDp = 420, heightDp = 320))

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
                    panelContentOverride = { panelId ->
                        Box(Modifier.fillMaxSize().testTag("test_floater_content_$panelId")) {
                            Text(text = "Panel $panelId")
                        }
                    },
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                    onReturnFocusToViewport = {
                        returnFocusCount++
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_floater_content_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(desktopFloaterFocused)

        // Shading a focused floater keeps focus cleanly on the floater frame.
        host.toggleLayoutPanelShaded("chat")
        composeRule.waitForIdle()
        assertTrue("Shaded floater should retain focus on its frame", desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsFocused()

        // Minimizing the last focused floater clears focus and returns focus to viewport.
        host.minimiseLayoutPanel("chat")
        composeRule.waitForIdle()
        assertFalse("Minimizing last focused floater must clear desktopFloaterFocused", desktopFloaterFocused)
        assertTrue("Minimizing last focused floater must return focus to viewport", returnFocusCount >= 1)
    }

    @Test
    fun closingBackgroundFloaterFromMenuBarHandsFocusToRemainingTopFloater() {
        host.floatLayoutPanel("inventory", LpRect(xDp = 24, yDp = 80, widthDp = 380, heightDp = 320))
        host.floatLayoutPanel("chat", LpRect(xDp = 440, yDp = 80, widthDp = 420, heightDp = 320))
        host.focusLayoutPanel("chat")

        var floaterFocusRequestNonce by mutableIntStateOf(0)
        var desktopFloaterFocused by mutableStateOf(false)
        var returnFocusCount by mutableIntStateOf(0)

        composeRule.setContent {
            val layoutState by host.layoutState.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Column(Modifier.fillMaxSize()) {
                    DesktopMenuButtonsRow(
                        desktopChrome = DesktopChromeState(
                            enabled = true,
                            floaters = buildDesktopFloatersFromLayout(layoutState),
                            onToggleFloater = { floaterId ->
                                val state = host.layoutState.value.panels[floaterId]
                                if (state?.open == true && !state.minimised) {
                                    host.closeLayoutPanel(floaterId)
                                } else {
                                    host.floatLayoutPanel(floaterId)
                                }
                            },
                            onReleaseMenuFocus = { returnFocusCount++ },
                            onFocusTopFloater = { floaterFocusRequestNonce++ },
                        ),
                        isDesktopFloatersMode = true,
                    )
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                        },
                        modifier = Modifier.weight(1f),
                        panelContentOverride = { panelId ->
                            Box(Modifier.fillMaxSize().testTag("test_floater_content_$panelId")) {
                                Text(text = "Panel $panelId")
                            }
                        },
                        onDesktopFloaterFocusChanged = { focused ->
                            desktopFloaterFocused = focused
                        },
                        floaterFocusRequestNonce = floaterFocusRequestNonce,
                        onReturnFocusToViewport = { returnFocusCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Move focus into the menu bar by opening the View menu
        composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsNotFocused()

        // Close the background inventory floater from the View menu; chat remains on top
        composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        composeRule.waitForIdle()

        assertEquals(0, returnFocusCount)
        assertTrue("Remaining top floater must receive focus after closing background floater", desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsFocused()
        composeRule.onNodeWithTag("desktop_menu_header_view").assertIsNotFocused()
    }

    @Test
    fun reselectingAlreadyTopFloaterFromMenuBarHandsFocusBackToTopFloater() {
        host.floatLayoutPanel("settings", LpRect(xDp = 120, yDp = 80, widthDp = 460, heightDp = 360))
        host.focusLayoutPanel("settings")

        var floaterFocusRequestNonce by mutableIntStateOf(0)
        var desktopFloaterFocused by mutableStateOf(false)
        var returnFocusCount by mutableIntStateOf(0)

        composeRule.setContent {
            val layoutState by host.layoutState.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Column(Modifier.fillMaxSize()) {
                    DesktopMenuButtonsRow(
                        desktopChrome = DesktopChromeState(
                            enabled = true,
                            floaters = buildDesktopFloatersFromLayout(layoutState),
                            onMenuAction = { action ->
                                if (action == DesktopMenuAction.OpenPreferences) {
                                    host.focusLayoutPanel("settings")
                                }
                            },
                            onReleaseMenuFocus = { returnFocusCount++ },
                            onFocusTopFloater = { floaterFocusRequestNonce++ },
                        ),
                        isDesktopFloatersMode = true,
                    )
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                        },
                        modifier = Modifier.weight(1f),
                        panelContentOverride = { panelId ->
                            Box(Modifier.fillMaxSize().testTag("test_floater_content_$panelId")) {
                                Text(text = "Panel $panelId")
                            }
                        },
                        onDesktopFloaterFocusChanged = { focused ->
                            desktopFloaterFocused = focused
                        },
                        floaterFocusRequestNonce = floaterFocusRequestNonce,
                        onReturnFocusToViewport = { returnFocusCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Move focus into the menu bar by opening the File menu
        composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_settings").assertIsNotFocused()

        // Re-select Preferences when settings is already the top floater
        composeRule.onNodeWithTag("desktop_menu_item_file_preferences").performClick()
        composeRule.waitForIdle()

        assertEquals(0, returnFocusCount)
        assertTrue("Re-selecting already-top floater must hand focus back to that floater", desktopFloaterFocused)
        composeRule.onNodeWithTag("desktop_floater_settings").assertIsFocused()
        composeRule.onNodeWithTag("desktop_menu_header_file").assertIsNotFocused()
    }

    @Test
    fun floaterFocusRequestNonceFallsBackToViewportWhenNoFloatersVisibleAndPreservesChildInputFocus() {
        var floaterFocusRequestNonce by mutableIntStateOf(0)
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
                    floaterFocusRequestNonce = floaterFocusRequestNonce,
                    onReturnFocusToViewport = { returnFocusCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        // Minimize any remaining non-closable floaters (e.g. chat) so zero floaters are visible,
        // then verify nonce fallback to viewport focus.
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
                if (host.layoutState.value.panels[panelDef.id]?.open == true) {
                    host.minimiseLayoutPanel(panelDef.id)
                }
            }
        }
        composeRule.waitForIdle()
        returnFocusCount = 0
        floaterFocusRequestNonce++
        composeRule.waitForIdle()
        assertEquals(1, returnFocusCount)

        // With a child BasicTextField focused inside the top floater, incrementing the nonce does not steal focus
        host.unminimiseLayoutPanel("chat")
        host.floatLayoutPanel("chat", LpRect(xDp = 24, yDp = 80, widthDp = 420, heightDp = 320))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_input_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_input_chat").assertIsFocused()

        floaterFocusRequestNonce++
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_input_chat").assertIsFocused()
    }

    @Test
    fun shortClickOnOuterResizeBorderFocusesFloaterWithoutClearingFocusOrResizing() {
        val chatStartRect = LpRect(xDp = 24, yDp = 420, widthDp = 420, heightDp = 320)
        val radarStartRect = LpRect(xDp = 960, yDp = 40, widthDp = 340, heightDp = 320)
        host.floatLayoutPanel("chat", chatStartRect)
        host.floatLayoutPanel("radar", radarStartRect)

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
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                    onReturnFocusToViewport = {
                        returnFocusCount++
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertFalse("Initially no floater should hold Compose focus", desktopFloaterFocused)

        // Short primary mouse click on the outer 4dp resize rim of Chat focuses Chat without resizing or clearing focus.
        composeRule.onNodeWithTag("floater_resize_right_chat").performMouseInput {
            moveTo(centerRight - Offset(1f, 0f))
            press(MouseButton.Primary)
            release(MouseButton.Primary)
        }
        composeRule.waitForIdle()

        assertTrue("Primary click on outer resize border must focus floater", desktopFloaterFocused)
        assertEquals("Outer resize border click must not return focus to viewport", 0, returnFocusCount)
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsFocused()
        assertEquals(chatStartRect, host.layoutState.value.panels["chat"]?.floatRectDp)

        // Short touch tap on the outer 4dp resize rim of Radar transfers focus to Radar without resizing.
        composeRule.onNodeWithTag("floater_resize_right_radar").performTouchInput {
            click(centerRight - Offset(1f, 0f))
        }
        composeRule.waitForIdle()

        assertTrue("Touch tap on outer resize border must keep desktopFloaterFocused true", desktopFloaterFocused)
        assertEquals("Touch tap on outer resize border must not return focus to viewport", 0, returnFocusCount)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsFocused()
        composeRule.onNodeWithTag("desktop_floater_chat").assertIsNotFocused()
        assertEquals(radarStartRect, host.layoutState.value.panels["radar"]?.floatRectDp)

        // Secondary mouse click on Chat's outer 4dp resize rim must not steal focus or return focus to viewport.
        composeRule.onNodeWithTag("floater_resize_right_chat").performMouseInput {
            moveTo(centerRight - Offset(1f, 0f))
            press(MouseButton.Secondary)
            release(MouseButton.Secondary)
        }
        composeRule.waitForIdle()

        assertTrue("Secondary click on outer resize border must not clear floater focus", desktopFloaterFocused)
        assertEquals("Secondary click on outer resize border must not return focus to viewport", 0, returnFocusCount)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsFocused()
        assertEquals(chatStartRect, host.layoutState.value.panels["chat"]?.floatRectDp)

        // Focusing a child BasicTextField inside Chat and clicking it again keeps child text-field focus intact.
        composeRule.onNodeWithTag("floater_input_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_input_chat").assertIsFocused()

        composeRule.onNodeWithTag("floater_input_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_input_chat").assertIsFocused()
    }

    @Test
    fun minimizingLastNarrowFloaterFromOverflowMenuPreservesFocusUntilDisposalAndReturnsToViewport() {
        host.floatLayoutPanel("chat", LpRect(xDp = 24, yDp = 80, widthDp = 216, heightDp = 260))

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
                    panelContentOverride = { panelId ->
                        Box(Modifier.fillMaxSize().testTag("test_floater_content_$panelId")) {
                            Text(text = "Panel $panelId")
                        }
                    },
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                    onReturnFocusToViewport = {
                        returnFocusCount++
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_floater_content_chat").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected Chat floater to hold focus before opening overflow menu", desktopFloaterFocused)
        composeRule.onNodeWithTag("floater_overflow_chat").assertIsDisplayed()

        // Opening the compact overflow popup must keep desktopFloaterFocused = true.
        composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_menu_chat").assertIsDisplayed()
        assertTrue("Opening caption overflow menu must preserve desktopFloaterFocused", desktopFloaterFocused)
        assertEquals("Opening caption overflow menu must not return focus to viewport", 0, returnFocusCount)

        // Minimising the last visible narrow floater from the overflow menu must clear focus and return to viewport.
        composeRule.onNodeWithTag("floater_overflow_minimise_chat").performClick()
        composeRule.waitForIdle()
        assertTrue("Chat floater should be minimised", host.layoutState.value.panels["chat"]?.minimised == true)
        assertFalse("Minimising last narrow floater must clear desktopFloaterFocused", desktopFloaterFocused)
        assertTrue("Minimising last narrow floater must invoke onReturnFocusToViewport", returnFocusCount >= 1)
    }

    @Test
    fun dismissingOverflowMenuRestoresTriggerFocusAndMinimisingWithAnotherFloaterTransfersFocus() {
        host.floatLayoutPanel("radar", LpRect(xDp = 960, yDp = 40, widthDp = 340, heightDp = 320))
        host.floatLayoutPanel("chat", LpRect(xDp = 24, yDp = 80, widthDp = 216, heightDp = 260))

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
                    panelContentOverride = { panelId ->
                        Box(Modifier.fillMaxSize().testTag("test_floater_content_$panelId")) {
                            Text(text = "Panel $panelId")
                        }
                    },
                    onDesktopFloaterFocusChanged = { focused ->
                        desktopFloaterFocused = focused
                    },
                    onReturnFocusToViewport = {
                        returnFocusCount++
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_floater_content_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(desktopFloaterFocused)

        // Opening overflow menu and switching to geometry popover keeps desktopFloaterFocused true,
        // and dismissing restores focus to the overflow trigger.
        composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_menu_chat").assertIsDisplayed()
        assertTrue("Overflow menu must preserve desktopFloaterFocused", desktopFloaterFocused)

        composeRule.onNodeWithTag("floater_overflow_geometry_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_chat").assertIsDisplayed()
        assertTrue("Geometry popover must preserve desktopFloaterFocused", desktopFloaterFocused)

        composeRule.onNodeWithTag("floater_geometry_done_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_chat").assertDoesNotExist()
        assertTrue("Dismissing geometry popover must keep desktopFloaterFocused true", desktopFloaterFocused)
        composeRule.onNodeWithTag("floater_overflow_chat").assertIsFocused()
        assertEquals(0, returnFocusCount)

        // Opening overflow menu and dismissing without minimising restores focus to the overflow trigger.
        composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_menu_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_menu_chat").assertDoesNotExist()
        assertTrue("Dismissing overflow menu must keep desktopFloaterFocused true", desktopFloaterFocused)
        composeRule.onNodeWithTag("floater_overflow_chat").assertIsFocused()
        assertEquals(0, returnFocusCount)

        // Minimising narrow Chat from its overflow menu while Radar remains open transfers focus to Radar.
        composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_minimise_chat").performClick()
        composeRule.waitForIdle()

        assertTrue("Chat floater should be minimised", host.layoutState.value.panels["chat"]?.minimised == true)
        assertTrue("Focus must transfer to remaining top floater Radar", desktopFloaterFocused)
        assertEquals("Minimising with another floater open must not return focus to viewport", 0, returnFocusCount)
        composeRule.onNodeWithTag("desktop_floater_radar").assertIsFocused()
    }

    companion object {
        private const val DESKTOP_WIDTH_DP = 1440
        private const val DESKTOP_HEIGHT_DP = 900
    }
}
