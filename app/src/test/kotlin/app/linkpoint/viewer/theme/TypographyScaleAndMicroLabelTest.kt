package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.layout.LpLayoutModel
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
            val isEditorial = pack.navChrome == NavChrome.BOTTOM_EDITORIAL
            assertEquals("${pack.key} labelSmall", 14.sp, large.labelSmall.fontSize)
            assertEquals("${pack.key} bodyMedium", 18.sp, large.bodyMedium.fontSize)
            assertEquals("${pack.key} bodyLarge", if (isEditorial) 20.sp else 18.sp, large.bodyLarge.fontSize)
            assertEquals("${pack.key} titleLarge", if (isEditorial) 26.sp else 22.sp, large.titleLarge.fontSize)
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
    fun terminalDefaultTypographyUsesTightLineHeightsWithinBounds() {
        val base = Typography()
        val terminal = LayoutPacks.typographyFor(LayoutPacks.TERMINAL, largeTypeEnabled = false)

        val roles = listOf(
            Triple("displayLarge", base.displayLarge, terminal.displayLarge),
            Triple("displayMedium", base.displayMedium, terminal.displayMedium),
            Triple("displaySmall", base.displaySmall, terminal.displaySmall),
            Triple("headlineLarge", base.headlineLarge, terminal.headlineLarge),
            Triple("headlineMedium", base.headlineMedium, terminal.headlineMedium),
            Triple("headlineSmall", base.headlineSmall, terminal.headlineSmall),
            Triple("titleLarge", base.titleLarge, terminal.titleLarge),
            Triple("titleMedium", base.titleMedium, terminal.titleMedium),
            Triple("titleSmall", base.titleSmall, terminal.titleSmall),
            Triple("bodyLarge", base.bodyLarge, terminal.bodyLarge),
            Triple("bodyMedium", base.bodyMedium, terminal.bodyMedium),
            Triple("bodySmall", base.bodySmall, terminal.bodySmall),
            Triple("labelLarge", base.labelLarge, terminal.labelLarge),
            Triple("labelMedium", base.labelMedium, terminal.labelMedium),
            Triple("labelSmall", base.labelSmall, terminal.labelSmall),
        )

        val minMetadataDp = LpLayoutModel.geometryFor(LayoutPacks.TERMINAL.key).minMetadataDp
        for ((name, baseStyle, terminalStyle) in roles) {
            val expectedFontSize = clampMetadataFontSize(baseStyle.fontSize, minMetadataDp)
            assertEquals(
                "Terminal default $name fontSize must match Material 3 baseline clamped to minMetadataDp",
                expectedFontSize,
                terminalStyle.fontSize,
            )
            val ratio = terminalStyle.lineHeight.value / terminalStyle.fontSize.value
            assertTrue(
                "Terminal default $name lineHeight/fontSize ratio ($ratio) must be in 1.20..1.30",
                ratio in 1.20f..1.30f,
            )
        }

        // Explicit dense values for key Terminal roles (labelSmall is clamped from 11/14.sp to minMetadataDp=12).
        assertEquals(16.sp, terminal.bodyLarge.fontSize)
        assertEquals(20.sp, terminal.bodyLarge.lineHeight)
        assertEquals(14.sp, terminal.bodyMedium.fontSize)
        assertEquals(18.sp, terminal.bodyMedium.lineHeight)
        assertEquals(12.sp, terminal.bodySmall.fontSize)
        assertEquals(15.sp, terminal.bodySmall.lineHeight)
        assertEquals(14.sp, terminal.titleSmall.fontSize)
        assertEquals(18.sp, terminal.titleSmall.lineHeight)
        assertEquals(12.sp, terminal.labelSmall.fontSize)
        assertEquals(
            clampMetadataLineHeight(11.sp, 14.sp, minMetadataDp).value,
            terminal.labelSmall.lineHeight.value,
            0.0001f,
        )
    }

    @Test
    fun terminalLargeTypeOverridesTightLineHeightsWithStandardAccessibilityScale() {
        val terminalLarge = LayoutPacks.typographyFor(LayoutPacks.TERMINAL, largeTypeEnabled = true)
        val referenceLarge = LayoutPacks.typographyFor(LayoutPacks.POLISHED, largeTypeEnabled = true)

        val pairs = listOf(
            Triple("displayLarge", referenceLarge.displayLarge, terminalLarge.displayLarge),
            Triple("displayMedium", referenceLarge.displayMedium, terminalLarge.displayMedium),
            Triple("displaySmall", referenceLarge.displaySmall, terminalLarge.displaySmall),
            Triple("headlineLarge", referenceLarge.headlineLarge, terminalLarge.headlineLarge),
            Triple("headlineMedium", referenceLarge.headlineMedium, terminalLarge.headlineMedium),
            Triple("headlineSmall", referenceLarge.headlineSmall, terminalLarge.headlineSmall),
            Triple("titleLarge", referenceLarge.titleLarge, terminalLarge.titleLarge),
            Triple("titleMedium", referenceLarge.titleMedium, terminalLarge.titleMedium),
            Triple("titleSmall", referenceLarge.titleSmall, terminalLarge.titleSmall),
            Triple("bodyLarge", referenceLarge.bodyLarge, terminalLarge.bodyLarge),
            Triple("bodyMedium", referenceLarge.bodyMedium, terminalLarge.bodyMedium),
            Triple("bodySmall", referenceLarge.bodySmall, terminalLarge.bodySmall),
            Triple("labelLarge", referenceLarge.labelLarge, terminalLarge.labelLarge),
            Triple("labelMedium", referenceLarge.labelMedium, terminalLarge.labelMedium),
            Triple("labelSmall", referenceLarge.labelSmall, terminalLarge.labelSmall),
        )

        for ((name, expected, actual) in pairs) {
            assertEquals("Terminal Large Type $name fontSize", expected.fontSize, actual.fontSize)
            assertEquals("Terminal Large Type $name lineHeight", expected.lineHeight, actual.lineHeight)
        }
    }

    @Test
    fun nonTerminalLayoutPacksPreserveMaterial3DefaultLineHeights() {
        val base = Typography()
        val nonTerminalPacks = LayoutPacks.ALL.filter { it.navChrome != NavChrome.BOTTOM_TERMINAL }
        assertEquals("Expected 20 non-Terminal layout packs", 20, nonTerminalPacks.size)

        for (pack in nonTerminalPacks) {
            val defaultType = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
            assertEquals("${pack.key} displayLarge lineHeight", base.displayLarge.lineHeight, defaultType.displayLarge.lineHeight)
            assertEquals("${pack.key} displayMedium lineHeight", base.displayMedium.lineHeight, defaultType.displayMedium.lineHeight)
            assertEquals("${pack.key} displaySmall lineHeight", base.displaySmall.lineHeight, defaultType.displaySmall.lineHeight)
            assertEquals("${pack.key} headlineLarge lineHeight", base.headlineLarge.lineHeight, defaultType.headlineLarge.lineHeight)
            assertEquals("${pack.key} headlineMedium lineHeight", base.headlineMedium.lineHeight, defaultType.headlineMedium.lineHeight)
            assertEquals("${pack.key} headlineSmall lineHeight", base.headlineSmall.lineHeight, defaultType.headlineSmall.lineHeight)
            assertEquals("${pack.key} titleLarge lineHeight", base.titleLarge.lineHeight, defaultType.titleLarge.lineHeight)
            assertEquals("${pack.key} titleMedium lineHeight", base.titleMedium.lineHeight, defaultType.titleMedium.lineHeight)
            assertEquals("${pack.key} titleSmall lineHeight", base.titleSmall.lineHeight, defaultType.titleSmall.lineHeight)
            val isEditorial = pack.navChrome == NavChrome.BOTTOM_EDITORIAL
            assertEquals(
                "${pack.key} bodyLarge lineHeight",
                if (isEditorial) 24.sp else base.bodyLarge.lineHeight,
                defaultType.bodyLarge.lineHeight,
            )
            assertEquals(
                "${pack.key} bodyMedium lineHeight",
                if (isEditorial) 21.sp else base.bodyMedium.lineHeight,
                defaultType.bodyMedium.lineHeight,
            )
            assertEquals(
                "${pack.key} bodySmall lineHeight",
                if (isEditorial) 18.sp else base.bodySmall.lineHeight,
                defaultType.bodySmall.lineHeight,
            )
            assertEquals("${pack.key} labelLarge lineHeight", base.labelLarge.lineHeight, defaultType.labelLarge.lineHeight)
            assertEquals("${pack.key} labelMedium lineHeight", base.labelMedium.lineHeight, defaultType.labelMedium.lineHeight)
            assertEquals("${pack.key} labelSmall lineHeight", base.labelSmall.lineHeight, defaultType.labelSmall.lineHeight)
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
                        SettingsThemeStyle.formatTitle(pack.name, pack, preserveProperNoun = true),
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

        // Large Type scales Press editorial mastheads, preserves body hierarchy, and enforces >= 1.5x serif leading.
        assertEquals(26.sp, pressLarge.titleLarge.fontSize)
        assertEquals(36.sp, pressLarge.titleLarge.lineHeight)
        assertEquals(20.sp, pressLarge.bodyLarge.fontSize)
        assertEquals(32.sp, pressLarge.bodyLarge.lineHeight)
        assertEquals(18.sp, pressLarge.bodyMedium.fontSize)
        assertEquals(29.sp, pressLarge.bodyMedium.lineHeight)
        assertEquals(16.sp, pressLarge.bodySmall.fontSize)
        assertEquals(26.sp, pressLarge.bodySmall.lineHeight)
        assertEquals(15.sp, pressLarge.labelMedium.fontSize)
        assertEquals(24.sp, pressLarge.labelMedium.lineHeight)
        assertTrue(
            "Press Large Type bodyLarge must exceed bodyMedium",
            pressLarge.bodyLarge.fontSize.value > pressLarge.bodyMedium.fontSize.value,
        )
        assertTrue(
            "Press Large Type bodyMedium must exceed bodySmall",
            pressLarge.bodyMedium.fontSize.value > pressLarge.bodySmall.fontSize.value,
        )
        assertTrue(pressLarge.bodyLarge.lineHeight.value / pressLarge.bodyLarge.fontSize.value >= 1.55f)
        assertTrue(pressLarge.bodyMedium.lineHeight.value / pressLarge.bodyMedium.fontSize.value >= 1.55f)
        assertTrue(pressLarge.bodySmall.lineHeight.value / pressLarge.bodySmall.fontSize.value >= 1.55f)
        assertTrue(
            "Press Large Type labelMedium lineHeight must be >= 1.5x fontSize",
            pressLarge.labelMedium.lineHeight.value / pressLarge.labelMedium.fontSize.value >= 1.5f,
        )

        // Editorial masthead and subtitle scale cleanly in both default and Large Type modes.
        val defaultMasthead = LayoutPacks.editorialMastheadTitleStyle(LayoutPacks.PRESS, pressDefault)
        val largeMasthead = LayoutPacks.editorialMastheadTitleStyle(LayoutPacks.PRESS, pressLarge)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, defaultMasthead.fontFamily)
        assertEquals(FontWeight.SemiBold, defaultMasthead.fontWeight)
        assertEquals((-0.25f).sp, defaultMasthead.letterSpacing)
        assertEquals(28.sp, defaultMasthead.fontSize)
        assertEquals(28f * 1.12f, defaultMasthead.lineHeight.value, 0.01f)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, largeMasthead.fontFamily)
        assertEquals(32.sp, largeMasthead.fontSize)
        assertTrue(
            "Press Large Type masthead must exceed default masthead",
            largeMasthead.fontSize.value > defaultMasthead.fontSize.value,
        )
        assertEquals(32f * 1.12f, largeMasthead.lineHeight.value, 0.01f)

        val defaultSubtitle = LayoutPacks.editorialMastheadSubtitleStyle(LayoutPacks.PRESS, pressDefault)
        val largeSubtitle = LayoutPacks.editorialMastheadSubtitleStyle(LayoutPacks.PRESS, pressLarge)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, defaultSubtitle.fontFamily)
        assertEquals(12.sp, defaultSubtitle.fontSize)
        assertEquals(18.sp, defaultSubtitle.lineHeight)
        assertEquals(0.sp, defaultSubtitle.letterSpacing)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, largeSubtitle.fontFamily)
        assertEquals(15.sp, largeSubtitle.fontSize)
        assertEquals(22.5.sp, largeSubtitle.lineHeight)
        assertEquals(0.sp, largeSubtitle.letterSpacing)

        // Terminal keeps its tight body line heights (20.sp / 18.sp / 15.sp), while all other 19
        // layout packs keep Material 3 default body line heights and standard large-type tokens unchanged.
        for (pack in LayoutPacks.ALL.filter { it.navChrome != NavChrome.BOTTOM_EDITORIAL }) {
            val typo = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
            val isTerminal = pack.navChrome == NavChrome.BOTTOM_TERMINAL
            val expectedBodyLarge = if (isTerminal) 20.sp else baseM3.bodyLarge.lineHeight
            val expectedBodyMedium = if (isTerminal) 18.sp else baseM3.bodyMedium.lineHeight
            val expectedBodySmall = if (isTerminal) 15.sp else baseM3.bodySmall.lineHeight
            assertEquals("${pack.key} bodyLarge lineHeight unchanged", expectedBodyLarge, typo.bodyLarge.lineHeight)
            assertEquals("${pack.key} bodyMedium lineHeight unchanged", expectedBodyMedium, typo.bodyMedium.lineHeight)
            assertEquals("${pack.key} bodySmall lineHeight unchanged", expectedBodySmall, typo.bodySmall.lineHeight)

            val largeTypo = LayoutPacks.typographyFor(pack, largeTypeEnabled = true)
            assertEquals("${pack.key} large titleLarge fontSize unchanged", 22.sp, largeTypo.titleLarge.fontSize)
            assertEquals("${pack.key} large titleLarge lineHeight unchanged", 32.sp, largeTypo.titleLarge.lineHeight)
            assertEquals("${pack.key} large bodyLarge fontSize unchanged", 18.sp, largeTypo.bodyLarge.fontSize)
            assertEquals("${pack.key} large bodyLarge lineHeight unchanged", 29.sp, largeTypo.bodyLarge.lineHeight)
            assertEquals("${pack.key} large labelMedium lineHeight unchanged", 22.sp, largeTypo.labelMedium.lineHeight)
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

                // Display and label roles apply explicit pack tracking when headerLetterSpacing > 0 or Brutalist, with labelSmall capped.
                val hasExplicitTracking = pack.headerLetterSpacing > 0f || pack.navChrome == NavChrome.BRUTALIST
                if (hasExplicitTracking) {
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

        // Explicit verification for Brutalist (0.sp across display, headline, title, and label roles in both scales).
        for (largeTypeEnabled in listOf(false, true)) {
            val brutalistTypo = LayoutPacks.typographyFor(LayoutPacks.BRUTALIST, largeTypeEnabled = largeTypeEnabled)
            val tag = "brutalist (largeType=$largeTypeEnabled)"
            assertEquals("$tag displayLarge", 0.sp, brutalistTypo.displayLarge.letterSpacing)
            assertEquals("$tag displayMedium", 0.sp, brutalistTypo.displayMedium.letterSpacing)
            assertEquals("$tag displaySmall", 0.sp, brutalistTypo.displaySmall.letterSpacing)
            assertEquals("$tag headlineLarge", 0.sp, brutalistTypo.headlineLarge.letterSpacing)
            assertEquals("$tag headlineMedium", 0.sp, brutalistTypo.headlineMedium.letterSpacing)
            assertEquals("$tag headlineSmall", 0.sp, brutalistTypo.headlineSmall.letterSpacing)
            assertEquals("$tag titleLarge", 0.sp, brutalistTypo.titleLarge.letterSpacing)
            assertEquals("$tag titleMedium", 0.sp, brutalistTypo.titleMedium.letterSpacing)
            assertEquals("$tag titleSmall", 0.sp, brutalistTypo.titleSmall.letterSpacing)
            assertEquals("$tag labelLarge", 0.sp, brutalistTypo.labelLarge.letterSpacing)
            assertEquals("$tag labelMedium", 0.sp, brutalistTypo.labelMedium.letterSpacing)
            assertEquals("$tag labelSmall", 0.sp, brutalistTypo.labelSmall.letterSpacing)
            assertEquals("$tag bodyLarge", base.bodyLarge.letterSpacing, brutalistTypo.bodyLarge.letterSpacing)
            assertEquals("$tag bodyMedium", base.bodyMedium.letterSpacing, brutalistTypo.bodyMedium.letterSpacing)
            assertEquals("$tag bodySmall", base.bodySmall.letterSpacing, brutalistTypo.bodySmall.letterSpacing)
        }

        // Explicit verification that WIN95, M3_EXPRESSIVE, and METRO keep Material 3 fallback on display and label roles.
        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)) {
            for (largeTypeEnabled in listOf(false, true)) {
                val typo = LayoutPacks.typographyFor(pack, largeTypeEnabled = largeTypeEnabled)
                val tag = "${pack.key} (largeType=$largeTypeEnabled)"
                assertEquals("$tag displayLarge", base.displayLarge.letterSpacing, typo.displayLarge.letterSpacing)
                assertEquals("$tag displayMedium", base.displayMedium.letterSpacing, typo.displayMedium.letterSpacing)
                assertEquals("$tag displaySmall", base.displaySmall.letterSpacing, typo.displaySmall.letterSpacing)
                assertEquals("$tag labelLarge", base.labelLarge.letterSpacing, typo.labelLarge.letterSpacing)
                assertEquals("$tag labelMedium", base.labelMedium.letterSpacing, typo.labelMedium.letterSpacing)
                assertEquals("$tag labelSmall", base.labelSmall.letterSpacing, typo.labelSmall.letterSpacing)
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
