package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HostBackdropContrastComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun all64PalettesArtDecoDividerAndRuleBordersAndBannersPassWcagContrastOnHostBackdrops() {
        assertEquals(64, Palettes.ALL.size)
        val dividerFailures = mutableListOf<String>()
        val ruleAndBannerFailures = mutableListOf<String>()
        val rulePacks = listOf(LayoutPacks.RULE_RAIL, LayoutPacks.SWISS, LayoutPacks.PRESS)

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val decoCs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL, highContrast = highContrast)
                val decoExtra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, highContrast = highContrast)
                val decoLook = LookResolver.resolve(
                    LayoutPacks.RULE_RAIL,
                    decoCs,
                    decoExtra,
                    palette.effects,
                    highContrast = highContrast,
                )
                val dividerFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
                val elevatedHosts = listOf(
                    "panelSurface" to decoLook.panelSurface,
                    "surfaceContainer" to decoCs.surfaceContainer,
                    "surfaceContainerHigh" to decoCs.surfaceContainerHigh,
                    "surfaceContainerHighest" to decoCs.surfaceContainerHighest,
                )
                for ((hostName, containerColor) in elevatedHosts) {
                    val effectiveBackdrop = resolveEffectiveHostBackdropColor(
                        containerColor = containerColor,
                        parentBackdropColor = null,
                        fallbackSurface = decoCs.surface,
                    )
                    val style = resolveArtDecoMetallicStyle(
                        metallic = palette.effects?.metallic,
                        fallbackAccent = decoCs.primary,
                        highContrast = highContrast,
                        surfaceBackground = effectiveBackdrop,
                    )
                    val solidRatio = ColorContrast.contrastRatio(style.solidColor, effectiveBackdrop)
                    val subtleRatio = ColorContrast.contrastRatio(style.subtleColor, effectiveBackdrop)
                    val minStopRatio = style.gradientStops.minOf { stop ->
                        ColorContrast.contrastRatio(stop, effectiveBackdrop)
                    }
                    if (solidRatio < dividerFloor - 0.01) {
                        dividerFailures += "${palette.key}/hc=$highContrast/$hostName solid=${"%.2f".format(solidRatio)} < $dividerFloor"
                    }
                    if (subtleRatio < dividerFloor - 0.01) {
                        dividerFailures += "${palette.key}/hc=$highContrast/$hostName subtle=${"%.2f".format(subtleRatio)} < $dividerFloor"
                    }
                    if (minStopRatio < dividerFloor - 0.01) {
                        dividerFailures += "${palette.key}/hc=$highContrast/$hostName stop=${"%.2f".format(minStopRatio)} < $dividerFloor"
                    }
                }

                for (pack in rulePacks) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val hosts = listOf(
                        "surfaceContainer" to cs.surfaceContainer,
                        "surfaceContainerHigh" to cs.surfaceContainerHigh,
                        "surfaceContainerHighest" to cs.surfaceContainerHighest,
                        "errorContainer" to cs.errorContainer,
                    )
                    for ((hostName, hostBackdrop) in hosts) {
                        val surfaceRule = resolveThemedSurfaceRuleStyle(
                            look = look,
                            role = ThemedSurfaceRole.CARD,
                            useDefaultBorder = true,
                            border = null,
                            borderColor = null,
                            containerColor = Color.Transparent,
                            colorScheme = cs,
                            hostBackdropColor = hostBackdrop,
                        )
                        val surfaceRuleRatio = ColorContrast.contrastRatio(surfaceRule.ruleColor, hostBackdrop)
                        if (surfaceRuleRatio < look.chromeFloor - 0.01) {
                            ruleAndBannerFailures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName surfaceRule=${"%.2f".format(surfaceRuleRatio)} < ${look.chromeFloor}"
                        }

                        val cardRule = resolveThemedCardRuleStyle(
                            look = look,
                            accentBarColor = null,
                            containerColor = Color.Transparent,
                            colorScheme = cs,
                            useDefaultBorder = true,
                            border = null,
                            borderColor = null,
                            hostBackdropColor = hostBackdrop,
                        )
                        val cardRuleRatio = ColorContrast.contrastRatio(cardRule.ruleColor, hostBackdrop)
                        if (cardRuleRatio < look.chromeFloor - 0.01) {
                            ruleAndBannerFailures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName cardRule=${"%.2f".format(cardRuleRatio)} < ${look.chromeFloor}"
                        }

                        for (tone in StatusBadgeTone.entries) {
                            val bannerStyle = resolveThemedInlineStatusBannerStyle(
                                tone = tone,
                                look = look,
                                colorScheme = cs,
                                linkpointColors = extra,
                                hostBackdropColor = hostBackdrop,
                            )
                            val normalizedContainer = resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = bannerStyle.role,
                                containerColor = bannerStyle.containerColor,
                            )
                            val effectiveBannerBg = resolveEffectiveHostBackdropColor(
                                containerColor = normalizedContainer,
                                parentBackdropColor = hostBackdrop,
                                fallbackSurface = cs.surface,
                            )
                            val textRatio = ColorContrast.contrastRatio(bannerStyle.contentColor, effectiveBannerBg)
                            val iconRatio = ColorContrast.contrastRatio(bannerStyle.iconTint, effectiveBannerBg)
                            if (textRatio < look.textFloor - 0.01) {
                                ruleAndBannerFailures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName/$tone text=${"%.2f".format(textRatio)} < ${look.textFloor}"
                            }
                            if (iconRatio < look.chromeFloor - 0.01) {
                                ruleAndBannerFailures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName/$tone icon=${"%.2f".format(iconRatio)} < ${look.chromeFloor}"
                            }
                            val bannerRule = resolveThemedSurfaceRuleStyle(
                                look = look,
                                role = bannerStyle.role,
                                useDefaultBorder = true,
                                border = null,
                                borderColor = bannerStyle.borderColor,
                                containerColor = normalizedContainer,
                                colorScheme = cs,
                                hostBackdropColor = hostBackdrop,
                            )
                            val ruleRatio = ColorContrast.contrastRatio(bannerRule.ruleColor, effectiveBannerBg)
                            if (ruleRatio < look.chromeFloor - 0.01) {
                                ruleAndBannerFailures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName/$tone rule=${"%.2f".format(ruleRatio)} < ${look.chromeFloor}"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Art Deco divider contrast failures (${dividerFailures.size}):\n${dividerFailures.take(20).joinToString("\n")}",
            dividerFailures.isEmpty(),
        )
        assertTrue(
            "Rule border / inline banner contrast failures (${ruleAndBannerFailures.size}):\n${ruleAndBannerFailures.take(20).joinToString("\n")}",
            ruleAndBannerFailures.isEmpty(),
        )
    }

    @Test
    fun themedContainersPropagateBackdropAndCalibrateNestedErrorBannerInCompose() {
        var panelBackdrop: Color? = null
        var expectedPanelBackdrop = Color.Unspecified
        var nestedTransparentBackdrop: Color? = null
        var cardBackdrop: Color? = null
        var clickableBackdrop: Color? = null
        var neutralCardContrastLocal: Color? = Color.Magenta
        var expectedHigh = Color.Unspecified
        var expectedHighest = Color.Unspecified

        val observedBannerTextColors = mutableMapOf<Boolean, Color>()
        val observedBannerBackdrops = mutableMapOf<Boolean, Color>()
        val observedFloors = mutableMapOf<Boolean, Double>()
        val observedErrorContrastLocals = mutableMapOf<Boolean, Color?>()
        val expectedErrorContrastLocals = mutableMapOf<Boolean, Color>()

        composeRule.setContent {
            Column(modifier = Modifier.width(320.dp)) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    expectedPanelBackdrop = resolveEffectiveHostBackdropColor(
                        containerColor = look.panelSurface,
                        parentBackdropColor = null,
                        fallbackSurface = cs.surface,
                    )
                    expectedHigh = cs.surfaceContainerHigh.copy(alpha = 1f)
                    expectedHighest = cs.surfaceContainerHighest.copy(alpha = 1f)

                    ThemedToolPanel(
                        title = "Controls",
                        onClose = {},
                    ) {
                        panelBackdrop = LocalThemedSurfaceBackdropColor.current
                        ThemedSectionTitle(
                            title = "Panel Section",
                            modifier = Modifier.testTag("host_backdrop_section_title"),
                        )
                        ThemedSurface(
                            containerColor = cs.surfaceContainerHigh,
                            allowNeutralCardFillNormalization = false,
                        ) {
                            ThemedSurface(containerColor = Color.Transparent) {
                                nestedTransparentBackdrop = LocalThemedSurfaceBackdropColor.current
                                ArtDecoRuleHeaderDivider(
                                    modifier = Modifier.testTag("host_backdrop_transparent_divider"),
                                )
                            }
                        }
                        ThemedCard(
                            containerColor = cs.surfaceContainerHighest,
                            allowNeutralCardFillNormalization = false,
                        ) {
                            cardBackdrop = LocalThemedSurfaceBackdropColor.current
                            neutralCardContrastLocal = LocalThemedContainerContrastColor.current
                            Text("Elevated Card")
                        }
                        ThemedClickableSurface(
                            onClick = {},
                            color = cs.surfaceContainerHigh,
                            allowNeutralCardFillNormalization = false,
                        ) {
                            clickableBackdrop = LocalThemedSurfaceBackdropColor.current
                            Text("Elevated Clickable")
                        }
                    }
                }

                for (highContrast in listOf(false, true)) {
                    LinkpointTheme(
                        palette = Palettes.byKey("deco"),
                        layout = LayoutPacks.RULE_RAIL,
                        highContrastOverride = highContrast,
                    ) {
                        val cs = MaterialTheme.colorScheme
                        val look = LocalLinkpointLook.current
                        expectedErrorContrastLocals[highContrast] = cs.onErrorContainer
                        observedFloors[highContrast] = look.textFloor

                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            observedErrorContrastLocals[highContrast] = LocalThemedContainerContrastColor.current
                            val bannerSurface = resolveThemedInlineStatusBannerSurfaceStyle(
                                tone = StatusBadgeTone.ERROR,
                                look = look,
                                colorScheme = cs,
                                linkpointColors = LocalLinkpoint.current,
                            )
                            observedBannerBackdrops[highContrast] = resolveEffectiveHostBackdropColor(
                                containerColor = bannerSurface.containerColor,
                                parentBackdropColor = LocalThemedSurfaceBackdropColor.current,
                                fallbackSurface = cs.surface,
                            )
                            ThemedInlineStatusBanner(
                                message = "Teleport failed ($highContrast)",
                                tone = StatusBadgeTone.ERROR,
                                modifier = Modifier.testTag("host_backdrop_error_banner_hc_$highContrast"),
                                trailingAction = {
                                    observedBannerTextColors[highContrast] = LocalContentColor.current
                                    Text("Retry")
                                },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(expectedPanelBackdrop, panelBackdrop)
        assertEquals(expectedHigh, nestedTransparentBackdrop)
        assertEquals(expectedHighest, cardBackdrop)
        assertEquals(expectedHigh, clickableBackdrop)
        assertNull(neutralCardContrastLocal)
        val _ = composeRule.onNodeWithTag("host_backdrop_section_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("host_backdrop_transparent_divider").assertIsDisplayed()

        for (highContrast in listOf(false, true)) {
            val _ = composeRule.onNodeWithTag("host_backdrop_error_banner_hc_$highContrast").assertIsDisplayed()
            assertEquals(expectedErrorContrastLocals[highContrast], observedErrorContrastLocals[highContrast])
            val textColor = requireNotNull(observedBannerTextColors[highContrast])
            val effectiveBg = requireNotNull(observedBannerBackdrops[highContrast])
            val floor = requireNotNull(observedFloors[highContrast])
            val ratio = ColorContrast.contrastRatio(textColor, effectiveBg)
            assertTrue(
                "deco hc=$highContrast ERROR banner inside errorContainer contrast $ratio < $floor",
                ratio >= floor - 0.01,
            )
        }
    }

    @Test
    fun frostedHostInlineStatusBannerPreservesFrostedEnvelopeClamping() {
        val palette = Palettes.byKey("liquid_glass_dark")
        val pack = LayoutPacks.LIQUID_GLASS
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
        val rawLook = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = false)
        val frostedSpec = resolveFrostedSurfaceTreatment(
            resolvedContainer = rawLook.cardSurface,
            isLight = extra.isLight,
            colorScheme = cs,
            rawContentColor = rawLook.liquidGlassForeground,
            overlayColor = if (rawLook.paletteOverlayEnabled) rawLook.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (rawLook.paletteOverlayEnabled) rawLook.paletteOverlayOpacity else 0f,
            overlayBlendMode = rawLook.paletteOverlayBlendMode,
            minTextContrast = rawLook.textFloor,
            minChromeContrast = rawLook.chromeFloor,
        )
        val frostedLook = calibrateFrostedControlLook(
            look = rawLook,
            frostedSpec = frostedSpec,
            colorScheme = cs,
        )
        assertTrue(frostedLook.frostedCardEnvelope.isNotEmpty())

        for (tone in StatusBadgeTone.entries) {
            val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                tone = tone,
                look = frostedLook,
                colorScheme = cs,
                linkpointColors = extra,
            )
            val withoutBackdrop = resolveThemedInlineStatusBannerForegroundColors(
                tone = tone,
                look = frostedLook,
                colorScheme = cs,
                linkpointColors = extra,
                inFrostedHost = true,
                containerColor = surfaceStyle.containerColor,
                hostBackdropColor = null,
            )
            val withBackdrop = resolveThemedInlineStatusBannerForegroundColors(
                tone = tone,
                look = frostedLook,
                colorScheme = cs,
                linkpointColors = extra,
                inFrostedHost = true,
                containerColor = surfaceStyle.containerColor,
                hostBackdropColor = cs.errorContainer,
            )
            assertEquals(
                "Frosted host envelope clamping must be preserved for $tone regardless of hostBackdropColor",
                withoutBackdrop,
                withBackdrop,
            )
        }
    }
}
