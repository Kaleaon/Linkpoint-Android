package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun resolveDesktopCornerShapeInternal(
    radius: Dp,
    forceSharp: Boolean = false,
    isChamfer: Boolean = false,
    chamferMode: ChamferMode? = null,
): Shape {
    if (forceSharp || radius <= 0.dp) return RectangleShape
    val effectiveChamferMode = chamferMode ?: if (isChamfer) {
        ChamferMode.SYMMETRIC_FOUR_CORNER
    } else {
        ChamferMode.NONE
    }
    return when (effectiveChamferMode) {
        ChamferMode.ASYMMETRIC_TWO_CORNER -> cyberpunkChamferShape(radius)
        ChamferMode.SYMMETRIC_FOUR_CORNER -> CutCornerShape(radius)
        ChamferMode.NONE -> RoundedCornerShape(radius)
    }
}

/**
 * Applies [DesktopTextTransform] deterministically using root locale casing.
 */
internal fun applyDesktopTextTransformInternal(
    text: String,
    transform: DesktopTextTransform,
): String = when (transform) {
    DesktopTextTransform.UPPERCASE -> text.uppercase()
    DesktopTextTransform.LOWERCASE -> text.lowercase()
    DesktopTextTransform.NONE -> text
}

/**
 * Derives a Compose shadow elevation [Dp] from a [DesktopShadowSpec].
 * Returns `0.dp` when disabled or when rendering a hard pixel shadow (`blurRadius == 0.dp`).
 */
internal fun resolveDesktopShadowElevationInternal(
    shadow: DesktopShadowSpec,
    maxElevation: Dp = 16.dp,
): Dp = when {
    !shadow.enabled -> 0.dp
    shadow.blurRadius <= 0.dp -> 0.dp
    else -> (shadow.blurRadius / 3f).coerceIn(1.dp, maxElevation)
}

private fun isPipBoyTerminalBar(
    desktopAdaptation: DesktopAdaptation,
    layout: LayoutPack?,
): Boolean = if (layout != null) {
    layout.navChrome == NavChrome.PIP_BOY
} else {
    val pipBoyWindowChrome = LayoutPacks.PIP_BOY.desktopAdaptation.windowChrome
    desktopAdaptation.windowChrome.headerStyle == DesktopHeaderStyle.TERMINAL_BAR &&
        desktopAdaptation.windowChrome.borderWidth == pipBoyWindowChrome.borderWidth &&
        desktopAdaptation.windowChrome.panelRadius == pipBoyWindowChrome.panelRadius
}

/**
 * Pure, JVM-testable resolver for [DesktopMenuBarTokens] (all 6 fields) and
 * [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
 * Enforces at least `48.dp` height (`DESKTOP_MIN_TARGET_SIZE`) for Android 48dp touch-target compliance.
 */
internal fun resolveDesktopMenuBarChromeInternal(
    desktopAdaptation: DesktopAdaptation,
    isSharpBevel: Boolean = false,
    isChamfer: Boolean = false,
    flatOverlayChrome: Boolean = false,
    chamferMode: ChamferMode? = null,
    layout: LayoutPack? = null,
): ResolvedDesktopMenuBarChrome {
    val menuBar = desktopAdaptation.menuBar
    val sweep = desktopAdaptation.sweep
    val controlShape = resolveDesktopCornerShapeInternal(
        radius = desktopAdaptation.windowChrome.controlRadius,
        forceSharp = isSharpBevel,
        isChamfer = isChamfer,
        chamferMode = chamferMode,
    )
    val dropdownShape = resolveDesktopCornerShapeInternal(
        radius = menuBar.dropdownRadius,
        forceSharp = isSharpBevel,
        isChamfer = isChamfer,
        chamferMode = chamferMode,
    )
    val titleCapShape = resolveDesktopCornerShapeInternal(
        radius = sweep.titleCapRadius,
        forceSharp = isSharpBevel,
        isChamfer = isChamfer,
        chamferMode = chamferMode,
    )
    val suppressShadow = isSharpBevel || flatOverlayChrome
    return ResolvedDesktopMenuBarChrome(
        height = menuBar.height.coerceAtLeast(48.dp),
        fontSize = menuBar.fontSize,
        letterSpacingEm = menuBar.letterSpacingEm,
        textTransform = menuBar.textTransform,
        controlShape = controlShape,
        dropdownRadius = menuBar.dropdownRadius,
        dropdownShape = dropdownShape,
        dropdownShadow = if (flatOverlayChrome) DesktopShadowSpec.NONE else menuBar.dropdownShadow,
        dropdownShadowElevation = if (suppressShadow) {
            0.dp
        } else {
            resolveDesktopShadowElevationInternal(menuBar.dropdownShadow)
        },
        elbowWidth = sweep.elbowWidth,
        titleCapRadius = sweep.titleCapRadius,
        titleCapShape = titleCapShape,
        accentBand = sweep.accentBand,
        showElbowBar = sweep.showElbowBar,
        showPipBoyTelemetryRule = isPipBoyTerminalBar(
            desktopAdaptation = desktopAdaptation,
            layout = layout,
        ),
    )
}

/**
 * Pure, JVM-testable resolver for [DesktopTaskbarTokens] (all 4 fields) and
 * [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
 * Enforces at least `48.dp` height (`DESKTOP_MIN_TARGET_SIZE`) for Android 48dp touch-target compliance.
 */
internal fun resolveDesktopTaskbarChromeInternal(
    desktopAdaptation: DesktopAdaptation,
    isSharpBevel: Boolean = false,
    isChamfer: Boolean = false,
    chamferMode: ChamferMode? = null,
    layout: LayoutPack? = null,
): ResolvedDesktopTaskbarChrome {
    val taskbar = desktopAdaptation.taskbar
    val sweep = desktopAdaptation.sweep
    val isMetroTaskbar = if (layout != null) {
        layout.look.head == HeadStyle.PIVOT &&
            layout.look.card == CardStyle.FLAT &&
            desktopAdaptation.menuBar.textTransform == DesktopTextTransform.LOWERCASE
    } else {
        desktopAdaptation.windowChrome.headerStyle == DesktopHeaderStyle.FLAT &&
            desktopAdaptation.menuBar.textTransform == DesktopTextTransform.LOWERCASE
    }
    return ResolvedDesktopTaskbarChrome(
        height = taskbar.height.coerceAtLeast(48.dp),
        buttonRadius = taskbar.buttonRadius,
        buttonShape = resolveDesktopCornerShapeInternal(
            radius = taskbar.buttonRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        ),
        dockAlignment = taskbar.dockAlignment,
        quickChatBorderRadius = taskbar.quickChatBorderRadius,
        quickChatShape = resolveDesktopCornerShapeInternal(
            radius = taskbar.quickChatBorderRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        ),
        elbowWidth = sweep.elbowWidth,
        titleCapRadius = sweep.titleCapRadius,
        titleCapShape = resolveDesktopCornerShapeInternal(
            radius = sweep.titleCapRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        ),
        accentBand = sweep.accentBand,
        showElbowBar = sweep.showElbowBar,
        labelTextTransform = if (isMetroTaskbar) DesktopTextTransform.LOWERCASE else DesktopTextTransform.NONE,
        useMonospaceDockLabels = !isMetroTaskbar,
        activeLabelFontWeight = if (isMetroTaskbar) FontWeight.Bold else FontWeight.SemiBold,
        inactiveLabelFontWeight = if (isMetroTaskbar) FontWeight.Light else FontWeight.Normal,
        showPipBoyTelemetryRule = isPipBoyTerminalBar(
            desktopAdaptation = desktopAdaptation,
            layout = layout,
        ),
    )
}

/**
 * Pure, JVM-testable resolver for [DesktopAdaptationCameraHudTokens] (all 3 fields) and
 * [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
 */
internal fun resolveDesktopCameraHudChromeInternal(
    desktopAdaptation: DesktopAdaptation,
    isSharpBevel: Boolean = false,
    flatOverlayChrome: Boolean = false,
    isChamfer: Boolean = false,
    chamferMode: ChamferMode? = null,
): ResolvedDesktopCameraHudChrome {
    val cameraHud = desktopAdaptation.cameraHud
    val sweep = desktopAdaptation.sweep
    val suppressShadow = isSharpBevel || flatOverlayChrome
    return ResolvedDesktopCameraHudChrome(
        panelRadius = cameraHud.panelRadius,
        panelShape = resolveDesktopCornerShapeInternal(
            radius = cameraHud.panelRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        ),
        buttonRadius = cameraHud.buttonRadius,
        buttonShape = resolveDesktopCornerShapeInternal(
            radius = cameraHud.buttonRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        ),
        shadow = if (flatOverlayChrome) DesktopShadowSpec.NONE else cameraHud.shadow,
        shadowElevation = if (suppressShadow) 0.dp else resolveDesktopShadowElevationInternal(cameraHud.shadow, maxElevation = 12.dp),
        elbowWidth = sweep.elbowWidth,
        titleCapRadius = sweep.titleCapRadius,
        titleCapShape = resolveDesktopCornerShapeInternal(
            radius = sweep.titleCapRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        ),
        accentBand = sweep.accentBand,
        showElbowBar = sweep.showElbowBar,
    )
}

private val DAYLIGHT_FALLBACK_WINDOW_SHADOW: DesktopShadowSpec = DesktopShadowSpec(
    enabled = true,
    offsetX = 0.dp,
    offsetY = 10.dp,
    blurRadius = 26.dp,
    color = Color(0x33000000),
)

private val DAYLIGHT_FALLBACK_DROPDOWN_SHADOW: DesktopShadowSpec = DesktopShadowSpec(
    enabled = true,
    offsetX = 0.dp,
    offsetY = 8.dp,
    blurRadius = 20.dp,
    color = Color(0x2E000000),
)

private fun resolveElevatedDesktopShadowSlot(
    packShadow: DesktopShadowSpec,
    defaultShadow: DesktopShadowSpec,
    paletteShadow: DesktopShadowSpec?,
    isLight: Boolean,
    lightFallback: DesktopShadowSpec? = null,
): DesktopShadowSpec {
    if (packShadow != defaultShadow) return packShadow
    if (paletteShadow != null && paletteShadow.enabled && paletteShadow.blurRadius > 0.dp) {
        return paletteShadow
    }
    return if (isLight && lightFallback != null) lightFallback else packShadow
}

internal fun mergePaletteDesktopShadowsInternal(
    layout: LayoutPack,
    base: DesktopAdaptation,
    paletteDesktopAdaptation: DesktopAdaptation?,
    isLight: Boolean,
    highContrast: Boolean = false,
): DesktopAdaptation {
    if (resolveOverlayShadowPolicy(layout, highContrast = highContrast) != ShadowPolicy.ELEVATED) return base
    val mergedWindowShadow = resolveElevatedDesktopShadowSlot(
        packShadow = base.windowChrome.shadow,
        defaultShadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        paletteShadow = paletteDesktopAdaptation?.windowChrome?.shadow,
        isLight = isLight,
        lightFallback = DAYLIGHT_FALLBACK_WINDOW_SHADOW,
    )
    val mergedDropdownShadow = resolveElevatedDesktopShadowSlot(
        packShadow = base.menuBar.dropdownShadow,
        defaultShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
        paletteShadow = paletteDesktopAdaptation?.menuBar?.dropdownShadow,
        isLight = isLight,
        lightFallback = DAYLIGHT_FALLBACK_DROPDOWN_SHADOW,
    )
    val mergedCameraHudShadow = resolveElevatedDesktopShadowSlot(
        packShadow = base.cameraHud.shadow,
        defaultShadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        paletteShadow = paletteDesktopAdaptation?.cameraHud?.shadow,
        isLight = isLight,
    )
    if (
        mergedWindowShadow == base.windowChrome.shadow &&
        mergedDropdownShadow == base.menuBar.dropdownShadow &&
        mergedCameraHudShadow == base.cameraHud.shadow
    ) {
        return base
    }
    return base.copy(
        windowChrome = base.windowChrome.copy(shadow = mergedWindowShadow),
        menuBar = base.menuBar.copy(dropdownShadow = mergedDropdownShadow),
        cameraHud = base.cameraHud.copy(shadow = mergedCameraHudShadow),
    )
}

internal fun normalizeZeroCornerDesktopAdaptationInternal(
    layout: LayoutPack,
    adaptation: DesktopAdaptation,
): DesktopAdaptation {
    if (!layout.collapsesToZeroCornerRadius ||
        layout.look.card == CardStyle.CHAMFER ||
        layout.navChrome == NavChrome.WINAMP_CLASSIC
    ) {
        return adaptation
    }
    val wc = adaptation.windowChrome
    val menuBar = adaptation.menuBar
    val taskbar = adaptation.taskbar
    val cameraHud = adaptation.cameraHud
    val sweep = adaptation.sweep
    val alreadyNormalized = wc.cornerStyle == DesktopCornerStyle.SHARP &&
        wc.panelRadius == 0.dp &&
        wc.controlRadius == 0.dp &&
        menuBar.dropdownRadius == 0.dp &&
        taskbar.buttonRadius == 0.dp &&
        taskbar.quickChatBorderRadius == 0.dp &&
        cameraHud.panelRadius == 0.dp &&
        cameraHud.buttonRadius == 0.dp &&
        sweep.titleCapRadius == 0.dp
    if (alreadyNormalized) return adaptation
    return adaptation.copy(
        windowChrome = wc.copy(
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 0.dp,
            controlRadius = 0.dp,
        ),
        menuBar = menuBar.copy(
            dropdownRadius = 0.dp,
        ),
        taskbar = taskbar.copy(
            buttonRadius = 0.dp,
            quickChatBorderRadius = 0.dp,
        ),
        cameraHud = cameraHud.copy(
            panelRadius = 0.dp,
            buttonRadius = 0.dp,
        ),
        sweep = sweep.copy(
            titleCapRadius = 0.dp,
        ),
    )
}
