package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveArtDecoSteppedFrameTopStyle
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
    }

    @Test
    fun dualZoneTopStyleCalibratesFocusedGoldTitlebarAndCompositesTranslucentTopSurface() {
        val layout = LayoutPacks.RULE_RAIL
        val palette = Palettes.byKey("deco")
        val cs = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val resolved = LookResolver.resolve(layout, cs, extra)
        val focusedFloater = resolved.resolveFloaterChrome(isActive = true, isShaded = false)

        assertEquals(cs.primary, focusedFloater.titleBarBackground)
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
