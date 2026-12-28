package app.linkpoint.viewer.theme

import app.linkpoint.viewer.KeywordHighlightStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive pure-Kotlin JVM contract test for [KeywordAlertStyleResolver].
 *
 * Verifies WCAG 2.2 AA contrast (>= 4.5:1 text, >= 3.0:1 borders and icons) across
 * every [KeywordHighlightStyle], all [Palettes.ALL] palettes, and all [LayoutPacks.ALL]
 * layout packs on both `colorScheme.surfaceContainer` and `look.cardSurface`.
 */
class KeywordAlertStyleResolverTest {

    @Test
    fun allStylesMeetWcagAaContrastAcrossAllPalettesAndLayoutPacks() {
        assertTrue("Expected at least 24 palettes", Palettes.ALL.size >= 24)
        assertTrue("Expected at least 6 layout packs", LayoutPacks.ALL.size >= 6)
        assertEquals(4, KeywordHighlightStyle.entries.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val surfaces = listOf(
                    "surfaceContainer" to cs.surfaceContainer,
                    "cardSurface" to look.cardSurface,
                )

                for ((surfaceName, baseSurface) in surfaces) {
                    for (style in KeywordHighlightStyle.entries) {
                        val resolved = KeywordAlertStyleResolver.resolve(
                            style = style,
                            colorScheme = cs,
                            linkpointColors = lp,
                            baseSurface = baseSurface,
                        )
                        val ctx = "${palette.key}/${layout.key}/$surfaceName/${style.key}"

                        // All composited colors must be opaque so contrast is deterministic.
                        assertEquals("$ctx bubbleSurface must be opaque", 1f, resolved.bubbleSurface.alpha, 0.0001f)
                        assertEquals("$ctx historicalBubbleSurface must be opaque", 1f, resolved.historicalBubbleSurface.alpha, 0.0001f)
                        assertEquals("$ctx spanBackground must be opaque", 1f, resolved.spanBackground.alpha, 0.0001f)
                        assertEquals("$ctx badgeContainer must be opaque", 1f, resolved.badgeContainer.alpha, 0.0001f)

                        // Text contrast >= 4.5:1 (WCAG 2.2 SC 1.4.3)
                        val bodyRatio = ColorContrast.contrastRatio(resolved.bodyText, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx bodyText vs bubbleSurface contrast $bodyRatio < 4.5",
                            bodyRatio >= ColorContrast.WCAG_AA_TEXT,
                        )

                        val historicalBodyRatio = ColorContrast.contrastRatio(
                            resolved.historicalBodyText,
                            resolved.historicalBubbleSurface,
                        )
                        assertTrue(
                            "$ctx historicalBodyText vs historicalBubbleSurface contrast $historicalBodyRatio < 4.5",
                            historicalBodyRatio >= ColorContrast.WCAG_AA_TEXT,
                        )

                        val spanOnSpanBgRatio = ColorContrast.contrastRatio(resolved.spanForeground, resolved.spanBackground)
                        assertTrue(
                            "$ctx spanForeground vs spanBackground contrast $spanOnSpanBgRatio < 4.5",
                            spanOnSpanBgRatio >= ColorContrast.WCAG_AA_TEXT,
                        )

                        val badgeTextRatio = ColorContrast.contrastRatio(resolved.badgeContent, resolved.badgeContainer)
                        assertTrue(
                            "$ctx badgeContent vs badgeContainer contrast $badgeTextRatio < 4.5",
                            badgeTextRatio >= ColorContrast.WCAG_AA_TEXT,
                        )

                        // Non-text chrome contrast >= 3.0:1 (WCAG 2.2 SC 1.4.11)
                        val borderOnBaseRatio = ColorContrast.contrastRatio(resolved.bubbleBorder, baseSurface)
                        assertTrue(
                            "$ctx bubbleBorder vs baseSurface contrast $borderOnBaseRatio < 3.0",
                            borderOnBaseRatio >= ColorContrast.WCAG_AA_CHROME,
                        )

                        val borderOnBubbleRatio = ColorContrast.contrastRatio(resolved.bubbleBorder, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx bubbleBorder vs bubbleSurface contrast $borderOnBubbleRatio < 3.0",
                            borderOnBubbleRatio >= ColorContrast.WCAG_AA_CHROME,
                        )

                        val histBorderOnBaseRatio = ColorContrast.contrastRatio(resolved.historicalBubbleBorder, baseSurface)
                        assertTrue(
                            "$ctx historicalBubbleBorder vs baseSurface contrast $histBorderOnBaseRatio < 3.0",
                            histBorderOnBaseRatio >= ColorContrast.WCAG_AA_CHROME,
                        )

                        val badgeBorderRatio = ColorContrast.contrastRatio(resolved.badgeBorder, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx badgeBorder vs bubbleSurface contrast $badgeBorderRatio < 3.0",
                            badgeBorderRatio >= ColorContrast.WCAG_AA_CHROME,
                        )

                        val iconOnBadgeRatio = ColorContrast.contrastRatio(resolved.accentIcon, resolved.badgeContainer)
                        assertTrue(
                            "$ctx accentIcon vs badgeContainer contrast $iconOnBadgeRatio < 3.0",
                            iconOnBadgeRatio >= ColorContrast.WCAG_AA_CHROME,
                        )

                        val iconOnBubbleRatio = ColorContrast.contrastRatio(resolved.accentIcon, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx accentIcon vs bubbleSurface contrast $iconOnBubbleRatio < 3.0",
                            iconOnBubbleRatio >= ColorContrast.WCAG_AA_CHROME,
                        )

                        val chipAccentRatio = ColorContrast.contrastRatio(resolved.chipAccent, baseSurface)
                        assertTrue(
                            "$ctx chipAccent vs baseSurface contrast $chipAccentRatio < 3.0",
                            chipAccentRatio >= ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun allStylesMeetHighContrastFloorsAcrossAll64PalettesAnd21LayoutPacks() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(4, KeywordHighlightStyle.entries.size)

        val hcTextFloor = ColorContrast.textFloor(highContrast = true)
        val hcChromeFloor = ColorContrast.chromeFloor(highContrast = true)
        assertEquals(7.0, hcTextFloor, 0.0001)
        assertEquals(4.5, hcChromeFloor, 0.0001)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val baseCs = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val baseLp = buildLinkpointExtraColors(palette, layout, baseCs, highContrast = false)
                val hcCs = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcLp = buildLinkpointExtraColors(palette, layout, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(layout, hcCs, hcLp, highContrast = true)
                val surfaces = listOf(
                    "surfaceContainer" to hcCs.surfaceContainer,
                    "cardSurface" to hcLook.cardSurface,
                )

                for ((surfaceName, baseSurface) in surfaces) {
                    for (style in KeywordHighlightStyle.entries) {
                        val defaultResolved = KeywordAlertStyleResolver.resolve(
                            style = style,
                            colorScheme = baseCs,
                            linkpointColors = baseLp,
                            baseSurface = baseCs.surfaceContainer,
                        )
                        val explicitFalseResolved = KeywordAlertStyleResolver.resolve(
                            style = style,
                            colorScheme = baseCs,
                            linkpointColors = baseLp,
                            baseSurface = baseCs.surfaceContainer,
                            highContrast = false,
                        )
                        assertEquals(
                            "${palette.key}/${layout.key}/${style.key} highContrast=false must match default",
                            defaultResolved,
                            explicitFalseResolved,
                        )

                        val resolved = KeywordAlertStyleResolver.resolve(
                            style = style,
                            colorScheme = hcCs,
                            linkpointColors = hcLp,
                            baseSurface = baseSurface,
                            highContrast = true,
                        )
                        val ctx = "hc/${palette.key}/${layout.key}/$surfaceName/${style.key}"

                        assertEquals("$ctx bubbleSurface must be opaque", 1f, resolved.bubbleSurface.alpha, 0.0001f)
                        assertEquals("$ctx historicalBubbleSurface must be opaque", 1f, resolved.historicalBubbleSurface.alpha, 0.0001f)
                        assertEquals("$ctx spanBackground must be opaque", 1f, resolved.spanBackground.alpha, 0.0001f)
                        assertEquals("$ctx badgeContainer must be opaque", 1f, resolved.badgeContainer.alpha, 0.0001f)

                        // High-Contrast text floor >= 7.0:1
                        val bodyRatio = ColorContrast.contrastRatio(resolved.bodyText, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx bodyText vs bubbleSurface contrast $bodyRatio < $hcTextFloor",
                            bodyRatio >= hcTextFloor,
                        )
                        val historicalBodyRatio = ColorContrast.contrastRatio(
                            resolved.historicalBodyText,
                            resolved.historicalBubbleSurface,
                        )
                        assertTrue(
                            "$ctx historicalBodyText vs historicalBubbleSurface contrast $historicalBodyRatio < $hcTextFloor",
                            historicalBodyRatio >= hcTextFloor,
                        )
                        val spanOnSpanBgRatio = ColorContrast.contrastRatio(resolved.spanForeground, resolved.spanBackground)
                        assertTrue(
                            "$ctx spanForeground vs spanBackground contrast $spanOnSpanBgRatio < $hcTextFloor",
                            spanOnSpanBgRatio >= hcTextFloor,
                        )
                        val badgeTextRatio = ColorContrast.contrastRatio(resolved.badgeContent, resolved.badgeContainer)
                        assertTrue(
                            "$ctx badgeContent vs badgeContainer contrast $badgeTextRatio < $hcTextFloor",
                            badgeTextRatio >= hcTextFloor,
                        )

                        // High-Contrast non-text chrome floor >= 4.5:1
                        val borderOnBaseRatio = ColorContrast.contrastRatio(resolved.bubbleBorder, baseSurface)
                        assertTrue(
                            "$ctx bubbleBorder vs baseSurface contrast $borderOnBaseRatio < $hcChromeFloor",
                            borderOnBaseRatio >= hcChromeFloor,
                        )
                        val borderOnBubbleRatio = ColorContrast.contrastRatio(resolved.bubbleBorder, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx bubbleBorder vs bubbleSurface contrast $borderOnBubbleRatio < $hcChromeFloor",
                            borderOnBubbleRatio >= hcChromeFloor,
                        )
                        val histBorderOnBaseRatio = ColorContrast.contrastRatio(resolved.historicalBubbleBorder, baseSurface)
                        assertTrue(
                            "$ctx historicalBubbleBorder vs baseSurface contrast $histBorderOnBaseRatio < $hcChromeFloor",
                            histBorderOnBaseRatio >= hcChromeFloor,
                        )
                        val histBorderOnBubbleRatio = ColorContrast.contrastRatio(
                            resolved.historicalBubbleBorder,
                            resolved.historicalBubbleSurface,
                        )
                        assertTrue(
                            "$ctx historicalBubbleBorder vs historicalBubbleSurface contrast $histBorderOnBubbleRatio < $hcChromeFloor",
                            histBorderOnBubbleRatio >= hcChromeFloor,
                        )
                        val badgeBorderRatio = ColorContrast.contrastRatio(resolved.badgeBorder, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx badgeBorder vs bubbleSurface contrast $badgeBorderRatio < $hcChromeFloor",
                            badgeBorderRatio >= hcChromeFloor,
                        )
                        val badgeBorderOnContainerRatio = ColorContrast.contrastRatio(resolved.badgeBorder, resolved.badgeContainer)
                        assertTrue(
                            "$ctx badgeBorder vs badgeContainer contrast $badgeBorderOnContainerRatio < $hcChromeFloor",
                            badgeBorderOnContainerRatio >= hcChromeFloor,
                        )
                        val iconOnBadgeRatio = ColorContrast.contrastRatio(resolved.accentIcon, resolved.badgeContainer)
                        assertTrue(
                            "$ctx accentIcon vs badgeContainer contrast $iconOnBadgeRatio < $hcChromeFloor",
                            iconOnBadgeRatio >= hcChromeFloor,
                        )
                        val iconOnBubbleRatio = ColorContrast.contrastRatio(resolved.accentIcon, resolved.bubbleSurface)
                        assertTrue(
                            "$ctx accentIcon vs bubbleSurface contrast $iconOnBubbleRatio < $hcChromeFloor",
                            iconOnBubbleRatio >= hcChromeFloor,
                        )
                        val chipAccentRatio = ColorContrast.contrastRatio(resolved.chipAccent, baseSurface)
                        assertTrue(
                            "$ctx chipAccent vs baseSurface contrast $chipAccentRatio < $hcChromeFloor",
                            chipAccentRatio >= hcChromeFloor,
                        )
                    }
                }
            }
        }
    }
}
