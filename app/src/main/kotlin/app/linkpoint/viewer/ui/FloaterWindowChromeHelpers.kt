package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.bevelThicknessFor

private const val KEYBOARD_STEP_DP = 16
private const val KEYBOARD_FAST_STEP_DP = 48
internal const val FLOATER_TITLE_MIN_RESERVATION_DP = 64
internal const val FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP = 112

/**
 * Resolves the uniform frame inset needed so sharp-bevel floater children (titlebar and body)
 * sit cleanly inside the outer 3D bevel rings drawn by [ThemedSurface].
 */
internal fun resolveFloaterSharpBevelFrameInset(
    look: ResolvedLook,
    layout: LayoutPack,
    isSharpBevel: Boolean,
): Dp {
    if (!isSharpBevel) return 0.dp
    val thickness = bevelThicknessFor(look, layout)
    return if (look.retroControlBevel.doubleBevel) thickness * 2 else thickness
}

/**
 * Resolves the full rendered outer height of a shaded floating window, combining the titlebar
 * height floor (`maxOf(chrome.titleBarHeight, look.densityTokens.minTouchTarget)`) with the top
 * and bottom sharp-bevel frame insets (`sharpBevelFrameInset * 2`).
 */
internal fun resolveShadedFloaterOuterHeightDp(
    look: ResolvedLook,
    layout: LayoutPack,
): Dp {
    val chrome = look.resolveFloaterChrome(isActive = true, isShaded = true)
    val isSharpBevel = LookResolver.isSharpBevel(layout) || chrome.isBevelFrame
    val sharpBevelFrameInset = resolveFloaterSharpBevelFrameInset(
        look = look,
        layout = layout,
        isSharpBevel = isSharpBevel,
    )
    val headerHeightDp = maxOf(chrome.titleBarHeight, look.densityTokens.minTouchTarget)
    return headerHeightDp + (sharpBevelFrameInset * 2)
}

/**
 * Computes whether a floating window's titlebar is too narrow to fit its elbow badge, all visible
 * inline caption buttons at [minTouchTarget], any [extraActionWidth], titlebar gaps/padding, and a
 * minimum [minTitleWidth] reservation for the title text.
 */
internal fun shouldCollapseFloaterCaptionActions(
    floaterWidthDp: Dp,
    chrome: ResolvedFloaterChrome,
    minTouchTarget: Dp,
    elbowBadgeHorizontalPadding: Dp,
    useTrafficLightControls: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    minTitleWidth: Dp = FLOATER_TITLE_MIN_RESERVATION_DP.dp,
    extraActionWidth: Dp = 0.dp,
    measuredElbowBadgeWidth: Dp? = null,
): Boolean {
    val inlineButtonCount = 2 + (if (canMinimise) 1 else 0) + (if (canClose) 1 else 0)
    val buttonsWidth = minTouchTarget * inlineButtonCount
    val elbowSeparatorWidth = if (
        chrome.elbowBadge.visible &&
        chrome.elbowBadge.separatorColor != Color.Unspecified &&
        chrome.elbowBadge.separatorColor.alpha > 0f &&
        chrome.elbowBadge.separatorWidth > 0.dp
    ) {
        chrome.elbowBadge.separatorWidth
    } else {
        0.dp
    }
    val staticElbowBadgeWidth = if (chrome.elbowBadge.visible) {
        chrome.elbowBadge.elbowWidth + (elbowBadgeHorizontalPadding * 2) + elbowSeparatorWidth
    } else {
        0.dp
    }
    val elbowBadgeWidth = if (chrome.elbowBadge.visible) {
        measuredElbowBadgeWidth?.coerceAtLeast(0.dp) ?: staticElbowBadgeWidth
    } else {
        0.dp
    }
    val rowChildCount = 2 +
        (if (useTrafficLightControls) 1 else 0) +
        (if (chrome.elbowBadge.visible) 1 else 0) +
        (if (extraActionWidth > 0.dp) 1 else 0)
    val gapsWidth = chrome.titleBarGap * (rowChildCount - 1)
    val horizontalPadding = chrome.titleBarPadding.calculateLeftPadding(layoutDirection) +
        chrome.titleBarPadding.calculateRightPadding(layoutDirection)
    val requiredInlineWidth = horizontalPadding +
        elbowBadgeWidth +
        gapsWidth +
        minTitleWidth +
        buttonsWidth +
        extraActionWidth
    return floaterWidthDp < requiredInlineWidth
}

/**
 * Resolves whether [FloaterWindowFrame]'s drag state overlay should stroke a flat interactive
 * border. Suppresses flat borders for both sharp retro bevels and rounded Skeuomorph bevels,
 * matching [FloaterCaptionButton].
 */
internal fun shouldDrawFloaterInteractiveDragBorder(
    isSharpBevel: Boolean,
    isRoundedBevel: Boolean,
): Boolean = !isSharpBevel && !isRoundedBevel

/**
 * Pure keyboard handler for floating window movement (`Arrow` keys), resizing (`Shift + Arrow`
 * keys), and dismissing (`Escape` closes when [canClose] is true, or minimises when
 * `!canClose && canMinimise`).
 */
internal fun handleFloaterKeyEvent(
    event: KeyEvent,
    rect: LpRect,
    viewport: LpViewport,
    canClose: Boolean,
    canMinimise: Boolean = false,
    resizeOnly: Boolean = false,
    isCaptured: Boolean = true,
    shaded: Boolean = false,
    headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    onRectChange: (LpRect) -> Unit,
    onClose: () -> Unit,
    onMinimise: () -> Unit = {},
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.Escape && !isCaptured) {
        when {
            canClose -> {
                onClose()
                return true
            }

            canMinimise -> {
                onMinimise()
                return true
            }
        }
    }
    if (!isCaptured) return false
    val step = if (event.isAltPressed) KEYBOARD_FAST_STEP_DP else KEYBOARD_STEP_DP
    val isResize = resizeOnly || event.isShiftPressed
    val isHeightResize = isResize && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)
    val next = when (event.key) {
        Key.DirectionLeft -> if (isResize) rect.copy(widthDp = rect.widthDp - step) else rect.copy(xDp = rect.xDp - step)
        Key.DirectionRight -> if (isResize) rect.copy(widthDp = rect.widthDp + step) else rect.copy(xDp = rect.xDp + step)
        Key.DirectionUp -> if (isResize) rect.copy(heightDp = rect.heightDp - step) else rect.copy(yDp = rect.yDp - step)
        Key.DirectionDown -> if (isResize) rect.copy(heightDp = rect.heightDp + step) else rect.copy(yDp = rect.yDp + step)
        else -> return false
    }
    val clamped = LayoutPackStateController.enforceFloaterRect(
        rect = next,
        viewport = viewport,
        shaded = shaded && !isHeightResize,
        headerHeightDp = headerHeightDp,
    )
    if (clamped != rect) {
        onRectChange(clamped)
    }
    return true
}

/**
 * Resolved WCAG 2.1 AA non-text (`>= 3.0:1`) corner tick colors for Cyberpunk floating windows,
 * contrasting [topColor] against the opaque titlebar background and [bottomColor] against the
 * window body surface (or the opaque titlebar background when shaded).
 */
@Immutable
internal data class CyberpunkFloaterTickColors(
    val topColor: Color,
    val bottomColor: Color,
)

/**
 * Pure, JVM-testable resolver for [FloaterWindowFrame] Cyberpunk corner ticks, mirroring the
 * dual-zone surface clamping of `stargateTacticalFrameForSurface`.
 */
internal fun resolveCyberpunkFloaterTickColors(
    colorScheme: ColorScheme,
    windowSurface: Color,
    titleBarBackground: Color,
    isFocused: Boolean,
    shaded: Boolean = false,
    highContrast: Boolean = false,
): CyberpunkFloaterTickColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val accent = if (isFocused) colorScheme.primary else colorScheme.outlineVariant
    val opaqueWindowSurface = windowSurface.copy(alpha = 1f)
    val opaqueTitleBarBackground = ColorContrast.compositeOver(
        foreground = titleBarBackground,
        background = opaqueWindowSurface,
    )
    val bottomSurface = if (shaded) opaqueTitleBarBackground else opaqueWindowSurface
    return CyberpunkFloaterTickColors(
        topColor = ColorContrast.ensureMinContrast(
            fg = accent,
            bg = opaqueTitleBarBackground,
            minRatio = chromeFloor,
        ),
        bottomColor = ColorContrast.ensureMinContrast(
            fg = accent,
            bg = bottomSurface,
            minRatio = chromeFloor,
        ),
    )
}

/**
 * Resolves the outer `ThemedSurface` border for [FloaterWindowFrame], omitting [ResolvedFloaterChrome.border]
 * for glossy chrome (which draws its own specular rim), frosted glass chrome (which draws its own
 * AGSL rim), Stargate tactical frames (which draw chamfered corner brackets and chevron notches
 * via `stargateTacticalFrameForSurface`), and Art Deco geometric stepped frames (which draw their
 * own double-rule frame via `artDecoSteppedFrame`).
 */
internal fun resolveFloaterSurfaceBorder(
    chrome: ResolvedFloaterChrome,
    isGlossChrome: Boolean,
    isFrostedChrome: Boolean = false,
    isGeometricSteppedChrome: Boolean = false,
): BorderStroke? = if (isGlossChrome || isFrostedChrome || chrome.isStargateTacticalFrame || isGeometricSteppedChrome) {
    null
} else {
    chrome.border
}

/**
 * Resolves the effective shadow elevation for [FloaterWindowFrame], adding [dragElevationDelta]
 * while the window is actively being moved by its titlebar or resized from its corner handle
 * when [shadowPolicy] is [ShadowPolicy.ELEVATED].
 */
internal fun resolveFloaterEffectiveElevation(
    baseElevation: Dp,
    isDragging: Boolean,
    dragElevationDelta: Dp,
    shadowPolicy: ShadowPolicy = ShadowPolicy.ELEVATED,
): Dp = if (isDragging && shadowPolicy == ShadowPolicy.ELEVATED) {
    baseElevation + dragElevationDelta
} else {
    baseElevation
}

/**
 * Resolves the title [TextStyle] for [FloaterWindowFrame] from [chrome], [look], and [baseStyle].
 * [DesktopHeaderStyle.EDITORIAL] uses serif [ResolvedLook.bodyFontFamily] (`Source Serif 4`),
 * [FontWeight.SemiBold], tight `-0.25.sp` tracking, and `1.12x` line height on the compact
 * `titleSmall` scale so titles fit inside the `26.dp` Press title bar without clipping.
 */
internal fun resolveFloaterTitleTextStyle(
    chrome: ResolvedFloaterChrome,
    look: ResolvedLook,
    baseStyle: TextStyle,
): TextStyle = when {
    chrome.useMonospaceTitle -> baseStyle.copy(
        fontFamily = look.monoFontFamily,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = chrome.titleLetterSpacingEm.em,
    )

    chrome.headerStyle == DesktopHeaderStyle.EDITORIAL -> {
        val fontSize = baseStyle.fontSize
        baseStyle.copy(
            fontFamily = look.bodyFontFamily,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.25f).sp,
            lineHeight = if (fontSize.isSp) (fontSize.value * 1.12f).sp else baseStyle.lineHeight,
        )
    }

    else -> baseStyle.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = chrome.titleLetterSpacingEm.em,
    )
}

/**
 * Returns whether an expanded desktop floater should emit a separate [ThemedHorizontalDivider]
 * below its titlebar row. Headers that already draw their own bottom rule (`RULE`, `EDITORIAL`,
 * `TERMINAL_BAR`), omit header rules (`FLAT`), or join the titlebar badge directly to the body
 * rail (`LCARS_ELBOW`) return `false` to prevent double or severing dividers.
 */
internal fun shouldEmitFloaterHeaderDivider(headerStyle: DesktopHeaderStyle): Boolean = headerStyle != DesktopHeaderStyle.FLAT &&
    headerStyle != DesktopHeaderStyle.RULE &&
    headerStyle != DesktopHeaderStyle.EDITORIAL &&
    headerStyle != DesktopHeaderStyle.TERMINAL_BAR &&
    headerStyle != DesktopHeaderStyle.LCARS_ELBOW

/**
 * Resolves the bottom rule stroke width for [DesktopHeaderStyle.TERMINAL_BAR] floater titlebars.
 * Returns `0.dp` when [shaded] is `true` so the titlebar rule does not overlap the outer bottom
 * frame border, and matches [ResolvedFloaterChrome.borderWidth] (at least `1.dp`, scaling to
 * `2.dp` in High Contrast) when expanded.
 */
internal fun resolveTerminalBarHeaderRuleStrokeWidth(
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
): Dp = if (shaded) {
    0.dp
} else {
    chrome.borderWidth.coerceAtLeast(1.dp)
}

@Immutable
internal data class EditorialHeaderRuleGeometry(
    val primaryStrokeWidth: Dp,
    val secondaryStrokeWidth: Dp,
    val gap: Dp = 2.dp,
    val inset: Dp = 8.dp,
)

/**
 * Resolves the double bottom rule geometry for [DesktopHeaderStyle.EDITORIAL] floater titlebars.
 * Returns `null` when [shaded] is `true` so the titlebar rules do not overlap the outer bottom
 * frame border, preserves the `1.5.dp`/`0.5.dp` editorial pair in standard mode, and scales both
 * strokes to at least [ResolvedFloaterChrome.borderWidth] (`>= 2.dp`) in High Contrast mode.
 */
internal fun resolveEditorialHeaderRuleGeometry(
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
    highContrast: Boolean = false,
): EditorialHeaderRuleGeometry? {
    if (shaded) return null
    val effectiveHighContrast = highContrast || chrome.borderWidth >= 2.dp
    val baseStroke = chrome.borderWidth.coerceAtLeast(1.dp)
    return if (effectiveHighContrast) {
        val scaledBase = baseStroke.coerceAtLeast(2.dp)
        EditorialHeaderRuleGeometry(
            primaryStrokeWidth = (scaledBase * 1.5f).coerceAtLeast(2.dp),
            secondaryStrokeWidth = scaledBase,
        )
    } else {
        EditorialHeaderRuleGeometry(
            primaryStrokeWidth = maxOf(1.5.dp, baseStroke),
            secondaryStrokeWidth = 0.5.dp,
        )
    }
}
