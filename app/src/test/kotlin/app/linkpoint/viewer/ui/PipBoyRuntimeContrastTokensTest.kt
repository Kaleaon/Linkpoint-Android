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
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.PIP_BOY_CHAT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_OUTGOING_FILL_MIN_SEPARATION
import app.linkpoint.viewer.ui.components.PIP_BOY_SHOUT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_TERRAIN_SCRIM_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_WHISPER_RING_ALPHA
import app.linkpoint.viewer.ui.components.pipBoyMapTerrainScrimColor
import app.linkpoint.viewer.ui.components.pipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.resolvePipBoyRadarRingColors
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveSegmentedSelectorVisualTokens
import app.linkpoint.viewer.ui.components.resolveTerminalCrtBorderColor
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
            highContrast = false,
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
            highContrast = false,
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
                highContrast = false,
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
            highContrast = false,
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
                highContrast = false,
            )
            assertTrue(
                "${palette.key} corner bracket accent contrast < 3.0",
                ColorContrast.contrastRatio(bracketAccent, surface) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun allFiveCanonicalPipBoyPalettesMeetHighContrastFloorsAcrossAllSurfaces() {
        val allPipBoyKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )

        for (key in allPipBoyKeys) {
            val palette = Palettes.byKey(key)
            assertNotNull("Expected canonical $key palette", palette)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = true)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = true)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = true)
            val tokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = cs,
                isLight = lp.isLight,
                trackOutline = lp.trackOutline,
                highContrast = true,
            )
            val bg = cs.background.copy(alpha = 1f)
            val surface = cs.surface.copy(alpha = 1f)
            val surfaceLow = cs.surfaceContainerLow.copy(alpha = 1f)
            val chromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME
            val textFloor = ColorContrast.WCAG_HIGH_CONTRAST_TEXT

            // 1. Runtime row borders and composer border >= 4.5:1 against background
            for ((label, border) in listOf(
                "incomingRowBorder" to tokens.incomingRowBorder,
                "outgoingHistoricalRowBorder" to tokens.outgoingHistoricalRowBorder,
                "outgoingLiveRowBorder" to tokens.outgoingLiveRowBorder,
                "composerBorder" to tokens.composerBorder,
            )) {
                val ratio = ColorContrast.compositedContrastRatio(border, bg)
                assertTrue(
                    "$key HC $label contrast $ratio < $chromeFloor",
                    ratio >= chromeFloor,
                )
            }

            // 2. Shared chrome tokens >= 4.5:1 against background, surface, surfaceContainerLow
            val chromeSurfaces = listOf(
                "background" to bg,
                "surface" to surface,
                "surfaceContainerLow" to surfaceLow,
            )
            for ((label, chromeColor) in listOf(
                "inactiveBorder" to tokens.inactiveBorder,
                "sectionDivider" to tokens.sectionDivider,
                "telemetryIdleBar" to tokens.telemetryIdleBar,
                "badgeBorder" to tokens.badgeBorder,
            )) {
                for ((surfaceLabel, surfaceColor) in chromeSurfaces) {
                    val ratio = ColorContrast.compositedContrastRatio(chromeColor, surfaceColor)
                    assertTrue(
                        "$key HC $label contrast $ratio < $chromeFloor over $surfaceLabel",
                        ratio >= chromeFloor,
                    )
                }
            }

            // 3. Outgoing row fills >= 7.0:1 onSurface text contrast
            for ((label, fill) in listOf(
                "outgoingHistoricalRowFill" to tokens.outgoingHistoricalRowFill,
                "outgoingLiveRowFill" to tokens.outgoingLiveRowFill,
            )) {
                val composited = ColorContrast.compositeOver(fill, bg)
                val textContrast = ColorContrast.contrastRatio(cs.onSurface.copy(alpha = 1f), composited)
                assertTrue(
                    "$key HC onSurface on $label contrast $textContrast < $textFloor",
                    textContrast >= textFloor,
                )
            }

            // 4. Live and historical timestamps >= 7.0:1 across all row surfaces
            for (rowSurface in listOf(bg, tokens.incomingHistoricalRowFill, tokens.outgoingHistoricalRowFill, tokens.outgoingLiveRowFill)) {
                val liveRatio = ColorContrast.contrastRatio(tokens.timestampLiveColor, rowSurface)
                val histRatio = ColorContrast.contrastRatio(tokens.timestampHistoricalColor, rowSurface)
                assertTrue("$key HC timestampLiveColor contrast $liveRatio < $textFloor", liveRatio >= textFloor)
                assertTrue("$key HC timestampHistoricalColor contrast $histRatio < $textFloor", histRatio >= textFloor)
            }

            // 5. Link gauge empty bar >= 4.5:1 over high-contrast subtleContainerTint(PRIMARY)
            val gaugeTint = cs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = true)
            for ((surfaceLabel, backdrop) in chromeSurfaces) {
                val cellBg = ColorContrast.compositeOver(gaugeTint, backdrop)
                val ratio = ColorContrast.contrastRatio(tokens.linkGaugeEmptyBar, cellBg)
                assertTrue(
                    "$key HC linkGaugeEmptyBar contrast $ratio < $chromeFloor over $surfaceLabel",
                    ratio >= chromeFloor,
                )
            }

            // 6. Radar scope ticks and crosshair >= 4.5:1 over scopeHalo
            val scopeHalo = tokens.scopeHalo.copy(alpha = 1f)
            for ((label, stroke) in listOf(
                "scopeCardinalTick" to tokens.scopeCardinalTick,
                "scopeMinorTick" to tokens.scopeMinorTick,
                "scopeCrosshair" to tokens.scopeCrosshair,
            )) {
                val ratio = ColorContrast.contrastRatio(stroke, scopeHalo)
                assertTrue("$key HC $label contrast $ratio < $chromeFloor", ratio >= chromeFloor)
            }

            // 7. Telemetry gauge colors (border, filled, empty) >= 4.5:1
            val telemetrySurfaces = listOf(
                bg,
                surfaceLow,
                look.panelSurface.copy(alpha = 1f),
                look.viewportOverlaySurface.copy(alpha = 1f),
            )
            val telemetryAccents = listOf(cs.primary, lp.ok, lp.warn, cs.error, cs.onSurfaceVariant)
            for (telemetryBg in telemetrySurfaces) {
                for (accent in telemetryAccents) {
                    val telemetry = pipBoyTelemetryColors(
                        colorScheme = cs,
                        accentColor = accent,
                        surfaceBackground = telemetryBg,
                        highContrast = true,
                    )
                    assertTrue(
                        "$key HC telemetry border < $chromeFloor",
                        ColorContrast.contrastRatio(telemetry.border, telemetryBg) >= chromeFloor,
                    )
                    assertTrue(
                        "$key HC telemetry segmentFilled < $chromeFloor",
                        ColorContrast.contrastRatio(telemetry.segmentFilled, telemetryBg) >= chromeFloor,
                    )
                    assertTrue(
                        "$key HC telemetry segmentEmpty < $chromeFloor",
                        ColorContrast.compositedContrastRatio(telemetry.segmentEmpty, telemetryBg) >= chromeFloor,
                    )
                }
            }

            // 8. Tactical accent colors >= 4.5:1
            for (tacticalBg in telemetrySurfaces) {
                val tacticalAccent = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = tacticalBg,
                    highContrast = true,
                )
                val ratio = ColorContrast.contrastRatio(tacticalAccent, tacticalBg)
                assertTrue("$key HC tactical accent contrast $ratio < $chromeFloor", ratio >= chromeFloor)
            }

            // 9. TERMINAL_CRT panel border >= 4.5:1 over panelSurface
            val crtBorder = resolveTerminalCrtBorderColor(
                accentColor = cs.primary,
                panelSurface = look.panelSurface,
                chromeFloor = look.chromeFloor,
            )
            val crtRatio = ColorContrast.compositedContrastRatio(crtBorder, look.panelSurface)
            assertTrue("$key HC TERMINAL_CRT border contrast $crtRatio < $chromeFloor", crtRatio >= chromeFloor)

            // 10. Minimap shout & whisper rings >= 4.5:1 over both their halo and minimap backdrop
            val radarColors = resolveMinimapRadarContrastColors(
                colorScheme = cs,
                extra = lp,
                mapPalette = lp.mapCartographicPalette(),
                highContrast = true,
            )
            val shoutRing = resolvePipBoyMinimapRingColor(
                ringColor = radarColors.shoutRingColor,
                preferredAlpha = PIP_BOY_SHOUT_RING_ALPHA,
                ringHalo = radarColors.shoutRingHalo,
                minimapBackdrop = bg,
                highContrast = true,
            )
            val shoutOverHalo = ColorContrast.compositedContrastRatio(shoutRing, radarColors.shoutRingHalo)
            val shoutOverBg = ColorContrast.compositedContrastRatio(shoutRing, bg)
            assertTrue("$key HC shout ring over halo $shoutOverHalo < $chromeFloor", shoutOverHalo >= chromeFloor)
            assertTrue("$key HC shout ring over backdrop $shoutOverBg < $chromeFloor", shoutOverBg >= chromeFloor)

            val whisperRing = resolvePipBoyMinimapRingColor(
                ringColor = radarColors.whisperRingColor,
                preferredAlpha = PIP_BOY_WHISPER_RING_ALPHA,
                ringHalo = radarColors.whisperRingHalo,
                minimapBackdrop = bg,
                highContrast = true,
            )
            val whisperOverHalo = ColorContrast.compositedContrastRatio(whisperRing, radarColors.whisperRingHalo)
            val whisperOverBg = ColorContrast.compositedContrastRatio(whisperRing, bg)
            assertTrue("$key HC whisper ring over halo $whisperOverHalo < $chromeFloor", whisperOverHalo >= chromeFloor)
            assertTrue("$key HC whisper ring over backdrop $whisperOverBg < $chromeFloor", whisperOverBg >= chromeFloor)

            // 11. People Radar rings (>= 4.5:1), ring legends (>= 7.0:1), and elevation tags (>= 7.0:1)
            val radarSurface = look.tileSurface
            val radarRings = resolvePipBoyRadarRingColors(
                primary = cs.primary,
                okColor = lp.ok,
                tertiary = cs.tertiary,
                radarSurfaceColor = radarSurface,
                highContrast = true,
            )
            for ((ringLabel, ringColor) in listOf(
                "whisperRing" to radarRings.whisperRing,
                "chatRing" to radarRings.chatRing,
                "shoutRing" to radarRings.shoutRing,
            )) {
                val ratio = ColorContrast.compositedContrastRatio(ringColor, radarSurface)
                assertTrue("$key HC radar $ringLabel contrast $ratio < $chromeFloor", ratio >= chromeFloor)
            }
            val legendColors = resolveRadarRingLegendColors(
                primary = cs.primary,
                okColor = lp.ok,
                tertiary = cs.tertiary,
                legendSurfaceColor = cs.surfaceContainer,
                highContrast = true,
            )
            for ((legendLabel, legendColor) in listOf(
                "legendWhisper" to legendColors.whisper,
                "legendChat" to legendColors.chat,
                "legendShout" to legendColors.shout,
            )) {
                val ratio = ColorContrast.contrastRatio(legendColor, cs.surfaceContainer)
                assertTrue("$key HC $legendLabel contrast $ratio < $textFloor", ratio >= textFloor)
            }
            val elevColors = resolveRadarElevationTagColors(
                primary = cs.primary,
                error = cs.error,
                onSurfaceVariant = cs.onSurfaceVariant,
                radarSurfaceColor = radarSurface,
                highContrast = true,
            )
            for ((elevLabel, elevColor) in listOf(
                "positiveElev" to elevColors.positive,
                "negativeElev" to elevColors.negative,
                "levelElev" to elevColors.level,
            )) {
                val ratio = ColorContrast.contrastRatio(elevColor, radarSurface)
                assertTrue("$key HC $elevLabel contrast $ratio < $textFloor", ratio >= textFloor)
            }
        }
    }

    @Test
    fun standardModePipBoyManualShoutRingAndTerminalCrtBorderMeetWcagAaChrome() {
        val allPipBoyKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        for (key in allPipBoyKeys) {
            val palette = Palettes.byKey(key)
            assertNotNull("Expected canonical $key palette", palette)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = false)
            val bg = cs.background.copy(alpha = 1f)

            val crtBorder = resolveTerminalCrtBorderColor(
                accentColor = cs.primary,
                panelSurface = look.panelSurface,
                chromeFloor = look.chromeFloor,
            )
            val crtRatio = ColorContrast.compositedContrastRatio(crtBorder, look.panelSurface)
            assertTrue(
                "$key standard TERMINAL_CRT border contrast $crtRatio < ${ColorContrast.WCAG_AA_CHROME}",
                crtRatio >= ColorContrast.WCAG_AA_CHROME,
            )

            val radarColors = resolveMinimapRadarContrastColors(
                colorScheme = cs,
                extra = lp,
                mapPalette = lp.mapCartographicPalette(),
                highContrast = false,
            )
            val shoutRing = resolvePipBoyMinimapRingColor(
                ringColor = radarColors.shoutRingColor,
                preferredAlpha = PIP_BOY_SHOUT_RING_ALPHA,
                ringHalo = radarColors.shoutRingHalo,
                minimapBackdrop = bg,
                highContrast = false,
            )
            val shoutOverHalo = ColorContrast.compositedContrastRatio(shoutRing, radarColors.shoutRingHalo)
            val shoutOverBg = ColorContrast.compositedContrastRatio(shoutRing, bg)
            assertTrue(
                "$key standard shout ring over halo $shoutOverHalo < ${ColorContrast.WCAG_AA_CHROME}",
                shoutOverHalo >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$key standard shout ring over backdrop $shoutOverBg < ${ColorContrast.WCAG_AA_CHROME}",
                shoutOverBg >= ColorContrast.WCAG_AA_CHROME,
            )

            val whisperRing = resolvePipBoyMinimapRingColor(
                ringColor = radarColors.whisperRingColor,
                preferredAlpha = PIP_BOY_WHISPER_RING_ALPHA,
                ringHalo = radarColors.whisperRingHalo,
                minimapBackdrop = bg,
                highContrast = false,
            )
            val whisperOverHalo = ColorContrast.compositedContrastRatio(whisperRing, radarColors.whisperRingHalo)
            val whisperOverBg = ColorContrast.compositedContrastRatio(whisperRing, bg)
            assertTrue(
                "$key standard whisper ring over halo $whisperOverHalo < ${ColorContrast.WCAG_AA_CHROME}",
                whisperOverHalo >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$key standard whisper ring over backdrop $whisperOverBg < ${ColorContrast.WCAG_AA_CHROME}",
                whisperOverBg >= ColorContrast.WCAG_AA_CHROME,
            )

            val radarSurface = look.tileSurface
            val radarRings = resolvePipBoyRadarRingColors(
                primary = cs.primary,
                okColor = lp.ok,
                tertiary = cs.tertiary,
                radarSurfaceColor = radarSurface,
                highContrast = false,
            )
            for ((ringLabel, ringColor) in listOf(
                "whisperRing" to radarRings.whisperRing,
                "chatRing" to radarRings.chatRing,
                "shoutRing" to radarRings.shoutRing,
            )) {
                val ratio = ColorContrast.compositedContrastRatio(ringColor, radarSurface)
                assertTrue(
                    "$key standard radar $ringLabel contrast $ratio < ${ColorContrast.WCAG_AA_CHROME}",
                    ratio >= ColorContrast.WCAG_AA_CHROME,
                )
            }
            // Dark Pip-Boy palettes with >= 3.0:1 headroom preserve their dimmed phosphor composite untouched.
            if (!lp.isLight) {
                val expectedWhisper = ColorContrast.compositeOver(
                    cs.primary.copy(alpha = PIP_BOY_WHISPER_RING_ALPHA),
                    radarSurface,
                )
                if (ColorContrast.contrastRatio(expectedWhisper, radarSurface) >= ColorContrast.WCAG_AA_CHROME) {
                    assertEquals(
                        "$key standard whisper ring should preserve phosphor composite when headroom permits",
                        expectedWhisper,
                        radarRings.whisperRing,
                    )
                }
                val expectedChat = ColorContrast.compositeOver(
                    lp.ok.copy(alpha = PIP_BOY_CHAT_RING_ALPHA),
                    radarSurface,
                )
                if (ColorContrast.contrastRatio(expectedChat, radarSurface) >= ColorContrast.WCAG_AA_CHROME) {
                    assertEquals(
                        "$key standard chat ring should preserve phosphor composite when headroom permits",
                        expectedChat,
                        radarRings.chatRing,
                    )
                }
            }
            val legendColors = resolveRadarRingLegendColors(
                primary = cs.primary,
                okColor = lp.ok,
                tertiary = cs.tertiary,
                legendSurfaceColor = cs.surfaceContainer,
                highContrast = false,
            )
            for ((legendLabel, legendColor) in listOf(
                "legendWhisper" to legendColors.whisper,
                "legendChat" to legendColors.chat,
                "legendShout" to legendColors.shout,
            )) {
                val ratio = ColorContrast.contrastRatio(legendColor, cs.surfaceContainer)
                assertTrue(
                    "$key standard $legendLabel contrast $ratio < ${ColorContrast.WCAG_AA_TEXT}",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
            val elevColors = resolveRadarElevationTagColors(
                primary = cs.primary,
                error = cs.error,
                onSurfaceVariant = cs.onSurfaceVariant,
                radarSurfaceColor = radarSurface,
                highContrast = false,
            )
            for ((elevLabel, elevColor) in listOf(
                "positiveElev" to elevColors.positive,
                "negativeElev" to elevColors.negative,
                "levelElev" to elevColors.level,
            )) {
                val ratio = ColorContrast.contrastRatio(elevColor, radarSurface)
                assertTrue(
                    "$key standard $elevLabel contrast $ratio < ${ColorContrast.WCAG_AA_TEXT}",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun resolvePipBoyTacticalAccentColorMeetsFloorsAcrossCanonicalAndSyntheticAccents() {
        val allPipBoyKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val syntheticAccents = listOf(
            Color(0xFF2A3A2A),
            Color(0xFF555555),
            Color(0xFFB5C4B5),
            Color(0xFF8EA4B8),
        )
        val syntheticSurfaces = listOf(
            Color(0xFF0A120A),
            Color(0xFF202820),
            Color(0xFFF3EFE4),
        )

        for (highContrast in listOf(false, true)) {
            val floor = ColorContrast.chromeFloor(highContrast)
            for (key in allPipBoyKeys) {
                val palette = Palettes.byKey(key)
                assertNotNull("Expected canonical $key palette", palette)
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = highContrast)
                val surfaces = listOf(
                    cs.background.copy(alpha = 1f),
                    cs.surface.copy(alpha = 1f),
                    cs.surfaceContainerLow.copy(alpha = 1f),
                    look.panelSurface.copy(alpha = 1f),
                )
                for (surface in surfaces) {
                    for (accent in listOf(cs.primary, cs.secondary, cs.tertiary) + syntheticAccents) {
                        val resolved = resolvePipBoyTacticalAccentColor(
                            accentColor = accent,
                            surfaceBackground = surface,
                            highContrast = highContrast,
                        )
                        val ratio = ColorContrast.contrastRatio(resolved, surface)
                        assertTrue(
                            "$key (hc=$highContrast) tactical accent contrast $ratio < $floor",
                            ratio >= floor,
                        )
                    }
                }
            }
            for (surface in syntheticSurfaces) {
                for (accent in syntheticAccents) {
                    val resolved = resolvePipBoyTacticalAccentColor(
                        accentColor = accent,
                        surfaceBackground = surface,
                        highContrast = highContrast,
                    )
                    val ratio = ColorContrast.contrastRatio(resolved, surface)
                    assertTrue(
                        "synthetic (hc=$highContrast) tactical accent contrast $ratio < $floor",
                        ratio >= floor,
                    )
                }
            }
        }
    }

    @Test
    fun resolveSegmentedSelectorVisualTokensInPipBoyModeEnforcesStandardAndHighContrastFloors() {
        val allPipBoyKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (key in allPipBoyKeys) {
                val palette = Palettes.byKey(key)
                assertNotNull("Expected canonical $key palette", palette)
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = highContrast)
                val tokens = resolveSegmentedSelectorVisualTokens(
                    look = look,
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    glassEnabled = false,
                )

                val activeRatio = ColorContrast.contrastRatio(tokens.activeContent, tokens.activeContainer)
                assertTrue(
                    "$key (hc=$highContrast) segmented activeContent contrast $activeRatio < $textFloor",
                    activeRatio >= textFloor,
                )
                val inactiveRatio = ColorContrast.contrastRatio(tokens.inactiveContent, cs.surface.copy(alpha = 1f))
                assertTrue(
                    "$key (hc=$highContrast) segmented inactiveContent contrast $inactiveRatio < $textFloor",
                    inactiveRatio >= textFloor,
                )
                for (surface in listOf(
                    cs.background.copy(alpha = 1f),
                    cs.surface.copy(alpha = 1f),
                    cs.surfaceContainerLow.copy(alpha = 1f),
                )) {
                    val dividerRatio = ColorContrast.compositedContrastRatio(tokens.pipBoyDividerColor, surface)
                    assertTrue(
                        "$key (hc=$highContrast) segmented pipBoyDividerColor contrast $dividerRatio < $chromeFloor",
                        dividerRatio >= chromeFloor,
                    )
                }
            }

            // Synthetic low-contrast dark and light schemes where raw onPrimary / onSurfaceVariant fail 7.0:1
            val baseDark = Palettes.byKey("pipboy_green")
            val baseLight = Palettes.byKey("pipboy_manual")
            assertNotNull(baseDark)
            assertNotNull(baseLight)
            val syntheticSchemes = listOf(
                Triple(
                    "synthetic_dark",
                    buildLinkpointColorScheme(baseDark, LayoutPacks.PIP_BOY, highContrast = highContrast).copy(
                        primary = Color(0xFF4CAF50),
                        onPrimary = Color(0xFF1F4D22),
                        surface = Color(0xFF0A140A),
                        onSurfaceVariant = Color(0xFF2F5E34),
                    ),
                    buildLinkpointExtraColors(baseDark, LayoutPacks.PIP_BOY, highContrast = highContrast),
                ),
                Triple(
                    "synthetic_light",
                    buildLinkpointColorScheme(baseLight, LayoutPacks.PIP_BOY, highContrast = highContrast).copy(
                        primary = Color(0xFF3A6B7C),
                        onPrimary = Color(0xFFC7DCE3),
                        surface = Color(0xFFF3EFE4),
                        onSurfaceVariant = Color(0xFF7B8580),
                    ),
                    buildLinkpointExtraColors(baseLight, LayoutPacks.PIP_BOY, highContrast = highContrast),
                ),
            )
            for ((label, cs, lp) in syntheticSchemes) {
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = highContrast)
                val tokens = resolveSegmentedSelectorVisualTokens(
                    look = look,
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    glassEnabled = false,
                )
                val activeRatio = ColorContrast.contrastRatio(tokens.activeContent, tokens.activeContainer)
                assertTrue(
                    "$label (hc=$highContrast) segmented activeContent contrast $activeRatio < $textFloor",
                    activeRatio >= textFloor,
                )
                val inactiveRatio = ColorContrast.contrastRatio(tokens.inactiveContent, cs.surface.copy(alpha = 1f))
                assertTrue(
                    "$label (hc=$highContrast) segmented inactiveContent contrast $inactiveRatio < $textFloor",
                    inactiveRatio >= textFloor,
                )
            }
        }
    }

    @Test
    fun pipBoyRuntimeContrastTokensEnforceSyntheticFloorsAndPreserveDarkPhosphorHierarchy() {
        val darkKeys = listOf("pipboy_green", "pipboy_amber", "pipboy_blue", "pipboy_white")
        for (key in darkKeys) {
            val palette = Palettes.byKey(key)
            assertNotNull("Expected canonical $key palette", palette)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val tokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = cs,
                isLight = lp.isLight,
                trackOutline = lp.trackOutline,
                highContrast = false,
            )
            val primaryLum = ColorContrast.relativeLuminance(cs.primary.copy(alpha = 1f))
            val dividerLum = ColorContrast.relativeLuminance(tokens.sectionDivider.copy(alpha = 1f))
            assertTrue(
                "$key standard sectionDivider ($dividerLum) should remain dimmer than full primary ($primaryLum)",
                dividerLum < primaryLum,
            )
        }

        val baseDark = Palettes.byKey("pipboy_green")
        val baseLight = Palettes.byKey("pipboy_manual")
        assertNotNull(baseDark)
        assertNotNull(baseLight)
        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val syntheticCases = listOf(
                Triple(
                    "synthetic_low_contrast_dark",
                    buildLinkpointColorScheme(baseDark, LayoutPacks.PIP_BOY, highContrast = highContrast).copy(
                        primary = Color(0xFF2D5E32),
                        background = Color(0xFF0A140A),
                        surface = Color(0xFF101D10),
                        surfaceContainerLow = Color(0xFF162516),
                    ),
                    false,
                ),
                Triple(
                    "synthetic_low_contrast_light",
                    buildLinkpointColorScheme(baseLight, LayoutPacks.PIP_BOY, highContrast = highContrast).copy(
                        primary = Color(0xFF7B98A4),
                        background = Color(0xFFF3EFE4),
                        surface = Color(0xFFECE7D9),
                        surfaceContainerLow = Color(0xFFE5DFCE),
                    ),
                    true,
                ),
            )
            for ((label, cs, isLight) in syntheticCases) {
                val tokens = resolvePipBoyRuntimeContrastTokens(
                    colorScheme = cs,
                    isLight = isLight,
                    trackOutline = cs.outlineVariant,
                    highContrast = highContrast,
                )
                for (surface in listOf(
                    cs.background.copy(alpha = 1f),
                    cs.surface.copy(alpha = 1f),
                    cs.surfaceContainerLow.copy(alpha = 1f),
                )) {
                    val dividerRatio = ColorContrast.compositedContrastRatio(tokens.sectionDivider, surface)
                    val borderRatio = ColorContrast.compositedContrastRatio(tokens.inactiveBorder, surface)
                    assertTrue(
                        "$label (hc=$highContrast) sectionDivider contrast $dividerRatio < $chromeFloor",
                        dividerRatio >= chromeFloor,
                    )
                    assertTrue(
                        "$label (hc=$highContrast) inactiveBorder contrast $borderRatio < $chromeFloor",
                        borderRatio >= chromeFloor,
                    )
                }
            }
        }
    }

    @Test
    fun worldChatMiniFeedPipBoyColorsMeetContrastFloorsOverWorstCase3DBackdrops() {
        val canonicalKeys = listOf("pipboy_green", "pipboy_amber", "pipboy_blue", "pipboy_white", "pipboy_manual")
        val customColorsToCheck = listOf(
            "low_contrast_slate" to 0xFF6B7280L,
            "dim_phosphor" to 0xFF2D5E32L,
            "amber" to 0xFFFBBF24L,
            "pale_blue" to 0xFF93C5FDL,
            "dark_ink" to 0xFF1E293BL,
        )

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                val containerCandidates = listOf(
                    "panelSurface" to look.panelSurface,
                    "translucent_095" to cs.surfaceContainer.copy(alpha = 0.95f),
                    "translucent_085" to cs.surfaceContainer.copy(alpha = 0.85f),
                )
                val headerSurface = cs.hudOverlaySurface(look, glassEnabled = true)

                for ((surfaceLabel, containerColor) in containerCandidates) {
                    val colors = resolveWorldChatMiniFeedPipBoyColors(
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        containerColor = containerColor,
                        headerSurface = headerSurface,
                        highContrast = highContrast,
                    )
                    val worstCaseDrawerBackdrops = listOf(
                        "black" to ColorContrast.compositeOver(colors.containerColor, ColorContrast.BLACK),
                        "white" to ColorContrast.compositeOver(colors.containerColor, ColorContrast.WHITE),
                        "surface" to ColorContrast.compositeOver(colors.containerColor, cs.surface.copy(alpha = 1f)),
                    )
                    val worstCaseHeaderBackdrops = listOf(
                        "black" to ColorContrast.compositeOver(colors.headerSurface, ColorContrast.BLACK),
                        "white" to ColorContrast.compositeOver(colors.headerSurface, ColorContrast.WHITE),
                        "surface" to ColorContrast.compositeOver(colors.headerSurface, cs.surface.copy(alpha = 1f)),
                    )

                    for ((bgLabel, bg) in worstCaseDrawerBackdrops) {
                        val bracketRatio = ColorContrast.contrastRatio(colors.bracketColor, bg)
                        assertTrue(
                            "${palette.key}/$surfaceLabel (hc=$highContrast) bracketColor contrast $bracketRatio < $chromeFloor over $bgLabel",
                            bracketRatio >= chromeFloor,
                        )
                        val dividerRatio = ColorContrast.contrastRatio(colors.sectionDivider, bg)
                        assertTrue(
                            "${palette.key}/$surfaceLabel (hc=$highContrast) sectionDivider contrast $dividerRatio < $chromeFloor over $bgLabel",
                            dividerRatio >= chromeFloor,
                        )
                        for ((role, fg) in listOf(
                            "emptyStateTextColor" to colors.emptyStateTextColor,
                            "outgoingSenderColor" to colors.outgoingSenderColor,
                            "incomingSenderColor" to colors.incomingSenderColor,
                            "bodyTextColor" to colors.bodyTextColor,
                            "translationCaptionColor" to colors.translationCaptionColor,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            assertTrue(
                                "${palette.key}/$surfaceLabel (hc=$highContrast) $role contrast $ratio < $textFloor over $bgLabel",
                                ratio >= textFloor,
                            )
                        }
                        for ((customLabel, argb) in customColorsToCheck) {
                            val resolved = resolveWorldChatMiniFeedPipBoyCustomTextColor(
                                colorArgb = argb,
                                backdropEnvelope = colors.drawerBackdropEnvelope,
                                highContrast = highContrast,
                            )
                            assertNotNull("Expected valid custom color for $customLabel", resolved)
                            val ratio = ColorContrast.contrastRatio(requireNotNull(resolved), bg)
                            assertTrue(
                                "${palette.key}/$surfaceLabel (hc=$highContrast) custom $customLabel contrast $ratio < $textFloor over $bgLabel",
                                ratio >= textFloor,
                            )
                        }
                    }

                    for ((bgLabel, bg) in worstCaseHeaderBackdrops) {
                        val headerRatio = ColorContrast.contrastRatio(colors.headerTextColor, bg)
                        assertTrue(
                            "${palette.key}/$surfaceLabel (hc=$highContrast) headerTextColor contrast $headerRatio < $textFloor over $bgLabel",
                            headerRatio >= textFloor,
                        )
                    }
                }
            }
        }

        // Preserve dark phosphor identity when raw palette colors already meet the contrast floor.
        for (key in canonicalKeys) {
            val palette = requireNotNull(Palettes.byKey(key)) { "Missing canonical palette $key" }
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = false)
            val tokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = cs,
                isLight = lp.isLight,
                trackOutline = lp.trackOutline,
                highContrast = false,
            )
            val opaqueColors = resolveWorldChatMiniFeedPipBoyColors(
                colorScheme = cs,
                isLight = lp.isLight,
                trackOutline = lp.trackOutline,
                containerColor = cs.surface.copy(alpha = 1f),
                headerSurface = cs.surface.copy(alpha = 1f),
                highContrast = false,
            )
            assertEquals(
                "$key opaque mini-feed sectionDivider must match PipBoyRuntimeContrastTokens.sectionDivider",
                tokens.sectionDivider,
                opaqueColors.sectionDivider,
            )
            val opaquePrimary = cs.primary.copy(alpha = 1f)
            if (ColorContrast.contrastRatio(opaquePrimary, cs.surface.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT) {
                assertEquals(
                    "$key headerTextColor must preserve raw primary when already >= 4.5:1",
                    opaquePrimary,
                    opaqueColors.headerTextColor,
                )
            }
            val envelope = resolveWorldChatMiniFeedBackdropEnvelope(
                surfaceColor = cs.surfaceContainer.copy(alpha = 0.90f),
                fallbackSurface = cs.surface,
            )
            assertEquals("Translucent backdrop envelope must contain 3 composited surfaces", 3, envelope.size)
            assertEquals(
                ColorContrast.compositeOver(cs.surfaceContainer.copy(alpha = 0.90f), ColorContrast.BLACK),
                envelope[0],
            )
            assertEquals(
                ColorContrast.compositeOver(cs.surfaceContainer.copy(alpha = 0.90f), ColorContrast.WHITE),
                envelope[1],
            )
            assertEquals(
                ColorContrast.compositeOver(cs.surfaceContainer.copy(alpha = 0.90f), cs.surface.copy(alpha = 1f)),
                envelope[2],
            )
            assertEquals(
                "Opaque surface envelope must contain single opaque surface",
                listOf(look.panelSurface.copy(alpha = 1f)),
                resolveWorldChatMiniFeedBackdropEnvelope(
                    surfaceColor = look.panelSurface.copy(alpha = 1f),
                    fallbackSurface = cs.surface,
                ),
            )
        }
    }

    @Test
    fun allFiveCanonicalPipBoyPalettesMeetMoreHubTileBadgeContrastInStandardAndHighContrastModes() {
        val canonicalKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        for (highContrast in listOf(false, true)) {
            val floor = if (highContrast) {
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT
            } else {
                ColorContrast.WCAG_AA_TEXT
            }
            for (key in canonicalKeys) {
                val palette = requireNotNull(Palettes.byKey(key)) { "Missing canonical palette $key" }
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val badgeColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                assertEquals(
                    "$key (hc=$highContrast) badge container must be opaque",
                    1f,
                    badgeColors.container.alpha,
                    0.001f,
                )
                assertEquals(
                    "$key (hc=$highContrast) badge content must be opaque",
                    1f,
                    badgeColors.content.alpha,
                    0.001f,
                )
                val ratio = ColorContrast.contrastRatio(badgeColors.content, badgeColors.container)
                assertTrue(
                    "$key (hc=$highContrast) opaqueContainerColors(PRIMARY) contrast $ratio < $floor",
                    ratio >= floor,
                )
            }
        }
    }
}
