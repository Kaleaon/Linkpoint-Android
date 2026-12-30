package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.BuildStudioColorSamplerState
import app.linkpoint.viewer.ui.BuildStudioPbrColorCards
import app.linkpoint.viewer.ui.BuildStudioPreciseNumericControlsSection
import app.linkpoint.viewer.ui.FloaterWindowFrame
import app.linkpoint.viewer.ui.SampledSrgbColor
import app.linkpoint.viewer.ui.TerrainSculptTopStatusPill
import app.linkpoint.viewer.ui.resolveFloaterEffectiveElevation
import app.linkpoint.viewer.ui.shouldDrawFloaterInteractiveDragBorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land")
@OptIn(ExperimentalTestApi::class)
class InteractiveStateModifiersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureNodeBitmap(
        rootView: View,
        tag: String,
        useUnmergedTree: Boolean = false,
    ): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree)
            .fetchSemanticsNode()
            .boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun Bitmap.diffPixelCount(other: Bitmap): Int {
        assertEquals("Bitmap widths must match", width, other.width)
        assertEquals("Bitmap heights must match", height, other.height)
        val pixelsA = IntArray(width * height)
        val pixelsB = IntArray(width * height)
        getPixels(pixelsA, 0, width, 0, 0, width, height)
        other.getPixels(pixelsB, 0, width, 0, 0, width, height)
        var diff = 0
        for (i in pixelsA.indices) {
            if (pixelsA[i] != pixelsB[i]) diff++
        }
        return diff
    }

    @Test
    fun desktopChromeControlsShowHoverFeedbackWhenEnabledAndStayInertWhenDisabled() {
        var chatValue by mutableStateOf("")
        val menuItemFocus = FocusRequester()
        val disabledItemFocus = FocusRequester()
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("midnight"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    DesktopMenuBarTrigger(
                        label = "World",
                        expanded = false,
                        onClick = {},
                        modifier = Modifier.testTag("desktop_trigger"),
                    )
                    DesktopDropdownMenuItemRow(
                        id = "enabled_item",
                        label = "Enabled Item",
                        shortcutLabel = "Ctrl+E",
                        checked = false,
                        isActive = false,
                        enabled = true,
                        minHeight = 48.dp,
                        focusRequester = menuItemFocus,
                        onFocused = {},
                        onClick = {},
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("desktop_dropdown_enabled"),
                    )
                    DesktopDropdownMenuItemRow(
                        id = "disabled_item",
                        label = "Disabled Item",
                        shortcutLabel = null,
                        checked = false,
                        isActive = false,
                        enabled = false,
                        minHeight = 48.dp,
                        focusRequester = disabledItemFocus,
                        onFocused = {},
                        onClick = {},
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("desktop_dropdown_disabled"),
                    )
                    DesktopStatusActionButton(
                        onClick = {},
                        modifier = Modifier.testTag("desktop_status_btn"),
                    ) {
                        Text("60 FPS")
                    }
                    DesktopInlineChatInput(
                        value = chatValue,
                        onValueChange = { chatValue = it },
                        onSubmit = {},
                        onFocusChanged = {},
                        minWidth = 220.dp,
                        maxWidth = 300.dp,
                        height = 48.dp,
                    )
                    DesktopTaskbarWindowPill(
                        title = "Chat",
                        isFocused = false,
                        isMinimized = false,
                        onClick = {},
                        modifier = Modifier.testTag("desktop_window_pill"),
                    )
                    DesktopTaskbarToggleButton(
                        accessibleLabel = "Enabled Toggle",
                        active = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier.testTag("desktop_toggle_enabled"),
                    ) {
                        Text("CAM")
                    }
                    DesktopTaskbarToggleButton(
                        accessibleLabel = "Disabled Toggle",
                        active = false,
                        enabled = false,
                        onClick = {},
                        modifier = Modifier.testTag("desktop_toggle_disabled"),
                    ) {
                        Text("OFF")
                    }
                }
            }
        }

        // Verify 48dp minimum target sizes remain intact.
        val enabledTags = listOf(
            "desktop_trigger",
            "desktop_dropdown_enabled",
            "desktop_status_btn",
            "desktop_taskbar_chat_input",
            "desktop_taskbar_chat_say",
            "desktop_window_pill",
            "desktop_toggle_enabled",
        )
        for (tag in enabledTags) {
            composeRule.onNodeWithTag(tag)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // Enabled controls visually respond to pointer hover and reset on exit.
        for (tag in enabledTags) {
            val node = composeRule.onNodeWithTag(tag)
            val before = captureNodeBitmap(rootView, tag)
            node.performMouseInput {
                enter(center)
            }
            composeRule.waitForIdle()
            val hovered = captureNodeBitmap(rootView, tag)
            assertTrue(
                "Expected visible hover highlight for $tag",
                before.diffPixelCount(hovered) > 0,
            )
            node.performMouseInput {
                exit()
            }
            composeRule.waitForIdle()
            val afterExit = captureNodeBitmap(rootView, tag)
            assertEquals(
                "Expected $tag to reset cleanly after pointer exit",
                0,
                before.diffPixelCount(afterExit),
            )
        }

        // Hovering the text entry must not tint the independent Say action.
        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayBefore = captureNodeBitmap(rootView, "desktop_taskbar_chat_say")
        input.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val sayWhileInputHovered = captureNodeBitmap(rootView, "desktop_taskbar_chat_say")
        assertEquals(
            "Text field hover must not draw a second state layer over the Say action",
            0,
            sayBefore.diffPixelCount(sayWhileInputHovered),
        )
        input.performMouseInput { exit() }
        composeRule.waitForIdle()

        // Disabled desktop controls remain visually inert on pointer hover.
        for (disabledTag in listOf("desktop_dropdown_disabled", "desktop_toggle_disabled")) {
            val node = composeRule.onNodeWithTag(disabledTag)
            val before = captureNodeBitmap(rootView, disabledTag)
            node.performMouseInput {
                enter(center)
            }
            composeRule.waitForIdle()
            val hovered = captureNodeBitmap(rootView, disabledTag)
            assertEquals(
                "Disabled control $disabledTag must remain visually inert on hover",
                0,
                before.diffPixelCount(hovered),
            )
            node.performMouseInput {
                exit()
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun themedControlsRespondToHoverAndPressAcrossSurfaceTreatments() {
        val themeMatrix = listOf(
            "midnight" to LayoutPacks.M3_EXPRESSIVE, // flat/standard
            "aero" to LayoutPacks.LIQUID_GLASS, // frosted
            "aero" to LayoutPacks.FRUTIGER_AERO, // gloss / Aero
            "noir" to LayoutPacks.BRUTALIST, // brutalist
            "lcars" to LayoutPacks.LCARS, // LCARS
            "aqua_pinstripe" to LayoutPacks.MAC_AQUA, // Aqua
            "win95" to LayoutPacks.WIN95, // retro bevel
        )

        var activeThemeIndex by mutableIntStateOf(0)
        val buttonInteraction = MutableInteractionSource()
        val chipInteraction = MutableInteractionSource()
        val tabInteraction = MutableInteractionSource()
        val iconInteraction = MutableInteractionSource()
        val tonalIconInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope
        lateinit var rootView: View

        composeRule.setContent {
            scope = rememberCoroutineScope()
            rootView = LocalView.current
            val (paletteKey, layoutPack) = themeMatrix[activeThemeIndex]
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = layoutPack,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    ThemedButton(
                        onClick = {},
                        interactionSource = buttonInteraction,
                        modifier = Modifier.testTag("themed_btn"),
                    ) {
                        Text("Action")
                    }
                    ThemedChip(
                        onClick = {},
                        selected = false,
                        interactionSource = chipInteraction,
                        label = { Text("Filter") },
                        modifier = Modifier.testTag("themed_chip"),
                    )
                    ThemedTab(
                        selected = false,
                        onClick = {},
                        label = "Tab",
                        interactionSource = tabInteraction,
                        modifier = Modifier.testTag("themed_tab"),
                    )
                    ThemedIconButton(
                        onClick = {},
                        interactionSource = iconInteraction,
                        modifier = Modifier.testTag("themed_icon_btn"),
                    ) {
                        Icon(Icons.Default.Star, contentDescription = "Favorite")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        interactionSource = tonalIconInteraction,
                        modifier = Modifier.testTag("themed_tonal_icon_btn"),
                    ) {
                        Icon(Icons.Default.Star, contentDescription = "Tonal Favorite")
                    }
                }
            }
        }

        val controls = listOf(
            "themed_btn" to buttonInteraction,
            "themed_chip" to chipInteraction,
            "themed_tab" to tabInteraction,
            "themed_icon_btn" to iconInteraction,
            "themed_tonal_icon_btn" to tonalIconInteraction,
        )

        for (index in themeMatrix.indices) {
            val (paletteKey, layoutPack) = themeMatrix[index]
            composeRule.runOnUiThread { activeThemeIndex = index }
            composeRule.waitForIdle()

            for ((tag, interactionSource) in controls) {
                val resting = captureNodeBitmap(rootView, tag)

                val hover = HoverInteraction.Enter()
                scope.launch { interactionSource.emit(hover) }
                composeRule.waitForIdle()
                val hovered = captureNodeBitmap(rootView, tag)
                assertTrue(
                    "Expected hover visual feedback for $tag on $paletteKey/${layoutPack.key}",
                    resting.diffPixelCount(hovered) > 0,
                )

                val press = PressInteraction.Press(Offset.Zero)
                scope.launch { interactionSource.emit(press) }
                composeRule.waitForIdle()
                val pressed = captureNodeBitmap(rootView, tag)
                assertTrue(
                    "Expected pressed visual feedback for $tag on $paletteKey/${layoutPack.key}",
                    resting.diffPixelCount(pressed) > 0,
                )

                scope.launch {
                    interactionSource.emit(PressInteraction.Release(press))
                    interactionSource.emit(HoverInteraction.Exit(hover))
                }
                composeRule.waitForIdle()
            }
        }
    }

    @Test
    fun skinIndicatorsAndSliderThumbDisplayHoverPressedAndDraggedStates() {
        var indicatorHovered by mutableStateOf(false)
        var indicatorPressed by mutableStateOf(false)
        var indicatorEnabled by mutableStateOf(true)
        var sliderValue by mutableFloatStateOf(0.5f)
        val sliderInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope
        lateinit var rootView: View

        composeRule.setContent {
            scope = rememberCoroutineScope()
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("terminal_green"),
                layout = LayoutPacks.TERMINAL,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SkinSwitchIndicator(
                        checked = true,
                        enabled = indicatorEnabled,
                        hovered = indicatorHovered,
                        pressed = indicatorPressed,
                        modifier = Modifier.testTag("skin_switch_box"),
                    )
                    SkinCheckboxIndicator(
                        checked = true,
                        enabled = indicatorEnabled,
                        hovered = indicatorHovered,
                        pressed = indicatorPressed,
                        modifier = Modifier.testTag("skin_checkbox_box"),
                    )
                    SkinRadioIndicator(
                        selected = true,
                        enabled = indicatorEnabled,
                        hovered = indicatorHovered,
                        pressed = indicatorPressed,
                        modifier = Modifier.testTag("skin_radio_box"),
                    )
                    SkinSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        interactionSource = sliderInteraction,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("skin_slider_control"),
                    )
                }
            }
        }

        val indicatorTags = listOf("skin_switch_box", "skin_checkbox_box", "skin_radio_box")
        val restingBitmaps = indicatorTags.associateWith { captureNodeBitmap(rootView, it) }

        composeRule.runOnUiThread { indicatorHovered = true }
        composeRule.waitForIdle()
        for (tag in indicatorTags) {
            val hoveredBitmap = captureNodeBitmap(rootView, tag)
            assertTrue(
                "Expected hover visual change for $tag",
                restingBitmaps.getValue(tag).diffPixelCount(hoveredBitmap) > 0,
            )
        }

        composeRule.runOnUiThread { indicatorPressed = true }
        composeRule.waitForIdle()
        for (tag in indicatorTags) {
            val pressedBitmap = captureNodeBitmap(rootView, tag)
            assertTrue(
                "Expected pressed visual change for $tag",
                restingBitmaps.getValue(tag).diffPixelCount(pressedBitmap) > 0,
            )
        }

        // Disabled indicators stay visually inert even when hovered/pressed flags are true.
        composeRule.runOnUiThread {
            indicatorEnabled = false
            indicatorHovered = false
            indicatorPressed = false
        }
        composeRule.waitForIdle()
        val disabledRest = indicatorTags.associateWith { captureNodeBitmap(rootView, it) }
        composeRule.runOnUiThread {
            indicatorHovered = true
            indicatorPressed = true
        }
        composeRule.waitForIdle()
        for (tag in indicatorTags) {
            val disabledHovered = captureNodeBitmap(rootView, tag)
            assertEquals(
                "Disabled $tag must stay visually inert",
                0,
                disabledRest.getValue(tag).diffPixelCount(disabledHovered),
            )
        }

        // SkinSlider thumb responds to hover and drag states.
        val thumbTag = "skin_slider_thumb_terminal"
        val thumbResting = captureNodeBitmap(rootView, thumbTag, useUnmergedTree = true)

        val hover = HoverInteraction.Enter()
        scope.launch { sliderInteraction.emit(hover) }
        composeRule.waitForIdle()
        val thumbHovered = captureNodeBitmap(rootView, thumbTag, useUnmergedTree = true)
        assertTrue(
            "Expected hover visual feedback on SkinSlider thumb",
            thumbResting.diffPixelCount(thumbHovered) > 0,
        )

        val dragStart = DragInteraction.Start()
        scope.launch { sliderInteraction.emit(dragStart) }
        composeRule.waitForIdle()
        val thumbDragged = captureNodeBitmap(rootView, thumbTag, useUnmergedTree = true)
        assertTrue(
            "Expected drag visual feedback on SkinSlider thumb",
            thumbResting.diffPixelCount(thumbDragged) > 0,
        )
        assertNotEquals(
            "Expected distinct hover vs dragged styling on SkinSlider thumb",
            0,
            thumbHovered.diffPixelCount(thumbDragged),
        )
    }

    @Test
    fun floaterWindowFrameShowsDragFeedbackDuringTitlebarMoveAndCornerResizeAndResets() {
        assertEquals(
            14.dp,
            resolveFloaterEffectiveElevation(
                baseElevation = 8.dp,
                isDragging = true,
                dragElevationDelta = 6.dp,
            ),
        )
        assertEquals(
            8.dp,
            resolveFloaterEffectiveElevation(
                baseElevation = 8.dp,
                isDragging = false,
                dragElevationDelta = 6.dp,
            ),
        )
        assertEquals(
            8.dp,
            resolveFloaterEffectiveElevation(
                baseElevation = 8.dp,
                isDragging = true,
                dragElevationDelta = 6.dp,
                shadowPolicy = ShadowPolicy.BEVEL,
            ),
        )
        assertEquals(
            8.dp,
            resolveFloaterEffectiveElevation(
                baseElevation = 8.dp,
                isDragging = true,
                dragElevationDelta = 6.dp,
                shadowPolicy = ShadowPolicy.NONE,
            ),
        )

        val palette = Palettes.byKey("midnight")
        val winampCs = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP)
        val winampLp = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP)
        val winampLook = LookResolver.resolve(LayoutPacks.WINAMP, winampCs, winampLp)
        val winampTokens = ThemedControlStateTokens.resolve(winampLook, winampCs, winampLp.trackFill)
        assertEquals(
            0.dp,
            resolveFloaterEffectiveElevation(
                baseElevation = 0.dp,
                isDragging = true,
                dragElevationDelta = winampTokens.dragElevationDelta,
                shadowPolicy = winampLook.shadowPolicy,
            ),
        )

        val m3Cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Lp = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3Cs, m3Lp)
        val m3Tokens = ThemedControlStateTokens.resolve(m3Look, m3Cs, m3Lp.trackFill)
        assertEquals(
            6.dp,
            resolveFloaterEffectiveElevation(
                baseElevation = 0.dp,
                isDragging = true,
                dragElevationDelta = m3Tokens.dragElevationDelta,
                shadowPolicy = m3Look.shadowPolicy,
            ),
        )

        var rect by mutableStateOf(LpRect(xDp = 40, yDp = 40, widthDp = 320, heightDp = 240))
        val viewport = LpViewport(widthDp = 1280, heightDp = 800)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("midnight"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "drag_test",
                        title = "Drag Test",
                        rect = rect,
                        viewport = viewport,
                        isFocused = true,
                        shaded = false,
                        stackIndex = 1,
                        canClose = true,
                        canMinimise = true,
                        onFocus = {},
                        onRectChange = { rect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }

        val floaterTag = "desktop_floater_drag_test"
        val titlebarNode = composeRule.onNodeWithTag("floater_title_drag_test")
        val resizeNode = composeRule.onNodeWithTag("floater_resize_drag_test")

        val beforeMove = captureNodeBitmap(rootView, floaterTag)

        // Start a titlebar move drag and hold pointer down to inspect active drag styling.
        titlebarNode.performTouchInput {
            down(center)
            moveBy(Offset(40f, 30f))
        }
        composeRule.waitForIdle()
        val duringMove = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected visible drag border/elevation feedback during titlebar move",
            beforeMove.diffPixelCount(duringMove) > 0,
        )

        // Release drag and verify visual state resets from dragged styling.
        titlebarNode.performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        val afterMove = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected floater drag highlight to clear after titlebar move ends",
            duringMove.diffPixelCount(afterMove) > 0,
        )

        // Start a bottom-right corner resize drag and hold pointer down, then cancel.
        val rectBeforeResize = rect
        resizeNode.performTouchInput {
            down(center)
            moveBy(Offset(32f, 24f))
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected floater size to grow during resize drag",
            rect.widthDp > rectBeforeResize.widthDp || rect.heightDp > rectBeforeResize.heightDp,
        )
        val duringResize = captureNodeBitmap(rootView, floaterTag)

        resizeNode.performTouchInput {
            cancel()
        }
        composeRule.waitForIdle()
        val afterResizeCancel = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected floater visual state to change back when resize drag cancels",
            duringResize.diffPixelCount(afterResizeCancel) > 0,
        )
    }

    @Test
    fun terminalFloaterDragKeepsZeroShadowElevationAnd1dpBorderWithVisibleDragFeedback() {
        var rect by mutableStateOf(LpRect(xDp = 40, yDp = 40, widthDp = 320, heightDp = 240))
        val viewport = LpViewport(widthDp = 1280, heightDp = 800)
        lateinit var rootView: View
        var capturedLook: ResolvedLook? = null
        var capturedStateTokens: ThemedControlStateTokens? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("midnight"),
                layout = LayoutPacks.TERMINAL,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedStateTokens = rememberThemedControlStateTokens()
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "terminal_drag_test",
                        title = "Terminal Drag",
                        rect = rect,
                        viewport = viewport,
                        isFocused = true,
                        shaded = false,
                        stackIndex = 1,
                        canClose = true,
                        canMinimise = true,
                        onFocus = {},
                        onRectChange = { rect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(capturedLook)
        val stateTokens = requireNotNull(capturedStateTokens)
        val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals(ShadowPolicy.NONE, look.overlayShadowPolicy)
        assertEquals(0.dp, stateTokens.dragElevationDelta)
        assertEquals(
            1.dp,
            look.emphasisBorderWidth((chrome.borderWidth + 1.dp).coerceAtLeast(2.dp)),
        )

        val floaterTag = "desktop_floater_terminal_drag_test"
        val titlebarNode = composeRule.onNodeWithTag("floater_title_terminal_drag_test")
        val resizeNode = composeRule.onNodeWithTag("floater_resize_terminal_drag_test")

        fun collectFloaterShadowElevations(): List<Float> {
            val floaterNode = composeRule.onNodeWithTag(floaterTag, useUnmergedTree = true).fetchSemanticsNode()
            return buildList {
                addAll(extractModifierShadowElevations(floaterNode.layoutInfo.getModifierInfo().map { it.modifier }))
                floaterNode.children.forEach { child ->
                    addAll(extractModifierShadowElevations(child.layoutInfo.getModifierInfo().map { it.modifier }))
                }
            }
        }

        val beforeMove = captureNodeBitmap(rootView, floaterTag)

        titlebarNode.performTouchInput {
            down(center)
            moveBy(Offset(40f, 30f))
        }
        composeRule.waitForIdle()
        val moveShadows = collectFloaterShadowElevations()
        assertTrue(
            "Expected zero modifier shadowElevation during Terminal titlebar move, got $moveShadows",
            moveShadows.none { it > 0f },
        )
        val duringMove = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected visible drag state feedback during Terminal titlebar move",
            beforeMove.diffPixelCount(duringMove) > 0,
        )

        titlebarNode.performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        val afterMove = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected Terminal floater drag feedback to reset after titlebar move ends",
            duringMove.diffPixelCount(afterMove) > 0,
        )

        resizeNode.performTouchInput {
            down(center)
            moveBy(Offset(32f, 24f))
        }
        composeRule.waitForIdle()
        val resizeShadows = collectFloaterShadowElevations()
        assertTrue(
            "Expected zero modifier shadowElevation during Terminal corner resize, got $resizeShadows",
            resizeShadows.none { it > 0f },
        )
        val duringResize = captureNodeBitmap(rootView, floaterTag)

        resizeNode.performTouchInput {
            cancel()
        }
        composeRule.waitForIdle()
        val afterResizeCancel = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected Terminal floater drag feedback to reset when corner resize cancels",
            duringResize.diffPixelCount(afterResizeCancel) > 0,
        )
    }

    @Test
    fun skeuomorphDesktopChromeAndFloaterDragKeepOverlayAndElevationFeedbackWithoutFlatBorder() {
        var rect by mutableStateOf(LpRect(xDp = 40, yDp = 240, widthDp = 320, heightDp = 220))
        val viewport = LpViewport(widthDp = 1280, heightDp = 800)
        lateinit var rootView: View
        var capturedLook: ResolvedLook? = null
        var capturedStateTokens: ThemedControlStateTokens? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("midnight"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedStateTokens = rememberThemedControlStateTokens()
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        DesktopMenuBarTrigger(
                            label = "World",
                            expanded = false,
                            onClick = {},
                            modifier = Modifier.testTag("skeuo_menu_trigger"),
                        )
                        DesktopTaskbarWindowPill(
                            title = "Chat",
                            isFocused = false,
                            isMinimized = false,
                            onClick = {},
                            modifier = Modifier.testTag("skeuo_window_pill"),
                        )
                        DesktopTaskbarToggleButton(
                            accessibleLabel = "Camera",
                            active = false,
                            enabled = true,
                            onClick = {},
                            modifier = Modifier.testTag("skeuo_toggle_btn"),
                        ) {
                            Text("CAM")
                        }
                    }
                    FloaterWindowFrame(
                        panelId = "skeuo_drag_test",
                        title = "Skeuomorph Drag",
                        rect = rect,
                        viewport = viewport,
                        isFocused = true,
                        shaded = false,
                        stackIndex = 1,
                        canClose = true,
                        canMinimise = true,
                        onFocus = {},
                        onRectChange = { rect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(capturedLook)
        val stateTokens = requireNotNull(capturedStateTokens)
        val isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH)
        val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
        assertFalse("SKEUOMORPH must not be classified as sharp bevel", isSharpBevel)
        assertTrue("SKEUOMORPH must be classified as rounded bevel", isRoundedBevel)
        assertFalse(
            "SKEUOMORPH desktop chrome controls must suppress flat interactive border",
            shouldDrawDesktopChromeInteractiveBorder(
                look = look,
                isSharpBevel = isSharpBevel,
                hasCustomFrameModifier = false,
            ),
        )
        assertFalse(
            "SKEUOMORPH floater drag overlay must suppress flat interactive border",
            shouldDrawFloaterInteractiveDragBorder(
                isSharpBevel = isSharpBevel,
                isRoundedBevel = isRoundedBevel,
            ),
        )
        assertTrue(
            "SKEUOMORPH floater must keep positive drag elevation lift when dragging",
            resolveFloaterEffectiveElevation(
                baseElevation = 0.dp,
                isDragging = true,
                dragElevationDelta = stateTokens.dragElevationDelta,
                shadowPolicy = look.overlayShadowPolicy,
            ) > 0.dp,
        )

        // Hover feedback (fill overlay) remains active on all three Skeuomorph desktop controls.
        for (tag in listOf("skeuo_menu_trigger", "skeuo_window_pill", "skeuo_toggle_btn")) {
            val node = composeRule.onNodeWithTag(tag)
            val before = captureNodeBitmap(rootView, tag)
            val _ = node.performMouseInput { enter(center) }
            composeRule.waitForIdle()
            val hovered = captureNodeBitmap(rootView, tag)
            assertTrue(
                "Expected visible hover overlay on SKEUOMORPH $tag without flat border",
                before.diffPixelCount(hovered) > 0,
            )
            val _ = node.performMouseInput { exit() }
            composeRule.waitForIdle()
            val afterExit = captureNodeBitmap(rootView, tag)
            assertEquals(
                "Expected SKEUOMORPH $tag to reset cleanly after pointer exit",
                0,
                before.diffPixelCount(afterExit),
            )
        }

        // Dragging a Skeuomorph floater still applies drag fill overlay and elevation lift.
        val floaterTag = "desktop_floater_skeuo_drag_test"
        val titlebarNode = composeRule.onNodeWithTag("floater_title_skeuo_drag_test")
        val beforeMove = captureNodeBitmap(rootView, floaterTag)

        val _ = titlebarNode.performTouchInput {
            down(center)
            moveBy(Offset(40f, 30f))
        }
        composeRule.waitForIdle()
        val floaterNode = composeRule.onNodeWithTag(floaterTag, useUnmergedTree = true).fetchSemanticsNode()
        val moveShadows = buildList {
            addAll(extractModifierShadowElevations(floaterNode.layoutInfo.getModifierInfo().map { it.modifier }))
            floaterNode.children.forEach { child ->
                addAll(extractModifierShadowElevations(child.layoutInfo.getModifierInfo().map { it.modifier }))
            }
        }
        assertTrue(
            "Expected positive modifier shadowElevation lift during Skeuomorph floater drag, got $moveShadows",
            moveShadows.any { it > 0f },
        )
        val duringMove = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected visible drag fill overlay feedback during Skeuomorph floater drag",
            beforeMove.diffPixelCount(duringMove) > 0,
        )

        val _ = titlebarNode.performTouchInput { up() }
        composeRule.waitForIdle()
        val afterMove = captureNodeBitmap(rootView, floaterTag)
        assertTrue(
            "Expected Skeuomorph floater drag feedback to reset after drag release",
            duringMove.diffPixelCount(afterMove) > 0,
        )
    }

    @Test
    fun bedtimeActionRadioRowAndUvNumericAccordionShowHoverFeedbackAndDispatchAudio() {
        lateinit var rootView: View
        var numericExpanded by mutableStateOf(false)
        val playedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalUiAudioFeedback provides { sound -> playedSounds += sound },
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                    ) {
                        BuildStudioPreciseNumericControlsSection(
                            tagPrefix = "uv_hover_test",
                            expanded = numericExpanded,
                            onToggleExpanded = { numericExpanded = !numericExpanded },
                        ) {
                            Text("Numeric controls body")
                        }
                        BedtimeWindDownSheetContent(
                            sleepTimerState = SleepTimerState(),
                            audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                            onStartPreset = {},
                            onFadeSecondsChange = {},
                            onPostFadeActionChange = {},
                            onExtend15m = {},
                            onCancelTimer = {},
                        )
                    }
                }
            }
        }

        // Verify UV Precise Numeric Controls accordion shows hover feedback and plays UI audio on click.
        val uvToggleTag = "uv_hover_test_numeric_toggle"
        val uvNode = composeRule.onNodeWithTag(uvToggleTag)
        val uvBefore = captureNodeBitmap(rootView, uvToggleTag)
        val _ = uvNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val uvHovered = captureNodeBitmap(rootView, uvToggleTag)
        assertTrue(
            "Expected visible hover feedback on BuildStudioPreciseNumericControlsSection header",
            uvBefore.diffPixelCount(uvHovered) > 0,
        )
        val _ = uvNode.performMouseInput { exit() }
        composeRule.waitForIdle()
        val uvAfterExit = captureNodeBitmap(rootView, uvToggleTag)
        assertEquals(
            "Expected BuildStudioPreciseNumericControlsSection header to reset after pointer exit",
            0,
            uvBefore.diffPixelCount(uvAfterExit),
        )
        val _ = uvNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Expected numeric accordion toggle click to expand section", numericExpanded)
        assertTrue(
            "Expected audioClickable on numeric accordion to dispatch BUTTON_TAP, got $playedSounds",
            UiInteractionSound.BUTTON_TAP in playedSounds,
        )

        // Verify BedtimeActionRadioRow shows hover feedback (activates isHovered + themed overlay).
        val radioTag = "bedtime_action_away"
        val radioNode = composeRule.onNodeWithTag(radioTag)
        val _ = radioNode.performScrollTo()
        composeRule.waitForIdle()
        val radioBefore = captureNodeBitmap(rootView, radioTag)
        val _ = radioNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val radioHovered = captureNodeBitmap(rootView, radioTag)
        assertTrue(
            "Expected visible hover feedback on BedtimeActionRadioRow",
            radioBefore.diffPixelCount(radioHovered) > 0,
        )
        val _ = radioNode.performMouseInput { exit() }
        composeRule.waitForIdle()
        val radioAfterExit = captureNodeBitmap(rootView, radioTag)
        assertEquals(
            "Expected BedtimeActionRadioRow to reset cleanly after pointer exit",
            0,
            radioBefore.diffPixelCount(radioAfterExit),
        )
    }

    @Test
    fun terrainSculptControlsAndPbrRecentSwatchesRespectHoverAndDisabledTokens() {
        lateinit var rootView: View
        var pbrControlsEnabled by mutableStateOf(true)
        val sampler = BuildStudioColorSamplerState(
            recentSwatches = listOf(SampledSrgbColor(0.85f, 0.2f, 0.15f)),
            canSampleViewport = false,
            onRequestViewportSample = { _, _ -> },
            onRequestCameraSample = { _, _ -> },
            onRecordRecentSwatch = {},
        )

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    TerrainSculptTopStatusPill(
                        elevationMeters = 24.5f,
                        lockedHeightMeters = null,
                        stylusPressure = null,
                        strengthFraction = 0.5f,
                        canTerraform = false,
                        regionBlocksTerraform = false,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = {},
                        onClose = {},
                    )
                    BuildStudioPbrColorCards(
                        baseR = 0.85f,
                        baseG = 0.2f,
                        baseB = 0.15f,
                        emissiveR = 0f,
                        emissiveG = 0f,
                        emissiveB = 0f,
                        controlsEnabled = pbrControlsEnabled,
                        colorSampler = sampler,
                        onBaseChange = { _, _, _ -> },
                        onEmissiveChange = { _, _, _ -> },
                        onCommitBase = {},
                        onCommitEmissive = {},
                    )
                }
            }
        }

        // Disabled Terrain Sculpt Undo button must remain visually inert on hover.
        val undoTag = "terrain_sculpt_undo_button"
        val undoNode = composeRule.onNodeWithTag(undoTag)
        val undoBefore = captureNodeBitmap(rootView, undoTag)
        val _ = undoNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val undoHovered = captureNodeBitmap(rootView, undoTag)
        assertEquals(
            "Disabled Terrain Sculpt Undo button must stay visually inert on hover",
            0,
            undoBefore.diffPixelCount(undoHovered),
        )
        val _ = undoNode.performMouseInput { exit() }
        composeRule.waitForIdle()

        // Enabled Terrain Sculpt Close button must show hover feedback.
        val closeTag = "terrain_sculpt_close_button"
        val closeNode = composeRule.onNodeWithTag(closeTag)
        val closeBefore = captureNodeBitmap(rootView, closeTag)
        val _ = closeNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val closeHovered = captureNodeBitmap(rootView, closeTag)
        assertTrue(
            "Enabled Terrain Sculpt Close button must show hover feedback",
            closeBefore.diffPixelCount(closeHovered) > 0,
        )
        val _ = closeNode.performMouseInput { exit() }
        composeRule.waitForIdle()

        // Enabled PBR recent swatch shows hover feedback; disabled swatch renders distinct disabled
        // tokens and stays visually inert on hover.
        val swatchTag = "build_pbr_base_color_recent_swatch_0"
        val swatchNode = composeRule.onNodeWithTag(swatchTag)
        val _ = swatchNode.performScrollTo()
        composeRule.waitForIdle()
        val swatchEnabledBefore = captureNodeBitmap(rootView, swatchTag)
        val _ = swatchNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val swatchEnabledHovered = captureNodeBitmap(rootView, swatchTag)
        assertTrue(
            "Enabled PBR recent swatch must show hover feedback",
            swatchEnabledBefore.diffPixelCount(swatchEnabledHovered) > 0,
        )
        val _ = swatchNode.performMouseInput { exit() }
        composeRule.waitForIdle()

        pbrControlsEnabled = false
        composeRule.waitForIdle()
        val swatchDisabledBefore = captureNodeBitmap(rootView, swatchTag)
        assertTrue(
            "Disabled PBR recent swatch must render distinct disabled token colors",
            swatchEnabledBefore.diffPixelCount(swatchDisabledBefore) > 0,
        )
        val _ = swatchNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val swatchDisabledHovered = captureNodeBitmap(rootView, swatchTag)
        assertEquals(
            "Disabled PBR recent swatch must suppress hover overlay",
            0,
            swatchDisabledBefore.diffPixelCount(swatchDisabledHovered),
        )
        val _ = swatchNode.performMouseInput { exit() }
        composeRule.waitForIdle()
    }

    private fun extractModifierShadowElevations(modifiers: List<Modifier>): List<Float> = modifiers.mapNotNull { modifier ->
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name == "shadowElevation" &&
                    (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
            }
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Float
            }
    }
}
