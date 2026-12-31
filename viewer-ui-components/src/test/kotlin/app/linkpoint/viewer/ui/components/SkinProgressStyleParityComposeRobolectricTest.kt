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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SkinProgressStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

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
            NavChrome.STARGATE_COMMAND to SkinProgressStyle.CHAMFERED_HUD,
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
}
