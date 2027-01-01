package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class StargateTokenContractParityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun locateSkinContractsFile(): File {
        val candidates = listOf(
            File("../app/src/main/design-tokens/skin-contracts.v1.json"),
            File("app/src/main/design-tokens/skin-contracts.v1.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate skin-contracts.v1.json from ${File(".").absolutePath}")
    }

    private fun parseChromeEnumsFromSkinContracts(jsonText: String): Map<String, Set<String>> {
        val chromeEnumsKey = "\"chromeEnums\""
        val startIdx = jsonText.indexOf(chromeEnumsKey)
        assertTrue("skin-contracts.v1.json must contain chromeEnums", startIdx >= 0)
        val objStart = jsonText.indexOf('{', startIdx + chromeEnumsKey.length)
        assertTrue("chromeEnums must open a JSON object", objStart >= 0)

        var depth = 0
        var inString = false
        var escaped = false
        var objEnd = -1
        for (i in objStart until jsonText.length) {
            val ch = jsonText[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true

                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) {
                        objEnd = i
                        break
                    }
                }
            }
        }
        assertTrue("chromeEnums object must terminate cleanly", objEnd > objStart)
        val chromeEnumsBody = jsonText.substring(objStart + 1, objEnd)

        val result = linkedMapOf<String, Set<String>>()
        val groupRegex = Regex(""""([A-Za-z0-9_]+)"\s*:\s*\[(.*?)]""", setOf(RegexOption.DOT_MATCHES_ALL))
        val nameRegex = Regex(""""name"\s*:\s*"([A-Za-z0-9_]+)"""")
        for (match in groupRegex.findAll(chromeEnumsBody)) {
            val groupName = match.groupValues[1]
            val arrayBody = match.groupValues[2]
            val names = nameRegex.findAll(arrayBody).map { it.groupValues[1] }.toSet()
            result[groupName] = names
        }
        return result
    }

    @Test
    fun canonicalStargateLayoutPackExposesGeneratedDesktopAdaptationAndTelemetryTokens() {
        assertEquals(
            "LayoutPacks.STARGATE must consume CanonicalLayoutPacks.STARGATE directly without manual overrides",
            CanonicalLayoutPacks.STARGATE,
            LayoutPacks.STARGATE,
        )
        val wc = CanonicalLayoutPacks.STARGATE.desktopAdaptation.windowChrome
        assertEquals(DesktopHeaderStyle.STARGATE_TACTICAL, wc.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, wc.cornerStyle)
        assertEquals(6.dp, wc.panelRadius)
        assertEquals(4.dp, wc.controlRadius)
        assertEquals(1.dp, wc.borderWidth)

        val telemetry = CanonicalLayoutPacks.STARGATE.stargateTelemetry
        assertNotNull("CanonicalLayoutPacks.STARGATE must populate stargateTelemetry", telemetry)
        assertEquals(telemetry, CanonicalLayoutPacks.STARGATE_TELEMETRY)
        assertEquals(7, CanonicalLayoutPacks.STARGATE_TELEMETRY.chevronCount)
        assertEquals(140.dp, CanonicalLayoutPacks.STARGATE_TELEMETRY.chevronNarrowWidthThreshold)
        assertEquals(6.dp, CanonicalLayoutPacks.STARGATE_TELEMETRY.chevronFullPreferredGap)
        assertEquals(3, CanonicalLayoutPacks.STARGATE_TELEMETRY.notchCount)
        assertEquals(480.dp, CanonicalLayoutPacks.STARGATE_TELEMETRY.headerCompactInlineMinWidth)
        assertEquals(960.dp, CanonicalLayoutPacks.STARGATE_TELEMETRY.desktopMenuReadoutBreakpoint)
    }

    @Test
    fun skinContractsListsPreviewCardChromeAndAllStargateChromeEnumsWithExactParity() {
        val skinContractsJson = locateSkinContractsFile().readText(Charsets.UTF_8)
        val parsed = parseChromeEnumsFromSkinContracts(skinContractsJson)

        val expectedByGroup: Map<String, Set<String>> = mapOf(
            "SliderTrackStyle" to SliderTrackStyle.entries.map { it.name }.toSet(),
            "LoginHeaderStyle" to LoginHeaderStyle.entries.map { it.name }.toSet(),
            "PreviewCardChrome" to PreviewCardChrome.entries.map { it.name }.toSet(),
            "PresetGroupHeaderIndicator" to PresetGroupHeaderIndicator.entries.map { it.name }.toSet(),
            "ToolPanelLeadingBadge" to ToolPanelLeadingBadge.entries.map { it.name }.toSet(),
            "SurfaceCornerFrame" to SurfaceCornerFrame.entries.map { it.name }.toSet(),
            "WorldChatBarChromeStyle" to WorldChatBarChromeStyle.entries.map { it.name }.toSet(),
            "NearbyChatToastChromeStyle" to NearbyChatToastChromeStyle.entries.map { it.name }.toSet(),
            "DialogFooterDividerKind" to DialogFooterDividerKind.entries.map { it.name }.toSet(),
            "SectionTitleDividerKind" to SectionTitleDividerKind.entries.map { it.name }.toSet(),
            "SectionTitleLeadingIndicator" to SectionTitleLeadingIndicator.entries.map { it.name }.toSet(),
            "RadarPerimeterStyle" to RadarPerimeterStyle.entries.map { it.name }.toSet(),
            "SoundRadarReticleStyle" to SoundRadarReticleStyle.entries.map { it.name }.toSet(),
            "RadarCrosshairStyle" to RadarCrosshairStyle.entries.map { it.name }.toSet(),
            "RadarRingStyle" to RadarRingStyle.entries.map { it.name }.toSet(),
            "ScreenHeaderDividerStyle" to ScreenHeaderDividerStyle.entries.map { it.name }.toSet(),
        )

        assertEquals(expectedByGroup.keys, parsed.keys)
        for ((groupName, expectedValues) in expectedByGroup) {
            assertEquals(
                "skin-contracts.v1.json chromeEnums.$groupName must match Kotlin $groupName.entries",
                expectedValues,
                parsed[groupName],
            )
        }
        assertTrue(
            "skin-contracts.v1.json must declare PreviewCardChrome.STARGATE_COMMAND",
            parsed.getValue("PreviewCardChrome").contains("STARGATE_COMMAND"),
        )
    }

    @Test
    fun stargatePalettesAndGlassHeaderOverrideNeverEnableGlassChromeOnStargateTacticalFrames() {
        val stargatePalettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.byKey("stargate_sg1"),
            Palettes.byKey("stargate_destiny"),
        )
        data class ExpectedPaletteChrome(
            val headerStyle: DesktopHeaderStyle,
            val cornerStyle: DesktopCornerStyle,
            val panelRadius: Int,
            val controlRadius: Int,
        )
        val expectedByKey = mapOf(
            "stargate_atlantis" to ExpectedPaletteChrome(DesktopHeaderStyle.GLASS, DesktopCornerStyle.ROUNDED, 16, 14),
            "stargate_sg1" to ExpectedPaletteChrome(DesktopHeaderStyle.GEOMETRIC_STEPPED, DesktopCornerStyle.SHARP, 6, 4),
            "stargate_destiny" to ExpectedPaletteChrome(DesktopHeaderStyle.GEOMETRIC_STEPPED, DesktopCornerStyle.SHARP, 6, 4),
        )
        for (palette in stargatePalettes) {
            val expected = expectedByKey.getValue(palette.key)
            val paletteWindowChrome = requireNotNull(palette.desktopAdaptation).windowChrome
            assertEquals("${palette.key} windowChrome.headerStyle", expected.headerStyle, paletteWindowChrome.headerStyle)
            assertEquals("${palette.key} windowChrome.cornerStyle", expected.cornerStyle, paletteWindowChrome.cornerStyle)
            assertEquals("${palette.key} windowChrome.panelRadius", expected.panelRadius.dp, paletteWindowChrome.panelRadius)
            assertEquals("${palette.key} windowChrome.controlRadius", expected.controlRadius.dp, paletteWindowChrome.controlRadius)

            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val glassDesktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation.copy(
                windowChrome = LayoutPacks.STARGATE.desktopAdaptation.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.GLASS,
                ),
            )
            for (highContrast in listOf(false, true)) {
                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(false, true)) {
                        val chrome = LookResolver.resolveFloaterChrome(
                            layout = LayoutPacks.STARGATE,
                            colorScheme = scheme,
                            isActive = isActive,
                            isShaded = isShaded,
                            desktopAdaptation = glassDesktopAdaptation,
                            isLight = palette.light,
                            highContrast = highContrast,
                        )
                        assertTrue(
                            "Expected isStargateTacticalFrame=true for ${palette.key} (active=$isActive, shaded=$isShaded, hc=$highContrast)",
                            chrome.isStargateTacticalFrame,
                        )
                        assertFalse(
                            "Expected isGlassChrome=false for ${palette.key} with GLASS override (active=$isActive, shaded=$isShaded, hc=$highContrast)",
                            chrome.isGlassChrome,
                        )
                        assertEquals(DesktopHeaderStyle.STARGATE_TACTICAL, chrome.headerStyle)
                    }
                }
            }
        }
    }
}
