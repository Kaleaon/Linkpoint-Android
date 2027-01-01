package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.FrutigerAeroAccessibilityPolicy
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VirtualTouchJoystickContractTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        val files = if (file.name == "WorldScreen.kt") {
            listOf(file, File(file.parentFile, "WorldMovementPadOverlay.kt"))
        } else {
            listOf(file)
        }
        return files.joinToString("\n") { it.readText() }
    }

    @Test
    fun runRingRadiusMatchesExactPhysicalRunDetentBoundary() {
        val maxRadiusPx = 100f
        val ringRadius = VirtualJoystickMath.runRingRadiusPx(maxRadiusPx)
        assertEquals(maxRadiusPx * VirtualJoystickMath.DEFAULT_RUN_THRESHOLD, ringRadius, 1e-5f)

        // Just inside the drawn run ring -> walking, not running.
        val (justInside, _) = VirtualJoystickMath.resolve(
            dxPx = 0f,
            dyPx = -(ringRadius - 0.5f),
            maxRadiusPx = maxRadiusPx,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertEquals(1, justInside.forwardDir)
        assertFalse("Knob inside drawn run ring must not trigger runDetent", justInside.runDetent)

        // Right on the drawn run ring -> triggers runDetent.
        val (onRing, _) = VirtualJoystickMath.resolve(
            dxPx = 0f,
            dyPx = -ringRadius,
            maxRadiusPx = maxRadiusPx,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertEquals(1, onRing.forwardDir)
        assertTrue("Knob reaching drawn run ring must trigger runDetent", onRing.runDetent)
    }

    @Test
    fun joystickHoldsDynamicInputsViaRememberUpdatedStateAndResetsInFinally() {
        val joystick = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/VirtualTouchJoystick.kt")

        assertTrue("Must hold horizontalMode via rememberUpdatedState", joystick.contains("rememberUpdatedState(horizontalMode)"))
        assertTrue("Must hold maxRadiusPx via rememberUpdatedState", joystick.contains("rememberUpdatedState(maxRadiusPx)"))
        assertTrue("Must hold onStateChanged via rememberUpdatedState", joystick.contains("rememberUpdatedState(onStateChanged)"))
        assertTrue(
            "Must key pointerInput on effectiveInputEnabled so focus/enable drops cancel drags while mode/density changes do not",
            joystick.contains(".pointerInput(effectiveInputEnabled)"),
        )
        assertTrue("Must reset state inside finally block on gesture cancellation", joystick.contains("} finally {") && joystick.contains("currentOnStateChanged(TouchJoystickState.NEUTRAL)"))
        assertTrue("Must align runRingRadius to maxRadiusPx via runRingRadiusPx", joystick.contains("VirtualJoystickMath.runRingRadiusPx(maxRadiusPx)"))
    }

    @Test
    fun movementStyleToggleSitsInNonOverlappingTopStartSlotAboveMovementPad() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        val padSection = world.substringAfter("Accessible >= 48dp Movement Pad").substringBefore("internal fun shouldTriggerTapStepPulse(")

        assertTrue(
            "Movement pad container must be a Column aligned via WorldHudSlotLayout bottomSlots",
            padSection.contains("Column(") &&
                padSection.contains("horizontalAlignment = bottomSlots.movementPadHorizontalAlignment") &&
                padSection.contains(".align(bottomSlots.movementPadAlignment)"),
        )
        assertTrue("Movement pad spacing must use LocalLinkpointLayout token", padSection.contains("LocalLinkpointLayout.current") && padSection.contains("layout.spacingUnit"))
        assertFalse("world_movement_style_toggle must not overlay joystick at Alignment.TopEnd", padSection.contains("Alignment.TopEnd"))

        val toggleIdx = padSection.indexOf("world_movement_style_toggle")
        val joystickIdx = padSection.indexOf("VirtualTouchJoystick(")
        assertTrue("world_movement_style_toggle must be placed above VirtualTouchJoystick in the Column", toggleIdx >= 0 && joystickIdx > toggleIdx)
        assertTrue("world_movement_style_toggle must preserve 48dp minimum touch target", padSection.contains("defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)"))
    }

    @Test
    fun gestureExclusionRectCoversJoystickBoundsWhenEnabledAndIsZeroWhenDisabledOrEmpty() {
        val enabledRect = resolveJoystickGestureExclusionRect(
            inputEnabled = true,
            size = IntSize(width = 272, height = 272),
        )
        assertEquals(Rect(0f, 0f, 272f, 272f), enabledRect)

        assertEquals(
            Rect.Zero,
            resolveJoystickGestureExclusionRect(
                inputEnabled = false,
                size = IntSize(width = 272, height = 272),
            ),
        )
        assertEquals(
            Rect.Zero,
            resolveJoystickGestureExclusionRect(
                inputEnabled = true,
                size = IntSize.Zero,
            ),
        )
    }

    @Test
    fun captureShapeUsesChamferedButtonShapeOnlyUnderCyberpunkAndCircleForSiblings() {
        val palette = Palettes.ALL.first()

        val cyberpunkLook = LookResolver.resolve(
            LayoutPacks.CYBERPUNK,
            buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK),
            buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK),
        )
        assertEquals(
            "Cyberpunk joystick capture shape must match chamfered look.buttonShape",
            cyberpunkLook.buttonShape,
            resolveJoystickCaptureShape(cyberpunkLook),
        )

        val terminalLook = LookResolver.resolve(
            LayoutPacks.TERMINAL,
            buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL),
            buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL),
        )
        assertEquals(
            "Terminal joystick capture shape must match look.buttonShape",
            terminalLook.buttonShape,
            resolveJoystickCaptureShape(terminalLook),
        )
        assertNotEquals(
            "Terminal joystick capture shape must not fall back to CircleShape",
            CircleShape,
            resolveJoystickCaptureShape(terminalLook),
        )

        val ruleRailLook = LookResolver.resolve(
            LayoutPacks.RULE_RAIL,
            buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL),
            buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL),
        )
        assertEquals(
            "Art Deco (RULE_RAIL) joystick capture shape must match look.buttonShape",
            ruleRailLook.buttonShape,
            resolveJoystickCaptureShape(ruleRailLook),
        )
        assertNotEquals(
            "Art Deco (RULE_RAIL) joystick capture shape must not fall back to CircleShape",
            CircleShape,
            resolveJoystickCaptureShape(ruleRailLook),
        )

        for (siblingPack in listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.PIP_BOY,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.POLISHED,
        )) {
            val siblingLook = LookResolver.resolve(
                siblingPack,
                buildLinkpointColorScheme(palette, siblingPack),
                buildLinkpointExtraColors(palette, siblingPack),
            )
            assertEquals(
                "${siblingPack.key} joystick capture shape must remain CircleShape",
                CircleShape,
                resolveJoystickCaptureShape(siblingLook),
            )
        }
    }

    @Test
    fun macAquaJoystickResolvesOpaqueReducedEffectsAndWcagChromeContrastAcrossAllPalettes() {
        val aquaPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
        }
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", aquaPacks.isNotEmpty())
        val failures = mutableListOf<String>()

        for (pack in aquaPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)

                for (glassEnabled in listOf(true, false)) {
                    for ((stateName, isPressed, isRunDetent) in listOf(
                        Triple("idle", false, false),
                        Triple("pressed", true, false),
                        Triple("runDetent", true, true),
                    )) {
                        val tag = "${pack.key}/${palette.key}/$stateName(glass=$glassEnabled)"
                        val colors = resolveJoystickContrastColors(
                            colorScheme = cs,
                            extra = extra,
                            isPressed = isPressed,
                            isRunDetent = isRunDetent,
                            opaqueBaseFill = !glassEnabled,
                            look = look,
                            recessed = false,
                        )
                        if (!glassEnabled && colors.baseFill.alpha != 1f) {
                            failures += "$tag: expected opaque baseFill alpha 1.0f, got ${colors.baseFill.alpha}"
                        }
                        val haloRatio = ColorContrast.contrastRatio(colors.outerBorder, colors.outerHalo)
                        if (haloRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag: outerBorder/outerHalo=${"%.2f".format(haloRatio)}:1 < 3.0:1"
                        }
                        val rawKnobBase = when {
                            isRunDetent -> cs.tertiaryContainer
                            isPressed -> cs.primaryContainer
                            !glassEnabled -> cs.surfaceContainerHigh.copy(alpha = 1f)
                            else -> cs.surfaceContainerHigh.copy(alpha = JOYSTICK_IDLE_KNOB_FILL_ALPHA)
                        }
                        val preferredDot = when {
                            isRunDetent -> cs.tertiary
                            isPressed -> cs.primary
                            else -> cs.onSurfaceVariant
                        }
                        val knobGel = resolveMacAquaGelStyle(
                            containerColor = rawKnobBase,
                            primary = if (isRunDetent) cs.tertiary else cs.primary,
                            scrim = cs.scrim,
                            specularHighlight = extra.specularHighlight,
                            foreground = preferredDot,
                            minContrastRatio = ColorContrast.WCAG_AA_CHROME,
                            pressed = isPressed || isRunDetent,
                        )
                        val dotBaseRatio = ColorContrast.contrastRatio(colors.knobCenterDot, knobGel.base.copy(alpha = 1f))
                        if (dotBaseRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag: knobCenterDot/base=${"%.2f".format(dotBaseRatio)}:1 < 3.0:1"
                        }
                        if (glassEnabled) {
                            val dotPeakRatio = ColorContrast.contrastRatio(colors.knobCenterDot, knobGel.specularPeakSurface)
                            if (dotPeakRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                                failures += "$tag: knobCenterDot/peak=${"%.2f".format(dotPeakRatio)}:1 < 3.0:1"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua joystick contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frostedJoystickIdleKnobAndRecessedBaseResolveOpaqueWhenGlassDisabled() {
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED
        }
        assertTrue("Expected at least one FROSTED layout pack", frostedPacks.isNotEmpty())

        val joystickSource = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/VirtualTouchJoystick.kt")
        assertTrue(
            "VirtualTouchJoystick idle knob opaqueFallback must include SurfaceTreatment.FROSTED and SurfaceTreatment.GLOSS",
            joystickSource.contains(
                "opaqueFallback = (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.GLOSS || isAquaPorcelain) && !glassEnabled",
            ),
        )

        val failures = mutableListOf<String>()
        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val tag = "${pack.key}/${palette.key}"

                val idleKnobGlassOff = resolveJoystickIdleKnobFillColor(
                    colorScheme = cs,
                    look = look,
                    opaqueFallback = true,
                )
                if (idleKnobGlassOff.alpha != 1f) {
                    failures += "$tag: idle knob with glassEnabled=false expected alpha 1.0f, got ${idleKnobGlassOff.alpha}"
                }

                val idleKnobGlassOn = resolveJoystickIdleKnobFillColor(
                    colorScheme = cs,
                    look = look,
                    opaqueFallback = false,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && kotlin.math.abs(idleKnobGlassOn.alpha - JOYSTICK_IDLE_KNOB_FILL_ALPHA) > 0.01f) {
                    failures += "$tag: idle knob with glassEnabled=true expected alpha ~$JOYSTICK_IDLE_KNOB_FILL_ALPHA, got ${idleKnobGlassOn.alpha}"
                }

                val recessedGlassOff = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    isPressed = false,
                    isRunDetent = false,
                    opaqueBaseFill = true,
                    look = look,
                    recessed = true,
                    glassEnabled = false,
                )
                if (recessedGlassOff.baseFill.alpha != 1f) {
                    failures += "$tag: recessed baseFill with glassEnabled=false expected alpha 1.0f, got ${recessedGlassOff.baseFill.alpha}"
                }

                val recessedGlassOn = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    isPressed = false,
                    isRunDetent = false,
                    opaqueBaseFill = false,
                    look = look,
                    recessed = true,
                    glassEnabled = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && recessedGlassOn.baseFill.alpha >= 1f) {
                    failures += "$tag: recessed baseFill with glassEnabled=true should stay translucent, got ${recessedGlassOn.baseFill.alpha}"
                }
            }
        }

        assertTrue(
            "Frosted joystick opaque fallback failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun pipBoyJoystickKnobFillsAndHalosRespectStandardAndHighContrastAcrossCanonicalPalettes() {
        val pipBoyKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val failures = mutableListOf<String>()

        for (key in pipBoyKeys) {
            val palette = requireNotNull(Palettes.byKey(key)) { "Missing canonical palette $key" }
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, extra, highContrast = highContrast)
                val floor = ColorContrast.chromeFloor(highContrast)

                for ((stateName, isPressed, isRunDetent) in listOf(
                    Triple("idle", false, false),
                    Triple("pressed", true, false),
                    Triple("runDetent", true, true),
                )) {
                    val tag = "$key/$stateName(hc=$highContrast)"
                    val colors = resolveJoystickContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        isPressed = isPressed,
                        isRunDetent = isRunDetent,
                        look = look,
                        highContrast = highContrast,
                    )
                    val outerRatio = ColorContrast.contrastRatio(colors.outerBorder, colors.outerHalo)
                    if (outerRatio < floor) {
                        failures += "$tag: outerBorder/outerHalo=$outerRatio < $floor"
                    }
                    val guideRatio = ColorContrast.contrastRatio(colors.runGuideRing, colors.guideHalo)
                    if (guideRatio < floor) {
                        failures += "$tag: runGuideRing/guideHalo=$guideRatio < $floor"
                    }
                    val tickRatio = ColorContrast.contrastRatio(colors.directionTick, colors.tickHalo)
                    if (tickRatio < floor) {
                        failures += "$tag: directionTick/tickHalo=$tickRatio < $floor"
                    }

                    val knobFill = resolvePipBoyJoystickKnobFillColor(
                        colorScheme = cs,
                        look = look,
                        isPressed = isPressed,
                        isRunDetent = isRunDetent,
                        highContrast = highContrast,
                    )
                    if (highContrast || look.hudOverlaySurfaceAlpha >= 1f) {
                        if (knobFill.alpha != 1f) {
                            failures += "$tag: expected opaque knobFill alpha 1.0f, got ${knobFill.alpha}"
                        }
                    } else if (kotlin.math.abs(knobFill.alpha - PIP_BOY_JOYSTICK_IDLE_KNOB_FILL_ALPHA) > 0.01f) {
                        failures += "$tag: expected standard knobFill alpha $PIP_BOY_JOYSTICK_IDLE_KNOB_FILL_ALPHA, got ${knobFill.alpha}"
                    }

                    val knobAccent = when {
                        isRunDetent -> cs.tertiary
                        isPressed -> cs.primary
                        else -> colors.directionTick
                    }
                    val knobHalo = resolvePipBoyJoystickKnobHaloColor(
                        knobAccentColor = knobAccent,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val knobHaloRatio = ColorContrast.contrastRatio(knobAccent, knobHalo)
                    if (knobHaloRatio < floor) {
                        failures += "$tag: knobAccent/knobHalo=$knobHaloRatio < $floor"
                    }
                }
            }
        }

        assertTrue(
            "Pip-Boy joystick contrast contract failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun joystickBaseStrokeWidthScalesWithControlBorderWidthInHighContrastForCyberpunkAndStargate() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            val stdScheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, pack)
            val stdLook = LookResolver.resolve(pack, stdScheme, stdExtra, highContrast = false)
            val stdStroke = resolveVirtualJoystickBaseStrokeWidth(stdLook)
            assertEquals("${pack.key} standard joystick base stroke must match controlBorderWidth", 1.dp, stdStroke)

            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
            val hcStroke = resolveVirtualJoystickBaseStrokeWidth(hcLook)
            assertEquals("${pack.key} High Contrast joystick base stroke must match controlBorderWidth", 2.dp, hcStroke)
            assertTrue("${pack.key} HC outer wireframe idle stroke must exceed 2.dp", hcStroke * 1.6f > 2.dp)
            assertTrue("${pack.key} HC outer wireframe run detent stroke must exceed 2.dp", hcStroke * 2.2f > 2.dp)
            assertTrue("${pack.key} HC run detent guide ring stroke must exceed 2.dp", hcStroke * 1.25f > 2.dp)
        }
    }

    @Test
    fun frutigerAeroJoystickMeetsAaAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val pack = LayoutPacks.FRUTIGER_AERO
        val eps = 0.01
        val failures = mutableListOf<String>()

        fun check(tag: String, label: String, fg: Color, bg: Color, floor: Double) {
            val ratio = ColorContrast.contrastRatio(fg, bg)
            if (ratio + eps < floor) {
                failures += "$tag $label: ${"%.2f".format(ratio)}:1 < ${"%.2f".format(floor)}:1"
            }
        }

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val glossColors = resolveFrutigerAeroGlossColors(cs, extra)

                for (glassEnabled in listOf(true, false)) {
                    val policy = FrutigerAeroAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                    val expectedAllowGloss = !highContrast && glassEnabled
                    if (policy.allowOrbGloss != expectedAllowGloss) {
                        failures += "${palette.key}(hc=$highContrast,glass=$glassEnabled): expected allowOrbGloss=$expectedAllowGloss, got ${policy.allowOrbGloss}"
                    }
                    val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                    if (policy.chromeFloor != expectedFloor) {
                        failures += "${palette.key}(hc=$highContrast,glass=$glassEnabled): expected chromeFloor=$expectedFloor, got ${policy.chromeFloor}"
                    }

                    for ((stateName, isPressed, isRunDetent) in listOf(
                        Triple("idle", false, false),
                        Triple("drag", true, false),
                        Triple("runDetent", true, true),
                    )) {
                        val tag = "${palette.key}/$stateName(hc=$highContrast,glass=$glassEnabled)"
                        val colors = resolveJoystickContrastColors(
                            colorScheme = cs,
                            extra = extra,
                            isPressed = isPressed,
                            isRunDetent = isRunDetent,
                            opaqueBaseFill = policy.forceOpaqueContainer,
                            look = look,
                            recessed = false,
                            glassEnabled = glassEnabled,
                        )
                        val idleKnobFill = resolveJoystickIdleKnobFillColor(
                            colorScheme = cs,
                            look = look,
                            opaqueFallback = look.surfaceTreatment == SurfaceTreatment.GLOSS && !glassEnabled,
                        )
                        if (policy.forceOpaqueContainer) {
                            if (colors.baseFill.alpha != 1f) {
                                failures += "$tag: expected opaque baseFill alpha 1.0f, got ${colors.baseFill.alpha}"
                            }
                            if (idleKnobFill.alpha != 1f) {
                                failures += "$tag: expected opaque idleKnobFill alpha 1.0f, got ${idleKnobFill.alpha}"
                            }
                        }
                        val knobFill = when {
                            isRunDetent -> cs.tertiaryContainer
                            isPressed -> cs.primaryContainer
                            else -> idleKnobFill
                        }
                        val knobFillOpaque = knobFill.copy(alpha = 1f)
                        val discFillOpaque = colors.baseFill.copy(alpha = 1f)

                        check(tag, "knobBorderColor/knobFill", colors.knobBorderColor, knobFillOpaque, policy.chromeFloor)
                        check(tag, "knobBorderColor/discFill", colors.knobBorderColor, discFillOpaque, policy.chromeFloor)
                        check(tag, "knobCenterDot/knobFill", colors.knobCenterDot, knobFillOpaque, policy.chromeFloor)
                        if (policy.allowOrbGloss) {
                            val glossedKnob = ColorContrast.aeroGlossCompositedSurface(knobFillOpaque, glossColors.highlight)
                            check(tag, "knobCenterDot/glossedKnob", colors.knobCenterDot, glossedKnob, policy.chromeFloor)
                        }
                        check(tag, "outerBorder/outerHalo", colors.outerBorder, colors.outerHalo, policy.chromeFloor)
                        check(tag, "runGuideRing/guideHalo", colors.runGuideRing, colors.guideHalo, policy.chromeFloor)
                        check(tag, "directionTick/tickHalo", colors.directionTick, colors.tickHalo, policy.chromeFloor)
                    }
                }
            }
        }

        assertTrue(
            "Frutiger Aero joystick 64-palette contrast failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frutigerAeroSoundRadarSuppressesOrbGlossInHighContrastAndMeetsChromeFloorAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val pack = LayoutPacks.FRUTIGER_AERO
        val eps = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val radarColors = resolveSoundRadarContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    reducedMotion = false,
                    highContrast = highContrast,
                )
                val haloOpaque = radarColors.aeroTickHalo.copy(alpha = 1f)

                for (glassEnabled in listOf(true, false)) {
                    val policy = FrutigerAeroAccessibilityPolicy.from(look, glassEnabled = glassEnabled, highContrast = highContrast)
                    val tag = "${palette.key}(hc=$highContrast,glass=$glassEnabled)"
                    val expectGloss = !highContrast && glassEnabled
                    if (shouldDrawSoundRadarAeroOrbGloss(pack.navChrome, policy) != expectGloss) {
                        failures += "$tag: expected shouldDrawSoundRadarAeroOrbGloss=$expectGloss"
                    }
                    val ringBase = resolveSoundRadarAeroRingBase(cs, look, policy)
                    if (policy.forceOpaqueContainer && ringBase.alpha != 1f) {
                        failures += "$tag: expected opaque aeroRingBase alpha 1.0f, got ${ringBase.alpha}"
                    }
                    if (highContrast && radarColors.aeroSideTick.alpha != 1f) {
                        failures += "$tag: expected opaque aeroSideTick in high contrast, got ${radarColors.aeroSideTick.alpha}"
                    }
                    for ((label, fg) in listOf(
                        "aeroRingRim" to radarColors.aeroRingRim,
                        "aeroFrontTick" to radarColors.aeroFrontTick,
                        "aeroSideTick" to radarColors.aeroSideTick,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fg, haloOpaque)
                        if (ratio + eps < policy.chromeFloor) {
                            failures += "$tag $label/halo: ${"%.2f".format(ratio)}:1 < ${"%.2f".format(policy.chromeFloor)}:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Frutiger Aero SoundRadar 64-palette contrast failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
