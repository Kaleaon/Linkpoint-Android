package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.resolveMacAquaButtonGelStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MacAquaChromeAndGeometryRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun collectLayoutInfos(root: SemanticsNode): Set<LayoutInfo> {
        val visitedLayoutInfos = LinkedHashSet<LayoutInfo>()
        val rootLayoutInfo = root.layoutInfo
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            var current: LayoutInfo? = node.layoutInfo
            while (current != null && visitedLayoutInfos.add(current)) {
                if (current === rootLayoutInfo) break
                current = current.parentInfo
            }
            stack.addAll(node.children)
        }
        return visitedLayoutInfos
    }

    private fun collectModifierNamesAndStrings(root: SemanticsNode): List<Pair<String, String>> = collectLayoutInfos(root).flatMap { layoutInfo ->
        layoutInfo.getModifierInfo().map { info ->
            info.modifier.javaClass.simpleName to info.modifier.toString()
        }
    }

    @Composable
    private fun makeShellState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "World",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Test
    fun buttonShapeForReturnsPillCapsuleForMacAquaWithoutChangingOtherSoftPacks() {
        assertEquals(
            RoundedCornerShape(999.dp),
            LookResolver.buttonShapeFor(LayoutPacks.MAC_AQUA),
        )
        // Other CardStyle.SOFT packs preserve their exact existing shapes.
        assertEquals(
            RoundedCornerShape(8.dp),
            LookResolver.buttonShapeFor(LayoutPacks.PSP_XMB),
        )
        assertEquals(
            RoundedCornerShape(999.dp),
            LookResolver.buttonShapeFor(LayoutPacks.POLISHED),
        )
        assertEquals(
            RoundedCornerShape(999.dp),
            LookResolver.buttonShapeFor(LayoutPacks.ORBITAL),
        )
        // ResolvedLook.segShape inherits buttonShape for SegStyle.FILL.
        val cs = buildLinkpointColorScheme(Palettes.ALL.first(), LayoutPacks.MAC_AQUA)
        val extra = buildLinkpointExtraColors(Palettes.ALL.first(), LayoutPacks.MAC_AQUA)
        val look = LookResolver.resolve(LayoutPacks.MAC_AQUA, cs, extra)
        assertEquals(RoundedCornerShape(999.dp), look.buttonShape)
        assertEquals(RoundedCornerShape(999.dp), look.segShape)
    }

    @Test
    fun resolveMacAquaTabGelStyleAlignsCornerRadiusAndPreservesLightContainerLegibility() {
        val aqua = LayoutPacks.MAC_AQUA
        val expectedRadius = aqua.navIndicatorRadius.topStart
        assertEquals(10.dp, expectedRadius)

        var sawLightContainer = false
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val railStyle = resolveMacAquaTabGelStyle(
                layout = aqua,
                primaryContainer = cs.primaryContainer,
                primary = cs.primary,
                specularHighlight = lp.specularHighlight,
            )
            val dockStyle = resolveMacAquaTabGelStyle(
                layout = aqua,
                primaryContainer = cs.primaryContainer,
                primary = cs.primary,
                specularHighlight = lp.specularHighlight,
                baseAlpha = 0.92f,
            )

            assertEquals("Rail gel radius must match navIndicatorRadius.topStart", expectedRadius, railStyle.cornerRadius)
            assertEquals("Dock gel radius must match navIndicatorRadius.topStart", expectedRadius, dockStyle.cornerRadius)
            val railDotContrast = ColorContrast.contrastRatio(railStyle.activeDotColor, railStyle.base)
            assertTrue(
                "Rail activeDotColor (${palette.key}) contrast $railDotContrast must be >= ${ColorContrast.WCAG_AA_CHROME}",
                railDotContrast >= ColorContrast.WCAG_AA_CHROME,
            )
            val dockDotContrast = ColorContrast.contrastRatio(dockStyle.activeDotColor, dockStyle.base.copy(alpha = 1f))
            assertTrue(
                "Dock activeDotColor (${palette.key}) contrast $dockDotContrast must be >= ${ColorContrast.WCAG_AA_CHROME}",
                dockDotContrast >= ColorContrast.WCAG_AA_CHROME,
            )

            if (ColorContrast.relativeLuminance(cs.primaryContainer) >= 0.45) {
                sawLightContainer = true
                assertTrue(
                    "Light primaryContainer (${palette.key}) must attenuate specular highlight alpha",
                    railStyle.highlight.alpha < lp.specularHighlight.alpha,
                )
                assertNotEquals(
                    "Light primaryContainer (${palette.key}) must ground gel base toward primary",
                    cs.primaryContainer,
                    railStyle.base,
                )
            }
        }
        assertTrue("Expected at least one light palette with light primaryContainer", sawLightContainer)
    }

    @Test
    fun macAquaShellActiveTabsUseNavIndicatorRadiusInBothWideRailAndCompactDock() {
        var isWide by mutableStateOf(true)
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.MAC_AQUA) {
                val width = if (isWide) 840.dp else 360.dp
                Box(Modifier.size(width = width, height = 760.dp)) {
                    MacAquaShell(
                        state = makeShellState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Aqua content")
                    }
                }
            }
        }

        // Wide rail active tab
        val activeRailNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
        val railBounds = activeRailNode.getUnclippedBoundsInRoot()
        assertTrue("Wide rail tab height ${railBounds.height} must be >= 52.dp", railBounds.height >= 52.dp)
        val railGelMods = activeRailNode.fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier }
            .filter { it.javaClass.simpleName == "ThemedMacAquaGelElement" }
        assertTrue("Active wide rail tab must attach ThemedMacAquaGelElement", railGelMods.isNotEmpty())
        assertTrue(
            "Active wide rail tab gel must use cornerRadius=10.0.dp, got: ${railGelMods.first()}",
            railGelMods.first().toString().contains("cornerRadius=10.0.dp"),
        )

        val inactiveRailMods = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
            .fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier }
            .filter { it.javaClass.simpleName == "ThemedMacAquaGelElement" }
        assertTrue("Inactive wide rail tab must not attach ThemedMacAquaGelElement", inactiveRailMods.isEmpty())

        // Switch to compact dock
        composeRule.runOnUiThread {
            isWide = false
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val activeDockNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
        val dockBounds = activeDockNode.getUnclippedBoundsInRoot()
        assertTrue("Compact dock tab height ${dockBounds.height} must be >= 52.dp", dockBounds.height >= 52.dp)
        val dockGelMods = activeDockNode.fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier }
            .filter { it.javaClass.simpleName == "ThemedMacAquaGelElement" }
        assertTrue("Active compact dock tab must attach ThemedMacAquaGelElement", dockGelMods.isNotEmpty())
        assertTrue(
            "Active compact dock tab gel must use cornerRadius=10.0.dp, got: ${dockGelMods.first()}",
            dockGelMods.first().toString().contains("cornerRadius=10.0.dp"),
        )
    }

    @Test
    fun themedSegmentedSubViewBarAppliesMacAquaGelOnlyToActiveAquaFillSegments() {
        val entries = listOf(
            SubViewEntry(id = "all", label = "All"),
            SubViewEntry(id = "online", label = "Online"),
        )
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)
        var selectedId by mutableStateOf("all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                ThemedSegmentedSubViewBar(
                    entries = entries,
                    selectedId = selectedId,
                    onSelect = { selectedId = it },
                )
            }
        }

        val activeAquaMods = composeRule.onNodeWithTag("subview_tab_all")
            .fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }
        assertTrue("Active MAC_AQUA segment must attach ThemedMacAquaGelElement", "ThemedMacAquaGelElement" in activeAquaMods)

        val inactiveAquaMods = composeRule.onNodeWithTag("subview_tab_online")
            .fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }
        assertFalse("Inactive MAC_AQUA segment must not attach ThemedMacAquaGelElement", "ThemedMacAquaGelElement" in inactiveAquaMods)

        // Non-Aqua SegStyle.FILL pack (POLISHED) must not attach ThemedMacAquaGelElement.
        composeRule.runOnUiThread {
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val activePolishedMods = composeRule.onNodeWithTag("subview_tab_all")
            .fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }
        assertFalse(
            "Non-Aqua SegStyle.FILL pack must not attach ThemedMacAquaGelElement",
            "ThemedMacAquaGelElement" in activePolishedMods,
        )
    }

    @Test
    fun presetGroupHeaderStripRendersMacAquaGelPillIndicatorOnlyForMacAqua() {
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                PresetGroupHeaderStrip(
                    family = PaletteFamily.DAYLIGHT,
                    count = 4,
                    expanded = false,
                )
            }
        }

        val aquaIndicator = composeRule.onNodeWithTag("preset_group_indicator_mac_aqua", useUnmergedTree = true)
        val _ = aquaIndicator.assertExists()
        val indicatorMods = aquaIndicator.fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }
        assertTrue(
            "MAC_AQUA settings section indicator must attach ThemedMacAquaGelElement",
            "ThemedMacAquaGelElement" in indicatorMods,
        )

        composeRule.runOnUiThread {
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("preset_group_indicator_mac_aqua", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun worldChatBarAttachesMacAquaGelChromeAndPreservesTouchTargetHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    WorldChatBar(
                        host = app.host,
                        focusRequester = remember { FocusRequester() },
                        onOpenFullChat = {},
                    )
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            val barNode = composeRule.onNodeWithTag("world_chat_bar")
            val barBounds = barNode.getUnclippedBoundsInRoot()
            assertTrue(
                "WorldChatBar height ${barBounds.height} must be >= 48.dp (glassEnabled=$effectsEnabled)",
                barBounds.height >= 48.dp,
            )

            val barLayoutInfos = collectLayoutInfos(barNode.fetchSemanticsNode())
            val aquaMods = barLayoutInfos.flatMap { layoutInfo ->
                layoutInfo.getModifierInfo().map { info ->
                    info.modifier.javaClass.simpleName to info.modifier.toString()
                }
            }
            val gelSurfaceLayoutInfo = barLayoutInfos.firstOrNull { layoutInfo ->
                layoutInfo.getModifierInfo().any { info ->
                    info.modifier.javaClass.simpleName == "ThemedMacAquaGelElement" &&
                        info.modifier.toString().contains("cornerRadius=10.0.dp")
                }
            }
            assertTrue(
                "WorldChatBar under MAC_AQUA must attach ThemedMacAquaGelElement (glassEnabled=$effectsEnabled)",
                gelSurfaceLayoutInfo != null,
            )
            val panelSurfaceAndInnerBoxMods = barLayoutInfos
                .filter { it === gelSurfaceLayoutInfo || it.parentInfo === gelSurfaceLayoutInfo }
                .flatMap { layoutInfo ->
                    layoutInfo.getModifierInfo().map { info ->
                        info.modifier.javaClass.simpleName to info.modifier.toString()
                    }
                }
            assertFalse(
                "WorldChatBar panel surface under MAC_AQUA must not attach ThemedMacAquaPorcelainSurfaceElement (glassEnabled=$effectsEnabled)",
                panelSurfaceAndInnerBoxMods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
            )
            assertFalse(
                "WorldChatBar under MAC_AQUA must not attach 16.dp PANEL ThemedMacAquaPorcelainSurfaceElement (glassEnabled=$effectsEnabled)",
                aquaMods.any { (name, desc) ->
                    name == "ThemedMacAquaPorcelainSurfaceElement" && desc.contains("cornerRadius=16.0.dp")
                },
            )
        }

        composeRule.runOnUiThread {
            glassEnabled = true
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedMods = collectModifierNamesAndStrings(composeRule.onNodeWithTag("world_chat_bar").fetchSemanticsNode())
        assertFalse(
            "WorldChatBar under non-Aqua pack must not attach ThemedMacAquaGelElement",
            polishedMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )
    }

    @Test
    fun themedButtonAppliesMacAquaGelToEnabledPrimaryAndTonalAndCleanRimToOutlined() {
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Column {
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier.testTag("aqua_btn_primary"),
                    ) { Text("Primary") }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier.testTag("aqua_btn_tonal"),
                    ) { Text("Tonal") }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.testTag("aqua_btn_outlined"),
                    ) { Text("Outlined") }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("aqua_btn_text"),
                    ) { Text("Text") }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = false,
                        modifier = Modifier.testTag("aqua_btn_primary_disabled"),
                    ) { Text("Disabled Primary") }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.TONAL,
                        enabled = false,
                        modifier = Modifier.testTag("aqua_btn_tonal_disabled"),
                    ) { Text("Disabled Tonal") }
                }
            }
        }

        for (tag in listOf("aqua_btn_primary", "aqua_btn_tonal")) {
            val node = composeRule.onNodeWithTag(tag)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$tag width ${bounds.width} must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("$tag height ${bounds.height} must be >= 48.dp", bounds.height >= 48.dp)

            val mods = collectModifierNamesAndStrings(node.fetchSemanticsNode())
            assertTrue(
                "$tag under MAC_AQUA must attach ThemedMacAquaGelElement with cornerRadius=999.0.dp, got: $mods",
                mods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=999.0.dp") },
            )
            assertFalse(
                "$tag under MAC_AQUA must not attach ThemedMacAquaPorcelainSurfaceElement",
                mods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
            )
        }

        for (tag in listOf("aqua_btn_outlined", "aqua_btn_text", "aqua_btn_primary_disabled", "aqua_btn_tonal_disabled")) {
            val mods = collectModifierNamesAndStrings(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
            assertFalse(
                "$tag under MAC_AQUA must not attach ThemedMacAquaGelElement",
                mods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
            )
            assertFalse(
                "$tag under MAC_AQUA must not attach ThemedMacAquaPorcelainSurfaceElement",
                mods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
            )
        }

        // Switching to a non-Aqua pack must not attach ThemedMacAquaGelElement.
        composeRule.runOnUiThread {
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        for (tag in listOf("aqua_btn_primary", "aqua_btn_tonal")) {
            val mods = collectModifierNamesAndStrings(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
            assertFalse(
                "$tag under POLISHED must not attach ThemedMacAquaGelElement",
                mods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
            )
        }
    }

    @Test
    fun themedButtonMacAquaGelHonorsCustomColorsCustomShapePressedStateAndGlassToggle() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
        val destructiveTint = Color(red = 0.78f, green = 0.16f, blue = 0.18f, alpha = 1.0f)
        val interactionSource = MutableInteractionSource()
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                    Column {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            interactionSource = interactionSource,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = destructiveTint,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.testTag("aqua_btn_custom_tint"),
                        ) { Text("Delete") }

                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.Transparent,
                                contentColor = cs.primary,
                            ),
                            modifier = Modifier.testTag("aqua_btn_transparent"),
                        ) { Text("Transparent") }

                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            shape = RectangleShape,
                            modifier = Modifier.testTag("aqua_btn_custom_shape"),
                        ) { Text("Square") }
                    }
                }
            }
        }

        val expectedUnpressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveTint,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            pressed = false,
            cornerRadius = 999.dp,
        )
        val expectedPressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveTint,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            pressed = true,
            cornerRadius = 999.dp,
        )

        val unpressedGelDesc = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_btn_custom_tint").fetchSemanticsNode(),
        ).first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertTrue(
            "Custom tint button must use resolved unpressed tint=${expectedUnpressed.base}, got: $unpressedGelDesc",
            unpressedGelDesc.contains("tint=${expectedUnpressed.base}"),
        )

        // Emit press interaction and verify gel base and highlight update.
        val press = PressInteraction.Press(Offset.Zero)
        composeRule.runOnUiThread {
            assertTrue(interactionSource.tryEmit(press))
        }
        composeRule.waitForIdle()

        val pressedGelDesc = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_btn_custom_tint").fetchSemanticsNode(),
        ).first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertNotEquals(
            "Pressed interaction must update ThemedMacAquaGelElement properties",
            unpressedGelDesc,
            pressedGelDesc,
        )
        assertTrue(
            "Pressed button must use resolved pressed tint=${expectedPressed.base}, got: $pressedGelDesc",
            pressedGelDesc.contains("tint=${expectedPressed.base}"),
        )
        assertTrue(
            "Pressed button must soften specular highlight=${expectedPressed.highlight}, got: $pressedGelDesc",
            pressedGelDesc.contains("highlight=${expectedPressed.highlight}"),
        )

        composeRule.runOnUiThread {
            assertTrue(interactionSource.tryEmit(PressInteraction.Release(press)))
        }
        composeRule.waitForIdle()

        // Zero-alpha custom container color does not attach macAquaGel.
        val transparentMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_btn_transparent").fetchSemanticsNode(),
        )
        assertFalse(
            "Zero-alpha container color must not attach ThemedMacAquaGelElement",
            transparentMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )

        // Custom shape uses 0.dp gel corner radius and relies on clip(resolvedShape).
        val customShapeMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_btn_custom_shape").fetchSemanticsNode(),
        )
        assertTrue(
            "Custom shape button must attach ThemedMacAquaGelElement with cornerRadius=0.0.dp, got: $customShapeMods",
            customShapeMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=0.0.dp") },
        )

        // Disabling LocalGlassEffectsEnabled keeps ThemedMacAquaGelElement attached and falls back to flat fill.
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        val reducedGlassMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_btn_custom_tint").fetchSemanticsNode(),
        )
        assertTrue(
            "Reduced glass effects must keep ThemedMacAquaGelElement attached for flat fill fallback",
            reducedGlassMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )
        val flatStops = macAquaGelColorStops(
            base = expectedUnpressed.base,
            highlight = expectedUnpressed.highlight,
            glassEnabled = false,
        )
        assertEquals(expectedUnpressed.base, flatStops.flatFillColor)
    }
}
