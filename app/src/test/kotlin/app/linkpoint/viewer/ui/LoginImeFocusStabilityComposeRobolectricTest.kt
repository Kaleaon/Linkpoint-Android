package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurHost
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class LoginImeFocusStabilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val emulatorTouchDpadMode = detectKeypadHardware(
        touchscreen = Configuration.TOUCHSCREEN_FINGER,
        navigation = Configuration.NAVIGATION_DPAD,
        keyboard = Configuration.KEYBOARD_NOKEYS,
    )

    private val activeKeypadMode = detectKeypadHardware(
        touchscreen = Configuration.TOUCHSCREEN_FINGER,
        navigation = Configuration.NAVIGATION_DPAD,
        keyboard = Configuration.KEYBOARD_NOKEYS,
        developerOverride = KeypadModeOverride.FORCE_ON,
    )

    @Composable
    private fun EmulatorTestShell(
        softKeyHost: SoftKeyHost,
        keypadMode: KeypadModeState = activeKeypadMode,
        content: @Composable () -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        CompositionLocalProvider(
            LocalKeypadMode provides keypadMode,
            LocalSoftKeyRegistry provides softKeyHost,
            LocalWorldInputController provides app.host.worldInput,
        ) {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                content()
            }
        }
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        composeRule.runOnUiThread {
            val imeInsets = if (imeBottomPx > 0) {
                Insets.of(0, 0, 0, imeBottomPx)
            } else {
                Insets.NONE
            }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), imeInsets)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun nonShellSoftKeyBarHostWithEmulatorDpadPreservesLoginFieldFocusAndTypingAcrossImeTransitions() {
        assertFalse(
            "Touchscreen emulator with hw.dPad=yes and no 12-key keypad must not auto-activate keypad mode",
            emulatorTouchDpadMode.isKeypadActive,
        )
        assertTrue(
            "Expected FORCE_ON override to activate keypad mode for IME stability verification",
            activeKeypadMode.isKeypadActive,
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            EmulatorTestShell(softKeyHost = softKeyHost) {
                NonShellSoftKeyBarHost {
                    hostView = LocalView.current
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    LiquidGlassBackdropBlurHost(modifier = Modifier.fillMaxSize()) {
                        LoginScreen(app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected Compose host view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()

        // Focus username field and open software IME: soft key bar hides without detaching LoginScreen.
        val nameNode = composeRule.onNodeWithTag("login_name_input")
        val _ = nameNode.requestFocus()
        composeRule.waitForIdle()
        val _ = nameNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 300)
        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        val _ = nameNode.assertIsFocused()
        assertEquals("NonShellSoftKeyBarHost must not dispose content when IME opens", 0, disposeCount)
        assertEquals(1, mountCount)

        nameNode.performTextInput("EmulatorTester")
        composeRule.waitForIdle()
        val _ = nameNode.assertTextContains("EmulatorTester", substring = true)
        val _ = nameNode.assertIsFocused()

        // Close IME and re-open IME: focus and composition identity remain intact.
        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = nameNode.assertIsFocused()
        assertEquals(0, disposeCount)

        // Focus password field and toggle IME open -> type -> close.
        val passwordNode = composeRule.onNodeWithTag("login_password_input")
        val _ = passwordNode.requestFocus()
        composeRule.waitForIdle()
        val _ = passwordNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 300)
        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        val _ = passwordNode.assertIsFocused()
        assertEquals(0, disposeCount)

        passwordNode.performTextInput("hunter2")
        composeRule.waitForIdle()
        val _ = passwordNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = passwordNode.assertIsFocused()
        assertEquals(0, disposeCount)
    }

    @Test
    fun accessibleModalOverlayHostWithKeypadActivePreservesTextFieldFocusAcrossImeTransitions() {
        val softKeyHost = SoftKeyHost()
        var overlayView: View? = null
        var disposeCount = 0

        composeRule.setContent {
            EmulatorTestShell(softKeyHost = softKeyHost) {
                AccessibleModalOverlayHost(
                    paneTitle = "Modal Input",
                    onDismiss = {},
                ) { headerFocusRequester, _ ->
                    overlayView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        onDispose { disposeCount++ }
                    }
                    Text(
                        text = "Header",
                        modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                    )
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("overlay_text_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(overlayView) { "Expected modal overlay view to be attached" }
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val inputNode = composeRule.onNodeWithTag("overlay_text_input")
        val _ = inputNode.requestFocus()
        composeRule.waitForIdle()
        val _ = inputNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 280)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = inputNode.assertIsFocused()
        assertEquals("AccessibleModalOverlayHost must not dispose content when IME opens", 0, disposeCount)

        inputNode.performTextInput("OverlayValue")
        composeRule.waitForIdle()
        val _ = inputNode.assertTextContains("OverlayValue", substring = true)
        val _ = inputNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = inputNode.assertIsFocused()
        assertEquals(0, disposeCount)
    }

    @Test
    fun themedModalDialogWithKeypadActivePreservesTextFieldFocusAcrossImeTransitions() {
        val softKeyHost = SoftKeyHost()
        var dialogView: View? = null
        var disposeCount = 0

        composeRule.setContent {
            EmulatorTestShell(softKeyHost = softKeyHost) {
                ThemedModalDialog(
                    onDismissRequest = {},
                    paneTitle = "Modal Dialog Input",
                ) { _ ->
                    dialogView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("modal_dialog_text_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(dialogView) { "Expected modal dialog view to be attached" }
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val inputNode = composeRule.onNodeWithTag("modal_dialog_text_input")
        val _ = inputNode.requestFocus()
        composeRule.waitForIdle()
        val _ = inputNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 280)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = inputNode.assertIsFocused()
        assertEquals("ThemedModalDialog must not dispose content when IME opens", 0, disposeCount)

        inputNode.performTextInput("DialogValue")
        composeRule.waitForIdle()
        val _ = inputNode.assertTextContains("DialogValue", substring = true)
        val _ = inputNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = inputNode.assertIsFocused()
        assertEquals(0, disposeCount)
    }

    @Test
    fun themedDialogPreservesTextFieldFocusWhenImeCrossesCompactUnpinThreshold() {
        RuntimeEnvironment.setQualifiers("w411dp-h560dp")
        val softKeyHost = SoftKeyHost()
        var dialogView: View? = null
        var disposeCount = 0

        composeRule.setContent {
            EmulatorTestShell(softKeyHost = softKeyHost) {
                ThemedDialog(
                    title = "Add Custom Grid",
                    onDismissRequest = {},
                    maxHeight = 460.dp,
                    confirmButton = {
                        ThemedButton(onClick = {}) {
                            Text("Save")
                        }
                    },
                ) {
                    dialogView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("themed_dialog_text_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(dialogView) { "Expected dialog view to be attached" }
        val inputNode = composeRule.onNodeWithTag("themed_dialog_text_input")
        val _ = inputNode.requestFocus()
        composeRule.waitForIdle()
        val _ = inputNode.assertIsFocused()

        // Large IME inset shrinks dialog height below minBodyHeightPx, toggling shouldUnpinChrome.
        val imePx = (320 * view.resources.displayMetrics.density).toInt()
        dispatchImeInsets(view, imeBottomPx = imePx)
        val _ = inputNode.assertIsFocused()
        assertEquals("ThemedDialog must not dispose content when shouldUnpinChrome toggles", 0, disposeCount)

        inputNode.performTextInput("https://grid.example.com")
        composeRule.waitForIdle()
        val _ = inputNode.assertTextContains("https://grid.example.com", substring = true)
        val _ = inputNode.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = inputNode.assertIsFocused()
        assertEquals(0, disposeCount)
    }

    @Test
    fun resolveStableLoginWindowHeightDpPreventsCompactHeightFlipWhileImeIsVisible() {
        val stableWhileImeOpen = resolveStableLoginWindowHeightDp(
            liveWindowHeightDp = 280f,
            preImeWindowHeightDp = 520f,
            imeVisible = true,
        )
        assertEquals(520f, stableWhileImeOpen, 0.01f)
        val wideClass = classifyLinkpointWindowClass(
            widthDp = 900f,
            heightDp = stableWhileImeOpen,
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, wideClass.splitMode)
        assertTrue(wideClass.allowLoginSplit)

        // When IME is hidden, live height is used directly.
        val liveWhenImeClosed = resolveStableLoginWindowHeightDp(
            liveWindowHeightDp = 411f,
            preImeWindowHeightDp = 520f,
            imeVisible = false,
        )
        assertEquals(411f, liveWhenImeClosed, 0.01f)
        val compactClass = classifyLinkpointWindowClass(
            widthDp = 900f,
            heightDp = liveWhenImeClosed,
        )
        assertEquals(SplitCockpitMode.NONE, compactClass.splitMode)
    }

    @Test
    fun loginResponsiveLayoutOnWideViewportPreservesWideSplitAndFocusWhenImeOpens() {
        RuntimeEnvironment.setQualifiers("w900dp-h520dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null

        composeRule.setContent {
            EmulatorTestShell(softKeyHost = softKeyHost) {
                NonShellSoftKeyBarHost {
                    hostView = LocalView.current
                    LoginScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected wide login host view to be attached" }
        val _ = composeRule.onNodeWithTag("login_wide_content").assertIsDisplayed()

        val nameNode = composeRule.onNodeWithTag("login_name_input")
        val _ = nameNode.requestFocus()
        composeRule.waitForIdle()
        val _ = nameNode.assertIsFocused()

        val imePx = (260 * view.resources.displayMetrics.density).toInt()
        dispatchImeInsets(view, imeBottomPx = imePx)
        val _ = composeRule.onNodeWithTag("login_wide_content").assertIsDisplayed()
        val _ = nameNode.assertIsFocused()

        nameNode.performTextInput("WideScreenUser")
        composeRule.waitForIdle()
        val _ = nameNode.assertTextContains("WideScreenUser", substring = true)
        val _ = nameNode.assertIsFocused()
    }

    @Test
    fun loginStartupOverlayShrinksHostedContentByImeInset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null

        composeRule.setContent {
            EmulatorTestShell(
                softKeyHost = softKeyHost,
                keypadMode = emulatorTouchDpadMode,
            ) {
                hostView = LocalView.current
                LoginStartupOverlay(
                    host = app.host,
                    startupOverlay = StartupOverlay.MCP_AGENT,
                    gridKey = "secondlife",
                    name = "Test Resident",
                    onBack = {},
                    onNavigateOverlay = {},
                    onOpenDiagnosticsFromDev = {},
                    onOpenMcpFromDev = {},
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected LoginStartupOverlay host view to be attached" }
        val density = view.resources.displayMetrics.density
        val imeBottomPx = 280
        val navBarBottomPx = 64
        val imeBottomDp = (imeBottomPx / density).dp
        val toleranceDp = 1.dp

        val listNode = composeRule.onNodeWithTag("mcp_control_center_list")
        val _ = listNode.assertIsDisplayed()
        val baselineBounds = listNode.getUnclippedBoundsInRoot()

        dispatchImeInsets(view, imeBottomPx = imeBottomPx)
        val imeBounds = listNode.getUnclippedBoundsInRoot()
        val imeBottomRise = baselineBounds.bottom - imeBounds.bottom
        val imeHeightShrink = baselineBounds.height - imeBounds.height
        assertTrue(
            "Expected hosted overlay bottom to rise by $imeBottomDp under IME insets, got $imeBottomRise",
            abs((imeBottomRise - imeBottomDp).value) <= toleranceDp.value,
        )
        assertTrue(
            "Expected hosted overlay height to shrink by $imeBottomDp under IME insets, got $imeHeightShrink",
            abs((imeHeightShrink - imeBottomDp).value) <= toleranceDp.value,
        )

        // System nav bar insets consumed by safeAreaChromePadding() must not double-count with IME.
        composeRule.runOnUiThread {
            val combinedInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBarBottomPx))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, combinedInsets)
        }
        composeRule.waitForIdle()

        val combinedBounds = listNode.getUnclippedBoundsInRoot()
        val combinedBottomRise = baselineBounds.bottom - combinedBounds.bottom
        assertTrue(
            "Expected navBar + IME insets not to double-count bottom padding (expected $imeBottomDp, got $combinedBottomRise)",
            abs((combinedBottomRise - imeBottomDp).value) <= toleranceDp.value,
        )

        dispatchImeInsets(view, imeBottomPx = 0)
        val restoredBounds = listNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected hosted overlay bottom to return to baseline when IME closes (baseline=${baselineBounds.bottom}, restored=${restoredBounds.bottom})",
            abs((restoredBounds.bottom - baselineBounds.bottom).value) <= toleranceDp.value,
        )
    }
}
