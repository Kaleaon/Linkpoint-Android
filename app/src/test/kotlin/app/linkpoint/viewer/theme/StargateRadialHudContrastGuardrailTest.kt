package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.STARGATE_CHEVRON_COUNT
import app.linkpoint.viewer.ui.components.resolveStargateJoystickReticleColors
import app.linkpoint.viewer.ui.components.resolveStargateRadialPieReticleColors
import app.linkpoint.viewer.ui.resolveJoystickCaptureShape
import app.linkpoint.viewer.ui.resolveJoystickContrastColors
import app.linkpoint.viewer.ui.resolveRadialPieSliceColors
import app.linkpoint.viewer.ui.resolveRadialPieSliceFocusRingShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.2 AA contrast guardrail for Stargate Command
 * 7-chevron radial HUD chrome across [app.linkpoint.viewer.ui.VirtualTouchJoystick] and
 * [app.linkpoint.viewer.ui.WorldRadialPieMenuContent]:
 * 1. Verifies standard (`>= 3.0:1`) and high-contrast (`>= 4.5:1`) non-text contrast for all
 *    reticle strokes, 7 peripheral chevron ticks, active-slice lock accents, and knob accents
 *    backed by opaque reticle halos over both black and white 3D viewport backdrops.
 * 2. Preserves [RadialHudStyle.STANDARD] and [CircleShape] focus rings for
 *    [NavChrome.STARGATE_COMMAND].
 */
class StargateRadialHudContrastGuardrailTest {

    @Test
    fun stargateChevronCountAndCircularGeometryContractsRemainPreserved() {
        assertEquals(7, STARGATE_CHEVRON_COUNT)
        assertEquals(
            RadialHudStyle.STANDARD,
            LookResolver.radialHudStyleFor(NavChrome.STARGATE_COMMAND),
        )
        val palette = Palettes.byKey("stargate_sg1")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
        val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, extra)

        assertEquals(RadialHudStyle.STANDARD, look.radialHudStyle)
        assertEquals(CircleShape, resolveJoystickCaptureShape(look))
        assertEquals(CircleShape, resolveRadialPieSliceFocusRingShape(look))
    }

    @Test
    fun stargateJoystickReticleColorsMeetStandardAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(highContrast)
            val mode = if (highContrast) "HC" else "STD"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)

                for (recessed in listOf(false, true)) {
                    for ((stateName, isPressed, isRunDetent) in listOf(
                        Triple("idle", false, false),
                        Triple("pressed", true, false),
                        Triple("runDetent", true, true),
                    )) {
                        val tag = "$mode/${palette.key}/$stateName(recessed=$recessed)"
                        val baseContrast = resolveJoystickContrastColors(
                            colorScheme = cs,
                            extra = extra,
                            isPressed = isPressed,
                            isRunDetent = isRunDetent,
                            opaqueBaseFill = look.hudOverlaySurfaceAlpha >= 1f,
                            look = look,
                            recessed = recessed,
                            glassEnabled = true,
                        )
                        val colors = resolveStargateJoystickReticleColors(
                            colorScheme = cs,
                            extra = extra,
                            look = look,
                            baseFill = baseContrast.baseFill,
                            preferredOuterBorder = baseContrast.outerBorder,
                            isPressed = isPressed,
                            isRunDetent = isRunDetent,
                            highContrast = highContrast,
                        )

                        if (colors.halo.alpha < 1f) {
                            failures += "$tag halo must be opaque (alpha=${colors.halo.alpha})"
                            continue
                        }
                        checkStrokeAgainstHalo(failures, "$tag outerBorder", colors.outerBorder, colors.halo, minRatio)
                        checkStrokeAgainstHalo(failures, "$tag runGuideRing", colors.runGuideRing, colors.halo, minRatio)
                        checkStrokeAgainstHalo(failures, "$tag primaryChevron", colors.primaryChevron, colors.halo, minRatio)
                        checkStrokeAgainstHalo(failures, "$tag secondaryChevron", colors.secondaryChevron, colors.halo, minRatio)
                        checkStrokeAgainstHalo(failures, "$tag knobBorder", colors.knobBorder, colors.halo, minRatio)

                        val knobBackdrops = if (colors.knobFill.alpha < 1f) {
                            listOf(
                                "solid" to colors.knobFill.copy(alpha = 1f),
                                "overBlack" to ColorContrast.compositeOver(colors.knobFill, ColorContrast.BLACK),
                                "overWhite" to ColorContrast.compositeOver(colors.knobFill, ColorContrast.WHITE),
                            )
                        } else {
                            listOf("solid" to colors.knobFill)
                        }
                        for ((bgName, bg) in knobBackdrops) {
                            checkStrokeAgainstHalo(
                                failures = failures,
                                label = "$tag knobAccent($bgName)",
                                stroke = colors.knobAccent,
                                halo = bg,
                                minRatio = minRatio,
                            )
                        }
                    }
                }
            }
        }

        assertTrue(
            "Stargate joystick reticle contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun stargateRadialPieReticleColorsMeetStandardAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(highContrast)
            val mode = if (highContrast) "HC" else "STD"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val sliceColors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = true,
                    highContrast = highContrast,
                )
                val colors = resolveStargateRadialPieReticleColors(
                    colorScheme = cs,
                    extra = extra,
                    preferredPerimeterRing = sliceColors.inactiveStroke,
                    highContrast = highContrast,
                )
                val tag = "$mode/${palette.key}"

                if (colors.halo.alpha < 1f) {
                    failures += "$tag halo must be opaque (alpha=${colors.halo.alpha})"
                    continue
                }
                checkStrokeAgainstHalo(failures, "$tag perimeterRing", colors.perimeterRing, colors.halo, minRatio)
                checkStrokeAgainstHalo(failures, "$tag primaryChevron", colors.primaryChevron, colors.halo, minRatio)
                checkStrokeAgainstHalo(failures, "$tag secondaryChevron", colors.secondaryChevron, colors.halo, minRatio)
                checkStrokeAgainstHalo(failures, "$tag activeLockAccent", colors.activeLockAccent, colors.halo, minRatio)
            }
        }

        assertTrue(
            "Stargate radial pie reticle contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    private fun checkStrokeAgainstHalo(
        failures: MutableList<String>,
        label: String,
        stroke: Color,
        halo: Color,
        minRatio: Double,
    ) {
        if (stroke.alpha < 1f) {
            failures += "$label must be opaque (alpha=${stroke.alpha})"
            return
        }
        val ratio = ColorContrast.contrastRatio(stroke, halo.copy(alpha = 1f))
        if (ratio < minRatio - 0.01) {
            failures += "$label: ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1"
        }
    }
}
