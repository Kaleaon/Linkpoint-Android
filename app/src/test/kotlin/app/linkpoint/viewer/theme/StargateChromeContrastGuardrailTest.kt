package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveDockedSheetStargateSurfaceColors
import app.linkpoint.viewer.ui.components.resolveStargateTacticalFrameColors
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.resolveStargateChevronStripColors
import app.linkpoint.viewer.ui.resolveStargateTabChromeColors
import org.junit.Assert.assertEquals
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

            // 3. Stargate chevron telemetry accent states over surfaceContainerLow, surfaceContainer, and panelSurface
            val chevronSurfaces = listOf(
                "surfaceContainerLow" to cs.surfaceContainerLow,
                "surfaceContainer" to cs.surfaceContainer,
                "panelSurface" to resolved.panelSurface,
            )
            for ((surfaceName, surface) in chevronSurfaces) {
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = surface,
                )
                checkContrast(failures, "$tag $surfaceName chevronActive", tactical.chevronActive, surface)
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

            // 4. Stargate header & desktop menu bar chevron strip colors
            for ((stripSurfaceName, stripSurface) in listOf(
                "surfaceContainerLow" to outerSurface,
                "surfaceContainer" to railInactiveSurface,
            )) {
                val stripColors = resolveStargateChevronStripColors(cs, surfaceBackground = stripSurface)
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
    fun stargateDockedSheetTopBracketsAndChevronsMeetWcagAaAcrossAll64PalettesForPrimaryAndSecondaryAccents() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val typography = Typography()
        val failures = mutableListOf<String>()
        val regressionPalettes = setOf("nouveau", "solarpunk", "vaulttec", "emerald")
        var checkedRegressionPalettes = 0

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            if (palette.key in regressionPalettes) {
                checkedRegressionPalettes++
            }

            for ((accentName, accentColor) in listOf("primary" to cs.primary, "secondary" to cs.secondary)) {
                val tokens = modalChromeTokens(
                    pack = layout,
                    accentColor = accentColor,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                    glassEnabled = true,
                )

                // Handleless docked sheet (e.g. trailing drawer / embedded header directly under top edge)
                val handlelessSurface = resolveDockedSheetStargateSurfaceColors(
                    tokens = tokens,
                    hasDragHandle = false,
                )
                assertEquals(
                    "${palette.key}/$accentName frameContainerColor must default to opaqueSurfaceRef",
                    tokens.opaqueSurfaceRef,
                    handlelessSurface.frameContainerColor,
                )
                val expectedHeaderBg = tokens.panelStyle.headerBackground
                    .takeIf { it != Color.Unspecified && it != Color.Transparent }
                assertEquals(
                    "${palette.key}/$accentName topSurfaceColor must default to panel headerBackground when no drag handle",
                    expectedHeaderBg,
                    handlelessSurface.topSurfaceColor,
                )
                val handlelessFrame = resolveStargateTacticalFrameColors(
                    accentColor = accentColor,
                    containerColor = handlelessSurface.frameContainerColor,
                    colorScheme = cs,
                    topSurfaceColor = handlelessSurface.topSurfaceColor,
                )
                val compositedTopBg = handlelessSurface.topSurfaceColor?.let { topBg ->
                    if (topBg.alpha < 1f) {
                        ColorContrast.compositeOver(
                            foreground = topBg,
                            background = handlelessSurface.frameContainerColor.copy(alpha = 1f),
                        )
                    } else {
                        topBg
                    }
                } ?: handlelessSurface.frameContainerColor.copy(alpha = 1f)

                checkContrast(
                    failures,
                    "${palette.key}/$accentName handleless topBorder over tinted header",
                    handlelessFrame.topBorderColor,
                    compositedTopBg,
                )
                checkContrast(
                    failures,
                    "${palette.key}/$accentName handleless chevronNotch over tinted header",
                    handlelessFrame.chevronColor,
                    compositedTopBg,
                )
                checkContrast(
                    failures,
                    "${palette.key}/$accentName handleless bottomBorder over container",
                    handlelessFrame.bottomBorderColor,
                    handlelessSurface.frameContainerColor,
                )

                // Drag-handle docked sheet: topSurfaceColor defaults to null so top brackets clamp against opaqueSurfaceRef
                val withHandleSurface = resolveDockedSheetStargateSurfaceColors(
                    tokens = tokens,
                    hasDragHandle = true,
                )
                assertEquals(
                    "${palette.key}/$accentName topSurfaceColor must default to null when drag handle is present",
                    null,
                    withHandleSurface.topSurfaceColor,
                )
                val withHandleFrame = resolveStargateTacticalFrameColors(
                    accentColor = accentColor,
                    containerColor = withHandleSurface.frameContainerColor,
                    colorScheme = cs,
                    topSurfaceColor = withHandleSurface.topSurfaceColor,
                )
                checkContrast(
                    failures,
                    "${palette.key}/$accentName dragHandle topBorder over container",
                    withHandleFrame.topBorderColor,
                    withHandleSurface.frameContainerColor,
                )
                checkContrast(
                    failures,
                    "${palette.key}/$accentName dragHandle bottomBorder over container",
                    withHandleFrame.bottomBorderColor,
                    withHandleSurface.frameContainerColor,
                )
            }
        }

        assertEquals("Expected all 4 secondary-accent regression palettes to be verified", 4, checkedRegressionPalettes)
        assertTrue(
            "Stargate docked sheet contrast failed WCAG 2.2 AA across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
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
