package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.macAquaGelSpecularPeak
import app.linkpoint.viewer.ui.components.resolveDesktopChatSayAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaButtonGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaControlGelColors
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MacAquaChromeAndGeometryRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
    ): ShellChromeState = ShellChromeState(
        title = "World",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        destinationBadges = destinationBadges,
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
            RoundedCornerShape(10.dp),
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
        assertEquals(64, Palettes.ALL.size)

        var sawLightContainer = false
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)
            val railStyle = resolveMacAquaTabGelStyle(
                layout = aqua,
                primaryContainer = cs.primaryContainer,
                primary = cs.primary,
                specularHighlight = lp.specularHighlight,
                onPrimaryContainer = cs.onPrimaryContainer,
                onPrimary = cs.onPrimary,
                scrim = cs.scrim,
                policy = policy,
            )
            val dockStyle = resolveMacAquaTabGelStyle(
                layout = aqua,
                primaryContainer = cs.primaryContainer,
                primary = cs.primary,
                specularHighlight = lp.specularHighlight,
                onPrimaryContainer = cs.onPrimaryContainer,
                onPrimary = cs.onPrimary,
                scrim = cs.scrim,
                policy = policy,
                baseAlpha = 0.92f,
            )

            assertEquals("Rail gel radius must match navIndicatorRadius.topStart", expectedRadius, railStyle.cornerRadius)
            assertEquals("Dock gel radius must match navIndicatorRadius.topStart", expectedRadius, dockStyle.cornerRadius)
            assertEquals("Dock gel base alpha must preserve 0.92f", 0.92f, dockStyle.base.alpha, 1f / 255f)

            val railPeak = macAquaGelSpecularPeak(railStyle.base, railStyle.highlight)
            assertTrue(
                "Rail contentColor (${palette.key}) contrast vs specular peak must be >= ${ColorContrast.WCAG_AA_TEXT}",
                ColorContrast.contrastRatio(railStyle.contentColor, railPeak) >= ColorContrast.WCAG_AA_TEXT,
            )
            val dockPeak = macAquaGelSpecularPeak(dockStyle.base, dockStyle.highlight)
            assertTrue(
                "Dock contentColor (${palette.key}) contrast vs specular peak must be >= ${ColorContrast.WCAG_AA_TEXT}",
                ColorContrast.contrastRatio(dockStyle.contentColor, dockPeak) >= ColorContrast.WCAG_AA_TEXT,
            )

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

            val sayGel = resolveDesktopChatSayAquaGelStyle(cs, lp.specularHighlight, policy)
            val sayPeak = macAquaGelSpecularPeak(sayGel.base, sayGel.highlight)
            assertTrue(
                "SAY contentColor (${palette.key}) contrast vs specular peak must be >= ${ColorContrast.WCAG_AA_TEXT}",
                ColorContrast.contrastRatio(requireNotNull(sayGel.contentColor), sayPeak) >= ColorContrast.WCAG_AA_TEXT,
            )

            val controlGel = resolveMacAquaControlGelColors(cs, lp.specularHighlight, policy)
            val controlPeak = macAquaGelSpecularPeak(controlGel.base, controlGel.highlight)
            assertTrue(
                "Taskbar control contentColor (${palette.key}) contrast vs specular peak must be >= ${ColorContrast.WCAG_AA_TEXT}",
                ColorContrast.contrastRatio(controlGel.contentColor, controlPeak) >= ColorContrast.WCAG_AA_TEXT,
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
    fun worldChatBarAttachesMacAquaPorcelainSurfaceAndPreservesTouchTargetHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)
        var glassEnabled by mutableStateOf(true)
        val expectedInputRadius = "cornerRadius=${LayoutPacks.MAC_AQUA.cornerSmall.coerceAtLeast(10.dp).value}.dp"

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
            val porcelainSurfaceLayoutInfo = barLayoutInfos.firstOrNull { layoutInfo ->
                layoutInfo.getModifierInfo().any { info ->
                    info.modifier.javaClass.simpleName == "ThemedMacAquaPorcelainSurfaceElement" &&
                        info.modifier.toString().contains(expectedInputRadius)
                }
            }
            assertTrue(
                "WorldChatBar under MAC_AQUA must attach ThemedMacAquaPorcelainSurfaceElement($expectedInputRadius) (glassEnabled=$effectsEnabled), got: $aquaMods",
                porcelainSurfaceLayoutInfo != null,
            )
            val panelSurfaceAndParentMods = barLayoutInfos
                .filter { it === porcelainSurfaceLayoutInfo || it === porcelainSurfaceLayoutInfo?.parentInfo }
                .flatMap { layoutInfo ->
                    layoutInfo.getModifierInfo().map { info ->
                        info.modifier.javaClass.simpleName to info.modifier.toString()
                    }
                }
            assertFalse(
                "WorldChatBar panel surface under MAC_AQUA must not attach ThemedMacAquaGelElement (glassEnabled=$effectsEnabled)",
                panelSurfaceAndParentMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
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
            "WorldChatBar under non-Aqua pack must not attach ThemedMacAquaPorcelainSurfaceElement",
            polishedMods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
        )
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
            val touchBounds = node.fetchSemanticsNode().touchBoundsInRoot
            val touchWidth = with(composeRule.density) { touchBounds.width.toDp() }
            val touchHeight = with(composeRule.density) { touchBounds.height.toDp() }
            assertTrue("$tag touch width $touchWidth must be >= 48.dp", touchWidth >= 48.dp)
            assertTrue("$tag touch height $touchHeight must be >= 48.dp", touchHeight >= 48.dp)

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

                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("aqua_btn_rounded_shape"),
                        ) { Text("Rounded") }
                    }
                }
            }
        }

        val policy = MacAquaAccessibilityPolicy.from(highContrast = false, glassEnabled = true)
        val expectedUnpressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveTint,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = Color.White,
            alternateForeground = cs.onSurface,
            pressed = false,
            cornerRadius = 999.dp,
        )
        val expectedPressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveTint,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = Color.White,
            alternateForeground = cs.onSurface,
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
        val roundedShapeMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_btn_rounded_shape").fetchSemanticsNode(),
        )
        assertTrue(
            "Custom rounded button must preserve cornerRadius=10.0.dp, got: $roundedShapeMods",
            roundedShapeMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=10.0.dp") },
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

    @Test
    fun themedChipAppliesMacAquaGelAndPorcelainWithPressedStateCustomShapeExclusionsAndIsolation() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
        val look = LookResolver.resolve(LayoutPacks.MAC_AQUA, cs, lp)
        val selectedInteractionSource = MutableInteractionSource()
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(palette = palette, layout = layout) {
                    Column {
                        ThemedChip(
                            onClick = {},
                            label = { Text("Selected") },
                            selected = true,
                            interactionSource = selectedInteractionSource,
                            modifier = Modifier.testTag("aqua_chip_selected"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Unselected") },
                            selected = false,
                            modifier = Modifier.testTag("aqua_chip_unselected"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Assist") },
                            selected = null,
                            modifier = Modifier.testTag("aqua_chip_assist"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Square") },
                            selected = true,
                            shape = RectangleShape,
                            modifier = Modifier.testTag("aqua_chip_custom_shape"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Rounded Selected") },
                            selected = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("aqua_chip_rounded_selected"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Rounded Unselected") },
                            selected = false,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("aqua_chip_rounded_unselected"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Disabled Selected") },
                            selected = true,
                            enabled = false,
                            modifier = Modifier.testTag("aqua_chip_disabled_selected"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Disabled Assist") },
                            selected = null,
                            enabled = false,
                            modifier = Modifier.testTag("aqua_chip_disabled_assist"),
                        )
                    }
                }
            }
        }

        val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)
        val expectedUnpressed = resolveMacAquaButtonGelStyle(
            containerColor = look.chipActiveContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = look.chipActiveContent,
            alternateForeground = cs.onSurface,
            pressed = false,
            cornerRadius = 999.dp,
        )
        val expectedPressed = resolveMacAquaButtonGelStyle(
            containerColor = look.chipActiveContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = look.chipActiveContent,
            alternateForeground = cs.onSurface,
            pressed = true,
            cornerRadius = 999.dp,
        )

        // Touch target >= 48dp on enabled chips.
        for (tag in listOf("aqua_chip_selected", "aqua_chip_unselected", "aqua_chip_assist")) {
            val touchBounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
            val touchWidth = with(composeRule.density) { touchBounds.width.toDp() }
            val touchHeight = with(composeRule.density) { touchBounds.height.toDp() }
            assertTrue("$tag touch width $touchWidth must be >= 48.dp", touchWidth >= 48.dp)
            assertTrue("$tag touch height $touchHeight must be >= 48.dp", touchHeight >= 48.dp)
        }

        // Enabled selected FilterChip attaches ThemedMacAquaGelElement with pill radius.
        val selectedMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_chip_selected").fetchSemanticsNode(),
        )
        val unpressedGelDesc = selectedMods.first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertTrue(
            "Selected chip must attach ThemedMacAquaGelElement with cornerRadius=999.0.dp and tint=${expectedUnpressed.base}, got: $unpressedGelDesc",
            unpressedGelDesc.contains("cornerRadius=999.0.dp") && unpressedGelDesc.contains("tint=${expectedUnpressed.base}"),
        )
        assertFalse(
            "Selected chip must not attach ThemedMacAquaPorcelainSurfaceElement",
            selectedMods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
        )

        // Pressed interaction updates gel base and highlight.
        val press = PressInteraction.Press(Offset.Zero)
        composeRule.runOnUiThread {
            assertTrue(selectedInteractionSource.tryEmit(press))
        }
        composeRule.waitForIdle()

        val pressedGelDesc = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_chip_selected").fetchSemanticsNode(),
        ).first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertNotEquals(unpressedGelDesc, pressedGelDesc)
        assertTrue(
            "Pressed chip must use resolved pressed tint=${expectedPressed.base}, got: $pressedGelDesc",
            pressedGelDesc.contains("tint=${expectedPressed.base}"),
        )
        assertTrue(
            "Pressed chip must soften specular highlight=${expectedPressed.highlight}, got: $pressedGelDesc",
            pressedGelDesc.contains("highlight=${expectedPressed.highlight}"),
        )

        composeRule.runOnUiThread {
            assertTrue(selectedInteractionSource.tryEmit(PressInteraction.Release(press)))
        }
        composeRule.waitForIdle()

        // Enabled unselected FilterChip and AssistChip attach ThemedMacAquaPorcelainSurfaceElement.
        for (tag in listOf("aqua_chip_unselected", "aqua_chip_assist")) {
            val mods = collectModifierNamesAndStrings(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
            assertTrue(
                "$tag under MAC_AQUA must attach ThemedMacAquaPorcelainSurfaceElement, got: $mods",
                mods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
            )
            assertFalse(
                "$tag under MAC_AQUA must not attach ThemedMacAquaGelElement",
                mods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
            )
        }

        // RectangleShape uses 0.dp gel corner radius; custom rounded shapes preserve their uniform radius.
        val customShapeMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_chip_custom_shape").fetchSemanticsNode(),
        )
        assertTrue(
            "Custom shape selected chip must attach ThemedMacAquaGelElement with cornerRadius=0.0.dp, got: $customShapeMods",
            customShapeMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=0.0.dp") },
        )
        val roundedSelectedMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_chip_rounded_selected").fetchSemanticsNode(),
        )
        assertTrue(
            "Custom rounded selected chip must preserve cornerRadius=10.0.dp, got: $roundedSelectedMods",
            roundedSelectedMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=10.0.dp") },
        )
        val roundedUnselectedMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_chip_rounded_unselected").fetchSemanticsNode(),
        )
        assertTrue(
            "Custom rounded unselected chip must preserve cornerRadius=10.0.dp, got: $roundedUnselectedMods",
            roundedUnselectedMods.any { (name, desc) -> name == "ThemedMacAquaPorcelainSurfaceElement" && desc.contains("cornerRadius=10.0.dp") },
        )

        // Disabled chips do not attach Aqua gel or porcelain modifiers.
        for (tag in listOf("aqua_chip_disabled_selected", "aqua_chip_disabled_assist")) {
            val mods = collectModifierNamesAndStrings(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
            assertFalse(
                "$tag must not attach ThemedMacAquaGelElement",
                mods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
            )
            assertFalse(
                "$tag must not attach ThemedMacAquaPorcelainSurfaceElement",
                mods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
            )
        }

        // Disabling LocalGlassEffectsEnabled keeps ThemedMacAquaGelElement attached for flat fill fallback.
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        val reducedGlassMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_chip_selected").fetchSemanticsNode(),
        )
        assertTrue(
            "Reduced glass effects must keep ThemedMacAquaGelElement attached on selected chip",
            reducedGlassMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )

        // Non-Aqua pack must not attach Mac Aqua modifiers.
        composeRule.runOnUiThread {
            glassEnabled = true
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        for (tag in listOf("aqua_chip_selected", "aqua_chip_unselected", "aqua_chip_assist")) {
            val mods = collectModifierNamesAndStrings(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
            assertFalse(
                "$tag under POLISHED must not attach ThemedMacAquaGelElement",
                mods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
            )
            assertFalse(
                "$tag under POLISHED must not attach ThemedMacAquaPorcelainSurfaceElement",
                mods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
            )
        }
    }

    @Test
    fun themedTabRowAndThemedTabApplyMacAquaPorcelainAndGelWithPressedStateExclusionsAndIsolation() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
        val selectedTabInteractionSource = MutableInteractionSource()
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(palette = palette, layout = layout) {
                    Column {
                        ThemedTabRow(
                            selectedTabIndex = 0,
                            modifier = Modifier.testTag("aqua_tab_row"),
                        ) {
                            ThemedTab(
                                selected = true,
                                onClick = {},
                                text = { Text("Active") },
                                interactionSource = selectedTabInteractionSource,
                                modifier = Modifier.testTag("aqua_tab_selected"),
                            )
                            ThemedTab(
                                selected = false,
                                onClick = {},
                                text = { Text("Inactive") },
                                modifier = Modifier.testTag("aqua_tab_unselected"),
                            )
                            ThemedTab(
                                selected = true,
                                enabled = false,
                                onClick = {},
                                text = { Text("Disabled") },
                                modifier = Modifier.testTag("aqua_tab_disabled_selected"),
                            )
                        }

                        ThemedTabRow(
                            selectedTabIndex = 0,
                            containerColor = Color.Transparent,
                            modifier = Modifier.testTag("aqua_tab_row_transparent"),
                        ) {
                            ThemedTab(
                                selected = true,
                                onClick = {},
                                text = { Text("Transparent Row Tab") },
                            )
                        }
                    }
                }
            }
        }

        val look = LookResolver.resolve(LayoutPacks.MAC_AQUA, cs, lp)
        val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)
        val tabRowStyle = resolveThemedTabRowStyle(look = look, colorScheme = cs)
        val expectedRadius = LayoutPacks.MAC_AQUA.navIndicatorRadius.topStart
        val expectedUnpressed = resolveMacAquaButtonGelStyle(
            containerColor = cs.primaryContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = tabRowStyle.contentColor,
            alternateForeground = cs.onSurface,
            pressed = false,
            cornerRadius = expectedRadius,
        )
        val expectedPressed = resolveMacAquaButtonGelStyle(
            containerColor = cs.primaryContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = tabRowStyle.contentColor,
            alternateForeground = cs.onSurface,
            pressed = true,
            cornerRadius = expectedRadius,
        )

        // Touch target >= 48dp on tabs.
        for (tag in listOf("aqua_tab_selected", "aqua_tab_unselected")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag width ${bounds.width} must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("$tag height ${bounds.height} must be >= 48.dp", bounds.height >= 48.dp)
        }

        // Non-transparent ThemedTabRow attaches porcelain surface with 0.dp radius.
        val tabRowMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tab_row").fetchSemanticsNode(),
        )
        assertTrue(
            "ThemedTabRow under MAC_AQUA must attach ThemedMacAquaPorcelainSurfaceElement(cornerRadius=0.0.dp), got: $tabRowMods",
            tabRowMods.any { (name, desc) ->
                name == "ThemedMacAquaPorcelainSurfaceElement" && desc.contains("cornerRadius=0.0.dp")
            },
        )

        // Transparent ThemedTabRow does not attach porcelain surface.
        val transparentRowMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tab_row_transparent").fetchSemanticsNode(),
        )
        assertFalse(
            "Transparent ThemedTabRow must not attach ThemedMacAquaPorcelainSurfaceElement",
            transparentRowMods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
        )

        // Selected enabled ThemedTab attaches ThemedMacAquaGelElement with navIndicatorRadius.topStart.
        val unpressedTabGelDesc = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tab_selected").fetchSemanticsNode(),
        ).first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertTrue(
            "Selected ThemedTab must attach ThemedMacAquaGelElement with cornerRadius=$expectedRadius and tint=${expectedUnpressed.base}, got: $unpressedTabGelDesc",
            unpressedTabGelDesc.contains("cornerRadius=$expectedRadius") &&
                unpressedTabGelDesc.contains("tint=${expectedUnpressed.base}"),
        )

        // Pressed interaction updates tab gel base and highlight.
        val press = PressInteraction.Press(Offset.Zero)
        composeRule.runOnUiThread {
            assertTrue(selectedTabInteractionSource.tryEmit(press))
        }
        composeRule.waitForIdle()

        val pressedTabGelDesc = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tab_selected").fetchSemanticsNode(),
        ).first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertNotEquals(unpressedTabGelDesc, pressedTabGelDesc)
        assertTrue(
            "Pressed ThemedTab must use resolved pressed tint=${expectedPressed.base}, got: $pressedTabGelDesc",
            pressedTabGelDesc.contains("tint=${expectedPressed.base}"),
        )
        assertTrue(
            "Pressed ThemedTab must soften specular highlight=${expectedPressed.highlight}, got: $pressedTabGelDesc",
            pressedTabGelDesc.contains("highlight=${expectedPressed.highlight}"),
        )

        composeRule.runOnUiThread {
            assertTrue(selectedTabInteractionSource.tryEmit(PressInteraction.Release(press)))
        }
        composeRule.waitForIdle()

        // Unselected and disabled selected tabs do not attach ThemedMacAquaGelElement.
        for (tag in listOf("aqua_tab_unselected", "aqua_tab_disabled_selected")) {
            val mods = collectModifierNamesAndStrings(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
            assertFalse(
                "$tag must not attach ThemedMacAquaGelElement",
                mods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
            )
        }

        // Disabling LocalGlassEffectsEnabled keeps ThemedMacAquaGelElement attached for flat fill fallback.
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        val reducedGlassTabMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tab_selected").fetchSemanticsNode(),
        )
        assertTrue(
            "Reduced glass effects must keep ThemedMacAquaGelElement attached on selected ThemedTab",
            reducedGlassTabMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )

        // Non-Aqua pack must not attach Mac Aqua modifiers.
        composeRule.runOnUiThread {
            glassEnabled = true
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedRowMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tab_row").fetchSemanticsNode(),
        )
        assertFalse(
            "ThemedTabRow under POLISHED must not attach ThemedMacAquaPorcelainSurfaceElement",
            polishedRowMods.any { (name, _) -> name == "ThemedMacAquaPorcelainSurfaceElement" },
        )
        val polishedTabMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tab_selected").fetchSemanticsNode(),
        )
        assertFalse(
            "ThemedTab under POLISHED must not attach ThemedMacAquaGelElement",
            polishedTabMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )
    }

    @Test
    fun themedFilledTonalIconButtonAppliesMacAquaGelWithPressedStateCustomShapeExclusionsAndIsolation() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
        val interactionSource = MutableInteractionSource()
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(palette = palette, layout = layout) {
                    Column {
                        ThemedFilledTonalIconButton(
                            onClick = {},
                            interactionSource = interactionSource,
                            modifier = Modifier.testTag("aqua_tonal_icon_btn"),
                        ) { Text("A") }

                        ThemedFilledTonalIconButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.testTag("aqua_tonal_icon_btn_disabled"),
                        ) { Text("D") }

                        ThemedFilledTonalIconButton(
                            onClick = {},
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = cs.primary,
                            ),
                            modifier = Modifier.testTag("aqua_tonal_icon_btn_transparent"),
                        ) { Text("T") }

                        ThemedFilledTonalIconButton(
                            onClick = {},
                            shape = RectangleShape,
                            modifier = Modifier.testTag("aqua_tonal_icon_btn_custom_shape"),
                        ) { Text("S") }

                        ThemedFilledTonalIconButton(
                            onClick = {},
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("aqua_tonal_icon_btn_rounded_shape"),
                        ) { Text("R") }
                    }
                }
            }
        }

        val policy = MacAquaAccessibilityPolicy.from(highContrast = false, glassEnabled = true)
        val expectedUnpressed = resolveMacAquaButtonGelStyle(
            containerColor = cs.secondaryContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = cs.onSecondaryContainer,
            alternateForeground = cs.onSurface,
            pressed = false,
            cornerRadius = 999.dp,
        )
        val expectedPressed = resolveMacAquaButtonGelStyle(
            containerColor = cs.secondaryContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = policy,
            foreground = cs.onSecondaryContainer,
            alternateForeground = cs.onSurface,
            pressed = true,
            cornerRadius = 999.dp,
        )

        // Touch target >= 48dp.
        val bounds = composeRule.onNodeWithTag("aqua_tonal_icon_btn").getUnclippedBoundsInRoot()
        assertTrue("aqua_tonal_icon_btn width ${bounds.width} must be >= 48.dp", bounds.width >= 48.dp)
        assertTrue("aqua_tonal_icon_btn height ${bounds.height} must be >= 48.dp", bounds.height >= 48.dp)

        // Enabled tonal icon button attaches ThemedMacAquaGelElement with pill radius.
        val unpressedGelDesc = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tonal_icon_btn").fetchSemanticsNode(),
        ).first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertTrue(
            "Enabled tonal icon button must attach ThemedMacAquaGelElement with cornerRadius=999.0.dp and tint=${expectedUnpressed.base}, got: $unpressedGelDesc",
            unpressedGelDesc.contains("cornerRadius=999.0.dp") && unpressedGelDesc.contains("tint=${expectedUnpressed.base}"),
        )

        // Pressed interaction updates gel base and highlight.
        val press = PressInteraction.Press(Offset.Zero)
        composeRule.runOnUiThread {
            assertTrue(interactionSource.tryEmit(press))
        }
        composeRule.waitForIdle()

        val pressedGelDesc = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tonal_icon_btn").fetchSemanticsNode(),
        ).first { (name, _) -> name == "ThemedMacAquaGelElement" }.second
        assertNotEquals(unpressedGelDesc, pressedGelDesc)
        assertTrue(
            "Pressed tonal icon button must use resolved pressed tint=${expectedPressed.base}, got: $pressedGelDesc",
            pressedGelDesc.contains("tint=${expectedPressed.base}"),
        )
        assertTrue(
            "Pressed tonal icon button must soften specular highlight=${expectedPressed.highlight}, got: $pressedGelDesc",
            pressedGelDesc.contains("highlight=${expectedPressed.highlight}"),
        )

        composeRule.runOnUiThread {
            assertTrue(interactionSource.tryEmit(PressInteraction.Release(press)))
        }
        composeRule.waitForIdle()

        // Disabled and transparent tonal icon buttons do not attach ThemedMacAquaGelElement.
        for (tag in listOf("aqua_tonal_icon_btn_disabled", "aqua_tonal_icon_btn_transparent")) {
            val mods = collectModifierNamesAndStrings(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
            assertFalse(
                "$tag must not attach ThemedMacAquaGelElement",
                mods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
            )
        }

        // Custom shape uses 0.dp gel corner radius.
        val customShapeMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tonal_icon_btn_custom_shape").fetchSemanticsNode(),
        )
        assertTrue(
            "Custom shape tonal icon button must attach ThemedMacAquaGelElement with cornerRadius=0.0.dp, got: $customShapeMods",
            customShapeMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=0.0.dp") },
        )
        val roundedShapeMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tonal_icon_btn_rounded_shape").fetchSemanticsNode(),
        )
        assertTrue(
            "Custom rounded tonal icon button must preserve cornerRadius=10.0.dp, got: $roundedShapeMods",
            roundedShapeMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=10.0.dp") },
        )

        // Disabling LocalGlassEffectsEnabled keeps ThemedMacAquaGelElement attached for flat fill fallback.
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        val reducedGlassMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tonal_icon_btn").fetchSemanticsNode(),
        )
        assertTrue(
            "Reduced glass effects must keep ThemedMacAquaGelElement attached on tonal icon button",
            reducedGlassMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )

        // Non-Aqua pack must not attach ThemedMacAquaGelElement.
        composeRule.runOnUiThread {
            glassEnabled = true
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedMods = collectModifierNamesAndStrings(
            composeRule.onNodeWithTag("aqua_tonal_icon_btn").fetchSemanticsNode(),
        )
        assertFalse(
            "ThemedFilledTonalIconButton under POLISHED must not attach ThemedMacAquaGelElement",
            polishedMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )
    }

    @Test
    fun desktopInlineChatInputClipsAquaSayPillWithoutRawBackgroundAndPreservesNonAqua() {
        val aquaPinstripe = Palettes.ALL.first { it.key == "aqua_pinstripe" }
        var layout by mutableStateOf(LayoutPacks.MAC_AQUA)

        composeRule.setContent {
            LinkpointTheme(palette = aquaPinstripe, layout = layout) {
                DesktopInlineChatInput(
                    value = "Hello",
                    onValueChange = {},
                    onSubmit = {},
                    onFocusChanged = {},
                    minWidth = 180.dp,
                    maxWidth = 280.dp,
                    height = 36.dp,
                )
            }
        }

        val aquaSayMods = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
            .fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName to it.modifier.toString() }
        assertTrue(
            "MAC_AQUA SAY pill must attach ThemedMacAquaGelElement with cornerRadius=999.0.dp, got: $aquaSayMods",
            aquaSayMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains("cornerRadius=999.0.dp") },
        )
        assertFalse(
            "MAC_AQUA SAY pill must omit unclipped BackgroundElement when Aqua gel renders the fill, got: $aquaSayMods",
            aquaSayMods.any { (name, _) -> name == "BackgroundElement" },
        )

        composeRule.runOnUiThread {
            layout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedSayMods = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
            .fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName to it.modifier.toString() }
        assertFalse(
            "Non-Aqua SAY button must not attach ThemedMacAquaGelElement",
            polishedSayMods.any { (name, _) -> name == "ThemedMacAquaGelElement" },
        )
        assertTrue(
            "Non-Aqua SAY button must preserve primary BackgroundElement",
            polishedSayMods.any { (name, _) -> name == "BackgroundElement" },
        )
    }

    @Test
    fun macAquaCompressedWideRailRendersInlineBadgeWithoutOverlappingLabelOrIcon() {
        val aquaPinstripe = Palettes.ALL.first { it.key == "aqua_pinstripe" }
        var badgeCount by mutableIntStateOf(3)
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = aquaPinstripe, layout = LayoutPacks.MAC_AQUA) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    MacAquaShell(
                        state = makeShellState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                            destinationBadges = mapOf(NavDestination.CHAT to badgeCount),
                        ),
                    ) {
                        Text("Aqua compressed rail content")
                    }
                }
            }
        }

        for ((count, sel) in listOf(3 to NavDestination.WORLD, 120 to NavDestination.CHAT)) {
            composeRule.runOnUiThread {
                badgeCount = count
                selected = sel
            }
            composeRule.waitForIdle()

            val chatTabNode = composeRule.onNodeWithTag("nav_tab_chat", useUnmergedTree = true)
            val _ = chatTabNode.assertIsDisplayed()
            val tabBounds = chatTabNode.getUnclippedBoundsInRoot()

            val badgeNode = composeRule.onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true)
            val _ = badgeNode.assertIsDisplayed()
            val badgeBounds = badgeNode.getUnclippedBoundsInRoot()

            val labelNode = composeRule.onNode(
                hasText("Chat") and hasAnyAncestor(hasTestTag("nav_tab_chat")),
                useUnmergedTree = true,
            )
            val _ = labelNode.assertIsDisplayed()
            val labelBounds = labelNode.getUnclippedBoundsInRoot()

            assertTrue(
                "count=$count: badge ($badgeBounds) must stay inside nav_tab_chat ($tabBounds)",
                badgeBounds.left >= tabBounds.left - 0.5.dp &&
                    badgeBounds.right <= tabBounds.right + 0.5.dp &&
                    badgeBounds.top >= tabBounds.top - 0.5.dp &&
                    badgeBounds.bottom <= tabBounds.bottom + 0.5.dp,
            )
            assertTrue(
                "count=$count: badge ($badgeBounds) overlaid on the icon must sit above Chat label ($labelBounds) without overlapping it",
                badgeBounds.bottom <= labelBounds.top + 1.dp,
            )
            val iconBounds = composeRule.onNodeWithTag("nav_tab_icon_chat", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "count=$count: icon ($iconBounds) must sit above Chat label ($labelBounds)",
                iconBounds.bottom <= labelBounds.top + 1.dp,
            )
            if (sel == NavDestination.CHAT) {
                val activeDotBounds = composeRule.onNodeWithTag("mac_aqua_active_dot_chat", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "count=$count: active dot ($activeDotBounds) must sit below Chat label ($labelBounds) inside nav_tab_chat ($tabBounds)",
                    activeDotBounds.top >= labelBounds.bottom - 0.5.dp &&
                        activeDotBounds.bottom <= tabBounds.bottom + 0.5.dp,
                )
            }

            val badgeDescriptions = badgeNode.fetchSemanticsNode().config
                .getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
            assertTrue(
                "count=$count: badge must preserve unread TalkBack semantics, got: $badgeDescriptions",
                badgeDescriptions.any { it.contains(count.toString()) },
            )
        }
    }

    @Test
    fun macAquaCompactDockOverflowGutterUsesSurfaceContainerHighAtFontScale150() {
        val aquaPinstripe = Palettes.ALL.first { it.key == "aqua_pinstripe" }
        val scheme = buildLinkpointColorScheme(aquaPinstripe, LayoutPacks.MAC_AQUA)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = aquaPinstripe, layout = LayoutPacks.MAC_AQUA) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        MacAquaShell(
                            state = makeShellState(
                                isWide = false,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                            ),
                        ) {
                            Text("Aqua compact dock overflow content")
                        }
                    }
                }
            }
        }

        val dockBounds = composeRule.onNodeWithTag("shell_mac_aqua_dock").getUnclippedBoundsInRoot()
        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()
        val overflowEndBounds = overflowEndNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact dock overflow gutter ($overflowEndBounds) must sit inside shell_mac_aqua_dock ($dockBounds)",
            overflowEndBounds.left >= dockBounds.left - 0.5.dp &&
                overflowEndBounds.right <= dockBounds.right + 0.5.dp &&
                overflowEndBounds.top >= dockBounds.top - 0.5.dp &&
                overflowEndBounds.bottom <= dockBounds.bottom + 0.5.dp,
        )

        val rootView = requireNotNull(hostView) { "Compose host view must be attached" }
        val overflowRect = overflowEndNode.fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(rootView.width, rootView.height, Bitmap.Config.ARGB_8888)
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val sampleX = (overflowRect.left + overflowRect.width * 0.88f)
            .roundToInt()
            .coerceIn(0, fullBitmap.width - 1)
        val sampleY = (overflowRect.top + overflowRect.height * 0.15f)
            .roundToInt()
            .coerceIn(0, fullBitmap.height - 1)
        val sampledColor = Color(fullBitmap.getPixel(sampleX, sampleY))
        fullBitmap.recycle()

        val distToContainerHigh = colorDistance(sampledColor, scheme.surfaceContainerHigh)
        val distToSurface = colorDistance(sampledColor, scheme.surface)
        assertTrue(
            "Mac Aqua dock overflow fade pixel ($sampledColor) must match surfaceContainerHigh " +
                "(${scheme.surfaceContainerHigh}, dist=$distToContainerHigh) closer than surface " +
                "(${scheme.surface}, dist=$distToSurface)",
            distToContainerHigh <= 0.08f && distToContainerHigh < distToSurface,
        )
    }

    @Test
    fun macAquaShellCompactLandscapeRail_rendersPinstripeAndStackedTrafficLightsAboveOverflowTrigger() {
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                Box(Modifier.size(width = 840.dp, height = 420.dp)) {
                    MacAquaShell(
                        state = makeShellState(
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 840.dp,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Aqua compact landscape content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_mac_aqua_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val headerNode = composeRule.onNodeWithTag("shell_compact_rail_header")
        val headerBounds = headerNode
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val headerModifierNames = collectModifierNamesAndStrings(headerNode.fetchSemanticsNode())
            .map { it.first }
        assertTrue(
            "Compact Mac Aqua rail header must attach ThemedMacAquaPinstripeElement, got: $headerModifierNames",
            "ThemedMacAquaPinstripeElement" in headerModifierNames,
        )

        val trafficLightsBounds = composeRule.onNodeWithTag("mac_aqua_traffic_lights")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val overflowBounds = composeRule.onNodeWithTag("shell_rail_header_actions_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Traffic lights ($trafficLightsBounds) must sit inside compact rail header ($headerBounds)",
            trafficLightsBounds.left >= headerBounds.left - 0.5.dp &&
                trafficLightsBounds.right <= headerBounds.right + 0.5.dp &&
                trafficLightsBounds.top >= headerBounds.top - 0.5.dp,
        )
        assertTrue(
            "Traffic lights (${trafficLightsBounds.bottom}) must sit stacked above overflow trigger (${overflowBounds.top})",
            trafficLightsBounds.bottom <= overflowBounds.top + 0.5.dp,
        )
        assertTrue(
            "Overflow trigger width (${overflowBounds.width}) and height (${overflowBounds.height}) must be >= 48.dp",
            overflowBounds.width >= 48.dp && overflowBounds.height >= 48.dp,
        )
        assertTrue(
            "Compact rail header ($headerBounds) must stay inside shell_mac_aqua_rail ($railBounds)",
            headerBounds.left >= railBounds.left - 0.5.dp &&
                headerBounds.right <= railBounds.right + 0.5.dp &&
                headerBounds.top >= railBounds.top - 0.5.dp,
        )
    }

    private fun colorDistance(a: Color, b: Color): Float {
        val dr = a.red - b.red
        val dg = a.green - b.green
        val db = a.blue - b.blue
        return sqrt(dr * dr + dg * dg + db * db)
    }
}
