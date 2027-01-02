package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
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
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ScreenHeaderCasing
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.resolveSharpBevelFrameInset
import kotlin.math.abs

private const val KEYBOARD_STEP_DP = 16
private const val KEYBOARD_FAST_STEP_DP = 48
const val FLOATER_TITLE_MIN_RESERVATION_DP = 64
const val FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP = 112
val MAC_AQUA_ORB_DIAMETER: Dp = 12.dp
val MAC_AQUA_ORB_GAP: Dp = 8.dp
val STARGATE_CHEVRON_BADGE_WIDTH: Dp = 16.dp
val STARGATE_CHEVRON_BADGE_HEIGHT: Dp = 12.dp
val ORBITAL_BEACON_DIAMETER: Dp = 8.dp

/**
 * Typed non-color symbol glyphs rendered inside [MacAquaTrafficLightOrbButton] on hover, press,
 * keyboard focus, high-contrast mode, or unfocused floater state.
 */
enum class MacAquaTrafficLightGlyph {
    CLOSE,
    MINIMISE,
    SHADE_COLLAPSE,
    SHADE_EXPAND,
}

/**
 * Computes the visual width of a compact Mac Aqua traffic-light orb cluster with [orbCount]
 * `12.dp` orbs separated by uniform `8.dp` inter-orb gaps and no leading void.
 */
fun resolveMacAquaTrafficLightClusterWidth(orbCount: Int): Dp {
    if (orbCount <= 0) return 0.dp
    return (MAC_AQUA_ORB_DIAMETER * orbCount) + (MAC_AQUA_ORB_GAP * (orbCount - 1))
}

/**
 * Partitions horizontal touch/pointer coordinates across [slotCount] Mac Aqua traffic-light orbs
 * cleanly at orb midpoints so overlapping `48.dp` touch targets always activate the nearest orb.
 */
fun resolveMacAquaTrafficLightSlotIndex(
    xPx: Float,
    slotCount: Int,
    orbDiameterPx: Float,
    orbGapPx: Float,
    layoutWidthPx: Float,
    isRtl: Boolean = false,
): Int {
    if (slotCount <= 1) return 0
    val effectiveX = if (isRtl) layoutWidthPx - xPx else xPx
    val pitchPx = orbDiameterPx + orbGapPx
    var bestIndex = 0
    var bestDistance = Float.POSITIVE_INFINITY
    for (index in 0 until slotCount) {
        val centerPx = (index * pitchPx) + (orbDiameterPx * 0.5f)
        val distance = abs(effectiveX - centerPx)
        if (distance < bestDistance) {
            bestDistance = distance
            bestIndex = index
        }
    }
    return bestIndex
}

/**
 * Calibrates the Mac Aqua traffic-light glyph stroke color against the effective orb fill
 * [dotColor] so glyphs meet [MacAquaAccessibilityPolicy.chromeFloor] across standard,
 * reduced-effects, and high-contrast modes.
 */
fun resolveMacAquaTrafficLightGlyphColor(
    dotColor: Color,
    preferred: Color,
    policy: MacAquaAccessibilityPolicy,
): Color = ColorContrast.ensureMinContrast(
    fg = preferred,
    bg = dotColor.copy(alpha = 1f),
    minRatio = policy.chromeFloor,
)

/**
 * Resolves the uniform frame inset needed so sharp-bevel floater children (titlebar and body)
 * sit cleanly inside the outer 3D bevel rings drawn by [ThemedSurface].
 */
fun resolveFloaterSharpBevelFrameInset(
    look: ResolvedLook,
    layout: LayoutPack,
    isSharpBevel: Boolean,
): Dp = resolveSharpBevelFrameInset(
    look = look,
    layout = layout,
    isSharpBevel = isSharpBevel,
)

/**
 * Resolves the full rendered outer height of a shaded floating window, combining the titlebar
 * height floor (`maxOf(chrome.titleBarHeight, look.densityTokens.minTouchTarget)`) with the top
 * and bottom sharp-bevel frame insets (`sharpBevelFrameInset * 2`).
 */
fun resolveShadedFloaterOuterHeightDp(
    look: ResolvedLook,
    layout: LayoutPack,
): Dp {
    val chrome = look.resolveFloaterChrome(isActive = true, isShaded = true)
    val isSharpBevel = !chrome.isWinampClassicChrome && (LookResolver.isSharpBevel(layout) || chrome.isBevelFrame)
    val sharpBevelFrameInset = resolveFloaterSharpBevelFrameInset(
        look = look,
        layout = layout,
        isSharpBevel = isSharpBevel,
    )
    val headerHeightDp = maxOf(chrome.titleBarHeight, look.densityTokens.minTouchTarget)
    return headerHeightDp + (sharpBevelFrameInset * 2)
}

private data class FloaterLeadingChromeBudget(
    val width: Dp,
    val childCount: Int,
)

private fun resolveFloaterLeadingChromeBudget(
    chrome: ResolvedFloaterChrome,
): FloaterLeadingChromeBudget {
    val hasStargateChevronBadge = chrome.headerStyle == DesktopHeaderStyle.STARGATE_TACTICAL
    val hasOrbitalBeacon = chrome.isOrbitalHudChrome
    val width = (if (hasStargateChevronBadge) STARGATE_CHEVRON_BADGE_WIDTH else 0.dp) +
        (if (hasOrbitalBeacon) ORBITAL_BEACON_DIAMETER else 0.dp)
    val childCount = (if (hasStargateChevronBadge) 1 else 0) +
        (if (hasOrbitalBeacon) 1 else 0)
    return FloaterLeadingChromeBudget(
        width = width,
        childCount = childCount,
    )
}

/**
 * Resolves the effective outer height of a shaded floating window for viewport clamping.
 *
 * When [wrapExtraActionToSecondRow] is `false`, returns [singleRowOuterHeightDp] unchanged.
 * When `true`, adds [measuredWrappedExtraActionRowHeightDp] when available, or a safe minimum
 * fallback height (`minTouchTarget + titleBarPadding.top + titleBarPadding.bottom`) before the
 * first layout measurement of `floater_extra_action_row_$panelId` completes.
 */
fun resolveEffectiveShadedFloaterOuterHeightDp(
    singleRowOuterHeightDp: Dp,
    wrapExtraActionToSecondRow: Boolean,
    measuredWrappedExtraActionRowHeightDp: Dp?,
    minTouchTarget: Dp,
    titleBarPadding: PaddingValues,
): Dp {
    if (!wrapExtraActionToSecondRow) return singleRowOuterHeightDp
    val fallbackWrappedRowHeightDp = minTouchTarget +
        titleBarPadding.calculateTopPadding() +
        titleBarPadding.calculateBottomPadding()
    val wrappedRowHeightDp = measuredWrappedExtraActionRowHeightDp
        ?.takeIf { it > 0.dp }
        ?: fallbackWrappedRowHeightDp
    return singleRowOuterHeightDp + wrappedRowHeightDp
}

/**
 * Computes whether a floating window's titlebar is too narrow to fit its elbow badge, all visible
 * inline caption buttons at [minTouchTarget], any [extraActionWidth], titlebar gaps/padding, and a
 * minimum [minTitleWidth] reservation for the title text.
 */
fun shouldCollapseFloaterCaptionActions(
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
    val buttonsWidth = if (useTrafficLightControls) {
        val trafficLightCount = 1 + (if (canMinimise) 1 else 0) + (if (canClose) 1 else 0)
        resolveMacAquaTrafficLightClusterWidth(trafficLightCount) + minTouchTarget
    } else {
        val inlineButtonCount = 2 + (if (canMinimise) 1 else 0) + (if (canClose) 1 else 0)
        minTouchTarget * inlineButtonCount
    }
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
    val leadingChrome = resolveFloaterLeadingChromeBudget(chrome)
    val rowChildCount = 2 +
        (if (useTrafficLightControls) 1 else 0) +
        (if (chrome.elbowBadge.visible) 1 else 0) +
        leadingChrome.childCount +
        (if (extraActionWidth > 0.dp) 1 else 0)
    val gapsWidth = chrome.titleBarGap * (rowChildCount - 1)
    val horizontalPadding = chrome.titleBarPadding.calculateLeftPadding(layoutDirection) +
        chrome.titleBarPadding.calculateRightPadding(layoutDirection)
    val requiredInlineWidth = horizontalPadding +
        elbowBadgeWidth +
        leadingChrome.width +
        gapsWidth +
        minTitleWidth +
        buttonsWidth +
        extraActionWidth
    return floaterWidthDp < requiredInlineWidth
}

/**
 * Returns `true` when [extraActionWidth] cannot fit on the titlebar row alongside the elbow
 * badge, leading titlebar decorations (Orbital beacon / Stargate chevron badge), the collapsed
 * caption buttons (overflow + close), gaps, padding, and a minimum title reservation, so the
 * extra action must move to a second header row instead of squeezing the weighted title text
 * to zero width (seen at font scale 2.0x on a 346dp LCARS floater).
 */
fun shouldWrapFloaterExtraActionToSecondRow(
    floaterWidthDp: Dp,
    chrome: ResolvedFloaterChrome,
    minTouchTarget: Dp,
    useTrafficLightControls: Boolean,
    canClose: Boolean,
    extraActionWidth: Dp,
    measuredElbowBadgeWidth: Dp?,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    minTitleWidth: Dp = 24.dp,
): Boolean {
    if (extraActionWidth <= 0.dp) return false
    val collapsedButtonsWidth = if (useTrafficLightControls) {
        (if (canClose) MAC_AQUA_ORB_DIAMETER else 0.dp) + minTouchTarget
    } else {
        minTouchTarget * (1 + if (canClose) 1 else 0)
    }
    val elbowWidth = if (chrome.elbowBadge.visible) {
        measuredElbowBadgeWidth?.coerceAtLeast(0.dp) ?: chrome.elbowBadge.elbowWidth
    } else {
        0.dp
    }
    val leadingChrome = resolveFloaterLeadingChromeBudget(chrome)
    val horizontalPadding = chrome.titleBarPadding.calculateLeftPadding(layoutDirection) +
        chrome.titleBarPadding.calculateRightPadding(layoutDirection)
    val gapsWidth = chrome.titleBarGap * 3
    val requiredWidth = horizontalPadding + elbowWidth + leadingChrome.width + gapsWidth +
        minTitleWidth + collapsedButtonsWidth + extraActionWidth
    return floaterWidthDp < requiredWidth
}

/**
 * Resolves whether [FloaterWindowFrame]'s drag state overlay should stroke a flat interactive
 * border. Suppresses flat borders for both sharp retro bevels and rounded Skeuomorph bevels,
 * matching [FloaterCaptionButton].
 */
fun shouldDrawFloaterInteractiveDragBorder(
    isSharpBevel: Boolean,
    isRoundedBevel: Boolean,
): Boolean = !isSharpBevel && !isRoundedBevel

/**
 * Pure keyboard handler for floating window movement (`Arrow` keys), resizing (`Shift + Arrow`
 * keys), and dismissing (`Escape` closes when [canClose] is true, or minimises when
 * `!canClose && canMinimise`).
 */
fun handleFloaterKeyEvent(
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
    val next = when (event.key) {
        Key.DirectionLeft -> if (isResize) rect.copy(widthDp = rect.widthDp - step) else rect.copy(xDp = rect.xDp - step)

        Key.DirectionRight -> if (isResize) rect.copy(widthDp = rect.widthDp + step) else rect.copy(xDp = rect.xDp + step)

        Key.DirectionUp -> if (isResize) {
            if (shaded) return true
            rect.copy(heightDp = rect.heightDp - step)
        } else {
            rect.copy(yDp = rect.yDp - step)
        }

        Key.DirectionDown -> if (isResize) {
            if (shaded) return true
            rect.copy(heightDp = rect.heightDp + step)
        } else {
            rect.copy(yDp = rect.yDp + step)
        }

        else -> return false
    }
    val clamped = LayoutPackStateController.enforceFloaterRect(
        rect = next,
        viewport = viewport,
        shaded = shaded,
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
data class CyberpunkFloaterTickColors(
    val topColor: Color,
    val bottomColor: Color,
)

/**
 * Pure, JVM-testable resolver for [FloaterWindowFrame] Cyberpunk corner ticks, mirroring the
 * dual-zone surface clamping of `stargateTacticalFrameForSurface`.
 */
fun resolveCyberpunkFloaterTickColors(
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
 * for glossy chrome (which draws its own specular rim), Stargate tactical frames (which draw chamfered
 * corner brackets and chevron notches via `stargateTacticalFrameForSurface`), and Art Deco geometric
 * stepped frames (which draw their own double-rule frame via `artDecoSteppedFrame`).
 *
 * Frosted glass chrome preserves [ResolvedFloaterChrome.border] so `ThemedSurfaceBackdropPolicy`
 * routes its solid active/inactive focus color and stroke width into the single AGSL glass rim
 * (`frostedRimBorderColor` / `frostedRimBorderWidth`) while keeping `surfaceBorder = null`.
 */
fun resolveFloaterSurfaceBorder(
    chrome: ResolvedFloaterChrome,
    isGlossChrome: Boolean,
    isFrostedChrome: Boolean = false,
    isGeometricSteppedChrome: Boolean = false,
): BorderStroke? = if (isGlossChrome || chrome.isStargateTacticalFrame || isGeometricSteppedChrome) {
    null
} else {
    chrome.border
}

/**
 * Resolves the effective shadow elevation for [FloaterWindowFrame], adding [dragElevationDelta]
 * while the window is actively being moved by its titlebar or resized from its corner handle
 * when [shadowPolicy] is [ShadowPolicy.ELEVATED].
 */
fun resolveFloaterEffectiveElevation(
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
 * Formats a desktop floater [title] according to [ResolvedFloaterChrome.titleCasing], while
 * preserving [DesktopHeaderStyle.TERMINAL_BAR] uppercase formatting so the caller's `"> "`
 * prompt prefix is not double-wrapped with brackets.
 */
fun resolveFloaterDisplayTitle(
    title: String,
    chrome: ResolvedFloaterChrome,
): String = when (chrome.titleCasing) {
    ScreenHeaderCasing.NONE -> title

    ScreenHeaderCasing.UPPERCASE -> title.uppercase()

    ScreenHeaderCasing.LOWERCASE -> title.lowercase()

    ScreenHeaderCasing.TERMINAL_BRACKET -> if (chrome.headerStyle == DesktopHeaderStyle.TERMINAL_BAR) {
        title.uppercase()
    } else {
        chrome.titleCasing.format(title)
    }
}

/**
 * Resolves the title [TextStyle] for [FloaterWindowFrame] from [chrome], [look], and [baseStyle].
 * [DesktopHeaderStyle.EDITORIAL] uses serif [ResolvedLook.bodyFontFamily] (`Source Serif 4`),
 * [ResolvedFloaterChrome.titleFontWeight], tight `-0.25.sp` tracking, and `1.12x` line height on
 * the compact `titleSmall` scale so titles fit inside the `26.dp` Press title bar without clipping.
 */
fun resolveFloaterTitleTextStyle(
    chrome: ResolvedFloaterChrome,
    look: ResolvedLook,
    baseStyle: TextStyle,
): TextStyle = when {
    chrome.useMonospaceTitle -> baseStyle.copy(
        fontFamily = look.monoFontFamily,
        fontWeight = chrome.titleFontWeight,
        letterSpacing = chrome.titleLetterSpacingEm.em,
    )

    chrome.headerStyle == DesktopHeaderStyle.EDITORIAL -> {
        val fontSize = baseStyle.fontSize
        baseStyle.copy(
            fontFamily = look.bodyFontFamily,
            fontWeight = chrome.titleFontWeight,
            letterSpacing = (-0.25f).sp,
            lineHeight = if (fontSize.isSp) (fontSize.value * 1.12f).sp else baseStyle.lineHeight,
        )
    }

    else -> baseStyle.copy(
        fontWeight = chrome.titleFontWeight,
        letterSpacing = chrome.titleLetterSpacingEm.em,
    )
}
