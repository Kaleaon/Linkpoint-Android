package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ThemedAccordionAndBannerRuleAwarePaddingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun resolveLookBundle(
        packKey: String,
        highContrast: Boolean = false,
    ) = LayoutPacks.byKey(packKey).let { pack ->
        val palette = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
        val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
        val look = LookResolver.resolve(
            layout = pack,
            colorScheme = cs,
            extra = extra,
            highContrast = highContrast,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
        )
        Triple(cs, extra, look)
    }

    @Test
    fun accordionHeaderHorizontalPaddingUsesRuleAwareInsetsAcrossPacksAndContrastModes() {
        for (highContrast in listOf(false, true)) {
            for (packKey in listOf(LayoutPacks.SWISS.key, LayoutPacks.RULE_RAIL.key)) {
                val (cs, _, look) = resolveLookBundle(packKey, highContrast = highContrast)
                val defaultPad = look.densityTokens.screenPadding
                assertEquals(
                    "$packKey (hc=$highContrast) transparent accordion header must use 2.dp horizontal padding",
                    2.dp,
                    resolveThemedAccordionHeaderHorizontalPadding(
                        look = look,
                        colorScheme = cs,
                        isDanger = false,
                        highContrast = highContrast,
                        defaultHorizontalPadding = defaultPad,
                    ),
                )
                assertEquals(
                    "$packKey (hc=$highContrast) danger accordion header must preserve defaultHorizontalPadding",
                    defaultPad,
                    resolveThemedAccordionHeaderHorizontalPadding(
                        look = look,
                        colorScheme = cs,
                        isDanger = true,
                        highContrast = highContrast,
                        defaultHorizontalPadding = defaultPad,
                    ),
                )
            }

            val (pressCs, _, pressLook) = resolveLookBundle(LayoutPacks.PRESS.key, highContrast = highContrast)
            val pressDefault = pressLook.densityTokens.screenPadding
            assertEquals(
                "PRESS (hc=$highContrast) transparent accordion header must align flush at 0.dp",
                0.dp,
                resolveThemedAccordionHeaderHorizontalPadding(
                    look = pressLook,
                    colorScheme = pressCs,
                    isDanger = false,
                    highContrast = highContrast,
                    defaultHorizontalPadding = pressDefault,
                ),
            )
            assertEquals(
                "PRESS (hc=$highContrast) danger accordion header must preserve defaultHorizontalPadding",
                pressDefault,
                resolveThemedAccordionHeaderHorizontalPadding(
                    look = pressLook,
                    colorScheme = pressCs,
                    isDanger = true,
                    highContrast = highContrast,
                    defaultHorizontalPadding = pressDefault,
                ),
            )

            for (packKey in listOf(
                LayoutPacks.DEFAULT.key,
                LayoutPacks.POLISHED.key,
                LayoutPacks.LIQUID_GLASS.key,
                LayoutPacks.FRUTIGER_AERO.key,
            )) {
                val (cs, _, look) = resolveLookBundle(packKey, highContrast = highContrast)
                val defaultPad = look.densityTokens.screenPadding
                for (isDanger in listOf(false, true)) {
                    assertEquals(
                        "$packKey (hc=$highContrast, danger=$isDanger) accordion header must preserve defaultHorizontalPadding",
                        defaultPad,
                        resolveThemedAccordionHeaderHorizontalPadding(
                            look = look,
                            colorScheme = cs,
                            isDanger = isDanger,
                            highContrast = highContrast,
                            defaultHorizontalPadding = defaultPad,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun inlineStatusBannerHorizontalPaddingUsesRuleAwareInsetsAcrossTonesAndPacks() {
        val transparentRuleTones = listOf(
            StatusBadgeTone.WARNING,
            StatusBadgeTone.POSITIVE,
            StatusBadgeTone.NEUTRAL,
        )
        val tintedRuleTones = listOf(
            StatusBadgeTone.ERROR,
            StatusBadgeTone.PRIMARY,
        )

        for (highContrast in listOf(false, true)) {
            for (packKey in listOf(LayoutPacks.SWISS.key, LayoutPacks.RULE_RAIL.key)) {
                val (cs, lp, look) = resolveLookBundle(packKey, highContrast = highContrast)
                for (tone in transparentRuleTones) {
                    val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = lp,
                    )
                    assertEquals(
                        "$packKey (hc=$highContrast, tone=$tone) transparent ruled banner must use 2.dp horizontal padding",
                        2.dp,
                        resolveThemedInlineStatusBannerHorizontalPadding(
                            look = look,
                            colorScheme = cs,
                            surfaceStyle = surfaceStyle,
                        ),
                    )
                }
                for (tone in tintedRuleTones) {
                    val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = lp,
                    )
                    assertEquals(
                        "$packKey (hc=$highContrast, tone=$tone) tinted banner must preserve screenPadding",
                        look.densityTokens.screenPadding,
                        resolveThemedInlineStatusBannerHorizontalPadding(
                            look = look,
                            colorScheme = cs,
                            surfaceStyle = surfaceStyle,
                        ),
                    )
                }
            }

            val (pressCs, pressLp, pressLook) = resolveLookBundle(LayoutPacks.PRESS.key, highContrast = highContrast)
            for (tone in transparentRuleTones) {
                val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                    tone = tone,
                    look = pressLook,
                    colorScheme = pressCs,
                    linkpointColors = pressLp,
                )
                assertEquals(
                    "PRESS (hc=$highContrast, tone=$tone) transparent banner must align flush at 0.dp",
                    0.dp,
                    resolveThemedInlineStatusBannerHorizontalPadding(
                        look = pressLook,
                        colorScheme = pressCs,
                        surfaceStyle = surfaceStyle,
                    ),
                )
            }
            for (tone in tintedRuleTones) {
                val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                    tone = tone,
                    look = pressLook,
                    colorScheme = pressCs,
                    linkpointColors = pressLp,
                )
                assertEquals(
                    "PRESS (hc=$highContrast, tone=$tone) tinted banner must preserve screenPadding",
                    pressLook.densityTokens.screenPadding,
                    resolveThemedInlineStatusBannerHorizontalPadding(
                        look = pressLook,
                        colorScheme = pressCs,
                        surfaceStyle = surfaceStyle,
                    ),
                )
            }

            for (packKey in listOf(
                LayoutPacks.DEFAULT.key,
                LayoutPacks.POLISHED.key,
                LayoutPacks.LIQUID_GLASS.key,
                LayoutPacks.FRUTIGER_AERO.key,
            )) {
                val (cs, lp, look) = resolveLookBundle(packKey, highContrast = highContrast)
                for (tone in StatusBadgeTone.entries) {
                    val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = lp,
                    )
                    assertEquals(
                        "$packKey (hc=$highContrast, tone=$tone) boxed banner must preserve screenPadding",
                        look.densityTokens.screenPadding,
                        resolveThemedInlineStatusBannerHorizontalPadding(
                            look = look,
                            colorScheme = cs,
                            surfaceStyle = surfaceStyle,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun accordionBodyStartIndentAndFlatContainerHelpersMatchCardStyleContract() {
        for (packKey in listOf(LayoutPacks.SWISS.key, LayoutPacks.RULE_RAIL.key)) {
            val (_, _, look) = resolveLookBundle(packKey)
            val boxedPadding = PaddingValues(look.densityTokens.cardPadding)
            val resolvedBodyPadding = resolveThemedAccordionBodyContentPadding(look, boxedPadding)

            assertEquals(0.dp, resolveThemedAccordionBodyStartPadding(look))
            assertTrue(usesFlatThemedAccordionBody(look))
            assertEquals(2.dp, resolvedBodyPadding.calculateLeftPadding(LayoutDirection.Ltr))
            assertEquals(2.dp, resolvedBodyPadding.calculateRightPadding(LayoutDirection.Ltr))
            assertEquals(look.densityTokens.compactSpacing, resolvedBodyPadding.calculateTopPadding())
            assertEquals(look.densityTokens.compactSpacing, resolvedBodyPadding.calculateBottomPadding())
        }

        val (_, _, pressLook) = resolveLookBundle(LayoutPacks.PRESS.key)
        val pressBoxed = PaddingValues(pressLook.densityTokens.cardPadding)
        val pressBodyPadding = resolveThemedAccordionBodyContentPadding(pressLook, pressBoxed)
        assertEquals(0.dp, resolveThemedAccordionBodyStartPadding(pressLook))
        assertTrue(usesFlatThemedAccordionBody(pressLook))
        assertEquals(0.dp, pressBodyPadding.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, pressBodyPadding.calculateRightPadding(LayoutDirection.Ltr))

        for (packKey in listOf(
            LayoutPacks.DEFAULT.key,
            LayoutPacks.POLISHED.key,
            LayoutPacks.LIQUID_GLASS.key,
            LayoutPacks.FRUTIGER_AERO.key,
        )) {
            val (_, _, look) = resolveLookBundle(packKey)
            val boxedPadding = PaddingValues(look.densityTokens.cardPadding)
            assertEquals(
                "$packKey boxed accordion must keep compactSpacing start indent",
                look.densityTokens.compactSpacing,
                resolveThemedAccordionBodyStartPadding(look),
            )
            assertFalse(
                "$packKey boxed accordion must keep card body container",
                usesFlatThemedAccordionBody(look),
            )
            assertEquals(
                boxedPadding,
                resolveThemedAccordionBodyContentPadding(look, boxedPadding),
            )
        }
    }
}
