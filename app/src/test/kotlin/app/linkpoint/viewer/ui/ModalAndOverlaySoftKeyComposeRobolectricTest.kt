package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import android.webkit.WebView
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.WardrobeHygieneReport
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.lens.VisualLensOcrEngine
import app.linkpoint.viewer.lens.VisualLensQrEngine
import app.linkpoint.viewer.lens.VisualLensScanner
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.DpadCaptureCoordinator
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.LocalDpadCaptureCoordinator
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenuBox
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedPopup
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.lens.VisualLensHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModalAndOverlaySoftKeyComposeRobolectricTest {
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
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var shellMoreNavigated = 0
        var shellChatNavigated = 0
        var activeOverlay by mutableStateOf("dock")
        var dockDismissed = 0
        var pieOptionsOpened = 0
        var pieDismissed = 0
        var lensScanned = 0
        var lensDismissed = 0
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine {
                lensScanned++
                "Scanned sign text"
            },
            qrEngine = VisualLensQrEngine { null },
        )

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

                        "lens" -> VisualLensHost(
                            host = app.host,
                            target = VisualLensSessionTarget.ViewportLens,
                            surfaceViewProvider = { null },
                            onDismiss = {
                                lensDismissed++
                                activeOverlay = "none"
                            },
                            scannerOverride = scanner,
                            captureSnapshot = { Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888) },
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

        // 3. VisualLensHost: MODAL priority in both crop overlay and results sheet;
        // SOFT_LEFT confirms scan in crop overlay, SOFT_RIGHT dismisses results sheet.
        composeRule.runOnUiThread { activeOverlay = "lens" }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_crop_overlay").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertEquals(SoftKeyPriority.MODAL, softKeyHost.activeEntry.value?.priority)
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertEquals(1, lensScanned)
        assertEquals(SoftKeyPriority.MODAL, softKeyHost.activeEntry.value?.priority)
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        assertEquals(1, lensDismissed)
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
    fun pushOrUpdateWithSameVisibleLabelsDoesNotRepublishButDispatchUsesLatestAction() {
        val softKeyHost = SoftKeyHost()
        val events = mutableListOf<String>()
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                center = SoftKeyAction("Select", legendOnly = true),
                right = SoftKeyAction("Back") { events += "first" },
            ),
        )
        val published = softKeyHost.activeEntry.value
        assertNotNull(published)

        // RegisterSoftKeys rebuilds its entry with fresh lambdas on every recomposition;
        // an identical-looking top entry must not republish (SoftKeyBar would recompose
        // for no visible reason), but dispatch must still reach the newest action.
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                center = SoftKeyAction("Select", legendOnly = true),
                right = SoftKeyAction("Back") { events += "second" },
            ),
        )
        assertSame(published, softKeyHost.activeEntry.value)
        assertTrue(
            softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN),
        )
        assertEquals(listOf("second"), events)

        // A visible change (label or enabled state) still republishes.
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                center = SoftKeyAction("Select", legendOnly = true),
                right = SoftKeyAction("Close") { events += "third" },
            ),
        )
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                center = SoftKeyAction("Select", legendOnly = true),
                right = SoftKeyAction("Close", enabled = false) { events += "fourth" },
            ),
        )
        assertEquals(false, softKeyHost.activeEntry.value?.right?.enabled)
        assertFalse(
            softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN),
        )
        assertEquals(listOf("second"), events)
    }

    @Test
    fun softKeyBarAnnouncesEachLabelExactlyOnceWithoutBarStateDescription() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "announce_once",
                left = SoftKeyAction("Options") {},
                center = SoftKeyAction("Select", legendOnly = true),
                right = SoftKeyAction("Back") {},
            ),
        )
        composeRule.setContent {
            KeypadTestShell(softKeyHost) {
                SoftKeyBar(registry = softKeyHost)
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        // Each label is exposed once, by its own Text node; a joined bar-level
        // stateDescription would repeat all three during TalkBack traversal.
        val barConfig = composeRule.onNodeWithTag("soft_key_bar")
            .fetchSemanticsNode().config
        assertFalse(barConfig.contains(SemanticsProperties.StateDescription))
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Options")
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Select")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")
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
                            paneTitle = "Modal Dialog",
                            onDismissRequest = { dismissedCount++ },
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
    fun visualLensHostCropSoftKeysEmitSingleDrawerCloseOnDismissAndReturnToSheet() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        val sounds = mutableListOf<UiInteractionSound>()
        var showLens by mutableStateOf(true)
        var scanCount = 0
        var dismissCount = 0
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine {
                scanCount++
                "Sign Result"
            },
            qrEngine = VisualLensQrEngine { null },
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (showLens) {
                        VisualLensHost(
                            host = app.host,
                            target = VisualLensSessionTarget.ViewportLens,
                            surfaceViewProvider = { null },
                            onDismiss = {
                                dismissCount++
                                showLens = false
                            },
                            scannerOverride = scanner,
                            captureSnapshot = { Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888) },
                        )
                    }
                }
            }
        }

        // 1. Initial crop overlay (Loading state): SOFT_RIGHT dismisses with a single DRAWER_CLOSE.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_crop_overlay").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        sounds.clear()

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertFalse(showLens)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)

        // 2. Re-open, scan to VisualLensSheet, re-open crop overlay, then SOFT_RIGHT returns to sheet.
        sounds.clear()
        composeRule.runOnUiThread { showLens = true }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_crop_overlay").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        sounds.clear()

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertEquals(1, scanCount)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)

        // Re-open crop overlay from sheet (prior scan state exists).
        composeRule.onNodeWithTag("visual_lens_source_crop").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_crop_overlay").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        sounds.clear()

        // SOFT_RIGHT returns to VisualLensSheet without dismissing VisualLensHost.
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertTrue(showLens)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedDropdownMenuPopupAndExposedDropdownDismissOnSoftRightAndRestoreParentBar() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var parentBackCount = 0
        var dropdownExpanded by mutableStateOf(true)
        var popupOpen by mutableStateOf(false)
        var exposedExpanded by mutableStateOf(false)
        var dropdownDismissed = 0
        var popupDismissed = 0
        var exposedDismissed = 0
        var dropdownCoordinator: DpadCaptureCoordinator? = null
        var popupCoordinator: DpadCaptureCoordinator? = null
        var exposedCoordinator: DpadCaptureCoordinator? = null

        composeRule.setContent {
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
                        dropdownCoordinator = LocalDpadCaptureCoordinator.current
                        ThemedDropdownMenuItem(
                            text = { Text("Item 1") },
                            onClick = {},
                            modifier = Modifier.testTag("popup_dropdown_item"),
                        )
                    }
                    if (popupOpen) {
                        ThemedPopup(
                            onDismissRequest = {
                                popupDismissed++
                                popupOpen = false
                            },
                        ) {
                            popupCoordinator = LocalDpadCaptureCoordinator.current
                            Text(
                                text = "Popup Content",
                                modifier = Modifier
                                    .linkpointFocusable()
                                    .testTag("popup_custom_item"),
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
                            exposedCoordinator = LocalDpadCaptureCoordinator.current
                            ThemedDropdownMenuItem(
                                text = { Text("Exposed Option") },
                                onClick = {},
                                modifier = Modifier.testTag("popup_exposed_item"),
                            )
                        }
                    }
                }
            }
        }

        // 1. ThemedDropdownMenu
        assertNotNull(dropdownCoordinator)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        assertTrue(softKeyHost.activeEntry.value?.center?.legendOnly == true)
        val _ = composeRule.onNodeWithTag("popup_dropdown_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dropdownDismissed)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // 2. ThemedPopup
        composeRule.runOnUiThread { popupOpen = true }
        composeRule.waitForIdle()
        assertNotNull(popupCoordinator)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        val _ = composeRule.onNodeWithTag("popup_custom_item").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("popup_custom_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, popupDismissed)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // 3. ThemedExposedDropdownMenu
        composeRule.runOnUiThread { exposedExpanded = true }
        composeRule.waitForIdle()
        assertNotNull(exposedCoordinator)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        val _ = composeRule.onNodeWithTag("popup_exposed_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, exposedDismissed)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
    }

    @Test
    fun themedTextFieldAutomaticallyBlocksSoftKeyModalDismissalWhileFocused() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.textInputFocused || worldInput.captureListener != null },
        )
        var showDialog by mutableStateOf(true)
        var dialogDismissed = 0
        var query by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (showDialog) {
                        ThemedDialog(
                            title = "Search Modal",
                            onDismissRequest = {
                                dialogDismissed++
                                showDialog = false
                            },
                        ) {
                            Column {
                                ThemedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    modifier = Modifier.testTag("modal_auto_guarded_input"),
                                )
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("modal_other_button"),
                                ) {
                                    Text("Apply")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Focus the ThemedTextField — soft-key blocking should activate automatically.
        val _ = composeRule.onNodeWithTag("modal_auto_guarded_input").performClick()
        composeRule.waitForIdle()
        assertTrue(worldInput.textInputFocused)
        assertTrue(softKeyHost.isTextInputFocused.value)

        // Pressing KEYCODE_SOFT_RIGHT while focused must NOT dismiss the dialog.
        val _ = composeRule.onNodeWithTag("modal_auto_guarded_input").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(0, dialogDismissed)
        assertTrue(showDialog)

        // Moving focus to another control releases the guard so KEYCODE_SOFT_RIGHT dismisses.
        val _ = composeRule.onNodeWithTag("modal_other_button").requestFocus()
        composeRule.waitForIdle()
        assertFalse(worldInput.textInputFocused)
        assertFalse(softKeyHost.isTextInputFocused.value)

        val _ = composeRule.onNodeWithTag("modal_other_button").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, dialogDismissed)
        assertFalse(showDialog)
    }

    @Test
    fun wardrobeHygieneDrawerRegistersSoftKeysAndDismissesWithoutClosingParentSheet() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var parentSheetClosed = 0
        var drawerOpen by mutableStateOf(true)
        var drawerClosed = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = null,
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = SoftKeyAction("Close") { parentSheetClosed++ },
                )
                if (drawerOpen) {
                    WardrobeHygieneDrawer(
                        report = WardrobeHygieneReport(
                            brokenLinks = emptyList(),
                            emptyFolders = emptyList(),
                            duplicateGroups = emptyList(),
                            unwornOutfits = emptyList(),
                            isCrawlComplete = true,
                        ),
                        isConnected = true,
                        isCleaning = false,
                        onClose = {
                            drawerClosed++
                            drawerOpen = false
                        },
                        onConfirmCleanBrokenLinks = {},
                        onConfirmDeleteEmptyFolders = {},
                        onConfirmCleanAll = { _, _ -> },
                    )
                }
            }
        }

        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        assertTrue(softKeyHost.activeEntry.value?.center?.legendOnly == true)

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()

        assertEquals(1, drawerClosed)
        assertEquals(0, parentSheetClosed)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
    }

    @Test
    fun softKeyBarAt320dpAndTwoXFontScaleReallocatesBlankSlotSpaceWithoutClipping() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "blank_left_scale_test",
                left = null,
                center = SoftKeyAction("Select", legendOnly = true),
                right = SoftKeyAction("Cancel") {},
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

        assertEquals("Blank left slot must not reserve horizontal width", 0.dp, leftBounds.width)
        assertTrue("Center label must fit inside SoftKeyBar", centerBounds.left >= barBounds.left && centerBounds.right <= barBounds.right)
        assertTrue("Right label must fit inside SoftKeyBar", rightBounds.left >= barBounds.left && rightBounds.right <= barBounds.right)
        assertTrue(
            "Center and right labels must not overlap (center.right=${centerBounds.right}, right.left=${rightBounds.left})",
            centerBounds.right <= rightBounds.left,
        )
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Select")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Cancel")
    }

    @Test
    fun readOnlyThemedTextFieldDoesNotAcquireTextInputFocusInStandardOrRetroModeAndReleasesOnToggle() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
        )
        var layoutPack by mutableStateOf(LayoutPacks.DEFAULT)
        var dynamicReadOnly by mutableStateOf(false)
        var textValue by mutableStateOf("Home")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWorldInputController provides worldInput,
                LocalKeypadMode provides activeKeypadMode,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = layoutPack,
                ) {
                    Column {
                        ThemedTextField(
                            value = textValue,
                            onValueChange = { textValue = it },
                            readOnly = true,
                            singleLine = true,
                            modifier = Modifier.testTag("readonly_themed_field"),
                        )
                        ThemedTextField(
                            value = textValue,
                            onValueChange = { textValue = it },
                            readOnly = dynamicReadOnly,
                            singleLine = true,
                            modifier = Modifier.testTag("dynamic_readonly_field"),
                        )
                    }
                }
            }
        }

        // Standard mode: focusing a read-only ThemedTextField must not acquire text-input focus locks.
        val _ = composeRule.onNodeWithTag("readonly_themed_field").performClick()
        composeRule.waitForIdle()
        assertFalse(softKeyHost.isTextInputFocused.value)
        assertFalse(worldInput.textInputFocused)

        // Retro-bevel mode (WIN95): focusing a read-only ThemedTextField must also leave locks false.
        composeRule.runOnUiThread { layoutPack = LayoutPacks.WIN95 }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("readonly_themed_field").performClick()
        composeRule.waitForIdle()
        assertFalse(softKeyHost.isTextInputFocused.value)
        assertFalse(worldInput.textInputFocused)

        // Dynamic transition from readOnly = false to readOnly = true must release both focus locks via onDetach.
        val _ = composeRule.onNodeWithTag("dynamic_readonly_field").performClick()
        composeRule.waitForIdle()
        assertTrue(softKeyHost.isTextInputFocused.value)
        assertTrue(worldInput.textInputFocused)

        composeRule.runOnUiThread { dynamicReadOnly = true }
        composeRule.waitForIdle()
        assertFalse(softKeyHost.isTextInputFocused.value)
        assertFalse(worldInput.textInputFocused)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun exposedDropdownFromReadOnlyThemedTextFieldDismissesOnSoftRightAndRestoresParentBar() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
        )
        var parentBackCount = 0
        var expanded by mutableStateOf(false)
        var dismissedCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") {},
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back") { parentBackCount++ },
                    )
                    ThemedExposedDropdownMenuBox(
                        expanded = expanded,
                        onExpandedChange = { expanded = it },
                    ) {
                        ThemedTextField(
                            value = "Last Location",
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .testTag("readonly_picker_anchor"),
                        )
                        ThemedExposedDropdownMenu(
                            expanded = expanded,
                            onDismissRequest = {
                                dismissedCount++
                                expanded = false
                            },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text("Home") },
                                onClick = {},
                                modifier = Modifier.testTag("readonly_picker_item"),
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("readonly_picker_anchor").performClick()
        composeRule.waitForIdle()
        assertTrue(expanded)
        assertFalse(softKeyHost.isTextInputFocused.value)
        assertFalse(worldInput.textInputFocused)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        val _ = composeRule.onNodeWithTag("readonly_picker_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()

        assertFalse(expanded)
        assertEquals(1, dismissedCount)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
    }

    @Test
    fun themedDropdownOpenedOverFocusedEditableFieldDismissesOnSoftRight() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
        )
        var parentBackCount = 0
        var dropdownExpanded by mutableStateOf(false)
        var dropdownDismissed = 0
        var query by mutableStateOf("hello")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") {},
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back") { parentBackCount++ },
                    )
                    Column {
                        ThemedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            modifier = Modifier.testTag("parent_editable_field"),
                        )
                        ThemedDropdownMenu(
                            expanded = dropdownExpanded,
                            onDismissRequest = {
                                dropdownDismissed++
                                dropdownExpanded = false
                            },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text("Action 1") },
                                onClick = {},
                                modifier = Modifier.testTag("dropdown_over_editor_item"),
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("parent_editable_field").performClick()
        composeRule.waitForIdle()
        assertTrue(softKeyHost.isTextInputFocused.value)
        assertTrue(worldInput.textInputFocused)

        composeRule.runOnUiThread { dropdownExpanded = true }
        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        val _ = composeRule.onNodeWithTag("dropdown_over_editor_item").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()

        assertFalse(dropdownExpanded)
        assertEquals(1, dropdownDismissed)
        assertEquals(0, parentBackCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
    }

    @Test
    fun editableFieldInsidePopupAndRebindCaptureBlockSoftRightDismissal() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
        )
        var popupOpen by mutableStateOf(true)
        var popupDismissed = 0
        var popupQuery by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (popupOpen) {
                        ThemedPopup(
                            onDismissRequest = {
                                popupDismissed++
                                popupOpen = false
                            },
                        ) {
                            Column {
                                ThemedTextField(
                                    value = popupQuery,
                                    onValueChange = { popupQuery = it },
                                    singleLine = true,
                                    modifier = Modifier.testTag("popup_editable_input"),
                                )
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("popup_action_button"),
                                ) {
                                    Text("Done")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Focus the editable text field inside the popup while key-rebind capture is active — dismissal must be blocked.
        val _ = composeRule.onNodeWithTag("popup_editable_input").performClick()
        composeRule.waitForIdle()
        assertTrue(softKeyHost.isTextInputFocused.value)
        assertTrue(worldInput.textInputFocused)
        worldInput.captureListener = {}
        val _ = composeRule.onNodeWithTag("popup_editable_input").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(0, popupDismissed)
        assertTrue(popupOpen)

        // Clearing key-rebind capture allows KEYCODE_SOFT_RIGHT to dismiss the popup from the focused text field when IME is hidden.
        worldInput.captureListener = null
        val _ = composeRule.onNodeWithTag("popup_editable_input").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals(1, popupDismissed)
        assertFalse(popupOpen)
    }

    private class SoftKeyTestBackOwner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle
            get() = registry
        override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
    }

    @Test
    fun nestedPredictiveBackContentHostsPushDispatchAndPopInLifoOrder() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        val backOwner = SoftKeyTestBackOwner()
        var tabOptionsCount = 0
        var tabBackCount = 0
        var outerOpen by mutableStateOf(true)
        var innerOpen by mutableStateOf(true)
        var outerBackCount = 0
        var innerBackCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides backOwner) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") { tabOptionsCount++ },
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back") { tabBackCount++ },
                    )
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            if (outerOpen) {
                                PredictiveBackContentHost(
                                    enabled = true,
                                    onBack = {
                                        outerBackCount++
                                        outerOpen = false
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Text("Outer Sub-screen")
                                    if (innerOpen) {
                                        PredictiveBackContentHost(
                                            enabled = true,
                                            onBack = {
                                                innerBackCount++
                                                innerOpen = false
                                            },
                                            modifier = Modifier.fillMaxSize(),
                                        ) {
                                            Text("Inner Sub-screen")
                                        }
                                    }
                                }
                            }
                        }
                        SoftKeyBar(applySystemBarPadding = false)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Select")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")

        // First RSK press closes the innermost sub-screen only.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, innerBackCount)
        assertEquals(0, outerBackCount)
        assertEquals(0, tabBackCount)
        assertFalse(innerOpen)
        assertTrue(outerOpen)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // Second RSK press closes the outer sub-screen and restores the shell tab entry.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, outerBackCount)
        assertEquals(0, tabBackCount)
        assertFalse(outerOpen)
        assertEquals("Options", softKeyHost.activeEntry.value?.left?.label)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // Third RSK press reaches the underlying tab entry.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, tabBackCount)
        assertEquals(0, tabOptionsCount)
    }

    @Test
    fun parcelDirtyBackGuardInterceptsRightSoftKeyOpensDiscardDialogAndNavigatesBackOnConfirm() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        val backOwner = SoftKeyTestBackOwner()
        var tabBackCount = 0
        var parcelOpen by mutableStateOf(true)
        var hasDirtyFields by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides backOwner) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") {},
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back") { tabBackCount++ },
                    )
                    if (parcelOpen) {
                        PredictiveBackContentHost(
                            enabled = true,
                            onBack = { parcelOpen = false },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            ParcelDirtyBackGuard(
                                hasDirtyFields = hasDirtyFields,
                                saving = false,
                                onDiscard = { hasDirtyFields = false },
                            )
                            Text("Parcel Admin", modifier = Modifier.testTag("parcel_admin_test_content"))
                        }
                    }
                }
            }
        }

        // Pressing RSK while dirty must open ConfirmDiscardChangesDialog instead of exiting.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_discard_keep_editing").assertIsDisplayed()
        assertTrue(parcelOpen)
        assertTrue(hasDirtyFields)
        assertEquals(0, tabBackCount)

        // Keeping edits closes the dialog and leaves the parcel screen dirty and active.
        val _ = composeRule.onNodeWithTag("parcel_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_discard_confirm").assertDoesNotExist()
        assertTrue(parcelOpen)
        assertTrue(hasDirtyFields)

        // Pressing RSK again opens the dialog; confirming discard clears dirty state and navigates back.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(hasDirtyFields)
        assertFalse("Confirming discard must navigate back out of Parcel Admin", parcelOpen)
        assertEquals(0, tabBackCount)
        assertEquals("Options", softKeyHost.activeEntry.value?.left?.label)
    }

    @Test
    fun backHandlerWithSoftKeyBindsRightSoftKeyStandaloneAndPreservesModalEntryWhenOptedOut() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        val backOwner = SoftKeyTestBackOwner()
        var embeddedInModal by mutableStateOf(false)
        var modalCloseCount = 0
        var childBackCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides backOwner) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = null,
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Close") { modalCloseCount++ },
                    )
                    BackHandlerWithSoftKey(
                        registerSoftKeys = !embeddedInModal,
                        onBack = { childBackCount++ },
                    )
                    Text("Auto-Replace Settings")
                }
            }
        }

        // Standalone mode registers Back on the right soft key and dispatches to child onBack.
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, childBackCount)
        assertEquals(0, modalCloseCount)

        // Modal-embedded mode preserves the parent modal soft-key entry while still handling system back.
        composeRule.runOnUiThread {
            embeddedInModal = true
        }
        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, modalCloseCount)
        assertEquals(1, childBackCount)

        composeRule.runOnUiThread {
            backOwner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, childBackCount)
    }

    @Test
    fun focusedThemedTextFieldInsideThemedDialogDismissesOnSoftRightWhenImeHidden() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
        )
        var showDialog by mutableStateOf(true)
        var dialogDismissed = 0
        var query by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (showDialog) {
                        ThemedDialog(
                            title = "Material Editor",
                            onDismissRequest = {
                                dialogDismissed++
                                showDialog = false
                            },
                        ) {
                            ThemedTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                modifier = Modifier.testTag("dialog_focused_text_field"),
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        val _ = composeRule.onNodeWithTag("dialog_focused_text_field").performClick()
        composeRule.waitForIdle()
        assertTrue(worldInput.textInputFocused)
        assertTrue(softKeyHost.isTextInputFocused.value)

        val _ = composeRule.onNodeWithTag("dialog_focused_text_field").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()

        assertEquals(1, dialogDismissed)
        assertFalse(showDialog)
        assertFalse(worldInput.textInputFocused)
        assertFalse(softKeyHost.isTextInputFocused.value)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun focusedThemedTextFieldInsideThemedBottomSheetDismissesOnSoftRightWhenImeHidden() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
        )
        var showSheet by mutableStateOf(true)
        var sheetDismissed = 0
        var command by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (showSheet) {
                        ThemedBottomSheet(
                            title = "Debug Console",
                            onDismissRequest = {
                                sheetDismissed++
                                showSheet = false
                            },
                        ) {
                            ThemedTextField(
                                value = command,
                                onValueChange = { command = it },
                                singleLine = true,
                                modifier = Modifier.testTag("sheet_focused_text_field"),
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        val _ = composeRule.onNodeWithTag("sheet_focused_text_field").performClick()
        composeRule.waitForIdle()
        assertTrue(worldInput.textInputFocused)
        assertTrue(softKeyHost.isTextInputFocused.value)

        val _ = composeRule.onNodeWithTag("sheet_focused_text_field").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()

        assertEquals(1, sheetDismissed)
        assertFalse(showSheet)
        assertFalse(worldInput.textInputFocused)
        assertFalse(softKeyHost.isTextInputFocused.value)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun rightSoftKeyExitsDpadCaptureBeforeDismissingModalsPopupsAndActivityControls() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var activeHost by mutableStateOf("dialog")
        var captured by mutableStateOf(false)
        var hostDismissCount = 0
        var parentLeftCount = 0
        var parentRightCount = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") { parentLeftCount++ },
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = SoftKeyAction("Exit") { parentRightCount++ },
                )
                Column(Modifier.fillMaxSize()) {
                    when (activeHost) {
                        "dialog" -> ThemedDialog(
                            title = "Capture Dialog",
                            onDismissRequest = { hostDismissCount++ },
                            softKeyLeft = SoftKeyAction("Dialog Options") { parentLeftCount++ },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .linkpointDpadCapture(
                                        onCaptureChanged = { captured = it },
                                        onCapturedKeyEvent = { true },
                                    )
                                    .testTag("capture_host_control"),
                            )
                        }

                        "sheet" -> ThemedBottomSheet(
                            title = "Capture Sheet",
                            onDismissRequest = { hostDismissCount++ },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .linkpointDpadCapture(
                                        onCaptureChanged = { captured = it },
                                        onCapturedKeyEvent = { true },
                                    )
                                    .testTag("capture_host_control"),
                            )
                        }

                        "overlay" -> AccessibleModalOverlayHost(
                            paneTitle = "Capture Overlay",
                            overlayTestTag = "capture_modal_overlay",
                            onDismiss = { hostDismissCount++ },
                            softKeyLeft = SoftKeyAction("Overlay Options") { parentLeftCount++ },
                        ) { _, _ ->
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .linkpointDpadCapture(
                                        onCaptureChanged = { captured = it },
                                        onCapturedKeyEvent = { true },
                                    )
                                    .testTag("capture_host_control"),
                            )
                        }

                        "popup" -> ThemedPopup(
                            onDismissRequest = { hostDismissCount++ },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .linkpointDpadCapture(
                                        onCaptureChanged = { captured = it },
                                        onCapturedKeyEvent = { true },
                                    )
                                    .testTag("capture_host_control"),
                            )
                        }

                        "activity" -> {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .linkpointDpadCapture(
                                        onCaptureChanged = { captured = it },
                                        onCapturedKeyEvent = { true },
                                    )
                                    .testTag("capture_host_control"),
                            )
                            SoftKeyBar(registry = softKeyHost, applySystemBarPadding = false)
                        }
                    }
                }
            }
        }

        val hosts = listOf(
            Triple("dialog", "Close", "modal_soft_key_right"),
            Triple("sheet", "Close", "modal_soft_key_right"),
            Triple("overlay", "Close", "modal_soft_key_right"),
            Triple("popup", "Close", null),
            Triple("activity", "Exit", "soft_key_right"),
        )
        hosts.forEach { (hostName, expectedParentLabel, barRightTag) ->
            hostDismissCount = 0
            parentLeftCount = 0
            parentRightCount = 0
            captured = false
            composeRule.runOnUiThread { activeHost = hostName }
            composeRule.waitForIdle()

            assertEquals(
                "Expected parent right label for $hostName before capture",
                expectedParentLabel,
                softKeyHost.activeEntry.value?.right?.label,
            )

            // Focus control and enter D-pad capture mode via DPAD_CENTER.
            val control = composeRule.onNodeWithTag("capture_host_control")
            val _ = control.requestFocus()
            composeRule.waitForIdle()
            val _ = control.performKeyPress(
                ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)),
            )
            val _ = control.performKeyPress(
                ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)),
            )
            composeRule.waitForIdle()
            assertTrue("Expected capture active in $hostName", captured)
            assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
            if (barRightTag != null) {
                val _ = composeRule.onNodeWithTag(barRightTag).assertTextEquals("Back")
            }

            // While captured, SOFT_LEFT and MENU must not invoke parent left actions.
            composeRule.runOnUiThread {
                assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
                assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN))
            }
            composeRule.waitForIdle()
            assertEquals("Parent left action must be blocked during capture in $hostName", 0, parentLeftCount)

            // First SOFT_RIGHT (DOWN + UP) exits capture without dismissing the host.
            if (hostName == "activity") {
                composeRule.runOnUiThread {
                    assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
                }
                composeRule.waitForIdle()
                composeRule.runOnUiThread {
                    assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_UP))
                }
            } else {
                val _ = control.performKeyPress(
                    ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
                )
                composeRule.waitForIdle()
                val _ = control.performKeyPress(
                    ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT)),
                )
            }
            composeRule.waitForIdle()

            assertFalse("First SOFT_RIGHT must exit capture in $hostName", captured)
            assertEquals("First SOFT_RIGHT must not dismiss $hostName", 0, hostDismissCount)
            assertEquals("First SOFT_RIGHT must not invoke parent right in $hostName", 0, parentRightCount)
            assertEquals(expectedParentLabel, softKeyHost.activeEntry.value?.right?.label)
            if (barRightTag != null) {
                val _ = composeRule.onNodeWithTag(barRightTag).assertTextEquals(expectedParentLabel)
            }

            // Second SOFT_RIGHT dismisses the modal/popup or invokes the Activity screen right soft key.
            if (hostName == "activity") {
                composeRule.runOnUiThread {
                    assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
                    assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_UP))
                }
                composeRule.waitForIdle()
                assertEquals(1, parentRightCount)
            } else {
                val _ = control.performKeyPress(
                    ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
                )
                val _ = control.performKeyPress(
                    ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT)),
                )
                composeRule.waitForIdle()
                assertEquals("Second SOFT_RIGHT must dismiss $hostName", 1, hostDismissCount)
            }
        }
    }

    @Test
    fun softKeyHostConsumesActionUpAfterActionDownPopsLastEntry() {
        val softKeyHost = SoftKeyHost()
        var exited = 0
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "capture_only",
                right = SoftKeyAction("Back") {
                    exited++
                    softKeyHost.pop("capture_only")
                },
            ),
        )

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, exited)
        assertEquals(0, softKeyHost.depth)
        assertTrue(
            "Repeat ACTION_DOWN after popping last entry must remain consumed",
            softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, repeatCount = 1),
        )
        assertTrue(
            "Paired ACTION_UP after ACTION_DOWN pops last entry must be consumed",
            softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_UP),
        )
        assertFalse(
            "Unpaired subsequent ACTION_UP with empty stack must not be consumed",
            softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_UP),
        )
    }

    @Test
    fun slurlWebViewRegistersRightSoftKeyWhenHistoryCanGoBack() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        val controller = SlurlWebViewController()
        var parentCloseCount = 0
        var webViewGoBackCount = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    right = SoftKeyAction("Close") { parentCloseCount++ },
                )
                SlurlWebView(
                    url = "https://example.com/splash",
                    reloadKey = "initial",
                    onSlurlSelected = {},
                    controller = controller,
                )
            }
        }

        // Initially canGoBack is false, so parent Close soft key stays active.
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // When WebView history becomes available, right soft key switches to Back and invokes controller.goBack().
        composeRule.runOnUiThread {
            controller.onGoBack = {
                webViewGoBackCount++
                controller.canGoBack = false
            }
            controller.canGoBack = true
        }
        composeRule.waitForIdle()
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_UP))
        }
        composeRule.waitForIdle()
        assertEquals(1, webViewGoBackCount)
        assertEquals(0, parentCloseCount)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
    }

    @Test
    fun softKeyBarClampsToBookLeadingPaneAcrossShellNonShellAndZenInLtrRtlFlatAndTabletop() {
        RuntimeEnvironment.setQualifiers("w840dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var hostMode by mutableStateOf("shell_no_rail")
        var activePosture by mutableStateOf(WindowPostureState.FLAT)
        var activeDirection by mutableStateOf(LayoutDirection.Ltr)
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(
                LocalWindowPosture provides activePosture,
                LocalLayoutDirection provides activeDirection,
            ) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") {},
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back") {},
                    )
                    when (hostMode) {
                        "shell_no_rail", "shell_with_rail" -> {
                            val useStartRail = hostMode == "shell_with_rail"
                            val state = ShellChromeState(
                                title = "Welcome Hub",
                                subtitle = "128, 128, 25",
                                balance = "L$1,000",
                                isWide = useStartRail,
                                isCompactHeight = false,
                                viewportWidthDp = 840.dp,
                                splitMode = SplitCockpitMode.BOOK,
                                snack = SnackbarHostState(),
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = LocalLinkpointLayout.current,
                                look = LocalLinkpointLook.current,
                                packGeometry = LpLayoutModel.geometryFor(LayoutPacks.DEFAULT.key),
                            )
                            Row(modifier = Modifier.fillMaxSize()) {
                                if (useStartRail) {
                                    Box(modifier = Modifier.width(84.dp).fillMaxHeight())
                                }
                                ShellScaffoldFrame(
                                    state = state,
                                    modifier = Modifier.weight(1f),
                                    consumeStartInsetForRail = useStartRail,
                                ) {
                                    Text("Shell Body")
                                }
                            }
                        }

                        "non_shell" -> {
                            NonShellSoftKeyBarHost {
                                Text("Login Screen")
                            }
                        }

                        "zen" -> {
                            Scaffold(
                                bottomBar = { SoftKeyBar() },
                                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                            ) { _ ->
                                Text("Zen World")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = (410f * densityScale).toInt(),
                top = 0,
                right = (430f * densityScale).toInt(),
                bottom = (900f * densityScale).toInt(),
            ),
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = 0,
                top = (440f * densityScale).toInt(),
                right = (840f * densityScale).toInt(),
                bottom = (460f * densityScale).toInt(),
            ),
        )

        for (mode in listOf("shell_no_rail", "non_shell", "zen")) {
            composeRule.runOnUiThread {
                hostMode = mode
                activePosture = bookPosture
                activeDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val ltrBar = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
            val ltrCenter = composeRule.onNodeWithTag("soft_key_center").getUnclippedBoundsInRoot()
            assertTrue(
                "$mode BOOK LTR soft_key_bar ($ltrBar) must stay in [0..410dp]",
                ltrBar.left.value >= -1.5f && ltrBar.right.value <= 411.5f,
            )
            assertTrue(
                "$mode BOOK LTR soft_key_center ($ltrCenter) must not cross hinge [410..430dp]",
                ltrCenter.right.value <= 411.5f,
            )

            composeRule.runOnUiThread {
                activeDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()
            val rtlBar = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
            val rtlCenter = composeRule.onNodeWithTag("soft_key_center").getUnclippedBoundsInRoot()
            assertTrue(
                "$mode BOOK RTL soft_key_bar ($rtlBar) must mirror to [430..840dp]",
                rtlBar.left.value >= 428.5f && rtlBar.right.value <= 841.5f,
            )
            assertTrue(
                "$mode BOOK RTL soft_key_center ($rtlCenter) must not cross hinge [410..430dp]",
                rtlCenter.left.value >= 428.5f,
            )

            composeRule.runOnUiThread {
                activePosture = WindowPostureState.FLAT
                activeDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val flatBar = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "$mode FLAT soft_key_bar ($flatBar) must remain full-width",
                flatBar.width.value >= 800f,
            )

            composeRule.runOnUiThread {
                activePosture = tabletopPosture
                activeDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val tabletopBar = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "$mode TABLETOP soft_key_bar ($tabletopBar) must remain full-width and below hinge",
                tabletopBar.width.value >= 800f && tabletopBar.top.value >= 458.5f,
            )
        }

        // Wide-BOOK shell with 84dp docked start rail subtracts rail offset in LTR and RTL.
        composeRule.runOnUiThread {
            hostMode = "shell_with_rail"
            activePosture = bookPosture
            activeDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        val railLtrBar = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "shell_with_rail BOOK LTR soft_key_bar ($railLtrBar) must stay in [84..410dp]",
            railLtrBar.left.value >= 82.5f && railLtrBar.right.value <= 411.5f,
        )

        composeRule.runOnUiThread {
            activeDirection = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        val railRtlBar = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "shell_with_rail BOOK RTL soft_key_bar ($railRtlBar) must stay in [430..756dp]",
            railRtlBar.left.value >= 428.5f && railRtlBar.right.value <= 757.5f,
        )
    }

    @Test
    fun modalSoftKeyBarStaysInsideHingeSafePaneForAccessibleOverlayAndThemedDialogInBookFlatAndTabletop() {
        RuntimeEnvironment.setQualifiers("w840dp-h900dp-port")
        val softKeyHost = SoftKeyHost()
        var modalHostMode by mutableStateOf("accessible_overlay")
        var activePosture by mutableStateOf(WindowPostureState.FLAT)
        var activeDirection by mutableStateOf(LayoutDirection.Ltr)
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(
                LocalWindowPosture provides activePosture,
                LocalLayoutDirection provides activeDirection,
            ) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    when (modalHostMode) {
                        "accessible_overlay" -> {
                            AccessibleModalOverlayHost(
                                paneTitle = "BOOK Overlay",
                                overlayTestTag = "book_accessible_overlay",
                                onDismiss = {},
                            ) { headerFocusRequester, _ ->
                                Text(
                                    text = "Overlay Content",
                                    modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                                )
                            }
                        }

                        "themed_modal_dialog" -> {
                            ThemedModalDialog(
                                onDismissRequest = {},
                                paneTitle = "BOOK Dialog",
                            ) { _ ->
                                Text("Dialog Body")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = (410f * densityScale).toInt(),
                top = 0,
                right = (430f * densityScale).toInt(),
                bottom = (900f * densityScale).toInt(),
            ),
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = 0,
                top = (440f * densityScale).toInt(),
                right = (840f * densityScale).toInt(),
                bottom = (460f * densityScale).toInt(),
            ),
        )

        for (mode in listOf("accessible_overlay", "themed_modal_dialog")) {
            // BOOK LTR: modal sits in trailing (physical right) pane [430..840dp].
            composeRule.runOnUiThread {
                modalHostMode = mode
                activePosture = bookPosture
                activeDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val bookLtrBounds = composeRule.onNodeWithTag("modal_soft_key_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "$mode BOOK LTR modal_soft_key_bar ($bookLtrBounds) must stay in trailing pane [430..840dp]",
                bookLtrBounds.left.value >= 428.5f && bookLtrBounds.right.value <= 841.5f,
            )

            // BOOK RTL: modal sits in trailing (physical left) pane [0..410dp].
            composeRule.runOnUiThread {
                activeDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()
            val bookRtlBounds = composeRule.onNodeWithTag("modal_soft_key_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "$mode BOOK RTL modal_soft_key_bar ($bookRtlBounds) must stay in trailing pane [0..410dp]",
                bookRtlBounds.left.value >= -1.5f && bookRtlBounds.right.value <= 411.5f,
            )

            // TABLETOP: modal sits in lower pane below horizontal hinge [460..900dp].
            composeRule.runOnUiThread {
                activePosture = tabletopPosture
                activeDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val tabletopBounds = composeRule.onNodeWithTag("modal_soft_key_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "$mode TABLETOP modal_soft_key_bar ($tabletopBounds) must stay below hinge [440..460dp]",
                tabletopBounds.top.value >= 458.5f,
            )

            // FLAT: renders cleanly with no hinge clipping.
            composeRule.runOnUiThread {
                activePosture = WindowPostureState.FLAT
                activeDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        }
    }

    @Test
    fun softKeyBarDimsDefaultBlockedActionsDuringInternalAndExternalTextFocusWhileOptInRightRemainsActive() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        var leftCount = 0
        var rightCount = 0

        fun slotTextColor(tag: String): androidx.compose.ui.graphics.Color {
            val layouts = mutableListOf<TextLayoutResult>()
            val action = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult on $tag", action.action?.invoke(layouts) == true)
            return layouts.first().layoutInput.style.color
        }

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") { leftCount++ },
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = SoftKeyAction("Close", allowDuringTextInput = true) { rightCount++ },
                )
                SoftKeyBar(registry = softKeyHost, applySystemBarPadding = false)
            }
        }

        composeRule.waitForIdle()
        val activeLeftColor = slotTextColor("soft_key_left")
        val activeRightColor = slotTextColor("soft_key_right")
        assertEquals(activeLeftColor, activeRightColor)

        // Internal Compose text-input focus dims default left action and blocks it, while keeping opted-in right active.
        composeRule.runOnUiThread { softKeyHost.acquireTextInputFocus() }
        composeRule.waitForIdle()
        val disabledLeftColor = slotTextColor("soft_key_left")
        assertTrue("Expected default left action to switch to disabled color", disabledLeftColor != activeLeftColor)
        assertEquals(activeRightColor, slotTextColor("soft_key_right"))
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertEquals(0, leftCount)
        assertEquals(1, rightCount)

        composeRule.runOnUiThread { softKeyHost.releaseTextInputFocus() }
        composeRule.waitForIdle()
        assertEquals(activeLeftColor, slotTextColor("soft_key_left"))
        assertEquals(activeRightColor, slotTextColor("soft_key_right"))

        // External WorldInputController focus also dims default left action in SoftKeyBar and blocks it.
        var externalFocusLease: WorldInputController.TextInputFocusLease? = null
        composeRule.runOnUiThread { externalFocusLease = worldInput.acquireTextInputFocus() }
        composeRule.waitForIdle()
        assertEquals(disabledLeftColor, slotTextColor("soft_key_left"))
        assertEquals(activeRightColor, slotTextColor("soft_key_right"))
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertEquals(0, leftCount)
        assertEquals(2, rightCount)

        composeRule.runOnUiThread { externalFocusLease?.release() }
        composeRule.waitForIdle()
        assertEquals(activeLeftColor, slotTextColor("soft_key_left"))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertEquals(1, leftCount)
    }

    @Test
    fun inlineTranscriptSearchBarFocusUpdatesSoftKeyHostAndBlocksDefaultSoftKeys() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        var query by mutableStateOf("")
        var leftCount = 0
        var rightCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") { leftCount++ },
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back", allowDuringTextInput = true) { rightCount++ },
                    )
                    Column {
                        InlineTranscriptSearchBar(
                            visible = true,
                            query = query,
                            onQueryChange = { query = it },
                            activeMatchIndex = 0,
                            totalMatches = 0,
                            onPrevious = {},
                            onNext = {},
                            onClose = {},
                            worldInput = worldInput,
                            testTagPrefix = "transcript",
                        )
                        SoftKeyBar(registry = softKeyHost, applySystemBarPadding = false)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("transcript_search_input").performClick()
        composeRule.waitForIdle()

        assertTrue("InlineTranscriptSearchBar must register focus with WorldInputController", worldInput.textInputFocused)
        assertTrue("InlineTranscriptSearchBar must register focus with SoftKeyHost", softKeyHost.isTextInputFocused.value)
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertEquals(0, leftCount)
        assertEquals(1, rightCount)
    }

    @Test
    fun dispatchSoftKeyIfEligibleBlocksDefaultActionsAndDispatchesOptInRightDuringTextInputFocus() {
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        var leftInvoked = 0
        var rightInvoked = 0
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "modal",
                left = SoftKeyAction("Options") { leftInvoked++ },
                right = SoftKeyAction("Close", allowDuringTextInput = true) { rightInvoked++ },
            ),
        )

        val focusLease = worldInput.acquireTextInputFocus()
        assertFalse(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = null,
                isImeVisible = false,
            ),
        )
        assertFalse(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = null,
                isImeVisible = false,
            ),
        )
        assertTrue(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = null,
                isImeVisible = false,
            ),
        )
        assertEquals(0, leftInvoked)
        assertEquals(1, rightInvoked)

        // Visible IME blocks default left/menu actions while allowing opted-in right-soft-key dispatch.
        assertFalse(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = null,
                isImeVisible = true,
            ),
        )
        assertTrue(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = null,
                isImeVisible = true,
            ),
        )
        assertEquals(0, leftInvoked)
        assertEquals(2, rightInvoked)

        // Releasing focus restores default left/menu dispatch.
        focusLease.release()
        assertTrue(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = null,
                isImeVisible = false,
            ),
        )
        assertEquals(1, leftInvoked)
    }

    @Test
    fun webViewFocusSuppressesNonOptInSoftKeysWhileAllowingOptInRightInDispatchHelpers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val worldInput = WorldInputController(InputConfig.DEFAULT)
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { worldInput.captureListener != null },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        var leftInvoked = 0
        var rightInvoked = 0
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "webview_modal",
                left = SoftKeyAction("Options") { leftInvoked++ },
                right = SoftKeyAction("Close", allowDuringTextInput = true) { rightInvoked++ },
            ),
        )

        val focusedWebView = object : WebView(app) {
            override fun onCheckIsTextEditor(): Boolean = false

            override fun findFocus(): View = this
        }
        val composeContainer = object : View(app) {
            override fun findFocus(): View = focusedWebView
        }
        val plainView = object : View(app) {
            override fun onCheckIsTextEditor(): Boolean = false

            override fun findFocus(): View = this
        }

        // Activity-level dispatchSoftKeyIfEligible treats focused WebView as a text editor even
        // when WebView.onCheckIsTextEditor() returns false and no IME or focus lease is active.
        assertFalse(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = focusedWebView,
                isImeVisible = false,
            ),
        )
        assertFalse(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = focusedWebView,
                isImeVisible = false,
            ),
        )
        assertTrue(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = focusedWebView,
                isImeVisible = false,
            ),
        )
        assertEquals(0, leftInvoked)
        assertEquals(1, rightInvoked)

        // Compose-level dispatchComposeKeyEvent resolves focusedView.findFocus() and blocks
        // non-opt-in soft keys while still allowing allowDuringTextInput = true right-soft-key.
        assertFalse(
            softKeyHost.dispatchComposeKeyEvent(
                event = ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)),
                focusedView = composeContainer,
                isImeVisible = false,
            ),
        )
        assertFalse(
            softKeyHost.dispatchComposeKeyEvent(
                event = ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU)),
                focusedView = composeContainer,
                isImeVisible = false,
            ),
        )
        assertTrue(
            softKeyHost.dispatchComposeKeyEvent(
                event = ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
                focusedView = composeContainer,
                isImeVisible = false,
            ),
        )
        assertEquals(0, leftInvoked)
        assertEquals(2, rightInvoked)

        // Non-editor, non-WebView focus still dispatches default left soft key normally.
        assertTrue(
            dispatchSoftKeyIfEligible(
                event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT),
                softKeyHost = softKeyHost,
                worldInput = worldInput,
                currentFocus = plainView,
                isImeVisible = false,
            ),
        )
        assertTrue(
            softKeyHost.dispatchComposeKeyEvent(
                event = ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)),
                focusedView = plainView,
                isImeVisible = false,
            ),
        )
        assertEquals(2, leftInvoked)
    }

    @Test
    fun popupHonorsTextInputLeaseForNonOptInSoftKeysWhileOptInCloseStillFires() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var popupOpen by mutableStateOf(true)
        var nonOptInLeftCount = 0
        var popupDismissed = 0

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                if (popupOpen) {
                    ThemedPopup(
                        onDismissRequest = {
                            popupDismissed++
                            popupOpen = false
                        },
                    ) {
                        RegisterSoftKeys(
                            left = SoftKeyAction("Options", allowDuringTextInput = false) { nonOptInLeftCount++ },
                            right = SoftKeyAction("Close", allowDuringTextInput = true) {
                                popupDismissed++
                                popupOpen = false
                            },
                            priority = SoftKeyPriority.MODAL,
                        )
                        Text(
                            text = "Popup Input",
                            modifier = Modifier
                                .linkpointFocusable()
                                .testTag("popup_lease_target"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("popup_lease_target").requestFocus()
        composeRule.waitForIdle()

        // Active text-input lease with IME hidden blocks non-opt-in left soft key inside popup.
        composeRule.runOnUiThread { softKeyHost.acquireTextInputFocus() }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("popup_lease_target").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)),
        )
        composeRule.waitForIdle()
        assertEquals("Non-opt-in soft key must not fire inside popup during text-input lease", 0, nonOptInLeftCount)
        assertTrue(popupOpen)

        // Opt-in Close action still fires and dismisses the popup.
        val _ = composeRule.onNodeWithTag("popup_lease_target").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
        )
        composeRule.waitForIdle()
        assertEquals("Opt-in Close action must still fire inside popup during text-input lease", 1, popupDismissed)
        assertFalse(popupOpen)
    }

    @Test
    fun mainActivityImeVisibilityHelperMatchesRememberImeVisibleForDockedFloatingAndBottomInset() {
        val hidden = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.NONE)
            .setVisible(androidx.core.view.WindowInsetsCompat.Type.ime(), false)
            .build()
        val floating = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.NONE)
            .setVisible(androidx.core.view.WindowInsetsCompat.Type.ime(), true)
            .build()
        val bottomInsetOnly = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.of(0, 0, 0, 240))
            .setVisible(androidx.core.view.WindowInsetsCompat.Type.ime(), false)
            .build()
        val docked = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.of(0, 0, 0, 280))
            .setVisible(androidx.core.view.WindowInsetsCompat.Type.ime(), true)
            .build()

        assertFalse(app.linkpoint.viewer.isImeVisibleFromWindowInsets(null))
        assertFalse(app.linkpoint.viewer.isImeVisibleFromWindowInsets(hidden))
        assertTrue(app.linkpoint.viewer.isImeVisibleFromWindowInsets(floating))
        assertTrue(app.linkpoint.viewer.isImeVisibleFromWindowInsets(bottomInsetOnly))
        assertTrue(app.linkpoint.viewer.isImeVisibleFromWindowInsets(docked))
    }

    @Test
    fun softKeyHostResolvesByPriorityTierThenLifoWithinTierAndRemainsIdempotent() {
        val softKeyHost = SoftKeyHost()
        val events = mutableListOf<String>()

        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                right = SoftKeyAction("Back") { events += "screen" },
                priority = SoftKeyPriority.SCREEN,
            ),
        )
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "modal_1",
                right = SoftKeyAction("Close") { events += "modal_1" },
                priority = SoftKeyPriority.MODAL,
            ),
        )
        // Late-arriving TOP_OVERLAY must not displace active MODAL.
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "top_overlay",
                right = SoftKeyAction("Dismiss") { events += "top_overlay_v1" },
                priority = SoftKeyPriority.TOP_OVERLAY,
            ),
        )

        assertEquals("modal_1", softKeyHost.activeEntry.value?.id)
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(listOf("modal_1"), events)

        // Second MODAL wins by LIFO within the MODAL tier.
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "modal_2",
                right = SoftKeyAction("Close") { events += "modal_2" },
                priority = SoftKeyPriority.MODAL,
            ),
        )
        assertEquals("modal_2", softKeyHost.activeEntry.value?.id)
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(listOf("modal_1", "modal_2"), events)

        // Popping modal_2 restores modal_1 above top_overlay.
        softKeyHost.pop("modal_2")
        assertEquals("modal_1", softKeyHost.activeEntry.value?.id)

        // Popping modal_1 exposes top_overlay above screen.
        softKeyHost.pop("modal_1")
        val publishedOverlay = softKeyHost.activeEntry.value
        assertEquals("top_overlay", publishedOverlay?.id)
        assertEquals("Dismiss", publishedOverlay?.right?.label)

        // Re-pushing identical visible state stays idempotent while updating the dispatch lambda.
        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "top_overlay",
                right = SoftKeyAction("Dismiss") { events += "top_overlay_v2" },
                priority = SoftKeyPriority.TOP_OVERLAY,
            ),
        )
        assertSame(publishedOverlay, softKeyHost.activeEntry.value)
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(listOf("modal_1", "modal_2", "top_overlay_v2"), events)

        // Popping top_overlay restores screen.
        softKeyHost.pop("top_overlay")
        assertEquals("screen", softKeyHost.activeEntry.value?.id)
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(listOf("modal_1", "modal_2", "top_overlay_v2", "screen"), events)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun lateArrivingTopOverlayToastYieldsToGlobalAndScreenLocalModalsUntilModalCloses() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        val softKeyHost = SoftKeyHost()
        val modalCases = listOf(
            "themed_dialog",
            "themed_bottom_sheet",
            "accessible_overlay",
            "balance_dialog",
            "appearance_sheet",
        )
        var activeModal by mutableStateOf<String?>(null)
        var modalDismissCount = 0
        var screenBackCount = 0
        val createdAlertIds = mutableListOf<String>()

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") {},
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back", allowDuringTextInput = true) { screenBackCount++ },
                    )
                    Box(Modifier.fillMaxSize()) {
                        RootMainTopOverlayHost(
                            host = host,
                            privacyShield = privacyShield,
                            zenMode = false,
                            shellTopOverlayInsetDp = 0.dp,
                            onOpenOptions = {},
                        )
                        SoftKeyBar(applySystemBarPadding = false)
                        when (activeModal) {
                            "themed_dialog" -> ThemedDialog(
                                title = "Screen Local Dialog",
                                onDismissRequest = {
                                    modalDismissCount++
                                    activeModal = null
                                },
                            ) {
                                Text("Dialog Body")
                            }

                            "themed_bottom_sheet" -> ThemedBottomSheet(
                                title = "Screen Local Sheet",
                                onDismissRequest = {
                                    modalDismissCount++
                                    activeModal = null
                                },
                            ) {
                                Text("Sheet Body")
                            }

                            "accessible_overlay" -> AccessibleModalOverlayHost(
                                paneTitle = "Screen Local Overlay",
                                overlayTestTag = "modal_priority_accessible_overlay",
                                onDismiss = {
                                    modalDismissCount++
                                    activeModal = null
                                },
                            ) { _, _ ->
                                Text("Overlay Body")
                            }

                            "balance_dialog" -> BalanceAndPaymentsDialog(
                                host = host,
                                onDismiss = {
                                    modalDismissCount++
                                    activeModal = null
                                },
                            )

                            "appearance_sheet" -> AppearanceBottomSheet(
                                host = host,
                                onDismiss = {
                                    modalDismissCount++
                                    activeModal = null
                                },
                            )
                        }
                    }
                }
            }

            modalCases.forEachIndexed { index, modalKind ->
                val alertId = "late-toast-$modalKind"
                createdAlertIds += alertId

                // 1. Open modal first so its MODAL entry registers before the toast arrives.
                composeRule.runOnUiThread { activeModal = modalKind }
                composeRule.waitForIdle()
                assertEquals(
                    "Expected Close right soft key while $modalKind is open",
                    "Close",
                    softKeyHost.activeEntry.value?.right?.label,
                )

                // 2. Post a late-arriving alert toast while the modal is already open.
                host.notificationPresentation.onLiveNotification(
                    NotificationRecord(
                        id = alertId,
                        category = NotificationCategory.ALERTS,
                        kind = NotificationKind.SIMULATOR_ALERT,
                        title = "Late Toast ($modalKind)",
                        subtitle = "",
                        body = "Arrived while modal was open",
                        timestampMs = 1_700_000_000_000L + index,
                        modal = false,
                    ),
                )
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.waitForIdle()

                // 3. Blocking modal must keep Close ownership on Right Soft Key.
                assertEquals(
                    "Late toast must not hijack Right Soft Key from $modalKind",
                    "Close",
                    softKeyHost.activeEntry.value?.right?.label,
                )

                // 4. First Right Soft Key closes the modal and leaves the toast active.
                composeRule.runOnUiThread {
                    assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
                }
                composeRule.waitForIdle()
                assertEquals("Expected $modalKind to close on first Right Soft Key", index + 1, modalDismissCount)
                assertEquals(1, host.activeAlertToasts.value.size)

                // 5. After modal closes, remaining top overlay takes over with Dismiss.
                assertEquals(
                    "Expected Dismiss right soft key after $modalKind closed",
                    "Dismiss",
                    softKeyHost.activeEntry.value?.right?.label,
                )
                val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Dismiss")

                // 6. Second Right Soft Key dismisses the toast and restores underlying Back.
                composeRule.runOnUiThread {
                    assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
                }
                composeRule.waitForIdle()
                assertTrue(host.activeAlertToasts.value.isEmpty())
                assertEquals(0, screenBackCount)
                assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
            }
        } finally {
            createdAlertIds.forEach { host.dismissAlertToast(it) }
            host.quickReplyToasts.clear()
            host.dismissPrivacyShieldScreenshotNotice()
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun visualLensHostRegistersModalSoftKeysAndModalBarForCropAndSheetModes() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var showLens by mutableStateOf(true)
        var shellRightInvoked = 0
        var lensDismissed = 0
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { "Welcome to Ahern Plaza" },
            qrEngine = VisualLensQrEngine { null },
        )

        composeRule.setContent {
            KeypadTestShell(softKeyHost = softKeyHost) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") {},
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = SoftKeyAction("Back") { shellRightInvoked++ },
                )
                Text("World HUD Background")
                if (showLens) {
                    VisualLensHost(
                        host = app.host,
                        target = VisualLensSessionTarget.ViewportLens,
                        surfaceViewProvider = { null },
                        onDismiss = {
                            lensDismissed++
                            showLens = false
                        },
                        scannerOverride = scanner,
                        captureSnapshot = { Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888) },
                    )
                }
            }
        }

        // 1. Crop overlay mode: MODAL priority with Scan / Select / Close in ModalSoftKeyBar.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_crop_overlay").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val cropEntry = softKeyHost.activeEntry.value
        assertNotNull(cropEntry)
        assertEquals(SoftKeyPriority.MODAL, cropEntry?.priority)
        assertEquals("Scan Area", cropEntry?.left?.label)
        assertEquals("Select", cropEntry?.center?.label)
        assertTrue(cropEntry?.center?.legendOnly == true)
        assertEquals("Close", cropEntry?.right?.label)

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_left").assertTextEquals("Scan Area")
        val _ = composeRule.onNodeWithTag("modal_soft_key_center").assertTextEquals("Select")
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        // 2. Left soft key triggers scan and transitions to VisualLensSheet in the same Dialog.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("visual_lens_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val sheetEntry = softKeyHost.activeEntry.value
        assertNotNull(sheetEntry)
        assertEquals(SoftKeyPriority.MODAL, sheetEntry?.priority)
        assertEquals(null, sheetEntry?.left)
        assertEquals("Select", sheetEntry?.center?.label)
        assertTrue(sheetEntry?.center?.legendOnly == true)
        assertEquals("Close", sheetEntry?.right?.label)

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_center").assertTextEquals("Select")
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertTextEquals("Close")

        // 3. Right soft key dismisses VisualLensSheet without falling through to root shell.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()

        assertEquals(1, lensDismissed)
        assertEquals(0, shellRightInvoked)
        assertFalse(showLens)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
    }
}
