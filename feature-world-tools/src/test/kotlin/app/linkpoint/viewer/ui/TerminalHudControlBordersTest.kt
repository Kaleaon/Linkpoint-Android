package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM contract tests verifying Terminal primary wireframe borders for inline GFX readout
 * tiles ([resolveWorldInlineGfxReadoutTileColors]) and idle thumbstick knobs
 * ([resolveJoystickContrastColors]) while preserving disabled exemptions, semantic active states,
 * non-Terminal neutrality, and WCAG contrast floors.
 */
class TerminalHudControlBordersTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun inlineGfxReadoutTileUsesPrimaryAccentWhenIdleInTerminalAndExemptsDisabledState() {
        val ink = Palettes.byKey("ink")
        val termCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, termCs, highContrast = false)
        val termLook = LookResolver.resolve(LayoutPacks.TERMINAL, termCs, termExtra, highContrast = false)
        val termStateTokens = ThemedControlStateTokens.resolve(
            look = termLook,
            colorScheme = termCs,
            trackFill = termExtra.trackFill,
            highContrast = false,
            isLight = termExtra.isLight,
            specularHighlight = termExtra.specularHighlight,
            glassEnabled = true,
        )

        val idleTerminal = resolveWorldInlineGfxReadoutTileColors(
            look = termLook,
            colorScheme = termCs,
            stateTokens = termStateTokens,
            enabled = true,
            highlighted = false,
        )
        assertEquals(termCs.primary, idleTerminal.accentColor)
        assertNotEquals(termCs.outlineVariant, idleTerminal.accentColor)

        val disabledTerminal = resolveWorldInlineGfxReadoutTileColors(
            look = termLook,
            colorScheme = termCs,
            stateTokens = termStateTokens,
            enabled = false,
            highlighted = false,
        )
        assertEquals(termStateTokens.hudDisabledBorderColor, disabledTerminal.accentColor)
        assertEquals(termStateTokens.hudDisabledBorderColor, disabledTerminal.borderColorOverride)

        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.BRUTALIST)) {
            val cs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(ink, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val stateTokens = ThemedControlStateTokens.resolve(
                look = look,
                colorScheme = cs,
                trackFill = extra.trackFill,
                highContrast = false,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                glassEnabled = true,
            )
            val idleTile = resolveWorldInlineGfxReadoutTileColors(
                look = look,
                colorScheme = cs,
                stateTokens = stateTokens,
                enabled = true,
                highlighted = false,
            )
            assertEquals("${pack.key} idle GFX tile must keep outlineVariant", cs.outlineVariant, idleTile.accentColor)
        }
    }

    @Test
    fun joystickIdleKnobUsesPrimaryBorderInTerminalPreservesSemanticStatesAndMeetsContrastFloors() {
        val ink = Palettes.byKey("ink")
        val termCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, termCs, highContrast = false)
        val termLook = LookResolver.resolve(LayoutPacks.TERMINAL, termCs, termExtra, highContrast = false)

        val idleColors = resolveJoystickContrastColors(
            colorScheme = termCs,
            extra = termExtra,
            isPressed = false,
            isRunDetent = false,
            look = termLook,
        )
        val pressedColors = resolveJoystickContrastColors(
            colorScheme = termCs,
            extra = termExtra,
            isPressed = true,
            isRunDetent = false,
            look = termLook,
        )
        val runDetentColors = resolveJoystickContrastColors(
            colorScheme = termCs,
            extra = termExtra,
            isPressed = true,
            isRunDetent = true,
            look = termLook,
        )
        val idleKnobFill = resolveJoystickIdleKnobFillColor(
            colorScheme = termCs,
            look = termLook,
            opaqueFallback = false,
        )
        val expectedIdlePrimary = ColorContrast.ensureMinContrastAgainstAll(
            fg = termCs.primary,
            backgrounds = listOf(idleKnobFill.copy(alpha = 1f), idleColors.baseFill.copy(alpha = 1f)),
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
        assertEquals(expectedIdlePrimary, idleColors.knobBorderColor)
        assertNotEquals(termCs.outline, idleColors.knobBorderColor)
        if (termCs.tertiary != termCs.primary) {
            assertNotEquals(pressedColors.knobBorderColor, runDetentColors.knobBorderColor)
        }

        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.BRUTALIST)) {
            val cs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(ink, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val nonTermIdle = resolveJoystickContrastColors(
                colorScheme = cs,
                extra = extra,
                isPressed = false,
                isRunDetent = false,
                look = look,
            )
            val nonTermKnobFill = resolveJoystickIdleKnobFillColor(
                colorScheme = cs,
                look = look,
                opaqueFallback = false,
            )
            val expectedOutline = ColorContrast.ensureMinContrastAgainstAll(
                fg = cs.outline,
                backgrounds = listOf(nonTermKnobFill.copy(alpha = 1f), nonTermIdle.baseFill.copy(alpha = 1f)),
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals("${pack.key} idle joystick knob must keep outline border", expectedOutline, nonTermIdle.knobBorderColor)
        }

        assertEquals(64, Palettes.ALL.size)
        val epsilon = 0.01
        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)
                val floor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                val colors = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    isPressed = false,
                    isRunDetent = false,
                    look = look,
                )
                val knobFill = resolveJoystickIdleKnobFillColor(
                    colorScheme = cs,
                    look = look,
                    opaqueFallback = false,
                ).copy(alpha = 1f)
                val discFill = colors.baseFill.copy(alpha = 1f)
                val knobRatio = ColorContrast.contrastRatio(colors.knobBorderColor, knobFill)
                val discRatio = ColorContrast.contrastRatio(colors.knobBorderColor, discFill)
                if (knobRatio < floor - epsilon) {
                    failures += "${palette.key}/hc=$highContrast knobBorder vs knobFill ${"%.2f".format(knobRatio)}:1 < $floor"
                }
                if (discRatio < floor - epsilon) {
                    failures += "${palette.key}/hc=$highContrast knobBorder vs discFill ${"%.2f".format(discRatio)}:1 < $floor"
                }
            }
        }
        assertTrue(
            "Terminal joystick knob border contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
