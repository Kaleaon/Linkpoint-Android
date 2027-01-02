package app.linkpoint.viewer.ui.components

import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AutoReplaceSettingsDialogHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog

/**
 * Behavioral Robolectric Compose tests verifying that [ProvideModalBackPressedDispatcherOwner] and
 * [dispatchModalPreviewKeyEvent] rebind [LocalOnBackPressedDispatcherOwner] to the active modal
 * window, prioritize enabled child [BackHandler] / `PredictiveBackHandler` callbacks on both system
 * back and hardware `Key.Back`, preserve `onDismissBlocked` / `dismissOnBackPress` fallbacks, and
 * keep hardware `Key.Escape` dismissing directly across [AccessibleModalOverlayHost],
 * [ThemedModalDialog], [ThemedDialog], [ThemedAlertDialog], [ThemedBottomSheet], and
 * [AutoReplaceSettingsDialogHost].
 */
@RunWith(RobolectricTestRunner::class)
class ModalBackDispatcherComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeHostBackOwner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle
            get() = registry
        override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun accessibleModalOverlayHostRebindsBackOwnerAndPrioritizesChildBackOverDismiss() {
        val hostBackOwner = FakeHostBackOwner()
        var observedOwner: OnBackPressedDispatcherOwner? = null
        var open by mutableStateOf(true)
        var childBackEnabled by mutableStateOf(true)
        var childBackCount = 0
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides hostBackOwner) {
                    if (open) {
                        AccessibleModalOverlayHost(
                            paneTitle = "Overlay Back Test",
                            onDismiss = {
                                dismissCount++
                                open = false
                            },
                            overlayTestTag = "overlay_back_host",
                            playTransitionSound = false,
                        ) { _, _ ->
                            observedOwner = LocalOnBackPressedDispatcherOwner.current
                            BackHandler(enabled = childBackEnabled) {
                                childBackCount++
                                childBackEnabled = false
                            }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .linkpointFocusable()
                                    .testTag("overlay_back_target"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertSame(dialog, observedOwner)
        assertNotSame(hostBackOwner, observedOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        // System Back runs child BackHandler once without dismissing.
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Hardware Key.Back with child enabled runs child BackHandler once without dismissing.
        composeRule.runOnUiThread { childBackEnabled = true }
        composeRule.waitForIdle()
        val target = composeRule.onNodeWithTag("overlay_back_target")
        val _ = target.requestFocus()
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Second hardware Key.Back with child disabled dismisses the overlay.
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(1, dismissCount)
        assertFalse(open)

        // Re-open with child enabled: hardware Key.Escape dismisses immediately bypassing child.
        composeRule.runOnUiThread {
            childBackEnabled = true
            open = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("overlay_back_target").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("overlay_back_target").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(2, dismissCount)
        assertFalse(open)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedModalDialogRebindsBackOwnerPrioritizesChildBackRespectsBlockedAndEscape() {
        val hostBackOwner = FakeHostBackOwner()
        var observedOwner: OnBackPressedDispatcherOwner? = null
        var open by mutableStateOf(true)
        var canDismiss by mutableStateOf(false)
        var dismissOnBackPress by mutableStateOf(true)
        var childBackEnabled by mutableStateOf(true)
        var childBackCount = 0
        var dismissCount = 0
        var blockedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides hostBackOwner) {
                    if (open) {
                        ThemedModalDialog(
                            onDismissRequest = {
                                dismissCount++
                                open = false
                            },
                            paneTitle = "Modal Dialog Back Test",
                            properties = DialogProperties(
                                usePlatformDefaultWidth = false,
                                decorFitsSystemWindows = false,
                                dismissOnBackPress = dismissOnBackPress,
                            ),
                            canDismiss = canDismiss,
                            onDismissBlocked = { blockedCount++ },
                            playTransitionSound = false,
                        ) { _ ->
                            observedOwner = LocalOnBackPressedDispatcherOwner.current
                            BackHandler(enabled = childBackEnabled) {
                                childBackCount++
                                childBackEnabled = false
                            }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .linkpointFocusable()
                                    .testTag("modal_dialog_back_target"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertSame(dialog, observedOwner)
        assertNotSame(hostBackOwner, observedOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        val target = composeRule.onNodeWithTag("modal_dialog_back_target")
        val _ = target.requestFocus()
        composeRule.waitForIdle()

        // Hardware Key.Back while child is enabled runs child callback (not onDismissBlocked).
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(0, blockedCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Hardware Key.Back while child is disabled and canDismiss = false invokes onDismissBlocked.
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(1, blockedCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // System Back while child is re-enabled runs child callback once without invoking blocked.
        composeRule.runOnUiThread { childBackEnabled = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(1, blockedCount)
        assertTrue(open)

        // With dismissOnBackPress = false and canDismiss = true, Key.Back does not dismiss when no child callback is enabled.
        composeRule.runOnUiThread {
            canDismiss = true
            dismissOnBackPress = false
        }
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Re-enable dismissOnBackPress and child handler; Key.Escape bypasses child and dismisses immediately.
        composeRule.runOnUiThread {
            dismissOnBackPress = true
            childBackEnabled = true
        }
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(1, dismissCount)
        assertFalse(open)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedDialogAndThemedAlertDialogRebindBackOwnerPrioritizeChildBackAndHandleEscape() {
        val hostBackOwner = FakeHostBackOwner()
        var observedDialogOwner: OnBackPressedDispatcherOwner? = null
        var observedAlertOwner: OnBackPressedDispatcherOwner? = null
        var showDialog by mutableStateOf(true)
        var showAlert by mutableStateOf(false)
        var dialogChildBackEnabled by mutableStateOf(true)
        var alertChildBackEnabled by mutableStateOf(true)
        var dialogChildBackCount = 0
        var dialogDismissCount = 0
        var alertChildBackCount = 0
        var alertDismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides hostBackOwner) {
                    if (showDialog) {
                        ThemedDialog(
                            title = "Dialog Back Test",
                            onDismissRequest = {
                                dialogDismissCount++
                                showDialog = false
                            },
                            playTransitionSound = false,
                        ) {
                            observedDialogOwner = LocalOnBackPressedDispatcherOwner.current
                            BackHandler(enabled = dialogChildBackEnabled) {
                                dialogChildBackCount++
                                dialogChildBackEnabled = false
                            }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .linkpointFocusable()
                                    .testTag("themed_dialog_back_target"),
                            )
                        }
                    }
                    if (showAlert) {
                        ThemedAlertDialog(
                            onDismissRequest = {
                                alertDismissCount++
                                showAlert = false
                            },
                            title = { Text("Alert Back Test") },
                            text = {
                                observedAlertOwner = LocalOnBackPressedDispatcherOwner.current
                                BackHandler(enabled = alertChildBackEnabled) {
                                    alertChildBackCount++
                                    alertChildBackEnabled = false
                                }
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .linkpointFocusable()
                                        .testTag("themed_alert_back_target"),
                                )
                            },
                            confirmButton = {
                                ThemedButton(onClick = {}) { Text("OK") }
                            },
                            playTransitionSound = false,
                        )
                    }
                }
            }
        }

        // Verify ThemedDialog
        composeRule.waitForIdle()
        val themedDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertSame(themedDialog, observedDialogOwner)
        assertNotSame(hostBackOwner, observedDialogOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        val dialogTarget = composeRule.onNodeWithTag("themed_dialog_back_target")
        val _ = dialogTarget.requestFocus()
        composeRule.waitForIdle()
        val _ = dialogTarget.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, dialogChildBackCount)
        assertEquals(0, dialogDismissCount)
        assertTrue(showDialog)

        val _ = dialogTarget.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, dialogChildBackCount)
        assertEquals(1, dialogDismissCount)
        assertFalse(showDialog)

        // Verify ThemedAlertDialog (delegates to ThemedDialog)
        composeRule.runOnUiThread { showAlert = true }
        composeRule.waitForIdle()
        val alertDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertSame(alertDialog, observedAlertOwner)
        assertNotSame(hostBackOwner, observedAlertOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        // System Back runs child handler once
        composeRule.runOnUiThread {
            alertDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, alertChildBackCount)
        assertEquals(0, alertDismissCount)
        assertTrue(showAlert)

        // Re-enable child handler and verify Key.Escape dismisses immediately bypassing child
        composeRule.runOnUiThread { alertChildBackEnabled = true }
        composeRule.waitForIdle()
        val alertTarget = composeRule.onNodeWithTag("themed_alert_back_target")
        val _ = alertTarget.requestFocus()
        composeRule.waitForIdle()
        val _ = alertTarget.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, alertChildBackCount)
        assertEquals(1, alertDismissCount)
        assertFalse(showAlert)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetRebindsBackOwnerInBottomSheetPresentation() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        val hostBackOwner = FakeHostBackOwner()
        var observedOwner: OnBackPressedDispatcherOwner? = null
        var open by mutableStateOf(true)
        var canDismiss by mutableStateOf(false)
        var childBackEnabled by mutableStateOf(true)
        var childBackCount = 0
        var dismissCount = 0
        var blockedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides hostBackOwner) {
                    if (open) {
                        ThemedBottomSheet(
                            title = "Phone Sheet Back Test",
                            onDismissRequest = {
                                dismissCount++
                                open = false
                            },
                            archetype = AdaptiveSheetArchetype.CONTENT_READER,
                            canDismiss = canDismiss,
                            onDismissBlocked = { blockedCount++ },
                            playTransitionSound = false,
                        ) {
                            observedOwner = LocalOnBackPressedDispatcherOwner.current
                            BackHandler(enabled = childBackEnabled) {
                                childBackCount++
                                childBackEnabled = false
                            }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .linkpointFocusable()
                                    .testTag("phone_sheet_back_target"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertSame(dialog, observedOwner)
        assertNotSame(hostBackOwner, observedOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        // System Back runs child handler without triggering blocked or dismiss.
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(0, blockedCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Hardware Key.Back with child enabled runs child handler once.
        composeRule.runOnUiThread { childBackEnabled = true }
        composeRule.waitForIdle()
        val target = composeRule.onNodeWithTag("phone_sheet_back_target")
        val _ = target.requestFocus()
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(0, blockedCount)
        assertTrue(open)

        // Hardware Key.Back with child disabled and canDismiss = false invokes onDismissBlocked.
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(1, blockedCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Enable dismissal and child handler; hardware Key.Escape dismisses immediately bypassing child.
        composeRule.runOnUiThread {
            canDismiss = true
            childBackEnabled = true
        }
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(1, dismissCount)
        assertFalse(open)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetRebindsBackOwnerInDialogPresentation() {
        RuntimeEnvironment.setQualifiers("w1200dp-h800dp")
        val hostBackOwner = FakeHostBackOwner()
        var observedOwner: OnBackPressedDispatcherOwner? = null
        var open by mutableStateOf(true)
        var childBackEnabled by mutableStateOf(true)
        var childBackCount = 0
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides hostBackOwner) {
                    if (open) {
                        ThemedBottomSheet(
                            title = "Desktop Sheet Back Test",
                            onDismissRequest = {
                                dismissCount++
                                open = false
                            },
                            archetype = AdaptiveSheetArchetype.CONTENT_READER,
                            playTransitionSound = false,
                        ) {
                            observedOwner = LocalOnBackPressedDispatcherOwner.current
                            BackHandler(enabled = childBackEnabled) {
                                childBackCount++
                                childBackEnabled = false
                            }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .linkpointFocusable()
                                    .testTag("desktop_sheet_back_target"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertSame(dialog, observedOwner)
        assertNotSame(hostBackOwner, observedOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        val target = composeRule.onNodeWithTag("desktop_sheet_back_target")
        val _ = target.requestFocus()
        composeRule.waitForIdle()

        // First hardware Key.Back invokes child handler and keeps sheet open.
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Second hardware Key.Back with child disabled dismisses the sheet.
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(1, dismissCount)
        assertFalse(open)

        // Re-open with child enabled; hardware Key.Escape dismisses immediately bypassing child.
        composeRule.runOnUiThread {
            childBackEnabled = true
            open = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_sheet_back_target").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_sheet_back_target").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(2, dismissCount)
        assertFalse(open)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetRebindsBackOwnerAcrossMovableSlotWindowTransition() {
        RuntimeEnvironment.setQualifiers("w1200dp-h800dp")
        val hostBackOwner = FakeHostBackOwner()
        var observedOwner: OnBackPressedDispatcherOwner? = null
        var archetype by mutableStateOf(AdaptiveSheetArchetype.DEFAULT)
        var open by mutableStateOf(true)
        var childBackEnabled by mutableStateOf(true)
        var childBackCount = 0
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides hostBackOwner) {
                    if (open) {
                        ThemedBottomSheet(
                            title = "Transition Sheet Back Test",
                            onDismissRequest = {
                                dismissCount++
                                open = false
                            },
                            archetype = archetype,
                            playTransitionSound = false,
                        ) {
                            observedOwner = LocalOnBackPressedDispatcherOwner.current
                            BackHandler(enabled = childBackEnabled) {
                                childBackCount++
                                childBackEnabled = false
                            }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .linkpointFocusable()
                                    .testTag("transition_sheet_back_target"),
                            )
                        }
                    }
                }
            }
        }

        // Starts in ModalBottomSheet presentation.
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val bottomSheetDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertSame(bottomSheetDialog, observedOwner)
        assertNotSame(hostBackOwner, observedOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        // Transition movableSheetSurfaceContent to ThemedModalDialog presentation.
        composeRule.runOnUiThread {
            archetype = AdaptiveSheetArchetype.CONTENT_READER
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        val modalDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertNotSame(bottomSheetDialog, modalDialog)
        assertSame(modalDialog, observedOwner)
        assertNotSame(hostBackOwner, observedOwner)
        assertFalse(hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks())

        // System Back on the new modal dialog window invokes child BackHandler without dismissing.
        composeRule.runOnUiThread {
            modalDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Re-enable child handler and verify hardware Key.Back routes to child on the new window.
        composeRule.runOnUiThread { childBackEnabled = true }
        composeRule.waitForIdle()
        val target = composeRule.onNodeWithTag("transition_sheet_back_target")
        val _ = target.requestFocus()
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Second hardware Key.Back with child disabled dismisses the sheet.
        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
        assertEquals(1, dismissCount)
        assertFalse(open)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun autoReplaceSettingsDialogHostRoutesBackThroughDialogWindowNotHostActivity() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hostBackOwner = FakeHostBackOwner()
        var open by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides hostBackOwner) {
                    if (open) {
                        AutoReplaceSettingsDialogHost(
                            host = app.host,
                            onDismiss = {
                                dismissCount++
                                open = false
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog() as? ComponentDialog
        assertNotNull("Expected AutoReplaceSettingsDialogHost to present a ComponentDialog", dialog)
        assertFalse(
            "PredictiveBackContentHost inside AutoReplaceSettingsDialogHost must not leak to host activity dispatcher",
            hostBackOwner.onBackPressedDispatcher.hasEnabledCallbacks(),
        )

        // Host activity back must not dismiss the modal dialog.
        composeRule.runOnUiThread {
            hostBackOwner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        assertTrue(open)

        // Dialog window system back routes through PredictiveBackContentHost and dismisses cleanly.
        composeRule.runOnUiThread {
            requireNotNull(dialog).onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertFalse(open)

        // Re-open and verify hardware Key.Back dismisses cleanly.
        composeRule.runOnUiThread { open = true }
        composeRule.waitForIdle()
        val backButton = composeRule.onNodeWithTag("auto_replace_back_button")
        val _ = backButton.requestFocus()
        composeRule.waitForIdle()
        val _ = backButton.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(2, dismissCount)
        assertFalse(open)

        // Re-open and verify hardware Key.Escape dismisses cleanly.
        composeRule.runOnUiThread { open = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("auto_replace_back_button").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("auto_replace_back_button").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(3, dismissCount)
        assertFalse(open)
    }
}
