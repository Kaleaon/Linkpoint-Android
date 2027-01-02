package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.chromeSurfaceUsesShaderBackdrop
import app.linkpoint.viewer.ui.components.rememberThemedChromeSurfaceDecoration
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveSheetShaderBottomCornerRadius
import app.linkpoint.viewer.ui.components.resolveSheetShaderCornerRadii
import app.linkpoint.viewer.ui.components.usesShaderBackdrop

/**
 * Resolves the [WindowInsetsSides] globally covered by floating overlay chrome so destination
 * content does not double-count safe-area insets already included in [LocalShellOverlayInsets].
 *
 * When floating top or bottom chrome is clamped strictly to the leading book pane
 * ([topCoversLeadingPaneOnly] / [bottomCoversLeadingPaneOnly]), `Top` and `Bottom` are excluded
 * from global consumption so trailing-pane content retains status-bar, cutout, and gesture-bar
 * insets while leading-pane split hosts still consume covered edges locally.
 */
fun resolveFloatingChromeCoveredSafeAreaSides(
    hasTopOverlayInset: Boolean = false,
    hasBottomOverlayInset: Boolean = false,
    hasStartOverlayInset: Boolean = false,
    topCoversLeadingPaneOnly: Boolean = false,
    bottomCoversLeadingPaneOnly: Boolean = false,
): WindowInsetsSides? {
    var sides: WindowInsetsSides? = null
    if (hasTopOverlayInset && !topCoversLeadingPaneOnly) {
        sides = sides?.plus(WindowInsetsSides.Top) ?: WindowInsetsSides.Top
    }
    if (hasBottomOverlayInset && !bottomCoversLeadingPaneOnly) {
        sides = sides?.plus(WindowInsetsSides.Bottom) ?: WindowInsetsSides.Bottom
    }
    if (hasStartOverlayInset) {
        sides = sides?.plus(WindowInsetsSides.Start) ?: WindowInsetsSides.Start
    }
    return sides
}

/**
 * Resolves the maximum width in [Dp] available to top canopy chrome inside a horizontal-split
 * leading pane (`BOOK` foldable posture or flat `WIDE_HORIZONTAL` tablet split).
 *
 * Returns `null` when [bookLeadingPaneWidthDp] is `null` (not clamped to a horizontal-split
 * leading pane). When [useStartRail] is `true`, subtracts [startRailWidthDp] (and any outer
 * [horizontalPadding]) so the canopy fits strictly between the floating start rail and the split
 * seam or vertical hinge. Callers measuring a post-rail container width (such as a docked start
 * rail shell in `WIDE_HORIZONTAL`) pass `useStartRail = false` so rail width is never subtracted
 * twice.
 */
fun resolveBookLeadingPaneCanopyMaxWidth(
    bookLeadingPaneWidthDp: Dp?,
    useStartRail: Boolean,
    startRailWidthDp: Dp = 0.dp,
    horizontalPadding: Dp = 0.dp,
): Dp? {
    if (bookLeadingPaneWidthDp == null) return null
    val occupiedStartWidth = if (useStartRail) startRailWidthDp.coerceAtLeast(0.dp) else 0.dp
    return (bookLeadingPaneWidthDp - occupiedStartWidth - horizontalPadding.coerceAtLeast(0.dp))
        .coerceAtLeast(0.dp)
}

/**
 * Combined non-IME safe-area [WindowInsets] covering system bars (status & navigation),
 * display cutouts (notches, punch-holes, waterfalls), and desktop/freeform window caption bars.
 *
 * Intentionally omits [WindowInsets.ime] so persistent chrome (top bars, navigation rails, and
 * `Scaffold` outer frames) remains anchored while [keyboardSafeScaffoldBody] or explicit
 * `.imePadding()` lifts text inputs above the soft keyboard.
 */
@Composable
fun safeAreaChromeInsets(): WindowInsets = WindowInsets.systemBars
    .union(WindowInsets.displayCutout)
    .union(WindowInsets.captionBar)

/**
 * Bottom-and-horizontal [WindowInsets] for snackbar hosts, unioning system navigation bars,
 * display cutouts, and the soft keyboard ([WindowInsets.ime]) so transient feedback stays clear
 * of gesture handles, 3-button navigation bars, side cutouts, and an open keyboard.
 */
@Composable
fun safeSnackbarInsets(): WindowInsets = WindowInsets.navigationBars
    .union(WindowInsets.displayCutout)
    .union(WindowInsets.ime)
    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

/**
 * Pads and consumes safe-area chrome insets (system bars, display cutouts, and desktop caption
 * bars) along the specified [sides]. Uses [WindowInsetsSides.Start]/[WindowInsetsSides.End]
 * rather than hardcoded left/right edges so RTL layouts mirror automatically.
 */
@Composable
fun Modifier.safeAreaChromePadding(sides: WindowInsetsSides): Modifier {
    val insets = safeAreaChromeInsets().only(sides)
    return this
        .windowInsetsPadding(insets)
        .consumeWindowInsets(insets)
}

/**
 * Pads and consumes all four edges of [safeAreaChromeInsets] (system bars, display cutouts,
 * and desktop caption bars) without IME insets so drawers, overlays, and full-screen dialogs
 * stay clear of cutouts and window title bars while pairing cleanly with `.imePadding()`.
 */
@Composable
fun Modifier.safeAreaChromePadding(): Modifier {
    val insets = safeAreaChromeInsets()
    return this
        .windowInsetsPadding(insets)
        .consumeWindowInsets(insets)
}

/**
 * Top-bar safe-area inset modifier covering top and horizontal edges
 * (status bar, desktop caption bar, and top/side display cutouts).
 */
@Composable
fun Modifier.safeTopBarPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

/**
 * Resolves the [WindowInsetsSides] for BOOK-posture leading-pane top-bar chrome.
 *
 * Applies only [WindowInsetsSides.Top] when [useStartRail] is `true` (because the start
 * navigation rail already consumes logical start safe-area insets) and
 * [WindowInsetsSides.Top] + [WindowInsetsSides.Start] otherwise, always omitting
 * [WindowInsetsSides.End] beside the vertical hinge.
 */
fun resolveBookLeadingTopBarSafeAreaSides(
    useStartRail: Boolean,
): WindowInsetsSides = if (useStartRail) {
    WindowInsetsSides.Top
} else {
    WindowInsetsSides.Top + WindowInsetsSides.Start
}

/**
 * Top-bar safe-area inset modifier for BOOK-posture leading-pane chrome, applying
 * [WindowInsetsSides.Top] when a start rail already consumes start insets and
 * [WindowInsetsSides.Top] + [WindowInsetsSides.Start] otherwise while omitting
 * [WindowInsetsSides.End] beside the vertical hinge.
 */
@Composable
fun Modifier.safeBookLeadingTopBarPadding(
    useStartRail: Boolean,
): Modifier = safeAreaChromePadding(resolveBookLeadingTopBarSafeAreaSides(useStartRail = useStartRail))

/**
 * Navigation-rail safe-area inset modifier covering start and vertical edges
 * (status bar, desktop caption bar, navigation bar, and start/top/bottom display cutouts).
 */
@Composable
fun Modifier.safeStartRailPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Start + WindowInsetsSides.Vertical)

/**
 * Bottom-bar safe-area inset modifier covering bottom and horizontal edges
 * (navigation bar and bottom/side display cutouts).
 */
@Composable
fun Modifier.safeBottomBarPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

/**
 * Bottom-bar safe-area inset modifier for BOOK-posture leading-pane chrome, covering only the
 * bottom and logical start edges so clamped bars sit cleanly against the leading pane's outer
 * edge without adding trailing-edge insets beside the vertical hinge.
 */
@Composable
fun Modifier.safeBookLeadingBottomBarPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Start)

/**
 * Returns the horizontal safe-area chrome inset width in dp matching [safeBottomBarPadding]
 * ([WindowInsetsSides.Horizontal]) or [safeBookLeadingBottomBarPadding]
 * ([WindowInsetsSides.Start] when [bookLeadingPaneOnly] is true).
 */
@Composable
fun rememberSafeAreaChromeHorizontalInsetWidthDp(
    bookLeadingPaneOnly: Boolean = false,
): Dp {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val sides = if (bookLeadingPaneOnly) WindowInsetsSides.Start else WindowInsetsSides.Horizontal
    val insets = safeAreaChromeInsets().only(sides)
    return with(density) {
        (insets.getLeft(this, layoutDirection) + insets.getRight(this, layoutDirection))
            .coerceAtLeast(0)
            .toDp()
    }
}

/**
 * Bottom-bar and IME safe-area inset modifier covering bottom and horizontal edges
 * (navigation bar, bottom/side display cutouts, and the soft keyboard).
 *
 * Unions [safeAreaChromeInsets] and [WindowInsets.ime] before padding and consuming the combined
 * inset once so navigation bar padding and keyboard padding never stack.
 */
@Composable
fun Modifier.safeBottomBarOrImePadding(): Modifier {
    val insets = safeAreaChromeInsets()
        .union(WindowInsets.ime)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    return this
        .windowInsetsPadding(insets)
        .consumeWindowInsets(insets)
}

data class DecoratedChromeSurfaceStyle(
    val containerColor: Color,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
    val usesShaderBackdrop: Boolean,
)

fun resolveDecoratedChromeSurfaceStyle(
    pack: LayoutPack,
    color: Color,
    tonalElevation: Dp,
    shadowElevation: Dp,
    applySurfaceTreatment: Boolean,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): DecoratedChromeSurfaceStyle {
    val usesShaderBackdrop = applySurfaceTreatment &&
        chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = glassEnabled, highContrast = highContrast)
    val effectiveColor = if (applySurfaceTreatment) {
        resolveChromeSurfaceContainerColor(
            pack = pack,
            fallbackContainerColor = color,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    } else {
        color
    }
    return DecoratedChromeSurfaceStyle(
        containerColor = effectiveColor,
        tonalElevation = if (usesShaderBackdrop) 0.dp else tonalElevation,
        shadowElevation = if (usesShaderBackdrop) 0.dp else shadowElevation,
        usesShaderBackdrop = usesShaderBackdrop,
    )
}

@Composable
fun DecoratedChromeSurface(
    color: Color,
    contentColor: Color,
    shape: Shape,
    border: BorderStroke?,
    tonalElevation: Dp,
    shadowElevation: Dp,
    applySurfaceTreatment: Boolean,
    glassAlpha: Float,
    modifier: Modifier = Modifier,
    cornerRadius: Dp? = null,
    bottomCornerRadius: Dp? = null,
    drawRim: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isRectangularEdgeChrome = shape == RectangleShape
    val resolvedCornerRadius = if (isRectangularEdgeChrome) 0.dp else cornerRadius
    val surfaceStyle = resolveDecoratedChromeSurfaceStyle(
        pack = pack,
        color = color,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        applySurfaceTreatment = applySurfaceTreatment,
        glassEnabled = glassEnabled,
        highContrast = look.highContrast,
    )
    val effectiveBottomCornerRadius = when {
        isRectangularEdgeChrome -> 0.dp
        bottomCornerRadius != null -> bottomCornerRadius
        resolveSheetShaderBottomCornerRadius(pack = pack, shape = shape) == 0.dp -> 0.dp
        else -> null
    }
    val resolvedCornerRadii = when {
        isRectangularEdgeChrome -> SurfaceCornerRadii.Zero

        cornerRadius == null && bottomCornerRadius == null && shape is CornerBasedShape ->
            resolveSheetShaderCornerRadii(pack = pack, shape = shape)

        else -> null
    }
    val porcelainOwnsFill = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        surfaceStyle.containerColor != Color.Transparent
    val decoratedModifier = modifier.then(
        if (applySurfaceTreatment) {
            Modifier
                .then(
                    if (porcelainOwnsFill && surfaceStyle.shadowElevation > 0.dp) {
                        Modifier.shadow(elevation = surfaceStyle.shadowElevation, shape = shape, clip = false)
                    } else {
                        Modifier
                    },
                )
                .then(if (surfaceStyle.usesShaderBackdrop) Modifier.clip(shape) else Modifier)
                .rememberThemedChromeSurfaceDecoration(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    glassAlpha = glassAlpha,
                    cornerRadius = resolvedCornerRadius,
                    bottomCornerRadius = effectiveBottomCornerRadius,
                    drawRim = drawRim ?: (border == null && !isRectangularEdgeChrome),
                    glassEnabled = glassEnabled,
                    cornerRadii = resolvedCornerRadii,
                    frameSurfaceBackground = surfaceStyle.containerColor,
                    paintPorcelainBaseFill = porcelainOwnsFill,
                )
        } else {
            Modifier
        },
    )
    ThemedSurface(
        containerColor = if (porcelainOwnsFill) Color.Transparent else surfaceStyle.containerColor,
        contentColor = contentColor,
        shape = shape,
        border = border,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = true,
        tonalElevation = if (porcelainOwnsFill) 0.dp else surfaceStyle.tonalElevation,
        shadowElevation = if (porcelainOwnsFill) 0.dp else surfaceStyle.shadowElevation,
        applySurfaceTreatment = false,
        allowSurfaceTreatment = false,
        allowNeutralCardFillNormalization = false,
        backdropColor = if (porcelainOwnsFill) surfaceStyle.containerColor else null,
        modifier = decoratedModifier,
    ) {
        FrostedBackdropScope(
            active = surfaceStyle.usesShaderBackdrop &&
                look.surfaceTreatment == SurfaceTreatment.FROSTED,
            containerTint = cs.surfaceContainerHigh,
            rawContentColor = contentColor,
            glassAlpha = glassAlpha,
            refractionStrength = 0.95f,
            content = content,
        )
    }
}

/**
 * Computes the true inner capsule width for a floating bottom dock after subtracting the active
 * horizontal safe-area inset and both outer horizontal margins from [bookDockWidthDp] (or
 * [viewportWidthDp] when unclamped).
 */
@Composable
fun rememberFloatingDockAvailableWidthDp(
    outerHorizontalMarginDp: Dp,
    bookDockWidthDp: Dp? = null,
    viewportWidthDp: Dp? = null,
): Dp {
    val resolvedViewportWidthDp = viewportWidthDp ?: rememberWindowWidthDp()
    val horizontalSafeInsetDp = rememberSafeAreaChromeHorizontalInsetWidthDp(
        bookLeadingPaneOnly = bookDockWidthDp != null,
    )
    return ((bookDockWidthDp ?: resolvedViewportWidthDp) - horizontalSafeInsetDp - outerHorizontalMarginDp * 2)
        .coerceAtLeast(0.dp)
}

/**
 * Resolves the outer [BorderStroke] for [ShellBottomBarContainer], omitting [chromeBorder] when
 * [topDividerStyle] is [ThemedDividerStyle.DOUBLE_EDITORIAL] so the double editorial hairline rule
 * owns the top separation without stacking a third outer border line.
 */
fun resolveShellBottomBarBorder(
    chromeBorder: BorderStroke?,
    topDividerStyle: ThemedDividerStyle? = null,
): BorderStroke? = if (topDividerStyle == ThemedDividerStyle.DOUBLE_EDITORIAL) null else chromeBorder

/**
 * Shared edge-to-edge bottom-bar container for Linkpoint layout shells.
 *
 * Draws the outer chrome background, shape, border, and elevation continuously behind the system
 * navigation bar, then applies [safeBottomBarPadding] (or bottom-only [safeAreaChromePadding] when
 * [applyHorizontalSystemBarPadding] is `false`) BEFORE enforcing `heightIn(min = minHeight)` on
 * the inner content column so gesture insets never shrink the interactive bar area.
 *
 * When [clampToBookLeadingPane] is enabled and [LocalWindowPosture] reports a BOOK foldable with
 * valid split geometry, the interactive container clamps to [rememberBookLeadingPaneWidthDp],
 * aligns to logical [Alignment.BottomStart], and applies [safeBookLeadingBottomBarPadding] so
 * navigation controls stay clear of the vertical hinge.
 */
@Composable
fun ShellBottomBarContainer(
    minHeight: Dp,
    color: Color,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    containerModifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    topDividerStyle: ThemedDividerStyle? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    applySystemBarPadding: Boolean = true,
    applyHorizontalSystemBarPadding: Boolean = true,
    applySurfaceTreatment: Boolean = false,
    glassAlpha: Float = 0.82f,
    cornerRadius: Dp? = null,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    clampToBookLeadingPane: Boolean = true,
    availableWidthDpOverride: Dp? = null,
    drawRim: Boolean? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val windowWidthDp = rememberWindowWidthDp()
    val bookLeadingPaneWidthDp = if (clampToBookLeadingPane) {
        rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
    } else {
        null
    }
    val horizontalInsetWidthDp = if (applySystemBarPadding && applyHorizontalSystemBarPadding) {
        rememberSafeAreaChromeHorizontalInsetWidthDp(
            bookLeadingPaneOnly = bookLeadingPaneWidthDp != null,
        )
    } else {
        0.dp
    }
    val availableWidthDp = availableWidthDpOverride?.coerceAtLeast(0.dp)
        ?: ((bookLeadingPaneWidthDp ?: windowWidthDp) - horizontalInsetWidthDp).coerceAtLeast(0.dp)
    val surfaceContent: @Composable () -> Unit = {
        DecoratedChromeSurface(
            color = color,
            contentColor = contentColor,
            shape = shape,
            border = resolveShellBottomBarBorder(border, topDividerStyle),
            tonalElevation = tonalElevation,
            shadowElevation = shadowElevation,
            applySurfaceTreatment = applySurfaceTreatment,
            glassAlpha = glassAlpha,
            cornerRadius = cornerRadius,
            drawRim = drawRim,
            modifier = Modifier
                .then(
                    if (bookLeadingPaneWidthDp != null) {
                        Modifier.widthIn(max = bookLeadingPaneWidthDp)
                    } else {
                        Modifier
                    },
                )
                .fillMaxWidth()
                .then(containerModifier),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        when {
                            !applySystemBarPadding -> Modifier
                            !applyHorizontalSystemBarPadding -> Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom)
                            bookLeadingPaneWidthDp != null -> Modifier.safeBookLeadingBottomBarPadding()
                            else -> Modifier.safeBottomBarPadding()
                        },
                    )
                    .heightIn(min = minHeight)
                    .then(modifier),
                verticalArrangement = verticalArrangement,
                horizontalAlignment = horizontalAlignment,
            ) {
                CompositionLocalProvider(
                    LocalCompactNavBarAvailableWidth provides availableWidthDp,
                ) {
                    content()
                }
            }
        }
    }
    if (bookLeadingPaneWidthDp != null) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.BottomStart,
        ) {
            surfaceContent()
        }
    } else {
        surfaceContent()
    }
}
