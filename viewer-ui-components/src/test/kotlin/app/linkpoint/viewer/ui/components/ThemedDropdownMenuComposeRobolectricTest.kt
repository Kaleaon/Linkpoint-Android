package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedDropdownMenu] and
 * [ThemedExposedDropdownMenu] resolve and apply active layout-pack shape, surface, border,
 * and shadow tokens across sharp, beveled, framed, and translucent layout packs while
 * preserving `testTag`, dismiss behavior, and keyboard focus.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedDropdownMenuComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val representativePackKeys = listOf(
        "metro", // sharp FLAT (elevatedChrome = false)
        "swiss", // sharp RULE (flatOverlayChrome = true)
        "skeuomorph", // BEVEL (elevatedChrome = true)
        "brutalist", // sharp framed BOX (elevatedChrome = false)
        "cyberpunk", // chamfered framed CHAMFER (elevatedChrome = false)
        "stargate", // chamfered framed CHAMFER (elevatedChrome = true)
        "rule_rail", // Art Deco stepped frame RULE (elevatedChrome = true)
        "liquid_glass", // translucent FROSTED (elevatedChrome = true)
    )

    private val chamferedPackKeys = setOf("cyberpunk", "stargate")

    @Composable
    private fun WithPackTheme(packKey: String, content: @Composable () -> Unit) {
        LinkpointTheme(
            palette = Palettes.requireByKey("cyberv"),
            layout = LayoutPacks.byKey(packKey),
            content = content,
        )
    }

    @Test
    fun resolveThemedDropdownContainerStyleMatchesPackTokensAcrossPackFamilies() {
        var activePack by mutableStateOf(representativePackKeys.first())
        val capturedLooks = mutableMapOf<String, ResolvedLook>()
        val capturedStyles = mutableMapOf<String, ThemedDropdownContainerStyle>()

        composeRule.setContent {
            WithPackTheme(activePack) {
                val look = LocalLinkpointLook.current
                capturedLooks[activePack] = look
                capturedStyles[activePack] = resolveThemedDropdownContainerStyle(look)
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            composeRule.waitForIdle()
            val look = requireNotNull(capturedLooks[packKey]) { "Missing look for $packKey" }
            val style = requireNotNull(capturedStyles[packKey]) { "Missing style for $packKey" }

            assertEquals("shape mismatch for $packKey", look.panelShape, style.shape)
            assertEquals("containerColor mismatch for $packKey", look.viewportOverlaySurface, style.containerColor)
            val expectedBorder = if (LookResolver.toolPanelChromeFor(look.navChrome).frameOwnsOuterBorder) {
                null
            } else {
                look.panelBorder ?: look.viewportOverlayBorder
            }
            assertEquals("border mismatch for $packKey", expectedBorder, style.border)
            assertEquals("tonalElevation must be 0.dp for $packKey", 0.dp, style.tonalElevation)
            val expectedShadow = if (look.overlayShadowPolicy == ShadowPolicy.ELEVATED) {
                if (look.cardElevation > 0.dp) look.cardElevation else 4.dp
            } else {
                0.dp
            }
            assertEquals("shadowElevation mismatch for $packKey", expectedShadow, style.shadowElevation)
        }

        // Sharp flat pack: 0dp shadow, elevated viewport overlay surface, contrast-verified viewport overlay border, sharp RectangleShape.
        val metroLook = requireNotNull(capturedLooks["metro"])
        val metroStyle = requireNotNull(capturedStyles["metro"])
        assertEquals(RectangleShape, metroStyle.shape)
        assertEquals(metroLook.viewportOverlaySurface, metroStyle.containerColor)
        assertNotNull(metroStyle.border)
        assertEquals(metroLook.viewportOverlayBorder, metroStyle.border)
        assertEquals(0.dp, metroStyle.shadowElevation)

        // Sharp framed pack: 0dp shadow, opaque container, contrast-verified border, sharp RectangleShape.
        val brutalistStyle = requireNotNull(capturedStyles["brutalist"])
        assertEquals(RectangleShape, brutalistStyle.shape)
        assertEquals("Brutalist dropdown containerColor must be opaque", 1f, brutalistStyle.containerColor.alpha, 0.0001f)
        assertNotNull(brutalistStyle.border)
        assertEquals(0.dp, brutalistStyle.shadowElevation)

        // Swiss Grid pack: sharp RectangleShape on both dropdown container and desktop dropdown items.
        val swissLook = requireNotNull(capturedLooks["swiss"])
        val swissStyle = requireNotNull(capturedStyles["swiss"])
        assertEquals(RectangleShape, swissStyle.shape)
        assertEquals(RectangleShape, resolveDesktopDropdownMenuItemShape(swissLook))
        assertNotNull(swissStyle.border)
        assertEquals(0.dp, swissStyle.shadowElevation)

        // Beveled pack: elevated chrome with non-zero shadow and border.
        val skeuomorphStyle = requireNotNull(capturedStyles["skeuomorph"])
        assertNotNull(skeuomorphStyle.border)
        assertTrue("Beveled pack should have non-zero shadow", skeuomorphStyle.shadowElevation > 0.dp)

        // Stargate Command pack: elevated chrome with null default border so stargateTacticalFrame draws without double outlines.
        val stargateStyle = requireNotNull(capturedStyles["stargate"])
        assertNull("Stargate pack should suppress default dropdown border", stargateStyle.border)
        assertTrue("Stargate pack should have non-zero shadow", stargateStyle.shadowElevation > 0.dp)

        // Art Deco pack: elevated chrome with null default border so artDecoSteppedFrame draws without double outlines.
        val artDecoStyle = requireNotNull(capturedStyles["rule_rail"])
        assertNull("Art Deco pack should suppress default dropdown border", artDecoStyle.border)
        assertTrue("Art Deco pack should have non-zero shadow", artDecoStyle.shadowElevation > 0.dp)

        // Translucent frosted pack: elevated chrome with alpha < 1f panel surface and border.
        val glassStyle = requireNotNull(capturedStyles["liquid_glass"])
        assertNotNull(glassStyle.border)
        assertTrue("Translucent pack should have translucent panelSurface", glassStyle.containerColor.alpha < 1f)
        assertTrue("Translucent pack should have non-zero shadow", glassStyle.shadowElevation > 0.dp)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedDropdownMenuPreservesTestTagSelectionAndEscapeDismissAcrossPacks() {
        var activePack by mutableStateOf(representativePackKeys.first())
        var expanded by mutableStateOf(false)
        var selectedItem by mutableStateOf<String?>(null)
        var dismissCount = 0
        var inputModeManager: InputModeManager? = null

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.key(activePack) {
                WithPackTheme(activePack) {
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        Box {
                            ThemedButton(
                                onClick = { expanded = true },
                                modifier = Modifier.testTag("dropdown_trigger"),
                                playInteractionSound = false,
                            ) {
                                Text("Open Menu")
                            }
                            ThemedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = {
                                    dismissCount++
                                    expanded = false
                                },
                                modifier = Modifier.testTag("themed_dropdown_container"),
                            ) {
                                inputModeManager = LocalInputModeManager.current
                                ThemedDropdownMenuItem(
                                    text = { Text("Sort by Distance") },
                                    onClick = {
                                        selectedItem = "distance"
                                        expanded = false
                                    },
                                    modifier = Modifier.testTag("menu_item_distance"),
                                    playInteractionSound = false,
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text("Sort by Name") },
                                    onClick = {
                                        selectedItem = "name"
                                        expanded = false
                                    },
                                    modifier = Modifier.testTag("menu_item_name"),
                                    playInteractionSound = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            selectedItem = null
            expanded = false
            composeRule.waitForIdle()

            // Open menu and verify container testTag and items render.
            // Note: Robolectric's ShadowPath does not support Path.op() hit-testing for
            // CutCornerShape (Outline.Generic) used by chamfered packs (cyberpunk, stargate),
            // so invoke OnClick semantics action on chamfered packs while exercising pointer
            // performClick() on all others.
            val triggerNode = composeRule.onNodeWithTag("dropdown_trigger")
            val _ = if (packKey in chamferedPackKeys) {
                triggerNode.performSemanticsAction(SemanticsActions.OnClick)
            } else {
                triggerNode.performClick()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("themed_dropdown_container").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("menu_item_distance").assertIsDisplayed()

            // Click item and verify callback and dismissal.
            val itemNode = composeRule.onNodeWithTag("menu_item_distance")
            val _ = if (packKey in chamferedPackKeys) {
                itemNode.performSemanticsAction(SemanticsActions.OnClick)
            } else {
                itemNode.performClick()
            }
            composeRule.waitForIdle()
            assertEquals("Expected item click for $packKey", "distance", selectedItem)
            assertFalse("Expected menu closed after click for $packKey", expanded)
        }

        // Verify keyboard focus and Escape key dismissal on an open menu.
        val beforeDismiss = dismissCount
        val _ = composeRule.onNodeWithTag("dropdown_trigger").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        val focusedItem = composeRule.onNodeWithTag("menu_item_name")
        val _ = focusedItem.requestFocus()
        composeRule.waitForIdle()
        val _ = focusedItem.assertIsFocused()
        val _ = focusedItem.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse("Expected Escape key to dismiss ThemedDropdownMenu", expanded)
        assertTrue("Expected onDismissRequest to be invoked on Escape", dismissCount > beforeDismiss)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedExposedDropdownMenuRendersAndSelectsAcrossPacks() {
        var activePack by mutableStateOf(representativePackKeys.first())
        var expanded by mutableStateOf(false)
        var selectedGrid by mutableStateOf("Second Life")

        composeRule.setContent {
            androidx.compose.runtime.key(activePack) {
                WithPackTheme(activePack) {
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        ExposedDropdownMenuBox(
                            expanded = expanded,
                            onExpandedChange = { expanded = it },
                        ) {
                            ThemedTextField(
                                value = selectedGrid,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Grid") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth()
                                    .testTag("exposed_grid_trigger"),
                            )
                            ThemedExposedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                modifier = Modifier.testTag("exposed_grid_menu"),
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text("Second Life") },
                                    onClick = {
                                        selectedGrid = "Second Life"
                                        expanded = false
                                    },
                                    modifier = Modifier.testTag("exposed_opt_sl"),
                                    playInteractionSound = false,
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text("OSGrid") },
                                    onClick = {
                                        selectedGrid = "OSGrid"
                                        expanded = false
                                    },
                                    modifier = Modifier.testTag("exposed_opt_osgrid"),
                                    playInteractionSound = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            selectedGrid = "Second Life"
            expanded = true
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("exposed_grid_menu").assertIsDisplayed()
            val optionNode = composeRule.onNodeWithTag("exposed_opt_osgrid")
            val _ = if (packKey in chamferedPackKeys) {
                optionNode.performSemanticsAction(SemanticsActions.OnClick)
            } else {
                optionNode.performClick()
            }
            composeRule.waitForIdle()

            assertEquals("Expected OSGrid selection for $packKey", "OSGrid", selectedGrid)
            assertFalse("Expected exposed menu closed for $packKey", expanded)
        }
    }

    @Test
    fun sharedOverflowAndSelectorMenusRenderThroughThemedDropdownMenu() {
        var overflowClicked = 0
        var selectorExpanded by mutableStateOf(false)
        var selectedRole by mutableStateOf("Everyone")

        composeRule.setContent {
            WithPackTheme("brutalist") {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedOverflowActionMenu(
                        actions = listOf(
                            OverflowMenuAction(
                                label = "Inspect",
                                onClick = { overflowClicked++ },
                                testTag = "overflow_inspect_action",
                            ),
                        ),
                        triggerTestTag = "overflow_trigger",
                        menuTestTag = "overflow_menu_container",
                        playInteractionSound = false,
                    )
                    ThemedDropdownSelector(
                        label = "Role",
                        selectedValue = selectedRole,
                        expanded = selectorExpanded,
                        onExpandedChange = { selectorExpanded = it },
                        modifier = Modifier.testTag("selector_trigger"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Officers") },
                            onClick = {
                                selectedRole = "Officers"
                                selectorExpanded = false
                            },
                            modifier = Modifier.testTag("selector_opt_officers"),
                            playInteractionSound = false,
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("overflow_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("overflow_menu_container").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("overflow_inspect_action").performClick()
        composeRule.waitForIdle()
        assertEquals(1, overflowClicked)

        val _ = composeRule.onNodeWithTag("selector_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Officers").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("selector_opt_officers").performClick()
        composeRule.waitForIdle()
        assertEquals("Officers", selectedRole)
        assertFalse(selectorExpanded)
    }

    @Test
    fun macAquaDropdownContainerIsOpaqueWithAndWithoutGlassEffects() {
        var glassEnabled by mutableStateOf(true)
        var capturedStyle: ThemedDropdownContainerStyle? = null
        var capturedPolicy: ThemedSurfaceBackdropPolicy? = null
        var capturedTranslucentFallbackPolicy: ThemedSurfaceBackdropPolicy? = null
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    capturedLook = look
                    val (style, policy) = resolveThemedDropdownSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = LocalGlassEffectsEnabled.current,
                    )
                    capturedStyle = style
                    capturedPolicy = policy
                    val (_, explicitTranslucentPolicy) = resolveThemedDropdownSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = LocalGlassEffectsEnabled.current,
                        containerColor = look.panelSurface,
                    )
                    capturedTranslucentFallbackPolicy = explicitTranslucentPolicy
                }
            }
        }

        for (enabled in listOf(true, false)) {
            glassEnabled = enabled
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val style = requireNotNull(capturedStyle)
            val policy = requireNotNull(capturedPolicy)
            val explicitTranslucentPolicy = requireNotNull(capturedTranslucentFallbackPolicy)

            assertEquals(SurfaceTreatment.AQUA_PORCELAIN, look.surfaceTreatment)
            assertEquals("Mac Aqua dropdown style must be opaque (glassEnabled=$enabled)", 1f, style.containerColor.alpha, 0.0001f)
            assertEquals("Mac Aqua dropdown surfaceColor must be opaque (glassEnabled=$enabled)", 1f, policy.surfaceColor.alpha, 0.0001f)
            assertFalse("Mac Aqua dropdown must not use shader backdrop", policy.useShaderBackdrop)
            assertTrue("Mac Aqua dropdown must keep elevated shadow", policy.shadowElevation > 0.dp)
            if (!enabled) {
                assertEquals(
                    "Reduced-effects AQUA_PORCELAIN dropdown must clamp translucent containerColor to opaque",
                    1f,
                    explicitTranslucentPolicy.surfaceColor.alpha,
                    0.0001f,
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun stargateDropdownSuppressesDefaultBorderAndRendersTacticalFrameCleanly() {
        var capturedStyle: ThemedDropdownContainerStyle? = null
        var capturedPolicy: ThemedSurfaceBackdropPolicy? = null
        var capturedExplicitBorderPolicy: ThemedSurfaceBackdropPolicy? = null
        var explicitBorder: BorderStroke? = null
        var menuExpanded by mutableStateOf(false)
        var exposedExpanded by mutableStateOf(false)
        var selectedAction by mutableStateOf<String?>(null)
        var selectedTarget by mutableStateOf("Alpha Site")

        composeRule.setContent {
            WithPackTheme("stargate") {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val callerBorder = BorderStroke(2.dp, cs.primary)
                explicitBorder = callerBorder
                val (style, policy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = LocalGlassEffectsEnabled.current,
                )
                capturedStyle = style
                capturedPolicy = policy
                val (_, explicitPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = LocalGlassEffectsEnabled.current,
                    border = callerBorder,
                    useDefaultBorder = false,
                )
                capturedExplicitBorderPolicy = explicitPolicy

                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box {
                        ThemedButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("stargate_dropdown_trigger"),
                            playInteractionSound = false,
                        ) {
                            Text("Dial Options")
                        }
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier.testTag("stargate_dropdown_container"),
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text("Lock Chevron") },
                                onClick = {
                                    selectedAction = "lock"
                                    menuExpanded = false
                                },
                                modifier = Modifier.testTag("stargate_dropdown_item_lock"),
                                playInteractionSound = false,
                            )
                        }
                    }

                    ExposedDropdownMenuBox(
                        expanded = exposedExpanded,
                        onExpandedChange = { exposedExpanded = it },
                    ) {
                        ThemedTextField(
                            value = selectedTarget,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Destination") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(exposedExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("stargate_exposed_trigger"),
                        )
                        ThemedExposedDropdownMenu(
                            expanded = exposedExpanded,
                            onDismissRequest = { exposedExpanded = false },
                            modifier = Modifier.testTag("stargate_exposed_menu"),
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text("Abydos") },
                                onClick = {
                                    selectedTarget = "Abydos"
                                    exposedExpanded = false
                                },
                                modifier = Modifier.testTag("stargate_exposed_item_abydos"),
                                playInteractionSound = false,
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        assertEquals(
            SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
            LookResolver.toolPanelChromeFor(LayoutPacks.byKey("stargate")).surfaceCornerFrame,
        )
        val style = requireNotNull(capturedStyle)
        val policy = requireNotNull(capturedPolicy)
        val explicitPolicy = requireNotNull(capturedExplicitBorderPolicy)
        assertNull("Stargate dropdown style border must be null", style.border)
        assertNull("Stargate dropdown surfacePolicy.surfaceBorder must be null", policy.surfaceBorder)
        assertEquals(
            "Explicit non-null border override must be preserved for Stargate dropdowns",
            requireNotNull(explicitBorder),
            explicitPolicy.surfaceBorder,
        )

        menuExpanded = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stargate_dropdown_container").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stargate_dropdown_item_lock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stargate_dropdown_item_lock")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("lock", selectedAction)
        assertFalse(menuExpanded)

        exposedExpanded = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stargate_exposed_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stargate_exposed_item_abydos").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stargate_exposed_item_abydos")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("Abydos", selectedTarget)
        assertFalse(exposedExpanded)
    }

    private fun collectDropdownModifierInfos(tag: String): List<androidx.compose.ui.layout.ModifierInfo> = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo.getModifierInfo()

    private fun collectDropdownRoundedBevels(tag: String): List<RoundedTactileBevelElement> = collectDropdownModifierInfos(tag).mapNotNull { it.modifier as? RoundedTactileBevelElement }

    private fun collectDropdownPointerHoverIcons(tag: String): List<PointerIcon> = collectDropdownModifierInfos(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "PointerHoverIconModifierElement") return@mapNotNull null
        val iconField = mod.javaClass.declaredFields.firstOrNull { it.name == "icon" } ?: return@mapNotNull null
        iconField.isAccessible = true
        iconField.get(mod) as? PointerIcon
    }

    private fun hasDropdownHoverableElement(tag: String): Boolean = collectDropdownModifierInfos(tag).any { it.modifier.javaClass.simpleName == "HoverableElement" }

    private fun collectDropdownInteractiveOverlayShapes(tag: String): List<Shape?> = collectDropdownModifierInfos(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        var capturedShape: Shape? = null
        var hasVisuals = false
        lambda.javaClass.declaredFields.forEach { field ->
            field.isAccessible = true
            val value = field.get(lambda)
            when {
                value is Shape -> capturedShape = value
                value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
            }
        }
        if (hasVisuals) capturedShape else null
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedDropdownMenuItemWiresInteractiveStateOverlayAndPointerIconAcrossPacks() {
        val interactivePacks = listOf("metro", "skeuomorph", "brutalist", "cyberpunk", "liquid_glass")
        var activePack by mutableStateOf(interactivePacks.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        val enabledInteraction = MutableInteractionSource()
        val disabledInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            WithPackTheme(activePack) {
                capturedLook = LocalLinkpointLook.current
                Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                        modifier = Modifier.testTag("interactive_dropdown_menu"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Enabled Action") },
                            onClick = {},
                            enabled = true,
                            interactionSource = enabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_interactive_enabled"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Disabled Action") },
                            onClick = {},
                            enabled = false,
                            interactionSource = disabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_interactive_disabled"),
                        )
                    }
                }
            }
        }

        for (packKey in interactivePacks) {
            activePack = packKey
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            assertTrue(
                "$packKey enabled dropdown item must attach HoverableElement",
                hasDropdownHoverableElement("dropdown_interactive_enabled"),
            )
            assertEquals(
                "$packKey enabled dropdown item must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                collectDropdownPointerHoverIcons("dropdown_interactive_enabled"),
            )
            assertFalse(
                "$packKey disabled dropdown item must not attach HoverableElement",
                hasDropdownHoverableElement("dropdown_interactive_disabled"),
            )
            assertTrue(
                "$packKey disabled dropdown item must not attach pointer hover icon",
                collectDropdownPointerHoverIcons("dropdown_interactive_disabled").isEmpty(),
            )
            assertTrue(
                "$packKey resting enabled dropdown item must not attach interactive overlay",
                collectDropdownInteractiveOverlayShapes("dropdown_interactive_enabled").isEmpty(),
            )

            // Hover via shared MutableInteractionSource activates overlay on enabled item only.
            val enabledHover = HoverInteraction.Enter()
            val disabledHover = HoverInteraction.Enter()
            scope.launch {
                enabledInteraction.emit(enabledHover)
                disabledInteraction.emit(disabledHover)
            }
            composeRule.waitForIdle()

            val hoveredShapes = collectDropdownInteractiveOverlayShapes("dropdown_interactive_enabled")
            assertEquals(
                "$packKey hovered enabled dropdown item must attach one interactive overlay",
                1,
                hoveredShapes.size,
            )
            assertEquals(
                "$packKey hovered enabled dropdown item overlay shape must match tileShape",
                look.tileShape,
                hoveredShapes.single(),
            )
            assertTrue(
                "$packKey disabled dropdown item must remain visually inert on hover",
                collectDropdownInteractiveOverlayShapes("dropdown_interactive_disabled").isEmpty(),
            )

            // Press via shared MutableInteractionSource keeps overlay active on enabled item only.
            val enabledPress = PressInteraction.Press(Offset.Zero)
            val disabledPress = PressInteraction.Press(Offset.Zero)
            scope.launch {
                enabledInteraction.emit(enabledPress)
                disabledInteraction.emit(disabledPress)
            }
            composeRule.waitForIdle()

            val pressedShapes = collectDropdownInteractiveOverlayShapes("dropdown_interactive_enabled")
            assertEquals(
                "$packKey pressed enabled dropdown item must attach one interactive overlay",
                1,
                pressedShapes.size,
            )
            assertEquals(
                "$packKey pressed enabled dropdown item overlay shape must match tileShape",
                look.tileShape,
                pressedShapes.single(),
            )
            assertTrue(
                "$packKey disabled dropdown item must remain visually inert on press",
                collectDropdownInteractiveOverlayShapes("dropdown_interactive_disabled").isEmpty(),
            )

            scope.launch {
                enabledInteraction.emit(PressInteraction.Release(enabledPress))
                enabledInteraction.emit(HoverInteraction.Exit(enabledHover))
                disabledInteraction.emit(PressInteraction.Release(disabledPress))
                disabledInteraction.emit(HoverInteraction.Exit(disabledHover))
            }
            composeRule.waitForIdle()

            assertTrue(
                "$packKey enabled dropdown item must clear interactive overlay after release and exit",
                collectDropdownInteractiveOverlayShapes("dropdown_interactive_enabled").isEmpty(),
            )

            // Exercise real pointer hover input on non-chamfered packs.
            if (packKey !in chamferedPackKeys) {
                val _ = composeRule.onNodeWithTag("dropdown_interactive_enabled").performMouseInput {
                    enter(center)
                }
                composeRule.waitForIdle()
                assertEquals(
                    "$packKey pointer-hovered dropdown item must attach one interactive overlay",
                    1,
                    collectDropdownInteractiveOverlayShapes("dropdown_interactive_enabled").size,
                )
                val _ = composeRule.onNodeWithTag("dropdown_interactive_enabled").performMouseInput {
                    exit()
                }
                composeRule.waitForIdle()
                assertTrue(
                    "$packKey pointer-exited dropdown item must clear interactive overlay",
                    collectDropdownInteractiveOverlayShapes("dropdown_interactive_enabled").isEmpty(),
                )
            }
        }
    }

    @Test
    fun skeuomorphDropdownMenuItemAppliesRecessedBevelOnSelectedAndPressedRows() {
        var highContrast by mutableStateOf(false)
        val unselectedEnabledInteraction = MutableInteractionSource()
        val unselectedDisabledInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LinkpointTheme(
                palette = Palettes.requireByKey("cyberv"),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                        modifier = Modifier.testTag("skeuo_bevel_dropdown_menu"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Selected Enabled") },
                            onClick = {},
                            enabled = true,
                            selected = true,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("skeuo_item_selected_enabled"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Unselected Enabled") },
                            onClick = {},
                            enabled = true,
                            selected = false,
                            interactionSource = unselectedEnabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("skeuo_item_unselected_enabled"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Selected Disabled") },
                            onClick = {},
                            enabled = false,
                            selected = true,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("skeuo_item_selected_disabled"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Unselected Disabled") },
                            onClick = {},
                            enabled = false,
                            selected = false,
                            interactionSource = unselectedDisabledInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("skeuo_item_unselected_disabled"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // >= 48.dp minimum touch target height preserved across all rows.
        for (tag in listOf(
            "skeuo_item_selected_enabled",
            "skeuo_item_unselected_enabled",
            "skeuo_item_selected_disabled",
            "skeuo_item_unselected_disabled",
        )) {
            val _ = composeRule.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp)
        }

        // Selected enabled row attaches one recessed bevel with drawRim = false and enabled = true.
        val selectedEnabledBevels = collectDropdownRoundedBevels("skeuo_item_selected_enabled")
        assertEquals(
            "Selected enabled Skeuomorph dropdown item must attach one RoundedTactileBevelElement",
            1,
            selectedEnabledBevels.size,
        )
        assertFalse(
            "Selected enabled Skeuomorph dropdown item bevel must be recessed (raised = false)",
            selectedEnabledBevels.single().raised,
        )
        assertFalse(
            "Selected enabled Skeuomorph dropdown item bevel must set drawRim = false",
            selectedEnabledBevels.single().drawRim,
        )
        assertTrue(
            "Selected enabled Skeuomorph dropdown item bevel must set enabled = true",
            selectedEnabledBevels.single().enabled,
        )

        // Selected disabled row attaches one recessed bevel with enabled = false for attenuated alpha.
        val selectedDisabledBevels = collectDropdownRoundedBevels("skeuo_item_selected_disabled")
        assertEquals(
            "Selected disabled Skeuomorph dropdown item must attach one RoundedTactileBevelElement",
            1,
            selectedDisabledBevels.size,
        )
        assertFalse(
            "Selected disabled Skeuomorph dropdown item bevel must be recessed (raised = false)",
            selectedDisabledBevels.single().raised,
        )
        assertFalse(
            "Selected disabled Skeuomorph dropdown item bevel must set drawRim = false",
            selectedDisabledBevels.single().drawRim,
        )
        assertFalse(
            "Selected disabled Skeuomorph dropdown item bevel must pass enabled = false for attenuation",
            selectedDisabledBevels.single().enabled,
        )

        // Unselected rows attach zero bevels at rest.
        assertTrue(
            "Resting unselected enabled Skeuomorph dropdown item must attach zero bevels",
            collectDropdownRoundedBevels("skeuo_item_unselected_enabled").isEmpty(),
        )
        assertTrue(
            "Resting unselected disabled Skeuomorph dropdown item must attach zero bevels",
            collectDropdownRoundedBevels("skeuo_item_unselected_disabled").isEmpty(),
        )

        // Pressing unselected rows attaches recessed bevel on enabled item only; disabled remains inert.
        val enabledPress = PressInteraction.Press(Offset.Zero)
        val disabledPress = PressInteraction.Press(Offset.Zero)
        scope.launch {
            unselectedEnabledInteraction.emit(enabledPress)
            unselectedDisabledInteraction.emit(disabledPress)
        }
        composeRule.waitForIdle()

        val pressedEnabledBevels = collectDropdownRoundedBevels("skeuo_item_unselected_enabled")
        assertEquals(
            "Pressed unselected enabled Skeuomorph dropdown item must attach one RoundedTactileBevelElement",
            1,
            pressedEnabledBevels.size,
        )
        assertFalse(
            "Pressed unselected enabled Skeuomorph dropdown item bevel must be recessed (raised = false)",
            pressedEnabledBevels.single().raised,
        )
        assertFalse(
            "Pressed unselected enabled Skeuomorph dropdown item bevel must set drawRim = false",
            pressedEnabledBevels.single().drawRim,
        )
        assertTrue(
            "Pressed unselected enabled Skeuomorph dropdown item bevel must set enabled = true",
            pressedEnabledBevels.single().enabled,
        )
        assertTrue(
            "Pressed unselected disabled Skeuomorph dropdown item must remain visually inert with zero bevels",
            collectDropdownRoundedBevels("skeuo_item_unselected_disabled").isEmpty(),
        )

        // High-Contrast mode suppresses RoundedTactileBevelElement on selected and pressed rows.
        highContrast = true
        composeRule.waitForIdle()

        assertTrue(
            "High-Contrast selected enabled Skeuomorph dropdown item must attach zero bevels",
            collectDropdownRoundedBevels("skeuo_item_selected_enabled").isEmpty(),
        )
        assertTrue(
            "High-Contrast pressed enabled Skeuomorph dropdown item must attach zero bevels",
            collectDropdownRoundedBevels("skeuo_item_unselected_enabled").isEmpty(),
        )
        assertTrue(
            "High-Contrast selected disabled Skeuomorph dropdown item must attach zero bevels",
            collectDropdownRoundedBevels("skeuo_item_selected_disabled").isEmpty(),
        )

        // Releasing press after leaving High-Contrast clears bevel on unselected enabled row.
        highContrast = false
        scope.launch {
            unselectedEnabledInteraction.emit(PressInteraction.Release(enabledPress))
            unselectedDisabledInteraction.emit(PressInteraction.Release(disabledPress))
        }
        composeRule.waitForIdle()

        assertTrue(
            "Released unselected enabled Skeuomorph dropdown item must clear bevel",
            collectDropdownRoundedBevels("skeuo_item_unselected_enabled").isEmpty(),
        )
    }

    @Test
    fun nonSkeuomorphDropdownMenuItemsAttachZeroRoundedTactileBevels() {
        val nonSkeuomorphPacks = listOf(
            "win95",
            "winamp",
            "metro",
            "brutalist",
            "cyberpunk",
            "liquid_glass",
        )
        var activePack by mutableStateOf(nonSkeuomorphPacks.first())
        val unselectedInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            WithPackTheme(activePack) {
                Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                        modifier = Modifier.testTag("non_skeuo_bevel_dropdown_menu"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Selected") },
                            onClick = {},
                            enabled = true,
                            selected = true,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("non_skeuo_item_selected"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Unselected") },
                            onClick = {},
                            enabled = true,
                            selected = false,
                            interactionSource = unselectedInteraction,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("non_skeuo_item_unselected"),
                        )
                    }
                }
            }
        }

        for (packKey in nonSkeuomorphPacks) {
            activePack = packKey
            composeRule.waitForIdle()

            val press = PressInteraction.Press(Offset.Zero)
            scope.launch { unselectedInteraction.emit(press) }
            composeRule.waitForIdle()

            assertTrue(
                "$packKey selected dropdown item must attach zero RoundedTactileBevelElements",
                collectDropdownRoundedBevels("non_skeuo_item_selected").isEmpty(),
            )
            assertTrue(
                "$packKey pressed dropdown item must attach zero RoundedTactileBevelElements",
                collectDropdownRoundedBevels("non_skeuo_item_unselected").isEmpty(),
            )
            val _ = composeRule.onNodeWithTag("non_skeuo_item_selected").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("non_skeuo_item_unselected").assertHeightIsAtLeast(48.dp)

            scope.launch { unselectedInteraction.emit(PressInteraction.Release(press)) }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun resolveThemedDropdownSurfacePolicyFlattensTranslucentContainerColorInBrutalistMode() {
        var brutalistLook: ResolvedLook? = null
        var brutalistCs: androidx.compose.material3.ColorScheme? = null
        var standardLook: ResolvedLook? = null
        var standardCs: androidx.compose.material3.ColorScheme? = null
        var activePack by mutableStateOf("brutalist")

        composeRule.setContent {
            WithPackTheme(activePack) {
                if (activePack == "brutalist") {
                    brutalistLook = LocalLinkpointLook.current
                    brutalistCs = MaterialTheme.colorScheme
                } else {
                    standardLook = LocalLinkpointLook.current
                    standardCs = MaterialTheme.colorScheme
                }
            }
        }

        composeRule.waitForIdle()
        activePack = "default"
        composeRule.waitForIdle()

        val bLook = requireNotNull(brutalistLook)
        val bCs = requireNotNull(brutalistCs)
        val translucentInput = bCs.surfaceContainer.copy(alpha = 0.72f)
        val (_, brutalistPolicy) = resolveThemedDropdownSurfacePolicy(
            look = bLook,
            colorScheme = bCs,
            glassEnabled = false,
            containerColor = translucentInput,
        )
        assertEquals(
            "Brutalist resolveThemedDropdownSurfacePolicy must flatten translucent containerColor to alpha 1.0f",
            1f,
            brutalistPolicy.surfaceColor.alpha,
            0.0001f,
        )

        val sLook = requireNotNull(standardLook)
        val sCs = requireNotNull(standardCs)
        val standardTranslucentInput = sCs.surfaceContainer.copy(alpha = 0.72f)
        val (_, standardPolicy) = resolveThemedDropdownSurfacePolicy(
            look = sLook,
            colorScheme = sCs,
            glassEnabled = false,
            containerColor = standardTranslucentInput,
        )
        assertEquals(
            "Non-Brutalist resolveThemedDropdownSurfacePolicy must preserve translucent containerColor",
            standardTranslucentInput.alpha,
            standardPolicy.surfaceColor.alpha,
            0.0001f,
        )
    }

    @Test
    fun themedDropdownMenuItemUsesFrostedCalibratedTokensInsideFrostedBackdropScope() {
        var renderedContentColor: androidx.compose.ui.graphics.Color? = null
        var expectedFrostedColor: androidx.compose.ui.graphics.Color? = null
        var frostedEnvelope: List<androidx.compose.ui.graphics.Color> = emptyList()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("aurora"),
                layout = LayoutPacks.LIQUID_GLASS,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else androidx.compose.ui.graphics.Color.Unspecified
                val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                frostedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = look.cardContrastSurface,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = lp.specularHighlight,
                    isLight = lp.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                    minTextContrast = ColorContrast.WCAG_AA_TEXT,
                )
                expectedFrostedColor = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    trackFill = lp.trackFill,
                    highContrast = false,
                    frostedBackdrop = true,
                    isLight = lp.isLight,
                    specularHighlight = lp.specularHighlight,
                    glassEnabled = true,
                ).dropdownUnselectedContentColor

                FrostedBackdropScope(
                    active = true,
                    containerTint = look.viewportOverlaySurface,
                    rawContentColor = cs.onSurface,
                    glassAlpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                ) {
                    ThemedDropdownMenuItem(
                        text = {
                            renderedContentColor = LocalContentColor.current
                            Text("Frosted Option")
                        },
                        onClick = {},
                        playInteractionSound = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val actual = requireNotNull(renderedContentColor) { "Dropdown item content color was not captured" }
        val expected = requireNotNull(expectedFrostedColor) { "Expected frosted color was not captured" }
        assertEquals(
            "ThemedDropdownMenuItem inside FrostedBackdropScope must use frosted-calibrated dropdownUnselectedContentColor",
            expected,
            actual,
        )
        assertTrue("Frosted envelope must not be empty", frostedEnvelope.isNotEmpty())
        frostedEnvelope.forEachIndexed { idx, bg ->
            val ratio = ColorContrast.contrastRatio(actual, bg)
            assertTrue(
                "Frosted dropdown item label contrast vs envelope[$idx] was ${"%.2f".format(ratio)}:1 (< 4.5:1)",
                ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
        }
    }
}
