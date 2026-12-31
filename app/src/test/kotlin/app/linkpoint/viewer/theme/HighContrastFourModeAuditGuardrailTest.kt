package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.SOUND_RADAR_SIDE_TICK_ALPHA
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveChamferedSliderInactiveStrokeColor
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarBackdropColor
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderColors
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveLcarsSliderColors
import app.linkpoint.viewer.ui.components.resolveTerminalBannerColors
import app.linkpoint.viewer.ui.resolveAdaptiveNavOverflowChevronTint
import app.linkpoint.viewer.ui.resolveHud2dSnapGridContrastColors
import app.linkpoint.viewer.ui.resolveSettingsAccentBadgeColors
import app.linkpoint.viewer.ui.resolveShellTabBadgeColors
import app.linkpoint.viewer.ui.resolveSoundRadarContrastColors
import app.linkpoint.viewer.ui.resolveTerminalBarHeaderRuleStrokeWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 4-mode × 64-palette pure-JVM WCAG 2.1 contrast guardrail covering:
 * - Standard (`LayoutPacks.CYBERPUNK`, `highContrast = false`)
 * - OLED Void (`LayoutPacks.LCARS`, `highContrast = false`)
 * - High Contrast (`LayoutPacks.CYBERPUNK`, `highContrast = true`)
 * - OLED Void High Contrast (`LayoutPacks.LCARS`, `highContrast = true`)
 *
 * Verifies all six shared controls and HUD overlays plus direct unit tests for
 * [ColorContrast.ensureMinContrastOnTranslucentHalo].
 */
class HighContrastFourModeAuditGuardrailTest {

    private data class AuditDisplayMode(
        val label: String,
        val layout: LayoutPack,
        val highContrast: Boolean,
    )

    private companion object {
        val FOUR_MODES = listOf(
            AuditDisplayMode("std", LayoutPacks.CYBERPUNK, highContrast = false),
            AuditDisplayMode("void", LayoutPacks.LCARS, highContrast = false),
            AuditDisplayMode("hc", LayoutPacks.CYBERPUNK, highContrast = true),
            AuditDisplayMode("void-hc", LayoutPacks.LCARS, highContrast = true),
        )

        val TERMINAL_CHROME_MODES = FOUR_MODES + listOf(
            AuditDisplayMode("terminal-std", LayoutPacks.TERMINAL, highContrast = false),
            AuditDisplayMode("terminal-hc", LayoutPacks.TERMINAL, highContrast = true),
        )
    }

    @Test
    fun ensureMinContrastOnTranslucentHaloClampsAgainstBlackAndWhiteAtTranslucentAlphas() {
        val halos = listOf(
            "dark@0.90" to Color(0xFF14181F).copy(alpha = 0.90f),
            "dark@0.94" to Color(0xFF14181F).copy(alpha = 0.94f),
            "light@0.90" to Color(0xFFF2F4F8).copy(alpha = 0.90f),
            "light@0.94" to Color(0xFFF2F4F8).copy(alpha = 0.94f),
            "slateDark@0.90" to Color(0xFF202632).copy(alpha = 0.90f),
            "ivoryLight@0.94" to Color(0xFFEBE7DC).copy(alpha = 0.94f),
        )
        val foregrounds = listOf(
            "cyan" to Color(0xFF00B8D4),
            "amber" to Color(0xFFD98A1A),
            "slate" to Color(0xFF5A6577),
            "magenta" to Color(0xFFAA3388),
        )
        val floors = listOf(ColorContrast.WCAG_AA_CHROME, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)

        for ((haloLabel, halo) in halos) {
            val overBlack = ColorContrast.compositeOver(halo, ColorContrast.BLACK)
            val overWhite = ColorContrast.compositeOver(halo, ColorContrast.WHITE)
            for ((fgLabel, fg) in foregrounds) {
                for (minRatio in floors) {
                    val clamped = ColorContrast.ensureMinContrastOnTranslucentHalo(
                        fg = fg,
                        halo = halo,
                        minRatio = minRatio,
                    )
                    val ratioOverBlack = ColorContrast.contrastRatio(clamped, overBlack)
                    val ratioOverWhite = ColorContrast.contrastRatio(clamped, overWhite)
                    assertTrue(
                        "$fgLabel on $haloLabel over BLACK (${"%.2f".format(ratioOverBlack)}:1) < $minRatio:1",
                        ratioOverBlack >= minRatio,
                    )
                    assertTrue(
                        "$fgLabel on $haloLabel over WHITE (${"%.2f".format(ratioOverWhite)}:1) < $minRatio:1",
                        ratioOverWhite >= minRatio,
                    )
                }
            }
        }

        // Already-passing foregrounds must be returned unchanged.
        val darkHalo = Color(0xFF080A0D).copy(alpha = 0.94f)
        val brightFg = Color(0xFFE6F7FF)
        assertEquals(
            brightFg,
            ColorContrast.ensureMinContrastOnTranslucentHalo(
                fg = brightFg,
                halo = darkHalo,
                minRatio = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            ),
        )
    }

    @Test
    fun allSixControlsAndOverlaysMeetWcagContrastFloorsAcrossAll64PalettesAndFourDisplayModes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (mode in FOUR_MODES) {
                val cs = buildLinkpointColorScheme(palette, mode.layout, highContrast = mode.highContrast)
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = mode.layout,
                    scheme = cs,
                    highContrast = mode.highContrast,
                )
                val look = LookResolver.resolve(mode.layout, cs, extra, highContrast = mode.highContrast)
                val textFloor = ColorContrast.textFloor(mode.highContrast)
                val chromeFloor = ColorContrast.chromeFloor(mode.highContrast)
                val tag = "${palette.key}[${mode.label}]"

                // 1. SettingsAccentBadge
                val badgeAccents = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "info" to extra.info,
                )
                for ((accentName, accent) in badgeAccents) {
                    val badge = resolveSettingsAccentBadgeColors(
                        layout = mode.layout,
                        colorScheme = cs,
                        look = look,
                        accent = accent,
                    )
                    checkOpaqueContrast(
                        failures,
                        "$tag SettingsAccentBadge($accentName) text",
                        badge.contentColor,
                        badge.containerColor,
                        textFloor,
                    )
                    val border = badge.border
                    assertNotNull("$tag SettingsAccentBadge($accentName) border must not be null", border)
                    val borderColor = (border!!.brush as SolidColor).value
                    checkOpaqueContrast(
                        failures,
                        "$tag SettingsAccentBadge($accentName) border",
                        borderColor,
                        badge.containerColor,
                        chromeFloor,
                    )
                }

                // 2. AccessibleControlsDefaults.resolveStatusCardColors
                val blendFractions = listOf<Float?>(null, 0.14f)
                for (tone in StatusBadgeTone.entries) {
                    for (blend in blendFractions) {
                        val card = AccessibleControlsDefaults.resolveStatusCardColors(
                            tone = tone,
                            parentSurface = cs.surfaceContainerHigh,
                            surfaceVariant = cs.surfaceVariant,
                            onSurface = cs.onSurface,
                            onSurfaceVariant = cs.onSurfaceVariant,
                            primary = cs.primary,
                            error = cs.error,
                            ok = extra.ok,
                            warn = extra.warn,
                            outlineVariant = cs.outlineVariant,
                            blendFraction = blend,
                            rawTitleAccent = cs.primary,
                            highContrast = mode.highContrast,
                        )
                        val cardTag = "$tag StatusCard(tone=$tone,blend=$blend)"
                        checkOpaqueContrast(failures, "$cardTag primaryText", card.primaryTextColor, card.effectiveBackground, textFloor)
                        checkOpaqueContrast(failures, "$cardTag titleAccent", card.titleAccentColor, card.effectiveBackground, textFloor)
                        checkOpaqueContrast(failures, "$cardTag secondaryText", card.secondaryTextColor, card.effectiveBackground, textFloor)
                        checkOpaqueContrast(failures, "$cardTag iconTint", card.iconTint, card.effectiveBackground, chromeFloor)
                        checkOpaqueContrast(failures, "$cardTag borderVsInner", card.borderColor, card.effectiveBackground, chromeFloor)
                        checkOpaqueContrast(failures, "$cardTag borderVsParent", card.borderColor, cs.surfaceContainerHigh, chromeFloor)
                    }
                }

                // 3. resolveDesktopTaskbarControlBorderColors
                val taskbarBackdrop = resolveDesktopTaskbarBackdropColor(
                    colorScheme = cs,
                    surfaceTreatment = look.surfaceTreatment,
                    isSharpBevel = LookResolver.isSharpBevel(mode.layout),
                    glassEnabled = false,
                    isPressEditorial = mode.layout.navChrome == NavChrome.BOTTOM_EDITORIAL,
                )
                val taskbarCases = listOf(
                    Triple("focusedPill", cs.primaryContainer, true to false),
                    Triple("openPill", cs.surfaceContainerHigh, false to false),
                    Triple("minimizedPill", cs.surfaceContainerLow, false to true),
                    Triple("activeToggle", cs.primaryContainer, true to false),
                    Triple("inactiveToggle", cs.surfaceContainerHigh, false to false),
                )
                for ((caseName, containerColor, flags) in taskbarCases) {
                    val chrome = resolveDesktopTaskbarControlBorderColors(
                        colorScheme = cs,
                        containerColor = containerColor,
                        taskbarBackdrop = taskbarBackdrop,
                        isActive = flags.first,
                        isMinimized = flags.second,
                        highContrast = mode.highContrast,
                    )
                    checkOpaqueContrast(failures, "$tag taskbar.$caseName borderVsInner", chrome.borderColor, chrome.containerColor, chromeFloor)
                    checkOpaqueContrast(failures, "$tag taskbar.$caseName borderVsBackdrop", chrome.borderColor, taskbarBackdrop, chromeFloor)
                }

                // 4. resolveChamferedSliderInactiveStrokeColor
                val inactiveStroke = resolveChamferedSliderInactiveStrokeColor(
                    controlBorder = look.controlBorder,
                    trackFill = extra.trackFill,
                    highContrast = mode.highContrast,
                )
                checkOpaqueContrast(failures, "$tag chamferedSlider inactiveStroke", inactiveStroke, extra.trackFill, chromeFloor)

                // 4b. resolveLcarsSliderColors (enabled + disabled LCARS slider contrast across 6-surface envelope)
                if (mode.layout == LayoutPacks.LCARS) {
                    val stateTokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = extra.trackFill,
                        highContrast = mode.highContrast,
                    )
                    val enabledLcarsSlider = resolveLcarsSliderColors(
                        look = look,
                        colorScheme = cs,
                        trackFill = extra.trackFill,
                        trackOutline = extra.trackOutline,
                        stateTokens = stateTokens,
                        enabled = true,
                        highContrast = mode.highContrast,
                    )
                    val disabledLcarsSlider = resolveLcarsSliderColors(
                        look = look,
                        colorScheme = cs,
                        trackFill = extra.trackFill,
                        trackOutline = extra.trackOutline,
                        stateTokens = stateTokens,
                        enabled = false,
                        highContrast = mode.highContrast,
                    )
                    val surfaceOpaque = cs.surface.copy(alpha = 1f)
                    val opaqueOverSurface: (Color) -> Color = { color ->
                        if (color.alpha < 1f) {
                            ColorContrast.blend(surfaceOpaque, color, color.alpha)
                        } else {
                            color.copy(alpha = 1f)
                        }
                    }
                    val lcarsSliderSurfaces = listOf(
                        "cardSurface" to opaqueOverSurface(look.cardSurface),
                        "background" to opaqueOverSurface(cs.background),
                        "surface" to surfaceOpaque,
                        "surfaceContainer" to opaqueOverSurface(cs.surfaceContainer),
                        "surfaceContainerHigh" to opaqueOverSurface(cs.surfaceContainerHigh),
                        "surfaceContainerHighest" to opaqueOverSurface(cs.surfaceContainerHighest),
                    )
                    for ((surfaceName, surfaceColor) in lcarsSliderSurfaces) {
                        checkOpaqueContrast(
                            failures,
                            "$tag lcarsSlider.enabled.unfilledSegmentOutline over $surfaceName",
                            enabledLcarsSlider.unfilledSegmentOutline,
                            surfaceColor,
                            chromeFloor,
                        )
                        checkOpaqueContrast(
                            failures,
                            "$tag lcarsSlider.disabled.filledSegmentFill over $surfaceName",
                            disabledLcarsSlider.filledSegmentFill,
                            surfaceColor,
                            chromeFloor,
                        )
                        checkOpaqueContrast(
                            failures,
                            "$tag lcarsSlider.disabled.thumbFill over $surfaceName",
                            disabledLcarsSlider.thumbFill,
                            surfaceColor,
                            chromeFloor,
                        )
                        checkOpaqueContrast(
                            failures,
                            "$tag lcarsSlider.disabled.unfilledSegmentOutline over $surfaceName",
                            disabledLcarsSlider.unfilledSegmentOutline,
                            surfaceColor,
                            chromeFloor,
                        )
                    }
                    checkOpaqueContrast(
                        failures,
                        "$tag lcarsSlider.enabled.unfilledSegmentOutline over unfilledSegmentFill",
                        enabledLcarsSlider.unfilledSegmentOutline,
                        enabledLcarsSlider.unfilledSegmentFill,
                        chromeFloor,
                    )
                    checkOpaqueContrast(
                        failures,
                        "$tag lcarsSlider.disabled.unfilledSegmentOutline over unfilledSegmentFill",
                        disabledLcarsSlider.unfilledSegmentOutline,
                        disabledLcarsSlider.unfilledSegmentFill,
                        chromeFloor,
                    )
                    checkOpaqueContrast(
                        failures,
                        "$tag lcarsSlider.disabled.thumbBorder over thumbFill",
                        disabledLcarsSlider.thumbBorder,
                        disabledLcarsSlider.thumbFill,
                        chromeFloor,
                    )
                }

                // 5. resolveHud2dSnapGridContrastColors
                val snapGrid = resolveHud2dSnapGridContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    highContrast = mode.highContrast,
                )
                checkTranslucentHaloContrast(failures, "$tag snapGrid.outerGuide", snapGrid.outerGuide, snapGrid.outerGuideHalo, chromeFloor)
                checkTranslucentHaloContrast(failures, "$tag snapGrid.gridLine", snapGrid.gridLine, snapGrid.gridLineHalo, chromeFloor)
                checkTranslucentHaloContrast(failures, "$tag snapGrid.cornerTick", snapGrid.cornerTick, snapGrid.cornerTickHalo, chromeFloor)
                checkTranslucentHaloContrast(failures, "$tag snapGrid.activeSnap", snapGrid.activeSnap, snapGrid.activeSnapHalo, chromeFloor)
                checkTranslucentHaloContrast(failures, "$tag snapGrid.deflectedSnap", snapGrid.deflectedSnap, snapGrid.deflectedSnapHalo, chromeFloor)

                // 6. resolveSoundRadarContrastColors
                val radar = resolveSoundRadarContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    highContrast = mode.highContrast,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.cyberpunkPerimeter",
                    radar.cyberpunkPerimeter,
                    radar.cyberpunkPerimeterHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.cyberpunkCardinalTick",
                    radar.cyberpunkCardinalTick,
                    radar.cyberpunkTickHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.cyberpunkDiagonalTick",
                    radar.cyberpunkDiagonalTick,
                    radar.cyberpunkTickHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.pipBoyCardinalTick",
                    radar.pipBoyCardinalTick,
                    radar.pipBoyTickHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.pipBoyMinorTick",
                    radar.pipBoyMinorTick,
                    radar.pipBoyTickHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.stargatePrimaryChevron",
                    radar.stargatePrimaryChevron,
                    radar.stargateChevronHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.stargateSecondaryChevron",
                    radar.stargateSecondaryChevron,
                    radar.stargateChevronHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.artDecoOuterPerimeter",
                    radar.artDecoOuterPerimeter,
                    radar.artDecoPerimeterHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.artDecoInnerPerimeter",
                    radar.artDecoInnerPerimeter,
                    radar.artDecoPerimeterHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.artDecoCardinalTick",
                    radar.artDecoCardinalTick,
                    radar.artDecoTickHalo,
                    chromeFloor,
                )
                checkTranslucentHaloContrast(
                    failures,
                    "$tag soundRadar.artDecoDiagonalTick",
                    radar.artDecoDiagonalTick,
                    radar.artDecoTickHalo,
                    chromeFloor,
                )
            }
        }

        // Verify TOP_PIVOT layout preserves borderless SettingsAccentBadge while clamping label text.
        val topPivotPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
        val samplePalette = Palettes.ALL.first()
        for (hc in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(samplePalette, topPivotPack, highContrast = hc)
            val extra = buildLinkpointExtraColors(samplePalette, topPivotPack, scheme = cs, highContrast = hc)
            val look = LookResolver.resolve(topPivotPack, cs, extra, highContrast = hc)
            val badge = resolveSettingsAccentBadgeColors(topPivotPack, cs, look, cs.primary)
            assertNull("TOP_PIVOT SettingsAccentBadge must omit border", badge.border)
            checkOpaqueContrast(
                failures,
                "${samplePalette.key}[topPivot,hc=$hc] SettingsAccentBadge text",
                badge.contentColor,
                badge.containerColor,
                ColorContrast.textFloor(hc),
            )
        }

        assertTrue(
            "4-mode × 64-palette WCAG 2.1 contrast audit failed (${failures.size} failures):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun terminalChromeHelpersMeetWcagContrastFloorsAcrossAll64PalettesAndModes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (mode in TERMINAL_CHROME_MODES) {
                val cs = buildLinkpointColorScheme(palette, mode.layout, highContrast = mode.highContrast)
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = mode.layout,
                    scheme = cs,
                    highContrast = mode.highContrast,
                )
                val look = LookResolver.resolve(mode.layout, cs, extra, highContrast = mode.highContrast)
                val textFloor = ColorContrast.textFloor(mode.highContrast)
                val chromeFloor = ColorContrast.chromeFloor(mode.highContrast)
                val tag = "${palette.key}[${mode.label}]"

                // 1. resolveShellTabBadgeColors (inactive + active across tab containers)
                val inactiveBadge = resolveShellTabBadgeColors(
                    colorScheme = cs,
                    active = false,
                    highContrast = mode.highContrast,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag ShellTabBadge(inactive) text",
                    inactiveBadge.content,
                    inactiveBadge.container,
                    textFloor,
                )
                val tabContainers = listOf(
                    "primaryContainer" to cs.primaryContainer,
                    "surfaceContainerHigh" to cs.surfaceContainerHigh,
                )
                for ((containerName, tabContainer) in tabContainers) {
                    val activeBadge = resolveShellTabBadgeColors(
                        colorScheme = cs,
                        active = true,
                        activeTabContainerColor = tabContainer,
                        highContrast = mode.highContrast,
                    )
                    checkOpaqueContrast(
                        failures,
                        "$tag ShellTabBadge(active,$containerName) container",
                        activeBadge.container,
                        tabContainer,
                        chromeFloor,
                    )
                    checkOpaqueContrast(
                        failures,
                        "$tag ShellTabBadge(active,$containerName) text",
                        activeBadge.content,
                        activeBadge.container,
                        textFloor,
                    )
                }

                // 2. resolveAdaptiveNavOverflowChevronTint
                val navFadeSurfaces = listOf(
                    "surfaceContainer" to cs.surfaceContainer,
                    "surface" to cs.surface,
                )
                for ((surfaceName, fadeColor) in navFadeSurfaces) {
                    val chevronTint = resolveAdaptiveNavOverflowChevronTint(
                        colorScheme = cs,
                        look = look,
                        surfaceTreatment = look.surfaceTreatment,
                        fadeColor = fadeColor,
                        glassEnabled = false,
                    )
                    checkOpaqueContrast(
                        failures,
                        "$tag AdaptiveNavOverflowChevron($surfaceName)",
                        chevronTint,
                        fadeColor,
                        chromeFloor,
                    )
                }

                // 3. resolveTerminalBannerColors
                val banner = resolveTerminalBannerColors(
                    layout = mode.layout,
                    colorScheme = cs,
                    look = look,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag ThemedTerminalBanner promptText",
                    banner.promptTextColor,
                    banner.containerColor,
                    textFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag ThemedTerminalBanner borderColor",
                    banner.borderColor,
                    banner.containerColor,
                    chromeFloor,
                )
                val bannerStrokeColor = (banner.border.brush as SolidColor).value
                assertEquals("$tag ThemedTerminalBanner border brush color mismatch", banner.borderColor, bannerStrokeColor)
                if (mode.highContrast && banner.border.width < 2.dp) {
                    failures += "$tag ThemedTerminalBanner border width ${banner.border.width} < 2.dp in High Contrast"
                }

                // 4. Taskbar look.borderStroke forwarding containerColor + extraBackgrounds = listOf(taskbarBackdrop)
                val taskbarBackdrop = resolveDesktopTaskbarBackdropColor(
                    colorScheme = cs,
                    surfaceTreatment = look.surfaceTreatment,
                    isSharpBevel = LookResolver.isSharpBevel(mode.layout),
                    glassEnabled = false,
                    isPressEditorial = mode.layout.navChrome == NavChrome.BOTTOM_EDITORIAL,
                )
                val taskbarCases = listOf(
                    Triple("focusedPill", cs.primaryContainer, true to false),
                    Triple("openPill", cs.surfaceContainerHigh, false to false),
                    Triple("minimizedPill", cs.surfaceContainerLow, false to true),
                    Triple("activeToggle", cs.primaryContainer, true to false),
                    Triple("inactiveToggle", cs.surfaceContainerHigh, false to false),
                )
                for ((caseName, rawContainerColor, flags) in taskbarCases) {
                    val chrome = resolveDesktopTaskbarControlBorderColors(
                        colorScheme = cs,
                        containerColor = rawContainerColor,
                        taskbarBackdrop = taskbarBackdrop,
                        isActive = flags.first,
                        isMinimized = flags.second,
                        highContrast = mode.highContrast,
                    )
                    val borderWidth = resolveDesktopTaskbarControlBorderWidth(
                        look = look,
                        isActive = flags.first,
                    )
                    if (borderWidth > 0.dp) {
                        val stroke = look.borderStroke(
                            color = chrome.borderColor,
                            width = borderWidth,
                            containerColor = chrome.containerColor,
                            extraBackgrounds = listOf(taskbarBackdrop),
                        )
                        val strokeColor = (stroke.brush as SolidColor).value
                        checkOpaqueContrast(
                            failures,
                            "$tag taskbar.$caseName borderStrokeVsInner",
                            strokeColor,
                            chrome.containerColor,
                            chromeFloor,
                        )
                        checkOpaqueContrast(
                            failures,
                            "$tag taskbar.$caseName borderStrokeVsBackdrop",
                            strokeColor,
                            taskbarBackdrop,
                            chromeFloor,
                        )
                    }
                }

                // 5. resolveTerminalBarHeaderRuleStrokeWidth for TERMINAL_BAR packs
                if (mode.layout == LayoutPacks.TERMINAL) {
                    val expandedChrome = resolveFloaterChromeInternal(
                        layout = mode.layout,
                        colorScheme = cs,
                        isActive = true,
                        isShaded = false,
                        highContrast = mode.highContrast,
                    )
                    val shadedChrome = resolveFloaterChromeInternal(
                        layout = mode.layout,
                        colorScheme = cs,
                        isActive = true,
                        isShaded = true,
                        highContrast = mode.highContrast,
                    )
                    val expandedRuleWidth = resolveTerminalBarHeaderRuleStrokeWidth(
                        chrome = expandedChrome,
                        shaded = false,
                    )
                    val shadedRuleWidth = resolveTerminalBarHeaderRuleStrokeWidth(
                        chrome = shadedChrome,
                        shaded = true,
                    )
                    if (expandedRuleWidth != expandedChrome.borderWidth.coerceAtLeast(1.dp)) {
                        failures += "$tag TERMINAL_BAR expanded rule width $expandedRuleWidth != ${expandedChrome.borderWidth.coerceAtLeast(1.dp)}"
                    }
                    if (mode.highContrast && expandedRuleWidth < 2.dp) {
                        failures += "$tag TERMINAL_BAR expanded rule width $expandedRuleWidth < 2.dp in High Contrast"
                    }
                    if (shadedRuleWidth != 0.dp) {
                        failures += "$tag TERMINAL_BAR shaded rule width $shadedRuleWidth != 0.dp"
                    }
                }
            }
        }

        assertTrue(
            "Terminal chrome 6-mode × 64-palette WCAG 2.1 contrast audit failed (${failures.size} failures):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun pipBoyMinorTickClampsAfterAlphaAndEnforcesOpaqueInHighContrast() {
        // 1. pipboy_manual must achieve >= 4.5:1 composited contrast in High Contrast (alpha 1.0f)
        //    and preserve 0.88f alpha with >= 3.0:1 composited contrast in standard mode.
        val pipBoyManual = Palettes.ALL.first { it.key == "pipboy_manual" }
        for (hc in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(pipBoyManual, LayoutPacks.PIP_BOY, highContrast = hc)
            val extra = buildLinkpointExtraColors(pipBoyManual, LayoutPacks.PIP_BOY, scheme = cs, highContrast = hc)
            val radar = resolveSoundRadarContrastColors(cs, extra, highContrast = hc)
            val expectedAlpha = if (hc) 1f else SOUND_RADAR_SIDE_TICK_ALPHA
            assertEquals(
                "pipboy_manual pipBoyMinorTick alpha mismatch for hc=$hc",
                expectedAlpha,
                radar.pipBoyMinorTick.alpha,
                0.005f,
            )
            val failures = mutableListOf<String>()
            checkTranslucentHaloContrast(
                failures,
                "pipboy_manual[hc=$hc] pipBoyMinorTick",
                radar.pipBoyMinorTick,
                radar.pipBoyTickHalo,
                ColorContrast.chromeFloor(hc),
            )
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        }

        // 2. Synthetic floor-clamped foregrounds at 3.0:1 and 4.5:1 must still meet floors after
        //    Porter-Duff compositing, preserving 0.88f alpha in standard mode when RGB clamping suffices.
        val sampleDark = Palettes.ALL.first { !it.light }
        val sampleLight = Palettes.ALL.first { it.light }
        for (samplePalette in listOf(sampleDark, sampleLight)) {
            for (hc in listOf(false, true)) {
                val floor = ColorContrast.chromeFloor(hc)
                val baseCs = buildLinkpointColorScheme(samplePalette, LayoutPacks.PIP_BOY, highContrast = hc)
                val baseExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.PIP_BOY, scheme = baseCs, highContrast = hc)
                val baselineRadar = resolveSoundRadarContrastColors(baseCs, baseExtra, highContrast = hc)
                // Construct a secondary color clamped right at the opaque floor (3.0:1 or 4.5:1).
                val floorClampedSecondary = ColorContrast.ensureMinContrastOnTranslucentHalo(
                    fg = Color(0xFF808080),
                    halo = baselineRadar.pipBoyTickHalo,
                    minRatio = floor,
                )
                val syntheticCs = baseCs.copy(secondary = floorClampedSecondary)
                val radar = resolveSoundRadarContrastColors(syntheticCs, baseExtra, highContrast = hc)
                val expectedAlpha = if (hc) 1f else SOUND_RADAR_SIDE_TICK_ALPHA
                assertEquals(
                    "Synthetic floor-clamped pipBoyMinorTick alpha mismatch for palette=${samplePalette.key} hc=$hc",
                    expectedAlpha,
                    radar.pipBoyMinorTick.alpha,
                    0.005f,
                )
                val failures = mutableListOf<String>()
                checkTranslucentHaloContrast(
                    failures,
                    "synthetic[${samplePalette.key},hc=$hc] pipBoyMinorTick",
                    radar.pipBoyMinorTick,
                    radar.pipBoyTickHalo,
                    floor,
                )
                assertTrue(failures.joinToString("\n"), failures.isEmpty())
            }
        }
    }

    private fun checkOpaqueContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg.copy(alpha = 1f), bg.copy(alpha = 1f))
        if (ratio < minRatio) {
            failures += "$label: ${"%.2f".format(ratio)}:1 < ${"%.2f".format(minRatio)}:1"
        }
    }

    private fun checkTranslucentHaloContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        halo: Color,
        minRatio: Double,
    ) {
        val overBlack = ColorContrast.compositeOver(halo, ColorContrast.BLACK)
        val overWhite = ColorContrast.compositeOver(halo, ColorContrast.WHITE)
        val fgOverBlack = ColorContrast.compositeOver(fg, overBlack)
        val fgOverWhite = ColorContrast.compositeOver(fg, overWhite)
        val ratioBlack = ColorContrast.contrastRatio(fgOverBlack, overBlack)
        val ratioWhite = ColorContrast.contrastRatio(fgOverWhite, overWhite)
        if (ratioBlack < minRatio) {
            failures += "$label (over BLACK): ${"%.2f".format(ratioBlack)}:1 < ${"%.2f".format(minRatio)}:1"
        }
        if (ratioWhite < minRatio) {
            failures += "$label (over WHITE): ${"%.2f".format(ratioWhite)}:1 < ${"%.2f".format(minRatio)}:1"
        }
    }
}
