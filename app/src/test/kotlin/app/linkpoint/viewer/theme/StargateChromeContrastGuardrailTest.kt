package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.resolveStargateTelemetryCardColors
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
    fun stargateTelemetryCardColorsMeetContrastAgainstBothFillAndBackdropAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            for (highContrast in listOf(false, true)) {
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
