package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.HairlineChipTabTokens
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compose Robolectric tests verifying Swiss Grid hairline chip underlines and
 * [DesktopHeaderStyle.RULE] desktop floater header rules in both standard and High Contrast modes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwissHighContrastHairlineAndFloaterRuleRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun configureDesktopViewport() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land-xhdpi")
    }

    @Test
    fun swissHairlineChipTabUnderlineScalesFrom2dpTo3dpInHighContrast() {
        var highContrast by mutableStateOf(false)
        var capturedTokens: HairlineChipTabTokens? = null
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                assertFalse("Swiss Grid must use hairline chips", look.chipsEnabled)
                capturedTokens = resolveHairlineChipTabTokens(
                    selected = true,
                    enabled = true,
                    look = look,
                    colorScheme = cs,
                )
                Box(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    ThemedChip(
                        label = "Nearby",
                        selected = true,
                        role = Role.Tab,
                        onClick = {},
                        modifier = Modifier.testTag("swiss_hairline_chip"),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("swiss_hairline_chip").assertIsDisplayed()

        val stdTokens = requireNotNull(capturedTokens)
        assertEquals(2.dp, stdTokens.underlineWidth)
        val stdUnderlineColor = requireNotNull(stdTokens.underlineColor).toArgb()
        val density = composeRule.density.density

        val stdBitmap = captureViewBitmap(requireNotNull(rootView))
        val stdBounds = composeRule.onNodeWithTag("swiss_hairline_chip").getUnclippedBoundsInRoot()
        val stdBandPx = measureBottomRuleHeightPx(
            bitmap = stdBitmap,
            sampleX = ((stdBounds.left.value + stdBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (stdBounds.bottom.value * density).roundToInt(),
            expectedArgb = stdUnderlineColor,
            maxScanPx = (8f * density).roundToInt(),
        )
        assertEquals(
            "Standard Swiss Grid hairline chip underline must render at 2.dp",
            (2f * density).roundToInt(),
            stdBandPx,
        )

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcTokens = requireNotNull(capturedTokens)
        assertEquals(3.dp, hcTokens.underlineWidth)
        val hcUnderlineColor = requireNotNull(hcTokens.underlineColor).toArgb()

        val hcBitmap = captureViewBitmap(requireNotNull(rootView))
        val hcBounds = composeRule.onNodeWithTag("swiss_hairline_chip").getUnclippedBoundsInRoot()
        val hcBandPx = measureBottomRuleHeightPx(
            bitmap = hcBitmap,
            sampleX = ((hcBounds.left.value + hcBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (hcBounds.bottom.value * density).roundToInt(),
            expectedArgb = hcUnderlineColor,
            maxScanPx = (8f * density).roundToInt(),
        )
        assertEquals(
            "High Contrast Swiss Grid hairline chip underline must render at 3.dp",
            (3f * density).roundToInt(),
            hcBandPx,
        )
    }

    @Test
    fun swissDesktopFloaterRuleHeaderScalesActiveAndInactiveStrokesInHighContrast() {
        var highContrast by mutableStateOf(false)
        var capturedActiveChrome: ResolvedFloaterChrome? = null
        var capturedInactiveChrome: ResolvedFloaterChrome? = null
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                capturedActiveChrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                capturedInactiveChrome = look.resolveFloaterChrome(isActive = false, isShaded = false)
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "swiss_rule_active",
                        title = "Active Floater",
                        rect = LpRect(40, 40, 360, 240),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 2,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Active body", modifier = Modifier.testTag("swiss_active_body"))
                    }
                    FloaterWindowFrame(
                        panelId = "swiss_rule_inactive",
                        title = "Inactive Floater",
                        rect = LpRect(440, 40, 360, 240),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = false,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Inactive body", modifier = Modifier.testTag("swiss_inactive_body"))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("swiss_active_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_inactive_body").assertIsDisplayed()

        val density = composeRule.density.density

        val stdActiveChrome = requireNotNull(capturedActiveChrome)
        val stdInactiveChrome = requireNotNull(capturedInactiveChrome)
        assertEquals(DesktopHeaderStyle.RULE, stdActiveChrome.headerStyle)
        assertEquals(DesktopHeaderStyle.RULE, stdInactiveChrome.headerStyle)
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.RULE))

        val stdBitmap = captureViewBitmap(requireNotNull(rootView))
        val stdActiveBounds = composeRule.onNodeWithTag("floater_titlebar_swiss_rule_active").getUnclippedBoundsInRoot()
        val stdInactiveBounds = composeRule.onNodeWithTag("floater_titlebar_swiss_rule_inactive").getUnclippedBoundsInRoot()

        val stdActiveRulePx = measureBottomRuleHeightPx(
            bitmap = stdBitmap,
            sampleX = ((stdActiveBounds.left.value + stdActiveBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (stdActiveBounds.bottom.value * density).roundToInt(),
            expectedArgb = stdActiveChrome.headerAccentRuleColor.toArgb(),
            maxScanPx = (8f * density).roundToInt(),
        )
        val stdInactiveRulePx = measureBottomRuleHeightPx(
            bitmap = stdBitmap,
            sampleX = ((stdInactiveBounds.left.value + stdInactiveBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (stdInactiveBounds.bottom.value * density).roundToInt(),
            expectedArgb = stdInactiveChrome.headerAccentRuleColor.toArgb(),
            maxScanPx = (8f * density).roundToInt(),
        )
        assertEquals(
            "Standard Swiss Grid active floater rule must render at 2.dp",
            (2f * density).roundToInt(),
            stdActiveRulePx,
        )
        assertEquals(
            "Standard Swiss Grid inactive floater rule must render at 1.dp",
            (1f * density).roundToInt(),
            stdInactiveRulePx,
        )

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcActiveChrome = requireNotNull(capturedActiveChrome)
        val hcInactiveChrome = requireNotNull(capturedInactiveChrome)
        assertNotNull(hcActiveChrome.border)
        assertNotNull(hcInactiveChrome.border)

        val hcBitmap = captureViewBitmap(requireNotNull(rootView))
        val hcActiveBounds = composeRule.onNodeWithTag("floater_titlebar_swiss_rule_active").getUnclippedBoundsInRoot()
        val hcInactiveBounds = composeRule.onNodeWithTag("floater_titlebar_swiss_rule_inactive").getUnclippedBoundsInRoot()

        val hcActiveRulePx = measureBottomRuleHeightPx(
            bitmap = hcBitmap,
            sampleX = ((hcActiveBounds.left.value + hcActiveBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (hcActiveBounds.bottom.value * density).roundToInt(),
            expectedArgb = hcActiveChrome.headerAccentRuleColor.toArgb(),
            maxScanPx = (8f * density).roundToInt(),
        )
        val hcInactiveRulePx = measureBottomRuleHeightPx(
            bitmap = hcBitmap,
            sampleX = ((hcInactiveBounds.left.value + hcInactiveBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (hcInactiveBounds.bottom.value * density).roundToInt(),
            expectedArgb = hcInactiveChrome.headerAccentRuleColor.toArgb(),
            maxScanPx = (8f * density).roundToInt(),
        )
        assertEquals(
            "High Contrast Swiss Grid active floater rule must render at 3.dp",
            (3f * density).roundToInt(),
            hcActiveRulePx,
        )
        assertEquals(
            "High Contrast Swiss Grid inactive floater rule must render at 2.dp",
            (2f * density).roundToInt(),
            hcInactiveRulePx,
        )
    }

    @Test
    fun swissShadedDesktopFloaterRuleHeaderOmitsDuplicateBottomRule() {
        var highContrast by mutableStateOf(false)
        var capturedActiveChrome: ResolvedFloaterChrome? = null
        var capturedInactiveChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                capturedActiveChrome = look.resolveFloaterChrome(isActive = true, isShaded = true)
                capturedInactiveChrome = look.resolveFloaterChrome(isActive = false, isShaded = true)
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "swiss_rule_shaded_active",
                        title = "Shaded Active Floater",
                        rect = LpRect(40, 40, 360, 240),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 2,
                        isFocused = true,
                        shaded = true,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Active body", modifier = Modifier.testTag("swiss_shaded_active_body"))
                    }
                    FloaterWindowFrame(
                        panelId = "swiss_rule_shaded_inactive",
                        title = "Shaded Inactive Floater",
                        rect = LpRect(440, 40, 360, 240),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = false,
                        shaded = true,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Inactive body", modifier = Modifier.testTag("swiss_shaded_inactive_body"))
                    }
                }
            }
        }

        for (hc in listOf(false, true)) {
            composeRule.runOnIdle { highContrast = hc }
            composeRule.waitForIdle()

            val activeChrome = requireNotNull(capturedActiveChrome)
            val inactiveChrome = requireNotNull(capturedInactiveChrome)
            assertEquals(DesktopHeaderStyle.RULE, activeChrome.headerStyle)
            assertEquals(DesktopHeaderStyle.RULE, inactiveChrome.headerStyle)
            assertEquals(0.dp, resolveRuleHeaderStrokeWidth(isActive = true, highContrast = hc, shaded = true))
            assertEquals(0.dp, resolveRuleHeaderStrokeWidth(isActive = false, highContrast = hc, shaded = true))

            composeRule.onNodeWithTag("swiss_shaded_active_body").assertDoesNotExist()
            composeRule.onNodeWithTag("swiss_shaded_inactive_body").assertDoesNotExist()

            for (tag in listOf("floater_titlebar_swiss_rule_shaded_active", "floater_titlebar_swiss_rule_shaded_inactive")) {
                val modifiers = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier.toString() }
                assertFalse(
                    "Shaded RULE titlebar ($tag, highContrast=$hc) must omit drawBehind bottom rule: $modifiers",
                    modifiers.any { it.contains("DrawBehindElement") },
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun swissDesktopBars_renderSingleEdgeHairlinesAndScaleFrom1dpTo2dpInHighContrast() {
        var highContrast by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null
        var rootView: View? = null
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = false,
                    snack = SnackbarHostState(),
                    host = host,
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
                Box(modifier = Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = LayoutPacks.SWISS.navChrome,
                        state = state,
                    ) {
                        Text(text = "Swiss Desktop Body", modifier = Modifier.testTag("swiss_desktop_body"))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("swiss_desktop_body").assertIsDisplayed()

        val density = composeRule.density.density

        // Standard mode: no 4-sided border, 1.dp single-edge viewport hairlines
        val stdLook = requireNotNull(capturedLook)
        val stdMenuModifiers = composeRule.onNodeWithTag("desktop_menu_bar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier.toString() }
        val stdTaskbarModifiers = composeRule.onNodeWithTag("desktop_taskbar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier.toString() }
        assertFalse(
            "Swiss Grid DesktopMenuBar must suppress 4-sided BorderModifierNodeElement: $stdMenuModifiers",
            stdMenuModifiers.any { it.contains("BorderModifierNodeElement") },
        )
        assertFalse(
            "Swiss Grid DesktopTaskbar must suppress 4-sided BorderModifierNodeElement: $stdTaskbarModifiers",
            stdTaskbarModifiers.any { it.contains("BorderModifierNodeElement") },
        )

        val stdMenuDividerBounds = composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val stdTaskbarDividerBounds = composeRule.onNodeWithTag("desktop_taskbar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(1f, stdMenuDividerBounds.height.value, 0.25f)
        assertEquals(1f, stdTaskbarDividerBounds.height.value, 0.25f)

        val stdBitmap = captureViewBitmap(requireNotNull(rootView))
        val stdMenuRulePx = measureBottomRuleHeightPx(
            bitmap = stdBitmap,
            sampleX = ((stdMenuDividerBounds.left.value + stdMenuDividerBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (stdMenuDividerBounds.bottom.value * density).roundToInt(),
            expectedArgb = stdLook.headerDividerColor.toArgb(),
            maxScanPx = (6f * density).roundToInt(),
        )
        val stdTaskbarRulePx = measureTopRuleHeightPx(
            bitmap = stdBitmap,
            sampleX = ((stdTaskbarDividerBounds.left.value + stdTaskbarDividerBounds.right.value) * 0.5f * density).roundToInt(),
            topY = (stdTaskbarDividerBounds.top.value * density).roundToInt(),
            expectedArgb = stdLook.headerDividerColor.toArgb(),
            maxScanPx = (6f * density).roundToInt(),
        )
        assertEquals(
            "Standard Swiss Grid DesktopMenuBar hairline must render at 1.dp",
            (1f * density).roundToInt(),
            stdMenuRulePx,
        )
        assertEquals(
            "Standard Swiss Grid DesktopTaskbar hairline must render at 1.dp",
            (1f * density).roundToInt(),
            stdTaskbarRulePx,
        )

        // Open File dropdown and verify standard separator uses 1.dp default ThemedHorizontalDivider (not 0.5.dp SUBTLE)
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val stdSepBounds = composeRule.onNodeWithTag("desktop_menu_separator_file_sep_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard dropdown separator must render at 1.dp (not 0.5.dp SUBTLE), got ${stdSepBounds.height}",
            abs(stdSepBounds.height.value - 1f) <= 0.25f,
        )

        // High Contrast mode: still no 4-sided border, 2.dp single-edge viewport hairlines & 2.dp dropdown separator
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcLook = requireNotNull(capturedLook)
        assertEquals(2.dp, hcLook.controlBorderWidth)
        val hcMenuDividerBounds = composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val hcTaskbarDividerBounds = composeRule.onNodeWithTag("desktop_taskbar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(2f, hcMenuDividerBounds.height.value, 0.25f)
        assertEquals(2f, hcTaskbarDividerBounds.height.value, 0.25f)

        val hcSepBounds = composeRule.onNodeWithTag("desktop_menu_separator_file_sep_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High Contrast dropdown separator must scale to 2.dp, got ${hcSepBounds.height}",
            abs(hcSepBounds.height.value - 2f) <= 0.25f,
        )

        val hcBitmap = captureViewBitmap(requireNotNull(rootView))
        val hcMenuRulePx = measureBottomRuleHeightPx(
            bitmap = hcBitmap,
            sampleX = ((hcMenuDividerBounds.left.value + hcMenuDividerBounds.right.value) * 0.5f * density).roundToInt(),
            bottomY = (hcMenuDividerBounds.bottom.value * density).roundToInt(),
            expectedArgb = hcLook.headerDividerColor.toArgb(),
            maxScanPx = (6f * density).roundToInt(),
        )
        val hcTaskbarRulePx = measureTopRuleHeightPx(
            bitmap = hcBitmap,
            sampleX = ((hcTaskbarDividerBounds.left.value + hcTaskbarDividerBounds.right.value) * 0.5f * density).roundToInt(),
            topY = (hcTaskbarDividerBounds.top.value * density).roundToInt(),
            expectedArgb = hcLook.headerDividerColor.toArgb(),
            maxScanPx = (6f * density).roundToInt(),
        )
        assertEquals(
            "High Contrast Swiss Grid DesktopMenuBar hairline must render at 2.dp",
            (2f * density).roundToInt(),
            hcMenuRulePx,
        )
        assertEquals(
            "High Contrast Swiss Grid DesktopTaskbar hairline must render at 2.dp",
            (2f * density).roundToInt(),
            hcTaskbarRulePx,
        )
    }

    private fun captureViewBitmap(view: View): Bitmap {
        val bitmap = createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        return bitmap
    }

    private fun measureTopRuleHeightPx(
        bitmap: Bitmap,
        sampleX: Int,
        topY: Int,
        expectedArgb: Int,
        maxScanPx: Int,
    ): Int {
        val clampedX = sampleX.coerceIn(0, bitmap.width - 1)
        val startY = topY.coerceIn(0, bitmap.height - 1)
        var count = 0
        for (offset in 0 until maxScanPx) {
            val y = startY + offset
            if (y >= bitmap.height) break
            if (colorsClose(bitmap.getPixel(clampedX, y), expectedArgb)) {
                count++
            } else if (count > 0) {
                break
            }
        }
        return count
    }

    private fun measureBottomRuleHeightPx(
        bitmap: Bitmap,
        sampleX: Int,
        bottomY: Int,
        expectedArgb: Int,
        maxScanPx: Int,
    ): Int {
        val clampedX = sampleX.coerceIn(0, bitmap.width - 1)
        val startY = (bottomY - 1).coerceIn(0, bitmap.height - 1)
        var count = 0
        for (offset in 0 until maxScanPx) {
            val y = startY - offset
            if (y < 0) break
            if (colorsClose(bitmap.getPixel(clampedX, y), expectedArgb)) {
                count++
            } else if (count > 0) {
                break
            }
        }
        return count
    }

    private fun colorsClose(argb1: Int, argb2: Int, tolerance: Int = 24): Boolean {
        val r = abs(((argb1 shr 16) and 0xFF) - ((argb2 shr 16) and 0xFF))
        val g = abs(((argb1 shr 8) and 0xFF) - ((argb2 shr 8) and 0xFF))
        val b = abs((argb1 and 0xFF) - (argb2 and 0xFF))
        return r <= tolerance && g <= tolerance && b <= tolerance
    }
}
