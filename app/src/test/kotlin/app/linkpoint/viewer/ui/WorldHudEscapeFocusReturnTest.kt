package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.cancellation.CancellationException

@RunWith(RobolectricTestRunner::class)
class WorldHudEscapeFocusReturnTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `shouldClearStandardHudFocusOnEscape returns true only when standard HUD is active and unobstructed`() {
        assertTrue(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = false,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = true,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = true,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = true,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = true,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearStandardHudFocusOnEscape(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = true,
            ),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `standard HUD chip focus drops viewport focus and unmodified Escape restores WASD movement`() {
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        var composeHudFocused by mutableStateOf(false)
        var surfaceHasViewFocus by mutableStateOf(true)
        var chipActivations = 0
        var clearFocusCalls = 0
        var viewportView: View? = null

        composeRule.setContent {
            val focusManager = LocalFocusManager.current
            val viewportHoldsFocus = resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = composeHudFocused,
                surfaceHasViewFocus = surfaceHasViewFocus,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            )
            LaunchedEffect(viewportHoldsFocus) {
                input.viewportFocused = viewportHoldsFocus
            }
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { ctx ->
                            View(ctx).apply {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                viewportView = this
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .worldHudFocusAndEscape(
                                onFocusChanged = { hasFocus ->
                                    composeHudFocused = hasFocus
                                    if (!hasFocus) {
                                        surfaceHasViewFocus = true
                                    }
                                },
                                canClearFocusOnEscape = {
                                    shouldClearStandardHudFocusOnEscape(
                                        isActive = true,
                                        isInPip = false,
                                        theaterCockpitActive = false,
                                        composeHudFocused = composeHudFocused,
                                        anyOverlayOpen = false,
                                        textInputFocused = false,
                                        imeVisible = false,
                                    )
                                },
                                onClearFocusOnEscape = {
                                    clearFocusCalls++
                                    focusManager.clearFocus()
                                    composeHudFocused = false
                                    surfaceHasViewFocus = true
                                    viewportView?.requestFocus()
                                },
                            ),
                    ) {
                        Button(
                            onClick = { chipActivations++ },
                            modifier = Modifier.testTag("standard_hud_chip"),
                        ) {
                            Text("Fly")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Standard HUD should start unfocused", composeHudFocused)
        assertTrue("Viewport should start focused for hardware WASD", input.viewportFocused)

        // Focusing a Standard HUD chip sets composeHudFocused=true and drops viewportFocused so Space/Enter activate it.
        val hudChip = composeRule.onNodeWithTag("standard_hud_chip")
        val _ = hudChip.requestFocus()
        composeRule.waitForIdle()
        val _ = hudChip.assertIsFocused()
        assertTrue("Focusing HUD chip must set composeHudFocused=true", composeHudFocused)
        assertFalse("Focusing HUD chip must drop WorldInput.viewportFocused", input.viewportFocused)
        assertFalse(
            "WorldInput.onKeyEvent must pass Space to Compose on focused HUD chip",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE)),
        )
        assertFalse(
            "WorldInput.onKeyEvent must pass Enter to Compose on focused HUD chip",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)),
        )
        assertFalse(
            "WorldInput.onKeyEvent must block W movement while HUD chip is focused",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)),
        )

        val _ = hudChip.performKeyInput { pressKey(Key.Spacebar) }
        composeRule.waitForIdle()
        assertEquals("Space must activate focused HUD chip", 1, chipActivations)

        val _ = hudChip.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals("Enter must activate focused HUD chip", 2, chipActivations)

        // Modified Escape chords must be ignored.
        val _ = hudChip.performKeyInput {
            withKeyDown(Key.ShiftLeft) { pressKey(Key.Escape) }
        }
        composeRule.waitForIdle()
        assertTrue("Shift+Escape must not clear composeHudFocused", composeHudFocused)
        assertFalse("Shift+Escape must not restore WorldInput.viewportFocused", input.viewportFocused)

        val _ = hudChip.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Escape) }
        }
        composeRule.waitForIdle()
        assertTrue("Ctrl+Escape must not clear composeHudFocused", composeHudFocused)

        val _ = hudChip.performKeyInput {
            withKeyDown(Key.AltLeft) { pressKey(Key.Escape) }
        }
        composeRule.waitForIdle()
        assertTrue("Alt+Escape must not clear composeHudFocused", composeHudFocused)
        assertEquals("Modified Escape chords must not trigger clearFocus", 0, clearFocusCalls)

        // Unmodified Escape clears Compose focus and restores hardware WASD movement.
        val _ = hudChip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals("Unmodified Escape must invoke clearFocus once", 1, clearFocusCalls)
        val _ = hudChip.assertIsNotFocused()
        assertTrue("Viewport surface view must receive focus after Escape", viewportView?.hasFocus() == true)
        assertFalse("Unmodified Escape must clear composeHudFocused", composeHudFocused)
        assertTrue("Unmodified Escape must restore WorldInput.viewportFocused", input.viewportFocused)
        assertTrue(
            "Hardware W key must resume through WorldInput after Escape",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)),
        )
        assertTrue("Hardware W key must drive forward axis after Escape", input.axes.value.moveForward > 0.5f)
        val _ = input.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_W))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `standard HUD Escape respects overlay, text input, IME, PiP, inactive, and child-consumed guards`() {
        var isActive by mutableStateOf(true)
        var isInPip by mutableStateOf(false)
        var anyOverlayOpen by mutableStateOf(false)
        var textInputFocused by mutableStateOf(false)
        var imeVisible by mutableStateOf(false)
        var childConsumesEscape by mutableStateOf(false)
        var childEscapeCount = 0
        var clearFocusCalls = 0
        var composeHudFocused by mutableStateOf(false)

        composeRule.setContent {
            val focusManager = LocalFocusManager.current
            MaterialTheme {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .worldHudFocusAndEscape(
                            onFocusChanged = { composeHudFocused = it },
                            canClearFocusOnEscape = {
                                shouldClearStandardHudFocusOnEscape(
                                    isActive = isActive,
                                    isInPip = isInPip,
                                    theaterCockpitActive = false,
                                    composeHudFocused = composeHudFocused,
                                    anyOverlayOpen = anyOverlayOpen,
                                    textInputFocused = textInputFocused,
                                    imeVisible = imeVisible,
                                )
                            },
                            onClearFocusOnEscape = {
                                clearFocusCalls++
                                focusManager.clearFocus()
                                composeHudFocused = false
                            },
                        ),
                ) {
                    Button(
                        onClick = {},
                        modifier = Modifier
                            .testTag("guarded_hud_chip")
                            .onKeyEvent { event ->
                                if (childConsumesEscape &&
                                    event.type == KeyEventType.KeyDown &&
                                    event.key == Key.Escape
                                ) {
                                    childEscapeCount++
                                    true
                                } else {
                                    false
                                }
                            },
                    ) {
                        Text("Guarded")
                    }
                }
            }
        }

        val chip = composeRule.onNodeWithTag("guarded_hud_chip")
        val _ = chip.requestFocus()
        composeRule.waitForIdle()
        assertTrue(composeHudFocused)

        // Child control consuming Escape in bubble-up order prevents HUD container from clearing focus.
        childConsumesEscape = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals("Child must receive Escape first", 1, childEscapeCount)
        assertEquals("Container must not clear focus when child consumes Escape", 0, clearFocusCalls)
        assertTrue(composeHudFocused)
        childConsumesEscape = false

        // Guarded states must prevent Escape from clearing focus.
        anyOverlayOpen = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        anyOverlayOpen = false

        textInputFocused = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        textInputFocused = false

        imeVisible = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        imeVisible = false

        isInPip = true
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        isInPip = false

        isActive = false
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, clearFocusCalls)
        isActive = true

        // Once all guards are clear, Escape clears focus.
        composeRule.waitForIdle()
        val _ = chip.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, clearFocusCalls)
        assertFalse(composeHudFocused)
    }

    @Test
    fun `keypad escape focus release predicates gate WorldScreen and PlanetScreen transitions`() {
        assertTrue(
            shouldReleaseViewportFocusToHud(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldReleaseViewportFocusToHud(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldReleaseViewportFocusToHud(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                composeHudFocused = false,
                anyOverlayOpen = true,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertTrue(
            shouldReleaseViewportFocusOnBack(
                isActive = true,
                isInPip = false,
                isTouchMode = false,
                theaterCockpitActive = false,
                viewportHoldsFocus = true,
                composeHudFocused = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            "Touch mode must not hijack Back to toggle HUD focus",
            shouldReleaseViewportFocusOnBack(
                isActive = true,
                isInPip = false,
                isTouchMode = true,
                theaterCockpitActive = false,
                viewportHoldsFocus = true,
                composeHudFocused = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            "Back must fall through after HUD already has focus",
            shouldReleaseViewportFocusOnBack(
                isActive = true,
                isInPip = false,
                isTouchMode = false,
                theaterCockpitActive = false,
                viewportHoldsFocus = false,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertTrue(
            shouldReleasePlanetViewportFocusOnBack(
                isTouchMode = false,
                hudControlFocused = false,
                showLeaveConfirm = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            shouldReleasePlanetViewportFocusOnBack(
                isTouchMode = true,
                hudControlFocused = false,
                showLeaveConfirm = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            shouldReleasePlanetViewportFocusOnBack(
                isTouchMode = false,
                hudControlFocused = true,
                showLeaveConfirm = false,
                textInputFocused = false,
            ),
        )
    }

    @Test
    fun `invokePlanetBackAction releases viewport focus in non-touch move mode before requesting leave confirm`() {
        var releaseCount = 0
        var leaveConfirmCount = 0

        invokePlanetBackAction(
            isTouchMode = false,
            hudControlFocused = false,
            showLeaveConfirm = false,
            textInputFocused = false,
            onReleaseViewportFocusToHud = { releaseCount++ },
            onRequestLeaveConfirm = { leaveConfirmCount++ },
        )
        assertEquals(1, releaseCount)
        assertEquals(0, leaveConfirmCount)

        invokePlanetBackAction(
            isTouchMode = false,
            hudControlFocused = true,
            showLeaveConfirm = false,
            textInputFocused = false,
            onReleaseViewportFocusToHud = { releaseCount++ },
            onRequestLeaveConfirm = { leaveConfirmCount++ },
        )
        assertEquals(1, releaseCount)
        assertEquals(1, leaveConfirmCount)

        invokePlanetBackAction(
            isTouchMode = true,
            hudControlFocused = false,
            showLeaveConfirm = false,
            textInputFocused = false,
            onReleaseViewportFocusToHud = { releaseCount++ },
            onRequestLeaveConfirm = { leaveConfirmCount++ },
        )
        assertEquals(1, releaseCount)
        assertEquals(2, leaveConfirmCount)
    }

    @Test
    fun `planet right soft key releases viewport focus in non-touch move mode then opens leave confirm`() {
        val softKeyHost = SoftKeyHost()
        var isTouchMode by mutableStateOf(false)
        var isInPip by mutableStateOf(false)
        var hudControlFocused by mutableStateOf(false)
        var showLeaveConfirm by mutableStateOf(false)
        var textInputFocused by mutableStateOf(false)
        var releaseCount = 0
        var leaveConfirmCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                    RegisterPlanetSoftKeys(
                        isTouchMode = isTouchMode,
                        isInPip = isInPip,
                        hudControlFocused = hudControlFocused,
                        showLeaveConfirm = showLeaveConfirm,
                        textInputFocused = textInputFocused,
                        onRequestViewportFocus = { hudControlFocused = false },
                        onReleaseViewportFocusToHud = {
                            releaseCount++
                            hudControlFocused = true
                        },
                        onRequestLeaveConfirm = {
                            leaveConfirmCount++
                            showLeaveConfirm = true
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Non-touch Move mode: 1st right soft key releases focus to HUD instead of opening leave confirm.
        assertEquals("HUD", softKeyHost.activeEntry.value?.left?.label)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertTrue(hudControlFocused)
        assertFalse(showLeaveConfirm)
        assertEquals(1, releaseCount)
        assertEquals(0, leaveConfirmCount)
        assertEquals("Move", softKeyHost.activeEntry.value?.left?.label)

        // Non-touch HUD mode: 2nd right soft key opens leave confirm and disables Planet soft keys.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertTrue(showLeaveConfirm)
        assertEquals(1, releaseCount)
        assertEquals(1, leaveConfirmCount)
        assertEquals(null, softKeyHost.activeEntry.value)

        // Dismiss leave confirm and switch to touch mode: right soft key opens leave confirm directly.
        composeRule.runOnIdle {
            showLeaveConfirm = false
            hudControlFocused = false
            isTouchMode = true
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertFalse(hudControlFocused)
        assertTrue(showLeaveConfirm)
        assertEquals(1, releaseCount)
        assertEquals(2, leaveConfirmCount)

        // PiP or focused text input disables Planet soft keys.
        composeRule.runOnIdle {
            showLeaveConfirm = false
            isInPip = true
        }
        composeRule.waitForIdle()
        assertEquals(null, softKeyHost.activeEntry.value)

        composeRule.runOnIdle {
            isInPip = false
            textInputFocused = true
        }
        composeRule.waitForIdle()
        assertEquals(null, softKeyHost.activeEntry.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `non-touch D-pad flow toggles focus between viewport and HUD via Menu SoftKeys and Back`() {
        val backOwner = object : OnBackPressedDispatcherOwner {
            private val registry = LifecycleRegistry(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
            override val lifecycle: Lifecycle
                get() = registry
            override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
        }
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        var composeHudFocused by mutableStateOf(false)
        var surfaceHasViewFocus by mutableStateOf(true)
        var viewportView: View? = null
        var systemBackFallbackCount = 0

        composeRule.setContent {
            val focusManager = LocalFocusManager.current
            val primaryHudFocusRequester = remember { FocusRequester() }
            val viewportHoldsFocus = resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = composeHudFocused,
                surfaceHasViewFocus = surfaceHasViewFocus,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            )

            fun releaseToHud() {
                input.clearHeld()
                composeHudFocused = true
                surfaceHasViewFocus = false
                input.viewportFocused = false
                primaryHudFocusRequester.requestFocus()
            }

            fun restoreViewport() {
                focusManager.clearFocus()
                composeHudFocused = false
                surfaceHasViewFocus = true
                input.viewportFocused = true
                viewportView?.requestFocus()
            }

            LaunchedEffect(viewportHoldsFocus) {
                input.viewportFocused = viewportHoldsFocus
            }
            LaunchedEffect(input) {
                input.viewportFocusEscapeRequests.collect {
                    if (!composeHudFocused) {
                        releaseToHud()
                    }
                }
            }

            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides backOwner) {
                // Fallback outer handler to verify system back fallthrough once HUD has focus.
                PredictiveBackHandler(enabled = true) { progressFlow ->
                    try {
                        progressFlow.collect { }
                        systemBackFallbackCount++
                    } catch (e: CancellationException) {
                        throw e
                    }
                }
                val releaseOnBack = shouldReleaseViewportFocusOnBack(
                    isActive = true,
                    isInPip = false,
                    isTouchMode = false,
                    theaterCockpitActive = false,
                    viewportHoldsFocus = viewportHoldsFocus,
                    composeHudFocused = composeHudFocused,
                    anyOverlayOpen = false,
                    textInputFocused = false,
                    imeVisible = false,
                )
                PredictiveBackHandler(enabled = releaseOnBack) { progressFlow ->
                    try {
                        progressFlow.collect { }
                        releaseToHud()
                    } catch (e: CancellationException) {
                        throw e
                    }
                }
                LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                    Box(Modifier.fillMaxSize()) {
                        AndroidView(
                            factory = { ctx ->
                                View(ctx).apply {
                                    isFocusable = true
                                    isFocusableInTouchMode = true
                                    viewportView = this
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .worldHudFocusAndEscape(
                                    onFocusChanged = { hasFocus ->
                                        composeHudFocused = hasFocus
                                        if (!hasFocus) {
                                            surfaceHasViewFocus = true
                                        }
                                    },
                                    canClearFocusOnEscape = {
                                        shouldClearStandardHudFocusOnEscape(
                                            isActive = true,
                                            isInPip = false,
                                            theaterCockpitActive = false,
                                            composeHudFocused = composeHudFocused,
                                            anyOverlayOpen = false,
                                            textInputFocused = false,
                                            imeVisible = false,
                                        )
                                    },
                                    onClearFocusOnEscape = { restoreViewport() },
                                ),
                        ) {
                            Column {
                                ViewportFocusModeHintPill(
                                    hudFocused = composeHudFocused,
                                    modifier = Modifier.testTag("world_viewport_focus_mode_hint"),
                                )
                                Button(
                                    onClick = {},
                                    modifier = Modifier
                                        .focusRequester(primaryHudFocusRequester)
                                        .testTag("hud_primary_btn"),
                                ) {
                                    Text("Quick")
                                }
                                Button(
                                    onClick = {},
                                    modifier = Modifier.testTag("hud_secondary_btn"),
                                ) {
                                    Text("Tools")
                                }
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(input.viewportFocused)
        val _ = composeRule.onNodeWithTag("world_viewport_focus_mode_hint")
            .assertIsDisplayed()
            .assertTextContains("Move mode", substring = true)

        // Start walking forward with D-pad Up, then press Menu to escape viewport to HUD.
        assertTrue(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP)))
        assertTrue(input.axes.value.moveForward > 0.5f)
        assertFalse(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU)))
        composeRule.waitForIdle()

        assertEquals("Held forward axis must be cleared on viewport escape", 0f, input.axes.value.moveForward, 1e-4f)
        assertFalse("viewportFocused must drop when HUD takes focus", input.viewportFocused)
        assertTrue(composeHudFocused)
        val _ = composeRule.onNodeWithTag("hud_primary_btn").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_viewport_focus_mode_hint")
            .assertTextContains("HUD mode", substring = true)

        // While HUD has focus, D-pad arrows do not move avatar and instead traverse HUD buttons.
        assertFalse(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)))
        assertEquals(0f, input.axes.value.moveForward, 1e-4f)
        val _ = composeRule.onNodeWithTag("hud_primary_btn").performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hud_secondary_btn").assertIsFocused()

        // Pressing Menu, SoftLeft, SoftRight, Escape, ButtonB, or ButtonStart from the HUD restores viewport focus.
        for (returnKey in listOf(Key.Menu, Key.SoftLeft, Key.SoftRight, Key.Escape, Key.ButtonB, Key.ButtonStart)) {
            val _ = composeRule.onNodeWithTag("hud_secondary_btn").performKeyInput { pressKey(returnKey) }
            composeRule.waitForIdle()
            assertFalse("Key $returnKey must return focus to viewport", composeHudFocused)
            assertTrue("Key $returnKey must restore viewportFocused", input.viewportFocused)
            assertTrue(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP)))
            assertTrue(input.axes.value.moveForward > 0.5f)
            val _ = input.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))

            // Re-enter HUD via SoftLeft or Back for the next iteration.
            if (returnKey == Key.Menu) {
                assertFalse(input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)))
            } else {
                composeRule.runOnUiThread { backOwner.onBackPressedDispatcher.onBackPressed() }
            }
            composeRule.waitForIdle()
            assertTrue(composeHudFocused)
            assertFalse(input.viewportFocused)
            val _ = composeRule.onNodeWithTag("hud_primary_btn").performKeyInput { pressKey(Key.DirectionDown) }
            composeRule.waitForIdle()
        }

        // Hardware Key.Back must NOT be swallowed by worldHudFocusAndEscape (so docked sheets and system Back work).
        val _ = composeRule.onNodeWithTag("hud_secondary_btn").performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertTrue("Key.Back must not clear composeHudFocused inside worldHudFocusAndEscape", composeHudFocused)
        assertFalse("Key.Back must not hijack viewport focus from HUD or docked sheets", input.viewportFocused)

        // With HUD already focused, system Back falls through to the outer navigation handler.
        assertEquals(0, systemBackFallbackCount)
        composeRule.runOnUiThread { backOwner.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals("System Back must fall through after HUD already has focus", 1, systemBackFallbackCount)
    }

    @Test
    fun `shouldShowViewportFocusModeHintPill hides in touch, zen, overlay, and active top banner states`() {
        assertTrue(
            shouldShowViewportFocusModeHintPill(
                isTouchMode = false,
                zenMode = false,
                anyOverlayOpen = false,
                activeTopBanner = null,
            ),
        )
        assertFalse(
            shouldShowViewportFocusModeHintPill(
                isTouchMode = true,
                zenMode = false,
                anyOverlayOpen = false,
                activeTopBanner = null,
            ),
        )
        assertFalse(
            shouldShowViewportFocusModeHintPill(
                isTouchMode = false,
                zenMode = true,
                anyOverlayOpen = false,
                activeTopBanner = null,
            ),
        )
        assertFalse(
            shouldShowViewportFocusModeHintPill(
                isTouchMode = false,
                zenMode = false,
                anyOverlayOpen = true,
                activeTopBanner = null,
            ),
        )
        assertFalse(
            shouldShowViewportFocusModeHintPill(
                isTouchMode = false,
                zenMode = false,
                anyOverlayOpen = false,
                activeTopBanner = TopCenterBannerKind.CAPTURE_STATUS,
            ),
        )
        assertFalse(
            shouldShowViewportFocusModeHintPill(
                isTouchMode = false,
                zenMode = false,
                anyOverlayOpen = false,
                activeTopBanner = TopCenterBannerKind.AUTOPILOT,
            ),
        )
        assertFalse(
            shouldShowViewportFocusModeHintPill(
                isTouchMode = false,
                zenMode = false,
                anyOverlayOpen = false,
                activeTopBanner = TopCenterBannerKind.CAMERA_RESET,
            ),
        )
    }

    @Test
    fun `focus mode hint pill hides when top banner is active, reappears on clear, and uses single top clearance`() {
        val hudTopClearance = 76.dp
        var activeTopBanner by mutableStateOf<TopCenterBannerKind?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                Box(modifier = Modifier.size(800.dp, 360.dp)) {
                    WorldViewportFocusModeHintSlot(
                        isTouchMode = false,
                        zenMode = false,
                        anyOverlayOpen = false,
                        activeTopBanner = activeTopBanner,
                        hudFocused = false,
                        hudTopClearance = hudTopClearance,
                    )
                }
            }
        }

        val initialBounds = composeRule.onNodeWithTag("world_viewport_focus_mode_hint")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals((hudTopClearance + 6.dp).value, initialBounds.top.value, 0.5f)

        composeRule.runOnIdle { activeTopBanner = TopCenterBannerKind.CAPTURE_STATUS }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_viewport_focus_mode_hint").assertDoesNotExist()

        composeRule.runOnIdle { activeTopBanner = TopCenterBannerKind.AUTOPILOT }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_viewport_focus_mode_hint").assertDoesNotExist()

        composeRule.runOnIdle { activeTopBanner = null }
        composeRule.waitForIdle()
        val restoredBounds = composeRule.onNodeWithTag("world_viewport_focus_mode_hint")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals((hudTopClearance + 6.dp).value, restoredBounds.top.value, 0.5f)
    }
}
