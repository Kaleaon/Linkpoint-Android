package app.linkpoint.viewer.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM contract tests verifying [hudOverlaySurface] threads [ResolvedLook.textFloor]
 * (7.0:1 in High Contrast mode, 4.5:1 in standard mode) across all 21 [LayoutPacks.ALL].
 */
class HudOverlaySurfaceContrastFloorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun all21LayoutPacksEnforceHighContrastAndStandardFloorsInHudOverlaySurface() {
        assertEquals("Expected all 21 LayoutPacks", 21, LayoutPacks.ALL.size)
        val epsilon = 0.01
        val palettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )

        for (palette in palettes) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)

                val highContrastLook = LookResolver.resolve(pack, cs, extra, highContrast = true)
                assertEquals("${pack.key}: highContrast textFloor must be 7.0", 7.0, highContrastLook.textFloor, 0.001)
                assertEquals("${pack.key}: highContrast chromeFloor must be 4.5", 4.5, highContrastLook.chromeFloor, 0.001)

                val hcSurface = cs.hudOverlaySurface(highContrastLook)
                assertTrue(
                    "${pack.key}/${palette.key}: HC hudOverlaySurface alpha (${hcSurface.alpha}) must be >= $HUD_OVERLAY_SURFACE_ALPHA",
                    hcSurface.alpha >= HUD_OVERLAY_SURFACE_ALPHA - 0.005f,
                )

                if (pack.look.card == CardStyle.TONAL && hcSurface.alpha < 1f) {
                    val overBlack = ColorContrast.compositeOver(hcSurface, Color.Black)
                    val overWhite = ColorContrast.compositeOver(hcSurface, Color.White)
                    for ((role, fg) in listOf("onSurface" to cs.onSurface, "onSurfaceVariant" to cs.onSurfaceVariant, "primary" to cs.primary)) {
                        assertTrue(
                            "${pack.key}/${palette.key}: HC $role over black must meet >= 7.0:1",
                            ColorContrast.contrastRatio(fg, overBlack) >= 7.0 - epsilon,
                        )
                        assertTrue(
                            "${pack.key}/${palette.key}: HC $role over white must meet >= 7.0:1",
                            ColorContrast.contrastRatio(fg, overWhite) >= 7.0 - epsilon,
                        )
                    }
                }

                val standardLook = LookResolver.resolve(pack, cs, extra, highContrast = false)
                assertEquals("${pack.key}: standard textFloor must be 4.5", 4.5, standardLook.textFloor, 0.001)
                assertEquals("${pack.key}: standard chromeFloor must be 3.0", 3.0, standardLook.chromeFloor, 0.001)

                val stdSurface = cs.hudOverlaySurface(standardLook)
                assertTrue(
                    "${pack.key}/${palette.key}: standard hudOverlaySurface alpha (${stdSurface.alpha}) must be >= $HUD_OVERLAY_SURFACE_ALPHA",
                    stdSurface.alpha >= HUD_OVERLAY_SURFACE_ALPHA - 0.005f,
                )
            }
        }
    }

    @Test
    fun tonalHudOverlaySurfaceRaisesOpacityToMeetHighContrastTextFloorOverWhiteAndBlack() {
        val tonalPack = LayoutPacks.ALL.first { it.look.card == CardStyle.TONAL }
        // Construct a dark tonal scheme whose opaque surfaceContainerHigh gives ~7.5:1 against
        // onSurface/onSurfaceVariant/primary, but at alpha = 0.95f over Color.White drops below 7.0:1
        // while still staying above 4.5:1.
        val syntheticScheme = darkColorScheme(
            surfaceContainerHigh = Color(0xFF1A1D24),
            surfaceContainer = Color(0xFF15181F),
            onSurface = Color(0xFFB4BCD0),
            onSurfaceVariant = Color(0xFFB4BCD0),
            primary = Color(0xFFB4BCD0),
        )
        val palette = Palettes.ALL.first { !it.light }
        val extra = buildLinkpointExtraColors(palette, tonalPack, syntheticScheme)

        val stdLook = LookResolver.resolve(tonalPack, syntheticScheme, extra, highContrast = false)
        val hcLook = LookResolver.resolve(tonalPack, syntheticScheme, extra, highContrast = true)

        val stdSurface = syntheticScheme.hudOverlaySurface(stdLook)
        val hcSurface = syntheticScheme.hudOverlaySurface(hcLook)

        assertTrue(
            "Standard tonal HUD surface should stay at or below high-contrast opacity (std=${stdSurface.alpha}, hc=${hcSurface.alpha})",
            hcSurface.alpha > stdSurface.alpha,
        )

        val hcOverBlack = ColorContrast.compositeOver(hcSurface, Color.Black)
        val hcOverWhite = ColorContrast.compositeOver(hcSurface, Color.White)
        assertTrue(
            "HC tonal HUD onSurface over black must meet >= 7.0:1",
            ColorContrast.contrastRatio(syntheticScheme.onSurface, hcOverBlack) >= 7.0,
        )
        assertTrue(
            "HC tonal HUD onSurface over white must meet >= 7.0:1",
            ColorContrast.contrastRatio(syntheticScheme.onSurface, hcOverWhite) >= 7.0,
        )
    }
}
