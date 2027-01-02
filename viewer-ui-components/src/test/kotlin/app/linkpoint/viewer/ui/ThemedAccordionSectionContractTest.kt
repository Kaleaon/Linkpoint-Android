package app.linkpoint.viewer.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderBorderColor
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderShape
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Contract tests for [ThemedAccordionSection] verifying [ResolvedLook.rawBorderColor],
 * Terminal primary wireframe borders, uppercase headers, `1.2.sp` tracking, natural-case
 * TalkBack `contentDescription`, `M3_EXPRESSIVE` borderless tonal headers, and `isDanger`
 * error borders across canonical layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedAccordionSectionContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolvedLookExposesRawBorderColorAndMatchesAccordionHeaderSurfacePolicy() {
        val palette = Palettes.ALL.first { !it.light }

        // Terminal: rawBorderColor resolves to primary and accordion inherits 1dp primary wireframe border.
        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, terminalCs)
        val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)
        assertEquals(
            "Terminal rawBorderColor must resolve to primary",
            terminalCs.primary,
            terminalLook.rawBorderColor,
        )
        val expectedTerminalBorderColor = ColorContrast.ensureMinContrast(
            terminalLook.rawBorderColor,
            terminalLook.cardContrastSurface,
            terminalLook.chromeFloor,
        )
        val (_, terminalPolicy) = resolveThemedSurfacePolicy(
            look = terminalLook,
            colorScheme = terminalCs,
            glassEnabled = true,
            role = ThemedSurfaceRole.CARD,
            shape = resolveThemedAccordionHeaderShape(terminalLook, terminalLook.tileShape),
            containerColor = resolveThemedAccordionHeaderSurfaceContainerColor(
                look = terminalLook,
                colorScheme = terminalCs,
                isDanger = false,
            ),
            borderColor = resolveThemedAccordionHeaderBorderColor(
                isDanger = false,
                colorScheme = terminalCs,
            ),
        )
        val terminalBorder = terminalPolicy.surfaceBorder
        assertNotNull("Terminal accordion header must render a wireframe border", terminalBorder)
        assertEquals("Terminal accordion header border width must be 1.dp", 1.dp, terminalBorder?.width)
        assertEquals(
            "Terminal accordion header border color must match primary wireframe token",
            expectedTerminalBorderColor,
            (terminalBorder?.brush as? SolidColor)?.value,
        )

        // Chamfer packs also resolve rawBorderColor to primary and keep matching card borders.
        val chamferPack = LayoutPacks.ALL.first { it.look.card == CardStyle.CHAMFER }
        val chamferCs = buildLinkpointColorScheme(palette, chamferPack)
        val chamferExtra = buildLinkpointExtraColors(palette, chamferPack, chamferCs)
        val chamferLook = LookResolver.resolve(chamferPack, chamferCs, chamferExtra)
        assertEquals(
            "${chamferPack.key} rawBorderColor must resolve to primary",
            chamferCs.primary,
            chamferLook.rawBorderColor,
        )
        assertNotNull("${chamferPack.key} must retain its chamfer card border", chamferLook.cardBorder)

        // M3 Expressive (CardStyle.TONAL): rawBorderColor is outlineVariant and non-danger header stays borderless.
        val m3Cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE, m3Cs)
        val m3Look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3Cs, m3Extra)
        assertEquals(
            "M3 Expressive rawBorderColor must resolve to outlineVariant",
            m3Cs.outlineVariant,
            m3Look.rawBorderColor,
        )
        assertNull("M3 Expressive cardBorder must be null in standard contrast", m3Look.cardBorder)
        val (_, m3NormalPolicy) = resolveThemedSurfacePolicy(
            look = m3Look,
            colorScheme = m3Cs,
            glassEnabled = true,
            role = ThemedSurfaceRole.CARD,
            shape = resolveThemedAccordionHeaderShape(m3Look, m3Look.tileShape),
            containerColor = resolveThemedAccordionHeaderSurfaceContainerColor(
                look = m3Look,
                colorScheme = m3Cs,
                isDanger = false,
            ),
            borderColor = resolveThemedAccordionHeaderBorderColor(
                isDanger = false,
                colorScheme = m3Cs,
            ),
        )
        assertNull("M3 Expressive non-danger accordion header must stay borderless", m3NormalPolicy.surfaceBorder)

        // Danger headers request cs.error across Terminal, M3 Expressive, and mixed-case packs.
        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.POLISHED)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)
            assertEquals(
                "${pack.key} danger header must request cs.error borderColor",
                cs.error,
                resolveThemedAccordionHeaderBorderColor(isDanger = true, colorScheme = cs),
            )
            val dangerContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                look = look,
                colorScheme = cs,
                isDanger = true,
            )
            val (_, dangerPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.CARD,
                shape = resolveThemedAccordionHeaderShape(look, look.tileShape),
                containerColor = dangerContainer,
                borderColor = resolveThemedAccordionHeaderBorderColor(
                    isDanger = true,
                    colorScheme = cs,
                ),
            )
            if (look.look.card == CardStyle.TONAL) {
                assertNull(
                    "${pack.key} tonal danger header stays borderless in standard contrast",
                    dangerPolicy.surfaceBorder,
                )
            } else if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                assertEquals(
                    "${pack.key} frosted danger header container must be pre-composited opaque",
                    1f,
                    dangerContainer.alpha,
                    0.0001f,
                )
                assertTrue(
                    "${pack.key} frosted danger header must activate shader backdrop",
                    dangerPolicy.useShaderBackdrop,
                )
                assertNull(
                    "${pack.key} frosted danger header must route border to rim instead of flat surfaceBorder",
                    dangerPolicy.surfaceBorder,
                )
                assertEquals(
                    "${pack.key} frosted danger header must route cs.error into frostedRimBorderColor",
                    cs.error,
                    dangerPolicy.frostedRimBorderColor,
                )
            } else {
                assertNotNull("${pack.key} danger header must draw an error border", dangerPolicy.surfaceBorder)
                val expectedDangerColor = ColorContrast.ensureMinContrast(
                    cs.error,
                    if (dangerContainer.alpha < 1f) {
                        ColorContrast.compositeOver(dangerContainer, cs.surfaceContainerHigh)
                    } else {
                        dangerContainer
                    },
                    look.chromeFloor,
                )
                assertEquals(
                    "${pack.key} danger border color must match contrast-checked error color",
                    expectedDangerColor,
                    (dangerPolicy.surfaceBorder?.brush as? SolidColor)?.value,
                )
            }
        }
    }

    @Test
    fun terminalAccordionRendersUppercaseTitleTrackingAndNaturalCaseTalkBackLabel() {
        val sampleTitle = "Format & Resolution"
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.TERMINAL,
            ) {
                ThemedAccordionSection(
                    title = sampleTitle,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    modifier = Modifier.testTag("terminal_accordion_header"),
                ) {
                    Text(
                        text = "Terminal Body",
                        modifier = Modifier.testTag("terminal_accordion_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithText(sampleTitle.uppercase(), useUnmergedTree = true)
        val _ = titleNode.assertIsDisplayed()

        val titleConfig = titleNode.fetchSemanticsNode().config
        assertEquals(
            "Uppercased Terminal title must expose natural-case TalkBack contentDescription",
            listOf(sampleTitle),
            titleConfig.getOrNull(SemanticsProperties.ContentDescription),
        )

        val layoutResults = mutableListOf<TextLayoutResult>()
        val _ = titleConfig[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layoutResults)
        assertEquals("Expected single TextLayoutResult", 1, layoutResults.size)
        assertEquals(
            "Terminal accordion title must apply 1.2.sp headerLetterSpacing",
            1.2f.sp,
            layoutResults.single().layoutInput.style.letterSpacing,
        )

        val header = composeRule.onNodeWithTag("terminal_accordion_header")
        val _ = header
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("terminal_accordion_body").assertDoesNotExist()

        val _ = header.performClick()
        composeRule.waitForIdle()

        val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        val _ = composeRule.onNodeWithTag("terminal_accordion_body").assertIsDisplayed()
    }

    @Test
    fun m3ExpressiveAndMixedCasePacksPreserveNaturalCaseTitlesAndExpandableSemantics() {
        val sampleTitle = "Composition Guides"
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.POLISHED)
        var activePack by mutableStateOf(packs.first())
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
            ) {
                ThemedAccordionSection(
                    title = sampleTitle,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    modifier = Modifier.testTag("mixed_case_accordion_header"),
                ) {
                    Text(
                        text = "Mixed Case Body",
                        modifier = Modifier.testTag("mixed_case_accordion_body"),
                    )
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                expanded = false
            }
            composeRule.waitForIdle()

            assertTrue("${pack.key} must be mixed-case (uppercaseHeaders = false)", !pack.uppercaseHeaders)

            val titleNode = composeRule.onNodeWithText(sampleTitle, useUnmergedTree = true)
            val _ = titleNode.assertIsDisplayed()
            val titleConfig = titleNode.fetchSemanticsNode().config
            assertNull(
                "${pack.key} unchanged natural-case title must not override contentDescription",
                titleConfig.getOrNull(SemanticsProperties.ContentDescription),
            )

            val layoutResults = mutableListOf<TextLayoutResult>()
            val _ = titleConfig[SemanticsActions.GetTextLayoutResult]
                .action
                ?.invoke(layoutResults)
            assertEquals("Expected single TextLayoutResult for ${pack.key}", 1, layoutResults.size)
            assertEquals(
                "${pack.key} accordion title must apply pack headerLetterSpacing",
                pack.headerLetterSpacing.sp,
                layoutResults.single().layoutInput.style.letterSpacing,
            )

            val header = composeRule.onNodeWithTag("mixed_case_accordion_header")
            val _ = header
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))

            val _ = header.performClick()
            composeRule.waitForIdle()

            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
            val _ = composeRule.onNodeWithTag("mixed_case_accordion_body").assertIsDisplayed()
        }
    }
}
