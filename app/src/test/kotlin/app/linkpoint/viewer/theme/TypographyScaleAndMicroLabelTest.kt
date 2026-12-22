package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.ui.SettingsThemeStyle
import app.linkpoint.viewer.ui.components.shouldScrollSegmentedSubViewBar
import app.linkpoint.viewer.ui.computeAdaptiveRailWidth
import app.linkpoint.viewer.ui.resolveLayoutPackTileTypography
import app.linkpoint.viewer.ui.shouldCollapseHeaderActions
import app.linkpoint.viewer.ui.shouldScrollCompactNavBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies the semantic Large Type typography scale across all 19 layout packs,
 * responsive layout scale-floor behavior, and the zero sub-11sp micro-label guardrail.
 */
class TypographyScaleAndMicroLabelTest {

    @Test
    fun largeTypeScaleAppliesAcrossAllLayoutPacks() {
        assertTrue("Expected at least 19 layout packs", LayoutPacks.ALL.size >= 19)
        for (pack in LayoutPacks.ALL) {
            val large = LayoutPacks.typographyFor(pack, largeTypeEnabled = true)
            assertEquals("${pack.key} labelSmall", 14.sp, large.labelSmall.fontSize)
            assertEquals("${pack.key} bodyMedium", 18.sp, large.bodyMedium.fontSize)
            assertEquals("${pack.key} bodyLarge", 18.sp, large.bodyLarge.fontSize)
            assertEquals("${pack.key} titleLarge", 22.sp, large.titleLarge.fontSize)
            assertEquals("${pack.key} headlineLarge", 32.sp, large.headlineLarge.fontSize)
            assertEquals("${pack.key} displayLarge", 36.sp, large.displayLarge.fontSize)

            // Line heights for body and small labels stay near ~1.6x for readability.
            assertTrue(
                "${pack.key} bodyLarge lineHeight should be >= 1.55x fontSize",
                large.bodyLarge.lineHeight.value / large.bodyLarge.fontSize.value >= 1.55f,
            )
            assertTrue(
                "${pack.key} labelSmall lineHeight should be >= 1.5x fontSize",
                large.labelSmall.lineHeight.value / large.labelSmall.fontSize.value >= 1.5f,
            )

            // Pack-specific font families are preserved in Large Type mode.
            assertEquals(pack.displayFontFamily, large.headlineLarge.fontFamily)
            assertEquals(pack.bodyFontFamily, large.bodyLarge.fontFamily)
            assertEquals(pack.bodyFontFamily, large.labelSmall.fontFamily)
        }
    }

    @Test
    fun defaultTypeScalePreservesMaterial3BaselinesAcrossAllLayoutPacks() {
        for (pack in LayoutPacks.ALL) {
            val defaultType = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
            assertTrue(
                "${pack.key} default labelSmall must be >= 11.sp",
                defaultType.labelSmall.fontSize.value >= 11f,
            )
            assertEquals("${pack.key} default bodyLarge", 16.sp, defaultType.bodyLarge.fontSize)
            assertEquals(pack.displayFontFamily, defaultType.headlineMedium.fontFamily)
            assertEquals(pack.bodyFontFamily, defaultType.bodyMedium.fontFamily)
        }
    }

    @Test
    fun flagshipPacksPreserveDistinctBundledOflFontsUnderDefaultAndLargeType() {
        val flagshipExpectations = listOf(
            Triple(LayoutPacks.LCARS, PackFontRegistry.ANTONIO, PackFontRegistry.NUNITO_SANS),
            Triple(LayoutPacks.RULE_RAIL, PackFontRegistry.JOST, PackFontRegistry.JOST),
            Triple(LayoutPacks.PRESS, PackFontRegistry.JOST, PackFontRegistry.SOURCE_SERIF_4),
            Triple(LayoutPacks.PIP_BOY, PackFontRegistry.SHARE_TECH_MONO, PackFontRegistry.SHARE_TECH_MONO),
            Triple(LayoutPacks.TERMINAL, PackFontRegistry.JETBRAINS_MONO, PackFontRegistry.JETBRAINS_MONO),
        )

        for ((pack, expectedDisplay, expectedBody) in flagshipExpectations) {
            assertEquals("${pack.key} displayFontFamily", expectedDisplay, pack.displayFontFamily)
            assertEquals("${pack.key} bodyFontFamily", expectedBody, pack.bodyFontFamily)
            assertNotEquals(FontFamily.SansSerif, pack.displayFontFamily)
            assertNotEquals(FontFamily.Monospace, pack.displayFontFamily)
            assertNotEquals(FontFamily.Serif, pack.bodyFontFamily)
            assertNotEquals(FontFamily.SansSerif, pack.bodyFontFamily)
            assertNotEquals(FontFamily.Monospace, pack.bodyFontFamily)

            val defaultType = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
            val largeType = LayoutPacks.typographyFor(pack, largeTypeEnabled = true)
            assertEquals(expectedDisplay, defaultType.displayLarge.fontFamily)
            assertEquals(expectedDisplay, largeType.displayLarge.fontFamily)
            assertEquals(expectedDisplay, largeType.titleLarge.fontFamily)
            assertEquals(expectedBody, defaultType.bodyLarge.fontFamily)
            assertEquals(expectedBody, largeType.bodyLarge.fontFamily)
            assertEquals(expectedBody, largeType.labelSmall.fontFamily)
        }

        // Expressive pairs stay distinct from one another (e.g. Pip-Boy vs Terminal, LCARS vs Art Deco).
        assertNotEquals(LayoutPacks.PIP_BOY.displayFontFamily, LayoutPacks.TERMINAL.displayFontFamily)
        assertNotEquals(LayoutPacks.LCARS.displayFontFamily, LayoutPacks.RULE_RAIL.displayFontFamily)
        assertNotEquals(LayoutPacks.LCARS.displayFontFamily, LayoutPacks.LCARS.bodyFontFamily)
        assertNotEquals(LayoutPacks.PRESS.displayFontFamily, LayoutPacks.PRESS.bodyFontFamily)
    }

    @Test
    fun effectiveFontScaleAndResponsiveGuardsRespondToLargeTypeAtDefaultOsScale() {
        assertEquals(1.0f, effectiveFontScale(1.0f, largeTypeEnabled = false), 0.0001f)
        assertEquals(1.35f, effectiveFontScale(1.0f, largeTypeEnabled = true), 0.0001f)
        assertEquals(1.5f, effectiveFontScale(1.5f, largeTypeEnabled = true), 0.0001f)

        // At 1.0x OS fontScale on a wide viewport, Large Type enables scrolling, rail widening, and header collapse.
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 1.0f, largeTypeEnabled = true))

        assertFalse(shouldCollapseHeaderActions(screenWidthDp = 840, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 840, fontScale = 1.0f, largeTypeEnabled = true))

        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 2,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 480.dp,
                fontScale = 1.0f,
                largeTypeEnabled = false,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 2,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 480.dp,
                fontScale = 1.0f,
                largeTypeEnabled = true,
            ),
        )

        val defaultRail = computeAdaptiveRailWidth(
            baseWidth = 80.dp,
            fontScale = 1.0f,
            windowWidthDp = 840.dp,
            largeTypeEnabled = false,
        )
        val largeRail = computeAdaptiveRailWidth(
            baseWidth = 80.dp,
            fontScale = 1.0f,
            windowWidthDp = 840.dp,
            largeTypeEnabled = true,
        )
        assertEquals(80.dp, defaultRail)
        assertEquals(108.dp, largeRail)
    }

    @Test
    fun noHardcodedSub11SpFontSizeLiteralsRemainInUiSources() {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        val uiRoot = candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")

        val fontSizeRegex = Regex("""fontSize\s*=\s*(\d+(?:\.\d+)?)\.sp""")
        val violations = mutableListOf<String>()

        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    fontSizeRegex.findAll(line).forEach { match ->
                        val size = match.groupValues[1].toDouble()
                        if (size < 11.0) {
                            violations += "${file.relativeTo(uiRoot).path}:${index + 1}: ${line.trim()}"
                        }
                    }
                }
            }

        assertTrue(
            "Found hardcoded sub-11sp fontSize overrides in viewer/ui:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun monoFontFamilyResolvesForAll21PacksOnLayoutPackAndResolvedLook() {
        assertEquals(21, LayoutPacks.ALL.size)
        val palette = Palettes.ALL.first()
        val jetBrainsMonoKeys = setOf("terminal", "cyberpunk", "winamp")

        for (pack in LayoutPacks.ALL) {
            val expectedMono = when (pack.key) {
                "pipboy" -> PackFontRegistry.SHARE_TECH_MONO
                in jetBrainsMonoKeys -> PackFontRegistry.JETBRAINS_MONO
                else -> PackFontRegistry.MONOSPACE
            }
            assertEquals("${pack.key} LayoutPack.monoFontFamily", expectedMono, pack.monoFontFamily)

            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} ResolvedLook.monoFontFamily", expectedMono, look.monoFontFamily)
        }
    }

    @Test
    fun layoutPackTileTypographyUsesEachPacksOwnContractAndPreservesLargeTypeSizing() {
        val activeLayouts = listOf(LayoutPacks.POLISHED, LayoutPacks.LCARS, LayoutPacks.PIP_BOY)
        for (activeLayout in activeLayouts) {
            for (largeTypeEnabled in listOf(false, true)) {
                val activeTypography = LayoutPacks.typographyFor(activeLayout, largeTypeEnabled = largeTypeEnabled)
                for (pack in LayoutPacks.ALL) {
                    val tile = resolveLayoutPackTileTypography(
                        pack = pack,
                        baseTitleStyle = activeTypography.labelLarge,
                        baseSubtitleStyle = activeTypography.labelSmall,
                    )
                    assertEquals(
                        "${pack.key} title casing (active=${activeLayout.key})",
                        SettingsThemeStyle.formatTitle(pack.name, pack),
                        tile.formattedTitle,
                    )
                    assertEquals(
                        "${pack.key} displayFontFamily",
                        pack.displayFontFamily,
                        tile.titleStyle.fontFamily,
                    )
                    assertEquals(
                        "${pack.key} headerLetterSpacing",
                        pack.headerLetterSpacing.sp,
                        tile.titleStyle.letterSpacing,
                    )
                    assertEquals(
                        "${pack.key} bodyFontFamily",
                        pack.bodyFontFamily,
                        tile.subtitleStyle.fontFamily,
                    )
                    assertEquals(
                        "${pack.key} preserves Large Type labelLarge fontSize",
                        activeTypography.labelLarge.fontSize,
                        tile.titleStyle.fontSize,
                    )
                    assertEquals(
                        "${pack.key} preserves Large Type labelSmall fontSize",
                        activeTypography.labelSmall.fontSize,
                        tile.subtitleStyle.fontSize,
                    )
                }
            }
        }
    }

    @Test
    fun pressEditorialApplies15xDefaultBodyLeadingAndPreservesLargeTypeAndOtherPacks() {
        val baseM3 = Typography()
        val pressDefault = LayoutPacks.typographyFor(LayoutPacks.PRESS, largeTypeEnabled = false)
        val pressLarge = LayoutPacks.typographyFor(LayoutPacks.PRESS, largeTypeEnabled = true)

        assertTrue(
            "Press default bodyLarge lineHeight must be >= 1.5x",
            pressDefault.bodyLarge.lineHeight.value / pressDefault.bodyLarge.fontSize.value >= 1.5f,
        )
        assertTrue(
            "Press default bodyMedium lineHeight must be >= 1.5x",
            pressDefault.bodyMedium.lineHeight.value / pressDefault.bodyMedium.fontSize.value >= 1.5f,
        )
        assertTrue(
            "Press default bodySmall lineHeight must be >= 1.5x",
            pressDefault.bodySmall.lineHeight.value / pressDefault.bodySmall.fontSize.value >= 1.5f,
        )
        assertEquals(24.sp, pressDefault.bodyLarge.lineHeight)
        assertEquals(21.sp, pressDefault.bodyMedium.lineHeight)
        assertEquals(18.sp, pressDefault.bodySmall.lineHeight)

        // Large Type preserves its >= 1.55x scale for Press.
        assertEquals(18.sp, pressLarge.bodyLarge.fontSize)
        assertEquals(29.sp, pressLarge.bodyLarge.lineHeight)
        assertEquals(18.sp, pressLarge.bodyMedium.fontSize)
        assertEquals(29.sp, pressLarge.bodyMedium.lineHeight)
        assertEquals(16.sp, pressLarge.bodySmall.fontSize)
        assertEquals(26.sp, pressLarge.bodySmall.lineHeight)
        assertTrue(pressLarge.bodyLarge.lineHeight.value / pressLarge.bodyLarge.fontSize.value >= 1.55f)
        assertTrue(pressLarge.bodyMedium.lineHeight.value / pressLarge.bodyMedium.fontSize.value >= 1.55f)
        assertTrue(pressLarge.bodySmall.lineHeight.value / pressLarge.bodySmall.fontSize.value >= 1.55f)

        // Editorial masthead and subtitle scale cleanly in both default and Large Type modes.
        val defaultMasthead = LayoutPacks.editorialMastheadTitleStyle(LayoutPacks.PRESS, pressDefault)
        val largeMasthead = LayoutPacks.editorialMastheadTitleStyle(LayoutPacks.PRESS, pressLarge)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, defaultMasthead.fontFamily)
        assertEquals(FontWeight.SemiBold, defaultMasthead.fontWeight)
        assertEquals((-0.25f).sp, defaultMasthead.letterSpacing)
        assertEquals(pressDefault.titleLarge.fontSize.value * 1.12f, defaultMasthead.lineHeight.value, 0.01f)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, largeMasthead.fontFamily)
        assertEquals(pressLarge.titleLarge.fontSize.value * 1.12f, largeMasthead.lineHeight.value, 0.01f)

        val defaultSubtitle = LayoutPacks.editorialMastheadSubtitleStyle(LayoutPacks.PRESS, pressDefault)
        val largeSubtitle = LayoutPacks.editorialMastheadSubtitleStyle(LayoutPacks.PRESS, pressLarge)
        assertEquals(16.5.sp, defaultSubtitle.lineHeight)
        assertEquals(22.sp, largeSubtitle.lineHeight)

        // Terminal keeps its tight body line heights (20.sp / 18.sp), while all other 19 layout
        // packs keep Material 3 default body line heights unchanged.
        for (pack in LayoutPacks.ALL.filter { it.navChrome != NavChrome.BOTTOM_EDITORIAL }) {
            val typo = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
            val expectedBodyLarge = if (pack.navChrome == NavChrome.BOTTOM_TERMINAL) {
                20.sp
            } else {
                baseM3.bodyLarge.lineHeight
            }
            val expectedBodyMedium = if (pack.navChrome == NavChrome.BOTTOM_TERMINAL) {
                18.sp
            } else {
                baseM3.bodyMedium.lineHeight
            }
            assertEquals("${pack.key} bodyLarge lineHeight unchanged", expectedBodyLarge, typo.bodyLarge.lineHeight)
            assertEquals("${pack.key} bodyMedium lineHeight unchanged", expectedBodyMedium, typo.bodyMedium.lineHeight)
            assertEquals("${pack.key} bodySmall lineHeight unchanged", baseM3.bodySmall.lineHeight, typo.bodySmall.lineHeight)
        }
    }

    @Test
    fun typographyForAppliesHeaderLetterSpacingToDisplayAndLabelRolesWithNeutralBody() {
        val base = Typography()
        for (largeTypeEnabled in listOf(false, true)) {
            for (pack in LayoutPacks.ALL) {
                val typo = LayoutPacks.typographyFor(pack, largeTypeEnabled = largeTypeEnabled)
                val expectedTracking = pack.headerLetterSpacing.sp
                val expectedLabelSmallTracking = pack.headerLetterSpacing
                    .coerceAtMost(LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING)
                    .sp
                val tag = "${pack.key} (largeType=$largeTypeEnabled)"

                // Headline and title roles always reflect pack.headerLetterSpacing.
                assertEquals("$tag headlineLarge", expectedTracking, typo.headlineLarge.letterSpacing)
                assertEquals("$tag headlineMedium", expectedTracking, typo.headlineMedium.letterSpacing)
                assertEquals("$tag headlineSmall", expectedTracking, typo.headlineSmall.letterSpacing)
                assertEquals("$tag titleLarge", expectedTracking, typo.titleLarge.letterSpacing)
                assertEquals("$tag titleMedium", expectedTracking, typo.titleMedium.letterSpacing)
                assertEquals("$tag titleSmall", expectedTracking, typo.titleSmall.letterSpacing)

                // Display and label roles apply pack tracking when headerLetterSpacing > 0, with labelSmall capped.
                if (pack.headerLetterSpacing > 0f) {
                    assertEquals("$tag displayLarge", expectedTracking, typo.displayLarge.letterSpacing)
                    assertEquals("$tag displayMedium", expectedTracking, typo.displayMedium.letterSpacing)
                    assertEquals("$tag displaySmall", expectedTracking, typo.displaySmall.letterSpacing)
                    assertEquals("$tag labelLarge", expectedTracking, typo.labelLarge.letterSpacing)
                    assertEquals("$tag labelMedium", expectedTracking, typo.labelMedium.letterSpacing)
                    assertEquals("$tag labelSmall", expectedLabelSmallTracking, typo.labelSmall.letterSpacing)
                } else {
                    assertEquals("$tag displayLarge", base.displayLarge.letterSpacing, typo.displayLarge.letterSpacing)
                    assertEquals("$tag displayMedium", base.displayMedium.letterSpacing, typo.displayMedium.letterSpacing)
                    assertEquals("$tag displaySmall", base.displaySmall.letterSpacing, typo.displaySmall.letterSpacing)
                    assertEquals("$tag labelLarge", base.labelLarge.letterSpacing, typo.labelLarge.letterSpacing)
                    assertEquals("$tag labelMedium", base.labelMedium.letterSpacing, typo.labelMedium.letterSpacing)
                    assertEquals("$tag labelSmall", base.labelSmall.letterSpacing, typo.labelSmall.letterSpacing)
                }

                // Body roles always remain at neutral Material 3 tracking for readability.
                assertEquals("$tag bodyLarge", base.bodyLarge.letterSpacing, typo.bodyLarge.letterSpacing)
                assertEquals("$tag bodyMedium", base.bodyMedium.letterSpacing, typo.bodyMedium.letterSpacing)
                assertEquals("$tag bodySmall", base.bodySmall.letterSpacing, typo.bodySmall.letterSpacing)
            }
        }

        // Explicit verification for Art Deco (rule_rail, headerLetterSpacing = 1.4f).
        val artDeco = LayoutPacks.RULE_RAIL
        val artDecoTypo = LayoutPacks.typographyFor(artDeco, largeTypeEnabled = false)
        assertEquals(1.4.sp, artDecoTypo.displayLarge.letterSpacing)
        assertEquals(1.4.sp, artDecoTypo.headlineLarge.letterSpacing)
        assertEquals(1.4.sp, artDecoTypo.titleLarge.letterSpacing)
        assertEquals(1.4.sp, artDecoTypo.labelLarge.letterSpacing)
        assertEquals(1.4.sp, artDecoTypo.labelMedium.letterSpacing)
        assertEquals(LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING.sp, artDecoTypo.labelSmall.letterSpacing)
        assertEquals(base.bodyMedium.letterSpacing, artDecoTypo.bodyMedium.letterSpacing)
    }

    @Test
    fun headerLetterSpacingResolvesOnResolvedLookAndSwissUsesBundledInter() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} ResolvedLook.headerLetterSpacing",
                pack.headerLetterSpacing,
                look.headerLetterSpacing,
                0.0001f,
            )
        }

        val swiss = CanonicalLayoutPacks.SWISS
        assertEquals(PackFontRegistry.INTER, swiss.displayFontFamily)
        assertEquals(PackFontRegistry.INTER, swiss.bodyFontFamily)
        assertFalse(swiss.uppercaseHeaders)
        assertEquals(0.2f, swiss.headerLetterSpacing, 0.0001f)

        val swissLook = LookResolver.resolve(
            layout = swiss,
            colorScheme = buildLinkpointColorScheme(palette, swiss),
            extra = buildLinkpointExtraColors(palette, swiss),
        )
        assertFalse(swissLook.uppercaseLabels)
        assertEquals(0.2f, swissLook.headerLetterSpacing, 0.0001f)
    }
}
