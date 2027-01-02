package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SkinProgressStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

@RunWith(RobolectricTestRunner::class)
class SkinProgressStyleParityComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun expectedLinearTag(style: SkinProgressStyle): String = when (style) {
        SkinProgressStyle.RETRO_BEVEL -> "skin_progress_linear_win95"
        SkinProgressStyle.MAC_AQUA_GEL -> MAC_AQUA_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SKEUOMORPH_GROOVE -> SKEUOMORPH_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SEGMENTED_BLOCKS -> SEGMENTED_BLOCKS_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SEGMENTED_PILLS -> SEGMENTED_PILLS_LINEAR_PROGRESS_TAG
        SkinProgressStyle.CHAMFERED_HUD -> CHAMFERED_HUD_LINEAR_PROGRESS_TAG
        SkinProgressStyle.STARGATE_CHEVRONS -> STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG
        SkinProgressStyle.HAIRLINE_RULE -> HAIRLINE_RULE_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SHARP_BLOCK -> SHARP_BLOCK_LINEAR_PROGRESS_TAG
        SkinProgressStyle.GLASS_SPECULAR -> GLASS_SPECULAR_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SOFT_ROUNDED -> SOFT_ROUNDED_LINEAR_PROGRESS_TAG
    }

    private fun expectedCircularTag(style: SkinProgressStyle): String = when (style) {
        SkinProgressStyle.RETRO_BEVEL -> "skin_progress_circular_win95"
        SkinProgressStyle.MAC_AQUA_GEL -> MAC_AQUA_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.SKEUOMORPH_GROOVE -> SKEUOMORPH_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.SEGMENTED_BLOCKS -> SEGMENTED_BLOCKS_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.SEGMENTED_PILLS -> SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.CHAMFERED_HUD -> CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.STARGATE_CHEVRONS -> STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.HAIRLINE_RULE -> HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.SHARP_BLOCK -> SHARP_BLOCK_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.GLASS_SPECULAR -> GLASS_SPECULAR_CIRCULAR_PROGRESS_TAG
        SkinProgressStyle.SOFT_ROUNDED -> SOFT_ROUNDED_CIRCULAR_PROGRESS_TAG
    }

    @Test
    fun all21PacksResolveExplicitProgressStyleAndSharpPacksEnforceButtCaps() {
        val palette = Palettes.ALL.first()
        val expectedByChrome = mapOf(
            NavChrome.WIN95_CLASSIC to SkinProgressStyle.RETRO_BEVEL,
            NavChrome.WINAMP_CLASSIC to SkinProgressStyle.RETRO_BEVEL,
            NavChrome.MAC_AQUA to SkinProgressStyle.MAC_AQUA_GEL,
            NavChrome.SKEUOMORPH to SkinProgressStyle.SKEUOMORPH_GROOVE,
            NavChrome.BOTTOM_TERMINAL to SkinProgressStyle.SEGMENTED_BLOCKS,
            NavChrome.PIP_BOY to SkinProgressStyle.SEGMENTED_BLOCKS,
            NavChrome.LCARS_SPLIT_FRAME to SkinProgressStyle.SEGMENTED_PILLS,
            NavChrome.CYBERPUNK to SkinProgressStyle.CHAMFERED_HUD,
            NavChrome.STARGATE_COMMAND to SkinProgressStyle.STARGATE_CHEVRONS,
            NavChrome.SWISS_GRID to SkinProgressStyle.HAIRLINE_RULE,
            NavChrome.LEFT_RAIL to SkinProgressStyle.HAIRLINE_RULE,
            NavChrome.BOTTOM_EDITORIAL to SkinProgressStyle.HAIRLINE_RULE,
            NavChrome.BRUTALIST to SkinProgressStyle.SHARP_BLOCK,
            NavChrome.TOP_PIVOT to SkinProgressStyle.SHARP_BLOCK,
            NavChrome.FRUTIGER_AERO to SkinProgressStyle.GLASS_SPECULAR,
            NavChrome.LIQUID_GLASS to SkinProgressStyle.GLASS_SPECULAR,
            NavChrome.ORBITAL_HUD to SkinProgressStyle.GLASS_SPECULAR,
            NavChrome.PSP_XMB to SkinProgressStyle.GLASS_SPECULAR,
            NavChrome.M3_EXPRESSIVE to SkinProgressStyle.SOFT_ROUNDED,
            NavChrome.BOTTOM_DOCK to SkinProgressStyle.SOFT_ROUNDED,
            NavChrome.COMPACT_DOCK to SkinProgressStyle.SOFT_ROUNDED,
        )
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(21, expectedByChrome.size)

        val sharpPackKeys = mutableSetOf<String>()
        for (pack in LayoutPacks.ALL) {
            val profile = LookResolver.controlProfileFor(pack, highContrast = false)
            assertEquals(
                "Pack ${pack.key} (${pack.navChrome}) resolved unexpected SkinProgressStyle",
                expectedByChrome.getValue(pack.navChrome),
                profile.progressStyle,
            )

            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val linearStyle = resolveThemedLinearProgressStyle(look)
            val circularCap = resolveThemedCircularProgressStrokeCap(look)

            if (look.cornerProfile == CornerProfile.SHARP) {
                sharpPackKeys += pack.key
                assertEquals("${pack.key} sharp linear progress must use StrokeCap.Butt", StrokeCap.Butt, linearStyle.strokeCap)
                assertEquals("${pack.key} sharp linear progress must use 0.dp gap", 0.dp, linearStyle.gapSize)
                assertTrue("${pack.key} sharp linear progress must suppress stop indicator", linearStyle.suppressStopIndicator)
                assertEquals("${pack.key} sharp circular progress must use StrokeCap.Butt", StrokeCap.Butt, circularCap)
            }
        }

        val expectedSharpKeys = setOf(
            "terminal",
            "pipboy",
            "press",
            "swiss",
            "brutalist",
            "metro",
            "rule_rail",
            "cyberpunk",
            "stargate",
        )
        assertTrue(
            "All 9 CornerProfile.SHARP packs must be verified (got $sharpPackKeys)",
            sharpPackKeys.containsAll(expectedSharpKeys),
        )

        // High-contrast collapses frosted LIQUID_GLASS to SOFT_ROUNDED
        val hcLiquidGlassProfile = LookResolver.controlProfileFor(LayoutPacks.LIQUID_GLASS, highContrast = true)
        assertEquals(SkinProgressStyle.SOFT_ROUNDED, hcLiquidGlassProfile.progressStyle)
    }

    @Test
    fun skinProgressColorResolverMeetsChromeContrastAcrossLightDarkAndHighContrast() {
        val palettes = listOf(
            Palettes.ALL.first { it.light },
            Palettes.ALL.first { !it.light },
        )
        for (palette in palettes) {
            for (pack in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                for (highContrast in listOf(false, true)) {
                    val colors = resolveSkinProgressColors(
                        colorScheme = scheme,
                        specularHighlight = extra.specularHighlight,
                        color = scheme.primary,
                        trackColor = extra.trackFill,
                        borderColor = extra.trackOutline,
                        highContrast = highContrast,
                        glassEnabled = !highContrast,
                    )
                    val floor = ColorContrast.chromeFloor(highContrast)
                    val activeVsTrack = ColorContrast.contrastRatio(colors.activeFill, colors.trackFill)
                    val activeVsSurface = ColorContrast.contrastRatio(colors.activeFill, scheme.surface.copy(alpha = 1f))
                    val borderVsSurface = ColorContrast.contrastRatio(colors.trackBorder, scheme.surface.copy(alpha = 1f))
                    assertTrue(
                        "Active fill vs track contrast ${"%.2f".format(activeVsTrack)} < $floor for ${pack.key}/${palette.key} (hc=$highContrast)",
                        activeVsTrack >= floor - 0.05,
                    )
                    assertTrue(
                        "Active fill vs surface contrast ${"%.2f".format(activeVsSurface)} < $floor for ${pack.key}/${palette.key} (hc=$highContrast)",
                        activeVsSurface >= floor - 0.05,
                    )
                    assertTrue(
                        "Border vs surface contrast ${"%.2f".format(borderVsSurface)} < $floor for ${pack.key}/${palette.key} (hc=$highContrast)",
                        borderVsSurface >= floor - 0.05,
                    )
                    if (highContrast) {
                        assertEquals(Color.Transparent, colors.specularHighlight)
                    }
                }
            }
        }
    }

    @Test
    fun segmentedAndCircularHelpersRespectReducedMotionAndDeterminateClamping() {
        val detRange = resolveSegmentedProgressActiveRange(
            segmentCount = 10,
            clampedProgress = 0.5f,
            indeterminatePhase = 0f,
            reducedMotion = false,
        )
        assertEquals(SegmentedProgressActiveRange(0, 5), detRange)

        val reducedRange = resolveSegmentedProgressActiveRange(
            segmentCount = 10,
            clampedProgress = null,
            indeterminatePhase = 0.9f,
            reducedMotion = true,
            windowSize = 3,
        )
        assertEquals(SegmentedProgressActiveRange(3, 6), reducedRange)

        val detArc = resolveCircularProgressArcGeometry(
            clampedProgress = 0.25f,
            chaseRotationDegrees = 90f,
            reducedMotion = false,
        )
        assertEquals(-90f, detArc.startAngle, 0.01f)
        assertEquals(90f, detArc.sweepAngle, 0.01f)

        val reducedArc = resolveCircularProgressArcGeometry(
            clampedProgress = null,
            chaseRotationDegrees = 140f,
            reducedMotion = true,
        )
        assertEquals(-90f, reducedArc.startAngle, 0.01f)
        assertEquals(240f, reducedArc.sweepAngle, 0.01f)
    }

    @Test
    fun all21PacksRenderDeterminateIndeterminateReducedMotionRtlHighContrastAndGlassFallback() {
        var currentPack by mutableStateOf<LayoutPack>(LayoutPacks.ALL.first())
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var progressValue by mutableFloatStateOf(0.6f)
        val palette = Palettes.ALL.first()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides reducedMotion,
                LocalGlassEffectsEnabled provides glassEnabled,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = currentPack,
                    highContrastOverride = highContrast,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        ThemedLinearProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.fillMaxWidth().testTag("parity_lin_det"),
                        )
                        ThemedLinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().testTag("parity_lin_indet"),
                        )
                        ThemedCircularProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.testTag("parity_circ_det"),
                        )
                        ThemedCircularProgressIndicator(
                            modifier = Modifier.testTag("parity_circ_indet"),
                        )
                    }
                }
            }
        }

        for (pack in LayoutPacks.ALL) {
            val expectedStyle = LookResolver.controlProfileFor(pack, highContrast = false).progressStyle
            composeRule.runOnUiThread {
                currentPack = pack
                highContrast = false
                reducedMotion = false
                glassEnabled = true
                layoutDirection = LayoutDirection.Ltr
                progressValue = 0.6f
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag(expectedLinearTag(expectedStyle), useUnmergedTree = true)
                .assertCountEquals(2)
            composeRule.onAllNodesWithTag(expectedCircularTag(expectedStyle), useUnmergedTree = true)
                .assertCountEquals(2)

            assertEquals(
                ProgressBarRangeInfo(current = 0.6f, range = 0f..1f),
                composeRule.onNodeWithTag("parity_lin_det").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo.Indeterminate,
                composeRule.onNodeWithTag("parity_lin_indet").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo(current = 0.6f, range = 0f..1f),
                composeRule.onNodeWithTag("parity_circ_det").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo.Indeterminate,
                composeRule.onNodeWithTag("parity_circ_indet").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
        }

        // Verify Skeuomorph circular, Glass specular fallback, Reduced motion, RTL, and High Contrast
        val highContrastPacks = listOf(
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.TERMINAL,
            LayoutPacks.SWISS,
            LayoutPacks.STARGATE,
            LayoutPacks.COMPACT,
        )
        for (pack in highContrastPacks) {
            val hcStyle = LookResolver.controlProfileFor(pack, highContrast = true).progressStyle
            composeRule.runOnUiThread {
                currentPack = pack
                highContrast = true
                reducedMotion = true
                glassEnabled = false
                layoutDirection = LayoutDirection.Rtl
                progressValue = 0.4f
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag(expectedLinearTag(hcStyle), useUnmergedTree = true)
                .assertCountEquals(2)
            composeRule.onAllNodesWithTag(expectedCircularTag(hcStyle), useUnmergedTree = true)
                .assertCountEquals(2)
            val _ = composeRule.onNodeWithTag("parity_lin_det").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("parity_lin_indet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("parity_circ_det").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("parity_circ_indet").assertIsDisplayed()
        }
    }

    @Test
    fun lcarsSegmentedPillsProgressAlignsWithChromeTokensAndPreservesAll10PillsAtNarrowWidths() {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, scheme)
        val look = LookResolver.resolve(
            LayoutPacks.LCARS,
            scheme,
            extra,
            palette.effects,
            palette.desktopAdaptation,
        )

        // Verify LCARS chrome tokens align with LookResolver.lcarsTokensFor and LcarsChromeTokens.Default.
        val expectedLcars = LookResolver.lcarsTokensFor(LayoutPacks.LCARS)
        assertEquals(expectedLcars.sliderSegmentHeight, look.lcars.sliderSegmentHeight)
        assertEquals(expectedLcars.sliderSegmentGap, look.lcars.sliderSegmentGap)
        assertEquals(expectedLcars.hudSurfaceBorderWidth, look.lcars.hudSurfaceBorderWidth)
        assertEquals(LcarsChromeTokens.Default.progressCircularStrokeWidth, look.lcars.progressCircularStrokeWidth)
        assertEquals(LcarsChromeTokens.Default.progressCircularMinStrokeWidth, look.lcars.progressCircularMinStrokeWidth)
        assertEquals(4.dp, LcarsChromeTokens.Default.progressCircularStrokeWidth)
        assertEquals(2.dp, LcarsChromeTokens.Default.progressCircularMinStrokeWidth)
        assertTrue(look.lcars.progressCircularStrokeWidth > look.lcars.progressCircularMinStrokeWidth)

        // Verify responsive gap compression keeps all 10 pills visible at narrow widths (24.dp mdpi = 24px,
        // 40.dp xxhdpi = 120px) and standard widths (240px) in both LTR and RTL.
        val narrowCases = listOf(
            // (trackWidthPx, densityScale)
            24f to 1f, // 24.dp @ mdpi (previously dropped 6 of 10 pills)
            120f to 3f, // 40.dp @ xxhdpi (previously dropped 2 of 10 pills)
            240f to 1f, // standard width
        )
        for ((trackWidthPx, densityScale) in narrowCases) {
            val nominalGapPx = look.lcars.sliderSegmentGap.value * densityScale
            val nominalHeightPx = look.lcars.sliderSegmentHeight.value * densityScale
            for (isRtl in listOf(false, true)) {
                val geometry = resolveSegmentedPillTrackGeometry(
                    trackWidthPx = trackWidthPx,
                    trackHeightPx = nominalHeightPx,
                    segments = 10,
                    nominalGapPx = nominalGapPx,
                    nominalHeightPx = nominalHeightPx,
                    fraction = 0.5f,
                    isRtl = isRtl,
                )
                assertTrue(
                    "Expected non-null segmented pill geometry for width=$trackWidthPx, scale=$densityScale, rtl=$isRtl",
                    geometry != null,
                )
                val resolved = checkNotNull(geometry)
                assertEquals(10, resolved.segments)
                assertTrue(
                    "Expected positive pill width at width=$trackWidthPx (got ${resolved.segmentWidthPx})",
                    resolved.segmentWidthPx > 0f,
                )
                val layouts = resolved.segmentLayouts()
                assertEquals(10, layouts.size)
                for (segment in layouts) {
                    assertTrue(
                        "Pill ${segment.logicalIndex} leftPx=${segment.leftPx} must be >= 0f",
                        segment.leftPx >= -0.01f,
                    )
                    assertTrue(
                        "Pill ${segment.logicalIndex} right edge must stay within trackWidthPx=$trackWidthPx",
                        segment.leftPx + resolved.segmentWidthPx <= trackWidthPx + 0.05f,
                    )
                }
                if (!isRtl) {
                    assertTrue(layouts.first().leftPx < layouts.last().leftPx)
                } else {
                    assertTrue(layouts.first().leftPx > layouts.last().leftPx)
                }
            }
        }

        // Verify Compose Robolectric rendering at narrow widths in LTR and RTL (including high-contrast & reduced-motion).
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalReduceMotionPreference provides reducedMotion,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.LCARS,
                    highContrastOverride = highContrast,
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        ThemedLinearProgressIndicator(
                            progress = { 0.6f },
                            modifier = Modifier.width(24.dp).testTag("lcars_narrow_24_det"),
                        )
                        ThemedLinearProgressIndicator(
                            modifier = Modifier.width(40.dp).testTag("lcars_narrow_40_indet"),
                        )
                        ThemedCircularProgressIndicator(
                            progress = { 0.6f },
                            modifier = Modifier.size(24.dp).testTag("lcars_narrow_circ_det"),
                        )
                        ThemedCircularProgressIndicator(
                            modifier = Modifier.size(24.dp).testTag("lcars_narrow_circ_indet"),
                        )
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for (hc in listOf(false, true)) {
                composeRule.runOnUiThread {
                    layoutDirection = dir
                    highContrast = hc
                    reducedMotion = hc
                }
                composeRule.waitForIdle()

                composeRule.onAllNodesWithTag(SEGMENTED_PILLS_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
                    .assertCountEquals(2)
                composeRule.onAllNodesWithTag(SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG, useUnmergedTree = true)
                    .assertCountEquals(2)
                val _ = composeRule.onNodeWithTag("lcars_narrow_24_det").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("lcars_narrow_40_indet").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("lcars_narrow_circ_det").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("lcars_narrow_circ_indet").assertIsDisplayed()

                val linearBounds = composeRule.onNodeWithTag("lcars_narrow_24_det").getUnclippedBoundsInRoot()
                assertEquals(
                    "Linear segmented pills height should align with look.lcars.sliderSegmentHeight",
                    look.lcars.sliderSegmentHeight.value,
                    linearBounds.height.value,
                    0.5f,
                )
            }
        }
    }

    @Test
    fun lcarsSegmentedPillsCircularProgressRendersDeterminateIndeterminateReducedMotionAndHighContrast() {
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)
        var progressValue by mutableFloatStateOf(0.5f)
        val palette = Palettes.ALL.first()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides reducedMotion,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.LCARS,
                    highContrastOverride = highContrast,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        ThemedCircularProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.testTag("lcars_circ_det"),
                        )
                        ThemedCircularProgressIndicator(
                            modifier = Modifier.testTag("lcars_circ_indet"),
                        )
                        ThemedCircularProgressIndicator(
                            progress = { progressValue },
                            strokeWidth = 2.dp,
                            modifier = Modifier.testTag("lcars_circ_narrow"),
                        )
                    }
                }
            }
        }

        val configs = listOf(
            Triple(false, false, 0.5f),
            Triple(false, true, 0.0f),
            Triple(true, false, 0.75f),
            Triple(true, true, 1.0f),
        )
        for ((hc, rm, value) in configs) {
            composeRule.runOnUiThread {
                highContrast = hc
                reducedMotion = rm
                progressValue = value
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag(SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG, useUnmergedTree = true)
                .assertCountEquals(3)
            val _ = composeRule.onNodeWithTag("lcars_circ_det").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("lcars_circ_indet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("lcars_circ_narrow").assertIsDisplayed()

            assertEquals(
                ProgressBarRangeInfo(current = value, range = 0f..1f),
                composeRule.onNodeWithTag("lcars_circ_det").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo.Indeterminate,
                composeRule.onNodeWithTag("lcars_circ_indet").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo(current = value, range = 0f..1f),
                composeRule.onNodeWithTag("lcars_circ_narrow").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
        }
    }

    @Test
    fun softRoundedCircularProgressRingRadiusReservesHighContrastBorderWithinBounds() {
        val canvasSizesDp = listOf(40f, 24f, 16f)
        val densities = listOf(1f, 2f, 3f)
        for (density in densities) {
            val highContrastBorderPx = (2f * density).coerceAtLeast(1f)
            for (canvasSizeDp in canvasSizesDp) {
                val radiusPx = (canvasSizeDp * density) / 2f
                val strokePx = (4f * density).coerceAtMost(radiusPx * 0.42f).coerceAtLeast(2f * density)

                val standardRingRadius = resolveSoftRoundedCircularProgressRingRadius(
                    radiusPx = radiusPx,
                    strokePx = strokePx,
                    borderPx = 0f,
                )
                assertEquals(
                    "Standard mode ringRadius should match radius - stroke / 2 for ${canvasSizeDp}dp @ ${density}x",
                    (radiusPx - strokePx / 2f).coerceAtLeast(1f),
                    standardRingRadius,
                    0.001f,
                )
                assertTrue(
                    "Standard mode outer track edge must stay within radiusPx for ${canvasSizeDp}dp @ ${density}x",
                    standardRingRadius + strokePx / 2f <= radiusPx + 0.001f,
                )

                val hcRingRadius = resolveSoftRoundedCircularProgressRingRadius(
                    radiusPx = radiusPx,
                    strokePx = strokePx,
                    borderPx = highContrastBorderPx,
                )
                assertTrue(
                    "High Contrast outer border edge must stay within radiusPx for ${canvasSizeDp}dp @ ${density}x",
                    hcRingRadius + strokePx / 2f + highContrastBorderPx / 2f <= radiusPx + 0.001f,
                )
                assertEquals(
                    "High Contrast ringRadius should inset by borderPx for ${canvasSizeDp}dp @ ${density}x",
                    (radiusPx - highContrastBorderPx - strokePx / 2f).coerceAtLeast(1f),
                    hcRingRadius,
                    0.001f,
                )
            }
        }

        // Very small canvases clamp to 1f to keep arc bounds valid
        assertEquals(
            1f,
            resolveSoftRoundedCircularProgressRingRadius(
                radiusPx = 2f,
                strokePx = 2f,
                borderPx = 2f,
            ),
            0.001f,
        )
    }

    @Test
    fun indeterminateProgressHelpersReturnStaticZeroWhenDecorativeMotionDisallowed() {
        var disallowedPhase = -1f
        var disallowedRotation = -1f
        var allowedPhase = -1f
        var allowedRotation = -1f
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    disallowedPhase = rememberIndeterminateProgressPhase(
                        active = true,
                        durationMillis = 1200,
                        label = "test_phase_disallowed",
                    )
                    disallowedRotation = rememberIndeterminateRotationDegrees(
                        active = true,
                        durationMillis = 1100,
                        label = "test_rotation_disallowed",
                    )
                }
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides true) {
                    allowedPhase = rememberIndeterminateProgressPhase(
                        active = true,
                        durationMillis = 1200,
                        label = "test_phase_allowed",
                    )
                    allowedRotation = rememberIndeterminateRotationDegrees(
                        active = true,
                        durationMillis = 1100,
                        label = "test_rotation_allowed",
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(0f, disallowedPhase, 0.0001f)
        assertEquals(0f, disallowedRotation, 0.0001f)

        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals("Phase must remain 0f when decorative motion is disallowed", 0f, disallowedPhase, 0.0001f)
        assertEquals("Rotation must remain 0f when decorative motion is disallowed", 0f, disallowedRotation, 0.0001f)
        assertTrue("Phase should advance when decorative motion is allowed (was $allowedPhase)", allowedPhase > 0f)
        assertTrue("Rotation should advance when decorative motion is allowed (was $allowedRotation)", allowedRotation > 0f)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun indeterminateSkinProgressIndicatorsStayStaticAndKeepSemanticsWhenDecorativeMotionDisallowed() {
        val packsToVerify = listOf(
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.WIN95,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LCARS,
        )
        val palette = Palettes.ALL.first()
        var capturedView: View? = null
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            capturedView = LocalView.current
            Column(modifier = Modifier.width(260.dp).padding(8.dp)) {
                for (pack in packsToVerify) {
                    LinkpointTheme(
                        palette = palette,
                        layout = pack,
                    ) {
                        CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                            ThemedLinearProgressIndicator(
                                modifier = Modifier.testTag("indet_linear_${pack.key}"),
                            )
                            ThemedCircularProgressIndicator(
                                modifier = Modifier.testTag("indet_circular_${pack.key}"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        val rootView = requireNotNull(capturedView)
        val tags = packsToVerify.flatMap { pack ->
            listOf("indet_linear_${pack.key}", "indet_circular_${pack.key}")
        }
        val initialBitmaps = tags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertEquals(
                "$tag must preserve ProgressBarRangeInfo.Indeterminate",
                ProgressBarRangeInfo.Indeterminate,
                node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            renderNodeBitmap(rootView, tag)
        }
        try {
            composeRule.mainClock.advanceTimeBy(500L)
            composeRule.mainClock.advanceTimeByFrame()
            for ((tag, initialBitmap) in initialBitmaps) {
                val laterBitmap = renderNodeBitmap(rootView, tag)
                try {
                    assertTrue(
                        "$tag must remain static when LocalDecorativeMotionAllowed is false",
                        initialBitmap.sameAs(laterBitmap),
                    )
                } finally {
                    laterBitmap.recycle()
                }
            }
        } finally {
            initialBitmaps.values.forEach(Bitmap::recycle)
        }
    }

    private fun renderNodeBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    @Test
    fun hairlineRuleProgressEnforces2dpHighContrastStrokeFloor() {
        assertEquals(1.dp, resolveHighContrastHairlineWidth(highContrast = false, baseWidth = 1.dp))
        assertEquals(2.dp, resolveHighContrastHairlineWidth(highContrast = true, baseWidth = 1.dp))
        assertEquals(2.dp, resolveHighContrastHairlineWidth(highContrast = true, baseWidth = 1.5.dp))
        assertEquals(3.dp, resolveHighContrastHairlineWidth(highContrast = true, baseWidth = 3.dp))

        var currentPack by mutableStateOf<LayoutPack>(LayoutPacks.SWISS)
        var localHighContrast by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = currentPack,
                highContrastOverride = false,
            ) {
                capturedLook = LocalLinkpointLook.current
                CompositionLocalProvider(LocalHighContrastEnabled provides localHighContrast) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        ThemedLinearProgressIndicator(
                            progress = { 0.5f },
                            modifier = Modifier.fillMaxWidth().testTag("hc_hairline_linear"),
                        )
                        ThemedCircularProgressIndicator(
                            progress = { 0.5f },
                            modifier = Modifier.testTag("hc_hairline_circular"),
                        )
                    }
                }
            }
        }

        val hairlinePacks = listOf(LayoutPacks.SWISS, LayoutPacks.RULE_RAIL, LayoutPacks.PRESS)
        for (pack in hairlinePacks) {
            composeRule.runOnUiThread {
                currentPack = pack
                localHighContrast = false
            }
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            assertEquals(1.dp, look.controlBorderWidth)
            val stdLinearStrokes = recordCanvasStrokeWidths(
                tag = HAIRLINE_RULE_LINEAR_PROGRESS_TAG,
                size = Size(240f, 10f),
            )
            assertEquals(
                "${pack.key} standard linear hairline ticks must draw at 1px (@ 1x density)",
                listOf(1f, 1f),
                stdLinearStrokes.lineStrokeWidths,
            )
            val stdCircularStrokes = recordCanvasStrokeWidths(
                tag = HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG,
                size = Size(40f, 40f),
            )
            assertEquals(
                "${pack.key} standard circular hairline ring must draw at 1px (@ 1x density)",
                listOf(1f),
                stdCircularStrokes.circleStrokeWidths,
            )
            assertEquals(
                "${pack.key} standard circular hairline ticks must draw at 1px (@ 1x density)",
                listOf(1f, 1f, 1f, 1f),
                stdCircularStrokes.lineStrokeWidths,
            )

            composeRule.runOnUiThread { localHighContrast = true }
            composeRule.waitForIdle()

            val hcLinearStrokes = recordCanvasStrokeWidths(
                tag = HAIRLINE_RULE_LINEAR_PROGRESS_TAG,
                size = Size(240f, 10f),
            )
            assertEquals(
                "${pack.key} High Contrast linear hairline ticks must enforce 2.dp (2px @ 1x) floor",
                listOf(2f, 2f),
                hcLinearStrokes.lineStrokeWidths,
            )
            val hcCircularStrokes = recordCanvasStrokeWidths(
                tag = HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG,
                size = Size(40f, 40f),
            )
            assertEquals(
                "${pack.key} High Contrast circular hairline ring must enforce 2.dp (2px @ 1x) floor",
                listOf(2f),
                hcCircularStrokes.circleStrokeWidths,
            )
            assertEquals(
                "${pack.key} High Contrast circular hairline ticks must enforce 2.dp (2px @ 1x) floor",
                listOf(2f, 2f, 2f, 2f),
                hcCircularStrokes.lineStrokeWidths,
            )
        }
    }

    @Test
    fun stargateChevronsProgressRenders7LinearSegmentsAnd7RadialTicksWhileCyberpunkKeepsChamferedHud() {
        var currentPack by mutableStateOf<LayoutPack>(LayoutPacks.STARGATE)
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var progressValue by mutableFloatStateOf(0.57f)
        val palette = Palettes.ALL.first()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides reducedMotion,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = currentPack,
                    highContrastOverride = highContrast,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        ThemedLinearProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.fillMaxWidth().testTag("stargate_lin_det"),
                        )
                        ThemedLinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().testTag("stargate_lin_indet"),
                        )
                        ThemedCircularProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.testTag("stargate_circ_det"),
                        )
                        ThemedCircularProgressIndicator(
                            modifier = Modifier.testTag("stargate_circ_indet"),
                        )
                    }
                }
            }
        }

        // Verify Stargate Command renders 7-chevron linear and 7-tick circular progress in LTR/RTL/HC/reduced-motion
        val configs = listOf(
            Triple(LayoutDirection.Ltr, false, false),
            Triple(LayoutDirection.Rtl, true, true),
        )
        for ((dir, hc, rm) in configs) {
            composeRule.runOnUiThread {
                currentPack = LayoutPacks.STARGATE
                layoutDirection = dir
                highContrast = hc
                reducedMotion = rm
                progressValue = if (hc) 0.72f else 0.57f
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag(STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
                .assertCountEquals(2)
            composeRule.onAllNodesWithTag(STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG, useUnmergedTree = true)
                .assertCountEquals(2)
            val _ = composeRule.onNodeWithTag("stargate_lin_det").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("stargate_lin_indet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("stargate_circ_det").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("stargate_circ_indet").assertIsDisplayed()

            val expectedProgress = if (hc) 0.72f else 0.57f
            assertEquals(
                ProgressBarRangeInfo(current = expectedProgress, range = 0f..1f),
                composeRule.onNodeWithTag("stargate_lin_det").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo.Indeterminate,
                composeRule.onNodeWithTag("stargate_lin_indet").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo(current = expectedProgress, range = 0f..1f),
                composeRule.onNodeWithTag("stargate_circ_det").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo.Indeterminate,
                composeRule.onNodeWithTag("stargate_circ_indet").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )

            // Verify linear draws 7 chevron fills (+ 7 borders = 14 paths) and circular draws 7 radial ticks
            val linearPaths = recordCanvasPathCount(
                tag = STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG,
                size = Size(240f, 12f),
                layoutDirection = dir,
            )
            assertEquals(
                "Stargate linear progress must draw 7 chevron fills + 7 borders (dir=$dir, hc=$hc)",
                STARGATE_CHEVRON_COUNT * 2,
                linearPaths,
            )
            val circularStrokes = recordCanvasStrokeWidths(
                tag = STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG,
                size = Size(40f, 40f),
            )
            assertEquals(
                "Stargate circular progress must draw 7 evenly spaced radial chevron ticks (dir=$dir, hc=$hc)",
                STARGATE_CHEVRON_COUNT,
                circularStrokes.lineStrokeWidths.size,
            )
            assertTrue(
                "Stargate 12-o'clock primary chevron tick must be emphasized over secondary ticks",
                circularStrokes.lineStrokeWidths.first() > circularStrokes.lineStrokeWidths.last(),
            )
        }

        // Verify Cyberpunk stays on CHAMFERED_HUD with 10 chamfered blocks and 8 radial ticks
        composeRule.runOnUiThread {
            currentPack = LayoutPacks.CYBERPUNK
            layoutDirection = LayoutDirection.Ltr
            highContrast = false
            reducedMotion = false
            progressValue = 0.5f
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag(CHAMFERED_HUD_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(2)
        composeRule.onAllNodesWithTag(CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(2)
        val cyberCircularStrokes = recordCanvasStrokeWidths(
            tag = CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG,
            size = Size(40f, 40f),
        )
        assertEquals(
            "Cyberpunk circular progress must retain 8 radial ticks at 45-degree intervals",
            8,
            cyberCircularStrokes.lineStrokeWidths.size,
        )
    }

    @Test
    fun terminalSegmentedBlocksProgressUsesWireframeBordersAndSeparatesCircularArcs() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        val palettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )
        for (pack in terminalPacks) {
            for (palette in palettes) {
                for (highContrast in listOf(false, true)) {
                    val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, scheme, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                    val floor = ColorContrast.chromeFloor(highContrast)
                    val ctx = "${pack.key}/${palette.key} highContrast=$highContrast"

                    val linearBorderSeed = resolveSegmentedBlocksLinearBorderColor(
                        look = look,
                        colorScheme = scheme,
                        trackOutline = extra.trackOutline,
                    )
                    assertEquals(
                        "Terminal linear segmented progress must seed border from wireframeInactiveBorderColor for $ctx",
                        look.wireframeInactiveBorderColor(scheme),
                        linearBorderSeed,
                    )
                    val linearColors = resolveSkinProgressColors(
                        colorScheme = scheme,
                        specularHighlight = extra.specularHighlight,
                        color = scheme.primary,
                        trackColor = extra.trackFill,
                        borderColor = linearBorderSeed,
                        highContrast = highContrast,
                        glassEnabled = false,
                    )
                    assertTrue(
                        "Linear wireframe border vs track contrast must meet $floor for $ctx",
                        ColorContrast.contrastRatio(linearColors.trackBorder, linearColors.trackFill) >= floor - 0.05,
                    )
                    assertTrue(
                        "Linear wireframe border vs surface contrast must meet $floor for $ctx",
                        ColorContrast.contrastRatio(linearColors.trackBorder, scheme.surface.copy(alpha = 1f)) >= floor - 0.05,
                    )

                    val circularBorderSeed = resolveSegmentedBlocksCircularBorderColor(
                        look = look,
                        colorScheme = scheme,
                        trackColor = extra.trackFill,
                        trackOutline = extra.trackOutline,
                    )
                    val circularColors = resolveSkinProgressColors(
                        colorScheme = scheme,
                        specularHighlight = extra.specularHighlight,
                        color = scheme.primary,
                        trackColor = extra.trackFill,
                        borderColor = circularBorderSeed,
                        highContrast = highContrast,
                        glassEnabled = false,
                    )
                    assertTrue(
                        "Circular active arc vs surface contrast must meet $floor for $ctx",
                        ColorContrast.contrastRatio(circularColors.activeFill, scheme.surface.copy(alpha = 1f)) >= floor - 0.05,
                    )
                    assertTrue(
                        "Circular inactive arc vs surface contrast must meet $floor for $ctx",
                        ColorContrast.contrastRatio(circularColors.trackBorder, scheme.surface.copy(alpha = 1f)) >= floor - 0.05,
                    )
                    assertNotEquals(
                        "Circular inactive arc color must remain distinct from activeFill for $ctx",
                        circularColors.activeFill,
                        circularColors.trackBorder,
                    )
                }
            }
        }

        // Behavioral Compose draw check: verify rendered linear strokes and circular arcs use resolved wireframe colors
        var activePack by mutableStateOf<LayoutPack>(LayoutPacks.TERMINAL)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedLinearColors by mutableStateOf<SkinProgressColors?>(null)
        var capturedCircularColors by mutableStateOf<SkinProgressColors?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
                highContrastOverride = false,
            ) {
                val look = LocalLinkpointLook.current
                val cs = androidx.compose.material3.MaterialTheme.colorScheme
                val lp = app.linkpoint.viewer.theme.LocalLinkpoint.current
                capturedLook = look
                capturedLinearColors = resolveSkinProgressColors(
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    color = cs.primary,
                    trackColor = lp.trackFill,
                    borderColor = resolveSegmentedBlocksLinearBorderColor(look, cs, lp.trackOutline),
                    highContrast = false,
                    glassEnabled = false,
                )
                capturedCircularColors = resolveSkinProgressColors(
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    color = cs.primary,
                    trackColor = lp.trackFill,
                    borderColor = resolveSegmentedBlocksCircularBorderColor(look, cs, lp.trackFill, lp.trackOutline),
                    highContrast = false,
                    glassEnabled = false,
                )
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedLinearProgressIndicator(
                        progress = { 0.5f },
                        modifier = Modifier.fillMaxWidth().testTag("terminal_seg_linear"),
                    )
                    ThemedCircularProgressIndicator(
                        progress = { 0.5f },
                        modifier = Modifier.size(40.dp).testTag("terminal_seg_circular"),
                    )
                }
            }
        }

        for (pack in terminalPacks) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()
            val expectedLinear = requireNotNull(capturedLinearColors)
            val expectedCircular = requireNotNull(capturedCircularColors)
            assertEquals(app.linkpoint.viewer.theme.ChromeProfile.TERMINAL_CRT, requireNotNull(capturedLook).chromeProfile)

            val linearColorsDrawn = recordCanvasColors(
                tag = SEGMENTED_BLOCKS_LINEAR_PROGRESS_TAG,
                size = Size(240f, 12f),
            )
            assertTrue(
                "${pack.key} linear segmented progress must stroke unfilled blocks with wireframe trackBorder",
                linearColorsDrawn.rectStrokeColors.contains(expectedLinear.trackBorder),
            )

            val circularColorsDrawn = recordCanvasColors(
                tag = SEGMENTED_BLOCKS_CIRCULAR_PROGRESS_TAG,
                size = Size(40f, 40f),
            )
            assertTrue(
                "${pack.key} circular segmented progress must draw active arcs with activeFill",
                circularColorsDrawn.arcColors.contains(expectedCircular.activeFill),
            )
            assertTrue(
                "${pack.key} circular segmented progress must draw inactive arcs with blended wireframe trackBorder",
                circularColorsDrawn.arcColors.contains(expectedCircular.trackBorder),
            )
            assertNotEquals(expectedCircular.activeFill, expectedCircular.trackBorder)
        }
    }

    @Test
    fun collapsedLocalLinkpointMotionRendersStaticIndeterminateGeometryWithoutOsReducedMotion() {
        var currentPack by mutableStateOf<LayoutPack>(LayoutPacks.M3_EXPRESSIVE)
        var currentMotion by mutableStateOf(
            MotionResolver.resolve(MotionProfile.STANDARD, powerOrThermalSuspended = true),
        )
        var capturedActiveFill by mutableStateOf<Color?>(null)
        val palette = Palettes.ALL.first()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides false,
                LocalDecorativeMotionAllowed provides true,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = currentPack,
                    highContrastOverride = false,
                ) {
                    val cs = androidx.compose.material3.MaterialTheme.colorScheme
                    val lp = app.linkpoint.viewer.theme.LocalLinkpoint.current
                    capturedActiveFill = resolveSkinProgressColors(
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        color = cs.primary,
                        trackColor = lp.trackFill,
                        borderColor = lp.trackOutline,
                        highContrast = false,
                        glassEnabled = false,
                    ).activeFill
                    CompositionLocalProvider(LocalLinkpointMotion provides currentMotion) {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                            ThemedLinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().testTag("collapsed_lin_indet"),
                            )
                            ThemedCircularProgressIndicator(
                                modifier = Modifier.size(40.dp).testTag("collapsed_circ_indet"),
                            )
                        }
                    }
                }
            }
        }

        val collapsedMotions = listOf(
            "powerOrThermalSuspended" to MotionResolver.resolve(
                MotionProfile.STANDARD,
                powerOrThermalSuspended = true,
            ),
            "MotionProfile.REDUCED" to MotionResolver.resolve(MotionProfile.REDUCED),
        )

        val continuousLinearPacks = listOf(
            LayoutPacks.M3_EXPRESSIVE to SOFT_ROUNDED_LINEAR_PROGRESS_TAG,
            LayoutPacks.LIQUID_GLASS to GLASS_SPECULAR_LINEAR_PROGRESS_TAG,
            LayoutPacks.SWISS to HAIRLINE_RULE_LINEAR_PROGRESS_TAG,
            LayoutPacks.BRUTALIST to SHARP_BLOCK_LINEAR_PROGRESS_TAG,
        )
        val arcCircularPacks = listOf(
            LayoutPacks.M3_EXPRESSIVE to SOFT_ROUNDED_CIRCULAR_PROGRESS_TAG,
            LayoutPacks.SKEUOMORPH to SKEUOMORPH_CIRCULAR_PROGRESS_TAG,
            LayoutPacks.LIQUID_GLASS to GLASS_SPECULAR_CIRCULAR_PROGRESS_TAG,
            LayoutPacks.SWISS to HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG,
            LayoutPacks.BRUTALIST to SHARP_BLOCK_CIRCULAR_PROGRESS_TAG,
            LayoutPacks.CYBERPUNK to CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG,
            LayoutPacks.STARGATE to STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG,
        )
        val segmentedCircularPacks = listOf(
            LayoutPacks.TERMINAL to SEGMENTED_BLOCKS_CIRCULAR_PROGRESS_TAG,
            LayoutPacks.LCARS to SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG,
        )

        val linearWidthPx = 240f
        val expectedStaticWidthPx = linearWidthPx * 0.34f
        val expectedStaticLeftPx = (linearWidthPx - expectedStaticWidthPx) / 2f

        for ((motionLabel, collapsedMotion) in collapsedMotions) {
            for ((pack, linearTag) in continuousLinearPacks) {
                composeRule.runOnUiThread {
                    currentPack = pack
                    currentMotion = collapsedMotion
                }
                composeRule.waitForIdle()

                assertEquals(
                    ProgressBarRangeInfo.Indeterminate,
                    composeRule.onNodeWithTag("collapsed_lin_indet").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
                )
                val geometry = recordProgressGeometry(
                    tag = linearTag,
                    size = Size(linearWidthPx, 10f),
                )
                val activeFillColor = requireNotNull(capturedActiveFill)
                val activeFills = geometry.filledHorizontalSpans.filter { it.color == activeFillColor }
                assertTrue(
                    "${pack.key} ($motionLabel) must draw a visible centered 34% linear fill instead of 0px (spans=$activeFills)",
                    activeFills.any { span ->
                        kotlin.math.abs(span.widthPx - expectedStaticWidthPx) <= 1.5f &&
                            kotlin.math.abs(span.leftPx - expectedStaticLeftPx) <= 1.5f
                    },
                )
            }

            for ((pack, circularTag) in arcCircularPacks) {
                composeRule.runOnUiThread {
                    currentPack = pack
                    currentMotion = collapsedMotion
                }
                composeRule.waitForIdle()

                assertEquals(
                    ProgressBarRangeInfo.Indeterminate,
                    composeRule.onNodeWithTag("collapsed_circ_indet").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
                )
                val geometry = recordProgressGeometry(
                    tag = circularTag,
                    size = Size(40f, 40f),
                )
                assertTrue(
                    "${pack.key} ($motionLabel) must draw static 240-degree arc (arcs=${geometry.arcs})",
                    geometry.arcs.any { arc ->
                        kotlin.math.abs(arc.startAngle - (-90f)) <= 0.5f &&
                            kotlin.math.abs(arc.sweepAngle - 240f) <= 0.5f
                    },
                )
                assertTrue(
                    "${pack.key} ($motionLabel) must not freeze at the 110-degree animated arc (arcs=${geometry.arcs})",
                    geometry.arcs.none { arc ->
                        kotlin.math.abs(arc.sweepAngle - 110f) <= 0.5f
                    },
                )
            }

            for ((pack, circularTag) in segmentedCircularPacks) {
                composeRule.runOnUiThread {
                    currentPack = pack
                    currentMotion = collapsedMotion
                }
                composeRule.waitForIdle()

                val geometry = recordProgressGeometry(
                    tag = circularTag,
                    size = Size(40f, 40f),
                )
                val activeFillColor = requireNotNull(capturedActiveFill)
                val activeArcCount = geometry.arcs.count { it.color == activeFillColor }
                assertEquals(
                    "${pack.key} ($motionLabel) segmented circular indicator must draw 4 static reduced-motion segments (not 3 animated segments)",
                    4,
                    activeArcCount,
                )
            }
        }

        // Verify dynamic recovery when LocalLinkpointMotion transitions from collapsed back to active
        composeRule.runOnUiThread {
            currentPack = LayoutPacks.M3_EXPRESSIVE
            currentMotion = MotionResolver.resolve(MotionProfile.EXPRESSIVE)
        }
        composeRule.waitForIdle()
        val resumedGeometry = recordProgressGeometry(
            tag = SOFT_ROUNDED_CIRCULAR_PROGRESS_TAG,
            size = Size(40f, 40f),
        )
        assertTrue(
            "M3_EXPRESSIVE circular indicator should resume animated 110-degree arc when motion recovers (arcs=${resumedGeometry.arcs})",
            resumedGeometry.arcs.any { arc ->
                kotlin.math.abs(arc.sweepAngle - 110f) <= 0.5f
            },
        )
    }

    private data class RecordedFillSpan(
        val leftPx: Float,
        val widthPx: Float,
        val color: Color,
    )

    private data class RecordedArc(
        val startAngle: Float,
        val sweepAngle: Float,
        val color: Color,
    )

    private data class RecordedProgressGeometry(
        val filledHorizontalSpans: List<RecordedFillSpan>,
        val arcs: List<RecordedArc>,
    )

    @Suppress("UNCHECKED_CAST")
    private fun recordProgressGeometry(
        tag: String,
        size: Size,
    ): RecordedProgressGeometry {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val onDraw = node.layoutInfo.getModifierInfo().firstNotNullOfOrNull { info ->
            val mod = info.modifier
            if (mod.javaClass.simpleName != "DrawBehindElement") return@firstNotNullOfOrNull null
            val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@firstNotNullOfOrNull null
            onDrawField.isAccessible = true
            onDrawField.get(mod) as? (DrawScope.() -> Unit)
        }
        val drawBlock = requireNotNull(onDraw) {
            "Expected DrawBehindElement on tag='$tag'"
        }
        val spans = mutableListOf<RecordedFillSpan>()
        val arcs = mutableListOf<RecordedArc>()
        val delegate = ComposeCanvas(android.graphics.Canvas())
        val recordingCanvas = object : ComposeCanvas by delegate {
            override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
                if (paint.style == PaintingStyle.Fill) {
                    spans += RecordedFillSpan(leftPx = left, widthPx = right - left, color = paint.color)
                }
            }

            override fun drawPath(path: androidx.compose.ui.graphics.Path, paint: Paint) {
                if (paint.style == PaintingStyle.Fill) {
                    val bounds = path.getBounds()
                    spans += RecordedFillSpan(leftPx = bounds.left, widthPx = bounds.width, color = paint.color)
                }
            }

            override fun drawArc(
                left: Float,
                top: Float,
                right: Float,
                bottom: Float,
                startAngle: Float,
                sweepAngle: Float,
                useCenter: Boolean,
                paint: Paint,
            ) {
                arcs += RecordedArc(startAngle = startAngle, sweepAngle = sweepAngle, color = paint.color)
            }
        }
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = recordingCanvas,
            size = size,
            block = drawBlock,
        )
        return RecordedProgressGeometry(
            filledHorizontalSpans = spans,
            arcs = arcs,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun recordCanvasPathCount(
        tag: String,
        size: Size,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ): Int {
        val node = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)[0].fetchSemanticsNode()
        val onDraw = node.layoutInfo.getModifierInfo().firstNotNullOfOrNull { info ->
            val mod = info.modifier
            if (mod.javaClass.simpleName != "DrawBehindElement") return@firstNotNullOfOrNull null
            val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@firstNotNullOfOrNull null
            onDrawField.isAccessible = true
            onDrawField.get(mod) as? (DrawScope.() -> Unit)
        }
        val drawBlock = requireNotNull(onDraw) {
            "Expected DrawBehindElement on tag='$tag'"
        }
        var pathCount = 0
        val delegate = ComposeCanvas(android.graphics.Canvas())
        val recordingCanvas = object : ComposeCanvas by delegate {
            override fun drawPath(path: androidx.compose.ui.graphics.Path, paint: Paint) {
                pathCount += 1
            }
        }
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = layoutDirection,
            canvas = recordingCanvas,
            size = size,
            block = drawBlock,
        )
        return pathCount
    }

    private data class RecordedCanvasColors(
        val rectStrokeColors: List<Color>,
        val arcColors: List<Color>,
    )

    @Suppress("UNCHECKED_CAST")
    private fun recordCanvasColors(tag: String, size: Size): RecordedCanvasColors {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val onDraw = node.layoutInfo.getModifierInfo().firstNotNullOfOrNull { info ->
            val mod = info.modifier
            if (mod.javaClass.simpleName != "DrawBehindElement") return@firstNotNullOfOrNull null
            val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@firstNotNullOfOrNull null
            onDrawField.isAccessible = true
            onDrawField.get(mod) as? (DrawScope.() -> Unit)
        }
        val drawBlock = requireNotNull(onDraw) {
            "Expected DrawBehindElement on tag='$tag'"
        }
        val rectStrokeColors = mutableListOf<Color>()
        val arcColors = mutableListOf<Color>()
        val delegate = ComposeCanvas(android.graphics.Canvas())
        val recordingCanvas = object : ComposeCanvas by delegate {
            override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
                if (paint.style == PaintingStyle.Stroke) {
                    rectStrokeColors += paint.color
                }
            }

            override fun drawArc(
                left: Float,
                top: Float,
                right: Float,
                bottom: Float,
                startAngle: Float,
                sweepAngle: Float,
                useCenter: Boolean,
                paint: Paint,
            ) {
                arcColors += paint.color
            }
        }
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = recordingCanvas,
            size = size,
            block = drawBlock,
        )
        return RecordedCanvasColors(
            rectStrokeColors = rectStrokeColors,
            arcColors = arcColors,
        )
    }

    private data class RecordedCanvasStrokes(
        val lineStrokeWidths: List<Float>,
        val circleStrokeWidths: List<Float>,
    )

    @Suppress("UNCHECKED_CAST")
    private fun recordCanvasStrokeWidths(tag: String, size: Size): RecordedCanvasStrokes {
        val node = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)[0].fetchSemanticsNode()
        val onDraw = node.layoutInfo.getModifierInfo().firstNotNullOfOrNull { info ->
            val mod = info.modifier
            if (mod.javaClass.simpleName != "DrawBehindElement") return@firstNotNullOfOrNull null
            val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@firstNotNullOfOrNull null
            onDrawField.isAccessible = true
            onDrawField.get(mod) as? (DrawScope.() -> Unit)
        }
        val drawBlock = requireNotNull(onDraw) {
            "Expected DrawBehindElement on tag='$tag'"
        }
        val lineWidths = mutableListOf<Float>()
        val circleWidths = mutableListOf<Float>()
        val delegate = ComposeCanvas(android.graphics.Canvas())
        val recordingCanvas = object : ComposeCanvas by delegate {
            override fun drawLine(p1: Offset, p2: Offset, paint: Paint) {
                lineWidths += paint.strokeWidth
            }

            override fun drawCircle(center: Offset, radius: Float, paint: Paint) {
                circleWidths += paint.strokeWidth
            }
        }
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = recordingCanvas,
            size = size,
            block = drawBlock,
        )
        return RecordedCanvasStrokes(
            lineStrokeWidths = lineWidths,
            circleStrokeWidths = circleWidths,
        )
    }

    @Test
    fun standaloneThemedCircularProgressIndicatorExposesIndeterminatePoliteSemanticsAndAllowsNullOverride() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.ALL.first()) {
                Column {
                    ThemedCircularProgressIndicator(
                        modifier = Modifier.size(18.dp).testTag("standalone_circular_progress"),
                    )
                    ThemedCircularProgressIndicator(
                        modifier = Modifier.size(16.dp).testTag("inline_button_circular_progress"),
                        contentDescription = null,
                    )
                }
            }
        }

        val standaloneNode = composeRule.onNodeWithTag("standalone_circular_progress")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            ProgressBarRangeInfo.Indeterminate,
            standaloneNode.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(
            LiveRegionMode.Polite,
            standaloneNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val standaloneDescriptions = standaloneNode.config.getOrNull(SemanticsProperties.ContentDescription)
        assertTrue(
            "Standalone ThemedCircularProgressIndicator must expose a non-blank localized contentDescription",
            !standaloneDescriptions.isNullOrEmpty() && standaloneDescriptions.first().isNotBlank(),
        )

        val inlineNode = composeRule.onNodeWithTag("inline_button_circular_progress")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            ProgressBarRangeInfo.Indeterminate,
            inlineNode.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertNull(
            "Inline ThemedCircularProgressIndicator(contentDescription = null) should omit ContentDescription",
            inlineNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertNull(
            "Inline ThemedCircularProgressIndicator(contentDescription = null) should omit LiveRegion",
            inlineNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )
    }

    @Test
    fun boundedTestDefaultAllowsIndeterminateThemedCircularProgressToSettleOnWaitForIdle() {
        val packsToVerify = listOf(
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.WIN95,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LCARS,
            LayoutPacks.PIP_BOY,
            LayoutPacks.LIQUID_GLASS,
        )
        composeRule.setContent {
            Column {
                for (pack in packsToVerify) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                        ThemedCircularProgressIndicator(
                            modifier = Modifier.size(16.dp).testTag("bounded_circular_${pack.key}"),
                            contentDescription = null,
                        )
                    }
                }
            }
        }

        // Must settle cleanly with mainClock.autoAdvance = true (default) because
        // TestViewerUiComponentsApp sets CrystalLoaderDefaults.defaultBounded = true.
        composeRule.waitForIdle()
        for (pack in packsToVerify) {
            composeRule.onNodeWithTag("bounded_circular_${pack.key}").assertIsDisplayed()
        }
    }

    @Test
    fun resolveCircularProgressStrokePxScalesCompactIndicatorsCleanly() {
        val density = 2f
        val defaultStrokePx = 4f * density

        assertEquals(
            "14dp indicator should scale default stroke to 1.75dp",
            1.75f * density,
            resolveCircularProgressStrokePx(defaultStrokePx, 14f * density, density),
            0.01f,
        )
        assertEquals(
            "16dp indicator should scale default stroke to 2.0dp",
            2.0f * density,
            resolveCircularProgressStrokePx(defaultStrokePx, 16f * density, density),
            0.01f,
        )
        assertEquals(
            "20dp indicator should scale default stroke to 2.5dp",
            2.5f * density,
            resolveCircularProgressStrokePx(defaultStrokePx, 20f * density, density),
            0.01f,
        )
        assertEquals(
            "24dp indicator should preserve standard 4.0dp stroke",
            4.0f * density,
            resolveCircularProgressStrokePx(defaultStrokePx, 24f * density, density),
            0.01f,
        )
        assertEquals(
            "40dp indicator should preserve standard 4.0dp stroke",
            4.0f * density,
            resolveCircularProgressStrokePx(defaultStrokePx, 40f * density, density),
            0.01f,
        )
    }
}
