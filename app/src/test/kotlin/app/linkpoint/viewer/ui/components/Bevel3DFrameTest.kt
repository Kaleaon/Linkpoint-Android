package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Bevel3DFrameTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun winampClassicDarkDefaultsProvideBalancedMetallicContrastAndTonalSteps() {
        val palette = Palettes.byKey("winamp_classic")
        val cs = buildLinkpointColorScheme(palette)
        val lp = buildLinkpointExtraColors(palette)
        assertTrue("Expected winamp_classic to be a dark theme", !lp.isLight)

        val resolved = resolveBevel3DColors(
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
            surfaceBright = cs.surfaceBright,
            scrim = cs.scrim,
        )

        val surfaces = listOf(
            "bg" to cs.background,
            "surf" to cs.surface,
            "surf2" to cs.surfaceContainerHighest,
        )

        for ((name, surface) in surfaces) {
            val outerLight = resolved.outerLight.compositeOver(surface)
            val innerLight = resolved.innerLight.compositeOver(surface)
            val innerDark = resolved.innerDark.compositeOver(surface)
            val outerDark = resolved.outerDark.compositeOver(surface)

            val lumOuterLight = ColorContrast.relativeLuminance(outerLight)
            val lumInnerLight = ColorContrast.relativeLuminance(innerLight)
            val lumSurface = ColorContrast.relativeLuminance(surface)
            val lumInnerDark = ColorContrast.relativeLuminance(innerDark)
            val lumOuterDark = ColorContrast.relativeLuminance(outerDark)

            assertTrue(
                "Expected strict 5-step tonal ordering on $name: " +
                    "outerLight=$lumOuterLight > innerLight=$lumInnerLight > surface=$lumSurface > " +
                    "innerDark=$lumInnerDark > outerDark=$lumOuterDark",
                lumOuterLight > lumInnerLight &&
                    lumInnerLight > lumSurface &&
                    lumSurface > lumInnerDark &&
                    lumInnerDark > lumOuterDark,
            )

            val highlightContrast = ColorContrast.contrastRatio(outerLight, surface)
            assertTrue(
                "Expected restrained metallic highlight contrast on $name (2.0..4.5), got $highlightContrast",
                highlightContrast in 2.0..4.5,
            )

            val lightToDarkContrast = ColorContrast.contrastRatio(outerLight, outerDark)
            assertTrue(
                "Expected balanced highlight-to-shadow separation on $name (3.0..5.5), got $lightToDarkContrast",
                lightToDarkContrast in 3.0..5.5,
            )

            val oldOuterDark = cs.scrim.copy(alpha = 0.58f).compositeOver(surface)
            val oldInnerDark = cs.scrim.copy(alpha = 0.28f).compositeOver(surface)
            assertTrue(
                "Expected dark-mode outerDark to be deeper than legacy 0.58 scrim on $name",
                lumOuterDark < ColorContrast.relativeLuminance(oldOuterDark),
            )
            assertTrue(
                "Expected dark-mode innerDark to be deeper than legacy 0.28 scrim on $name",
                lumInnerDark < ColorContrast.relativeLuminance(oldInnerDark),
            )
        }
    }

    @Test
    fun retroOsLightThemePreservesLegacySpecularAndScrimDefaults() {
        val palette = Palettes.byKey("retro_os")
        val cs = buildLinkpointColorScheme(palette)
        val lp = buildLinkpointExtraColors(palette)
        assertTrue("Expected retro_os to be a light theme", lp.isLight)

        val resolved = resolveBevel3DColors(
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
            surfaceBright = cs.surfaceBright,
            scrim = cs.scrim,
        )

        assertEquals(lp.specularHighlight.copy(alpha = 0.72f), resolved.outerLight)
        assertEquals(cs.scrim.copy(alpha = 0.58f), resolved.outerDark)
        assertEquals(lp.specularHighlight.copy(alpha = 0.34f), resolved.innerLight)
        assertEquals(cs.scrim.copy(alpha = 0.28f), resolved.innerDark)
    }

    @Test
    fun explicitCallerOverridesTakePrecedenceInDarkAndLightModes() {
        val customLight = Color(0xFF11AA22)
        val customDark = Color(0xFF223344)
        val customInnerLight = Color(0xFF55BB66)
        val customInnerDark = Color(0xFF334455)

        for (key in listOf("winamp_classic", "retro_os")) {
            val palette = Palettes.byKey(key)
            val cs = buildLinkpointColorScheme(palette)
            val lp = buildLinkpointExtraColors(palette)

            val resolved = resolveBevel3DColors(
                isLight = lp.isLight,
                specularHighlight = lp.specularHighlight,
                surfaceBright = cs.surfaceBright,
                scrim = cs.scrim,
                lightEdge = customLight,
                darkEdge = customDark,
                innerLight = customInnerLight,
                innerDark = customInnerDark,
            )

            assertEquals("outerLight override failed on $key", customLight, resolved.outerLight)
            assertEquals("outerDark override failed on $key", customDark, resolved.outerDark)
            assertEquals("innerLight override failed on $key", customInnerLight, resolved.innerLight)
            assertEquals("innerDark override failed on $key", customInnerDark, resolved.innerDark)
        }
    }

    @Test
    fun miteredCornersHaveClean45DegreeJoinsAndNoDoubleBlendedCornerDots() {
        val bg = Color(0xFF202020)
        val translucentLight = Color.White.copy(alpha = 0.5f)
        val opaqueDark = Color(0xFF0044FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic")) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(bg)
                            .bevel3DFrame(
                                sunken = false,
                                lightEdge = translucentLight,
                                darkEdge = opaqueDark,
                                doubleBevel = false,
                                strokeWidth = 6.dp,
                            )
                            .testTag("mitered_bevel"),
                    )
                }
            }
        }

        val bitmap = captureNodeBitmap(rootView, "mitered_bevel")
        val expectedLight = translucentLight.compositeOver(bg)

        // Top-left corner pixel (1, 1) must not double-blend compared to mid-top (24, 1) and mid-left (1, 24).
        val midTop = bitmap.pixelColor(24, 1)
        val midLeft = bitmap.pixelColor(1, 24)
        val topLeftCorner = bitmap.pixelColor(1, 1)
        assertColorClose("mid-top matches translucent light composite", expectedLight, midTop)
        assertColorClose("mid-left matches translucent light composite", expectedLight, midLeft)
        assertColorClose("top-left corner has no double-blended dot", midTop, topLeftCorner)

        // Top-right corner 45-degree miter join: (44, 1) is above diagonal (top edge), (46, 4) is below (right edge).
        assertColorClose("top-right above diagonal uses top edge", expectedLight, bitmap.pixelColor(44, 1))
        assertColorClose("top-right below diagonal uses right edge", opaqueDark, bitmap.pixelColor(46, 4))

        // Bottom-left corner 45-degree miter join: (1, 43) is above diagonal (left edge), (4, 46) is below (bottom edge).
        assertColorClose("bottom-left above diagonal uses left edge", expectedLight, bitmap.pixelColor(1, 43))
        assertColorClose("bottom-left below diagonal uses bottom edge", opaqueDark, bitmap.pixelColor(4, 46))
    }

    @Test
    fun doubleBevelInnerRingIsFlushWithZeroBackgroundGap() {
        val bg = Color(0xFF1A1F29)
        val outerLight = Color(0xFFDD4444)
        val innerLight = Color(0xFF44DD44)
        val innerDark = Color(0xFF4444DD)
        val outerDark = Color(0xFFDDDD44)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic")) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(bg)
                            .bevel3DFrame(
                                sunken = false,
                                lightEdge = outerLight,
                                darkEdge = outerDark,
                                innerLight = innerLight,
                                innerDark = innerDark,
                                doubleBevel = true,
                                strokeWidth = 4.dp,
                            )
                            .testTag("flush_double_bevel"),
                    )
                }
            }
        }

        val bitmap = captureNodeBitmap(rootView, "flush_double_bevel")
        // Top scanline along x = 32: y=0..3 outerLight, y=4..7 innerLight (flush, no bg gap), y=8..55 bg
        for (y in 0..3) {
            assertColorClose("outer top ring at y=$y", outerLight, bitmap.pixelColor(32, y))
        }
        for (y in 4..7) {
            assertColorClose("flush inner top ring at y=$y", innerLight, bitmap.pixelColor(32, y))
        }
        assertColorClose("interior background at y=10", bg, bitmap.pixelColor(32, 10))

        // Bottom scanline along x = 32: y=56..59 innerDark (flush), y=60..63 outerDark
        for (y in 56..59) {
            assertColorClose("flush inner bottom ring at y=$y", innerDark, bitmap.pixelColor(32, y))
        }
        for (y in 60..63) {
            assertColorClose("outer bottom ring at y=$y", outerDark, bitmap.pixelColor(32, y))
        }
    }

    @Test
    fun convenienceOverloadHonorsThicknessWithoutSilentCapOrImplicitDoubleBevel() {
        val bg = Color(0xFF1A1F29)
        val palette = Palettes.byKey("winamp_classic")
        val cs = buildLinkpointColorScheme(palette)
        val lp = buildLinkpointExtraColors(palette)
        val expectedResolved = resolveBevel3DColors(
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
            surfaceBright = cs.surfaceBright,
            scrim = cs.scrim,
        )
        val expectedOuterLight = expectedResolved.outerLight.compositeOver(bg)
        val expectedInnerLight = expectedResolved.innerLight.compositeOver(bg)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette) {
                    Row {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(bg)
                                .bevel3DFrame(raised = true, thickness = 4.dp)
                                .testTag("single_4dp"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(bg)
                                .bevel3DFrame(raised = true, thickness = 4.dp, doubleBevel = true)
                                .testTag("double_4dp"),
                        )
                    }
                }
            }
        }

        val singleBitmap = captureNodeBitmap(rootView, "single_4dp")
        // Thickness 4.dp must not be silently capped at 1.5.dp: y = 3 is still outerLight.
        assertColorClose("single 4dp top edge at y=3", expectedOuterLight, singleBitmap.pixelColor(32, 3))
        // Must not implicitly enable doubleBevel: y = 5 is interior background.
        assertColorClose("single 4dp has no implicit inner ring at y=5", bg, singleBitmap.pixelColor(32, 5))

        val doubleBitmap = captureNodeBitmap(rootView, "double_4dp")
        assertColorClose("double 4dp outer edge at y=2", expectedOuterLight, doubleBitmap.pixelColor(32, 2))
        assertColorClose("double 4dp explicit inner ring at y=5", expectedInnerLight, doubleBitmap.pixelColor(32, 5))
        assertColorClose("double 4dp interior background at y=10", bg, doubleBitmap.pixelColor(32, 10))
    }

    @Test
    fun renderedWinampClassicAndRetroOsBevelsMatchExpectedPolarityAndContrast() {
        val winamp = Palettes.byKey("winamp_classic")
        val winampCs = buildLinkpointColorScheme(winamp)
        val retro = Palettes.byKey("retro_os")
        val retroCs = buildLinkpointColorScheme(retro)
        val retroLp = buildLinkpointExtraColors(retro)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Row {
                    LinkpointTheme(palette = winamp) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(winampCs.surface)
                                .bevel3DFrame(sunken = false, doubleBevel = true, strokeWidth = 4.dp)
                                .testTag("winamp_raised"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(winampCs.surface)
                                .bevel3DFrame(sunken = true, doubleBevel = true, strokeWidth = 4.dp)
                                .testTag("winamp_sunken"),
                        )
                    }
                    LinkpointTheme(palette = retro) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(retroCs.surface)
                                .bevel3DFrame(sunken = false, doubleBevel = true, strokeWidth = 4.dp)
                                .testTag("retro_raised"),
                        )
                    }
                }
            }
        }

        val raisedBitmap = captureNodeBitmap(rootView, "winamp_raised")
        val sunkenBitmap = captureNodeBitmap(rootView, "winamp_sunken")
        // Raised: top outer > top inner > center > bottom inner > bottom outer
        assertTrue(
            ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 1)) >
                ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 5)),
        )
        assertTrue(
            ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 5)) >
                ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 32)),
        )
        assertTrue(
            ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 32)) >
                ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 58)),
        )
        assertTrue(
            ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 58)) >
                ColorContrast.relativeLuminance(raisedBitmap.pixelColor(32, 62)),
        )
        // Sunken inverts top and bottom
        assertColorClose("sunken top matches raised bottom", raisedBitmap.pixelColor(32, 62), sunkenBitmap.pixelColor(32, 1))
        assertColorClose("sunken bottom matches raised top", raisedBitmap.pixelColor(32, 1), sunkenBitmap.pixelColor(32, 62))

        // Retro OS light theme keeps exact legacy highlight & scrim composite colors
        val retroBitmap = captureNodeBitmap(rootView, "retro_raised")
        assertColorClose(
            "retro_os outer light",
            retroLp.specularHighlight.copy(alpha = 0.72f).compositeOver(retroCs.surface),
            retroBitmap.pixelColor(32, 1),
        )
        assertColorClose(
            "retro_os outer dark",
            retroCs.scrim.copy(alpha = 0.58f).compositeOver(retroCs.surface),
            retroBitmap.pixelColor(32, 62),
        )
    }

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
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

    private fun Bitmap.pixelColor(x: Int, y: Int): Color = Color(getPixel(x, y))

    private fun assertColorClose(
        message: String,
        expected: Color,
        actual: Color,
        tolerance: Float = 0.03f,
    ) {
        val dr = abs(expected.red - actual.red)
        val dg = abs(expected.green - actual.green)
        val db = abs(expected.blue - actual.blue)
        assertTrue(
            "$message: expected=$expected actual=$actual (dr=$dr, dg=$dg, db=$db)",
            dr <= tolerance && dg <= tolerance && db <= tolerance,
        )
    }
}
