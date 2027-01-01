package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TerminalBorderSpecResolutionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun extractBorderColors(layoutInfo: LayoutInfo): List<Color> {
        val out = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(layoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            out += current
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.invoke(current) as? List<*>
            children?.filterIsInstance<LayoutInfo>()?.let(queue::addAll)
        }
        return out.flatMap { info ->
            info.getModifierInfo().mapNotNull { modInfo ->
                val modifier = modInfo.modifier
                if (!modifier.javaClass.name.contains("BorderModifier")) return@mapNotNull null
                val brushField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
                    .firstOrNull() ?: return@mapNotNull null
                brushField.isAccessible = true
                (brushField.get(modifier) as? SolidColor)?.value
            }
        }
    }

    @Test
    fun resolveThemedBorderSpecUsesTerminalPrimaryInsteadOfOutlineVariant() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra)

        val spec = resolveThemedBorderSpec(look)
        assertEquals(Color(0xFF6CFF9A), spec.color)
        assertNotEquals(cs.outlineVariant, spec.color)
        assertTrue(spec.width >= look.controlBorderWidth)
    }

    @Test
    fun resolveThemedBorderSpecAndStrokeNormalizeNeutralOutlinesAcrossAll64Palettes() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)

        for (pack in terminalPacks) {
            for (highContrast in listOf(false, true)) {
                for (palette in Palettes.ALL) {
                    val tag = "${pack.key}/${palette.key}[hc=$highContrast]"
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val expectedControlBorder = look.resolveInteractiveBorderColor(look.controlBorder)

                    for ((label, neutralInput) in listOf("outline" to cs.outline, "outlineVariant" to cs.outlineVariant)) {
                        val spec = resolveThemedBorderSpec(look = look, color = neutralInput, width = 0.5.dp)
                        assertEquals("$tag spec $label color", expectedControlBorder, spec.color)
                        assertEquals("$tag spec $label width", look.controlBorderWidth, spec.width)

                        val optOutSpec = resolveThemedBorderSpec(
                            look = look,
                            color = neutralInput,
                            normalizeNeutralOutline = false,
                        )
                        assertEquals(
                            "$tag spec $label opt-out",
                            look.resolveInteractiveBorderColor(neutralInput, normalizeNeutralOutline = false),
                            optOutSpec.color,
                        )

                        val stroke = resolveThemedBorderStroke(
                            look = look,
                            border = BorderStroke(0.5.dp, neutralInput),
                        )
                        assertNotNull("$tag stroke $label must be non-null", stroke)
                        assertEquals("$tag stroke $label width", look.controlBorderWidth, stroke!!.width)
                        assertEquals("$tag stroke $label color", expectedControlBorder, (stroke.brush as SolidColor).value)

                        val optOutStroke = resolveThemedBorderStroke(
                            look = look,
                            border = BorderStroke(1.dp, neutralInput),
                            normalizeNeutralOutline = false,
                        )
                        assertNotNull("$tag optOutStroke $label must be non-null", optOutStroke)
                        assertEquals(
                            "$tag optOutStroke $label color",
                            look.resolveInteractiveBorderColor(neutralInput, normalizeNeutralOutline = false),
                            (optOutStroke!!.brush as SolidColor).value,
                        )
                    }

                    // Semantic borders are preserved in both spec and stroke helpers
                    for ((semanticLabel, semanticColor) in listOf(
                        "error" to cs.error,
                        "tertiary" to cs.tertiary,
                        "secondary" to cs.secondary,
                        "warn" to extra.warn,
                        "ok" to extra.ok,
                    )) {
                        val aliasesOutline = semanticColor == cs.outline ||
                            semanticColor == cs.outlineVariant ||
                            semanticColor.copy(alpha = 1f) == cs.outline.copy(alpha = 1f) ||
                            semanticColor.copy(alpha = 1f) == cs.outlineVariant.copy(alpha = 1f)
                        if (!aliasesOutline) {
                            val expectedSemantic = look.resolveInteractiveBorderColor(semanticColor, normalizeNeutralOutline = false)
                            assertEquals(
                                "$tag spec semantic $semanticLabel",
                                expectedSemantic,
                                resolveThemedBorderSpec(look = look, color = semanticColor).color,
                            )
                            val semanticStroke = resolveThemedBorderStroke(look = look, border = BorderStroke(1.dp, semanticColor))
                            assertEquals(
                                "$tag stroke semantic $semanticLabel",
                                expectedSemantic,
                                (semanticStroke!!.brush as SolidColor).value,
                            )
                        }
                    }

                    // Disabled / contrast-exempt and transparent borders are never remapped
                    assertEquals(
                        "$tag spec enforceContrast=false",
                        cs.outlineVariant.copy(alpha = 1f),
                        resolveThemedBorderSpec(look = look, color = cs.outlineVariant, enforceContrast = false).color,
                    )
                    assertEquals(
                        "$tag stroke enforceContrast=false",
                        cs.outlineVariant,
                        (resolveThemedBorderStroke(look = look, border = BorderStroke(1.dp, cs.outlineVariant), enforceContrast = false)!!.brush as SolidColor).value,
                    )
                    assertEquals(
                        "$tag spec transparent",
                        Color.Transparent,
                        resolveThemedBorderSpec(look = look, color = Color.Transparent).color,
                    )
                }
            }
        }
    }

    @Test
    fun nonTerminalPacksKeepNeutralOutlinesAndSuppressionPolicies() {
        val ink = Palettes.byKey("ink")
        val nonTerminalPacks = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.DEFAULT,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.RETRO_OS,
        )
        for (pack in nonTerminalPacks) {
            val cs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(ink, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, ink.effects, highContrast = false)
            assertNotEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)

            val defaultSpec = resolveThemedBorderSpec(look = look, color = cs.outlineVariant)
            val optOutSpec = resolveThemedBorderSpec(look = look, color = cs.outlineVariant, normalizeNeutralOutline = false)
            assertEquals("${pack.key} spec outlineVariant unchanged", optOutSpec.color, defaultSpec.color)

            val stroke = resolveThemedBorderStroke(look = look, border = BorderStroke(1.dp, cs.outlineVariant))
            if (pack == LayoutPacks.RETRO_OS || pack == LayoutPacks.M3_EXPRESSIVE) {
                assertEquals("${pack.key} suppressed border width", 0.dp, defaultSpec.width)
                assertNull("${pack.key} suppressed border stroke", stroke)
            } else {
                assertNotNull("${pack.key} border stroke present", stroke)
                assertEquals(
                    "${pack.key} stroke outlineVariant unchanged",
                    look.resolveInteractiveBorderColor(cs.outlineVariant, normalizeNeutralOutline = false),
                    (stroke!!.brush as SolidColor).value,
                )
            }
        }
    }

    @Test
    fun themedBorderAndOutlinedButtonRenderTerminalPrimaryBorder() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(palette = ink, layout = LayoutPacks.TERMINAL) {
                val look = LocalLinkpointLook.current
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .themedBorder()
                        .testTag("terminal_default_border_box"),
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .themedBorder(color = cs.outlineVariant)
                        .testTag("terminal_explicit_outline_variant_box"),
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .themedBorder(color = cs.outlineVariant, normalizeNeutralOutline = false)
                        .testTag("terminal_opt_out_outline_variant_box"),
                )
                ThemedSurface(
                    borderColor = cs.outlineVariant,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("terminal_surface_outline_variant"),
                ) {
                    Text("Tile")
                }
                ThemedClickableSurface(
                    onClick = {},
                    border = look.borderStroke(cs.outlineVariant),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("terminal_clickable_outline_variant"),
                ) {
                    Text("Click")
                }
                ThemedButton(
                    onClick = {},
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.testTag("terminal_outlined_button"),
                ) {
                    Text("Action")
                }
            }
        }
        composeRule.waitForIdle()

        val boxBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_default_border_box").fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Expected Terminal primary border on default themedBorder box, got $boxBorders", cs.primary in boxBorders)
        assertFalse("Expected no outlineVariant border on default themedBorder box, got $boxBorders", cs.outlineVariant in boxBorders)

        val explicitOutlineBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_explicit_outline_variant_box").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Expected Terminal primary border when outlineVariant is passed to themedBorder, got $explicitOutlineBorders",
            cs.primary in explicitOutlineBorders,
        )

        val optOutOutlineBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_opt_out_outline_variant_box").fetchSemanticsNode().layoutInfo,
        )
        assertFalse(
            "Expected opt-out themedBorder not to collapse to primary, got $optOutOutlineBorders",
            cs.primary in optOutOutlineBorders,
        )

        val surfaceBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_surface_outline_variant").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Expected Terminal primary border on ThemedSurface(borderColor = cs.outlineVariant), got $surfaceBorders",
            cs.primary in surfaceBorders,
        )

        val clickableBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_clickable_outline_variant").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Expected Terminal primary border on ThemedClickableSurface(border = look.borderStroke(cs.outlineVariant)), got $clickableBorders",
            cs.primary in clickableBorders,
        )

        val buttonBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_outlined_button").fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Expected Terminal primary border on enabled OUTLINED button, got $buttonBorders", cs.primary in buttonBorders)
        assertFalse("Expected no outlineVariant border on enabled OUTLINED button, got $buttonBorders", cs.outlineVariant in buttonBorders)
    }
}
