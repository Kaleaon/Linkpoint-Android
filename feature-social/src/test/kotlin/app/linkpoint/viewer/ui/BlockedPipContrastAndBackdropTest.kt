package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.ColorVisionPalette
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.mapCartographicPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM WCAG 2.1 non-text contrast unit tests for [resolveBlockedRadarMarkerColor],
 * [resolveMiniMapPipColor] (blocked pips), [resolveMinimapRadarContrastColors], and
 * [resolveMinimapRadarChromeTokens] across all five Pip-Boy palettes, High Contrast mode,
 * and all [ColorVisionMode] values.
 */
class BlockedPipContrastAndBackdropTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val pipBoyPaletteKeys = listOf(
        "pipboy_green",
        "pipboy_amber",
        "pipboy_blue",
        "pipboy_white",
        "pipboy_manual",
    )

    private fun sampleBlockedPip(): MiniMapAvatarPip = MiniMapAvatarPip(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000b1"),
        name = "Blocked Resident",
        x = 128f,
        y = 128f,
        z = 30f,
        altitude = AltitudeRelation.ABOVE,
        relationship = MiniMapRelationshipKind.BLOCKED,
    )

    @Test
    fun blockedPipColorMeetsWcagContrastAcrossAllPipBoyPalettesAndColorVisionModes() {
        val blockedPip = sampleBlockedPip()
        val failures = mutableListOf<String>()

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val floor = ColorContrast.chromeFloor(highContrast)
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = cs, highContrast = highContrast)
                val haloColor = cs.background.copy(alpha = 1f)

                for (mode in ColorVisionMode.entries) {
                    val minimapRawBlocked = if (mode.isActive) cs.error else cs.outlineVariant
                    val minimapPipColor = resolveMiniMapPipColor(
                        pip = blockedPip,
                        friendColor = extra.ok,
                        blockedColor = minimapRawBlocked,
                        residentColor = cs.secondary,
                        haloColor = haloColor,
                        colorVisionMode = mode,
                        chromeFloor = floor,
                    )
                    val peopleRadarBlockedColor = resolveBlockedRadarMarkerColor(
                        blockedColor = cs.error,
                        haloColor = haloColor,
                        colorVisionMode = mode,
                        chromeFloor = floor,
                    )
                    val tag = "$paletteKey hc=$highContrast mode=${mode.name}"

                    assertEquals("$tag minimap blocked pip must be opaque", 1f, minimapPipColor.alpha, 0.0001f)
                    assertEquals("$tag people radar blocked marker must be opaque", 1f, peopleRadarBlockedColor.alpha, 0.0001f)

                    val minimapRatio = ColorContrast.contrastRatio(minimapPipColor, haloColor)
                    if (minimapRatio < floor) {
                        failures += "$tag minimap blocked pip contrast $minimapRatio < $floor"
                    }

                    val peopleRadarRatio = ColorContrast.contrastRatio(peopleRadarBlockedColor, haloColor)
                    if (peopleRadarRatio < floor) {
                        failures += "$tag people radar blocked marker contrast $peopleRadarRatio < $floor"
                    }

                    if (mode.isActive) {
                        assertEquals(
                            "$tag active color-vision mode must resolve identical blocked color on minimap and People Radar",
                            minimapPipColor,
                            peopleRadarBlockedColor,
                        )
                        val isLightBackdrop = ColorContrast.relativeLuminance(haloColor) > 0.35
                        val expectedAnchor = requireNotNull(ColorVisionPalette.errorAnchor(mode, isLight = isLightBackdrop))
                        val expectedClamped = ColorContrast.ensureMinContrast(expectedAnchor, haloColor, floor)
                        assertEquals(
                            "$tag must match contrast-clamped Okabe-Ito error anchor",
                            expectedClamped,
                            minimapPipColor,
                        )
                    }
                }
            }
        }

        assertTrue(
            "Blocked pip contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun minimapRadarContrastColorsEvaluateAgainstPipBoyScopeBackground() {
        val failures = mutableListOf<String>()

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val floor = ColorContrast.chromeFloor(highContrast)
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = cs, highContrast = highContrast)
                val mapPalette = extra.mapCartographicPalette(highContrast = highContrast)
                val bg = cs.background.copy(alpha = 1f)

                for (mode in ColorVisionMode.entries) {
                    val radar = resolveMinimapRadarContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        mapPalette = mapPalette,
                        highContrast = highContrast,
                        colorVisionMode = mode,
                        radarSurfaceColor = bg,
                    )
                    val tag = "$paletteKey hc=$highContrast mode=${mode.name}"

                    val checks = mutableListOf(
                        "fovConeOutlineColor" to radar.fovConeOutlineColor,
                        "waypointLineColor" to radar.waypointLineColor,
                        "trackingLineColor" to radar.trackingLineColor,
                    )
                    if (mode.isActive) {
                        checks += "shoutRingColor" to radar.shoutRingColor
                        checks += "chatRingColor" to radar.chatRingColor
                        checks += "whisperRingColor" to radar.whisperRingColor
                    }
                    for ((label, color) in checks) {
                        val ratio = ColorContrast.contrastRatio(color, bg)
                        if (ratio < floor) {
                            failures += "$tag $label vs cs.background: $ratio < $floor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Pip-Boy scope backdrop radar contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun minimapRadarChromeTokensAcceptExplicitPipBoyBackdropAndPreserveNonPipBoyDefault() {
        val palette = Palettes.byKey("pipboy_amber")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = true)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = cs, highContrast = true)

        val defaultPipBoyTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.PIP_BOY,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )
        val explicitPipBoyTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.PIP_BOY,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
            radarSurfaceColor = cs.background,
        )
        assertEquals(defaultPipBoyTokens, explicitPipBoyTokens)

        val darkPalette = Palettes.byKey("dark")
        val orbitalCs = buildLinkpointColorScheme(darkPalette, LayoutPacks.ORBITAL, highContrast = false)
        val orbitalExtra = buildLinkpointExtraColors(darkPalette, LayoutPacks.ORBITAL, scheme = orbitalCs, highContrast = false)
        val defaultOrbitalTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.ORBITAL_HUD,
            colorScheme = orbitalCs,
            extra = orbitalExtra,
        )
        val explicitSurfaceLowOrbitalTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.ORBITAL_HUD,
            colorScheme = orbitalCs,
            extra = orbitalExtra,
            radarSurfaceColor = orbitalCs.surfaceContainerLow,
        )
        assertEquals(defaultOrbitalTokens, explicitSurfaceLowOrbitalTokens)
    }

    @Test
    fun resolveBlockedRadarMarkerColorClampsLowContrastInputEvenWhenColorVisionIsOff() {
        val darkHalo = Color(0xFF0A0F0A)
        val nearInvisibleBlocked = Color(0xFF0E140E)
        val resolvedStandard = resolveBlockedRadarMarkerColor(
            blockedColor = nearInvisibleBlocked,
            haloColor = darkHalo,
            colorVisionMode = ColorVisionMode.OFF,
            chromeFloor = ColorContrast.WCAG_AA_CHROME,
        )
        val resolvedHighContrast = resolveBlockedRadarMarkerColor(
            blockedColor = nearInvisibleBlocked,
            haloColor = darkHalo,
            colorVisionMode = ColorVisionMode.OFF,
            chromeFloor = ColorContrast.WCAG_AA_TEXT,
        )
        assertTrue(
            "Standard mode must clamp low-contrast blocked color to >= 3.0:1",
            ColorContrast.contrastRatio(resolvedStandard, darkHalo) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "High Contrast mode must clamp low-contrast blocked color to >= 4.5:1",
            ColorContrast.contrastRatio(resolvedHighContrast, darkHalo) >= ColorContrast.WCAG_AA_TEXT,
        )
    }
}
