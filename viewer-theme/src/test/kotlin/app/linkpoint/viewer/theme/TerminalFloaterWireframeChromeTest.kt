package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies the Terminal/wireframe desktop floater chrome contract in [resolveFloaterChromeInternal]:
 * - Opaque `1.0f` `actionButtonAlpha` for all [ChromeProfile.TERMINAL_CRT] and
 *   [ChromeProfile.BRUTALIST] packs across active/inactive and standard/High Contrast modes.
 * - `actionButtonBorderWidth >= 2.dp` in High Contrast mode for all bordered floater packs, while
 *   preserving `0.dp` for bevel and standard borderless tonal packs.
 * - Phosphor (`colorScheme.primary`) inactive window border seeding for [ChromeProfile.TERMINAL_CRT]
 *   packs meeting [ColorContrast.chromeFloor] across all palettes, while non-Terminal packs preserve
 *   `colorScheme.outlineVariant` seeding.
 */
class TerminalFloaterWireframeChromeTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun wireframeChromePacksEnforceOpaqueActionButtonAlphaInStandardAndHighContrastModes() {
        val wireframePacks = LayoutPacks.ALL.filter { LookResolver.chromeProfileFor(it).usesWireframeChromePolicy }
        assertTrue("Expected TERMINAL_CRT and BRUTALIST wireframe packs", wireframePacks.size >= 3)
        assertTrue(wireframePacks.any { it.key == LayoutPacks.TERMINAL.key })
        assertTrue(wireframePacks.any { it.key == LayoutPacks.PIP_BOY.key })
        assertTrue(wireframePacks.any { it.key == LayoutPacks.BRUTALIST.key })

        val samplePalettes = listOf(
            Palettes.byKey("ink"),
            Palettes.byKey("paper"),
            Palettes.byKey("terminal_amber"),
            Palettes.byKey("pip_boy_green"),
        )
        for (pack in wireframePacks) {
            for (palette in samplePalettes) {
                for (highContrast in listOf(false, true)) {
                    val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, scheme, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                    for (isActive in listOf(true, false)) {
                        val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = false)
                        assertEquals(
                            "${pack.key}/${palette.key} (hc=$highContrast, active=$isActive) must use opaque 1.0f actionButtonAlpha",
                            1f,
                            chrome.actionButtonAlpha,
                            0.0001f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun highContrastStepsBorderedActionButtonBorderWidthToAtLeastTwoDpWhilePreservingBevelAndBorderlessTonal() {
        val palette = Palettes.byKey("ink")
        for (pack in LayoutPacks.ALL) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, scheme, highContrast = highContrast)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                val isBevelActionButton = chrome.actionButtonUseBevel
                val isBorderlessTonal = pack.look.card == CardStyle.TONAL &&
                    !highContrast &&
                    pack.desktopAdaptation.windowChrome.borderWidth <= 0.dp

                when {
                    isBevelActionButton || isBorderlessTonal -> {
                        assertEquals(
                            "${pack.key} (hc=$highContrast) must keep 0.dp actionButtonBorderWidth",
                            0.dp,
                            chrome.actionButtonBorderWidth,
                        )
                    }

                    highContrast -> {
                        assertTrue(
                            "${pack.key} HC bordered floater must use >= 2.dp actionButtonBorderWidth (got ${chrome.actionButtonBorderWidth})",
                            chrome.actionButtonBorderWidth >= 2.dp,
                        )
                    }

                    else -> {
                        assertEquals(
                            "${pack.key} standard bordered floater must keep 1.dp actionButtonBorderWidth",
                            1.dp,
                            chrome.actionButtonBorderWidth,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun inactiveTerminalCrtFloaterBordersSeedFromPrimaryAndMeetContrastFloorsAcrossAllPalettes() {
        val terminalPacks = LayoutPacks.ALL.filter { LookResolver.chromeProfileFor(it) == ChromeProfile.TERMINAL_CRT }
        assertTrue(terminalPacks.any { it.key == LayoutPacks.TERMINAL.key })
        assertTrue(terminalPacks.any { it.key == LayoutPacks.PIP_BOY.key })

        for (pack in terminalPacks) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, scheme, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)

                    val inactiveChrome = look.resolveFloaterChrome(isActive = false, isShaded = false)
                    val borderStroke = inactiveChrome.border
                    assertNotNull("${pack.key}/${palette.key} (hc=$highContrast) inactive floater must have border", borderStroke)
                    val actualColor = requireNotNull(borderStroke?.brush as? SolidColor).value
                    val expectedPrimarySeed = ColorContrast.ensureMinContrast(
                        fg = scheme.primary,
                        bg = inactiveChrome.windowSurface,
                        minRatio = chromeFloor,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key} (hc=$highContrast) inactive floater border must seed from primary",
                        expectedPrimarySeed,
                        actualColor,
                    )
                    val ratio = ColorContrast.contrastRatio(actualColor, inactiveChrome.windowSurface)
                    assertTrue(
                        "${pack.key}/${palette.key} (hc=$highContrast) inactive border contrast $ratio < $chromeFloor",
                        ratio >= chromeFloor - 0.01,
                    )
                }
            }
        }
    }

    @Test
    fun nonTerminalInactiveFloaterBordersPreserveOutlineVariantSeeding() {
        val palette = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.COMPACT, LayoutPacks.SWISS)) {
            for (highContrast in listOf(false, true)) {
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, scheme, highContrast = highContrast)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                val inactiveChrome = look.resolveFloaterChrome(isActive = false, isShaded = false)
                val actualColor = requireNotNull(inactiveChrome.border?.brush as? SolidColor).value
                val expectedOutlineSeed = ColorContrast.ensureMinContrast(
                    fg = scheme.outlineVariant,
                    bg = inactiveChrome.windowSurface,
                    minRatio = chromeFloor,
                )
                assertEquals(
                    "${pack.key} (hc=$highContrast) inactive floater must keep outlineVariant seed",
                    expectedOutlineSeed,
                    actualColor,
                )
                val primarySeed = ColorContrast.ensureMinContrast(
                    fg = scheme.primary,
                    bg = inactiveChrome.windowSurface,
                    minRatio = chromeFloor,
                )
                if (primarySeed != expectedOutlineSeed) {
                    assertNotEquals(
                        "${pack.key} (hc=$highContrast) inactive floater must not switch to primary seed",
                        primarySeed,
                        actualColor,
                    )
                }
            }
        }
    }
}
