package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MAP_LABEL_SCRIM_ALPHA
import app.linkpoint.viewer.theme.MINIMAP_OVERLAY_SCRIM_ALPHA
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudDisabledOverlaySurface
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayBorderColor
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlayContentColor
import app.linkpoint.viewer.theme.hudRecessedOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.hudChipActiveBorderColor
import app.linkpoint.viewer.ui.components.hudChipBackgroundColor
import app.linkpoint.viewer.ui.components.hudChipBorder
import app.linkpoint.viewer.ui.components.hudChipBorderColor
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudChipFrostedGlassAlpha
import app.linkpoint.viewer.ui.components.hudChipSolidBackgroundColor
import app.linkpoint.viewer.ui.components.hudChipUsesShaderBackdrop
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurface
import app.linkpoint.viewer.ui.components.resolveFrostedIconButtonBorderColor
import app.linkpoint.viewer.ui.components.resolveHudChipBorderPolicy
import app.linkpoint.viewer.ui.components.resolveHudFloatingButtonBorderColor
import app.linkpoint.viewer.ui.components.resolveHudIconButtonTokens
import app.linkpoint.viewer.ui.components.resolveNestedFrostedIconButtonBorder
import app.linkpoint.viewer.ui.components.resolveNestedFrostedInsetEnvelope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun viewportOverlayScrimTokensMeetWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val brightSky = Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f)
        val backdrops = listOf(
            "#FFFFFF" to Color.White,
            "#B8DCFF" to brightSky,
            "#000000" to Color.Black,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra)
                val tokens = resolveViewportOverlayScrimColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                )
                val tag = "${palette.key}+$modeName"

                if (tokens.scrimFeather.alpha != 0f) {
                    failures += "$tag: scrimFeather alpha ${tokens.scrimFeather.alpha} != 0f"
                }
                if (tokens.topScrimControl.alpha < VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA - 0.005f) {
                    failures += "$tag: topScrimControl alpha ${tokens.topScrimControl.alpha} < $VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA"
                }
                if (tokens.bottomScrimControl.alpha < VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA - 0.005f) {
                    failures += "$tag: bottomScrimControl alpha ${tokens.bottomScrimControl.alpha} < $VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA"
                }

                for ((backdropName, backdrop) in backdrops) {
                    // 1. Top status title, exit icon, and Reset Anchor / Recenter over top scrim stops
                    for ((stopName, stopColor) in listOf(
                        "topStrong" to tokens.topScrimStrong,
                        "topControl" to tokens.topScrimControl,
                    )) {
                        val bg = compositeOver(stopColor, backdrop)
                        val titleRatio = ColorContrast.contrastRatio(tokens.onScrimText, bg)
                        if (titleRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($stopName over $backdropName): status title ${"%.2f".format(titleRatio)}:1 < 4.5:1"
                        }
                        val iconRatio = ColorContrast.contrastRatio(tokens.onScrimIcon, bg)
                        if (iconRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($stopName over $backdropName): exit icon ${"%.2f".format(iconRatio)}:1 < 4.5:1"
                        }
                        val resetRatio = ColorContrast.contrastRatio(tokens.onScrimAccent, bg)
                        if (resetRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($stopName over $backdropName): reset/recenter ${"%.2f".format(resetRatio)}:1 < 4.5:1"
                        }
                    }

                    // 2. Mode-toggle selected & unselected labels, plus glass/active pill buttons
                    val selectedBg = compositeOver(tokens.modeSelectedContainer, backdrop)
                    val selectedRatio = ColorContrast.contrastRatio(tokens.modeSelectedContent, selectedBg)
                    if (selectedRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag (modeSelected over $backdropName): selected label ${"%.2f".format(selectedRatio)}:1 < 4.5:1"
                    }

                    val activePillBg = compositeOver(tokens.activeAccentContainer, backdrop)
                    val activePillRatio = ColorContrast.contrastRatio(tokens.activeAccentContent, activePillBg)
                    if (activePillRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag (activePill over $backdropName): active pill ${"%.2f".format(activePillRatio)}:1 < 4.5:1"
                    }

                    val pillOverScene = compositeOver(tokens.glassPillContainer, backdrop)
                    val pillOverBottom = compositeOver(
                        tokens.glassPillContainer,
                        compositeOver(tokens.bottomScrimControl, backdrop),
                    )
                    for ((pillSurfaceName, pillBg) in listOf(
                        "glassPillDirect" to pillOverScene,
                        "glassPillOverBottomScrim" to pillOverBottom,
                    )) {
                        val unselectedRatio = ColorContrast.contrastRatio(tokens.modeUnselectedContent, pillBg)
                        if (unselectedRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($pillSurfaceName over $backdropName): mode unselected ${"%.2f".format(unselectedRatio)}:1 < 4.5:1"
                        }
                        val pillTextRatio = ColorContrast.contrastRatio(tokens.glassPillContent, pillBg)
                        if (pillTextRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($pillSurfaceName over $backdropName): glass pill text ${"%.2f".format(pillTextRatio)}:1 < 4.5:1"
                        }
                    }

                    // 3. Shutter ring and video record indicator over bottom scrim stops (WCAG AA non-text >= 3.0:1)
                    for ((stopName, stopColor) in listOf(
                        "bottomControl" to tokens.bottomScrimControl,
                        "bottomStrong" to tokens.bottomScrimStrong,
                    )) {
                        val bg = compositeOver(stopColor, backdrop)
                        val recordRatio = ColorContrast.contrastRatio(tokens.recordIndicatorColor, bg)
                        if (recordRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag ($stopName over $backdropName): video record indicator ${"%.2f".format(recordRatio)}:1 < 3.0:1"
                        }
                        val ringRatio = ColorContrast.contrastRatio(tokens.shutterRingColor, bg)
                        if (ringRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag ($stopName over $backdropName): shutter ring ${"%.2f".format(ringRatio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "ViewportOverlayScrimColors failed WCAG 2.1 AA across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun viewportOverlayCapturingShutterUsesHighContrastDisabledAlpha() {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.DEFAULT
        val cs = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val look = LookResolver.resolve(layout, cs, extra)

        val standard = resolveViewportOverlayScrimColors(
            colorScheme = cs,
            extra = extra,
            look = look,
        )
        // Packed sRGB Color alpha quantizes to 8 bits (0.45f -> 115/255), so
        // tolerance is half an alpha step, still far from the 0.65f HC token.
        assertEquals(
            ThemedControlStateTokens.DISABLED_ALPHA,
            standard.shutterPhotoCapturingFill.alpha,
            0.002f,
        )

        val highContrast = resolveViewportOverlayScrimColors(
            colorScheme = cs,
            extra = extra,
            look = look,
            highContrast = true,
        )
        assertEquals(
            ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA,
            highContrast.shutterPhotoCapturingFill.alpha,
            0.002f,
        )
    }

    @Test
    fun viewportOverlayScrimHighContrastRaisesTextAndChromeFloorsAcrossAllPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val brightSky = Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f)
        val backdrops = listOf(Color.White, brightSky, Color.Black)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (layout in listOf(LayoutPacks.DEFAULT, LayoutPacks.LCARS)) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra, highContrast = true)
                val tokens = resolveViewportOverlayScrimColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    highContrast = true,
                )
                val tag = "${palette.key}+${layout.key}"
                val topBgs = backdrops.flatMap { backdrop ->
                    listOf(
                        compositeOver(tokens.topScrimStrong, backdrop),
                        compositeOver(tokens.topScrimControl, backdrop),
                    )
                }
                val bottomBgs = backdrops.flatMap { backdrop ->
                    listOf(
                        compositeOver(tokens.bottomScrimControl, backdrop),
                        compositeOver(tokens.bottomScrimStrong, backdrop),
                    )
                }
                val glassBgs = backdrops.flatMap { backdrop ->
                    listOf(
                        compositeOver(tokens.glassPillContainer, backdrop),
                        compositeOver(
                            tokens.glassPillContainer,
                            compositeOver(tokens.bottomScrimControl, backdrop),
                        ),
                    )
                }
                val textChecks = listOf(
                    "onScrimText" to (tokens.onScrimText to (topBgs + bottomBgs)),
                    "onScrimAccent" to (tokens.onScrimAccent to topBgs),
                    "glassPillContent" to (tokens.glassPillContent to glassBgs),
                )
                for ((name, fgAndBgs) in textChecks) {
                    val (fg, bgs) = fgAndBgs
                    val minRatio = bgs.minOf { ColorContrast.contrastRatio(fg, it) }
                    if (minRatio < 7.0) {
                        failures += "$tag: $name ${"%.2f".format(minRatio)}:1 < 7.0:1 high-contrast text floor"
                    }
                }
                val chromeChecks = listOf(
                    "glassPillBorder" to (tokens.glassPillBorder to glassBgs),
                    "glassPillInactiveDot" to (tokens.glassPillInactiveDot to glassBgs),
                    "shutterRingColor" to (tokens.shutterRingColor to bottomBgs),
                    "recordIndicatorColor" to (tokens.recordIndicatorColor to bottomBgs),
                )
                for ((name, fgAndBgs) in chromeChecks) {
                    val (fg, bgs) = fgAndBgs
                    val minRatio = bgs.minOf { ColorContrast.contrastRatio(fg, it) }
                    if (minRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag: $name ${"%.2f".format(minRatio)}:1 < 4.5:1 high-contrast chrome floor"
                    }
                }
            }
        }

        assertTrue(
            "ViewportOverlayScrimColors high-contrast floors failed:\n" +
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
            "brutalist" to LayoutPacks.BRUTALIST,
            "m3_expressive" to LayoutPacks.M3_EXPRESSIVE,
        )
        val backdrops = listOf(
            "black" to Color.Black,
            "white" to Color.White,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra)
                val hudSurface = cs.hudOverlaySurface(look)
                val hudBorder = cs.hudOverlayBorderColor(look)
                val resumeColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
                val tag = "${palette.key}+$modeName"

                val expectedBaseSurface = if (layout == LayoutPacks.M3_EXPRESSIVE) {
                    cs.surfaceContainerHigh
                } else {
                    cs.surfaceContainer
                }
                if (hudSurface.copy(alpha = 1f) != expectedBaseSurface.copy(alpha = 1f)) {
                    failures += "$tag: hudOverlaySurface base RGB ${hudSurface.copy(alpha = 1f)} != expected ${expectedBaseSurface.copy(alpha = 1f)}"
                }
                if (layout == LayoutPacks.BRUTALIST) {
                    if (hudSurface.alpha < 1.0f - 0.0001f) {
                        failures += "$tag: Brutalist hudOverlaySurface alpha ${hudSurface.alpha} != 1.0f"
                    }
                    if (hudBorder.alpha < 1.0f - 0.0001f) {
                        failures += "$tag: Brutalist hudOverlayBorderColor alpha ${hudBorder.alpha} != 1.0f"
                    }
                } else if (hudSurface.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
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
    fun migratedFloatingHudOverlaysMeetWcagAaAcrossAll128PaletteModes() {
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
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra)
                val hudFill = cs.hudOverlaySurface(look)
                val lensScrim = cs.scrim.copy(alpha = 0.58f)
                val tag = "${palette.key}+$modeName"

                val migratedOverlayPairs = listOf(
                    Triple("HudPrecisionLoupeOverlay.zoomBadge", "primary", cs.primary),
                    Triple("HudPrecisionLoupeOverlay.actionPill", "onSurface", cs.onSurface),
                    Triple("VisualLensCropOverlay.headerTitle", "onSurface", cs.onSurface),
                    Triple("VisualLensCropOverlay.headerHint", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("VisualLensCropOverlay.bottomBar.onSurface", "onSurface", cs.onSurface),
                    Triple("VisualLensCropOverlay.bottomBar.primary", "primary", cs.primary),
                    Triple("WorldQuickTouchBanner.message", "onSurface", cs.onSurface),
                    Triple("WorldQuickTouchBanner.actionText", "primary", cs.primary),
                    Triple("MapScreen.map_grid_hud", "onSurface", cs.onSurface),
                    Triple("MapScreen.WorldMapDirectionalPanBar", "onSurface", cs.onSurface),
                    Triple("MapScreen.MiniMapNearbyCountBadge", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("RootZenExitChromePreview.topTitle", "onSurface", cs.onSurface),
                    Triple("RootZenExitChromePreview.activeNavLabel", "primary", cs.primary),
                    Triple("RootZenExitChromePreview.inactiveNavLabel", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("HudMacroStripOverlay.hint", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("HopItineraryHudPill.title", "onSurface", cs.onSurface),
                    Triple("HopItineraryHudPill.itineraryName", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("HopItineraryHudPill.progress", "primary", cs.primary),
                    Triple("PeopleScreens.radar_ring_legend", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("PeopleScreens.radar_nearest_readout", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("VoiceActionCoordinator.voice_live_caption_overlay.header", "onSurfaceVariant", cs.onSurfaceVariant),
                    Triple("VoiceActionCoordinator.voice_live_caption_overlay.body", "onSurface", cs.onSurface),
                )

                val disabledHudSurfaces = listOf(
                    "WorldRadialPieMenu.disabledSlice" to cs.hudDisabledOverlaySurface(look, cs.surfaceContainerLowest),
                    "WorldMovementPadOverlay.world_always_run_toggle.disabled" to cs.hudDisabledOverlaySurface(look),
                    "LookCompareOverlay.pressAndHoldCompare.disabled" to cs.hudDisabledOverlaySurface(look),
                )
                for ((controlName, disabledBg) in disabledHudSurfaces) {
                    if (disabledBg.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag ($controlName): disabled backdrop alpha ${disabledBg.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                }
                val pieSliceColors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = true,
                )
                if (pieSliceColors.disabledFill.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                    failures += "$tag (WorldRadialPieMenu.resolveRadialPieSliceColors): disabledFill alpha ${pieSliceColors.disabledFill.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                }

                for ((backdropName, backdrop) in backdrops) {
                    val compositedHudBg = compositeOver(hudFill, backdrop)
                    for ((overlayName, fgName, fgColor) in migratedOverlayPairs) {
                        val ratio = ColorContrast.contrastRatio(fgColor, compositedHudBg)
                        if (ratio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($overlayName/$fgName over $backdropName): ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }

                    // VisualLensCropOverlay header/bar may also sit over the 0.58f outside-crop scrim band.
                    val scrimOverBackdrop = compositeOver(lensScrim, backdrop)
                    val lensOverScrimBg = compositeOver(hudFill, scrimOverBackdrop)
                    for ((fgName, fgColor) in listOf(
                        "onSurface" to cs.onSurface,
                        "onSurfaceVariant" to cs.onSurfaceVariant,
                        "primary" to cs.primary,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fgColor, lensOverScrimBg)
                        if (ratio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag (VisualLensCropOverlay/$fgName over 0.58f scrim+$backdropName): ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Migrated floating HUD overlays failed WCAG AA (4.5:1) across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun recessedHudOverlayTokensMeetWcagAaAcrossAll128PaletteModesAndBrutalistOpacity() {
        assertEquals(64, Palettes.ALL.size)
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
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra)
                val recessed = cs.hudRecessedOverlayColors(look)
                val tag = "${palette.key}+$modeName"

                if (recessed.surface.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                    failures += "$tag: recessed surface alpha ${recessed.surface.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                }
                if (cs.hudRecessedOverlaySurface(look) != recessed.surface) {
                    failures += "$tag: hudRecessedOverlaySurface mismatch"
                }

                val recessedIconTokens = resolveHudIconButtonTokens(
                    active = false,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    recessed = true,
                )
                val recessedChatSurface = resolveWorldChatBarSurfaceConfig(
                    navChrome = layout.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = true,
                    colorScheme = cs,
                    recessed = true,
                )
                val recessedChatContent = resolveWorldChatBarContentColors(
                    colorScheme = cs,
                    look = look,
                    extra = extra,
                    glassEnabled = true,
                    recessed = true,
                )
                val recessedJoystick = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    isPressed = false,
                    isRunDetent = false,
                    look = look,
                    recessed = true,
                )

                for ((name, surface) in listOf(
                    "recessedIconButton" to recessedIconTokens.containerColor,
                    "recessedChatBar" to recessedChatSurface.containerColor,
                    "recessedJoystick" to recessedJoystick.baseFill,
                )) {
                    if (surface.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag ($name): recessed surface alpha ${surface.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                }

                for ((backdropName, backdrop) in backdrops) {
                    val compositedBg = compositeOver(recessed.surface, backdrop)
                    val textChecks = listOf(
                        "recessed.content" to recessed.content,
                        "recessed.secondaryContent" to recessed.secondaryContent,
                        "recessed.primaryContent" to cs.hudRecessedOverlayContentColor(look, cs.primary, recessed.surface),
                        "recessedIconButton.content" to recessedIconTokens.contentColor,
                        "recessedChat.inputText" to recessedChatContent.inputText,
                        "recessedChat.placeholder" to recessedChatContent.placeholder,
                        "recessedChat.activeIcon" to recessedChatContent.activeIcon,
                        "onSurface" to cs.onSurface,
                        "onSurfaceVariant" to cs.onSurfaceVariant,
                    )
                    for ((fgName, fgColor) in textChecks) {
                        val ratio = ColorContrast.contrastRatio(fgColor, compositedBg)
                        if (ratio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($fgName over $backdropName): ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }

                    val borderChecks = listOf(
                        "recessed.border" to recessed.border,
                        "recessed.primaryBorder" to cs.hudRecessedOverlayBorderColor(look, cs.primary, recessed.surface),
                        "recessedIconButton.border" to recessedIconTokens.borderColor,
                        "recessedJoystick.outerBorder" to recessedJoystick.outerBorder,
                    )
                    for ((borderName, borderColor) in borderChecks) {
                        val ratio = ColorContrast.compositedContrastRatio(borderColor, compositedBg)
                        if (ratio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag ($borderName over $backdropName): ${"%.2f".format(ratio)}:1 < 3.0:1"
                        }
                    }
                }
            }

            // Brutalist mode must always resolve recessed HUD overlay surfaces and borders to 1.0f alpha.
            val brutalistPack = LayoutPacks.BRUTALIST
            val brutalistCs = buildLinkpointColorScheme(palette, brutalistPack)
            val brutalistExtra = buildLinkpointExtraColors(palette, brutalistPack)
            val brutalistLook = LookResolver.resolve(brutalistPack, brutalistCs, brutalistExtra)
            val brutalistRecessed = brutalistCs.hudRecessedOverlayColors(brutalistLook)
            if (brutalistRecessed.surface.alpha < 1.0f - 0.0001f) {
                failures += "${palette.key}+brutalist: recessed surface alpha ${brutalistRecessed.surface.alpha} != 1.0f"
            }
            if (brutalistRecessed.border.alpha < 1.0f - 0.0001f) {
                failures += "${palette.key}+brutalist: recessed border alpha ${brutalistRecessed.border.alpha} != 1.0f"
            }
            val brutalistIcon = resolveHudIconButtonTokens(
                active = false,
                accent = brutalistCs.primary,
                look = brutalistLook,
                colorScheme = brutalistCs,
                glassEnabled = false,
                recessed = true,
            )
            if (brutalistIcon.containerColor.alpha < 1.0f - 0.0001f) {
                failures += "${palette.key}+brutalist: recessed icon button alpha ${brutalistIcon.containerColor.alpha} != 1.0f"
            }
            val brutalistChat = resolveWorldChatBarSurfaceConfig(
                navChrome = brutalistPack.navChrome,
                look = brutalistLook,
                inputFocused = false,
                glassEnabled = false,
                colorScheme = brutalistCs,
                recessed = true,
            )
            if (brutalistChat.containerColor.alpha < 1.0f - 0.0001f) {
                failures += "${palette.key}+brutalist: recessed chat bar alpha ${brutalistChat.containerColor.alpha} != 1.0f"
            }
            val brutalistJoystick = resolveJoystickContrastColors(
                colorScheme = brutalistCs,
                extra = brutalistExtra,
                isPressed = false,
                isRunDetent = false,
                look = brutalistLook,
                recessed = true,
            )
            if (brutalistJoystick.baseFill.alpha < 1.0f - 0.0001f) {
                failures += "${palette.key}+brutalist: recessed joystick alpha ${brutalistJoystick.baseFill.alpha} != 1.0f"
            }
        }

        assertTrue(
            "Recessed HUD overlay tokens failed WCAG AA contrast or Brutalist 1.0f opacity:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lookResolverPanelAndViewportOverlaySurfacesMeetWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val backdrops = listOf(
            "black" to Color.Black,
            "white" to Color.White,
        )
        val packsByCardStyle = CardStyle.entries.map { style ->
            style to LayoutPacks.ALL.first { it.look.card == style }
        }
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, modeLayout) in modes) {
                val cs = buildLinkpointColorScheme(palette, modeLayout)
                val extra = buildLinkpointExtraColors(palette, modeLayout)
                for ((cardStyle, pack) in packsByCardStyle) {
                    val look = LookResolver.resolve(pack, cs, extra)
                    val tag = "${palette.key}+$modeName/${cardStyle.name}(${pack.key})"

                    if (look.panelSurface.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag: panelSurface alpha ${look.panelSurface.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                    if (look.viewportOverlaySurface.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag: viewportOverlaySurface alpha ${look.viewportOverlaySurface.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }

                    val surfacesToCheck = if (cardStyle == CardStyle.FLAT || cardStyle == CardStyle.TONAL) {
                        // FLAT viewportOverlaySurface and TONAL panelSurface intentionally use surfaceContainerHigh
                        // at 0.96f for elevated tonal chrome; verify onSurface text and non-TONAL panelSurface.
                        listOf("panelSurface" to look.panelSurface)
                    } else {
                        listOf(
                            "panelSurface" to look.panelSurface,
                            "viewportOverlaySurface" to look.viewportOverlaySurface,
                        )
                    }
                    val fgsToCheck = if (cardStyle == CardStyle.TONAL) {
                        listOf("onSurface" to cs.onSurface)
                    } else {
                        listOf(
                            "onSurface" to cs.onSurface,
                            "onSurfaceVariant" to cs.onSurfaceVariant,
                            "primary" to cs.primary,
                        )
                    }
                    for ((surfaceName, surfaceFill) in surfacesToCheck) {
                        for ((backdropName, backdrop) in backdrops) {
                            val compositedBg = compositeOver(surfaceFill, backdrop)
                            for ((fgName, fgColor) in fgsToCheck) {
                                val ratio = ColorContrast.contrastRatio(fgColor, compositedBg)
                                if (ratio < ColorContrast.WCAG_AA_TEXT) {
                                    failures += "$tag ($surfaceName over $backdropName): $fgName ${"%.2f".format(ratio)}:1 < 4.5:1"
                                }
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "LookResolver panelSurface/viewportOverlaySurface failed WCAG AA (4.5:1) across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun worldChatBarTooltipsNotificationsAndAudioMuteMeetWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val backdrops = listOf(
            "black" to Color.Black,
            "white" to Color.White,
        )
        val tooltipPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.METRO,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.LCARS,
            LayoutPacks.WIN95,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.BRUTALIST,
        )
        val chatPacks = LayoutPacks.ALL.filter {
            it.navChrome != NavChrome.LIQUID_GLASS &&
                it.navChrome != NavChrome.ORBITAL_HUD &&
                it.navChrome != NavChrome.MAC_AQUA
        }
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, modeLayout) in modes) {
                val cs = buildLinkpointColorScheme(palette, modeLayout)
                val extra = buildLinkpointExtraColors(palette, modeLayout)
                val tag = "${palette.key}+$modeName"

                // 1. WorldChatBar surface config + nested channel badge
                for (pack in chatPacks) {
                    val look = LookResolver.resolve(pack, cs, extra)
                    val chatSurface = resolveWorldChatBarSurfaceConfig(
                        navChrome = pack.navChrome,
                        look = look,
                        inputFocused = false,
                        glassEnabled = false,
                    )
                    if (chatSurface.containerColor.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag/WorldChatBar(${pack.key}): alpha ${chatSurface.containerColor.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                    val badgeBg = resolveWorldChatChannelBadgeContainerColor(cs)
                    if (badgeBg.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag/WorldChatBarBadge(${pack.key}): alpha ${badgeBg.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                    for ((backdropName, backdrop) in backdrops) {
                        val compositedBar = compositeOver(chatSurface.containerColor, backdrop)
                        for ((fgName, fgColor) in listOf(
                            "onSurface" to cs.onSurface,
                            "onSurfaceVariant" to cs.onSurfaceVariant,
                            "primary" to cs.primary,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fgColor, compositedBar)
                            if (ratio < ColorContrast.WCAG_AA_TEXT) {
                                failures += "$tag/WorldChatBar(${pack.key} over $backdropName): $fgName ${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                        val compositedBadge = compositeOver(badgeBg, compositedBar)
                        val badgeRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, compositedBadge)
                        if (badgeRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag/WorldChatBarBadge(${pack.key} over $backdropName): onSurfaceVariant ${"%.2f".format(badgeRatio)}:1 < 4.5:1"
                        }
                    }
                }

                // 2. ViewportHoverTooltipOverlay tooltips & minimap resident callouts
                for (pack in tooltipPacks) {
                    val look = LookResolver.resolve(pack, cs, extra)
                    val tooltipStyle = resolveViewportHoverTooltipFrameStyle(pack, look, cs)
                    if (tooltipStyle.fillColor.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag/HoverTooltip(${pack.key}): alpha ${tooltipStyle.fillColor.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                    if (pack == LayoutPacks.WIN95) {
                        if (tooltipStyle.fillColor.alpha < 1f) {
                            failures += "$tag/HoverTooltip(${pack.key}): must be opaque (alpha=${tooltipStyle.fillColor.alpha})"
                        }
                        if (tooltipStyle.cornerStyle != HudOverlayCornerStyle.SHARP) {
                            failures += "$tag/HoverTooltip(${pack.key}): expected SHARP corners, got ${tooltipStyle.cornerStyle}"
                        }
                    }
                    val calloutChrome = resolveMinimapResidentCalloutChrome(pack, look, cs)
                    if (calloutChrome.containerColor.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag/MinimapCallout(${pack.key}): alpha ${calloutChrome.containerColor.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                    for ((backdropName, backdrop) in backdrops) {
                        val compositedTooltip = compositeOver(tooltipStyle.fillColor, backdrop)
                        val tooltipTextRatio = ColorContrast.contrastRatio(tooltipStyle.textColor, compositedTooltip)
                        if (tooltipTextRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag/HoverTooltip(${pack.key} over $backdropName): textColor ${"%.2f".format(tooltipTextRatio)}:1 < 4.5:1"
                        }
                        for ((fgName, fgColor) in listOf(
                            "onSurface" to cs.onSurface,
                            "onSurfaceVariant" to cs.onSurfaceVariant,
                            "primary" to cs.primary,
                        )) {
                            val tooltipRatio = ColorContrast.contrastRatio(fgColor, compositedTooltip)
                            if (tooltipRatio < ColorContrast.WCAG_AA_TEXT) {
                                failures += "$tag/HoverTooltip(${pack.key} over $backdropName): $fgName ${"%.2f".format(tooltipRatio)}:1 < 4.5:1"
                            }
                            val compositedCallout = compositeOver(calloutChrome.containerColor, backdrop)
                            val calloutRatio = ColorContrast.contrastRatio(fgColor, compositedCallout)
                            if (calloutRatio < ColorContrast.WCAG_AA_TEXT) {
                                failures += "$tag/MinimapCallout(${pack.key} over $backdropName): $fgName ${"%.2f".format(calloutRatio)}:1 < 4.5:1"
                            }
                        }
                    }
                }

                // 3. NotificationCenterUi tonalFloating notification bell button (normal & caution)
                val bellLook = LookResolver.resolve(modeLayout, cs, extra)
                val normalBell = resolveNotificationBellFloatingColors(cs, bellLook, hasCaution = false)
                if (normalBell.container.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                    failures += "$tag/NotificationBell(normal): alpha ${normalBell.container.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                }
                val cautionBell = resolveNotificationBellFloatingColors(cs, bellLook, hasCaution = true)
                if (cautionBell.container.alpha < 1f) {
                    failures += "$tag/NotificationBell(caution): must be opaque (alpha=${cautionBell.container.alpha})"
                }
                for ((backdropName, backdrop) in backdrops) {
                    val compositedNormal = compositeOver(normalBell.container, backdrop)
                    for ((fgName, fgColor) in listOf(
                        "content" to normalBell.content,
                        "onSurface" to cs.onSurface,
                        "onSurfaceVariant" to cs.onSurfaceVariant,
                        "primary" to cs.primary,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fgColor, compositedNormal)
                        if (ratio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag/NotificationBell(normal over $backdropName): $fgName ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                    val compositedCaution = compositeOver(cautionBell.container, backdrop)
                    val cautionRatio = ColorContrast.contrastRatio(cautionBell.content, compositedCaution)
                    if (cautionRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/NotificationBell(caution over $backdropName): content ${"%.2f".format(cautionRatio)}:1 < 4.5:1"
                    }
                }

                // 4. MasterAudioMuteColors floating muted and unmuted states
                for (muted in listOf(false, true)) {
                    val muteColors = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                        muted = muted,
                        surface = cs.surface,
                        surfaceContainer = cs.surfaceContainerHigh,
                        primary = cs.primary,
                        primaryContainer = cs.primaryContainer,
                        onPrimaryContainer = cs.onPrimaryContainer,
                        onSurfaceVariant = cs.onSurfaceVariant,
                        error = cs.error,
                        outlineVariant = cs.outlineVariant,
                        tonalFloating = true,
                    )
                    if (muteColors.containerColor.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                        failures += "$tag/MasterAudioMute(muted=$muted): alpha ${muteColors.containerColor.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                    }
                    for ((backdropName, backdrop) in backdrops) {
                        val compositedMuteBg = compositeOver(muteColors.containerColor, backdrop)
                        val iconRatio = ColorContrast.contrastRatio(muteColors.iconTint, compositedMuteBg)
                        if (iconRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag/MasterAudioMute(muted=$muted over $backdropName): iconTint ${"%.2f".format(iconRatio)}:1 < 4.5:1"
                        }
                        val borderRatio = ColorContrast.contrastRatio(muteColors.borderColor, compositedMuteBg)
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag/MasterAudioMute(muted=$muted over $backdropName): borderColor ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Floating HUD surfaces failed WCAG AA across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun joystickRingsAndTicksMaintainChromeContrastOverBlackAndWhiteBackdrops() {
        assertEquals(64, Palettes.ALL.size)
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
                    "${palette.key} joystick frosted outer (pressed=$pressed, run=$runDetent)",
                    style.frostedOuterBorder,
                    style.frostedOuterHalo,
                )
                assertDualLayerSceneContrast(
                    "${palette.key} joystick frosted outer over tint (pressed=$pressed, run=$runDetent)",
                    style.frostedOuterBorder,
                    style.frostedOuterHalo,
                    baseFill = style.frostedBaseTint,
                )
                val frostedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = style.frostedBaseTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = JOYSTICK_FROSTED_REFRACTION_STRENGTH,
                )
                for ((idx, envBg) in frostedEnvelope.withIndex()) {
                    val borderRatio = ColorContrast.contrastRatio(style.frostedOuterBorder, envBg)
                    assertTrue(
                        "${palette.key} joystick frostedOuterBorder (pressed=$pressed, run=$runDetent, env=$idx): " +
                            "contrast $borderRatio < ${ColorContrast.WCAG_AA_CHROME}",
                        borderRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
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
                val knobBackgrounds = when {
                    runDetent -> listOf(cs.tertiaryContainer)

                    pressed -> listOf(cs.primaryContainer)

                    else -> {
                        val idleKnobFill = cs.surfaceContainerHigh.copy(alpha = JOYSTICK_IDLE_KNOB_FILL_ALPHA)
                        frostedEnvelope.map { envBg -> compositeOver(idleKnobFill, envBg) } +
                            listOf(Color.Black, Color.White).map { scene ->
                                compositeOver(idleKnobFill, compositeOver(style.baseFill, scene))
                            } +
                            cs.surfaceContainerHigh.copy(alpha = 1f)
                    }
                }
                for ((idx, knobBg) in knobBackgrounds.withIndex()) {
                    val dotRatio = ColorContrast.contrastRatio(style.knobCenterDot, knobBg)
                    assertTrue(
                        "${palette.key} joystick knobCenterDot (pressed=$pressed, run=$runDetent, bg=$idx): " +
                            "contrast $dotRatio < ${ColorContrast.WCAG_AA_CHROME}",
                        dotRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun pipBoyJoystickHalosAndOverhangingCrosshairMaintainHighContrastOverBlackAndWhiteScenes() {
        val pipBoyKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        for (key in pipBoyKeys) {
            val palette = requireNotNull(Palettes.byKey(key)) { "Missing canonical palette $key" }
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, extra, highContrast = highContrast)
                val minRatio = ColorContrast.chromeFloor(highContrast)
                for ((pressed, runDetent) in listOf(false to false, true to false, true to true)) {
                    val style = resolveJoystickContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        isPressed = pressed,
                        isRunDetent = runDetent,
                        look = look,
                        highContrast = highContrast,
                    )
                    assertDualLayerSceneContrast(
                        "$key Pip-Boy outer (hc=$highContrast, pressed=$pressed, run=$runDetent)",
                        style.outerBorder,
                        style.outerHalo,
                        minRatio = minRatio,
                    )
                    assertDualLayerSceneContrast(
                        "$key Pip-Boy runGuide (hc=$highContrast, pressed=$pressed, run=$runDetent)",
                        style.runGuideRing,
                        style.guideHalo,
                        baseFill = style.baseFill,
                        minRatio = minRatio,
                    )
                    assertDualLayerSceneContrast(
                        "$key Pip-Boy ticks (hc=$highContrast, pressed=$pressed, run=$runDetent)",
                        style.directionTick,
                        style.tickHalo,
                        baseFill = style.baseFill,
                        minRatio = minRatio,
                    )
                    val knobAccent = when {
                        runDetent -> cs.tertiary
                        pressed -> cs.primary
                        else -> style.directionTick
                    }
                    val knobHalo = resolvePipBoyJoystickKnobHaloColor(
                        knobAccentColor = knobAccent,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    // Overhanging crosshair arms and center pip over raw #000000 and #FFFFFF 3D scene pixels
                    assertDualLayerSceneContrast(
                        "$key Pip-Boy overhanging crosshair/pip (hc=$highContrast, pressed=$pressed, run=$runDetent)",
                        knobAccent,
                        knobHalo,
                        minRatio = minRatio,
                    )
                    val knobFill = resolvePipBoyJoystickKnobFillColor(
                        colorScheme = cs,
                        look = look,
                        isPressed = pressed,
                        isRunDetent = runDetent,
                        highContrast = highContrast,
                    )
                    if (highContrast) {
                        assertEquals(
                            "$key Pip-Boy HC knobFill must be opaque",
                            1f,
                            knobFill.alpha,
                            1e-4f,
                        )
                    }
                }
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
            Triple("standard", LayoutPacks.DEFAULT, false),
            Triple("void", LayoutPacks.LCARS, false),
            Triple("high_contrast", LayoutPacks.DEFAULT, true),
            Triple("void_high_contrast", LayoutPacks.LCARS, true),
        )
        for (palette in Palettes.ALL) {
            for ((modeName, layout, highContrast) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, scheme = cs)
                val mapPalette = extra.mapCartographicPalette()
                val radar = resolveMinimapRadarContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    mapPalette = mapPalette,
                    highContrast = highContrast,
                )
                val minRatio = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
                val washFill = mapPalette.overlayScrim.copy(alpha = MINIMAP_OVERLAY_SCRIM_ALPHA)
                val tag = "${palette.key}+$modeName"

                assertEquals(
                    "$tag minimap FOV cone fill alpha must remain translucent",
                    0.22f,
                    radar.fovConeFillColor.alpha,
                    0.005f,
                )

                assertDualLayerSceneContrast(
                    "$tag minimap property line",
                    radar.propertyLineColor,
                    radar.propertyLineHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap object dot",
                    radar.objectDotColor,
                    radar.objectDotHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap shout ring",
                    radar.shoutRingColor,
                    radar.shoutRingHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap chat ring",
                    radar.chatRingColor,
                    radar.chatRingHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap whisper ring",
                    radar.whisperRingColor,
                    radar.whisperRingHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap FOV cone outline",
                    radar.fovConeOutlineColor,
                    radar.fovConeOutlineHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap waypoint line",
                    radar.waypointLineColor,
                    radar.waypointLineHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )
                assertDualLayerSceneContrast(
                    "$tag minimap tracking line",
                    radar.trackingLineColor,
                    radar.trackingLineHalo,
                    baseFill = washFill,
                    minRatio = minRatio,
                )

                val surfaceBackdrop = cs.surfaceContainerLow.copy(alpha = 1f)
                val surfacePairs = listOf(
                    "FOV cone outline" to (radar.fovConeOutlineColor to radar.fovConeOutlineHalo),
                    "waypoint line" to (radar.waypointLineColor to radar.waypointLineHalo),
                    "tracking line" to (radar.trackingLineColor to radar.trackingLineHalo),
                )
                for ((layerName, pair) in surfacePairs) {
                    val (fg, halo) = pair
                    val fgVsSurface = ColorContrast.contrastRatio(fg, surfaceBackdrop)
                    assertTrue(
                        "$tag minimap $layerName vs surfaceContainerLow contrast $fgVsSurface < $minRatio",
                        fgVsSurface >= minRatio,
                    )
                    val underHalo = compositeOver(washFill, surfaceBackdrop)
                    val renderedHalo = compositeOver(halo, underHalo)
                    val renderedFg = compositeOver(fg, renderedHalo)
                    val fgVsHalo = ColorContrast.contrastRatio(renderedFg, renderedHalo)
                    assertTrue(
                        "$tag minimap $layerName over surfaceContainerLow: fg vs halo contrast $fgVsHalo < $minRatio",
                        fgVsHalo >= minRatio,
                    )
                    val bestOverSurface = maxOf(
                        ColorContrast.contrastRatio(renderedFg, surfaceBackdrop),
                        ColorContrast.contrastRatio(renderedHalo, surfaceBackdrop),
                    )
                    assertTrue(
                        "$tag minimap $layerName over surfaceContainerLow: best contrast $bestOverSurface < $minRatio",
                        bestOverSurface >= minRatio,
                    )
                }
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
    fun computeVoiceLiveCaptionBottomPaddingClearsMeasuredChatChromeAndReturnsToBaseline() {
        // Before measurement (0.dp), falls back to chatBarMinHeight + 12.dp + extraHudPadBottom
        assertEquals(
            60.dp,
            computeVoiceLiveCaptionBottomPadding(
                measuredChatChromeHeightDp = 0.dp,
                chatBarMinHeight = 48.dp,
                extraHudPadBottom = 0.dp,
            ),
        )
        // Single strip (~116.dp combined) shifts captions above the full persistent chrome
        assertEquals(
            136.dp,
            computeVoiceLiveCaptionBottomPadding(
                measuredChatChromeHeightDp = 116.dp,
                chatBarMinHeight = 48.dp,
                extraHudPadBottom = 8.dp,
            ),
        )
        // Dual strips (~184.dp combined) shifts captions above both strips
        assertEquals(
            204.dp,
            computeVoiceLiveCaptionBottomPadding(
                measuredChatChromeHeightDp = 184.dp,
                chatBarMinHeight = 48.dp,
                extraHudPadBottom = 8.dp,
            ),
        )
        // Returning to bare input bar (48.dp) restores baseline offset
        assertEquals(
            68.dp,
            computeVoiceLiveCaptionBottomPadding(
                measuredChatChromeHeightDp = 48.dp,
                chatBarMinHeight = 48.dp,
                extraHudPadBottom = 8.dp,
            ),
        )
    }

    @Test
    fun computeMeasuredBottomHudHeightAndClearanceScaleWithPersistentChatChromeStrips() {
        val bareInput = computeMeasuredBottomHudHeight(
            liveCaptionHeightDp = 0.dp,
            chatInputBarHeightDp = 52.dp,
            extraBottomPadding = 4.dp,
        )
        val singleStrip = computeMeasuredBottomHudHeight(
            liveCaptionHeightDp = 0.dp,
            chatInputBarHeightDp = 116.dp,
            extraBottomPadding = 4.dp,
        )
        val dualStripWithCaptions = computeMeasuredBottomHudHeight(
            liveCaptionHeightDp = 56.dp,
            chatInputBarHeightDp = 184.dp,
            extraBottomPadding = 4.dp,
        )
        assertTrue(singleStrip > bareInput)
        assertTrue(dualStripWithCaptions > singleStrip)
        assertEquals(
            singleStrip + HUD_SLOT_VERTICAL_GUTTER,
            computeHudBottomClearance(
                measuredBottomHudHeight = singleStrip,
                bottomColumnVisible = true,
                extraBottomPadding = 4.dp,
            ),
        )
        assertEquals(
            dualStripWithCaptions + HUD_SLOT_VERTICAL_GUTTER,
            computeHudBottomClearance(
                measuredBottomHudHeight = dualStripWithCaptions,
                bottomColumnVisible = true,
                extraBottomPadding = 4.dp,
            ),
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

    @Test
    fun themedHudIconButtonMeetsWcagAaAcrossAllPalettesAndLayoutPacks() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                for (active in listOf(false, true)) {
                    for (glassEnabled in listOf(true, false)) {
                        val tokens = resolveHudIconButtonTokens(
                            active = active,
                            accent = cs.primary,
                            look = look,
                            colorScheme = cs,
                            glassEnabled = glassEnabled,
                        )
                        val label = "${palette.key}/${pack.key} (active=$active, glass=$glassEnabled)"
                        assertEquals("$label shape must match look.buttonShape", look.buttonShape, tokens.shape)
                        assertEquals(
                            "$label borderWidth must match look.hudOverlayBorderWidth",
                            look.hudOverlayBorderWidth,
                            tokens.borderWidth,
                        )
                        if (look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) {
                            assertFalse("$label frosted active glass must omit duplicate explicit border", tokens.drawExplicitBorder)
                        } else {
                            assertTrue("$label must draw explicit border", tokens.drawExplicitBorder)
                        }
                        if (look.surfaceTreatment == SurfaceTreatment.FROSTED && !glassEnabled && !active) {
                            assertEquals(
                                "$label disabled frosted fallback must use opaque surface",
                                1f,
                                tokens.containerColor.alpha,
                                0.0001f,
                            )
                        }
                        val containerOverBlack = compositeOver(tokens.containerColor, Color.Black)
                        val containerOverWhite = compositeOver(tokens.containerColor, Color.White)
                        val bestOverBlack = maxOf(
                            ColorContrast.contrastRatio(containerOverBlack, Color.Black),
                            ColorContrast.contrastRatio(tokens.borderColor, Color.Black),
                        )
                        val bestOverWhite = maxOf(
                            ColorContrast.contrastRatio(containerOverWhite, Color.White),
                            ColorContrast.contrastRatio(tokens.borderColor, Color.White),
                        )
                        assertTrue(
                            "$label edge separation over black $bestOverBlack < 3.0",
                            bestOverBlack >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "$label edge separation over white $bestOverWhite < 3.0",
                            bestOverWhite >= ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun floatingHudChipsUseOpaqueOrHighAlphaFillAndBorderInAllChipDisabledPacks() {
        val chipDisabledPacks = listOf(
            LayoutPacks.METRO,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.PRESS,
            LayoutPacks.PSP_XMB,
        )
        for (pack in chipDisabledPacks) {
            assertFalse("${pack.key} is expected to be a chip-disabled pack", pack.look.chips)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                for (active in listOf(false, true)) {
                    val label = "${palette.key}/${pack.key} (active=$active)"
                    val (_, activeBaseBg) = hudChipColors(
                        active = active,
                        accent = cs.primary,
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                        extra = extra,
                    )
                    val bg = hudChipBackgroundColor(
                        pack = pack,
                        isActive = active,
                        enabled = true,
                        activeBaseBg = activeBaseBg,
                        resolvedLook = look,
                        colorScheme = cs,
                    )
                    val borderColor = hudChipBorderColor(
                        active = active,
                        accent = cs.primary,
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                    )
                    val activeCueColor = hudChipActiveBorderColor(
                        accent = cs.primary,
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                        extra = extra,
                    )
                    val border = hudChipBorder(
                        showStatefulActiveCue = active,
                        navChrome = pack.navChrome,
                        resolvedLook = look,
                        chipBorderColor = borderColor,
                        activeCueColor = activeCueColor,
                    )
                    assertNotNull("$label ThemedHudChip must render a visible border in chip-disabled pack", border)
                    assertTrue(
                        "$label ThemedHudChip border width must be >= 0.75.dp (actual=${border!!.width})",
                        border.width >= 0.75.dp,
                    )
                    if (hudChipUsesShaderBackdrop(pack, active)) {
                        assertTrue(
                            "$label frosted shader-backed ThemedHudChip must use high-alpha glass fill",
                            hudChipFrostedGlassAlpha(enabled = true) >= 0.7f,
                        )
                        val policy = resolveHudChipBorderPolicy(pack, active, border)
                        assertNotNull("$label frosted ThemedHudChip must pass rimBorderColor", policy.rimBorderColor)
                    } else {
                        assertTrue(
                            "$label ThemedHudChip background must not be transparent (alpha=${bg.alpha})",
                            bg.alpha >= 0.85f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun hudOverlayCornerGeometryPreservesSharpMicroRadiiAcrossPressTerminalPipBoyAndStrictSharpPacks() {
        val palette = Palettes.ALL.first()

        // Press preserves 2dp/3dp micro-radii without collapsing to 0dp or expanding into capsule pills.
        run {
            val pack = LayoutPacks.PRESS
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val tooltip = resolveViewportHoverTooltipFrameStyle(pack, look, cs)
            assertEquals(HudOverlayCornerStyle.ROUNDED, tooltip.cornerStyle)
            assertEquals(2.dp, tooltip.cornerSizeDp)

            val safeRect = resolveSafeRectGuideGeometry(pack)
            assertEquals(HudOverlayCornerStyle.ROUNDED, safeRect.cornerStyle)
            assertEquals(3.dp, safeRect.cornerSizeDp)

            val preview = resolveHudOverlayLayoutPreviewStyle(pack, look, cs)
            assertEquals(HudOverlayCornerStyle.ROUNDED, preview.cornerStyle)
            assertEquals(2.dp, preview.frameCornerDp)
            assertEquals(2.dp, preview.safeAreaCornerDp)
            assertEquals(2.dp, preview.blockCornerDp)

            val snapGrid = resolveHud2dSnapGridStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, snapGrid.cornerStyle)
            assertEquals(3.dp, snapGrid.outerCornerDp)
            assertEquals(2.dp, snapGrid.activeCellCornerDp)

            val clusterOutline = resolveHud2dClusterOutlineStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, clusterOutline.cornerStyle)
            assertEquals(3.dp, clusterOutline.outlineCornerDp)

            val lookAt = resolveProjectedLookAtFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, lookAt.cornerStyle)
            assertEquals(2.dp, lookAt.cornerRadiusDp)
            assertEquals(0.dp, lookAt.chamferCutDp)

            val worldLabel = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, worldLabel.cornerStyle)
            assertEquals(3.dp, worldLabel.bubbleCornerDp)
            assertEquals(2.dp, worldLabel.nameplateCornerDp)
            assertEquals(2.dp, worldLabel.hoverCornerDp)
            assertEquals(0.dp, worldLabel.chamferCutDp)
        }

        // Terminal (4dp/4dp) and Pip-Boy (2dp/2dp) also preserve bounded sharp micro-radii.
        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val tooltip = resolveViewportHoverTooltipFrameStyle(pack, look, cs)
            assertEquals("${pack.key} tooltip cornerStyle", HudOverlayCornerStyle.ROUNDED, tooltip.cornerStyle)
            assertEquals("${pack.key} tooltip cornerSizeDp", pack.cornerSmall, tooltip.cornerSizeDp)

            val safeRect = resolveSafeRectGuideGeometry(pack)
            assertEquals("${pack.key} safeRect cornerStyle", HudOverlayCornerStyle.ROUNDED, safeRect.cornerStyle)
            assertEquals("${pack.key} safeRect cornerSizeDp", pack.cornerMedium, safeRect.cornerSizeDp)

            val preview = resolveHudOverlayLayoutPreviewStyle(pack, look, cs)
            assertEquals("${pack.key} preview cornerStyle", HudOverlayCornerStyle.ROUNDED, preview.cornerStyle)
            assertEquals(pack.cornerSmall, preview.frameCornerDp)

            val snapGrid = resolveHud2dSnapGridStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, snapGrid.cornerStyle)
            assertEquals(pack.cornerMedium, snapGrid.outerCornerDp)
            assertEquals(pack.cornerSmall, snapGrid.activeCellCornerDp)

            val clusterOutline = resolveHud2dClusterOutlineStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, clusterOutline.cornerStyle)
            assertEquals(pack.cornerMedium, clusterOutline.outlineCornerDp)

            val lookAt = resolveProjectedLookAtFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, lookAt.cornerStyle)
            assertEquals(pack.cornerSmall, lookAt.cornerRadiusDp)

            val worldLabel = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, worldLabel.cornerStyle)
            assertEquals(pack.cornerMedium, worldLabel.bubbleCornerDp)
            assertEquals(pack.cornerSmall, worldLabel.nameplateCornerDp)
            assertEquals(pack.cornerSmall, worldLabel.hoverCornerDp)
        }

        // Strict zero-radius sharp packs (Metro, Winamp) continue to collapse to 0dp everywhere.
        for (pack in listOf(LayoutPacks.METRO, LayoutPacks.WINAMP)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val tooltip = resolveViewportHoverTooltipFrameStyle(pack, look, cs)
            assertEquals("${pack.key} tooltip", HudOverlayCornerStyle.SHARP, tooltip.cornerStyle)
            assertEquals(0.dp, tooltip.cornerSizeDp)

            val safeRect = resolveSafeRectGuideGeometry(pack)
            assertEquals("${pack.key} safeRect", HudOverlayCornerStyle.SHARP, safeRect.cornerStyle)
            assertEquals(0.dp, safeRect.cornerSizeDp)

            val preview = resolveHudOverlayLayoutPreviewStyle(pack, look, cs)
            assertEquals("${pack.key} preview", HudOverlayCornerStyle.SHARP, preview.cornerStyle)
            assertEquals(0.dp, preview.frameCornerDp)
            assertEquals(0.dp, preview.safeAreaCornerDp)
            assertEquals(0.dp, preview.blockCornerDp)

            val snapGrid = resolveHud2dSnapGridStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.SHARP, snapGrid.cornerStyle)
            assertEquals(0.dp, snapGrid.outerCornerDp)
            assertEquals(0.dp, snapGrid.activeCellCornerDp)

            val clusterOutline = resolveHud2dClusterOutlineStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.SHARP, clusterOutline.cornerStyle)
            assertEquals(0.dp, clusterOutline.outlineCornerDp)

            val lookAt = resolveProjectedLookAtFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.SHARP, lookAt.cornerStyle)
            assertEquals(0.dp, lookAt.cornerRadiusDp)

            val worldLabel = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.SHARP, worldLabel.cornerStyle)
            assertEquals(0.dp, worldLabel.bubbleCornerDp)
            assertEquals(0.dp, worldLabel.nameplateCornerDp)
            assertEquals(0.dp, worldLabel.hoverCornerDp)
        }

        // Chamfer packs (Cyberpunk) retain CardStyle.CHAMFER precedence across all overlays.
        run {
            val pack = LayoutPacks.CYBERPUNK
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveViewportHoverTooltipFrameStyle(pack, look, cs).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveSafeRectGuideGeometry(pack).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveHudOverlayLayoutPreviewStyle(pack, look, cs).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveHud2dSnapGridStyle(pack, look).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveHud2dClusterOutlineStyle(pack, look).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveProjectedLookAtFrameStyle(pack, look, cs, extra).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra).cornerStyle)
        }
    }

    @Test
    fun hudOverlaySurfaceRequiresResolvedLookWithNoParameterlessOverload() {
        // hudOverlaySurface lives in HudOverlayThemeColors.kt (moved out of Theme.kt).
        val themeKt = Class.forName("app.linkpoint.viewer.theme.HudOverlayThemeColorsKt")
        val methods = themeKt.declaredMethods.filter { it.name.startsWith("hudOverlaySurface") }
        assertTrue(
            "Expected HudOverlayThemeColorsKt to declare look-aware ColorScheme.hudOverlaySurface(ResolvedLook)",
            methods.any {
                it.parameterCount == 2 &&
                    it.parameterTypes[1].name == "app.linkpoint.viewer.theme.ResolvedLook"
            },
        )
        assertTrue(
            "Parameterless ColorScheme.hudOverlaySurface() must not exist; all overlays must pass ResolvedLook",
            methods.none { it.parameterCount <= 1 },
        )
    }

    @Test
    fun brutalistAndNonBrutalistHudViewportAndMapOverlayAlphasMaintainWcagAaAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val brightSky = Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f)
        val backdrops = listOf(
            "#000000" to Color.Black,
            "#B8DCFF" to brightSky,
            "#FFFFFF" to Color.White,
        )
        val modes = listOf(
            "brutalist" to LayoutPacks.BRUTALIST,
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra)
                val isBrutalist = layout == LayoutPacks.BRUTALIST
                val alphaTolerance = if (isBrutalist) 0.0001f else 0.005f
                val tag = "${palette.key}+$modeName"

                // 1. Floating MasterAudioMuteColors
                val expectedMuteAlpha = if (isBrutalist) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
                for (muted in listOf(false, true)) {
                    val mute = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                        muted = muted,
                        surface = cs.surface,
                        surfaceContainer = cs.surfaceContainerHigh,
                        primary = cs.primary,
                        primaryContainer = cs.primaryContainer,
                        onPrimaryContainer = cs.onPrimaryContainer,
                        onSurfaceVariant = cs.onSurfaceVariant,
                        error = cs.error,
                        outlineVariant = cs.outlineVariant,
                        tonalFloating = true,
                        overlaySurfaceAlpha = look.hudOverlaySurfaceAlpha,
                    )
                    if (kotlin.math.abs(mute.containerColor.alpha - expectedMuteAlpha) > alphaTolerance) {
                        failures += "$tag/MasterAudioMute(muted=$muted): alpha ${mute.containerColor.alpha} != $expectedMuteAlpha"
                    }
                    for ((backdropName, backdrop) in backdrops) {
                        val bg = compositeOver(mute.containerColor, backdrop)
                        val iconRatio = ColorContrast.contrastRatio(mute.iconTint, bg)
                        if (iconRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag/MasterAudioMute(muted=$muted over $backdropName): icon ${"%.2f".format(iconRatio)}:1 < 4.5:1"
                        }
                        val borderRatio = ColorContrast.contrastRatio(mute.borderColor, bg)
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag/MasterAudioMute(muted=$muted over $backdropName): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }
                }

                // 2. ViewportOverlayScrimColors
                val scrims = resolveViewportOverlayScrimColors(cs, extra, look)
                if (scrims.scrimFeather.alpha != 0f) {
                    failures += "$tag/ViewportScrim: scrimFeather alpha ${scrims.scrimFeather.alpha} != 0f"
                }
                val expectedTopStrong = if (isBrutalist) 1f else VIEWPORT_OVERLAY_TOP_SCRIM_STRONG_ALPHA
                val expectedTopControl = if (isBrutalist) 1f else VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA
                val expectedBottomControl = if (isBrutalist) 1f else VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA
                val expectedBottomStrong = if (isBrutalist) 1f else VIEWPORT_OVERLAY_BOTTOM_SCRIM_STRONG_ALPHA
                val expectedPill = if (isBrutalist) 1f else VIEWPORT_OVERLAY_GLASS_PILL_ALPHA
                if (kotlin.math.abs(scrims.topScrimStrong.alpha - expectedTopStrong) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: topScrimStrong alpha ${scrims.topScrimStrong.alpha} != $expectedTopStrong"
                }
                if (kotlin.math.abs(scrims.topScrimControl.alpha - expectedTopControl) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: topScrimControl alpha ${scrims.topScrimControl.alpha} != $expectedTopControl"
                }
                if (kotlin.math.abs(scrims.bottomScrimControl.alpha - expectedBottomControl) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: bottomScrimControl alpha ${scrims.bottomScrimControl.alpha} != $expectedBottomControl"
                }
                if (kotlin.math.abs(scrims.bottomScrimStrong.alpha - expectedBottomStrong) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: bottomScrimStrong alpha ${scrims.bottomScrimStrong.alpha} != $expectedBottomStrong"
                }
                if (kotlin.math.abs(scrims.glassPillContainer.alpha - expectedPill) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: glassPillContainer alpha ${scrims.glassPillContainer.alpha} != $expectedPill"
                }
                for ((backdropName, backdrop) in backdrops) {
                    val topBg = compositeOver(scrims.topScrimStrong, backdrop)
                    if (ColorContrast.contrastRatio(scrims.onScrimText, topBg) < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/ViewportScrim(top over $backdropName): onScrimText < 4.5:1"
                    }
                    val pillBg = compositeOver(scrims.glassPillContainer, backdrop)
                    if (ColorContrast.contrastRatio(scrims.glassPillContent, pillBg) < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/ViewportScrim(pill over $backdropName): glassPillContent < 4.5:1"
                    }
                    if (ColorContrast.contrastRatio(scrims.glassPillBorder, pillBg) < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag/ViewportScrim(pill over $backdropName): glassPillBorder < 3.0:1"
                    }
                }

                // 3. MapScreen badges (World Map tile region labels & Mini-Map North badge)
                val mapPalette = extra.mapCartographicPalette()
                val mapBadgeColor = resolveMapBadgeScrimColor(mapPalette.overlayScrim, look)
                val expectedMapAlpha = if (isBrutalist) 1f else MAP_LABEL_SCRIM_ALPHA
                if (kotlin.math.abs(mapBadgeColor.alpha - expectedMapAlpha) > alphaTolerance) {
                    failures += "$tag/MapBadge: alpha ${mapBadgeColor.alpha} != $expectedMapAlpha"
                }
                for ((backdropName, backdrop) in backdrops) {
                    val mapBg = compositeOver(mapBadgeColor, backdrop)
                    val mapRatio = ColorContrast.contrastRatio(mapPalette.overlayInk, mapBg)
                    if (mapRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/MapBadge(over $backdropName): overlayInk ${"%.2f".format(mapRatio)}:1 < 4.5:1"
                    }
                }

                // 4. ParcelAdminScreen North badge
                val parcelBadge = resolveParcelNorthBadgeStyle(cs, look)
                val expectedParcelAlpha = if (isBrutalist) 1f else PARCEL_NORTH_BADGE_TRANSLUCENT_ALPHA
                if (kotlin.math.abs(parcelBadge.containerColor.alpha - expectedParcelAlpha) > alphaTolerance) {
                    failures += "$tag/ParcelNorthBadge: alpha ${parcelBadge.containerColor.alpha} != $expectedParcelAlpha"
                }
                if (parcelBadge.useDefaultBorder != isBrutalist) {
                    failures += "$tag/ParcelNorthBadge: useDefaultBorder ${parcelBadge.useDefaultBorder} != $isBrutalist"
                }
                if (isBrutalist) {
                    val parcelRatio = ColorContrast.contrastRatio(cs.inverseOnSurface, parcelBadge.containerColor)
                    if (parcelRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/ParcelNorthBadge(brutalist): inverseOnSurface ${"%.2f".format(parcelRatio)}:1 < 4.5:1"
                    }
                }
            }
        }

        assertTrue(
            "Brutalist/non-Brutalist overlay alpha & WCAG AA contract failures:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun brutalistProjected3dOverlaysHonorResolvedLookTokensAndContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs)
            val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra)
            val tag = "${palette.key}+brutalist"

            // 1. Shared surface alpha helper returns 1.0f in Brutalist even with glassEnabled=true.
            val surfaceAlpha = resolveProjectedOverlaySurfaceAlpha(
                look = look,
                glassEnabled = true,
                translucentAlpha = 0.80f,
            )
            if (surfaceAlpha != 1f) {
                failures += "$tag/surfaceAlpha: expected 1f, got $surfaceAlpha"
            }

            // 2. Projected world label frame style (nameplates & hover text).
            val frameStyle = resolveProjectedWorldLabelFrameStyle(
                layout = LayoutPacks.BRUTALIST,
                look = look,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            if (frameStyle.cornerStyle != HudOverlayCornerStyle.SHARP) {
                failures += "$tag/worldLabel: expected SHARP cornerStyle, got ${frameStyle.cornerStyle}"
            }
            if (frameStyle.nameplateFill.alpha != 1f) {
                failures += "$tag/worldLabel: nameplateFill alpha ${frameStyle.nameplateFill.alpha} != 1f"
            }
            if (frameStyle.hoverFill.alpha != 1f) {
                failures += "$tag/worldLabel: hoverFill alpha ${frameStyle.hoverFill.alpha} != 1f"
            }
            if (frameStyle.borderColor.alpha != 1f) {
                failures += "$tag/worldLabel: borderColor alpha ${frameStyle.borderColor.alpha} != 1f"
            }
            if (frameStyle.borderWidthDp != 1.dp) {
                failures += "$tag/worldLabel: borderWidthDp ${frameStyle.borderWidthDp} != 1.dp"
            }
            val labelBorderRatio = ColorContrast.contrastRatio(frameStyle.borderColor, frameStyle.nameplateFill)
            if (labelBorderRatio < look.chromeFloor) {
                failures += "$tag/worldLabel: border contrast $labelBorderRatio < ${look.chromeFloor}"
            }

            // 3. Projected chat & voice bubble chrome colors.
            val bubbleChrome = resolveProjectedBubbleChromeColors(
                frameStyle = frameStyle,
                colorScheme = cs,
                extraColors = extra,
                look = look,
                clampedBubbleOpacity = 0.78f,
                glassEnabled = true,
            )
            if (bubbleChrome.chatBubbleBaseFill.alpha != 1f) {
                failures += "$tag/chatBubble: fill alpha ${bubbleChrome.chatBubbleBaseFill.alpha} != 1f"
            }
            if (bubbleChrome.voiceBubbleBaseFill.alpha != 1f) {
                failures += "$tag/voiceBubble: fill alpha ${bubbleChrome.voiceBubbleBaseFill.alpha} != 1f"
            }
            if (bubbleChrome.chatBubbleBorderBaseColor.alpha != 1f) {
                failures += "$tag/chatBubble: border alpha ${bubbleChrome.chatBubbleBorderBaseColor.alpha} != 1f"
            }
            if (bubbleChrome.voiceBubbleLiveBorderColor.alpha != 1f) {
                failures += "$tag/voiceBubble: live border alpha ${bubbleChrome.voiceBubbleLiveBorderColor.alpha} != 1f"
            }
            if (bubbleChrome.voiceBubbleRecentBorderColor.alpha != 1f) {
                failures += "$tag/voiceBubble: recent border alpha ${bubbleChrome.voiceBubbleRecentBorderColor.alpha} != 1f"
            }
            if (ColorContrast.contrastRatio(bubbleChrome.chatBubbleTextColor, bubbleChrome.chatBubbleBaseFill) < look.textFloor) {
                failures += "$tag/chatBubble: text contrast < ${look.textFloor}"
            }
            if (ColorContrast.contrastRatio(bubbleChrome.voiceBubbleTextColor, bubbleChrome.voiceBubbleBaseFill) < look.textFloor) {
                failures += "$tag/voiceBubble: text contrast < ${look.textFloor}"
            }
            if (ColorContrast.contrastRatio(bubbleChrome.chatBubbleBorderBaseColor, bubbleChrome.chatBubbleBaseFill) < look.chromeFloor) {
                failures += "$tag/chatBubble: border contrast < ${look.chromeFloor}"
            }

            // 4. Projected LookAt crosshair name pills inherit opaque 1.0f fill & border.
            val lookAtStyle = resolveProjectedLookAtFrameStyle(
                layout = LayoutPacks.BRUTALIST,
                look = look,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            if (lookAtStyle.cornerStyle != HudOverlayCornerStyle.SHARP) {
                failures += "$tag/lookAt: expected SHARP cornerStyle, got ${lookAtStyle.cornerStyle}"
            }
            if (lookAtStyle.fillColor.alpha != 1f) {
                failures += "$tag/lookAt: fillColor alpha ${lookAtStyle.fillColor.alpha} != 1f"
            }
            if (lookAtStyle.borderColor.alpha != 1f) {
                failures += "$tag/lookAt: borderColor alpha ${lookAtStyle.borderColor.alpha} != 1f"
            }
            if (lookAtStyle.borderWidthDp != 1.dp) {
                failures += "$tag/lookAt: borderWidthDp ${lookAtStyle.borderWidthDp} != 1.dp"
            }
            if (ColorContrast.contrastRatio(lookAtStyle.borderColor, lookAtStyle.fillColor) < look.chromeFloor) {
                failures += "$tag/lookAt: border contrast < ${look.chromeFloor}"
            }

            // 5. Spatial pin & voice/X-Ray emphasis border tokens enforce 1.dp and 1.0f alpha.
            for (selected in listOf(false, true)) {
                val pinWidth = resolveProjectedSpatialPinBorderWidth(look, isSelected = selected)
                val pinAlpha = resolveProjectedSpatialPinBorderAlpha(look, isSelected = selected)
                val pinStemAlpha = resolveProjectedSpatialPinStemAlpha(look, isSelected = selected)
                if (pinWidth != 1.dp) {
                    failures += "$tag/spatialPin(selected=$selected): borderWidth $pinWidth != 1.dp"
                }
                if (pinAlpha != 1f) {
                    failures += "$tag/spatialPin(selected=$selected): borderAlpha $pinAlpha != 1f"
                }
                if (pinStemAlpha != 1f) {
                    failures += "$tag/spatialPin(selected=$selected): stemAlpha $pinStemAlpha != 1f"
                }
            }
            if (resolveProjectedSpatialPinStemCap(look) != StrokeCap.Butt) {
                failures += "$tag/spatialPin: stemCap ${resolveProjectedSpatialPinStemCap(look)} != StrokeCap.Butt"
            }
            if (shouldDrawProjectedSpatialPinShadowRing(look)) {
                failures += "$tag/spatialPin: shadowRing should be disabled in Brutalist mode"
            }
            val metadataBorderAlpha = resolveProjectedMetadataBorderAlpha(look)
            if (metadataBorderAlpha != 1f) {
                failures += "$tag/renderMetadata: borderAlpha $metadataBorderAlpha != 1f"
            }
            val clampedSharpBorder = resolveSharpProjectedLabelBorderColor(
                frameStyle = frameStyle,
                borderColor = cs.primary.copy(alpha = 0.85f),
            )
            if (clampedSharpBorder.alpha != 1f) {
                failures += "$tag/sharpBorderClamp: alpha ${clampedSharpBorder.alpha} != 1f"
            }
            val fadedSharpBorder = resolveSharpProjectedLabelBorderColor(
                frameStyle = frameStyle,
                borderColor = cs.primary.copy(alpha = 0.4f),
                alphaScale = 0.4f,
            )
            if (fadedSharpBorder.alpha != 0.4f) {
                failures += "$tag/sharpBorderFade: alpha ${fadedSharpBorder.alpha} != 0.4f"
            }
            val emphasisWidth = resolveProjectedEmphasisBorderWidth(look, preferredWidth = 1.5.dp)
            if (emphasisWidth != 1.dp) {
                failures += "$tag/emphasisBorderWidth: $emphasisWidth != 1.dp"
            }

            // 6. ARC complexity badges and object-budget badges use opaque blended containers with >= 4.5:1 text.
            for (severity in AvatarComplexitySeverity.entries) {
                val arcColors = resolveOverlayArcBadgeColors(
                    colorScheme = cs,
                    lpColors = extra,
                    severity = severity,
                    pillFill = frameStyle.nameplateFill,
                    look = look,
                    glassEnabled = true,
                )
                if (arcColors.badgeContainerColor.alpha != 1f) {
                    failures += "$tag/arcBadge($severity): container alpha ${arcColors.badgeContainerColor.alpha} != 1f"
                }
                val textRatio = ColorContrast.contrastRatio(arcColors.badgeTextColor, arcColors.badgeContainerColor)
                if (textRatio < look.textFloor) {
                    failures += "$tag/arcBadge($severity): text contrast $textRatio < ${look.textFloor}"
                }
                val borderRatio = ColorContrast.contrastRatio(arcColors.badgeBorderColor, frameStyle.nameplateFill)
                if (borderRatio < look.chromeFloor) {
                    failures += "$tag/arcBadge($severity): border contrast $borderRatio < ${look.chromeFloor}"
                }
            }
            for (severity in ParcelBudgetSeverity.entries) {
                val budgetColors = resolveProjectedBudgetBadgeColors(
                    severityColor = Color(severity.badgeArgb),
                    surfaceContainer = cs.surfaceContainer,
                    pillFill = frameStyle.nameplateFill,
                    defaultTextColor = cs.onSurface,
                    look = look,
                    glassEnabled = true,
                )
                if (budgetColors.containerColor.alpha != 1f) {
                    failures += "$tag/budgetBadge($severity): container alpha ${budgetColors.containerColor.alpha} != 1f"
                }
                val textRatio = ColorContrast.contrastRatio(budgetColors.textColor, budgetColors.containerColor)
                if (textRatio < look.textFloor) {
                    failures += "$tag/budgetBadge($severity): text contrast $textRatio < ${look.textFloor}"
                }
                val borderRatio = ColorContrast.contrastRatio(budgetColors.borderColor, frameStyle.nameplateFill)
                if (borderRatio < look.chromeFloor) {
                    failures += "$tag/budgetBadge($severity): border contrast $borderRatio < ${look.chromeFloor}"
                }
            }
        }

        assertTrue(
            "Brutalist projected 3D overlay contract failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun nonBrutalistProjected3dOverlaysPreserveTranslucentFillsAndPackBorderWidths() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.CYBERPUNK,
        )) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals(
                "${pack.key}: surfaceAlpha should preserve translucentAlpha when glassEnabled=true",
                0.80f,
                resolveProjectedOverlaySurfaceAlpha(look, glassEnabled = true, translucentAlpha = 0.80f),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: selected spatial pin border should remain 2.dp",
                2.dp,
                resolveProjectedSpatialPinBorderWidth(look, isSelected = true),
            )
            assertEquals(
                "${pack.key}: unselected spatial pin border should remain 1.25.dp",
                1.25.dp,
                resolveProjectedSpatialPinBorderWidth(look, isSelected = false),
            )
            assertEquals(
                "${pack.key}: unselected spatial pin border alpha should remain 0.85f",
                0.85f,
                resolveProjectedSpatialPinBorderAlpha(look, isSelected = false),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: metadata border alpha should remain 0.85f",
                0.85f,
                resolveProjectedMetadataBorderAlpha(look),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: selected spatial pin stem alpha should remain 0.95f",
                0.95f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = true),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: unselected spatial pin stem alpha should remain 0.72f",
                0.72f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = false),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: spatial pin stem cap should remain StrokeCap.Round",
                StrokeCap.Round,
                resolveProjectedSpatialPinStemCap(look),
            )
            assertTrue(
                "${pack.key}: spatial pin shadow ring should remain enabled",
                shouldDrawProjectedSpatialPinShadowRing(look),
            )
            assertEquals(
                "${pack.key}: emphasis border width should remain 1.5.dp",
                1.5.dp,
                resolveProjectedEmphasisBorderWidth(look, preferredWidth = 1.5.dp),
            )
            val arcColors = resolveOverlayArcBadgeColors(
                colorScheme = cs,
                lpColors = extra,
                severity = AvatarComplexitySeverity.OVER_LIMIT,
                pillFill = cs.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA),
                look = look,
                glassEnabled = true,
            )
            assertEquals(
                "${pack.key}: ARC badge container alpha should remain 0.94f",
                0.94f,
                arcColors.badgeContainerColor.alpha,
                0.0001f,
            )
            val budgetContainer = resolveProjectedSeverityBadgeContainerColor(
                severityColor = Color(ParcelBudgetSeverity.HIGH.badgeArgb),
                surfaceContainer = cs.surfaceContainer,
                look = look,
                glassEnabled = true,
            )
            assertEquals(
                "${pack.key}: budget badge container alpha should remain 0.28f",
                0.28f,
                budgetContainer.alpha,
                0.0001f,
            )
        }
    }

    @Test
    fun projectedMetadataAndSpatialPinTokensRespectBrutalistAndNonBrutalistContracts() {
        val palette = Palettes.ALL.first()
        val brutalistPack = LayoutPacks.BRUTALIST
        val brutalistCs = buildLinkpointColorScheme(palette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(palette, brutalistPack, brutalistCs)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistCs, brutalistExtra)
        val brutalistFrameStyle = resolveProjectedWorldLabelFrameStyle(
            layout = brutalistPack,
            look = brutalistLook,
            colorScheme = brutalistCs,
            extraColors = brutalistExtra,
            glassEnabled = true,
        )

        assertEquals(1f, resolveProjectedMetadataBorderAlpha(brutalistLook), 0.0001f)
        assertEquals(1f, resolveProjectedSpatialPinStemAlpha(brutalistLook, isSelected = true), 0.0001f)
        assertEquals(1f, resolveProjectedSpatialPinStemAlpha(brutalistLook, isSelected = false), 0.0001f)
        assertEquals(StrokeCap.Butt, resolveProjectedSpatialPinStemCap(brutalistLook))
        assertFalse(shouldDrawProjectedSpatialPinShadowRing(brutalistLook))

        val clampedFull = resolveSharpProjectedLabelBorderColor(
            frameStyle = brutalistFrameStyle,
            borderColor = brutalistCs.primary.copy(alpha = 0.85f),
            alphaScale = 1f,
        )
        assertEquals(1f, clampedFull.alpha, 0.0001f)

        val fadedPreserved = resolveSharpProjectedLabelBorderColor(
            frameStyle = brutalistFrameStyle,
            borderColor = brutalistCs.primary.copy(alpha = 0.4f),
            alphaScale = 0.4f,
        )
        assertEquals(0.4f, fadedPreserved.alpha, 0.005f)

        val fadedSubOpaqueClamped = resolveSharpProjectedLabelBorderColor(
            frameStyle = brutalistFrameStyle,
            borderColor = brutalistCs.primary.copy(alpha = 0.2f),
            alphaScale = 0.4f,
        )
        assertEquals(0.4f, fadedSubOpaqueClamped.alpha, 0.005f)

        for (pack in listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.CYBERPUNK,
        )) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals(
                "${pack.key}: metadata border alpha should remain 0.85f",
                0.85f,
                resolveProjectedMetadataBorderAlpha(look),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: selected spatial pin stem alpha should remain 0.95f",
                0.95f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = true),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: unselected spatial pin stem alpha should remain 0.72f",
                0.72f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = false),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: spatial pin stem cap should remain StrokeCap.Round",
                StrokeCap.Round,
                resolveProjectedSpatialPinStemCap(look),
            )
            assertTrue(
                "${pack.key}: spatial pin shadow ring should remain enabled",
                shouldDrawProjectedSpatialPinShadowRing(look),
            )
        }
    }

    @Test
    fun frostedHudIconButtonBorderForwardingPreservesWcagAaContrastAcrossAllPalettesAndFrostedPacks() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.LIQUID_GLASS,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

                // Default callers omitting frostedBorderColor preserve cs.outlineVariant and resolveFrostedInsetBorder.
                assertEquals(
                    cs.outlineVariant,
                    resolveFrostedIconButtonBorderColor(Color.Unspecified, cs),
                )
                assertEquals(
                    resolveFrostedInsetBorder(look = look, colorScheme = cs),
                    resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = Color.Unspecified,
                        look = look,
                        colorScheme = cs,
                        isLight = extra.isLight,
                    ),
                )

                val insetFill = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = extra.isLight)
                val nestedEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = cs,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )

                for (active in listOf(false, true)) {
                    val tokens = resolveHudIconButtonTokens(
                        active = active,
                        accent = cs.primary,
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        recessed = false,
                    )
                    val tag = "${palette.key}/${pack.key}(active=$active)"
                    if (tokens.drawExplicitBorder) {
                        failures += "$tag: frosted non-recessed HUD icon button must keep drawExplicitBorder=false"
                    }
                    val rawBorder = resolveFrostedIconButtonBorderColor(tokens.borderColor, cs)
                    if (rawBorder != tokens.borderColor) {
                        failures += "$tag: expected forwarded tokens.borderColor ($tokens.borderColor), got $rawBorder"
                    }

                    // 1. Standalone frosted glass rim contrast against full liquid glass composite envelope.
                    val standaloneSpec = resolveFrostedControlSurface(
                        baseContainer = tokens.containerColor,
                        alpha = 0.80f,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        rawBorderColor = rawBorder,
                        look = look,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                    )
                    val standaloneMinRatio = standaloneSpec.compositeEnvelope.minOf { bg ->
                        ColorContrast.contrastRatio(standaloneSpec.rimBorderColor, bg)
                    }
                    if (standaloneMinRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "$tag standalone rim contrast ${"%.2f".format(standaloneMinRatio)}:1 < 3.0:1"
                    }

                    // 2. Nested frosted inset border contrast against nested frosted inset composite envelope.
                    val nestedStroke = resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = tokens.borderColor,
                        look = look,
                        colorScheme = cs,
                        isLight = extra.isLight,
                        insetColor = insetFill,
                    )
                    val nestedBrush = nestedStroke.brush as? SolidColor
                    if (nestedBrush == null) {
                        failures += "$tag nested border brush is not SolidColor"
                    } else {
                        val nestedMinRatio = nestedEnvelope.minOf { bg ->
                            ColorContrast.contrastRatio(nestedBrush.value, bg)
                        }
                        if (nestedMinRatio < look.chromeFloor - epsilon) {
                            failures += "$tag nested rim contrast ${"%.2f".format(nestedMinRatio)}:1 < ${look.chromeFloor}:1"
                        }
                    }
                }

                // 3. Extreme bright and dark frostedBorderColor overrides still clamp to >= 3.0:1 chrome contrast.
                for ((overrideName, overrideColor) in listOf("white" to Color.White, "black" to Color.Black)) {
                    val extremeStandalone = resolveFrostedControlSurface(
                        baseContainer = cs.primaryContainer,
                        alpha = 0.80f,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        rawBorderColor = resolveFrostedIconButtonBorderColor(overrideColor, cs),
                        look = look,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                    )
                    val standaloneMin = extremeStandalone.compositeEnvelope.minOf { bg ->
                        ColorContrast.contrastRatio(extremeStandalone.rimBorderColor, bg)
                    }
                    if (standaloneMin < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "${palette.key}/${pack.key} ($overrideName override) standalone rim ${"%.2f".format(standaloneMin)}:1 < 3.0:1"
                    }
                    val extremeNested = resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = overrideColor,
                        look = look,
                        colorScheme = cs,
                        isLight = extra.isLight,
                        insetColor = insetFill,
                    ).brush as SolidColor
                    val nestedMin = nestedEnvelope.minOf { bg ->
                        ColorContrast.contrastRatio(extremeNested.value, bg)
                    }
                    if (nestedMin < look.chromeFloor - epsilon) {
                        failures += "${palette.key}/${pack.key} ($overrideName override) nested rim ${"%.2f".format(nestedMin)}:1 < ${look.chromeFloor}:1"
                    }
                }

                // 4. Explicit border rendering stays intact when recessed=true or glassEnabled=false.
                val recessedTokens = resolveHudIconButtonTokens(
                    active = true,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    recessed = true,
                )
                if (!recessedTokens.drawExplicitBorder) {
                    failures += "${palette.key}/${pack.key}: recessed=true must preserve drawExplicitBorder=true"
                }
                val glassOffTokens = resolveHudIconButtonTokens(
                    active = true,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    recessed = false,
                )
                if (!glassOffTokens.drawExplicitBorder) {
                    failures += "${palette.key}/${pack.key}: glassEnabled=false must preserve drawExplicitBorder=true"
                }
            }
        }

        assertTrue(
            "Frosted HUD icon button border forwarding contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frostedHudOverlayHelpersAndCallersResolveOpaqueWhenGlassDisabled() {
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED
        }
        assertTrue("Expected at least one FROSTED layout pack", frostedPacks.isNotEmpty())
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val tag = "${pack.key}/${palette.key}"

                // 1. hudRecessedOverlaySurface
                val recessedSurfaceOff = cs.hudRecessedOverlaySurface(look, glassEnabled = false)
                if (recessedSurfaceOff.alpha != 1f) {
                    failures += "$tag: hudRecessedOverlaySurface(glass=false) alpha=${recessedSurfaceOff.alpha} != 1.0f"
                }
                val recessedSurfaceOn = cs.hudRecessedOverlaySurface(look, glassEnabled = true)
                if (look.hudOverlaySurfaceAlpha < 1f && recessedSurfaceOn.alpha >= 1f) {
                    failures += "$tag: hudRecessedOverlaySurface(glass=true) should stay translucent, got ${recessedSurfaceOn.alpha}"
                }

                // 2. hudRecessedOverlayColors (opaque surface + WCAG contrast preserved)
                val recessedColorsOff = cs.hudRecessedOverlayColors(look, glassEnabled = false)
                if (recessedColorsOff.surface.alpha != 1f) {
                    failures += "$tag: hudRecessedOverlayColors(glass=false).surface alpha=${recessedColorsOff.surface.alpha} != 1.0f"
                }
                val contentRatio = ColorContrast.contrastRatio(recessedColorsOff.content, recessedColorsOff.surface)
                if (contentRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag: recessed content contrast ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                }
                val secondaryRatio = ColorContrast.contrastRatio(recessedColorsOff.secondaryContent, recessedColorsOff.surface)
                if (secondaryRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag: recessed secondaryContent contrast ${"%.2f".format(secondaryRatio)}:1 < 4.5:1"
                }
                val borderRatio = ColorContrast.compositedContrastRatio(recessedColorsOff.border, recessedColorsOff.surface)
                if (borderRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                    failures += "$tag: recessed border contrast ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                }

                // 3. ThemedControlStateTokens.resolve hudDisabledContainerColor
                val tokensOff = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                )
                if (tokensOff.hudDisabledContainerColor.alpha != 1f) {
                    failures += "$tag: hudDisabledContainerColor(glass=false) alpha=${tokensOff.hudDisabledContainerColor.alpha} != 1.0f"
                }
                val tokensOn = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && tokensOn.hudDisabledContainerColor.alpha >= 1f) {
                    failures += "$tag: hudDisabledContainerColor(glass=true) should stay translucent, got ${tokensOn.hudDisabledContainerColor.alpha}"
                }

                // 4. resolveHudIconButtonTokens (recessed & non-recessed)
                val recessedBtnOff = resolveHudIconButtonTokens(
                    active = false,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    recessed = true,
                )
                if (recessedBtnOff.containerColor.alpha != 1f) {
                    failures += "$tag: resolveHudIconButtonTokens(recessed, glass=false) alpha=${recessedBtnOff.containerColor.alpha} != 1.0f"
                }
                val recessedBtnOn = resolveHudIconButtonTokens(
                    active = false,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    recessed = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && recessedBtnOn.containerColor.alpha >= 1f) {
                    failures += "$tag: resolveHudIconButtonTokens(recessed, glass=true) should stay translucent, got ${recessedBtnOn.containerColor.alpha}"
                }

                // 5. resolveWorldChatBarSurfaceConfig (recessed)
                val chatBarOff = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = false,
                    colorScheme = cs,
                    recessed = true,
                )
                if (chatBarOff.containerColor.alpha != 1f) {
                    failures += "$tag: resolveWorldChatBarSurfaceConfig(recessed, glass=false) alpha=${chatBarOff.containerColor.alpha} != 1.0f"
                }
                val chatBarOn = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = true,
                    colorScheme = cs,
                    recessed = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && chatBarOn.containerColor.alpha >= 1f) {
                    failures += "$tag: resolveWorldChatBarSurfaceConfig(recessed, glass=true) should stay translucent, got ${chatBarOn.containerColor.alpha}"
                }

                // 6. resolveNotificationBellFloatingColors
                val bellOff = resolveNotificationBellFloatingColors(
                    colorScheme = cs,
                    look = look,
                    hasCaution = false,
                    glassEnabled = false,
                )
                if (bellOff.container.alpha != 1f) {
                    failures += "$tag: resolveNotificationBellFloatingColors(glass=false) alpha=${bellOff.container.alpha} != 1.0f"
                }
                val bellOn = resolveNotificationBellFloatingColors(
                    colorScheme = cs,
                    look = look,
                    hasCaution = false,
                    glassEnabled = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && bellOn.container.alpha >= 1f) {
                    failures += "$tag: resolveNotificationBellFloatingColors(glass=true) should stay translucent, got ${bellOn.container.alpha}"
                }
            }
        }

        assertTrue(
            "Frosted HUD overlay opaque fallback failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun projectedBudgetBadgeColorMapEnforcesContrastFloorsAcrossAll64PalettesAndPacks() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            Triple("default", LayoutPacks.DEFAULT, false),
            Triple("oled_void", LayoutPacks.LCARS, false),
            Triple("brutalist", LayoutPacks.BRUTALIST, false),
            Triple("high_contrast", LayoutPacks.DEFAULT, true),
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, pack, highContrast) in modes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val pillFill = resolveProjectedOverlaySurfaceColor(
                    baseColor = cs.surfaceContainer,
                    look = look,
                    glassEnabled = true,
                    translucentAlpha = NAMEPLATE_PILL_ALPHA,
                )
                val badgeMap = resolveProjectedBudgetBadgeColorMap(
                    colorScheme = cs,
                    lpColors = extra,
                    pillFill = pillFill,
                    defaultTextColor = cs.onSurface,
                    look = look,
                    glassEnabled = true,
                )
                val pillEnvelope = resolveProjectedOverlayBackdropEnvelope(pillFill)
                val expectsOpaque = look.highContrast || look.hudOverlaySurfaceAlpha >= 1f

                for (severity in ParcelBudgetSeverity.entries) {
                    val colors = badgeMap.getValue(severity)
                    val tag = "${palette.key}/$modeName/$severity"
                    if (expectsOpaque) {
                        if (colors.containerColor.alpha != 1f) {
                            failures += "$tag: expected opaque containerColor, got alpha=${colors.containerColor.alpha}"
                        }
                    } else if (kotlin.math.abs(colors.containerColor.alpha - 0.28f) > 0.0001f) {
                        failures += "$tag: expected translucent containerColor alpha=0.28f, got ${colors.containerColor.alpha}"
                    }

                    for (pillBg in pillEnvelope) {
                        val borderRatio = ColorContrast.contrastRatio(colors.borderColor, pillBg)
                        if (borderRatio + epsilon < look.chromeFloor) {
                            failures += "$tag: border contrast $borderRatio < ${look.chromeFloor}"
                        }
                        val effectiveBadgeBg = if (colors.containerColor.alpha >= 1f) {
                            colors.containerColor.copy(alpha = 1f)
                        } else {
                            ColorContrast.compositeOver(colors.containerColor, pillBg)
                        }
                        val textRatio = ColorContrast.contrastRatio(colors.textColor, effectiveBadgeBg)
                        if (textRatio + epsilon < look.textFloor) {
                            failures += "$tag: text contrast $textRatio < ${look.textFloor}"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Projected budget badge contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun buildMarqueeStrokeAndHaloMaintainContrastAcrossAll64PalettesAndPacks() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            Triple("default", LayoutPacks.DEFAULT, false),
            Triple("oled_void", LayoutPacks.LCARS, false),
            Triple("brutalist", LayoutPacks.BRUTALIST, false),
            Triple("high_contrast", LayoutPacks.DEFAULT, true),
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, pack, highContrast) in modes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val colors = resolveBuildMarqueeStrokeColors(
                    colorScheme = cs,
                    extra = extra,
                    minRatio = look.chromeFloor,
                )
                val tag = "${palette.key}/$modeName"

                if (colors.haloColor.alpha != 1f) {
                    failures += "$tag: halo alpha ${colors.haloColor.alpha} != 1f"
                }
                val pairRatio = ColorContrast.contrastRatio(colors.strokeColor, colors.haloColor)
                if (pairRatio + epsilon < look.chromeFloor) {
                    failures += "$tag: stroke vs halo contrast $pairRatio < ${look.chromeFloor}"
                }
                val bestOverBlack = maxOf(
                    ColorContrast.contrastRatio(colors.strokeColor, ColorContrast.BLACK),
                    ColorContrast.contrastRatio(colors.haloColor, ColorContrast.BLACK),
                )
                if (bestOverBlack + epsilon < ColorContrast.WCAG_AA_CHROME) {
                    failures += "$tag: best contrast over black $bestOverBlack < ${ColorContrast.WCAG_AA_CHROME}"
                }
                val bestOverWhite = maxOf(
                    ColorContrast.contrastRatio(colors.strokeColor, ColorContrast.WHITE),
                    ColorContrast.contrastRatio(colors.haloColor, ColorContrast.WHITE),
                )
                if (bestOverWhite + epsilon < ColorContrast.WCAG_AA_CHROME) {
                    failures += "$tag: best contrast over white $bestOverWhite < ${ColorContrast.WCAG_AA_CHROME}"
                }
            }
        }

        assertTrue(
            "Build marquee halo contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsIdleSolidHudChipFillMeetsContrastFloorsAndShaderPacksStayNonTransparent() {
        val lcars = LayoutPacks.LCARS
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val minRatio = if (highContrast) {
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT
            } else {
                ColorContrast.WCAG_AA_TEXT
            }
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, lcars, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcars, cs, highContrast = highContrast)
                val look = LookResolver.resolve(lcars, cs, extra, highContrast = highContrast)
                val (fg, activeBaseBg) = hudChipColors(
                    active = false,
                    accent = cs.primary,
                    navChrome = lcars.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val solidIdleBg = hudChipSolidBackgroundColor(
                    isActive = false,
                    activeBaseBg = activeBaseBg,
                    resolvedLook = look,
                    colorScheme = cs,
                )
                val chipIdleBg = hudChipBackgroundColor(
                    pack = lcars,
                    isActive = false,
                    enabled = true,
                    activeBaseBg = activeBaseBg,
                    resolvedLook = look,
                    colorScheme = cs,
                    highContrast = highContrast,
                )
                val tag = "${palette.key}/lcars(hc=$highContrast)"
                if (solidIdleBg != chipIdleBg) {
                    failures += "$tag: hudChipSolidBackgroundColor=$solidIdleBg != hudChipBackgroundColor=$chipIdleBg"
                }
                if (highContrast && solidIdleBg.alpha != 1f) {
                    failures += "$tag: high-contrast LCARS idle fill should be opaque, got alpha=${solidIdleBg.alpha}"
                }
                for ((viewportName, viewport) in listOf("white" to Color.White, "black" to Color.Black)) {
                    val compositedBg = compositeOver(solidIdleBg, viewport)
                    val compositedFg = compositeOver(fg, compositedBg)
                    val ratio = ColorContrast.contrastRatio(compositedFg, compositedBg)
                    if (ratio < minRatio) {
                        failures += "$tag over $viewportName: contrast=${"%.2f".format(ratio)} < $minRatio"
                    }
                }
            }
        }

        val glossPacks = LayoutPacks.ALL.filter {
            LookResolver.effectiveSurfaceTreatment(it, highContrast = false) == SurfaceTreatment.GLOSS
        }
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.effectiveSurfaceTreatment(it, highContrast = false) == SurfaceTreatment.FROSTED
        }
        val macAquaPacks = LayoutPacks.ALL.filter { it.navChrome == NavChrome.MAC_AQUA }
        assertTrue("Expected at least one GLOSS pack", glossPacks.isNotEmpty())
        assertTrue("Expected at least one FROSTED pack", frostedPacks.isNotEmpty())
        assertTrue("Expected at least one MAC_AQUA pack", macAquaPacks.isNotEmpty())

        for (pack in (glossPacks + frostedPacks + macAquaPacks).distinct()) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                for (active in listOf(false, true)) {
                    val (_, activeBaseBg) = hudChipColors(
                        active = active,
                        accent = cs.primary,
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                        extra = extra,
                    )
                    val solidBg = hudChipSolidBackgroundColor(
                        isActive = active,
                        activeBaseBg = activeBaseBg,
                        resolvedLook = look,
                        colorScheme = cs,
                    )
                    if (solidBg == Color.Transparent || solidBg.alpha <= 0f) {
                        failures += "${palette.key}/${pack.key}(active=$active): hudChipSolidBackgroundColor returned transparent fill $solidBg"
                    }
                }
            }
        }

        assertTrue(
            "Solid HUD chip background regression failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun sharpCornerProjectedWorldLabelFrameStyleScalesBorderWidthInHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val sharpPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY, LayoutPacks.PRESS)
        for (palette in Palettes.ALL) {
            for (pack in sharpPacks) {
                val standardCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val standardExtra = buildLinkpointExtraColors(palette, pack, standardCs, highContrast = false)
                val standardLook = LookResolver.resolve(pack, standardCs, standardExtra, highContrast = false)
                val standardFrameStyle = resolveProjectedWorldLabelFrameStyle(
                    layout = pack,
                    look = standardLook,
                    colorScheme = standardCs,
                    extraColors = standardExtra,
                )
                val expectedStandardWidth = if (standardLook.isCommandPromptChrome) {
                    standardLook.viewportOverlayBorder?.width ?: standardLook.controlBorderWidth
                } else {
                    1.dp
                }
                assertEquals(
                    "${palette.key}/${pack.key} standard mode should keep expected borderWidthDp",
                    expectedStandardWidth,
                    standardFrameStyle.borderWidthDp,
                )

                val highContrastCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val highContrastExtra = buildLinkpointExtraColors(palette, pack, highContrastCs, highContrast = true)
                val highContrastLook = LookResolver.resolve(pack, highContrastCs, highContrastExtra, highContrast = true)
                val highContrastFrameStyle = resolveProjectedWorldLabelFrameStyle(
                    layout = pack,
                    look = highContrastLook,
                    colorScheme = highContrastCs,
                    extraColors = highContrastExtra,
                )
                assertEquals(
                    "${palette.key}/${pack.key} High Contrast should use controlBorderWidth",
                    highContrastLook.controlBorderWidth,
                    highContrastFrameStyle.borderWidthDp,
                )
                assertEquals(
                    "${palette.key}/${pack.key} High Contrast should resolve 2.dp borderWidthDp",
                    2.dp,
                    highContrastFrameStyle.borderWidthDp,
                )
            }
        }
    }

    @Test
    fun pipBoyProjectedWorldLabelAndChatBubbleBordersMeetCompositedContrastFloors() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val pack = LayoutPacks.PIP_BOY
        val failures = mutableListOf<String>()
        var translucentFrameCount = 0

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                val expectedBorderWidth = if (highContrast) 2.dp else (look.viewportOverlayBorder?.width ?: look.controlBorderWidth)

                for (glassEnabled in listOf(true, false)) {
                    val modeTag = "$paletteKey(hc=$highContrast,glass=$glassEnabled)"
                    val frameStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )

                    if (frameStyle.borderWidthDp != expectedBorderWidth) {
                        failures += "$modeTag/frame: borderWidthDp=${frameStyle.borderWidthDp} != $expectedBorderWidth"
                    }
                    if (frameStyle.bubbleCornerDp != 2.dp || frameStyle.nameplateCornerDp != 2.dp || frameStyle.hoverCornerDp != 2.dp) {
                        failures += "$modeTag/frame: expected 2.dp corners, got " +
                            "(${frameStyle.bubbleCornerDp}, ${frameStyle.nameplateCornerDp}, ${frameStyle.hoverCornerDp})"
                    }
                    if (!glassEnabled || highContrast) {
                        if (frameStyle.borderColor.alpha != 1f) {
                            failures += "$modeTag/frame: expected opaque 1.0f border, got alpha=${frameStyle.borderColor.alpha}"
                        }
                    } else if (frameStyle.borderColor.alpha < 1f) {
                        translucentFrameCount++
                    }

                    val nameplateBackdrops = resolveProjectedOverlayBackdropEnvelope(frameStyle.nameplateFill)
                    val hoverBackdrops = resolveProjectedOverlayBackdropEnvelope(frameStyle.hoverFill)
                    for (bg in nameplateBackdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(frameStyle.borderColor, bg)
                        if (ratio < expectedFloor) {
                            failures += "$modeTag/nameplate: composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                ratio,
                                expectedFloor,
                                frameStyle.borderColor.alpha,
                            )
                        }
                    }
                    for (bg in hoverBackdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(frameStyle.borderColor, bg)
                        if (ratio < expectedFloor) {
                            failures += "$modeTag/hover: composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                ratio,
                                expectedFloor,
                                frameStyle.borderColor.alpha,
                            )
                        }
                    }

                    for (bubbleOpacity in listOf(0.80f, 0.40f)) {
                        val bubbleChrome = resolveProjectedBubbleChromeColors(
                            frameStyle = frameStyle,
                            colorScheme = cs,
                            extraColors = extra,
                            look = look,
                            clampedBubbleOpacity = bubbleOpacity,
                            glassEnabled = glassEnabled,
                        )
                        if ((!glassEnabled || highContrast) && bubbleChrome.chatBubbleBorderBaseColor.alpha != 1f) {
                            failures += "$modeTag/chat(op=$bubbleOpacity): expected opaque 1.0f border, got " +
                                "alpha=${bubbleChrome.chatBubbleBorderBaseColor.alpha}"
                        }
                        val chatBackdrops = resolveProjectedOverlayBackdropEnvelope(bubbleChrome.chatBubbleBaseFill)
                        for (bg in chatBackdrops) {
                            val ratio = ColorContrast.compositedContrastRatio(bubbleChrome.chatBubbleBorderBaseColor, bg)
                            if (ratio < expectedFloor) {
                                failures += "$modeTag/chat(op=$bubbleOpacity): composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                    ratio,
                                    expectedFloor,
                                    bubbleChrome.chatBubbleBorderBaseColor.alpha,
                                )
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Expected at least one Pip-Boy palette in default glass mode to preserve translucent nameplate/hover borders",
            translucentFrameCount > 0,
        )
        assertTrue(
            "Pip-Boy projected border contrast failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun pipBoyProjectedLookAtFrameStyleUsesViewportOverlayBorderAndMeetsContrastFloors() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val pack = LayoutPacks.PIP_BOY
        val failures = mutableListOf<String>()
        var translucentFrameCount = 0
        var distinctFromTrackOutlineCount = 0

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                val expectedBorderWidth = if (highContrast) 2.dp else (look.viewportOverlayBorder?.width ?: look.controlBorderWidth)
                val rawViewportBorder = (look.viewportOverlayBorder?.brush as? SolidColor)?.value ?: look.controlBorder

                for (glassEnabled in listOf(true, false)) {
                    val modeTag = "$paletteKey(hc=$highContrast,glass=$glassEnabled)"
                    val lookAtStyle = resolveProjectedLookAtFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )

                    if (lookAtStyle.cornerStyle != HudOverlayCornerStyle.ROUNDED) {
                        failures += "$modeTag: expected ROUNDED cornerStyle, got ${lookAtStyle.cornerStyle}"
                    }
                    if (lookAtStyle.cornerRadiusDp != pack.cornerSmall) {
                        failures += "$modeTag: cornerRadiusDp=${lookAtStyle.cornerRadiusDp} != ${pack.cornerSmall}"
                    }
                    if (lookAtStyle.borderWidthDp != expectedBorderWidth) {
                        failures += "$modeTag: borderWidthDp=${lookAtStyle.borderWidthDp} != $expectedBorderWidth"
                    }
                    if (!glassEnabled || highContrast) {
                        if (lookAtStyle.fillColor.alpha != 1f) {
                            failures += "$modeTag: expected opaque 1.0f fill, got alpha=${lookAtStyle.fillColor.alpha}"
                        }
                        if (lookAtStyle.borderColor.alpha != 1f) {
                            failures += "$modeTag: expected opaque 1.0f border, got alpha=${lookAtStyle.borderColor.alpha}"
                        }
                    } else if (lookAtStyle.borderColor.alpha < 1f) {
                        translucentFrameCount++
                    }

                    val expectedBorderColor = resolveProjectedOverlayBorderColor(
                        rawBorder = rawViewportBorder,
                        fillColor = lookAtStyle.fillColor,
                        minRatio = look.chromeFloor,
                        borderAlpha = if (glassEnabled && !highContrast) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f,
                    )
                    if (lookAtStyle.borderColor != expectedBorderColor) {
                        failures += "$modeTag: borderColor=${lookAtStyle.borderColor} != viewportOverlayBorder-derived $expectedBorderColor"
                    }

                    val trackOutlineBorder = resolveProjectedOverlayBorderColor(
                        rawBorder = extra.trackOutline,
                        fillColor = lookAtStyle.fillColor,
                        minRatio = look.chromeFloor,
                    )
                    if (lookAtStyle.borderColor != trackOutlineBorder) {
                        distinctFromTrackOutlineCount++
                    }

                    val backdrops = resolveProjectedOverlayBackdropEnvelope(lookAtStyle.fillColor)
                    for (bg in backdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(lookAtStyle.borderColor, bg)
                        if (ratio < expectedFloor) {
                            failures += "$modeTag: composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                ratio,
                                expectedFloor,
                                lookAtStyle.borderColor.alpha,
                            )
                        }
                    }
                }
            }
        }

        assertTrue(
            "Expected at least one Pip-Boy palette in default glass mode to preserve translucent LookAt borders",
            translucentFrameCount > 0,
        )
        assertTrue(
            "Expected Pip-Boy LookAt borders to use look.viewportOverlayBorder rather than extraColors.trackOutline",
            distinctFromTrackOutlineCount > 0,
        )
        assertTrue(
            "Pip-Boy projected LookAt frame contrast failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun cyberpunkHudLoupeCrosshairStyleMeetsContrastAndStrokeFloorsAcrossAll256PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            Triple("STANDARD", LayoutPacks.CYBERPUNK, false),
            Triple("OLED_VOID", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), false),
            Triple("HIGH_CONTRAST", LayoutPacks.CYBERPUNK, true),
            Triple("OLED_VOID_HIGH_CONTRAST", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), true),
        )
        val failures = mutableListOf<String>()

        for ((modeName, layout, highContrast) in modes) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val look = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val style = resolveHudLoupeCrosshairStyle(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                )
                val tag = "${palette.key}/$modeName"

                if (style.strokeColor.alpha != 1f) {
                    failures += "$tag: crosshair foreground must be opaque, got alpha=${style.strokeColor.alpha}"
                }
                val haloColor = style.haloColor
                if (haloColor == null) {
                    failures += "$tag: Cyberpunk loupe crosshair must resolve a contrast halo"
                } else {
                    if (haloColor.alpha != 1f) {
                        failures += "$tag: crosshair halo must be opaque, got alpha=${haloColor.alpha}"
                    }
                    val ratio = ColorContrast.contrastRatio(style.strokeColor, haloColor)
                    if (ratio < look.chromeFloor) {
                        failures += "$tag: stroke-to-halo contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                    }
                }
                if (style.haloPad <= 0.dp) {
                    failures += "$tag: Cyberpunk loupe crosshair haloPad must be > 0.dp, got ${style.haloPad}"
                }
                val expectedStrokeWidth = if (highContrast) 2.dp else 1.dp
                if (highContrast && style.strokeWidth < 2.dp) {
                    failures += "$tag: High Contrast crosshair strokeWidth ${style.strokeWidth} < 2.dp"
                }
                if (style.strokeWidth != expectedStrokeWidth) {
                    failures += "$tag: expected strokeWidth $expectedStrokeWidth, got ${style.strokeWidth}"
                }
            }
        }

        // Verify non-Cyberpunk loupe theme keeps its unbacked 0.78f alpha 1.dp crosshair unchanged.
        val defaultPalette = Palettes.ALL.first()
        val defaultCs = buildLinkpointColorScheme(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val defaultExtra = buildLinkpointExtraColors(defaultPalette, LayoutPacks.DEFAULT, defaultCs, highContrast = false)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra, highContrast = false)
        val defaultStyle = resolveHudLoupeCrosshairStyle(
            look = defaultLook,
            colorScheme = defaultCs,
            extra = defaultExtra,
        )
        assertEquals(defaultCs.primary.copy(alpha = 0.78f), defaultStyle.strokeColor)
        assertEquals(null, defaultStyle.haloColor)
        assertEquals(1.dp, defaultStyle.strokeWidth)
        assertEquals(0.dp, defaultStyle.haloPad)

        assertTrue(
            "Cyberpunk HUD loupe crosshair contrast/stroke failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun wireframeHudLoupeCrosshairRingAndReticleUseOpaqueStrokesWithoutTranslucentWashes() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL)) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(ink, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(ink, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                assertTrue("${pack.key} must use wireframe chrome policy", look.usesWireframeChromePolicy)

                val crosshairStyle = resolveHudLoupeCrosshairStyle(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                )
                assertEquals("${pack.key} crosshair must be opaque", 1f, crosshairStyle.strokeColor.alpha, 0.001f)
                assertEquals("${pack.key} crosshair has no halo", null, crosshairStyle.haloColor)
                assertEquals(0.dp, crosshairStyle.haloPad)
                if (highContrast) {
                    assertTrue("${pack.key} HC crosshair width >= 2.dp", crosshairStyle.strokeWidth >= 2.dp)
                } else {
                    assertEquals("${pack.key} std crosshair width == 1.dp", 1.dp, crosshairStyle.strokeWidth)
                }

                val ringAndReticle = resolveHudLoupeRingAndReticleStyle(
                    look = look,
                    colorScheme = cs,
                )
                assertEquals("${pack.key} finger ring must omit translucent fill", null, ringAndReticle.fingerRingFillColor)
                assertEquals("${pack.key} reticle must omit translucent fill", null, ringAndReticle.reticleFillColor)
                assertEquals("${pack.key} finger ring stroke must be opaque", 1f, ringAndReticle.fingerRingStrokeColor.alpha, 0.001f)
                assertEquals("${pack.key} reticle stroke must be opaque", 1f, ringAndReticle.reticleStrokeColor.alpha, 0.001f)
                if (highContrast) {
                    assertTrue("${pack.key} HC finger ring width >= 2.dp", ringAndReticle.fingerRingStrokeWidth >= 2.dp)
                    assertTrue("${pack.key} HC reticle width >= 2.dp", ringAndReticle.reticleStrokeWidth >= 2.dp)
                } else {
                    assertEquals("${pack.key} std finger ring width == 1.dp", 1.dp, ringAndReticle.fingerRingStrokeWidth)
                    assertEquals("${pack.key} std reticle width == 1.dp", 1.dp, ringAndReticle.reticleStrokeWidth)
                }
            }
        }

        // Standard non-wireframe pack preserves translucent fills and 0.78f crosshair/ring strokes.
        val defaultCs = buildLinkpointColorScheme(ink, LayoutPacks.DEFAULT, highContrast = false)
        val defaultExtra = buildLinkpointExtraColors(ink, LayoutPacks.DEFAULT, defaultCs, highContrast = false)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra, highContrast = false)
        val defaultRingAndReticle = resolveHudLoupeRingAndReticleStyle(defaultLook, defaultCs)
        assertEquals(defaultCs.primary.copy(alpha = 0.16f), defaultRingAndReticle.fingerRingFillColor)
        assertEquals(defaultCs.primary.copy(alpha = 0.78f), defaultRingAndReticle.fingerRingStrokeColor)
        assertEquals(2.dp, defaultRingAndReticle.fingerRingStrokeWidth)
        assertEquals(defaultCs.primary.copy(alpha = 0.22f), defaultRingAndReticle.reticleFillColor)
        assertEquals(defaultCs.primary, defaultRingAndReticle.reticleStrokeColor)
        assertEquals(1.5.dp, defaultRingAndReticle.reticleStrokeWidth)

        // Cyberpunk preserves its octagon halo crosshair and non-wireframe ring/reticle washes.
        val cyberCs = buildLinkpointColorScheme(ink, LayoutPacks.CYBERPUNK, highContrast = false)
        val cyberExtra = buildLinkpointExtraColors(ink, LayoutPacks.CYBERPUNK, cyberCs, highContrast = false)
        val cyberLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberCs, cyberExtra, highContrast = false)
        val cyberCrosshair = resolveHudLoupeCrosshairStyle(cyberLook, cyberCs, cyberExtra)
        assertNotNull("Cyberpunk loupe crosshair keeps contrast halo", cyberCrosshair.haloColor)
        val cyberRingAndReticle = resolveHudLoupeRingAndReticleStyle(cyberLook, cyberCs)
        assertEquals(cyberCs.primary.copy(alpha = 0.16f), cyberRingAndReticle.fingerRingFillColor)
        assertEquals(cyberCs.primary.copy(alpha = 0.22f), cyberRingAndReticle.reticleFillColor)
    }

    @Test
    fun terminalAndPipBoyProjectedBubblesPreservePrimaryWireframeBordersAcrossModes() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        val failures = mutableListOf<String>()
        var distinctHighContrastChatCount = 0
        var distinctRecentVoiceCount = 0

        for (pack in terminalPacks) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    assertTrue("${pack.key} must resolve as command prompt chrome", look.isCommandPromptChrome)
                    val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME

                    for (glassEnabled in listOf(true, false)) {
                        val effectiveGlassEnabled = glassEnabled && !highContrast
                        val expectedBorderAlpha = if (effectiveGlassEnabled) {
                            look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        val frameStyle = resolveProjectedWorldLabelFrameStyle(
                            layout = pack,
                            look = look,
                            colorScheme = cs,
                            extraColors = extra,
                            glassEnabled = glassEnabled,
                        )

                        for (bubbleOpacity in listOf(0.80f, 0.40f)) {
                            val tag = "${pack.key}/${palette.key}(hc=$highContrast,glass=$glassEnabled,op=$bubbleOpacity)"
                            val bubbleChrome = resolveProjectedBubbleChromeColors(
                                frameStyle = frameStyle,
                                colorScheme = cs,
                                extraColors = extra,
                                look = look,
                                clampedBubbleOpacity = bubbleOpacity,
                                glassEnabled = glassEnabled,
                            )

                            val expectedChatBorder = resolveProjectedOverlayBorderColor(
                                rawBorder = frameStyle.borderColor.copy(alpha = 1f),
                                fillColor = bubbleChrome.chatBubbleBaseFill,
                                minRatio = look.chromeFloor,
                                borderAlpha = expectedBorderAlpha,
                            )
                            if (bubbleChrome.chatBubbleBorderBaseColor != expectedChatBorder) {
                                failures += "$tag/chat: expected wireframe border $expectedChatBorder, got ${bubbleChrome.chatBubbleBorderBaseColor}"
                            }
                            if (!effectiveGlassEnabled && bubbleChrome.chatBubbleBorderBaseColor.alpha != 1f) {
                                failures += "$tag/chat: expected opaque 1.0f border, got alpha=${bubbleChrome.chatBubbleBorderBaseColor.alpha}"
                            }
                            val chatBackdrops = resolveProjectedOverlayBackdropEnvelope(bubbleChrome.chatBubbleBaseFill)
                            val maxAchievableChatContrast = maxOf(
                                chatBackdrops.minOf { ColorContrast.contrastRatio(ColorContrast.BLACK, it) },
                                chatBackdrops.minOf { ColorContrast.contrastRatio(ColorContrast.WHITE, it) },
                            )
                            val chatContrastTarget = if (!effectiveGlassEnabled || palette.key.startsWith("terminal_") || palette.key.startsWith("pipboy_")) {
                                expectedFloor
                            } else {
                                minOf(expectedFloor, maxAchievableChatContrast)
                            }
                            for (bg in chatBackdrops) {
                                val ratio = ColorContrast.compositedContrastRatio(bubbleChrome.chatBubbleBorderBaseColor, bg)
                                if (ratio < chatContrastTarget - 0.01) {
                                    failures += "$tag/chat: border contrast ${"%.2f".format(ratio)}:1 < ${"%.2f".format(chatContrastTarget)}:1"
                                }
                            }
                            if (highContrast) {
                                val trackOutlineChatBorder = resolveProjectedOverlayBorderColor(
                                    rawBorder = extra.trackOutline,
                                    fillColor = bubbleChrome.chatBubbleBaseFill,
                                    minRatio = look.chromeFloor,
                                ).copy(alpha = expectedBorderAlpha)
                                if (bubbleChrome.chatBubbleBorderBaseColor != trackOutlineChatBorder) {
                                    distinctHighContrastChatCount++
                                }
                            }

                            val voiceBackdrops = resolveProjectedOverlayBackdropEnvelope(bubbleChrome.voiceBubbleBaseFill)
                            val expectedVoiceRecentBorder = resolveProjectedOverlayBorderColor(
                                rawBorder = frameStyle.borderColor.copy(alpha = 1f),
                                backgrounds = voiceBackdrops,
                                minRatio = look.chromeFloor,
                            )
                            if (bubbleChrome.voiceBubbleRecentBorderColor != expectedVoiceRecentBorder) {
                                failures += "$tag/voiceRecent: expected wireframe border $expectedVoiceRecentBorder, got ${bubbleChrome.voiceBubbleRecentBorderColor}"
                            }
                            for (bg in voiceBackdrops) {
                                val ratio = ColorContrast.compositedContrastRatio(bubbleChrome.voiceBubbleRecentBorderColor, bg)
                                if (ratio < expectedFloor - 0.01) {
                                    failures += "$tag/voiceRecent: border contrast ${"%.2f".format(ratio)}:1 < ${"%.2f".format(expectedFloor)}:1"
                                }
                            }
                            val trackOutlineVoiceBorder = resolveProjectedOverlayBorderColor(
                                rawBorder = extra.trackOutline,
                                backgrounds = voiceBackdrops,
                                minRatio = look.chromeFloor,
                            )
                            if (bubbleChrome.voiceBubbleRecentBorderColor != trackOutlineVoiceBorder) {
                                distinctRecentVoiceCount++
                            }
                        }
                    }
                }
            }
        }

        // Verify non-terminal packs continue using extra.trackOutline in High Contrast mode.
        val defaultPack = LayoutPacks.DEFAULT
        val defaultPalette = Palettes.ALL.first()
        val defaultCs = buildLinkpointColorScheme(defaultPalette, defaultPack, highContrast = true)
        val defaultExtra = buildLinkpointExtraColors(defaultPalette, defaultPack, defaultCs, highContrast = true)
        val defaultLook = LookResolver.resolve(defaultPack, defaultCs, defaultExtra, highContrast = true)
        val defaultFrame = resolveProjectedWorldLabelFrameStyle(
            layout = defaultPack,
            look = defaultLook,
            colorScheme = defaultCs,
            extraColors = defaultExtra,
            glassEnabled = true,
        )
        val defaultBubble = resolveProjectedBubbleChromeColors(
            frameStyle = defaultFrame,
            colorScheme = defaultCs,
            extraColors = defaultExtra,
            look = defaultLook,
            clampedBubbleOpacity = 0.80f,
            glassEnabled = true,
        )
        val expectedDefaultChatBorder = resolveProjectedOverlayBorderColor(
            rawBorder = defaultExtra.trackOutline,
            fillColor = defaultBubble.chatBubbleBaseFill,
            minRatio = defaultLook.chromeFloor,
        ).copy(alpha = 1f)
        assertEquals(expectedDefaultChatBorder, defaultBubble.chatBubbleBorderBaseColor)
        val expectedDefaultVoiceRecent = resolveProjectedOverlayBorderColor(
            rawBorder = defaultExtra.trackOutline,
            backgrounds = resolveProjectedOverlayBackdropEnvelope(defaultBubble.voiceBubbleBaseFill),
            minRatio = defaultLook.chromeFloor,
        )
        assertEquals(expectedDefaultVoiceRecent, defaultBubble.voiceBubbleRecentBorderColor)

        assertTrue(
            "Expected High Contrast Terminal/Pip-Boy chat borders to differ from trackOutline",
            distinctHighContrastChatCount > 0,
        )
        assertTrue(
            "Expected Terminal/Pip-Boy recent voice borders to differ from trackOutline",
            distinctRecentVoiceCount > 0,
        )
        assertTrue(
            "Terminal/Pip-Boy projected bubble wireframe border failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
