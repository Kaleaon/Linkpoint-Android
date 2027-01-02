package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.world.shared.MarqueeSelectionRect
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Bundled Box Select and Copy Selection mode state & callbacks passed from live or offline
 * Build Studio hosts into [BuildStudioSheet] and [BuildStudioCreateTab].
 */
data class BuildStudioSelectionModes(
    val boxSelectEnabled: Boolean = false,
    val onToggleBoxSelect: (Boolean) -> Unit = {},
    val copySelectionEnabled: Boolean = false,
    val copySelectionKeepTool: Boolean = false,
    val copySelectionCenterCopy: Boolean = true,
    val copySelectionRotateCopy: Boolean = true,
    val onToggleCopySelection: (Boolean) -> Unit = {},
    val onToggleCopySelectionKeepTool: (Boolean) -> Unit = {},
    val onToggleCopySelectionCenterCopy: (Boolean) -> Unit = {},
    val onToggleCopySelectionRotateCopy: (Boolean) -> Unit = {},
)

/** Resolved dual-layer primary stroke and contrasting halo colors for [BuildMarqueeOverlay]. */
data class BuildMarqueeStrokeColors(
    val strokeColor: Color,
    val haloColor: Color,
)

/**
 * Resolves the primary marquee stroke and contrasting outer halo color for [BuildMarqueeOverlay]
 * so the dashed selection rectangle and corner handles maintain at least [minRatio] (default
 * [ColorContrast.WCAG_AA_CHROME], `3.0:1`) against both pure-black and pure-white 3D viewports.
 */
fun resolveBuildMarqueeStrokeColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    minRatio: Double = ColorContrast.WCAG_AA_CHROME,
): BuildMarqueeStrokeColors {
    val strokeColor = colorScheme.primary
    val haloColor = ColorContrast.bestOnColor(
        container = strokeColor,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = minRatio,
    ).copy(alpha = 1f)
    return BuildMarqueeStrokeColors(
        strokeColor = strokeColor,
        haloColor = haloColor,
    )
}

/**
 * Resolves the marquee interior fill color for [BuildMarqueeOverlay].
 * When [ChromeProfile.usesWireframeChromePolicy] is active ([ChromeProfile.BRUTALIST] and
 * [ChromeProfile.TERMINAL_CRT]), returns [Color.Transparent] so the dashed wireframe selection box
 * stays clear without drawing a translucent wash or occluding 3D objects inside the selection.
 */
fun resolveBuildMarqueeFillColor(
    colorScheme: ColorScheme,
    chromeProfile: ChromeProfile,
    highContrast: Boolean = false,
): Color = if (chromeProfile.usesWireframeChromePolicy) {
    Color.Transparent
} else {
    colorScheme.subtleContainerTint(
        tone = ContainerTone.PRIMARY,
        alpha = 0.16f,
        highContrast = highContrast,
    )
}

/**
 * [ResolvedLook]-aware overload of [resolveBuildMarqueeFillColor].
 */
fun resolveBuildMarqueeFillColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    highContrast: Boolean = look.highContrast,
): Color = resolveBuildMarqueeFillColor(
    colorScheme = colorScheme,
    chromeProfile = look.chromeProfile,
    highContrast = highContrast,
)

/**
 * 2D viewport overlay for Build Studio Box Select and Copy Selection modes.
 *
 * Renders:
 * - A floating top-center status pill showing the active mode and selection count.
 * - A translucent dashed selection rectangle with corner handles and a contrasting outer halo
 *   while dragging in Box Select mode.
 */
@Composable
fun BuildMarqueeOverlay(
    marqueeRect: MarqueeSelectionRect?,
    boxSelectEnabled: Boolean,
    copySelectionEnabled: Boolean,
    selectedCount: Int,
    modifier: Modifier = Modifier,
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
) {
    if (!boxSelectEnabled && !copySelectionEnabled && marqueeRect == null) return
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    Box(modifier = modifier.fillMaxSize()) {
        if (marqueeRect != null && (marqueeRect.width > 1f || marqueeRect.height > 1f)) {
            val marqueeColors = remember(cs, lp, look.chromeFloor) {
                resolveBuildMarqueeStrokeColors(
                    colorScheme = cs,
                    extra = lp,
                    minRatio = look.chromeFloor,
                )
            }
            val strokeColor = marqueeColors.strokeColor
            val haloColor = marqueeColors.haloColor
            val fillColor = resolveBuildMarqueeFillColor(
                colorScheme = cs,
                look = look,
            )
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("build_marquee_selection_box"),
            ) {
                val topLeft = Offset(marqueeRect.left, marqueeRect.top)
                val rectSize = Size(marqueeRect.width, marqueeRect.height)
                val dashPx = 8.dp.toPx()
                val gapPx = 5.dp.toPx()
                val strokePx = 2.dp.toPx()
                val haloPadPx = 2.dp.toPx()
                val handleRadiusPx = 4.dp.toPx()
                val handleHaloRadiusPx = handleRadiusPx + 1.5.dp.toPx()
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f)

                if (fillColor != Color.Transparent) {
                    drawRect(
                        color = fillColor,
                        topLeft = topLeft,
                        size = rectSize,
                    )
                }
                drawRect(
                    color = haloColor,
                    topLeft = topLeft,
                    size = rectSize,
                    style = Stroke(
                        width = strokePx + haloPadPx,
                        pathEffect = dashEffect,
                    ),
                )
                drawRect(
                    color = strokeColor,
                    topLeft = topLeft,
                    size = rectSize,
                    style = Stroke(
                        width = strokePx,
                        pathEffect = dashEffect,
                    ),
                )
                val topLeftCorner = Offset(marqueeRect.left, marqueeRect.top)
                val topRightCorner = Offset(marqueeRect.right, marqueeRect.top)
                val bottomLeftCorner = Offset(marqueeRect.left, marqueeRect.bottom)
                val bottomRightCorner = Offset(marqueeRect.right, marqueeRect.bottom)
                drawCircle(color = haloColor, radius = handleHaloRadiusPx, center = topLeftCorner)
                drawCircle(color = haloColor, radius = handleHaloRadiusPx, center = topRightCorner)
                drawCircle(color = haloColor, radius = handleHaloRadiusPx, center = bottomLeftCorner)
                drawCircle(color = haloColor, radius = handleHaloRadiusPx, center = bottomRightCorner)
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = topLeftCorner)
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = topRightCorner)
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = bottomLeftCorner)
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = bottomRightCorner)
            }
        }

        val pillText = when {
            boxSelectEnabled && selectedCount > 0 ->
                stringResource(BuildStudioR.string.world_build_studio_marquee_pill_drag_count, selectedCount)

            boxSelectEnabled ->
                stringResource(BuildStudioR.string.world_build_studio_marquee_pill_drag)

            copySelectionEnabled ->
                stringResource(BuildStudioR.string.world_build_studio_copy_pill_hint)

            else -> null
        }
        if (pillText != null) {
            val shellOverlayInsets = LocalShellOverlayInsets.current
            val topLeadingClearance = LocalShellTopLeadingClearance.current
            val topCenterClearance = LocalShellTopCenterClearance.current
            val composeDensity = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            val uncoveredSafeDrawingSides = resolveWorldHudSafeDrawingSides(
                shellOverlayInsets = shellOverlayInsets,
                layoutDirection = layoutDirection,
            )
            val filteredSafeDrawing = uncoveredSafeDrawingSides?.let { WindowInsets.safeDrawing.only(it) }
            val topSafeAreaInsetDp = with(composeDensity) {
                (filteredSafeDrawing?.getTop(this) ?: 0).toDp()
            }
            val safeDrawingStartDp = with(composeDensity) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        filteredSafeDrawing?.getRight(this, layoutDirection) ?: 0
                    } else {
                        filteredSafeDrawing?.getLeft(this, layoutDirection) ?: 0
                    }
                    ).toDp()
            }
            val safeDrawingEndDp = with(composeDensity) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        filteredSafeDrawing?.getLeft(this, layoutDirection) ?: 0
                    } else {
                        filteredSafeDrawing?.getRight(this, layoutDirection) ?: 0
                    }
                    ).toDp()
            }
            val overlayStartPaddingDp = safeDrawingStartDp + shellOverlayInsets.calculateStartPadding(layoutDirection)
            val overlayEndPaddingDp = safeDrawingEndDp + shellOverlayInsets.calculateEndPadding(layoutDirection)
            HingeSafeOverlayFrame(
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                horizontalAnchor = horizontalAnchor,
                paneContentAlignment = Alignment.TopCenter,
                paneTestTag = "build_selection_mode_pill_hinge_pane",
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                val constrainedWidthModifier = if (overlayMetrics.isConstrained) {
                    Modifier.widthIn(max = (overlayMetrics.paneWidthDp - 24.dp).coerceAtLeast(0.dp))
                } else {
                    Modifier
                }
                var pillWidthPx by remember { mutableIntStateOf(0) }
                val effectivePillWidthDp = if (pillWidthPx > 0) {
                    with(composeDensity) { pillWidthPx.toDp() }
                } else {
                    280.dp
                }
                val effectiveTopPadding = maxOf(
                    topLeadingClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = density.sectionSpacing,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = effectivePillWidthDp,
                        startPaddingDp = overlayStartPaddingDp,
                        endPaddingDp = overlayEndPaddingDp,
                        clearanceGapDp = density.listSpacing,
                    ),
                    topCenterClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = density.sectionSpacing,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = effectivePillWidthDp,
                        startPaddingDp = overlayStartPaddingDp,
                        endPaddingDp = overlayEndPaddingDp,
                        clearanceGapDp = density.listSpacing,
                    ),
                )
                ThemedViewportOverlay(
                    contentColor = cs.onSurface,
                    shape = look.badgeShape,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .worldHudOverlayInsetPadding(shellOverlayInsets)
                        .padding(top = effectiveTopPadding)
                        .then(constrainedWidthModifier)
                        .onSizeChanged { size ->
                            if (size.width != pillWidthPx) {
                                pillWidthPx = size.width
                            }
                        }
                        .testTag("build_selection_mode_pill"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.microSpacing),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(color = MaterialTheme.colorScheme.primary, shape = look.hudStatusIndicatorShape),
                        )
                        Text(
                            text = pillText,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
