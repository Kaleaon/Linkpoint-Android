package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveCyberpunkCheckboxColors
import app.linkpoint.viewer.ui.components.resolveCyberpunkRadioColors
import app.linkpoint.viewer.ui.components.resolveCyberpunkSliderThumbColors
import app.linkpoint.viewer.ui.components.resolveCyberpunkSwitchColors
import app.linkpoint.viewer.ui.components.resolveCyberpunkTacticalFrameColors
import app.linkpoint.viewer.ui.components.resolveCyberpunkTelemetryCardColors
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarBackdropColor
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderColors
import app.linkpoint.viewer.ui.components.resolveHudSurfaceTopStripColor
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.resolveAdaptiveNavOverflowChevronTint
import app.linkpoint.viewer.ui.resolveAutopilotStripBorderColor
import app.linkpoint.viewer.ui.resolveCyberpunkFloaterTickColors
import app.linkpoint.viewer.ui.resolveCyberpunkRadarColors
import app.linkpoint.viewer.ui.resolveCyberpunkShellChromeColors
import app.linkpoint.viewer.ui.resolveFloaterSurfaceBorder
import app.linkpoint.viewer.ui.resolveHud2dSnapGridContrastColors
import app.linkpoint.viewer.ui.resolveNearbyChatToastBorder
import app.linkpoint.viewer.ui.resolveNearbyChatToastSurfaceAlpha
import app.linkpoint.viewer.ui.resolveShellTabBadgeColors
import app.linkpoint.viewer.ui.resolveSoundRadarContrastColors
import app.linkpoint.viewer.ui.resolveWorld3dHudSafeRectGuideColors
import app.linkpoint.viewer.ui.resolveWorldChatBarCyberpunkTickColor
import app.linkpoint.viewer.ui.resolveWorldChatBarSurfaceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.1 AA non-text (3.0:1) contrast guardrail for
 * Cyberpunk HUD chrome and shared [CardStyle.CHAMFER] tool panels:
 * 1. Checked and unchecked `SwitchControlStyle.CYBERPUNK_HUD` switch thumb/track/border tokens
 * 2. `CyberpunkShell` active tab border against both `activeTabContainer` and `surfaceContainerLowest`,
 *    plus `activeTabContent` (4.5:1) against `activeTabContainer`
 * 3. `CyberpunkShell` inactive tab border against `surfaceContainer`
 * 4. `CyberpunkShell` rail edge / compact merged rail header divider (`railDivider`) and
 *    top bar divider (`topBarDivider`) against their adjacent surfaces
 * 5. `CardStyle.CHAMFER` tool panel borders (both `LayoutPacks.CYBERPUNK` and `LayoutPacks.STARGATE`)
 * 6. `WorldChatBar` focused, unfocused, and toast-pill Cyberpunk corner ticks against their surface
 * 7. `SoundRadarOverlay` Cyberpunk octagonal perimeter, cardinal ticks, and diagonal ticks against their halos
 * 8. `RadarPlotCanvas` People radar Cyberpunk crosshair axes, octagonal perimeter, cardinal/diagonal ticks,
 *    and whisper/chat/shout polar rings against `resolved.tileSurface`
 * 9. `World3dHudSafeRectGuide` dashed safe-area frame and corner ticks against their halos
 * 10. `Hud2dSnapGridOverlay` outer frame, interior grid lines, corner ticks, and active snap crosshair against their halos
 * 11. `FloaterWindowFrame` focused, unfocused, and shaded Cyberpunk dual-zone corner ticks against titlebar and window surfaces
 * 12. `DesktopTaskbarWindowPill` (focused, open, minimized) and `DesktopTaskbarToggleButton` (active, inactive)
 *     borders against both their control container and the taskbar backdrop
 */
class CyberpunkChromeContrastGuardrailTest {

    @Test
    fun allCyberpunkChromePairsMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.CYBERPUNK
        val typography = Typography()
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            val shellChrome = resolveCyberpunkShellChromeColors(cs)
            val tag = palette.key

            // 1. Cyberpunk switch: checked & unchecked thumb vs track, plus unchecked border vs card surface
            val checkedSwitch = resolveCyberpunkSwitchColors(resolved, checked = true)
            assertEquals("$tag: checked switch track must use resolved.controlTrackOn", resolved.controlTrackOn, checkedSwitch.track)
            assertEquals("$tag: checked switch thumb must use resolved.controlThumbOn", resolved.controlThumbOn, checkedSwitch.thumb)
            checkContrast(failures, "$tag switch checked thumb/track", checkedSwitch.thumb, checkedSwitch.track)

            val uncheckedSwitch = resolveCyberpunkSwitchColors(resolved, checked = false)
            assertEquals("$tag: unchecked switch track must use resolved.controlTrackOff", resolved.controlTrackOff, uncheckedSwitch.track)
            assertEquals("$tag: unchecked switch thumb must use resolved.controlThumbOff", resolved.controlThumbOff, uncheckedSwitch.thumb)
            assertEquals("$tag: unchecked switch border must use resolved.controlBorder", resolved.controlBorder, uncheckedSwitch.border)
            checkContrast(failures, "$tag switch unchecked thumb/track", uncheckedSwitch.thumb, uncheckedSwitch.track)
            checkContrast(failures, "$tag switch unchecked border/cardSurface", uncheckedSwitch.border, resolved.cardSurface)

            // 2. CyberpunkShell active tab border vs inner fill and outer rail/bar backdrop, plus active tab content
            checkContrast(failures, "$tag active tab border (inner)", shellChrome.activeTabBorder, shellChrome.activeTabContainer)
            checkContrast(failures, "$tag active tab border (outer)", shellChrome.activeTabBorder, cs.surfaceContainerLowest)
            checkContrast(
                failures,
                "$tag active tab content",
                shellChrome.activeTabContent,
                shellChrome.activeTabContainer,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )

            // 3. CyberpunkShell inactive tab border, label, and icon vs surfaceContainer
            checkContrast(failures, "$tag inactive tab border", shellChrome.inactiveTabBorder, cs.surfaceContainer)
            checkContrast(
                failures,
                "$tag inactive tab label",
                shellChrome.inactiveTabLabel,
                cs.surfaceContainer,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            checkContrast(
                failures,
                "$tag inactive tab icon",
                shellChrome.inactiveTabIcon,
                cs.surfaceContainer,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )

            // 3b. CyberpunkShell header title and subtitle vs surfaceContainerLow, plus active unread badge
            checkContrast(
                failures,
                "$tag header title",
                shellChrome.headerTitle,
                cs.surfaceContainerLow,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            checkContrast(
                failures,
                "$tag header subtitle",
                shellChrome.headerSubtitle,
                cs.surfaceContainerLow,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            val activeBadge = resolveShellTabBadgeColors(
                colorScheme = cs,
                active = true,
                activeTabContainerColor = shellChrome.activeTabContainer,
            )
            checkContrast(
                failures,
                "$tag active unread badge container",
                activeBadge.container,
                shellChrome.activeTabContainer,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            checkContrast(
                failures,
                "$tag active unread badge content",
                activeBadge.content,
                activeBadge.container,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )

            // 4. CyberpunkShell rail edge, compact merged rail header, and top bar dividers vs adjacent surfaces
            checkContrast(failures, "$tag rail / compact header divider", shellChrome.railDivider, cs.surfaceContainerLowest)
            checkContrast(failures, "$tag top bar divider", shellChrome.topBarDivider, cs.surfaceContainerLow)

            // 5. Chamfered tool panel border (default primary accent and custom secondary accent)
            val defaultPanel = panelChromeStyle(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            val defaultBorder = requireNotNull(defaultPanel.border) { "$tag chamfer panel border must not be null" }
            assertEquals("$tag chamfer panel border width must remain 1.25.dp", 1.25.dp, defaultBorder.width)
            val defaultBorderColor = (defaultBorder.brush as SolidColor).value
            checkContrast(failures, "$tag chamfer panel border (primary)", defaultBorderColor, defaultPanel.containerColor)

            val customPanel = panelChromeStyle(
                pack = layout,
                accentColor = cs.secondary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            val customBorder = requireNotNull(customPanel.border) { "$tag custom chamfer panel border must not be null" }
            assertEquals("$tag custom chamfer panel border width must remain 1.25.dp", 1.25.dp, customBorder.width)
            val customBorderColor = (customBorder.brush as SolidColor).value
            checkContrast(failures, "$tag chamfer panel border (secondary)", customBorderColor, customPanel.containerColor)

            val panelAccents = listOf(
                "primary" to cs.primary,
                "secondary" to cs.secondary,
                "tertiary" to cs.tertiary,
                "error" to cs.error,
                "ok" to extra.ok,
                "warn" to extra.warn,
                "info" to extra.info,
            )
            for ((accentName, accentColor) in panelAccents) {
                val accentedPanel = panelChromeStyle(
                    pack = layout,
                    accentColor = accentColor,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )
                val compositedHeaderBg = ColorContrast.compositeOver(
                    foreground = accentedPanel.headerBackground,
                    background = accentedPanel.containerColor,
                )
                checkContrast(
                    failures,
                    "$tag chamfer panel header subtitle ($accentName)",
                    accentedPanel.headerSubtitleColor,
                    compositedHeaderBg,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
            }

            // 6. WorldChatBar Cyberpunk corner ticks (focused, unfocused, and nearby toast pill)
            val focusedChatSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = layout.navChrome,
                look = resolved,
                inputFocused = true,
                glassEnabled = false,
            )
            val focusedTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = focusedChatSurface.containerColor,
                inputFocused = true,
            )
            checkContrast(failures, "$tag chat bar corner ticks (focused)", focusedTick, focusedChatSurface.containerColor)

            val unfocusedChatSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = layout.navChrome,
                look = resolved,
                inputFocused = false,
                glassEnabled = false,
            )
            val unfocusedTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = unfocusedChatSurface.containerColor,
                inputFocused = false,
            )
            checkContrast(failures, "$tag chat bar corner ticks (unfocused)", unfocusedTick, unfocusedChatSurface.containerColor)

            val pillTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = resolved.panelSurface,
                inputFocused = false,
            )
            checkContrast(failures, "$tag chat toast pill corner ticks", pillTick, resolved.panelSurface)

            // 7. SoundRadarOverlay Cyberpunk octagonal perimeter and 8 radial ticks vs dual-layer halos
            val radarColors = resolveSoundRadarContrastColors(cs, extra)
            checkContrast(failures, "$tag sound radar cyberpunk perimeter", radarColors.cyberpunkPerimeter, radarColors.cyberpunkPerimeterHalo)
            checkContrast(failures, "$tag sound radar cyberpunk cardinal tick", radarColors.cyberpunkCardinalTick, radarColors.cyberpunkTickHalo)
            checkContrast(failures, "$tag sound radar cyberpunk diagonal tick", radarColors.cyberpunkDiagonalTick, radarColors.cyberpunkTickHalo)

            // 8. People radar Cyberpunk wireframe strokes vs tileSurface
            val peopleRadarColors = resolveCyberpunkRadarColors(
                primary = cs.primary,
                secondary = cs.secondary,
                tertiary = cs.tertiary,
                okColor = extra.ok,
                radarSurfaceColor = resolved.tileSurface,
            )
            checkContrast(failures, "$tag people radar cyberpunk crosshair", peopleRadarColors.crosshair, resolved.tileSurface)
            checkContrast(failures, "$tag people radar cyberpunk perimeter", peopleRadarColors.perimeter, resolved.tileSurface)
            checkContrast(failures, "$tag people radar cyberpunk cardinal tick", peopleRadarColors.cardinalTick, resolved.tileSurface)
            checkContrast(failures, "$tag people radar cyberpunk diagonal tick", peopleRadarColors.diagonalTick, resolved.tileSurface)
            checkContrast(failures, "$tag people radar cyberpunk whisper ring", peopleRadarColors.whisperRing, resolved.tileSurface)
            checkContrast(failures, "$tag people radar cyberpunk chat ring", peopleRadarColors.chatRing, resolved.tileSurface)
            checkContrast(failures, "$tag people radar cyberpunk shout ring", peopleRadarColors.shoutRing, resolved.tileSurface)

            // 9. World3dHudSafeRectGuide dashed frame and corner ticks vs dual-layer halos
            val safeRectColors = resolveWorld3dHudSafeRectGuideColors(cs, extra)
            checkContrast(failures, "$tag 3d hud safe rect guide frame", safeRectColors.guideFrame, safeRectColors.guideFrameHalo)
            checkContrast(failures, "$tag 3d hud safe rect corner tick", safeRectColors.cornerTick, safeRectColors.cornerTickHalo)

            // 10. Hud2dSnapGridOverlay outer frame, interior grid, corner ticks, and active snap crosshair vs dual-layer halos
            val snapGridColors = resolveHud2dSnapGridContrastColors(cs, extra)
            checkContrast(failures, "$tag 2d snap grid outer frame", snapGridColors.outerGuide, snapGridColors.outerGuideHalo)
            checkContrast(failures, "$tag 2d snap grid interior line", snapGridColors.gridLine, snapGridColors.gridLineHalo)
            checkContrast(failures, "$tag 2d snap grid corner tick", snapGridColors.cornerTick, snapGridColors.cornerTickHalo)
            checkContrast(failures, "$tag 2d snap grid active snap crosshair", snapGridColors.activeSnap, snapGridColors.activeSnapHalo)

            // 11. FloaterWindowFrame Cyberpunk dual-zone corner ticks (focused, unfocused, and shaded)
            for (isFocused in listOf(true, false)) {
                val focusLabel = if (isFocused) "focused" else "unfocused"

                val unshadedChrome = LookResolver.resolveFloaterChrome(
                    layout = layout,
                    colorScheme = cs,
                    isActive = isFocused,
                    isShaded = false,
                )
                val unshadedTitleBarBg = ColorContrast.compositeOver(
                    foreground = unshadedChrome.titleBarBackground,
                    background = unshadedChrome.windowSurface.copy(alpha = 1f),
                )
                val unshadedTicks = resolveCyberpunkFloaterTickColors(
                    colorScheme = cs,
                    windowSurface = unshadedChrome.windowSurface,
                    titleBarBackground = unshadedChrome.titleBarBackground,
                    isFocused = isFocused,
                    shaded = false,
                )
                checkContrast(failures, "$tag floater $focusLabel top ticks", unshadedTicks.topColor, unshadedTitleBarBg)
                checkContrast(failures, "$tag floater $focusLabel bottom ticks", unshadedTicks.bottomColor, unshadedChrome.windowSurface)

                val shadedChrome = LookResolver.resolveFloaterChrome(
                    layout = layout,
                    colorScheme = cs,
                    isActive = isFocused,
                    isShaded = true,
                )
                val shadedTitleBarBg = ColorContrast.compositeOver(
                    foreground = shadedChrome.titleBarBackground,
                    background = shadedChrome.windowSurface.copy(alpha = 1f),
                )
                val shadedTicks = resolveCyberpunkFloaterTickColors(
                    colorScheme = cs,
                    windowSurface = shadedChrome.windowSurface,
                    titleBarBackground = shadedChrome.titleBarBackground,
                    isFocused = isFocused,
                    shaded = true,
                )
                checkContrast(failures, "$tag floater $focusLabel shaded top ticks", shadedTicks.topColor, shadedTitleBarBg)
                checkContrast(failures, "$tag floater $focusLabel shaded bottom ticks", shadedTicks.bottomColor, shadedTitleBarBg)
            }

            // 12. DesktopTaskbarWindowPill (focused, open, minimized) and DesktopTaskbarToggleButton (active, inactive) borders
            val taskbarBackdrop = resolveDesktopTaskbarBackdropColor(
                colorScheme = cs,
                surfaceTreatment = resolved.surfaceTreatment,
                isSharpBevel = LookResolver.isSharpBevel(layout),
                glassEnabled = false,
            )
            val focusedPillChrome = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.primaryContainer,
                taskbarBackdrop = taskbarBackdrop,
                isActive = true,
                isMinimized = false,
            )
            checkContrast(failures, "$tag taskbar pill focused border (inner)", focusedPillChrome.borderColor, focusedPillChrome.containerColor)
            checkContrast(failures, "$tag taskbar pill focused border (backdrop)", focusedPillChrome.borderColor, taskbarBackdrop)

            val openPillChrome = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerHigh,
                taskbarBackdrop = taskbarBackdrop,
                isActive = false,
                isMinimized = false,
            )
            checkContrast(failures, "$tag taskbar pill open border (inner)", openPillChrome.borderColor, openPillChrome.containerColor)
            checkContrast(failures, "$tag taskbar pill open border (backdrop)", openPillChrome.borderColor, taskbarBackdrop)

            val minimizedPillChrome = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                taskbarBackdrop = taskbarBackdrop,
                isActive = false,
                isMinimized = true,
            )
            checkContrast(failures, "$tag taskbar pill minimized border (inner)", minimizedPillChrome.borderColor, minimizedPillChrome.containerColor)
            checkContrast(failures, "$tag taskbar pill minimized border (backdrop)", minimizedPillChrome.borderColor, taskbarBackdrop)

            val activeToggleChrome = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.primaryContainer,
                taskbarBackdrop = taskbarBackdrop,
                isActive = true,
            )
            checkContrast(failures, "$tag taskbar toggle active border (inner)", activeToggleChrome.borderColor, activeToggleChrome.containerColor)
            checkContrast(failures, "$tag taskbar toggle active border (backdrop)", activeToggleChrome.borderColor, taskbarBackdrop)

            val inactiveToggleChrome = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerHigh,
                taskbarBackdrop = taskbarBackdrop,
                isActive = false,
            )
            checkContrast(failures, "$tag taskbar toggle inactive border (inner)", inactiveToggleChrome.borderColor, inactiveToggleChrome.containerColor)
            checkContrast(failures, "$tag taskbar toggle inactive border (backdrop)", inactiveToggleChrome.borderColor, taskbarBackdrop)
        }

        assertTrue(
            "Cyberpunk HUD chrome failed WCAG 2.1 AA non-text contrast (3.0:1) across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun stargateCommandChamferPanelsMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val typography = Typography()
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            val panel = panelChromeStyle(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            assertNull(
                "${palette.key} stargate panel must omit duplicate outer Surface border",
                panel.border,
            )
            val tactical = stargateTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = panel.containerColor,
                highContrast = false,
            )
            checkContrast(failures, "${palette.key} stargate tactical frame border", tactical.border, panel.containerColor)
            checkContrast(failures, "${palette.key} stargate tactical frame chevron", tactical.chevronActive, panel.containerColor)

            val panelAccents = listOf(
                "primary" to cs.primary,
                "secondary" to cs.secondary,
                "tertiary" to cs.tertiary,
                "error" to cs.error,
                "ok" to extra.ok,
                "warn" to extra.warn,
                "info" to extra.info,
            )
            for ((accentName, accentColor) in panelAccents) {
                val accentedPanel = panelChromeStyle(
                    pack = layout,
                    accentColor = accentColor,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )
                val compositedHeaderBg = ColorContrast.compositeOver(
                    foreground = accentedPanel.headerBackground,
                    background = accentedPanel.containerColor,
                )
                checkContrast(
                    failures,
                    "${palette.key} stargate chamfer panel header subtitle ($accentName)",
                    accentedPanel.headerSubtitleColor,
                    compositedHeaderBg,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
            }
        }

        assertTrue(
            "Stargate Command chamfered panels failed WCAG 2.1 AA contrast:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun standardModeChamferPanelHeadersMeetWcagAaOverBlackAndWhiteViewportsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()
        val failures = mutableListOf<String>()
        val chamferLayouts = listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)

        for (baseLayout in chamferLayouts) {
            for (palette in Palettes.ALL) {
                for (oledVoid in listOf(false, true)) {
                    val layout = baseLayout.copy(useVoidBackground = oledVoid)
                    val cs = buildLinkpointColorScheme(palette, layout, highContrast = false)
                    val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = false)
                    val resolved = LookResolver.resolve(layout, cs, extra, highContrast = false)
                    val mode = if (oledVoid) "void" else "std"
                    val tag = "${layout.key}/${palette.key}[$mode]"

                    val panelAccents = listOf(
                        "primary" to cs.primary,
                        "secondary" to cs.secondary,
                        "tertiary" to cs.tertiary,
                        "error" to cs.error,
                        "ok" to extra.ok,
                        "warn" to extra.warn,
                        "info" to extra.info,
                    )

                    for ((accentName, accentColor) in panelAccents) {
                        val (headerFg, headerBg) = LookResolver.headerColorsFor(
                            layout = layout,
                            accentColor = accentColor,
                            colorScheme = cs,
                            extra = extra,
                            highContrast = false,
                        )
                        val expectedOpaqueBg = ColorContrast.blend(cs.surfaceContainerLow, accentColor, 0.14f)
                        assertEquals("$tag headerColorsFor($accentName) opaque bg ref must remain unchanged", expectedOpaqueBg, headerBg)

                        val panel = panelChromeStyle(
                            pack = layout,
                            accentColor = accentColor,
                            colorScheme = cs,
                            typography = typography,
                            extra = extra,
                            resolvedLook = resolved,
                        )
                        val panelSurface = cs.surfaceContainerLow.copy(alpha = 0.95f)
                        val headerTint = accentColor.copy(alpha = 0.14f)
                        val headerOverBlack = ColorContrast.compositeOver(
                            foreground = headerTint,
                            background = ColorContrast.compositeOver(panelSurface, Color.Black),
                        )
                        val headerOverWhite = ColorContrast.compositeOver(
                            foreground = headerTint,
                            background = ColorContrast.compositeOver(panelSurface, Color.White),
                        )

                        for ((backdropName, backdrop) in listOf(
                            "opaque" to headerBg,
                            "black" to headerOverBlack,
                            "white" to headerOverWhite,
                        )) {
                            checkContrast(
                                failures,
                                "$tag headerColorsFor($accentName) vs $backdropName",
                                headerFg,
                                backdrop,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                            checkContrast(
                                failures,
                                "$tag panel titleColor($accentName) vs $backdropName",
                                panel.titleColor,
                                backdrop,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                            checkContrast(
                                failures,
                                "$tag panel headerSubtitleColor($accentName) vs $backdropName",
                                panel.headerSubtitleColor,
                                backdrop,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                            checkContrast(
                                failures,
                                "$tag panel closeIconTint($accentName) vs $backdropName",
                                panel.closeIconTint,
                                backdrop,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                        }
                    }
                }
            }
        }

        assertTrue(
            "Standard-mode chamfered panel headers failed WCAG 2.1 AA contrast over black/white viewports:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun previouslyFailingRegressionPalettesNowExceedChromeFloor() {
        val layout = LayoutPacks.CYBERPUNK
        val typography = Typography()
        val regressionPalettes = listOf(
            "deep",
            "retro_os",
            "noir",
            "cyberv",
            "vaporwave",
            "cyber_ice",
            "aero",
            "paper",
            "solarpunk",
            "liquid_glass",
            "royals",
            "amber",
            "midcentury",
            "pipboy",
            "cassette",
            "charcoal",
            "bauhaus",
        )

        for (paletteKey in regressionPalettes) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            val checkedSwitch = resolveCyberpunkSwitchColors(resolved, checked = true)
            val shellChrome = resolveCyberpunkShellChromeColors(cs)
            val panel = panelChromeStyle(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            val panelBorderColor = (panel.border!!.brush as SolidColor).value

            assertTrue(
                "$paletteKey checked switch thumb contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(checkedSwitch.thumb, checkedSwitch.track) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey active tab border inner contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(shellChrome.activeTabBorder, shellChrome.activeTabContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey active tab border outer contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(shellChrome.activeTabBorder, cs.surfaceContainerLowest) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey active tab content contrast must be >= 4.5:1",
                ColorContrast.contrastRatio(shellChrome.activeTabContent, shellChrome.activeTabContainer) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "$paletteKey inactive tab border contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(shellChrome.inactiveTabBorder, cs.surfaceContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey inactive tab label contrast must be >= 4.5:1",
                ColorContrast.contrastRatio(shellChrome.inactiveTabLabel, cs.surfaceContainer) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "$paletteKey inactive tab icon contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(shellChrome.inactiveTabIcon, cs.surfaceContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey header title contrast must be >= 4.5:1",
                ColorContrast.contrastRatio(shellChrome.headerTitle, cs.surfaceContainerLow) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "$paletteKey header subtitle contrast must be >= 4.5:1",
                ColorContrast.contrastRatio(shellChrome.headerSubtitle, cs.surfaceContainerLow) >= ColorContrast.WCAG_AA_TEXT,
            )
            val activeBadge = resolveShellTabBadgeColors(
                colorScheme = cs,
                active = true,
                activeTabContainerColor = shellChrome.activeTabContainer,
            )
            assertTrue(
                "$paletteKey active unread badge container contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(activeBadge.container, shellChrome.activeTabContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey active unread badge content contrast must be >= 4.5:1",
                ColorContrast.contrastRatio(activeBadge.content, activeBadge.container) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertEquals(
                "$paletteKey compact/rail divider must be opaque",
                1f,
                shellChrome.railDivider.alpha,
                0f,
            )
            assertTrue(
                "$paletteKey rail / compact header divider contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(shellChrome.railDivider, cs.surfaceContainerLowest) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey chamfer panel border contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(panelBorderColor, panel.containerColor.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )

            val chatSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = layout.navChrome,
                look = resolved,
                inputFocused = true,
                glassEnabled = false,
            )
            val focusedChatTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = chatSurface.containerColor,
                inputFocused = true,
            )
            val unfocusedChatTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = chatSurface.containerColor,
                inputFocused = false,
            )
            assertTrue(
                "$paletteKey chat bar focused corner tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(focusedChatTick, chatSurface.containerColor.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey chat bar unfocused corner tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(unfocusedChatTick, chatSurface.containerColor.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )

            val radarColors = resolveSoundRadarContrastColors(cs, extra)
            assertTrue(
                "$paletteKey sound radar cyberpunk perimeter contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(radarColors.cyberpunkPerimeter, radarColors.cyberpunkPerimeterHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey sound radar cyberpunk cardinal tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(radarColors.cyberpunkCardinalTick, radarColors.cyberpunkTickHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey sound radar cyberpunk diagonal tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(radarColors.cyberpunkDiagonalTick, radarColors.cyberpunkTickHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )

            val peopleRadarColors = resolveCyberpunkRadarColors(
                primary = cs.primary,
                secondary = cs.secondary,
                tertiary = cs.tertiary,
                okColor = extra.ok,
                radarSurfaceColor = resolved.tileSurface,
            )
            val opaqueTileSurface = resolved.tileSurface.copy(alpha = 1f)
            val peopleRadarStrokes = listOf(
                "crosshair" to peopleRadarColors.crosshair,
                "perimeter" to peopleRadarColors.perimeter,
                "cardinal tick" to peopleRadarColors.cardinalTick,
                "diagonal tick" to peopleRadarColors.diagonalTick,
                "whisper ring" to peopleRadarColors.whisperRing,
                "chat ring" to peopleRadarColors.chatRing,
                "shout ring" to peopleRadarColors.shoutRing,
            )
            for ((strokeName, strokeColor) in peopleRadarStrokes) {
                assertEquals(
                    "$paletteKey people radar cyberpunk $strokeName must be opaque",
                    1f,
                    strokeColor.alpha,
                    0f,
                )
                assertTrue(
                    "$paletteKey people radar cyberpunk $strokeName contrast must be >= 3.0:1",
                    ColorContrast.contrastRatio(strokeColor, opaqueTileSurface) >= ColorContrast.WCAG_AA_CHROME,
                )
            }

            val safeRectColors = resolveWorld3dHudSafeRectGuideColors(cs, extra)
            assertEquals("$paletteKey 3d hud safe rect guide frame must be opaque", 1f, safeRectColors.guideFrame.alpha, 0f)
            assertEquals("$paletteKey 3d hud safe rect corner tick must be opaque", 1f, safeRectColors.cornerTick.alpha, 0f)
            assertTrue(
                "$paletteKey 3d hud safe rect guide frame contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(safeRectColors.guideFrame, safeRectColors.guideFrameHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey 3d hud safe rect corner tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(safeRectColors.cornerTick, safeRectColors.cornerTickHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )

            val snapGridColors = resolveHud2dSnapGridContrastColors(cs, extra)
            assertEquals("$paletteKey 2d snap grid outer frame must be opaque", 1f, snapGridColors.outerGuide.alpha, 0f)
            assertEquals("$paletteKey 2d snap grid interior line must be opaque", 1f, snapGridColors.gridLine.alpha, 0f)
            assertEquals("$paletteKey 2d snap grid corner tick must be opaque", 1f, snapGridColors.cornerTick.alpha, 0f)
            assertEquals("$paletteKey 2d snap grid active snap crosshair must be opaque", 1f, snapGridColors.activeSnap.alpha, 0f)
            assertTrue(
                "$paletteKey 2d snap grid outer frame contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(snapGridColors.outerGuide, snapGridColors.outerGuideHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey 2d snap grid interior line contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(snapGridColors.gridLine, snapGridColors.gridLineHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey 2d snap grid corner tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(snapGridColors.cornerTick, snapGridColors.cornerTickHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey 2d snap grid active snap crosshair contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(snapGridColors.activeSnap, snapGridColors.activeSnapHalo.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )

            val focusedFloaterChrome = LookResolver.resolveFloaterChrome(
                layout = layout,
                colorScheme = cs,
                isActive = true,
                isShaded = false,
            )
            val focusedTitleBarBg = ColorContrast.compositeOver(
                foreground = focusedFloaterChrome.titleBarBackground,
                background = focusedFloaterChrome.windowSurface.copy(alpha = 1f),
            )
            val focusedFloaterTicks = resolveCyberpunkFloaterTickColors(
                colorScheme = cs,
                windowSurface = focusedFloaterChrome.windowSurface,
                titleBarBackground = focusedFloaterChrome.titleBarBackground,
                isFocused = true,
                shaded = false,
            )
            assertEquals("$paletteKey floater focused top tick must be opaque", 1f, focusedFloaterTicks.topColor.alpha, 0f)
            assertEquals("$paletteKey floater focused bottom tick must be opaque", 1f, focusedFloaterTicks.bottomColor.alpha, 0f)
            assertTrue(
                "$paletteKey floater focused top tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(focusedFloaterTicks.topColor, focusedTitleBarBg) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey floater focused bottom tick contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(focusedFloaterTicks.bottomColor, focusedFloaterChrome.windowSurface.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )

            val taskbarBackdrop = resolveDesktopTaskbarBackdropColor(
                colorScheme = cs,
                surfaceTreatment = resolved.surfaceTreatment,
                isSharpBevel = LookResolver.isSharpBevel(layout),
                glassEnabled = false,
            )
            val focusedPillChrome = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.primaryContainer,
                taskbarBackdrop = taskbarBackdrop,
                isActive = true,
                isMinimized = false,
            )
            val minimizedPillChrome = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                taskbarBackdrop = taskbarBackdrop,
                isActive = false,
                isMinimized = true,
            )
            assertEquals("$paletteKey taskbar focused pill border must be opaque", 1f, focusedPillChrome.borderColor.alpha, 0f)
            assertEquals("$paletteKey taskbar minimized pill border must be opaque", 1f, minimizedPillChrome.borderColor.alpha, 0f)
            assertTrue(
                "$paletteKey taskbar focused pill border inner contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(focusedPillChrome.borderColor, focusedPillChrome.containerColor.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey taskbar focused pill border backdrop contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(focusedPillChrome.borderColor, taskbarBackdrop.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey taskbar minimized pill border inner contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(minimizedPillChrome.borderColor, minimizedPillChrome.containerColor.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$paletteKey taskbar minimized pill border backdrop contrast must be >= 3.0:1",
                ColorContrast.contrastRatio(minimizedPillChrome.borderColor, taskbarBackdrop.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun alreadyPassingPalettesPreserveUnmodifiedActiveTabTokens() {
        val layout = LayoutPacks.CYBERPUNK
        var unchangedCount = 0

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val shellChrome = resolveCyberpunkShellChromeColors(cs)
            val singleSurfaceBorder = ColorContrast.ensureMinContrast(
                cs.primary,
                cs.primaryContainer,
                ColorContrast.WCAG_AA_CHROME,
            )
            val passesBothUnchanged =
                ColorContrast.contrastRatio(singleSurfaceBorder, cs.primaryContainer) >= ColorContrast.WCAG_AA_CHROME &&
                    ColorContrast.contrastRatio(singleSurfaceBorder, cs.surfaceContainerLowest) >= ColorContrast.WCAG_AA_CHROME

            if (passesBothUnchanged) {
                unchangedCount++
                assertEquals("${palette.key} must preserve single-surface activeTabBorder", singleSurfaceBorder, shellChrome.activeTabBorder)
                assertEquals("${palette.key} must preserve cs.primaryContainer", cs.primaryContainer, shellChrome.activeTabContainer)
                assertEquals("${palette.key} must preserve cs.onPrimaryContainer", cs.onPrimaryContainer, shellChrome.activeTabContent)
            }
        }

        assertTrue("Most canonical palettes should stay on the unmodified fast path (was $unchangedCount)", unchangedCount >= 50)
    }

    @Test
    fun worldHudOverlayBordersAndMacroStripHintMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.CYBERPUNK
        val terminalLayout = LayoutPacks.TERMINAL
        val backdrops = listOf("black" to Color.Black, "white" to Color.White)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            val tag = palette.key

            assertEquals("$tag CYBERPUNK hudOverlayBorderAlpha must be opaque", 1.0f, resolved.hudOverlayBorderAlpha, 0.0001f)
            assertEquals("$tag CYBERPUNK hudBannerBorderAlpha must be opaque", 1.0f, resolved.hudBannerBorderAlpha, 0.0001f)
            assertTrue(
                "$tag CYBERPUNK hudMacroStripSurfaceAlpha (${resolved.hudMacroStripSurfaceAlpha}) must be >= $HUD_OVERLAY_SURFACE_ALPHA",
                resolved.hudMacroStripSurfaceAlpha >= HUD_OVERLAY_SURFACE_ALPHA,
            )

            val terminalCs = buildLinkpointColorScheme(palette, terminalLayout)
            val terminalExtra = buildLinkpointExtraColors(palette, terminalLayout)
            val terminalResolved = LookResolver.resolve(terminalLayout, terminalCs, terminalExtra)
            assertEquals("$tag TERMINAL wireframe hudOverlayBorderAlpha must be opaque", 1.0f, terminalResolved.hudOverlayBorderAlpha, 0.0001f)
            assertEquals("$tag TERMINAL wireframe hudBannerBorderAlpha must be opaque", 1.0f, terminalResolved.hudBannerBorderAlpha, 0.0001f)
            assertTrue(
                "$tag TERMINAL wireframe hudMacroStripSurfaceAlpha (${terminalResolved.hudMacroStripSurfaceAlpha}) must be >= $HUD_OVERLAY_SURFACE_ALPHA",
                terminalResolved.hudMacroStripSurfaceAlpha >= HUD_OVERLAY_SURFACE_ALPHA,
            )

            val hudSurface = cs.hudOverlaySurface(resolved)
            val hopPillSurface = cs.surfaceContainerHigh.copy(alpha = resolved.hudOverlaySurfaceAlpha)
            val macroStripSurface = cs.surfaceContainer.copy(alpha = resolved.hudMacroStripSurfaceAlpha)
            val adjustBannerSurface = cs.surfaceContainer.copy(alpha = resolved.hudBannerSurfaceAlpha)
            val tertiaryBannerSurface = cs.opaqueContainerColors(ContainerTone.TERTIARY).container
            val secondaryResumeSurface = cs.opaqueContainerColors(ContainerTone.SECONDARY).container

            val hudBorderPairs = mutableListOf<Triple<String, Color, Color>>(
                // 1. HopItineraryHudPill
                Triple(
                    "HopItineraryHudPill border",
                    cs.hudOverlayBorderColor(resolved, cs.primary, surfaceBackground = hopPillSurface),
                    hopPillSurface,
                ),
                // 2. HudMacroStripOverlay
                Triple(
                    "HudMacroStripOverlay border",
                    cs.hudOverlayBorderColor(resolved, surfaceBackground = macroStripSurface),
                    macroStripSurface,
                ),
                // 3. WorldModeBanners (HudAdjustModeBanner)
                Triple(
                    "HudAdjustModeBanner border",
                    cs.hudOverlayBorderColor(resolved, minAlpha = resolved.hudBannerBorderAlpha, surfaceBackground = adjustBannerSurface),
                    adjustBannerSurface,
                ),
                // 4. WorldModeBanners (RenderFallbackModeBanner & DiagnosticPickModeBanner)
                Triple(
                    "RenderFallbackModeBanner border",
                    cs.hudOverlayBorderColor(resolved, cs.tertiary, surfaceBackground = tertiaryBannerSurface),
                    tertiaryBannerSurface,
                ),
                // 5. WorldStatusBanners (WorldFrozenBanner & WorldQuickTouchBanner)
                Triple(
                    "WorldStatusBanners container border",
                    cs.hudOverlayBorderColor(resolved, minAlpha = resolved.hudBannerBorderAlpha, surfaceBackground = hudSurface),
                    hudSurface,
                ),
                // 6. WorldStatusBanners (WorldFrozenBanner resume button on secondaryContainer)
                Triple(
                    "WorldFrozenBanner resume border",
                    cs.hudOverlayBorderColor(resolved, cs.secondary, surfaceBackground = secondaryResumeSurface),
                    secondaryResumeSurface,
                ),
                // 7. WorldDockedOverlayBand (Stand button on tertiaryContainer)
                Triple(
                    "WorldDockedOverlayBand stand border",
                    cs.hudOverlayBorderColor(resolved, cs.tertiary, surfaceBackground = tertiaryBannerSurface),
                    tertiaryBannerSurface,
                ),
                // 8. WorldStatsOverlay
                Triple(
                    "WorldStatsOverlay border",
                    cs.hudOverlayBorderColor(resolved, surfaceBackground = hudSurface),
                    hudSurface,
                ),
                // 9. WorldMovementPadOverlay (active primaryContainer, inactive hudOverlaySurface, RLVA badge surfaceContainerHigh)
                Triple(
                    "WorldMovementPadOverlay active border (primaryContainer)",
                    cs.hudOverlayBorderColor(resolved, cs.primary, surfaceBackground = cs.primaryContainer),
                    cs.primaryContainer,
                ),
                Triple(
                    "WorldMovementPadOverlay inactive border (hudOverlaySurface)",
                    cs.hudOverlayBorderColor(resolved, surfaceBackground = hudSurface),
                    hudSurface,
                ),
                Triple(
                    "WorldMovementPadOverlay RLVA badge border (surfaceContainerHigh)",
                    cs.hudOverlayBorderColor(resolved, surfaceBackground = cs.surfaceContainerHigh),
                    cs.surfaceContainerHigh,
                ),
            )

            // 10. WorldChatBar nearby chat toasts for ages 0, 1, 2+
            val toastAges = listOf(0 to 0.55f, 1 to 0.45f, 2 to 0.35f)
            for ((age, legacyAlpha) in toastAges) {
                val toastSurfaceAlpha = resolveNearbyChatToastSurfaceAlpha(layout, resolved, ageFromNewest = age)
                val toastSurface = resolved.panelSurface.copy(alpha = toastSurfaceAlpha)
                val toastBorder = requireNotNull(
                    resolveNearbyChatToastBorder(
                        pack = layout,
                        look = resolved,
                        borderAlpha = legacyAlpha,
                        surfaceBackground = toastSurface,
                    ),
                ) { "$tag nearby chat toast age=$age border must not be null" }
                val toastBorderColor = (toastBorder.brush as SolidColor).value
                hudBorderPairs += Triple("WorldChatBar toast border (age=$age)", toastBorderColor, toastSurface)
            }

            for ((backdropName, backdrop) in backdrops) {
                for ((label, borderColor, backingSurface) in hudBorderPairs) {
                    val compositedBg = ColorContrast.compositeOver(backingSurface, backdrop)
                    val compositedBorder = ColorContrast.compositeOver(borderColor, compositedBg)
                    val ratio = ColorContrast.contrastRatio(compositedBorder, compositedBg)
                    if (borderColor.alpha < 1f) {
                        failures += "$tag ($backdropName) $label: border must be opaque (alpha=${borderColor.alpha})"
                    } else if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag ($backdropName) $label: ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                // HudMacroStripOverlay hint text (onSurfaceVariant) must meet >= 4.5:1 WCAG AA text contrast
                val compositedMacroBg = ColorContrast.compositeOver(macroStripSurface, backdrop)
                val hintRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, compositedMacroBg)
                if (hintRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$tag ($backdropName) HudMacroStripOverlay hint text: ${"%.2f".format(hintRatio)}:1 < 4.5:1"
                }
            }
        }

        assertTrue(
            "Cyberpunk world HUD overlay borders or macro strip hint text failed WCAG 2.1 AA across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun worldMinimapAutopilotStripMeetsWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.CYBERPUNK
        val failures = mutableListOf<String>()
        val regressionPalettes = setOf("stargate_sg1", "material_design_dark", "lcars_tng", "cobalt")
        val checkedRegressionPalettes = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val tag = palette.key
            val container = cs.tertiaryContainer

            val tactical = cyberpunkTacticalColors(
                colorScheme = cs,
                accentColor = cs.tertiary,
                surfaceBackground = container,
            )
            val borderColor = resolveAutopilotStripBorderColor(cs)
            val topStripColor = resolveHudSurfaceTopStripColor(
                accentColor = cs.tertiary,
                surfaceBackground = container,
            )

            checkContrast(failures, "$tag autopilot strip cyberpunk corner ticks", tactical.tick, container)
            checkContrast(failures, "$tag autopilot strip borderOverride", borderColor, container)
            checkContrast(failures, "$tag autopilot strip topStripHeight accent bar", topStripColor, container)

            if (tag in regressionPalettes) {
                checkedRegressionPalettes += tag
                assertTrue(
                    "$tag autopilot ticks contrast must be >= 3.0:1",
                    ColorContrast.contrastRatio(tactical.tick, container.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$tag autopilot border contrast must be >= 3.0:1",
                    ColorContrast.contrastRatio(borderColor, container.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$tag autopilot top strip contrast must be >= 3.0:1",
                    ColorContrast.contrastRatio(topStripColor, container.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }

        assertEquals(regressionPalettes, checkedRegressionPalettes)
        assertTrue(
            "WorldMinimapOverlay autopilot strip failed WCAG 2.1 AA non-text contrast (3.0:1) across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun tintedSurfaceBordersMeetWcagAaAcrossAll64PalettesNormalAndVoidForCyberpunkAndStargate() {
        assertEquals(64, Palettes.ALL.size)
        val layouts = listOf(
            "cyberpunk_normal" to LayoutPacks.CYBERPUNK,
            "cyberpunk_void" to LayoutPacks.CYBERPUNK.copy(useVoidBackground = true),
            "stargate_normal" to LayoutPacks.STARGATE,
            "stargate_void" to LayoutPacks.STARGATE.copy(useVoidBackground = true),
        )
        val failures = mutableListOf<String>()

        for ((modeLabel, layout) in layouts) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, cs, extra)
                val tag = "${palette.key}+$modeLabel"

                fun verifySurfaceBorder(
                    label: String,
                    role: ThemedSurfaceRole,
                    containerColor: Color,
                    border: BorderStroke? = null,
                    borderColor: Color? = null,
                ) {
                    val (style, policy) = resolveThemedSurfacePolicy(
                        look = resolved,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = role,
                        containerColor = containerColor,
                        border = border,
                        borderColor = borderColor,
                    )
                    val resolvedBorder = policy.surfaceBorder
                    if (resolvedBorder == null) {
                        failures += "$tag $label: surfaceBorder was unexpectedly null"
                        return
                    }
                    val solidBrush = resolvedBorder.brush as? SolidColor
                    if (solidBrush == null) {
                        failures += "$tag $label: surfaceBorder brush was not SolidColor"
                        return
                    }
                    val effectiveContainer = if (style.containerColor.alpha < 1f) {
                        ColorContrast.compositeOver(style.containerColor, resolved.cardContrastSurface)
                    } else {
                        style.containerColor.copy(alpha = 1f)
                    }
                    val ratio = ColorContrast.compositedContrastRatio(solidBrush.value, effectiveContainer)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag $label: composited contrast ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                fun verifyCardPolicyBorder(
                    label: String,
                    containerColor: Color,
                    border: BorderStroke? = null,
                    borderColor: Color? = null,
                ) {
                    val policy = resolveThemedCardSurfacePolicy(
                        look = resolved,
                        colorScheme = cs,
                        glassEnabled = false,
                        containerColor = containerColor,
                        border = border,
                        borderColor = borderColor,
                    )
                    val resolvedBorder = policy.surfaceBorder
                    if (resolvedBorder == null) {
                        failures += "$tag $label: card surfaceBorder was unexpectedly null"
                        return
                    }
                    val solidBrush = resolvedBorder.brush as? SolidColor
                    if (solidBrush == null) {
                        failures += "$tag $label: card surfaceBorder brush was not SolidColor"
                        return
                    }
                    val effectiveContainer = if (containerColor.alpha < 1f) {
                        ColorContrast.compositeOver(containerColor, resolved.cardContrastSurface)
                    } else {
                        containerColor.copy(alpha = 1f)
                    }
                    val ratio = ColorContrast.compositedContrastRatio(solidBrush.value, effectiveContainer)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag $label: composited contrast ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                // 1. BuildStudioControlRows.kt: primaryContainer & errorContainer with 0.25f borders (CARD)
                verifySurfaceBorder(
                    label = "BuildStudioStatusBanner(primary)",
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.primaryContainer,
                    borderColor = cs.primary.copy(alpha = 0.25f),
                )
                verifySurfaceBorder(
                    label = "BuildStudioStatusBanner(error)",
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.errorContainer,
                    borderColor = cs.error.copy(alpha = 0.25f),
                )

                // 2. WorldToolsMenuSheet.kt: selected chip via ThemedCard (0.55f) & safety pills via ThemedClickableSurface (TILE, 0.4f/0.5f)
                verifyCardPolicyBorder(
                    label = "WorldToolGridChip(selected)",
                    containerColor = cs.primaryContainer,
                    borderColor = cs.primary.copy(alpha = 0.55f),
                )
                verifySurfaceBorder(
                    label = "WorldToolSafetyPill(secondary)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.secondaryContainer,
                    borderColor = cs.secondary.copy(alpha = 0.4f),
                )
                verifySurfaceBorder(
                    label = "WorldToolSafetyPill(error)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.errorContainer,
                    borderColor = cs.error.copy(alpha = 0.5f),
                )

                // 3. ThemedInlineStatusBanner.kt: subtleContainerTint PRIMARY/ERROR & surfaceContainerLow tones (TILE)
                verifySurfaceBorder(
                    label = "ThemedInlineStatusBanner(PRIMARY)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY),
                    borderColor = cs.primary.copy(alpha = 0.5f),
                )
                verifySurfaceBorder(
                    label = "ThemedInlineStatusBanner(ERROR)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.subtleContainerTint(ContainerTone.ERROR),
                    borderColor = cs.error.copy(alpha = 0.6f),
                )
                verifySurfaceBorder(
                    label = "ThemedInlineStatusBanner(WARNING)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = extra.warn.copy(alpha = 0.7f),
                )
                verifySurfaceBorder(
                    label = "ThemedInlineStatusBanner(POSITIVE)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = extra.ok.copy(alpha = 0.7f),
                )
                verifySurfaceBorder(
                    label = "ThemedInlineStatusBanner(NEUTRAL)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = cs.outlineVariant,
                )

                // 4. LindenSpendGuardrailUi.kt: pre-built BorderStroke(tertiary@0.7f / error@0.7f) on containers (CARD)
                verifySurfaceBorder(
                    label = "LindenSpendGuardrailBanner(tertiary)",
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.tertiaryContainer,
                    border = resolved.borderStroke(color = cs.tertiary.copy(alpha = 0.7f), containerColor = cs.tertiaryContainer),
                )
                verifySurfaceBorder(
                    label = "LindenSpendGuardrailBanner(error)",
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.errorContainer,
                    border = resolved.borderStroke(color = cs.error.copy(alpha = 0.7f), containerColor = cs.errorContainer),
                )
                verifyCardPolicyBorder(
                    label = "ThemedCard(pre-built tertiary border)",
                    containerColor = cs.tertiaryContainer,
                    border = resolved.borderStroke(color = cs.tertiary.copy(alpha = 0.7f), containerColor = cs.tertiaryContainer),
                )

                // 5. PocketModeCommuterDeck.kt: opaque outlineVariant on secondaryContainer (BADGE)
                verifySurfaceBorder(
                    label = "PocketModeCommuterDeck(badge)",
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.secondaryContainer,
                    borderColor = cs.outlineVariant,
                )

                // 6. BuildStudioAlignUi.kt: pre-built opaque primaryContainer BorderStroke on subtleContainerTint(PRIMARY) (BADGE)
                verifySurfaceBorder(
                    label = "BuildStudioAlignUi(AlignModeChip)",
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY),
                    border = resolved.borderStroke(
                        color = cs.primaryContainer,
                        width = 1.dp,
                        containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY),
                    ),
                )

                // 7. PhototoolsDrawer.kt: opaque primaryContainer border on subtleContainerTint(PRIMARY, 0.20f) (TILE)
                verifySurfaceBorder(
                    label = "PhototoolsDrawer(aspectLockTile)",
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.20f),
                    borderColor = cs.primaryContainer,
                )

                // 8. CompanionAltMonitorBadge.kt: opaque primary border on primaryContainer (BADGE)
                verifySurfaceBorder(
                    label = "CompanionAltMonitorBadge(unread)",
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.primaryContainer,
                    borderColor = cs.primary,
                )
            }
        }

        assertTrue(
            "Tinted surface borders failed WCAG 2.1 AA (3.0:1) across 64 palettes in Cyberpunk/Stargate normal & void modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun containerAwareBorderClampingPreservesExemptAndNonSolidBorders() {
        val layout = LayoutPacks.CYBERPUNK
        val palette = Palettes.byKey("deep")
        val cs = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val resolved = LookResolver.resolve(layout, cs, extra)

        // Transparent, Unspecified, zero-alpha, and enforceContrast=false remain unchanged
        assertEquals(
            Color.Transparent,
            resolved.resolveInteractiveBorderColor(Color.Transparent, containerColor = cs.primaryContainer, clampOpaque = true),
        )
        assertEquals(
            Color.Unspecified,
            resolved.resolveInteractiveBorderColor(Color.Unspecified, containerColor = cs.primaryContainer, clampOpaque = true),
        )
        val zeroAlpha = cs.primary.copy(alpha = 0f)
        assertEquals(
            zeroAlpha,
            resolved.resolveInteractiveBorderColor(zeroAlpha, containerColor = cs.primaryContainer, clampOpaque = true),
        )
        assertEquals(
            cs.outlineVariant,
            resolved.resolveInteractiveBorderColor(
                cs.outlineVariant,
                enforceContrast = false,
                containerColor = cs.secondaryContainer,
                clampOpaque = true,
            ),
        )

        // Default surface (containerColor == null) leaves opaque outlineVariant unchanged
        val (_, defaultSurfacePolicy) = resolveThemedSurfacePolicy(
            look = resolved,
            colorScheme = cs,
            glassEnabled = false,
            role = ThemedSurfaceRole.CARD,
            containerColor = null,
            borderColor = cs.outlineVariant,
        )
        assertEquals(
            cs.outlineVariant,
            (defaultSurfacePolicy.surfaceBorder?.brush as? SolidColor)?.value,
        )

        // Explicit caller opt-outs must survive both shared surface paths.
        val disabledBorder = resolved.borderStroke(
            color = cs.outlineVariant.copy(alpha = 0.25f),
            enforceContrast = false,
        )
        val (_, disabledSurfacePolicy) = resolveThemedSurfacePolicy(
            look = resolved,
            colorScheme = cs,
            glassEnabled = false,
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerLow,
            border = disabledBorder,
        )
        assertEquals(disabledBorder, disabledSurfacePolicy.surfaceBorder)
        val disabledCardPolicy = resolveThemedCardSurfacePolicy(
            look = resolved,
            colorScheme = cs,
            glassEnabled = false,
            containerColor = cs.surfaceContainerLow,
            border = disabledBorder,
        )
        assertEquals(disabledBorder, disabledCardPolicy.surfaceBorder)

        // Non-SolidColor gradient Brush BorderStroke is never altered
        val gradientBorder = BorderStroke(
            width = 2.dp,
            brush = Brush.horizontalGradient(listOf(cs.primary, cs.secondary)),
        )
        val (_, gradientSurfacePolicy) = resolveThemedSurfacePolicy(
            look = resolved,
            colorScheme = cs,
            glassEnabled = false,
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.primaryContainer,
            border = gradientBorder,
        )
        assertEquals(gradientBorder, gradientSurfacePolicy.surfaceBorder)

        val gradientCardPolicy = resolveThemedCardSurfacePolicy(
            look = resolved,
            colorScheme = cs,
            glassEnabled = false,
            containerColor = cs.primaryContainer,
            border = gradientBorder,
        )
        assertEquals(gradientBorder, gradientCardPolicy.surfaceBorder)
    }

    @Test
    fun allCyberpunkChromeAndExtraColorsMeetHighContrastFloorsAcrossAll64PalettesAndOledVoid() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, ColorContrast.textFloor(true), 0.0)
        assertEquals(ColorContrast.WCAG_AA_TEXT, ColorContrast.textFloor(false), 0.0)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, ColorContrast.chromeFloor(true), 0.0)
        assertEquals(ColorContrast.WCAG_AA_CHROME, ColorContrast.chromeFloor(false), 0.0)

        val typography = Typography()
        val modes = listOf(
            "high_contrast" to LayoutPacks.CYBERPUNK,
            "oled_void_high_contrast" to LayoutPacks.CYBERPUNK.copy(useVoidBackground = true),
        )
        val failures = mutableListOf<String>()

        for ((modeName, layout) in modes) {
            for (palette in Palettes.ALL) {
                val tag = "${palette.key}[$modeName]"
                val standardCs = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val standardExtra = buildLinkpointExtraColors(palette, layout, standardCs, highContrast = false)
                val standardLook = LookResolver.resolve(layout, standardCs, standardExtra, highContrast = false)
                assertEquals("$tag standard HUD overlay border must remain 1.5.dp", 1.5.dp, standardLook.hudOverlayBorderWidth)
                assertEquals("$tag standard switch border width must remain 1.25.dp", 1.25.dp, resolveCyberpunkSwitchColors(standardLook, checked = true).borderWidth)
                assertEquals("$tag standard checkbox border width must remain 1.5.dp", 1.5.dp, resolveCyberpunkCheckboxColors(standardLook, standardCs, checked = true).borderWidth)
                assertEquals("$tag standard radio border width must remain 1.5.dp", 1.5.dp, resolveCyberpunkRadioColors(standardLook, standardCs, selected = true).borderWidth)
                assertEquals("$tag standard slider thumb border width must remain 1.dp", 1.dp, resolveCyberpunkSliderThumbColors(standardLook).borderWidth)
                val standardPanel = panelChromeStyle(
                    pack = layout,
                    accentColor = standardCs.primary,
                    colorScheme = standardCs,
                    typography = typography,
                    extra = standardExtra,
                    resolvedLook = standardLook,
                )
                assertEquals("$tag standard chamfer panel divider thickness must remain 1.25.dp", 1.25.dp, standardPanel.dividerThickness)
                val standardModal = modalChromeTokens(
                    pack = layout,
                    accentColor = standardCs.primary,
                    colorScheme = standardCs,
                    typography = typography,
                    extra = standardExtra,
                    resolvedLook = standardLook,
                )
                val standardModalBorder = requireNotNull(standardModal.border) { "$tag standard Cyberpunk modal border must not be null" }
                assertEquals("$tag standard Cyberpunk modal border width must remain 1.25.dp", 1.25.dp, standardModalBorder.width)

                val cs = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = true)
                val resolved = LookResolver.resolve(layout, cs, extra, highContrast = true)

                assertTrue("$tag resolved.highContrast must be true", resolved.highContrast)
                assertEquals("$tag resolved.textFloor must be 7.0", ColorContrast.WCAG_HIGH_CONTRAST_TEXT, resolved.textFloor, 0.0)
                assertEquals("$tag resolved.chromeFloor must be 4.5", ColorContrast.WCAG_HIGH_CONTRAST_CHROME, resolved.chromeFloor, 0.0)
                assertEquals("$tag high-contrast HUD overlay border must be 2.dp", 2.dp, resolved.hudOverlayBorderWidth)

                // All 4 CYBERPUNK_HUD native controls must enforce >= 2.dp borders and High Contrast floors
                for (checked in listOf(true, false)) {
                    val switchTokens = resolveCyberpunkSwitchColors(resolved, checked = checked)
                    assertEquals("$tag high-contrast switch(checked=$checked) border width must be 2.dp", 2.dp, switchTokens.borderWidth)
                    checkContrast(
                        failures,
                        "$tag switch(checked=$checked) thumb/track",
                        switchTokens.thumb,
                        switchTokens.track,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )
                    checkContrast(
                        failures,
                        "$tag switch(checked=$checked) border/cardSurface",
                        switchTokens.border,
                        resolved.cardSurface,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )

                    val checkboxTokens = resolveCyberpunkCheckboxColors(resolved, cs, checked = checked)
                    assertEquals("$tag high-contrast checkbox(checked=$checked) border width must be 2.dp", 2.dp, checkboxTokens.borderWidth)
                    if (checked) {
                        assertEquals(
                            "$tag checked Cyberpunk checkbox border must use resolved.controlTrackOn",
                            resolved.controlTrackOn,
                            checkboxTokens.border,
                        )
                        checkContrast(
                            failures,
                            "$tag checkbox(checked=true) checkTint/boxFill",
                            checkboxTokens.checkTint,
                            checkboxTokens.boxFill,
                            ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                        )
                    } else {
                        checkContrast(
                            failures,
                            "$tag checkbox(checked=false) border/boxFill",
                            checkboxTokens.border,
                            checkboxTokens.boxFill,
                            ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                        )
                    }
                    checkContrast(
                        failures,
                        "$tag checkbox(checked=$checked) border/cardSurface",
                        checkboxTokens.border,
                        resolved.cardSurface,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )

                    val radioTokens = resolveCyberpunkRadioColors(resolved, cs, selected = checked)
                    assertEquals("$tag high-contrast radio(selected=$checked) border width must be 2.dp", 2.dp, radioTokens.borderWidth)
                    if (checked) {
                        assertEquals(
                            "$tag selected Cyberpunk radio border must use resolved.controlTrackOn",
                            resolved.controlTrackOn,
                            radioTokens.border,
                        )
                        checkContrast(
                            failures,
                            "$tag radio(selected=true) pipFill/ringFill",
                            radioTokens.pipFill,
                            radioTokens.ringFill,
                            ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                        )
                    }
                    checkContrast(
                        failures,
                        "$tag radio(selected=$checked) border/ringFill",
                        radioTokens.border,
                        radioTokens.ringFill,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )
                }
                val sliderThumbTokens = resolveCyberpunkSliderThumbColors(resolved)
                assertEquals("$tag high-contrast slider thumb border width must be 2.dp", 2.dp, sliderThumbTokens.borderWidth)
                checkContrast(
                    failures,
                    "$tag sliderThumb border/fill",
                    sliderThumbTokens.border,
                    sliderThumbTokens.fill,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag sliderThumb fill/cardSurface",
                    sliderThumbTokens.fill,
                    resolved.cardSurface,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )

                // Extra semantic tokens (status & badge)
                val textSurfaces = listOf(cs.background, cs.surface, cs.surfaceContainerHigh)
                for ((surfIdx, surface) in textSurfaces.withIndex()) {
                    checkContrast(failures, "$tag extra.ok vs surf$surfIdx", extra.ok, surface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                    checkContrast(failures, "$tag extra.warn vs surf$surfIdx", extra.warn, surface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                    checkContrast(failures, "$tag extra.info vs surf$surfIdx", extra.info, surface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                }
                checkContrast(failures, "$tag extra.badge vs surface", extra.badge, cs.surface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag extra.onBadge vs badge", extra.onBadge, extra.badge, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                checkContrast(failures, "$tag extra.onOk vs ok", extra.onOk, extra.ok, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                checkContrast(failures, "$tag extra.onWarn vs warn", extra.onWarn, extra.warn, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                checkContrast(failures, "$tag extra.onInfo vs info", extra.onInfo, extra.info, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                checkContrast(
                    failures,
                    "$tag extra.onOverlayScrim vs overlayScrim",
                    extra.onOverlayScrim,
                    extra.overlayScrim,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )

                // CyberpunkShell chrome
                val shellChrome = resolveCyberpunkShellChromeColors(cs, highContrast = true)
                checkContrast(
                    failures,
                    "$tag shell activeTabBorder (inner)",
                    shellChrome.activeTabBorder,
                    shellChrome.activeTabContainer,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag shell activeTabBorder (outer)",
                    shellChrome.activeTabBorder,
                    cs.surfaceContainerLowest,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag shell activeTabContent",
                    shellChrome.activeTabContent,
                    shellChrome.activeTabContainer,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag shell inactiveTabBorder",
                    shellChrome.inactiveTabBorder,
                    cs.surfaceContainer,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag shell inactiveTabLabel",
                    shellChrome.inactiveTabLabel,
                    cs.surfaceContainer,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag shell inactiveTabIcon",
                    shellChrome.inactiveTabIcon,
                    cs.surfaceContainer,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag shell headerTitle",
                    shellChrome.headerTitle,
                    cs.surfaceContainerLow,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag shell headerSubtitle",
                    shellChrome.headerSubtitle,
                    cs.surfaceContainerLow,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                val activeBadge = resolveShellTabBadgeColors(
                    colorScheme = cs,
                    active = true,
                    activeTabContainerColor = shellChrome.activeTabContainer,
                )
                checkContrast(
                    failures,
                    "$tag shell active unread badge container",
                    activeBadge.container,
                    shellChrome.activeTabContainer,
                    ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag shell active unread badge content",
                    activeBadge.content,
                    activeBadge.container,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag shell railDivider",
                    shellChrome.railDivider,
                    cs.surfaceContainerLowest,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag shell topBarDivider",
                    shellChrome.topBarDivider,
                    cs.surfaceContainerLow,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )

                // Chamfer panel chrome + headerColorsFor across all 7 accents
                val panelAccents = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "error" to cs.error,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "info" to extra.info,
                )
                for ((accentName, accentColor) in panelAccents) {
                    val (headerFg, headerBg) = LookResolver.headerColorsFor(
                        layout = layout,
                        accentColor = accentColor,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = true,
                    )
                    checkContrast(
                        failures,
                        "$tag headerColorsFor($accentName)",
                        headerFg,
                        headerBg,
                        ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                    )

                    val panel = panelChromeStyle(
                        pack = layout,
                        accentColor = accentColor,
                        colorScheme = cs,
                        typography = typography,
                        extra = extra,
                        resolvedLook = resolved,
                    )
                    val border = requireNotNull(panel.border) { "$tag chamfer panel border must not be null" }
                    assertEquals("$tag high-contrast chamfer panel border width must be 2.dp", 2.dp, border.width)
                    assertEquals("$tag high-contrast chamfer panel divider thickness must be 2.dp", 2.dp, panel.dividerThickness)
                    val borderColor = (border.brush as SolidColor).value
                    checkContrast(
                        failures,
                        "$tag chamfer panel border ($accentName)",
                        borderColor,
                        panel.containerColor,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )
                    checkContrast(
                        failures,
                        "$tag chamfer panel divider ($accentName)",
                        panel.dividerColor,
                        panel.containerColor,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )
                    val modal = modalChromeTokens(
                        pack = layout,
                        accentColor = accentColor,
                        colorScheme = cs,
                        typography = typography,
                        extra = extra,
                        resolvedLook = resolved,
                    )
                    val modalBorder = requireNotNull(modal.border) { "$tag high-contrast Cyberpunk modal border must not be null" }
                    assertEquals("$tag high-contrast Cyberpunk modal border width must be 2.dp", 2.dp, modalBorder.width)
                    checkContrast(
                        failures,
                        "$tag chamfer modal border ($accentName)",
                        (modalBorder.brush as SolidColor).value,
                        modal.opaqueSurfaceRef,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )
                    val compositedHeaderBg = ColorContrast.compositeOver(
                        foreground = panel.headerBackground,
                        background = panel.containerColor,
                    )
                    checkContrast(
                        failures,
                        "$tag chamfer panel header subtitle ($accentName)",
                        panel.headerSubtitleColor,
                        compositedHeaderBg,
                        ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                    )
                }

                // People radar Cyberpunk strokes
                val radarColors = resolveCyberpunkRadarColors(
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    okColor = extra.ok,
                    radarSurfaceColor = resolved.tileSurface,
                    highContrast = true,
                )
                checkContrast(failures, "$tag radar crosshair", radarColors.crosshair, resolved.tileSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag radar perimeter", radarColors.perimeter, resolved.tileSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag radar cardinalTick", radarColors.cardinalTick, resolved.tileSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag radar diagonalTick", radarColors.diagonalTick, resolved.tileSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag radar whisperRing", radarColors.whisperRing, resolved.tileSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag radar chatRing", radarColors.chatRing, resolved.tileSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag radar shoutRing", radarColors.shoutRing, resolved.tileSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)

                // Floater corner ticks
                for (isFocused in listOf(true, false)) {
                    for (shaded in listOf(false, true)) {
                        val floaterChrome = LookResolver.resolveFloaterChrome(
                            layout = layout,
                            colorScheme = cs,
                            isActive = isFocused,
                            isShaded = shaded,
                        )
                        val titleBg = ColorContrast.compositeOver(
                            foreground = floaterChrome.titleBarBackground,
                            background = floaterChrome.windowSurface.copy(alpha = 1f),
                        )
                        val bottomBg = if (shaded) titleBg else floaterChrome.windowSurface
                        val ticks = resolveCyberpunkFloaterTickColors(
                            colorScheme = cs,
                            windowSurface = floaterChrome.windowSurface,
                            titleBarBackground = floaterChrome.titleBarBackground,
                            isFocused = isFocused,
                            shaded = shaded,
                            highContrast = true,
                        )
                        checkContrast(
                            failures,
                            "$tag floater(focused=$isFocused,shaded=$shaded) topColor",
                            ticks.topColor,
                            titleBg,
                            ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                        )
                        checkContrast(
                            failures,
                            "$tag floater(focused=$isFocused,shaded=$shaded) bottomColor",
                            ticks.bottomColor,
                            bottomBg,
                            ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                        )
                    }
                }

                // Cyberpunk tactical colors
                val tactical = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = resolved.panelSurface,
                    highContrast = true,
                )
                checkContrast(failures, "$tag tactical border", tactical.border, resolved.panelSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag tactical tick", tactical.tick, resolved.panelSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag tactical telemetryActive", tactical.telemetryActive, resolved.panelSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag tactical telemetryIdle", tactical.telemetryIdle, resolved.panelSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag tactical divider", tactical.divider, resolved.panelSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                checkContrast(failures, "$tag tactical labelColor", tactical.labelColor, resolved.panelSurface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)

                // WorldChatBar corner ticks (focused, unfocused, toast pill)
                for (focused in listOf(true, false)) {
                    val chatSurface = resolveWorldChatBarSurfaceConfig(
                        navChrome = layout.navChrome,
                        look = resolved,
                        inputFocused = focused,
                        glassEnabled = false,
                    )
                    val tick = resolveWorldChatBarCyberpunkTickColor(
                        colorScheme = cs,
                        surfaceBackground = chatSurface.containerColor,
                        inputFocused = focused,
                        highContrast = true,
                    )
                    checkContrast(
                        failures,
                        "$tag chat bar tick (focused=$focused)",
                        tick,
                        chatSurface.containerColor,
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )
                }
                val toastTick = resolveWorldChatBarCyberpunkTickColor(
                    colorScheme = cs,
                    surfaceBackground = resolved.panelSurface,
                    inputFocused = false,
                    highContrast = true,
                )
                checkContrast(
                    failures,
                    "$tag chat toast pill tick",
                    toastTick,
                    resolved.panelSurface,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }
        }

        assertTrue(
            "Cyberpunk high-contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun stargateChamferPanelsPreserveStandardWidthAndMeetHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()
        val layouts = listOf(
            "stargate" to LayoutPacks.STARGATE,
            "stargate_void" to LayoutPacks.STARGATE.copy(useVoidBackground = true),
        )
        val failures = mutableListOf<String>()

        for ((layoutName, layout) in layouts) {
            for (palette in Palettes.ALL) {
                val tag = "${palette.key}[$layoutName]"

                // Standard mode must preserve Stargate's frame-owned outer border and 1.5.dp HUD border
                val stdCs = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val stdExtra = buildLinkpointExtraColors(palette, layout, stdCs, highContrast = false)
                val stdLook = LookResolver.resolve(layout, stdCs, stdExtra, highContrast = false)
                val stdPanel = panelChromeStyle(
                    pack = layout,
                    accentColor = stdCs.primary,
                    colorScheme = stdCs,
                    typography = typography,
                    extra = stdExtra,
                    resolvedLook = stdLook,
                )
                assertNull("$tag standard Stargate panel must omit duplicate outer Surface border", stdPanel.border)
                assertEquals("$tag standard Stargate HUD overlay border must remain 1.5.dp", 1.5.dp, stdLook.hudOverlayBorderWidth)

                // High-contrast mode must upgrade control/HUD borders to 2.dp and meet 4.5:1 chrome / 7.0:1 text
                val hcCs = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(layout, hcCs, hcExtra, highContrast = true)
                val hcPanel = panelChromeStyle(
                    pack = layout,
                    accentColor = hcCs.primary,
                    colorScheme = hcCs,
                    typography = typography,
                    extra = hcExtra,
                    resolvedLook = hcLook,
                )
                assertNull("$tag high-contrast Stargate panel must still omit duplicate outer Surface border", hcPanel.border)
                assertEquals("$tag high-contrast Stargate controlBorderWidth must be 2.dp", 2.dp, hcLook.controlBorderWidth)
                assertEquals("$tag high-contrast Stargate HUD overlay border must be 2.dp", 2.dp, hcLook.hudOverlayBorderWidth)
                val hcPanelBorder = requireNotNull(hcLook.panelBorder) { "$tag high-contrast Stargate resolved.panelBorder must not be null" }
                val hcBorderColor = (hcPanelBorder.brush as SolidColor).value
                checkContrast(
                    failures,
                    "$tag Stargate high-contrast panel border",
                    hcBorderColor,
                    hcPanel.containerColor,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                val stdChamferBorderPanel = panelChromeStyle(
                    pack = layout,
                    accentColor = stdCs.primary,
                    colorScheme = stdCs,
                    typography = typography,
                    extra = stdExtra,
                    resolvedLook = stdLook.copy(
                        toolPanelChrome = stdLook.toolPanelChrome.copy(surfaceCornerFrame = SurfaceCornerFrame.NONE),
                    ),
                )
                val stdChamferBorder = requireNotNull(stdChamferBorderPanel.border) {
                    "$tag standard non-frame-owned CHAMFER panel must emit a border"
                }
                assertEquals("$tag standard CHAMFER panel border width must remain 1.25.dp", 1.25.dp, stdChamferBorder.width)
                val hcChamferBorderPanel = panelChromeStyle(
                    pack = layout,
                    accentColor = hcCs.primary,
                    colorScheme = hcCs,
                    typography = typography,
                    extra = hcExtra,
                    resolvedLook = hcLook.copy(
                        toolPanelChrome = hcLook.toolPanelChrome.copy(surfaceCornerFrame = SurfaceCornerFrame.NONE),
                    ),
                )
                val hcChamferBorder = requireNotNull(hcChamferBorderPanel.border) {
                    "$tag high-contrast non-frame-owned CHAMFER panel must emit a border"
                }
                assertEquals("$tag high-contrast CHAMFER panel border width must upgrade to 2.dp", 2.dp, hcChamferBorder.width)
                checkContrast(
                    failures,
                    "$tag high-contrast CHAMFER panel border",
                    (hcChamferBorder.brush as SolidColor).value,
                    hcChamferBorderPanel.containerColor,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                val compositedHeaderBg = ColorContrast.compositeOver(
                    foreground = hcPanel.headerBackground,
                    background = hcPanel.containerColor,
                )
                checkContrast(
                    failures,
                    "$tag Stargate high-contrast chamfer header fg",
                    hcPanel.titleColor,
                    compositedHeaderBg,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag Stargate high-contrast chamfer header subtitle",
                    hcPanel.headerSubtitleColor,
                    compositedHeaderBg,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
            }
        }

        assertTrue(
            "Stargate chamfer high-contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun adaptiveRailOverflowChevronAndCyberpunkTopAccentMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.CYBERPUNK
        val frostedLayout = LayoutPacks.LIQUID_GLASS
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)
            val shellChrome = resolveCyberpunkShellChromeColors(cs)
            val tag = palette.key

            // CyberpunkShell 3dp top rail accent bar uses cyberpunkChrome.railDivider on surfaceContainerLowest.
            checkContrast(
                failures,
                "$tag cyberpunk rail top accent bar",
                shellChrome.railDivider,
                cs.surfaceContainerLowest,
            )

            // AdaptiveRailOverflowButton opaque rail surfaces enforce >= 3.0:1 chevron contrast.
            val opaqueRailSurfaces = listOf(
                "surfaceContainer" to cs.surfaceContainer,
                "surfaceContainerLowest" to cs.surfaceContainerLowest,
                "surfaceContainerHigh" to cs.surfaceContainerHigh,
            )
            for ((surfaceName, surfaceColor) in opaqueRailSurfaces) {
                val chevronTint = resolveAdaptiveNavOverflowChevronTint(
                    colorScheme = cs,
                    look = resolved,
                    surfaceTreatment = SurfaceTreatment.STANDARD,
                    fadeColor = surfaceColor,
                    glassEnabled = true,
                )
                checkContrast(
                    failures,
                    "$tag rail overflow chevron ($surfaceName)",
                    chevronTint,
                    surfaceColor,
                )
            }

            // Frosted rail overflow button uses liquidGlassForeground when glass is active,
            // and falls back to >= 3.0:1 contrast on surfaceContainerHigh when glass is disabled.
            val frostedCs = buildLinkpointColorScheme(palette, frostedLayout)
            val frostedExtra = buildLinkpointExtraColors(palette, frostedLayout)
            val frostedLook = LookResolver.resolve(frostedLayout, frostedCs, frostedExtra)
            val glassChevron = resolveAdaptiveNavOverflowChevronTint(
                colorScheme = frostedCs,
                look = frostedLook,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                fadeColor = frostedCs.surfaceContainerHigh,
                glassEnabled = true,
            )
            assertEquals(
                "$tag frosted rail overflow chevron must use liquidGlassForeground when glass is enabled",
                frostedLook.liquidGlassForeground,
                glassChevron,
            )
            val fallbackChevron = resolveAdaptiveNavOverflowChevronTint(
                colorScheme = frostedCs,
                look = frostedLook,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                fadeColor = frostedCs.surfaceContainerHigh,
                glassEnabled = false,
            )
            checkContrast(
                failures,
                "$tag frosted rail overflow chevron (glass disabled)",
                fallbackChevron,
                frostedCs.surfaceContainerHigh,
            )
        }

        assertTrue(
            "Rail overflow chevron or Cyberpunk top accent bar failed WCAG 2.2 AA contrast (3.0:1) across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun cyberpunkFloaterChromeIsolatesPaletteOverridesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layouts = listOf(
            "LayoutPacks.CYBERPUNK" to LayoutPacks.CYBERPUNK,
            "CanonicalLayoutPacks.CYBERPUNK" to CanonicalLayoutPacks.CYBERPUNK,
        )
        val failures = mutableListOf<String>()

        for ((layoutName, layout) in layouts) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(
                    layout = layout,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                val tag = "$layoutName x ${palette.key}"
                assertEquals(
                    "$tag must ignore paletteDesktopAdaptation and retain layout desktopAdaptation",
                    layout.desktopAdaptation,
                    resolved.desktopAdaptation,
                )

                val states = listOf(
                    "activeExpanded" to resolved.resolveFloaterChrome(isActive = true, isShaded = false),
                    "activeShaded" to resolved.resolveFloaterChrome(isActive = true, isShaded = true),
                    "inactiveExpanded" to resolved.resolveFloaterChrome(isActive = false, isShaded = false),
                    "inactiveShaded" to resolved.resolveFloaterChrome(isActive = false, isShaded = true),
                )
                for ((stateName, chrome) in states) {
                    val stateTag = "$tag [$stateName]"
                    assertEquals("$stateTag headerStyle must stay STANDARD", DesktopHeaderStyle.STANDARD, chrome.headerStyle)
                    assertEquals("$stateTag cornerStyle must stay SHARP", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                    assertTrue("$stateTag must enable Cyberpunk corner ticks frame", chrome.isCyberpunkCornerTicksFrame)
                    assertFalse("$stateTag must not enable geometric stepped chrome", chrome.isGeometricStepped)
                    assertFalse("$stateTag must not enable glass chrome", chrome.isGlassChrome)
                    assertFalse("$stateTag must not enable monospace terminal title", chrome.useMonospaceTitle)
                    assertFalse("$stateTag must not enable sweep desk", chrome.isSweepDesk)
                    assertFalse("$stateTag must not enable elbow bar", chrome.showElbowBar)
                    assertEquals("$stateTag titlebar fill must stay solid", 1f, chrome.titleBarBackground.alpha, 0f)

                    val border = requireNotNull(chrome.border) { "$stateTag outer border must not be null" }
                    assertNotNull(
                        "$stateTag resolveFloaterSurfaceBorder must preserve outer border",
                        resolveFloaterSurfaceBorder(
                            chrome = chrome,
                            isGlossChrome = false,
                            isFrostedChrome = false,
                            isGeometricSteppedChrome = chrome.isGeometricStepped && !chrome.isCyberpunkCornerTicksFrame,
                        ),
                    )
                    val borderColor = (border.brush as SolidColor).value
                    checkContrast(
                        failures = failures,
                        label = "$stateTag titlebar text",
                        fg = chrome.titleBarForeground,
                        bg = chrome.titleBarBackground,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                    checkContrast(
                        failures = failures,
                        label = "$stateTag outer border",
                        fg = borderColor,
                        bg = chrome.windowSurface,
                        minRatio = ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        assertTrue(
            "Cyberpunk floater chrome failed WCAG 2.2 AA contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveFloaterChromeDirectlyIsolatesCyberpunkFromForeignDesktopAdaptations() {
        val layouts = listOf(
            "LayoutPacks.CYBERPUNK" to LayoutPacks.CYBERPUNK,
            "CanonicalLayoutPacks.CYBERPUNK" to CanonicalLayoutPacks.CYBERPUNK,
        )
        val foreignAdaptations = listOf(
            "GEOMETRIC_STEPPED" to DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.GEOMETRIC_STEPPED,
                    cornerStyle = DesktopCornerStyle.ROUNDED,
                ),
            ),
            "GLASS" to DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.GLASS,
                    cornerStyle = DesktopCornerStyle.PILL,
                ),
            ),
            "TERMINAL_BAR" to DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.TERMINAL_BAR,
                    cornerStyle = DesktopCornerStyle.SHARP,
                ),
            ),
            "FLAT" to DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.FLAT,
                    cornerStyle = DesktopCornerStyle.ROUNDED,
                ),
            ),
            "EDITORIAL" to DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.EDITORIAL,
                    cornerStyle = DesktopCornerStyle.QUIET,
                ),
            ),
            "RULE" to DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.RULE,
                    cornerStyle = DesktopCornerStyle.ROUNDED,
                ),
            ),
        )
        val palette = Palettes.byKey("deco")

        for ((layoutName, layout) in layouts) {
            val cs = buildLinkpointColorScheme(palette, layout)
            for ((adaptationName, adaptation) in foreignAdaptations) {
                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(false, true)) {
                        val tag = "$layoutName x $adaptationName (active=$isActive, shaded=$isShaded)"
                        val chrome = LookResolver.resolveFloaterChrome(
                            layout = layout,
                            colorScheme = cs,
                            isActive = isActive,
                            isShaded = isShaded,
                            desktopAdaptation = adaptation,
                        )
                        assertEquals("$tag must force STANDARD headerStyle", DesktopHeaderStyle.STANDARD, chrome.headerStyle)
                        assertEquals("$tag must force SHARP cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertTrue("$tag must keep isCyberpunkCornerTicksFrame", chrome.isCyberpunkCornerTicksFrame)
                        assertFalse("$tag must suppress isGeometricStepped", chrome.isGeometricStepped)
                        assertFalse("$tag must suppress isGlassChrome", chrome.isGlassChrome)
                        assertFalse("$tag must suppress useMonospaceTitle", chrome.useMonospaceTitle)
                        assertEquals("$tag must keep solid titleBarBackground", 1f, chrome.titleBarBackground.alpha, 0f)
                        assertNotNull("$tag must keep non-null border", chrome.border)
                    }
                }
            }
        }
    }

    @Test
    fun cyberpunkTelemetryCardColorsMeetContrastAgainstBothFillAndBackdropAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.CYBERPUNK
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
                val opaqueColors = resolveCyberpunkTelemetryCardColors(
                    colorScheme = cs,
                    containerColor = cs.surfaceContainerLow,
                    backdropColor = backingSurface,
                    accentColor = cs.primary,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag opaque card border vs fill", opaqueColors.border, cs.surfaceContainerLow, chromeFloor)
                checkContrast(failures, "$tag opaque card border vs backdrop", opaqueColors.border, backingSurface, chromeFloor)
                checkContrast(failures, "$tag opaque card tick vs fill", opaqueColors.tick, cs.surfaceContainerLow, chromeFloor)
                checkContrast(failures, "$tag opaque card tick vs backdrop", opaqueColors.tick, backingSurface, chromeFloor)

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
                        val cardColors = resolveCyberpunkTelemetryCardColors(
                            colorScheme = cs,
                            containerColor = tinted.containerColor,
                            backdropColor = backingSurface,
                            accentColor = tinted.iconTint,
                            borderColor = explicitBorder,
                            highContrast = highContrast,
                        )
                        checkContrast(failures, "$tag $tintLabel $mode border vs fill", cardColors.border, compositedFill, chromeFloor)
                        checkContrast(failures, "$tag $tintLabel $mode border vs backdrop", cardColors.border, backingSurface, chromeFloor)
                        checkContrast(failures, "$tag $tintLabel $mode tick vs fill", cardColors.tick, compositedFill, chromeFloor)
                        checkContrast(failures, "$tag $tintLabel $mode tick vs backdrop", cardColors.tick, backingSurface, chromeFloor)
                    }
                }

                // 3. Transparent container / Unspecified backdrop fallback
                val fallbackColors = resolveCyberpunkTelemetryCardColors(
                    colorScheme = cs,
                    containerColor = Color.Transparent,
                    backdropColor = Color.Unspecified,
                    accentColor = cs.primary,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag fallback border vs surface", fallbackColors.border, cs.surface, chromeFloor)
                checkContrast(failures, "$tag fallback tick vs surface", fallbackColors.tick, cs.surface, chromeFloor)
            }
        }

        assertTrue(
            "Cyberpunk ThemedTelemetryCard contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun cyberpunkDesktopBarAndDialogFooterRulesMeetWcagAaAcrossAll64PalettesAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.CYBERPUNK
        val typography = Typography()
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val modal = modalChromeTokens(
                    pack = layout,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )
                val tag = "${palette.key}${if (highContrast) " [HC]" else ""}"

                // DesktopMenuBar and DesktopTaskbar barContainerColor in Cyberpunk mode is cs.surfaceContainer.
                val desktopBarColors = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = cs.surfaceContainer,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag desktop bar telemetryActive vs surfaceContainer", desktopBarColors.telemetryActive, cs.surfaceContainer, chromeFloor)
                checkContrast(failures, "$tag desktop bar telemetryIdle vs surfaceContainer", desktopBarColors.telemetryIdle, cs.surfaceContainer, chromeFloor)
                checkContrast(failures, "$tag desktop bar tick vs surfaceContainer", desktopBarColors.tick, cs.surfaceContainer, chromeFloor)

                // ThemedDialog footer rule contrasts against tokens.opaqueSurfaceRef.
                val dialogRuleColors = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = modal.opaqueSurfaceRef,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag dialog footer telemetryActive vs opaqueSurfaceRef", dialogRuleColors.telemetryActive, modal.opaqueSurfaceRef, chromeFloor)
                checkContrast(failures, "$tag dialog footer telemetryIdle vs opaqueSurfaceRef", dialogRuleColors.telemetryIdle, modal.opaqueSurfaceRef, chromeFloor)
                checkContrast(failures, "$tag dialog footer tick vs opaqueSurfaceRef", dialogRuleColors.tick, modal.opaqueSurfaceRef, chromeFloor)
            }
        }

        assertTrue(
            "Cyberpunk desktop bar / dialog footer rule contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun cyberpunkTacticalColorsHandleOpaqueTranslucentAndTransparentSurfacesAcrossAll64PalettesAndProfiles() {
        assertEquals(64, Palettes.ALL.size)
        val profiles = listOf(
            Triple("STANDARD", LayoutPacks.CYBERPUNK, false),
            Triple("OLED_VOID", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), false),
            Triple("HIGH_CONTRAST", LayoutPacks.CYBERPUNK, true),
            Triple("OLED_VOID_HIGH_CONTRAST", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), true),
        )
        val failures = mutableListOf<String>()

        for ((profileName, layout, highContrast) in profiles) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val tag = "$profileName/${palette.key}"
                val fallbackSurface = cs.surface.copy(alpha = 1f)

                // 1. Opaque surface
                val opaqueBg = cs.surfaceContainerLow.copy(alpha = 1f)
                val opaqueColors = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = opaqueBg,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag opaque border", opaqueColors.border, opaqueBg, chromeFloor)
                checkContrast(failures, "$tag opaque tick", opaqueColors.tick, opaqueBg, chromeFloor)
                checkContrast(failures, "$tag opaque telemetryActive", opaqueColors.telemetryActive, opaqueBg, chromeFloor)
                checkContrast(failures, "$tag opaque telemetryIdle", opaqueColors.telemetryIdle, opaqueBg, chromeFloor)
                checkContrast(failures, "$tag opaque divider", opaqueColors.divider, opaqueBg, chromeFloor)
                checkContrast(failures, "$tag opaque labelColor", opaqueColors.labelColor, opaqueBg, textFloor)

                // 2. Translucent surfaces (0.96f and 0.5f)
                val translucentCases = listOf(
                    "alpha0.96" to cs.surfaceContainerLow.copy(alpha = 0.96f),
                    "alpha0.50" to cs.surfaceContainerHigh.copy(alpha = 0.5f),
                )
                for ((alphaLabel, translucentBg) in translucentCases) {
                    val opaqueTint = translucentBg.copy(alpha = 1f)
                    val compositedBg = ColorContrast.compositeOver(
                        foreground = translucentBg,
                        background = fallbackSurface,
                    )
                    val translucentColors = cyberpunkTacticalColors(
                        colorScheme = cs,
                        accentColor = cs.primary,
                        surfaceBackground = translucentBg,
                        highContrast = highContrast,
                    )
                    for ((bgLabel, expectedBg) in listOf("tint" to opaqueTint, "composited" to compositedBg)) {
                        checkContrast(failures, "$tag $alphaLabel border vs $bgLabel", translucentColors.border, expectedBg, chromeFloor)
                        checkContrast(failures, "$tag $alphaLabel tick vs $bgLabel", translucentColors.tick, expectedBg, chromeFloor)
                        checkContrast(failures, "$tag $alphaLabel telemetryActive vs $bgLabel", translucentColors.telemetryActive, expectedBg, chromeFloor)
                        checkContrast(failures, "$tag $alphaLabel telemetryIdle vs $bgLabel", translucentColors.telemetryIdle, expectedBg, chromeFloor)
                        checkContrast(failures, "$tag $alphaLabel divider vs $bgLabel", translucentColors.divider, expectedBg, chromeFloor)
                    }
                    checkContrast(failures, "$tag $alphaLabel labelColor vs composited", translucentColors.labelColor, compositedBg, textFloor)
                }

                // 3. Color.Transparent and Color.Unspecified must fall back to opaque colorScheme.surface
                val surfaceReference = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = fallbackSurface,
                    highContrast = highContrast,
                )
                for ((fallbackLabel, fallbackInput) in listOf(
                    "transparent" to Color.Transparent,
                    "unspecified" to Color.Unspecified,
                )) {
                    val fallbackColors = cyberpunkTacticalColors(
                        colorScheme = cs,
                        accentColor = cs.primary,
                        surfaceBackground = fallbackInput,
                        highContrast = highContrast,
                    )
                    assertEquals(
                        "$tag $fallbackLabel must fall back to colorScheme.surface instead of black",
                        surfaceReference,
                        fallbackColors,
                    )
                    checkContrast(failures, "$tag $fallbackLabel border vs surface", fallbackColors.border, fallbackSurface, chromeFloor)
                    checkContrast(failures, "$tag $fallbackLabel tick vs surface", fallbackColors.tick, fallbackSurface, chromeFloor)
                    checkContrast(failures, "$tag $fallbackLabel telemetryActive vs surface", fallbackColors.telemetryActive, fallbackSurface, chromeFloor)
                    checkContrast(failures, "$tag $fallbackLabel telemetryIdle vs surface", fallbackColors.telemetryIdle, fallbackSurface, chromeFloor)
                    checkContrast(failures, "$tag $fallbackLabel divider vs surface", fallbackColors.divider, fallbackSurface, chromeFloor)
                    checkContrast(failures, "$tag $fallbackLabel labelColor vs surface", fallbackColors.labelColor, fallbackSurface, textFloor)
                }
            }
        }

        assertTrue(
            "Cyberpunk tactical colors contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveCyberpunkTacticalFrameColorsMeetContrastForSingleAndDualZoneAcrossAll64PalettesAndProfiles() {
        assertEquals(64, Palettes.ALL.size)
        val profiles = listOf(
            Triple("STANDARD", LayoutPacks.CYBERPUNK, false),
            Triple("OLED_VOID", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), false),
            Triple("HIGH_CONTRAST", LayoutPacks.CYBERPUNK, true),
            Triple("OLED_VOID_HIGH_CONTRAST", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), true),
        )
        val failures = mutableListOf<String>()

        for ((profileName, layout, highContrast) in profiles) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val tag = "$profileName/${palette.key}"
                val fallbackSurface = cs.surface.copy(alpha = 1f)

                // 1. Single-zone opaque container
                val singleOpaque = resolveCyberpunkTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = cs.surfaceContainerLow,
                    colorScheme = cs,
                    topSurfaceColor = null,
                    highContrast = highContrast,
                )
                assertEquals("$tag single-zone opaque topBorderColor must equal bottomBorderColor", singleOpaque.bottomBorderColor, singleOpaque.topBorderColor)
                assertEquals("$tag single-zone opaque tickColor must equal bottomBorderColor", singleOpaque.bottomBorderColor, singleOpaque.tickColor)
                checkContrast(failures, "$tag single-zone opaque bottom", singleOpaque.bottomBorderColor, cs.surfaceContainerLow, chromeFloor)

                // 2. Dual-zone opaque container + opaque top header strip
                val dualOpaqueHeader = resolveCyberpunkTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = cs.surfaceContainerLow,
                    colorScheme = cs,
                    topSurfaceColor = cs.primaryContainer,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag dual-zone opaque header top", dualOpaqueHeader.topBorderColor, cs.primaryContainer, chromeFloor)
                checkContrast(failures, "$tag dual-zone opaque header tick", dualOpaqueHeader.tickColor, cs.primaryContainer, chromeFloor)
                checkContrast(failures, "$tag dual-zone opaque header bottom", dualOpaqueHeader.bottomBorderColor, cs.surfaceContainerLow, chromeFloor)

                // 3. Dual-zone translucent container + translucent header strip
                val translucentContainer = cs.surfaceContainerLow.copy(alpha = 0.85f)
                val resolvedOpaqueContainer = ColorContrast.compositeOver(
                    foreground = translucentContainer,
                    background = fallbackSurface,
                )
                val translucentHeader = cs.primary.copy(alpha = 0.24f)
                val compositedHeader = ColorContrast.compositeOver(
                    foreground = translucentHeader,
                    background = resolvedOpaqueContainer,
                )
                val dualTranslucent = resolveCyberpunkTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = translucentContainer,
                    colorScheme = cs,
                    topSurfaceColor = translucentHeader,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag dual-zone translucent top vs composited header", dualTranslucent.topBorderColor, compositedHeader, chromeFloor)
                checkContrast(failures, "$tag dual-zone translucent tick vs composited header", dualTranslucent.tickColor, compositedHeader, chromeFloor)
                checkContrast(failures, "$tag dual-zone translucent bottom vs tint", dualTranslucent.bottomBorderColor, translucentContainer.copy(alpha = 1f), chromeFloor)
                checkContrast(failures, "$tag dual-zone translucent bottom vs composited container", dualTranslucent.bottomBorderColor, resolvedOpaqueContainer, chromeFloor)

                // 4. Dual-zone transparent container + translucent header falls back to colorScheme.surface
                val headerOverFallback = ColorContrast.compositeOver(
                    foreground = translucentHeader,
                    background = fallbackSurface,
                )
                val dualTransparentContainer = resolveCyberpunkTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = Color.Transparent,
                    colorScheme = cs,
                    topSurfaceColor = translucentHeader,
                    highContrast = highContrast,
                )
                checkContrast(failures, "$tag dual-zone transparent container top", dualTransparentContainer.topBorderColor, headerOverFallback, chromeFloor)
                checkContrast(failures, "$tag dual-zone transparent container tick", dualTransparentContainer.tickColor, headerOverFallback, chromeFloor)
                checkContrast(failures, "$tag dual-zone transparent container bottom", dualTransparentContainer.bottomBorderColor, fallbackSurface, chromeFloor)
            }
        }

        assertTrue(
            "Cyberpunk dual-zone frame resolver contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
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
