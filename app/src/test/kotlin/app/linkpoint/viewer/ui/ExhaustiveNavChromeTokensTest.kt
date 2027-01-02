package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NearbyChatToastBorderPolicy
import app.linkpoint.viewer.theme.NearbyChatToastChromeStyle
import app.linkpoint.viewer.theme.NearbyChatToastSurfacePolicy
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadarCrosshairStyle
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.RadarRingStyle
import app.linkpoint.viewer.theme.RadialHudCenterReticleStyle
import app.linkpoint.viewer.theme.RadialHudPerimeterStyle
import app.linkpoint.viewer.theme.RadialHudSliceFocusRingPolicy
import app.linkpoint.viewer.theme.SoundRadarReticleStyle
import app.linkpoint.viewer.theme.WorldChatBarChromeStyle
import app.linkpoint.viewer.theme.WorldChatBarShadowPolicy
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExhaustiveNavChromeTokensTest {

    @Test
    fun worldChatChromeTokensMatchAll21PacksWithBevelAndGlassParity() {
        val win95 = LookResolver.worldChatChromeFor(NavChrome.WIN95_CLASSIC)
        val winamp = LookResolver.worldChatChromeFor(NavChrome.WINAMP_CLASSIC)
        assertEquals(WorldChatBarChromeStyle.BEVEL_3D, win95.barChromeStyle)
        assertEquals(WorldChatBarChromeStyle.BEVEL_3D, winamp.barChromeStyle)
        assertEquals(NearbyChatToastChromeStyle.BEVEL_3D, win95.toastChromeStyle)
        assertEquals(NearbyChatToastChromeStyle.BEVEL_3D, winamp.toastChromeStyle)

        val aero = LookResolver.worldChatChromeFor(NavChrome.FRUTIGER_AERO)
        assertEquals(WorldChatBarChromeStyle.FRUTIGER_AERO_GLOSS, aero.barChromeStyle)
        assertEquals(NearbyChatToastChromeStyle.FRUTIGER_AERO_GLOSS, aero.toastChromeStyle)

        val psp = LookResolver.worldChatChromeFor(NavChrome.PSP_XMB)
        assertEquals(WorldChatBarChromeStyle.PSP_XMB_FROSTED, psp.barChromeStyle)
        assertEquals(NearbyChatToastChromeStyle.PSP_XMB_FROSTED, psp.toastChromeStyle)

        val aqua = LookResolver.worldChatChromeFor(NavChrome.MAC_AQUA)
        assertEquals(WorldChatBarChromeStyle.STANDARD, aqua.barChromeStyle)
        assertEquals(WorldChatBarShadowPolicy.DEFAULT, aqua.barShadowPolicy)
        assertEquals(NearbyChatToastChromeStyle.MAC_AQUA_GEL, aqua.toastChromeStyle)

        val cyberpunk = LookResolver.worldChatChromeFor(NavChrome.CYBERPUNK)
        assertEquals(NearbyChatToastSurfacePolicy.CYBERPUNK_HIGH_OPACITY, cyberpunk.toastSurfacePolicy)
        assertEquals(NearbyChatToastBorderPolicy.CYBERPUNK_CONTRAST_CLAMPED, cyberpunk.toastBorderPolicy)

        val terminal = LookResolver.worldChatChromeFor(NavChrome.BOTTOM_TERMINAL)
        assertEquals(NearbyChatToastSurfacePolicy.HUD_OVERLAY_ALPHA, terminal.toastSurfacePolicy)
        assertEquals(NearbyChatToastBorderPolicy.WIREFRAME_HUD, terminal.toastBorderPolicy)

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            assertEquals(LookResolver.worldChatChromeFor(pack.navChrome), look.worldChatChrome)
            assertEquals(LookResolver.radarChromeProfileFor(pack.navChrome), look.radarChrome)
            assertEquals(LookResolver.radialHudChromeProfileFor(pack.navChrome), look.radialHudChrome)
        }
    }

    @Test
    fun radialHudChromeProfileCoversAll21PacksWithSharpFocusRingStargateExceptionAndReticleParity() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(21, NavChrome.entries.size)

        val expectedSharpFocusRingPacks = setOf(
            NavChrome.WIN95_CLASSIC,
            NavChrome.SWISS_GRID,
            NavChrome.TOP_PIVOT,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.PIP_BOY,
            NavChrome.CYBERPUNK,
            NavChrome.LEFT_RAIL,
            NavChrome.BRUTALIST,
        )
        val expectedPerimeterStyles = mapOf(
            NavChrome.CYBERPUNK to RadialHudPerimeterStyle.CYBERPUNK_OCTAGON,
            NavChrome.PIP_BOY to RadialHudPerimeterStyle.PIP_BOY_SCOPE,
            NavChrome.STARGATE_COMMAND to RadialHudPerimeterStyle.STARGATE_CHEVRONS,
            NavChrome.LEFT_RAIL to RadialHudPerimeterStyle.ART_DECO_STEPPED,
            NavChrome.FRUTIGER_AERO to RadialHudPerimeterStyle.FRUTIGER_AERO_RIM,
            NavChrome.MAC_AQUA to RadialHudPerimeterStyle.MAC_AQUA_PORCELAIN,
        )

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val profile = LookResolver.radialHudChromeProfileFor(pack.navChrome)

            assertEquals("ResolvedLook.radialHudChrome must match LookResolver for ${pack.key}", profile, look.radialHudChrome)
            assertEquals(
                "Only CYBERPUNK may enable useOctagonGeometry (${pack.key})",
                pack.navChrome == NavChrome.CYBERPUNK,
                profile.useOctagonGeometry,
            )
            assertEquals(
                "Only STARGATE_COMMAND may enable tightSliceLabelTracking (${pack.key})",
                pack.navChrome == NavChrome.STARGATE_COMMAND,
                profile.tightSliceLabelTracking,
            )
            assertEquals(
                "Unexpected perimeterStyle for ${pack.key}",
                expectedPerimeterStyles[pack.navChrome] ?: RadialHudPerimeterStyle.STANDARD,
                profile.perimeterStyle,
            )

            if (pack.navChrome in expectedSharpFocusRingPacks) {
                assertEquals(CornerProfile.SHARP, pack.cornerProfile)
                assertEquals(
                    "Sharp pack ${pack.key} must use BUTTON_SHAPE focus ring policy",
                    RadialHudSliceFocusRingPolicy.BUTTON_SHAPE,
                    profile.sliceFocusRingPolicy,
                )
                assertEquals(
                    "Sharp pack ${pack.key} must resolve look.buttonShape for slice focus ring",
                    look.buttonShape,
                    resolveRadialPieSliceFocusRingShape(look),
                )
                assertFalse(
                    "Sharp pack ${pack.key} must not fall back to CircleShape focus ring",
                    resolveRadialPieSliceFocusRingShape(look) == CircleShape,
                )
            } else {
                assertEquals(
                    "${pack.key} must use CIRCLE focus ring policy",
                    RadialHudSliceFocusRingPolicy.CIRCLE,
                    profile.sliceFocusRingPolicy,
                )
                assertEquals(
                    "${pack.key} must retain CircleShape slice focus ring",
                    CircleShape,
                    resolveRadialPieSliceFocusRingShape(look),
                )
            }

            val expectedReticleStyle = when (pack.navChrome) {
                NavChrome.CYBERPUNK -> RadialHudCenterReticleStyle.CYBERPUNK_OCTAGON

                NavChrome.PIP_BOY -> RadialHudCenterReticleStyle.PIP_BOY_CROSSHAIR

                NavChrome.STARGATE_COMMAND -> RadialHudCenterReticleStyle.STARGATE_TACTICAL

                NavChrome.LEFT_RAIL -> RadialHudCenterReticleStyle.ART_DECO_DIAMOND

                NavChrome.BOTTOM_TERMINAL -> RadialHudCenterReticleStyle.TERMINAL_CROSSHAIR

                else -> if (pack.cornerProfile == CornerProfile.SHARP) {
                    RadialHudCenterReticleStyle.SHARP_BUTTON_BORDER
                } else {
                    RadialHudCenterReticleStyle.CIRCLE
                }
            }
            assertEquals(
                "Unexpected centerReticleStyle for ${pack.key}",
                expectedReticleStyle,
                profile.centerReticleStyle,
            )
        }
    }

    @Test
    fun radarChromeProfileGivesWin95AndWinampExplicitRetroBevelRing() {
        assertEquals(
            RadarPerimeterStyle.RETRO_BEVEL_RING,
            LookResolver.radarChromeProfileFor(NavChrome.WIN95_CLASSIC).perimeterStyle,
        )
        assertEquals(
            RadarPerimeterStyle.RETRO_BEVEL_RING,
            LookResolver.radarChromeProfileFor(NavChrome.WINAMP_CLASSIC).perimeterStyle,
        )
        assertEquals(
            SoundRadarReticleStyle.FRUTIGER_AERO_ORB,
            LookResolver.radarChromeProfileFor(NavChrome.FRUTIGER_AERO).soundRadarReticleStyle,
        )
        val stargateProfile = LookResolver.radarChromeProfileFor(NavChrome.STARGATE_COMMAND)
        assertEquals(RadarPerimeterStyle.STARGATE_CHEVRONS, stargateProfile.perimeterStyle)
        assertEquals(RadarCrosshairStyle.STARGATE_RETICLE, stargateProfile.crosshairStyle)
        assertEquals(RadarRingStyle.STARGATE_TACTICAL, stargateProfile.ringStyle)
        for (chrome in NavChrome.entries) {
            val profile = LookResolver.radarChromeProfileFor(chrome)
            assertTrue("Expected positive heading cone alpha for $chrome", profile.headingConeAlpha > 0f)
            assertEquals(profile.headingConeAlpha, radarHeadingConeAlpha(chrome, crtEnabled = false), 0.0001f)
            assertEquals(profile.headingConeCrtAlpha, radarHeadingConeAlpha(chrome, crtEnabled = true), 0.0001f)
        }
    }

    @Test
    fun sharpPacksReceiveSharpBadgesInMoreScreensAndZeroCornerRadiusInAppearancePicker() {
        val sharpBadgePacks = setOf(
            NavChrome.BRUTALIST,
            NavChrome.SWISS_GRID,
            NavChrome.CYBERPUNK,
            NavChrome.TOP_PIVOT,
            NavChrome.WIN95_CLASSIC,
            NavChrome.WINAMP_CLASSIC,
        )
        val sampleShapes = LayoutPacks.shapesFor(LayoutPacks.POLISHED)
        for (chrome in sharpBadgePacks) {
            assertEquals(
                "Expected RectangleShape badge for sharp pack $chrome",
                RectangleShape,
                resolveMoreQuickTileIconBadgeShape(chrome, sampleShapes),
            )
            assertEquals(
                "Expected CornerRadius(0f, 0f) preview for sharp pack $chrome",
                CornerRadius(0f, 0f),
                wireframeOuterCornerRadius(chrome),
            )
        }
        val terminalShapes = LayoutPacks.shapesFor(LayoutPacks.TERMINAL)
        assertEquals(RoundedCornerShape(4.dp), terminalShapes.small)
        assertEquals(
            terminalShapes.small,
            resolveMoreQuickTileIconBadgeShape(NavChrome.BOTTOM_TERMINAL, terminalShapes),
        )
        assertEquals(CornerRadius(2f, 2f), wireframeOuterCornerRadius(NavChrome.BOTTOM_TERMINAL))
        assertEquals(CornerRadius(2f, 2f), wireframeOuterCornerRadius(NavChrome.BOTTOM_TERMINAL, density = 1f))
        assertEquals(CornerRadius(6f, 6f), wireframeOuterCornerRadius(NavChrome.BOTTOM_TERMINAL, density = 3f))
        assertEquals(CornerRadius(8f, 8f), wireframeOuterCornerRadius(NavChrome.BOTTOM_TERMINAL, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.BOTTOM_TERMINAL, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.BOTTOM_TERMINAL, density = -2f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.PIP_BOY))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.LEFT_RAIL))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.STARGATE_COMMAND))
        assertEquals(CornerRadius(2f, 2f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL))
        assertEquals(CornerRadius(2f, 2f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL, density = 1f))
        assertEquals(CornerRadius(6f, 6f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL, density = 3f))
        assertEquals(CornerRadius(8f, 8f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL, density = -2f))
    }

    @Test
    fun themeAndShellHelpersCoverAll21NavChromeEntriesConsistently() {
        val palette = Palettes.ALL.first()
        val portraitPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 411.dp,
            keypadActive = false,
        )
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val loginBorder = resolveLoginCardShellBorder(pack, look)
            if (pack.navChrome in setOf(NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC, NavChrome.STARGATE_COMMAND)) {
                assertNull("Expected null login card shell border for ${pack.navChrome}", loginBorder)
            } else {
                assertEquals(look.cardBorder, loginBorder)
            }
            val cueThickness = LookResolver.hudChipActiveCueThicknessFor(pack.navChrome)
            assertTrue("Expected positive HUD chip active cue thickness for ${pack.navChrome}", cueThickness > 0.dp)
            val telemetry = shouldCollectShellTelemetry(pack.navChrome, portraitPolicy)
            if (pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.CYBERPUNK) {
                assertTrue("Expected portrait telemetry enabled for ${pack.navChrome}", telemetry)
            } else {
                assertFalse("Expected portrait telemetry disabled for ${pack.navChrome}", telemetry)
            }
        }
    }

    @Test
    fun terminalToastPoliciesAndMapTileBadgeBordersRespectWireframeAndHighContrast() {
        val palette = Palettes.ALL.first()
        val terminalPack = LayoutPacks.TERMINAL
        val terminalCs = buildLinkpointColorScheme(palette, terminalPack)
        val terminalExtra = buildLinkpointExtraColors(palette, terminalPack)
        val terminalStandard = LookResolver.resolve(terminalPack, terminalCs, terminalExtra, highContrast = false)
        val terminalHighContrast = LookResolver.resolve(terminalPack, terminalCs, terminalExtra, highContrast = true)

        for (age in 0..2) {
            assertEquals(
                "Terminal standard toast alpha must match hudOverlaySurfaceAlpha (0.95f) for age=$age",
                0.95f,
                resolveNearbyChatToastSurfaceAlpha(terminalPack, terminalStandard, ageFromNewest = age),
                0.0001f,
            )
            assertEquals(
                "Terminal High Contrast toast alpha must be 1.0f for age=$age",
                1.0f,
                resolveNearbyChatToastSurfaceAlpha(terminalPack, terminalHighContrast, ageFromNewest = age),
                0.0001f,
            )
        }

        for (fadingBorderAlpha in listOf(0.55f, 0.45f, 0.35f)) {
            val stdBorder = requireNotNull(
                resolveNearbyChatToastBorder(
                    pack = terminalPack,
                    look = terminalStandard,
                    borderAlpha = fadingBorderAlpha,
                ),
            ) { "Terminal standard toast must have a wireframe border" }
            assertEquals(1.dp, stdBorder.width)
            assertEquals(1.0f, (stdBorder.brush as SolidColor).value.alpha, 0.0001f)

            val hcBorder = requireNotNull(
                resolveNearbyChatToastBorder(
                    pack = terminalPack,
                    look = terminalHighContrast,
                    borderAlpha = fadingBorderAlpha,
                ),
            ) { "Terminal High Contrast toast must have a wireframe border" }
            assertEquals(2.dp, hcBorder.width)
            assertEquals(1.0f, (hcBorder.brush as SolidColor).value.alpha, 0.0001f)
        }

        val stdStatusPillBorder = resolveWorldMapTileStatusPillBorder(terminalCs.primary, terminalStandard)
        assertEquals(1.dp, stdStatusPillBorder.width)
        assertEquals(1.0f, stdStatusPillBorder.color.alpha, 0.0001f)

        val hcStatusPillBorder = resolveWorldMapTileStatusPillBorder(terminalCs.primary, terminalHighContrast)
        assertEquals(2.dp, hcStatusPillBorder.width)
        assertEquals(1.0f, hcStatusPillBorder.color.alpha, 0.0001f)

        val (_, stdBadgePolicy) = resolveThemedSurfacePolicy(
            look = terminalStandard,
            colorScheme = terminalCs,
            glassEnabled = false,
            role = ThemedSurfaceRole.BADGE,
            shape = terminalStandard.chipShape,
            containerColor = terminalCs.surface.copy(alpha = terminalStandard.hudOverlaySurfaceAlpha),
        )
        val stdBadgeBorder = requireNotNull(stdBadgePolicy.surfaceBorder) {
            "Terminal BADGE ThemedSurface must have a wireframe border"
        }
        assertEquals(1.dp, stdBadgeBorder.width)

        val (_, hcBadgePolicy) = resolveThemedSurfacePolicy(
            look = terminalHighContrast,
            colorScheme = terminalCs,
            glassEnabled = false,
            role = ThemedSurfaceRole.BADGE,
            shape = terminalHighContrast.chipShape,
            containerColor = terminalCs.surface.copy(alpha = terminalHighContrast.hudOverlaySurfaceAlpha),
        )
        val hcBadgeBorder = requireNotNull(hcBadgePolicy.surfaceBorder) {
            "Terminal High Contrast BADGE ThemedSurface must have a 2dp border"
        }
        assertEquals(2.dp, hcBadgeBorder.width)

        // Non-Terminal pack preserves standard fading toast behavior and 0.5f status pill border alpha in standard mode.
        val polishedPack = LayoutPacks.POLISHED
        val polishedCs = buildLinkpointColorScheme(palette, polishedPack)
        val polishedExtra = buildLinkpointExtraColors(palette, polishedPack)
        val polishedStandard = LookResolver.resolve(polishedPack, polishedCs, polishedExtra, highContrast = false)
        val polishedHighContrast = LookResolver.resolve(polishedPack, polishedCs, polishedExtra, highContrast = true)

        assertEquals(0.88f, resolveNearbyChatToastSurfaceAlpha(polishedPack, polishedStandard, ageFromNewest = 0), 0.0001f)
        assertEquals(0.72f, resolveNearbyChatToastSurfaceAlpha(polishedPack, polishedStandard, ageFromNewest = 2), 0.0001f)
        val polishedToastBorder = requireNotNull(
            resolveNearbyChatToastBorder(polishedPack, polishedStandard, borderAlpha = 0.35f),
        )
        assertEquals(0.35f, (polishedToastBorder.brush as SolidColor).value.alpha, 0.0001f)

        val polishedStatusPillBorder = resolveWorldMapTileStatusPillBorder(polishedCs.primary, polishedStandard)
        assertEquals(polishedStandard.controlBorderWidth, polishedStatusPillBorder.width)
        assertEquals(0.5f, polishedStatusPillBorder.color.alpha, 0.0001f)

        val polishedHcStatusPillBorder = resolveWorldMapTileStatusPillBorder(polishedCs.primary, polishedHighContrast)
        assertEquals(2.dp, polishedHcStatusPillBorder.width)
        assertEquals(1.0f, polishedHcStatusPillBorder.color.alpha, 0.0001f)
    }
}
