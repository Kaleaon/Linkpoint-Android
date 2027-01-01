package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ChipColors
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.icons.filled.Tune
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.ShellChromeState
import app.linkpoint.viewer.ui.SkeuomorphShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun bevel3DFrameHonorsExplicitIsLightSurfaceOverrideAndFallsBackToGlobalThemePolarity() {
        val retro = Palettes.byKey("retro_os")
        val retroCs = buildLinkpointColorScheme(retro, LayoutPacks.WIN95)
        val retroLp = buildLinkpointExtraColors(retro, LayoutPacks.WIN95)
        assertTrue("Expected retro_os to be a light palette", retroLp.isLight)

        val darkContainer = Color(0xFF1C1B1F)
        val expectedDarkBevel = resolveBevel3DColors(
            isLight = false,
            specularHighlight = retroLp.specularHighlight,
            surfaceBright = retroCs.surfaceBright,
            scrim = retroCs.scrim,
        )
        val expectedLightBevel = resolveBevel3DColors(
            isLight = true,
            specularHighlight = retroLp.specularHighlight,
            surfaceBright = retroCs.surfaceBright,
            scrim = retroCs.scrim,
        )
        lateinit var rootView: View
        var darkSurfaceTreatmentMod: Modifier = Modifier
        var lightSurfaceTreatmentMod: Modifier = Modifier
        var unspecifiedSurfaceTreatmentMod: Modifier = Modifier

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = retro, layout = LayoutPacks.WIN95) {
                    val cs = MaterialTheme.colorScheme
                    darkSurfaceTreatmentMod = Modifier.themedSurfaceTreatment(
                        surfaceTreatment = SurfaceTreatment.BEVEL,
                        resolvedContainer = darkContainer,
                        isLight = true,
                        colorScheme = cs,
                        cornerRadius = 0.dp,
                        bevelThickness = 4.dp,
                        glassEnabled = false,
                        useShaderBackdrop = false,
                        isSharpBevel = true,
                    )
                    lightSurfaceTreatmentMod = Modifier.themedSurfaceTreatment(
                        surfaceTreatment = SurfaceTreatment.BEVEL,
                        resolvedContainer = cs.surfaceContainerHigh,
                        isLight = true,
                        colorScheme = cs,
                        cornerRadius = 0.dp,
                        bevelThickness = 4.dp,
                        glassEnabled = false,
                        useShaderBackdrop = false,
                        isSharpBevel = true,
                    )
                    unspecifiedSurfaceTreatmentMod = Modifier.themedSurfaceTreatment(
                        surfaceTreatment = SurfaceTreatment.BEVEL,
                        resolvedContainer = Color.Unspecified,
                        isLight = true,
                        colorScheme = cs,
                        cornerRadius = 0.dp,
                        bevelThickness = 4.dp,
                        glassEnabled = false,
                        useShaderBackdrop = false,
                        isSharpBevel = true,
                    )
                    Row {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(darkContainer)
                                .bevel3DFrame(
                                    sunken = false,
                                    doubleBevel = true,
                                    strokeWidth = 4.dp,
                                    isLightSurface = false,
                                )
                                .testTag("bevel_explicit_dark_on_light_theme"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(darkContainer)
                                .bevel3DFrame(
                                    sunken = false,
                                    doubleBevel = true,
                                    strokeWidth = 4.dp,
                                )
                                .testTag("bevel_default_fallback_on_light_theme"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(darkContainer)
                                .then(darkSurfaceTreatmentMod)
                                .testTag("bevel_surface_treatment_dark_container"),
                        )
                    }
                }
            }
        }

        // Explicit isLightSurface = false uses dark-mode bevel alphas on a dark container under a light theme
        val explicitDarkBitmap = captureNodeBitmap(rootView, "bevel_explicit_dark_on_light_theme")
        assertColorClose(
            "isLightSurface = false outerLight uses dark-mode bevel formula",
            expectedDarkBevel.outerLight.compositeOver(darkContainer),
            explicitDarkBitmap.pixelColor(32, 1),
        )
        assertColorClose(
            "isLightSurface = false outerDark uses dark-mode 0.92f scrim",
            expectedDarkBevel.outerDark.compositeOver(darkContainer),
            explicitDarkBitmap.pixelColor(32, 62),
        )

        // Omitting isLightSurface falls back to global lp.isLight (true on retro_os)
        val defaultFallbackBitmap = captureNodeBitmap(rootView, "bevel_default_fallback_on_light_theme")
        assertColorClose(
            "omitted isLightSurface outerLight falls back to lp.isLight",
            expectedLightBevel.outerLight.compositeOver(darkContainer),
            defaultFallbackBitmap.pixelColor(32, 1),
        )
        assertColorClose(
            "omitted isLightSurface outerDark falls back to lp.isLight 0.58f scrim",
            expectedLightBevel.outerDark.compositeOver(darkContainer),
            defaultFallbackBitmap.pixelColor(32, 62),
        )

        // themedSurfaceTreatment forwards container isLightBackdrop into Bevel3DFrameElement.isLightSurface
        fun extractBevel(mod: Modifier): Bevel3DFrameElement {
            val elements = mutableListOf<Modifier.Element>()
            mod.foldIn(Unit) { _, element -> elements += element }
            return elements.filterIsInstance<Bevel3DFrameElement>().single()
        }
        assertEquals(false, extractBevel(darkSurfaceTreatmentMod).isLightSurface)
        assertEquals(true, extractBevel(lightSurfaceTreatmentMod).isLightSurface)
        assertEquals(true, extractBevel(unspecifiedSurfaceTreatmentMod).isLightSurface)

        val surfaceTreatmentBitmap = captureNodeBitmap(rootView, "bevel_surface_treatment_dark_container")
        assertColorClose(
            "themedSurfaceTreatment dark container renders dark-mode outerLight",
            expectedDarkBevel.outerLight.compositeOver(darkContainer),
            surfaceTreatmentBitmap.pixelColor(32, 1),
        )
        assertColorClose(
            "themedSurfaceTreatment dark container renders dark-mode outerDark",
            expectedDarkBevel.outerDark.compositeOver(darkContainer),
            surfaceTreatmentBitmap.pixelColor(32, 62),
        )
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
            hostSurfaces = bevel3DHostSurfaceEnvelope(cs),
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

    @Test
    fun roundedBevelFollowsCornerArcsWithoutSquareCornerBleedOrDoubleBlend() {
        val outerBackdrop = Color(0xFFFF00FF)
        val surfaceBg = Color(0xFF202020)
        val translucentLight = Color.White.copy(alpha = 0.5f)
        val opaqueDark = Color(0xFF0044FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic"), layout = LayoutPacks.SKEUOMORPH) {
                    Box(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(surfaceBg, RoundedCornerShape(14.dp))
                                .bevel3DFrame(
                                    sunken = false,
                                    lightEdge = translucentLight,
                                    darkEdge = opaqueDark,
                                    doubleBevel = false,
                                    strokeWidth = 4.dp,
                                    cornerRadius = 14.dp,
                                )
                                .testTag("rounded_bevel"),
                        )
                    }
                }
            }
        }

        val bitmap = captureNodeBitmap(rootView, "rounded_bevel")
        val expectedLight = translucentLight.compositeOver(surfaceBg)

        // Outer bounding-box corners must remain untouched backdrop (no square bevel corner bleed).
        assertColorClose("top-left outside arc stays backdrop", outerBackdrop, bitmap.pixelColor(0, 0))
        assertColorClose("top-right outside arc stays backdrop", outerBackdrop, bitmap.pixelColor(63, 0))
        assertColorClose("bottom-left outside arc stays backdrop", outerBackdrop, bitmap.pixelColor(0, 63))
        assertColorClose("bottom-right outside arc stays backdrop", outerBackdrop, bitmap.pixelColor(63, 63))

        // Straight mid-edges and curved 45-degree arc midpoints use the exact bevel colors without double-blending.
        assertColorClose("mid-top highlight", expectedLight, bitmap.pixelColor(32, 1))
        assertColorClose("mid-left highlight", expectedLight, bitmap.pixelColor(1, 32))
        assertColorClose("mid-bottom shadow", opaqueDark, bitmap.pixelColor(32, 62))
        assertColorClose("mid-right shadow", opaqueDark, bitmap.pixelColor(62, 32))
        assertColorClose("top-left rounded arc highlight", expectedLight, bitmap.pixelColor(6, 6))
        assertColorClose("bottom-right rounded arc shadow", opaqueDark, bitmap.pixelColor(57, 57))
        assertColorClose("interior background untouched", surfaceBg, bitmap.pixelColor(32, 32))
    }

    @Test
    fun roundedDoubleBevelClampsRadiiOnSmallControlsAndDrawsFlushInnerRing() {
        val outerBackdrop = Color(0xFFFF00FF)
        val bg = Color(0xFF1A1F29)
        val outerLight = Color(0xFFDD4444)
        val innerLight = Color(0xFF44DD44)
        val innerDark = Color(0xFF4444DD)
        val outerDark = Color(0xFFDDDD44)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic"), layout = LayoutPacks.SKEUOMORPH) {
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(bg, RoundedCornerShape(12.dp))
                                .bevel3DFrame(
                                    sunken = false,
                                    lightEdge = outerLight,
                                    darkEdge = outerDark,
                                    innerLight = innerLight,
                                    innerDark = innerDark,
                                    doubleBevel = true,
                                    strokeWidth = 4.dp,
                                    cornerRadius = 12.dp,
                                )
                                .testTag("rounded_double"),
                        )
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .background(bg, RoundedCornerShape(24.dp))
                                .bevel3DFrame(
                                    sunken = false,
                                    lightEdge = outerLight,
                                    darkEdge = outerDark,
                                    doubleBevel = true,
                                    strokeWidth = 3.dp,
                                    cornerRadius = 24.dp,
                                )
                                .testTag("clamped_small"),
                        )
                    }
                }
            }
        }

        val doubleBitmap = captureNodeBitmap(rootView, "rounded_double")
        assertColorClose("outer corner stays backdrop", outerBackdrop, doubleBitmap.pixelColor(0, 0))
        assertColorClose("outer top ring", outerLight, doubleBitmap.pixelColor(32, 1))
        assertColorClose("flush inner top ring", innerLight, doubleBitmap.pixelColor(32, 5))
        assertColorClose("interior background", bg, doubleBitmap.pixelColor(32, 12))
        assertColorClose("flush inner bottom ring", innerDark, doubleBitmap.pixelColor(32, 58))
        assertColorClose("outer bottom ring", outerDark, doubleBitmap.pixelColor(32, 62))

        val smallBitmap = captureNodeBitmap(rootView, "clamped_small")
        assertColorClose("clamped small outer corner stays backdrop", outerBackdrop, smallBitmap.pixelColor(0, 0))
        assertColorClose("clamped small top center highlight", outerLight, smallBitmap.pixelColor(10, 1))
        assertColorClose("clamped small bottom center shadow", outerDark, smallBitmap.pixelColor(10, 18))
    }

    @Test
    fun asymmetricBottomSheetBevelHasRoundedTopCornersAndSharpBottomCorners() {
        val outerBackdrop = Color(0xFFFF00FF)
        val bg = Color(0xFF1E222A)
        val light = Color(0xFFEEEEAA)
        val dark = Color(0xFF1133AA)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic"), layout = LayoutPacks.SKEUOMORPH) {
                    Box(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(bg, RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomEnd = 0.dp, bottomStart = 0.dp))
                                .bevel3DFrame(
                                    sunken = false,
                                    lightEdge = light,
                                    darkEdge = dark,
                                    doubleBevel = false,
                                    strokeWidth = 4.dp,
                                    cornerRadius = 14.dp,
                                    bottomCornerRadius = 0.dp,
                                )
                                .testTag("asymmetric_sheet"),
                        )
                    }
                }
            }
        }

        val bitmap = captureNodeBitmap(rootView, "asymmetric_sheet")
        // Top corners are rounded: outer corner pixels stay backdrop.
        assertColorClose("top-left outside arc stays backdrop", outerBackdrop, bitmap.pixelColor(0, 0))
        assertColorClose("top-right outside arc stays backdrop", outerBackdrop, bitmap.pixelColor(63, 0))
        assertColorClose("top-left arc highlight", light, bitmap.pixelColor(6, 6))

        // Bottom corners are flat 0.dp: corner pixels are painted with sharp 90-degree bevel edges.
        assertColorClose("bottom-right sharp corner shadow", dark, bitmap.pixelColor(62, 62))
        assertColorClose("bottom-left below 45-degree miter uses shadow", dark, bitmap.pixelColor(3, 62))
        assertColorClose("bottom-left above 45-degree miter uses highlight", light, bitmap.pixelColor(1, 60))
    }

    @Test
    fun dynamicCornerRadiusUpdateInvalidatesAndRedrawsBevel() {
        val outerBackdrop = Color(0xFFFF00FF)
        val bg = Color(0xFF202020)
        val light = Color(0xFFEEEEEE)
        val dark = Color(0xFF112233)
        var radius by mutableStateOf(0.dp)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic")) {
                    Box(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(bg, RoundedCornerShape(radius))
                                .bevel3DFrame(
                                    sunken = false,
                                    lightEdge = light,
                                    darkEdge = dark,
                                    doubleBevel = false,
                                    strokeWidth = 4.dp,
                                    cornerRadius = radius,
                                )
                                .testTag("dynamic_radius_bevel"),
                        )
                    }
                }
            }
        }

        val sharpBitmap = captureNodeBitmap(rootView, "dynamic_radius_bevel")
        assertColorClose("0.dp fast path paints top-left corner", light, sharpBitmap.pixelColor(1, 1))

        composeRule.runOnIdle { radius = 14.dp }
        val roundedBitmap = captureNodeBitmap(rootView, "dynamic_radius_bevel")
        assertColorClose("updated 14.dp radius leaves outer corner backdrop", outerBackdrop, roundedBitmap.pixelColor(0, 0))
        assertColorClose("updated 14.dp radius paints curved arc highlight", light, roundedBitmap.pixelColor(6, 6))
    }

    @Test
    fun themedSurfaceTreatmentAndChromeDecorationPropagateCornerRadiiInBevelBranch() {
        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("retro_os"), layout = LayoutPacks.SKEUOMORPH) {
                    val cs = MaterialTheme.colorScheme
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(cs.surfaceContainer, RoundedCornerShape(14.dp))
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.BEVEL,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = true,
                                    colorScheme = cs,
                                    cornerRadius = 14.dp,
                                    bevelThickness = 3.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = false,
                                )
                                .testTag("surface_treatment_rounded"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(cs.surfaceContainer, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 0.dp, bottomStart = 0.dp))
                                .themedChromeSurfaceDecoration(
                                    pack = LayoutPacks.SKEUOMORPH,
                                    accentColor = cs.primary,
                                    colorScheme = cs,
                                    bottomCornerRadius = 0.dp,
                                )
                                .testTag("chrome_decoration_sheet"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(cs.surfaceContainer)
                                .themedChromeSurfaceDecoration(
                                    pack = LayoutPacks.WIN95,
                                    accentColor = cs.primary,
                                    colorScheme = cs,
                                )
                                .testTag("chrome_decoration_win95"),
                        )
                    }
                }
            }
        }

        val surfaceBitmap = captureNodeBitmap(rootView, "surface_treatment_rounded")
        assertColorClose(
            "themedSurfaceTreatment rounded BEVEL leaves top-left outside arc untouched",
            outerBackdrop,
            surfaceBitmap.pixelColor(0, 0),
        )
        assertColorClose(
            "themedSurfaceTreatment rounded BEVEL leaves bottom-right outside arc untouched",
            outerBackdrop,
            surfaceBitmap.pixelColor(63, 63),
        )

        val sheetBitmap = captureNodeBitmap(rootView, "chrome_decoration_sheet")
        assertColorClose(
            "themedChromeSurfaceDecoration Skeuomorph sheet rounds top-left corner",
            outerBackdrop,
            sheetBitmap.pixelColor(0, 0),
        )
        assertTrue(
            "themedChromeSurfaceDecoration Skeuomorph sheet keeps sharp bottom-right corner",
            sheetBitmap.pixelColor(62, 62) != outerBackdrop,
        )

        val win95Bitmap = captureNodeBitmap(rootView, "chrome_decoration_win95")
        assertTrue(
            "themedChromeSurfaceDecoration Win95 keeps 0.dp sharp top-left corner",
            win95Bitmap.pixelColor(1, 1) != outerBackdrop,
        )
    }

    @Test
    fun themedSurfaceTreatmentForwardsAsymmetricCornerRadiiToRoundedTactileBevel() {
        val outerBackdrop = Color(0xFFFF00FF)
        val asymmetricRadii = SurfaceCornerRadii(
            topStart = 18.dp,
            topEnd = 0.dp,
            bottomEnd = 18.dp,
            bottomStart = 0.dp,
        )
        val asymmetricShape = RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 0.dp,
            bottomEnd = 18.dp,
            bottomStart = 0.dp,
        )
        lateinit var rootView: View
        var capturedModifier: Modifier = Modifier

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("retro_os"), layout = LayoutPacks.SKEUOMORPH) {
                    val cs = MaterialTheme.colorScheme
                    capturedModifier = Modifier.themedSurfaceTreatment(
                        surfaceTreatment = SurfaceTreatment.BEVEL,
                        resolvedContainer = cs.surfaceContainer,
                        isLight = true,
                        colorScheme = cs,
                        cornerRadius = 18.dp,
                        bottomCornerRadius = 18.dp,
                        bevelThickness = 3.dp,
                        glassEnabled = true,
                        useShaderBackdrop = false,
                        cornerRadii = asymmetricRadii,
                    )
                    Box(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(cs.surfaceContainer, asymmetricShape)
                                .then(capturedModifier)
                                .testTag("surface_treatment_asymmetric"),
                        )
                    }
                }
            }
        }

        val elements = mutableListOf<Modifier.Element>()
        capturedModifier.foldIn(Unit) { _, element -> elements += element }
        val bevel = elements.filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals("themedSurfaceTreatment must forward asymmetric cornerRadii", asymmetricRadii, bevel.cornerRadii)

        val bitmap = captureNodeBitmap(rootView, "surface_treatment_asymmetric")
        assertColorClose(
            "Asymmetric BEVEL top-left (18.dp) leaves outer backdrop untouched",
            outerBackdrop,
            bitmap.pixelColor(0, 0),
        )
        assertColorClose(
            "Asymmetric BEVEL bottom-right (18.dp) leaves outer backdrop untouched",
            outerBackdrop,
            bitmap.pixelColor(63, 63),
        )
        assertTrue(
            "Asymmetric BEVEL top-right (0.dp) stays sharp",
            bitmap.pixelColor(62, 1) != outerBackdrop,
        )
        assertTrue(
            "Asymmetric BEVEL bottom-left (0.dp) stays sharp",
            bitmap.pixelColor(1, 62) != outerBackdrop,
        )
    }

    @Test
    fun skeuomorphDropdownSurfaceTreatmentUsesPanelLargeRadiusAsymmetricRadiiAndRectangleFallback() {
        var panelModifier: Modifier = Modifier
        var asymmetricModifier: Modifier = Modifier
        var rectangleModifier: Modifier = Modifier
        val asymmetricShape = RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 18.dp,
            bottomEnd = 0.dp,
            bottomStart = 0.dp,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("retro_os"), layout = LayoutPacks.SKEUOMORPH) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val defaultStyle = resolveThemedDropdownContainerStyle(look)
                val (style, surfacePolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    containerColor = defaultStyle.containerColor,
                    tonalElevation = 0.dp,
                    shadowElevation = defaultStyle.shadowElevation,
                    border = null,
                    useDefaultBorder = true,
                )
                panelModifier = Modifier.themedDropdownSurfaceTreatment(
                    style = style,
                    containerColor = defaultStyle.containerColor,
                    surfacePolicy = surfacePolicy,
                    shape = look.panelShape,
                )
                asymmetricModifier = Modifier.themedDropdownSurfaceTreatment(
                    style = style,
                    containerColor = defaultStyle.containerColor,
                    surfacePolicy = surfacePolicy,
                    shape = asymmetricShape,
                )
                rectangleModifier = Modifier.themedDropdownSurfaceTreatment(
                    style = style,
                    containerColor = defaultStyle.containerColor,
                    surfacePolicy = surfacePolicy,
                    shape = RectangleShape,
                )
            }
        }

        composeRule.waitForIdle()

        fun Modifier.extractBevel(): RoundedTactileBevelElement {
            val elements = mutableListOf<Modifier.Element>()
            foldIn(Unit) { _, element -> elements += element }
            return elements.filterIsInstance<RoundedTactileBevelElement>().single()
        }

        val panelBevel = panelModifier.extractBevel()
        assertEquals("Skeuomorph dropdown must match 18.dp layout.cornerLarge panelShape", 18.dp, panelBevel.cornerRadius)
        assertEquals("Skeuomorph dropdown bottomCornerRadius must match 18.dp", 18.dp, panelBevel.bottomCornerRadius)
        assertNull("Symmetric panelShape should not produce asymmetric cornerRadii", panelBevel.cornerRadii)
        assertFalse("Bordered Skeuomorph dropdown must not draw a duplicate bevel rim", panelBevel.drawRim)

        val asymmetricBevel = asymmetricModifier.extractBevel()
        assertEquals(18.dp, asymmetricBevel.cornerRadius)
        assertEquals(0.dp, asymmetricBevel.bottomCornerRadius)
        assertEquals(
            SurfaceCornerRadii(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            asymmetricBevel.cornerRadii,
        )

        val rectangleBevel = rectangleModifier.extractBevel()
        assertEquals("RectangleShape dropdown must fall back to 0.dp cornerRadius", 0.dp, rectangleBevel.cornerRadius)
        assertEquals("RectangleShape dropdown must fall back to 0.dp bottomCornerRadius", 0.dp, rectangleBevel.bottomCornerRadius)
        assertNull(rectangleBevel.cornerRadii)
    }

    @Test
    fun skeuomorphShellWideRailAndCompactDockTabsRenderRoundedBevelsInsideNavShape() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var wideMode by mutableStateOf(true)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("retro_os"), layout = LayoutPacks.SKEUOMORPH) {
                val state = ShellChromeState(
                    title = "Local Chat",
                    subtitle = "Welcome Island · 128,128",
                    balance = "L$1,250",
                    isWide = wideMode,
                    snack = SnackbarHostState(),
                    host = host,
                    destinationBadges = mapOf(NavDestination.CHAT to 2),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.CHAT,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                SkeuomorphShell(state = state) {
                    Box(modifier = Modifier.size(16.dp))
                }
            }
        }

        // Wide rail mode: both active (CHAT) and inactive (WORLD) tabs render inside shell_skeuomorph_rail.
        val _ = composeRule.onNodeWithTag("shell_skeuomorph_rail").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_world").assertIsDisplayed()
        val wideActiveBitmap = captureNodeBitmap(rootView, "nav_tab_chat")
        val wideInactiveBitmap = captureNodeBitmap(rootView, "nav_tab_world")
        assertTrue("Wide active tab bitmap must be non-empty", wideActiveBitmap.width > 16 && wideActiveBitmap.height > 16)
        assertTrue("Wide inactive tab bitmap must be non-empty", wideInactiveBitmap.width > 16 && wideInactiveBitmap.height > 16)

        // Compact dock mode: both active (CHAT) and inactive (WORLD) tabs render inside shell_skeuomorph_dock.
        composeRule.runOnIdle { wideMode = false }
        val _ = composeRule.onNodeWithTag("shell_skeuomorph_dock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_world").assertIsDisplayed()
        val compactActiveBitmap = captureNodeBitmap(rootView, "nav_tab_chat")
        val compactInactiveBitmap = captureNodeBitmap(rootView, "nav_tab_world")
        assertTrue("Compact active tab bitmap must be non-empty", compactActiveBitmap.width > 16 && compactActiveBitmap.height > 16)
        assertTrue("Compact inactive tab bitmap must be non-empty", compactInactiveBitmap.width > 16 && compactInactiveBitmap.height > 16)
    }

    @Test
    fun themedHudSurfaceAndToolPanelRenderSinglePass2DpBevelInWin95() {
        val palette = Palettes.byKey("retro_os")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val expectedBevel = resolveBevel3DColors(
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
            surfaceBright = cs.surfaceBright,
            scrim = cs.scrim,
        )
        var capturedPanelSurface = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.WIN95) {
                    capturedPanelSurface = LocalLinkpointLook.current.panelSurface
                    Row {
                        ThemedHudSurface(
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("win95_hud_surface_single_bevel"),
                        ) {
                            Box(modifier = Modifier.size(64.dp))
                        }
                        ThemedToolPanel(
                            title = "Panel",
                            modifier = Modifier
                                .size(160.dp, 88.dp)
                                .testTag("win95_tool_panel_single_bevel"),
                        ) {
                            Box(modifier = Modifier.size(40.dp))
                        }
                    }
                }
            }
        }

        val expectedOuterLight = expectedBevel.outerLight.compositeOver(capturedPanelSurface)
        val expectedOuterDark = expectedBevel.outerDark.compositeOver(capturedPanelSurface)
        val expectedInnerDark = expectedBevel.innerDark.compositeOver(capturedPanelSurface)
        val doubleBlendedDark = expectedBevel.outerDark.compositeOver(expectedOuterDark)

        // ThemedHudSurface: canonical Win95 2dp double bevel (single-pass outer edges, interior surface at y = 4).
        val hudBitmap = captureNodeBitmap(rootView, "win95_hud_surface_single_bevel")
        assertColorClose("ThemedHudSurface top outer edge y=0 is single-pass highlight", expectedOuterLight, hudBitmap.pixelColor(32, 0))
        assertColorClose("ThemedHudSurface top outer edge y=1 is single-pass highlight", expectedOuterLight, hudBitmap.pixelColor(32, 1))
        assertColorClose("ThemedHudSurface interior starts cleanly at y=4 after 2dp double bevel", capturedPanelSurface, hudBitmap.pixelColor(32, 4))
        assertColorClose("ThemedHudSurface bottom outer edge y=62 is single-pass shadow", expectedOuterDark, hudBitmap.pixelColor(32, 62))
        assertColorClose("ThemedHudSurface bottom outer edge y=63 is single-pass shadow", expectedOuterDark, hudBitmap.pixelColor(32, 63))
        assertTrue(
            "ThemedHudSurface bottom edge must not be double-blended",
            abs(hudBitmap.pixelColor(32, 63).red - doubleBlendedDark.red) > 0.10f,
        )

        // ThemedToolPanel: canonical Win95 2dp double bevel (single-pass outer shadow at h-1..h-2, inner shadow at h-3..h-4, clean panelSurface at h-5).
        val panelBitmap = captureNodeBitmap(rootView, "win95_tool_panel_single_bevel")
        val midX = panelBitmap.width / 2
        val h = panelBitmap.height
        assertColorClose("ThemedToolPanel bottom outer edge h-1 is single-pass shadow", expectedOuterDark, panelBitmap.pixelColor(midX, h - 1))
        assertColorClose("ThemedToolPanel bottom outer edge h-2 is single-pass shadow", expectedOuterDark, panelBitmap.pixelColor(midX, h - 2))
        assertTrue(
            "ThemedToolPanel bottom edge must not be double-blended",
            abs(panelBitmap.pixelColor(midX, h - 1).red - doubleBlendedDark.red) > 0.03f,
        )
        assertColorClose(
            "ThemedToolPanel inner bevel shadow at h-3 matches canonical Win95 innerDark",
            expectedInnerDark,
            panelBitmap.pixelColor(midX, h - 3),
        )
        assertColorClose(
            "ThemedToolPanel interior above 2dp double bevel is clean panelSurface",
            capturedPanelSurface,
            panelBitmap.pixelColor(midX, h - 5),
        )
    }

    @Test
    fun retroBevelControlsPaintFlushBackgroundFillInsideBevelForWinampAndWin95() {
        val backdrop = Color(0xFF3A004D)
        val cases = listOf(
            "winamp" to (Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP),
            "win95" to (Palettes.ALL.first() to LayoutPacks.WIN95),
        )
        var activeCase by mutableStateOf(cases.first())
        var rootViewRef: View? = null
        var capturedPrimaryContainer = Color.Unspecified
        var capturedDisabledPrimaryContainer = Color.Unspecified
        var capturedChipActive = Color.Unspecified
        var capturedChipInactive = Color.Unspecified
        var capturedChipDisabled = Color.Unspecified
        var capturedTonalIconColors: IconButtonColors? = null
        var capturedRetroFilterColors: SelectableChipColors? = null
        var expectedRetroFilterColors: SelectableChipColors? = null
        var capturedRetroAssistColors: ChipColors? = null

        composeRule.setContent {
            val (_, pair) = activeCase
            val (palette, pack) = pair
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = palette,
                    layout = pack,
                ) {
                    rootViewRef = LocalView.current
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val stateTokens = ThemedControlStateTokens.resolve(look, cs)
                    capturedPrimaryContainer = look.primaryButtonContainer
                    capturedDisabledPrimaryContainer = stateTokens.buttonPrimaryDisabledContainerColor
                    capturedChipActive = look.chipActiveContainer
                    capturedChipInactive = look.chipInactiveContainer
                    capturedChipDisabled = stateTokens.chipDisabledContainerColor
                    capturedTonalIconColors = resolveThemedFilledTonalIconButtonColors(look, cs, stateTokens)
                    capturedRetroFilterColors = resolveThemedFilterChipColors(
                        selected = true,
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                        useRetroBevelContainer = true,
                    )
                    expectedRetroFilterColors = FilterChipDefaults.filterChipColors(
                        containerColor = Color.Transparent,
                        labelColor = look.chipInactiveContent,
                        iconColor = look.chipInactiveContent,
                        disabledContainerColor = Color.Transparent,
                        disabledLabelColor = stateTokens.chipDisabledSelectedContentColor,
                        disabledLeadingIconColor = stateTokens.chipDisabledSelectedContentColor,
                        disabledTrailingIconColor = stateTokens.chipDisabledSelectedContentColor,
                        selectedContainerColor = Color.Transparent,
                        disabledSelectedContainerColor = Color.Transparent,
                        selectedLabelColor = look.chipActiveContent,
                        selectedLeadingIconColor = look.chipActiveContent,
                    )
                    capturedRetroAssistColors = resolveThemedAssistChipColors(
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                        useRetroBevelContainer = true,
                    )

                    Column(
                        modifier = Modifier
                            .background(backdrop)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.PRIMARY,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_btn_primary"),
                            ) { Text("Apply") }
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.PRIMARY,
                                enabled = false,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_btn_primary_disabled"),
                            ) { Text("Off") }
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.OUTLINED,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_btn_outlined"),
                            ) { Text("Cancel") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemedChip(
                                onClick = {},
                                label = { Text("EQ On") },
                                selected = true,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_chip_selected"),
                            )
                            ThemedChip(
                                onClick = {},
                                label = { Text("Shuffle") },
                                selected = false,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_chip_unselected"),
                            )
                            ThemedChip(
                                onClick = {},
                                label = { Text("Locked") },
                                selected = false,
                                enabled = false,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_chip_disabled"),
                            )
                            ThemedChip(
                                onClick = {},
                                label = { Text("Reset") },
                                selected = null,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_chip_assist"),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemedFilledTonalIconButton(
                                onClick = {},
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_tonal_icon_enabled"),
                            ) { Icon(Icons.Filled.Tune, contentDescription = "EQ") }
                            ThemedFilledTonalIconButton(
                                onClick = {},
                                enabled = false,
                                playInteractionSound = false,
                                modifier = Modifier.testTag("retro_tonal_icon_disabled"),
                            ) { Icon(Icons.Filled.Tune, contentDescription = "EQ Off") }
                        }
                    }
                }
            }
        }

        for (entry in cases) {
            activeCase = entry
            val (label, pair) = entry
            val pack = pair.second
            composeRule.waitForIdle()
            val rootView = requireNotNull(rootViewRef)
            val isWin95 = pack == LayoutPacks.WIN95
            val buttonInset = if (isWin95) 4 else 2
            val chipInset = if (isWin95) 5 else 2
            val tonalIconInset = if (isWin95) 4 else 2

            val retroFilterColors = requireNotNull(capturedRetroFilterColors)
            assertEquals(
                "$label FilterChip colors must use transparent containers when retro bevel paints the outer fill",
                requireNotNull(expectedRetroFilterColors),
                retroFilterColors,
            )
            val retroAssistColors = requireNotNull(capturedRetroAssistColors)
            assertEquals("$label AssistChip containerColor must be transparent", Color.Transparent, retroAssistColors.containerColor)
            assertEquals("$label AssistChip disabledContainerColor must be transparent", Color.Transparent, retroAssistColors.disabledContainerColor)

            // Primary enabled button: flush fill right inside top/bottom bevel (no 4dp gap)
            val primaryBtn = captureTouchBoundsBitmap(rootView, "retro_btn_primary")
            assertTrue("$label primary button height (${primaryBtn.height}px) >= 48px", primaryBtn.height >= 48)
            val expectedPrimary = capturedPrimaryContainer.compositeOver(backdrop)
            assertColorClose("$label primary button top inner strip is flush", expectedPrimary, primaryBtn.pixelColor(primaryBtn.width / 2, buttonInset))
            assertColorClose(
                "$label primary button bottom inner strip is flush",
                expectedPrimary,
                primaryBtn.pixelColor(primaryBtn.width / 2, primaryBtn.height - 1 - buttonInset),
            )

            // Primary disabled button: flush disabled fill right inside top/bottom bevel
            val disabledBtn = captureTouchBoundsBitmap(rootView, "retro_btn_primary_disabled")
            assertTrue("$label disabled button height (${disabledBtn.height}px) >= 48px", disabledBtn.height >= 48)
            val expectedDisabledBtn = capturedDisabledPrimaryContainer.compositeOver(backdrop)
            assertColorClose("$label disabled button top inner strip is flush", expectedDisabledBtn, disabledBtn.pixelColor(disabledBtn.width / 2, buttonInset))
            assertColorClose(
                "$label disabled button bottom inner strip is flush",
                expectedDisabledBtn,
                disabledBtn.pixelColor(disabledBtn.width / 2, disabledBtn.height - 1 - buttonInset),
            )

            // Outlined enabled button: preserves transparent background (shows backdrop inside bevel)
            val outlinedBtn = captureTouchBoundsBitmap(rootView, "retro_btn_outlined")
            assertTrue("$label outlined button height (${outlinedBtn.height}px) >= 48px", outlinedBtn.height >= 48)
            assertColorClose("$label outlined button top inner strip remains transparent", backdrop, outlinedBtn.pixelColor(outlinedBtn.width / 2, buttonInset))
            assertColorClose(
                "$label outlined button bottom inner strip remains transparent",
                backdrop,
                outlinedBtn.pixelColor(outlinedBtn.width / 2, outlinedBtn.height - 1 - buttonInset),
            )

            // Selected, unselected, disabled FilterChip and AssistChip: flush fill inside 48dp bevel (no 8dp dark bands)
            val chipExpectations = listOf(
                Triple("retro_chip_selected", "selected chip", capturedChipActive),
                Triple("retro_chip_unselected", "unselected chip", capturedChipInactive),
                Triple("retro_chip_disabled", "disabled chip", capturedChipDisabled),
                Triple("retro_chip_assist", "assist chip", capturedChipInactive),
            )
            for ((tag, name, containerColor) in chipExpectations) {
                val chipBmp = captureTouchBoundsBitmap(rootView, tag)
                assertTrue("$label $name height (${chipBmp.height}px) >= 48px", chipBmp.height >= 48)
                val expectedChip = containerColor.compositeOver(backdrop)
                assertColorClose("$label $name top inner strip is flush", expectedChip, chipBmp.pixelColor(chipBmp.width / 2, chipInset))
                assertColorClose(
                    "$label $name bottom inner strip is flush",
                    expectedChip,
                    chipBmp.pixelColor(chipBmp.width / 2, chipBmp.height - 1 - chipInset),
                )
            }

            // FilledTonalIconButton enabled and disabled: flush fill inside 48dp bevel on all 4 sides (no 4dp gap)
            val tonalColors = requireNotNull(capturedTonalIconColors)
            val tonalEnabledBmp = captureTouchBoundsBitmap(rootView, "retro_tonal_icon_enabled")
            assertTrue("$label tonal icon enabled width (${tonalEnabledBmp.width}px) >= 48px", tonalEnabledBmp.width >= 48)
            assertTrue("$label tonal icon enabled height (${tonalEnabledBmp.height}px) >= 48px", tonalEnabledBmp.height >= 48)
            val expectedTonalEnabled = tonalColors.containerColor.compositeOver(backdrop)
            assertColorClose("$label tonal icon enabled top strip is flush", expectedTonalEnabled, tonalEnabledBmp.pixelColor(tonalEnabledBmp.width / 2, tonalIconInset))
            assertColorClose(
                "$label tonal icon enabled bottom strip is flush",
                expectedTonalEnabled,
                tonalEnabledBmp.pixelColor(tonalEnabledBmp.width / 2, tonalEnabledBmp.height - 1 - tonalIconInset),
            )
            assertColorClose("$label tonal icon enabled left strip is flush", expectedTonalEnabled, tonalEnabledBmp.pixelColor(tonalIconInset, tonalEnabledBmp.height / 2))
            assertColorClose(
                "$label tonal icon enabled right strip is flush",
                expectedTonalEnabled,
                tonalEnabledBmp.pixelColor(tonalEnabledBmp.width - 1 - tonalIconInset, tonalEnabledBmp.height / 2),
            )

            val tonalDisabledBmp = captureTouchBoundsBitmap(rootView, "retro_tonal_icon_disabled")
            assertTrue("$label tonal icon disabled width (${tonalDisabledBmp.width}px) >= 48px", tonalDisabledBmp.width >= 48)
            assertTrue("$label tonal icon disabled height (${tonalDisabledBmp.height}px) >= 48px", tonalDisabledBmp.height >= 48)
            val expectedTonalDisabled = tonalColors.disabledContainerColor.compositeOver(backdrop)
            assertColorClose(
                "$label tonal icon disabled top strip is flush",
                expectedTonalDisabled,
                tonalDisabledBmp.pixelColor(tonalDisabledBmp.width / 2, tonalIconInset),
            )
            assertColorClose(
                "$label tonal icon disabled bottom strip is flush",
                expectedTonalDisabled,
                tonalDisabledBmp.pixelColor(tonalDisabledBmp.width / 2, tonalDisabledBmp.height - 1 - tonalIconInset),
            )
        }
    }

    @Test
    fun skinSliderSharpGroovesUseResolveBevel3DColorsAndMiteredCornersInWinampAndWin95() {
        val cases = listOf(
            Triple("winamp_classic", LayoutPacks.WINAMP, "winamp_slider"),
            Triple("win95_classic", LayoutPacks.WIN95, "win95_slider"),
        )
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(3f)) {
                Column {
                    for ((paletteKey, layoutPack, tag) in cases) {
                        LinkpointTheme(palette = Palettes.byKey(paletteKey), layout = layoutPack) {
                            SkinSlider(
                                value = 0.5f,
                                onValueChange = {},
                                modifier = Modifier
                                    .width(160.dp)
                                    .testTag(tag),
                            )
                        }
                    }
                }
            }
        }

        for ((paletteKey, layoutPack, tag) in cases) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, layoutPack)
            val lp = buildLinkpointExtraColors(palette, layoutPack)
            val bevel = resolveBevel3DColors(
                isLight = lp.isLight,
                specularHighlight = lp.specularHighlight,
                surfaceBright = cs.surfaceBright,
                scrim = cs.scrim,
                hostSurfaces = bevel3DHostSurfaceEnvelope(cs),
            )
            val expectedDarkOnTrack = bevel.outerDark.compositeOver(lp.trackFill)
            val expectedLightOnTrack = bevel.outerLight.compositeOver(lp.trackFill)
            val expectedDarkOnActive = bevel.outerDark.compositeOver(cs.primary)

            val bitmap = captureNodeBitmap(rootView, tag)
            // Locate exact opaque track bounds at Density(3f) (6.dp = 18px tall, 1.dp = 3px bevel stroke).
            val probeX = (bitmap.width * 3) / 4
            val trackYs = (0 until bitmap.height).filter { y -> bitmap.pixelColor(probeX, y).alpha > 0.5f }
            assertEquals("$paletteKey sharp groove track height at Density(3f) should be 18px (6.dp)", 18, trackYs.size)
            val trackTop = trackYs.first()
            val trackBottom = trackYs.last() + 1
            val trackMidY = trackTop + 9
            val trackLeft = (0 until bitmap.width / 4).first { x -> bitmap.pixelColor(x, trackTop).alpha > 0.5f }
            val rightEdge = (bitmap.width - 1 downTo (bitmap.width * 3) / 4).first { x ->
                bitmap.pixelColor(x, trackTop).alpha > 0.5f
            }

            // Sunken bevel polarity on inactive right half: dark top, light bottom & right.
            assertColorClose(
                "$paletteKey mid-top groove edge uses resolveBevel3DColors.outerDark",
                expectedDarkOnTrack,
                bitmap.pixelColor(probeX, trackTop),
            )
            assertColorClose(
                "$paletteKey mid-bottom groove edge uses resolveBevel3DColors.outerLight",
                expectedLightOnTrack,
                bitmap.pixelColor(probeX, trackBottom - 1),
            )
            assertColorClose(
                "$paletteKey mid-right groove edge uses resolveBevel3DColors.outerLight",
                expectedLightOnTrack,
                bitmap.pixelColor(rightEdge, trackMidY),
            )

            // Seamless corners without double-blended overlapping lines.
            assertColorClose(
                "$paletteKey top-left groove corner has no double-blend",
                expectedDarkOnTrack,
                bitmap.pixelColor(trackLeft, trackTop),
            )
            assertColorClose(
                "$paletteKey bottom-right groove corner has no double-blend",
                expectedLightOnTrack,
                bitmap.pixelColor(rightEdge, trackBottom - 1),
            )

            // 45-degree miter joins at top-right and bottom-left corners (3px bevel stroke).
            assertColorClose(
                "$paletteKey top-right above diagonal uses outerDark",
                expectedDarkOnTrack,
                bitmap.pixelColor(rightEdge - 2, trackTop),
            )
            assertColorClose(
                "$paletteKey top-right below diagonal uses outerLight",
                expectedLightOnTrack,
                bitmap.pixelColor(rightEdge, trackTop + 2),
            )
            assertColorClose(
                "$paletteKey bottom-left above diagonal uses outerDark",
                expectedDarkOnActive,
                bitmap.pixelColor(trackLeft, trackBottom - 3),
            )
            assertColorClose(
                "$paletteKey bottom-left below diagonal uses outerLight",
                expectedLightOnTrack,
                bitmap.pixelColor(trackLeft + 2, trackBottom - 1),
            )

            if (paletteKey == "winamp_classic") {
                val legacyBrightBottom = lp.specularHighlight.copy(alpha = 0.72f).compositeOver(lp.trackFill)
                val actualBottom = bitmap.pixelColor(probeX, trackBottom - 1)
                assertTrue(
                    "winamp_classic groove bottom edge must be toned down vs legacy hardcoded white specular " +
                        "(actual=$actualBottom, legacy=$legacyBrightBottom)",
                    ColorContrast.relativeLuminance(actualBottom) <
                        ColorContrast.relativeLuminance(legacyBrightBottom) - 0.15,
                )
            } else {
                assertTrue("Expected win95_classic to be a light palette", lp.isLight)
                assertColorClose(
                    "win95_classic preserves light-mode 0.72f specular bottom edge",
                    lp.specularHighlight.copy(alpha = 0.72f).compositeOver(lp.trackFill),
                    bitmap.pixelColor(probeX, trackBottom - 1),
                )
                assertColorClose(
                    "win95_classic preserves light-mode 0.58f scrim top edge",
                    cs.scrim.copy(alpha = 0.58f).compositeOver(lp.trackFill),
                    bitmap.pixelColor(probeX, trackTop),
                )
            }
        }
    }

    @Test
    fun themedSurfaceTreatmentForwardsAsymmetricRadiiForAquaPorcelain() {
        val palette = Palettes.byKey("aqua_pinstripe")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
        val explicitRadii = SurfaceCornerRadii(
            topStart = 12.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 12.dp,
        )
        val backdropColor = Color(0xFF000000)
        val panelFill = Color(0xFF304050)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                    Column(
                        modifier = Modifier
                            .background(backdropColor)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 80.dp, height = 48.dp)
                                .background(panelFill)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.AQUA_PORCELAIN,
                                    resolvedContainer = panelFill,
                                    isLight = lp.isLight,
                                    colorScheme = cs,
                                    cornerRadius = 16.dp,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = false,
                                    bottomCornerRadius = 8.dp,
                                    cornerRadii = explicitRadii,
                                )
                                .testTag("aqua_porcelain_direct_asymmetric"),
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = LayoutPacks.MAC_AQUA.topSheetShape(),
                            containerColor = panelFill,
                            border = null,
                            useDefaultBorder = false,
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .size(width = 80.dp, height = 48.dp)
                                .testTag("aqua_porcelain_top_sheet"),
                        ) {
                            Box(Modifier.size(80.dp, 48.dp).testTag("aqua_porcelain_top_sheet_content"))
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = LayoutPacks.MAC_AQUA.startDockedDrawerShape(),
                            containerColor = panelFill,
                            border = null,
                            useDefaultBorder = false,
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .size(width = 80.dp, height = 48.dp)
                                .testTag("aqua_porcelain_start_drawer"),
                        ) {
                            Box(Modifier.size(80.dp, 48.dp).testTag("aqua_porcelain_start_drawer_content"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val directPorcelain = collectPorcelainModifierStrings(
            composeRule.onNodeWithTag("aqua_porcelain_direct_asymmetric").fetchSemanticsNode(),
        )
        assertEquals("Expected single direct AQUA_PORCELAIN modifier", 1, directPorcelain.size)
        assertTrue(
            "Expected direct AQUA_PORCELAIN to forward cornerRadius=16.0.dp, bottomCornerRadius=8.0.dp, and explicit cornerRadii, got ${directPorcelain.single()}",
            directPorcelain.single().contains("cornerRadius=16.0.dp") &&
                directPorcelain.single().contains("bottomCornerRadius=8.0.dp") &&
                directPorcelain.single().contains("cornerRadii=$explicitRadii"),
        )

        val topSheetPorcelain = collectPorcelainModifierStrings(
            composeRule.onNodeWithTag("aqua_porcelain_top_sheet").fetchSemanticsNode(),
        )
        val expectedTopSheetRadii = SurfaceCornerRadii(
            topStart = LayoutPacks.MAC_AQUA.cornerLarge,
            topEnd = LayoutPacks.MAC_AQUA.cornerLarge,
            bottomEnd = LayoutPacks.MAC_AQUA.cornerSmall,
            bottomStart = LayoutPacks.MAC_AQUA.cornerSmall,
        )
        assertEquals("Expected single topSheet AQUA_PORCELAIN modifier", 1, topSheetPorcelain.size)
        assertTrue(
            "Expected topSheetShape() ThemedSurface to forward 16dp top / 8dp bottom radii, got ${topSheetPorcelain.single()}",
            topSheetPorcelain.single().contains("cornerRadius=16.0.dp") &&
                topSheetPorcelain.single().contains("bottomCornerRadius=8.0.dp") &&
                topSheetPorcelain.single().contains("cornerRadii=$expectedTopSheetRadii"),
        )

        val drawerPorcelain = collectPorcelainModifierStrings(
            composeRule.onNodeWithTag("aqua_porcelain_start_drawer").fetchSemanticsNode(),
        )
        assertEquals("Expected single startDockedDrawer AQUA_PORCELAIN modifier", 1, drawerPorcelain.size)
        assertTrue(
            "Expected startDockedDrawerShape() ThemedSurface to forward 12dp start / 0dp end radii, got ${drawerPorcelain.single()}",
            drawerPorcelain.single().contains("cornerRadius=12.0.dp") &&
                drawerPorcelain.single().contains("bottomCornerRadius=12.0.dp") &&
                drawerPorcelain.single().contains("cornerRadii=$explicitRadii"),
        )

        // Behavioral pixel verification: on the direct asymmetric box (topStart=12dp, topEnd=0dp),
        // the porcelain top hairline rim reaches the square top-right corner (width - 1, 0) while
        // the rounded top-left corner (0, 0) remains unhighlighted panelFill.
        val bitmap = captureNodeBitmap(rootView, "aqua_porcelain_direct_asymmetric")
        val topLeftCorner = bitmap.pixelColor(0, 0)
        val topRightCorner = bitmap.pixelColor(bitmap.width - 1, 0)
        val topCenter = bitmap.pixelColor(bitmap.width / 2, 0)
        assertColorClose(
            "Rounded top-left corner (0, 0) must clip out the porcelain top hairline rim",
            panelFill,
            topLeftCorner,
        )
        assertColorClose(
            "Square top-right corner must receive the same porcelain top hairline rim as top-center",
            topCenter,
            topRightCorner,
        )
        assertTrue(
            "Square top-right porcelain rim must be visibly brighter than base panelFill",
            ColorContrast.relativeLuminance(topRightCorner) > ColorContrast.relativeLuminance(panelFill) + 0.08,
        )
    }

    @Test
    fun circularSunkenBevelMatchesResolveBevel3DColorsOnDarkAndLightPalettes() {
        val cases = listOf(
            "winamp_classic" to "circular_bevel_winamp",
            "retro_os" to "circular_bevel_retro_os",
        )
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                Column {
                    for ((paletteKey, tag) in cases) {
                        val palette = Palettes.byKey(paletteKey)
                        LinkpointTheme(palette = palette) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .circularSunkenBevel(thickness = 2.dp)
                                    .testTag(tag),
                            )
                        }
                    }
                }
            }
        }

        for ((paletteKey, tag) in cases) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette)
            val lp = buildLinkpointExtraColors(palette)
            val resolved = resolveBevel3DColors(
                isLight = lp.isLight,
                specularHighlight = lp.specularHighlight,
                surfaceBright = cs.surfaceBright,
                scrim = cs.scrim,
                hostSurfaces = bevel3DHostSurfaceEnvelope(cs),
            )
            val surface = cs.surface
            val expectedOuterDark = resolved.outerDark.compositeOver(surface)
            val expectedOuterLight = resolved.outerLight.compositeOver(surface)
            val expectedInnerDark = resolved.innerDark.compositeOver(surface)
            val expectedInnerLight = resolved.innerLight.compositeOver(surface)

            val bitmap = captureNodeBitmap(rootView, tag)
            assertEquals("Expected 96px diameter at Density(2f)", 96, bitmap.width)
            assertEquals("Expected 96px diameter at Density(2f)", 96, bitmap.height)
            val cx = bitmap.width / 2
            val h = bitmap.height

            // At Density(2f), thickness=2.dp clamps to stroke=3px (outer=[0..3], inner=[3.45..6.45]).
            assertColorClose(
                "$paletteKey outer top-left arc matches resolveBevel3DColors.outerDark",
                expectedOuterDark,
                bitmap.pixelColor(cx, 1),
            )
            assertColorClose(
                "$paletteKey outer bottom-right arc matches resolveBevel3DColors.outerLight",
                expectedOuterLight,
                bitmap.pixelColor(cx, h - 2),
            )
            assertColorClose(
                "$paletteKey inner top-left arc matches resolveBevel3DColors.innerDark",
                expectedInnerDark,
                bitmap.pixelColor(cx, 5),
            )
            assertColorClose(
                "$paletteKey inner bottom-right arc matches resolveBevel3DColors.innerLight",
                expectedInnerLight,
                bitmap.pixelColor(cx, h - 6),
            )

            if (paletteKey == "winamp_classic") {
                assertFalse("Expected winamp_classic to be a dark palette", lp.isLight)
                val legacyBrightOuter = lp.specularHighlight.copy(alpha = 0.72f).compositeOver(surface)
                val legacyDarkOuter = cs.scrim.copy(alpha = 0.58f).compositeOver(surface)
                assertTrue(
                    "winamp_classic circular bottom-right highlight must be softer than legacy 0.72f specular",
                    ColorContrast.relativeLuminance(bitmap.pixelColor(cx, h - 2)) <
                        ColorContrast.relativeLuminance(legacyBrightOuter) - 0.15,
                )
                assertTrue(
                    "winamp_classic circular top-left shadow must be deeper than legacy 0.58f scrim",
                    ColorContrast.relativeLuminance(bitmap.pixelColor(cx, 1)) <
                        ColorContrast.relativeLuminance(legacyDarkOuter),
                )
            } else {
                assertTrue("Expected retro_os to be a light palette", lp.isLight)
                assertColorClose(
                    "retro_os preserves light-mode 0.72f specular outer arc",
                    lp.specularHighlight.copy(alpha = 0.72f).compositeOver(surface),
                    bitmap.pixelColor(cx, h - 2),
                )
                assertColorClose(
                    "retro_os preserves light-mode 0.58f scrim outer arc",
                    cs.scrim.copy(alpha = 0.58f).compositeOver(surface),
                    bitmap.pixelColor(cx, 1),
                )
            }
        }
    }

    @Test
    fun circularSunkenBevelSupportsRaisedPolarityAndExplicitOverrides() {
        val customLight = Color(0xFF11AA22)
        val customDark = Color(0xFF223344)
        val customInnerLight = Color(0xFF55BB66)
        val customInnerDark = Color(0xFF334455)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                Column {
                    LinkpointTheme(palette = Palettes.byKey("winamp_classic")) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .circularSunkenBevel(thickness = 2.dp, sunken = false)
                                .testTag("circular_raised_winamp"),
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .circularSunkenBevel(
                                    thickness = 2.dp,
                                    lightEdge = customLight,
                                    darkEdge = customDark,
                                    innerLight = customInnerLight,
                                    innerDark = customInnerDark,
                                )
                                .testTag("circular_override_winamp"),
                        )
                    }
                    LinkpointTheme(palette = Palettes.byKey("retro_os")) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .circularSunkenBevel(
                                    thickness = 2.dp,
                                    lightEdge = customLight,
                                    darkEdge = customDark,
                                    innerLight = customInnerLight,
                                    innerDark = customInnerDark,
                                )
                                .testTag("circular_override_retro_os"),
                        )
                    }
                }
            }
        }

        // Verify sunken = false polarity inversion on winamp_classic.
        val winampPalette = Palettes.byKey("winamp_classic")
        val winampCs = buildLinkpointColorScheme(winampPalette)
        val winampLp = buildLinkpointExtraColors(winampPalette)
        val winampResolved = resolveBevel3DColors(
            isLight = winampLp.isLight,
            specularHighlight = winampLp.specularHighlight,
            surfaceBright = winampCs.surfaceBright,
            scrim = winampCs.scrim,
            hostSurfaces = bevel3DHostSurfaceEnvelope(winampCs),
        )
        val raisedBitmap = captureNodeBitmap(rootView, "circular_raised_winamp")
        val cx = raisedBitmap.width / 2
        val h = raisedBitmap.height
        assertColorClose(
            "Raised circular bevel outer top-left arc uses outerLight",
            winampResolved.outerLight.compositeOver(winampCs.surface),
            raisedBitmap.pixelColor(cx, 1),
        )
        assertColorClose(
            "Raised circular bevel outer bottom-right arc uses outerDark",
            winampResolved.outerDark.compositeOver(winampCs.surface),
            raisedBitmap.pixelColor(cx, h - 2),
        )
        assertColorClose(
            "Raised circular bevel inner top-left arc uses innerLight",
            winampResolved.innerLight.compositeOver(winampCs.surface),
            raisedBitmap.pixelColor(cx, 5),
        )
        assertColorClose(
            "Raised circular bevel inner bottom-right arc uses innerDark",
            winampResolved.innerDark.compositeOver(winampCs.surface),
            raisedBitmap.pixelColor(cx, h - 6),
        )

        // Verify explicit caller overrides take precedence in both dark and light palettes.
        for ((paletteKey, tag) in listOf("winamp_classic" to "circular_override_winamp", "retro_os" to "circular_override_retro_os")) {
            val bitmap = captureNodeBitmap(rootView, tag)
            assertColorClose(
                "$paletteKey explicit darkEdge override applies to outer top-left arc",
                customDark,
                bitmap.pixelColor(cx, 1),
            )
            assertColorClose(
                "$paletteKey explicit lightEdge override applies to outer bottom-right arc",
                customLight,
                bitmap.pixelColor(cx, h - 2),
            )
            assertColorClose(
                "$paletteKey explicit innerDark override applies to inner top-left arc",
                customInnerDark,
                bitmap.pixelColor(cx, 5),
            )
            assertColorClose(
                "$paletteKey explicit innerLight override applies to inner bottom-right arc",
                customInnerLight,
                bitmap.pixelColor(cx, h - 6),
            )
        }
    }

    @Test
    fun activeAssistChipUsesActiveContentAndMeetsWcagContrastInWinampAndWin95() {
        val cases = listOf(
            "winamp" to (Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP),
            "win95" to (Palettes.byKey("win95_classic") to LayoutPacks.WIN95),
        )
        var activeCase by mutableStateOf(cases.first())
        var rootViewRef: View? = null
        var capturedActiveContainer = Color.Unspecified
        var capturedActiveContent = Color.Unspecified
        var capturedInactiveContent = Color.Unspecified
        var capturedDisabledSelectedContent = Color.Unspecified
        var capturedActiveAssistColors: ChipColors? = null
        var capturedInactiveAssistColors: ChipColors? = null

        composeRule.setContent {
            val (_, pair) = activeCase
            val (palette, pack) = pair
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = palette,
                    layout = pack,
                ) {
                    rootViewRef = LocalView.current
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val stateTokens = ThemedControlStateTokens.resolve(look, cs)
                    capturedActiveContainer = look.chipActiveContainer
                    capturedActiveContent = look.chipActiveContent
                    capturedInactiveContent = look.chipInactiveContent
                    capturedDisabledSelectedContent = stateTokens.chipDisabledSelectedContentColor
                    capturedActiveAssistColors = resolveThemedAssistChipColors(
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                        active = true,
                        useRetroBevelContainer = true,
                    )
                    capturedInactiveAssistColors = resolveThemedAssistChipColors(
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                        active = false,
                        useRetroBevelContainer = true,
                    )

                    Row(
                        modifier = Modifier
                            .background(Color(0xFF101010))
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedChip(
                            onClick = {},
                            label = { Text("MESSAGE") },
                            leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null) },
                            active = true,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("retro_assist_active"),
                        )
                    }
                }
            }
        }

        for (entry in cases) {
            activeCase = entry
            val (label, pair) = entry
            val pack = pair.second
            composeRule.waitForIdle()

            val activeColors = requireNotNull(capturedActiveAssistColors)
            val inactiveColors = requireNotNull(capturedInactiveAssistColors)

            assertEquals("$label active assist containerColor must be transparent for retro bevel", Color.Transparent, activeColors.containerColor)
            assertEquals("$label active assist disabledContainerColor must be transparent for retro bevel", Color.Transparent, activeColors.disabledContainerColor)
            assertEquals("$label active assist labelColor", capturedActiveContent, activeColors.labelColor)
            assertEquals("$label active assist leadingIconContentColor", capturedActiveContent, activeColors.leadingIconContentColor)
            assertEquals("$label active assist trailingIconContentColor", capturedActiveContent, activeColors.trailingIconContentColor)
            assertEquals("$label active assist disabledLabelColor", capturedDisabledSelectedContent, activeColors.disabledLabelColor)
            assertEquals("$label active assist disabledLeadingIconContentColor", capturedDisabledSelectedContent, activeColors.disabledLeadingIconContentColor)
            assertEquals("$label active assist disabledTrailingIconContentColor", capturedDisabledSelectedContent, activeColors.disabledTrailingIconContentColor)
            assertEquals("$label inactive assist labelColor remains chipInactiveContent", capturedInactiveContent, inactiveColors.labelColor)

            val contrast = ColorContrast.contrastRatio(activeColors.labelColor, capturedActiveContainer)
            assertTrue(
                "$label active assist chip contrast must meet WCAG AA >= 4.5:1 (got $contrast)",
                contrast >= ColorContrast.WCAG_AA_TEXT,
            )
            if (pack == LayoutPacks.WINAMP) {
                assertEquals("Winamp Classic active container is #42FF68", Color(0xFF42FF68), capturedActiveContainer)
                assertEquals("Winamp Classic active assist label is #07140A", Color(0xFF07140A), activeColors.labelColor)
                assertTrue(
                    "Winamp Classic active assist contrast should be ~14.13:1 (got $contrast)",
                    contrast >= 14.0,
                )
            }

            val _ = composeRule.onNodeWithTag("retro_assist_active").assertIsDisplayed()
            val chipBitmap = captureNodeBitmap(requireNotNull(rootViewRef), "retro_assist_active")
            val inset = if (pack == LayoutPacks.WIN95) 5 else 2
            assertColorClose(
                "$label rendered active assist chip interior fill matches chipActiveContainer",
                capturedActiveContainer,
                chipBitmap.pixelColor(inset, inset),
            )
        }
    }

    private fun collectPorcelainModifierStrings(root: SemanticsNode): List<String> {
        val visitedLayoutInfos = LinkedHashSet<androidx.compose.ui.layout.LayoutInfo>()
        val rootLayoutInfo = root.layoutInfo
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            var current: androidx.compose.ui.layout.LayoutInfo? = node.layoutInfo
            while (current != null && visitedLayoutInfos.add(current)) {
                if (current === rootLayoutInfo) break
                current = current.parentInfo
            }
            stack.addAll(node.children)
        }
        return visitedLayoutInfos.flatMap { layoutInfo ->
            layoutInfo.getModifierInfo()
                .filter { it.modifier.javaClass.simpleName == "ThemedMacAquaPorcelainSurfaceElement" }
                .map { it.modifier.toString() }
        }
    }

    @Test
    fun themedDividersUseSolidHighContrastAndKeepPhysicalLtrGrooveInRtl() {
        val palette = Palettes.byKey("winamp_classic")
        val layout = LayoutPacks.WINAMP
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View
        var surfaceBg = Color.Unspecified
        var expectedEtched = ResolvedEtchedDividerColors(Color.Unspecified, Color.Unspecified)
        var expectedHcColor = Color.Unspecified

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = layout,
                    highContrastOverride = highContrast,
                ) {
                    val cs = MaterialTheme.colorScheme
                    val lp = app.linkpoint.viewer.theme.LocalLinkpoint.current
                    val look = LocalLinkpointLook.current
                    surfaceBg = cs.surfaceContainerHighest
                    expectedEtched = resolveEtchedDividerColors(lp.isLight, cs, lp.specularHighlight)
                    expectedHcColor = resolveThemedDividerStyle(look, highContrast = highContrast).color
                    Column(modifier = Modifier.background(surfaceBg).padding(4.dp)) {
                        ThemedHorizontalDivider(
                            modifier = Modifier.width(24.dp).testTag("etched_h_div"),
                        )
                        ThemedVerticalDivider(
                            modifier = Modifier.height(24.dp).testTag("etched_v_div"),
                        )
                    }
                }
            }
        }

        // Standard mode in RTL: vertical groove must keep outerDark on physical left, outerLight on physical right.
        val rtlVertical = captureNodeBitmap(rootView, "etched_v_div")
        val leftPixel = rtlVertical.pixelColor(0, 12)
        val rightPixel = rtlVertical.pixelColor(rtlVertical.width - 1, 12)
        assertColorClose("RTL vertical groove physical left must be outerDark", expectedEtched.outerDark.compositeOver(surfaceBg), leftPixel)
        assertColorClose("RTL vertical groove physical right must be outerLight", expectedEtched.outerLight.compositeOver(surfaceBg), rightPixel)
        assertTrue(
            "RTL vertical groove physical right highlight must be brighter than physical left shadow",
            ColorContrast.relativeLuminance(rightPixel) > ColorContrast.relativeLuminance(leftPixel),
        )
        assertTrue(
            "Standard etched vertical highlight must meet 3.0:1 on surfaceContainerHighest",
            ColorContrast.contrastRatio(rightPixel, surfaceBg) >= ColorContrast.WCAG_AA_CHROME - 0.05,
        )

        // High-contrast mode: both dividers must render solid verified color instead of 2-layer etched bevel.
        composeRule.runOnIdle { highContrast = true }
        val hcHorizontal = captureNodeBitmap(rootView, "etched_h_div")
        assertColorClose("HC horizontal top row must be solid verified color", expectedHcColor, hcHorizontal.pixelColor(12, 0))
        assertColorClose("HC horizontal bottom row must be solid verified color", expectedHcColor, hcHorizontal.pixelColor(12, hcHorizontal.height - 1))
        val hcVertical = captureNodeBitmap(rootView, "etched_v_div")
        assertColorClose("HC vertical left column must be solid verified color", expectedHcColor, hcVertical.pixelColor(0, 12))
        assertColorClose("HC vertical right column must be solid verified color", expectedHcColor, hcVertical.pixelColor(hcVertical.width - 1, 12))
    }

    private fun captureTouchBoundsBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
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
