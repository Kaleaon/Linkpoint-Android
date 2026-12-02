package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive JVM verification of Linkpoint's orthogonal theming & layout pack matrix:
 * 30 Ktheme palettes × 8 layout packs = 240 combinations (all 24 original palettes and
 * all 6 original layout packs preserved plus new additions).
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

    private val originalPaletteKeys = setOf(
        "ink", "lcars", "metro", "aero", "navy", "paper", "deco", "noir",
        "emerald", "amber", "crimson", "nouveau", "aurora", "burgundy", "calm",
        "charcoal", "deep", "forest", "rose", "royalb", "royals", "slatec",
        "slateg", "solarpunk",
    )

    private val originalLayoutKeys = setOf(
        "polished", "terminal", "lcars", "metro", "rule_rail", "press",
    )

    @Test
    fun allPalettesHaveUniqueKeysPreserveOriginalsAndCompleteTokens() {
        assertEquals(30, Palettes.ALL.size)
        val keys = Palettes.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(
            "All 24 original palettes must remain preserved",
            keys.toSet().containsAll(originalPaletteKeys),
        )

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
    fun allLayoutPacksHaveUniqueKeysPreserveOriginalsDistinctChromeAndValidLookup() {
        assertEquals(8, LayoutPacks.ALL.size)
        val layoutKeys = LayoutPacks.ALL.map { it.key }.toSet()
        assertEquals(8, layoutKeys.size)
        assertEquals(8, LayoutPacks.ALL.map { it.navChrome }.toSet().size)
        assertTrue(
            "All 6 original layout packs must remain preserved",
            layoutKeys.containsAll(originalLayoutKeys),
        )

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

                // WCAG AA text contrast (>= 4.5:1)
                assertContrast("$tag onBackground vs background", scheme.onBackground, scheme.background, 4.45)
                assertContrast("$tag onSurface vs surface", scheme.onSurface, scheme.surface, 4.45)
                assertContrast("$tag onSurfaceVariant vs background", scheme.onSurfaceVariant, scheme.background, 4.45)
                assertContrast("$tag onSurfaceVariant vs surface", scheme.onSurfaceVariant, scheme.surface, 4.45)
                assertContrast("$tag onPrimary vs primary", scheme.onPrimary, scheme.primary, 4.45)
                assertContrast("$tag onPrimaryContainer vs primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, 4.45)
                assertContrast("$tag onSecondary vs secondary", scheme.onSecondary, scheme.secondary, 4.45)
                assertContrast("$tag onSecondaryContainer vs secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, 4.45)
                assertContrast("$tag onTertiary vs tertiary", scheme.onTertiary, scheme.tertiary, 4.45)
                assertContrast("$tag onTertiaryContainer vs tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, 4.45)
                assertContrast("$tag error vs background", scheme.error, scheme.background, 4.45)
                assertContrast("$tag error vs surface", scheme.error, scheme.surface, 4.45)
                assertContrast("$tag onError vs error", scheme.onError, scheme.error, 4.45)
                assertContrast("$tag onErrorContainer vs errorContainer", scheme.onErrorContainer, scheme.errorContainer, 4.45)
                assertContrast("$tag inverseOnSurface vs inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface, 4.45)
                assertContrast("$tag onBadge vs badge", extra.onBadge, extra.badge, 4.45)
                assertContrast("$tag onOk vs ok", extra.onOk, extra.ok, 4.45)
                assertContrast("$tag onWarn vs warn", extra.onWarn, extra.warn, 4.45)
                assertContrast("$tag onInfo vs info", extra.onInfo, extra.info, 4.45)

                // WCAG AA chrome contrast (>= 3.0:1) against both bg and surf
                assertContrast("$tag primary vs background", scheme.primary, scheme.background, 2.95)
                assertContrast("$tag primary vs surface", scheme.primary, scheme.surface, 2.95)
                assertContrast("$tag ok vs background", extra.ok, scheme.background, 2.95)
                assertContrast("$tag ok vs surface", extra.ok, scheme.surface, 2.95)
                assertContrast("$tag warn vs background", extra.warn, scheme.background, 2.95)
                assertContrast("$tag warn vs surface", extra.warn, scheme.surface, 2.95)
                assertContrast("$tag info vs background", extra.info, scheme.background, 2.95)
                assertContrast("$tag info vs surface", extra.info, scheme.surface, 2.95)
            }
        }
    }

    /**
     * Pairings introduced by the Dec 2026 features (HUD cockpit, voice, diagnostics,
     * photo studio, script dialogs, ObjectMedia, grid splash) that the main matrix test
     * does not cover: accent slots used as text, status tokens on elevated panel
     * containers, the matched on-colour rule for active HUD chips / LCARS panel titles,
     * and text over the features' translucent (alpha-blended) surfaces.
     */
    @Test
    fun decFeatureChromePairingsMeetContrastAcrossMatrix() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)

                // Secondary / tertiary serve as accent text in tool panels and sheets
                assertContrast("$tag secondary vs background", scheme.secondary, scheme.background, 2.95)
                assertContrast("$tag secondary vs surface", scheme.secondary, scheme.surface, 2.95)
                assertContrast("$tag tertiary vs background", scheme.tertiary, scheme.background, 2.95)
                assertContrast("$tag tertiary vs surface", scheme.tertiary, scheme.surface, 2.95)

                // Status tokens are drawn on elevated panel containers, not only bg/surf
                assertContrast("$tag ok vs surfaceContainerHigh", extra.ok, scheme.surfaceContainerHigh, 2.95)
                assertContrast("$tag warn vs surfaceContainerHigh", extra.warn, scheme.surfaceContainerHigh, 2.95)
                assertContrast("$tag info vs surfaceContainerHigh", extra.info, scheme.surfaceContainerHigh, 2.95)
                assertContrast("$tag badge vs surfaceContainerHigh", extra.badge, scheme.surfaceContainerHigh, 2.95)

                // ThemedHudChip active state / ThemedToolPanel LCARS title: the label takes
                // the accent's matched on-colour. Solid pairings are asserted in the main
                // matrix test; here is the chip's 90%-alpha-over-dock rendering.
                assertContrast("$tag chip onSecondary vs secondary@90", scheme.onSecondary, lerp(scheme.surfaceContainerHigh, scheme.secondary, 0.90f), 2.95)
                assertContrast("$tag chip onTertiary vs tertiary@90", scheme.onTertiary, lerp(scheme.surfaceContainerHigh, scheme.tertiary, 0.90f), 2.95)
                assertContrast("$tag chip onError vs error@90", scheme.onError, lerp(scheme.surfaceContainerHigh, scheme.error, 0.90f), 2.95)
                assertContrast("$tag chip onWarn vs warn@90", extra.onWarn, lerp(scheme.surfaceContainerHigh, extra.warn, 0.90f), 2.95)

                // Text over the features' translucent surfaces (worst-case opaque backdrop)
                // WorldScreen HUD telemetry strip: surface at 78% over the background
                assertContrast("$tag hud telemetry strip", scheme.onSurface, lerp(scheme.background, scheme.surface, 0.78f), 4.45)
                // AppearancePicker selected layout tile: primaryContainer at 35% over surface
                assertContrast("$tag picker selected tile", scheme.onSurface, lerp(scheme.surface, scheme.primaryContainer, 0.35f), 4.45)
                // WorldActionSheet buy drawer: secondaryContainer at 60% over surface
                assertContrast("$tag buy confirm drawer", scheme.onSurface, lerp(scheme.surface, scheme.secondaryContainer, 0.60f), 4.45)
                // GridSplashPanel incident strip: errorContainer at 35% over surface
                assertContrast("$tag incident strip", scheme.onSurface, lerp(scheme.surface, scheme.errorContainer, 0.35f), 4.45)

                // LCARS: accent labels sit directly on the pure-black void
                if (layout.useVoidBackground) {
                    assertContrast("$tag lcars primary vs void", scheme.primary, Color.Black, 2.95)
                    assertContrast("$tag lcars secondary vs void", scheme.secondary, Color.Black, 2.95)
                    assertContrast("$tag lcars tertiary vs void", scheme.tertiary, Color.Black, 2.95)
                    assertContrast("$tag lcars error vs void", scheme.error, Color.Black, 2.95)
                }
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

    private fun assertContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast was ${"%.2f".format(ratio)} (< $minRatio)",
            ratio >= minRatio,
        )
    }
}
