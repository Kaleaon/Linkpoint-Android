package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.ui.components.HairlineChipTabTokens
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    private fun captureViewBitmap(view: View): Bitmap {
        val bitmap = createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        return bitmap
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
