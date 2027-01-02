package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_TERRAIN_SCRIM_ALPHA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM WCAG 2.1 non-text contrast unit tests for [resolveMinimapRadarContrastColors]
 * tracked-resident line/reticle tokens and [resolveSpatialPinMarkerColors] across all five
 * Pip-Boy palettes, all [ColorVisionMode] values, and both standard (3.0:1) and high-contrast
 * (4.5:1) modes.
 */
class WorldMinimapTrackingAndPinsContrastTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val pipBoyPaletteKeys = listOf(
        "pipboy_green",
        "pipboy_amber",
        "pipboy_blue",
        "pipboy_white",
        "pipboy_manual",
    )

    @Test
    fun trackingLineAndHaloMeetContrastAcrossAllPipBoyPalettesAndColorVisionModes() {
        val failures = mutableListOf<String>()

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val floor = ColorContrast.chromeFloor(highContrast)
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = cs, highContrast = highContrast)
                val mapPalette = extra.mapCartographicPalette()
                val scrimAlpha = if (extra.isLight) PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA else PIP_BOY_TERRAIN_SCRIM_ALPHA
                val bg = cs.background.copy(alpha = 1f)
                val backdrops = listOf(
                    "surfaceContainerLow" to cs.surfaceContainerLow.copy(alpha = 1f),
                    "darkTerrainScrim" to ColorContrast.blend(ColorContrast.BLACK, bg, scrimAlpha),
                    "brightTerrainScrim" to ColorContrast.blend(ColorContrast.WHITE, bg, scrimAlpha),
                    "blackTile" to ColorContrast.BLACK,
                    "whiteTile" to ColorContrast.WHITE,
                )

                for (mode in ColorVisionMode.entries) {
                    val radar = resolveMinimapRadarContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        mapPalette = mapPalette,
                        highContrast = highContrast,
                        colorVisionMode = mode,
                    )
                    val tag = "$paletteKey hc=$highContrast mode=${mode.name}"

                    assertEquals("$tag trackingLineColor must be opaque", 1f, radar.trackingLineColor.alpha, 0.0001f)
                    assertEquals("$tag trackingLineHalo must be opaque", 1f, radar.trackingLineHalo.alpha, 0.0001f)

                    val fgVsSurface = ColorContrast.contrastRatio(radar.trackingLineColor, cs.surfaceContainerLow.copy(alpha = 1f))
                    if (fgVsSurface < floor) {
                        failures += "$tag trackingLineColor vs surfaceContainerLow: $fgVsSurface < $floor"
                    }

                    val fgVsHalo = ColorContrast.contrastRatio(radar.trackingLineColor, radar.trackingLineHalo)
                    if (fgVsHalo < floor) {
                        failures += "$tag trackingLineColor vs trackingLineHalo: $fgVsHalo < $floor"
                    }

                    for ((label, backdrop) in backdrops) {
                        val effective = maxOf(
                            ColorContrast.contrastRatio(radar.trackingLineColor, backdrop),
                            ColorContrast.contrastRatio(radar.trackingLineHalo, backdrop),
                        )
                        if (effective < floor) {
                            failures += "$tag dual-layer vs $label: $effective < $floor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Pip-Boy minimap tracking line contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun spatialPinMarkerColorsMeetContrastAcrossAllPresetsAndPipBoyPalettes() {
        val failures = mutableListOf<String>()

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val floor = ColorContrast.chromeFloor(highContrast)
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val haloBackdrop = cs.background.copy(alpha = 1f)

                for (preset in SpatialPinColor.entries) {
                    val resolved = resolveSpatialPinMarkerColors(
                        pinColorArgb = preset.argb,
                        haloBackdrop = haloBackdrop,
                        highContrast = highContrast,
                    )
                    val tag = "$paletteKey hc=$highContrast pin=${preset.name}"

                    assertEquals("$tag haloColor must be opaque", 1f, resolved.haloColor.alpha, 0.0001f)
                    assertEquals("$tag fillColor must be opaque", 1f, resolved.fillColor.alpha, 0.0001f)
                    assertEquals("$tag innerDotColor must be opaque", 1f, resolved.innerDotColor.alpha, 0.0001f)

                    val rawFill = Color(preset.argb).copy(alpha = 1f)
                    if (ColorContrast.contrastRatio(rawFill, haloBackdrop) >= floor) {
                        assertEquals(
                            "$tag must preserve raw preset hue when it already meets $floor against halo",
                            rawFill,
                            resolved.fillColor,
                        )
                    }

                    val fillVsHalo = ColorContrast.contrastRatio(resolved.fillColor, resolved.haloColor)
                    if (fillVsHalo < floor) {
                        failures += "$tag fillColor vs haloColor: $fillVsHalo < $floor"
                    }

                    val dotVsFill = ColorContrast.contrastRatio(resolved.innerDotColor, resolved.fillColor)
                    if (dotVsFill < floor) {
                        failures += "$tag innerDotColor vs fillColor: $dotVsFill < $floor"
                    }
                }
            }
        }

        assertTrue(
            "Pip-Boy minimap spatial pin contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
