package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.MINIMAP_OVERLAY_SCRIM_ALPHA
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.resolveHudFloatingButtonBorderColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral contrast and layout unit tests covering HUD scrim contrast, dual-ring halos,
 * avatar nameplate worst-case backdrop contrast, Zen toggle edge separation, dynamic bottom
 * clearance, and safe-area radial menu anchor clamping across all 64 palettes.
 */
class HudOverlayContrastAndSafeAreaTest {

    private fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        return Color(
            red = fg.red * a + bg.red * inv,
            green = fg.green * a + bg.green * inv,
            blue = fg.blue * a + bg.blue * inv,
            alpha = 1f,
        )
    }

    private fun assertDualLayerSceneContrast(
        label: String,
        fg: Color,
        halo: Color,
        baseFill: Color? = null,
        minRatio: Double = ColorContrast.WCAG_AA_CHROME,
    ) {
        for ((backdropName, backdrop) in listOf("black" to Color.Black, "white" to Color.White)) {
            val underHalo = if (baseFill != null) compositeOver(baseFill, backdrop) else backdrop
            val renderedHalo = compositeOver(halo, underHalo)
            val renderedFg = compositeOver(fg, renderedHalo)
            val fgVsHalo = ColorContrast.contrastRatio(renderedFg, renderedHalo)
            assertTrue(
                "$label over $backdropName: composited fg vs halo contrast $fgVsHalo < $minRatio",
                fgVsHalo >= minRatio,
            )
            val bestOverBackdrop = maxOf(
                ColorContrast.contrastRatio(renderedFg, backdrop),
                ColorContrast.contrastRatio(renderedHalo, backdrop),
            )
            assertTrue(
                "$label over $backdropName: best contrast over $backdropName $bestOverBackdrop < $minRatio",
                bestOverBackdrop >= minRatio,
            )
        }
    }

    @Test
    fun lightThemesUseDarkNeutralOverlayScrimWithAccessibleOnOverlayScrim() {
        for (palette in Palettes.ALL) {
            val extra = buildLinkpointExtraColors(palette)
            val lum = ColorContrast.relativeLuminance(extra.overlayScrim)
            assertTrue(
                "${palette.key}: overlayScrim luminance $lum must be dark (< 0.12) to avoid washing out 3D scenes/map tiles",
                lum < 0.12,
            )
            val textContrast = ColorContrast.contrastRatio(extra.onOverlayScrim, extra.overlayScrim)
            assertTrue(
                "${palette.key}: onOverlayScrim vs overlayScrim contrast $textContrast < 4.5",
                textContrast >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun sharedMediaVideoOverlayMeetsWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val backdrops = listOf(
            "white" to Color.White,
            "black" to Color.Black,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val extra = buildLinkpointExtraColors(palette, layout)
                val tokens = resolveSharedMediaVideoOverlayColors(extra)
                val tag = "${palette.key}+$modeName"

                if (tokens.featherTop.alpha != 0f) {
                    failures += "$tag: featherTop alpha ${tokens.featherTop.alpha} != 0f"
                }
                if (tokens.scrimTop.alpha < 0.80f) {
                    failures += "$tag: scrimTop alpha ${tokens.scrimTop.alpha} < 0.80f"
                }
                if (tokens.scrimBottom.alpha < tokens.scrimTop.alpha) {
                    failures += "$tag: scrimBottom alpha ${tokens.scrimBottom.alpha} < scrimTop alpha ${tokens.scrimTop.alpha}"
                }
                if (tokens.titleColor.alpha < 1f) {
                    failures += "$tag: titleColor must be opaque (alpha=${tokens.titleColor.alpha})"
                }
                if (tokens.timestampColor.alpha < 1f) {
                    failures += "$tag: timestampColor must be opaque (alpha=${tokens.timestampColor.alpha})"
                }

                for ((stopName, scrimStop) in listOf("top" to tokens.scrimTop, "bottom" to tokens.scrimBottom)) {
                    for ((backdropName, backdrop) in backdrops) {
                        val compositedBg = compositeOver(scrimStop, backdrop)
                        val titleRatio = ColorContrast.contrastRatio(tokens.titleColor, compositedBg)
                        if (titleRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($stopName over $backdropName): title contrast ${"%.2f".format(titleRatio)}:1 < 4.5:1"
                        }
                        val timestampRatio = ColorContrast.contrastRatio(tokens.timestampColor, compositedBg)
                        if (timestampRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($stopName over $backdropName): timestamp contrast ${"%.2f".format(timestampRatio)}:1 < 4.5:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "SharedMediaSheet video overlay failed WCAG AA (4.5:1) across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun worldHudOverlaySurfaceAndFrozenResumeButtonMeetWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(0.95f, HUD_OVERLAY_SURFACE_ALPHA, 0.0001f)
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val backdrops = listOf(
            "black" to Color.Black,
            "white" to Color.White,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val hudSurface = cs.hudOverlaySurface()
                val resumeColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
                val tag = "${palette.key}+$modeName"

                if (hudSurface.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                    failures += "$tag: hudOverlaySurface alpha ${hudSurface.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                }

                for (tone in ContainerTone.entries) {
                    val toneColors = cs.opaqueContainerColors(tone)
                    if (toneColors.container.alpha < 1f) {
                        failures += "$tag: opaqueContainerColors($tone) container must be opaque (alpha=${toneColors.container.alpha})"
                    }
                    if (toneColors.content.alpha < 1f) {
                        failures += "$tag: opaqueContainerColors($tone) content must be opaque (alpha=${toneColors.content.alpha})"
                    }
                    for ((backdropName, backdrop) in backdrops) {
                        val compositedToneBg = compositeOver(toneColors.container, backdrop)
                        val toneRatio = ColorContrast.contrastRatio(toneColors.content, compositedToneBg)
                        if (toneRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($backdropName): opaqueContainerColors($tone) contrast ${"%.2f".format(toneRatio)}:1 < 4.5:1"
                        }
                    }
                }

                for ((backdropName, backdrop) in backdrops) {
                    val compositedHudBg = compositeOver(hudSurface, backdrop)

                    val onSurfaceRatio = ColorContrast.contrastRatio(cs.onSurface, compositedHudBg)
                    if (onSurfaceRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag ($backdropName): onSurface on hudOverlaySurface ${"%.2f".format(onSurfaceRatio)}:1 < 4.5:1"
                    }

                    val onSurfaceVariantRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, compositedHudBg)
                    if (onSurfaceVariantRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag ($backdropName): onSurfaceVariant on hudOverlaySurface ${"%.2f".format(onSurfaceVariantRatio)}:1 < 4.5:1"
                    }

                    val primaryRatio = ColorContrast.contrastRatio(cs.primary, compositedHudBg)
                    if (primaryRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag ($backdropName): primary (world_fire_button) on hudOverlaySurface ${"%.2f".format(primaryRatio)}:1 < 4.5:1"
                    }

                    val compositedResumeBg = compositeOver(resumeColors.container, compositedHudBg)
                    val resumeRatio = ColorContrast.contrastRatio(resumeColors.content, compositedResumeBg)
                    if (resumeRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag ($backdropName): world_frozen_resume_button contrast ${"%.2f".format(resumeRatio)}:1 < 4.5:1"
                    }
                }
            }
        }

        assertTrue(
            "World HUD overlays failed WCAG AA (4.5:1) across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun joystickRingsAndTicksMaintainChromeContrastOverBlackAndWhiteBackdrops() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette)
            val extra = buildLinkpointExtraColors(palette)
            for ((pressed, runDetent) in listOf(false to false, true to false, true to true)) {
                val style = resolveJoystickContrastColors(cs, extra, isPressed = pressed, isRunDetent = runDetent)
                assertTrue(
                    "${palette.key}: baseFill alpha ${style.baseFill.alpha} should be >= 0.80f",
                    style.baseFill.alpha >= JOYSTICK_BASE_FILL_IDLE_ALPHA - 0.005f,
                )
                assertTrue(
                    "${palette.key}: runGuideRing alpha ${style.runGuideRing.alpha} should be >= 1.0f",
                    style.runGuideRing.alpha >= JOYSTICK_RUN_GUIDE_IDLE_ALPHA - 0.005f,
                )
                assertTrue(
                    "${palette.key}: directionTick alpha ${style.directionTick.alpha} should be >= 1.0f",
                    style.directionTick.alpha >= JOYSTICK_DIRECTION_TICK_ALPHA - 0.005f,
                )
                assertDualLayerSceneContrast(
                    "${palette.key} joystick outer (pressed=$pressed, run=$runDetent)",
                    style.outerBorder,
                    style.outerHalo,
                )
                assertDualLayerSceneContrast(
                    "${palette.key} joystick runGuide (pressed=$pressed, run=$runDetent)",
                    style.runGuideRing,
                    style.guideHalo,
                    baseFill = style.baseFill,
                )
                assertDualLayerSceneContrast(
                    "${palette.key} joystick ticks (pressed=$pressed, run=$runDetent)",
                    style.directionTick,
                    style.tickHalo,
                    baseFill = style.baseFill,
                )
            }
        }
    }

    @Test
    fun stylusReticleHaloMaintainsChromeContrastOverBlackAndWhiteBackdrops() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette)
            val extra = buildLinkpointExtraColors(palette)
            val worldHalo = resolveStylusReticleHaloColor(cs.primary, extra, cs)
            assertDualLayerSceneContrast("${palette.key} stylus world reticle", cs.primary, worldHalo)

            val hudHalo = resolveStylusReticleHaloColor(cs.tertiary, extra, cs)
            assertDualLayerSceneContrast("${palette.key} stylus HUD reticle", cs.tertiary, hudHalo)
        }
    }

    @Test
    fun soundRadarLayersMaintainChromeContrastAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val minAlpha = soundRadarBlipAlpha(0f)
        val maxAlpha = soundRadarBlipAlpha(1f)
        assertTrue(
            "Minimum blip alpha $minAlpha must meet floor $SOUND_RADAR_BLIP_MIN_ALPHA",
            minAlpha >= SOUND_RADAR_BLIP_MIN_ALPHA - 0.001f,
        )
        assertTrue(
            "Maximum blip alpha $maxAlpha must exceed minimum blip alpha $minAlpha",
            maxAlpha > minAlpha,
        )

        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val intensities = listOf("min" to minAlpha, "max" to maxAlpha)

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val radar = resolveSoundRadarContrastColors(cs, extra)
                val tag = "${palette.key}+$modeName"

                assertDualLayerSceneContrast(
                    "$tag sound radar guide ring (idle)",
                    radar.guideRingIdle,
                    radar.guideRingHalo,
                )
                assertDualLayerSceneContrast(
                    "$tag sound radar guide ring (active)",
                    radar.guideRingActive,
                    radar.guideRingHalo,
                )
                assertDualLayerSceneContrast(
                    "$tag sound radar front cardinal tick",
                    radar.frontTick,
                    radar.tickHalo,
                )
                assertDualLayerSceneContrast(
                    "$tag sound radar side cardinal tick",
                    radar.sideTick,
                    radar.tickHalo,
                )

                for ((intensityLabel, alpha) in intensities) {
                    assertDualLayerSceneContrast(
                        "$tag sound radar voice blip ($intensityLabel)",
                        radar.voiceBlip.copy(alpha = alpha),
                        radar.voiceBlipHalo,
                    )
                    assertDualLayerSceneContrast(
                        "$tag sound radar avatar blip ($intensityLabel)",
                        radar.avatarSoundBlip.copy(alpha = alpha),
                        radar.avatarSoundBlipHalo,
                    )
                    assertDualLayerSceneContrast(
                        "$tag sound radar object blip ($intensityLabel)",
                        radar.objectSoundBlip.copy(alpha = alpha),
                        radar.objectSoundBlipHalo,
                    )
                    assertDualLayerSceneContrast(
                        "$tag sound radar voice midpoint ($intensityLabel)",
                        radar.voiceMidpoint.copy(alpha = alpha),
                        radar.voiceMidpointHalo,
                    )
                    assertDualLayerSceneContrast(
                        "$tag sound radar avatar midpoint ($intensityLabel)",
                        radar.avatarMidpoint.copy(alpha = alpha),
                        radar.avatarMidpointHalo,
                    )
                    assertDualLayerSceneContrast(
                        "$tag sound radar voice elevation chevron ($intensityLabel)",
                        radar.voiceChevron.copy(alpha = alpha),
                        radar.voiceChevronHalo,
                    )
                    assertDualLayerSceneContrast(
                        "$tag sound radar avatar elevation chevron ($intensityLabel)",
                        radar.avatarChevron.copy(alpha = alpha),
                        radar.avatarChevronHalo,
                    )
                    assertDualLayerSceneContrast(
                        "$tag sound radar object elevation chevron ($intensityLabel)",
                        radar.objectChevron.copy(alpha = alpha),
                        radar.objectChevronHalo,
                    )
                }
            }
        }
    }

    @Test
    fun minimapRadarLayersMaintainChromeContrastAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val mapPalette = extra.mapCartographicPalette()
                val radar = resolveMinimapRadarContrastColors(cs, extra, mapPalette)
                val washFill = mapPalette.overlayScrim.copy(alpha = MINIMAP_OVERLAY_SCRIM_ALPHA)
                val tag = "${palette.key}+$modeName"

                assertDualLayerSceneContrast(
                    "$tag minimap property line",
                    radar.propertyLineColor,
                    radar.propertyLineHalo,
                    baseFill = washFill,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap object dot",
                    radar.objectDotColor,
                    radar.objectDotHalo,
                    baseFill = washFill,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap shout ring",
                    radar.shoutRingColor,
                    radar.shoutRingHalo,
                    baseFill = washFill,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap chat ring",
                    radar.chatRingColor,
                    radar.chatRingHalo,
                    baseFill = washFill,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap whisper ring",
                    radar.whisperRingColor,
                    radar.whisperRingHalo,
                    baseFill = washFill,
                )
            }
        }
    }

    @Test
    fun avatarNameplateColorsMeetWcagAaAgainstWorstCaseBlackAndWhiteBleedThrough() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette)
            val pillFill = cs.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA)
            val bgOverBlack = compositeOver(pillFill, Color.Black)
            val bgOverWhite = compositeOver(pillFill, Color.White)

            val titleColor = resolveNameplateTextColor(cs.onSurface, pillFill)
            val distanceColor = resolveNameplateTextColor(cs.onSurfaceVariant, pillFill)

            assertTrue(
                "${palette.key}: nameplate title over black backdrop < 4.5",
                ColorContrast.contrastRatio(titleColor, bgOverBlack) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${palette.key}: nameplate title over white backdrop < 4.5",
                ColorContrast.contrastRatio(titleColor, bgOverWhite) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${palette.key}: nameplate distance over black backdrop < 4.5",
                ColorContrast.contrastRatio(distanceColor, bgOverBlack) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${palette.key}: nameplate distance over white backdrop < 4.5",
                ColorContrast.contrastRatio(distanceColor, bgOverWhite) >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun zenToggleButtonMaintainsEdgeSeparationOverBlackAndWhiteBackdrops() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette)
            val containerOverBlack = compositeOver(cs.surface.copy(alpha = 0.94f), Color.Black)
            val containerOverWhite = compositeOver(cs.surface.copy(alpha = 0.94f), Color.White)
            for (chrome in NavChrome.entries) {
                for (active in listOf(false, true)) {
                    val border = resolveHudFloatingButtonBorderColor(
                        active = active,
                        accent = cs.primary,
                        navChrome = chrome,
                        colorScheme = cs,
                    )
                    val bestOverBlack = maxOf(
                        ColorContrast.contrastRatio(containerOverBlack, Color.Black),
                        ColorContrast.contrastRatio(border, Color.Black),
                    )
                    val bestOverWhite = maxOf(
                        ColorContrast.contrastRatio(containerOverWhite, Color.White),
                        ColorContrast.contrastRatio(border, Color.White),
                    )
                    assertTrue(
                        "${palette.key}/$chrome (active=$active): Zen toggle contrast over black $bestOverBlack < 3.0",
                        bestOverBlack >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "${palette.key}/$chrome (active=$active): Zen toggle contrast over white $bestOverWhite < 3.0",
                        bestOverWhite >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun computeHudBottomClearanceRespondsDynamicallyToCaptionsAndFontScale() {
        // Fallback before first onSizeChanged matches legacy 70.dp clearance
        assertEquals(
            70.dp,
            computeHudBottomClearance(measuredBottomHudHeight = 0.dp, bottomColumnVisible = true),
        )
        // Hidden column falls back to 16.dp + extraBottomPadding
        assertEquals(
            16.dp,
            computeHudBottomClearance(measuredBottomHudHeight = 140.dp, bottomColumnVisible = false),
        )
        assertEquals(
            28.dp,
            computeHudBottomClearance(
                measuredBottomHudHeight = 140.dp,
                bottomColumnVisible = false,
                extraBottomPadding = 12.dp,
            ),
        )
        // Live captions stacked above chat bar expands clearance dynamically with 8.dp gutter
        assertEquals(
            144.dp,
            computeHudBottomClearance(measuredBottomHudHeight = 136.dp, bottomColumnVisible = true),
        )
        // Large font scale expands clearance further without overlap
        assertEquals(
            180.dp,
            computeHudBottomClearance(measuredBottomHudHeight = 172.dp, bottomColumnVisible = true),
        )
    }

    @Test
    fun computeRadialMenuAnchorClampsInsideSafeDrawingInsets() {
        val margin = RADIAL_PIE_VIEWPORT_MARGIN_DP
        val width = 412f
        val height = 915f
        val safeLeft = 40f
        val safeTop = 64f
        val safeRight = 24f
        val safeBottom = 48f

        val (topLeftX, topLeftY) = computeRadialMenuAnchor(
            tapXPx = 5f,
            tapYPx = 5f,
            viewportWidthPx = width,
            viewportHeightPx = height,
            marginPx = margin,
            safeLeftPx = safeLeft,
            safeTopPx = safeTop,
            safeRightPx = safeRight,
            safeBottomPx = safeBottom,
        )
        assertEquals(safeLeft + margin, topLeftX, 0.01f)
        assertEquals(safeTop + margin, topLeftY, 0.01f)

        val (botRightX, botRightY) = computeRadialMenuAnchor(
            tapXPx = width,
            tapYPx = height,
            viewportWidthPx = width,
            viewportHeightPx = height,
            marginPx = margin,
            safeLeftPx = safeLeft,
            safeTopPx = safeTop,
            safeRightPx = safeRight,
            safeBottomPx = safeBottom,
        )
        assertEquals(width - safeRight - margin, botRightX, 0.01f)
        assertEquals(height - safeBottom - margin, botRightY, 0.01f)
    }
}
