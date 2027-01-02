package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.resolveDecoratedChromeSurfaceStyle
import app.linkpoint.viewer.ui.resolveFrutigerAeroChromeBase
import app.linkpoint.viewer.ui.resolveLoginCardShellChamferSize
import app.linkpoint.viewer.ui.resolveOrbitalCanopySubtitleColor
import app.linkpoint.viewer.ui.resolveWinampLoginHeaderColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the refactored single-skeleton [ThemedToolPanel] token table ([panelChromeStyle])
 * and shared shell slot architecture across all 17 [NavChrome] layout packs.
 */
class ThemedToolPanelStyleTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun panelChromeStyleResolvesExactCloseButtonAndIconDimensionsForAll17Packs() {
        val palette = Palettes.ALL.first()
        val typo = Typography()
        val expectedBeveled = setOf(NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC)
        val expected18DpIconPacks = setOf(
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.PIP_BOY,
            NavChrome.LEFT_RAIL,
            NavChrome.COMPACT_DOCK,
            NavChrome.STARGATE_COMMAND,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.CYBERPUNK,
        )

        for (layout in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val style = panelChromeStyle(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )

            when (layout.navChrome) {
                in expectedBeveled -> {
                    assertEquals(
                        "${layout.key} must use beveled square close button",
                        PanelCloseStyle.BEVELED_SQUARE,
                        style.closeStyle,
                    )
                    assertEquals(
                        "${layout.key} beveled close icon must be 13.dp",
                        13.dp,
                        style.closeIconSize,
                    )
                }

                in expected18DpIconPacks -> {
                    assertEquals(
                        "${layout.key} must use standard IconButton close button",
                        PanelCloseStyle.ICON_BUTTON,
                        style.closeStyle,
                    )
                    assertEquals(
                        "${layout.key} close icon must be 18.dp",
                        18.dp,
                        style.closeIconSize,
                    )
                }

                else -> {
                    assertEquals(
                        "${layout.key} must use standard IconButton close button",
                        PanelCloseStyle.ICON_BUTTON,
                        style.closeStyle,
                    )
                    assertNull(
                        "${layout.key} must preserve Material default (24.dp) close icon size",
                        style.closeIconSize,
                    )
                }
            }
        }
    }

    @Test
    fun panelChromeStylePreservesDistinctPerPackDecorationsAcrossFullMatrix() {
        val typo = Typography()
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val style = panelChromeStyle(
                    pack = layout,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )

                val expectedSpine = when (layout.navChrome) {
                    NavChrome.LCARS_SPLIT_FRAME -> PanelSpineStyle.LCARS_ELBOW
                    else -> PanelSpineStyle.NONE
                }
                assertEquals("${palette.key}×${layout.key} spine", expectedSpine, style.spine)

                val expectedDivider = when (layout.navChrome) {
                    NavChrome.BOTTOM_EDITORIAL -> PanelDividerStyle.DOUBLE_EDITORIAL

                    NavChrome.LEFT_RAIL -> PanelDividerStyle.ART_DECO_RULE

                    NavChrome.STARGATE_COMMAND -> PanelDividerStyle.STARGATE_TACTICAL_RULE

                    NavChrome.PIP_BOY -> PanelDividerStyle.PIP_BOY_TELEMETRY_RULE

                    NavChrome.LCARS_SPLIT_FRAME,
                    NavChrome.TOP_PIVOT,
                    NavChrome.WIN95_CLASSIC,
                    NavChrome.M3_EXPRESSIVE,
                    -> PanelDividerStyle.NONE

                    else -> PanelDividerStyle.SINGLE
                }
                assertEquals("${palette.key}×${layout.key} divider", expectedDivider, style.divider)

                val expectedLeadingBadge = when (layout.navChrome) {
                    NavChrome.ORBITAL_HUD -> PanelLeadingBadge.ORBITAL_DOT
                    NavChrome.STARGATE_COMMAND -> PanelLeadingBadge.STARGATE_CHEVRON
                    NavChrome.WINAMP_CLASSIC -> PanelLeadingBadge.WINAMP_BAR
                    NavChrome.MAC_AQUA -> PanelLeadingBadge.MAC_AQUA_TRAFFIC_LIGHTS
                    NavChrome.M3_EXPRESSIVE -> PanelLeadingBadge.M3_PILL
                    NavChrome.PSP_XMB -> PanelLeadingBadge.PSP_DOT
                    NavChrome.CYBERPUNK -> PanelLeadingBadge.CYBERPUNK_BRACKET
                    NavChrome.LEFT_RAIL -> PanelLeadingBadge.ART_DECO_DIAMOND
                    else -> PanelLeadingBadge.NONE
                }
                assertEquals("${palette.key}×${layout.key} leadingBadge", expectedLeadingBadge, style.leadingBadge)
                when {
                    layout.navChrome == NavChrome.ORBITAL_HUD -> {
                        val orbitalHeaderBg = ColorContrast.compositeOver(style.headerBackground, cs.surfaceContainerHigh)
                        val ratio = ColorContrast.contrastRatio(style.leadingBadgeColor, orbitalHeaderBg)
                        assertTrue(
                            "${palette.key}×${layout.key} leadingBadgeColor contrast $ratio < ${ColorContrast.WCAG_AA_CHROME}",
                            ratio >= ColorContrast.WCAG_AA_CHROME - 0.01,
                        )
                    }

                    (
                        layout.look.card == CardStyle.RULE ||
                            layout.look.card == CardStyle.CHAMFER ||
                            LookResolver.chromeProfileFor(layout) == ChromeProfile.TERMINAL_CRT
                        ) &&
                        style.containerColor.alpha < 1f &&
                        style.headerBackground.alpha < 1f -> {
                        val effectivePanelSurface = ColorContrast.compositeOver(
                            style.containerColor,
                            style.containerColor.copy(alpha = 1f),
                        )
                        val effectiveHeaderBackground = if (style.headerBackground == Color.Transparent) {
                            effectivePanelSurface
                        } else {
                            ColorContrast.compositeOver(style.headerBackground, effectivePanelSurface)
                        }
                        val panelOverBlack = ColorContrast.compositeOver(style.containerColor, ColorContrast.BLACK)
                        val panelOverWhite = ColorContrast.compositeOver(style.containerColor, ColorContrast.WHITE)
                        val headerEnvelope = listOf(
                            "opaque" to effectiveHeaderBackground,
                            "black" to ColorContrast.compositeOver(style.headerBackground, panelOverBlack),
                            "white" to ColorContrast.compositeOver(style.headerBackground, panelOverWhite),
                        )
                        for ((backdropName, backdrop) in headerEnvelope) {
                            val ratio = ColorContrast.contrastRatio(style.leadingBadgeColor, backdrop)
                            assertTrue(
                                "${palette.key}×${layout.key} leadingBadgeColor vs $backdropName contrast " +
                                    "$ratio < ${ColorContrast.WCAG_AA_CHROME}",
                                ratio >= ColorContrast.WCAG_AA_CHROME - 0.01,
                            )
                        }
                    }

                    else -> {
                        assertEquals("${palette.key}×${layout.key} leadingBadgeColor", cs.primary, style.leadingBadgeColor)
                    }
                }

                val expectedTopStrip = when (layout.navChrome) {
                    NavChrome.TOP_PIVOT, NavChrome.SWISS_GRID -> 4.dp
                    NavChrome.PIP_BOY -> 2.dp
                    else -> 0.dp
                }
                assertEquals("${palette.key}×${layout.key} topStripHeight", expectedTopStrip, style.topStripHeight)

                val expectedSubtitlePlacement = when (layout.navChrome) {
                    NavChrome.LCARS_SPLIT_FRAME,
                    NavChrome.BOTTOM_TERMINAL,
                    NavChrome.PIP_BOY,
                    NavChrome.WINAMP_CLASSIC,
                    -> PanelSubtitlePlacement.BELOW_HEADER

                    else -> PanelSubtitlePlacement.IN_HEADER
                }
                assertEquals("${palette.key}×${layout.key} subtitlePlacement", expectedSubtitlePlacement, style.subtitlePlacement)
                assertEquals("${palette.key}×${layout.key} shadowPolicy", layout.shadowPolicy, style.shadowPolicy)
                assertEquals(
                    "${palette.key}×${layout.key} elevatedChrome",
                    layout.shadowPolicy == ShadowPolicy.ELEVATED,
                    style.elevatedChrome,
                )
            }
        }
    }

    @Test
    fun panelChromeStyleAndElevationFollowCanonicalShadowPolicyForAll21Packs() {
        val palette = Palettes.ALL.first()
        val typo = Typography()
        val stylesByKey = LayoutPacks.ALL.associate { layout ->
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            layout.key to panelChromeStyle(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
        }

        // PSP XMB must honor its canonical ELEVATED shadowPolicy, PSP_DOT badge, and semibold XMB typography
        val pspStyle = stylesByKey.getValue(LayoutPacks.PSP_XMB.key)
        assertEquals(ShadowPolicy.ELEVATED, pspStyle.shadowPolicy)
        assertTrue("PSP XMB must have elevatedChrome = true", pspStyle.elevatedChrome)
        assertEquals(PanelLeadingBadge.PSP_DOT, pspStyle.leadingBadge)
        assertEquals(
            "PSP XMB must use titleSmall SemiBold typography with 0.4.sp tracking",
            typo.titleSmall.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = LayoutPacks.PSP_XMB.headerLetterSpacing.sp,
            ),
            pspStyle.titleStyle,
        )

        // Metro must honor HeadStyle.PIVOT light typography with -0.25.sp tracking and lowercase formatting
        val metroStyle = stylesByKey.getValue(LayoutPacks.METRO.key)
        assertEquals(
            "Metro HeadStyle.PIVOT must use headlineSmall light typography with -0.25.sp tracking",
            typo.headlineSmall.copy(
                fontWeight = FontWeight.Light,
                letterSpacing = (-0.25).sp,
            ),
            metroStyle.titleStyle,
        )
        assertEquals(
            "Metro must format panel titles in lowercase",
            "nearby chat",
            metroStyle.formatTitle("Nearby Chat"),
        )

        // Win95 and Winamp use BEVEL shadowPolicy
        for (key in listOf(LayoutPacks.WIN95.key, LayoutPacks.WINAMP.key)) {
            val bevelStyle = stylesByKey.getValue(key)
            assertEquals("$key must have ShadowPolicy.BEVEL", ShadowPolicy.BEVEL, bevelStyle.shadowPolicy)
            assertFalse("$key BEVEL must have elevatedChrome = false", bevelStyle.elevatedChrome)
        }

        // Brutalist, LCARS, Metro, and Pip-Boy use NONE shadowPolicy
        for (key in listOf(LayoutPacks.BRUTALIST.key, LayoutPacks.LCARS.key, LayoutPacks.METRO.key, LayoutPacks.PIP_BOY.key)) {
            val style = stylesByKey.getValue(key)
            assertEquals("$key must have ShadowPolicy.NONE", ShadowPolicy.NONE, style.shadowPolicy)
            assertFalse("$key NONE must have elevatedChrome = false", style.elevatedChrome)
        }

        // Verify chromeElevationFor for panel, dialog, and sheet shadows
        assertEquals(ChromeElevation(tonal = 0.dp, shadow = 0.dp), chromeElevationFor(ShadowPolicy.NONE, elevatedShadow = 8.dp, bevelShadow = 2.dp))
        assertEquals(ChromeElevation(tonal = 0.dp, shadow = 0.dp), chromeElevationFor(ShadowPolicy.BEVEL, elevatedShadow = 8.dp, bevelShadow = 2.dp))
        assertEquals(ChromeElevation(tonal = 6.dp, shadow = 8.dp), chromeElevationFor(ShadowPolicy.ELEVATED, elevatedShadow = 8.dp, bevelShadow = 2.dp))
        assertEquals(ChromeElevation(tonal = 0.dp, shadow = 0.dp), chromeElevationFor(ShadowPolicy.NONE, elevatedShadow = 12.dp, bevelShadow = 3.dp))
        assertEquals(ChromeElevation(tonal = 0.dp, shadow = 0.dp), chromeElevationFor(ShadowPolicy.BEVEL, elevatedShadow = 12.dp, bevelShadow = 3.dp))
        assertEquals(ChromeElevation(tonal = 6.dp, shadow = 12.dp), chromeElevationFor(ShadowPolicy.ELEVATED, elevatedShadow = 12.dp, bevelShadow = 3.dp))
    }

    @Test
    fun themedToolPanelUsesSingleSkeletonAndSharedHeader() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui.components")
        val panelBody = src
            .substringAfter("fun ThemedToolPanel(")
            .substringBefore("internal fun PanelChromeHeader(")
        assertEquals(
            "ThemedToolPanel must render through a single Surface skeleton",
            1,
            Regex("""Surface\s*\(""").findAll(panelBody).count(),
        )
        assertTrue(
            "ThemedToolPanel must delegate its header (and close affordance) to PanelChromeHeader",
            "PanelChromeHeader(" in panelBody,
        )
    }

    @Test
    fun panelChromeStyleAndShaderBackdropPolicyCoverFrostedGlossAndOverrides() {
        val palette = Palettes.ALL.first()
        val typo = Typography()
        val overrideColor = Color(0xFF335577)

        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
                resolvedLook = resolved,
            )
            val treatment = LookResolver.surfaceTreatmentFor(pack)

            when (treatment) {
                SurfaceTreatment.FROSTED -> {
                    assertTrue("${pack.key} must use shader backdrop without override", chromeSurfaceUsesShaderBackdrop(pack))
                    assertEquals("${pack.key} panel containerColor must be Color.Transparent", Color.Transparent, style.containerColor)
                    assertNull("${pack.key} FROSTED panel must suppress outer Surface border so frosted rim owns border", style.border)
                    val glassOffStyle = panelChromeStyle(
                        pack = pack,
                        accentColor = cs.primary,
                        colorScheme = cs,
                        typography = typo,
                        extra = extra,
                        resolvedLook = resolved,
                        glassEnabled = false,
                    )
                    assertNotNull("${pack.key} FROSTED panelChromeStyle with glassEnabled=false must retain 1.dp fallback border", glassOffStyle.border)
                    assertEquals("${pack.key} FROSTED panelChromeStyle fallback border width must be 1.dp", 1.dp, glassOffStyle.border?.width)
                    assertNull(
                        "${pack.key} FROSTED must suppress Surface border when frosted rim stroke is active",
                        resolveChromeSurfaceBorder(pack, glassOffStyle.border, hasContainerColorOverride = false, glassEnabled = true),
                    )
                    assertEquals(
                        "${pack.key} FROSTED must restore Surface border when glassEnabled is false",
                        glassOffStyle.border,
                        resolveChromeSurfaceBorder(pack, glassOffStyle.border, hasContainerColorOverride = false, glassEnabled = false),
                    )
                    assertNull(
                        "${pack.key} FROSTED must suppress Surface border when containerColorOverride is set so frosted rim owns border",
                        resolveChromeSurfaceBorder(pack, glassOffStyle.border, hasContainerColorOverride = true, glassEnabled = true),
                    )
                    assertFalse(
                        "${pack.key} FROSTED must disable shader backdrop when glassEnabled is false",
                        chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false),
                    )
                    assertEquals(
                        "${pack.key} FROSTED must fall back to opaque panelSurface when glassEnabled is false",
                        resolved.panelSurface.copy(alpha = 1f),
                        resolveChromeSurfaceContainerColor(pack, resolved.panelSurface, glassEnabled = false),
                    )
                    assertTrue(
                        "${pack.key} FROSTED must keep shader backdrop when containerColorOverride is set so themedLiquidGlass paints custom tint",
                        chromeSurfaceUsesShaderBackdrop(pack, hasContainerColorOverride = true),
                    )
                    assertEquals(
                        "${pack.key} FROSTED with override stays transparent so themedLiquidGlass paints custom tint",
                        Color.Transparent,
                        resolveChromeSurfaceContainerColor(pack, overrideColor, hasContainerColorOverride = true),
                    )
                    val fallbackBorder = resolved.panelBorder ?: BorderStroke(1.dp, cs.outlineVariant)
                    val defaultHudBorder = resolveHudSurfaceBorderPolicy(
                        pack = pack,
                        styleBorder = style.border,
                        fallbackBorder = fallbackBorder,
                    )
                    assertNull("${pack.key} frosted HUD surface must not draw outer Surface border", defaultHudBorder.surfaceBorder)
                    assertNull("${pack.key} frosted HUD surface default rim delegates to WCAG clamped rim", defaultHudBorder.rimBorderColor)
                    assertEquals(1.dp, defaultHudBorder.rimBorderWidth)

                    val accentOverride = BorderStroke(1.5.dp, cs.error)
                    val accentHudBorder = resolveHudSurfaceBorderPolicy(
                        pack = pack,
                        styleBorder = style.border,
                        fallbackBorder = fallbackBorder,
                        borderOverride = accentOverride,
                    )
                    assertNull("${pack.key} frosted HUD surface with borderOverride must suppress outer Surface border", accentHudBorder.surfaceBorder)
                    assertEquals("${pack.key} frosted HUD surface must route borderOverride color into rim", cs.error, accentHudBorder.rimBorderColor)
                    assertEquals("${pack.key} frosted HUD surface must route borderOverride width into rim", 1.5.dp, accentHudBorder.rimBorderWidth)

                    val overrideHudBorder = resolveHudSurfaceBorderPolicy(
                        pack = pack,
                        styleBorder = style.border,
                        fallbackBorder = fallbackBorder,
                        hasContainerColorOverride = true,
                    )
                    assertNull(
                        "${pack.key} frosted HUD surface with containerColorOverride keeps frosted rim border ownership",
                        overrideHudBorder.surfaceBorder,
                    )

                    val glassDisabledHudBorder = resolveHudSurfaceBorderPolicy(
                        pack = pack,
                        styleBorder = style.border,
                        fallbackBorder = fallbackBorder,
                        glassEnabled = false,
                    )
                    assertEquals(
                        "${pack.key} frosted HUD surface with glass disabled must restore fallback Surface border",
                        fallbackBorder,
                        glassDisabledHudBorder.surfaceBorder,
                    )
                }

                SurfaceTreatment.GLOSS -> {
                    assertTrue("${pack.key} must use shader backdrop", chromeSurfaceUsesShaderBackdrop(pack))
                    assertEquals("${pack.key} panel containerColor must be Color.Transparent", Color.Transparent, style.containerColor)
                    assertEquals(
                        "${pack.key} GLOSS with override stays transparent so frutigerAeroGloss paints tint",
                        Color.Transparent,
                        resolveChromeSurfaceContainerColor(pack, overrideColor, hasContainerColorOverride = true),
                    )
                }

                SurfaceTreatment.AQUA_PORCELAIN, SurfaceTreatment.BEVEL, SurfaceTreatment.STANDARD -> {
                    assertFalse("${pack.key} must not use shader backdrop", chromeSurfaceUsesShaderBackdrop(pack))
                    assertEquals(
                        "${pack.key} must keep resolved.viewportOverlaySurface",
                        resolved.viewportOverlaySurface,
                        style.containerColor,
                    )
                    if (pack.look.card != CardStyle.FLAT) {
                        assertEquals(
                            "${pack.key} non-FLAT must keep resolved.panelSurface",
                            resolved.panelSurface,
                            style.containerColor,
                        )
                    }
                    assertEquals(
                        "${pack.key} with override must keep override color",
                        overrideColor,
                        resolveChromeSurfaceContainerColor(pack, overrideColor, hasContainerColorOverride = true),
                    )
                    if (treatment == SurfaceTreatment.AQUA_PORCELAIN) {
                        val elevated = chromeElevationFor(
                            shadowPolicy = style.shadowPolicy,
                            elevatedShadow = 8.dp,
                            bevelShadow = 2.dp,
                            isTransparentSurface = style.containerColor == Color.Transparent,
                        )
                        assertEquals("${pack.key} AQUA_PORCELAIN must preserve elevated shadow", 8.dp, elevated.shadow)
                    }
                    if (pack.navChrome == NavChrome.LCARS_SPLIT_FRAME || pack.look.card == CardStyle.CAP) {
                        val lcarsFallbackBorder = BorderStroke(resolved.lcars.hudSurfaceBorderWidth, cs.primary)
                        val lcarsHudBorder = resolveHudSurfaceBorderPolicy(
                            pack = pack,
                            styleBorder = style.border,
                            fallbackBorder = lcarsFallbackBorder,
                        )
                        assertEquals(
                            "${pack.key} LCARS HUD surface must apply fallback LCARS framing border",
                            lcarsFallbackBorder,
                            lcarsHudBorder.surfaceBorder,
                        )
                        val overrideBorder = BorderStroke(2.dp, cs.error)
                        val lcarsOverrideBorder = resolveHudSurfaceBorderPolicy(
                            pack = pack,
                            styleBorder = style.border,
                            fallbackBorder = lcarsFallbackBorder,
                            borderOverride = overrideBorder,
                        )
                        assertEquals(
                            "${pack.key} LCARS HUD surface must honor explicit borderOverride",
                            overrideBorder,
                            lcarsOverrideBorder.surfaceBorder,
                        )
                    }
                }
            }
        }

        // Inactive frosted HUD chips (LIQUID_GLASS, ORBITAL, etc.) route border (including disabled dimming) to frosted rim and skip Modifier.border
        for (frostedPack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.ORBITAL)) {
            val glassCs = buildLinkpointColorScheme(palette, frostedPack)
            val enabledChipBorder = BorderStroke(1.dp, glassCs.outlineVariant)
            val inactiveGlassChipPolicy = resolveHudChipBorderPolicy(
                pack = frostedPack,
                isActive = false,
                effectiveBorder = enabledChipBorder,
            )
            assertNull("Inactive ${frostedPack.key} chip must skip Modifier.border", inactiveGlassChipPolicy.modifierBorder)
            assertEquals(glassCs.outlineVariant, inactiveGlassChipPolicy.rimBorderColor)
            assertEquals(1.dp, inactiveGlassChipPolicy.rimBorderWidth)

            val disabledChipColor = glassCs.outlineVariant.copy(alpha = glassCs.outlineVariant.alpha * 0.38f)
            val disabledGlassChipPolicy = resolveHudChipBorderPolicy(
                pack = frostedPack,
                isActive = false,
                effectiveBorder = BorderStroke(1.25.dp, disabledChipColor),
            )
            assertNull("Disabled inactive ${frostedPack.key} chip must skip Modifier.border", disabledGlassChipPolicy.modifierBorder)
            assertEquals(disabledChipColor, disabledGlassChipPolicy.rimBorderColor)
            assertEquals(1.25.dp, disabledGlassChipPolicy.rimBorderWidth)

            val activeGlassChipPolicy = resolveHudChipBorderPolicy(
                pack = frostedPack,
                isActive = true,
                effectiveBorder = BorderStroke(2.dp, glassCs.primary),
            )
            assertNotNull("Active ${frostedPack.key} chip keeps Modifier.border", activeGlassChipPolicy.modifierBorder)
            assertNull("Active ${frostedPack.key} chip does not use frosted rim border", activeGlassChipPolicy.rimBorderColor)
        }

        // Transparent shader-backed panels zero shadowElevation
        assertEquals(
            0.dp,
            chromeElevationFor(ShadowPolicy.ELEVATED, elevatedShadow = 8.dp, bevelShadow = 2.dp, isTransparentSurface = true).shadow,
        )
        assertEquals(
            0.dp,
            chromeElevationFor(ShadowPolicy.BEVEL, elevatedShadow = 8.dp, bevelShadow = 2.dp, isTransparentSurface = true).shadow,
        )
    }

    @Test
    fun themedHudChipSkipsOpaqueBackgroundForFrutigerAeroGlossAndPreservesDisabledDimming() {
        val palette = Palettes.ALL.first()
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val aeroCs = buildLinkpointColorScheme(palette, aeroPack)
        val aeroExtra = buildLinkpointExtraColors(palette, aeroPack)
        val aeroLook = LookResolver.resolve(aeroPack, aeroCs, aeroExtra)

        // Inactive FRUTIGER_AERO chip delegates fill to frutigerAeroGloss (no opaque Modifier.background)
        assertTrue(hudChipUsesShaderBackdrop(aeroPack, isActive = false))
        assertEquals(
            Color.Transparent,
            hudChipBackgroundColor(
                pack = aeroPack,
                isActive = false,
                enabled = true,
                activeBaseBg = aeroCs.primary,
                resolvedLook = aeroLook,
                colorScheme = aeroCs,
            ),
        )
        assertEquals(
            Color.Transparent,
            hudChipBackgroundColor(
                pack = aeroPack,
                isActive = false,
                enabled = false,
                activeBaseBg = aeroCs.primary,
                resolvedLook = aeroLook,
                colorScheme = aeroCs,
            ),
        )

        // Active FRUTIGER_AERO chip also delegates fill to frutigerAeroGloss (tinted wet glass)
        assertTrue(hudChipUsesShaderBackdrop(aeroPack, isActive = true))
        val activeEnabledBg = hudChipBackgroundColor(
            pack = aeroPack,
            isActive = true,
            enabled = true,
            activeBaseBg = aeroCs.primary,
            resolvedLook = aeroLook,
            colorScheme = aeroCs,
        )
        val activeDisabledBg = hudChipBackgroundColor(
            pack = aeroPack,
            isActive = true,
            enabled = false,
            activeBaseBg = aeroCs.primary,
            resolvedLook = aeroLook,
            colorScheme = aeroCs,
        )
        assertEquals(Color.Transparent, activeEnabledBg)
        assertEquals(Color.Transparent, activeDisabledBg)

        // Every SurfaceTreatment.FROSTED pack (ORBITAL_HUD, LIQUID_GLASS, BOTTOM_DOCK, PSP_XMB)
        // delegates inactive chip fill to themedLiquidGlass and keeps active chips opaque.
        val frostedPacks = listOf(
            LayoutPacks.ORBITAL,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.PSP_XMB,
        )
        for (frostedPack in frostedPacks) {
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(frostedPack))
            val cs = buildLinkpointColorScheme(palette, frostedPack)
            val extra = buildLinkpointExtraColors(palette, frostedPack)
            val look = LookResolver.resolve(frostedPack, cs, extra)
            assertTrue(
                "${frostedPack.key} inactive chip must use frosted shader backdrop",
                hudChipUsesShaderBackdrop(frostedPack, isActive = false),
            )
            assertEquals(
                "${frostedPack.key} inactive chip must return Color.Transparent behind shader",
                Color.Transparent,
                hudChipBackgroundColor(
                    pack = frostedPack,
                    isActive = false,
                    enabled = true,
                    activeBaseBg = cs.primary,
                    resolvedLook = look,
                    colorScheme = cs,
                ),
            )
            assertEquals(
                "${frostedPack.key} disabled inactive chip must still return Color.Transparent behind shader",
                Color.Transparent,
                hudChipBackgroundColor(
                    pack = frostedPack,
                    isActive = false,
                    enabled = false,
                    activeBaseBg = cs.primary,
                    resolvedLook = look,
                    colorScheme = cs,
                ),
            )
            assertFalse(
                "${frostedPack.key} active chip must not use frosted shader backdrop",
                hudChipUsesShaderBackdrop(frostedPack, isActive = true),
            )
            val frostedActiveBg = hudChipBackgroundColor(
                pack = frostedPack,
                isActive = true,
                enabled = true,
                activeBaseBg = cs.primary,
                resolvedLook = look,
                colorScheme = cs,
            )
            assertEquals(cs.primary, frostedActiveBg)

            // When glassEnabled = false or inFrostedBackdropHost = true, inactive frosted chips
            // skip the shader backdrop, restore tonal fills, and preserve modifierBorder
            // instead of delegating to the shader rim. Disabled chips use the calibrated
            // opaque hudDisabledContainerColor token (contrast-floored), not an alpha fade.
            val expectedEnabledFallbackBg = look.chipInactiveContainer.copy(alpha = look.hudChipInactiveAlpha)
            val expectedDisabledFallbackBg = ThemedControlStateTokens.resolve(
                look = look,
                colorScheme = cs,
                highContrast = false,
            ).hudDisabledContainerColor
            assertNotEquals(
                "${frostedPack.key} disabled fallback must differ from enabled fallback",
                expectedEnabledFallbackBg,
                expectedDisabledFallbackBg,
            )
            val testBorder = BorderStroke(1.dp, cs.outlineVariant)

            assertFalse(
                "${frostedPack.key} inactive chip must skip frosted shader when glassEnabled = false",
                hudChipUsesShaderBackdrop(frostedPack, isActive = false, glassEnabled = false),
            )
            assertEquals(
                "${frostedPack.key} inactive chip must restore tonal fill when glassEnabled = false",
                expectedEnabledFallbackBg,
                hudChipBackgroundColor(
                    pack = frostedPack,
                    isActive = false,
                    enabled = true,
                    activeBaseBg = cs.primary,
                    resolvedLook = look,
                    colorScheme = cs,
                    glassEnabled = false,
                ),
            )
            assertEquals(
                "${frostedPack.key} disabled inactive chip must use calibrated disabled container when glassEnabled = false",
                expectedDisabledFallbackBg,
                hudChipBackgroundColor(
                    pack = frostedPack,
                    isActive = false,
                    enabled = false,
                    activeBaseBg = cs.primary,
                    resolvedLook = look,
                    colorScheme = cs,
                    glassEnabled = false,
                ),
            )
            val glassOffBorderPolicy = resolveHudChipBorderPolicy(
                pack = frostedPack,
                isActive = false,
                effectiveBorder = testBorder,
                glassEnabled = false,
            )
            assertEquals(
                "${frostedPack.key} inactive chip must retain modifierBorder when glassEnabled = false",
                testBorder,
                glassOffBorderPolicy.modifierBorder,
            )
            assertNull(
                "${frostedPack.key} inactive chip must clear rimBorderColor when glassEnabled = false",
                glassOffBorderPolicy.rimBorderColor,
            )

            assertFalse(
                "${frostedPack.key} inactive chip must skip frosted shader inside a frosted backdrop host",
                hudChipUsesShaderBackdrop(frostedPack, isActive = false, inFrostedBackdropHost = true),
            )
            assertEquals(
                "${frostedPack.key} inactive chip must restore tonal fill inside a frosted backdrop host",
                expectedEnabledFallbackBg,
                hudChipBackgroundColor(
                    pack = frostedPack,
                    isActive = false,
                    enabled = true,
                    activeBaseBg = cs.primary,
                    resolvedLook = look,
                    colorScheme = cs,
                    inFrostedBackdropHost = true,
                ),
            )
            assertEquals(
                "${frostedPack.key} disabled inactive chip must use calibrated disabled container inside a frosted backdrop host",
                expectedDisabledFallbackBg,
                hudChipBackgroundColor(
                    pack = frostedPack,
                    isActive = false,
                    enabled = false,
                    activeBaseBg = cs.primary,
                    resolvedLook = look,
                    colorScheme = cs,
                    inFrostedBackdropHost = true,
                ),
            )
            val nestedHostBorderPolicy = resolveHudChipBorderPolicy(
                pack = frostedPack,
                isActive = false,
                effectiveBorder = testBorder,
                inFrostedBackdropHost = true,
            )
            assertEquals(
                "${frostedPack.key} inactive chip must retain modifierBorder inside a frosted backdrop host",
                testBorder,
                nestedHostBorderPolicy.modifierBorder,
            )
            assertNull(
                "${frostedPack.key} inactive chip must clear rimBorderColor inside a frosted backdrop host",
                nestedHostBorderPolicy.rimBorderColor,
            )
        }
        assertEquals(0.74f, hudChipFrostedGlassAlpha(enabled = true), 0.001f)
        assertEquals(0.74f * 0.38f, hudChipFrostedGlassAlpha(enabled = false), 0.001f)

        // MAC_AQUA active delegates to gel shader; WINAMP and WIN95 keep non-shader bevel treatment
        assertTrue(hudChipUsesShaderBackdrop(LayoutPacks.MAC_AQUA, isActive = true))
        assertFalse(hudChipUsesShaderBackdrop(LayoutPacks.MAC_AQUA, isActive = false))
        assertFalse(hudChipUsesShaderBackdrop(LayoutPacks.WINAMP, isActive = false))
        assertFalse(hudChipUsesShaderBackdrop(LayoutPacks.WIN95, isActive = false))

        // SurfaceTreatment.STANDARD pack preserves opaque inactive fill and disabled dimming
        val standardPack = LayoutPacks.M3_EXPRESSIVE
        assertEquals(SurfaceTreatment.STANDARD, LookResolver.surfaceTreatmentFor(standardPack))
        assertFalse(hudChipUsesShaderBackdrop(standardPack, isActive = false))
        assertFalse(hudChipUsesShaderBackdrop(standardPack, isActive = true))
        val standardCs = buildLinkpointColorScheme(palette, standardPack)
        val standardExtra = buildLinkpointExtraColors(palette, standardPack)
        val standardLook = LookResolver.resolve(standardPack, standardCs, standardExtra)
        val inactiveEnabled = hudChipBackgroundColor(
            pack = standardPack,
            isActive = false,
            enabled = true,
            activeBaseBg = standardCs.primary,
            resolvedLook = standardLook,
            colorScheme = standardCs,
        )
        val inactiveDisabled = hudChipBackgroundColor(
            pack = standardPack,
            isActive = false,
            enabled = false,
            activeBaseBg = standardCs.primary,
            resolvedLook = standardLook,
            colorScheme = standardCs,
        )
        assertNotEquals(Color.Transparent, inactiveEnabled)
        assertEquals(inactiveEnabled.alpha * 0.38f, inactiveDisabled.alpha, 0.001f)
    }

    @Test
    fun hudSurfaceColorsMaintainWcagContrastAcrossAll64PalettesBy21LayoutPacks() {
        val typo = Typography()
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val (fg, refBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )
                assertEquals("${palette.key}×${pack.key} refBg must be opaque", 1f, refBg.alpha, 0.001f)
                val ratio = ColorContrast.contrastRatio(fg, refBg)
                assertTrue(
                    "${palette.key}×${pack.key} hudSurfaceColors contrast ${"%.2f".format(ratio)}:1 < 4.5:1",
                    ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
                )
            }
        }
    }

    @Test
    fun frutigerAeroGlossEnforcesOpaqueFallbackSingleOuterRimAndWcagRimContrast() {
        val typo = Typography()
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val frostedPack = LayoutPacks.LIQUID_GLASS
        val bevelPack = LayoutPacks.SKEUOMORPH

        for (palette in Palettes.ALL) {
            val aeroCs = buildLinkpointColorScheme(palette, aeroPack)
            val aeroExtra = buildLinkpointExtraColors(palette, aeroPack)
            val aeroLook = LookResolver.resolve(aeroPack, aeroCs, aeroExtra)

            // 1. Opaque alpha = 1f fallback when glassEnabled is false
            val glassOffPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = SurfaceTreatment.GLOSS,
                colorScheme = aeroCs,
                glassEnabled = false,
                resolvedContainerColor = aeroLook.panelSurface,
                defaultBorder = aeroLook.panelBorder,
            )
            assertFalse("${palette.key} GLOSS with glassEnabled=false must disable shader backdrop", glassOffPolicy.useShaderBackdrop)
            assertEquals(
                "${palette.key} GLOSS with glassEnabled=false must force opaque alpha=1f",
                1f,
                glassOffPolicy.surfaceColor.alpha,
                0.001f,
            )

            val translucentBase = aeroCs.surfaceContainerHigh.copy(alpha = 0.88f)
            assertEquals(
                "${palette.key} resolveFrutigerAeroGlossBase(glass=false) must force alpha=1f",
                1f,
                resolveFrutigerAeroGlossBase(translucentBase, glassEnabled = false).alpha,
                0.001f,
            )
            assertEquals(
                "${palette.key} resolveFrutigerAeroGlossBase(glass=true) must preserve alpha",
                translucentBase.alpha,
                resolveFrutigerAeroGlossBase(translucentBase, glassEnabled = true).alpha,
                0.001f,
            )
            assertEquals(
                "${palette.key} resolveFrutigerAeroChromeBase(glass=false) must force alpha=1f",
                1f,
                resolveFrutigerAeroChromeBase(aeroCs.primaryContainer, 0.86f, glassEnabled = false).alpha,
                0.001f,
            )

            // 2. Single 1dp outer rim painted by drawFrutigerAeroGloss (no stacked BorderStroke on GLOSS panels/dialogs)
            val aeroPanel = panelChromeStyle(aeroPack, aeroCs.primary, aeroCs, typo, aeroExtra, aeroLook)
            assertNull("${palette.key} CardStyle.GLOSS panel must omit stacked BorderStroke", aeroPanel.border)

            val aeroModal = modalChromeTokens(aeroPack, aeroCs.primary, aeroCs, typo, aeroExtra, aeroLook)
            assertNull("${palette.key} CardStyle.GLOSS modal must omit stacked BorderStroke", aeroModal.border)

            // 3. Single outer rim stroke meets WCAG 2.2 AA 3.0:1 non-text contrast
            val opaqueBase = aeroCs.surfaceContainerHigh.copy(alpha = 1f)
            val rimColor = resolveFrutigerAeroOuterRimColor(opaqueBase, aeroCs.primary)
            val rimContrast = ColorContrast.contrastRatio(rimColor, opaqueBase)
            assertTrue(
                "${palette.key} Frutiger Aero outer rim contrast ${"%.2f".format(rimContrast)}:1 < 3.0:1",
                rimContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )
        }

        // Non-Aero packs preserve existing borders and backdrop behavior
        val firstPalette = Palettes.ALL.first()
        val frostedCs = buildLinkpointColorScheme(firstPalette, frostedPack)
        val frostedExtra = buildLinkpointExtraColors(firstPalette, frostedPack)
        val frostedLook = LookResolver.resolve(frostedPack, frostedCs, frostedExtra)
        assertNotNull(
            "CardStyle.FROSTED panel must preserve its fallback border when glass is disabled",
            panelChromeStyle(frostedPack, frostedCs.primary, frostedCs, typo, frostedExtra, frostedLook, glassEnabled = false).border,
        )
        assertNotNull(
            "CardStyle.FROSTED modal must preserve its fallback border when glass is disabled",
            modalChromeTokens(frostedPack, frostedCs.primary, frostedCs, typo, frostedExtra, frostedLook, glassEnabled = false).border,
        )

        val bevelCs = buildLinkpointColorScheme(firstPalette, bevelPack)
        val bevelExtra = buildLinkpointExtraColors(firstPalette, bevelPack)
        val bevelLook = LookResolver.resolve(bevelPack, bevelCs, bevelExtra)
        assertNotNull(
            "CardStyle.BEVEL (Skeuomorph) panel must preserve its border",
            panelChromeStyle(bevelPack, bevelCs.primary, bevelCs, typo, bevelExtra, bevelLook).border,
        )
        assertNotNull(
            "CardStyle.BEVEL (Skeuomorph) modal must preserve its border",
            modalChromeTokens(bevelPack, bevelCs.primary, bevelCs, typo, bevelExtra, bevelLook).border,
        )
    }

    @Test
    fun themedHudChipIsBorderlessForTonalInactiveWhilePreservingStatefulActiveAndNonM3Borders() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val chipBorderColor = hudChipBorderColor(
                active = false,
                accent = cs.primary,
                navChrome = pack.navChrome,
                colorScheme = cs,
            )
            val activeCueColor = hudChipActiveBorderColor(
                accent = cs.primary,
                navChrome = pack.navChrome,
                colorScheme = cs,
                extra = extra,
            )

            val inactiveBorder = hudChipBorder(
                showStatefulActiveCue = false,
                navChrome = pack.navChrome,
                resolvedLook = resolved,
                chipBorderColor = chipBorderColor,
                activeCueColor = activeCueColor,
            )
            when {
                pack.navChrome == NavChrome.WINAMP_CLASSIC ||
                    pack.navChrome == NavChrome.WIN95_CLASSIC ||
                    pack.look.card == CardStyle.TONAL -> assertNull(
                    "${pack.key} inactive HUD chip must be borderless",
                    inactiveBorder,
                )

                pack.look.card == CardStyle.CAP -> assertEquals(
                    "${pack.key} LCARS inactive HUD chip must keep tokenized LCARS HUD surface border",
                    resolved.borderStroke(color = chipBorderColor, width = resolved.lcars.hudSurfaceBorderWidth),
                    inactiveBorder,
                )

                else -> assertEquals(
                    "${pack.key} non-M3 inactive HUD chip must keep resolved control border",
                    BorderStroke(resolved.controlBorderWidth.coerceAtLeast(0.75.dp), chipBorderColor),
                    inactiveBorder,
                )
            }

            val activeBorder = hudChipBorder(
                showStatefulActiveCue = true,
                navChrome = pack.navChrome,
                resolvedLook = resolved,
                chipBorderColor = chipBorderColor,
                activeCueColor = activeCueColor,
            )
            when {
                pack.navChrome == NavChrome.WINAMP_CLASSIC ||
                    pack.navChrome == NavChrome.WIN95_CLASSIC -> {
                    assertNull(
                        "${pack.key} active retro bevel HUD chip must not stack a flat border",
                        activeBorder,
                    )
                    assertNull(
                        "${pack.key} active retro bevel HUD chip border policy must suppress modifierBorder",
                        resolveHudChipBorderPolicy(
                            pack = pack,
                            isActive = true,
                            effectiveBorder = activeBorder,
                        ).modifierBorder,
                    )
                }

                pack.navChrome == NavChrome.TOP_PIVOT -> assertEquals(
                    "${pack.key} stateful active HUD chip must preserve its active cue border",
                    BorderStroke(1.dp, chipBorderColor),
                    activeBorder,
                )

                pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> assertEquals(
                    "${pack.key} stateful active LCARS HUD chip must preserve its dual-viewport chip border at active cue thickness",
                    resolved.borderStroke(
                        color = chipBorderColor,
                        width = hudChipActiveCueThickness(pack.navChrome),
                        enforceContrast = false,
                    ),
                    activeBorder,
                )

                else -> assertEquals(
                    "${pack.key} stateful active HUD chip must preserve its active cue border",
                    BorderStroke(hudChipActiveCueThickness(pack.navChrome), activeCueColor),
                    activeBorder,
                )
            }
            assertEquals(
                "${pack.key} hudChipActiveCueThickness must stay synchronized with ResolvedLook.hudChipActiveBorderWidth",
                resolved.hudChipActiveBorderWidth,
                hudChipActiveCueThickness(pack.navChrome),
            )
        }
        assertEquals(1.dp, hudChipActiveCueThickness(NavChrome.BOTTOM_TERMINAL))
        assertEquals(1.dp, hudChipActiveCueThickness(NavChrome.BRUTALIST))
        assertEquals(1.dp, hudChipActiveCueThickness(NavChrome.LEFT_RAIL))
        assertEquals(2.dp, hudChipActiveCueThickness(NavChrome.BOTTOM_EDITORIAL))
        assertEquals(2.dp, hudChipActiveCueThickness(NavChrome.SWISS_GRID))
        assertEquals(2.dp, hudChipActiveCueThickness(NavChrome.PIP_BOY))
        assertEquals(3.dp, hudChipActiveCueThickness(NavChrome.TOP_PIVOT))

        // WCAG 2.2 SC 1.4.11 contrast for floating HUD buttons on M3 Expressive remains >= 3.0:1
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        val m3Cs = buildLinkpointColorScheme(palette, m3Pack)
        for (active in listOf(false, true)) {
            val floatingBorder = resolveHudFloatingButtonBorderColor(
                active = active,
                accent = m3Cs.primary,
                navChrome = m3Pack.navChrome,
                colorScheme = m3Cs,
            )
            val ratio = ColorContrast.contrastRatio(floatingBorder, m3Cs.surface)
            assertTrue(
                "M3_EXPRESSIVE floating button border (active=$active) contrast ${"%.2f".format(ratio)}:1 < 3.0:1",
                ratio >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )
        }
    }

    @Test
    fun artDecoRuleRailHudChipActiveBorderAlignsTo1dpStandardAnd2dpHighContrast() {
        assertEquals(1.dp, LookResolver.hudChipActiveCueThicknessFor(NavChrome.LEFT_RAIL))
        assertEquals(1.dp, hudChipActiveCueThickness(NavChrome.LEFT_RAIL))
        assertEquals(2.dp, LookResolver.hudChipActiveCueThicknessFor(NavChrome.BOTTOM_EDITORIAL))
        assertEquals(2.dp, hudChipActiveCueThickness(NavChrome.BOTTOM_EDITORIAL))
        assertEquals(2.dp, LookResolver.hudChipActiveCueThicknessFor(NavChrome.SWISS_GRID))
        assertEquals(2.dp, hudChipActiveCueThickness(NavChrome.SWISS_GRID))

        val ruleRailPack = LayoutPacks.RULE_RAIL
        val swissPack = LayoutPacks.SWISS
        val editorialPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_EDITORIAL }

        for (palette in Palettes.ALL) {
            val ruleRailCs = buildLinkpointColorScheme(palette, ruleRailPack)
            val ruleRailExtra = buildLinkpointExtraColors(palette, ruleRailPack)
            for (highContrast in listOf(false, true)) {
                val ruleRailLook = LookResolver.resolve(
                    ruleRailPack,
                    ruleRailCs,
                    ruleRailExtra,
                    palette.effects,
                    palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                val expectedWidth = if (highContrast) 2.dp else 1.dp
                assertEquals(
                    "RULE_RAIL/${palette.key} hudChipActiveBorderWidth (highContrast=$highContrast)",
                    expectedWidth,
                    ruleRailLook.hudChipActiveBorderWidth,
                )
                assertEquals(
                    "RULE_RAIL/${palette.key} must preserve ShadowPolicy.ELEVATED",
                    ShadowPolicy.ELEVATED,
                    ruleRailLook.overlayShadowPolicy,
                )
                val chipBorderColor = hudChipBorderColor(
                    active = false,
                    accent = ruleRailCs.primary,
                    navChrome = ruleRailPack.navChrome,
                    colorScheme = ruleRailCs,
                    highContrast = highContrast,
                )
                val activeCueColor = hudChipActiveBorderColor(
                    accent = ruleRailCs.primary,
                    navChrome = ruleRailPack.navChrome,
                    colorScheme = ruleRailCs,
                    extra = ruleRailExtra,
                    highContrast = highContrast,
                )
                val activeBorder = hudChipBorder(
                    showStatefulActiveCue = true,
                    navChrome = ruleRailPack.navChrome,
                    resolvedLook = ruleRailLook,
                    chipBorderColor = chipBorderColor,
                    activeCueColor = activeCueColor,
                )
                assertNotNull(
                    "RULE_RAIL/${palette.key} active HUD chip border must be non-null (highContrast=$highContrast)",
                    activeBorder,
                )
                assertEquals(
                    "RULE_RAIL/${palette.key} active HUD chip border width (highContrast=$highContrast)",
                    expectedWidth,
                    activeBorder!!.width,
                )
                val inactiveBorder = hudChipBorder(
                    showStatefulActiveCue = false,
                    navChrome = ruleRailPack.navChrome,
                    resolvedLook = ruleRailLook,
                    chipBorderColor = chipBorderColor,
                    activeCueColor = activeCueColor,
                )
                assertNotNull(
                    "RULE_RAIL/${palette.key} inactive HUD chip border must be non-null (highContrast=$highContrast)",
                    inactiveBorder,
                )
                assertEquals(
                    "RULE_RAIL/${palette.key} inactive HUD chip border width (highContrast=$highContrast)",
                    expectedWidth,
                    inactiveBorder!!.width,
                )
                val activeBorderColor = (activeBorder.brush as androidx.compose.ui.graphics.SolidColor).value
                if (highContrast) {
                    val cueContrastVsActiveFill = ColorContrast.contrastRatio(activeCueColor, ruleRailCs.primary)
                    assertTrue(
                        "RULE_RAIL/${palette.key} high-contrast active cue contrast vs active fill ${"%.2f".format(cueContrastVsActiveFill)}:1 < ${ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR}",
                        cueContrastVsActiveFill >= ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR - 0.01,
                    )
                    val borderContrastVsSurface = ColorContrast.contrastRatio(activeBorderColor, ruleRailLook.cardContrastSurface)
                    assertTrue(
                        "RULE_RAIL/${palette.key} high-contrast active border contrast vs cardContrastSurface ${"%.2f".format(borderContrastVsSurface)}:1 < ${ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR}",
                        borderContrastVsSurface >= ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR - 0.01,
                    )
                } else {
                    val contrastVsActiveFill = ColorContrast.contrastRatio(activeBorderColor, ruleRailCs.primary)
                    assertTrue(
                        "RULE_RAIL/${palette.key} standard active HUD chip border contrast vs active fill ${"%.2f".format(contrastVsActiveFill)}:1 < ${ColorContrast.WCAG_AA_CHROME}",
                        contrastVsActiveFill >= ColorContrast.WCAG_AA_CHROME - 0.01,
                    )
                }
            }
        }

        val samplePalette = Palettes.ALL.first()
        val swissCs = buildLinkpointColorScheme(samplePalette, swissPack)
        val swissLook = LookResolver.resolve(swissPack, swissCs, buildLinkpointExtraColors(samplePalette, swissPack))
        assertEquals("SWISS active HUD chip border width must remain 2.dp", 2.dp, swissLook.hudChipActiveBorderWidth)

        val editorialCs = buildLinkpointColorScheme(samplePalette, editorialPack)
        val editorialLook = LookResolver.resolve(editorialPack, editorialCs, buildLinkpointExtraColors(samplePalette, editorialPack))
        assertEquals("BOTTOM_EDITORIAL active HUD chip border width must remain 2.dp", 2.dp, editorialLook.hudChipActiveBorderWidth)
    }

    @Test
    fun retroBevelChromeResolvesCanonicalTokensAndBorderlessActiveHudChips() {
        val palette = Palettes.ALL.first()

        fun extractBevelElement(modifier: Modifier): Bevel3DFrameElement? = modifier.foldIn<Bevel3DFrameElement?>(null) { acc, element ->
            acc ?: (element as? Bevel3DFrameElement)
        }

        val winampCs = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP)
        val winampLook = LookResolver.resolve(
            LayoutPacks.WINAMP,
            winampCs,
            buildLinkpointExtraColors(palette, LayoutPacks.WINAMP, winampCs),
        )
        val winampRaised = extractBevelElement(Modifier.retroBevelChrome(look = winampLook))
        assertNotNull("Winamp Classic must produce a Bevel3DFrameElement", winampRaised)
        assertEquals(1.25.dp, winampRaised!!.strokeWidth)
        assertFalse("Winamp Classic must render a single bevel ring", winampRaised.doubleBevel)
        assertFalse("Default polarity must be raised", winampRaised.sunken)

        val winampSunken = extractBevelElement(
            Modifier.retroBevelChrome(look = winampLook, polarity = RetroBevelPolarity.SUNKEN),
        )
        assertNotNull("Winamp Classic sunken bevel must be present", winampSunken)
        assertEquals(1.25.dp, winampSunken!!.strokeWidth)
        assertFalse("Winamp Classic sunken bevel must stay single-ring", winampSunken.doubleBevel)
        assertTrue("SUNKEN polarity must set sunken = true", winampSunken.sunken)

        val winampPressed = extractBevelElement(
            Modifier.retroBevelChrome(look = winampLook, polarity = RetroBevelPolarity.PRESSED),
        )
        assertNotNull("Winamp Classic pressed bevel must be present", winampPressed)
        assertTrue("PRESSED polarity must set sunken = true", winampPressed!!.sunken)
        assertFalse("Winamp Classic pressed bevel must stay single-ring", winampPressed.doubleBevel)

        val win95Cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Look = LookResolver.resolve(
            LayoutPacks.WIN95,
            win95Cs,
            buildLinkpointExtraColors(palette, LayoutPacks.WIN95, win95Cs),
        )
        val win95Raised = extractBevelElement(Modifier.retroBevelChrome(look = win95Look))
        assertNotNull("Win95 Classic must produce a Bevel3DFrameElement", win95Raised)
        assertEquals(2.dp, win95Raised!!.strokeWidth)
        assertTrue("Win95 Classic must preserve 2-ring double bevel", win95Raised.doubleBevel)
        assertFalse("Default Win95 polarity must be raised", win95Raised.sunken)

        val win95Sunken = extractBevelElement(
            Modifier.retroBevelChrome(look = win95Look, polarity = RetroBevelPolarity.SUNKEN),
        )
        assertNotNull("Win95 Classic sunken bevel must be present", win95Sunken)
        assertEquals(2.dp, win95Sunken!!.strokeWidth)
        assertTrue("Win95 Classic sunken bevel must preserve double bevel", win95Sunken.doubleBevel)
        assertTrue("Win95 SUNKEN polarity must set sunken = true", win95Sunken.sunken)

        val nonRetroPacks = listOf(
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.POLISHED,
            LayoutPacks.BRUTALIST,
            LayoutPacks.METRO,
            LayoutPacks.LCARS,
            LayoutPacks.M3_EXPRESSIVE,
        )
        for (pack in nonRetroPacks) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val look = LookResolver.resolve(pack, cs, buildLinkpointExtraColors(palette, pack, cs))
            assertNull(
                "${pack.key} must not attach a Bevel3DFrameElement via retroBevelChrome",
                extractBevelElement(Modifier.retroBevelChrome(look = look)),
            )
        }

        for (pack in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val syntheticBorder = BorderStroke(2.dp, cs.primary)
            for (active in listOf(false, true)) {
                val policy = resolveHudChipBorderPolicy(
                    pack = pack,
                    isActive = active,
                    effectiveBorder = syntheticBorder,
                )
                assertNull(
                    "${pack.key} (active=$active) must suppress flat modifierBorder on retro bevel HUD chips",
                    policy.modifierBorder,
                )
                assertNull(
                    "${pack.key} (active=$active) must not emit frosted rimBorderColor",
                    policy.rimBorderColor,
                )
            }
        }
    }

    @Test
    fun pressEditorialPanelChromeStyleUsesSerifMastheadWithNegativeTracking() {
        val palette = Palettes.ALL.first()
        val press = LayoutPacks.PRESS
        assertEquals(HeadStyle.EDITORIAL, press.look.head)
        val cs = buildLinkpointColorScheme(palette, press)
        val extra = buildLinkpointExtraColors(palette, press)

        for (largeType in listOf(false, true)) {
            val typo = LayoutPacks.typographyFor(press, largeTypeEnabled = largeType)
            val style = panelChromeStyle(
                pack = press,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )

            val expectedTitleSize = if (largeType) 32.sp else 28.sp
            val expectedSubtitleSize = if (largeType) 15.sp else 12.sp
            assertEquals(
                "Press panel title must use Source Serif 4 (largeType=$largeType)",
                PackFontRegistry.SOURCE_SERIF_4,
                style.titleStyle.fontFamily,
            )
            assertEquals(FontWeight.SemiBold, style.titleStyle.fontWeight)
            assertEquals(expectedTitleSize, style.titleStyle.fontSize)
            assertEquals((-0.25f).sp, style.titleStyle.letterSpacing)
            assertTrue("Press panel title tracking must be negative", style.titleStyle.letterSpacing.value < 0f)
            assertEquals(
                expectedTitleSize.value * 1.12f,
                style.titleStyle.lineHeight.value,
                0.01f,
            )
            assertEquals(
                LayoutPacks.editorialMastheadTitleStyle(press, typo),
                style.titleStyle,
            )
            assertEquals(PackFontRegistry.SOURCE_SERIF_4, style.subtitleStyle.fontFamily)
            assertEquals(expectedSubtitleSize, style.subtitleStyle.fontSize)
            assertEquals(0.sp, style.subtitleStyle.letterSpacing)
            assertTrue(
                "Press panel subtitle lineHeight must be >= 1.5x (largeType=$largeType)",
                style.subtitleStyle.lineHeight.value / style.subtitleStyle.fontSize.value >= 1.5f,
            )
            assertEquals(
                LayoutPacks.editorialMastheadSubtitleStyle(press, typo),
                style.subtitleStyle,
            )
        }
    }

    @Test
    fun panelChromeStylePreservesSwiss16DpBodyGap() {
        val palette = Palettes.ALL.first()
        val typo = Typography()
        val swiss = LayoutPacks.SWISS
        val cs = buildLinkpointColorScheme(palette, swiss)
        val extra = buildLinkpointExtraColors(palette, swiss)
        val style = panelChromeStyle(
            pack = swiss,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = typo,
            extra = extra,
        )
        assertEquals(16.dp, style.bodySpacing)
    }

    @Test
    fun panelChromeStyleDecouplesZeroGapPacksAndPreservesPositiveGapPacks() {
        val palette = Palettes.ALL.first()
        val typo = Typography()
        for (pack in listOf(LayoutPacks.PRESS, LayoutPacks.RULE_RAIL)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals("${pack.key} look.gap must remain 0.dp for quiet/ruled card stacks", 0.dp, pack.look.gap)
            assertEquals("${pack.key} bodySpacing must fall back to 6.dp compact floor", 6.dp, style.bodySpacing)
        }

        for (pack in LayoutPacks.ALL.filter { it.look.gap > 0.dp }) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals(
                "${pack.key} bodySpacing must preserve positive look.gap.coerceIn(4.dp, 16.dp)",
                pack.look.gap.coerceIn(4.dp, 16.dp),
                style.bodySpacing,
            )
        }
    }

    @Test
    fun artDecoRuleRailUsesDoubleEditorialDividerAndPackDrivenTracking() {
        val pack = LayoutPacks.RULE_RAIL
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val typo = LayoutPacks.typographyFor(pack)

        val style = panelChromeStyle(
            pack = pack,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = typo,
            extra = extra,
        )

        val resolvedLook = LookResolver.resolve(pack, cs, extra)
        assertEquals(SurfaceCornerFrame.ART_DECO_STEPPED_FRAME, resolvedLook.toolPanelChrome.surfaceCornerFrame)
        assertEquals(PanelSpineStyle.NONE, style.spine)
        assertEquals(PanelDividerStyle.ART_DECO_RULE, style.divider)
        assertEquals(PanelLeadingBadge.ART_DECO_DIAMOND, style.leadingBadge)
        assertEquals("INVENTORY", style.formatTitle("Inventory"))
        assertEquals(pack.headerLetterSpacing.sp, style.titleStyle.letterSpacing)
        assertNull(sectionTitleDividerStyle(NavChrome.LEFT_RAIL))
        assertNull(sectionTitleDividerStyle(NavChrome.STARGATE_COMMAND))
        assertEquals(
            SectionTitleDividerKind.STARGATE_TACTICAL_RULE,
            LookResolver.sectionTitleChromeFor(NavChrome.STARGATE_COMMAND).dividerKind,
        )
        assertEquals(ThemedDividerStyle.DOUBLE_EDITORIAL, sectionTitleDividerStyle(NavChrome.BOTTOM_EDITORIAL))
        assertEquals(ThemedDividerStyle.SINGLE, sectionTitleDividerStyle(NavChrome.WIN95_CLASSIC))
        assertEquals(ThemedDividerStyle.SINGLE, sectionTitleDividerStyle(NavChrome.SWISS_GRID))
        assertEquals(ThemedDividerStyle.SINGLE, sectionTitleDividerStyle(NavChrome.BRUTALIST))
        assertNull(sectionTitleDividerStyle(NavChrome.BOTTOM_DOCK))
        assertNull(sectionTitleDividerStyle(NavChrome.TOP_PIVOT))
    }

    @Test
    fun terminalPanelUsesPromptSubtitlePackLetterSpacingAndFlatBoxElevation() {
        val inkPalette = Palettes.byKey("ink")
        val typo = Typography()

        val terminalPack = LayoutPacks.TERMINAL
        val terminalCs = buildLinkpointColorScheme(inkPalette, terminalPack)
        val terminalExtra = buildLinkpointExtraColors(inkPalette, terminalPack)
        val terminalLook = LookResolver.resolve(terminalPack, terminalCs, terminalExtra)
        val terminalStyle = panelChromeStyle(
            pack = terminalPack,
            accentColor = terminalCs.primary,
            colorScheme = terminalCs,
            typography = typo,
            extra = terminalExtra,
            resolvedLook = terminalLook,
        )

        assertEquals(1.2.sp, terminalStyle.titleStyle.letterSpacing)
        assertEquals("> telemetry", terminalStyle.formatSubtitle("telemetry"))
        assertEquals(0.dp, terminalLook.cardElevation)
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 0.dp),
            chromeElevationFor(
                shadowPolicy = terminalStyle.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = terminalStyle.flatOverlayChrome,
            ),
        )

        // Pip-Boy (CardStyle.CRT) uses its own 1.3.sp tracking, keeps // subtitles, and resolves flat 0.dp CRT chrome (ShadowPolicy.NONE)
        val pipBoyPack = LayoutPacks.PIP_BOY
        val pipBoyCs = buildLinkpointColorScheme(inkPalette, pipBoyPack)
        val pipBoyExtra = buildLinkpointExtraColors(inkPalette, pipBoyPack)
        val pipBoyLook = LookResolver.resolve(pipBoyPack, pipBoyCs, pipBoyExtra)
        val pipBoyStyle = panelChromeStyle(
            pack = pipBoyPack,
            accentColor = pipBoyCs.primary,
            colorScheme = pipBoyCs,
            typography = typo,
            extra = pipBoyExtra,
            resolvedLook = pipBoyLook,
        )
        assertEquals(1.3.sp, pipBoyStyle.titleStyle.letterSpacing)
        assertEquals("// telemetry", pipBoyStyle.formatSubtitle("telemetry"))
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 0.dp),
            chromeElevationFor(
                shadowPolicy = pipBoyStyle.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = pipBoyStyle.flatOverlayChrome,
            ),
        )

        // COMPACT_DOCK (CardStyle.BOX) keeps clear 1.dp border + opaque container separation
        val compactPack = LayoutPacks.COMPACT
        val compactCs = buildLinkpointColorScheme(inkPalette, compactPack)
        val compactExtra = buildLinkpointExtraColors(inkPalette, compactPack)
        val compactLook = LookResolver.resolve(compactPack, compactCs, compactExtra)
        val compactStyle = panelChromeStyle(
            pack = compactPack,
            accentColor = compactCs.primary,
            colorScheme = compactCs,
            typography = typo,
            extra = compactExtra,
            resolvedLook = compactLook,
        )
        assertEquals(CardStyle.BOX, compactPack.look.card)
        assertTrue("COMPACT_DOCK must keep >= 1.dp border for viewport separation", (compactStyle.border?.width ?: 0.dp) >= 1.dp)
        assertTrue("COMPACT_DOCK must keep high-opacity container surface for viewport separation", compactStyle.containerColor.alpha >= 0.9f)

        // Non-wireframe packs preserve their shadows
        for (pack in listOf(LayoutPacks.SKEUOMORPH, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.WIN95)) {
            val cs = buildLinkpointColorScheme(inkPalette, pack)
            val extra = buildLinkpointExtraColors(inkPalette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val elevation = chromeElevationFor(
                shadowPolicy = pack.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = look.flatOverlayChrome,
            )
            assertTrue("${pack.key} must preserve non-zero shadow elevation", elevation.shadow > 0.dp)
        }
    }

    @Test
    fun panelChromeStyleAppliesSwissGridSemiBoldTrackingWithoutAffectingOtherStackPacks() {
        val palette = Palettes.ALL.first()
        val typo = Typography()

        val swissCs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS)
        val swissStyle = panelChromeStyle(
            pack = LayoutPacks.SWISS,
            accentColor = swissCs.primary,
            colorScheme = swissCs,
            typography = typo,
            extra = swissExtra,
        )
        assertEquals(FontWeight.SemiBold, swissStyle.titleStyle.fontWeight)
        assertEquals(0.2.sp, swissStyle.titleStyle.letterSpacing)
        assertEquals(typo.titleMedium.fontSize, swissStyle.titleStyle.fontSize)
        assertEquals("Inventory", swissStyle.formatTitle("Inventory"))

        // Non-Swiss HeadStyle.STACK packs retain their existing titleStyle behavior.
        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val polishedStyle = panelChromeStyle(
            pack = LayoutPacks.POLISHED,
            accentColor = polishedCs.primary,
            colorScheme = polishedCs,
            typography = typo,
            extra = polishedExtra,
        )
        assertEquals(typo.titleMedium, polishedStyle.titleStyle)

        val compactCs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
        val compactExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT)
        val compactStyle = panelChromeStyle(
            pack = LayoutPacks.COMPACT,
            accentColor = compactCs.primary,
            colorScheme = compactCs,
            typography = typo,
            extra = compactExtra,
        )
        assertEquals(typo.titleSmall.copy(fontWeight = FontWeight.SemiBold), compactStyle.titleStyle)
    }

    @Test
    fun cyberpunkPanelBadgeAndInactiveHudChipMeetWcagContrastAcrossAll64Palettes() {
        val typo = Typography()
        val pack = LayoutPacks.CYBERPUNK
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals(
                "${palette.key}×cyberpunk must use CYBERPUNK_BRACKET leading badge",
                PanelLeadingBadge.CYBERPUNK_BRACKET,
                style.leadingBadge,
            )
            val (inactiveFg, inactiveBg) = hudChipColors(
                active = false,
                accent = cs.primary,
                navChrome = NavChrome.CYBERPUNK,
                colorScheme = cs,
                extra = extra,
            )
            assertEquals(
                "${palette.key}×cyberpunk inactive chip bg must be surfaceContainerLow",
                cs.surfaceContainerLow,
                inactiveBg,
            )
            val ratio = ColorContrast.contrastRatio(inactiveFg, inactiveBg)
            assertTrue(
                "${palette.key}×cyberpunk inactive HUD chip contrast ${"%.2f".format(ratio)}:1 < 4.5:1",
                ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
        }
    }

    @Test
    fun winampUiSitesMaintainWcagContrastAcrossAll64PalettesAndRawSchemes() {
        assertEquals(64, Palettes.ALL.size)
        val typo = Typography()
        val pack = LayoutPacks.WINAMP
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val builtCs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            // Also exercise raw un-clamped accent tokens to cover custom themes and Compose previews.
            val rawCs = builtCs.copy(
                primary = Color(palette.c.getValue("pri")),
                secondary = Color(palette.c.getValue("sec")),
            )
            val schemes = listOf(
                "${palette.key}(built)" to builtCs,
                "${palette.key}(raw)" to rawCs,
            )

            for ((label, cs) in schemes) {
                val style = panelChromeStyle(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )
                val collapsedRatio = ColorContrast.contrastRatio(style.subtitleColor, cs.surfaceContainerHighest)
                if (collapsedRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$label panel subtitle (collapsed on surfaceContainerHighest): ${"%.2f".format(collapsedRatio)}:1 < 4.5:1"
                }
                val expandedRatio = ColorContrast.contrastRatio(style.subtitleColor, style.containerColor)
                if (expandedRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$label panel subtitle (expanded on containerColor): ${"%.2f".format(expandedRatio)}:1 < 4.5:1"
                }

                val headerColors = resolveWinampLoginHeaderColors(cs)
                val deckTitleRatio = ColorContrast.contrastRatio(headerColors.deckTitleColor, cs.surfaceContainerHighest)
                if (deckTitleRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$label login deck title on surfaceContainerHighest: ${"%.2f".format(deckTitleRatio)}:1 < 4.5:1"
                }
                val bitrateRatio = ColorContrast.contrastRatio(headerColors.bitrateColor, cs.surfaceContainerHighest)
                if (bitrateRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$label login bitrate on surfaceContainerHighest: ${"%.2f".format(bitrateRatio)}:1 < 4.5:1"
                }

                val checkedSwitchColor = resolveWinampLedSwitchLabelColor(cs, checked = true)
                val switchRatio = ColorContrast.contrastRatio(checkedSwitchColor, cs.surfaceContainerHighest)
                if (switchRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$label WINAMP_LED checked label on surfaceContainerHighest: ${"%.2f".format(switchRatio)}:1 < 4.5:1"
                }
            }

            // Passing raw tokens must be preserved unchanged.
            val rawStyle = panelChromeStyle(
                pack = pack,
                accentColor = rawCs.primary,
                colorScheme = rawCs,
                typography = typo,
                extra = extra,
            )
            val rawSec = rawCs.secondary.copy(alpha = 1f)
            if (
                ColorContrast.contrastRatio(rawSec, rawCs.surfaceContainerHighest) >= ColorContrast.WCAG_AA_TEXT &&
                ColorContrast.contrastRatio(rawSec, rawStyle.containerColor) >= ColorContrast.WCAG_AA_TEXT
            ) {
                assertEquals(
                    "${palette.key} already-passing raw secondary must be preserved for Winamp panel subtitle",
                    rawSec,
                    rawStyle.subtitleColor,
                )
            }
        }

        assertTrue(
            "Winamp UI contrast violations:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun frostedChromeGlassDisabledFallbackRestoresOpaqueContainerAndElevation() {
        val palette = Palettes.ALL.first()
        val typo = Typography()
        val fallbackColor = Color(0xFF223344)

        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val treatment = LookResolver.surfaceTreatmentFor(pack)
            val styleGlassOff = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = false,
            )
            val modalGlassOff = modalChromeTokens(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = false,
            )
            val decoratedGlassOn = resolveDecoratedChromeSurfaceStyle(
                pack = pack,
                color = cs.surfaceContainerHigh,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                applySurfaceTreatment = true,
                glassEnabled = true,
            )
            val decoratedGlassOff = resolveDecoratedChromeSurfaceStyle(
                pack = pack,
                color = cs.surfaceContainerHigh,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                applySurfaceTreatment = true,
                glassEnabled = false,
            )

            when (treatment) {
                SurfaceTreatment.FROSTED -> {
                    assertFalse(
                        "${pack.key} FROSTED must disable shader backdrop when glassEnabled = false",
                        chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false),
                    )
                    assertEquals(
                        "${pack.key} FROSTED must return fallback color when glassEnabled = false",
                        fallbackColor,
                        resolveChromeSurfaceContainerColor(pack, fallbackColor, glassEnabled = false),
                    )
                    assertEquals(
                        "${pack.key} panelChromeStyle must use opaque panelSurface when glassEnabled = false",
                        resolved.panelSurface.copy(alpha = 1f),
                        styleGlassOff.containerColor,
                    )
                    assertEquals(
                        "${pack.key} modalChromeTokens must use opaqueSurfaceRef when glassEnabled = false",
                        modalGlassOff.opaqueSurfaceRef,
                        modalGlassOff.surfaceColor,
                    )
                    assertTrue("${pack.key} DecoratedChromeSurface uses shader when glassEnabled = true", decoratedGlassOn.usesShaderBackdrop)
                    assertEquals(Color.Transparent, decoratedGlassOn.containerColor)
                    assertEquals(0.dp, decoratedGlassOn.tonalElevation)
                    assertEquals(0.dp, decoratedGlassOn.shadowElevation)

                    assertFalse("${pack.key} DecoratedChromeSurface disables shader when glassEnabled = false", decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(cs.surfaceContainerHigh.copy(alpha = 1f), decoratedGlassOff.containerColor)
                    assertEquals(6.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(8.dp, decoratedGlassOff.shadowElevation)
                }

                SurfaceTreatment.GLOSS -> {
                    assertTrue(
                        "${pack.key} GLOSS must remain shader-backed when glassEnabled = false",
                        chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false),
                    )
                    assertEquals(
                        Color.Transparent,
                        resolveChromeSurfaceContainerColor(pack, fallbackColor, glassEnabled = false),
                    )
                    assertEquals(Color.Transparent, styleGlassOff.containerColor)
                    assertEquals(Color.Transparent, modalGlassOff.surfaceColor)
                    assertTrue(decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(Color.Transparent, decoratedGlassOff.containerColor)
                    assertEquals(0.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(0.dp, decoratedGlassOff.shadowElevation)
                }

                SurfaceTreatment.AQUA_PORCELAIN,
                SurfaceTreatment.BEVEL,
                SurfaceTreatment.STANDARD,
                -> {
                    val expectedPanelSurface = if (pack.look.card == CardStyle.FLAT) {
                        resolved.viewportOverlaySurface
                    } else {
                        resolved.panelSurface
                    }
                    assertFalse(chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false))
                    assertEquals(fallbackColor, resolveChromeSurfaceContainerColor(pack, fallbackColor, glassEnabled = false))
                    assertEquals(expectedPanelSurface, styleGlassOff.containerColor)
                    assertEquals(modalGlassOff.opaqueSurfaceRef, modalGlassOff.surfaceColor)
                    assertFalse(decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(cs.surfaceContainerHigh, decoratedGlassOff.containerColor)
                    assertEquals(6.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(8.dp, decoratedGlassOff.shadowElevation)
                }
            }
        }

        // Non-transparent fallback surface preserves non-zero elevation for ELEVATED policy
        val orbitalElevation = chromeElevationFor(
            shadowPolicy = ShadowPolicy.ELEVATED,
            elevatedShadow = 8.dp,
            bevelShadow = 2.dp,
            isTransparentSurface = false,
        )
        assertTrue("Opaque fallback tonal elevation must be > 0.dp", orbitalElevation.tonal > 0.dp)
        assertTrue("Opaque fallback shadow elevation must be > 0.dp", orbitalElevation.shadow > 0.dp)
    }

    @Test
    fun orbitalHudSurfaceAndModalChromeUseSurfaceContainerHighReference() {
        val typo = Typography()
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val (_, hudRefBg) = hudSurfaceColors(
                pack = LayoutPacks.ORBITAL,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals(
                "${palette.key} ORBITAL_HUD hudSurfaceColors refBg must use surfaceContainerHigh",
                cs.surfaceContainerHigh,
                hudRefBg,
            )

            val modalGlassOn = modalChromeTokens(
                pack = LayoutPacks.ORBITAL,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
                glassEnabled = true,
            )
            val modalGlassOff = modalChromeTokens(
                pack = LayoutPacks.ORBITAL,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
                glassEnabled = false,
            )
            assertEquals(
                "${palette.key} ORBITAL_HUD modalChromeTokens opaqueSurfaceRef must use surfaceContainerHigh",
                cs.surfaceContainerHigh,
                modalGlassOn.opaqueSurfaceRef,
            )
            assertEquals(Color.Transparent, modalGlassOn.surfaceColor)
            assertEquals(cs.surfaceContainerHigh, modalGlassOff.opaqueSurfaceRef)
            assertEquals(cs.surfaceContainerHigh, modalGlassOff.surfaceColor)
        }
    }

    @Test
    fun allFrostedPacksHudSurfaceAndModalChromeUseSurfaceContainerHighAndPreserveMacAqua() {
        val typo = Typography()
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.LIQUID_GLASS,
        )
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA))

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val (_, hudRefBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )
                assertEquals(
                    "${palette.key} ${pack.key} hudSurfaceColors refBg must use surfaceContainerHigh",
                    cs.surfaceContainerHigh,
                    hudRefBg,
                )

                val modalGlassOn = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    glassEnabled = true,
                )
                val modalGlassOff = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    glassEnabled = false,
                )
                assertEquals(
                    "${palette.key} ${pack.key} modalChromeTokens(glassEnabled=true) opaqueSurfaceRef must use surfaceContainerHigh",
                    cs.surfaceContainerHigh,
                    modalGlassOn.opaqueSurfaceRef,
                )
                assertEquals(Color.Transparent, modalGlassOn.surfaceColor)
                assertEquals(
                    "${palette.key} ${pack.key} modalChromeTokens(glassEnabled=false) opaqueSurfaceRef must use surfaceContainerHigh",
                    cs.surfaceContainerHigh,
                    modalGlassOff.opaqueSurfaceRef,
                )
                assertEquals(
                    "${palette.key} ${pack.key} modalChromeTokens(glassEnabled=false) surfaceColor must promote surfaceContainerHigh to opaque",
                    cs.surfaceContainerHigh.copy(alpha = 1f),
                    modalGlassOff.surfaceColor,
                )
            }

            // Non-regression: MAC_AQUA stays on AQUA_PORCELAIN and does not enter the FROSTED surfaceContainerHigh branch
            val aquaCs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
            val aquaExtra = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
            val aquaResolved = LookResolver.resolve(LayoutPacks.MAC_AQUA, aquaCs, aquaExtra)
            val (_, aquaHudRefBg) = hudSurfaceColors(
                pack = LayoutPacks.MAC_AQUA,
                accentColor = aquaCs.primary,
                colorScheme = aquaCs,
                typography = typo,
                extra = aquaExtra,
                resolvedLook = aquaResolved,
            )
            assertEquals(
                "${palette.key} MAC_AQUA hudSurfaceColors refBg must stay on viewportOverlaySurface",
                aquaResolved.viewportOverlaySurface.copy(alpha = 1f),
                aquaHudRefBg,
            )

            val aquaModalGlassOn = modalChromeTokens(
                pack = LayoutPacks.MAC_AQUA,
                accentColor = aquaCs.primary,
                colorScheme = aquaCs,
                typography = typo,
                extra = aquaExtra,
                resolvedLook = aquaResolved,
                glassEnabled = true,
            )
            val aquaModalGlassOff = modalChromeTokens(
                pack = LayoutPacks.MAC_AQUA,
                accentColor = aquaCs.primary,
                colorScheme = aquaCs,
                typography = typo,
                extra = aquaExtra,
                resolvedLook = aquaResolved,
                glassEnabled = false,
            )
            assertEquals(
                "${palette.key} MAC_AQUA modalChromeTokens opaqueSurfaceRef must stay on panelSurface",
                aquaResolved.panelSurface.copy(alpha = 1f),
                aquaModalGlassOn.opaqueSurfaceRef,
            )
            assertEquals(aquaResolved.panelSurface.copy(alpha = 1f), aquaModalGlassOn.surfaceColor)
            assertEquals(aquaResolved.panelSurface.copy(alpha = 1f), aquaModalGlassOff.opaqueSurfaceRef)
            assertEquals(aquaResolved.panelSurface.copy(alpha = 1f), aquaModalGlassOff.surfaceColor)
        }
    }

    @Test
    fun disabledGlassDisablesFrostedShaderBackdropAndPromotesOpaqueContainerColor() {
        val palette = Palettes.ALL.first()
        val typo = Typography()
        val overrideColor = Color(0xFF1F2A38)
        val translucentFallback = Color(0xFF223344).copy(alpha = 0.72f)

        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val disabledStyle = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = false,
            )
            val disabledModal = modalChromeTokens(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = false,
            )
            val decoratedGlassOff = resolveDecoratedChromeSurfaceStyle(
                pack = pack,
                color = overrideColor,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                applySurfaceTreatment = true,
                glassEnabled = false,
            )
            val treatment = LookResolver.surfaceTreatmentFor(pack)

            when (treatment) {
                SurfaceTreatment.FROSTED -> {
                    assertEquals(
                        "${pack.key} FROSTED must resolve to STANDARD when glassEnabled=false",
                        ChromeSurfaceDecorationKind.STANDARD,
                        resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                    )
                    assertFalse(
                        "${pack.key} FROSTED must not use shader backdrop when glassEnabled=false",
                        chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false),
                    )
                    val resolvedContainer = resolveChromeSurfaceContainerColor(
                        pack = pack,
                        fallbackContainerColor = resolved.panelSurface,
                        glassEnabled = false,
                    )
                    assertEquals(
                        "${pack.key} FROSTED disabled-glass containerColor must be opaque",
                        resolved.panelSurface.copy(alpha = 1f),
                        resolvedContainer,
                    )
                    assertEquals(
                        "${pack.key} FROSTED must force opaque alpha = 1f fallback for translucent colors",
                        translucentFallback.copy(alpha = 1f),
                        resolveChromeSurfaceContainerColor(
                            pack = pack,
                            fallbackContainerColor = translucentFallback,
                            glassEnabled = false,
                        ),
                    )
                    assertEquals(
                        "${pack.key} FROSTED with Color.Transparent fallback must stay transparent",
                        Color.Transparent,
                        resolveChromeSurfaceContainerColor(
                            pack = pack,
                            fallbackContainerColor = Color.Transparent,
                            glassEnabled = false,
                        ),
                    )
                    assertEquals(1f, resolvedContainer.alpha, 0.001f)
                    assertEquals(resolved.panelSurface.copy(alpha = 1f), disabledStyle.containerColor)
                    assertEquals(disabledModal.opaqueSurfaceRef, disabledModal.surfaceColor)
                    assertEquals(1f, disabledModal.surfaceColor.alpha, 0.001f)
                    assertEquals(
                        overrideColor,
                        resolveChromeSurfaceContainerColor(
                            pack = pack,
                            fallbackContainerColor = overrideColor,
                            hasContainerColorOverride = true,
                            glassEnabled = false,
                        ),
                    )
                    assertEquals(
                        "${pack.key} FROSTED must force opaque alpha = 1f fallback for translucent overrides",
                        translucentFallback.copy(alpha = 1f),
                        resolveChromeSurfaceContainerColor(
                            pack = pack,
                            fallbackContainerColor = translucentFallback,
                            hasContainerColorOverride = true,
                            glassEnabled = false,
                        ),
                    )
                    assertEquals(
                        "${pack.key} FROSTED with Color.Transparent override must stay transparent",
                        Color.Transparent,
                        resolveChromeSurfaceContainerColor(
                            pack = pack,
                            fallbackContainerColor = Color.Transparent,
                            hasContainerColorOverride = true,
                            glassEnabled = false,
                        ),
                    )
                    assertFalse(decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(overrideColor.copy(alpha = 1f), decoratedGlassOff.containerColor)
                    assertEquals(4.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(6.dp, decoratedGlassOff.shadowElevation)
                }

                SurfaceTreatment.GLOSS -> {
                    assertEquals(
                        "${pack.key} GLOSS must preserve GLOSS decoration when glassEnabled=false",
                        ChromeSurfaceDecorationKind.GLOSS,
                        resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                    )
                    assertTrue(
                        "${pack.key} GLOSS must keep shader backdrop when glassEnabled=false",
                        chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false),
                    )
                    assertEquals(Color.Transparent, disabledStyle.containerColor)
                    assertEquals(Color.Transparent, disabledModal.surfaceColor)
                    assertTrue(decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(Color.Transparent, decoratedGlassOff.containerColor)
                    assertEquals(0.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(0.dp, decoratedGlassOff.shadowElevation)
                }

                SurfaceTreatment.AQUA_PORCELAIN -> {
                    assertEquals(
                        ChromeSurfaceDecorationKind.AQUA_PORCELAIN,
                        resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                    )
                    assertFalse(chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false))
                    assertEquals(resolved.panelSurface, disabledStyle.containerColor)
                    assertEquals(disabledModal.opaqueSurfaceRef, disabledModal.surfaceColor)
                    assertFalse(decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(overrideColor, decoratedGlassOff.containerColor)
                    assertEquals(4.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(6.dp, decoratedGlassOff.shadowElevation)
                }

                SurfaceTreatment.BEVEL -> {
                    assertEquals(
                        ChromeSurfaceDecorationKind.BEVEL,
                        resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                    )
                    assertFalse(chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false))
                    assertEquals(resolved.panelSurface, disabledStyle.containerColor)
                    assertEquals(disabledModal.opaqueSurfaceRef, disabledModal.surfaceColor)
                    assertFalse(decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(overrideColor, decoratedGlassOff.containerColor)
                    assertEquals(4.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(6.dp, decoratedGlassOff.shadowElevation)
                }

                SurfaceTreatment.STANDARD -> {
                    assertEquals(
                        ChromeSurfaceDecorationKind.STANDARD,
                        resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                    )
                    assertFalse(chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = false))
                    assertEquals(resolved.viewportOverlaySurface, disabledStyle.containerColor)
                    assertEquals(disabledModal.opaqueSurfaceRef, disabledModal.surfaceColor)
                    assertFalse(decoratedGlassOff.usesShaderBackdrop)
                    assertEquals(overrideColor, decoratedGlassOff.containerColor)
                    assertEquals(4.dp, decoratedGlassOff.tonalElevation)
                    assertEquals(6.dp, decoratedGlassOff.shadowElevation)
                }
            }
        }
    }

    @Test
    fun viewportOverlayTokensVerifyWcagChromeContrastForMetroAndPreserveNonFlatPacks() {
        val typo = Typography()
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, cs, extra)

                if (pack.look.card == CardStyle.FLAT) {
                    val expectedSurface = cs.surfaceContainerHigh.copy(alpha = 0.96f)
                    assertEquals("${palette.key}×${pack.key} viewportOverlaySurface", expectedSurface, resolved.viewportOverlaySurface)
                    val border = resolved.viewportOverlayBorder
                    assertNotNull("${palette.key}×${pack.key} viewportOverlayBorder must be non-null", border)
                    assertEquals("${palette.key}×${pack.key} viewportOverlayBorder width", 1.dp, border!!.width)
                    val borderColor = (border.brush as SolidColor).value
                    val vsVoid = ColorContrast.contrastRatio(borderColor, Color.Black)
                    val opaqueFill = resolved.viewportOverlaySurface.copy(alpha = 1f)
                    val vsFill = ColorContrast.contrastRatio(borderColor, opaqueFill)
                    assertTrue(
                        "${palette.key}×${pack.key} viewportOverlayBorder vs #000000 contrast ${"%.2f".format(vsVoid)}:1 < 3.0:1",
                        vsVoid >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "${palette.key}×${pack.key} viewportOverlayBorder vs fill contrast ${"%.2f".format(vsFill)}:1 < 3.0:1",
                        vsFill >= ColorContrast.WCAG_AA_CHROME,
                    )
                    // Non-world Metro tiles/cards remain borderless with zero elevation
                    assertNull("${palette.key}×${pack.key} cardBorder must remain null", resolved.cardBorder)
                    assertNull("${palette.key}×${pack.key} panelBorder must remain null", resolved.panelBorder)
                    assertEquals("${palette.key}×${pack.key} cardElevation must remain 0.dp", 0.dp, resolved.cardElevation)
                    assertEquals("${palette.key}×${pack.key} shadowPolicy must remain NONE", ShadowPolicy.NONE, resolved.shadowPolicy)

                    // panelChromeStyle consumes viewportOverlaySurface and viewportOverlayBorder
                    val style = panelChromeStyle(
                        pack = pack,
                        accentColor = cs.primary,
                        colorScheme = cs,
                        typography = typo,
                        extra = extra,
                        resolvedLook = resolved,
                    )
                    assertEquals("${palette.key}×${pack.key} panelChromeStyle containerColor", resolved.viewportOverlaySurface, style.containerColor)
                    assertEquals("${palette.key}×${pack.key} panelChromeStyle border", resolved.viewportOverlayBorder, style.border)
                } else {
                    assertEquals("${palette.key}×${pack.key} non-FLAT viewportOverlaySurface", resolved.panelSurface, resolved.viewportOverlaySurface)
                    assertEquals("${palette.key}×${pack.key} non-FLAT viewportOverlayBorder", resolved.panelBorder, resolved.viewportOverlayBorder)
                }
            }
        }
    }

    @Test
    fun compactDockPanelChromeUsesTightHeaderPaddingAndNeutralDividerWhileTerminalAndBrutalistRetainDefaults() {
        val palette = Palettes.ALL.first()
        val typo = Typography()

        val compactCs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
        val compactExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT)
        val compactResolved = LookResolver.resolve(LayoutPacks.COMPACT, compactCs, compactExtra)
        val compactStyle = panelChromeStyle(
            pack = LayoutPacks.COMPACT,
            accentColor = compactCs.primary,
            colorScheme = compactCs,
            typography = typo,
            extra = compactExtra,
            resolvedLook = compactResolved,
        )
        val compactVerticalHeaderPadding =
            compactStyle.headerPadding.calculateTopPadding() + compactStyle.headerPadding.calculateBottomPadding()
        assertTrue(
            "COMPACT_DOCK tool header vertical padding ($compactVerticalHeaderPadding) must be <= 10.dp",
            compactVerticalHeaderPadding <= 10.dp,
        )
        assertEquals("COMPACT_DOCK top header padding must be 4.dp", 4.dp, compactStyle.headerPadding.calculateTopPadding())
        assertEquals("COMPACT_DOCK bottom header padding must be 4.dp", 4.dp, compactStyle.headerPadding.calculateBottomPadding())
        assertNotEquals("COMPACT_DOCK dividerColor must not use colorScheme.primary", compactCs.primary, compactStyle.dividerColor)
        assertEquals("COMPACT_DOCK containerColor must use lifted panelSurface", compactResolved.panelSurface, compactStyle.containerColor)

        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.BRUTALIST)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals("${pack.key} top header padding must remain 8.dp", 8.dp, style.headerPadding.calculateTopPadding())
            assertEquals("${pack.key} bottom header padding must remain 6.dp", 6.dp, style.headerPadding.calculateBottomPadding())
        }
    }

    @Test
    fun orbitalHudContrastReferencesAndCanopySubtitleMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typo = Typography()
        val orbitalPack = LayoutPacks.ORBITAL
        val seenKeys = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            seenKeys += palette.key
            val cs = buildLinkpointColorScheme(palette, orbitalPack)
            val extra = buildLinkpointExtraColors(palette, orbitalPack)

            val (hudFg, hudRefBg) = hudSurfaceColors(
                pack = orbitalPack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals(
                "${palette.key} ORBITAL_HUD hudSurfaceColors must use surfaceContainerHigh",
                cs.surfaceContainerHigh,
                hudRefBg,
            )
            val hudRatio = ColorContrast.contrastRatio(hudFg, hudRefBg)
            assertTrue(
                "${palette.key} ORBITAL_HUD hudSurfaceColors contrast ${"%.2f".format(hudRatio)}:1 < 4.5:1",
                hudRatio >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )

            val modalTokens = modalChromeTokens(
                pack = orbitalPack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals(
                "${palette.key} ORBITAL_HUD modalChromeTokens must use surfaceContainerHigh",
                cs.surfaceContainerHigh,
                modalTokens.opaqueSurfaceRef,
            )

            val subtitleColor = resolveOrbitalCanopySubtitleColor(cs)
            val subtitleRatio = ColorContrast.contrastRatio(subtitleColor, cs.surfaceContainerHigh)
            assertTrue(
                "${palette.key} Orbital canopy subtitle contrast ${"%.2f".format(subtitleRatio)}:1 < 4.5:1",
                subtitleRatio >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
        }

        assertTrue("Expected metro_magenta in canonical palettes", "metro_magenta" in seenKeys)
        assertTrue("Expected bauhaus in canonical palettes", "bauhaus" in seenKeys)
    }

    @Test
    fun resolveThemedSurfaceStyleAppliesFourDpTileElevationForMacAquaAndZeroForShadowPolicyNone() {
        val palette = Palettes.byKey("aqua_pinstripe")
        val aquaPack = LayoutPacks.MAC_AQUA
        val cs = buildLinkpointColorScheme(palette, aquaPack)
        val extra = buildLinkpointExtraColors(palette, aquaPack)
        val aquaLook = LookResolver.resolve(aquaPack, cs, extra)

        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, aquaLook.surfaceTreatment)
        assertEquals(ShadowPolicy.ELEVATED, aquaLook.shadowPolicy)
        assertEquals(4.dp, aquaLook.cardTonalElevation)
        assertEquals(4.dp, aquaLook.cardShadowElevation)

        val tileStyle = resolveThemedSurfaceStyle(
            look = aquaLook,
            colorScheme = cs,
            role = ThemedSurfaceRole.TILE,
        )
        assertEquals("MAC_AQUA TILE tonalElevation must be 4.dp", 4.dp, tileStyle.tonalElevation)
        assertEquals("MAC_AQUA TILE shadowElevation must be 4.dp", 4.dp, tileStyle.shadowElevation)

        val flatAquaLook = aquaLook.copy(shadowPolicy = ShadowPolicy.NONE)
        val flatTileStyle = resolveThemedSurfaceStyle(
            look = flatAquaLook,
            colorScheme = cs,
            role = ThemedSurfaceRole.TILE,
        )
        assertEquals("ShadowPolicy.NONE TILE tonalElevation must be 0.dp", 0.dp, flatTileStyle.tonalElevation)
        assertEquals("ShadowPolicy.NONE TILE shadowElevation must be 0.dp", 0.dp, flatTileStyle.shadowElevation)
    }

    @Test
    fun resolveThemedSurfacePolicyDisablingSurfaceTreatmentPreservesCallerChromeAcrossTreatments() {
        val palette = Palettes.ALL.first()
        val packsToCheck = listOf(
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.WIN95,
        )

        for (pack in packsToCheck) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val callerBorder = BorderStroke(1.dp, cs.outlineVariant)

            for (glassEnabled in listOf(true, false)) {
                val callerColor = resolveChromeSurfaceContainerColor(
                    pack = pack,
                    fallbackContainerColor = look.panelSurface,
                    glassEnabled = glassEnabled,
                )
                val (_, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = glassEnabled,
                    role = ThemedSurfaceRole.PANEL,
                    containerColor = callerColor,
                    border = callerBorder,
                    useDefaultBorder = false,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    allowSurfaceTreatment = false,
                )
                assertFalse(
                    "${pack.key} (glass=$glassEnabled) must disable inner shader backdrop when allowSurfaceTreatment=false",
                    policy.useShaderBackdrop,
                )
                assertEquals(
                    "${pack.key} (glass=$glassEnabled) must preserve caller containerColor",
                    callerColor,
                    policy.surfaceColor,
                )
                assertEquals(
                    "${pack.key} (glass=$glassEnabled) must preserve caller border",
                    callerBorder,
                    policy.surfaceBorder,
                )
                val suppressElevation = look.shadowPolicy == ShadowPolicy.NONE || callerColor == Color.Transparent
                val expectedTonal = if (suppressElevation) 0.dp else 6.dp
                val expectedShadow = if (suppressElevation) 0.dp else 8.dp
                assertEquals(
                    "${pack.key} (glass=$glassEnabled) must preserve tonalElevation",
                    expectedTonal,
                    policy.tonalElevation,
                )
                assertEquals(
                    "${pack.key} (glass=$glassEnabled) must preserve shadowElevation",
                    expectedShadow,
                    policy.shadowElevation,
                )
            }
        }
    }

    @Test
    fun shouldUseCompactTwoRowPanelHeaderSplitsOnlyBelowCompactBreakpointWithActions() {
        assertTrue(shouldUseCompactTwoRowPanelHeader(maxWidth = 296.dp, hasHeaderActions = true))
        assertTrue(shouldUseCompactTwoRowPanelHeader(maxWidth = 320.dp, hasHeaderActions = true))
        assertTrue(shouldUseCompactTwoRowPanelHeader(maxWidth = 360.dp, hasHeaderActions = true))
        assertTrue(shouldUseCompactTwoRowPanelHeader(maxWidth = 379.dp, hasHeaderActions = true))
        assertFalse(shouldUseCompactTwoRowPanelHeader(maxWidth = 380.dp, hasHeaderActions = true))
        assertFalse(shouldUseCompactTwoRowPanelHeader(maxWidth = 412.dp, hasHeaderActions = true))
        assertFalse(shouldUseCompactTwoRowPanelHeader(maxWidth = 412.dp, hasHeaderActions = true, fontScale = 1.49f))
        assertTrue(shouldUseCompactTwoRowPanelHeader(maxWidth = 412.dp, hasHeaderActions = true, fontScale = 1.5f))
        assertTrue(shouldUseCompactTwoRowPanelHeader(maxWidth = 412.dp, hasHeaderActions = true, fontScale = 2.0f))
        assertTrue(shouldUseCompactTwoRowPanelHeader(maxWidth = 599.dp, hasHeaderActions = true, fontScale = 1.5f))
        assertFalse(shouldUseCompactTwoRowPanelHeader(maxWidth = 600.dp, hasHeaderActions = true, fontScale = 1.5f))
        assertFalse(shouldUseCompactTwoRowPanelHeader(maxWidth = 800.dp, hasHeaderActions = true, fontScale = 2.0f))
        assertFalse(shouldUseCompactTwoRowPanelHeader(maxWidth = 320.dp, hasHeaderActions = false))
        assertFalse(shouldUseCompactTwoRowPanelHeader(maxWidth = 412.dp, hasHeaderActions = false, fontScale = 2.0f))
    }

    @Test
    fun shouldUseCompactTwoRowPanelHeaderBudgetsMultiActionHeadersOn412DpPhones() {
        // Single action + close fits on one row on 380dp and 412dp phones at 1.0x font scale.
        assertFalse(
            shouldUseCompactTwoRowPanelHeader(
                maxWidth = 380.dp,
                hasHeaderActions = true,
                headerActionSlotCount = 1,
                hasCloseAction = true,
            ),
        )
        assertFalse(
            shouldUseCompactTwoRowPanelHeader(
                maxWidth = 412.dp,
                hasHeaderActions = true,
                headerActionSlotCount = 1,
                hasCloseAction = true,
            ),
        )
        // Multi-action headers like ScriptDebugConsoleSheet (2 reader toggles + clear + collapse + close)
        // must switch to two-row compact mode on 412dp phones so title and close button stay >= 48dp.
        assertTrue(
            shouldUseCompactTwoRowPanelHeader(
                maxWidth = 412.dp,
                hasHeaderActions = true,
                headerActionSlotCount = 4,
                hasCloseAction = true,
            ),
        )
        assertTrue(
            shouldUseCompactTwoRowPanelHeader(
                maxWidth = 412.dp,
                hasHeaderActions = true,
                headerActionSlotCount = 3,
                hasCloseAction = true,
            ),
        )
        // Wide tablet viewports retain single-row layout even with 4 header actions + close.
        assertFalse(
            shouldUseCompactTwoRowPanelHeader(
                maxWidth = 600.dp,
                hasHeaderActions = true,
                headerActionSlotCount = 4,
                hasCloseAction = true,
            ),
        )
    }

    @Test
    fun shouldStackTwoColumnFormRowStacksOnNarrowWidthsAndLargeFontScales() {
        assertTrue(shouldStackTwoColumnFormRow(maxWidth = 280.dp, fontScale = 1.0f))
        assertTrue(shouldStackTwoColumnFormRow(maxWidth = 299.dp, fontScale = 1.0f))
        assertFalse(shouldStackTwoColumnFormRow(maxWidth = 300.dp, fontScale = 1.0f))
        assertFalse(shouldStackTwoColumnFormRow(maxWidth = 412.dp, fontScale = 1.0f))
        assertFalse(shouldStackTwoColumnFormRow(maxWidth = 412.dp, fontScale = 1.49f))
        assertTrue(shouldStackTwoColumnFormRow(maxWidth = 320.dp, fontScale = 1.5f))
        assertTrue(shouldStackTwoColumnFormRow(maxWidth = 412.dp, fontScale = 2.0f))
    }

    @Test
    fun frostedHudSurfaceColorsMeetCompositeEnvelopeWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typo = Typography()
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects)

                val (fg, refBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )
                assertEquals("$tag hudSurfaceColors refBg must stay surfaceContainerHigh", cs.surfaceContainerHigh, refBg)

                val baseWithOverlay = if (look.paletteOverlayEnabled) {
                    applyLiquidGlassOverlayTint(
                        tint = refBg,
                        overlayColor = look.paletteOverlayColor,
                        overlayOpacity = look.paletteOverlayOpacity,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                    )
                } else {
                    refBg
                }
                val frostedHudTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = baseWithOverlay,
                    alpha = 0.82f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.95f,
                )
                val hudEnvelope = listOf(refBg) + ColorContrast.liquidGlassCompositeEnvelope(
                    tint = frostedHudTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.95f,
                )
                for (bg in hudEnvelope) {
                    val ratio = ColorContrast.contrastRatio(fg, bg)
                    assertTrue(
                        "$tag frosted HUD fg contrast ${"%.2f".format(ratio)}:1 < 4.5:1",
                        ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
                    )
                }

                // Opaque fallback when glassEnabled = false
                val (opaqueFg, opaqueRefBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = false,
                )
                assertTrue(
                    "$tag opaque HUD fg contrast must meet 4.5:1",
                    ColorContrast.contrastRatio(opaqueFg, opaqueRefBg) >= ColorContrast.WCAG_AA_TEXT - 0.01,
                )
            }
        }
    }

    @Test
    fun hudChipFrostedCornerRadiusMatchesResolvedChipGeometryForFrostedPacks() {
        assertEquals(
            "PSP_XMB must use its 8.dp chip corner radius for inactive frosted HUD chips",
            8.dp,
            hudChipFrostedCornerRadius(LayoutPacks.PSP_XMB),
        )
        assertEquals(
            "LIQUID_GLASS must preserve 999.dp pill radius for inactive frosted HUD chips",
            999.dp,
            hudChipFrostedCornerRadius(LayoutPacks.LIQUID_GLASS),
        )
        assertEquals(
            "BOTTOM_DOCK (POLISHED) must preserve 999.dp pill radius for inactive frosted HUD chips",
            999.dp,
            hudChipFrostedCornerRadius(LayoutPacks.POLISHED),
        )
        assertEquals(
            "ORBITAL must preserve 999.dp pill radius for inactive frosted HUD chips",
            999.dp,
            hudChipFrostedCornerRadius(LayoutPacks.ORBITAL),
        )
        assertEquals(
            "Non-pill SOFT frosted pack with small cornerSmall must clamp to 6.dp matching LookResolver.badgeShapeFor",
            6.dp,
            hudChipFrostedCornerRadius(LayoutPacks.PSP_XMB.copy(cornerSmall = 4.dp)),
        )
    }

    @Test
    fun resolveHudChipFrostedCornerRadiiHonorsCustomShapesAndFallsBackToPackDefault() {
        assertEquals(
            "RectangleShape must resolve to zero corner radii",
            SurfaceCornerRadii.Zero,
            resolveHudChipFrostedCornerRadii(LayoutPacks.LIQUID_GLASS, RectangleShape),
        )
        assertEquals(
            "Uniform RoundedCornerShape override must preserve exact corner radius",
            SurfaceCornerRadii.all(10.dp),
            resolveHudChipFrostedCornerRadii(LayoutPacks.LIQUID_GLASS, RoundedCornerShape(10.dp)),
        )
        assertEquals(
            "Asymmetric RoundedCornerShape override must preserve all four corner radii",
            SurfaceCornerRadii(
                topStart = 12.dp,
                topEnd = 6.dp,
                bottomEnd = 4.dp,
                bottomStart = 2.dp,
            ),
            resolveHudChipFrostedCornerRadii(
                LayoutPacks.ORBITAL,
                RoundedCornerShape(topStart = 12.dp, topEnd = 6.dp, bottomEnd = 4.dp, bottomStart = 2.dp),
            ),
        )
        assertEquals(
            "CircleShape pill override must resolve to capsule-sized radii",
            SurfaceCornerRadii.all(500.dp),
            resolveHudChipFrostedCornerRadii(LayoutPacks.LIQUID_GLASS, CircleShape),
        )
        val nonCornerShape = GenericShape { _, _ -> }
        assertEquals(
            "Non-corner custom shapes on pill frosted pack must fall back to hudChipFrostedCornerRadius",
            SurfaceCornerRadii.all(hudChipFrostedCornerRadius(LayoutPacks.LIQUID_GLASS)),
            resolveHudChipFrostedCornerRadii(LayoutPacks.LIQUID_GLASS, nonCornerShape),
        )
        assertEquals(
            "Non-corner custom shapes on PSP_XMB must fall back to hudChipFrostedCornerRadius",
            SurfaceCornerRadii.all(hudChipFrostedCornerRadius(LayoutPacks.PSP_XMB)),
            resolveHudChipFrostedCornerRadii(LayoutPacks.PSP_XMB, nonCornerShape),
        )
    }

    @Test
    fun resolveStargateCornerChamfersHonorsPerCornerRadiiRtlMirroringAndZeroFlatCorners() {
        val density = Density(2f)

        // Default null cornerRadii applies uniform chamferSize to all four corners in LTR and RTL
        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            val uniform = resolveStargateCornerChamfers(
                chamferSize = 7.dp,
                cornerRadii = null,
                layoutDirection = direction,
                widthPx = 200f,
                heightPx = 120f,
                density = density,
            )
            assertEquals(14f, uniform.topLeftPx, 0.001f)
            assertEquals(14f, uniform.topRightPx, 0.001f)
            assertEquals(14f, uniform.bottomLeftPx, 0.001f)
            assertEquals(14f, uniform.bottomRightPx, 0.001f)
        }

        // Docked bottom sheet (sheetTopShapeFor): top corners chamfered (8dp), bottom edges flat (0dp)
        val topSheetRadii = resolveSheetShaderCornerRadii(
            pack = LayoutPacks.STARGATE,
            shape = sheetTopShapeFor(LayoutPacks.STARGATE),
        )
        assertEquals(SurfaceCornerRadii(8.dp, 8.dp, 0.dp, 0.dp), topSheetRadii)
        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            val topOnly = resolveStargateCornerChamfers(
                chamferSize = 8.dp,
                cornerRadii = topSheetRadii,
                layoutDirection = direction,
                widthPx = 200f,
                heightPx = 120f,
                density = density,
            )
            assertEquals(16f, topOnly.topLeftPx, 0.001f)
            assertEquals(16f, topOnly.topRightPx, 0.001f)
            assertEquals(0f, topOnly.bottomLeftPx, 0.001f)
            assertEquals(0f, topOnly.bottomRightPx, 0.001f)
        }

        // Trailing side sheet (sheetLeadingEdgeShapeFor): start corners in LTR, mirrored to right corners in RTL
        val leadingEdgeRadii = resolveSheetShaderCornerRadii(
            pack = LayoutPacks.STARGATE,
            shape = sheetLeadingEdgeShapeFor(LayoutPacks.STARGATE),
        )
        assertEquals(SurfaceCornerRadii(8.dp, 0.dp, 0.dp, 8.dp), leadingEdgeRadii)

        val ltrSide = resolveStargateCornerChamfers(
            chamferSize = 8.dp,
            cornerRadii = leadingEdgeRadii,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(16f, ltrSide.topLeftPx, 0.001f)
        assertEquals(0f, ltrSide.topRightPx, 0.001f)
        assertEquals(16f, ltrSide.bottomLeftPx, 0.001f)
        assertEquals(0f, ltrSide.bottomRightPx, 0.001f)

        val rtlSide = resolveStargateCornerChamfers(
            chamferSize = 8.dp,
            cornerRadii = leadingEdgeRadii,
            layoutDirection = LayoutDirection.Rtl,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(0f, rtlSide.topLeftPx, 0.001f)
        assertEquals(16f, rtlSide.topRightPx, 0.001f)
        assertEquals(0f, rtlSide.bottomLeftPx, 0.001f)
        assertEquals(16f, rtlSide.bottomRightPx, 0.001f)

        // Zero radii and degenerate bounds produce zero chamfers
        val zeroRadii = resolveStargateCornerChamfers(
            chamferSize = 8.dp,
            cornerRadii = SurfaceCornerRadii.Zero,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(ResolvedStargateCornerChamfers(0f, 0f, 0f, 0f), zeroRadii)

        val degenerate = resolveStargateCornerChamfers(
            chamferSize = 8.dp,
            cornerRadii = null,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 0f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(ResolvedStargateCornerChamfers(0f, 0f, 0f, 0f), degenerate)
    }

    @Test
    fun resolveStargateChromeCornerRadiiForwardsExplicitRadiiAndConstructsTopBottomFallback() {
        val explicit = SurfaceCornerRadii(topStart = 8.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp)
        assertEquals(
            explicit,
            resolveStargateChromeCornerRadii(
                cornerRadii = explicit,
                cornerRadius = 12.dp,
                bottomCornerRadius = 4.dp,
            ),
        )
        assertEquals(
            SurfaceCornerRadii.topBottom(top = 10.dp, bottom = 0.dp),
            resolveStargateChromeCornerRadii(
                cornerRadii = null,
                cornerRadius = 10.dp,
                bottomCornerRadius = 0.dp,
            ),
        )
        assertEquals(
            SurfaceCornerRadii.topBottom(top = 6.dp, bottom = 6.dp),
            resolveStargateChromeCornerRadii(
                cornerRadii = null,
                cornerRadius = 6.dp,
                bottomCornerRadius = null,
            ),
        )
        assertEquals(
            SurfaceCornerRadii.topBottom(top = 8.dp, bottom = 0.dp),
            resolveStargateChromeCornerRadii(
                cornerRadii = null,
                cornerRadius = null,
                bottomCornerRadius = 0.dp,
            ),
        )
        assertEquals(
            SurfaceCornerRadii.topBottom(top = 8.dp, bottom = 8.dp),
            resolveStargateChromeCornerRadii(
                cornerRadii = null,
                cornerRadius = null,
                bottomCornerRadius = null,
            ),
        )
    }

    @Test
    fun resolveCyberpunkCornerCutsHonorsPerCornerRadiiRtlMirroringClampingAndZeroFlatCorners() {
        val density = Density(2f)

        // Default null cornerRadii applies canonical two-corner asymmetric cutSize (topEnd + bottomStart)
        // and mirrors automatically in RTL while keeping flat 0.dp corners omitted
        val defaultLtr = resolveCyberpunkCornerCuts(
            cutSize = 6.dp,
            cornerRadii = null,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(0f, defaultLtr.topLeftPx, 0.001f)
        assertEquals(12f, defaultLtr.topRightPx, 0.001f)
        assertEquals(12f, defaultLtr.bottomLeftPx, 0.001f)
        assertEquals(0f, defaultLtr.bottomRightPx, 0.001f)

        val defaultRtl = resolveCyberpunkCornerCuts(
            cutSize = 6.dp,
            cornerRadii = null,
            layoutDirection = LayoutDirection.Rtl,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(12f, defaultRtl.topLeftPx, 0.001f)
        assertEquals(0f, defaultRtl.topRightPx, 0.001f)
        assertEquals(0f, defaultRtl.bottomLeftPx, 0.001f)
        assertEquals(12f, defaultRtl.bottomRightPx, 0.001f)

        // Positive cuts are clamped to 20% of the shortest side on active cut corners
        val clamped = resolveCyberpunkCornerCuts(
            cutSize = 30.dp,
            cornerRadii = null,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 200f,
            heightPx = 100f,
            density = density,
        )
        assertEquals(0f, clamped.topLeftPx, 0.001f)
        assertEquals(20f, clamped.topRightPx, 0.001f)
        assertEquals(20f, clamped.bottomLeftPx, 0.001f)
        assertEquals(0f, clamped.bottomRightPx, 0.001f)

        // Docked bottom sheet (sheetTopShapeFor): asymmetric topEnd-only 8.dp cut, flat topStart and bottom 0.dp edges,
        // automatically mirrored between LTR (topRight) and RTL (topLeft)
        val topSheetRadii = resolveSheetShaderCornerRadii(
            pack = LayoutPacks.CYBERPUNK,
            shape = sheetTopShapeFor(LayoutPacks.CYBERPUNK),
        )
        assertEquals(0.dp, topSheetRadii.topStart)
        assertEquals(8.dp, topSheetRadii.topEnd)
        assertEquals(0.dp, topSheetRadii.bottomStart)
        assertEquals(0.dp, topSheetRadii.bottomEnd)

        val topOnlyLtr = resolveCyberpunkCornerCuts(
            cutSize = 8.dp,
            cornerRadii = topSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(0f, topOnlyLtr.topLeftPx, 0.001f)
        assertEquals(16f, topOnlyLtr.topRightPx, 0.001f)
        assertEquals(0f, topOnlyLtr.bottomLeftPx, 0.001f)
        assertEquals(0f, topOnlyLtr.bottomRightPx, 0.001f)

        val topOnlyRtl = resolveCyberpunkCornerCuts(
            cutSize = 8.dp,
            cornerRadii = topSheetRadii,
            layoutDirection = LayoutDirection.Rtl,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(16f, topOnlyRtl.topLeftPx, 0.001f)
        assertEquals(0f, topOnlyRtl.topRightPx, 0.001f)
        assertEquals(0f, topOnlyRtl.bottomLeftPx, 0.001f)
        assertEquals(0f, topOnlyRtl.bottomRightPx, 0.001f)

        // Cyberpunk trailing side sheet (sheetLeadingEdgeShapeFor): asymmetric bottomStart-only 8.dp cut,
        // bottomLeft in LTR and mirrored to bottomRight in RTL
        val cyberpunkSideRadii = resolveSheetShaderCornerRadii(
            pack = LayoutPacks.CYBERPUNK,
            shape = sheetLeadingEdgeShapeFor(LayoutPacks.CYBERPUNK),
        )
        assertEquals(
            SurfaceCornerRadii(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
            cyberpunkSideRadii,
        )
        val cyberpunkSideLtr = resolveCyberpunkCornerCuts(
            cutSize = 8.dp,
            cornerRadii = cyberpunkSideRadii,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(0f, cyberpunkSideLtr.topLeftPx, 0.001f)
        assertEquals(0f, cyberpunkSideLtr.topRightPx, 0.001f)
        assertEquals(16f, cyberpunkSideLtr.bottomLeftPx, 0.001f)
        assertEquals(0f, cyberpunkSideLtr.bottomRightPx, 0.001f)

        val cyberpunkSideRtl = resolveCyberpunkCornerCuts(
            cutSize = 8.dp,
            cornerRadii = cyberpunkSideRadii,
            layoutDirection = LayoutDirection.Rtl,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(0f, cyberpunkSideRtl.topLeftPx, 0.001f)
        assertEquals(0f, cyberpunkSideRtl.topRightPx, 0.001f)
        assertEquals(0f, cyberpunkSideRtl.bottomLeftPx, 0.001f)
        assertEquals(16f, cyberpunkSideRtl.bottomRightPx, 0.001f)

        // Trailing side sheet (sheetLeadingEdgeShapeFor): start corners in LTR, mirrored to right corners in RTL
        val leadingEdgeRadii = SurfaceCornerRadii(
            topStart = 8.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 6.dp,
        )
        val ltrSide = resolveCyberpunkCornerCuts(
            cutSize = 8.dp,
            cornerRadii = leadingEdgeRadii,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(16f, ltrSide.topLeftPx, 0.001f)
        assertEquals(0f, ltrSide.topRightPx, 0.001f)
        assertEquals(12f, ltrSide.bottomLeftPx, 0.001f)
        assertEquals(0f, ltrSide.bottomRightPx, 0.001f)

        val rtlSide = resolveCyberpunkCornerCuts(
            cutSize = 8.dp,
            cornerRadii = leadingEdgeRadii,
            layoutDirection = LayoutDirection.Rtl,
            widthPx = 200f,
            heightPx = 120f,
            density = density,
        )
        assertEquals(0f, rtlSide.topLeftPx, 0.001f)
        assertEquals(16f, rtlSide.topRightPx, 0.001f)
        assertEquals(0f, rtlSide.bottomLeftPx, 0.001f)
        assertEquals(12f, rtlSide.bottomRightPx, 0.001f)

        // Rectangular edge chrome (SurfaceCornerRadii.Zero), zero cutSize, and degenerate bounds omit all corners
        assertEquals(
            ResolvedCyberpunkCornerCuts(0f, 0f, 0f, 0f),
            resolveCyberpunkCornerCuts(
                cutSize = 8.dp,
                cornerRadii = SurfaceCornerRadii.Zero,
                layoutDirection = LayoutDirection.Ltr,
                widthPx = 200f,
                heightPx = 120f,
                density = density,
            ),
        )
        assertEquals(
            ResolvedCyberpunkCornerCuts(0f, 0f, 0f, 0f),
            resolveCyberpunkCornerCuts(
                cutSize = 0.dp,
                cornerRadii = null,
                layoutDirection = LayoutDirection.Ltr,
                widthPx = 200f,
                heightPx = 120f,
                density = density,
            ),
        )
        assertEquals(
            ResolvedCyberpunkCornerCuts(0f, 0f, 0f, 0f),
            resolveCyberpunkCornerCuts(
                cutSize = 8.dp,
                cornerRadii = null,
                layoutDirection = LayoutDirection.Ltr,
                widthPx = 0f,
                heightPx = 120f,
                density = density,
            ),
        )
    }

    @Test
    fun resolveCyberpunkChromeCornerRadiiAndSurfaceCutSizesAlignWithClippedShapes() {
        val explicit = SurfaceCornerRadii(topStart = 8.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp)
        assertEquals(
            explicit,
            resolveCyberpunkChromeCornerRadii(
                cornerRadii = explicit,
                cornerRadius = 12.dp,
                bottomCornerRadius = 4.dp,
            ),
        )
        assertEquals(
            SurfaceCornerRadii(topStart = 0.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            resolveCyberpunkChromeCornerRadii(
                cornerRadii = null,
                cornerRadius = null,
                bottomCornerRadius = 0.dp,
            ),
        )
        assertEquals(
            SurfaceCornerRadii.cyberpunkChamfer(6.dp),
            resolveCyberpunkChromeCornerRadii(
                cornerRadii = null,
                cornerRadius = 6.dp,
                bottomCornerRadius = null,
            ),
        )
        assertEquals(
            SurfaceCornerRadii.cyberpunkChamfer(8.dp),
            resolveCyberpunkChromeCornerRadii(
                cornerRadii = null,
                cornerRadius = null,
                bottomCornerRadius = null,
            ),
        )

        // Login card (8.dp Cyberpunk, 6.dp Stargate) and chat bar (4.dp) chamfer alignment
        assertEquals(8.dp, resolveLoginCardShellChamferSize(LayoutPacks.CYBERPUNK))
        assertEquals(6.dp, resolveLoginCardShellChamferSize(LayoutPacks.STARGATE))
        assertEquals(4.dp, LayoutPacks.CYBERPUNK.cornerSmall.coerceAtLeast(4.dp))

        // CutCornerShape corner extraction for Cyberpunk dropdowns
        assertEquals(6.dp, resolveThemedSurfaceUniformCornerRadius(CutCornerShape(6.dp)))
        assertEquals(
            SurfaceCornerRadii(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            resolveThemedSurfaceCornerRadii(
                CutCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            ),
        )
    }

    @Test
    fun resolveHudSurfaceBorderPolicySuppressesBorderOverrideForStargateAndPreservesOtherPacks() {
        val palette = Palettes.byKey("stargate_atlantis")
        val stargateCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val overrideBorder = BorderStroke(1.5.dp, stargateCs.tertiary)
        val styleBorder = BorderStroke(1.25.dp, stargateCs.primary)
        val fallbackBorder = BorderStroke(1.dp, stargateCs.outlineVariant)

        for (glassEnabled in listOf(true, false)) {
            for (hasContainerColorOverride in listOf(true, false)) {
                val policy = resolveHudSurfaceBorderPolicy(
                    pack = LayoutPacks.STARGATE,
                    styleBorder = styleBorder,
                    fallbackBorder = fallbackBorder,
                    borderOverride = overrideBorder,
                    hasContainerColorOverride = hasContainerColorOverride,
                    glassEnabled = glassEnabled,
                )
                assertNull(
                    "STARGATE_COMMAND HUD surface must suppress surfaceBorder even with borderOverride (glass=$glassEnabled, overrideBg=$hasContainerColorOverride)",
                    policy.surfaceBorder,
                )
                assertNull(policy.rimBorderColor)
            }
        }

        // Art Deco (RULE_RAIL) suppresses flat surfaceBorder and routes solid overrides into stepped rim tinting.
        val decoCs = buildLinkpointColorScheme(Palettes.byKey("deco"), LayoutPacks.RULE_RAIL)
        val decoOverride = BorderStroke(1.5.dp, decoCs.error)
        val decoGradientOverride = BorderStroke(2.dp, Brush.linearGradient(listOf(decoCs.primary, decoCs.error)))
        for (glassEnabled in listOf(true, false)) {
            for (hasContainerColorOverride in listOf(true, false)) {
                val solidPolicy = resolveHudSurfaceBorderPolicy(
                    pack = LayoutPacks.RULE_RAIL,
                    styleBorder = styleBorder,
                    fallbackBorder = fallbackBorder,
                    borderOverride = decoOverride,
                    hasContainerColorOverride = hasContainerColorOverride,
                    glassEnabled = glassEnabled,
                )
                assertNull(
                    "RULE_RAIL HUD surface must suppress flat surfaceBorder with solid borderOverride (glass=$glassEnabled, overrideBg=$hasContainerColorOverride)",
                    solidPolicy.surfaceBorder,
                )
                assertEquals(decoCs.error, solidPolicy.rimBorderColor)
                assertEquals(1.5.dp, solidPolicy.rimBorderWidth)

                val gradientPolicy = resolveHudSurfaceBorderPolicy(
                    pack = LayoutPacks.RULE_RAIL,
                    styleBorder = styleBorder,
                    fallbackBorder = fallbackBorder,
                    borderOverride = decoGradientOverride,
                    hasContainerColorOverride = hasContainerColorOverride,
                    glassEnabled = glassEnabled,
                )
                assertNull(
                    "RULE_RAIL HUD surface must suppress flat surfaceBorder even with non-solid brush override",
                    gradientPolicy.surfaceBorder,
                )
                assertNull(gradientPolicy.rimBorderColor)
                assertEquals(1.dp, gradientPolicy.rimBorderWidth)
            }
        }

        // Non-Stargate, non-Art-Deco packs must keep their existing borderOverride behavior
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.LCARS, LayoutPacks.FRUTIGER_AERO, LayoutPacks.DEFAULT)) {
            val policy = resolveHudSurfaceBorderPolicy(
                pack = pack,
                styleBorder = styleBorder,
                fallbackBorder = fallbackBorder,
                borderOverride = overrideBorder,
            )
            assertEquals(
                "${pack.key} must preserve explicit borderOverride on HUD surfaces",
                overrideBorder,
                policy.surfaceBorder,
            )
            assertNull(policy.rimBorderColor)
        }
    }

    @Test
    fun panelChromeStyleAndChromeElevationHonorCardStyleTonalSuppression() {
        val palette = Palettes.byKey("material_design")
        val typo = Typography()
        for (layout in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val style = panelChromeStyle(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertEquals(
                "${layout.key} suppressTonalElevation must match CardStyle.TONAL",
                layout.look.card == CardStyle.TONAL,
                style.suppressTonalElevation,
            )
        }

        val m3Cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Style = panelChromeStyle(
            pack = LayoutPacks.M3_EXPRESSIVE,
            accentColor = m3Cs.primary,
            colorScheme = m3Cs,
            typography = typo,
            extra = m3Extra,
        )
        assertTrue("M3_EXPRESSIVE must set suppressTonalElevation = true", m3Style.suppressTonalElevation)
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 8.dp),
            chromeElevationFor(
                shadowPolicy = m3Style.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = m3Style.flatOverlayChrome,
                suppressTonalElevation = m3Style.suppressTonalElevation,
            ),
        )
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 10.dp),
            chromeElevationFor(
                shadowPolicy = m3Style.shadowPolicy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = m3Style.flatOverlayChrome,
                suppressTonalElevation = m3Style.suppressTonalElevation,
            ),
        )
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 12.dp),
            chromeElevationFor(
                shadowPolicy = m3Style.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                flatOverlayChrome = m3Style.flatOverlayChrome,
                suppressTonalElevation = m3Style.suppressTonalElevation,
            ),
        )
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 0.dp),
            chromeElevationFor(
                shadowPolicy = m3Style.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = true,
                flatOverlayChrome = m3Style.flatOverlayChrome,
                suppressTonalElevation = m3Style.suppressTonalElevation,
            ),
        )

        for (pack in listOf(LayoutPacks.COMPACT, LayoutPacks.SKEUOMORPH, LayoutPacks.MAC_AQUA)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            assertFalse("${pack.key} must keep suppressTonalElevation = false", style.suppressTonalElevation)
            assertEquals(
                "${pack.key} panel/HUD elevation must preserve 6.dp tonal and 8.dp shadow",
                ChromeElevation(tonal = 6.dp, shadow = 8.dp),
                chromeElevationFor(
                    shadowPolicy = style.shadowPolicy,
                    elevatedShadow = 8.dp,
                    bevelShadow = 2.dp,
                    flatOverlayChrome = style.flatOverlayChrome,
                    suppressTonalElevation = style.suppressTonalElevation,
                ),
            )
        }
        val pipBoyCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val pipBoyExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
        val pipBoyStyle = panelChromeStyle(
            pack = LayoutPacks.PIP_BOY,
            accentColor = pipBoyCs.primary,
            colorScheme = pipBoyCs,
            typography = typo,
            extra = pipBoyExtra,
        )
        assertFalse("pipboy must keep suppressTonalElevation = false", pipBoyStyle.suppressTonalElevation)
        assertEquals(
            "pipboy uses ShadowPolicy.NONE so panel/HUD elevation must resolve flat 0.dp",
            ChromeElevation(tonal = 0.dp, shadow = 0.dp),
            chromeElevationFor(
                shadowPolicy = pipBoyStyle.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = pipBoyStyle.flatOverlayChrome,
                suppressTonalElevation = pipBoyStyle.suppressTonalElevation,
            ),
        )
    }
}
