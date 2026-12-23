package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

@RunWith(RobolectricTestRunner::class)
class ModalAndOverlaySoftKeyComposeRobolectricTest {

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

    @Test
    fun accessibleModalOverlayHostRegistersSoftKeysDisplaysInModalBarAndDismissesOnRightSoftKey() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var showOverlay by mutableStateOf(true)
        var screenRightInvoked = 0
        var overlayDismissed = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") {},
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = SoftKeyAction("Back") { screenRightInvoked++ },
                )
                Text("Background Screen")
                if (showOverlay) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Test Overlay",
                        overlayTestTag = "test_accessible_overlay",
                        onDismiss = {
                            overlayDismissed++
                            showOverlay = false
                        },
                    ) { headerFocusRequester, _ ->
                        Text(
                            text = "Overlay Header",
                            modifier = Modifier
                                .linkpointFocusableHeader(headerFocusRequester)
                                .testTag("test_overlay_header"),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        val _ = composeRule.onNodeWithTag("test_overlay_header").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()

        assertEquals(1, overlayDismissed)
        assertEquals(0, screenRightInvoked)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
    }

    @Test
    fun themedModalDialogRegistersSoftKeysDisplaysInModalBarAndDismissesOnRightSoftKey() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var showDialog by mutableStateOf(true)
        var screenRightInvoked = 0
        var dialogDismissed = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") {},
                    right = SoftKeyAction("Back") { screenRightInvoked++ },
                )
                Text("Background Screen")
                if (showDialog) {
                    ThemedModalDialog(
                        onDismissRequest = {
                            dialogDismissed++
                            showDialog = false
                        },
                        paneTitle = "Soft Key Modal",
                    ) { _ ->
                        Text("Modal Body", modifier = Modifier.testTag("themed_modal_body"))
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()

        assertEquals(1, dialogDismissed)
        assertEquals(0, screenRightInvoked)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
    }

    @Test
    fun themedDialogRendersInModalSoftKeyBarOnlyWhenKeypadModeIsActive() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var keypadMode by mutableStateOf(activeKeypadMode)

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost, keypadMode = keypadMode) {
                ThemedDialog(
                    title = "Confirm",
                    onDismissRequest = {},
                ) {
                    Text("Dialog Content")
                }
            }
        }

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        composeRule.runOnUiThread {
            keypadMode = KeypadModeState.INACTIVE
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetDisplaysInModalSoftKeyBarAndDismissesOnRightSoftKey() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var showSheet by mutableStateOf(true)
        var sheetDismissed = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") {},
                    right = SoftKeyAction("Back") {},
                )
                if (showSheet) {
                    ThemedBottomSheet(
                        title = "Actions",
                        onDismissRequest = {
                            sheetDismissed++
                            showSheet = false
                        },
                    ) {
                        Text("Sheet Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()

        assertEquals(1, sheetDismissed)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
    }

    @Test
    fun inlineOverlaysOverrideShellSoftKeysAndPreventShellNavigation() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var shellMoreNavigated = 0
        var shellChatNavigated = 0
        var activeOverlay by mutableStateOf("dock")
        var dockDismissed = 0
        var pieOptionsOpened = 0
        var pieDismissed = 0
        var lensScanned = 0
        var lensCancelled = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") { shellMoreNavigated++ },
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = SoftKeyAction("Back") { shellChatNavigated++ },
                )
                Box(Modifier.fillMaxSize()) {
                    when (activeOverlay) {
                        "dock" -> WorldDockedViewportHostFrame(
                            dockedDetent = DockedViewportDetent.COMPACT,
                            viewportMaxHeight = 400.dp,
                            effectiveDockMaxHeight = 280.dp,
                            dockedTrailingDrawerActive = false,
                            isDockedDragging = false,
                            dockedDragDeltaPx = 0f,
                            onDockedDragDeltaChange = {},
                            onDockedDragStarted = {},
                            onDockedDragEnded = {},
                            onApplyDetent = {},
                            onDismissDockedTool = { dockDismissed++ },
                        ) {
                            Text("Docked Tool")
                        }

                        "pie" -> WorldRadialPieMenuContent(
                            targetName = "Crate",
                            anchorXPx = 160f,
                            anchorYPx = 220f,
                            slices = listOf(
                                RadialPieSliceState(
                                    action = RadialPieAction.TOUCH,
                                    label = "Touch",
                                    enabled = true,
                                ),
                            ),
                            onSelectAction = {},
                            onMoreActions = { pieOptionsOpened++ },
                            onDismiss = { pieDismissed++ },
                        )

                        "lens" -> VisualLensCropOverlay(
                            snapshotImage = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).asImageBitmap(),
                            cropRect = NormalizedCropRect(0.1f, 0.1f, 0.9f, 0.9f),
                            onCropChange = {},
                            onConfirmScan = { lensScanned++ },
                            onRecapture = {},
                            onCancel = { lensCancelled++ },
                        )
                    }
                }
            }
        }

        // 1. WorldDockedViewportHostFrame: SOFT_LEFT unbound, SOFT_RIGHT closes dock
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, dockDismissed)
        assertEquals(0, shellMoreNavigated)
        assertEquals(0, shellChatNavigated)

        // 2. WorldRadialPieMenuContent: SOFT_LEFT opens More Actions, SOFT_RIGHT dismisses pie
        composeRule.runOnUiThread { activeOverlay = "pie" }
        composeRule.waitForIdle()
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, pieOptionsOpened)
        assertEquals(1, pieDismissed)
        assertEquals(0, shellMoreNavigated)
        assertEquals(0, shellChatNavigated)

        // 3. VisualLensCropOverlay: SOFT_LEFT confirms scan, SOFT_RIGHT cancels
        composeRule.runOnUiThread { activeOverlay = "lens" }
        composeRule.waitForIdle()
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, lensScanned)
        assertEquals(1, lensCancelled)
        assertEquals(0, shellMoreNavigated)
        assertEquals(0, shellChatNavigated)
    }

    @Test
    fun nonShellSoftKeyBarHostShowsBarForConnectingScreenWhenKeypadActiveAndHidesWhenInactive() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var keypadMode by mutableStateOf(activeKeypadMode)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost, keypadMode = keypadMode) {
                NonShellSoftKeyBarHost {
                    ConnectingScreen(host = app.host, state = ConnectionState.CONNECTING)
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Select")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Cancel")
        assertTrue(softKeyHost.activeEntry.value?.center?.legendOnly == true)

        composeRule.runOnUiThread {
            keypadMode = KeypadModeState.INACTIVE
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
    }

    @Test
    fun softKeyBarExpandsAtTwoXFontScaleWithoutClippingLabels() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "scale_test",
                left = SoftKeyAction("Options") {},
                center = SoftKeyAction("Select", legendOnly = true),
                right = SoftKeyAction("Back") {},
            ),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    SoftKeyBar(applySystemBarPadding = false)
                }
            }
        }

        val barBounds = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
        val leftBounds = composeRule.onNodeWithTag("soft_key_left").getUnclippedBoundsInRoot()
        val centerBounds = composeRule.onNodeWithTag("soft_key_center").getUnclippedBoundsInRoot()
        val rightBounds = composeRule.onNodeWithTag("soft_key_right").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected SoftKeyBar at 2.0x font scale to expand beyond 32.dp (got ${barBounds.height})",
            barBounds.height > SOFT_KEY_BAR_HEIGHT_DP.dp,
        )
        assertTrue(
            "Left label must fit vertically inside SoftKeyBar without clipping",
            leftBounds.top >= barBounds.top && leftBounds.bottom <= barBounds.bottom,
        )
        assertTrue(
            "Center label must fit vertically inside SoftKeyBar without clipping",
            centerBounds.top >= barBounds.top && centerBounds.bottom <= barBounds.bottom,
        )
        assertTrue(
            "Right label must fit vertically inside SoftKeyBar without clipping",
            rightBounds.top >= barBounds.top && rightBounds.bottom <= barBounds.bottom,
        )
    }

    @Test
    fun registerSoftKeysEmitsDefaultButtonTapOnActionDownAndStaysSilentOnUpRepeatDisabledAndLegendOnly() {
        val softKeyHost = SoftKeyHost()
        val events = mutableListOf<String>()
        val sounds = mutableListOf<UiInteractionSound>()
        var leftEnabled by mutableStateOf(true)
        var rightLegendOnly by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalUiAudioFeedback provides { cue ->
                    sounds += cue
                    events += "audio:${cue.name}"
                },
            ) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction(
                            label = "Options",
                            enabled = leftEnabled,
                        ) {
                            events += "invoke:left"
                        },
                        center = SoftKeyAction(
                            label = "Select",
                            legendOnly = true,
                        ) {
                            events += "invoke:center"
                        },
                        right = SoftKeyAction(
                            label = "Back",
                            legendOnly = rightLegendOnly,
                        ) {
                            events += "invoke:right"
                        },
                    )
                }
            }
        }

        // ACTION_DOWN emits BUTTON_TAP before onInvoke for SOFT_LEFT, MENU, and SOFT_RIGHT
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(
            listOf(
                "audio:BUTTON_TAP",
                "invoke:left",
                "audio:BUTTON_TAP",
                "invoke:left",
                "audio:BUTTON_TAP",
                "invoke:right",
            ),
            events,
        )

        // ACTION_UP and key repeats (repeatCount > 0) consume the event without emitting audio
        sounds.clear()
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_UP))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_UP))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN, repeatCount = 1))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, repeatCount = 2))
        assertTrue(sounds.isEmpty())

        // Disabled and legendOnly actions do not dispatch or emit audio
        composeRule.runOnUiThread {
            leftEnabled = false
            rightLegendOnly = true
        }
        composeRule.waitForIdle()
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertTrue(sounds.isEmpty())
    }

    @Test
    fun registerSoftKeysWorksWithDefaultNoOpAudioFeedback() {
        val softKeyHost = SoftKeyHost()
        var invoked = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") { invoked++ },
                )
            }
        }

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertEquals(1, invoked)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun modalDismissSoftKeysEmitSingleDrawerCloseWithoutDuplicateButtonTap() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        val sounds = mutableListOf<UiInteractionSound>()
        var activeModal by mutableStateOf("overlay")
        var dismissedCount = 0
        var pieOptionsCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    when (activeModal) {
                        "overlay" -> AccessibleModalOverlayHost(
                            paneTitle = "Test Overlay",
                            overlayTestTag = "audio_test_overlay",
                            onDismiss = { dismissedCount++ },
                        ) { _, _ ->
                            Text("Overlay")
                        }

                        "modal_dialog" -> ThemedModalDialog(
                            paneTitle = "Test Modal Dialog",
                            onDismissRequest = { dismissedCount++ },
                            paneTitle = "Test Modal Dialog",
                        ) { _ ->
                            Text("Modal Dialog")
                        }

                        "themed_dialog" -> ThemedDialog(
                            title = "Dialog",
                            onDismissRequest = { dismissedCount++ },
                        ) {
                            Text("Dialog Body")
                        }

                        "bottom_sheet" -> ThemedBottomSheet(
                            title = "Sheet",
                            onDismissRequest = { dismissedCount++ },
                        ) {
                            Text("Sheet Body")
                        }

                        "pie" -> WorldRadialPieMenuContent(
                            targetName = "Crate",
                            anchorXPx = 160f,
                            anchorYPx = 220f,
                            slices = listOf(
                                RadialPieSliceState(
                                    action = RadialPieAction.TOUCH,
                                    label = "Touch",
                                    enabled = true,
                                ),
                            ),
                            onSelectAction = {},
                            onMoreActions = { pieOptionsCount++ },
                            onDismiss = { dismissedCount++ },
                        )
                    }
                }
            }
        }

        listOf("overlay", "modal_dialog", "themed_dialog", "bottom_sheet", "pie").forEachIndexed { index, modal ->
            composeRule.runOnUiThread { activeModal = modal }
            composeRule.waitForIdle()
            sounds.clear()

            if (modal == "pie") {
                composeRule.runOnUiThread {
                    assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
                }
                composeRule.waitForIdle()
                assertEquals(1, pieOptionsCount)
                assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)
                sounds.clear()
            }

            composeRule.runOnUiThread {
                assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
            }
            composeRule.waitForIdle()

            assertEquals("Expected dismissal for $modal", index + 1, dismissedCount)
            assertEquals(
                "Expected single DRAWER_CLOSE without duplicate BUTTON_TAP for $modal",
                listOf(UiInteractionSound.DRAWER_CLOSE),
                sounds,
            )
        }
    }

    @Test
    fun visualLensCropOverlayEmitsDrawerCloseOnCancelWhenEnabledAndStaysSilentWhenDisabled() {
        val softKeyHost = SoftKeyHost()
        val sounds = mutableListOf<UiInteractionSound>()
        var playCancelSound by mutableStateOf(true)
        var scanCount = 0
        var cancelCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    VisualLensCropOverlay(
                        snapshotImage = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).asImageBitmap(),
                        cropRect = NormalizedCropRect(0.1f, 0.1f, 0.9f, 0.9f),
                        onCropChange = {},
                        onConfirmScan = { scanCount++ },
                        onRecapture = {},
                        onCancel = { cancelCount++ },
                        playCancelInteractionSound = playCancelSound,
                    )
                }
            }
        }

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, scanCount)
        assertEquals(1, cancelCount)
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.DRAWER_CLOSE),
            sounds,
        )

        sounds.clear()
        composeRule.runOnUiThread { playCancelSound = false }
        composeRule.waitForIdle()

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(2, cancelCount)
        assertTrue("Expected no RegisterSoftKeys audio when playCancelInteractionSound is false", sounds.isEmpty())
    }
}
