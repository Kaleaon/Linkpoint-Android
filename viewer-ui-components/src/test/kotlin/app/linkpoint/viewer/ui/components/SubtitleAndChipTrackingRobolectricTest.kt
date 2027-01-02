package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Unit and Compose Robolectric tests verifying centralized subtitle typography in
 * [panelChromeStyle] and centralized chip label letter spacing in [ThemedHairlineChipTab] and
 * [ThemedChip] across Art Deco, Brutalist, LCARS, Editorial, and standard layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SubtitleAndChipTrackingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun panelChromeStyleResolvesSubtitleTypographyAcrossPacks() {
        val palette = Palettes.ALL.first()
        val defaultTypography = Typography()

        val artDecoCs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
        val artDecoExtra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, artDecoCs)
        val artDecoPanel = panelChromeStyle(
            pack = LayoutPacks.RULE_RAIL,
            accentColor = artDecoCs.primary,
            colorScheme = artDecoCs,
            typography = defaultTypography,
            extra = artDecoExtra,
        )
        val artDecoHeader = LookResolver.resolveScreenHeaderStyle(
            layout = LayoutPacks.RULE_RAIL,
            colorScheme = artDecoCs,
            typography = defaultTypography,
            extra = artDecoExtra,
        )
        assertEquals(0.16.em, artDecoPanel.subtitleStyle.letterSpacing)
        assertEquals(artDecoHeader.subtitleStyle, artDecoPanel.subtitleStyle)
        assertEquals("REGION TOOLS", artDecoPanel.formatSubtitle("Region Tools"))

        val pressTypography = LayoutPacks.typographyFor(LayoutPacks.PRESS)
        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS, pressCs)
        val pressPanel = panelChromeStyle(
            pack = LayoutPacks.PRESS,
            accentColor = pressCs.primary,
            colorScheme = pressCs,
            typography = pressTypography,
            extra = pressExtra,
        )
        assertEquals(
            LayoutPacks.editorialMastheadSubtitleStyle(LayoutPacks.PRESS, pressTypography),
            pressPanel.subtitleStyle,
        )

        val lcarsCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val lcarsExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, lcarsCs)
        val lcarsResolved = LookResolver.resolve(
            layout = LayoutPacks.LCARS,
            colorScheme = lcarsCs,
            extra = lcarsExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
        )
        val lcarsPanel = panelChromeStyle(
            pack = LayoutPacks.LCARS,
            accentColor = lcarsCs.primary,
            colorScheme = lcarsCs,
            typography = defaultTypography,
            extra = lcarsExtra,
            resolvedLook = lcarsResolved,
        )
        assertEquals(lcarsResolved.lcars.headerTitleLetterSpacing, lcarsPanel.subtitleStyle.letterSpacing)

        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.POLISHED, LayoutPacks.M3_EXPRESSIVE)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = defaultTypography,
                extra = extra,
            )
            assertEquals(
                "Expected default labelSmall subtitle style for ${pack.key}",
                defaultTypography.labelSmall,
                style.subtitleStyle,
            )
        }
    }

    @Test
    fun themedHairlineChipTabAppliesResolvedChipLabelLetterSpacingAcrossPacks() {
        val capturedSpacingByPack = mutableMapOf<String, TextUnit>()
        val packs = listOf(
            LayoutPacks.RULE_RAIL,
            LayoutPacks.BRUTALIST,
            LayoutPacks.LCARS,
            LayoutPacks.PRESS,
            LayoutPacks.POLISHED,
        )

        composeRule.setContent {
            Column {
                for (pack in packs) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = pack,
                    ) {
                        val look = LocalLinkpointLook.current
                        val tokens = resolveHairlineChipTabTokens(
                            selected = true,
                            enabled = true,
                            look = look,
                            colorScheme = MaterialTheme.colorScheme,
                        )
                        val interactionSource = remember { MutableInteractionSource() }
                        ThemedHairlineChipTab(
                            onClick = {},
                            label = {
                                capturedSpacingByPack[pack.key] = LocalTextStyle.current.letterSpacing
                                Text(text = pack.key)
                            },
                            modifier = Modifier.testTag("hairline_${pack.key}"),
                            selected = true,
                            enabled = true,
                            playInteractionSound = false,
                            leadingIcon = null,
                            interactionSource = interactionSource,
                            tokens = tokens,
                            minTouchTarget = 48.dp,
                            horizontalPadding = 12.dp,
                            verticalPadding = 8.dp,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(0.9.sp, capturedSpacingByPack[LayoutPacks.RULE_RAIL.key])
        assertEquals(LayoutPacks.BRUTALIST.headerLetterSpacing.em, capturedSpacingByPack[LayoutPacks.BRUTALIST.key])
        assertEquals(0.9.sp, capturedSpacingByPack[LayoutPacks.LCARS.key])
        assertEquals(0.sp, capturedSpacingByPack[LayoutPacks.PRESS.key])
        assertEquals(0.sp, capturedSpacingByPack[LayoutPacks.POLISHED.key])
    }

    @Test
    fun themedChipStringOverloadAppliesTrackingToArtDecoFramedChipsAndPreservesTouchTargets() {
        var standardDefaultLabelLargeSpacing: TextUnit = TextUnit.Unspecified
        var editorialDefaultLabelLargeSpacing: TextUnit = TextUnit.Unspecified

        composeRule.setContent {
            Column {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    ThemedChip(
                        label = "Filter Items",
                        onClick = {},
                        selected = true,
                        modifier = Modifier.testTag("art_deco_filter_chip"),
                    )
                    ThemedChip(
                        label = "Quick Action",
                        onClick = {},
                        role = Role.Button,
                        modifier = Modifier.testTag("art_deco_assist_chip"),
                    )
                    ThemedChip(
                        label = "Overview",
                        onClick = {},
                        selected = true,
                        role = Role.Tab,
                        modifier = Modifier.testTag("art_deco_hairline_tab"),
                    )
                }
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.LCARS,
                ) {
                    ThemedChip(
                        label = "Sensors",
                        onClick = {},
                        selected = true,
                        modifier = Modifier.testTag("lcars_filter_chip"),
                    )
                }
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PRESS,
                ) {
                    editorialDefaultLabelLargeSpacing = MaterialTheme.typography.labelLarge.letterSpacing
                    ThemedChip(
                        label = "Editorial",
                        onClick = {},
                        selected = true,
                        modifier = Modifier.testTag("editorial_filter_chip"),
                    )
                }
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.POLISHED,
                ) {
                    standardDefaultLabelLargeSpacing = MaterialTheme.typography.labelLarge.letterSpacing
                    ThemedChip(
                        label = "Standard",
                        onClick = {},
                        selected = true,
                        modifier = Modifier.testTag("standard_filter_chip"),
                    )
                }
            }
        }

        val artDecoFilterLayout = composeRule.onNodeWithText("FILTER ITEMS", useUnmergedTree = true).firstTextLayoutResult()
        assertEquals(0.9.sp, artDecoFilterLayout.layoutInput.style.letterSpacing)
        assertEquals(1, artDecoFilterLayout.layoutInput.maxLines)
        assertEquals(TextOverflow.Ellipsis, artDecoFilterLayout.layoutInput.overflow)
        composeRule.onNodeWithTag("art_deco_filter_chip").assertTouchTargetHeightAtLeast(48.dp)

        val artDecoAssistLayout = composeRule.onNodeWithText("QUICK ACTION", useUnmergedTree = true).firstTextLayoutResult()
        assertEquals(0.9.sp, artDecoAssistLayout.layoutInput.style.letterSpacing)
        assertEquals(1, artDecoAssistLayout.layoutInput.maxLines)
        assertEquals(TextOverflow.Ellipsis, artDecoAssistLayout.layoutInput.overflow)
        composeRule.onNodeWithTag("art_deco_assist_chip").assertTouchTargetHeightAtLeast(48.dp)

        val artDecoTabLayout = composeRule.onNodeWithText("OVERVIEW", useUnmergedTree = true).firstTextLayoutResult()
        assertEquals(0.9.sp, artDecoTabLayout.layoutInput.style.letterSpacing)
        composeRule.onNodeWithTag("art_deco_hairline_tab").assertTouchTargetHeightAtLeast(48.dp)

        val lcarsFilterLayout = composeRule.onNodeWithText("SENSORS", useUnmergedTree = true).firstTextLayoutResult()
        assertEquals(0.9.sp, lcarsFilterLayout.layoutInput.style.letterSpacing)

        val editorialFilterLayout = composeRule.onNodeWithText("Editorial", useUnmergedTree = true).firstTextLayoutResult()
        assertEquals(editorialDefaultLabelLargeSpacing, editorialFilterLayout.layoutInput.style.letterSpacing)

        val standardFilterLayout = composeRule.onNodeWithText("Standard", useUnmergedTree = true).firstTextLayoutResult()
        assertEquals(standardDefaultLabelLargeSpacing, standardFilterLayout.layoutInput.style.letterSpacing)
    }

    private fun SemanticsNodeInteraction.assertTouchTargetHeightAtLeast(minHeight: Dp) {
        val touchHeightDp = with(composeRule.density) {
            fetchSemanticsNode().touchBoundsInRoot.height.toDp()
        }
        assertTrue(
            "Expected touch target height >= $minHeight, but was $touchHeightDp",
            touchHeightDp >= minHeight - 0.5.dp,
        )
    }

    private fun SemanticsNodeInteraction.firstTextLayoutResult(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertTrue("Expected GetTextLayoutResult semantics action on text node", action != null)
        val invoked = action?.action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action to populate TextLayoutResult", invoked && results.isNotEmpty())
        return results.first()
    }
}
