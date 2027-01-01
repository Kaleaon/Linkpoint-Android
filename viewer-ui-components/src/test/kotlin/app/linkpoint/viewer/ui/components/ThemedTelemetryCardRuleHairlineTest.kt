package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.resolveChamferCutSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ThemedTelemetryCardRuleHairlineTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun artDecoRuleRailTelemetryCardsRouteToHairlinesWithNullBoxBorderAcrossAllPalettes() {
        val pack = LayoutPacks.RULE_RAIL
        for (highContrast in listOf(false, true)) {
            val minFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                assertEquals(CardStyle.RULE, look.look.card)

                val hudBackdrop = cs.hudOverlaySurface(look)
                val effectiveHudBackdrop = resolveEffectiveHostBackdropColor(
                    containerColor = hudBackdrop,
                    parentBackdropColor = null,
                    fallbackSurface = cs.surface,
                )

                // 1. Untinted neutral telemetry cards (AvatarHealthSheet / WorldLagMeterOverlay)
                for (neutralContainer in listOf(cs.surfaceContainer, cs.surfaceContainerLow)) {
                    val chrome = resolveThemedTelemetryCardChromeSpec(
                        pack = pack,
                        look = look,
                        colorScheme = cs,
                        useBadgeShape = false,
                        containerColor = neutralContainer,
                        accentColor = cs.primary,
                        borderColor = null,
                        showBorder = true,
                        backdropColor = hudBackdrop,
                        highContrast = highContrast,
                    )
                    assertTrue("${palette.key} (hc=$highContrast) must enable useDefaultBorder", chrome.useDefaultBorder)
                    assertTrue(
                        "${palette.key} (hc=$highContrast) must enable allowRuleBorderRouting",
                        chrome.allowRuleBorderRouting,
                    )
                    assertNull("${palette.key} (hc=$highContrast) untinted rule card border should be null", chrome.border)

                    val (style, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = ThemedSurfaceRole.CARD,
                        shape = look.cardShape,
                        containerColor = neutralContainer,
                        contentColor = cs.onSurface,
                        border = chrome.border,
                        useDefaultBorder = chrome.useDefaultBorder,
                        allowSurfaceTreatment = false,
                        allowRuleBorderRouting = chrome.allowRuleBorderRouting,
                    )
                    if (palette == Palettes.ALL.first() && !highContrast) {
                        assertEquals(
                            "${palette.key} (hc=$highContrast) neutral Art Deco card should normalize to transparent",
                            Color.Transparent,
                            style.containerColor,
                        )
                    }
                    assertNull(
                        "${palette.key} (hc=$highContrast) Art Deco card must not draw a 4-sided surface border",
                        surfacePolicy.surfaceBorder,
                    )

                    val ruleStyle = resolveThemedSurfaceRuleStyle(
                        look = look,
                        role = ThemedSurfaceRole.CARD,
                        useDefaultBorder = chrome.useDefaultBorder,
                        border = chrome.border,
                        borderColor = null,
                        containerColor = style.containerColor,
                        colorScheme = cs,
                        allowRuleBorderRouting = chrome.allowRuleBorderRouting,
                        hostBackdropColor = hudBackdrop,
                    )
                    assertTrue(
                        "${palette.key} (hc=$highContrast) Art Deco card must have non-zero top hairline rule",
                        ruleStyle.topRuleWidth > 0.dp,
                    )
                    val expectedBg = if (style.containerColor == Color.Transparent) {
                        effectiveHudBackdrop
                    } else {
                        style.containerColor
                    }
                    val ratio = ColorContrast.contrastRatio(ruleStyle.ruleColor, expectedBg)
                    assertTrue(
                        "${palette.key} (hc=$highContrast) untinted hairline contrast $ratio < $minFloor",
                        ratio + 0.01 >= minFloor,
                    )
                }

                // 2. Tinted telemetry card (WorldLagMeterOverlay causes section when severity tinted)
                val tintedContainer = cs.errorContainer
                val tintedBorder = cs.error
                val tintedChrome = resolveThemedTelemetryCardChromeSpec(
                    pack = pack,
                    look = look,
                    colorScheme = cs,
                    useBadgeShape = false,
                    containerColor = tintedContainer,
                    accentColor = cs.error,
                    borderColor = tintedBorder,
                    showBorder = true,
                    backdropColor = hudBackdrop,
                    highContrast = highContrast,
                )
                assertTrue(tintedChrome.useDefaultBorder)
                assertTrue(tintedChrome.allowRuleBorderRouting)
                assertNotNull(tintedChrome.border)
                assertTrue(
                    shouldRouteExplicitCardBorderToRule(
                        look = look,
                        useDefaultBorder = tintedChrome.useDefaultBorder,
                        border = tintedChrome.border,
                        allowRuleBorderRouting = tintedChrome.allowRuleBorderRouting,
                    ),
                )

                val (tintedStyle, tintedPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    shape = look.cardShape,
                    containerColor = tintedContainer,
                    contentColor = cs.onSurface,
                    border = tintedChrome.border,
                    useDefaultBorder = tintedChrome.useDefaultBorder,
                    allowSurfaceTreatment = false,
                    allowRuleBorderRouting = tintedChrome.allowRuleBorderRouting,
                )
                assertNull(
                    "${palette.key} (hc=$highContrast) tinted Art Deco card must route border to rule, not 4-sided box",
                    tintedPolicy.surfaceBorder,
                )

                val tintedRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = tintedChrome.useDefaultBorder,
                    border = tintedChrome.border,
                    borderColor = null,
                    containerColor = tintedStyle.containerColor,
                    colorScheme = cs,
                    allowRuleBorderRouting = tintedChrome.allowRuleBorderRouting,
                    hostBackdropColor = hudBackdrop,
                )
                assertTrue(tintedRule.topRuleWidth > 0.dp)
                val ratioVsContainer = ColorContrast.contrastRatio(tintedRule.ruleColor, tintedStyle.containerColor)
                assertTrue(
                    "${palette.key} (hc=$highContrast) tinted opaque hairline contrast vs container $ratioVsContainer < $minFloor",
                    ratioVsContainer + 0.01 >= minFloor,
                )

                // 3. Tinted border on a transparent container checks contrast against hudBackdrop
                val transparentTintedRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = tintedChrome.useDefaultBorder,
                    border = tintedChrome.border,
                    borderColor = null,
                    containerColor = Color.Transparent,
                    colorScheme = cs,
                    allowRuleBorderRouting = tintedChrome.allowRuleBorderRouting,
                    hostBackdropColor = hudBackdrop,
                )
                assertTrue(transparentTintedRule.topRuleWidth > 0.dp)
                val ratioVsBackdrop = ColorContrast.contrastRatio(transparentTintedRule.ruleColor, effectiveHudBackdrop)
                assertTrue(
                    "${palette.key} (hc=$highContrast) tinted transparent hairline contrast vs backdrop $ratioVsBackdrop < $minFloor",
                    ratioVsBackdrop + 0.01 >= minFloor,
                )
            }
        }
    }

    @Test
    fun resolveThemedSurfaceRuleStyleClampsAgainstBackdropWhenTransparent() {
        val pack = LayoutPacks.RULE_RAIL
        val palette = Palettes.ALL.first()
        val lowContrastLightBackdrop = Color(0xFFF5F2EA)
        val lowContrastDarkBackdrop = Color(0xFF14161A)

        for (highContrast in listOf(false, true)) {
            val minFloor = ColorContrast.chromeFloor(highContrast)
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
            val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

            // Without backdropColor, default behavior returns look.headerDividerColor unchanged.
            val defaultRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = null,
                borderColor = null,
                containerColor = Color.Transparent,
                colorScheme = cs,
                allowRuleBorderRouting = true,
            )
            assertEquals(look.headerDividerColor, defaultRule.ruleColor)

            // With a light backdrop that would otherwise wash out a light tint, ruleColor is clamped.
            val lightBackdropTintedRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = BorderStroke(1.dp, Color(0xFFEAE6DC)),
                borderColor = null,
                containerColor = Color.Transparent,
                colorScheme = cs,
                allowRuleBorderRouting = true,
                hostBackdropColor = lowContrastLightBackdrop,
            )
            val lightRatio = ColorContrast.contrastRatio(lightBackdropTintedRule.ruleColor, lowContrastLightBackdrop)
            assertTrue(
                "Tinted hairline on light backdrop must meet $minFloor:1 (was $lightRatio)",
                lightRatio + 0.01 >= minFloor,
            )

            // With a dark backdrop that would otherwise hide a dark tint, ruleColor is clamped.
            val darkBackdropTintedRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = BorderStroke(1.dp, Color(0xFF1D2026)),
                borderColor = null,
                containerColor = Color.Transparent,
                colorScheme = cs,
                allowRuleBorderRouting = true,
                hostBackdropColor = lowContrastDarkBackdrop,
            )
            val darkRatio = ColorContrast.contrastRatio(darkBackdropTintedRule.ruleColor, lowContrastDarkBackdrop)
            assertTrue(
                "Tinted hairline on dark backdrop must meet $minFloor:1 (was $darkRatio)",
                darkRatio + 0.01 >= minFloor,
            )
        }
    }

    @Test
    fun fallbackBorderStrokeClampsOpaqueBordersAgainstContainerAndBackdropAcrossAllPalettes() {
        for (pack in listOf(LayoutPacks.RULE_RAIL, LayoutPacks.DEFAULT)) {
            for (highContrast in listOf(false, true)) {
                val minFloor = ColorContrast.chromeFloor(highContrast)
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

                    // Highlighted badge tile (useBadgeShape = true) in RULE_RAIL, or standard card in DEFAULT
                    val useBadgeShape = pack == LayoutPacks.RULE_RAIL
                    val containerColor = cs.surfaceContainer
                    val backdropColor = cs.surfaceContainerLow
                    val chrome = resolveThemedTelemetryCardChromeSpec(
                        pack = pack,
                        look = look,
                        colorScheme = cs,
                        useBadgeShape = useBadgeShape,
                        containerColor = containerColor,
                        accentColor = cs.primary,
                        borderColor = null,
                        showBorder = true,
                        backdropColor = backdropColor,
                        highContrast = highContrast,
                    )
                    assertFalse(chrome.useDefaultBorder)
                    assertFalse(chrome.allowRuleBorderRouting)
                    val borderColor = (chrome.border?.brush as? SolidColor)?.value
                    assertNotNull("${palette.key} fallback telemetry border must be non-null", borderColor)

                    val ratioVsContainer = ColorContrast.contrastRatio(borderColor!!, containerColor)
                    val ratioVsBackdrop = ColorContrast.contrastRatio(borderColor, backdropColor)
                    assertTrue(
                        "${pack.key}/${palette.key} (hc=$highContrast) border vs container $ratioVsContainer < $minFloor",
                        ratioVsContainer + 0.01 >= minFloor,
                    )
                    assertTrue(
                        "${pack.key}/${palette.key} (hc=$highContrast) border vs backdrop $ratioVsBackdrop < $minFloor",
                        ratioVsBackdrop + 0.01 >= minFloor,
                    )
                }
            }
        }
    }

    @Test
    fun preservesPipBoyCyberpunkAndShowBorderFalseSuppression() {
        val palette = Palettes.ALL.first()

        // Pip-Boy preserves corner brackets and explicit border without rule routing
        val pipBoyCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
        val pipBoyExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = false)
        val pipBoyLook = LookResolver.resolve(LayoutPacks.PIP_BOY, pipBoyCs, pipBoyExtra, highContrast = false)
        val pipBoyChrome = resolveThemedTelemetryCardChromeSpec(
            pack = LayoutPacks.PIP_BOY,
            look = pipBoyLook,
            colorScheme = pipBoyCs,
            useBadgeShape = false,
            containerColor = pipBoyCs.surfaceContainerLow,
            accentColor = pipBoyCs.primary,
            borderColor = null,
            showBorder = true,
            backdropColor = pipBoyLook.cardContrastSurface,
            highContrast = false,
        )
        assertNotNull(pipBoyChrome.pipBoyBorderColor)
        assertNull(pipBoyChrome.cyberpunkCardColors)
        assertNotNull(pipBoyChrome.border)
        assertFalse(pipBoyChrome.useDefaultBorder)
        assertFalse(pipBoyChrome.allowRuleBorderRouting)

        // Cyberpunk preserves wireframe border and corner ticks without rule routing
        val cyberCs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK, highContrast = false)
        val cyberExtra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, highContrast = false)
        val cyberLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberCs, cyberExtra, highContrast = false)
        val cyberChrome = resolveThemedTelemetryCardChromeSpec(
            pack = LayoutPacks.CYBERPUNK,
            look = cyberLook,
            colorScheme = cyberCs,
            useBadgeShape = false,
            containerColor = cyberCs.surfaceContainerLow,
            accentColor = cyberCs.primary,
            borderColor = null,
            showBorder = true,
            backdropColor = cyberLook.cardContrastSurface,
            highContrast = false,
        )
        assertNull(cyberChrome.pipBoyBorderColor)
        assertNotNull(cyberChrome.cyberpunkCardColors)
        assertNull(cyberChrome.stargateCardColors)
        assertNotNull(cyberChrome.border)
        assertFalse(cyberChrome.useDefaultBorder)
        assertFalse(cyberChrome.allowRuleBorderRouting)

        // Stargate Command preserves tactical corner brackets and contrast-verified border without rule routing
        for (highContrast in listOf(false, true)) {
            val stargateCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = highContrast)
            val stargateExtra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, highContrast = highContrast)
            val stargateLook = LookResolver.resolve(
                LayoutPacks.STARGATE,
                stargateCs,
                stargateExtra,
                highContrast = highContrast,
            )
            for (showBorder in listOf(true, false)) {
                val useBadgeShape = !showBorder
                val expectedChamferRole = if (useBadgeShape) ChamferSurfaceRole.BADGE else ChamferSurfaceRole.CARD
                val expectedChamferSize = if (useBadgeShape) 4.dp else 6.dp
                val stargateChrome = resolveThemedTelemetryCardChromeSpec(
                    pack = LayoutPacks.STARGATE,
                    look = stargateLook,
                    colorScheme = stargateCs,
                    useBadgeShape = useBadgeShape,
                    containerColor = stargateCs.surfaceContainerLow,
                    accentColor = stargateCs.primary,
                    borderColor = null,
                    showBorder = showBorder,
                    backdropColor = stargateLook.cardContrastSurface,
                    highContrast = highContrast,
                )
                assertNull(stargateChrome.pipBoyBorderColor)
                assertNull(stargateChrome.cyberpunkCardColors)
                assertNotNull(stargateChrome.stargateCardColors)
                assertNotNull(stargateChrome.border)
                assertEquals(
                    expectedChamferSize,
                    resolveChamferCutSize(LayoutPacks.STARGATE, expectedChamferRole),
                )
                assertEquals(expectedChamferSize, stargateChrome.stargateChamferSize)
                if (highContrast) {
                    assertTrue(
                        "Expected Stargate high-contrast stroke >= 2.dp, got ${stargateChrome.stargateStrokeWidth}",
                        stargateChrome.stargateStrokeWidth >= 2.dp,
                    )
                }
                assertEquals(
                    stargateLook.cornerTickStrokeWidth(
                        baseWidth = LayoutPacks.STARGATE.borderWidth.coerceAtLeast(1.dp),
                        highContrast = highContrast,
                    ),
                    stargateChrome.stargateStrokeWidth,
                )
                assertFalse(stargateChrome.useDefaultBorder)
                assertFalse(stargateChrome.allowRuleBorderRouting)
            }
        }

        // showBorder = false suppresses both 4-sided border and hairline rules in Art Deco
        val ruleCs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL, highContrast = false)
        val ruleExtra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, highContrast = false)
        val ruleLook = LookResolver.resolve(LayoutPacks.RULE_RAIL, ruleCs, ruleExtra, highContrast = false)
        val suppressedChrome = resolveThemedTelemetryCardChromeSpec(
            pack = LayoutPacks.RULE_RAIL,
            look = ruleLook,
            colorScheme = ruleCs,
            useBadgeShape = false,
            containerColor = ruleCs.surfaceContainerLow,
            accentColor = ruleCs.primary,
            borderColor = null,
            showBorder = false,
            backdropColor = ruleLook.cardContrastSurface,
            highContrast = false,
        )
        assertNull(suppressedChrome.border)
        assertFalse(suppressedChrome.useDefaultBorder)
        assertFalse(suppressedChrome.allowRuleBorderRouting)
        val suppressedRule = resolveThemedSurfaceRuleStyle(
            look = ruleLook,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = suppressedChrome.useDefaultBorder,
            border = suppressedChrome.border,
            borderColor = null,
            containerColor = Color.Transparent,
            colorScheme = ruleCs,
            allowRuleBorderRouting = suppressedChrome.allowRuleBorderRouting,
            hostBackdropColor = ruleLook.cardContrastSurface,
        )
        assertEquals(0.dp, suppressedRule.topRuleWidth)
        assertEquals(0.dp, suppressedRule.bottomRuleWidth)
    }

    @Test
    fun pressQuietTileBottomRulesMeetChromeContrastFloorAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val press = LayoutPacks.PRESS
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, press, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, press, cs, highContrast = highContrast)
                val look = LookResolver.resolve(press, cs, extra, highContrast = highContrast)
                val tag = "${palette.key}/press/hc=$highContrast"

                val tileContainer = resolveThemedSurfaceContainerColor(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainerLow,
                )
                val surfaceRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.TILE,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = null,
                    containerColor = tileContainer,
                    colorScheme = cs,
                )
                val cardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    containerColor = tileContainer,
                    colorScheme = cs,
                    useDefaultBorder = true,
                )

                val contrastBg = if (tileContainer == Color.Transparent) {
                    cs.surface
                } else {
                    tileContainer.copy(alpha = 1f)
                }

                for ((ruleName, ruleStyle) in listOf("surfaceRule" to surfaceRule, "cardRule" to cardRule)) {
                    if (highContrast) {
                        if (ruleStyle.bottomRuleWidth < 2.dp) {
                            failures += "$tag $ruleName bottomRuleWidth=${ruleStyle.bottomRuleWidth} < 2.dp"
                        }
                    } else {
                        if (ruleStyle.bottomRuleWidth != 1.dp) {
                            failures += "$tag $ruleName bottomRuleWidth=${ruleStyle.bottomRuleWidth} != 1.dp"
                        }
                    }
                    val ratio = ColorContrast.contrastRatio(ruleStyle.ruleColor, contrastBg)
                    if (ratio < look.chromeFloor - epsilon) {
                        failures += "$tag $ruleName contrast ${"%.2f".format(ratio)} < ${look.chromeFloor}"
                    }
                }
            }
        }

        assertTrue(
            "Press QUIET TILE rule contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveStargateTacticalStrokeWidthPreservesStandardWidthsAndEnforces2dpInHighContrast() {
        assertEquals(1.dp, resolveStargateTacticalStrokeWidth(highContrast = false, baseWidth = 1.dp))
        assertEquals(1.25.dp, resolveStargateTacticalStrokeWidth(highContrast = false, baseWidth = 1.25.dp))
        assertEquals(1.5.dp, resolveStargateTacticalStrokeWidth(highContrast = false, baseWidth = 1.5.dp))
        assertEquals(2.5.dp, resolveStargateTacticalStrokeWidth(highContrast = false, baseWidth = 2.5.dp))

        assertEquals(2.dp, resolveStargateTacticalStrokeWidth(highContrast = true, baseWidth = 1.dp))
        assertEquals(2.dp, resolveStargateTacticalStrokeWidth(highContrast = true, baseWidth = 1.25.dp))
        assertEquals(2.dp, resolveStargateTacticalStrokeWidth(highContrast = true, baseWidth = 1.5.dp))
        assertEquals(2.5.dp, resolveStargateTacticalStrokeWidth(highContrast = true, baseWidth = 2.5.dp))
    }

    @Test
    fun resolveThemedTelemetryCardChromeSpecScalesStargateStrokeWidthTo2dpInHighContrast() {
        val palette = Palettes.byKey("stargate_atlantis")
        val stdCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.STARGATE, stdCs, stdExtra, highContrast = false)

        val stdSpec = resolveThemedTelemetryCardChromeSpec(
            pack = LayoutPacks.STARGATE,
            look = stdLook,
            colorScheme = stdCs,
            useBadgeShape = false,
            containerColor = stdCs.surfaceContainerLow,
            accentColor = stdCs.primary,
            borderColor = null,
            showBorder = true,
            backdropColor = stdLook.cardContrastSurface,
            highContrast = false,
        )
        assertEquals(LayoutPacks.STARGATE.borderWidth.coerceAtLeast(1.dp), stdSpec.stargateStrokeWidth)

        // Live LocalHighContrastEnabled toggle while look.highContrast is still false
        val liveHcSpec = resolveThemedTelemetryCardChromeSpec(
            pack = LayoutPacks.STARGATE,
            look = stdLook,
            colorScheme = stdCs,
            useBadgeShape = false,
            containerColor = stdCs.surfaceContainerLow,
            accentColor = stdCs.primary,
            borderColor = null,
            showBorder = true,
            backdropColor = stdLook.cardContrastSurface,
            highContrast = true,
        )
        assertTrue(
            "Expected stargateStrokeWidth >= 2.dp in live High Contrast mode, got ${liveHcSpec.stargateStrokeWidth}",
            liveHcSpec.stargateStrokeWidth >= 2.dp,
        )
        assertEquals(liveHcSpec.cyberpunkTickStrokeWidth, liveHcSpec.stargateStrokeWidth)

        // Theme-level High Contrast mode
        val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, scheme = hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.STARGATE, hcCs, hcExtra, highContrast = true)
        val hcSpec = resolveThemedTelemetryCardChromeSpec(
            pack = LayoutPacks.STARGATE,
            look = hcLook,
            colorScheme = hcCs,
            useBadgeShape = false,
            containerColor = hcCs.surfaceContainerLow,
            accentColor = hcCs.primary,
            borderColor = null,
            showBorder = true,
            backdropColor = hcLook.cardContrastSurface,
            highContrast = true,
        )
        assertTrue(
            "Expected stargateStrokeWidth >= 2.dp in theme High Contrast mode, got ${hcSpec.stargateStrokeWidth}",
            hcSpec.stargateStrokeWidth >= 2.dp,
        )
        assertEquals(hcSpec.cyberpunkTickStrokeWidth, hcSpec.stargateStrokeWidth)
    }
}
