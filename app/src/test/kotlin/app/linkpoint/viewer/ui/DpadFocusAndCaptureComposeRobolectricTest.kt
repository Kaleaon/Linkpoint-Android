package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.shouldDismissOverlayOnKeyEvent
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import app.linkpoint.viewer.voice.VoiceCaptionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import android.graphics.Color as AndroidColor

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class DpadFocusAndCaptureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dpadCaptureDefaultsToNavigationPassThroughAndCyclesCaptureWithCenterEnterSpaceBackEscapeAndBlur() {
        val capturedKeys = mutableListOf<Key>()
        var exitCalls = 0
        var lastCaptureState = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.size(320.dp, 533.dp)) {
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("before_button"),
                    ) { Text("Before") }
                    Box(
                        modifier = Modifier
                            .testTag("capture_target")
                            .size(96.dp)
                            .linkpointDpadCapture(
                                baseStateDescription = "Idle",
                                onCaptureChanged = { lastCaptureState = it },
                                onExitCapture = { exitCalls++ },
                                onCapturedKeyEvent = { event ->
                                    if (event.type == KeyEventType.KeyDown) {
                                        capturedKeys += event.key
                                    }
                                    true
                                },
                            ),
                    )
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("after_button"),
                    ) { Text("After") }
                }
            }
        }

        val target = composeRule.onNodeWithTag("capture_target")
        val after = composeRule.onNodeWithTag("after_button")

        // Focus defaults to navigation mode (not captured); D-pad down moves focus past the control.
        val _ = target.requestFocus()
        composeRule.waitForIdle()
        val _ = target.assertIsFocused()
        val _ = target.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = target.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        assertTrue(capturedKeys.isEmpty())
        val _ = after.assertIsFocused()

        // Enter capture with DirectionCenter, route DirectionUp to captured handler, exit with Back.
        val _ = target.requestFocus()
        composeRule.waitForIdle()
        val _ = target.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(lastCaptureState)
        val _ = target.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = target.assert(
            SemanticsMatcher("stateDescription announces capture") { node ->
                val stateDesc = node.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
                stateDesc != null && stateDesc.contains("Control captured")
            },
        )
        val _ = target.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertEquals(listOf(Key.DirectionUp), capturedKeys)
        val _ = target.assertIsFocused()

        val _ = target.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(lastCaptureState)
        assertEquals(1, exitCalls)
        val _ = target.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = target.assertIsFocused()

        // Enter with Enter, exit with Escape.
        val _ = target.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertTrue(lastCaptureState)
        val _ = target.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(lastCaptureState)
        assertEquals(2, exitCalls)

        // Enter with Spacebar, exit on focus loss.
        val _ = target.performKeyInput { pressKey(Key.Spacebar) }
        composeRule.waitForIdle()
        assertTrue(lastCaptureState)
        val _ = after.requestFocus()
        composeRule.waitForIdle()
        val _ = target.assertIsNotFocused()
        assertFalse(lastCaptureState)
        assertEquals(3, exitCalls)
    }

    @Test
    fun backExitsCaptureBeforeDismissingAccessibleModalOverlayHost() {
        var modalDismissCount = 0
        var captured = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AccessibleModalOverlayHost(
                    paneTitle = "Capture Test Modal",
                    onDismiss = { modalDismissCount++ },
                    canDismiss = true,
                ) { _, _ ->
                    Box(
                        modifier = Modifier
                            .testTag("modal_capture_control")
                            .size(80.dp)
                            .linkpointDpadCapture(
                                onCaptureChanged = { captured = it },
                                onCapturedKeyEvent = { true },
                            ),
                    )
                }
            }
        }

        val control = composeRule.onNodeWithTag("modal_capture_control")
        val _ = control.requestFocus()
        composeRule.waitForIdle()
        val _ = control.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(captured)

        // First Back exits capture mode without dismissing the modal.
        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, modalDismissCount)

        // Second Back (now in navigation mode) dismisses the modal overlay.
        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, modalDismissCount)
    }

    @Test
    fun shouldDismissOverlayOnKeyEventAcceptsBackAndEscapeAndHonorsCanDismiss() {
        assertTrue(shouldDismissOverlayOnKeyEvent(Key.Back, KeyEventType.KeyDown, canDismiss = true))
        assertFalse(shouldDismissOverlayOnKeyEvent(Key.Back, KeyEventType.KeyDown, canDismiss = false))
        assertFalse(shouldDismissOverlayOnKeyEvent(Key.Back, KeyEventType.KeyUp, canDismiss = true))
        assertTrue(shouldDismissOverlayOnKeyEvent(Key.Escape, KeyEventType.KeyDown, canDismiss = true))
        assertFalse(shouldDismissOverlayOnKeyEvent(Key.Escape, KeyEventType.KeyDown, canDismiss = false))

        var closed = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .testTag("transcript_search_host")
                        .size(64.dp)
                        .transcriptSearchKeyShortcuts(
                            isOpen = true,
                            onOpen = {},
                            onClose = { closed++ },
                        )
                        .focusable(),
                )
            }
        }
        val host = composeRule.onNodeWithTag("transcript_search_host")
        val _ = host.requestFocus()
        composeRule.waitForIdle()
        val _ = host.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun virtualTouchJoystickCapturesOnCenterDrivesMovementAndResetsNeutralOnBack() {
        val states = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.size(320.dp, 533.dp)) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = { states += it },
                        modifier = Modifier.testTag("test_joystick"),
                    )
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("next_control"),
                    ) { Text("Next") }
                }
            }
        }

        val joystick = composeRule.onNodeWithTag("test_joystick")
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()

        // In navigation mode, DirectionDown moves focus rather than driving the joystick.
        val _ = joystick.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("next_control").assertIsFocused()

        // Refocus and enter capture mode with DirectionCenter.
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()
        val _ = joystick.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = joystick.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        // Press DirectionUp in capture mode -> forwardDir == 1, active == true.
        val _ = joystick.performKeyInput { keyDown(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertTrue(states.any { it.active && it.forwardDir == 1 })

        // Back exits capture mode and resets to neutral.
        val _ = joystick.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = joystick.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertEquals(TouchJoystickState.NEUTRAL, states.last())
    }

    @Test
    fun radialPieMenuActivatesOnDirectionCenterAndDismissesOnBackAndEscape() {
        val selected = mutableListOf<RadialPieAction>()
        var dismissCount = 0
        val slices = listOf(
            RadialPieSliceState(
                action = RadialPieAction.INSPECT,
                label = "Inspect",
                enabled = true,
            ),
            RadialPieSliceState(
                action = RadialPieAction.TOUCH,
                label = "Touch",
                enabled = true,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(320.dp, 533.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Crate",
                        anchorXPx = null,
                        anchorYPx = null,
                        slices = slices,
                        onSelectAction = { selected += it },
                        onMoreActions = {},
                        onDismiss = { dismissCount++ },
                    )
                }
            }
        }

        val pieOverlay = composeRule.onNodeWithTag("world_radial_pie_menu")
        val _ = pieOverlay.assertIsDisplayed()
        val _ = pieOverlay.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.INSPECT), selected)

        val _ = pieOverlay.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)

        val _ = pieOverlay.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(2, dismissCount)
    }

    @Test
    fun adaptiveCompactNavBarAndFocusableHorizontalStripScrollOffscreenFocusedItemIntoView() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.width(240.dp)) {
                    AdaptiveCompactNavBar(
                        modifier = Modifier.testTag("test_compact_nav_bar"),
                        forceScroll = true,
                    ) {
                        for (i in 0..7) {
                            Box(Modifier.adaptiveItemModifier(selected = i == 0)) {
                                Button(
                                    onClick = {},
                                    modifier = Modifier
                                        .width(96.dp)
                                        .testTag("nav_item_$i"),
                                ) {
                                    Text("Tab $i")
                                }
                            }
                        }
                    }

                    val stripScroll = rememberScrollState()
                    FocusableHorizontalStrip(
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("test_focus_strip"),
                        scrollState = stripScroll,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (i in 0..7) {
                            Row(Modifier.stripFocusableItem()) {
                                Button(
                                    onClick = {},
                                    modifier = Modifier
                                        .width(96.dp)
                                        .testTag("strip_item_$i"),
                                ) {
                                    Text("Chip $i")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Request focus on the far-right descendant inside AdaptiveCompactNavBar -> hasFocus brings it into view.
        val lastNavItem = composeRule.onNodeWithTag("nav_item_7")
        val _ = lastNavItem.requestFocus()
        composeRule.waitForIdle()
        val _ = lastNavItem.assertIsDisplayed()

        // Request focus on the far-right descendant inside FocusableHorizontalStrip -> hasFocus brings it into view.
        val lastStripItem = composeRule.onNodeWithTag("strip_item_7")
        val _ = lastStripItem.requestFocus()
        composeRule.waitForIdle()
        val _ = lastStripItem.assertIsDisplayed()
    }

    @Test
    fun themedModalDialogExitsCaptureBeforeDismissingOnBackAndEscape() {
        var dismissCount = 0
        var captured = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedModalDialog(
                    onDismissRequest = { dismissCount++ },
                ) { _ ->
                    Box(
                        modifier = Modifier
                            .testTag("themed_modal_capture_control")
                            .size(80.dp)
                            .linkpointDpadCapture(
                                onCaptureChanged = { captured = it },
                                onCapturedKeyEvent = { true },
                            ),
                    )
                }
            }
        }

        val control = composeRule.onNodeWithTag("themed_modal_capture_control")
        val _ = control.requestFocus()
        composeRule.waitForIdle()
        val _ = control.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(captured)

        // First Back exits capture mode while keeping modal open.
        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, dismissCount)

        // Re-enter capture, then Escape exits capture mode without dismissing.
        val _ = control.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertTrue(captured)
        val _ = control.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, dismissCount)

        // Second Back dismisses the modal.
        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    fun themedDialogExitsCaptureBeforeDismissingOnBackAndEscape() {
        var dismissCount = 0
        var captured = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Capture Dialog",
                    onDismissRequest = { dismissCount++ },
                ) {
                    Box(
                        modifier = Modifier
                            .testTag("themed_dialog_capture_control")
                            .size(80.dp)
                            .linkpointDpadCapture(
                                onCaptureChanged = { captured = it },
                                onCapturedKeyEvent = { true },
                            ),
                    )
                }
            }
        }

        val control = composeRule.onNodeWithTag("themed_dialog_capture_control")
        val _ = control.requestFocus()
        composeRule.waitForIdle()
        val _ = control.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(captured)

        // First Escape exits capture without dismissing.
        val _ = control.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, dismissCount)

        // Re-enter, then Back exits capture without dismissing.
        val _ = control.performKeyInput { pressKey(Key.NumPadEnter) }
        composeRule.waitForIdle()
        assertTrue(captured)
        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, dismissCount)

        // Second Escape dismisses the dialog.
        val _ = control.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    fun themedBottomSheetModalBranchExitsCaptureBeforeDismissingOnBackAndEscape() {
        var dismissCount = 0
        var captured = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Capture Sheet",
                    onDismissRequest = { dismissCount++ },
                    archetype = AdaptiveSheetArchetype.DEFAULT,
                ) {
                    Box(
                        modifier = Modifier
                            .testTag("sheet_capture_control")
                            .size(80.dp)
                            .linkpointDpadCapture(
                                onCaptureChanged = { captured = it },
                                onCapturedKeyEvent = { true },
                            ),
                    )
                }
            }
        }

        val control = composeRule.onNodeWithTag("sheet_capture_control")
        val _ = control.requestFocus()
        composeRule.waitForIdle()
        val _ = control.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(captured)

        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, dismissCount)

        val _ = control.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp")
    fun themedBottomSheetDialogBackedBranchExitsCaptureBeforeDismissingOnEscape() {
        var dismissCount = 0
        var captured = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Expanded Capture Sheet",
                    onDismissRequest = { dismissCount++ },
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Box(
                        modifier = Modifier
                            .testTag("expanded_sheet_capture_control")
                            .size(80.dp)
                            .linkpointDpadCapture(
                                onCaptureChanged = { captured = it },
                                onCapturedKeyEvent = { true },
                            ),
                    )
                }
            }
        }

        val control = composeRule.onNodeWithTag("expanded_sheet_capture_control")
        val _ = control.requestFocus()
        composeRule.waitForIdle()
        val _ = control.performKeyInput { pressKey(Key.Spacebar) }
        composeRule.waitForIdle()
        assertTrue(captured)

        val _ = control.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(captured)
        assertEquals(0, dismissCount)

        val _ = control.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    fun viewportColorLoupeCanvasUsesDpadCaptureAndConfirmsWithCenterOrNumPadEnter() {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(32, 160, 224))
            setPixel(10, 8, AndroidColor.rgb(240, 80, 40))
        }
        var selectedColor: SampledSrgbColor? = null
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ViewportColorLoupeDialog(
                    snapshotBitmap = bmp,
                    onColorSelected = { selectedColor = it },
                    onDismiss = { dismissCount++ },
                    recycleOnDispose = false,
                )
            }
        }

        val canvas = composeRule.onNodeWithTag("viewport_loupe_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))

        // Uncaptured DirectionDown traverses focus past the canvas without trapping.
        val _ = canvas.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = canvas.assertIsNotFocused()

        // Refocus, enter capture with DirectionCenter, nudge right, then exit with Back without dismissing.
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = canvas.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = canvas.assertIsFocused()

        val _ = canvas.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertEquals(0, dismissCount)

        // Re-enter with NumPadEnter and confirm with DirectionCenter.
        val _ = canvas.performKeyInput { pressKey(Key.NumPadEnter) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertNotNull(selectedColor)

        // Exit capture with Escape, then second Escape dismisses the dialog.
        val _ = canvas.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        val _ = canvas.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        bmp.recycle()
    }

    @Test
    fun texturePreviewSurfaceAndHelperDoNotTrapArrowsWhenUncapturedAtHighZoom() {
        // Pure helper contract: arrows pass through when uncaptured even at 2x zoom, while +/-/0/R still work.
        var panCalls = 0
        var zoomInCalls = 0
        var resetCalls = 0
        assertFalse(
            TexturePreviewAccessibility.handlePreviewKeyEvent(
                key = Key.DirectionLeft,
                type = KeyEventType.KeyDown,
                zoom = 2f,
                isCaptured = false,
                onZoomIn = { zoomInCalls++ },
                onZoomOut = {},
                onPan = { _, _ -> panCalls++ },
                onReset = { resetCalls++ },
            ),
        )
        assertFalse(
            TexturePreviewAccessibility.handlePreviewKeyEvent(
                key = Key.DirectionDown,
                type = KeyEventType.KeyDown,
                zoom = 2f,
                isCaptured = false,
                onZoomIn = { zoomInCalls++ },
                onZoomOut = {},
                onPan = { _, _ -> panCalls++ },
                onReset = { resetCalls++ },
            ),
        )
        assertEquals(0, panCalls)
        assertTrue(
            TexturePreviewAccessibility.handlePreviewKeyEvent(
                key = Key.Plus,
                type = KeyEventType.KeyDown,
                zoom = 2f,
                isCaptured = false,
                onZoomIn = { zoomInCalls++ },
                onZoomOut = {},
                onPan = { _, _ -> panCalls++ },
                onReset = { resetCalls++ },
            ),
        )
        assertTrue(
            TexturePreviewAccessibility.handlePreviewKeyEvent(
                key = Key.R,
                type = KeyEventType.KeyDown,
                zoom = 2f,
                isCaptured = false,
                onZoomIn = { zoomInCalls++ },
                onZoomOut = {},
                onPan = { _, _ -> panCalls++ },
                onReset = { resetCalls++ },
            ),
        )
        assertEquals(1, zoomInCalls)
        assertEquals(1, resetCalls)

        // Compose dialog integration: zoom in while uncaptured, verify arrow traverses out, then capture & exit.
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        var dismissCount = 0
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Test Texture",
            assetId = null,
            assetType = 0,
            invType = 0,
            description = "",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = item,
                    onDismiss = { dismissCount++ },
                )
            }
        }

        val surface = composeRule.onNodeWithTag("texture_preview_surface")
        val _ = surface.requestFocus()
        composeRule.waitForIdle()
        val _ = surface.performKeyInput { pressKey(Key.Plus) }
        composeRule.waitForIdle()

        // Even after zooming > 1.01f, uncaptured DirectionDown moves focus away from the preview surface.
        val _ = surface.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = surface.assertIsNotFocused()

        // Enter capture, Back exits capture without dismissing, second Back dismisses dialog.
        val _ = surface.requestFocus()
        composeRule.waitForIdle()
        val _ = surface.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = surface.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = surface.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = surface.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertEquals(0, dismissCount)
        val _ = surface.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    fun voiceLiveCaptionOverlayAllowsUncapturedArrowTraversalPastOverlay() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.size(320.dp, 533.dp)) {
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("above_captions_button"),
                    ) { Text("Above") }
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(supported = true, enabled = true, active = true),
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                    )
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("below_captions_button"),
                    ) { Text("Below") }
                }
            }
        }

        val posBtn = composeRule.onNodeWithTag("voice_captions_position_button")
        val _ = posBtn.requestFocus()
        composeRule.waitForIdle()
        val _ = posBtn.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))

        // Uncaptured DirectionUp moves focus to the button above instead of trapping inside the overlay.
        val _ = posBtn.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("above_captions_button").assertIsFocused()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp")
    fun floaterWindowFrameAllowsChildArrowTraversalCapturesMoveResizeAndPreservesEscapeClose() {
        var rect by mutableStateOf(LpRect(xDp = 100, yDp = 100, widthDp = 300, heightDp = 220))
        val viewport = LpViewport(widthDp = 1024, heightDp = 768)
        var closeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Chat",
                        rect = rect,
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { rect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = { closeCount++ },
                    ) {
                        Column {
                            Button(
                                onClick = {},
                                modifier = Modifier.testTag("floater_child_first"),
                            ) { Text("First") }
                            Button(
                                onClick = {},
                                modifier = Modifier.testTag("floater_child_second"),
                            ) { Text("Second") }
                        }
                    }
                }
            }
        }

        // Child buttons inside floater can traverse with D-pad arrows without moving the floater.
        val firstChild = composeRule.onNodeWithTag("floater_child_first")
        val secondChild = composeRule.onNodeWithTag("floater_child_second")
        val _ = firstChild.requestFocus()
        composeRule.waitForIdle()
        val _ = firstChild.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = secondChild.assertIsFocused()
        assertEquals(100, rect.xDp)
        assertEquals(100, rect.yDp)

        // Resize handle: uncaptured arrows do not resize; captured arrows resize; Escape exits capture without closing.
        val resizeHandle = composeRule.onNodeWithTag("floater_resize_chat")
        val _ = resizeHandle.requestFocus()
        composeRule.waitForIdle()
        val _ = resizeHandle.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertEquals(300, rect.widthDp)

        val _ = resizeHandle.requestFocus()
        composeRule.waitForIdle()
        val _ = resizeHandle.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = resizeHandle.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = resizeHandle.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertEquals(316, rect.widthDp)

        val _ = resizeHandle.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        val _ = resizeHandle.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertEquals(0, closeCount)

        // Uncaptured Escape closes the floater as before.
        val _ = resizeHandle.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, closeCount)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp")
    fun desktopFloaterFrameAllowsChildDpadTraversalWhenNotCaptured() {
        val controller = FloaterKeyboardController(
            DesktopWorkspaceBounds(widthDp = 1024f, heightDp = 768f, taskbarHeightDp = 48f),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    DesktopFloaterFrame(
                        id = "tools",
                        title = "Tools",
                        controller = controller,
                        initialXDp = 60f,
                        initialYDp = 60f,
                        initialWidthDp = 280f,
                        initialHeightDp = 200f,
                    ) {
                        Column {
                            Button(
                                onClick = {},
                                modifier = Modifier.testTag("desktop_child_first"),
                            ) { Text("First") }
                            Button(
                                onClick = {},
                                modifier = Modifier.testTag("desktop_child_second"),
                            ) { Text("Second") }
                        }
                    }
                }
            }
        }

        val first = composeRule.onNodeWithTag("desktop_child_first")
        val second = composeRule.onNodeWithTag("desktop_child_second")
        val _ = first.requestFocus()
        composeRule.waitForIdle()
        val _ = first.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = second.assertIsFocused()
        assertEquals(60f, controller.frameFor("tools")!!.xDp, 0.001f)
        assertEquals(60f, controller.frameFor("tools")!!.yDp, 0.001f)
    }
}
