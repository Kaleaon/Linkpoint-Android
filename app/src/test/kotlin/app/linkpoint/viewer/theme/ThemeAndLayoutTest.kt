package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.activeAccentForeground
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.panelHeaderColors
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive JVM verification of Linkpoint's orthogonal theming & layout pack matrix:
 * 24 Ktheme palettes × 6 layout packs = 144 combinations (design §7).
 */
class ThemeAndLayoutTest {

    private val requiredPaletteTokens = listOf(
        "bg", "surf", "surf2", "ink", "ink2",
        "pri", "onpri", "priC", "onpriC",
        "sec", "onsec", "sec2",
        "bdg", "onbdg", "info", "outv",
        "ok", "err", "warn",
        "sky1", "sky2", "gnd", "gnd2",
    )

    @Test
    fun all24PalettesHaveUniqueKeysAndCompleteTokens() {
        assertEquals(24, Palettes.ALL.size)
        val keys = Palettes.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)

        for (palette in Palettes.ALL) {
            for (token in requiredPaletteTokens) {
                assertTrue(
                    "Palette '${palette.key}' missing required token '$token'",
                    palette.c.containsKey(token),
                )
            }
            assertEquals(palette.key, Palettes.byKey(palette.key).key)
        }
        assertEquals(Palettes.ALL.first().key, Palettes.byKey("nonexistent").key)
        assertEquals(Palettes.ALL.first().key, Palettes.byKey(null).key)
    }

    @Test
    fun all6LayoutPacksHaveUniqueKeysDistinctChromeAndValidLookup() {
        assertEquals(6, LayoutPacks.ALL.size)
        assertEquals(6, LayoutPacks.ALL.map { it.key }.toSet().size)
        assertEquals(6, LayoutPacks.ALL.map { it.navChrome }.toSet().size)

        for (pack in LayoutPacks.ALL) {
            assertEquals(pack, LayoutPacks.byKey(pack.key))
            val shapes = LayoutPacks.shapesFor(pack)
            val typography = LayoutPacks.typographyFor(pack)
            assertEquals(pack.displayFontFamily, typography.headlineMedium.fontFamily)
            assertEquals(pack.bodyFontFamily, typography.bodyMedium.fontFamily)
            assertEquals(shapes.small, shapes.extraSmall)
        }
        assertEquals(LayoutPacks.DEFAULT, LayoutPacks.byKey("unknown"))
        assertEquals(LayoutPacks.DEFAULT, LayoutPacks.byKey(null))
    }

    @Test
    fun everyPaletteByLayoutCombinationMeetsWcagContrastAndCompletesAllM3Slots() {
        val m3DefaultPurple = Color(0xFF6750A4)
        val m3DefaultDarkPurple = Color(0xFFD0BCFF)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)

                // No Material 3 default purple baseline bleed
                assertFalse("$tag leaked M3 default primary", scheme.primary == m3DefaultPurple || scheme.primary == m3DefaultDarkPurple)
                assertFalse("$tag leaked M3 default secondaryContainer", scheme.secondaryContainer == Color(0xFFE8DEF8) || scheme.secondaryContainer == Color(0xFF4A4458))

                // LCARS enforces pure-black void and dark bar polarity regardless of palette polarity
                if (layout.useVoidBackground) {
                    assertEquals("$tag should use pure-black void bg", Color.Black, scheme.background)
                    assertFalse("$tag should force dark bar polarity", extra.isLight)
                } else {
                    assertEquals("$tag should match palette light polarity", palette.light, extra.isLight)
                }

                // WCAG 2.2 AA text contrast (>= 4.5:1) against both background and surface
                assertContrast("$tag onBackground vs background", scheme.onBackground, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onBackground vs surface", scheme.onBackground, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSurface vs background", scheme.onSurface, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSurface vs surface", scheme.onSurface, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSurfaceVariant vs background", scheme.onSurfaceVariant, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSurfaceVariant vs surface", scheme.onSurfaceVariant, scheme.surface, ColorContrast.WCAG_AA_TEXT)

                // Semantic text-bearing accent tokens (>= 4.5:1 against both background and surface)
                assertContrast("$tag primary vs background", scheme.primary, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag primary vs surface", scheme.primary, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag secondary vs background", scheme.secondary, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag secondary vs surface", scheme.secondary, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag tertiary vs background", scheme.tertiary, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag tertiary vs surface", scheme.tertiary, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag error vs background", scheme.error, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag error vs surface", scheme.error, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag ok vs background", extra.ok, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag ok vs surface", extra.ok, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag warn vs background", extra.warn, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag warn vs surface", extra.warn, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag info vs background", extra.info, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag info vs surface", extra.info, scheme.surface, ColorContrast.WCAG_AA_TEXT)

                // Filled container / on-accent pairs (>= 4.5:1)
                assertContrast("$tag onPrimary vs primary", scheme.onPrimary, scheme.primary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onPrimaryContainer vs primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSecondary vs secondary", scheme.onSecondary, scheme.secondary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSecondaryContainer vs secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onTertiary vs tertiary", scheme.onTertiary, scheme.tertiary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onTertiaryContainer vs tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onError vs error", scheme.onError, scheme.error, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onErrorContainer vs errorContainer", scheme.onErrorContainer, scheme.errorContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag inverseOnSurface vs inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onBadge vs badge", extra.onBadge, extra.badge, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onOk vs ok", extra.onOk, extra.ok, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onWarn vs warn", extra.onWarn, extra.warn, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onInfo vs info", extra.onInfo, extra.info, ColorContrast.WCAG_AA_TEXT)

                // Active ThemedHudChip & ThemedToolPanel foregrounds (>= 4.5:1) across all semantic accents
                val chipAccents = listOf(
                    "primary" to scheme.primary,
                    "secondary" to scheme.secondary,
                    "tertiary" to scheme.tertiary,
                    "error" to scheme.error,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "info" to extra.info,
                )
                for ((accentName, accentColor) in chipAccents) {
                    val activeChipFg = activeAccentForeground(accentColor, scheme)
                    assertContrast(
                        "$tag active ThemedHudChip ($accentName)",
                        activeChipFg,
                        accentColor,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val (inactiveChipFg, inactiveChipBg) = hudChipColors(
                        active = false,
                        accent = accentColor,
                        navChrome = layout.navChrome,
                        colorScheme = scheme,
                    )
                    assertContrast(
                        "$tag inactive ThemedHudChip ($accentName)",
                        inactiveChipFg,
                        inactiveChipBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val (panelFg, panelBg) = panelHeaderColors(layout.navChrome, accentColor, scheme)
                    assertContrast(
                        "$tag ThemedToolPanel header ($accentName)",
                        panelFg,
                        panelBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }

                // Hue identity preservation on chromatic accents after AA text clamping
                assertHuePreserved("$tag primary hue", Color(palette.c.getValue("pri")), scheme.primary)
                assertHuePreserved("$tag secondary hue", Color(palette.c.getValue("sec")), scheme.secondary)
                assertHuePreserved("$tag tertiary hue", Color(palette.c.getValue("sec2")), scheme.tertiary)
                assertHuePreserved("$tag ok hue", Color(palette.c.getValue("ok")), extra.ok)
                assertHuePreserved("$tag warn hue", Color(palette.c.getValue("warn")), extra.warn)
                assertHuePreserved("$tag info hue", Color(palette.c.getValue("info")), extra.info)

                // WCAG 2.2 SC 1.4.11 non-text contrast (>= 3.0:1) for interactive borders & badges
                assertContrast("$tag outline vs background", scheme.outline, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outline vs surface", scheme.outline, scheme.surface, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs background", scheme.outlineVariant, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs surface", scheme.outlineVariant, scheme.surface, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag badge vs background", extra.badge, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag badge vs surface", extra.badge, scheme.surface, ColorContrast.WCAG_AA_CHROME)
            }
        }
    }

    @Test
    fun paletteFamiliesPartitionAllPalettes() {
        val daylight = Palettes.ALL.filter { it.family() == PaletteFamily.DAYLIGHT }
        assertTrue(daylight.isNotEmpty())
        assertTrue(daylight.all { it.light })

        val nonDaylight = Palettes.ALL.filter { it.family() != PaletteFamily.DAYLIGHT }
        assertTrue(nonDaylight.all { !it.light })
    }

    private fun hueDegrees(color: Color): Float? {
        val r = color.red
        val g = color.green
        val b = color.blue
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        if (delta < 0.02f) return null // Achromatic / neutral gray
        val raw = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        return (raw + 360f) % 360f
    }

    private fun assertHuePreserved(label: String, raw: Color, clamped: Color) {
        val rawHue = hueDegrees(raw) ?: return
        val clampedHue = hueDegrees(clamped) ?: return
        val diff = abs(rawHue - clampedHue).let { if (it > 180f) 360f - it else it }
        assertTrue(
            "$label drifted by ${"%.2f".format(diff)}° (raw=${"%.1f".format(rawHue)}°, clamped=${"%.1f".format(clampedHue)}°)",
            diff <= 15.0f,
        )
    }

    private fun assertContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast was ${"%.2f".format(ratio)} (< $minRatio)",
            ratio >= minRatio,
        )
    }
}
