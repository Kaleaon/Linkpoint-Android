package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.AdaptiveM3NavigationRail
import app.linkpoint.viewer.ui.AdaptiveM3NavigationRailItem
import app.linkpoint.viewer.ui.NavDestination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying hover, press, focus, and disabled state wiring
 * across all six shared interactive primitives:
 * [ThemedHoldActionButton], clickable [ThemedCard], [ThemedExpandableRow],
 * [ThemedNavigationBarItem], [ThemedNavigationRailItem], and beveled [ToolPanelCloseButton].
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalTestApi::class)
class SixSharedControlStatesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private data class CapturedOverlayDraw(
        val shape: Shape?,
        val drawBorder: Boolean?,
    )

    private fun modifierInfosForTag(tag: String, useUnmergedTree: Boolean = false): List<ModifierInfo> = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree)
        .fetchSemanticsNode()
        .layoutInfo
        .getModifierInfo()

    private fun hasHoverable(tag: String): Boolean = modifierInfosForTag(tag).any { it.modifier.javaClass.simpleName == "HoverableElement" }

    private fun pointerHoverIcons(tag: String): List<PointerIcon> = modifierInfosForTag(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "PointerHoverIconModifierElement") return@mapNotNull null
        val iconField = mod.javaClass.declaredFields.firstOrNull { it.name == "icon" } ?: return@mapNotNull null
        iconField.isAccessible = true
        iconField.get(mod) as? PointerIcon
    }

    private fun focusRingCount(tag: String): Int = modifierInfosForTag(tag).count { it.modifier.javaClass.simpleName == "LinkpointFocusRingElement" }

    private fun graphicsLayerAlphas(tag: String, useUnmergedTree: Boolean = false): List<Float> = modifierInfosForTag(tag, useUnmergedTree = useUnmergedTree).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "GraphicsLayerElement") return@mapNotNull null
        val alphaField = mod.javaClass.declaredFields.firstOrNull { it.name == "alpha" } ?: return@mapNotNull null
        alphaField.isAccessible = true
        alphaField.get(mod) as? Float
    }

    private fun interactiveOverlayDraws(tag: String): List<CapturedOverlayDraw> = modifierInfosForTag(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        var capturedShape: Shape? = null
        var capturedDrawBorder: Boolean? = null
        var hasVisuals = false
        lambda.javaClass.declaredFields.forEach { field ->
            field.isAccessible = true
            val value = field.get(lambda)
            when {
                value is Shape -> capturedShape = value

                value is Boolean && (field.name.contains("drawBorder") || field.type == java.lang.Boolean.TYPE) ->
                    capturedDrawBorder = value

                value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
            }
        }
        if (hasVisuals) {
            CapturedOverlayDraw(shape = capturedShape, drawBorder = capturedDrawBorder)
        } else {
            null
        }
    }

    @Test
    fun themedHoldActionButtonWiresHoverDisabledFocusAndBalancedPressInteractions() {
        val enabledInteraction = MutableInteractionSource()
        val disabledInteraction = MutableInteractionSource()
        val enabledEvents = mutableListOf<Interaction>()
        val disabledEvents = mutableListOf<Interaction>()
        var enabledHoldStarts = 0
        var enabledHoldEnds = 0
        var disabledHoldStarts = 0
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LaunchedEffect(enabledInteraction) {
                enabledInteraction.interactions.collect { enabledEvents += it }
            }
            LaunchedEffect(disabledInteraction) {
                disabledInteraction.interactions.collect { disabledEvents += it }
            }
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    ThemedHoldActionButton(
                        active = false,
                        onHoldStart = { enabledHoldStarts++ },
                        onHoldEnd = { enabledHoldEnds++ },
                        onAccessibleActivate = {},
                        contentDescription = "Push to talk",
                        stateDescription = "Idle",
                        enabled = true,
                        playInteractionSound = false,
                        interactionSource = enabledInteraction,
                        modifier = Modifier.testTag("hold_enabled"),
                    ) {
                        Text("Talk")
                    }
                    ThemedHoldActionButton(
                        active = false,
                        onHoldStart = { disabledHoldStarts++ },
                        onHoldEnd = {},
                        onAccessibleActivate = {},
                        contentDescription = "Push to talk disabled",
                        stateDescription = "Unavailable",
                        enabled = false,
                        playInteractionSound = false,
                        interactionSource = disabledInteraction,
                        modifier = Modifier.testTag("hold_disabled"),
                    ) {
                        Text("Muted")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("hold_enabled")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        assertTrue("Enabled hold button must attach HoverableElement", hasHoverable("hold_enabled"))
        assertEquals(listOf(PointerIcon.Hand), pointerHoverIcons("hold_enabled"))
        assertTrue(
            "Enabled hold button must not be dimmed",
            graphicsLayerAlphas("hold_enabled").none { it == ThemedControlStateTokens.DISABLED_ALPHA },
        )
        assertTrue("Resting hold button must not draw interactive overlay", interactiveOverlayDraws("hold_enabled").isEmpty())

        assertFalse("Disabled hold button must not attach HoverableElement", hasHoverable("hold_disabled"))
        assertTrue("Disabled hold button must not attach PointerIcon.Hand", pointerHoverIcons("hold_disabled").isEmpty())
        assertTrue(
            "Disabled hold button must delegate disabled styling to ThemedSurface without layer-alpha dimming",
            modifierInfosForTag("hold_disabled").none { it.modifier is ThemedEnabledStateElement } &&
                graphicsLayerAlphas("hold_disabled").none { it == ThemedControlStateTokens.DISABLED_ALPHA },
        )

        // Hover on enabled vs disabled.
        val hover = HoverInteraction.Enter()
        val disabledHover = HoverInteraction.Enter()
        scope.launch {
            enabledInteraction.emit(hover)
            disabledInteraction.emit(disabledHover)
        }
        composeRule.waitForIdle()
        assertEquals(1, interactiveOverlayDraws("hold_enabled").size)
        assertTrue("Disabled hold button must stay inert on hover", interactiveOverlayDraws("hold_disabled").isEmpty())
        scope.launch {
            enabledInteraction.emit(HoverInteraction.Exit(hover))
            disabledInteraction.emit(HoverInteraction.Exit(disabledHover))
        }
        composeRule.waitForIdle()
        assertTrue(interactiveOverlayDraws("hold_enabled").isEmpty())

        // Pointer hold -> normal release emits Press + Release.
        enabledEvents.clear()
        val _ = composeRule.onNodeWithTag("hold_enabled").performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertEquals(1, enabledHoldStarts)
        assertEquals(0, enabledHoldEnds)
        val firstPress = enabledEvents.filterIsInstance<PressInteraction.Press>().single()
        assertEquals(1, interactiveOverlayDraws("hold_enabled").size)

        val _ = composeRule.onNodeWithTag("hold_enabled").performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(1, enabledHoldEnds)
        val firstRelease = enabledEvents.filterIsInstance<PressInteraction.Release>().single()
        assertSame(firstPress, firstRelease.press)
        assertTrue(interactiveOverlayDraws("hold_enabled").isEmpty())

        // Pointer hold -> cancel emits Press + Cancel.
        enabledEvents.clear()
        val _ = composeRule.onNodeWithTag("hold_enabled").performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertEquals(2, enabledHoldStarts)
        val secondPress = enabledEvents.filterIsInstance<PressInteraction.Press>().single()

        val _ = composeRule.onNodeWithTag("hold_enabled").performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertEquals(2, enabledHoldEnds)
        val cancel = enabledEvents.filterIsInstance<PressInteraction.Cancel>().single()
        assertSame(secondPress, cancel.press)
        assertTrue(interactiveOverlayDraws("hold_enabled").isEmpty())

        // Disabled hold button ignores pointer press and emits no PressInteraction.
        disabledEvents.clear()
        val _ = composeRule.onNodeWithTag("hold_disabled").performTouchInput {
            down(center)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(0, disabledHoldStarts)
        assertTrue(disabledEvents.filterIsInstance<PressInteraction>().isEmpty())

        // Focusable when enabled, not focusable when disabled.
        val _ = composeRule.onNodeWithTag("hold_enabled").requestFocus().assertIsFocused()
        val _ = composeRule.onNodeWithTag("hold_disabled").assertIsNotFocused()
    }

    @Test
    fun clickableThemedCardWiresInteractiveStateAndPreservesRestingBounds() {
        var clickCount = 0
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("paper"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.padding(16.dp)) {
                    ThemedCard(
                        onClick = { clickCount++ },
                        playInteractionSound = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clickable_card"),
                    ) {
                        Text("Clickable Card")
                    }
                    ThemedCard(
                        onClick = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("static_card"),
                    ) {
                        Text("Static Card")
                    }
                }
            }
        }

        val look = requireNotNull(capturedLook)
        val clickableNode = composeRule.onNodeWithTag("clickable_card")
        val _ = clickableNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val restingBounds = clickableNode.fetchSemanticsNode().boundsInRoot

        assertTrue("Clickable ThemedCard must attach HoverableElement", hasHoverable("clickable_card"))
        assertEquals(listOf(PointerIcon.Hand), pointerHoverIcons("clickable_card"))
        assertEquals(1, focusRingCount("clickable_card"))
        assertTrue("Resting clickable card must not draw interactive overlay", interactiveOverlayDraws("clickable_card").isEmpty())

        assertFalse("Non-clickable ThemedCard must not attach HoverableElement", hasHoverable("static_card"))
        assertTrue("Non-clickable ThemedCard must not attach PointerIcon.Hand", pointerHoverIcons("static_card").isEmpty())

        val _ = clickableNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val hoveredOverlays = interactiveOverlayDraws("clickable_card")
        assertEquals(1, hoveredOverlays.size)
        assertEquals(look.cardShape, hoveredOverlays.single().shape)
        assertEquals(restingBounds, clickableNode.fetchSemanticsNode().boundsInRoot)

        val _ = clickableNode.performMouseInput { exit() }
        composeRule.waitForIdle()
        assertTrue(interactiveOverlayDraws("clickable_card").isEmpty())

        val _ = clickableNode.requestFocus().assertIsFocused()
        val _ = clickableNode.performClick()
        assertEquals(1, clickCount)
    }

    @Test
    fun themedExpandableRowWiresHoverPressFocusAndDisabledDimmingWhilePreservingSemantics() {
        val enabledInteraction = MutableInteractionSource()
        val disabledInteraction = MutableInteractionSource()
        var enabledExpanded by mutableStateOf(false)
        var disabledClicks = 0
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    ThemedExpandableRow(
                        expanded = enabledExpanded,
                        onClick = { enabledExpanded = !enabledExpanded },
                        enabled = true,
                        interactionSource = enabledInteraction,
                        modifier = Modifier.testTag("expandable_enabled"),
                    ) {
                        Text("Group Roles")
                    }
                    ThemedExpandableRow(
                        expanded = false,
                        onClick = { disabledClicks++ },
                        enabled = false,
                        interactionSource = disabledInteraction,
                        modifier = Modifier.testTag("expandable_disabled"),
                    ) {
                        Text("Locked Roles")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("expandable_enabled")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertTrue("Enabled expandable row must attach HoverableElement", hasHoverable("expandable_enabled"))
        assertEquals(listOf(PointerIcon.Hand), pointerHoverIcons("expandable_enabled"))
        assertEquals(1, focusRingCount("expandable_enabled"))
        assertTrue(interactiveOverlayDraws("expandable_enabled").isEmpty())

        assertFalse("Disabled expandable row must not attach HoverableElement", hasHoverable("expandable_disabled"))
        assertTrue("Disabled expandable row must not attach PointerIcon.Hand", pointerHoverIcons("expandable_disabled").isEmpty())
        assertTrue(
            "Disabled expandable row must apply DISABLED_ALPHA dimming",
            graphicsLayerAlphas("expandable_disabled").contains(ThemedControlStateTokens.DISABLED_ALPHA),
        )

        // Preserves TalkBack expandable semantics on both enabled and disabled rows.
        val enabledSemantics = composeRule.onNodeWithTag("expandable_enabled").fetchSemanticsNode().config
        val disabledSemantics = composeRule.onNodeWithTag("expandable_disabled").fetchSemanticsNode().config
        assertEquals(Role.Button, enabledSemantics.getOrNull(SemanticsProperties.Role))
        assertEquals(Role.Button, disabledSemantics.getOrNull(SemanticsProperties.Role))
        assertFalse(enabledSemantics.getOrNull(SemanticsProperties.StateDescription).isNullOrBlank())
        assertFalse(disabledSemantics.getOrNull(SemanticsProperties.StateDescription).isNullOrBlank())

        // Hover and press interactions on enabled row; disabled row stays inert.
        val hover = HoverInteraction.Enter()
        val disabledHover = HoverInteraction.Enter()
        scope.launch {
            enabledInteraction.emit(hover)
            disabledInteraction.emit(disabledHover)
        }
        composeRule.waitForIdle()
        assertEquals(1, interactiveOverlayDraws("expandable_enabled").size)
        assertTrue(interactiveOverlayDraws("expandable_disabled").isEmpty())

        val press = PressInteraction.Press(Offset.Zero)
        scope.launch { enabledInteraction.emit(press) }
        composeRule.waitForIdle()
        assertEquals(1, interactiveOverlayDraws("expandable_enabled").size)

        scope.launch {
            enabledInteraction.emit(PressInteraction.Release(press))
            enabledInteraction.emit(HoverInteraction.Exit(hover))
            disabledInteraction.emit(HoverInteraction.Exit(disabledHover))
        }
        composeRule.waitForIdle()
        assertTrue(interactiveOverlayDraws("expandable_enabled").isEmpty())

        // Focus and click behavior.
        val _ = composeRule.onNodeWithTag("expandable_enabled").requestFocus().assertIsFocused()
        val _ = composeRule.onNodeWithTag("expandable_enabled").performClick()
        assertTrue(enabledExpanded)
        val _ = composeRule.onNodeWithTag("expandable_disabled").performClick()
        assertEquals(0, disabledClicks)
    }

    @Test
    fun themedNavigationBarAndRailItemsWireInteractiveStateAndSingleFocusRing() {
        val barEnabledInteraction = MutableInteractionSource()
        val barDisabledInteraction = MutableInteractionSource()
        val railEnabledInteraction = MutableInteractionSource()
        val railDisabledInteraction = MutableInteractionSource()
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column {
                    NavigationBar {
                        ThemedNavigationBarItem(
                            selected = true,
                            onClick = {},
                            enabled = true,
                            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                            label = { Text("World") },
                            interactionSource = barEnabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("nav_bar_enabled"),
                        )
                        ThemedNavigationBarItem(
                            selected = false,
                            onClick = {},
                            enabled = false,
                            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                            label = { Text("Locked") },
                            interactionSource = barDisabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("nav_bar_disabled"),
                        )
                    }
                    NavigationRail {
                        ThemedNavigationRailItem(
                            selected = true,
                            onClick = {},
                            enabled = true,
                            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                            label = { Text("World") },
                            interactionSource = railEnabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("nav_rail_enabled"),
                        )
                        ThemedNavigationRailItem(
                            selected = false,
                            onClick = {},
                            enabled = false,
                            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                            label = { Text("Locked") },
                            interactionSource = railDisabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("nav_rail_disabled"),
                        )
                    }
                    AdaptiveM3NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                    ) {
                        AdaptiveM3NavigationRailItem(
                            selected = true,
                            destination = NavDestination.WORLD,
                            onClick = {},
                            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                            label = { Text("Adaptive") },
                            modifier = Modifier.testTag("adaptive_rail_item"),
                        )
                    }
                }
            }
        }

        val look = requireNotNull(capturedLook)
        val enabledPairs = listOf(
            "nav_bar_enabled" to barEnabledInteraction,
            "nav_rail_enabled" to railEnabledInteraction,
        )
        val disabledPairs = listOf(
            "nav_bar_disabled" to barDisabledInteraction,
            "nav_rail_disabled" to railDisabledInteraction,
        )

        for ((tag, interaction) in enabledPairs) {
            assertTrue("$tag must attach HoverableElement", hasHoverable(tag))
            assertEquals("$tag must attach PointerIcon.Hand", listOf(PointerIcon.Hand), pointerHoverIcons(tag))
            assertEquals("$tag must attach exactly one internal focus ring", 1, focusRingCount(tag))
            assertTrue("$tag must not draw overlay at rest", interactiveOverlayDraws(tag).isEmpty())

            val hover = HoverInteraction.Enter()
            scope.launch { interaction.emit(hover) }
            composeRule.waitForIdle()
            val hovered = interactiveOverlayDraws(tag)
            assertEquals("$tag must draw 1 hover overlay", 1, hovered.size)
            assertEquals("$tag overlay shape must match navIndicatorShape", look.navIndicatorShape, hovered.single().shape)

            val press = PressInteraction.Press(Offset.Zero)
            scope.launch { interaction.emit(press) }
            composeRule.waitForIdle()
            assertEquals("$tag must draw 1 pressed overlay", 1, interactiveOverlayDraws(tag).size)

            scope.launch {
                interaction.emit(PressInteraction.Release(press))
                interaction.emit(HoverInteraction.Exit(hover))
            }
            composeRule.waitForIdle()
            assertTrue("$tag must clear overlay after release/exit", interactiveOverlayDraws(tag).isEmpty())

            val _ = composeRule.onNodeWithTag(tag).requestFocus().assertIsFocused()
        }

        for ((tag, interaction) in disabledPairs) {
            assertFalse("$tag must not attach HoverableElement", hasHoverable(tag))
            assertTrue("$tag must not attach PointerIcon.Hand", pointerHoverIcons(tag).isEmpty())
            val hover = HoverInteraction.Enter()
            scope.launch { interaction.emit(hover) }
            composeRule.waitForIdle()
            assertTrue("$tag must stay inert on hover", interactiveOverlayDraws(tag).isEmpty())
            scope.launch { interaction.emit(HoverInteraction.Exit(hover)) }
            composeRule.waitForIdle()
        }

        // AdaptiveM3NavigationRailItem delegates to ThemedNavigationRailItem with a single focus ring.
        assertEquals(
            "AdaptiveM3NavigationRailItem must draw exactly one focus ring without duplication",
            1,
            focusRingCount("adaptive_rail_item"),
        )
    }

    @Test
    fun beveledToolPanelCloseButtonWiresBorderlessHoverOverlayAndPreservesBevelPolarity() {
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var enabledClosed = 0
        var disabledClosed = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("paper"),
                layout = LayoutPacks.WIN95,
            ) {
                capturedLook = LocalLinkpointLook.current
                val iconTint = MaterialTheme.colorScheme.onSurface
                Column(modifier = Modifier.padding(16.dp)) {
                    ToolPanelCloseButton(
                        onClose = { enabledClosed++ },
                        contentDescription = "Close panel",
                        closeStyle = PanelCloseStyle.BEVELED_SQUARE,
                        tint = iconTint,
                        iconSize = null,
                        closeTestTag = "bevel_close_enabled",
                        playInteractionSound = false,
                        closeEnabled = true,
                    )
                    ToolPanelCloseButton(
                        onClose = { disabledClosed++ },
                        contentDescription = "Close panel disabled",
                        closeStyle = PanelCloseStyle.BEVELED_SQUARE,
                        tint = iconTint,
                        iconSize = null,
                        closeTestTag = "bevel_close_disabled",
                        playInteractionSound = false,
                        closeEnabled = false,
                    )
                }
            }
        }

        val look = requireNotNull(capturedLook)
        assertTrue("WIN95 pack must enable retroControlBevel", look.retroControlBevel.enabled)
        assertEquals(
            "Resting bevel polarity must match raisedPolarity",
            look.retroControlBevel.raisedPolarity,
            resolveRetroCloseBevelRaised(isPressed = false, tokens = look.retroControlBevel),
        )
        assertEquals(
            "Pressed bevel polarity must reverse to sunkenPolarity",
            look.retroControlBevel.sunkenPolarity,
            resolveRetroCloseBevelRaised(isPressed = true, tokens = look.retroControlBevel),
        )

        val enabledNode = composeRule.onNodeWithTag("bevel_close_enabled")
        val _ = enabledNode
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        assertTrue("Enabled beveled close button must attach HoverableElement", hasHoverable("bevel_close_enabled"))
        assertEquals(listOf(PointerIcon.Hand), pointerHoverIcons("bevel_close_enabled"))
        assertEquals(1, focusRingCount("bevel_close_enabled"))
        assertTrue(interactiveOverlayDraws("bevel_close_enabled").isEmpty())

        assertFalse("Disabled beveled close button must not attach HoverableElement", hasHoverable("bevel_close_disabled"))
        assertTrue("Disabled beveled close button must not attach PointerIcon.Hand", pointerHoverIcons("bevel_close_disabled").isEmpty())

        val _ = enabledNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val hoveredOverlays = interactiveOverlayDraws("bevel_close_enabled")
        assertEquals("Hovered beveled close button must draw 1 overlay", 1, hoveredOverlays.size)
        assertEquals(RectangleShape, hoveredOverlays.single().shape)
        assertEquals(
            "Beveled close button must suppress 4-sided box hover border",
            false,
            hoveredOverlays.single().drawBorder,
        )

        val _ = enabledNode.performMouseInput { exit() }
        composeRule.waitForIdle()
        assertTrue(interactiveOverlayDraws("bevel_close_enabled").isEmpty())

        val disabledNode = composeRule.onNodeWithTag("bevel_close_disabled")
        val _ = disabledNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        assertTrue("Disabled beveled close button must stay inert on hover", interactiveOverlayDraws("bevel_close_disabled").isEmpty())
        val _ = disabledNode.performMouseInput { exit() }
        composeRule.waitForIdle()

        val _ = enabledNode.requestFocus().assertIsFocused()
        val _ = enabledNode.performClick()
        assertEquals(1, enabledClosed)
        val _ = disabledNode.performClick()
        assertEquals(0, disabledClosed)
    }
}
