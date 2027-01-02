package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying that [resolveViewportOverlayScrimColors] collapses all scrim
 * and glass-pill alphas to `1.0f` when `glassEnabled = false` (or when `look` was resolved with
 * `glassEnabled = false`) while leaving `scrimFeather` at `0f` and preserving WCAG 2.1 AA /
 * High-Contrast floors.
 */
class ViewportOverlayReducedTransparencyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveViewportOverlayScrimColorsCollapsesScrimsAndGlassPillWhenGlassDisabled() {
        val packs = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.WIN95,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
        )
        val palettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )

        for (palette in palettes) {
            for (pack in packs) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val standardLook = LookResolver.resolve(pack, cs, extra, glassEnabled = true)

                val reducedScrims = resolveViewportOverlayScrimColors(
                    colorScheme = cs,
                    extra = extra,
                    look = standardLook,
                    glassEnabled = false,
                )
                val tag = "${palette.key}/${pack.key}"
                assertEquals("$tag topScrimStrong alpha", 1.0f, reducedScrims.topScrimStrong.alpha, 0.0001f)
                assertEquals("$tag topScrimControl alpha", 1.0f, reducedScrims.topScrimControl.alpha, 0.0001f)
                assertEquals("$tag bottomScrimControl alpha", 1.0f, reducedScrims.bottomScrimControl.alpha, 0.0001f)
                assertEquals("$tag bottomScrimStrong alpha", 1.0f, reducedScrims.bottomScrimStrong.alpha, 0.0001f)
                assertEquals("$tag glassPillContainer alpha", 1.0f, reducedScrims.glassPillContainer.alpha, 0.0001f)
                assertEquals("$tag scrimFeather alpha", 0.0f, reducedScrims.scrimFeather.alpha, 0.0001f)

                assertTrue(
                    "$tag onScrimText contrast must meet WCAG AA >= 4.5:1",
                    ColorContrast.contrastRatio(reducedScrims.onScrimText, reducedScrims.topScrimStrong) >= ColorContrast.WCAG_AA_TEXT - 0.01,
                )
                assertTrue(
                    "$tag glassPillContent contrast must meet WCAG AA >= 4.5:1",
                    ColorContrast.contrastRatio(reducedScrims.glassPillContent, reducedScrims.glassPillContainer) >= ColorContrast.WCAG_AA_TEXT - 0.01,
                )

                // Also verify omitting glassEnabled when look was resolved with glassEnabled = false.
                val reducedLook = LookResolver.resolve(pack, cs, extra, glassEnabled = false)
                val inheritedScrims = resolveViewportOverlayScrimColors(
                    colorScheme = cs,
                    extra = extra,
                    look = reducedLook,
                )
                assertEquals("$tag inherited topScrimStrong alpha", 1.0f, inheritedScrims.topScrimStrong.alpha, 0.0001f)
                assertEquals("$tag inherited topScrimControl alpha", 1.0f, inheritedScrims.topScrimControl.alpha, 0.0001f)
                assertEquals("$tag inherited bottomScrimControl alpha", 1.0f, inheritedScrims.bottomScrimControl.alpha, 0.0001f)
                assertEquals("$tag inherited bottomScrimStrong alpha", 1.0f, inheritedScrims.bottomScrimStrong.alpha, 0.0001f)
                assertEquals("$tag inherited glassPillContainer alpha", 1.0f, inheritedScrims.glassPillContainer.alpha, 0.0001f)
            }
        }
    }
}
