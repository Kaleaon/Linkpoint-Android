package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedPopup
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

@RunWith(RobolectricTestRunner::class)
class ImeVisibilityComposeRobolectricTest {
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
    private fun KeypadTestShell(
        softKeyHost: SoftKeyHost,
        keypadMode: KeypadModeState = activeKeypadMode,
        content: @Composable () -> Unit,
    ) {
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

    private fun dispatchImeInsets(
        view: View,
        visible: Boolean,
        bottomPx: Int,
    ) {
        composeRule.runOnUiThread {
            val imeInsets = if (bottomPx > 0) Insets.of(0, 0, 0, bottomPx) else Insets.NONE
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), imeInsets)
                .setVisible(WindowInsetsCompat.Type.ime(), visible)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun rememberImeVisibleDetectsFloatingKeyboardWithZeroBottomInsetAndDockedKeyboard() {
        var hostView: View? = null
        var imeVisible = false
        var imeBottomPx = -1

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            imeVisible = rememberImeVisible()
            imeBottomPx = WindowInsets.ime.getBottom(density)
            Box(Modifier.fillMaxSize())
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        assertFalse("Expected IME hidden initially", imeVisible)
        assertEquals(0, imeBottomPx)

        // Floating keyboard: IME is visible while bottom inset height remains 0 px.
        dispatchImeInsets(view = view, visible = true, bottomPx = 0)
        assertTrue("Expected floating keyboard to report rememberImeVisible == true", imeVisible)
        assertEquals("Floating keyboard must keep 0 px bottom inset", 0, imeBottomPx)

        // Dismiss floating keyboard.
        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        assertFalse("Expected rememberImeVisible == false when both visibility and inset are inactive", imeVisible)
        assertEquals(0, imeBottomPx)

        // Docked keyboard: both visibility flag and bottom inset active.
        dispatchImeInsets(view = view, visible = true, bottomPx = 280)
        assertTrue("Expected docked keyboard to report rememberImeVisible == true", imeVisible)
        assertEquals(280, imeBottomPx)

        // Legacy inset-only harness (bottom inset > 0 without explicit visibility flag).
        dispatchImeInsets(view = view, visible = false, bottomPx = 240)
        assertTrue("Expected positive bottom IME inset alone to remain visible", imeVisible)
        assertEquals(240, imeBottomPx)

        // Both inactive again.
        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        assertFalse("Expected IME hidden when dismissed", imeVisible)
        assertEquals(0, imeBottomPx)
    }

    @Test
    fun modalSoftKeyBarHidesForFloatingKeyboardAndReappearsWhenHidden() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") {},
                    right = SoftKeyAction("Close") {},
                )
                ModalSoftKeyBar()
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        // Floating keyboard (0 px bottom inset) must suppress ModalSoftKeyBar.
        dispatchImeInsets(view = view, visible = true, bottomPx = 0)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        // Dismissing the floating keyboard restores ModalSoftKeyBar.
        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
    }

    @Test
    fun themedDialogBlocksHardwareSoftKeyWhenFloatingKeyboardIsOpen() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var showDialog by mutableStateOf(true)
        var dialogDismissed = 0
        var dialogView: View? = null

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                if (showDialog) {
                    ThemedDialog(
                        title = "Floating IME Modal",
                        onDismissRequest = {
                            dialogDismissed++
                            showDialog = false
                        },
                    ) {
                        dialogView = LocalView.current
                        Text(
                            text = "Dialog Body",
                            modifier = Modifier
                                .linkpointFocusable()
                                .testTag("floating_ime_dialog_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val modalView = checkNotNull(dialogView)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()

        // Open floating keyboard in the dialog window.
        dispatchImeInsets(view = modalView, visible = true, bottomPx = 0)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floating_ime_dialog_body").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floating_ime_dialog_body").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Floating keyboard must block hardware soft-key dismissal", 0, dialogDismissed)
        assertTrue(showDialog)

        // Hide floating keyboard -> soft-key bar returns and right soft key dismisses the dialog.
        dispatchImeInsets(view = modalView, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floating_ime_dialog_body").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dialogDismissed)
        assertFalse(showDialog)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedDropdownMenuPopupAndExposedDropdownBlockSoftKeysWhenDockedOrFloatingKeyboardIsOpen() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var parentBackCount = 0
        var dropdownExpanded by mutableStateOf(true)
        var popupOpen by mutableStateOf(false)
        var exposedExpanded by mutableStateOf(false)
        var dropdownDismissed = 0
        var popupDismissed = 0
        var exposedDismissed = 0

        composeRule.setContent {
            hostView = LocalView.current
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") {},
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = SoftKeyAction("Back") { parentBackCount++ },
                )
                Column(Modifier.fillMaxSize()) {
                    ThemedDropdownMenu(
                        expanded = dropdownExpanded,
                        onDismissRequest = {
                            dropdownDismissed++
                            dropdownExpanded = false
                        },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Dropdown Option") },
                            onClick = {},
                            modifier = Modifier.testTag("ime_dropdown_item"),
                        )
                    }
                    if (popupOpen) {
                        ThemedPopup(
                            onDismissRequest = {
                                popupDismissed++
                                popupOpen = false
                            },
                        ) {
                            Text(
                                text = "Popup Option",
                                modifier = Modifier
                                    .linkpointFocusable()
                                    .testTag("ime_popup_item"),
                            )
                        }
                    }
                    ExposedDropdownMenuBox(
                        expanded = exposedExpanded,
                        onExpandedChange = { exposedExpanded = it },
                    ) {
                        Text(
                            text = "Trigger",
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        )
                        ThemedExposedDropdownMenu(
                            expanded = exposedExpanded,
                            onDismissRequest = {
                                exposedDismissed++
                                exposedExpanded = false
                            },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text("Exposed Option") },
                                onClick = {},
                                modifier = Modifier.testTag("ime_exposed_item"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        assertNotNull(softKeyHost.activeEntry.value)

        // 1. ThemedDropdownMenu: blocked for floating and docked IME, dismissed once IME hides.
        dispatchImeInsets(view = view, visible = true, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("ime_dropdown_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Floating keyboard must block ThemedDropdownMenu soft-key dismissal", 0, dropdownDismissed)

        dispatchImeInsets(view = view, visible = true, bottomPx = 280)
        val _ = composeRule.onNodeWithTag("ime_dropdown_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Docked keyboard must block ThemedDropdownMenu soft-key dismissal", 0, dropdownDismissed)

        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("ime_dropdown_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dropdownDismissed)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // 2. ThemedPopup: blocked for floating and docked IME, dismissed once IME hides.
        composeRule.runOnUiThread { popupOpen = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ime_popup_item").requestFocus()
        composeRule.waitForIdle()

        dispatchImeInsets(view = view, visible = true, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("ime_popup_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Floating keyboard must block ThemedPopup soft-key dismissal", 0, popupDismissed)

        dispatchImeInsets(view = view, visible = true, bottomPx = 280)
        val _ = composeRule.onNodeWithTag("ime_popup_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Docked keyboard must block ThemedPopup soft-key dismissal", 0, popupDismissed)

        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("ime_popup_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, popupDismissed)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // 3. ThemedExposedDropdownMenu: blocked for floating and docked IME, dismissed once IME hides.
        composeRule.runOnUiThread { exposedExpanded = true }
        composeRule.waitForIdle()

        dispatchImeInsets(view = view, visible = true, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("ime_exposed_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Floating keyboard must block ThemedExposedDropdownMenu soft-key dismissal", 0, exposedDismissed)

        dispatchImeInsets(view = view, visible = true, bottomPx = 280)
        val _ = composeRule.onNodeWithTag("ime_exposed_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Docked keyboard must block ThemedExposedDropdownMenu soft-key dismissal", 0, exposedDismissed)

        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("ime_exposed_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, exposedDismissed)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
    }

    @Test
    fun themedDialogAndAlertDialogInheritHostFloatingImeOnFirstFrameAndRestoreOnDismiss() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showDialog by mutableStateOf(false)
        var showAlert by mutableStateOf(false)
        var dialogDismissed = 0
        var alertDismissed = 0
        var dialogDisposals = 0
        var alertDisposals = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showDialog) {
                        ThemedDialog(
                            title = "Host Floating IME Dialog",
                            onDismissRequest = {
                                dialogDismissed++
                                showDialog = false
                            },
                            confirmButton = {
                                ThemedButton(onClick = {}) { Text("OK") }
                            },
                        ) {
                            var text by remember { mutableStateOf("") }
                            DisposableEffect(Unit) { onDispose { dialogDisposals++ } }
                            ThemedTextField(
                                value = text,
                                onValueChange = { text = it },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("host_floating_dialog_input"),
                            )
                        }
                    }
                    if (showAlert) {
                        ThemedAlertDialog(
                            onDismissRequest = {
                                alertDismissed++
                                showAlert = false
                            },
                            title = { Text("Host Floating IME Alert") },
                            text = {
                                var text by remember { mutableStateOf("") }
                                DisposableEffect(Unit) { onDispose { alertDisposals++ } }
                                ThemedTextField(
                                    value = text,
                                    onValueChange = { text = it },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("host_floating_alert_input"),
                                )
                            },
                            confirmButton = {
                                ThemedButton(onClick = {}) { Text("OK") }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView)
        dispatchImeInsets(view = host, visible = true, bottomPx = 0)
        assertTrue("Host window must report floating IME visible before opening modal", hostImeVisible)

        // 1. ThemedDialog opened while host floating IME is active.
        showDialog = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val dialogInput = composeRule.onNodeWithTag("host_floating_dialog_input")
        val _ = dialogInput.requestFocus()
        composeRule.waitForIdle()
        val _ = dialogInput.assertIsFocused()
        val _ = dialogInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(0, dialogDismissed)
        assertEquals(0, dialogDisposals)

        dispatchImeInsets(view = host, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = dialogInput.assertIsFocused()
        assertEquals(0, dialogDisposals)
        val _ = dialogInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dialogDismissed)
        assertFalse(showDialog)

        // 2. ThemedAlertDialog opened while host floating IME is active.
        dispatchImeInsets(view = host, visible = true, bottomPx = 0)
        showAlert = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val alertInput = composeRule.onNodeWithTag("host_floating_alert_input")
        val _ = alertInput.requestFocus()
        composeRule.waitForIdle()
        val _ = alertInput.assertIsFocused()
        val _ = alertInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(0, alertDismissed)
        assertEquals(0, alertDisposals)

        dispatchImeInsets(view = host, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = alertInput.assertIsFocused()
        assertEquals(0, alertDisposals)
        val _ = alertInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, alertDismissed)
        assertFalse(showAlert)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun accessibleOverlayAndBottomSheetWithNestedDialogPropagateHostFloatingIme() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var hostImeVisible = false
        var showOverlay by mutableStateOf(false)
        var showSheet by mutableStateOf(false)
        var showNestedDialog by mutableStateOf(false)
        var overlayDismissed = 0
        var sheetDismissed = 0
        var nestedDismissed = 0
        var overlayDisposals = 0
        var sheetDisposals = 0
        var nestedObservedHostIme = false

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                hostView = LocalView.current
                hostImeVisible = rememberImeVisible()
                Box(Modifier.fillMaxSize()) {
                    if (showOverlay) {
                        AccessibleModalOverlayHost(
                            paneTitle = "Host Floating IME Overlay",
                            onDismiss = {
                                overlayDismissed++
                                showOverlay = false
                            },
                        ) { headerFocusRequester, _ ->
                            var text by remember { mutableStateOf("") }
                            DisposableEffect(Unit) { onDispose { overlayDisposals++ } }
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
                                    .testTag("host_floating_overlay_input"),
                            )
                        }
                    }
                    if (showSheet) {
                        ThemedBottomSheet(
                            title = "Host Floating IME Sheet",
                            onDismissRequest = {
                                sheetDismissed++
                                showSheet = false
                            },
                        ) {
                            var text by remember { mutableStateOf("") }
                            DisposableEffect(Unit) { onDispose { sheetDisposals++ } }
                            ThemedTextField(
                                value = text,
                                onValueChange = { text = it },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("host_floating_sheet_input"),
                            )
                            if (showNestedDialog) {
                                ThemedDialog(
                                    title = "Nested Dialog",
                                    onDismissRequest = {
                                        nestedDismissed++
                                        showNestedDialog = false
                                    },
                                    confirmButton = {
                                        ThemedButton(onClick = {}) { Text("OK") }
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
                                            .testTag("host_floating_nested_input"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val host = checkNotNull(hostView)
        dispatchImeInsets(view = host, visible = true, bottomPx = 0)
        assertTrue("Host window must report floating IME visible before opening overlay", hostImeVisible)

        // 1. AccessibleModalOverlayHost opened while host floating IME is active.
        showOverlay = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val overlayInput = composeRule.onNodeWithTag("host_floating_overlay_input")
        val _ = overlayInput.requestFocus()
        composeRule.waitForIdle()
        val _ = overlayInput.assertIsFocused()
        val _ = overlayInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(0, overlayDismissed)
        assertEquals(0, overlayDisposals)

        dispatchImeInsets(view = host, visible = false, bottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = overlayInput.assertIsFocused()
        assertEquals(0, overlayDisposals)
        val _ = overlayInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, overlayDismissed)
        assertFalse(showOverlay)

        // 2. ThemedBottomSheet + nested ThemedDialog while host floating IME is active.
        dispatchImeInsets(view = host, visible = true, bottomPx = 0)
        showSheet = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val sheetInput = composeRule.onNodeWithTag("host_floating_sheet_input")
        val _ = sheetInput.requestFocus()
        composeRule.waitForIdle()
        val _ = sheetInput.assertIsFocused()
        val _ = sheetInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(0, sheetDismissed)
        assertEquals(0, sheetDisposals)

        showNestedDialog = true
        composeRule.waitForIdle()
        assertTrue(nestedObservedHostIme)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        assertEquals(0, sheetDisposals)
        val nestedInput = composeRule.onNodeWithTag("host_floating_nested_input")
        val _ = nestedInput.requestFocus()
        composeRule.waitForIdle()
        val _ = nestedInput.assertIsFocused()
        val _ = nestedInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(0, nestedDismissed)

        dispatchImeInsets(view = host, visible = false, bottomPx = 0)
        assertFalse(nestedObservedHostIme)
        assertEquals(0, sheetDisposals)
        val _ = nestedInput.performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, nestedDismissed)
        assertFalse(showNestedDialog)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
    }
}
