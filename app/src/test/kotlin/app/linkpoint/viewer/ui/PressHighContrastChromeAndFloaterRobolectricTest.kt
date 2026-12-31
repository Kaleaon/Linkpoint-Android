package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveHairlineSliderTrackColors
import app.linkpoint.viewer.ui.components.resolveHairlineSliderTrackHeight
import app.linkpoint.viewer.ui.components.resolveSegmentedSelectorVisualTokens
import app.linkpoint.viewer.ui.components.resolveSwissControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Targeted JVM and Compose Robolectric tests verifying Press High Contrast rule widths,
 * 4.5:1 tinted rule contrast enforcement, and shaded vs expanded Press editorial floater headers.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land")
class PressHighContrastChromeAndFloaterRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tintedSurfaceAndCardRulesEnforceHighContrastChromeFloorForPress() {
        val press = LayoutPacks.PRESS
        val palettes = listOf(
            Palettes.byKey("material_design_light"),
            Palettes.byKey("material_design_dark"),
        )
        val lowContrastTint = Color(0xFF888888)
        val epsilon = 0.01

        for (palette in palettes) {
            val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, hcLook.chromeFloor, 0.0001)

            val surfaceRule = resolveThemedSurfaceRuleStyle(
                look = hcLook,
                role = ThemedSurfaceRole.CARD,
                containerColor = hcCs.surface,
                colorScheme = hcCs,
                useDefaultBorder = true,
                border = null,
                borderColor = lowContrastTint,
            )
            assertTrue("HC Press surface bottomRuleWidth must be >= 2.dp", surfaceRule.bottomRuleWidth >= 2.dp)
            val surfaceRatio = ColorContrast.contrastRatio(surfaceRule.ruleColor, hcCs.surface)
            assertTrue(
                "HC Press tinted surface rule (${"%.2f".format(surfaceRatio)}:1) must meet 4.5:1 on ${palette.key}",
                surfaceRatio >= 4.5 - epsilon,
            )

            val cardRule = resolveThemedCardRuleStyle(
                look = hcLook,
                accentBarColor = lowContrastTint,
                containerColor = hcCs.surface,
                colorScheme = hcCs,
                border = BorderStroke(1.dp, lowContrastTint),
            )
            assertTrue("HC Press card bottomRuleWidth must be >= 2.dp", cardRule.bottomRuleWidth >= 2.dp)
            val cardRatio = ColorContrast.contrastRatio(cardRule.ruleColor, hcCs.surface)
            assertTrue(
                "HC Press tinted card rule (${"%.2f".format(cardRatio)}:1) must meet 4.5:1 on ${palette.key}",
                cardRatio >= 4.5 - epsilon,
            )
        }
    }

    @Test
    fun pressSegmentedHairlineAndSliderEndTickWidthsScaleInHighContrast() {
        val press = LayoutPacks.PRESS
        val palette = Palettes.byKey("material_design_dark")

        val stdCs = buildLinkpointColorScheme(palette, press, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, press, stdCs, highContrast = false)
        val stdLook = LookResolver.resolve(press, stdCs, stdExtra, highContrast = false)
        val stdSeg = resolveSegmentedSelectorVisualTokens(
            look = stdLook,
            colorScheme = stdCs,
            isLight = stdExtra.isLight,
            trackOutline = stdExtra.trackOutline,
            glassEnabled = false,
        )
        assertTrue(stdSeg.drawsBottomHairline)
        assertEquals(1.dp, stdSeg.bottomHairlineWidth)
        assertEquals(1.dp, resolveSwissControlBorderWidth(stdLook))

        val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)
        val hcSeg = resolveSegmentedSelectorVisualTokens(
            look = hcLook,
            colorScheme = hcCs,
            isLight = hcExtra.isLight,
            trackOutline = hcExtra.trackOutline,
            glassEnabled = false,
        )
        assertTrue(hcSeg.drawsBottomHairline)
        assertTrue("HC SegStyle.TEXT bottomHairlineWidth must be >= 2.dp", hcSeg.bottomHairlineWidth >= 2.dp)
        assertTrue("HC SliderTrackStyle.HAIRLINE tick width must be >= 2.dp", resolveSwissControlBorderWidth(hcLook) >= 2.dp)
        assertEquals(2.dp, resolveHairlineSliderTrackHeight(highContrast = false))
        assertEquals(3.dp, resolveHairlineSliderTrackHeight(highContrast = true))
    }

    @Test
    fun pressHairlineSliderRendersThickerActiveTrackInHighContrast() {
        var highContrast by mutableStateOf(false)
        var capturedActiveTrackColor = Color.Unspecified
        var rootView: View? = null
        val testDensity = 2f

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(testDensity)) {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_light"),
                    layout = LayoutPacks.PRESS,
                    highContrastOverride = highContrast,
                ) {
                    capturedActiveTrackColor = resolveHairlineSliderTrackColors(LocalLinkpointLook.current).activeTrackColor
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("press_hairline_slider"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        fun measureActiveTrackHeightPx(): Int {
            val bitmap = captureViewBitmap(requireNotNull(rootView))
            val bounds = composeRule.onNodeWithTag("press_hairline_slider").getUnclippedBoundsInRoot()
            val sampleX = ((bounds.left.value + (bounds.right.value - bounds.left.value) * 0.25f) * testDensity)
                .roundToInt()
                .coerceIn(0, bitmap.width - 1)
            val topY = (bounds.top.value * testDensity).roundToInt().coerceIn(0, bitmap.height - 1)
            val bottomY = (bounds.bottom.value * testDensity).roundToInt().coerceIn(topY, bitmap.height - 1)
            val targetArgb = capturedActiveTrackColor.toArgb()
            return (topY until bottomY).count { y ->
                colorsClose(bitmap.getPixel(sampleX, y), targetArgb)
            }
        }

        val stdHeightPx = measureActiveTrackHeightPx()
        assertEquals("Standard contrast hairline slider track must render at 2dp (4px at 2x)", 4, stdHeightPx)

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcHeightPx = measureActiveTrackHeightPx()
        assertEquals("High Contrast hairline slider track must scale to 3dp (6px at 2x)", 6, hcHeightPx)
    }

    @Test
    fun resolveEditorialHeaderRuleGeometrySuppressesWhenShadedAndScalesInHighContrast() {
        val press = LayoutPacks.PRESS
        val palette = Palettes.byKey("material_design_light")

        val stdCs = buildLinkpointColorScheme(palette, press, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, press, stdCs, highContrast = false)
        val stdLook = LookResolver.resolve(press, stdCs, stdExtra, highContrast = false)
        val stdExpanded = stdLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val stdShaded = stdLook.resolveFloaterChrome(isActive = true, isShaded = true)
        assertEquals(DesktopHeaderStyle.EDITORIAL, stdExpanded.headerStyle)

        val stdGeo = requireNotNull(
            resolveEditorialHeaderRuleGeometry(stdExpanded, shaded = false, highContrast = false),
        )
        assertEquals(1.5.dp, stdGeo.primaryStrokeWidth)
        assertEquals(0.5.dp, stdGeo.secondaryStrokeWidth)
        assertNull(resolveEditorialHeaderRuleGeometry(stdShaded, shaded = true, highContrast = false))

        val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)
        val hcExpanded = hcLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val hcShaded = hcLook.resolveFloaterChrome(isActive = true, isShaded = true)

        val hcGeo = requireNotNull(
            resolveEditorialHeaderRuleGeometry(hcExpanded, shaded = false, highContrast = true),
        )
        assertTrue("HC editorial primaryStrokeWidth (${hcGeo.primaryStrokeWidth}) must be >= 2.dp", hcGeo.primaryStrokeWidth >= 2.dp)
        assertTrue("HC editorial secondaryStrokeWidth (${hcGeo.secondaryStrokeWidth}) must be >= 2.dp", hcGeo.secondaryStrokeWidth >= 2.dp)
        assertNull(resolveEditorialHeaderRuleGeometry(hcShaded, shaded = true, highContrast = true))
    }

    @Test
    fun pressEditorialFloaterSuppressesBottomRulesWhenShadedAndDrawsScaledRulesWhenExpandedInHighContrast() {
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.PRESS,
                highContrastOverride = true,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = true,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "press_hc_editorial",
                        title = "Press Notes",
                        rect = LpRect(40, 40, 380, 280),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Editorial body", modifier = Modifier.testTag("press_hc_body"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expandedChrome = requireNotNull(capturedChrome)
        assertEquals(DesktopHeaderStyle.EDITORIAL, expandedChrome.headerStyle)
        assertTrue("HC Press floater borderWidth must be >= 2.dp", expandedChrome.borderWidth >= 2.dp)
        val _ = composeRule.onNodeWithTag("press_hc_body").assertIsDisplayed()

        val expandedBitmap = captureViewBitmap(requireNotNull(rootView))
        val expandedTitleBounds = composeRule.onNodeWithTag("floater_titlebar_press_hc_editorial").getUnclippedBoundsInRoot()
        val density = composeRule.density.density
        val sampleX = ((expandedTitleBounds.left.value + expandedTitleBounds.right.value) * 0.5f * density).roundToInt()
        val expandedBottomY = (expandedTitleBounds.bottom.value * density).roundToInt()

        // In expanded HC mode, primary editorial rule sits ~5-6dp above titlebar bottom (secondary 2dp + gap 2dp + primary 3dp)
        val expandedRuleBandHasAccent = (2..8).any { dy ->
            val y = (expandedBottomY - (dy * density).roundToInt()).coerceIn(0, expandedBitmap.height - 1)
            colorsClose(expandedBitmap.getPixel(sampleX, y), expandedChrome.headerAccentRuleColor.toArgb())
        }
        assertTrue(
            "Expanded HC Press editorial titlebar must draw primary editorial accent rule",
            expandedRuleBandHasAccent,
        )

        // Shade the floater and verify the editorial primary rule band inside the titlebar is suppressed
        composeRule.runOnIdle { isShaded = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("press_hc_body").assertDoesNotExist()
        val shadedChrome = requireNotNull(capturedChrome)
        assertNotNull(shadedChrome.border)

        val shadedBitmap = captureViewBitmap(requireNotNull(rootView))
        val shadedTitleBounds = composeRule.onNodeWithTag("floater_titlebar_press_hc_editorial").getUnclippedBoundsInRoot()
        val shadedBottomY = (shadedTitleBounds.bottom.value * density).roundToInt()
        val shadedTitleBgArgb = ColorContrast.compositeOver(
            shadedChrome.titleBarBackground,
            shadedChrome.windowSurface,
        ).toArgb()

        // Sample 5dp above the shaded titlebar bottom (where the expanded primary rule sat, clear of the 2dp outer border)
        val primaryBandY = (shadedBottomY - (5f * density).roundToInt()).coerceIn(0, shadedBitmap.height - 1)
        val shadedPixelAtPrimaryBand = shadedBitmap.getPixel(sampleX, primaryBandY)
        assertFalse(
            "Shaded Press editorial titlebar must not draw primary editorial bottom rule",
            colorsClose(shadedPixelAtPrimaryBand, shadedChrome.headerAccentRuleColor.toArgb()) &&
                !colorsClose(shadedTitleBgArgb, shadedChrome.headerAccentRuleColor.toArgb()),
        )
    }

    @Test
    fun pressHighContrastThemedCardUsesFlushAlignmentForDefaultAndNeutralFillsAndBoxedPaddingForSemanticFill() {
        var capturedLook: ResolvedLook? = null
        var capturedSurface: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.PRESS,
                highContrastOverride = true,
            ) {
                val cs = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                capturedSurface = cs.surface
                Column(modifier = Modifier.fillMaxSize()) {
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("press_hc_default_card"),
                    ) {
                        Text(
                            text = "Default Press card",
                            modifier = Modifier.testTag("press_hc_default_card_text"),
                        )
                    }
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("press_hc_neutral_card"),
                        containerColor = cs.surfaceContainerLow,
                    ) {
                        Text(
                            text = "Neutral-filled Press card",
                            modifier = Modifier.testTag("press_hc_neutral_card_text"),
                        )
                    }
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("press_hc_semantic_card"),
                        containerColor = cs.errorContainer,
                    ) {
                        Text(
                            text = "Semantic alert Press card",
                            modifier = Modifier.testTag("press_hc_semantic_card_text"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hcLook = requireNotNull(capturedLook)
        val hcSurface = requireNotNull(capturedSurface)
        assertEquals(
            "HC Press cardSurface must remain opaque colorScheme.surface",
            hcSurface.copy(alpha = 1f),
            hcLook.cardSurface,
        )

        val defaultCardBounds = composeRule.onNodeWithTag("press_hc_default_card").getUnclippedBoundsInRoot()
        val defaultTextBounds = composeRule.onNodeWithTag("press_hc_default_card_text").getUnclippedBoundsInRoot()
        assertEquals(
            "HC Press default ThemedCard must align text flush at 0.dp start inset",
            0f,
            (defaultTextBounds.left - defaultCardBounds.left).value,
            0.5f,
        )
        assertEquals(
            "HC Press default ThemedCard must use 4.dp top inset",
            4f,
            (defaultTextBounds.top - defaultCardBounds.top).value,
            0.5f,
        )

        val neutralCardBounds = composeRule.onNodeWithTag("press_hc_neutral_card").getUnclippedBoundsInRoot()
        val neutralTextBounds = composeRule.onNodeWithTag("press_hc_neutral_card_text").getUnclippedBoundsInRoot()
        assertEquals(
            "HC Press neutral-filled ThemedCard must normalize to cardSurface and align flush at 0.dp start inset",
            0f,
            (neutralTextBounds.left - neutralCardBounds.left).value,
            0.5f,
        )
        assertEquals(
            "HC Press neutral-filled ThemedCard must use 4.dp top inset",
            4f,
            (neutralTextBounds.top - neutralCardBounds.top).value,
            0.5f,
        )

        val expectedBoxedStart = hcLook.densityTokens.cardContentPadding.calculateStartPadding(LayoutDirection.Ltr).value
        val expectedBoxedTop = hcLook.densityTokens.cardContentPadding.calculateTopPadding().value
        assertTrue("Expected boxed start padding must be > 0.dp", expectedBoxedStart > 0f)
        val semanticCardBounds = composeRule.onNodeWithTag("press_hc_semantic_card").getUnclippedBoundsInRoot()
        val semanticTextBounds = composeRule.onNodeWithTag("press_hc_semantic_card_text").getUnclippedBoundsInRoot()
        assertEquals(
            "HC Press semantic-filled ThemedCard must preserve boxed start inset",
            expectedBoxedStart,
            (semanticTextBounds.left - semanticCardBounds.left).value,
            0.5f,
        )
        assertEquals(
            "HC Press semantic-filled ThemedCard must preserve boxed top inset",
            expectedBoxedTop,
            (semanticTextBounds.top - semanticCardBounds.top).value,
            0.5f,
        )
    }

    @Test
    fun pressEditorialDesktopBarsSuppressFourSidedBordersAndRenderScaledEditorialRules() {
        var currentPack by mutableStateOf(LayoutPacks.PRESS)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = currentPack,
                highContrastOverride = highContrast,
            ) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makePressDesktopState(),
                    ) {
                        Text("Press Editorial Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()

        val menuBarModifiers = menuBarNode.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        val taskbarModifiers = taskbarNode.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        assertFalse(
            "DesktopMenuBar must suppress 4-sided BorderModifierNodeElement under Press: $menuBarModifiers",
            menuBarModifiers.any { it.contains("BorderModifierNodeElement") },
        )
        assertFalse(
            "DesktopTaskbar must suppress 4-sided BorderModifierNodeElement under Press: $taskbarModifiers",
            taskbarModifiers.any { it.contains("BorderModifierNodeElement") },
        )

        val menuBounds = menuBarNode.getUnclippedBoundsInRoot()
        val stdMenuDividerBounds = composeRule.onNodeWithTag("desktop_menu_bar_press_editorial_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Press menu bar DOUBLE_EDITORIAL rule must sit at the bottom viewport edge " +
                "(dividerBottom=${stdMenuDividerBounds.bottom}, menuBottom=${menuBounds.bottom})",
            abs((menuBounds.bottom - stdMenuDividerBounds.bottom).value) <= 1f,
        )
        // Standard DOUBLE_EDITORIAL: 1.5dp primary + 2dp gap + 0.5dp secondary = 4dp (rounds to 5px at mdpi)
        assertTrue(
            "Standard Press DOUBLE_EDITORIAL divider height (${stdMenuDividerBounds.height}) must be within [3.5.dp, 5.5.dp]",
            stdMenuDividerBounds.height >= 3.5.dp && stdMenuDividerBounds.height <= 5.5.dp,
        )

        val taskbarBounds = taskbarNode.getUnclippedBoundsInRoot()
        val stdTaskbarDividerBounds = composeRule.onNodeWithTag("desktop_taskbar_press_editorial_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Press taskbar hairline rule must sit at the top viewport edge " +
                "(dividerTop=${stdTaskbarDividerBounds.top}, taskbarTop=${taskbarBounds.top})",
            abs((stdTaskbarDividerBounds.top - taskbarBounds.top).value) <= 1f,
        )
        assertEquals(1f, stdTaskbarDividerBounds.height.value, 0.25f)

        // High Contrast scales DOUBLE_EDITORIAL (3dp + 2dp + 2dp = 7dp) and taskbar single rule (2dp)
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcMenuDividerBounds = composeRule.onNodeWithTag("desktop_menu_bar_press_editorial_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(7f, hcMenuDividerBounds.height.value, 0.35f)
        assertTrue(
            "High Contrast Press DOUBLE_EDITORIAL divider (${hcMenuDividerBounds.height}) must scale thicker than standard (${stdMenuDividerBounds.height})",
            hcMenuDividerBounds.height > stdMenuDividerBounds.height,
        )

        val hcTaskbarDividerBounds = composeRule.onNodeWithTag("desktop_taskbar_press_editorial_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(2f, hcTaskbarDividerBounds.height.value, 0.25f)

        // Non-Press sibling packs must not render Press editorial desktop bar dividers
        val siblingPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.SWISS,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.WIN95,
            LayoutPacks.MAC_AQUA,
        )
        for (pack in siblingPacks) {
            composeRule.runOnIdle {
                highContrast = false
                currentPack = pack
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar_press_editorial_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_press_editorial_divider").assertDoesNotExist()
        }
    }

    @Composable
    private fun makePressDesktopState(): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 2,500",
        isWide = true,
        isCompactHeight = false,
        snack = SnackbarHostState(),
        host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        telemetry = ShellTelemetrySummary(
            fps = 60,
            simStatus = "SIM OK",
            regionName = "Ahern",
            regionMaturity = "G",
            connectionState = ConnectionState.CONNECTED,
        ),
        desktopChrome = DesktopChromeState(
            enabled = true,
            clockText = "14:25",
            dockButtons = defaultDesktopDockButtons(),
        ),
        splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
    )

    private fun captureViewBitmap(view: View): Bitmap {
        val bitmap = createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        return bitmap
    }

    private fun colorsClose(argb1: Int, argb2: Int, tolerance: Int = 24): Boolean {
        val r = abs(((argb1 shr 16) and 0xFF) - ((argb2 shr 16) and 0xFF))
        val g = abs(((argb1 shr 8) and 0xFF) - ((argb2 shr 8) and 0xFF))
        val b = abs((argb1 and 0xFF) - (argb2 and 0xFF))
        return r <= tolerance && g <= tolerance && b <= tolerance
    }
}
