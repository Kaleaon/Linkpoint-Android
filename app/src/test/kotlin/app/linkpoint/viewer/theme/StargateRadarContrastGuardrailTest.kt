package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.resolveStargatePeopleRadarColors
import app.linkpoint.viewer.ui.resolveStargateRadarTickColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.1 AA (3.0:1) and High Contrast (4.5:1) contrast guardrail
 * for Stargate Command (`NavChrome.STARGATE_COMMAND` / `LayoutPacks.STARGATE`) People radar rings,
 * crosshairs, and chevron perimeter ticks.
 */
class StargateRadarContrastGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allStargatePeopleRadarStrokesAndTicksMeetChromeFloorAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        assertEquals(NavChrome.STARGATE_COMMAND, layout.navChrome)
        val profile = LookResolver.radarChromeProfileFor(layout.navChrome)
        assertEquals(RadarRingStyle.STARGATE_TACTICAL, profile.ringStyle)
        assertEquals(RadarCrosshairStyle.STARGATE_RETICLE, profile.crosshairStyle)
        assertEquals(RadarPerimeterStyle.STARGATE_CHEVRONS, profile.perimeterStyle)

        val modes = listOf(
            "standard" to false,
            "highContrast" to true,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            val radarBackdrop = if (resolved.tileSurface == Color.Transparent) {
                resolved.cardContrastSurface
            } else {
                resolved.tileSurface
            }

            for ((modeLabel, highContrast) in modes) {
                val tag = "${palette.key}[$modeLabel]"
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                val peopleColors = resolveStargatePeopleRadarColors(
                    reticleStroke = extra.trackOutline,
                    primary = cs.primary,
                    okColor = extra.ok,
                    tertiary = cs.tertiary,
                    radarSurfaceColor = radarBackdrop,
                    highContrast = highContrast,
                )
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag people radar crosshair",
                    fg = peopleColors.crosshair,
                    bg = radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag people radar whisperRing",
                    fg = peopleColors.whisperRing,
                    bg = radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag people radar chatRing",
                    fg = peopleColors.chatRing,
                    bg = radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag people radar shoutRing",
                    fg = peopleColors.shoutRing,
                    bg = radarBackdrop,
                    minRatio = chromeFloor,
                )

                val tickColors = resolveStargateRadarTickColors(
                    primary = cs.primary,
                    secondary = cs.secondary,
                    reticleHalo = extra.reticleHalo,
                    highContrast = highContrast,
                )
                if (tickColors.halo.alpha < 1f) {
                    failures += "$tag people radar tick halo must be opaque (alpha=${tickColors.halo.alpha})"
                }
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag people radar primaryTick",
                    fg = tickColors.primaryTick,
                    bg = tickColors.halo,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures = failures,
                    label = "$tag people radar secondaryTick",
                    fg = tickColors.secondaryTick,
                    bg = tickColors.halo,
                    minRatio = chromeFloor,
                )
            }
        }

        assertTrue(
            "Stargate People radar chrome failed contrast floor across 64 palettes:\n" +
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
            failures += "$label: ${"%.2f".format(Locale.ROOT, ratio)}:1 < ${"%.1f".format(Locale.ROOT, minRatio)}:1"
        }
    }
}
