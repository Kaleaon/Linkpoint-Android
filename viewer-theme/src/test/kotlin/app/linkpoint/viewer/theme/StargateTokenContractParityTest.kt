package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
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
    fun all21LayoutPacksConsumeCanonicalGeneratedPacksDirectlyWithInvariantParity() {
        val canonicalByKey = CanonicalLayoutPacks.ALL.associateBy { it.key }
        assertEquals("Expected 21 canonical layout packs", 21, CanonicalLayoutPacks.ALL.size)
        assertEquals(
            "LayoutPacks.ALL must match CanonicalLayoutPacks.ALL directly without manual overrides",
            CanonicalLayoutPacks.ALL,
            LayoutPacks.ALL,
        )

        val namedPairs = listOf(
            "POLISHED" to (CanonicalLayoutPacks.POLISHED to LayoutPacks.POLISHED),
            "ORBITAL" to (CanonicalLayoutPacks.ORBITAL to LayoutPacks.ORBITAL),
            "COMPACT" to (CanonicalLayoutPacks.COMPACT to LayoutPacks.COMPACT),
            "STARGATE" to (CanonicalLayoutPacks.STARGATE to LayoutPacks.STARGATE),
            "WINAMP" to (CanonicalLayoutPacks.WINAMP to LayoutPacks.WINAMP),
            "PSP_XMB" to (CanonicalLayoutPacks.PSP_XMB to LayoutPacks.PSP_XMB),
            "MAC_AQUA" to (CanonicalLayoutPacks.MAC_AQUA to LayoutPacks.MAC_AQUA),
            "TERMINAL" to (CanonicalLayoutPacks.TERMINAL to LayoutPacks.TERMINAL),
            "PIP_BOY" to (CanonicalLayoutPacks.PIP_BOY to LayoutPacks.PIP_BOY),
            "SWISS" to (CanonicalLayoutPacks.SWISS to LayoutPacks.SWISS),
            "BRUTALIST" to (CanonicalLayoutPacks.BRUTALIST to LayoutPacks.BRUTALIST),
            "SKEUOMORPH" to (CanonicalLayoutPacks.SKEUOMORPH to LayoutPacks.SKEUOMORPH),
            "LCARS" to (CanonicalLayoutPacks.LCARS to LayoutPacks.LCARS),
            "METRO" to (CanonicalLayoutPacks.METRO to LayoutPacks.METRO),
            "FRUTIGER_AERO" to (CanonicalLayoutPacks.FRUTIGER_AERO to LayoutPacks.FRUTIGER_AERO),
            "RULE_RAIL" to (CanonicalLayoutPacks.RULE_RAIL to LayoutPacks.RULE_RAIL),
            "PRESS" to (CanonicalLayoutPacks.PRESS to LayoutPacks.PRESS),
            "LIQUID_GLASS" to (CanonicalLayoutPacks.LIQUID_GLASS to LayoutPacks.LIQUID_GLASS),
            "M3_EXPRESSIVE" to (CanonicalLayoutPacks.M3_EXPRESSIVE to LayoutPacks.M3_EXPRESSIVE),
            "CYBERPUNK" to (CanonicalLayoutPacks.CYBERPUNK to LayoutPacks.CYBERPUNK),
            "WIN95" to (CanonicalLayoutPacks.WIN95 to LayoutPacks.WIN95),
        )
        assertEquals(21, namedPairs.size)
        for ((name, pair) in namedPairs) {
            assertEquals(
                "LayoutPacks.$name must consume CanonicalLayoutPacks.$name directly",
                pair.first,
                pair.second,
            )
            assertEquals(pair.first, canonicalByKey.getValue(pair.first.key))
        }
        assertEquals(
            "LayoutPacks.RETRO_OS must remain an alias for WIN95",
            CanonicalLayoutPacks.WIN95,
            LayoutPacks.RETRO_OS,
        )

        for (pack in LayoutPacks.ALL) {
            val da = pack.desktopAdaptation
            val wc = da.windowChrome
            when (pack.cornerProfile) {
                CornerProfile.SHARP -> assertTrue(
                    "${pack.key} cornerProfile=SHARP must map to SHARP or QUIET cornerStyle (actual=${wc.cornerStyle})",
                    wc.cornerStyle == DesktopCornerStyle.SHARP ||
                        (pack == LayoutPacks.PRESS && wc.cornerStyle == DesktopCornerStyle.QUIET),
                )

                CornerProfile.ROUNDED -> assertEquals(
                    "${pack.key} cornerProfile=ROUNDED must map to ROUNDED cornerStyle",
                    DesktopCornerStyle.ROUNDED,
                    wc.cornerStyle,
                )

                CornerProfile.PILLED -> assertEquals(
                    "${pack.key} cornerProfile=PILLED must map to PILL cornerStyle",
                    DesktopCornerStyle.PILL,
                    wc.cornerStyle,
                )
            }

            if (pack.shadowPolicy == ShadowPolicy.ELEVATED) {
                assertTrue(
                    "${pack.key} shadowPolicy=ELEVATED must enable windowChrome.shadow",
                    wc.shadow != DesktopShadowSpec.NONE,
                )
                assertTrue(
                    "${pack.key} shadowPolicy=ELEVATED must enable menuBar.dropdownShadow",
                    da.menuBar.dropdownShadow != DesktopShadowSpec.NONE,
                )
                assertTrue(
                    "${pack.key} shadowPolicy=ELEVATED must enable cameraHud.shadow",
                    da.cameraHud.shadow != DesktopShadowSpec.NONE,
                )
            } else {
                assertEquals(
                    "${pack.key} shadowPolicy=${pack.shadowPolicy} must disable windowChrome.shadow",
                    DesktopShadowSpec.NONE,
                    wc.shadow,
                )
                assertEquals(
                    "${pack.key} shadowPolicy=${pack.shadowPolicy} must disable menuBar.dropdownShadow",
                    DesktopShadowSpec.NONE,
                    da.menuBar.dropdownShadow,
                )
                assertEquals(
                    "${pack.key} shadowPolicy=${pack.shadowPolicy} must disable cameraHud.shadow",
                    DesktopShadowSpec.NONE,
                    da.cameraHud.shadow,
                )
            }

            assertEquals(
                "${pack.key} windowChrome.borderWidth must match canonical borderWidth",
                pack.borderWidth,
                wc.borderWidth,
            )

            if (pack.cornerSmall == 0.dp && pack.cornerMedium == 0.dp && pack.cornerLarge == 0.dp) {
                assertEquals(
                    "${pack.key} has 0dp canonical corners so windowChrome.panelRadius must be 0dp",
                    0.dp,
                    wc.panelRadius,
                )
            }

            if (pack.look.head == HeadStyle.SWEEP) {
                assertTrue(
                    "${pack.key} look.head=SWEEP must not use STANDARD headerStyle",
                    wc.headerStyle != DesktopHeaderStyle.STANDARD,
                )
            }
        }

        // Spot-check all 8 resolved contradictions
        assertEquals(DesktopCornerStyle.SHARP, LayoutPacks.TERMINAL.desktopAdaptation.windowChrome.cornerStyle)
        assertTrue(LayoutPacks.TERMINAL.desktopAdaptation.windowChrome.shadow != DesktopShadowSpec.NONE)
        assertEquals(DesktopShadowSpec.NONE, LayoutPacks.WIN95.desktopAdaptation.windowChrome.shadow)
        assertEquals(1.5.dp, LayoutPacks.WIN95.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(DesktopShadowSpec.NONE, LayoutPacks.WINAMP.desktopAdaptation.windowChrome.shadow)
        assertEquals(1.5.dp, LayoutPacks.WINAMP.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(0.dp, LayoutPacks.CYBERPUNK.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, LayoutPacks.CYBERPUNK.desktopAdaptation.windowChrome.headerStyle)
        assertTrue(LayoutPacks.SWISS.desktopAdaptation.windowChrome.shadow != DesktopShadowSpec.NONE)
        assertEquals(0.dp, LayoutPacks.LCARS.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(0.dp, LayoutPacks.METRO.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(DesktopCornerStyle.PILL, LayoutPacks.ORBITAL.desktopAdaptation.windowChrome.cornerStyle)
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
            // PIP_BOY_TELEMETRY_RULE is Android-local until upstreamed to linkpoint-design/docs/skin-contracts.v1.json.
            "ScreenHeaderDividerStyle" to (ScreenHeaderDividerStyle.entries.map { it.name }.toSet() - "PIP_BOY_TELEMETRY_RULE"),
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
        assertTrue(
            "skin-contracts.v1.json must declare PresetGroupHeaderIndicator.ART_DECO_DIAMOND",
            parsed.getValue("PresetGroupHeaderIndicator").contains("ART_DECO_DIAMOND"),
        )
    }

    @Test
    fun stargatePalettesAndGlassHeaderOverrideNeverEnableGlassChromeOnStargateTacticalFrames() {
        val stargatePalettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.byKey("stargate_sg1"),
            Palettes.byKey("stargate_destiny"),
        )
        for (palette in stargatePalettes) {
            val paletteWindowChrome = requireNotNull(palette.desktopAdaptation).windowChrome
            assertEquals("${palette.key} windowChrome.headerStyle", DesktopHeaderStyle.STANDARD, paletteWindowChrome.headerStyle)
            assertEquals("${palette.key} windowChrome.cornerStyle", DesktopCornerStyle.SHARP, paletteWindowChrome.cornerStyle)
            assertEquals("${palette.key} windowChrome.panelRadius", 6.dp, paletteWindowChrome.panelRadius)
            assertEquals("${palette.key} windowChrome.controlRadius", 4.dp, paletteWindowChrome.controlRadius)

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

    @Test
    fun terminalDesktopAdaptationMatchesCanonicalSharpCornersAndDarkShadows() {
        val pack = LayoutPacks.TERMINAL
        val canonical = CanonicalLayoutPacks.TERMINAL
        assertEquals(CanonicalLayoutPacks.TERMINAL, LayoutPacks.TERMINAL)

        val desktopAdaptation = pack.desktopAdaptation
        assertEquals(DesktopCornerStyle.SHARP, desktopAdaptation.windowChrome.cornerStyle)
        assertEquals(4.dp, desktopAdaptation.windowChrome.panelRadius)
        assertEquals(canonical.desktopAdaptation.windowChrome.shadow, desktopAdaptation.windowChrome.shadow)
        assertTrue("TERMINAL windowChrome shadow must be enabled", desktopAdaptation.windowChrome.shadow.enabled)
        assertEquals(Color(0x99000000), desktopAdaptation.windowChrome.shadow.color)
        assertEquals(canonical.desktopAdaptation.menuBar.dropdownShadow, desktopAdaptation.menuBar.dropdownShadow)
        assertTrue("TERMINAL menuBar dropdownShadow must be enabled", desktopAdaptation.menuBar.dropdownShadow.enabled)
        assertEquals(Color(0x99000000), desktopAdaptation.menuBar.dropdownShadow.color)
        assertEquals(canonical.desktopAdaptation.cameraHud.shadow, desktopAdaptation.cameraHud.shadow)
        assertTrue("TERMINAL cameraHud shadow must be enabled", desktopAdaptation.cameraHud.shadow.enabled)
        assertEquals(Color(0x80000000), desktopAdaptation.cameraHud.shadow.color)

        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val resolved = LookResolver.resolve(pack, scheme, extra)
        assertEquals(canonical.desktopAdaptation, resolved.desktopAdaptation)
        assertTrue("TERMINAL keeps flat wireframe overlay chrome contract", resolved.flatOverlayChrome)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val floaterChrome = resolved.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                val tag = "TERMINAL active=$isActive shaded=$isShaded"
                assertEquals("$tag cornerStyle must be SHARP", DesktopCornerStyle.SHARP, floaterChrome.cornerStyle)
                assertEquals("$tag panelRadius must stay 4.dp", 4.dp, floaterChrome.panelRadius)
                assertEquals("$tag bottomCornerRadius must stay 4.dp", 4.dp, floaterChrome.bottomCornerRadius)
                assertEquals("$tag shape must preserve 4.dp corners", RoundedCornerShape(4.dp), floaterChrome.shape)
                assertEquals("$tag borderWidth must stay 1.dp", 1.dp, floaterChrome.borderWidth)
            }
        }

        val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(desktopAdaptation = resolved.desktopAdaptation)
        assertEquals(canonical.desktopAdaptation.menuBar.dropdownShadow, menuBarChrome.dropdownShadow)
        assertTrue("TERMINAL menuBar dropdownShadow must be enabled", menuBarChrome.dropdownShadow.enabled)
        assertEquals(Color(0x99000000), menuBarChrome.dropdownShadow.color)
        assertTrue("TERMINAL menuBar dropdownShadowElevation must be > 0.dp", menuBarChrome.dropdownShadowElevation > 0.dp)

        val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(desktopAdaptation = resolved.desktopAdaptation)
        assertEquals(canonical.desktopAdaptation.cameraHud.shadow, cameraHudChrome.shadow)
        assertTrue("TERMINAL cameraHud shadow must be enabled", cameraHudChrome.shadow.enabled)
        assertEquals(Color(0x80000000), cameraHudChrome.shadow.color)
        assertTrue("TERMINAL cameraHud shadowElevation must be > 0.dp", cameraHudChrome.shadowElevation > 0.dp)
    }
}
