package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.STARGATE_CHEVRON_COUNT
import app.linkpoint.viewer.ui.components.resolveStargateJoystickKnobColors
import app.linkpoint.viewer.ui.components.resolveStargateRadialChevronColors
import app.linkpoint.viewer.ui.resolveJoystickCaptureShape
import app.linkpoint.viewer.ui.resolveJoystickContrastColors
import app.linkpoint.viewer.ui.resolveRadialPieSliceFocusRingShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.2 AA (`>= 3.0:1`) and High Contrast (`>= 4.5:1`)
 * contrast guardrail for Stargate Command's 7-chevron radial HUD chrome in
 * `VirtualTouchJoystick` and `WorldRadialPieMenu`, plus circular geometry invariants.
 */
class StargateRadialHudContrastGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun stargateRetainsStandardCircularGeometryAndCircleFocusShapes() {
        assertEquals(7, STARGATE_CHEVRON_COUNT)
        val expectedProfile = RadialHudChromeProfile(
            perimeterStyle = RadialHudPerimeterStyle.STARGATE_CHEVRONS,
            sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.CIRCLE,
            centerReticleStyle = RadialHudCenterReticleStyle.STARGATE_TACTICAL,
            tightSliceLabelTracking = true,
            useOctagonGeometry = false,
        )
        assertEquals(expectedProfile, resolveRadialHudChromeProfile(NavChrome.STARGATE_COMMAND))

        val palette = Palettes.byKey("stargate_atlantis")
        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = highContrast)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, cs, highContrast = highContrast)
            val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, extra, highContrast = highContrast)

            assertEquals(expectedProfile, look.radialHudChrome)
            assertEquals(false, look.radialHudChrome.useOctagonGeometry)
            assertEquals(CircleShape, resolveJoystickCaptureShape(look))
            assertEquals(CircleShape, resolveRadialPieSliceFocusRingShape(look))
        }
    }

    @Test
    fun allStargateRadialChevronAndJoystickColorsMeetContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val modeLabel = if (highContrast) "HC" else "STD"
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val look = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for ((stateName, isPressed, isRunDetent) in listOf(
                    Triple("idle", false, false),
                    Triple("pressed", true, false),
                    Triple("runDetent", true, true),
                )) {
                    val tag = "${palette.key}[$modeLabel/$stateName]"

                    val chevronColors = resolveStargateRadialChevronColors(
                        primary = cs.primary,
                        secondary = cs.secondary,
                        tertiary = cs.tertiary,
                        reticleHalo = extra.reticleHalo,
                        isRunDetent = isRunDetent,
                        highContrast = highContrast,
                    )
                    checkOpaqueHaloPair(
                        failures = failures,
                        label = "$tag primaryChevron",
                        fg = chevronColors.primaryChevron,
                        halo = chevronColors.chevronHalo,
                        minRatio = chromeFloor,
                    )
                    checkOpaqueHaloPair(
                        failures = failures,
                        label = "$tag secondaryChevron",
                        fg = chevronColors.secondaryChevron,
                        halo = chevronColors.chevronHalo,
                        minRatio = chromeFloor,
                    )
                    checkOpaqueHaloPair(
                        failures = failures,
                        label = "$tag lockAccent",
                        fg = chevronColors.lockAccent,
                        halo = chevronColors.lockHalo,
                        minRatio = chromeFloor,
                    )

                    val knobColors = resolveStargateJoystickKnobColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        isPressed = isPressed,
                        isRunDetent = isRunDetent,
                        highContrast = highContrast,
                    )
                    if ((highContrast || isPressed || isRunDetent || look.hudOverlaySurfaceAlpha >= 1f) &&
                        knobColors.fill.alpha < 1f
                    ) {
                        failures += "$tag knob fill must be opaque (alpha=${knobColors.fill.alpha})"
                    }
                    checkOpaqueHaloPair(
                        failures = failures,
                        label = "$tag knob rim",
                        fg = knobColors.rim,
                        halo = knobColors.rimHalo,
                        minRatio = chromeFloor,
                    )
                    checkOpaqueHaloPair(
                        failures = failures,
                        label = "$tag knob chevronAccent",
                        fg = knobColors.chevronAccent,
                        halo = knobColors.chevronHalo,
                        minRatio = chromeFloor,
                    )

                    val joystickColors = resolveJoystickContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        isPressed = isPressed,
                        isRunDetent = isRunDetent,
                        look = look,
                        highContrast = highContrast,
                    )
                    checkOpaqueHaloPair(
                        failures = failures,
                        label = "$tag joystick outerBorder",
                        fg = joystickColors.outerBorder,
                        halo = joystickColors.outerHalo,
                        minRatio = chromeFloor,
                    )
                    checkOpaqueHaloPair(
                        failures = failures,
                        label = "$tag joystick runGuideRing",
                        fg = joystickColors.runGuideRing,
                        halo = joystickColors.guideHalo,
                        minRatio = chromeFloor,
                    )
                }
            }
        }

        assertTrue(
            "Stargate radial HUD chrome failed contrast floors across 64 palettes (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    private fun checkOpaqueHaloPair(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        halo: Color,
        minRatio: Double,
    ) {
        if (halo.alpha < 1f) {
            failures += "$label: halo must be opaque (alpha=${halo.alpha})"
            return
        }
        if (fg.alpha < 1f) {
            failures += "$label: foreground must be opaque (alpha=${fg.alpha})"
            return
        }
        val pairRatio = ColorContrast.contrastRatio(fg, halo)
        if (pairRatio < minRatio) {
            failures += "$label: pair ${"%.2f".format(Locale.ROOT, pairRatio)}:1 < ${"%.1f".format(Locale.ROOT, minRatio)}:1"
        }
        // Dual-layer visibility check over both pure black and pure white 3D viewport backdrops:
        // at least one of the opaque stroke or opaque halo must stand out clearly against each extreme.
        for ((backdropName, backdrop) in listOf("black" to Color.Black, "white" to Color.White)) {
            val bestRatio = maxOf(
                ColorContrast.contrastRatio(fg, backdrop),
                ColorContrast.contrastRatio(halo, backdrop),
            )
            if (bestRatio < minRatio) {
                failures += "$label over $backdropName: max(fg,halo) ${"%.2f".format(Locale.ROOT, bestRatio)}:1 < ${"%.1f".format(Locale.ROOT, minRatio)}:1"
            }
        }
    }
}
