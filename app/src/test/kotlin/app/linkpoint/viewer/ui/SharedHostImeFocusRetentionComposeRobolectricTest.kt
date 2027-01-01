package app.linkpoint.viewer.ui

import android.view.View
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
        imeVisible: Boolean = imeBottomPx > 0,
    ) {
        composeRule.runOnUiThread {
            val imeInsets = if (imeBottomPx > 0) {
                Insets.of(0, 0, 0, imeBottomPx)
            } else {
                Insets.NONE
            }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), imeInsets)
                .setVisible(WindowInsetsCompat.Type.ime(), imeVisible)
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

        // Floating keyboard opens: Insets.NONE with imeVisible = true
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = true)
        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("NonShellSoftKeyBarHost must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingNonShell")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingNonShell", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with imeVisible = false
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = false)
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

        // Floating keyboard opens: Insets.NONE with imeVisible = true
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = true)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("AccessibleModalOverlayHost must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingOverlay")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingOverlay", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with imeVisible = false
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = false)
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

        // Floating keyboard opens: Insets.NONE with imeVisible = true
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = true)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("ThemedDialog must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingDialog")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingDialog", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with imeVisible = false
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = false)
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

        // Floating keyboard opens: Insets.NONE with imeVisible = true
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = true)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals("ThemedBottomSheet must not dispose content on floating IME open", 0, disposeCount)
        assertEquals(1, mountCount)

        input.performTextInput("HelloFloatingSheet")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloFloatingSheet", substring = true)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with imeVisible = false
        dispatchImeInsets(view, imeBottomPx = 0, imeVisible = false)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals("ThemedBottomSheet must not dispose content on floating IME close", 0, disposeCount)
        assertEquals(1, mountCount)
    }
}
