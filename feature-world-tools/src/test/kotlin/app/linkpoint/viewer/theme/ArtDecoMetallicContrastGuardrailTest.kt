package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveArtDecoSteppedFrameTopStyle
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import app.linkpoint.viewer.ui.resolveMoreHubTileArtDecoSurfaceBackground
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.1 AA non-text (3.0:1) and high-contrast (4.5:1)
 * contrast guardrail for [resolveArtDecoMetallicStyle] across standard, reduced-motion,
 * high-contrast, and unfocused states on Art Deco (`NavChrome.LEFT_RAIL` / `LayoutPacks.RULE_RAIL`)
 * chrome surfaces.
 */
class ArtDecoMetallicContrastGuardrailTest {

    private data class ModeSpec(
        val label: String,
        val reducedMotion: Boolean,
        val highContrast: Boolean,
        val isFocused: Boolean,
    )

    @Test
    fun allArtDecoMetallicStylesMeetWcagAaAcrossAll64PalettesAndModes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        assertEquals(NavChrome.LEFT_RAIL, layout.navChrome)
        val modes = listOf(
            ModeSpec("standard", reducedMotion = false, highContrast = false, isFocused = true),
            ModeSpec("reducedMotion", reducedMotion = true, highContrast = false, isFocused = true),
            ModeSpec("highContrast", reducedMotion = false, highContrast = true, isFocused = true),
            ModeSpec("unfocused", reducedMotion = false, highContrast = false, isFocused = false),
            ModeSpec("unfocusedHighContrast", reducedMotion = false, highContrast = true, isFocused = false),
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolvedStandard = LookResolver.resolve(layout, cs, extra, highContrast = false)
            val resolvedHighContrast = LookResolver.resolve(layout, cs, extra, highContrast = true)

            for (mode in modes) {
                val resolved = if (mode.highContrast) resolvedHighContrast else resolvedStandard
                val focusedFloater = resolved.resolveFloaterChrome(isActive = true, isShaded = false)
                val unfocusedFloater = resolved.resolveFloaterChrome(isActive = false, isShaded = false)
                val focusedTitleBarBg = ColorContrast.compositeOver(
                    foreground = focusedFloater.titleBarBackground,
                    background = focusedFloater.windowSurface.copy(alpha = 1f),
                )
                val unfocusedTitleBarBg = ColorContrast.compositeOver(
                    foreground = unfocusedFloater.titleBarBackground,
                    background = unfocusedFloater.windowSurface.copy(alpha = 1f),
                )
                val surfaces = listOf(
                    "surface" to cs.surface,
                    "surfaceContainerLow" to cs.surfaceContainerLow,
                    "panelSurface" to resolved.panelSurface,
                    "floaterTitleBarFocused" to focusedTitleBarBg,
                    "floaterTitleBarUnfocused" to unfocusedTitleBarBg,
                )

                for ((surfaceLabel, surfaceColor) in surfaces) {
                    val tag = "${palette.key}[$surfaceLabel/${mode.label}]"
                    val contrastFloor = if (mode.highContrast) {
                        ColorContrast.WCAG_AA_TEXT
                    } else {
                        ColorContrast.WCAG_AA_CHROME
                    }
                    val fallbackAccent = if (mode.isFocused) cs.primary else cs.outlineVariant
                    val style = resolveArtDecoMetallicStyle(
                        metallic = extra.metallic,
                        fallbackAccent = fallbackAccent,
                        reducedMotion = mode.reducedMotion,
                        highContrast = mode.highContrast,
                        isFocused = mode.isFocused,
                        surfaceBackground = surfaceColor,
                    )

                    if (mode.reducedMotion || mode.highContrast || !mode.isFocused) {
                        if (style.useGradient) {
                            failures += "$tag: expected useGradient=false"
                        }
                    }

                    checkOpaqueContrast(
                        failures = failures,
                        label = "$tag solidColor",
                        fg = style.solidColor,
                        bg = surfaceColor,
                        minRatio = contrastFloor,
                    )
                    checkOpaqueContrast(
                        failures = failures,
                        label = "$tag subtleColor",
                        fg = style.subtleColor,
                        bg = surfaceColor,
                        minRatio = contrastFloor,
                    )
                    val perimeter = style.perimeterColor
                    if (perimeter == null) {
                        failures += "$tag perimeterColor: expected non-null calibrated perimeter"
                    } else {
                        checkOpaqueContrast(
                            failures = failures,
                            label = "$tag perimeterColor",
                            fg = perimeter,
                            bg = surfaceColor,
                            minRatio = contrastFloor,
                        )
                    }
                    assertTrue("$tag must provide at least one gradient stop", style.gradientStops.isNotEmpty())
                    style.gradientStops.forEachIndexed { index, stop ->
                        checkOpaqueContrast(
                            failures = failures,
                            label = "$tag gradientStops[$index]",
                            fg = stop,
                            bg = surfaceColor,
                            minRatio = contrastFloor,
                        )
                    }
                }
            }
        }

        assertTrue(
            "Art Deco metallic styles failed WCAG 2.1 AA contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun previouslyFailingMetallicPalettesCalibrateCleanlyWhilePreservingGradient() {
        val layout = LayoutPacks.RULE_RAIL
        val decoMetallic = requireNotNull(Palettes.byKey("deco").effects?.metallic)

        for (paletteKey in listOf("emerald", "deco", "navy")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            assertNotNull("$paletteKey must supply enabled MetallicEffect", extra.metallic)

            val surface = cs.surfaceContainerLow.copy(alpha = 1f)
            val standard = resolveArtDecoMetallicStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = surface,
            )
            assertTrue("$paletteKey standard mode must retain metallic gradient", standard.useGradient)
            assertTrue("$paletteKey standard solidColor must be opaque", standard.solidColor.alpha == 1f)
            assertTrue("$paletteKey standard subtleColor must be opaque", standard.subtleColor.alpha == 1f)
            assertTrue(
                "$paletteKey standard solidColor must meet 3.0:1",
                ColorContrast.contrastRatio(standard.solidColor, surface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey standard subtleColor must meet 3.0:1",
                ColorContrast.contrastRatio(standard.subtleColor, surface) >= ColorContrast.WCAG_AA_CHROME,
            )
            standard.gradientStops.forEachIndexed { index, stop ->
                assertTrue(
                    "$paletteKey standard gradientStops[$index] must meet 3.0:1",
                    ColorContrast.contrastRatio(stop, surface) >= ColorContrast.WCAG_AA_CHROME,
                )
            }

            val highContrast = resolveArtDecoMetallicStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = true,
                isFocused = true,
                surfaceBackground = surface,
            )
            assertFalse("$paletteKey high-contrast mode must degrade gradient to solid", highContrast.useGradient)
            assertEquals(highContrast.solidColor, highContrast.subtleColor)
            assertTrue(
                "$paletteKey high-contrast solidColor must meet 4.5:1",
                ColorContrast.contrastRatio(highContrast.solidColor, surface) >= ColorContrast.WCAG_AA_TEXT,
            )
        }

        // Light palettes (aero, solarpunk) paired with an enabled metallic effect must darken every
        // stop and subtle perimeter to clear 3.0:1 in standard mode and 4.5:1 in high-contrast.
        for (paletteKey in listOf("aero", "solarpunk")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, layout)
            val surface = cs.surfaceContainerLow.copy(alpha = 1f)
            val enabledMetallic = palette.effects?.metallic?.copy(enabled = true, intensity = 0.8f) ?: decoMetallic

            val standard = resolveArtDecoMetallicStyle(
                metallic = enabledMetallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = surface,
            )
            assertTrue("$paletteKey with enabled metallic must retain gradient", standard.useGradient)
            assertTrue(
                "$paletteKey light-surface solidColor must meet 3.0:1",
                ColorContrast.contrastRatio(standard.solidColor, surface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey light-surface subtleColor must meet 3.0:1",
                ColorContrast.contrastRatio(standard.subtleColor, surface) >= ColorContrast.WCAG_AA_CHROME,
            )
            standard.gradientStops.forEachIndexed { index, stop ->
                assertTrue(
                    "$paletteKey light-surface gradientStops[$index] must meet 3.0:1",
                    ColorContrast.contrastRatio(stop, surface) >= ColorContrast.WCAG_AA_CHROME,
                )
            }

            val highContrast = resolveArtDecoMetallicStyle(
                metallic = enabledMetallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = true,
                isFocused = true,
                surfaceBackground = surface,
            )
            assertFalse("$paletteKey high-contrast mode must degrade gradient to solid", highContrast.useGradient)
            assertTrue(
                "$paletteKey light-surface high-contrast solidColor must meet 4.5:1",
                ColorContrast.contrastRatio(highContrast.solidColor, surface) >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun nullSurfaceBackgroundPreservesUncalibratedRawStopsForSpecializedCallers() {
        val decoPalette = Palettes.byKey("deco")
        val metallic = requireNotNull(decoPalette.effects?.metallic)
        val rawStyle = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = Color(0xFFE8BD38),
            surfaceBackground = null,
        )
        assertEquals(Color(metallic.gradient.base), rawStyle.solidColor)
        assertEquals(Color(metallic.gradient.shadow), rawStyle.gradientStops.first())
        assertTrue("Uncalibrated subtleColor keeps translucent alpha", rawStyle.subtleColor.alpha < 1f)
        assertNull("Uncalibrated style must leave perimeterColor null", rawStyle.perimeterColor)
    }

    @Test
    fun transparentAndUnspecifiedSurfaceBackgroundsSkipCalibrationInsteadOfCoercingToBlack() {
        val decoPalette = Palettes.byKey("deco")
        val decoMetallic = requireNotNull(decoPalette.effects?.metallic)
        val retroOs = Palettes.byKey("retro_os")
        val retroCs = buildLinkpointColorScheme(retroOs, LayoutPacks.RULE_RAIL)

        for (ignoredSurface in listOf(Color.Transparent, Color.Unspecified, Color(0xFF123456).copy(alpha = 0f))) {
            val decoStyle = resolveArtDecoMetallicStyle(
                metallic = decoMetallic,
                fallbackAccent = Color(0xFFE8BD38),
                surfaceBackground = ignoredSurface,
            )
            assertEquals(Color(decoMetallic.gradient.base), decoStyle.solidColor)
            assertEquals(Color(decoMetallic.gradient.shadow), decoStyle.gradientStops.first())
            assertTrue("Ignored surface must keep translucent subtleColor", decoStyle.subtleColor.alpha < 1f)
            assertNull("Ignored surface must leave perimeterColor null", decoStyle.perimeterColor)

            val retroStyle = resolveArtDecoMetallicStyle(
                metallic = null,
                fallbackAccent = retroCs.primary,
                surfaceBackground = ignoredSurface,
            )
            assertEquals(
                "retro_os primary must not be coerced against #FF000000 when surface is $ignoredSurface",
                retroCs.primary,
                retroStyle.solidColor,
            )
            assertNull("Ignored surface must leave perimeterColor null for fallback accent", retroStyle.perimeterColor)
        }
    }

    @Test
    fun translucentSurfacesComputeOpaquePerimeterMeetingWcagAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val translucentSurfaces = listOf(0.96f, 0.95f, 0.80f).flatMap { alpha ->
                val alphaLabel = "%.2f".format(alpha)
                listOf(
                    "surface@$alphaLabel" to cs.surface.copy(alpha = alpha),
                    "surfaceContainerLow@$alphaLabel" to cs.surfaceContainerLow.copy(alpha = alpha),
                )
            }

            for ((surfaceLabel, translucentSurface) in translucentSurfaces) {
                val overBlack = ColorContrast.compositeOver(translucentSurface, ColorContrast.BLACK)
                val overWhite = ColorContrast.compositeOver(translucentSurface, ColorContrast.WHITE)

                for (highContrast in listOf(false, true)) {
                    val modeLabel = if (highContrast) "highContrast" else "standard"
                    val tag = "${palette.key}[$surfaceLabel/$modeLabel]"
                    val contrastFloor = if (highContrast) {
                        ColorContrast.WCAG_AA_TEXT
                    } else {
                        ColorContrast.WCAG_AA_CHROME
                    }

                    val style = resolveArtDecoMetallicStyle(
                        metallic = extra.metallic,
                        fallbackAccent = cs.primary,
                        reducedMotion = false,
                        highContrast = highContrast,
                        isFocused = true,
                        surfaceBackground = translucentSurface,
                    )

                    val perimeter = style.perimeterColor
                    if (perimeter == null) {
                        failures += "$tag: perimeterColor must not be null for translucent surface"
                        continue
                    }
                    checkOpaqueContrast(failures, "$tag solidColor over BLACK", style.solidColor, overBlack, contrastFloor)
                    checkOpaqueContrast(failures, "$tag solidColor over WHITE", style.solidColor, overWhite, contrastFloor)
                    checkOpaqueContrast(failures, "$tag subtleColor over BLACK", style.subtleColor, overBlack, contrastFloor)
                    checkOpaqueContrast(failures, "$tag subtleColor over WHITE", style.subtleColor, overWhite, contrastFloor)
                    checkOpaqueContrast(failures, "$tag perimeter over BLACK", perimeter, overBlack, contrastFloor)
                    checkOpaqueContrast(failures, "$tag perimeter over WHITE", perimeter, overWhite, contrastFloor)

                    if (style.gradientStops.isEmpty()) {
                        failures += "$tag: gradientStops must not be empty"
                    } else {
                        style.gradientStops.forEachIndexed { index, stop ->
                            checkOpaqueContrast(
                                failures,
                                "$tag gradientStops[$index] over BLACK",
                                stop,
                                overBlack,
                                contrastFloor,
                            )
                            checkOpaqueContrast(
                                failures,
                                "$tag gradientStops[$index] over WHITE",
                                stop,
                                overWhite,
                                contrastFloor,
                            )
                        }
                    }

                    if (highContrast) {
                        if (style.useGradient) {
                            failures += "$tag: highContrast translucent style must set useGradient=false"
                        }
                        if (style.solidColor != perimeter) {
                            failures += "$tag: highContrast translucent solidColor must equal perimeterColor"
                        }
                        if (style.subtleColor != perimeter) {
                            failures += "$tag: highContrast translucent subtleColor must equal perimeterColor"
                        }
                        if (style.gradientStops != listOf(perimeter)) {
                            failures += "$tag: highContrast translucent gradientStops must equal listOf(perimeterColor)"
                        }
                    } else if (extra.metallic?.let { it.enabled && it.intensity > 0f } == true) {
                        if (!style.useGradient || style.gradientStops.size < 2) {
                            failures += "$tag: standard translucent metallic style must preserve decorative gradient"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Translucent Art Deco frames failed WCAG contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lightPaletteMoreProfileCardBackdropFallbackMeetsWcagContrast() {
        val layout = LayoutPacks.RULE_RAIL
        for (paletteKey in listOf("retro_os", "paper", "win95_classic", "midcentury", "cassette")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(layout, cs, extra)
            assertEquals(
                "$paletteKey RULE_RAIL cardSurface should be transparent in standard mode",
                Color.Transparent,
                look.cardSurface,
            )
            val resolvedBackdrop = look.cardSurface.takeIf { it.alpha > 0f } ?: cs.background
            assertEquals(cs.background, resolvedBackdrop)

            val style = resolveArtDecoMetallicStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                surfaceBackground = resolvedBackdrop,
            )
            val perimeter = requireNotNull(style.perimeterColor)
            assertEquals(1f, perimeter.alpha, 0.0001f)
            val ratio = ColorContrast.contrastRatio(perimeter, cs.background.copy(alpha = 1f))
            assertTrue(
                "$paletteKey MoreProfileCard border must meet 3.0:1 against cs.background (got ${"%.2f".format(ratio)}:1)",
                ratio >= ColorContrast.WCAG_AA_CHROME,
            )
            if (paletteKey == "retro_os") {
                assertTrue(
                    "retro_os MoreProfileCard border must reach >= 3.02:1 (got ${"%.2f".format(ratio)}:1)",
                    ratio >= 3.02,
                )
            }
        }
    }

    @Test
    fun dualZoneTopStyleCalibratesFocusedGoldTitlebarAndCompositesTranslucentTopSurface() {
        val layout = LayoutPacks.RULE_RAIL
        val palette = Palettes.byKey("deco")
        val cs = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val resolved = LookResolver.resolve(layout, cs, extra)
        val focusedFloater = resolved.resolveFloaterChrome(isActive = true, isShaded = false)

        assertEquals(cs.surfaceContainerHigh, focusedFloater.titleBarBackground)
        val bodySurface = focusedFloater.windowSurface.copy(alpha = 1f)
        val titleBarSurface = ColorContrast.compositeOver(
            foreground = focusedFloater.titleBarBackground,
            background = bodySurface,
        )

        // Single-surface / equal-surface callers get null topStyle (no-op).
        assertNull(
            resolveArtDecoSteppedFrameTopStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = bodySurface,
                topSurfaceBackground = null,
            ),
        )
        assertNull(
            resolveArtDecoSteppedFrameTopStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = bodySurface,
                topSurfaceBackground = bodySurface,
            ),
        )

        // Standard focused deco titlebar resolves a dark-calibrated top style meeting >= 3.0:1.
        val standardTop = requireNotNull(
            resolveArtDecoSteppedFrameTopStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = bodySurface,
                topSurfaceBackground = titleBarSurface,
            ),
        )
        assertTrue(standardTop.useGradient)
        assertTrue(standardTop.solidColor.alpha == 1f)
        assertTrue(standardTop.subtleColor.alpha == 1f)
        assertTrue(ColorContrast.contrastRatio(standardTop.solidColor, titleBarSurface) >= ColorContrast.WCAG_AA_CHROME)
        assertTrue(ColorContrast.contrastRatio(standardTop.subtleColor, titleBarSurface) >= ColorContrast.WCAG_AA_CHROME)
        standardTop.gradientStops.forEach { stop ->
            assertTrue(ColorContrast.contrastRatio(stop, titleBarSurface) >= ColorContrast.WCAG_AA_CHROME)
        }

        // High-contrast and reduced-motion modes disable gradients and produce opaque strokes.
        val reducedMotionTop = requireNotNull(
            resolveArtDecoSteppedFrameTopStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = true,
                highContrast = false,
                isFocused = true,
                surfaceBackground = bodySurface,
                topSurfaceBackground = titleBarSurface,
            ),
        )
        assertFalse(reducedMotionTop.useGradient)
        assertTrue(reducedMotionTop.solidColor.alpha == 1f)
        assertTrue(ColorContrast.contrastRatio(reducedMotionTop.solidColor, titleBarSurface) >= ColorContrast.WCAG_AA_CHROME)

        val highContrastTop = requireNotNull(
            resolveArtDecoSteppedFrameTopStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = true,
                isFocused = true,
                surfaceBackground = bodySurface,
                topSurfaceBackground = titleBarSurface,
            ),
        )
        assertFalse(highContrastTop.useGradient)
        assertTrue(highContrastTop.solidColor.alpha == 1f)
        assertEquals(highContrastTop.solidColor, highContrastTop.subtleColor)
        assertTrue(ColorContrast.contrastRatio(highContrastTop.solidColor, titleBarSurface) >= ColorContrast.WCAG_AA_TEXT)

        // Translucent top surfaces are composited over bodySurface before contrast calibration.
        val translucentTop = cs.primary.copy(alpha = 0.65f)
        val compositedTop = ColorContrast.compositeOver(translucentTop, bodySurface)
        val translucentTopStyle = requireNotNull(
            resolveArtDecoSteppedFrameTopStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = bodySurface,
                topSurfaceBackground = translucentTop,
            ),
        )
        assertTrue(ColorContrast.contrastRatio(translucentTopStyle.solidColor, compositedTop) >= ColorContrast.WCAG_AA_CHROME)
        assertTrue(ColorContrast.contrastRatio(translucentTopStyle.subtleColor, compositedTop) >= ColorContrast.WCAG_AA_CHROME)

        // Translucent top over translucent body preserves combined translucency for dark/light calibration.
        val translucentBody = cs.surface.copy(alpha = 0.80f)
        val combinedTop = translucentTop.compositeOver(translucentBody)
        assertTrue("Combined translucent top over translucent body must remain translucent", combinedTop.alpha < 1f)
        val combinedOverBlack = ColorContrast.compositeOver(combinedTop, ColorContrast.BLACK)
        val combinedOverWhite = ColorContrast.compositeOver(combinedTop, ColorContrast.WHITE)
        val translucentDualStyle = requireNotNull(
            resolveArtDecoSteppedFrameTopStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = translucentBody,
                topSurfaceBackground = translucentTop,
            ),
        )
        assertTrue(translucentDualStyle.useGradient)
        assertTrue(translucentDualStyle.gradientStops.size >= 2)
        for (bg in listOf(combinedOverBlack, combinedOverWhite)) {
            assertTrue(ColorContrast.contrastRatio(translucentDualStyle.solidColor, bg) >= ColorContrast.WCAG_AA_CHROME)
            assertTrue(ColorContrast.contrastRatio(translucentDualStyle.subtleColor, bg) >= ColorContrast.WCAG_AA_CHROME)
            translucentDualStyle.gradientStops.forEach { stop ->
                assertTrue(ColorContrast.contrastRatio(stop, bg) >= ColorContrast.WCAG_AA_CHROME)
            }
        }
    }

    @Test
    fun moreHubTileArtDecoBackdropMeetsWcagContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        assertEquals(NavChrome.LEFT_RAIL, layout.navChrome)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)

            for (highContrast in listOf(false, true)) {
                val modeLabel = if (highContrast) "highContrast" else "standard"
                val tag = "${palette.key}[MoreHubTile/$modeLabel]"
                val contrastFloor = if (highContrast) {
                    ColorContrast.WCAG_AA_TEXT
                } else {
                    ColorContrast.WCAG_AA_CHROME
                }
                val look = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = layout,
                    look = look,
                    glassEnabled = true,
                )
                val resolvedBackdrop = resolveMoreHubTileArtDecoSurfaceBackground(
                    tileSurfaceColor = hubChrome.tileSurfaceColor,
                    sectionSurfaceColor = hubChrome.sectionSurfaceColor,
                    fallbackBackground = cs.background,
                )

                if (highContrast) {
                    assertEquals(
                        "$tag high-contrast tileSurfaceColor must remain opaque and be selected directly",
                        hubChrome.tileSurfaceColor,
                        resolvedBackdrop,
                    )
                    assertTrue(
                        "$tag high-contrast resolvedBackdrop must be opaque",
                        resolvedBackdrop != Color.Unspecified && resolvedBackdrop.alpha > 0f,
                    )
                } else {
                    assertEquals(
                        "$tag standard tileSurfaceColor must remain transparent",
                        Color.Transparent,
                        hubChrome.tileSurfaceColor,
                    )
                    assertEquals(
                        "$tag standard backdrop must fall back to sectionSurfaceColor",
                        hubChrome.sectionSurfaceColor,
                        resolvedBackdrop,
                    )
                    assertTrue(
                        "$tag standard sectionSurfaceColor must be opaque",
                        resolvedBackdrop != Color.Unspecified && resolvedBackdrop.alpha > 0f,
                    )
                }

                val style = resolveArtDecoMetallicStyle(
                    metallic = extra.metallic,
                    fallbackAccent = cs.primary,
                    reducedMotion = false,
                    highContrast = highContrast,
                    isFocused = true,
                    surfaceBackground = resolvedBackdrop,
                )

                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag solidColor",
                    fg = style.solidColor,
                    bg = resolvedBackdrop,
                    minRatio = contrastFloor,
                )
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag subtleColor",
                    fg = style.subtleColor,
                    bg = resolvedBackdrop,
                    minRatio = contrastFloor,
                )
                val perimeter = style.perimeterColor
                if (perimeter == null) {
                    failures += "$tag perimeterColor: expected non-null calibrated perimeter"
                } else {
                    checkOpaqueContrast(
                        failures = failures,
                        label = "$tag perimeterColor",
                        fg = perimeter,
                        bg = resolvedBackdrop,
                        minRatio = contrastFloor,
                    )
                }
                assertTrue("$tag must provide at least one gradient stop", style.gradientStops.isNotEmpty())
                style.gradientStops.forEachIndexed { index, stop ->
                    checkOpaqueContrast(
                        failures = failures,
                        label = "$tag gradientStops[$index]",
                        fg = stop,
                        bg = resolvedBackdrop,
                        minRatio = contrastFloor,
                    )
                }

                // When both tile and section surfaces are transparent or unspecified, fall back to cs.background.
                for (ignoredTile in listOf(Color.Transparent, Color.Unspecified, Color(0xFF123456).copy(alpha = 0f))) {
                    for (ignoredSection in listOf(Color.Transparent, Color.Unspecified, Color(0xFF654321).copy(alpha = 0f))) {
                        assertEquals(
                            "$tag fallback must return cs.background for tile=$ignoredTile section=$ignoredSection",
                            cs.background,
                            resolveMoreHubTileArtDecoSurfaceBackground(
                                tileSurfaceColor = ignoredTile,
                                sectionSurfaceColor = ignoredSection,
                                fallbackBackground = cs.background,
                            ),
                        )
                    }
                }
            }
        }

        assertTrue(
            "Art Deco MoreHubTile frames failed WCAG 2.1 AA contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun standardModeRulePanelHeadersMeetWcagAaOverBlackAndWhiteViewportsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()
        val failures = mutableListOf<String>()
        val ruleLayouts = listOf(LayoutPacks.RULE_RAIL, LayoutPacks.SWISS)

        for (baseLayout in ruleLayouts) {
            assertEquals("${baseLayout.key} must use CardStyle.RULE", CardStyle.RULE, baseLayout.look.card)
            for (palette in Palettes.ALL) {
                for (oledVoid in listOf(false, true)) {
                    val layout = baseLayout.copy(useVoidBackground = oledVoid)
                    val cs = buildLinkpointColorScheme(palette, layout, highContrast = false)
                    val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = false)
                    val resolved = LookResolver.resolve(layout, cs, extra, highContrast = false)
                    val mode = if (oledVoid) "void" else "std"
                    val tag = "${layout.key}/${palette.key}[$mode]"

                    val panelAccents = listOf(
                        "primary" to cs.primary,
                        "secondary" to cs.secondary,
                        "tertiary" to cs.tertiary,
                        "error" to cs.error,
                        "ok" to extra.ok,
                        "warn" to extra.warn,
                        "info" to extra.info,
                    )

                    for ((accentName, accentColor) in panelAccents) {
                        val (headerFg, headerBg) = LookResolver.headerColorsFor(
                            layout = layout,
                            accentColor = accentColor,
                            colorScheme = cs,
                            extra = extra,
                            highContrast = false,
                        )
                        assertEquals(
                            "$tag headerColorsFor($accentName) opaque bg ref must remain unchanged",
                            cs.surfaceContainer,
                            headerBg,
                        )

                        val panel = panelChromeStyle(
                            pack = layout,
                            accentColor = accentColor,
                            colorScheme = cs,
                            typography = typography,
                            extra = extra,
                            resolvedLook = resolved,
                        )
                        assertEquals(
                            "$tag panel($accentName) must preserve 0.96 container alpha",
                            0.96f,
                            panel.containerColor.alpha,
                            0.001f,
                        )
                        assertEquals(
                            "$tag panel($accentName) must preserve transparent header background",
                            Color.Transparent,
                            panel.headerBackground,
                        )

                        val panelSurface = cs.surfaceContainer.copy(alpha = 0.96f)
                        val headerOverBlack = ColorContrast.compositeOver(panelSurface, ColorContrast.BLACK)
                        val headerOverWhite = ColorContrast.compositeOver(panelSurface, ColorContrast.WHITE)

                        for ((backdropName, backdrop) in listOf(
                            "opaque" to headerBg,
                            "black" to headerOverBlack,
                            "white" to headerOverWhite,
                        )) {
                            checkOpaqueContrast(
                                failures = failures,
                                label = "$tag headerColorsFor($accentName) vs $backdropName",
                                fg = headerFg,
                                bg = backdrop,
                                minRatio = ColorContrast.WCAG_AA_TEXT,
                            )
                            checkOpaqueContrast(
                                failures = failures,
                                label = "$tag panel titleColor($accentName) vs $backdropName",
                                fg = panel.titleColor,
                                bg = backdrop,
                                minRatio = ColorContrast.WCAG_AA_TEXT,
                            )
                            checkOpaqueContrast(
                                failures = failures,
                                label = "$tag panel headerSubtitleColor($accentName) vs $backdropName",
                                fg = panel.headerSubtitleColor,
                                bg = backdrop,
                                minRatio = ColorContrast.WCAG_AA_TEXT,
                            )
                            checkOpaqueContrast(
                                failures = failures,
                                label = "$tag panel closeIconTint($accentName) vs $backdropName",
                                fg = panel.closeIconTint,
                                bg = backdrop,
                                minRatio = ColorContrast.WCAG_AA_TEXT,
                            )
                            checkOpaqueContrast(
                                failures = failures,
                                label = "$tag panel leadingBadgeColor($accentName) vs $backdropName",
                                fg = panel.leadingBadgeColor,
                                bg = backdrop,
                                minRatio = ColorContrast.WCAG_AA_CHROME,
                            )
                        }
                    }
                }
            }
        }

        assertTrue(
            "Standard-mode CardStyle.RULE panel headers failed WCAG 2.1 AA contrast over black/white viewports:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun highContrastRulePanelHeadersRemainOpaqueAndMeetHighContrastFloorsAcrossAll64Palettes() {
        val typography = Typography()
        val failures = mutableListOf<String>()
        val ruleLayouts = listOf(LayoutPacks.RULE_RAIL, LayoutPacks.SWISS)

        for (layout in ruleLayouts) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = true)
                val resolved = LookResolver.resolve(layout, cs, extra, highContrast = true)
                val tag = "${layout.key}/${palette.key}[hc]"
                val panel = panelChromeStyle(
                    pack = layout,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )

                assertEquals("$tag high-contrast containerColor must remain opaque", 1f, panel.containerColor.alpha, 0.001f)
                assertEquals("$tag high-contrast headerBackground must remain transparent", Color.Transparent, panel.headerBackground)
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag titleColor",
                    fg = panel.titleColor,
                    bg = panel.containerColor,
                    minRatio = resolved.textFloor,
                )
            }
        }

        assertTrue(
            "High-contrast CardStyle.RULE panel headers failed contrast checks:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    private fun checkOpaqueContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        if (fg.alpha < 1f) {
            failures += "$label: foreground color must be opaque (alpha=${fg.alpha})"
            return
        }
        val ratio = ColorContrast.contrastRatio(fg, bg.copy(alpha = 1f))
        if (ratio < minRatio) {
            failures += "$label: ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1"
        }
    }
}
