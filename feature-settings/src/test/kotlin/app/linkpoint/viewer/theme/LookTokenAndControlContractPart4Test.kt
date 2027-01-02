package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveChamferedSliderInactiveStrokeColor
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveThemedCardContentPadding
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.shouldRouteExplicitCardBorderToRule
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.previewCardBorder
import app.linkpoint.viewer.ui.previewCardTopRuleWidth
import app.linkpoint.viewer.ui.wireframeOuterCornerRadius
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class LookTokenAndControlContractPart4Test : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun cardStyleRuleAndQuietHairlinesPaddingAndPreviewChromeMatchContract() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val explicitBorder = BorderStroke(2.dp, scheme.primary)

                // 1. ThemedSurface hairline rule contract
                val defaultCardRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = null,
                    colorScheme = scheme,
                )
                val expectedTop = if (pack.look.card == CardStyle.RULE) 1.dp else 0.dp
                val expectedBottom = if (pack.look.card == CardStyle.QUIET) 1.dp else 0.dp
                assertEquals("$tag ThemedSurface(CARD) topRuleWidth", expectedTop, defaultCardRule.topRuleWidth)
                assertEquals("$tag ThemedSurface(CARD) bottomRuleWidth", expectedBottom, defaultCardRule.bottomRuleWidth)
                if (expectedTop > 0.dp || expectedBottom > 0.dp) {
                    assertEquals("$tag ThemedSurface(CARD) default ruleColor", look.headerDividerColor, defaultCardRule.ruleColor)
                    assertMinContrast(
                        "$tag ThemedSurface(CARD) default ruleColor vs cardContrastSurface",
                        defaultCardRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // borderColor tints the hairline rule with WCAG AA chrome contrast
                val tintedSurfaceRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = scheme.error,
                    colorScheme = scheme,
                )
                if (expectedTop > 0.dp || expectedBottom > 0.dp) {
                    assertMinContrast(
                        "$tag ThemedSurface(CARD) tinted ruleColor vs cardContrastSurface",
                        tintedSurfaceRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // SolidColor explicit border routes to top/bottom rule in CardStyle.RULE and CardStyle.QUIET; opt-out and other layouts suppress rules
                val expectsRuleRouting = pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET
                assertEquals(
                    "$tag shouldRouteExplicitCardBorderToRule with allowRuleBorderRouting=true",
                    expectsRuleRouting,
                    shouldRouteExplicitCardBorderToRule(
                        look = look,
                        useDefaultBorder = true,
                        border = explicitBorder,
                        allowRuleBorderRouting = true,
                    ),
                )
                assertFalse(
                    "$tag shouldRouteExplicitCardBorderToRule with allowRuleBorderRouting=false",
                    shouldRouteExplicitCardBorderToRule(
                        look = look,
                        useDefaultBorder = true,
                        border = explicitBorder,
                        allowRuleBorderRouting = false,
                    ),
                )
                val withExplicitBorder = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = null,
                    colorScheme = scheme,
                )
                if (expectsRuleRouting) {
                    assertEquals(expectedTop, withExplicitBorder.topRuleWidth)
                    assertEquals(expectedBottom, withExplicitBorder.bottomRuleWidth)
                    assertMinContrast(
                        "$tag ThemedSurface(CARD) routed explicit border ruleColor vs cardContrastSurface",
                        withExplicitBorder.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                } else {
                    assertEquals(0.dp, withExplicitBorder.topRuleWidth)
                    assertEquals(0.dp, withExplicitBorder.bottomRuleWidth)
                }

                val withExplicitBorderOptOut = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = null,
                    colorScheme = scheme,
                    allowRuleBorderRouting = false,
                )
                assertEquals(0.dp, withExplicitBorderOptOut.topRuleWidth)
                assertEquals(0.dp, withExplicitBorderOptOut.bottomRuleWidth)

                val withoutDefaultBorder = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = false,
                    border = null,
                    borderColor = null,
                    colorScheme = scheme,
                )
                assertEquals(0.dp, withoutDefaultBorder.topRuleWidth)
                assertEquals(0.dp, withoutDefaultBorder.bottomRuleWidth)

                // 1b. borderColor routing on ThemedSurface & ThemedCard surface policies
                val isRuleCard = expectedTop > 0.dp || expectedBottom > 0.dp
                val expectedTintedStroke = look.borderStroke(scheme.error)
                val (tintedCardStyle, tintedCardSurfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val directTintedCardStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = ThemedSurfaceRole.CARD,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val tintedThemedCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val suppressesCardBorderColor = isRuleCard || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)
                if (pack.look.card == CardStyle.FLAT && !look.highContrast) {
                    // Plain surfaces retain explicit strokes. ThemedCard routes them to its accent bar.
                    assertNotNull("$tag FLAT surface keeps its tinted stroke", tintedCardStyle.border)
                    assertEquals(tintedCardStyle.border, tintedCardSurfacePolicy.surfaceBorder)
                    assertEquals(tintedCardStyle.border, directTintedCardStyle.border)
                    assertNull(tintedThemedCardPolicy.surfaceBorder)
                } else if (suppressesCardBorderColor) {
                    assertNull("$tag ThemedSurface(CARD) with borderColor must omit 4-sided style border", tintedCardStyle.border)
                    assertNull("$tag ThemedSurface(CARD) with borderColor must omit 4-sided surfaceBorder", tintedCardSurfacePolicy.surfaceBorder)
                    assertNull("$tag resolveThemedSurfaceStyle(CARD) with borderColor must omit 4-sided border", directTintedCardStyle.border)
                    assertNull("$tag ThemedCard with borderColor must omit 4-sided surfaceBorder", tintedThemedCardPolicy.surfaceBorder)
                } else {
                    assertEquals("$tag non-rule/flat ThemedSurface(CARD) must preserve borderColor stroke", expectedTintedStroke, tintedCardStyle.border)
                    assertEquals("$tag non-rule/flat ThemedSurface(CARD) must preserve surfaceBorder", expectedTintedStroke, tintedCardSurfacePolicy.surfaceBorder)
                    assertEquals("$tag non-rule/flat resolveThemedSurfaceStyle(CARD) must preserve borderColor stroke", expectedTintedStroke, directTintedCardStyle.border)
                    assertEquals("$tag non-rule/flat ThemedCard must preserve borderColor stroke", expectedTintedStroke, tintedThemedCardPolicy.surfaceBorder)
                }

                // SolidColor explicit border routes/suppresses in CardStyle.RULE, CardStyle.QUIET, and CardStyle.FLAT unless allowRuleBorderRouting = false; others preserve 4-sided border
                val (_, explicitCardSurfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val explicitThemedCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                if (pack.look.card == CardStyle.FLAT && !look.highContrast) {
                    assertEquals(explicitBorder.width, explicitCardSurfacePolicy.surfaceBorder?.width)
                    assertTrue(explicitCardSurfacePolicy.surfaceBorder?.brush is SolidColor)
                    assertNull(explicitThemedCardPolicy.surfaceBorder)
                } else if (isRuleCard || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                    assertNull("$tag ${pack.look.card} ThemedSurface(CARD) must suppress SolidColor explicit border", explicitCardSurfacePolicy.surfaceBorder)
                    assertNull("$tag ${pack.look.card} ThemedCard must suppress SolidColor explicit border", explicitThemedCardPolicy.surfaceBorder)
                } else {
                    assertEquals("$tag non-RULE/QUIET/FLAT ThemedSurface(CARD) must preserve explicit border", explicitBorder, explicitCardSurfacePolicy.surfaceBorder)
                    assertEquals("$tag non-RULE/QUIET/FLAT ThemedCard must preserve explicit border", explicitBorder, explicitThemedCardPolicy.surfaceBorder)
                }

                val (_, explicitOptOutSurfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                val explicitOptOutCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                assertEquals("$tag ThemedSurface(CARD) with allowRuleBorderRouting=false must preserve explicit border", explicitBorder, explicitOptOutSurfacePolicy.surfaceBorder)
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false must preserve explicit border", explicitBorder, explicitOptOutCardPolicy.surfaceBorder)

                val tileRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.TILE,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = null,
                    colorScheme = scheme,
                )
                assertEquals("$tag TILE topRuleWidth", expectedTop, tileRule.topRuleWidth)
                assertEquals("$tag TILE bottomRuleWidth", expectedBottom, tileRule.bottomRuleWidth)
                if (pack.look.card == CardStyle.RULE) {
                    assertEquals("$tag CardStyle.RULE tileSurface must be transparent", Color.Transparent, look.tileSurface)
                    val highContrastLook = LookResolver.resolve(pack, scheme, extra, highContrast = true)
                    assertEquals(
                        "$tag CardStyle.RULE highContrast tileSurface must be opaque surface",
                        scheme.surface.copy(alpha = 1f),
                        highContrastLook.tileSurface,
                    )
                }

                val (tileStyle, tilePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.TILE,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                if (isRuleCard || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                    assertNull("$tag ${pack.look.card} TILE must omit 4-sided borderColor stroke", tileStyle.border)
                    assertNull("$tag ${pack.look.card} TILE must omit 4-sided surfaceBorder", tilePolicy.surfaceBorder)
                } else {
                    assertEquals("$tag TILE must preserve 4-sided borderColor stroke", expectedTintedStroke, tileStyle.border)
                    assertEquals("$tag TILE must preserve 4-sided surfaceBorder", expectedTintedStroke, tilePolicy.surfaceBorder)
                }

                for (nonCardRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                    val nonCardRule = resolveThemedSurfaceRuleStyle(
                        look = look,
                        role = nonCardRole,
                        useDefaultBorder = true,
                        border = null,
                        borderColor = null,
                        colorScheme = scheme,
                    )
                    assertEquals("$tag $nonCardRole must not draw top rule", 0.dp, nonCardRule.topRuleWidth)
                    assertEquals("$tag $nonCardRole must not draw bottom rule", 0.dp, nonCardRule.bottomRuleWidth)

                    val (nonCardStyle, nonCardPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = false,
                        role = nonCardRole,
                        borderColor = scheme.error,
                        useDefaultBorder = true,
                    )
                    if ((nonCardRole != ThemedSurfaceRole.VIEWPORT_OVERLAY && pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                        assertNull("$tag ${pack.look.card} $nonCardRole must omit 4-sided borderColor stroke", nonCardStyle.border)
                        assertNull("$tag ${pack.look.card} $nonCardRole must omit 4-sided surfaceBorder", nonCardPolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag $nonCardRole must preserve 4-sided borderColor stroke", expectedTintedStroke, nonCardStyle.border)
                        val frameOwnsBorder = nonCardRole == ThemedSurfaceRole.VIEWPORT_OVERLAY &&
                            look.toolPanelChrome.frameOwnsOuterBorder &&
                            look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME
                        if (frameOwnsBorder) {
                            assertNull("$tag tactical frame must not draw a second border", nonCardPolicy.surfaceBorder)
                        } else {
                            assertEquals("$tag $nonCardRole must preserve 4-sided surfaceBorder", expectedTintedStroke, nonCardPolicy.surfaceBorder)
                        }
                    }
                }

                // 2. ThemedCard accentBarColor / borderColor tint, WCAG AA chrome contrast & suppression
                val defaultThemedCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    colorScheme = scheme,
                )
                assertEquals("$tag ThemedCard default topRuleWidth", expectedTop, defaultThemedCardRule.topRuleWidth)
                assertEquals("$tag ThemedCard default bottomRuleWidth", expectedBottom, defaultThemedCardRule.bottomRuleWidth)

                val accentedCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                )
                val borderTintedCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    colorScheme = scheme,
                    borderColor = scheme.error,
                )
                val accentOverridesBorderRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.primary,
                    colorScheme = scheme,
                    borderColor = scheme.error,
                )
                val transparentBorderCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    colorScheme = scheme,
                    borderColor = Color.Transparent,
                )
                if (isRuleCard) {
                    assertEquals("$tag ThemedCard default ruleColor", look.headerDividerColor, defaultThemedCardRule.ruleColor)
                    assertEquals("$tag ThemedCard transparent borderColor falls back to headerDividerColor", look.headerDividerColor, transparentBorderCardRule.ruleColor)
                    assertMinContrast(
                        "$tag ThemedCard accented ruleColor vs cardContrastSurface",
                        accentedCardRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    val expectedAccentedColor = ColorContrast.ensureMinContrast(
                        scheme.error,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertEquals("$tag ThemedCard accented ruleColor", expectedAccentedColor, accentedCardRule.ruleColor)
                    assertEquals("$tag ThemedCard borderColor-tinted ruleColor", expectedAccentedColor, borderTintedCardRule.ruleColor)
                    assertMinContrast(
                        "$tag ThemedCard borderColor-tinted ruleColor vs cardContrastSurface",
                        borderTintedCardRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    val expectedPrimaryTint = ColorContrast.ensureMinContrast(
                        scheme.primary,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertEquals("$tag ThemedCard accentBarColor takes precedence over borderColor", expectedPrimaryTint, accentOverridesBorderRule.ruleColor)
                } else {
                    assertEquals("$tag non-rule ThemedCard default ruleColor must be transparent", Color.Transparent, defaultThemedCardRule.ruleColor)
                    assertEquals("$tag non-rule ThemedCard accented ruleColor must be transparent", Color.Transparent, accentedCardRule.ruleColor)
                    assertEquals("$tag non-rule ThemedCard borderColor ruleColor must be transparent", Color.Transparent, borderTintedCardRule.ruleColor)
                }

                val themedCardWithExplicitBorder = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = scheme.error,
                )
                if (isRuleCard) {
                    assertEquals("$tag ${pack.look.card} ThemedCard routes SolidColor border to expected top rule", expectedTop, themedCardWithExplicitBorder.topRuleWidth)
                    assertEquals("$tag ${pack.look.card} ThemedCard routes SolidColor border to expected bottom rule", expectedBottom, themedCardWithExplicitBorder.bottomRuleWidth)
                    assertEquals(
                        "$tag ${pack.look.card} ThemedCard accentBarColor takes precedence over routed explicit border",
                        ColorContrast.ensureMinContrast(scheme.error, look.cardContrastSurface, ColorContrast.WCAG_AA_CHROME),
                        themedCardWithExplicitBorder.ruleColor,
                    )
                } else {
                    assertEquals("$tag non-RULE/QUIET ThemedCard with explicit border suppresses top rule", 0.dp, themedCardWithExplicitBorder.topRuleWidth)
                    assertEquals("$tag non-RULE/QUIET ThemedCard with explicit border suppresses bottom rule", 0.dp, themedCardWithExplicitBorder.bottomRuleWidth)
                    assertEquals("$tag non-RULE/QUIET ThemedCard with explicit border clears ruleColor", Color.Transparent, themedCardWithExplicitBorder.ruleColor)
                }

                val themedCardWithExplicitBorderOptOut = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    allowRuleBorderRouting = false,
                )
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false suppresses top rule", 0.dp, themedCardWithExplicitBorderOptOut.topRuleWidth)
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false suppresses bottom rule", 0.dp, themedCardWithExplicitBorderOptOut.bottomRuleWidth)
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false clears ruleColor", Color.Transparent, themedCardWithExplicitBorderOptOut.ruleColor)

                val themedCardWithoutDefaultBorder = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                    useDefaultBorder = false,
                    border = null,
                    borderColor = scheme.error,
                )
                assertEquals("$tag ThemedCard with useDefaultBorder=false suppresses top rule", 0.dp, themedCardWithoutDefaultBorder.topRuleWidth)
                assertEquals("$tag ThemedCard with useDefaultBorder=false suppresses bottom rule", 0.dp, themedCardWithoutDefaultBorder.bottomRuleWidth)
                assertEquals("$tag ThemedCard with useDefaultBorder=false clears ruleColor", Color.Transparent, themedCardWithoutDefaultBorder.ruleColor)

                // 3. ThemedCard default contentPadding, horizontal padding, and neutral fill normalization
                // in CardStyle.RULE and CardStyle.QUIET vs other card styles under both standard and high contrast
                val explicitPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                for (highContrast in listOf(false, true)) {
                    val modeTag = "$tag[hc=$highContrast]"
                    val modeScheme = if (highContrast) {
                        buildLinkpointColorScheme(palette, pack, highContrast = true)
                    } else {
                        scheme
                    }
                    val modeExtra = if (highContrast) {
                        buildLinkpointExtraColors(palette, pack, modeScheme, highContrast = true)
                    } else {
                        extra
                    }
                    val modeLook = if (highContrast) {
                        LookResolver.resolve(pack, modeScheme, modeExtra, highContrast = true)
                    } else {
                        look
                    }
                    val defaultHorizontal = modeLook.densityTokens.cardPadding
                    val resolvedPadding = resolveThemedCardContentPadding(look = modeLook, contentPadding = null)
                    val resolvedHorizontal = resolveThemedCardHorizontalPadding(
                        look = modeLook,
                        defaultHorizontal = defaultHorizontal,
                    )
                    when (pack.look.card) {
                        CardStyle.RULE -> {
                            if (highContrast) {
                                assertEquals(
                                    "$modeTag CardStyle.RULE high-contrast cardSurface must stay opaque",
                                    modeScheme.surface.copy(alpha = 1f),
                                    modeLook.cardSurface,
                                )
                            }
                            assertEquals(2.dp, resolvedPadding.calculateStartPadding(LayoutDirection.Ltr))
                            assertEquals(2.dp, resolvedPadding.calculateEndPadding(LayoutDirection.Ltr))
                            assertEquals(
                                modeLook.densityTokens.cardContentPadding.calculateTopPadding(),
                                resolvedPadding.calculateTopPadding(),
                            )
                            assertEquals(
                                modeLook.densityTokens.cardContentPadding.calculateBottomPadding(),
                                resolvedPadding.calculateBottomPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE resolveThemedCardHorizontalPadding must preserve defaultHorizontal",
                                defaultHorizontal,
                                resolvedHorizontal,
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE semantic card fill must keep density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding,
                                resolveThemedCardContentPadding(
                                    look = modeLook,
                                    contentPadding = null,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE neutral CARD fill must normalize to cardSurface",
                                modeLook.cardSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.surfaceContainerLow,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE neutral TILE fill must normalize to tileSurface",
                                modeLook.tileSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = modeScheme.surfaceContainerLow,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE semantic CARD fill must stay unchanged",
                                modeScheme.errorContainer,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                        }

                        CardStyle.QUIET -> {
                            if (highContrast) {
                                assertEquals(
                                    "$modeTag CardStyle.QUIET high-contrast cardSurface must stay opaque",
                                    modeScheme.surface.copy(alpha = 1f),
                                    modeLook.cardSurface,
                                )
                            }
                            assertEquals(
                                "$modeTag CardStyle.QUIET default start padding must be flush 0.dp",
                                0.dp,
                                resolvedPadding.calculateStartPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default end padding must be flush 0.dp",
                                0.dp,
                                resolvedPadding.calculateEndPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default top padding must be 4.dp",
                                4.dp,
                                resolvedPadding.calculateTopPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default bottom padding must match density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding.calculateBottomPadding(),
                                resolvedPadding.calculateBottomPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default horizontal padding must be flush 0.dp",
                                0.dp,
                                resolvedHorizontal,
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET semantic horizontal padding must preserve defaultHorizontal",
                                defaultHorizontal,
                                resolveThemedCardHorizontalPadding(
                                    look = modeLook,
                                    defaultHorizontal = defaultHorizontal,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                            val zeroAlphaPadding = resolveThemedCardContentPadding(
                                look = modeLook,
                                contentPadding = null,
                                containerColor = modeScheme.primary.copy(alpha = 0f),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET zero-alpha start padding must be flush 0.dp",
                                0.dp,
                                zeroAlphaPadding.calculateStartPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET zero-alpha end padding must be flush 0.dp",
                                0.dp,
                                zeroAlphaPadding.calculateEndPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET zero-alpha top padding must be 4.dp",
                                4.dp,
                                zeroAlphaPadding.calculateTopPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET opaque filled card must keep density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding,
                                resolveThemedCardContentPadding(
                                    look = modeLook,
                                    contentPadding = null,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET translucent filled card must keep density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding,
                                resolveThemedCardContentPadding(
                                    look = modeLook,
                                    contentPadding = null,
                                    containerColor = modeScheme.primaryContainer.copy(alpha = 0.35f),
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET neutral CARD fill must normalize to cardSurface",
                                modeLook.cardSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.surfaceContainerLow,
                                ),
                            )
                            assertEquals(
                                if (highContrast) {
                                    "$modeTag CardStyle.QUIET high-contrast neutral TILE fill must stay excluded from card normalization"
                                } else {
                                    "$modeTag CardStyle.QUIET standard neutral TILE fill must normalize to transparent tileSurface"
                                },
                                if (highContrast) modeScheme.surfaceContainerHigh else modeLook.tileSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = modeScheme.surfaceContainerHigh,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET semantic CARD fill must stay unchanged",
                                modeScheme.errorContainer,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                        }

                        else -> {
                            assertEquals(
                                "$modeTag non-RULE/non-QUIET card padding must stay unchanged",
                                modeLook.densityTokens.cardContentPadding,
                                resolvedPadding,
                            )
                            assertEquals(
                                "$modeTag non-RULE/non-QUIET horizontal padding must stay unchanged",
                                defaultHorizontal,
                                resolvedHorizontal,
                            )
                        }
                    }
                    assertEquals(
                        "$modeTag explicit contentPadding override must be preserved",
                        explicitPadding,
                        resolveThemedCardContentPadding(look = modeLook, contentPadding = explicitPadding),
                    )
                }

                // 4. AppearancePicker previewCardBorder and previewCardTopRuleWidth
                val previewBorder = previewCardBorder(look, scheme, pack)
                val previewTopRule = previewCardTopRuleWidth(look)
                if (look.previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE) {
                    assertEquals(
                        "$tag SWISS_HAIRLINE preview border must honor ResolvedLook.cardBorder",
                        look.cardBorder,
                        previewBorder,
                    )
                    assertEquals(
                        "$tag SWISS_HAIRLINE preview top rule must honor ResolvedLook.cardTopRuleWidth",
                        look.cardTopRuleWidth,
                        previewTopRule,
                    )
                    when (pack.look.card) {
                        CardStyle.RULE -> {
                            assertNull("$tag SWISS_HAIRLINE CardStyle.RULE preview must not draw 4-sided border", previewBorder)
                            assertEquals("$tag SWISS_HAIRLINE CardStyle.RULE preview must draw 1dp top rule", 1.dp, previewTopRule)
                        }

                        CardStyle.QUIET -> {
                            assertNull("$tag SWISS_HAIRLINE CardStyle.QUIET preview must not draw 4-sided border", previewBorder)
                            assertEquals("$tag SWISS_HAIRLINE CardStyle.QUIET preview must have 0dp top rule", 0.dp, previewTopRule)
                        }

                        CardStyle.BOX -> {
                            assertEquals(
                                "$tag SWISS_HAIRLINE CardStyle.BOX preview must draw 1dp wireframe border",
                                1.dp,
                                previewBorder?.width,
                            )
                            assertEquals("$tag SWISS_HAIRLINE CardStyle.BOX preview must have 0dp top rule", 0.dp, previewTopRule)
                        }

                        else -> Unit
                    }
                } else {
                    assertEquals("$tag non-SWISS_HAIRLINE preview must have 0dp top rule", 0.dp, previewTopRule)
                }
                if (look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS) {
                    assertNull(
                        "$tag FRUTIGER_AERO_GLOSS preview must suppress duplicate surface border with glass enabled",
                        previewCardBorder(look, scheme, pack, glassEnabled = true),
                    )
                    assertNull(
                        "$tag FRUTIGER_AERO_GLOSS preview must suppress duplicate surface border with glass disabled",
                        previewCardBorder(look, scheme, pack, glassEnabled = false),
                    )
                }
            }
        }
    }

    @Test
    fun frutigerAeroTokensShapesFeaturedPairingAndShaderContractMatchSpec() {
        val aero = LayoutPacks.FRUTIGER_AERO

        // 1. Density tokens honor pack spacingUnit (14dp) and look.gap (11dp) while preserving non-Aero packs
        val aeroDensity = LookResolver.densityTokensFor(aero)
        assertEquals(14.dp, aeroDensity.cardPadding)
        assertEquals(14.dp, aeroDensity.screenPadding)
        assertEquals(11.dp, aeroDensity.listSpacing)
        assertTrue("FRUTIGER_AERO minTouchTarget must remain >= 48.dp", aeroDensity.minTouchTarget >= 48.dp)
        assertEquals(11.dp, LookResolver.listSpacingFor(aero))

        for (otherComfortable in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.SWISS, LayoutPacks.POLISHED)) {
            val tokens = LookResolver.densityTokensFor(otherComfortable)
            assertEquals("${otherComfortable.key} cardPadding must remain COMFORTABLE default", 16.dp, tokens.cardPadding)
            assertEquals("${otherComfortable.key} screenPadding must remain COMFORTABLE default", 16.dp, tokens.screenPadding)
            val expectedListSpacing = if (otherComfortable == LayoutPacks.SWISS) 16.dp else 14.dp
            assertEquals(
                "${otherComfortable.key} listSpacing must preserve expected spacing",
                expectedListSpacing,
                tokens.listSpacing,
            )
        }

        // 2. Button shape and segmented control shape use layout.cornerSmall (12dp)
        val expectedButtonShape = RoundedCornerShape(12.dp)
        assertEquals(expectedButtonShape, LookResolver.buttonShapeFor(aero))

        val aeroPalette = Palettes.byKey("aero")
        assertTrue("Canonical featured 'aero' palette must be light-first", aeroPalette.light)
        val scheme = buildLinkpointColorScheme(aeroPalette, aero)
        val extra = buildLinkpointExtraColors(aeroPalette, aero)
        val resolved = LookResolver.resolve(aero, scheme, extra)
        assertEquals(expectedButtonShape, resolved.buttonShape)
        assertEquals(expectedButtonShape, resolved.segShape)
        assertEquals(aeroDensity, resolved.densityTokens)

        // 3. Header letter spacing equals 0.96f and matches canonical-tokens.json
        assertEquals(0.96f, aero.headerLetterSpacing, 0.0001f)
        val canonicalRoot = loadCanonicalTokensRoot()
        val canonicalAero = canonicalRoot
            .getValue("layouts")
            .jsonArray
            .map { it.jsonObject }
            .first { it.getValue("androidKey").jsonPrimitive.content == aero.key }
        assertEquals(
            0.96f,
            canonicalAero.getValue("headerLetterSpacing").jsonPrimitive.content.toFloat(),
            0.0001f,
        )

        // 4. Featured combo pairs FRUTIGER_AERO with light 'aero' while 'aero_aurora' remains selectable
        val featuredAero = LayoutPacks.FEATURED_COMBOS.first { it.layoutKey == aero.key }
        assertEquals("aero", featuredAero.paletteKey)
        assertTrue(
            "aero_aurora must remain registered as a selectable dark palette",
            Palettes.ALL.any { it.key == "aero_aurora" && !it.light },
        )

        // 5. Shader default radius and color role bindings match skin-contracts.v1.json
        val contractsRoot = loadSkinContractsRoot()
        val glossShader = contractsRoot
            .getValue("shaders")
            .jsonObject
            .getValue("FRUTIGER_AERO_GLOSS_AGSL")
            .jsonObject
        assertEquals(12, glossShader.getValue("defaultCornerRadiusDp").jsonPrimitive.content.toInt())
        assertEquals(12.dp, FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS)

        val uniformsByName = glossShader
            .getValue("uniforms")
            .jsonArray
            .associate { elem ->
                val obj = elem.jsonObject
                obj.getValue("name").jsonPrimitive.content to obj
            }
        assertEquals(
            "secondary",
            uniformsByName.getValue("uAccent").getValue("colorRole").jsonPrimitive.content,
        )
        assertEquals(
            "specularHighlight",
            uniformsByName.getValue("uHighlight").getValue("colorRole").jsonPrimitive.content,
        )

        val repoRoot = resolveRepoRoot()
        val androidShadersRef = contractsRoot
            .getValue("metadata")
            .jsonObject
            .getValue("references")
            .jsonObject
            .getValue("androidShaders")
            .jsonPrimitive
            .content
        assertTrue(
            "metadata.references.androidShaders '$androidShadersRef' must resolve to an existing repository file",
            File(repoRoot, androidShadersRef).isFile,
        )
        for ((shaderId, shaderElement) in contractsRoot.getValue("shaders").jsonObject) {
            val sourceFile = shaderElement.jsonObject.getValue("sourceFile").jsonPrimitive.content
            assertTrue(
                "shader '$shaderId' sourceFile '$sourceFile' must resolve to an existing repository file",
                File(repoRoot, sourceFile).isFile,
            )
        }

        val shaderColors = resolveFrutigerAeroGlossColors(scheme)
        assertEquals(scheme.secondary, shaderColors.accent)
        assertEquals(ColorContrast.specularHighlightFor(scheme), shaderColors.highlight)
    }

    @Test
    fun polishedUsesRoundedButtonAndSegShapesWhilePreservingSoftPackPillsAndChips() {
        val polishedPack = LayoutPacks.POLISHED
        val orbitalPack = LayoutPacks.ORBITAL
        val macAquaPack = LayoutPacks.MAC_AQUA
        val pspXmbPack = LayoutPacks.PSP_XMB
        val palette = Palettes.ALL.first()

        assertEquals(RoundedCornerShape(polishedPack.cornerSmall), LookResolver.buttonShapeFor(polishedPack))
        assertEquals(RoundedCornerShape(10.dp), LookResolver.buttonShapeFor(polishedPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(orbitalPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(macAquaPack))
        assertEquals(RoundedCornerShape(8.dp), LookResolver.buttonShapeFor(pspXmbPack))

        val polishedLook = LookResolver.resolve(
            polishedPack,
            buildLinkpointColorScheme(palette, polishedPack),
            buildLinkpointExtraColors(palette, polishedPack),
        )
        assertEquals(RoundedCornerShape(10.dp), polishedLook.buttonShape)
        assertEquals(RoundedCornerShape(10.dp), polishedLook.segShape)
        assertEquals(RoundedCornerShape(999.dp), polishedLook.chipShape)
        assertEquals(RoundedCornerShape(999.dp), LookResolver.trackShapeFor(polishedPack))

        val orbitalLook = LookResolver.resolve(
            orbitalPack,
            buildLinkpointColorScheme(palette, orbitalPack),
            buildLinkpointExtraColors(palette, orbitalPack),
        )
        assertEquals(RoundedCornerShape(999.dp), orbitalLook.buttonShape)
        assertEquals(RoundedCornerShape(999.dp), orbitalLook.segShape)

        val macAquaLook = LookResolver.resolve(
            macAquaPack,
            buildLinkpointColorScheme(palette, macAquaPack),
            buildLinkpointExtraColors(palette, macAquaPack),
        )
        assertEquals(RoundedCornerShape(999.dp), macAquaLook.buttonShape)
        assertEquals(RoundedCornerShape(999.dp), macAquaLook.segShape)
    }

    @Test
    fun frutigerAeroUsesCurvedButtonAndSegShapesDedicatedControlProfileAndCurvedWireframeCorner() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val macAquaPack = LayoutPacks.MAC_AQUA
        val liquidGlassPack = LayoutPacks.LIQUID_GLASS
        val palette = Palettes.ALL.first()

        // Requirement 1: FRUTIGER_AERO uses curved 12dp buttonShape & segShape while other CardStyle.GLOSS packs keep 999dp pill
        val nonAeroGlossPack = aeroPack.copy(navChrome = NavChrome.MAC_AQUA)
        assertEquals(RoundedCornerShape(aeroPack.cornerSmall), LookResolver.buttonShapeFor(aeroPack))
        assertEquals(RoundedCornerShape(12.dp), LookResolver.buttonShapeFor(aeroPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(nonAeroGlossPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(macAquaPack))

        val aeroLook = LookResolver.resolve(
            aeroPack,
            buildLinkpointColorScheme(palette, aeroPack),
            buildLinkpointExtraColors(palette, aeroPack),
        )
        assertEquals(RoundedCornerShape(12.dp), aeroLook.buttonShape)
        assertEquals(RoundedCornerShape(12.dp), aeroLook.segShape)

        val macAquaLook = LookResolver.resolve(
            macAquaPack,
            buildLinkpointColorScheme(palette, macAquaPack),
            buildLinkpointExtraColors(palette, macAquaPack),
        )
        assertEquals(LookResolver.buttonShapeFor(macAquaPack), macAquaLook.buttonShape)
        assertEquals(LookResolver.buttonShapeFor(macAquaPack), macAquaLook.segShape)

        // Requirement 5: FRUTIGER_AERO maps to dedicated AERO_GLOSS, MAC_AQUA keeps AQUA_GEL, LIQUID_GLASS uses FROSTED_GLASS
        val aeroControls = LookResolver.controlProfileFor(aeroPack)
        assertEquals(SwitchControlStyle.AERO_GLOSS, aeroControls.switchStyle)
        assertEquals(CheckboxControlStyle.AERO_GLOSS, aeroControls.checkboxStyle)
        assertEquals(RadioControlStyle.AERO_GLOSS, aeroControls.radioStyle)

        val macAquaControls = LookResolver.controlProfileFor(macAquaPack)
        assertEquals(SwitchControlStyle.AQUA_GEL, macAquaControls.switchStyle)
        assertEquals(CheckboxControlStyle.AQUA_GEL, macAquaControls.checkboxStyle)
        assertEquals(RadioControlStyle.AQUA_GEL, macAquaControls.radioStyle)

        val liquidGlassControls = LookResolver.controlProfileFor(liquidGlassPack)
        assertEquals(SwitchControlStyle.FROSTED_GLASS, liquidGlassControls.switchStyle)
        assertEquals(CheckboxControlStyle.FROSTED_GLASS, liquidGlassControls.checkboxStyle)
        assertEquals(RadioControlStyle.FROSTED_GLASS, liquidGlassControls.radioStyle)

        // Requirement 6: AppearancePicker LayoutWireframePreview maps FRUTIGER_AERO and PSP_XMB to curved corner radius (not 2f fallback)
        val aeroPreviewRadius = wireframeOuterCornerRadius(NavChrome.FRUTIGER_AERO)
        assertEquals(CornerRadius(8f, 8f), aeroPreviewRadius)
        assertTrue(
            "FRUTIGER_AERO preview corner radius must be curved (> 2f)",
            aeroPreviewRadius.x > 2f && aeroPreviewRadius.y > 2f,
        )
        val pspXmbPreviewRadius = wireframeOuterCornerRadius(NavChrome.PSP_XMB)
        assertEquals(CornerRadius(8f, 8f), pspXmbPreviewRadius)

        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.STARGATE_COMMAND))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.CYBERPUNK))
    }

    @Test
    fun hudStatusIndicatorShapeUsesBadgeShapeForChamferAndBrutalistAndCircleForRounded() {
        val palette = Palettes.byKey("stargate_sg1")

        for (chamferPack in listOf(LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK)) {
            val scheme = buildLinkpointColorScheme(palette, chamferPack)
            val extra = buildLinkpointExtraColors(palette, chamferPack, scheme)
            val look = LookResolver.resolve(chamferPack, scheme, extra, palette.effects)
            val expectedBadge = if (chamferPack == LayoutPacks.CYBERPUNK) {
                cyberpunkChamferShape(4.dp)
            } else {
                CutCornerShape(4.dp)
            }
            assertEquals(expectedBadge, look.badgeShape)
            assertEquals(
                "${chamferPack.key} must use chamfered badgeShape for hudStatusIndicatorShape",
                look.badgeShape,
                look.hudStatusIndicatorShape,
            )
        }

        val brutalistScheme = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistScheme)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistScheme, brutalistExtra, palette.effects)
        assertEquals(RectangleShape, brutalistLook.hudStatusIndicatorShape)

        val polishedScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, polishedScheme)
        val polishedLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedScheme, polishedExtra, palette.effects)
        assertEquals(CircleShape, polishedLook.hudStatusIndicatorShape)
    }

    @Test
    fun palettesRequireByKeyResolvesCanonicalAndAliasesAndRejectsUnknownKeys() {
        val canonicalKeys = listOf("cyber_ice", "cyberv", "vaporwave", "noir", "lcars", "paper", "aero")
        for (key in canonicalKeys) {
            val palette = Palettes.requireByKey(key)
            assertEquals("Expected canonical palette key for '$key'", key, palette.key)
        }

        assertEquals("cyber_ice", Palettes.requireByKey("cyber-ice").key)
        assertEquals("cyber_ice", Palettes.requireByKey(" CYBER-ICE ").key)
        assertEquals("cyberv", Palettes.requireByKey("cyber-violet").key)
        assertEquals("noir", Palettes.requireByKey("neo-noir-neon").key)
        assertEquals("paper", Palettes.requireByKey("paper-ink").key)
        assertEquals("aero", Palettes.requireByKey("frutiger-aero").key)

        val invalidNeonCyber = assertThrows(IllegalArgumentException::class.java) {
            val _ = Palettes.requireByKey("neon_cyber")
        }
        assertEquals("Unknown palette key: 'neon_cyber'", invalidNeonCyber.message)

        val invalidBlank = assertThrows(IllegalArgumentException::class.java) {
            val _ = Palettes.requireByKey("   ")
        }
        assertNotNull(invalidBlank.message)

        // Production byKey() retains its safe fallback to ALL.first() ("ink") for unknown keys.
        assertEquals(Palettes.ALL.first().key, Palettes.byKey("neon_cyber").key)
    }

    @Test
    fun cyberpunkAndThemedControlRobolectricTestsUseResolvablePaletteKeys() {
        val guardedTestFiles = listOf(
            "src/test/kotlin/app/linkpoint/viewer/ui/CyberpunkShellTelemetryAndChromeRobolectricTest.kt",
            "src/test/kotlin/app/linkpoint/viewer/ui/SkinControlProfileComposeRobolectricTest.kt",
            "src/test/kotlin/app/linkpoint/viewer/ui/components/ThemedControlStatesComposeRobolectricTest.kt",
            "src/test/kotlin/app/linkpoint/viewer/ui/AvatarComplexityXRayComposeRobolectricTest.kt",
        )
        val directCallPattern = Regex("""Palettes\.(?:byKey|requireByKey)\(\s*"([^"]+)"\s*\)""")
        val paletteKeyListPattern = Regex("""paletteKeys\s*=\s*listOf\(([^)]+)\)""")
        val quotedStringPattern = Regex(""""([^"]+)"""")

        for (relPath in guardedTestFiles) {
            val source = readAppSource(relPath)
            val discoveredKeys = mutableListOf<String>()

            var directMatch = directCallPattern.find(source)
            while (directMatch != null) {
                discoveredKeys += directMatch.groupValues[1]
                directMatch = directMatch.next()
            }

            var listMatch = paletteKeyListPattern.find(source)
            while (listMatch != null) {
                val listBody = listMatch.groupValues[1]
                var keyMatch = quotedStringPattern.find(listBody)
                while (keyMatch != null) {
                    discoveredKeys += keyMatch.groupValues[1]
                    keyMatch = keyMatch.next()
                }
                listMatch = listMatch.next()
            }

            assertTrue(
                "Expected at least one literal palette key in $relPath",
                discoveredKeys.isNotEmpty(),
            )
            for (key in discoveredKeys) {
                assertNotNull(
                    "Palette key '$key' in $relPath must resolve to a registered canonical palette or alias",
                    Palettes.resolveKey(key),
                )
            }
        }
    }

    @Test
    fun chamferedSliderInactiveStrokeAndCyberpunkHudThumbMeetContrastAcrossAll56Palettes() {
        val chamferPacks = listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)
        for (pack in chamferPacks) {
            assertEquals(SliderTrackStyle.CHAMFERED, LookResolver.sliderTrackStyleFor(pack))
        }
        assertEquals(SliderThumbStyle.CYBERPUNK_HUD, LookResolver.controlProfileFor(LayoutPacks.CYBERPUNK).sliderThumbStyle)

        for (palette in Palettes.ALL) {
            for (pack in chamferPacks) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, scheme, extra)

                val inactiveStroke = resolveChamferedSliderInactiveStrokeColor(
                    controlBorder = resolved.controlBorder,
                    trackFill = extra.trackFill,
                )
                assertMinContrast(
                    "$tag chamfered inactive segment stroke vs trackFill",
                    inactiveStroke,
                    extra.trackFill,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "$tag slider controlThumbOn vs controlTrackOn",
                    resolved.controlThumbOn,
                    resolved.controlTrackOn,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun resolveFloaterChromeMatchesLookJsAcrossAll21LayoutPacksAndStates() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val resolvedLook = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val direct = LookResolver.resolveFloaterChrome(
                        layout = pack,
                        colorScheme = scheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = resolvedLook.desktopAdaptation,
                    )
                    assertEquals("${pack.key} active=$isActive shaded=$isShaded parity", direct, chrome)

                    val wc = resolvedLook.desktopAdaptation.windowChrome
                    val sweep = resolvedLook.desktopAdaptation.sweep
                    val isLcarsSplitFrame = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME
                    val isSweepDesk = isLcarsSplitFrame &&
                        pack.look.head == HeadStyle.SWEEP &&
                        pack.look.card != CardStyle.CHAMFER
                    val isTitlebarChrome = pack.look.head == HeadStyle.TITLEBAR
                    assertEquals(isSweepDesk, chrome.isSweepDesk)
                    if (pack.look.card == CardStyle.CHAMFER) {
                        assertFalse("${pack.key} CHAMFER must not be classified as LCARS sweep desk", chrome.isSweepDesk)
                    }
                    assertEquals(isTitlebarChrome, chrome.isTitlebarChrome)
                    assertEquals(pack.navChrome == NavChrome.STARGATE_COMMAND, chrome.isStargateTacticalFrame)
                    assertEquals(pack.navChrome == NavChrome.CYBERPUNK, chrome.isCyberpunkCornerTicksFrame)
                    assertEquals(pack.navChrome == NavChrome.PIP_BOY, chrome.isPipBoyBracketsFrame)
                    assertEquals(pack.shadowPolicy, chrome.shadowPolicy)
                    assertEquals(wc.titleBarHeight, chrome.titleBarHeight)
                    assertEquals(wc.headerStyle, chrome.headerStyle)
                    assertEquals(wc.cornerStyle, chrome.cornerStyle)
                    assertEquals(wc.panelRadius, chrome.panelRadius)
                    assertEquals(wc.controlRadius, chrome.controlRadius)
                    assertEquals(sweep.elbowWidth, chrome.elbowWidth)
                    assertEquals(sweep.titleCapRadius, chrome.titleCapRadius)
                    assertEquals(sweep.accentBand, chrome.accentBand)

                    when (pack.shadowPolicy) {
                        ShadowPolicy.BEVEL -> {
                            assertTrue("${pack.key} BEVEL must enable bevel frame", chrome.isBevelFrame)
                            assertEquals("${pack.key} BEVEL must have 0dp M3 elevation", 0.dp, chrome.elevation)
                            if (chrome.isWinampClassicChrome) {
                                val expectedShape = if (wc.panelRadius <= 0.dp) {
                                    RectangleShape
                                } else {
                                    RoundedCornerShape(wc.panelRadius)
                                }
                                assertEquals("${pack.key} single-bevel shape", expectedShape, chrome.shape)
                                assertNotNull("${pack.key} single-bevel must emit frame border", chrome.border)
                                assertEquals("${pack.key} single-bevel shadow", DesktopShadowSpec.NONE, chrome.shadow)
                            } else {
                                assertEquals("${pack.key} BEVEL must use 0dp RectangleShape", RectangleShape, chrome.shape)
                                assertNull("${pack.key} BEVEL uses bevel frame instead of standard border", chrome.border)
                                assertTrue("${pack.key} BEVEL must emit hard pixel shadow", chrome.shadow.enabled)
                                assertEquals(0.dp, chrome.shadow.blurRadius)
                                val expectedOffsetX = if (isActive) {
                                    wc.shadow.offsetX.coerceIn(3.dp, 4.dp)
                                } else {
                                    wc.shadow.offsetX.coerceIn(1.dp, 2.dp)
                                }
                                val expectedOffsetY = if (isActive) {
                                    wc.shadow.offsetY.coerceIn(3.dp, 4.dp)
                                } else {
                                    wc.shadow.offsetY.coerceIn(1.dp, 2.dp)
                                }
                                assertEquals(expectedOffsetX, chrome.shadow.offsetX)
                                assertEquals(expectedOffsetY, chrome.shadow.offsetY)
                            }
                        }

                        ShadowPolicy.NONE, ShadowPolicy.ELEVATED -> {
                            assertFalse("${pack.key} must not use bevel frame", chrome.isBevelFrame)
                            val isBorderlessTonal = pack.look.card == CardStyle.TONAL && wc.borderWidth <= 0.dp
                            if (pack.look.card == CardStyle.TONAL) {
                                assertEquals("${pack.key} TONAL floater must use surfaceContainerHigh", scheme.surfaceContainerHigh, chrome.windowSurface)
                            }
                            if (isBorderlessTonal) {
                                assertNull("${pack.key} borderless TONAL floater must omit outer border", chrome.border)
                                assertEquals("${pack.key} borderless TONAL floater must have 0.dp borderWidth", 0.dp, chrome.borderWidth)
                                assertEquals("${pack.key} borderless TONAL floater must have 0.dp actionButtonBorderWidth", 0.dp, chrome.actionButtonBorderWidth)
                            } else {
                                assertNotNull("${pack.key} must emit border", chrome.border)
                            }
                            if (resolvedLook.flatOverlayChrome) {
                                assertEquals("${pack.key} flat wireframe floater must have 0dp elevation", 0.dp, chrome.elevation)
                                assertEquals(
                                    "${pack.key} flat wireframe floater must emit DesktopShadowSpec.NONE",
                                    DesktopShadowSpec.NONE,
                                    chrome.shadow,
                                )
                            } else {
                                assertEquals(wc.shadow.enabled, chrome.shadow.enabled)
                            }
                            if (isSweepDesk) {
                                assertEquals(wc.borderWidth.coerceAtLeast(0.dp), chrome.borderWidth)
                                val topRadius = wc.panelRadius.coerceAtLeast(0.dp)
                                val bottomRadius = (topRadius - 8.dp).coerceAtLeast(0.dp)
                                val expectedShape = if (topRadius <= 0.dp) {
                                    RectangleShape
                                } else if (isShaded) {
                                    RoundedCornerShape(topRadius)
                                } else {
                                    RoundedCornerShape(
                                        topStart = topRadius,
                                        topEnd = topRadius,
                                        bottomEnd = bottomRadius,
                                        bottomStart = bottomRadius,
                                    )
                                }
                                assertEquals("${pack.key} LCARS shape active=$isActive shaded=$isShaded", expectedShape, chrome.shape)
                            } else {
                                val expectedBorderWidth = when {
                                    pack.look.card == CardStyle.CHAMFER -> wc.borderWidth.coerceAtLeast(1.25.dp)
                                    isBorderlessTonal -> 0.dp
                                    else -> wc.borderWidth.coerceAtLeast(1.dp)
                                }
                                assertEquals(expectedBorderWidth, chrome.borderWidth)
                                if (pack.look.card == CardStyle.CHAMFER) {
                                    val expectedShape = if (pack == LayoutPacks.CYBERPUNK) {
                                        cyberpunkChamferShape(
                                            if (isShaded) {
                                                pack.cornerSmall.coerceAtLeast(4.dp)
                                            } else {
                                                pack.cornerMedium.coerceAtLeast(CYBERPUNK_CHAMFER_CUT_SIZE)
                                            },
                                        )
                                    } else {
                                        CutCornerShape(
                                            if (isShaded) {
                                                pack.cornerSmall.coerceAtLeast(4.dp)
                                            } else {
                                                pack.cornerMedium.coerceAtLeast(6.dp)
                                            },
                                        )
                                    }
                                    assertEquals("${pack.key} chamfer shape shaded=$isShaded", expectedShape, chrome.shape)
                                } else if (chrome.isGlassChrome && LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.GLOSS) {
                                    val expectedRadius = if (isShaded) pack.cornerSmall else pack.cornerLarge
                                    val expectedShape = if (expectedRadius == 0.dp) {
                                        RectangleShape
                                    } else {
                                        RoundedCornerShape(expectedRadius)
                                    }
                                    assertEquals("${pack.key} glass shape shaded=$isShaded", expectedShape, chrome.shape)
                                }
                            }
                        }
                    }

                    val expectedShowElbowBar = isSweepDesk && sweep.showElbowBar
                    assertEquals(expectedShowElbowBar, chrome.showElbowBar)
                    val expectedElbowVisible = expectedShowElbowBar
                    assertEquals(expectedElbowVisible, chrome.elbowBadge.visible)
                    if (isSweepDesk) {
                        assertEquals(if (isActive) "LCARS" else "SYS", chrome.elbowBadge.label)
                        assertEquals(FloaterActionButtonStyle.PILL, chrome.actionButtonStyle)
                    }

                    if (isTitlebarChrome) {
                        assertEquals(0.04f, chrome.titleLetterSpacingEm, 0.0001f)
                    } else {
                        val expectedLetterSpacingEm = when {
                            chrome.headerStyle == DesktopHeaderStyle.EDITORIAL -> 0.0f

                            chrome.isGeometricStepped -> resolvedLook.desktopAdaptation.menuBar.letterSpacingEm.takeIf { it > 0f }
                                ?: (pack.headerLetterSpacing / 10f).coerceAtMost(0.14f)

                            pack.headerLetterSpacing <= 0f -> 0.0f

                            else -> (pack.headerLetterSpacing / 10f).coerceAtMost(0.14f)
                        }
                        assertEquals(
                            "${pack.key} titleLetterSpacingEm",
                            expectedLetterSpacingEm,
                            chrome.titleLetterSpacingEm,
                            0.0001f,
                        )
                    }

                    if (isTitlebarChrome || (chrome.isBevelFrame && !chrome.isWinampClassicChrome)) {
                        assertEquals(FloaterActionButtonStyle.BEVEL, chrome.actionButtonStyle)
                        assertEquals(28.dp, chrome.actionButtonSize)
                        assertEquals(RectangleShape, chrome.actionButtonShape)
                        assertTrue(chrome.actionButtonUseBevel)
                    } else {
                        assertFalse(chrome.actionButtonUseBevel)
                        val isSharpFlatWireframe = resolvedLook.flatOverlayChrome &&
                            pack.cornerProfile == CornerProfile.SHARP &&
                            pack.cornerMedium <= 0.dp &&
                            wc.cornerStyle == DesktopCornerStyle.SHARP
                        val expectedActionShape = when {
                            isSharpFlatWireframe -> RectangleShape

                            pack.look.card == CardStyle.CHAMFER -> {
                                val cutSize = pack.cornerSmall.coerceAtLeast(4.dp)
                                resolveChamferShape(layout = pack, cyberpunkCutSize = cutSize, symmetricCutSize = cutSize)
                            }

                            wc.controlRadius <= 0.dp -> RectangleShape

                            else -> RoundedCornerShape(wc.controlRadius)
                        }
                        assertEquals("${pack.key} actionButtonShape", expectedActionShape, chrome.actionButtonShape)
                    }

                    if (pack == LayoutPacks.BRUTALIST) {
                        assertEquals("Brutalist titleLetterSpacingEm", 0.0f, chrome.titleLetterSpacingEm, 0.0001f)
                        assertEquals("Brutalist floater borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("Brutalist floater shape", RectangleShape, chrome.shape)
                    }
                }
            }
        }
    }

    @Test
    fun resolveFloaterChromeEnforcesWcagAaContrastAcrossAll64PalettesAnd21Layouts() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val resolvedLook = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)

                for (isActive in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = false)
                    val tag = "${palette.key}/${pack.key} active=$isActive"
                    assertMinContrast(
                        "$tag titleBarForeground on titleBarBackground",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    if (chrome.elbowBadge.visible) {
                        assertMinContrast(
                            "$tag elbowBadge foreground on background",
                            chrome.elbowBadge.foreground,
                            chrome.elbowBadge.background,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                    val actionBg = if (chrome.actionButtonBackground.alpha > 0f) {
                        chrome.actionButtonBackground
                    } else {
                        chrome.titleBarBackground
                    }
                    assertTrue(
                        "$tag actionButtonAlpha must be in [0.85f, 1f] (got ${chrome.actionButtonAlpha})",
                        chrome.actionButtonAlpha in 0.85f..1f,
                    )
                    val compositedActionFg = ColorContrast.compositeOver(
                        foreground = chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                        background = actionBg,
                    )
                    assertMinContrast(
                        "$tag composited actionButtonForeground (alpha=${chrome.actionButtonAlpha}) on actionBg",
                        compositedActionFg,
                        actionBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderBrush = chrome.border?.brush as? SolidColor
                    if (borderBrush != null) {
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderBrush.value,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                    if (chrome.isStargateTacticalFrame) {
                        val accent = if (isActive) scheme.primary else scheme.outlineVariant
                        val tactical = stargateTacticalColors(
                            colorScheme = scheme,
                            accentColor = accent,
                            surfaceBackground = chrome.windowSurface,
                            highContrast = false,
                        )
                        assertMinContrast(
                            "$tag stargate tactical frame border on windowSurface",
                            tactical.border,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        assertMinContrast(
                            "$tag stargate tactical chevron on windowSurface",
                            tactical.chevronActive,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun resolveFloaterChromeDisablesElbowChromeForAllNonLcarsLayoutsAcrossAll64PalettesAndNullAdaptations() {
        val nonLcarsPacks = LayoutPacks.ALL.filter { it.key != LayoutPacks.LCARS.key }
        assertEquals(20, nonLcarsPacks.size)

        val inkBase = Palettes.byKey("ink")
        val lcarsBase = Palettes.byKey("lcars")
        val testPalettes = Palettes.ALL + listOf(
            PaletteDef(
                key = "custom_null_adaptation",
                name = inkBase.name,
                light = inkBase.light,
                note = inkBase.note,
                c = inkBase.c,
                desktopAdaptation = null,
            ),
            PaletteDef(
                key = "lcars_null_adaptation",
                name = lcarsBase.name,
                light = lcarsBase.light,
                note = lcarsBase.note,
                c = lcarsBase.c,
                desktopAdaptation = null,
            ),
        )

        for (palette in testPalettes) {
            for (pack in nonLcarsPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val resolvedLook = LookResolver.resolve(
                    layout = pack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${pack.key} x ${palette.key} active=$isActive shaded=$isShaded"
                        assertFalse("$tag must not resolve isSweepDesk", chrome.isSweepDesk)
                        assertFalse("$tag must not enable showElbowBar", chrome.showElbowBar)
                        assertFalse("$tag must not enable elbowBadge.visible", chrome.elbowBadge.visible)
                    }
                }
            }

            val lcarsScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
            val lcarsExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, lcarsScheme)
            val lcarsLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = lcarsScheme,
                extra = lcarsExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = lcarsLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "lcars x ${palette.key} active=$isActive shaded=$isShaded"
                    assertTrue("$tag must resolve isSweepDesk", chrome.isSweepDesk)
                    assertTrue("$tag must enable showElbowBar", chrome.showElbowBar)
                    assertTrue("$tag must enable elbowBadge.visible", chrome.elbowBadge.visible)
                    assertEquals(if (isActive) "LCARS" else "SYS", chrome.elbowBadge.label)
                }
            }
        }
    }

    @Test
    fun frutigerAeroResolvesGlassDesktopAdaptationAndTranslucentFloaterChromeAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        assertEquals(
            DesktopHeaderStyle.GLASS,
            aeroPack.desktopAdaptation.windowChrome.headerStyle,
        )
        assertEquals(16.dp, aeroPack.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(aeroPack.cornerSmall, aeroPack.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(aeroPack.cornerSmall, aeroPack.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(aeroPack.cornerSmall, aeroPack.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(10.dp, aeroPack.desktopAdaptation.cameraHud.buttonRadius)
        assertTrue("LayoutPacks.ALL must expose overridden FRUTIGER_AERO", LayoutPacks.ALL.contains(aeroPack))

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack, scheme)
            val resolvedLook = LookResolver.resolve(aeroPack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val activeExpanded = resolvedLook.resolveFloaterChrome(isActive = true, isShaded = false)
            val inactiveExpanded = resolvedLook.resolveFloaterChrome(isActive = false, isShaded = false)
            val activeShaded = resolvedLook.resolveFloaterChrome(isActive = true, isShaded = true)

            assertTrue("${palette.key} active must resolve glass chrome", activeExpanded.isGlassChrome)
            assertTrue("${palette.key} inactive must resolve glass chrome", inactiveExpanded.isGlassChrome)
            assertEquals("${palette.key} active shadow must be neutral black", Color(0x38000000), activeExpanded.shadow.color)
            assertEquals("${palette.key} inactive shadow red must stay neutral black", 0f, inactiveExpanded.shadow.color.red, 0f)
            assertEquals("${palette.key} inactive shadow green must stay neutral black", 0f, inactiveExpanded.shadow.color.green, 0f)
            assertEquals("${palette.key} inactive shadow blue must stay neutral black", 0f, inactiveExpanded.shadow.color.blue, 0f)
            assertTrue(
                "${palette.key} inactive shadow alpha must scale down cleanly",
                inactiveExpanded.shadow.color.alpha > 0f && inactiveExpanded.shadow.color.alpha < activeExpanded.shadow.color.alpha,
            )
            assertTrue(
                "${palette.key} active titleBarBackground must be translucent (got alpha=${activeExpanded.titleBarBackground.alpha})",
                activeExpanded.titleBarBackground.alpha < 1f,
            )
            assertTrue(
                "${palette.key} inactive titleBarBackground must be translucent (got alpha=${inactiveExpanded.titleBarBackground.alpha})",
                inactiveExpanded.titleBarBackground.alpha < 1f,
            )
            assertEquals(RoundedCornerShape(aeroPack.cornerLarge), activeExpanded.shape)
            assertEquals(RoundedCornerShape(aeroPack.cornerSmall), activeShaded.shape)

            val highlight = ColorContrast.specularHighlightFor(scheme)
            for (chrome in listOf(activeExpanded, inactiveExpanded)) {
                val compositedBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                val glossedBg = ColorContrast.aeroGlossCompositedSurface(compositedBg, highlight)
                assertMinContrast(
                    "${palette.key} active=${chrome.isActive} titleBarForeground on glossed composited titlebar",
                    chrome.titleBarForeground,
                    glossedBg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }
}
