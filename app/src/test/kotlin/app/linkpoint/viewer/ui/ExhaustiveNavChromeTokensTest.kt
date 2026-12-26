package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NearbyChatToastBorderPolicy
import app.linkpoint.viewer.theme.NearbyChatToastChromeStyle
import app.linkpoint.viewer.theme.NearbyChatToastSurfacePolicy
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.SoundRadarReticleStyle
import app.linkpoint.viewer.theme.WorldChatBarChromeStyle
import app.linkpoint.viewer.theme.WorldChatBarShadowPolicy
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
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

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            assertEquals(LookResolver.worldChatChromeFor(pack.navChrome), look.worldChatChrome)
            assertEquals(LookResolver.radarChromeProfileFor(pack.navChrome), look.radarChrome)
            assertEquals(LookResolver.radialHudStyleFor(pack.navChrome), look.radialHudStyle)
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
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.PIP_BOY))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.LEFT_RAIL))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.STARGATE_COMMAND))
        assertEquals(CornerRadius(2f, 2f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL))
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
            if (pack.navChrome == NavChrome.WINAMP_CLASSIC) {
                assertTrue(telemetry)
            } else {
                assertFalse("Expected portrait telemetry disabled for ${pack.navChrome}", telemetry)
            }
        }
    }
}
