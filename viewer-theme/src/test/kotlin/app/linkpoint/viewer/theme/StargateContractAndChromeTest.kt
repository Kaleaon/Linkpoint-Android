package app.linkpoint.viewer.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StargateContractAndChromeTest {

    @Test
    fun stargateLayoutUsesGeneratedDesktopAdaptationAndTelemetryTokens() {
        val stargate = LayoutPacks.STARGATE
        assertEquals(CanonicalLayoutPacks.STARGATE, stargate)
        assertEquals(NavChrome.STARGATE_COMMAND, stargate.navChrome)

        // Generated per-layout desktopAdaptation (no manual override in LayoutPacks)
        val wc = stargate.desktopAdaptation.windowChrome
        assertEquals(26.dp, wc.titleBarHeight)
        assertEquals(DesktopHeaderStyle.STANDARD, wc.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, wc.cornerStyle)
        assertEquals(6.dp, wc.panelRadius)
        assertEquals(4.dp, wc.controlRadius)
        assertEquals(1.dp, wc.borderWidth)
        assertEquals(6.dp, stargate.desktopAdaptation.menuBar.dropdownRadius)
        assertEquals(4.dp, stargate.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(6.dp, stargate.desktopAdaptation.cameraHud.panelRadius)
        assertEquals(4.dp, stargate.desktopAdaptation.cameraHud.buttonRadius)

        // Generated StargateTelemetryTokens completeness
        val telemetry = CanonicalLayoutPacks.STARGATE_TELEMETRY
        assertEquals(telemetry, stargate.stargateTelemetry)
        assertEquals(7, telemetry.chevronCount)
        assertEquals(140.dp, telemetry.narrowWidthThreshold)
        assertEquals(6.dp, telemetry.fullPreferredGap)
        assertEquals(2f, telemetry.narrowMinGapDp, 0.0001f)
        assertEquals(3f, telemetry.narrowMaxGapDp, 0.0001f)
        assertEquals(0.22f, telemetry.tipMaxWidthRatio, 0.0001f)
        assertEquals(0.4f, telemetry.tipMaxHeightRatio, 0.0001f)
        assertEquals(4.dp, telemetry.maxTip)
        assertEquals(7.dp, telemetry.tacticalFrameChamfer)
        assertEquals(1.5.dp, telemetry.tacticalFrameStrokeWidth)
        assertEquals(1.4f, telemetry.bracketArmRatio, 0.0001f)
        assertEquals(0.35f, telemetry.bracketMaxArmRatio, 0.0001f)
        assertEquals(64.dp, telemetry.notchMinSurfaceWidth)
        assertEquals(20.dp, telemetry.notchMinSurfaceHeight)
        assertEquals(8.dp, telemetry.notchWidth)
        assertEquals(2.5.dp, telemetry.notchHeight)
        assertEquals(4.dp, telemetry.notchGap)
        assertEquals(2.dp, telemetry.notchTip)
        assertEquals(3, telemetry.notchCount)
        assertEquals(0.72f, telemetry.notchSideAlpha, 0.0001f)
        assertEquals(480.dp, telemetry.compactInlineMinWidth)
        assertEquals(600.dp, telemetry.compactInlineWideWidth)
        assertEquals(112.dp, telemetry.compactInlineStripWideWidth)
        assertEquals(92.dp, telemetry.compactInlineStripCompactWidth)
        assertEquals(10.dp, telemetry.compactInlineStripHeight)
        assertEquals(6.dp, telemetry.compactHairlineStripHeight)
        assertEquals(10.dp, telemetry.fullStripHeight)
        assertEquals(960.dp, telemetry.desktopMenuReadoutBreakpoint)
        assertEquals(700.dp, telemetry.desktopMenuMediumBreakpoint)
        assertEquals(560.dp, telemetry.desktopMenuStripMinBreakpoint)
        assertEquals(96.dp, telemetry.desktopMenuStripWideWidth)
        assertEquals(76.dp, telemetry.desktopMenuStripMediumWidth)
        assertEquals(64.dp, telemetry.desktopMenuStripCompactWidth)
        assertEquals(224.dp, telemetry.desktopMenuReadoutMaxWidth)

        // Non-Stargate layouts must not carry Stargate telemetry tokens
        for (pack in CanonicalLayoutPacks.ALL) {
            if (pack.key == "stargate") {
                assertNotNull(pack.stargateTelemetry)
            } else {
                assertNull("Non-Stargate pack ${pack.key} should not define stargateTelemetry", pack.stargateTelemetry)
            }
        }
    }

    @Test
    fun stargatePalettesExportSharpStandardWindowChrome() {
        val stargatePaletteKeys = listOf("stargate_sg1", "stargate_atlantis", "stargate_destiny")
        val byKey = CanonicalPalettes.ALL.associateBy { it.key }
        for (key in stargatePaletteKeys) {
            val palette = requireNotNull(byKey[key]) { "Missing canonical palette '$key'" }
            val wc = palette.desktopAdaptation.windowChrome
            assertEquals("Palette '$key' must use STANDARD headerStyle", DesktopHeaderStyle.STANDARD, wc.headerStyle)
            assertEquals("Palette '$key' must use SHARP cornerStyle", DesktopCornerStyle.SHARP, wc.cornerStyle)
            assertEquals("Palette '$key' panelRadius", 6.dp, wc.panelRadius)
            assertEquals("Palette '$key' controlRadius", 4.dp, wc.controlRadius)
            assertEquals("Palette '$key' borderWidth", 1.dp, wc.borderWidth)
        }
    }

    @Test
    fun stargateFloaterChromeNeverResolvesToGlassEvenWithGlassDesktopAdaptation() {
        val glassDesktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation.copy(
            windowChrome = LayoutPacks.STARGATE.desktopAdaptation.windowChrome.copy(
                headerStyle = DesktopHeaderStyle.GLASS,
                cornerStyle = DesktopCornerStyle.ROUNDED,
            ),
        )
        val byKey = CanonicalPalettes.ALL.associateBy { it.key }
        val stargatePalettes = listOf("stargate_sg1", "stargate_atlantis", "stargate_destiny")
            .map { key -> requireNotNull(byKey[key]) { "Missing palette $key" } }

        for (palette in stargatePalettes) {
            val scheme = darkColorScheme(
                primary = palette.primary,
                onPrimary = palette.onPrimary,
                primaryContainer = palette.primaryContainer,
                onPrimaryContainer = palette.onPrimaryContainer,
                secondary = palette.secondary,
                onSecondary = palette.onSecondary,
                background = palette.bg,
                onBackground = palette.ink,
                surface = palette.surface,
                onSurface = palette.ink,
                surfaceVariant = palette.surfaceVariant,
                onSurfaceVariant = palette.inkSecondary,
                outline = palette.outlineVariant,
                outlineVariant = palette.outlineVariant,
                surfaceContainerLowest = palette.surfaceContainerLowest,
                surfaceContainerLow = palette.surfaceContainerLow,
                surfaceContainer = palette.surfaceContainer,
                surfaceContainerHigh = palette.surfaceContainerHigh,
                surfaceContainerHighest = palette.surfaceContainerHighest,
            )

            for (isActive in listOf(true, false)) {
                val resolvedWithGlassInput = resolveFloaterChromeInternal(
                    layout = LayoutPacks.STARGATE,
                    colorScheme = scheme,
                    isActive = isActive,
                    isShaded = false,
                    desktopAdaptation = glassDesktopAdaptation,
                )
                assertFalse(
                    "STARGATE floater must never resolve isGlassChrome=true (palette=${palette.key}, active=$isActive)",
                    resolvedWithGlassInput.isGlassChrome,
                )
                assertTrue(
                    "STARGATE floater must resolve isStargateTacticalFrame=true",
                    resolvedWithGlassInput.isStargateTacticalFrame,
                )
                assertEquals(
                    "STARGATE floater must resolve STANDARD headerStyle even when glass desktopAdaptation is passed",
                    DesktopHeaderStyle.STANDARD,
                    resolvedWithGlassInput.headerStyle,
                )
                assertEquals(
                    "STARGATE floater must resolve SHARP cornerStyle",
                    DesktopCornerStyle.SHARP,
                    resolvedWithGlassInput.cornerStyle,
                )

                // WCAG 2.2 AA contrast verification on titlebar text
                val titleContrast = ColorContrast.contrastRatio(
                    resolvedWithGlassInput.titleBarContentColor,
                    resolvedWithGlassInput.titleBarBackground,
                )
                assertTrue(
                    "STARGATE titlebar text contrast must be >= 4.5:1 (got $titleContrast for ${palette.key})",
                    titleContrast >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun skinContractsChromeEnumsMatchKotlinStargateAndTacticalEnums() {
        val candidates = listOf(
            File("app/src/main/design-tokens/skin-contracts.v1.json"),
            File("../app/src/main/design-tokens/skin-contracts.v1.json"),
        )
        val contractFile = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected skin-contracts.v1.json in app/src/main/design-tokens/", contractFile)
        val json = contractFile!!.readText()

        fun extractEnumEntries(enumGroupName: String): Set<String> {
            val groupStart = json.indexOf("\"$enumGroupName\"")
            assertTrue("Missing chromeEnums.$enumGroupName in skin-contracts.v1.json", groupStart >= 0)
            val arrayStart = json.indexOf('[', groupStart)
            val arrayEnd = json.indexOf(']', arrayStart)
            assertTrue("Malformed array for chromeEnums.$enumGroupName", arrayStart >= 0 && arrayEnd > arrayStart)
            val slice = json.substring(arrayStart, arrayEnd)
            return Regex("\"name\"\\s*:\\s*\"([A-Z0-9_]+)\"")
                .findAll(slice)
                .map { it.groupValues[1] }
                .toSet()
        }

        val expectedByEnum: Map<String, Set<String>> = mapOf(
            "SliderTrackStyle" to SliderTrackStyle.entries.map { it.name }.toSet(),
            "LoginHeaderStyle" to LoginHeaderStyle.entries.map { it.name }.toSet(),
            "PreviewCardChrome" to PreviewCardChrome.entries.map { it.name }.toSet(),
            "PresetGroupHeaderIndicator" to PresetGroupHeaderIndicator.entries.map { it.name }.toSet(),
            "ToolPanelLeadingBadge" to ToolPanelLeadingBadge.entries.map { it.name }.toSet(),
            "SurfaceCornerFrame" to SurfaceCornerFrame.entries.map { it.name }.toSet(),
            "WorldChatBarChromeStyle" to WorldChatBarChromeStyle.entries.map { it.name }.toSet(),
            "NearbyChatToastChromeStyle" to NearbyChatToastChromeStyle.entries.map { it.name }.toSet(),
            "SectionTitleLeadingIndicator" to SectionTitleLeadingIndicator.entries.map { it.name }.toSet(),
            "RadarPerimeterStyle" to RadarPerimeterStyle.entries.map { it.name }.toSet(),
            "SoundRadarReticleStyle" to SoundRadarReticleStyle.entries.map { it.name }.toSet(),
            "RadarCrosshairStyle" to RadarCrosshairStyle.entries.map { it.name }.toSet(),
        )

        for ((enumName, kotlinValues) in expectedByEnum) {
            val contractValues = extractEnumEntries(enumName)
            assertEquals(
                "skin-contracts.v1.json chromeEnums.$enumName must match Kotlin enum $enumName",
                kotlinValues,
                contractValues,
            )
        }
        assertTrue(PreviewCardChrome.STARGATE_COMMAND.name in extractEnumEntries("PreviewCardChrome"))
    }
}
