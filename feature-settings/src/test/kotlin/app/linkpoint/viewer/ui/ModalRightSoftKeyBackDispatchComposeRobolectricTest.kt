package app.linkpoint.viewer.ui

import android.app.Application
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModalRightSoftKeyBackDispatchComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUpResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name -> app.resources.getIdentifier(name, "string", app.packageName) },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private val activeKeypadMode = KeypadModeState(
        hasNoTouchscreen = true,
        hasDpadNavigation = true,
        has12KeyKeyboard = true,
    )

    @Composable
    private fun KeypadTestShell(
        softKeyHost: SoftKeyHost,
        keypadMode: KeypadModeState = activeKeypadMode,
        content: @Composable () -> Unit,
    ) {
        val inputModeManager = LocalInputModeManager.current
        LaunchedEffect(keypadMode.isKeypadActive) {
            if (keypadMode.isKeypadActive) {
                inputModeManager.requestInputMode(InputMode.Keyboard)
            }
        }
        CompositionLocalProvider(
            LocalKeypadMode provides keypadMode,
            LocalSoftKeyRegistry provides softKeyHost,
        ) {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                content()
            }
        }
    }

    @Test
    fun accessibleModalOverlayHostRightSoftKeyRespectsOnBackOverrideAndNestedBackHandler() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var open by mutableStateOf(true)
        var overrideEnabled by mutableStateOf(true)
        var childBackEnabled by mutableStateOf(true)
        var overrideCount = 0
        var childBackCount = 0
        var dismissCount = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                if (open) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Signup Sheet",
                        onDismiss = {
                            dismissCount++
                            open = false
                        },
                        onBackOverride = {
                            if (overrideEnabled) {
                                overrideCount++
                                overrideEnabled = false
                                true
                            } else {
                                false
                            }
                        },
                        overlayTestTag = "modal_soft_key_override_overlay",
                        playTransitionSound = false,
                    ) { _, _ ->
                        BackHandler(enabled = childBackEnabled) {
                            childBackCount++
                            childBackEnabled = false
                        }
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .linkpointFocusable()
                                .testTag("modal_soft_key_override_target"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        val target = composeRule.onNodeWithTag("modal_soft_key_override_target")
        val _ = target.requestFocus()
        composeRule.waitForIdle()

        // First right soft key press routes through onBackOverride before child BackHandler or dismiss.
        val _ = target.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
        val _ = target.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT)))
        composeRule.waitForIdle()
        assertEquals(1, overrideCount)
        assertEquals(0, childBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Second right soft key press routes through dialogBackDispatcher to the nested BackHandler.
        val _ = target.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
        val _ = target.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT)))
        composeRule.waitForIdle()
        assertEquals(1, overrideCount)
        assertEquals(1, childBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Third right soft key press falls back to handleDismiss once back handlers are exhausted.
        val _ = target.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
        composeRule.waitForIdle()
        assertEquals(1, overrideCount)
        assertEquals(1, childBackCount)
        assertEquals(1, dismissCount)
        assertFalse(open)
    }

    @Test
    fun accessibleModalOverlayHostWithSlurlWebViewSwitchesRightSoftKeyToBackAndKeepsEscapeImmediate() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        val controller = SlurlWebViewController()
        var open by mutableStateOf(true)
        var webViewGoBackCount = 0
        var dismissCount = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                if (open) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Second Life · Splash",
                        onDismiss = {
                            dismissCount++
                            open = false
                        },
                        onBackOverride = {
                            if (controller.canGoBack) {
                                controller.goBack()
                                true
                            } else {
                                false
                            }
                        },
                        overlayTestTag = "modal_slurl_webview_overlay",
                        playTransitionSound = false,
                    ) { headerFocusRequester, _ ->
                        Box(
                            modifier = Modifier
                                .size(1.dp)
                                .linkpointFocusableHeader(headerFocusRequester)
                                .testTag("modal_slurl_webview_header"),
                        )
                        SlurlWebView(
                            url = "https://example.com/splash",
                            reloadKey = "modal-slurl-test",
                            onSlurlSelected = {},
                            controller = controller,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("modal_slurl_webview"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // Enabling WebView history elevates SlurlWebView's BackHandlerWithSoftKey to MODAL priority.
        composeRule.runOnUiThread {
            controller.onGoBack = {
                webViewGoBackCount++
                controller.canGoBack = false
            }
            controller.canGoBack = true
        }
        composeRule.waitForIdle()
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        assertEquals(SoftKeyPriority.MODAL, softKeyHost.activeEntry.value?.priority)

        // Right soft key navigates WebView history once and restores "Close" without dismissing.
        val header = composeRule.onNodeWithTag("modal_slurl_webview_header")
        val _ = header.requestFocus()
        composeRule.waitForIdle()
        val _ = header.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
        val _ = header.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT)))
        composeRule.waitForIdle()
        assertEquals(1, webViewGoBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // Next right soft key dismisses the modal once history is empty.
        val _ = header.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
        composeRule.waitForIdle()
        assertEquals(1, webViewGoBackCount)
        assertEquals(1, dismissCount)
        assertFalse(open)

        // Re-open with WebView history enabled: Escape must dismiss immediately without goBack().
        composeRule.runOnUiThread {
            open = true
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            controller.onGoBack = {
                webViewGoBackCount++
                controller.canGoBack = false
            }
            controller.canGoBack = true
        }
        composeRule.waitForIdle()
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        val reopenedHeader = composeRule.onNodeWithTag("modal_slurl_webview_header")
        val _ = reopenedHeader.requestFocus()
        composeRule.waitForIdle()
        val _ = reopenedHeader
            .performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE)))
        composeRule.waitForIdle()
        assertEquals(1, webViewGoBackCount)
        assertEquals(2, dismissCount)
        assertFalse(open)
    }

    @Test
    fun accessibleModalOverlayHostPreservesCustomSoftKeyRightAndNonDismissibleRightNull() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var mode by mutableStateOf("custom")
        var childBackEnabled by mutableStateOf(false)
        var customRightCount = 0
        var overrideCount = 0
        var childBackCount = 0
        var dismissCount = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                when (mode) {
                    "custom" -> AccessibleModalOverlayHost(
                        paneTitle = "Custom Right Modal",
                        onDismiss = { dismissCount++ },
                        softKeyRight = SoftKeyAction("Done") { customRightCount++ },
                        onBackOverride = {
                            overrideCount++
                            true
                        },
                        overlayTestTag = "custom_right_modal_overlay",
                        playTransitionSound = false,
                    ) { _, _ ->
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .linkpointFocusable()
                                .testTag("custom_right_modal_target"),
                        )
                    }

                    "non_dismissible" -> AccessibleModalOverlayHost(
                        paneTitle = "Non-Dismissible Modal",
                        onDismiss = { dismissCount++ },
                        canDismiss = false,
                        overlayTestTag = "non_dismissible_modal_overlay",
                        playTransitionSound = false,
                    ) { _, _ ->
                        BackHandlerWithSoftKey(enabled = childBackEnabled) {
                            childBackCount++
                            childBackEnabled = false
                        }
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .linkpointFocusable()
                                .testTag("non_dismissible_modal_target"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Done", softKeyHost.activeEntry.value?.right?.label)
        val customTarget = composeRule.onNodeWithTag("custom_right_modal_target")
        val _ = customTarget.requestFocus()
        composeRule.waitForIdle()
        val _ = customTarget.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
        val _ = customTarget.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT)))
        composeRule.waitForIdle()
        assertEquals(1, customRightCount)
        assertEquals(0, overrideCount)
        assertEquals(0, dismissCount)

        // Non-dismissible modal without custom softKeyRight must not show a "Close" right soft key.
        composeRule.runOnUiThread {
            mode = "non_dismissible"
        }
        composeRule.waitForIdle()
        assertNull(softKeyHost.activeEntry.value?.right)

        // Enabled child BackHandlerWithSoftKey inside a non-dismissible modal still shows "Back" and steps back.
        composeRule.runOnUiThread {
            childBackEnabled = true
        }
        composeRule.waitForIdle()
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        val nonDismissibleTarget = composeRule.onNodeWithTag("non_dismissible_modal_target")
        val _ = nonDismissibleTarget.requestFocus()
        composeRule.waitForIdle()
        val _ = nonDismissibleTarget.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
        val _ = nonDismissibleTarget.performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT)))
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(0, dismissCount)
        assertNull(softKeyHost.activeEntry.value?.right)
    }
}
