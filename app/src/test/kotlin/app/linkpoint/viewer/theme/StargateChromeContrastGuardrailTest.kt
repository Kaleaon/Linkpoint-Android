package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.ActiveWorldTool
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceFramingSpec
import app.linkpoint.viewer.ui.components.resolveDockedSheetFrameSurfaceColors
import app.linkpoint.viewer.ui.components.resolveSegmentedSelectorVisualTokens
import app.linkpoint.viewer.ui.components.resolveStargateTacticalFrameColors
import app.linkpoint.viewer.ui.components.resolveStargateTelemetryCardColors
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.resolveStargateChevronStripColors
import app.linkpoint.viewer.ui.resolveStargateTabChromeColors
import app.linkpoint.viewer.ui.worldDockedToolAccentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.2 AA contrast guardrail for Stargate Command
 * navigation tab chrome and chevron telemetry accents:
 * 1. `StargateCommandShell` rail and compact dock active tab borders (>= 3.0:1 against both
 *    the resolved `activeContainer` fill and the surrounding `surfaceContainerLow` backdrop)
 * 2. `StargateCommandShell` active tab content (`activeContent`, >= 4.5:1 against `activeContainer`)
 * 3. `StargateCommandShell` inactive tab borders and lock bars (>= 3.0:1 against `inactiveSurface`)
 * 4. `StargateChevronTelemetryAccent` / `stargateTacticalColors` active, engaged (`chevronIdle`),
 *    and unengaged (`chevronUnengaged`) chevrons (all opaque, >= 3.0:1) over `surfaceContainerLow`,
 *    `surfaceContainer`, and `panelSurface`
 * 5. Exact token preservation on the 57 already-passing palettes including native Stargate palettes
 */
class StargateChromeContrastGuardrailTest {

    @Test
    fun allStargateTabAndChevronPairsMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            val outerSurface = cs.surfaceContainerLow.copy(alpha = 1f)
            val railInactiveSurface = cs.surfaceContainer.copy(alpha = 1f)
            val tag = palette.key

            // 1. Stargate rail tab chrome
            val railChrome = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeTabColors.container,
                inactiveSurface = railInactiveSurface,
                outerSurface = outerSurface,
                highContrast = false,
            )
            checkContrast(failures, "$tag rail active border (inner)", railChrome.activeBorder, railChrome.activeContainer)
            checkContrast(failures, "$tag rail active border (outer)", railChrome.activeBorder, outerSurface)
            checkContrast(
                failures,
                "$tag rail active content",
                railChrome.activeContent,
                railChrome.activeContainer,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            checkContrast(failures, "$tag rail inactive border", railChrome.inactiveBorder, railInactiveSurface)
            checkContrast(failures, "$tag rail inactive lock bar", railChrome.inactiveLockBar, railInactiveSurface)

            // 2. Stargate compact dock tab chrome
            val dockChrome = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeTabColors.container,
                inactiveSurface = outerSurface,
                outerSurface = outerSurface,
                highContrast = false,
            )
            checkContrast(failures, "$tag dock active border (inner)", dockChrome.activeBorder, dockChrome.activeContainer)
            checkContrast(failures, "$tag dock active border (outer)", dockChrome.activeBorder, outerSurface)
            checkContrast(
                failures,
                "$tag dock active content",
                dockChrome.activeContent,
                dockChrome.activeContainer,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            checkContrast(failures, "$tag dock inactive border", dockChrome.inactiveBorder, outerSurface)
            checkContrast(failures, "$tag dock inactive lock bar", dockChrome.inactiveLockBar, outerSurface)

            // 3. Stargate chevron telemetry accent states over surfaceContainerLow, surfaceContainer, panelSurface, and cardSurface
            val chevronSurfaces = listOf(
                "surfaceContainerLow" to cs.surfaceContainerLow,
                "surfaceContainer" to cs.surfaceContainer,
                "panelSurface" to resolved.panelSurface,
                "cardSurface" to resolved.cardSurface,
            )
            for ((surfaceName, surface) in chevronSurfaces) {
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = surface,
                    highContrast = false,
                )
                checkContrast(failures, "$tag $surfaceName chevronActive", tactical.chevronActive, surface)
                checkContrast(failures, "$tag $surfaceName chevronSide", tactical.chevronSide, surface)
                checkContrast(failures, "$tag $surfaceName chevronIdle", tactical.chevronIdle, surface)
                checkContrast(failures, "$tag $surfaceName chevronUnengaged", tactical.chevronUnengaged, surface)
                checkContrast(failures, "$tag $surfaceName border", tactical.border, surface)
                checkContrast(failures, "$tag $surfaceName divider", tactical.divider, surface)
                checkContrast(
                    failures,
                    "$tag $surfaceName labelColor",
                    tactical.labelColor,
                    surface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
            }

            // 4. Stargate header, login card, & desktop menu bar chevron strip colors
            for ((stripSurfaceName, stripSurface) in listOf(
                "surfaceContainerLow" to outerSurface,
                "surfaceContainer" to railInactiveSurface,
                "cardSurface" to resolved.cardSurface.copy(alpha = 1f),
            )) {
                val stripColors = resolveStargateChevronStripColors(
                    colorScheme = cs,
                    surfaceBackground = stripSurface,
                    highContrast = false,
                )
                checkContrast(failures, "$tag strip($stripSurfaceName) active", stripColors.active, stripSurface)
                checkContrast(failures, "$tag strip($stripSurfaceName) engaged", stripColors.engaged, stripSurface)
                checkContrast(failures, "$tag strip($stripSurfaceName) idle", stripColors.idle, stripSurface)
                checkContrast(failures, "$tag strip($stripSurfaceName) activeHighlight", stripColors.activeHighlight, stripColors.active)
                checkContrast(failures, "$tag strip($stripSurfaceName) engagedHighlight", stripColors.engagedHighlight, stripColors.engaged)
            }
        }

        assertTrue(
            "Stargate tab/chevron chrome failed WCAG 2.2 AA contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun previouslyFailingStargateTabBorderPalettesNowPassDualSurfaceContrast() {
        val layout = LayoutPacks.STARGATE
        val regressionPalettes = listOf(
            "royals",
            "cassette",
            "midcentury",
            "amber",
            "charcoal",
            "bauhaus",
            "deep",
        )

        for (paletteKey in regressionPalettes) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, layout)
            val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            val outerSurface = cs.surfaceContainerLow.copy(alpha = 1f)
            val chrome = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeTabColors.container,
                inactiveSurface = cs.surfaceContainer,
                outerSurface = outerSurface,
                highContrast = false,
            )

            assertEquals("$paletteKey activeBorder must be opaque", 1f, chrome.activeBorder.alpha, 0f)
            assertEquals("$paletteKey activeContainer must be opaque", 1f, chrome.activeContainer.alpha, 0f)
            assertEquals("$paletteKey activeContent must be opaque", 1f, chrome.activeContent.alpha, 0f)
            assertTrue(
                "$paletteKey activeBorder inner contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(chrome.activeBorder, chrome.activeContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey activeBorder outer contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(chrome.activeBorder, outerSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey activeContent contrast must be >= 4.5:1",
                ColorContrast.contrastRatio(chrome.activeContent, chrome.activeContainer) >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun alreadyPassingAndNativeStargatePalettesPreserveUnmodifiedActiveTabTokens() {
        val layout = LayoutPacks.STARGATE
        val nativeKeys = setOf("stargate_atlantis", "stargate_sg1", "stargate_destiny")
        var unchangedCount = 0

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            val outerSurface = cs.surfaceContainerLow.copy(alpha = 1f)
            val chrome = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeTabColors.container,
                inactiveSurface = cs.surfaceContainer,
                outerSurface = outerSurface,
                highContrast = false,
            )
            val singleSurfaceBorder = ColorContrast.ensureMinContrast(
                fg = cs.primary,
                bg = activeTabColors.container,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val passesBothUnchanged =
                ColorContrast.contrastRatio(singleSurfaceBorder, activeTabColors.container) >= ColorContrast.WCAG_AA_CHROME &&
                    ColorContrast.contrastRatio(singleSurfaceBorder, outerSurface) >= ColorContrast.WCAG_AA_CHROME

            if (palette.key in nativeKeys) {
                assertTrue(
                    "Native Stargate palette ${palette.key} must stay on the unmodified fast path",
                    passesBothUnchanged,
                )
            }
            if (passesBothUnchanged) {
                unchangedCount++
                assertEquals("${palette.key} must preserve single-surface activeBorder", singleSurfaceBorder, chrome.activeBorder)
                assertEquals("${palette.key} must preserve activeTabColors.container", activeTabColors.container, chrome.activeContainer)
                assertEquals("${palette.key} must preserve activeTabColors.content", activeTabColors.content, chrome.activeContent)
            }
        }

        assertEquals("Expected all 57 already-passing palettes to stay unmodified", 57, unchangedCount)
    }

    @Test
    fun stargateSegmentedSelectorTokensSuppressContainerBorderAndMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)

            for (useHudScrim in listOf(false, true)) {
                val mode = if (useHudScrim) "hudScrim" else "standard"
                val tokens = resolveSegmentedSelectorVisualTokens(
                    look = resolved,
                    colorScheme = cs,
                    isLight = extra.isLight,
                    trackOutline = extra.trackOutline,
                    glassEnabled = false,
                    useHudScrim = useHudScrim,
                )
                assertTrue("${palette.key} ($mode) must enable isStargateCommand", tokens.isStargateCommand)
                assertNull("${palette.key} ($mode) must suppress flat containerBorder", tokens.containerBorder)

                val opaqueContainer = tokens.containerColor.copy(alpha = 1f)
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) segmented active lock bar",
                    fg = tokens.stargateActiveLockBarColor,
                    bg = tokens.activeContainer,
                )
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) segmented inactive lock bar",
                    fg = tokens.stargateInactiveLockBarColor,
                    bg = opaqueContainer,
                )
                val frameColors = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = opaqueContainer,
                    colorScheme = cs,
                    highContrast = false,
                )
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) segmented tactical frame bottomBorder",
                    fg = frameColors.bottomBorderColor,
                    bg = opaqueContainer,
                )
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) segmented tactical frame topBorder",
                    fg = frameColors.topBorderColor,
                    bg = opaqueContainer,
                )
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) segmented tactical frame chevron",
                    fg = frameColors.chevronColor,
                    bg = opaqueContainer,
                )
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) segmented tactical frame sideChevron",
                    fg = frameColors.sideChevronColor,
                    bg = opaqueContainer,
                )
            }
        }

        val defaultPalette = Palettes.byKey("stargate_atlantis")
        for (pack in LayoutPacks.ALL) {
            if (pack.navChrome == NavChrome.STARGATE_COMMAND) continue
            val cs = buildLinkpointColorScheme(defaultPalette, pack)
            val extra = buildLinkpointExtraColors(defaultPalette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val tokens = resolveSegmentedSelectorVisualTokens(
                look = resolved,
                colorScheme = cs,
                isLight = extra.isLight,
                trackOutline = extra.trackOutline,
                glassEnabled = false,
            )
            assertFalse("${pack.key} must not enable isStargateCommand", tokens.isStargateCommand)
        }

        assertTrue(
            "Stargate segmented selector chrome failed WCAG 2.2 AA contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun allStargateChromeSurfacesMeetHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val chromeFloor = ColorContrast.chromeFloor(highContrast = true)
        val textFloor = ColorContrast.textFloor(highContrast = true)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, layout, scheme = cs, highContrast = true)
            val resolved = LookResolver.resolve(layout, cs, extra, highContrast = true)
            val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            val outerSurface = cs.surfaceContainerLow.copy(alpha = 1f)
            val railInactiveSurface = cs.surfaceContainer.copy(alpha = 1f)
            val tag = palette.key

            // 1. Stargate rail tab chrome in High Contrast
            val railChrome = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeTabColors.container,
                inactiveSurface = railInactiveSurface,
                outerSurface = outerSurface,
                highContrast = true,
            )
            checkContrast(failures, "$tag HC rail active border (inner)", railChrome.activeBorder, railChrome.activeContainer, minRatio = chromeFloor)
            checkContrast(failures, "$tag HC rail active border (outer)", railChrome.activeBorder, outerSurface, minRatio = chromeFloor)
            checkContrast(failures, "$tag HC rail active content", railChrome.activeContent, railChrome.activeContainer, minRatio = textFloor)
            checkContrast(failures, "$tag HC rail inactive border", railChrome.inactiveBorder, railInactiveSurface, minRatio = chromeFloor)
            checkContrast(failures, "$tag HC rail inactive lock bar", railChrome.inactiveLockBar, railInactiveSurface, minRatio = chromeFloor)

            // 2. Stargate compact dock tab chrome in High Contrast
            val dockChrome = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeTabColors.container,
                inactiveSurface = outerSurface,
                outerSurface = outerSurface,
                highContrast = true,
            )
            checkContrast(failures, "$tag HC dock active border (inner)", dockChrome.activeBorder, dockChrome.activeContainer, minRatio = chromeFloor)
            checkContrast(failures, "$tag HC dock active border (outer)", dockChrome.activeBorder, outerSurface, minRatio = chromeFloor)
            checkContrast(failures, "$tag HC dock active content", dockChrome.activeContent, dockChrome.activeContainer, minRatio = textFloor)
            checkContrast(failures, "$tag HC dock inactive border", dockChrome.inactiveBorder, outerSurface, minRatio = chromeFloor)
            checkContrast(failures, "$tag HC dock inactive lock bar", dockChrome.inactiveLockBar, outerSurface, minRatio = chromeFloor)

            // 3. Stargate tactical colors and shared framing specs across key surfaces in High Contrast
            val surfaces = listOf(
                "surfaceContainerLow" to cs.surfaceContainerLow,
                "surfaceContainer" to cs.surfaceContainer,
                "panelSurface" to resolved.panelSurface,
                "cardSurface" to resolved.cardSurface,
            )
            for ((surfaceName, surface) in surfaces) {
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = surface,
                    highContrast = true,
                )
                checkContrast(failures, "$tag HC $surfaceName chevronActive", tactical.chevronActive, surface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC $surfaceName chevronSide", tactical.chevronSide, surface, minRatio = chromeFloor)
                assertEquals("$tag HC $surfaceName chevronSide must render at full chevronActive opacity", tactical.chevronActive, tactical.chevronSide)
                checkContrast(failures, "$tag HC $surfaceName chevronIdle", tactical.chevronIdle, surface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC $surfaceName chevronUnengaged", tactical.chevronUnengaged, surface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC $surfaceName border", tactical.border, surface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC $surfaceName divider", tactical.divider, surface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC $surfaceName labelColor", tactical.labelColor, surface, minRatio = textFloor)

                val framingSpec = resolveChromeSurfaceFramingSpec(
                    pack = layout,
                    colorScheme = cs,
                    containerColor = surface,
                    highContrast = true,
                )
                val specTactical = framingSpec.stargateTacticalColors
                assertNotNull("$tag HC $surfaceName must resolve stargateTacticalColors", specTactical)
                assertEquals("$tag HC $surfaceName framingSpec must match stargateTacticalColors", tactical, specTactical)
                assertTrue(
                    "$tag HC $surfaceName framingSpec strokeWidth must be >= 2.dp, got ${framingSpec.strokeWidth}",
                    framingSpec.strokeWidth >= 2.dp,
                )
            }

            // 4. Stargate chevron strip colors in High Contrast
            for ((stripSurfaceName, stripSurface) in listOf(
                "surfaceContainerLow" to outerSurface,
                "surfaceContainer" to railInactiveSurface,
                "cardSurface" to resolved.cardSurface.copy(alpha = 1f),
            )) {
                val stripColors = resolveStargateChevronStripColors(
                    colorScheme = cs,
                    surfaceBackground = stripSurface,
                    highContrast = true,
                )
                checkContrast(failures, "$tag HC strip($stripSurfaceName) active", stripColors.active, stripSurface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC strip($stripSurfaceName) engaged", stripColors.engaged, stripSurface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC strip($stripSurfaceName) idle", stripColors.idle, stripSurface, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC strip($stripSurfaceName) activeHighlight", stripColors.activeHighlight, stripColors.active, minRatio = chromeFloor)
                checkContrast(failures, "$tag HC strip($stripSurfaceName) engagedHighlight", stripColors.engagedHighlight, stripColors.engaged, minRatio = chromeFloor)
            }

            // 5. Stargate segmented selector lock bars & tactical frames in High Contrast
            for (useHudScrim in listOf(false, true)) {
                val mode = if (useHudScrim) "hudScrim" else "standard"
                val tokens = resolveSegmentedSelectorVisualTokens(
                    look = resolved,
                    colorScheme = cs,
                    isLight = extra.isLight,
                    trackOutline = extra.trackOutline,
                    glassEnabled = false,
                    useHudScrim = useHudScrim,
                )
                val opaqueContainer = tokens.containerColor.copy(alpha = 1f)
                checkContrast(
                    failures = failures,
                    label = "$tag HC ($mode) segmented active lock bar",
                    fg = tokens.stargateActiveLockBarColor,
                    bg = tokens.activeContainer,
                    minRatio = chromeFloor,
                )
                checkContrast(
                    failures = failures,
                    label = "$tag HC ($mode) segmented inactive lock bar",
                    fg = tokens.stargateInactiveLockBarColor,
                    bg = opaqueContainer,
                    minRatio = chromeFloor,
                )
                val frameColors = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = opaqueContainer,
                    colorScheme = cs,
                    topSurfaceColor = cs.surfaceContainerHigh,
                    highContrast = true,
                )
                checkContrast(
                    failures = failures,
                    label = "$tag HC ($mode) tactical frame bottomBorder",
                    fg = frameColors.bottomBorderColor,
                    bg = opaqueContainer,
                    minRatio = chromeFloor,
                )
                checkContrast(
                    failures = failures,
                    label = "$tag HC ($mode) tactical frame topBorder",
                    fg = frameColors.topBorderColor,
                    bg = cs.surfaceContainerHigh,
                    minRatio = chromeFloor,
                )
                checkContrast(
                    failures = failures,
                    label = "$tag HC ($mode) tactical frame chevron",
                    fg = frameColors.chevronColor,
                    bg = cs.surfaceContainerHigh,
                    minRatio = chromeFloor,
                )
                checkContrast(
                    failures = failures,
                    label = "$tag HC ($mode) tactical frame sideChevron",
                    fg = frameColors.sideChevronColor,
                    bg = cs.surfaceContainerHigh,
                    minRatio = chromeFloor,
                )
                assertEquals(
                    "$tag HC ($mode) sideChevronColor must equal full-opacity chevronColor",
                    frameColors.chevronColor,
                    frameColors.sideChevronColor,
                )
            }
        }

        assertTrue(
            "Stargate chrome failed High Contrast (4.5:1 chrome / 7.0:1 text) across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun stargateDialogFooterRuleColorsMeetWcagAaAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val typography = Typography()
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val resolved = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val modal = modalChromeTokens(
                    pack = layout,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )
                val minRatio = ColorContrast.chromeFloor(highContrast)
                val mode = if (highContrast) "highContrast" else "standard"
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = modal.opaqueSurfaceRef,
                    highContrast = highContrast,
                )
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) dialog footer divider",
                    fg = tactical.divider,
                    bg = modal.opaqueSurfaceRef,
                    minRatio = minRatio,
                )
                checkContrast(
                    failures = failures,
                    label = "${palette.key} ($mode) dialog footer chevronActive",
                    fg = tactical.chevronActive,
                    bg = modal.opaqueSurfaceRef,
                    minRatio = minRatio,
                )
            }
        }

        assertTrue(
            "Stargate dialog footer rule failed WCAG 2.2 AA / high-contrast floors across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun stargateTelemetryCardColorsMeetContrastAgainstBothFillAndBackdropAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val resolved = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val backingSurface = resolved.cardContrastSurface.copy(alpha = 1f)
                val tag = "${palette.key} (hc=$highContrast)"

                // 1. Opaque telemetry card fill over cardContrastSurface
                val opaqueColors = resolveStargateTelemetryCardColors(
                    colorScheme = cs,
                    containerColor = cs.surfaceContainerLow,
                    backdropColor = backingSurface,
                    accentColor = cs.primary,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag opaque card border vs fill", opaqueColors.border, cs.surfaceContainerLow, chromeFloor)
                checkContrast(failures, "$tag opaque card border vs backdrop", opaqueColors.border, backingSurface, chromeFloor)
                checkContrast(failures, "$tag opaque card bracket vs fill", opaqueColors.bracket, cs.surfaceContainerLow, chromeFloor)
                checkContrast(failures, "$tag opaque card bracket vs backdrop", opaqueColors.bracket, backingSurface, chromeFloor)

                // 2. Translucent status-tinted fills (Lag Meter causes / bottleneck tiles / AvatarHealthSheet)
                val tints = listOf(
                    "warn" to AccessibleControlsDefaults.resolveTintedSurfaceColors(
                        parentSurface = backingSurface,
                        tintSource = extra.warn,
                        blendFraction = 0.14f,
                        highContrast = highContrast,
                    ),
                    "error" to AccessibleControlsDefaults.resolveTintedSurfaceColors(
                        parentSurface = backingSurface,
                        tintSource = cs.error,
                        blendFraction = 0.14f,
                        highContrast = highContrast,
                    ),
                )
                for ((tintLabel, tinted) in tints) {
                    val compositedFill = ColorContrast.compositeOver(tinted.containerColor, backingSurface)
                    for ((mode, explicitBorder) in listOf("explicit" to tinted.borderColor, "implicit" to null)) {
                        val cardColors = resolveStargateTelemetryCardColors(
                            colorScheme = cs,
                            containerColor = tinted.containerColor,
                            backdropColor = backingSurface,
                            accentColor = tinted.iconTint,
                            borderColor = explicitBorder,
                            highContrast = highContrast,
                        )
                        checkContrast(failures, "$tag $tintLabel $mode border vs fill", cardColors.border, compositedFill, chromeFloor)
                        checkContrast(failures, "$tag $tintLabel $mode border vs backdrop", cardColors.border, backingSurface, chromeFloor)
                        checkContrast(failures, "$tag $tintLabel $mode bracket vs fill", cardColors.bracket, compositedFill, chromeFloor)
                        checkContrast(failures, "$tag $tintLabel $mode bracket vs backdrop", cardColors.bracket, backingSurface, chromeFloor)
                    }
                }

                // 3. Transparent container / Unspecified backdrop fallback
                val fallbackColors = resolveStargateTelemetryCardColors(
                    colorScheme = cs,
                    containerColor = Color.Transparent,
                    backdropColor = Color.Unspecified,
                    accentColor = cs.primary,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag fallback border vs surface", fallbackColors.border, cs.surface, chromeFloor)
                checkContrast(failures, "$tag fallback bracket vs surface", fallbackColors.bracket, cs.surface, chromeFloor)
            }
        }

        assertTrue(
            "Stargate ThemedTelemetryCard contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun stargateDockedSheetTopBracketsAndChevronsMeetWcagAaAcrossAll64PalettesForPrimaryAndSecondaryAccents() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val typography = Typography()
        val failures = mutableListOf<String>()
        val secondaryRegressionPalettes = setOf("nouveau", "solarpunk", "vaulttec", "emerald")
        val verifiedSecondaryRegressions = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val resolved = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val minRatio = ColorContrast.chromeFloor(highContrast)
                val mode = if (highContrast) "highContrast" else "standard"

                for ((accentLabel, accentColor) in listOf("primary" to cs.primary, "secondary" to cs.secondary)) {
                    val tokens = modalChromeTokens(
                        pack = layout,
                        accentColor = accentColor,
                        colorScheme = cs,
                        typography = typography,
                        extra = extra,
                        resolvedLook = resolved,
                    )
                    for (hasTopDragHandle in listOf(false, true)) {
                        val handleMode = if (hasTopDragHandle) "withDragHandle" else "noDragHandle"
                        val resolvedSurface = resolveDockedSheetFrameSurfaceColors(
                            tokens = tokens,
                            hasTopDragHandle = hasTopDragHandle,
                        )
                        assertEquals(
                            "${palette.key} ($mode/$accentLabel/$handleMode) showChevronNotches must invert hasTopDragHandle",
                            !hasTopDragHandle,
                            resolvedSurface.showChevronNotches,
                        )
                        assertEquals(
                            "${palette.key} ($mode/$accentLabel/$handleMode) frameContainerColor must default to opaqueSurfaceRef",
                            tokens.opaqueSurfaceRef,
                            resolvedSurface.frameContainerColor,
                        )
                        val expectedTopSurface = if (!hasTopDragHandle) {
                            tokens.panelStyle.headerBackground.takeIf { it != Color.Unspecified && it != Color.Transparent }
                        } else {
                            null
                        }
                        assertEquals(
                            "${palette.key} ($mode/$accentLabel/$handleMode) topSurfaceColor mismatch",
                            expectedTopSurface,
                            resolvedSurface.topSurfaceColor,
                        )

                        val frameColors = resolveStargateTacticalFrameColors(
                            accentColor = accentColor,
                            containerColor = resolvedSurface.frameContainerColor,
                            colorScheme = cs,
                            topSurfaceColor = resolvedSurface.topSurfaceColor,
                            highContrast = highContrast,
                        )
                        val effectiveTopBg = resolvedSurface.topSurfaceColor?.let { topTint ->
                            if (topTint.alpha < 1f) {
                                ColorContrast.compositeOver(
                                    foreground = topTint,
                                    background = tokens.opaqueSurfaceRef.copy(alpha = 1f),
                                )
                            } else {
                                topTint
                            }
                        } ?: tokens.opaqueSurfaceRef

                        checkContrast(
                            failures = failures,
                            label = "${palette.key} ($mode/$accentLabel/$handleMode) docked sheet topBorder",
                            fg = frameColors.topBorderColor,
                            bg = effectiveTopBg,
                            minRatio = minRatio,
                        )
                        checkContrast(
                            failures = failures,
                            label = "${palette.key} ($mode/$accentLabel/$handleMode) docked sheet chevronNotch",
                            fg = frameColors.chevronColor,
                            bg = effectiveTopBg,
                            minRatio = minRatio,
                        )
                        checkContrast(
                            failures = failures,
                            label = "${palette.key} ($mode/$accentLabel/$handleMode) docked sheet bottomBorder",
                            fg = frameColors.bottomBorderColor,
                            bg = tokens.opaqueSurfaceRef,
                            minRatio = minRatio,
                        )

                        if (!highContrast && accentLabel == "secondary" && !hasTopDragHandle && palette.key in secondaryRegressionPalettes) {
                            assertNotNull(
                                "${palette.key} must derive non-null topSurfaceColor over 14% header tint",
                                resolvedSurface.topSurfaceColor,
                            )
                            verifiedSecondaryRegressions += palette.key
                        }
                    }

                    // Explicit overrides must be forwarded verbatim.
                    val customTop = cs.surfaceContainerHighest
                    val customContainer = cs.surfaceContainerHigh
                    val explicitSurface = resolveDockedSheetFrameSurfaceColors(
                        tokens = tokens,
                        hasTopDragHandle = true,
                        topSurfaceColor = customTop,
                        frameContainerColor = customContainer,
                    )
                    assertEquals(customTop, explicitSurface.topSurfaceColor)
                    assertEquals(customContainer, explicitSurface.frameContainerColor)
                    assertFalse(explicitSurface.showChevronNotches)
                }
            }
        }

        assertEquals(secondaryRegressionPalettes, verifiedSecondaryRegressions)
        assertTrue(
            "Stargate docked sheet top brackets / chevron notches failed WCAG 2.2 AA contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun worldDockedToolAccentColorMatchesSecondaryAndPrimaryDrawers() {
        val cs = buildLinkpointColorScheme(Palettes.byKey("nouveau"), LayoutPacks.STARGATE)
        assertEquals(
            cs.secondary,
            worldDockedToolAccentColor(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                camControlsExpanded = false,
                colorScheme = cs,
            ),
        )
        assertEquals(
            cs.secondary,
            worldDockedToolAccentColor(
                activeTool = ActiveWorldTool.POSER,
                camControlsExpanded = false,
                colorScheme = cs,
            ),
        )
        assertEquals(
            cs.primary,
            worldDockedToolAccentColor(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                camControlsExpanded = true,
                colorScheme = cs,
            ),
        )
        for (primaryTool in listOf(
            ActiveWorldTool.PLACES,
            ActiveWorldTool.QUICK_PREFS,
            ActiveWorldTool.AO,
            ActiveWorldTool.BUILD_STUDIO,
            ActiveWorldTool.NONE,
        )) {
            assertEquals(
                "Expected cs.primary for $primaryTool",
                cs.primary,
                worldDockedToolAccentColor(
                    activeTool = primaryTool,
                    camControlsExpanded = false,
                    colorScheme = cs,
                ),
            )
        }
    }

    private fun checkContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double = ColorContrast.WCAG_AA_CHROME,
    ) {
        if (fg.alpha < 1f) {
            failures += "$label: foreground color must be opaque (alpha=${fg.alpha})"
            return
        }
        val ratio = ColorContrast.contrastRatio(fg, bg.copy(alpha = 1f))
        if (ratio < minRatio) {
            failures += "$label: ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1"
        }
    }
}
