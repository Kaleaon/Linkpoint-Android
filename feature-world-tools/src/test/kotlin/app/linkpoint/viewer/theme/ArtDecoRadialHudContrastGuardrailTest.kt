package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.resolveArtDecoJoystickKnobColors
import app.linkpoint.viewer.ui.components.resolveArtDecoRadialHudColors
import app.linkpoint.viewer.ui.resolveJoystickCaptureShape
import app.linkpoint.viewer.ui.resolveRadialPieSliceFocusRingShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.2 AA (`>= 3.0:1`) and High Contrast (`>= 4.5:1`)
 * contrast guardrail for Art Deco (`NavChrome.LEFT_RAIL`) radial HUD brass chrome across
 * `WorldRadialWheelChrome`, `VirtualTouchJoystick`, `WorldCenterReticleVisual`, and
 * `StylusHoverReticleOverlay`, plus reduced-motion / high-contrast gradient degradation invariants.
 */
class ArtDecoRadialHudContrastGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun artDecoResolvesSteppedPerimeterDiamondReticleAndSharpFocusShapes() {
        val expectedProfile = RadialHudChromeProfile(
            perimeterStyle = RadialHudPerimeterStyle.ART_DECO_STEPPED,
            sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.BUTTON_SHAPE,
            centerReticleStyle = RadialHudCenterReticleStyle.ART_DECO_DIAMOND,
            tightSliceLabelTracking = false,
            useOctagonGeometry = false,
        )
        assertEquals(expectedProfile, resolveRadialHudChromeProfile(NavChrome.LEFT_RAIL))

        val palette = Palettes.ALL.first()
        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL, highContrast = highContrast)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, cs, highContrast = highContrast)
            val look = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra, highContrast = highContrast)

            assertEquals(expectedProfile, look.radialHudChrome)
            assertFalse(look.radialHudChrome.useOctagonGeometry)
            assertFalse(look.radialHudChrome.tightSliceLabelTracking)
            assertEquals(look.buttonShape, resolveJoystickCaptureShape(look))
            assertEquals(look.buttonShape, resolveRadialPieSliceFocusRingShape(look))
        }
    }

    @Test
    fun reducedMotionAndHighContrastDisableMetallicGradients() {
        val layout = LayoutPacks.RULE_RAIL
        val palette = Palettes.ALL.first { candidate ->
            val candidateCs = buildLinkpointColorScheme(candidate, layout, highContrast = false)
            buildLinkpointExtraColors(candidate, layout, candidateCs, highContrast = false).metallic?.enabled == true
        }
        val cs = buildLinkpointColorScheme(palette, layout, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = false)

        val reducedMotionColors = resolveArtDecoRadialHudColors(
            metallic = extra.metallic,
            primary = cs.primary,
            secondary = cs.secondary,
            tertiary = cs.tertiary,
            reticleHalo = extra.reticleHalo,
            alternateHalo = cs.onSurface,
            reducedMotion = true,
            highContrast = false,
        )
        assertFalse(
            "Reduced motion must disable Art Deco metallic gradients",
            reducedMotionColors.metallicStyle.useGradient,
        )

        val hcCs = buildLinkpointColorScheme(palette, layout, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, layout, hcCs, highContrast = true)
        val highContrastColors = resolveArtDecoRadialHudColors(
            metallic = hcExtra.metallic,
            primary = hcCs.primary,
            secondary = hcCs.secondary,
            tertiary = hcCs.tertiary,
            reticleHalo = hcExtra.reticleHalo,
            alternateHalo = hcCs.onSurface,
            reducedMotion = false,
            highContrast = true,
        )
        assertFalse(
            "High contrast must disable Art Deco metallic gradients",
            highContrastColors.metallicStyle.useGradient,
        )
    }

    @Test
    fun allArtDecoRadialAndReticleColorsMeetContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val modeLabel = if (highContrast) "HC" else "STD"
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val look = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (reducedMotion in listOf(false, true)) {
                    val motionLabel = if (reducedMotion) "RM" else "STD_M"
                    for ((stateName, isPressed, isRunDetent) in listOf(
                        Triple("idle", false, false),
                        Triple("pressed", true, false),
                        Triple("runDetent", true, true),
                    )) {
                        val tag = "${palette.key}[$modeLabel/$motionLabel/$stateName]"

                        val hudColors = resolveArtDecoRadialHudColors(
                            metallic = extra.metallic,
                            primary = cs.primary,
                            secondary = cs.secondary,
                            tertiary = cs.tertiary,
                            reticleHalo = extra.reticleHalo,
                            alternateHalo = cs.onSurface,
                            isRunDetent = isRunDetent,
                            reducedMotion = reducedMotion,
                            highContrast = highContrast,
                        )
                        if ((reducedMotion || highContrast) && hudColors.metallicStyle.useGradient) {
                            failures += "$tag metallicStyle.useGradient must be false when reducedMotion or highContrast"
                        }
                        checkOpaqueHaloPair(failures, "$tag outerRule", hudColors.outerRule, hudColors.halo, chromeFloor)
                        checkOpaqueHaloPair(failures, "$tag innerRule", hudColors.innerRule, hudColors.halo, chromeFloor)
                        checkOpaqueHaloPair(failures, "$tag cardinalDiamond", hudColors.cardinalDiamond, hudColors.halo, chromeFloor)
                        checkOpaqueHaloPair(failures, "$tag diagonalTick", hudColors.diagonalTick, hudColors.halo, chromeFloor)

                        val knobColors = resolveArtDecoJoystickKnobColors(
                            colorScheme = cs,
                            extra = extra,
                            look = look,
                            isPressed = isPressed,
                            isRunDetent = isRunDetent,
                            reducedMotion = reducedMotion,
                            highContrast = highContrast,
                        )
                        if (knobColors.fill.alpha < 1f) {
                            failures += "$tag knob fill must be opaque (alpha=${knobColors.fill.alpha})"
                        }
                        checkOpaqueHaloPair(failures, "$tag knob outerRim", knobColors.outerRim, knobColors.rimHalo, chromeFloor)
                        checkOpaqueHaloPair(failures, "$tag knob innerRim", knobColors.innerRim, knobColors.rimHalo, chromeFloor)
                        checkOpaqueHaloPair(failures, "$tag knob diamondAccent", knobColors.diamondAccent, knobColors.diamondHalo, chromeFloor)
                    }

                    // Also verify StylusHoverReticleOverlay HUD-target tertiary override
                    val hudTargetColors = resolveArtDecoRadialHudColors(
                        metallic = extra.metallic,
                        primary = cs.primary,
                        secondary = cs.secondary,
                        tertiary = cs.tertiary,
                        reticleHalo = extra.reticleHalo,
                        alternateHalo = cs.onSurface,
                        accentOverride = cs.tertiary,
                        reducedMotion = reducedMotion,
                        highContrast = highContrast,
                    )
                    val targetTag = "${palette.key}[$modeLabel/$motionLabel/hudTarget]"
                    checkOpaqueHaloPair(failures, "$targetTag outerRule", hudTargetColors.outerRule, hudTargetColors.halo, chromeFloor)
                    checkOpaqueHaloPair(failures, "$targetTag innerRule", hudTargetColors.innerRule, hudTargetColors.halo, chromeFloor)
                    checkOpaqueHaloPair(failures, "$targetTag cardinalDiamond", hudTargetColors.cardinalDiamond, hudTargetColors.halo, chromeFloor)
                }
            }
        }

        assertTrue(
            "Art Deco radial HUD chrome failed contrast floors across 64 palettes (${failures.size}):\n" +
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
