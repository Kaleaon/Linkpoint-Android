package app.linkpoint.viewer.ui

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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedPopup
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ModalAndOverlaySoftKeyComposeRobolectricPart2Test {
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

    private class SoftKeyTestBackOwner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle
            get() = registry
        override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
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
}
