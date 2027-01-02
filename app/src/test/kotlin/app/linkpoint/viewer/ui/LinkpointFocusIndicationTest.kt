package app.linkpoint.viewer.ui

import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DEFAULT_FOCUS_RING_WIDTH
import app.linkpoint.viewer.theme.FocusRingStyle
import app.linkpoint.viewer.theme.HIGH_CONTRAST_FOCUS_RING_WIDTH
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointFocusIndication
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.computeInsetFocusOutline
import app.linkpoint.viewer.theme.drawInsetFocusRing
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveFocusRingWidth
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.DesktopDropdownMenuItemRow
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.DesktopStatusActionButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarToggleButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarWindowPill
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.RetroBevelPolarity
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.resolveRetroTextFieldUsesDottedFocusStroke
import app.linkpoint.viewer.ui.components.retroBevelChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LinkpointFocusIndicationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkpointThemeInstallsFocusIndicationInsideMaterialThemeAndDefaultShape() {
        var capturedIndication: Indication? = null
        var capturedShape: Shape? = null
        var expectedTileShape: Shape? = null
        var activeLayoutKey by mutableStateOf("swiss")

        composeRule.setContent {
            val layout = LayoutPacks.byKey(activeLayoutKey)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                capturedIndication = LocalIndication.current
                capturedShape = LocalFocusRingShape.current
                expectedTileShape = LocalLinkpointLook.current.tileShape
            }
        }

        assertTrue(
            "LinkpointTheme must install LinkpointFocusIndication into LocalIndication inside MaterialTheme",
            capturedIndication is LinkpointFocusIndication,
        )
        assertEquals(expectedTileShape, capturedShape)

        composeRule.runOnUiThread {
            activeLayoutKey = "m3_expressive"
        }
        composeRule.waitForIdle()

        assertTrue(capturedIndication is LinkpointFocusIndication)
        assertEquals(expectedTileShape, capturedShape)
    }

    @Test
    fun computeInsetFocusOutlineKeepsOuterStrokeInsideClippedBounds() {
        val density = Density(density = 2f)
        val insetPx = 4f // half of (2dp + 2*1dp) at 2x density = 4px
        val size = Size(width = 200f, height = 96f)

        // RectangleShape
        val rectResult = computeInsetFocusOutline(RectangleShape, size, LayoutDirection.Ltr, density, insetPx)
        assertNotNull(rectResult)
        val (rectOutline, rectTranslate) = rectResult!!
        assertFalse(rectTranslate)
        assertTrue(rectOutline is Outline.Rectangle)
        val rect = (rectOutline as Outline.Rectangle).rect
        assertEquals(insetPx, rect.left, 0.01f)
        assertEquals(insetPx, rect.top, 0.01f)
        assertEquals(size.width - insetPx, rect.right, 0.01f)
        assertEquals(size.height - insetPx, rect.bottom, 0.01f)

        // RoundedCornerShape with concentric corner reduction
        val roundedResult = computeInsetFocusOutline(
            RoundedCornerShape(16.dp),
            size,
            LayoutDirection.Ltr,
            density,
            insetPx,
        )
        assertNotNull(roundedResult)
        val (roundedOutline, roundedTranslate) = roundedResult!!
        assertFalse(roundedTranslate)
        assertTrue(roundedOutline is Outline.Rounded)
        val rr = (roundedOutline as Outline.Rounded).roundRect
        assertEquals(insetPx, rr.left, 0.01f)
        assertEquals(insetPx, rr.top, 0.01f)
        assertEquals(size.width - insetPx, rr.right, 0.01f)
        assertEquals(size.height - insetPx, rr.bottom, 0.01f)
        // 16.dp * 2f = 32f -> concentric radius = 32f - 4f = 28f
        assertEquals(28f, rr.topLeftCornerRadius.x, 0.01f)

        // CircleShape
        val circleResult = computeInsetFocusOutline(CircleShape, Size(96f, 96f), LayoutDirection.Ltr, density, insetPx)
        assertNotNull(circleResult)
        val circleRr = (circleResult!!.first as Outline.Rounded).roundRect
        assertEquals(44f, circleRr.topLeftCornerRadius.x, 0.01f)

        // Generic shape (ChamferedCornerShape) uses translated shrunk outline
        val chamferResult = computeInsetFocusOutline(
            ChamferedCornerShape(8.dp),
            size,
            LayoutDirection.Ltr,
            density,
            insetPx,
        )
        assertNotNull(chamferResult)
        assertTrue(chamferResult!!.second)
        assertTrue(chamferResult.first is Outline.Generic)

        // Tiny bounds return null for safe fallback
        val tinyResult = computeInsetFocusOutline(RectangleShape, Size(6f, 6f), LayoutDirection.Ltr, density, insetPx)
        assertNull(tinyResult)
    }

    @Test
    fun coreThemedControlsFocusAndRespondToTouchClicks() {
        val buttonFocus = FocusRequester()
        val chipFocus = FocusRequester()
        val switchFocus = FocusRequester()
        val cardFocus = FocusRequester()
        val hudChipFocus = FocusRequester()
        val switchRowFocus = FocusRequester()
        val checkboxRowFocus = FocusRequester()
        val radioRowFocus = FocusRequester()
        val segTabFocus = FocusRequester()

        var buttonClicks = 0
        var chipSelected by mutableStateOf(false)
        var switchChecked by mutableStateOf(false)
        var cardClicks = 0
        var hudChipClicks = 0
        var switchRowChecked by mutableStateOf(false)
        var checkboxRowChecked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var selectedSubView by mutableStateOf("cache")
        var cardChildFocusShape: Shape? = null
        var expectedTileShape: Shape? = null

        val subViews = listOf(
            SubViewEntry(id = "graphics", label = "Graphics"),
            SubViewEntry(id = "cache", label = "Cache"),
            SubViewEntry(id = "appearance", label = "Appearance"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("liquid_glass")) {
                expectedTileShape = LocalLinkpointLook.current.tileShape
                Column {
                    ThemedButton(
                        onClick = { buttonClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .focusRequester(buttonFocus)
                            .testTag("test_button"),
                    ) {
                        Text("Apply")
                    }

                    ThemedChip(
                        onClick = { chipSelected = !chipSelected },
                        selected = chipSelected,
                        label = { Text("Vulkan") },
                        modifier = Modifier
                            .focusRequester(chipFocus)
                            .testTag("test_chip"),
                    )

                    ThemedSwitch(
                        checked = switchChecked,
                        onCheckedChange = { switchChecked = it },
                        modifier = Modifier
                            .focusRequester(switchFocus)
                            .testTag("test_switch"),
                    )

                    ThemedCard(
                        onClick = { cardClicks++ },
                        modifier = Modifier
                            .focusRequester(cardFocus)
                            .testTag("test_card"),
                    ) {
                        cardChildFocusShape = LocalFocusRingShape.current
                        Text("Clickable Card")
                    }

                    ThemedHudChip(
                        label = "Camera",
                        onClick = { hudChipClicks++ },
                        modifier = Modifier
                            .focusRequester(hudChipFocus)
                            .testTag("test_hud_chip"),
                    )

                    ThemedSwitchRow(
                        title = "Automatic Disk-Space Purging",
                        checked = switchRowChecked,
                        onCheckedChange = { switchRowChecked = it },
                        modifier = Modifier
                            .focusRequester(switchRowFocus)
                            .testTag("test_switch_row"),
                    )

                    ThemedCheckboxRow(
                        title = "Enable Logging",
                        checked = checkboxRowChecked,
                        onCheckedChange = { checkboxRowChecked = it },
                        modifier = Modifier
                            .focusRequester(checkboxRowFocus)
                            .testTag("test_checkbox_row"),
                    )

                    Column(Modifier.selectableGroup()) {
                        ThemedRadioRow(
                            title = "Filament (PBR)",
                            selected = radioSelected,
                            onClick = { radioSelected = true },
                            modifier = Modifier
                                .focusRequester(radioRowFocus)
                                .testTag("test_radio_row"),
                        )
                    }

                    ThemedSegmentedSubViewBar(
                        entries = subViews,
                        selectedId = selectedSubView,
                        onSelect = { selectedSubView = it },
                        testTagProvider = { "seg_${it.id}" },
                        modifier = Modifier.focusRequester(segTabFocus),
                    )
                }
            }
        }

        // Clickable ThemedCard resets LocalFocusRingShape for its children
        assertEquals(expectedTileShape, cardChildFocusShape)

        // Focus + click verification for each core control
        composeRule.runOnUiThread { val _ = buttonFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_button").assertIsFocused().performClick()
        assertEquals(1, buttonClicks)

        composeRule.runOnUiThread { val _ = chipFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_chip").assertIsFocused().performClick()
        assertTrue(chipSelected)

        composeRule.runOnUiThread { val _ = switchFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_switch").assertIsFocused().performClick()
        assertTrue(switchChecked)

        composeRule.runOnUiThread { val _ = cardFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_card").assertIsFocused().performClick()
        assertEquals(1, cardClicks)

        composeRule.runOnUiThread { val _ = hudChipFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_hud_chip").assertIsFocused().performClick()
        assertEquals(1, hudChipClicks)

        composeRule.runOnUiThread { val _ = switchRowFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_switch_row").assertIsFocused().performClick()
        assertTrue(switchRowChecked)

        composeRule.runOnUiThread { val _ = checkboxRowFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_checkbox_row").assertIsFocused().performClick()
        assertTrue(checkboxRowChecked)

        composeRule.runOnUiThread { val _ = radioRowFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_radio_row").assertIsFocused().performClick()
        assertTrue(radioSelected)

        // Segmented sub-view bar tab click + focus
        val _ = composeRule.onNodeWithTag("seg_graphics").performClick()
        composeRule.waitForIdle()
        assertEquals("graphics", selectedSubView)
    }

    @Test
    fun representativeLayoutPackShellNavItemsAcceptFocusAndSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedDest by mutableStateOf(NavDestination.CHAT)

        val cases = listOf(
            "swiss" to true, // Rail shell (CanonicalPackShells)
            "pipboy" to false, // Top-tab shell (DesignPackShells)
            "m3_expressive" to false, // Bottom NavigationBar shell (DesignPackShells)
            "win95" to false, // Classic bottom-bar shell (ClassicAppShells)
        )

        var activeCaseIdx by mutableIntStateOf(0)

        composeRule.setContent {
            val (layoutKey, isWide) = cases[activeCaseIdx]
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Settings",
                subtitle = "Connected",
                balance = "L$ 0",
                isWide = isWide,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selectedDest,
                onSelectDestination = { selectedDest = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey(layoutKey)) {
                when (layoutKey) {
                    "swiss" -> SwissGridShell(state) { Text("Swiss body") }
                    "pipboy" -> PipBoyConsoleShell(state) { Text("PipBoy body") }
                    "m3_expressive" -> M3ExpressiveShell(state) { Text("M3 body") }
                    else -> Win95ClassicShell(state) { Text("Win95 body") }
                }
            }
        }

        cases.forEachIndexed { idx, _ ->
            composeRule.runOnUiThread {
                selectedDest = NavDestination.CHAT
                activeCaseIdx = idx
            }
            composeRule.waitForIdle()

            val worldTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
            val _ = worldTab.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = worldTab.assertIsFocused()
            val _ = worldTab.performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.WORLD, selectedDest)
        }
    }

    @Test
    fun focusIndicationDelegatesTouchRipplesAlongsideFocusRing() {
        var rippleNodesCreated = 0
        var lastInteractionSource: InteractionSource? = null
        val spyRipple = object : IndicationNodeFactory {
            override fun create(interactionSource: InteractionSource): DelegatableNode {
                rippleNodesCreated++
                lastInteractionSource = interactionSource
                return object : Modifier.Node() {}
            }

            override fun equals(other: Any?): Boolean = other === this
            override fun hashCode(): Int = System.identityHashCode(this)
        }

        val focusIndication = LinkpointFocusIndication(rippleFactory = spyRipple)
        val interactionSource = MutableInteractionSource()
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("swiss")) {
                CompositionLocalProvider(LocalIndication provides focusIndication) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = LocalIndication.current,
                                onClick = { clicks++ },
                            )
                            .testTag("ripple_and_focus_box"),
                    )
                }
            }
        }

        assertEquals(1, rippleNodesCreated)
        assertEquals(interactionSource, lastInteractionSource)

        val focusInteraction = FocusInteraction.Focus()
        val pressInteraction = PressInteraction.Press(Offset(10f, 10f))
        assertTrue(interactionSource.tryEmit(focusInteraction))
        assertTrue(interactionSource.tryEmit(pressInteraction))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ripple_and_focus_box").performClick()
        assertEquals(1, clicks)

        assertTrue(interactionSource.tryEmit(PressInteraction.Release(pressInteraction)))
        assertTrue(interactionSource.tryEmit(FocusInteraction.Unfocus(focusInteraction)))
        composeRule.waitForIdle()
    }

    @Test
    fun holdActionButtonAndSkinSliderDeduplicateFocusWithoutLayoutShift() {
        val holdFocus = FocusRequester()
        val sliderFocus = FocusRequester()
        val focusableSurfaceFocus = FocusRequester()
        var sliderVal by mutableFloatStateOf(0.5f)
        var scrimClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("liquid_glass")) {
                Column {
                    ThemedHoldActionButton(
                        active = false,
                        onHoldStart = {},
                        onHoldEnd = {},
                        onAccessibleActivate = {},
                        contentDescription = "Hold to talk",
                        stateDescription = "Idle",
                        modifier = Modifier
                            .focusRequester(holdFocus)
                            .testTag("hold_action_btn"),
                    ) {
                        Text("PTT")
                    }

                    SkinSlider(
                        value = sliderVal,
                        onValueChange = { sliderVal = it },
                        modifier = Modifier
                            .focusRequester(sliderFocus)
                            .testTag("skin_slider"),
                    )

                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .focusRequester(focusableSurfaceFocus)
                            .linkpointFocusable()
                            .testTag("non_clickable_focusable"),
                    )

                    val scrimInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clickable(
                                interactionSource = scrimInteraction,
                                indication = null,
                                onClick = { scrimClicks++ },
                            )
                            .testTag("indication_null_scrim"),
                    )
                }
            }
        }

        val holdNode = composeRule.onNodeWithTag("hold_action_btn")
        val unfocusedBounds = holdNode.getUnclippedBoundsInRoot()

        composeRule.runOnUiThread { val _ = holdFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = holdNode.assertIsFocused()
        val focusedBounds = holdNode.getUnclippedBoundsInRoot()
        // No layout shift from old bespoke .border().padding(2.dp)
        assertEquals(unfocusedBounds, focusedBounds)

        composeRule.runOnUiThread { val _ = sliderFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skin_slider").assertIsFocused()

        composeRule.runOnUiThread { val _ = focusableSurfaceFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("non_clickable_focusable").assertIsFocused()

        val _ = composeRule.onNodeWithTag("indication_null_scrim").performClick()
        assertEquals(1, scrimClicks)
    }

    @Test
    fun themedM3FocusWrappersEmitFocusInteractionsApplyExpectedShapeAndMeet48DpMinimum() {
        val iconFocus = FocusRequester()
        val tonalFocus = FocusRequester()
        val customTonalFocus = FocusRequester()
        val menuItemFocus = FocusRequester()
        val surfaceFocus = FocusRequester()

        val iconSource = MutableInteractionSource()
        val tonalSource = MutableInteractionSource()
        val customTonalSource = MutableInteractionSource()
        val menuItemSource = MutableInteractionSource()
        val surfaceSource = MutableInteractionSource()

        val customTonalShape = RoundedCornerShape(10.dp)
        val surfaceShape = RoundedCornerShape(16.dp)

        var iconFocusCount = 0
        var iconUnfocusCount = 0
        var tonalFocusCount = 0
        var customTonalFocusCount = 0
        var menuItemFocusCount = 0
        var surfaceFocusCount = 0

        var iconClicks = 0
        var tonalClicks = 0
        var customTonalClicks = 0
        var menuItemClicks = 0
        var surfaceClicks = 0

        var iconCapturedShape: Shape? = null
        var tonalCapturedShape: Shape? = null
        var customTonalCapturedShape: Shape? = null
        var menuItemCapturedShape: Shape? = null
        var surfaceChildCapturedShape: Shape? = null
        var expectedTileShape: Shape? = null
        var expectedButtonShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("liquid_glass")) {
                expectedTileShape = LocalLinkpointLook.current.tileShape
                expectedButtonShape = LocalLinkpointLook.current.buttonShape

                LaunchedEffect(iconSource) {
                    iconSource.interactions.collect { interaction ->
                        when (interaction) {
                            is FocusInteraction.Focus -> iconFocusCount++
                            is FocusInteraction.Unfocus -> iconUnfocusCount++
                        }
                    }
                }
                LaunchedEffect(tonalSource) {
                    tonalSource.interactions.collect { interaction ->
                        if (interaction is FocusInteraction.Focus) tonalFocusCount++
                    }
                }
                LaunchedEffect(customTonalSource) {
                    customTonalSource.interactions.collect { interaction ->
                        if (interaction is FocusInteraction.Focus) customTonalFocusCount++
                    }
                }
                LaunchedEffect(menuItemSource) {
                    menuItemSource.interactions.collect { interaction ->
                        if (interaction is FocusInteraction.Focus) menuItemFocusCount++
                    }
                }
                LaunchedEffect(surfaceSource) {
                    surfaceSource.interactions.collect { interaction ->
                        if (interaction is FocusInteraction.Focus) surfaceFocusCount++
                    }
                }

                Column {
                    ThemedIconButton(
                        onClick = { iconClicks++ },
                        interactionSource = iconSource,
                        modifier = Modifier
                            .focusRequester(iconFocus)
                            .testTag("wrapper_icon_btn"),
                    ) {
                        iconCapturedShape = LocalFocusRingShape.current
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }

                    ThemedFilledTonalIconButton(
                        onClick = { tonalClicks++ },
                        interactionSource = tonalSource,
                        modifier = Modifier
                            .focusRequester(tonalFocus)
                            .testTag("wrapper_tonal_icon_btn"),
                    ) {
                        tonalCapturedShape = LocalFocusRingShape.current
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }

                    ThemedFilledTonalIconButton(
                        onClick = { customTonalClicks++ },
                        shape = customTonalShape,
                        interactionSource = customTonalSource,
                        modifier = Modifier
                            .focusRequester(customTonalFocus)
                            .testTag("wrapper_custom_tonal_icon_btn"),
                    ) {
                        customTonalCapturedShape = LocalFocusRingShape.current
                        Icon(Icons.Filled.MoreVert, contentDescription = "More")
                    }

                    ThemedDropdownMenuItem(
                        text = {
                            menuItemCapturedShape = LocalFocusRingShape.current
                            Text("Teleport")
                        },
                        onClick = { menuItemClicks++ },
                        interactionSource = menuItemSource,
                        modifier = Modifier
                            .focusRequester(menuItemFocus)
                            .testTag("wrapper_menu_item"),
                    )

                    ThemedClickableSurface(
                        onClick = { surfaceClicks++ },
                        shape = surfaceShape,
                        interactionSource = surfaceSource,
                        modifier = Modifier
                            .focusRequester(surfaceFocus)
                            .testTag("wrapper_clickable_surface"),
                    ) {
                        surfaceChildCapturedShape = LocalFocusRingShape.current
                        Text("Recent location")
                    }
                }
            }
        }

        // Verify expected LocalFocusRingShape per control geometry
        assertEquals(expectedButtonShape, iconCapturedShape)
        assertEquals(expectedButtonShape, tonalCapturedShape)
        assertEquals(customTonalShape, customTonalCapturedShape)
        assertEquals(expectedTileShape, menuItemCapturedShape)
        assertEquals(expectedTileShape, surfaceChildCapturedShape)

        // Verify >= 48.dp touch target bounds across all four wrappers
        for (tag in listOf(
            "wrapper_icon_btn",
            "wrapper_tonal_icon_btn",
            "wrapper_custom_tonal_icon_btn",
            "wrapper_menu_item",
            "wrapper_clickable_surface",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag width (${bounds.width}) must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("$tag height (${bounds.height}) must be >= 48.dp", bounds.height >= 48.dp)
        }

        // Verify FocusInteraction.Focus emission and click handling on each wrapper
        composeRule.runOnUiThread { val _ = iconFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wrapper_icon_btn").assertIsFocused().performClick()
        assertEquals(1, iconFocusCount)
        assertEquals(1, iconClicks)

        composeRule.runOnUiThread { val _ = tonalFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wrapper_tonal_icon_btn").assertIsFocused().performClick()
        assertEquals(1, iconUnfocusCount)
        assertEquals(1, tonalFocusCount)
        assertEquals(1, tonalClicks)

        composeRule.runOnUiThread { val _ = customTonalFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wrapper_custom_tonal_icon_btn").assertIsFocused().performClick()
        assertEquals(1, customTonalFocusCount)
        assertEquals(1, customTonalClicks)

        composeRule.runOnUiThread { val _ = menuItemFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wrapper_menu_item").assertIsFocused().performClick()
        assertEquals(1, menuItemFocusCount)
        assertEquals(1, menuItemClicks)

        composeRule.runOnUiThread { val _ = surfaceFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wrapper_clickable_surface").assertIsFocused().performClick()
        assertEquals(1, surfaceFocusCount)
        assertEquals(1, surfaceClicks)
    }

    @Test
    fun iconButtonWrappersUseRectangleShapeOnSharpZeroDpPacks() {
        var activeLayoutKey by mutableStateOf("metro")
        var iconCapturedShape: Shape? = null
        var tonalCapturedShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey(activeLayoutKey)) {
                Column {
                    ThemedIconButton(
                        onClick = {},
                        modifier = Modifier.testTag("sharp_icon_btn"),
                    ) {
                        iconCapturedShape = LocalFocusRingShape.current
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        modifier = Modifier.testTag("sharp_tonal_icon_btn"),
                    ) {
                        tonalCapturedShape = LocalFocusRingShape.current
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                }
            }
        }

        for (sharpKey in listOf("metro", "swiss", "brutalist", "rule_rail", "win95", "winamp")) {
            composeRule.runOnUiThread {
                activeLayoutKey = sharpKey
            }
            composeRule.waitForIdle()
            assertEquals("ThemedIconButton on $sharpKey must use RectangleShape", RectangleShape, iconCapturedShape)
            assertEquals("ThemedFilledTonalIconButton on $sharpKey must use RectangleShape", RectangleShape, tonalCapturedShape)
        }
    }

    @Test
    fun overflowMenuAndEntityIconButtonAcceptFocusAndMeet48DpMinimum() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var overflowActionClicks = 0
        var entityClicks = 0
        var bellClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("swiss")) {
                Column {
                    ThemedOverflowActionMenu(
                        actions = listOf(
                            OverflowMenuAction(
                                label = "Inspect",
                                testTag = "overflow_item_inspect",
                                onClick = { overflowActionClicks++ },
                            ),
                        ),
                        contentDescription = "More actions",
                        triggerTestTag = "overflow_trigger",
                        menuTestTag = "overflow_menu",
                        playInteractionSound = false,
                    )

                    ThemedEntityIconButton(
                        icon = Icons.Filled.Settings,
                        actionLabel = "Configure",
                        entityName = "Parcel",
                        onClick = { entityClicks++ },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("entity_icon_btn"),
                    )

                    NotificationBellButton(
                        host = app.host,
                        onClick = { bellClicks++ },
                        tonalFloating = true,
                        testTagName = "bell_floating_btn",
                    )
                }
            }
        }

        for (tag in listOf("overflow_trigger", "entity_icon_btn", "bell_floating_btn")) {
            val node = composeRule.onNodeWithTag(tag)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$tag width (${bounds.width}) must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("$tag height (${bounds.height}) must be >= 48.dp", bounds.height >= 48.dp)
            val _ = node.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = node.assertIsFocused()
        }

        val _ = composeRule.onNodeWithTag("entity_icon_btn").performClick()
        assertEquals(1, entityClicks)

        val _ = composeRule.onNodeWithTag("bell_floating_btn").performClick()
        assertEquals(1, bellClicks)

        val _ = composeRule.onNodeWithTag("overflow_trigger").performClick()
        composeRule.waitForIdle()
        val inspectItem = composeRule.onNodeWithTag("overflow_item_inspect")
        val itemBounds = inspectItem.getUnclippedBoundsInRoot()
        assertTrue("overflow_item_inspect height (${itemBounds.height}) must be >= 48.dp", itemBounds.height >= 48.dp)
        val _ = inspectItem.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = inspectItem.assertIsFocused().performClick()
        assertEquals(1, overflowActionClicks)
    }

    @Test
    fun drawInsetFocusRingAppliesDottedPathEffectExtraInsetAndSmallControlFallback() {
        val density = Density(density = 2f)
        val drawScope = CanvasDrawScope()

        // 1. Default SOLID focus ring sits flush at haloStrokePx / 2f (= 4px at 2x density) with no dash PathEffect
        val solidCanvas = RecordingRectCanvas()
        drawScope.draw(density, LayoutDirection.Ltr, solidCanvas, Size(200f, 96f)) {
            drawInsetFocusRing(
                shape = RectangleShape,
                ringColor = Color.Yellow,
                haloColor = Color.Black,
            )
        }
        assertEquals(2, solidCanvas.drawnRects.size)
        val (solidHalo, solidRing) = solidCanvas.drawnRects
        assertEquals(Rect(4f, 4f, 196f, 92f), solidHalo.rect)
        assertEquals(8f, solidHalo.strokeWidth, 0.01f)
        assertNull("SOLID halo stroke must not use a PathEffect", solidHalo.pathEffect)
        assertEquals(Rect(4f, 4f, 196f, 92f), solidRing.rect)
        assertEquals(4f, solidRing.strokeWidth, 0.01f)
        assertNull("SOLID primary ring stroke must not use a PathEffect", solidRing.pathEffect)

        // 2. Retro OS DOTTED focus ring adds extraInset (4.dp = 8px) to clear the 4.dp double bevel and uses a dotted PathEffect
        val dottedCanvas = RecordingRectCanvas()
        drawScope.draw(density, LayoutDirection.Ltr, dottedCanvas, Size(200f, 96f)) {
            drawInsetFocusRing(
                shape = RectangleShape,
                ringColor = Color.Yellow,
                haloColor = Color.Black,
                focusRingStyle = FocusRingStyle.DOTTED,
                extraInset = 4.dp,
            )
        }
        assertEquals(2, dottedCanvas.drawnRects.size)
        val (dottedHalo, dottedRing) = dottedCanvas.drawnRects
        assertEquals(Rect(12f, 12f, 188f, 84f), dottedHalo.rect)
        assertEquals(8f, dottedHalo.strokeWidth, 0.01f)
        assertNull("DOTTED contrasting halo stroke must remain solid for WCAG 2.2 AA", dottedHalo.pathEffect)
        assertEquals(Rect(12f, 12f, 188f, 84f), dottedRing.rect)
        assertEquals(4f, dottedRing.strokeWidth, 0.01f)
        assertNotNull("DOTTED primary ring stroke must apply PathEffect.dashPathEffect", dottedRing.pathEffect)

        // 3. Compact control too small for combined inset (24px <= 2 * 12px) falls back cleanly to un-inset outline
        val tinyCanvas = RecordingRectCanvas()
        drawScope.draw(density, LayoutDirection.Ltr, tinyCanvas, Size(24f, 24f)) {
            drawInsetFocusRing(
                shape = RectangleShape,
                ringColor = Color.Yellow,
                haloColor = Color.Black,
                focusRingStyle = FocusRingStyle.DOTTED,
                extraInset = 4.dp,
            )
        }
        assertEquals(2, tinyCanvas.drawnRects.size)
        val (tinyHalo, tinyRing) = tinyCanvas.drawnRects
        assertEquals(Rect(0f, 0f, 24f, 24f), tinyHalo.rect)
        assertNull(tinyHalo.pathEffect)
        assertEquals(Rect(0f, 0f, 24f, 24f), tinyRing.rect)
        assertNotNull(tinyRing.pathEffect)
    }

    @Test
    fun retroOsThemePropagatesDottedFocusRingTokensAndFocusesCompactControls() {
        var activeLayoutKey by mutableStateOf("win95")
        var observedStyle: FocusRingStyle? = null
        var observedExtraInset: Dp? = null
        val buttonFocus = FocusRequester()
        val compactCloseFocus = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey(activeLayoutKey)) {
                val look = LocalLinkpointLook.current
                observedStyle = look.focusRingStyle
                observedExtraInset = look.focusRingExtraInset
                Column {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier
                            .focusRequester(buttonFocus)
                            .testTag("retro_focus_btn"),
                    ) {
                        Text("OK")
                    }
                    val compactInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .focusRequester(compactCloseFocus)
                            .linkpointFocusRingIndicator(compactInteraction, shape = RectangleShape)
                            .focusable(interactionSource = compactInteraction)
                            .testTag("retro_compact_close"),
                    )
                }
            }
        }

        assertEquals(FocusRingStyle.DOTTED, observedStyle)
        assertEquals(4.dp, observedExtraInset)

        composeRule.runOnUiThread { val _ = buttonFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("retro_focus_btn").assertIsFocused()

        composeRule.runOnUiThread { val _ = compactCloseFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("retro_compact_close").assertIsFocused()

        for (solidKey in listOf("winamp", "skeuomorph", "swiss")) {
            composeRule.runOnUiThread { activeLayoutKey = solidKey }
            composeRule.waitForIdle()
            assertEquals("$solidKey must use SOLID focusRingStyle", FocusRingStyle.SOLID, observedStyle)
            assertEquals("$solidKey must use 0.dp focusRingExtraInset", 0.dp, observedExtraInset)
        }
    }

    @Test
    fun shellTabFocusRingBeforeRetroBevelChromeDrawsFocusOverlayAfterBevel() {
        val focusRequester = FocusRequester()
        val drawEvents = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WIN95) {
                val look = LocalLinkpointLook.current
                val interactionSource = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .focusRequester(focusRequester)
                        .shellTabFocusRing(interactionSource, RectangleShape)
                        .drawWithContent {
                            drawContent()
                            drawEvents += "post_bevel_pre_focus"
                        }
                        .retroBevelChrome(look = look, polarity = RetroBevelPolarity.RAISED)
                        .drawWithContent {
                            drawEvents += "pre_bevel"
                            drawContent()
                        }
                        .focusable(interactionSource = interactionSource)
                        .testTag("win95_focus_over_bevel"),
                )
            }
        }

        composeRule.runOnUiThread { val _ = focusRequester.requestFocus() }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("win95_focus_over_bevel")
        val _ = node.assertIsFocused()
        val modifiers = node.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier }
        val focusIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "LinkpointFocusRingElement" }
        val bevelIndex = modifiers.indexOfFirst { it is Bevel3DFrameElement }

        assertTrue("Expected LinkpointFocusRingElement in modifier chain", focusIndex >= 0)
        assertTrue("Expected Bevel3DFrameElement in modifier chain", bevelIndex >= 0)
        assertTrue(
            "LinkpointFocusRingElement ($focusIndex) must precede Bevel3DFrameElement ($bevelIndex) so focus ring paints after bevel",
            focusIndex < bevelIndex,
        )
        assertTrue(
            "Expected drawContent() unwind to run pre_bevel before post_bevel_pre_focus, observed=$drawEvents",
            drawEvents.indexOf("pre_bevel") in 0 until drawEvents.lastIndexOf("post_bevel_pre_focus"),
        )
    }

    @Test
    fun desktopChromeControlsUseRippleInsteadOfLocalIndicationToAvoidDuplicateFocusRings() {
        var localIndicationNodesCreated = 0
        val spyLocalIndication = object : IndicationNodeFactory {
            override fun create(interactionSource: InteractionSource): DelegatableNode {
                localIndicationNodesCreated++
                return object : Modifier.Node() {}
            }

            override fun equals(other: Any?): Boolean = other === this
            override fun hashCode(): Int = System.identityHashCode(this)
        }

        val triggerFocus = FocusRequester()
        val toggleRowFocus = FocusRequester()
        val actionRowFocus = FocusRequester()
        val statusActionFocus = FocusRequester()
        val windowPillFocus = FocusRequester()
        val taskbarToggleFocus = FocusRequester()

        var triggerClicks = 0
        var dropdownChecked by mutableStateOf(false)
        var actionRowClicks = 0
        var statusActionClicks = 0
        var chatText by mutableStateOf("hello")
        var chatSubmits = 0
        var windowPillClicks = 0
        var taskbarToggleActive by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("win95")) {
                CompositionLocalProvider(LocalIndication provides spyLocalIndication) {
                    Column {
                        DesktopMenuBarTrigger(
                            label = "File",
                            expanded = false,
                            onClick = { triggerClicks++ },
                            focusRequester = triggerFocus,
                            modifier = Modifier.testTag("desktop_menu_trigger_test"),
                        )

                        DesktopDropdownMenuItemRow(
                            id = "toggle_row",
                            label = "Show HUD",
                            shortcutLabel = "Ctrl+H",
                            checked = dropdownChecked,
                            isActive = false,
                            enabled = true,
                            minHeight = 48.dp,
                            focusRequester = toggleRowFocus,
                            onFocused = {},
                            onClick = { dropdownChecked = !dropdownChecked },
                            modifier = Modifier.testTag("desktop_dropdown_toggle_test"),
                        )

                        DesktopDropdownMenuItemRow(
                            id = "action_row",
                            label = "Preferences",
                            shortcutLabel = "Ctrl+P",
                            checked = null,
                            isActive = false,
                            enabled = true,
                            minHeight = 48.dp,
                            focusRequester = actionRowFocus,
                            onFocused = {},
                            onClick = { actionRowClicks++ },
                            modifier = Modifier.testTag("desktop_dropdown_action_test"),
                        )

                        DesktopStatusActionButton(
                            onClick = { statusActionClicks++ },
                            modifier = Modifier
                                .focusRequester(statusActionFocus)
                                .testTag("desktop_status_action_test"),
                        ) {
                            Text("FPS")
                        }

                        DesktopInlineChatInput(
                            value = chatText,
                            onValueChange = { chatText = it },
                            onSubmit = { chatSubmits++ },
                            minWidth = 180.dp,
                            maxWidth = 260.dp,
                            height = 48.dp,
                        )

                        DesktopTaskbarWindowPill(
                            title = "Inventory",
                            isFocused = false,
                            isMinimized = false,
                            onClick = { windowPillClicks++ },
                            modifier = Modifier
                                .focusRequester(windowPillFocus)
                                .testTag("desktop_window_pill_test"),
                        )

                        DesktopTaskbarToggleButton(
                            accessibleLabel = "Camera HUD",
                            active = taskbarToggleActive,
                            enabled = true,
                            onClick = { taskbarToggleActive = !taskbarToggleActive },
                            modifier = Modifier
                                .focusRequester(taskbarToggleFocus)
                                .testTag("desktop_taskbar_toggle_test"),
                        ) { _ ->
                            Text("CAM")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(
            "DesktopChromeControls must pass ripple() rather than LocalIndication.current",
            0,
            localIndicationNodesCreated,
        )

        composeRule.runOnUiThread { val _ = triggerFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_trigger_test").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_menu_trigger_test").performClick()
        composeRule.waitForIdle()
        assertEquals(1, triggerClicks)

        composeRule.runOnUiThread { val _ = toggleRowFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_dropdown_toggle_test").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_dropdown_toggle_test").performClick()
        composeRule.waitForIdle()
        assertTrue(dropdownChecked)

        composeRule.runOnUiThread { val _ = actionRowFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_dropdown_action_test").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_dropdown_action_test").performClick()
        composeRule.waitForIdle()
        assertEquals(1, actionRowClicks)

        composeRule.runOnUiThread { val _ = statusActionFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_status_action_test").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_status_action_test").performClick()
        composeRule.waitForIdle()
        assertEquals(1, statusActionClicks)

        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
        val _ = sayButton.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = sayButton.assertIsFocused()
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(1, chatSubmits)

        composeRule.runOnUiThread { val _ = windowPillFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_window_pill_test").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_window_pill_test").performClick()
        composeRule.waitForIdle()
        assertEquals(1, windowPillClicks)

        composeRule.runOnUiThread { val _ = taskbarToggleFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_toggle_test").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_toggle_test").performClick()
        composeRule.waitForIdle()
        assertTrue(taskbarToggleActive)

        assertEquals(
            "Interacting with DesktopChromeControls must never create LocalIndication nodes",
            0,
            localIndicationNodesCreated,
        )
    }

    @Test
    fun win95DesktopChromeAndSegmentedControlsPlaceFocusRingBeforeBevelFrame() {
        val subViews = listOf(
            SubViewEntry("one", "One"),
            SubViewEntry("two", "Two"),
        )
        var chatText by mutableStateOf("hello")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WIN95) {
                val look = LocalLinkpointLook.current
                val raisedFrame = Modifier.retroBevelChrome(
                    look = look,
                    polarity = RetroBevelPolarity.RAISED,
                )
                val sunkenFrame = Modifier.retroBevelChrome(
                    look = look,
                    polarity = RetroBevelPolarity.SUNKEN,
                )
                Column {
                    DesktopMenuBarTrigger(
                        label = "File",
                        expanded = false,
                        onClick = {},
                        frameModifier = raisedFrame,
                        modifier = Modifier.testTag("win95_menu_trigger_order"),
                    )

                    DesktopInlineChatInput(
                        value = chatText,
                        onValueChange = { chatText = it },
                        onSubmit = {},
                        minWidth = 180.dp,
                        maxWidth = 260.dp,
                        height = 48.dp,
                        frameModifier = sunkenFrame,
                    )

                    DesktopTaskbarWindowPill(
                        title = "Inventory",
                        isFocused = false,
                        isMinimized = false,
                        onClick = {},
                        frameModifier = raisedFrame,
                        modifier = Modifier.testTag("win95_window_pill_order"),
                    )

                    DesktopTaskbarToggleButton(
                        accessibleLabel = "Camera HUD",
                        active = false,
                        enabled = true,
                        onClick = {},
                        frameModifier = raisedFrame,
                        modifier = Modifier.testTag("win95_taskbar_toggle_order"),
                    ) { _ ->
                        Text("CAM")
                    }

                    DesktopStatusActionButton(
                        onClick = {},
                        modifier = Modifier.testTag("win95_status_action_order"),
                    ) {
                        Text("FPS")
                    }

                    ThemedSegmentedSubViewBar(
                        entries = subViews,
                        selectedId = "one",
                        onSelect = {},
                        testTagProvider = { "win95_seg_${it.id}" },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertFocusRingPrecedesBevel("win95_menu_trigger_order")
        assertFocusRingPrecedesBevel("desktop_taskbar_chat_input_well")
        assertFocusRingPrecedesBevel("desktop_taskbar_chat_say")
        assertFocusRingPrecedesBevel("win95_window_pill_order")
        assertFocusRingPrecedesBevel("win95_taskbar_toggle_order")
        assertFocusRingPrecedesBevel("win95_status_action_order")
        val segModifiers = composeRule.onNodeWithTag("win95_seg_one", useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier }
        assertTrue(
            "Expected Bevel3DFrameElement in modifier chain for win95_seg_one",
            segModifiers.any { it is Bevel3DFrameElement },
        )
        assertEquals(
            "win95_seg_one relies on LocalIndication.current and must not attach redundant LinkpointFocusRingElement",
            0,
            segModifiers.count { it.javaClass.simpleName == "LinkpointFocusRingElement" },
        )
    }

    @Test
    fun win95MoreHubTilesAndProfileCardPlaceFocusRingBeforeBevelFrame() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WIN95) {
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = layout,
                    look = look,
                    glassEnabled = false,
                )
                Column {
                    MoreProfileCard(
                        accountLabel = "Resident Tester",
                        presenceStatus = PresenceStatus.ONLINE,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        glassEnabled = false,
                        onClick = {},
                    )
                    MoreHubTileGrid(
                        tiles = listOf(
                            MoreHubTileModel(
                                testTag = "win95_more_hub_tile_order",
                                title = "Settings",
                                subtitle = "Viewer preferences",
                                icon = Icons.Filled.Settings,
                                onClick = {},
                            ),
                        ),
                        columns = 1,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        tileShape = look.tileShape,
                        tileSurfaceColor = hubChrome.tileSurfaceColor,
                        profileAndTileBorder = hubChrome.profileAndTileBorder,
                        isFrosted = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertFocusRingPrecedesBevel("more_item_my_profile")
        assertFocusRingPrecedesBevel("win95_more_hub_tile_order")
    }

    @Test
    fun win95WorldChatInputWellPlacesFocusRingBeforeBevelFrame() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WIN95) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        composeRule.waitForIdle()
        assertFocusRingPrecedesBevel("world_chat_input_well")
    }

    @Test
    fun highContrastStepsUpFocusRingTo3dpAndSolidStroke() {
        val palette = Palettes.ALL.first()
        val standardWin95 = LookResolver.resolve(
            layout = LayoutPacks.WIN95,
            colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95, highContrast = false),
            extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95, highContrast = false),
            highContrast = false,
        )
        val highContrastWin95 = LookResolver.resolve(
            layout = LayoutPacks.WIN95,
            colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95, highContrast = true),
            extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95, highContrast = true),
            highContrast = true,
        )

        // Standard Retro OS keeps 2.dp dotted focus ring
        assertEquals(FocusRingStyle.DOTTED, LookResolver.focusRingStyleFor(LayoutPacks.WIN95))
        assertEquals(FocusRingStyle.DOTTED, standardWin95.focusRingStyle)
        assertEquals(DEFAULT_FOCUS_RING_WIDTH, resolveFocusRingWidth(standardWin95))

        // High Contrast Retro OS switches to 3.dp solid focus ring
        assertEquals(FocusRingStyle.SOLID, LookResolver.focusRingStyleFor(LayoutPacks.WIN95, highContrast = true))
        assertEquals(FocusRingStyle.SOLID, highContrastWin95.focusRingStyle)
        assertEquals(HIGH_CONTRAST_FOCUS_RING_WIDTH, resolveFocusRingWidth(highContrastWin95))
        assertEquals(3.dp, resolveFocusRingWidth(highContrastWin95, baseRingWidth = 1.dp))
        // Custom caller ringWidth larger than 3.dp is preserved
        assertEquals(4.dp, resolveFocusRingWidth(highContrastWin95, baseRingWidth = 4.dp))

        // Every layout pack resolves to SOLID + 3.dp in High Contrast mode
        for (layout in LayoutPacks.ALL) {
            val hcLook = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(palette, layout, highContrast = true),
                extra = buildLinkpointExtraColors(palette, layout, highContrast = true),
                highContrast = true,
            )
            assertEquals("${layout.key} High Contrast must use SOLID focus ring", FocusRingStyle.SOLID, hcLook.focusRingStyle)
            assertEquals("${layout.key} High Contrast must resolve to 3.dp ring width", 3.dp, resolveFocusRingWidth(hcLook))
        }

        // Verify drawn stroke geometry for 3.dp solid ring + 1.dp halo (= 5.dp total = 10px at 2x density)
        val density = Density(density = 2f)
        val drawScope = CanvasDrawScope()
        val hcCanvas = RecordingRectCanvas()
        val hcRingWidth = resolveFocusRingWidth(highContrastWin95)
        drawScope.draw(density, LayoutDirection.Ltr, hcCanvas, Size(200f, 96f)) {
            drawInsetFocusRing(
                shape = RectangleShape,
                ringColor = highContrastWin95.focusRingColor,
                haloColor = highContrastWin95.focusRingHaloColor,
                ringWidth = hcRingWidth,
                focusRingStyle = highContrastWin95.focusRingStyle,
                extraInset = highContrastWin95.focusRingExtraInset,
            )
        }
        assertEquals(2, hcCanvas.drawnRects.size)
        val (hcHalo, hcRing) = hcCanvas.drawnRects
        assertEquals(Rect(5f, 5f, 195f, 91f), hcHalo.rect)
        assertEquals(10f, hcHalo.strokeWidth, 0.01f)
        assertNull("High Contrast halo stroke must be solid", hcHalo.pathEffect)
        assertEquals(Rect(5f, 5f, 195f, 91f), hcRing.rect)
        assertEquals(6f, hcRing.strokeWidth, 0.01f)
        assertNull("High Contrast primary ring stroke must be solid", hcRing.pathEffect)

        // Control narrower than 5.dp total ring-plus-halo width (10px at 2x density) falls back cleanly
        val narrowCanvas = RecordingRectCanvas()
        drawScope.draw(density, LayoutDirection.Ltr, narrowCanvas, Size(10f, 10f)) {
            drawInsetFocusRing(
                shape = RectangleShape,
                ringColor = highContrastWin95.focusRingColor,
                haloColor = highContrastWin95.focusRingHaloColor,
                ringWidth = hcRingWidth,
                focusRingStyle = highContrastWin95.focusRingStyle,
                extraInset = highContrastWin95.focusRingExtraInset,
            )
        }
        assertEquals(2, narrowCanvas.drawnRects.size)
        val (narrowHalo, narrowRing) = narrowCanvas.drawnRects
        assertEquals(Rect(0f, 0f, 10f, 10f), narrowHalo.rect)
        assertNull(narrowHalo.pathEffect)
        assertEquals(Rect(0f, 0f, 10f, 10f), narrowRing.rect)
        assertNull(narrowRing.pathEffect)
    }

    @Test
    fun retroOsHighContrastThemeAndThemedTextFieldFallBackToSolidFocusStroke() {
        // ThemedTextFields guard enforces solid focus stroke in High Contrast even if DOTTED is passed
        assertTrue(
            "Standard focused Retro OS text field should use dotted focus stroke",
            resolveRetroTextFieldUsesDottedFocusStroke(
                isError = false,
                isFocused = true,
                focusRingStyle = FocusRingStyle.DOTTED,
                highContrast = false,
            ),
        )
        assertFalse(
            "High Contrast focused Retro OS text field must fall back to solid stroke even when DOTTED is passed",
            resolveRetroTextFieldUsesDottedFocusStroke(
                isError = false,
                isFocused = true,
                focusRingStyle = FocusRingStyle.DOTTED,
                highContrast = true,
            ),
        )
        assertFalse(
            "Errored Retro OS text field must keep solid error stroke",
            resolveRetroTextFieldUsesDottedFocusStroke(
                isError = true,
                isFocused = true,
                focusRingStyle = FocusRingStyle.DOTTED,
                highContrast = false,
            ),
        )

        var highContrast by mutableStateOf(true)
        var observedStyle: FocusRingStyle? = null
        var observedRingWidth: Dp? = null
        val fieldFocus = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.WIN95,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                observedStyle = look.focusRingStyle
                observedRingWidth = resolveFocusRingWidth(look)
                ThemedTextField(
                    value = "Linkpoint",
                    onValueChange = {},
                    modifier = Modifier
                        .focusRequester(fieldFocus)
                        .testTag("retro_hc_text_field"),
                )
            }
        }

        assertEquals(FocusRingStyle.SOLID, observedStyle)
        assertEquals(3.dp, observedRingWidth)

        composeRule.runOnUiThread { val _ = fieldFocus.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("retro_hc_text_field").assertIsFocused()

        composeRule.runOnUiThread { highContrast = false }
        composeRule.waitForIdle()
        assertEquals(FocusRingStyle.DOTTED, observedStyle)
        assertEquals(2.dp, observedRingWidth)
    }

    private fun assertFocusRingPrecedesBevel(tag: String) {
        val modifiers = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier }
        val focusIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "LinkpointFocusRingElement" }
        val bevelIndex = modifiers.indexOfFirst { it is Bevel3DFrameElement }

        assertTrue("Expected LinkpointFocusRingElement in modifier chain for $tag", focusIndex >= 0)
        assertTrue("Expected Bevel3DFrameElement in modifier chain for $tag", bevelIndex >= 0)
        assertTrue(
            "LinkpointFocusRingElement ($focusIndex) must precede Bevel3DFrameElement ($bevelIndex) on $tag so focus ring paints after bevel",
            focusIndex < bevelIndex,
        )
    }

    private data class RecordedRectStroke(
        val rect: Rect,
        val strokeWidth: Float,
        val pathEffect: PathEffect?,
    )

    private class RecordingRectCanvas : Canvas {
        val drawnRects = mutableListOf<RecordedRectStroke>()

        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            drawnRects += RecordedRectStroke(
                rect = Rect(left, top, right, bottom),
                strokeWidth = paint.strokeWidth,
                pathEffect = paint.pathEffect,
            )
        }

        override fun save() = Unit
        override fun restore() = Unit
        override fun saveLayer(bounds: Rect, paint: Paint) = Unit
        override fun translate(dx: Float, dy: Float) = Unit
        override fun scale(sx: Float, sy: Float) = Unit
        override fun rotate(degrees: Float) = Unit
        override fun skew(sx: Float, sy: Float) = Unit
        override fun concat(matrix: androidx.compose.ui.graphics.Matrix) = Unit
        override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) = Unit
        override fun clipPath(path: Path, clipOp: ClipOp) = Unit
        override fun drawLine(p1: Offset, p2: Offset, paint: Paint) = Unit
        override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, radiusX: Float, radiusY: Float, paint: Paint) = Unit
        override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) = Unit
        override fun drawCircle(center: Offset, radius: Float, paint: Paint) = Unit
        override fun drawArc(left: Float, top: Float, right: Float, bottom: Float, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) = Unit
        override fun drawPath(path: Path, paint: Paint) = Unit
        override fun drawImage(image: ImageBitmap, topLeftOffset: Offset, paint: Paint) = Unit
        override fun drawImageRect(image: ImageBitmap, srcOffset: IntOffset, srcSize: IntSize, dstOffset: IntOffset, dstSize: IntSize, paint: Paint) = Unit
        override fun drawPoints(pointMode: PointMode, points: List<Offset>, paint: Paint) = Unit
        override fun drawRawPoints(pointMode: PointMode, points: FloatArray, paint: Paint) = Unit
        override fun drawVertices(vertices: Vertices, blendMode: BlendMode, paint: Paint) = Unit
        override fun enableZ() = Unit
        override fun disableZ() = Unit
    }
}
