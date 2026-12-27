package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_OUTGOING_FILL_MIN_SEPARATION
import app.linkpoint.viewer.ui.components.PIP_BOY_TERRAIN_SCRIM_ALPHA
import app.linkpoint.viewer.ui.components.pipBoyMapTerrainScrimColor
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive pure-JVM WCAG 2.1 AA contrast and fill-separation tests for
 * [app.linkpoint.viewer.ui.components.PipBoyRuntimeContrastTokens] across `pipboy_manual`,
 * `pipboy_green`, and every canonical palette in [Palettes.ALL].
 */
class PipBoyRuntimeContrastTokensTest {

    @Test
    fun pipBoyManualAndGreenMeetAllRuntimeContrastAndFillSeparationTargets() {
        val manual = Palettes.byKey("pipboy_manual")
        val green = Palettes.byKey("pipboy_green")
        assertNotNull("Expected canonical pipboy_manual palette", manual)
        assertNotNull("Expected canonical pipboy_green palette", green)

        for (palette in listOf(manual, green)) {
            assertPaletteRuntimeTokens(palette)
        }

        val manualCs = buildLinkpointColorScheme(manual, LayoutPacks.PIP_BOY)
        val manualLp = buildLinkpointExtraColors(manual, LayoutPacks.PIP_BOY)
        val manualTokens = resolvePipBoyRuntimeContrastTokens(
            colorScheme = manualCs,
            isLight = manualLp.isLight,
            trackOutline = manualLp.trackOutline,
        )
        assertEquals(
            "pipboy_manual map scrim must use light blueprint alpha instead of 0.72f cream veil",
            PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA,
            manualTokens.mapTerrainScrim.alpha,
            0.005f,
        )

        val greenCs = buildLinkpointColorScheme(green, LayoutPacks.PIP_BOY)
        val greenLp = buildLinkpointExtraColors(green, LayoutPacks.PIP_BOY)
        val greenTokens = resolvePipBoyRuntimeContrastTokens(
            colorScheme = greenCs,
            isLight = greenLp.isLight,
            trackOutline = greenLp.trackOutline,
        )
        assertEquals(
            "pipboy_green map scrim must preserve dark 0.72f phosphor scrim alpha",
            PIP_BOY_TERRAIN_SCRIM_ALPHA,
            greenTokens.mapTerrainScrim.alpha,
            0.005f,
        )
    }

    @Test
    fun allFiveCanonicalPipBoyPalettesMeetChromeContrastAndPreserveDarkPhosphorHierarchy() {
        val darkPipBoyKeys = listOf("pipboy_green", "pipboy_amber", "pipboy_blue", "pipboy_white")
        val allPipBoyKeys = darkPipBoyKeys + "pipboy_manual"

        for (key in allPipBoyKeys) {
            val palette = Palettes.byKey(key)
            assertNotNull("Expected canonical $key palette", palette)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
            val tokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = cs,
                isLight = lp.isLight,
                trackOutline = lp.trackOutline,
            )
            val surfaces = listOf(
                "background" to cs.background.copy(alpha = 1f),
                "surface" to cs.surface.copy(alpha = 1f),
                "surfaceContainerLow" to cs.surfaceContainerLow.copy(alpha = 1f),
            )
            val chromeTokens = listOf(
                "inactiveBorder" to tokens.inactiveBorder,
                "sectionDivider" to tokens.sectionDivider,
                "telemetryIdleBar" to tokens.telemetryIdleBar,
                "badgeBorder" to tokens.badgeBorder,
            )

            for ((tokenName, tokenColor) in chromeTokens) {
                for ((surfaceName, surfaceColor) in surfaces) {
                    val composited = ColorContrast.compositeOver(tokenColor, surfaceColor)
                    val ratio = ColorContrast.contrastRatio(composited, surfaceColor)
                    assertTrue(
                        "$key $tokenName contrast $ratio < 3.0 over $surfaceName",
                        ratio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
                if (key in darkPipBoyKeys) {
                    val primaryLum = ColorContrast.relativeLuminance(cs.primary.copy(alpha = 1f))
                    val tokenLum = ColorContrast.relativeLuminance(tokenColor.copy(alpha = 1f))
                    assertTrue(
                        "$key $tokenName (lum=$tokenLum) should remain dimmed below active primary (lum=$primaryLum)",
                        tokenLum < primaryLum,
                    )
                }
            }
        }
    }

    @Test
    fun allPalettesMeetPipBoyRuntimeContrastTokensAndTranscriptStyleContracts() {
        assertTrue(
            "Expected both light and dark palettes in Palettes.ALL",
            Palettes.ALL.any { it.light } && Palettes.ALL.any { !it.light },
        )
        for (palette in Palettes.ALL) {
            assertPaletteRuntimeTokens(palette)
        }
    }

    @Test
    fun allPalettesMeetPipBoyHighContrastRuntimeTokensAndTacticalAccentFloors() {
        for (palette in Palettes.ALL) {
            val defaultCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val defaultLp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, defaultCs)
            val defaultTokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = defaultCs,
                isLight = defaultLp.isLight,
                trackOutline = defaultLp.trackOutline,
            )
            val explicitFalseTokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = defaultCs,
                isLight = defaultLp.isLight,
                trackOutline = defaultLp.trackOutline,
                highContrast = false,
            )
            assertEquals(
                "${palette.key} highContrast=false runtime tokens must match default bit-for-bit",
                defaultTokens,
                explicitFalseTokens,
            )

            val defaultAccent = resolvePipBoyTacticalAccentColor(
                accentColor = defaultCs.primary,
                surfaceBackground = defaultCs.background,
            )
            val explicitFalseAccent = resolvePipBoyTacticalAccentColor(
                accentColor = defaultCs.primary,
                surfaceBackground = defaultCs.background,
                highContrast = false,
            )
            assertEquals(
                "${palette.key} highContrast=false tactical accent must match default bit-for-bit",
                defaultAccent,
                explicitFalseAccent,
            )

            val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = true)
            val hcLp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(LayoutPacks.PIP_BOY, hcCs, hcLp, highContrast = true)
            val hcTokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = hcCs,
                isLight = hcLp.isLight,
                trackOutline = hcLp.trackOutline,
                highContrast = true,
            )
            val bg = hcCs.background.copy(alpha = 1f)

            for ((label, border) in listOf(
                "incomingRowBorder" to hcTokens.incomingRowBorder,
                "outgoingHistoricalRowBorder" to hcTokens.outgoingHistoricalRowBorder,
                "outgoingLiveRowBorder" to hcTokens.outgoingLiveRowBorder,
                "composerBorder" to hcTokens.composerBorder,
            )) {
                val ratio = ColorContrast.contrastRatio(ColorContrast.compositeOver(border, bg), bg)
                assertTrue(
                    "${palette.key} high-contrast $label contrast $ratio < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}",
                    ratio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }

            val chromeSurfaces = listOf(
                "background" to bg,
                "surface" to hcCs.surface.copy(alpha = 1f),
                "surfaceContainerLow" to hcCs.surfaceContainerLow.copy(alpha = 1f),
            )
            for ((label, chromeColor) in listOf(
                "inactiveBorder" to hcTokens.inactiveBorder,
                "sectionDivider" to hcTokens.sectionDivider,
                "telemetryIdleBar" to hcTokens.telemetryIdleBar,
                "badgeBorder" to hcTokens.badgeBorder,
            )) {
                for ((surfaceLabel, surfaceColor) in chromeSurfaces) {
                    val ratio = ColorContrast.contrastRatio(
                        ColorContrast.compositeOver(chromeColor, surfaceColor),
                        surfaceColor,
                    )
                    assertTrue(
                        "${palette.key} high-contrast $label contrast $ratio < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME} over $surfaceLabel",
                        ratio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )
                }
            }

            for (surface in listOf(
                bg,
                hcTokens.incomingHistoricalRowFill,
                hcTokens.outgoingHistoricalRowFill,
                hcTokens.outgoingLiveRowFill,
            )) {
                val liveRatio = ColorContrast.contrastRatio(hcTokens.timestampLiveColor, surface)
                assertTrue(
                    "${palette.key} high-contrast timestampLiveColor contrast $liveRatio < ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT}",
                    liveRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                val historicalRatio = ColorContrast.contrastRatio(hcTokens.timestampHistoricalColor, surface)
                assertTrue(
                    "${palette.key} high-contrast timestampHistoricalColor contrast $historicalRatio < ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT}",
                    historicalRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
            }

            val hcGaugeTint = hcCs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = true)
            for ((surfaceLabel, backdrop) in chromeSurfaces) {
                val cellBg = ColorContrast.compositeOver(hcGaugeTint, backdrop)
                val emptyContrast = ColorContrast.contrastRatio(hcTokens.linkGaugeEmptyBar, cellBg)
                assertTrue(
                    "${palette.key} high-contrast linkGaugeEmptyBar contrast $emptyContrast < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME} over $surfaceLabel",
                    emptyContrast >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }

            val haloOpaque = hcTokens.scopeHalo.copy(alpha = 1f)
            for ((label, stroke) in listOf(
                "scopeCardinalTick" to hcTokens.scopeCardinalTick,
                "scopeMinorTick" to hcTokens.scopeMinorTick,
                "scopeCrosshair" to hcTokens.scopeCrosshair,
            )) {
                val haloContrast = ColorContrast.contrastRatio(stroke, haloOpaque)
                assertTrue(
                    "${palette.key} high-contrast $label contrast $haloContrast < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}",
                    haloContrast >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }

            for (surface in listOf(
                bg,
                hcCs.surfaceContainerLow.copy(alpha = 1f),
                hcLook.panelSurface.copy(alpha = 1f),
                hcLook.viewportOverlaySurface.copy(alpha = 1f),
            )) {
                val bracketAccent = resolvePipBoyTacticalAccentColor(
                    accentColor = hcCs.primary,
                    surfaceBackground = surface,
                    highContrast = true,
                )
                val ratio = ColorContrast.contrastRatio(bracketAccent, surface)
                assertTrue(
                    "${palette.key} high-contrast tactical accent contrast $ratio < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}",
                    ratio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }
        }
    }

    @Test
    fun pipBoyMapTerrainScrimAdaptsToLuminanceWithoutBreakingDarkDefault() {
        val darkBg = Color(0xFF021207)
        val lightBg = Color(0xFFF5F2E6)

        val darkScrim = pipBoyMapTerrainScrimColor(isPipBoy = true, background = darkBg)
        val lightScrim = pipBoyMapTerrainScrimColor(isPipBoy = true, background = lightBg)

        assertEquals(PIP_BOY_TERRAIN_SCRIM_ALPHA, darkScrim.alpha, 0.005f)
        assertEquals(PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA, lightScrim.alpha, 0.005f)
        assertTrue("Light scrim alpha must be substantially lower than dark scrim alpha", lightScrim.alpha < 0.40f)
    }

    private fun assertPaletteRuntimeTokens(palette: app.linkpoint.viewer.theme.PaletteDef) {
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
        val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp)
        val tokens = resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
        )
        val bg = cs.background.copy(alpha = 1f)

        // 1. Terminal log row borders and composer CRT border >= 3.0:1 against cs.background
        for ((label, border) in listOf(
            "incomingRowBorder" to tokens.incomingRowBorder,
            "outgoingHistoricalRowBorder" to tokens.outgoingHistoricalRowBorder,
            "outgoingLiveRowBorder" to tokens.outgoingLiveRowBorder,
            "composerBorder" to tokens.composerBorder,
        )) {
            val composited = ColorContrast.compositeOver(border, bg)
            val ratio = ColorContrast.contrastRatio(composited, bg)
            assertTrue(
                "${palette.key} $label contrast $ratio < 3.0",
                ratio >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        // 1b. Shared Pip-Boy chrome tokens >= 3.0:1 against opaque background, surface, and surfaceContainerLow
        val chromeSurfaces = listOf(
            "background" to bg,
            "surface" to cs.surface.copy(alpha = 1f),
            "surfaceContainerLow" to cs.surfaceContainerLow.copy(alpha = 1f),
        )
        for ((label, chromeColor) in listOf(
            "inactiveBorder" to tokens.inactiveBorder,
            "sectionDivider" to tokens.sectionDivider,
            "telemetryIdleBar" to tokens.telemetryIdleBar,
            "badgeBorder" to tokens.badgeBorder,
        )) {
            for ((surfaceLabel, surfaceColor) in chromeSurfaces) {
                val composited = ColorContrast.compositeOver(chromeColor, surfaceColor)
                val ratio = ColorContrast.contrastRatio(composited, surfaceColor)
                assertTrue(
                    "${palette.key} $label contrast $ratio < 3.0 over $surfaceLabel",
                    ratio >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }

        // 2. Outgoing terminal row fills >= 1.20:1 luminance separation and >= 4.5:1 body text contrast
        for ((label, fill) in listOf(
            "outgoingHistoricalRowFill" to tokens.outgoingHistoricalRowFill,
            "outgoingLiveRowFill" to tokens.outgoingLiveRowFill,
        )) {
            val composited = ColorContrast.compositeOver(fill, bg)
            val sep = ColorContrast.contrastRatio(composited, bg)
            assertTrue(
                "${palette.key} $label separation $sep < $PIP_BOY_OUTGOING_FILL_MIN_SEPARATION",
                sep >= PIP_BOY_OUTGOING_FILL_MIN_SEPARATION,
            )
            val textContrast = ColorContrast.contrastRatio(cs.onSurface.copy(alpha = 1f), composited)
            assertTrue(
                "${palette.key} onSurface on $label contrast $textContrast < 4.5",
                textContrast >= ColorContrast.WCAG_AA_TEXT,
            )
        }

        // 3. Timestamps >= 4.5:1 against background and outgoing fills
        for (surface in listOf(bg, tokens.outgoingHistoricalRowFill, tokens.outgoingLiveRowFill)) {
            assertTrue(
                "${palette.key} timestampLiveColor contrast < 4.5",
                ColorContrast.contrastRatio(tokens.timestampLiveColor, surface) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${palette.key} timestampHistoricalColor contrast < 4.5",
                ColorContrast.contrastRatio(tokens.timestampHistoricalColor, surface) >= ColorContrast.WCAG_AA_TEXT,
            )
        }

        // 4. ChatTranscriptRowStyle resolves identical contrast-verified command-prompt fills & borders
        val alertStyle = KeywordAlertStyleResolver.resolve(
            style = KeywordHighlightStyle.AMBER,
            colorScheme = cs,
            linkpointColors = lp,
            baseSurface = bg,
        )
        for ((isOutgoing, isHistorical) in listOf(
            false to false,
            false to true,
            true to false,
            true to true,
        )) {
            val visuals = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = isHistorical,
                isOutgoing = isOutgoing,
                isActiveSearchMessage = false,
            )
            val borderColor = resolveTranscriptBubbleBorder(
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = isHistorical,
                isOutgoing = isOutgoing,
                isCommandPromptChrome = true,
            )
            val borderRatio = ColorContrast.contrastRatio(ColorContrast.compositeOver(borderColor, bg), bg)
            assertTrue(
                "${palette.key} transcript border(out=$isOutgoing, hist=$isHistorical) contrast $borderRatio < 3.0",
                borderRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            if (isOutgoing) {
                val fillSep = ColorContrast.contrastRatio(
                    ColorContrast.compositeOver(visuals.surfaceStyle.containerColor, bg),
                    bg,
                )
                assertTrue(
                    "${palette.key} transcript fill(out=true, hist=$isHistorical) sep $fillSep < 1.20",
                    fillSep >= PIP_BOY_OUTGOING_FILL_MIN_SEPARATION,
                )
            }
        }

        // 5. Link gauge empty bar >= 3.0:1 over subtleContainerTint(PRIMARY) and distinct from filled primary
        val gaugeTint = cs.subtleContainerTint(ContainerTone.PRIMARY)
        for (backdrop in listOf(bg, cs.surface.copy(alpha = 1f), cs.surfaceContainerLow.copy(alpha = 1f))) {
            val cellBg = ColorContrast.compositeOver(gaugeTint, backdrop)
            val emptyContrast = ColorContrast.contrastRatio(tokens.linkGaugeEmptyBar, cellBg)
            assertTrue(
                "${palette.key} linkGaugeEmptyBar contrast $emptyContrast < 3.0 over gauge cell",
                emptyContrast >= ColorContrast.WCAG_AA_CHROME,
            )
        }
        assertNotEquals(
            "${palette.key} linkGaugeEmptyBar must stay distinct from filled cs.primary bar",
            cs.primary.copy(alpha = 1f),
            tokens.linkGaugeEmptyBar.copy(alpha = 1f),
        )

        // 6. Map terrain scrim luminance-awareness
        val expectedScrimAlpha = if (lp.isLight) PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA else PIP_BOY_TERRAIN_SCRIM_ALPHA
        assertEquals(
            "${palette.key} mapTerrainScrim alpha mismatch",
            expectedScrimAlpha,
            tokens.mapTerrainScrim.alpha,
            0.005f,
        )

        // 7. Radar scope cardinal ticks, minor ticks, and crosshairs >= 3.0:1 over scopeHalo
        //    (drawn behind every stroke over dark, mid-tone, and light terrain samples)
        val haloOpaque = tokens.scopeHalo.copy(alpha = 1f)
        val terrainSamples = listOf(
            Color(0xFF101820), // dark terrain / water
            Color(0xFF6B7B5E), // mid-tone foliage terrain
            Color(0xFFE8E4D8), // light sand / snow terrain
        )
        for ((label, stroke) in listOf(
            "scopeCardinalTick" to tokens.scopeCardinalTick,
            "scopeMinorTick" to tokens.scopeMinorTick,
            "scopeCrosshair" to tokens.scopeCrosshair,
        )) {
            val haloContrast = ColorContrast.contrastRatio(stroke, haloOpaque)
            assertTrue(
                "${palette.key} $label contrast $haloContrast < 3.0 against scopeHalo",
                haloContrast >= ColorContrast.WCAG_AA_CHROME,
            )
            // Verify the halo-backed stroke stays legible across dark, mid-tone, and light terrain
            for (terrain in terrainSamples) {
                val scrimmedTerrain = ColorContrast.compositeOver(tokens.mapTerrainScrim, terrain)
                val maxEdgeContrast = maxOf(
                    ColorContrast.contrastRatio(stroke, scrimmedTerrain),
                    ColorContrast.contrastRatio(haloOpaque, scrimmedTerrain),
                )
                assertTrue(
                    "${palette.key} $label + halo edge contrast $maxEdgeContrast too low over terrain $terrain",
                    maxEdgeContrast >= 1.72 && haloContrast >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }

        // 8. Corner bracket accent resolution >= 3.0:1 over all Pip-Boy panel/composer/toast surfaces
        for (surface in listOf(
            bg,
            cs.surfaceContainerLow.copy(alpha = 1f),
            look.panelSurface.copy(alpha = 1f),
            look.viewportOverlaySurface.copy(alpha = 1f),
        )) {
            val bracketAccent = resolvePipBoyTacticalAccentColor(
                accentColor = cs.primary,
                surfaceBackground = surface,
            )
            assertTrue(
                "${palette.key} corner bracket accent contrast < 3.0",
                ColorContrast.contrastRatio(bracketAccent, surface) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }
}
