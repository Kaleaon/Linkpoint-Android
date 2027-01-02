package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG non-text contrast unit tests for [resolveSpatialPinBadgeAccentColor] across:
 * - light `aero` and dark `aero_aurora` / `aurora` sheet and card surfaces under unglossed and
 *   Frutiger Aero glossed rendering (`3.0:1`),
 * - all 64 canonical palettes under `LayoutPacks.POLISHED` in standard mode (`3.0:1`) across both
 *   frosted sheet (`0.88f` / `0.95f`) and frosted card (`0.82f` / `0.85f`) composite envelopes,
 * - all 64 canonical palettes under `LayoutPacks.POLISHED` in High Contrast mode (`4.5:1`), and
 * - transparent-surface and glass-disabled (`frostedEnvelope = emptyList()`) fallbacks.
 */
class SpatialPinBadgeContrastTest {

    private companion object {
        const val SHEET_GLASS_ALPHA = 0.88f
        const val SHEET_GLASS_REFRACTION = 0.95f
    }

    private val aeroPack = LayoutPacks.FRUTIGER_AERO
    private val polishedPack = LayoutPacks.POLISHED

    @Test
    fun allSpatialPinPresetsMeetWcagAaChromeOnLightAeroSheetAndCardSurfaces() {
        val palette = Palettes.byKey("aero")
        val cs = buildLinkpointColorScheme(palette, aeroPack)
        val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
        val glossLook = LookResolver.resolve(aeroPack, cs, extra)
        val standardLook = glossLook.copy(surfaceTreatment = SurfaceTreatment.STANDARD)
        val highlight = ColorContrast.specularHighlightFor(cs)
        val surfaces = listOf(
            "sheet.surfaceContainerHigh" to cs.surfaceContainerHigh,
            "card.cardSurface" to glossLook.cardSurface,
        )

        val failures = mutableListOf<String>()
        for (pinColor in SpatialPinColor.entries) {
            for ((surfaceName, surface) in surfaces) {
                for (isGloss in listOf(false, true)) {
                    val activeLook = if (isGloss) glossLook else standardLook
                    val resolved = resolveSpatialPinBadgeAccentColor(
                        pinColor = pinColor,
                        containerSurface = surface,
                        colorScheme = cs,
                        look = activeLook,
                    )
                    assertNotEquals(
                        "Expected light aero to calibrate ${pinColor.name} on $surfaceName (isGloss=$isGloss)",
                        Color(pinColor.argb),
                        resolved,
                    )

                    val checkedSurfaces = if (isGloss) {
                        listOf(
                            "unglossed" to surface.copy(alpha = 1f),
                            "glossed" to ColorContrast.aeroGlossCompositedSurface(surface, highlight),
                        )
                    } else {
                        listOf("unglossed" to surface.copy(alpha = 1f))
                    }

                    for ((mode, containerBg) in checkedSurfaces) {
                        val borderRatio = ColorContrast.contrastRatio(resolved, containerBg)
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "${pinColor.name} $surfaceName.$mode border: $borderRatio < 3.0"
                        }

                        val tintedFill = ColorContrast.blend(containerBg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
                        val iconRatio = ColorContrast.contrastRatio(resolved, tintedFill)
                        if (iconRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "${pinColor.name} $surfaceName.$mode icon-on-18%-fill: $iconRatio < 3.0"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Light aero spatial pin badge contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun darkAeroAuroraAndAuroraPresetsRemainUnchangedAndMeetWcagAaChrome() {
        val darkKeys = listOf("aero_aurora", "aurora")
        val failures = mutableListOf<String>()

        for (paletteKey in darkKeys) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
            val glossLook = LookResolver.resolve(aeroPack, cs, extra)
            val standardLook = glossLook.copy(surfaceTreatment = SurfaceTreatment.STANDARD)
            val highlight = ColorContrast.specularHighlightFor(cs)
            val surfaces = listOf(
                "sheet.surfaceContainerHigh" to cs.surfaceContainerHigh,
                "card.cardSurface" to glossLook.cardSurface,
            )

            for (pinColor in SpatialPinColor.entries) {
                val raw = Color(pinColor.argb)
                for ((surfaceName, surface) in surfaces) {
                    for (isGloss in listOf(false, true)) {
                        val activeLook = if (isGloss) glossLook else standardLook
                        val resolved = resolveSpatialPinBadgeAccentColor(
                            pinColor = pinColor,
                            containerSurface = surface,
                            colorScheme = cs,
                            look = activeLook,
                        )
                        assertEquals(
                            "Dark palette '$paletteKey' must keep ${pinColor.name} unchanged on $surfaceName (isGloss=$isGloss)",
                            raw,
                            resolved,
                        )

                        val checkedSurfaces = if (isGloss) {
                            listOf(
                                "unglossed" to surface.copy(alpha = 1f),
                                "glossed" to ColorContrast.aeroGlossCompositedSurface(surface, highlight),
                            )
                        } else {
                            listOf("unglossed" to surface.copy(alpha = 1f))
                        }

                        for ((mode, containerBg) in checkedSurfaces) {
                            val borderRatio = ColorContrast.contrastRatio(resolved, containerBg)
                            if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                                failures += "$paletteKey ${pinColor.name} $surfaceName.$mode border: $borderRatio < 3.0"
                            }
                            val tintedFill = ColorContrast.blend(containerBg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
                            val iconRatio = ColorContrast.contrastRatio(resolved, tintedFill)
                            if (iconRatio < ColorContrast.WCAG_AA_CHROME) {
                                failures += "$paletteKey ${pinColor.name} $surfaceName.$mode icon-on-18%-fill: $iconRatio < 3.0"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Dark palette spatial pin badge contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun transparentCardSurfaceFallsBackToColorSchemeSurface() {
        val palette = Palettes.byKey("aero")
        val cs = buildLinkpointColorScheme(palette, aeroPack)
        val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
        val glossLook = LookResolver.resolve(aeroPack, cs, extra)
        val standardLook = glossLook.copy(surfaceTreatment = SurfaceTreatment.STANDARD)
        val highlight = ColorContrast.specularHighlightFor(cs)

        for (pinColor in SpatialPinColor.entries) {
            for (isGloss in listOf(false, true)) {
                val activeLook = if (isGloss) glossLook else standardLook
                val fromTransparent = resolveSpatialPinBadgeAccentColor(
                    pinColor = pinColor,
                    containerSurface = Color.Transparent,
                    colorScheme = cs,
                    look = activeLook,
                )
                val fromSurface = resolveSpatialPinBadgeAccentColor(
                    pinColor = pinColor,
                    containerSurface = cs.surface,
                    colorScheme = cs,
                    look = activeLook,
                )
                assertEquals(
                    "Color.Transparent must match cs.surface fallback for ${pinColor.name} (isGloss=$isGloss)",
                    fromSurface,
                    fromTransparent,
                )

                val baseBg = cs.surface.copy(alpha = 1f)
                assertTrue(
                    "Fallback border contrast must meet 3.0:1 for ${pinColor.name}",
                    ColorContrast.contrastRatio(fromTransparent, baseBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                val fillBg = ColorContrast.blend(baseBg, fromTransparent, SPATIAL_PIN_BADGE_FILL_ALPHA)
                assertTrue(
                    "Fallback icon contrast must meet 3.0:1 for ${pinColor.name}",
                    ColorContrast.contrastRatio(fromTransparent, fillBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                if (isGloss) {
                    val glossBg = ColorContrast.aeroGlossCompositedSurface(baseBg, highlight)
                    assertTrue(
                        "Fallback glossed border contrast must meet 3.0:1 for ${pinColor.name}",
                        ColorContrast.contrastRatio(fromTransparent, glossBg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    val glossFillBg = ColorContrast.blend(glossBg, fromTransparent, SPATIAL_PIN_BADGE_FILL_ALPHA)
                    assertTrue(
                        "Fallback glossed icon contrast must meet 3.0:1 for ${pinColor.name}",
                        ColorContrast.contrastRatio(fromTransparent, glossFillBg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun all64PalettesMeetWcagAaChromeOnPolishedGlassFrostedSheetAndCardEnvelopes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, polishedPack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, polishedPack, cs, highContrast = false)
            val look = LookResolver.resolve(polishedPack, cs, extra, palette.effects, highContrast = false)

            assertEquals(
                "${palette.key} Polished Glass standard mode must use FROSTED treatment",
                SurfaceTreatment.FROSTED,
                look.surfaceTreatment,
            )
            assertEquals(
                "${palette.key} standard mode chromeFloor must be 3.0",
                ColorContrast.WCAG_AA_CHROME,
                look.chromeFloor,
                0.001,
            )
            assertTrue(
                "${palette.key} frostedCardEnvelope must be non-empty",
                look.frostedCardEnvelope.isNotEmpty(),
            )

            val sheetEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = cs.surfaceContainerHigh,
                alpha = SHEET_GLASS_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = SHEET_GLASS_REFRACTION,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
                minTextContrast = look.textFloor,
            )
            val cardSurface = if (look.cardSurface == Color.Transparent) cs.surface else look.cardSurface

            val hosts = listOf(
                Triple("sheet(0.88/0.95)", cs.surfaceContainerHigh, sheetEnvelope),
                Triple("card(0.82/0.85)", cardSurface, look.frostedCardEnvelope),
            )

            for (pinColor in SpatialPinColor.entries) {
                for ((hostName, containerSurface, envelope) in hosts) {
                    val resolved = resolveSpatialPinBadgeAccentColor(
                        pinColor = pinColor,
                        containerSurface = containerSurface,
                        colorScheme = cs,
                        look = look,
                        frostedEnvelope = envelope,
                    )
                    val checkedSurfaces = (listOf(containerSurface.copy(alpha = 1f)) + envelope.map { it.copy(alpha = 1f) }).distinct()
                    for ((idx, bg) in checkedSurfaces.withIndex()) {
                        val borderRatio = ColorContrast.contrastRatio(resolved, bg)
                        if (borderRatio < look.chromeFloor) {
                            failures += "${palette.key} ${pinColor.name} $hostName[$idx] border: ${"%.2f".format(borderRatio)} < 3.00"
                        }
                        val tintedFill = ColorContrast.blend(bg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
                        val iconRatio = ColorContrast.contrastRatio(resolved, tintedFill)
                        if (iconRatio < look.chromeFloor) {
                            failures += "${palette.key} ${pinColor.name} $hostName[$idx] icon-on-18%-fill: ${"%.2f".format(iconRatio)} < 3.00"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Polished Glass frosted spatial pin badge contrast failures (${failures.size}):\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun all64PalettesMeetHighContrastChromeFloorOnPolishedGlassSheetAndCardSurfaces() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, polishedPack, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, polishedPack, cs, highContrast = true)
            val look = LookResolver.resolve(polishedPack, cs, extra, palette.effects, highContrast = true)

            assertEquals(
                "${palette.key} High Contrast must downgrade FROSTED to STANDARD",
                SurfaceTreatment.STANDARD,
                look.surfaceTreatment,
            )
            assertTrue(
                "${palette.key} High Contrast must clear frostedCardEnvelope",
                look.frostedCardEnvelope.isEmpty(),
            )
            assertEquals(
                "${palette.key} High Contrast chromeFloor must be 4.5",
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                look.chromeFloor,
                0.001,
            )

            val cardSurface = if (look.cardSurface == Color.Transparent) cs.surface else look.cardSurface
            val surfaces = listOf(
                "sheet.surfaceContainerHigh" to cs.surfaceContainerHigh,
                "card.cardSurface" to cardSurface,
            )

            for (pinColor in SpatialPinColor.entries) {
                for ((surfaceName, containerSurface) in surfaces) {
                    val resolved = resolveSpatialPinBadgeAccentColor(
                        pinColor = pinColor,
                        containerSurface = containerSurface,
                        colorScheme = cs,
                        look = look,
                    )
                    val bg = containerSurface.copy(alpha = 1f)
                    val borderRatio = ColorContrast.contrastRatio(resolved, bg)
                    if (borderRatio < look.chromeFloor) {
                        failures += "${palette.key} ${pinColor.name} $surfaceName HC border: ${"%.2f".format(borderRatio)} < 4.50"
                    }
                    val tintedFill = ColorContrast.blend(bg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
                    val iconRatio = ColorContrast.contrastRatio(resolved, tintedFill)
                    if (iconRatio < look.chromeFloor) {
                        failures += "${palette.key} ${pinColor.name} $surfaceName HC icon-on-18%-fill: ${"%.2f".format(iconRatio)} < 4.50"
                    }
                }
            }
        }

        assertTrue(
            "Polished Glass High Contrast spatial pin badge failures (${failures.size}):\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun emptyFrostedEnvelopeFallsBackToBaseSurfaceAndEnforcesChromeFloor() {
        val darkPalette = Palettes.byKey("aurora")
        val darkCs = buildLinkpointColorScheme(darkPalette, polishedPack, highContrast = false)
        val darkExtra = buildLinkpointExtraColors(darkPalette, polishedPack, darkCs, highContrast = false)
        val darkLook = LookResolver.resolve(polishedPack, darkCs, darkExtra, darkPalette.effects, highContrast = false)

        for (pinColor in SpatialPinColor.entries) {
            val resolved = resolveSpatialPinBadgeAccentColor(
                pinColor = pinColor,
                containerSurface = darkCs.surfaceContainerHigh,
                colorScheme = darkCs,
                look = darkLook,
                frostedEnvelope = emptyList(),
            )
            assertEquals(
                "Dark opaque fallback must preserve ${pinColor.name} when glass effects are disabled",
                Color(pinColor.argb),
                resolved,
            )
            val bg = darkCs.surfaceContainerHigh.copy(alpha = 1f)
            assertTrue(ColorContrast.contrastRatio(resolved, bg) >= darkLook.chromeFloor)
            val fillBg = ColorContrast.blend(bg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
            assertTrue(ColorContrast.contrastRatio(resolved, fillBg) >= darkLook.chromeFloor)
        }
    }

    @Test
    fun all64PalettesMeetWcagChromeOnMacAquaPorcelainStandardAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val aquaPack = LayoutPacks.MAC_AQUA
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, palette.effects, highContrast = highContrast)
                val expectedTreatment = if (highContrast) SurfaceTreatment.STANDARD else SurfaceTreatment.AQUA_PORCELAIN
                assertEquals(
                    "${palette.key}(hc=$highContrast) expected $expectedTreatment",
                    expectedTreatment,
                    look.surfaceTreatment,
                )

                val surfaces = listOf(
                    "cardContrastSurface" to look.cardContrastSurface,
                    "surfaceContainerHigh" to cs.surfaceContainerHigh,
                )
                for ((surfaceName, containerSurface) in surfaces) {
                    val backdrops = look.contrastBackdropsFor(
                        baseSurface = containerSurface,
                        colorScheme = cs,
                        highContrast = highContrast,
                    )
                    for (pinColor in SpatialPinColor.entries) {
                        val raw = Color(pinColor.argb).copy(alpha = 1f)
                        val resolved = resolveSpatialPinBadgeAccentColor(
                            pinColor = pinColor,
                            containerSurface = containerSurface,
                            colorScheme = cs,
                            look = look,
                        )

                        // Verify raw dark presets stay unchanged when already meeting chromeFloor
                        val rawTintedFills = backdrops.map { bg ->
                            ColorContrast.blend(bg, raw, SPATIAL_PIN_BADGE_FILL_ALPHA)
                        }
                        if ((backdrops + rawTintedFills).all { ColorContrast.contrastRatio(raw, it) >= look.chromeFloor }) {
                            assertEquals(
                                "${palette.key}(hc=$highContrast) ${pinColor.name} on $surfaceName should keep raw preset unchanged",
                                raw,
                                resolved,
                            )
                        }

                        for ((idx, bg) in backdrops.withIndex()) {
                            val borderRatio = ColorContrast.contrastRatio(resolved, bg)
                            if (borderRatio + epsilon < look.chromeFloor) {
                                failures += "${palette.key}(hc=$highContrast) ${pinColor.name} $surfaceName stop=$idx border: ${"%.2f".format(borderRatio)} < ${look.chromeFloor}"
                            }
                            val tintedFill = ColorContrast.blend(bg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
                            val iconRatio = ColorContrast.contrastRatio(resolved, tintedFill)
                            if (iconRatio + epsilon < look.chromeFloor) {
                                failures += "${palette.key}(hc=$highContrast) ${pinColor.name} $surfaceName stop=$idx icon-on-18%-fill: ${"%.2f".format(iconRatio)} < ${look.chromeFloor}"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua spatial pin badge contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
