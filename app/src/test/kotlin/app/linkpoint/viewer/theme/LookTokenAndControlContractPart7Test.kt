package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.NotificationAlertSeverity
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.calibrateFrostedControlLook
import app.linkpoint.viewer.ui.components.resolveEditorialControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveEditorialRadioBorderWidth
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedTabColors
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import app.linkpoint.viewer.ui.lcarsWireframeElbowColors
import app.linkpoint.viewer.ui.resolveImComposeResidentShapeTokens
import app.linkpoint.viewer.ui.resolveNotificationCardSurfaceStyle
import app.linkpoint.viewer.ui.resolveRadarCardBorderStyle
import app.linkpoint.viewer.ui.shouldEmitFloaterHeaderDivider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LookTokenAndControlContractPart7Test : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allPalettesAndLayoutsMeetHudOverlayCompositedContrastInStandardAndHighContrastModes() {
        val opaqueBorderPackKeys = setOf(
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.CYBERPUNK.key,
            LayoutPacks.TERMINAL.key,
        )
        val lowContrastCustomBase = Color(0xFF777777)
        var checkedStandardPairs = 0
        var checkedHighContrastPairs = 0
        var preservedTranslucentBorderPairs = 0
        val failures = mutableListOf<String>()

        fun worstCaseBackgrounds(surface: Color): List<Pair<String, Color>> = if (surface.alpha >= 1f) {
            listOf("opaque" to surface.copy(alpha = 1f))
        } else {
            listOf(
                "black" to ColorContrast.compositeOver(surface, Color.Black),
                "white" to ColorContrast.compositeOver(surface, Color.White),
            )
        }

        for (pack in LayoutPacks.ALL) {
            for (palette in Palettes.ALL) {
                val label = "${pack.key}/${palette.key}"

                // --- Standard mode (highContrast = false) ---
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = false)
                checkedStandardPairs++

                val overlaySurface = scheme.hudOverlaySurface(look)
                val overlayBgs = worstCaseBackgrounds(overlaySurface)
                val overlayBorder = scheme.hudOverlayBorderColor(look)
                if (overlayBorder.alpha < look.hudOverlayBorderAlpha - 0.0001f || overlayBorder.alpha > 1.0f) {
                    failures += "$label [std]: hudOverlayBorderColor alpha ${overlayBorder.alpha} outside [${look.hudOverlayBorderAlpha}, 1.0]"
                }
                if (pack.key in opaqueBorderPackKeys && overlayBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [std]: opaque pack hudOverlayBorderColor alpha ${overlayBorder.alpha} != 1.0"
                }
                if (pack.key !in opaqueBorderPackKeys && overlayBorder.alpha < 1.0f - 0.0001f) {
                    preservedTranslucentBorderPairs++
                }
                val noGlassBorder = scheme.hudOverlayBorderColor(look, glassEnabled = false)
                if (noGlassBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [std]: glassEnabled=false hudOverlayBorderColor alpha ${noGlassBorder.alpha} != 1.0"
                }
                for ((bgName, bg) in overlayBgs) {
                    val ratio = ColorContrast.compositedContrastRatio(overlayBorder, bg)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: hudOverlayBorderColor over $bgName ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                val customSurface = scheme.surfaceContainerHigh.copy(alpha = look.hudOverlaySurfaceAlpha)
                val customBgs = worstCaseBackgrounds(customSurface)
                val customOverlayBorder = scheme.hudOverlayBorderColor(
                    look = look,
                    baseColor = scheme.primary,
                    surfaceBackground = customSurface,
                )
                for ((bgName, bg) in customBgs) {
                    val ratio = ColorContrast.compositedContrastRatio(customOverlayBorder, bg)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: custom hudOverlayBorderColor over $bgName ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                val recessedSurface = scheme.hudRecessedOverlaySurface(look)
                val recessedBgs = worstCaseBackgrounds(recessedSurface)
                val recessedBorder = scheme.hudRecessedOverlayBorderColor(look)
                val recessedContent = scheme.hudRecessedOverlayContentColor(look)
                val customRecessedBorder = scheme.hudRecessedOverlayBorderColor(
                    look = look,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = customSurface,
                )
                val customRecessedContent = scheme.hudRecessedOverlayContentColor(
                    look = look,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = customSurface,
                )
                for ((bgName, bg) in recessedBgs) {
                    val borderRatio = ColorContrast.compositedContrastRatio(recessedBorder, bg)
                    if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                    }
                    val contentRatio = ColorContrast.contrastRatio(recessedContent, bg)
                    if (contentRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$label [std]: hudRecessedOverlayContentColor over $bgName ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                    }
                }
                for ((bgName, bg) in customBgs) {
                    val borderRatio = ColorContrast.compositedContrastRatio(customRecessedBorder, bg)
                    if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: custom hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                    }
                    val contentRatio = ColorContrast.contrastRatio(customRecessedContent, bg)
                    if (contentRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$label [std]: custom hudRecessedOverlayContentColor over $bgName ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                    }
                }

                // --- High-contrast mode (highContrast = true) ---
                val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcScheme)
                val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
                checkedHighContrastPairs++

                val hcOverlaySurface = hcScheme.hudOverlaySurface(hcLook)
                val hcOverlayBgs = worstCaseBackgrounds(hcOverlaySurface)
                val hcOverlayBorder = hcScheme.hudOverlayBorderColor(hcLook)
                if (hcOverlayBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [hc]: hudOverlayBorderColor alpha ${hcOverlayBorder.alpha} != 1.0"
                }
                for ((bgName, bg) in hcOverlayBgs) {
                    val ratio = ColorContrast.compositedContrastRatio(hcOverlayBorder, bg)
                    if (ratio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: hudOverlayBorderColor over $bgName ${"%.2f".format(ratio)}:1 < 4.5:1"
                    }
                }

                val hcRecessedSurface = hcScheme.hudRecessedOverlaySurface(hcLook)
                val hcRecessedBgs = worstCaseBackgrounds(hcRecessedSurface)
                val hcRecessedBorder = hcScheme.hudRecessedOverlayBorderColor(hcLook)
                val hcRecessedContent = hcScheme.hudRecessedOverlayContentColor(hcLook)
                if (hcRecessedBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [hc]: hudRecessedOverlayBorderColor alpha ${hcRecessedBorder.alpha} != 1.0"
                }
                for ((bgName, bg) in hcRecessedBgs) {
                    val borderRatio = ColorContrast.compositedContrastRatio(hcRecessedBorder, bg)
                    if (borderRatio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(borderRatio)}:1 < 4.5:1"
                    }
                    val contentRatio = ColorContrast.contrastRatio(hcRecessedContent, bg)
                    if (contentRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "$label [hc]: hudRecessedOverlayContentColor over $bgName ${"%.2f".format(contentRatio)}:1 < 7.0:1"
                    }
                }

                val hcCustomSurface = hcScheme.surfaceContainerHigh.copy(alpha = hcLook.hudOverlaySurfaceAlpha)
                val hcCustomBgs = worstCaseBackgrounds(hcCustomSurface)
                val hcCustomOverlayBorder = hcScheme.hudOverlayBorderColor(
                    look = hcLook,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = hcCustomSurface,
                )
                val hcCustomRecessedBorder = hcScheme.hudRecessedOverlayBorderColor(
                    look = hcLook,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = hcCustomSurface,
                )
                val hcCustomRecessedContent = hcScheme.hudRecessedOverlayContentColor(
                    look = hcLook,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = hcCustomSurface,
                )
                for ((bgName, bg) in hcCustomBgs) {
                    val overlayRatio = ColorContrast.compositedContrastRatio(hcCustomOverlayBorder, bg)
                    if (overlayRatio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: custom hudOverlayBorderColor over $bgName ${"%.2f".format(overlayRatio)}:1 < 4.5:1"
                    }
                    val recessedBorderRatio = ColorContrast.compositedContrastRatio(hcCustomRecessedBorder, bg)
                    if (recessedBorderRatio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: custom hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(recessedBorderRatio)}:1 < 4.5:1"
                    }
                    val recessedContentRatio = ColorContrast.contrastRatio(hcCustomRecessedContent, bg)
                    if (recessedContentRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "$label [hc]: custom hudRecessedOverlayContentColor over $bgName ${"%.2f".format(recessedContentRatio)}:1 < 7.0:1"
                    }
                }
            }
        }

        assertEquals(
            "Expected all 64 palettes x 21 layouts checked in standard mode",
            Palettes.ALL.size * LayoutPacks.ALL.size,
            checkedStandardPairs,
        )
        assertEquals(
            "Expected all 64 palettes x 21 layouts checked in high-contrast mode",
            Palettes.ALL.size * LayoutPacks.ALL.size,
            checkedHighContrastPairs,
        )
        assertTrue(
            "Expected translucent layout packs to preserve alpha < 1.0f whenever composited contrast passes",
            preservedTranslucentBorderPairs > 0,
        )
        assertTrue(
            "HUD overlay composited contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun metroResolvesDesktopAdaptationAndContrastSafeFloaterChromeAcrossAll64Palettes() {
        val metroPack = LayoutPacks.METRO
        val metroDa = metroPack.desktopAdaptation
        assertEquals(NavChrome.TOP_PIVOT, metroPack.navChrome)
        assertEquals(CardStyle.FLAT, metroPack.look.card)
        assertEquals(0.dp, metroPack.cornerSmall)
        assertEquals(0.dp, metroPack.cornerMedium)
        assertEquals(0.dp, metroPack.cornerLarge)
        assertEquals(0.dp, metroPack.borderWidth)
        assertEquals(ShadowPolicy.NONE, metroPack.shadowPolicy)
        assertEquals(DesktopHeaderStyle.FLAT, metroDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, metroDa.windowChrome.cornerStyle)
        assertEquals(0.dp, metroDa.windowChrome.panelRadius)
        assertEquals(0.dp, metroDa.windowChrome.controlRadius)
        assertFalse("Metro desktop window chrome must disable shadows", metroDa.windowChrome.shadow.enabled)
        assertEquals(0.dp, metroDa.taskbar.buttonRadius)
        assertEquals(0.dp, metroDa.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, metroDa.cameraHud.panelRadius)
        assertEquals(0.dp, metroDa.cameraHud.buttonRadius)
        assertFalse("Metro desktop sweep must hide elbow bar", metroDa.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose METRO", metroPack in LayoutPacks.ALL)
        assertEquals("Expected 64 palettes in Palettes.ALL", 64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack, scheme)

            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val overrideTag = if (paletteDesktopOverride == null) "nullOverride" else "paletteOverride"
                val resolvedLook = LookResolver.resolve(
                    layout = metroPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                assertEquals(
                    "${palette.key}/$overrideTag must preserve Metro's sharp flat DesktopAdaptation",
                    metroDa,
                    resolvedLook.desktopAdaptation,
                )

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/metro/$overrideTag active=$isActive shaded=$isShaded"

                        assertEquals("$tag headerStyle", DesktopHeaderStyle.FLAT, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                        assertEquals("$tag shape", RectangleShape, chrome.shape)
                        assertFalse("$tag must not resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must not resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must not resolve bevel frame", chrome.isBevelFrame)
                        assertFalse("$tag must not resolve Mac Aqua chrome", chrome.isMacAquaChrome)
                        assertFalse("$tag must not resolve geometric stepped chrome", chrome.isGeometricStepped)
                        assertFalse("$tag showElbowBar", chrome.showElbowBar)
                        assertFalse("$tag elbowBadge.visible", chrome.elbowBadge.visible)

                        val compositedTitleBarBg = ColorContrast.compositeOver(
                            chrome.titleBarBackground,
                            chrome.windowSurface,
                        )
                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            compositedTitleBarBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val actionBtnBg = if (chrome.isTitlebarChrome) chrome.windowSurface else compositedTitleBarBg
                        assertMinContrast(
                            "$tag actionButtonForeground on action button surface",
                            chrome.actionButtonForeground,
                            actionBtnBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        assertMinContrast(
                            "$tag headerAccentRuleColor on titleBarBackground",
                            chrome.headerAccentRuleColor,
                            compositedTitleBarBg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag non-bevel floater border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun metroCardStyleFlatResolvesBorderlessCardPolicyAndWorkflowCardStylesAcrossAll64Palettes() {
        val metroPack = LayoutPacks.METRO
        assertEquals("Expected 64 palettes in Palettes.ALL", 64, Palettes.ALL.size)
        assertEquals(Color(0xFF000000), OledVoidTokens.BG)
        assertTrue(
            "OledVoidTokens.SURF_LOW must achieve >= 1.09:1 contrast against pure black",
            ColorContrast.contrastRatio(OledVoidTokens.SURF_LOW, OledVoidTokens.BG) >= 1.09,
        )
        assertTrue(
            "OledVoidTokens must preserve strict monotonic luminance ordering BG < SURF_LOW < SURF < SURF2",
            ColorContrast.relativeLuminance(OledVoidTokens.BG) < ColorContrast.relativeLuminance(OledVoidTokens.SURF_LOW) &&
                ColorContrast.relativeLuminance(OledVoidTokens.SURF_LOW) < ColorContrast.relativeLuminance(OledVoidTokens.SURF) &&
                ColorContrast.relativeLuminance(OledVoidTokens.SURF) < ColorContrast.relativeLuminance(OledVoidTokens.SURF2),
        )

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack, scheme)
            val look = LookResolver.resolve(
                layout = metroPack,
                colorScheme = scheme,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val tag = "${palette.key}/metro"

            assertEquals("$tag void surfaceContainerLow", OledVoidTokens.SURF_LOW, scheme.surfaceContainerLow)
            assertEquals("$tag card style", CardStyle.FLAT, look.look.card)
            assertEquals("$tag cardShape", RectangleShape, look.cardShape)
            assertEquals("$tag tileShape", RectangleShape, look.tileShape)
            assertNull("$tag cardBorder must be null for standard CardStyle.FLAT", look.cardBorder)
            assertNull("$tag panelBorder must be null for standard CardStyle.FLAT", look.panelBorder)
            assertEquals("$tag cardShadowElevation", 0.dp, look.cardShadowElevation)
            assertEquals("$tag cardTonalElevation", 0.dp, look.cardTonalElevation)
            assertEquals("$tag cardAccentBarWidth", 4.dp, look.cardAccentBarWidth)
            assertEquals("$tag cardTopRuleWidth", 0.dp, look.cardTopRuleWidth)
            assertEquals("$tag cardBottomRuleWidth", 0.dp, look.cardBottomRuleWidth)

            val hcScheme = buildLinkpointColorScheme(palette, metroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, metroPack, hcScheme, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = metroPack,
                colorScheme = hcScheme,
                extra = hcExtra,
                highContrast = true,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val hcTag = "$tag/hc"
            val hcCardBorder = requireNotNull(hcLook.cardBorder) {
                "$hcTag cardBorder must be non-null for high-contrast CardStyle.FLAT"
            }
            assertEquals("$hcTag cardBorder width", 2.dp, hcCardBorder.width)
            val hcCardBorderColor = requireNotNull((hcCardBorder.brush as? SolidColor)?.value) {
                "$hcTag cardBorder brush must be SolidColor"
            }
            assertMinContrast(
                "$hcTag cardBorder on cardSurface",
                hcCardBorderColor,
                hcLook.cardSurface,
                hcLook.chromeFloor,
            )
            val hcPanelBorder = requireNotNull(hcLook.panelBorder) {
                "$hcTag panelBorder must be non-null for high-contrast CardStyle.FLAT"
            }
            assertEquals("$hcTag panelBorder width", 2.dp, hcPanelBorder.width)
            val hcPanelBorderColor = requireNotNull((hcPanelBorder.brush as? SolidColor)?.value) {
                "$hcTag panelBorder brush must be SolidColor"
            }
            assertMinContrast(
                "$hcTag panelBorder on panelSurface",
                hcPanelBorderColor,
                hcLook.panelSurface,
                hcLook.chromeFloor,
            )
            assertMinContrast(
                "$hcTag panelBorder on cardSurface",
                hcPanelBorderColor,
                hcLook.cardSurface,
                hcLook.chromeFloor,
            )

            for (glassEnabled in listOf(false, true)) {
                val defaultPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = glassEnabled,
                )
                assertNull("$tag glass=$glassEnabled default card policy must be borderless", defaultPolicy.surfaceBorder)
                assertEquals("$tag glass=$glassEnabled surfaceColor", look.cardSurface, defaultPolicy.surfaceColor)
                assertEquals("$tag glass=$glassEnabled tonalElevation", 0.dp, defaultPolicy.tonalElevation)
                assertEquals("$tag glass=$glassEnabled shadowElevation", 0.dp, defaultPolicy.shadowElevation)

                val hcDefaultPolicy = resolveThemedCardSurfacePolicy(
                    look = hcLook,
                    colorScheme = hcScheme,
                    glassEnabled = glassEnabled,
                )
                assertEquals(
                    "$hcTag glass=$glassEnabled default card policy must preserve 2.dp high-contrast border",
                    hcCardBorder,
                    hcDefaultPolicy.surfaceBorder,
                )

                val explicitBorder = BorderStroke(1.dp, scheme.primary)
                val routedPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = glassEnabled,
                    border = explicitBorder,
                )
                assertNull("$tag glass=$glassEnabled routed SolidColor border must omit 4-sided border", routedPolicy.surfaceBorder)
                assertEquals("$tag glass=$glassEnabled routed tonalElevation", 0.dp, routedPolicy.tonalElevation)
                assertEquals("$tag glass=$glassEnabled routed shadowElevation", 0.dp, routedPolicy.shadowElevation)

                val explicitPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = glassEnabled,
                    border = explicitBorder,
                    useDefaultBorder = false,
                )
                assertEquals("$tag glass=$glassEnabled explicit border must be preserved when useDefaultBorder=false", explicitBorder, explicitPolicy.surfaceBorder)
                assertEquals("$tag glass=$glassEnabled explicit tonalElevation", 0.dp, explicitPolicy.tonalElevation)
                assertEquals("$tag glass=$glassEnabled explicit shadowElevation", 0.dp, explicitPolicy.shadowElevation)
            }

            val notificationCases = listOf(
                // (isActive, isUnread, isCaution) to (severity, expectedBg, rawAccentColor)
                Triple(false, false, false) to Triple(null, scheme.surfaceContainerLow, null),
                Triple(true, false, false) to Triple(null, scheme.surfaceContainerHigh, null),
                Triple(true, true, false) to Triple(null, scheme.surfaceContainerHigh, scheme.primary),
                Triple(true, true, false) to Triple(
                    NotificationAlertSeverity.INFO,
                    scheme.subtleContainerTint(ContainerTone.PRIMARY),
                    scheme.primary,
                ),
                Triple(true, true, false) to Triple(
                    NotificationAlertSeverity.WARNING,
                    scheme.subtleContainerTint(ContainerTone.TERTIARY),
                    scheme.tertiary,
                ),
                Triple(true, true, false) to Triple(
                    NotificationAlertSeverity.CRITICAL,
                    scheme.subtleContainerTint(ContainerTone.ERROR),
                    scheme.error,
                ),
                Triple(true, true, true) to Triple(
                    NotificationAlertSeverity.CRITICAL,
                    scheme.subtleContainerTint(ContainerTone.ERROR),
                    scheme.error,
                ),
            )
            for ((flags, expected) in notificationCases) {
                val (isActive, isUnread, isCaution) = flags
                val (severity, expectedBg, rawAccentColor) = expected
                val style = resolveNotificationCardSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    isActive = isActive,
                    isUnread = isUnread,
                    isCautionCard = isCaution,
                    alertSeverity = severity,
                )
                val nTag = "$tag notif active=$isActive unread=$isUnread caution=$isCaution severity=$severity"
                assertEquals("$nTag containerColor", expectedBg, style.containerColor)
                assertNotEquals("$nTag CardStyle.FLAT notification container must not be transparent", Color.Transparent, style.containerColor)
                assertNull("$nTag CardStyle.FLAT notification must omit 4-sided border", style.border)
                if (rawAccentColor == null) {
                    assertEquals("$nTag passive notification accentBarColor", Color.Transparent, style.accentBarColor)
                } else {
                    val accentBar = style.accentBarColor
                    assertNotNull("$nTag active/unread notification accentBarColor must be present", accentBar)
                    assertNotEquals("$nTag active/unread notification accentBarColor must be visible", Color.Transparent, accentBar)
                    val effectiveCardBg = ColorContrast.compositeOver(expectedBg, scheme.background)
                    assertMinContrast(
                        "$nTag accentBarColor on background",
                        accentBar!!,
                        scheme.background,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "$nTag accentBarColor on card surface",
                        accentBar,
                        effectiveCardBg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            val radarCases = listOf(
                Triple(false, false, Color.Transparent),
                Triple(true, false, scheme.primary),
                Triple(true, true, scheme.primary),
                Triple(false, true, scheme.primary),
            )
            for ((isSelected, isConferenceSelected, expectedAccentBarColor) in radarCases) {
                val style = resolveRadarCardBorderStyle(
                    look = look,
                    colorScheme = scheme,
                    isSelected = isSelected,
                    isConferenceSelected = isConferenceSelected,
                )
                val rTag = "$tag radar selected=$isSelected conference=$isConferenceSelected"
                assertNull("$rTag CardStyle.FLAT radar must omit 4-sided border", style.border)
                assertNull("$rTag CardStyle.FLAT radar must omit borderColor", style.borderColor)
                assertEquals("$rTag CardStyle.FLAT radar accentBarColor", expectedAccentBarColor, style.accentBarColor)
            }
        }
    }

    @Test
    fun lcarsFloaterChromeIsStrictlyGatedAcrossAll21LayoutsAnd64PalettesPlusNullAdaptation() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(64, Palettes.ALL.size)
        assertFalse(
            "DesktopAdaptation.DEFAULT.sweep.showElbowBar must be false",
            DesktopAdaptation.DEFAULT.sweep.showElbowBar,
        )
        assertFalse(
            "CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION.sweep.showElbowBar must be false",
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION.sweep.showElbowBar,
        )
        assertFalse(
            "FRUTIGER_AERO desktopAdaptation must disable sweep.showElbowBar",
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation.sweep.showElbowBar,
        )
        assertFalse(
            "LIQUID_GLASS desktopAdaptation must disable sweep.showElbowBar",
            LayoutPacks.LIQUID_GLASS.desktopAdaptation.sweep.showElbowBar,
        )
        assertTrue(
            "LCARS desktopAdaptation must keep sweep.showElbowBar enabled",
            LayoutPacks.LCARS.desktopAdaptation.sweep.showElbowBar,
        )

        val lcarsForcedAdaptation = DesktopAdaptation.DEFAULT.copy(
            windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                headerStyle = DesktopHeaderStyle.LCARS_ELBOW,
            ),
            sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = true),
        )

        for (pack in LayoutPacks.ALL) {
            val isLcars = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME
            for (palette in Palettes.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                for (usePaletteAdaptation in listOf(true, false)) {
                    val paletteAdaptation = if (usePaletteAdaptation) palette.desktopAdaptation else null
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = scheme,
                        extra = extra,
                        paletteEffects = palette.effects,
                        paletteDesktopAdaptation = paletteAdaptation,
                    )
                    val mode = if (usePaletteAdaptation) "paletteAdaptation" else "nullAdaptation"
                    if (!isLcars) {
                        assertFalse(
                            "${pack.key} × ${palette.key} ($mode) must not propagate sweep.showElbowBar",
                            look.desktopAdaptation.sweep.showElbowBar,
                        )
                        assertNotEquals(
                            "${pack.key} × ${palette.key} ($mode) must not propagate LCARS_ELBOW headerStyle",
                            DesktopHeaderStyle.LCARS_ELBOW,
                            look.desktopAdaptation.windowChrome.headerStyle,
                        )
                    }
                    for (isActive in listOf(true, false)) {
                        for (isShaded in listOf(true, false)) {
                            val tag = "${pack.key} × ${palette.key} ($mode) active=$isActive shaded=$isShaded"
                            val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                            if (isLcars) {
                                assertTrue("$tag LCARS must enable isSweepDesk", chrome.isSweepDesk)
                                assertTrue("$tag LCARS must enable showElbowBar", chrome.showElbowBar)
                                assertTrue("$tag LCARS must show elbowBadge", chrome.elbowBadge.visible)
                                assertEquals(
                                    "$tag LCARS elbowBadge label",
                                    if (isActive) "LCARS" else "SYS",
                                    chrome.elbowBadge.label,
                                )
                                assertEquals(
                                    "$tag LCARS pill action buttons",
                                    FloaterActionButtonStyle.PILL,
                                    chrome.actionButtonStyle,
                                )
                            } else {
                                assertFalse("$tag non-LCARS must not enable isSweepDesk", chrome.isSweepDesk)
                                assertFalse("$tag non-LCARS must not enable showElbowBar", chrome.showElbowBar)
                                assertFalse("$tag non-LCARS must not show elbowBadge", chrome.elbowBadge.visible)
                                assertNotEquals(
                                    "$tag non-LCARS must not resolve LCARS_ELBOW headerStyle",
                                    DesktopHeaderStyle.LCARS_ELBOW,
                                    chrome.headerStyle,
                                )
                            }
                        }
                    }
                }
            }

            if (!isLcars) {
                val samplePalette = Palettes.byKey("lcars")
                val sampleScheme = buildLinkpointColorScheme(samplePalette, pack)
                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val direct = LookResolver.resolveFloaterChrome(
                            layout = pack,
                            colorScheme = sampleScheme,
                            isActive = isActive,
                            isShaded = isShaded,
                            desktopAdaptation = lcarsForcedAdaptation,
                        )
                        val tag = "${pack.key} direct LCARS adaptation active=$isActive shaded=$isShaded"
                        assertFalse("$tag must not enable isSweepDesk", direct.isSweepDesk)
                        assertFalse("$tag must not enable showElbowBar", direct.showElbowBar)
                        assertFalse("$tag must not show elbowBadge", direct.elbowBadge.visible)
                    }
                }
            }
        }
    }

    @Test
    fun imComposeResidentCardShapeTokensFollowLookAcrossAllLayoutPacks() {
        val samplePalette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(samplePalette, pack)
            val extra = buildLinkpointExtraColors(samplePalette, pack, scheme)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            val shapes = resolveImComposeResidentShapeTokens(resolved)

            assertEquals(
                "${pack.key} ImComposeResidentCard avatarShape must match look.badgeShape",
                resolved.badgeShape,
                shapes.avatarShape,
            )
            assertEquals(
                "${pack.key} ImComposeResidentCard statusDotShape must match look.statusDotShape",
                resolved.statusDotShape,
                shapes.statusDotShape,
            )

            when {
                pack.look.card == CardStyle.CHAMFER -> {
                    assertEquals(
                        "${pack.key} chamfered pack statusDotShape must match badgeShape",
                        resolved.badgeShape,
                        shapes.statusDotShape,
                    )
                    assertTrue(
                        "${pack.key} chamfered pack statusDotShape must be CutCornerShape",
                        shapes.statusDotShape is CutCornerShape,
                    )
                    assertTrue(
                        "${pack.key} chamfered pack avatarShape must be CutCornerShape",
                        shapes.avatarShape is CutCornerShape,
                    )
                }

                pack.cornerProfile == CornerProfile.SHARP -> {
                    assertEquals(
                        "${pack.key} sharp pack statusDotShape must be RectangleShape",
                        RectangleShape,
                        shapes.statusDotShape,
                    )
                    assertNotEquals(
                        "${pack.key} sharp pack avatarShape must not hardcode CircleShape",
                        CircleShape,
                        shapes.avatarShape,
                    )
                }

                else -> {
                    assertEquals(
                        "${pack.key} non-sharp pack statusDotShape must be CircleShape",
                        CircleShape,
                        shapes.statusDotShape,
                    )
                }
            }
        }

        for (chamferPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            val chamferScheme = buildLinkpointColorScheme(samplePalette, chamferPack)
            val chamferLook = LookResolver.resolve(
                chamferPack,
                chamferScheme,
                buildLinkpointExtraColors(samplePalette, chamferPack, chamferScheme),
            )
            val chamferShapes = resolveImComposeResidentShapeTokens(chamferLook)
            assertTrue(
                "${chamferPack.key} avatarShape must be CutCornerShape",
                chamferShapes.avatarShape is CutCornerShape,
            )
            assertEquals(
                "${chamferPack.key} statusDotShape must match badgeShape",
                chamferLook.badgeShape,
                chamferShapes.statusDotShape,
            )
            assertTrue(
                "${chamferPack.key} statusDotShape must be CutCornerShape",
                chamferShapes.statusDotShape is CutCornerShape,
            )
        }

        val ruleRailScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.RULE_RAIL)
        val ruleRailLook = LookResolver.resolve(
            LayoutPacks.RULE_RAIL,
            ruleRailScheme,
            buildLinkpointExtraColors(samplePalette, LayoutPacks.RULE_RAIL, ruleRailScheme),
        )
        val ruleRailShapes = resolveImComposeResidentShapeTokens(ruleRailLook)
        assertEquals("RULE_RAIL avatarShape must be RectangleShape", RectangleShape, ruleRailShapes.avatarShape)
        assertEquals("RULE_RAIL statusDotShape must be RectangleShape", RectangleShape, ruleRailShapes.statusDotShape)

        val m3Scheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.M3_EXPRESSIVE)
        val m3Look = LookResolver.resolve(
            LayoutPacks.M3_EXPRESSIVE,
            m3Scheme,
            buildLinkpointExtraColors(samplePalette, LayoutPacks.M3_EXPRESSIVE, m3Scheme),
        )
        val m3Shapes = resolveImComposeResidentShapeTokens(m3Look)
        assertEquals("M3_EXPRESSIVE avatarShape must be pill RoundedCornerShape(999.dp)", RoundedCornerShape(999.dp), m3Shapes.avatarShape)
        assertEquals("M3_EXPRESSIVE statusDotShape must be CircleShape", CircleShape, m3Shapes.statusDotShape)
    }

    @Test
    fun lcarsWireframeElbowColorsMeetChromeContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertFalse(
            "LayoutPacks.DEFAULT must be non-void so light palettes retain light accents",
            LayoutPacks.DEFAULT.useVoidBackground,
        )

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val frameBg = scheme.scrim
            for (selected in listOf(true, false)) {
                val elbowColors = lcarsWireframeElbowColors(
                    colorScheme = scheme,
                    selected = selected,
                    frameBg = frameBg,
                )
                val rawTop = if (selected) scheme.primary else scheme.secondary
                val rawLower = scheme.tertiary

                val topRatio = ColorContrast.contrastRatio(elbowColors.topElbow, frameBg)
                if (topRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key} (selected=$selected) topElbow contrast=$topRatio < ${ColorContrast.WCAG_AA_CHROME}"
                }
                val lowerRatio = ColorContrast.contrastRatio(elbowColors.lowerElbow, frameBg)
                if (lowerRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key} (selected=$selected) lowerElbow contrast=$lowerRatio < ${ColorContrast.WCAG_AA_CHROME}"
                }

                if (ColorContrast.contrastRatio(rawTop.copy(alpha = 1f), frameBg.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME) {
                    assertEquals(
                        "${palette.key} (selected=$selected) already-passing topElbow must stay unchanged",
                        rawTop.copy(alpha = 1f),
                        elbowColors.topElbow,
                    )
                }
                if (ColorContrast.contrastRatio(rawLower.copy(alpha = 1f), frameBg.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME) {
                    assertEquals(
                        "${palette.key} (selected=$selected) already-passing lowerElbow must stay unchanged",
                        rawLower.copy(alpha = 1f),
                        elbowColors.lowerElbow,
                    )
                }
            }
        }

        assertTrue(
            "LCARS wireframe elbow contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsWireframeElbowColorsMeetHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val baseScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = true)
            for (selected in listOf(true, false)) {
                assertEquals(
                    "${palette.key} (selected=$selected) highContrast=false must match default",
                    lcarsWireframeElbowColors(baseScheme, selected = selected, frameBg = baseScheme.scrim),
                    lcarsWireframeElbowColors(baseScheme, selected = selected, frameBg = baseScheme.scrim, highContrast = false),
                )

                val elbowColors = lcarsWireframeElbowColors(
                    colorScheme = hcScheme,
                    selected = selected,
                    frameBg = hcScheme.scrim,
                    highContrast = true,
                )
                val topRatio = ColorContrast.contrastRatio(elbowColors.topElbow, hcScheme.scrim)
                if (topRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                    failures += "${palette.key} (selected=$selected) hc topElbow contrast=$topRatio < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}"
                }
                val lowerRatio = ColorContrast.contrastRatio(elbowColors.lowerElbow, hcScheme.scrim)
                if (lowerRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                    failures += "${palette.key} (selected=$selected) hc lowerElbow contrast=$lowerRatio < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}"
                }
            }
        }

        assertTrue(
            "LCARS wireframe elbow high-contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun borderStrokeEnforcesControlBorderWidthFloorInZeroBorderPacksWhilePreservingTransparentAndOptOut() {
        val zeroBorderPacks = listOf(
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.PSP_XMB,
        )
        for (layout in zeroBorderPacks) {
            assertEquals("${layout.key} must remain a 0.dp borderWidth pack", 0.dp, layout.borderWidth)
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, layout, scheme)
                val look = LookResolver.resolve(layout, scheme, extra, highContrast = false)

                val zeroWidthStroke = look.borderStroke(color = scheme.outlineVariant, width = 0.dp)
                assertTrue(
                    "$tag borderStroke(width = 0.dp) width ${zeroWidthStroke.width} must be >= 1.dp",
                    zeroWidthStroke.width >= 1.dp,
                )
                assertEquals(
                    "$tag borderStroke(width = 0.dp) must clamp to controlBorderWidth",
                    look.controlBorderWidth,
                    zeroWidthStroke.width,
                )

                val subFloorStroke = look.borderStroke(color = scheme.outlineVariant, width = 0.5.dp)
                assertEquals(
                    "$tag borderStroke(width = 0.5.dp) must clamp to controlBorderWidth",
                    look.controlBorderWidth,
                    subFloorStroke.width,
                )

                val widerStroke = look.borderStroke(color = scheme.primary, width = 3.dp)
                assertEquals(
                    "$tag borderStroke(width = 3.dp) must preserve wider explicit width",
                    3.dp,
                    widerStroke.width,
                )

                val transparentStroke = look.borderStroke(color = Color.Transparent, width = 0.5.dp)
                assertEquals(
                    "$tag borderStroke(Color.Transparent, width = 0.5.dp) must preserve requested width",
                    0.5.dp,
                    transparentStroke.width,
                )
                assertEquals(
                    "$tag borderStroke(Color.Transparent, width = 0.5.dp) must preserve Color.Transparent",
                    Color.Transparent,
                    (transparentStroke.brush as SolidColor).value,
                )

                val hairlineOptOut = look.borderStroke(
                    color = scheme.outlineVariant,
                    width = 0.75.dp,
                    enforceMinWidth = false,
                )
                assertEquals(
                    "$tag borderStroke(enforceMinWidth = false, width = 0.75.dp) must preserve requested width",
                    0.75.dp,
                    hairlineOptOut.width,
                )
            }
        }
    }

    @Test
    fun desktopCapsuleChromeGatingPreservesNonCapsuleFrostedTaskbarShapesAndGuardsTerminalDividers() {
        // Capsule gating restricts 999dp capsule chrome to LIQUID_GLASS and ORBITAL_HUD
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.LIQUID_GLASS))
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.ORBITAL))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.POLISHED))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.PSP_XMB))

        // POLISHED and PSP_XMB remain SurfaceTreatment.FROSTED while preserving their DesktopAdaptation taskbar shapes
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.POLISHED))
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.PSP_XMB))
        val polishedTaskbar = LookResolver.resolveDesktopTaskbarChrome(LayoutPacks.POLISHED.desktopAdaptation)
        assertEquals(RoundedCornerShape(12.dp), polishedTaskbar.buttonShape)
        assertEquals(RoundedCornerShape(12.dp), polishedTaskbar.quickChatShape)
        val pspXmbTaskbar = LookResolver.resolveDesktopTaskbarChrome(LayoutPacks.PSP_XMB.desktopAdaptation)
        assertEquals(RoundedCornerShape(8.dp), pspXmbTaskbar.buttonShape)
        assertEquals(RoundedCornerShape(8.dp), pspXmbTaskbar.quickChatShape)

        // TERMINAL_BAR, LCARS_ELBOW, and STARGATE_TACTICAL join FLAT, RULE, and EDITORIAL in omitting the redundant ThemedHorizontalDivider
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.TERMINAL_BAR))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.FLAT))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.RULE))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.EDITORIAL))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.LCARS_ELBOW))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.STARGATE_TACTICAL))
        assertTrue(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.STANDARD))
        assertTrue(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.GLASS))
        assertTrue(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.GEOMETRIC_STEPPED))

        val stargateScheme = buildLinkpointColorScheme(Palettes.byKey("stargate_atlantis"), LayoutPacks.STARGATE)
        val stargateActive = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateScheme,
            isActive = true,
            isShaded = false,
            highContrast = false,
        )
        val stargateInactive = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateScheme,
            isActive = false,
            isShaded = false,
            highContrast = false,
        )
        val stargateActiveHc = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateScheme,
            isActive = true,
            isShaded = false,
            highContrast = true,
        )
        val defaultExpanded = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.DEFAULT,
            colorScheme = buildLinkpointColorScheme(Palettes.byKey("classic"), LayoutPacks.DEFAULT),
            isActive = true,
            isShaded = false,
        )

        val activeGeom = requireNotNull(app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateActive, shaded = false, highContrast = false))
        val inactiveGeom = requireNotNull(app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateInactive, shaded = false, highContrast = false))
        val activeHcGeom = requireNotNull(app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateActiveHc, shaded = false, highContrast = true))
        assertTrue(activeGeom.dividerStrokeWidth > inactiveGeom.dividerStrokeWidth)
        assertTrue(activeGeom.chevronStripHeight > inactiveGeom.chevronStripHeight)
        assertTrue(activeHcGeom.dividerStrokeWidth > activeGeom.dividerStrokeWidth)
        assertTrue(activeHcGeom.chevronStripHeight > activeGeom.chevronStripHeight)
        assertTrue(activeGeom.activeChevronIndex > inactiveGeom.activeChevronIndex)
        assertEquals(null, app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateActive, shaded = true, highContrast = false))
        assertEquals(null, app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(defaultExpanded, shaded = false, highContrast = false))
    }

    @Test
    fun ruledAndQuietCardSurfacesNormalizeOpaqueNeutralContainerOverrides() {
        val ruledPacks = listOf(LayoutPacks.SWISS, LayoutPacks.RULE_RAIL, LayoutPacks.PRESS)
        val palettes = Palettes.ALL

        for (pack in ruledPacks) {
            for (palette in palettes) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = false)
                val highContrastLook = LookResolver.resolve(pack, scheme, extra, highContrast = true)
                val tag = "${pack.key}/${palette.key}"

                assertEquals("$tag standard contrast cardSurface must be Transparent", Color.Transparent, look.cardSurface)
                assertNotEquals("$tag highContrast cardSurface must stay opaque", Color.Transparent, highContrastLook.cardSurface)

                val neutralTokens = listOf(
                    "surface" to scheme.surface,
                    "surfaceContainerLowest" to scheme.surfaceContainerLowest,
                    "surfaceContainerLow" to scheme.surfaceContainerLow,
                    "surfaceContainer" to scheme.surfaceContainer,
                    "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                    "surfaceContainerHighest" to scheme.surfaceContainerHighest,
                    "surfaceVariant" to scheme.surfaceVariant,
                    "surfaceDim" to scheme.surfaceDim,
                    "surfaceBright" to scheme.surfaceBright,
                    "background" to scheme.background,
                )

                val semanticContainers = setOf(
                    scheme.errorContainer.copy(alpha = 1f),
                    scheme.primaryContainer.copy(alpha = 1f),
                    scheme.secondaryContainer.copy(alpha = 1f),
                    scheme.tertiaryContainer.copy(alpha = 1f),
                )
                for ((tokenName, tokenColor) in neutralTokens) {
                    if (tokenColor.copy(alpha = 1f) in semanticContainers) continue
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = tokenColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfaceStyle must normalize to Transparent",
                        Color.Transparent,
                        style.containerColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfaceStyle must use look.cardContentColor",
                        look.cardContentColor,
                        style.contentColor,
                    )

                    val (policyStyle, backdropPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = tokenColor,
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfacePolicy style must normalize to Transparent",
                        Color.Transparent,
                        policyStyle.containerColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfacePolicy surfaceColor must normalize to Transparent",
                        Color.Transparent,
                        backdropPolicy.surfaceColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD normalized backdrop must suppress tonalElevation",
                        0.dp,
                        backdropPolicy.tonalElevation,
                    )
                    assertEquals(
                        "$tag $tokenName CARD normalized backdrop must suppress shadowElevation",
                        0.dp,
                        backdropPolicy.shadowElevation,
                    )

                    val cardPolicy = resolveThemedCardSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        containerColor = tokenColor,
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                    )
                    assertEquals(
                        "$tag $tokenName resolveThemedCardSurfacePolicy must normalize to Transparent",
                        Color.Transparent,
                        cardPolicy.surfaceColor,
                    )
                    assertEquals(
                        "$tag $tokenName resolveThemedCardSurfacePolicy must suppress tonalElevation",
                        0.dp,
                        cardPolicy.tonalElevation,
                    )
                    assertEquals(
                        "$tag $tokenName resolveThemedCardSurfacePolicy must suppress shadowElevation",
                        0.dp,
                        cardPolicy.shadowElevation,
                    )
                }

                // High contrast mode normalizes explicit neutral CARD fills to opaque cardSurface
                // while keeping CardStyle.QUIET TILE neutral overrides excluded from card normalization.
                if (scheme.surfaceContainerLow.copy(alpha = 1f) !in semanticContainers) {
                    val hcStyle = resolveThemedSurfaceStyle(
                        look = highContrastLook,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(
                        "$tag highContrast=true must normalize explicit neutral CARD containerColor to cardSurface",
                        highContrastLook.cardSurface,
                        hcStyle.containerColor,
                    )
                    val (hcPolicyStyle, hcBackdropPolicy) = resolveThemedSurfacePolicy(
                        look = highContrastLook,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(highContrastLook.cardSurface, hcPolicyStyle.containerColor)
                    assertEquals(highContrastLook.cardSurface, hcBackdropPolicy.surfaceColor)
                }
                if (pack.look.card == CardStyle.QUIET && scheme.surfaceContainerHigh.copy(alpha = 1f) !in semanticContainers) {
                    val hcQuietTileStyle = resolveThemedSurfaceStyle(
                        look = highContrastLook,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = scheme.surfaceContainerHigh,
                    )
                    assertEquals(
                        "$tag highContrast=true CardStyle.QUIET TILE must preserve explicit neutral containerColor",
                        scheme.surfaceContainerHigh,
                        hcQuietTileStyle.containerColor,
                    )
                }

                // Explicit opt-out keeps neutral containerColor
                val optOutStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = scheme.surfaceContainerLow,
                    allowNeutralCardFillNormalization = false,
                )
                assertEquals(
                    "$tag allowNeutralCardFillNormalization=false must preserve neutral CARD containerColor",
                    scheme.surfaceContainerLow,
                    optOutStyle.containerColor,
                )
                val (optOutPolicyStyle, optOutBackdropPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = scheme.surfaceContainerLow,
                    allowNeutralCardFillNormalization = false,
                )
                assertEquals(scheme.surfaceContainerLow, optOutPolicyStyle.containerColor)
                assertEquals(scheme.surfaceContainerLow, optOutBackdropPolicy.surfaceColor)
                val optOutCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    containerColor = scheme.surfaceContainerLow,
                    allowNeutralCardFillNormalization = false,
                )
                assertEquals(scheme.surfaceContainerLow, optOutCardPolicy.surfaceColor)

                // Semantic highlight fills and translucent fills are preserved
                val preservedColors = listOf(
                    "errorContainer" to scheme.errorContainer,
                    "primaryContainer" to scheme.primaryContainer,
                    "secondaryContainer" to scheme.secondaryContainer,
                    "tertiaryContainer" to scheme.tertiaryContainer,
                    "translucentSurfaceLow" to scheme.surfaceContainerLow.copy(alpha = 0.85f),
                    "translucentSurface" to scheme.surface.copy(alpha = 0.5f),
                )
                for ((label, color) in preservedColors) {
                    val semanticStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = color,
                    )
                    assertEquals(
                        "$tag $label must be preserved in resolveThemedSurfaceStyle",
                        color,
                        semanticStyle.containerColor,
                    )
                    val (semanticPolicyStyle, semanticBackdropPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = color,
                    )
                    assertEquals(color, semanticPolicyStyle.containerColor)
                    assertEquals(color, semanticBackdropPolicy.surfaceColor)
                }

                // TILE normalizes non-semantic neutral fills to Color.Transparent in CardStyle.RULE and preserves them in CardStyle.QUIET
                val semanticContainerSet = setOf(
                    scheme.primaryContainer,
                    scheme.secondaryContainer,
                    scheme.tertiaryContainer,
                    scheme.errorContainer,
                )
                val expectedTileNeutral = if (look.tileSurface == Color.Transparent && scheme.surfaceContainerLow !in semanticContainerSet) {
                    Color.Transparent
                } else {
                    scheme.surfaceContainerLow
                }
                val tileNeutralStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = scheme.surfaceContainerLow,
                )
                assertEquals(
                    "$tag role=TILE neutral containerColor",
                    expectedTileNeutral,
                    tileNeutralStyle.containerColor,
                )
                val (tilePolicyStyle, tileBackdropPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = scheme.surfaceContainerLow,
                )
                assertEquals(expectedTileNeutral, tilePolicyStyle.containerColor)
                assertEquals(expectedTileNeutral, tileBackdropPolicy.surfaceColor)

                // Non-CARD/TILE roles keep explicit neutral containerColor
                val nonCardRoles = listOf(
                    ThemedSurfaceRole.BADGE,
                    ThemedSurfaceRole.PANEL,
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                )
                for (role in nonCardRoles) {
                    val roleStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = scheme,
                        role = role,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(
                        "$tag role=$role must preserve explicit neutral containerColor",
                        scheme.surfaceContainerLow,
                        roleStyle.containerColor,
                    )
                    val (rolePolicyStyle, roleBackdropPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = role,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(scheme.surfaceContainerLow, rolePolicyStyle.containerColor)
                    assertEquals(scheme.surfaceContainerLow, roleBackdropPolicy.surfaceColor)
                }
            }
        }

        // Non-ruled layout packs keep explicit neutral CARD containerColor
        val nonRuledPacks = LayoutPacks.ALL.filter {
            it.look.card != CardStyle.RULE && it.look.card != CardStyle.QUIET
        }
        val defaultPalette = Palettes.ALL.first()
        for (pack in nonRuledPacks) {
            val scheme = buildLinkpointColorScheme(defaultPalette, pack)
            val extra = buildLinkpointExtraColors(defaultPalette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra, highContrast = false)
            val style = resolveThemedSurfaceStyle(
                look = look,
                colorScheme = scheme,
                role = ThemedSurfaceRole.CARD,
                containerColor = scheme.surfaceContainerHigh,
            )
            assertEquals(
                "${pack.key} non-ruled pack must preserve explicit neutral CARD containerColor",
                scheme.surfaceContainerHigh,
                style.containerColor,
            )
        }
    }

    @Test
    fun pressEditorialControlBordersScaleWithControlBorderWidthInHighContrastMode() {
        val press = LayoutPacks.PRESS
        assertEquals(1.dp, press.borderWidth)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, press)
            val extra = buildLinkpointExtraColors(palette, press, scheme)

            val standard = LookResolver.resolve(press, scheme, extra, highContrast = false)
            assertEquals(SwitchControlStyle.EDITORIAL_RULE, standard.controlProfile.switchStyle)
            assertEquals(CheckboxControlStyle.EDITORIAL_RULE, standard.controlProfile.checkboxStyle)
            assertEquals(RadioControlStyle.EDITORIAL_SQUARE, standard.controlProfile.radioStyle)
            assertEquals(SliderThumbStyle.EDITORIAL_MARKER, standard.controlProfile.sliderThumbStyle)
            assertEquals("${palette.key} PRESS standard controlBorderWidth must be 1.dp", 1.dp, standard.controlBorderWidth)
            assertEquals(
                "${palette.key} PRESS standard switch/checkbox border width must stay 1.dp",
                1.dp,
                resolveEditorialControlBorderWidth(standard),
            )
            assertEquals(
                "${palette.key} PRESS standard unselected radio border width must stay 1.dp",
                1.dp,
                resolveEditorialRadioBorderWidth(standard, selected = false),
            )
            assertEquals(
                "${palette.key} PRESS standard selected radio border width must preserve 1.5.dp emphasis",
                1.5.dp,
                resolveEditorialRadioBorderWidth(standard, selected = true),
            )

            val highContrast = LookResolver.resolve(press, scheme, extra, highContrast = true)
            assertEquals("${palette.key} PRESS high-contrast controlBorderWidth must be 2.dp", 2.dp, highContrast.controlBorderWidth)
            assertEquals(
                "${palette.key} PRESS high-contrast switch/checkbox border width must scale to 2.dp",
                2.dp,
                resolveEditorialControlBorderWidth(highContrast),
            )
            assertEquals(
                "${palette.key} PRESS high-contrast unselected radio border width must scale to 2.dp",
                2.dp,
                resolveEditorialRadioBorderWidth(highContrast, selected = false),
            )
            assertEquals(
                "${palette.key} PRESS high-contrast selected radio border width must scale to 2.dp",
                2.dp,
                resolveEditorialRadioBorderWidth(highContrast, selected = true),
            )
        }
    }

    @Test
    fun nonFrostedControlTrackOnEnforcesChromeContrastAgainstCardSurfaceForLowContrastSchemes() {
        val nonFrostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) != SurfaceTreatment.FROSTED
        }
        assertTrue("Expected Press to be included in non-frosted packs", LayoutPacks.PRESS in nonFrostedPacks)

        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }

        for (pack in nonFrostedPacks) {
            for (highContrast in listOf(false, true)) {
                val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
                val expectedTextFloor = ColorContrast.textFloor(highContrast)

                val baseLightScheme = buildLinkpointColorScheme(lightPalette, pack)
                val lightExtra = buildLinkpointExtraColors(lightPalette, pack, baseLightScheme)
                val lowContrastLightScheme = baseLightScheme.copy(
                    primary = Color(0xFFE6E6E6),
                    onPrimary = Color(0xFFDFDFDF),
                    surface = Color(0xFFF5F5F5),
                    surfaceContainer = Color(0xFFF2F2F2),
                    surfaceContainerLow = Color(0xFFF4F4F4),
                    surfaceContainerHigh = Color(0xFFEEEEEE),
                    background = Color(0xFFF5F5F5),
                )
                val resolvedLight = LookResolver.resolve(
                    pack,
                    lowContrastLightScheme,
                    lightExtra,
                    highContrast = highContrast,
                )
                val lightTag = "${pack.key} low-contrast light (hc=$highContrast)"
                assertNotEquals(
                    "$lightTag controlTrackOn must shift away from low-contrast raw primary",
                    lowContrastLightScheme.primary,
                    resolvedLight.controlTrackOn,
                )
                assertMinContrast(
                    "$lightTag controlTrackOn vs cardContrastSurface",
                    resolvedLight.controlTrackOn,
                    resolvedLight.cardContrastSurface,
                    expectedChromeFloor,
                )
                assertMinContrast(
                    "$lightTag controlThumbOn vs controlTrackOn",
                    resolvedLight.controlThumbOn,
                    resolvedLight.controlTrackOn,
                    expectedTextFloor,
                )

                val baseDarkScheme = buildLinkpointColorScheme(darkPalette, pack)
                val darkExtra = buildLinkpointExtraColors(darkPalette, pack, baseDarkScheme)
                val lowContrastDarkScheme = baseDarkScheme.copy(
                    primary = Color(0xFF282828),
                    onPrimary = Color(0xFF2F2F2F),
                    surface = Color(0xFF181818),
                    surfaceContainer = Color(0xFF1B1B1B),
                    surfaceContainerLow = Color(0xFF191919),
                    surfaceContainerHigh = Color(0xFF1E1E1E),
                    background = Color(0xFF181818),
                )
                val resolvedDark = LookResolver.resolve(
                    pack,
                    lowContrastDarkScheme,
                    darkExtra,
                    highContrast = highContrast,
                )
                val darkTag = "${pack.key} low-contrast dark (hc=$highContrast)"
                assertNotEquals(
                    "$darkTag controlTrackOn must shift away from low-contrast raw primary",
                    lowContrastDarkScheme.primary,
                    resolvedDark.controlTrackOn,
                )
                assertMinContrast(
                    "$darkTag controlTrackOn vs cardContrastSurface",
                    resolvedDark.controlTrackOn,
                    resolvedDark.cardContrastSurface,
                    expectedChromeFloor,
                )
                assertMinContrast(
                    "$darkTag controlThumbOn vs controlTrackOn",
                    resolvedDark.controlThumbOn,
                    resolvedDark.controlTrackOn,
                    expectedTextFloor,
                )
            }
        }
    }

    @Test
    fun macAquaStructuralIdentityFlagsStayTrueInHighContrastAndStayIsolatedToMacAqua() {
        val palette = Palettes.byKey("aqua_pinstripe")
        for (pack in LayoutPacks.ALL) {
            val expectedMacAqua = pack.navChrome == NavChrome.MAC_AQUA
            assertEquals(
                "LookResolver.usesMacAquaControls(${pack.key})",
                expectedMacAqua,
                LookResolver.usesMacAquaControls(pack),
            )
            assertEquals(
                "LookResolver.usesMacAquaFloatingDock(${pack.key})",
                expectedMacAqua,
                LookResolver.usesMacAquaFloatingDock(pack),
            )

            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            for (highContrast in listOf(false, true)) {
                val resolved = LookResolver.resolve(
                    pack,
                    scheme,
                    extra,
                    palette.effects,
                    palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                assertEquals(
                    "ResolvedLook.usesMacAquaControls(${pack.key}, hc=$highContrast)",
                    expectedMacAqua,
                    resolved.usesMacAquaControls,
                )
                assertEquals(
                    "ResolvedLook.usesMacAquaFloatingDock(${pack.key}, hc=$highContrast)",
                    expectedMacAqua,
                    resolved.usesMacAquaFloatingDock,
                )
                if (expectedMacAqua) {
                    val expectedTreatment = if (highContrast) {
                        SurfaceTreatment.STANDARD
                    } else {
                        SurfaceTreatment.AQUA_PORCELAIN
                    }
                    assertEquals(
                        "MAC_AQUA surfaceTreatment (hc=$highContrast)",
                        expectedTreatment,
                        resolved.surfaceTreatment,
                    )
                }
            }
        }
    }

    @Test
    fun resolveThemedSurfaceStyleHonorsLookTextFloorAcrossAll64PalettesInStandardAndHighContrast() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val packs = listOf(LayoutPacks.DEFAULT, LayoutPacks.FRUTIGER_AERO, LayoutPacks.LIQUID_GLASS, LayoutPacks.METRO)
        val nonCardRoles = listOf(
            ThemedSurfaceRole.VIEWPORT_OVERLAY,
            ThemedSurfaceRole.PANEL,
            ThemedSurfaceRole.TILE,
            ThemedSurfaceRole.BADGE,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in packs) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val expectedFloor = look.textFloor
                    val tag = "${palette.key}×${pack.key}(hc=$highContrast)"

                    for (role in nonCardRoles) {
                        val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                        val contrastBg = when {
                            style.containerColor == Color.Transparent -> cs.surface
                            style.containerColor.alpha < 1f -> style.containerColor.compositeOver(cs.surface)
                            else -> style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag role=$role ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }

                    // Custom containerColor CARD (e.g., primaryContainer, surfaceContainerHigh)
                    for ((label, customContainer) in listOf(
                        "primaryContainer" to cs.primaryContainer,
                        "surfaceContainerHigh" to cs.surfaceContainerHigh,
                    )) {
                        val style = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = customContainer,
                            allowNeutralCardFillNormalization = false,
                        )
                        val contrastBg = if (style.containerColor.alpha < 1f) {
                            style.containerColor.compositeOver(cs.surface)
                        } else {
                            style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag customCard($label) ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedSurfaceStyle look.textFloor failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedTabColorsCalibratesSelectedAndCustomUnselectedAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val packs = listOf(LayoutPacks.DEFAULT, LayoutPacks.FRUTIGER_AERO, LayoutPacks.LIQUID_GLASS, LayoutPacks.MAC_AQUA)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in packs) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val rowStyle = resolveThemedTabRowStyle(look = look, colorScheme = cs)
                    val tabColors = resolveThemedTabColors(
                        look = look,
                        colorScheme = cs,
                        selectedContentColor = cs.onSurface,
                        unselectedContentColor = cs.onSurfaceVariant,
                        tabRowContainerColor = rowStyle.containerColor,
                        selectedContainerColor = cs.primaryContainer,
                        inAeroGlossHost = look.surfaceTreatment == SurfaceTreatment.GLOSS,
                        specularHighlight = ColorContrast.specularHighlightFor(cs, extra),
                        selected = true,
                        enabled = true,
                    )
                    val expectedFloor = look.textFloor
                    val tag = "${palette.key}×${pack.key}(hc=$highContrast)"
                    val rowBg = when {
                        rowStyle.containerColor == Color.Transparent -> cs.surface
                        rowStyle.containerColor.alpha < 1f -> rowStyle.containerColor.compositeOver(cs.surface)
                        else -> rowStyle.containerColor
                    }
                    val selBg = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) cs.primaryContainer else rowBg
                    val selRatio = ColorContrast.contrastRatio(tabColors.selectedContentColor, selBg)
                    val unselRatio = ColorContrast.contrastRatio(tabColors.unselectedContentColor, rowBg)
                    if (selRatio < expectedFloor - epsilon) {
                        failures += "$tag selected ratio=${"%.2f".format(selRatio)}:1 < $expectedFloor:1"
                    }
                    if (unselRatio < expectedFloor - epsilon) {
                        failures += "$tag custom unselected ratio=${"%.2f".format(unselRatio)}:1 < $expectedFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedTabColors contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun calibrateFrostedControlLookHonorsLookTextAndChromeFloorsAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val pack = LayoutPacks.LIQUID_GLASS
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val frostedSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = cs.surfaceContainerHigh,
                    isLight = extra.isLight,
                    colorScheme = cs,
                    frostedRimBorderColor = cs.outlineVariant,
                    rawContentColor = look.cardContentColor,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    minTextContrast = look.textFloor,
                    minChromeContrast = look.chromeFloor,
                )
                val calibrated = calibrateFrostedControlLook(
                    look = look,
                    frostedSpec = frostedSpec,
                    colorScheme = cs,
                )
                val tag = "${palette.key}(hc=$highContrast)"
                val thumbRatio = ColorContrast.contrastRatio(calibrated.controlThumbOn, calibrated.controlTrackOn)
                if (thumbRatio < look.textFloor - epsilon) {
                    failures += "$tag controlThumbOn ratio=${"%.2f".format(thumbRatio)}:1 < ${look.textFloor}:1"
                }
                for ((idx, bg) in frostedSpec.compositeEnvelope.withIndex()) {
                    val borderRatio = ColorContrast.contrastRatio(calibrated.controlBorder, bg)
                    if (borderRatio < look.chromeFloor - epsilon) {
                        failures += "$tag controlBorder vs envelope[$idx] ratio=${"%.2f".format(borderRatio)}:1 < ${look.chromeFloor}:1"
                    }
                }
            }
        }

        assertTrue(
            "calibrateFrostedControlLook contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun terminalCrtResolvesPrimaryChipAndUnfocusedInputBordersAcrossAllPalettes() {
        val terminalCrtPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        for (pack in terminalCrtPacks) {
            for (highContrast in listOf(false, true)) {
                val expectedChromeFloor = if (highContrast) {
                    LookResolver.HIGH_CONTRAST_CHROME_FLOOR
                } else {
                    ColorContrast.WCAG_AA_CHROME
                }
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
                    val expectedChipBorder = ColorContrast.ensureMinContrast(
                        cs.primary,
                        look.chipInactiveContainer,
                        expectedChromeFloor,
                    )
                    val expectedInputUnfocusedBorder = ColorContrast.ensureMinContrast(
                        cs.primary,
                        look.inputContainer,
                        expectedChromeFloor,
                    )
                    val tag = "${pack.key}/${palette.key}/hc=$highContrast"
                    assertEquals(
                        "$tag chipBorderColor must resolve from colorScheme.primary",
                        expectedChipBorder,
                        look.chipBorderColor,
                    )
                    assertEquals(
                        "$tag inputUnfocusedBorder must resolve from colorScheme.primary",
                        expectedInputUnfocusedBorder,
                        look.inputUnfocusedBorder,
                    )
                    assertTrue(
                        "$tag chipBorderColor contrast must meet $expectedChromeFloor",
                        ColorContrast.contrastRatio(look.chipBorderColor, look.chipInactiveContainer) >= expectedChromeFloor - 0.01,
                    )
                    assertTrue(
                        "$tag inputUnfocusedBorder contrast must meet $expectedChromeFloor",
                        ColorContrast.contrastRatio(look.inputUnfocusedBorder, look.inputContainer) >= expectedChromeFloor - 0.01,
                    )
                }
            }
        }

        // Non-terminal CardStyle.BOX layout (Brutalist) stays on outlineVariant rather than primary.
        val palette = Palettes.ALL.first()
        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
        assertEquals(ChromeProfile.BRUTALIST, brutalistLook.chromeProfile)
        assertEquals(
            ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.chipInactiveContainer,
                ColorContrast.WCAG_AA_CHROME,
            ),
            brutalistLook.chipBorderColor,
        )
        assertEquals(
            ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.inputContainer,
                ColorContrast.WCAG_AA_CHROME,
            ),
            brutalistLook.inputUnfocusedBorder,
        )
    }
}
