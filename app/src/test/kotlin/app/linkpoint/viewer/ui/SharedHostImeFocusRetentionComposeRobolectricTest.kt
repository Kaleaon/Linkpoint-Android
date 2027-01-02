package app.linkpoint.viewer.ui

import android.content.Intent
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BubbleChatActivity
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

/**
 * Robolectric Compose regression suite verifying that all four shared UI hosts
 * ([NonShellSoftKeyBarHost], [AccessibleModalOverlayHost], [ThemedDialog], and
 * [ThemedBottomSheet]) preserve [TextField] focus and avoid [DisposableEffect] disposals
 * across `imeVisible` `false -> true -> false` transitions while keypad mode is active.
 */
@RunWith(RobolectricTestRunner::class)
class SharedHostImeFocusRetentionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val activeKeypadMode = KeypadModeState(
        hasNoTouchscreen = true,
        hasDpadNavigation = true,
        has12KeyKeyboard = true,
    )

    @Composable
    private fun KeypadHostTestShell(
        softKeyHost: SoftKeyHost,
        content: @Composable () -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        CompositionLocalProvider(
            LocalKeypadMode provides activeKeypadMode,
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

    private fun dispatchImeInsets(
        view: View,
        imeBottomPx: Int,
        visible: Boolean = imeBottomPx > 0,
    ) {
        composeRule.runOnUiThread {
            val imeInsets = if (imeBottomPx > 0) {
                Insets.of(0, 0, 0, imeBottomPx)
            } else {
                Insets.NONE
            }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), imeInsets)
                .setVisible(WindowInsetsCompat.Type.ime(), visible)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun nonShellSoftKeyBarHostRetainsTextFieldFocusAndZeroDisposalsAcrossImeCycle() {
        assertTrue(activeKeypadMode.isKeypadActive)
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                NonShellSoftKeyBarHost {
                    hostView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("non_shell_host_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected NonShellSoftKeyBarHost view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("non_shell_host_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // false -> true
        dispatchImeInsets(view, imeBottomPx = 300)
        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("NonShellSoftKeyBarHost must not dispose content on IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloNonShell")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloNonShell", substring = true)
        val _ = input.assertIsFocused()

        // true -> false
        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("NonShellSoftKeyBarHost must not dispose content on IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @Test
    fun accessibleModalOverlayHostRetainsTextFieldFocusAndZeroDisposalsAcrossImeCycle() {
        val softKeyHost = SoftKeyHost()
        var overlayView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                AccessibleModalOverlayHost(
                    paneTitle = "Overlay IME Focus Test",
                    onDismiss = {},
                ) { headerFocusRequester, _ ->
                    overlayView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    Text(
                        text = "Overlay Header",
                        modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                    )
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("accessible_overlay_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(overlayView) { "Expected AccessibleModalOverlayHost view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("accessible_overlay_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // false -> true
        dispatchImeInsets(view, imeBottomPx = 300)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("AccessibleModalOverlayHost must not dispose content on IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloOverlay")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloOverlay", substring = true)
        val _ = input.assertIsFocused()

        // true -> false
        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("AccessibleModalOverlayHost must not dispose content on IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @Test
    fun themedDialogRetainsTextFieldFocusAndZeroDisposalsAcrossImeCycle() {
        val softKeyHost = SoftKeyHost()
        var dialogView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                ThemedDialog(
                    title = "Dialog IME Focus Test",
                    onDismissRequest = {},
                    confirmButton = {
                        ThemedButton(onClick = {}) {
                            Text("OK")
                        }
                    },
                ) {
                    dialogView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("themed_dialog_host_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(dialogView) { "Expected ThemedDialog view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("themed_dialog_host_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // false -> true
        dispatchImeInsets(view, imeBottomPx = 300)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("ThemedDialog must not dispose content on IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloDialog")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloDialog", substring = true)
        val _ = input.assertIsFocused()

        // true -> false
        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("ThemedDialog must not dispose content on IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetRetainsTextFieldFocusAndZeroDisposalsAcrossImeCycle() {
        val softKeyHost = SoftKeyHost()
        var sheetView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                ThemedBottomSheet(
                    title = "Sheet IME Focus Test",
                    onDismissRequest = {},
                ) {
                    sheetView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("themed_sheet_host_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(sheetView) { "Expected ThemedBottomSheet view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("themed_sheet_host_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // false -> true
        dispatchImeInsets(view, imeBottomPx = 300)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("ThemedBottomSheet must not dispose content on IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloSheet")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloSheet", substring = true)
        val _ = input.assertIsFocused()

        // true -> false
        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("ThemedBottomSheet must not dispose content on IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @Test
    fun nonShellSoftKeyBarHostRetainsTextFieldFocusAndZeroDisposalsAcrossFloatingImeCycle() {
        assertTrue(activeKeypadMode.isKeypadActive)
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                NonShellSoftKeyBarHost {
                    hostView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("non_shell_host_floating_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected NonShellSoftKeyBarHost view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("non_shell_host_floating_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // Floating keyboard opens: Insets.NONE with visible = true
        dispatchImeInsets(view, imeBottomPx = 0, visible = true)
        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("NonShellSoftKeyBarHost must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingNonShell")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingNonShell", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with visible = false
        dispatchImeInsets(view, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("NonShellSoftKeyBarHost must not dispose content on floating IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @Test
    fun accessibleModalOverlayHostRetainsTextFieldFocusAndZeroDisposalsAcrossFloatingImeCycle() {
        val softKeyHost = SoftKeyHost()
        var overlayView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                AccessibleModalOverlayHost(
                    paneTitle = "Overlay Floating IME Focus Test",
                    onDismiss = {},
                ) { headerFocusRequester, _ ->
                    overlayView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    Text(
                        text = "Overlay Header",
                        modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                    )
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("accessible_overlay_floating_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(overlayView) { "Expected AccessibleModalOverlayHost view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("accessible_overlay_floating_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // Floating keyboard opens: Insets.NONE with visible = true
        dispatchImeInsets(view, imeBottomPx = 0, visible = true)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("AccessibleModalOverlayHost must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingOverlay")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingOverlay", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with visible = false
        dispatchImeInsets(view, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("AccessibleModalOverlayHost must not dispose content on floating IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @Test
    fun themedDialogRetainsTextFieldFocusAndZeroDisposalsAcrossFloatingImeCycle() {
        val softKeyHost = SoftKeyHost()
        var dialogView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                ThemedDialog(
                    title = "Dialog Floating IME Focus Test",
                    onDismissRequest = {},
                    confirmButton = {
                        ThemedButton(onClick = {}) {
                            Text("OK")
                        }
                    },
                ) {
                    dialogView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("themed_dialog_host_floating_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(dialogView) { "Expected ThemedDialog view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("themed_dialog_host_floating_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // Floating keyboard opens: Insets.NONE with visible = true
        dispatchImeInsets(view, imeBottomPx = 0, visible = true)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("ThemedDialog must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingDialog")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingDialog", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with visible = false
        dispatchImeInsets(view, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("ThemedDialog must not dispose content on floating IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetRetainsTextFieldFocusAndZeroDisposalsAcrossFloatingImeCycle() {
        val softKeyHost = SoftKeyHost()
        var sheetView: View? = null
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                ThemedBottomSheet(
                    title = "Sheet Floating IME Focus Test",
                    onDismissRequest = {},
                ) {
                    sheetView = LocalView.current
                    var text by remember { mutableStateOf("") }
                    DisposableEffect(Unit) {
                        mountCount++
                        onDispose { disposeCount++ }
                    }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("themed_sheet_host_floating_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(sheetView) { "Expected ThemedBottomSheet view to be attached" }
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        val input = composeRule.onNodeWithTag("themed_sheet_host_floating_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // Floating keyboard opens: Insets.NONE with visible = true
        dispatchImeInsets(view, imeBottomPx = 0, visible = true)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("ThemedBottomSheet must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingSheet")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingSheet", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with visible = false
        dispatchImeInsets(view, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("ThemedBottomSheet must not dispose content on floating IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @Test
    fun themedDialogInheritsHostFloatingImeOnFirstFrameAndRestoresOnDismiss() {
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showDialog by mutableStateOf(false)
        var dialogDismissed = 0
        var dialogLeftInvoked = 0
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showDialog) {
                        ThemedDialog(
                            title = "Host Floating IME Dialog",
                            softKeyLeft = SoftKeyAction("Options") { dialogLeftInvoked++ },
                            onDismissRequest = {
                                dialogDismissed++
                                showDialog = false
                            },
                            confirmButton = {
                                ThemedButton(onClick = {}) {
                                    Text("OK")
                                }
                            },
                        ) {
                            var text by remember { mutableStateOf("") }
                            DisposableEffect(Unit) {
                                mountCount++
                                onDispose { disposeCount++ }
                            }
                            ThemedTextField(
                                value = text,
                                onValueChange = { text = it },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("host_ime_themed_dialog_input"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView) { "Expected host view to be attached" }
        // Floating keyboard active in host window (visible=true, bottom inset=0) before modal opens.
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        assertTrue("Host window must report floating IME visible before opening ThemedDialog", hostImeVisible)

        showDialog = true
        composeRule.waitForIdle()

        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        val input = composeRule.onNodeWithTag("host_ime_themed_dialog_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        val _ = input.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)),
        )
        composeRule.waitForIdle()
        assertEquals("Host floating IME must defer non-opt-in hardware soft-key dispatch in ThemedDialog", 0, dialogLeftInvoked)
        assertEquals(0, dialogDismissed)
        assertTrue(showDialog)

        // Dismiss host IME while dialog remains open -> ModalSoftKeyBar returns without detaching focus.
        dispatchImeInsets(host, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("ThemedDialog must not dispose content on host IME dismiss", 0, disposeCount)

        val _ = input.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dialogDismissed)
        assertFalse(showDialog)
    }

    @Test
    fun themedAlertDialogInheritsHostFloatingImeOnFirstFrameAndRestoresOnDismiss() {
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showDialog by mutableStateOf(false)
        var dialogDismissed = 0
        var alertObservedHostIme = false
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showDialog) {
                        ThemedAlertDialog(
                            onDismissRequest = {
                                dialogDismissed++
                                showDialog = false
                            },
                            title = { Text("Host Floating IME Alert") },
                            text = {
                                alertObservedHostIme = LocalHostImeVisible.current
                                var text by remember { mutableStateOf("") }
                                DisposableEffect(Unit) {
                                    mountCount++
                                    onDispose { disposeCount++ }
                                }
                                ThemedTextField(
                                    value = text,
                                    onValueChange = { text = it },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("host_ime_alert_dialog_input"),
                                )
                            },
                            confirmButton = {
                                ThemedButton(onClick = {}) {
                                    Text("Confirm")
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView) { "Expected host view to be attached" }
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        assertTrue("Host window must report floating IME visible before opening ThemedAlertDialog", hostImeVisible)

        showDialog = true
        composeRule.waitForIdle()

        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        assertTrue("ThemedAlertDialog must inherit LocalHostImeVisible == true", alertObservedHostIme)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        val input = composeRule.onNodeWithTag("host_ime_alert_dialog_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        dispatchImeInsets(host, imeBottomPx = 0, visible = false)
        assertFalse("ThemedAlertDialog must observe LocalHostImeVisible == false after host IME dismiss", alertObservedHostIme)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("ThemedAlertDialog must not dispose content on host IME dismiss", 0, disposeCount)

        val _ = input.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dialogDismissed)
        assertFalse(showDialog)
    }

    @Test
    fun accessibleModalOverlayHostInheritsHostFloatingImeOnFirstFrameAndRestoresOnDismiss() {
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showOverlay by mutableStateOf(false)
        var overlayDismissed = 0
        var overlayLeftInvoked = 0
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showOverlay) {
                        AccessibleModalOverlayHost(
                            paneTitle = "Host Floating IME Overlay",
                            softKeyLeft = SoftKeyAction("Options") { overlayLeftInvoked++ },
                            onDismiss = {
                                overlayDismissed++
                                showOverlay = false
                            },
                        ) { headerFocusRequester, _ ->
                            var text by remember { mutableStateOf("") }
                            DisposableEffect(Unit) {
                                mountCount++
                                onDispose { disposeCount++ }
                            }
                            Text(
                                text = "Overlay Header",
                                modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                            )
                            ThemedTextField(
                                value = text,
                                onValueChange = { text = it },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("host_ime_overlay_input"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView) { "Expected host view to be attached" }
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        assertTrue("Host window must report floating IME visible before opening overlay", hostImeVisible)

        showOverlay = true
        composeRule.waitForIdle()

        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        val input = composeRule.onNodeWithTag("host_ime_overlay_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        val _ = input.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)),
        )
        composeRule.waitForIdle()
        assertEquals(
            "Host floating IME must defer non-opt-in hardware soft-key dispatch in AccessibleModalOverlayHost",
            0,
            overlayLeftInvoked,
        )
        assertEquals(0, overlayDismissed)
        assertTrue(showOverlay)

        dispatchImeInsets(host, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("AccessibleModalOverlayHost must not dispose content on host IME dismiss", 0, disposeCount)

        val _ = input.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, overlayDismissed)
        assertFalse(showOverlay)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetInheritsHostFloatingImeAndPropagatesToNestedDialog() {
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showSheet by mutableStateOf(false)
        var showNestedDialog by mutableStateOf(false)
        var sheetDismissed = 0
        var nestedDialogDismissed = 0
        var nestedLeftInvoked = 0
        var sheetMountCount = 0
        var sheetDisposeCount = 0
        var sheetObservedHostIme = false
        var nestedObservedHostIme = false

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showSheet) {
                        ThemedBottomSheet(
                            title = "Host Floating IME Sheet",
                            onDismissRequest = {
                                sheetDismissed++
                                showSheet = false
                            },
                        ) {
                            sheetObservedHostIme = LocalHostImeVisible.current
                            var text by remember { mutableStateOf("") }
                            DisposableEffect(Unit) {
                                sheetMountCount++
                                onDispose { sheetDisposeCount++ }
                            }
                            ThemedTextField(
                                value = text,
                                onValueChange = { text = it },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("host_ime_sheet_input"),
                            )
                            if (showNestedDialog) {
                                ThemedDialog(
                                    title = "Nested Dialog Inside Sheet",
                                    softKeyLeft = SoftKeyAction("Options") { nestedLeftInvoked++ },
                                    onDismissRequest = {
                                        nestedDialogDismissed++
                                        showNestedDialog = false
                                    },
                                    confirmButton = {
                                        ThemedButton(onClick = {}) {
                                            Text("OK")
                                        }
                                    },
                                ) {
                                    nestedObservedHostIme = LocalHostImeVisible.current
                                    var nestedText by remember { mutableStateOf("") }
                                    ThemedTextField(
                                        value = nestedText,
                                        onValueChange = { nestedText = it },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("host_ime_nested_dialog_input"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView) { "Expected host view to be attached" }
        // Floating keyboard active in host window (visible=true, bottom inset=0) before sheet opens.
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        assertTrue("Host window must report floating IME visible before opening sheet", hostImeVisible)

        showSheet = true
        composeRule.waitForIdle()

        assertEquals(1, sheetMountCount)
        assertEquals(0, sheetDisposeCount)
        assertTrue("ThemedBottomSheet must inherit LocalHostImeVisible == true", sheetObservedHostIme)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        val sheetInput = composeRule.onNodeWithTag("host_ime_sheet_input")
        val _ = sheetInput.requestFocus()
        composeRule.waitForIdle()
        val _ = sheetInput.assertIsFocused()

        // Open nested ThemedDialog from inside ThemedBottomSheet without extra parameters.
        showNestedDialog = true
        composeRule.waitForIdle()

        assertTrue("Nested ThemedDialog must inherit LocalHostImeVisible == true", nestedObservedHostIme)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        assertEquals("Opening nested dialog must not dispose sheet content", 0, sheetDisposeCount)

        val nestedInput = composeRule.onNodeWithTag("host_ime_nested_dialog_input")
        val _ = nestedInput.requestFocus()
        composeRule.waitForIdle()
        val _ = nestedInput.assertIsFocused()

        val _ = nestedInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)),
        )
        composeRule.waitForIdle()
        assertEquals("Nested ThemedDialog must defer non-opt-in hardware soft-key dispatch while host IME is active", 0, nestedLeftInvoked)
        assertEquals(0, nestedDialogDismissed)
        assertTrue(showNestedDialog)

        // Dismiss host IME -> ModalSoftKeyBar reappears and soft-key dismisses nested dialog.
        dispatchImeInsets(host, imeBottomPx = 0, visible = false)
        assertFalse("ThemedBottomSheet must observe LocalHostImeVisible == false after host IME dismiss", sheetObservedHostIme)
        assertFalse("Nested ThemedDialog must observe LocalHostImeVisible == false after host IME dismiss", nestedObservedHostIme)
        assertEquals("Dismissing host IME must not dispose sheet content", 0, sheetDisposeCount)
        val _ = nestedInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, nestedDialogDismissed)
        assertFalse(showNestedDialog)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun adaptiveSheetFillHeightPropagatesHostFloatingImeWithoutDisposingContent() {
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showSheet by mutableStateOf(false)
        var sheetObservedHostIme = false
        var sheetObservedEffectiveIme = false
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showSheet) {
                        ThemedBottomSheet(
                            title = "Adaptive Height Floating IME Sheet",
                            onDismissRequest = { showSheet = false },
                        ) {
                            sheetObservedHostIme = LocalHostImeVisible.current
                            sheetObservedEffectiveIme = rememberEffectiveImeVisible()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptiveSheetFillHeight(bottomSheetFraction = 0.72f)
                                    .testTag("adaptive_sheet_fill_height_body"),
                            ) {
                                var text by remember { mutableStateOf("") }
                                DisposableEffect(Unit) {
                                    mountCount++
                                    onDispose { disposeCount++ }
                                }
                                ThemedTextField(
                                    value = text,
                                    onValueChange = { text = it },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("adaptive_sheet_floating_ime_input"),
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView) { "Expected host view to be attached" }
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        assertTrue("Host window must report floating IME visible before opening adaptive sheet", hostImeVisible)

        showSheet = true
        composeRule.waitForIdle()

        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        assertTrue("adaptiveSheetFillHeight sheet body must observe LocalHostImeVisible == true", sheetObservedHostIme)
        assertTrue("adaptiveSheetFillHeight sheet body must observe rememberEffectiveImeVisible() == true", sheetObservedEffectiveIme)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        val input = composeRule.onNodeWithTag("adaptive_sheet_floating_ime_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        dispatchImeInsets(host, imeBottomPx = 0, visible = false)
        assertFalse("adaptiveSheetFillHeight sheet body must observe LocalHostImeVisible == false after dismiss", sheetObservedHostIme)
        assertFalse("adaptiveSheetFillHeight sheet body must observe rememberEffectiveImeVisible() == false after dismiss", sheetObservedEffectiveIme)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("adaptiveSheetFillHeight sheet must not dispose content on host floating IME dismiss", 0, disposeCount)
        assertEquals(1, mountCount)
    }

    @Test
    fun profileExtrasDialogInheritsHostFloatingImeAndRestoresSoftKeysWithoutDisposal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val residentId = UUID.fromString("72000000-0000-4000-8000-000000000001")
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showDialog by mutableStateOf(false)
        var dialogDismissed = 0
        var hostMountCount = 0
        var hostDisposeCount = 0

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showDialog) {
                        DisposableEffect(Unit) {
                            hostMountCount++
                            onDispose { hostDisposeCount++ }
                        }
                        ProfileExtrasDialog(
                            host = app.host,
                            id = residentId,
                            name = "Floating IME Resident",
                            initialTab = ProfileTab.GROUPS,
                            onSendIm = {},
                            onDismiss = {
                                dialogDismissed++
                                showDialog = false
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView) { "Expected host view to be attached" }
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        assertTrue("Host window must report floating IME visible before opening ProfileExtrasDialog", hostImeVisible)

        showDialog = true
        composeRule.waitForIdle()

        assertEquals(1, hostMountCount)
        assertEquals(0, hostDisposeCount)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        val imButton = composeRule.onNodeWithTag("profile_im_btn")
        val _ = imButton.assertIsDisplayed()
        val _ = imButton.requestFocus()
        composeRule.waitForIdle()
        val _ = imButton.assertIsFocused()

        // Host floating IME closes -> ModalSoftKeyBar reappears without disposing dialog content or losing focus.
        dispatchImeInsets(host, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = imButton.assertIsFocused()
        assertEquals("ProfileExtrasDialog must not dispose on host floating IME dismiss", 0, hostDisposeCount)
        assertEquals(1, hostMountCount)

        // Host floating IME reopens -> ModalSoftKeyBar hides again while keeping focus and zero disposals.
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = imButton.assertIsFocused()
        assertEquals("ProfileExtrasDialog must not dispose on host floating IME reopen", 0, hostDisposeCount)
        assertEquals(1, hostMountCount)

        // Host floating IME closes again and right soft-key dismisses the dialog.
        dispatchImeInsets(host, imeBottomPx = 0, visible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = imButton.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dialogDismissed)
        assertFalse(showDialog)
    }

    @Test
    fun bubbleChatActivityKeepsImeVisibilityIndependentFromMainHostFloatingIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var hostEffectiveImeVisible = false

        composeRule.setContent {
            KeypadHostTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                hostEffectiveImeVisible = rememberEffectiveImeVisible()
                Box(Modifier.fillMaxSize())
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView) { "Expected host view to be attached" }
        dispatchImeInsets(host, imeBottomPx = 0, visible = true)
        assertTrue("Main host must report floating IME visible", hostImeVisible)
        assertTrue("Main host effective IME must be visible", hostEffectiveImeVisible)

        val peerId = UUID.fromString("73000000-0000-4000-8000-000000000001")
        val bubbleIntent = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = peerId,
            displayName = "Bubble Isolation Peer",
        ).applyToIntent(Intent(app, BubbleChatActivity::class.java))

        val controller = Robolectric.buildActivity(BubbleChatActivity::class.java, bubbleIntent).setup()
        try {
            val bubbleActivity = controller.get()
            Shadows.shadowOf(bubbleActivity.mainLooper).idle()
            composeRule.waitForIdle()

            val bubbleDecorView = bubbleActivity.window.decorView
            val bubbleInitialImeVisible = ViewCompat.getRootWindowInsets(bubbleDecorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
            assertFalse(
                "BubbleChatActivity must not inherit MainActivity host floating IME visibility",
                bubbleInitialImeVisible,
            )

            // Dismiss host floating IME, then dispatch floating IME only to BubbleChatActivity.
            dispatchImeInsets(host, imeBottomPx = 0, visible = false)
            assertFalse("Main host IME must report closed after dismiss", hostImeVisible)
            assertFalse("Main host effective IME must report closed after dismiss", hostEffectiveImeVisible)

            composeRule.runOnUiThread {
                val bubbleInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                    .setVisible(WindowInsetsCompat.Type.ime(), true)
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(bubbleDecorView, bubbleInsets)
            }
            Shadows.shadowOf(bubbleActivity.mainLooper).idle()
            composeRule.waitForIdle()

            assertFalse(
                "BubbleChatActivity floating IME dispatch must not flip MainActivity host IME visibility",
                hostImeVisible,
            )
            assertFalse(
                "BubbleChatActivity floating IME dispatch must not flip MainActivity effective IME visibility",
                hostEffectiveImeVisible,
            )
        } finally {
            val _ = controller.pause().stop().destroy()
        }
    }
}
